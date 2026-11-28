package org.stvnadore.plugin.editor;

import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.actionSystem.DataContext;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.refactoring.rename.RenameHandler;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jspecify.annotations.NullMarked;
import org.stvnadore.plugin.StvnFile;
import org.stvnadore.plugin.editor.StvnFencedStringPsiSupport.PostRenameCaretPolicy;
import org.stvnadore.plugin.util.StvnFencedStringDelimiterUtil;
import org.stvnadore.plugin.util.StvnFencedStringDelimiterUtil.DelimiterSide;

/**
 * Provides in-editor {@code Shift+F6} interactive tag renaming for balanced STVN fenced strings (Rule {@code STR-04}).
 * <p>
 * Activates across the inclusive {@code [startOffset, endOffset]} span, snaps to the nearest fence delimiter,
 * and restores interior caret and scroll positions when configured.
 */
@NullMarked
public final class StvnFencedStringTagRenameHandler implements RenameHandler {

    /**
     * Constructs a new {@code StvnFencedStringTagRenameHandler} instance.
     */
    public StvnFencedStringTagRenameHandler() {
    }

    @Override
    public boolean isAvailableOnDataContext(@NotNull DataContext dataContext) {
        Project project = CommonDataKeys.PROJECT.getData(dataContext);
        Editor editor = CommonDataKeys.EDITOR.getData(dataContext);
        PsiFile file = CommonDataKeys.PSI_FILE.getData(dataContext);
        if (project == null || editor == null || !(file instanceof StvnFile)) {
            return false;
        }

        int offset = editor.getCaretModel().getOffset();
        return StvnFencedStringPsiSupport.resolveFencedStringForRename(file, offset).isPresent();
    }

    @Override
    public boolean isRenaming(@NotNull DataContext dataContext) {
        return isAvailableOnDataContext(dataContext);
    }

    @Override
    public void invoke(@NotNull Project project, @Nullable Editor editor, @Nullable PsiFile file, @Nullable DataContext dataContext) {
        if (editor == null || !(file instanceof StvnFile)) {
            return;
        }

        int initialCaretOffset = editor.getCaretModel().getOffset();
        var resolvedOpt = StvnFencedStringPsiSupport.resolveFencedStringForRename(file, initialCaretOffset);
        if (resolvedOpt.isEmpty()) {
            return;
        }

        var resolved = resolvedOpt.get();
        var span = resolved.span();
        Document doc = editor.getDocument();
        int docLength = doc.getTextLength();
        int caretLine = doc.getLineNumber(Math.clamp(initialCaretOffset, 0, docLength));
        int openTagLine = doc.getLineNumber(Math.clamp(span.openTagRange().startOffset(), 0, docLength));
        int closeTagLine = doc.getLineNumber(Math.clamp(span.closeTagRange().startOffset(), 0, docLength));

        DelimiterSide primarySide = StvnFencedStringDelimiterUtil.selectNearestDelimiter(
            span, initialCaretOffset, caretLine, openTagLine, closeTagLine
        );

        StvnFencedStringPsiSupport.startFenceTagRenameTemplate(
            project,
            editor,
            file,
            resolved,
            primarySide,
            PostRenameCaretPolicy.SHIFT_F6_SNAPPED_OR_RESTORE_INTERIOR,
            initialCaretOffset
        );
    }

    @Override
    public void invoke(@NotNull Project project, @NotNull PsiElement[] elements, @Nullable DataContext dataContext) {
        if (dataContext != null) {
            Editor editor = CommonDataKeys.EDITOR.getData(dataContext);
            PsiFile file = CommonDataKeys.PSI_FILE.getData(dataContext);
            if (editor != null && file != null) {
                invoke(project, editor, file, dataContext);
            }
        }
    }
}
