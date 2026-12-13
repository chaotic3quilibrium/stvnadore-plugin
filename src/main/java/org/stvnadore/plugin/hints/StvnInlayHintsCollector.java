package org.stvnadore.plugin.hints;

import com.intellij.codeInsight.hints.FactoryInlayHintsCollector;
import com.intellij.codeInsight.hints.InlayHintsSink;
import com.intellij.codeInsight.hints.presentation.InlayPresentation;
import com.intellij.codeInsight.hints.presentation.StaticDelegatePresentation;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Editor;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiRecursiveElementWalkingVisitor;
import com.intellij.psi.SmartPointerManager;
import com.intellij.psi.SmartPsiElementPointer;
import org.jetbrains.annotations.NotNull;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.stvnadore.core.StvnCompilationResult;
import org.stvnadore.core.StvnDiagnostic;
import org.stvnadore.core.StvnVocabulary;
import org.stvnadore.core.ir.StvnDocument;
import org.stvnadore.core.ir.StvnValue;
import org.stvnadore.plugin.ir.StvnCompiledDocumentCache;
import org.stvnadore.plugin.psi.StvnPsiUtils;
import org.stvnadore.plugin.reference.StvnTypeResolver;
import org.stvnadore.plugin.settings.AliasExpansionMode;
import org.stvnadore.plugin.settings.StvnProjectSettings;
import org.stvnadore.plugin.util.StvnTypePresentationUtil;
import org.stvnadore.psi.SchemaType;
import org.stvnadore.psi.TypeDefinition;
import org.stvnadore.psi.Value;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Collects and renders contextual type hints inside STVN body blocks
 * using bounded depth traversal for mutually recursive schemas.
 */
@NullMarked
public final class StvnInlayHintsCollector extends FactoryInlayHintsCollector {

    private static final Pattern TYPE_TOKEN_PATTERN = Pattern.compile(
        StvnVocabulary.SIGIL_TYPIC + "[a-zA-Z_][a-zA-Z0-9_]*(?:/[a-zA-Z_][a-zA-Z0-9_]*)*"
    );

    private final boolean showFullFqni;

    /**
     * Associates a displayed {@code :Type} token inside an inlay badge with its navigable PSI declaration target.
     *
     * @param tokenText     the displayed {@code :Type} identifier
     * @param targetElement the navigable PSI declaration target
     */
    public record ClickableTypeSegment(String tokenText, PsiElement targetElement) {
    }

    /**
     * Describes a clickable {@code :body}-level inferred {@code [#tag]} segment bound inside an inlay badge.
     *
     * @param stepIndex    0-based index within {@link StvnTypeResolver#resolveSumTrajectorySteps(Value)}
     * @param badgeToken   rendered bracketed tag token (for example {@code "[#Some]"})
     * @param startInBadge inclusive start character offset within {@code badgeText}
     * @param endInBadge   exclusive end character offset within {@code badgeText}
     */
    public record MaterializableTagSegment(
        int stepIndex,
        String badgeToken,
        int startInBadge,
        int endInBadge
    ) {
    }

    /**
     * Constructs a hints collector for the specified editor using the active persisted {@code showFullFqni} preference.
     *
     * @param editor the active text editor
     */
    public StvnInlayHintsCollector(Editor editor) {
        this(editor, StvnTypeInlayHintsProvider.isShowFullFqniEnabled());
    }

    /**
     * Constructs a hints collector for the specified editor and nominal identifier display mode.
     *
     * @param editor       the active text editor
     * @param showFullFqni {@code true} to always render full canonical FQNIs; {@code false} to prefer in-scope short names
     */
    public StvnInlayHintsCollector(Editor editor, boolean showFullFqni) {
        super(editor);
        this.showFullFqni = showFullFqni;
    }

