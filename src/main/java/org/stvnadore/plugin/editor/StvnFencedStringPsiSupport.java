package org.stvnadore.plugin.editor;

import com.intellij.codeInsight.template.Template;
import com.intellij.codeInsight.template.TemplateManager;
import com.intellij.codeInsight.template.impl.ConstantNode;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.RangeMarker;
import com.intellij.openapi.editor.ScrollType;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.util.DocumentUtil;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.stvnadore.plugin.util.StvnFencedStringDelimiterUtil;
import org.stvnadore.plugin.util.StvnFencedStringDelimiterUtil.DelimiterSide;
import org.stvnadore.plugin.util.StvnFencedStringDelimiterUtil.FencedDelimiterSpan;
import org.stvnadore.plugin.util.StvnFencedStringDelimiterUtil.SpanRange;
import org.stvnadore.psi.StringLiteral;
import org.stvnadore.psi.StvnTypes;
import org.stvnadore.psi.TypeKeyword;
import org.stvnadore.psi.ValueKeyword;

import java.util.Optional;

/**
 * PSI resolution and inline live-template orchestration bridge for STVN fenced string delimiter UX.
 */
@NullMarked
public final class StvnFencedStringPsiSupport {

    private static final String PRIMARY_VAR = "TAG";
    private static final String MIRROR_OPEN_VAR = "OPEN_TAG";
    private static final String MIRROR_CLOSE_VAR = "CLOSE_TAG";

    private StvnFencedStringPsiSupport() {
    }

    /**
     * Post-completion and post-cancellation caret placement contract for fence-tag live templates.
     */
    public enum PostRenameCaretPolicy {
        /** Standard {@code Shift+F6}: restore interior caret and scroll when enabled, else stay on snapped delimiter. */
        SHIFT_F6_SNAPPED_OR_RESTORE_INTERIOR,
        /** Post-conversion string fencing: place caret after opening triple quotes ({@code [TAG]} prefix). */
        CONVERSION_OPEN_TRIPLE_QUOTE_PREFIX,
        /** Post-conversion incomplete opener recovery: place caret on the blank indented interior body line. */
        RECOVERY_INTERIOR_BODY_LINE
    }

    /**
     * Resolved {@code LITERAL_STRING_FENCED} leaf element paired with its parsed {@link FencedDelimiterSpan}.
     *
     * @param fencedLeaf {@code LITERAL_STRING_FENCED} PSI leaf element
     * @param span       immutable delimiter coordinate record
     */
    public record ResolvedFencedString(PsiElement fencedLeaf, FencedDelimiterSpan span) {
    }

    /**
     * Converts a pure-Java {@link SpanRange} into an IntelliJ {@link TextRange}.
     *
     * @param spanRange half-open coordinate span
     * @return equivalent {@link TextRange}
     */
    public static TextRange toTextRange(SpanRange spanRange) {
        return new TextRange(spanRange.startOffset(), spanRange.endOffset());
    }

    /**
     * Extracts and parses a {@code LITERAL_STRING_FENCED} leaf from {@code candidate}, if valid.
     *
     * @param candidate PSI element at or enclosing a fenced string token
     * @return resolved leaf and span, or {@link Optional#empty()}
     */
    public static Optional<ResolvedFencedString> extractValidFencedString(@Nullable PsiElement candidate) {
        PsiElement leaf = findFencedStringLeaf(candidate);
        if (leaf == null) {
            return Optional.empty();
        }
        return StvnFencedStringDelimiterUtil.parse(leaf.getText(), leaf.getTextRange().getStartOffset())
            .map(span -> new ResolvedFencedString(leaf, span));
    }

    /**
     * Locates a {@code LITERAL_STRING_FENCED} leaf starting at {@code exactStartOffset} in {@code file}.
     *
     * @param file             enclosing STVN PSI file
     * @param exactStartOffset expected {@code fullRange.startOffset}
     * @return resolved fenced string, or {@link Optional#empty()}
     */
    public static Optional<ResolvedFencedString> findFencedStringStartingAt(PsiFile file, int exactStartOffset) {
        if (exactStartOffset < 0 || exactStartOffset >= file.getTextLength()) {
            return Optional.empty();
        }
        return extractValidFencedString(file.findElementAt(exactStartOffset))
            .filter(resolved -> resolved.span().fullRange().startOffset() == exactStartOffset);
    }

