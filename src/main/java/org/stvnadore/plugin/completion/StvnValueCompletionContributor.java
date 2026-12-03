package org.stvnadore.plugin.completion;

import com.intellij.codeInsight.completion.*;
import com.intellij.codeInsight.lookup.LookupElementBuilder;
import com.intellij.icons.AllIcons;
import com.intellij.patterns.PlatformPatterns;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.util.ProcessingContext;
import org.jetbrains.annotations.NotNull;
import org.jspecify.annotations.NullMarked;
import org.stvnadore.core.StvnVocabulary;
import org.stvnadore.plugin.StvnLanguage;
import org.stvnadore.plugin.documentation.StvnExemplarValueGenerator;
import org.stvnadore.plugin.psi.StvnPsiUtils;
import org.stvnadore.plugin.psi.StvnSchemaFormatter;
import org.stvnadore.plugin.reference.StvnTypeResolver;
import org.stvnadore.plugin.validation.quickfix.StvnPayloadValueQuickFixProvider;
import org.stvnadore.psi.MetaBlock;
import org.stvnadore.psi.MetadataFilter;
import org.stvnadore.psi.MetadataMap;
import org.stvnadore.psi.SchemaType;
import org.stvnadore.psi.TypeDefinition;
import org.stvnadore.psi.ValueKeyword;
import org.stvnadore.psi.VariantList;

import java.util.List;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Schema-directed code completion contributor pro-offering contextual values,
 * enumeration tags, boolean literals, sum variant constructors, matching constants,
 * and live dynamic temporal/prelude generators inside :body and :defs.
 */
@NullMarked
public final class StvnValueCompletionContributor extends CompletionContributor {

    /**
     * Constructs a new StvnValueCompletionContributor.
     */
    public StvnValueCompletionContributor() {
        extend(
            CompletionType.BASIC,
            PlatformPatterns.psiElement().withLanguage(StvnLanguage.INSTANCE),
            new CompletionProvider<>() {
                @Override
                protected void addCompletions(
                    @NotNull CompletionParameters parameters,
                    @NotNull ProcessingContext context,
                    @NotNull CompletionResultSet result
                ) {
                    var position = parameters.getPosition();
                    var file = parameters.getOriginalFile();
                    int offset = parameters.getOffset();

                    // Strict Token Boundary Guard:
                    // Suppress element N+1 lookahead suggestions if caret directly touches
                    // an existing completed value token without intervening whitespace
                    if (isLookaheadToNextElement(position, file, offset)) {
                        return;
                    }

                    // Enforce Prefix Sigil Discipline: Raw digits must not match '#'-prefixed tags
                    var disciplinedMatcher = new StvnSigilPrefixMatcher(result.getPrefixMatcher());
                    var targetResult = result.withPrefixMatcher(disciplinedMatcher);

                    // Check if caret is inside a filter facet list (#filterIncl / #filterExcl [ <caret> ])
                    if (populateFilterListCompletions(position, targetResult)) {
                        return;
                    }

                    // Check if caret is in the value argument slot of a metadata facet (#minIncl <caret>, #regex <caret>, etc.)
                    if (populateMetadataFacetValueCompletions(position, targetResult)) {
                        return;
                    }

                    // Suppress body value completions inside metadata map and root :meta declarations
                    var prevVisible = PsiTreeUtil.prevVisibleLeaf(position);
                    if (PsiTreeUtil.getParentOfType(position, MetadataMap.class) != null
                        || PsiTreeUtil.getParentOfType(position, MetaBlock.class) != null
                        || (prevVisible != null && !"}".equals(prevVisible.getText())
                            && PsiTreeUtil.getParentOfType(prevVisible, MetaBlock.class) != null)) {
                        return;
                    }

                    // 1. Resolve expected schema at caret offset
                    var expectedSchema = StvnTypeResolver.resolveExpectedSchemaAtCaret(position);
                    if (expectedSchema == null) {
                        return;
                    }

                    var precedingTags = StvnPsiUtils.findPrecedingTagsInExpression(position);
                    var isUntaggedSite = precedingTags.isEmpty();

                    // Apply branch narrowing based on preceding constructor tags
                    var targetSchema = StvnCompletionTypeResolver.resolveExpectedTypeAtCaret(position, expectedSchema);
                    if (targetSchema == null) {
                        return;
                    }

                    var resolvedNominal = StvnTypeResolver.resolveNominalSchema(targetSchema);
                    var schemaToInspect = resolvedNominal != null ? resolvedNominal : targetSchema;
                    var schemaText = StvnSchemaFormatter.formatSchema(schemaToInspect);
                    var typeLabel = StvnSchemaFormatter.formatSchema(targetSchema);

                    // 2. Enum Variant Suggestions (:Enum [ #A #B ... ])
                    populateEnumVariants(targetSchema, schemaToInspect, typeLabel, targetResult);

                    // 3. Boolean Literal Suggestions (:Boolean)
                    populateBooleanLiterals(schemaToInspect, typeLabel, targetResult);

                    // 4. Sum Variant Constructor Suggestions (:Option, :Either, :Union) for target level
                    populateSumConstructors(schemaToInspect, typeLabel, targetResult);

                    // 5. Recursive Inferred Sum Branch Payloads & Intermediate Constructors
                    if (isUntaggedSite) {
                        var pathways = StvnSumInferenceHelper.collectInferablePathways(schemaToInspect);
                        for (var pathway : pathways) {
                            var pathTargetSchema = pathway.targetSchema();
                            var pathResolved = StvnTypeResolver.resolveNominalSchema(pathTargetSchema);
                            var schemaToPopulate = pathResolved != null ? pathResolved : pathTargetSchema;
                            var cleanSchemaText = StvnSchemaFormatter.formatSchema(schemaToPopulate);
                            var label = pathway.displayLabel();

                            if (pathway.isSumType()) {
                                // Intermediate sum constructor pro-offering
                                populateSumConstructors(schemaToPopulate, label, targetResult);
                            } else {
                                // Terminal inferable leaf payload emission
                                populateEnumVariants(pathway.authoredSchema(), schemaToPopulate, label, targetResult);
                                populateBooleanLiterals(schemaToPopulate, label, targetResult);
                                populateMatchingConstants(position, pathway.authoredSchema(), label, targetResult);
                                populateDynamicGenerators(cleanSchemaText, label, targetResult);
                            }
                        }
                    }

                    // 6. Matching Defined Constants (#CONST in :defs / :include)
                    populateMatchingConstants(position, targetSchema, typeLabel, targetResult);

                    // 7. Dynamic Temporal & Prelude Generators
                    populateDynamicGenerators(schemaText, typeLabel, targetResult);
                }
            }
        );
    }

