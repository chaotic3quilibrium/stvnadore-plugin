package org.stvnadore.plugin.validation;

import com.intellij.lang.ASTNode;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.TokenType;
import com.intellij.psi.util.PsiTreeUtil;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.stvnadore.core.StvnVocabulary;
import org.stvnadore.plugin.ir.StvnCompiledDocumentCache;
import org.stvnadore.plugin.psi.StvnPsiUtils;
import org.stvnadore.plugin.reference.StvnPreludeBridge;
import org.stvnadore.plugin.reference.StvnTypeResolver;
import org.stvnadore.plugin.util.StvnMetaTemplateUtil;
import org.stvnadore.psi.AtomicType;
import org.stvnadore.psi.CollectionType;
import org.stvnadore.psi.ConstantDefinition;
import org.stvnadore.psi.DefsEntry;
import org.stvnadore.psi.EnumDef;
import org.stvnadore.psi.MetadataMap;
import org.stvnadore.psi.NestedPackageIllegal;
import org.stvnadore.psi.PackageEnclosure;
import org.stvnadore.psi.ProductType;
import org.stvnadore.psi.SchemaConstructor;
import org.stvnadore.psi.SchemaType;
import org.stvnadore.psi.StvnTypes;
import org.stvnadore.psi.SumType;

import java.util.Set;

/**
 * Pure-PSI authority for STVN 2.0 VOP Nominal {@code #CONST} Schema Discipline (Law 2).
 * <p>
 * Centralizes Law 2 schema validity checks and precedence guards ({@code E037} reserved namespace,
 * {@code E006} Zero-Shadowing duplicates, {@code E003} empty {@code {}} metadata blocks on permitted
 * bases, {@code E007} direct or facet-mediated {@code #CONST} cycles, and Pass 1 syntax recovery)
 * across {@link StvnDiagnosticAnnotatorMapping}, {@link StvnMetadataFacetInspection},
 * {@link StvnTypeResolver}, and sibling local inspections.
 *
 * @since 2.0.0
 */
@NullMarked
public final class StvnConstantSchemaDisciplineUtil {

    /**
     * Unmodifiable set of the 4 unadorned bootstrap scalar primitive types permitted directly on {@code #CONST}.
     */
    public static final Set<String> LAW2_BOOTSTRAP_PRIMITIVE_TYPES = Set.of(
        StvnVocabulary.TYPE_BOOLEAN,
        StvnVocabulary.TYPE_INT,
        StvnVocabulary.TYPE_FLOAT,
        StvnVocabulary.TYPE_STRING
    );

    private static final String RESERVED_STDLIB_ROOT = "org/stvnadore";

    private StvnConstantSchemaDisciplineUtil() {
    }

    /**
     * Checks whether {@code schemaType}'s underlying base (ignoring any attached {@link MetadataMap})
     * is permitted on a {@code #CONST} declaration under Law 2: either a well-formed nominal
     * {@code TypeKeyword} or one of the 4 bootstrap scalar primitives.
     *
     * @param schemaType schema type node to inspect
     * @return {@code true} if the base constructor or nominal reference is Law-2-permitted
     */
    public static boolean isLaw2PermittedBaseIgnoringMetadata(SchemaType schemaType) {
        if (schemaType.getTypeKeyword() != null) {
            String kw = schemaType.getTypeKeyword().getText().trim();
            return kw.length() > 1
                && kw.startsWith(StvnVocabulary.SIGIL_TYPIC)
                && !kw.endsWith("/");
        }
        SchemaConstructor ctor = schemaType.getSchemaConstructor();
        if (ctor == null) {
            return false;
        }
        AtomicType atomic = ctor.getAtomicType();
        if (atomic == null) {
            return false;
        }
        return LAW2_BOOTSTRAP_PRIMITIVE_TYPES.contains(atomic.getText().trim());
    }

    /**
     * Checks whether {@code schemaType} satisfies STVN 2.0 VOP Law 2 for a {@code #CONST} declaration:
     * zero {@link MetadataMap} block and either a nominal {@code :Type} reference or one of
     * {@code :Boolean}, {@code :Int}, {@code :Float}, or {@code :String}.
     *
     * @param schemaType schema type node to inspect, or {@code null}
     * @return {@code true} when {@code schemaType} is Law-2-compliant
     */
    public static boolean isLaw2PermittedConstantSchema(@Nullable SchemaType schemaType) {
        if (schemaType == null || schemaType.getMetadataMap() != null) {
            return false;
        }
        return isLaw2PermittedBaseIgnoringMetadata(schemaType);
    }

    /**
     * Checks whether {@code metaMap} is a syntactically balanced empty {@code {}} block containing
     * only whitespace or line comments.
     *
     * @param metaMap metadata map PSI node
     * @return {@code true} if {@code metaMap} is a clean balanced empty block
     */
    public static boolean isCleanBalancedEmptyMetadataMap(MetadataMap metaMap) {
        if (!metaMap.getMetadataEntryList().isEmpty() || PsiTreeUtil.hasErrorElements(metaMap)) {
            return false;
        }
        ASTNode lbrace = metaMap.getNode().findChildByType(StvnTypes.LBRACE);
        ASTNode rbrace = metaMap.getNode().findChildByType(StvnTypes.RBRACE);
        if (lbrace == null || rbrace == null) {
            return false;
        }
        for (ASTNode cur = lbrace.getTreeNext(); cur != null && cur != rbrace; cur = cur.getTreeNext()) {
            var tokenType = cur.getElementType();
            if (tokenType != TokenType.WHITE_SPACE && tokenType != StvnTypes.COMMENT) {
                return false;
            }
        }
        return true;
    }

