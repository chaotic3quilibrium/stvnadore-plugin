package org.stvnadore.plugin.validation;

import com.intellij.codeInsight.intention.PriorityAction;
import com.intellij.codeInspection.LocalInspectionTool;
import com.intellij.codeInspection.LocalQuickFix;
import com.intellij.codeInspection.ProblemHighlightType;
import com.intellij.codeInspection.ProblemsHolder;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiElementVisitor;
import com.intellij.psi.PsiFile;
import com.intellij.psi.util.PsiTreeUtil;
import java.time.Clock;
import org.jetbrains.annotations.NotNull;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.stvnadore.core.StvnVocabulary;
import org.stvnadore.plugin.ir.StvnEnumSubsetInfo;
import org.stvnadore.plugin.psi.StvnPsiUtils;
import org.stvnadore.plugin.reference.StvnConstantReference;
import org.stvnadore.plugin.reference.StvnPreludeBridge;
import org.stvnadore.plugin.reference.StvnTypeReference;
import org.stvnadore.plugin.reference.StvnTypeResolver;
import org.stvnadore.plugin.util.StvnMetaTemplateUtil;
import org.stvnadore.plugin.validation.quickfix.StvnPayloadValueQuickFixProvider;
import org.stvnadore.psi.*;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Real-time inspection validating STVN Enum Subset invariants:
 * 1. Root relative declaration order matching root :Enum (with reorder quick-fix)
 * 2. Monotonic narrowing against immediate parent type
 * 3. Mutual exclusivity of #filterIncl and #filterExcl
 * 4. Target attachment constraints (no inline enum constructors, non-enum primitives, or constants)
 * 5. Non-empty filter lists and complete exclusion guards
 */
@NullMarked
public final class StvnEnumSubsetInspection extends LocalInspectionTool {

    /**
     * Constructs a new StvnEnumSubsetInspection instance.
     */
    public StvnEnumSubsetInspection() {}