    private static boolean isLookaheadToNextElement(PsiElement position, PsiFile originalFile, int offset) {
        if (offset <= 0) {
            return false;
        }
        var text = originalFile.getText();
        if (offset > text.length()) {
            return false;
        }
        char prevChar = text.charAt(offset - 1);
        if (Character.isWhitespace(prevChar) || prevChar == '(' || prevChar == '[' || prevChar == '{' || prevChar == StvnVocabulary.SIGIL_VALUE.charAt(0)) {
            return false;
        }
        if (isVariantTagPrefixAt(text, offset)) {
            return false;
        }
        var origElem = originalFile.findElementAt(offset - 1);
        if (origElem == null) {
            return false;
        }
        var origVal = PsiTreeUtil.getParentOfType(origElem, org.stvnadore.psi.Value.class);
        if (origVal == null) {
            return false;
        }
        // If the completion dummy position starts at or after the caret offset, it represents
        // a subsequent token/element lookahead immediately touching the preceding completed value
        return position.getTextRange().getStartOffset() >= offset;
    }

    private static boolean isVariantTagPrefixAt(String text, int offset) {
        int idx = offset - 1;
        while (idx >= 0 && Character.isLetterOrDigit(text.charAt(idx))) {
            idx--;
        }
        return idx >= 0 && text.charAt(idx) == StvnVocabulary.SIGIL_VALUE.charAt(0);
    }

