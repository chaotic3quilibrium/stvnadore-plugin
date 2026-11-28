package org.stvnadore.plugin.navigation;

import com.intellij.openapi.fileEditor.OpenFileDescriptor;
import com.intellij.openapi.fileEditor.ex.IdeDocumentHistory;
import com.intellij.openapi.util.TextRange;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.platform.backend.navigation.NavigationRequest;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.SyntheticElement;
import com.intellij.psi.impl.FakePsiElement;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jspecify.annotations.NullMarked;

/**
 * Synthetic navigation target representing the opposite {@code """[TAG]} or {@code [TAG]"""} delimiter
 * of a balanced STVN fenced string literal for {@code Ctrl+Click} and {@code Ctrl+B} navigation.
 */
@NullMarked
public final class StvnFenceDelimiterNavigationTarget extends FakePsiElement implements SyntheticElement {

    private final PsiFile containingFile;
    private final TextRange targetDelimiterRange;
    private final String presentableName;

    /**
     * Constructs a synthetic fence-delimiter navigation target.
     *
     * @param containingFile       enclosing STVN PSI file
     * @param targetDelimiterRange document {@link TextRange} of the opposite fence delimiter
     * @param presentableName      presentable delimiter label (for example, {@code [SQL]"""} or {@code """[SQL]})
     */
    public StvnFenceDelimiterNavigationTarget(
            PsiFile containingFile,
            TextRange targetDelimiterRange,
            String presentableName
    ) {
        this.containingFile = containingFile;
        this.targetDelimiterRange = targetDelimiterRange;
        this.presentableName = presentableName;
    }

    @Override
    public PsiElement getParent() {
        return containingFile;
    }

    @Override
    public PsiFile getContainingFile() {
        return containingFile;
    }

    @Override
    public boolean isValid() {
        return containingFile.isValid();
    }

    @Override
    public @NotNull TextRange getTextRange() {
        return targetDelimiterRange;
    }

    @Override
    public int getTextOffset() {
        return targetDelimiterRange.getStartOffset();
    }

    @Override
    public String getName() {
        return presentableName;
    }

    @Override
    public boolean canNavigate() {
        return containingFile.isValid() && containingFile.getVirtualFile() != null;
    }

    @Override
    public boolean canNavigateToSource() {
        return canNavigate();
    }

    @Override
    public void navigate(boolean requestFocus) {
        VirtualFile vf = containingFile.getVirtualFile();
        if (vf != null) {
            var project = containingFile.getProject();
            IdeDocumentHistory.getInstance(project).includeCurrentCommandAsNavigation();
            new OpenFileDescriptor(project, vf, getTextOffset()).navigate(requestFocus);
        }
    }

    @Override
    public @Nullable NavigationRequest navigationRequest() {
        VirtualFile vf = containingFile.getVirtualFile();
        if (vf == null) {
            return null;
        }
        return NavigationRequest.sourceNavigationRequest(
            containingFile.getProject(),
            vf,
            getTextOffset()
        );
    }
}
