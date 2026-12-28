package org.stvnadore.plugin.repository;

import com.intellij.notification.NotificationType;
import com.intellij.openapi.application.Application;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.progress.Task;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Disposer;
import org.jspecify.annotations.NullMarked;
import org.stvnadore.plugin.StvnBundle;
import org.stvnadore.plugin.browser.StvnRemoteRegistryBrowserPopup;
import org.stvnadore.plugin.repository.StvnConflictResolutionDialog.SealedConflictState;
import org.stvnadore.plugin.settings.StvnRegistryCredentialStore;
import org.stvnadore.plugin.settings.StvnRegistryProfile;
import org.stvnadore.plugin.settings.StvnRegistryProfileManager;
import org.stvnadore.plugin.settings.StvnRegistryProfileValidator;
import org.stvnadore.plugin.settings.StvnWorkspaceRegistryState;
import org.stvnadore.repository.client.PublishOptions;
import org.stvnadore.repository.client.PublishOutcome;
import org.stvnadore.repository.client.StvnSchemaRegistryClient;
import org.stvnadore.repository.protocol.AuthMode;
import org.stvnadore.repository.protocol.SchemaCatalogEntry;

import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * Project-scoped publication workflow coordinator orchestrating Environment-Tiered Pre-Publish
 * Review, {@code LOCAL_SANDBOX} background fast-publication with per-file concurrent submission
 * locking, algebraic {@code 409} Conflict Resolution routing, and the Phase 5C Remote Registry
 * Browser receipt handover seam ({@code US-PUB-12} &amp; {@code US-PUB-13}).
 *
 * @since 2.1.0
 */
@NullMarked
public final class StvnPublishWorkflowCoordinator {

    /**
     * Clean handover callback interface allowing Phase 5C ({@code US-PUB-14}) to attach
     * {@code Open in Remote Browser} to publication and sandbox rebind receipt balloons.
     *
     * @since 2.1.0
     */
    @FunctionalInterface
    public interface RemoteBrowserLauncher {
        /**
         * Opens the Remote Schema Registry Browser filtered to {@code entry}'s domain and CAS hash.
         *
         * @param project active IntelliJ project
         * @param profile target registry profile
         * @param entry   registered or rebound schema catalog entry
         */
        void openRemoteBrowser(Project project, StvnRegistryProfile profile, SchemaCatalogEntry entry);
    }

    private static final RemoteBrowserLauncher DEFAULT_REMOTE_BROWSER_LAUNCHER =
        StvnRemoteRegistryBrowserPopup::showForPublishedEntry;

    private final Project project;
    private final StvnInFlightPublishGuard inFlightGuard = new StvnInFlightPublishGuard();
    private final AtomicReference<Optional<Consumer<PreparedSchemaArtifact>>> interceptorRef =
        new AtomicReference<>(Optional.empty());
    private final AtomicReference<Optional<RemoteBrowserLauncher>> remoteBrowserLauncherRef =
        new AtomicReference<>(Optional.empty());
    private final AtomicReference<Optional<Consumer<StvnPrePublishReviewDialog>>> reviewDialogPresenterRef =
        new AtomicReference<>(Optional.empty());
    private final AtomicReference<Optional<Consumer<StvnConflictResolutionDialog>>> conflictDialogPresenterRef =
        new AtomicReference<>(Optional.empty());

    /**
     * Constructs a {@link StvnPublishWorkflowCoordinator} bound to {@code project}.
     *
     * @param project active IntelliJ project
     */
    public StvnPublishWorkflowCoordinator(Project project) {
        this.project = Objects.requireNonNull(project, "project must not be null");
    }

    /**
     * Resolves the {@link StvnPublishWorkflowCoordinator} service for {@code project}.
     *
     * @param project active IntelliJ project
     * @return workflow coordinator service instance
     */
    public static StvnPublishWorkflowCoordinator getInstance(Project project) {
        return project.getService(StvnPublishWorkflowCoordinator.class);
    }

