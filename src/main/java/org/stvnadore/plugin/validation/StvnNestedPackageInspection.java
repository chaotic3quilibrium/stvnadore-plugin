package org.stvnadore.plugin.validation;

import com.intellij.codeInsight.intention.PriorityAction;
import com.intellij.codeInspection.LocalInspectionTool;
import com.intellij.codeInspection.LocalQuickFix;
import com.intellij.codeInspection.ProblemHighlightType;
import com.intellij.codeInspection.ProblemsHolder;
import com.intellij.lang.ASTNode;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiElementVisitor;
import com.intellij.psi.PsiErrorElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.TokenType;
import com.intellij.psi.util.PsiTreeUtil;
import org.jetbrains.annotations.NotNull;
import org.jspecify.annotations.NullMarked;
import org.stvnadore.core.StvnVocabulary;
import org.stvnadore.plugin.psi.StvnNamespaceRules;
import org.stvnadore.plugin.psi.StvnPsiUtils;
import org.stvnadore.plugin.reference.StvnPreludeBridge;
import org.stvnadore.plugin.util.StvnMetaTemplateUtil;
import org.stvnadore.plugin.validation.quickfix.StvnRemoveEmptyPackageQuickFix;
import org.stvnadore.plugin.validation.quickfix.StvnUnwrapDeclarationFreePackageQuickFix;
import org.stvnadore.psi.NestedPackageIllegal;
import org.stvnadore.psi.PackageElement;
import org.stvnadore.psi.PackageEnclosure;
import org.stvnadore.psi.PackagePath;
import org.stvnadore.psi.StringLiteral;
import org.stvnadore.psi.StvnTypes;
import org.stvnadore.psi.TypeDefinition;
import org.stvnadore.psi.Visitor;

import java.util.List;

/**
 * Validates {@code :package} structural invariants under STVN 2.0.0 Specification § 3.9:
 * prohibits nested {@code :package} blocks ({@code ERR_NESTED_PACKAGE_PROHIBITED}), physically
 * empty or comment-only {@code :package :pkg {}} blocks ({@code ERR_EMPTY_PACKAGE_BLOCK} Case A),
 * and declaration-free {@code :use}-only {@code :package} enclosures ({@code ERR_EMPTY_PACKAGE_BLOCK} Case B).
 */
@NullMarked
public final class StvnNestedPackageInspection extends LocalInspectionTool {

    /**
     * Constructs a new {@code StvnNestedPackageInspection} instance.
     */
    public StvnNestedPackageInspection() {
    }

