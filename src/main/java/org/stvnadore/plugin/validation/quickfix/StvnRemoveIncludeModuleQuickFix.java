package org.stvnadore.plugin.validation.quickfix;

import com.intellij.codeInsight.intention.FileModifier.SafeFieldForPreview;
import com.intellij.codeInsight.intention.PriorityAction;
import com.intellij.codeInsight.intention.preview.IntentionPreviewInfo;
import com.intellij.codeInspection.LocalQuickFixAndIntentionActionOnPsiElement;
import com.intellij.codeInspection.ProblemDescriptor;
import com.intellij.lang.ASTNode;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiComment;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.util.PsiTreeUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jspecify.annotations.NullMarked;
import org.stvnadore.core.StvnVocabulary;
import org.stvnadore.plugin.validation.StvnFlatDocumentIncludeInspection;
import org.stvnadore.psi.IncludeElement;
import org.stvnadore.psi.IncludeStmt;
import org.stvnadore.psi.StvnTypes;

import java.util.ArrayList;
import java.util.List;

/**
 * Top-priority quick-fix ({@link Priority#TOP}) that removes a duplicate or unresolved module
 * path literal from an {@code :include} directive, excising strictly the offending
 * {@link IncludeElement} when sibling module paths exist or removing the enclosing
 * {@link IncludeStmt} when it is the sole entry so an empty {@code :include []} {@code E004}
 * error is never introduced.
 *
 * @since 2.0.0
 */