    /**
     * Resolves a balanced {@code LITERAL_STRING_FENCED} across its inclusive {@code [startOffset, endOffset]}
     * span while yielding to symbol rename whenever an adjacent {@code TypeKeyword} or {@code ValueKeyword}
     * touches {@code startOffset} or {@code endOffset}.
     *
     * @param file        enclosing STVN PSI file
     * @param caretOffset 0-based editor caret offset
     * @return resolved fenced string, or {@link Optional#empty()} when outside or yielding to symbol rename
     */
    public static Optional<ResolvedFencedString> resolveFencedStringForRename(PsiFile file, int caretOffset) {
        int textLength = file.getTextLength();
        if (caretOffset < 0 || caretOffset > textLength) {
            return Optional.empty();
        }

        PsiElement atCaret = caretOffset < textLength ? file.findElementAt(caretOffset) : null;
        PsiElement beforeCaret = caretOffset > 0 ? file.findElementAt(caretOffset - 1) : null;

        Optional<ResolvedFencedString> resolvedAt = extractValidFencedString(atCaret);
        if (resolvedAt.isPresent()) {
            ResolvedFencedString candidate = resolvedAt.get();
            if (caretOffset == candidate.span().fullRange().startOffset()
                    && isRenameableSymbolToken(beforeCaret)) {
                return Optional.empty();
            }
            if (candidate.span().containsCaretInclusive(caretOffset)) {
                return Optional.of(candidate);
            }
        }

        Optional<ResolvedFencedString> resolvedBefore = extractValidFencedString(beforeCaret);
        if (resolvedBefore.isPresent()) {
            ResolvedFencedString candidate = resolvedBefore.get();
            if (caretOffset == candidate.span().fullRange().endOffset()
                    && !isRenameableSymbolToken(atCaret)) {
                return Optional.of(candidate);
            }
        }

        return Optional.empty();
    }

    /**
     * Checks whether {@code leaf} belongs to a renameable STVN {@code TypeKeyword} or {@code ValueKeyword}.
     *
     * @param leaf PSI leaf token adjacent to a fenced string boundary
     * @return {@code true} when standard symbol rename owns the boundary offset
     */
    public static boolean isRenameableSymbolToken(@Nullable PsiElement leaf) {
        if (leaf == null) {
            return false;
        }
        return PsiTreeUtil.getParentOfType(leaf, TypeKeyword.class, false) != null
            || PsiTreeUtil.getParentOfType(leaf, ValueKeyword.class, false) != null;
    }