    @Override
    public @NotNull PsiElementVisitor buildVisitor(@NotNull ProblemsHolder holder, boolean isOnTheFly) {
        return new Visitor() {
            @Override
            public void visitTypeDefinition(@NotNull TypeDefinition typeDef) {
                super.visitTypeDefinition(typeDef);
                if (StvnMetaTemplateUtil.isInSecondaryRootSection(typeDef)) {
                    return;
                }
                var schemaType = typeDef.getSchemaType();
                var metaMap = typeDef.getMetadataMap() != null
                    ? typeDef.getMetadataMap()
                    : (schemaType != null ? schemaType.getMetadataMap() : null);
                if (metaMap == null) {
                    return;
                }
                var kw = typeDef.getTypeKeyword() != null
                    ? typeDef.getTypeKeyword().getText()
                    : StvnVocabulary.SIGIL_TYPIC + "Type";
                validateFilterMetadata(kw, schemaType, metaMap, holder, isOnTheFly);
            }

            @Override
            public void visitSchemaType(@NotNull SchemaType schemaType) {
                super.visitSchemaType(schemaType);
                if (StvnMetaTemplateUtil.isInSecondaryRootSection(schemaType)
                        || StvnConstantSchemaDisciplineUtil.isInsideLaw2ViolatingConstant(schemaType)) {
                    return;
                }
                if (schemaType.getParent() instanceof TypeDefinition
                        || schemaType.getParent() instanceof ConstantDefinition) {
                    return;
                }
                var metaMap = schemaType.getMetadataMap();
                if (metaMap == null) {
                    return;
                }
                String ownerLabel = schemaType.getParent() instanceof TypeEntry
                    ? StvnVocabulary.KEYWORD_TYPE
                    : StvnVocabulary.TYPE_ENUM;
                validateFilterMetadata(ownerLabel, schemaType, metaMap, holder, isOnTheFly);
            }

            @Override
            public void visitConstantDefinition(@NotNull ConstantDefinition constDef) {
                super.visitConstantDefinition(constDef);
                // Law 2 prohibits inline filter facets on #CONST (governed by StvnMetadataFacetInspection E008).
            }

            @Override
            public void visitValue(@NotNull Value value) {
                super.visitValue(value);
                if (StvnMetaTemplateUtil.isInSecondaryRootSection(value)
                        || StvnConstantSchemaDisciplineUtil.isInsideLaw2ViolatingConstant(value)) {
                    return;
                }
                if (PsiTreeUtil.getParentOfType(value, MetadataMap.class) != null) {
                    return;
                }
                var vkw = value.getValueKeyword();
                if (vkw == null) return;

                // Exempt declared #CONST and :use UseMapAlias constant references so valid enum constants never trigger undeclared/subset errors
                var resolvedConst = StvnConstantReference.resolveConstantWithContext(vkw);
                if (StvnPsiUtils.isConstantDefinitionTarget(resolvedConst)
                        || StvnPsiUtils.resolveTargetConstantDefinition(resolvedConst) != null) {
                    return;
                }

                var enclosingConst = PsiTreeUtil.getParentOfType(value, ConstantDefinition.class);
                if (enclosingConst != null && enclosingConst.getMetadataMap() != null
                        && enclosingConst.getMetadataMap().getMetadataEntryList().stream().anyMatch(e -> e.getMetadataFilter() != null)) {
                    return;
                }

                var governingSchema = StvnPayloadValueQuickFixProvider.resolveGoverningSchemaForValue(value);
                if (governingSchema == null) return;

                if (isGovernedByPoisonedOrDegradedEnumSubset(value.getContainingFile(), governingSchema)) {
                    var fallbackRootInfo = resolveDirectEnumInfo(value, governingSchema, true);
                    if (fallbackRootInfo != null && !fallbackRootInfo.variants().contains(vkw.getText())) {
                        var text = vkw.getText();
                        var msg = StvnDiagnosticFormatter.formatPlugin(
                            "Invalid enum value for '" + fallbackRootInfo.label() + "': variant '" + text
                                + "' is not declared; allowed variants: " + fallbackRootInfo.variants(),
                            StvnDiagnosticCodes.ERR_TYPE_MISMATCH
                        );
                        var fixes = StvnPayloadValueQuickFixProvider.computeFixesForValue(
                            value, StvnDiagnosticCodes.ERR_TYPE_MISMATCH, msg, Clock.systemDefaultZone()
                        ).toArray(LocalQuickFix.EMPTY_ARRAY);
                        holder.registerProblem(vkw, msg, ProblemHighlightType.GENERIC_ERROR, fixes);
                    }
                    return;
                }

                var directSubset = StvnTypeResolver.resolveEnumSubset(governingSchema);
                ResolvedSubsetSlot resolvedSlot = directSubset != null
                    ? new ResolvedSubsetSlot(governingSchema, directSubset)
                    : null;
                if (resolvedSlot == null
                        && value.getExplicitOptionValue() == null
                        && value.getExplicitEitherValue() == null
                        && value.getExplicitUnionValue() == null) {
                    resolvedSlot = resolveUniqueImplicitSumEnumSubset(
                        governingSchema,
                        vkw.getText().trim(),
                        new HashSet<>()
                    );
                }
                if (resolvedSlot != null) {
                    var subset = resolvedSlot.subset();
                    var subsetLabel = formatCanonicalSubsetIdentifier(resolvedSlot.subsetSchema(), subset);
                    var text = vkw.getText();
                    if (subset.containsVariant(text)) {
                        return;
                    }
                    if (subset.rootVariants().contains(text)) {
                        var msg = StvnDiagnosticFormatter.formatPlugin(
                            "Invalid enum value: variant '" + text + "' is not permitted in enum subset '"
                                + subsetLabel + "'; allowed variants: " + subset.allowedVariants(),
                            StvnDiagnosticCodes.ERR_CONSTRAINT_VIOLATION
                        );
                        var fixes = StvnPayloadValueQuickFixProvider.computeFixesForValue(
                            value, StvnDiagnosticCodes.ERR_CONSTRAINT_VIOLATION, msg, Clock.systemDefaultZone()
                        ).toArray(LocalQuickFix.EMPTY_ARRAY);
                        holder.registerProblem(vkw, msg, ProblemHighlightType.GENERIC_ERROR, fixes);
                    } else {
                        var msg = StvnDiagnosticFormatter.formatPlugin(
                            "Invalid enum value for '" + subsetLabel + "': variant '" + text
                                + "' is not declared; allowed variants: " + subset.allowedVariants(),
                            StvnDiagnosticCodes.ERR_TYPE_MISMATCH
                        );
                        var fixes = StvnPayloadValueQuickFixProvider.computeFixesForValue(
                            value, StvnDiagnosticCodes.ERR_TYPE_MISMATCH, msg, Clock.systemDefaultZone()
                        ).toArray(LocalQuickFix.EMPTY_ARRAY);
                        holder.registerProblem(vkw, msg, ProblemHighlightType.GENERIC_ERROR, fixes);
                    }
                    return;
                }

                var directEnumInfo = resolveDirectEnumInfo(value, governingSchema, false);
                if (directEnumInfo != null && !directEnumInfo.variants().contains(vkw.getText())) {
                    var text = vkw.getText();
                    var msg = StvnDiagnosticFormatter.formatPlugin(
                        "Invalid enum value for '" + directEnumInfo.label() + "': variant '" + text
                            + "' is not declared; allowed variants: " + directEnumInfo.variants(),
                        StvnDiagnosticCodes.ERR_TYPE_MISMATCH
                    );
                    var fixes = StvnPayloadValueQuickFixProvider.computeFixesForValue(
                        value, StvnDiagnosticCodes.ERR_TYPE_MISMATCH, msg, Clock.systemDefaultZone()
                    ).toArray(LocalQuickFix.EMPTY_ARRAY);
                    holder.registerProblem(vkw, msg, ProblemHighlightType.GENERIC_ERROR, fixes);
                }
            }
        };
    }

