package org.stvnadore.plugin.validation;

import com.intellij.codeInsight.intention.PriorityAction;
import com.intellij.codeInspection.LocalInspectionTool;
import com.intellij.codeInspection.LocalQuickFix;
import com.intellij.codeInspection.ProblemDescriptor;
import com.intellij.codeInspection.ProblemHighlightType;
import com.intellij.codeInspection.ProblemsHolder;
import com.intellij.lang.ASTNode;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiElementVisitor;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiWhiteSpace;
import com.intellij.psi.TokenType;
import com.intellij.psi.tree.TokenSet;
import com.intellij.psi.util.PsiTreeUtil;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jspecify.annotations.NullMarked;
import org.stvnadore.core.StvnVocabulary;
import org.stvnadore.plugin.psi.StvnElementFactory;
import org.stvnadore.plugin.psi.StvnPsiLiteralEvaluator;
import org.stvnadore.plugin.reference.StvnPreludeBridge;
import org.stvnadore.plugin.util.StvnMetaTemplateUtil;
import org.stvnadore.plugin.validation.quickfix.StvnConstantLaw2QuickFixSupport;
import org.stvnadore.plugin.validation.quickfix.StvnFloatFacetQuickFixProvider;
import org.stvnadore.plugin.validation.quickfix.StvnRemoveEmptyDirectiveStmtQuickFix;
import org.stvnadore.psi.*;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Validates STVN metadata facet compatibility and detects empty blocks in directives, definitions, and metadata.
 */
@NullMarked
public final class StvnMetadataFacetInspection extends LocalInspectionTool {

    private static final Pattern POSIX_META_ID_PATTERN = Pattern.compile("^[a-zA-Z0-9_-]{1,64}$");

    /**
     * Constructs a new StvnMetadataFacetInspection instance.
     */
    public StvnMetadataFacetInspection() {
    }

    private static final TokenSet NUMERIC_FACET_TOKENS = TokenSet.create(
        StvnTypes.KW_SIZE, StvnTypes.KW_UNSIGNED, StvnTypes.KW_EXACT
    );
    private static final TokenSet INTERVAL_FACET_TOKENS = TokenSet.create(
        StvnTypes.KW_MIN_INCL, StvnTypes.KW_MIN_EXCL, StvnTypes.KW_MAX_INCL, StvnTypes.KW_MAX_EXCL
    );
    private static final TokenSet STRING_ONLY_FACET_TOKENS = TokenSet.create(
        StvnTypes.KW_REGEX, StvnTypes.KW_PRESERVE_INDENT
    );
    private static final TokenSet MIN_SIZE_FACET_TOKENS = TokenSet.create(
        StvnTypes.KW_MIN_SIZE
    );
    private static final TokenSet MAX_SIZE_FACET_TOKENS = TokenSet.create(
        StvnTypes.KW_MAX_SIZE
    );
    private static final TokenSet TIME_EPOCH_SCALE_TOKENS = TokenSet.create(
        StvnTypes.KW_SCALE_S, StvnTypes.KW_SCALE_MS, StvnTypes.KW_SCALE_US, StvnTypes.KW_SCALE_NS
    );
    private static final TokenSet DATE_TIME_MODE_TOKENS = TokenSet.create(
        StvnTypes.KW_OFFSET, StvnTypes.KW_ZONED, StvnTypes.KW_AUDITED
    );
    private static final TokenSet MAP_FACET_TOKENS = TokenSet.create(
        StvnTypes.KW_INVERTIBLE
    );

    @Override
    public @NotNull String getShortName() {
        return "StvnMetadataFacet";
    }

    @Override
    public @NotNull String getDisplayName() {
        return "Metadata facet and block governance inspection";
    }

    @Override
    public @NotNull String getGroupDisplayName() {
        return "STVN";
    }

    @Override
    public boolean isEnabledByDefault() {
        return true;
    }