    /**
     * Returns the per-file concurrent submission lock guard owned by this project coordinator.
     *
     * @return per-file submission guard
     */
    public StvnInFlightPublishGuard inFlightGuard() {
        return inFlightGuard;
    }

    /**
     * Installs or clears a custom workflow handoff handler (preserving Phase 5A test continuity).
     *
     * @param handler optional artifact consumer
     */
    public void setWorkflowInterceptor(Optional<Consumer<PreparedSchemaArtifact>> handler) {
        Objects.requireNonNull(handler, "handler must not be null");
        interceptorRef.set(handler);
    }

    /**
     * Installs or clears the Phase 5C ({@code US-PUB-14}) {@code Open in Remote Browser} launcher hook.
     *
     * @param launcher optional remote browser launcher
     */
    public void setRemoteBrowserLauncher(Optional<RemoteBrowserLauncher> launcher) {
        Objects.requireNonNull(launcher, "launcher must not be null");
        remoteBrowserLauncherRef.set(launcher);
    }

    /**
     * Returns the registered Phase 5C {@link RemoteBrowserLauncher}, if present.
     *
     * @return optional remote browser launcher
     */
    public Optional<RemoteBrowserLauncher> getRemoteBrowserLauncher() {
        return remoteBrowserLauncherRef.get();
    }

    /**
     * Installs or clears a headless test presenter for {@link StvnPrePublishReviewDialog} so
     * {@code Application.isUnitTestMode()} tests can inspect and drive the dialog without blocking
     * on modal {@code DialogWrapper.show()}.
     *
     * @param presenter optional review dialog consumer
     */
    public void setReviewDialogTestPresenter(Optional<Consumer<StvnPrePublishReviewDialog>> presenter) {
        Objects.requireNonNull(presenter, "presenter must not be null");
        reviewDialogPresenterRef.set(presenter);
    }

    /**
     * Installs or clears a headless test presenter for {@link StvnConflictResolutionDialog}.
     *
     * @param presenter optional conflict dialog consumer
     */
    public void setConflictDialogTestPresenter(Optional<Consumer<StvnConflictResolutionDialog>> presenter) {
        Objects.requireNonNull(presenter, "presenter must not be null");
        conflictDialogPresenterRef.set(presenter);
    }

    /**
     * Resets all test interceptors, dialog presenters, and active per-file locks.
     */
    public void resetTestHooks() {
        interceptorRef.set(Optional.empty());
        remoteBrowserLauncherRef.set(Optional.empty());
        reviewDialogPresenterRef.set(Optional.empty());
        conflictDialogPresenterRef.set(Optional.empty());
        inFlightGuard.clearAll();
    }