    @Override
    public boolean collect(@NotNull PsiElement element, @NotNull Editor editor, @NotNull InlayHintsSink sink) {
        if (element instanceof PsiFile) {
            var rootSettings = StvnProjectSettings.getInstance(element.getProject());
            if (rootSettings != null && !rootSettings.getState().showTypeHints) {
                return true;
            }
            element.accept(new PsiRecursiveElementWalkingVisitor() {
                @Override
                public void visitElement(@NotNull PsiElement child) {
                    super.visitElement(child);
                    if (child instanceof Value valueElement) {
                        if (!StvnPsiUtils.isInsideBody(valueElement)) {
                            return;
                        }
                        if (StvnTypeInferenceHelper.isInnerChildOfAlgebraicContainer(valueElement)) {
                            return;
                        }
                        if (StvnTypeInferenceHelper.hasIncompatibleEnclosingContainer(valueElement)) {
                            return;
                        }

                        var coreNode = StvnTypeResolver.resolveCoreValue(valueElement);
                        if (coreNode instanceof org.stvnadore.core.ir.StvnValue.StvnErrorValue err) {
                            if (!StvnTypeResolver.isRecoverableCoreError(err, valueElement)) {
                                return;
                            }
                        }

                        var baseInfo = StvnTypeResolver.resolveBaseTypeInfo(valueElement);
                        if (baseInfo != null && !StvnTypeInferenceHelper.isStructurallyCompatible(valueElement, baseInfo.getSchema())) {
                            return;
                        }

                        var finalLabel = StvnTypeInferenceHelper.resolveValueTypeWithDepth(valueElement, 16);
                        if (finalLabel != null && !finalLabel.isEmpty()) {
                            var projSettings = StvnProjectSettings.getInstance(valueElement.getProject());
                            var mode = projSettings != null ? projSettings.getState().aliasExpansionMode : AliasExpansionMode.FULL;
                            var displayLabel = StvnTypeResolver.formatInlayBadgeNominalIdentifiers(
                                valueElement,
                                finalLabel,
                                showFullFqni
                            );
                            var formatted = StvnTypePresentationUtil.formatAliasChain(displayLabel, mode);
                            if (formatted.isPresent()) {
                                var offset = StvnTypeInferenceHelper.calculateInlayBadgeOffset(valueElement, coreNode);
                                var presentation = buildInlayPresentation(valueElement, formatted.get());
                                sink.addInlineElement(offset, true, presentation, false);
                            }
                        }
                    }
                }
            });
        }
        return true;
    }

    /**
     * Builds an inlay hint presentation for a {@code :body} value element, wrapping type segments in a
     * clickable PSI reference to {@code :defs} and inferred {@code [#tag]} sum steps in clickable
     * prefix-materializing badges.
     *
     * @param valueElement the payload value element
     * @param badgeText    the formatted inlay badge text
     * @return the constructed {@link InlayPresentation}
     */
    public @NotNull InlayPresentation buildInlayPresentation(@NotNull Value valueElement, @NotNull String badgeText) {
        var targetElement = StvnTypeResolver.resolveGoverningDeclarationTarget(valueElement);
        Map<String, PsiElement> hopTargets = StvnTypeResolver.resolveClickableTypeTargetsForValue(valueElement);
        List<StvnTypeResolver.SumTrajectoryStep> sumSteps = StvnTypeResolver.resolveSumTrajectorySteps(valueElement);
        List<MaterializableTagSegment> boundTagSegments = extractBoundMaterializableTagSegments(valueElement, badgeText);
        if (boundTagSegments.isEmpty()) {
            return buildMultiHopOrSinglePresentation(badgeText, targetElement, hopTargets, false, true);
        }

        SmartPsiElementPointer<Value> valuePointer = SmartPointerManager
            .getInstance(valueElement.getProject())
            .createSmartPsiElementPointer(valueElement);
        List<InlayPresentation> segments = new ArrayList<>();
        int searchFrom = 0;
        for (MaterializableTagSegment tagSeg : boundTagSegments) {
            int matchPos = tagSeg.startInBadge();
            String expectedBadge = tagSeg.badgeToken();
            if (matchPos > searchFrom) {
                segments.add(buildMultiHopOrSinglePresentation(
                    badgeText.substring(searchFrom, matchPos),
                    targetElement,
                    hopTargets,
                    true,
                    false
                ));
            }
            final int targetStepIndex = tagSeg.stepIndex();
            String minimalPreview = buildMinimalInsertionPreview(sumSteps, targetStepIndex);
            InlayPresentation tagTextPres = getFactory().text(expectedBadge);
            InlayPresentation withTip = getFactory().withTooltip(
                "Click to insert explicit '" + minimalPreview.trim() + "'",
                tagTextPres
            );
            InlayPresentation clickableTag = getFactory().referenceOnHover(
                withTip,
                (event, translated) -> {
                    Value liveVal = valuePointer.getElement();
                    if (liveVal != null && liveVal.isValid()) {
                        materializeInferredSumStep(liveVal, targetStepIndex);
                    }
                }
            );
            segments.add(clickableTag);
            searchFrom = tagSeg.endInBadge();
        }
        if (segments.isEmpty()) {
            return buildMultiHopOrSinglePresentation(badgeText, targetElement, hopTargets, false, true);
        }
        if (searchFrom < badgeText.length()) {
            segments.add(buildMultiHopOrSinglePresentation(
                badgeText.substring(searchFrom),
                targetElement,
                hopTargets,
                true,
                false
            ));
        }
        InlayPresentation seq = getFactory().seq(segments.toArray(InlayPresentation[]::new));
        return new TextPreservingSequencePresentation(seq, badgeText);
    }