    private static boolean populateFilterListCompletions(PsiElement position, CompletionResultSet result) {
        var variantList = PsiTreeUtil.getParentOfType(position, VariantList.class);
        MetadataFilter filter = null;
        if (variantList != null) {
            filter = PsiTreeUtil.getParentOfType(variantList, MetadataFilter.class);
        } else {
            filter = PsiTreeUtil.getParentOfType(position, MetadataFilter.class);
            if (filter != null) {
                variantList = filter.getVariantList();
            }
        }
        if (filter == null) {
            return false;
        }

        var typeDef = PsiTreeUtil.getParentOfType(filter, TypeDefinition.class);
        if (typeDef == null || typeDef.getSchemaType() == null) {
            return false;
        }

        var parentSchema = typeDef.getSchemaType();
        var parentSubset = StvnTypeResolver.resolveEnumSubset(parentSchema);
        List<String> parentAllowed;
        List<String> rootVariants;

        if (parentSubset != null) {
            parentAllowed = parentSubset.allowedVariants();
            rootVariants = parentSubset.rootVariants();
        } else {
            var resolvedParent = StvnTypeResolver.resolveNominalSchema(parentSchema);
            if (resolvedParent == null || resolvedParent.getSchemaConstructor() == null ||
                resolvedParent.getSchemaConstructor().getSumType() == null ||
                resolvedParent.getSchemaConstructor().getSumType().getEnumDef() == null) {
                return false;
            }
            rootVariants = resolvedParent.getSchemaConstructor().getSumType().getEnumDef()
                .getValueKeywordList().stream().map(ValueKeyword::getText).toList();
            parentAllowed = rootVariants;
        }

        var alreadyDeclared = variantList != null
            ? variantList.getValueKeywordList().stream()
                .map(ValueKeyword::getText)
                .filter(t -> !t.equals(position.getText()))
                .collect(Collectors.toSet())
            : java.util.Collections.<String>emptySet();

        var candidates = parentAllowed.stream()
            .filter(v -> !alreadyDeclared.contains(v))
            .toList();

        var parentTypeName = StvnSchemaFormatter.formatCleanSchema(parentSchema);
        var prefix = result.getPrefixMatcher().getPrefix();
        var matcher = result.getPrefixMatcher();
        if (!prefix.isEmpty() && !prefix.startsWith(StvnVocabulary.SIGIL_VALUE)) {
            matcher = matcher.cloneWithPrefix(StvnVocabulary.SIGIL_VALUE + prefix);
        }
        var targetResult = result.withPrefixMatcher(matcher);

        for (var variant : candidates) {
            int rootIdx = rootVariants.indexOf(variant);
            var element = LookupElementBuilder.create(variant)
                .withIcon(AllIcons.Nodes.Enum)
                .withTailText(" (parent: " + parentTypeName + ")", true)
                .withTypeText(parentTypeName, true)
                .withBoldness(true)
                .withInsertHandler(StvnVariantTagInsertionHandler.NULLARY);
            targetResult.addElement(PrioritizedLookupElement.withPriority(element, 100.0 - (rootIdx >= 0 ? rootIdx : 0)));
        }
        return true;
    }

    private static void populateEnumVariants(
        SchemaType targetSchema,
        SchemaType schema,
        String typeLabel,
        CompletionResultSet result
    ) {
        var subset = StvnTypeResolver.resolveEnumSubset(targetSchema);
        if (subset != null) {
            var allowed = subset.allowedVariants();
            var rootVariants = subset.rootVariants();
            int total = allowed.size();
            for (int i = 0; i < total; i++) {
                var tagText = allowed.get(i);
                int rootIdx = rootVariants.indexOf(tagText);
                var variantInfo = " (" + (i + 1) + "/" + total + ")";
                var element = LookupElementBuilder.create(tagText)
                    .withIcon(AllIcons.Nodes.Enum)
                    .withTailText(variantInfo, true)
                    .withTypeText(typeLabel, true)
                    .withBoldness(true)
                    .withInsertHandler(StvnVariantTagInsertionHandler.NULLARY);

                result.addElement(PrioritizedLookupElement.withPriority(element, 100.0 - (rootIdx >= 0 ? rootIdx : i)));
            }
            return;
        }

        var constructor = schema.getSchemaConstructor();
        if (constructor == null || constructor.getSumType() == null) {
            return;
        }
        var enumDef = constructor.getSumType().getEnumDef();
        if (enumDef == null) {
            return;
        }

        var variants = enumDef.getValueKeywordList();
        int total = variants.size();
        for (int i = 0; i < total; i++) {
            var kw = variants.get(i);
            var tagText = kw.getText().trim();
            var variantInfo = " (" + (i + 1) + "/" + total + ")";
            var element = LookupElementBuilder.create(tagText)
                .withIcon(AllIcons.Nodes.Enum)
                .withTailText(variantInfo, true)
                .withTypeText(typeLabel, true)
                .withBoldness(true)
                .withInsertHandler(StvnVariantTagInsertionHandler.NULLARY);

            result.addElement(PrioritizedLookupElement.withPriority(element, 100.0 - i));
        }
    }