    @Override
    public @NotNull PsiElementVisitor buildVisitor(@NotNull ProblemsHolder holder, boolean isOnTheFly) {
        return new Visitor() {
            @Override
            public void visitNestedPackageIllegal(@NotNull NestedPackageIllegal element) {
                if (StvnMetaTemplateUtil.isInSecondaryRootSection(element)) {
                    return;
                }
                var pkgPath = element.getPackagePath() != null ? element.getPackagePath().getText().trim() : "";
                var rawMsg = pkgPath.isEmpty()
                    ? "Nested packages are prohibited"
                    : "Nested packages are prohibited: " + pkgPath;
                holder.registerProblem(
                    element,
                    StvnDiagnosticFormatter.formatPlugin(
                        rawMsg,
                        StvnDiagnosticCodes.ERR_NESTED_PACKAGE_PROHIBITED
                    ),
                    ProblemHighlightType.GENERIC_ERROR
                );
            }

            @Override
            public void visitTypeDefinition(@NotNull TypeDefinition def) {
                if (StvnMetaTemplateUtil.isInSecondaryRootSection(def)) {
                    return;
                }
                var target = def.getTypeDefTarget();
                if (target != null && StvnVocabulary.KEYWORD_PACKAGE.equals(target.getText().trim())
                        && PsiTreeUtil.getParentOfType(def, PackageEnclosure.class) != null) {
                    holder.registerProblem(
                        def,
                        StvnDiagnosticFormatter.formatPlugin(
                            "Nested packages are prohibited",
                            StvnDiagnosticCodes.ERR_NESTED_PACKAGE_PROHIBITED
                        ),
                        ProblemHighlightType.GENERIC_ERROR
                    );
                }
            }

            @Override
            public void visitPackageEnclosure(@NotNull PackageEnclosure pkg) {
                if (StvnMetaTemplateUtil.isInSecondaryRootSection(pkg)
                        || PsiTreeUtil.getParentOfType(pkg, NestedPackageIllegal.class) != null) {
                    return;
                }
                PsiFile file = pkg.getContainingFile();
                if (file == null || StvnPreludeBridge.isSystemReadOnlySchemaFile(file)) {
                    return;
                }
                ASTNode pkgNode = pkg.getNode();
                ASTNode lbrace = pkgNode.findChildByType(StvnTypes.LBRACE);
                ASTNode rbrace = pkgNode.findChildByType(StvnTypes.RBRACE);
                if (lbrace == null) {
                    return;
                }
                int braceStart = lbrace.getStartOffset();
                int braceEndExcl = rbrace != null
                    ? rbrace.getTextRange().getEndOffset()
                    : pkg.getTextRange().getEndOffset();
                if (rbrace == null || hasSyntaxErrorInBraceSpan(pkg, braceStart, braceEndExcl)) {
                    return;
                }

                List<PackageElement> elements = pkg.getPackageElementList();
                int pkgBase = pkg.getTextRange().getStartOffset();

                // Case A: Physically empty or '//'-comment-only ':package :pkg {}'
                if (elements.isEmpty()) {
                    String emptyBraces = StvnVocabulary.DELIM_OPEN_BRACE + StvnVocabulary.DELIM_CLOSE_BRACE;
                    String caseAMsg = StvnDiagnosticFormatter.formatCore(
                        "Empty '" + StvnVocabulary.KEYWORD_PACKAGE + "' block '" + emptyBraces
                            + "' is prohibited; declare at least one '" + StvnVocabulary.SIGIL_TYPIC
                            + "Type' or '" + StvnVocabulary.SIGIL_VALUE + "CONST' definition or remove the '"
                            + StvnVocabulary.KEYWORD_PACKAGE + "' enclosure",
                        "E002",
                        StvnVocabulary.ERR_EMPTY_PACKAGE_BLOCK
                    );
                    LocalQuickFix removeEmptyFix = StvnRemoveEmptyPackageQuickFix.forEmptyBlock(pkg);
                    holder.registerProblem(
                        pkg,
                        caseAMsg,
                        ProblemHighlightType.GENERIC_ERROR,
                        new TextRange(braceStart - pkgBase, braceEndExcl - pkgBase),
                        removeEmptyFix
                    );
                    ASTNode kwPkg = pkgNode.findChildByType(StvnTypes.KW_PACKAGE);
                    PackagePath pkgPath = pkg.getPackagePath();
                    if (isOnTheFly && kwPkg != null && pkgPath != null) {
                        int hdrStart = kwPkg.getStartOffset();
                        int hdrEnd = Math.min(pkgPath.getTextRange().getEndOffset(), braceStart - 1);
                        if (hdrEnd > hdrStart) {
                            holder.registerProblem(holder.getManager().createProblemDescriptor(
                                pkg,
                                new TextRange(hdrStart - pkgBase, hdrEnd - pkgBase),
                                "",
                                ProblemHighlightType.INFORMATION,
                                true,
                                removeEmptyFix
                            ));
                        }
                    }
                    return;
                }

                // Case B: Declaration-free ':use'-only ':package :pkg { :use [...] }'
                if (StvnPsiUtils.hasDirectSymbolDeclarations(pkg)
                        || PsiTreeUtil.findChildOfType(pkg, NestedPackageIllegal.class) != null) {
                    return;
                }
                PackagePath pkgPath = pkg.getPackagePath();
                ASTNode kwPkg = pkgNode.findChildByType(StvnTypes.KW_PACKAGE);
                if (kwPkg == null || pkgPath == null || StvnTrailingSlashInspection.hasTrailingSlash(pkgPath)) {
                    return;
                }
                String cleanPath = StvnTrailingSlashInspection.extractNonCommentText(pkgPath).trim();
                if (cleanPath.isEmpty()
                        || StvnVocabulary.SIGIL_TYPIC.equals(cleanPath)
                        || (!isSystemSubstrateFile(file) && StvnNamespaceRules.isReservedPackage(cleanPath))) {
                    return;
                }
                String caseBMsg = StvnDiagnosticFormatter.formatCore(
                    "Package enclosure '" + cleanPath + "' declares zero '"
                        + StvnVocabulary.SIGIL_TYPIC + "Type' or '"
                        + StvnVocabulary.SIGIL_VALUE + "CONST' definitions; declare at least one symbol or move '"
                        + StvnVocabulary.KEYWORD_USE + "' to '"
                        + StvnVocabulary.KEYWORD_DEFS + "'",
                    "E002",
                    StvnVocabulary.ERR_EMPTY_PACKAGE_BLOCK
                );
                LocalQuickFix[] caseBFixes = createDeclarationFreePackageQuickFixes(pkg);
                holder.registerProblem(
                    pkg,
                    caseBMsg,
                    ProblemHighlightType.GENERIC_ERROR,
                    new TextRange(kwPkg.getStartOffset() - pkgBase, pkgPath.getTextRange().getEndOffset() - pkgBase),
                    caseBFixes
                );
            }
        };
    }