    /**
     * Resolves the ordered list of clickable {@code :body}-level inferred {@code [#tag]} segments
     * bound inside {@code badgeText} for {@code valueElement}, strictly excluding {@code #CONST}-internal
     * {@code [#tag]} tokens.
     *
     * @param valueElement the payload {@link Value} element
     * @param badgeText    the rendered inlay badge string
     * @return immutable list of bound {@link MaterializableTagSegment} entries
     */
    public static List<MaterializableTagSegment> extractBoundMaterializableTagSegments(
        @NotNull Value valueElement,
        @NotNull String badgeText
    ) {
        List<StvnTypeResolver.SumTrajectoryStep> sumSteps = StvnTypeResolver.resolveSumTrajectorySteps(valueElement);
        boolean hasBodyInferredSteps = sumSteps.stream().anyMatch(StvnTypeResolver.SumTrajectoryStep::inferred);
        int bodyBarrierLimit = StvnTypeResolver.resolveConstBarrierStartInBadge(valueElement, badgeText);
        String inferredPrefixMarker = StvnVocabulary.DELIM_OPEN_BRACKET + StvnVocabulary.SIGIL_VALUE;
        if (!hasBodyInferredSteps || bodyBarrierLimit <= 0 || !badgeText.contains(inferredPrefixMarker)) {
            return List.of();
        }
        List<MaterializableTagSegment> bound = new ArrayList<>();
        int cursorInBodyPrefix = StvnTypeResolver.resolveBodyTagScanStartInBadge(valueElement, badgeText);
        for (int stepIdx = 0; stepIdx < sumSteps.size(); stepIdx++) {
            var step = sumSteps.get(stepIdx);
            String expectedBadge = step.displayTag();
            int matchPos = badgeText.indexOf(expectedBadge, cursorInBodyPrefix);
            if (matchPos < 0 || matchPos + expectedBadge.length() > bodyBarrierLimit) {
                break;
            }
            int matchEnd = matchPos + expectedBadge.length();
            if (step.inferred()) {
                bound.add(new MaterializableTagSegment(stepIdx, expectedBadge, matchPos, matchEnd));
            }
            cursorInBodyPrefix = matchEnd;
        }
        return List.copyOf(bound);
    }

    /**
     * Resolves the ordered list of clickable {@code :Type} segments bound inside {@code badgeText}
     * for {@code valueElement}.
     *
     * @param valueElement the payload {@link Value} element
     * @param badgeText    the rendered inlay badge string
     * @return immutable list of bound {@link ClickableTypeSegment} entries in left-to-right badge order
     */
    public static List<ClickableTypeSegment> extractBoundClickableTypeSegments(
        @NotNull Value valueElement,
        @NotNull String badgeText
    ) {
        var fallbackTarget = StvnTypeResolver.resolveGoverningDeclarationTarget(valueElement);
        Map<String, PsiElement> hopTargets = StvnTypeResolver.resolveClickableTypeTargetsForValue(valueElement);
        List<ClickableTypeSegment> bound = new ArrayList<>();
        int headTokenStart = badgeText.startsWith("\u26A0 ") ? 2 : 0;
        Matcher matcher = TYPE_TOKEN_PATTERN.matcher(badgeText);
        while (matcher.find()) {
            String token = matcher.group();
            if (StvnTypeResolver.isReservedFundamentalType(token)) {
                continue;
            }
            PsiElement target = hopTargets.get(token);
            if (target == null && hopTargets.isEmpty() && matcher.start() == headTokenStart) {
                target = fallbackTarget;
            }
            if (target instanceof TypeDefinition targetTypeDef && targetTypeDef.getTypeKeyword() != null) {
                target = targetTypeDef.getTypeKeyword();
            }
            if (target != null) {
                bound.add(new ClickableTypeSegment(token, target));
            }
        }
        return List.copyOf(bound);
    }

