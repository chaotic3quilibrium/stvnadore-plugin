package org.stvnadore.plugin.editor;

import com.intellij.codeInsight.hint.HintManager;
import com.intellij.codeInsight.template.Template;
import com.intellij.codeInsight.template.TemplateEditingAdapter;
import com.intellij.codeInsight.template.impl.TemplateState;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.RangeMarker;
import com.intellij.openapi.editor.ScrollType;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jspecify.annotations.NullMarked;
import org.stvnadore.core.StvnVocabulary;
import org.stvnadore.plugin.editor.StvnFencedStringPsiSupport.PostRenameCaretPolicy;
import org.stvnadore.plugin.settings.StvnSettings;
import org.stvnadore.plugin.util.StvnFencedStringDelimiterUtil;
import org.stvnadore.plugin.util.StvnFencedStringDelimiterUtil.DelimiterSide;
import org.stvnadore.plugin.util.StvnFencedStringDelimiterUtil.FencedDelimiterSpan;

import java.awt.Point;
import java.awt.Rectangle;

/**
 * Intercepts template completion and cancellation for fenced string tag renames.
 * <p>
 * Enforces Rule {@code STR-04} character class constraints, blocks delimiter collisions inside the payload,
 * guarantees exact {@code [originalTag]} restoration on rollback or {@code Esc} cancellation (even when the
 * in-flight tag is cleared to {@code ""}), and applies post-rename caret and viewport restoration policies.
 */
@NullMarked
public final class StvnFencedStringTagRenameListener extends TemplateEditingAdapter {

    /**
     * Error message displayed when a proposed tag collides with a delimiter sequence inside the string payload.
     */
    public static final String COLLISION_ERROR_MSG =
        "Cannot rename tag: proposed tag collides with a delimiter sequence inside the string payload.";

    /**
     * Error message displayed when a proposed tag contains invalid characters or whitespace.
     */
    public static final String INVALID_TAG_ERROR_MSG =
        "Cannot rename tag: tag must match ^[a-zA-Z0-9_-]{1,256}$ and cannot be empty or contain whitespace.";

    private final Project project;
    private final Editor editor;
    private final PsiFile file;
    private final FencedDelimiterSpan initialSpan;
    private final RangeMarker openBracketedTagMarker;
    private final RangeMarker closeBracketedTagMarker;
    private final String originalTag;
    private final DelimiterSide primarySide;
    private final PostRenameCaretPolicy caretPolicy;
    private final int referenceCaretOffset;
    private final boolean startedInInterior;
    private final int initialHorizontalScrollOffset;
    private final int initialVerticalScrollOffset;

    private @Nullable String committedTag = null;
    private boolean reverted = false;

    /**
     * Constructs a new {@code StvnFencedStringTagRenameListener} instance.
     *
     * @param project                       active IntelliJ project
     * @param editor                        current text editor
     * @param file                          containing STVN PSI file
     * @param initialSpan                   parsed fenced delimiter coordinates prior to template start
     * @param openBracketedTagMarker        non-greedy marker spanning {@code [TAG]} in {@code """[TAG]}
     * @param closeBracketedTagMarker       non-greedy marker spanning {@code [TAG]} in {@code [TAG]"""}
     * @param primarySide                   snapped primary delimiter side
     * @param caretPolicy                   post-rename caret placement policy
     * @param referenceCaretOffset          initial caret offset (for {@code Shift+F6}) or target body/prefix offset
     * @param startedInInterior             whether {@code Shift+F6} started strictly inside body content
     * @param initialHorizontalScrollOffset editor horizontal scroll offset before template start
     * @param initialVerticalScrollOffset   editor vertical scroll offset before template start
     */
    public StvnFencedStringTagRenameListener(
            Project project,
            Editor editor,
            PsiFile file,
            FencedDelimiterSpan initialSpan,
            RangeMarker openBracketedTagMarker,
            RangeMarker closeBracketedTagMarker,
            DelimiterSide primarySide,
            PostRenameCaretPolicy caretPolicy,
            int referenceCaretOffset,
            boolean startedInInterior,
            int initialHorizontalScrollOffset,
            int initialVerticalScrollOffset
    ) {
        this.project = project;
        this.editor = editor;
        this.file = file;
        this.initialSpan = initialSpan;
        this.openBracketedTagMarker = openBracketedTagMarker;
        this.closeBracketedTagMarker = closeBracketedTagMarker;
        this.originalTag = initialSpan.tag();
        this.primarySide = primarySide;
        this.caretPolicy = caretPolicy;
        this.referenceCaretOffset = referenceCaretOffset;
        this.startedInInterior = startedInInterior;
        this.initialHorizontalScrollOffset = initialHorizontalScrollOffset;
        this.initialVerticalScrollOffset = initialVerticalScrollOffset;
    }

