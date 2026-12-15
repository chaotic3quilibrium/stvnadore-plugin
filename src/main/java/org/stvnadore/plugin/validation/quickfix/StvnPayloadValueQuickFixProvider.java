package org.stvnadore.plugin.validation.quickfix;

import com.intellij.codeInsight.intention.FileModifier.SafeFieldForPreview;
import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.codeInsight.intention.PriorityAction;
import com.intellij.codeInsight.intention.preview.IntentionPreviewInfo;
import com.intellij.codeInspection.LocalQuickFix;
import com.intellij.codeInspection.ProblemDescriptor;
import com.intellij.lang.annotation.AnnotationBuilder;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.SmartPointerManager;
import com.intellij.psi.SmartPsiElementPointer;
import com.intellij.psi.util.PsiTreeUtil;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.temporal.ChronoField;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.stvnadore.core.StvnCompilationResult;
import org.stvnadore.core.StvnCompiler;
import org.stvnadore.core.StvnDiagnostic;
import org.stvnadore.core.StvnVocabulary;
import org.stvnadore.core.ir.StvnDocument;
import org.stvnadore.core.ir.StvnSchema;
import org.stvnadore.core.ir.StvnSchema.DateTimeMode;
import org.stvnadore.core.ir.StvnSchema.TemporalScale;
import org.stvnadore.core.validation.DiagnosticBag;
import org.stvnadore.plugin.ir.StvnCompiledDocumentCache;
import org.stvnadore.plugin.reference.StvnConstantReference;
import org.stvnadore.plugin.validation.StvnConstantSchemaDisciplineUtil;
import org.stvnadore.plugin.validation.StvnDiagnosticCodes;
import org.stvnadore.plugin.documentation.StvnExemplarValueGenerator;
import org.stvnadore.plugin.documentation.StvnTimeEpochFormatter;
import org.stvnadore.plugin.psi.StvnElementFactory;
import org.stvnadore.plugin.psi.StvnPsiLiteralEvaluator;
import org.stvnadore.plugin.psi.StvnPsiUtils;
import org.stvnadore.plugin.reference.StvnPreludeBridge;
import org.stvnadore.plugin.reference.StvnTypeReference;
import org.stvnadore.plugin.reference.StvnTypeResolver;
import org.stvnadore.plugin.validation.StvnSuspiciousEpochMagnitudeInspection;
import org.stvnadore.psi.BodyEntry;
import org.stvnadore.psi.MetadataMap;
import org.stvnadore.psi.CollectionValue;
import org.stvnadore.psi.ConstantDefinition;
import org.stvnadore.psi.ListLiteral;
import org.stvnadore.psi.MapLiteral;
import org.stvnadore.psi.MetadataEntry;
import org.stvnadore.psi.PackageEnclosure;
import org.stvnadore.psi.SchemaConstructor;
import org.stvnadore.psi.SchemaType;
import org.stvnadore.psi.SumType;
import org.stvnadore.psi.TupleLiteral;
import org.stvnadore.psi.TypeDefinition;
import org.stvnadore.psi.Value;
import org.stvnadore.psi.ValueKeyword;

/**
 * Factory and provider of smart in-place value conversion, bound-clamping, and schema exemplar
 * replacement quick-fixes for {@code :body} and {@code #CONST} payload diagnostics.
 */
@NullMarked
public final class StvnPayloadValueQuickFixProvider {

    private static final Pattern TEMPORAL_COMPONENTS_PATTERN = Pattern.compile(
        "^([+-]?\\d{4,}-\\d{2}-\\d{2}[T ]\\d{2}:\\d{2}(?::\\d{2}(?:\\.\\d{1,9})?)?)"
            + "([Zz]|[+-]\\d{2}:\\d{2})?"
            + "(?:\\[([^\\]]+)\\])?$"
    );

    /**
     * Mandatory STVN § 5.6.2 local date-time formatter guaranteeing two-digit {@code :ss} seconds
     * even when {@code second == 0 && nano == 0}, while preserving sub-second {@code .fraction} digits.
     */
    private static final DateTimeFormatter CANONICAL_LOCAL_DATE_TIME_FORMATTER =
        new DateTimeFormatterBuilder()
            .appendPattern("uuuu-MM-dd'T'HH:mm:ss")
            .optionalStart()
            .appendFraction(ChronoField.NANO_OF_SECOND, 0, 9, true)
            .optionalEnd()
            .toFormatter(Locale.ROOT);

    /**
     * Formats a {@link LocalDateTime} into canonical STVN § 5.6.2 {@code YYYY-MM-DDTHH:mm:ss[.fraction]}
     * syntax, never omitting {@code :00} whole-minute seconds.
     *
     * @param ldt local date-time component
     * @return canonical local date-time text with mandatory {@code :ss} seconds
     */
    public static String formatCanonicalLocalDateTime(LocalDateTime ldt) {
        return CANONICAL_LOCAL_DATE_TIME_FORMATTER.format(ldt);
    }

    /**
     * Verifies that a quoted candidate {@code :DateTime} literal passes {@link StvnCompiler#validateDateTimeLiteral}.
     *
     * @param candidateLiteral quoted STVN string literal candidate
     * @param targetMode       governing temporal mode
     * @return {@code true} if valid under STVN § 5.6.2; {@code false} otherwise
     */
    public static boolean isValidCanonicalDateTimeLiteral(String candidateLiteral, DateTimeMode targetMode) {
        return StvnCompiler.validateDateTimeLiteral(candidateLiteral, targetMode).isEmpty();
    }

    private static String normalizeLocalTimeSeconds(String rawLocal) {
        String normalized = rawLocal.replace(' ', 'T');
        int tIdx = normalized.indexOf('T');
        if (tIdx > 0 && normalized.length() - tIdx == 6) {
            return normalized + ":00";
        }
        return normalized;
    }

    private static String formatShiftedLocalPreservingFraction(LocalDateTime shifted, String authoredLocal) {
        int dotIdx = authoredLocal.indexOf('.');
        if (dotIdx > 0 && shifted.getNano() != 0) {
            String baseSec = shifted.truncatedTo(ChronoUnit.SECONDS).format(CANONICAL_LOCAL_DATE_TIME_FORMATTER);
            return baseSec + authoredLocal.substring(dotIdx);
        }
        return formatCanonicalLocalDateTime(shifted);
    }

    private static final Pattern VALID_METADATA_RANGE_PATTERN = Pattern.compile(
        "valid\\s+(#\\w+)\\s+range\\s+is\\s+\\[(-?\\d+),\\s*(-?\\d+)\\]"
    );

    private static final Pattern ALLOWABLE_RANGE_MAX_PATTERN = Pattern.compile(
        "outside allowable range \\[\\d+,\\s*(\\d+)\\]"
    );

    private static final Pattern SIGNIFICANT_DIGITS_MAX_PATTERN = Pattern.compile(
        "significant digits \\((\\d+)\\)"
    );

    private static final Pattern INT_MIN_BOUND_DIAG_PATTERN = Pattern.compile(
        "(?:below minimum(?: bound)?|must be >=)\\s+(-?\\d+)"
    );

    private static final Pattern INT_MAX_BOUND_DIAG_PATTERN = Pattern.compile(
        "(?:exceeds maximum(?: bound)?|meets or exceeds maximum(?: bound)?|must be <)\\s+(-?\\d+)"
    );

    private static final Pattern INT_RANGE_DIAG_PATTERN = Pattern.compile(
        "\\[(-?\\d+),\\s*(-?\\d+)([\\])])"
    );

    private static final Pattern E027_TARGET_NOMINAL_PATTERN = Pattern.compile(
        "cannot be assigned to target nominal type '([^']+)'"
    );

    private StvnPayloadValueQuickFixProvider() {}

    /**
     * Attaches applicable payload value conversion, clamping, and exemplar quick-fixes to an
     * {@link AnnotationBuilder} in {@code StvnExternalAnnotator}.
     *
     * @param builder      the active annotation builder
     * @param file         the PSI file being annotated
     * @param diagnosticId the symbolic or canonical diagnostic identifier
     * @param rawMessage   the raw diagnostic message
     * @param startOffset  the annotation start offset
     * @param endOffset    the annotation end offset
     * @return the updated {@link AnnotationBuilder}
     */
    public static AnnotationBuilder registerPayloadValueQuickFixes(
        AnnotationBuilder builder,
        PsiFile file,
        @Nullable String diagnosticId,
        String rawMessage,
        int startOffset,
        int endOffset
    ) {
        String code = diagnosticId != null ? StvnDiagnosticCodes.stripCanonicalPrefix(diagnosticId) : "";
        int textLength = file.getTextLength();

        // 1. Prohibited numeric underscore separator removal (E002 / ERR_INVALID_NUMERIC_LITERAL)
        if ((DiagnosticBag.ERR_INVALID_NUMERIC_LITERAL.equals(code)
                || rawMessage.contains("Underscore separators are prohibited in numeric literals"))
                && startOffset >= 0
                && endOffset > startOffset
                && endOffset <= textLength) {
            String rawLiteral = file.getText().substring(startOffset, endOffset).trim();
            if (rawLiteral.contains("_")) {
                String cleanLiteral = rawLiteral.replace("_", "");
                if (StvnPsiLiteralEvaluator.isNegativeZeroFloat(cleanLiteral)) {
                    cleanLiteral = "0.0";
                } else if (StvnPsiLiteralEvaluator.isNegativeZeroInteger(cleanLiteral)) {
                    cleanLiteral = "0";
                }
                return builder.withFix(
                    new TextRangeReplacementQuickFix(
                        file,
                        startOffset,
                        endOffset,
                        cleanLiteral,
                        "Remove prohibited underscores from numeric literal '" + cleanLiteral + "'"
                    )
                );
            }
        }

        // 2. MetadataEntry integer bound overflow / negative zero (E009) and discrete bound kind (E011) in :defs / :type
        PsiElement elemAtStart = (startOffset >= 0 && startOffset < textLength)
            ? file.findElementAt(startOffset)
            : null;
        MetadataEntry metaEntry = elemAtStart != null
            ? PsiTreeUtil.getParentOfType(elemAtStart, MetadataEntry.class, false)
            : null;
        if (metaEntry != null) {
            if ((DiagnosticBag.ERR_INVALID_NUMERIC_LITERAL.equals(code) || "E009".equals(code))
                    && startOffset >= 0
                    && endOffset > startOffset
                    && endOffset <= textLength) {
                IntentionAction facetZeroFix = computeMetadataFacetUnsignedZeroQuickFix(
                    file,
                    metaEntry,
                    startOffset,
                    endOffset
                );
                if (facetZeroFix != null) {
                    return builder.withFix(facetZeroFix);
                }
            }
            Matcher rangeMatcher = VALID_METADATA_RANGE_PATTERN.matcher(rawMessage);
            if (rangeMatcher.find() && metaEntry.getMetadataValue() != null) {
                String facetKw = rangeMatcher.group(1);
                BigInteger minAllowed = new BigInteger(rangeMatcher.group(2));
                BigInteger maxAllowed = new BigInteger(rangeMatcher.group(3));
                BigInteger actual = StvnPsiLiteralEvaluator.resolveBigIntegerOrConst(
                    metaEntry,
                    metaEntry.getMetadataValue().getText().trim()
                ).orElse(null);
                AnnotationBuilder current = builder;
                if (actual != null) {
                    if (actual.compareTo(minAllowed) < 0) {
                        current = current.withFix(
                            new MetadataEntryReplacementQuickFix(
                                metaEntry,
                                facetKw + " " + minAllowed,
                                "Clamp '" + facetKw + "' to minimum physical bound '" + minAllowed + "'"
                            )
                        );
                    } else if (actual.compareTo(maxAllowed) > 0) {
                        current = current.withFix(
                            new MetadataEntryReplacementQuickFix(
                                metaEntry,
                                facetKw + " " + maxAllowed,
                                "Clamp '" + facetKw + "' to maximum physical bound '" + maxAllowed + "'"
                            )
                        );
                    }
                }
                String exemplarBound = StvnVocabulary.FACET_KW_MIN_INCL.equals(facetKw)
                    ? (BigInteger.ZERO.compareTo(minAllowed) >= 0 && BigInteger.ZERO.compareTo(maxAllowed) <= 0
                        ? "0"
                        : minAllowed.toString())
                    : maxAllowed.toString();
                current = current.withFix(
                    new MetadataEntryReplacementQuickFix(
                        metaEntry,
                        facetKw + " " + exemplarBound,
                        "Replace '" + facetKw + "' with exemplar bound '" + exemplarBound + "'",
                        PriorityAction.Priority.LOW
                    )
                );
                return current;
            }
            if (DiagnosticBag.ERR_DISCRETE_BOUND_KIND_PROHIBITED.equals(code)
                    || "E011".equals(code)
                    || rawMessage.contains("Discrete types reject")
                    || rawMessage.contains("prohibited on discrete")
                    || rawMessage.contains("prohibits bound '" + StvnVocabulary.FACET_KW_MAX_INCL + "'")
                    || rawMessage.contains("prohibits bound '" + StvnVocabulary.FACET_KW_MIN_EXCL + "'")) {
                String entryText = metaEntry.getText().trim();
                boolean isMaxIncl = entryText.startsWith(StvnVocabulary.FACET_KW_MAX_INCL)
                    || metaEntry.getNode().findChildByType(org.stvnadore.psi.StvnTypes.KW_MAX_INCL) != null;
                boolean isMinExcl = entryText.startsWith(StvnVocabulary.FACET_KW_MIN_EXCL)
                    || metaEntry.getNode().findChildByType(org.stvnadore.psi.StvnTypes.KW_MIN_EXCL) != null;
                if (isMaxIncl || isMinExcl) {
                    var current = builder;
                    for (var fix : org.stvnadore.plugin.validation.StvnDiscreteIntervalInspection
                            .createDiscreteBoundQuickFixes(metaEntry, isMaxIncl)) {
                        current = current.withFix(fix);
                    }
                    return current;
                }
            }
        }

        // 3. Duplicate set element removal (DUPLICATE_SET_ELEMENT / E017 / E029)
        if (DiagnosticBag.ERR_DUPLICATE_SET_ELEMENT.equals(code)
                || rawMessage.contains("Duplicate set element")) {
            Value dupElem = findTargetValue(file, startOffset, endOffset);
            if (dupElem != null) {
                String elemText = dupElem.getText().trim();
                return builder.withFix(
                    new RemoveContainerElementQuickFix(
                        dupElem,
                        "Remove duplicate set element '" + elemText + "'"
                    )
                );
            }
        }

        // 4. Duplicate map key / duplicate inverted map value entry removal (E017 / E018)
        if (DiagnosticBag.ERR_DUPLICATE_MAP_KEY.equals(code)
                || DiagnosticBag.ERR_DUPLICATE_INVERTED_MAP_VALUE.equals(code)
                || rawMessage.contains("Duplicate map key")
                || rawMessage.contains("Duplicate inverted map value")) {
            PsiElement mapEntryElem = findEnclosingMapEntry(elemAtStart);
            if (mapEntryElem != null) {
                String entryText = mapEntryElem.getText().trim();
                return builder.withFix(
                    new RemoveContainerElementQuickFix(
                        mapEntryElem,
                        "Remove duplicate map entry '" + entryText + "'"
                    )
                );
            }
        }

        // 5. Container #maxSize excess element / entry removal (CAPACITY_OVERFLOW / E012)
        if ((DiagnosticBag.ERR_CAPACITY_OVERFLOW.equals(code)
                    || ("E012".equals(code) && !rawMessage.startsWith("Constraint violation (")))
                && rawMessage.contains("outside allowable range [")
                && !rawMessage.contains("String ")
                && !isContainerMinSizeUnderflowMessage(rawMessage)) {
            Matcher maxMatcher = ALLOWABLE_RANGE_MAX_PATTERN.matcher(rawMessage);
            String maxSizeStr = maxMatcher.find() ? maxMatcher.group(1) : "";
            String suffix = !maxSizeStr.isEmpty()
                ? " (exceeds " + StvnVocabulary.FACET_KW_MAX_SIZE + " " + maxSizeStr + ")"
                : "";
            PsiElement mapEntryElem = findEnclosingMapEntry(elemAtStart);
            if (mapEntryElem != null && mapEntryElem.getTextRange().getStartOffset() == startOffset) {
                String entryText = mapEntryElem.getText().trim();
                return builder.withFix(
                    new RemoveContainerElementQuickFix(
                        mapEntryElem,
                        "Remove excess map entry '" + entryText + "'" + suffix
                    )
                );
            }
            Value excessElem = findTargetValue(file, startOffset, endOffset);
            if (excessElem != null && excessElem.getParent() instanceof ListLiteral) {
                String elemText = excessElem.getText().trim();
                return builder.withFix(
                    new RemoveContainerElementQuickFix(
                        excessElem,
                        "Remove excess element '" + elemText + "'" + suffix
                    )
                );
            }
        }

        // 6. VOP Law 1 Symmetric Nominal Brand Partition quick-fixes (E027 / ERR_INCOMPATIBLE_NOMINAL_TYPE)
        if (DiagnosticBag.ERR_INCOMPATIBLE_NOMINAL_TYPE.equals(code)
                || "OPAQUE_TYPE_BRAND_MISMATCH".equals(code)
                || "E027".equals(code)
                || rawMessage.startsWith("Incompatible nominal type")) {
            ValueKeyword usageKw = elemAtStart instanceof ValueKeyword directVk
                ? directVk
                : (elemAtStart != null ? PsiTreeUtil.getParentOfType(elemAtStart, ValueKeyword.class, false) : null);
            if (usageKw != null) {
                List<IntentionAction> law1Fixes = computeLaw1ConstantQuickFixes(file, usageKw, metaEntry, rawMessage);
                if (!law1Fixes.isEmpty()) {
                    AnnotationBuilder current = builder;
                    for (IntentionAction law1Fix : law1Fixes) {
                        current = current.withFix(law1Fix);
                    }
                    return current;
                }
            }
        }

        if (!isPayloadValueDiagnostic(code, rawMessage)) {
            return builder;
        }
        Value targetValue = findTargetValue(file, startOffset, endOffset);
        if (targetValue == null) {
            return builder;
        }
        if (PsiTreeUtil.getParentOfType(targetValue, BodyEntry.class) == null
                && PsiTreeUtil.getParentOfType(targetValue, ConstantDefinition.class) == null) {
            return builder;
        }
        List<PayloadValueQuickFix> fixes = computeFixesForValue(
            targetValue,
            code,
            rawMessage,
            Clock.systemDefaultZone()
        );
        AnnotationBuilder current = builder;
        for (PayloadValueQuickFix fix : fixes) {
            current = current.withFix(fix);
        }
        return current;
    }