    private static void populateBooleanLiterals(
        SchemaType schema,
        String typeLabel,
        CompletionResultSet result
    ) {
        var schemaText = StvnSchemaFormatter.formatCleanSchema(schema);
        if (!schemaText.equals(StvnVocabulary.TYPE_BOOLEAN) && !schemaText.equals(":Bool")) {
            return;
        }

        result.addElement(PrioritizedLookupElement.withPriority(
            LookupElementBuilder.create(StvnVocabulary.VAL_TRUE)
                .withIcon(AllIcons.Nodes.Variable)
                .withTailText(" (boolean true)", true)
                .withTypeText(typeLabel, true)
                .withBoldness(true)
                .withInsertHandler(StvnVariantTagInsertionHandler.NULLARY),
            95.0
        ));

        result.addElement(PrioritizedLookupElement.withPriority(
            LookupElementBuilder.create(StvnVocabulary.VAL_FALSE)
                .withIcon(AllIcons.Nodes.Variable)
                .withTailText(" (boolean false)", true)
                .withTypeText(typeLabel, true)
                .withBoldness(true)
                .withInsertHandler(StvnVariantTagInsertionHandler.NULLARY),
            94.0
        ));

        result.addElement(PrioritizedLookupElement.withPriority(
            LookupElementBuilder.create(StvnVocabulary.VAL_TRUE_SHORT)
                .withIcon(AllIcons.Nodes.Variable)
                .withTailText(" (short-form true)", true)
                .withTypeText(typeLabel, true)
                .withInsertHandler(StvnVariantTagInsertionHandler.NULLARY),
            85.0
        ));

        result.addElement(PrioritizedLookupElement.withPriority(
            LookupElementBuilder.create(StvnVocabulary.VAL_FALSE_SHORT)
                .withIcon(AllIcons.Nodes.Variable)
                .withTailText(" (short-form false)", true)
                .withTypeText(typeLabel, true)
                .withInsertHandler(StvnVariantTagInsertionHandler.NULLARY),
            84.0
        ));
    }