    @Override
    public @NotNull PsiElementVisitor buildVisitor(@NotNull ProblemsHolder holder, boolean isOnTheFly) {
        return new Visitor() {
            @Override
            public void visitMetaBlock(@NotNull MetaBlock block) {
                super.visitMetaBlock(block);
                if (StvnMetaTemplateUtil.isInSecondaryRootSection(block)) {
                    return;
                }
                var file = block.getContainingFile();
                if (file == null) {
                    return;
                }
                List<MetaElement> elements = block.getMetaElementList();
                if (elements.isEmpty()) {
                    if (PsiTreeUtil.hasErrorElements(block)) {
                        return;
                    }
                    String fileName = file.getName();
                    String expectedKind = StvnMetaTemplateUtil.resolveExpectedKind(fileName);
                    boolean metaMandatory = StvnMetaTemplateUtil.isMetaMandatory(fileName);
                    List<LocalQuickFix> fixes = new ArrayList<>();
                    fixes.add(new StvnMissingMetaInspection.InsertMissingMetaBlockQuickFix(expectedKind));
                    if (StvnMetaTemplateUtil.isMetaExtensionMandatory(fileName)) {
                        fixes.add(new StvnMissingMetaInspection.InsertMissingMetaKindFacetQuickFix(block, expectedKind));
                    }
                    if (!metaMandatory) {
                        fixes.add(new RemoveParentMetaEntryQuickFix());
                    }
                    String facetTuple = "(" + StvnVocabulary.FACET_KW_META_NAME + ", "
                        + StvnVocabulary.FACET_KW_META_DOMAIN + ", " + StvnVocabulary.FACET_KW_META_KIND + ")";
                    String emptyMetaMsg = metaMandatory
                        ? "Empty '" + StvnVocabulary.KEYWORD_META + " {}' section is prohibited; declare document identity facets "
                            + facetTuple
                        : "Empty '" + StvnVocabulary.KEYWORD_META + " {}' section is prohibited; omit '"
                            + StvnVocabulary.KEYWORD_META + "' or declare document identity facets " + facetTuple;
                    holder.registerProblem(
                        block,
                        StvnDiagnosticFormatter.formatPlugin(emptyMetaMsg, StvnDiagnosticCodes.ERR_EMPTY_META_BLOCK),
                        ProblemHighlightType.GENERIC_ERROR,
                        fixes.toArray(LocalQuickFix.EMPTY_ARRAY)
                    );
                    return;
                }

                Set<String> seenMetaFacets = new HashSet<>();
                for (MetaElement el : elements) {
                    MetaUnknownFacet unk = el.getMetaUnknownFacet();
                    if (unk != null) {
                        var vkw = unk.getValueKeyword();
                        String facetTag = vkw != null ? vkw.getText().trim() : unk.getText().trim();
                        if (StvnVocabulary.FACET_KW_META_NAME.equals(facetTag)
                                || StvnVocabulary.FACET_KW_META_DOMAIN.equals(facetTag)
                                || StvnVocabulary.FACET_KW_META_KIND.equals(facetTag)) {
                            seenMetaFacets.add(facetTag);
                        }
                        holder.registerProblem(
                            unk,
                            StvnDiagnosticFormatter.formatPlugin(
                                "Invalid metadata facet tag '" + facetTag + "' in '" + StvnVocabulary.KEYWORD_META + "' block",
                                StvnDiagnosticCodes.ERR_INVALID_METADATA_FACET
                            ),
                            ProblemHighlightType.GENERIC_ERROR,
                            StvnMetadataOrderInspection.appendReorderFixIfDisordered(
                                unk,
                                new RemoveElementQuickFix("Remove invalid metadata facet '" + facetTag + "'", "Remove invalid metadata facet")
                            )
                        );
                        continue;
                    }

                    MetaNameFacet nameFacet = el.getMetaNameFacet();
                    if (nameFacet != null) {
                        if (!seenMetaFacets.add(StvnVocabulary.FACET_KW_META_NAME)) {
                            holder.registerProblem(
                                nameFacet,
                                StvnDiagnosticFormatter.formatPlugin(
                                    "Duplicate metadata facet tag '" + StvnVocabulary.FACET_KW_META_NAME
                                        + "' declared in '" + StvnVocabulary.KEYWORD_META + "' block",
                                    StvnDiagnosticCodes.ERR_DUPLICATE_METADATA_FACET
                                ),
                                ProblemHighlightType.GENERIC_ERROR,
                                StvnMetadataOrderInspection.appendReorderFixIfDisordered(
                                    nameFacet,
                                    new RemoveElementQuickFix(
                                        "Remove duplicate metadata facet '" + StvnVocabulary.FACET_KW_META_NAME + "'",
                                        "Remove duplicate facet"
                                    )
                                )
                            );
                        }
                        validatePosixMetaIdentifier(nameFacet.getStringLiteral(), StvnVocabulary.FACET_KW_META_NAME, holder);
                        continue;
                    }

                    MetaDomainFacet domainFacet = el.getMetaDomainFacet();
                    if (domainFacet != null) {
                        if (!seenMetaFacets.add(StvnVocabulary.FACET_KW_META_DOMAIN)) {
                            holder.registerProblem(
                                domainFacet,
                                StvnDiagnosticFormatter.formatPlugin(
                                    "Duplicate metadata facet tag '" + StvnVocabulary.FACET_KW_META_DOMAIN
                                        + "' declared in '" + StvnVocabulary.KEYWORD_META + "' block",
                                    StvnDiagnosticCodes.ERR_DUPLICATE_METADATA_FACET
                                ),
                                ProblemHighlightType.GENERIC_ERROR,
                                StvnMetadataOrderInspection.appendReorderFixIfDisordered(
                                    domainFacet,
                                    new RemoveElementQuickFix(
                                        "Remove duplicate metadata facet '" + StvnVocabulary.FACET_KW_META_DOMAIN + "'",
                                        "Remove duplicate facet"
                                    )
                                )
                            );
                        }
                        validatePosixMetaIdentifier(domainFacet.getStringLiteral(), StvnVocabulary.FACET_KW_META_DOMAIN, holder);
                        continue;
                    }

                    MetaKindFacet kindFacet = el.getMetaKindFacet();
                    if (kindFacet != null) {
                        if (!seenMetaFacets.add(StvnVocabulary.FACET_KW_META_KIND)) {
                            holder.registerProblem(
                                kindFacet,
                                StvnDiagnosticFormatter.formatPlugin(
                                    "Duplicate metadata facet tag '" + StvnVocabulary.FACET_KW_META_KIND
                                        + "' declared in '" + StvnVocabulary.KEYWORD_META + "' block",
                                    StvnDiagnosticCodes.ERR_DUPLICATE_METADATA_FACET
                                ),
                                ProblemHighlightType.GENERIC_ERROR,
                                StvnMetadataOrderInspection.appendReorderFixIfDisordered(
                                    kindFacet,
                                    new RemoveElementQuickFix(
                                        "Remove duplicate metadata facet '" + StvnVocabulary.FACET_KW_META_KIND + "'",
                                        "Remove duplicate facet"
                                    )
                                )
                            );
                        }
                    }
                }
            }

            @Override
            public void visitDefsEntry(@NotNull DefsEntry defsEntry) {
                super.visitDefsEntry(defsEntry);
                if (StvnMetaTemplateUtil.isInSecondaryRootSection(defsEntry)) {
                    return;
                }
                if (!defsEntry.getDefsElementList().isEmpty()) {
                    return;
                }
                if (PsiTreeUtil.hasErrorElements(defsEntry)) {
                    return;
                }
                var lbraceNode = defsEntry.getNode().findChildByType(StvnTypes.LBRACE);
                var rbraceNode = defsEntry.getNode().findChildByType(StvnTypes.RBRACE);
                if (lbraceNode == null || rbraceNode == null) {
                    return;
                }
                int entryStart = defsEntry.getTextRange().getStartOffset();
                TextRange braceRange = new TextRange(
                    lbraceNode.getStartOffset() - entryStart,
                    rbraceNode.getTextRange().getEndOffset() - entryStart
                );
                var file = defsEntry.getContainingFile();
                boolean isSchemaDoc = isDefsSchemaDocument(file, defsEntry);
                String ext = file != null
                    ? StvnMetaTemplateUtil.resolveFileExtensionOrDefault(file.getName(), ".stvn_d")
                    : ".stvn_d";
                String msg = isSchemaDoc
                    ? "Empty '" + StvnVocabulary.KEYWORD_DEFS + " {}' section is prohibited; definitions schema ("
                        + ext + ") requires at least one type or constant definition"
                    : "Empty '" + StvnVocabulary.KEYWORD_DEFS + " {}' section is prohibited; omit '"
                        + StvnVocabulary.KEYWORD_DEFS + "' or declare at least one type or constant definition";
                LocalQuickFix primaryFix = isSchemaDoc
                    ? new InsertDefaultTypeDefinitionQuickFix()
                    : new RemoveElementQuickFix(
                        "Remove empty '" + StvnVocabulary.KEYWORD_DEFS + " {}' section",
                        "Remove empty '" + StvnVocabulary.KEYWORD_DEFS + " {}' section"
                    );
                holder.registerProblem(
                    defsEntry,
                    braceRange,
                    StvnDiagnosticFormatter.formatPlugin(msg, StvnDiagnosticCodes.ERR_EMPTY_DEFS_BLOCK),
                    primaryFix
                );
            }

            @Override
            public void visitTypeEntry(@NotNull TypeEntry typeEntry) {
                super.visitTypeEntry(typeEntry);
                if (StvnMetaTemplateUtil.isInSecondaryRootSection(typeEntry)) {
                    return;
                }
                if (typeEntry.getSchemaType() != null) {
                    return;
                }
                var metaMap = typeEntry.getMetadataMap();
                if (metaMap == null) {
                    return;
                }
                if (isGenuinelyEmptyConstraintBlock(metaMap)) {
                    holder.registerProblem(
                        metaMap,
                        StvnDiagnosticFormatter.formatPlugin(
                            "Empty metadata block is invalid; remove '{}' or specify valid facets",
                            StvnDiagnosticCodes.ERR_EMPTY_METADATA_BLOCK
                        ),
                        ProblemHighlightType.GENERIC_ERROR,
                        StvnFloatFacetQuickFixProvider.createGenericRemoveEmptyMetadataBlockQuickFix(metaMap, false)
                    );
                    return;
                }
                for (var entry : metaMap.getMetadataEntryList()) {
                    if (checkIncompleteTraitEntry(entry, holder) || checkInvalidTraitArgument(entry, holder)) {
                        continue;
                    }
                    if (entry.getMetadataDirective() != null) {
                        holder.registerProblem(
                            entry,
                            StvnDiagnosticFormatter.formatPlugin(
                                "Constraint violation (<" + StvnVocabulary.KEYWORD_TYPE + ">): directive facet '"
                                    + StvnVocabulary.FACET_KW_STRIP + "' is not permitted on type declarations; "
                                    + "directive facets are valid strictly in " + StvnVocabulary.KEYWORD_USE + " blocks",
                                StvnDiagnosticCodes.ERR_STRIP_ON_TYPE_DEF
                            ),
                            ProblemHighlightType.GENERIC_ERROR,
                            new RemoveElementQuickFix("Remove invalid directive facet")
                        );
                    } else if (entry.getMetadataUnknownEntry() != null) {
                        var kw = entry.getMetadataUnknownEntry().getValueKeyword();
                        String facetName = kw.getText().trim();
                        holder.registerProblem(
                            kw,
                            StvnDiagnosticFormatter.formatPlugin(
                                "Metadata violation (<" + StvnVocabulary.KEYWORD_TYPE
                                    + ">): Unrecognized constraint facet '" + facetName + "'",
                                StvnDiagnosticCodes.ERR_UNRECOGNIZED_METADATA_FACET
                            ),
                            ProblemHighlightType.GENERIC_ERROR,
                            new RemoveElementQuickFix("Remove unrecognized facet '" + facetName + "'", "Remove unrecognized facet")
                        );
                    }
                }
            }

            @Override
            public void visitMetadataMap(@NotNull MetadataMap metaMap) {
                super.visitMetadataMap(metaMap);
                if (StvnMetaTemplateUtil.isInSecondaryRootSection(metaMap)
                        || StvnConstantSchemaDisciplineUtil.isInsideLaw2ViolatingConstant(metaMap)) {
                    return;
                }
                String ownerLabel = resolveDuplicateFacetOwnerLabel(metaMap);
                Set<String> seenFacets = new HashSet<>();
                for (var entry : metaMap.getMetadataEntryList()) {
                    String facetName = extractFacetName(entry);
                    if (facetName == null || facetName.isEmpty()) continue;
                    String facetToken = facetName.startsWith(StvnVocabulary.SIGIL_VALUE)
                        ? facetName
                        : StvnVocabulary.SIGIL_VALUE + facetName;
                    if (!seenFacets.add(facetToken)) {
                        holder.registerProblem(
                            entry,
                            StvnDiagnosticFormatter.formatPlugin(
                                "Metadata violation (" + ownerLabel + "): Duplicate facet '" + facetToken
                                    + "' is prohibited; each facet may appear at most once per metadata block",
                                StvnDiagnosticCodes.ERR_DUPLICATE_METADATA_FACET
                            ),
                            ProblemHighlightType.GENERIC_ERROR,
                            StvnMetadataOrderInspection.appendReorderFixIfDisordered(
                                entry,
                                new RemoveElementQuickFix("Remove duplicate facet")
                            )
                        );
                    }
                }
            }

            @Override
            public void visitTypeDefinition(@NotNull TypeDefinition def) {
                super.visitTypeDefinition(def);
                if (StvnMetaTemplateUtil.isInSecondaryRootSection(def)) {
                    return;
                }
                var schemaType = def.getSchemaType();
                var metaMap = def.getMetadataMap();
                if (metaMap != null) {
                    for (var entry : metaMap.getMetadataEntryList()) {
                        checkIncompleteTraitEntry(entry, holder);
                    }
                    if (isGenuinelyEmptyConstraintBlock(metaMap)) {
                        registerEmptyConstraintBlockProblem(metaMap, schemaType, holder, isOnTheFly);
                        return;
                    } else if (schemaType != null) {
                        validateMetadataEntries(metaMap, schemaType, holder, isOnTheFly);
                    }
                }
                if (isOnTheFly && schemaType != null) {
                    LocalQuickFix[] modeFixes = StvnFloatFacetQuickFixProvider.createRootFloatRepresentationSwitchFixes(schemaType);
                    if (modeFixes.length > 0) {
                        holder.registerProblem(schemaType, "", ProblemHighlightType.INFORMATION, modeFixes);
                    }
                }
            }

            @Override
            public void visitSchemaType(@NotNull SchemaType schemaType) {
                super.visitSchemaType(schemaType);
                if (StvnMetaTemplateUtil.isInSecondaryRootSection(schemaType)
                        || StvnConstantSchemaDisciplineUtil.isInsideLaw2ViolatingConstant(schemaType)) {
                    return;
                }
                if (schemaType.getParent() instanceof ConstantDefinition
                        || schemaType.getParent() instanceof TypeDefinition) {
                    return; // Handled by visitConstantDefinition / visitTypeDefinition
                }
                var metaMap = schemaType.getMetadataMap();
                if (metaMap != null) {
                    for (var entry : metaMap.getMetadataEntryList()) {
                        checkIncompleteTraitEntry(entry, holder);
                    }
                    if (isGenuinelyEmptyConstraintBlock(metaMap)) {
                        registerEmptyConstraintBlockProblem(metaMap, schemaType, holder, isOnTheFly);
                        return;
                    } else {
                        validateMetadataEntries(metaMap, schemaType, holder, isOnTheFly);
                    }
                }
                if (isOnTheFly) {
                    LocalQuickFix[] modeFixes = StvnFloatFacetQuickFixProvider.createRootFloatRepresentationSwitchFixes(schemaType);
                    if (modeFixes.length > 0) {
                        holder.registerProblem(schemaType, "", ProblemHighlightType.INFORMATION, modeFixes);
                    }
                }
            }

            @Override
            public void visitConstantDefinition(@NotNull ConstantDefinition def) {
                if (StvnMetaTemplateUtil.isInSecondaryRootSection(def)) {
                    return;
                }
                var schemaType = def.getSchemaType();
                var metaMap = def.getMetadataMap();
                if (metaMap != null
                        && schemaType != null
                        && isGenuinelyEmptyConstraintBlock(metaMap)
                        && StvnConstantSchemaDisciplineUtil.isLaw2PermittedBaseIgnoringMetadata(schemaType)) {
                    holder.registerProblem(
                        metaMap,
                        StvnDiagnosticFormatter.formatPlugin(
                            "Empty type constraint block is invalid; remove '{}' or specify valid constraint facets",
                            StvnDiagnosticCodes.ERR_EMPTY_METADATA_BLOCK
                        ),
                        ProblemHighlightType.GENERIC_ERROR,
                        StvnFloatFacetQuickFixProvider.createGenericRemoveEmptyMetadataBlockQuickFix(metaMap, true)
                    );
                    return;
                }
                if (!StvnConstantSchemaDisciplineUtil.isGovernedLaw2Violation(def)) {
                    return;
                }
                var valKw = def.getValueKeyword();
                if (schemaType == null || valKw == null) {
                    return;
                }
                String displayName = valKw.getText().trim();
                String rawMsg = "Inline constant schema prohibited (" + displayName
                    + "): extract a named '" + StvnVocabulary.SIGIL_TYPIC + "Type' declaration in '"
                    + StvnVocabulary.KEYWORD_DEFS + "' or use unadorned '"
                    + StvnVocabulary.TYPE_BOOLEAN + "', '"
                    + StvnVocabulary.TYPE_INT + "', '"
                    + StvnVocabulary.TYPE_FLOAT + "', or '"
                    + StvnVocabulary.TYPE_STRING + "'";
                holder.registerProblem(
                    schemaType,
                    StvnDiagnosticFormatter.formatCore(rawMsg, StvnDiagnosticCodes.ERR_INLINE_CONST_SCHEMA_PROHIBITED),
                    ProblemHighlightType.GENERIC_ERROR,
                    StvnConstantLaw2QuickFixSupport.createLaw2QuickFixes(def)
                );
            }

            @Override
            public void visitUseElement(@NotNull UseElement element) {
                if (StvnMetaTemplateUtil.isInSecondaryRootSection(element)) {
                    return;
                }
                var optBlock = element.getUseOptionsBlock();
                if (optBlock != null) {
                    var options = optBlock.getUseOptionList();
                    if (options.isEmpty()) {
                        holder.registerProblem(
                            optBlock,
                            StvnDiagnosticFormatter.formatPlugin(
                                "Empty directive block in " + StvnVocabulary.KEYWORD_USE
                                    + " statement is invalid; specify {" + StvnVocabulary.FACET_KW_STRIP
                                    + "}, alias mappings, or remove '{}'",
                                StvnDiagnosticCodes.ERR_EMPTY_DIRECTIVE_BLOCK
                            ),
                            ProblemHighlightType.GENERIC_ERROR,
                            new RemoveElementQuickFix("Remove empty directive block")
                        );
                    } else {
                        for (int i = 0; i < options.size(); i++) {
                            var opt = options.get(i);
                            if (i >= 1) {
                                holder.registerProblem(
                                    opt,
                                    StvnDiagnosticFormatter.formatPlugin(
                                        "Duplicate metadata facet '" + StvnVocabulary.FACET_KW_STRIP
                                            + "' in " + StvnVocabulary.KEYWORD_USE + " options block",
                                        StvnDiagnosticCodes.ERR_DUPLICATE_METADATA_FACET
                                    ),
                                    ProblemHighlightType.GENERIC_ERROR,
                                    new RemoveElementQuickFix(
                                        "Remove duplicate '" + StvnVocabulary.FACET_KW_STRIP + "'",
                                        "Remove duplicate facet"
                                    )
                                );
                            }
                            var illegalArg = opt.getStandaloneFacetIllegalArg();
                            if (illegalArg != null) {
                                String argText = illegalArg.getText().trim();
                                holder.registerProblem(
                                    illegalArg,
                                    StvnDiagnosticFormatter.formatPlugin(
                                        "Metadata facet '" + StvnVocabulary.FACET_KW_STRIP
                                            + "' is a standalone flag and does not accept arguments; unexpected '"
                                            + argText + "'",
                                        StvnDiagnosticCodes.ERR_INVALID_METADATA_FACET
                                    ),
                                    ProblemHighlightType.GENERIC_ERROR,
                                    new RemoveElementQuickFix(
                                        "Remove unexpected argument '" + argText + "'",
                                        "Remove unexpected argument"
                                    )
                                );
                            }
                        }
                    }
                }
                var aliasBlock = element.getUseAliasBlock();
                if (aliasBlock != null && aliasBlock.getUseMapAliasList().isEmpty()) {
                    holder.registerProblem(
                        aliasBlock,
                        StvnDiagnosticFormatter.formatPlugin(
                            "Empty directive block in " + StvnVocabulary.KEYWORD_USE
                                + " statement is invalid; specify {" + StvnVocabulary.FACET_KW_STRIP
                                + "}, alias mappings, or remove '{}'",
                            StvnDiagnosticCodes.ERR_EMPTY_DIRECTIVE_BLOCK
                        ),
                        ProblemHighlightType.GENERIC_ERROR,
                        new RemoveElementQuickFix("Remove empty directive block")
                    );
                }
            }

            @Override
            public void visitUseStmt(@NotNull UseStmt stmt) {
                super.visitUseStmt(stmt);
                if (StvnMetaTemplateUtil.isInSecondaryRootSection(stmt)) {
                    return;
                }
                var file = stmt.getContainingFile();
                if (file != null && StvnPreludeBridge.isPreludeFile(file)) {
                    return;
                }
                if (PsiTreeUtil.getParentOfType(stmt, NestedPackageIllegal.class) != null) {
                    return;
                }
                if (!stmt.getUseElementList().isEmpty()) {
                    return;
                }
                TextRange bracketRange = findCleanEmptyBracketRange(stmt);
                if (bracketRange == null) {
                    return;
                }
                String emptyBrackets = StvnVocabulary.DELIM_OPEN_BRACKET + StvnVocabulary.DELIM_CLOSE_BRACKET;
                String emptyUseToken = StvnVocabulary.KEYWORD_USE + " " + emptyBrackets;
                String msg = "Empty directive '" + emptyUseToken
                    + "' is prohibited; specify at least one package target or remove '" + emptyUseToken + "'";
                holder.registerProblem(
                    stmt,
                    bracketRange,
                    StvnDiagnosticFormatter.formatCore(msg, StvnDiagnosticCodes.ERR_EMPTY_DIRECTIVE_BLOCK),
                    new StvnRemoveEmptyDirectiveStmtQuickFix(stmt, true)
                );
            }

            @Override
            public void visitIncludeStmt(@NotNull IncludeStmt stmt) {
                super.visitIncludeStmt(stmt);
                if (StvnMetaTemplateUtil.isInSecondaryRootSection(stmt)) {
                    return;
                }
                var file = stmt.getContainingFile();
                if (file != null && StvnPreludeBridge.isPreludeFile(file)) {
                    return;
                }
                if (!stmt.getIncludeElementList().isEmpty()) {
                    return;
                }
                TextRange bracketRange = findCleanEmptyBracketRange(stmt);
                if (bracketRange == null) {
                    return;
                }
                String emptyBrackets = StvnVocabulary.DELIM_OPEN_BRACKET + StvnVocabulary.DELIM_CLOSE_BRACKET;
                String emptyIncToken = StvnVocabulary.KEYWORD_INCLUDE + " " + emptyBrackets;
                String msg = "Empty directive '" + emptyIncToken
                    + "' is prohibited; specify at least one module path string literal or remove '" + emptyIncToken + "'";
                holder.registerProblem(
                    stmt,
                    bracketRange,
                    StvnDiagnosticFormatter.formatCore(msg, StvnDiagnosticCodes.ERR_EMPTY_DIRECTIVE_BLOCK),
                    new StvnRemoveEmptyDirectiveStmtQuickFix(stmt, false)
                );
            }
        };
    }