    /**
     * Computes the ordered list of smart conversion, bound-clamping, and exemplar replacement
     * quick-fixes for an invalid {@link Value} element.
     *
     * @param value   the offending PSI {@link Value} node
     * @param code    the diagnostic code
     * @param message the diagnostic message
     * @param clock   the clock used for live temporal exemplars
     * @return the ordered list of quick-fixes
     */
    public static List<PayloadValueQuickFix> computeFixesForValue(
        Value value,
        String code,
        String message,
        Clock clock
    ) {
        SchemaType rawSchema = resolveGoverningSchemaForValue(value);
        StvnSchema irSchema = rawSchema != null ? resolveLeafIrSchema(rawSchema) : null;
        if (rawSchema != null
                && (value.getFloatLiteral() != null
                    || value.getIntegerLiteral() != null
                    || isUnwrappableEnumVariantValue(value))) {
            ContainerTargetPair scalarTarget = unwrapImplicitScalarTargetSchema(value, rawSchema, irSchema);
            if (scalarTarget.schemaType() != null) {
                rawSchema = scalarTarget.schemaType();
                irSchema = scalarTarget.irSchema();
            }
        }
        SchemaType terminalSchema = rawSchema != null
            ? StvnExemplarValueGenerator.resolveTerminalSchemaType(rawSchema)
            : null;
        Map<String, String> meta = rawSchema != null
            ? StvnExemplarValueGenerator.extractLineageMetadata(rawSchema)
            : Map.of();
        if (irSchema == null) {
            var coreVal = StvnTypeResolver.resolveCoreValue(value);
            irSchema = coreVal != null ? coreVal.schema() : null;
            while (irSchema instanceof StvnSchema.PoisonedSchema p) {
                irSchema = p.bestEffortFallback().orElse(null);
            }
        }

        String rawValueText = value.getText().trim();
        String baseType = terminalSchema != null ? extractBaseType(terminalSchema, irSchema) : null;
        if (baseType == null && value.getFloatLiteral() != null) {
            baseType = StvnVocabulary.TYPE_FLOAT;
        }
        if (baseType == null
                && value.getIntegerLiteral() != null
                && (terminalSchema == null || terminalSchema.getSchemaConstructor() == null)) {
            baseType = StvnVocabulary.TYPE_INT;
        }
        if (baseType == null) {
            if (rawSchema != null) {
                SchemaType targetSchema = rawSchema;
                StvnSchema targetIr = irSchema;
                if (value.getCollectionValue() != null) {
                    ContainerTargetPair unwrapped = unwrapEmptyContainerTargetSchema(
                        value.getCollectionValue(),
                        rawSchema,
                        irSchema
                    );
                    targetSchema = unwrapped.schemaType();
                    targetIr = unwrapped.irSchema();
                }
                String exemplar = StvnExemplarValueGenerator.generateExemplar(targetSchema, targetIr, clock);
                if (exemplar != null && !exemplar.equals(rawValueText)) {
                    return List.of(
                        new PayloadValueQuickFix(
                            value,
                            "Replace with exemplar value '" + exemplar + "'",
                            "STVN Exemplar Value Replacement",
                            exemplar,
                            null,
                            PriorityAction.Priority.LOW
                        )
                    );
                }
            }
            return List.of();
        }

        List<PayloadValueQuickFix> fixes = new ArrayList<>();

        if (value.getCollectionValue() != null
                && value.getCollectionValue().getTupleLiteral() != null
                && value.getCollectionValue().getTupleLiteral().getValueList().size() == 1) {
            Value innerVal = value.getCollectionValue().getTupleLiteral().getValueList().get(0);
            String innerText = innerVal.getText().trim();
            if (!innerText.isEmpty()) {
                fixes.add(
                    new PayloadValueQuickFix(
                        value,
                        "Unwrap parentheses around scalar value '" + innerText + "'",
                        "STVN Scalar Unwrap",
                        innerText,
                        null,
                        PriorityAction.Priority.TOP
                    )
                );
            }
        } else if (value.getParent() instanceof TupleLiteral parentTuple
                && parentTuple.getValueList().size() == 1
                && parentTuple.getParent() != null
                && parentTuple.getParent().getParent() instanceof Value outerTupleVal
                && !rawValueText.isEmpty()) {
            fixes.add(
                new PayloadValueQuickFix(
                    outerTupleVal,
                    "Unwrap parentheses around scalar value '" + rawValueText + "'",
                    "STVN Scalar Unwrap",
                    rawValueText,
                    null,
                    PriorityAction.Priority.TOP
                )
            );
        }

        switch (baseType) {
            case StvnVocabulary.TYPE_DATE_TIME -> {
                DateTimeMode mode = resolveDateTimeMode(meta, irSchema);
                String modeFlag = switch (mode) {
                    case OFFSET -> StvnVocabulary.FACET_KW_OFFSET;
                    case ZONED -> StvnVocabulary.FACET_KW_ZONED;
                    case AUDITED -> StvnVocabulary.FACET_KW_AUDITED;
                };
                String minIncl = (irSchema instanceof StvnSchema.DateTimeSchema dt && dt.explicitMinInclIso().isPresent())
                    ? dt.explicitMinInclIso().get()
                    : resolveStringOrConstOrNull(value, meta.get(StvnVocabulary.FACET_KW_MIN_INCL));
                String maxExcl = (irSchema instanceof StvnSchema.DateTimeSchema dt && dt.explicitMaxExclIso().isPresent())
                    ? dt.explicitMaxExclIso().get()
                    : resolveStringOrConstOrNull(value, meta.get(StvnVocabulary.FACET_KW_MAX_EXCL));

                String converted = tryConvertDateTimeLiteral(rawValueText, mode, clock);
                if (converted != null
                        && !converted.equals(rawValueText)
                        && isDateTimeLiteralWithinBounds(converted, mode, minIncl, maxExcl, clock)) {
                    fixes.add(
                        new PayloadValueQuickFix(
                            value,
                            "Convert to " + modeFlag + " " + StvnVocabulary.TYPE_DATE_TIME + " '" + converted + "'",
                            "STVN Temporal Mode Conversion",
                            converted,
                            null,
                            PriorityAction.Priority.TOP
                        )
                    );
                }

                addDateTimeClampFixesIfOutOfBounds(fixes, value, rawValueText, mode, minIncl, maxExcl, clock);

                String initialExemplar = StvnExemplarValueGenerator.generateDateTimeExemplar(mode, minIncl, maxExcl, clock);
                if (isDateTimeLiteralWithinBounds(initialExemplar, mode, minIncl, maxExcl, clock)) {
                    fixes.add(
                        new PayloadValueQuickFix(
                            value,
                            "Replace with current " + modeFlag + " " + StvnVocabulary.TYPE_DATE_TIME,
                            "STVN Exemplar Value Replacement",
                            initialExemplar,
                            () -> StvnExemplarValueGenerator.generateDateTimeExemplar(mode, minIncl, maxExcl, clock),
                            PriorityAction.Priority.LOW
                        )
                    );
                }
            }
            case StvnVocabulary.TYPE_TIME_EPOCH -> {
                TemporalScale scale = resolveEpochScale(meta, irSchema);
                String scaleFlag = switch (scale) {
                    case S -> StvnVocabulary.FACET_KW_SCALE_S;
                    case MS -> StvnVocabulary.FACET_KW_SCALE_MS;
                    case US -> StvnVocabulary.FACET_KW_SCALE_US;
                    case NS -> StvnVocabulary.FACET_KW_SCALE_NS;
                };
                boolean unsigned = meta.containsKey(StvnVocabulary.FACET_KW_UNSIGNED);
                int sizeBits = parseIntOrDefault(
                    value,
                    meta.get(StvnVocabulary.FACET_KW_SIZE),
                    scale.bitWidth().intValue()
                );
                BigInteger minIncl = (irSchema instanceof StvnSchema.TimeEpochSchema ep && ep.explicitMinIncl().isPresent())
                    ? ep.explicitMinIncl().get()
                    : parseBigIntOrNull(value, meta.get(StvnVocabulary.FACET_KW_MIN_INCL));
                BigInteger maxExcl = (irSchema instanceof StvnSchema.TimeEpochSchema ep && ep.explicitMaxExcl().isPresent())
                    ? ep.explicitMaxExcl().get()
                    : parseBigIntOrNull(value, meta.get(StvnVocabulary.FACET_KW_MAX_EXCL));

                BigInteger[] epochBounds = StvnExemplarValueGenerator.computeEffectiveIntegerBounds(
                    unsigned,
                    sizeBits,
                    minIncl,
                    maxExcl
                );
                if (StvnPsiLiteralEvaluator.isNegativeZeroInteger(rawValueText)
                        && BigInteger.ZERO.compareTo(epochBounds[0]) >= 0
                        && BigInteger.ZERO.compareTo(epochBounds[1]) <= 0) {
                    String fixLabel = "Replace negative zero with '0'";
                    fixes.add(
                        new PayloadValueQuickFix(
                            value,
                            fixLabel,
                            fixLabel,
                            "0",
                            null,
                            PriorityAction.Priority.TOP
                        )
                    );
                }
                boolean epochDomainNonEmpty = epochBounds[0].compareTo(epochBounds[1]) <= 0;

                String convertedTicks = tryConvertIsoStringToEpochTicks(rawValueText, scale, clock);
                if (convertedTicks != null && epochDomainNonEmpty) {
                    BigInteger convVal = new BigInteger(convertedTicks);
                    if (convVal.compareTo(epochBounds[0]) >= 0 && convVal.compareTo(epochBounds[1]) <= 0) {
                        fixes.add(
                            new PayloadValueQuickFix(
                                value,
                                "Convert timestamp to " + scaleFlag + " " + StvnVocabulary.TYPE_TIME_EPOCH + " '" + convertedTicks + "'",
                                "STVN Temporal Epoch Conversion",
                                convertedTicks,
                                null,
                                PriorityAction.Priority.TOP
                            )
                        );
                    }
                }

                boolean rescaledAdded = addTimeEpochRescaleFixIfApplicable(
                    fixes,
                    value,
                    rawValueText,
                    scaleFlag,
                    unsigned,
                    sizeBits,
                    minIncl,
                    maxExcl
                );

                addIntegerClampFixIfOutOfBounds(
                    fixes,
                    value,
                    rawValueText,
                    unsigned,
                    sizeBits,
                    minIncl,
                    maxExcl,
                    rescaledAdded ? PriorityAction.Priority.HIGH : PriorityAction.Priority.TOP,
                    PriorityAction.Priority.HIGH
                );

                if (epochDomainNonEmpty) {
                    String initialExemplar = StvnExemplarValueGenerator.generateTimeEpochExemplar(
                        scale,
                        unsigned,
                        sizeBits,
                        minIncl,
                        maxExcl,
                        clock
                    );
                    BigInteger exTicks = StvnPsiLiteralEvaluator.parseBigInteger(initialExemplar).orElse(null);
                    if (exTicks != null
                            && exTicks.compareTo(epochBounds[0]) >= 0
                            && exTicks.compareTo(epochBounds[1]) <= 0) {
                        fixes.add(
                            new PayloadValueQuickFix(
                                value,
                                "Replace with current " + scaleFlag + " " + StvnVocabulary.TYPE_TIME_EPOCH,
                                "STVN Exemplar Value Replacement",
                                initialExemplar,
                                () -> StvnExemplarValueGenerator.generateTimeEpochExemplar(
                                    scale,
                                    unsigned,
                                    sizeBits,
                                    minIncl,
                                    maxExcl,
                                    clock
                                ),
                                PriorityAction.Priority.LOW
                            )
                        );
                    }
                }
            }
            case StvnVocabulary.TYPE_INT -> {
                boolean unsigned = (irSchema instanceof StvnSchema.IntSchema is && is.unsigned())
                    || meta.containsKey(StvnVocabulary.FACET_KW_UNSIGNED);
                int defaultBits = (irSchema instanceof StvnSchema.IntSchema is)
                    ? is.bitWidth().intValue()
                    : StvnVocabulary.DEFAULT_INT_BIT_WIDTH.intValue();
                int sizeBits = parseIntOrDefault(value, meta.get(StvnVocabulary.FACET_KW_SIZE), defaultBits);
                BigInteger minIncl = (irSchema instanceof StvnSchema.IntSchema is && is.explicitMinIncl().isPresent())
                    ? is.explicitMinIncl().get()
                    : parseBigIntOrNull(value, meta.get(StvnVocabulary.FACET_KW_MIN_INCL));
                BigInteger maxExcl = (irSchema instanceof StvnSchema.IntSchema is && is.explicitMaxExcl().isPresent())
                    ? is.explicitMaxExcl().get()
                    : parseBigIntOrNull(value, meta.get(StvnVocabulary.FACET_KW_MAX_EXCL));

                if (minIncl == null) {
                    Matcher minM = INT_MIN_BOUND_DIAG_PATTERN.matcher(message);
                    if (minM.find()) {
                        minIncl = parseBigIntOrNull(value, minM.group(1));
                    } else {
                        Matcher rangeM = INT_RANGE_DIAG_PATTERN.matcher(message);
                        if (rangeM.find()) {
                            minIncl = parseBigIntOrNull(value, rangeM.group(1));
                        }
                    }
                }
                if (maxExcl == null) {
                    Matcher maxM = INT_MAX_BOUND_DIAG_PATTERN.matcher(message);
                    if (maxM.find()) {
                        maxExcl = parseBigIntOrNull(value, maxM.group(1));
                    } else {
                        Matcher rangeM = INT_RANGE_DIAG_PATTERN.matcher(message);
                        if (rangeM.find()) {
                            BigInteger rawUpper = parseBigIntOrNull(value, rangeM.group(2));
                            if (rawUpper != null) {
                                maxExcl = "]".equals(rangeM.group(3)) ? rawUpper.add(BigInteger.ONE) : rawUpper;
                            }
                        }
                    }
                }

                Set<String> offeredIntClamps = new HashSet<>(
                    addIntegerClampFixIfOutOfBounds(
                        fixes,
                        value,
                        rawValueText,
                        unsigned,
                        sizeBits,
                        minIncl,
                        maxExcl,
                        PriorityAction.Priority.TOP,
                        PriorityAction.Priority.HIGH
                    )
                );

                BigInteger[] intBounds = StvnExemplarValueGenerator.computeEffectiveIntegerBounds(
                    unsigned,
                    sizeBits,
                    minIncl,
                    maxExcl
                );
                if (StvnPsiLiteralEvaluator.isNegativeZeroInteger(rawValueText)
                        && BigInteger.ZERO.compareTo(intBounds[0]) >= 0
                        && BigInteger.ZERO.compareTo(intBounds[1]) <= 0) {
                    String fixLabel = "Replace negative zero with '0'";
                    fixes.add(
                        new PayloadValueQuickFix(
                            value,
                            fixLabel,
                            fixLabel,
                            "0",
                            null,
                            PriorityAction.Priority.TOP
                        )
                    );
                    offeredIntClamps.add("0");
                }
                if (intBounds[0].compareTo(intBounds[1]) <= 0) {
                    String exemplar = StvnExemplarValueGenerator.generateIntExemplar(unsigned, sizeBits, minIncl, maxExcl);
                    BigInteger exInt = StvnPsiLiteralEvaluator.parseBigInteger(exemplar).orElse(null);
                    if (exInt != null
                            && exInt.compareTo(intBounds[0]) >= 0
                            && exInt.compareTo(intBounds[1]) <= 0
                            && !exemplar.equals(rawValueText)
                            && !offeredIntClamps.contains(exemplar)) {
                        fixes.add(
                            new PayloadValueQuickFix(
                                value,
                                "Replace with exemplar value '" + exemplar + "'",
                                "STVN Exemplar Value Replacement",
                                exemplar,
                                null,
                                PriorityAction.Priority.LOW
                            )
                        );
                    }
                }
            }
            case StvnVocabulary.TYPE_FLOAT -> {
                FloatConstraintProfile floatProfile = resolveFloatConstraintProfile(value, meta, irSchema, message);
                Set<String> offeredUnsignedZeroFloats = new HashSet<>();
                if (value.getIntegerLiteral() != null) {
                    String rawIntText = value.getIntegerLiteral().getText().trim();
                    if (StvnPsiLiteralEvaluator.isNegativeZeroInteger(rawIntText)) {
                        if (isValidFloatCandidateLiteral("0.0", floatProfile)) {
                            String fixLabel = "Replace negative zero with '0.0'";
                            fixes.add(
                                new PayloadValueQuickFix(
                                    value,
                                    fixLabel,
                                    fixLabel,
                                    "0.0",
                                    null,
                                    PriorityAction.Priority.TOP
                                )
                            );
                            offeredUnsignedZeroFloats.add("0.0");
                        }
                    } else {
                        String appended = rawIntText + ".0";
                        if (isValidFloatCandidateLiteral(appended, floatProfile)) {
                            fixes.add(
                                new PayloadValueQuickFix(
                                    value,
                                    "Append '.0' to integer value '" + appended + "'",
                                    "STVN Float Literal Conversion",
                                    appended,
                                    null,
                                    PriorityAction.Priority.TOP
                                )
                            );
                        }
                    }
                }
                boolean emittedPrecisionFixes = false;
                if (value.getFloatLiteral() != null) {
                    if (StvnPsiLiteralEvaluator.isNegativeZeroFloat(rawValueText)) {
                        String zeroLit = computeNormalizedUnsignedZeroFloatLiteral(
                            rawValueText,
                            floatProfile.representation() == StvnSchema.FloatRepresentation.EXACT_DECIMAL
                        );
                        if (isValidFloatCandidateLiteral(zeroLit, floatProfile)) {
                            String fixLabel = "Replace negative zero with '" + zeroLit + "'";
                            fixes.add(
                                new PayloadValueQuickFix(
                                    value,
                                    fixLabel,
                                    fixLabel,
                                    zeroLit,
                                    null,
                                    PriorityAction.Priority.TOP
                                )
                            );
                            offeredUnsignedZeroFloats.add(zeroLit);
                            emittedPrecisionFixes = true;
                        }
                    } else {
                        BigDecimal rawBd = StvnPsiLiteralEvaluator.parseBigDecimal(rawValueText).orElse(null);
                        if (StvnPsiLiteralEvaluator.isSubnormalUnderflowToZero(rawBd, floatProfile.representation())
                                && isValidFloatCandidateLiteral("0.0", floatProfile)) {
                            String fixLabel = "Replace underflowing literal with '0.0'";
                            fixes.add(
                                new PayloadValueQuickFix(
                                    value,
                                    fixLabel,
                                    fixLabel,
                                    "0.0",
                                    null,
                                    PriorityAction.Priority.TOP
                                )
                            );
                            offeredUnsignedZeroFloats.add("0.0");
                            emittedPrecisionFixes = true;
                        }
                    }
                    int maxDigits = floatProfile.exactMaxDigits();
                    if (maxDigits > 0) {
                        BigDecimal bd = StvnPsiLiteralEvaluator.resolveBigDecimalOrConst(value, rawValueText).orElse(null);
                        if (bd != null && bd.precision() > maxDigits) {
                            BigDecimal roundedBd = bd.round(new MathContext(maxDigits, RoundingMode.HALF_UP));
                            BigDecimal truncatedBd = bd.round(new MathContext(maxDigits, RoundingMode.DOWN));
                            String roundedStr = formatExactDecimalLiteral(roundedBd, maxDigits);
                            String truncatedStr = formatExactDecimalLiteral(truncatedBd, maxDigits);
                            boolean offeredRound = false;
                            if (!roundedStr.equals(rawValueText) && isValidFloatCandidateLiteral(roundedStr, floatProfile)) {
                                fixes.add(
                                    new PayloadValueQuickFix(
                                        value,
                                        "Round value to " + StvnVocabulary.FACET_KW_MAX_SIZE + " "
                                            + maxDigits + " significant digits '" + roundedStr + "'",
                                        "STVN Exact Float Precision Rounding",
                                        roundedStr,
                                        null,
                                        PriorityAction.Priority.TOP
                                    )
                                );
                                offeredRound = true;
                                emittedPrecisionFixes = true;
                            }
                            if (!truncatedStr.equals(rawValueText)
                                    && !truncatedStr.equals(roundedStr)
                                    && isValidFloatCandidateLiteral(truncatedStr, floatProfile)) {
                                fixes.add(
                                    new PayloadValueQuickFix(
                                        value,
                                        "Truncate value to " + StvnVocabulary.FACET_KW_MAX_SIZE + " "
                                            + maxDigits + " significant digits '" + truncatedStr + "'",
                                        "STVN Exact Float Precision Truncation",
                                        truncatedStr,
                                        null,
                                        offeredRound ? PriorityAction.Priority.HIGH : PriorityAction.Priority.TOP
                                    )
                                );
                                emittedPrecisionFixes = true;
                            }
                        }
                    }
                }
                PriorityAction.Priority nearestClampPriority = emittedPrecisionFixes
                    ? PriorityAction.Priority.HIGH
                    : PriorityAction.Priority.TOP;
                PriorityAction.Priority oppositeClampPriority = emittedPrecisionFixes
                    ? PriorityAction.Priority.NORMAL
                    : PriorityAction.Priority.HIGH;
                Set<String> offeredFloatClamps = new HashSet<>(
                    addFloatClampFixesIfOutOfBounds(
                        fixes,
                        value,
                        rawValueText,
                        floatProfile,
                        nearestClampPriority,
                        oppositeClampPriority
                    )
                );
                offeredFloatClamps.addAll(offeredUnsignedZeroFloats);
                String exemplar = computeSchemaValidFloatExemplar(floatProfile);
                if (exemplar != null
                        && !exemplar.equals(rawValueText)
                        && !offeredFloatClamps.contains(exemplar)
                        && isValidFloatCandidateLiteral(exemplar, floatProfile)) {
                    fixes.add(
                        new PayloadValueQuickFix(
                            value,
                            "Replace with exemplar value '" + exemplar + "'",
                            "STVN Exemplar Value Replacement",
                            exemplar,
                            null,
                            PriorityAction.Priority.LOW
                        )
                    );
                }
            }
            case StvnVocabulary.TYPE_BOOLEAN -> {
                String clean = rawValueText.replace("\"", "").trim();
                if (clean.equalsIgnoreCase("true") || clean.equals("1")) {
                    fixes.add(
                        new PayloadValueQuickFix(
                            value,
                            "Convert to boolean literal '" + StvnVocabulary.VAL_TRUE + "'",
                            "STVN Scalar Conversion",
                            StvnVocabulary.VAL_TRUE,
                            null,
                            PriorityAction.Priority.TOP
                        )
                    );
                } else if (clean.equalsIgnoreCase("false") || clean.equals("0")) {
                    fixes.add(
                        new PayloadValueQuickFix(
                            value,
                            "Convert to boolean literal '" + StvnVocabulary.VAL_FALSE + "'",
                            "STVN Scalar Conversion",
                            StvnVocabulary.VAL_FALSE,
                            null,
                            PriorityAction.Priority.TOP
                        )
                    );
                }
                fixes.add(
                    new PayloadValueQuickFix(
                        value,
                        "Replace with exemplar value '" + StvnVocabulary.VAL_TRUE + "'",
                        "STVN Exemplar Value Replacement",
                        StvnVocabulary.VAL_TRUE,
                        null,
                        PriorityAction.Priority.LOW
                    )
                );
            }
            case StvnVocabulary.TYPE_STRING -> {
                String rawMin = null;
                boolean minExclusive = false;
                String rawMax = null;
                boolean maxExclusive = false;
                String regexPattern = null;
                long minSize = 0L;
                long maxSize = StvnVocabulary.DEFAULT_MAX_SIZE.longValue();
                if (irSchema instanceof StvnSchema.StringSchema ss) {
                    if (ss.lowerBound().isPresent()) {
                        rawMin = ss.lowerBound().get().value();
                        minExclusive = ss.lowerBound().get().kind() == StvnSchema.BoundKind.EXCLUSIVE;
                    }
                    if (ss.upperBound().isPresent()) {
                        rawMax = ss.upperBound().get().value();
                        maxExclusive = ss.upperBound().get().kind() == StvnSchema.BoundKind.EXCLUSIVE;
                    }
                    if (ss.rawRegexPattern().isPresent()) {
                        regexPattern = ss.rawRegexPattern().get();
                    }
                    minSize = ss.minSize().longValue();
                    maxSize = ss.maxSize().longValue();
                }
                if (meta.containsKey(StvnVocabulary.FACET_KW_SIZE)) {
                    long fixedSize = parseIntOrDefault(value, meta.get(StvnVocabulary.FACET_KW_SIZE), (int) minSize);
                    minSize = fixedSize;
                    maxSize = fixedSize;
                } else {
                    if (meta.containsKey(StvnVocabulary.FACET_KW_MIN_SIZE)) {
                        minSize = parseIntOrDefault(value, meta.get(StvnVocabulary.FACET_KW_MIN_SIZE), (int) minSize);
                    }
                    if (meta.containsKey(StvnVocabulary.FACET_KW_MAX_SIZE)) {
                        maxSize = parseIntOrDefault(value, meta.get(StvnVocabulary.FACET_KW_MAX_SIZE), (int) maxSize);
                    }
                }
                if (rawMin == null) {
                    String metaMin = meta.get(StvnVocabulary.FACET_KW_MIN_INCL);
                    if (metaMin == null) {
                        metaMin = meta.get(StvnVocabulary.FACET_KW_MIN_EXCL);
                        minExclusive = metaMin != null;
                    }
                    rawMin = resolveStringOrConstOrNull(value, metaMin);
                }
                if (rawMax == null) {
                    String metaMax = meta.get(StvnVocabulary.FACET_KW_MAX_INCL);
                    if (metaMax == null) {
                        metaMax = meta.get(StvnVocabulary.FACET_KW_MAX_EXCL);
                        maxExclusive = metaMax != null;
                    }
                    rawMax = resolveStringOrConstOrNull(value, metaMax);
                }
                if (regexPattern == null) {
                    regexPattern = resolveStringOrConstOrNull(value, meta.get(StvnVocabulary.FACET_KW_REGEX));
                }

                var profile = StvnStringConstraintUtil.createProfile(
                    minSize,
                    maxSize,
                    rawMin,
                    minExclusive,
                    rawMax,
                    maxExclusive,
                    regexPattern
                );
                Set<String> offeredQuotedLiterals = new HashSet<>();
                boolean preserveIndent = (irSchema instanceof StvnSchema.StringSchema ss)
                    ? ss.preserveIndent()
                    : StvnPsiLiteralEvaluator.extractPreserveIndentFromSchema(rawSchema);
                String authored = value.getStringLiteral() != null
                    ? StvnPsiLiteralEvaluator.decodeStringLiteral(rawValueText, preserveIndent).orElse(null)
                    : null;

                if (authored != null && profile.compiledRegex() != null && !profile.compiledRegex().matcher(authored).matches()) {
                    String lower = authored.toLowerCase(Locale.ROOT);
                    if (!lower.equals(authored) && StvnStringConstraintUtil.isValidCandidate(lower, profile)) {
                        String quotedLower = StvnPsiLiteralEvaluator.formatCanonicalQuotedString(lower);
                        fixes.add(
                            new PayloadValueQuickFix(
                                value,
                                "Convert string to lowercase '" + quotedLower + "'",
                                "STVN String Case Conversion",
                                quotedLower,
                                null,
                                PriorityAction.Priority.TOP
                            )
                        );
                    }
                    String upper = authored.toUpperCase(Locale.ROOT);
                    if (!upper.equals(authored) && StvnStringConstraintUtil.isValidCandidate(upper, profile)) {
                        String quotedUpper = StvnPsiLiteralEvaluator.formatCanonicalQuotedString(upper);
                        fixes.add(
                            new PayloadValueQuickFix(
                                value,
                                "Convert string to uppercase '" + quotedUpper + "'",
                                "STVN String Case Conversion",
                                quotedUpper,
                                null,
                                PriorityAction.Priority.TOP
                            )
                        );
                    }
                }

                if (authored != null) {
                    int cpLen = StvnStringConstraintUtil.codePointLength(authored);
                    boolean lengthOverflow = cpLen > profile.maxSize();
                    boolean lengthUnderflow = cpLen < profile.minSize();
                    boolean lowerViolated = StvnStringConstraintUtil.violatesLowerBound(authored, profile);
                    boolean upperViolated = StvnStringConstraintUtil.violatesUpperBound(authored, profile);

                    if (lengthOverflow) {
                        String truncated = StvnStringConstraintUtil.computeTruncatedCandidate(authored, profile);
                        if (truncated != null) {
                            String quotedTrunc = StvnPsiLiteralEvaluator.formatCanonicalQuotedString(truncated);
                            if (offeredQuotedLiterals.add(quotedTrunc)) {
                                fixes.add(
                                    new PayloadValueQuickFix(
                                        value,
                                        "Truncate string to maximum length " + profile.maxSize() + " '" + quotedTrunc + "'",
                                        "STVN String Length Clamping",
                                        quotedTrunc,
                                        null,
                                        PriorityAction.Priority.TOP
                                    )
                                );
                            }
                        }
                    } else if (lengthUnderflow) {
                        String padded = StvnStringConstraintUtil.computePaddedCandidate(authored, profile);
                        if (padded != null) {
                            String quotedPad = StvnPsiLiteralEvaluator.formatCanonicalQuotedString(padded);
                            if (offeredQuotedLiterals.add(quotedPad)) {
                                fixes.add(
                                    new PayloadValueQuickFix(
                                        value,
                                        "Pad string to minimum length " + profile.minSize() + " '" + quotedPad + "'",
                                        "STVN String Length Clamping",
                                        quotedPad,
                                        null,
                                        PriorityAction.Priority.TOP
                                    )
                                );
                            }
                        }
                    }

                    if (lowerViolated || upperViolated || lengthUnderflow || lengthOverflow) {
                        String minCand = StvnStringConstraintUtil.computeMinBoundCandidate(profile);
                        String maxCand = StvnStringConstraintUtil.computeMaxBoundCandidate(profile);
                        String quotedMin = minCand != null ? StvnPsiLiteralEvaluator.formatCanonicalQuotedString(minCand) : null;
                        String quotedMax = maxCand != null ? StvnPsiLiteralEvaluator.formatCanonicalQuotedString(maxCand) : null;
                        PriorityAction.Priority firstPrio = fixes.isEmpty()
                            ? PriorityAction.Priority.TOP
                            : PriorityAction.Priority.HIGH;
                        PriorityAction.Priority secondPrio = firstPrio == PriorityAction.Priority.TOP
                            ? PriorityAction.Priority.HIGH
                            : PriorityAction.Priority.NORMAL;

                        boolean preferMaxFirst = upperViolated || (lengthOverflow && !lowerViolated);
                        if (preferMaxFirst) {
                            if (quotedMax != null && offeredQuotedLiterals.add(quotedMax)) {
                                fixes.add(
                                    new PayloadValueQuickFix(
                                        value,
                                        "Clamp value to maximum bound '" + quotedMax + "'",
                                        "STVN Scalar Bound Clamping",
                                        quotedMax,
                                        null,
                                        firstPrio
                                    )
                                );
                            }
                            if (quotedMin != null && offeredQuotedLiterals.add(quotedMin)) {
                                fixes.add(
                                    new PayloadValueQuickFix(
                                        value,
                                        "Clamp value to minimum bound '" + quotedMin + "'",
                                        "STVN Scalar Bound Clamping",
                                        quotedMin,
                                        null,
                                        secondPrio
                                    )
                                );
                            }
                        } else {
                            if (quotedMin != null && offeredQuotedLiterals.add(quotedMin)) {
                                fixes.add(
                                    new PayloadValueQuickFix(
                                        value,
                                        "Clamp value to minimum bound '" + quotedMin + "'",
                                        "STVN Scalar Bound Clamping",
                                        quotedMin,
                                        null,
                                        firstPrio
                                    )
                                );
                            }
                            if (quotedMax != null && offeredQuotedLiterals.add(quotedMax)) {
                                fixes.add(
                                    new PayloadValueQuickFix(
                                        value,
                                        "Clamp value to maximum bound '" + quotedMax + "'",
                                        "STVN Scalar Bound Clamping",
                                        quotedMax,
                                        null,
                                        secondPrio
                                    )
                                );
                            }
                        }
                    }
                }

                if (isUuidSchemaOrRegex(rawSchema, regexPattern)) {
                    String rawUuid = UUID.randomUUID().toString().toLowerCase(Locale.ROOT);
                    if (StvnStringConstraintUtil.isValidCandidate(rawUuid, profile)) {
                        String randomUuid = "\"" + rawUuid + "\"";
                        offeredQuotedLiterals.add(randomUuid);
                        fixes.add(
                            new PayloadValueQuickFix(
                                value,
                                "Replace with random lowercase UUID '" + randomUuid + "'",
                                "STVN Random UUID Generation",
                                randomUuid,
                                null,
                                PriorityAction.Priority.LOW
                            )
                        );
                    }
                }

                String exemplar = StvnExemplarValueGenerator.generateExemplar(rawSchema, irSchema, clock);
                String decodedExemplar = exemplar != null
                    ? StvnPsiLiteralEvaluator.decodeStringLiteral(exemplar, preserveIndent).orElse(null)
                    : null;
                if (exemplar != null
                        && decodedExemplar != null
                        && StvnStringConstraintUtil.isValidCandidate(decodedExemplar, profile)
                        && !exemplar.equals(rawValueText)
                        && !offeredQuotedLiterals.contains(exemplar)) {
                    fixes.add(
                        new PayloadValueQuickFix(
                            value,
                            "Replace with exemplar value '" + exemplar + "'",
                            "STVN Exemplar Value Replacement",
                            exemplar,
                            null,
                            PriorityAction.Priority.LOW
                        )
                    );
                }
            }
            case StvnVocabulary.TYPE_ENUM -> {
                List<String> allowedVariants = resolveActiveEnumVariants(irSchema, rawSchema, terminalSchema);
                boolean first = true;
                for (String variant : allowedVariants) {
                    if (variant.equals(rawValueText)) {
                        continue;
                    }
                    fixes.add(
                        new PayloadValueQuickFix(
                            value,
                            "Replace with '" + variant + "'",
                            "STVN Enum Variant Replacement",
                            variant,
                            null,
                            first ? PriorityAction.Priority.HIGH : PriorityAction.Priority.NORMAL
                        )
                    );
                    first = false;
                }
            }
            default -> {
            }
        }
        return fixes;
    }