    /**
     * Launches a linked inline live-template session synchronizing the opening and closing {@code [TAG]}
     * slots of {@code resolved}, scrolling the primary {@code [TAG]} smoothly into view.
     *
     * @param project              active IntelliJ project
     * @param editor               active text editor
     * @param file                 enclosing STVN PSI file
     * @param resolved             resolved fenced string leaf and delimiter coordinates
     * @param primarySide          which delimiter ({@link DelimiterSide#OPEN} or {@link DelimiterSide#CLOSE}) is primary
     * @param caretPolicy          post-finish and post-cancel caret restoration policy
     * @param referenceCaretOffset initial caret offset (for {@code Shift+F6}) or target body/prefix caret offset (for conversion)
     */
    public static void startFenceTagRenameTemplate(
            Project project,
            Editor editor,
            PsiFile file,
            ResolvedFencedString resolved,
            DelimiterSide primarySide,
            PostRenameCaretPolicy caretPolicy,
            int referenceCaretOffset
    ) {
        FencedDelimiterSpan span = resolved.span();
        boolean startedInInterior = caretPolicy == PostRenameCaretPolicy.SHIFT_F6_SNAPPED_OR_RESTORE_INTERIOR
            && span.isCaretInInteriorBody(referenceCaretOffset);
        int initialHorizontalScroll = editor.getScrollingModel().getHorizontalScrollOffset();
        int initialVerticalScroll = editor.getScrollingModel().getVerticalScrollOffset();

        Runnable launchAction = () -> {
            Document doc = editor.getDocument();
            int containerStart = span.fullRange().startOffset();
            int containerEnd = span.fullRange().endOffset();
            if (containerStart < 0 || containerEnd > doc.getTextLength()) {
                return;
            }

            String text = doc.getCharsSequence().subSequence(containerStart, containerEnd).toString();
            int relOpenStart = span.openTagRange().startOffset() - containerStart;
            int relOpenEnd = span.openTagRange().endOffset() - containerStart;
            int relCloseStart = span.closeTagRange().startOffset() - containerStart;
            int relCloseEnd = span.closeTagRange().endOffset() - containerStart;
            String tag = span.tag();

            int relEndVarOffset = switch (caretPolicy) {
                case CONVERSION_OPEN_TRIPLE_QUOTE_PREFIX -> 3;
                case RECOVERY_INTERIOR_BODY_LINE -> Math.clamp(
                    referenceCaretOffset - containerStart,
                    relOpenEnd,
                    relCloseStart
                );
                case SHIFT_F6_SNAPPED_OR_RESTORE_INTERIOR -> -1;
            };

            Template template = TemplateManager.getInstance(project).createTemplate("", "");
            template.setInline(true);
            template.setToIndent(false);
            template.setToReformat(false);
            template.setScrollToTemplate(true);

            if (relEndVarOffset == 3) {
                template.addTextSegment(text.substring(0, 3));
                template.addEndVariable();
                template.addTextSegment(text.substring(3, relOpenStart));
            } else {
                template.addTextSegment(text.substring(0, relOpenStart));
            }

            if (primarySide == DelimiterSide.OPEN) {
                template.addVariable(PRIMARY_VAR, new ConstantNode(tag), new ConstantNode(tag), true);
            } else {
                template.addVariableSegment(MIRROR_OPEN_VAR);
            }

            if (relEndVarOffset >= relOpenEnd && relEndVarOffset <= relCloseStart) {
                template.addTextSegment(text.substring(relOpenEnd, relEndVarOffset));
                template.addEndVariable();
                template.addTextSegment(text.substring(relEndVarOffset, relCloseStart));
            } else {
                template.addTextSegment(text.substring(relOpenEnd, relCloseStart));
            }

            if (primarySide == DelimiterSide.CLOSE) {
                template.addVariable(PRIMARY_VAR, new ConstantNode(tag), new ConstantNode(tag), true);
            } else {
                template.addVariableSegment(MIRROR_CLOSE_VAR);
            }

            template.addTextSegment(text.substring(relCloseEnd));

            if (primarySide == DelimiterSide.OPEN) {
                template.addVariable(MIRROR_CLOSE_VAR, PRIMARY_VAR, PRIMARY_VAR, false);
            } else {
                template.addVariable(MIRROR_OPEN_VAR, PRIMARY_VAR, PRIMARY_VAR, false);
            }

            RangeMarker openBracketedTagMarker = doc.createRangeMarker(
                span.openTagRange().startOffset() - 1,
                span.openTagRange().endOffset() + 1
            );
            openBracketedTagMarker.setGreedyToLeft(false);
            openBracketedTagMarker.setGreedyToRight(false);

            RangeMarker closeBracketedTagMarker = doc.createRangeMarker(
                span.closeTagRange().startOffset() - 1,
                span.closeTagRange().endOffset() + 1
            );
            closeBracketedTagMarker.setGreedyToLeft(false);
            closeBracketedTagMarker.setGreedyToRight(false);

            DocumentUtil.executeInBulk(doc, true, () -> {
                doc.deleteString(span.closeTagRange().startOffset(), span.closeTagRange().endOffset());
                doc.deleteString(span.openTagRange().startOffset(), span.openTagRange().endOffset());
            });

            var listener = new StvnFencedStringTagRenameListener(
                project,
                editor,
                file,
                span,
                openBracketedTagMarker,
                closeBracketedTagMarker,
                primarySide,
                caretPolicy,
                referenceCaretOffset,
                startedInInterior,
                initialHorizontalScroll,
                initialVerticalScroll
            );

            editor.getCaretModel().moveToOffset(containerStart);
            TemplateManager.getInstance(project).startTemplate(editor, template, listener);
            editor.getScrollingModel().scrollToCaret(ScrollType.MAKE_VISIBLE);
        };

        if (ApplicationManager.getApplication().isWriteAccessAllowed()) {
            launchAction.run();
        } else {
            WriteCommandAction.runWriteCommandAction(project, launchAction);
        }
    }

    private static @Nullable PsiElement findFencedStringLeaf(@Nullable PsiElement element) {
        if (element == null) {
            return null;
        }
        if (element.getNode() != null && element.getNode().getElementType() == StvnTypes.LITERAL_STRING_FENCED) {
            return element;
        }
        if (element instanceof StringLiteral sl && sl.getNode() != null) {
            var child = sl.getNode().findChildByType(StvnTypes.LITERAL_STRING_FENCED);
            if (child != null) {
                return child.getPsi();
            }
        }
        PsiElement parent = element.getParent();
        if (parent != null && parent.getNode() != null
                && parent.getNode().getElementType() == StvnTypes.LITERAL_STRING_FENCED) {
            return parent;
        }
        return null;
    }
}