    private static void populateSumConstructors(
        SchemaType schema,
        String typeLabel,
        CompletionResultSet result
    ) {
        var constructor = schema.getSchemaConstructor();
        if (constructor == null || constructor.getSumType() == null) {
            return;
        }
        var sumType = constructor.getSumType();
        var innerSchemas = PsiTreeUtil.getChildrenOfTypeAsList(sumType, SchemaType.class);

        if (sumType.getText().startsWith(StvnVocabulary.TYPE_OPTION)) {
            var innerType = !innerSchemas.isEmpty() ? StvnSchemaFormatter.formatCleanSchema(innerSchemas.get(0)) : "?";
            result.addElement(PrioritizedLookupElement.withPriority(
                LookupElementBuilder.create(StvnVocabulary.VAL_SOME + " ")
                    .withPresentableText(StvnVocabulary.VAL_SOME)
                    .withIcon(AllIcons.Nodes.Class)
                    .withTailText(" (-> " + innerType + ")", true)
                    .withTypeText(typeLabel, true)
                    .withBoldness(true)
                    .withInsertHandler(StvnSumConstructorInsertionHandler.INSTANCE),
                90.0
            ));
            result.addElement(PrioritizedLookupElement.withPriority(
                LookupElementBuilder.create(StvnVocabulary.VAL_SOME_SHORT + " ")
                    .withPresentableText(StvnVocabulary.VAL_SOME_SHORT)
                    .withIcon(AllIcons.Nodes.Class)
                    .withTailText(" (-> " + innerType + ")", true)
                    .withTypeText(typeLabel, true)
                    .withInsertHandler(StvnSumConstructorInsertionHandler.INSTANCE),
                80.0
            ));
            result.addElement(PrioritizedLookupElement.withPriority(
                LookupElementBuilder.create(StvnVocabulary.VAL_NONE)
                    .withIcon(AllIcons.Nodes.Class)
                    .withTailText(" (empty option)", true)
                    .withTypeText(typeLabel, true)
                    .withBoldness(true)
                    .withInsertHandler(StvnVariantTagInsertionHandler.NULLARY),
                89.0
            ));
            result.addElement(PrioritizedLookupElement.withPriority(
                LookupElementBuilder.create(StvnVocabulary.VAL_NONE_SHORT)
                    .withIcon(AllIcons.Nodes.Class)
                    .withTailText(" (short empty option)", true)
                    .withTypeText(typeLabel, true)
                    .withInsertHandler(StvnVariantTagInsertionHandler.NULLARY),
                79.0
            ));
        } else if (sumType.getText().startsWith(StvnVocabulary.TYPE_EITHER)) {
            var leftType = !innerSchemas.isEmpty() ? StvnSchemaFormatter.formatCleanSchema(innerSchemas.get(0)) : ":Left";
            var rightType = innerSchemas.size() > 1 ? StvnSchemaFormatter.formatCleanSchema(innerSchemas.get(1)) : ":Right";

            result.addElement(PrioritizedLookupElement.withPriority(
                LookupElementBuilder.create(StvnVocabulary.VAL_RIGHT + " ")
                    .withPresentableText(StvnVocabulary.VAL_RIGHT)
                    .withIcon(AllIcons.Nodes.Class)
                    .withTailText(" (-> " + rightType + ")", true)
                    .withTypeText(typeLabel, true)
                    .withBoldness(true)
                    .withInsertHandler(StvnSumConstructorInsertionHandler.INSTANCE),
                90.0
            ));
            result.addElement(PrioritizedLookupElement.withPriority(
                LookupElementBuilder.create(StvnVocabulary.VAL_RIGHT_SHORT + " ")
                    .withPresentableText(StvnVocabulary.VAL_RIGHT_SHORT)
                    .withIcon(AllIcons.Nodes.Class)
                    .withTailText(" (-> " + rightType + ")", true)
                    .withTypeText(typeLabel, true)
                    .withInsertHandler(StvnSumConstructorInsertionHandler.INSTANCE),
                80.0
            ));
            result.addElement(PrioritizedLookupElement.withPriority(
                LookupElementBuilder.create(StvnVocabulary.VAL_LEFT + " ")
                    .withPresentableText(StvnVocabulary.VAL_LEFT)
                    .withIcon(AllIcons.Nodes.Class)
                    .withTailText(" (-> " + leftType + ")", true)
                    .withTypeText(typeLabel, true)
                    .withBoldness(true)
                    .withInsertHandler(StvnSumConstructorInsertionHandler.INSTANCE),
                89.0
            ));
            result.addElement(PrioritizedLookupElement.withPriority(
                LookupElementBuilder.create(StvnVocabulary.VAL_LEFT_SHORT + " ")
                    .withPresentableText(StvnVocabulary.VAL_LEFT_SHORT)
                    .withIcon(AllIcons.Nodes.Class)
                    .withTailText(" (-> " + leftType + ")", true)
                    .withTypeText(typeLabel, true)
                    .withInsertHandler(StvnSumConstructorInsertionHandler.INSTANCE),
                79.0
            ));
        } else if (sumType.getText().startsWith(StvnVocabulary.TYPE_UNION)) {
            for (int i = 0; i < innerSchemas.size(); i++) {
                var branchSchema = innerSchemas.get(i);
                var branchType = StvnSchemaFormatter.formatCleanSchema(branchSchema);
                var tag = StvnVocabulary.SIGIL_VALUE + (i + 1);
                result.addElement(PrioritizedLookupElement.withPriority(
                    LookupElementBuilder.create(tag + " ")
                        .withPresentableText(tag)
                        .withIcon(AllIcons.Nodes.Tag)
                        .withTailText(" (-> " + branchType + ")", true)
                        .withTypeText(typeLabel, true)
                        .withBoldness(true)
                        .withInsertHandler(StvnSumConstructorInsertionHandler.INSTANCE),
                    90.0 - i
                ));
            }
        }
    }

