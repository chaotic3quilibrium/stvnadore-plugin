package org.stvnadore.plugin.browser;

import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.util.PsiTreeUtil;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.stvnadore.core.StvnVocabulary;
import org.stvnadore.core.ir.StvnDefsCatalog;
import org.stvnadore.core.ir.StvnValue;
import org.stvnadore.plugin.StvnDefinitionsFile;
import org.stvnadore.plugin.StvnDefsIncludeFile;
import org.stvnadore.plugin.ir.StvnCompiledDocumentCache;
import org.stvnadore.plugin.psi.StvnMapEntryPsiUtil;
import org.stvnadore.plugin.psi.StvnPsiLiteralEvaluator;
import org.stvnadore.plugin.psi.StvnPsiUtils;
import org.stvnadore.plugin.psi.StvnSchemaFormatter;
import org.stvnadore.plugin.reference.StvnConstantReference;
import org.stvnadore.plugin.reference.StvnPreludeBridge;
import org.stvnadore.plugin.reference.StvnTypeReference;
import org.stvnadore.plugin.reference.StvnTypeResolver;
import org.stvnadore.plugin.settings.StvnProjectSettings;
import org.stvnadore.plugin.util.StvnMetaTemplateUtil;
import org.stvnadore.psi.BodyEntry;
import org.stvnadore.psi.CollectionType;
import org.stvnadore.psi.CollectionValue;
import org.stvnadore.psi.ConstantDefinition;
import org.stvnadore.psi.EnumDef;
import org.stvnadore.psi.ExplicitEitherValue;
import org.stvnadore.psi.ExplicitOptionValue;
import org.stvnadore.psi.ExplicitUnionValue;
import org.stvnadore.psi.IncludeElement;
import org.stvnadore.psi.ListLiteral;
import org.stvnadore.psi.MapEntry;
import org.stvnadore.psi.MapLiteral;
import org.stvnadore.psi.MetaEntry;
import org.stvnadore.psi.MetaKindFacet;
import org.stvnadore.psi.MetadataMap;
import org.stvnadore.psi.NestedPackageIllegal;
import org.stvnadore.psi.PackageEnclosure;
import org.stvnadore.psi.ProductType;
import org.stvnadore.psi.SchemaConstructor;
import org.stvnadore.psi.SchemaType;
import org.stvnadore.psi.StvnTypes;
import org.stvnadore.psi.SumType;
import org.stvnadore.psi.TupleLiteral;
import org.stvnadore.psi.TypeDefinition;
import org.stvnadore.psi.TypeEntry;
import org.stvnadore.psi.TypeKeyword;
import org.stvnadore.psi.UseElement;
import org.stvnadore.psi.UseMapAlias;
import org.stvnadore.psi.UseStmt;
import org.stvnadore.psi.Value;
import org.stvnadore.psi.ValueKeyword;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Collects 5-column namespace dependency closures across {@code :defs}, {@code :type}, and {@code :body} scopes
 * with unified bottom-up VOP constructive {@code Use Depth}, configurable {@code :type} granularity, and
 * instantiated {@code :body} branch pruning.
 */
@NullMarked
public final class StvnNamespaceSymbolCollector {

    /**
     * Immutable precomputed snapshot of all three namespace dependency scopes, direct {@code :type} references,
     * standard library prelude entries, root section availability flags, and {@code :body} timeout metadata
     * for instant EDT switching.
     *
     * @param entriesByScope       map from {@link StvnNamespaceScope} to canonically ordered symbol entries
     *                             (where {@link StvnNamespaceScope#TYPE} stores Option A full schema closure)
     * @param directTypeEntries    Option B direct nominal {@code :Type} and inline facet {@code #CONST} entries
     *                             written directly in the root {@code :type} clause
     * @param preludeEntries       canonical standard library prelude type and constant entries
     * @param hasTypeSection       {@code true} when the document declares a primary root {@code :type} section
     * @param hasBodySection       {@code true} when the document declares a primary root {@code :body} section
     * @param bodyClosureTimedOut  {@code true} when instantiated {@code :body} analysis hit {@code bodyClosureTimeoutMs}
     *                             and emitted the sound conservative upper-bound fallback
     * @param bodyClosureTimeoutMs configured {@code :body} analysis wall-clock limit in milliseconds
     */
    public record StvnNamespaceSnapshot(
        Map<StvnNamespaceScope, List<StvnNamespaceSymbolEntry>> entriesByScope,
        List<StvnNamespaceSymbolEntry> directTypeEntries,
        List<StvnNamespaceSymbolEntry> preludeEntries,
        boolean hasTypeSection,
        boolean hasBodySection,
        boolean bodyClosureTimedOut,
        int bodyClosureTimeoutMs
    ) {
        /**
         * Backwards-compatible convenience constructor defaulting {@code directTypeEntries} to the {@code :type}
         * map entry and {@code bodyClosureTimedOut} to {@code false}.
         *
         * @param entriesByScope map from {@link StvnNamespaceScope} to ordered symbol entries
         * @param preludeEntries canonical standard library prelude entries
         * @param hasTypeSection {@code true} when a primary root {@code :type} section exists
         * @param hasBodySection {@code true} when a primary root {@code :body} section exists
         */
        public StvnNamespaceSnapshot(
            Map<StvnNamespaceScope, List<StvnNamespaceSymbolEntry>> entriesByScope,
            List<StvnNamespaceSymbolEntry> preludeEntries,
            boolean hasTypeSection,
            boolean hasBodySection
        ) {
            this(
                entriesByScope,
                entriesByScope.getOrDefault(StvnNamespaceScope.TYPE, List.of()),
                preludeEntries,
                hasTypeSection,
                hasBodySection,
                false,
                StvnProjectSettings.DEFAULT_BODY_CLOSURE_TIMEOUT_MS
            );
        }

        /**
         * Returns the active {@code :type} symbol list for Option A ({@code directReferencesOnly == false})
         * or Option B ({@code directReferencesOnly == true}).
         *
         * @param directReferencesOnly {@code true} for Option B direct {@code :type} references only;
         *                             {@code false} for Option A full {@code :type} schema closure
         * @return canonically ordered {@code :type} symbol entries
         */
        public List<StvnNamespaceSymbolEntry> typeEntries(boolean directReferencesOnly) {
            if (!hasTypeSection) {
                return List.of();
            }
            return directReferencesOnly
                ? directTypeEntries
                : entriesByScope.getOrDefault(StvnNamespaceScope.TYPE, List.of());
        }

        /**
         * Returns Option A's full static {@code :type} schema closure regardless of UI Option B toggle state.
         *
         * @return Option A static {@code :type} closure entries
         */
        public List<StvnNamespaceSymbolEntry> typeClosureEntries() {
            return entriesByScope.getOrDefault(StvnNamespaceScope.TYPE, List.of());
        }

        /**
         * Resolves the effective initial scope, falling back cleanly when {@code :type} or {@code :body} is absent.
         *
         * @param requestedScope initial scope requested by caret position or gutter icon
         * @return valid available {@link StvnNamespaceScope}
         */
        public StvnNamespaceScope resolveAvailableScope(StvnNamespaceScope requestedScope) {
            if (requestedScope == StvnNamespaceScope.BODY && !hasBodySection) {
                return hasTypeSection ? StvnNamespaceScope.TYPE : StvnNamespaceScope.DEFS;
            }
            if (requestedScope == StvnNamespaceScope.TYPE && !hasTypeSection) {
                return StvnNamespaceScope.DEFS;
            }
            return requestedScope;
        }
    }

    private record ProjectedBinding(
        String localName,
        String sourcePackage,
        String upstreamTargetFqni,
        PsiElement localBindingElement
    ) {
    }

    private record KeyedSymbolEntry(
        String identityKey,
        StvnNamespaceSymbolEntry entry,
        @Nullable ConstantDefinition constantDef
    ) {
    }

    private record BodyCollectionResult(
        List<KeyedSymbolEntry> entries,
        boolean timedOut
    ) {
    }

    private record UnwrappedActiveSchema(
        PsiFile contextFile,
        SchemaType terminalSchema,
        @Nullable SchemaConstructor ctor
    ) {
    }

    private static final class BodyTraversalAbortException extends RuntimeException {
        private static final BodyTraversalAbortException TIMEOUT = new BodyTraversalAbortException(true);
        private static final BodyTraversalAbortException SATURATED = new BodyTraversalAbortException(false);

        private final boolean timedOut;

        private BodyTraversalAbortException(boolean timedOut) {
            super(null, null, true, false);
            this.timedOut = timedOut;
        }
    }

    private StvnNamespaceSymbolCollector() {
    }

    /**
     * Precomputes all three scopes ({@code :defs}, Option A &amp; Option B {@code :type}, instantiated {@code :body}),
     * standard library prelude symbols, and section availability flags inside a single read action.
     *
     * @param project active IntelliJ project
     * @param file    source STVN file
     * @return immutable {@link StvnNamespaceSnapshot}
     */
    public static StvnNamespaceSnapshot collectSnapshot(Project project, PsiFile file) {
        int timeoutMs = StvnProjectSettings.getInstance(project).getBodyClosureTimeoutMs();
        return collectSnapshot(project, file, TimeUnit.MILLISECONDS.toNanos(timeoutMs), timeoutMs, null);
    }

    /**
     * Package-private snapshot collector accepting an explicit nanosecond budget and optional step counter
     * for deterministic timeout fallback and {@code O(prefix)} saturation short-circuit verification.
     *
     * @param project            active IntelliJ project
     * @param file               source STVN file
     * @param bodyTimeoutNanos   nanosecond budget for instantiated {@code :body} traversal ({@code <= 0} forces immediate fallback)
     * @param displayTimeoutMs   timeout value in milliseconds displayed in UI diagnostics
     * @param bodyStepCounterOut optional counter incremented on each {@code :body} walker step, or {@code null}
     * @return immutable {@link StvnNamespaceSnapshot}
     */
    static StvnNamespaceSnapshot collectSnapshot(
        Project project,
        PsiFile file,
        long bodyTimeoutNanos,
        int displayTimeoutMs,
        @Nullable AtomicLong bodyStepCounterOut
    ) {
        ProgressManager.checkCanceled();
        return ReadAction.compute(() -> {
            boolean defsOnlyModule = isDefsModule(file);
            boolean hasType = !defsOnlyModule && findPrimaryTypeEntry(file) != null;
            boolean hasBody = !defsOnlyModule && findPrimaryBodyEntry(file) != null;

            Map<PsiElement, Integer> sharedGroundingMemo = new IdentityHashMap<>();
            List<KeyedSymbolEntry> defsKeyed = collectDefsSymbolsInternal(file, sharedGroundingMemo);
            ProgressManager.checkCanceled();

            List<KeyedSymbolEntry> typeClosureKeyed = hasType
                ? collectTypeClosureSymbolsInternal(file, sharedGroundingMemo)
                : List.of();
            List<KeyedSymbolEntry> directTypeKeyed = hasType
                ? collectDirectTypeSymbolsInternal(file, sharedGroundingMemo)
                : List.of();
            ProgressManager.checkCanceled();

            BodyCollectionResult bodyResult = hasBody
                ? collectInstantiatedBodySymbolsInternal(
                    file,
                    defsKeyed,
                    typeClosureKeyed,
                    sharedGroundingMemo,
                    bodyTimeoutNanos,
                    bodyStepCounterOut
                )
                : new BodyCollectionResult(List.of(), false);
            ProgressManager.checkCanceled();

            Map<String, Integer> canonicalOrderByKey = buildCanonicalOrderMap(
                defsKeyed,
                typeClosureKeyed,
                directTypeKeyed,
                bodyResult.entries()
            );

            Map<StvnNamespaceScope, List<StvnNamespaceSymbolEntry>> byScope = new EnumMap<>(StvnNamespaceScope.class);
            byScope.put(StvnNamespaceScope.DEFS, sortEntriesCanonically(defsKeyed, canonicalOrderByKey));
            byScope.put(StvnNamespaceScope.TYPE, sortEntriesCanonically(typeClosureKeyed, canonicalOrderByKey));
            byScope.put(StvnNamespaceScope.BODY, sortEntriesCanonically(bodyResult.entries(), canonicalOrderByKey));

            List<StvnNamespaceSymbolEntry> directTypeSorted = sortEntriesCanonically(directTypeKeyed, canonicalOrderByKey);
            List<StvnNamespaceSymbolEntry> prelude = collectPreludeSymbolsInternal(project);

            return new StvnNamespaceSnapshot(
                Map.copyOf(byScope),
                directTypeSorted,
                prelude,
                hasType,
                hasBody,
                bodyResult.timedOut(),
                StvnProjectSettings.clampBodyClosureTimeoutMs(displayTimeoutMs)
            );
        });
    }

    /**
     * Collects all symbols matching the specified section scope from the STVN file, sorted in unified
     * bottom-up constructive {@code Use Depth} order.
     *
     * @param file  the source STVN file
     * @param scope the target namespace scope
     * @return canonically ordered list of 5-column symbol entries
     */
    public static List<StvnNamespaceSymbolEntry> collectSymbols(PsiFile file, StvnNamespaceScope scope) {
        ProgressManager.checkCanceled();
        return ReadAction.compute(() -> {
            Map<PsiElement, Integer> sharedGroundingMemo = new IdentityHashMap<>();
            List<KeyedSymbolEntry> defsKeyed = collectDefsSymbolsInternal(file, sharedGroundingMemo);
            return switch (scope) {
                case DEFS -> {
                    Map<String, Integer> order = buildCanonicalOrderMap(defsKeyed, List.of(), List.of(), List.of());
                    yield sortEntriesCanonically(defsKeyed, order);
                }
                case TYPE -> {
                    List<KeyedSymbolEntry> typeKeyed = collectTypeClosureSymbolsInternal(file, sharedGroundingMemo);
                    Map<String, Integer> order = buildCanonicalOrderMap(defsKeyed, typeKeyed, List.of(), List.of());
                    yield sortEntriesCanonically(typeKeyed, order);
                }
                case BODY -> {
                    List<KeyedSymbolEntry> typeKeyed = collectTypeClosureSymbolsInternal(file, sharedGroundingMemo);
                    int timeoutMs = StvnProjectSettings.getInstance(file.getProject()).getBodyClosureTimeoutMs();
                    BodyCollectionResult bodyResult = collectInstantiatedBodySymbolsInternal(
                        file,
                        defsKeyed,
                        typeKeyed,
                        sharedGroundingMemo,
                        TimeUnit.MILLISECONDS.toNanos(timeoutMs),
                        null
                    );
                    Map<String, Integer> order = buildCanonicalOrderMap(
                        defsKeyed,
                        typeKeyed,
                        List.of(),
                        bodyResult.entries()
                    );
                    yield sortEntriesCanonically(bodyResult.entries(), order);
                }
            };
        });
    }

    /**
     * Collects Option B direct {@code :type} references (nominal {@code :Type} symbols and inline facet
     * {@code #CONST} symbols physically written inside the root {@code :type} expression without expanding
     * their {@code :defs} declarations), sorted in unified constructive {@code Use Depth} order.
     *
     * @param file source STVN file
     * @return canonically ordered direct {@code :type} symbol entries
     */
    public static List<StvnNamespaceSymbolEntry> collectDirectTypeSymbols(PsiFile file) {
        ProgressManager.checkCanceled();
        return ReadAction.compute(() -> {
            Map<PsiElement, Integer> sharedGroundingMemo = new IdentityHashMap<>();
            List<KeyedSymbolEntry> defsKeyed = collectDefsSymbolsInternal(file, sharedGroundingMemo);
            List<KeyedSymbolEntry> directKeyed = collectDirectTypeSymbolsInternal(file, sharedGroundingMemo);
            Map<String, Integer> order = buildCanonicalOrderMap(defsKeyed, List.of(), directKeyed, List.of());
            return sortEntriesCanonically(directKeyed, order);
        });
    }

    /**
     * Collects all canonical standard library prelude symbols from {@code stvnadore-core}, sorted by
     * ascending constructive {@code Use Depth}.
     *
     * @param project the active project
     * @return unmodifiable list of prelude symbol entries
     */
    public static List<StvnNamespaceSymbolEntry> collectPreludeSymbols(Project project) {
        ProgressManager.checkCanceled();
        return ReadAction.compute(() -> collectPreludeSymbolsInternal(project));
    }

    private static List<StvnNamespaceSymbolEntry> collectPreludeSymbolsInternal(Project project) {
        var preludeFile = StvnPreludeBridge.getPreludeFile(project);
        var results = new ArrayList<StvnNamespaceSymbolEntry>();
        Map<PsiElement, Integer> preludeGroundingMemo = new IdentityHashMap<>();
        for (var def : PsiTreeUtil.findChildrenOfType(preludeFile, TypeDefinition.class)) {
            ProgressManager.checkCanceled();
            var kw = def.getTypeKeyword();
            if (kw != null) {
                var fullText = kw.getText().trim();
                var source = StvnPreludeBridge.getPreludePackagePath(def);
                var fqni = fullText.contains("/") ? fullText : source + "/" + stripColon(fullText);
                String resolvedType = resolveFormattedTypeStructure(def, new HashSet<>());
                int depth = computeVopGroundingDepthForDeclaration(def, preludeGroundingMemo);
                results.add(new StvnNamespaceSymbolEntry(
                    fqni,
                    source,
                    StvnNamespaceSymbolEntry.LOCAL_UPSTREAM_DASH,
                    resolvedType,
                    depth,
                    kw,
                    true,
                    kw.getTextOffset(),
                    StvnNamespaceScope.DEFS
                ));
            }
        }
        for (var cDef : PsiTreeUtil.findChildrenOfType(preludeFile, ConstantDefinition.class)) {
            ProgressManager.checkCanceled();
            var kw = cDef.getValueKeyword();
            if (kw != null) {
                var fullText = kw.getText().trim();
                var source = StvnPreludeBridge.getPreludePackagePath(cDef);
                var fqni = buildConstantFqni(source, fullText);
                String resolvedType = formatConstantResolvedType(cDef, preludeFile);
                int depth = computeVopGroundingDepthForDeclaration(cDef, preludeGroundingMemo);
                results.add(new StvnNamespaceSymbolEntry(
                    fqni,
                    source,
                    StvnNamespaceSymbolEntry.LOCAL_UPSTREAM_DASH,
                    resolvedType,
                    depth,
                    kw,
                    true,
                    kw.getTextOffset(),
                    StvnNamespaceScope.DEFS
                ));
            }
        }
        results.sort(Comparator.comparingInt(StvnNamespaceSymbolEntry::useDepth));
        return List.copyOf(results);
    }