    @Override
    public void beforeTemplateFinished(@NotNull TemplateState state, Template template) {
        String newTag = extractProposedTag(state);

        if (newTag == null || !StvnFencedStringDelimiterUtil.isValidFenceTag(newTag)) {
            revertToOriginalTag();
            HintManager.getInstance().showErrorHint(editor, INVALID_TAG_ERROR_MSG);
            return;
        }

        if (hasPayloadCollision(newTag)) {
            revertToOriginalTag();
            HintManager.getInstance().showErrorHint(editor, COLLISION_ERROR_MSG);
            return;
        }

        this.committedTag = newTag;
        PsiDocumentManager.getInstance(project).commitDocument(editor.getDocument());
    }

    @Override
    public void templateCancelled(Template template) {
        try {
            revertToOriginalTag();
            applyRollbackCaretAndViewport();
        } finally {
            disposeMarkers();
        }
    }

    @Override
    public void templateFinished(@NotNull Template template, boolean brokenOff) {
        try {
            Document doc = editor.getDocument();
            if (reverted) {
                applyRollbackCaretAndViewport();
                return;
            }

            int elementStartOffset = initialSpan.fullRange().startOffset();
            String newTag = this.committedTag;
            int openTagStart = initialSpan.openTagRange().startOffset();
            if (newTag == null) {
                if (openBracketedTagMarker.isValid()
                        && openBracketedTagMarker.getEndOffset() >= openBracketedTagMarker.getStartOffset() + 2) {
                    newTag = doc.getText(new TextRange(
                        openBracketedTagMarker.getStartOffset() + 1,
                        openBracketedTagMarker.getEndOffset() - 1
                    ));
                } else {
                    newTag = originalTag;
                }
            }

            if (caretPolicy == PostRenameCaretPolicy.CONVERSION_OPEN_TRIPLE_QUOTE_PREFIX) {
                int prefixCaret = Math.clamp(elementStartOffset + 3, 0, doc.getTextLength());
                editor.getCaretModel().moveToOffset(prefixCaret);
                return;
            }

            if (caretPolicy == PostRenameCaretPolicy.RECOVERY_INTERIOR_BODY_LINE) {
                int bodyCaret = StvnFencedStringDelimiterUtil.computeRestoredInteriorCaretOffset(
                    referenceCaretOffset, originalTag.length(), newTag.length(), doc.getTextLength()
                );
                editor.getCaretModel().moveToOffset(bodyCaret);
                return;
            }

            if (startedInInterior && StvnSettings.getInstance(project).isRestoreCaretAfterFenceTagRename()) {
                int restoredOffset = StvnFencedStringDelimiterUtil.computeRestoredInteriorCaretOffset(
                    referenceCaretOffset, originalTag.length(), newTag.length(), doc.getTextLength()
                );
                editor.getCaretModel().moveToOffset(restoredOffset);
                restoreViewportScroll(restoredOffset);
                return;
            }

            if (primarySide == DelimiterSide.OPEN) {
                int targetOffset = openBracketedTagMarker.isValid()
                    ? openBracketedTagMarker.getEndOffset() - 1
                    : openTagStart + newTag.length();
                editor.getCaretModel().moveToOffset(Math.clamp(targetOffset, 0, doc.getTextLength()));
            } else {
                int delta = newTag.length() - originalTag.length();
                int targetOffset = closeBracketedTagMarker.isValid()
                    ? closeBracketedTagMarker.getEndOffset() - 1
                    : initialSpan.closeTagRange().startOffset() + delta + newTag.length();
                editor.getCaretModel().moveToOffset(Math.clamp(targetOffset, 0, doc.getTextLength()));
            }
        } finally {
            disposeMarkers();
        }
    }

    private @Nullable String extractProposedTag(TemplateState state) {
        var range = state.getVariableRange("TAG");
        if (range != null) {
            return editor.getDocument().getText(range);
        }
        var value = state.getVariableValue("TAG");
        if (value != null) {
            return value.getText();
        }
        return null;
    }