    /**
     * Builds the ordered quick-fix array for a declaration-free {@code :use}-only {@link PackageEnclosure}
     * (Case B): offers {@link StvnUnwrapDeclarationFreePackageQuickFix} at {@link PriorityAction.Priority#TOP}
     * alongside {@link StvnRemoveEmptyPackageQuickFix} at {@link PriorityAction.Priority#NORMAL} when
     * unwrapping into enclosing {@code :defs} is conflict-free, or promotes
     * {@link StvnRemoveEmptyPackageQuickFix} to {@link PriorityAction.Priority#TOP} otherwise.
     *
     * @param pkg offending declaration-free {@link PackageEnclosure}
     * @return ordered array of applicable {@link LocalQuickFix} actions
     */
    public static LocalQuickFix[] createDeclarationFreePackageQuickFixes(PackageEnclosure pkg) {
        if (StvnUnwrapDeclarationFreePackageQuickFix.canUnwrapToEnclosingDefs(pkg)) {
            return new LocalQuickFix[]{
                new StvnUnwrapDeclarationFreePackageQuickFix(pkg),
                StvnRemoveEmptyPackageQuickFix.forDeclarationFreeEnclosure(pkg, PriorityAction.Priority.NORMAL)
            };
        }
        return new LocalQuickFix[]{
            StvnRemoveEmptyPackageQuickFix.forDeclarationFreeEnclosure(pkg, PriorityAction.Priority.TOP)
        };
    }

    private static boolean hasSyntaxErrorInBraceSpan(PackageEnclosure pkg, int braceStart, int braceEndExcl) {
        for (PsiErrorElement err : PsiTreeUtil.findChildrenOfType(pkg, PsiErrorElement.class)) {
            int es = err.getTextRange().getStartOffset();
            int ee = err.getTextRange().getEndOffset();
            if (es < braceEndExcl && ee >= braceStart) {
                return true;
            }
        }
        for (StringLiteral strLit : PsiTreeUtil.findChildrenOfType(pkg, StringLiteral.class)) {
            int ss = strLit.getTextRange().getStartOffset();
            if (ss >= braceStart && ss < braceEndExcl) {
                if (strLit.getNode().findChildByType(StvnTypes.MALFORMED_FENCE) != null) {
                    return true;
                }
                String txt = strLit.getText();
                if (txt.startsWith("\"") && !txt.startsWith("\"\"\"") && (txt.length() < 2 || !txt.endsWith("\""))) {
                    return true;
                }
            }
        }
        PsiElement leaf = pkg.getContainingFile().findElementAt(braceStart);
        while (leaf != null && leaf.getTextRange().getStartOffset() < braceEndExcl) {
            if (leaf.getNode() != null && leaf.getNode().getElementType() == TokenType.BAD_CHARACTER) {
                return true;
            }
            leaf = PsiTreeUtil.nextLeaf(leaf);
        }
        return false;
    }

    private static boolean isSystemSubstrateFile(PsiFile file) {
        String name = file.getName();
        return StvnPreludeBridge.isPreludeFile(file)
            || StvnPreludeBridge.isReadOnlySyntheticSystemFile(file)
            || name.contains(".stvn_core.")
            || name.contains(".stvn_ir.")
            || name.contains(".stvn_cas.");
    }
}