    private static Map<String, Integer> buildCanonicalOrderMap(
        List<KeyedSymbolEntry> defsKeyed,
        List<KeyedSymbolEntry> typeClosureKeyed,
        List<KeyedSymbolEntry> directTypeKeyed,
        List<KeyedSymbolEntry> bodyKeyed
    ) {
        Map<String, Integer> orderMap = new HashMap<>();
        int nextIdx = 0;
        for (KeyedSymbolEntry item : defsKeyed) {
            if (!orderMap.containsKey(item.identityKey())) {
                orderMap.put(item.identityKey(), nextIdx++);
            }
        }
        for (KeyedSymbolEntry item : typeClosureKeyed) {
            if (!orderMap.containsKey(item.identityKey())) {
                orderMap.put(item.identityKey(), nextIdx++);
            }
        }
        for (KeyedSymbolEntry item : directTypeKeyed) {
            if (!orderMap.containsKey(item.identityKey())) {
                orderMap.put(item.identityKey(), nextIdx++);
            }
        }
        for (KeyedSymbolEntry item : bodyKeyed) {
            if (!orderMap.containsKey(item.identityKey())) {
                orderMap.put(item.identityKey(), nextIdx++);
            }
        }
        return orderMap;
    }

    private static List<StvnNamespaceSymbolEntry> sortEntriesCanonically(
        List<KeyedSymbolEntry> entries,
        Map<String, Integer> canonicalOrderByKey
    ) {
        if (entries.isEmpty()) {
            return List.of();
        }
        List<KeyedSymbolEntry> sorted = new ArrayList<>(entries);
        sorted.sort(
            Comparator.<KeyedSymbolEntry>comparingInt(k -> k.entry().useDepth())
                .thenComparing(k -> k.entry().isPrelude())
                .thenComparingInt(k -> canonicalOrderByKey.getOrDefault(k.identityKey(), Integer.MAX_VALUE))
        );
        List<StvnNamespaceSymbolEntry> projected = new ArrayList<>(sorted.size());
        for (KeyedSymbolEntry item : sorted) {
            projected.add(item.entry());
        }
        return List.copyOf(projected);
    }

    private static String computeTypeDefIdentityKey(TypeDefinition targetDef, String localName) {
        PsiFile defFile = targetDef.getContainingFile();
        String canonicalFqni = buildCanonicalTypeDefFqni(targetDef);
        return (defFile != null ? defFile.getName() : "") + "::" + canonicalFqni + "::local=" + localName;
    }

    private static String computeConstDefIdentityKey(ConstantDefinition targetDef, String localName) {
        PsiFile defFile = targetDef.getContainingFile();
        String canonicalConstFqni = buildCanonicalConstantDefFqni(targetDef);
        return (defFile != null ? defFile.getName() : "") + "::" + canonicalConstFqni + "::local=" + localName;
    }

    /**
     * Maps a canonical packaged type FQNI to its active root-scope {@code :use} local name,
     * honoring {@link UseMapAlias} eviction ahead of {@code #strip}.
     *
     * @param file the active PSI file
     * @param fqni the candidate type identifier
     * @return the local {@code :use} alias, stripped bare name, or original {@code fqni}
     */
    static String resolveLocalImportedTypeName(PsiFile file, String fqni) {
        var binding = findRootUseBindingForTypeFqni(file, fqni);
        return binding != null ? binding.localName() : fqni;
    }