    private record ResolvedSubsetSlot(SchemaType subsetSchema, StvnEnumSubsetInfo subset) {}

    private static @Nullable ResolvedSubsetSlot resolveUniqueImplicitSumEnumSubset(
        @Nullable SchemaType schema,
        String variantText,
        Set<PsiElement> visited
    ) {
        if (schema == null || !visited.add(schema)) {
            return null;
        }
        var subset = StvnTypeResolver.resolveEnumSubset(schema);
        if (subset != null) {
            return subset.rootVariants().contains(variantText)
                ? new ResolvedSubsetSlot(schema, subset)
                : null;
        }
        var unwrapped = StvnTypeResolver.unwrapNominalSchemaChain(schema);
        var ctor = unwrapped != null ? unwrapped.getSchemaConstructor() : null;
        var sum = ctor != null ? ctor.getSumType() : null;
        if (sum == null) {
            return null;
        }
        if (sum.getEnumDef() != null) {
            return null;
        }
        var branches = PsiTreeUtil.getChildrenOfTypeAsList(sum, SchemaType.class);
        if (branches.isEmpty()) {
            return null;
        }
        for (SchemaType branch : branches) {
            if (directUnfilteredEnumAcceptsVariant(branch, variantText)) {
                return null;
            }
        }
        ResolvedSubsetSlot uniqueMatch = null;
        for (SchemaType branch : branches) {
            ResolvedSubsetSlot branchMatch = resolveUniqueImplicitSumEnumSubset(
                branch,
                variantText,
                new HashSet<>(visited)
            );
            if (branchMatch != null) {
                if (uniqueMatch != null) {
                    return null;
                }
                uniqueMatch = branchMatch;
            }
        }
        return uniqueMatch;
    }

    private static boolean directUnfilteredEnumAcceptsVariant(SchemaType branch, String variantText) {
        if (StvnTypeResolver.resolveEnumSubset(branch) != null) {
            return false;
        }
        var unwrapped = StvnTypeResolver.unwrapNominalSchemaChain(branch);
        var ctor = unwrapped != null ? unwrapped.getSchemaConstructor() : null;
        var enumDef = (ctor != null && ctor.getSumType() != null) ? ctor.getSumType().getEnumDef() : null;
        if (enumDef == null) {
            return false;
        }
        for (var kw : enumDef.getValueKeywordList()) {
            if (variantText.equals(kw.getText().trim())) {
                return true;
            }
        }
        return false;
    }

    private static String formatCanonicalSubsetIdentifier(
        SchemaType subsetSchema,
        StvnEnumSubsetInfo subset
    ) {
        var kw = subsetSchema.getTypeKeyword();
        if (kw != null) {
            var kwText = kw.getText().trim();
            var targetDef = StvnTypeReference.resolveTypeDefinitionAtContext(kw, kwText);
            if (targetDef == null) {
                targetDef = StvnPreludeBridge.resolvePreludeTypeDefinition(kw.getProject(), kwText);
            }
            if (targetDef != null && targetDef.getTypeKeyword() != null) {
                var defName = targetDef.getTypeKeyword().getText().trim();
                var bare = defName.startsWith(StvnVocabulary.SIGIL_TYPIC)
                    ? defName.substring(StvnVocabulary.SIGIL_TYPIC.length())
                    : defName;
                var pkg = PsiTreeUtil.getParentOfType(targetDef, PackageEnclosure.class);
                if (pkg != null && !StvnPsiUtils.hasIllegalTrailingSlash(pkg) && pkg.getPackagePath() != null) {
                    return pkg.getPackagePath().getText().trim() + "/" + bare;
                }
                return StvnVocabulary.SIGIL_TYPIC + bare;
            }
        }
        return subset.name();
    }