    private static void populateMatchingConstants(
        PsiElement contextSite,
        SchemaType expectedSchema,
        String typeLabel,
        CompletionResultSet result
    ) {
        var constants = StvnTypeResolver.findAssignableConstants(contextSite, expectedSchema);
        addConstantLookupElements(constants, typeLabel, result);
    }

    private static void addConstantLookupElements(
        List<org.stvnadore.psi.ConstantDefinition> constants,
        String typeLabel,
        CompletionResultSet result
    ) {
        for (var constDef : constants) {
            var kw = constDef.getValueKeyword();
            if (kw == null) continue;
            var constName = kw.getText().trim();
            var constSchema = constDef.getSchemaType();
            var constSchemaText = constSchema != null ? StvnSchemaFormatter.formatCleanSchema(constSchema) : "";
            var constValue = constDef.getValue();
            var constValText = constValue != null ? constValue.getText().trim() : "";

            var tail = (!constSchemaText.isEmpty() ? " " + constSchemaText : "") + (!constValText.isEmpty() ? " = " + constValText : "");
            var element = LookupElementBuilder.create(constName)
                .withIcon(AllIcons.Nodes.Constant)
                .withTailText(tail, true)
                .withTypeText(typeLabel, true)
                .withBoldness(true);

            result.addElement(PrioritizedLookupElement.withPriority(element, 75.0));
        }
    }

    private static boolean populateMetadataFacetValueCompletions(
        PsiElement position,
        CompletionResultSet result
    ) {
        MetadataMap metaMap = PsiTreeUtil.getParentOfType(position, MetadataMap.class, false);
        if (metaMap == null || PsiTreeUtil.getParentOfType(metaMap, org.stvnadore.psi.ConstantDefinition.class, false) != null) {
            return false;
        }

        org.stvnadore.psi.MetadataEntry metaEntry = PsiTreeUtil.getParentOfType(position, org.stvnadore.psi.MetadataEntry.class, false);
        String facetKw = null;
        if (metaEntry != null) {
            PsiElement kwPsi = org.stvnadore.plugin.validation.StvnMetadataOrderInspection.resolveMetadataEntryKeywordPsi(metaEntry);
            if (PsiTreeUtil.isAncestor(kwPsi, position, false)) {
                return false;
            }
            facetKw = org.stvnadore.plugin.validation.StvnMetadataOrderInspection.extractFacetKeyword(metaEntry);
        } else {
            PsiElement prevLeaf = PsiTreeUtil.prevVisibleLeaf(position);
            if (prevLeaf != null && PsiTreeUtil.isAncestor(metaMap, prevLeaf, true)) {
                metaEntry = PsiTreeUtil.getParentOfType(prevLeaf, org.stvnadore.psi.MetadataEntry.class, false);
                if (metaEntry != null) {
                    facetKw = org.stvnadore.plugin.validation.StvnMetadataOrderInspection.extractFacetKeyword(metaEntry);
                } else {
                    facetKw = prevLeaf.getText().trim();
                }
            }
        }

        if (metaEntry == null || facetKw == null || !StvnMetadataCompletionContributor.isValueTakingFacetKeyword(facetKw)) {
            return false;
        }

        SchemaType enclosingSchema = metaMap.getParent() instanceof SchemaType st
            ? st
            : (metaMap.getParent() instanceof TypeDefinition td ? td.getSchemaType() : null);

        if (StvnVocabulary.FACET_KW_PRESERVE_INDENT.equals(facetKw)
                || StvnVocabulary.FACET_KW_EQUATABLE.equals(facetKw)
                || StvnVocabulary.FACET_KW_COMPARABLE.equals(facetKw)) {
            if (enclosingSchema != null) {
                populateBooleanLiterals(
                    org.stvnadore.plugin.psi.StvnElementFactory.createSchemaType(position.getProject(), StvnVocabulary.TYPE_BOOLEAN),
                    StvnVocabulary.TYPE_BOOLEAN,
                    result
                );
            }
            addConstantLookupElements(
                StvnTypeResolver.findMetadataFacetAssignableConstants(position, metaEntry, StvnVocabulary.TYPE_BOOLEAN),
                StvnVocabulary.TYPE_BOOLEAN,
                result
            );
            return true;
        }

        if (StvnVocabulary.FACET_KW_REGEX.equals(facetKw)) {
            addConstantLookupElements(
                StvnTypeResolver.findMetadataFacetAssignableConstants(position, metaEntry, StvnVocabulary.TYPE_STRING),
                StvnVocabulary.TYPE_STRING,
                result
            );
            return true;
        }

        if (StvnVocabulary.FACET_KW_SIZE.equals(facetKw)
                || StvnVocabulary.FACET_KW_MIN_SIZE.equals(facetKw)
                || StvnVocabulary.FACET_KW_MAX_SIZE.equals(facetKw)) {
            addConstantLookupElements(
                StvnTypeResolver.findMetadataFacetAssignableConstants(position, metaEntry, StvnVocabulary.TYPE_INT),
                StvnVocabulary.TYPE_INT,
                result
            );
            return true;
        }

        if (StvnVocabulary.FACET_KW_MIN_INCL.equals(facetKw)
                || StvnVocabulary.FACET_KW_MIN_EXCL.equals(facetKw)
                || StvnVocabulary.FACET_KW_MAX_INCL.equals(facetKw)
                || StvnVocabulary.FACET_KW_MAX_EXCL.equals(facetKw)) {
            String primDomain = resolveUnderlyingAtomicDomain(enclosingSchema);
            if (!primDomain.isEmpty()) {
                addConstantLookupElements(
                    StvnTypeResolver.findMetadataFacetAssignableConstants(position, metaEntry, primDomain),
                    primDomain,
                    result
                );
            }
            return true;
        }
        return false;
    }

