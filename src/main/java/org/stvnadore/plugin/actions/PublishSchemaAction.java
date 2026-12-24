package org.stvnadore.plugin.actions;

import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.application.Application;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.progress.Task;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.stvnadore.core.StvnVocabulary;
import org.stvnadore.plugin.StvnBundle;
import org.stvnadore.plugin.reference.StvnPreludeBridge;
import org.stvnadore.plugin.repository.PreFlightEvaluationOutcome;
import org.stvnadore.plugin.repository.StvnPublishWorkflowCoordinator;
import org.stvnadore.plugin.repository.StvnRepositoryNotificationHelper;
import org.stvnadore.plugin.repository.StvnSchemaPreFlightService;

import java.util.Optional;

/**
 * Validates client-side Gate 1 and Gate 2 catalog contracts on an active STVN schema file
 * ({@code .stvn_d} or {@code .stvn_di}) off the EDT and hands validated artifacts to
 * {@link StvnPublishWorkflowCoordinator} ({@code US-PUB-11} / {@code D3.2-A}).
 * <p>
 * Strictly hidden and disabled on instance payloads ({@code .stvn}, {@code .stvn_i}), binary frames
 * ({@code .stvn_b}, {@code .stvn_bd}), non-STVN files, and read-only bundled system schemas
 * ({@code prelude.stvn_core.stvn_d} and {@code repo_api_v1.stvn_repo.stvn_d}).
 *
 * @since 2.1.0
 */
@NullMarked
public final class PublishSchemaAction extends DumbAwareAction {

    /** Canonical action identifier registered in {@code META-INF/plugin.xml}. */
    public static final String ACTION_ID = "Stvn.PublishSchemaToRepository";

    private final StvnSchemaPreFlightService preFlightService = new StvnSchemaPreFlightService();

    /**
     * Constructs a new {@link PublishSchemaAction} instance.
     */
    public PublishSchemaAction() {
    }

    @Override
    public ActionUpdateThread getActionUpdateThread() {
        return ActionUpdateThread.BGT;
    }

    @Override
    public void update(AnActionEvent event) {
        Project project = event.getProject();
        VirtualFile targetFile = StvnVopProjectionService.resolveTargetVirtualFile(event);
        boolean eligible = isEligibleForSchemaPublication(project, targetFile);
        event.getPresentation().setEnabledAndVisible(eligible);
    }

    @Override
    public void actionPerformed(AnActionEvent event) {
        Project project = event.getProject();
        VirtualFile entryFile = StvnVopProjectionService.resolveTargetVirtualFile(event);
        if (!isEligibleForSchemaPublication(project, entryFile) || project == null || entryFile == null) {
            return;
        }

        Application app = ApplicationManager.getApplication();
        if (app == null || app.isUnitTestMode()) {
            PreFlightEvaluationOutcome outcome = preFlightService.evaluate(
                project,
                entryFile,
                Optional.empty()
            );
            handlePreFlightOutcomeOnEdt(project, outcome);
            return;
        }

        ProgressManager.getInstance().run(new Task.Backgroundable(
            project,
            StvnBundle.message("stvn.registry.publish.preflight.progress", entryFile.getName()),
            true
        ) {
            @Override
            public void run(ProgressIndicator indicator) {
                PreFlightEvaluationOutcome outcome;
                try {
                    outcome = preFlightService.evaluate(project, entryFile, Optional.of(indicator));
                } catch (ProcessCanceledException pce) {
                    throw pce;
                }
                if (indicator.isCanceled() || project.isDisposed()) {
                    return;
                }
                app.invokeLater(() -> {
                    if (!project.isDisposed()) {
                        handlePreFlightOutcomeOnEdt(project, outcome);
                    }
                });
            }
        });
    }

    /**
     * Evaluates {@code D3.2-A} action eligibility: requires an active {@link Project} and a
     * non-directory {@code .stvn_d} or {@code .stvn_di} file that is not an immutable bundled
     * system schema.
     *
     * @param project candidate project, or {@code null}
     * @param file    candidate virtual file, or {@code null}
     * @return {@code true} strictly when schema publication pre-flight is permitted
     */
    public static boolean isEligibleForSchemaPublication(
        @Nullable Project project,
        @Nullable VirtualFile file
    ) {
        return project != null
            && !project.isDisposed()
            && file != null
            && !file.isDirectory()
            && isPublishableSchemaExtension(file.getName())
            && !StvnPreludeBridge.isSystemReadOnlySchemaFile(file);
    }

    /**
     * Returns {@code true} strictly for {@code .stvn_d} and {@code .stvn_di} textual schema extensions.
     *
     * @param fileName simple file name
     * @return {@code true} when {@code fileName} ends with {@code .stvn_d} or {@code .stvn_di}
     */
    public static boolean isPublishableSchemaExtension(String fileName) {
        return fileName.endsWith(StvnVocabulary.EXT_STVN_D)
            || fileName.endsWith(StvnVocabulary.EXT_STVN_DI);
    }

    /**
     * Evaluates local Gate 1 and Gate 2 catalog pre-flight for {@code entryFile}, emitting an
     * XML-escaped error notification on rejection and returning the publishable {@code .stvn_d}
     * source text when valid.
     *
     * @param project   active IntelliJ project
     * @param entryFile target {@code .stvn_d} or {@code .stvn_di} virtual file
     * @return validated publishable {@code .stvn_d} source text, or {@code null} when rejected
     */
    public static @Nullable String prepareValidatedSchemaForPublish(
        Project project,
        VirtualFile entryFile
    ) {
        if (!isEligibleForSchemaPublication(project, entryFile)) {
            return null;
        }
        PreFlightEvaluationOutcome outcome =
            new StvnSchemaPreFlightService().evaluate(project, entryFile, Optional.empty());
        return switch (outcome) {
            case PreFlightEvaluationOutcome.Rejected rejected -> {
                StvnRepositoryNotificationHelper.showPreFlightRejected(project, rejected);
                yield null;
            }
            case PreFlightEvaluationOutcome.Ready(var artifact) -> artifact.publishableSource();
        };
    }

    private static void handlePreFlightOutcomeOnEdt(
        Project project,
        PreFlightEvaluationOutcome outcome
    ) {
        switch (outcome) {
            case PreFlightEvaluationOutcome.Rejected rejected ->
                StvnRepositoryNotificationHelper.showPreFlightRejected(project, rejected);
            case PreFlightEvaluationOutcome.Ready(var artifact) ->
                StvnPublishWorkflowCoordinator.getInstance(project).initiatePublish(artifact);
        }
    }
}