    /**
     * Initiates the environment-tiered publication workflow for a locally validated
     * {@link PreparedSchemaArtifact}.
     *
     * @param artifact validated Gate 1/2 schema artifact
     */
    public void initiatePublish(PreparedSchemaArtifact artifact) {
        Objects.requireNonNull(artifact, "artifact must not be null");
        Optional<Consumer<PreparedSchemaArtifact>> customHandler = interceptorRef.get();
        if (customHandler.isPresent()) {
            customHandler.get().accept(artifact);
            return;
        }

        String sourceFilePath = artifact.sourceFile().getPath();
        if (inFlightGuard.isInFlight(sourceFilePath)) {
            StvnRepositoryNotificationHelper.showPublishAlreadyInFlight(
                project,
                artifact.sourceFile().getName()
            );
            return;
        }

        StvnRegistryProfileManager profileManager = StvnRegistryProfileManager.getInstance(project);
        Optional<StvnRegistryProfile> activeOpt = profileManager.resolveActiveProfile();
        if (activeOpt.isEmpty()) {
            StvnRepositoryNotificationHelper.showRegistryConfigurationRequired(
                project,
                StvnBundle.message("stvn.registry.publish.no.profile.title"),
                StvnBundle.message("stvn.registry.publish.no.profile.body"),
                NotificationType.WARNING
            );
            return;
        }

        StvnRegistryProfile profile = activeOpt.get();
        Optional<String> profileError = StvnRegistryProfileValidator.validateProfile(profile);
        if (profileError.isPresent()) {
            StvnRepositoryNotificationHelper.showRegistryConfigurationRequired(
                project,
                StvnBundle.message("stvn.registry.publish.invalid.profile.title"),
                profileError.get(),
                NotificationType.ERROR
            );
            return;
        }

        StvnRegistryCredentialStore credentialStore = profileManager.credentialStore();
        if (profile.authMode() == AuthMode.API_TOKEN
                && credentialStore.getBearerToken(profile.id()).isEmpty()) {
            StvnRepositoryNotificationHelper.showRegistryConfigurationRequired(
                project,
                StvnBundle.message("stvn.registry.publish.missing.token.title"),
                StvnBundle.message("stvn.registry.publish.missing.token.body", profile.name()),
                NotificationType.WARNING
            );
            return;
        }

        boolean localFastPublishEnabled =
            StvnWorkspaceRegistryState.getInstance(project).isLocalFastPublishOnClean201();
        boolean hasPendingSupersedes =
            StvnPendingLineageService.getInstance(project).hasPendingSupersedesCas(sourceFilePath);

        if (StvnInFlightPublishGuard.isEligibleForLocalSandboxFastPath(
            profile.tier(),
            localFastPublishEnabled,
            artifact.nonBlockingWarnings().size(),
            hasPendingSupersedes
        )) {
            dispatchLocalSandboxFastPath(artifact, profile, credentialStore);
            return;
        }

        openPrePublishReviewDialog(artifact);
    }

    /**
     * Constructs and presents {@link StvnPrePublishReviewDialog} on EDT (routing through the
     * registered headless presenter when {@code Application.isUnitTestMode()} is active).
     *
     * @param artifact validated Gate 1/2 schema artifact
     */
    public void openPrePublishReviewDialog(PreparedSchemaArtifact artifact) {
        StvnRegistryProfileManager profileManager = StvnRegistryProfileManager.getInstance(project);
        Optional<String> pendingSupersedes = StvnPendingLineageService.getInstance(project)
            .peekPendingSupersedesCas(artifact.sourceFile().getPath());

        StvnPrePublishReviewDialog dialog = new StvnPrePublishReviewDialog(
            project,
            artifact,
            profileManager,
            inFlightGuard,
            this,
            pendingSupersedes
        );

        Application app = ApplicationManager.getApplication();
        Optional<Consumer<StvnPrePublishReviewDialog>> testPresenter = reviewDialogPresenterRef.get();
        if (testPresenter.isPresent()) {
            testPresenter.get().accept(dialog);
            return;
        }
        if (app == null || app.isUnitTestMode()) {
            Disposer.dispose(dialog.getDisposable());
            return;
        }
        dialog.show();
    }

    /**
     * Constructs and presents {@link StvnConflictResolutionDialog} on EDT for an algebraic
     * {@code #Right :SchemaConflictDetail} or {@code #Left :AliasConflictDetail} outcome.
     *
     * @param artifact             validated local schema artifact
     * @param profile              target registry profile
     * @param credentialStore      OS {@code PasswordSafe} credential store
     * @param pendingSupersedesCas optional {@code supersedes_cas_hash}
     * @param conflictState        decoded {@code #Right} or {@code #Left} conflict state
     */
    public void openConflictResolutionDialog(
        PreparedSchemaArtifact artifact,
        StvnRegistryProfile profile,
        StvnRegistryCredentialStore credentialStore,
        Optional<String> pendingSupersedesCas,
        SealedConflictState conflictState
    ) {
        StvnConflictResolutionDialog dialog = new StvnConflictResolutionDialog(
            project,
            artifact,
            profile,
            credentialStore,
            pendingSupersedesCas,
            conflictState,
            inFlightGuard,
            entry -> triggerRemoteBrowser(profile, entry)
        );

        Application app = ApplicationManager.getApplication();
        Optional<Consumer<StvnConflictResolutionDialog>> testPresenter = conflictDialogPresenterRef.get();
        if (testPresenter.isPresent()) {
            testPresenter.get().accept(dialog);
            return;
        }
        if (app == null || app.isUnitTestMode()) {
            Disposer.dispose(dialog.getDisposable());
            return;
        }
        dialog.show();
    }

