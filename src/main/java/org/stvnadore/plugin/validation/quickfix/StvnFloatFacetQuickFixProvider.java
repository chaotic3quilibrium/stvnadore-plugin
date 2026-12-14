package org.stvnadore.plugin.validation.quickfix;

import com.intellij.codeInsight.intention.FileModifier.SafeFieldForPreview;
import com.intellij.codeInsight.intention.PriorityAction;
import com.intellij.codeInspection.LocalQuickFix;
import com.intellij.codeInspection.LocalQuickFixAndIntentionActionOnPsiElement;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.util.PsiTreeUtil;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jspecify.annotations.NullMarked;
import org.stvnadore.core.StvnVocabulary;
import org.stvnadore.plugin.psi.StvnPsiLiteralEvaluator;
import org.stvnadore.plugin.util.StvnMetaTemplateUtil;
import org.stvnadore.plugin.validation.RemoveRedundantFacetQuickFix;
import org.stvnadore.plugin.validation.StvnMetadataFacetInsertionUtil;
import org.stvnadore.plugin.validation.StvnMetadataOrderInspection;
import org.stvnadore.psi.ConstantDefinition;
import org.stvnadore.psi.MetadataEntry;
import org.stvnadore.psi.MetadataMap;
import org.stvnadore.psi.SchemaType;
import org.stvnadore.psi.StvnTypes;
import org.stvnadore.psi.TypeDefinition;
import org.stvnadore.psi.TypeEntry;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Shared quick-fix provider for {@code :Float} {@code #size} bit-width violations
 * ({@code E010-FLOAT_INVALID_SIZE}) and {@code #exact} versus {@code #size} mutual-exclusivity
 * conflicts ({@code E008-MUTUALLY_EXCLUSIVE_BOUNDS}) across {@code StvnMetadataFacetInspection}
 * ({@code Pass B}) and {@code StvnExternalAnnotator} ({@code Pass A}).
 * <p>
 * Every contributed quick-fix is {@code IntentionPreviewInfo.DIFF}-safe, places inserted facets at
 * their canonical § 6.1 5-tier rank without secondary order errors, excises comment-free empty
 * {@code {}} blocks to prevent {@code E003}, and avoids introducing {@code W003} redundant
 * {@code #size 64} warnings or incompatible bound/cardinality errors.
 */
@NullMarked
public final class StvnFloatFacetQuickFixProvider {

    private static final BigInteger SIZE_32 = BigInteger.valueOf(32);
    private static final BigInteger SIZE_64 = BigInteger.valueOf(64);

    private StvnFloatFacetQuickFixProvider() {
    }

    /**
     * Checks whether {@code schemaType} directly declares the primitive {@code :Float} atomic constructor
     * (excluding derived nominal aliases such as {@code :Child { #size 16 } :ParentFloat}, which are
     * governed by {@code E040-ERR_NON_OVERRIDABLE_FACET}).
     *
     * @param schemaType schema type node to inspect, or {@code null}
     * @return {@code true} if {@code schemaType} is a direct {@code :Float} constructor
     */
    public static boolean isDirectPrimitiveFloatSchema(@Nullable SchemaType schemaType) {
        if (schemaType == null) {
            return false;
        }
        var ctor = schemaType.getSchemaConstructor();
        if (ctor == null || ctor.getAtomicType() == null) {
            return false;
        }
        return StvnVocabulary.TYPE_FLOAT.equals(ctor.getAtomicType().getText().trim());
    }

    /**
     * Resolves an integer literal or {@code #CONST} argument supplied to a {@code #size} facet entry.
     *
     * @param sizeEntry target {@code #size} metadata entry
     * @return resolved {@link BigInteger} bit-width, or {@code null} when absent or unresolvable
     */
    public static @Nullable BigInteger resolveFloatSizeArgument(@NotNull MetadataEntry sizeEntry) {
        var mv = sizeEntry.getMetadataValue();
        if (mv == null) {
            return null;
        }
        String raw = mv.getText().trim();
        if (mv.getIntegerLiteral() == null && !raw.startsWith(StvnVocabulary.SIGIL_VALUE)) {
            return null;
        }
        if (StvnPsiLiteralEvaluator.isNegativeZeroIntegerOrConst(sizeEntry, raw)) {
            return null;
        }
        return StvnPsiLiteralEvaluator.resolveBigIntegerOrConst(sizeEntry, raw).orElse(null);
    }

    /**
     * Determines whether a resolved {@code :Float} {@code #size} argument violates IEEE-754
     * continuous bit-width constraints ({@code 32} or {@code 64} only).
     *
     * @param parsedSize resolved integer bit-width, or {@code null}
     * @return {@code true} when {@code parsedSize} is non-null and neither {@code 32} nor {@code 64}
     */
    public static boolean isInvalidContinuousFloatSize(@Nullable BigInteger parsedSize) {
        return parsedSize != null && !parsedSize.equals(SIZE_32) && !parsedSize.equals(SIZE_64);
    }

    /**
     * Finds the first {@code #exact} {@link MetadataEntry} in {@code metaMap}, or {@code null} if none exists.
     *
     * @param metaMap metadata map to inspect
     * @return first {@code #exact} entry, or {@code null}
     */
    public static @Nullable MetadataEntry findFirstExactEntry(@NotNull MetadataMap metaMap) {
        for (MetadataEntry entry : metaMap.getMetadataEntryList()) {
            if (isExactEntry(entry)) {
                return entry;
            }
        }
        return null;
    }

    /**
     * Finds the first {@code #size} {@link MetadataEntry} in {@code metaMap}, or {@code null} if none exists.
     *
     * @param metaMap metadata map to inspect
     * @return first {@code #size} entry, or {@code null}
     */
    public static @Nullable MetadataEntry findFirstSizeEntry(@NotNull MetadataMap metaMap) {
        for (MetadataEntry entry : metaMap.getMetadataEntryList()) {
            if (isSizeEntry(entry)) {
                return entry;
            }
        }
        return null;
    }

    /**
     * Checks whether {@code entry} declares the {@code #exact} facet.
     *
     * @param entry metadata entry to inspect
     * @return {@code true} if {@code entry} is {@code #exact}
     */
    public static boolean isExactEntry(@NotNull MetadataEntry entry) {
        if (StvnVocabulary.FACET_KW_EXACT.equals(StvnMetadataOrderInspection.extractFacetKeyword(entry))) {
            return true;
        }
        var bare = entry.getMetadataBareFlag();
        return bare != null && bare.getNode().findChildByType(StvnTypes.KW_EXACT) != null;
    }

    /**
     * Checks whether {@code entry} declares the {@code #size} facet.
     *
     * @param entry metadata entry to inspect
     * @return {@code true} if {@code entry} is {@code #size}
     */
    public static boolean isSizeEntry(@NotNull MetadataEntry entry) {
        return StvnVocabulary.FACET_KW_SIZE.equals(StvnMetadataOrderInspection.extractFacetKeyword(entry))
            || entry.getNode().findChildByType(StvnTypes.KW_SIZE) != null;
    }

    /**
     * Checks whether {@code metaMap} declares continuous-only float bounds ({@code #minExcl} or {@code #maxIncl})
     * that would trigger {@code E011-ERR_DISCRETE_BOUND_KIND_PROHIBITED} under {@code #exact}.
     *
     * @param metaMap metadata map to inspect
     * @return {@code true} if {@code #minExcl} or {@code #maxIncl} is present
     */
    public static boolean hasContinuousOnlyFloatBound(@NotNull MetadataMap metaMap) {
        for (MetadataEntry entry : metaMap.getMetadataEntryList()) {
            String kw = StvnMetadataOrderInspection.extractFacetKeyword(entry);
            if (StvnVocabulary.FACET_KW_MIN_EXCL.equals(kw)
                    || StvnVocabulary.FACET_KW_MAX_INCL.equals(kw)
                    || entry.getNode().findChildByType(StvnTypes.KW_MIN_EXCL) != null
                    || entry.getNode().findChildByType(StvnTypes.KW_MAX_INCL) != null) {
                return true;
            }
        }
        return false;
    }

    /**
     * Checks whether {@code metaMap} declares {@code #maxSize}, which is permitted on {@code :Float}
     * strictly when {@code #exact} is active.
     *
     * @param metaMap metadata map to inspect
     * @return {@code true} if {@code #maxSize} is present
     */
    public static boolean hasExactOnlyMaxSize(@NotNull MetadataMap metaMap) {
        for (MetadataEntry entry : metaMap.getMetadataEntryList()) {
            String kw = StvnMetadataOrderInspection.extractFacetKeyword(entry);
            if (StvnVocabulary.FACET_KW_MAX_SIZE.equals(kw)
                    || entry.getNode().findChildByType(StvnTypes.KW_MAX_SIZE) != null) {
                return true;
            }
        }
        return false;
    }

    /**
     * Builds the three-option remediation suite for standalone invalid {@code :Float} {@code #size <N>}
     * ({@code E010-FLOAT_INVALID_SIZE}):
     * <ol>
     *   <li>{@code Change '#size <N>' to '#size 32'} ({@link PriorityAction.Priority#HIGH})</li>
     *   <li>{@code Use default 64-bit ':Float' (remove '#size <N>')} ({@link PriorityAction.Priority#HIGH})</li>
     *   <li>{@code Replace '#size <N>' with '#exact'} ({@link PriorityAction.Priority#NORMAL}, omitted when
     *       {@code #minExcl} or {@code #maxIncl} is present)</li>
     * </ol>
     *
     * @param metaMap   enclosing metadata map
     * @param sizeEntry offending {@code #size <N>} entry
     * @return ordered array of {@code IntentionPreviewInfo.DIFF}-safe quick-fixes
     */
    public static LocalQuickFix @NotNull [] buildStandaloneInvalidFloatSizeFixes(
            @NotNull MetadataMap metaMap,
            @NotNull MetadataEntry sizeEntry
    ) {
        String sizeSnippet = sizeEntry.getText().trim();
        List<LocalQuickFix> fixes = new ArrayList<>(3);
        fixes.add(new ChangeFloatSizeTo32QuickFix(sizeEntry, sizeSnippet));
        fixes.add(new UseDefault64BitFloatQuickFix(sizeEntry, sizeSnippet));
        if (!hasContinuousOnlyFloatBound(metaMap)) {
            fixes.add(new ReplaceFloatSizeWithExactQuickFix(sizeEntry, sizeSnippet));
        }
        return fixes.toArray(LocalQuickFix.EMPTY_ARRAY);
    }

    /**
     * Builds the complete bidirectional remediation suite when {@code #exact} and {@code #size}
     * co-occur on {@code :Float} ({@code E008-MUTUALLY_EXCLUSIVE_BOUNDS}), ensuring identical
     * zero-warning options across both {@code #exact} and {@code #size} caret positions.
     *
     * @param metaMap    enclosing metadata map
     * @param exactEntry first {@code #exact} entry in {@code metaMap}
     * @param sizeEntry  first {@code #size} entry in {@code metaMap}
     * @return ordered array of {@code IntentionPreviewInfo.DIFF}-safe quick-fixes
     */
    public static LocalQuickFix @NotNull [] buildExactAndSizeMutexFixes(
            @NotNull MetadataMap metaMap,
            @NotNull MetadataEntry exactEntry,
            @NotNull MetadataEntry sizeEntry
    ) {
        boolean hasContinuousOnlyBound = hasContinuousOnlyFloatBound(metaMap);
        boolean hasExactOnlyMax = hasExactOnlyMaxSize(metaMap);
        BigInteger parsedSize = resolveFloatSizeArgument(sizeEntry);
        String sizeSnippet = sizeEntry.getText().trim();

        List<LocalQuickFix> fixes = new ArrayList<>(3);
        if (!hasContinuousOnlyBound) {
            fixes.add(new RemoveConflictingFloatFacetQuickFix(
                sizeEntry,
                StvnVocabulary.FACET_KW_SIZE,
                PriorityAction.Priority.HIGH
            ));
        }
        if (!hasExactOnlyMax) {
            if (parsedSize != null && parsedSize.equals(SIZE_32)) {
                fixes.add(new RemoveConflictingFloatFacetQuickFix(
                    exactEntry,
                    StvnVocabulary.FACET_KW_EXACT,
                    PriorityAction.Priority.HIGH
                ));
            } else if (parsedSize != null && parsedSize.equals(SIZE_64)) {
                fixes.add(new UseDefault64BitFloatFromMutexQuickFix(
                    metaMap,
                    sizeSnippet,
                    PriorityAction.Priority.HIGH
                ));
                fixes.add(new ReplaceMutexWithSize32QuickFix(
                    metaMap,
                    PriorityAction.Priority.NORMAL
                ));
            } else {
                fixes.add(new ReplaceMutexWithSize32QuickFix(
                    metaMap,
                    PriorityAction.Priority.HIGH
                ));
                fixes.add(new UseDefault64BitFloatFromMutexQuickFix(
                    metaMap,
                    sizeSnippet,
                    PriorityAction.Priority.NORMAL
                ));
            }
        }
        return fixes.toArray(LocalQuickFix.EMPTY_ARRAY);
    }

    /**
     * Resolves the {@link SchemaType} directly governed by {@code metaMap}, or {@code null} when
     * {@code metaMap} stands alone without a following schema type.
     *
     * @param metaMap metadata map PSI node
     * @return governed {@link SchemaType}, or {@code null}
     */
    public static @Nullable SchemaType resolveGovernedSchemaType(@NotNull MetadataMap metaMap) {
        PsiElement parent = metaMap.getParent();
        if (parent instanceof SchemaType st) {
            return st;
        }
        if (parent instanceof TypeDefinition td) {
            return td.getSchemaType();
        }
        if (parent instanceof TypeEntry te) {
            return te.getSchemaType();
        }
        if (parent instanceof ConstantDefinition cd) {
            return cd.getSchemaType();
        }
        return null;
    }

    /**
     * Builds the ordered three-option {@code :Float} representation menu for an empty {@code {}}
     * {@link MetadataMap} ({@code E003-ERR_EMPTY_METADATA_BLOCK}) when {@code ownerSchema} is a
     * primary-section, non-{@code #CONST} direct primitive {@code :Float} schema:
     * <ol>
     *   <li>{@code Configure as 32-bit IEEE-754 ':Float' ('{ #size 32 }')} ({@link PriorityAction.Priority#TOP})</li>
     *   <li>{@code Configure as arbitrary-precision decimal ':Float' ('{ #exact }')} ({@link PriorityAction.Priority#HIGH})</li>
     *   <li>{@code Use default 64-bit ':Float' (remove empty '{}')} ({@link PriorityAction.Priority#NORMAL})</li>
     * </ol>
     * Returns an empty array for {@code #CONST {} :Float}, secondary root sections, and all non-{@code :Float}
     * schemas so callers fall back to generic empty-block removal.
     *
     * @param emptyMetaMap offending empty {@code {}} metadata map
     * @param ownerSchema  governed schema type, or {@code null}
     * @return three-option {@code :Float} quick-fix array, or empty array when ineligible
     */
    public static LocalQuickFix @NotNull [] createEmptyMetadataBlockFloatQuickFixes(
            @NotNull MetadataMap emptyMetaMap,
            @Nullable SchemaType ownerSchema
    ) {
        if (ownerSchema == null
                || !isDirectPrimitiveFloatSchema(ownerSchema)
                || StvnMetaTemplateUtil.isInSecondaryRootSection(emptyMetaMap)
                || PsiTreeUtil.getParentOfType(emptyMetaMap, ConstantDefinition.class, false) != null
                || PsiTreeUtil.getParentOfType(ownerSchema, ConstantDefinition.class, false) != null) {
            return LocalQuickFix.EMPTY_ARRAY;
        }
        return new LocalQuickFix[]{
            new ConfigureEmptyMetadataFloatModeQuickFix(
                emptyMetaMap,
                StvnVocabulary.FACET_KW_SIZE + " 32",
                "Configure as 32-bit IEEE-754 '" + StvnVocabulary.TYPE_FLOAT
                    + "' ('{ " + StvnVocabulary.FACET_KW_SIZE + " 32 }')",
                "Configure empty metadata block as 32-bit IEEE-754 " + StvnVocabulary.TYPE_FLOAT,
                PriorityAction.Priority.TOP
            ),
            new ConfigureEmptyMetadataFloatModeQuickFix(
                emptyMetaMap,
                StvnVocabulary.FACET_KW_EXACT,
                "Configure as arbitrary-precision decimal '" + StvnVocabulary.TYPE_FLOAT
                    + "' ('{ " + StvnVocabulary.FACET_KW_EXACT + " }')",
                "Configure empty metadata block as arbitrary-precision decimal " + StvnVocabulary.TYPE_FLOAT,
                PriorityAction.Priority.HIGH
            ),
            new RemoveEmptyMetadataBlockQuickFix(
                emptyMetaMap,
                "Use default 64-bit '" + StvnVocabulary.TYPE_FLOAT + "' (remove empty '{}')",
                "Use default 64-bit " + StvnVocabulary.TYPE_FLOAT,
                PriorityAction.Priority.NORMAL
            )
        };
    }

    /**
     * Creates a {@code IntentionPreviewInfo.DIFF}-safe quick-fix that removes a generic empty
     * type constraint block {@code {}} ({@code E003-ERR_EMPTY_METADATA_BLOCK}).
     *
     * @param emptyMetaMap offending empty {@code {}} metadata map
     * @param typeConstraintContext {@code true} when attached to a type or constant constraint block
     *                              ({@code "Remove empty type constraint block '{}'"}), or {@code false}
     *                              for a standalone {@code :type {}} metadata block
     * @return preview-safe {@link LocalQuickFix}
     */
    public static @NotNull LocalQuickFix createGenericRemoveEmptyMetadataBlockQuickFix(
            @NotNull MetadataMap emptyMetaMap,
            boolean typeConstraintContext
    ) {
        String text = typeConstraintContext
            ? "Remove empty type constraint block '{}'"
            : "Remove empty metadata block '{}'";
        String family = typeConstraintContext
            ? "Remove empty type constraint block"
            : "Remove empty metadata block";
        return new RemoveEmptyMetadataBlockQuickFix(emptyMetaMap, text, family, PriorityAction.Priority.TOP);
    }

    /**
     * Checks whether {@code schemaType} is eligible for non-error root {@code :Float} representation
     * switching ({@code 64-bit IEEE-754 default} vs. {@code #size 32} vs. {@code #exact}).
     *
     * @param schemaType candidate schema type
     * @return {@code true} when {@code schemaType} is a healthy root {@code :Float} outside {@code #CONST}
     */
    public static boolean isEligibleRootFloatModeSwitchTarget(@Nullable SchemaType schemaType) {
        if (!isDirectPrimitiveFloatSchema(schemaType) || schemaType == null) {
            return false;
        }
        if (StvnMetaTemplateUtil.isInSecondaryRootSection(schemaType)
                || PsiTreeUtil.getParentOfType(schemaType, ConstantDefinition.class, false) != null) {
            return false;
        }
        MetadataMap metaMap = schemaType.getMetadataMap();
        if (metaMap == null) {
            return true;
        }
        if (PsiTreeUtil.hasErrorElements(metaMap)) {
            return false;
        }
        List<MetadataEntry> entries = metaMap.getMetadataEntryList();
        if (entries.isEmpty()) {
            return false;
        }
        int sizeCount = 0;
        int exactCount = 0;
        MetadataEntry singleSizeEntry = null;
        MetadataEntry singleExactEntry = null;
        for (MetadataEntry entry : entries) {
            if (isSizeEntry(entry)) {
                sizeCount++;
                singleSizeEntry = entry;
            }
            if (isExactEntry(entry)) {
                exactCount++;
                singleExactEntry = entry;
            }
        }
        if (sizeCount > 1 || exactCount > 1 || (sizeCount > 0 && exactCount > 0)) {
            return false;
        }
        if (singleSizeEntry != null) {
            BigInteger parsedSize = resolveFloatSizeArgument(singleSizeEntry);
            if (!SIZE_32.equals(parsedSize)) {
                return false;
            }
        }
        if (singleExactEntry != null) {
            if (singleExactEntry.getMetadataValue() != null
                    || PsiTreeUtil.findChildOfType(
                        singleExactEntry,
                        org.stvnadore.psi.StandaloneFacetIllegalArg.class
                    ) != null) {
                return false;
            }
        }
        return true;
    }

    /**
     * Builds {@code IntentionPreviewInfo.DIFF}-safe representation-switching actions for a valid
     * root {@code :Float} {@link SchemaType} (unadorned 64-bit default, {@code #size 32}, or {@code #exact}),
     * filtering out any target mode that would invalidate existing sibling bounds or {@code #maxSize}.
     *
     * @param schemaType target root {@code :Float} schema type
     * @return ordered array of representation-switching quick-fixes, or empty array when ineligible
     */
    public static LocalQuickFix @NotNull [] createRootFloatRepresentationSwitchFixes(@NotNull SchemaType schemaType) {
        if (!isEligibleRootFloatModeSwitchTarget(schemaType)) {
            return LocalQuickFix.EMPTY_ARRAY;
        }
        MetadataMap metaMap = schemaType.getMetadataMap();
        if (metaMap == null) {
            return new LocalQuickFix[]{
                new ConfigureRootFloatModeQuickFix(
                    schemaType,
                    StvnVocabulary.FACET_KW_SIZE,
                    StvnVocabulary.FACET_KW_SIZE + " 32",
                    "Configure as 32-bit IEEE-754 '" + StvnVocabulary.TYPE_FLOAT
                        + "' ('" + StvnVocabulary.FACET_KW_SIZE + " 32')",
                    "Configure " + StvnVocabulary.TYPE_FLOAT + " as 32-bit IEEE-754",
                    PriorityAction.Priority.HIGH
                ),
                new ConfigureRootFloatModeQuickFix(
                    schemaType,
                    StvnVocabulary.FACET_KW_EXACT,
                    StvnVocabulary.FACET_KW_EXACT,
                    "Configure as arbitrary-precision decimal '" + StvnVocabulary.TYPE_FLOAT
                        + "' ('" + StvnVocabulary.FACET_KW_EXACT + "')",
                    "Configure " + StvnVocabulary.TYPE_FLOAT + " as arbitrary-precision decimal",
                    PriorityAction.Priority.NORMAL
                )
            };
        }

        MetadataEntry sizeEntry = findFirstSizeEntry(metaMap);
        MetadataEntry exactEntry = findFirstExactEntry(metaMap);
        boolean hasContinuousOnlyBound = hasContinuousOnlyFloatBound(metaMap);
        boolean hasExactOnlyMax = hasExactOnlyMaxSize(metaMap);

        if (sizeEntry == null && exactEntry == null) {
            if (hasExactOnlyMax) {
                return LocalQuickFix.EMPTY_ARRAY;
            }
            List<LocalQuickFix> fixes = new ArrayList<>(2);
            fixes.add(new ConfigureRootFloatModeQuickFix(
                schemaType,
                StvnVocabulary.FACET_KW_SIZE,
                StvnVocabulary.FACET_KW_SIZE + " 32",
                "Configure as 32-bit IEEE-754 '" + StvnVocabulary.TYPE_FLOAT
                    + "' ('" + StvnVocabulary.FACET_KW_SIZE + " 32')",
                "Configure " + StvnVocabulary.TYPE_FLOAT + " as 32-bit IEEE-754",
                PriorityAction.Priority.HIGH
            ));
            if (!hasContinuousOnlyBound) {
                fixes.add(new ConfigureRootFloatModeQuickFix(
                    schemaType,
                    StvnVocabulary.FACET_KW_EXACT,
                    StvnVocabulary.FACET_KW_EXACT,
                    "Configure as arbitrary-precision decimal '" + StvnVocabulary.TYPE_FLOAT
                        + "' ('" + StvnVocabulary.FACET_KW_EXACT + "')",
                    "Configure " + StvnVocabulary.TYPE_FLOAT + " as arbitrary-precision decimal",
                    PriorityAction.Priority.NORMAL
                ));
            }
            return fixes.toArray(LocalQuickFix.EMPTY_ARRAY);
        }

        if (sizeEntry != null && exactEntry == null) {
            if (hasExactOnlyMax) {
                return LocalQuickFix.EMPTY_ARRAY;
            }
            String sizeSnippet = sizeEntry.getText().trim();
            List<LocalQuickFix> fixes = new ArrayList<>(2);
            fixes.add(new UseDefault64BitFloatQuickFix(sizeEntry, sizeSnippet, true));
            if (!hasContinuousOnlyBound) {
                fixes.add(new ReplaceFloatSizeWithExactQuickFix(sizeEntry, sizeSnippet, true));
            }
            return fixes.toArray(LocalQuickFix.EMPTY_ARRAY);
        }

        if (exactEntry != null && sizeEntry == null) {
            if (hasExactOnlyMax) {
                return LocalQuickFix.EMPTY_ARRAY;
            }
            String exactSnippet = exactEntry.getText().trim();
            return new LocalQuickFix[]{
                new UseDefault64BitFloatQuickFix(exactEntry, exactSnippet, true),
                new ReplaceExactWithFloatSize32QuickFix(exactEntry, exactSnippet)
            };
        }

        return LocalQuickFix.EMPTY_ARRAY;
    }

    private static boolean isCaretWithinEnclosingSchema(@Nullable Editor editor, @NotNull PsiElement startElement) {
        if (editor == null) {
            return true;
        }
        SchemaType enclosingSchema = startElement instanceof SchemaType st
            ? st
            : PsiTreeUtil.getParentOfType(startElement, SchemaType.class, false);
        return enclosingSchema != null && enclosingSchema.getTextRange().containsOffset(editor.getCaretModel().getOffset());
    }

    private static void deleteEmptyMetadataMapFromDocument(@NotNull Document doc, @NotNull MetadataMap map) {
        int mapStart = map.getTextRange().getStartOffset();
        int mapEnd = map.getTextRange().getEndOffset();
        CharSequence seq = doc.getCharsSequence();
        int lineNum = doc.getLineNumber(mapStart);
        int lineStart = doc.getLineStartOffset(lineNum);
        int lineEnd = doc.getLineEndOffset(lineNum);
        String prefix = seq.subSequence(lineStart, mapStart).toString();
        String suffix = seq.subSequence(mapEnd, lineEnd).toString();
        int delStart = mapStart;
        int delEnd = mapEnd;
        if (prefix.isBlank() && suffix.isBlank()) {
            if (lineEnd + 1 < seq.length() && seq.charAt(lineEnd) == '\r' && seq.charAt(lineEnd + 1) == '\n') {
                delStart = lineStart;
                delEnd = lineEnd + 2;
            } else if (lineEnd < seq.length() && seq.charAt(lineEnd) == '\n') {
                delStart = lineStart;
                delEnd = lineEnd + 1;
            } else if (delStart > 0 && seq.charAt(delStart - 1) == ' ') {
                delStart--;
            }
        } else if (delStart > 0 && seq.charAt(delStart - 1) == ' ' && delEnd < seq.length() && seq.charAt(delEnd) == ' ') {
            delStart--;
        } else if (delEnd < seq.length() && seq.charAt(delEnd) == ' ') {
            delEnd++;
        } else if (delStart > 0 && seq.charAt(delStart - 1) == ' ') {
            delStart--;
        }
        doc.deleteString(delStart, delEnd);
    }

    private static final class ChangeFloatSizeTo32QuickFix extends LocalQuickFixAndIntentionActionOnPsiElement
            implements PriorityAction {
        @SafeFieldForPreview
        private final String sizeSnippet;

        ChangeFloatSizeTo32QuickFix(@NotNull MetadataEntry sizeEntry, String sizeSnippet) {
            super(sizeEntry);
            this.sizeSnippet = sizeSnippet;
        }

        @Override
        public @Nls @NotNull String getText() {
            return "Change '" + sizeSnippet + "' to '" + StvnVocabulary.FACET_KW_SIZE + " 32'";
        }

        @Override
        public @Nls @NotNull String getFamilyName() {
            return "Change continuous " + StvnVocabulary.TYPE_FLOAT + " " + StvnVocabulary.FACET_KW_SIZE + " to 32";
        }

        @Override
        public @NotNull Priority getPriority() {
            return Priority.HIGH;
        }

        @Override
        public void invoke(
                @NotNull Project project,
                @NotNull PsiFile file,
                @Nullable Editor editor,
                @NotNull PsiElement startElement,
                @NotNull PsiElement endElement
        ) {
            MetadataMap map = startElement instanceof MetadataMap mm
                ? mm
                : PsiTreeUtil.getParentOfType(startElement, MetadataMap.class, false);
            Document doc = file.getViewProvider().getDocument();
            if (map == null || doc == null) {
                return;
            }
            StvnMetadataFacetInsertionUtil.insertOrReplaceSingleFacet(
                doc,
                map,
                StvnVocabulary.FACET_KW_SIZE,
                StvnVocabulary.FACET_KW_SIZE + " 32"
            );
            PsiDocumentManager.getInstance(project).commitDocument(doc);
        }

        @Override
        public boolean equals(@Nullable Object obj) {
            if (this == obj) {
                return true;
            }
            if (!(obj instanceof ChangeFloatSizeTo32QuickFix other)) {
                return false;
            }
            return Objects.equals(getStartElement(), other.getStartElement())
                && Objects.equals(sizeSnippet, other.sizeSnippet);
        }

        @Override
        public int hashCode() {
            return Objects.hash(getStartElement(), sizeSnippet);
        }
    }

    private static final class UseDefault64BitFloatQuickFix extends LocalQuickFixAndIntentionActionOnPsiElement
            implements PriorityAction {
        @SafeFieldForPreview
        private final String sizeSnippet;
        @SafeFieldForPreview
        private final boolean caretScoped;

        UseDefault64BitFloatQuickFix(@NotNull MetadataEntry sizeEntry, String sizeSnippet) {
            this(sizeEntry, sizeSnippet, false);
        }

        UseDefault64BitFloatQuickFix(@NotNull MetadataEntry sizeEntry, String sizeSnippet, boolean caretScoped) {
            super(sizeEntry);
            this.sizeSnippet = sizeSnippet;
            this.caretScoped = caretScoped;
        }

        @Override
        public boolean isAvailable(
                @NotNull Project project,
                @NotNull PsiFile file,
                @Nullable Editor editor,
                @NotNull PsiElement startElement,
                @NotNull PsiElement endElement
        ) {
            return startElement.isValid() && (!caretScoped || isCaretWithinEnclosingSchema(editor, startElement));
        }

        @Override
        public @Nls @NotNull String getText() {
            return "Use default 64-bit '" + StvnVocabulary.TYPE_FLOAT + "' (remove '" + sizeSnippet + "')";
        }

        @Override
        public @Nls @NotNull String getFamilyName() {
            return "Use default 64-bit " + StvnVocabulary.TYPE_FLOAT;
        }

        @Override
        public @NotNull Priority getPriority() {
            return Priority.HIGH;
        }

        @Override
        public void invoke(
                @NotNull Project project,
                @NotNull PsiFile file,
                @Nullable Editor editor,
                @NotNull PsiElement startElement,
                @NotNull PsiElement endElement
        ) {
            RemoveRedundantFacetQuickFix.executeRemoval(startElement);
        }

        @Override
        public boolean equals(@Nullable Object obj) {
            if (this == obj) {
                return true;
            }
            if (!(obj instanceof UseDefault64BitFloatQuickFix other)) {
                return false;
            }
            return caretScoped == other.caretScoped
                && Objects.equals(getStartElement(), other.getStartElement())
                && Objects.equals(sizeSnippet, other.sizeSnippet);
        }

        @Override
        public int hashCode() {
            return Objects.hash(getStartElement(), sizeSnippet, caretScoped);
        }
    }

    private static final class ReplaceFloatSizeWithExactQuickFix extends LocalQuickFixAndIntentionActionOnPsiElement
            implements PriorityAction {
        @SafeFieldForPreview
        private final String sizeSnippet;
        @SafeFieldForPreview
        private final boolean caretScoped;

        ReplaceFloatSizeWithExactQuickFix(@NotNull MetadataEntry sizeEntry, String sizeSnippet) {
            this(sizeEntry, sizeSnippet, false);
        }

        ReplaceFloatSizeWithExactQuickFix(@NotNull MetadataEntry sizeEntry, String sizeSnippet, boolean caretScoped) {
            super(sizeEntry);
            this.sizeSnippet = sizeSnippet;
            this.caretScoped = caretScoped;
        }

        @Override
        public boolean isAvailable(
                @NotNull Project project,
                @NotNull PsiFile file,
                @Nullable Editor editor,
                @NotNull PsiElement startElement,
                @NotNull PsiElement endElement
        ) {
            return startElement.isValid() && (!caretScoped || isCaretWithinEnclosingSchema(editor, startElement));
        }

        @Override
        public @Nls @NotNull String getText() {
            return "Replace '" + sizeSnippet + "' with '" + StvnVocabulary.FACET_KW_EXACT + "'";
        }

        @Override
        public @Nls @NotNull String getFamilyName() {
            return "Replace invalid " + StvnVocabulary.TYPE_FLOAT + " " + StvnVocabulary.FACET_KW_SIZE
                + " with " + StvnVocabulary.FACET_KW_EXACT;
        }

        @Override
        public @NotNull Priority getPriority() {
            return Priority.NORMAL;
        }

        @Override
        public void invoke(
                @NotNull Project project,
                @NotNull PsiFile file,
                @Nullable Editor editor,
                @NotNull PsiElement startElement,
                @NotNull PsiElement endElement
        ) {
            MetadataMap map = startElement instanceof MetadataMap mm
                ? mm
                : PsiTreeUtil.getParentOfType(startElement, MetadataMap.class, false);
            Document doc = file.getViewProvider().getDocument();
            if (map == null || doc == null) {
                return;
            }
            StvnMetadataFacetInsertionUtil.insertOrReplaceSingleFacetRemoving(
                doc,
                map,
                StvnVocabulary.FACET_KW_EXACT,
                StvnVocabulary.FACET_KW_EXACT,
                Set.of(StvnVocabulary.FACET_KW_SIZE)
            );
            PsiDocumentManager.getInstance(project).commitDocument(doc);
        }

        @Override
        public boolean equals(@Nullable Object obj) {
            if (this == obj) {
                return true;
            }
            if (!(obj instanceof ReplaceFloatSizeWithExactQuickFix other)) {
                return false;
            }
            return caretScoped == other.caretScoped
                && Objects.equals(getStartElement(), other.getStartElement())
                && Objects.equals(sizeSnippet, other.sizeSnippet);
        }

        @Override
        public int hashCode() {
            return Objects.hash(getStartElement(), sizeSnippet, caretScoped);
        }
    }

    private static final class RemoveConflictingFloatFacetQuickFix extends LocalQuickFixAndIntentionActionOnPsiElement
            implements PriorityAction {
        @SafeFieldForPreview
        private final String facetKeyword;
        @SafeFieldForPreview
        private final Priority priority;

        RemoveConflictingFloatFacetQuickFix(
                @NotNull MetadataEntry targetEntry,
                String facetKeyword,
                Priority priority
        ) {
            super(targetEntry);
            this.facetKeyword = facetKeyword;
            this.priority = priority;
        }

        @Override
        public @Nls @NotNull String getText() {
            return "Remove conflicting facet '" + facetKeyword + "'";
        }

        @Override
        public @Nls @NotNull String getFamilyName() {
            return "Remove conflicting facet";
        }

        @Override
        public @NotNull Priority getPriority() {
            return priority;
        }

        @Override
        public void invoke(
                @NotNull Project project,
                @NotNull PsiFile file,
                @Nullable Editor editor,
                @NotNull PsiElement startElement,
                @NotNull PsiElement endElement
        ) {
            RemoveRedundantFacetQuickFix.executeRemoval(startElement);
        }

        @Override
        public boolean equals(@Nullable Object obj) {
            if (this == obj) {
                return true;
            }
            if (!(obj instanceof RemoveConflictingFloatFacetQuickFix other)) {
                return false;
            }
            return Objects.equals(getStartElement(), other.getStartElement())
                && Objects.equals(facetKeyword, other.facetKeyword);
        }

        @Override
        public int hashCode() {
            return Objects.hash(getStartElement(), facetKeyword);
        }
    }

    private static final class UseDefault64BitFloatFromMutexQuickFix extends LocalQuickFixAndIntentionActionOnPsiElement
            implements PriorityAction {
        @SafeFieldForPreview
        private final String sizeSnippet;
        @SafeFieldForPreview
        private final Priority priority;

        UseDefault64BitFloatFromMutexQuickFix(
                @NotNull MetadataMap metaMap,
                String sizeSnippet,
                Priority priority
        ) {
            super(metaMap);
            this.sizeSnippet = sizeSnippet;
            this.priority = priority;
        }

        @Override
        public @Nls @NotNull String getText() {
            return "Use default 64-bit '" + StvnVocabulary.TYPE_FLOAT + "' (remove '"
                + StvnVocabulary.FACET_KW_EXACT + "' and '" + sizeSnippet + "')";
        }

        @Override
        public @Nls @NotNull String getFamilyName() {
            return "Use default 64-bit " + StvnVocabulary.TYPE_FLOAT;
        }

        @Override
        public @NotNull Priority getPriority() {
            return priority;
        }

        @Override
        public void invoke(
                @NotNull Project project,
                @NotNull PsiFile file,
                @Nullable Editor editor,
                @NotNull PsiElement startElement,
                @NotNull PsiElement endElement
        ) {
            MetadataMap map = startElement instanceof MetadataMap mm
                ? mm
                : PsiTreeUtil.getParentOfType(startElement, MetadataMap.class, false);
            if (map == null || !map.isValid()) {
                return;
            }
            List<MetadataEntry> toDelete = new ArrayList<>();
            for (MetadataEntry entry : map.getMetadataEntryList()) {
                if (isExactEntry(entry) || isSizeEntry(entry)) {
                    toDelete.add(entry);
                }
            }
            toDelete.sort(Comparator.comparingInt((MetadataEntry e) -> e.getTextRange().getStartOffset()).reversed());
            for (MetadataEntry entry : toDelete) {
                if (entry.isValid()) {
                    RemoveRedundantFacetQuickFix.executeRemoval(entry);
                }
            }
        }

        @Override
        public boolean equals(@Nullable Object obj) {
            if (this == obj) {
                return true;
            }
            if (!(obj instanceof UseDefault64BitFloatFromMutexQuickFix other)) {
                return false;
            }
            return Objects.equals(getStartElement(), other.getStartElement())
                && Objects.equals(sizeSnippet, other.sizeSnippet);
        }

        @Override
        public int hashCode() {
            return Objects.hash(getStartElement(), sizeSnippet);
        }
    }

    private static final class ReplaceMutexWithSize32QuickFix extends LocalQuickFixAndIntentionActionOnPsiElement
            implements PriorityAction {
        @SafeFieldForPreview
        private final Priority priority;

        ReplaceMutexWithSize32QuickFix(
                @NotNull MetadataMap metaMap,
                Priority priority
        ) {
            super(metaMap);
            this.priority = priority;
        }

        @Override
        public @Nls @NotNull String getText() {
            return "Replace with '" + StvnVocabulary.FACET_KW_SIZE + " 32' (remove '"
                + StvnVocabulary.FACET_KW_EXACT + "')";
        }

        @Override
        public @Nls @NotNull String getFamilyName() {
            return "Replace conflicting float facets with " + StvnVocabulary.FACET_KW_SIZE + " 32";
        }

        @Override
        public @NotNull Priority getPriority() {
            return priority;
        }

        @Override
        public void invoke(
                @NotNull Project project,
                @NotNull PsiFile file,
                @Nullable Editor editor,
                @NotNull PsiElement startElement,
                @NotNull PsiElement endElement
        ) {
            MetadataMap map = startElement instanceof MetadataMap mm
                ? mm
                : PsiTreeUtil.getParentOfType(startElement, MetadataMap.class, false);
            Document doc = file.getViewProvider().getDocument();
            if (map == null || doc == null) {
                return;
            }
            StvnMetadataFacetInsertionUtil.insertOrReplaceSingleFacetRemoving(
                doc,
                map,
                StvnVocabulary.FACET_KW_SIZE,
                StvnVocabulary.FACET_KW_SIZE + " 32",
                Set.of(StvnVocabulary.FACET_KW_EXACT)
            );
            PsiDocumentManager.getInstance(project).commitDocument(doc);
        }

        @Override
        public boolean equals(@Nullable Object obj) {
            if (this == obj) {
                return true;
            }
            if (!(obj instanceof ReplaceMutexWithSize32QuickFix other)) {
                return false;
            }
            return Objects.equals(getStartElement(), other.getStartElement());
        }

        @Override
        public int hashCode() {
            return Objects.hashCode(getStartElement());
        }
    }

    private static final class ConfigureEmptyMetadataFloatModeQuickFix
            extends LocalQuickFixAndIntentionActionOnPsiElement implements PriorityAction {
        @SafeFieldForPreview
        private final String facetEntryText;
        @SafeFieldForPreview
        private final String label;
        @SafeFieldForPreview
        private final String familyName;
        @SafeFieldForPreview
        private final Priority priority;

        ConfigureEmptyMetadataFloatModeQuickFix(
                @NotNull MetadataMap emptyMetaMap,
                String facetEntryText,
                String label,
                String familyName,
                Priority priority
        ) {
            super(emptyMetaMap);
            this.facetEntryText = facetEntryText;
            this.label = label;
            this.familyName = familyName;
            this.priority = priority;
        }

        @Override
        public @Nls @NotNull String getText() {
            return label;
        }

        @Override
        public @Nls @NotNull String getFamilyName() {
            return familyName;
        }

        @Override
        public @NotNull Priority getPriority() {
            return priority;
        }

        @Override
        public void invoke(
                @NotNull Project project,
                @NotNull PsiFile file,
                @Nullable Editor editor,
                @NotNull PsiElement startElement,
                @NotNull PsiElement endElement
        ) {
            MetadataMap map = startElement instanceof MetadataMap mm
                ? mm
                : PsiTreeUtil.getParentOfType(startElement, MetadataMap.class, false);
            Document doc = file.getViewProvider().getDocument();
            if (map == null || doc == null) {
                return;
            }
            doc.replaceString(
                map.getTextRange().getStartOffset(),
                map.getTextRange().getEndOffset(),
                "{ " + facetEntryText + " }"
            );
            PsiDocumentManager.getInstance(project).commitDocument(doc);
        }

        @Override
        public boolean equals(@Nullable Object obj) {
            if (this == obj) {
                return true;
            }
            if (!(obj instanceof ConfigureEmptyMetadataFloatModeQuickFix other)) {
                return false;
            }
            return Objects.equals(getStartElement(), other.getStartElement())
                && Objects.equals(facetEntryText, other.facetEntryText);
        }

        @Override
        public int hashCode() {
            return Objects.hash(getStartElement(), facetEntryText);
        }
    }

    private static final class RemoveEmptyMetadataBlockQuickFix
            extends LocalQuickFixAndIntentionActionOnPsiElement implements PriorityAction {
        @SafeFieldForPreview
        private final String label;
        @SafeFieldForPreview
        private final String familyName;
        @SafeFieldForPreview
        private final Priority priority;

        RemoveEmptyMetadataBlockQuickFix(
                @NotNull MetadataMap emptyMetaMap,
                String label,
                String familyName,
                Priority priority
        ) {
            super(emptyMetaMap);
            this.label = label;
            this.familyName = familyName;
            this.priority = priority;
        }

        @Override
        public @Nls @NotNull String getText() {
            return label;
        }

        @Override
        public @Nls @NotNull String getFamilyName() {
            return familyName;
        }

        @Override
        public @NotNull Priority getPriority() {
            return priority;
        }

        @Override
        public void invoke(
                @NotNull Project project,
                @NotNull PsiFile file,
                @Nullable Editor editor,
                @NotNull PsiElement startElement,
                @NotNull PsiElement endElement
        ) {
            MetadataMap map = startElement instanceof MetadataMap mm
                ? mm
                : PsiTreeUtil.getParentOfType(startElement, MetadataMap.class, false);
            Document doc = file.getViewProvider().getDocument();
            if (map == null || doc == null) {
                return;
            }
            deleteEmptyMetadataMapFromDocument(doc, map);
            PsiDocumentManager.getInstance(project).commitDocument(doc);
        }

        @Override
        public boolean equals(@Nullable Object obj) {
            if (this == obj) {
                return true;
            }
            if (!(obj instanceof RemoveEmptyMetadataBlockQuickFix other)) {
                return false;
            }
            return Objects.equals(getStartElement(), other.getStartElement())
                && Objects.equals(label, other.label);
        }

        @Override
        public int hashCode() {
            return Objects.hash(getStartElement(), label);
        }
    }

    private static final class ConfigureRootFloatModeQuickFix
            extends LocalQuickFixAndIntentionActionOnPsiElement implements PriorityAction {
        @SafeFieldForPreview
        private final String facetKeyword;
        @SafeFieldForPreview
        private final String fullEntryText;
        @SafeFieldForPreview
        private final String label;
        @SafeFieldForPreview
        private final String familyName;
        @SafeFieldForPreview
        private final Priority priority;

        ConfigureRootFloatModeQuickFix(
                @NotNull SchemaType schemaType,
                String facetKeyword,
                String fullEntryText,
                String label,
                String familyName,
                Priority priority
        ) {
            super(schemaType);
            this.facetKeyword = facetKeyword;
            this.fullEntryText = fullEntryText;
            this.label = label;
            this.familyName = familyName;
            this.priority = priority;
        }

        @Override
        public boolean isAvailable(
                @NotNull Project project,
                @NotNull PsiFile file,
                @Nullable Editor editor,
                @NotNull PsiElement startElement,
                @NotNull PsiElement endElement
        ) {
            return startElement.isValid() && isCaretWithinEnclosingSchema(editor, startElement);
        }

        @Override
        public @Nls @NotNull String getText() {
            return label;
        }

        @Override
        public @Nls @NotNull String getFamilyName() {
            return familyName;
        }

        @Override
        public @NotNull Priority getPriority() {
            return priority;
        }

        @Override
        public void invoke(
                @NotNull Project project,
                @NotNull PsiFile file,
                @Nullable Editor editor,
                @NotNull PsiElement startElement,
                @NotNull PsiElement endElement
        ) {
            SchemaType schema = startElement instanceof SchemaType st
                ? st
                : PsiTreeUtil.getParentOfType(startElement, SchemaType.class, false);
            Document doc = file.getViewProvider().getDocument();
            if (schema == null || doc == null) {
                return;
            }
            MetadataMap existingMap = schema.getMetadataMap();
            if (existingMap == null) {
                doc.insertString(schema.getTextRange().getStartOffset(), "{ " + fullEntryText + " } ");
            } else {
                StvnMetadataFacetInsertionUtil.insertOrReplaceSingleFacet(
                    doc,
                    existingMap,
                    facetKeyword,
                    fullEntryText
                );
            }
            PsiDocumentManager.getInstance(project).commitDocument(doc);
        }

        @Override
        public boolean equals(@Nullable Object obj) {
            if (this == obj) {
                return true;
            }
            if (!(obj instanceof ConfigureRootFloatModeQuickFix other)) {
                return false;
            }
            return Objects.equals(getStartElement(), other.getStartElement())
                && Objects.equals(fullEntryText, other.fullEntryText);
        }

        @Override
        public int hashCode() {
            return Objects.hash(getStartElement(), fullEntryText);
        }
    }

    private static final class ReplaceExactWithFloatSize32QuickFix
            extends LocalQuickFixAndIntentionActionOnPsiElement implements PriorityAction {
        @SafeFieldForPreview
        private final String exactSnippet;

        ReplaceExactWithFloatSize32QuickFix(@NotNull MetadataEntry exactEntry, String exactSnippet) {
            super(exactEntry);
            this.exactSnippet = exactSnippet;
        }

        @Override
        public boolean isAvailable(
                @NotNull Project project,
                @NotNull PsiFile file,
                @Nullable Editor editor,
                @NotNull PsiElement startElement,
                @NotNull PsiElement endElement
        ) {
            return startElement.isValid() && isCaretWithinEnclosingSchema(editor, startElement);
        }

        @Override
        public @Nls @NotNull String getText() {
            return "Replace '" + exactSnippet + "' with '" + StvnVocabulary.FACET_KW_SIZE + " 32'";
        }

        @Override
        public @Nls @NotNull String getFamilyName() {
            return "Replace " + StvnVocabulary.FACET_KW_EXACT + " with "
                + StvnVocabulary.FACET_KW_SIZE + " 32";
        }

        @Override
        public @NotNull Priority getPriority() {
            return Priority.NORMAL;
        }

        @Override
        public void invoke(
                @NotNull Project project,
                @NotNull PsiFile file,
                @Nullable Editor editor,
                @NotNull PsiElement startElement,
                @NotNull PsiElement endElement
        ) {
            MetadataMap map = startElement instanceof MetadataMap mm
                ? mm
                : PsiTreeUtil.getParentOfType(startElement, MetadataMap.class, false);
            Document doc = file.getViewProvider().getDocument();
            if (map == null || doc == null) {
                return;
            }
            StvnMetadataFacetInsertionUtil.insertOrReplaceSingleFacetRemoving(
                doc,
                map,
                StvnVocabulary.FACET_KW_SIZE,
                StvnVocabulary.FACET_KW_SIZE + " 32",
                Set.of(StvnVocabulary.FACET_KW_EXACT)
            );
            PsiDocumentManager.getInstance(project).commitDocument(doc);
        }

        @Override
        public boolean equals(@Nullable Object obj) {
            if (this == obj) {
                return true;
            }
            if (!(obj instanceof ReplaceExactWithFloatSize32QuickFix other)) {
                return false;
            }
            return Objects.equals(getStartElement(), other.getStartElement())
                && Objects.equals(exactSnippet, other.exactSnippet);
        }

        @Override
        public int hashCode() {
            return Objects.hash(getStartElement(), exactSnippet);
        }
    }
}
