package org.stvnadore.plugin.navigation;

import com.intellij.lang.Language;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.OpenFileDescriptor;
import com.intellij.openapi.fileEditor.ex.IdeDocumentHistory;
import com.intellij.openapi.util.TextRange;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.platform.backend.navigation.NavigationRequest;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.SyntheticElement;
import com.intellij.psi.impl.FakePsiElement;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jspecify.annotations.NullMarked;
import org.stvnadore.plugin.StvnLanguage;
import org.stvnadore.plugin.util.StvnFencedStringDelimiterUtil.DelimiterSide;

/**
 * Synthetic navigation target representing the opposite {@code """[TAG]} or {@code [TAG]"""} delimiter
 * of a balanced STVN fenced string literal for {@code Ctrl+Click}, {@code Ctrl+B}, and {@code Ctrl+Hover}.
 */
@NullMarked
public final class StvnFenceDelimiterNavigationTarget extends FakePsiElement implements SyntheticElement {

    private final PsiFile containingFile;
    private final DelimiterSide targetSide;
    private final String tag;
    private final TextRange targetDelimiterRange;
    private final int targetAnchorOffset;
    private final String presentableName;

    /**
     * Constructs a synthetic fence-delimiter navigation target.
     *
     * @param containingFile       enclosing STVN PSI file
     * @param targetSide           target delimiter side ({@link DelimiterSide#OPEN} or {@link DelimiterSide#CLOSE})
     * @param tag                  validated Rule {@code STR-04} discriminator tag
     * @param targetDelimiterRange document {@link TextRange} of the opposite fence delimiter
     * @param targetAnchorOffset   canonical bracket anchor offset ({@code openAnchorOffset} or {@code closeAnchorOffset})
     * @param presentableName      presentable delimiter label (for example, {@code [SQL]"""} or {@code """[SQL]})
     */
    public StvnFenceDelimiterNavigationTarget(
            PsiFile containingFile,
            DelimiterSide targetSide,
            String tag,
            TextRange targetDelimiterRange,
            int targetAnchorOffset,
            String presentableName
    ) {
        this.containingFile = containingFile;
        this.targetSide = targetSide;
        this.tag = tag;
        this.targetDelimiterRange = targetDelimiterRange;
        this.targetAnchorOffset = targetAnchorOffset;
        this.presentableName = presentableName;
    }

    /**
     * Returns whether this target points to the opening or closing fence delimiter.
     *
     * @return {@link DelimiterSide#OPEN} or {@link DelimiterSide#CLOSE}
     */
    public DelimiterSide targetSide() {
        return targetSide;
    }

    /**
     * Returns the Rule {@code STR-04} discriminator tag of the fenced string.
     *
     * @return non-empty discriminator tag
     */
    public String tag() {
        return tag;
    }

    /**
     * Returns the canonical caret landing offset immediately left of {@code [} on the target delimiter.
     *
     * @return 0-based document offset
     */
    public int targetAnchorOffset() {
        return targetAnchorOffset;
    }

    /**
     * Returns the full {@link TextRange} of the target delimiter token slice.
     *
     * @return target delimiter range
     */
    public TextRange targetDelimiterRange() {
        return targetDelimiterRange;
    }

    /**
     * Computes the 1-based document line number containing {@link #targetAnchorOffset()}.
     *
     * @return 1-based line number ({@code >= 1})
     */
    public int targetOneBasedLineNumber() {
        Document doc = PsiDocumentManager.getInstance(containingFile.getProject()).getDocument(containingFile);
        if (doc == null) {
            doc = containingFile.getViewProvider().getDocument();
        }
        if (doc != null) {
            int clamped = Math.clamp(targetAnchorOffset, 0, doc.getTextLength());
            return doc.getLineNumber(clamped) + 1;
        }
        String fileText = containingFile.getText();
        int limit = Math.clamp(targetAnchorOffset, 0, fileText.length());
        int line = 1;
        for (int i = 0; i < limit; i++) {
            if (fileText.charAt(i) == '\n') {
                line++;
            }
        }
        return line;
    }

    @Override
    public @NotNull Language getLanguage() {
        return StvnLanguage.INSTANCE;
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
    public int getTextLength() {
        return presentableName.length();
    }

    @Override
    public int getTextOffset() {
        return targetAnchorOffset;
    }

    @Override
    public @NotNull String getName() {
        return presentableName;
    }

    @Override
    public @NotNull String getText() {
        return presentableName;
    }

    @Override
    public char @NotNull [] textToCharArray() {
        return presentableName.toCharArray();
    }

    @Override
    public boolean textContains(char c) {
        return presentableName.indexOf(c) >= 0;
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
            IdeDocumentHistory history = IdeDocumentHistory.getInstance(project);
            history.includeCurrentCommandAsNavigation();
            history.setCurrentCommandHasMoves();
            new OpenFileDescriptor(project, vf, targetAnchorOffset).navigate(requestFocus);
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
            targetAnchorOffset
        );
    }
}