    private static List<String> resolveActiveEnumVariants(
        @Nullable StvnSchema irSchema,
        @Nullable SchemaType rawSchema,
        @Nullable SchemaType terminalSchema
    ) {
        if (irSchema instanceof StvnSchema.EnumSubsetSchema subsetIr) {
            return subsetIr.activeVariants();
        }
        if (irSchema instanceof StvnSchema.EnumSchema enumIr) {
            return enumIr.rootVariants();
        }
        if (rawSchema != null) {
            var subsetInfo = StvnTypeResolver.resolveEnumSubset(rawSchema);
            if (subsetInfo != null) {
                return subsetInfo.allowedVariants();
            }
        }
        SchemaType target = terminalSchema != null ? terminalSchema : rawSchema;
        if (target != null
                && target.getSchemaConstructor() != null
                && target.getSchemaConstructor().getSumType() != null
                && target.getSchemaConstructor().getSumType().getEnumDef() != null) {
            return target.getSchemaConstructor().getSumType().getEnumDef()
                .getValueKeywordList().stream()
                .map(vk -> vk.getText().trim())
                .toList();
        }
        return List.of();
    }

    private static boolean isUuidSchemaOrRegex(@Nullable SchemaType rawSchema, @Nullable String regexPattern) {
        if (regexPattern != null && regexPattern.contains("{8}-[0-9a-f") && regexPattern.contains("{12}")) {
            return true;
        }
        if (rawSchema != null && rawSchema.getTypeKeyword() != null) {
            String kw = rawSchema.getTypeKeyword().getText().trim();
            String bare = kw.contains("/") ? StvnVocabulary.SIGIL_TYPIC + kw.substring(kw.lastIndexOf('/') + 1) : kw;
            return StvnVocabulary.TYPE_UUID_LOWER_CASE.equals(bare)
                || StvnVocabulary.TYPE_UUID_MIXED_CASE.equals(bare);
        }
        return false;
    }

    /**
     * Resolves the governing {@link SchemaType} for a {@link Value} located in either {@code :body}
     * or a {@code #CONST} definition in {@code :defs}.
     *
     * @param value the payload or constant value element
     * @return the governing {@link SchemaType}, or {@code null} if unresolvable
     */
    public static @Nullable SchemaType resolveGoverningSchemaForValue(Value value) {
        ConstantDefinition constDef = PsiTreeUtil.getParentOfType(value, ConstantDefinition.class);
        if (constDef != null && constDef.getSchemaType() != null) {
            if (value.getParent() == constDef) {
                return constDef.getSchemaType();
            }
            var constInfo = StvnTypeResolver.resolveBaseTypeInfo(value);
            if (constInfo != null && constInfo.getSchema() != null) {
                return constInfo.getSchema();
            }
            SchemaType caretSchema = StvnTypeResolver.resolveExpectedSchemaAtCaret(value);
            return caretSchema != null ? caretSchema : constDef.getSchemaType();
        }
        var info = StvnTypeResolver.resolveBaseTypeInfo(value);
        if (info != null && info.getSchema() != null) {
            return info.getSchema();
        }
        return StvnTypeResolver.resolveExpectedSchemaAtCaret(value);
    }

    private static @Nullable StvnSchema resolveLeafIrSchema(SchemaType schemaType) {
        var kw = schemaType.getTypeKeyword();
        if (kw != null && schemaType.getContainingFile() != null) {
            String aliasName = kw.getText().trim();
            var td = StvnTypeReference.resolveTypeDefinitionAtContext(kw, aliasName);
            if (td != null) {
                StvnSchema ir = StvnTypeResolver.resolveNominalIrSchema(td);
                while (ir instanceof StvnSchema.PoisonedSchema p) {
                    ir = p.bestEffortFallback().orElse(null);
                }
                return ir;
            }
        }
        StvnSchema directIr = StvnTypeResolver.resolveIrSchema(schemaType);
        while (directIr instanceof StvnSchema.PoisonedSchema p) {
            directIr = p.bestEffortFallback().orElse(null);
        }
        return directIr;
    }

    private record ContainerTargetPair(@Nullable SchemaType schemaType, @Nullable StvnSchema irSchema) {}

    private static boolean isUnwrappableEnumVariantValue(Value value) {
        if (value.getValueKeyword() == null
                || value.getExplicitOptionValue() != null
                || value.getExplicitEitherValue() != null
                || value.getExplicitUnionValue() != null) {
            return false;
        }
        var vkw = value.getValueKeyword();
        String tok = vkw.getText().trim();
        if (StvnVocabulary.BOOLEAN_KEYWORDS.contains(tok)
                || StvnVocabulary.VAL_NONE.equals(tok)
                || StvnVocabulary.VAL_NONE_SHORT.equals(tok)) {
            return false;
        }
        var resolvedConst = StvnConstantReference.resolveConstantWithContext(vkw);
        return !StvnPsiUtils.isConstantDefinitionTarget(resolvedConst)
            && StvnPsiUtils.resolveTargetConstantDefinition(resolvedConst) == null;
    }

    private static boolean enumBranchRootContainsVariant(SchemaType branchPsi, String variantTok) {
        var subset = StvnTypeResolver.resolveEnumSubset(branchPsi);
        if (subset != null) {
            return subset.rootVariants().contains(variantTok);
        }
        var rootEnum = StvnTypeResolver.resolveRootEnumDef(branchPsi);
        if (rootEnum == null) {
            return false;
        }
        for (var kw : rootEnum.getValueKeywordList()) {
            if (variantTok.equals(kw.getText().trim())) {
                return true;
            }
        }
        return false;
    }

    private static ContainerTargetPair unwrapImplicitScalarTargetSchema(
        Value value,
        SchemaType rawSchema,
        @Nullable StvnSchema irSchema
    ) {
        boolean wantFloat = value.getFloatLiteral() != null;
        boolean wantInteger = value.getIntegerLiteral() != null;
        boolean wantEnumVariant = !wantFloat && !wantInteger && isUnwrappableEnumVariantValue(value);
        String enumTok = (wantEnumVariant && value.getValueKeyword() != null)
            ? value.getValueKeyword().getText().trim()
            : "";
        SchemaType curPsi = rawSchema;
        StvnSchema curIr = irSchema;
        Set<PsiElement> visited = new HashSet<>();
        while (curPsi != null && visited.add(curPsi)) {
            SchemaType terminal = StvnExemplarValueGenerator.resolveTerminalSchemaType(curPsi);
            var ctor = terminal.getSchemaConstructor();
            SumType sum = ctor != null ? ctor.getSumType() : null;
            if (sum == null || sum.getEnumDef() != null) {
                break;
            }
            List<SchemaType> branches = PsiTreeUtil.getChildrenOfTypeAsList(sum, SchemaType.class);
            String sumText = sum.getText().trim();
            if (sumText.startsWith(StvnVocabulary.TYPE_OPTION) && !branches.isEmpty()) {
                curPsi = branches.get(0);
                curIr = curIr instanceof StvnSchema.OptionSchema opt
                    ? unwrapPoison(opt.valueSchema())
                    : resolveLeafIrSchema(curPsi);
            } else if (sumText.startsWith(StvnVocabulary.TYPE_EITHER) && branches.size() >= 2) {
                curPsi = branches.get(1);
                curIr = curIr instanceof StvnSchema.EitherSchema eith
                    ? unwrapPoison(eith.rightSchema())
                    : resolveLeafIrSchema(curPsi);
            } else if (sumText.startsWith(StvnVocabulary.TYPE_UNION) && !branches.isEmpty()) {
                SchemaType matchedPsi = null;
                StvnSchema matchedIr = null;
                int matchCount = 0;
                for (int i = 0; i < branches.size(); i++) {
                    SchemaType bPsi = branches.get(i);
                    StvnSchema bIr = (curIr instanceof StvnSchema.UnionSchema un && i < un.branchSchemas().size())
                        ? unwrapPoison(un.branchSchemas().get(i))
                        : resolveLeafIrSchema(bPsi);
                    ContainerTargetPair unwrappedBranch = unwrapImplicitScalarTargetSchema(value, bPsi, bIr);
                    SchemaType candidateLeafPsi = unwrappedBranch.schemaType() != null
                        ? unwrappedBranch.schemaType()
                        : bPsi;
                    SchemaType leafTerm = StvnExemplarValueGenerator.resolveTerminalSchemaType(candidateLeafPsi);
                    String branchBase = extractBaseType(leafTerm, unwrappedBranch.irSchema());
                    boolean matches = (wantFloat && StvnVocabulary.TYPE_FLOAT.equals(branchBase))
                        || (wantInteger && (StvnVocabulary.TYPE_INT.equals(branchBase)
                            || StvnVocabulary.TYPE_TIME_EPOCH.equals(branchBase)))
                        || (wantEnumVariant
                            && StvnVocabulary.TYPE_ENUM.equals(branchBase)
                            && enumBranchRootContainsVariant(candidateLeafPsi, enumTok));
                    if (matches) {
                        matchedPsi = candidateLeafPsi;
                        matchedIr = unwrappedBranch.irSchema();
                        matchCount++;
                    }
                }
                if (matchCount == 1 && matchedPsi != null) {
                    curPsi = matchedPsi;
                    curIr = matchedIr;
                } else {
                    break;
                }
            } else {
                break;
            }
        }
        if (curPsi != null && curPsi != rawSchema) {
            SchemaType leafTerm = StvnExemplarValueGenerator.resolveTerminalSchemaType(curPsi);
            String unwrappedBase = extractBaseType(leafTerm, curIr);
            boolean domainMatches = (wantFloat && StvnVocabulary.TYPE_FLOAT.equals(unwrappedBase))
                || (wantInteger && (StvnVocabulary.TYPE_INT.equals(unwrappedBase)
                    || StvnVocabulary.TYPE_TIME_EPOCH.equals(unwrappedBase)))
                || (wantEnumVariant
                    && StvnVocabulary.TYPE_ENUM.equals(unwrappedBase)
                    && enumBranchRootContainsVariant(curPsi, enumTok));
            if (!domainMatches) {
                return new ContainerTargetPair(rawSchema, irSchema);
            }
        }
        return new ContainerTargetPair(curPsi, curIr);
    }

