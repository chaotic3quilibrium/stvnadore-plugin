package org.stvnadore.plugin.repository;

import com.intellij.notification.Notification;
import com.intellij.notification.NotificationAction;
import com.intellij.notification.NotificationGroup;
import com.intellij.notification.NotificationGroupManager;
import com.intellij.notification.NotificationType;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.fileEditor.OpenFileDescriptor;
import com.intellij.openapi.ide.CopyPasteManager;
import com.intellij.openapi.options.ShowSettingsUtil;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.openapi.vfs.VirtualFile;
import org.jspecify.annotations.NullMarked;
import org.stvnadore.core.StvnDiagnostic;
import org.stvnadore.core.StvnSourceOffsets;
import org.stvnadore.plugin.StvnBundle;
import org.stvnadore.plugin.settings.StvnRegistryProfile;
import org.stvnadore.plugin.settings.StvnRegistrySettingsConfigurable;
import org.stvnadore.repository.protocol.AliasConflictDetail;
import org.stvnadore.repository.protocol.CompileDiagnostic;
import org.stvnadore.repository.protocol.DiagnosticSpan;
import org.stvnadore.repository.protocol.DomainForbiddenError;
import org.stvnadore.repository.protocol.DryRunVerdict;
import org.stvnadore.repository.protocol.SandboxRebindReceipt;
import org.stvnadore.repository.protocol.SchemaCatalogEntry;
import org.stvnadore.repository.protocol.SchemaConflictDetail;