    private static void validateFilterMetadata(
            String kw,
            @Nullable SchemaType schemaType,
            MetadataMap metaMap,
            ProblemsHolder holder,
            boolean isOnTheFly
    ) {
        var entries = metaMap.getMetadataEntryList();
        var filterEntries = new ArrayList<MetadataFilter>();
        Set<String> seenFilterKeywords = new HashSet<>();
        for (var entry : entries) {
            var filter = entry.getMetadataFilter();
            if (filter != null) {
                String fKw = filter.getNode().findChildByType(StvnTypes.KW_FILTER_INCL) != null
                    ? StvnVocabulary.FACET_KW_FILTER_INCL
                    : StvnVocabulary.FACET_KW_FILTER_EXCL;
                if (seenFilterKeywords.add(fKw)) {
                    filterEntries.add(filter);
                }
            }
        }
        if (filterEntries.isEmpty()) {
            return;
        }

        // Attachment check 1: Inline enum constructors prohibited
        if (schemaType != null
                && schemaType.getSchemaConstructor() != null
                && schemaType.getSchemaConstructor().getSumType() != null
                && schemaType.getSchemaConstructor().getSumType().getEnumDef() != null) {
            for (var filter : filterEntries) {
                var parentEntry = filter.getParent() instanceof MetadataEntry me ? me : null;
                var fixes = parentEntry != null
                    ? StvnMetadataOrderInspection.appendReorderFixIfDisordered(
                        parentEntry,
                        createRemoveFilterFacetFix(parentEntry, PriorityAction.Priority.HIGH)
                    )
                    : StvnMetadataOrderInspection.appendReorderFixIfDisordered(filter);
                holder.registerProblem(
                    filter,
                    StvnDiagnosticFormatter.formatPlugin(
                        "Constraint violation (" + kw + "): filter facets cannot be applied to inline enum constructors; filter facets are only allowed on nominal aliases of :Enum or existing enum subsets",
                        StvnDiagnosticCodes.ERR_FILTER_ON_INLINE_ENUM
                    ),
                    ProblemHighlightType.GENERIC_ERROR,
                    fixes
                );
            }
            return;
        }

        // Bail out on unresolved nominal type references so E029 does not stack a bogus ERR_FILTER_ON_NON_ENUM
        if (schemaType != null
                && schemaType.getSchemaConstructor() == null
                && schemaType.getTypeKeyword() != null) {
            var refKw = schemaType.getTypeKeyword();
            String refText = refKw.getText().trim();
            if (!StvnVocabulary.isBaseScalarType(refText)
                    && StvnPreludeBridge.resolvePreludeTypeDefinition(holder.getProject(), refText) == null
                    && new StvnTypeReference(refKw).resolve() == null) {
                return;
            }
        }

        // Attachment check 2: Non-enum primitives and composites prohibited
        var parentSubset = schemaType != null ? StvnTypeResolver.resolveEnumSubset(schemaType) : null;
        var resolvedParent = schemaType != null ? StvnTypeResolver.resolveNominalSchema(schemaType) : null;
        boolean isEnum = parentSubset != null
            || (resolvedParent != null
                && resolvedParent.getSchemaConstructor() != null
                && resolvedParent.getSchemaConstructor().getSumType() != null
                && resolvedParent.getSchemaConstructor().getSumType().getEnumDef() != null);
        if (!isEnum) {
            var baseName = schemaType != null ? schemaType.getText() : "non-enum";
            for (var filter : filterEntries) {
                var parentEntry = filter.getParent() instanceof MetadataEntry me ? me : null;
                var fixes = parentEntry != null
                    ? StvnMetadataOrderInspection.appendReorderFixIfDisordered(
                        parentEntry,
                        createRemoveFilterFacetFix(parentEntry, PriorityAction.Priority.HIGH)
                    )
                    : StvnMetadataOrderInspection.appendReorderFixIfDisordered(filter);
                holder.registerProblem(
                    filter,
                    StvnDiagnosticFormatter.formatPlugin(
                        "Constraint violation (" + kw + "): filter facets are not allowed on " + baseName,
                        StvnDiagnosticCodes.ERR_FILTER_ON_NON_ENUM
                    ),
                    ProblemHighlightType.GENERIC_ERROR,
                    fixes
                );
            }
            return;
        }

        // Mutual exclusivity check (#filterIncl and #filterExcl): pin GENERIC_ERROR strictly to i >= 1
        boolean hasIncl = filterEntries.stream().anyMatch(f -> f.getNode().findChildByType(StvnTypes.KW_FILTER_INCL) != null);
        boolean hasExcl = filterEntries.stream().anyMatch(f -> f.getNode().findChildByType(StvnTypes.KW_FILTER_EXCL) != null);
        if (hasIncl && hasExcl) {
            for (int i = 0; i < filterEntries.size(); i++) {
                var filter = filterEntries.get(i);
                var parentEntry = filter.getParent() instanceof MetadataEntry me ? me : null;
                var fKw = filter.getNode().findChildByType(StvnTypes.KW_FILTER_INCL) != null
                    ? StvnVocabulary.FACET_KW_FILTER_INCL
                    : StvnVocabulary.FACET_KW_FILTER_EXCL;
                var fixes = parentEntry != null
                    ? new LocalQuickFix[]{new RemoveRedundantFacetQuickFix(parentEntry, fKw, "Remove conflicting facet")}
                    : LocalQuickFix.EMPTY_ARRAY;
                if (i >= 1) {
                    holder.registerProblem(
                        filter,
                        StvnDiagnosticFormatter.formatPlugin(
                            "Constraint violation (" + kw + "): "
                                + StvnVocabulary.FACET_KW_FILTER_INCL + " and "
                                + StvnVocabulary.FACET_KW_FILTER_EXCL + " are mutually exclusive",
                            StvnDiagnosticCodes.ERR_MUTUALLY_EXCLUSIVE
                        ),
                        ProblemHighlightType.GENERIC_ERROR,
                        StvnMetadataOrderInspection.appendReorderFixIfDisordered(filter, fixes)
                    );
                } else if (isOnTheFly && fixes.length > 0) {
                    holder.registerProblem(filter, "", ProblemHighlightType.INFORMATION, fixes);
                }
            }
            return;
        }

        List<String> parentAllowed;
        List<String> rootVariants;
        if (parentSubset != null) {
            parentAllowed = parentSubset.allowedVariants();
            rootVariants = parentSubset.rootVariants();
        } else {
            var enumDef = resolvedParent.getSchemaConstructor().getSumType().getEnumDef();
            rootVariants = enumDef.getValueKeywordList().stream().map(ValueKeyword::getText).toList();
            parentAllowed = rootVariants;
        }

        for (var filter : filterEntries) {
            var variantList = filter.getVariantList();
            if (variantList == null) {
                continue;
            }
            var parentEntry = filter.getParent() instanceof MetadataEntry me ? me : null;
            var valueKeywords = variantList.getValueKeywordList();

            // Non-empty bracket check (E016)
            if (valueKeywords.isEmpty()) {
                var removeFix = parentEntry != null
                    ? createRemoveFilterFacetFix(parentEntry, PriorityAction.Priority.HIGH)
                    : null;
                var emptyFixes = (parentEntry != null && removeFix != null)
                    ? StvnMetadataOrderInspection.appendReorderFixIfDisordered(parentEntry, removeFix)
                    : LocalQuickFix.EMPTY_ARRAY;
                holder.registerProblem(
                    variantList,
                    StvnDiagnosticFormatter.formatPlugin(
                        "Constraint violation (" + kw + "): enum filter variant list cannot be empty",
                        StvnDiagnosticCodes.ERR_FILTER_EMPTY_LIST
                    ),
                    ProblemHighlightType.GENERIC_ERROR,
                    emptyFixes
                );
                if (isOnTheFly && parentEntry != null && removeFix != null) {
                    int eStart = parentEntry.getTextRange().getStartOffset();
                    int vStart = variantList.getTextRange().getStartOffset();
                    if (vStart > eStart) {
                        int kwLen = Math.max(1, vStart - eStart - 1);
                        holder.registerProblem(
                            parentEntry,
                            "",
                            ProblemHighlightType.INFORMATION,
                            TextRange.create(0, kwLen),
                            removeFix
                        );
                    }
                }
                continue;
            }

            // Duplicate variant check (E008)
            var seen = new HashSet<String>();
            Set<ValueKeyword> duplicateNodes = new HashSet<>();
            for (var vkw : valueKeywords) {
                var text = vkw.getText();
                if (!seen.add(text)) {
                    duplicateNodes.add(vkw);
                    holder.registerProblem(
                        vkw,
                        StvnDiagnosticFormatter.formatPlugin(
                            "Enum subset violation (" + kw + "): duplicate variant '" + text + "' in filter list",
                            StvnDiagnosticCodes.ERR_FILTER_DUPLICATE_VARIANT
                        ),
                        ProblemHighlightType.GENERIC_ERROR,
                        StvnMetadataOrderInspection.appendReorderFixIfDisordered(
                            parentEntry != null ? parentEntry : vkw,
                            new StvnRemoveDuplicateFilterVariantQuickFix(vkw, text)
                        )
                    );
                }
            }

            // Monotonic narrowing check (E014)
            boolean hadInvalidMember = false;
            for (var vkw : valueKeywords) {
                if (duplicateNodes.contains(vkw)) {
                    continue;
                }
                var text = vkw.getText();
                if (!parentAllowed.contains(text)) {
                    hadInvalidMember = true;
                    List<LocalQuickFix> narrowingFixes = createInvalidSubsetVariantFixes(vkw, parentAllowed);
                    holder.registerProblem(
                        vkw,
                        StvnDiagnosticFormatter.formatPlugin(
                            "Monotonic narrowing violation (" + kw + "): variant '" + text + "' is not active in parent enum",
                            StvnDiagnosticCodes.ERR_ENUM_SUBSET_NOT_SUBSET
                        ),
                        ProblemHighlightType.GENERIC_ERROR,
                        StvnMetadataOrderInspection.appendReorderFixIfDisordered(
                            parentEntry != null ? parentEntry : vkw,
                            narrowingFixes.toArray(LocalQuickFix.EMPTY_ARRAY)
                        )
                    );
                }
            }

            // Relative root order check (E015)
            int prevRootIdx = -1;
            ValueKeyword outOfOrderNode = null;
            var seenForOrder = new HashSet<String>();
            for (var vkw : valueKeywords) {
                var text = vkw.getText();
                if (!seenForOrder.add(text)) {
                    continue;
                }
                int idx = rootVariants.indexOf(text);
                if (idx >= 0) {
                    if (idx <= prevRootIdx) {
                        outOfOrderNode = vkw;
                        break;
                    }
                    prevRootIdx = idx;
                }
            }

            if (outOfOrderNode != null) {
                var outOfOrderText = outOfOrderNode.getText();
                var quickFix = new StvnReorderEnumFilterVariantsQuickFix(variantList);
                var msg = StvnDiagnosticFormatter.formatPlugin(
                    "Root ordering violation (" + kw + "): variant '" + outOfOrderText + "' violates monotonic root enum declaration order",
                    StvnDiagnosticCodes.ERR_ENUM_SUBSET_ORDER_VIOLATION
                );
                for (var vkw : valueKeywords) {
                    if (vkw == outOfOrderNode) {
                        holder.registerProblem(
                            vkw,
                            msg,
                            ProblemHighlightType.GENERIC_ERROR,
                            StvnMetadataOrderInspection.appendReorderFixIfDisordered(
                                parentEntry != null ? parentEntry : vkw,
                                quickFix
                            )
                        );
                    } else if (isOnTheFly) {
                        holder.registerProblem(
                            vkw,
                            "",
                            ProblemHighlightType.INFORMATION,
                            quickFix
                        );
                    }
                }
            }

            // Complete exclusion check (E016)
            if (!hadInvalidMember && filter.getNode().findChildByType(StvnTypes.KW_FILTER_EXCL) != null) {
                var facetList = valueKeywords.stream().map(ValueKeyword::getText).toList();
                var remaining = parentAllowed.stream().filter(v -> !facetList.contains(v)).toList();
                if (remaining.isEmpty()) {
                    var exclFixes = parentEntry != null
                        ? StvnMetadataOrderInspection.appendReorderFixIfDisordered(
                            parentEntry,
                            createRemoveFilterFacetFix(parentEntry, PriorityAction.Priority.HIGH)
                        )
                        : StvnMetadataOrderInspection.appendReorderFixIfDisordered(filter);
                    holder.registerProblem(
                        filter,
                        StvnDiagnosticFormatter.formatPlugin(
                            "Complete exclusion violation (" + kw + "): filtered enum subset evaluates to zero active variants",
                            StvnDiagnosticCodes.ERR_ENUM_SUBSET_EMPTY
                        ),
                        ProblemHighlightType.GENERIC_ERROR,
                        exclFixes
                    );
                }
            }
        }
    }

