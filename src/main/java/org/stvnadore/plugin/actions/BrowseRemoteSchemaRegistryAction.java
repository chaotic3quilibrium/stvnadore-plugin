package org.stvnadore.plugin.actions;

import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import org.jspecify.annotations.NullMarked;
import org.stvnadore.plugin.browser.StvnRemoteRegistryBrowserPopup;

import java.util.Optional;

/**
 * Opens the interactive {@code STVN Remote Schema Registry} browser popup ({@code US-PUB-14} AC 2 &amp; {@code D6.2-A}).
 * <p>
 * Registered inside {@code StvnEditorPopupMenu} ({@code STVN >}) and {@code ToolsMenu} so developers
 * can discover, inspect, diff, and pull verified {@code .stvn_d} schemas both from active STVN buffers
 * and from empty projects prior to pulling their first schema.
 *
 * @since 2.1.0
 */
@NullMarked
public final class BrowseRemoteSchemaRegistryAction extends DumbAwareAction {

    /** Canonical action identifier registered in {@code META-INF/plugin.xml}. */
    public static final String ACTION_ID = "Stvn.BrowseRemoteSchemaRegistry";

    /**
     * Constructs a new {@link BrowseRemoteSchemaRegistryAction}.
     */
    public BrowseRemoteSchemaRegistryAction() {
    }

    @Override
    public ActionUpdateThread getActionUpdateThread() {
        return ActionUpdateThread.BGT;
    }

    @Override
    public void update(AnActionEvent event) {
        Project project = event.getProject();
        boolean available = project != null && !project.isDisposed();
        event.getPresentation().setEnabledAndVisible(available);
    }

    @Override
    public void actionPerformed(AnActionEvent event) {
        Project project = event.getProject();
        if (project == null || project.isDisposed()) {
            return;
        }
        VirtualFile candidateVf = StvnVopProjectionService.resolveTargetVirtualFile(event);
        Optional<VirtualFile> contextStvnFile = StvnVopProjectionService.isTextualStvnVirtualFile(candidateVf)
            ? Optional.ofNullable(candidateVf)
            : Optional.empty();
        StvnRemoteRegistryBrowserPopup.showPopup(project, contextStvnFile);
    }
}