    /**
     * Builds a receipt-balloon callback invoking the registered {@link RemoteBrowserLauncher}
     * override when present, or opening {@link StvnRemoteRegistryBrowserPopup} by default
     * ({@code US-PUB-14} AC 1).
     *
     * @param profile target registry profile
     * @param entry   registered or rebound catalog entry
     * @return non-empty runnable callback launching the Remote Schema Registry Browser
     */
    public Optional<Runnable> buildRemoteBrowserCallback(
        StvnRegistryProfile profile,
        SchemaCatalogEntry entry
    ) {
        return Optional.of(() -> triggerRemoteBrowser(profile, entry));
    }

    private void triggerRemoteBrowser(StvnRegistryProfile profile, SchemaCatalogEntry entry) {
        if (project.isDisposed()) {
            return;
        }
        StvnWorkspaceRegistryState.getInstance(project).setLastBrowserDomainFilter(entry.domain());
        RemoteBrowserLauncher effectiveLauncher = remoteBrowserLauncherRef.get()
            .orElse(DEFAULT_REMOTE_BROWSER_LAUNCHER);
        effectiveLauncher.openRemoteBrowser(project, profile, entry);
    }

    private void dispatchLocalSandboxFastPath(
        PreparedSchemaArtifact artifact,
        StvnRegistryProfile profile,
        StvnRegistryCredentialStore credentialStore
    ) {
        Optional<StvnInFlightPublishGuard.Lease> leaseOpt =
            inFlightGuard.tryAcquire(artifact.sourceFile().getPath());
        if (leaseOpt.isEmpty()) {
            StvnRepositoryNotificationHelper.showPublishAlreadyInFlight(
                project,
                artifact.sourceFile().getName()
            );
            return;
        }

        Application app = ApplicationManager.getApplication();
        if (app == null || app.isUnitTestMode()) {
            PublishOutcome outcome;
            StvnInFlightPublishGuard.Lease lease = leaseOpt.get();
            try {
                outcome = executeFastPathPublish(artifact, profile, credentialStore, Optional.empty());
            } finally {
                lease.close();
            }
            handleFastPathOutcomeOnEdt(artifact, profile, credentialStore, outcome);
            return;
        }

        String progressTitle = StvnBundle.message(
            "stvn.registry.publish.fastpath.progress",
            artifact.canonicalSchemaName(),
            profile.name()
        );
        StvnInFlightPublishGuard.Lease lease = leaseOpt.get();
        ProgressManager.getInstance().run(new Task.Backgroundable(project, progressTitle, true) {
            @Override
            public void run(ProgressIndicator indicator) {
                PublishOutcome outcome;
                try {
                    outcome = executeFastPathPublish(
                        artifact,
                        profile,
                        credentialStore,
                        Optional.of(indicator)
                    );
                } finally {
                    lease.close();
                }
                if (indicator.isCanceled() || project.isDisposed()) {
                    return;
                }
                app.invokeLater(() -> {
                    if (!project.isDisposed()) {
                        handleFastPathOutcomeOnEdt(artifact, profile, credentialStore, outcome);
                    }
                });
            }
        });
    }

    private static PublishOutcome executeFastPathPublish(
        PreparedSchemaArtifact artifact,
        StvnRegistryProfile profile,
        StvnRegistryCredentialStore credentialStore,
        Optional<ProgressIndicator> indicator
    ) {
        PublishOptions options = PublishOptions.withExpectedCas(artifact.casHash());
        try (StvnSchemaRegistryClient client = StvnRegistryClientFactory.createClient(profile, credentialStore)) {
            return client.publishTextSchema(
                artifact.canonicalSchemaName(),
                artifact.publishableSource(),
                options,
                indicator.isPresent()
                    ? indicator.get()::isCanceled
                    : () -> Thread.currentThread().isInterrupted()
            );
        }
    }

