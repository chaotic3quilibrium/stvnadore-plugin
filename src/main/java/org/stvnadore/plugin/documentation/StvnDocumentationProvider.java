package org.stvnadore.plugin.documentation;

import com.intellij.lang.documentation.DocumentationProvider;
import com.intellij.openapi.editor.Editor;
import com.intellij.psi.PsiComment;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiErrorElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.PsiWhiteSpace;
import com.intellij.psi.TokenType;
import com.intellij.psi.impl.source.tree.LeafPsiElement;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.ui.ColorUtil;
import com.intellij.ui.JBColor;
import com.intellij.util.ui.UIUtil;
import org.jetbrains.annotations.NotNull;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.stvnadore.core.StvnCompiler;
import org.stvnadore.core.StvnDiagnostic;
import org.stvnadore.core.StvnSchemaFlattener;
import org.stvnadore.core.StvnVocabulary;
import org.stvnadore.core.ir.StvnSchema;
import org.stvnadore.core.ir.StvnValue;
import org.stvnadore.core.validation.DiagnosticBag;
import org.stvnadore.plugin.ir.StvnCompiledDocumentCache;
import org.stvnadore.plugin.ir.StvnEnumSubsetInfo;
import org.stvnadore.plugin.metadata.StvnFacetMetadata;
import org.stvnadore.plugin.metadata.StvnMetadataRegistry;
import org.stvnadore.plugin.navigation.StvnFenceDelimiterNavigationTarget;
import org.stvnadore.plugin.psi.StvnPsiLiteralEvaluator;
import org.stvnadore.plugin.psi.StvnPsiUtils;
import org.stvnadore.plugin.psi.StvnSchemaFormatter;
import org.stvnadore.plugin.reference.StvnConstantReference;
import org.stvnadore.plugin.reference.StvnPreludeBridge;
import org.stvnadore.plugin.reference.StvnTypeReference;
import org.stvnadore.plugin.reference.StvnTypeResolver;
import org.stvnadore.plugin.settings.StvnProjectSettings;
import org.stvnadore.plugin.settings.StvnSettings;
import org.stvnadore.plugin.util.StvnFencedStringDelimiterUtil.DelimiterSide;
import org.stvnadore.plugin.util.StvnMetaTemplateUtil;
import org.stvnadore.plugin.validation.StvnDiagnosticCodes;
import org.stvnadore.plugin.validation.StvnDiagnosticFormatter;
import org.stvnadore.plugin.validation.StvnMetadataFacetAllowlist;
import org.stvnadore.plugin.validation.StvnMetadataOrderInspection;
import org.stvnadore.plugin.validation.StvnTrailingSlashInspection;
import org.stvnadore.plugin.validation.quickfix.StvnTraitViolationQuickFixProvider;
import org.stvnadore.psi.AtomicType;
import org.stvnadore.psi.BodyEntry;
import org.stvnadore.psi.CollectionType;
import org.stvnadore.psi.ConstantDefinition;
import org.stvnadore.psi.DefsElement;
import org.stvnadore.psi.EnumDef;
import org.stvnadore.psi.ExplicitEitherValue;
import org.stvnadore.psi.ExplicitOptionValue;
import org.stvnadore.psi.ExplicitUnionValue;
import org.stvnadore.psi.IncludeElement;
import org.stvnadore.psi.MapLiteral;
import org.stvnadore.psi.MetaBlock;
import org.stvnadore.psi.MetaDomainFacet;
import org.stvnadore.psi.MetaElement;
import org.stvnadore.psi.MetaEntry;
import org.stvnadore.psi.MetaKindFacet;
import org.stvnadore.psi.MetaKindValue;
import org.stvnadore.psi.MetaNameFacet;
import org.stvnadore.psi.MetaUnknownFacet;
import org.stvnadore.psi.MetadataEntry;
import org.stvnadore.psi.MetadataMap;
import org.stvnadore.psi.MetadataValue;
import org.stvnadore.psi.PackageElement;
import org.stvnadore.psi.PackageEnclosure;
import org.stvnadore.psi.PackagePath;
import org.stvnadore.psi.ProductType;
import org.stvnadore.psi.SchemaConstructor;
import org.stvnadore.psi.SchemaType;
import org.stvnadore.psi.StringLiteral;
import org.stvnadore.psi.StvnTypes;
import org.stvnadore.psi.SumType;
import org.stvnadore.psi.TypeDefTarget;
import org.stvnadore.psi.TypeDefinition;
import org.stvnadore.psi.TypeEntry;
import org.stvnadore.psi.TypeKeyword;
import org.stvnadore.psi.UseTarget;
import org.stvnadore.psi.Value;
import org.stvnadore.psi.ValueKeyword;
import org.stvnadore.psi.VariantList;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import java.util.stream.Collectors;

/**
 * Provides hover documentation and quick navigation info for STVN symbols.
 */
@NullMarked
public final class StvnDocumentationProvider implements DocumentationProvider {

    private static final com.intellij.openapi.util.Key<Integer> HOVER_TARGET_OFFSET_KEY =
        com.intellij.openapi.util.Key.create("STVN_HOVER_TARGET_OFFSET");

    /**
     * Constructs a new StvnDocumentationProvider.
     */
    public StvnDocumentationProvider() {
    }

    @Override
    public @Nullable String generateHoverDoc(PsiElement element, @Nullable PsiElement originalElement) {
        return generateDoc(element, originalElement);
    }

    @Override
    public @Nullable PsiElement getDocumentationElementForLink(PsiManager psiManager, String link, PsiElement context) {
        if (context == null || link == null) {
            return null;
        }
        if (link.startsWith("TypeDefinition/")) {
            var typeName = link.substring("TypeDefinition/".length()).trim();
            var file = context.getContainingFile();
            if (file != null) {
                var resolved = StvnTypeReference.resolveTypeAtContext(context, typeName);
                if (resolved != null) {
                    var typeDef = StvnPsiUtils.resolveTargetTypeDefinition(resolved);
                    return (typeDef != null) ? typeDef : resolved;
                }
                var fromHierarchy = resolveTypeDefinitionLinkAcrossHierarchy(file, typeName, new HashSet<>());
                if (fromHierarchy != null) {
                    return fromHierarchy;
                }
            }
            var preludeDef = StvnPreludeBridge.resolvePreludeTypeDefinition(context.getProject(), typeName);
            if (preludeDef != null) {
                return preludeDef;
            }
        } else if (link.startsWith("offset/")) {
            try {
                int offset = Integer.parseInt(link.substring("offset/".length()).trim());
                var file = context.getContainingFile();
                if (file != null && offset >= 0 && offset < file.getTextLength()) {
                    return file.findElementAt(offset);
                }
            } catch (NumberFormatException ignored) {
            }
        } else if (link.startsWith("file_offset/")) {
            String rest = link.substring("file_offset/".length()).trim();
            int sep = rest.lastIndexOf('/');
            if (sep > 0) {
                String targetFileName = rest.substring(0, sep);
                try {
                    int offset = Integer.parseInt(rest.substring(sep + 1).trim());
                    var startFile = context.getContainingFile();
                    var targetFile = startFile != null
                        ? resolveIncludeFileByNameAcrossHierarchy(startFile, targetFileName, new HashSet<>())
                        : null;
                    if (targetFile != null && offset >= 0 && offset < targetFile.getTextLength()) {
                        return targetFile.findElementAt(offset);
                    }
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return null;
    }

    @Override
    public @Nullable String generateDoc(PsiElement element, @Nullable PsiElement originalElement) {
        var settings = StvnProjectSettings.getInstance(element.getProject());
        if (settings != null && !settings.getState().showHoverDocs) {
            return null;
        }

        if (element instanceof StvnStringEscapeHoverElement escapeHoverElement) {
            return StvnStringEscapeHoverSupport.renderEscapeHoverHtml(escapeHoverElement);
        }

        if (element instanceof StvnFenceDelimiterNavigationTarget fenceTarget) {
            return renderFenceDelimiterNavigationDoc(fenceTarget);
        }

        PsiElement effectiveOriginal = originalElement;
        if (originalElement instanceof com.intellij.psi.PsiWhiteSpace
                && element instanceof Value wsContainerVal
                && resolveDegradedEnclosingBodyContainerForWhitespace(originalElement) == wsContainerVal) {
            effectiveOriginal = null;
        }

        if (isTriviaOrBadElement(element) || (effectiveOriginal != null && isTriviaOrBadElement(effectiveOriginal))) {
            return null;
        }

        // 1. If originalElement resides within a metadata facet keyword, identity literal, kind value, or schema facet keyword/argument, render disjoint card
        if (effectiveOriginal != null) {
            var metaHoverTarget = resolveMetaHoverTarget(effectiveOriginal);
            if (metaHoverTarget != null) {
                return buildTargetDocumentation(metaHoverTarget, effectiveOriginal);
            }
            var schemaFacetHoverTarget = resolveMetadataEntryHoverTarget(effectiveOriginal);
            if (schemaFacetHoverTarget != null) {
                return buildTargetDocumentation(schemaFacetHoverTarget, effectiveOriginal);
            }
        }

        // 2. Direct facet / identity literal fallback
        var directMetaTarget = resolveMetaHoverTarget(element);
        if (directMetaTarget != null) {
            return buildTargetDocumentation(directMetaTarget, effectiveOriginal);
        }
        var directSchemaFacetTarget = resolveMetadataEntryHoverTarget(element);
        if (directSchemaFacetTarget != null) {
            return buildTargetDocumentation(directSchemaFacetTarget, effectiveOriginal);
        }
        if (element instanceof MetadataEntry || element instanceof MetadataValue || element instanceof VariantList) {
            return buildTargetDocumentation(element, effectiveOriginal);
        }
        if (isContainerDocumentationSuppressionTarget(element)
                || (effectiveOriginal != null && isContainerDocumentationSuppressionTarget(effectiveOriginal))) {
            return null;
        }
        var target = getDocumentationElement(element, effectiveOriginal);
        if (target == null) {
            return null;
        }

        var unqualifiedNotice = checkUnqualifiedPreludeReferenceNotice(target, element, effectiveOriginal);
        if (unqualifiedNotice != null) {
            var renderedPreludeDoc = buildPreludeTypeDocumentation(target, element, effectiveOriginal);
            return unqualifiedNotice + (renderedPreludeDoc != null ? renderedPreludeDoc : "");
        }

        var baseDoc = buildTargetDocumentation(target, effectiveOriginal);
        if (baseDoc == null) {
            return null;
        }

        var degradedInfo = extractDegradedSchemaInfo(target, effectiveOriginal);
        if (degradedInfo != null) {
            var detailsHtml = degradedInfo.fallbackBase() != null
                ? """
                    Nominal type <code>%s</code> contains constraint errors in <code>%s</code> (underlying base type: <code>%s</code>).<br/>
                    Payload evaluation is suspended.""".formatted(
                        degradedInfo.aliasName(), StvnVocabulary.KEYWORD_DEFS, degradedInfo.fallbackBase())
                : """
                    Nominal type <code>%s</code> does not resolve to a base type in <code>%s</code> (circular or unresolved lineage).<br/>
                    Payload evaluation is suspended.""".formatted(degradedInfo.aliasName(), StvnVocabulary.KEYWORD_DEFS);
            var banner = """
                <div style="padding: 6px 10px; border-left: 4px solid #F5A623; background-color: rgba(245, 166, 35, 0.12); color: #D68910; margin-bottom: 10px; border-radius: 2px; font-family: sans-serif;">
                    <b style="font-size: 1.05em;">&#9888; Degraded Schema Warning</b><br/>
                    %s
                </div>
                """.formatted(detailsHtml);
            return banner + baseDoc;
        }

        var degradedConstBanner = buildDegradedDefsConstantBanner(target, effectiveOriginal);
        if (degradedConstBanner != null) {
            return degradedConstBanner + baseDoc;
        }

        return baseDoc;
    }

    private @Nullable String buildDegradedDefsConstantBanner(
            PsiElement target,
            @Nullable PsiElement originalElement
    ) {
        if (!(target instanceof ConstantDefinition constDef)) {
            return null;
        }
        if (originalElement != null && PsiTreeUtil.getParentOfType(originalElement, BodyEntry.class) != null) {
            return null;
        }
        var status = StvnTypeResolver.resolvePoisonedConstantStatus(constDef);
        if (status == null) {
            return null;
        }
        String constName = constDef.getValueKeyword() != null
            ? escapeHtmlBody(constDef.getValueKeyword().getText().trim())
            : StvnVocabulary.SIGIL_VALUE + "CONST";
        String title;
        String detailsHtml;
        if (status == StvnTypeResolver.PoisonedConstantStatus.CIRCULAR) {
            title = "&#9888; Circular Constant Warning";
            detailsHtml = "Constant <code>" + constName + "</code> participates in a circular constant definition in <code>"
                + StvnVocabulary.KEYWORD_DEFS + "</code> (<code>E007</code>).<br/>Downstream reference evaluation is suspended.";
        } else {
            title = "&#9888; Poisoned Constant Warning";
            if (org.stvnadore.plugin.validation.StvnConstantSchemaDisciplineUtil.isInsideLaw2ViolatingConstant(constDef)) {
                detailsHtml = "Constant <code>" + constName + "</code> declares a prohibited inline constant schema in <code>"
                    + StvnVocabulary.KEYWORD_DEFS + "</code> (<code>E008-ERR_INLINE_CONST_SCHEMA_PROHIBITED</code>).<br/>"
                    + "Downstream reference evaluation is suspended.";
            } else if (constDef.getContainingFile() != null
                    && constDef.getSchemaType() != null
                    && StvnTypeResolver.isDegradedOrUngroundedSchema(constDef.getContainingFile(), constDef.getSchemaType())) {
                detailsHtml = "Constant <code>" + constName + "</code> is governed by a degraded or unresolved schema in <code>"
                    + StvnVocabulary.KEYWORD_DEFS + "</code>.<br/>Downstream reference evaluation is suspended.";
            } else {
                detailsHtml = "Constant <code>" + constName + "</code> contains a constant definition error in <code>"
                    + StvnVocabulary.KEYWORD_DEFS + "</code>.<br/>Downstream reference evaluation is suspended.";
            }
        }
        return """
            <div style="padding: 6px 10px; border-left: 4px solid #F5A623; background-color: rgba(245, 166, 35, 0.12); color: #D68910; margin-bottom: 10px; border-radius: 2px; font-family: sans-serif;">
                <b style="font-size: 1.05em;">%s</b><br/>
                %s
            </div>
            """.formatted(title, detailsHtml);
    }

    private record DegradedSchemaInfo(String aliasName, @Nullable String fallbackBase) {}

    private static @Nullable String resolveGroundedFallbackBase(
            @Nullable StvnSchema ir,
            @Nullable PsiElement psiElement) {
        if (ir instanceof StvnSchema.PoisonedSchema p) {
            return p.isGrounded()
                ? StvnSchemaFormatter.formatDegradedUnderlyingBaseIr(p.bestEffortFallback().get())
                : null;
        }
        if (psiElement != null) {
            var terminal = resolveTerminalSchemaType(psiElement, new HashSet<>());
            if (terminal != null && terminal.getSchemaConstructor() != null) {
                return StvnSchemaFormatter.formatDegradedUnderlyingBasePsi(terminal);
            }
        }
        return null;
    }

    private @Nullable DegradedSchemaInfo extractDegradedSchemaInfo(PsiElement target, @Nullable PsiElement originalElement) {
        if (target instanceof TypeDefinition typeDef) {
            var kw = typeDef.getTypeKeyword();
            if (kw != null) {
                var alias = kw.getText();
                if (StvnTypeResolver.isDegradedNominalAlias(kw, alias)) {
                    var ir = StvnTypeResolver.resolveNominalIrSchema(typeDef);
                    return new DegradedSchemaInfo(alias, resolveGroundedFallbackBase(ir, typeDef));
                }
            }
        } else if (target instanceof TypeKeyword typeKw) {
            var alias = typeKw.getText();
            if (StvnTypeResolver.isDegradedNominalAlias(typeKw, alias)) {
                var ir = StvnTypeResolver.resolveIrSchemaAtContext(typeKw, alias);
                var td = StvnTypeReference.resolveTypeDefinitionAtContext(typeKw, alias);
                return new DegradedSchemaInfo(alias, resolveGroundedFallbackBase(ir, td));
            }
        } else if (target instanceof Value value) {
            var info = StvnTypeResolver.resolveBaseTypeInfo(value);
            if ((info == null || info.getSchema() == null)
                    && value.getParent() instanceof ExplicitUnionValue pUnion
                    && pUnion.getParent() instanceof Value outerUnionVal) {
                info = StvnTypeResolver.resolveBaseTypeInfo(outerUnionVal);
            }
            if (info != null && info.getSchema() != null) {
                var schema = info.getSchema();
                var kw = schema.getTypeKeyword();
                var alias = kw != null ? kw.getText() : null;
                if (StvnTypeResolver.isDegradedOrUngroundedSchema(value.getContainingFile(), schema)) {
                    var ir = (kw != null && alias != null && schema.getMetadataMap() == null)
                        ? StvnTypeResolver.resolveIrSchemaAtContext(kw, alias)
                        : StvnTypeResolver.resolveIrSchema(schema);
                    var schemaLabel = (alias != null && schema.getMetadataMap() == null)
                        ? alias
                        : StvnSchemaFormatter.formatSchema(schema);
                    return new DegradedSchemaInfo(schemaLabel, resolveGroundedFallbackBase(ir, schema));
                }
            }
            var degradedAncestor = findEnclosingDegradedBodyAncestor(value);
            if (degradedAncestor != null) {
                var ancInfo = StvnTypeResolver.resolveBaseTypeInfo(degradedAncestor);
                if (ancInfo != null && ancInfo.getSchema() != null) {
                    var ancSchema = ancInfo.getSchema();
                    var ancKw = ancSchema.getTypeKeyword();
                    var ancAlias = ancKw != null ? ancKw.getText() : ancSchema.getText().trim();
                    var ancIr = ancKw != null
                        ? StvnTypeResolver.resolveIrSchemaAtContext(ancKw, ancAlias)
                        : StvnTypeResolver.resolveIrSchema(ancSchema);
                    return new DegradedSchemaInfo(ancAlias, resolveGroundedFallbackBase(ancIr, ancSchema));
                }
            }
        }
        return null;
    }

    private static @Nullable String checkUnqualifiedPreludeReferenceNotice(
            @Nullable PsiElement target,
            PsiElement element,
            @Nullable PsiElement originalElement
    ) {
        TypeKeyword targetKw = null;
        if (element instanceof TypeKeyword kw) {
            targetKw = kw;
        } else if (originalElement != null) {
            targetKw = PsiTreeUtil.getParentOfType(originalElement, TypeKeyword.class, false);
        }
        if (targetKw == null) {
            return null;
        }

        var text = targetKw.getText().trim();
        if (text.startsWith(":org/stvnadore/prelude/")) {
            return null;
        }
        if (!text.startsWith(StvnVocabulary.SIGIL_TYPIC) || text.substring(1).contains("/")) {
            return null;
        }

        var project = targetKw.getProject();
        var preludeDef = StvnPreludeBridge.resolvePreludeTypeDefinition(project, text);
        if (preludeDef == null) {
            return null;
        }

        var file = targetKw.getContainingFile();
        if (file == null || file.getName().contains("prelude")) {
            return null;
        }
        if (StvnPsiUtils.isTypeDefinitionTarget(targetKw)
                || PsiTreeUtil.getParentOfType(targetKw, PackagePath.class, UseTarget.class) != null
                || StvnTypeReference.resolveTypeKeywordWithoutImplicitPrelude(targetKw) != null) {
            return null;
        }

        var pkgPath = StvnPreludeBridge.getPreludePackagePath(preludeDef);
        var fqni = pkgPath + "/" + text.substring(1);
        return """
            <div style="padding: 6px 10px; border-left: 4px solid #E57373; background-color: rgba(229, 115, 115, 0.12); color: #C62828; margin-bottom: 10px; border-radius: 2px; font-family: sans-serif;">
                <b style="font-size: 1.05em;">&#9888; Unqualified Reference Warning</b><br/>
                Unqualified reference to Standard Library Prelude type '<code>%s</code>'.<br/>
                Use fully qualified identifier, import via <code>:use</code>, or brand locally in <code>:defs</code>.
            </div>
            """.formatted(fqni);
    }

    private static @Nullable String buildPreludeTypeDocumentation(
            @Nullable PsiElement target,
            PsiElement element,
            @Nullable PsiElement originalElement
    ) {
        TypeKeyword targetKw = null;
        if (element instanceof TypeKeyword kw) {
            targetKw = kw;
        } else if (originalElement != null) {
            targetKw = PsiTreeUtil.getParentOfType(originalElement, TypeKeyword.class, false);
        }
        var text = targetKw != null ? safeTrimmedText(targetKw) : safeTrimmedText(element);
        if (text.isEmpty()) {
            return null;
        }
        var project = element.getProject();
        var preludeDef = StvnPreludeBridge.resolvePreludeTypeDefinition(project, text);
        if (preludeDef == null) {
            return null;
        }

        var sb = new StringBuilder();
        var preludePkg = StvnPreludeBridge.getPreludePackagePath(preludeDef);
        var kw = preludeDef.getTypeKeyword();
        String bareName;
        if (kw != null && kw.getText().startsWith(StvnVocabulary.SIGIL_TYPIC)) {
            bareName = kw.getText().substring(1);
        } else {
            int lastSlash = text.lastIndexOf('/');
            bareName = lastSlash >= 0 ? text.substring(lastSlash + 1) : (text.startsWith(StvnVocabulary.SIGIL_TYPIC) ? text.substring(1) : text);
        }
        var fqni = preludePkg + "/" + bareName;
        sb.append("<b>Standard Library Prelude:</b> ").append(fqni).append("<br/>");

        var schemaType = preludeDef.getSchemaType();
        if (schemaType != null) {
            sb.append("<b>Underlying Type:</b> <code>").append(StvnSchemaFormatter.formatCleanSchema(schemaType)).append("</code><br/>");
        }
        var metaMap = preludeDef.getMetadataMap();
        if (metaMap != null) {
            sb.append("<b>Validation Constraint:</b> <code>")
              .append(escapeHtmlBody(formatMetadataMapCompact(metaMap)))
              .append("</code><br/>");
        }
        sb.append("<hr/>");
        sb.append("<b>Underlying Structure:</b> ").append(schemaType != null ? StvnSchemaFormatter.formatCleanSchema(schemaType) : "unresolved");

        var specDoc = getBuiltInPreludeDoc(StvnVocabulary.SIGIL_TYPIC + bareName);
        if (specDoc != null && specDoc.contains("<hr/>")) {
            var descPart = specDoc.substring(specDoc.indexOf("<hr/>") + 5);
            sb.append("<br/>").append(descPart);
        }

        return sb.toString();
    }

    private static String formatMetadataMapCompact(MetadataMap metaMap) {
        var entries = new ArrayList<>(metaMap.getMetadataEntryList());
        if (entries.isEmpty()) {
            return metaMap.getText().trim();
        }
        entries.sort(java.util.Comparator.comparingInt(StvnSchemaFormatter::resolveEntryFacetRank));
        List<String> parts = new ArrayList<>(entries.size());
        for (var entry : entries) {
            String clean = StvnSchemaFormatter.formatSanitizedMetadataEntry(entry, false);
            if (!clean.isEmpty()) {
                parts.add(clean);
            }
        }
        return StvnVocabulary.DELIM_OPEN_BRACE + " " + String.join(" ", parts) + " " + StvnVocabulary.DELIM_CLOSE_BRACE;
    }

    private @Nullable String buildTargetDocumentation(PsiElement target, @Nullable PsiElement originalElement) {
        if (target != null) {
            var targetText = safeTrimmedText(target);
            if (targetText.startsWith(":org/stvnadore/prelude/DateTime") || targetText.startsWith(":org/stvnadore/prelude/TimeEpoch")) {
                return null;
            }
        }

        if (target instanceof TypeDefinition td
                && td.getTypeDefTarget() != null
                && StvnVocabulary.KEYWORD_PACKAGE.equals(td.getTypeDefTarget().getText().trim())) {
            return null;
        }

        // 1. Contextual Section Routing: Check if target is RHS base type in :defs
        boolean isInsideLhsTarget = (originalElement != null
                && PsiTreeUtil.getParentOfType(originalElement, TypeDefTarget.class, false) != null)
            || PsiTreeUtil.getParentOfType(target, TypeDefTarget.class, false) != null;
        if (!isInsideLhsTarget && (target instanceof TypeKeyword || target instanceof AtomicType) && originalElement != null) {
            var enclosingDef = PsiTreeUtil.getParentOfType(originalElement, TypeDefinition.class);
            if (enclosingDef != null && enclosingDef.getTypeKeyword() != target) {
                if (enclosingDef.getTypeDefTarget() != null
                        && StvnVocabulary.KEYWORD_PACKAGE.equals(enclosingDef.getTypeDefTarget().getText().trim())) {
                    return null;
                }
                return renderRhsBaseTypeCard(safeTrimmedText(target), enclosingDef, originalElement);
            }
        }

        // 2. Contextual Section Routing: Check if hovering in :type root clause on an alias
        if (originalElement != null) {
            var typeEntry = PsiTreeUtil.getParentOfType(originalElement, TypeEntry.class);
            if (typeEntry != null && target instanceof TypeDefinition) {
                var rootSchema = typeEntry.getSchemaType();
                var elemSchema = PsiTreeUtil.getParentOfType(originalElement, SchemaType.class);
                if (rootSchema != null && elemSchema == rootSchema) {
                    return renderRootPayloadSchemaCard(rootSchema, typeEntry);
                }
            }
        }

        if (target instanceof TypeDefinition typeDef) {
            return renderLhsTypeAliasCard(typeDef, originalElement);
        }

        if (target instanceof org.stvnadore.psi.UseMapAlias alias) {
            var typeList = alias.getTypeKeywordList();
            var valList = alias.getValueKeywordList();
            var useElem = PsiTreeUtil.getParentOfType(alias, org.stvnadore.psi.UseElement.class);
            var targetText = useElem != null && useElem.getUseTarget() != null
                ? useElem.getUseTarget().getText()
                : "Unknown";

            var sb = new StringBuilder();
            if (typeList.size() >= 2) {
                var remoteKw = typeList.get(0);
                var localKw = typeList.get(1);
                var remoteName = remoteKw.getText();
                var localName = localKw.getText();
                if (remoteName.equals(localName)) {
                    sb.append("<b>Scoped Import:</b> ").append(localName).append("<br/>");
                    sb.append("<b>Imported From:</b> <code>").append(targetText).append("</code><br/>");
                    sb.append("<hr/>");
                    sb.append("<b>Target Type:</b> ").append(remoteName);
                } else {
                    var bareRemote = remoteName.startsWith(StvnVocabulary.SIGIL_TYPIC) ? remoteName.substring(1) : remoteName;
                    var fqni = targetText + "/" + bareRemote;
                    sb.append("<b>Renamed Reference:</b> ").append(localName).append(" &rarr; ").append(fqni).append("<br/>");
                    sb.append("<b>Source Namespace:</b> ").append(targetText);
                }

                var chainedDoc = resolveChainedTypeDocumentation(alias, remoteName, targetText, originalElement);
                if (chainedDoc != null) {
                    sb.append("<hr/>").append(chainedDoc);
                }
                return sb.toString();
            } else if (valList.size() >= 2) {
                var remoteKw = valList.get(0);
                var localKw = valList.get(1);
                var remoteName = remoteKw.getText();
                var localName = localKw.getText();
                if (remoteName.equals(localName)) {
                    sb.append("<b>Scoped Import:</b> ").append(localName).append("<br/>");
                    sb.append("<b>Imported From:</b> <code>").append(targetText).append("</code><br/>");
                    sb.append("<hr/>");
                    sb.append("<b>Target Constant:</b> ").append(remoteName);
                } else {
                    var fqni = StvnConstantReference.buildPackageConstantFqni(targetText, remoteName);
                    sb.append("<b>Renamed Reference:</b> ").append(localName).append(" &rarr; ").append(fqni).append("<br/>");
                    sb.append("<b>Source Namespace:</b> ").append(targetText);
                }

                var chainedConstDoc = resolveChainedConstantDocumentation(alias, remoteName, targetText, originalElement);
                if (chainedConstDoc != null) {
                    sb.append("<hr/>").append(chainedConstDoc);
                }
                return sb.toString();
            }
        }

        if (target instanceof ConstantDefinition constDef) {
            var keyword = constDef.getValueKeyword();
            var schemaType = constDef.getSchemaType();
            var value = constDef.getValue();

            var sb = new StringBuilder();
            var containingFile = constDef.getContainingFile();
            var isPrelude = containingFile != null && StvnPreludeBridge.isPreludeFile(containingFile);
            var enclosingPkg = PsiTreeUtil.getParentOfType(constDef, PackageEnclosure.class);

            if (isPrelude || (enclosingPkg != null && enclosingPkg.getPackagePath() != null && enclosingPkg.getPackagePath().getText().startsWith(":org/stvnadore/prelude"))) {
                sb.append("<b>Standard Library Prelude Constant:</b> ");
            } else {
                sb.append("<b>Typed Constant:</b> ");
            }
            if (keyword != null) {
                sb.append("<code>").append(keyword.getText()).append("</code><br/>");
            }
            if (enclosingPkg != null && enclosingPkg.getPackagePath() != null) {
                var pkgPath = StvnTrailingSlashInspection.stripTrailingSlashes(enclosingPkg.getPackagePath().getText());
                var localName = keyword != null ? keyword.getText() : "";
                var cleanPkg = pkgPath.startsWith(StvnVocabulary.SIGIL_TYPIC) ? pkgPath.substring(1) : pkgPath;
                var cleanLocal = localName.startsWith(StvnVocabulary.SIGIL_VALUE) ? localName.substring(1) : localName;
                var fqni = StvnVocabulary.SIGIL_VALUE + cleanPkg + "/" + cleanLocal;
                sb.append("<b>Package:</b> <code>").append(pkgPath).append("</code><br/>");
                sb.append("<b>FQNI:</b> <code>").append(fqni).append("</code><br/>");
            }
            if (containingFile != null && !isPrelude) {
                var cFileName = containingFile.getName();
                if (cFileName.endsWith(".stvn_d") || cFileName.endsWith(".stvn_di")) {
                    sb.append("<b>Imported From:</b> <code>\"").append(cFileName).append("\"</code><br/>");
                }
            }
            if (schemaType != null) {
                String formattedConstType = StvnSchemaFormatter.formatSchema(schemaType);
                sb.append("<nobr><b>Type:</b> <code>")
                  .append(escapeHtmlBody(formattedConstType))
                  .append("</code></nobr>");
                if (originalElement != null && PsiTreeUtil.getParentOfType(originalElement, BodyEntry.class) != null) {
                    String canonicalConstTypeFqni = resolveCanonicalPackagedSchemaFqni(schemaType);
                    if (canonicalConstTypeFqni != null && !canonicalConstTypeFqni.equals(formattedConstType)) {
                        sb.append(" (<code>").append(escapeHtmlBody(canonicalConstTypeFqni)).append("</code>)");
                    }
                }
                sb.append("<br/>");
            }
            appendConstantContextAndTemporalPreview(sb, constDef, originalElement);
            if (value != null) {
                sb.append("<hr/>");
                var chainResolution = resolveConstantTerminalValue(constDef);
                boolean isIntConstSchema = isPureIntNonTemporalSchema(schemaType);
                Value effectiveIntLeaf = (!chainResolution.cyclic() && chainResolution.terminalValue() != null)
                    ? chainResolution.terminalValue()
                    : value;
                BigInteger resolvedIntVal = isIntConstSchema ? parseCleanIntConstantValue(effectiveIntLeaf) : null;

                if (value.getStringLiteral() != null && value.getStringLiteral().getText().startsWith("\"\"\"")) {
                    boolean preserveIndent = StvnPsiLiteralEvaluator.extractPreserveIndentFromSchema(schemaType);
                    String formattedVal = StvnPsiLiteralEvaluator.decodeStringLiteral(value.getStringLiteral().getText(), preserveIndent)
                        .map(StvnPsiLiteralEvaluator::formatCanonicalQuotedString)
                        .orElseGet(() -> value.getText().trim());
                    sb.append("<b>Value:</b> ").append(StvnStringEscapeHoverSupport.formatCodeSpanHtml(formattedVal));
                } else if (isIntConstSchema && resolvedIntVal != null) {
                    String rawValText = value.getText().trim();
                    if (!chainResolution.cyclic() && chainResolution.hops().size() > 1) {
                        sb.append("<b>Value:</b> <code>").append(escapeHtmlBody(rawValText))
                          .append("</code> (&rarr; <code>").append(resolvedIntVal).append("</code>)");
                    } else if (isNonDecimalRadixIntLiteral(rawValText)) {
                        sb.append("<b>Value:</b> <code>").append(escapeHtmlBody(rawValText))
                          .append("</code> (= <code>").append(resolvedIntVal).append("</code>)");
                    } else {
                        sb.append("<b>Value:</b> ").append(escapeHtmlBody(value.getText()));
                    }
                } else {
                    sb.append("<b>Value:</b> ").append(StvnStringEscapeHoverSupport.formatPlainOrDefinitionHtml(value.getText()));
                }
                if (chainResolution.cyclic()) {
                    sb.append("<br/><b>Constant Cycle:</b> <code>")
                      .append(String.join(" &rarr; ", chainResolution.hops()))
                      .append("</code>");
                } else if (chainResolution.hops().size() > 1 && chainResolution.terminalValue() != null) {
                    String termText = chainResolution.terminalValue().getText().trim();
                    sb.append("<br/><b>Resolved Value:</b> ")
                      .append(StvnStringEscapeHoverSupport.formatCodeSpanHtml(termText));
                    if (isIntConstSchema && resolvedIntVal != null && isNonDecimalRadixIntLiteral(termText)) {
                        sb.append(" (= <code>").append(resolvedIntVal).append("</code>)");
                    }
                    sb.append(" (via <code>")
                      .append(String.join(" &rarr; ", chainResolution.hops()))
                      .append("</code>)");
                }
                boolean useLongForm = StvnTypeResolver.useLongFormSumTypes(constDef.getProject());
                var sumSpineHtml = StvnConstantSumSpineRenderer.renderConstantSumSpineRows(constDef, useLongForm);
                if (sumSpineHtml != null) {
                    sb.append(sumSpineHtml);
                }
                if (isIntConstSchema
                        && resolvedIntVal != null
                        && !chainResolution.cyclic()
                        && schemaType != null
                        && !org.stvnadore.plugin.validation.StvnConstantSchemaDisciplineUtil.isInsideLaw2ViolatingConstant(constDef)
                        && collectContainedCompilerErrorMessages(constDef).isEmpty()) {
                    var intCompliance = evaluateValueComplianceInternal(effectiveIntLeaf, schemaType);
                    if (intCompliance.isSatisfied() && !intCompliance.validLexicalForms().isEmpty()) {
                        sb.append("<hr/><b>Valid Lexical &amp; Syntax Forms:</b><br/>");
                        for (String form : intCompliance.validLexicalForms()) {
                            sb.append("&bull; ").append(form).append("<br/>");
                        }
                    }
                }
            }
            appendBodyConstantComplianceSection(sb, constDef, originalElement);
            return sb.toString();
        }

        if (target instanceof MetadataValue metaVal) {
            return renderMetadataFacetValueCard(metaVal);
        }

        if (target instanceof VariantList variantList) {
            return renderMetadataFilterListCard(variantList);
        }

        MetadataEntry kwParentEntry = PsiTreeUtil.getParentOfType(target, MetadataEntry.class, false);
        if (kwParentEntry != null
                && PsiTreeUtil.isAncestor(StvnMetadataOrderInspection.resolveMetadataEntryKeywordPsi(kwParentEntry), target, false)) {
            return renderMetadataEntryFacetCard(kwParentEntry);
        }

        if (target instanceof ValueKeyword valKw) {
            var text = valKw.getText().trim();
            if (valKw.getParent() instanceof ConstantDefinition constDef) {
                return buildTargetDocumentation(constDef, originalElement);
            }
            if (valKw.getParent() instanceof org.stvnadore.psi.UseMapAlias parentAlias) {
                return buildTargetDocumentation(parentAlias, originalElement);
            }
            var ref = valKw.getReference();
            var resolved = ref != null ? ref.resolve() : new StvnConstantReference(valKw).resolve();
            if (resolved instanceof ConstantDefinition cDef) {
                return buildTargetDocumentation(cDef, originalElement);
            }
            if (resolved != null && resolved.getParent() instanceof ConstantDefinition cDef) {
                return buildTargetDocumentation(cDef, originalElement);
            }
            if (resolved != null && resolved.getParent() instanceof org.stvnadore.psi.UseMapAlias targetAlias) {
                return buildTargetDocumentation(targetAlias, originalElement);
            }
            if (valKw.getParent() instanceof org.stvnadore.psi.EnumDef enumDef) {
                var typeDef = PsiTreeUtil.getParentOfType(enumDef, TypeDefinition.class);
                var typeName = (typeDef != null && typeDef.getTypeKeyword() != null) ? typeDef.getTypeKeyword().getText() : "Enum";
                var variants = enumDef.getValueKeywordList();
                var idx = variants.indexOf(valKw);

                var sb = new StringBuilder();
                sb.append("<b>Enum Variant:</b> ").append(valKw.getText()).append("<br/>");
                sb.append("<b>Declared In:</b> <code>").append(typeName).append("</code><br/>");
                if (idx >= 0) {
                    sb.append("<b>Variant Index:</b> ").append(idx);
                }
                appendBodyEnumVariantSlotAndComplianceSection(sb, valKw, enumDef, originalElement);
                return sb.toString();
            }
            if (text.equals(StvnVocabulary.KIND_KW_BODY)
                    || text.equals(StvnVocabulary.KIND_KW_DEFS)
                    || text.equals(StvnVocabulary.KIND_KW_BODY_INCLUDE)
                    || text.equals(StvnVocabulary.KIND_KW_DEFS_INCLUDE)) {
                return """
                    <b>Document Kind Variant:</b> <code>%s</code><br/>
                    <b>Enclosing Enum:</b> <code>:org/stvnadore/prelude/meta/StvnDocumentKind</code> (<code>:StvnDocumentKind</code>)<br/>
                    <b>Allowed Variants:</b> <code>[ #BODY #DEFS #BODY_INCLUDE #DEFS_INCLUDE ]</code>
                    """.formatted(text);
            }
            if (valKw.getParent() instanceof Value enclosingVal
                    && PsiTreeUtil.getParentOfType(enclosingVal, BodyEntry.class, ConstantDefinition.class) != null) {
                return renderPayloadValueCard(enclosingVal, originalElement);
            }
        }

        if (target instanceof StringLiteral metaStrLit
                && (metaStrLit.getParent() instanceof MetaNameFacet || metaStrLit.getParent() instanceof MetaDomainFacet)) {
            return renderMetaIdentityStringValueCard(metaStrLit);
        }

        MetaEntry metaSection = target instanceof MetaEntry me
            ? me
            : (target.getNode() != null
                && target.getNode().getElementType() == StvnTypes.KW_META
                && target.getParent() instanceof MetaEntry me ? me : null);
        if (metaSection != null) {
            String baseDoc = null;
            try {
                var containingFile = metaSection.getContainingFile();
                var preludeDef = StvnPreludeBridge.isPreludeFile(containingFile)
                    ? StvnPreludeBridge.resolvePreludeTypeDefinition(containingFile, StvnVocabulary.META_TYPE_DOCUMENT_META)
                    : StvnPreludeBridge.resolvePreludeTypeDefinition(metaSection.getProject(), StvnVocabulary.META_TYPE_DOCUMENT_META);
                baseDoc = preludeDef != null ? buildTargetDocumentation(preludeDef, null) : null;
            } catch (Exception ignored) {
            }
            return """
                <b>Root Metadata Section:</b> <code>%s</code> &rarr; <code>%s</code><br/>
                Declares canonical document identity metadata (<code>#name</code>, <code>#domain</code>, <code>#kind</code>).<br/>
                <hr/>
                """.formatted(StvnVocabulary.KEYWORD_META, StvnVocabulary.META_TYPE_DOCUMENT_META)
                + (baseDoc != null
                    ? baseDoc
                    : "<b>Underlying Structure:</b> <code>:Tuple(:StvnPosixId64 :Option(:StvnPosixId64) :Option(:StvnDocumentKind))</code>");
        }

        MetaNameFacet nameFacet = target instanceof MetaNameFacet mnf
            ? mnf
            : (target.getNode() != null
                && target.getNode().getElementType() == StvnTypes.KW_META_NAME
                && target.getParent() instanceof MetaNameFacet mnf ? mnf : null);
        if (nameFacet != null) {
            String baseDoc = null;
            try {
                var containingFile = nameFacet.getContainingFile();
                var preludeDef = StvnPreludeBridge.isPreludeFile(containingFile)
                    ? StvnPreludeBridge.resolvePreludeTypeDefinition(containingFile, ":org/stvnadore/prelude/meta/StvnPosixId64")
                    : StvnPreludeBridge.resolvePreludeTypeDefinition(nameFacet.getProject(), ":org/stvnadore/prelude/meta/StvnPosixId64");
                baseDoc = preludeDef != null ? buildTargetDocumentation(preludeDef, null) : null;
            } catch (Exception ignored) {
            }
            return """
                <b>Root Metadata Facet:</b> <code>#name</code> &rarr; <code>:org/stvnadore/prelude/meta/StvnPosixId64</code><br/>
                Declares the nominal document name identifier.<br/>
                <hr/>
                """ + (baseDoc != null ? baseDoc : "<b>Underlying Structure:</b> <code>{ #maxSize 64 } :PosixId</code>");
        }

        MetaDomainFacet domainFacet = target instanceof MetaDomainFacet mdf
            ? mdf
            : (target.getNode() != null
                && target.getNode().getElementType() == StvnTypes.KW_META_DOMAIN
                && target.getParent() instanceof MetaDomainFacet mdf ? mdf : null);
        if (domainFacet != null) {
            String baseDoc = null;
            try {
                var containingFile = domainFacet.getContainingFile();
                var preludeDef = StvnPreludeBridge.isPreludeFile(containingFile)
                    ? StvnPreludeBridge.resolvePreludeTypeDefinition(containingFile, ":org/stvnadore/prelude/meta/StvnPosixId64")
                    : StvnPreludeBridge.resolvePreludeTypeDefinition(domainFacet.getProject(), ":org/stvnadore/prelude/meta/StvnPosixId64");
                baseDoc = preludeDef != null ? buildTargetDocumentation(preludeDef, null) : null;
            } catch (Exception ignored) {
            }
            return """
                <b>Root Metadata Facet:</b> <code>#domain</code> &rarr; <code>:org/stvnadore/prelude/meta/StvnPosixId64</code><br/>
                Declares the optional secondary domain classification for filename slot 1.<br/>
                <hr/>
                """ + (baseDoc != null ? baseDoc : "<b>Underlying Structure:</b> <code>{ #maxSize 64 } :PosixId</code>");
        }

        MetaKindFacet kindFacet = target instanceof MetaKindFacet mkf
            ? mkf
            : (target.getNode() != null
                && target.getNode().getElementType() == StvnTypes.KW_META_KIND
                && target.getParent() instanceof MetaKindFacet mkf ? mkf : null);
        if (kindFacet != null) {
            String baseDoc = null;
            try {
                var containingFile = kindFacet.getContainingFile();
                var preludeDef = StvnPreludeBridge.isPreludeFile(containingFile)
                    ? StvnPreludeBridge.resolvePreludeTypeDefinition(containingFile, ":org/stvnadore/prelude/meta/StvnDocumentKind")
                    : StvnPreludeBridge.resolvePreludeTypeDefinition(kindFacet.getProject(), ":org/stvnadore/prelude/meta/StvnDocumentKind");
                baseDoc = preludeDef != null ? buildTargetDocumentation(preludeDef, null) : null;
            } catch (Exception ignored) {
            }
            return """
                <b>Root Metadata Facet:</b> <code>#kind</code> &rarr; <code>:org/stvnadore/prelude/meta/StvnDocumentKind</code><br/>
                Declares the architectural document kind variant.<br/>
                <hr/>
                """ + (baseDoc != null ? baseDoc : "<b>Underlying Structure:</b> <code>:Enum [ #BODY #DEFS #BODY_INCLUDE #DEFS_INCLUDE ]</code>");
        }

        if (target instanceof MetaKindValue kindVal) {
            var text = kindVal.getText().trim();
            return """
                <b>Document Kind Variant:</b> <code>%s</code><br/>
                <b>Enclosing Enum:</b> <code>:org/stvnadore/prelude/meta/StvnDocumentKind</code> (<code>:StvnDocumentKind</code>)<br/>
                <b>Allowed Variants:</b> <code>[ #BODY #DEFS #BODY_INCLUDE #DEFS_INCLUDE ]</code>
                """.formatted(text);
        }

        if (target instanceof MetadataEntry entry) {
            return renderMetadataEntryFacetCard(entry);
        }

        if (target instanceof ProductType productType) {
            return renderProductTypeCard(productType, originalElement);
        }

        if (target instanceof SumType sumType) {
            return renderSumTypeCard(sumType, originalElement);
        }

        if (target instanceof EnumDef enumDef) {
            var parentSum = PsiTreeUtil.getParentOfType(enumDef, SumType.class);
            if (parentSum != null) {
                return renderSumTypeCard(parentSum, originalElement);
            }
            int variantCount = enumDef.getValueKeywordList().size();
            return String.format("""
                <b>Enumeration Constructor:</b> :Enum [ ... ]<br/>
                <b>Variant Count:</b> %d<br/>
                <hr/>
                Defines a closed set of symbolic value keywords.<br/>
                <b>Payload Syntax:</b> <code>#val1</code>.
                """, variantCount);
        }

        if (target instanceof TypeKeyword typeKw) {
            var parent = typeKw.getParent();
            if (parent instanceof ProductType productType) {
                return renderProductTypeCard(productType, originalElement);
            }
            if (parent instanceof SumType sumType) {
                return renderSumTypeCard(sumType, originalElement);
            }
            var text = typeKw.getText().trim();
            var doc = getBuiltInSpecificationDoc(text);
            if (doc != null) {
                return doc;
            }
        }

        if (target instanceof AtomicType atomicType) {
            var text = atomicType.getText().trim();
            if (StvnVocabulary.TYPE_FLOAT.equals(text)) {
                var enclosingSchema = PsiTreeUtil.getParentOfType(
                    originalElement != null ? originalElement : atomicType,
                    SchemaType.class
                );
                if (enclosingSchema != null) {
                    var ir = StvnTypeResolver.resolveIrSchema(enclosingSchema);
                    return """
                        <b>Built-in Floating-Point:</b> :Float<br/>
                        %s<hr/>
                        Represents an IEEE-754 floating-point or arbitrary-precision exact decimal numeric value.<br/>
                        %s<b>Lexical Form:</b> Standard decimal or scientific notation with decimal point (e.g. <code>3.14159</code>, <code>-0.5</code>, <code>1.0e+6</code>).<br/>
                        <b>Supported Facets:</b> <code>#size</code>, <code>#exact</code>, <code>#maxSize</code> (with <code>#exact</code>), <code>#minIncl</code>, <code>#maxIncl</code>, <code>#minExcl</code>, <code>#maxExcl</code>, <code>#equatable</code>, <code>#comparable</code>.
                        """.formatted(
                            formatFloatActiveRepresentationHtml(enclosingSchema, null, ir),
                            formatFloatThreeModeGuidanceHtml()
                        );
                }
            }
            var doc = getBuiltInSpecificationDoc(text);
            if (doc != null) {
                return doc;
            }
        }

        if (target instanceof CollectionType collType) {
            var typeEntry = PsiTreeUtil.getParentOfType(collType, TypeEntry.class);
            if (typeEntry != null && typeEntry.getSchemaType() != null
                && typeEntry.getSchemaType().getSchemaConstructor() != null
                && typeEntry.getSchemaType().getSchemaConstructor().getCollectionType() == collType) {
                return renderRootPayloadSchemaCard(typeEntry.getSchemaType(), typeEntry);
            }
            return renderCollectionTypeCard(collType, originalElement);
        }

        if (target instanceof Value value) {
            return renderPayloadValueCard(value, originalElement);
        }

        return null;
    }

    private record ConstantChainResolution(
        List<String> hops,
        @Nullable Value terminalValue,
        @Nullable SchemaType terminalSchema,
        boolean cyclic
    ) {}

    private static ConstantChainResolution resolveConstantTerminalValue(ConstantDefinition startDef) {
        var hops = new ArrayList<String>();
        var visitedDefs = new HashSet<ConstantDefinition>();
        ConstantDefinition current = startDef;
        Value lastValue = startDef.getValue();
        SchemaType lastSchema = startDef.getSchemaType();
        boolean cyclic = false;

        while (current != null && hops.size() < 16) {
            String name = current.getValueKeyword() != null ? current.getValueKeyword().getText().trim() : "";
            if (!visitedDefs.add(current)) {
                if (!name.isEmpty()) {
                    hops.add(name);
                }
                cyclic = true;
                lastValue = null;
                break;
            }
            if (!name.isEmpty()) {
                hops.add(name);
            }
            lastValue = current.getValue();
            if (current.getSchemaType() != null) {
                lastSchema = current.getSchemaType();
            }
            if (lastValue == null || lastValue.getValueKeyword() == null) {
                break;
            }
            var nextKw = lastValue.getValueKeyword();
            var ref = nextKw.getReference();
            var resolved = ref != null ? ref.resolve() : new StvnConstantReference(nextKw).resolve();
            var hoppedConstDef = StvnPsiUtils.resolveTargetConstantDefinition(resolved);
            if (hoppedConstDef != null) {
                current = hoppedConstDef;
            } else {
                var fallbackDef = StvnPsiLiteralEvaluator.resolveConstantDefinition(current, nextKw.getText().trim());
                if (fallbackDef != null) {
                    current = fallbackDef;
                } else {
                    break;
                }
            }
        }
        return new ConstantChainResolution(hops, lastValue, lastSchema, cyclic);
    }

    private void appendConstantContextAndTemporalPreview(
        StringBuilder sb,
        ConstantDefinition constDef,
        @Nullable PsiElement originalElement
    ) {
        SchemaType slotSchema = null;
        if (originalElement != null) {
            var bodyVal = PsiTreeUtil.getParentOfType(originalElement, Value.class);
            if (bodyVal != null && PsiTreeUtil.getParentOfType(bodyVal, BodyEntry.class) != null) {
                Value slotRootVal = findEnclosingSlotRootValue(bodyVal);
                var slotInfo = StvnTypeResolver.resolveBaseTypeInfo(slotRootVal);
                if (slotInfo != null && slotInfo.getSchema() != null) {
                    slotSchema = slotInfo.getSchema();
                    String formattedSlot = formatBodySlotSchemaForHover(slotRootVal, slotSchema);
                    sb.append("<nobr><b>Slot Schema:</b> <code>")
                      .append(escapeHtmlBody(formattedSlot))
                      .append("</code></nobr>");
                    SchemaType leafSlot = StvnTypeResolver.resolveTerminalPayloadSchema(slotRootVal, bodyVal);
                    if (leafSlot == null) {
                        leafSlot = slotSchema;
                    }
                    String canonicalSlotFqni = resolveCanonicalPackagedSchemaFqni(leafSlot);
                    if (canonicalSlotFqni != null
                            && !canonicalSlotFqni.equals(formattedSlot)
                            && !formattedSlot.contains(canonicalSlotFqni)) {
                        sb.append(" (<code>").append(escapeHtmlBody(canonicalSlotFqni)).append("</code>)");
                    }
                    sb.append("<br/>");
                }
            } else {
                var callerConst = PsiTreeUtil.getParentOfType(originalElement, ConstantDefinition.class);
                if (callerConst != null && callerConst != constDef && callerConst.getValueKeyword() != null) {
                    sb.append("<b>Referenced From:</b> <code>")
                      .append(escapeHtmlBody(callerConst.getValueKeyword().getText().trim()))
                      .append("</code><br/>");
                }
            }
        }

        var chain = resolveConstantTerminalValue(constDef);
        SchemaType effectiveSchema = constDef.getSchemaType() != null
            ? constDef.getSchemaType()
            : (chain.terminalSchema() != null ? chain.terminalSchema() : slotSchema);
        if (effectiveSchema == null) {
            return;
        }
        String temporalFragment = renderTemporalPreviewDetails(
            chain.terminalValue(),
            effectiveSchema,
            constDef.getProject()
        );
        if (temporalFragment != null) {
            sb.append(temporalFragment);
        }
    }

    private static Value findEnclosingSlotRootValue(Value start) {
        Value curr = start;
        while (curr != null) {
            var parent = curr.getParent();
            if ((parent instanceof ExplicitOptionValue
                    || parent instanceof ExplicitEitherValue
                    || parent instanceof ExplicitUnionValue)
                    && parent.getParent() instanceof Value outerVal) {
                curr = outerVal;
            } else {
                break;
            }
        }
        return curr;
    }

    private static Value unwrapExplicitWrapperValue(Value start) {
        Value curr = start;
        for (int depth = 0; depth < 16 && curr != null; depth++) {
            if (curr.getExplicitOptionValue() != null && curr.getExplicitOptionValue().getValue() != null) {
                curr = curr.getExplicitOptionValue().getValue();
            } else if (curr.getExplicitEitherValue() != null && curr.getExplicitEitherValue().getValue() != null) {
                curr = curr.getExplicitEitherValue().getValue();
            } else if (curr.getExplicitUnionValue() != null && curr.getExplicitUnionValue().getValue() != null) {
                curr = curr.getExplicitUnionValue().getValue();
            } else {
                break;
            }
        }
        return curr != null ? curr : start;
    }

    private static boolean isCoproductSumSchemaType(SchemaType schemaType) {
        var resolved = StvnTypeResolver.resolveNominalSchema(schemaType);
        var target = resolved != null ? resolved : schemaType;
        var ctor = target.getSchemaConstructor();
        return ctor != null && ctor.getSumType() != null && ctor.getSumType().getEnumDef() == null;
    }

    private static String formatBodySlotSchemaForHover(Value slotRootVal, SchemaType slotSchema) {
        if (isCoproductSumSchemaType(slotSchema)) {
            var sumSteps = StvnTypeResolver.resolveSumTrajectorySteps(slotRootVal);
            if (!sumSteps.isEmpty()) {
                String trajectory = StvnTypeResolver.formatHoverSlotTrajectory(slotRootVal);
                if (trajectory != null && !trajectory.isBlank()) {
                    return trajectory;
                }
            }
        }
        return StvnSchemaFormatter.formatSchema(slotSchema);
    }

    private void appendBodyEnumVariantSlotAndComplianceSection(
        StringBuilder sb,
        ValueKeyword resolvedEnumVariantKw,
        EnumDef declaredEnumDef,
        @Nullable PsiElement originalElement
    ) {
        if (originalElement == null || PsiTreeUtil.getParentOfType(originalElement, BodyEntry.class) == null) {
            return;
        }
        var bodyVal = PsiTreeUtil.getParentOfType(originalElement, Value.class, false);
        if (bodyVal == null || PsiTreeUtil.getParentOfType(bodyVal, BodyEntry.class) == null) {
            return;
        }
        Value slotRootVal = findEnclosingSlotRootValue(bodyVal);
        var rootSlotInfo = StvnTypeResolver.resolveBaseTypeInfo(slotRootVal);
        SchemaType rootSlotSchema = rootSlotInfo != null ? rootSlotInfo.getSchema() : null;
        if (rootSlotSchema == null) {
            return;
        }
        String slotDisplay = formatBodySlotSchemaForHover(slotRootVal, rootSlotSchema);
        sb.append("<br/><nobr><b>Slot Schema:</b> <code>")
          .append(escapeHtmlBody(slotDisplay))
          .append("</code></nobr>");

        SchemaType leafSchema = StvnTypeResolver.resolveTerminalPayloadSchema(slotRootVal, bodyVal);
        if (leafSchema == null) {
            leafSchema = rootSlotSchema;
        }
        StvnSchema rawLeafIr = resolveRawLeafIrSchemaForCompliance(bodyVal, leafSchema);
        if (rawLeafIr instanceof StvnSchema.PoisonedSchema poisoned
                || isGoverningSchemaUngrounded(bodyVal, leafSchema)
                || isGoverningSchemaDegraded(bodyVal, leafSchema)) {
            boolean ungrounded = (rawLeafIr instanceof StvnSchema.PoisonedSchema p && p.isUngrounded())
                || isGoverningSchemaUngrounded(bodyVal, leafSchema);
            appendSuspendedComplianceFooter(sb, leafSchema, ungrounded);
            return;
        }
        StvnSchema leafIr = unwrapPoisonedSchema(rawLeafIr);
        String variantText = resolvedEnumVariantKw.getText().trim();
        String leafSchemaLabel = StvnSchemaFormatter.formatSchema(leafSchema);

        String compilerErr = findExactSpanCompilerErrorMessage(bodyVal, slotRootVal);
        WrapperSpineValidationResult wrapperCheck = validateExplicitWrapperSpine(slotRootVal, rootSlotSchema);
        if (compilerErr == null && wrapperCheck.invalid()) {
            compilerErr = wrapperCheck.message();
        }
        boolean satisfied = compilerErr == null;
        String detail;
        if (!satisfied) {
            detail = escapeHtmlBody(compilerErr);
        } else if (leafIr instanceof StvnSchema.EnumSubsetSchema subsetIr) {
            if (subsetIr.activeVariants().contains(variantText)
                    && isSameRootEnum(declaredEnumDef, leafSchema, subsetIr.rootEnum())) {
                detail = "Variant <code>" + escapeHtmlBody(variantText)
                    + "</code> is permitted in <code>" + escapeHtmlBody(leafSchemaLabel) + "</code>";
            } else if (isSameRootEnum(declaredEnumDef, leafSchema, subsetIr.rootEnum())) {
                satisfied = false;
                detail = appendCoreCodeSuffixHtml(
                    "Variant <code>" + escapeHtmlBody(variantText)
                        + "</code> is excluded from subset <code>" + escapeHtmlBody(leafSchemaLabel) + "</code>",
                    "E012",
                    DiagnosticBag.ERR_CONSTRAINT_VIOLATION
                );
            } else {
                satisfied = false;
                detail = appendCoreCodeSuffixHtml(
                    "Type mismatch: variant <code>" + escapeHtmlBody(variantText)
                        + "</code> does not belong to <code>" + escapeHtmlBody(leafSchemaLabel) + "</code>",
                    "E028",
                    DiagnosticBag.ERR_TYPE_MISMATCH
                );
            }
        } else if (leafIr instanceof StvnSchema.EnumSchema enumIr) {
            if (enumIr.rootVariants().contains(variantText)
                    && isSameRootEnum(declaredEnumDef, leafSchema, enumIr)) {
                detail = "Variant <code>" + escapeHtmlBody(variantText)
                    + "</code> is permitted in <code>" + escapeHtmlBody(leafSchemaLabel) + "</code>";
            } else {
                satisfied = false;
                detail = appendCoreCodeSuffixHtml(
                    "Type mismatch: variant <code>" + escapeHtmlBody(variantText)
                        + "</code> does not belong to <code>" + escapeHtmlBody(leafSchemaLabel) + "</code>",
                    "E028",
                    DiagnosticBag.ERR_TYPE_MISMATCH
                );
            }
        } else {
            EnumDef slotRootEnumDef = StvnTypeResolver.resolveRootEnumDef(leafSchema);
            boolean sameRootPsi = slotRootEnumDef != null
                && (slotRootEnumDef == declaredEnumDef || slotRootEnumDef.isEquivalentTo(declaredEnumDef));
            var subsetPsi = StvnTypeResolver.resolveEnumSubset(leafSchema);
            if (!sameRootPsi) {
                satisfied = false;
                detail = appendCoreCodeSuffixHtml(
                    "Type mismatch: variant <code>" + escapeHtmlBody(variantText)
                        + "</code> cannot be assigned to <code>" + escapeHtmlBody(leafSchemaLabel) + "</code>",
                    "E028",
                    DiagnosticBag.ERR_TYPE_MISMATCH
                );
            } else if (subsetPsi != null) {
                satisfied = subsetPsi.allowedVariants().contains(variantText);
                detail = satisfied
                    ? "Variant <code>" + escapeHtmlBody(variantText)
                        + "</code> is permitted in <code>" + escapeHtmlBody(leafSchemaLabel) + "</code>"
                    : appendCoreCodeSuffixHtml(
                        "Variant <code>" + escapeHtmlBody(variantText)
                            + "</code> is excluded from subset <code>" + escapeHtmlBody(leafSchemaLabel) + "</code>",
                        "E012",
                        DiagnosticBag.ERR_CONSTRAINT_VIOLATION
                    );
            } else {
                detail = "Variant <code>" + escapeHtmlBody(variantText)
                    + "</code> is permitted in <code>" + escapeHtmlBody(leafSchemaLabel) + "</code>";
            }
        }

        if (satisfied && isBodyPass3Suspended(bodyVal)) {
            appendSuspendedDocumentErrorsFooter(sb);
            return;
        }

        sb.append("<hr/>");
        String colorHex = satisfied ? getSatisfiedBadgeColorHex() : getViolationBadgeColorHex();
        String badge = satisfied ? "Satisfied" : "In Violation";
        sb.append("<b>Compliance Status:</b> <b style=\"color: #").append(colorHex).append(";\">")
          .append(badge).append("</b><br/>")
          .append(detail);
        if (!satisfied && !wrapperCheck.invalid()) {
            String exemplar = StvnExemplarValueGenerator.generateHoverExemplar(leafSchema, rawLeafIr);
            if (exemplar != null && !exemplar.isBlank()) {
                sb.append("<br/><b>Exemplar Value:</b> ").append(StvnStringEscapeHoverSupport.formatCodeSpanHtml(exemplar));
            }
        }
    }

    private static @Nullable TypeDefinition resolveTypeDefinitionLinkAcrossHierarchy(
        PsiFile file,
        String targetFqni,
        Set<PsiFile> visitedFiles
    ) {
        if (!visitedFiles.add(file)) {
            return null;
        }
        String normalizedTarget = targetFqni.startsWith(StvnVocabulary.SIGIL_TYPIC)
            ? targetFqni
            : StvnVocabulary.SIGIL_TYPIC + targetFqni;
        int slashIdx = normalizedTarget.lastIndexOf('/');
        if (slashIdx > 1) {
            String expectedPkg = normalizedTarget.substring(0, slashIdx);
            String expectedLocal = StvnVocabulary.SIGIL_TYPIC + normalizedTarget.substring(slashIdx + 1);
            for (var pkg : PsiTreeUtil.findChildrenOfType(file, PackageEnclosure.class)) {
                if (StvnPsiUtils.hasIllegalTrailingSlash(pkg) || pkg.getPackagePath() == null) {
                    continue;
                }
                if (expectedPkg.equals(pkg.getPackagePath().getText().trim())) {
                    for (var elem : pkg.getPackageElementList()) {
                        var td = elem.getTypeDefinition();
                        if (td != null && td.getTypeKeyword() != null
                                && expectedLocal.equals(td.getTypeKeyword().getText().trim())) {
                            return td;
                        }
                    }
                }
            }
        } else {
            for (var td : PsiTreeUtil.findChildrenOfType(file, TypeDefinition.class)) {
                if (PsiTreeUtil.getParentOfType(td, PackageEnclosure.class) != null) {
                    continue;
                }
                if (td.getTypeKeyword() != null && normalizedTarget.equals(td.getTypeKeyword().getText().trim())) {
                    return td;
                }
            }
        }
        for (var includeElem : PsiTreeUtil.findChildrenOfType(file, IncludeElement.class)) {
            if (includeElem.getStringLiteral() == null) {
                continue;
            }
            var targetFile = StvnTypeReference.resolveIncludeFile(includeElem.getStringLiteral());
            if (targetFile != null) {
                var found = resolveTypeDefinitionLinkAcrossHierarchy(targetFile, targetFqni, visitedFiles);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static @Nullable PsiFile resolveIncludeFileByNameAcrossHierarchy(
        PsiFile file,
        String targetFileName,
        Set<PsiFile> visitedFiles
    ) {
        if (!visitedFiles.add(file)) {
            return null;
        }
        if (targetFileName.equals(file.getName())) {
            return file;
        }
        for (var includeElem : PsiTreeUtil.findChildrenOfType(file, IncludeElement.class)) {
            if (includeElem.getStringLiteral() == null) {
                continue;
            }
            var targetFile = StvnTypeReference.resolveIncludeFile(includeElem.getStringLiteral());
            if (targetFile != null) {
                var found = resolveIncludeFileByNameAcrossHierarchy(targetFile, targetFileName, visitedFiles);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    static boolean hasPurePsiConstantValueViolation(ConstantDefinition constDef) {
        Value rhsVal = constDef.getValue();
        SchemaType rhsSchema = constDef.getSchemaType();
        if (rhsVal == null || rhsSchema == null) {
            return true;
        }
        if (isGoverningSchemaUngrounded(rhsVal, rhsSchema) || isGoverningSchemaDegraded(rhsVal, rhsSchema)) {
            return true;
        }
        WrapperSpineValidationResult spine = validateExplicitWrapperSpine(rhsVal, rhsSchema);
        if (spine.invalid()) {
            return true;
        }
        Value leafVal = unwrapExplicitWrapperValue(rhsVal);
        String head = leafVal.getText().trim().split("\\s+")[0];
        if (StvnVocabulary.VAL_NONE.equals(head) || StvnVocabulary.VAL_NONE_SHORT.equals(head)) {
            SchemaType optSchema = unwrapImplicitRightEitherSchemasToOption(
                StvnTypeResolver.resolveBaseTypeInfo(leafVal) != null
                    ? StvnTypeResolver.resolveBaseTypeInfo(leafVal).getSchema()
                    : rhsSchema
            );
            SchemaType unwrappedOpt = unwrapMultiHopNominalSchema(optSchema);
            return unwrappedOpt == null
                || unwrappedOpt.getSchemaConstructor() == null
                || unwrappedOpt.getSchemaConstructor().getSumType() == null
                || !isOptionSumType(unwrappedOpt.getSchemaConstructor().getSumType());
        }
        SchemaType leafSchema = StvnTypeResolver.resolveTerminalPayloadSchema(rhsVal, leafVal);
        if (leafSchema == null) {
            leafSchema = rhsSchema;
        }
        return !evaluateValueComplianceInternal(leafVal, leafSchema).isSatisfied();
    }

    private static @Nullable SchemaType unwrapMultiHopNominalSchema(@Nullable SchemaType schema) {
        SchemaType curr = schema;
        Set<PsiElement> visited = new HashSet<>();
        while (curr != null && curr.getSchemaConstructor() == null && visited.add(curr)) {
            SchemaType next = StvnTypeResolver.resolveNominalSchema(curr);
            if (next == null || next == curr) {
                break;
            }
            curr = next;
        }
        return curr;
    }

    private static @Nullable SchemaType unwrapImplicitRightEitherSchemasToOption(@Nullable SchemaType startSchema) {
        SchemaType curr = startSchema;
        Set<PsiElement> visited = new HashSet<>();
        for (int depth = 0; depth < 16 && curr != null && visited.add(curr); depth++) {
            SchemaType constructed = unwrapMultiHopNominalSchema(curr);
            if (constructed == null) {
                return curr;
            }
            var ctor = constructed.getSchemaConstructor();
            var sum = ctor != null ? ctor.getSumType() : null;
            if (sum == null || isOptionSumType(sum)) {
                return curr;
            }
            if (isEitherSumType(sum)) {
                var branches = PsiTreeUtil.getChildrenOfTypeAsList(sum, SchemaType.class);
                if (branches.size() >= 2) {
                    curr = branches.get(1);
                    continue;
                }
            }
            break;
        }
        return curr;
    }

    private static String appendCoreCodeSuffixHtml(String htmlExplanation, String canonicalCode, String symbolicId) {
        String trimmed = htmlExplanation.stripTrailing();
        if (StvnDiagnosticFormatter.COMPLETE_ATTRIBUTION_SUFFIX_PATTERN.matcher(trimmed).find()) {
            return trimmed;
        }
        if (trimmed.endsWith(".")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1).stripTrailing();
        }
        String prefixed = StvnDiagnosticCodes.PREFIXED_CODE_PATTERN.matcher(symbolicId).matches()
            ? symbolicId
            : canonicalCode + '-' + symbolicId;
        return trimmed + " [" + StvnDiagnosticFormatter.ENCLAVE_CORE + ':' + prefixed + "]";
    }

    private static String appendPluginCodeSuffixHtml(String htmlExplanation, String pluginDiagnosticCode) {
        String trimmed = htmlExplanation.stripTrailing();
        if (StvnDiagnosticFormatter.COMPLETE_ATTRIBUTION_SUFFIX_PATTERN.matcher(trimmed).find()) {
            return trimmed;
        }
        if (trimmed.endsWith(".")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1).stripTrailing();
        }
        String prefixed = StvnDiagnosticCodes.PREFIXED_CODE_PATTERN.matcher(pluginDiagnosticCode).matches()
            ? pluginDiagnosticCode
            : StvnDiagnosticCodes.resolveCanonicalPrefix(pluginDiagnosticCode) + '-' + pluginDiagnosticCode;
        return trimmed + " [" + StvnDiagnosticFormatter.ENCLAVE_PLUGIN + ':' + prefixed + "]";
    }

    private static boolean isSameRootEnum(
        EnumDef declaredEnumDef,
        SchemaType leafSchema,
        StvnSchema.EnumSchema rootEnumIr
    ) {
        EnumDef resolvedLeafRootEnumDef = StvnTypeResolver.resolveRootEnumDef(leafSchema);
        if (resolvedLeafRootEnumDef != null) {
            return resolvedLeafRootEnumDef == declaredEnumDef
                || resolvedLeafRootEnumDef.isEquivalentTo(declaredEnumDef);
        }
        var declaredTd = PsiTreeUtil.getParentOfType(declaredEnumDef, TypeDefinition.class);
        if (declaredTd != null && declaredTd.getTypeKeyword() != null && rootEnumIr.aliasName().isPresent()) {
            String localName = declaredTd.getTypeKeyword().getText().trim();
            var pkg = PsiTreeUtil.getParentOfType(declaredTd, PackageEnclosure.class);
            String declaredIdentity = localName;
            if (pkg != null && pkg.getPackagePath() != null) {
                String pkgText = StvnTrailingSlashInspection.stripTrailingSlashes(pkg.getPackagePath().getText());
                String cleanPkg = pkgText.startsWith(StvnVocabulary.SIGIL_TYPIC) ? pkgText.substring(1) : pkgText;
                String cleanLocal = localName.startsWith(StvnVocabulary.SIGIL_TYPIC) ? localName.substring(1) : localName;
                declaredIdentity = StvnVocabulary.SIGIL_TYPIC + cleanPkg + "/" + cleanLocal;
            }
            return declaredIdentity.equals(rootEnumIr.aliasName().get());
        }
        return false;
    }

    private void appendBodyConstantComplianceSection(
        StringBuilder sb,
        ConstantDefinition constDef,
        @Nullable PsiElement originalElement
    ) {
        if (originalElement == null) {
            return;
        }
        // TB-02 / Safeguard 4.22: Never append Compliance Status to :defs ConstantDefinition LHS identifier hover
        if (constDef.getValueKeyword() != null
                && PsiTreeUtil.isAncestor(constDef.getValueKeyword(), originalElement, false)) {
            return;
        }

        MetadataEntry metaEntry = PsiTreeUtil.getParentOfType(originalElement, MetadataEntry.class, false);
        if (metaEntry != null) {
            appendMetadataFacetConstantComplianceSection(sb, metaEntry, constDef, originalElement);
            return;
        }

        ConstantDefinition callerConst = PsiTreeUtil.getParentOfType(originalElement, ConstantDefinition.class, false);
        if (callerConst != null
                && callerConst != constDef
                && callerConst.getValue() != null
                && PsiTreeUtil.isAncestor(callerConst.getValue(), originalElement, false)) {
            appendDefsRhsConstantUsageComplianceSection(sb, callerConst, constDef, originalElement);
            return;
        }

        if (PsiTreeUtil.getParentOfType(originalElement, BodyEntry.class) == null) {
            return;
        }
        var bodyVal = PsiTreeUtil.getParentOfType(originalElement, Value.class, false);
        if (bodyVal == null || PsiTreeUtil.getParentOfType(bodyVal, BodyEntry.class) == null) {
            return;
        }
        Value slotRootVal = findEnclosingSlotRootValue(bodyVal);
        var rootSlotInfo = StvnTypeResolver.resolveBaseTypeInfo(slotRootVal);
        SchemaType rootSlotSchema = rootSlotInfo != null ? rootSlotInfo.getSchema() : null;
        if (rootSlotSchema == null) {
            return;
        }
        var bodyValInfo = StvnTypeResolver.resolveBaseTypeInfo(bodyVal);
        SchemaType directBodyValSchema = (bodyValInfo != null && bodyValInfo.getSchema() != null)
            ? bodyValInfo.getSchema()
            : rootSlotSchema;
        WrapperSpineValidationResult wrapperCheck = validateExplicitWrapperSpine(slotRootVal, rootSlotSchema);
        SchemaType leafSchema = wrapperCheck.invalid()
            ? (wrapperCheck.failingTargetSchema() != null ? wrapperCheck.failingTargetSchema() : rootSlotSchema)
            : directBodyValSchema;
        if (leafSchema == null) {
            leafSchema = rootSlotSchema;
        }
        var constChain = resolveConstantTerminalValue(constDef);
        if (constChain.cyclic()) {
            String constLabel = bodyVal.getText().trim();
            sb.append("<hr/>");
            sb.append("<b>Compliance Status:</b> <b style=\"color: #").append(getWarningBadgeColorHex()).append(";\">")
              .append("Suspended (Circular Constant)</b><br/>");
            sb.append("Payload compliance evaluation is suspended because constant <code>")
              .append(escapeHtmlBody(constLabel))
              .append("</code> participates in a circular constant definition in <code>")
              .append(StvnVocabulary.KEYWORD_DEFS)
              .append("</code> <code>[")
              .append(StvnDiagnosticFormatter.ENCLAVE_PLUGIN)
              .append(':')
              .append(StvnDiagnosticCodes.WARN_POISONED_CONSTANT_USAGE)
              .append("]</code>.");
            return;
        }
        StvnSchema rawLeafIr = resolveRawLeafIrSchemaForCompliance(bodyVal, leafSchema);
        SchemaType constSchema = constDef.getSchemaType();
        if (rawLeafIr instanceof StvnSchema.PoisonedSchema
                || isGoverningSchemaUngrounded(bodyVal, leafSchema)
                || isGoverningSchemaDegraded(bodyVal, leafSchema)
                || (constSchema != null
                    && !org.stvnadore.plugin.validation.StvnConstantSchemaDisciplineUtil.isInsideLaw2ViolatingConstant(constDef)
                    && (isGoverningSchemaUngrounded(bodyVal, constSchema)
                        || isGoverningSchemaDegraded(bodyVal, constSchema)))) {
            boolean ungrounded = (rawLeafIr instanceof StvnSchema.PoisonedSchema p && p.isUngrounded())
                || isGoverningSchemaUngrounded(bodyVal, leafSchema)
                || (constSchema != null && isGoverningSchemaUngrounded(bodyVal, constSchema));
            appendSuspendedComplianceFooter(sb, leafSchema, ungrounded);
            return;
        }

        String constLabel = bodyVal.getText().trim();
        if (org.stvnadore.plugin.validation.StvnConstantSchemaDisciplineUtil.isInsideLaw2ViolatingConstant(constDef)) {
            sb.append("<hr/>");
            sb.append("<b>Compliance Status:</b> <b style=\"color: #").append(getWarningBadgeColorHex()).append(";\">")
              .append("Suspended (Invalid Constant)</b><br/>");
            sb.append("Payload compliance evaluation is suspended because constant <code>")
              .append(escapeHtmlBody(constLabel))
              .append("</code> has an invalid constant definition in <code>")
              .append(StvnVocabulary.KEYWORD_DEFS)
              .append("</code> <code>[")
              .append(StvnDiagnosticFormatter.ENCLAVE_PLUGIN)
              .append(':')
              .append(StvnDiagnosticCodes.WARN_POISONED_CONSTANT_USAGE)
              .append("]</code>.");
            return;
        }

        List<String> compilerErrs = List.of();
        String exactErr = findExactSpanCompilerErrorMessage(bodyVal, slotRootVal);
        if (exactErr != null) {
            compilerErrs = List.of(exactErr);
        } else if (wrapperCheck.invalid() && wrapperCheck.message() != null) {
            compilerErrs = List.of(wrapperCheck.message());
        } else if (constChain.terminalValue() != null) {
            compilerErrs = collectContainedCompilerErrorMessages(constChain.terminalValue());
        }
        if (compilerErrs.isEmpty()) {
            var coreVal = StvnTypeResolver.resolveCoreValue(bodyVal);
            if (coreVal instanceof StvnValue.StvnErrorValue errVal) {
                compilerErrs = List.of(StvnDiagnosticFormatter.formatCore(errVal.diagnostic()));
            }
        }
        if (compilerErrs.isEmpty()) {
            SchemaType effectiveConstSchema = constSchema != null ? constSchema : constChain.terminalSchema();
            String brandErr = verifyPurePsiConstantNominalBrandCompatibility(
                effectiveConstSchema,
                leafSchema,
                constLabel
            );
            if (brandErr != null) {
                compilerErrs = List.of(brandErr);
            } else if (constChain.terminalValue() != null
                    && effectiveConstSchema != null
                    && resolveNominalBrandFqni(effectiveConstSchema) == null
                    && isBodyPass3Suspended(bodyVal)) {
                var termCheck = evaluateValueComplianceInternal(constChain.terminalValue(), leafSchema);
                if (!termCheck.isSatisfied()) {
                    sb.append("<hr/>");
                    sb.append("<b>Compliance Status:</b> <b style=\"color: #")
                      .append(getViolationBadgeColorHex())
                      .append(";\">In Violation</b>");
                    appendComplianceExplanationHtml(sb, termCheck.detailExplanation(), false);
                    if (!hasPass1LexicalStringFailure(constChain.terminalValue())) {
                        String exemplar = StvnExemplarValueGenerator.generateHoverExemplar(leafSchema, rawLeafIr);
                        if (exemplar != null && !exemplar.isBlank()) {
                            sb.append("<br/><b>Exemplar Value:</b> ").append(StvnStringEscapeHoverSupport.formatCodeSpanHtml(exemplar));
                        }
                    }
                    return;
                }
            }
        }
        if (compilerErrs.isEmpty()
                && constChain.terminalValue() != null
                && constChain.terminalValue().getStringLiteral() != null
                && StvnPsiLiteralEvaluator.decodeStringLiteral(constChain.terminalValue().getStringLiteral().getText(), false).isEmpty()) {
            compilerErrs = List.of(
                StvnDiagnosticFormatter.formatCore(
                    "Malformed string literal in constant definition",
                    "E002",
                    "STVN_SYNTAX_ERROR"
                )
            );
        }
        if (compilerErrs.isEmpty() && StvnTypeResolver.isPoisonedConstantDefinition(constDef)) {
            sb.append("<hr/>");
            sb.append("<b>Compliance Status:</b> <b style=\"color: #").append(getWarningBadgeColorHex()).append(";\">")
              .append("Suspended (Invalid Constant)</b><br/>");
            sb.append("Payload compliance evaluation is suspended because constant <code>")
              .append(escapeHtmlBody(constLabel))
              .append("</code> has an invalid constant definition in <code>")
              .append(StvnVocabulary.KEYWORD_DEFS)
              .append("</code> <code>[")
              .append(StvnDiagnosticFormatter.ENCLAVE_PLUGIN)
              .append(':')
              .append(StvnDiagnosticCodes.WARN_POISONED_CONSTANT_USAGE)
              .append("]</code>.");
            return;
        }
        if (compilerErrs.isEmpty() && isBodyPass3Suspended(bodyVal)) {
            appendSuspendedDocumentErrorsFooter(sb);
            return;
        }
        boolean satisfied = compilerErrs.isEmpty();
        String leafLabel = StvnSchemaFormatter.formatSchema(leafSchema);
        String detail = satisfied
            ? "Constant <code>" + escapeHtmlBody(constLabel)
                + "</code> conforms to slot schema <code>" + escapeHtmlBody(leafLabel) + "</code>"
            : formatMultiViolationMessagesHtml(
                compilerErrs.stream().map(StvnDocumentationProvider::escapeHtmlBody).toList()
            );

        sb.append("<hr/>");
        String colorHex = satisfied ? getSatisfiedBadgeColorHex() : getViolationBadgeColorHex();
        String badge = satisfied ? "Satisfied" : "In Violation";
        sb.append("<b>Compliance Status:</b> <b style=\"color: #").append(colorHex).append(";\">")
          .append(badge).append("</b>");
        appendComplianceExplanationHtml(sb, detail, false);
        boolean lexicalConstFailure = constChain.terminalValue() != null
            && hasPass1LexicalStringFailure(constChain.terminalValue());
        if (!satisfied && !wrapperCheck.invalid() && !lexicalConstFailure) {
            String exemplar = StvnExemplarValueGenerator.generateHoverExemplar(leafSchema, rawLeafIr);
            if (exemplar != null && !exemplar.isBlank()) {
                sb.append("<br/><b>Exemplar Value:</b> ").append(StvnStringEscapeHoverSupport.formatCodeSpanHtml(exemplar));
            }
        }
    }

    private void appendDefsRhsConstantUsageComplianceSection(
        StringBuilder sb,
        ConstantDefinition callerConst,
        ConstantDefinition constDef,
        PsiElement originalElement
    ) {
        if (org.stvnadore.plugin.validation.StvnConstantSchemaDisciplineUtil.isInsideLaw2ViolatingConstant(callerConst)
                || StvnTypeResolver.isPoisonedConstantDefinition(constDef)) {
            return;
        }
        Value usageVal = PsiTreeUtil.getParentOfType(originalElement, Value.class, false);
        Value rootVal = callerConst.getValue();
        if (usageVal == null || rootVal == null) {
            return;
        }
        SchemaType slotSchema = org.stvnadore.plugin.validation.quickfix.StvnPayloadValueQuickFixProvider
            .resolveGoverningSchemaForValue(usageVal);
        if (slotSchema == null) {
            slotSchema = callerConst.getSchemaType();
        }
        if (slotSchema == null) {
            return;
        }

        String usageText = usageVal.getText().trim();
        String errMsg = findExactSpanCompilerErrorMessage(usageVal, rootVal);
        if (errMsg == null) {
            errMsg = verifyPurePsiConstantNominalBrandCompatibility(constDef.getSchemaType(), slotSchema, usageText);
        }
        if (errMsg == null) {
            return;
        }
        sb.append("<hr/>");
        sb.append("<b>Compliance Status:</b> <b style=\"color: #")
          .append(getViolationBadgeColorHex())
          .append(";\">In Violation</b><br/>")
          .append(escapeHtmlBody(errMsg));
        var termChain = resolveConstantTerminalValue(constDef);
        if (termChain.terminalValue() == null || !hasPass1LexicalStringFailure(termChain.terminalValue())) {
            StvnSchema rawIr = resolveRawLeafIrSchemaForCompliance(usageVal, slotSchema);
            String exemplar = StvnExemplarValueGenerator.generateHoverExemplar(slotSchema, rawIr);
            if (exemplar != null && !exemplar.isBlank()) {
                sb.append("<br/><b>Exemplar Value:</b> ").append(StvnStringEscapeHoverSupport.formatCodeSpanHtml(exemplar));
            }
        }
    }

    private void appendMetadataFacetConstantComplianceSection(
        StringBuilder sb,
        MetadataEntry metaEntry,
        ConstantDefinition constDef,
        PsiElement originalElement
    ) {
        if (org.stvnadore.plugin.validation.StvnConstantSchemaDisciplineUtil.isInsideLaw2ViolatingConstant(metaEntry)
                || StvnTypeResolver.isPoisonedConstantDefinition(constDef)) {
            return;
        }
        MetadataValue metaVal = PsiTreeUtil.getParentOfType(originalElement, MetadataValue.class, false);
        PsiElement spanTarget = metaVal != null ? metaVal : originalElement;
        String usageText = spanTarget.getText().trim();
        List<String> spanErrors = collectContainedCompilerErrorMessages(spanTarget);
        String errMsg = spanErrors.isEmpty() ? null : spanErrors.get(0);
        if (errMsg == null) {
            errMsg = StvnTypeResolver.verifyPurePsiMetadataBoundLineageCompatibility(metaEntry, constDef, usageText);
        }
        if (errMsg == null) {
            return; // Safeguard 4.22: omit Compliance Status when metadata facet constant is compliant
        }
        sb.append("<hr/>");
        sb.append("<b>Compliance Status:</b> <b style=\"color: #")
          .append(getViolationBadgeColorHex())
          .append(";\">In Violation</b><br/>")
          .append(escapeHtmlBody(errMsg));
    }

    private void appendSuspendedDocumentErrorsFooter(StringBuilder sb) {
        sb.append("<hr/>");
        sb.append("<b>Compliance Status:</b> <b style=\"color: #").append(getWarningBadgeColorHex()).append(";\">")
          .append("Suspended (Document Errors)</b><br/>");
        sb.append("Payload compliance evaluation is suspended because document header or <code>")
          .append(StvnVocabulary.KEYWORD_DEFS)
          .append("</code> contains errors.");
    }

    private static boolean isBodyPass3Suspended(@Nullable PsiElement contextElement) {
        if (contextElement == null || PsiTreeUtil.getParentOfType(contextElement, BodyEntry.class, false) == null) {
            return false;
        }
        var file = contextElement.getContainingFile();
        if (file == null) {
            return false;
        }
        var snapshot = StvnCompiledDocumentCache.getSnapshot(file);
        return snapshot.document().flatMap(org.stvnadore.core.ir.StvnDocument::payload).isEmpty();
    }

    private static @Nullable String resolveCanonicalPackagedSchemaFqni(@Nullable SchemaType schema) {
        String id = resolveNominalBrandFqni(schema);
        return (id != null && id.length() > 1 && id.substring(1).contains("/")) ? id : null;
    }

    private static @Nullable String resolveNominalBrandFqni(@Nullable SchemaType schema) {
        if (schema == null || schema.getSchemaConstructor() != null || schema.getTypeKeyword() == null) {
            return null;
        }
        var kw = schema.getTypeKeyword();
        String rawName = kw.getText().trim();
        if (StvnVocabulary.isBaseScalarType(rawName)
                || StvnVocabulary.COMPOSITE_CONSTRUCTOR_TYPES.contains(rawName)) {
            return null;
        }
        TypeDefinition td = StvnTypeReference.resolveTypeDefinitionAtContext(kw, rawName);
        if (td != null && td.getTypeKeyword() != null) {
            String localName = td.getTypeKeyword().getText().trim();
            if (localName.length() > 1 && localName.substring(1).contains("/")) {
                return localName;
            }
            var pkg = PsiTreeUtil.getParentOfType(td, PackageEnclosure.class);
            if (pkg != null && pkg.getPackagePath() != null) {
                String pkgText = StvnTrailingSlashInspection.stripTrailingSlashes(pkg.getPackagePath().getText());
                String bareLocal = localName.startsWith(StvnVocabulary.SIGIL_TYPIC) ? localName.substring(1) : localName;
                return pkgText + "/" + bareLocal;
            }
            if (td.getContainingFile() != null && StvnPreludeBridge.isSystemReadOnlySchemaFile(td.getContainingFile())) {
                String pPkg = StvnPreludeBridge.getPreludePackagePath(td);
                String bareLocal = localName.startsWith(StvnVocabulary.SIGIL_TYPIC) ? localName.substring(1) : localName;
                return pPkg + "/" + bareLocal;
            }
            return localName;
        }
        return rawName;
    }

    private static @Nullable String verifyPurePsiConstantNominalBrandCompatibility(
        @Nullable SchemaType effectiveConstSchema,
        SchemaType leafSchema,
        String rawTokenText
    ) {
        if (effectiveConstSchema == null) {
            return null;
        }
        String topConstBrandId = resolveNominalBrandFqni(effectiveConstSchema);
        String topSourceDesc = topConstBrandId != null
            ? "constant '" + rawTokenText + "' of nominal type '" + topConstBrandId + "'"
            : "unbranded constant '" + rawTokenText + "' of type '"
                + StvnSchemaFormatter.formatCleanSchema(effectiveConstSchema) + "'";
        return verifyPurePsiConstantNominalBrandCompatibilityRecursive(
            effectiveConstSchema,
            leafSchema,
            topSourceDesc
        );
    }

    private static @Nullable String verifyPurePsiConstantNominalBrandCompatibilityRecursive(
        @Nullable SchemaType effectiveConstSchema,
        SchemaType leafSchema,
        String topSourceDesc
    ) {
        if (effectiveConstSchema == null) {
            return null;
        }
        String constBrandId = resolveNominalBrandFqni(effectiveConstSchema);
        if (constBrandId != null) {
            // Immediate Brand-Match Halt: once a branded nominal schema matches the slot or an unwrapped
            // target sum branch, succeed immediately without unwrapping inner nominal sum structures.
            if (doesSlotSchemaAcceptNominalBrand(leafSchema, constBrandId, new HashSet<>())) {
                return null;
            }
            String slotBrandId = resolveNominalBrandFqni(leafSchema);
            String tgtName = slotBrandId != null
                ? slotBrandId
                : StvnSchemaFormatter.formatCleanSchema(leafSchema);
            String msg = "Incompatible nominal type: " + topSourceDesc
                + " cannot be assigned to target nominal type '" + tgtName + "'";
            return StvnDiagnosticFormatter.formatCore(
                msg,
                "E027",
                DiagnosticBag.ERR_INCOMPATIBLE_NOMINAL_TYPE
            );
        }

        if (!doesSlotSchemaAcceptNominalBrand(leafSchema, null, new HashSet<>())) {
            String slotBrandId = resolveNominalBrandFqni(leafSchema);
            String tgtName = slotBrandId != null
                ? slotBrandId
                : StvnSchemaFormatter.formatCleanSchema(leafSchema);
            String msg = "Incompatible nominal type: " + topSourceDesc
                + " cannot be assigned to target nominal type '" + tgtName + "'";
            return StvnDiagnosticFormatter.formatCore(
                msg,
                "E027",
                DiagnosticBag.ERR_INCOMPATIBLE_NOMINAL_TYPE
            );
        }
        return verifyCompositeConstantChildBrands(effectiveConstSchema, leafSchema, topSourceDesc, new HashSet<>());
    }

    private static boolean doesSlotSchemaAcceptNominalBrand(
        SchemaType candidateSlotSchema,
        @Nullable String constBrandId,
        Set<String> visitedBrands
    ) {
        String slotBrandId = resolveNominalBrandFqni(candidateSlotSchema);
        if (java.util.Objects.equals(constBrandId, slotBrandId)) {
            return true;
        }
        if (slotBrandId != null && !visitedBrands.add(slotBrandId)) {
            return false;
        }
        if (isCoproductSumSchemaType(candidateSlotSchema)) {
            SchemaType resolved = StvnTypeResolver.resolveNominalSchema(candidateSlotSchema);
            SchemaType target = resolved != null ? resolved : candidateSlotSchema;
            var ctor = target.getSchemaConstructor();
            var sum = ctor != null ? ctor.getSumType() : null;
            if (sum != null && sum.getEnumDef() == null) {
                var branches = PsiTreeUtil.getChildrenOfTypeAsList(sum, SchemaType.class);
                if (isOptionSumType(sum)) {
                    return !branches.isEmpty()
                        && doesSlotSchemaAcceptNominalBrand(branches.get(0), constBrandId, new HashSet<>(visitedBrands));
                }
                if (isEitherSumType(sum)) {
                    return branches.size() >= 2
                        && doesSlotSchemaAcceptNominalBrand(branches.get(1), constBrandId, new HashSet<>(visitedBrands));
                }
                if (isUnionSumType(sum)) {
                    for (var b : branches) {
                        if (doesSlotSchemaAcceptNominalBrand(b, constBrandId, new HashSet<>(visitedBrands))) {
                            return true;
                        }
                    }
                }
            }
        }
        return false;
    }

    private static @Nullable String verifyCompositeConstantChildBrands(
        SchemaType srcSchema,
        SchemaType tgtSchema,
        String topSourceDesc,
        Set<String> visited
    ) {
        String pairKey = srcSchema.getTextOffset() + "->" + tgtSchema.getTextOffset();
        if (!visited.add(pairKey)) {
            return null;
        }
        SchemaType resolvedSrc = StvnTypeResolver.resolveNominalSchema(srcSchema);
        SchemaType effSrc = resolvedSrc != null ? resolvedSrc : srcSchema;
        SchemaType resolvedTgt = StvnTypeResolver.resolveNominalSchema(tgtSchema);
        SchemaType effTgt = resolvedTgt != null ? resolvedTgt : tgtSchema;

        var srcCtor = effSrc.getSchemaConstructor();
        var tgtCtor = effTgt.getSchemaConstructor();
        if (srcCtor == null || tgtCtor == null) {
            return null;
        }
        if (tgtCtor.getSumType() != null && tgtCtor.getSumType().getEnumDef() == null && srcCtor.getSumType() == null) {
            var sum = tgtCtor.getSumType();
            var branches = PsiTreeUtil.getChildrenOfTypeAsList(sum, SchemaType.class);
            if (isOptionSumType(sum) && !branches.isEmpty()) {
                return verifyCompositeConstantChildBrands(srcSchema, branches.get(0), topSourceDesc, visited);
            }
            if (isEitherSumType(sum) && branches.size() >= 2) {
                return verifyCompositeConstantChildBrands(srcSchema, branches.get(1), topSourceDesc, visited);
            }
            if (isUnionSumType(sum)) {
                String firstErr = null;
                for (var b : branches) {
                    String err = verifyCompositeConstantChildBrands(srcSchema, b, topSourceDesc, new HashSet<>(visited));
                    if (err == null) {
                        return null;
                    }
                    if (firstErr == null) {
                        firstErr = err;
                    }
                }
                return firstErr;
            }
        }
        if (srcCtor.getProductType() != null && tgtCtor.getProductType() != null) {
            var sSlots = srcCtor.getProductType().getSchemaTypeList();
            var tSlots = tgtCtor.getProductType().getSchemaTypeList();
            int n = Math.min(sSlots.size(), tSlots.size());
            for (int i = 0; i < n; i++) {
                String err = verifyPurePsiConstantNominalBrandCompatibilityRecursive(sSlots.get(i), tSlots.get(i), topSourceDesc);
                if (err != null) return err;
            }
        } else if (srcCtor.getCollectionType() != null && tgtCtor.getCollectionType() != null) {
            var sArgs = srcCtor.getCollectionType().getSchemaTypeList();
            var tArgs = tgtCtor.getCollectionType().getSchemaTypeList();
            int n = Math.min(sArgs.size(), tArgs.size());
            for (int i = 0; i < n; i++) {
                String err = verifyPurePsiConstantNominalBrandCompatibilityRecursive(sArgs.get(i), tArgs.get(i), topSourceDesc);
                if (err != null) return err;
            }
        } else if (srcCtor.getSumType() != null && tgtCtor.getSumType() != null) {
            var sBranches = PsiTreeUtil.getChildrenOfTypeAsList(srcCtor.getSumType(), SchemaType.class);
            var tBranches = PsiTreeUtil.getChildrenOfTypeAsList(tgtCtor.getSumType(), SchemaType.class);
            int n = Math.min(sBranches.size(), tBranches.size());
            for (int i = 0; i < n; i++) {
                String err = verifyPurePsiConstantNominalBrandCompatibilityRecursive(sBranches.get(i), tBranches.get(i), topSourceDesc);
                if (err != null) return err;
            }
        }
        return null;
    }

    private void appendSuspendedComplianceFooter(StringBuilder sb, SchemaType leafSchema, boolean ungrounded) {
        String badge = ungrounded ? "Suspended (Ungrounded Schema)" : "Suspended (Degraded Schema)";
        String schemaLabel = StvnSchemaFormatter.formatSchema(leafSchema);
        sb.append("<hr/>");
        sb.append("<b>Compliance Status:</b> <b style=\"color: #").append(getWarningBadgeColorHex()).append(";\">")
          .append(badge).append("</b><br/>");
        sb.append("Payload compliance evaluation is suspended because governing schema <code>")
          .append(escapeHtmlBody(schemaLabel))
          .append("</code> contains errors in <code>")
          .append(StvnVocabulary.KEYWORD_DEFS)
          .append("</code>.");
    }

    private static boolean isDiagnosticForActiveFile(
        PsiFile file,
        StvnDiagnostic diag,
        String activeNormalizedPath
    ) {
        if (diag.sourcePath().isEmpty()) {
            return true;
        }
        String diagPath = StvnSchemaFlattener.normalizePath(diag.sourcePath().get());
        if (!activeNormalizedPath.isEmpty()) {
            return diagPath.equals(activeNormalizedPath);
        }
        var virtualFile = file.getVirtualFile();
        if (virtualFile == null) {
            return true;
        }
        String vfPath = StvnSchemaFlattener.normalizePath(virtualFile.getPath());
        String strippedVf = vfPath.replaceFirst("^/+", "");
        return diagPath.equals(vfPath)
            || (!strippedVf.isEmpty() && diagPath.endsWith("/" + strippedVf));
    }

    private static @Nullable String findExactSpanCompilerErrorMessage(Value targetVal, Value slotRootVal) {
        var file = targetVal.getContainingFile();
        if (file == null) {
            return null;
        }
        var snapshot = StvnCompiledDocumentCache.getSnapshot(file);
        String activeNormalizedPath = snapshot.normalizedDocPath();
        var targetRange = targetVal.getTextRange();
        var rootRange = slotRootVal.getTextRange();
        for (var diag : snapshot.diagnostics()) {
            if (diag.severity() != StvnDiagnostic.DiagnosticSeverity.ERROR) {
                continue;
            }
            if (!isDiagnosticForActiveFile(file, diag, activeNormalizedPath)) {
                continue;
            }
            if (targetRange != null
                    && diag.startOffset() == targetRange.getStartOffset()
                    && diag.endOffset() == targetRange.getEndOffset()) {
                return StvnDiagnosticFormatter.formatCore(diag);
            }
            if (rootRange != null
                    && slotRootVal != targetVal
                    && diag.startOffset() == rootRange.getStartOffset()
                    && diag.endOffset() == rootRange.getEndOffset()) {
                return StvnDiagnosticFormatter.formatCore(diag);
            }
            if (matchesWrapperTagSpanAlongSpine(slotRootVal, targetVal, diag.startOffset(), diag.endOffset())) {
                return StvnDiagnosticFormatter.formatCore(diag);
            }
        }
        return null;
    }

    private static boolean matchesWrapperTagSpanAlongSpine(
        Value slotRootVal,
        Value targetVal,
        int diagStart,
        int diagEnd
    ) {
        if (diagEnd <= diagStart) {
            return false;
        }
        Value curr = slotRootVal;
        for (int depth = 0; depth < 16 && curr != null; depth++) {
            PsiElement wrapper = curr.getExplicitUnionValue() != null
                ? curr.getExplicitUnionValue()
                : (curr.getExplicitEitherValue() != null
                    ? curr.getExplicitEitherValue()
                    : curr.getExplicitOptionValue());
            if (wrapper == null) {
                break;
            }
            var tagChild = wrapper.getFirstChild();
            if (tagChild != null) {
                var tagRange = tagChild.getTextRange();
                if (tagRange != null
                        && diagStart == tagRange.getStartOffset()
                        && diagEnd == tagRange.getEndOffset()) {
                    return true;
                }
            }
            if (curr == targetVal) {
                break;
            }
            if (curr.getExplicitUnionValue() != null) {
                curr = curr.getExplicitUnionValue().getValue();
            } else if (curr.getExplicitEitherValue() != null) {
                curr = curr.getExplicitEitherValue().getValue();
            } else if (curr.getExplicitOptionValue() != null) {
                curr = curr.getExplicitOptionValue().getValue();
            } else {
                break;
            }
        }
        return false;
    }

    private static List<String> collectContainedCompilerErrorMessages(PsiElement element) {
        var file = element.getContainingFile();
        var range = element.getTextRange();
        if (file == null || range == null) {
            return List.of();
        }
        var snapshot = StvnCompiledDocumentCache.getSnapshot(file);
        String activeNormalizedPath = snapshot.normalizedDocPath();
        Set<String> messages = new LinkedHashSet<>();
        for (var diag : snapshot.diagnostics()) {
            if (diag.severity() != StvnDiagnostic.DiagnosticSeverity.ERROR) {
                continue;
            }
            if (!isDiagnosticForActiveFile(file, diag, activeNormalizedPath)) {
                continue;
            }
            if (diag.startOffset() >= range.getStartOffset()
                    && diag.endOffset() <= range.getEndOffset()
                    && diag.endOffset() > diag.startOffset()) {
                messages.add(StvnDiagnosticFormatter.formatCore(diag));
            }
        }
        return List.copyOf(messages);
    }

    private static List<String> collectContainedCompilerErrorHtmlItems(
            PsiElement element,
            @Nullable Integer hoveredOffset
    ) {
        var file = element.getContainingFile();
        var range = element.getTextRange();
        if (file == null || range == null) {
            return List.of();
        }
        var snapshot = StvnCompiledDocumentCache.getSnapshot(file);
        String activeNormalizedPath = snapshot.normalizedDocPath();
        List<StvnDiagnostic> matched = new ArrayList<>();
        for (var diag : snapshot.diagnostics()) {
            if (diag.severity() != StvnDiagnostic.DiagnosticSeverity.ERROR) {
                continue;
            }
            if (!isDiagnosticForActiveFile(file, diag, activeNormalizedPath)) {
                continue;
            }
            if (diag.startOffset() >= range.getStartOffset()
                    && diag.endOffset() <= range.getEndOffset()
                    && diag.endOffset() > diag.startOffset()) {
                matched.add(diag);
            }
        }
        if (matched.isEmpty()) {
            return List.of();
        }
        boolean multiError = matched.size() >= 2;
        List<String> focusedFirst = new ArrayList<>();
        Set<String> rest = new LinkedHashSet<>();
        for (var diag : matched) {
            String escaped = escapeHtmlBody(StvnDiagnosticFormatter.formatCore(diag));
            if (multiError
                    && hoveredOffset != null
                    && hoveredOffset >= diag.startOffset()
                    && hoveredOffset < diag.endOffset()
                    && focusedFirst.isEmpty()) {
                focusedFirst.add("<b>" + escaped + "</b>");
            } else {
                rest.add(escaped);
            }
        }
        List<String> out = new ArrayList<>(focusedFirst.size() + rest.size());
        out.addAll(focusedFirst);
        out.addAll(rest);
        return out;
    }

    private static String formatMultiViolationMessagesHtml(List<String> htmlItems) {
        if (htmlItems.isEmpty()) {
            return "";
        }
        if (htmlItems.size() == 1) {
            return htmlItems.get(0);
        }
        return "<ul style=\"margin-top: 4px; margin-bottom: 2px; padding-left: 18px;\"><li>"
            + String.join("</li><li>", htmlItems)
            + "</li></ul>";
    }

    private static void appendComplianceExplanationHtml(
            StringBuilder sb,
            String detailHtml,
            boolean trailingBreakForSingleLine
    ) {
        if (detailHtml.startsWith("<ul")) {
            sb.append(detailHtml);
        } else {
            sb.append("<br/>").append(detailHtml);
            if (trailingBreakForSingleLine) {
                sb.append("<br/>");
            }
        }
    }

    private static boolean hasPass1LexicalStringFailure(@Nullable Value targetVal) {
        if (targetVal == null) {
            return false;
        }
        Value checkVal = unwrapExplicitWrapperValue(targetVal);
        StringLiteral strLit = checkVal.getStringLiteral();
        if (strLit == null && checkVal.getValueKeyword() != null) {
            var ref = checkVal.getValueKeyword().getReference();
            var resolved = ref != null ? ref.resolve() : new StvnConstantReference(checkVal.getValueKeyword()).resolve();
            ConstantDefinition cd = StvnPsiUtils.resolveTargetConstantDefinition(resolved);
            if (cd != null) {
                var chain = resolveConstantTerminalValue(cd);
                if (chain.terminalValue() != null) {
                    checkVal = unwrapExplicitWrapperValue(chain.terminalValue());
                    strLit = checkVal.getStringLiteral();
                }
            }
        }
        if (strLit == null) {
            return false;
        }
        String rawText = strLit.getText();
        if (!rawText.startsWith("\"\"\"")
                && StvnPsiLiteralEvaluator.decodeStringLiteral(rawText, false).isEmpty()) {
            return true;
        }
        var file = strLit.getContainingFile();
        var range = strLit.getTextRange();
        if (file == null || range == null) {
            return false;
        }
        var snapshot = StvnCompiledDocumentCache.getSnapshot(file);
        String activeNormalizedPath = snapshot.normalizedDocPath();
        for (var diag : snapshot.diagnostics()) {
            if (diag.severity() != StvnDiagnostic.DiagnosticSeverity.ERROR
                    || !isDiagnosticForActiveFile(file, diag, activeNormalizedPath)) {
                continue;
            }
            if (diag.startOffset() >= range.getStartOffset() && diag.endOffset() <= range.getEndOffset()) {
                String canon = diag.canonicalCode().orElse("");
                String sym = diag.symbolicId().orElse("");
                if ("E001".equals(canon)
                        || DiagnosticBag.ERR_FORBIDDEN_RAW_CHARACTER.equals(sym)
                        || DiagnosticBag.ERR_UNPAIRED_SURROGATE.equals(sym)
                        || DiagnosticBag.ERR_TAB_CHARACTER_FORBIDDEN.equals(sym)
                        || "E002".equals(canon)
                        || "STVN_SYNTAX_ERROR".equals(sym)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String formatFloatActiveRepresentationHtml(
            @Nullable SchemaType schemaType,
            @Nullable TypeDefinition typeDef,
            @Nullable StvnSchema irSchema
    ) {
        StvnSchema unwrappedIr = unwrapPoisonedSchema(irSchema);
        boolean hasExplicitSize64 = hasExplicitFloatSize64Psi(schemaType, typeDef);
        if (unwrappedIr instanceof StvnSchema.FloatSchema fs) {
            return switch (fs.representation()) {
                case EXACT_DECIMAL -> "<b>Representation:</b> <code>Arbitrary-precision decimal ('#exact')</code><br/>";
                case IEEE_32 -> "<b>Representation:</b> <code>32-bit IEEE-754 single precision ('#size 32')</code><br/>";
                case IEEE_64 -> hasExplicitSize64
                    ? "<b>Representation:</b> <code>64-bit IEEE-754 double precision</code> (<code>#size 64</code> &mdash; omit <code>#size 64</code> to avoid <code>W003</code>)<br/>"
                    : "<b>Representation:</b> <code>64-bit IEEE-754 double precision (implicit default &mdash; omit '#size 64' to avoid W003)</code><br/>";
            };
        }
        var lineageMeta = StvnExemplarValueGenerator.extractLineageMetadata(schemaType);
        if (lineageMeta.containsKey(StvnVocabulary.FACET_KW_EXACT)) {
            return "<b>Representation:</b> <code>Arbitrary-precision decimal ('#exact')</code><br/>";
        }
        String rawSize = lineageMeta.get(StvnVocabulary.FACET_KW_SIZE);
        if ("32".equals(rawSize)) {
            return "<b>Representation:</b> <code>32-bit IEEE-754 single precision ('#size 32')</code><br/>";
        }
        if ("64".equals(rawSize) || hasExplicitSize64) {
            return "<b>Representation:</b> <code>64-bit IEEE-754 double precision</code> (<code>#size 64</code> &mdash; omit <code>#size 64</code> to avoid <code>W003</code>)<br/>";
        }
        return "<b>Representation:</b> <code>64-bit IEEE-754 double precision (implicit default &mdash; omit '#size 64' to avoid W003)</code><br/>";
    }

    private static boolean hasExplicitFloatSize64Psi(@Nullable SchemaType schemaType, @Nullable TypeDefinition typeDef) {
        if (schemaType != null && schemaType.getMetadataMap() != null) {
            for (var entry : schemaType.getMetadataMap().getMetadataEntryList()) {
                String txt = entry.getText().trim();
                if (txt.equals(StvnVocabulary.FACET_KW_SIZE + " 64")) {
                    return true;
                }
            }
        }
        if (typeDef != null && typeDef.getSchemaType() != null && typeDef.getSchemaType() != schemaType) {
            return hasExplicitFloatSize64Psi(typeDef.getSchemaType(), null);
        }
        return false;
    }

    private static String formatFloatThreeModeGuidanceHtml() {
        return "<b>Representation Modes:</b> Default 64-bit IEEE-754 (omit <code>#size</code> and <code>#exact</code>) &bull; "
            + "32-bit IEEE-754 (<code>{ #size 32 } :Float</code>) &bull; "
            + "Arbitrary-precision decimal (<code>{ #exact } :Float</code>)<br/>";
    }

    private @Nullable String buildTemporalValueHoverDoc(Value value, @Nullable SchemaType explicitSchema) {
        if (PsiTreeUtil.getParentOfType(value, BodyEntry.class, ConstantDefinition.class) == null) {
            return null;
        }
        SchemaType schema = explicitSchema;
        if (schema == null) {
            var info = StvnTypeResolver.resolveBaseTypeInfo(value);
            schema = info != null ? info.getSchema() : null;
        }
        if (schema == null) {
            return null;
        }
        Value targetLiteral = value;
        if (value.getValueKeyword() != null) {
            var ref = value.getValueKeyword().getReference();
            var resolved = ref != null ? ref.resolve() : new StvnConstantReference(value.getValueKeyword()).resolve();
            ConstantDefinition cd = StvnPsiUtils.resolveTargetConstantDefinition(resolved);
            if (cd == null) {
                cd = StvnPsiLiteralEvaluator.resolveConstantDefinition(value, value.getValueKeyword().getText().trim());
            }
            if (cd != null) {
                var chain = resolveConstantTerminalValue(cd);
                if (chain.terminalValue() != null) {
                    targetLiteral = chain.terminalValue();
                }
            }
        }
        String details = renderTemporalPreviewDetails(targetLiteral, schema, value.getProject());
        return details != null ? "<br/>" + details : null;
    }

    private @Nullable String renderTemporalPreviewDetails(
        @Nullable Value literalValue,
        SchemaType schemaType,
        com.intellij.openapi.project.Project project
    ) {
        var baseType = resolveBaseTypeString(schemaType, new HashSet<>());
        if (StvnVocabulary.TYPE_TIME_EPOCH.equals(baseType)) {
            String scale = extractScaleFlag(schemaType);
            var sb = new StringBuilder();
            sb.append("<nobr><b>Temporal Scale:</b> <code>{ ").append(scale).append(" } ")
              .append(StvnVocabulary.TYPE_TIME_EPOCH).append("</code></nobr><br/>");
            if (literalValue == null || literalValue.getIntegerLiteral() == null) {
                return sb.toString();
            }
            var settings = StvnSettings.getInstance(project);
            var hourFormat = settings.getState().timeEpochHourFormat;
            var result = StvnTimeEpochFormatter.format(literalValue.getIntegerLiteral().getText().trim(), scale, hourFormat);
            if (result.isoUtcPreview() != null) {
                sb.append("<b>UTC Preview:</b> <code>").append(result.isoUtcPreview()).append("</code><br/>");
            }
            sb.append("<b>UTC Time:</b> ").append(result.formattedUtc());
            if (settings.getState().showEpochMagnitudeWarnings && (result.isCivilWindowViolation() || result.isMagnitudeMismatch())) {
                sb.append("<br/><br/>");
                sb.append("""
                    <div style="padding: 6px 10px; border-left: 4px solid #F5A623; background-color: rgba(245, 166, 35, 0.12); color: #D68910; margin-top: 6px; border-radius: 2px; font-family: sans-serif;">
                        <b style="font-size: 1.05em;">&#9888; Suspicious Epoch Magnitude Warning</b><br/>
                    """);
                if (result.isCivilWindowViolation() && result.year() != null) {
                    sb.append(String.format("Computed year <b>%d</b> falls outside civil window [1900, 2100].<br/>", result.year()));
                }
                if (result.isMagnitudeMismatch()) {
                    sb.append(String.format("Literal has %s, but declared scale is <b>%s</b> (expected %s).",
                        result.detectedBandDescription(), scale, result.expectedBandDescription()));
                }
                sb.append("</div>");
            } else {
                sb.append("<br/>");
            }
            return sb.toString();
        }

        if (StvnVocabulary.TYPE_DATE_TIME.equals(baseType)) {
            var irSchema = StvnTypeResolver.resolveIrSchema(schemaType);
            StvnSchema.DateTimeMode mode = irSchema instanceof StvnSchema.DateTimeSchema dt
                ? dt.mode()
                : extractDateTimeModeFromPsiChain(schemaType, new HashSet<>());
            if (mode == null) {
                return null;
            }
            String modeFlag = switch (mode) {
                case OFFSET -> StvnVocabulary.FACET_KW_OFFSET;
                case ZONED -> StvnVocabulary.FACET_KW_ZONED;
                case AUDITED -> StvnVocabulary.FACET_KW_AUDITED;
            };
            var sb = new StringBuilder();
            sb.append("<nobr><b>Temporal Mode:</b> <code>{ ").append(modeFlag).append(" } ")
              .append(StvnVocabulary.TYPE_DATE_TIME).append("</code></nobr><br/>");
            if (literalValue != null && literalValue.getStringLiteral() != null) {
                String rawQuoted = literalValue.getStringLiteral().getText().trim();
                if (StvnCompiler.validateDateTimeLiteral(rawQuoted, mode).isEmpty()) {
                    String unescapedIso = StvnPsiLiteralEvaluator.decodeStringLiteral(rawQuoted, false).orElse(null);
                    if (unescapedIso != null) {
                        Instant instant = parseValidatedDateTimeInstant(unescapedIso, mode);
                        if (instant != null) {
                            var hourFormat = StvnSettings.getInstance(project).getState().timeEpochHourFormat;
                            sb.append("<b>UTC Preview:</b> <code>")
                              .append(StvnTimeEpochFormatter.formatInstantIsoUtc(instant))
                              .append("</code><br/>");
                            sb.append("<b>UTC Time:</b> ")
                              .append(StvnTimeEpochFormatter.formatInstantHumanUtc(instant, hourFormat))
                              .append("<br/>");
                        }
                    }
                }
            }
            return sb.toString();
        }
        return null;
    }

    private static String extractScaleFlag(SchemaType schemaType) {
        return extractScaleFlag(schemaType, new HashSet<>());
    }

    private static String extractScaleFlag(SchemaType schemaType, Set<PsiElement> visited) {
        if (!visited.add(schemaType)) {
            return StvnVocabulary.FACET_KW_SCALE_MS;
        }
        var metaMap = schemaType.getMetadataMap();
        if (metaMap != null) {
            for (var entry : metaMap.getMetadataEntryList()) {
                var text = entry.getText().trim();
                if (text.equals(StvnVocabulary.FACET_KW_SCALE_S) || text.equals(StvnVocabulary.FACET_KW_SCALE_MS)
                    || text.equals(StvnVocabulary.FACET_KW_SCALE_US) || text.equals(StvnVocabulary.FACET_KW_SCALE_NS)) {
                    return text;
                }
            }
        }
        var kw = schemaType.getTypeKeyword();
        if (kw != null) {
            var td = StvnTypeReference.resolveTypeDefinitionAtContext(kw, kw.getText().trim());
            if (td != null) {
                if (td.getMetadataMap() != null) {
                    for (var entry : td.getMetadataMap().getMetadataEntryList()) {
                        var text = entry.getText().trim();
                        if (text.equals(StvnVocabulary.FACET_KW_SCALE_S) || text.equals(StvnVocabulary.FACET_KW_SCALE_MS)
                            || text.equals(StvnVocabulary.FACET_KW_SCALE_US) || text.equals(StvnVocabulary.FACET_KW_SCALE_NS)) {
                            return text;
                        }
                    }
                }
                if (td.getSchemaType() != null) {
                    return extractScaleFlag(td.getSchemaType(), visited);
                }
            }
        }
        return StvnVocabulary.FACET_KW_SCALE_MS;
    }

    private static @Nullable String resolveBaseTypeString(SchemaType schemaType, Set<String> visited) {
        var constructor = schemaType.getSchemaConstructor();
        if (constructor != null) {
            var atomic = constructor.getAtomicType();
            if (atomic != null) {
                return atomic.getText().trim();
            }
            return constructor.getText().trim();
        }
        var kw = schemaType.getTypeKeyword();
        if (kw != null) {
            var text = kw.getText().trim();
            if (StvnVocabulary.TYPE_TIME_EPOCH.equals(text) || StvnVocabulary.isBaseScalarType(text)) {
                return text;
            }
            if (!visited.add(text)) {
                return null;
            }
            var td = StvnTypeReference.resolveTypeDefinitionAtContext(kw, text);
            if (td != null && td.getSchemaType() != null) {
                return resolveBaseTypeString(td.getSchemaType(), visited);
            }
        }
        return null;
    }

    private @Nullable String resolveChainedTypeDocumentation(
            org.stvnadore.psi.UseMapAlias alias,
            String remoteName,
            String targetNamespace,
            @Nullable PsiElement originalElement
    ) {
        boolean isPrelude = ":org/stvnadore/prelude".equals(targetNamespace)
            || targetNamespace.startsWith(":org/stvnadore/prelude/")
            || remoteName.startsWith(":org/stvnadore/prelude/");

        if (isPrelude) {
            var specDoc = getBuiltInSpecificationDoc(remoteName);
            if (specDoc != null) {
                return specDoc;
            }
            var preludeDoc = getBuiltInPreludeDoc(remoteName);
            if (preludeDoc != null) {
                return preludeDoc;
            }
            var preludeDef = StvnPreludeBridge.resolvePreludeTypeDefinition(alias.getProject(), remoteName);
            if (preludeDef != null) {
                return buildTargetDocumentation(preludeDef, originalElement);
            }
            return null;
        }
        if (org.stvnadore.core.stdlib.StvnRepoApi.isRepoApiPackageTarget(targetNamespace)
                || org.stvnadore.core.stdlib.StvnRepoApi.isRepoApiSymbolFqni(remoteName)) {
            var bareRemote = remoteName.startsWith(StvnVocabulary.SIGIL_TYPIC) ? remoteName.substring(1) : remoteName;
            var repoFqni = remoteName.contains("/") ? remoteName : (targetNamespace + "/" + bareRemote);
            var repoDef = StvnPreludeBridge.resolveRepoApiTypeDefinition(alias.getProject(), repoFqni);
            if (repoDef != null) {
                return buildTargetDocumentation(repoDef, originalElement);
            }
            return null;
        }

        var file = alias.getContainingFile();
        if (file != null) {
            var bareRemote = remoteName.startsWith(StvnVocabulary.SIGIL_TYPIC) ? remoteName.substring(1) : remoteName;
            var fqni = targetNamespace + "/" + bareRemote;
            var resolved = StvnTypeReference.resolveTypeInFile(file, fqni, new HashSet<>());
            if (resolved == null) {
                resolved = StvnTypeReference.resolveTypeInFile(file, remoteName, new HashSet<>());
            }
            var targetTypeDef = StvnPsiUtils.resolveTargetTypeDefinition(resolved);
            if (targetTypeDef != null) {
                return buildTargetDocumentation(targetTypeDef, originalElement);
            }
        }
        return null;
    }

    private @Nullable String resolveChainedConstantDocumentation(
            org.stvnadore.psi.UseMapAlias alias,
            String remoteName,
            String targetNamespace,
            @Nullable PsiElement originalElement
    ) {
        var file = alias.getContainingFile();
        if (file != null) {
            var fqni = StvnConstantReference.buildPackageConstantFqni(targetNamespace, remoteName);
            var resolved = StvnConstantReference.resolveConstantInFile(file, fqni, new HashSet<>());
            if (resolved == null) {
                resolved = StvnConstantReference.resolveConstantInFile(file, remoteName, new HashSet<>());
            }
            var targetConstDef = StvnPsiUtils.resolveTargetConstantDefinition(resolved);
            if (targetConstDef != null) {
                return buildTargetDocumentation(targetConstDef, originalElement);
            }
        }
        return null;
    }

    private static @Nullable StvnSchema resolveNearestNonPoisonedAncestorIr(TypeDefinition startDef) {
        var visited = new HashSet<PsiElement>();
        TypeDefinition cursor = startDef;
        while (cursor != null && visited.add(cursor)) {
            var schemaType = cursor.getSchemaType();
            if (schemaType == null || schemaType.getTypeKeyword() == null) {
                return null;
            }
            var kw = schemaType.getTypeKeyword();
            String parentAlias = kw.getText().trim();
            if (StvnVocabulary.isBaseScalarType(parentAlias)
                    || StvnVocabulary.COMPOSITE_CONSTRUCTOR_TYPES.contains(parentAlias)) {
                return null;
            }
            var parentDef = StvnTypeReference.resolveTypeDefinitionAtContext(kw, parentAlias);
            if (parentDef == null || parentDef == cursor) {
                var byAlias = StvnTypeResolver.resolveIrSchemaAtContext(kw, parentAlias);
                if (byAlias instanceof StvnSchema.PoisonedSchema p) {
                    return p.bestEffortFallback().orElse(null);
                }
                return byAlias;
            }
            var parentRawIr = StvnTypeResolver.resolveNominalIrSchema(parentDef);
            if (parentRawIr instanceof StvnSchema.PoisonedSchema p) {
                if (p.bestEffortFallback().isPresent()) {
                    return p.bestEffortFallback().get();
                }
            } else if (parentRawIr != null) {
                return parentRawIr;
            }
            cursor = parentDef;
        }
        return null;
    }

    private static @Nullable String buildEffectiveFacetsTable(TypeDefinition typeDef) {
        return buildEffectiveFacetsTable(typeDef, null);
    }

    private static @Nullable String buildEffectiveFacetsTable(
        TypeDefinition typeDef,
        @Nullable PsiElement originalElement
    ) {
        var rawIr = StvnTypeResolver.resolveNominalIrSchema(typeDef);
        StvnSchema irSchema = (rawIr instanceof StvnSchema.PoisonedSchema p)
            ? p.bestEffortFallback().orElse(null)
            : rawIr;
        if (irSchema == null) {
            irSchema = resolveNearestNonPoisonedAncestorIr(typeDef);
        }

        var keyword = typeDef.getTypeKeyword();
        var currentAlias = (keyword != null) ? keyword.getText().trim() : ":Type";
        String baseType;
        if (irSchema != null) {
            baseType = StvnSchemaFormatter.formatCleanIrSchema(irSchema);
        } else {
            var terminal = resolveTerminalSchemaType(typeDef, new HashSet<>());
            baseType = terminal != null && terminal.getSchemaConstructor() != null
                ? StvnSchemaFormatter.formatCleanSchema(terminal)
                : (typeDef.getSchemaType() != null && typeDef.getSchemaType().getSchemaConstructor() != null
                    ? StvnSchemaFormatter.formatCleanSchema(typeDef.getSchemaType())
                    : "");
        }

        var trace = (keyword != null) ? StvnTypeReference.extractResolutionTrace(keyword) : List.<String>of();

        record FacetRow(String tag, String effectiveValue, String origin, String status) {}
        var rows = new ArrayList<FacetRow>();

        var declaredMeta = typeDef.getMetadataMap();
        if (declaredMeta == null && typeDef.getSchemaType() != null) {
            declaredMeta = typeDef.getSchemaType().getMetadataMap();
        }

        var file = typeDef.getContainingFile();
        var invalidFacetTags = collectInvalidFacetTagsForTypeDef(typeDef, file, declaredMeta, currentAlias, baseType);
        String declaredMinSize = null;
        String declaredMaxSize = null;
        String declaredSize = null;
        String declaredPreserveIndent = null;
        if (declaredMeta != null) {
            for (var entry : declaredMeta.getMetadataEntryList()) {
                var txt = entry.getText().trim();
                if (hasExactFacetTag(txt, StvnVocabulary.FACET_KW_MIN_SIZE)) {
                    var parts = txt.split("\\s+");
                    if (parts.length >= 2) declaredMinSize = parts[1];
                } else if (hasExactFacetTag(txt, StvnVocabulary.FACET_KW_MAX_SIZE)) {
                    var parts = txt.split("\\s+");
                    if (parts.length >= 2) declaredMaxSize = parts[1];
                } else if (hasExactFacetTag(txt, StvnVocabulary.FACET_KW_SIZE)) {
                    var parts = txt.split("\\s+");
                    if (parts.length >= 2) declaredSize = parts[1];
                } else if (hasExactFacetTag(txt, StvnVocabulary.FACET_KW_PRESERVE_INDENT)) {
                    var parts = txt.split("\\s+");
                    if (parts.length >= 2) declaredPreserveIndent = parts[1];
                }
            }
        }

        boolean isExactFloat = false;
        if (irSchema != null) {
            switch (irSchema) {
                case StvnSchema.IntSchema i -> {
                    if (i.unsigned()) {
                        String uStatus = invalidFacetTags.contains(StvnVocabulary.FACET_KW_UNSIGNED) ? "Invalid" : "Active";
                        rows.add(new FacetRow(StvnVocabulary.FACET_KW_UNSIGNED, StvnVocabulary.VAL_TRUE, "Declared", uStatus));
                    }
                    if (declaredSize != null
                            || !i.bitWidth().equals(StvnVocabulary.DEFAULT_INT_BIT_WIDTH)
                            || hasFacetInLineage(typeDef, trace, StvnVocabulary.FACET_NAME_SIZE)) {
                        String eff = declaredSize != null ? declaredSize : i.bitWidth().toString();
                        var originInfo = resolveFacetOrigin(typeDef, trace, currentAlias, baseType, StvnVocabulary.FACET_NAME_SIZE);
                        String status = invalidFacetTags.contains(StvnVocabulary.FACET_KW_SIZE) ? "Invalid" : originInfo.status();
                        rows.add(new FacetRow(StvnVocabulary.FACET_KW_SIZE, eff, originInfo.origin(), status));
                    }
                    if (i.explicitMinIncl().isPresent()) {
                        String status = invalidFacetTags.contains(StvnVocabulary.FACET_KW_MIN_INCL) ? "Invalid" : "Active";
                        rows.add(new FacetRow(StvnVocabulary.FACET_KW_MIN_INCL, i.explicitMinIncl().get().toString(), "Declared", status));
                    }
                    if (i.explicitMaxExcl().isPresent()) {
                        String status = invalidFacetTags.contains(StvnVocabulary.FACET_KW_MAX_EXCL) ? "Invalid" : "Active";
                        rows.add(new FacetRow(StvnVocabulary.FACET_KW_MAX_EXCL, i.explicitMaxExcl().get().toString(), "Declared", status));
                    }
                }
                case StvnSchema.FloatSchema f -> {
                    if (f.representation() == StvnSchema.FloatRepresentation.EXACT_DECIMAL) {
                        isExactFloat = true;
                        String exStatus = invalidFacetTags.contains(StvnVocabulary.FACET_KW_EXACT) ? "Invalid" : "Active";
                        rows.add(new FacetRow(StvnVocabulary.FACET_KW_EXACT, StvnVocabulary.VAL_TRUE, "Declared", exStatus));
                        if (declaredMaxSize != null
                                || !f.exactMaxDigits().equals(StvnVocabulary.DEFAULT_MAX_SIZE)
                                || hasFacetInLineage(typeDef, trace, StvnVocabulary.FACET_NAME_MAX_SIZE)) {
                            String eff = declaredMaxSize != null ? declaredMaxSize : f.exactMaxDigits().toString();
                            var originInfo = resolveFacetOrigin(typeDef, trace, currentAlias, baseType, StvnVocabulary.FACET_NAME_MAX_SIZE);
                            String status = invalidFacetTags.contains(StvnVocabulary.FACET_KW_MAX_SIZE) ? "Invalid" : originInfo.status();
                            rows.add(new FacetRow(StvnVocabulary.FACET_KW_MAX_SIZE, eff, originInfo.origin(), status));
                        }
                    } else if (declaredSize != null
                            || f.representation() == StvnSchema.FloatRepresentation.IEEE_32
                            || hasFacetInLineage(typeDef, trace, StvnVocabulary.FACET_NAME_SIZE)) {
                        String eff = declaredSize != null ? declaredSize : (f.representation() == StvnSchema.FloatRepresentation.IEEE_32 ? "32" : "64");
                        var originInfo = resolveFacetOrigin(typeDef, trace, currentAlias, baseType, StvnVocabulary.FACET_NAME_SIZE);
                        String status = invalidFacetTags.contains(StvnVocabulary.FACET_KW_SIZE) ? "Invalid" : originInfo.status();
                        rows.add(new FacetRow(StvnVocabulary.FACET_KW_SIZE, eff, originInfo.origin(), status));
                    }
                    if (f.lowerBound().isPresent()) {
                        var lb = f.lowerBound().get();
                        String tag = lb.kind() == StvnSchema.BoundKind.INCLUSIVE ? StvnVocabulary.FACET_KW_MIN_INCL : StvnVocabulary.FACET_KW_MIN_EXCL;
                        String status = invalidFacetTags.contains(tag) ? "Invalid" : "Active";
                        rows.add(new FacetRow(tag, lb.value().toPlainString(), "Declared", status));
                    }
                    if (f.upperBound().isPresent()) {
                        var ub = f.upperBound().get();
                        String tag = ub.kind() == StvnSchema.BoundKind.INCLUSIVE ? StvnVocabulary.FACET_KW_MAX_INCL : StvnVocabulary.FACET_KW_MAX_EXCL;
                        String status = invalidFacetTags.contains(tag) ? "Invalid" : "Active";
                        rows.add(new FacetRow(tag, ub.value().toPlainString(), "Declared", status));
                    }
                }
                case StvnSchema.StringSchema s -> {
                    var piOrigin = resolveFacetOrigin(typeDef, trace, currentAlias, baseType, StvnVocabulary.FACET_NAME_PRESERVE_INDENT);
                    String effPreserve = declaredPreserveIndent != null
                        ? declaredPreserveIndent
                        : (s.preserveIndent() ? StvnVocabulary.VAL_TRUE : StvnVocabulary.VAL_FALSE);
                    rows.add(new FacetRow(StvnVocabulary.FACET_KW_PRESERVE_INDENT, effPreserve, piOrigin.origin(), piOrigin.status()));

                    String effMin = declaredMinSize != null ? declaredMinSize : s.minSize().toString();
                    var minOrigin = resolveFacetOrigin(typeDef, trace, currentAlias, baseType, StvnVocabulary.FACET_NAME_MIN_SIZE);
                    rows.add(new FacetRow(StvnVocabulary.FACET_KW_MIN_SIZE, effMin, minOrigin.origin(), invalidFacetTags.contains(StvnVocabulary.FACET_KW_MIN_SIZE) ? "Invalid" : minOrigin.status()));

                    String effMax = declaredMaxSize != null ? declaredMaxSize : s.maxSize().toString();
                    var maxOrigin = resolveFacetOrigin(typeDef, trace, currentAlias, baseType, StvnVocabulary.FACET_NAME_MAX_SIZE);
                    rows.add(new FacetRow(StvnVocabulary.FACET_KW_MAX_SIZE, effMax, maxOrigin.origin(), invalidFacetTags.contains(StvnVocabulary.FACET_KW_MAX_SIZE) ? "Invalid" : maxOrigin.status()));

                    if (s.rawRegexPattern().isPresent()) {
                        String effRegex = StvnStringEscapeHoverSupport.formatPlainOrDefinitionHtml(
                            StvnPsiLiteralEvaluator.formatCanonicalQuotedString(s.rawRegexPattern().get())
                        );
                        var regexOrigin = resolveFacetOrigin(typeDef, trace, currentAlias, baseType, StvnVocabulary.FACET_NAME_REGEX);
                        rows.add(new FacetRow(StvnVocabulary.FACET_KW_REGEX, effRegex, regexOrigin.origin(), invalidFacetTags.contains(StvnVocabulary.FACET_KW_REGEX) ? "Invalid" : regexOrigin.status()));
                    }
                    if (s.lowerBound().isPresent()) {
                        var lb = s.lowerBound().get();
                        String tag = lb.kind() == StvnSchema.BoundKind.INCLUSIVE ? StvnVocabulary.FACET_KW_MIN_INCL : StvnVocabulary.FACET_KW_MIN_EXCL;
                        String lbCell = StvnStringEscapeHoverSupport.formatPlainOrDefinitionHtml(
                            StvnPsiLiteralEvaluator.formatCanonicalQuotedString(lb.value())
                        );
                        rows.add(new FacetRow(tag, lbCell, "Declared", invalidFacetTags.contains(tag) ? "Invalid" : "Active"));
                    }
                    if (s.upperBound().isPresent()) {
                        var ub = s.upperBound().get();
                        String tag = ub.kind() == StvnSchema.BoundKind.INCLUSIVE ? StvnVocabulary.FACET_KW_MAX_INCL : StvnVocabulary.FACET_KW_MAX_EXCL;
                        String ubCell = StvnStringEscapeHoverSupport.formatPlainOrDefinitionHtml(
                            StvnPsiLiteralEvaluator.formatCanonicalQuotedString(ub.value())
                        );
                        rows.add(new FacetRow(tag, ubCell, "Declared", invalidFacetTags.contains(tag) ? "Invalid" : "Active"));
                    }
                }
                case StvnSchema.TimeEpochSchema te -> {
                    String scaleKw = switch (te.scale()) {
                        case NS -> StvnVocabulary.FACET_KW_SCALE_NS;
                        case US -> StvnVocabulary.FACET_KW_SCALE_US;
                        case MS -> StvnVocabulary.FACET_KW_SCALE_MS;
                        case S -> StvnVocabulary.FACET_KW_SCALE_S;
                    };
                    String scStatus = invalidFacetTags.contains(scaleKw) ? "Invalid" : "Active";
                    rows.add(new FacetRow(scaleKw, StvnVocabulary.VAL_TRUE, "Declared", scStatus));
                    if (te.explicitMinIncl().isPresent()) {
                        String status = invalidFacetTags.contains(StvnVocabulary.FACET_KW_MIN_INCL) ? "Invalid" : "Active";
                        rows.add(new FacetRow(StvnVocabulary.FACET_KW_MIN_INCL, te.explicitMinIncl().get().toString(), "Declared", status));
                    }
                    if (te.explicitMaxExcl().isPresent()) {
                        String status = invalidFacetTags.contains(StvnVocabulary.FACET_KW_MAX_EXCL) ? "Invalid" : "Active";
                        rows.add(new FacetRow(StvnVocabulary.FACET_KW_MAX_EXCL, te.explicitMaxExcl().get().toString(), "Declared", status));
                    }
                }
                case StvnSchema.DateTimeSchema dt -> {
                    String modeTag = switch (dt.mode()) {
                        case OFFSET -> StvnVocabulary.FACET_KW_OFFSET;
                        case ZONED -> StvnVocabulary.FACET_KW_ZONED;
                        case AUDITED -> StvnVocabulary.FACET_KW_AUDITED;
                    };
                    String modeStatus = invalidFacetTags.contains(modeTag) ? "Invalid" : "Active";
                    rows.add(new FacetRow(modeTag, StvnVocabulary.VAL_TRUE, "Declared", modeStatus));
                    if (dt.explicitMinInclIso().isPresent()) {
                        String status = invalidFacetTags.contains(StvnVocabulary.FACET_KW_MIN_INCL) ? "Invalid" : "Active";
                        rows.add(new FacetRow(StvnVocabulary.FACET_KW_MIN_INCL, "\"" + dt.explicitMinInclIso().get() + "\"", "Declared", status));
                    }
                    if (dt.explicitMaxExclIso().isPresent()) {
                        String status = invalidFacetTags.contains(StvnVocabulary.FACET_KW_MAX_EXCL) ? "Invalid" : "Active";
                        rows.add(new FacetRow(StvnVocabulary.FACET_KW_MAX_EXCL, "\"" + dt.explicitMaxExclIso().get() + "\"", "Declared", status));
                    }
                }
                case StvnSchema.SeqSchema sq -> {
                    String effMin = declaredMinSize != null ? declaredMinSize : sq.minSize().toString();
                    var minOrigin = resolveFacetOrigin(typeDef, trace, currentAlias, baseType, StvnVocabulary.FACET_NAME_MIN_SIZE);
                    rows.add(new FacetRow(StvnVocabulary.FACET_KW_MIN_SIZE, effMin, minOrigin.origin(), invalidFacetTags.contains(StvnVocabulary.FACET_KW_MIN_SIZE) ? "Invalid" : minOrigin.status()));

                    String effMax = declaredMaxSize != null ? declaredMaxSize : sq.maxSize().toString();
                    var maxOrigin = resolveFacetOrigin(typeDef, trace, currentAlias, baseType, StvnVocabulary.FACET_NAME_MAX_SIZE);
                    rows.add(new FacetRow(StvnVocabulary.FACET_KW_MAX_SIZE, effMax, maxOrigin.origin(), invalidFacetTags.contains(StvnVocabulary.FACET_KW_MAX_SIZE) ? "Invalid" : maxOrigin.status()));
                }
                case StvnSchema.SetSchema st -> {
                    String effMin = declaredMinSize != null ? declaredMinSize : st.minSize().toString();
                    var minOrigin = resolveFacetOrigin(typeDef, trace, currentAlias, baseType, StvnVocabulary.FACET_NAME_MIN_SIZE);
                    rows.add(new FacetRow(StvnVocabulary.FACET_KW_MIN_SIZE, effMin, minOrigin.origin(), invalidFacetTags.contains(StvnVocabulary.FACET_KW_MIN_SIZE) ? "Invalid" : minOrigin.status()));

                    String effMax = declaredMaxSize != null ? declaredMaxSize : st.maxSize().toString();
                    var maxOrigin = resolveFacetOrigin(typeDef, trace, currentAlias, baseType, StvnVocabulary.FACET_NAME_MAX_SIZE);
                    rows.add(new FacetRow(StvnVocabulary.FACET_KW_MAX_SIZE, effMax, maxOrigin.origin(), invalidFacetTags.contains(StvnVocabulary.FACET_KW_MAX_SIZE) ? "Invalid" : maxOrigin.status()));
                }
                case StvnSchema.MapSchema mp -> {
                    if (mp.invertible()) {
                        String invStatus = invalidFacetTags.contains(StvnVocabulary.FACET_KW_INVERTIBLE) ? "Invalid" : "Active";
                        rows.add(new FacetRow(StvnVocabulary.FACET_KW_INVERTIBLE, StvnVocabulary.VAL_TRUE, "Declared", invStatus));
                    }
                    String effMin = declaredMinSize != null ? declaredMinSize : mp.minSize().toString();
                    var minOrigin = resolveFacetOrigin(typeDef, trace, currentAlias, baseType, StvnVocabulary.FACET_NAME_MIN_SIZE);
                    rows.add(new FacetRow(StvnVocabulary.FACET_KW_MIN_SIZE, effMin, minOrigin.origin(), invalidFacetTags.contains(StvnVocabulary.FACET_KW_MIN_SIZE) ? "Invalid" : minOrigin.status()));

                    String effMax = declaredMaxSize != null ? declaredMaxSize : mp.maxSize().toString();
                    var maxOrigin = resolveFacetOrigin(typeDef, trace, currentAlias, baseType, StvnVocabulary.FACET_NAME_MAX_SIZE);
                    rows.add(new FacetRow(StvnVocabulary.FACET_KW_MAX_SIZE, effMax, maxOrigin.origin(), invalidFacetTags.contains(StvnVocabulary.FACET_KW_MAX_SIZE) ? "Invalid" : maxOrigin.status()));
                }
                default -> {
                }
            }
        }

        // Recover declared facets stripped by core during degraded schema sanitization
        if (declaredMeta != null) {
            for (var entry : declaredMeta.getMetadataEntryList()) {
                var entryText = StvnSchemaFormatter.formatSanitizedMetadataEntry(entry, false);
                for (var tag : List.of(
                        StvnVocabulary.FACET_KW_UNSIGNED, StvnVocabulary.FACET_KW_EXACT, StvnVocabulary.FACET_KW_INVERTIBLE,
                        StvnVocabulary.FACET_KW_SCALE_NS, StvnVocabulary.FACET_KW_SCALE_US, StvnVocabulary.FACET_KW_SCALE_MS, StvnVocabulary.FACET_KW_SCALE_S,
                        StvnVocabulary.FACET_KW_OFFSET, StvnVocabulary.FACET_KW_ZONED, StvnVocabulary.FACET_KW_AUDITED,
                        StvnVocabulary.FACET_KW_SIZE, StvnVocabulary.FACET_KW_MIN_SIZE, StvnVocabulary.FACET_KW_MAX_SIZE,
                        StvnVocabulary.FACET_KW_MIN_INCL, StvnVocabulary.FACET_KW_MIN_EXCL, StvnVocabulary.FACET_KW_MAX_INCL, StvnVocabulary.FACET_KW_MAX_EXCL,
                        StvnVocabulary.FACET_KW_FILTER_INCL, StvnVocabulary.FACET_KW_FILTER_EXCL,
                        StvnVocabulary.FACET_KW_PRESERVE_INDENT, StvnVocabulary.FACET_KW_REGEX)) {
                    if (hasExactFacetTag(entryText, tag)) {
                        boolean alreadyPresent = rows.stream().anyMatch(r -> r.tag().equals(tag));
                        if (!alreadyPresent) {
                            var parts = entryText.split("\\s+", 2);
                            var val = parts.length > 1 ? parts[1].trim() : StvnVocabulary.VAL_TRUE;
                            if (StvnVocabulary.FACET_KW_REGEX.equals(tag)
                                    || (StvnVocabulary.TYPE_STRING.equals(baseType)
                                        && (StvnVocabulary.FACET_KW_MIN_INCL.equals(tag)
                                            || StvnVocabulary.FACET_KW_MIN_EXCL.equals(tag)
                                            || StvnVocabulary.FACET_KW_MAX_INCL.equals(tag)
                                            || StvnVocabulary.FACET_KW_MAX_EXCL.equals(tag)))) {
                                String rawVal = val;
                                val = StvnPsiLiteralEvaluator.resolveStringOrConst(entry, rawVal, false)
                                    .map(d -> StvnStringEscapeHoverSupport.formatPlainOrDefinitionHtml(
                                        StvnPsiLiteralEvaluator.formatCanonicalQuotedString(d)
                                    ))
                                    .orElseGet(() -> StvnStringEscapeHoverSupport.formatPlainOrDefinitionHtml(rawVal));
                            } else {
                                val = escapeHtmlBody(val);
                            }
                            if (StvnVocabulary.FACET_KW_PRESERVE_INDENT.equals(tag)) {
                                var piOrigin = resolveFacetOrigin(typeDef, trace, currentAlias, baseType, StvnVocabulary.FACET_NAME_PRESERVE_INDENT);
                                rows.add(new FacetRow(tag, val, piOrigin.origin(), piOrigin.status()));
                            } else {
                                String status = invalidFacetTags.contains(tag) ? "Invalid" : "Active";
                                rows.add(new FacetRow(tag, val, "Declared", status));
                            }
                        }
                    }
                }
            }
        }

        boolean isComposite = isCompositeOrCollectionType(baseType);
        final boolean exactFlag = isExactFloat;
        String malformedArityOrigin = describeMalformedConstructorArityOrigin(typeDef);
        TraitViolationUsageContext usageViolationCtx = resolveTraitViolationContainerContext(originalElement);

        // 5. #equatable
        boolean effEquatable = irSchema != null
            ? resolveEffectiveEquatableFromIr(typeDef, irSchema)
            : resolveExplicitTraitFromPsi(declaredMeta, StvnVocabulary.FACET_KW_EQUATABLE)
                .orElseGet(() -> resolveDefaultEquatable(typeDef, baseType, exactFlag));
        if (malformedArityOrigin != null && !hasExplicitFacetInPsi(typeDef, StvnVocabulary.FACET_NAME_EQUATABLE)) {
            rows.add(new FacetRow(StvnVocabulary.FACET_KW_EQUATABLE, "\u2014", malformedArityOrigin, "Invalid"));
        } else {
            OriginInfo equatableOrigin = resolveFacetOrigin(typeDef, trace, currentAlias, baseType, StvnVocabulary.FACET_NAME_EQUATABLE, effEquatable, isComposite);
            if (usageViolationCtx != null && !effEquatable) {
                String usageOrigin = resolveUsageSiteNonEquatableOrigin(typeDef, baseType, equatableOrigin);
                rows.add(new FacetRow(StvnVocabulary.FACET_KW_EQUATABLE, StvnVocabulary.VAL_FALSE, usageOrigin, "Invalid"));
            } else {
                String eqStatus = invalidFacetTags.contains(StvnVocabulary.FACET_KW_EQUATABLE) ? "Invalid" : equatableOrigin.status();
                rows.add(new FacetRow(StvnVocabulary.FACET_KW_EQUATABLE, effEquatable ? StvnVocabulary.VAL_TRUE : StvnVocabulary.VAL_FALSE, equatableOrigin.origin(), eqStatus));
            }
        }

        // 6. #comparable
        boolean effComparable = irSchema != null
            ? irSchema.traits().comparable()
            : resolveExplicitTraitFromPsi(declaredMeta, StvnVocabulary.FACET_KW_COMPARABLE)
                .orElseGet(() -> resolveDefaultComparable(typeDef, baseType));
        if (malformedArityOrigin != null && !hasExplicitFacetInPsi(typeDef, StvnVocabulary.FACET_NAME_COMPARABLE)) {
            rows.add(new FacetRow(StvnVocabulary.FACET_KW_COMPARABLE, "\u2014", malformedArityOrigin, "Invalid"));
        } else {
            OriginInfo comparableOrigin = resolveFacetOrigin(typeDef, trace, currentAlias, baseType, StvnVocabulary.FACET_NAME_COMPARABLE, effComparable, isComposite);
            boolean purePsiInvalidCompOverride = resolveExplicitTraitFromPsi(declaredMeta, StvnVocabulary.FACET_KW_COMPARABLE).orElse(false)
                && !effEquatable
                && !StvnVocabulary.TYPE_FLOAT.equals(baseType);
            String compStatus = (invalidFacetTags.contains(StvnVocabulary.FACET_KW_COMPARABLE) || purePsiInvalidCompOverride)
                ? "Invalid"
                : comparableOrigin.status();
            rows.add(new FacetRow(StvnVocabulary.FACET_KW_COMPARABLE, effComparable ? StvnVocabulary.VAL_TRUE : StvnVocabulary.VAL_FALSE, comparableOrigin.origin(), compStatus));
        }

        if (rows.isEmpty()) return null;

        // Sort rows strictly into canonical tier order
        rows.sort(java.util.Comparator.comparingInt(r -> org.stvnadore.plugin.validation.StvnMetadataOrderInspection.getFacetRank(r.tag())));

        var html = new StringBuilder();
        html.append("<b>Effective Facets &amp; Traits:</b><br/>");
        html.append("<table style=\"width: 100%; border-collapse: collapse; margin-top: 4px; margin-bottom: 6px; font-size: 0.9em;\">");
        html.append("<thead><tr style=\"border-bottom: 1px solid #").append(getBorderColorHex()).append("; text-align: left;\">");
        html.append("<th width=\"28%\" style=\"padding: 2px 4px;\">Facet Tag</th>");
        html.append("<th width=\"28%\" style=\"padding: 2px 4px;\">Effective Value</th>");
        html.append("<th width=\"24%\" style=\"padding: 2px 4px;\">Origin</th>");
        html.append("<th width=\"20%\" style=\"padding: 2px 4px;\">Status</th>");
        html.append("</tr></thead><tbody>");

        for (var row : rows) {
            String statusColor = "Invalid".equals(row.status()) ? ('#' + getViolationBadgeColorHex())
                : ("Active Override".equals(row.status()) ? ('#' + getActiveOverrideColorHex())
                : ("Inherited".equals(row.status()) ? ('#' + getInheritedColorHex()) : "#9E9E9E"));
            html.append("<tr>");
            html.append("<td style=\"padding: 2px 4px;\"><code>").append(row.tag()).append("</code></td>");
            html.append("<td style=\"padding: 2px 4px;\"><code>").append(row.effectiveValue()).append("</code></td>");
            html.append("<td style=\"padding: 2px 4px;\">").append(row.origin()).append("</td>");
            html.append("<td style=\"padding: 2px 4px;\"><b style=\"color: ").append(statusColor).append(";\">").append(row.status()).append("</b></td>");
            html.append("</tr>");
        }
        html.append("</tbody></table>");

        var violationBreakdown = resolveTraitViolationConstituentsSection(
            typeDef, file, declaredMeta, isComposite, effEquatable, invalidFacetTags, malformedArityOrigin, usageViolationCtx
        );
        if (violationBreakdown != null) {
            appendNonConformingConstituentsHtml(html, file, violationBreakdown);
        }

        return html.toString();
    }

    private record TraitViolationConstituentsSection(
        String subtitleHtml,
        List<StvnTraitViolationQuickFixProvider.ConstituentInfo> constituents
    ) {}

    private static boolean resolveEffectiveEquatableFromIr(TypeDefinition typeDef, StvnSchema irSchema) {
        if (irSchema instanceof StvnSchema.MapSchema mp
                && (mp.invertible() || hasExplicitFacetInPsi(typeDef, StvnVocabulary.FACET_NAME_INVERTIBLE))
                && !mp.valueSchema().traits().equatable()
                && !hasExplicitFacetInPsi(typeDef, StvnVocabulary.FACET_NAME_EQUATABLE)) {
            return false;
        }
        return irSchema.traits().equatable();
    }

    private static @Nullable TraitViolationConstituentsSection resolveTraitViolationConstituentsSection(
        TypeDefinition typeDef,
        @Nullable PsiFile file,
        @Nullable MetadataMap declaredMeta,
        boolean isComposite,
        boolean effEquatable,
        Set<String> invalidFacetTags,
        @Nullable String malformedArityOrigin,
        @Nullable TraitViolationUsageContext usageViolationCtx
    ) {
        if (!isComposite || malformedArityOrigin != null) {
            return null;
        }

        // Case 1: Intrinsic Container Trait Violation (:Set element, :Map key, or #invertible :Map value)
        if (hasIntrinsicContainerTraitViolation(typeDef, new HashSet<>(), false)) {
            var constituents = StvnTraitViolationQuickFixProvider.extractNonConformingConstituents(typeDef);
            if (!constituents.isEmpty()) {
                String subtitle = "Constituents violating required <code>"
                    + StvnVocabulary.FACET_KW_EQUATABLE + " " + StvnVocabulary.VAL_TRUE + "</code> constraint:";
                return new TraitViolationConstituentsSection(subtitle, constituents);
            }
        }

        // Case 2: Illegal Explicit Trait Override (#equatable #TRUE or #comparable #TRUE causing a trait error)
        boolean explicitEqTrue = resolveExplicitTraitFromPsi(declaredMeta, StvnVocabulary.FACET_KW_EQUATABLE).orElse(false);
        boolean explicitCompTrue = resolveExplicitTraitFromPsi(declaredMeta, StvnVocabulary.FACET_KW_COMPARABLE).orElse(false);
        boolean explicitEqFalse = resolveExplicitTraitFromPsi(declaredMeta, StvnVocabulary.FACET_KW_EQUATABLE)
            .map(v -> !v)
            .orElse(false);
        if (explicitEqTrue && (invalidFacetTags.contains(StvnVocabulary.FACET_KW_EQUATABLE)
                || hasTraitViolationDiagnosticOnTypeDef(typeDef, file))) {
            var constituents = StvnTraitViolationQuickFixProvider.extractNonConformingConstituents(typeDef);
            if (!constituents.isEmpty()) {
                String subtitle = "Constituents violating declared <code>"
                    + StvnVocabulary.FACET_KW_EQUATABLE + " " + StvnVocabulary.VAL_TRUE + "</code> override:";
                return new TraitViolationConstituentsSection(subtitle, constituents);
            }
        }
        if (explicitCompTrue && !explicitEqFalse
                && (!effEquatable
                    || invalidFacetTags.contains(StvnVocabulary.FACET_KW_COMPARABLE)
                    || hasTraitViolationDiagnosticOnTypeDef(typeDef, file))) {
            var constituents = !effEquatable
                ? StvnTraitViolationQuickFixProvider.extractNonConformingConstituents(typeDef)
                : StvnTraitViolationQuickFixProvider.extractNonComparableConstituents(typeDef);
            if (!constituents.isEmpty()) {
                String subtitle = !effEquatable
                    ? "Constituents lacking <code>" + StvnVocabulary.FACET_KW_EQUATABLE + " "
                        + StvnVocabulary.VAL_TRUE + "</code> required by declared <code>"
                        + StvnVocabulary.FACET_KW_COMPARABLE + " " + StvnVocabulary.VAL_TRUE + "</code> override:"
                    : "Constituents violating declared <code>"
                        + StvnVocabulary.FACET_KW_COMPARABLE + " " + StvnVocabulary.VAL_TRUE + "</code> override:";
                return new TraitViolationConstituentsSection(subtitle, constituents);
            }
        }

        // Case 3: Trait-Violating Usage Site (PB3R-04) where a composite/sum alias lacks #equatable #TRUE
        if (usageViolationCtx != null && !effEquatable && !explicitEqFalse) {
            var constituents = StvnTraitViolationQuickFixProvider.extractNonConformingConstituents(typeDef);
            if (!constituents.isEmpty()) {
                String subtitle = "Constituents lacking required <code>"
                    + StvnVocabulary.FACET_KW_EQUATABLE + " " + StvnVocabulary.VAL_TRUE + "</code> at usage site:";
                return new TraitViolationConstituentsSection(subtitle, constituents);
            }
        }

        return null;
    }

    private static boolean hasIntrinsicContainerTraitViolation(
        TypeDefinition typeDef,
        Set<String> visited,
        boolean inheritedInvertible
    ) {
        var schemaType = typeDef.getSchemaType();
        if (schemaType == null) {
            return false;
        }
        var defKw = typeDef.getTypeKeyword();
        if (defKw != null && !visited.add(defKw.getText().trim())) {
            return false;
        }
        boolean invertibleActive = inheritedInvertible
            || hasExplicitFacetInPsi(typeDef, StvnVocabulary.FACET_NAME_INVERTIBLE);
        var file = typeDef.getContainingFile();
        if (schemaType.getSchemaConstructor() == null && schemaType.getTypeKeyword() != null && file != null) {
            var aliasKw = schemaType.getTypeKeyword();
            var aliasDef = StvnTypeReference.resolveTypeDefinitionAtContext(aliasKw, aliasKw.getText().trim());
            if (aliasDef != null && aliasDef != typeDef) {
                return hasIntrinsicContainerTraitViolation(aliasDef, visited, invertibleActive);
            }
            return false;
        }
        var ctor = schemaType.getSchemaConstructor();
        return ctor != null && ctor.getCollectionType() != null
            && hasIntrinsicCollectionTraitViolation(ctor.getCollectionType(), invertibleActive, visited);
    }

    private static boolean hasIntrinsicCollectionTraitViolation(
        CollectionType coll,
        boolean invertibleActive,
        Set<String> visited
    ) {
        var first = coll.getFirstChild();
        String collKind = first != null ? first.getText().trim() : "";
        var args = coll.getSchemaTypeList();
        if (StvnVocabulary.TYPE_SET.equals(collKind)) {
            return args.size() == 1
                && !StvnTraitViolationQuickFixProvider.isSchemaTypeEquatable(args.get(0), new HashSet<>(visited));
        }
        if (StvnVocabulary.TYPE_MAP.equals(collKind) && args.size() == 2) {
            if (!StvnTraitViolationQuickFixProvider.isSchemaTypeEquatable(args.get(0), new HashSet<>(visited))) {
                return true;
            }
            return invertibleActive
                && !StvnTraitViolationQuickFixProvider.isSchemaTypeEquatable(args.get(1), new HashSet<>(visited));
        }
        return false;
    }

    private static boolean hasTraitViolationDiagnosticOnTypeDef(TypeDefinition typeDef, @Nullable PsiFile file) {
        var range = typeDef.getTextRange();
        if (file == null || range == null) {
            return false;
        }
        var snapshot = StvnCompiledDocumentCache.getSnapshot(file);
        for (var d : snapshot.diagnostics()) {
            if (d.severity() != StvnDiagnostic.DiagnosticSeverity.ERROR
                    || !isDiagnosticForActiveFile(file, d, snapshot.normalizedDocPath())) {
                continue;
            }
            String sym = d.symbolicId().orElse("");
            if ((DiagnosticBag.ERR_TRAIT_VIOLATION.equals(sym) || "ERR_TRAIT_VIOLATION".equals(sym))
                    && d.startOffset() < range.getEndOffset()
                    && d.endOffset() > range.getStartOffset()) {
                return true;
            }
        }
        return false;
    }

    private static void appendNonConformingConstituentsHtml(
        StringBuilder html,
        @Nullable PsiFile contextFile,
        TraitViolationConstituentsSection section
    ) {
        html.append("<br/><b>Non-Conforming Constituents:</b><br/>");
        html.append("<span style=\"font-size: 0.9em; color: #").append(getViolationBadgeColorHex()).append(";\">");
        html.append(section.subtitleHtml())
            .append("</span><ul style=\"margin-top: 2px; margin-bottom: 4px; padding-left: 18px;\">");
        for (var info : section.constituents()) {
            html.append("<li>").append(escapeHtmlBody(info.slotRoleLabel())).append(": ");
            String href = buildConstituentLinkHref(contextFile, info.schema());
            html.append("<a href=\"psi_element://").append(href).append("\">");
            html.append("<code>").append(escapeHtmlBody(info.label())).append("</code></a></li>");
        }
        html.append("</ul>");
    }

    private static String buildConstituentLinkHref(@Nullable PsiFile contextFile, SchemaType targetSchema) {
        var targetFile = targetSchema.getContainingFile();
        int offset = targetSchema.getTextOffset();
        if (targetFile != null && contextFile != null && !targetFile.equals(contextFile)) {
            return "file_offset/" + escapeHtmlBody(targetFile.getName()) + "/" + offset;
        }
        return "offset/" + offset;
    }

    private static Set<String> collectInvalidFacetTagsForTypeDef(
        TypeDefinition typeDef,
        @Nullable PsiFile file,
        @Nullable MetadataMap declaredMeta,
        String currentAlias,
        String baseType
    ) {
        var invalidFacetTags = new HashSet<String>();
        var bareAlias = currentAlias.startsWith(StvnVocabulary.SIGIL_TYPIC) ? currentAlias.substring(1) : currentAlias;
        var enclosingPkg = PsiTreeUtil.getParentOfType(typeDef, PackageEnclosure.class);
        String qualifiedAlias = currentAlias;
        if (enclosingPkg != null && enclosingPkg.getPackagePath() != null) {
            String pkgText = StvnTrailingSlashInspection.stripTrailingSlashes(enclosingPkg.getPackagePath().getText());
            qualifiedAlias = pkgText + "/" + bareAlias;
        }
        String bareQualifiedAlias = qualifiedAlias.startsWith(StvnVocabulary.SIGIL_TYPIC)
            ? qualifiedAlias.substring(1)
            : qualifiedAlias;

        List<String> knownTags = List.of(
            StvnVocabulary.FACET_KW_UNSIGNED, StvnVocabulary.FACET_KW_EXACT, StvnVocabulary.FACET_KW_INVERTIBLE,
            StvnVocabulary.FACET_KW_SCALE_NS, StvnVocabulary.FACET_KW_SCALE_US, StvnVocabulary.FACET_KW_SCALE_MS, StvnVocabulary.FACET_KW_SCALE_S,
            StvnVocabulary.FACET_KW_OFFSET, StvnVocabulary.FACET_KW_ZONED, StvnVocabulary.FACET_KW_AUDITED,
            StvnVocabulary.FACET_KW_EQUATABLE, StvnVocabulary.FACET_KW_COMPARABLE,
            StvnVocabulary.FACET_KW_PRESERVE_INDENT,
            StvnVocabulary.FACET_KW_MIN_INCL, StvnVocabulary.FACET_KW_MIN_EXCL, StvnVocabulary.FACET_KW_MAX_INCL, StvnVocabulary.FACET_KW_MAX_EXCL,
            StvnVocabulary.FACET_KW_FILTER_INCL, StvnVocabulary.FACET_KW_FILTER_EXCL,
            StvnVocabulary.FACET_KW_SIZE, StvnVocabulary.FACET_KW_MIN_SIZE, StvnVocabulary.FACET_KW_MAX_SIZE, StvnVocabulary.FACET_KW_REGEX
        );

        if (file != null) {
            var snapshot = StvnCompiledDocumentCache.getSnapshot(file);
            for (var d : snapshot.diagnostics()) {
                if (d.severity() != StvnDiagnostic.DiagnosticSeverity.ERROR
                        || !isDiagnosticForActiveFile(file, d, snapshot.normalizedDocPath())) {
                    continue;
                }
                String sym = d.symbolicId().orElse("");
                if (DiagnosticBag.ERR_FACET_ORDER_VIOLATION.equals(sym)) {
                    continue;
                }
                // 1. Direct coordinate-range overlap against each MetadataEntry in declaredMeta
                if (declaredMeta != null && d.startOffset() >= 0 && d.endOffset() > d.startOffset()) {
                    boolean overlappedSizeBound = false;
                    boolean overlappedValueBound = false;
                    for (var entry : declaredMeta.getMetadataEntryList()) {
                        var range = entry.getTextRange();
                        if (range != null && d.startOffset() < range.getEndOffset() && d.endOffset() > range.getStartOffset()) {
                            String entryTag = extractFacetTagFromEntry(entry);
                            if (entryTag != null) {
                                invalidFacetTags.add(entryTag);
                                if (StvnVocabulary.FACET_KW_MIN_SIZE.equals(entryTag)
                                        || StvnVocabulary.FACET_KW_MAX_SIZE.equals(entryTag)) {
                                    overlappedSizeBound = true;
                                } else if (StvnVocabulary.FACET_KW_MIN_INCL.equals(entryTag)
                                        || StvnVocabulary.FACET_KW_MIN_EXCL.equals(entryTag)
                                        || StvnVocabulary.FACET_KW_MAX_INCL.equals(entryTag)
                                        || StvnVocabulary.FACET_KW_MAX_EXCL.equals(entryTag)) {
                                    overlappedValueBound = true;
                                }
                            }
                        }
                    }
                    // Propagate non-adjacent inverted bound pairs so both min and max entries display Invalid
                    if ((DiagnosticBag.ERR_INVERTED_RANGE.equals(sym) || DiagnosticBag.ERR_EMPTY_INTERVAL_DOMAIN.equals(sym))) {
                        for (var entry : declaredMeta.getMetadataEntryList()) {
                            String entryTag = extractFacetTagFromEntry(entry);
                            if (overlappedSizeBound
                                    && (StvnVocabulary.FACET_KW_MIN_SIZE.equals(entryTag)
                                        || StvnVocabulary.FACET_KW_MAX_SIZE.equals(entryTag))) {
                                invalidFacetTags.add(entryTag);
                            } else if (overlappedValueBound
                                    && (StvnVocabulary.FACET_KW_MIN_INCL.equals(entryTag)
                                        || StvnVocabulary.FACET_KW_MIN_EXCL.equals(entryTag)
                                        || StvnVocabulary.FACET_KW_MAX_INCL.equals(entryTag)
                                        || StvnVocabulary.FACET_KW_MAX_EXCL.equals(entryTag))) {
                                invalidFacetTags.add(entryTag);
                            }
                        }
                    }
                }

                // 2. Owner-qualified diagnostic prose match (supports both local :Alias and packaged :pkg/Alias)
                String canon = d.canonicalCode().orElse("");
                if (StvnTypeResolver.FATAL_SCHEMA_DIAGNOSTIC_CODES.contains(sym)
                        || StvnTypeResolver.FATAL_SCHEMA_DIAGNOSTIC_CODES.contains(canon)
                        || DiagnosticBag.ERR_INTEGER_OVERFLOW.equals(sym)
                        || "E009".equals(canon)) {
                    String msg = d.message();
                    if (msg.contains("Constraint violation (" + currentAlias + "):")
                            || msg.contains("Constraint violation (" + StvnVocabulary.SIGIL_TYPIC + bareAlias + "):")
                            || msg.contains("Constraint violation (" + bareAlias + "):")
                            || msg.contains("Constraint violation (" + qualifiedAlias + "):")
                            || msg.contains("Constraint violation (" + bareQualifiedAlias + "):")) {
                        for (var tag : knownTags) {
                            if (containsExactFacetToken(msg, tag)) {
                                invalidFacetTags.add(tag);
                            }
                        }
                    }
                }
            }
        }

        // 3. Pure-PSI fallback when Pass 1 syntax errors elsewhere suppress Pass 2 lowering
        if (declaredMeta != null) {
            collectPurePsiInvalidFacetTags(declaredMeta, baseType, invalidFacetTags);
        }
        return invalidFacetTags;
    }

    private static @Nullable String extractFacetTagFromEntry(MetadataEntry entry) {
        String txt = entry.getText().trim();
        if (txt.isEmpty()) {
            return null;
        }
        int ws = 0;
        while (ws < txt.length() && !Character.isWhitespace(txt.charAt(ws))) {
            ws++;
        }
        String head = txt.substring(0, ws);
        return head.startsWith(StvnVocabulary.SIGIL_VALUE) ? head : null;
    }

    private static void collectPurePsiInvalidFacetTags(
        MetadataMap declaredMeta,
        String baseType,
        Set<String> invalidFacetTags
    ) {
        BigInteger minSizeVal = null;
        BigInteger maxSizeVal = null;
        BigDecimal minNumVal = null;
        BigDecimal maxNumVal = null;
        String minBoundTag = null;
        String maxBoundTag = null;
        String minStrVal = null;
        String maxStrVal = null;
        boolean minExcl = false;
        boolean maxExcl = false;
        Set<String> seenTags = new HashSet<>();

        for (var entry : declaredMeta.getMetadataEntryList()) {
            String tag = extractFacetTagFromEntry(entry);
            if (tag == null) {
                continue;
            }
            if (!seenTags.add(tag)) {
                invalidFacetTags.add(tag);
            }
            var parts = entry.getText().trim().split("\\s+", 2);
            String rawArg = parts.length > 1 ? parts[1].trim() : null;
            if (StvnVocabulary.FACET_KW_SIZE.equals(tag) && rawArg != null) {
                if (StvnPsiLiteralEvaluator.isNegativeZeroIntegerOrConst(entry, rawArg)) {
                    invalidFacetTags.add(tag);
                } else {
                    BigInteger sizeVal = StvnPsiLiteralEvaluator.resolveBigIntegerOrConst(entry, rawArg).orElse(null);
                    if (sizeVal != null) {
                        boolean isFloatSizeInvalid = StvnVocabulary.TYPE_FLOAT.equals(baseType)
                            && !sizeVal.equals(BigInteger.valueOf(32L))
                            && !sizeVal.equals(BigInteger.valueOf(64L));
                        if (sizeVal.compareTo(BigInteger.ONE) < 0 || isFloatSizeInvalid) {
                            invalidFacetTags.add(tag);
                        }
                    }
                }
            } else if (StvnVocabulary.FACET_KW_MIN_SIZE.equals(tag) && rawArg != null) {
                if (StvnPsiLiteralEvaluator.isNegativeZeroIntegerOrConst(entry, rawArg)) {
                    invalidFacetTags.add(tag);
                }
                minSizeVal = StvnPsiLiteralEvaluator.resolveBigIntegerOrConst(entry, rawArg).orElse(null);
                if (minSizeVal != null && minSizeVal.signum() < 0) {
                    invalidFacetTags.add(tag);
                }
            } else if (StvnVocabulary.FACET_KW_MAX_SIZE.equals(tag) && rawArg != null) {
                if (StvnPsiLiteralEvaluator.isNegativeZeroIntegerOrConst(entry, rawArg)) {
                    invalidFacetTags.add(tag);
                }
                maxSizeVal = StvnPsiLiteralEvaluator.resolveBigIntegerOrConst(entry, rawArg).orElse(null);
                if (maxSizeVal != null && maxSizeVal.compareTo(BigInteger.ONE) < 0) {
                    invalidFacetTags.add(tag);
                }
            } else if ((StvnVocabulary.FACET_KW_MIN_INCL.equals(tag) || StvnVocabulary.FACET_KW_MIN_EXCL.equals(tag)) && rawArg != null) {
                if (isPurePsiInvalidNumericBoundArg(declaredMeta, entry, baseType, rawArg)) {
                    invalidFacetTags.add(tag);
                }
                minBoundTag = tag;
                minExcl = StvnVocabulary.FACET_KW_MIN_EXCL.equals(tag);
                minNumVal = StvnPsiLiteralEvaluator.resolveBigDecimalOrConst(entry, rawArg).orElse(null);
                minStrVal = StvnPsiLiteralEvaluator.resolveStringOrConst(entry, rawArg, false).orElse(null);
            } else if ((StvnVocabulary.FACET_KW_MAX_INCL.equals(tag) || StvnVocabulary.FACET_KW_MAX_EXCL.equals(tag)) && rawArg != null) {
                if (isPurePsiInvalidNumericBoundArg(declaredMeta, entry, baseType, rawArg)) {
                    invalidFacetTags.add(tag);
                }
                maxBoundTag = tag;
                maxExcl = StvnVocabulary.FACET_KW_MAX_EXCL.equals(tag);
                maxNumVal = StvnPsiLiteralEvaluator.resolveBigDecimalOrConst(entry, rawArg).orElse(null);
                maxStrVal = StvnPsiLiteralEvaluator.resolveStringOrConst(entry, rawArg, false).orElse(null);
            } else if (StvnVocabulary.FACET_KW_REGEX.equals(tag) && rawArg != null) {
                var resolvedRegex = StvnPsiLiteralEvaluator.resolveStringOrConst(entry, rawArg, false);
                if (resolvedRegex.isPresent()) {
                    try {
                        Pattern.compile(resolvedRegex.get());
                    } catch (PatternSyntaxException e) {
                        invalidFacetTags.add(tag);
                    }
                }
            }
        }
        if (minSizeVal != null && maxSizeVal != null && minSizeVal.compareTo(maxSizeVal) > 0) {
            invalidFacetTags.add(StvnVocabulary.FACET_KW_MIN_SIZE);
            invalidFacetTags.add(StvnVocabulary.FACET_KW_MAX_SIZE);
        }
        if (minBoundTag != null && maxBoundTag != null) {
            if (minNumVal != null && maxNumVal != null) {
                int cmp = minNumVal.compareTo(maxNumVal);
                boolean discrete = StvnVocabulary.TYPE_INT.equals(baseType) || StvnVocabulary.TYPE_TIME_EPOCH.equals(baseType);
                if (cmp > 0 || (cmp == 0 && (discrete || minExcl || maxExcl))) {
                    invalidFacetTags.add(minBoundTag);
                    invalidFacetTags.add(maxBoundTag);
                }
            } else if (StvnVocabulary.TYPE_STRING.equals(baseType) && minStrVal != null && maxStrVal != null) {
                int cmp = java.util.Arrays.compareUnsigned(
                    minStrVal.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                    maxStrVal.getBytes(java.nio.charset.StandardCharsets.UTF_8)
                );
                if (cmp > 0 || (cmp == 0 && (minExcl || maxExcl))) {
                    invalidFacetTags.add(minBoundTag);
                    invalidFacetTags.add(maxBoundTag);
                }
            }
        }
        if (seenTags.contains(StvnVocabulary.FACET_KW_MIN_INCL) && seenTags.contains(StvnVocabulary.FACET_KW_MIN_EXCL)) {
            invalidFacetTags.add(StvnVocabulary.FACET_KW_MIN_INCL);
            invalidFacetTags.add(StvnVocabulary.FACET_KW_MIN_EXCL);
        }
        if (seenTags.contains(StvnVocabulary.FACET_KW_MAX_INCL) && seenTags.contains(StvnVocabulary.FACET_KW_MAX_EXCL)) {
            invalidFacetTags.add(StvnVocabulary.FACET_KW_MAX_INCL);
            invalidFacetTags.add(StvnVocabulary.FACET_KW_MAX_EXCL);
        }
        if (seenTags.contains(StvnVocabulary.FACET_KW_FILTER_INCL) && seenTags.contains(StvnVocabulary.FACET_KW_FILTER_EXCL)) {
            invalidFacetTags.add(StvnVocabulary.FACET_KW_FILTER_INCL);
            invalidFacetTags.add(StvnVocabulary.FACET_KW_FILTER_EXCL);
        }
    }

    private static boolean isPurePsiInvalidNumericBoundArg(
        MetadataMap declaredMeta,
        MetadataEntry entry,
        String baseType,
        String rawArg
    ) {
        if (StvnVocabulary.TYPE_INT.equals(baseType) || StvnVocabulary.TYPE_TIME_EPOCH.equals(baseType)) {
            return StvnPsiLiteralEvaluator.isNegativeZeroIntegerOrConst(entry, rawArg);
        }
        if (StvnVocabulary.TYPE_FLOAT.equals(baseType)) {
            StvnSchema.FloatRepresentation rep = resolvePurePsiFloatRepresentationFromMeta(declaredMeta, entry);
            return StvnPsiLiteralEvaluator.isInvalidZeroOrUnderflowFloatOrConst(entry, rawArg, rep);
        }
        return false;
    }

    private static StvnSchema.FloatRepresentation resolvePurePsiFloatRepresentationFromMeta(
        @Nullable MetadataMap declaredMeta,
        PsiElement context
    ) {
        SchemaType ownerSchema = declaredMeta != null && declaredMeta.getParent() instanceof SchemaType st
            ? st
            : (declaredMeta != null && declaredMeta.getParent() instanceof TypeDefinition td ? td.getSchemaType() : null);
        Map<String, String> lineage = ownerSchema != null
            ? StvnExemplarValueGenerator.extractLineageMetadata(ownerSchema)
            : Map.of();
        if (lineage.containsKey(StvnVocabulary.FACET_KW_EXACT)) {
            return StvnSchema.FloatRepresentation.EXACT_DECIMAL;
        }
        String rawSize = lineage.get(StvnVocabulary.FACET_KW_SIZE);
        if (rawSize != null) {
            BigInteger parsed = StvnPsiLiteralEvaluator.resolveBigIntegerOrConst(context, rawSize).orElse(null);
            if (parsed != null && parsed.equals(BigInteger.valueOf(32L))) {
                return StvnSchema.FloatRepresentation.IEEE_32;
            }
        }
        if (declaredMeta != null) {
            for (var e : declaredMeta.getMetadataEntryList()) {
                String txt = e.getText().trim();
                if (hasExactFacetTag(txt, StvnVocabulary.FACET_KW_EXACT)) {
                    return StvnSchema.FloatRepresentation.EXACT_DECIMAL;
                }
                if (hasExactFacetTag(txt, StvnVocabulary.FACET_KW_SIZE)) {
                    var p = txt.split("\\s+", 2);
                    if (p.length > 1) {
                        BigInteger sz = StvnPsiLiteralEvaluator.resolveBigIntegerOrConst(e, p[1].trim()).orElse(null);
                        if (sz != null && sz.equals(BigInteger.valueOf(32L))) {
                            return StvnSchema.FloatRepresentation.IEEE_32;
                        }
                    }
                }
            }
        }
        return StvnSchema.FloatRepresentation.IEEE_64;
    }

    private static Optional<Boolean> resolveExplicitTraitFromPsi(@Nullable MetadataMap declaredMeta, String facetTag) {
        if (declaredMeta == null) return Optional.empty();
        for (var entry : declaredMeta.getMetadataEntryList()) {
            var text = entry.getText().trim();
            if (hasExactFacetTag(text, facetTag)) {
                var parts = text.split("\\s+");
                if (parts.length > 1) {
                    return StvnPsiLiteralEvaluator.resolveBooleanOrConst(entry, parts[1].trim());
                }
            }
        }
        return Optional.empty();
    }

    private static boolean resolveDefaultEquatable(TypeDefinition typeDef, String baseType, boolean isExact) {
        if (isCompositeOrCollectionType(baseType)) {
            return StvnTraitViolationQuickFixProvider.isUnderlyingIntrinsicallyEquatable(typeDef);
        }
        if (StvnVocabulary.TYPE_FLOAT.equals(baseType) && !isExact) {
            return false;
        }
        return true;
    }

    private static boolean resolveDefaultComparable(TypeDefinition typeDef, String baseType) {
        if (baseType.startsWith(StvnVocabulary.TYPE_SET) || baseType.startsWith(StvnVocabulary.TYPE_MAP)) {
            return false;
        }
        if (isCompositeOrCollectionType(baseType)) {
            return StvnTraitViolationQuickFixProvider.isUnderlyingIntrinsicallyComparable(typeDef);
        }
        return true;
    }

    private static boolean isCompositeOrCollectionType(String baseType) {
        return baseType.startsWith(StvnVocabulary.TYPE_TUPLE)
                || baseType.startsWith(StvnVocabulary.TYPE_SEQ)
                || baseType.startsWith(StvnVocabulary.TYPE_SET)
                || baseType.startsWith(StvnVocabulary.TYPE_MAP)
                || baseType.startsWith(StvnVocabulary.TYPE_UNION)
                || baseType.startsWith(StvnVocabulary.TYPE_EITHER)
                || baseType.startsWith(StvnVocabulary.TYPE_OPTION);
    }

    private static boolean isScalarPrimitiveType(String baseType) {
        return StvnVocabulary.TYPE_INT.equals(baseType)
                || StvnVocabulary.TYPE_STRING.equals(baseType)
                || StvnVocabulary.TYPE_BOOLEAN.equals(baseType)
                || StvnVocabulary.TYPE_FLOAT.equals(baseType)
                || StvnVocabulary.TYPE_TIME_EPOCH.equals(baseType)
                || StvnVocabulary.TYPE_DATE_TIME.equals(baseType);
    }

    private static String resolveTypeCategoryNoun(String baseType) {
        if (isCompositeOrCollectionType(baseType)) {
            return "composite schema";
        }
        if (isScalarPrimitiveType(baseType)) {
            return "scalar primitive";
        }
        return "type alias";
    }

    private static boolean hasFacetInLineage(TypeDefinition rootTypeDef, List<String> trace, String facetKey) {
        if (hasExplicitFacetInPsi(rootTypeDef, facetKey)) {
            return true;
        }
        var file = rootTypeDef.getContainingFile();
        if (file == null) {
            return false;
        }
        for (int i = 1; i < trace.size(); i++) {
            var alias = trace.get(i);
            if (alias.startsWith(StvnVocabulary.SIGIL_TYPIC)) {
                var ancestorTypeDef = StvnTypeReference.resolveTypeDefinitionAtContext(rootTypeDef, alias);
                if (ancestorTypeDef != null && hasExplicitFacetInPsi(ancestorTypeDef, facetKey)) {
                    return true;
                }
            }
        }
        return false;
    }

    private record OriginInfo(String origin, String status) {}

    private static OriginInfo resolveFacetOrigin(
            TypeDefinition rootTypeDef,
            List<String> trace,
            String currentAlias,
            String baseType,
            String facetKey
    ) {
        return resolveFacetOrigin(rootTypeDef, trace, currentAlias, baseType, facetKey, false, false);
    }

    private static OriginInfo resolveFacetOrigin(
            TypeDefinition rootTypeDef,
            List<String> trace,
            String currentAlias,
            String baseType,
            String facetKey,
            boolean effectiveValue,
            boolean isComposite
    ) {
        if (hasExplicitFacetInPsi(rootTypeDef, facetKey)) {
            String typeNameWithSigil = currentAlias.startsWith(StvnVocabulary.SIGIL_TYPIC)
                ? currentAlias
                : (StvnVocabulary.SIGIL_TYPIC + currentAlias);
            return new OriginInfo("Declared on<br/><a href=\"psi_element://TypeDefinition/" + typeNameWithSigil + "\"><code>" + typeNameWithSigil + "</code></a>", "Active Override");
        }

        var file = rootTypeDef.getContainingFile();
        for (int i = 1; i < trace.size(); i++) {
            var alias = trace.get(i);
            if (file != null && alias.startsWith(StvnVocabulary.SIGIL_TYPIC)) {
                var ancestorTypeDef = StvnTypeReference.resolveTypeDefinitionAtContext(rootTypeDef, alias);
                if (ancestorTypeDef != null && hasExplicitFacetInPsi(ancestorTypeDef, facetKey)) {
                    String aliasWithSigil = alias.startsWith(StvnVocabulary.SIGIL_TYPIC)
                        ? alias
                        : (StvnVocabulary.SIGIL_TYPIC + alias);
                    return new OriginInfo("Inherited from<br/><a href=\"psi_element://TypeDefinition/" + aliasWithSigil + "\"><code>" + aliasWithSigil + "</code></a>", "Inherited");
                }
            }
        }

        if (isComposite && (StvnVocabulary.FACET_NAME_EQUATABLE.equals(facetKey) || StvnVocabulary.FACET_NAME_COMPARABLE.equals(facetKey))) {
            return resolveDerivedTraitOrigin(rootTypeDef, baseType, facetKey, effectiveValue);
        }

        return new OriginInfo("Default (" + formatDefaultOriginBaseType(baseType) + ")", "Default");
    }

    private static String formatDefaultOriginBaseType(String baseType) {
        String trimmed = baseType.trim();
        if (trimmed.equals(StvnVocabulary.TYPE_ENUM)
                || trimmed.startsWith(StvnVocabulary.TYPE_ENUM + " ")
                || trimmed.startsWith(StvnVocabulary.TYPE_ENUM + "[")) {
            return StvnVocabulary.TYPE_ENUM;
        }
        return trimmed;
    }

    private static OriginInfo resolveDerivedTraitOrigin(
            TypeDefinition rootTypeDef,
            String baseType,
            String facetKey,
            boolean effectiveValue
    ) {
        if (effectiveValue) {
            return new OriginInfo("Derived (all constituent fields conform)", "Derived");
        }

        boolean isComparable = StvnVocabulary.FACET_NAME_COMPARABLE.equals(facetKey);
        if (isComparable && (baseType.startsWith(StvnVocabulary.TYPE_SET) || baseType.startsWith(StvnVocabulary.TYPE_MAP))) {
            return new OriginInfo("Derived (unordered collection)", "Derived");
        }

        var nonConforming = extractNonConformingConstituents(rootTypeDef, isComparable);
        if (nonConforming.isEmpty()) {
            if (isComparable && (baseType.startsWith(StvnVocabulary.TYPE_SET) || baseType.startsWith(StvnVocabulary.TYPE_MAP))) {
                return new OriginInfo("Derived (unordered collection)", "Derived");
            }
            return new OriginInfo("Derived (constituent lacks trait)", "Derived");
        }

        String label = isComparable ? "non-comparable: " : "non-equatable: ";
        return new OriginInfo("Derived (" + label + String.join(", ", nonConforming) + ")", "Derived");
    }

    private static List<String> extractNonConformingConstituents(TypeDefinition typeDef, boolean checkComparable) {
        var infos = checkComparable
            ? StvnTraitViolationQuickFixProvider.extractNonComparableConstituents(typeDef)
            : StvnTraitViolationQuickFixProvider.extractNonConformingConstituents(typeDef);
        var labels = new LinkedHashSet<String>();
        for (var info : infos) {
            labels.add(escapeHtmlBody(info.label()));
        }
        return List.copyOf(labels);
    }

    private static boolean hasExplicitFacetInPsi(TypeDefinition typeDef, String facetKey) {
        var schemaType = typeDef.getSchemaType();
        if (schemaType != null && hasFacetInMap(schemaType.getMetadataMap(), facetKey)) {
            return true;
        }
        return hasFacetInMap(typeDef.getMetadataMap(), facetKey);
    }

    private static boolean hasFacetInMap(@Nullable MetadataMap metaMap, String facetKey) {
        if (metaMap == null) return false;
        for (var entry : metaMap.getMetadataEntryList()) {
            if (matchesFacetEntry(entry, facetKey)) {
                return true;
            }
        }
        return false;
    }

    private static boolean matchesFacetEntry(MetadataEntry entry, String facetKey) {
        var text = entry.getText().trim();
        return switch (facetKey) {
            case StvnVocabulary.FACET_NAME_PRESERVE_INDENT ->
                entry.getMetadataTrait() != null || hasExactFacetTag(text, StvnVocabulary.FACET_KW_PRESERVE_INDENT);
            case StvnVocabulary.FACET_NAME_MIN_SIZE ->
                hasExactFacetTag(text, StvnVocabulary.FACET_KW_MIN_SIZE);
            case StvnVocabulary.FACET_NAME_MAX_SIZE ->
                hasExactFacetTag(text, StvnVocabulary.FACET_KW_MAX_SIZE);
            case StvnVocabulary.FACET_NAME_REGEX ->
                hasExactFacetTag(text, StvnVocabulary.FACET_KW_REGEX);
            case StvnVocabulary.FACET_NAME_EQUATABLE ->
                hasExactFacetTag(text, StvnVocabulary.FACET_KW_EQUATABLE);
            case StvnVocabulary.FACET_NAME_COMPARABLE ->
                hasExactFacetTag(text, StvnVocabulary.FACET_KW_COMPARABLE);
            default ->
                hasExactFacetTag(text, StvnVocabulary.SIGIL_VALUE + facetKey);
        };
    }

    private static boolean hasExactFacetTag(String entryText, String facetTag) {
        var trimmed = entryText.trim();
        if (!trimmed.startsWith(facetTag)) {
            return false;
        }
        return trimmed.length() == facetTag.length()
            || Character.isWhitespace(trimmed.charAt(facetTag.length()));
    }

    private static boolean containsExactFacetToken(String message, String facetTag) {
        int index = 0;
        while ((index = message.indexOf(facetTag, index)) >= 0) {
            int end = index + facetTag.length();
            boolean validEnd = end == message.length()
                || (!Character.isLetterOrDigit(message.charAt(end)) && message.charAt(end) != '_');
            if (validEnd) {
                return true;
            }
            index = end;
        }
        return false;
    }

    @Override
    public @Nullable String getQuickNavigateInfo(PsiElement element, @Nullable PsiElement originalElement) {
        var settings = StvnProjectSettings.getInstance(element.getProject());
        if (settings != null && !settings.getState().showHoverDocs) {
            return null;
        }
        if (element instanceof StvnFenceDelimiterNavigationTarget fenceTarget) {
            return formatFenceDelimiterQuickNavigateInfo(fenceTarget);
        }
        if (isContainerDocumentationSuppressionTarget(element) || (originalElement != null && isContainerDocumentationSuppressionTarget(originalElement))) {
            return null;
        }
        var target = getDocumentationElement(element, originalElement);
        if (target == null) {
            return null;
        }

        var unqualifiedNotice = checkUnqualifiedPreludeReferenceNotice(target, element, originalElement);
        if (unqualifiedNotice != null) {
            TypeKeyword targetKw = (element instanceof TypeKeyword kw) ? kw : (originalElement != null ? PsiTreeUtil.getParentOfType(originalElement, TypeKeyword.class, false) : null);
            var text = targetKw != null ? safeTrimmedText(targetKw) : safeTrimmedText(element);
            if (text.isEmpty()) {
                return null;
            }
            var name = text.startsWith(StvnVocabulary.SIGIL_TYPIC) ? text.substring(1) : text;
            var preludeDef = StvnPreludeBridge.resolvePreludeTypeDefinition(element.getProject(), text);
            var pkgPath = preludeDef != null ? StvnPreludeBridge.getPreludePackagePath(preludeDef) : StvnVocabulary.PRELUDE_PACKAGE;
            return "Unqualified reference to Standard Library Prelude type '" + pkgPath + "/" + name + "'";
        }

        if (target instanceof TypeDefinition typeDef) {
            var reservedLhs = extractReservedLhsTargetKeyword(typeDef);
            if (reservedLhs != null) {
                var specQuick = getBuiltInSpecificationQuickNavigateInfo(reservedLhs);
                if (specQuick != null) {
                    return specQuick;
                }
            }
            var keyword = typeDef.getTypeKeyword();
            if (keyword != null) {
                var kwText = keyword.getText();
                if (kwText.startsWith(StvnVocabulary.PRELUDE_PACKAGE + "/")) {
                    kwText = StvnVocabulary.SIGIL_TYPIC + kwText.substring(kwText.lastIndexOf('/') + 1);
                }
                var specQuick = getBuiltInSpecificationQuickNavigateInfo(kwText);
                if (specQuick != null && (typeDef.getContainingFile() == null || typeDef.getContainingFile().getName().contains("prelude"))) {
                    return specQuick;
                }
                var trace = StvnTypeReference.extractResolutionTrace(keyword);
                var resolutionStr = String.join(" -> ", trace);
                return "Type Alias: " + resolutionStr;
            }
        }

        if (target instanceof org.stvnadore.psi.UseMapAlias alias) {
            var list = alias.getTypeKeywordList();
            var useElem = PsiTreeUtil.getParentOfType(alias, org.stvnadore.psi.UseElement.class);
            var targetText = useElem != null && useElem.getUseTarget() != null ? useElem.getUseTarget().getText() : "";
            if (list.size() >= 2) {
                var remote = list.get(0).getText();
                var local = list.get(1).getText();
                if (remote.equals(local)) {
                    return "Scoped Import: " + local + " from " + targetText;
                } else {
                    var bare = remote.startsWith(StvnVocabulary.SIGIL_TYPIC) ? remote.substring(1) : remote;
                    return "Renamed Reference: " + local + " -> " + targetText + "/" + bare;
                }
            }
            var valList = alias.getValueKeywordList();
            if (valList.size() >= 2) {
                var remote = valList.get(0).getText();
                var local = valList.get(1).getText();
                if (remote.equals(local)) {
                    return "Scoped Import: " + local + " from " + targetText;
                } else {
                    return "Renamed Reference: " + local + " -> "
                        + StvnConstantReference.buildPackageConstantFqni(targetText, remote);
                }
            }
        }

        if (target instanceof ConstantDefinition constDef) {
            var keyword = constDef.getValueKeyword();
            var schemaType = constDef.getSchemaType();
            if (keyword != null && schemaType != null) {
                return "Constant: " + keyword.getText() + " " + StvnSchemaFormatter.formatSchema(schemaType);
            }
        }

        if (target instanceof ValueKeyword valKw && valKw.getParent() instanceof ConstantDefinition constDef) {
            var keyword = constDef.getValueKeyword();
            var schemaType = constDef.getSchemaType();
            if (keyword != null && schemaType != null) {
                return "Constant: " + keyword.getText() + " " + StvnSchemaFormatter.formatSchema(schemaType);
            }
        }

        if (target instanceof ValueKeyword valKw && valKw.getParent() instanceof org.stvnadore.psi.EnumDef enumDef) {
            var typeDef = PsiTreeUtil.getParentOfType(enumDef, TypeDefinition.class);
            var typeName = (typeDef != null && typeDef.getTypeKeyword() != null) ? typeDef.getTypeKeyword().getText() : "Enum";
            return "Enum Variant: " + valKw.getText() + " in " + typeName;
        }

        if (target instanceof MetaEntry
                || (target.getNode() != null
                    && target.getNode().getElementType() == StvnTypes.KW_META
                    && target.getParent() instanceof MetaEntry)) {
            return "Root Metadata Section: " + StvnVocabulary.KEYWORD_META + " -> " + StvnVocabulary.META_TYPE_DOCUMENT_META;
        }

        if (target instanceof MetaNameFacet) {
            return "Root Metadata Facet: #name -> :org/stvnadore/prelude/meta/StvnPosixId64";
        }

        if (target instanceof MetaDomainFacet) {
            return "Root Metadata Facet: #domain -> :org/stvnadore/prelude/meta/StvnPosixId64";
        }

        if (target instanceof MetaKindFacet) {
            return "Root Metadata Facet: #kind -> :org/stvnadore/prelude/meta/StvnDocumentKind";
        }

        if (target instanceof MetaKindValue kindVal) {
            return "Document Kind Variant: " + kindVal.getText().trim() + " in :StvnDocumentKind";
        }

        if (target instanceof TypeKeyword typeKw) {
            var text = typeKw.getText().trim();
            var quickInfo = getBuiltInSpecificationQuickNavigateInfo(text);
            if (quickInfo != null) {
                return quickInfo;
            }
        }

        if (target instanceof AtomicType atomicType) {
            var text = atomicType.getText().trim();
            var quickInfo = getBuiltInSpecificationQuickNavigateInfo(text);
            if (quickInfo != null) {
                return quickInfo;
            }
        }

        if (target instanceof MetadataValue metaVal) {
            return renderMetadataFacetValueCard(metaVal);
        }

        if (target instanceof VariantList variantList) {
            return renderMetadataFilterListCard(variantList);
        }

        MetadataEntry kwQuickEntry = PsiTreeUtil.getParentOfType(target, MetadataEntry.class, false);
        if (kwQuickEntry != null
                && PsiTreeUtil.isAncestor(StvnMetadataOrderInspection.resolveMetadataEntryKeywordPsi(kwQuickEntry), target, false)) {
            return renderMetadataEntryFacetCard(kwQuickEntry);
        }

        if (target instanceof MetadataEntry entry) {
            return renderMetadataEntryFacetCard(entry);
        }

        if (target instanceof ProductType productType) {
            var firstChild = productType.getFirstChild();
            var text = firstChild != null ? firstChild.getText().trim() : productType.getText().trim();
            var quickInfo = getBuiltInSpecificationQuickNavigateInfo(text);
            if (quickInfo != null) {
                return quickInfo;
            }
        }

        if (target instanceof CollectionType collType) {
            var firstChild = collType.getFirstChild();
            var text = firstChild != null ? firstChild.getText().trim() : collType.getText().trim();
            var quickInfo = getBuiltInSpecificationQuickNavigateInfo(text);
            if (quickInfo != null) {
                return quickInfo;
            }
        }

        if (target instanceof SumType sumType) {
            var firstChild = sumType.getFirstChild();
            var text = firstChild != null ? firstChild.getText().trim() : sumType.getText().trim();
            var quickInfo = getBuiltInSpecificationQuickNavigateInfo(text);
            if (quickInfo != null) {
                return quickInfo;
            }
        }

        if (target instanceof Value value) {
            var typeLabel = StvnTypeResolver.resolveValueType(value);
            if (typeLabel != null) {
                return "Value Type: " + typeLabel;
            }
        }

        return null;
    }

    private static String formatFenceDelimiterQuickNavigateInfo(StvnFenceDelimiterNavigationTarget fenceTarget) {
        String prefix = fenceTarget.targetSide() == DelimiterSide.OPEN
            ? "Opening fence delimiter "
            : "Closing fence delimiter ";
        return prefix
            + escapeHtmlBody(fenceTarget.getText())
            + " (line " + fenceTarget.targetOneBasedLineNumber() + ")";
    }

    private static String renderFenceDelimiterNavigationDoc(StvnFenceDelimiterNavigationTarget fenceTarget) {
        String headerLabel = fenceTarget.targetSide() == DelimiterSide.OPEN
            ? "Opening Fence Delimiter"
            : "Closing Fence Delimiter";
        return "<b>" + headerLabel + ":</b> <code>" + escapeHtmlBody(fenceTarget.getText()) + "</code><br/>"
            + "<b>Discriminator Tag:</b> <code>" + escapeHtmlBody(fenceTarget.tag()) + "</code><br/>"
            + "<b>Target Line:</b> <code>" + fenceTarget.targetOneBasedLineNumber() + "</code>";
    }

    private static @Nullable String getBuiltInSpecificationDoc(String keyword) {
        if (keyword.startsWith(StvnVocabulary.PRELUDE_PACKAGE + "/")) {
            var shortName = StvnVocabulary.SIGIL_TYPIC + keyword.substring(keyword.lastIndexOf('/') + 1);
            var preludeDoc = getBuiltInPreludeDoc(shortName);
            if (preludeDoc != null) {
                return preludeDoc.replace("<b>Standard Library Prelude:</b> " + shortName, "<b>Standard Library Prelude:</b> " + keyword);
            }
            return null;
        }
        var temporalDoc = getBuiltInTemporalDoc(keyword);
        if (temporalDoc != null) {
            return temporalDoc;
        }
        var preludeDoc = getBuiltInPreludeDoc(keyword);
        if (preludeDoc != null) {
            return preludeDoc;
        }

        if (keyword.equals(StvnVocabulary.TYPE_BOOLEAN)) {
            return """
                <b>Built-in Primitive:</b> :Boolean<br/>
                <hr/>
                Represents a strict mathematical boolean truth value.<br/>
                <b>Allowed Literals:</b> <code>#TRUE</code>, <code>#FALSE</code>, <code>#T</code>, <code>#F</code>.<br/>
                <b>Constraint:</b> Prohibits integer truthiness (<code>0</code> / <code>1</code>).<br/>
                <b>Supported Facets:</b> <code>#equatable</code>, <code>#comparable</code>.
                """;
        }

        if (keyword.equals(StvnVocabulary.TYPE_INT)) {
            return """
                <b>Built-in Numeric:</b> :Int<br/>
                <hr/>
                Represents an integer value.<br/>
                <b>Lexical Forms:</b> Decimal (<code>42</code>), Hex (<code>0x2A</code>), Binary (<code>0b101010</code>), Octal (<code>0o52</code>).<br/>
                <b>Supported Facets:</b> <code>#size</code>, <code>#unsigned</code>, <code>#minIncl</code>, <code>#maxExcl</code>, <code>#equatable</code>, <code>#comparable</code>.
                """;
        }

        if (keyword.equals(StvnVocabulary.TYPE_FLOAT)) {
            return """
                <b>Built-in Floating-Point:</b> :Float<br/>
                <b>Default Representation:</b> <code>64-bit IEEE-754 double precision</code> (implicit default &mdash; omit <code>#size 64</code> to avoid <code>W003</code>)<br/>
                <hr/>
                Represents an IEEE-754 floating-point or arbitrary-precision exact decimal numeric value.<br/>
                """ + formatFloatThreeModeGuidanceHtml() + """
                <b>Lexical Form:</b> Standard decimal or scientific notation with decimal point (e.g. <code>3.14159</code>, <code>-0.5</code>, <code>1.0e+6</code>).<br/>
                <b>Supported Facets:</b> <code>#size</code>, <code>#exact</code>, <code>#maxSize</code> (with <code>#exact</code>), <code>#minIncl</code>, <code>#maxIncl</code>, <code>#minExcl</code>, <code>#maxExcl</code>, <code>#equatable</code>, <code>#comparable</code>.
                """;
        }

        if (keyword.equals(StvnVocabulary.TYPE_STRING)) {
            return """
                <b>Built-in String Type:</b> :String<br/>
                <hr/>
                Represents an unbounded UTF-8 text string (up to maximum allocation size of 16,777,216 characters).<br/>
                <b>Forms:</b> Simple double-quoted (<code>"text"</code>), Fenced verbatim (<code>\"\"\"[TAG]...[TAG]\"\"\"</code>).<br/>
                <b>Supported Facets:</b> <code>#minSize</code>, <code>#maxSize</code>, <code>#minIncl</code>, <code>#minExcl</code>, <code>#maxIncl</code>, <code>#maxExcl</code>, <code>#regex</code>, <code>#preserveIndent</code>, <code>#equatable</code>, <code>#comparable</code>.
                """;
        }

        return switch (keyword) {
            case StvnVocabulary.TYPE_TUPLE -> """
                <b>Product Type Constructor:</b> :Tuple( :T1 :T2 ... )<br/>
                <hr/>
                Defines a fixed-length, heterogeneous positional product type.<br/>
                <b>Payload Syntax:</b> Parenthesized values: <code>( val1 val2 ... )</code>.
                """;
            case StvnVocabulary.TYPE_MAP -> """
                <b>Collection Constructor:</b> :Map( :KeyType :ValType )<br/>
                <hr/>
                Defines a key-value mapping with strictly unique keys.<br/>
                <b>Payload Syntax:</b> <code>{ [ key1 val1 ] [ key2 val2 ] }</code>.
                """;
            case StvnVocabulary.TYPE_SEQ -> """
                <b>Collection Constructor:</b> :Seq( :ElemType )<br/>
                <hr/>
                Defines an ordered homogeneous sequence of elements.<br/>
                <b>Payload Syntax:</b> <code>[ elem1 elem2 ... ]</code>.
                """;
            case StvnVocabulary.TYPE_SET -> """
                <b>Collection Constructor:</b> :Set( :ElemType )<br/>
                <hr/>
                Defines an unordered homogeneous collection of unique elements.<br/>
                <b>Payload Syntax:</b> <code>[ elem1 elem2 ... ]</code>.
                """;
            case StvnVocabulary.TYPE_OPTION -> """
                <b>Sum Type Constructor:</b> :Option( :Type )<br/>
                <hr/>
                Defines an optional algebraic value representing presence or absence.<br/>
                <b>Variants:</b> <code>#Some value</code> (or <code>#S value</code> / inferred) vs. <code>#None</code> (or <code>#N</code>).
                """;
            case StvnVocabulary.TYPE_EITHER -> """
                <b>Sum Type Constructor:</b> :Either( :LeftType :RightType )<br/>
                <hr/>
                Defines a disjoint union of exactly two distinct types.<br/>
                <b>Variants:</b> <code>#Left val</code> (or <code>#L val</code>) vs. <code>#Right val</code> (or <code>#R val</code>).
                """;
            case StvnVocabulary.TYPE_UNION -> """
                <b>Algebraic Union Constructor:</b> :Union( :T1 :T2 ... :Tn )<br/>
                <hr/>
                Defines an n-ary tagged algebraic union.<br/>
                <b>Variants:</b> Explicit tag prefix <code>#1 val</code>, <code>#2 val</code>, or compiler-inferred disambiguation.
                """;
            case StvnVocabulary.TYPE_ENUM -> """
                <b>Enumeration Constructor:</b> :Enum [ #val1 #val2 ... ]<br/>
                <hr/>
                Defines a closed set of symbolic value keywords.<br/>
                <b>Payload Syntax:</b> <code>#val1</code>.
                """;
            default -> null;
        };
    }

    private static @Nullable String getBuiltInSpecificationQuickNavigateInfo(String keyword) {
        if (keyword.startsWith(StvnVocabulary.PRELUDE_PACKAGE + "/")) {
            var shortName = StvnVocabulary.SIGIL_TYPIC + keyword.substring(keyword.lastIndexOf('/') + 1);
            var preludeQuick = getBuiltInPreludeQuickNavigateInfo(shortName);
            if (preludeQuick != null) {
                return "Standard Library Prelude: " + keyword;
            }
            return null;
        }
        var temporalQuick = getBuiltInTemporalQuickNavigateInfo(keyword);
        if (temporalQuick != null) {
            return temporalQuick;
        }
        var preludeQuick = getBuiltInPreludeQuickNavigateInfo(keyword);
        if (preludeQuick != null) {
            return preludeQuick;
        }

        if (keyword.equals(StvnVocabulary.TYPE_BOOLEAN)) {
            return "Primitive Type: :Boolean";
        }
        if (keyword.equals(StvnVocabulary.TYPE_INT)) {
            return "Primitive Type: :Int (Integer)";
        }
        if (keyword.equals(StvnVocabulary.TYPE_FLOAT)) {
            return "Primitive Type: :Float (Floating-Point)";
        }
        if (keyword.equals(StvnVocabulary.TYPE_STRING)) {
            return "Primitive Type: :String (UTF-8 String)";
        }

        return switch (keyword) {
            case StvnVocabulary.TYPE_TUPLE -> "Product Type Constructor: :Tuple( ... )";
            case StvnVocabulary.TYPE_MAP -> "Collection Constructor: :Map( :Key :Val )";
            case StvnVocabulary.TYPE_SEQ -> "Collection Constructor: :Seq( :Elem )";
            case StvnVocabulary.TYPE_SET -> "Collection Constructor: :Set( :Elem )";
            case StvnVocabulary.TYPE_OPTION -> "Sum Type Constructor: :Option( :Type )";
            case StvnVocabulary.TYPE_EITHER -> "Sum Type Constructor: :Either( :Left :Right )";
            case StvnVocabulary.TYPE_UNION -> "Algebraic Union Constructor: :Union( ... )";
            case StvnVocabulary.TYPE_ENUM -> "Enumeration Constructor: :Enum [ ... ]";
            default -> null;
        };
    }

    private static @Nullable String getBuiltInPreludeDoc(String keyword) {
        return switch (keyword) {
            case ":IPv4" -> """
                <b>Standard Library Prelude:</b> :IPv4<br/>
                <b>Underlying Type:</b> <code>:String</code><br/>
                <b>Validation Constraint:</b> <code>#regex "^((25[0-5]|(2[0-4]|1[0-9]|[1-9]|)[0-9])\\.?\\b){4}$"</code><br/>
                <hr/>
                Represents a standard <b>dotted-quad IPv4 internet protocol address</b> spanning <code>0.0.0.0</code> through <code>255.255.255.255</code>.<br/>
                <b>Lexical Form:</b> Four decimal octets (0–255) separated by periods (<code>.</code>).<br/>
                <b>Examples:</b> <code>"127.0.0.1"</code>, <code>"192.168.1.1"</code>, <code>"10.0.0.1"</code>, <code>"255.255.255.255"</code>.
                """;
            case ":UuidLowerCase" -> """
                <b>Standard Library Prelude:</b> :UuidLowerCase<br/>
                <b>Underlying Type:</b> <code>{ #minSize 36 #maxSize 36 #regex #UUID_LOWER_CASE_REGEX } :String</code><br/>
                <hr/>
                Represents an <b>RFC 4122 Universally Unique Identifier</b> in strict lowercase hexadecimal format.<br/>
                <b>Lexical Form:</b> Fixed 36-character string in 8-4-4-4-12 hyphenated lowercase notation.<br/>
                <b>Examples:</b> <code>"123e4567-e89b-12d3-a456-426614174000"</code>, <code>"f47ac10b-58cc-4372-a567-0e02b2c3d479"</code>.
                """;
            case ":UuidMixedCase" -> """
                <b>Standard Library Prelude:</b> :UuidMixedCase<br/>
                <b>Underlying Type:</b> <code>{ #minSize 36 #maxSize 36 #regex #UUID_MIXED_CASE_REGEX } :String</code><br/>
                <hr/>
                Represents an <b>RFC 4122 Universally Unique Identifier</b> in case-insensitive mixed hexadecimal format.<br/>
                <b>Lexical Form:</b> Fixed 36-character string in 8-4-4-4-12 hyphenated mixed-case notation.<br/>
                <b>Examples:</b> <code>"123E4567-E89B-12D3-A456-426614174000"</code>.
                """;
            case ":Uuid" -> """
                <b>Standard Library Prelude:</b> :Uuid<br/>
                <b>Underlying Type:</b> <code>{ #size 36 } :String</code><br/>
                <b>Validation Constraint:</b> <code>#regex "^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$"</code><br/>
                <hr/>
                Represents an <b>RFC 4122 Universally Unique Identifier</b> (ITU-T X.667).<br/>
                <b>Lexical Form:</b> Fixed 36-character string in 8-4-4-4-12 hyphenated hexadecimal notation.<br/>
                <b>Examples:</b> <code>"123e4567-e89b-12d3-a456-426614174000"</code>, <code>"f47ac10b-58cc-4372-a567-0e02b2c3d479"</code>.
                """;
            case ":Ulid" -> """
                <b>Standard Library Prelude:</b> :Ulid<br/>
                <b>Underlying Type:</b> <code>{ #size 26 } :String</code><br/>
                <b>Validation Constraint:</b> <code>#regex "^[0-7][0-9A-HJKMNP-TV-Z]{25}$"</code><br/>
                <hr/>
                Represents a <b>Universally Unique Lexicographically Sortable Identifier</b> encoded in Crockford's Base32.<br/>
                <b>Lexical Form:</b> Fixed 26-character alphanumeric string (excludes <code>I</code>, <code>L</code>, <code>O</code>, <code>U</code>; first character in <code>0-7</code>).<br/>
                <b>Examples:</b> <code>"01ARZ3NDEKTSV4RRFFQ69G5FAV"</code>, <code>"01EDZZZG8X69W1V3Q2P8P5MNQ3"</code>.
                """;
            case ":Sha256LowerCase" -> """
                <b>Standard Library Prelude:</b> :Sha256LowerCase<br/>
                <b>Underlying Type:</b> <code>{ #minSize 64 #maxSize 64 #regex #SHA256_LOWER_CASE_REGEX } :String</code><br/>
                <hr/>
                Represents a <b>SHA-256 cryptographic hash</b> in strict lowercase hexadecimal notation.<br/>
                <b>Lexical Form:</b> Fixed 64-character lowercase hexadecimal string.<br/>
                <b>Examples:</b> <code>"ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"</code>.
                """;
            case ":Sha256MixedCase" -> """
                <b>Standard Library Prelude:</b> :Sha256MixedCase<br/>
                <b>Underlying Type:</b> <code>{ #minSize 64 #maxSize 64 #regex #SHA256_MIXED_CASE_REGEX } :String</code><br/>
                <hr/>
                Represents a <b>SHA-256 cryptographic hash</b> in case-insensitive mixed hexadecimal notation.<br/>
                <b>Lexical Form:</b> Fixed 64-character hexadecimal string.<br/>
                <b>Examples:</b> <code>"BA7816BF8F01CFEA414140DE5DAE2223B00361A396177A9CB410FF61F20015AD"</code>.
                """;
            case ":Sha256" -> """
                <b>Standard Library Prelude:</b> :Sha256<br/>
                <b>Underlying Type:</b> <code>{ #size 64 } :String</code><br/>
                <b>Validation Constraint:</b> <code>#regex "^[0-9a-fA-F]{64}$"</code><br/>
                <hr/>
                Represents a <b>SHA-256 cryptographic hash (64 hex characters)</b>.<br/>
                <b>Lexical Form:</b> Fixed 64-character hexadecimal string.<br/>
                <b>Examples:</b> <code>"ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"</code>, <code>"e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"</code>.
                """;
            case ":SemVer" -> """
                <b>Standard Library Prelude:</b> :SemVer<br/>
                <b>Underlying Type:</b> <code>:String</code><br/>
                <b>Validation Constraint:</b> <code>#regex "^(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)\\.(0|[1-9][0-9]*)(?:-((?:0|[1-9][0-9]*|[0-9]*[a-zA-Z-][0-9a-zA-Z-]*)(?:\\.(?:0|[1-9][0-9]*|[0-9]*[a-zA-Z-][0-9a-zA-Z-]*))*))?(?:\\+([0-9a-zA-Z-]+(?:\\.[0-9a-zA-Z-]+)*))?$"</code><br/>
                <hr/>
                Represents a release version adhering to the <b>Semantic Versioning 2.0.0 specification</b>.<br/>
                <b>Lexical Form:</b> <code>MAJOR.MINOR.PATCH[-PRERELEASE][+BUILD]</code> without leading zeros in numeric components.<br/>
                <b>Examples:</b> <code>"1.0.0"</code>, <code>"2.1.4-beta.1"</code>, <code>"0.3.0-alpha.1+20260819"</code>.
                """;
            case ":EmailLowerCase" -> """
                <b>Standard Library Prelude:</b> :EmailLowerCase<br/>
                <b>Underlying Type:</b> <code>{ #minSize 3 #maxSize 254 #regex #EMAIL_LOWER_CASE_REGEX } :String</code><br/>
                <hr/>
                Represents an <b>RFC 5322 electronic mail address</b> in strict lowercase format.<br/>
                <b>Lexical Form:</b> Standard <code>local-part@domain.tld</code> syntax restricted to lowercase characters.<br/>
                <b>Examples:</b> <code>"developer@stvnadore.org"</code>, <code>"jane.doe@example.com"</code>.
                """;
            case ":EmailMixedCase" -> """
                <b>Standard Library Prelude:</b> :EmailMixedCase<br/>
                <b>Underlying Type:</b> <code>{ #minSize 3 #maxSize 254 #regex #EMAIL_MIXED_CASE_REGEX } :String</code><br/>
                <hr/>
                Represents an <b>RFC 5322 electronic mail address</b> permitting mixed-case characters.<br/>
                <b>Lexical Form:</b> Standard <code>local-part@domain.tld</code> syntax.<br/>
                <b>Examples:</b> <code>"Developer@stvnadore.org"</code>, <code>"Jane.Doe@Example.COM"</code>.
                """;
            case ":Email" -> """
                <b>Standard Library Prelude:</b> :Email<br/>
                <b>Underlying Type:</b> <code>:String</code><br/>
                <b>Validation Constraint:</b> <code>#regex "^[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}$"</code><br/>
                <hr/>
                Represents an <b>RFC 5322 electronic mail address</b>.<br/>
                <b>Lexical Form:</b> Standard <code>local-part@domain.tld</code> syntax with valid TLD.<br/>
                <b>Examples:</b> <code>"developer@stvnadore.org"</code>, <code>"jane.doe@subdomain.example.com"</code>.
                """;
            case ":Port" -> """
                <b>Standard Library Prelude:</b> :Port<br/>
                <b>Underlying Type:</b> <code>{ #unsigned #size 16 } :Int</code><br/>
                <b>Validation Constraint:</b> <code>#minIncl 1 #maxExcl 65536</code><br/>
                <hr/>
                Represents a valid <b>TCP/UDP network socket port number</b>.<br/>
                <b>Allowed Range:</b> <code>1</code> through <code>65535</code> (inclusive). Prohibits port <code>0</code>.<br/>
                <b>Examples:</b> <code>80</code>, <code>443</code>, <code>8080</code>, <code>5432</code>, <code>65535</code>.
                """;
            case ":Percentage" -> """
                <b>Standard Library Prelude:</b> :Percentage<br/>
                <b>Underlying Type:</b> <code>{ #size 64 } :Float</code><br/>
                <b>Validation Constraint:</b> <code>#minIncl 0.0 #maxIncl 100.0</code><br/>
                <hr/>
                Represents a <b>percentage ratio</b> bounded between 0% and 100%.<br/>
                <b>Allowed Range:</b> <code>0.0</code> through <code>100.0</code> (inclusive).<br/>
                <b>Examples:</b> <code>0.0</code>, <code>50.0</code>, <code>99.95</code>, <code>100.0</code>.
                """;
            case ":Probability" -> """
                <b>Standard Library Prelude:</b> :Probability<br/>
                <b>Underlying Type:</b> <code>{ #size 64 } :Float</code><br/>
                <b>Validation Constraint:</b> <code>#minIncl 0.0 #maxIncl 1.0</code><br/>
                <hr/>
                Represents a <b>normalized statistical probability measure</b>.<br/>
                <b>Allowed Range:</b> <code>0.0</code> through <code>1.0</code> (inclusive).<br/>
                <b>Examples:</b> <code>0.0</code>, <code>0.5</code>, <code>0.7071</code>, <code>1.0</code>.
                """;
            case ":Currency" -> """
                <b>Standard Library Prelude:</b> :Currency<br/>
                <b>Underlying Type:</b> <code>{ #exact } :Float</code><br/>
                <hr/>
                Represents an <b>arbitrary-precision exact decimal currency amount</b>.<br/>
                <b>Constraint:</b> Eliminates binary IEEE 754 floating-point rounding inaccuracies.<br/>
                <b>Examples:</b> <code>19.99</code>, <code>1500.50</code>, <code>0.01</code>, <code>-42.50</code>.
                """;
            case ":Latitude" -> """
                <b>Standard Library Prelude:</b> :Latitude<br/>
                <b>Underlying Type:</b> <code>{ #size 64 } :Float</code><br/>
                <b>Validation Constraint:</b> <code>#minIncl -90.0 #maxIncl 90.0</code><br/>
                <hr/>
                Represents a <b>geographic latitude coordinate</b> (North-South angle).<br/>
                <b>Allowed Range:</b> <code>-90.0</code> (South Pole) through <code>+90.0</code> (North Pole).<br/>
                <b>Examples:</b> <code>0.0</code> (Equator), <code>37.7749</code> (San Francisco), <code>-33.8688</code> (Sydney).
                """;
            case ":Longitude" -> """
                <b>Standard Library Prelude:</b> :Longitude<br/>
                <b>Underlying Type:</b> <code>{ #size 64 } :Float</code><br/>
                <b>Validation Constraint:</b> <code>#minIncl -180.0 #maxIncl 180.0</code><br/>
                <hr/>
                Represents a <b>geographic longitude coordinate</b> (East-West angle from Prime Meridian).<br/>
                <b>Allowed Range:</b> <code>-180.0</code> through <code>+180.0</code>.<br/>
                <b>Examples:</b> <code>0.0</code> (Prime Meridian), <code>-122.4194</code> (San Francisco), <code>151.2093</code> (Sydney).
                """;
            default -> null;
        };
    }

    private static @Nullable String getBuiltInPreludeQuickNavigateInfo(String keyword) {
        return switch (keyword) {
            case ":IPv4" -> "Standard Prelude Type: :IPv4 (Dotted-Quad IPv4 Address)";
            case ":UuidLowerCase" -> "Standard Prelude Type: :UuidLowerCase (RFC 4122 Lowercase UUID)";
            case ":UuidMixedCase" -> "Standard Prelude Type: :UuidMixedCase (RFC 4122 Mixed-Case UUID)";
            case ":Uuid" -> "Standard Prelude Type: :Uuid (RFC 4122 UUID)";
            case ":Ulid" -> "Standard Prelude Type: :Ulid (Crockford Base32 ULID)";
            case ":Sha256LowerCase" -> "Standard Prelude Type: :Sha256LowerCase (SHA-256 lowercase hash)";
            case ":Sha256MixedCase" -> "Standard Prelude Type: :Sha256MixedCase (SHA-256 mixed-case hash)";
            case ":Sha256" -> "Standard Prelude Type: :Sha256 (SHA-256 cryptographic hash (64 hex characters))";
            case ":SemVer" -> "Standard Prelude Type: :SemVer (Semantic Version 2.0.0)";
            case ":EmailLowerCase" -> "Standard Prelude Type: :EmailLowerCase (RFC 5322 Lowercase Email)";
            case ":EmailMixedCase" -> "Standard Prelude Type: :EmailMixedCase (RFC 5322 Mixed-Case Email)";
            case ":Email" -> "Standard Prelude Type: :Email (RFC 5322 Email Address)";
            case ":Port" -> "Standard Prelude Type: :Port (TCP/UDP Port 1-65535)";
            case ":Percentage" -> "Standard Prelude Type: :Percentage (Float 0.0 - 100.0)";
            case ":Probability" -> "Standard Prelude Type: :Probability (Float 0.0 - 1.0)";
            case ":Currency" -> "Standard Prelude Type: :Currency (Arbitrary-Precision Decimal)";
            case ":Latitude" -> "Standard Prelude Type: :Latitude (Float -90.0 to +90.0)";
            case ":Longitude" -> "Standard Prelude Type: :Longitude (Float -180.0 to +180.0)";
            default -> null;
        };
    }

    private static @Nullable String getBuiltInTemporalDoc(String keyword) {
        return switch (keyword) {
            case StvnVocabulary.TYPE_TIME_EPOCH -> """
                <b>Built-in Temporal:</b> :TimeEpoch<br/>
                <hr/>
                Represents a Unix Epoch timestamp.<br/>
                <b>Lexical Form:</b> Integer timestamp value (e.g. <code>1755532800</code>).<br/>
                <b>Mandatory Scale Facet:</b> Exactly one bare scale flag: <code>#s</code>, <code>#ms</code>, <code>#us</code>, or <code>#ns</code>.<br/>
                <b>Bounds:</b> Half-open intervals <code>[#minIncl, #maxExcl)</code>.
                """;
            case StvnVocabulary.TYPE_DATE_TIME -> """
                <b>Built-in Temporal:</b> :DateTime<br/>
                <hr/>
                Represents a calendar date and time instant or schedule.<br/>
                <b>Lexical Form:</b> ISO-8601 formatted string (e.g. <code>"2026-08-18T18:00:00-05:00"</code>).<br/>
                <b>Mandatory Mode Facet:</b> Exactly one mode flag: <code>#offset</code> (physical instant), <code>#zoned</code> (civil wall-clock schedule with IANA zone), or <code>#audited</code> (both offset and IANA zone).<br/>
                <b>Bounds:</b> Half-open intervals <code>[#minIncl, #maxExcl)</code>.
                """;
            default -> null;
        };
    }

    private static @Nullable String getBuiltInTemporalQuickNavigateInfo(String keyword) {
        return switch (keyword) {
            case StvnVocabulary.TYPE_TIME_EPOCH -> "Primitive Type: :TimeEpoch (Unix Epoch Timestamp)";
            case StvnVocabulary.TYPE_DATE_TIME -> "Primitive Type: :DateTime (ISO-8601 Date and Time)";
            default -> null;
        };
    }

    private @Nullable PsiElement getDocumentationElement(PsiElement element, @Nullable PsiElement originalElement) {
        if (element instanceof MetaEntry || element instanceof MetaNameFacet || element instanceof MetaDomainFacet
            || element instanceof MetaKindFacet || element instanceof MetaKindValue || element instanceof MetadataEntry
            || (element.getNode() != null
                && element.getNode().getElementType() == StvnTypes.KW_META
                && element.getParent() instanceof MetaEntry)) {
            return element;
        }
        if (originalElement != null && isContainerDocumentationSuppressionTarget(originalElement)) {
            return null;
        }
        if (isContainerDocumentationSuppressionTarget(element)) {
            return null;
        }

        if (originalElement != null) {
            var metaKindVal = PsiTreeUtil.getParentOfType(originalElement, MetaKindValue.class, false);
            if (metaKindVal != null) return metaKindVal;
            var metaKind = PsiTreeUtil.getParentOfType(originalElement, MetaKindFacet.class, false);
            if (metaKind != null) return metaKind;
            var metaName = PsiTreeUtil.getParentOfType(originalElement, MetaNameFacet.class, false);
            if (metaName != null) return metaName;
            var metaDomain = PsiTreeUtil.getParentOfType(originalElement, MetaDomainFacet.class, false);
            if (metaDomain != null) return metaDomain;
        }

        var metaKindValElem = PsiTreeUtil.getParentOfType(element, MetaKindValue.class, false);
        if (metaKindValElem != null) return metaKindValElem;
        var metaKindElem = PsiTreeUtil.getParentOfType(element, MetaKindFacet.class, false);
        if (metaKindElem != null) return metaKindElem;
        var metaNameElem = PsiTreeUtil.getParentOfType(element, MetaNameFacet.class, false);
        if (metaNameElem != null) return metaNameElem;
        var metaDomainElem = PsiTreeUtil.getParentOfType(element, MetaDomainFacet.class, false);
        if (metaDomainElem != null) return metaDomainElem;

        if (element instanceof LeafPsiElement) {
            var lhsTargetParent = PsiTreeUtil.getParentOfType(element, TypeDefTarget.class, false);
            if (lhsTargetParent != null) {
                var td = PsiTreeUtil.getParentOfType(lhsTargetParent, TypeDefinition.class, false);
                if (td != null) {
                    return td;
                }
            }
            var valKwParent = PsiTreeUtil.getParentOfType(element, ValueKeyword.class, false);
            if (valKwParent != null) {
                return getDocumentationElement(valKwParent, originalElement);
            }
            var typeKwParent = PsiTreeUtil.getParentOfType(element, TypeKeyword.class, false);
            if (typeKwParent != null) {
                return getDocumentationElement(typeKwParent, originalElement);
            }
        }

        if (element instanceof TypeDefTarget || element instanceof org.stvnadore.psi.ReservedKeyword) {
            var td = PsiTreeUtil.getParentOfType(element, TypeDefinition.class, false);
            if (td != null) {
                return td;
            }
        }

        if (element instanceof TypeDefinition || element instanceof ConstantDefinition) {
            return element;
        }

        if (element instanceof TypeKeyword typeKw) {
            if (org.stvnadore.plugin.psi.StvnPsiUtils.isTypeDefinitionTarget(typeKw)) {
                var typeDef = org.stvnadore.plugin.psi.StvnPsiUtils.getParentTypeDefinition(typeKw);
                if (typeDef != null) {
                    return typeDef;
                }
            }

            var parent = typeKw.getParent();
            if (parent instanceof org.stvnadore.psi.UseMapAlias alias) {
                var list = alias.getTypeKeywordList();
                if (list.size() >= 2 && (list.get(1) == typeKw || list.get(0) == typeKw)) {
                    return alias;
                }
                var resolved = new StvnTypeReference(typeKw).resolve();
                var targetTypeDef = org.stvnadore.plugin.psi.StvnPsiUtils.getParentTypeDefinition(resolved);
                if (targetTypeDef != null) {
                    return targetTypeDef;
                }
                if (resolved instanceof org.stvnadore.psi.UseMapAlias targetAlias) {
                    return targetAlias;
                }
                if (resolved != null && resolved.getParent() instanceof org.stvnadore.psi.UseMapAlias targetAlias) {
                    return targetAlias;
                }
            }

            // Usage site inside composite schema (e.g. :Map, :Tuple, :Union, :Seq, :Option, :Either):
            var ref = typeKw.getReference();
            var resolved = ref != null ? ref.resolve() : new StvnTypeReference(typeKw).resolve();
            if (resolved instanceof TypeDefinition targetDef) {
                return targetDef;
            }
            if (resolved instanceof org.stvnadore.psi.UseMapAlias targetAlias) {
                return targetAlias;
            }
            if (resolved instanceof TypeKeyword resolvedKw) {
                var targetDef = org.stvnadore.plugin.psi.StvnPsiUtils.getParentTypeDefinition(resolvedKw);
                if (targetDef != null) {
                    return targetDef;
                }
                var resParent = resolvedKw.getParent();
                if (resParent instanceof org.stvnadore.psi.UseMapAlias targetAlias) {
                    return targetAlias;
                }
                return resolvedKw;
            }

            return typeKw;
        }

        if (element instanceof ValueKeyword valKw) {
            var degradedBodyVal = resolveDegradedOrUngroundedBodyValue(originalElement != null ? originalElement : valKw);
            if (degradedBodyVal != null) {
                return degradedBodyVal;
            }
            var parent = valKw.getParent();
            if (parent instanceof org.stvnadore.psi.UseMapAlias alias) {
                var list = alias.getValueKeywordList();
                if (list.size() >= 2 && (list.get(1) == valKw || list.get(0) == valKw)) {
                    return alias;
                }
            }
            if (parent instanceof ConstantDefinition constDef && constDef.getValueKeyword() == valKw) {
                return constDef;
            }
            if (parent instanceof org.stvnadore.psi.EnumDef) {
                return valKw;
            }
            var ref = valKw.getReference();
            var resolved = ref != null ? ref.resolve() : new StvnConstantReference(valKw).resolve();
            if (resolved instanceof ConstantDefinition targetConstDef) {
                return targetConstDef;
            }
            if (resolved != null && resolved.getParent() instanceof ConstantDefinition targetConstDef) {
                return targetConstDef;
            }
            if (resolved != null && resolved.getParent() instanceof org.stvnadore.psi.UseMapAlias targetAlias) {
                return targetAlias;
            }
            if (resolved != null && resolved.getParent() instanceof org.stvnadore.psi.EnumDef) {
                return resolved;
            }
            String kwText = valKw.getText().trim();
            if (!kwText.equals(StvnVocabulary.KIND_KW_BODY)
                    && !kwText.equals(StvnVocabulary.KIND_KW_DEFS)
                    && !kwText.equals(StvnVocabulary.KIND_KW_BODY_INCLUDE)
                    && !kwText.equals(StvnVocabulary.KIND_KW_DEFS_INCLUDE)
                    && valKw.getParent() instanceof Value enclosingVal
                    && PsiTreeUtil.getParentOfType(enclosingVal, BodyEntry.class, ConstantDefinition.class) != null) {
                return enclosingVal;
            }
            return valKw;
        }

        if (element instanceof org.stvnadore.psi.SomeLiteral || element instanceof org.stvnadore.psi.NoneLiteral ||
            element instanceof org.stvnadore.psi.LeftLiteral || element instanceof org.stvnadore.psi.RightLiteral ||
            element instanceof org.stvnadore.psi.TrueLiteral || element instanceof org.stvnadore.psi.FalseLiteral ||
            element instanceof org.stvnadore.psi.SomeShortLiteral || element instanceof org.stvnadore.psi.NoneShortLiteral ||
            element instanceof org.stvnadore.psi.LeftShortLiteral || element instanceof org.stvnadore.psi.RightShortLiteral ||
            element instanceof org.stvnadore.psi.TrueShortLiteral || element instanceof org.stvnadore.psi.FalseShortLiteral ||
            element instanceof org.stvnadore.psi.BooleanValue) {
            var degradedBodyVal = resolveDegradedOrUngroundedBodyValue(originalElement != null ? originalElement : element);
            if (degradedBodyVal != null) {
                return degradedBodyVal;
            }
            var ref = element.getReference();
            var resolved = ref != null ? ref.resolve() : null;
            if (resolved != null && resolved.getParent() instanceof ConstantDefinition targetConstDef) {
                return targetConstDef;
            }
            if (resolved != null && resolved.getParent() instanceof org.stvnadore.psi.UseMapAlias targetAlias) {
                return targetAlias;
            }
            if (resolved != null && resolved.getParent() instanceof org.stvnadore.psi.EnumDef) {
                return resolved;
            }
        }

        if (element instanceof ProductType || element instanceof CollectionType || element instanceof SumType || element instanceof EnumDef) {
            return element;
        }

        if (element instanceof MetaNameFacet || element instanceof MetaDomainFacet || element instanceof MetaKindFacet || element instanceof MetaKindValue || element instanceof MetadataEntry) {
            return element;
        }

        if (originalElement != null) {
            if (isTriviaOrBadElement(originalElement)) {
                return null;
            }
            var metaHoverTarget = resolveMetaHoverTarget(originalElement);
            if (metaHoverTarget != null) {
                return metaHoverTarget;
            }
            var schemaFacetTarget = resolveMetadataEntryHoverTarget(originalElement);
            if (schemaFacetTarget != null) {
                return schemaFacetTarget;
            }

            var lhsTarget = PsiTreeUtil.getParentOfType(originalElement, TypeDefTarget.class, false);
            if (lhsTarget != null) {
                var td = PsiTreeUtil.getParentOfType(lhsTarget, TypeDefinition.class, false);
                if (td != null) {
                    return td;
                }
            }
            var typeKw = PsiTreeUtil.getParentOfType(originalElement, TypeKeyword.class);
            if (typeKw != null) {
                return getDocumentationElement(typeKw, originalElement != typeKw ? originalElement : null);
            }
            var valKw = PsiTreeUtil.getParentOfType(originalElement, ValueKeyword.class);
            if (valKw != null) {
                var degradedBodyVal = resolveDegradedOrUngroundedBodyValue(valKw);
                if (degradedBodyVal != null) {
                    return degradedBodyVal;
                }
                return getDocumentationElement(valKw, originalElement != valKw ? originalElement : null);
            }
            var valueAncestor = PsiTreeUtil.getParentOfType(originalElement, Value.class);
            if (valueAncestor != null && PsiTreeUtil.getParentOfType(valueAncestor, BodyEntry.class, ConstantDefinition.class) != null) {
                var ungroundedContainer = findEnclosingUngroundedContainerValue(valueAncestor);
                if (ungroundedContainer != null) {
                    return ungroundedContainer;
                }
                if (isContainerLiteral(valueAncestor) && !isScalarSlotArityOneTuple(valueAncestor)) {
                    if (!isExplicitContainerDelimiter(valueAncestor, originalElement)) {
                        return null;
                    }
                }
                return valueAncestor;
            }
            var atomicType = PsiTreeUtil.getParentOfType(originalElement, AtomicType.class);
            if (atomicType != null) {
                return atomicType;
            }
            var origParent = originalElement.getParent();
            if (origParent instanceof ProductType || origParent instanceof CollectionType || origParent instanceof SumType || origParent instanceof EnumDef) {
                return origParent;
            }
        }

        if (element instanceof AtomicType) {
            return element;
        }

        if (element instanceof Value && PsiTreeUtil.getParentOfType(element, BodyEntry.class, ConstantDefinition.class) != null) {
            var ungroundedContainer = findEnclosingUngroundedContainerValue((Value) element);
            if (ungroundedContainer != null) {
                return ungroundedContainer;
            }
            if (isContainerLiteral((Value) element) && !isScalarSlotArityOneTuple((Value) element)) {
                if (originalElement != null && !isExplicitContainerDelimiter((Value) element, originalElement)) {
                    return null;
                }
            }
            return element;
        }

        return null;
    }

    @Override
    public @Nullable PsiElement getCustomDocumentationElement(
            @NotNull Editor editor,
            @NotNull PsiFile file,
            @Nullable PsiElement contextElement,
            int targetOffset) {
        if (contextElement instanceof com.intellij.psi.PsiWhiteSpace) {
            return resolveDegradedEnclosingBodyContainerForWhitespace(contextElement);
        }
        if (contextElement == null || isTriviaOrBadElement(contextElement)) {
            return null;
        }

        if (contextElement.getNode() != null
                && contextElement.getNode().getElementType() == StvnTypes.LITERAL_STRING_SIMPLE) {
            contextElement.putUserData(HOVER_TARGET_OFFSET_KEY, targetOffset);
        }

        // 0. Escape-Sequence Glyph & Emoji Hover Preview strictly when targetOffset is inside a valid '\...' escape
        var escapeHoverElement = StvnStringEscapeHoverSupport.resolveEscapeHoverElement(file, contextElement, targetOffset);
        if (escapeHoverElement != null) {
            return escapeHoverElement;
        }

        // 1. FIRST PRIORITY: Resolve disjoint :meta and schema MetadataEntry keyword leaf vs. value literal targets
        var metaHoverTarget = resolveMetaHoverTarget(contextElement);
        if (metaHoverTarget != null) {
            return metaHoverTarget;
        }
        var schemaFacetHoverTarget = resolveMetadataEntryHoverTarget(contextElement);
        if (schemaFacetHoverTarget != null) {
            return schemaFacetHoverTarget;
        }

        // 2. Container suppression check for non-metadata elements
        if (isContainerDocumentationSuppressionTarget(contextElement)) {
            return null;
        }
        var lhsTarget = PsiTreeUtil.getParentOfType(contextElement, TypeDefTarget.class, false);
        if (lhsTarget != null) {
            var td = PsiTreeUtil.getParentOfType(lhsTarget, TypeDefinition.class, false);
            if (td != null) {
                return td;
            }
        }
        var typeKwAncestor = PsiTreeUtil.getParentOfType(contextElement, TypeKeyword.class);
        if (typeKwAncestor != null) {
            return typeKwAncestor;
        }
        var valKwAncestor = PsiTreeUtil.getParentOfType(contextElement, ValueKeyword.class);
        if (valKwAncestor != null) {
            var degradedBodyVal = resolveDegradedOrUngroundedBodyValue(valKwAncestor);
            if (degradedBodyVal != null) {
                return degradedBodyVal;
            }
            return valKwAncestor;
        }
        var metaEntry = PsiTreeUtil.getParentOfType(contextElement, MetadataEntry.class, false);
        if (metaEntry != null) {
            return metaEntry;
        }
        var valueAncestor = PsiTreeUtil.getParentOfType(contextElement, Value.class);
        if (valueAncestor != null && PsiTreeUtil.getParentOfType(valueAncestor, BodyEntry.class, ConstantDefinition.class) != null) {
            var ungroundedContainer = findEnclosingUngroundedContainerValue(valueAncestor);
            if (ungroundedContainer != null) {
                return ungroundedContainer;
            }
            if (isContainerLiteral(valueAncestor) && !isScalarSlotArityOneTuple(valueAncestor)) {
                if (!isExplicitContainerDelimiter(valueAncestor, contextElement)) {
                    return null;
                }
            }
            return valueAncestor;
        }
        var atomicAncestor = PsiTreeUtil.getParentOfType(contextElement, AtomicType.class);
        if (atomicAncestor != null) {
            return atomicAncestor;
        }
        var parent = contextElement.getParent();
        if (parent instanceof ProductType || parent instanceof CollectionType || parent instanceof SumType || parent instanceof EnumDef) {
            return parent;
        }
        return null;
    }

    /**
     * Resolves the terminal schema definition by following nominal type alias chains.
     *
     * @param element the PSI element (typically a TypeDefinition or TypeKeyword) to resolve
     * @param visited set of already visited PSI elements to prevent circular resolution loops
     * @return the terminal resolved {@link SchemaType}, or {@code null} if unresolvable
     */
    public static @Nullable SchemaType resolveTerminalSchemaType(PsiElement element, Set<PsiElement> visited) {
        if (!visited.add(element)) {
            return null;
        }

        if (element instanceof TypeDefinition typeDef) {
            var schemaType = typeDef.getSchemaType();
            if (schemaType == null) {
                return null;
            }
            if (schemaType.getSchemaConstructor() != null) {
                return schemaType;
            }
            var typeKw = schemaType.getTypeKeyword();
            if (typeKw != null) {
                return resolveTerminalFromKeyword(typeKw, visited);
            }
            return schemaType;
        }

        if (element instanceof SchemaType schemaType) {
            if (schemaType.getSchemaConstructor() != null) {
                return schemaType;
            }
            var typeKw = schemaType.getTypeKeyword();
            if (typeKw != null) {
                return resolveTerminalFromKeyword(typeKw, visited);
            }
            return schemaType;
        }

        if (element instanceof TypeKeyword typeKw) {
            return resolveTerminalFromKeyword(typeKw, visited);
        }

        return null;
    }

    private static @Nullable SchemaType resolveTerminalFromKeyword(TypeKeyword keyword, Set<PsiElement> visited) {
        var resolved = new StvnTypeReference(keyword).resolve();
        if (resolved instanceof TypeKeyword targetKw) {
            var targetDef = org.stvnadore.plugin.psi.StvnPsiUtils.getParentTypeDefinition(targetKw);
            if (targetDef != null) {
                return resolveTerminalSchemaType(targetDef, visited);
            }
            var targetParent = targetKw.getParent();
            if (targetParent instanceof org.stvnadore.psi.UseMapAlias targetAlias) {
                return resolveTerminalSchemaType(targetAlias, visited);
            }
        }
        if (resolved instanceof TypeDefinition targetDef) {
            return resolveTerminalSchemaType(targetDef, visited);
        }
        if (resolved instanceof org.stvnadore.psi.UseMapAlias targetAlias) {
            return resolveTerminalSchemaType(targetAlias, visited);
        }
        return null;
    }

    private static @Nullable String extractStructuralMetricHtml(PsiElement element) {
        var subset = StvnTypeResolver.resolveEnumSubsetFromElement(element);
        if (subset != null) {
            return "<b>Variant Count:</b> " + subset.allowedVariants().size();
        }

        var terminal = resolveTerminalSchemaType(element, new HashSet<>());
        if (terminal == null || terminal.getSchemaConstructor() == null) {
            return null;
        }
        var ctor = terminal.getSchemaConstructor();

        // 1. :Tuple Arity
        if (ctor.getProductType() != null) {
            int arity = ctor.getProductType().getSchemaTypeList().size();
            return "<b>Arity:</b> " + arity;
        }

        // 2. :Enum Variant Count or :Union Branch Count
        if (ctor.getSumType() != null) {
            var sumType = ctor.getSumType();
            if (sumType.getEnumDef() != null) {
                int variantCount = sumType.getEnumDef().getValueKeywordList().size();
                return "<b>Variant Count:</b> " + variantCount;
            }
            if (isUnionSumType(sumType)) {
                var branches = PsiTreeUtil.getChildrenOfTypeAsList(sumType, SchemaType.class);
                return "<b>Branch Count:</b> " + branches.size();
            }
        }

        return null;
    }

    private static @Nullable String formatDerivationLineage(@Nullable TypeDefinition typeDef, StvnEnumSubsetInfo subset) {
        if (typeDef != null) {
            var metaMap = typeDef.getMetadataMap();
            if (metaMap != null) {
                for (var entry : metaMap.getMetadataEntryList()) {
                    var filter = entry.getMetadataFilter();
                    if (filter != null) {
                        var isIncl = filter.getNode().findChildByType(StvnTypes.KW_FILTER_INCL) != null;
                        var filterKw = isIncl ? StvnVocabulary.FACET_KW_FILTER_INCL : StvnVocabulary.FACET_KW_FILTER_EXCL;
                        var variants = filter.getVariantList() != null
                            ? filter.getVariantList().getValueKeywordList().stream().map(ValueKeyword::getText).toList()
                            : java.util.List.<String>of();
                        var formattedList = variants.isEmpty() ? "[]" : "[ " + String.join(" ", variants) + " ]";
                        return "Parent: " + subset.parentType() + " via " + filterKw + " " + formattedList;
                    }
                }
            }
        }
        if (subset.parentType() != null && !subset.parentType().isEmpty()) {
            return "Parent: " + subset.parentType();
        }
        return null;
    }

    private static boolean isUnionSumType(SumType sumType) {
        if (sumType.getEnumDef() != null) {
            return false;
        }
        var node = sumType.getNode();
        if (node != null && node.findChildByType(StvnTypes.KW_UNION) != null) {
            return true;
        }
        var firstChild = sumType.getFirstChild();
        return firstChild != null && firstChild.getText().equals(StvnVocabulary.TYPE_UNION);
    }

    private static boolean isOptionSumType(SumType sumType) {
        if (sumType.getEnumDef() != null) {
            return false;
        }
        var node = sumType.getNode();
        if (node != null && node.findChildByType(StvnTypes.KW_OPTION) != null) {
            return true;
        }
        var firstChild = sumType.getFirstChild();
        return firstChild != null && firstChild.getText().equals(StvnVocabulary.TYPE_OPTION);
    }

    private static boolean isEitherSumType(SumType sumType) {
        if (sumType.getEnumDef() != null) {
            return false;
        }
        var node = sumType.getNode();
        if (node != null && node.findChildByType(StvnTypes.KW_EITHER) != null) {
            return true;
        }
        var firstChild = sumType.getFirstChild();
        return firstChild != null && firstChild.getText().equals(StvnVocabulary.TYPE_EITHER);
    }

    private static final Pattern POSIX_META_ID_PATTERN = Pattern.compile("^[a-zA-Z0-9_-]{1,64}$");

    private static boolean isTriviaOrBadElement(@Nullable PsiElement element) {
        if (element == null) {
            return false;
        }
        if (element instanceof PsiWhiteSpace
                || element instanceof PsiComment
                || PsiTreeUtil.getParentOfType(element, PsiComment.class, false) != null
                || element instanceof PsiErrorElement) {
            return true;
        }
        var node = element.getNode();
        return node != null && node.getElementType() == TokenType.BAD_CHARACTER;
    }

    private static @Nullable PsiElement resolveMetaHoverTarget(@Nullable PsiElement element) {
        if (element == null || isTriviaOrBadElement(element)) {
            return null;
        }
        var metaKindVal = PsiTreeUtil.getParentOfType(element, MetaKindValue.class, false);
        if (metaKindVal != null) {
            return metaKindVal;
        }
        var metaStrLit = element instanceof StringLiteral sl
            ? sl
            : PsiTreeUtil.getParentOfType(element, StringLiteral.class, false);
        if (metaStrLit != null
                && (metaStrLit.getParent() instanceof MetaNameFacet || metaStrLit.getParent() instanceof MetaDomainFacet)) {
            return metaStrLit;
        }
        if (element instanceof MetaEntry || element instanceof MetaNameFacet
                || element instanceof MetaDomainFacet || element instanceof MetaKindFacet) {
            return element;
        }
        var node = element.getNode();
        if (node != null) {
            var elemType = node.getElementType();
            if ((elemType == StvnTypes.KW_META && element.getParent() instanceof MetaEntry)
                    || (elemType == StvnTypes.KW_META_NAME && element.getParent() instanceof MetaNameFacet)
                    || (elemType == StvnTypes.KW_META_DOMAIN && element.getParent() instanceof MetaDomainFacet)
                    || (elemType == StvnTypes.KW_META_KIND && element.getParent() instanceof MetaKindFacet)) {
                return element;
            }
        }
        return null;
    }

    private static @Nullable PsiElement resolveMetadataEntryHoverTarget(@Nullable PsiElement element) {
        if (element == null || isTriviaOrBadElement(element)) {
            return null;
        }
        if (element instanceof MetadataValue || element instanceof VariantList) {
            return element;
        }
        MetadataEntry metaEntry = element instanceof MetadataEntry directEntry
            ? directEntry
            : PsiTreeUtil.getParentOfType(element, MetadataEntry.class, false);
        if (metaEntry == null || element == metaEntry) {
            return null;
        }
        PsiElement kwPsi = StvnMetadataOrderInspection.resolveMetadataEntryKeywordPsi(metaEntry);
        if (PsiTreeUtil.isAncestor(kwPsi, element, false)) {
            return kwPsi;
        }
        if (PsiTreeUtil.getParentOfType(element, ValueKeyword.class, false) != null
                || element instanceof ValueKeyword) {
            return null;
        }
        PsiElement valPsi = StvnMetadataOrderInspection.resolveMetadataEntryValuePsi(metaEntry);
        if (valPsi != null && PsiTreeUtil.isAncestor(valPsi, element, false)) {
            return valPsi;
        }
        return null;
    }

    private static String renderMetadataEntryFacetCard(MetadataEntry entry) {
        var redundantCard = buildRedundantFacetHoverDoc(entry);
        if (redundantCard != null) {
            return redundantCard;
        }
        var text = entry.getText().trim();
        var keyword = StvnMetadataOrderInspection.extractFacetKeyword(entry);
        var headerFacetToken = !keyword.isEmpty() ? keyword : text;
        var specDesc = getFacetSpecificationDoc(keyword, entry);
        if (specDesc != null) {
            return "<b>Metadata Facet:</b> <code>" + escapeHtmlBody(headerFacetToken) + "</code><br/><hr/>" + specDesc;
        }
        return "<b>Metadata Facet:</b> <code>" + escapeHtmlBody(headerFacetToken) + "</code>";
    }

    private static String renderMetadataFacetValueCard(MetadataValue metaVal) {
        MetadataEntry entry = PsiTreeUtil.getParentOfType(metaVal, MetadataEntry.class, false);
        String facetKw = entry != null ? StvnMetadataOrderInspection.extractFacetKeyword(entry) : "";
        String rawValText = metaVal.getText().trim();

        var sb = new StringBuilder();
        sb.append("<b>Metadata Facet Argument:</b> ")
            .append(StvnStringEscapeHoverSupport.formatCodeSpanHtml(rawValText)).append("<br/>");
        if (!facetKw.isEmpty()) {
            sb.append("<nobr><b>Governing Facet:</b> <code>")
                .append(escapeHtmlBody(facetKw)).append("</code></nobr><br/>");
        }
        sb.append("<hr/>");
        boolean isTrueArg = StvnVocabulary.VAL_TRUE.equals(rawValText)
            || StvnVocabulary.VAL_TRUE_SHORT.equals(rawValText);
        boolean isFalseArg = StvnVocabulary.VAL_FALSE.equals(rawValText)
            || StvnVocabulary.VAL_FALSE_SHORT.equals(rawValText);
        if (StvnVocabulary.FACET_KW_PRESERVE_INDENT.equals(facetKw)) {
            sb.append(isTrueArg
                ? "Enables verbatim leading indentation preservation across multiline fenced strings."
                : (isFalseArg
                    ? "Trims common leading indentation across multiline fenced strings."
                    : "Specifies the boolean indentation preservation flag ("
                        + StvnVocabulary.VAL_TRUE + " or " + StvnVocabulary.VAL_FALSE + ")."));
        } else if (StvnVocabulary.FACET_KW_EQUATABLE.equals(facetKw)) {
            sb.append(isTrueArg
                ? "Enables value equality and set/map key hashing capability on the governed schema."
                : (isFalseArg
                    ? "Disables value equality and set/map key hashing capability on the governed schema."
                    : "Specifies the boolean equality capability flag ("
                        + StvnVocabulary.VAL_TRUE + " or " + StvnVocabulary.VAL_FALSE + ")."));
        } else if (StvnVocabulary.FACET_KW_COMPARABLE.equals(facetKw)) {
            sb.append(isTrueArg
                ? "Enables total ordering comparison capability on the governed schema."
                : (isFalseArg
                    ? "Disables total ordering comparison capability on the governed schema."
                    : "Specifies the boolean total ordering capability flag ("
                        + StvnVocabulary.VAL_TRUE + " or " + StvnVocabulary.VAL_FALSE + ")."));
        } else {
            var specDesc = !facetKw.isEmpty() ? getFacetSpecificationDoc(facetKw, entry) : null;
            if (specDesc != null) {
                sb.append(specDesc);
            } else {
                sb.append("Declares the constraint argument value for metadata facet <code>")
                    .append(escapeHtmlBody(facetKw)).append("</code>.");
            }
        }
        String facetViolationDetail = resolveMetadataFacetValueViolationHtml(metaVal, entry, facetKw, rawValText);
        if (facetViolationDetail != null) {
            sb.append("<hr/><b>Compliance Status:</b> <b style=\"color: #")
                .append(getViolationBadgeColorHex())
                .append(";\">In Violation</b>");
            appendComplianceExplanationHtml(sb, facetViolationDetail, false);
        }
        return sb.toString();
    }

    private static @Nullable String resolveMetadataFacetValueViolationHtml(
        MetadataValue metaVal,
        @Nullable MetadataEntry entry,
        String facetKw,
        String rawValText
    ) {
        List<String> directErrors = collectContainedCompilerErrorHtmlItems(metaVal, null);
        if (!directErrors.isEmpty()) {
            return formatMultiViolationMessagesHtml(directErrors);
        }
        if (entry == null || facetKw.isEmpty() || rawValText.isEmpty()) {
            return null;
        }
        MetadataMap metaMap = entry.getParent() instanceof MetadataMap mm ? mm : null;
        SchemaType ownerSchema = metaMap != null && metaMap.getParent() instanceof SchemaType st
            ? st
            : (metaMap != null && metaMap.getParent() instanceof TypeDefinition td ? td.getSchemaType() : null);
        String baseType = ownerSchema != null ? resolveBaseTypeString(ownerSchema, new HashSet<>()) : null;
        if (StvnVocabulary.FACET_KW_SIZE.equals(facetKw)
                || StvnVocabulary.FACET_KW_MIN_SIZE.equals(facetKw)
                || StvnVocabulary.FACET_KW_MAX_SIZE.equals(facetKw)) {
            if (StvnPsiLiteralEvaluator.isNegativeZeroIntegerOrConst(entry, rawValText)) {
                return appendCoreCodeSuffixHtml(
                    "Negative zero '" + escapeHtmlBody(rawValText) + "' is prohibited on integer facet '" + escapeHtmlBody(facetKw) + "'",
                    "E009",
                    DiagnosticBag.ERR_INVALID_NUMERIC_LITERAL
                );
            }
            return null;
        }
        if (StvnVocabulary.FACET_KW_MIN_INCL.equals(facetKw)
                || StvnVocabulary.FACET_KW_MIN_EXCL.equals(facetKw)
                || StvnVocabulary.FACET_KW_MAX_INCL.equals(facetKw)
                || StvnVocabulary.FACET_KW_MAX_EXCL.equals(facetKw)) {
            if (StvnVocabulary.TYPE_FLOAT.equals(baseType)) {
                if (StvnPsiLiteralEvaluator.isNegativeZeroFloat(rawValText)
                        || StvnPsiLiteralEvaluator.isNegativeZeroInteger(rawValText)) {
                    return appendCoreCodeSuffixHtml(
                        "Negative zero '" + escapeHtmlBody(rawValText) + "' is prohibited on float facet '"
                            + escapeHtmlBody(facetKw) + "'; use unsigned '0.0'",
                        "E009",
                        DiagnosticBag.ERR_INVALID_NUMERIC_LITERAL
                    );
                }
                StvnSchema.FloatRepresentation rep = resolvePurePsiFloatRepresentationFromMeta(metaMap, entry);
                BigDecimal bd = StvnPsiLiteralEvaluator.parseBigDecimal(rawValText).orElse(null);
                if (StvnPsiLiteralEvaluator.isSubnormalUnderflowToZero(bd, rep) && bd != null) {
                    int bits = rep == StvnSchema.FloatRepresentation.IEEE_32 ? 32 : 64;
                    String minSub = bits == 32
                        ? StvnVocabulary.FLOAT32_MIN_SUBNORMAL_TEXT
                        : StvnVocabulary.FLOAT64_MIN_SUBNORMAL_TEXT;
                    String targetZero = bd.signum() < 0
                        ? "prohibited '" + StvnVocabulary.LITERAL_NEG_ZERO + "'"
                        : "'0.0'";
                    return appendCoreCodeSuffixHtml(
                        escapeHtmlBody("Bound " + rawValText + " in '" + facetKw + "' underflows " + bits
                            + "-bit IEEE-754 minimum representable subnormal (" + minSub + ") to " + targetZero
                            + "; use unsigned '0.0' or '{ " + StvnVocabulary.FACET_KW_EXACT + " } " + StvnVocabulary.TYPE_FLOAT + "'"),
                        "E009",
                        DiagnosticBag.ERR_INVALID_NUMERIC_LITERAL
                    );
                }
            } else if (StvnVocabulary.TYPE_INT.equals(baseType)
                    || StvnVocabulary.TYPE_TIME_EPOCH.equals(baseType)
                    || StvnPsiLiteralEvaluator.isNegativeZeroInteger(rawValText)) {
                if (StvnPsiLiteralEvaluator.isNegativeZeroIntegerOrConst(entry, rawValText)) {
                    return appendCoreCodeSuffixHtml(
                        "Negative zero '" + escapeHtmlBody(rawValText) + "' is prohibited on integer facet '"
                            + escapeHtmlBody(facetKw) + "'",
                        "E009",
                        DiagnosticBag.ERR_INVALID_NUMERIC_LITERAL
                    );
                }
            }
        }
        return null;
    }

    private static String renderMetadataFilterListCard(VariantList variantList) {
        MetadataEntry entry = PsiTreeUtil.getParentOfType(variantList, MetadataEntry.class, false);
        String facetKw = entry != null ? StvnMetadataOrderInspection.extractFacetKeyword(entry) : "";
        String rawListText = variantList.getText().trim();
        int variantCount = PsiTreeUtil.findChildrenOfType(variantList, ValueKeyword.class).size();

        var sb = new StringBuilder();
        sb.append("<b>Enum Filter Variant List:</b> <code>")
            .append(escapeHtmlBody(rawListText)).append("</code><br/>");
        if (!facetKw.isEmpty()) {
            sb.append("<nobr><b>Governing Facet:</b> <code>")
                .append(escapeHtmlBody(facetKw)).append("</code></nobr><br/>");
        }
        sb.append("<b>Declared Variants:</b> ").append(variantCount).append("<br/><hr/>");
        if (StvnVocabulary.FACET_KW_FILTER_INCL.equals(facetKw)) {
            sb.append("Restricts active enumeration variants strictly to the listed whitelist subset.");
        } else if (StvnVocabulary.FACET_KW_FILTER_EXCL.equals(facetKw)) {
            sb.append("Excludes the listed enumeration variants from the ancestor variant domain.");
        } else {
            sb.append("Declares the enumeration subset variant list.");
        }
        return sb.toString();
    }

    private static String renderMetaIdentityStringValueCard(StringLiteral strLit) {
        boolean isNameFacet = strLit.getParent() instanceof MetaNameFacet;
        String facetKw = isNameFacet ? StvnVocabulary.FACET_KW_META_NAME : StvnVocabulary.FACET_KW_META_DOMAIN;
        String headerTitle = isNameFacet ? "Document Name Value" : "Document Domain Value";
        String rawText = strLit.getText().trim();

        var sb = new StringBuilder();
        sb.append("<b>").append(headerTitle).append(":</b> ")
            .append(StvnStringEscapeHoverSupport.formatCodeSpanHtml(rawText)).append("<br/>");
        sb.append("<nobr><b>Governing Facet:</b> <code>").append(facetKw)
            .append("</code> &rarr; <code>:org/stvnadore/prelude/meta/StvnPosixId64</code> ")
            .append("(<code>^[a-zA-Z0-9_-]{1,64}$</code>)</nobr><br/><hr/>");

        boolean isMalformedFence = strLit.getNode().findChildByType(StvnTypes.MALFORMED_FENCE) != null;
        Optional<String> decodedOpt = isMalformedFence
            ? Optional.empty()
            : StvnPsiLiteralEvaluator.decodeStringLiteral(rawText, true);
        if (decodedOpt.isEmpty()) {
            sb.append("<b>Identity Status:</b> Malformed string literal; must decode to an atomic POSIX identifier ")
                .append("(<code>^[a-zA-Z0-9_-]{1,64}$</code>).");
            return sb.toString();
        }

        String decoded = decodedOpt.get();
        sb.append("<b>Character Length:</b> ").append(decoded.length()).append(" / 64<br/>");

        if (!isPrimaryMetaFacetOccurrence(strLit, isNameFacet)) {
            sb.append("<b>Identity Status:</b> Duplicate <code>").append(facetKw)
                .append("</code> facet inside <code>").append(StvnVocabulary.KEYWORD_META)
                .append("</code>; only the first declaration governs document identity.");
            return sb.toString();
        }

        if (!POSIX_META_ID_PATTERN.matcher(decoded).matches()) {
            sb.append("<b>Identity Status:</b> Violates atomic POSIX identifier pattern ")
                .append("<code>^[a-zA-Z0-9_-]{1,64}$</code>.");
            return sb.toString();
        }

        PsiFile file = strLit.getContainingFile();
        String fileName = file != null ? file.getName() : "";
        boolean isSystemFile = file != null && (StvnPreludeBridge.isPreludeFile(file)
            || StvnPreludeBridge.isReadOnlySyntheticSystemFile(file)
            || fileName.contains(".stvn_core.")
            || fileName.contains(".stvn_ir.")
            || fileName.contains(".stvn_cas."));
        if (!isNameFacet && decoded.startsWith("stvn_") && !isSystemFile) {
            sb.append("<b>Filename Stem Slot 1:</b> Prohibits reserved <code>stvn_</code> system domain prefix on user documents.");
            return sb.toString();
        }

        int lastDot = fileName.lastIndexOf('.');
        if (lastDot <= 0) {
            sb.append("<b>Identity Status:</b> Valid atomic POSIX identifier <code>")
                .append(escapeHtmlBody(decoded)).append("</code>.");
            return sb.toString();
        }

        String ext = fileName.substring(lastDot);
        String[] dotParts = fileName.substring(0, lastDot).split("\\.", -1);
        if (isNameFacet) {
            String stem0 = dotParts.length > 0 ? dotParts[0] : "";
            if (decoded.equals(stem0)) {
                sb.append("<b>Filename Stem Slot 0:</b> Matches <code>")
                    .append(escapeHtmlBody(stem0)).append("</code> in <code>")
                    .append(escapeHtmlBody(fileName)).append("</code>.");
            } else {
                sb.append("<b>Filename Stem Slot 0:</b> Expected <code>")
                    .append(escapeHtmlBody(stem0)).append("</code> from <code>")
                    .append(escapeHtmlBody(fileName)).append("</code> (declared <code>")
                    .append(escapeHtmlBody(decoded)).append("</code>).");
            }
        } else {
            if (dotParts.length == 1) {
                String expectedTwoStem = dotParts[0] + "." + decoded + ext;
                sb.append("<b>Filename Stem Slot 1:</b> Omitted in 1-stem filename <code>")
                    .append(escapeHtmlBody(fileName)).append("</code> (expected <code>")
                    .append(escapeHtmlBody(expectedTwoStem)).append("</code> or omit <code>")
                    .append(StvnVocabulary.FACET_KW_META_DOMAIN).append("</code>).");
            } else {
                String stem1 = dotParts[1];
                if (decoded.equals(stem1)) {
                    sb.append("<b>Filename Stem Slot 1:</b> Matches <code>")
                        .append(escapeHtmlBody(stem1)).append("</code> in <code>")
                        .append(escapeHtmlBody(fileName)).append("</code>.");
                } else {
                    sb.append("<b>Filename Stem Slot 1:</b> Expected <code>")
                        .append(escapeHtmlBody(stem1)).append("</code> from <code>")
                        .append(escapeHtmlBody(fileName)).append("</code> (declared <code>")
                        .append(escapeHtmlBody(decoded)).append("</code>).");
                }
            }
        }
        return sb.toString();
    }

    private static boolean isPrimaryMetaFacetOccurrence(StringLiteral strLit, boolean isNameFacet) {
        if (!StvnMetaTemplateUtil.isPrimaryMetaEntry(strLit)) {
            return false;
        }
        PsiElement parentFacet = strLit.getParent();
        MetaBlock metaBlock = PsiTreeUtil.getParentOfType(strLit, MetaBlock.class, false);
        if (metaBlock == null || parentFacet == null) {
            return true;
        }
        String expectedKw = isNameFacet ? StvnVocabulary.FACET_KW_META_NAME : StvnVocabulary.FACET_KW_META_DOMAIN;
        for (MetaElement el : metaBlock.getMetaElementList()) {
            if (isNameFacet && el.getMetaNameFacet() != null) {
                return el.getMetaNameFacet() == parentFacet;
            }
            if (!isNameFacet && el.getMetaDomainFacet() != null) {
                return el.getMetaDomainFacet() == parentFacet;
            }
            MetaUnknownFacet unk = el.getMetaUnknownFacet();
            if (unk != null && unk.getValueKeyword() != null
                    && expectedKw.equals(unk.getValueKeyword().getText().trim())) {
                return false;
            }
        }
        return true;
    }

    private static boolean isContainerDocumentationSuppressionTarget(@Nullable PsiElement element) {
        if (isTriviaOrBadElement(element)) {
            return true;
        }
        if (element != null) {
            var rawSigil = safeTrimmedText(element);
            if (rawSigil.equals(StvnVocabulary.SIGIL_VALUE) || rawSigil.equals(StvnVocabulary.SIGIL_TYPIC) || rawSigil.equals("/")) {
                return true;
            }
        }
        if (element == null) {
            return false;
        }
        // NEVER suppress documentation for metadata facets or kind values
        if (PsiTreeUtil.getParentOfType(element, MetaNameFacet.class, false) != null
            || PsiTreeUtil.getParentOfType(element, MetaDomainFacet.class, false) != null
            || PsiTreeUtil.getParentOfType(element, MetaKindFacet.class, false) != null
            || PsiTreeUtil.getParentOfType(element, MetaKindValue.class, false) != null
            || PsiTreeUtil.getParentOfType(element, MetadataEntry.class, false) != null) {
            return false;
        }
        if (element instanceof org.stvnadore.psi.NestedPackageIllegal
                || PsiTreeUtil.getParentOfType(element, org.stvnadore.psi.NestedPackageIllegal.class, false) != null) {
            return true;
        }
        if (element instanceof PsiErrorElement) {
            return true;
        }
        if (element instanceof com.intellij.psi.PsiWhiteSpace) {
            return true;
        }
        var node = element.getNode();
        if (node != null && node.getElementType() == TokenType.BAD_CHARACTER) {
            return true;
        }
        var text = safeTrimmedText(element);
        return text.equals(StvnVocabulary.SIGIL_VALUE) || text.equals(StvnVocabulary.SIGIL_TYPIC) || text.equals("/");
    }

    private static String safeTrimmedText(@Nullable PsiElement element) {
        if (element == null) {
            return "";
        }
        String raw = element.getText();
        return raw != null ? raw.trim() : "";
    }

    private static boolean isScalarSlotArityOneTuple(Value value) {
        var coll = value.getCollectionValue();
        if (coll == null || coll.getTupleLiteral() == null || coll.getTupleLiteral().getValueList().size() != 1) {
            return false;
        }
        var info = StvnTypeResolver.resolveBaseTypeInfo(value);
        var schema = info != null ? info.getSchema() : null;
        if (schema == null) {
            return false;
        }
        var baseType = resolveBaseTypeString(schema, new HashSet<>());
        return baseType != null
            && !baseType.isEmpty()
            && !baseType.startsWith(StvnVocabulary.TYPE_TUPLE)
            && !baseType.startsWith(StvnVocabulary.TYPE_UNION)
            && !baseType.startsWith(StvnVocabulary.TYPE_EITHER)
            && !baseType.startsWith(StvnVocabulary.TYPE_OPTION);
    }

    private static boolean isContainerLiteral(Value value) {
        var coll = value.getCollectionValue();
        return coll != null && (coll.getTupleLiteral() != null || coll.getListLiteral() != null || coll.getMapLiteral() != null);
    }

    private static boolean isExplicitContainerDelimiter(Value container, PsiElement element) {
        var coll = container.getCollectionValue();
        if (coll == null) {
            return false;
        }
        PsiElement targetContainer = coll.getTupleLiteral();
        if (targetContainer == null) {
            targetContainer = coll.getListLiteral();
        }
        if (targetContainer == null) {
            targetContainer = coll.getMapLiteral();
        }
        if (targetContainer == null) {
            return false;
        }
        if (element == targetContainer.getFirstChild() || element == targetContainer.getLastChild()) {
            return true;
        }
        if (targetContainer instanceof MapLiteral
                && (element.getParent() == targetContainer || element.getParent() instanceof org.stvnadore.psi.MapEntry)
                && element.getNode() != null) {
            var elemType = element.getNode().getElementType();
            return elemType == StvnTypes.LBRACK || elemType == StvnTypes.RBRACK;
        }
        return false;
    }

    private static @Nullable String buildRedundantFacetHoverDoc(MetadataEntry entry) {
        var metaMap = PsiTreeUtil.getParentOfType(entry, MetadataMap.class);
        var typeDef = PsiTreeUtil.getParentOfType(entry, TypeDefinition.class);
        if (metaMap == null || typeDef == null) {
            return null;
        }
        var containingFile = entry.getContainingFile();
        var entryRange = entry.getTextRange();
        if (containingFile != null && entryRange != null) {
            for (var diag : StvnCompiledDocumentCache.getSnapshot(containingFile).diagnostics()) {
                if (diag.severity() == org.stvnadore.core.StvnDiagnostic.DiagnosticSeverity.ERROR
                        && diag.startOffset() < entryRange.getEndOffset()
                        && diag.endOffset() > entryRange.getStartOffset()) {
                    return null;
                }
            }
        }

        var typeKeyword = typeDef.getTypeKeyword();
        String typeName = typeKeyword != null ? typeKeyword.getText().trim() : ":Type";
        var schemaType = typeDef.getSchemaType();
        String baseType = schemaType != null ? StvnSchemaFormatter.formatCleanSchema(schemaType) : "";

        String text = entry.getText().trim();
        String reason = null;

        boolean isUnsigned = false;
        BigInteger bitWidth = StvnVocabulary.DEFAULT_INT_BIT_WIDTH;
        boolean isExact = false;
        for (var e : metaMap.getMetadataEntryList()) {
            var et = e.getText().trim();
            if (hasExactFacetTag(et, StvnVocabulary.FACET_KW_UNSIGNED)) {
                isUnsigned = true;
            } else if (hasExactFacetTag(et, StvnVocabulary.FACET_KW_SIZE)) {
                var parts = et.split("\\s+");
                if (parts.length >= 2) {
                    var parsed = StvnPsiLiteralEvaluator.parseBigInteger(parts[1]).orElse(null);
                    if (parsed != null) {
                        bitWidth = parsed;
                    }
                }
            } else if (hasExactFacetTag(et, StvnVocabulary.FACET_KW_EXACT)) {
                isExact = true;
            }
        }

        // 1. Unsigned lower bound #minIncl 0 or signed natural min bound
        if (hasExactFacetTag(text, StvnVocabulary.FACET_KW_MIN_INCL)) {
            var parts = text.split("\\s+");
            if (parts.length >= 2) {
                var valStr = parts[1].trim();
                var val = StvnPsiLiteralEvaluator.parseBigInteger(valStr).orElse(null);
                if (val != null) {
                    if (isUnsigned && val.compareTo(BigInteger.ZERO) == 0 && (baseType.endsWith(StvnVocabulary.TYPE_INT) || baseType.equals(StvnVocabulary.TYPE_INT))) {
                        reason = "unsigned integer <code>{ #unsigned } :Int</code> is already bounded from below by 0.";
                    } else if (!isUnsigned
                            && (baseType.endsWith(StvnVocabulary.TYPE_INT) || baseType.equals(StvnVocabulary.TYPE_INT))
                            && bitWidth.compareTo(BigInteger.ONE) >= 0
                            && bitWidth.compareTo(BigInteger.valueOf(StvnPsiLiteralEvaluator.MAX_EAGER_SHIFT_BIT_WIDTH)) <= 0) {
                        var naturalMin = BigInteger.ONE.shiftLeft(bitWidth.intValue() - 1).negate();
                        if (val.compareTo(naturalMin) == 0) {
                            reason = "<code>#size " + bitWidth + "</code> already bounds the minimum inclusive bound to " + valStr + ".";
                        }
                    }
                }
            }
        }
        // 2. Natural upper bound #maxExcl
        else if (hasExactFacetTag(text, StvnVocabulary.FACET_KW_MAX_EXCL)) {
            var parts = text.split("\\s+");
            if (parts.length >= 2) {
                var valStr = parts[1].trim();
                var val = StvnPsiLiteralEvaluator.parseBigInteger(valStr).orElse(null);
                if (val != null
                        && (baseType.endsWith(StvnVocabulary.TYPE_INT) || baseType.equals(StvnVocabulary.TYPE_INT))
                        && bitWidth.compareTo(BigInteger.ONE) >= 0
                        && bitWidth.compareTo(BigInteger.valueOf(StvnPsiLiteralEvaluator.MAX_EAGER_SHIFT_BIT_WIDTH)) <= 0) {
                    var naturalMax = isUnsigned
                        ? BigInteger.ONE.shiftLeft(bitWidth.intValue())
                        : BigInteger.ONE.shiftLeft(bitWidth.intValue() - 1);
                    if (val.compareTo(naturalMax) == 0) {
                        reason = "<code>#size " + bitWidth + "</code> already bounds the maximum exclusive bound to " + valStr + ".";
                    }
                }
            }
        }
        // 3. Sizing tautologies
        else if (hasExactFacetTag(text, StvnVocabulary.FACET_KW_SIZE) && schemaType != null && schemaType.getTypeKeyword() == null) {
            var parts = text.split("\\s+");
            if (parts.length >= 2) {
                var valStr = parts[1].trim();
                var parsed = StvnPsiLiteralEvaluator.parseBigInteger(valStr).orElse(null);
                if (parsed != null && parsed.equals(StvnVocabulary.DEFAULT_INT_BIT_WIDTH) && (baseType.endsWith(StvnVocabulary.TYPE_INT) || baseType.equals(StvnVocabulary.TYPE_INT))) {
                    String desc = isUnsigned ? "unsigned integer <code>{ #unsigned } :Int</code>" : "signed integer <code>:Int</code>";
                    reason = desc + " intrinsically defaults to 32-bit storage.";
                } else if (parsed != null && parsed.equals(StvnVocabulary.DEFAULT_FLOAT_BIT_WIDTH) && (baseType.endsWith(StvnVocabulary.TYPE_FLOAT) || baseType.equals(StvnVocabulary.TYPE_FLOAT)) && !isExact) {
                    reason = "continuous <code>:Float</code> intrinsically defaults to 64-bit IEEE-754 double precision.";
                }
            }
        }
        // 4. Default capacity and exact float precision ceiling (Rule W003)
        else if (hasExactFacetTag(text, StvnVocabulary.FACET_KW_MAX_SIZE)) {
            var parts = text.split("\\s+");
            if (parts.length >= 2) {
                var valStr = parts[1].trim();
                var parsed = StvnPsiLiteralEvaluator.parseBigInteger(valStr).orElse(null);
                if (parsed != null && parsed.equals(StvnVocabulary.DEFAULT_MAX_SIZE)) {
                    if ((baseType.endsWith(StvnVocabulary.TYPE_FLOAT) || baseType.equals(StvnVocabulary.TYPE_FLOAT)) && isExact) {
                        reason = "exact decimal float <code>{ #exact } :Float</code> intrinsically defaults to a ceiling of 16,777,216 significant decimal digits.";
                    } else if (baseType.equals(StvnVocabulary.TYPE_STRING)) {
                        reason = "<code>:String</code> intrinsically defaults to a maximum cardinality of 16,777,216.";
                    } else if (baseType.equals(StvnVocabulary.TYPE_SEQ) || baseType.startsWith(StvnVocabulary.TYPE_SEQ + "(")) {
                        reason = "<code>:Seq</code> intrinsically defaults to a maximum cardinality of 16,777,216.";
                    } else if (baseType.equals(StvnVocabulary.TYPE_SET) || baseType.startsWith(StvnVocabulary.TYPE_SET + "(")) {
                        reason = "<code>:Set</code> intrinsically defaults to a maximum cardinality of 16,777,216.";
                    } else if (baseType.equals(StvnVocabulary.TYPE_MAP) || baseType.startsWith(StvnVocabulary.TYPE_MAP + "(")) {
                        reason = "<code>:Map</code> intrinsically defaults to a maximum cardinality of 16,777,216.";
                    }
                }
            }
        }
        // 5. Cardinality min size
        else if (hasExactFacetTag(text, StvnVocabulary.FACET_KW_MIN_SIZE)) {
            var parts = text.split("\\s+");
            if (parts.length >= 2 && "0".equals(parts[1].trim())) {
                String targetDesc = (baseType.endsWith(StvnVocabulary.TYPE_STRING) || baseType.equals(StvnVocabulary.TYPE_STRING))
                    ? "string cardinality is inherently non-negative."
                    : "container cardinality is inherently non-negative.";
                reason = targetDesc;
            }
        }
        // 5b. String #preserveIndent #FALSE default
        else if (hasExactFacetTag(text, StvnVocabulary.FACET_KW_PRESERVE_INDENT)) {
            var parts = text.split("\\s+");
            if (parts.length >= 2
                    && (StvnVocabulary.VAL_FALSE.equals(parts[1].trim()) || StvnVocabulary.VAL_FALSE_SHORT.equals(parts[1].trim()))
                    && schemaType != null && schemaType.getTypeKeyword() == null
                    && (baseType.endsWith(StvnVocabulary.TYPE_STRING) || baseType.equals(StvnVocabulary.TYPE_STRING))) {
                reason = "fenced strings trim common leading indentation by default.";
            }
        }
        // 6. Primitive and composite default traits
        else if (hasExactFacetTag(text, StvnVocabulary.FACET_KW_EQUATABLE) || hasExactFacetTag(text, StvnVocabulary.FACET_KW_COMPARABLE)) {
            var parts = text.split("\\s+");
            if (parts.length >= 2 && (StvnVocabulary.VAL_TRUE.equals(parts[1].trim()) || StvnVocabulary.VAL_TRUE_SHORT.equals(parts[1].trim()))) {
                boolean isEq = hasExactFacetTag(text, StvnVocabulary.FACET_KW_EQUATABLE);
                boolean isIntrinsicallyConforming = isEq
                        ? StvnTraitViolationQuickFixProvider.isUnderlyingIntrinsicallyEquatable(typeDef)
                        : StvnTraitViolationQuickFixProvider.isUnderlyingIntrinsicallyComparable(typeDef);
                if (isIntrinsicallyConforming) {
                    String category = resolveTypeCategoryNoun(baseType);
                    reason = category + " <code>" + baseType + "</code> is intrinsically " + (isEq ? "equatable" : "comparable") + ".";
                }
            } else if (parts.length >= 2 && (StvnVocabulary.VAL_FALSE.equals(parts[1].trim()) || StvnVocabulary.VAL_FALSE_SHORT.equals(parts[1].trim()))) {
                boolean isEq = hasExactFacetTag(text, StvnVocabulary.FACET_KW_EQUATABLE);
                if (isEq && schemaType != null && schemaType.getTypeKeyword() == null
                        && (baseType.endsWith(StvnVocabulary.TYPE_FLOAT) || baseType.equals(StvnVocabulary.TYPE_FLOAT))
                        && !isExact) {
                    reason = "continuous <code>:Float</code> is non-equatable by default.";
                } else if (!isEq && schemaType != null && schemaType.getTypeKeyword() == null
                        && (baseType.startsWith(StvnVocabulary.TYPE_SET) || baseType.startsWith(StvnVocabulary.TYPE_MAP))) {
                    String head = baseType.startsWith(StvnVocabulary.TYPE_SET) ? StvnVocabulary.TYPE_SET : StvnVocabulary.TYPE_MAP;
                    reason = "<code>" + head + "</code> already resolves to <code>#comparable #FALSE</code>.";
                }
            }
        }

        // 7. Nominal-parent W003 fallback from authoritative compiled snapshot
        if (reason == null && containingFile != null && entryRange != null) {
            for (var diag : StvnCompiledDocumentCache.getSnapshot(containingFile).diagnostics()) {
                if (diag.severity() == org.stvnadore.core.StvnDiagnostic.DiagnosticSeverity.WARNING
                        && DiagnosticBag.WARN_REDUNDANT_METADATA_FACET.equals(diag.symbolicId().orElse(""))
                        && diag.startOffset() == entryRange.getStartOffset()
                        && diag.endOffset() == entryRange.getEndOffset()) {
                    int sep = diag.message().indexOf("is redundant; ");
                    if (sep >= 0) {
                        reason = escapeHtmlBody(diag.message().substring(sep + "is redundant; ".length())) + ".";
                    }
                    break;
                }
            }
        }

        if (reason == null) {
            return null;
        }

        var otherEntries = metaMap.getMetadataEntryList().stream()
            .filter(e -> e != entry)
            .map(e -> e.getText().trim())
            .toList();

        String canonicalForm;
        if (otherEntries.isEmpty()) {
            canonicalForm = typeName + " " + baseType;
        } else {
            canonicalForm = typeName + " { " + String.join(" ", otherEntries) + " } " + baseType;
        }

        return """
            <div style="padding: 6px 10px; border-left: 4px solid #F5A623; background-color: rgba(245, 166, 35, 0.12); color: #D68910; margin-bottom: 10px; border-radius: 2px; font-family: sans-serif;">
                <b style="font-size: 1.05em;">&#9888; Warning W003: Redundant Metadata Facet</b><br/>
                Facet <code>%s</code> is redundant; %s<br/>
                <b>Canonical Form:</b> <code>%s</code>
            </div>
            <hr/>
            <b>Quick-Fix:</b> Press <code>Alt+Enter</code> to invoke <i>Remove redundant facet '%s'</i>.
            """.formatted(text, reason, canonicalForm, text);
    }

    private static @Nullable String getFacetSpecificationDoc(String keyword) {
        return getFacetSpecificationDoc(keyword, null);
    }

    private static @Nullable String getFacetSpecificationDoc(
            String keyword,
            @Nullable MetadataEntry contextEntry
    ) {
        if (StvnVocabulary.FACET_KW_SIZE.equals(keyword)
                && contextEntry != null
                && isInsideFloatGovernedMetadataMap(contextEntry)) {
            return "Selects IEEE-754 floating-point bit width on <code>" + StvnVocabulary.TYPE_FLOAT
                + "</code>: declare <code>" + StvnVocabulary.FACET_KW_SIZE
                + " 32</code> for 32-bit single precision; unadorned <code>" + StvnVocabulary.TYPE_FLOAT
                + "</code> defaults to 64-bit IEEE-754 double precision (explicit <code>"
                + StvnVocabulary.FACET_KW_SIZE + " 64</code> triggers <code>W003</code>); use <code>"
                + StvnVocabulary.FACET_KW_EXACT + "</code> for arbitrary-precision decimal.";
        }
        return switch (keyword) {
            case StvnVocabulary.FACET_KW_SIZE -> "Configures physical storage bit-width (e.g. <code>#size 16</code>, <code>#size 64</code>).";
            case StvnVocabulary.FACET_KW_UNSIGNED -> "Enforces non-negative physical unsigned boundaries <code>[0, 2^n - 1]</code> on integer domains.";
            case StvnVocabulary.FACET_KW_MIN_INCL -> "Defines inclusive lower bound <code>[v, ...)</code> for numeric or temporal ranges.";
            case StvnVocabulary.FACET_KW_MAX_EXCL -> "Defines exclusive upper bound <code>(..., v)</code> for numeric or temporal ranges.";
            case StvnVocabulary.FACET_KW_MIN_EXCL -> "Defines exclusive lower bound <code>(v, ...)</code> for continuous float ranges.";
            case StvnVocabulary.FACET_KW_MAX_INCL -> "Defines inclusive upper bound <code>(..., v]</code> for continuous float ranges.";
            case StvnVocabulary.FACET_KW_MIN_SIZE -> "Defines minimum non-negative character length or element cardinality.";
            case StvnVocabulary.FACET_KW_MAX_SIZE -> "Defines maximum character capacity or decimal float mantissa precision.";
            case StvnVocabulary.FACET_KW_EXACT -> "Enforces arbitrary-precision decimal arithmetic on floating-point types.";
            case StvnVocabulary.FACET_KW_EQUATABLE -> "Controls participation in value equivalence and hashing operations.";
            case StvnVocabulary.FACET_KW_COMPARABLE -> "Controls participation in total ordering and comparison operations.";
            case StvnVocabulary.FACET_KW_PRESERVE_INDENT -> "Preserves verbatim leading indentation and whitespace across multiline strings.";
            default -> null;
        };
    }

    private static boolean isInsideFloatGovernedMetadataMap(MetadataEntry entry) {
        MetadataMap metaMap = PsiTreeUtil.getParentOfType(entry, MetadataMap.class, false);
        if (metaMap == null) {
            return false;
        }
        SchemaType schemaType = PsiTreeUtil.getParentOfType(metaMap, SchemaType.class, false);
        if (schemaType == null) {
            TypeDefinition td = PsiTreeUtil.getParentOfType(metaMap, TypeDefinition.class, false);
            if (td != null) {
                schemaType = td.getSchemaType();
            }
        }
        if (schemaType == null) {
            ConstantDefinition cd = PsiTreeUtil.getParentOfType(metaMap, ConstantDefinition.class, false);
            if (cd != null) {
                schemaType = cd.getSchemaType();
            }
        }
        if (schemaType == null) {
            TypeEntry te = PsiTreeUtil.getParentOfType(metaMap, TypeEntry.class, false);
            if (te != null) {
                schemaType = te.getSchemaType();
            }
        }
        if (schemaType == null) {
            return false;
        }
        String baseType = StvnMetadataFacetAllowlist.resolveUnderlyingBaseType(schemaType, new HashSet<>());
        return StvnVocabulary.TYPE_FLOAT.equals(baseType);
    }

    private static boolean isPureIntNonTemporalSchema(@Nullable SchemaType schemaType) {
        if (schemaType == null) {
            return false;
        }
        String baseType = StvnMetadataFacetAllowlist.resolveUnderlyingBaseType(schemaType, new HashSet<>());
        return StvnVocabulary.TYPE_INT.equals(baseType);
    }

    private static @Nullable BigInteger parseCleanIntConstantValue(@Nullable Value val) {
        if (val == null || val.getIntegerLiteral() == null) {
            return null;
        }
        String raw = val.getText().trim();
        if (raw.contains("_")) {
            return null;
        }
        return StvnPsiLiteralEvaluator.parseBigInteger(raw).orElse(null);
    }

    private static boolean isNonDecimalRadixIntLiteral(String rawText) {
        String s = rawText.startsWith("-") ? rawText.substring(1) : rawText;
        return s.startsWith("0x") || s.startsWith("0X")
            || s.startsWith("0b") || s.startsWith("0B")
            || s.startsWith("0o") || s.startsWith("0O");
    }

    private static @Nullable MetadataMap resolveInlineSchemaMetadataMap(
            Value value,
            @Nullable SchemaType schemaType
    ) {
        if (schemaType == null) {
            return null;
        }
        if (schemaType.getMetadataMap() != null) {
            return schemaType.getMetadataMap();
        }
        if (schemaType.getParent() instanceof ConstantDefinition enclosingConst
                && enclosingConst.getValue() == value
                && enclosingConst.getMetadataMap() != null) {
            return enclosingConst.getMetadataMap();
        }
        return null;
    }

    // ============================================================================
    // THEME INVARIANCE & SEMANTIC COLOR RESOLUTION
    // ============================================================================

    private static String getBorderColorHex() {
        return ColorUtil.toHex(JBColor.border());
    }

    private static String getSatisfiedBadgeColorHex() {
        return ColorUtil.toHex(new JBColor(new java.awt.Color(0x388E3C), new java.awt.Color(0x81C784)));
    }

    private static String getViolationBadgeColorHex() {
        return ColorUtil.toHex(new JBColor(new java.awt.Color(0xD32F2F), new java.awt.Color(0xE57373)));
    }

    private static String getWarningBadgeColorHex() {
        return ColorUtil.toHex(new JBColor(new java.awt.Color(0xF57C00), new java.awt.Color(0xFFB74D)));
    }

    private static String getActiveOverrideColorHex() {
        return ColorUtil.toHex(new JBColor(new java.awt.Color(0x388E3C), new java.awt.Color(0x81C784)));
    }

    private static String getInheritedColorHex() {
        return ColorUtil.toHex(new JBColor(new java.awt.Color(0x1976D2), new java.awt.Color(0x64B5F6)));
    }

    private static String getDefaultColorHex() {
        return ColorUtil.toHex(UIUtil.getContextHelpForeground());
    }

    // ============================================================================
    // ZONE RENDERERS: :defs RHS BASE TYPE & LHS TYPE ALIAS
    // ============================================================================

    /**
     * Renders Zone 1, Zone 2, and Zone 3 for an RHS Base Type in :defs.
     */
    private @NotNull String renderRhsBaseTypeCard(
            String baseName,
            TypeDefinition enclosingDef,
            @Nullable PsiElement originalElement
    ) {
        var aliasKw = enclosingDef.getTypeKeyword();
        var aliasName = aliasKw != null ? aliasKw.getText().trim() : ":Anonymous";

        var sb = new StringBuilder();
        // Zone 1: Identity & Structural Trace
        sb.append("<div class='definition'>");
        String typeTitle = switch (baseName) {
            case StvnVocabulary.TYPE_INT -> "<b>Built-in Numeric:</b> :Int<br/>";
            case StvnVocabulary.TYPE_STRING -> "<b>Built-in String Type:</b> :String<br/>";
            case StvnVocabulary.TYPE_BOOLEAN -> "<b>Built-in Primitive:</b> :Boolean<br/>";
            case StvnVocabulary.TYPE_FLOAT -> "<b>Built-in Floating-Point:</b> :Float<br/>";
            case StvnVocabulary.TYPE_TIME_EPOCH -> "<b>Built-in Temporal:</b> :TimeEpoch<br/>";
            case StvnVocabulary.TYPE_DATE_TIME -> "<b>Built-in Temporal:</b> :DateTime<br/>";
            default -> "";
        };
        sb.append(typeTitle);
        sb.append("<b>Base Type:</b> <code>").append(baseName).append("</code><br/>");
        sb.append("<b>Declared For:</b> Type Alias <code>").append(aliasName).append("</code> in <code>:defs</code><br/>");
        sb.append("</div><hr/>");

        // Zone 2: Effective Semantic Contract
        sb.append("<div class='content'>");
        var inlineSchema = originalElement != null ? PsiTreeUtil.getParentOfType(originalElement, SchemaType.class) : null;
        boolean isInlineCompositeChild = inlineSchema != null && inlineSchema != enclosingDef.getSchemaType();
        if (StvnVocabulary.TYPE_FLOAT.equals(baseName)) {
            SchemaType floatTargetSchema = isInlineCompositeChild ? inlineSchema : enclosingDef.getSchemaType();
            StvnSchema floatIr = isInlineCompositeChild
                ? (inlineSchema != null ? StvnTypeResolver.resolveIrSchema(inlineSchema) : null)
                : StvnTypeResolver.resolveNominalIrSchema(enclosingDef);
            sb.append(formatFloatActiveRepresentationHtml(
                floatTargetSchema,
                isInlineCompositeChild ? null : enclosingDef,
                floatIr
            ));
        }
        var facetsTable = isInlineCompositeChild
            ? buildInlineSchemaFacetsSummaryHtml(inlineSchema)
            : buildEffectiveFacetsTable(enclosingDef);
        if (facetsTable != null) {
            sb.append(facetsTable).append("<br/>");
        } else {
            sb.append("<b>Active Constraints:</b> <i>None (defaults active)</i><br/>");
        }
        sb.append("</div><hr/>");

        // Zone 3: Authoring Capabilities & Context
        sb.append("<div class='content'>");
        sb.append("<b>Authoring Capabilities &amp; Context:</b><br/>");
        if (StvnVocabulary.TYPE_FLOAT.equals(baseName)) {
            sb.append(formatFloatThreeModeGuidanceHtml());
        }
        var activeTags = isInlineCompositeChild
            ? extractInlineSchemaFacetTags(inlineSchema, baseName)
            : extractActiveFacetTags(enclosingDef);
        var unsetFacets = StvnMetadataRegistry.getUnsetFacets(baseName, activeTags);
        if (!unsetFacets.isEmpty()) {
            sb.append("<b>Configurable Options (Unset):</b> ");
            var list = new ArrayList<String>();
            for (var f : unsetFacets) {
                list.add("<code>" + f.facetTag() + "</code>");
            }
            sb.append(String.join(", ", list)).append("<br/>");
        }
        appendValidLexicalForms(sb, baseName);
        sb.append("</div>");
        return sb.toString();
    }

    private static @Nullable String buildInlineSchemaFacetsSummaryHtml(SchemaType inlineSchema) {
        var meta = inlineSchema.getMetadataMap();
        if (meta == null || meta.getMetadataEntryList().isEmpty()) {
            return null;
        }
        var items = new ArrayList<String>();
        for (var entry : meta.getMetadataEntryList()) {
            items.add("<code>" + escapeHtmlBody(entry.getText().trim()) + "</code>");
        }
        return "<b>Active Inline Facets:</b> " + String.join(" ", items);
    }

    private static Set<String> extractInlineSchemaFacetTags(SchemaType inlineSchema, String baseName) {
        var tags = new HashSet<String>();
        var meta = inlineSchema.getMetadataMap();
        if (meta != null) {
            for (var entry : meta.getMetadataEntryList()) {
                var parts = entry.getText().trim().split("\\s+");
                if (parts.length > 0 && !parts[0].isEmpty()) {
                    tags.add(parts[0]);
                }
            }
        }
        if (!StvnMetadataRegistry.getSupportedFacets(baseName).isEmpty() && !isConstructorBaseType(baseName)) {
            tags.add(StvnVocabulary.FACET_KW_EQUATABLE);
            tags.add(StvnVocabulary.FACET_KW_COMPARABLE);
        }
        return tags;
    }

    /**
     * Renders Zone 1, Zone 2, and Zone 3 for an LHS Type Alias in :defs.
     */
    private @NotNull String renderLhsTypeAliasCard(TypeDefinition typeDef, @Nullable PsiElement originalElement) {
        var reservedLhs = extractReservedLhsTargetKeyword(typeDef);
        if (reservedLhs != null) {
            var specDoc = getBuiltInSpecificationDoc(reservedLhs);
            if (specDoc != null) {
                return specDoc;
            }
        }
        var keyword = typeDef.getTypeKeyword();
        if (keyword != null) {
            var kwText = keyword.getText();
            if (kwText.startsWith(StvnVocabulary.PRELUDE_PACKAGE + "/")) {
                kwText = StvnVocabulary.SIGIL_TYPIC + kwText.substring(kwText.lastIndexOf('/') + 1);
            }
            var specDoc = getBuiltInSpecificationDoc(kwText);
            if (specDoc != null && (typeDef.getContainingFile() == null || typeDef.getContainingFile().getName().contains("prelude"))) {
                return specDoc;
            }
        }

        var schemaType = typeDef.getSchemaType();
        var subset = StvnTypeResolver.resolveEnumSubset(typeDef);
        var underlying = subset != null
            ? StvnSchemaFormatter.formatEnumVariants(subset.allowedVariants())
            : (schemaType != null ? StvnTypeResolver.formatSchemaType(schemaType) : "Unknown");

        var sb = new StringBuilder();
        var usageBanner = buildTraitViolationUsageBanner(typeDef, originalElement);
        if (usageBanner != null) {
            sb.append(usageBanner);
        }
        // Zone 1: Identity & Structural Trace
        sb.append("<div class='definition'>");
        if (keyword != null) {
            sb.append("<b>Type Alias:</b> ").append(keyword.getText()).append("<br/>");

            var enclosingPkg = PsiTreeUtil.getParentOfType(typeDef, PackageEnclosure.class);
            if (enclosingPkg != null && enclosingPkg.getPackagePath() != null) {
                var pkgPath = StvnTrailingSlashInspection.stripTrailingSlashes(enclosingPkg.getPackagePath().getText());
                var localName = keyword.getText().startsWith(StvnVocabulary.SIGIL_TYPIC) ? keyword.getText().substring(1) : keyword.getText();
                var fqni = pkgPath + "/" + localName;
                sb.append("<b>Package:</b> <code>").append(pkgPath).append("</code><br/>");
                sb.append("<b>FQNI:</b> <code>").append(fqni).append("</code><br/>");
            }

            var containingFile = typeDef.getContainingFile();
            if (containingFile != null) {
                var fileName = containingFile.getName();
                if (fileName.endsWith(".stvn_d") || fileName.endsWith(".stvn_di")) {
                    sb.append("<b>Imported From:</b> <code>\"").append(fileName).append("\"</code><br/>");
                } else if (enclosingPkg == null) {
                    sb.append("<b>Declared In:</b> Local Definitions (<code>:defs</code>)<br/>");
                }
            }

            var trace = StvnTypeReference.extractResolutionTrace(keyword);
            if (trace.size() > 1) {
                sb.append("<b>Resolution Path:</b> ");
                for (var i = 0; i < trace.size(); i++) {
                    if (i > 0) sb.append(" &rarr; ");
                    sb.append(trace.get(i));
                }
                sb.append("<br/>");
            }
        }

        var metricHtml = extractStructuralMetricHtml(typeDef);
        if (metricHtml != null) {
            sb.append(metricHtml).append("<br/>");
        }

        if (subset != null) {
            var lineage = formatDerivationLineage(typeDef, subset);
            if (lineage != null) {
                sb.append("<b>Derivation:</b> ").append(lineage).append("<br/>");
            }
            sb.append("<b>Variant Count:</b> ").append(subset.allowedVariants().size()).append("<br/>");
        }
        sb.append("</div><hr/>");

        // Zone 2: Effective Semantic Contract
        sb.append("<div class='content'>");
        var lhsIrSchema = StvnTypeResolver.resolveNominalIrSchema(typeDef);
        var unwrappedLhsIr = unwrapPoisonedSchema(lhsIrSchema);
        String lhsBaseClean = unwrappedLhsIr != null
            ? StvnSchemaFormatter.formatCleanIrSchema(unwrappedLhsIr)
            : (schemaType != null ? StvnSchemaFormatter.formatCleanSchema(schemaType) : "");
        if (unwrappedLhsIr instanceof StvnSchema.FloatSchema
                || StvnVocabulary.TYPE_FLOAT.equals(lhsBaseClean)) {
            sb.append(formatFloatActiveRepresentationHtml(schemaType, typeDef, lhsIrSchema));
        }
        var facetsTable = buildEffectiveFacetsTable(typeDef, originalElement);
        if (facetsTable != null) {
            sb.append(facetsTable).append("<br/>");
        }
        sb.append("<b>Underlying Structure:</b> ").append(underlying);
        boolean lhsDegraded = (lhsIrSchema instanceof StvnSchema.PoisonedSchema)
            || (keyword != null && StvnTypeResolver.isDegradedNominalAlias(keyword, keyword.getText().trim()))
            || (schemaType != null && StvnTypeResolver.isDegradedOrUngroundedSchema(typeDef.getContainingFile(), schemaType));
        var lhsExemplar = (lhsDegraded || usageBanner != null)
            ? null
            : StvnExemplarValueGenerator.generateHoverExemplar(schemaType, lhsIrSchema);
        if (lhsExemplar != null && !lhsExemplar.isBlank()) {
            sb.append("<br/><b>Exemplar Value:</b> ").append(StvnStringEscapeHoverSupport.formatCodeSpanHtml(lhsExemplar));
        }
        sb.append("</div><hr/>");

        // Zone 3: Authoring Capabilities & Context
        sb.append("<div class='content'>");
        sb.append("<b>Authoring Capabilities &amp; Context:</b><br/>");
        if (unwrappedLhsIr instanceof StvnSchema.FloatSchema
                || StvnVocabulary.TYPE_FLOAT.equals(lhsBaseClean)) {
            sb.append(formatFloatThreeModeGuidanceHtml());
        }
        var irSchema = lhsIrSchema;
        var baseType = irSchema != null
            ? StvnSchemaFormatter.formatCleanIrSchema(irSchema)
            : (schemaType != null ? StvnSchemaFormatter.formatCleanSchema(schemaType) : "unresolved");
        var activeTags = extractActiveFacetTags(typeDef);
        var unsetFacets = StvnMetadataRegistry.getUnsetFacets(baseType, activeTags);
        if (!unsetFacets.isEmpty()) {
            sb.append("<b>Configurable Options (Unset):</b> ");
            var list = new ArrayList<String>();
            for (var f : unsetFacets) {
                list.add("<code>" + f.facetTag() + "</code>");
            }
            sb.append(String.join(", ", list)).append("<br/>");
        }
        sb.append("</div>");
        return sb.toString();
    }

    // ============================================================================
    // ZONE RENDERERS: COMPOSITE CONSTRUCTORS (:Tuple, :Map, :Union, :Enum)
    // ============================================================================

    /**
     * Renders Zone 1, Zone 2, and Zone 3 for a ProductType (:Tuple).
     */
    private @NotNull String renderProductTypeCard(ProductType productType, @Nullable PsiElement originalElement) {
        var slots = productType.getSchemaTypeList();
        int arity = slots.size();
        var sb = new StringBuilder();

        // Zone 1: Identity & Structural Trace
        sb.append("<div class='definition'>");
        sb.append("<b>Product Type Constructor:</b> :Tuple( ... )<br/>");
        sb.append("<b>Positional Arity:</b> ").append(arity).append("<br/>");
        sb.append("</div><hr/>");

        // Zone 2: Effective Semantic Contract (Slot Breakdown Table with explicit column widths)
        sb.append("<div class='content'>");
        sb.append("<b>Positional Slot Projection:</b><br/>");
        sb.append("<table style=\"width: 100%; border-collapse: collapse; margin-top: 4px; margin-bottom: 6px; font-size: 0.9em;\">");
        sb.append("<thead><tr style=\"border-bottom: 1px solid #").append(getBorderColorHex()).append("; text-align: left;\">");
        sb.append("<th width=\"15%\" style=\"padding: 2px 4px;\">Slot</th>");
        sb.append("<th width=\"30%\" style=\"padding: 2px 4px;\">Declared Schema</th>");
        sb.append("<th width=\"25%\" style=\"padding: 2px 4px;\">Base Type</th>");
        sb.append("<th width=\"30%\" style=\"padding: 2px 4px;\">Constraints</th>");
        sb.append("</tr></thead><tbody>");

        for (int i = 0; i < slots.size(); i++) {
            var slotSchema = slots.get(i);
            var declStr = StvnSchemaFormatter.formatSchema(slotSchema);
            var resolved = StvnTypeResolver.resolveNominalSchema(slotSchema);
            var baseStr = resolved != null ? StvnSchemaFormatter.formatCleanSchema(resolved) : StvnSchemaFormatter.formatCleanSchema(slotSchema);
            var constraintsStr = extractConstraintsSummary(slotSchema);

            sb.append("<tr>");
            sb.append("<td style=\"padding: 2px 4px;\"><code>(").append(i).append(")</code></td>");
            sb.append("<td style=\"padding: 2px 4px;\"><code>").append(declStr).append("</code></td>");
            sb.append("<td style=\"padding: 2px 4px;\"><code>").append(baseStr).append("</code></td>");
            sb.append("<td style=\"padding: 2px 4px;\">").append(constraintsStr).append("</td>");
            sb.append("</tr>");
        }
        sb.append("</tbody></table></div><hr/>");

        // Zone 2: Effective Semantic Contract
        var enclosingDef = resolveDirectEnclosingTypeDef(productType);
        var facetsTable = enclosingDef != null
            ? buildEffectiveFacetsTable(enclosingDef, originalElement)
            : buildInlineConstructorContractHtml(PsiTreeUtil.getParentOfType(productType, SchemaConstructor.class));
        if (facetsTable != null) {
            sb.append("<div class='content'>").append(facetsTable).append("</div><hr/>");
        }

        // Zone 3: Authoring Capabilities & Context
        sb.append("<div class='content'>");
        sb.append("<b>Authoring Capabilities &amp; Context:</b><br/>");
        sb.append("<b>Payload Syntax:</b> Parenthesized values: <code>( val0 val1 ... )</code>.<br/>");
        sb.append("<b>Trait Bubbling:</b> <code>#equatable</code> and <code>#comparable</code> require all child slots to satisfy capability.");
        appendUnsetFacetsForConstructor(sb, enclosingDef, StvnVocabulary.TYPE_TUPLE);
        sb.append("</div>");
        return sb.toString();
    }

    /**
     * Renders Zone 1, Zone 2, and Zone 3 for a CollectionType (:Seq, :Set, :Map).
     */
    private @NotNull String renderCollectionTypeCard(CollectionType collType, @Nullable PsiElement originalElement) {
        var first = collType.getFirstChild();
        var collName = first != null ? first.getText().trim() : ":Collection";
        var innerSchemas = collType.getSchemaTypeList();
        var sb = new StringBuilder();

        sb.append("<div class='definition'>");
        if (StvnVocabulary.TYPE_MAP.equals(collName)) {
            sb.append("<b>Collection Constructor:</b> :Map( :KeyType :ValType )<br/>");
        } else if (StvnVocabulary.TYPE_SET.equals(collName)) {
            sb.append("<b>Collection Constructor:</b> :Set( :ElemType )<br/>");
        } else {
            sb.append("<b>Collection Constructor:</b> :Seq( :ElemType )<br/>");
        }
        sb.append("</div><hr/>");

        sb.append("<div class='content'>");
        if (StvnVocabulary.TYPE_MAP.equals(collName) && innerSchemas.size() >= 2) {
            sb.append("<b>Key-Value Component Projection:</b><br/>");
            sb.append("<table style=\"width: 100%; border-collapse: collapse; margin-top: 4px; margin-bottom: 6px; font-size: 0.9em;\">");
            sb.append("<thead><tr style=\"border-bottom: 1px solid #").append(getBorderColorHex()).append("; text-align: left;\">");
            sb.append("<th width=\"18%\" style=\"padding: 2px 4px;\">Component</th>");
            sb.append("<th width=\"28%\" style=\"padding: 2px 4px;\">Declared Schema</th>");
            sb.append("<th width=\"24%\" style=\"padding: 2px 4px;\">Base Type</th>");
            sb.append("<th width=\"30%\" style=\"padding: 2px 4px;\">Constraints</th>");
            sb.append("</tr></thead><tbody>");

            var keySchema = innerSchemas.get(0);
            var valSchema = innerSchemas.get(1);
            sb.append("<tr><td style=\"padding: 2px 4px;\"><code>Key (Unique)</code></td>");
            sb.append("<td style=\"padding: 2px 4px;\"><code>").append(StvnSchemaFormatter.formatSchema(keySchema)).append("</code></td>");
            sb.append("<td style=\"padding: 2px 4px;\"><code>").append(StvnSchemaFormatter.formatCleanSchema(keySchema)).append("</code></td>");
            sb.append("<td style=\"padding: 2px 4px;\">").append(extractConstraintsSummary(keySchema)).append("</td></tr>");

            sb.append("<tr><td style=\"padding: 2px 4px;\"><code>Value</code></td>");
            sb.append("<td style=\"padding: 2px 4px;\"><code>").append(StvnSchemaFormatter.formatSchema(valSchema)).append("</code></td>");
            sb.append("<td style=\"padding: 2px 4px;\"><code>").append(StvnSchemaFormatter.formatCleanSchema(valSchema)).append("</code></td>");
            sb.append("<td style=\"padding: 2px 4px;\">").append(extractConstraintsSummary(valSchema)).append("</td></tr>");
            sb.append("</tbody></table>");
        } else if (!innerSchemas.isEmpty()) {
            var elemSchema = innerSchemas.get(0);
            sb.append("<b>Element Schema:</b> <code>").append(StvnSchemaFormatter.formatSchema(elemSchema)).append("</code><br/>");
            sb.append("<b>Element Base Type:</b> <code>").append(StvnSchemaFormatter.formatCleanSchema(elemSchema)).append("</code><br/>");
        }
        sb.append("</div><hr/>");

        // Zone 2: Effective Semantic Contract
        var enclosingDef = resolveDirectEnclosingTypeDef(collType);
        var collCtor = PsiTreeUtil.getParentOfType(collType, SchemaConstructor.class);
        var facetsTable = enclosingDef != null
            ? buildEffectiveFacetsTable(enclosingDef, originalElement)
            : buildInlineCollectionContractHtml(collType, collCtor);
        if (facetsTable != null) {
            sb.append("<div class='content'>").append(facetsTable).append("</div><hr/>");
        }

        sb.append("<div class='content'>");
        sb.append("<b>Authoring Capabilities &amp; Context:</b><br/>");
        if (StvnVocabulary.TYPE_MAP.equals(collName)) {
            sb.append("Defines a key-value mapping with strictly unique keys.<br/>");
            sb.append("<b>Payload Syntax:</b> <code>{ [ key1 val1 ] [ key2 val2 ] }</code>.<br/>");
            sb.append("<b>Supported Facets:</b> <code>#invertible</code>, <code>#minSize</code>, <code>#maxSize</code>.");
        } else {
            sb.append("<b>Payload Syntax:</b> <code>[ elem1 elem2 ... ]</code>.<br/>");
            sb.append("<b>Supported Facets:</b> <code>#minSize</code>, <code>#maxSize</code>.");
        }
        appendUnsetFacetsForConstructor(sb, enclosingDef, collName);
        sb.append("</div>");
        return sb.toString();
    }

    /**
     * Renders Zone 1, Zone 2, and Zone 3 for a SumType (:Union, :Option, :Either, :Enum).
     */
    private @NotNull String renderSumTypeCard(SumType sumType, @Nullable PsiElement originalElement) {
        var sb = new StringBuilder();
        if (sumType.getEnumDef() != null) {
            var variants = sumType.getEnumDef().getValueKeywordList();
            sb.append("<div class='definition'>");
            sb.append("<b>Enumeration Constructor:</b> :Enum [ ... ]<br/>");
            sb.append("<b>Variant Count:</b> ").append(variants.size()).append("<br/>");
            sb.append("</div><hr/>");

            sb.append("<div class='content'>");
            sb.append("<b>Variant Ledger:</b><br/>");
            sb.append("<table style=\"width: 100%; border-collapse: collapse; margin-top: 4px; margin-bottom: 6px; font-size: 0.9em;\">");
            sb.append("<thead><tr style=\"border-bottom: 1px solid #").append(getBorderColorHex()).append("; text-align: left;\">");
            sb.append("<th width=\"15%\" style=\"padding: 2px 4px;\">Index</th>");
            sb.append("<th width=\"30%\" style=\"padding: 2px 4px;\">Variant Tag</th>");
            sb.append("<th width=\"25%\" style=\"padding: 2px 4px;\">Status</th>");
            sb.append("<th width=\"30%\" style=\"padding: 2px 4px;\">Origin</th>");
            sb.append("</tr></thead><tbody>");

            for (int i = 0; i < variants.size(); i++) {
                sb.append("<tr>");
                sb.append("<td style=\"padding: 2px 4px;\">").append(i).append("</td>");
                sb.append("<td style=\"padding: 2px 4px;\"><code>").append(variants.get(i).getText()).append("</code></td>");
                sb.append("<td style=\"padding: 2px 4px;\"><b style=\"color: #").append(getActiveOverrideColorHex()).append(";\">Active</b></td>");
                sb.append("<td style=\"padding: 2px 4px;\">Declared</td>");
                sb.append("</tr>");
            }
            sb.append("</tbody></table></div><hr/>");

            // Zone 2: Effective Semantic Contract
            var enclosingDef = resolveDirectEnclosingTypeDef(sumType);
            var facetsTable = enclosingDef != null
                ? buildEffectiveFacetsTable(enclosingDef, originalElement)
                : buildMalformedInlineConstructorFacetsTable(PsiTreeUtil.getParentOfType(sumType, SchemaConstructor.class));
            if (facetsTable != null) {
                sb.append("<div class='content'>").append(facetsTable).append("</div><hr/>");
            }

            sb.append("<div class='content'>");
            sb.append("<b>Payload Syntax:</b> <code>#variant</code>.<br/>");
            sb.append("<b>Subsetting:</b> Derivations support <code>#filterIncl</code> and <code>#filterExcl</code>.");
            appendUnsetFacetsForConstructor(sb, enclosingDef, StvnVocabulary.TYPE_ENUM);
            sb.append("</div>");
            return sb.toString();
        }

        if (isUnionSumType(sumType)) {
            var branches = PsiTreeUtil.getChildrenOfTypeAsList(sumType, SchemaType.class);
            sb.append("<div class='definition'>");
            sb.append("<b>Algebraic Union Constructor:</b> :Union( ... )<br/>");
            sb.append("<b>Branch Count:</b> ").append(branches.size()).append("<br/>");
            sb.append("</div><hr/>");

            sb.append("<div class='content'>");
            sb.append("<b>Tagged Branch Ledger:</b><br/>");
            sb.append("<table style=\"width: 100%; border-collapse: collapse; margin-top: 4px; margin-bottom: 6px; font-size: 0.9em;\">");
            sb.append("<thead><tr style=\"border-bottom: 1px solid #").append(getBorderColorHex()).append("; text-align: left;\">");
            sb.append("<th width=\"15%\" style=\"padding: 2px 4px;\">Branch Tag</th>");
            sb.append("<th width=\"30%\" style=\"padding: 2px 4px;\">Declared Schema</th>");
            sb.append("<th width=\"25%\" style=\"padding: 2px 4px;\">Base Type</th>");
            sb.append("<th width=\"30%\" style=\"padding: 2px 4px;\">Inference</th>");
            sb.append("</tr></thead><tbody>");

            for (int i = 0; i < branches.size(); i++) {
                var branchSchema = branches.get(i);
                sb.append("<tr>");
                sb.append("<td style=\"padding: 2px 4px;\"><code>#").append(i + 1).append("</code></td>");
                sb.append("<td style=\"padding: 2px 4px;\"><code>").append(StvnSchemaFormatter.formatSchema(branchSchema)).append("</code></td>");
                sb.append("<td style=\"padding: 2px 4px;\"><code>").append(StvnSchemaFormatter.formatCleanSchema(branchSchema)).append("</code></td>");
                sb.append("<td style=\"padding: 2px 4px;\">Implied Rule C</td>");
                sb.append("</tr>");
            }
            sb.append("</tbody></table></div><hr/>");

            // Zone 2: Effective Semantic Contract
            var enclosingDef = resolveDirectEnclosingTypeDef(sumType);
            var facetsTable = enclosingDef != null
                ? buildEffectiveFacetsTable(enclosingDef, originalElement)
                : buildInlineConstructorContractHtml(PsiTreeUtil.getParentOfType(sumType, SchemaConstructor.class));
            if (facetsTable != null) {
                sb.append("<div class='content'>").append(facetsTable).append("</div><hr/>");
            }

            // Zone 3: Authoring Capabilities & Context
            sb.append("<div class='content'>");
            sb.append("<b>Payload Syntax:</b> Explicit tag <code>#1 val</code>, <code>#2 val</code>, or unambiguous compiler inference.");
            appendUnsetFacetsForConstructor(sb, enclosingDef, StvnVocabulary.TYPE_UNION);
            sb.append("</div>");
            return sb.toString();
        }

        if (isOptionSumType(sumType)) {
            var branches = PsiTreeUtil.getChildrenOfTypeAsList(sumType, SchemaType.class);
            sb.append("<div class='definition'>");
            sb.append("<b>Optional Value Constructor:</b> :Option( :ElemType )<br/>");
            sb.append("</div><hr/>");

            sb.append("<div class='content'>");
            if (!branches.isEmpty()) {
                var elemSchema = branches.get(0);
                sb.append("<b>Element Schema:</b> <code>").append(StvnSchemaFormatter.formatSchema(elemSchema)).append("</code><br/>");
                sb.append("<b>Element Base Type:</b> <code>").append(StvnSchemaFormatter.formatCleanSchema(elemSchema)).append("</code><br/>");
            }
            sb.append("</div><hr/>");

            // Zone 2: Effective Semantic Contract
            var enclosingDef = resolveDirectEnclosingTypeDef(sumType);
            var facetsTable = enclosingDef != null
                ? buildEffectiveFacetsTable(enclosingDef, originalElement)
                : buildInlineConstructorContractHtml(PsiTreeUtil.getParentOfType(sumType, SchemaConstructor.class));
            if (facetsTable != null) {
                sb.append("<div class='content'>").append(facetsTable).append("</div><hr/>");
            }

            // Zone 3: Authoring Capabilities & Context
            sb.append("<div class='content'>");
            sb.append("<b>Authoring Capabilities &amp; Context:</b><br/>");
            sb.append("<b>Payload Syntax:</b> <code>#NONE</code> or <code>#SOME val</code>.<br/>");
            sb.append("<b>Trait Bubbling:</b> <code>#equatable</code> and <code>#comparable</code> require inner element to satisfy capability.");
            appendUnsetFacetsForConstructor(sb, enclosingDef, StvnVocabulary.TYPE_OPTION);
            sb.append("</div>");
            return sb.toString();
        }

        if (isEitherSumType(sumType)) {
            var branches = PsiTreeUtil.getChildrenOfTypeAsList(sumType, SchemaType.class);
            sb.append("<div class='definition'>");
            sb.append("<b>Disjoint Union Constructor:</b> :Either( :LeftType :RightType )<br/>");
            sb.append("</div><hr/>");

            sb.append("<div class='content'>");
            if (branches.size() >= 2) {
                var leftSchema = branches.get(0);
                var rightSchema = branches.get(1);
                sb.append("<b>Left Schema:</b> <code>").append(StvnSchemaFormatter.formatSchema(leftSchema)).append("</code><br/>");
                sb.append("<b>Right Schema:</b> <code>").append(StvnSchemaFormatter.formatSchema(rightSchema)).append("</code><br/>");
            }
            sb.append("</div><hr/>");

            // Zone 2: Effective Semantic Contract
            var enclosingDef = resolveDirectEnclosingTypeDef(sumType);
            var facetsTable = enclosingDef != null
                ? buildEffectiveFacetsTable(enclosingDef, originalElement)
                : buildInlineConstructorContractHtml(PsiTreeUtil.getParentOfType(sumType, SchemaConstructor.class));
            if (facetsTable != null) {
                sb.append("<div class='content'>").append(facetsTable).append("</div><hr/>");
            }

            // Zone 3: Authoring Capabilities & Context
            sb.append("<div class='content'>");
            sb.append("<b>Authoring Capabilities &amp; Context:</b><br/>");
            sb.append("<b>Payload Syntax:</b> <code>#LEFT leftVal</code> or <code>#RIGHT rightVal</code>.<br/>");
            sb.append("<b>Trait Bubbling:</b> <code>#equatable</code> and <code>#comparable</code> require both branches to satisfy capability.");
            appendUnsetFacetsForConstructor(sb, enclosingDef, StvnVocabulary.TYPE_EITHER);
            sb.append("</div>");
            return sb.toString();
        }

        var text = sumType.getText().trim();
        var doc = getBuiltInSpecificationDoc(text);
        return doc != null ? doc : "<b>Sum Type Constructor:</b> " + text;
    }

    private static @Nullable TypeDefinition resolveDirectEnclosingTypeDef(PsiElement ctorNode) {
        var ownSchemaType = PsiTreeUtil.getParentOfType(ctorNode, SchemaType.class, false);
        var enclosingDef = PsiTreeUtil.getParentOfType(ctorNode, TypeDefinition.class);
        if (enclosingDef != null && ownSchemaType != null && ownSchemaType == enclosingDef.getSchemaType()) {
            return enclosingDef;
        }
        return null;
    }

    private static @Nullable String buildInlineCollectionContractHtml(
        CollectionType collType,
        @Nullable SchemaConstructor ctor
    ) {
        var malformedTable = buildMalformedInlineConstructorFacetsTable(ctor);
        if (malformedTable != null || ctor == null) {
            return malformedTable;
        }
        boolean invertibleActive = isCollectionTypeInvertible(collType);
        if (!hasIntrinsicCollectionTraitViolation(collType, invertibleActive, new HashSet<>())) {
            return buildInlineDeclaredTraitViolationHtml(ctor);
        }
        var constituents = StvnTraitViolationQuickFixProvider.extractNonConformingConstituentsFromConstructor(
            ctor, invertibleActive, new HashSet<>()
        );
        if (constituents.isEmpty()) {
            return null;
        }
        return renderInlineConstituentsHtml(
            collType.getContainingFile(),
            "Constituents violating required <code>"
                + StvnVocabulary.FACET_KW_EQUATABLE + " " + StvnVocabulary.VAL_TRUE + "</code> constraint:",
            constituents
        );
    }

    private static @Nullable String buildInlineConstructorContractHtml(@Nullable SchemaConstructor ctor) {
        var malformedTable = buildMalformedInlineConstructorFacetsTable(ctor);
        if (malformedTable != null || ctor == null) {
            return malformedTable;
        }
        return buildInlineDeclaredTraitViolationHtml(ctor);
    }

    private static @Nullable String buildInlineDeclaredTraitViolationHtml(SchemaConstructor ctor) {
        SchemaType enclosingSchema = PsiTreeUtil.getParentOfType(ctor, SchemaType.class, false);
        if (enclosingSchema == null) {
            return null;
        }
        MetadataMap inlineMeta = enclosingSchema.getMetadataMap();
        if (inlineMeta == null && enclosingSchema.getParent() instanceof TypeEntry te) {
            inlineMeta = te.getMetadataMap();
        }
        boolean explicitCompTrue = resolveExplicitTraitFromPsi(inlineMeta, StvnVocabulary.FACET_KW_COMPARABLE).orElse(false);
        Optional<Boolean> explicitEqOpt = resolveExplicitTraitFromPsi(inlineMeta, StvnVocabulary.FACET_KW_EQUATABLE);
        if (!explicitCompTrue || explicitEqOpt.isPresent()) {
            return null;
        }
        boolean effEquatable = StvnTraitViolationQuickFixProvider.isSchemaTypeEquatable(enclosingSchema, new HashSet<>());
        if (effEquatable) {
            return null;
        }
        boolean invertibleActive = hasFacetInMap(inlineMeta, StvnVocabulary.FACET_NAME_INVERTIBLE);
        var constituents = StvnTraitViolationQuickFixProvider.extractNonConformingConstituentsFromConstructor(
            ctor, invertibleActive, new HashSet<>()
        );
        if (constituents.isEmpty()) {
            return null;
        }
        String subtitle = "Constituents lacking <code>" + StvnVocabulary.FACET_KW_EQUATABLE + " "
            + StvnVocabulary.VAL_TRUE + "</code> required by declared <code>"
            + StvnVocabulary.FACET_KW_COMPARABLE + " " + StvnVocabulary.VAL_TRUE + "</code> override:";
        return renderInlineConstituentsHtml(ctor.getContainingFile(), subtitle, constituents);
    }

    private static String renderInlineConstituentsHtml(
        @Nullable PsiFile contextFile,
        String subtitleHtml,
        List<StvnTraitViolationQuickFixProvider.ConstituentInfo> constituents
    ) {
        var html = new StringBuilder();
        html.append("<b>Non-Conforming Constituents:</b><br/>");
        html.append("<span style=\"font-size: 0.9em; color: #").append(getViolationBadgeColorHex()).append(";\">");
        html.append(subtitleHtml).append("</span><ul style=\"margin-top: 2px; margin-bottom: 4px; padding-left: 18px;\">");
        for (var info : constituents) {
            html.append("<li>").append(escapeHtmlBody(info.slotRoleLabel())).append(": ");
            String href = buildConstituentLinkHref(contextFile, info.schema());
            html.append("<a href=\"psi_element://").append(href).append("\">");
            html.append("<code>").append(escapeHtmlBody(info.label())).append("</code></a></li>");
        }
        html.append("</ul>");
        return html.toString();
    }

    private static void appendUnsetFacetsForConstructor(StringBuilder sb, @Nullable TypeDefinition enclosingDef, String baseType) {
        if (enclosingDef == null) return;
        var activeTags = extractActiveFacetTags(enclosingDef);
        var unsetFacets = StvnMetadataRegistry.getUnsetFacets(baseType, activeTags);
        if (!unsetFacets.isEmpty()) {
            sb.append("<br/><b>Configurable Options (Unset):</b> ");
            var list = new ArrayList<String>();
            for (var f : unsetFacets) {
                list.add("<code>" + f.facetTag() + "</code>");
            }
            sb.append(String.join(", ", list)).append("<br/>");
        }
    }

    private record TraitViolationUsageContext(String requirementHtml, TypeKeyword usageKeyword) {}

    private static @Nullable TraitViolationUsageContext resolveTraitViolationContainerContext(
        @Nullable PsiElement originalElement
    ) {
        if (originalElement == null) {
            return null;
        }
        TypeKeyword usageKw = (originalElement instanceof TypeKeyword tk)
            ? tk
            : PsiTreeUtil.getParentOfType(originalElement, TypeKeyword.class, false);
        if (usageKw == null
                || StvnPsiUtils.isTypeDefinitionTarget(usageKw)
                || PsiTreeUtil.getParentOfType(usageKw, PackagePath.class, UseTarget.class) != null) {
            return null;
        }
        SchemaType argSchema = PsiTreeUtil.getParentOfType(usageKw, SchemaType.class, false);
        if (argSchema == null
                || argSchema.getTypeKeyword() != usageKw
                || StvnTraitViolationQuickFixProvider.isSchemaTypeEquatable(argSchema, new HashSet<>())) {
            return null;
        }
        String eqReq = "<code>" + StvnVocabulary.FACET_KW_EQUATABLE + " " + StvnVocabulary.VAL_TRUE + "</code>";
        SchemaType currSchema = argSchema;
        for (int depth = 0; depth < 16 && currSchema != null; depth++) {
            if (resolveExplicitTraitFromPsi(currSchema.getMetadataMap(), StvnVocabulary.FACET_KW_EQUATABLE).orElse(false)) {
                return null;
            }
            PsiElement parent = currSchema.getParent();
            if (parent instanceof CollectionType collType) {
                var args = collType.getSchemaTypeList();
                var first = collType.getFirstChild();
                String collKind = first != null ? first.getText().trim() : "";
                if (StvnVocabulary.TYPE_SET.equals(collKind) && !args.isEmpty() && args.get(0) == currSchema) {
                    return new TraitViolationUsageContext("Set elements require types to satisfy " + eqReq, usageKw);
                }
                if (StvnVocabulary.TYPE_MAP.equals(collKind) && !args.isEmpty() && args.get(0) == currSchema) {
                    return new TraitViolationUsageContext("Map keys require types to satisfy " + eqReq, usageKw);
                }
                if (StvnVocabulary.TYPE_MAP.equals(collKind) && args.size() >= 2 && args.get(1) == currSchema) {
                    if (isCollectionTypeInvertible(collType)) {
                        return new TraitViolationUsageContext(
                            "Inverted map values (<code>" + StvnVocabulary.FACET_KW_INVERTIBLE
                                + "</code>) require types to satisfy " + eqReq,
                            usageKw
                        );
                    }
                    return null;
                }
                if (StvnVocabulary.TYPE_SEQ.equals(collKind) && !args.isEmpty() && args.get(0) == currSchema) {
                    currSchema = PsiTreeUtil.getParentOfType(collType, SchemaType.class, false);
                    continue;
                }
                return null;
            }
            if (parent instanceof ProductType || parent instanceof SumType) {
                currSchema = PsiTreeUtil.getParentOfType(parent, SchemaType.class, false);
                continue;
            }
            return null;
        }
        return null;
    }

    private static boolean isCollectionTypeInvertible(CollectionType collType) {
        var outerSchema = PsiTreeUtil.getParentOfType(collType, SchemaType.class, false);
        if (outerSchema != null && hasFacetInMap(outerSchema.getMetadataMap(), StvnVocabulary.FACET_NAME_INVERTIBLE)) {
            return true;
        }
        var outerDef = PsiTreeUtil.getParentOfType(collType, TypeDefinition.class, false);
        return outerDef != null && hasExplicitFacetInPsi(outerDef, StvnVocabulary.FACET_NAME_INVERTIBLE);
    }

    private static @Nullable String buildTraitViolationUsageBanner(
        TypeDefinition typeDef,
        @Nullable PsiElement originalElement
    ) {
        var usageCtx = resolveTraitViolationContainerContext(originalElement);
        if (usageCtx == null) {
            return null;
        }
        var rawIr = StvnTypeResolver.resolveNominalIrSchema(typeDef);
        StvnSchema irSchema = (rawIr instanceof StvnSchema.PoisonedSchema p) ? p.bestEffortFallback().orElse(null) : rawIr;
        if (irSchema == null) {
            irSchema = resolveNearestNonPoisonedAncestorIr(typeDef);
        }
        boolean effEquatable;
        if (irSchema != null) {
            effEquatable = irSchema.traits().equatable();
        } else {
            var schema = typeDef.getSchemaType();
            effEquatable = schema != null && StvnTraitViolationQuickFixProvider.isSchemaTypeEquatable(schema, new HashSet<>());
        }
        if (effEquatable) {
            return null;
        }
        String usageAlias = usageCtx.usageKeyword().getText().trim();
        String targetAlias = typeDef.getTypeKeyword() != null
            ? typeDef.getTypeKeyword().getText().trim()
            : usageAlias;
        return """
            <div style="padding: 6px 10px; border-left: 4px solid #E57373; background-color: rgba(229, 115, 115, 0.12); color: #C62828; margin-bottom: 10px; border-radius: 2px; font-family: sans-serif;">
                <b style="font-size: 1.05em;">&#9888; Trait Violation at Usage Site</b><br/>
                %s, but <a href="psi_element://TypeDefinition/%s"><code>%s</code></a> resolves to <code>%s %s</code> in <code>%s</code>.
            </div>
            """.formatted(
                usageCtx.requirementHtml(),
                escapeHtmlBody(usageAlias),
                escapeHtmlBody(targetAlias),
                StvnVocabulary.FACET_KW_EQUATABLE,
                StvnVocabulary.VAL_FALSE,
                StvnVocabulary.KEYWORD_DEFS
            );
    }

    private static String resolveUsageSiteNonEquatableOrigin(
        TypeDefinition typeDef,
        String baseType,
        OriginInfo defaultOrigin
    ) {
        if (hasExplicitFacetInPsi(typeDef, StvnVocabulary.FACET_NAME_EQUATABLE)
                || defaultOrigin.origin().startsWith("Inherited from")
                || defaultOrigin.origin().startsWith("Derived (")) {
            return defaultOrigin.origin();
        }
        var rhsSchema = typeDef.getSchemaType();
        if (rhsSchema != null && rhsSchema.getTypeKeyword() != null) {
            String parentAlias = rhsSchema.getTypeKeyword().getText().trim();
            if (!StvnVocabulary.TYPE_FLOAT.equals(parentAlias)
                    && !StvnVocabulary.isBaseScalarType(parentAlias)) {
                return "Inherited from<br/><a href=\"psi_element://TypeDefinition/"
                    + escapeHtmlBody(parentAlias)
                    + "\"><code>"
                    + escapeHtmlBody(parentAlias)
                    + "</code></a>";
            }
        }
        if (StvnVocabulary.TYPE_FLOAT.equals(baseType)) {
            return "Derived from <code>" + StvnVocabulary.TYPE_FLOAT
                + "</code> (continuous float lacks <code>" + StvnVocabulary.FACET_KW_EQUATABLE + "</code>)";
        }
        return defaultOrigin.origin();
    }

    private static @Nullable String describeMalformedConstructorArityOrigin(TypeDefinition typeDef) {
        var terminal = resolveTerminalSchemaType(typeDef, new HashSet<>());
        if (terminal != null && terminal.getSchemaConstructor() != null) {
            return describeMalformedConstructorArityOrigin(terminal.getSchemaConstructor());
        }
        if (typeDef.getSchemaType() != null && typeDef.getSchemaType().getSchemaConstructor() != null) {
            return describeMalformedConstructorArityOrigin(typeDef.getSchemaType().getSchemaConstructor());
        }
        return null;
    }

    private static @Nullable String describeMalformedConstructorArityOrigin(@Nullable SchemaConstructor ctor) {
        if (ctor == null) {
            return null;
        }
        if (ctor.getProductType() != null) {
            if (ctor.getProductType().getSchemaTypeList().isEmpty()) {
                return "Malformed constructor (requires at least 1 field)";
            }
            return null;
        }
        if (ctor.getCollectionType() != null) {
            var coll = ctor.getCollectionType();
            var args = coll.getSchemaTypeList();
            var first = coll.getFirstChild();
            String collName = first != null ? first.getText().trim() : "";
            if (StvnVocabulary.TYPE_MAP.equals(collName)) {
                return args.size() != 2 ? "Malformed constructor (requires key and value types)" : null;
            }
            return args.size() != 1 ? "Malformed constructor (requires 1 element type)" : null;
        }
        if (ctor.getSumType() != null) {
            var sum = ctor.getSumType();
            if (sum.getEnumDef() != null) {
                return sum.getEnumDef().getValueKeywordList().isEmpty()
                    ? "Malformed constructor (requires at least 1 variant)"
                    : null;
            }
            var branches = PsiTreeUtil.getChildrenOfTypeAsList(sum, SchemaType.class);
            if (isUnionSumType(sum)) {
                return branches.size() < 2 ? "Malformed constructor (requires at least 2 branches)" : null;
            }
            if (isOptionSumType(sum)) {
                return branches.size() != 1 ? "Malformed constructor (requires 1 inner type)" : null;
            }
            if (isEitherSumType(sum)) {
                return branches.size() != 2 ? "Malformed constructor (requires 2 branch types)" : null;
            }
        }
        return null;
    }

    private static @Nullable String buildMalformedInlineConstructorFacetsTable(@Nullable SchemaConstructor ctor) {
        String malformedOrigin = describeMalformedConstructorArityOrigin(ctor);
        if (malformedOrigin == null) {
            return null;
        }
        String violationColor = '#' + getViolationBadgeColorHex();
        var html = new StringBuilder();
        html.append("<b>Effective Facets &amp; Traits:</b><br/>");
        html.append("<table style=\"width: 100%; border-collapse: collapse; margin-top: 4px; margin-bottom: 6px; font-size: 0.9em;\">");
        html.append("<thead><tr style=\"border-bottom: 1px solid #").append(getBorderColorHex()).append("; text-align: left;\">");
        html.append("<th width=\"28%\" style=\"padding: 2px 4px;\">Facet Tag</th>");
        html.append("<th width=\"28%\" style=\"padding: 2px 4px;\">Effective Value</th>");
        html.append("<th width=\"24%\" style=\"padding: 2px 4px;\">Origin</th>");
        html.append("<th width=\"20%\" style=\"padding: 2px 4px;\">Status</th>");
        html.append("</tr></thead><tbody>");
        for (String tag : List.of(StvnVocabulary.FACET_KW_EQUATABLE, StvnVocabulary.FACET_KW_COMPARABLE)) {
            html.append("<tr>");
            html.append("<td style=\"padding: 2px 4px;\"><code>").append(tag).append("</code></td>");
            html.append("<td style=\"padding: 2px 4px;\"><code>\u2014</code></td>");
            html.append("<td style=\"padding: 2px 4px;\">").append(malformedOrigin).append("</td>");
            html.append("<td style=\"padding: 2px 4px;\"><b style=\"color: ").append(violationColor).append(";\">Invalid</b></td>");
            html.append("</tr>");
        }
        html.append("</tbody></table>");
        return html.toString();
    }

    // ============================================================================
    // ZONE RENDERERS: :type ROOT SCHEMA & :body PAYLOAD VALUE
    // ============================================================================

    /**
     * Renders Zone 1, Zone 2, and Zone 3 for Root Payload Schema in :type.
     */
    private @NotNull String renderRootPayloadSchemaCard(SchemaType rootSchema, TypeEntry typeEntry) {
        var sb = new StringBuilder();

        TypeDefinition typeDef = null;
        var kw = rootSchema.getTypeKeyword();
        if (kw != null) {
            typeDef = StvnTypeReference.resolveTypeDefinitionAtContext(kw, kw.getText().trim());
        }

        // Zone 1: Identity & Structural Trace
        sb.append("<div class='definition'>");
        sb.append("<b>Document Root Payload Schema:</b> <code>").append(StvnSchemaFormatter.formatSchema(rootSchema)).append("</code><br/>");
        if (typeDef != null && typeDef.getTypeKeyword() != null) {
            sb.append("<b>Type Alias:</b> ").append(typeDef.getTypeKeyword().getText()).append("<br/>");
        }
        sb.append("<b>Locus:</b> Document Root (<code>:type</code> clause)<br/>");
        var structuralTrace = extractRootStructuralTrace(rootSchema, 0, new HashSet<>());
        if (structuralTrace.size() > 1) {
            sb.append("<b>Structural Resolution Trace:</b><br/>");
            for (int i = 0; i < structuralTrace.size(); i++) {
                sb.append("&nbsp;&nbsp;").append(i > 0 ? "&rarr; " : "&bull; ").append("<code>").append(structuralTrace.get(i)).append("</code><br/>");
            }
        }

        var subset = typeDef != null ? StvnTypeResolver.resolveEnumSubset(typeDef) : null;
        if (subset != null && typeDef != null) {
            var lineage = formatDerivationLineage(typeDef, subset);
            if (lineage != null) {
                sb.append("<b>Derivation:</b> ").append(lineage).append("<br/>");
            }
            sb.append("<b>Variant Count:</b> ").append(subset.allowedVariants().size()).append("<br/>");
        }
        sb.append("</div><hr/>");

        // Zone 2: Effective Semantic Contract
        sb.append("<div class='content'>");
        sb.append("<b>Governing Payload Contract:</b><br/>");
        StvnSchema rootIr = typeDef != null
            ? StvnTypeResolver.resolveNominalIrSchema(typeDef)
            : StvnTypeResolver.resolveIrSchema(rootSchema);
        var unwrappedRootIr = unwrapPoisonedSchema(rootIr);
        String rootCleanBase = unwrappedRootIr != null
            ? StvnSchemaFormatter.formatCleanIrSchema(unwrappedRootIr)
            : StvnSchemaFormatter.formatCleanSchema(rootSchema);
        if (unwrappedRootIr instanceof StvnSchema.FloatSchema
                || StvnVocabulary.TYPE_FLOAT.equals(rootCleanBase)) {
            sb.append(formatFloatActiveRepresentationHtml(rootSchema, typeDef, rootIr))
              .append(formatFloatThreeModeGuidanceHtml());
        }
        if (typeDef != null) {
            var facetsTable = buildEffectiveFacetsTable(typeDef);
            if (facetsTable != null) {
                sb.append(facetsTable).append("<br/>");
            }
            var underlying = subset != null
                ? StvnSchemaFormatter.formatEnumVariants(subset.allowedVariants())
                : (typeDef.getSchemaType() != null ? StvnSchemaFormatter.formatSchema(typeDef.getSchemaType()) : "Unknown");
            sb.append("<b>Underlying Structure:</b> ").append(underlying).append("<br/>");
        } else {
            var metaMap = rootSchema.getMetadataMap();
            var minSize = BigInteger.ZERO;
            var maxSize = StvnVocabulary.DEFAULT_MAX_SIZE;
            if (metaMap != null) {
                for (var entry : metaMap.getMetadataEntryList()) {
                    var txt = entry.getText().trim();
                    if (hasExactFacetTag(txt, StvnVocabulary.FACET_KW_MIN_SIZE)) {
                        var parts = txt.split("\\s+", 2);
                        if (parts.length >= 2) {
                            var parsed = resolveFacetBigIntegerInContext(entry, parts[1].trim());
                            if (parsed != null) minSize = parsed;
                        }
                    } else if (hasExactFacetTag(txt, StvnVocabulary.FACET_KW_MAX_SIZE)) {
                        var parts = txt.split("\\s+", 2);
                        if (parts.length >= 2) {
                            var parsed = resolveFacetBigIntegerInContext(entry, parts[1].trim());
                            if (parsed != null) maxSize = parsed;
                        }
                    }
                }
            }
            sb.append("<b>Payload Sizing:</b> Capacity bounds <code>[#minSize ").append(minSize)
              .append(", #maxSize ").append(maxSize).append("]</code><br/>");
            var rootCtor = rootSchema.getSchemaConstructor();
            if (rootCtor != null && rootCtor.getCollectionType() != null) {
                var inlineViolationHtml = buildInlineCollectionContractHtml(rootCtor.getCollectionType(), rootCtor);
                if (inlineViolationHtml != null) {
                    sb.append("<br/>").append(inlineViolationHtml);
                }
            }
        }
        sb.append("</div><hr/>");

        // Zone 3: Authoring Capabilities & Context
        sb.append("<div class='content'>");
        sb.append("<b>Document Payload Authoring Rules:</b><br/>");
        sb.append("&bull; Body clause (<code>:body</code>) must supply root payload matching this schema.<br/>");
        sb.append("&bull; Collections enforce delimiter matching: <code>[ ... ]</code> for sequences and sets, <code>{ ... }</code> for maps.<br/>");
        BigInteger rootEffectiveMinSize = resolveEffectiveCollectionMinSize(rootSchema, rootIr);
        if (rootEffectiveMinSize.compareTo(BigInteger.ONE) < 0) {
            boolean isMapRoot = rootIr instanceof StvnSchema.MapSchema
                || resolveTerminalCollectionKeyword(rootSchema, StvnVocabulary.TYPE_MAP);
            boolean isSeqOrSetRoot = rootIr instanceof StvnSchema.SeqSchema
                || rootIr instanceof StvnSchema.SetSchema
                || resolveTerminalCollectionKeyword(rootSchema, StvnVocabulary.TYPE_SEQ)
                || resolveTerminalCollectionKeyword(rootSchema, StvnVocabulary.TYPE_SET);
            if (isMapRoot) {
                sb.append("&bull; Empty payload representation: <code>{}</code>.");
            } else if (isSeqOrSetRoot || rootIr == null) {
                sb.append("&bull; Empty payload representation: <code>[]</code>.");
            }
        }
        sb.append("</div>");
        return sb.toString();
    }

    /**
     * Renders Zone 1, Zone 2, and Zone 3 for a Payload Value in :body.
     */
    private @NotNull String renderPayloadValueCard(Value value, @Nullable PsiElement originalElement) {
        var sb = new StringBuilder();
        var ungroundedContainer = findEnclosingUngroundedContainerValue(value);
        if (ungroundedContainer != null) {
            value = ungroundedContainer;
        }
        var info = StvnTypeResolver.resolveBaseTypeInfo(value);
        var resolvedType = StvnTypeResolver.resolveValueType(value);
        if ((info == null || info.getSchema() == null)
                && value.getParent() instanceof ExplicitUnionValue pUnion
                && pUnion.getParent() instanceof Value outerUnionVal) {
            var outerInfo = StvnTypeResolver.resolveBaseTypeInfo(outerUnionVal);
            if (outerInfo != null && outerInfo.getSchema() != null) {
                info = outerInfo;
                if (resolvedType == null) {
                    resolvedType = StvnTypeResolver.resolveValueType(outerUnionVal);
                }
            }
        }
        var schemaType = info != null ? info.getSchema() : null;
        var displayType = resolvedType != null ? resolvedType : (info != null ? info.getLabel() : "Unknown");
        Value slotRootVal = findEnclosingSlotRootValue(value);
        var rootSlotInfo = StvnTypeResolver.resolveBaseTypeInfo(slotRootVal);
        SchemaType rootSlotSchema = (rootSlotInfo != null && rootSlotInfo.getSchema() != null)
            ? rootSlotInfo.getSchema()
            : schemaType;
        WrapperSpineValidationResult wrapperValidation = validateExplicitWrapperSpine(slotRootVal, rootSlotSchema);
        if (slotRootVal != value && schemaType != null && isCoproductSumSchemaType(schemaType)) {
            String rootTrajectory = StvnTypeResolver.resolveValueType(slotRootVal);
            if (rootTrajectory != null && !rootTrajectory.isBlank()) {
                displayType = rootTrajectory;
            }
        }
        if (wrapperValidation.invalid() && wrapperValidation.failingTargetSchema() != null) {
            displayType = StvnSchemaFormatter.formatSchema(wrapperValidation.failingTargetSchema());
        }

        // Resolve union variant context if value resides in or is an ExplicitUnionValue
        var unionContext = wrapperValidation.invalid() ? null : resolveUnionVariantHoverContext(value, originalElement);
        String hoverSlotTrajectory = wrapperValidation.invalid() ? null : StvnTypeResolver.formatHoverSlotTrajectory(slotRootVal);
        var governingSchema = (unionContext != null)
            ? unionContext.governingSchema()
            : (hoverSlotTrajectory != null ? hoverSlotTrajectory : displayType);
        if (unionContext == null
                && !wrapperValidation.invalid()
                && (schemaType == null || !isCoproductSumSchemaType(schemaType))
                && !governingSchema.startsWith("{")) {
            MetadataMap inlineMeta = resolveInlineSchemaMetadataMap(value, schemaType);
            if (inlineMeta != null) {
                String formattedMeta = StvnSchemaFormatter.formatSchema(inlineMeta);
                if (!formattedMeta.isEmpty()) {
                    governingSchema = formattedMeta + " " + governingSchema;
                }
            }
        }
        var targetSchemaForCompliance = (unionContext != null && unionContext.branchSchema() != null)
            ? unionContext.branchSchema()
            : schemaType;
        var targetValueForCompliance = (unionContext != null && unionContext.payloadValue() != null)
            ? unionContext.payloadValue()
            : value;
        if (wrapperValidation.invalid() && wrapperValidation.failingWrapperValue() != null) {
            targetValueForCompliance = wrapperValidation.failingWrapperValue();
            if (wrapperValidation.failingTargetSchema() != null) {
                targetSchemaForCompliance = wrapperValidation.failingTargetSchema();
                governingSchema = StvnSchemaFormatter.formatSchema(wrapperValidation.failingTargetSchema());
            }
        } else if (unionContext == null
                && targetSchemaForCompliance != null
                && isCoproductSumSchemaType(targetSchemaForCompliance)
                && !isGoverningSchemaUngrounded(targetValueForCompliance, targetSchemaForCompliance)
                && !isGoverningSchemaDegraded(targetValueForCompliance, targetSchemaForCompliance)) {
            Value unwrappedLeafVal = unwrapExplicitWrapperValue(targetValueForCompliance);
            String headToken = unwrappedLeafVal.getText().trim().split("\\s+")[0];
            if (!StvnVocabulary.VAL_NONE.equals(headToken) && !StvnVocabulary.VAL_NONE_SHORT.equals(headToken)) {
                SchemaType unwrappedLeafSchema = StvnTypeResolver.resolveTerminalPayloadSchema(slotRootVal, unwrappedLeafVal);
                if (unwrappedLeafSchema != null) {
                    targetSchemaForCompliance = unwrappedLeafSchema;
                    targetValueForCompliance = unwrappedLeafVal;
                }
            } else {
                SchemaType optionTargetSchema = unwrapImplicitRightEitherSchemasToOption(targetSchemaForCompliance);
                if (optionTargetSchema != null) {
                    targetSchemaForCompliance = optionTargetSchema;
                }
                targetValueForCompliance = unwrappedLeafVal;
            }
        }

        Value enclosingIllegalTuple = null;
        if (isScalarSlotArityOneTuple(value)) {
            enclosingIllegalTuple = value;
        } else if (value.getParent() instanceof org.stvnadore.psi.TupleLiteral tl
                && tl.getValueList().size() == 1
                && tl.getParent() != null
                && tl.getParent().getParent() instanceof Value outerTuple
                && isScalarSlotArityOneTuple(outerTuple)) {
            enclosingIllegalTuple = outerTuple;
        }
        if (enclosingIllegalTuple != null) {
            targetValueForCompliance = enclosingIllegalTuple;
            if (enclosingIllegalTuple.getParent() instanceof org.stvnadore.psi.ExplicitOptionValue optVal
                    && optVal.getParent() instanceof Value optOuterVal) {
                var optInfo = StvnTypeResolver.resolveBaseTypeInfo(optOuterVal);
                if (optInfo != null && optInfo.getSchema() != null && optInfo.getSchema().getTypeKeyword() != null) {
                    var optAlias = optInfo.getSchema().getTypeKeyword().getText().trim();
                    var innerSchemaLabel = (schemaType != null)
                        ? StvnSchemaFormatter.formatSchema(schemaType)
                        : displayType;
                    governingSchema = optAlias + " (" + innerSchemaLabel + ")";
                }
            }
        }

        // Zone 1: Identity & Structural Trace
        var enclosingConstDef = PsiTreeUtil.getParentOfType(value, ConstantDefinition.class);
        sb.append("<div class='definition'>");
        sb.append(enclosingConstDef != null ? "<b>Constant Value:</b> " : "<b>Payload Value:</b> ")
          .append(StvnStringEscapeHoverSupport.formatCodeSpanHtml(value.getText())).append("<br/>");
        sb.append("<nobr><b>Value Type:</b> ").append(displayType).append("</nobr><br/>");
        sb.append("<b>Expression:</b> ")
          .append(StvnStringEscapeHoverSupport.formatPlainOrDefinitionHtml(value.getText())).append("<br/>");
        if (enclosingConstDef != null) {
            sb.append("<b>Locus:</b> Constant Definition (<code>").append(StvnVocabulary.KEYWORD_DEFS).append("</code> clause)<br/>");
        } else {
            sb.append("<b>Locus:</b> Document Payload Body (<code>").append(StvnVocabulary.KEYWORD_BODY).append("</code> clause)<br/>");
        }
        sb.append("<nobr><b>Governing Schema:</b> <code>").append(governingSchema).append("</code></nobr>");
        if (enclosingConstDef != null) {
            boolean useLongForm = StvnTypeResolver.useLongFormSumTypes(enclosingConstDef.getProject());
            String sumSpineRows = StvnConstantSumSpineRenderer.renderConstantSumSpineRows(enclosingConstDef, useLongForm);
            if (sumSpineRows != null) {
                sb.append(sumSpineRows);
            }
        }
        sb.append("<br/></div><hr/>");

        // Zone 2: Effective Semantic Contract (Dynamic Constraint Evaluation)
        sb.append("<div class='content'>");
        Integer hoveredOffset = originalElement != null ? originalElement.getUserData(HOVER_TARGET_OFFSET_KEY) : null;
        var compliance = evaluateValueCompliance(targetValueForCompliance, targetSchemaForCompliance, hoveredOffset);
        String badgeColor = ("Satisfied (Precision Loss)".equals(compliance.statusLabel())
                || "Suspended (Degraded Schema)".equals(compliance.statusLabel())
                || "Suspended (Ungrounded Schema)".equals(compliance.statusLabel())
                || "Suspended (Document Errors)".equals(compliance.statusLabel()))
            ? getWarningBadgeColorHex()
            : (compliance.isSatisfied() ? getSatisfiedBadgeColorHex() : getViolationBadgeColorHex());
        String badgeText = compliance.statusLabel();
        sb.append("<b>Compliance Status:</b> <b style=\"color: #").append(badgeColor).append(";\">").append(badgeText).append("</b>");
        appendComplianceExplanationHtml(sb, compliance.detailExplanation(), true);

        var temporalDoc = wrapperValidation.invalid()
            ? null
            : buildTemporalValueHoverDoc(targetValueForCompliance, targetSchemaForCompliance);
        if (temporalDoc != null) {
            sb.append(temporalDoc);
        }
        boolean targetSchemaSuspended = targetSchemaForCompliance != null
            && (isGoverningSchemaUngrounded(targetValueForCompliance, targetSchemaForCompliance)
                || isGoverningSchemaDegraded(targetValueForCompliance, targetSchemaForCompliance));
        if (!"Suspended (Ungrounded Schema)".equals(compliance.statusLabel())
                && !"Suspended (Degraded Schema)".equals(compliance.statusLabel())
                && !"Suspended (Document Errors)".equals(compliance.statusLabel())
                && !wrapperValidation.invalid()
                && !targetSchemaSuspended
                && !hasPass1LexicalStringFailure(targetValueForCompliance)
                && findEnclosingDegradedBodyAncestor(targetValueForCompliance) == null) {
            StvnSchema rawLeafIrSchema = targetSchemaForCompliance != null
                ? resolveRawLeafIrSchemaForCompliance(targetValueForCompliance, targetSchemaForCompliance)
                : null;
            String exemplar = StvnExemplarValueGenerator.generateHoverExemplar(targetSchemaForCompliance, rawLeafIrSchema);
            if (exemplar != null && !exemplar.isBlank()) {
                sb.append("<b>Exemplar Value:</b> ")
                  .append(StvnStringEscapeHoverSupport.formatCodeSpanHtml(exemplar))
                  .append("<br/>");
            }
        }
        sb.append("</div><hr/>");

        // Zone 3: Authoring Capabilities & Context
        sb.append("<div class='content'>");
        sb.append("<b>Valid Lexical &amp; Syntax Forms:</b><br/>");
        for (var form : compliance.validLexicalForms()) {
            sb.append("&bull; ").append(form).append("<br/>");
        }
        sb.append("</div>");
        return sb.toString();
    }

    // ============================================================================
    // COMPLETE HELPER IMPLEMENTATIONS
    // ============================================================================

    /**
     * Evaluates a payload value against governing schema constraints, computing compliance status,
     * explanation text, and valid alternative lexical representations.
     */
    private static @NotNull StvnValueComplianceResult evaluateValueCompliance(Value value, @Nullable SchemaType schemaType) {
        return evaluateValueCompliance(value, schemaType, null);
    }

    private static @NotNull StvnValueComplianceResult evaluateValueCompliance(
            Value value,
            @Nullable SchemaType schemaType,
            @Nullable Integer hoveredOffset
    ) {
        var rawResult = evaluateValueComplianceInternal(value, schemaType, hoveredOffset);
        if ("Suspended (Ungrounded Schema)".equals(rawResult.statusLabel())
                || "Suspended (Degraded Schema)".equals(rawResult.statusLabel())) {
            boolean lexicallyCorruptString = value.getStringLiteral() != null
                && StvnPsiLiteralEvaluator.decodeStringLiteral(value.getStringLiteral().getText(), false).isEmpty();
            List<String> containedHtmlErrors = !isContainerLiteral(value)
                ? collectContainedCompilerErrorHtmlItems(value, hoveredOffset)
                : List.of();
            if (!lexicallyCorruptString && containedHtmlErrors.isEmpty()) {
                return rawResult;
            }
            String explanation = !containedHtmlErrors.isEmpty()
                ? formatMultiViolationMessagesHtml(containedHtmlErrors)
                : appendCoreCodeSuffixHtml(
                    "Malformed string literal: " + escapeHtmlBody(value.getText().trim()),
                    "E002",
                    "STVN_SYNTAX_ERROR"
                );
            return new StvnValueComplianceResult(
                false,
                "Violated",
                explanation,
                rawResult.evaluatedConstraints(),
                rawResult.validLexicalForms()
            );
        }
        if (rawResult.isSatisfied()) {
            var file = value.getContainingFile();
            var range = value.getTextRange();
            if (file != null && range != null) {
                var snapshot = StvnCompiledDocumentCache.getSnapshot(file);
                String activeNormalizedPath = snapshot.normalizedDocPath();
                boolean isContainer = isContainerLiteral(value);
                Value slotRootVal = findEnclosingSlotRootValue(value);
                List<String> focusedFirst = new ArrayList<>();
                Set<String> matchedMessages = new LinkedHashSet<>();
                for (var diag : snapshot.diagnostics()) {
                    if (diag.severity() != StvnDiagnostic.DiagnosticSeverity.ERROR) {
                        continue;
                    }
                    if (!isDiagnosticForActiveFile(file, diag, activeNormalizedPath)) {
                        continue;
                    }
                    String diagCode = diag.errorCode().orElse("");
                    boolean exactSpanMatch = diag.startOffset() == range.getStartOffset()
                        && diag.endOffset() == range.getEndOffset();
                    boolean scalarContainedMatch = !isContainer
                        && diag.startOffset() >= range.getStartOffset()
                        && diag.endOffset() <= range.getEndOffset()
                        && diag.endOffset() > diag.startOffset();
                    boolean wrapperSpineTagMatch = matchesWrapperTagSpanAlongSpine(
                        slotRootVal,
                        value,
                        diag.startOffset(),
                        diag.endOffset()
                    );
                    boolean containerSliceMatch = isContainer
                        && diag.startOffset() >= range.getStartOffset()
                        && diag.endOffset() <= range.getEndOffset()
                        && (isExcessSliceDiagnostic(diagCode)
                            || isContainerLevelDiagnostic(diagCode)
                            || diag.message().contains("Malformed map entry"))
                        && resolveOwningContainerValue(file, diag.startOffset()) == value;
                    if (exactSpanMatch || scalarContainedMatch || wrapperSpineTagMatch || containerSliceMatch) {
                        String escaped = escapeHtmlBody(StvnDiagnosticFormatter.formatCore(diag));
                        if (hoveredOffset != null
                                && scalarContainedMatch
                                && hoveredOffset >= diag.startOffset()
                                && hoveredOffset < diag.endOffset()
                                && focusedFirst.isEmpty()) {
                            focusedFirst.add("<b>" + escaped + "</b>");
                        } else {
                            matchedMessages.add(escaped);
                        }
                        if (isContainer) {
                            break;
                        }
                    }
                }
                List<String> combined = new ArrayList<>(focusedFirst.size() + matchedMessages.size());
                combined.addAll(focusedFirst);
                combined.addAll(matchedMessages);
                if (!combined.isEmpty()) {
                    rawResult = new StvnValueComplianceResult(
                        false,
                        "Violated",
                        formatMultiViolationMessagesHtml(combined),
                        rawResult.evaluatedConstraints(),
                        rawResult.validLexicalForms()
                    );
                }
            }
        }
        if (rawResult.isSatisfied() && isBodyPass3Suspended(value)) {
            return new StvnValueComplianceResult(
                true,
                "Suspended (Document Errors)",
                "Payload compliance evaluation is suspended because document header or <code>"
                    + StvnVocabulary.KEYWORD_DEFS + "</code> contains errors.",
                rawResult.evaluatedConstraints(),
                rawResult.validLexicalForms()
            );
        }
        return rawResult;
    }

    private record WrapperSpineValidationResult(
        boolean invalid,
        @Nullable Value failingWrapperValue,
        @Nullable SchemaType failingTargetSchema,
        @Nullable String message
    ) {
        static WrapperSpineValidationResult valid() {
            return new WrapperSpineValidationResult(false, null, null, null);
        }
    }

    private static WrapperSpineValidationResult validateExplicitWrapperSpine(
        Value slotRootVal,
        @Nullable SchemaType rootSlotSchema
    ) {
        if (rootSlotSchema == null) {
            return WrapperSpineValidationResult.valid();
        }
        Value currVal = slotRootVal;
        SchemaType currSchema = rootSlotSchema;
        for (int depth = 0; depth < 16 && currVal != null && currSchema != null; depth++) {
            if (isGoverningSchemaUngrounded(currVal, currSchema)
                    || isGoverningSchemaDegraded(currVal, currSchema)) {
                return WrapperSpineValidationResult.valid();
            }
            boolean hasExplicitWrapper = currVal.getExplicitUnionValue() != null
                || currVal.getExplicitEitherValue() != null
                || currVal.getExplicitOptionValue() != null;
            if (!hasExplicitWrapper) {
                return WrapperSpineValidationResult.valid();
            }
            SchemaType target = unwrapMultiHopNominalSchema(currSchema);
            if (target == null) {
                target = currSchema;
            }
            var ctor = target.getSchemaConstructor();
            var sum = ctor != null ? ctor.getSumType() : null;

            if (currVal.getExplicitUnionValue() != null) {
                var unionVal = currVal.getExplicitUnionValue();
                var tagChild = unionVal.getFirstChild();
                String tagText = tagChild != null ? tagChild.getText().trim() : "";
                if (sum == null || !isUnionSumType(sum)) {
                    if (sum != null && isOptionSumType(sum)) {
                        var branches = PsiTreeUtil.getChildrenOfTypeAsList(sum, SchemaType.class);
                        if (!branches.isEmpty()) {
                            currSchema = branches.get(0);
                            continue;
                        }
                    }
                    if (sum != null && isEitherSumType(sum)) {
                        var branches = PsiTreeUtil.getChildrenOfTypeAsList(sum, SchemaType.class);
                        if (branches.size() >= 2) {
                            currSchema = branches.get(1);
                            continue;
                        }
                    }
                    return new WrapperSpineValidationResult(
                        true,
                        currVal,
                        currSchema,
                        StvnDiagnosticFormatter.formatCore(
                            "Explicit union tag '" + tagText + "' cannot be applied to schema '"
                                + StvnSchemaFormatter.formatSchema(currSchema) + "'",
                            "E028",
                            DiagnosticBag.ERR_TYPE_MISMATCH
                        )
                    );
                }
                var branches = PsiTreeUtil.getChildrenOfTypeAsList(sum, SchemaType.class);
                if (branches.isEmpty()) {
                    return new WrapperSpineValidationResult(
                        true,
                        currVal,
                        currSchema,
                        StvnDiagnosticFormatter.formatCore(
                            "Malformed " + StvnVocabulary.TYPE_UNION + " schema requires at least 2 branch types",
                            "E010",
                            DiagnosticBag.ERR_MALFORMED_SCHEMA
                        )
                    );
                }
                var idxOpt = StvnPsiLiteralEvaluator.resolveZeroBasedUnionBranchIndex(tagText, branches.size());
                if (idxOpt.isEmpty()) {
                    String numPart = tagText.startsWith(StvnVocabulary.SIGIL_VALUE) ? tagText.substring(1) : tagText;
                    BigInteger parsedIdx = StvnPsiLiteralEvaluator.parseBigInteger(numPart).orElse(null);
                    String errMsg = (parsedIdx != null && parsedIdx.signum() <= 0)
                        ? StvnDiagnosticFormatter.formatCore(
                            "Union variant tag '" + tagText + "' must be >= 1",
                            "E002",
                            "STVN_SYNTAX_ERROR"
                        )
                        : StvnDiagnosticFormatter.formatCore(
                            "Union variant tag '" + tagText + "' exceeds branch count (" + branches.size() + ")",
                            "E028",
                            DiagnosticBag.ERR_UNION_BRANCH_OVERFLOW
                        );
                    return new WrapperSpineValidationResult(true, currVal, currSchema, errMsg);
                }
                if (unionVal.getValue() == null) {
                    return new WrapperSpineValidationResult(
                        true,
                        currVal,
                        currSchema,
                        StvnDiagnosticFormatter.formatCore(
                            "Explicit union tag '" + tagText + "' requires a branch value",
                            "E002",
                            "STVN_SYNTAX_ERROR"
                        )
                    );
                }
                currVal = unionVal.getValue();
                currSchema = branches.get(idxOpt.getAsInt());
                continue;
            }

            if (currVal.getExplicitEitherValue() != null) {
                var eitherVal = currVal.getExplicitEitherValue();
                var tagChild = eitherVal.getFirstChild();
                String tagText = tagChild != null ? tagChild.getText().trim() : "";
                if (sum == null || !isEitherSumType(sum)) {
                    if (sum != null && isOptionSumType(sum)) {
                        var branches = PsiTreeUtil.getChildrenOfTypeAsList(sum, SchemaType.class);
                        if (!branches.isEmpty()) {
                            currSchema = branches.get(0);
                            continue;
                        }
                    }
                    return new WrapperSpineValidationResult(
                        true,
                        currVal,
                        currSchema,
                        StvnDiagnosticFormatter.formatCore(
                            "Explicit " + StvnVocabulary.TYPE_EITHER + " tag '" + tagText
                                + "' cannot be applied to schema '" + StvnSchemaFormatter.formatSchema(currSchema) + "'",
                            "E028",
                            DiagnosticBag.ERR_TYPE_MISMATCH
                        )
                    );
                }
                var branches = PsiTreeUtil.getChildrenOfTypeAsList(sum, SchemaType.class);
                if (branches.size() < 2) {
                    return new WrapperSpineValidationResult(
                        true,
                        currVal,
                        currSchema,
                        StvnDiagnosticFormatter.formatCore(
                            "Malformed " + StvnVocabulary.TYPE_EITHER + " schema lacks 2 branch types",
                            "E010",
                            DiagnosticBag.ERR_MALFORMED_SCHEMA
                        )
                    );
                }
                if (eitherVal.getValue() == null) {
                    return new WrapperSpineValidationResult(
                        true,
                        currVal,
                        currSchema,
                        StvnDiagnosticFormatter.formatCore(
                            "Explicit " + StvnVocabulary.TYPE_EITHER + " tag '" + tagText + "' requires a branch value",
                            "E002",
                            "STVN_SYNTAX_ERROR"
                        )
                    );
                }
                boolean isLeft = eitherVal.getLeftLiteral() != null || eitherVal.getLeftShortLiteral() != null;
                currVal = eitherVal.getValue();
                currSchema = isLeft ? branches.get(0) : branches.get(1);
                continue;
            }

            if (currVal.getExplicitOptionValue() != null) {
                var optVal = currVal.getExplicitOptionValue();
                var tagChild = optVal.getFirstChild();
                String tagText = tagChild != null ? tagChild.getText().trim() : "";
                if (sum == null || !isOptionSumType(sum)) {
                    if (sum != null && isEitherSumType(sum)) {
                        var branches = PsiTreeUtil.getChildrenOfTypeAsList(sum, SchemaType.class);
                        if (branches.size() >= 2) {
                            currSchema = branches.get(1);
                            continue;
                        }
                    }
                    if (sum != null && isUnionSumType(sum)) {
                        var branches = PsiTreeUtil.getChildrenOfTypeAsList(sum, SchemaType.class);
                        SchemaType uniqueMatch = null;
                        int matchCount = 0;
                        for (var b : branches) {
                            if (StvnTypeResolver.matchesSchemaPattern(currVal, b)) {
                                uniqueMatch = b;
                                matchCount++;
                            }
                        }
                        if (matchCount == 1 && uniqueMatch != null) {
                            currSchema = uniqueMatch;
                            continue;
                        }
                    }
                    return new WrapperSpineValidationResult(
                        true,
                        currVal,
                        currSchema,
                        StvnDiagnosticFormatter.formatCore(
                            "Explicit " + StvnVocabulary.TYPE_OPTION + " tag '" + tagText
                                + "' cannot be applied to schema '" + StvnSchemaFormatter.formatSchema(currSchema) + "'",
                            "E028",
                            DiagnosticBag.ERR_TYPE_MISMATCH
                        )
                    );
                }
                var branches = PsiTreeUtil.getChildrenOfTypeAsList(sum, SchemaType.class);
                boolean isNoneTag = optVal.getNoneLiteral() != null || optVal.getNoneShortLiteral() != null;
                if (isNoneTag || branches.isEmpty()) {
                    return WrapperSpineValidationResult.valid();
                }
                if (optVal.getValue() == null) {
                    return new WrapperSpineValidationResult(
                        true,
                        currVal,
                        currSchema,
                        StvnDiagnosticFormatter.formatCore(
                            "Explicit " + StvnVocabulary.TYPE_OPTION + " tag '" + tagText + "' requires an inner value",
                            "E002",
                            "STVN_SYNTAX_ERROR"
                        )
                    );
                }
                currVal = optVal.getValue();
                currSchema = branches.get(0);
            }
        }
        return WrapperSpineValidationResult.valid();
    }

    private static boolean isCoproductSumIrOrPsiSchema(@Nullable StvnSchema irSchema, SchemaType schemaType) {
        if (irSchema instanceof StvnSchema.UnionSchema
                || irSchema instanceof StvnSchema.EitherSchema
                || irSchema instanceof StvnSchema.OptionSchema) {
            return true;
        }
        return isCoproductSumSchemaType(schemaType);
    }

    private static boolean isExcessSliceDiagnostic(String code) {
        return DiagnosticBag.ERR_TUPLE_ARITY_MISMATCH.equals(code)
            || DiagnosticBag.ERR_CAPACITY_OVERFLOW.equals(code)
            || DiagnosticBag.ERR_COLLECTION_EMPTY_VIOLATION.equals(code);
    }

    private static boolean isContainerLevelDiagnostic(String code) {
        return DiagnosticBag.ERR_DUPLICATE_SET_ELEMENT.equals(code)
            || DiagnosticBag.ERR_DUPLICATE_MAP_KEY.equals(code)
            || DiagnosticBag.ERR_DUPLICATE_INVERTED_MAP_VALUE.equals(code);
    }

    private static @Nullable Value resolveOwningContainerValue(PsiFile file, int startOffset) {
        var leaf = file.findElementAt(startOffset);
        if (leaf == null) {
            return null;
        }
        var elemVal = PsiTreeUtil.getParentOfType(leaf, Value.class, false);
        if (elemVal == null) {
            return null;
        }
        var parentVal = PsiTreeUtil.getParentOfType(elemVal, Value.class, true);
        if (parentVal != null
                && (parentVal.getParent() instanceof MapLiteral
                    || parentVal.getParent() instanceof org.stvnadore.psi.MapEntry)) {
            return PsiTreeUtil.getParentOfType(parentVal, Value.class, true);
        }
        return parentVal;
    }

    private static boolean isGoverningSchemaDegraded(Value value, SchemaType schemaType) {
        return StvnTypeResolver.isDegradedOrUngroundedSchema(value.getContainingFile(), schemaType);
    }

    private static boolean isGoverningSchemaUngrounded(Value value, @Nullable SchemaType schemaType) {
        if (schemaType == null || schemaType.getTypeKeyword() == null) {
            return false;
        }
        var typeKw = schemaType.getTypeKeyword();
        var resolvedTarget = org.stvnadore.plugin.psi.StvnPsiUtils.resolveTargetTypeDefinition(
            new StvnTypeReference(typeKw).resolve()
        );
        if (resolvedTarget != null) {
            var nominalIr = StvnTypeResolver.resolveNominalIrSchema(resolvedTarget);
            return nominalIr instanceof StvnSchema.PoisonedSchema poisoned && poisoned.isUngrounded();
        }
        var file = schemaType.getContainingFile() != null ? schemaType.getContainingFile() : value.getContainingFile();
        if (file == null) {
            return false;
        }
        var aliasText = typeKw.getText().trim();
        var ir = StvnTypeResolver.resolveIrSchemaAtContext(typeKw, aliasText);
        return ir instanceof StvnSchema.PoisonedSchema poisoned && poisoned.isUngrounded();
    }

    private @Nullable String extractReservedLhsTargetKeyword(@Nullable TypeDefinition typeDef) {
        if (typeDef == null || typeDef.getTypeDefTarget() == null) {
            return null;
        }
        var target = typeDef.getTypeDefTarget();
        var rawText = target.getText().trim();
        if (rawText.isEmpty()) {
            return null;
        }
        if (target.getReservedKeyword() != null
                || target.getAtomicType() != null
                || StvnTypeResolver.isReservedFundamentalType(rawText)) {
            return rawText;
        }
        if (typeDef.getContainingFile() != null
                && typeDef.getContainingFile().getName().contains("prelude")
                && getBuiltInSpecificationDoc(rawText) != null) {
            return rawText;
        }
        return null;
    }

    private static @Nullable Value findEnclosingUngroundedContainerValue(@Nullable Value start) {
        boolean startUnresolved = start != null && StvnTypeResolver.resolveBaseTypeInfo(start) == null;
        Value curr = start;
        while (curr != null) {
            var info = StvnTypeResolver.resolveBaseTypeInfo(curr);
            if (info != null && info.getSchema() != null
                    && (isGoverningSchemaUngrounded(curr, info.getSchema())
                        || (startUnresolved && isGoverningSchemaDegraded(curr, info.getSchema())))) {
                return curr;
            }
            curr = PsiTreeUtil.getParentOfType(curr, Value.class, true);
        }
        return null;
    }

    private static @Nullable Value findEnclosingDegradedBodyAncestor(@Nullable Value start) {
        if (start == null || PsiTreeUtil.getParentOfType(start, BodyEntry.class) == null) {
            return null;
        }
        Value curr = PsiTreeUtil.getParentOfType(start, Value.class, true);
        while (curr != null && PsiTreeUtil.getParentOfType(curr, BodyEntry.class) != null) {
            var info = StvnTypeResolver.resolveBaseTypeInfo(curr);
            if (info != null && info.getSchema() != null && isGoverningSchemaDegraded(curr, info.getSchema())) {
                return curr;
            }
            curr = PsiTreeUtil.getParentOfType(curr, Value.class, true);
        }
        return null;
    }

    private static @Nullable Value resolveDegradedEnclosingBodyContainerForWhitespace(@Nullable PsiElement element) {
        if (!(element instanceof com.intellij.psi.PsiWhiteSpace)) {
            return null;
        }
        Value bodyVal = PsiTreeUtil.getParentOfType(element, Value.class, false);
        if (bodyVal == null
                || PsiTreeUtil.getParentOfType(bodyVal, BodyEntry.class) == null
                || StvnMetaTemplateUtil.isInSecondaryRootSection(bodyVal)) {
            return null;
        }
        Value ungroundedContainer = findEnclosingUngroundedContainerValue(bodyVal);
        if (ungroundedContainer != null) {
            return ungroundedContainer;
        }
        var info = StvnTypeResolver.resolveBaseTypeInfo(bodyVal);
        if (info != null && info.getSchema() != null && isGoverningSchemaDegraded(bodyVal, info.getSchema())) {
            return bodyVal;
        }
        Value degradedAncestor = findEnclosingDegradedBodyAncestor(bodyVal);
        if (degradedAncestor != null) {
            return degradedAncestor;
        }
        return null;
    }

    private static @Nullable Value resolveDegradedOrUngroundedBodyValue(@Nullable PsiElement anchor) {
        if (anchor == null) {
            return null;
        }
        var bodyVal = PsiTreeUtil.getParentOfType(anchor, Value.class, false);
        if (bodyVal == null || PsiTreeUtil.getParentOfType(bodyVal, BodyEntry.class) == null) {
            return null;
        }
        var ungroundedContainer = findEnclosingUngroundedContainerValue(bodyVal);
        if (ungroundedContainer != null) {
            return ungroundedContainer;
        }
        var info = StvnTypeResolver.resolveBaseTypeInfo(bodyVal);
        if (info != null && info.getSchema() != null && isGoverningSchemaDegraded(bodyVal, info.getSchema())) {
            return bodyVal;
        }
        if (findEnclosingDegradedBodyAncestor(bodyVal) != null) {
            return bodyVal;
        }
        return null;
    }

    private static @NotNull StvnValueComplianceResult evaluateValueComplianceInternal(Value value, @Nullable SchemaType schemaType) {
        return evaluateValueComplianceInternal(value, schemaType, null);
    }

    private static @NotNull StvnValueComplianceResult evaluateValueComplianceInternal(
            Value value,
            @Nullable SchemaType schemaType,
            @Nullable Integer hoveredOffset
    ) {
        if (schemaType == null) {
            return new StvnValueComplianceResult(true, "Unchecked", "No governing schema identified", Collections.emptyMap(), Collections.emptyList());
        }

        var baseType = resolveBaseTypeString(schemaType, new HashSet<>());
        if (baseType == null || isGoverningSchemaUngrounded(value, schemaType)) {
            if (isGoverningSchemaDegraded(value, schemaType)) {
                String schemaLabel = schemaType.getText().trim();
                return new StvnValueComplianceResult(
                    true,
                    "Suspended (Ungrounded Schema)",
                    "\u26A0 Suspended (governing schema is ungrounded \u2014 payload evaluation skipped): "
                        + "Payload compliance evaluation is suspended because governing type <code>"
                        + escapeHtmlBody(schemaLabel)
                        + "</code> does not resolve to a base type in <code>"
                        + StvnVocabulary.KEYWORD_DEFS
                        + "</code> (circular or unresolved lineage).",
                    Collections.emptyMap(),
                    List.of("Resolve governing schema in <code>" + StvnVocabulary.KEYWORD_DEFS + "</code> to determine valid literal forms")
                );
            }
            baseType = "";
        }

        StvnSchema irSchema = resolveEffectiveIrSchemaForCompliance(value, schemaType);

        if (isGoverningSchemaDegraded(value, schemaType)) {
            String schemaLabel = schemaType.getText().trim();
            String underlyingBase = (irSchema != null)
                ? StvnSchemaFormatter.formatDegradedUnderlyingBaseIr(irSchema)
                : baseType;
            if (underlyingBase == null || underlyingBase.isBlank()) {
                underlyingBase = baseType;
            }
            return new StvnValueComplianceResult(
                true,
                "Suspended (Degraded Schema)",
                "\u26A0 Suspended (governing schema is degraded \u2014 payload evaluation skipped): "
                    + "Payload compliance evaluation is suspended because governing type <code>"
                    + escapeHtmlBody(schemaLabel)
                    + "</code> contains metadata constraint errors in <code>"
                    + StvnVocabulary.KEYWORD_DEFS
                    + "</code> (underlying base type: <code>"
                    + escapeHtmlBody(underlyingBase)
                    + "</code>).",
                Collections.emptyMap(),
                buildSchemaValidLexicalForms(schemaType, irSchema, baseType)
            );
        }

        Value degradedAncestor = findEnclosingDegradedBodyAncestor(value);
        if (degradedAncestor != null) {
            var ancInfo = StvnTypeResolver.resolveBaseTypeInfo(degradedAncestor);
            var ancSchema = ancInfo != null ? ancInfo.getSchema() : null;
            if (ancSchema != null) {
                String ancLabel = ancSchema.getText().trim();
                StvnSchema ancIr = resolveEffectiveIrSchemaForCompliance(degradedAncestor, ancSchema);
                String ancBase = ancIr != null
                    ? StvnSchemaFormatter.formatDegradedUnderlyingBaseIr(ancIr)
                    : resolveBaseTypeString(ancSchema, new HashSet<>());
                if (ancBase == null || ancBase.isBlank()) {
                    ancBase = baseType;
                }
                return new StvnValueComplianceResult(
                    true,
                    "Suspended (Degraded Schema)",
                    "\u26A0 Suspended (governing schema is degraded \u2014 payload evaluation skipped): "
                        + "Payload compliance evaluation is suspended because governing type <code>"
                        + escapeHtmlBody(ancLabel)
                        + "</code> contains metadata constraint errors in <code>"
                        + StvnVocabulary.KEYWORD_DEFS
                        + "</code> (underlying base type: <code>"
                        + escapeHtmlBody(ancBase)
                        + "</code>).",
                    Collections.emptyMap(),
                    buildSchemaValidLexicalForms(schemaType, irSchema, baseType)
                );
            }
        }

        if (value.getExplicitUnionValue() != null
                || value.getExplicitEitherValue() != null
                || value.getExplicitOptionValue() != null) {
            WrapperSpineValidationResult directWrapperCheck = validateExplicitWrapperSpine(value, schemaType);
            if (directWrapperCheck.invalid() && directWrapperCheck.message() != null) {
                String compilerMsg = findExactSpanCompilerErrorMessage(value, findEnclosingSlotRootValue(value));
                boolean preferDirectUnionOverflow = directWrapperCheck.message().contains(DiagnosticBag.ERR_UNION_BRANCH_OVERFLOW)
                    && compilerMsg != null
                    && compilerMsg.contains("matches neither Left nor Right branch");
                String displayMsg = (compilerMsg != null && !preferDirectUnionOverflow)
                    ? compilerMsg
                    : directWrapperCheck.message();
                return new StvnValueComplianceResult(
                    false,
                    "Violated",
                    escapeHtmlBody(displayMsg),
                    Collections.emptyMap(),
                    buildSchemaValidLexicalForms(schemaType, irSchema, baseType)
                );
            }
        }

        if (value.getCollectionValue() != null
                && value.getCollectionValue().getTupleLiteral() != null
                && !baseType.startsWith(StvnVocabulary.TYPE_TUPLE)
                && !baseType.isEmpty()) {
            return new StvnValueComplianceResult(
                false,
                "In Violation",
                appendCoreCodeSuffixHtml(
                    "Type mismatch: expected scalar " + escapeHtmlBody(baseType)
                        + ", found product constructor " + StvnVocabulary.TYPE_TUPLE,
                    "E028",
                    DiagnosticBag.ERR_TYPE_MISMATCH
                ),
                Collections.emptyMap(),
                buildSchemaValidLexicalForms(schemaType, irSchema, baseType)
            );
        }

        // 1. Numeric integer literal evaluation
        if (value.getIntegerLiteral() != null) {
            var rawIntText = value.getIntegerLiteral().getText().trim();
            boolean isIntOrEpoch = irSchema instanceof StvnSchema.IntSchema
                || irSchema instanceof StvnSchema.TimeEpochSchema
                || StvnVocabulary.TYPE_INT.equals(baseType)
                || StvnVocabulary.TYPE_TIME_EPOCH.equals(baseType)
                || (baseType.isEmpty() && !isCoproductSumIrOrPsiSchema(irSchema, schemaType));
            if (!isIntOrEpoch) {
                return new StvnValueComplianceResult(
                    false,
                    "Violated",
                    appendCoreCodeSuffixHtml(
                        "Type mismatch: expected " + formatExpectedSlotDescription(schemaType, irSchema, baseType)
                            + ", found " + StvnVocabulary.TYPE_INT + " literal (" + escapeHtmlBody(rawIntText) + ")",
                        "E028",
                        DiagnosticBag.ERR_TYPE_MISMATCH
                    ),
                    Collections.emptyMap(),
                    buildSchemaValidLexicalForms(schemaType, irSchema, baseType)
                );
            }
            try {
                var text = rawIntText;
                if (StvnPsiLiteralEvaluator.isNegativeZeroInteger(text)) {
                    String targetTypeLabel = (irSchema instanceof StvnSchema.TimeEpochSchema
                            || StvnVocabulary.TYPE_TIME_EPOCH.equals(baseType))
                        ? StvnVocabulary.TYPE_TIME_EPOCH
                        : StvnVocabulary.TYPE_INT;
                    return new StvnValueComplianceResult(
                        false,
                        "In Violation",
                        appendCoreCodeSuffixHtml(
                            "Negative zero integer literal '" + escapeHtmlBody(text) + "' is prohibited on " + targetTypeLabel,
                            "E009",
                            DiagnosticBag.ERR_INVALID_NUMERIC_LITERAL
                        ),
                        Collections.emptyMap(),
                        buildSchemaValidLexicalForms(schemaType, irSchema, baseType)
                    );
                }
                var valBI = StvnPsiLiteralEvaluator.parseBigInteger(text).orElse(null);
                if (valBI == null) {
                    return new StvnValueComplianceResult(
                        false,
                        "In Violation",
                        appendCoreCodeSuffixHtml(
                            "Invalid integer literal representation: " + escapeHtmlBody(text),
                            "E009",
                            DiagnosticBag.ERR_INVALID_NUMERIC_LITERAL
                        ),
                        Collections.emptyMap(),
                        Collections.emptyList()
                    );
                }

                boolean isUnsigned = false;
                BigInteger bitWidth = StvnVocabulary.DEFAULT_INT_BIT_WIDTH;
                BigInteger minVal = null;
                BigInteger maxVal = null;

                if (irSchema instanceof StvnSchema.IntSchema intSchema) {
                    isUnsigned = intSchema.unsigned();
                    bitWidth = intSchema.bitWidth();
                    if (intSchema.explicitMinIncl().isPresent()) {
                        minVal = intSchema.explicitMinIncl().get();
                    }
                    if (intSchema.explicitMaxExcl().isPresent()) {
                        maxVal = intSchema.explicitMaxExcl().get().subtract(BigInteger.ONE);
                    }
                } else if (irSchema instanceof StvnSchema.TimeEpochSchema teSchema) {
                    bitWidth = teSchema.scale().bitWidth();
                    if (teSchema.explicitMinIncl().isPresent()) {
                        minVal = teSchema.explicitMinIncl().get();
                    }
                    if (teSchema.explicitMaxExcl().isPresent()) {
                        maxVal = teSchema.explicitMaxExcl().get().subtract(BigInteger.ONE);
                    }
                } else {
                    var lineageMeta = StvnExemplarValueGenerator.extractLineageMetadata(schemaType);
                    if (lineageMeta.containsKey(StvnVocabulary.FACET_KW_UNSIGNED)) {
                        isUnsigned = true;
                    }
                    if (lineageMeta.containsKey(StvnVocabulary.FACET_KW_SIZE)) {
                        var parsed = StvnPsiLiteralEvaluator.resolveBigIntegerOrConst(
                            value,
                            lineageMeta.get(StvnVocabulary.FACET_KW_SIZE)
                        ).orElse(null);
                        if (parsed != null) bitWidth = parsed;
                    }
                    if (lineageMeta.containsKey(StvnVocabulary.FACET_KW_MIN_INCL)) {
                        var parsed = StvnPsiLiteralEvaluator.resolveBigIntegerOrConst(
                            value,
                            lineageMeta.get(StvnVocabulary.FACET_KW_MIN_INCL)
                        ).orElse(null);
                        if (parsed != null) minVal = parsed;
                    }
                    if (lineageMeta.containsKey(StvnVocabulary.FACET_KW_MAX_EXCL)) {
                        var parsed = StvnPsiLiteralEvaluator.resolveBigIntegerOrConst(
                            value,
                            lineageMeta.get(StvnVocabulary.FACET_KW_MAX_EXCL)
                        ).orElse(null);
                        if (parsed != null) maxVal = parsed.subtract(BigInteger.ONE);
                    }
                }

                // Local metadata override inspect
                var metaMap = schemaType.getMetadataMap();
                if (metaMap != null) {
                    for (var entry : metaMap.getMetadataEntryList()) {
                        var t = entry.getText().trim();
                        if (hasExactFacetTag(t, StvnVocabulary.FACET_KW_UNSIGNED)) isUnsigned = true;
                        if (hasExactFacetTag(t, StvnVocabulary.FACET_KW_SIZE)) {
                            var p = t.split("\\s+");
                            if (p.length >= 2) {
                                var parsed = StvnPsiLiteralEvaluator.parseBigInteger(p[1]).orElse(null);
                                if (parsed != null) bitWidth = parsed;
                            }
                        }
                        if (hasExactFacetTag(t, StvnVocabulary.FACET_KW_MIN_INCL)) {
                            var p = t.split("\\s+");
                            if (p.length >= 2) {
                                var parsed = StvnPsiLiteralEvaluator.parseBigInteger(p[1]).orElse(null);
                                if (parsed != null) minVal = parsed;
                            }
                        }
                        if (hasExactFacetTag(t, StvnVocabulary.FACET_KW_MAX_EXCL)) {
                            var p = t.split("\\s+");
                            if (p.length >= 2) {
                                var parsed = StvnPsiLiteralEvaluator.parseBigInteger(p[1]).orElse(null);
                                if (parsed != null) maxVal = parsed.subtract(BigInteger.ONE);
                            }
                        }
                        if (hasExactFacetTag(t, StvnVocabulary.FACET_KW_MIN_EXCL)) {
                            var p = t.split("\\s+");
                            if (p.length >= 2) {
                                var parsed = StvnPsiLiteralEvaluator.parseBigInteger(p[1]).orElse(null);
                                if (parsed != null) {
                                    var excl = parsed.add(BigInteger.ONE);
                                    minVal = minVal != null ? minVal.max(excl) : excl;
                                }
                            }
                        }
                        if (hasExactFacetTag(t, StvnVocabulary.FACET_KW_MAX_INCL)) {
                            var p = t.split("\\s+");
                            if (p.length >= 2) {
                                var parsed = StvnPsiLiteralEvaluator.parseBigInteger(p[1]).orElse(null);
                                if (parsed != null) {
                                    maxVal = maxVal != null ? maxVal.min(parsed) : parsed;
                                }
                            }
                        }
                    }
                }

                boolean satisfied;
                String explanation;
                if (bitWidth.compareTo(BigInteger.ONE) >= 0
                        && bitWidth.compareTo(BigInteger.valueOf(StvnPsiLiteralEvaluator.MAX_EAGER_SHIFT_BIT_WIDTH)) <= 0) {
                    int bw = bitWidth.intValue();
                    var bitMin = isUnsigned ? BigInteger.ZERO : BigInteger.ONE.shiftLeft(bw - 1).negate();
                    var bitMax = isUnsigned ? BigInteger.ONE.shiftLeft(bw).subtract(BigInteger.ONE) : BigInteger.ONE.shiftLeft(bw - 1).subtract(BigInteger.ONE);

                    var effMin = minVal != null ? minVal.max(bitMin) : bitMin;
                    var effMax = maxVal != null ? maxVal.min(bitMax) : bitMax;

                    satisfied = valBI.compareTo(effMin) >= 0 && valBI.compareTo(effMax) <= 0;
                    boolean bitOverflow = valBI.compareTo(bitMin) < 0 || valBI.compareTo(bitMax) > 0;
                    if (satisfied) {
                        explanation = String.format("Value %s conforms to interval [%s, %s) and %s-bit representation",
                            valBI, effMin, effMax.add(BigInteger.ONE), bitWidth);
                    } else if (valBI.compareTo(effMin) < 0) {
                        explanation = appendCoreCodeSuffixHtml(
                            String.format("Value %s is below minimum allowable bound %s", valBI, effMin),
                            bitOverflow ? "E009" : "E012",
                            bitOverflow ? DiagnosticBag.ERR_INTEGER_OVERFLOW : DiagnosticBag.ERR_CONSTRAINT_VIOLATION
                        );
                    } else {
                        explanation = appendCoreCodeSuffixHtml(
                            String.format("Value %s exceeds upper bound %s", valBI, effMax),
                            bitOverflow ? "E009" : "E012",
                            bitOverflow ? DiagnosticBag.ERR_INTEGER_OVERFLOW : DiagnosticBag.ERR_CONSTRAINT_VIOLATION
                        );
                    }
                } else {
                    BigInteger bitLen = BigInteger.valueOf(valBI.bitLength());
                    boolean fitsWidth = isUnsigned
                        ? (valBI.signum() >= 0 && bitLen.compareTo(bitWidth) <= 0)
                        : (bitWidth.compareTo(BigInteger.ONE) >= 0 && bitLen.compareTo(bitWidth.subtract(BigInteger.ONE)) <= 0);
                    boolean fitsMin = minVal == null || valBI.compareTo(minVal) >= 0;
                    boolean fitsMax = maxVal == null || valBI.compareTo(maxVal) <= 0;
                    satisfied = fitsWidth && fitsMin && fitsMax;
                    if (satisfied) {
                        explanation = String.format("Value %s conforms to %s-bit representation", valBI, bitWidth);
                    } else if (!fitsMin && minVal != null) {
                        explanation = appendCoreCodeSuffixHtml(
                            String.format("Value %s is below minimum allowable bound %s", valBI, minVal),
                            "E012",
                            DiagnosticBag.ERR_CONSTRAINT_VIOLATION
                        );
                    } else if (!fitsMax && maxVal != null) {
                        explanation = appendCoreCodeSuffixHtml(
                            String.format("Value %s exceeds upper bound %s", valBI, maxVal),
                            "E012",
                            DiagnosticBag.ERR_CONSTRAINT_VIOLATION
                        );
                    } else {
                        explanation = appendCoreCodeSuffixHtml(
                            String.format("Value %s exceeds %s-bit representation capacity", valBI, bitWidth),
                            "E009",
                            DiagnosticBag.ERR_INTEGER_OVERFLOW
                        );
                    }
                }

                boolean isNeg = valBI.signum() < 0;
                BigInteger magBI = valBI.abs();
                String signPrefix = isNeg ? "-" : "";
                int padBits = (bitWidth.compareTo(BigInteger.ONE) >= 0 && bitWidth.compareTo(BigInteger.valueOf(128)) <= 0)
                    ? bitWidth.intValue()
                    : 0;
                int hexDigits = padBits > 0 ? Math.max(1, (padBits + 3) / 4) : 1;
                String hexStr = (!isNeg && padBits > 0)
                    ? String.format("%0" + hexDigits + "X", magBI)
                    : magBI.toString(16).toUpperCase(Locale.ROOT);
                String binStr = (!isNeg && padBits > 0)
                    ? String.format("%" + padBits + "s", magBI.toString(2)).replace(' ', '0')
                    : magBI.toString(2);

                var forms = new ArrayList<String>();
                forms.add("Decimal: <code>" + valBI.toString(10) + "</code>");
                forms.add("Hex: <code>" + signPrefix + "0x" + hexStr + "</code>");
                forms.add("Binary: <code>" + signPrefix + "0b" + binStr + "</code>");
                forms.add("Octal: <code>" + signPrefix + "0o" + magBI.toString(8) + "</code>");

                if (satisfied && rawIntText.contains("_")) {
                    satisfied = false;
                    explanation = appendCoreCodeSuffixHtml(
                        "STVN Syntax Error: Underscore separators are prohibited in numeric literals: '"
                            + escapeHtmlBody(rawIntText) + "'",
                        "E002",
                        DiagnosticBag.ERR_INVALID_NUMERIC_LITERAL
                    );
                }
                return new StvnValueComplianceResult(satisfied, satisfied ? "Satisfied" : "In Violation", explanation, Collections.emptyMap(), forms);
            } catch (Exception e) {
                return new StvnValueComplianceResult(
                    false,
                    "In Violation",
                    appendCoreCodeSuffixHtml(
                        "Error evaluating integer constraints",
                        "E009",
                        DiagnosticBag.ERR_INVALID_NUMERIC_LITERAL
                    ),
                    Collections.emptyMap(),
                    Collections.emptyList()
                );
            }
        }

        // 2. DateTime & String literal evaluation
        if (value.getStringLiteral() != null) {
            if (irSchema instanceof StvnSchema.DateTimeSchema
                    || StvnVocabulary.TYPE_DATE_TIME.equals(baseType)) {
                return evaluateDateTimeLiteralCompliance(value, schemaType, irSchema);
            }

            var rawText = value.getText();
            boolean isStringSchema = irSchema instanceof StvnSchema.StringSchema
                || StvnVocabulary.TYPE_STRING.equals(baseType)
                || (baseType.isEmpty() && !isCoproductSumIrOrPsiSchema(irSchema, schemaType));
            if (!isStringSchema) {
                return new StvnValueComplianceResult(
                    false,
                    "Violated",
                    appendCoreCodeSuffixHtml(
                        "Type mismatch: expected " + formatExpectedSlotDescription(schemaType, irSchema, baseType)
                            + ", found " + StvnVocabulary.TYPE_STRING + " literal (" + escapeHtmlBody(rawText.trim()) + ")",
                        "E028",
                        DiagnosticBag.ERR_TYPE_MISMATCH
                    ),
                    Collections.emptyMap(),
                    buildSchemaValidLexicalForms(schemaType, irSchema, baseType)
                );
            }

            boolean preserveIndent = (irSchema instanceof StvnSchema.StringSchema sIr)
                ? sIr.preserveIndent()
                : StvnPsiLiteralEvaluator.extractPreserveIndentFromSchema(schemaType);
            var forms = List.of(
                "Simple Quoted: <code>\"...\"</code>",
                "Verbatim Fenced: <code>\"\"\"[TAG]\\n...\\n[TAG]\"\"\"</code>"
            );
            Optional<String> decodedOpt = StvnPsiLiteralEvaluator.decodeStringLiteral(rawText, preserveIndent);
            if (decodedOpt.isEmpty()) {
                List<String> containedHtmlErrors = collectContainedCompilerErrorHtmlItems(value, hoveredOffset);
                String explanation = !containedHtmlErrors.isEmpty()
                    ? formatMultiViolationMessagesHtml(containedHtmlErrors)
                    : appendCoreCodeSuffixHtml(
                        "Malformed string literal: " + escapeHtmlBody(rawText.trim()),
                        "E002",
                        "STVN_SYNTAX_ERROR"
                    );
                return new StvnValueComplianceResult(false, "Violated", explanation, Collections.emptyMap(), forms);
            }
            String decodedContent = decodedOpt.get();
            int len = decodedContent.codePointCount(0, decodedContent.length());

            var minSize = BigInteger.ZERO;
            var maxSize = StvnVocabulary.DEFAULT_MAX_SIZE;
            String regex = null;
            String lowerBound = null;
            boolean lowerExcl = false;
            String upperBound = null;
            boolean upperExcl = false;

            if (irSchema instanceof StvnSchema.StringSchema strSchema) {
                minSize = strSchema.minSize();
                maxSize = strSchema.maxSize();
                regex = strSchema.rawRegexPattern().orElse(null);
                if (strSchema.lowerBound().isPresent()) {
                    lowerBound = strSchema.lowerBound().get().value();
                    lowerExcl = strSchema.lowerBound().get().kind() == StvnSchema.BoundKind.EXCLUSIVE;
                }
                if (strSchema.upperBound().isPresent()) {
                    upperBound = strSchema.upperBound().get().value();
                    upperExcl = strSchema.upperBound().get().kind() == StvnSchema.BoundKind.EXCLUSIVE;
                }
            } else {
                var lineageMeta = StvnExemplarValueGenerator.extractLineageMetadata(schemaType);
                if (lineageMeta.containsKey(StvnVocabulary.FACET_KW_MIN_SIZE)) {
                    var parsed = StvnPsiLiteralEvaluator.resolveBigIntegerOrConst(
                        value,
                        lineageMeta.get(StvnVocabulary.FACET_KW_MIN_SIZE)
                    ).orElse(null);
                    if (parsed != null) minSize = parsed;
                }
                if (lineageMeta.containsKey(StvnVocabulary.FACET_KW_MAX_SIZE)) {
                    var parsed = StvnPsiLiteralEvaluator.resolveBigIntegerOrConst(
                        value,
                        lineageMeta.get(StvnVocabulary.FACET_KW_MAX_SIZE)
                    ).orElse(null);
                    if (parsed != null) maxSize = parsed;
                }
                if (lineageMeta.containsKey(StvnVocabulary.FACET_KW_REGEX)) {
                    regex = StvnPsiLiteralEvaluator.resolveStringOrConst(
                        value,
                        lineageMeta.get(StvnVocabulary.FACET_KW_REGEX),
                        false
                    ).orElse(null);
                }
                if (lineageMeta.containsKey(StvnVocabulary.FACET_KW_MIN_EXCL)) {
                    lowerBound = StvnPsiLiteralEvaluator.resolveStringOrConst(
                        value,
                        lineageMeta.get(StvnVocabulary.FACET_KW_MIN_EXCL),
                        false
                    ).orElse(null);
                    lowerExcl = lowerBound != null;
                } else if (lineageMeta.containsKey(StvnVocabulary.FACET_KW_MIN_INCL)) {
                    lowerBound = StvnPsiLiteralEvaluator.resolveStringOrConst(
                        value,
                        lineageMeta.get(StvnVocabulary.FACET_KW_MIN_INCL),
                        false
                    ).orElse(null);
                    lowerExcl = false;
                }
                if (lineageMeta.containsKey(StvnVocabulary.FACET_KW_MAX_EXCL)) {
                    upperBound = StvnPsiLiteralEvaluator.resolveStringOrConst(
                        value,
                        lineageMeta.get(StvnVocabulary.FACET_KW_MAX_EXCL),
                        false
                    ).orElse(null);
                    upperExcl = upperBound != null;
                } else if (lineageMeta.containsKey(StvnVocabulary.FACET_KW_MAX_INCL)) {
                    upperBound = StvnPsiLiteralEvaluator.resolveStringOrConst(
                        value,
                        lineageMeta.get(StvnVocabulary.FACET_KW_MAX_INCL),
                        false
                    ).orElse(null);
                    upperExcl = false;
                }
            }

            var metaMap = schemaType.getMetadataMap();
            if (metaMap != null) {
                for (var entry : metaMap.getMetadataEntryList()) {
                    var t = entry.getText().trim();
                    if (hasExactFacetTag(t, StvnVocabulary.FACET_KW_MIN_SIZE)) {
                        var p = t.split("\\s+");
                        if (p.length >= 2) {
                            var parsed = StvnPsiLiteralEvaluator.parseBigInteger(p[1]).orElse(null);
                            if (parsed != null) minSize = parsed;
                        }
                    }
                    if (hasExactFacetTag(t, StvnVocabulary.FACET_KW_MAX_SIZE)) {
                        var p = t.split("\\s+");
                        if (p.length >= 2) {
                            var parsed = StvnPsiLiteralEvaluator.parseBigInteger(p[1]).orElse(null);
                            if (parsed != null) maxSize = parsed;
                        }
                    }
                    if (hasExactFacetTag(t, StvnVocabulary.FACET_KW_REGEX)) {
                        var p = t.split("\\s+", 2);
                        if (p.length >= 2 && regex == null) {
                            regex = StvnPsiLiteralEvaluator.resolveStringOrConst(entry, p[1].trim(), false).orElse(null);
                        }
                    }
                    if (hasExactFacetTag(t, StvnVocabulary.FACET_KW_MIN_EXCL) && lowerBound == null) {
                        var p = t.split("\\s+", 2);
                        if (p.length >= 2) {
                            lowerBound = StvnPsiLiteralEvaluator.resolveStringOrConst(entry, p[1].trim(), false).orElse(null);
                            lowerExcl = lowerBound != null;
                        }
                    } else if (hasExactFacetTag(t, StvnVocabulary.FACET_KW_MIN_INCL) && lowerBound == null) {
                        var p = t.split("\\s+", 2);
                        if (p.length >= 2) {
                            lowerBound = StvnPsiLiteralEvaluator.resolveStringOrConst(entry, p[1].trim(), false).orElse(null);
                            lowerExcl = false;
                        }
                    }
                    if (hasExactFacetTag(t, StvnVocabulary.FACET_KW_MAX_EXCL) && upperBound == null) {
                        var p = t.split("\\s+", 2);
                        if (p.length >= 2) {
                            upperBound = StvnPsiLiteralEvaluator.resolveStringOrConst(entry, p[1].trim(), false).orElse(null);
                            upperExcl = upperBound != null;
                        }
                    } else if (hasExactFacetTag(t, StvnVocabulary.FACET_KW_MAX_INCL) && upperBound == null) {
                        var p = t.split("\\s+", 2);
                        if (p.length >= 2) {
                            upperBound = StvnPsiLiteralEvaluator.resolveStringOrConst(entry, p[1].trim(), false).orElse(null);
                            upperExcl = false;
                        }
                    }
                }
            }

            var strProfile = org.stvnadore.plugin.validation.quickfix.StvnStringConstraintUtil.createProfile(
                minSize.longValue(),
                maxSize.longValue(),
                lowerBound,
                lowerExcl,
                upperBound,
                upperExcl,
                regex
            );

            var lenBI = BigInteger.valueOf(len);
            boolean satisfied = lenBI.compareTo(minSize) >= 0 && lenBI.compareTo(maxSize) <= 0;
            String explanation;
            if (!satisfied) {
                explanation = appendCoreCodeSuffixHtml(
                    lenBI.compareTo(minSize) < 0
                        ? String.format("String length %d is below minimum required size %s", len, minSize)
                        : String.format("String length %d exceeds maximum capacity %s", len, maxSize),
                    "E012",
                    DiagnosticBag.ERR_CONSTRAINT_VIOLATION
                );
            } else if (org.stvnadore.plugin.validation.quickfix.StvnStringConstraintUtil.violatesLowerBound(decodedContent, strProfile)) {
                satisfied = false;
                String boundFacet = lowerExcl ? StvnVocabulary.FACET_KW_MIN_EXCL : StvnVocabulary.FACET_KW_MIN_INCL;
                explanation = appendCoreCodeSuffixHtml(
                    "String violates UTF-8 lexicographical lower bound " + boundFacet + " "
                        + StvnStringEscapeHoverSupport.formatCodeSpanHtml(
                            StvnPsiLiteralEvaluator.formatCanonicalQuotedString(lowerBound != null ? lowerBound : "")
                        ),
                    "E012",
                    DiagnosticBag.ERR_CONSTRAINT_VIOLATION
                );
            } else if (org.stvnadore.plugin.validation.quickfix.StvnStringConstraintUtil.violatesUpperBound(decodedContent, strProfile)) {
                satisfied = false;
                String boundFacet = upperExcl ? StvnVocabulary.FACET_KW_MAX_EXCL : StvnVocabulary.FACET_KW_MAX_INCL;
                explanation = appendCoreCodeSuffixHtml(
                    "String violates UTF-8 lexicographical upper bound " + boundFacet + " "
                        + StvnStringEscapeHoverSupport.formatCodeSpanHtml(
                            StvnPsiLiteralEvaluator.formatCanonicalQuotedString(upperBound != null ? upperBound : "")
                        ),
                    "E012",
                    DiagnosticBag.ERR_CONSTRAINT_VIOLATION
                );
            } else if (regex != null) {
                boolean regexMatches;
                try {
                    regexMatches = java.util.regex.Pattern.compile(regex).matcher(decodedContent).matches();
                } catch (java.util.regex.PatternSyntaxException ex) {
                    regexMatches = true;
                }
                if (!regexMatches) {
                    satisfied = false;
                    explanation = appendCoreCodeSuffixHtml(
                        "String does not match required regex pattern: "
                            + StvnStringEscapeHoverSupport.formatCodeSpanHtml(
                                StvnPsiLiteralEvaluator.formatCanonicalQuotedString(regex)
                            ),
                        "E013",
                        DiagnosticBag.ERR_REGEX_MISMATCH
                    );
                } else {
                    explanation = String.format("String length %d satisfies bounds [%s, %s] and regex pattern", len, minSize, maxSize);
                }
            } else {
                explanation = String.format("String length %d satisfies capacity bounds [%s, %s]", len, minSize, maxSize);
            }

            return new StvnValueComplianceResult(satisfied, satisfied ? "Satisfied" : "In Violation", explanation, Collections.emptyMap(), forms);
        }

        // 3. Floating-point literal evaluation (continuous and exact)
        if (value.getFloatLiteral() != null) {
            var rawFloatText = value.getFloatLiteral().getText().trim();
            boolean isFloatSchema = irSchema instanceof StvnSchema.FloatSchema
                || StvnVocabulary.TYPE_FLOAT.equals(baseType)
                || (baseType.isEmpty() && !isCoproductSumIrOrPsiSchema(irSchema, schemaType));
            if (!isFloatSchema) {
                return new StvnValueComplianceResult(
                    false,
                    "Violated",
                    appendCoreCodeSuffixHtml(
                        "Type mismatch: expected " + formatExpectedSlotDescription(schemaType, irSchema, baseType)
                            + ", found " + StvnVocabulary.TYPE_FLOAT + " literal (" + escapeHtmlBody(rawFloatText) + ")",
                        "E028",
                        DiagnosticBag.ERR_TYPE_MISMATCH
                    ),
                    Collections.emptyMap(),
                    buildSchemaValidLexicalForms(schemaType, irSchema, baseType)
                );
            }
            try {
                var text = rawFloatText;
                if (StvnPsiLiteralEvaluator.isNegativeZeroFloat(text)) {
                    return new StvnValueComplianceResult(
                        false,
                        "In Violation",
                        appendCoreCodeSuffixHtml(
                            "Negative zero float literal '" + escapeHtmlBody(text)
                                + "' is prohibited on " + StvnVocabulary.TYPE_FLOAT + "; use unsigned '0.0'",
                            "E009",
                            DiagnosticBag.ERR_INVALID_NUMERIC_LITERAL
                        ),
                        Collections.emptyMap(),
                        buildSchemaValidLexicalForms(schemaType, irSchema, baseType)
                    );
                }
                var valBD = StvnPsiLiteralEvaluator.parseBigDecimal(text).orElse(null);
                if (valBD == null) {
                    return new StvnValueComplianceResult(
                        false,
                        "In Violation",
                        appendCoreCodeSuffixHtml(
                            "Invalid float literal representation: " + escapeHtmlBody(text),
                            "E009",
                            DiagnosticBag.ERR_INVALID_NUMERIC_LITERAL
                        ),
                        Collections.emptyMap(),
                        Collections.emptyList()
                    );
                }

                boolean isExact = irSchema instanceof StvnSchema.FloatSchema fs
                    && fs.representation() == StvnSchema.FloatRepresentation.EXACT_DECIMAL;
                if (!isExact && schemaType.getMetadataMap() != null) {
                    for (var entry : schemaType.getMetadataMap().getMetadataEntryList()) {
                        if (hasExactFacetTag(entry.getText().trim(), StvnVocabulary.FACET_KW_EXACT)) isExact = true;
                    }
                }

                if (isExact) {
                    int precision = valBD.precision();
                    BigInteger maxSize = (irSchema instanceof StvnSchema.FloatSchema fs)
                        ? fs.exactMaxDigits()
                        : StvnVocabulary.DEFAULT_MAX_SIZE;
                    if (schemaType.getMetadataMap() != null) {
                        for (var entry : schemaType.getMetadataMap().getMetadataEntryList()) {
                            var t = entry.getText().trim();
                            if (hasExactFacetTag(t, StvnVocabulary.FACET_KW_MAX_SIZE)) {
                                var p = t.split("\\s+");
                                if (p.length >= 2) {
                                    var parsed = StvnPsiLiteralEvaluator.parseBigInteger(p[1]).orElse(null);
                                    if (parsed != null) maxSize = parsed;
                                }
                            }
                        }
                    }

                    StvnSchema.ContinuousBound<BigDecimal> lowerBound = (irSchema instanceof StvnSchema.FloatSchema fs)
                        ? fs.lowerBound().orElse(null)
                        : null;
                    StvnSchema.ContinuousBound<BigDecimal> upperBound = (irSchema instanceof StvnSchema.FloatSchema fs)
                        ? fs.upperBound().orElse(null)
                        : null;
                    if (schemaType.getMetadataMap() != null) {
                        for (var entry : schemaType.getMetadataMap().getMetadataEntryList()) {
                            var t = entry.getText().trim();
                            if (hasExactFacetTag(t, StvnVocabulary.FACET_KW_MIN_INCL)) {
                                var p = t.split("\\s+");
                                if (p.length >= 2) {
                                    var parsed = StvnPsiLiteralEvaluator.parseBigDecimal(p[1]).orElse(null);
                                    if (parsed != null) lowerBound = new StvnSchema.ContinuousBound<>(parsed, StvnSchema.BoundKind.INCLUSIVE);
                                }
                            } else if (hasExactFacetTag(t, StvnVocabulary.FACET_KW_MIN_EXCL)) {
                                var p = t.split("\\s+");
                                if (p.length >= 2) {
                                    var parsed = StvnPsiLiteralEvaluator.parseBigDecimal(p[1]).orElse(null);
                                    if (parsed != null) lowerBound = new StvnSchema.ContinuousBound<>(parsed, StvnSchema.BoundKind.EXCLUSIVE);
                                }
                            } else if (hasExactFacetTag(t, StvnVocabulary.FACET_KW_MAX_INCL)) {
                                var p = t.split("\\s+");
                                if (p.length >= 2) {
                                    var parsed = StvnPsiLiteralEvaluator.parseBigDecimal(p[1]).orElse(null);
                                    if (parsed != null) upperBound = new StvnSchema.ContinuousBound<>(parsed, StvnSchema.BoundKind.INCLUSIVE);
                                }
                            } else if (hasExactFacetTag(t, StvnVocabulary.FACET_KW_MAX_EXCL)) {
                                var p = t.split("\\s+");
                                if (p.length >= 2) {
                                    var parsed = StvnPsiLiteralEvaluator.parseBigDecimal(p[1]).orElse(null);
                                    if (parsed != null) upperBound = new StvnSchema.ContinuousBound<>(parsed, StvnSchema.BoundKind.EXCLUSIVE);
                                }
                            }
                        }
                    }

                    boolean precOk = BigInteger.valueOf(precision).compareTo(maxSize) <= 0;
                    boolean minOk = lowerBound == null
                        || (lowerBound.kind() == StvnSchema.BoundKind.INCLUSIVE
                            ? valBD.compareTo(lowerBound.value()) >= 0
                            : valBD.compareTo(lowerBound.value()) > 0);
                    boolean maxOk = upperBound == null
                        || (upperBound.kind() == StvnSchema.BoundKind.INCLUSIVE
                            ? valBD.compareTo(upperBound.value()) <= 0
                            : valBD.compareTo(upperBound.value()) < 0);
                    boolean satisfied = precOk && minOk && maxOk;

                    String explanation;
                    if (!precOk) {
                        explanation = appendCoreCodeSuffixHtml(
                            String.format("Mantissa precision %d exceeds maximum allowable significant digits %s", precision, maxSize),
                            "E012",
                            DiagnosticBag.ERR_CAPACITY_OVERFLOW
                        );
                    } else if (!minOk) {
                        explanation = appendCoreCodeSuffixHtml(
                            String.format("Value %s is below minimum allowable bound %s", valBD.toPlainString(), lowerBound.value().toPlainString()),
                            "E012",
                            DiagnosticBag.ERR_CONSTRAINT_VIOLATION
                        );
                    } else if (!maxOk) {
                        explanation = appendCoreCodeSuffixHtml(
                            String.format("Value %s meets or exceeds upper bound %s", valBD.toPlainString(), upperBound.value().toPlainString()),
                            "E012",
                            DiagnosticBag.ERR_CONSTRAINT_VIOLATION
                        );
                    } else {
                        explanation = String.format("Value %s conforms to discrete decimal interval and mantissa precision (%d digits <= %s)",
                            valBD.toPlainString(), precision, maxSize);
                    }

                    var forms = new ArrayList<String>();
                    forms.add("Exact Decimal: <code>" + valBD.toPlainString() + "</code>");
                    forms.add("Scientific: <code>" + valBD.toString() + "</code>");
                    forms.add("Precision (Digits): <code>" + precision + "</code>");
                    forms.add("Scale: <code>" + valBD.scale() + "</code>");
                    if (satisfied && rawFloatText.contains("_")) {
                        satisfied = false;
                        explanation = appendCoreCodeSuffixHtml(
                            "STVN Syntax Error: Underscore separators are prohibited in numeric literals: '"
                                + escapeHtmlBody(rawFloatText) + "'",
                            "E002",
                            DiagnosticBag.ERR_INVALID_NUMERIC_LITERAL
                        );
                    }
                    return new StvnValueComplianceResult(satisfied, satisfied ? "Satisfied" : "In Violation", explanation, Collections.emptyMap(), forms);
                } else {
                    int bitWidth = (irSchema instanceof StvnSchema.FloatSchema fs
                            && fs.representation() == StvnSchema.FloatRepresentation.IEEE_32)
                        ? 32
                        : 64;
                    StvnSchema.ContinuousBound<BigDecimal> lowerBound = (irSchema instanceof StvnSchema.FloatSchema fs)
                        ? fs.lowerBound().orElse(null)
                        : null;
                    StvnSchema.ContinuousBound<BigDecimal> upperBound = (irSchema instanceof StvnSchema.FloatSchema fs)
                        ? fs.upperBound().orElse(null)
                        : null;
                    if (irSchema == null) {
                        var lineageMeta = StvnExemplarValueGenerator.extractLineageMetadata(schemaType);
                        if (lineageMeta.containsKey(StvnVocabulary.FACET_KW_SIZE)) {
                            var parsedSz = StvnPsiLiteralEvaluator.resolveBigIntegerOrConst(
                                value,
                                lineageMeta.get(StvnVocabulary.FACET_KW_SIZE)
                            ).orElse(null);
                            if (parsedSz != null && parsedSz.equals(BigInteger.valueOf(32))) {
                                bitWidth = 32;
                            } else if (parsedSz != null && parsedSz.equals(BigInteger.valueOf(64))) {
                                bitWidth = 64;
                            }
                        }
                        if (lineageMeta.containsKey(StvnVocabulary.FACET_KW_MIN_INCL)) {
                            var parsed = StvnPsiLiteralEvaluator.resolveBigDecimalOrConst(
                                value,
                                lineageMeta.get(StvnVocabulary.FACET_KW_MIN_INCL)
                            ).orElse(null);
                            if (parsed != null) lowerBound = new StvnSchema.ContinuousBound<>(parsed, StvnSchema.BoundKind.INCLUSIVE);
                        } else if (lineageMeta.containsKey(StvnVocabulary.FACET_KW_MIN_EXCL)) {
                            var parsed = StvnPsiLiteralEvaluator.resolveBigDecimalOrConst(
                                value,
                                lineageMeta.get(StvnVocabulary.FACET_KW_MIN_EXCL)
                            ).orElse(null);
                            if (parsed != null) lowerBound = new StvnSchema.ContinuousBound<>(parsed, StvnSchema.BoundKind.EXCLUSIVE);
                        }
                        if (lineageMeta.containsKey(StvnVocabulary.FACET_KW_MAX_INCL)) {
                            var parsed = StvnPsiLiteralEvaluator.resolveBigDecimalOrConst(
                                value,
                                lineageMeta.get(StvnVocabulary.FACET_KW_MAX_INCL)
                            ).orElse(null);
                            if (parsed != null) upperBound = new StvnSchema.ContinuousBound<>(parsed, StvnSchema.BoundKind.INCLUSIVE);
                        } else if (lineageMeta.containsKey(StvnVocabulary.FACET_KW_MAX_EXCL)) {
                            var parsed = StvnPsiLiteralEvaluator.resolveBigDecimalOrConst(
                                value,
                                lineageMeta.get(StvnVocabulary.FACET_KW_MAX_EXCL)
                            ).orElse(null);
                            if (parsed != null) upperBound = new StvnSchema.ContinuousBound<>(parsed, StvnSchema.BoundKind.EXCLUSIVE);
                        }
                    }
                    if (schemaType.getMetadataMap() != null) {
                        for (var entry : schemaType.getMetadataMap().getMetadataEntryList()) {
                            var t = entry.getText().trim();
                            if (hasExactFacetTag(t, StvnVocabulary.FACET_KW_SIZE)) {
                                var p = t.split("\\s+");
                                if (p.length >= 2) {
                                    var parsed = StvnPsiLiteralEvaluator.parseBigInteger(p[1]).orElse(null);
                                    if (parsed != null && parsed.equals(BigInteger.valueOf(32))) {
                                        bitWidth = 32;
                                    } else if (parsed != null && parsed.equals(BigInteger.valueOf(64))) {
                                        bitWidth = 64;
                                    }
                                }
                            } else if (hasExactFacetTag(t, StvnVocabulary.FACET_KW_MIN_INCL)) {
                                var p = t.split("\\s+");
                                if (p.length >= 2) {
                                    var parsed = StvnPsiLiteralEvaluator.parseBigDecimal(p[1]).orElse(null);
                                    if (parsed != null) lowerBound = new StvnSchema.ContinuousBound<>(parsed, StvnSchema.BoundKind.INCLUSIVE);
                                }
                            } else if (hasExactFacetTag(t, StvnVocabulary.FACET_KW_MIN_EXCL)) {
                                var p = t.split("\\s+");
                                if (p.length >= 2) {
                                    var parsed = StvnPsiLiteralEvaluator.parseBigDecimal(p[1]).orElse(null);
                                    if (parsed != null) lowerBound = new StvnSchema.ContinuousBound<>(parsed, StvnSchema.BoundKind.EXCLUSIVE);
                                }
                            } else if (hasExactFacetTag(t, StvnVocabulary.FACET_KW_MAX_INCL)) {
                                var p = t.split("\\s+");
                                if (p.length >= 2) {
                                    var parsed = StvnPsiLiteralEvaluator.parseBigDecimal(p[1]).orElse(null);
                                    if (parsed != null) upperBound = new StvnSchema.ContinuousBound<>(parsed, StvnSchema.BoundKind.INCLUSIVE);
                                }
                            } else if (hasExactFacetTag(t, StvnVocabulary.FACET_KW_MAX_EXCL)) {
                                var p = t.split("\\s+");
                                if (p.length >= 2) {
                                    var parsed = StvnPsiLiteralEvaluator.parseBigDecimal(p[1]).orElse(null);
                                    if (parsed != null) upperBound = new StvnSchema.ContinuousBound<>(parsed, StvnSchema.BoundKind.EXCLUSIVE);
                                }
                            }
                        }
                    }

                    StvnSchema.FloatRepresentation contRep = (bitWidth == 32)
                        ? StvnSchema.FloatRepresentation.IEEE_32
                        : StvnSchema.FloatRepresentation.IEEE_64;
                    if (StvnPsiLiteralEvaluator.isSubnormalUnderflowToZero(valBD, contRep)) {
                        boolean neg = valBD.signum() < 0;
                        String minSubText = (bitWidth == 32)
                            ? StvnVocabulary.FLOAT32_MIN_SUBNORMAL_TEXT
                            : StvnVocabulary.FLOAT64_MIN_SUBNORMAL_TEXT;
                        String targetZero = neg
                            ? "prohibited '" + StvnVocabulary.LITERAL_NEG_ZERO + "'"
                            : "'0.0'";
                        String msg = "Invalid " + StvnVocabulary.TYPE_FLOAT + " literal '" + text + "': "
                            + (neg ? "negative" : "positive") + " magnitude underflows " + bitWidth
                            + "-bit IEEE-754 minimum representable subnormal (" + minSubText + ") to "
                            + targetZero + "; use unsigned '0.0' or '{ "
                            + StvnVocabulary.FACET_KW_EXACT + " } " + StvnVocabulary.TYPE_FLOAT + "'";
                        return new StvnValueComplianceResult(
                            false,
                            "In Violation",
                            appendCoreCodeSuffixHtml(
                                escapeHtmlBody(msg),
                                "E009",
                                DiagnosticBag.ERR_INVALID_NUMERIC_LITERAL
                            ),
                            Collections.emptyMap(),
                            buildSchemaValidLexicalForms(schemaType, irSchema, baseType)
                        );
                    }

                    BigDecimal capMin = (bitWidth == 32) ? StvnVocabulary.FLOAT32_MIN : StvnVocabulary.FLOAT64_MIN;
                    BigDecimal capMax = (bitWidth == 32) ? StvnVocabulary.FLOAT32_MAX : StvnVocabulary.FLOAT64_MAX;

                    boolean capOk = valBD.compareTo(capMin) >= 0 && valBD.compareTo(capMax) <= 0;
                    boolean minOk = lowerBound == null
                        || (lowerBound.kind() == StvnSchema.BoundKind.INCLUSIVE
                            ? valBD.compareTo(lowerBound.value()) >= 0
                            : valBD.compareTo(lowerBound.value()) > 0);
                    boolean maxOk = upperBound == null
                        || (upperBound.kind() == StvnSchema.BoundKind.INCLUSIVE
                            ? valBD.compareTo(upperBound.value()) <= 0
                            : valBD.compareTo(upperBound.value()) < 0);
                    boolean floatSatisfied = capOk && minOk && maxOk;
                    String explanation;
                    String statusLabel = floatSatisfied ? "Satisfied" : "In Violation";
                    int precision = valBD.precision();
                    int safeDigits = (bitWidth == 32) ? 8 : 17;

                    String roundedStr = (bitWidth == 32)
                        ? Float.toString(valBD.floatValue())
                        : Double.toString(valBD.doubleValue());

                    boolean selfEquivalent = false;
                    try {
                        selfEquivalent = new BigDecimal(roundedStr).compareTo(valBD) == 0;
                    } catch (Exception ignored) {}

                    boolean precisionLoss = floatSatisfied && (precision > safeDigits) && !selfEquivalent;

                    if (!capOk) {
                        explanation = appendCoreCodeSuffixHtml(
                            String.format("Value %s is out of physical capacity bounds [%s, %s] for %d-bit float",
                                valBD.toString(), capMin, capMax, bitWidth),
                            "E012",
                            DiagnosticBag.ERR_FLOAT_OVERFLOW
                        );
                    } else if (!minOk) {
                        explanation = appendCoreCodeSuffixHtml(
                            String.format("Value %s is below minimum allowable bound %s", valBD.toPlainString(), lowerBound.value().toPlainString()),
                            "E012",
                            DiagnosticBag.ERR_CONSTRAINT_VIOLATION
                        );
                    } else if (!maxOk) {
                        explanation = appendCoreCodeSuffixHtml(
                            String.format("Value %s exceeds allowable upper bound %s", valBD.toPlainString(), upperBound.value().toPlainString()),
                            "E012",
                            DiagnosticBag.ERR_CONSTRAINT_VIOLATION
                        );
                    } else if (rawFloatText.contains("_")) {
                        floatSatisfied = false;
                        statusLabel = "In Violation";
                        explanation = appendCoreCodeSuffixHtml(
                            "STVN Syntax Error: Underscore separators are prohibited in numeric literals: '"
                                + escapeHtmlBody(rawFloatText) + "'",
                            "E002",
                            DiagnosticBag.ERR_INVALID_NUMERIC_LITERAL
                        );
                    } else if (precisionLoss) {
                        statusLabel = "Satisfied (Precision Loss)";
                        explanation = appendPluginCodeSuffixHtml(
                            String.format(
                                "Floating-point literal precision (%d digits) exceeds IEEE-754 %s capacity (~%d digits); binary encoding truncates and rounds value to %s",
                                precision,
                                (bitWidth == 32 ? "Single (32-bit)" : "Double (64-bit)"),
                                (bitWidth == 32 ? 8 : 16),
                                roundedStr
                            ),
                            StvnDiagnosticCodes.WARN_FLOAT_PRECISION_LOSS
                        );
                    } else {
                        explanation = String.format("Value %s conforms to %d-bit continuous float representation",
                            valBD.toString(), bitWidth);
                    }

                    var forms = new ArrayList<String>();
                    if (precisionLoss) {
                        forms.add("Authored Literal: <code>" + text + "</code>");
                        forms.add("Encoded Binary Float: <code>" + roundedStr + "</code>");
                    }
                    forms.add("Decimal: <code>" + valBD.toPlainString() + "</code>");
                    forms.add("Scientific: <code>" + valBD.toString() + "</code>");
                    forms.add("Format: <code>IEEE-754 " + (bitWidth == 32 ? "Single (32-bit)" : "Double (64-bit)") + "</code>");
                    return new StvnValueComplianceResult(floatSatisfied, statusLabel, explanation, Collections.emptyMap(), forms);
                }
            } catch (Exception e) {
                return new StvnValueComplianceResult(
                    false,
                    "In Violation",
                    appendCoreCodeSuffixHtml(
                        "Error evaluating float constraints",
                        "E009",
                        DiagnosticBag.ERR_INVALID_NUMERIC_LITERAL
                    ),
                    Collections.emptyMap(),
                    Collections.emptyList()
                );
            }
        }

        // 4. Boolean literal evaluation
        if (value.getBooleanValue() != null) {
            var rawBoolText = value.getBooleanValue().getText().trim();
            boolean isBoolSchema = irSchema instanceof StvnSchema.BooleanSchema
                || StvnVocabulary.TYPE_BOOLEAN.equals(baseType)
                || (baseType.isEmpty() && !isCoproductSumIrOrPsiSchema(irSchema, schemaType));
            if (!isBoolSchema) {
                return new StvnValueComplianceResult(
                    false,
                    "Violated",
                    appendCoreCodeSuffixHtml(
                        "Type mismatch: expected " + formatExpectedSlotDescription(schemaType, irSchema, baseType)
                            + ", found " + StvnVocabulary.TYPE_BOOLEAN + " literal (" + escapeHtmlBody(rawBoolText) + ")",
                        "E028",
                        DiagnosticBag.ERR_TYPE_MISMATCH
                    ),
                    Collections.emptyMap(),
                    buildSchemaValidLexicalForms(schemaType, irSchema, baseType)
                );
            }
            return new StvnValueComplianceResult(
                true,
                "Satisfied",
                "Boolean literal <code>" + escapeHtmlBody(rawBoolText) + "</code> conforms to <code>"
                    + StvnVocabulary.TYPE_BOOLEAN + "</code>",
                Collections.emptyMap(),
                buildSchemaValidLexicalForms(schemaType, irSchema, baseType)
            );
        }

        // 5. Value keyword / Enum variant evaluation
        if (value.getValueKeyword() != null) {
            var rawKwText = value.getValueKeyword().getText().trim();
            String exactErr = findExactSpanCompilerErrorMessage(value, findEnclosingSlotRootValue(value));
            if (exactErr != null) {
                return new StvnValueComplianceResult(
                    false,
                    "In Violation",
                    escapeHtmlBody(exactErr),
                    Collections.emptyMap(),
                    buildSchemaValidLexicalForms(schemaType, irSchema, baseType)
                );
            }
            if (irSchema instanceof StvnSchema.EnumSubsetSchema subsetSchema) {
                boolean allowed = subsetSchema.activeVariants().contains(rawKwText);
                boolean inRoot = subsetSchema.rootEnum().rootVariants().contains(rawKwText);
                return new StvnValueComplianceResult(
                    allowed,
                    allowed ? "Satisfied" : "In Violation",
                    allowed
                        ? "Variant <code>" + escapeHtmlBody(rawKwText) + "</code> is permitted in active enum subset"
                        : appendCoreCodeSuffixHtml(
                            inRoot
                                ? "Variant <code>" + escapeHtmlBody(rawKwText) + "</code> is excluded from active enum subset"
                                : "Variant <code>" + escapeHtmlBody(rawKwText)
                                    + "</code> is not a declared member of governing <code>"
                                    + StvnVocabulary.TYPE_ENUM + "</code>",
                            inRoot ? "E012" : "E028",
                            inRoot ? DiagnosticBag.ERR_CONSTRAINT_VIOLATION : DiagnosticBag.ERR_TYPE_MISMATCH
                        ),
                    Collections.emptyMap(),
                    buildSchemaValidLexicalForms(schemaType, irSchema, baseType)
                );
            }
            if (irSchema instanceof StvnSchema.EnumSchema enumSchema) {
                boolean allowed = enumSchema.rootVariants().contains(rawKwText);
                return new StvnValueComplianceResult(
                    allowed,
                    allowed ? "Satisfied" : "In Violation",
                    allowed
                        ? "Variant <code>" + escapeHtmlBody(rawKwText)
                            + "</code> is a declared member of governing <code>" + StvnVocabulary.TYPE_ENUM + "</code>"
                        : appendCoreCodeSuffixHtml(
                            "Variant <code>" + escapeHtmlBody(rawKwText)
                                + "</code> is not a declared member of governing <code>"
                                + StvnVocabulary.TYPE_ENUM + "</code>",
                            "E028",
                            DiagnosticBag.ERR_TYPE_MISMATCH
                        ),
                    Collections.emptyMap(),
                    buildSchemaValidLexicalForms(schemaType, irSchema, baseType)
                );
            }
            var psiSubset = StvnTypeResolver.resolveEnumSubset(schemaType);
            if (psiSubset != null) {
                boolean allowed = psiSubset.allowedVariants().contains(rawKwText);
                boolean inRoot = psiSubset.rootVariants().contains(rawKwText);
                return new StvnValueComplianceResult(
                    allowed,
                    allowed ? "Satisfied" : "In Violation",
                    allowed
                        ? "Variant <code>" + escapeHtmlBody(rawKwText) + "</code> is permitted in active enum subset"
                        : appendCoreCodeSuffixHtml(
                            inRoot
                                ? "Variant <code>" + escapeHtmlBody(rawKwText) + "</code> is excluded from active enum subset"
                                : "Variant <code>" + escapeHtmlBody(rawKwText)
                                    + "</code> is not a declared member of governing <code>"
                                    + StvnVocabulary.TYPE_ENUM + "</code>",
                            inRoot ? "E012" : "E028",
                            inRoot ? DiagnosticBag.ERR_CONSTRAINT_VIOLATION : DiagnosticBag.ERR_TYPE_MISMATCH
                        ),
                    Collections.emptyMap(),
                    buildSchemaValidLexicalForms(schemaType, irSchema, baseType)
                );
            }
            var psiRootEnum = StvnTypeResolver.resolveRootEnumDef(schemaType);
            if (psiRootEnum != null) {
                boolean allowed = psiRootEnum.getValueKeywordList().stream()
                    .anyMatch(kw -> rawKwText.equals(kw.getText().trim()));
                return new StvnValueComplianceResult(
                    allowed,
                    allowed ? "Satisfied" : "In Violation",
                    allowed
                        ? "Variant <code>" + escapeHtmlBody(rawKwText)
                            + "</code> is a declared member of governing <code>" + StvnVocabulary.TYPE_ENUM + "</code>"
                        : appendCoreCodeSuffixHtml(
                            "Variant <code>" + escapeHtmlBody(rawKwText)
                                + "</code> is not a declared member of governing <code>"
                                + StvnVocabulary.TYPE_ENUM + "</code>",
                            "E028",
                            DiagnosticBag.ERR_TYPE_MISMATCH
                        ),
                    Collections.emptyMap(),
                    buildSchemaValidLexicalForms(schemaType, irSchema, baseType)
                );
            }
            return new StvnValueComplianceResult(
                false,
                "In Violation",
                appendCoreCodeSuffixHtml(
                    "Undeclared value keyword or constant: <code>" + escapeHtmlBody(rawKwText) + "</code>",
                    "E030",
                    DiagnosticBag.ERR_UNDEFINED_CONSTANT
                ),
                Collections.emptyMap(),
                buildSchemaValidLexicalForms(schemaType, irSchema, baseType)
            );
        }

        // 6. Container literal arity and cardinality evaluation
        if (value.getCollectionValue() != null) {
            var coll = value.getCollectionValue();
            SchemaType unwrappedContainerSchema = unwrapMultiHopNominalSchema(schemaType);
            var containerCtor = unwrappedContainerSchema != null ? unwrappedContainerSchema.getSchemaConstructor() : null;
            if (coll.getTupleLiteral() != null) {
                Integer expectedArity = null;
                if (irSchema instanceof StvnSchema.TupleSchema ts) {
                    expectedArity = ts.fieldSchemas().size();
                } else if (containerCtor != null && containerCtor.getProductType() != null) {
                    expectedArity = containerCtor.getProductType().getSchemaTypeList().size();
                }
                if (expectedArity != null) {
                    int actual = coll.getTupleLiteral().getValueList().size();
                    if (actual != expectedArity) {
                        return new StvnValueComplianceResult(
                            false,
                            "Violated",
                            appendCoreCodeSuffixHtml(
                                "Tuple arity mismatch: expected " + expectedArity + " element(s), found " + actual,
                                "E028",
                                DiagnosticBag.ERR_TUPLE_ARITY_MISMATCH
                            ),
                            Collections.emptyMap(),
                            buildSchemaValidLexicalForms(schemaType, irSchema, baseType)
                        );
                    }
                }
            } else if (coll.getListLiteral() != null && irSchema instanceof StvnSchema.SeqSchema sq) {
                var count = BigInteger.valueOf(coll.getListLiteral().getValueList().size());
                if (count.compareTo(sq.minSize()) < 0 || count.compareTo(sq.maxSize()) > 0) {
                    boolean emptyViolation = count.signum() == 0 && sq.minSize().signum() > 0;
                    return new StvnValueComplianceResult(
                        false,
                        "Violated",
                        appendCoreCodeSuffixHtml(
                            "Collection cardinality violation: " + StvnVocabulary.TYPE_SEQ + " contains " + count
                                + " element(s), outside bounds [" + sq.minSize() + ", " + sq.maxSize() + "]",
                            emptyViolation ? "E017" : "E012",
                            emptyViolation ? DiagnosticBag.ERR_COLLECTION_EMPTY_VIOLATION : DiagnosticBag.ERR_CAPACITY_OVERFLOW
                        ),
                        Collections.emptyMap(),
                        buildSchemaValidLexicalForms(schemaType, irSchema, baseType)
                    );
                }
            } else if (coll.getListLiteral() != null && irSchema instanceof StvnSchema.SetSchema st) {
                var count = BigInteger.valueOf(coll.getListLiteral().getValueList().size());
                if (count.compareTo(st.minSize()) < 0 || count.compareTo(st.maxSize()) > 0) {
                    boolean emptyViolation = count.signum() == 0 && st.minSize().signum() > 0;
                    return new StvnValueComplianceResult(
                        false,
                        "Violated",
                        appendCoreCodeSuffixHtml(
                            "Collection cardinality violation: " + StvnVocabulary.TYPE_SET + " contains " + count
                                + " element(s), outside bounds [" + st.minSize() + ", " + st.maxSize() + "]",
                            emptyViolation ? "E017" : "E012",
                            emptyViolation ? DiagnosticBag.ERR_COLLECTION_EMPTY_VIOLATION : DiagnosticBag.ERR_CAPACITY_OVERFLOW
                        ),
                        Collections.emptyMap(),
                        buildSchemaValidLexicalForms(schemaType, irSchema, baseType)
                    );
                }
            } else if (coll.getMapLiteral() != null && irSchema instanceof StvnSchema.MapSchema mp) {
                var count = BigInteger.valueOf(coll.getMapLiteral().getMapEntryList().size());
                if (count.compareTo(mp.minSize()) < 0 || count.compareTo(mp.maxSize()) > 0) {
                    boolean emptyViolation = count.signum() == 0 && mp.minSize().signum() > 0;
                    return new StvnValueComplianceResult(
                        false,
                        "Violated",
                        appendCoreCodeSuffixHtml(
                            "Collection cardinality violation: " + StvnVocabulary.TYPE_MAP + " contains " + count
                                + " entries, outside bounds [" + mp.minSize() + ", " + mp.maxSize() + "]",
                            emptyViolation ? "E017" : "E012",
                            emptyViolation ? DiagnosticBag.ERR_COLLECTION_EMPTY_VIOLATION : DiagnosticBag.ERR_CAPACITY_OVERFLOW
                        ),
                        Collections.emptyMap(),
                        buildSchemaValidLexicalForms(schemaType, irSchema, baseType)
                    );
                }
            } else if (irSchema == null && containerCtor != null && containerCtor.getCollectionType() != null) {
                var lineageMeta = StvnExemplarValueGenerator.extractLineageMetadata(schemaType);
                BigInteger psiMinSize = resolveEffectiveCollectionMinSize(schemaType, null);
                BigInteger psiMaxSize = lineageMeta.containsKey(StvnVocabulary.FACET_KW_MAX_SIZE)
                    ? StvnPsiLiteralEvaluator.resolveBigIntegerOrConst(value, lineageMeta.get(StvnVocabulary.FACET_KW_MAX_SIZE)).orElse(StvnVocabulary.DEFAULT_MAX_SIZE)
                    : StvnVocabulary.DEFAULT_MAX_SIZE;
                BigInteger count = null;
                String collKw = StvnVocabulary.TYPE_SEQ;
                if (coll.getListLiteral() != null) {
                    count = BigInteger.valueOf(coll.getListLiteral().getValueList().size());
                    if (baseType.startsWith(StvnVocabulary.TYPE_SET)) {
                        collKw = StvnVocabulary.TYPE_SET;
                    }
                } else if (coll.getMapLiteral() != null) {
                    count = BigInteger.valueOf(coll.getMapLiteral().getMapEntryList().size());
                    collKw = StvnVocabulary.TYPE_MAP;
                }
                if (count != null && (count.compareTo(psiMinSize) < 0 || count.compareTo(psiMaxSize) > 0)) {
                    boolean emptyViolation = count.signum() == 0 && psiMinSize.signum() > 0;
                    String unitWord = StvnVocabulary.TYPE_MAP.equals(collKw) ? "entries" : "element(s)";
                    return new StvnValueComplianceResult(
                        false,
                        "Violated",
                        appendCoreCodeSuffixHtml(
                            "Collection cardinality violation: " + collKw + " contains " + count
                                + " " + unitWord + ", outside bounds [" + psiMinSize + ", " + psiMaxSize + "]",
                            emptyViolation ? "E017" : "E012",
                            emptyViolation ? DiagnosticBag.ERR_COLLECTION_EMPTY_VIOLATION : DiagnosticBag.ERR_CAPACITY_OVERFLOW
                        ),
                        Collections.emptyMap(),
                        buildSchemaValidLexicalForms(schemaType, irSchema, baseType)
                    );
                }
            }
        }

        return new StvnValueComplianceResult(
            true,
            "Satisfied",
            "Payload value conforms to schema shape",
            Collections.emptyMap(),
            buildSchemaValidLexicalForms(schemaType, irSchema, baseType)
        );
    }

    private static String formatExpectedSlotDescription(
        SchemaType schemaType,
        @Nullable StvnSchema irSchema,
        String baseType
    ) {
        String formattedSchema = StvnTypeResolver.formatSchemaType(schemaType);
        if (formattedSchema.isEmpty()) {
            formattedSchema = baseType;
        }
        if (irSchema instanceof StvnSchema.TimeEpochSchema
                || StvnVocabulary.TYPE_TIME_EPOCH.equals(baseType)) {
            return escapeHtmlBody(formattedSchema) + " integer tick literal";
        }
        return escapeHtmlBody(formattedSchema);
    }

    private static List<String> buildSchemaValidLexicalForms(
        SchemaType schemaType,
        @Nullable StvnSchema irSchema,
        String baseType
    ) {
        if (irSchema instanceof StvnSchema.TimeEpochSchema
                || irSchema instanceof StvnSchema.IntSchema
                || StvnVocabulary.TYPE_TIME_EPOCH.equals(baseType)
                || StvnVocabulary.TYPE_INT.equals(baseType)) {
            return List.of(
                "Decimal: <code>0</code>, <code>42</code>, <code>1000000</code>",
                "Hexadecimal: <code>0x0</code>, <code>0x2A</code>",
                "Binary: <code>0b0</code>, <code>0b101010</code>",
                "Octal: <code>0o0</code>, <code>0o52</code>"
            );
        }
        if (irSchema instanceof StvnSchema.DateTimeSchema
                || StvnVocabulary.TYPE_DATE_TIME.equals(baseType)) {
            return List.of("Simple Quoted: <code>\"...\"</code> (ISO-8601 String)");
        }
        if (irSchema instanceof StvnSchema.StringSchema
                || StvnVocabulary.TYPE_STRING.equals(baseType)) {
            return List.of(
                "Simple Quoted: <code>\"...\"</code>",
                "Verbatim Fenced: <code>\"\"\"[TAG]\\n...\\n[TAG]\"\"\"</code>"
            );
        }
        if (irSchema instanceof StvnSchema.FloatSchema
                || StvnVocabulary.TYPE_FLOAT.equals(baseType)) {
            return List.of(
                "Decimal: <code>0.0</code>, <code>3.14</code>",
                "Scientific: <code>1.0e-5</code>, <code>6.022E23</code>"
            );
        }
        if (irSchema instanceof StvnSchema.BooleanSchema
                || StvnVocabulary.TYPE_BOOLEAN.equals(baseType)) {
            return List.of(
                "Canonical: <code>" + StvnVocabulary.VAL_TRUE + "</code>, <code>" + StvnVocabulary.VAL_FALSE + "</code>",
                "Short Form: <code>" + StvnVocabulary.VAL_TRUE_SHORT + "</code>, <code>" + StvnVocabulary.VAL_FALSE_SHORT + "</code>"
            );
        }
        if (irSchema instanceof StvnSchema.EnumSchema
                || irSchema instanceof StvnSchema.EnumSubsetSchema
                || StvnVocabulary.TYPE_ENUM.equals(baseType)) {
            return List.of("Enum Variant Tag: <code>" + StvnVocabulary.SIGIL_VALUE + "VARIANT</code>");
        }

        SchemaType unwrappedPsi = unwrapMultiHopNominalSchema(schemaType);
        SchemaConstructor ctor = unwrappedPsi != null ? unwrappedPsi.getSchemaConstructor() : null;
        SumType sumPsi = ctor != null ? ctor.getSumType() : null;

        if (irSchema instanceof StvnSchema.UnionSchema || (sumPsi != null && isUnionSumType(sumPsi))) {
            var forms = new ArrayList<String>();
            var psiBranches = sumPsi != null
                ? PsiTreeUtil.getChildrenOfTypeAsList(sumPsi, SchemaType.class)
                : List.<SchemaType>of();
            var irBranches = (irSchema instanceof StvnSchema.UnionSchema us)
                ? us.branchSchemas()
                : List.<StvnSchema>of();
            int count = Math.max(psiBranches.size(), irBranches.size());
            for (int i = 0; i < count; i++) {
                SchemaType bPsi = i < psiBranches.size() ? psiBranches.get(i) : null;
                StvnSchema bIr = i < irBranches.size() ? irBranches.get(i) : null;
                String branchLabel = bPsi != null
                    ? StvnSchemaFormatter.formatSchema(bPsi)
                    : (bIr != null ? StvnSchemaFormatter.formatCleanIrSchema(bIr) : "?");
                String tag = StvnVocabulary.SIGIL_VALUE + (i + 1);
                String exemplar = StvnExemplarValueGenerator.generateHoverExemplar(bPsi, bIr);
                String item = "Branch " + tag + ": <code>" + tag + " " + escapeHtmlBody(branchLabel) + "</code>";
                if (exemplar != null && !exemplar.isBlank()) {
                    item += " (e.g. " + StvnStringEscapeHoverSupport.formatCodeSpanHtml(tag + " " + exemplar) + ")";
                }
                forms.add(item);
            }
            forms.add(
                "Implicit Unambiguous Branch (Rule C): omit <code>" + StvnVocabulary.SIGIL_VALUE
                    + "k</code> when a payload literal uniquely matches a single branch"
            );
            return List.copyOf(forms);
        }

        if (irSchema instanceof StvnSchema.OptionSchema || (sumPsi != null && isOptionSumType(sumPsi))) {
            var psiBranches = sumPsi != null
                ? PsiTreeUtil.getChildrenOfTypeAsList(sumPsi, SchemaType.class)
                : List.<SchemaType>of();
            SchemaType innerPsi = !psiBranches.isEmpty() ? psiBranches.get(0) : null;
            String innerLabel = innerPsi != null ? StvnSchemaFormatter.formatSchema(innerPsi) : "<value>";
            return List.of(
                "Present Variant: <code>" + StvnVocabulary.VAL_SOME + " " + escapeHtmlBody(innerLabel)
                    + "</code> or <code>" + StvnVocabulary.VAL_SOME_SHORT + " " + escapeHtmlBody(innerLabel) + "</code>",
                "Empty Variant: <code>" + StvnVocabulary.VAL_NONE + "</code> or <code>" + StvnVocabulary.VAL_NONE_SHORT + "</code>",
                "Implicit Happy-Path (Rule A): omit <code>" + StvnVocabulary.VAL_SOME + "</code> for non-empty payloads"
            );
        }

        if (irSchema instanceof StvnSchema.EitherSchema || (sumPsi != null && isEitherSumType(sumPsi))) {
            var psiBranches = sumPsi != null
                ? PsiTreeUtil.getChildrenOfTypeAsList(sumPsi, SchemaType.class)
                : List.<SchemaType>of();
            String leftLabel = !psiBranches.isEmpty() ? StvnSchemaFormatter.formatSchema(psiBranches.get(0)) : "<left>";
            String rightLabel = psiBranches.size() >= 2 ? StvnSchemaFormatter.formatSchema(psiBranches.get(1)) : "<right>";
            return List.of(
                "Left Branch (Rule E \u2014 explicit tag required): <code>"
                    + StvnVocabulary.VAL_LEFT + " " + escapeHtmlBody(leftLabel) + "</code> or <code>"
                    + StvnVocabulary.VAL_LEFT_SHORT + " " + escapeHtmlBody(leftLabel) + "</code>",
                "Right Branch: <code>" + StvnVocabulary.VAL_RIGHT + " " + escapeHtmlBody(rightLabel)
                    + "</code> or <code>" + StvnVocabulary.VAL_RIGHT_SHORT + " " + escapeHtmlBody(rightLabel) + "</code>",
                "Implicit Happy-Path (Rule B): omit <code>" + StvnVocabulary.VAL_RIGHT + "</code> for right-branch payloads"
            );
        }

        if (irSchema instanceof StvnSchema.TupleSchema
                || (ctor != null && ctor.getProductType() != null)
                || baseType.startsWith(StvnVocabulary.TYPE_TUPLE)) {
            List<String> slotLabels = new ArrayList<>();
            if (ctor != null && ctor.getProductType() != null) {
                for (var s : ctor.getProductType().getSchemaTypeList()) {
                    slotLabels.add(escapeHtmlBody(StvnSchemaFormatter.formatSchema(s)));
                }
            }
            String slotsRepr = slotLabels.isEmpty() ? "<slot1> <slot2> ..." : String.join(" ", slotLabels);
            return List.of("Positional Product Literal: <code>(" + slotsRepr + ")</code>");
        }

        BigInteger effectiveMinSize = resolveEffectiveCollectionMinSize(schemaType, irSchema);
        boolean allowEmptyLiteral = effectiveMinSize.compareTo(BigInteger.ONE) < 0;

        if (irSchema instanceof StvnSchema.SeqSchema
                || irSchema instanceof StvnSchema.SetSchema
                || baseType.startsWith(StvnVocabulary.TYPE_SEQ)
                || baseType.startsWith(StvnVocabulary.TYPE_SET)) {
            if (!allowEmptyLiteral) {
                return List.of("Bracketed Collection Literal: <code>[&lt;elem1&gt; &lt;elem2&gt; ...]</code>");
            }
            return List.of(
                "Bracketed Collection Literal: <code>[&lt;elem1&gt; &lt;elem2&gt; ...]</code>",
                "Empty Collection Literal: <code>[]</code>"
            );
        }

        if (irSchema instanceof StvnSchema.MapSchema
                || baseType.startsWith(StvnVocabulary.TYPE_MAP)
                || (ctor != null && ctor.getCollectionType() != null)) {
            if (!allowEmptyLiteral) {
                return List.of("Braced Key-Value Map Literal: <code>{ &lt;key1&gt; &lt;val1&gt; ... }</code>");
            }
            return List.of(
                "Braced Key-Value Map Literal: <code>{ &lt;key1&gt; &lt;val1&gt; ... }</code>",
                "Empty Map Literal: <code>{}</code>"
            );
        }

        String fallbackLabel = StvnSchemaFormatter.formatSchema(schemaType);
        return List.of("Schema-Typed Value: <code>" + escapeHtmlBody(fallbackLabel) + "</code>");
    }

    private static boolean resolveTerminalCollectionKeyword(@Nullable SchemaType schemaType, String expectedKeyword) {
        if (schemaType == null) {
            return false;
        }
        SchemaType terminal = StvnExemplarValueGenerator.resolveTerminalSchemaType(schemaType);
        var ctor = terminal.getSchemaConstructor();
        if (ctor == null || ctor.getCollectionType() == null) {
            return false;
        }
        return ctor.getCollectionType().getText().trim().startsWith(expectedKeyword);
    }

    private static BigInteger resolveEffectiveCollectionMinSize(
        @Nullable SchemaType schemaType,
        @Nullable StvnSchema irSchema
    ) {
        StvnSchema cleanIr = unwrapPoisonedSchema(irSchema);
        if (cleanIr == null && schemaType != null) {
            cleanIr = unwrapPoisonedSchema(StvnTypeResolver.resolveIrSchema(schemaType));
        }
        BigInteger resolved = BigInteger.ZERO;
        if (cleanIr instanceof StvnSchema.SeqSchema sq) {
            resolved = sq.minSize();
        } else if (cleanIr instanceof StvnSchema.SetSchema st) {
            resolved = st.minSize();
        } else if (cleanIr instanceof StvnSchema.MapSchema mp) {
            resolved = mp.minSize();
        }
        BigInteger psiMin = resolvePsiLineageMinSize(schemaType);
        if (psiMin != null && psiMin.compareTo(resolved) > 0) {
            resolved = psiMin;
        }
        return resolved;
    }

    private static @Nullable BigInteger resolvePsiLineageMinSize(@Nullable SchemaType schemaType) {
        if (schemaType == null) {
            return null;
        }
        Set<PsiElement> visited = new HashSet<>();
        SchemaType curr = schemaType;
        while (curr != null && visited.add(curr)) {
            BigInteger direct = extractMinSizeFromMetadataMap(curr.getMetadataMap());
            if (direct != null) {
                return direct;
            }
            TypeDefinition enclosingTd = PsiTreeUtil.getParentOfType(curr, TypeDefinition.class);
            if (enclosingTd != null && enclosingTd.getSchemaType() == curr) {
                BigInteger tdMin = extractMinSizeFromMetadataMap(enclosingTd.getMetadataMap());
                if (tdMin != null) {
                    return tdMin;
                }
            }
            var kw = curr.getTypeKeyword();
            var file = curr.getContainingFile();
            if (kw == null || file == null) {
                break;
            }
            String alias = kw.getText().trim();
            TypeDefinition nextTd = StvnTypeReference.resolveTypeDefinitionAtContext(kw, alias);
            if (nextTd == null || !visited.add(nextTd)) {
                break;
            }
            BigInteger nextTdMin = extractMinSizeFromMetadataMap(nextTd.getMetadataMap());
            if (nextTdMin != null) {
                return nextTdMin;
            }
            curr = nextTd.getSchemaType();
        }
        return null;
    }

    private static @Nullable BigInteger extractMinSizeFromMetadataMap(@Nullable MetadataMap metaMap) {
        if (metaMap == null) {
            return null;
        }
        for (var entry : metaMap.getMetadataEntryList()) {
            String txt = entry.getText().trim();
            if (hasExactFacetTag(txt, StvnVocabulary.FACET_KW_MIN_SIZE)) {
                String[] parts = txt.split("\\s+", 2);
                if (parts.length >= 2) {
                    BigInteger val = resolveFacetBigIntegerInContext(entry, parts[1].trim());
                    if (val != null) {
                        return val;
                    }
                }
            }
        }
        return null;
    }

    private static @Nullable BigInteger resolveFacetBigIntegerInContext(PsiElement context, String rawArg) {
        Optional<BigInteger> resolved = StvnPsiLiteralEvaluator.resolveBigIntegerOrConst(context, rawArg);
        if (resolved.isPresent()) {
            return resolved.get();
        }
        if (rawArg.startsWith(StvnVocabulary.SIGIL_VALUE)) {
            for (var vkw : PsiTreeUtil.findChildrenOfType(context, ValueKeyword.class)) {
                if (rawArg.equals(vkw.getText().trim())) {
                    PsiElement constElem = StvnConstantReference.resolveConstantWithContext(vkw);
                    ConstantDefinition cd = StvnPsiUtils.resolveTargetConstantDefinition(constElem);
                    if (cd != null && cd.getValue() != null) {
                        Optional<BigInteger> fromCd = StvnPsiLiteralEvaluator.resolveBigIntegerOrConst(
                            cd.getValue(),
                            cd.getValue().getText()
                        );
                        if (fromCd.isPresent()) {
                            return fromCd.get();
                        }
                    }
                }
            }
            PackageEnclosure pkg = PsiTreeUtil.getParentOfType(context, PackageEnclosure.class);
            if (pkg != null && pkg.getPackagePath() != null && !rawArg.substring(1).contains("/")) {
                String fqni = StvnConstantReference.buildPackageConstantFqni(pkg.getPackagePath().getText().trim(), rawArg);
                return StvnPsiLiteralEvaluator.resolveBigIntegerOrConst(context, fqni).orElse(null);
            }
        }
        return null;
    }

    /**
     * Resolves the exact leaf pure-IR {@link StvnSchema} governing {@code value} and {@code schemaType}
     * without climbing from inline composite child schemas to enclosing {@link TypeDefinition} parents.
     */
    private static @Nullable StvnSchema resolveEffectiveIrSchemaForCompliance(Value value, SchemaType schemaType) {
        return unwrapPoisonedSchema(resolveRawLeafIrSchemaForCompliance(value, schemaType));
    }

    private static @Nullable StvnSchema resolveRawLeafIrSchemaForCompliance(Value value, SchemaType schemaType) {
        var coreVal = StvnTypeResolver.resolveCoreValue(value);
        if (coreVal != null && !(coreVal instanceof StvnValue.StvnErrorValue)) {
            var leafSchema = unwrapTerminalValueSchema(coreVal, schemaType);
            var cleanLeaf = unwrapPoisonedSchema(leafSchema);
            boolean isContainerSchema = cleanLeaf instanceof StvnSchema.TupleSchema
                || cleanLeaf instanceof StvnSchema.SeqSchema
                || cleanLeaf instanceof StvnSchema.SetSchema
                || cleanLeaf instanceof StvnSchema.MapSchema;
            if (leafSchema != null && (!isContainerSchema || value.getCollectionValue() != null)) {
                return leafSchema;
            }
        }

        var kw = schemaType.getTypeKeyword();
        if (kw != null) {
            var target = new StvnTypeReference(kw).resolve();
            var td = StvnPsiUtils.resolveTargetTypeDefinition(target);
            if (td != null) {
                return StvnTypeResolver.resolveNominalIrSchema(td);
            }
        }

        var parentDef = PsiTreeUtil.getParentOfType(schemaType, TypeDefinition.class);
        if (parentDef != null) {
            if (parentDef.getSchemaType() == schemaType) {
                return StvnTypeResolver.resolveNominalIrSchema(parentDef);
            }
            var rootIr = unwrapPoisonedSchema(StvnTypeResolver.resolveNominalIrSchema(parentDef));
            var rootPsi = parentDef.getSchemaType();
            if (rootIr != null && rootPsi != null) {
                var descended = descendChildIrSchema(rootPsi, rootIr, schemaType);
                if (descended != null) {
                    return descended;
                }
            }
        }

        var typeEntry = PsiTreeUtil.getParentOfType(schemaType, TypeEntry.class);
        if (typeEntry != null && typeEntry.getSchemaType() != null) {
            var file = schemaType.getContainingFile();
            if (file != null) {
                var rootTypeOpt = StvnCompiledDocumentCache.getSnapshot(file).rootType();
                if (rootTypeOpt.isPresent()) {
                    var rawRootIr = rootTypeOpt.get();
                    if (typeEntry.getSchemaType() == schemaType) {
                        return rawRootIr;
                    }
                    var rootIr = unwrapPoisonedSchema(rawRootIr);
                    if (rootIr != null) {
                        var descended = descendChildIrSchema(typeEntry.getSchemaType(), rootIr, schemaType);
                        if (descended != null) {
                            return descended;
                        }
                    }
                }
            }
        }
        return null;
    }

    private static @Nullable StvnSchema unwrapPoisonedSchema(@Nullable StvnSchema raw) {
        if (raw instanceof StvnSchema.PoisonedSchema p) {
            return p.bestEffortFallback().orElse(null);
        }
        return raw;
    }

    private static @Nullable StvnSchema unwrapTerminalValueSchema(StvnValue rootVal, SchemaType targetSchemaType) {
        StvnValue curr = rootVal;
        while (true) {
            if (curr instanceof StvnValue.StvnOption opt && opt.value().isPresent()) {
                curr = opt.value().get();
            } else if (curr instanceof StvnValue.StvnEither either) {
                curr = either.value();
            } else if (curr instanceof StvnValue.StvnUnion union) {
                curr = union.value();
            } else {
                return curr.schema();
            }
        }
    }

    private static @Nullable StvnSchema descendChildIrSchema(
            SchemaType rootPsi,
            StvnSchema rootIr,
            SchemaType targetChildPsi
    ) {
        var steps = new ArrayDeque<Integer>();
        PsiElement curr = targetChildPsi;
        while (curr != null && curr != rootPsi) {
            var parent = curr.getParent();
            if (parent instanceof ProductType pt && curr instanceof SchemaType st) {
                int idx = pt.getSchemaTypeList().indexOf(st);
                if (idx < 0) return null;
                steps.push(idx);
                curr = PsiTreeUtil.getParentOfType(pt, SchemaType.class);
            } else if (parent instanceof CollectionType ct && curr instanceof SchemaType st) {
                int idx = ct.getSchemaTypeList().indexOf(st);
                if (idx < 0) return null;
                steps.push(idx);
                curr = PsiTreeUtil.getParentOfType(ct, SchemaType.class);
            } else if (parent instanceof SumType stSum && curr instanceof SchemaType st) {
                var branches = PsiTreeUtil.getChildrenOfTypeAsList(stSum, SchemaType.class);
                int idx = branches.indexOf(st);
                if (idx < 0) return null;
                steps.push(idx);
                curr = PsiTreeUtil.getParentOfType(stSum, SchemaType.class);
            } else {
                curr = parent;
            }
        }
        if (curr != rootPsi) {
            return null;
        }
        StvnSchema active = rootIr;
        while (!steps.isEmpty() && active != null) {
            int idx = steps.pop();
            active = unwrapPoisonedSchema(active);
            active = switch (active) {
                case StvnSchema.TupleSchema ts -> (idx < ts.fieldSchemas().size()) ? ts.fieldSchemas().get(idx) : null;
                case StvnSchema.SeqSchema sq -> (idx == 0) ? sq.elementSchema() : null;
                case StvnSchema.SetSchema st -> (idx == 0) ? st.elementSchema() : null;
                case StvnSchema.MapSchema mp -> (idx == 0) ? mp.keySchema() : (idx == 1 ? mp.valueSchema() : null);
                case StvnSchema.OptionSchema op -> (idx == 0) ? op.valueSchema() : null;
                case StvnSchema.EitherSchema ei -> (idx == 0) ? ei.leftSchema() : (idx == 1 ? ei.rightSchema() : null);
                case StvnSchema.UnionSchema un -> (idx < un.branchSchemas().size()) ? un.branchSchemas().get(idx) : null;
                case null, default -> null;
            };
        }
        return active;
    }

    /**
     * Evaluates a {@code :DateTime} string literal against Core's unified tripartite validator
     * and optional {@code [#minIncl, #maxExcl)} instant interval bounds.
     */
    private static StvnValueComplianceResult evaluateDateTimeLiteralCompliance(
            Value value,
            SchemaType schemaType,
            @Nullable StvnSchema irSchema
    ) {
        var forms = List.of("Simple Quoted: <code>\"...\"</code> (ISO-8601 String)");
        var strLit = value.getStringLiteral();
        var rawText = strLit != null ? strLit.getText().trim() : value.getText().trim();

        StvnSchema.DateTimeMode mode = null;
        String minInclIso = null;
        String maxExclIso = null;

        if (irSchema instanceof StvnSchema.DateTimeSchema dtSchema) {
            mode = dtSchema.mode();
            minInclIso = dtSchema.explicitMinInclIso().orElse(null);
            maxExclIso = dtSchema.explicitMaxExclIso().orElse(null);
        }

        if (mode == null) {
            mode = extractDateTimeModeFromPsiChain(schemaType, new HashSet<>());
        }
        var localMin = extractStringMetadataBound(schemaType, StvnVocabulary.FACET_KW_MIN_INCL, new HashSet<>());
        var localMax = extractStringMetadataBound(schemaType, StvnVocabulary.FACET_KW_MAX_EXCL, new HashSet<>());
        if (minInclIso == null) minInclIso = localMin;
        if (maxExclIso == null) maxExclIso = localMax;

        if (mode == null) {
            return new StvnValueComplianceResult(
                false,
                "Violated",
                appendCoreCodeSuffixHtml(
                    "Temporal type <code>" + StvnVocabulary.TYPE_DATE_TIME + "</code> requires an explicit mode facet: <code>"
                        + StvnVocabulary.FACET_KW_OFFSET + "</code>, <code>"
                        + StvnVocabulary.FACET_KW_ZONED + "</code>, or <code>"
                        + StvnVocabulary.FACET_KW_AUDITED + "</code>",
                    "E008",
                    DiagnosticBag.ERR_DATETIME_MODE_INVALID
                ),
                Collections.emptyMap(),
                forms
            );
        }

        if (!rawText.startsWith("\"\"\"") && StvnPsiLiteralEvaluator.decodeStringLiteral(rawText, false).isEmpty()) {
            List<String> containedHtmlErrors = collectContainedCompilerErrorHtmlItems(value, null);
            if (!containedHtmlErrors.isEmpty()) {
                return new StvnValueComplianceResult(
                    false,
                    "Violated",
                    formatMultiViolationMessagesHtml(containedHtmlErrors),
                    Collections.emptyMap(),
                    forms
                );
            }
        }

        var failureOpt = StvnCompiler.validateDateTimeLiteral(rawText, mode);
        if (failureOpt.isPresent()) {
            var failure = failureOpt.get();
            return new StvnValueComplianceResult(
                false,
                "Violated",
                escapeHtmlBody(
                    StvnDiagnosticFormatter.formatCore(
                        failure.message(),
                        failure.canonicalCode(),
                        failure.symbolicId()
                    )
                ),
                Collections.emptyMap(),
                forms
            );
        }

        String cleanIso = StvnPsiLiteralEvaluator.decodeStringLiteral(rawText, false).orElse(null);
        if (cleanIso != null && (minInclIso != null || maxExclIso != null)) {
            Instant actualInst = parseValidatedDateTimeInstant(cleanIso, mode);
            if (actualInst != null) {
                if (minInclIso != null) {
                    Instant minInst = parseValidatedDateTimeInstant(minInclIso, mode);
                    if (minInst != null && actualInst.isBefore(minInst)) {
                        String rangeDesc = "[" + minInclIso + ", " + (maxExclIso != null ? maxExclIso : "+infinity") + ")";
                        return new StvnValueComplianceResult(
                            false,
                            "Violated",
                            appendCoreCodeSuffixHtml(
                                escapeHtmlBody("Timestamp '" + cleanIso + "' is below minimum inclusive bound '" + minInclIso + "' for interval " + rangeDesc),
                                "E012",
                                DiagnosticBag.ERR_CONSTRAINT_VIOLATION
                            ),
                            Collections.emptyMap(),
                            forms
                        );
                    }
                }
                if (maxExclIso != null) {
                    Instant maxInst = parseValidatedDateTimeInstant(maxExclIso, mode);
                    if (maxInst != null && !actualInst.isBefore(maxInst)) {
                        String rangeDesc = "[" + (minInclIso != null ? minInclIso : "-infinity") + ", " + maxExclIso + ")";
                        return new StvnValueComplianceResult(
                            false,
                            "Violated",
                            appendCoreCodeSuffixHtml(
                                escapeHtmlBody("Timestamp '" + cleanIso + "' meets or exceeds exclusive upper bound '" + maxExclIso + "' for interval " + rangeDesc),
                                "E012",
                                DiagnosticBag.ERR_CONSTRAINT_VIOLATION
                            ),
                            Collections.emptyMap(),
                            forms
                        );
                    }
                }
            }
        }

        String modeClause = switch (mode) {
            case OFFSET -> "{ " + StvnVocabulary.FACET_KW_OFFSET + " } " + StvnVocabulary.TYPE_DATE_TIME + " (YYYY-MM-DDTHH:mm:ss[.fraction](Z|±HH:mm))";
            case ZONED -> "{ " + StvnVocabulary.FACET_KW_ZONED + " } " + StvnVocabulary.TYPE_DATE_TIME + " (YYYY-MM-DDTHH:mm:ss[.fraction][Region/City])";
            case AUDITED -> "{ " + StvnVocabulary.FACET_KW_AUDITED + " } " + StvnVocabulary.TYPE_DATE_TIME + " (YYYY-MM-DDTHH:mm:ss[.fraction](Z|±HH:mm)[Region/City])";
        };
        String explanation = (minInclIso != null || maxExclIso != null)
            ? "Timestamp conforms to <code>" + modeClause + "</code> and interval <code>["
                + (minInclIso != null ? escapeHtmlBody(minInclIso) : "-infinity") + ", "
                + (maxExclIso != null ? escapeHtmlBody(maxExclIso) : "+infinity") + ")</code>"
            : "Timestamp conforms to <code>" + modeClause + "</code>";

        return new StvnValueComplianceResult(true, "Satisfied", explanation, Collections.emptyMap(), forms);
    }

    private static StvnSchema.@Nullable DateTimeMode extractDateTimeModeFromPsiChain(
            @Nullable SchemaType schemaType,
            Set<String> visited
    ) {
        if (schemaType == null) return null;
        var flag = StvnTypeResolver.extractDateTimeModeFlagFromSchemaType(schemaType);
        if (StvnVocabulary.FACET_KW_OFFSET.equals(flag)) return StvnSchema.DateTimeMode.OFFSET;
        if (StvnVocabulary.FACET_KW_ZONED.equals(flag)) return StvnSchema.DateTimeMode.ZONED;
        if (StvnVocabulary.FACET_KW_AUDITED.equals(flag)) return StvnSchema.DateTimeMode.AUDITED;

        var kw = schemaType.getTypeKeyword();
        if (kw != null) {
            var alias = kw.getText().trim();
            if (visited.add(alias)) {
                var td = StvnTypeReference.resolveTypeDefinitionAtContext(kw, alias);
                if (td != null) {
                    if (td.getMetadataMap() != null) {
                        for (var entry : td.getMetadataMap().getMetadataEntryList()) {
                            var txt = entry.getText().trim();
                            if (StvnVocabulary.FACET_KW_OFFSET.equals(txt)) return StvnSchema.DateTimeMode.OFFSET;
                            if (StvnVocabulary.FACET_KW_ZONED.equals(txt)) return StvnSchema.DateTimeMode.ZONED;
                            if (StvnVocabulary.FACET_KW_AUDITED.equals(txt)) return StvnSchema.DateTimeMode.AUDITED;
                        }
                    }
                    if (td.getSchemaType() != null) {
                        return extractDateTimeModeFromPsiChain(td.getSchemaType(), visited);
                    }
                }
            }
        }
        return null;
    }

    private static @Nullable String extractStringMetadataBound(
            @Nullable SchemaType schemaType,
            String facetKw,
            Set<String> visited
    ) {
        if (schemaType == null) return null;
        var meta = schemaType.getMetadataMap();
        if (meta != null) {
            for (var entry : meta.getMetadataEntryList()) {
                var text = entry.getText().trim();
                if (text.startsWith(facetKw + " ") || text.startsWith(facetKw + "\"")) {
                    var rest = text.substring(facetKw.length()).trim();
                    var resolved = StvnPsiLiteralEvaluator.resolveStringOrConst(entry, rest, false);
                    if (resolved.isPresent()) {
                        return resolved.get();
                    }
                }
            }
        }
        var kw = schemaType.getTypeKeyword();
        if (kw != null) {
            var alias = kw.getText().trim();
            if (visited.add(alias)) {
                var td = StvnTypeReference.resolveTypeDefinitionAtContext(kw, alias);
                if (td != null && td.getSchemaType() != null) {
                    return extractStringMetadataBound(td.getSchemaType(), facetKw, visited);
                }
            }
        }
        return null;
    }

    private static @Nullable Instant parseValidatedDateTimeInstant(String iso, StvnSchema.DateTimeMode mode) {
        try {
            int bracketIdx = iso.indexOf('[');
            if (bracketIdx < 0) {
                return OffsetDateTime.parse(iso).toInstant();
            }
            if (mode == StvnSchema.DateTimeMode.AUDITED) {
                return ZonedDateTime.parse(iso).toInstant();
            }
            String localPart = iso.substring(0, bracketIdx);
            String zonePart = iso.substring(bracketIdx + 1, iso.length() - 1);
            return LocalDateTime.parse(localPart)
                .atZone(ZoneId.of(zonePart))
                .withEarlierOffsetAtOverlap()
                .toInstant();
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private static String escapeHtmlBody(String raw) {
        return raw
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;");
    }

    /**
     * Extracts full structural resolution trace from root down to primitive representations,
     * strictly enforcing a depth ceiling ({@code <= 16}) and cycle detection to eliminate recursion risks.
     */
    private static @NotNull List<String> extractRootStructuralTrace(SchemaType rootSchema, int depth, Set<String> visited) {
        var trace = new ArrayList<String>();
        if (depth > 16) {
            trace.add(StvnSchemaFormatter.formatSchema(rootSchema) + " (Max Depth Reached)");
            return trace;
        }

        var currentSig = StvnSchemaFormatter.formatSchema(rootSchema);
        trace.add(currentSig);

        var kw = rootSchema.getTypeKeyword();
        if (kw != null) {
            var typeName = kw.getText().trim();
            if (visited.contains(typeName)) {
                trace.add(typeName + " (Recursive Nominal Type)");
                return trace;
            }
            visited.add(typeName);
            var td = StvnTypeReference.resolveTypeDefinitionAtContext(kw, typeName);
            if (td != null && td.getSchemaType() != null) {
                var childTrace = extractRootStructuralTrace(td.getSchemaType(), depth + 1, new HashSet<>(visited));
                trace.addAll(childTrace);
            }
            return trace;
        }

        var constructor = rootSchema.getSchemaConstructor();
        if (constructor != null && constructor.getCollectionType() != null) {
            var coll = constructor.getCollectionType();
            var inner = coll.getSchemaTypeList();
            if (!inner.isEmpty()) {
                var first = coll.getFirstChild();
                var collName = first != null ? first.getText().trim() : StvnVocabulary.TYPE_SEQ;
                var childTrace = extractRootStructuralTrace(inner.get(0), depth + 1, new HashSet<>(visited));
                for (int i = 1; i < childTrace.size(); i++) {
                    trace.add(collName + "( " + childTrace.get(i) + " )");
                }
            }
        }
        return trace;
    }

    /**
     * Extracts human-readable constraint summaries for composite slot projections in canonical 5-tier order.
     */
    private static @NotNull String extractConstraintsSummary(SchemaType schema) {
        var metaMap = schema.getMetadataMap();
        var collectedEntries = new ArrayList<MetadataEntry>();
        if (metaMap != null) {
            collectedEntries.addAll(metaMap.getMetadataEntryList());
        }
        var kw = schema.getTypeKeyword();
        if (kw != null) {
            var td = StvnTypeReference.resolveTypeDefinitionAtContext(kw, kw.getText().trim());
            if (td != null && td.getMetadataMap() != null) {
                collectedEntries.addAll(td.getMetadataMap().getMetadataEntryList());
            }
        }
        if (collectedEntries.isEmpty()) {
            return "<i>None</i>";
        }
        collectedEntries.sort(java.util.Comparator.comparingInt(StvnSchemaFormatter::resolveEntryFacetRank));
        var facets = new ArrayList<String>(collectedEntries.size());
        for (var entry : collectedEntries) {
            String clean = StvnSchemaFormatter.formatSanitizedMetadataEntry(entry, false);
            if (!clean.isEmpty()) {
                facets.add("<code>" + escapeHtmlBody(clean) + "</code>");
            }
        }
        return facets.isEmpty() ? "<i>None</i>" : String.join(" ", facets);
    }

    /**
     * Extracts all active facet tags from a type definition's local metadata and resolved constraints.
     */
    private static @NotNull Set<String> extractActiveFacetTags(TypeDefinition typeDef) {
        var tags = new HashSet<String>();
        collectDeclaredFacetTagsFromTypeDef(typeDef, tags);

        var keyword = typeDef.getTypeKeyword();
        var trace = (keyword != null) ? StvnTypeReference.extractResolutionTrace(keyword) : List.<String>of();
        var file = typeDef.getContainingFile();
        if (file != null) {
            for (int i = 1; i < trace.size(); i++) {
                var alias = trace.get(i);
                if (alias.startsWith(StvnVocabulary.SIGIL_TYPIC)) {
                    var ancestorTypeDef = StvnTypeReference.resolveTypeDefinitionAtContext(typeDef, alias);
                    if (ancestorTypeDef != null) {
                        collectDeclaredFacetTagsFromTypeDef(ancestorTypeDef, tags);
                    }
                }
            }
        }

        var rawIr = StvnTypeResolver.resolveNominalIrSchema(typeDef);
        var irSchema = (rawIr instanceof StvnSchema.PoisonedSchema p)
            ? p.bestEffortFallback().orElse(null)
            : rawIr;
        var baseType = irSchema != null ? StvnSchemaFormatter.formatCleanIrSchema(irSchema) : null;
        if (baseType == null && typeDef.getSchemaType() != null) {
            baseType = StvnTypeResolver.formatSchemaType(typeDef.getSchemaType());
        }
        boolean isCtor = isConstructorBaseType(baseType);
        boolean isNominalDerivation = typeDef.getSchemaType() != null && typeDef.getSchemaType().getTypeKeyword() != null;

        if (irSchema != null) {
            switch (irSchema) {
                case StvnSchema.IntSchema i -> {
                    if (isNominalDerivation || i.unsigned()) tags.add(StvnVocabulary.FACET_KW_UNSIGNED);
                    if (isNominalDerivation || !i.bitWidth().equals(StvnVocabulary.DEFAULT_INT_BIT_WIDTH)) tags.add(StvnVocabulary.FACET_KW_SIZE);
                    if (i.explicitMinIncl().isPresent()) tags.add(StvnVocabulary.FACET_KW_MIN_INCL);
                    if (i.explicitMaxExcl().isPresent()) tags.add(StvnVocabulary.FACET_KW_MAX_EXCL);
                }
                case StvnSchema.FloatSchema f -> {
                    if (isNominalDerivation) {
                        tags.add(StvnVocabulary.FACET_KW_EXACT);
                        tags.add(StvnVocabulary.FACET_KW_SIZE);
                    }
                    if (f.representation() == StvnSchema.FloatRepresentation.EXACT_DECIMAL) {
                        tags.add(StvnVocabulary.FACET_KW_EXACT);
                        if (isNominalDerivation || !f.exactMaxDigits().equals(StvnVocabulary.DEFAULT_MAX_SIZE)) {
                            tags.add(StvnVocabulary.FACET_KW_MAX_SIZE);
                        }
                    } else if (f.representation() == StvnSchema.FloatRepresentation.IEEE_32) {
                        tags.add(StvnVocabulary.FACET_KW_SIZE);
                    }
                    f.lowerBound().ifPresent(lb -> tags.add(
                        lb.kind() == StvnSchema.BoundKind.INCLUSIVE ? StvnVocabulary.FACET_KW_MIN_INCL : StvnVocabulary.FACET_KW_MIN_EXCL));
                    f.upperBound().ifPresent(ub -> tags.add(
                        ub.kind() == StvnSchema.BoundKind.INCLUSIVE ? StvnVocabulary.FACET_KW_MAX_INCL : StvnVocabulary.FACET_KW_MAX_EXCL));
                }
                case StvnSchema.StringSchema s -> {
                    if (isNominalDerivation || !s.minSize().equals(BigInteger.ZERO)) tags.add(StvnVocabulary.FACET_KW_MIN_SIZE);
                    if (isNominalDerivation || !s.maxSize().equals(StvnVocabulary.DEFAULT_MAX_SIZE)) tags.add(StvnVocabulary.FACET_KW_MAX_SIZE);
                    if (s.rawRegexPattern().isPresent()) tags.add(StvnVocabulary.FACET_KW_REGEX);
                    if (s.preserveIndent()) tags.add(StvnVocabulary.FACET_KW_PRESERVE_INDENT);
                    s.lowerBound().ifPresent(lb -> tags.add(
                        lb.kind() == StvnSchema.BoundKind.INCLUSIVE ? StvnVocabulary.FACET_KW_MIN_INCL : StvnVocabulary.FACET_KW_MIN_EXCL));
                    s.upperBound().ifPresent(ub -> tags.add(
                        ub.kind() == StvnSchema.BoundKind.INCLUSIVE ? StvnVocabulary.FACET_KW_MAX_INCL : StvnVocabulary.FACET_KW_MAX_EXCL));
                }
                case StvnSchema.TimeEpochSchema te -> {
                    tags.add(StvnVocabulary.SIGIL_VALUE + te.scale().name().toLowerCase(Locale.ROOT));
                    if (te.explicitMinIncl().isPresent()) tags.add(StvnVocabulary.FACET_KW_MIN_INCL);
                    if (te.explicitMaxExcl().isPresent()) tags.add(StvnVocabulary.FACET_KW_MAX_EXCL);
                }
                case StvnSchema.DateTimeSchema dt -> {
                    switch (dt.mode()) {
                        case OFFSET -> tags.add(StvnVocabulary.FACET_KW_OFFSET);
                        case ZONED -> tags.add(StvnVocabulary.FACET_KW_ZONED);
                        case AUDITED -> tags.add(StvnVocabulary.FACET_KW_AUDITED);
                    }
                    if (dt.explicitMinInclIso().isPresent()) tags.add(StvnVocabulary.FACET_KW_MIN_INCL);
                    if (dt.explicitMaxExclIso().isPresent()) tags.add(StvnVocabulary.FACET_KW_MAX_EXCL);
                }
                case StvnSchema.SeqSchema sq -> {
                    if (isNominalDerivation || !sq.minSize().equals(BigInteger.ZERO)) tags.add(StvnVocabulary.FACET_KW_MIN_SIZE);
                    if (isNominalDerivation || !sq.maxSize().equals(StvnVocabulary.DEFAULT_MAX_SIZE)) tags.add(StvnVocabulary.FACET_KW_MAX_SIZE);
                }
                case StvnSchema.SetSchema st -> {
                    if (isNominalDerivation || !st.minSize().equals(BigInteger.ZERO)) tags.add(StvnVocabulary.FACET_KW_MIN_SIZE);
                    if (isNominalDerivation || !st.maxSize().equals(StvnVocabulary.DEFAULT_MAX_SIZE)) tags.add(StvnVocabulary.FACET_KW_MAX_SIZE);
                }
                case StvnSchema.MapSchema mp -> {
                    if (isNominalDerivation || mp.invertible()) tags.add(StvnVocabulary.FACET_KW_INVERTIBLE);
                    if (isNominalDerivation || !mp.minSize().equals(BigInteger.ZERO)) tags.add(StvnVocabulary.FACET_KW_MIN_SIZE);
                    if (isNominalDerivation || !mp.maxSize().equals(StvnVocabulary.DEFAULT_MAX_SIZE)) tags.add(StvnVocabulary.FACET_KW_MAX_SIZE);
                }
                default -> {
                }
            }
        } else if (isNominalDerivation && baseType != null) {
            if (baseType.startsWith(StvnVocabulary.TYPE_STRING)
                    || baseType.startsWith(StvnVocabulary.TYPE_SEQ)
                    || baseType.startsWith(StvnVocabulary.TYPE_SET)
                    || baseType.startsWith(StvnVocabulary.TYPE_MAP)) {
                tags.add(StvnVocabulary.FACET_KW_MIN_SIZE);
                tags.add(StvnVocabulary.FACET_KW_MAX_SIZE);
            }
            if (baseType.startsWith(StvnVocabulary.TYPE_MAP)) {
                tags.add(StvnVocabulary.FACET_KW_INVERTIBLE);
            }
        }
        if (baseType != null && !StvnMetadataRegistry.getSupportedFacets(baseType).isEmpty() && !isCtor) {
            tags.add(StvnVocabulary.FACET_KW_EQUATABLE);
            tags.add(StvnVocabulary.FACET_KW_COMPARABLE);
        }
        return tags;
    }

    private static void collectDeclaredFacetTagsFromTypeDef(TypeDefinition typeDef, Set<String> tags) {
        var metaMap = typeDef.getMetadataMap();
        if (metaMap != null) {
            for (var entry : metaMap.getMetadataEntryList()) {
                var parts = entry.getText().trim().split("\\s+");
                if (parts.length > 0 && !parts[0].isEmpty()) {
                    tags.add(parts[0]);
                }
            }
        }
        if (typeDef.getSchemaType() != null && typeDef.getSchemaType().getMetadataMap() != null) {
            for (var entry : typeDef.getSchemaType().getMetadataMap().getMetadataEntryList()) {
                var parts = entry.getText().trim().split("\\s+");
                if (parts.length > 0 && !parts[0].isEmpty()) {
                    tags.add(parts[0]);
                }
            }
        }
    }

    private static boolean isConstructorBaseType(@Nullable String baseType) {
        if (baseType == null) return false;
        return baseType.startsWith(StvnVocabulary.TYPE_TUPLE)
                || baseType.startsWith(StvnVocabulary.TYPE_SEQ)
                || baseType.startsWith(StvnVocabulary.TYPE_SET)
                || baseType.startsWith(StvnVocabulary.TYPE_MAP)
                || baseType.startsWith(StvnVocabulary.TYPE_UNION)
                || baseType.startsWith(StvnVocabulary.TYPE_EITHER)
                || baseType.startsWith(StvnVocabulary.TYPE_OPTION)
                || baseType.startsWith(StvnVocabulary.TYPE_ENUM);
    }

    /**
     * Appends valid canonical alternative lexical representations to Zone 3 content.
     */
    private static void appendValidLexicalForms(StringBuilder sb, String baseType) {
        if (StvnVocabulary.TYPE_INT.equals(baseType)) {
            sb.append("<b>Valid Lexical Forms:</b> Decimal (<code>42</code>), Hex (<code>0x2A</code>), Binary (<code>0b101010</code>), Octal (<code>0o52</code>).<br/>");
        } else if (StvnVocabulary.TYPE_FLOAT.equals(baseType)) {
            sb.append("<b>Valid Lexical Forms:</b> Standard decimal (<code>3.14159</code>), Negative (<code>-0.5</code>), Scientific (<code>1.0e-5</code>).<br/>");
        } else if (StvnVocabulary.TYPE_STRING.equals(baseType)) {
            sb.append("<b>Valid Lexical Forms:</b> Simple quoted (<code>\"text\"</code>), Verbatim fenced (<code>\"\"\"[TAG]...[TAG]\"\"\"</code>).<br/>");
        } else if (StvnVocabulary.TYPE_BOOLEAN.equals(baseType)) {
            sb.append("<b>Valid Lexical Forms:</b> <code>#TRUE</code>, <code>#FALSE</code>, <code>#T</code>, <code>#F</code>.<br/>");
        } else if (StvnVocabulary.TYPE_TIME_EPOCH.equals(baseType)) {
            sb.append("<b>Valid Lexical Forms:</b> Integer ticks matching scale flag (e.g. <code>1704067200</code> for <code>#s</code>).<br/>");
        } else if (StvnVocabulary.TYPE_DATE_TIME.equals(baseType)) {
            sb.append("<b>Valid Lexical Forms:</b> ISO-8601 timestamps (e.g. <code>\"2026-03-15T08:00:00Z\"</code>).<br/>");
        }
    }

    private record UnionVariantHoverContext(
        String governingSchema,
        @Nullable SchemaType branchSchema,
        @Nullable Value payloadValue
    ) {}

    private static @Nullable UnionVariantHoverContext resolveUnionVariantHoverContext(Value value, @Nullable PsiElement originalElement) {
        ExplicitUnionValue union = null;
        Value payloadVal = null;
        if (value.getExplicitUnionValue() != null) {
            union = value.getExplicitUnionValue();
            payloadVal = union.getValue();
        } else if (originalElement != null && originalElement.getParent() instanceof ExplicitUnionValue origUnion) {
            union = origUnion;
            payloadVal = origUnion.getValue();
        }
        if (union == null && value.getParent() instanceof ExplicitUnionValue pUnion && value.getCollectionValue() == null) {
            union = pUnion;
            payloadVal = value;
        }

        if (union == null) {
            return null;
        }

        var outerVal = PsiTreeUtil.getParentOfType(union, Value.class);
        if (outerVal == null && union.getParent() instanceof Value pVal) {
            outerVal = pVal;
        }
        if (outerVal == null) {
            return null;
        }
        if (findEnclosingSlotRootValue(outerVal) != outerVal) {
            return null;
        }

        var info = StvnTypeResolver.resolveBaseTypeInfo(outerVal);
        if (info == null || info.getSchema() == null) {
            return null;
        }

        var unionSchema = info.getSchema();
        if (unionSchema.getTypeKeyword() != null && outerVal.getContainingFile() != null) {
            var kw = unionSchema.getTypeKeyword();
            var governingAlias = kw.getText().trim();
            var governingIr = StvnTypeResolver.resolveIrSchemaAtContext(kw, governingAlias);
            if (governingIr instanceof StvnSchema.PoisonedSchema poisoned && poisoned.isUngrounded()) {
                return null;
            }
        }
        var nominalUnion = StvnTypeResolver.resolveNominalSchema(unionSchema);
        var schemaToInspect = (nominalUnion != null) ? nominalUnion : unionSchema;
        var ctor = schemaToInspect.getSchemaConstructor();
        if (ctor == null || ctor.getSumType() == null) {
            return null;
        }

        var branches = PsiTreeUtil.getChildrenOfTypeAsList(ctor.getSumType(), SchemaType.class);
        if (branches.size() < 2) {
            return null;
        }
        var tagPrefix = union.getUnionTagPrefix();
        if (tagPrefix == null || !tagPrefix.getText().startsWith(StvnVocabulary.SIGIL_VALUE)) {
            return null;
        }

        int branchIdx = StvnPsiLiteralEvaluator.resolveZeroBasedUnionBranchIndex(tagPrefix.getText().trim(), branches.size()).orElse(-1);
        if (branchIdx < 0) {
            return null;
        }

        var branchSchema = branches.get(branchIdx);
        if (branchSchema.getTypeKeyword() != null || isCoproductSumSchemaType(branchSchema)) {
            return null;
        }
        if (unionSchema.getTypeKeyword() == null) {
            return null;
        }
        var nominalName = unionSchema.getTypeKeyword().getText().trim();

        // Format branch representation: ({ #size 32 } :Float) or (:Float)
        var branchRepr = StvnSchemaFormatter.formatSchema(branchSchema);
        if (branchRepr.isEmpty()) {
            branchRepr = "?";
        }
        var governingSchemaStr = nominalName + " " + tagPrefix.getText().trim() + " (" + branchRepr + ")";

        return new UnionVariantHoverContext(governingSchemaStr, branchSchema, payloadVal);
    }

    /**
     * Positional slot projection descriptor for composite product schemas.
     *
     * @param index              0-based positional slot index
     * @param declaredSchema     formatted declared slot schema
     * @param baseType           resolved underlying base type label
     * @param constraintsSummary HTML-formatted summary of active slot constraints
     */
    public record StvnSlotProjection(
        int index,
        String declaredSchema,
        String baseType,
        String constraintsSummary
    ) {}

    /**
     * Compliance evaluation summary for a payload value against its governing schema.
     *
     * @param isSatisfied          {@code true} when all schema bounds and patterns hold
     * @param statusLabel          badge label ({@code Satisfied}, {@code Satisfied (Precision Loss)}, {@code Violated}, or {@code In Violation})
     * @param detailExplanation    human-readable compliance summary
     * @param evaluatedConstraints evaluated constraint key-value map
     * @param validLexicalForms    HTML list items illustrating valid alternative lexical forms
     */
    public record StvnValueComplianceResult(
        boolean isSatisfied,
        String statusLabel,
        String detailExplanation,
        Map<String, String> evaluatedConstraints,
        List<String> validLexicalForms
    ) {}
}