    private @NotNull InlayPresentation buildMultiHopOrSinglePresentation(
        @NotNull String segmentText,
        @Nullable PsiElement fallbackTarget,
        @NotNull Map<String, PsiElement> hopTargets,
        boolean isSubSegment,
        boolean wrapPreservingToString
    ) {
        if (!isSubSegment
                && !segmentText.startsWith("\u26A0 ")
                && !segmentText.contains("->")
                && fallbackTarget instanceof SchemaType) {
            return createTypeSegmentPresentation(segmentText, fallbackTarget);
        }
        int headTokenStart = segmentText.startsWith("\u26A0 ") ? 2 : 0;
        Matcher matcher = TYPE_TOKEN_PATTERN.matcher(segmentText);
        List<InlayPresentation> parts = new ArrayList<>();
        int cursor = 0;
        boolean linkedAny = false;
        while (matcher.find()) {
            String token = matcher.group();
            if (StvnTypeResolver.isReservedFundamentalType(token)) {
                continue;
            }
            PsiElement specificTarget = hopTargets.get(token);
            if (specificTarget == null && hopTargets.isEmpty() && matcher.start() == headTokenStart) {
                specificTarget = fallbackTarget;
            }
            if (specificTarget != null) {
                if (matcher.start() > cursor) {
                    parts.add(getFactory().text(segmentText.substring(cursor, matcher.start())));
                }
                parts.add(createTypeSegmentPresentation(token, specificTarget));
                cursor = matcher.end();
                linkedAny = true;
            }
        }
        if (!linkedAny) {
            return isSubSegment ? getFactory().text(segmentText) : createTypeSegmentPresentation(segmentText, fallbackTarget);
        }
        if (cursor < segmentText.length()) {
            parts.add(getFactory().text(segmentText.substring(cursor)));
        }
        if (parts.size() == 1) {
            return parts.getFirst();
        }
        InlayPresentation seq = getFactory().seq(parts.toArray(InlayPresentation[]::new));
        return wrapPreservingToString ? new TextPreservingSequencePresentation(seq, segmentText) : seq;
    }

    /**
     * Materializes the minimal sound subset of unmaterialized inferred sum-constructor tags in
     * {@code [0, inclusiveStepIndex]} for {@code valueElement} in descending document offset order so:
     * <ol>
     *   <li>same-family outer sum steps ({@code Option}, {@code Either}, or {@code Union}) cannot
     *       capture step {@code inclusiveStepIndex}'s explicit tag; and</li>
     *   <li>the resulting STVN payload compiles with zero slot errors ({@code E024} / {@code E023})
     *       and preserves the exact lowered {@link StvnValue} without inserting redundant outer tags.</li>
     * </ol>
     *
     * @param valueElement       the target {@code :body} {@link Value} element
     * @param inclusiveStepIndex 0-based index of the clicked step within {@link StvnTypeResolver#resolveSumTrajectorySteps(Value)}
     * @return {@code true} if one or more inferred tags were inserted; {@code false} otherwise
     */
    public static boolean materializeInferredSumStep(@NotNull Value valueElement, int inclusiveStepIndex) {
        if (!valueElement.isValid()) {
            return false;
        }
        PsiFile file = valueElement.getContainingFile();
        if (file == null) {
            return false;
        }
        var doc = file.getViewProvider().getDocument();
        if (doc == null || !doc.isWritable()) {
            return false;
        }
        List<StvnTypeResolver.SumTrajectoryStep> steps = StvnTypeResolver.resolveSumTrajectorySteps(valueElement);
        if (steps.isEmpty() || inclusiveStepIndex < 0) {
            return false;
        }
        int limit = Math.min(inclusiveStepIndex, steps.size() - 1);
        BitSet selectedSteps = resolveMinimalSoundStepsToMaterialize(valueElement, file, steps, limit);
        Map<Integer, List<String>> tokensByOffset = buildTokensByOffset(steps, selectedSteps, limit);
        if (tokensByOffset.isEmpty()) {
            return false;
        }
        List<Map.Entry<Integer, List<String>>> orderedEdits = new ArrayList<>(tokensByOffset.entrySet());
        orderedEdits.sort(Comparator.comparingInt((Map.Entry<Integer, List<String>> e) -> e.getKey()).reversed());
        var project = valueElement.getProject();
        WriteCommandAction.runWriteCommandAction(
            project,
            "Insert Inferred Sum Tags",
            null,
            () -> {
                for (var entry : orderedEdits) {
                    int offset = entry.getKey();
                    if (offset >= 0 && offset <= doc.getTextLength()) {
                        String insertion = String.join(" ", entry.getValue()) + " ";
                        doc.insertString(offset, insertion);
                    }
                }
                PsiDocumentManager.getInstance(project).commitDocument(doc);
            },
            file
        );
        return true;
    }