    private static String computeNormalizedUnsignedZeroFloatLiteral(String rawFloatText, boolean preserveExactScale) {
        String clean = rawFloatText.trim().replace("_", "");
        if (clean.startsWith("-")) {
            clean = clean.substring(1);
        }
        if (preserveExactScale
                && clean.contains(".")
                && clean.indexOf('e') < 0
                && clean.indexOf('E') < 0) {
            int dot = clean.indexOf('.');
            String frac = clean.substring(dot + 1);
            if (!frac.isEmpty()) {
                return "0." + frac;
            }
        }
        return "0.0";
    }

    private static @Nullable IntentionAction computeMetadataFacetUnsignedZeroQuickFix(
        PsiFile file,
        MetadataEntry metaEntry,
        int startOffset,
        int endOffset
    ) {
        String facetKw = org.stvnadore.plugin.validation.StvnMetadataOrderInspection.extractFacetKeyword(metaEntry);
        if (facetKw.isEmpty()
                || StvnVocabulary.FACET_KW_SIZE.equals(facetKw)
                || StvnVocabulary.FACET_KW_MAX_SIZE.equals(facetKw)) {
            return null;
        }
        String rawArg = file.getText().substring(startOffset, endOffset).trim();
        MetadataMap metaMap = metaEntry.getParent() instanceof MetadataMap mm ? mm : null;
        if (metaMap == null) {
            return null;
        }
        SchemaType ownerSchema = metaMap.getParent() instanceof SchemaType st
            ? st
            : (metaMap.getParent() instanceof TypeDefinition td ? td.getSchemaType() : null);
        if (ownerSchema == null) {
            return null;
        }
        SchemaType parentNominalSchema = null;
        if (ownerSchema.getTypeKeyword() != null) {
            TypeDefinition parentTd = StvnTypeReference.resolveTypeDefinitionAtContext(
                ownerSchema.getTypeKeyword(),
                ownerSchema.getTypeKeyword().getText().trim()
            );
            parentNominalSchema = parentTd != null ? parentTd.getSchemaType() : null;
        }
        Map<String, String> parentMeta = parentNominalSchema != null
            ? StvnExemplarValueGenerator.extractLineageMetadata(parentNominalSchema)
            : Map.of();

        if (StvnVocabulary.FACET_KW_MIN_SIZE.equals(facetKw)) {
            if (!StvnPsiLiteralEvaluator.isNegativeZeroInteger(rawArg)) {
                return null;
            }
            BigInteger inheritedMinSize = parseBigIntOrNull(metaEntry, parentMeta.get(StvnVocabulary.FACET_KW_MIN_SIZE));
            if (inheritedMinSize != null && inheritedMinSize.compareTo(BigInteger.ZERO) > 0) {
                return null;
            }
            return new TextRangeReplacementQuickFix(
                file,
                startOffset,
                endOffset,
                "0",
                "Replace negative zero with '0'"
            );
        }

        boolean isLowerBound = StvnVocabulary.FACET_KW_MIN_INCL.equals(facetKw)
            || StvnVocabulary.FACET_KW_MIN_EXCL.equals(facetKw);
        boolean isUpperBound = StvnVocabulary.FACET_KW_MAX_INCL.equals(facetKw)
            || StvnVocabulary.FACET_KW_MAX_EXCL.equals(facetKw);
        if (!isLowerBound && !isUpperBound) {
            return null;
        }

        SchemaType terminalSchema = StvnExemplarValueGenerator.resolveTerminalSchemaType(ownerSchema);
        StvnSchema irSchema = resolveLeafIrSchema(ownerSchema);
        String baseType = extractBaseType(terminalSchema, irSchema);
        if (baseType == null) {
            return null;
        }

        Map<String, String> siblingMeta = new HashMap<>(parentMeta);
        for (MetadataEntry sibling : metaMap.getMetadataEntryList()) {
            if (sibling == metaEntry) {
                continue;
            }
            String sibKw = org.stvnadore.plugin.validation.StvnMetadataOrderInspection.extractFacetKeyword(sibling);
            if (sibKw.isEmpty()) {
                continue;
            }
            if (sibling.getMetadataBareFlag() != null) {
                siblingMeta.put(sibKw, "");
            } else if (sibling.getMetadataValue() != null) {
                siblingMeta.put(sibKw, sibling.getMetadataValue().getText().trim());
            }
        }

        if (StvnVocabulary.TYPE_FLOAT.equals(baseType)) {
            boolean isExact = siblingMeta.containsKey(StvnVocabulary.FACET_KW_EXACT)
                || (irSchema instanceof StvnSchema.FloatSchema fs
                    && fs.representation() == StvnSchema.FloatRepresentation.EXACT_DECIMAL);
            if (isExact && (StvnVocabulary.FACET_KW_MIN_EXCL.equals(facetKw)
                    || StvnVocabulary.FACET_KW_MAX_INCL.equals(facetKw))) {
                return null;
            }
            StvnSchema.FloatRepresentation rep = isExact
                ? StvnSchema.FloatRepresentation.EXACT_DECIMAL
                : ("32".equals(siblingMeta.get(StvnVocabulary.FACET_KW_SIZE))
                    || (irSchema instanceof StvnSchema.FloatSchema fs32
                        && fs32.representation() == StvnSchema.FloatRepresentation.IEEE_32)
                    ? StvnSchema.FloatRepresentation.IEEE_32
                    : StvnSchema.FloatRepresentation.IEEE_64);

            if (!isFloatZeroBoundCompatibleWithSiblings(metaEntry, facetKw, siblingMeta, parentMeta, rep)) {
                return null;
            }
            if (StvnPsiLiteralEvaluator.isNegativeZeroFloat(rawArg)
                    || StvnPsiLiteralEvaluator.isNegativeZeroInteger(rawArg)) {
                String zeroLit = StvnPsiLiteralEvaluator.isNegativeZeroFloat(rawArg)
                    ? computeNormalizedUnsignedZeroFloatLiteral(rawArg, isExact)
                    : "0.0";
                return new TextRangeReplacementQuickFix(
                    file,
                    startOffset,
                    endOffset,
                    zeroLit,
                    "Replace negative zero with '" + zeroLit + "'"
                );
            }
            BigDecimal bd = StvnPsiLiteralEvaluator.parseBigDecimal(rawArg).orElse(null);
            if (StvnPsiLiteralEvaluator.isSubnormalUnderflowToZero(bd, rep)) {
                return new TextRangeReplacementQuickFix(
                    file,
                    startOffset,
                    endOffset,
                    "0.0",
                    "Replace underflowing literal with '0.0'"
                );
            }
            return null;
        }

        if (StvnVocabulary.TYPE_INT.equals(baseType) || StvnVocabulary.TYPE_TIME_EPOCH.equals(baseType)) {
            if (!StvnVocabulary.FACET_KW_MIN_INCL.equals(facetKw)
                    && !StvnVocabulary.FACET_KW_MAX_EXCL.equals(facetKw)) {
                return null;
            }
            if (!StvnPsiLiteralEvaluator.isNegativeZeroInteger(rawArg)) {
                return null;
            }
            boolean isEpoch = StvnVocabulary.TYPE_TIME_EPOCH.equals(baseType);
            boolean unsigned = isEpoch
                ? siblingMeta.containsKey(StvnVocabulary.FACET_KW_SCALE_NS)
                    || (irSchema instanceof StvnSchema.TimeEpochSchema te
                        && te.scale() == StvnSchema.TemporalScale.NS)
                : siblingMeta.containsKey(StvnVocabulary.FACET_KW_UNSIGNED)
                    || (irSchema instanceof StvnSchema.IntSchema is && is.unsigned());
            int sizeBits = isEpoch
                ? (unsigned ? 128 : 64)
                : parseIntOrDefault(
                    metaEntry,
                    siblingMeta.get(StvnVocabulary.FACET_KW_SIZE),
                    StvnVocabulary.DEFAULT_INT_BIT_WIDTH.intValue()
                );
            BigInteger[] physBounds = StvnExemplarValueGenerator.computeEffectiveIntegerBounds(
                unsigned,
                sizeBits,
                null,
                null
            );
            BigInteger inheritedMin = parseValidIntFacetBound(metaEntry, parentMeta.get(StvnVocabulary.FACET_KW_MIN_INCL));
            BigInteger inheritedMaxExcl = parseValidIntFacetBound(metaEntry, parentMeta.get(StvnVocabulary.FACET_KW_MAX_EXCL));
            BigInteger otherMin = parseValidIntFacetBound(metaEntry, siblingMeta.get(StvnVocabulary.FACET_KW_MIN_INCL));
            BigInteger otherMaxExcl = parseValidIntFacetBound(metaEntry, siblingMeta.get(StvnVocabulary.FACET_KW_MAX_EXCL));

            if (StvnVocabulary.FACET_KW_MIN_INCL.equals(facetKw)) {
                if (BigInteger.ZERO.compareTo(physBounds[0]) < 0
                        || BigInteger.ZERO.compareTo(physBounds[1]) > 0
                        || (inheritedMin != null && BigInteger.ZERO.compareTo(inheritedMin) < 0)
                        || (otherMaxExcl != null && BigInteger.ZERO.compareTo(otherMaxExcl) >= 0)) {
                    return null;
                }
            } else {
                BigInteger effectiveMin = physBounds[0];
                if (otherMin != null && otherMin.compareTo(effectiveMin) > 0) {
                    effectiveMin = otherMin;
                }
                BigInteger physMaxExcl = physBounds[1].add(BigInteger.ONE);
                if (effectiveMin.compareTo(BigInteger.ZERO) >= 0
                        || BigInteger.ZERO.compareTo(physMaxExcl) > 0
                        || (inheritedMaxExcl != null && BigInteger.ZERO.compareTo(inheritedMaxExcl) > 0)) {
                    return null;
                }
            }
            return new TextRangeReplacementQuickFix(
                file,
                startOffset,
                endOffset,
                "0",
                "Replace negative zero with '0'"
            );
        }
        return null;
    }

    private static @Nullable BigInteger parseValidIntFacetBound(PsiElement context, @Nullable String raw) {
        if (raw == null || raw.isBlank() || StvnPsiLiteralEvaluator.isNegativeZeroIntegerOrConst(context, raw)) {
            return null;
        }
        return parseBigIntOrNull(context, raw);
    }

    private static @Nullable BigDecimal parseValidFloatFacetBound(
        PsiElement context,
        @Nullable String raw,
        StvnSchema.FloatRepresentation rep
    ) {
        if (raw == null
                || raw.isBlank()
                || StvnPsiLiteralEvaluator.isInvalidZeroOrUnderflowFloatOrConst(context, raw, rep)) {
            return null;
        }
        return parseBigDecimalOrNull(context, raw);
    }

    private static boolean isFloatZeroBoundCompatibleWithSiblings(
        PsiElement context,
        String facetKw,
        Map<String, String> siblingMeta,
        Map<String, String> parentMeta,
        StvnSchema.FloatRepresentation rep
    ) {
        BigDecimal parentMinIncl = parseValidFloatFacetBound(context, parentMeta.get(StvnVocabulary.FACET_KW_MIN_INCL), rep);
        BigDecimal parentMinExcl = parseValidFloatFacetBound(context, parentMeta.get(StvnVocabulary.FACET_KW_MIN_EXCL), rep);
        BigDecimal parentMaxIncl = parseValidFloatFacetBound(context, parentMeta.get(StvnVocabulary.FACET_KW_MAX_INCL), rep);
        BigDecimal parentMaxExcl = parseValidFloatFacetBound(context, parentMeta.get(StvnVocabulary.FACET_KW_MAX_EXCL), rep);

        BigDecimal otherMinIncl = parseValidFloatFacetBound(context, siblingMeta.get(StvnVocabulary.FACET_KW_MIN_INCL), rep);
        BigDecimal otherMinExcl = parseValidFloatFacetBound(context, siblingMeta.get(StvnVocabulary.FACET_KW_MIN_EXCL), rep);
        BigDecimal otherMaxIncl = parseValidFloatFacetBound(context, siblingMeta.get(StvnVocabulary.FACET_KW_MAX_INCL), rep);
        BigDecimal otherMaxExcl = parseValidFloatFacetBound(context, siblingMeta.get(StvnVocabulary.FACET_KW_MAX_EXCL), rep);

        boolean selfLower = StvnVocabulary.FACET_KW_MIN_INCL.equals(facetKw)
            || StvnVocabulary.FACET_KW_MIN_EXCL.equals(facetKw);
        boolean selfExcl = StvnVocabulary.FACET_KW_MIN_EXCL.equals(facetKw)
            || StvnVocabulary.FACET_KW_MAX_EXCL.equals(facetKw);

        if (selfLower) {
            if (parentMinIncl != null && BigDecimal.ZERO.compareTo(parentMinIncl) < 0) {
                return false;
            }
            if (parentMinExcl != null
                    && (selfExcl
                        ? BigDecimal.ZERO.compareTo(parentMinExcl) < 0
                        : BigDecimal.ZERO.compareTo(parentMinExcl) <= 0)) {
                return false;
            }
            if (otherMaxIncl != null
                    && (selfExcl
                        ? BigDecimal.ZERO.compareTo(otherMaxIncl) >= 0
                        : BigDecimal.ZERO.compareTo(otherMaxIncl) > 0)) {
                return false;
            }
            if (otherMaxExcl != null && BigDecimal.ZERO.compareTo(otherMaxExcl) >= 0) {
                return false;
            }
        } else {
            if (parentMaxIncl != null && BigDecimal.ZERO.compareTo(parentMaxIncl) > 0) {
                return false;
            }
            if (parentMaxExcl != null
                    && (selfExcl
                        ? BigDecimal.ZERO.compareTo(parentMaxExcl) > 0
                        : BigDecimal.ZERO.compareTo(parentMaxExcl) >= 0)) {
                return false;
            }
            if (otherMinIncl != null
                    && (selfExcl
                        ? BigDecimal.ZERO.compareTo(otherMinIncl) <= 0
                        : BigDecimal.ZERO.compareTo(otherMinIncl) < 0)) {
                return false;
            }
            if (otherMinExcl != null && BigDecimal.ZERO.compareTo(otherMinExcl) <= 0) {
                return false;
            }
        }
        return true;
    }

    private static ContainerTargetPair unwrapEmptyContainerTargetSchema(
        CollectionValue collVal,
        SchemaType rawSchema,
        @Nullable StvnSchema irSchema
    ) {
        SchemaType curPsi = rawSchema;
        StvnSchema curIr = irSchema;
        Set<PsiElement> visited = new HashSet<>();
        while (curPsi != null && visited.add(curPsi)) {
            SchemaType terminal = StvnExemplarValueGenerator.resolveTerminalSchemaType(curPsi);
            var ctor = terminal.getSchemaConstructor();
            SumType sum = ctor != null ? ctor.getSumType() : null;
            if (sum == null) {
                break;
            }
            List<SchemaType> branches = PsiTreeUtil.getChildrenOfTypeAsList(sum, SchemaType.class);
            String sumText = sum.getText().trim();
            if (sumText.startsWith(StvnVocabulary.TYPE_OPTION) && !branches.isEmpty()) {
                curPsi = branches.get(0);
                curIr = curIr instanceof StvnSchema.OptionSchema opt
                    ? unwrapPoison(opt.valueSchema())
                    : resolveLeafIrSchema(curPsi);
            } else if (sumText.startsWith(StvnVocabulary.TYPE_EITHER) && branches.size() >= 2) {
                curPsi = branches.get(1);
                curIr = curIr instanceof StvnSchema.EitherSchema eith
                    ? unwrapPoison(eith.rightSchema())
                    : resolveLeafIrSchema(curPsi);
            } else if (sumText.startsWith(StvnVocabulary.TYPE_UNION) && !branches.isEmpty()) {
                SchemaType matchedPsi = null;
                StvnSchema matchedIr = null;
                int matchCount = 0;
                for (int i = 0; i < branches.size(); i++) {
                    SchemaType bPsi = branches.get(i);
                    StvnSchema bIr = (curIr instanceof StvnSchema.UnionSchema un && i < un.branchSchemas().size())
                        ? unwrapPoison(un.branchSchemas().get(i))
                        : resolveLeafIrSchema(bPsi);
                    if (matchesCollectionValueKind(collVal, bPsi, bIr)) {
                        matchedPsi = bPsi;
                        matchedIr = bIr;
                        matchCount++;
                    }
                }
                if (matchCount == 1 && matchedPsi != null) {
                    curPsi = matchedPsi;
                    curIr = matchedIr;
                } else {
                    break;
                }
            } else {
                break;
            }
        }
        return new ContainerTargetPair(curPsi, curIr);
    }

    private static @Nullable StvnSchema unwrapPoison(@Nullable StvnSchema s) {
        StvnSchema cur = s;
        while (cur instanceof StvnSchema.PoisonedSchema p) {
            cur = p.bestEffortFallback().orElse(null);
        }
        return cur;
    }

    private static boolean matchesCollectionValueKind(
        CollectionValue collVal,
        SchemaType branchPsi,
        @Nullable StvnSchema branchIr
    ) {
        if (collVal.getTupleLiteral() != null) {
            if (branchIr instanceof StvnSchema.TupleSchema) {
                return true;
            }
            SchemaType term = StvnExemplarValueGenerator.resolveTerminalSchemaType(branchPsi);
            return term.getSchemaConstructor() != null && term.getSchemaConstructor().getProductType() != null;
        }
        if (collVal.getMapLiteral() != null) {
            if (branchIr instanceof StvnSchema.MapSchema) {
                return true;
            }
            SchemaType term = StvnExemplarValueGenerator.resolveTerminalSchemaType(branchPsi);
            return term.getSchemaConstructor() != null
                && term.getSchemaConstructor().getCollectionType() != null
                && term.getSchemaConstructor().getCollectionType().getText().trim().startsWith(StvnVocabulary.TYPE_MAP);
        }
        if (collVal.getListLiteral() != null) {
            if (branchIr instanceof StvnSchema.SeqSchema || branchIr instanceof StvnSchema.SetSchema) {
                return true;
            }
            SchemaType term = StvnExemplarValueGenerator.resolveTerminalSchemaType(branchPsi);
            if (term.getSchemaConstructor() != null && term.getSchemaConstructor().getCollectionType() != null) {
                String t = term.getSchemaConstructor().getCollectionType().getText().trim();
                return t.startsWith(StvnVocabulary.TYPE_SEQ) || t.startsWith(StvnVocabulary.TYPE_SET);
            }
        }
        return false;
    }

