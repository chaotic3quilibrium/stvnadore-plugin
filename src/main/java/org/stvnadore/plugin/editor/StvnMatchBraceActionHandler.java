package org.stvnadore.plugin.editor;

import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.actionSystem.DataContext;
import com.intellij.openapi.editor.Caret;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.EditorModificationUtil;
import com.intellij.openapi.editor.actionSystem.EditorActionHandler;
import com.intellij.openapi.fileEditor.ex.IdeDocumentHistory;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.tree.IElementType;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jspecify.annotations.NullMarked;
import org.stvnadore.plugin.StvnFile;
import org.stvnadore.plugin.util.StvnFencedStringDelimiterUtil.FencedDelimiterSpan;
import org.stvnadore.psi.StvnTypes;

import java.util.OptionalInt;

/**
 * {@code EditorMatchBrace} ({@code Ctrl+Shift+M}) handler enabling bidirectional ping-pong jumps
 * between the canonical bracket anchors of {@code """[TAG]} and {@code [TAG]"""} on single-token
 * {@code LITERAL_STRING_FENCED} leaves while delegating {@code 100%} of all other contexts to the platform handler.
 */
@NullMarked
public final class StvnMatchBraceActionHandler extends EditorActionHandler.ForEachCaret {

    private final EditorActionHandler originalHandler;

    /**
     * Constructs a delegating {@code EditorMatchBrace} handler.
     *
     * @param originalHandler platform {@code MatchBraceAction} handler
     */
    public StvnMatchBraceActionHandler(EditorActionHandler originalHandler) {
        this.originalHandler = originalHandler;
    }

    @Override
    protected boolean isEnabledForCaret(@NotNull Editor editor, @NotNull Caret caret, DataContext dataContext) {
        if (resolveOppositeFenceDelimiterTarget(editor, caret, dataContext).isPresent()) {
            return true;
        }
        return originalHandler.isEnabled(editor, caret, dataContext);
    }

    @Override
    protected void doExecute(@NotNull Editor editor, @NotNull Caret caret, DataContext dataContext) {
        OptionalInt oppositeTarget = resolveOppositeFenceDelimiterTarget(editor, caret, dataContext);
        if (oppositeTarget.isPresent()) {
            int targetOffset = oppositeTarget.getAsInt();
            Project project = editor.getProject();
            if (project != null && caret.getOffset() != targetOffset) {
                IdeDocumentHistory history = IdeDocumentHistory.getInstance(project);
                history.includeCurrentCommandAsNavigation();
                history.setCurrentCommandHasMoves();
            }
            caret.removeSelection();
            caret.moveToOffset(targetOffset);
            EditorModificationUtil.scrollToCaret(editor);
            return;
        }
        originalHandler.execute(editor, caret, dataContext);
    }

    private static OptionalInt resolveOppositeFenceDelimiterTarget(
            Editor editor,
            Caret caret,
            @Nullable DataContext dataContext
    ) {
        PsiFile file = dataContext != null ? CommonDataKeys.PSI_FILE.getData(dataContext) : null;
        if (file == null) {
            Project project = editor.getProject();
            if (project != null) {
                file = PsiDocumentManager.getInstance(project).getPsiFile(editor.getDocument());
            }
        }
        if (!(file instanceof StvnFile)) {
            return OptionalInt.empty();
        }

        int offset = caret.getOffset();
        int len = file.getTextLength();
        if (offset < 0 || offset > len) {
            return OptionalInt.empty();
        }

        PsiElement atCaret = offset < len ? file.findElementAt(offset) : null;
        PsiElement beforeCaret = offset > 0 ? file.findElementAt(offset - 1) : null;

        var resolvedAt = StvnFencedStringPsiSupport.extractValidFencedString(atCaret);
        if (resolvedAt.isPresent()) {
            FencedDelimiterSpan span = resolvedAt.get().span();
            if (offset == span.fullRange().startOffset() && isContainerBraceLeaf(beforeCaret)) {
                return OptionalInt.empty();
            }
            if (span.isCaretOnOpenDelimiter(offset)) {
                return OptionalInt.of(span.closeAnchorOffset());
            }
            if (span.isCaretOnCloseDelimiter(offset)) {
                return OptionalInt.of(span.openAnchorOffset());
            }
        }

        var resolvedBefore = StvnFencedStringPsiSupport.extractValidFencedString(beforeCaret);
        if (resolvedBefore.isPresent()) {
            FencedDelimiterSpan span = resolvedBefore.get().span();
            if (offset == span.fullRange().endOffset() && !isContainerBraceLeaf(atCaret)) {
                return OptionalInt.of(span.openAnchorOffset());
            }
        }

        return OptionalInt.empty();
    }

    private static boolean isContainerBraceLeaf(@Nullable PsiElement element) {
        if (element == null || element.getNode() == null) {
            return false;
        }
        IElementType type = element.getNode().getElementType();
        return type == StvnTypes.LBRACE || type == StvnTypes.RBRACE
            || type == StvnTypes.LBRACK || type == StvnTypes.RBRACK
            || type == StvnTypes.LPAREN || type == StvnTypes.RPAREN;
    }
}