    private enum SumConstructorFamily {
        OPTION,
        EITHER,
        UNION;

        static @Nullable SumConstructorFamily fromInsertToken(String token) {
            return switch (token) {
                case StvnVocabulary.VAL_SOME, StvnVocabulary.VAL_SOME_SHORT,
                     StvnVocabulary.VAL_NONE, StvnVocabulary.VAL_NONE_SHORT -> OPTION;
                case StvnVocabulary.VAL_LEFT, StvnVocabulary.VAL_LEFT_SHORT,
                     StvnVocabulary.VAL_RIGHT, StvnVocabulary.VAL_RIGHT_SHORT -> EITHER;
                default -> token.startsWith(StvnVocabulary.SIGIL_VALUE)
                        && token.length() > 1
                        && Character.isDigit(token.charAt(1))
                    ? UNION
                    : null;
            };
        }
    }

    private static BitSet resolveMinimalSoundStepsToMaterialize(
        Value valueElement,
        PsiFile file,
        List<StvnTypeResolver.SumTrajectoryStep> steps,
        int limit
    ) {
        BitSet seed = new BitSet(limit + 1);
        if (steps.get(limit).inferred()) {
            seed.set(limit);
        } else {
            for (int i = limit; i >= 0; i--) {
                if (steps.get(i).inferred()) {
                    seed.set(i);
                    break;
                }
            }
        }
        if (seed.isEmpty()) {
            return seed;
        }

        BitSet candidate = computeSameFamilyCaptureClosure(steps, seed, limit);
        String sourceText = file.getText();
        StvnCompiledDocumentCache.CompiledSnapshot origSnapshot = StvnCompiledDocumentCache.getSnapshot(file);
        boolean cleanStateA = origSnapshot.payload().isPresent()
            && origSnapshot.diagnostics().stream()
                .noneMatch(d -> d.severity() == StvnDiagnostic.DiagnosticSeverity.ERROR);
        int origSlotStart = valueElement.getTextRange().getStartOffset();
        int origSlotEnd = valueElement.getTextRange().getEndOffset();

        if (isCandidateMaterializationSound(
            file,
            sourceText,
            steps,
            candidate,
            limit,
            origSnapshot,
            cleanStateA,
            origSlotStart,
            origSlotEnd
        )) {
            return candidate;
        }

        for (int j = limit - 1; j >= 0; j--) {
            if (!steps.get(j).inferred() || candidate.get(j)) {
                continue;
            }
            seed.set(j);
            candidate = computeSameFamilyCaptureClosure(steps, seed, limit);
            if (isCandidateMaterializationSound(
                file,
                sourceText,
                steps,
                candidate,
                limit,
                origSnapshot,
                cleanStateA,
                origSlotStart,
                origSlotEnd
            )) {
                return candidate;
            }
        }
        return candidate;
    }

    private static BitSet computeSameFamilyCaptureClosure(
        List<StvnTypeResolver.SumTrajectoryStep> steps,
        BitSet seed,
        int limit
    ) {
        BitSet closure = (BitSet) seed.clone();
        for (int j = limit - 1; j >= 0; j--) {
            if (!steps.get(j).inferred() || closure.get(j)) {
                continue;
            }
            SumConstructorFamily outerFamily = SumConstructorFamily.fromInsertToken(steps.get(j).insertToken());
            if (outerFamily == null) {
                continue;
            }
            for (int m = j + 1; m <= limit; m++) {
                if (closure.get(m)) {
                    SumConstructorFamily innerFamily = SumConstructorFamily.fromInsertToken(steps.get(m).insertToken());
                    if (outerFamily == innerFamily) {
                        closure.set(j);
                        break;
                    }
                }
            }
        }
        return closure;
    }

