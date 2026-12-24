package org.stvnadore.plugin.repository;

import com.intellij.notification.NotificationType;
import com.intellij.openapi.application.Application;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.progress.Task;
import com.intellij.openapi.project.Project;
import org.jspecify.annotations.NullMarked;
import org.stvnadore.plugin.StvnBundle;
import org.stvnadore.plugin.settings.StvnRegistryCredentialStore;
import org.stvnadore.plugin.settings.StvnRegistryProfile;
import org.stvnadore.plugin.settings.StvnRegistryProfileManager;
import org.stvnadore.plugin.settings.StvnRegistryProfileValidator;
import org.stvnadore.repository.client.PublishOptions;
import org.stvnadore.repository.client.PublishOutcome;
import org.stvnadore.repository.client.StvnSchemaRegistryClient;
import org.stvnadore.repository.protocol.AuthMode;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * Project-scoped publication workflow coordinator acting as the clean architectural handover seam
 * between Phase 5A client-side Gate 1/2 pre-flight ({@code US-PUB-11}) and Phase 5B
 * Environment-Tiered Pre-Publish Review, {@code 409} {@code DiffManager}, Sandbox Rebind, and
 * Nominal Epoch Evolution ({@code US-PUB-12} &amp; {@code US-PUB-13}).
 * <p>
 * In Phase 5A, this coordinator verifies active profile and {@code PasswordSafe} readiness and
 * executes a cancellable, side-effect-free {@code X-STVN-Dry-Run: true} verification over
 * {@code application/stvn-bin} without mutating remote catalog state.
 *
 * @since 2.1.0
 */
@NullMarked
public final class StvnPublishWorkflowCoordinator {

    private final Project project;
    private final AtomicReference<Optional<Consumer<PreparedSchemaArtifact>>> interceptorRef =
        new AtomicReference<>(Optional.empty());

    /**
     * Constructs a {@link StvnPublishWorkflowCoordinator} bound to {@code project}.
     *
     * @param project active IntelliJ project
     */
    public StvnPublishWorkflowCoordinator(Project project) {
        this.project = project;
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
     * Installs or clears a custom workflow handoff handler (used by platform pre-flight tests
     * and Phase 5B review dialog wiring).
     *
     * @param handler optional artifact consumer
     */
    public void setWorkflowInterceptor(Optional<Consumer<PreparedSchemaArtifact>> handler) {
        interceptorRef.set(handler);
    }

    /**
     * Initiates the publication workflow for a locally validated {@link PreparedSchemaArtifact}.
     *
     * @param artifact validated Gate 1/2 schema artifact
     */
    public void initiatePublish(PreparedSchemaArtifact artifact) {
        Optional<Consumer<PreparedSchemaArtifact>> customHandler = interceptorRef.get();
        if (customHandler.isPresent()) {
            customHandler.get().accept(artifact);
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

        Application app = ApplicationManager.getApplication();
        if (app == null || app.isUnitTestMode()) {
            PublishOutcome outcome = executeDryRunPreCheck(artifact, profile, credentialStore, Optional.empty());
            presentDryRunOutcome(artifact, profile, outcome);
            return;
        }

        ProgressManager.getInstance().run(new Task.Backgroundable(
            project,
            StvnBundle.message("stvn.registry.publish.dryrun.progress", profile.name()),
            true
        ) {
            @Override
            public void run(ProgressIndicator indicator) {
                PublishOutcome outcome = executeDryRunPreCheck(
                    artifact,
                    profile,
                    credentialStore,
                    Optional.of(indicator)
                );
                if (indicator.isCanceled() || project.isDisposed()) {
                    return;
                }
                app.invokeLater(() -> {
                    if (!project.isDisposed()) {
                        presentDryRunOutcome(artifact, profile, outcome);
                    }
                });
            }
        });
    }

    private static PublishOutcome executeDryRunPreCheck(
        PreparedSchemaArtifact artifact,
        StvnRegistryProfile profile,
        StvnRegistryCredentialStore credentialStore,
        Optional<ProgressIndicator> indicator
    ) {
        PublishOptions dryRunOptions = PublishOptions.dryRun(
            Optional.of(artifact.casHash()),
            Optional.empty()
        );
        try (StvnSchemaRegistryClient client = StvnRegistryClientFactory.createClient(profile, credentialStore)) {
            return client.publishTextSchema(
                artifact.canonicalSchemaName(),
                artifact.publishableSource(),
                dryRunOptions,
                indicator.isPresent()
                    ? indicator.get()::isCanceled
                    : () -> Thread.currentThread().isInterrupted()
            );
        }
    }

    private void presentDryRunOutcome(
        PreparedSchemaArtifact artifact,
        StvnRegistryProfile profile,
        PublishOutcome outcome
    ) {
        switch (outcome) {
            case PublishOutcome.DryRunReady(var verdict) ->
                StvnRepositoryNotificationHelper.showDryRunReady(project, artifact, profile, verdict);
            case PublishOutcome.Created(var entry, var warnings) ->
                StvnRepositoryNotificationHelper.showDryRunReady(
                    project,
                    artifact,
                    profile,
                    new org.stvnadore.repository.protocol.DryRunVerdict(true, entry, warnings)
                );
            case PublishOutcome.IdempotentMatch(var entry) ->
                StvnRepositoryNotificationHelper.showDryRunReady(
                    project,
                    artifact,
                    profile,
                    new org.stvnadore.repository.protocol.DryRunVerdict(false, entry, java.util.List.of())
                );
            case PublishOutcome.IndexingDeferred(var entry) ->
                StvnRepositoryNotificationHelper.showDryRunReady(
                    project,
                    artifact,
                    profile,
                    new org.stvnadore.repository.protocol.DryRunVerdict(true, entry, java.util.List.of())
                );
            case PublishOutcome.SchemaConflict(var conflict) ->
                StvnRepositoryNotificationHelper.showDryRunSchemaConflict(project, conflict);
            case PublishOutcome.AliasConflict(var conflict) ->
                StvnRepositoryNotificationHelper.showDryRunAliasConflict(project, conflict);
            case PublishOutcome.ValidationRejected(var diagnostics) ->
                StvnRepositoryNotificationHelper.showRemoteValidationRejected(
                    project,
                    artifact.canonicalSchemaName(),
                    diagnostics
                );
            case PublishOutcome.DomainForbidden(var error) ->
                StvnRepositoryNotificationHelper.showDomainForbidden(project, error);
            case PublishOutcome.AuthenticationFailed(var message) ->
                StvnRepositoryNotificationHelper.showTransportOrAuthFailure(
                    project,
                    "STVN Registry Authentication Failed (401)",
                    message
                );
            case PublishOutcome.InsecureTransportBlocked(var targetUrl) ->
                StvnRepositoryNotificationHelper.showTransportOrAuthFailure(
                    project,
                    "STVN Registry Insecure HTTP Blocked",
                    StvnBundle.message("stvn.registry.settings.test.insecure.blocked", targetUrl)
                );
            case PublishOutcome.ServerStorageFailure(var statusCode, var message) ->
                StvnRepositoryNotificationHelper.showTransportOrAuthFailure(
                    project,
                    "STVN Registry Storage Unavailable (" + statusCode + ")",
                    message
                );
            case PublishOutcome.TransportFailure(var endpoint, var reason) ->
                StvnRepositoryNotificationHelper.showTransportOrAuthFailure(
                    project,
                    "STVN Registry Unreachable",
                    StvnBundle.message("stvn.registry.settings.test.unreachable", endpoint, reason)
                );
        }
    }
}