    /**
     * Formats a normalized single-line display snippet for a filter {@link MetadataEntry}
     * (for example {@code "#filterIncl []"} or {@code "#filterIncl [#SCRAPPED]"}).
     *
     * @param entry filter metadata entry
     * @return normalized facet snippet
     */
    public static String formatFilterFacetSnippet(MetadataEntry entry) {
        MetadataFilter filter = entry.getMetadataFilter();
        if (filter == null) {
            return entry.getText().trim().replaceAll("\\s+", " ");
        }
        String kw = filter.getNode().findChildByType(StvnTypes.KW_FILTER_INCL) != null
            ? StvnVocabulary.FACET_KW_FILTER_INCL
            : StvnVocabulary.FACET_KW_FILTER_EXCL;
        VariantList list = filter.getVariantList();
        if (list == null) {
            return kw;
        }
        List<String> variants = list.getValueKeywordList().stream()
            .map(v -> v.getText().trim())
            .toList();
        return kw + " " + StvnVocabulary.DELIM_OPEN_BRACKET
            + String.join(" ", variants)
            + StvnVocabulary.DELIM_CLOSE_BRACKET;
    }

    /**
     * Creates a {@code "Remove '<facetSnippet>' facet"} quick-fix that deletes {@code entry}
     * and excises sole comment-free enclosing {@code {}} braces.
     *
     * @param entry    target filter metadata entry
     * @param priority intention priority ordering
     * @return configured {@link RemoveRedundantFacetQuickFix}
     */
    public static RemoveRedundantFacetQuickFix createRemoveFilterFacetFix(
            MetadataEntry entry,
            PriorityAction.Priority priority
    ) {
        return RemoveRedundantFacetQuickFix.createRemoveFacetFix(
            entry,
            formatFilterFacetSnippet(entry),
            priority
        );
    }