    private static boolean isCandidateMaterializationSound(
        PsiFile file,
        String sourceText,
        List<StvnTypeResolver.SumTrajectoryStep> steps,
        BitSet candidate,
        int limit,
        StvnCompiledDocumentCache.CompiledSnapshot origSnapshot,
        boolean cleanStateA,
        int origSlotStart,
        int origSlotEnd
    ) {
        Map<Integer, List<String>> tokensByOffset = buildTokensByOffset(steps, candidate, limit);
        if (tokensByOffset.isEmpty()) {
            return true;
        }
        List<Map.Entry<Integer, List<String>>> reverseEdits = new ArrayList<>(tokensByOffset.entrySet());
        reverseEdits.sort(Comparator.comparingInt((Map.Entry<Integer, List<String>> e) -> e.getKey()).reversed());

        StringBuilder sb = new StringBuilder(sourceText);
        int insertedDelta = 0;
        int minEditOffset = origSlotStart;
        for (var entry : reverseEdits) {
            int off = entry.getKey();
            if (off < 0 || off > sb.length()) {
                return false;
            }
            String ins = String.join(" ", entry.getValue()) + " ";
            sb.insert(off, ins);
            insertedDelta += ins.length();
            if (off < minEditOffset) {
                minEditOffset = off;
            }
        }

        String candidateText = sb.toString();
        StvnCompilationResult<StvnDocument> probe = StvnCompiledDocumentCache.probeCompileCandidateText(file, candidateText);

        if (cleanStateA) {
            if (probe.hasErrors() || probe.document().isEmpty()) {
                return false;
            }
            StvnValue candPayload = probe.document().get().payload().orElse(null);
            return Objects.equals(origSnapshot.payload().orElse(null), candPayload);
        }

        int shiftedEnd = origSlotEnd + insertedDelta;
        for (StvnDiagnostic diag : probe.diagnostics()) {
            if (diag.severity() == StvnDiagnostic.DiagnosticSeverity.ERROR
                    && diag.startOffset() >= 0
                    && diag.startOffset() < shiftedEnd
                    && diag.endOffset() > minEditOffset) {
                return false;
            }
        }
        return true;
    }

    private static Map<Integer, List<String>> buildTokensByOffset(
        List<StvnTypeResolver.SumTrajectoryStep> steps,
        BitSet selectedSteps,
        int limit
    ) {
        Map<Integer, List<String>> tokensByOffset = new LinkedHashMap<>();
        for (int i = 0; i <= limit && i < steps.size(); i++) {
            if (selectedSteps.get(i) && steps.get(i).inferred()) {
                var step = steps.get(i);
                tokensByOffset.computeIfAbsent(step.anchorStartOffset(), k -> new ArrayList<>()).add(step.insertToken());
            }
        }
        return tokensByOffset;
    }

    private @NotNull InlayPresentation createTypeSegmentPresentation(
        @NotNull String segmentText,
        @Nullable PsiElement targetElement
    ) {
        var baseText = getFactory().text(segmentText);
        if (targetElement == null) {
            return baseText;
        }
        return getFactory().psiSingleReference(baseText, () -> {
            if (targetElement instanceof TypeDefinition targetTypeDef) {
                return targetTypeDef.getTypeKeyword() != null ? targetTypeDef.getTypeKeyword() : targetTypeDef;
            }
            return targetElement;
        });
    }

    private static String buildMinimalInsertionPreview(
        List<StvnTypeResolver.SumTrajectoryStep> steps,
        int inclusiveStepIndex
    ) {
        if (steps.isEmpty() || inclusiveStepIndex < 0) {
            return "";
        }
        int limit = Math.min(inclusiveStepIndex, steps.size() - 1);
        BitSet seed = new BitSet(limit + 1);
        if (steps.get(limit).inferred()) {
            seed.set(limit);
        }
        BitSet closure = computeSameFamilyCaptureClosure(steps, seed, limit);
        List<String> tokens = new ArrayList<>();
        for (int i = 0; i <= limit; i++) {
            if (closure.get(i) && steps.get(i).inferred()) {
                tokens.add(steps.get(i).insertToken());
            }
        }
        return String.join(" ", tokens);
    }

    private static final class TextPreservingSequencePresentation extends StaticDelegatePresentation {
        private final String exactBadgeText;

        TextPreservingSequencePresentation(InlayPresentation delegate, String exactBadgeText) {
            super(delegate);
            this.exactBadgeText = exactBadgeText;
        }

        @Override
        public @NotNull String toString() {
            return exactBadgeText;
        }
    }
}
