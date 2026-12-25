package org.stvnadore.plugin.actions;

import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.stvnadore.plugin.repository.StvnNominalEpochEvolver;

import java.util.Optional;

/**
 * Mints a sibling Nominal Epoch STVN schema file ({@code <base>_v<N+1>.<domain>.<ext>})
 * advancing {@code :meta #name}, local {@code :package .../v<N+1>} paths, intra-document
 * {@code :use} targets, and qualified references inside a single undoable {@code WriteCommandAction}
 * ({@code US-PUB-13} AC 4 / {@code D3.2-A}).
 * <p>
 * Strictly hidden and disabled on instance payloads ({@code .stvn}, {@code .stvn_i}), binary frames
 * ({@code .stvn_b}, {@code .stvn_bd}), non-STVN files, and read-only bundled system schemas
 * ({@code prelude.stvn_core.stvn_d} and {@code repo_api_v1.stvn_repo.stvn_d}).
 *
 * @since 2.1.0
 */
@NullMarked
public final class EvolveSchemaNominalEpochAction extends DumbAwareAction {

    /** Canonical action identifier registered in {@code META-INF/plugin.xml}. */
    public static final String ACTION_ID = "Stvn.EvolveSchemaNominalEpoch";

    /**
     * Constructs a new {@link EvolveSchemaNominalEpochAction} instance.
     */
    public EvolveSchemaNominalEpochAction() {
    }

    @Override
    public ActionUpdateThread getActionUpdateThread() {
        return ActionUpdateThread.BGT;
    }

    @Override
    public void update(AnActionEvent event) {
        Project project = event.getProject();
        VirtualFile targetFile = StvnVopProjectionService.resolveTargetVirtualFile(event);
        boolean eligible = isEligibleForNominalEpochEvolution(project, targetFile);
        event.getPresentation().setEnabledAndVisible(eligible);
    }

    @Override
    public void actionPerformed(AnActionEvent event) {
        Project project = event.getProject();
        VirtualFile targetFile = StvnVopProjectionService.resolveTargetVirtualFile(event);
        if (!isEligibleForNominalEpochEvolution(project, targetFile) || project == null || targetFile == null) {
            return;
        }
        StvnNominalEpochEvolver.evolveSchema(project, targetFile, Optional.empty(), false);
    }

    /**
     * Evaluates {@code D3.2-A} action eligibility: requires an active {@link Project} and a
     * non-directory, non-system {@code .stvn_d} or {@code .stvn_di} schema file.
     *
     * @param project candidate project, or {@code null}
     * @param file    candidate virtual file, or {@code null}
     * @return {@code true} strictly when Nominal Epoch Evolution is permitted
     */
    public static boolean isEligibleForNominalEpochEvolution(
        @Nullable Project project,
        @Nullable VirtualFile file
    ) {
        return PublishSchemaAction.isEligibleForSchemaPublication(project, file);
    }
}
