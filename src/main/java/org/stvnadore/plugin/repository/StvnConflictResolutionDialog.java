package org.stvnadore.plugin.repository;

import com.intellij.openapi.application.Application;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.ui.JBColor;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.components.JBTextArea;
import com.intellij.util.ui.JBUI;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.NullUnmarked;
import org.jspecify.annotations.Nullable;
import org.stvnadore.plugin.StvnBundle;
import org.stvnadore.plugin.repository.StvnDiffViewerLauncher.RemoteCasDiffOutcome;
import org.stvnadore.plugin.repository.StvnNominalEpochEvolver.EvolutionOutcome;
import org.stvnadore.plugin.settings.ProfileEnvironmentTier;
import org.stvnadore.plugin.settings.StvnRegistryCredentialStore;
import org.stvnadore.plugin.settings.StvnRegistryProfile;
import org.stvnadore.repository.client.SandboxRebindOptions;
import org.stvnadore.repository.client.SandboxRebindOutcome;
import org.stvnadore.repository.client.SchemaFetchOutcome;
import org.stvnadore.repository.client.StvnSchemaRegistryClient;
import org.stvnadore.repository.protocol.AliasConflictDetail;
import org.stvnadore.repository.protocol.ConflictKind;
import org.stvnadore.repository.protocol.SchemaCatalogEntry;
import org.stvnadore.repository.protocol.SchemaConflictDetail;