    /**
     * Builds quick-fixes for an inactive variant {@link ValueKeyword} inside {@code #filterIncl}
     * or {@code #filterExcl} ({@code E014 / ENUM_SUBSET_NOT_SUBSET}).
     * <ul>
     *   <li>When {@code VariantList} contains {@code <= 1} token: offers strictly
     *       {@code "Remove '<facetSnippet>' facet"} ({@code Priority.HIGH}) so {@code []} is never left behind.</li>
     *   <li>When {@code VariantList} contains {@code >= 2} tokens: offers
     *       {@code "Remove '<#VARIANT>' from '<#filterIncl|#filterExcl>'"} ({@code Priority.HIGH}),
     *       plus {@code "Remove '<facetSnippet>' facet"} ({@code Priority.TOP} if removing the token
     *       would leave {@code 0} active variants, or {@code Priority.NORMAL} if it would leave an
     *       identity {@code #filterIncl} matching {@code parentAllowed}).</li>
     * </ul>
     *
     * @param offendingVkw  the invalid variant keyword node
     * @param parentAllowed immediate parent allowed variants, or {@code null} if unknown
     * @return ordered list of quick-fixes
     */
    public static List<LocalQuickFix> createInvalidSubsetVariantFixes(
            ValueKeyword offendingVkw,
            @Nullable List<String> parentAllowed
    ) {
        VariantList variantList = PsiTreeUtil.getParentOfType(offendingVkw, VariantList.class);
        MetadataFilter filter = PsiTreeUtil.getParentOfType(offendingVkw, MetadataFilter.class);
        MetadataEntry entry = RemoveRedundantFacetQuickFix.resolveMetadataEntry(offendingVkw);
        if (variantList == null || filter == null || entry == null) {
            return List.of();
        }
        List<ValueKeyword> allKeywords = variantList.getValueKeywordList();
        if (allKeywords.size() <= 1) {
            return List.of(createRemoveFilterFacetFix(entry, PriorityAction.Priority.HIGH));
        }

        boolean isIncl = filter.getNode().findChildByType(StvnTypes.KW_FILTER_INCL) != null;
        String filterKw = isIncl ? StvnVocabulary.FACET_KW_FILTER_INCL : StvnVocabulary.FACET_KW_FILTER_EXCL;
        List<String> keptTokens = new ArrayList<>(allKeywords.size() - 1);
        boolean skippedTarget = false;
        for (ValueKeyword kw : allKeywords) {
            if (!skippedTarget && kw == offendingVkw) {
                skippedTarget = true;
                continue;
            }
            keptTokens.add(kw.getText().trim());
        }

        boolean leavesZeroActive = false;
        boolean leavesIdentityIncl = false;
        if (parentAllowed != null && !parentAllowed.isEmpty()) {
            if (isIncl) {
                List<String> activeAfter = keptTokens.stream().filter(parentAllowed::contains).distinct().toList();
                leavesZeroActive = activeAfter.isEmpty();
                leavesIdentityIncl = activeAfter.size() == parentAllowed.size()
                    && new HashSet<>(activeAfter).containsAll(parentAllowed);
            } else {
                leavesZeroActive = parentAllowed.stream().allMatch(keptTokens::contains);
            }
        }

        List<LocalQuickFix> fixes = new ArrayList<>(2);
        if (leavesZeroActive) {
            fixes.add(createRemoveFilterFacetFix(entry, PriorityAction.Priority.TOP));
        }
        fixes.add(new StvnRemoveFilterVariantQuickFix(
            offendingVkw,
            offendingVkw.getText().trim(),
            filterKw,
            PriorityAction.Priority.HIGH
        ));
        if (!leavesZeroActive && leavesIdentityIncl) {
            fixes.add(createRemoveFilterFacetFix(entry, PriorityAction.Priority.NORMAL));
        }
        return fixes;
    }

