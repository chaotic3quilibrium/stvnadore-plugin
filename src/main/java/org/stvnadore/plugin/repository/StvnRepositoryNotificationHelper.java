package org.stvnadore.plugin.repository;

import com.intellij.notification.Notification;
import com.intellij.notification.NotificationAction;
import com.intellij.notification.NotificationGroup;
import com.intellij.notification.NotificationGroupManager;
import com.intellij.notification.NotificationType;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.fileEditor.OpenFileDescriptor;
import com.intellij.openapi.options.ShowSettingsUtil;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.openapi.vfs.VirtualFile;
import org.jspecify.annotations.NullMarked;
import org.stvnadore.core.StvnDiagnostic;
import org.stvnadore.plugin.StvnBundle;
import org.stvnadore.plugin.settings.StvnRegistryProfile;
import org.stvnadore.plugin.settings.StvnRegistrySettingsConfigurable;
import org.stvnadore.repository.protocol.AliasConflictDetail;
import org.stvnadore.repository.protocol.CompileDiagnostic;
import org.stvnadore.repository.protocol.DomainForbiddenError;
import org.stvnadore.repository.protocol.DryRunVerdict;
import org.stvnadore.repository.protocol.SchemaConflictDetail;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Balloon notification presenter for STVN Schema Registry pre-flight, configuration, and dry-run operations.
 * <p>
 * Escapes all dynamic content via {@link StringUtil#escapeXmlEntities(String)}, displays every
 * Gate 1 and Gate 2 pre-flight error without truncation, and attaches clickable UTF-16 editor
 * navigation and settings actions.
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
     * @param title       plain-text notification title
     * @param htmlContent escaped HTML body content
     * @param type        notification severity
     * @param actions     ordered attached {@link AnAction} links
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
        AnAction configureAction = NotificationAction.createSimple(
            StvnBundle.message("stvn.registry.publish.configure.action"),
            () -> {
                if (!project.isDisposed()) {
                    ShowSettingsUtil.getInstance().showSettingsDialog(
                        project,
                        StvnRegistrySettingsConfigurable.class
                    );
                }
            }
        );
        emitNotification(
            project,
            title,
            StringUtil.escapeXmlEntities(plainMessage),
            severity,
            List.of(configureAction)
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
        StringBuilder html = new StringBuilder();
        html.append("Remote registry rejected <code>")
            .append(StringUtil.escapeXmlEntities(schemaName))
            .append("</code> with ")
            .append(diagnostics.size())
            .append(" diagnostic error(s):<br/>");
        for (CompileDiagnostic diag : diagnostics) {
            html.append("&bull; ").append(StringUtil.escapeXmlEntities(diag.message()));
            if (diag.canonicalCode().isPresent() || diag.symbolicId().isPresent()) {
                String code = diag.canonicalCode().orElse("");
                String sym = diag.symbolicId().orElse("");
                String tag = !code.isEmpty() && !sym.isEmpty() ? code + "-" + sym : (code + sym);
                html.append(" <code>[stvn-core:").append(StringUtil.escapeXmlEntities(tag)).append("]</code>");
            }
            html.append("<br/>");
        }
        emitNotification(
            project,
            "STVN Remote Validation Rejected (422)",
            html.toString(),
            NotificationType.ERROR,
            List.of()
        );
    }

    /**
     * Displays a remote {@code HTTP 403} domain authorization failure notification.
     *
     * @param project active IntelliJ project
     * @param error   decoded domain forbidden payload
     */
    public static void showDomainForbidden(Project project, DomainForbiddenError error) {
        String html = "Principal <code>" + StringUtil.escapeXmlEntities(error.principalId())
            + "</code> is not authorized to publish domain <code>"
            + StringUtil.escapeXmlEntities(error.attemptedDomain())
            + "</code>: "
            + StringUtil.escapeXmlEntities(error.message());
        emitNotification(
            project,
            "STVN Registry Domain Forbidden (403)",
            html,
            NotificationType.ERROR,
            List.of()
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
        showRegistryConfigurationRequired(project, title, plainMessage, NotificationType.ERROR);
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