import javax.swing.Action;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.plaf.TextUI;
import javax.swing.text.View;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Insets;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Algebraic {@code HTTP 409 Conflict} resolution dialog ({@code US-PUB-13} AC 1–3) driven by
 * exhaustive pattern matching over sealed {@link SealedConflictState} ({@code #Right :SchemaConflictDetail}
 * vs. {@code #Left :AliasConflictDetail}) with zero error-message string matching.
 * <p>
 * Provides 1-click side-by-side comparison via {@link StvnDiffViewerLauncher} (public OpenAPI
 * {@code DiffManager}), optimistic {@code If-Match-CAS} {@code Replace Draft in Local Sandbox}
 * rebinding with in-place {@code #STALE_SANDBOX_CAS} refresh, 1-click Nominal Epoch Evolution
 * pre-seeded with {@code existingCasHash}, and authoritative schema navigation for 1:1 Nominal
 * Bijectivity collisions.
 *
 * @since 2.1.0
 */
@NullMarked
public final class StvnConflictResolutionDialog extends DialogWrapper {

    private static final int ERROR_BANNER_BOUNDED_WIDTH_PX = 540;

    /**
     * Closed algebraic union of {@code HTTP 409} catalog conflict payloads
     * ({@code :ConflictError :Either(:AliasConflictDetail :SchemaConflictDetail)}).
     *
     * @since 2.1.0
     */
    public sealed interface SealedConflictState
        permits SealedConflictState.RightSchema, SealedConflictState.LeftAlias {

        /**
         * Right branch ({@code #Right}): existing schema name holds a different Document CAS Hash
         * ({@link ConflictKind#SCHEMA_CONFLICT}) or a sandbox {@code If-Match-CAS} precondition is stale
         * ({@link ConflictKind#STALE_SANDBOX_CAS}).
         *
         * @param detail decoded {@link SchemaConflictDetail}
         * @since 2.1.0
         */
        record RightSchema(SchemaConflictDetail detail) implements SealedConflictState {
        }

        /**
         * Left branch ({@code #Left}): submitted Document CAS Hash is already claimed by a different
         * authoritative schema name under the 1:1 Nominal Bijectivity Law.
         *
         * @param detail decoded {@link AliasConflictDetail}
         * @since 2.1.0
         */
        record LeftAlias(AliasConflictDetail detail) implements SealedConflictState {
        }
    }

    private final Project project;
    private final PreparedSchemaArtifact artifact;
    private final StvnRegistryProfile targetProfile;
    private final StvnRegistryCredentialStore credentialStore;
    private final Optional<String> pendingSupersedesCasHash;
    private final StvnInFlightPublishGuard inFlightGuard;
    private final Consumer<SchemaCatalogEntry> remoteBrowserTrigger;

    private SealedConflictState activeConflictState;
    private boolean serverReportedImmutableSandbox404;

    private final JBLabel headingLabel = new JBLabel();
    private final JBTextArea explanationArea = new JBTextArea(4, 72);
    private final JBTextArea detailsArea = new JBTextArea(6, 72);
    private final WrappingBannerTextArea errorBannerArea = new WrappingBannerTextArea();

    private final JButton compareDiffButton = new JButton();
    private final JButton rebindSandboxButton = new JButton();
    private final JButton evolveEpochButton = new JButton();
    private final JButton navigateAuthoritativeButton = new JButton();

    /**
     * Constructs a {@link StvnConflictResolutionDialog} for a decoded {@link SealedConflictState}.
     *
     * @param project                  active IntelliJ project
     * @param artifact                 validated local schema artifact
     * @param targetProfile            active target registry profile
     * @param credentialStore          OS {@code PasswordSafe} credential store
     * @param pendingSupersedesCasHash optional {@code supersedes_cas_hash} carried from review
     * @param initialConflictState     initial {@code #Right} or {@code #Left} conflict state
     * @param inFlightGuard            per-file concurrent submission guard
     * @param remoteBrowserTrigger     Phase 5C remote browser trigger for rebind receipt balloons
     */
    public StvnConflictResolutionDialog(
        Project project,
        PreparedSchemaArtifact artifact,
        StvnRegistryProfile targetProfile,
        StvnRegistryCredentialStore credentialStore,
        Optional<String> pendingSupersedesCasHash,
        SealedConflictState initialConflictState,
        StvnInFlightPublishGuard inFlightGuard,
        Consumer<SchemaCatalogEntry> remoteBrowserTrigger
    ) {
        super(project, true);
        this.project = Objects.requireNonNull(project, "project must not be null");
        this.artifact = Objects.requireNonNull(artifact, "artifact must not be null");
        this.targetProfile = Objects.requireNonNull(targetProfile, "targetProfile must not be null");
        this.credentialStore = Objects.requireNonNull(credentialStore, "credentialStore must not be null");
        this.pendingSupersedesCasHash = Objects.requireNonNull(
            pendingSupersedesCasHash,
            "pendingSupersedesCasHash must not be null"
        );
        this.activeConflictState = Objects.requireNonNull(
            initialConflictState,
            "initialConflictState must not be null"
        );
        this.inFlightGuard = Objects.requireNonNull(inFlightGuard, "inFlightGuard must not be null");
        this.remoteBrowserTrigger = Objects.requireNonNull(
            remoteBrowserTrigger,
            "remoteBrowserTrigger must not be null"
        );

        configureComponents();
        init();
        refreshFromActiveConflictState();
    }

    @Override
    protected @Nullable JComponent createCenterPanel() {
        JPanel root = new JPanel(new BorderLayout(0, JBUI.scale(10)));
        root.setBorder(JBUI.Borders.empty(8));

        JPanel topStack = new JPanel();
        topStack.setLayout(new BoxLayout(topStack, BoxLayout.Y_AXIS));
        headingLabel.setFont(headingLabel.getFont().deriveFont(Font.BOLD));
        headingLabel.setAlignmentX(0.0f);
        topStack.add(headingLabel);

        JBScrollPane explanationScroll = new JBScrollPane(explanationArea);
        explanationScroll.setBorder(JBUI.Borders.emptyTop(6));
        explanationScroll.setAlignmentX(0.0f);
        topStack.add(explanationScroll);
        root.add(topStack, BorderLayout.NORTH);

        JBScrollPane detailsScroll = new JBScrollPane(detailsArea);
        root.add(detailsScroll, BorderLayout.CENTER);

        JPanel southStack = new JPanel(new BorderLayout(0, JBUI.scale(6)));
        southStack.add(errorBannerArea, BorderLayout.NORTH);

        JPanel actionRow = new JPanel(new FlowLayout(FlowLayout.LEFT, JBUI.scale(8), 0));
        actionRow.add(compareDiffButton);
        actionRow.add(rebindSandboxButton);
        actionRow.add(evolveEpochButton);
        actionRow.add(navigateAuthoritativeButton);
        southStack.add(actionRow, BorderLayout.CENTER);

        root.add(southStack, BorderLayout.SOUTH);
        return root;
    }

    @Override
    protected Action[] createActions() {
        return new Action[]{getCancelAction()};
    }

    /**
     * Returns the current algebraic {@link SealedConflictState} displayed by this dialog.
     *
     * @return active {@code #Right} or {@code #Left} conflict state
     */
    public SealedConflictState getActiveConflictState() {
        return activeConflictState;
    }

    /**
     * Returns the plain-text STE title currently bound to this dialog.
     *
     * @return dialog title text
     */
    public String getConflictTitleText() {
        return getTitle();
    }

    /**
     * Returns the plain-text STE explanation displayed in this dialog.
     *
     * @return explanation text
     */
    public String getExplanationText() {
        return explanationArea.getText();
    }

    /**
     * Returns the structured conflict metadata summary displayed in this dialog.
     *
     * @return structured metadata text
     */
    public String getStructuredDetailsText() {
        return detailsArea.getText();
    }

    /**
     * Returns the inline error banner text (empty when no error is active).
     *
     * @return inline error banner text
     */
    public String getInlineErrorBannerText() {
        return errorBannerArea.isVisible() ? errorBannerArea.getText() : "";
    }

    /**
     * Returns {@code true} when the {@code Replace Draft in Local Sandbox} button is visible and enabled.
     *
     * @return {@code true} strictly on active {@code LOCAL_SANDBOX} {@code #Right} schema conflicts
     */
    public boolean isSandboxRebindEnabled() {
        return rebindSandboxButton.isVisible() && rebindSandboxButton.isEnabled();
    }

    /**
     * Returns {@code true} when the {@code Evolve Schema to Next Nominal Epoch...} button is visible.
     *
     * @return {@code true} on {@code #Right} schema conflicts
     */
    public boolean isEvolveEpochVisible() {
        return evolveEpochButton.isVisible();
    }

    /**
     * Returns {@code true} when {@code Navigate to Existing Authoritative Schema} is visible.
     *
     * @return {@code true} on {@code #Left} alias conflicts
     */
    public boolean isNavigateAuthoritativeVisible() {
        return navigateAuthoritativeButton.isVisible();
    }

    /**
     * Executes the 1-click {@code Compare in Diff Viewer} action against the active conflict's
     * remote Document CAS Hash using {@link StvnDiffViewerLauncher}.
     *
     * @return total {@link RemoteCasDiffOutcome}
     */
    public RemoteCasDiffOutcome executeCompareInDiffNow() {
        clearInlineErrorBanner();
        String remoteSchemaName;
        String remoteCasHash;
        switch (activeConflictState) {
            case SealedConflictState.RightSchema(var detail) -> {
                remoteSchemaName = detail.existingSchemaName();
                remoteCasHash = detail.existingCasHash();
            }
            case SealedConflictState.LeftAlias(var detail) -> {
                remoteSchemaName = detail.existingSchemaName();
                remoteCasHash = detail.casHash();
            }
        }
        RemoteCasDiffOutcome diffOutcome = StvnDiffViewerLauncher.fetchByCasAndShowSideBySideDiff(
            project,
            targetProfile,
            credentialStore,
            remoteSchemaName,
            remoteCasHash,
            artifact
        );
        if (diffOutcome instanceof RemoteCasDiffOutcome.Failed failed) {
            showInlineErrorBanner(failed.errorMessage());
            if (failed.tampered()) {
                StvnRepositoryNotificationHelper.showTransportOrAuthFailure(
                    project,
                    "STVN Remote CAS Verification Blocked",
                    failed.errorMessage()
                );
            }
        }
        return diffOutcome;
    }

    /**
     * Executes {@code PUT /api/v1/sandbox/schemas/{name}} with {@code If-Match-CAS: <existingCasHash>}
     * when targeting a {@code LOCAL_SANDBOX} profile, refreshing the dialog in place if a concurrent
     * {@code #STALE_SANDBOX_CAS} update is returned.
     *
     * @return optional {@link SandboxRebindOutcome} (empty if inapplicable, cancelled, or already in flight)
     */
    public Optional<SandboxRebindOutcome> executeSandboxRebindNow() {
        clearInlineErrorBanner();
        if (!(activeConflictState instanceof SealedConflictState.RightSchema(var detail))) {
            return Optional.empty();
        }
        if (targetProfile.tier() != ProfileEnvironmentTier.LOCAL_SANDBOX || serverReportedImmutableSandbox404) {
            showInlineErrorBanner(
                StvnBundle.message("stvn.registry.conflict.sandbox.disabled", targetProfile.name())
            );
            return Optional.empty();
        }

        Optional<StvnInFlightPublishGuard.Lease> leaseOpt =
            inFlightGuard.tryAcquire(artifact.sourceFile().getPath());
        if (leaseOpt.isEmpty()) {
            StvnRepositoryNotificationHelper.showPublishAlreadyInFlight(
                project,
                artifact.sourceFile().getName()
            );
            return Optional.empty();
        }

        Optional<SandboxRebindOutcome> outcomeOpt;
        StvnInFlightPublishGuard.Lease lease = leaseOpt.get();
        try {
            SandboxRebindOptions options = SandboxRebindOptions.of(
                detail.existingCasHash(),
                Optional.of(artifact.casHash()),
                pendingSupersedesCasHash
            );
            outcomeOpt = dispatchRebindUnderProgress(options);
        } finally {
            lease.close();
        }

        if (outcomeOpt.isEmpty()) {
            return Optional.empty();
        }

        SandboxRebindOutcome outcome = outcomeOpt.get();
        switch (outcome) {
            case SandboxRebindOutcome.Rebound(var receipt) -> {
                StvnPendingLineageService.getInstance(project)
                    .clearPendingSupersedesCas(artifact.sourceFile().getPath());
                Optional<Runnable> browserCallback =
                    Optional.of(() -> remoteBrowserTrigger.accept(receipt.updatedEntry()));
                StvnRepositoryNotificationHelper.showSandboxRebindReceipt(
                    project,
                    targetProfile,
                    receipt,
                    browserCallback
                );
                if (isShowing()) {
                    close(OK_EXIT_CODE);
                }
            }
            case SandboxRebindOutcome.StaleCasPrecondition(var newerDetail) -> {
                this.activeConflictState = new SealedConflictState.RightSchema(newerDetail);
                refreshFromActiveConflictState();
                showInlineErrorBanner(StvnBundle.message(
                    "stvn.registry.conflict.stale.explanation",
                    newerDetail.existingSchemaName(),
                    newerDetail.existingCasHash(),
                    newerDetail.existingCreatedAt().toString()
                ));
            }
            case SandboxRebindOutcome.AliasConflict(var aliasDetail) -> {
                this.activeConflictState = new SealedConflictState.LeftAlias(aliasDetail);
                refreshFromActiveConflictState();
            }
            case SandboxRebindOutcome.SandboxDisabled(var ignoredEndpoint) -> {
                this.serverReportedImmutableSandbox404 = true;
                refreshFromActiveConflictState();
                showInlineErrorBanner(
                    StvnBundle.message("stvn.registry.conflict.sandbox.disabled", targetProfile.name())
                );
            }
            case SandboxRebindOutcome.ValidationRejected(var diagnostics) ->
                showInlineErrorBanner(
                    StvnRepositoryNotificationHelper.formatRemoteDiagnosticsPlainText(
                        artifact.canonicalSchemaName(),
                        artifact.publishableSource(),
                        diagnostics
                    )
                );
            case SandboxRebindOutcome.AuthenticationFailed(var message) ->
                showInlineErrorBanner(StvnRepositoryErrorFormatter.formatAuthenticationFailure(message));
            case SandboxRebindOutcome.DomainForbidden(var domainErr) ->
                showInlineErrorBanner(
                    StvnRepositoryErrorFormatter.formatSandboxRebindDomainForbidden(domainErr)
                );
            case SandboxRebindOutcome.InsecureTransportBlocked(var url) ->
                showInlineErrorBanner(
                    StvnBundle.message("stvn.registry.settings.test.insecure.blocked", url)
                );
            case SandboxRebindOutcome.ServerStorageFailure(var status, var message) ->
                showInlineErrorBanner(
                    StvnRepositoryErrorFormatter.formatServerStorageFailure(status, message)
                );
            case SandboxRebindOutcome.TransportFailure(var endpoint, var reason) ->
                showInlineErrorBanner(
                    StvnRepositoryErrorFormatter.formatTransportFailure(endpoint, reason)
                );
        }
        return Optional.of(outcome);
    }

    /**
     * Executes 1-click Nominal Epoch Evolution pre-seeded with {@code existingCasHash} as
     * {@code supersedes_cas_hash}.
     *
     * @param openPrePublishReviewAfterward {@code true} to immediately launch Pre-Publish Review on the minted file
     * @return total {@link EvolutionOutcome}
     */
    public EvolutionOutcome executeEvolveEpochNow(boolean openPrePublishReviewAfterward) {
        clearInlineErrorBanner();
        Optional<String> explicitPredecessorCas = switch (activeConflictState) {
            case SealedConflictState.RightSchema(var detail) -> Optional.of(detail.existingCasHash());
            case SealedConflictState.LeftAlias(var detail) -> Optional.of(detail.casHash());
        };
        if (isShowing()) {
            close(OK_EXIT_CODE);
        }
        return StvnNominalEpochEvolver.evolveSchema(
            project,
            artifact.sourceFile(),
            explicitPredecessorCas,
            openPrePublishReviewAfterward
        );
    }

    /**
     * Navigates to the authoritative schema claiming {@code casHash} on a {@code #Left :AliasConflictDetail}
     * collision: opens the local workspace file when present in project content roots, or fetches and
     * cryptographically verifies the remote {@code .stvn_d} into a read-only {@code LightVirtualFile}.
     *
     * @return opened local or read-only remote {@link VirtualFile}, or empty on error/cancellation
     */
    public Optional<VirtualFile> executeNavigateToAuthoritativeSchemaNow() {
        clearInlineErrorBanner();
        if (!(activeConflictState instanceof SealedConflictState.LeftAlias(var aliasDetail))) {
            return Optional.empty();
        }

        Optional<VirtualFile> localFileOpt = StvnDiffViewerLauncher.findLocalAuthoritativeSchemaFile(
            project,
            artifact.sourceFile(),
            aliasDetail.existingSchemaName()
        );
        if (localFileOpt.isPresent()) {
            FileEditorManager.getInstance(project).openFile(localFileOpt.get(), true);
            if (isShowing()) {
                close(OK_EXIT_CODE);
            }
            return localFileOpt;
        }

        Optional<SchemaFetchOutcome> fetchedOpt = StvnDiffViewerLauncher.fetchRemoteSchemaByCasUnderProgress(
            project,
            targetProfile,
            credentialStore,
            aliasDetail.casHash()
        );
        if (fetchedOpt.isEmpty()) {
            return Optional.empty();
        }
        return switch (fetchedOpt.get()) {
            case SchemaFetchOutcome.FoundText found -> {
                VirtualFile opened = StvnDiffViewerLauncher.openVerifiedRemoteSchemaInReadOnlyEditor(
                    project,
                    aliasDetail.existingSchemaName(),
                    found.stvnDefsSource()
                );
                if (isShowing()) {
                    close(OK_EXIT_CODE);
                }
                yield Optional.of(opened);
            }
            case SchemaFetchOutcome.TamperedPayloadRejected tampered -> {
                String msg = StvnBundle.message(
                    "stvn.registry.conflict.diff.tampered",
                    tampered.expectedHash(),
                    tampered.computedHash()
                );
                showInlineErrorBanner(msg);
                yield Optional.empty();
            }
            case SchemaFetchOutcome.NotFound notFound -> {
                showInlineErrorBanner(
                    "Authoritative schema CAS '" + notFound.key() + "' was not found on remote registry."
                );
                yield Optional.empty();
            }
            case SchemaFetchOutcome.AuthenticationFailed auth -> {
                showInlineErrorBanner(StvnRepositoryErrorFormatter.formatAuthenticationFailure(auth.message()));
                yield Optional.empty();
            }
            case SchemaFetchOutcome.InsecureTransportBlocked blocked -> {
                showInlineErrorBanner(
                    StvnBundle.message("stvn.registry.settings.test.insecure.blocked", blocked.targetUrl())
                );
                yield Optional.empty();
            }
            case SchemaFetchOutcome.TransportFailure transport -> {
                showInlineErrorBanner(
                    StvnRepositoryErrorFormatter.formatTransportFailure(
                        transport.endpoint(),
                        transport.reason()
                    )
                );
                yield Optional.empty();
            }
            case SchemaFetchOutcome.FoundBinary ignored -> {
                showInlineErrorBanner("Unexpected binary response while fetching authoritative text schema.");
                yield Optional.empty();
            }
            case SchemaFetchOutcome.AmbiguousWireType ambiguous -> {
                showInlineErrorBanner("Ambiguous wire type lookup for '" + ambiguous.error().lookupKey() + "'.");
                yield Optional.empty();
            }
        };
    }

    private void configureComponents() {
        explanationArea.setEditable(false);
        explanationArea.setLineWrap(true);
        explanationArea.setWrapStyleWord(true);
        explanationArea.setOpaque(false);

        detailsArea.setEditable(false);
        detailsArea.setFont(new Font(Font.MONOSPACED, Font.PLAIN, JBUI.scaleFontSize(12.0f)));

        rebindSandboxButton.setText(StvnBundle.message("stvn.registry.conflict.button.rebind"));
        evolveEpochButton.setText(StvnBundle.message("stvn.registry.conflict.button.evolve"));
        navigateAuthoritativeButton.setText(StvnBundle.message("stvn.registry.conflict.button.navigate"));

        compareDiffButton.addActionListener(e -> executeCompareInDiffNow());
        rebindSandboxButton.addActionListener(e -> executeSandboxRebindNow());
        evolveEpochButton.addActionListener(e -> executeEvolveEpochNow(true));
        navigateAuthoritativeButton.addActionListener(e -> executeNavigateToAuthoritativeSchemaNow());
    }

    private void refreshFromActiveConflictState() {
        switch (activeConflictState) {
            case SealedConflictState.RightSchema(var detail) -> {
                boolean stale = detail.conflictKind() == ConflictKind.STALE_SANDBOX_CAS;
                String title = stale
                    ? StvnBundle.message("stvn.registry.conflict.stale.title")
                    : StvnBundle.message("stvn.registry.conflict.schema.title");
                setTitle(title);
                headingLabel.setText(title + " \u2014 " + targetProfile.name());

                String explanation = stale
                    ? StvnBundle.message(
                        "stvn.registry.conflict.stale.explanation",
                        detail.existingSchemaName(),
                        detail.existingCasHash(),
                        detail.existingCreatedAt().toString()
                    )
                    : StvnBundle.message(
                        "stvn.registry.conflict.schema.explanation",
                        detail.existingSchemaName(),
                        detail.existingDomain(),
                        detail.existingCasHash(),
                        detail.existingCreatedAt().toString(),
                        detail.submittedCasHash()
                    );
                explanationArea.setText(explanation);

                detailsArea.setText(
                    "Conflict Kind:          " + detail.conflictKind().name() + "\n"
                        + "Registered Schema Name: " + detail.existingSchemaName() + "\n"
                        + "Registered Domain:      " + detail.existingDomain() + "\n"
                        + "Registered CAS Hash:    " + detail.existingCasHash() + "\n"
                        + "Registered Created At:  " + detail.existingCreatedAt() + "\n"
                        + "Submitted Schema Name:  " + detail.submittedSchemaName() + "\n"
                        + "Submitted CAS Hash:     " + detail.submittedCasHash()
                );

                compareDiffButton.setText(StvnBundle.message("stvn.registry.conflict.button.diff"));
                boolean allowSandboxRebind =
                    targetProfile.tier() == ProfileEnvironmentTier.LOCAL_SANDBOX && !serverReportedImmutableSandbox404;
                rebindSandboxButton.setVisible(targetProfile.tier() == ProfileEnvironmentTier.LOCAL_SANDBOX);
                rebindSandboxButton.setEnabled(allowSandboxRebind);
                evolveEpochButton.setVisible(true);
                evolveEpochButton.setEnabled(true);
                navigateAuthoritativeButton.setVisible(false);
            }
            case SealedConflictState.LeftAlias(var detail) -> {
                String title = StvnBundle.message("stvn.registry.conflict.alias.title");
                setTitle(title);
                headingLabel.setText(title + " \u2014 " + targetProfile.name());

                explanationArea.setText(StvnBundle.message(
                    "stvn.registry.conflict.alias.explanation",
                    detail.casHash(),
                    detail.submittedSchemaName(),
                    detail.existingSchemaName()
                ));

                detailsArea.setText(
                    "Conflict Kind:              ALIAS_CONFLICT (1:1 Nominal Bijectivity)\n"
                        + "Submitted Schema Name:      " + detail.submittedSchemaName() + "\n"
                        + "Authoritative Schema Name:  " + detail.existingSchemaName() + "\n"
                        + "Shared Document CAS Hash:   " + detail.casHash()
                );

                compareDiffButton.setText(StvnBundle.message("stvn.registry.conflict.button.diff.alias"));
                rebindSandboxButton.setVisible(false);
                evolveEpochButton.setVisible(false);
                navigateAuthoritativeButton.setVisible(true);
                navigateAuthoritativeButton.setEnabled(true);
            }
        }
    }

    private Optional<SandboxRebindOutcome> dispatchRebindUnderProgress(SandboxRebindOptions options) {
        Application app = ApplicationManager.getApplication();
        if (app == null || app.isUnitTestMode() || !app.isDispatchThread()) {
            return Optional.of(executeRebindDirect(options, () -> Thread.currentThread().isInterrupted()));
        }

        AtomicReference<Optional<SandboxRebindOutcome>> resultRef = new AtomicReference<>(Optional.empty());
        String progressTitle = StvnBundle.message(
            "stvn.registry.conflict.rebind.progress",
            artifact.canonicalSchemaName()
        );
        boolean completed = ProgressManager.getInstance().runProcessWithProgressSynchronously(
            () -> {
                ProgressIndicator indicator = ProgressManager.getInstance().getProgressIndicator();
                BooleanSupplier cancelled = indicator != null
                    ? indicator::isCanceled
                    : () -> Thread.currentThread().isInterrupted();
                SandboxRebindOutcome outcome = executeRebindDirect(options, cancelled);
                if (indicator == null || !indicator.isCanceled()) {
                    resultRef.set(Optional.of(outcome));
                }
            },
            progressTitle,
            true,
            project
        );
        return completed ? resultRef.get() : Optional.empty();
    }

    private SandboxRebindOutcome executeRebindDirect(
        SandboxRebindOptions options,
        BooleanSupplier isCancelled
    ) {
        try (StvnSchemaRegistryClient client =
                 StvnRegistryClientFactory.createClient(targetProfile, credentialStore)) {
            return client.rebindSandboxDraft(
                artifact.canonicalSchemaName(),
                artifact.publishableSource(),
                options,
                isCancelled
            );
        }
    }

    private void showInlineErrorBanner(String plainErrorMessage) {
        String trimmed = plainErrorMessage.trim();
        if (trimmed.isEmpty()) {
            clearInlineErrorBanner();
            return;
        }
        errorBannerArea.setText(trimmed);
        errorBannerArea.setVisible(true);
        errorBannerArea.revalidate();
        errorBannerArea.repaint();
    }

    private void clearInlineErrorBanner() {
        errorBannerArea.setText("");
        errorBannerArea.setVisible(false);
        errorBannerArea.revalidate();
        errorBannerArea.repaint();
    }

    @NullUnmarked
    private static final class WrappingBannerTextArea extends JBTextArea {
        WrappingBannerTextArea() {
            super(1, 0);
            setEditable(false);
            setLineWrap(true);
            setWrapStyleWord(true);
            setOpaque(false);
            setFocusable(false);
            setFont(JBUI.Fonts.label());
            setForeground(JBColor.RED);
            setBorder(JBUI.Borders.empty(2, 0, 2, 0));
            setVisible(false);
        }

        @Override
        public Dimension getPreferredSize() {
            int boundedWidth = JBUI.scale(ERROR_BANNER_BOUNDED_WIDTH_PX);
            int wrapWidth = getWidth() > 0 ? getWidth() : boundedWidth;
            Insets insets = getInsets();
            int contentWidth = Math.max(1, wrapWidth - insets.left - insets.right);
            TextUI textUi = getUI();
            View rootView = textUi != null ? textUi.getRootView(this) : null;
            if (rootView != null) {
                rootView.setSize((float) contentWidth, Float.MAX_VALUE);
                int prefHeight = (int) Math.ceil(rootView.getPreferredSpan(View.Y_AXIS))
                    + insets.top + insets.bottom;
                return new Dimension(boundedWidth, Math.max(JBUI.scale(22), prefHeight));
            }
            Dimension base = super.getPreferredSize();
            return new Dimension(boundedWidth, base.height);
        }

        @Override
        public Dimension getMinimumSize() {
            Dimension pref = getPreferredSize();
            return new Dimension(JBUI.scale(200), pref.height);
        }
    }
}