    private static boolean isContainerMinSizeUnderflowMessage(String rawMessage) {
        int sizeIdx = rawMessage.indexOf("Size ");
        int outsideIdx = rawMessage.indexOf(" outside allowable range [");
        if (sizeIdx < 0 || outsideIdx <= sizeIdx + 5) {
            return false;
        }
        String actualStr = rawMessage.substring(sizeIdx + 5, outsideIdx).trim();
        int rangeStart = outsideIdx + " outside allowable range [".length();
        int commaIdx = rawMessage.indexOf(',', rangeStart);
        if (commaIdx <= rangeStart) {
            return false;
        }
        String minStr = rawMessage.substring(rangeStart, commaIdx).trim();
        BigInteger actual = StvnPsiLiteralEvaluator.parseBigInteger(actualStr).orElse(null);
        BigInteger min = StvnPsiLiteralEvaluator.parseBigInteger(minStr).orElse(null);
        return actual != null && min != null && actual.compareTo(min) < 0;
    }

    private static @Nullable String extractBaseType(SchemaType terminalSchema, @Nullable StvnSchema irSchema) {
        if (irSchema instanceof StvnSchema.DateTimeSchema) {
            return StvnVocabulary.TYPE_DATE_TIME;
        }
        if (irSchema instanceof StvnSchema.TimeEpochSchema) {
            return StvnVocabulary.TYPE_TIME_EPOCH;
        }
        if (irSchema instanceof StvnSchema.IntSchema) {
            return StvnVocabulary.TYPE_INT;
        }
        if (irSchema instanceof StvnSchema.FloatSchema) {
            return StvnVocabulary.TYPE_FLOAT;
        }
        if (irSchema instanceof StvnSchema.StringSchema) {
            return StvnVocabulary.TYPE_STRING;
        }
        if (irSchema instanceof StvnSchema.BooleanSchema) {
            return StvnVocabulary.TYPE_BOOLEAN;
        }
        if (irSchema instanceof StvnSchema.EnumSchema || irSchema instanceof StvnSchema.EnumSubsetSchema) {
            return StvnVocabulary.TYPE_ENUM;
        }
        var ctor = terminalSchema.getSchemaConstructor();
        if (ctor != null) {
            if (ctor.getAtomicType() != null) {
                return ctor.getAtomicType().getText().trim();
            }
            if (ctor.getSumType() != null) {
                var sum = ctor.getSumType();
                if (sum.getEnumDef() != null || sum.getText().trim().startsWith(StvnVocabulary.TYPE_ENUM)) {
                    return StvnVocabulary.TYPE_ENUM;
                }
            }
        }
        return null;
    }

    private static DateTimeMode resolveDateTimeMode(Map<String, String> meta, @Nullable StvnSchema irSchema) {
        if (meta.containsKey(StvnVocabulary.FACET_KW_ZONED)) {
            return DateTimeMode.ZONED;
        }
        if (meta.containsKey(StvnVocabulary.FACET_KW_AUDITED)) {
            return DateTimeMode.AUDITED;
        }
        if (meta.containsKey(StvnVocabulary.FACET_KW_OFFSET)) {
            return DateTimeMode.OFFSET;
        }
        if (irSchema instanceof StvnSchema.DateTimeSchema dt) {
            return dt.mode();
        }
        return DateTimeMode.OFFSET;
    }

    private static TemporalScale resolveEpochScale(Map<String, String> meta, @Nullable StvnSchema irSchema) {
        if (meta.containsKey(StvnVocabulary.FACET_KW_SCALE_S)) {
            return TemporalScale.S;
        }
        if (meta.containsKey(StvnVocabulary.FACET_KW_SCALE_US)) {
            return TemporalScale.US;
        }
        if (meta.containsKey(StvnVocabulary.FACET_KW_SCALE_NS)) {
            return TemporalScale.NS;
        }
        if (meta.containsKey(StvnVocabulary.FACET_KW_SCALE_MS)) {
            return TemporalScale.MS;
        }
        if (irSchema instanceof StvnSchema.TimeEpochSchema ep) {
            return ep.scale();
        }
        return TemporalScale.MS;
    }

    /**
     * Converts a raw STVN string or integer literal into a valid {@code :DateTime} literal for the
     * target {@link DateTimeMode}, preserving the authored instant and timezone when possible.
     *
     * @param rawValueText the raw literal text
     * @param targetMode   the target {@link DateTimeMode}
     * @param clock        the fallback clock
     * @return the converted quoted STVN {@code :DateTime} literal, or {@code null} if unparseable
     */
    public static @Nullable String tryConvertDateTimeLiteral(
        String rawValueText,
        DateTimeMode targetMode,
        Clock clock
    ) {
        String unquoted = stripQuotesOrFences(rawValueText);
        if (unquoted == null) {
            OptionalEpochInstant epochInst = tryParseIntegerAsInstant(rawValueText);
            if (epochInst != null) {
                return formatInstantForDateTimeMode(
                    epochInst.instant(),
                    targetMode,
                    StvnExemplarValueGenerator.resolveExemplarZoneId(clock.getZone())
                );
            }
            return null;
        }

        Matcher matcher = TEMPORAL_COMPONENTS_PATTERN.matcher(unquoted.trim());
        if (!matcher.matches()) {
            return null;
        }

        String localPart = normalizeLocalTimeSeconds(matcher.group(1));
        String offsetPart = matcher.group(2);
        String zonePart = matcher.group(3);

        LocalDateTime ldt;
        try {
            ldt = LocalDateTime.parse(localPart, DateTimeFormatter.ISO_LOCAL_DATE_TIME);
        } catch (Exception e) {
            return null;
        }

        ZoneId parsedZone = null;
        if (zonePart != null && !zonePart.isBlank()) {
            try {
                ZoneId candidate = ZoneId.of(zonePart.trim());
                if (!(candidate instanceof ZoneOffset)
                        && !candidate.getId().startsWith("+")
                        && !candidate.getId().startsWith("-")) {
                    parsedZone = candidate;
                }
            } catch (Exception ignored) {
                return null;
            }
        }

        ZoneOffset parsedOffset = null;
        if (offsetPart != null && !offsetPart.isBlank()) {
            try {
                String trimmedOffset = offsetPart.trim();
                parsedOffset = trimmedOffset.equalsIgnoreCase("Z")
                    ? ZoneOffset.UTC
                    : ZoneOffset.of(trimmedOffset);
            } catch (Exception ignored) {
                return null;
            }
        }

        ZoneId fallbackZone = StvnExemplarValueGenerator.resolveExemplarZoneId(clock.getZone());

        String candidate = switch (targetMode) {
            case OFFSET -> {
                if (parsedZone != null) {
                    ZonedDateTime zdt = ZonedDateTime.ofLocal(ldt, parsedZone, parsedOffset);
                    String resolvedLocal = zdt.toLocalDateTime().equals(ldt)
                        ? localPart
                        : formatShiftedLocalPreservingFraction(zdt.toLocalDateTime(), localPart);
                    yield "\"" + resolvedLocal + formatOffsetForMode(zdt.getOffset()) + "\"";
                }
                if (parsedOffset != null) {
                    yield "\"" + localPart + formatOffsetForMode(parsedOffset) + "\"";
                }
                ZonedDateTime zdt = ldt.atZone(fallbackZone);
                yield "\"" + localPart + formatOffsetForMode(zdt.getOffset()) + "\"";
            }
            case ZONED -> {
                if (parsedZone != null) {
                    ZonedDateTime zdt = ZonedDateTime.ofLocal(ldt, parsedZone, parsedOffset);
                    String resolvedLocal = zdt.toLocalDateTime().equals(ldt)
                        ? localPart
                        : formatShiftedLocalPreservingFraction(zdt.toLocalDateTime(), localPart);
                    yield "\"" + resolvedLocal + "[" + parsedZone.getId() + "]\"";
                }
                if (parsedOffset != null) {
                    if (parsedOffset.getTotalSeconds() == 0) {
                        yield "\"" + localPart + "[UTC]\"";
                    }
                    if (fallbackZone.getRules().getValidOffsets(ldt).contains(parsedOffset)) {
                        yield "\"" + localPart + "[" + fallbackZone.getId() + "]\"";
                    }
                    ZonedDateTime converted = OffsetDateTime.of(ldt, parsedOffset).atZoneSameInstant(fallbackZone);
                    yield "\"" + formatShiftedLocalPreservingFraction(converted.toLocalDateTime(), localPart)
                        + "[" + fallbackZone.getId() + "]\"";
                }
                ZonedDateTime zdt = ldt.atZone(fallbackZone);
                String resolvedLocal = zdt.toLocalDateTime().equals(ldt)
                    ? localPart
                    : formatShiftedLocalPreservingFraction(zdt.toLocalDateTime(), localPart);
                yield "\"" + resolvedLocal + "[" + fallbackZone.getId() + "]\"";
            }
            case AUDITED -> {
                if (parsedZone != null) {
                    ZonedDateTime zdt = ZonedDateTime.ofLocal(ldt, parsedZone, parsedOffset);
                    String resolvedLocal = zdt.toLocalDateTime().equals(ldt)
                        ? localPart
                        : formatShiftedLocalPreservingFraction(zdt.toLocalDateTime(), localPart);
                    yield "\""
                        + resolvedLocal
                        + formatOffsetForMode(zdt.getOffset())
                        + "["
                        + parsedZone.getId()
                        + "]\"";
                }
                if (parsedOffset != null) {
                    if (parsedOffset.getTotalSeconds() == 0) {
                        yield "\"" + localPart + "Z[UTC]\"";
                    }
                    if (fallbackZone.getRules().getValidOffsets(ldt).contains(parsedOffset)) {
                        yield "\""
                            + localPart
                            + formatOffsetForMode(parsedOffset)
                            + "["
                            + fallbackZone.getId()
                            + "]\"";
                    }
                    ZonedDateTime converted = OffsetDateTime.of(ldt, parsedOffset).atZoneSameInstant(fallbackZone);
                    yield "\""
                        + formatShiftedLocalPreservingFraction(converted.toLocalDateTime(), localPart)
                        + formatOffsetForMode(converted.getOffset())
                        + "["
                        + fallbackZone.getId()
                        + "]\"";
                }
                ZonedDateTime zdt = ldt.atZone(fallbackZone);
                String resolvedLocal = zdt.toLocalDateTime().equals(ldt)
                    ? localPart
                    : formatShiftedLocalPreservingFraction(zdt.toLocalDateTime(), localPart);
                yield "\""
                    + resolvedLocal
                    + formatOffsetForMode(zdt.getOffset())
                    + "["
                    + fallbackZone.getId()
                    + "]\"";
            }
        };
        return isValidCanonicalDateTimeLiteral(candidate, targetMode) ? candidate : null;
    }

    private static void addDateTimeClampFixesIfOutOfBounds(
        List<PayloadValueQuickFix> fixes,
        Value value,
        String rawValueText,
        DateTimeMode mode,
        @Nullable String minIncl,
        @Nullable String maxExcl,
        Clock clock
    ) {
        if (minIncl == null && maxExcl == null) {
            return;
        }
        String unquotedAuthored = stripQuotesOrFences(rawValueText);
        if (unquotedAuthored == null || unquotedAuthored.isBlank()) {
            return;
        }
        ZoneId fallbackZone = StvnExemplarValueGenerator.resolveExemplarZoneId(clock.getZone());
        Instant authoredInstant = parseAnyIsoTimestampToInstant(unquotedAuthored.trim(), fallbackZone);
        if (authoredInstant == null) {
            return;
        }
        String cleanMin = stripQuotesOrFences(minIncl) != null ? stripQuotesOrFences(minIncl) : minIncl;
        String cleanMax = stripQuotesOrFences(maxExcl) != null ? stripQuotesOrFences(maxExcl) : maxExcl;
        Instant minInstant = cleanMin != null ? parseAnyIsoTimestampToInstant(cleanMin.trim(), fallbackZone) : null;
        Instant maxExclInstant = cleanMax != null ? parseAnyIsoTimestampToInstant(cleanMax.trim(), fallbackZone) : null;

        boolean belowMin = minInstant != null && authoredInstant.isBefore(minInstant);
        boolean aboveOrAtMax = maxExclInstant != null && !authoredInstant.isBefore(maxExclInstant);
        if (!belowMin && !aboveOrAtMax) {
            return;
        }

        Instant maxInclInstant = null;
        if (maxExclInstant != null) {
            if (cleanMax != null && cleanMax.contains(".")) {
                maxInclInstant = maxExclInstant.minusMillis(1);
            } else {
                maxInclInstant = maxExclInstant.minusSeconds(1);
            }
            if (minInstant != null && maxInclInstant.isBefore(minInstant)) {
                maxInclInstant = minInstant;
            }
        }

        String minBoundedLit = minInstant != null
            ? formatDateTimeBoundForMode(cleanMin, minInstant, mode, clock, true)
            : null;
        if (minBoundedLit != null && !isDateTimeLiteralWithinBounds(minBoundedLit, mode, minIncl, maxExcl, clock)) {
            minBoundedLit = null;
        }
        String maxBoundedLit = maxInclInstant != null
            ? formatDateTimeBoundForMode(cleanMax, maxInclInstant, mode, clock, false)
            : null;
        if (maxBoundedLit != null && !isDateTimeLiteralWithinBounds(maxBoundedLit, mode, minIncl, maxExcl, clock)) {
            maxBoundedLit = null;
        }

        if (minInstant != null && maxInclInstant != null && minBoundedLit != null && maxBoundedLit != null) {
            long distToMin = Math.abs(Duration.between(authoredInstant, minInstant).toMillis());
            long distToMax = Math.abs(Duration.between(authoredInstant, maxInclInstant).toMillis());
            if (distToMin <= distToMax) {
                fixes.add(
                    new PayloadValueQuickFix(
                        value,
                        "Clamp value to minimum bound '" + minBoundedLit + "'",
                        "STVN Scalar Bound Clamping",
                        minBoundedLit,
                        null,
                        PriorityAction.Priority.TOP
                    )
                );
                if (!maxBoundedLit.equals(minBoundedLit)) {
                    fixes.add(
                        new PayloadValueQuickFix(
                            value,
                            "Clamp value to maximum bound '" + maxBoundedLit + "'",
                            "STVN Scalar Bound Clamping",
                            maxBoundedLit,
                            null,
                            PriorityAction.Priority.HIGH
                        )
                    );
                }
            } else {
                fixes.add(
                    new PayloadValueQuickFix(
                        value,
                        "Clamp value to maximum bound '" + maxBoundedLit + "'",
                        "STVN Scalar Bound Clamping",
                        maxBoundedLit,
                        null,
                        PriorityAction.Priority.TOP
                    )
                );
                if (!minBoundedLit.equals(maxBoundedLit)) {
                    fixes.add(
                        new PayloadValueQuickFix(
                            value,
                            "Clamp value to minimum bound '" + minBoundedLit + "'",
                            "STVN Scalar Bound Clamping",
                            minBoundedLit,
                            null,
                            PriorityAction.Priority.HIGH
                        )
                    );
                }
            }
        } else if (minBoundedLit != null) {
            fixes.add(
                new PayloadValueQuickFix(
                    value,
                    "Clamp value to minimum bound '" + minBoundedLit + "'",
                    "STVN Scalar Bound Clamping",
                    minBoundedLit,
                    null,
                    PriorityAction.Priority.TOP
                )
            );
        } else if (maxBoundedLit != null) {
            fixes.add(
                new PayloadValueQuickFix(
                    value,
                    "Clamp value to maximum bound '" + maxBoundedLit + "'",
                    "STVN Scalar Bound Clamping",
                    maxBoundedLit,
                    null,
                    PriorityAction.Priority.TOP
                )
            );
        }
    }

    private static String formatDateTimeBoundForMode(
        @Nullable String rawCleanBound,
        Instant targetInstant,
        DateTimeMode mode,
        Clock clock,
        boolean exactMatchToBound
    ) {
        if (exactMatchToBound && rawCleanBound != null) {
            String converted = tryConvertDateTimeLiteral("\"" + rawCleanBound.trim() + "\"", mode, clock);
            if (converted != null) {
                return converted;
            }
        }
        Instant truncated = targetInstant.getNano() == 0
            ? targetInstant.truncatedTo(ChronoUnit.SECONDS)
            : targetInstant;
        ZoneId targetZone = resolveBoundZoneId(
            rawCleanBound,
            mode,
            StvnExemplarValueGenerator.resolveExemplarZoneId(clock.getZone())
        );
        return formatInstantForDateTimeMode(truncated, mode, targetZone);
    }

    private static ZoneId resolveBoundZoneId(
        @Nullable String rawCleanBound,
        DateTimeMode mode,
        ZoneId fallbackZone
    ) {
        if (rawCleanBound != null && !rawCleanBound.isBlank()) {
            Matcher matcher = TEMPORAL_COMPONENTS_PATTERN.matcher(rawCleanBound.trim());
            if (matcher.matches()) {
                String offsetPart = matcher.group(2);
                String zonePart = matcher.group(3);
                if (zonePart != null && !zonePart.isBlank()) {
                    try {
                        return ZoneId.of(zonePart.trim());
                    } catch (Exception ignored) {
                    }
                }
                if (mode == DateTimeMode.OFFSET && offsetPart != null && !offsetPart.isBlank()) {
                    try {
                        return ZoneOffset.of(offsetPart.trim());
                    } catch (Exception ignored) {
                    }
                }
            }
        }
        return fallbackZone;
    }

    /**
     * Attempts to parse an ISO-8601 string literal and convert it into integer ticks in the given
     * {@link TemporalScale}.
     *
     * @param rawValueText the raw literal text
     * @param scale        the target {@link TemporalScale}
     * @param clock        the fallback clock
     * @return the integer tick string, or {@code null} if not a valid timestamp string
     */
    public static @Nullable String tryConvertIsoStringToEpochTicks(
        String rawValueText,
        TemporalScale scale,
        Clock clock
    ) {
        String unquoted = stripQuotesOrFences(rawValueText);
        if (unquoted == null || unquoted.isBlank()) {
            return null;
        }
        Instant instant = parseAnyIsoTimestampToInstant(
            unquoted.trim(),
            StvnExemplarValueGenerator.resolveExemplarZoneId(clock.getZone())
        );
        if (instant == null) {
            return null;
        }
        return StvnExemplarValueGenerator.instantToEpochTicks(instant, scale).toString();
    }

    private static boolean addTimeEpochRescaleFixIfApplicable(
        List<PayloadValueQuickFix> fixes,
        Value value,
        String rawValueText,
        String scaleFlag,
        boolean unsigned,
        int sizeBits,
        @Nullable BigInteger minIncl,
        @Nullable BigInteger maxExcl
    ) {
        BigInteger actual = StvnPsiLiteralEvaluator.resolveBigIntegerOrConst(value, rawValueText).orElse(null);
        if (actual == null || actual.equals(BigInteger.ZERO)) {
            return false;
        }
        String digits = (rawValueText.startsWith("-") ? rawValueText.substring(1) : rawValueText).replace("_", "");
        String detectedScale = StvnTimeEpochFormatter.detectScaleBand(digits.length());
        if (detectedScale == null || detectedScale.equals(scaleFlag)) {
            return false;
        }
        int declaredOrder = StvnSuspiciousEpochMagnitudeInspection.scaleToOrder(scaleFlag);
        int detectedOrder = StvnSuspiciousEpochMagnitudeInspection.scaleToOrder(detectedScale);
        int diff = detectedOrder - declaredOrder;
        if (Math.abs(diff) < 3) {
            return false;
        }
        BigInteger factor = BigInteger.TEN.pow(Math.abs(diff));
        BigInteger rescaled = diff > 0 ? actual.divide(factor) : actual.multiply(factor);

        BigInteger[] bounds = StvnExemplarValueGenerator.computeEffectiveIntegerBounds(
            unsigned,
            sizeBits,
            minIncl,
            maxExcl
        );
        if (rescaled.compareTo(bounds[0]) >= 0 && rescaled.compareTo(bounds[1]) <= 0) {
            String rescaledStr = rescaled.toString();
            fixes.add(
                new PayloadValueQuickFix(
                    value,
                    "Rescale literal to '" + rescaledStr + "' (match declared '" + scaleFlag + "' scale)",
                    "STVN Temporal Epoch Rescaling",
                    rescaledStr,
                    null,
                    PriorityAction.Priority.TOP
                )
            );
            return true;
        }
        return false;
    }