    /**
     * Checks whether {@code schemaType} has complete delimiter structure and zero PSI syntax errors
     * so semantic Law 2 validation applies cleanly without colliding with Pass 1 syntax diagnostics.
     *
     * @param schemaType schema type node, or {@code null}
     * @return {@code true} when {@code schemaType} is syntactically complete
     */
    public static boolean isSyntacticallyCompleteSchemaType(@Nullable SchemaType schemaType) {
        if (schemaType == null || PsiTreeUtil.hasErrorElements(schemaType)) {
            return false;
        }
        MetadataMap mm = schemaType.getMetadataMap();
        if (mm != null) {
            if (mm.getNode().findChildByType(StvnTypes.LBRACE) == null
                    || mm.getNode().findChildByType(StvnTypes.RBRACE) == null) {
                return false;
            }
        }
        if (schemaType.getTypeKeyword() == null && schemaType.getSchemaConstructor() == null) {
            return false;
        }
        if (schemaType.getTypeKeyword() != null) {
            String kw = schemaType.getTypeKeyword().getText().trim();
            if (kw.length() <= 1 || kw.endsWith("/")) {
                return false;
            }
        }
        for (CollectionType ct : PsiTreeUtil.findChildrenOfType(schemaType, CollectionType.class)) {
            if (ct.getNode().findChildByType(StvnTypes.LPAREN) == null
                    || ct.getNode().findChildByType(StvnTypes.RPAREN) == null) {
                return false;
            }
        }
        for (ProductType pt : PsiTreeUtil.findChildrenOfType(schemaType, ProductType.class)) {
            if (pt.getNode().findChildByType(StvnTypes.LPAREN) == null
                    || pt.getNode().findChildByType(StvnTypes.RPAREN) == null) {
                return false;
            }
        }
        for (SumType st : PsiTreeUtil.findChildrenOfType(schemaType, SumType.class)) {
            EnumDef ed = st.getEnumDef();
            if (ed != null) {
                if (ed.getNode().findChildByType(StvnTypes.LBRACK) == null
                        || ed.getNode().findChildByType(StvnTypes.RBRACK) == null) {
                    return false;
                }
            } else if (st.getNode().findChildByType(StvnTypes.LPAREN) == null
                    || st.getNode().findChildByType(StvnTypes.RPAREN) == null) {
                return false;
            }
        }
        return true;
    }

    /**
     * Checks whether {@code offset} inside {@code file} points into the {@link SchemaType} of a
     * {@link ConstantDefinition} actively governed by {@link StvnMetadataFacetInspection} for
     * {@code E008-ERR_INLINE_CONST_SCHEMA_PROHIBITED}.
     *
     * @param file   PSI file under evaluation
     * @param offset document start offset of the diagnostic
     * @return {@code true} if {@link StvnMetadataFacetInspection} governs Law 2 at {@code offset}
     */
    public static boolean isGovernedLaw2ViolationOffset(PsiFile file, int offset) {
        if (offset < 0 || offset >= file.getTextLength()) {
            return false;
        }
        PsiElement leaf = file.findElementAt(offset);
        if (leaf == null) {
            return false;
        }
        ConstantDefinition constDef = PsiTreeUtil.getParentOfType(leaf, ConstantDefinition.class, false);
        return constDef != null && isGovernedLaw2Violation(constDef);
    }

    /**
     * Checks whether {@code constDef} is governed by {@link StvnMetadataFacetInspection} for
     * {@code E008-ERR_INLINE_CONST_SCHEMA_PROHIBITED}, honoring {@code E037}, {@code E006},
     * {@code E003}, {@code E007}, and Pass 1 syntax-error precedence.
     *
     * @param constDef constant definition PSI node
     * @return {@code true} when {@code constDef} must emit {@code E008-ERR_INLINE_CONST_SCHEMA_PROHIBITED}
     */
    public static boolean isGovernedLaw2Violation(ConstantDefinition constDef) {
        if (StvnMetaTemplateUtil.isInSecondaryRootSection(constDef)) {
            return false;
        }
        PsiFile file = constDef.getContainingFile();
        if (file == null
                || StvnPreludeBridge.isPreludeFile(file)
                || StvnCompiledDocumentCache.isSystemSubstrateFileName(file.getName())) {
            return false;
        }
        if (PsiTreeUtil.getParentOfType(constDef, NestedPackageIllegal.class) != null) {
            return false;
        }
        PackageEnclosure pkg = PsiTreeUtil.getParentOfType(constDef, PackageEnclosure.class);
        if (pkg != null && !isValidUserPackageEnclosure(pkg)) {
            return false;
        }
        var valKw = constDef.getValueKeyword();
        if (valKw == null) {
            return false;
        }
        String constName = valKw.getText().trim();
        if (pkg == null && isReservedConstantNamespace(constName)) {
            return false;
        }
        if (isDuplicateShadowedConstantDeclaration(constDef, pkg, constName)) {
            return false;
        }
        SchemaType schemaType = constDef.getSchemaType();
        if (schemaType == null || !isSyntacticallyCompleteSchemaType(schemaType)) {
            return false;
        }
        if (isLaw2PermittedConstantSchema(schemaType)) {
            return false;
        }
        MetadataMap mm = schemaType.getMetadataMap();
        if (mm != null && isCleanBalancedEmptyMetadataMap(mm) && isLaw2PermittedBaseIgnoringMetadata(schemaType)) {
            return false;
        }
        if (StvnTypeResolver.hasConstantReferenceCyclePsi(constDef)) {
            return false;
        }
        return true;
    }