    private static @Nullable TextRange findCleanEmptyBracketRange(PsiElement stmt) {
        if (PsiTreeUtil.hasErrorElements(stmt)) {
            return null;
        }
        ASTNode stmtNode = stmt.getNode();
        if (stmtNode == null) {
            return null;
        }
        ASTNode lbrack = stmtNode.findChildByType(StvnTypes.LBRACK);
        ASTNode rbrack = stmtNode.findChildByType(StvnTypes.RBRACK);
        if (lbrack == null || rbrack == null || lbrack.getStartOffset() >= rbrack.getStartOffset()) {
            return null;
        }
        for (ASTNode cur = lbrack.getTreeNext(); cur != null && cur != rbrack; cur = cur.getTreeNext()) {
            var type = cur.getElementType();
            if (type != TokenType.WHITE_SPACE && type != StvnTypes.COMMENT) {
                return null;
            }
        }
        int stmtStart = stmt.getTextRange().getStartOffset();
        return new TextRange(
            lbrack.getStartOffset() - stmtStart,
            rbrack.getTextRange().getEndOffset() - stmtStart
        );
    }

    private void validateMetadataEntries(
            MetadataMap metaMap,
            SchemaType schemaType,
            ProblemsHolder holder,
            boolean isOnTheFly
    ) {
        // Validate directive facets (#strip) first, which are strictly prohibited on type declarations regardless of base type (Spec § 4.8.4)
        boolean seenStripDirective = false;
        for (var entry : metaMap.getMetadataEntryList()) {
            if (entry.getMetadataDirective() != null) {
                if (seenStripDirective) {
                    continue;
                }
                seenStripDirective = true;
                if (schemaType != null && schemaType.getParent() instanceof ConstantDefinition) {
                    continue; // Handled by visitConstantDefinition
                }
                holder.registerProblem(
                    entry,
                    StvnDiagnosticFormatter.formatPlugin(
                        "Directive facet '" + StvnVocabulary.FACET_KW_STRIP
                            + "' is not permitted on type declarations; directive facets are valid strictly in "
                            + StvnVocabulary.KEYWORD_USE + " blocks",
                        StvnDiagnosticCodes.ERR_STRIP_ON_TYPE_DEF
                    ),
                    ProblemHighlightType.GENERIC_ERROR,
                    StvnMetadataOrderInspection.appendReorderFixIfDisordered(
                        entry,
                        new RemoveElementQuickFix("Remove invalid facet '#strip'", "Remove invalid facet")
                    )
                );
            }
        }

        var baseType = schemaType != null ? StvnMetadataFacetAllowlist.resolveUnderlyingBaseType(schemaType, new HashSet<>()) : null;
        if (baseType == null) {
            return;
        }
        boolean isExactActive = StvnMetadataFacetAllowlist.isExactActive(metaMap, schemaType);
        boolean isNumeric = baseType.equals(StvnVocabulary.TYPE_INT) || baseType.equals(StvnVocabulary.TYPE_FLOAT);
        boolean isString = isStringType(baseType);
        boolean isTimeEpoch = StvnVocabulary.TYPE_TIME_EPOCH.equals(baseType);
        boolean isDateTime = StvnVocabulary.TYPE_DATE_TIME.equals(baseType);
        boolean isMap = isMapType(baseType);
        boolean isCollection = isCollectionType(baseType);
        boolean isEnum = isEnumConstructor(baseType);
        String ownerLabel = resolveOwnerLabel(metaMap, baseType);

        // Enforce :Float continuous #size bit-width (32 or 64) and #exact <-> #size mutual exclusivity
        if (StvnVocabulary.TYPE_FLOAT.equals(baseType)) {
            MetadataEntry firstExactEntry = StvnFloatFacetQuickFixProvider.findFirstExactEntry(metaMap);
            MetadataEntry firstSizeEntry = StvnFloatFacetQuickFixProvider.findFirstSizeEntry(metaMap);
            Set<MetadataEntry> emittedInvalidSizeEntries = new HashSet<>();

            if (StvnFloatFacetQuickFixProvider.isDirectPrimitiveFloatSchema(schemaType)) {
                boolean seenExactBeforeSize = false;
                boolean seenSize = false;
                for (var entry : metaMap.getMetadataEntryList()) {
                    if (StvnFloatFacetQuickFixProvider.isExactEntry(entry)) {
                        seenExactBeforeSize = true;
                    } else if (StvnFloatFacetQuickFixProvider.isSizeEntry(entry) && !seenSize) {
                        seenSize = true;
                        BigInteger sz = StvnFloatFacetQuickFixProvider.resolveFloatSizeArgument(entry);
                        if (!seenExactBeforeSize && StvnFloatFacetQuickFixProvider.isInvalidContinuousFloatSize(sz)) {
                            emittedInvalidSizeEntries.add(entry);
                            LocalQuickFix[] floatSizeFixes = firstExactEntry != null
                                ? StvnFloatFacetQuickFixProvider.buildExactAndSizeMutexFixes(metaMap, firstExactEntry, entry)
                                : StvnFloatFacetQuickFixProvider.buildStandaloneInvalidFloatSizeFixes(metaMap, entry);
                            holder.registerProblem(
                                entry,
                                StvnDiagnosticFormatter.formatPlugin(
                                    "Constraint violation (" + ownerLabel + "): continuous "
                                        + StvnVocabulary.TYPE_FLOAT + " " + StvnVocabulary.FACET_KW_SIZE
                                        + " must be 32 or 64, got " + sz,
                                    StvnDiagnosticCodes.ERR_FLOAT_INVALID_SIZE
                                ),
                                ProblemHighlightType.GENERIC_ERROR,
                                StvnMetadataOrderInspection.appendReorderFixIfDisordered(entry, floatSizeFixes)
                            );
                        }
                    }
                }
            }

            if (firstExactEntry != null && firstSizeEntry != null) {
                LocalQuickFix[] mutexFixes = StvnFloatFacetQuickFixProvider.buildExactAndSizeMutexFixes(
                    metaMap,
                    firstExactEntry,
                    firstSizeEntry
                );
                boolean seenSizeOrExact = false;
                boolean seenExact = false;
                boolean seenSize = false;
                for (var entry : metaMap.getMetadataEntryList()) {
                    boolean isExact = hasToken(entry, TokenSet.create(StvnTypes.KW_EXACT));
                    boolean isSize = hasToken(entry, TokenSet.create(StvnTypes.KW_SIZE));
                    if (!isExact && !isSize) {
                        continue;
                    }
                    if ((isExact && !seenExact) || (isSize && !seenSize)) {
                        if (isExact) {
                            seenExact = true;
                        }
                        if (isSize) {
                            seenSize = true;
                        }
                        if (seenSizeOrExact) {
                            String curKw = isSize ? StvnVocabulary.FACET_KW_SIZE : StvnVocabulary.FACET_KW_EXACT;
                            String peerKw = isSize ? StvnVocabulary.FACET_KW_EXACT : StvnVocabulary.FACET_KW_SIZE;
                            holder.registerProblem(
                                entry,
                                StvnDiagnosticFormatter.formatPlugin(
                                    "Constraint violation (" + ownerLabel + "): facet '" + curKw
                                        + "' is mutually exclusive with '" + peerKw + "'",
                                    StvnDiagnosticCodes.ERR_MUTUALLY_EXCLUSIVE
                                ),
                                ProblemHighlightType.GENERIC_ERROR,
                                StvnMetadataOrderInspection.appendReorderFixIfDisordered(entry, mutexFixes)
                            );
                        } else {
                            seenSizeOrExact = true;
                            if (isOnTheFly && !emittedInvalidSizeEntries.contains(entry) && mutexFixes.length > 0) {
                                holder.registerProblem(entry, "", ProblemHighlightType.INFORMATION, mutexFixes);
                            }
                        }
                    }
                }
            }
        }

        Set<String> seenValidatedFacets = new HashSet<>();
        for (var entry : metaMap.getMetadataEntryList()) {
            if ((entry.getMetadataTrait() != null && entry.getMetadataTrait().getMetadataValue() == null)
                    || (entry.getMetadataBool() != null && entry.getMetadataBool().getMetadataValue() == null)) {
                continue;
            }
            if (entry.getMetadataDirective() != null) {
                continue;
            }
            if (entry.getMetadataUnknownEntry() != null) {
                var unknownEntry = entry.getMetadataUnknownEntry();
                var kw = unknownEntry.getValueKeyword();
                String facetName = kw.getText().trim();
                holder.registerProblem(
                    kw,
                    StvnDiagnosticFormatter.formatPlugin(
                        "Metadata violation (" + ownerLabel + "): Unrecognized constraint facet '" + facetName + "'",
                        StvnDiagnosticCodes.ERR_UNRECOGNIZED_METADATA_FACET
                    ),
                    ProblemHighlightType.GENERIC_ERROR,
                    StvnMetadataOrderInspection.appendReorderFixIfDisordered(
                        entry,
                        new RemoveElementQuickFix("Remove unrecognized facet '" + facetName + "'", "Remove unrecognized facet")
                    )
                );
                continue;
            }

            String facetName = extractFacetName(entry);
            String kwTag = facetName != null
                ? (facetName.startsWith(StvnVocabulary.SIGIL_VALUE) ? facetName : StvnVocabulary.SIGIL_VALUE + facetName)
                : entry.getText().trim();
            if (facetName != null && !seenValidatedFacets.add(kwTag)) {
                continue;
            }

            // Target B Deconfliction: Yield to StvnStringCardinalityInspection on :String with #size
            if (isString && hasToken(entry, TokenSet.create(StvnTypes.KW_SIZE))) {
                if (StvnDiagnosticAnnotatorMapping.isInspectionActive(entry.getContainingFile(), "StvnStringCardinality")) {
                    continue;
                }
            }

            var inapplicableFix = new RemoveRedundantFacetQuickFix(entry, kwTag, "Remove inapplicable facet");
            LocalQuickFix[] inapplicableFixes = StvnMetadataOrderInspection.appendReorderFixIfDisordered(
                entry,
                inapplicableFix
            );

            // Temporal scale facets (#ns, #us, #ms, #s) strictly on :TimeEpoch
            if (hasToken(entry, TIME_EPOCH_SCALE_TOKENS) && !isTimeEpoch) {
                holder.registerProblem(
                    entry,
                    StvnDiagnosticFormatter.formatPlugin(
                        "Facet is not permitted on " + baseType + ": facet '" + kwTag + "' is not permitted on " + baseType + "; temporal scale facets [#ns, #us, #ms, #s] apply only to :TimeEpoch",
                        StvnDiagnosticCodes.ERR_INVALID_METADATA_FACET
                    ),
                    ProblemHighlightType.GENERIC_ERROR,
                    inapplicableFixes
                );
                continue;
            }
            // Temporal mode facets (#offset, #zoned, #audited) strictly on :DateTime
            if (hasToken(entry, DATE_TIME_MODE_TOKENS) && !isDateTime) {
                holder.registerProblem(
                    entry,
                    StvnDiagnosticFormatter.formatPlugin(
                        "Facet is not permitted on " + baseType + ": facet '" + kwTag + "' is not permitted on " + baseType + "; temporal mode facets [#offset, #zoned, #audited] apply only to :DateTime",
                        StvnDiagnosticCodes.ERR_INVALID_METADATA_FACET
                    ),
                    ProblemHighlightType.GENERIC_ERROR,
                    inapplicableFixes
                );
                continue;
            }
            if (hasToken(entry, INTERVAL_FACET_TOKENS) && !isNumeric && !isTimeEpoch && !isDateTime && !isString) {
                holder.registerProblem(
                    entry,
                    StvnDiagnosticFormatter.formatPlugin(
                        "Facet is not permitted on " + baseType + "; permitted facets for numeric, temporal, and string types: [#minIncl, #maxIncl, #minExcl, #maxExcl]",
                        StvnDiagnosticCodes.ERR_INVALID_METADATA_FACET
                    ),
                    ProblemHighlightType.GENERIC_ERROR,
                    inapplicableFixes
                );
            } else if (hasToken(entry, NUMERIC_FACET_TOKENS) && !isNumeric) {
                holder.registerProblem(
                    entry,
                    StvnDiagnosticFormatter.formatPlugin(
                        "Facet is not permitted on " + baseType + "; permitted facets for numeric types: [#equatable, #comparable, #size, #unsigned, #exact]",
                        StvnDiagnosticCodes.ERR_INVALID_METADATA_FACET
                    ),
                    ProblemHighlightType.GENERIC_ERROR,
                    inapplicableFixes
                );
            } else if (hasToken(entry, TokenSet.create(StvnTypes.KW_UNSIGNED)) && !StvnVocabulary.TYPE_INT.equals(baseType)) {
                var fixes = buildInvalidFacetQuickFixes(
                    inapplicableFix,
                    schemaType,
                    StvnVocabulary.TYPE_FLOAT.equals(baseType) ? StvnVocabulary.TYPE_INT : null
                );
                holder.registerProblem(
                    entry,
                    StvnDiagnosticFormatter.formatPlugin(
                        "Facet is not permitted on " + baseType + ": facet '" + kwTag + "' is only applicable to " + StvnVocabulary.TYPE_INT + ", not " + baseType,
                        StvnDiagnosticCodes.ERR_INVALID_METADATA_FACET
                    ),
                    ProblemHighlightType.GENERIC_ERROR,
                    StvnMetadataOrderInspection.appendReorderFixIfDisordered(entry, fixes)
                );
            } else if (hasToken(entry, TokenSet.create(StvnTypes.KW_EXACT)) && !StvnVocabulary.TYPE_FLOAT.equals(baseType)) {
                var fixes = buildInvalidFacetQuickFixes(
                    inapplicableFix,
                    schemaType,
                    StvnVocabulary.TYPE_INT.equals(baseType) ? StvnVocabulary.TYPE_FLOAT : null
                );
                holder.registerProblem(
                    entry,
                    StvnDiagnosticFormatter.formatPlugin(
                        "Facet is not permitted on " + baseType + ": facet '" + kwTag + "' is only applicable to " + StvnVocabulary.TYPE_FLOAT + ", not " + baseType,
                        StvnDiagnosticCodes.ERR_INVALID_METADATA_FACET
                    ),
                    ProblemHighlightType.GENERIC_ERROR,
                    StvnMetadataOrderInspection.appendReorderFixIfDisordered(entry, fixes)
                );
            } else if (hasToken(entry, STRING_ONLY_FACET_TOKENS) && !isString) {
                holder.registerProblem(
                    entry,
                    StvnDiagnosticFormatter.formatPlugin(
                        "Facet is not permitted on " + baseType + "; permitted facets for string types: [#equatable, #comparable, #regex, #minSize, #maxSize, #preserveIndent]",
                        StvnDiagnosticCodes.ERR_INVALID_METADATA_FACET
                    ),
                    ProblemHighlightType.GENERIC_ERROR,
                    inapplicableFixes
                );
            } else if (hasToken(entry, MIN_SIZE_FACET_TOKENS) && !isString && !isCollection) {
                var cleanBase = StvnMetadataFacetAllowlist.extractCleanBaseType(baseType);
                holder.registerProblem(
                    entry,
                    StvnDiagnosticFormatter.formatPlugin(
                        "Facet '" + kwTag + "' is not permitted on " + baseType + "; '" + kwTag + "' applies only to "
                            + StvnVocabulary.TYPE_STRING + ", " + StvnVocabulary.TYPE_SEQ + ", "
                            + StvnVocabulary.TYPE_SET + ", and " + StvnVocabulary.TYPE_MAP
                            + " (permitted facets on " + cleanBase + ": "
                            + StvnMetadataFacetAllowlist.getPermittedFacetsForType(cleanBase, false) + ")",
                        StvnDiagnosticCodes.ERR_INVALID_METADATA_FACET
                    ),
                    ProblemHighlightType.GENERIC_ERROR,
                    inapplicableFixes
                );
            } else if (hasToken(entry, MAX_SIZE_FACET_TOKENS)) {
                boolean isFloat = StvnVocabulary.TYPE_FLOAT.equals(baseType);
                if (isFloat) {
                    if (isExactActive) {
                        // When #exact is active, #maxSize is permitted (precision narrowing/widening)
                        continue;
                    }
                    holder.registerProblem(
                        entry,
                        StvnDiagnosticFormatter.formatPlugin(
                            "Facet is not permitted on :Float: facet '#maxSize' is prohibited on continuous ':Float'; declare '#exact' or use value interval bounds",
                            StvnDiagnosticCodes.ERR_INVALID_METADATA_FACET
                        ),
                        ProblemHighlightType.GENERIC_ERROR,
                        inapplicableFixes
                    );
                    continue;
                }
                if (!isString && !isCollection) {
                    var cleanBase = StvnMetadataFacetAllowlist.extractCleanBaseType(baseType);
                    holder.registerProblem(
                        entry,
                        StvnDiagnosticFormatter.formatPlugin(
                            "Facet '" + kwTag + "' is not permitted on " + baseType + "; '" + kwTag + "' applies only to "
                                + StvnVocabulary.TYPE_STRING + ", " + StvnVocabulary.TYPE_SEQ + ", "
                                + StvnVocabulary.TYPE_SET + ", and " + StvnVocabulary.TYPE_MAP
                                + " (permitted facets on " + cleanBase + ": "
                                + StvnMetadataFacetAllowlist.getPermittedFacetsForType(cleanBase, false) + ")",
                            StvnDiagnosticCodes.ERR_INVALID_METADATA_FACET
                        ),
                        ProblemHighlightType.GENERIC_ERROR,
                        inapplicableFixes
                    );
                }
            } else if (hasToken(entry, MAP_FACET_TOKENS) && !isMap) {
                holder.registerProblem(
                    entry,
                    StvnDiagnosticFormatter.formatPlugin(
                        "Facet is not permitted on " + baseType + "; permitted facets for map types: [#invertible]",
                        StvnDiagnosticCodes.ERR_INVALID_METADATA_FACET
                    ),
                    ProblemHighlightType.GENERIC_ERROR,
                    inapplicableFixes
                );
            } else if (entry.getMetadataFilter() != null && !isEnum) {
                if (schemaType != null && schemaType.getParent() instanceof ConstantDefinition) {
                    continue; // Handled by visitConstantDefinition
                }
                if (StvnDiagnosticAnnotatorMapping.isInspectionActive(holder.getFile(), "StvnEnumSubset")) {
                    continue; // Authoritatively governed by StvnEnumSubsetInspection without duplicate E008
                }
                holder.registerProblem(
                    entry,
                    StvnDiagnosticFormatter.formatPlugin(
                        "Filter facets are permitted strictly on nominal aliases of :Enum and enum subsets",
                        StvnDiagnosticCodes.ERR_INVALID_METADATA_FACET
                    ),
                    ProblemHighlightType.GENERIC_ERROR,
                    StvnMetadataOrderInspection.appendReorderFixIfDisordered(
                        entry,
                        StvnEnumSubsetInspection.createRemoveFilterFacetFix(entry, PriorityAction.Priority.HIGH)
                    )
                );
            } else {
                checkInvalidTraitArgument(entry, holder);
            }
        }
    }