    private static Set<String> addIntegerClampFixIfOutOfBounds(
        List<PayloadValueQuickFix> fixes,
        Value value,
        String rawValueText,
        boolean unsigned,
        int sizeBits,
        @Nullable BigInteger minIncl,
        @Nullable BigInteger maxExcl,
        PriorityAction.Priority primaryPriority,
        PriorityAction.Priority secondaryPriority
    ) {
        BigInteger actual = StvnPsiLiteralEvaluator.resolveBigIntegerOrConst(value, rawValueText).orElse(null);
        if (actual == null) {
            return Set.of();
        }
        BigInteger[] bounds = StvnExemplarValueGenerator.computeEffectiveIntegerBounds(
            unsigned,
            sizeBits,
            minIncl,
            maxExcl
        );
        BigInteger effMin = bounds[0];
        BigInteger effMaxIncl = bounds[1];

        if (effMin.compareTo(effMaxIncl) > 0
                || (actual.compareTo(effMin) >= 0 && actual.compareTo(effMaxIncl) <= 0)) {
            return Set.of();
        }

        Set<String> offered = new LinkedHashSet<>(2);
        BigInteger distToMin = actual.subtract(effMin).abs();
        BigInteger distToMax = actual.subtract(effMaxIncl).abs();
        String minStr = effMin.toString();
        String maxStr = effMaxIncl.toString();

        if (distToMin.compareTo(distToMax) <= 0) {
            fixes.add(
                new PayloadValueQuickFix(
                    value,
                    "Clamp value to minimum bound '" + minStr + "'",
                    "STVN Scalar Bound Clamping",
                    minStr,
                    null,
                    primaryPriority
                )
            );
            offered.add(minStr);
            if (!effMaxIncl.equals(effMin)) {
                fixes.add(
                    new PayloadValueQuickFix(
                        value,
                        "Clamp value to maximum bound '" + maxStr + "'",
                        "STVN Scalar Bound Clamping",
                        maxStr,
                        null,
                        secondaryPriority
                    )
                );
                offered.add(maxStr);
            }
        } else {
            fixes.add(
                new PayloadValueQuickFix(
                    value,
                    "Clamp value to maximum bound '" + maxStr + "'",
                    "STVN Scalar Bound Clamping",
                    maxStr,
                    null,
                    primaryPriority
                )
            );
            offered.add(maxStr);
            if (!effMin.equals(effMaxIncl)) {
                fixes.add(
                    new PayloadValueQuickFix(
                        value,
                        "Clamp value to minimum bound '" + minStr + "'",
                        "STVN Scalar Bound Clamping",
                        minStr,
                        null,
                        secondaryPriority
                    )
                );
                offered.add(minStr);
            }
        }
        return offered;
    }

    private record FloatConstraintProfile(
        StvnSchema.FloatRepresentation representation,
        int exactMaxDigits,
        @Nullable BigDecimal lowerBound,
        boolean lowerExclusive,
        @Nullable BigDecimal upperBound,
        boolean upperExclusive
    ) {}

    private record EffectiveFloatClampEndpoints(
        @Nullable BigDecimal minValue,
        @Nullable String minLiteral,
        @Nullable BigDecimal maxValue,
        @Nullable String maxLiteral
    ) {}

    private static FloatConstraintProfile resolveFloatConstraintProfile(
        PsiElement context,
        Map<String, String> meta,
        @Nullable StvnSchema irSchema,
        String message
    ) {
        StvnSchema.FloatRepresentation rep = StvnSchema.FloatRepresentation.IEEE_64;
        int exactMaxDigits = -1;
        BigDecimal lowerBound = null;
        boolean lowerExclusive = false;
        BigDecimal upperBound = null;
        boolean upperExclusive = false;

        if (meta.containsKey(StvnVocabulary.FACET_KW_EXACT)) {
            rep = StvnSchema.FloatRepresentation.EXACT_DECIMAL;
            exactMaxDigits = parseIntOrDefault(
                context,
                meta.get(StvnVocabulary.FACET_KW_MAX_SIZE),
                StvnVocabulary.DEFAULT_MAX_SIZE.intValue()
            );
        } else if ("32".equals(meta.get(StvnVocabulary.FACET_KW_SIZE))) {
            rep = StvnSchema.FloatRepresentation.IEEE_32;
        }

        BigDecimal psiMinIncl = parseBigDecimalOrNull(context, meta.get(StvnVocabulary.FACET_KW_MIN_INCL));
        BigDecimal psiMinExcl = parseBigDecimalOrNull(context, meta.get(StvnVocabulary.FACET_KW_MIN_EXCL));
        BigDecimal psiMaxIncl = parseBigDecimalOrNull(context, meta.get(StvnVocabulary.FACET_KW_MAX_INCL));
        BigDecimal psiMaxExcl = parseBigDecimalOrNull(context, meta.get(StvnVocabulary.FACET_KW_MAX_EXCL));
        if (psiMinIncl != null) {
            lowerBound = psiMinIncl;
            lowerExclusive = false;
        } else if (psiMinExcl != null) {
            lowerBound = psiMinExcl;
            lowerExclusive = true;
        }
        if (psiMaxIncl != null) {
            upperBound = psiMaxIncl;
            upperExclusive = false;
        } else if (psiMaxExcl != null) {
            upperBound = psiMaxExcl;
            upperExclusive = true;
        }

        if (irSchema instanceof StvnSchema.FloatSchema fs) {
            rep = fs.representation();
            if (rep == StvnSchema.FloatRepresentation.EXACT_DECIMAL) {
                exactMaxDigits = fs.exactMaxDigits().intValue();
            }
            if (fs.lowerBound().isPresent()) {
                var lb = fs.lowerBound().get();
                BigDecimal irLower = lb.value();
                boolean irLowerExcl = lb.kind() == StvnSchema.BoundKind.EXCLUSIVE;
                BigDecimal psiLower = irLowerExcl ? psiMinExcl : psiMinIncl;
                if (psiLower == null && lowerBound != null && lowerBound.compareTo(irLower) == 0) {
                    psiLower = lowerBound;
                }
                lowerBound = (psiLower != null && psiLower.compareTo(irLower) == 0 && psiLower.scale() > irLower.scale())
                    ? psiLower
                    : irLower;
                lowerExclusive = irLowerExcl;
            }
            if (fs.upperBound().isPresent()) {
                var ub = fs.upperBound().get();
                BigDecimal irUpper = ub.value();
                boolean irUpperExcl = ub.kind() == StvnSchema.BoundKind.EXCLUSIVE;
                BigDecimal psiUpper = irUpperExcl ? psiMaxExcl : psiMaxIncl;
                if (psiUpper == null && upperBound != null && upperBound.compareTo(irUpper) == 0) {
                    psiUpper = upperBound;
                }
                upperBound = (psiUpper != null && psiUpper.compareTo(irUpper) == 0 && psiUpper.scale() > irUpper.scale())
                    ? psiUpper
                    : irUpper;
                upperExclusive = irUpperExcl;
            }
        }

        Matcher sigMatcher = SIGNIFICANT_DIGITS_MAX_PATTERN.matcher(message);
        if (sigMatcher.find()) {
            int parsedDigits = parseIntOrDefault(context, sigMatcher.group(1), -1);
            if (parsedDigits > 0) {
                rep = StvnSchema.FloatRepresentation.EXACT_DECIMAL;
                exactMaxDigits = parsedDigits;
            }
        }
        return new FloatConstraintProfile(rep, exactMaxDigits, lowerBound, lowerExclusive, upperBound, upperExclusive);
    }

    private static @Nullable BigDecimal parseBigDecimalOrNull(PsiElement context, @Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return StvnPsiLiteralEvaluator.resolveBigDecimalOrConst(context, raw.trim()).orElse(null);
    }

    /**
     * Evaluates whether a formatted floating-point literal satisfies all active representation,
     * significant-digit precision, IEEE-754 finiteness, binary boundary rounding, and interval
     * bound constraints on {@code targetSchema}.
     *
     * @param context          PSI context element
     * @param targetSchema     governing {@link SchemaType}
     * @param candidateLiteral formatted floating-point literal text
     * @return {@code true} when {@code candidateLiteral} satisfies the full `:Float` schema contract
     */
    public static boolean isValidFloatLiteralForSchema(
        PsiElement context,
        SchemaType targetSchema,
        String candidateLiteral
    ) {
        Map<String, String> meta = StvnExemplarValueGenerator.extractLineageMetadata(targetSchema);
        StvnSchema irSchema = StvnTypeResolver.resolveIrSchema(targetSchema);
        FloatConstraintProfile profile = resolveFloatConstraintProfile(context, meta, irSchema, "");
        return isValidFloatCandidateLiteral(candidateLiteral, profile);
    }

    /**
     * Synthesizes a valid floating-point exemplar literal satisfying representation, precision,
     * and interval bounds.
     *
     * @param representation   active floating-point representation mode
     * @param exactMaxDigits   maximum significant decimal digits when exact, or {@code <= 0}
     * @param lowerBound       optional lower bound
     * @param lowerExclusive   {@code true} when {@code lowerBound} is exclusive
     * @param upperBound       optional upper bound
     * @param upperExclusive   {@code true} when {@code upperBound} is exclusive
     * @return valid floating-point literal string, or {@code null} when domain is empty
     */
    public static @Nullable String synthesizeValidFloatExemplar(
        StvnSchema.FloatRepresentation representation,
        int exactMaxDigits,
        @Nullable BigDecimal lowerBound,
        boolean lowerExclusive,
        @Nullable BigDecimal upperBound,
        boolean upperExclusive
    ) {
        FloatConstraintProfile profile = new FloatConstraintProfile(
            representation,
            exactMaxDigits,
            lowerBound,
            lowerExclusive,
            upperBound,
            upperExclusive
        );
        return computeSchemaValidFloatExemplar(profile);
    }

