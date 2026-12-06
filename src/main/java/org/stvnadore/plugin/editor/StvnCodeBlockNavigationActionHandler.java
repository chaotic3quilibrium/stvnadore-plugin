package org.stvnadore.plugin.editor;

import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.actionSystem.DataContext;
import com.intellij.openapi.editor.Caret;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.ScrollType;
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
 * Delegating {@code EditorCodeBlockStart} and {@code EditorCodeBlockEnd} (including {@code WithSelection})
 * action handlers that unify STVN fenced-string block jumps on the canonical bracket anchors
 * {@code openAnchorOffset()} (immediately left of {@code [} in {@code """[TAG]}) and
 * {@code closeAnchorOffset()} (immediately left of {@code [} in {@code [TAG]"""})
 * while climbing cleanly outward to enclosing {@code {...}}, {@code [...]}, and {@code (...)} containers
 * when invoked a second time from the canonical anchor.
 */
@NullMarked
public abstract sealed class StvnCodeBlockNavigationActionHandler extends EditorActionHandler.ForEachCaret
        permits StvnCodeBlockNavigationActionHandler.Start,
                StvnCodeBlockNavigationActionHandler.End,
                StvnCodeBlockNavigationActionHandler.StartWithSelection,
                StvnCodeBlockNavigationActionHandler.EndWithSelection {

    private final EditorActionHandler originalHandler;
    private final boolean moveToEnd;
    private final boolean withSelection;

    /**
     * Constructs a delegating fenced-string code-block navigation handler.
     *
     * @param originalHandler underlying platform {@link EditorActionHandler}
     * @param moveToEnd       {@code true} for block-end actions, {@code false} for block-start actions
     * @param withSelection   {@code true} when extending the caret selection from {@code leadSelectionOffset}
     */
    protected StvnCodeBlockNavigationActionHandler(
            EditorActionHandler originalHandler,
            boolean moveToEnd,
            boolean withSelection
    ) {
        this.originalHandler = originalHandler;
        this.moveToEnd = moveToEnd;
        this.withSelection = withSelection;
    }

    /**
     * Handler for {@code EditorCodeBlockStart} ({@code Ctrl+[}).
     */
    public static final class Start extends StvnCodeBlockNavigationActionHandler {
        /**
         * Constructs a delegating {@code EditorCodeBlockStart} handler.
         *
         * @param originalHandler platform handler
         */
        public Start(EditorActionHandler originalHandler) {
            super(originalHandler, false, false);
        }
    }

    /**
     * Handler for {@code EditorCodeBlockEnd} ({@code Ctrl+]}).
     */
    public static final class End extends StvnCodeBlockNavigationActionHandler {
        /**
         * Constructs a delegating {@code EditorCodeBlockEnd} handler.
         *
         * @param originalHandler platform handler
         */
        public End(EditorActionHandler originalHandler) {
            super(originalHandler, true, false);
        }
    }

    /**
     * Handler for {@code EditorCodeBlockStartWithSelection} ({@code Ctrl+Shift+[}).
     */
    public static final class StartWithSelection extends StvnCodeBlockNavigationActionHandler {
        /**
         * Constructs a delegating {@code EditorCodeBlockStartWithSelection} handler.
         *
         * @param originalHandler platform handler
         */
        public StartWithSelection(EditorActionHandler originalHandler) {
            super(originalHandler, false, true);
        }
    }

    /**
     * Handler for {@code EditorCodeBlockEndWithSelection} ({@code Ctrl+Shift+]}).
     */
    public static final class EndWithSelection extends StvnCodeBlockNavigationActionHandler {
        /**
         * Constructs a delegating {@code EditorCodeBlockEndWithSelection} handler.
         *
         * @param originalHandler platform handler
         */
        public EndWithSelection(EditorActionHandler originalHandler) {
            super(originalHandler, true, true);
        }
    }

    @Override
    protected boolean isEnabledForCaret(@NotNull Editor editor, @NotNull Caret caret, DataContext dataContext) {
        if (resolveTargetAnchorOffset(editor, caret, dataContext, moveToEnd).isPresent()) {
            return true;
        }
        return originalHandler.isEnabled(editor, caret, dataContext);
    }

    @Override
    protected void doExecute(@NotNull Editor editor, @NotNull Caret caret, DataContext dataContext) {
        OptionalInt targetAnchor = resolveTargetAnchorOffset(editor, caret, dataContext, moveToEnd);
        if (targetAnchor.isPresent()) {
            int targetOffset = targetAnchor.getAsInt();
            int leadSelectionOffset = caret.getLeadSelectionOffset();
            Project project = editor.getProject();
            if (project != null && caret.getOffset() != targetOffset) {
                IdeDocumentHistory history = IdeDocumentHistory.getInstance(project);
                history.includeCurrentCommandAsNavigation();
                history.setCurrentCommandHasMoves();
            }
            caret.moveToOffset(targetOffset);
            editor.getScrollingModel().scrollToCaret(ScrollType.RELATIVE);
            if (withSelection) {
                caret.setSelection(leadSelectionOffset, caret.getOffset());
            } else {
                caret.removeSelection();
            }
            return;
        }
        originalHandler.execute(editor, caret, dataContext);
    }

    private static OptionalInt resolveTargetAnchorOffset(
            Editor editor,
            Caret caret,
            @Nullable DataContext dataContext,
            boolean moveToEnd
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

        int caretOffset = caret.getOffset();
        int textLength = file.getTextLength();
        if (caretOffset < 0 || caretOffset > textLength) {
            return OptionalInt.empty();
        }

        PsiElement atCaret = caretOffset < textLength ? file.findElementAt(caretOffset) : null;
        PsiElement beforeCaret = caretOffset > 0 ? file.findElementAt(caretOffset - 1) : null;

        if (moveToEnd) {
            var resolvedAt = StvnFencedStringPsiSupport.extractValidFencedString(atCaret);
            if (resolvedAt.isPresent()) {
                FencedDelimiterSpan span = resolvedAt.get().span();
                if (caretOffset == span.fullRange().startOffset() && isOpeningContainerBraceLeaf(beforeCaret)) {
                    return OptionalInt.empty();
                }
                if (caretOffset < span.closeAnchorOffset()) {
                    return OptionalInt.of(span.closeAnchorOffset());
                }
            }
            return OptionalInt.empty();
        }

        // EditorCodeBlockStart: check exact endOffset of preceding fenced string first (trailing edge of [TAG]""")
        var resolvedBefore = StvnFencedStringPsiSupport.extractValidFencedString(beforeCaret);
        if (resolvedBefore.isPresent()) {
            FencedDelimiterSpan beforeSpan = resolvedBefore.get().span();
            if (caretOffset == beforeSpan.fullRange().endOffset()) {
                if (isClosingContainerBraceLeaf(atCaret)) {
                    return OptionalInt.empty();
                }
                return OptionalInt.of(beforeSpan.openAnchorOffset());
            }
        }

        var resolvedAt = StvnFencedStringPsiSupport.extractValidFencedString(atCaret);
        if (resolvedAt.isPresent()) {
            FencedDelimiterSpan span = resolvedAt.get().span();
            if (caretOffset == span.fullRange().startOffset() && isOpeningContainerBraceLeaf(beforeCaret)) {
                return OptionalInt.empty();
            }
            if (caretOffset > span.openAnchorOffset()) {
                return OptionalInt.of(span.openAnchorOffset());
            }
        }

        return OptionalInt.empty();
    }

    private static boolean isOpeningContainerBraceLeaf(@Nullable PsiElement element) {
        if (element == null || element.getNode() == null) {
            return false;
        }
        IElementType type = element.getNode().getElementType();
        return type == StvnTypes.LBRACE || type == StvnTypes.LBRACK || type == StvnTypes.LPAREN;
    }

    private static boolean isClosingContainerBraceLeaf(@Nullable PsiElement element) {
        if (element == null || element.getNode() == null) {
            return false;
        }
        IElementType type = element.getNode().getElementType();
        return type == StvnTypes.RBRACE || type == StvnTypes.RBRACK || type == StvnTypes.RPAREN;
    }
}