    /**
     * Resolves the immediate parent enum's allowed variants for a filter {@link MetadataEntry},
     * used by {@link StvnExternalAnnotator} in {@code Pass A} ({@code 0}-inspection mode).
     *
     * @param entry filter metadata entry
     * @return parent allowed variant list, or {@code null} if unresolvable
     */
    public static @Nullable List<String> resolveParentAllowedVariantsForEntry(MetadataEntry entry) {
        MetadataMap metaMap = PsiTreeUtil.getParentOfType(entry, MetadataMap.class);
        if (metaMap == null) {
            return null;
        }
        PsiElement parent = metaMap.getParent();
        SchemaType schemaType = switch (parent) {
            case TypeDefinition td -> td.getSchemaType();
            case SchemaType st -> st;
            case TypeEntry te -> te.getSchemaType();
            case null, default -> null;
        };
        if (schemaType == null) {
            return null;
        }
        var subset = StvnTypeResolver.resolveEnumSubset(schemaType);
        if (subset != null) {
            return subset.allowedVariants();
        }
        var resolvedParent = StvnTypeResolver.resolveNominalSchema(schemaType);
        if (resolvedParent != null
                && resolvedParent.getSchemaConstructor() != null
                && resolvedParent.getSchemaConstructor().getSumType() != null
                && resolvedParent.getSchemaConstructor().getSumType().getEnumDef() != null) {
            return resolvedParent.getSchemaConstructor().getSumType().getEnumDef()
                .getValueKeywordList().stream()
                .map(ValueKeyword::getText)
                .toList();
        }
        return null;
    }

    private record DirectEnumInfo(String label, List<String> variants) {}