    private static boolean isDateTimeLiteralWithinBounds(
        @Nullable String quotedLiteral,
        DateTimeMode mode,
        @Nullable String minIncl,
        @Nullable String maxExcl,
        Clock clock
    ) {
        if (quotedLiteral == null || !isValidCanonicalDateTimeLiteral(quotedLiteral, mode)) {
            return false;
        }
        String unquoted = stripQuotesOrFences(quotedLiteral);
        if (unquoted == null) {
            return false;
        }
        ZoneId fallbackZone = StvnExemplarValueGenerator.resolveExemplarZoneId(clock.getZone());
        Instant candidateInstant = parseAnyIsoTimestampToInstant(unquoted.trim(), fallbackZone);
        if (candidateInstant == null) {
            return false;
        }
        if (minIncl != null) {
            String cleanMin = stripQuotesOrFences(minIncl) != null ? stripQuotesOrFences(minIncl) : minIncl;
            Instant minInst = cleanMin != null ? parseAnyIsoTimestampToInstant(cleanMin.trim(), fallbackZone) : null;
            if (minInst != null && candidateInstant.isBefore(minInst)) {
                return false;
            }
        }
        if (maxExcl != null) {
            String cleanMax = stripQuotesOrFences(maxExcl) != null ? stripQuotesOrFences(maxExcl) : maxExcl;
            Instant maxInst = cleanMax != null ? parseAnyIsoTimestampToInstant(cleanMax.trim(), fallbackZone) : null;
            if (maxInst != null && !candidateInstant.isBefore(maxInst)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Evaluates whether a formatted floating-point literal string satisfies every active
     * representation, precision, IEEE-754 finiteness, binary rounding, and interval bound
     * constraint in {@code profile}.
     *
     * @param candidateLiteral formatted floating-point literal text
     * @param profile          governing floating-point constraint profile
     * @return {@code true} when {@code candidateLiteral} passes all schema constraints
     */
    static boolean isValidFloatCandidateLiteral(String candidateLiteral, FloatConstraintProfile profile) {
        if (StvnPsiLiteralEvaluator.isNegativeZeroFloat(candidateLiteral)) {
            return false;
        }
        BigDecimal parsed;
        try {
            parsed = new BigDecimal(candidateLiteral.trim());
        } catch (NumberFormatException ex) {
            return false;
        }
        if (profile.representation() == StvnSchema.FloatRepresentation.EXACT_DECIMAL
                && profile.exactMaxDigits() > 0
                && parsed.precision() > profile.exactMaxDigits()) {
            return false;
        }
        return isValidFloatCandidate(parsed, profile);
    }

    private static boolean isValidFloatCandidate(BigDecimal candidate, FloatConstraintProfile profile) {
        if (StvnPsiLiteralEvaluator.isSubnormalUnderflowToZero(candidate, profile.representation())) {
            return false;
        }
        if (profile.representation() == StvnSchema.FloatRepresentation.EXACT_DECIMAL) {
            int maxSig = Math.max(candidate.precision(), candidate.stripTrailingZeros().precision());
            if (profile.exactMaxDigits() > 0 && maxSig > profile.exactMaxDigits()) {
                return false;
            }
        } else if (profile.representation() == StvnSchema.FloatRepresentation.IEEE_32) {
            if (candidate.compareTo(StvnVocabulary.FLOAT32_MIN) < 0
                    || candidate.compareTo(StvnVocabulary.FLOAT32_MAX) > 0) {
                return false;
            }
            float f = candidate.floatValue();
            if (!Float.isFinite(f)) {
                return false;
            }
            BigDecimal repr = new BigDecimal(Float.toString(f));
            if (!satisfiesBigDecimalInterval(repr, profile)) {
                return false;
            }
            if (profile.lowerBound() != null && profile.lowerExclusive() && f <= profile.lowerBound().floatValue()) {
                return false;
            }
            if (profile.upperBound() != null && profile.upperExclusive() && f >= profile.upperBound().floatValue()) {
                return false;
            }
        } else {
            if (candidate.compareTo(StvnVocabulary.FLOAT64_MIN) < 0
                    || candidate.compareTo(StvnVocabulary.FLOAT64_MAX) > 0) {
                return false;
            }
            double d = candidate.doubleValue();
            if (!Double.isFinite(d)) {
                return false;
            }
            BigDecimal repr = new BigDecimal(Double.toString(d));
            if (!satisfiesBigDecimalInterval(repr, profile)) {
                return false;
            }
            if (profile.lowerBound() != null && profile.lowerExclusive() && d <= profile.lowerBound().doubleValue()) {
                return false;
            }
            if (profile.upperBound() != null && profile.upperExclusive() && d >= profile.upperBound().doubleValue()) {
                return false;
            }
        }
        return satisfiesBigDecimalInterval(candidate, profile);
    }

    private static boolean satisfiesBigDecimalInterval(BigDecimal val, FloatConstraintProfile profile) {
        if (profile.lowerBound() != null) {
            int cmp = val.compareTo(profile.lowerBound());
            if (profile.lowerExclusive() ? cmp <= 0 : cmp < 0) {
                return false;
            }
        }
        if (profile.upperBound() != null) {
            int cmp = val.compareTo(profile.upperBound());
            if (profile.upperExclusive() ? cmp >= 0 : cmp > 0) {
                return false;
            }
        }
        return true;
    }

    private static EffectiveFloatClampEndpoints computeFloatClampEndpoints(
        FloatConstraintProfile profile,
        boolean includeIeeePhysicalBounds
    ) {
        BigDecimal lower = profile.lowerBound();
        boolean lowerExcl = profile.lowerExclusive();
        BigDecimal upper = profile.upperBound();
        boolean upperExcl = profile.upperExclusive();

        if (includeIeeePhysicalBounds && profile.representation() != StvnSchema.FloatRepresentation.EXACT_DECIMAL) {
            BigDecimal physMin = profile.representation() == StvnSchema.FloatRepresentation.IEEE_32
                ? StvnVocabulary.FLOAT32_MIN
                : StvnVocabulary.FLOAT64_MIN;
            BigDecimal physMax = profile.representation() == StvnSchema.FloatRepresentation.IEEE_32
                ? StvnVocabulary.FLOAT32_MAX
                : StvnVocabulary.FLOAT64_MAX;
            if (lower == null || lower.compareTo(physMin) < 0) {
                lower = physMin;
                lowerExcl = false;
            }
            if (upper == null || upper.compareTo(physMax) > 0) {
                upper = physMax;
                upperExcl = false;
            }
        }

        String minLit = lower != null ? computeSingleFloatEndpointLiteral(lower, lowerExcl, true, profile) : null;
        BigDecimal minVal = minLit != null ? new BigDecimal(minLit) : null;
        String maxLit = upper != null ? computeSingleFloatEndpointLiteral(upper, upperExcl, false, profile) : null;
        BigDecimal maxVal = maxLit != null ? new BigDecimal(maxLit) : null;
        return new EffectiveFloatClampEndpoints(minVal, minLit, maxVal, maxLit);
    }

    private static @Nullable String computeSingleFloatEndpointLiteral(
        BigDecimal bound,
        boolean exclusive,
        boolean isLowerEndpoint,
        FloatConstraintProfile profile
    ) {
        boolean isExact = profile.representation() == StvnSchema.FloatRepresentation.EXACT_DECIMAL;
        int maxDigits = isExact
            ? profile.exactMaxDigits()
            : (profile.representation() == StvnSchema.FloatRepresentation.IEEE_32
                ? Math.max(bound.precision(), 8)
                : Math.max(bound.precision(), 17));
        RoundingMode directedMode = isLowerEndpoint ? RoundingMode.CEILING : RoundingMode.FLOOR;

        if (!exclusive) {
            BigDecimal normalized = isExact ? trimExcessFractionalZeros(bound, maxDigits) : bound;
            if (isExact && maxDigits > 0 && normalized.precision() > maxDigits) {
                normalized = normalized.round(new MathContext(maxDigits, directedMode));
            }
            String formatted = formatFloatCandidateLiteral(normalized, profile);
            return isValidFloatCandidateLiteral(formatted, profile) ? formatted : null;
        }

        int baseScale = bound.scale() < 0 ? bound.scale() + 1 : Math.max(bound.scale(), 1);
        for (int scale = baseScale; scale <= baseScale + 16; scale++) {
            BigDecimal step = BigDecimal.ONE.scaleByPowerOfTen(-scale);
            BigDecimal stepped = isLowerEndpoint ? bound.add(step) : bound.subtract(step);
            if (isExact) {
                stepped = trimExcessFractionalZeros(stepped, maxDigits);
            }
            if (maxDigits > 0 && stepped.precision() > maxDigits) {
                stepped = stepped.round(new MathContext(maxDigits, directedMode));
            }
            String formatted = formatFloatCandidateLiteral(stepped, profile);
            if (isValidFloatCandidateLiteral(formatted, profile)) {
                return formatted;
            }
        }
        if (profile.representation() == StvnSchema.FloatRepresentation.IEEE_32) {
            float b = bound.floatValue();
            if (Float.isFinite(b)) {
                float adj = isLowerEndpoint ? Math.nextUp(b) : Math.nextDown(b);
                if (Float.isFinite(adj)) {
                    String adjLit = Float.toString(adj);
                    if (isValidFloatCandidateLiteral(adjLit, profile)) {
                        return adjLit;
                    }
                }
            }
        } else if (profile.representation() == StvnSchema.FloatRepresentation.IEEE_64) {
            double b = bound.doubleValue();
            if (Double.isFinite(b)) {
                double adj = isLowerEndpoint ? Math.nextUp(b) : Math.nextDown(b);
                if (Double.isFinite(adj)) {
                    String adjLit = Double.toString(adj);
                    if (isValidFloatCandidateLiteral(adjLit, profile)) {
                        return adjLit;
                    }
                }
            }
        }
        return null;
    }

    private static BigDecimal trimExcessFractionalZeros(BigDecimal bd, int maxDigits) {
        if (maxDigits <= 0 || bd.precision() <= maxDigits || bd.scale() <= 1) {
            return bd;
        }
        BigDecimal current = bd;
        while (current.precision() > maxDigits && current.scale() > 1) {
            BigDecimal stripped = current.stripTrailingZeros();
            if (stripped.scale() == current.scale()) {
                break;
            }
            int nextScale = Math.max(1, current.scale() - (current.precision() - maxDigits));
            nextScale = Math.max(nextScale, stripped.scale());
            if (nextScale >= current.scale()) {
                break;
            }
            current = current.setScale(nextScale, RoundingMode.UNNECESSARY);
        }
        return current;
    }

    private static String formatFloatCandidateLiteral(BigDecimal bd, FloatConstraintProfile profile) {
        if (profile.representation() == StvnSchema.FloatRepresentation.EXACT_DECIMAL) {
            return formatExactDecimalLiteral(bd, profile.exactMaxDigits());
        }
        String sciOrPlain = bd.toString().replace('E', 'e');
        if (sciOrPlain.contains(".")) {
            return sciOrPlain;
        }
        int eIdx = sciOrPlain.indexOf('e');
        if (eIdx > 0) {
            return sciOrPlain.substring(0, eIdx) + ".0" + sciOrPlain.substring(eIdx);
        }
        return sciOrPlain + ".0";
    }

    private static Set<String> addFloatClampFixesIfOutOfBounds(
        List<PayloadValueQuickFix> fixes,
        Value value,
        String rawValueText,
        FloatConstraintProfile profile,
        PriorityAction.Priority nearestPriority,
        PriorityAction.Priority oppositePriority
    ) {
        BigDecimal actual = StvnPsiLiteralEvaluator.resolveBigDecimalOrConst(value, rawValueText).orElse(null);
        if (actual == null) {
            return Set.of();
        }
        BigDecimal effectiveActual = StvnPsiLiteralEvaluator.isSubnormalUnderflowToZero(actual, profile.representation())
            ? BigDecimal.ZERO
            : actual;
        boolean ieeePhysicalOverflow = profile.representation() != StvnSchema.FloatRepresentation.EXACT_DECIMAL
            && (profile.representation() == StvnSchema.FloatRepresentation.IEEE_32
                ? (effectiveActual.compareTo(StvnVocabulary.FLOAT32_MIN) < 0 || effectiveActual.compareTo(StvnVocabulary.FLOAT32_MAX) > 0)
                : (effectiveActual.compareTo(StvnVocabulary.FLOAT64_MIN) < 0 || effectiveActual.compareTo(StvnVocabulary.FLOAT64_MAX) > 0));
        boolean belowLower = profile.lowerBound() != null
            && (profile.lowerExclusive()
                ? effectiveActual.compareTo(profile.lowerBound()) <= 0
                : effectiveActual.compareTo(profile.lowerBound()) < 0);
        boolean aboveUpper = profile.upperBound() != null
            && (profile.upperExclusive()
                ? effectiveActual.compareTo(profile.upperBound()) >= 0
                : effectiveActual.compareTo(profile.upperBound()) > 0);
        if (!belowLower && !aboveUpper && !ieeePhysicalOverflow) {
            return Set.of();
        }

        EffectiveFloatClampEndpoints endpoints = computeFloatClampEndpoints(profile, ieeePhysicalOverflow);
        String minLit = endpoints.minLiteral();
        String maxLit = endpoints.maxLiteral();
        if (minLit == null && maxLit == null) {
            return Set.of();
        }

        boolean minFirst;
        if (belowLower || (ieeePhysicalOverflow && actual.signum() < 0)) {
            minFirst = true;
        } else if (aboveUpper || (ieeePhysicalOverflow && actual.signum() > 0)) {
            minFirst = false;
        } else {
            minFirst = minLit != null && maxLit == null;
        }

        Set<String> offered = new LinkedHashSet<>(2);
        if (minFirst) {
            if (minLit != null) {
                fixes.add(new PayloadValueQuickFix(
                    value,
                    "Clamp value to minimum bound '" + minLit + "'",
                    "STVN Scalar Bound Clamping",
                    minLit,
                    null,
                    nearestPriority
                ));
                offered.add(minLit);
            }
            if (maxLit != null && !maxLit.equals(minLit)) {
                fixes.add(new PayloadValueQuickFix(
                    value,
                    "Clamp value to maximum bound '" + maxLit + "'",
                    "STVN Scalar Bound Clamping",
                    maxLit,
                    null,
                    minLit != null ? oppositePriority : nearestPriority
                ));
                offered.add(maxLit);
            }
        } else {
            if (maxLit != null) {
                fixes.add(new PayloadValueQuickFix(
                    value,
                    "Clamp value to maximum bound '" + maxLit + "'",
                    "STVN Scalar Bound Clamping",
                    maxLit,
                    null,
                    nearestPriority
                ));
                offered.add(maxLit);
            }
            if (minLit != null && !minLit.equals(maxLit)) {
                fixes.add(new PayloadValueQuickFix(
                    value,
                    "Clamp value to minimum bound '" + minLit + "'",
                    "STVN Scalar Bound Clamping",
                    minLit,
                    null,
                    maxLit != null ? oppositePriority : nearestPriority
                ));
                offered.add(minLit);
            }
        }
        return offered;
    }

    private static @Nullable String computeSchemaValidFloatExemplar(FloatConstraintProfile profile) {
        if (isValidFloatCandidateLiteral("0.0", profile)) {
            return "0.0";
        }
        EffectiveFloatClampEndpoints endpoints = computeFloatClampEndpoints(profile, true);
        if (endpoints.minLiteral() != null && isValidFloatCandidateLiteral(endpoints.minLiteral(), profile)) {
            return endpoints.minLiteral();
        }
        if (endpoints.maxLiteral() != null && isValidFloatCandidateLiteral(endpoints.maxLiteral(), profile)) {
            return endpoints.maxLiteral();
        }
        return null;
    }

    private static boolean isPayloadValueDiagnostic(String rawCode, String message) {
        String code = StvnDiagnosticCodes.stripCanonicalPrefix(rawCode);
        if (code.startsWith("TEMPORAL_")
                || code.startsWith("DATETIME_")
                || code.equals("ERR_TYPE_MISMATCH")
                || code.equals(DiagnosticBag.ERR_TUPLE_ARITY_MISMATCH)
                || code.equals("TUPLE_ARITY_MISMATCH")
                || code.equals("E028")
                || code.equals(DiagnosticBag.ERR_COLLECTION_EMPTY_VIOLATION)
                || code.equals("COLLECTION_EMPTY_VIOLATION")
                || code.equals("E017")
                || code.equals("ERR_CONSTRAINT_VIOLATION")
                || code.equals(DiagnosticBag.ERR_CAPACITY_OVERFLOW)
                || code.equals("E012")
                || code.equals(DiagnosticBag.ERR_REGEX_MISMATCH)
                || code.equals("E013")
                || code.equals(DiagnosticBag.ERR_INVALID_NUMERIC_LITERAL)
                || code.equals("ERR_INTEGER_OVERFLOW")
                || code.equals("ERR_CONSTANT_INTEGER_OVERFLOW")
                || code.equals("E009")
                || code.equals("ERR_FLOAT_OVERFLOW")
                || code.equals("ERR_CONSTANT_FLOAT_OVERFLOW")
                || code.equals("E010")
                || code.equals("ERR_INVALID_DATETIME_LITERAL")
                || code.equals("E011")
                || code.equals("ERR_ENUM_VARIANT_NOT_IN_SUBSET")
                || code.equals(DiagnosticBag.ERR_EITHER_LEFT_MISSING_TAG)
                || code.equals("EITHER_LEFT_MISSING_TAG")
                || code.equals("E023")) {
            return true;
        }
        return message.contains("Type mismatch")
            || message.contains("Tuple arity mismatch")
            || message.contains("is marked as non-empty")
            || message.contains("Constraint violation")
            || message.contains("Rule E Violation")
            || message.contains("explicit #Left tag is required")
            || message.contains("Mantissa precision ")
            || message.contains("significant digits")
            || message.contains("out of bounds")
            || message.contains("out of range")
            || message.contains("overflow")
            || message.contains("below minimum")
            || message.contains("exceeds maximum")
            || message.contains("meets or exceeds")
            || message.contains("IANA time zone")
            || message.contains("UTC offset")
            || message.contains("Invalid enum value")
            || message.contains("Invalid {");
    }

    private static @Nullable PsiElement findEnclosingMapEntry(@Nullable PsiElement elem) {
        PsiElement current = elem;
        while (current != null && !(current instanceof PsiFile)) {
            if (current instanceof org.stvnadore.psi.MapEntry && current.getParent() instanceof MapLiteral) {
                return current;
            }
            current = current.getParent();
        }
        return null;
    }

    private static String formatExactDecimalLiteral(BigDecimal bd, int maxDigits) {
        String plain = bd.toPlainString();
        if (plain.contains(".")) {
            return plain;
        }
        if (maxDigits <= 0 || bd.precision() < maxDigits) {
            return plain + ".0";
        }
        boolean negative = bd.signum() < 0;
        String digits = bd.abs().unscaledValue().toString();
        int exp = bd.precision() - 1 - bd.scale();
        if (digits.length() >= 2) {
            return (negative ? "-" : "") + digits.charAt(0) + "." + digits.substring(1)
                + "e" + (exp >= 0 ? "+" : "") + exp;
        }
        if (maxDigits >= 2) {
            return (negative ? "-" : "") + digits + ".0e" + (exp >= 0 ? "+" : "") + exp;
        }
        return plain + ".0";
    }

    private record OptionalEpochInstant(Instant instant) {}

    private static @Nullable OptionalEpochInstant tryParseIntegerAsInstant(String raw) {
        BigInteger bi = StvnPsiLiteralEvaluator.parseBigInteger(raw).orElse(null);
        if (bi == null || bi.compareTo(BigInteger.ZERO) < 0) {
            return null;
        }
        try {
            long val = bi.longValueExact();
            Instant inst;
            if (val >= 100_000_000_000_000_000L) {
                inst = Instant.ofEpochSecond(val / 1_000_000_000L, val % 1_000_000_000L);
            } else if (val >= 100_000_000_000_000L) {
                inst = Instant.ofEpochSecond(val / 1_000_000L, (val % 1_000_000L) * 1_000L);
            } else if (val >= 100_000_000_000L) {
                inst = Instant.ofEpochMilli(val);
            } else {
                inst = Instant.ofEpochSecond(val);
            }
            return new OptionalEpochInstant(inst);
        } catch (ArithmeticException e) {
            return null;
        }
    }

    private static String formatInstantForDateTimeMode(Instant instant, DateTimeMode mode, ZoneId zone) {
        ZonedDateTime zdt = ZonedDateTime.ofInstant(instant, zone);
        String localStr = formatCanonicalLocalDateTime(zdt.toLocalDateTime());
        String offsetStr = formatOffsetForMode(zdt.getOffset());
        String formatted = switch (mode) {
            case OFFSET -> "\"" + localStr + offsetStr + "\"";
            case ZONED -> "\"" + localStr + "[" + zone.getId() + "]\"";
            case AUDITED -> "\"" + localStr + offsetStr + "[" + zone.getId() + "]\"";
        };
        return isValidCanonicalDateTimeLiteral(formatted, mode) ? formatted : "\"" + localStr + "Z\"";
    }

    /**
     * Parses a valid or convertible STVN {@code :DateTime} literal into an {@link Instant}.
     *
     * @param rawLiteralText quoted or unquoted STVN {@code :DateTime} literal
     * @param clock          clock supplying fallback zone
     * @return resolved instant, or {@code null} if unparseable
     */
    public static @Nullable Instant tryParseDateTimeInstant(String rawLiteralText, Clock clock) {
        String unquoted = stripQuotesOrFences(rawLiteralText);
        if (unquoted == null || unquoted.isBlank()) {
            return null;
        }
        return parseAnyIsoTimestampToInstant(
            unquoted.trim(),
            StvnExemplarValueGenerator.resolveExemplarZoneId(clock.getZone())
        );
    }

    private static @Nullable Instant parseAnyIsoTimestampToInstant(String clean, ZoneId fallbackZone) {
        Matcher matcher = TEMPORAL_COMPONENTS_PATTERN.matcher(clean);
        if (!matcher.matches()) {
            return null;
        }
        String localPart = normalizeLocalTimeSeconds(matcher.group(1));
        String offsetPart = matcher.group(2);
        String zonePart = matcher.group(3);
        try {
            LocalDateTime ldt = LocalDateTime.parse(localPart, DateTimeFormatter.ISO_LOCAL_DATE_TIME);
            if (zonePart != null && !zonePart.isBlank()) {
                ZoneId zone = ZoneId.of(zonePart.trim());
                ZoneOffset preferred = (offsetPart != null && !offsetPart.isBlank())
                    ? (offsetPart.trim().equalsIgnoreCase("Z") ? ZoneOffset.UTC : ZoneOffset.of(offsetPart.trim()))
                    : null;
                return ZonedDateTime.ofLocal(ldt, zone, preferred).toInstant();
            }
            if (offsetPart != null && !offsetPart.isBlank()) {
                ZoneOffset off = offsetPart.trim().equalsIgnoreCase("Z")
                    ? ZoneOffset.UTC
                    : ZoneOffset.of(offsetPart.trim());
                return OffsetDateTime.of(ldt, off).toInstant();
            }
            return ldt.atZone(fallbackZone).toInstant();
        } catch (Exception e) {
            return null;
        }
    }

    private static String formatOffsetForMode(ZoneOffset offset) {
        return offset.getTotalSeconds() == 0 ? "Z" : offset.getId();
    }

    private static @Nullable String stripQuotesOrFences(@Nullable String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        var decoded = StvnPsiLiteralEvaluator.decodeStringLiteral(trimmed, false);
        if (decoded.isPresent()) {
            return decoded.get();
        }
        if (trimmed.startsWith("\"\"\"") && trimmed.endsWith("\"\"\"") && trimmed.length() >= 6) {
            String inner = trimmed.substring(3, trimmed.length() - 3).trim();
            int firstNewline = inner.indexOf('\n');
            if (firstNewline >= 0) {
                inner = inner.substring(firstNewline + 1).trim();
            }
            int lastNewline = inner.lastIndexOf('\n');
            if (lastNewline >= 0 && inner.substring(lastNewline + 1).trim().startsWith("[")) {
                inner = inner.substring(0, lastNewline).trim();
            }
            return inner;
        }
        if (trimmed.length() >= 2 && trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
            return trimmed.substring(1, trimmed.length() - 1);
        }
        return null;
    }

    private static @Nullable String resolveStringOrConstOrNull(@Nullable PsiElement context, @Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return StvnPsiLiteralEvaluator.resolveStringOrConst(context, raw, false).orElse(null);
    }

    private static @Nullable Value findTargetValue(PsiFile file, int startOffset, int endOffset) {
        PsiElement elem = file.findElementAt(startOffset);
        if (elem == null && startOffset > 0) {
            elem = file.findElementAt(startOffset - 1);
        }
        if (elem == null) {
            return null;
        }
        if (elem instanceof Value v) {
            return v;
        }
        if (PsiTreeUtil.getParentOfType(elem, com.intellij.psi.PsiErrorElement.class, false) != null) {
            return null;
        }
        Value parentVal = PsiTreeUtil.getParentOfType(elem, Value.class, false);
        if (parentVal != null
                && parentVal.getCollectionValue() != null
                && (parentVal.getTextRange().getStartOffset() != startOffset
                    || parentVal.getTextRange().getEndOffset() != endOffset)) {
            return null;
        }
        return parentVal;
    }

    private static int parseIntOrDefault(@Nullable PsiElement context, @Nullable String raw, int defaultValue) {
        if (raw == null || raw.isBlank()) {
            return defaultValue;
        }
        return StvnPsiLiteralEvaluator.resolveBigIntegerOrConst(context, raw)
            .map(BigInteger::intValue)
            .orElse(defaultValue);
    }

    private static @Nullable BigInteger parseBigIntOrNull(@Nullable PsiElement context, @Nullable String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        return StvnPsiLiteralEvaluator.resolveBigIntegerOrConst(context, raw).orElse(null);
    }

    /**
     * Unified {@link IntentionAction} and {@link LocalQuickFix} that replaces an invalid STVN
     * {@link Value} node with a converted, clamped, or exemplar literal.
     */
    public static final class PayloadValueQuickFix implements IntentionAction, LocalQuickFix, PriorityAction {

        @SafeFieldForPreview
        private final SmartPsiElementPointer<Value> targetPointer;
        @SafeFieldForPreview
        private final String text;
        @SafeFieldForPreview
        private final String familyName;
        @SafeFieldForPreview
        private final String fallbackReplacement;
        @SafeFieldForPreview
        private final @Nullable Supplier<String> dynamicReplacementSupplier;
        @SafeFieldForPreview
        private final Priority priority;

        /**
         * Creates a {@link PayloadValueQuickFix} with {@link Priority#HIGH}.
         *
         * @param target                     the PSI {@link Value} element to replace
         * @param text                       the user-facing quick-fix label
         * @param familyName                 the intention family name
         * @param fallbackReplacement        the replacement literal text
         * @param dynamicReplacementSupplier optional live supplier for clock-dependent exemplars
         */
        public PayloadValueQuickFix(
            Value target,
            String text,
            String familyName,
            String fallbackReplacement,
            @Nullable Supplier<String> dynamicReplacementSupplier
        ) {
            this(target, text, familyName, fallbackReplacement, dynamicReplacementSupplier, Priority.HIGH);
        }

        /**
         * Creates a {@link PayloadValueQuickFix} with an explicit {@link Priority}.
         *
         * @param target                     the PSI {@link Value} element to replace
         * @param text                       the user-facing quick-fix label
         * @param familyName                 the intention family name
         * @param fallbackReplacement        the replacement literal text
         * @param dynamicReplacementSupplier optional live supplier for clock-dependent exemplars
         * @param priority                   the intention sorting priority
         */
        public PayloadValueQuickFix(
            Value target,
            String text,
            String familyName,
            String fallbackReplacement,
            @Nullable Supplier<String> dynamicReplacementSupplier,
            Priority priority
        ) {
            this.targetPointer = SmartPointerManager.getInstance(target.getProject()).createSmartPsiElementPointer(target);
            this.text = text;
            this.familyName = familyName;
            this.fallbackReplacement = fallbackReplacement;
            this.dynamicReplacementSupplier = dynamicReplacementSupplier;
            this.priority = priority;
        }

        @Override
        public Priority getPriority() {
            return priority;
        }

        @Override
        public String getText() {
            return text;
        }

        @Override
        public String getName() {
            return text;
        }

        @Override
        public String getFamilyName() {
            return familyName;
        }

        @Override
        public boolean isAvailable(Project project, @Nullable Editor editor, @Nullable PsiFile file) {
            Value element = targetPointer.getElement();
            return element != null && element.isValid();
        }

        @Override
        public void invoke(Project project, @Nullable Editor editor, @Nullable PsiFile file) {
            Value element = targetPointer.getElement();
            if (element == null || !element.isValid()) {
                return;
            }
            PsiFile targetFile = file != null ? file : element.getContainingFile();
            String replacementText = dynamicReplacementSupplier != null
                ? dynamicReplacementSupplier.get()
                : fallbackReplacement;
            WriteCommandAction.runWriteCommandAction(
                project,
                text,
                null,
                () -> applyReplacement(project, targetFile, element, replacementText),
                targetFile
            );
        }

        @Override
        public void applyFix(Project project, ProblemDescriptor descriptor) {
            PsiElement psiElement = descriptor.getPsiElement();
            Value target = psiElement instanceof Value v
                ? v
                : PsiTreeUtil.getParentOfType(psiElement, Value.class, false);
            if (target == null) {
                target = targetPointer.getElement();
            }
            if (target == null || !target.isValid()) {
                return;
            }
            String replacementText = dynamicReplacementSupplier != null
                ? dynamicReplacementSupplier.get()
                : fallbackReplacement;
            applyReplacement(project, target.getContainingFile(), target, replacementText);
        }

        private static void applyReplacement(
            Project project,
            @Nullable PsiFile file,
            Value target,
            String replacementText
        ) {
            if (file != null) {
                var doc = file.getViewProvider().getDocument();
                if (doc != null) {
                    var range = target.getTextRange();
                    doc.replaceString(range.getStartOffset(), range.getEndOffset(), replacementText);
                    PsiDocumentManager.getInstance(project).commitDocument(doc);
                    return;
                }
            }
            Value newValue = StvnElementFactory.createValue(project, replacementText);
            if (target.isValid()) {
                target.replace(newValue);
            }
        }

        @Override
        public IntentionPreviewInfo generatePreview(Project project, Editor editor, PsiFile file) {
            Value orig = targetPointer.getElement();
            if (orig == null) {
                return IntentionPreviewInfo.EMPTY;
            }
            Value copyTarget = PsiTreeUtil.findSameElementInCopy(orig, file);
            if (copyTarget == null) {
                return IntentionPreviewInfo.EMPTY;
            }
            String replacementText = dynamicReplacementSupplier != null
                ? dynamicReplacementSupplier.get()
                : fallbackReplacement;
            var doc = file.getViewProvider().getDocument();
            if (doc != null) {
                var range = copyTarget.getTextRange();
                doc.replaceString(range.getStartOffset(), range.getEndOffset(), replacementText);
                return IntentionPreviewInfo.DIFF;
            }
            Value newValue = StvnElementFactory.createValue(project, replacementText);
            copyTarget.replace(newValue);
            return IntentionPreviewInfo.DIFF;
        }

        @Override
        public boolean startInWriteAction() {
            return false;
        }
    }

    /**
     * Intention and quick-fix that replaces an exact character range in a document.
     */
    private static final class TextRangeReplacementQuickFix implements IntentionAction, LocalQuickFix, PriorityAction {

        private final SmartPsiElementPointer<PsiFile> filePointer;
        private final int startOffset;
        private final int endOffset;
        private final String replacement;
        private final String label;

        TextRangeReplacementQuickFix(
            PsiFile file,
            int startOffset,
            int endOffset,
            String replacement,
            String label
        ) {
            this.filePointer = SmartPointerManager.getInstance(file.getProject()).createSmartPsiElementPointer(file);
            this.startOffset = startOffset;
            this.endOffset = endOffset;
            this.replacement = replacement;
            this.label = label;
        }

        @Override
        public Priority getPriority() {
            return Priority.TOP;
        }

        @Override
        public String getText() {
            return label;
        }

        @Override
        public String getName() {
            return label;
        }

        @Override
        public String getFamilyName() {
            return label;
        }

        @Override
        public boolean isAvailable(Project project, @Nullable Editor editor, @Nullable PsiFile file) {
            PsiFile targetFile = file != null ? file : filePointer.getElement();
            return targetFile != null && targetFile.isValid() && endOffset <= targetFile.getTextLength();
        }

        @Override
        public void invoke(Project project, @Nullable Editor editor, @Nullable PsiFile file) {
            PsiFile targetFile = file != null ? file : filePointer.getElement();
            if (targetFile == null || !targetFile.isValid()) {
                return;
            }
            WriteCommandAction.runWriteCommandAction(
                project,
                label,
                null,
                () -> applyToDocument(project, targetFile),
                targetFile
            );
        }

        @Override
        public void applyFix(Project project, ProblemDescriptor descriptor) {
            PsiFile targetFile = descriptor.getPsiElement() != null
                ? descriptor.getPsiElement().getContainingFile()
                : filePointer.getElement();
            if (targetFile != null && targetFile.isValid()) {
                applyToDocument(project, targetFile);
            }
        }

        private void applyToDocument(Project project, PsiFile targetFile) {
            var doc = targetFile.getViewProvider().getDocument();
            if (doc != null && startOffset >= 0 && endOffset <= doc.getTextLength() && startOffset <= endOffset) {
                doc.replaceString(startOffset, endOffset, replacement);
                PsiDocumentManager.getInstance(project).commitDocument(doc);
            }
        }

        @Override
        public IntentionPreviewInfo generatePreview(Project project, Editor editor, PsiFile file) {
            var doc = file.getViewProvider().getDocument();
            if (doc != null && startOffset >= 0 && endOffset <= doc.getTextLength() && startOffset <= endOffset) {
                doc.replaceString(startOffset, endOffset, replacement);
                return IntentionPreviewInfo.DIFF;
            }
            return IntentionPreviewInfo.EMPTY;
        }

        @Override
        public boolean startInWriteAction() {
            return false;
        }
    }

    /**
     * Intention and quick-fix that replaces a {@link MetadataEntry} node in {@code :defs} or {@code :type}.
     */
    private static final class MetadataEntryReplacementQuickFix implements IntentionAction, LocalQuickFix, PriorityAction {

        private final SmartPsiElementPointer<MetadataEntry> entryPointer;
        private final String replacementEntryText;
        private final String label;
        private final Priority priority;

        MetadataEntryReplacementQuickFix(
            MetadataEntry entry,
            String replacementEntryText,
            String label
        ) {
            this(entry, replacementEntryText, label, Priority.TOP);
        }

        MetadataEntryReplacementQuickFix(
            MetadataEntry entry,
            String replacementEntryText,
            String label,
            Priority priority
        ) {
            this.entryPointer = SmartPointerManager.getInstance(entry.getProject()).createSmartPsiElementPointer(entry);
            this.replacementEntryText = replacementEntryText;
            this.label = label;
            this.priority = priority;
        }

        @Override
        public Priority getPriority() {
            return priority;
        }

        @Override
        public String getText() {
            return label;
        }

        @Override
        public String getName() {
            return label;
        }

        @Override
        public String getFamilyName() {
            return label;
        }

        @Override
        public boolean isAvailable(Project project, @Nullable Editor editor, @Nullable PsiFile file) {
            MetadataEntry entry = entryPointer.getElement();
            return entry != null && entry.isValid();
        }

        @Override
        public void invoke(Project project, @Nullable Editor editor, @Nullable PsiFile file) {
            MetadataEntry entry = entryPointer.getElement();
            if (entry == null || !entry.isValid()) {
                return;
            }
            PsiFile targetFile = file != null ? file : entry.getContainingFile();
            WriteCommandAction.runWriteCommandAction(
                project,
                label,
                null,
                () -> {
                    var replacement = StvnElementFactory.createMetadataEntry(project, replacementEntryText);
                    if (entry.isValid()) {
                        entry.replace(replacement);
                    }
                },
                targetFile
            );
        }

        @Override
        public void applyFix(Project project, ProblemDescriptor descriptor) {
            MetadataEntry entry = entryPointer.getElement();
            if (entry != null && entry.isValid()) {
                var replacement = StvnElementFactory.createMetadataEntry(project, replacementEntryText);
                entry.replace(replacement);
            }
        }

        @Override
        public IntentionPreviewInfo generatePreview(Project project, Editor editor, PsiFile file) {
            MetadataEntry orig = entryPointer.getElement();
            if (orig == null) {
                return IntentionPreviewInfo.EMPTY;
            }
            MetadataEntry copy = PsiTreeUtil.findSameElementInCopy(orig, file);
            if (copy == null) {
                return IntentionPreviewInfo.EMPTY;
            }
            copy.replace(StvnElementFactory.createMetadataEntry(project, replacementEntryText));
            return IntentionPreviewInfo.DIFF;
        }

        @Override
        public boolean startInWriteAction() {
            return false;
        }
    }

    /**
     * Intention and quick-fix that removes a duplicate or excess container element or map entry.
     */
    private static final class RemoveContainerElementQuickFix implements IntentionAction, LocalQuickFix, PriorityAction {

        private final SmartPsiElementPointer<PsiElement> elementPointer;
        private final String label;

        RemoveContainerElementQuickFix(PsiElement element, String label) {
            this.elementPointer = SmartPointerManager.getInstance(element.getProject()).createSmartPsiElementPointer(element);
            this.label = label;
        }

        @Override
        public Priority getPriority() {
            return Priority.TOP;
        }

        @Override
        public String getText() {
            return label;
        }

        @Override
        public String getName() {
            return label;
        }

        @Override
        public String getFamilyName() {
            return label;
        }

        @Override
        public boolean isAvailable(Project project, @Nullable Editor editor, @Nullable PsiFile file) {
            PsiElement elem = elementPointer.getElement();
            return elem != null && elem.isValid();
        }

        @Override
        public void invoke(Project project, @Nullable Editor editor, @Nullable PsiFile file) {
            PsiElement elem = elementPointer.getElement();
            if (elem == null || !elem.isValid()) {
                return;
            }
            PsiFile targetFile = file != null ? file : elem.getContainingFile();
            WriteCommandAction.runWriteCommandAction(
                project,
                label,
                null,
                () -> deleteElementCleanly(project, targetFile, elem),
                targetFile
            );
        }

        @Override
        public void applyFix(Project project, ProblemDescriptor descriptor) {
            PsiElement elem = elementPointer.getElement();
            if (elem != null && elem.isValid()) {
                deleteElementCleanly(project, elem.getContainingFile(), elem);
            }
        }

        private static void deleteElementCleanly(
            Project project,
            @Nullable PsiFile file,
            PsiElement elem
        ) {
            if (file != null) {
                var doc = file.getViewProvider().getDocument();
                if (doc != null) {
                    CharSequence chars = doc.getCharsSequence();
                    var range = elem.getTextRange();
                    int delStart = range.getStartOffset();
                    int delEnd = range.getEndOffset();
                    int scanBack = delStart;
                    while (scanBack > 0 && Character.isWhitespace(chars.charAt(scanBack - 1))) {
                        scanBack--;
                    }
                    if (scanBack < delStart && scanBack > 0
                            && chars.charAt(scanBack - 1) != '['
                            && chars.charAt(scanBack - 1) != '{') {
                        delStart = scanBack;
                    } else {
                        while (delEnd < chars.length() && (chars.charAt(delEnd) == ' ' || chars.charAt(delEnd) == '\t')) {
                            delEnd++;
                        }
                    }
                    doc.deleteString(delStart, delEnd);
                    PsiDocumentManager.getInstance(project).commitDocument(doc);
                    return;
                }
            }
            if (elem.isValid()) {
                elem.delete();
            }
        }

        @Override
        public IntentionPreviewInfo generatePreview(Project project, Editor editor, PsiFile file) {
            PsiElement orig = elementPointer.getElement();
            if (orig == null) {
                return IntentionPreviewInfo.EMPTY;
            }
            PsiElement copy = PsiTreeUtil.findSameElementInCopy(orig, file);
            if (copy == null) {
                return IntentionPreviewInfo.EMPTY;
            }
            copy.delete();
            return IntentionPreviewInfo.DIFF;
        }

        @Override
        public boolean startInWriteAction() {
            return false;
        }
    }

    private static List<IntentionAction> computeLaw1ConstantQuickFixes(
            PsiFile file,
            ValueKeyword usageKw,
            @Nullable MetadataEntry metaEntry,
            String rawMessage
    ) {
        PsiElement resolvedTarget = StvnConstantReference.resolveConstantWithContext(usageKw);
        ConstantDefinition constDecl = StvnPsiUtils.resolveTargetConstantDefinition(resolvedTarget);
        if (constDecl == null || StvnTypeResolver.hasConstantReferenceCyclePsi(constDecl)) {
            return List.of();
        }

        String fullText = file.getText();
        StvnCompilationResult<StvnDocument> baselineResult =
            StvnCompiledDocumentCache.probeCompileCandidateText(file, fullText);
        long baselineErrors = countErrorDiagnostics(baselineResult.diagnostics());
        if (baselineErrors == 0) {
            baselineErrors = 1;
        }

        List<IntentionAction> resultFixes = new ArrayList<>(3);

        // Fix 1: Rebrand same-file ConstantDefinition to target Law-2-permitted nominal or bootstrap primitive type
        if (metaEntry == null
                && constDecl.getContainingFile() == file
                && constDecl.getSchemaType() != null
                && constDecl.getValueKeyword() != null
                && !StvnPreludeBridge.isPreludeFile(file)) {
            SchemaType declSchema = constDecl.getSchemaType();
            String declDisplayName = constDecl.getValueKeyword().getText().trim();
            Set<String> candidates = collectCandidateLaw1TargetTypes(usageKw, constDecl, rawMessage);
            for (String candidateType : candidates) {
                if (!isLaw2TypeValidAtConstantScope(candidateType, constDecl)) {
                    continue;
                }
                int schemaStart = declSchema.getTextRange().getStartOffset();
                int schemaEnd = declSchema.getTextRange().getEndOffset();
                if (schemaStart < 0 || schemaEnd > fullText.length() || schemaStart >= schemaEnd) {
                    continue;
                }
                String rebrandedText = fullText.substring(0, schemaStart)
                    + candidateType
                    + fullText.substring(schemaEnd);
                StvnCompilationResult<StvnDocument> probe =
                    StvnCompiledDocumentCache.probeCompileCandidateText(file, rebrandedText);
                long probeErrors = countErrorDiagnostics(probe.diagnostics());
                if (probeErrors >= baselineErrors) {
                    continue;
                }
                int delta = candidateType.length() - (schemaEnd - schemaStart);
                int declStart = constDecl.getTextRange().getStartOffset();
                int declNewEnd = constDecl.getTextRange().getEndOffset() + delta;
                int usageStart = usageKw.getTextRange().getStartOffset()
                    + (usageKw.getTextRange().getStartOffset() >= schemaEnd ? delta : 0);
                int usageEnd = usageKw.getTextRange().getEndOffset()
                    + (usageKw.getTextRange().getStartOffset() >= schemaEnd ? delta : 0);
                if (hasErrorOverlappingSpan(probe.diagnostics(), declStart, declNewEnd)
                        || hasErrorOverlappingSpan(probe.diagnostics(), usageStart, usageEnd)) {
                    continue;
                }
                PriorityAction.Priority priority = resultFixes.isEmpty()
                    ? PriorityAction.Priority.TOP
                    : PriorityAction.Priority.HIGH;
                resultFixes.add(new StvnChangeConstantTypeQuickFix(
                    declSchema,
                    declDisplayName,
                    candidateType,
                    priority
                ));
            }
        }

        // Fix 2: Inline constant RHS value at usage site
        String inlineValueText = resolveTerminalConstantValueText(constDecl, metaEntry != null);
        if (inlineValueText != null && !inlineValueText.isEmpty()) {
            int uStart = usageKw.getTextRange().getStartOffset();
            int uEnd = usageKw.getTextRange().getEndOffset();
            if (uStart >= 0 && uEnd <= fullText.length() && uStart < uEnd) {
                String inlinedText = fullText.substring(0, uStart)
                    + inlineValueText
                    + fullText.substring(uEnd);
                StvnCompilationResult<StvnDocument> inlineProbe =
                    StvnCompiledDocumentCache.probeCompileCandidateText(file, inlinedText);
                long inlineErrors = countErrorDiagnostics(inlineProbe.diagnostics());
                int newUsageEnd = uStart + inlineValueText.length();
                if (inlineErrors < baselineErrors
                        && !hasErrorOverlappingSpan(inlineProbe.diagnostics(), uStart, newUsageEnd)) {
                    PriorityAction.Priority inlinePriority = resultFixes.isEmpty()
                        ? PriorityAction.Priority.TOP
                        : PriorityAction.Priority.HIGH;
                    resultFixes.add(new StvnInlineConstantValueQuickFix(
                        usageKw,
                        usageKw.getText().trim(),
                        inlineValueText,
                        inlinePriority
                    ));
                }
            }
        }

        return resultFixes;
    }

    private static Set<String> collectCandidateLaw1TargetTypes(
            ValueKeyword usageKw,
            ConstantDefinition constDecl,
            String rawMessage
    ) {
        Set<String> candidates = new LinkedHashSet<>();
        Value enclosingValue = PsiTreeUtil.getParentOfType(usageKw, Value.class, false);
        SchemaType governingSchema = null;
        if (enclosingValue != null) {
            governingSchema = resolveGoverningSchemaForValue(enclosingValue);
            if (governingSchema == null) {
                ConstantDefinition callerConst = PsiTreeUtil.getParentOfType(enclosingValue, ConstantDefinition.class, false);
                if (callerConst != null && callerConst.getValue() == enclosingValue) {
                    governingSchema = callerConst.getSchemaType();
                }
            }
        }
        if (governingSchema != null) {
            collectLaw2TargetTokensFromSlotSchema(governingSchema, constDecl, new HashSet<>(), candidates);
        }

        Matcher m = E027_TARGET_NOMINAL_PATTERN.matcher(rawMessage);
        if (m.find()) {
            String msgTarget = m.group(1).trim();
            adaptTargetTokenForDeclScope(msgTarget, constDecl, candidates);
        }
        return candidates;
    }

    private static void collectLaw2TargetTokensFromSlotSchema(
            SchemaType schemaType,
            ConstantDefinition constDecl,
            Set<PsiElement> visited,
            Set<String> out
    ) {
        if (!visited.add(schemaType)) {
            return;
        }
        if (schemaType.getTypeKeyword() != null) {
            String authoredKw = schemaType.getTypeKeyword().getText().trim();
            adaptTargetTokenForDeclScope(authoredKw, constDecl, out);
            TypeDefinition resolvedDef = StvnTypeReference.resolveTypeDefinitionAtContext(
                schemaType.getTypeKeyword(),
                authoredKw
            );
            if (resolvedDef != null && resolvedDef.getSchemaType() != null) {
                SchemaConstructor resolvedCtor = resolvedDef.getSchemaType().getSchemaConstructor();
                if (resolvedCtor != null && resolvedCtor.getSumType() != null && resolvedCtor.getSumType().getEnumDef() == null) {
                    for (SchemaType branch : PsiTreeUtil.getChildrenOfTypeAsList(resolvedCtor.getSumType(), SchemaType.class)) {
                        collectLaw2TargetTokensFromSlotSchema(branch, constDecl, visited, out);
                    }
                }
            }
            return;
        }
        SchemaConstructor ctor = schemaType.getSchemaConstructor();
        if (ctor == null) {
            return;
        }
        if (ctor.getAtomicType() != null) {
            String atomicText = ctor.getAtomicType().getText().trim();
            if (StvnConstantSchemaDisciplineUtil.LAW2_BOOTSTRAP_PRIMITIVE_TYPES.contains(atomicText)) {
                out.add(atomicText);
            }
            return;
        }
        if (ctor.getSumType() != null && ctor.getSumType().getEnumDef() == null) {
            for (SchemaType branch : PsiTreeUtil.getChildrenOfTypeAsList(ctor.getSumType(), SchemaType.class)) {
                collectLaw2TargetTokensFromSlotSchema(branch, constDecl, visited, out);
            }
        }
    }

    private static void adaptTargetTokenForDeclScope(
            String rawTargetToken,
            ConstantDefinition constDecl,
            Set<String> out
    ) {
        if (StvnConstantSchemaDisciplineUtil.LAW2_BOOTSTRAP_PRIMITIVE_TYPES.contains(rawTargetToken)) {
            out.add(rawTargetToken);
            return;
        }
        if (!rawTargetToken.startsWith(StvnVocabulary.SIGIL_TYPIC) || rawTargetToken.length() <= 1) {
            return;
        }
        PackageEnclosure declPkg = PsiTreeUtil.getParentOfType(constDecl, PackageEnclosure.class);
        if (declPkg != null && declPkg.getPackagePath() != null && rawTargetToken.contains("/")) {
            String pkgPath = declPkg.getPackagePath().getText().trim();
            if (rawTargetToken.startsWith(pkgPath + "/")) {
                String simple = StvnVocabulary.SIGIL_TYPIC + rawTargetToken.substring(pkgPath.length() + 1);
                out.add(simple);
            }
        }
        out.add(rawTargetToken);
    }

    private static boolean isLaw2TypeValidAtConstantScope(String candidateType, ConstantDefinition constDecl) {
        if (StvnConstantSchemaDisciplineUtil.LAW2_BOOTSTRAP_PRIMITIVE_TYPES.contains(candidateType)) {
            return true;
        }
        if (!candidateType.startsWith(StvnVocabulary.SIGIL_TYPIC)
                || candidateType.length() <= 1
                || StvnTypeResolver.isReservedFundamentalType(candidateType)) {
            return false;
        }
        return StvnTypeReference.resolveTypeDefinitionAtContext(constDecl, candidateType) != null
            || StvnPreludeBridge.resolvePreludeTypeDefinition(constDecl.getProject(), candidateType) != null;
    }

    private static @Nullable String resolveTerminalConstantValueText(
            ConstantDefinition startDecl,
            boolean scalarMetadataOnly
    ) {
        ConstantDefinition current = startDecl;
        Set<ConstantDefinition> visited = new HashSet<>();
        for (int depth = 0; depth < 16 && current != null && visited.add(current); depth++) {
            Value val = current.getValue();
            if (val == null || PsiTreeUtil.hasErrorElements(val)) {
                return null;
            }
            ValueKeyword directKw = val.getValueKeyword();
            if (directKw != null) {
                String kwText = directKw.getText().trim();
                if (!StvnVocabulary.BOOLEAN_KEYWORDS.contains(kwText)
                        && !StvnVocabulary.CONTROL_KEYWORDS.contains(kwText)) {
                    ConstantDefinition next = StvnPsiUtils.resolveTargetConstantDefinition(
                        StvnConstantReference.resolveConstantWithContext(directKw)
                    );
                    if (next != null) {
                        current = next;
                        continue;
                    }
                }
            }
            if (scalarMetadataOnly) {
                boolean validMetadataAtom = val.getBooleanValue() != null
                    || val.getIntegerLiteral() != null
                    || val.getFloatLiteral() != null
                    || val.getStringLiteral() != null
                    || (directKw != null && StvnVocabulary.BOOLEAN_KEYWORDS.contains(directKw.getText().trim()));
                if (!validMetadataAtom) {
                    return null;
                }
            }
            return val.getText().trim();
        }
        return null;
    }

    private static long countErrorDiagnostics(List<StvnDiagnostic> diagnostics) {
        return diagnostics.stream()
            .filter(d -> d.severity() == StvnDiagnostic.DiagnosticSeverity.ERROR)
            .count();
    }

    private static boolean hasErrorOverlappingSpan(
            List<StvnDiagnostic> diagnostics,
            int spanStart,
            int spanEnd
    ) {
        for (StvnDiagnostic d : diagnostics) {
            if (d.severity() == StvnDiagnostic.DiagnosticSeverity.ERROR
                    && d.startOffset() < spanEnd
                    && d.endOffset() > spanStart) {
                return true;
            }
        }
        return false;
    }
}
