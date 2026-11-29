package org.stvnadore.plugin.validation.quickfix;

import com.intellij.codeInsight.intention.PriorityAction;
import com.intellij.codeInsight.intention.preview.IntentionPreviewUtils;
import com.intellij.codeInspection.LocalQuickFixAndIntentionActionOnPsiElement;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiComment;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiWhiteSpace;
import com.intellij.psi.util.PsiTreeUtil;
import org.jetbrains.annotations.NotNull;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.stvnadore.core.StvnVocabulary;
import org.stvnadore.plugin.StvnDefinitionsFile;
import org.stvnadore.plugin.StvnDefsIncludeFile;
import org.stvnadore.plugin.util.StvnMetaTemplateUtil;
import org.stvnadore.psi.DefsEntry;
import org.stvnadore.psi.MetaEntry;

/**
 * Surgical {@link PriorityAction.Priority#TOP} quick-fix that removes an empty {@code :use []}
 * or {@code :include []} directive statement while preserving surrounding sibling directives,
 * comments, and canonical blank-line hygiene across both {@code Pass A} and {@code Pass B}.
 *
 * @since 2.0.0
 */
@NullMarked
public final class StvnRemoveEmptyDirectiveStmtQuickFix
        extends LocalQuickFixAndIntentionActionOnPsiElement
        implements PriorityAction {

    /** Canonical STE action text for removing an empty {@code :use []} statement. */
    public static final String REMOVE_EMPTY_USE_NAME =
        "Remove empty '" + StvnVocabulary.KEYWORD_USE + "' statement";

    /** Canonical STE action text for removing an empty {@code :include []} statement. */
    public static final String REMOVE_EMPTY_INCLUDE_NAME =
        "Remove empty '" + StvnVocabulary.KEYWORD_INCLUDE + "' statement";

    @SafeFieldForPreview
    private final boolean useDirective;

    /**
     * Constructs a surgical removal quick-fix anchored to an empty {@code UseStmt} or {@code IncludeStmt}.
     *
     * @param directiveStmt target {@code UseStmt} or {@code IncludeStmt}
     * @param useDirective  {@code true} for {@code :use []}; {@code false} for {@code :include []}
     */
    public StvnRemoveEmptyDirectiveStmtQuickFix(PsiElement directiveStmt, boolean useDirective) {
        super(directiveStmt);
        this.useDirective = useDirective;
    }

    @Override
    public @NotNull Priority getPriority() {
        return Priority.TOP;
    }

    @Override
    public @NotNull String getText() {
        return useDirective ? REMOVE_EMPTY_USE_NAME : REMOVE_EMPTY_INCLUDE_NAME;
    }

    @Override
    public @NotNull String getFamilyName() {
        return getText();
    }

    @Override
    public void invoke(
            @NotNull Project project,
            @NotNull PsiFile file,
            @Nullable Editor editor,
            @NotNull PsiElement startElement,
            @NotNull PsiElement endElement
    ) {
        Document document = file.getViewProvider().getDocument();
        if (document == null) {
            startElement.delete();
            return;
        }
        PsiDocumentManager docManager = PsiDocumentManager.getInstance(project);
        boolean commitPhysical = file.isPhysical()
            && !IntentionPreviewUtils.isPreviewElement(startElement)
            && !IntentionPreviewUtils.isPreviewElement(file);
        if (commitPhysical) {
            docManager.doPostponedOperationsAndUnblockDocument(document);
        }

        DefsEntry enclosingDefs = startElement.getParent() instanceof DefsEntry d ? d : null;
        PsiElement targetToExcise = (enclosingDefs != null
                && isSoleChildOfCommentFreeDefsInPayload(enclosingDefs, startElement, file))
            ? enclosingDefs
            : startElement;

        exciseStatementWithBlankLineHygiene(document, targetToExcise.getTextRange());
        if (commitPhysical) {
            docManager.commitDocument(document);
        }
    }

    static void exciseStatementWithBlankLineHygiene(Document document, TextRange targetRange) {
        CharSequence chars = document.getCharsSequence();
        int len = chars.length();
        int start = targetRange.getStartOffset();
        int end = targetRange.getEndOffset();

        int startLine = document.getLineNumber(start);
        int endLine = document.getLineNumber(Math.max(start, end - 1));
        int lineStart = document.getLineStartOffset(startLine);
        int lineEnd = document.getLineEndOffset(endLine);

        boolean onlyWsBefore = isHorizontalWhitespace(chars, lineStart, start);
        boolean onlyWsAfter = isHorizontalWhitespace(chars, end, lineEnd);

        int delStart;
        int delEnd;
        if (onlyWsBefore && onlyWsAfter) {
            delStart = lineStart;
            delEnd = advancePastSingleLineBreak(chars, lineEnd, len);
            if (delEnd == lineEnd && delStart > 0) {
                delStart = retreatPastSingleLineBreak(chars, delStart);
            }
        } else if (onlyWsBefore) {
            delStart = start;
            delEnd = advanceHorizontalWhitespace(chars, end, lineEnd);
        } else {
            delStart = retreatHorizontalWhitespace(chars, start, lineStart);
            delEnd = end;
        }

        document.deleteString(delStart, delEnd);
        collapseAdjacentBlankLineSurplus(document, Math.min(delStart, document.getTextLength()));
    }

    private static void collapseAdjacentBlankLineSurplus(Document document, int pivotOffset) {
        int lineCount = document.getLineCount();
        if (lineCount == 0) {
            return;
        }
        int pivotLine = document.getLineNumber(Math.min(pivotOffset, Math.max(0, document.getTextLength() - 1)));
        CharSequence chars = document.getCharsSequence();

        int firstBlank = pivotLine;
        while (firstBlank > 0 && isLineBlank(document, chars, firstBlank - 1)) {
            firstBlank--;
        }
        if (!isLineBlank(document, chars, firstBlank)) {
            return;
        }
        int lastBlank = firstBlank;
        while (lastBlank + 1 < lineCount && isLineBlank(document, chars, lastBlank + 1)) {
            lastBlank++;
        }

        char openBrace = StvnVocabulary.DELIM_OPEN_BRACE.charAt(0);
        char closeBrace = StvnVocabulary.DELIM_CLOSE_BRACE.charAt(0);
        boolean prevEndsOpenBrace = firstBlank > 0 && lineTrimmedEndsWith(document, chars, firstBlank - 1, openBrace);
        boolean nextStartsCloseBrace = lastBlank + 1 < lineCount
            && lineTrimmedStartsWith(document, chars, lastBlank + 1, closeBrace);

        int keepBlankLines = (prevEndsOpenBrace || nextStartsCloseBrace) ? 0 : 1;
        int totalBlankLines = lastBlank - firstBlank + 1;
        if (totalBlankLines <= keepBlankLines) {
            return;
        }
        int removeFromLine = firstBlank + keepBlankLines;
        int removeStart = document.getLineStartOffset(removeFromLine);
        int removeEnd = advancePastSingleLineBreak(chars, document.getLineEndOffset(lastBlank), chars.length());
        document.deleteString(removeStart, removeEnd);
    }

    private static boolean isLineBlank(Document doc, CharSequence chars, int line) {
        return isHorizontalWhitespace(chars, doc.getLineStartOffset(line), doc.getLineEndOffset(line));
    }

    private static boolean lineTrimmedEndsWith(Document doc, CharSequence chars, int line, char expected) {
        int s = doc.getLineStartOffset(line);
        int e = doc.getLineEndOffset(line);
        while (e > s && (chars.charAt(e - 1) == ' ' || chars.charAt(e - 1) == '\t')) {
            e--;
        }
        return e > s && chars.charAt(e - 1) == expected;
    }

    private static boolean lineTrimmedStartsWith(Document doc, CharSequence chars, int line, char expected) {
        int s = doc.getLineStartOffset(line);
        int e = doc.getLineEndOffset(line);
        while (s < e && (chars.charAt(s) == ' ' || chars.charAt(s) == '\t')) {
            s++;
        }
        return s < e && chars.charAt(s) == expected;
    }

    private static boolean isSoleChildOfCommentFreeDefsInPayload(
            DefsEntry defsEntry,
            PsiElement targetStmt,
            PsiFile file
    ) {
        if (isDefsSchemaDocument(file) || !PsiTreeUtil.findChildrenOfType(defsEntry, PsiComment.class).isEmpty()) {
            return false;
        }
        for (PsiElement child = defsEntry.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child == targetStmt || child instanceof PsiWhiteSpace) {
                continue;
            }
            if (child.getTextRange().equals(targetStmt.getTextRange())) {
                continue;
            }
            String text = child.getText();
            if (StvnVocabulary.KEYWORD_DEFS.equals(text)
                    || StvnVocabulary.DELIM_OPEN_BRACE.equals(text)
                    || StvnVocabulary.DELIM_CLOSE_BRACE.equals(text)) {
                continue;
            }
            return false;
        }
        return true;
    }

    private static boolean isDefsSchemaDocument(PsiFile file) {
        if (file instanceof StvnDefinitionsFile || file instanceof StvnDefsIncludeFile) {
            return true;
        }
        String expectedKind = StvnMetaTemplateUtil.resolveExpectedKind(file.getName());
        if (StvnVocabulary.KIND_KW_DEFS.equals(expectedKind)
                || StvnVocabulary.KIND_KW_DEFS_INCLUDE.equals(expectedKind)) {
            return true;
        }
        MetaEntry meta = PsiTreeUtil.findChildOfType(file, MetaEntry.class);
        if (meta != null && meta.getMetaBlock() != null) {
            for (var item : meta.getMetaBlock().getMetaElementList()) {
                var kindFacet = item.getMetaKindFacet();
                if (kindFacet != null) {
                    String text = kindFacet.getText();
                    return text.contains(StvnVocabulary.KIND_KW_DEFS_INCLUDE)
                        || text.contains(StvnVocabulary.KIND_KW_DEFS);
                }
            }
        }
        return false;
    }

    private static boolean isHorizontalWhitespace(CharSequence chars, int from, int to) {
        for (int i = from; i < to; i++) {
            char c = chars.charAt(i);
            if (c != ' ' && c != '\t') {
                return false;
            }
        }
        return true;
    }

    private static int advanceHorizontalWhitespace(CharSequence chars, int from, int limit) {
        int cur = from;
        while (cur < limit && (chars.charAt(cur) == ' ' || chars.charAt(cur) == '\t')) {
            cur++;
        }
        return cur;
    }

    private static int retreatHorizontalWhitespace(CharSequence chars, int from, int floor) {
        int cur = from;
        while (cur > floor && (chars.charAt(cur - 1) == ' ' || chars.charAt(cur - 1) == '\t')) {
            cur--;
        }
        return cur;
    }

    private static int advancePastSingleLineBreak(CharSequence chars, int lineEnd, int len) {
        if (lineEnd < len && chars.charAt(lineEnd) == '\r') {
            return (lineEnd + 1 < len && chars.charAt(lineEnd + 1) == '\n') ? lineEnd + 2 : lineEnd + 1;
        }
        if (lineEnd < len && chars.charAt(lineEnd) == '\n') {
            return lineEnd + 1;
        }
        return lineEnd;
    }

    private static int retreatPastSingleLineBreak(CharSequence chars, int lineStart) {
        if (lineStart > 0 && chars.charAt(lineStart - 1) == '\n') {
            return (lineStart > 1 && chars.charAt(lineStart - 2) == '\r') ? lineStart - 2 : lineStart - 1;
        }
        if (lineStart > 0 && chars.charAt(lineStart - 1) == '\r') {
            return lineStart - 1;
        }
        return lineStart;
    }
}