    private static @Nullable DirectEnumInfo resolveDirectEnumInfo(
            @NotNull Value value,
            @NotNull SchemaType governingSchema,
            boolean useHealthyRootAliasForDegraded
    ) {
        if (governingSchema.getTypeKeyword() != null) {
            String directLabel = governingSchema.getTypeKeyword().getText().trim();
            var resolved = StvnTypeResolver.resolveNominalSchema(governingSchema);
            if (resolved != null
                    && resolved.getSchemaConstructor() != null
                    && resolved.getSchemaConstructor().getSumType() != null
                    && resolved.getSchemaConstructor().getSumType().getEnumDef() != null) {
                var variants = resolved.getSchemaConstructor().getSumType().getEnumDef()
                    .getValueKeywordList().stream().map(ValueKeyword::getText).toList();
                String label = directLabel;
                if (useHealthyRootAliasForDegraded && resolved.getParent() instanceof TypeDefinition rootTd
                        && rootTd.getTypeKeyword() != null) {
                    label = rootTd.getTypeKeyword().getText().trim();
                }
                return new DirectEnumInfo(label, variants);
            }
            return null;
        }
        if (governingSchema.getSchemaConstructor() != null
                && governingSchema.getSchemaConstructor().getSumType() != null
                && governingSchema.getSchemaConstructor().getSumType().getEnumDef() != null) {
            var constDef = PsiTreeUtil.getParentOfType(value, ConstantDefinition.class);
            String label = (constDef != null && value.getParent() == constDef && constDef.getValueKeyword() != null)
                ? constDef.getValueKeyword().getText().trim()
                : StvnVocabulary.TYPE_ENUM;
            var variants = governingSchema.getSchemaConstructor().getSumType().getEnumDef()
                .getValueKeywordList().stream().map(ValueKeyword::getText).toList();
            return new DirectEnumInfo(label, variants);
        }
        return null;
    }

    private static boolean isGovernedByPoisonedOrDegradedEnumSubset(
            @Nullable PsiFile file,
            @Nullable SchemaType schemaType
    ) {
        if (file == null || schemaType == null) {
            return false;
        }
        var hops = new ArrayList<TypeDefinition>();
        var visited = new HashSet<PsiElement>();
        SchemaType current = schemaType;
        while (current != null && current.getTypeKeyword() != null) {
            var kw = current.getTypeKeyword();
            String name = kw.getText().trim();
            if (StvnTypeResolver.isDegradedNominalAlias(kw, name)) {
                return true;
            }
            var typeDef = StvnTypeReference.resolveTypeDefinitionAtContext(kw, name);
            if (typeDef == null || !visited.add(typeDef)) {
                return true;
            }
            hops.add(typeDef);
            current = typeDef.getSchemaType();
        }
        if (hops.isEmpty()) {
            return false;
        }
        var rootSchema = hops.get(hops.size() - 1).getSchemaType();
        if (rootSchema == null || rootSchema.getSchemaConstructor() == null
                || rootSchema.getSchemaConstructor().getSumType() == null
                || rootSchema.getSchemaConstructor().getSumType().getEnumDef() == null) {
            return false;
        }
        var rootVariants = rootSchema.getSchemaConstructor().getSumType().getEnumDef()
            .getValueKeywordList().stream().map(ValueKeyword::getText).toList();
        var effective = new ArrayList<>(rootVariants);
        for (int i = hops.size() - 2; i >= 0; i--) {
            if (!isHealthyEnumSubsetHop(hops.get(i), rootVariants, effective)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isHealthyEnumSubsetHop(
            TypeDefinition hopDef,
            List<String> rootVariants,
            List<String> parentEffective
    ) {
        var metaMap = hopDef.getMetadataMap();
        if (metaMap == null && hopDef.getSchemaType() != null) {
            metaMap = hopDef.getSchemaType().getMetadataMap();
        }
        if (metaMap == null) {
            return true;
        }
        var filters = new ArrayList<MetadataFilter>();
        for (var entry : metaMap.getMetadataEntryList()) {
            if (entry.getMetadataFilter() != null) {
                filters.add(entry.getMetadataFilter());
            }
        }
        if (filters.isEmpty()) {
            return true;
        }
        boolean hasIncl = filters.stream().anyMatch(f -> f.getNode().findChildByType(StvnTypes.KW_FILTER_INCL) != null);
        boolean hasExcl = filters.stream().anyMatch(f -> f.getNode().findChildByType(StvnTypes.KW_FILTER_EXCL) != null);
        if (hasIncl && hasExcl) {
            return false;
        }
        for (var filter : filters) {
            var variantList = filter.getVariantList();
            if (variantList == null) {
                return false;
            }
            var kws = variantList.getValueKeywordList();
            if (kws.isEmpty()) {
                return false;
            }
            var seen = new HashSet<String>();
            var filterVariants = new ArrayList<String>();
            int lastRootIdx = -1;
            for (var kw : kws) {
                var v = kw.getText().trim();
                if (!seen.add(v)) {
                    return false;
                }
                int rootIdx = rootVariants.indexOf(v);
                if (rootIdx < 0 || !parentEffective.contains(v)) {
                    return false;
                }
                if (rootIdx <= lastRootIdx) {
                    return false;
                }
                lastRootIdx = rootIdx;
                filterVariants.add(v);
            }
            if (hasIncl) {
                parentEffective.retainAll(filterVariants);
            } else {
                parentEffective.removeAll(filterVariants);
            }
            if (parentEffective.isEmpty()) {
                return false;
            }
        }
        return true;
    }
}