    private boolean hasPayloadCollision(String newTag) {
        Document doc = editor.getDocument();
        int docLength = doc.getTextLength();
        int openDelta;
        if (openBracketedTagMarker.isValid()) {
            int inFlightOpenTagLen = Math.max(
                0,
                openBracketedTagMarker.getEndOffset() - openBracketedTagMarker.getStartOffset() - 2
            );
            openDelta = inFlightOpenTagLen - originalTag.length();
        } else {
            openDelta = newTag.length() - originalTag.length();
        }
        int absPayloadStart = initialSpan.openLineBreakEndOffset() + openDelta;
        int absPayloadEnd = closeBracketedTagMarker.isValid()
            ? closeBracketedTagMarker.getStartOffset()
            : initialSpan.closeDelimiterRange().startOffset() + openDelta;

        if (absPayloadStart < 0 || absPayloadEnd > docLength || absPayloadStart > absPayloadEnd) {
            return false;
        }

        CharSequence payload = doc.getCharsSequence().subSequence(absPayloadStart, absPayloadEnd);
        return StvnFencedStringDelimiterUtil.hasPayloadCollision(payload, newTag);
    }

    private void revertToOriginalTag() {
        if (reverted) {
            return;
        }
        reverted = true;

        Document doc = editor.getDocument();
        String canonicalBracketedTag = StvnVocabulary.DELIM_OPEN_BRACKET
            + originalTag
            + StvnVocabulary.DELIM_CLOSE_BRACKET;

        Runnable mutation = () -> {
            // 1. Revert closing delimiter first (higher offset) so opening marker offsets stay undisturbed
            if (closeBracketedTagMarker.isValid()) {
                doc.replaceString(
                    closeBracketedTagMarker.getStartOffset(),
                    closeBracketedTagMarker.getEndOffset(),
                    canonicalBracketedTag
                );
            } else {
                String fullText = doc.getText();
                int lastTriple = fullText.lastIndexOf(
                    "\"\"\"",
                    Math.min(fullText.length(), initialSpan.closeDelimiterRange().endOffset() + 1024)
                );
                if (lastTriple > initialSpan.fullRange().startOffset()) {
                    int closeBracket = fullText.lastIndexOf(']', lastTriple);
                    int openBracket = closeBracket >= 0 ? fullText.lastIndexOf('[', closeBracket) : -1;
                    if (openBracket >= initialSpan.fullRange().startOffset() && openBracket < closeBracket) {
                        doc.replaceString(openBracket, closeBracket + 1, canonicalBracketedTag);
                    }
                }
            }

            // 2. Revert opening delimiter second (lower offset)
            if (openBracketedTagMarker.isValid()) {
                doc.replaceString(
                    openBracketedTagMarker.getStartOffset(),
                    openBracketedTagMarker.getEndOffset(),
                    canonicalBracketedTag
                );
            } else {
                String updatedText = doc.getText();
                int openBracket = updatedText.indexOf('[', initialSpan.fullRange().startOffset());
                int closeBracket = openBracket >= 0 ? updatedText.indexOf(']', openBracket + 1) : -1;
                if (openBracket >= 0 && closeBracket > openBracket) {
                    doc.replaceString(openBracket, closeBracket + 1, canonicalBracketedTag);
                }
            }

            if (file.isValid()) {
                PsiDocumentManager.getInstance(project).commitDocument(doc);
            }
        };

        if (ApplicationManager.getApplication().isWriteAccessAllowed()) {
            mutation.run();
        } else {
            WriteCommandAction.runWriteCommandAction(project, mutation);
        }
    }

    private void applyRollbackCaretAndViewport() {
        Document doc = editor.getDocument();
        int target = Math.clamp(referenceCaretOffset, 0, doc.getTextLength());
        editor.getCaretModel().moveToOffset(target);
        if (startedInInterior) {
            restoreViewportScroll(target);
        }
    }

    private void restoreViewportScroll(int caretOffset) {
        var scrollingModel = editor.getScrollingModel();
        scrollingModel.scrollHorizontally(initialHorizontalScrollOffset);
        scrollingModel.scrollVertically(initialVerticalScrollOffset);
        Rectangle visibleArea = scrollingModel.getVisibleArea();
        if (visibleArea.width > 0 && visibleArea.height > 0) {
            Point caretPoint = editor.visualPositionToXY(editor.offsetToVisualPosition(caretOffset));
            if (!visibleArea.contains(caretPoint)) {
                scrollingModel.scrollToCaret(ScrollType.MAKE_VISIBLE);
            }
        }
    }

    private void disposeMarkers() {
        openBracketedTagMarker.dispose();
        closeBracketedTagMarker.dispose();
    }
}