@NullMarked
public final class StvnRemoveIncludeModuleQuickFix
        extends LocalQuickFixAndIntentionActionOnPsiElement implements PriorityAction {

    @SafeFieldForPreview
    private final String modulePath;

    @SafeFieldForPreview
    private final boolean duplicateModule;

    private StvnRemoveIncludeModuleQuickFix(PsiElement element, String modulePath, boolean duplicateModule) {
        super(element);
        this.modulePath = modulePath;
        this.duplicateModule = duplicateModule;
    }

    /**
     * Creates a quick-fix removing a duplicate module path literal ({@code DUPLICATE_MODULE_IMPORT}).
     *
     * @param element    offending {@code StringLiteral} or {@link IncludeElement}
     * @param modulePath decoded module path string
     * @return configured {@link StvnRemoveIncludeModuleQuickFix}
     */
    public static StvnRemoveIncludeModuleQuickFix forDuplicateModule(PsiElement element, String modulePath) {
        return new StvnRemoveIncludeModuleQuickFix(element, modulePath, true);
    }

    /**
     * Creates a quick-fix removing a missing or invalid module path literal ({@code MODULE_IMPORT_FAILED}).
     *
     * @param element    offending {@code StringLiteral} or {@link IncludeElement}
     * @param modulePath decoded module path string
     * @return configured {@link StvnRemoveIncludeModuleQuickFix}
     */
    public static StvnRemoveIncludeModuleQuickFix forUnresolvedModule(PsiElement element, String modulePath) {
        return new StvnRemoveIncludeModuleQuickFix(element, modulePath, false);
    }

    @Override
    public @NotNull Priority getPriority() {
        return Priority.TOP;
    }

    @Override
    public @NotNull String getText() {
        String kind = duplicateModule ? "duplicate" : "unresolved";
        return "Remove " + kind + " module '" + modulePath + "' from '" + StvnVocabulary.KEYWORD_INCLUDE + "'";
    }

    @Override
    public @NotNull String getFamilyName() {
        String kind = duplicateModule ? "duplicate" : "unresolved";
        return "Remove " + kind + " module from '" + StvnVocabulary.KEYWORD_INCLUDE + "'";
    }

    @Override
    public boolean isAvailable(
            @NotNull Project project,
            @NotNull PsiFile file,
            @NotNull PsiElement startElement,
            @NotNull PsiElement endElement
    ) {
        return startElement.isValid()
            && PsiTreeUtil.getParentOfType(startElement, IncludeStmt.class, false) != null;
    }

    @Override
    public @NotNull IntentionPreviewInfo generatePreview(
            @NotNull Project project,
            @NotNull Editor editor,
            @NotNull PsiFile file
    ) {
        PsiElement origStart = getStartElement();
        if (origStart == null || !origStart.isValid()) {
            return IntentionPreviewInfo.EMPTY;
        }
        PsiElement previewElem = origStart.getContainingFile() == file
            ? origStart
            : PsiTreeUtil.findSameElementInCopy(origStart, file);
        removeModuleFromInclude(project, previewElem);
        return IntentionPreviewInfo.DIFF;
    }

    @Override
    public @NotNull IntentionPreviewInfo generatePreview(
            @NotNull Project project,
            @NotNull ProblemDescriptor previewDescriptor
    ) {
        PsiElement previewElem = previewDescriptor.getPsiElement();
        if (previewElem == null) {
            return IntentionPreviewInfo.EMPTY;
        }
        removeModuleFromInclude(project, previewElem);
        return IntentionPreviewInfo.DIFF;
    }

    @Override
    public void invoke(
            @NotNull Project project,
            @NotNull PsiFile file,
            @Nullable Editor editor,
            @NotNull PsiElement startElement,
            @NotNull PsiElement endElement
    ) {
        removeModuleFromInclude(project, startElement);
    }

    /**
     * Removes either strictly the offending {@link IncludeElement} (when the enclosing
     * {@link IncludeStmt} contains two or more elements) or the entire {@link IncludeStmt}
     * (when it is the sole element, preserving any interior {@code //} comments at {@code :defs}
     * indentation level).
     *
     * @param project active project
     * @param anchor  anchor PSI element inside the target {@link IncludeElement} or {@link IncludeStmt}
     */
    public static void removeModuleFromInclude(Project project, PsiElement anchor) {
        IncludeStmt includeStmt = anchor instanceof IncludeStmt inc
            ? inc
            : PsiTreeUtil.getParentOfType(anchor, IncludeStmt.class, false);
        if (includeStmt == null) {
            return;
        }
        IncludeElement includeElem = anchor instanceof IncludeElement ie
            ? ie
            : PsiTreeUtil.getParentOfType(anchor, IncludeElement.class, false);
        List<IncludeElement> elements = includeStmt.getIncludeElementList();
        if (includeElem != null && elements.size() > 1) {
            removeSingleIncludeElementPreserveComments(project, includeStmt, includeElem);
            return;
        }
        List<String> interiorComments = extractInteriorBracketComments(includeStmt);
        if (!interiorComments.isEmpty()) {
            replaceDirectiveWithInteriorComments(project, includeStmt, interiorComments);
            return;
        }
        StvnFlatDocumentIncludeInspection.removeDirectiveFromDefs(project, includeStmt);
    }

    private static List<String> extractInteriorBracketComments(IncludeStmt stmt) {
        ASTNode lbrack = stmt.getNode().findChildByType(StvnTypes.LBRACK);
        ASTNode rbrack = stmt.getNode().findChildByType(StvnTypes.RBRACK);
        if (lbrack == null || rbrack == null) {
            return List.of();
        }
        int start = lbrack.getTextRange().getEndOffset();
        int end = rbrack.getStartOffset();
        List<String> comments = new ArrayList<>();
        for (PsiComment comment : PsiTreeUtil.findChildrenOfType(stmt, PsiComment.class)) {
            int cs = comment.getTextRange().getStartOffset();
            int ce = comment.getTextRange().getEndOffset();
            if (cs >= start && ce <= end) {
                comments.add(comment.getText().trim());
            }
        }
        return comments;
    }

    private static void replaceDirectiveWithInteriorComments(
            Project project,
            IncludeStmt stmt,
            List<String> commentTexts
    ) {
        PsiFile file = stmt.getContainingFile();
        if (file == null) {
            return;
        }
        Document doc = file.getViewProvider().getDocument();
        if (doc == null) {
            doc = PsiDocumentManager.getInstance(project).getDocument(file);
        }
        if (doc == null) {
            return;
        }
        PsiDocumentManager docManager = PsiDocumentManager.getInstance(project);
        if (file.isPhysical()) {
            docManager.doPostponedOperationsAndUnblockDocument(doc);
        }

        CharSequence chars = doc.getCharsSequence();
        int stmtStart = stmt.getTextRange().getStartOffset();
        int stmtEnd = stmt.getTextRange().getEndOffset();
        int lineStart = stmtStart;
        while (lineStart > 0 && (chars.charAt(lineStart - 1) == ' ' || chars.charAt(lineStart - 1) == '\t')) {
            lineStart--;
        }
        boolean ownsPrefix = lineStart == 0 || chars.charAt(lineStart - 1) == '\n';
        String indent = ownsPrefix ? chars.subSequence(lineStart, stmtStart).toString() : "";

        StringBuilder replacement = new StringBuilder();
        for (int i = 0; i < commentTexts.size(); i++) {
            if (i > 0 || ownsPrefix) {
                replacement.append(indent);
            }
            replacement.append(commentTexts.get(i));
            if (i + 1 < commentTexts.size()) {
                replacement.append('\n');
            }
        }

        int repStart = ownsPrefix ? lineStart : stmtStart;
        doc.replaceString(repStart, stmtEnd, replacement.toString());
        docManager.commitDocument(doc);
    }

    private static void removeSingleIncludeElementPreserveComments(
            Project project,
            IncludeStmt includeStmt,
            IncludeElement targetElem
    ) {
        PsiFile file = includeStmt.getContainingFile();
        if (file == null) {
            return;
        }
        Document doc = file.getViewProvider().getDocument();
        if (doc == null) {
            doc = PsiDocumentManager.getInstance(project).getDocument(file);
        }
        if (doc == null) {
            return;
        }
        PsiDocumentManager docManager = PsiDocumentManager.getInstance(project);
        if (file.isPhysical()) {
            docManager.doPostponedOperationsAndUnblockDocument(doc);
        }

        CharSequence chars = doc.getCharsSequence();
        int start = targetElem.getTextRange().getStartOffset();
        int end = targetElem.getTextRange().getEndOffset();

        int lineStart = start;
        while (lineStart > 0 && (chars.charAt(lineStart - 1) == ' ' || chars.charAt(lineStart - 1) == '\t')) {
            lineStart--;
        }
        int wsEnd = end;
        while (wsEnd < chars.length() && (chars.charAt(wsEnd) == ' ' || chars.charAt(wsEnd) == '\t')) {
            wsEnd++;
        }

        boolean ownsLinePrefix = lineStart == 0 || chars.charAt(lineStart - 1) == '\n';
        if (ownsLinePrefix
                && (wsEnd == chars.length() || chars.charAt(wsEnd) == '\n' || chars.charAt(wsEnd) == '\r')) {
            int deleteEnd = advancePastSingleNewline(chars, wsEnd, wsEnd);
            doc.deleteString(lineStart, deleteEnd);
        } else if (ownsLinePrefix
                && wsEnd + 1 < chars.length()
                && chars.charAt(wsEnd) == '/'
                && chars.charAt(wsEnd + 1) == '/') {
            doc.deleteString(start, wsEnd);
        } else {
            boolean followedByInlineCommentOrClose = wsEnd >= chars.length()
                || chars.charAt(wsEnd) == '\n'
                || chars.charAt(wsEnd) == '\r'
                || chars.charAt(wsEnd) == ']'
                || (wsEnd + 1 < chars.length() && chars.charAt(wsEnd) == '/' && chars.charAt(wsEnd + 1) == '/');
            if (!followedByInlineCommentOrClose && wsEnd > end) {
                doc.deleteString(start, wsEnd);
            } else if (lineStart < start && chars.charAt(lineStart - 1) != '[') {
                doc.deleteString(lineStart, end);
            } else if (lineStart < start && chars.charAt(lineStart - 1) == '[') {
                int keepSingleSpace = Math.min(start, lineStart + 1);
                doc.deleteString(keepSingleSpace, end);
            } else {
                doc.deleteString(start, end);
            }
        }
        docManager.commitDocument(doc);
    }

    private static int advancePastSingleNewline(CharSequence chars, int wsEnd, int fallbackEnd) {
        if (wsEnd < chars.length()) {
            if (chars.charAt(wsEnd) == '\r') {
                return (wsEnd + 1 < chars.length() && chars.charAt(wsEnd + 1) == '\n') ? wsEnd + 2 : wsEnd + 1;
            }
            if (chars.charAt(wsEnd) == '\n') {
                return wsEnd + 1;
            }
        }
        return fallbackEnd;
    }
}