    private static boolean checkIncompleteTraitEntry(MetadataEntry entry, ProblemsHolder holder) {
        var trait = entry.getMetadataTrait();
        if (trait != null && trait.getMetadataValue() == null) {
            if (hasRecoveredInvalidTraitToken(trait)) {
                return true;
            }
            var fixes = CompleteTraitFacetQuickFix.createFixes(trait);
            holder.registerProblem(
                trait,
                StvnDiagnosticFormatter.formatPlugin(
                    "Metadata facet '" + StvnVocabulary.FACET_KW_PRESERVE_INDENT
                        + "' requires an explicit boolean value ("
                        + StvnVocabulary.VAL_TRUE + " or " + StvnVocabulary.VAL_FALSE + ")",
                    StvnDiagnosticCodes.ERR_INCOMPLETE_TRAIT_FACET
                ),
                ProblemHighlightType.GENERIC_ERROR,
                fixes.toArray(LocalQuickFix.EMPTY_ARRAY)
            );
            return true;
        }

        var boolFacet = entry.getMetadataBool();
        if (boolFacet != null && boolFacet.getMetadataValue() == null) {
            if (hasRecoveredInvalidTraitToken(boolFacet)) {
                return true;
            }
            String kw = boolFacet.getNode().findChildByType(StvnTypes.KW_EQUATABLE) != null
                ? StvnVocabulary.FACET_KW_EQUATABLE
                : StvnVocabulary.FACET_KW_COMPARABLE;
            var fixes = CompleteTraitFacetQuickFix.createFixes(boolFacet);
            holder.registerProblem(
                boolFacet,
                StvnDiagnosticFormatter.formatPlugin(
                    "Metadata facet '" + kw + "' requires an explicit boolean value ("
                        + StvnVocabulary.VAL_TRUE + " or " + StvnVocabulary.VAL_FALSE + ")",
                    StvnDiagnosticCodes.ERR_INCOMPLETE_TRAIT_FACET
                ),
                ProblemHighlightType.GENERIC_ERROR,
                fixes.toArray(LocalQuickFix.EMPTY_ARRAY)
            );
            return true;
        }
        return false;
    }