import java.awt.datatransfer.StringSelection;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Balloon notification presenter for STVN Schema Registry pre-flight, configuration, dry-run,
 * publication receipt, sandbox rebind, and nominal epoch evolution operations.
 * <p>
 * Escapes all dynamic content via {@link StringUtil#escapeXmlEntities(String)}, omits raw
 * {@code shapeSignature} bloat, formats unlocated {@code #None} diagnostics cleanly without
 * {@code -1:-1} prefixes, projects located {@code 0}-based USV spans to UTF-16 editor offsets via
 * {@link StvnSourceOffsets}, and attaches {@code Copy CAS Hash}, {@code Copy CAS URI}, and
 * Phase 5C {@code Open in Remote Browser} actions.
 *
 * @since 2.1.0
 */
@NullMarked
public final class StvnRepositoryNotificationHelper {

    /** Canonical notification group identifier registered in {@code META-INF/plugin.xml}. */
    public static final String NOTIFICATION_GROUP_ID = "STVN Schema Registry";

    /**
     * Immutable snapshot of the most recent notification emitted by {@link StvnRepositoryNotificationHelper},
     * exposed for deterministic verification in headless platform tests.
     *
     * @param title        plain-text notification title
     * @param htmlContent  escaped HTML body content
     * @param type         notification severity
     * @param actions      ordered attached {@link AnAction} links
     * @param notification underlying platform notification, when created
     * @since 2.1.0
     */
    public record EmittedNotificationSnapshot(
        String title,
        String htmlContent,
        NotificationType type,
        List<AnAction> actions,
        Optional<Notification> notification
    ) {
        /**
         * Defensively freezes the action list.
         *
         * @param title        notification title
         * @param htmlContent  HTML body
         * @param type         notification type
         * @param actions      attached actions
         * @param notification underlying platform notification, when created
         */
        public EmittedNotificationSnapshot {
            actions = List.copyOf(actions);
        }
    }

    private static final AtomicReference<Optional<EmittedNotificationSnapshot>> LAST_EMITTED =
        new AtomicReference<>(Optional.empty());

    private StvnRepositoryNotificationHelper() {
    }

    /**
     * Clears the recorded last-notification test snapshot.
     */
    public static void clearLastNotificationSnapshot() {
        LAST_EMITTED.set(Optional.empty());
    }

    /**
     * Returns the most recently emitted notification snapshot, if any.
     *
     * @return optional notification snapshot
     */
    public static Optional<EmittedNotificationSnapshot> getLastNotificationSnapshot() {
        return LAST_EMITTED.get();
    }

    /**
     * Builds the canonical REST CAS retrieval URI for {@code casHash} on {@code profile}.
     *
     * @param profile target registry profile
     * @param casHash 64-character lowercase SHA-256 Document CAS Hash
     * @return canonical {@code /api/v1/schemas/cas/<casHash>} URI string
     */
    public static String buildCasEndpointUri(StvnRegistryProfile profile, String casHash) {
        String base = profile.baseUrl().trim();
        while (base.endsWith("/")) {
            base = base.substring(0, base.length() - 1);
        }
        return base + "/api/v1/schemas/cas/" + casHash.trim();
    }

    /**
     * Displays a non-disruptive warning balloon when a duplicate publish or sandbox rebind request
     * is invoked while {@code schemaFileName} already has a network submission in flight.
     *
     * @param project        active IntelliJ project
     * @param schemaFileName active schema filename
     */
    public static void showPublishAlreadyInFlight(Project project, String schemaFileName) {
        emitNotification(
            project,
            StvnBundle.message("stvn.registry.publish.inflight.title"),
            StringUtil.escapeXmlEntities(
                StvnBundle.message("stvn.registry.publish.inflight.body", schemaFileName)
            ),
            NotificationType.WARNING,
            List.of()
        );
    }

    /**
     * Displays an XML-escaped {@code HTTP 201 Created} schema publication receipt balloon.
     *
     * @param project                   active IntelliJ project
     * @param profile                   target registry profile
     * @param entry                     registered catalog entry
     * @param openInRemoteBrowserAction optional Phase 5C browser action callback
     */
    public static void showPublishCreatedReceipt(
        Project project,
        StvnRegistryProfile profile,
        SchemaCatalogEntry entry,
        Optional<Runnable> openInRemoteBrowserAction
    ) {
        String html = buildCatalogEntryReceiptHtml(
            "Published schema",
            profile,
            entry,
            Optional.empty(),
            entry.warningsCount(),
            false
        );
        emitNotification(
            project,
            StvnBundle.message("stvn.registry.receipt.created.title"),
            html,
            NotificationType.INFORMATION,
            buildReceiptActions(project, profile, entry.casHash(), openInRemoteBrowserAction)
        );
    }

    /**
     * Displays an XML-escaped {@code HTTP 200 OK} idempotent schema match receipt balloon.
     *
     * @param project                   active IntelliJ project
     * @param profile                   target registry profile
     * @param entry                     existing matching catalog entry
     * @param openInRemoteBrowserAction optional Phase 5C browser action callback
     */
    public static void showPublishIdempotentReceipt(
        Project project,
        StvnRegistryProfile profile,
        SchemaCatalogEntry entry,
        Optional<Runnable> openInRemoteBrowserAction
    ) {
        String html = buildCatalogEntryReceiptHtml(
            "Verified existing schema",
            profile,
            entry,
            Optional.empty(),
            entry.warningsCount(),
            false
        );
        emitNotification(
            project,
            StvnBundle.message("stvn.registry.receipt.idempotent.title"),
            html,
            NotificationType.INFORMATION,
            buildReceiptActions(project, profile, entry.casHash(), openInRemoteBrowserAction)
        );
    }

    /**
     * Displays an advisory {@code NotificationType.WARNING} balloon for {@code HTTP 202 Accepted}
     * ({@code CAS Durable, Index Pending}).
     *
     * @param project                   active IntelliJ project
     * @param profile                   target registry profile
     * @param entry                     durable catalog entry awaiting relational projection
     * @param openInRemoteBrowserAction optional Phase 5C browser action callback
     */
    public static void showPublishIndexingDeferredReceipt(
        Project project,
        StvnRegistryProfile profile,
        SchemaCatalogEntry entry,
        Optional<Runnable> openInRemoteBrowserAction
    ) {
        String html = buildCatalogEntryReceiptHtml(
            "Stored durable 2/64 CAS artifact for",
            profile,
            entry,
            Optional.empty(),
            entry.warningsCount(),
            true
        );
        emitNotification(
            project,
            StvnBundle.message("stvn.registry.receipt.deferred.title"),
            html,
            NotificationType.WARNING,
            buildReceiptActions(project, profile, entry.casHash(), openInRemoteBrowserAction)
        );
    }

    /**
     * Displays an XML-escaped {@code HTTP 200 OK} {@code Local Sandbox Draft Replaced} receipt balloon.
     *
     * @param project                   active IntelliJ project
     * @param profile                   target local sandbox profile
     * @param receipt                   decoded sandbox rebind receipt
     * @param openInRemoteBrowserAction optional Phase 5C browser action callback
     */
    public static void showSandboxRebindReceipt(
        Project project,
        StvnRegistryProfile profile,
        SandboxRebindReceipt receipt,
        Optional<Runnable> openInRemoteBrowserAction
    ) {
        SchemaCatalogEntry updated = receipt.updatedEntry();
        int effectiveWarningsCount = Math.max(updated.warningsCount(), receipt.warnings().size());
        String html = buildCatalogEntryReceiptHtml(
            "Replaced Local Sandbox draft",
            profile,
            updated,
            Optional.of(receipt.previousCasHash()),
            effectiveWarningsCount,
            false
        );
        emitNotification(
            project,
            StvnBundle.message("stvn.registry.receipt.rebound.title"),
            html,
            NotificationType.INFORMATION,
            buildReceiptActions(project, profile, updated.casHash(), openInRemoteBrowserAction)
        );
    }

    /**
     * Displays an XML-escaped confirmation balloon when Nominal Epoch Evolution creates a sibling schema file.
     *
     * @param project               active IntelliJ project
     * @param createdFileName       minted sibling schema filename
     * @param recordedSupersedesCas recorded predecessor Document CAS Hash, if any
     */
    public static void showEpochEvolutionSucceeded(
        Project project,
        String createdFileName,
        Optional<String> recordedSupersedesCas
    ) {
        String body = recordedSupersedesCas.isPresent()
            ? StvnBundle.message(
                "stvn.registry.epoch.success.body.with.lineage",
                createdFileName,
                recordedSupersedesCas.get()
            )
            : StvnBundle.message("stvn.registry.epoch.success.body.no.lineage", createdFileName);
        emitNotification(
            project,
            StvnBundle.message("stvn.registry.epoch.success.title"),
            StringUtil.escapeXmlEntities(body),
            NotificationType.INFORMATION,
            List.of()
        );
    }

    /**
     * Displays an XML-escaped error balloon when Nominal Epoch Evolution fails pre-flight checks.
     *
     * @param project     active IntelliJ project
     * @param plainReason Simplified Technical English rejection message
     */
    public static void showEpochEvolutionRejected(Project project, String plainReason) {
        emitNotification(
            project,
            StvnBundle.message("stvn.registry.epoch.failed.title"),
            StringUtil.escapeXmlEntities(plainReason),
            NotificationType.ERROR,
            List.of()
        );
    }

    /**
     * Displays the {@code STVN Schema Pre-Flight Failed} error balloon listing all projected
     * Gate 1 and Gate 2 diagnostics and attaching clickable {@code [Open <file> at Line L:C]} actions.
     *
     * @param project  active IntelliJ project
     * @param rejected rejected pre-flight evaluation outcome
     */
    public static void showPreFlightRejected(
        Project project,
        PreFlightEvaluationOutcome.Rejected rejected
    ) {
        String title = StvnBundle.message("stvn.registry.publish.preflight.failed.title");
        String escapedEntryName = StringUtil.escapeXmlEntities(rejected.entryFile().getName());
        StringBuilder html = new StringBuilder();
        html.append(StringUtil.escapeXmlEntities(
            StvnBundle.message(
                "stvn.registry.publish.preflight.failed.header",
                rejected.entryFile().getName(),
                Integer.toString(rejected.errors().size())
            )
        ));
        html.append("<br/>");

        List<AnAction> actions = new ArrayList<>();
        for (ProjectedDiagnostic item : rejected.errors()) {
            StvnDiagnostic diag = item.diagnostic();
            String escapedFile = StringUtil.escapeXmlEntities(item.displayFileName());
            String suffix = formatDiagnosticCodeSuffix(diag);
            html.append("&bull; <code>")
                .append(escapedFile)
                .append(':')
                .append(item.editorLine1Based())
                .append(':')
                .append(item.editorColumn1Based())
                .append("</code> ")
                .append(StringUtil.escapeXmlEntities(diag.message()));
            if (!suffix.isEmpty()) {
                html.append(" <code>").append(StringUtil.escapeXmlEntities(suffix)).append("</code>");
            }
            html.append("<br/>");

            if (item.targetFile().isPresent()) {
                VirtualFile targetVf = item.targetFile().get();
                int targetUtf16Offset = item.utf16StartOffset();
                String actionLabel = StvnBundle.message(
                    "stvn.registry.publish.preflight.open.location",
                    item.displayFileName(),
                    Integer.toString(item.editorLine1Based()),
                    Integer.toString(item.editorColumn1Based())
                );
                actions.add(NotificationAction.createSimple(actionLabel, () -> {
                    if (!project.isDisposed() && targetVf.isValid()) {
                        new OpenFileDescriptor(project, targetVf, targetUtf16Offset).navigate(true);
                    }
                }));
            }
        }
        if (rejected.errors().isEmpty()) {
            html.append("&bull; Schema validation rejected <code>").append(escapedEntryName).append("</code>.");
        }
        emitNotification(project, title, html.toString(), NotificationType.ERROR, actions);
    }

    /**
     * Displays a configuration remediation balloon with a {@code Configure Registries...} action.
     *
     * @param project      active IntelliJ project
     * @param title        plain-text balloon title
     * @param plainMessage plain-text STE remediation message
     * @param severity     balloon severity
     */
    public static void showRegistryConfigurationRequired(
        Project project,
        String title,
        String plainMessage,
        NotificationType severity
    ) {
        showRegistryConfigurationRequired(project, title, plainMessage, severity, Optional.empty());
    }

    /**
     * Displays a configuration or transport remediation balloon with {@code Configure Registries...}
     * and an optional {@code Review & Retry...} action.
     *
     * @param project              active IntelliJ project
     * @param title                plain-text balloon title
     * @param plainMessage         plain-text STE remediation message
     * @param severity             balloon severity
     * @param reviewAndRetryAction optional callback opening {@code StvnPrePublishReviewDialog}
     */
    public static void showRegistryConfigurationRequired(
        Project project,
        String title,
        String plainMessage,
        NotificationType severity,
        Optional<Runnable> reviewAndRetryAction
    ) {
        List<AnAction> actions = new ArrayList<>(2);
        reviewAndRetryAction.ifPresent(retry -> actions.add(
            NotificationAction.createSimple(
                StvnBundle.message("stvn.registry.publish.review.action"),
                () -> {
                    if (!project.isDisposed()) {
                        retry.run();
                    }
                }
            )
        ));
        actions.add(NotificationAction.createSimple(
            StvnBundle.message("stvn.registry.publish.configure.action"),
            () -> {
                if (!project.isDisposed()) {
                    ShowSettingsUtil.getInstance().showSettingsDialog(
                        project,
                        StvnRegistrySettingsConfigurable.class
                    );
                }
            }
        ));
        emitNotification(
            project,
            title,
            StringUtil.escapeXmlEntities(plainMessage),
            severity,
            actions
        );
    }

    /**
     * Displays a side-effect-free Phase 5A dry-run readiness notification.
     *
     * @param project  active IntelliJ project
     * @param artifact validated local schema artifact
     * @param profile  active target registry profile
     * @param verdict  remote dry-run verdict
     */
    public static void showDryRunReady(
        Project project,
        PreparedSchemaArtifact artifact,
        StvnRegistryProfile profile,
        DryRunVerdict verdict
    ) {
        String verdictLabel = verdict.wouldCreate() ? "201 Created (New Entry)" : "200 OK (Idempotent Match)";
        String body = StvnBundle.message(
            "stvn.registry.publish.dryrun.ready.body",
            artifact.canonicalSchemaName(),
            artifact.casHash(),
            verdictLabel,
            profile.name()
        );
        emitNotification(
            project,
            StvnBundle.message("stvn.registry.publish.dryrun.ready.title"),
            StringUtil.escapeXmlEntities(body),
            NotificationType.INFORMATION,
            List.of()
        );
    }

    /**
     * Displays a remote dry-run {@code HTTP 409} schema conflict notification.
     *
     * @param project  active IntelliJ project
     * @param conflict decoded schema conflict payload
     */
    public static void showDryRunSchemaConflict(Project project, SchemaConflictDetail conflict) {
        String html = "Schema <code>" + StringUtil.escapeXmlEntities(conflict.submittedSchemaName())
            + "</code> conflicts with existing registered CAS <code>"
            + StringUtil.escapeXmlEntities(conflict.existingCasHash())
            + "</code> (submitted CAS <code>"
            + StringUtil.escapeXmlEntities(conflict.submittedCasHash())
            + "</code>).";
        emitNotification(
            project,
            "STVN Registry Conflict Detected (409)",
            html,
            NotificationType.WARNING,
            List.of()
        );
    }

    /**
     * Displays a remote dry-run {@code HTTP 409} nominal alias conflict notification.
     *
     * @param project  active IntelliJ project
     * @param conflict decoded alias conflict payload
     */
    public static void showDryRunAliasConflict(Project project, AliasConflictDetail conflict) {
        String html = "Document CAS <code>" + StringUtil.escapeXmlEntities(conflict.casHash())
            + "</code> is already registered under <code>"
            + StringUtil.escapeXmlEntities(conflict.existingSchemaName())
            + "</code> (submitted as <code>"
            + StringUtil.escapeXmlEntities(conflict.submittedSchemaName())
            + "</code>).";
        emitNotification(
            project,
            "STVN Nominal Alias Conflict Detected (409)",
            html,
            NotificationType.WARNING,
            List.of()
        );
    }

    /**
     * Displays a remote {@code HTTP 422} validation rejection notification escaping all diagnostics.
     *
     * @param project     active IntelliJ project
     * @param schemaName  submitted canonical schema name
     * @param diagnostics remote compile diagnostics
     */
    public static void showRemoteValidationRejected(
        Project project,
        String schemaName,
        List<CompileDiagnostic> diagnostics
    ) {
        showRemoteValidationRejected(project, Optional.empty(), schemaName, diagnostics, Optional.empty());
    }

    /**
     * Displays a remote {@code HTTP 422} validation rejection notification, omitting {@code -1:-1}
     * coordinates on {@code #None} unlocated spans and projecting located {@code #Some} {@code 0}-based
     * USV spans to UTF-16 editor offsets via {@link StvnSourceOffsets}.
     *
     * @param project              active IntelliJ project
     * @param artifactOpt          optional local artifact used for {@link StvnSourceOffsets} projection
     * @param schemaName           submitted canonical schema name
     * @param diagnostics          remote compile diagnostics
     * @param reviewAndRetryAction optional callback opening {@code StvnPrePublishReviewDialog}
     */
    public static void showRemoteValidationRejected(
        Project project,
        Optional<PreparedSchemaArtifact> artifactOpt,
        String schemaName,
        List<CompileDiagnostic> diagnostics,
        Optional<Runnable> reviewAndRetryAction
    ) {
        String sourceText = artifactOpt.map(PreparedSchemaArtifact::publishableSource).orElse("");
        StvnSourceOffsets offsets = StvnSourceOffsets.fromSource(sourceText);

        StringBuilder html = new StringBuilder();
        html.append("Remote registry rejected <code>")
            .append(StringUtil.escapeXmlEntities(schemaName))
            .append("</code> with ")
            .append(diagnostics.size())
            .append(" diagnostic error(s):<br/>");

        List<AnAction> actions = new ArrayList<>();
        reviewAndRetryAction.ifPresent(retry -> actions.add(
            NotificationAction.createSimple(
                StvnBundle.message("stvn.registry.publish.review.action"),
                () -> {
                    if (!project.isDisposed()) {
                        retry.run();
                    }
                }
            )
        ));

        for (CompileDiagnostic diag : diagnostics) {
            html.append("&bull; ");
            if (diag.span().isPresent()) {
                DiagnosticSpan span = diag.span().get();
                int line1Based;
                int col1Based;
                int utf16Start;
                if (!sourceText.isEmpty()) {
                    int clampedUsv = Math.max(0, Math.min(span.startOffset(), offsets.codePointLength()));
                    StvnSourceOffsets.LineColumn lc = offsets.lineAndColumnAtCodePoint(clampedUsv);
                    line1Based = lc.line();
                    col1Based = lc.column() + 1;
                    utf16Start = offsets.codePointToUtf16Offset(clampedUsv);
                } else {
                    line1Based = span.line();
                    col1Based = span.column() + 1;
                    utf16Start = 0;
                }
                html.append("<code>")
                    .append(StringUtil.escapeXmlEntities(schemaName))
                    .append(':')
                    .append(line1Based)
                    .append(':')
                    .append(col1Based)
                    .append("</code> ");

                if (artifactOpt.isPresent()
                        && !artifactOpt.get().modularInput()
                        && artifactOpt.get().sourceFile().isValid()) {
                    VirtualFile targetVf = artifactOpt.get().sourceFile();
                    String actionLabel = StvnBundle.message(
                        "stvn.registry.publish.preflight.open.location",
                        targetVf.getName(),
                        Integer.toString(line1Based),
                        Integer.toString(col1Based)
                    );
                    actions.add(NotificationAction.createSimple(actionLabel, () -> {
                        if (!project.isDisposed() && targetVf.isValid()) {
                            new OpenFileDescriptor(project, targetVf, utf16Start).navigate(true);
                        }
                    }));
                }
            }
            html.append(StringUtil.escapeXmlEntities(diag.message()));
            String tag = formatCompileDiagnosticCodeSuffix(diag);
            if (!tag.isEmpty()) {
                html.append(" <code>").append(StringUtil.escapeXmlEntities(tag)).append("</code>");
            }
            html.append("<br/>");
        }
        emitNotification(
            project,
            "STVN Remote Validation Rejected (422)",
            html.toString(),
            NotificationType.ERROR,
            actions
        );
    }

    /**
     * Formats a list of wire {@link CompileDiagnostic} entries as plain Simplified Technical English
     * lines (without {@code -1:-1} prefixes on {@code #None} spans and with {@link StvnSourceOffsets}
     * UTF-16 projection on {@code #Some} spans) for inline dialog display.
     *
     * @param schemaName        canonical schema filename
     * @param publishableSource local publishable {@code .stvn_d} source text
     * @param diagnostics       wire compile diagnostics
     * @return formatted plain-text diagnostic summary
     */
    public static String formatRemoteDiagnosticsPlainText(
        String schemaName,
        String publishableSource,
        List<CompileDiagnostic> diagnostics
    ) {
        StvnSourceOffsets offsets = StvnSourceOffsets.fromSource(publishableSource);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < diagnostics.size(); i++) {
            if (i > 0) {
                sb.append('\n');
            }
            CompileDiagnostic diag = diagnostics.get(i);
            if (diag.span().isPresent()) {
                DiagnosticSpan span = diag.span().get();
                int line1Based;
                int col1Based;
                if (!publishableSource.isEmpty()) {
                    int clampedUsv = Math.max(0, Math.min(span.startOffset(), offsets.codePointLength()));
                    StvnSourceOffsets.LineColumn lc = offsets.lineAndColumnAtCodePoint(clampedUsv);
                    line1Based = lc.line();
                    col1Based = lc.column() + 1;
                } else {
                    line1Based = span.line();
                    col1Based = span.column() + 1;
                }
                sb.append(schemaName).append(':').append(line1Based).append(':').append(col1Based).append(' ');
            }
            sb.append(diag.message());
            String tag = formatCompileDiagnosticCodeSuffix(diag);
            if (!tag.isEmpty()) {
                sb.append(' ').append(tag);
            }
        }
        return sb.toString();
    }

    /**
     * Displays a remote {@code HTTP 403} domain authorization failure notification.
     *
     * @param project active IntelliJ project
     * @param error   decoded domain forbidden payload
     */
    public static void showDomainForbidden(Project project, DomainForbiddenError error) {
        showDomainForbidden(project, error, Optional.empty());
    }

    /**
     * Displays a remote {@code HTTP 403} domain authorization failure notification with an optional
     * {@code Review & Retry...} action.
     *
     * @param project              active IntelliJ project
     * @param error                decoded domain forbidden payload
     * @param reviewAndRetryAction optional callback opening {@code StvnPrePublishReviewDialog}
     */
    public static void showDomainForbidden(
        Project project,
        DomainForbiddenError error,
        Optional<Runnable> reviewAndRetryAction
    ) {
        String html = "Principal <code>" + StringUtil.escapeXmlEntities(error.principalId())
            + "</code> is not authorized to publish domain <code>"
            + StringUtil.escapeXmlEntities(error.attemptedDomain())
            + "</code>: "
            + StringUtil.escapeXmlEntities(error.message());
        List<AnAction> actions = new ArrayList<>(2);
        reviewAndRetryAction.ifPresent(retry -> actions.add(
            NotificationAction.createSimple(
                StvnBundle.message("stvn.registry.publish.review.action"),
                () -> {
                    if (!project.isDisposed()) {
                        retry.run();
                    }
                }
            )
        ));
        actions.add(NotificationAction.createSimple(
            StvnBundle.message("stvn.registry.publish.configure.action"),
            () -> {
                if (!project.isDisposed()) {
                    ShowSettingsUtil.getInstance().showSettingsDialog(
                        project,
                        StvnRegistrySettingsConfigurable.class
                    );
                }
            }
        ));
        emitNotification(
            project,
            "STVN Registry Domain Forbidden (403)",
            html,
            NotificationType.ERROR,
            actions
        );
    }

    /**
     * Displays a transport, authentication, or storage failure notification with a settings link.
     *
     * @param project      active IntelliJ project
     * @param title        plain-text balloon title
     * @param plainMessage plain-text STE error message
     */
    public static void showTransportOrAuthFailure(
        Project project,
        String title,
        String plainMessage
    ) {
        showRegistryConfigurationRequired(project, title, plainMessage, NotificationType.ERROR, Optional.empty());
    }

    /**
     * Displays a transport, authentication, or storage failure notification with {@code Review & Retry...}
     * and {@code Configure Registries...} actions.
     *
     * @param project              active IntelliJ project
     * @param title                plain-text balloon title
     * @param plainMessage         plain-text STE error message
     * @param reviewAndRetryAction optional callback opening {@code StvnPrePublishReviewDialog}
     */
    public static void showTransportOrAuthFailure(
        Project project,
        String title,
        String plainMessage,
        Optional<Runnable> reviewAndRetryAction
    ) {
        showRegistryConfigurationRequired(project, title, plainMessage, NotificationType.ERROR, reviewAndRetryAction);
    }

    private static String buildCatalogEntryReceiptHtml(
        String actionPrefix,
        StvnRegistryProfile profile,
        SchemaCatalogEntry entry,
        Optional<String> previousCasHash,
        int effectiveWarningsCount,
        boolean indexPending
    ) {
        StringBuilder html = new StringBuilder();
        html.append(StringUtil.escapeXmlEntities(actionPrefix))
            .append(" <code>")
            .append(StringUtil.escapeXmlEntities(entry.schemaName()))
            .append("</code> (domain <code>")
            .append(StringUtil.escapeXmlEntities(entry.domain()))
            .append("</code>) on <b>")
            .append(StringUtil.escapeXmlEntities(profile.name()))
            .append("</b>.<br/>Document CAS Hash: <code>")
            .append(StringUtil.escapeXmlEntities(entry.casHash()))
            .append("</code>");
        if (previousCasHash.isPresent()) {
            html.append("<br/>Previous Sandbox CAS Hash: <code>")
                .append(StringUtil.escapeXmlEntities(previousCasHash.get()))
                .append("</code>");
        }
        if (entry.supersedesCasHash().isPresent()) {
            html.append("<br/>Supersedes CAS Hash: <code>")
                .append(StringUtil.escapeXmlEntities(entry.supersedesCasHash().get()))
                .append("</code>");
        }
        if (effectiveWarningsCount > 0) {
            html.append("<br/>Non-blocking compiler warnings: <b>")
                .append(effectiveWarningsCount)
                .append("</b>");
        }
        if (indexPending) {
            html.append("<br/>CAS artifact is durable on disk; relational catalog indexing is pending background sweep.");
        }
        return html.toString();
    }

    private static List<AnAction> buildReceiptActions(
        Project project,
        StvnRegistryProfile profile,
        String casHash,
        Optional<Runnable> openInRemoteBrowserAction
    ) {
        List<AnAction> actions = new ArrayList<>(3);
        String trimmedCas = casHash.trim();
        String casUri = buildCasEndpointUri(profile, trimmedCas);

        actions.add(NotificationAction.createSimple(
            StvnBundle.message("stvn.registry.receipt.copy.hash"),
            () -> CopyPasteManager.getInstance().setContents(new StringSelection(trimmedCas))
        ));
        actions.add(NotificationAction.createSimple(
            StvnBundle.message("stvn.registry.receipt.copy.uri"),
            () -> CopyPasteManager.getInstance().setContents(new StringSelection(casUri))
        ));
        openInRemoteBrowserAction.ifPresent(openBrowser -> actions.add(
            NotificationAction.createSimple(
                StvnBundle.message("stvn.registry.receipt.open.browser"),
                () -> {
                    if (!project.isDisposed()) {
                        openBrowser.run();
                    }
                }
            )
        ));
        return List.copyOf(actions);
    }

    private static String formatCompileDiagnosticCodeSuffix(CompileDiagnostic diag) {
        String code = diag.canonicalCode().orElse("");
        String sym = diag.symbolicId().orElse("");
        if (!code.isEmpty() && !sym.isEmpty()) {
            return "[stvn-core:" + code + "-" + sym + "]";
        }
        if (!code.isEmpty()) {
            return "[stvn-core:" + code + "]";
        }
        if (!sym.isEmpty()) {
            return "[stvn-core:" + sym + "]";
        }
        return "";
    }

    private static String formatDiagnosticCodeSuffix(StvnDiagnostic diagnostic) {
        String code = diagnostic.canonicalCode().orElse("");
        String symbolic = diagnostic.symbolicId().or(() -> diagnostic.errorCode()).orElse("");
        if (!code.isEmpty() && !symbolic.isEmpty()) {
            return "[stvn-core:" + code + "-" + symbolic + "]";
        }
        if (!code.isEmpty()) {
            return "[stvn-core:" + code + "]";
        }
        if (!symbolic.isEmpty()) {
            return "[stvn-core:" + symbolic + "]";
        }
        return "";
    }

    private static void emitNotification(
        Project project,
        String title,
        String escapedHtmlContent,
        NotificationType type,
        List<AnAction> actions
    ) {
        NotificationGroup group = NotificationGroupManager.getInstance()
            .getNotificationGroup(NOTIFICATION_GROUP_ID);
        if (group == null) {
            LAST_EMITTED.set(Optional.of(
                new EmittedNotificationSnapshot(title, escapedHtmlContent, type, actions, Optional.empty())
            ));
            return;
        }
        Notification notification = group.createNotification(title, escapedHtmlContent, type);
        for (AnAction action : actions) {
            notification.addAction(action);
        }
        LAST_EMITTED.set(Optional.of(
            new EmittedNotificationSnapshot(title, escapedHtmlContent, type, actions, Optional.of(notification))
        ));
        notification.notify(project);
    }
}
