package org.stvnadore.plugin.validation.quickfix;

import com.intellij.codeInsight.intention.PriorityAction.Priority;
import com.intellij.codeInspection.LocalQuickFix;
import com.intellij.codeInspection.LocalQuickFixAndIntentionActionOnPsiElement;
import com.intellij.psi.PsiElement;
import com.intellij.psi.util.PsiTreeUtil;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.stvnadore.core.StvnCompiler;
import org.stvnadore.core.StvnVocabulary;
import org.stvnadore.core.ir.StvnSchema;
import org.stvnadore.plugin.psi.StvnSchemaFormatter;
import org.stvnadore.plugin.reference.StvnTypeReference;
import org.stvnadore.plugin.reference.StvnTypeResolver;
import org.stvnadore.plugin.validation.StvnConstantSchemaDisciplineUtil;
import org.stvnadore.plugin.validation.StvnMetadataOrderInspection;
import org.stvnadore.psi.ConstantDefinition;
import org.stvnadore.psi.DefsElement;
import org.stvnadore.psi.DefsEntry;
import org.stvnadore.psi.MetadataEntry;
import org.stvnadore.psi.MetadataMap;
import org.stvnadore.psi.PackageElement;
import org.stvnadore.psi.PackageEnclosure;
import org.stvnadore.psi.SchemaConstructor;
import org.stvnadore.psi.SchemaType;
import org.stvnadore.psi.StringLiteral;
import org.stvnadore.psi.StvnTypes;
import org.stvnadore.psi.TypeDefinition;
import org.stvnadore.psi.UseMapAlias;
import org.stvnadore.psi.Value;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Shared factory and schema-synthesis authority for VOP Nominal {@code #CONST} Law 2 quick-fixes
 * across {@code Pass A} ({@code StvnExternalAnnotator}) and {@code Pass B} ({@code StvnMetadataFacetInspection}).
 *
 * @since 2.0.0
 */
@NullMarked
public final class StvnConstantLaw2QuickFixSupport {

    private static final LocalQuickFixAndIntentionActionOnPsiElement[] EMPTY_QUICK_FIXES =
        new LocalQuickFixAndIntentionActionOnPsiElement[0];

    private static final Set<String> GUARDED_LOWERCASE_EXACT_NAMES = Set.of(
        "value", "any", "record", "product", "mapentry", "optional", "variant", "tagged",
        "datetimeoffset", "datetimezoned", "datetimeaudited",
        "epochseconds", "epochmillis", "epochmicros", "epochnanos",
        "int8", "int16", "int32", "int64", "int128",
        "float32", "float64", "floatexact",
        "string64", "string4096", "string8192", "string16777216"
    );

    private static final List<String> GUARDED_LOWERCASE_PREFIXES = List.of(
        "timeepoch", "uint", "stringfixed", "stringnonempty", "seqnonempty", "setnonempty", "mapnonempty", "mapinv"
    );

    private StvnConstantLaw2QuickFixSupport() {
    }

    /**
     * Builds the ordered Law 2 remediation quick-fixes for {@code constDef} when its {@link SchemaType}
     * is syntactically complete:
     * <ol>
     *   <li>{@link StvnUseExistingNominalTypeForConstantQuickFix} ({@link Priority#TOP}) when an
     *       already-declared clean {@link TypeDefinition} in the same lexical scope has an identical
     *       canonical schema; and</li>
     *   <li>{@link StvnExtractNominalTypeForConstantQuickFix} ({@link Priority#HIGH} when Fix A is
     *       present, {@link Priority#TOP} when sole Law 2 quick-fix).</li>
     * </ol>
     *
     * @param constDef offending constant definition
     * @return ordered array of preview-safe quick-fix actions (empty if syntax-corrupted)
     */
    public static LocalQuickFixAndIntentionActionOnPsiElement[] createLaw2IntentionFixes(
            ConstantDefinition constDef
    ) {
        SchemaType schemaType = constDef.getSchemaType();
        if (schemaType == null || !StvnConstantSchemaDisciplineUtil.isSyntacticallyCompleteSchemaType(schemaType)) {
            return EMPTY_QUICK_FIXES;
        }

        List<LocalQuickFixAndIntentionActionOnPsiElement> fixes = new ArrayList<>(2);
        String existingType = findMatchingExistingNominalType(constDef, schemaType);
        if (existingType != null) {
            fixes.add(new StvnUseExistingNominalTypeForConstantQuickFix(schemaType, existingType));
        }

        String extractedSchema = buildExtractedNominalSchemaText(schemaType, constDef.getValue());
        if (!extractedSchema.isEmpty()) {
            String extractedName = deriveCollisionFreeNominalTypeName(constDef);
            Priority extractPriority = existingType != null ? Priority.HIGH : Priority.TOP;
            fixes.add(new StvnExtractNominalTypeForConstantQuickFix(
                schemaType,
                extractedName,
                extractedSchema,
                extractPriority
            ));
        }
        return fixes.toArray(EMPTY_QUICK_FIXES);
    }

    /**
     * Convenience bridge returning {@link #createLaw2IntentionFixes(ConstantDefinition)} typed as
     * {@link LocalQuickFix}{@code []} for {@code ProblemsHolder.registerProblem}.
     *
     * @param constDef offending constant definition
     * @return ordered array of {@link LocalQuickFix} actions
     */
    public static LocalQuickFix[] createLaw2QuickFixes(ConstantDefinition constDef) {
        LocalQuickFixAndIntentionActionOnPsiElement[] actions = createLaw2IntentionFixes(constDef);
        if (actions.length == 0) {
            return LocalQuickFix.EMPTY_ARRAY;
        }
        LocalQuickFix[] result = new LocalQuickFix[actions.length];
        System.arraycopy(actions, 0, result, 0, actions.length);
        return result;
    }

    /**
     * Searches the enclosing {@link PackageEnclosure} or root {@link DefsEntry} for a clean,
     * non-degraded {@link TypeDefinition} whose normalized compact canonical schema matches
     * {@code constSchema}.
     *
     * @param constDef    constant definition under remediation
     * @param constSchema constant's inline schema type
     * @return matching nominal type token (for example, {@code ":CoilKa"}), or {@code null}
     */
    public static @Nullable String findMatchingExistingNominalType(
            ConstantDefinition constDef,
            SchemaType constSchema
    ) {
        String targetCanonical = normalizeCanonicalSchemaForMatch(constSchema);
        if (targetCanonical.isEmpty()) {
            return null;
        }

        List<TypeDefinition> scopeTypes = collectSameScopeTypeDefinitions(constDef);
        PsiElement resolutionContext = constSchema;
        for (TypeDefinition td : scopeTypes) {
            if (PsiTreeUtil.hasErrorElements(td) || td.getSchemaType() == null) {
                continue;
            }
            var target = td.getTypeDefTarget();
            if (target == null || target.getTypeKeyword() == null) {
                continue;
            }
            String tdName = target.getTypeKeyword().getText().trim();
            if (tdName.length() <= 1
                    || !tdName.startsWith(StvnVocabulary.SIGIL_TYPIC)
                    || StvnTypeResolver.isReservedFundamentalType(tdName)) {
                continue;
            }
            if (StvnTypeResolver.isDegradedNominalAlias(target.getTypeKeyword(), tdName)) {
                continue;
            }
            TypeDefinition resolvedAtConst = StvnTypeReference.resolveTypeDefinitionAtContext(resolutionContext, tdName);
            if (resolvedAtConst != td) {
                continue;
            }
            String candidateCanonical = normalizeCanonicalSchemaForMatch(td.getSchemaType());
            if (targetCanonical.equals(candidateCanonical) || isRedundantFacetDuplicateOfNominalType(constSchema, td)) {
                return tdName;
            }
        }
        return null;
    }

    private static boolean isRedundantFacetDuplicateOfNominalType(SchemaType constSchema, TypeDefinition td) {
        if (constSchema.getTypeKeyword() == null || constSchema.getMetadataMap() == null || td.getSchemaType() == null) {
            return false;
        }
        TypeDefinition resolvedBase = StvnTypeReference.resolveTypeDefinitionAtContext(
            constSchema.getTypeKeyword(),
            constSchema.getTypeKeyword().getText().trim()
        );
        if (resolvedBase != td || td.getSchemaType().getMetadataMap() == null) {
            return false;
        }
        String constMeta = normalizeShortBooleanFacetValues(
            StvnSchemaFormatter.formatCompactCanonicalPsiSchema(constSchema.getMetadataMap())
        );
        String tdMeta = normalizeShortBooleanFacetValues(
            StvnSchemaFormatter.formatCompactCanonicalPsiSchema(td.getSchemaType().getMetadataMap())
        );
        return !constMeta.isEmpty() && constMeta.equals(tdMeta);
    }

    /**
     * Derives a collision-free PascalCase {@code :Type} identifier from {@code constDef}'s
     * {@code #CONST_NAME} identifier within its enclosing {@code :package} or {@code :defs} scope.
     *
     * @param constDef constant definition under remediation
     * @return collision-free nominal type identifier (for example, {@code ":BaseCoilKa"})
     */
    public static String deriveCollisionFreeNominalTypeName(ConstantDefinition constDef) {
        var valKw = constDef.getValueKeyword();
        String rawConst = valKw != null ? valKw.getText().trim() : "";
        String withoutSigil = rawConst.startsWith(StvnVocabulary.SIGIL_VALUE)
            ? rawConst.substring(1)
            : rawConst;

        String pkgQualifierPrefix = "";
        String simpleConst = withoutSigil;
        int lastSlash = withoutSigil.lastIndexOf('/');
        if (lastSlash >= 0) {
            pkgQualifierPrefix = withoutSigil.substring(0, lastSlash + 1);
            simpleConst = withoutSigil.substring(lastSlash + 1);
        }

        String baseSimple = toPascalCaseIdentifier(simpleConst);
        if (isReservedOrHygieneGuardedTypeIdentifier(baseSimple)) {
            baseSimple = "Nominal" + baseSimple;
        }

        Set<String> claimedNames = collectClaimedLocalTypeNames(constDef);
        String candidate = StvnVocabulary.SIGIL_TYPIC + pkgQualifierPrefix + baseSimple;
        int suffix = 1;
        while (claimedNames.contains(candidate)
                || StvnTypeReference.resolveTypeDefinitionAtContext(constDef, candidate) != null) {
            suffix++;
            candidate = StvnVocabulary.SIGIL_TYPIC + pkgQualifierPrefix + baseSimple + suffix;
        }
        return candidate;
    }

    /**
     * Formats {@code schemaType} into canonical single-line STVN 2.0 schema notation suitable for a
     * newly extracted {@link TypeDefinition}, stripping balanced empty {@code {}} blocks and
     * synthesizing mandatory temporal scale/mode facets on bare {@code :TimeEpoch} and {@code :DateTime}.
     *
     * @param schemaType inline constant schema type
     * @param rhsValue   constant RHS value (used to infer {@code #offset}/{@code #zoned}/{@code #audited}), or {@code null}
     * @return canonical STVN 2.0 schema string
     */
    public static String buildExtractedNominalSchemaText(SchemaType schemaType, @Nullable Value rhsValue) {
        return formatSchemaTypeForExtraction(schemaType, rhsValue);
    }

    private static String formatSchemaTypeForExtraction(SchemaType schemaType, @Nullable Value rhsValue) {
        MetadataMap metaMap = schemaType.getMetadataMap();
        List<FacetTokenPair> facets = new ArrayList<>();
        if (metaMap != null && !metaMap.getMetadataEntryList().isEmpty()) {
            for (MetadataEntry entry : metaMap.getMetadataEntryList()) {
                String kw = StvnMetadataOrderInspection.extractFacetKeyword(entry);
                String formatted = StvnSchemaFormatter.formatSanitizedMetadataEntry(entry, true);
                if (!formatted.isEmpty()) {
                    facets.add(new FacetTokenPair(StvnMetadataOrderInspection.getFacetRank(kw), kw, formatted));
                }
            }
        }

        String bodyText;
        if (schemaType.getTypeKeyword() != null) {
            bodyText = schemaType.getTypeKeyword().getText().trim();
        } else if (schemaType.getSchemaConstructor() != null) {
            SchemaConstructor ctor = schemaType.getSchemaConstructor();
            if (ctor.getAtomicType() != null) {
                String atomicText = ctor.getAtomicType().getText().trim();
                bodyText = atomicText;
                if (StvnVocabulary.TYPE_TIME_EPOCH.equals(atomicText) && !hasAnyTemporalScaleFacet(facets)) {
                    String scaleKw = StvnVocabulary.FACET_KW_SCALE_MS;
                    facets.add(new FacetTokenPair(
                        StvnMetadataOrderInspection.getFacetRank(scaleKw),
                        scaleKw,
                        scaleKw
                    ));
                } else if (StvnVocabulary.TYPE_DATE_TIME.equals(atomicText) && !hasAnyDateTimeModeFacet(facets)) {
                    String modeKw = inferDateTimeModeFacetKeyword(rhsValue);
                    facets.add(new FacetTokenPair(
                        StvnMetadataOrderInspection.getFacetRank(modeKw),
                        modeKw,
                        modeKw
                    ));
                }
            } else {
                bodyText = formatConstructorForExtraction(ctor);
            }
        } else {
            bodyText = StvnSchemaFormatter.formatCompactCanonicalPsiSchema(schemaType);
        }

        if (facets.isEmpty()) {
            return bodyText;
        }
        facets.sort(Comparator.comparingInt(FacetTokenPair::rank));
        List<String> orderedTexts = new ArrayList<>(facets.size());
        for (FacetTokenPair pair : facets) {
            orderedTexts.add(pair.formattedText());
        }
        String metaPrefix = StvnVocabulary.DELIM_OPEN_BRACE + " "
            + String.join(" ", orderedTexts)
            + " " + StvnVocabulary.DELIM_CLOSE_BRACE;
        return (metaPrefix + " " + bodyText).trim();
    }

    private static String formatConstructorForExtraction(SchemaConstructor ctor) {
        var sum = ctor.getSumType();
        if (sum != null) {
            if (sum.getNode().findChildByType(StvnTypes.KW_OPTION) != null) {
                return formatExtractedParenthesizedCtor(
                    StvnVocabulary.TYPE_OPTION,
                    PsiTreeUtil.getChildrenOfTypeAsList(sum, SchemaType.class)
                );
            }
            if (sum.getNode().findChildByType(StvnTypes.KW_EITHER) != null) {
                return formatExtractedParenthesizedCtor(
                    StvnVocabulary.TYPE_EITHER,
                    PsiTreeUtil.getChildrenOfTypeAsList(sum, SchemaType.class)
                );
            }
            if (sum.getNode().findChildByType(StvnTypes.KW_UNION) != null) {
                return formatExtractedParenthesizedCtor(
                    StvnVocabulary.TYPE_UNION,
                    PsiTreeUtil.getChildrenOfTypeAsList(sum, SchemaType.class)
                );
            }
            if (sum.getNode().findChildByType(StvnTypes.KW_ENUM) != null) {
                return StvnSchemaFormatter.formatCompactCanonicalPsiSchema(ctor);
            }
        }
        var prod = ctor.getProductType();
        if (prod != null) {
            return formatExtractedParenthesizedCtor(StvnVocabulary.TYPE_TUPLE, prod.getSchemaTypeList());
        }
        var coll = ctor.getCollectionType();
        if (coll != null) {
            var first = coll.getFirstChild();
            String collName = first != null ? first.getText().trim() : StvnVocabulary.TYPE_SEQ;
            return formatExtractedParenthesizedCtor(collName, coll.getSchemaTypeList());
        }
        return StvnSchemaFormatter.formatCompactCanonicalPsiSchema(ctor);
    }

    private static String formatExtractedParenthesizedCtor(String ctorName, List<SchemaType> children) {
        if (children.isEmpty()) {
            return ctorName + StvnVocabulary.DELIM_OPEN_PAREN + StvnVocabulary.DELIM_CLOSE_PAREN;
        }
        List<String> formatted = new ArrayList<>(children.size());
        for (SchemaType child : children) {
            formatted.add(formatSchemaTypeForExtraction(child, null));
        }
        return ctorName
            + StvnVocabulary.DELIM_OPEN_PAREN
            + String.join(" ", formatted)
            + StvnVocabulary.DELIM_CLOSE_PAREN;
    }

    private static boolean hasAnyTemporalScaleFacet(List<FacetTokenPair> facets) {
        for (FacetTokenPair f : facets) {
            String kw = f.keyword();
            if (StvnVocabulary.FACET_KW_SCALE_S.equals(kw)
                    || StvnVocabulary.FACET_KW_SCALE_MS.equals(kw)
                    || StvnVocabulary.FACET_KW_SCALE_US.equals(kw)
                    || StvnVocabulary.FACET_KW_SCALE_NS.equals(kw)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasAnyDateTimeModeFacet(List<FacetTokenPair> facets) {
        for (FacetTokenPair f : facets) {
            String kw = f.keyword();
            if (StvnVocabulary.FACET_KW_OFFSET.equals(kw)
                    || StvnVocabulary.FACET_KW_ZONED.equals(kw)
                    || StvnVocabulary.FACET_KW_AUDITED.equals(kw)) {
                return true;
            }
        }
        return false;
    }

    private static String inferDateTimeModeFacetKeyword(@Nullable Value rhsValue) {
        if (rhsValue != null) {
            StringLiteral strLit = rhsValue.getStringLiteral();
            if (strLit == null) {
                strLit = PsiTreeUtil.findChildOfType(rhsValue, StringLiteral.class);
            }
            if (strLit != null) {
                String rawToken = strLit.getText().trim();
                if (StvnCompiler.validateDateTimeLiteral(rawToken, StvnSchema.DateTimeMode.OFFSET).isEmpty()) {
                    return StvnVocabulary.FACET_KW_OFFSET;
                }
                if (StvnCompiler.validateDateTimeLiteral(rawToken, StvnSchema.DateTimeMode.ZONED).isEmpty()) {
                    return StvnVocabulary.FACET_KW_ZONED;
                }
                if (StvnCompiler.validateDateTimeLiteral(rawToken, StvnSchema.DateTimeMode.AUDITED).isEmpty()) {
                    return StvnVocabulary.FACET_KW_AUDITED;
                }
            }
        }
        return StvnVocabulary.FACET_KW_OFFSET;
    }

    private static String normalizeCanonicalSchemaForMatch(SchemaType schemaType) {
        String formatted = StvnSchemaFormatter.formatCompactCanonicalPsiSchema(schemaType);
        if (formatted.isEmpty()) {
            return "";
        }
        return normalizeShortBooleanFacetValues(formatted);
    }

    private static String normalizeShortBooleanFacetValues(String schemaText) {
        String normalized = schemaText;
        String[] boolFacets = {
            StvnVocabulary.FACET_KW_PRESERVE_INDENT,
            StvnVocabulary.FACET_KW_EQUATABLE,
            StvnVocabulary.FACET_KW_COMPARABLE
        };
        for (String facet : boolFacets) {
            normalized = normalized
                .replace(
                    facet + " " + StvnVocabulary.VAL_TRUE_SHORT + " ",
                    facet + " " + StvnVocabulary.VAL_TRUE + " "
                )
                .replace(
                    facet + " " + StvnVocabulary.VAL_TRUE_SHORT + StvnVocabulary.DELIM_CLOSE_BRACE,
                    facet + " " + StvnVocabulary.VAL_TRUE + StvnVocabulary.DELIM_CLOSE_BRACE
                )
                .replace(
                    facet + " " + StvnVocabulary.VAL_FALSE_SHORT + " ",
                    facet + " " + StvnVocabulary.VAL_FALSE + " "
                )
                .replace(
                    facet + " " + StvnVocabulary.VAL_FALSE_SHORT + StvnVocabulary.DELIM_CLOSE_BRACE,
                    facet + " " + StvnVocabulary.VAL_FALSE + StvnVocabulary.DELIM_CLOSE_BRACE
                );
        }
        return normalized;
    }

    private static List<TypeDefinition> collectSameScopeTypeDefinitions(ConstantDefinition constDef) {
        List<TypeDefinition> result = new ArrayList<>();
        PackageEnclosure pkg = PsiTreeUtil.getParentOfType(constDef, PackageEnclosure.class);
        if (pkg != null) {
            for (PackageElement pe : pkg.getPackageElementList()) {
                if (pe.getTypeDefinition() != null) {
                    result.add(pe.getTypeDefinition());
                }
            }
            return result;
        }
        DefsEntry defs = PsiTreeUtil.getParentOfType(constDef, DefsEntry.class);
        if (defs != null) {
            for (DefsElement de : defs.getDefsElementList()) {
                if (de.getTypeDefinition() != null) {
                    result.add(de.getTypeDefinition());
                }
            }
        }
        return result;
    }

    private static Set<String> collectClaimedLocalTypeNames(ConstantDefinition constDef) {
        Set<String> claimed = new HashSet<>();
        PackageEnclosure pkg = PsiTreeUtil.getParentOfType(constDef, PackageEnclosure.class);
        if (pkg != null) {
            for (TypeDefinition td : collectSameScopeTypeDefinitions(constDef)) {
                if (td.getTypeDefTarget() != null && td.getTypeDefTarget().getTypeKeyword() != null) {
                    claimed.add(td.getTypeDefTarget().getTypeKeyword().getText().trim());
                }
            }
            for (UseMapAlias alias : PsiTreeUtil.findChildrenOfType(pkg, UseMapAlias.class)) {
                if (alias.getTypeKeywordList().size() >= 2) {
                    claimed.add(alias.getTypeKeywordList().get(1).getText().trim());
                }
            }
            return claimed;
        }
        DefsEntry defs = PsiTreeUtil.getParentOfType(constDef, DefsEntry.class);
        if (defs != null) {
            for (DefsElement de : defs.getDefsElementList()) {
                if (de.getTypeDefinition() != null
                        && de.getTypeDefinition().getTypeDefTarget() != null
                        && de.getTypeDefinition().getTypeDefTarget().getTypeKeyword() != null) {
                    claimed.add(de.getTypeDefinition().getTypeDefTarget().getTypeKeyword().getText().trim());
                }
                if (de.getUseStmt() != null) {
                    for (UseMapAlias alias : PsiTreeUtil.findChildrenOfType(de.getUseStmt(), UseMapAlias.class)) {
                        if (alias.getTypeKeywordList().size() >= 2) {
                            claimed.add(alias.getTypeKeywordList().get(1).getText().trim());
                        }
                    }
                }
            }
        }
        return claimed;
    }

    private static String toPascalCaseIdentifier(String rawSimpleName) {
        String[] parts = rawSimpleName.split("[^A-Za-z0-9]+");
        StringBuilder sb = new StringBuilder();
        for (String part : parts) {
            if (part.isEmpty()) {
                continue;
            }
            boolean allUpperOrDigits = true;
            for (int i = 0; i < part.length(); i++) {
                char ch = part.charAt(i);
                if (Character.isLowerCase(ch)) {
                    allUpperOrDigits = false;
                    break;
                }
            }
            char first = Character.toUpperCase(part.charAt(0));
            String rest = part.length() > 1
                ? (allUpperOrDigits ? part.substring(1).toLowerCase(Locale.ROOT) : part.substring(1))
                : "";
            sb.append(first).append(rest);
        }
        if (sb.isEmpty() || Character.isDigit(sb.charAt(0))) {
            sb.insert(0, "Const");
        }
        return sb.toString();
    }

    private static boolean isReservedOrHygieneGuardedTypeIdentifier(String simplePascalName) {
        String withSigil = StvnVocabulary.SIGIL_TYPIC + simplePascalName;
        if (StvnVocabulary.BASE_SCALAR_TYPES.contains(withSigil)
                || StvnVocabulary.COMPOSITE_CONSTRUCTOR_TYPES.contains(withSigil)
                || StvnTypeResolver.isReservedFundamentalType(withSigil)) {
            return true;
        }
        String lower = simplePascalName.toLowerCase(Locale.ROOT);
        if (GUARDED_LOWERCASE_EXACT_NAMES.contains(lower)) {
            return true;
        }
        for (String prefix : GUARDED_LOWERCASE_PREFIXES) {
            if (lower.startsWith(prefix) && lower.length() > prefix.length()) {
                return true;
            }
            if ("uint".equals(prefix) && "uint".equals(lower)) {
                return true;
            }
        }
        return false;
    }

    private record FacetTokenPair(int rank, String keyword, String formattedText) {}
}