    private static boolean hasRecoveredInvalidTraitToken(PsiElement traitOrBoolFacet) {
        PsiElement firstChild = traitOrBoolFacet.getFirstChild();
        int afterKeywordOffset = firstChild != null
            ? firstChild.getTextRange().getEndOffset()
            : traitOrBoolFacet.getTextRange().getStartOffset();
        for (PsiElement child = traitOrBoolFacet.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child.getTextRange().getEndOffset() <= afterKeywordOffset) {
                continue;
            }
            if (child instanceof com.intellij.psi.PsiWhiteSpace || child instanceof com.intellij.psi.PsiComment) {
                continue;
            }
            if (!child.getText().replace("\t", "").trim().isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private static boolean checkInvalidTraitArgument(MetadataEntry entry, ProblemsHolder holder) {
        var trait = entry.getMetadataTrait();
        if (trait != null && trait.getMetadataValue() != null) {
            var mv = trait.getMetadataValue();
            if (mv.getBooleanValue() == null && mv.getValueKeyword() == null
                    && (mv.getStringLiteral() == null
                        || mv.getStringLiteral().getNode().findChildByType(StvnTypes.MALFORMED_FENCE) == null)) {
                holder.registerProblem(
                    mv,
                    StvnDiagnosticFormatter.formatPlugin(
                        "Metadata facet '" + StvnVocabulary.FACET_KW_PRESERVE_INDENT
                            + "' requires an explicit boolean value ("
                            + StvnVocabulary.VAL_TRUE + " or " + StvnVocabulary.VAL_FALSE + ")",
                        StvnDiagnosticCodes.ERR_INVALID_METADATA_FACET
                    ),
                    ProblemHighlightType.GENERIC_ERROR
                );
                return true;
            }
        }
        var boolFacet = entry.getMetadataBool();
        if (boolFacet != null && boolFacet.getMetadataValue() != null) {
            var mv = boolFacet.getMetadataValue();
            if (mv.getBooleanValue() == null && mv.getValueKeyword() == null
                    && (mv.getStringLiteral() == null
                        || mv.getStringLiteral().getNode().findChildByType(StvnTypes.MALFORMED_FENCE) == null)) {
                String kw = boolFacet.getNode().findChildByType(StvnTypes.KW_EQUATABLE) != null
                    ? StvnVocabulary.FACET_KW_EQUATABLE
                    : StvnVocabulary.FACET_KW_COMPARABLE;
                holder.registerProblem(
                    mv,
                    StvnDiagnosticFormatter.formatPlugin(
                        "Metadata facet '" + kw + "' requires an explicit boolean value ("
                            + StvnVocabulary.VAL_TRUE + " or " + StvnVocabulary.VAL_FALSE + ")",
                        StvnDiagnosticCodes.ERR_INVALID_METADATA_FACET
                    ),
                    ProblemHighlightType.GENERIC_ERROR
                );
                return true;
            }
        }
        return false;
    }

    private static String resolveDuplicateFacetOwnerLabel(MetadataMap metaMap) {
        var typeDef = PsiTreeUtil.getParentOfType(metaMap, TypeDefinition.class);
        if (typeDef != null && typeDef.getTypeDefTarget() != null) {
            return typeDef.getTypeDefTarget().getText().trim();
        }
        var constDef = PsiTreeUtil.getParentOfType(metaMap, ConstantDefinition.class);
        if (constDef != null && constDef.getValueKeyword() != null) {
            return constDef.getValueKeyword().getText().trim();
        }
        if (PsiTreeUtil.getParentOfType(metaMap, TypeEntry.class) != null) {
            return "<" + StvnVocabulary.KEYWORD_TYPE + ">";
        }
        SchemaType enclosingSchema = PsiTreeUtil.getParentOfType(metaMap, SchemaType.class);
        String baseType = enclosingSchema != null
            ? StvnMetadataFacetAllowlist.resolveUnderlyingBaseType(enclosingSchema, new HashSet<>())
            : null;
        return baseType != null ? baseType : "<" + StvnVocabulary.KEYWORD_TYPE + ">";
    }

    private static String resolveOwnerLabel(MetadataMap metaMap, String fallbackBaseType) {
        var typeDef = PsiTreeUtil.getParentOfType(metaMap, TypeDefinition.class);
        if (typeDef != null && typeDef.getTypeKeyword() != null) {
            return typeDef.getTypeKeyword().getText().trim();
        }
        var constDef = PsiTreeUtil.getParentOfType(metaMap, ConstantDefinition.class);
        if (constDef != null && constDef.getValueKeyword() != null) {
            return constDef.getValueKeyword().getText().trim();
        }
        if (PsiTreeUtil.getParentOfType(metaMap, TypeEntry.class) != null) {
            return "<" + StvnVocabulary.KEYWORD_TYPE + ">";
        }
        return fallbackBaseType;
    }

    private static boolean hasToken(MetadataEntry entry, TokenSet tokenSet) {
        if (entry.getNode().findChildByType(tokenSet) != null) {
            return true;
        }
        var bare = entry.getMetadataBareFlag();
        if (bare != null && bare.getNode().findChildByType(tokenSet) != null) {
            return true;
        }
        var trait = entry.getMetadataTrait();
        if (trait != null && trait.getNode().findChildByType(tokenSet) != null) {
            return true;
        }
        var boolFacet = entry.getMetadataBool();
        return boolFacet != null && boolFacet.getNode().findChildByType(tokenSet) != null;
    }

    private static boolean isStringType(String baseType) {
        return baseType.equals(StvnVocabulary.TYPE_STRING)
            || isCanonicalPreludeStringType(baseType);
    }

    private static boolean isCanonicalPreludeStringType(String baseType) {
        return baseType.equals(":org/stvnadore/prelude/UuidLowerCase")
            || baseType.equals(":org/stvnadore/prelude/UuidMixedCase")
            || baseType.equals(":org/stvnadore/prelude/Uuid")
            || baseType.equals(":org/stvnadore/prelude/Ulid")
            || baseType.equals(":org/stvnadore/prelude/Sha256LowerCase")
            || baseType.equals(":org/stvnadore/prelude/Sha256MixedCase")
            || baseType.equals(":org/stvnadore/prelude/Sha256")
            || baseType.equals(":org/stvnadore/prelude/SemVer")
            || baseType.equals(":org/stvnadore/prelude/EmailLowerCase")
            || baseType.equals(":org/stvnadore/prelude/EmailMixedCase")
            || baseType.equals(":org/stvnadore/prelude/Email")
            || baseType.equals(":org/stvnadore/prelude/IPv4")
            || baseType.equals(":UuidLowerCase")
            || baseType.equals(":UuidMixedCase")
            || baseType.equals(":Uuid")
            || baseType.equals(":Ulid")
            || baseType.equals(":Sha256LowerCase")
            || baseType.equals(":Sha256MixedCase")
            || baseType.equals(":Sha256")
            || baseType.equals(":SemVer")
            || baseType.equals(":EmailLowerCase")
            || baseType.equals(":EmailMixedCase")
            || baseType.equals(":Email")
            || baseType.equals(":IPv4");
    }

    private static boolean isCollectionType(String baseType) {
        return isConstructorMatch(baseType, StvnVocabulary.TYPE_SEQ) || isConstructorMatch(baseType, StvnVocabulary.TYPE_SET) || isConstructorMatch(baseType, StvnVocabulary.TYPE_MAP);
    }

    private static boolean isMapType(String baseType) {
        return isConstructorMatch(baseType, StvnVocabulary.TYPE_MAP);
    }

    private static boolean isEnumConstructor(String baseType) {
        baseType = stripLeadingMetadata(baseType);
        if (baseType.equals(StvnVocabulary.TYPE_ENUM)) {
            return true;
        }
        if (baseType.startsWith(StvnVocabulary.TYPE_ENUM)) {
            char next = baseType.charAt(StvnVocabulary.TYPE_ENUM.length());
            return next == '[' || Character.isWhitespace(next);
        }
        return false;
    }

    private static boolean isConstructorMatch(String type, String constructor) {
        type = stripLeadingMetadata(type);
        if (type.equals(constructor)) {
            return true;
        }
        if (type.startsWith(constructor)) {
            char next = type.charAt(constructor.length());
            return next == '(' || Character.isWhitespace(next);
        }
        return false;
    }

    private static String stripLeadingMetadata(String type) {
        if (type == null || type.isEmpty()) {
            return "";
        }
        String trimmed = type.trim();
        if (trimmed.startsWith("{")) {
            int closeIdx = trimmed.indexOf('}');
            if (closeIdx >= 0 && closeIdx + 1 < trimmed.length()) {
                return trimmed.substring(closeIdx + 1).trim();
            }
        }
        return trimmed;
    }

    public static @Nullable String extractFacetName(MetadataEntry entry) {
        String text = entry.getText().trim();
        if (text.isEmpty()) return null;
        int end = text.length();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isWhitespace(c) || c == '[' || c == '{' || c == '(') {
                end = i;
                break;
            }
        }
        String token = text.substring(0, end);
        return token.startsWith(StvnVocabulary.SIGIL_VALUE) ? token.substring(1) : token;
    }