    /**
     * Checks whether {@code element} resides inside a {@link ConstantDefinition} whose schema
     * violates Law 2 (excluding balanced empty {@code {}} blocks on Law-2-permitted bases, which
     * continue to emit {@code E003}).
     *
     * @param element PSI element under inspection
     * @return {@code true} when sibling local inspections must short-circuit to prevent highlight stacking
     */
    public static boolean isInsideLaw2ViolatingConstant(PsiElement element) {
        ConstantDefinition constDef = element instanceof ConstantDefinition cd
            ? cd
            : PsiTreeUtil.getParentOfType(element, ConstantDefinition.class, false);
        if (constDef == null) {
            return false;
        }
        SchemaType schemaType = constDef.getSchemaType();
        if (schemaType == null || isLaw2PermittedConstantSchema(schemaType)) {
            return false;
        }
        MetadataMap mm = schemaType.getMetadataMap();
        if (mm != null && isCleanBalancedEmptyMetadataMap(mm) && isLaw2PermittedBaseIgnoringMetadata(schemaType)) {
            return false;
        }
        return true;
    }

    private static boolean isValidUserPackageEnclosure(PackageEnclosure pkg) {
        if (StvnPsiUtils.hasIllegalTrailingSlash(pkg) || pkg.getPackagePath() == null) {
            return false;
        }
        String pkgPath = pkg.getPackagePath().getText().trim();
        String reservedPkg = StvnVocabulary.SIGIL_TYPIC + RESERVED_STDLIB_ROOT;
        return !pkgPath.equals(reservedPkg) && !pkgPath.startsWith(reservedPkg + "/");
    }

    private static boolean isReservedConstantNamespace(String constName) {
        String reservedConstPrefix = StvnVocabulary.SIGIL_VALUE + RESERVED_STDLIB_ROOT + "/";
        return constName.startsWith(reservedConstPrefix);
    }

    private static boolean isDuplicateShadowedConstantDeclaration(
            ConstantDefinition target,
            @Nullable PackageEnclosure targetPkg,
            String targetName
    ) {
        DefsEntry defsEntry = PsiTreeUtil.getParentOfType(target, DefsEntry.class);
        if (defsEntry == null) {
            return false;
        }
        String targetClaimKey = computeConstantClaimKey(targetPkg, targetName);
        if (targetClaimKey == null) {
            return false;
        }
        int targetStart = target.getTextRange().getStartOffset();
        for (ConstantDefinition candidate : PsiTreeUtil.findChildrenOfType(defsEntry, ConstantDefinition.class)) {
            if (candidate == target || candidate.getTextRange().getStartOffset() >= targetStart) {
                continue;
            }
            if (PsiTreeUtil.getParentOfType(candidate, NestedPackageIllegal.class) != null) {
                continue;
            }
            PackageEnclosure candPkg = PsiTreeUtil.getParentOfType(candidate, PackageEnclosure.class);
            if (candPkg != null && !isValidUserPackageEnclosure(candPkg)) {
                continue;
            }
            var candKw = candidate.getValueKeyword();
            if (candKw == null) {
                continue;
            }
            String candName = candKw.getText().trim();
            if (candPkg == null && isReservedConstantNamespace(candName)) {
                continue;
            }
            if (targetClaimKey.equals(computeConstantClaimKey(candPkg, candName))) {
                return true;
            }
        }
        return false;
    }

    private static @Nullable String computeConstantClaimKey(@Nullable PackageEnclosure pkg, String rawName) {
        if (!rawName.startsWith(StvnVocabulary.SIGIL_VALUE) || rawName.length() <= 1) {
            return null;
        }
        if (pkg == null) {
            return rawName.contains("/") ? "pkg:" + rawName : "root:" + rawName;
        }
        if (pkg.getPackagePath() == null) {
            return null;
        }
        String pkgPath = pkg.getPackagePath().getText().trim();
        if (!pkgPath.startsWith(StvnVocabulary.SIGIL_TYPIC) || pkgPath.length() <= 1) {
            return null;
        }
        String fqni = StvnVocabulary.SIGIL_VALUE + pkgPath.substring(1) + "/" + rawName.substring(1);
        return "pkg:" + fqni;
    }
}
