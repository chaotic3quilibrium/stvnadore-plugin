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
import org.stvnadore.psi.PackageEnclosure;
import org.stvnadore.psi.StvnTypes;

import java.util.ArrayList;
import java.util.List;

/**
 * Quick-fix removing an empty {@code :package :pkg {}} block (Case A) or a declaration-free
 * {@code :use}-only {@code :package} enclosure (Case B), preserving interior {@code //} comments
 * at the enclosing {@code :defs} indentation level when removing comment-only Case A blocks and
 * omitting comment-free empty {@code :defs} sections in payload documents.
 *
 * @since 2.0.0
 */
@NullMarked
public final class StvnRemoveEmptyPackageQuickFix
        extends LocalQuickFixAndIntentionActionOnPsiElement implements PriorityAction {

    @SafeFieldForPreview
    private final boolean emptyBraceBlock;

    @SafeFieldForPreview
    private final Priority priority;

    private StvnRemoveEmptyPackageQuickFix(
            PackageEnclosure pkg,
            boolean emptyBraceBlock,
            Priority priority
    ) {
        super(pkg);
        this.emptyBraceBlock = emptyBraceBlock;
        this.priority = priority;
    }

    /**
     * Creates a top-priority quick-fix removing an empty or comment-only {@code :package :pkg {}} block.
     *
     * @param pkg offending empty {@link PackageEnclosure}
     * @return configured {@link StvnRemoveEmptyPackageQuickFix}
     */
    public static StvnRemoveEmptyPackageQuickFix forEmptyBlock(PackageEnclosure pkg) {
        return new StvnRemoveEmptyPackageQuickFix(pkg, true, Priority.TOP);
    }

    /**
     * Creates a quick-fix removing a declaration-free {@code :use}-only {@code :package} enclosure.
     *
     * @param pkg      offending declaration-free {@link PackageEnclosure}
     * @param priority quick-fix menu priority
     * @return configured {@link StvnRemoveEmptyPackageQuickFix}
     */
    public static StvnRemoveEmptyPackageQuickFix forDeclarationFreeEnclosure(
            PackageEnclosure pkg,
            Priority priority
    ) {
        return new StvnRemoveEmptyPackageQuickFix(pkg, false, priority);
    }

    @Override
    public @NotNull Priority getPriority() {
        return priority;
    }

    @Override
    public @NotNull String getText() {
        return emptyBraceBlock
            ? "Remove empty '" + StvnVocabulary.KEYWORD_PACKAGE + "' enclosure"
            : "Remove '" + StvnVocabulary.KEYWORD_PACKAGE + "' enclosure";
    }

    @Override
    public @NotNull String getFamilyName() {
        return getText();
    }

    @Override
    public boolean isAvailable(
            @NotNull Project project,
            @NotNull PsiFile file,
            @NotNull PsiElement startElement,
            @NotNull PsiElement endElement
    ) {
        return startElement.isValid() && resolvePackageEnclosure(startElement) != null;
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
        PackageEnclosure previewPkg = resolvePackageEnclosure(previewElem);
        if (previewPkg == null) {
            return IntentionPreviewInfo.EMPTY;
        }
        applyRemoval(project, previewPkg, emptyBraceBlock);
        return IntentionPreviewInfo.DIFF;
    }

    @Override
    public @NotNull IntentionPreviewInfo generatePreview(
            @NotNull Project project,
            @NotNull ProblemDescriptor previewDescriptor
    ) {
        PackageEnclosure previewPkg = resolvePackageEnclosure(previewDescriptor.getPsiElement());
        if (previewPkg == null) {
            return IntentionPreviewInfo.EMPTY;
        }
        applyRemoval(project, previewPkg, emptyBraceBlock);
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
        PackageEnclosure pkg = resolvePackageEnclosure(startElement);
        if (pkg != null) {
            applyRemoval(project, pkg, emptyBraceBlock);
        }
    }

    private static @Nullable PackageEnclosure resolvePackageEnclosure(@Nullable PsiElement elem) {
        if (elem == null) {
            return null;
        }
        if (elem instanceof PackageEnclosure pkg) {
            return pkg;
        }
        return PsiTreeUtil.getParentOfType(elem, PackageEnclosure.class, false);
    }

    private static void applyRemoval(Project project, PackageEnclosure pkg, boolean preserveInteriorComments) {
        if (preserveInteriorComments) {
            List<String> commentTexts = extractInteriorCommentTexts(pkg);
            if (!commentTexts.isEmpty()) {
                replaceEnclosureWithInteriorComments(project, pkg, commentTexts);
                return;
            }
        }
        StvnFlatDocumentIncludeInspection.removeDirectiveFromDefs(project, pkg);
    }

    private static List<String> extractInteriorCommentTexts(PackageEnclosure pkg) {
        ASTNode lbrace = pkg.getNode().findChildByType(StvnTypes.LBRACE);
        ASTNode rbrace = pkg.getNode().findChildByType(StvnTypes.RBRACE);
        if (lbrace == null || rbrace == null) {
            return List.of();
        }
        int start = lbrace.getTextRange().getEndOffset();
        int end = rbrace.getStartOffset();
        List<String> comments = new ArrayList<>();
        for (PsiComment comment : PsiTreeUtil.findChildrenOfType(pkg, PsiComment.class)) {
            int cs = comment.getTextRange().getStartOffset();
            int ce = comment.getTextRange().getEndOffset();
            if (cs >= start && ce <= end) {
                comments.add(comment.getText().trim());
            }
        }
        return comments;
    }

    private static void replaceEnclosureWithInteriorComments(
            Project project,
            PackageEnclosure pkg,
            List<String> commentTexts
    ) {
        PsiFile file = pkg.getContainingFile();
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
        int pkgStart = pkg.getTextRange().getStartOffset();
        int pkgEnd = pkg.getTextRange().getEndOffset();
        int lineStart = pkgStart;
        while (lineStart > 0 && (chars.charAt(lineStart - 1) == ' ' || chars.charAt(lineStart - 1) == '\t')) {
            lineStart--;
        }
        boolean ownsPrefix = lineStart == 0 || chars.charAt(lineStart - 1) == '\n';
        String indent = ownsPrefix ? chars.subSequence(lineStart, pkgStart).toString() : "";

        int wsEnd = pkgEnd;
        while (wsEnd < chars.length() && (chars.charAt(wsEnd) == ' ' || chars.charAt(wsEnd) == '\t')) {
            wsEnd++;
        }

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

        int repStart = ownsPrefix ? lineStart : pkgStart;
        int repEnd = pkgEnd;
        if (wsEnd < chars.length() && (chars.charAt(wsEnd) == '\n' || chars.charAt(wsEnd) == '\r')) {
            repEnd = wsEnd;
        }
        doc.replaceString(repStart, repEnd, replacement.toString());
        docManager.commitDocument(doc);
    }
}