    private static boolean isGenuinelyEmptyConstraintBlock(@NotNull MetadataMap metaMap) {
        if (!metaMap.getMetadataEntryList().isEmpty()) {
            return false;
        }
        if (hasUnknownMetadataEntries(metaMap)) {
            return false;
        }
        return !hasNonWhitespaceNonCommentTokens(metaMap);
    }

    private static boolean hasUnknownMetadataEntries(@NotNull MetadataMap metaMap) {
        if (PsiTreeUtil.findChildOfType(metaMap, MetadataUnknownEntry.class) != null) {
            return true;
        }
        for (var entry : metaMap.getMetadataEntryList()) {
            if (entry.getMetadataUnknownEntry() != null) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasNonWhitespaceNonCommentTokens(@NotNull MetadataMap metaMap) {
        String text = metaMap.getText();
        if (text == null) {
            return false;
        }
        int openBrace = text.indexOf('{');
        if (openBrace == -1) {
            return false;
        }
        int closeBrace = text.lastIndexOf('}');
        String inner;
        if (closeBrace > openBrace) {
            inner = text.substring(openBrace + 1, closeBrace);
        } else {
            inner = text.substring(openBrace + 1);
        }
        String stripped = inner.replaceAll("(?m)//.*$", "");
        return !stripped.trim().isEmpty();
    }

    private static void validatePosixMetaIdentifier(
            @Nullable StringLiteral stringLit,
            @NotNull String facetKeyword,
            @NotNull ProblemsHolder holder
    ) {
        if (stringLit == null || stringLit.getNode().findChildByType(StvnTypes.MALFORMED_FENCE) != null) {
            return;
        }
        var decodedOpt = StvnPsiLiteralEvaluator.decodeStringLiteral(stringLit.getText(), true);
        if (decodedOpt.isEmpty()) {
            return;
        }
        String unquoted = decodedOpt.get();
        if (!POSIX_META_ID_PATTERN.matcher(unquoted).matches()) {
            holder.registerProblem(
                stringLit,
                StvnDiagnosticFormatter.formatPlugin(
                    "Metadata " + facetKeyword + " '" + unquoted
                        + "' does not match required atomic POSIX pattern ^[a-zA-Z0-9_-]{1,64}$",
                    StvnDiagnosticCodes.ERR_INVALID_METADATA_FACET
                ),
                ProblemHighlightType.GENERIC_ERROR,
                StvnMetadataOrderInspection.appendReorderFixIfDisordered(stringLit)
            );
        }
    }

    private static boolean isDefsSchemaDocument(@Nullable PsiFile file, @NotNull DefsEntry defsEntry) {
        if (file != null) {
            MetaEntry primaryMeta = PsiTreeUtil.findChildOfType(file, MetaEntry.class);
            var kindFacet = primaryMeta != null ? PsiTreeUtil.findChildOfType(primaryMeta, MetaKindFacet.class) : null;
            if (kindFacet != null && kindFacet.getMetaKindValue() != null) {
                String kindText = kindFacet.getMetaKindValue().getText().trim();
                return StvnVocabulary.KIND_KW_DEFS.equals(kindText)
                    || StvnVocabulary.KIND_KW_DEFS_INCLUDE.equals(kindText);
            }
            String name = file.getName();
            if (name.endsWith(".stvn_d") || name.endsWith(".stvn_di") || name.endsWith(".stvn_bd")) {
                return true;
            }
            if (name.endsWith(".stvn") || name.endsWith(".stvn_i") || name.endsWith(".stvn_b")) {
                return false;
            }
            return PsiTreeUtil.findChildOfType(file, BodyEntry.class) == null
                && PsiTreeUtil.findChildOfType(file, TypeEntry.class) == null;
        }
        return false;
    }

    private static final class RemoveParentMetaEntryQuickFix implements LocalQuickFix {
        @Override
        public @Nls @NotNull String getFamilyName() {
            return "Remove empty '" + StvnVocabulary.KEYWORD_META + " {}' section";
        }

        @Override
        public void applyFix(@NotNull Project project, @NotNull ProblemDescriptor descriptor) {
            PsiElement element = descriptor.getPsiElement();
            if (element == null || !element.isValid()) {
                return;
            }
            MetaEntry metaEntry = element instanceof MetaEntry me
                ? me
                : PsiTreeUtil.getParentOfType(element, MetaEntry.class, false);
            PsiElement toDelete = metaEntry != null ? metaEntry : element;
            var prev = toDelete.getPrevSibling();
            if (prev instanceof PsiWhiteSpace) {
                prev.delete();
            }
            toDelete.delete();
        }
    }

    private static final class InsertDefaultTypeDefinitionQuickFix implements LocalQuickFix {
        @Override
        public @Nls @NotNull String getFamilyName() {
            return "Insert sample type definition in " + StvnVocabulary.KEYWORD_DEFS;
        }

        @Override
        public void applyFix(@NotNull Project project, @NotNull ProblemDescriptor descriptor) {
            PsiElement element = descriptor.getPsiElement();
            if (element == null || !element.isValid()) {
                return;
            }
            DefsEntry defsEntry = element instanceof DefsEntry de
                ? de
                : PsiTreeUtil.getParentOfType(element, DefsEntry.class, false);
            if (defsEntry == null) {
                return;
            }
            var lbrace = defsEntry.getNode().findChildByType(StvnTypes.LBRACE);
            if (lbrace == null) {
                return;
            }
            PsiFile file = defsEntry.getContainingFile();
            if (file == null) {
                return;
            }
            Document doc = PsiDocumentManager.getInstance(project).getDocument(file);
            if (doc == null) {
                return;
            }
            int insertOffset = lbrace.getStartOffset() + 1;
            doc.insertString(
                insertOffset,
                "\n    " + StvnVocabulary.SIGIL_TYPIC + "SampleType " + StvnVocabulary.TYPE_INT + "\n  "
            );
            PsiDocumentManager.getInstance(project).commitDocument(doc);
            if (defsEntry.isValid()) {
                com.intellij.psi.codeStyle.CodeStyleManager.getInstance(project).reformat(defsEntry);
            }
        }
    }

    private static final class RemoveElementQuickFix implements LocalQuickFix {
        private final String name;
        private final String familyName;

        RemoveElementQuickFix(String familyName) {
            this(familyName, familyName);
        }

        RemoveElementQuickFix(String name, String familyName) {
            this.name = name;
            this.familyName = familyName;
        }

        @Override
        public @Nls @NotNull String getName() {
            return name;
        }

        @Override
        public @Nls @NotNull String getFamilyName() {
            return familyName;
        }

        @Override
        public void applyFix(@NotNull Project project, @NotNull ProblemDescriptor descriptor) {
            var element = descriptor.getPsiElement();
            if (element != null && element.isValid()) {
                var metaMap = PsiTreeUtil.getParentOfType(element, MetadataMap.class, false);
                var targetEntry = element instanceof MetadataEntry me ? me : PsiTreeUtil.getParentOfType(element, MetadataEntry.class, false);
                if (metaMap != null && targetEntry != null) {
                    var entries = metaMap.getMetadataEntryList();
                    if (entries.size() <= 1) {
                        var prev = metaMap.getPrevSibling();
                        if (prev instanceof PsiWhiteSpace) {
                            prev.delete();
                        }
                        metaMap.delete();
                        return;
                    }
                }
                var targetMetaElement = element instanceof MetaElement me
                    ? me
                    : PsiTreeUtil.getParentOfType(element, MetaElement.class, false);
                if (targetMetaElement != null) {
                    var enclosingMetaBlock = PsiTreeUtil.getParentOfType(targetMetaElement, MetaBlock.class, false);
                    if (enclosingMetaBlock != null) {
                        if (targetMetaElement.getMetaNameFacet() != null) {
                            long nameCount = enclosingMetaBlock.getMetaElementList().stream()
                                .filter(e -> e.getMetaNameFacet() != null
                                    || (e.getMetaUnknownFacet() != null
                                        && e.getMetaUnknownFacet().getValueKeyword() != null
                                        && StvnVocabulary.FACET_KW_META_NAME.equals(
                                            e.getMetaUnknownFacet().getValueKeyword().getText().trim()))).count();
                            if (nameCount <= 1) {
                                return;
                            }
                        } else if (targetMetaElement.getMetaKindFacet() != null) {
                            long kindCount = enclosingMetaBlock.getMetaElementList().stream()
                                .filter(e -> e.getMetaKindFacet() != null
                                    || (e.getMetaUnknownFacet() != null
                                        && e.getMetaUnknownFacet().getValueKeyword() != null
                                        && StvnVocabulary.FACET_KW_META_KIND.equals(
                                            e.getMetaUnknownFacet().getValueKeyword().getText().trim()))).count();
                            if (kindCount <= 1) {
                                return;
                            }
                        }
                    }
                }
                var toDelete = targetEntry != null
                    ? targetEntry
                    : (targetMetaElement != null ? targetMetaElement : element);
                var next = toDelete.getNextSibling();
                var prev = toDelete.getPrevSibling();
                if (next instanceof PsiWhiteSpace && !(prev instanceof PsiWhiteSpace)) {
                    next.delete();
                } else if (prev instanceof PsiWhiteSpace) {
                    if (!(toDelete instanceof MetadataEntry) || prev.getPrevSibling() instanceof MetadataEntry) {
                        prev.delete();
                    }
                }
                toDelete.delete();
            }
        }
    }

    private static void registerEmptyConstraintBlockProblem(
            @NotNull MetadataMap metaMap,
            @Nullable SchemaType schemaType,
            @NotNull ProblemsHolder holder,
            boolean isOnTheFly
    ) {
        LocalQuickFix[] floatFixes = StvnFloatFacetQuickFixProvider.createEmptyMetadataBlockFloatQuickFixes(
            metaMap,
            schemaType
        );
        LocalQuickFix[] fixes = floatFixes.length > 0
            ? floatFixes
            : new LocalQuickFix[]{
                StvnFloatFacetQuickFixProvider.createGenericRemoveEmptyMetadataBlockQuickFix(metaMap, true)
            };
        holder.registerProblem(
            metaMap,
            StvnDiagnosticFormatter.formatPlugin(
                "Empty type constraint block is invalid; remove '{}' or specify valid constraint facets",
                StvnDiagnosticCodes.ERR_EMPTY_METADATA_BLOCK
            ),
            ProblemHighlightType.GENERIC_ERROR,
            fixes
        );
        if (isOnTheFly
                && floatFixes.length > 0
                && schemaType != null
                && schemaType.getSchemaConstructor() != null
                && schemaType.getSchemaConstructor().getAtomicType() != null) {
            var atomicType = schemaType.getSchemaConstructor().getAtomicType();
            if (atomicType.getTextRange().getStartOffset() > metaMap.getTextRange().getEndOffset()) {
                holder.registerProblem(atomicType, "", ProblemHighlightType.INFORMATION, floatFixes);
            }
        }
    }

    private static LocalQuickFix[] buildInvalidFacetQuickFixes(
            LocalQuickFix removeFix,
            @Nullable SchemaType schemaType,
            @Nullable String suggestedBaseType
    ) {
        boolean canChangeBaseType = suggestedBaseType != null
            && schemaType != null
            && ((schemaType.getSchemaConstructor() != null && schemaType.getSchemaConstructor().getAtomicType() != null)
                || schemaType.getTypeKeyword() != null);
        if (canChangeBaseType) {
            return new LocalQuickFix[]{
                removeFix,
                new ChangeBaseTypeQuickFix(suggestedBaseType)
            };
        }
        return new LocalQuickFix[]{removeFix};
    }

    private static final class ChangeBaseTypeQuickFix implements LocalQuickFix {
        private final String targetBaseType;

        ChangeBaseTypeQuickFix(String targetBaseType) {
            this.targetBaseType = targetBaseType;
        }

        @Override
        public @Nls @NotNull String getName() {
            return "Change base type to '" + targetBaseType + "'";
        }

        @Override
        public @Nls @NotNull String getFamilyName() {
            return "Change STVN base type";
        }

        @Override
        public void applyFix(@NotNull Project project, @NotNull ProblemDescriptor descriptor) {
            var element = descriptor.getPsiElement();
            if (element == null || !element.isValid()) {
                return;
            }
            var schemaType = resolveEnclosingSchemaType(element);
            if (schemaType == null) {
                return;
            }
            var replacementSchema = StvnElementFactory.createSchemaType(project, targetBaseType);
            var replacementCtor = replacementSchema.getSchemaConstructor();
            if (schemaType.getSchemaConstructor() != null && replacementCtor != null) {
                schemaType.getSchemaConstructor().replace(replacementCtor);
            } else if (schemaType.getTypeKeyword() != null && replacementCtor != null) {
                schemaType.getTypeKeyword().replace(replacementCtor);
            }
        }

        private static @Nullable SchemaType resolveEnclosingSchemaType(PsiElement element) {
            var schemaType = PsiTreeUtil.getParentOfType(element, SchemaType.class, false);
            if (schemaType != null) {
                return schemaType;
            }
            var typeDef = PsiTreeUtil.getParentOfType(element, TypeDefinition.class, false);
            if (typeDef != null) {
                return typeDef.getSchemaType();
            }
            var constDef = PsiTreeUtil.getParentOfType(element, ConstantDefinition.class, false);
            return constDef != null ? constDef.getSchemaType() : null;
        }
    }
}