    private void handleFastPathOutcomeOnEdt(
        PreparedSchemaArtifact artifact,
        StvnRegistryProfile profile,
        StvnRegistryCredentialStore credentialStore,
        PublishOutcome outcome
    ) {
        Runnable reviewRetry = () -> openPrePublishReviewDialog(artifact);
        switch (outcome) {
            case PublishOutcome.Created(var entry, var ignoredWarnings) -> {
                StvnPendingLineageService.getInstance(project)
                    .clearPendingSupersedesCas(artifact.sourceFile().getPath());
                StvnRepositoryNotificationHelper.showPublishCreatedReceipt(
                    project,
                    profile,
                    entry,
                    buildRemoteBrowserCallback(profile, entry)
                );
            }
            case PublishOutcome.IdempotentMatch(var entry) -> {
                StvnPendingLineageService.getInstance(project)
                    .clearPendingSupersedesCas(artifact.sourceFile().getPath());
                StvnRepositoryNotificationHelper.showPublishIdempotentReceipt(
                    project,
                    profile,
                    entry,
                    buildRemoteBrowserCallback(profile, entry)
                );
            }
            case PublishOutcome.IndexingDeferred(var entry) -> {
                StvnPendingLineageService.getInstance(project)
                    .clearPendingSupersedesCas(artifact.sourceFile().getPath());
                StvnRepositoryNotificationHelper.showPublishIndexingDeferredReceipt(
                    project,
                    profile,
                    entry,
                    buildRemoteBrowserCallback(profile, entry)
                );
            }
            case PublishOutcome.SchemaConflict(var conflict) ->
                openConflictResolutionDialog(
                    artifact,
                    profile,
                    credentialStore,
                    Optional.empty(),
                    new SealedConflictState.RightSchema(conflict)
                );
            case PublishOutcome.AliasConflict(var conflict) ->
                openConflictResolutionDialog(
                    artifact,
                    profile,
                    credentialStore,
                    Optional.empty(),
                    new SealedConflictState.LeftAlias(conflict)
                );
            case PublishOutcome.ValidationRejected(var diagnostics) ->
                StvnRepositoryNotificationHelper.showRemoteValidationRejected(
                    project,
                    Optional.of(artifact),
                    artifact.canonicalSchemaName(),
                    diagnostics,
                    Optional.of(reviewRetry)
                );
            case PublishOutcome.DomainForbidden(var error) ->
                StvnRepositoryNotificationHelper.showDomainForbidden(
                    project,
                    error,
                    Optional.of(reviewRetry)
                );
            case PublishOutcome.AuthenticationFailed(var message) ->
                StvnRepositoryNotificationHelper.showTransportOrAuthFailure(
                    project,
                    "STVN Registry Authentication Failed (401)",
                    message,
                    Optional.of(reviewRetry)
                );
            case PublishOutcome.InsecureTransportBlocked(var targetUrl) ->
                StvnRepositoryNotificationHelper.showTransportOrAuthFailure(
                    project,
                    "STVN Registry Insecure HTTP Blocked",
                    StvnBundle.message("stvn.registry.settings.test.insecure.blocked", targetUrl),
                    Optional.of(reviewRetry)
                );
            case PublishOutcome.ServerStorageFailure(var statusCode, var message) ->
                StvnRepositoryNotificationHelper.showTransportOrAuthFailure(
                    project,
                    "STVN Registry Storage Unavailable (" + statusCode + ")",
                    message,
                    Optional.of(reviewRetry)
                );
            case PublishOutcome.TransportFailure(var endpoint, var reason) ->
                StvnRepositoryNotificationHelper.showTransportOrAuthFailure(
                    project,
                    "STVN Registry Unreachable",
                    StvnBundle.message("stvn.registry.settings.test.unreachable", endpoint, reason),
                    Optional.of(reviewRetry)
                );
            case PublishOutcome.DryRunReady(var verdict) ->
                StvnRepositoryNotificationHelper.showDryRunReady(project, artifact, profile, verdict);
        }
    }
}