    private static String resolveUnderlyingAtomicDomain(@org.jspecify.annotations.Nullable SchemaType schemaType) {
        if (schemaType == null) {
            return "";
        }
        SchemaType unwrapped = StvnTypeResolver.unwrapNominalSchemaChain(schemaType);
        SchemaType target = unwrapped != null ? unwrapped : schemaType;
        if (target.getSchemaConstructor() != null && target.getSchemaConstructor().getAtomicType() != null) {
            return target.getSchemaConstructor().getAtomicType().getText().trim();
        }
        return "";
    }

    private static void populateDynamicGenerators(
        String schemaText,
        String typeLabel,
        CompletionResultSet result
    ) {
        var zone = StvnExemplarValueGenerator.resolveExemplarZoneId(ZoneId.systemDefault());
        var nowZoned = ZonedDateTime.now(zone).truncatedTo(ChronoUnit.SECONDS);
        var zoneId = zone.getId();
        var localFormatted = StvnPayloadValueQuickFixProvider.formatCanonicalLocalDateTime(nowZoned.toLocalDateTime());
        var offsetId = nowZoned.getOffset().getTotalSeconds() == 0 ? "Z" : nowZoned.getOffset().getId();
        var offsetFormatted = localFormatted + offsetId;

        boolean isDateTime = schemaText.contains(StvnVocabulary.TYPE_DATE_TIME) || typeLabel.contains(StvnVocabulary.TYPE_DATE_TIME);
        boolean isTimeEpoch = schemaText.contains(StvnVocabulary.TYPE_TIME_EPOCH) || typeLabel.contains(StvnVocabulary.TYPE_TIME_EPOCH);

        if (isDateTime && (schemaText.contains(StvnVocabulary.FACET_KW_AUDITED) || typeLabel.contains(StvnVocabulary.FACET_KW_AUDITED))) {
            var timestamp = localFormatted + offsetId + "[" + zoneId + "]";
            result.addElement(PrioritizedLookupElement.withPriority(
                LookupElementBuilder.create("\"" + timestamp + "\"")
                    .withPresentableText("\"" + timestamp + "\"")
                    .withIcon(AllIcons.Nodes.Function)
                    .withTailText(" (current audited timestamp)", true)
                    .withTypeText(typeLabel, true)
                    .withInsertHandler(StvnQuoteInsertionHandler.INSTANCE),
                98.0
            ));
        } else if (isDateTime && (schemaText.contains(StvnVocabulary.FACET_KW_OFFSET) || typeLabel.contains(StvnVocabulary.FACET_KW_OFFSET))) {
            var timestamp = offsetFormatted;
            result.addElement(PrioritizedLookupElement.withPriority(
                LookupElementBuilder.create("\"" + timestamp + "\"")
                    .withPresentableText("\"" + timestamp + "\"")
                    .withIcon(AllIcons.Nodes.Function)
                    .withTailText(" (current physical instant)", true)
                    .withTypeText(typeLabel, true)
                    .withInsertHandler(StvnQuoteInsertionHandler.INSTANCE),
                98.0
            ));
        } else if (isDateTime && (schemaText.contains(StvnVocabulary.FACET_KW_ZONED) || typeLabel.contains(StvnVocabulary.FACET_KW_ZONED))) {
            var timestamp = localFormatted + "[" + zoneId + "]";
            result.addElement(PrioritizedLookupElement.withPriority(
                LookupElementBuilder.create("\"" + timestamp + "\"")
                    .withPresentableText("\"" + timestamp + "\"")
                    .withIcon(AllIcons.Nodes.Function)
                    .withTailText(" (current civil schedule)", true)
                    .withTypeText(typeLabel, true)
                    .withInsertHandler(StvnQuoteInsertionHandler.INSTANCE),
                98.0
            ));
        } else if (isTimeEpoch && (schemaText.contains(StvnVocabulary.FACET_KW_SCALE_MS) || typeLabel.contains(StvnVocabulary.FACET_KW_SCALE_MS))) {
            var epochMs = String.valueOf(System.currentTimeMillis());
            result.addElement(PrioritizedLookupElement.withPriority(
                LookupElementBuilder.create(epochMs)
                    .withIcon(AllIcons.Nodes.Function)
                    .withTailText(" (current epoch ms)", true)
                    .withTypeText(typeLabel, true),
                95.0
            ));
        } else if (isTimeEpoch && (schemaText.contains(StvnVocabulary.FACET_KW_SCALE_US) || typeLabel.contains(StvnVocabulary.FACET_KW_SCALE_US))) {
            var epochUs = String.valueOf(System.currentTimeMillis() * 1000L);
            result.addElement(PrioritizedLookupElement.withPriority(
                LookupElementBuilder.create(epochUs)
                    .withIcon(AllIcons.Nodes.Function)
                    .withTailText(" (current epoch us)", true)
                    .withTypeText(typeLabel, true),
                95.0
            ));
        } else if (isTimeEpoch && (schemaText.contains(StvnVocabulary.FACET_KW_SCALE_NS) || typeLabel.contains(StvnVocabulary.FACET_KW_SCALE_NS))) {
            var epochNs = String.valueOf(System.currentTimeMillis()) + "000000";
            result.addElement(PrioritizedLookupElement.withPriority(
                LookupElementBuilder.create(epochNs)
                    .withIcon(AllIcons.Nodes.Function)
                    .withTailText(" (current epoch ns)", true)
                    .withTypeText(typeLabel, true),
                95.0
            ));
        } else if (isTimeEpoch && (schemaText.contains(StvnVocabulary.FACET_KW_SCALE_S) || typeLabel.contains(StvnVocabulary.FACET_KW_SCALE_S))) {
            var epochS = String.valueOf(System.currentTimeMillis() / 1000L);
            result.addElement(PrioritizedLookupElement.withPriority(
                LookupElementBuilder.create(epochS)
                    .withIcon(AllIcons.Nodes.Function)
                    .withTailText(" (current epoch s)", true)
                    .withTypeText(typeLabel, true),
                95.0
            ));
        } else if (schemaText.contains("Uuid") || schemaText.contains("UUID") || typeLabel.toLowerCase().contains("uuid")) {
            var uuidStr = UUID.randomUUID().toString();
            result.addElement(PrioritizedLookupElement.withPriority(
                LookupElementBuilder.create("\"" + uuidStr + "\"")
                    .withPresentableText("\"" + uuidStr + "\"")
                    .withIcon(AllIcons.Nodes.Function)
                    .withTailText(" (random canonical UUID)", true)
                    .withTypeText(typeLabel, true)
                    .withInsertHandler(StvnQuoteInsertionHandler.INSTANCE),
                96.0
            ));
        }
    }
}