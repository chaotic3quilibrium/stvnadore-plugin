package org.stvnadore.plugin.validation.quickfix;

import com.intellij.codeInsight.intention.PriorityAction;
import com.intellij.codeInsight.intention.preview.IntentionPreviewInfo;
import com.intellij.codeInspection.LocalQuickFixAndIntentionActionOnPsiElement;
import com.intellij.codeInspection.ProblemDescriptor;
import com.intellij.lang.ASTNode;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiErrorElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.TokenType;
import com.intellij.psi.util.PsiTreeUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jspecify.annotations.NullMarked;
import org.stvnadore.core.StvnVocabulary;
import org.stvnadore.plugin.reference.StvnTypeReference;
import org.stvnadore.plugin.validation.StvnTrailingSlashInspection;
import org.stvnadore.psi.DefsElement;
import org.stvnadore.psi.DefsEntry;
import org.stvnadore.psi.NestedPackageIllegal;
import org.stvnadore.psi.PackageElement;
import org.stvnadore.psi.PackageEnclosure;
import org.stvnadore.psi.StvnTypes;
import org.stvnadore.psi.UseElement;
import org.stvnadore.psi.UseStmt;
import org.stvnadore.psi.UseTarget;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Top-priority quick-fix ({@link Priority#TOP}) that unwraps inner {@code :use} directives from
 * a declaration-free {@code :package} enclosure directly into the enclosing {@code :defs} section
 * at canonical indentation when root {@code :defs} declares zero conflicting same-target {@code :use}
 * entries.
 *
 * @since 2.0.0
 */
@NullMarked
public final class StvnUnwrapDeclarationFreePackageQuickFix
        extends LocalQuickFixAndIntentionActionOnPsiElement implements PriorityAction {

    /**
     * Canonical STE quick-fix label.
     */
    public static final String QUICK_FIX_NAME =
        "Move '" + StvnVocabulary.KEYWORD_USE + "' directives to '"
            + StvnVocabulary.KEYWORD_DEFS + "' and remove '"
            + StvnVocabulary.KEYWORD_PACKAGE + "' enclosure";

    /**
     * Constructs a new {@code StvnUnwrapDeclarationFreePackageQuickFix} anchored to {@code pkg}.
     *
     * @param pkg offending declaration-free {@link PackageEnclosure}
     */
    public StvnUnwrapDeclarationFreePackageQuickFix(PackageEnclosure pkg) {
        super(pkg);
    }

    /**
     * Determines whether {@code pkg} contains only clean, non-empty, non-duplicate {@code :use}
     * statements whose target package paths do not conflict with existing root-level {@code :use}
     * targets in the enclosing {@link DefsEntry}.
     *
     * @param pkg candidate declaration-free {@link PackageEnclosure}
     * @return {@code true} when inner {@code :use} directives can be safely unwrapped into {@code :defs}
     */
    public static boolean canUnwrapToEnclosingDefs(PackageEnclosure pkg) {
        DefsEntry defsEntry = PsiTreeUtil.getParentOfType(pkg, DefsEntry.class);
        if (defsEntry == null) {
            return false;
        }
        ASTNode lbrace = pkg.getNode().findChildByType(StvnTypes.LBRACE);
        ASTNode rbrace = pkg.getNode().findChildByType(StvnTypes.RBRACE);
        if (lbrace == null || rbrace == null) {
            return false;
        }
        if (hasSyntaxErrorBetweenBraces(pkg, lbrace.getStartOffset(), rbrace.getTextRange().getEndOffset())) {
            return false;
        }
        if (PsiTreeUtil.findChildOfType(pkg, NestedPackageIllegal.class) != null) {
            return false;
        }

        Set<String> innerTargets = new HashSet<>();
        int useStmtCount = 0;
        for (PackageElement pe : pkg.getPackageElementList()) {
            if (pe.getTypeDefinition() != null || pe.getConstantDefinition() != null) {
                return false;
            }
            UseStmt useStmt = pe.getUseStmt();
            if (useStmt == null) {
                continue;
            }
            useStmtCount++;
            if (useStmt.getUseElementList().isEmpty()) {
                return false;
            }
            for (UseElement ue : useStmt.getUseElementList()) {
                UseTarget target = ue.getUseTarget();
                if (target == null
                        || target.getUseTargetIllegal() != null
                        || StvnTrailingSlashInspection.hasTrailingSlash(target)
                        || !StvnTypeReference.isStructurallyValidUseElementForDedup(ue)) {
                    return false;
                }
                String pkgPath = StvnTrailingSlashInspection.extractNonCommentText(target).trim();
                if (pkgPath.isEmpty()
                        || StvnVocabulary.SIGIL_TYPIC.equals(pkgPath)
                        || !innerTargets.add(pkgPath)) {
                    return false;
                }
            }
        }
        if (useStmtCount == 0 || innerTargets.isEmpty()) {
            return false;
        }

        Set<String> rootTargets = new HashSet<>();
        for (DefsElement de : defsEntry.getDefsElementList()) {
            UseStmt rootUse = de.getUseStmt();
            if (rootUse == null) {
                continue;
            }
            for (UseElement ue : rootUse.getUseElementList()) {
                UseTarget target = ue.getUseTarget();
                if (target == null) {
                    continue;
                }
                String rootPkg = StvnTrailingSlashInspection.extractNonCommentText(target).trim();
                if (!rootPkg.isEmpty()) {
                    rootTargets.add(rootPkg);
                }
            }
        }
        for (String innerTarget : innerTargets) {
            if (rootTargets.contains(innerTarget)) {
                return false;
            }
        }
        return true;
    }

    @Override
    public @NotNull Priority getPriority() {
        return Priority.TOP;
    }

    @Override
    public @NotNull String getText() {
        return QUICK_FIX_NAME;
    }

    @Override
    public @NotNull String getFamilyName() {
        return QUICK_FIX_NAME;
    }

    @Override
    public boolean isAvailable(
            @NotNull Project project,
            @NotNull PsiFile file,
            @NotNull PsiElement startElement,
            @NotNull PsiElement endElement
    ) {
        PackageEnclosure pkg = resolvePackageEnclosure(startElement);
        return pkg != null && pkg.isValid() && canUnwrapToEnclosingDefs(pkg);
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
        unwrapPackageDirectives(project, previewPkg);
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
        unwrapPackageDirectives(project, previewPkg);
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
            unwrapPackageDirectives(project, pkg);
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

    private static boolean hasSyntaxErrorBetweenBraces(PackageEnclosure pkg, int start, int endExcl) {
        for (PsiErrorElement err : PsiTreeUtil.findChildrenOfType(pkg, PsiErrorElement.class)) {
            int es = err.getTextRange().getStartOffset();
            int ee = err.getTextRange().getEndOffset();
            if (es < endExcl && ee >= start) {
                return true;
            }
        }
        ASTNode cur = pkg.getNode().findLeafElementAt(Math.max(0, start - pkg.getTextRange().getStartOffset()));
        while (cur != null && cur.getStartOffset() < endExcl) {
            if (cur.getElementType() == TokenType.BAD_CHARACTER
                    || cur.getElementType() == StvnTypes.MALFORMED_FENCE) {
                return true;
            }
            cur = PsiTreeUtil.nextLeaf(cur.getPsi()) != null ? PsiTreeUtil.nextLeaf(cur.getPsi()).getNode() : null;
        }
        return false;
    }

    private static void unwrapPackageDirectives(Project project, PackageEnclosure pkg) {
        PsiFile file = pkg.getContainingFile();
        if (file == null) {
            return;
        }
        ASTNode lbrace = pkg.getNode().findChildByType(StvnTypes.LBRACE);
        ASTNode rbrace = pkg.getNode().findChildByType(StvnTypes.RBRACE);
        if (lbrace == null || rbrace == null) {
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
        String pkgIndent = ownsPrefix ? chars.subSequence(lineStart, pkgStart).toString() : "";

        String interior = chars.subSequence(lbrace.getTextRange().getEndOffset(), rbrace.getStartOffset()).toString();
        if (interior.indexOf('\n') < 0) {
            doc.replaceString(pkgStart, pkgEnd, interior.trim());
            docManager.commitDocument(doc);
            return;
        }

        String normalized = interior.replace("\r\n", "\n").replace('\r', '\n');
        String[] rawLines = normalized.split("\n", -1);
        List<String> outLines = new ArrayList<>();

        // Preserve any trailing '//' comment on the opening '{' line
        String firstLineTrimmed = rawLines.length > 0 ? rawLines[0].trim() : "";
        if (!firstLineTrimmed.isEmpty()) {
            outLines.add((ownsPrefix ? pkgIndent : "") + firstLineTrimmed);
        }

        int lastIdx = rawLines.length - 1;
        for (int i = 1; i <= lastIdx; i++) {
            String line = rawLines[i];
            if (i == lastIdx && line.trim().isEmpty()) {
                continue;
            }
            if (line.trim().isEmpty()) {
                outLines.add("");
                continue;
            }
            String dedented = dedentOneLevel(line, pkgIndent);
            outLines.add((outLines.isEmpty() && !ownsPrefix) ? dedented.stripLeading() : dedented);
        }

        int repStart = ownsPrefix ? lineStart : pkgStart;
        doc.replaceString(repStart, pkgEnd, String.join("\n", outLines));
        docManager.commitDocument(doc);
    }

    private static String dedentOneLevel(String line, String targetBaseIndent) {
        String expectedInnerIndent = targetBaseIndent + "  ";
        if (line.startsWith(expectedInnerIndent)) {
            return targetBaseIndent + line.substring(expectedInnerIndent.length());
        }
        if (line.startsWith("  ")) {
            return line.substring(2);
        }
        return targetBaseIndent + line.stripLeading();
    }
}