    private static @Nullable ProjectedBinding findRootUseBindingForTypeFqni(PsiFile file, String fqni) {
        if (!fqni.contains("/")) {
            return null;
        }
        int lastSlash = fqni.lastIndexOf('/');
        String pkgPath = fqni.substring(0, lastSlash);
        String rawShort = StvnVocabulary.SIGIL_TYPIC + fqni.substring(lastSlash + 1);

        ProjectedBinding strippedCandidate = null;
        List<ProjectedBinding> aliasMatches = new ArrayList<>();
        Set<String> distinctLocalNames = new HashSet<>();
        Set<String> seenValidTargets = new HashSet<>();
        for (var use : PsiTreeUtil.findChildrenOfType(file, UseStmt.class)) {
            if (PsiTreeUtil.getParentOfType(use, PackageEnclosure.class) != null
                    || StvnMetaTemplateUtil.isInSecondaryRootSection(use)) {
                continue;
            }
            for (var useElem : use.getUseElementList()) {
                var target = useElem.getUseTarget();
                if (target == null || target.getUseTargetIllegal() != null) {
                    continue;
                }
                String elemPkg = target.getText().trim();
                if (StvnTypeReference.isStructurallyValidUseElementForDedup(useElem) && !seenValidTargets.add(elemPkg)) {
                    continue;
                }
                if (!elemPkg.equals(pkgPath)) {
                    continue;
                }
                boolean evictedInThisElem = false;
                var aliasBlock = useElem.getUseAliasBlock();
                if (aliasBlock != null) {
                    for (var alias : aliasBlock.getUseMapAliasList()) {
                        var list = alias.getTypeKeywordList();
                        if (list.size() >= 2) {
                            var remoteKw = list.get(0);
                            var localKw = list.get(1);
                            if (remoteKw != null) {
                                String remoteText = remoteKw.getText().trim();
                                if (remoteText.equals(rawShort) || remoteText.equals(fqni)) {
                                    evictedInThisElem = true;
                                    if (localKw != null) {
                                        String localText = localKw.getText().trim();
                                        if (distinctLocalNames.add(localText)) {
                                            aliasMatches.add(new ProjectedBinding(
                                                localText,
                                                pkgPath,
                                                fqni,
                                                localKw
                                            ));
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                if (!evictedInThisElem && StvnPsiUtils.hasValidStripOption(useElem.getUseOptionsBlock())) {
                    strippedCandidate = new ProjectedBinding(rawShort, pkgPath, fqni, useElem);
                }
            }
        }
        if (aliasMatches.size() == 1) {
            return aliasMatches.get(0);
        }
        if (!aliasMatches.isEmpty()) {
            return null;
        }
        return strippedCandidate;
    }

    private static @Nullable ProjectedBinding findRootUseBindingForConstantFqni(PsiFile file, String constFqni) {
        if (!constFqni.contains("/")) {
            return null;
        }
        int lastSlash = constFqni.lastIndexOf('/');
        String pkgBody = stripHash(constFqni.substring(0, lastSlash));
        String pkgPath = StvnVocabulary.SIGIL_TYPIC + pkgBody;
        String rawShort = StvnVocabulary.SIGIL_VALUE + constFqni.substring(lastSlash + 1);

        ProjectedBinding strippedCandidate = null;
        List<ProjectedBinding> aliasMatches = new ArrayList<>();
        Set<String> distinctLocalNames = new HashSet<>();
        Set<String> seenValidTargets = new HashSet<>();
        for (var use : PsiTreeUtil.findChildrenOfType(file, UseStmt.class)) {
            if (PsiTreeUtil.getParentOfType(use, PackageEnclosure.class) != null
                    || StvnMetaTemplateUtil.isInSecondaryRootSection(use)) {
                continue;
            }
            for (var useElem : use.getUseElementList()) {
                var target = useElem.getUseTarget();
                if (target == null || target.getUseTargetIllegal() != null) {
                    continue;
                }
                String elemPkg = target.getText().trim();
                if (StvnTypeReference.isStructurallyValidUseElementForDedup(useElem) && !seenValidTargets.add(elemPkg)) {
                    continue;
                }
                if (!elemPkg.equals(pkgPath)) {
                    continue;
                }
                boolean evictedInThisElem = false;
                var aliasBlock = useElem.getUseAliasBlock();
                if (aliasBlock != null) {
                    for (var alias : aliasBlock.getUseMapAliasList()) {
                        var valList = alias.getValueKeywordList();
                        if (valList.size() >= 2) {
                            var remoteKw = valList.get(0);
                            var localKw = valList.get(1);
                            if (remoteKw != null) {
                                String remoteText = remoteKw.getText().trim();
                                if (remoteText.equals(rawShort) || remoteText.equals(constFqni)) {
                                    evictedInThisElem = true;
                                    if (localKw != null) {
                                        String localText = localKw.getText().trim();
                                        if (distinctLocalNames.add(localText)) {
                                            aliasMatches.add(new ProjectedBinding(
                                                localText,
                                                pkgPath,
                                                constFqni,
                                                localKw
                                            ));
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                if (!evictedInThisElem && StvnPsiUtils.hasValidStripOption(useElem.getUseOptionsBlock())) {
                    strippedCandidate = new ProjectedBinding(rawShort, pkgPath, constFqni, useElem);
                }
            }
        }
        if (aliasMatches.size() == 1) {
            return aliasMatches.get(0);
        }
        if (!aliasMatches.isEmpty()) {
            return null;
        }
        return strippedCandidate;
    }

    private static List<KeyedSymbolEntry> collectDefsSymbolsInternal(
        PsiFile file,
        Map<PsiElement, Integer> groundingMemo
    ) {
        var results = new ArrayList<KeyedSymbolEntry>();
        var fileName = file.getName();
        var processedNames = new HashSet<String>();

        boolean hasRootDeclsOrDirectives = false;

        // 1. Direct root-level TypeDefinitions in :defs (outside PackageEnclosure)
        for (var def : PsiTreeUtil.findChildrenOfType(file, TypeDefinition.class)) {
            if (PsiTreeUtil.getParentOfType(def, PackageEnclosure.class) != null
                    || StvnMetaTemplateUtil.isInSecondaryRootSection(def)) {
                continue;
            }
            hasRootDeclsOrDirectives = true;
            var kw = def.getTypeKeyword();
            if (kw != null) {
                String name = kw.getText().trim();
                if (processedNames.add(name)) {
                    String resolvedType = resolveFormattedTypeStructure(def, new HashSet<>());
                    int depth = computeVopGroundingDepthForDeclaration(def, groundingMemo);
                    results.add(new KeyedSymbolEntry(
                        computeTypeDefIdentityKey(def, name),
                        new StvnNamespaceSymbolEntry(
                            name,
                            fileName,
                            StvnNamespaceSymbolEntry.LOCAL_UPSTREAM_DASH,
                            resolvedType,
                            depth,
                            kw,
                            false,
                            kw.getTextOffset(),
                            StvnNamespaceScope.DEFS
                        ),
                        null
                    ));
                }
            }
        }

        // 2. Direct root-level ConstantDefinitions in :defs (outside PackageEnclosure)
        for (var def : PsiTreeUtil.findChildrenOfType(file, ConstantDefinition.class)) {
            if (PsiTreeUtil.getParentOfType(def, PackageEnclosure.class) != null
                    || StvnMetaTemplateUtil.isInSecondaryRootSection(def)) {
                continue;
            }
            hasRootDeclsOrDirectives = true;
            var kw = def.getValueKeyword();
            if (kw != null) {
                String name = kw.getText().trim();
                if (processedNames.add(name)) {
                    String resolvedType = formatConstantResolvedType(def, file);
                    int depth = computeVopGroundingDepthForDeclaration(def, groundingMemo);
                    results.add(new KeyedSymbolEntry(
                        computeConstDefIdentityKey(def, name),
                        new StvnNamespaceSymbolEntry(
                            name,
                            fileName,
                            StvnNamespaceSymbolEntry.LOCAL_UPSTREAM_DASH,
                            resolvedType,
                            depth,
                            kw,
                            false,
                            kw.getTextOffset(),
                            StvnNamespaceScope.DEFS
                        ),
                        def
                    ));
                }
            }
        }

        // 3. Root-level :use projections (enforcing STVN § 4.2 eviction; un-imported :package internals excluded)
        var seenRootUseTargets = new HashSet<String>();
        for (var use : PsiTreeUtil.findChildrenOfType(file, UseStmt.class)) {
            if (PsiTreeUtil.getParentOfType(use, PackageEnclosure.class) != null
                    || StvnMetaTemplateUtil.isInSecondaryRootSection(use)) {
                continue;
            }
            if (!use.getUseElementList().isEmpty()) {
                hasRootDeclsOrDirectives = true;
            }
            for (var useElem : use.getUseElementList()) {
                var target = useElem.getUseTarget();
                if (target == null || target.getUseTargetIllegal() != null) {
                    continue;
                }
                String targetPkg = target.getText().trim();
                if (StvnTypeReference.isStructurallyValidUseElementForDedup(useElem) && !seenRootUseTargets.add(targetPkg)) {
                    continue;
                }
                var evictedRawNames = new HashSet<String>();
                var seenPairs = new HashSet<String>();
                var aliasBlock = useElem.getUseAliasBlock();
                if (aliasBlock != null) {
                    for (var alias : aliasBlock.getUseMapAliasList()) {
                        var typeList = alias.getTypeKeywordList();
                        if (typeList.size() >= 2) {
                            var remoteKw = typeList.get(0);
                            var localKw = typeList.get(1);
                            if (localKw != null && remoteKw != null) {
                                String rawRemote = remoteKw.getText().trim();
                                String localName = localKw.getText().trim();
                                String upstreamFqni = qualifyTypeWithPackage(targetPkg, rawRemote);
                                if (!seenPairs.add(upstreamFqni + "=>" + localName)) {
                                    continue;
                                }
                                int slash = rawRemote.lastIndexOf('/');
                                evictedRawNames.add(slash >= 0
                                    ? (StvnVocabulary.SIGIL_TYPIC + rawRemote.substring(slash + 1))
                                    : rawRemote);
                                if (processedNames.add(localName)) {
                                    String resolvedType = resolveImportedTypeStructure(file, upstreamFqni);
                                    TypeDefinition upstreamTd = resolveUpstreamTypeForUseAlias(file, remoteKw, upstreamFqni);
                                    int aliasDepth = upstreamTd != null
                                        ? computeVopGroundingDepthForDeclaration(upstreamTd, groundingMemo)
                                        : 0;
                                    String identityKey = upstreamTd != null
                                        ? computeTypeDefIdentityKey(upstreamTd, localName)
                                        : "USE_UNRESOLVED:" + upstreamFqni + "::local=" + localName;
                                    results.add(new KeyedSymbolEntry(
                                        identityKey,
                                        new StvnNamespaceSymbolEntry(
                                            localName,
                                            targetPkg,
                                            upstreamFqni,
                                            resolvedType,
                                            aliasDepth,
                                            localKw,
                                            false,
                                            localKw.getTextOffset(),
                                            StvnNamespaceScope.DEFS
                                        ),
                                        null
                                    ));
                                }
                            }
                        }
                        var valList = alias.getValueKeywordList();
                        if (valList.size() >= 2) {
                            var remoteKw = valList.get(0);
                            var localKw = valList.get(1);
                            if (localKw != null && remoteKw != null) {
                                String rawRemote = remoteKw.getText().trim();
                                String localName = localKw.getText().trim();
                                String upstreamConstFqni = buildConstantFqni(targetPkg, rawRemote);
                                if (!seenPairs.add(upstreamConstFqni + "=>" + localName)) {
                                    continue;
                                }
                                int slash = rawRemote.lastIndexOf('/');
                                evictedRawNames.add(slash >= 0
                                    ? (StvnVocabulary.SIGIL_VALUE + rawRemote.substring(slash + 1))
                                    : rawRemote);
                                if (processedNames.add(localName)) {
                                    String resolvedType = resolveImportedConstantType(file, targetPkg, rawRemote);
                                    ConstantDefinition upstreamCd = resolveUpstreamConstForUseAlias(
                                        file,
                                        remoteKw,
                                        upstreamConstFqni
                                    );
                                    if (upstreamCd == null) {
                                        upstreamCd = findPackagedConstantDefinition(file, targetPkg, rawRemote);
                                    }
                                    int constDepth = upstreamCd != null
                                        ? computeVopGroundingDepthForDeclaration(upstreamCd, groundingMemo)
                                        : 0;
                                    String identityKey = upstreamCd != null
                                        ? computeConstDefIdentityKey(upstreamCd, localName)
                                        : "USE_CONST_UNRESOLVED:" + upstreamConstFqni + "::local=" + localName;
                                    results.add(new KeyedSymbolEntry(
                                        identityKey,
                                        new StvnNamespaceSymbolEntry(
                                            localName,
                                            targetPkg,
                                            upstreamConstFqni,
                                            resolvedType,
                                            constDepth,
                                            localKw,
                                            false,
                                            localKw.getTextOffset(),
                                            StvnNamespaceScope.DEFS
                                        ),
                                        upstreamCd
                                    ));
                                }
                            }
                        }
                    }
                }
                if (StvnPsiUtils.hasValidStripOption(useElem.getUseOptionsBlock())) {
                    var scopedProcessed = new HashSet<>(processedNames);
                    scopedProcessed.addAll(evictedRawNames);
                    int before = results.size();
                    collectStrippedPackageSymbols(file, targetPkg, scopedProcessed, results, useElem, groundingMemo, null);
                    for (int i = before; i < results.size(); i++) {
                        processedNames.add(results.get(i).entry().name());
                    }
                }
            }
        }

        // 4. Transitive unpackaged root declarations from :include modules
        var includedFiles = collectTransitiveIncludedFiles(file);
        for (var targetFile : includedFiles) {
            var includeSource = targetFile.getName();
            for (var rDef : PsiTreeUtil.findChildrenOfType(targetFile, TypeDefinition.class)) {
                if (PsiTreeUtil.getParentOfType(rDef, PackageEnclosure.class) != null
                        || StvnMetaTemplateUtil.isInSecondaryRootSection(rDef)) {
                    continue;
                }
                hasRootDeclsOrDirectives = true;
                var kw = rDef.getTypeKeyword();
                if (kw != null) {
                    String rName = kw.getText().trim();
                    if (processedNames.add(rName)) {
                        results.add(new KeyedSymbolEntry(
                            computeTypeDefIdentityKey(rDef, rName),
                            new StvnNamespaceSymbolEntry(
                                rName,
                                includeSource,
                                StvnNamespaceSymbolEntry.LOCAL_UPSTREAM_DASH,
                                resolveFormattedTypeStructure(rDef, new HashSet<>()),
                                computeVopGroundingDepthForDeclaration(rDef, groundingMemo),
                                kw,
                                false,
                                kw.getTextOffset(),
                                StvnNamespaceScope.DEFS
                            ),
                            null
                        ));
                    }
                }
            }
            for (var rConst : PsiTreeUtil.findChildrenOfType(targetFile, ConstantDefinition.class)) {
                if (PsiTreeUtil.getParentOfType(rConst, PackageEnclosure.class) != null
                        || StvnMetaTemplateUtil.isInSecondaryRootSection(rConst)) {
                    continue;
                }
                hasRootDeclsOrDirectives = true;
                var kw = rConst.getValueKeyword();
                if (kw != null) {
                    String rName = kw.getText().trim();
                    if (processedNames.add(rName)) {
                        results.add(new KeyedSymbolEntry(
                            computeConstDefIdentityKey(rConst, rName),
                            new StvnNamespaceSymbolEntry(
                                rName,
                                includeSource,
                                StvnNamespaceSymbolEntry.LOCAL_UPSTREAM_DASH,
                                formatConstantResolvedType(rConst, targetFile),
                                computeVopGroundingDepthForDeclaration(rConst, groundingMemo),
                                kw,
                                false,
                                kw.getTextOffset(),
                                StvnNamespaceScope.DEFS
                            ),
                            rConst
                        ));
                    }
                }
            }
        }

        // 5. #DEFS / #DEFS_INCLUDE schemas (and pure package-only catalogs) — exported :package declarations + package-scoped :use projections
        boolean defsSchemaModule = isDefsModule(file);
        boolean isPureDefsCatalog = defsSchemaModule
            || (findPrimaryTypeEntry(file) == null && findPrimaryBodyEntry(file) == null);
        if (defsSchemaModule || (isPureDefsCatalog && !hasRootDeclsOrDirectives)) {
            var seenPackageScopedIdentities = new HashSet<String>();
            for (var pkg : PsiTreeUtil.findChildrenOfType(file, PackageEnclosure.class)) {
                if (StvnPsiUtils.hasIllegalTrailingSlash(pkg)
                        || StvnMetaTemplateUtil.isInSecondaryRootSection(pkg)
                        || PsiTreeUtil.getParentOfType(pkg, NestedPackageIllegal.class) != null) {
                    continue;
                }
                var path = pkg.getPackagePath();
                String pathText = path != null ? path.getText().trim() : StvnVocabulary.KEYWORD_PACKAGE;
                var pkgLocalBareNames = collectSamePackageLocalBareNames(file, includedFiles, pathText);
                for (var elem : pkg.getPackageElementList()) {
                    var pkgTypeDef = elem.getTypeDefinition();
                    if (pkgTypeDef != null && pkgTypeDef.getTypeKeyword() != null) {
                        var kw = pkgTypeDef.getTypeKeyword();
                        String fqni = pathText + "/" + stripColon(kw.getText().trim());
                        if (seenPackageScopedIdentities.add(pathText + "::DECL::" + fqni)) {
                            results.add(new KeyedSymbolEntry(
                                computeTypeDefIdentityKey(pkgTypeDef, fqni),
                                new StvnNamespaceSymbolEntry(
                                    fqni,
                                    pathText,
                                    StvnNamespaceSymbolEntry.LOCAL_UPSTREAM_DASH,
                                    resolveFormattedTypeStructure(pkgTypeDef, new HashSet<>()),
                                    computeVopGroundingDepthForDeclaration(pkgTypeDef, groundingMemo),
                                    kw,
                                    false,
                                    kw.getTextOffset(),
                                    StvnNamespaceScope.DEFS
                                ),
                                null
                            ));
                        }
                    }
                    var pkgConstDef = elem.getConstantDefinition();
                    if (pkgConstDef != null && pkgConstDef.getValueKeyword() != null) {
                        var kw = pkgConstDef.getValueKeyword();
                        String fqni = buildConstantFqni(pathText, kw.getText().trim());
                        if (seenPackageScopedIdentities.add(pathText + "::DECL::" + fqni)) {
                            results.add(new KeyedSymbolEntry(
                                computeConstDefIdentityKey(pkgConstDef, fqni),
                                new StvnNamespaceSymbolEntry(
                                    fqni,
                                    pathText,
                                    StvnNamespaceSymbolEntry.LOCAL_UPSTREAM_DASH,
                                    formatConstantResolvedType(pkgConstDef, file),
                                    computeVopGroundingDepthForDeclaration(pkgConstDef, groundingMemo),
                                    kw,
                                    false,
                                    kw.getTextOffset(),
                                    StvnNamespaceScope.DEFS
                                ),
                                pkgConstDef
                            ));
                        }
                    }
                }
                collectPackageScopedUseDefsEntries(
                    file,
                    pkg,
                    pathText,
                    pkgLocalBareNames,
                    seenPackageScopedIdentities,
                    groundingMemo,
                    results
                );
            }
        }

        return results;
    }

    private static Set<String> collectSamePackageLocalBareNames(
        PsiFile file,
        List<PsiFile> includedFiles,
        String packagePath
    ) {
        Set<String> bareNames = new HashSet<>();
        List<PsiFile> searchUnits = new ArrayList<>(1 + includedFiles.size());
        searchUnits.add(file);
        searchUnits.addAll(includedFiles);
        for (PsiFile unit : searchUnits) {
            for (var candPkg : PsiTreeUtil.findChildrenOfType(unit, PackageEnclosure.class)) {
                if (StvnPsiUtils.hasIllegalTrailingSlash(candPkg)
                        || StvnMetaTemplateUtil.isInSecondaryRootSection(candPkg)
                        || PsiTreeUtil.getParentOfType(candPkg, NestedPackageIllegal.class) != null
                        || candPkg.getPackagePath() == null
                        || !packagePath.equals(candPkg.getPackagePath().getText().trim())) {
                    continue;
                }
                for (var elem : candPkg.getPackageElementList()) {
                    var td = elem.getTypeDefinition();
                    if (td != null && td.getTypeKeyword() != null) {
                        bareNames.add(td.getTypeKeyword().getText().trim());
                    }
                    var cd = elem.getConstantDefinition();
                    if (cd != null && cd.getValueKeyword() != null) {
                        bareNames.add(cd.getValueKeyword().getText().trim());
                    }
                }
            }
        }
        return bareNames;
    }

    private static void collectPackageScopedUseDefsEntries(
        PsiFile file,
        PackageEnclosure pkg,
        String enclosingPkgPath,
        Set<String> pkgLocalBareNames,
        Set<String> seenPackageScopedIdentities,
        Map<PsiElement, Integer> groundingMemo,
        List<KeyedSymbolEntry> results
    ) {
        var seenPkgUseTargets = new HashSet<String>();
        var pkgScopedNames = new HashSet<String>(pkgLocalBareNames);
        String pkgAliasKeyPrefix = "::aliasFile=" + file.getName() + "::aliasPkg=" + enclosingPkgPath;
        for (var elem : pkg.getPackageElementList()) {
            var use = elem.getUseStmt();
            if (use == null || use.getUseElementList().isEmpty()) {
                continue;
            }
            for (var useElem : use.getUseElementList()) {
                var target = useElem.getUseTarget();
                if (target == null || target.getUseTargetIllegal() != null) {
                    continue;
                }
                String targetPkg = target.getText().trim();
                if (StvnTypeReference.isStructurallyValidUseElementForDedup(useElem)
                        && !seenPkgUseTargets.add(targetPkg)) {
                    continue;
                }
                var evictedRawNames = new HashSet<String>();
                var seenPairs = new HashSet<String>();
                var aliasBlock = useElem.getUseAliasBlock();
                if (aliasBlock != null) {
                    for (var alias : aliasBlock.getUseMapAliasList()) {
                        var typeList = alias.getTypeKeywordList();
                        if (typeList.size() >= 2) {
                            var remoteKw = typeList.get(0);
                            var localKw = typeList.get(1);
                            if (localKw != null && remoteKw != null) {
                                String rawRemote = remoteKw.getText().trim();
                                String localName = localKw.getText().trim();
                                String upstreamFqni = qualifyTypeWithPackage(targetPkg, rawRemote);
                                if (!seenPairs.add(upstreamFqni + "=>" + localName)) {
                                    continue;
                                }
                                int slash = rawRemote.lastIndexOf('/');
                                evictedRawNames.add(slash >= 0
                                    ? (StvnVocabulary.SIGIL_TYPIC + rawRemote.substring(slash + 1))
                                    : rawRemote);
                                if (pkgScopedNames.add(localName)
                                        && seenPackageScopedIdentities.add(enclosingPkgPath + "::USE::" + localName)) {
                                    String resolvedType = resolveImportedTypeStructure(file, upstreamFqni);
                                    TypeDefinition upstreamTd = resolveUpstreamTypeForUseAlias(file, remoteKw, upstreamFqni);
                                    int aliasDepth = upstreamTd != null
                                        ? computeVopGroundingDepthForDeclaration(upstreamTd, groundingMemo)
                                        : 0;
                                    String basePrefix = upstreamTd != null
                                        ? (upstreamTd.getContainingFile() != null ? upstreamTd.getContainingFile().getName() : "")
                                            + "::" + buildCanonicalTypeDefFqni(upstreamTd)
                                        : "USE_UNRESOLVED:" + upstreamFqni;
                                    results.add(new KeyedSymbolEntry(
                                        basePrefix + pkgAliasKeyPrefix + "::local=" + localName,
                                        new StvnNamespaceSymbolEntry(
                                            localName,
                                            targetPkg,
                                            upstreamFqni,
                                            resolvedType,
                                            aliasDepth,
                                            localKw,
                                            false,
                                            localKw.getTextOffset(),
                                            StvnNamespaceScope.DEFS
                                        ),
                                        null
                                    ));
                                }
                            }
                        }
                        var valList = alias.getValueKeywordList();
                        if (valList.size() >= 2) {
                            var remoteKw = valList.get(0);
                            var localKw = valList.get(1);
                            if (localKw != null && remoteKw != null) {
                                String rawRemote = remoteKw.getText().trim();
                                String localName = localKw.getText().trim();
                                String upstreamConstFqni = buildConstantFqni(targetPkg, rawRemote);
                                if (!seenPairs.add(upstreamConstFqni + "=>" + localName)) {
                                    continue;
                                }
                                int slash = rawRemote.lastIndexOf('/');
                                evictedRawNames.add(slash >= 0
                                    ? (StvnVocabulary.SIGIL_VALUE + rawRemote.substring(slash + 1))
                                    : rawRemote);
                                if (pkgScopedNames.add(localName)
                                        && seenPackageScopedIdentities.add(enclosingPkgPath + "::USE::" + localName)) {
                                    String resolvedType = resolveImportedConstantType(file, targetPkg, rawRemote);
                                    ConstantDefinition upstreamCd = resolveUpstreamConstForUseAlias(
                                        file,
                                        remoteKw,
                                        upstreamConstFqni
                                    );
                                    if (upstreamCd == null) {
                                        upstreamCd = findPackagedConstantDefinition(file, targetPkg, rawRemote);
                                    }
                                    int constDepth = upstreamCd != null
                                        ? computeVopGroundingDepthForDeclaration(upstreamCd, groundingMemo)
                                        : 0;
                                    String basePrefix = upstreamCd != null
                                        ? (upstreamCd.getContainingFile() != null ? upstreamCd.getContainingFile().getName() : "")
                                            + "::" + buildCanonicalConstantDefFqni(upstreamCd)
                                        : "USE_CONST_UNRESOLVED:" + upstreamConstFqni;
                                    results.add(new KeyedSymbolEntry(
                                        basePrefix + pkgAliasKeyPrefix + "::local=" + localName,
                                        new StvnNamespaceSymbolEntry(
                                            localName,
                                            targetPkg,
                                            upstreamConstFqni,
                                            resolvedType,
                                            constDepth,
                                            localKw,
                                            false,
                                            localKw.getTextOffset(),
                                            StvnNamespaceScope.DEFS
                                        ),
                                        upstreamCd
                                    ));
                                }
                            }
                        }
                    }
                }
                if (StvnPsiUtils.hasValidStripOption(useElem.getUseOptionsBlock())) {
                    var stripScoped = new HashSet<>(pkgScopedNames);
                    stripScoped.addAll(evictedRawNames);
                    var pkgStrippedRows = new ArrayList<KeyedSymbolEntry>();
                    collectStrippedPackageSymbols(
                        file,
                        targetPkg,
                        stripScoped,
                        pkgStrippedRows,
                        useElem,
                        groundingMemo,
                        enclosingPkgPath
                    );
                    for (var strippedRow : pkgStrippedRows) {
                        if (pkgScopedNames.add(strippedRow.entry().name())
                                && seenPackageScopedIdentities.add(enclosingPkgPath + "::USE::" + strippedRow.entry().name())) {
                            results.add(strippedRow);
                        }
                    }
                }
            }
        }
    }

    private static boolean isDefsModule(PsiFile file) {
        if (file instanceof StvnDefinitionsFile || file instanceof StvnDefsIncludeFile) {
            return true;
        }
        String fileName = file.getName();
        if (fileName.endsWith(".stvn_d") || fileName.endsWith(".stvn_di") || fileName.endsWith(".stvn_bd")) {
            return true;
        }
        for (MetaEntry metaEntry : PsiTreeUtil.findChildrenOfType(file, MetaEntry.class)) {
            if (StvnMetaTemplateUtil.isInSecondaryRootSection(metaEntry)) {
                continue;
            }
            MetaKindFacet kindFacet = PsiTreeUtil.findChildOfType(metaEntry, MetaKindFacet.class);
            if (kindFacet != null && kindFacet.getMetaKindValue() != null) {
                String kindText = kindFacet.getMetaKindValue().getText().trim();
                return StvnVocabulary.KIND_KW_DEFS.equals(kindText)
                    || StvnVocabulary.KIND_KW_DEFS_INCLUDE.equals(kindText);
            }
            break;
        }
        return false;
    }

    // =========================================================================
    // Option A (:type Full Static Schema Closure) & Option B (Direct :type AST)
    // =========================================================================

    private static List<KeyedSymbolEntry> collectTypeClosureSymbolsInternal(
        PsiFile rootFile,
        Map<PsiElement, Integer> groundingMemo
    ) {
        var typeEntry = findPrimaryTypeEntry(rootFile);
        if (typeEntry == null || typeEntry.getSchemaType() == null) {
            return List.of();
        }
        Map<String, KeyedSymbolEntry> byIdentityKey = new LinkedHashMap<>();
        Set<PsiElement> visitedSchemas = Collections.newSetFromMap(new IdentityHashMap<>());
        Set<PsiElement> visitedDeclarations = Collections.newSetFromMap(new IdentityHashMap<>());
        expandStaticSchemaClosure(
            rootFile,
            rootFile,
            typeEntry.getSchemaType(),
            StvnNamespaceScope.TYPE,
            groundingMemo,
            visitedSchemas,
            visitedDeclarations,
            byIdentityKey
        );
        return new ArrayList<>(byIdentityKey.values());
    }

    private static List<KeyedSymbolEntry> collectDirectTypeSymbolsInternal(
        PsiFile rootFile,
        Map<PsiElement, Integer> groundingMemo
    ) {
        var typeEntry = findPrimaryTypeEntry(rootFile);
        if (typeEntry == null || typeEntry.getSchemaType() == null) {
            return List.of();
        }
        Map<String, KeyedSymbolEntry> byIdentityKey = new LinkedHashMap<>();
        walkDirectTypeClauseAst(rootFile, typeEntry.getSchemaType(), groundingMemo, byIdentityKey);
        return new ArrayList<>(byIdentityKey.values());
    }

    private static void walkDirectTypeClauseAst(
        PsiFile rootFile,
        @Nullable SchemaType schema,
        Map<PsiElement, Integer> groundingMemo,
        Map<String, KeyedSymbolEntry> byIdentityKey
    ) {
        if (schema == null) {
            return;
        }
        MetadataMap inlineMeta = schema.getMetadataMap();
        if (inlineMeta != null) {
            for (var metaEntry : inlineMeta.getMetadataEntryList()) {
                var mv = metaEntry.getMetadataValue();
                if (mv != null && mv.getValueKeyword() != null && !isNonConstantValueKeyword(mv.getValueKeyword())) {
                    recordConstantSymbolOnly(
                        rootFile,
                        mv.getValueKeyword(),
                        StvnNamespaceScope.TYPE,
                        groundingMemo,
                        byIdentityKey
                    );
                }
            }
        }
        TypeKeyword kw = schema.getTypeKeyword();
        if (kw != null) {
            String rawRef = kw.getText().trim();
            if (!StvnVocabulary.isBaseScalarType(rawRef)) {
                ResolvedTypeSymbol resolvedSym = resolveTypeSymbolForClosure(rootFile, rootFile, kw);
                if (resolvedSym != null) {
                    int depth = resolvedSym.underlyingTypeDef() != null
                        ? computeVopGroundingDepthForDeclaration(resolvedSym.underlyingTypeDef(), groundingMemo)
                        : 0;
                    byIdentityKey.putIfAbsent(
                        resolvedSym.identityKey(),
                        new KeyedSymbolEntry(
                            resolvedSym.identityKey(),
                            new StvnNamespaceSymbolEntry(
                                resolvedSym.displayName(),
                                resolvedSym.source(),
                                resolvedSym.upstreamTarget(),
                                resolvedSym.resolvedType(),
                                depth,
                                resolvedSym.navigationTarget(),
                                resolvedSym.isPrelude(),
                                resolvedSym.navigationTarget().getTextOffset(),
                                StvnNamespaceScope.TYPE
                            ),
                            null
                        )
                    );
                }
            }
            return;
        }
        SchemaConstructor ctor = schema.getSchemaConstructor();
        if (ctor != null) {
            for (SchemaType child : collectDirectChildSchemas(ctor)) {
                walkDirectTypeClauseAst(rootFile, child, groundingMemo, byIdentityKey);
            }
        }
    }

    private static void expandStaticSchemaClosure(
        PsiFile rootFile,
        PsiFile contextFile,
        @Nullable SchemaType currentSchema,
        StvnNamespaceScope targetScope,
        Map<PsiElement, Integer> groundingMemo,
        Set<PsiElement> visitedSchemas,
        Set<PsiElement> visitedDeclarations,
        Map<String, KeyedSymbolEntry> byIdentityKey
    ) {
        if (currentSchema == null || !visitedSchemas.add(currentSchema)) {
            return;
        }
        ProgressManager.checkCanceled();
        expandStaticMetadataFacetConstants(
            rootFile,
            currentSchema.getMetadataMap(),
            targetScope,
            groundingMemo,
            visitedSchemas,
            visitedDeclarations,
            byIdentityKey
        );

        TypeKeyword kw = currentSchema.getTypeKeyword();
        if (kw != null) {
            String rawRef = kw.getText().trim();
            if (StvnVocabulary.isBaseScalarType(rawRef)) {
                return;
            }
            ResolvedTypeSymbol resolvedSym = resolveTypeSymbolForClosure(rootFile, contextFile, kw);
            if (resolvedSym == null) {
                return;
            }
            TypeDefinition targetTypeDef = resolvedSym.underlyingTypeDef();
            int depth = targetTypeDef != null
                ? computeVopGroundingDepthForDeclaration(targetTypeDef, groundingMemo)
                : 0;
            byIdentityKey.putIfAbsent(
                resolvedSym.identityKey(),
                new KeyedSymbolEntry(
                    resolvedSym.identityKey(),
                    new StvnNamespaceSymbolEntry(
                        resolvedSym.displayName(),
                        resolvedSym.source(),
                        resolvedSym.upstreamTarget(),
                        resolvedSym.resolvedType(),
                        depth,
                        resolvedSym.navigationTarget(),
                        resolvedSym.isPrelude(),
                        resolvedSym.navigationTarget().getTextOffset(),
                        targetScope
                    ),
                    null
                )
            );
            if (targetTypeDef != null && !resolvedSym.isPrelude() && visitedDeclarations.add(targetTypeDef)) {
                PsiFile defFile = targetTypeDef.getContainingFile() != null
                    ? targetTypeDef.getContainingFile()
                    : contextFile;
                expandStaticMetadataFacetConstants(
                    rootFile,
                    targetTypeDef.getMetadataMap(),
                    targetScope,
                    groundingMemo,
                    visitedSchemas,
                    visitedDeclarations,
                    byIdentityKey
                );
                expandStaticSchemaClosure(
                    rootFile,
                    defFile,
                    targetTypeDef.getSchemaType(),
                    targetScope,
                    groundingMemo,
                    visitedSchemas,
                    visitedDeclarations,
                    byIdentityKey
                );
            }
            return;
        }

        SchemaConstructor ctor = currentSchema.getSchemaConstructor();
        if (ctor != null) {
            for (SchemaType child : collectDirectChildSchemas(ctor)) {
                expandStaticSchemaClosure(
                    rootFile,
                    contextFile,
                    child,
                    targetScope,
                    groundingMemo,
                    visitedSchemas,
                    visitedDeclarations,
                    byIdentityKey
                );
            }
        }
    }

    private static void expandStaticMetadataFacetConstants(
        PsiFile rootFile,
        @Nullable MetadataMap metadataMap,
        StvnNamespaceScope targetScope,
        Map<PsiElement, Integer> groundingMemo,
        Set<PsiElement> visitedSchemas,
        Set<PsiElement> visitedDeclarations,
        Map<String, KeyedSymbolEntry> byIdentityKey
    ) {
        if (metadataMap == null) {
            return;
        }
        for (var entry : metadataMap.getMetadataEntryList()) {
            var mv = entry.getMetadataValue();
            if (mv != null && mv.getValueKeyword() != null && !isNonConstantValueKeyword(mv.getValueKeyword())) {
                expandStaticConstantReference(
                    rootFile,
                    mv.getValueKeyword(),
                    targetScope,
                    groundingMemo,
                    visitedSchemas,
                    visitedDeclarations,
                    byIdentityKey
                );
            }
        }
    }

    private static void expandStaticConstantReference(
        PsiFile rootFile,
        ValueKeyword constRef,
        StvnNamespaceScope targetScope,
        Map<PsiElement, Integer> groundingMemo,
        Set<PsiElement> visitedSchemas,
        Set<PsiElement> visitedDeclarations,
        Map<String, KeyedSymbolEntry> byIdentityKey
    ) {
        ConstantDefinition constDef = recordConstantSymbolOnly(
            rootFile,
            constRef,
            targetScope,
            groundingMemo,
            byIdentityKey
        );
        if (constDef != null) {
            expandStaticConstantDefinitionDeclaration(
                rootFile,
                constDef,
                targetScope,
                groundingMemo,
                visitedSchemas,
                visitedDeclarations,
                byIdentityKey
            );
        }
    }

    private static void expandStaticConstantDefinitionDeclaration(
        PsiFile rootFile,
        ConstantDefinition constDef,
        StvnNamespaceScope targetScope,
        Map<PsiElement, Integer> groundingMemo,
        Set<PsiElement> visitedSchemas,
        Set<PsiElement> visitedDeclarations,
        Map<String, KeyedSymbolEntry> byIdentityKey
    ) {
        PsiFile defFile = constDef.getContainingFile();
        if (defFile != null && StvnPreludeBridge.isPreludeFile(defFile)) {
            return;
        }
        if (!visitedDeclarations.add(constDef)) {
            return;
        }
        PsiFile effectiveDefFile = defFile != null ? defFile : rootFile;
        expandStaticMetadataFacetConstants(
            rootFile,
            constDef.getMetadataMap(),
            targetScope,
            groundingMemo,
            visitedSchemas,
            visitedDeclarations,
            byIdentityKey
        );
        expandStaticSchemaClosure(
            rootFile,
            effectiveDefFile,
            constDef.getSchemaType(),
            targetScope,
            groundingMemo,
            visitedSchemas,
            visitedDeclarations,
            byIdentityKey
        );
        if (constDef.getValue() != null) {
            for (ValueKeyword nestedKw : PsiTreeUtil.findChildrenOfType(constDef.getValue(), ValueKeyword.class)) {
                if (!isNonConstantValueKeyword(nestedKw)) {
                    expandStaticConstantReference(
                        rootFile,
                        nestedKw,
                        targetScope,
                        groundingMemo,
                        visitedSchemas,
                        visitedDeclarations,
                        byIdentityKey
                    );
                }
            }
        }
    }

    private static @Nullable ConstantDefinition recordConstantSymbolOnly(
        PsiFile rootFile,
        ValueKeyword constRef,
        StvnNamespaceScope targetScope,
        Map<PsiElement, Integer> groundingMemo,
        Map<String, KeyedSymbolEntry> byIdentityKey
    ) {
        PsiElement resolvedElem = StvnConstantReference.resolveConstantWithContext(constRef);
        if (resolvedElem != null && PsiTreeUtil.getParentOfType(resolvedElem, EnumDef.class, false) != null) {
            return null;
        }
        ConstantDefinition constDef = resolvedElem != null
            ? StvnPsiUtils.resolveTargetConstantDefinition(resolvedElem)
            : StvnTypeResolver.resolveContextAwareConstantDefinition(constRef);
        if (constDef == null || constDef.getValueKeyword() == null) {
            return null;
        }
        ResolvedConstantSymbol resolvedConst = resolveConstantSymbolForClosure(rootFile, constDef, resolvedElem);
        int depth = computeVopGroundingDepthForDeclaration(constDef, groundingMemo);
        byIdentityKey.putIfAbsent(
            resolvedConst.identityKey(),
            new KeyedSymbolEntry(
                resolvedConst.identityKey(),
                new StvnNamespaceSymbolEntry(
                    resolvedConst.displayName(),
                    resolvedConst.source(),
                    resolvedConst.upstreamTarget(),
                    resolvedConst.resolvedType(),
                    depth,
                    resolvedConst.navigationTarget(),
                    resolvedConst.isPrelude(),
                    resolvedConst.navigationTarget().getTextOffset(),
                    targetScope
                ),
                constDef
            )
        );
        return constDef;
    }

    // =========================================================================
    // Target 1 — Dual-Cursor Instantiated :body Pruning, Ceiling & Fallback
    // =========================================================================

    private static BodyCollectionResult collectInstantiatedBodySymbolsInternal(
        PsiFile rootFile,
        List<KeyedSymbolEntry> defsKeyed,
        List<KeyedSymbolEntry> optionATypeClosureKeyed,
        Map<PsiElement, Integer> groundingMemo,
        long bodyTimeoutNanos,
        @Nullable AtomicLong bodyStepCounterOut
    ) {
        BodyEntry bodyEntry = findPrimaryBodyEntry(rootFile);
        if (bodyEntry == null || bodyEntry.getValue() == null) {
            return new BodyCollectionResult(List.of(), false);
        }

        // Zero-pre-scan saturation ceiling: Types(:type_A) U Constants(:defs_lexical) U Constants(:type_A)
        Set<String> remainingCeiling = new HashSet<>(optionATypeClosureKeyed.size() + defsKeyed.size());
        for (KeyedSymbolEntry typeItem : optionATypeClosureKeyed) {
            remainingCeiling.add(typeItem.identityKey());
        }
        for (KeyedSymbolEntry defsItem : defsKeyed) {
            if (StvnNamespaceBrowserPopup.isConstantSymbol(defsItem.entry())) {
                remainingCeiling.add(defsItem.identityKey());
            }
        }

        if (bodyTimeoutNanos <= 0L) {
            return new BodyCollectionResult(
                buildConservativeBodyTimeoutFallback(rootFile, defsKeyed, optionATypeClosureKeyed, groundingMemo),
                true
            );
        }

        StvnCompiledDocumentCache.CompiledSnapshot compiledSnapshot = StvnCompiledDocumentCache.getSnapshot(rootFile);
        StvnValue rootIrPayload = compiledSnapshot.payload().orElse(null);
        TypeEntry typeEntry = findPrimaryTypeEntry(rootFile);
        SchemaType rootPsiSchema = typeEntry != null ? typeEntry.getSchemaType() : null;

        InstantiatedBodyWalker walker = new InstantiatedBodyWalker(
            rootFile,
            compiledSnapshot.catalog(),
            groundingMemo,
            remainingCeiling,
            bodyTimeoutNanos,
            bodyStepCounterOut
        );

        try {
            walker.walkInstantiatedValue(rootFile, rootPsiSchema, rootIrPayload, bodyEntry.getValue());
        } catch (BodyTraversalAbortException abort) {
            if (abort.timedOut) {
                return new BodyCollectionResult(
                    buildConservativeBodyTimeoutFallback(rootFile, defsKeyed, optionATypeClosureKeyed, groundingMemo),
                    true
                );
            }
        }

        return new BodyCollectionResult(new ArrayList<>(walker.collectedByKey.values()), false);
    }

    private static List<KeyedSymbolEntry> buildConservativeBodyTimeoutFallback(
        PsiFile rootFile,
        List<KeyedSymbolEntry> defsKeyed,
        List<KeyedSymbolEntry> optionATypeClosureKeyed,
        Map<PsiElement, Integer> groundingMemo
    ) {
        Map<String, KeyedSymbolEntry> fallbackByKey = new LinkedHashMap<>();
        Set<PsiElement> visitedSchemas = Collections.newSetFromMap(new IdentityHashMap<>());
        Set<PsiElement> visitedDeclarations = Collections.newSetFromMap(new IdentityHashMap<>());

        for (KeyedSymbolEntry typeItem : optionATypeClosureKeyed) {
            StvnNamespaceSymbolEntry e = typeItem.entry();
            fallbackByKey.putIfAbsent(
                typeItem.identityKey(),
                new KeyedSymbolEntry(
                    typeItem.identityKey(),
                    new StvnNamespaceSymbolEntry(
                        e.name(),
                        e.source(),
                        e.upstreamTarget(),
                        e.resolvedType(),
                        e.useDepth(),
                        e.targetElement(),
                        e.isPrelude(),
                        e.navigationOffset(),
                        StvnNamespaceScope.BODY
                    ),
                    typeItem.constantDef()
                )
            );
        }

        for (KeyedSymbolEntry defsItem : defsKeyed) {
            StvnNamespaceSymbolEntry e = defsItem.entry();
            if (!StvnNamespaceBrowserPopup.isConstantSymbol(e)) {
                continue;
            }
            fallbackByKey.putIfAbsent(
                defsItem.identityKey(),
                new KeyedSymbolEntry(
                    defsItem.identityKey(),
                    new StvnNamespaceSymbolEntry(
                        e.name(),
                        e.source(),
                        e.upstreamTarget(),
                        e.resolvedType(),
                        e.useDepth(),
                        e.targetElement(),
                        e.isPrelude(),
                        e.navigationOffset(),
                        StvnNamespaceScope.BODY
                    ),
                    defsItem.constantDef()
                )
            );
            if (defsItem.constantDef() != null) {
                expandStaticConstantDefinitionDeclaration(
                    rootFile,
                    defsItem.constantDef(),
                    StvnNamespaceScope.BODY,
                    groundingMemo,
                    visitedSchemas,
                    visitedDeclarations,
                    fallbackByKey
                );
            }
        }

        return new ArrayList<>(fallbackByKey.values());
    }

    private static final class InstantiatedBodyWalker {
        private final PsiFile rootFile;
        private final StvnDefsCatalog irCatalog;
        private final Map<PsiElement, Integer> groundingMemo;
        private final Set<String> remainingCeiling;
        private final long timeoutNanos;
        private final long deadlineNanos;
        private final @Nullable AtomicLong externalStepCounter;
        private final Map<String, KeyedSymbolEntry> collectedByKey = new LinkedHashMap<>();
        private final Set<ConstantDefinition> expandedConstants = Collections.newSetFromMap(new IdentityHashMap<>());
        private long steps;

        private InstantiatedBodyWalker(
            PsiFile rootFile,
            StvnDefsCatalog irCatalog,
            Map<PsiElement, Integer> groundingMemo,
            Set<String> remainingCeiling,
            long timeoutNanos,
            @Nullable AtomicLong externalStepCounter
        ) {
            this.rootFile = rootFile;
            this.irCatalog = irCatalog;
            this.groundingMemo = groundingMemo;
            this.remainingCeiling = remainingCeiling;
            this.timeoutNanos = timeoutNanos;
            this.deadlineNanos = System.nanoTime() + timeoutNanos;
            this.externalStepCounter = externalStepCounter;
        }

        private void tickAndCheckBudget() {
            long s = ++steps;
            if (externalStepCounter != null) {
                externalStepCounter.incrementAndGet();
            }
            if (timeoutNanos <= 0L) {
                throw BodyTraversalAbortException.TIMEOUT;
            }
            if ((s & 0x3FL) == 0L) {
                ProgressManager.checkCanceled();
                if (System.nanoTime() - deadlineNanos >= 0L) {
                    throw BodyTraversalAbortException.TIMEOUT;
                }
            }
        }

        private void checkShortCircuitAtBoundary() {
            if (remainingCeiling.isEmpty()) {
                throw BodyTraversalAbortException.SATURATED;
            }
        }

        private void walkInstantiatedValue(
            PsiFile contextFile,
            @Nullable SchemaType governingPsiSchema,
            @Nullable StvnValue alignedIrValue,
            @Nullable Value currentPsiValue
        ) {
            tickAndCheckBudget();
            StvnValue irVal = alignedIrValue instanceof StvnValue.StvnErrorValue ? null : alignedIrValue;

            UnwrappedActiveSchema unwrapped = unwrapActiveNominalSpine(contextFile, governingPsiSchema);

            if (currentPsiValue != null && currentPsiValue.getValueKeyword() != null) {
                ValueKeyword vk = currentPsiValue.getValueKeyword();
                String rawKw = vk.getText().trim();
                if (StvnVocabulary.VAL_NONE.equals(rawKw) || StvnVocabulary.VAL_NONE_SHORT.equals(rawKw)) {
                    return;
                }
                if (!isNonConstantValueKeyword(vk)) {
                    recordAndExpandConstantRef(vk);
                    if (unwrapped != null && unwrapped.ctor() != null) {
                        recordImplicitOuterSumSpinesForConstantSlot(unwrapped, irVal, vk);
                    }
                    checkShortCircuitAtBoundary();
                    return;
                }
            }

            if (unwrapped == null || unwrapped.ctor() == null) {
                if (currentPsiValue != null) {
                    walkUntypedPsiSubtreeForConstants(currentPsiValue);
                }
                return;
            }

            SchemaConstructor ctor = unwrapped.ctor();
            PsiFile ctorFile = unwrapped.contextFile();

            SumType sumType = ctor.getSumType();
            if (sumType != null) {
                if (sumType.getEnumDef() != null) {
                    return;
                }
                List<SchemaType> branchSchemas = collectDirectChildSchemas(ctor);
                if (sumType.getNode().findChildByType(StvnTypes.KW_OPTION) != null) {
                    walkOptionValue(ctorFile, !branchSchemas.isEmpty() ? branchSchemas.get(0) : null, irVal, currentPsiValue);
                    return;
                }
                if (sumType.getNode().findChildByType(StvnTypes.KW_EITHER) != null) {
                    walkEitherValue(ctorFile, branchSchemas, irVal, currentPsiValue);
                    return;
                }
                if (sumType.getNode().findChildByType(StvnTypes.KW_UNION) != null) {
                    walkUnionValue(ctorFile, branchSchemas, irVal, currentPsiValue);
                    return;
                }
            }

            ProductType prodType = ctor.getProductType();
            if (prodType != null) {
                walkTupleValue(ctorFile, prodType.getSchemaTypeList(), irVal, currentPsiValue);
                return;
            }

            CollectionType collType = ctor.getCollectionType();
            if (collType != null) {
                boolean isMap = collType.getNode().findChildByType(StvnTypes.COLL_MAP) != null;
                List<SchemaType> argSchemas = collType.getSchemaTypeList();
                if (isMap) {
                    walkMapValue(
                        ctorFile,
                        argSchemas.size() >= 1 ? argSchemas.get(0) : null,
                        argSchemas.size() >= 2 ? argSchemas.get(1) : null,
                        irVal,
                        currentPsiValue
                    );
                } else {
                    walkListCollectionValue(
                        ctorFile,
                        !argSchemas.isEmpty() ? argSchemas.get(0) : null,
                        irVal,
                        currentPsiValue
                    );
                }
                return;
            }

            if (currentPsiValue != null) {
                walkUntypedPsiSubtreeForConstants(currentPsiValue);
            }
        }

        private void walkOptionValue(
            PsiFile ctorFile,
            @Nullable SchemaType innerSchema,
            @Nullable StvnValue irVal,
            @Nullable Value currentPsiValue
        ) {
            if (irVal instanceof StvnValue.StvnOption irOpt) {
                if (irOpt.value().isEmpty()) {
                    return;
                }
                Value innerPsi = currentPsiValue != null && currentPsiValue.getExplicitOptionValue() != null
                    ? currentPsiValue.getExplicitOptionValue().getValue()
                    : currentPsiValue;
                walkInstantiatedValue(ctorFile, innerSchema, irOpt.value().get(), innerPsi);
                return;
            }
            if (currentPsiValue == null) {
                return;
            }
            ExplicitOptionValue expOpt = currentPsiValue.getExplicitOptionValue();
            if (expOpt != null) {
                if (expOpt.getNoneLiteral() != null || expOpt.getNoneShortLiteral() != null) {
                    return;
                }
                if (expOpt.getValue() != null) {
                    walkInstantiatedValue(ctorFile, innerSchema, null, expOpt.getValue());
                }
                return;
            }
            walkInstantiatedValue(ctorFile, innerSchema, null, currentPsiValue);
        }

        private void walkEitherValue(
            PsiFile ctorFile,
            List<SchemaType> branchSchemas,
            @Nullable StvnValue irVal,
            @Nullable Value currentPsiValue
        ) {
            if (irVal instanceof StvnValue.StvnEither irEither) {
                int idx = irEither.branch() == StvnValue.EitherBranch.LEFT ? 0 : 1;
                SchemaType chosenSchema = idx < branchSchemas.size() ? branchSchemas.get(idx) : null;
                Value innerPsi = currentPsiValue != null && currentPsiValue.getExplicitEitherValue() != null
                    ? currentPsiValue.getExplicitEitherValue().getValue()
                    : currentPsiValue;
                walkInstantiatedValue(ctorFile, chosenSchema, irEither.value(), innerPsi);
                return;
            }
            if (currentPsiValue == null) {
                return;
            }
            ExplicitEitherValue expEither = currentPsiValue.getExplicitEitherValue();
            if (expEither != null) {
                int idx = (expEither.getLeftLiteral() != null || expEither.getLeftShortLiteral() != null) ? 0 : 1;
                SchemaType chosenSchema = idx < branchSchemas.size() ? branchSchemas.get(idx) : null;
                walkInstantiatedValue(ctorFile, chosenSchema, null, expEither.getValue());
                return;
            }
            // Implicit Rule B defaults to Right (index 1); fall back to Left only if Right is structurally incompatible
            SchemaType rightSchema = branchSchemas.size() >= 2 ? branchSchemas.get(1) : null;
            SchemaType leftSchema = !branchSchemas.isEmpty() ? branchSchemas.get(0) : null;
            if (rightSchema != null
                    && doesPsiBranchAcceptImplicitValue(rootFile, ctorFile, rightSchema, currentPsiValue, new HashSet<>())) {
                walkInstantiatedValue(ctorFile, rightSchema, null, currentPsiValue);
            } else if (leftSchema != null
                    && doesPsiBranchAcceptImplicitValue(rootFile, ctorFile, leftSchema, currentPsiValue, new HashSet<>())) {
                walkInstantiatedValue(ctorFile, leftSchema, null, currentPsiValue);
            } else {
                walkInstantiatedValue(ctorFile, rightSchema, null, currentPsiValue);
            }
        }

        private void walkUnionValue(
            PsiFile ctorFile,
            List<SchemaType> branchSchemas,
            @Nullable StvnValue irVal,
            @Nullable Value currentPsiValue
        ) {
            if (irVal instanceof StvnValue.StvnUnion irUnion) {
                int idx = irUnion.oneBasedBranchIndex().intValueExact() - 1;
                SchemaType chosenSchema = (idx >= 0 && idx < branchSchemas.size()) ? branchSchemas.get(idx) : null;
                Value innerPsi = currentPsiValue != null && currentPsiValue.getExplicitUnionValue() != null
                    ? currentPsiValue.getExplicitUnionValue().getValue()
                    : currentPsiValue;
                walkInstantiatedValue(ctorFile, chosenSchema, irUnion.value(), innerPsi);
                return;
            }
            if (currentPsiValue == null) {
                return;
            }
            ExplicitUnionValue expUnion = currentPsiValue.getExplicitUnionValue();
            if (expUnion != null) {
                int idx = parseExplicitUnionZeroBasedBranchIndex(expUnion);
                SchemaType chosenSchema = (idx >= 0 && idx < branchSchemas.size()) ? branchSchemas.get(idx) : null;
                if (expUnion.getValue() != null) {
                    walkInstantiatedValue(ctorFile, chosenSchema, null, expUnion.getValue());
                }
                return;
            }
            List<SchemaType> matchingBranches = selectPsiImplicitUnionBranches(
                rootFile,
                ctorFile,
                branchSchemas,
                currentPsiValue
            );
            if (matchingBranches.isEmpty()) {
                walkUntypedPsiSubtreeForConstants(currentPsiValue);
                return;
            }
            for (SchemaType matchedBranch : matchingBranches) {
                walkInstantiatedValue(ctorFile, matchedBranch, null, currentPsiValue);
            }
        }

        private void walkTupleValue(
            PsiFile ctorFile,
            List<SchemaType> slotSchemas,
            @Nullable StvnValue irVal,
            @Nullable Value currentPsiValue
        ) {
            TupleLiteral tupleLit = (currentPsiValue != null && currentPsiValue.getCollectionValue() != null)
                ? currentPsiValue.getCollectionValue().getTupleLiteral()
                : null;
            List<Value> psiElems = tupleLit != null ? tupleLit.getValueList() : List.of();
            List<StvnValue> irElems = irVal instanceof StvnValue.StvnTuple irTuple ? irTuple.elements() : List.of();
            boolean alignIr = !irElems.isEmpty() && (psiElems.isEmpty() || irElems.size() == psiElems.size());

            int count = Math.max(psiElems.size(), alignIr ? irElems.size() : 0);
            if (count == 0 && currentPsiValue != null && tupleLit == null) {
                walkUntypedPsiSubtreeForConstants(currentPsiValue);
                return;
            }
            for (int i = 0; i < count; i++) {
                checkShortCircuitAtBoundary();
                SchemaType slotSchema = i < slotSchemas.size() ? slotSchemas.get(i) : null;
                StvnValue elemIr = (alignIr && i < irElems.size()) ? irElems.get(i) : null;
                Value elemPsi = i < psiElems.size() ? psiElems.get(i) : null;
                walkInstantiatedValue(ctorFile, slotSchema, elemIr, elemPsi);
                checkShortCircuitAtBoundary();
            }
        }

        private void walkListCollectionValue(
            PsiFile ctorFile,
            @Nullable SchemaType elemSchema,
            @Nullable StvnValue irVal,
            @Nullable Value currentPsiValue
        ) {
            ListLiteral listLit = (currentPsiValue != null && currentPsiValue.getCollectionValue() != null)
                ? currentPsiValue.getCollectionValue().getListLiteral()
                : null;
            List<Value> psiElems = listLit != null ? listLit.getValueList() : List.of();
            List<StvnValue> irElems;
            if (irVal instanceof StvnValue.StvnSeq irSeq) {
                irElems = irSeq.elements();
            } else if (irVal instanceof StvnValue.StvnSet irSet) {
                irElems = irSet.elements();
            } else {
                irElems = List.of();
            }

            if (listLit != null && psiElems.isEmpty()) {
                // Empty collection literal []: 0 elements instantiated, so inner elemSchema is not expanded.
                return;
            }
            if (listLit == null && irElems.isEmpty()) {
                if (currentPsiValue != null) {
                    walkUntypedPsiSubtreeForConstants(currentPsiValue);
                }
                return;
            }

            boolean alignIr = !irElems.isEmpty() && (psiElems.isEmpty() || irElems.size() == psiElems.size());
            int count = Math.max(psiElems.size(), alignIr ? irElems.size() : 0);
            for (int i = 0; i < count; i++) {
                checkShortCircuitAtBoundary();
                StvnValue elemIr = (alignIr && i < irElems.size()) ? irElems.get(i) : null;
                Value elemPsi = i < psiElems.size() ? psiElems.get(i) : null;
                walkInstantiatedValue(ctorFile, elemSchema, elemIr, elemPsi);
                checkShortCircuitAtBoundary();
            }
        }

        private void walkMapValue(
            PsiFile ctorFile,
            @Nullable SchemaType keySchema,
            @Nullable SchemaType valSchema,
            @Nullable StvnValue irVal,
            @Nullable Value currentPsiValue
        ) {
            MapLiteral mapLit = (currentPsiValue != null && currentPsiValue.getCollectionValue() != null)
                ? currentPsiValue.getCollectionValue().getMapLiteral()
                : null;
            List<MapEntry> psiEntries = mapLit != null ? mapLit.getMapEntryList() : List.of();
            List<StvnValue.KeyValueEntry> irEntries = irVal instanceof StvnValue.StvnMap irMap
                ? irMap.entries()
                : List.of();

            if (mapLit != null && psiEntries.isEmpty()) {
                // Empty map literal {}: 0 entries instantiated, so neither keySchema nor valSchema is expanded.
                return;
            }
            if (mapLit == null && irEntries.isEmpty()) {
                if (currentPsiValue != null) {
                    walkUntypedPsiSubtreeForConstants(currentPsiValue);
                }
                return;
            }

            boolean alignIr = !irEntries.isEmpty() && (psiEntries.isEmpty() || irEntries.size() == psiEntries.size());
            int count = Math.max(psiEntries.size(), alignIr ? irEntries.size() : 0);
            for (int i = 0; i < count; i++) {
                checkShortCircuitAtBoundary();
                StvnValue.KeyValueEntry irKv = (alignIr && i < irEntries.size()) ? irEntries.get(i) : null;
                StvnValue irKey = irKv != null ? irKv.key() : null;
                StvnValue irMapped = irKv != null ? irKv.value() : null;
                MapEntry psiEntry = i < psiEntries.size() ? psiEntries.get(i) : null;

                if (psiEntry == null) {
                    walkInstantiatedValue(ctorFile, keySchema, irKey, null);
                    walkInstantiatedValue(ctorFile, valSchema, irMapped, null);
                } else {
                    StvnMapEntryPsiUtil.MapEntrySlots slots = StvnMapEntryPsiUtil.extractSlots(psiEntry);
                    if (slots != null) {
                        if (slots.keyValue() != null) {
                            walkInstantiatedValue(ctorFile, keySchema, irKey, slots.keyValue());
                        } else {
                            walkInstantiatedValue(ctorFile, keySchema, irKey, null);
                            if (slots.keyElement() instanceof ValueKeyword vk && !isNonConstantValueKeyword(vk)) {
                                recordAndExpandConstantRef(vk);
                            }
                        }
                        walkInstantiatedValue(ctorFile, valSchema, irMapped, slots.mappedValue());
                    } else {
                        List<Value> rawVals = psiEntry.getValueList();
                        if (!rawVals.isEmpty()) {
                            walkInstantiatedValue(ctorFile, keySchema, irKey, rawVals.get(0));
                        }
                        if (rawVals.size() >= 2) {
                            walkInstantiatedValue(ctorFile, valSchema, irMapped, rawVals.get(1));
                        }
                        for (int extra = 2; extra < rawVals.size(); extra++) {
                            walkUntypedPsiSubtreeForConstants(rawVals.get(extra));
                        }
                    }
                }
                checkShortCircuitAtBoundary();
            }
        }

        private void recordImplicitOuterSumSpinesForConstantSlot(
            UnwrappedActiveSchema startUnwrapped,
            @Nullable StvnValue irVal,
            ValueKeyword constKw
        ) {
            SchemaConstructor ctor = startUnwrapped.ctor();
            if (ctor == null || ctor.getSumType() == null || ctor.getSumType().getEnumDef() != null) {
                return;
            }
            SumType sumType = ctor.getSumType();
            List<SchemaType> branches = collectDirectChildSchemas(ctor);
            if (irVal instanceof StvnValue.StvnOption irOpt
                    && sumType.getNode().findChildByType(StvnTypes.KW_OPTION) != null) {
                if (irOpt.value().isPresent() && !branches.isEmpty()) {
                    UnwrappedActiveSchema next = unwrapActiveNominalSpine(startUnwrapped.contextFile(), branches.get(0));
                    if (next != null) {
                        recordImplicitOuterSumSpinesForConstantSlot(next, irOpt.value().get(), constKw);
                    }
                }
                return;
            }
            if (irVal instanceof StvnValue.StvnEither irEither
                    && sumType.getNode().findChildByType(StvnTypes.KW_EITHER) != null) {
                int idx = irEither.branch() == StvnValue.EitherBranch.LEFT ? 0 : 1;
                if (idx < branches.size()) {
                    UnwrappedActiveSchema next = unwrapActiveNominalSpine(startUnwrapped.contextFile(), branches.get(idx));
                    if (next != null) {
                        recordImplicitOuterSumSpinesForConstantSlot(next, irEither.value(), constKw);
                    }
                }
                return;
            }
            if (irVal instanceof StvnValue.StvnUnion irUnion
                    && sumType.getNode().findChildByType(StvnTypes.KW_UNION) != null) {
                int idx = irUnion.oneBasedBranchIndex().intValueExact() - 1;
                if (idx >= 0 && idx < branches.size()) {
                    UnwrappedActiveSchema next = unwrapActiveNominalSpine(startUnwrapped.contextFile(), branches.get(idx));
                    if (next != null) {
                        recordImplicitOuterSumSpinesForConstantSlot(next, irUnion.value(), constKw);
                    }
                }
                return;
            }
            if (irVal == null && constKw.getParent() instanceof Value constPsiVal) {
                if (sumType.getNode().findChildByType(StvnTypes.KW_OPTION) != null && !branches.isEmpty()) {
                    if (doesPsiBranchAcceptImplicitValue(
                            rootFile, startUnwrapped.contextFile(), branches.get(0), constPsiVal, new HashSet<>())) {
                        unwrapActiveNominalSpine(startUnwrapped.contextFile(), branches.get(0));
                    }
                } else if (sumType.getNode().findChildByType(StvnTypes.KW_EITHER) != null && branches.size() >= 2) {
                    if (doesPsiBranchAcceptImplicitValue(
                            rootFile, startUnwrapped.contextFile(), branches.get(1), constPsiVal, new HashSet<>())) {
                        unwrapActiveNominalSpine(startUnwrapped.contextFile(), branches.get(1));
                    } else if (doesPsiBranchAcceptImplicitValue(
                            rootFile, startUnwrapped.contextFile(), branches.get(0), constPsiVal, new HashSet<>())) {
                        unwrapActiveNominalSpine(startUnwrapped.contextFile(), branches.get(0));
                    }
                } else if (sumType.getNode().findChildByType(StvnTypes.KW_UNION) != null) {
                    for (SchemaType matched : selectPsiImplicitUnionBranches(
                            rootFile, startUnwrapped.contextFile(), branches, constPsiVal)) {
                        unwrapActiveNominalSpine(startUnwrapped.contextFile(), matched);
                    }
                }
            }
        }

        private @Nullable UnwrappedActiveSchema unwrapActiveNominalSpine(
            PsiFile startContextFile,
            @Nullable SchemaType startSchema
        ) {
            if (startSchema == null) {
                return null;
            }
            PsiFile currFile = startContextFile;
            SchemaType currSchema = startSchema;
            Set<PsiElement> spineVisited = Collections.newSetFromMap(new IdentityHashMap<>());

            while (currSchema != null && spineVisited.add(currSchema)) {
                tickAndCheckBudget();
                recordMetadataFacetConstants(currSchema.getMetadataMap());

                TypeKeyword kw = currSchema.getTypeKeyword();
                if (kw != null) {
                    String rawRef = kw.getText().trim();
                    if (StvnVocabulary.isBaseScalarType(rawRef)) {
                        return new UnwrappedActiveSchema(currFile, currSchema, null);
                    }
                    ResolvedTypeSymbol resolvedSym = resolveTypeSymbolForClosure(rootFile, currFile, kw);
                    if (resolvedSym == null) {
                        return null;
                    }
                    TypeDefinition targetTypeDef = resolvedSym.underlyingTypeDef();
                    int depth = targetTypeDef != null
                        ? computeVopGroundingDepthForDeclaration(targetTypeDef, groundingMemo)
                        : 0;
                    collectedByKey.putIfAbsent(
                        resolvedSym.identityKey(),
                        new KeyedSymbolEntry(
                            resolvedSym.identityKey(),
                            new StvnNamespaceSymbolEntry(
                                resolvedSym.displayName(),
                                resolvedSym.source(),
                                resolvedSym.upstreamTarget(),
                                resolvedSym.resolvedType(),
                                depth,
                                resolvedSym.navigationTarget(),
                                resolvedSym.isPrelude(),
                                resolvedSym.navigationTarget().getTextOffset(),
                                StvnNamespaceScope.BODY
                            ),
                            null
                        )
                    );
                    remainingCeiling.remove(resolvedSym.identityKey());

                    if (targetTypeDef == null || resolvedSym.isPrelude() || !spineVisited.add(targetTypeDef)) {
                        return new UnwrappedActiveSchema(currFile, currSchema, null);
                    }
                    currFile = targetTypeDef.getContainingFile() != null
                        ? targetTypeDef.getContainingFile()
                        : currFile;
                    recordMetadataFacetConstants(targetTypeDef.getMetadataMap());
                    currSchema = targetTypeDef.getSchemaType();
                    continue;
                }

                return new UnwrappedActiveSchema(currFile, currSchema, currSchema.getSchemaConstructor());
            }
            return null;
        }

        private void recordMetadataFacetConstants(@Nullable MetadataMap metadataMap) {
            if (metadataMap == null) {
                return;
            }
            for (var entry : metadataMap.getMetadataEntryList()) {
                var mv = entry.getMetadataValue();
                if (mv != null && mv.getValueKeyword() != null && !isNonConstantValueKeyword(mv.getValueKeyword())) {
                    recordAndExpandConstantRef(mv.getValueKeyword());
                }
            }
        }

        private void recordAndExpandConstantRef(ValueKeyword constRef) {
            tickAndCheckBudget();
            PsiElement resolvedElem = StvnConstantReference.resolveConstantWithContext(constRef);
            if (resolvedElem != null && PsiTreeUtil.getParentOfType(resolvedElem, EnumDef.class, false) != null) {
                return;
            }
            ConstantDefinition constDef = resolvedElem != null
                ? StvnPsiUtils.resolveTargetConstantDefinition(resolvedElem)
                : StvnTypeResolver.resolveContextAwareConstantDefinition(constRef);
            if (constDef == null || constDef.getValueKeyword() == null) {
                return;
            }
            ResolvedConstantSymbol resolvedConst = resolveConstantSymbolForClosure(rootFile, constDef, resolvedElem);
            int depth = computeVopGroundingDepthForDeclaration(constDef, groundingMemo);
            collectedByKey.putIfAbsent(
                resolvedConst.identityKey(),
                new KeyedSymbolEntry(
                    resolvedConst.identityKey(),
                    new StvnNamespaceSymbolEntry(
                        resolvedConst.displayName(),
                        resolvedConst.source(),
                        resolvedConst.upstreamTarget(),
                        resolvedConst.resolvedType(),
                        depth,
                        resolvedConst.navigationTarget(),
                        resolvedConst.isPrelude(),
                        resolvedConst.navigationTarget().getTextOffset(),
                        StvnNamespaceScope.BODY
                    ),
                    constDef
                )
            );

            if (!resolvedConst.isPrelude() && expandedConstants.add(constDef)) {
                PsiFile defFile = constDef.getContainingFile() != null ? constDef.getContainingFile() : rootFile;
                recordMetadataFacetConstants(constDef.getMetadataMap());
                String canonicalConstFqni = buildCanonicalConstantDefFqni(constDef);
                StvnValue constIrValue = irCatalog.findConstant(canonicalConstFqni)
                    .map(StvnDefsCatalog.StvnConstant::value)
                    .orElse(null);
                if (constDef.getSchemaType() != null || constDef.getValue() != null) {
                    walkInstantiatedValue(defFile, constDef.getSchemaType(), constIrValue, constDef.getValue());
                }
            }

            // Remove from remainingCeiling strictly AFTER expanding constDef's nominal spine and transitive deps
            remainingCeiling.remove(resolvedConst.identityKey());
        }

        private void walkUntypedPsiSubtreeForConstants(Value psiValue) {
            tickAndCheckBudget();
            ValueKeyword vk = psiValue.getValueKeyword();
            if (vk != null) {
                if (!isNonConstantValueKeyword(vk)) {
                    recordAndExpandConstantRef(vk);
                    checkShortCircuitAtBoundary();
                }
                return;
            }
            if (psiValue.getExplicitOptionValue() != null) {
                Value inner = psiValue.getExplicitOptionValue().getValue();
                if (inner != null) {
                    walkUntypedPsiSubtreeForConstants(inner);
                }
                return;
            }
            if (psiValue.getExplicitEitherValue() != null) {
                walkUntypedPsiSubtreeForConstants(psiValue.getExplicitEitherValue().getValue());
                return;
            }
            if (psiValue.getExplicitUnionValue() != null) {
                Value inner = psiValue.getExplicitUnionValue().getValue();
                if (inner != null) {
                    walkUntypedPsiSubtreeForConstants(inner);
                }
                return;
            }
            CollectionValue coll = psiValue.getCollectionValue();
            if (coll != null) {
                if (coll.getTupleLiteral() != null) {
                    for (Value elem : coll.getTupleLiteral().getValueList()) {
                        walkUntypedPsiSubtreeForConstants(elem);
                        checkShortCircuitAtBoundary();
                    }
                } else if (coll.getListLiteral() != null) {
                    for (Value elem : coll.getListLiteral().getValueList()) {
                        walkUntypedPsiSubtreeForConstants(elem);
                        checkShortCircuitAtBoundary();
                    }
                } else if (coll.getMapLiteral() != null) {
                    for (MapEntry entry : coll.getMapLiteral().getMapEntryList()) {
                        for (Value kv : entry.getValueList()) {
                            walkUntypedPsiSubtreeForConstants(kv);
                        }
                        checkShortCircuitAtBoundary();
                    }
                }
            }
        }
    }

    private static List<SchemaType> selectPsiImplicitUnionBranches(
        PsiFile rootFile,
        PsiFile contextFile,
        List<SchemaType> branchSchemas,
        Value psiVal
    ) {
        List<SchemaType> matches = new ArrayList<>(1);
        for (SchemaType branch : branchSchemas) {
            if (doesPsiBranchAcceptImplicitValue(rootFile, contextFile, branch, psiVal, new HashSet<>())) {
                matches.add(branch);
            }
        }
        return matches;
    }

    private static boolean doesPsiBranchAcceptImplicitValue(
        PsiFile rootFile,
        PsiFile contextFile,
        @Nullable SchemaType branchSchema,
        @Nullable Value psiVal,
        Set<PsiElement> visited
    ) {
        if (branchSchema == null || psiVal == null || !visited.add(branchSchema)) {
            return false;
        }
        ValueKeyword valKw = psiVal.getValueKeyword();
        if (valKw != null && !isNonConstantValueKeyword(valKw)) {
            PsiElement resolvedElem = StvnConstantReference.resolveConstantWithContext(valKw);
            ConstantDefinition cd = resolvedElem != null
                ? StvnPsiUtils.resolveTargetConstantDefinition(resolvedElem)
                : StvnTypeResolver.resolveContextAwareConstantDefinition(valKw);
            if (cd != null && visited.add(cd)) {
                if (StvnTypeResolver.hasConstantNominalBrandMismatch(cd, branchSchema)) {
                    return false;
                }
                return cd.getValue() == null
                    || doesPsiBranchAcceptImplicitValue(rootFile, contextFile, branchSchema, cd.getValue(), visited);
            }
        }

        TypeKeyword kw = branchSchema.getTypeKeyword();
        if (kw != null) {
            String raw = kw.getText().trim();
            if (StvnVocabulary.isBaseScalarType(raw)) {
                return matchesPrimitiveScalarKind(raw, psiVal);
            }
            ResolvedTypeSymbol sym = resolveTypeSymbolForClosure(rootFile, contextFile, kw);
            if (sym == null || sym.underlyingTypeDef() == null || !visited.add(sym.underlyingTypeDef())) {
                return false;
            }
            var subset = StvnTypeResolver.resolveEnumSubset(sym.underlyingTypeDef());
            if (subset != null) {
                return valKw != null && subset.allowedVariants().contains(valKw.getText().trim());
            }
            PsiFile nextFile = sym.underlyingTypeDef().getContainingFile() != null
                ? sym.underlyingTypeDef().getContainingFile()
                : contextFile;
            return doesPsiBranchAcceptImplicitValue(
                rootFile,
                nextFile,
                sym.underlyingTypeDef().getSchemaType(),
                psiVal,
                visited
            );
        }

        SchemaConstructor ctor = branchSchema.getSchemaConstructor();
        if (ctor == null) {
            return false;
        }
        if (ctor.getAtomicType() != null) {
            return matchesPrimitiveScalarKind(ctor.getAtomicType().getText().trim(), psiVal);
        }
        if (ctor.getProductType() != null) {
            if (psiVal.getCollectionValue() == null || psiVal.getCollectionValue().getTupleLiteral() == null) {
                return false;
            }
            List<SchemaType> fieldSchemas = PsiTreeUtil.getChildrenOfTypeAsList(ctor.getProductType(), SchemaType.class);
            List<Value> elems = psiVal.getCollectionValue().getTupleLiteral().getValueList();
            if (elems.size() != fieldSchemas.size()) {
                return false;
            }
            for (int i = 0; i < elems.size(); i++) {
                if (!doesPsiBranchAcceptImplicitValue(
                        rootFile,
                        contextFile,
                        fieldSchemas.get(i),
                        elems.get(i),
                        new HashSet<>(visited))) {
                    return false;
                }
            }
            return true;
        }
        if (ctor.getCollectionType() != null) {
            if (psiVal.getCollectionValue() == null) {
                return false;
            }
            boolean isMap = ctor.getCollectionType().getNode().findChildByType(StvnTypes.COLL_MAP) != null;
            return isMap
                ? psiVal.getCollectionValue().getMapLiteral() != null
                : psiVal.getCollectionValue().getListLiteral() != null;
        }
        SumType sum = ctor.getSumType();
        if (sum != null) {
            if (sum.getEnumDef() != null) {
                if (valKw == null) {
                    return false;
                }
                String tag = valKw.getText().trim();
                for (ValueKeyword enumVar : sum.getEnumDef().getValueKeywordList()) {
                    if (tag.equals(enumVar.getText().trim())) {
                        return true;
                    }
                }
                return false;
            }
            List<SchemaType> innerBranches = collectDirectChildSchemas(ctor);
            if (sum.getNode().findChildByType(StvnTypes.KW_OPTION) != null) {
                if (psiVal.getExplicitOptionValue() != null) {
                    ExplicitOptionValue expOpt = psiVal.getExplicitOptionValue();
                    if (expOpt.getNoneLiteral() != null || expOpt.getNoneShortLiteral() != null) {
                        return true;
                    }
                    return expOpt.getValue() == null
                        || (!innerBranches.isEmpty()
                            && doesPsiBranchAcceptImplicitValue(
                                rootFile, contextFile, innerBranches.get(0), expOpt.getValue(), new HashSet<>(visited)));
                }
                if (valKw != null) {
                    String rawTag = valKw.getText().trim();
                    if (StvnVocabulary.VAL_NONE.equals(rawTag) || StvnVocabulary.VAL_NONE_SHORT.equals(rawTag)) {
                        return true;
                    }
                }
                return !innerBranches.isEmpty()
                    && doesPsiBranchAcceptImplicitValue(
                        rootFile, contextFile, innerBranches.get(0), psiVal, new HashSet<>(visited));
            }
            if (sum.getNode().findChildByType(StvnTypes.KW_EITHER) != null) {
                if (psiVal.getExplicitEitherValue() != null && innerBranches.size() >= 2) {
                    ExplicitEitherValue expEither = psiVal.getExplicitEitherValue();
                    int idx = (expEither.getLeftLiteral() != null || expEither.getLeftShortLiteral() != null) ? 0 : 1;
                    return doesPsiBranchAcceptImplicitValue(
                        rootFile, contextFile, innerBranches.get(idx), expEither.getValue(), new HashSet<>(visited));
                }
                for (SchemaType inner : innerBranches) {
                    if (doesPsiBranchAcceptImplicitValue(
                            rootFile, contextFile, inner, psiVal, new HashSet<>(visited))) {
                        return true;
                    }
                }
                return false;
            }
            if (sum.getNode().findChildByType(StvnTypes.KW_UNION) != null) {
                if (psiVal.getExplicitUnionValue() != null) {
                    int idx = parseExplicitUnionZeroBasedBranchIndex(psiVal.getExplicitUnionValue());
                    if (idx < 0 || idx >= innerBranches.size()) {
                        return false;
                    }
                    Value payload = psiVal.getExplicitUnionValue().getValue();
                    return payload == null
                        || doesPsiBranchAcceptImplicitValue(
                            rootFile, contextFile, innerBranches.get(idx), payload, new HashSet<>(visited));
                }
                for (SchemaType inner : innerBranches) {
                    if (doesPsiBranchAcceptImplicitValue(
                            rootFile, contextFile, inner, psiVal, new HashSet<>(visited))) {
                        return true;
                    }
                }
                return false;
            }
        }
        return false;
    }

    private static boolean matchesPrimitiveScalarKind(String primitiveType, Value psiVal) {
        if (StvnVocabulary.TYPE_BOOLEAN.equals(primitiveType)) {
            if (psiVal.getBooleanValue() != null) {
                return true;
            }
            return psiVal.getValueKeyword() != null
                && StvnVocabulary.BOOLEAN_KEYWORDS.contains(psiVal.getValueKeyword().getText().trim());
        }
        if (StvnVocabulary.TYPE_INT.equals(primitiveType) || StvnVocabulary.TYPE_TIME_EPOCH.equals(primitiveType)) {
            return psiVal.getIntegerLiteral() != null;
        }
        if (StvnVocabulary.TYPE_FLOAT.equals(primitiveType)) {
            return psiVal.getFloatLiteral() != null;
        }
        if (StvnVocabulary.TYPE_STRING.equals(primitiveType) || StvnVocabulary.TYPE_DATE_TIME.equals(primitiveType)) {
            return psiVal.getStringLiteral() != null;
        }
        return false;
    }

    private static boolean isNonConstantValueKeyword(ValueKeyword valKw) {
        String text = valKw.getText().trim();
        if (StvnVocabulary.BOOLEAN_KEYWORDS.contains(text)
                || StvnVocabulary.CONTROL_KEYWORDS.contains(text)) {
            return true;
        }
        if (text.length() > 1 && Character.isDigit(text.charAt(1))) {
            return true;
        }
        return StvnTypeResolver.resolveGoverningEnumVariant(valKw) != null;
    }

    private static int parseExplicitUnionZeroBasedBranchIndex(ExplicitUnionValue unionVal) {
        PsiElement first = unionVal.getFirstChild();
        if (first == null) {
            return -1;
        }
        String text = first.getText().trim();
        if (!text.startsWith(StvnVocabulary.SIGIL_VALUE) || text.length() <= 1) {
            return -1;
        }
        try {
            int oneBased = Integer.parseInt(text.substring(1));
            return oneBased >= 1 ? oneBased - 1 : -1;
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }

    private static List<SchemaType> collectDirectChildSchemas(SchemaConstructor ctor) {
        if (ctor.getProductType() != null) {
            return ctor.getProductType().getSchemaTypeList();
        }
        if (ctor.getCollectionType() != null) {
            return ctor.getCollectionType().getSchemaTypeList();
        }
        if (ctor.getSumType() != null) {
            return PsiTreeUtil.getChildrenOfTypeAsList(ctor.getSumType(), SchemaType.class);
        }
        return List.of();
    }

    private record ResolvedTypeSymbol(
        String identityKey,
        String displayName,
        String source,
        String upstreamTarget,
        String resolvedType,
        PsiElement navigationTarget,
        @Nullable TypeDefinition underlyingTypeDef,
        boolean isPrelude
    ) {
    }

    private record ResolvedConstantSymbol(
        String identityKey,
        String displayName,
        String source,
        String upstreamTarget,
        String resolvedType,
        PsiElement navigationTarget,
        boolean isPrelude
    ) {
    }

    private static @Nullable ResolvedTypeSymbol resolveTypeSymbolForClosure(
        PsiFile rootFile,
        PsiFile contextFile,
        TypeKeyword referenceKw
    ) {
        PsiElement resolved = new StvnTypeReference(referenceKw).resolve();
        if (resolved == null) {
            resolved = StvnTypeReference.resolveTypeAtContext(referenceKw, referenceKw.getText().trim());
        }
        if (resolved == null) {
            var preludeDef = StvnPreludeBridge.resolvePreludeTypeDefinition(rootFile.getProject(), referenceKw.getText().trim());
            if (preludeDef != null && preludeDef.getTypeKeyword() != null) {
                resolved = preludeDef.getTypeKeyword();
            }
        }
        if (resolved == null) {
            return null;
        }

        // Unwrap UseMapAlias if referenceKw resolved to a local or package-local :use alias
        UseMapAlias directUseAlias = null;
        if (resolved instanceof TypeKeyword rKw && rKw.getParent() instanceof UseMapAlias ua) {
            directUseAlias = ua;
            var list = ua.getTypeKeywordList();
            if (!list.isEmpty() && list.get(0) != null) {
                PsiElement remoteResolved = new StvnTypeReference(list.get(0)).resolve();
                if (remoteResolved != null) {
                    resolved = remoteResolved;
                }
            }
        }

        TypeDefinition targetDef = StvnPsiUtils.resolveTargetTypeDefinition(resolved);
        if (targetDef == null || targetDef.getTypeKeyword() == null) {
            if (directUseAlias != null && directUseAlias.getTypeKeywordList().size() >= 2) {
                var remoteKw = directUseAlias.getTypeKeywordList().get(0);
                var localKw = directUseAlias.getTypeKeywordList().get(1);
                var useElem = PsiTreeUtil.getParentOfType(directUseAlias, UseElement.class);
                String pkg = (useElem != null && useElem.getUseTarget() != null)
                    ? useElem.getUseTarget().getText().trim()
                    : contextFile.getName();
                String upFqni = remoteKw != null ? qualifyTypeWithPackage(pkg, remoteKw.getText().trim()) : referenceKw.getText().trim();
                PsiElement nav = localKw != null ? localKw : referenceKw;
                String name = localKw != null ? localKw.getText().trim() : referenceKw.getText().trim();
                return new ResolvedTypeSymbol("USE_UNRESOLVED:" + upFqni + "::local=" + name, name, pkg, upFqni, upFqni, nav, null, false);
            }
            return null;
        }

        var defKw = targetDef.getTypeKeyword();
        PsiFile defFile = targetDef.getContainingFile();
        boolean isPrelude = defFile != null && StvnPreludeBridge.isPreludeFile(defFile);
        String canonicalFqni = buildCanonicalTypeDefFqni(targetDef);
        String resolvedSchemaText = resolveFormattedTypeStructure(targetDef, new HashSet<>());
        String baseIdentityPrefix = (defFile != null ? defFile.getName() : "") + "::" + canonicalFqni;

        if (directUseAlias != null
                && directUseAlias.getTypeKeywordList().size() >= 2) {
            TypeKeyword localKw = directUseAlias.getTypeKeywordList().get(1);
            UseElement parentUseElem = PsiTreeUtil.getParentOfType(directUseAlias, UseElement.class);
            if (localKw != null && parentUseElem != null && parentUseElem.getUseTarget() != null) {
                String localName = localKw.getText().trim();
                String sourcePkg = parentUseElem.getUseTarget().getText().trim();
                PsiFile aliasFile = directUseAlias.getContainingFile();
                String aliasFileName = aliasFile != null ? aliasFile.getName() : "";
                PackageEnclosure aliasPkg = PsiTreeUtil.getParentOfType(directUseAlias, PackageEnclosure.class);
                String aliasPkgScope = (aliasPkg != null && aliasPkg.getPackagePath() != null)
                    ? aliasPkg.getPackagePath().getText().trim()
                    : "";
                boolean isRootScopeAlias = (aliasFile == null || aliasFile.isEquivalentTo(rootFile))
                    && aliasPkg == null;
                String aliasIdentityKey = isRootScopeAlias
                    ? baseIdentityPrefix + "::local=" + localName
                    : baseIdentityPrefix
                        + "::aliasFile=" + aliasFileName
                        + "::aliasPkg=" + aliasPkgScope
                        + "::local=" + localName;
                return new ResolvedTypeSymbol(
                    aliasIdentityKey,
                    localName,
                    sourcePkg,
                    canonicalFqni,
                    resolvedSchemaText,
                    localKw,
                    targetDef,
                    false
                );
            }
        }

        ProjectedBinding rootBinding = findRootUseBindingForTypeFqni(rootFile, canonicalFqni);
        if (rootBinding != null) {
            PsiElement navTarget = rootBinding.localBindingElement() instanceof TypeKeyword
                ? rootBinding.localBindingElement()
                : defKw;
            return new ResolvedTypeSymbol(
                baseIdentityPrefix + "::local=" + rootBinding.localName(),
                rootBinding.localName(),
                rootBinding.sourcePackage(),
                canonicalFqni,
                resolvedSchemaText,
                navTarget,
                targetDef,
                false
            );
        }

        String identityKey = baseIdentityPrefix + "::local=" + canonicalFqni;

        if (isPrelude) {
            String preludePkg = StvnPreludeBridge.getPreludePackagePath(targetDef);
            return new ResolvedTypeSymbol(
                identityKey,
                canonicalFqni,
                preludePkg,
                StvnNamespaceSymbolEntry.LOCAL_UPSTREAM_DASH,
                resolvedSchemaText,
                defKw,
                targetDef,
                true
            );
        }

        var pkg = PsiTreeUtil.getParentOfType(targetDef, PackageEnclosure.class);
        if (pkg != null && !StvnPsiUtils.hasIllegalTrailingSlash(pkg) && pkg.getPackagePath() != null) {
            String pkgPath = pkg.getPackagePath().getText().trim();
            return new ResolvedTypeSymbol(
                identityKey,
                canonicalFqni,
                pkgPath,
                StvnNamespaceSymbolEntry.LOCAL_UPSTREAM_DASH,
                resolvedSchemaText,
                defKw,
                targetDef,
                false
            );
        }

        String sourceName = defFile != null ? defFile.getName() : rootFile.getName();
        return new ResolvedTypeSymbol(
            identityKey,
            defKw.getText().trim(),
            sourceName,
            StvnNamespaceSymbolEntry.LOCAL_UPSTREAM_DASH,
            resolvedSchemaText,
            defKw,
            targetDef,
            false
        );
    }

    private static ResolvedConstantSymbol resolveConstantSymbolForClosure(
        PsiFile rootFile,
        ConstantDefinition constDef,
        @Nullable PsiElement directReferenceTarget
    ) {
        var defKw = constDef.getValueKeyword();
        PsiFile defFile = constDef.getContainingFile();
        boolean isPrelude = defFile != null && StvnPreludeBridge.isPreludeFile(defFile);
        String canonicalConstFqni = buildCanonicalConstantDefFqni(constDef);
        String baseIdentityPrefix = (defFile != null ? defFile.getName() : "") + "::" + canonicalConstFqni;

        if (directReferenceTarget instanceof ValueKeyword directLocalKw
                && directLocalKw.getParent() instanceof UseMapAlias directUseAlias) {
            UseElement parentUseElem = PsiTreeUtil.getParentOfType(directUseAlias, UseElement.class);
            if (parentUseElem != null && parentUseElem.getUseTarget() != null) {
                String localName = directLocalKw.getText().trim();
                String sourcePkg = parentUseElem.getUseTarget().getText().trim();
                PsiFile aliasFile = directUseAlias.getContainingFile();
                PsiFile typeCtxFile = aliasFile != null ? aliasFile : rootFile;
                String aliasFileName = aliasFile != null ? aliasFile.getName() : "";
                PackageEnclosure aliasPkg = PsiTreeUtil.getParentOfType(directUseAlias, PackageEnclosure.class);
                String aliasPkgScope = (aliasPkg != null && aliasPkg.getPackagePath() != null)
                    ? aliasPkg.getPackagePath().getText().trim()
                    : "";
                String resolvedConstType = formatConstantResolvedType(constDef, typeCtxFile, true);
                boolean isRootScopeAlias = (aliasFile == null || aliasFile.isEquivalentTo(rootFile))
                    && aliasPkg == null;
                String aliasIdentityKey = isRootScopeAlias
                    ? baseIdentityPrefix + "::local=" + localName
                    : baseIdentityPrefix
                        + "::aliasFile=" + aliasFileName
                        + "::aliasPkg=" + aliasPkgScope
                        + "::local=" + localName;
                return new ResolvedConstantSymbol(
                    aliasIdentityKey,
                    localName,
                    sourcePkg,
                    canonicalConstFqni,
                    resolvedConstType,
                    directLocalKw,
                    false
                );
            }
        }

        ProjectedBinding rootBinding = findRootUseBindingForConstantFqni(rootFile, canonicalConstFqni);
        boolean applyRootProjection = rootBinding != null
            || (!isPrelude && PsiTreeUtil.getParentOfType(constDef, PackageEnclosure.class) == null);
        String resolvedConstType = formatConstantResolvedType(constDef, rootFile, applyRootProjection);
        String identityKey = baseIdentityPrefix + "::local="
            + (rootBinding != null ? rootBinding.localName() : canonicalConstFqni);

        if (rootBinding != null) {
            PsiElement navTarget = rootBinding.localBindingElement() instanceof ValueKeyword
                ? rootBinding.localBindingElement()
                : (directReferenceTarget != null ? directReferenceTarget : defKw);
            return new ResolvedConstantSymbol(
                identityKey,
                rootBinding.localName(),
                rootBinding.sourcePackage(),
                canonicalConstFqni,
                resolvedConstType,
                navTarget,
                false
            );
        }

        if (isPrelude) {
            String preludePkg = StvnPreludeBridge.getPreludePackagePath(constDef);
            return new ResolvedConstantSymbol(
                identityKey,
                canonicalConstFqni,
                preludePkg,
                StvnNamespaceSymbolEntry.LOCAL_UPSTREAM_DASH,
                resolvedConstType,
                defKw,
                true
            );
        }

        var pkg = PsiTreeUtil.getParentOfType(constDef, PackageEnclosure.class);
        if (pkg != null && !StvnPsiUtils.hasIllegalTrailingSlash(pkg) && pkg.getPackagePath() != null) {
            String pkgPath = pkg.getPackagePath().getText().trim();
            return new ResolvedConstantSymbol(
                identityKey,
                canonicalConstFqni,
                pkgPath,
                StvnNamespaceSymbolEntry.LOCAL_UPSTREAM_DASH,
                resolvedConstType,
                defKw,
                false
            );
        }

        String sourceName = defFile != null ? defFile.getName() : rootFile.getName();
        return new ResolvedConstantSymbol(
            identityKey,
            defKw.getText().trim(),
            sourceName,
            StvnNamespaceSymbolEntry.LOCAL_UPSTREAM_DASH,
            resolvedConstType,
            defKw,
            false
        );
    }

    private static String formatConstantResolvedType(ConstantDefinition constDef, PsiFile activeRootFile) {
        boolean applyRootUseProjection = !StvnPreludeBridge.isPreludeFile(constDef.getContainingFile())
            && PsiTreeUtil.getParentOfType(constDef, PackageEnclosure.class) == null;
        return formatConstantResolvedType(constDef, activeRootFile, applyRootUseProjection);
    }

    private static String formatConstantResolvedType(
        ConstantDefinition constDef,
        PsiFile activeRootFile,
        boolean applyRootUseProjection
    ) {
        var schemaType = constDef.getSchemaType();
        if (schemaType == null) {
            return "";
        }
        var typeKw = schemaType.getTypeKeyword();
        if (typeKw != null) {
            var hops = StvnTypeReference.extractClickableResolutionHops(typeKw, true);
            if (!hops.isEmpty()) {
                List<String> labels = new ArrayList<>(hops.stream().map(StvnTypeReference.TraceHop::displayLabel).toList());
                if (applyRootUseProjection) {
                    String firstHop = labels.get(0);
                    ProjectedBinding rootBinding = findRootUseBindingForTypeFqni(activeRootFile, firstHop);
                    if (rootBinding != null && !rootBinding.localName().equals(firstHop)) {
                        String localSimple = StvnTypeReference.extractSimpleTypeName(rootBinding.localName());
                        String remoteSimple = StvnTypeReference.extractSimpleTypeName(firstHop);
                        if (!localSimple.equals(remoteSimple)) {
                            labels.add(0, rootBinding.localName());
                        }
                    }
                }
                if (labels.size() == 1) {
                    return labels.get(0);
                }
                return labels.get(0) + " (-> " + String.join(" -> ", labels.subList(1, labels.size())) + ")";
            }
        }
        return StvnSchemaFormatter.formatCompactCanonicalPsiSchema(constDef);
    }

    private static String resolveImportedTypeStructure(PsiFile file, String upstreamFqni) {
        var preludeDef = StvnPreludeBridge.resolvePreludeTypeDefinition(file.getProject(), upstreamFqni);
        if (preludeDef != null) {
            return resolveFormattedTypeStructure(preludeDef, new HashSet<>());
        }
        if (org.stvnadore.core.stdlib.StvnRepoApi.isRepoApiSymbolFqni(upstreamFqni)) {
            var repoDef = StvnPreludeBridge.resolveRepoApiTypeDefinition(file.getProject(), upstreamFqni);
            if (repoDef != null) {
                return resolveFormattedTypeStructure(repoDef, new HashSet<>());
            }
        }
        var resolved = StvnTypeReference.resolveTypeInFile(file, upstreamFqni, new HashSet<>());
        var targetDef = StvnPsiUtils.resolveTargetTypeDefinition(resolved);
        if (targetDef != null) {
            return resolveFormattedTypeStructure(targetDef, new HashSet<>());
        }
        return upstreamFqni;
    }

    private static String resolveImportedConstantType(PsiFile file, String targetPkg, String remoteConstText) {
        String constFqni = buildConstantFqni(targetPkg, remoteConstText);
        ConstantDefinition found = findPackagedConstantDefinition(file, targetPkg, remoteConstText);
        if (found != null) {
            return formatConstantResolvedType(found, file, true);
        }
        return constFqni;
    }

    private static @Nullable ConstantDefinition findPackagedConstantDefinition(
        PsiFile file,
        String targetPkg,
        String remoteConstText
    ) {
        String bareConst = StvnVocabulary.SIGIL_VALUE + stripHash(
            remoteConstText.contains("/")
                ? remoteConstText.substring(remoteConstText.lastIndexOf('/') + 1)
                : remoteConstText
        );
        List<PsiFile> searchFiles = new ArrayList<>();
        searchFiles.add(file);
        searchFiles.addAll(collectTransitiveIncludedFiles(file));
        searchFiles.add(StvnPreludeBridge.getPreludeFile(file.getProject()));

        for (PsiFile candidateFile : searchFiles) {
            for (var pkg : PsiTreeUtil.findChildrenOfType(candidateFile, PackageEnclosure.class)) {
                if (StvnPsiUtils.hasIllegalTrailingSlash(pkg) || pkg.getPackagePath() == null) {
                    continue;
                }
                if (!targetPkg.equals(pkg.getPackagePath().getText().trim())) {
                    continue;
                }
                for (var elem : pkg.getPackageElementList()) {
                    var cDef = elem.getConstantDefinition();
                    if (cDef != null && cDef.getValueKeyword() != null
                            && bareConst.equals(cDef.getValueKeyword().getText().trim())) {
                        return cDef;
                    }
                }
            }
        }
        return null;
    }

    private static String resolveFormattedTypeStructure(TypeDefinition def, Set<PsiElement> visited) {
        if (!visited.add(def)) {
            return def.getTypeKeyword() != null ? def.getTypeKeyword().getText().trim() : "";
        }
        var schemaType = def.getSchemaType();
        if (schemaType == null) {
            return def.getTypeKeyword() != null ? def.getTypeKeyword().getText().trim() : "";
        }
        TypeKeyword parentKw = schemaType.getTypeKeyword();
        if (parentKw != null) {
            String nextRaw = parentKw.getText().trim();
            if (!StvnVocabulary.isBaseScalarType(nextRaw)
                    && !StvnVocabulary.COMPOSITE_CONSTRUCTOR_TYPES.contains(nextRaw)) {
                TypeDefinition parentDef = StvnTypeReference.resolveTypeDefinitionAtContext(parentKw, nextRaw);
                if (parentDef != null && parentDef != def) {
                    return formatDerivedNominalTypeStructure(def, schemaType, parentKw, parentDef);
                }
            }
        }
        return StvnSchemaFormatter.formatCompactCanonicalPsiSchema(def);
    }

    private static String formatDerivedNominalTypeStructure(
        TypeDefinition def,
        SchemaType schemaType,
        TypeKeyword parentKw,
        TypeDefinition firstParentDef
    ) {
        List<MetadataMap> ancestorMapsChildToRoot = new ArrayList<>();
        Set<PsiElement> chainVisited = new HashSet<>();
        chainVisited.add(def);
        TypeDefinition terminalDef = firstParentDef;
        TypeDefinition curr = firstParentDef;
        while (curr != null && chainVisited.add(curr)) {
            terminalDef = curr;
            appendTypeDefinitionMetadataMaps(curr, ancestorMapsChildToRoot);
            SchemaType currSt = curr.getSchemaType();
            TypeKeyword nextKw = currSt != null ? currSt.getTypeKeyword() : null;
            if (nextKw == null || StvnVocabulary.isBaseScalarType(nextKw.getText().trim())) {
                break;
            }
            curr = StvnTypeReference.resolveTypeDefinitionAtContext(nextKw, nextKw.getText().trim());
        }

        boolean isSubset = hasEnumSubsetFacet(def.getMetadataMap()) || hasEnumSubsetFacet(schemaType.getMetadataMap());
        String facetBlock;
        if (isSubset) {
            List<MetadataMap> rootToParentMaps = new ArrayList<>(ancestorMapsChildToRoot.size());
            for (int i = ancestorMapsChildToRoot.size() - 1; i >= 0; i--) {
                rootToParentMaps.add(ancestorMapsChildToRoot.get(i));
            }
            MetadataMap ownMeta = def.getMetadataMap() != null ? def.getMetadataMap() : schemaType.getMetadataMap();
            facetBlock = StvnSchemaFormatter.formatMergedEnumSubsetPsiMetadataMaps(rootToParentMaps, ownMeta);
        } else {
            List<MetadataMap> childToRootMaps = new ArrayList<>();
            appendTypeDefinitionMetadataMaps(def, childToRootMaps);
            childToRootMaps.addAll(ancestorMapsChildToRoot);
            List<MetadataMap> rootToChildMaps = new ArrayList<>(childToRootMaps.size());
            for (int i = childToRootMaps.size() - 1; i >= 0; i--) {
                rootToChildMaps.add(childToRootMaps.get(i));
            }
            facetBlock = StvnSchemaFormatter.formatMergedPsiMetadataMaps(rootToChildMaps);
        }

        List<String> lineageLabels = extractNominalTypeLineageLabels(parentKw, terminalDef, !facetBlock.isEmpty());
        String directParent = lineageLabels.isEmpty() ? parentKw.getText().trim() : lineageLabels.get(0);
        String prefix = facetBlock.isEmpty() ? "" : facetBlock + " ";
        String suffix = lineageLabels.size() > 1
            ? " (-> " + String.join(" -> ", lineageLabels.subList(1, lineageLabels.size())) + ")"
            : "";
        return prefix + directParent + suffix;
    }

    private static void appendTypeDefinitionMetadataMaps(TypeDefinition td, List<MetadataMap> childToRootTarget) {
        if (td.getMetadataMap() != null) {
            childToRootTarget.add(td.getMetadataMap());
        }
        if (td.getSchemaType() != null && td.getSchemaType().getMetadataMap() != null) {
            childToRootTarget.add(td.getSchemaType().getMetadataMap());
        }
    }

    private static List<String> extractNominalTypeLineageLabels(
        TypeKeyword parentKw,
        TypeDefinition terminalDef,
        boolean normalizeTemporalTerminal
    ) {
        var rawHops = StvnTypeReference.extractClickableResolutionHops(parentKw, true);
        List<String> labels = new ArrayList<>(rawHops.size() + 1);
        for (var hop : rawHops) {
            String label = hop.displayLabel();
            if (labels.isEmpty() || !labels.get(labels.size() - 1).equals(label)) {
                labels.add(label);
            }
        }
        if (labels.isEmpty()) {
            labels.add(parentKw.getText().trim());
        }

        String lastLabel = labels.get(labels.size() - 1);
        if (!isConstructorOrScalarTerminalLabel(lastLabel)) {
            String terminalCtor = extractTerminalConstructorKeyword(terminalDef);
            if (terminalCtor != null && !terminalCtor.equals(lastLabel)) {
                labels.add(terminalCtor);
            }
        }

        if (normalizeTemporalTerminal && labels.size() > 1) {
            int lastIdx = labels.size() - 1;
            labels.set(lastIdx, stripInlineTemporalFlagPrefix(labels.get(lastIdx)));
        }
        return labels;
    }

    private static boolean isConstructorOrScalarTerminalLabel(String label) {
        if (StvnVocabulary.isBaseScalarType(label) || StvnVocabulary.COMPOSITE_CONSTRUCTOR_TYPES.contains(label)) {
            return true;
        }
        return label.startsWith(StvnVocabulary.DELIM_OPEN_BRACE)
            && (label.endsWith(" " + StvnVocabulary.TYPE_TIME_EPOCH)
                || label.endsWith(" " + StvnVocabulary.TYPE_DATE_TIME));
    }

    private static String stripInlineTemporalFlagPrefix(String label) {
        if (label.startsWith(StvnVocabulary.DELIM_OPEN_BRACE)) {
            if (label.endsWith(" " + StvnVocabulary.TYPE_TIME_EPOCH)) {
                return StvnVocabulary.TYPE_TIME_EPOCH;
            }
            if (label.endsWith(" " + StvnVocabulary.TYPE_DATE_TIME)) {
                return StvnVocabulary.TYPE_DATE_TIME;
            }
        }
        return label;
    }

    private static @Nullable String extractTerminalConstructorKeyword(TypeDefinition terminalDef) {
        SchemaType st = terminalDef.getSchemaType();
        if (st == null) {
            return null;
        }
        if (st.getTypeKeyword() != null) {
            String kwText = st.getTypeKeyword().getText().trim();
            if (StvnVocabulary.isBaseScalarType(kwText) || StvnVocabulary.COMPOSITE_CONSTRUCTOR_TYPES.contains(kwText)) {
                return kwText;
            }
        }
        SchemaConstructor ctor = st.getSchemaConstructor();
        if (ctor == null) {
            return null;
        }
        if (ctor.getAtomicType() != null) {
            return ctor.getAtomicType().getText().trim();
        }
        if (ctor.getProductType() != null) {
            return StvnVocabulary.TYPE_TUPLE;
        }
        if (ctor.getCollectionType() != null && ctor.getCollectionType().getFirstChild() != null) {
            return ctor.getCollectionType().getFirstChild().getText().trim();
        }
        if (ctor.getSumType() != null) {
            SumType sum = ctor.getSumType();
            if (sum.getEnumDef() != null) {
                return StvnVocabulary.TYPE_ENUM;
            }
            if (sum.getNode().findChildByType(StvnTypes.KW_OPTION) != null) {
                return StvnVocabulary.TYPE_OPTION;
            }
            if (sum.getNode().findChildByType(StvnTypes.KW_EITHER) != null) {
                return StvnVocabulary.TYPE_EITHER;
            }
            if (sum.getNode().findChildByType(StvnTypes.KW_UNION) != null) {
                return StvnVocabulary.TYPE_UNION;
            }
        }
        return null;
    }

    private static boolean hasEnumSubsetFacet(@Nullable MetadataMap metaMap) {
        if (metaMap == null) {
            return false;
        }
        String text = metaMap.getText();
        return text.contains(StvnVocabulary.FACET_KW_FILTER_INCL)
            || text.contains(StvnVocabulary.FACET_KW_FILTER_EXCL);
    }

    private static @Nullable TypeDefinition resolveUpstreamTypeForUseAlias(
        PsiFile file,
        TypeKeyword remoteKw,
        String upstreamFqni
    ) {
        PsiElement resolved = new StvnTypeReference(remoteKw).resolve();
        TypeDefinition td = StvnPsiUtils.resolveTargetTypeDefinition(resolved);
        if (td != null) {
            return td;
        }
        PsiElement byFqni = StvnTypeReference.resolveTypeInFile(file, upstreamFqni, new HashSet<>());
        td = StvnPsiUtils.resolveTargetTypeDefinition(byFqni);
        if (td != null) {
            return td;
        }
        if (!file.getProject().isDisposed()) {
            if (org.stvnadore.core.stdlib.StvnRepoApi.isRepoApiSymbolFqni(upstreamFqni)) {
                return StvnPreludeBridge.resolveRepoApiTypeDefinition(file.getProject(), upstreamFqni);
            }
            return StvnPreludeBridge.resolvePreludeTypeDefinition(file.getProject(), upstreamFqni);
        }
        return null;
    }

    private static @Nullable ConstantDefinition resolveUpstreamConstForUseAlias(
        PsiFile file,
        ValueKeyword remoteKw,
        String upstreamConstFqni
    ) {
        PsiElement resolved = StvnConstantReference.resolveConstantWithContext(remoteKw);
        ConstantDefinition cd = StvnPsiUtils.resolveTargetConstantDefinition(resolved);
        if (cd != null) {
            return cd;
        }
        PsiElement byFqni = StvnConstantReference.resolveConstantInFile(file, upstreamConstFqni, new HashSet<>());
        cd = StvnPsiUtils.resolveTargetConstantDefinition(byFqni);
        if (cd != null) {
            return cd;
        }
        if (!file.getProject().isDisposed()) {
            return StvnPreludeBridge.resolvePreludeConstantDefinition(file.getProject(), upstreamConstFqni);
        }
        return null;
    }

    private static int computeVopGroundingDepthForDeclaration(
        PsiElement rootDecl,
        Map<PsiElement, Integer> sharedDepthMemo
    ) {
        Integer cached = sharedDepthMemo.get(rootDecl);
        if (cached != null) {
            return cached;
        }

        Map<PsiElement, List<PsiElement>> adj = new IdentityHashMap<>();
        Deque<PsiElement> worklist = new ArrayDeque<>();
        worklist.add(rootDecl);
        while (!worklist.isEmpty()) {
            PsiElement u = worklist.poll();
            if (adj.containsKey(u) || sharedDepthMemo.containsKey(u)) {
                continue;
            }
            List<PsiElement> deps = collectDirectDeclarationDependencies(u);
            adj.put(u, deps);
            for (PsiElement v : deps) {
                if (!adj.containsKey(v) && !sharedDepthMemo.containsKey(v)) {
                    worklist.add(v);
                }
            }
        }

        Map<PsiElement, Integer> dfn = new IdentityHashMap<>();
        Map<PsiElement, Integer> low = new IdentityHashMap<>();
        Set<PsiElement> onStack = Collections.newSetFromMap(new IdentityHashMap<>());
        Deque<PsiElement> tarjanStack = new ArrayDeque<>();
        Map<PsiElement, Integer> sccIdOf = new IdentityHashMap<>();
        List<List<PsiElement>> sccs = new ArrayList<>();
        int[] timer = {0};

        for (PsiElement node : adj.keySet()) {
            if (!dfn.containsKey(node)) {
                runTarjanDfs(node, adj, sharedDepthMemo, dfn, low, onStack, tarjanStack, sccIdOf, sccs, timer);
            }
        }

        for (int sccIdx = 0; sccIdx < sccs.size(); sccIdx++) {
            List<PsiElement> component = sccs.get(sccIdx);
            int depth = 0;
            for (PsiElement u : component) {
                for (PsiElement v : adj.getOrDefault(u, List.of())) {
                    Integer precomputed = sharedDepthMemo.get(v);
                    if (precomputed != null) {
                        Integer vScc = sccIdOf.get(v);
                        if (vScc == null || vScc != sccIdx) {
                            depth = Math.max(depth, 1 + precomputed);
                        }
                    }
                }
            }
            for (PsiElement u : component) {
                sharedDepthMemo.put(u, depth);
            }
        }

        return sharedDepthMemo.getOrDefault(rootDecl, 0);
    }

    private static void runTarjanDfs(
        PsiElement u,
        Map<PsiElement, List<PsiElement>> adj,
        Map<PsiElement, Integer> sharedDepthMemo,
        Map<PsiElement, Integer> dfn,
        Map<PsiElement, Integer> low,
        Set<PsiElement> onStack,
        Deque<PsiElement> tarjanStack,
        Map<PsiElement, Integer> sccIdOf,
        List<List<PsiElement>> sccs,
        int[] timer
    ) {
        int id = timer[0]++;
        dfn.put(u, id);
        low.put(u, id);
        tarjanStack.push(u);
        onStack.add(u);

        for (PsiElement v : adj.getOrDefault(u, List.of())) {
            if (sharedDepthMemo.containsKey(v)) {
                continue;
            }
            Integer vDfn = dfn.get(v);
            if (vDfn == null) {
                runTarjanDfs(v, adj, sharedDepthMemo, dfn, low, onStack, tarjanStack, sccIdOf, sccs, timer);
                low.put(u, Math.min(low.get(u), low.get(v)));
            } else if (onStack.contains(v)) {
                low.put(u, Math.min(low.get(u), vDfn));
            }
        }

        if (low.get(u).equals(dfn.get(u))) {
            int sccIndex = sccs.size();
            List<PsiElement> component = new ArrayList<>();
            while (true) {
                PsiElement w = tarjanStack.pop();
                onStack.remove(w);
                sccIdOf.put(w, sccIndex);
                component.add(w);
                if (w == u) {
                    break;
                }
            }
            sccs.add(component);
        }
    }

    private static List<PsiElement> collectDirectDeclarationDependencies(PsiElement decl) {
        Set<PsiElement> deps = Collections.newSetFromMap(new IdentityHashMap<>());
        if (decl instanceof TypeDefinition td) {
            collectMetadataMapSymbolDeps(td.getMetadataMap(), deps);
            collectSchemaTypeSymbolDeps(td.getSchemaType(), deps);
        } else if (decl instanceof ConstantDefinition cd) {
            collectSchemaTypeSymbolDeps(cd.getSchemaType(), deps);
            collectValueConstantDeps(cd.getValue(), deps);
        }
        deps.remove(decl);
        return new ArrayList<>(deps);
    }

    private static void collectSchemaTypeSymbolDeps(@Nullable SchemaType schemaType, Set<PsiElement> deps) {
        if (schemaType == null) {
            return;
        }
        collectMetadataMapSymbolDeps(schemaType.getMetadataMap(), deps);
        var kw = schemaType.getTypeKeyword();
        if (kw != null) {
            TypeDefinition targetTd = resolveReferencedTypeDefinitionForGrounding(kw);
            if (targetTd != null) {
                deps.add(targetTd);
            }
        }
        SchemaConstructor ctor = schemaType.getSchemaConstructor();
        if (ctor != null) {
            ProductType prod = ctor.getProductType();
            if (prod != null) {
                for (SchemaType child : prod.getSchemaTypeList()) {
                    collectSchemaTypeSymbolDeps(child, deps);
                }
            }
            CollectionType coll = ctor.getCollectionType();
            if (coll != null) {
                for (SchemaType child : coll.getSchemaTypeList()) {
                    collectSchemaTypeSymbolDeps(child, deps);
                }
            }
            SumType sum = ctor.getSumType();
            if (sum != null && sum.getEnumDef() == null) {
                for (SchemaType child : PsiTreeUtil.getChildrenOfTypeAsList(sum, SchemaType.class)) {
                    collectSchemaTypeSymbolDeps(child, deps);
                }
            }
        }
    }

    private static void collectMetadataMapSymbolDeps(@Nullable MetadataMap metaMap, Set<PsiElement> deps) {
        if (metaMap == null) {
            return;
        }
        for (var entry : metaMap.getMetadataEntryList()) {
            if (entry.getMetadataFilter() != null) {
                continue;
            }
            for (var vkw : PsiTreeUtil.findChildrenOfType(entry, ValueKeyword.class)) {
                ConstantDefinition cd = resolveReferencedConstantDefinitionForGrounding(vkw);
                if (cd != null) {
                    deps.add(cd);
                }
            }
        }
    }

    private static void collectValueConstantDeps(@Nullable Value value, Set<PsiElement> deps) {
        if (value == null) {
            return;
        }
        for (var vkw : PsiTreeUtil.findChildrenOfType(value, ValueKeyword.class)) {
            String text = vkw.getText().trim();
            if (StvnPsiUtils.isConstructorTag(text)
                    || StvnVocabulary.VAL_TRUE.equals(text)
                    || StvnVocabulary.VAL_TRUE_SHORT.equals(text)
                    || StvnVocabulary.VAL_FALSE.equals(text)
                    || StvnVocabulary.VAL_FALSE_SHORT.equals(text)) {
                continue;
            }
            var ref = vkw.getReference();
            if (ref != null) {
                PsiElement resolved = ref.resolve();
                if (resolved != null && PsiTreeUtil.getParentOfType(resolved, EnumDef.class, false) != null) {
                    continue;
                }
                ConstantDefinition viaRef = StvnPsiUtils.resolveTargetConstantDefinition(resolved);
                if (viaRef != null) {
                    deps.add(viaRef);
                    continue;
                }
            }
            ConstantDefinition cd = resolveReferencedConstantDefinitionForGrounding(vkw);
            if (cd != null) {
                deps.add(cd);
            }
        }
    }

    private static @Nullable TypeDefinition resolveReferencedTypeDefinitionForGrounding(TypeKeyword kw) {
        PsiFile file = kw.getContainingFile();
        String name = kw.getText().trim();
        if (file == null
                || !name.startsWith(StvnVocabulary.SIGIL_TYPIC)
                || StvnVocabulary.isBaseScalarType(name)) {
            return null;
        }
        return StvnTypeReference.resolveTypeDefinitionAtContext(kw, name);
    }

    private static @Nullable ConstantDefinition resolveReferencedConstantDefinitionForGrounding(ValueKeyword vkw) {
        String name = vkw.getText().trim();
        if (!name.startsWith(StvnVocabulary.SIGIL_VALUE)
                || StvnVocabulary.VAL_TRUE.equals(name)
                || StvnVocabulary.VAL_TRUE_SHORT.equals(name)
                || StvnVocabulary.VAL_FALSE.equals(name)
                || StvnVocabulary.VAL_FALSE_SHORT.equals(name)
                || StvnPsiUtils.isConstructorTag(name)) {
            return null;
        }
        PsiElement withCtx = StvnConstantReference.resolveConstantWithContext(vkw);
        if (withCtx != null && PsiTreeUtil.getParentOfType(withCtx, EnumDef.class, false) == null) {
            ConstantDefinition cd = StvnPsiUtils.resolveTargetConstantDefinition(withCtx);
            if (cd != null) {
                return cd;
            }
        }
        PackageEnclosure pkg = PsiTreeUtil.getParentOfType(vkw, PackageEnclosure.class);
        if (pkg != null && pkg.getPackagePath() != null && !name.substring(1).contains("/")) {
            for (var elem : pkg.getPackageElementList()) {
                var cd = elem.getConstantDefinition();
                if (cd != null && cd.getValueKeyword() != null
                        && name.equals(cd.getValueKeyword().getText().trim())) {
                    return cd;
                }
            }
        }
        return StvnPsiLiteralEvaluator.resolveConstantDefinition(vkw, name);
    }

    private static void collectStrippedPackageSymbols(
        PsiFile file,
        String targetPackagePath,
        Set<String> processedNames,
        List<KeyedSymbolEntry> results,
        @Nullable PsiElement originElement,
        Map<PsiElement, Integer> groundingMemo,
        @Nullable String enclosingPkgScope
    ) {
        List<PsiFile> candidateFiles = new ArrayList<>();
        candidateFiles.add(file);
        candidateFiles.addAll(collectTransitiveIncludedFiles(file));
        candidateFiles.add(StvnPreludeBridge.getPreludeFile(file.getProject()));
        if (org.stvnadore.core.stdlib.StvnRepoApi.isRepoApiPackageTarget(targetPackagePath)) {
            candidateFiles.add(StvnPreludeBridge.getRepoApiFile(file.getProject()));
        }

        for (PsiFile candidateFile : candidateFiles) {
            for (var pkg : PsiTreeUtil.findChildrenOfType(candidateFile, PackageEnclosure.class)) {
                var path = pkg.getPackagePath();
                if (!StvnPsiUtils.hasIllegalTrailingSlash(pkg)
                        && path != null
                        && targetPackagePath.equals(path.getText().trim())) {
                    collectStrippedElements(
                        file,
                        pkg,
                        targetPackagePath,
                        processedNames,
                        results,
                        originElement,
                        groundingMemo,
                        enclosingPkgScope
                    );
                }
            }
        }
    }

    private static void collectStrippedElements(
        PsiFile activeRootFile,
        PackageEnclosure pkg,
        String targetPackagePath,
        Set<String> processedNames,
        List<KeyedSymbolEntry> results,
        @Nullable PsiElement originElement,
        Map<PsiElement, Integer> groundingMemo,
        @Nullable String enclosingPkgScope
    ) {
        String pkgAliasKeySegment = enclosingPkgScope != null
            ? "::aliasFile=" + activeRootFile.getName() + "::aliasPkg=" + enclosingPkgScope
            : "";
        for (var elem : pkg.getPackageElementList()) {
            var typeDef = elem.getTypeDefinition();
            if (typeDef != null && typeDef.getTypeKeyword() != null) {
                var kw = typeDef.getTypeKeyword();
                String bareName = kw.getText().trim();
                String fqni = targetPackagePath + "/" + stripColon(bareName);
                PsiElement navElement = originElement != null ? originElement : kw;
                if (processedNames.add(bareName)) {
                    PsiFile defFile = typeDef.getContainingFile();
                    String identityKey = (defFile != null ? defFile.getName() : "")
                        + "::" + fqni + pkgAliasKeySegment + "::local=" + bareName;
                    results.add(new KeyedSymbolEntry(
                        identityKey,
                        new StvnNamespaceSymbolEntry(
                            bareName,
                            targetPackagePath,
                            fqni,
                            resolveFormattedTypeStructure(typeDef, new HashSet<>()),
                            computeVopGroundingDepthForDeclaration(typeDef, groundingMemo),
                            navElement,
                            false,
                            navElement.getTextOffset(),
                            StvnNamespaceScope.DEFS
                        ),
                        null
                    ));
                }
            }
            var constDef = elem.getConstantDefinition();
            if (constDef != null && constDef.getValueKeyword() != null) {
                var kw = constDef.getValueKeyword();
                String bareName = kw.getText().trim();
                String fqni = buildConstantFqni(targetPackagePath, bareName);
                PsiElement navElement = originElement != null ? originElement : kw;
                if (processedNames.add(bareName)) {
                    PsiFile defFile = constDef.getContainingFile();
                    String identityKey = (defFile != null ? defFile.getName() : "")
                        + "::" + fqni + pkgAliasKeySegment + "::local=" + bareName;
                    results.add(new KeyedSymbolEntry(
                        identityKey,
                        new StvnNamespaceSymbolEntry(
                            bareName,
                            targetPackagePath,
                            fqni,
                            formatConstantResolvedType(constDef, activeRootFile, true),
                            computeVopGroundingDepthForDeclaration(constDef, groundingMemo),
                            navElement,
                            false,
                            navElement.getTextOffset(),
                            StvnNamespaceScope.DEFS
                        ),
                        constDef
                    ));
                }
            }
        }
    }

    private static List<PsiFile> collectTransitiveIncludedFiles(PsiFile rootFile) {
        var result = new ArrayList<PsiFile>();
        var visited = new HashSet<PsiFile>();
        visited.add(rootFile);
        Queue<PsiFile> queue = new ArrayDeque<>();
        queue.add(rootFile);
        while (!queue.isEmpty()) {
            var current = queue.poll();
            for (var incl : PsiTreeUtil.findChildrenOfType(current, IncludeElement.class)) {
                if (StvnMetaTemplateUtil.isInSecondaryRootSection(incl)) {
                    continue;
                }
                var stringLit = incl.getStringLiteral();
                if (stringLit == null) {
                    continue;
                }
                var targetFile = StvnTypeReference.resolveIncludeFile(stringLit);
                if (targetFile != null && visited.add(targetFile)) {
                    result.add(targetFile);
                    queue.add(targetFile);
                }
            }
        }
        return result;
    }

    private static @Nullable TypeEntry findPrimaryTypeEntry(PsiFile file) {
        for (var entry : PsiTreeUtil.findChildrenOfType(file, TypeEntry.class)) {
            if (!StvnMetaTemplateUtil.isInSecondaryRootSection(entry)) {
                return entry;
            }
        }
        return null;
    }

    private static @Nullable BodyEntry findPrimaryBodyEntry(PsiFile file) {
        for (var entry : PsiTreeUtil.findChildrenOfType(file, BodyEntry.class)) {
            if (!StvnMetaTemplateUtil.isInSecondaryRootSection(entry)) {
                return entry;
            }
        }
        return null;
    }

    private static String buildCanonicalTypeDefFqni(TypeDefinition typeDef) {
        var kw = typeDef.getTypeKeyword();
        String raw = kw != null ? kw.getText().trim() : "";
        if (raw.contains("/")) {
            return raw;
        }
        var pkg = PsiTreeUtil.getParentOfType(typeDef, PackageEnclosure.class);
        if (pkg != null && !StvnPsiUtils.hasIllegalTrailingSlash(pkg) && pkg.getPackagePath() != null) {
            return pkg.getPackagePath().getText().trim() + "/" + stripColon(raw);
        }
        if (typeDef.getContainingFile() != null
                && StvnPreludeBridge.isSystemReadOnlySchemaFile(typeDef.getContainingFile())) {
            return StvnPreludeBridge.getPreludePackagePath(typeDef) + "/" + stripColon(raw);
        }
        return raw;
    }

    private static String buildCanonicalConstantDefFqni(ConstantDefinition constDef) {
        var kw = constDef.getValueKeyword();
        String raw = kw != null ? kw.getText().trim() : "";
        if (raw.contains("/")) {
            return raw;
        }
        var pkg = PsiTreeUtil.getParentOfType(constDef, PackageEnclosure.class);
        if (pkg != null && !StvnPsiUtils.hasIllegalTrailingSlash(pkg) && pkg.getPackagePath() != null) {
            return buildConstantFqni(pkg.getPackagePath().getText().trim(), raw);
        }
        if (constDef.getContainingFile() != null && StvnPreludeBridge.isPreludeFile(constDef.getContainingFile())) {
            return buildConstantFqni(StvnPreludeBridge.getPreludePackagePath(constDef), raw);
        }
        return raw;
    }

    private static String qualifyTypeWithPackage(String packagePath, String remoteText) {
        if (remoteText.contains("/")) {
            return remoteText;
        }
        return packagePath + "/" + stripColon(remoteText);
    }

    private static String stripColon(String text) {
        return text.startsWith(StvnVocabulary.SIGIL_TYPIC) ? text.substring(1) : text;
    }

    private static String stripHash(String text) {
        return text.startsWith(StvnVocabulary.SIGIL_VALUE) ? text.substring(1) : text;
    }

    static String buildConstantFqni(String packagePath, String constantName) {
        if (constantName.contains("/")) {
            return constantName.startsWith(StvnVocabulary.SIGIL_TYPIC)
                ? StvnVocabulary.SIGIL_VALUE + constantName.substring(1)
                : constantName;
        }
        return StvnVocabulary.SIGIL_VALUE + stripColon(packagePath) + "/" + stripHash(constantName);
    }
}
