package org.stvnadore.plugin.validation;

import com.intellij.codeInsight.daemon.impl.HighlightInfo;
import com.intellij.codeInsight.hints.BlockConstraints;
import com.intellij.codeInsight.hints.HorizontalConstraints;
import com.intellij.codeInsight.hints.InlayHintsSink;
import com.intellij.codeInsight.hints.presentation.InlayPresentation;
import com.intellij.codeInsight.hints.presentation.RootInlayPresentation;
import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.codeInspection.LocalInspectionEP;
import com.intellij.codeInspection.LocalInspectionTool;
import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.openapi.editor.Editor;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import org.jetbrains.annotations.NotNull;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.stvnadore.core.StvnCompiler;
import org.stvnadore.core.StvnParserConfig;
import org.stvnadore.core.StvnSourceOffsets;
import org.stvnadore.core.ir.StvnValue;
import org.stvnadore.plugin.documentation.StvnDocumentationProvider;
import org.stvnadore.plugin.hints.StvnInlayHintsCollector;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * End-to-end IntelliJ Platform parity, anti-stacking, quick-fix, hover, and inlay isolation suite
 * for Universal Unsigned Zero and Finite Numeric Domain alignment ({@code stvnadore-core} 2.0.1).
 */
@NullMarked
public final class StvnUniversalUnsignedZeroPluginAlignmentTest extends BasePlatformTestCase {

    private static final Pattern DIAGNOSTIC_TAG_PATTERN =
        Pattern.compile("\\[(stvn-core|stvn-plugin):([A-Z0-9_-]+)]");

    @Override
    protected String getTestDataPath() {
        return "src/test/resources/shared-fixtures";
    }

    private record ContractRow(
        String canonicalCode,
        String symbolicId,
        int startOffset,
        int endOffset,
        String messageSubstring
    ) {}

    private record BoundsFixtureTarget(String relativePath, int expectedErrors) {}

    public void testFourMirroredBoundsContractsAndValidBoundariesPassAEqualsPassB() throws Exception {
        List<BoundsFixtureTarget> invalidTargets = List.of(
            new BoundsFixtureTarget("syntax/invalid/bounds/universal_unsigned_zero_float_modes_and_bounds.stvn", 12),
            new BoundsFixtureTarget("syntax/invalid/bounds/float_subnormal_underflow_to_zero_32_and_64.stvn", 9),
            new BoundsFixtureTarget("syntax/invalid/bounds/universal_unsigned_zero_int_and_time_epoch_all_radices_astral.stvn", 24),
            new BoundsFixtureTarget("syntax/invalid/bounds/universal_unsigned_zero_explicit_and_implicit_sums.stvn", 8)
        );

        // Verify mirrored #equatable isolated fixtures contain updated prose and zero "NaN hazards"
        for (String eqRel : List.of(
                "metadata/valid/isolated/val_iso_float_32_equatable.stvn",
                "metadata/valid/isolated/val_iso_float_64_equatable.stvn")) {
            Path eqPath = Paths.get(getTestDataPath(), eqRel);
            assertTrue("Mirrored fixture must exist: " + eqPath, Files.exists(eqPath));
            String eqContent = Files.readString(eqPath, StandardCharsets.UTF_8);
            assertFalse("Stale 'NaN hazards' prose must be absent in " + eqRel, eqContent.contains("NaN hazards"));
            assertTrue("Expected 'binary floating-point approximation hazards' in " + eqRel,
                eqContent.contains("binary floating-point approximation hazards"));
            myFixture.configureByFile(eqRel);
            List<HighlightInfo> eqErrors = myFixture.doHighlighting().stream()
                .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
                .toList();
            assertTrue("Expected 0 errors in Pass A for " + eqRel + ", got: " + eqErrors, eqErrors.isEmpty());
        }

        // Verify valid unsigned zero & subnormal boundary fixture in Pass A
        String validBoundariesRel = "syntax/valid/scalars/unsigned_zero_and_subnormal_float_boundaries.stvn";
        assertTrue("Mirrored valid boundary fixture must exist",
            Files.exists(Paths.get(getTestDataPath(), validBoundariesRel)));
        myFixture.configureByFile(validBoundariesRel);
        List<HighlightInfo> validPassAErrors = myFixture.doHighlighting().stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
            .toList();
        assertTrue("Expected 0 errors in Pass A for " + validBoundariesRel + ", got: " + validPassAErrors,
            validPassAErrors.isEmpty());

        int totalVerifiedRows = 0;
        // Pass A: 0 local inspections enabled
        for (BoundsFixtureTarget target : invalidTargets) {
            List<ContractRow> rows = loadContractRows(target.relativePath());
            assertEquals("Unexpected contract row count for " + target.relativePath(),
                target.expectedErrors(), rows.size());
            totalVerifiedRows += rows.size();

            myFixture.configureByFile(target.relativePath());
            StvnSourceOffsets offsets = StvnSourceOffsets.fromSource(myFixture.getFile().getText());
            List<HighlightInfo> highlights = myFixture.doHighlighting();
            assertExactErrorContractParity(target.relativePath(), "Pass A", highlights, rows, offsets);
        }
        assertEquals("Expected 53 total E009 rows across the 4 bounds contracts", 53, totalVerifiedRows);

        // Pass B: All 30 registered STVN local inspections enabled
        LocalInspectionTool[] allStvnInspections = instantiateAll30StvnInspections();
        myFixture.enableInspections(allStvnInspections);
        try {
            myFixture.configureByFile(validBoundariesRel);
            List<HighlightInfo> validPassBErrors = myFixture.doHighlighting().stream()
                .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
                .toList();
            assertTrue("Expected 0 errors in Pass B for " + validBoundariesRel + ", got: " + validPassBErrors,
                validPassBErrors.isEmpty());

            for (BoundsFixtureTarget target : invalidTargets) {
                List<ContractRow> rows = loadContractRows(target.relativePath());
                myFixture.configureByFile(target.relativePath());
                StvnSourceOffsets offsets = StvnSourceOffsets.fromSource(myFixture.getFile().getText());
                List<HighlightInfo> highlights = myFixture.doHighlighting();
                assertExactErrorContractParity(target.relativePath(), "Pass B", highlights, rows, offsets);

                Set<String> seenSpanCodes = new HashSet<>();
                for (HighlightInfo h : highlights) {
                    String desc = h.getDescription();
                    if (desc == null) {
                        continue;
                    }
                    assertFalse("No WARN_FLOAT_PRECISION_LOSS stacking permitted on " + target.relativePath() + ": " + desc,
                        desc.contains(StvnDiagnosticCodes.WARN_FLOAT_PRECISION_LOSS));
                    assertFalse("No WARN_SUSPICIOUS_EPOCH_MAGNITUDE stacking permitted on " + target.relativePath() + ": " + desc,
                        desc.contains(StvnDiagnosticCodes.WARN_SUSPICIOUS_EPOCH_MAGNITUDE));
                    assertFalse("No W003 redundant-facet stacking permitted on " + target.relativePath() + ": " + desc,
                        desc.contains(":W003-"));
                    Matcher m = DIAGNOSTIC_TAG_PATTERN.matcher(desc);
                    if (m.find()) {
                        String key = h.getStartOffset() + ":" + h.getEndOffset() + ":" + m.group(2);
                        assertTrue("Duplicate highlight stacked at " + key + " in " + target.relativePath() + ": " + desc,
                            seenSpanCodes.add(key));
                    }
                }
            }
        } finally {
            myFixture.disableInspections(allStvnInspections);
        }
    }

    public void testPrecisionLossAntiStackingAndZeroNegativeZeroRoundingCandidates() {
        LocalInspectionTool[] allStvnInspections = instantiateAll30StvnInspections();
        myFixture.enableInspections(allStvnInspections);
        try {
            String source = """
                {
                  :defs {
                    :F32 { #size 32 } :Float
                  }
                  :type :Tuple(:Float :Float :Float :Float :F32 :F32 :F32)
                  :body (
                    -0.0
                    -0.00000000000000000000
                    -1.234567890123456789e-400
                    1.234567890123456789e-400
                    -1.234567890123456789e-50
                    -7.00649232162408535461864791644958065640130970938257885878534141944895541342930300743319094181060791015625e-46
                    -7.006492321624086e-46
                  )
                }
                """;
            PsiFile file = myFixture.configureByText("pw008_antistacking.stvn", source);
            List<HighlightInfo> highlights = myFixture.doHighlighting();

            List<HighlightInfo> errors = highlights.stream()
                .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
                .toList();
            assertEquals("Slots 1..6 must emit exact 6 E009 errors while slot 7 is valid: " + errors, 6, errors.size());

            List<HighlightInfo> precisionLossWarnings = highlights.stream()
                .filter(h -> h.getDescription() != null
                    && h.getDescription().contains(StvnDiagnosticCodes.WARN_FLOAT_PRECISION_LOSS))
                .toList();
            assertEquals("Strictly slot 7 (-7.006492321624086e-46 > 2^-150) may emit WARN_FLOAT_PRECISION_LOSS: "
                    + precisionLossWarnings,
                1, precisionLossWarnings.size());
            int slot7Offset = file.getText().indexOf("-7.006492321624086e-46");
            assertEquals(slot7Offset, precisionLossWarnings.get(0).getStartOffset());

            // Verify zero negative-zero rounding quick-fixes exist anywhere in the file
            for (String token : List.of(
                    "-0.0\n",
                    "-0.00000000000000000000",
                    "-1.234567890123456789e-400",
                    "1.234567890123456789e-400",
                    "-1.234567890123456789e-50",
                    "-7.00649232162408535461864")) {
                int off = file.getText().indexOf(token);
                assertTrue(off >= 0);
                myFixture.getEditor().getCaretModel().moveToOffset(off + 1);
                List<String> titles = myFixture.getAvailableIntentions().stream()
                    .map(IntentionAction::getText)
                    .toList();
                assertTrue("Must never offer Round literal to nearest IEEE-754 representation on E009 token "
                        + token.trim() + ": " + titles,
                    titles.stream().noneMatch(t -> t.startsWith("Round literal to nearest IEEE-754 representation")));
            }

            // Slot 7 valid subnormal > 2^-150 retains clean rounding quick-fix to -1.4E-45 (Float.toString(-Float.MIN_VALUE))
            myFixture.getEditor().getCaretModel().moveToOffset(slot7Offset + 2);
            List<IntentionAction> roundFixes = myFixture.filterAvailableIntentions(
                "Round literal to nearest IEEE-754 representation (-1.4E-45)"
            );
            assertEquals("Valid subnormal above zero-tie must retain WARN_FLOAT_PRECISION_LOSS rounding quick-fix: "
                    + myFixture.getAvailableIntentions().stream().map(IntentionAction::getText).toList(),
                1, roundFixes.size());
        } finally {
            myFixture.disableInspections(allStvnInspections);
        }
    }

    public void testQuickFixesAndBoundSuppressionAcrossFacetsConstantsAndBodyIncludingSums() {
        // 1. Positive quick-fix application across facets (column-preserving), #CONST RHS, and :body (including sums)
        assertSingleFixResolvesCleanly(
            "qf_exact_scale.stvn",
            """
            {
              :defs {
                :ExactMoney { #exact } :Float
                #ZERO_MONEY :ExactMoney -0.00
              }
              :type :ExactMoney
              :body -0.000
            }
            """,
            "-0.00\n",
            "Replace negative zero with '0.00'",
            "#ZERO_MONEY :ExactMoney 0.00"
        );

        assertSingleFixResolvesCleanly(
            "qf_float_sci.stvn",
            """
            {
              :type :Float
              :body -0.0e5
            }
            """,
            "-0.0e5",
            "Replace negative zero with '0.0'",
            ":body 0.0"
        );

        assertSingleFixResolvesCleanly(
            "qf_underflow_implicit_union.stvn",
            """
            {
              :defs {
                :F32 { #size 32 } :Float
                :Flex :Union(:String :F32 :Int)
              }
              :type :Flex
              :body -1.0e-50
            }
            """,
            "-1.0e-50",
            "Replace underflowing literal with '0.0'",
            ":body 0.0"
        );

        assertSingleFixResolvesCleanly(
            "qf_int_facet_alignment.stvn",
            """
            {
              :defs {
                :AlignedInt { #minIncl   -0x0 #maxExcl 10 } :Int
              }
              :type :AlignedInt
              :body 1
            }
            """,
            "-0x0",
            "Replace negative zero with '0'",
            ":AlignedInt { #minIncl   0 #maxExcl 10 } :Int"
        );

        assertSingleFixResolvesCleanly(
            "qf_signed_maxexcl_zero.stvn",
            """
            {
              :defs {
                :NegInt { #minIncl -10 #maxExcl -0 } :Int
              }
              :type :NegInt
              :body -5
            }
            """,
            "-0 }",
            "Replace negative zero with '0'",
            ":NegInt { #minIncl -10 #maxExcl 0 } :Int"
        );

        assertSingleFixResolvesCleanly(
            "qf_const_epoch_zero.stvn",
            """
            {
              :defs {
                :EpochMs { #ms } :TimeEpoch
                #EPOCH_Z :EpochMs -0b0
              }
              :type :EpochMs
              :body #EPOCH_Z
            }
            """,
            "-0b0",
            "Replace negative zero with '0'",
            "#EPOCH_Z :EpochMs 0"
        );

        assertSingleFixResolvesCleanly(
            "qf_implicit_opt_epoch_zero.stvn",
            """
            {
              :defs {
                :EpochMs { #ms } :TimeEpoch
              }
              :type :Option(:EpochMs)
              :body -0o0
            }
            """,
            "-0o0",
            "Replace negative zero with '0'",
            ":body 0"
        );

        // 2. Integer '-0' in :Float :body must offer 'Replace negative zero with '0.0'' and NEVER 'Append '.0' ... '-0.0''
        myFixture.configureByText(
            "qf_int_neg_zero_in_float.stvn",
            """
            {
              :type :Float
              :body -0
            }
            """
        );
        myFixture.doHighlighting();
        myFixture.getEditor().getCaretModel().moveToOffset(myFixture.getFile().getText().indexOf("-0") + 1);
        List<String> floatIntFixTitles = myFixture.getAvailableIntentions().stream()
            .map(IntentionAction::getText)
            .toList();
        assertFalse("Must never synthesize illegal '-0.0' via Append '.0': " + floatIntFixTitles,
            floatIntFixTitles.stream().anyMatch(t -> t.contains("'-0.0'")));
        assertTrue("Expected Replace negative zero with '0.0': " + floatIntFixTitles,
            floatIntFixTitles.contains("Replace negative zero with '0.0'"));

        // 3. Bound & cardinality floor suppression checks (#maxExcl 0.0, #size -0, #maxSize -0, #unsigned #maxExcl -0)
        assertZeroReplacementSuppressed(
            "qf_suppress_maxexcl_float.stvn",
            """
            {
              :defs {
                :StrictlyNeg { #maxExcl 0.0 } :Float
              }
              :type :StrictlyNeg
              :body -1.0e-400
            }
            """,
            "-1.0e-400",
            "Replace underflowing literal with '0.0'"
        );

        assertZeroReplacementSuppressed(
            "qf_suppress_size_and_maxsize.stvn",
            """
            {
              :defs {
                :BadBits { #size -0 } :Int
                :BadCap { #maxSize -0x0 } :String
                :BadUnsignedMax { #unsigned #maxExcl -0 } :Int
              }
              :type :Int
              :body 1
            }
            """,
            "#size -0",
            "Replace negative zero with '0'"
        );
        myFixture.getEditor().getCaretModel().moveToOffset(myFixture.getFile().getText().indexOf("-0x0") + 1);
        assertTrue("#maxSize -0x0 must suppress '0' replacement",
            myFixture.filterAvailableIntentions("Replace negative zero with '0'").isEmpty());
        myFixture.getEditor().getCaretModel().moveToOffset(
            myFixture.getFile().getText().indexOf("#maxExcl -0") + "#maxExcl ".length() + 1);
        assertTrue("{ #unsigned #maxExcl -0 } :Int must suppress empty-domain '0' replacement",
            myFixture.filterAvailableIntentions("Replace negative zero with '0'").isEmpty());
    }

    public void testHoverComplianceAndInlayHintIsolationAcrossStateAAndStateB() {
        // 1. State A hover & inlay isolation across :Tuple, :Seq, :Set, and :Map + Case B PoisonedSchema (:BadMinF64)
        String source = """
            {
              :defs {
                :F32 { #size 32 } :Float
                :EqFloat { #equatable #TRUE } :Float
                :EpochS { #s } :TimeEpoch
                :BadMinF64 { #minIncl -0.0 } :Float
                #BAD_CONST :F32 -1.0e-50
              }
              :type :Tuple(
                :BadMinF64
                :Tuple(:Float :Float)
                :Seq(:Int)
                :Set(:EqFloat)
                :Map(:String :EpochS)
              )
              :body (
                1.5
                (-0.0 42.5)
                [-0x0 7]
                [-1.0e-400 3.25]
                {["bad" -0o0] ["ok" 1700000000]}
              )
            }
            """;
        PsiFile file = myFixture.configureByText("hover_and_inlays.stvn", source);
        myFixture.doHighlighting();

        StvnDocumentationProvider docProvider = new StvnDocumentationProvider();

        // Metadata facet argument '-0.0' in '#minIncl -0.0' must report In Violation (never Satisfied)
        String facetDoc = generateDocAtSubstring(docProvider, file, "#minIncl -0.0", "#minIncl ".length() + 1);
        assertNotNull(facetDoc);
        assertTrue("Facet hover on -0.0 must report In Violation: " + facetDoc,
            facetDoc.contains("In Violation") && facetDoc.contains("E009-ERR_INVALID_NUMERIC_LITERAL"));
        assertFalse(facetDoc.contains(">Satisfied<"));

        // #CONST RHS '-1.0e-50' must report In Violation / Violated
        String constRhsDoc = generateDocAtSubstring(docProvider, file, "-1.0e-50", 2);
        assertNotNull(constRhsDoc);
        assertTrue("Const RHS hover on -1.0e-50 must report violation: " + constRhsDoc,
            (constRhsDoc.contains("In Violation") || constRhsDoc.contains("Violated"))
                && constRhsDoc.contains("E009-ERR_INVALID_NUMERIC_LITERAL"));
        assertFalse(constRhsDoc.contains(">Satisfied<"));

        // Case B grounded PoisonedSchema (:BadMinF64) on valid :body '1.5' must report Suspended (Degraded Schema)
        String degradedBodyDoc = generateDocAtSubstring(docProvider, file, "1.5\n", 1);
        assertNotNull(degradedBodyDoc);
        assertTrue("Case B PoisonedSchema :body slot must report Suspended (Degraded Schema): " + degradedBodyDoc,
            degradedBodyDoc.contains("Suspended (Degraded Schema)"));

        // :body negative-zero and subnormal-underflow leaves must report violation and never "NaN hazards"
        for (String badBodyToken : List.of("(-0.0", "[-0x0", "[-1.0e-400", "-0o0]")) {
            int delta = badBodyToken.startsWith("(") || badBodyToken.startsWith("[") ? 2 : 1;
            String leafDoc = generateDocAtSubstring(docProvider, file, badBodyToken, delta);
            assertNotNull("Expected hover doc on " + badBodyToken, leafDoc);
            assertTrue("Hover on " + badBodyToken + " must report violation: " + leafDoc,
                (leafDoc.contains("In Violation") || leafDoc.contains("Violated"))
                    && leafDoc.contains("E009-ERR_INVALID_NUMERIC_LITERAL"));
            assertFalse("Hover on " + badBodyToken + " must never report Satisfied: " + leafDoc,
                leafDoc.contains(">Satisfied<") || leafDoc.contains("Satisfied (Precision Loss)"));
            assertFalse(leafDoc.contains("NaN hazards"));
        }

        // Verify :EqFloat schema hover contains zero stale "NaN hazards" prose
        String eqSchemaDoc = generateDocAtSubstring(docProvider, file, ":EqFloat {", 2);
        assertNotNull(eqSchemaDoc);
        assertFalse("Float schema hover must contain zero 'NaN hazards' prose: " + eqSchemaDoc,
            eqSchemaDoc.contains("NaN hazards"));

        // Verify inlay hints: 0 scalar inlays at the endOffset of every E009 literal, while valid siblings retain inlays
        Map<Integer, List<String>> inlaysByOffset = collectInlaysByOffset(file);
        String text = file.getText();
        assertFalse("(-0.0 must emit 0 scalar inlays: " + inlaysByOffset,
            inlaysByOffset.containsKey(text.indexOf("(-0.0") + "(-0.0".length()));
        assertTrue("Valid sibling 42.5 in :Tuple must retain its inlay: " + inlaysByOffset,
            inlaysByOffset.containsKey(text.indexOf("42.5)") + "42.5".length()));

        assertFalse("[-0x0 must emit 0 scalar inlays: " + inlaysByOffset,
            inlaysByOffset.containsKey(text.indexOf("[-0x0") + "[-0x0".length()));
        assertTrue("Valid sibling 7 in :Seq must retain its inlay: " + inlaysByOffset,
            inlaysByOffset.containsKey(text.indexOf("7]") + 1));

        assertFalse("[-1.0e-400 must emit 0 scalar inlays: " + inlaysByOffset,
            inlaysByOffset.containsKey(text.indexOf("[-1.0e-400") + "[-1.0e-400".length()));
        assertTrue("Valid sibling 3.25 in :Set must retain its inlay: " + inlaysByOffset,
            inlaysByOffset.containsKey(text.indexOf("3.25]") + "3.25".length()));

        assertFalse("-0o0 in :Map must emit 0 scalar inlays: " + inlaysByOffset,
            inlaysByOffset.containsKey(text.indexOf("-0o0]") + "-0o0".length()));
        assertTrue("Valid sibling 1700000000 in :Map must retain its inlay: " + inlaysByOffset,
            inlaysByOffset.containsKey(text.indexOf("1700000000]}") + "1700000000".length()));

        // 2. State B pure-PSI fallback (with a Pass 1 syntax error elsewhere suspending Core lowering)
        PsiFile stateBFile = myFixture.configureByText(
            "state_b_hover_and_inlays.stvn",
            """
            {
              :defs {
                :SyntaxBreak { #minSize } :String
                :EpochMs { #ms } :TimeEpoch
              }
              :type :Tuple(:Float :EpochMs)
              :body (-0.0 -0b0)
            }
            """
        );
        myFixture.doHighlighting();
        String stateBFloatDoc = generateDocAtSubstring(docProvider, stateBFile, "-0.0", 1);
        assertNotNull(stateBFloatDoc);
        assertTrue("State B pure-PSI hover on -0.0 must report In Violation: " + stateBFloatDoc,
            stateBFloatDoc.contains("In Violation") && stateBFloatDoc.contains("E009-ERR_INVALID_NUMERIC_LITERAL"));
        String stateBIntDoc = generateDocAtSubstring(docProvider, stateBFile, "-0b0", 1);
        assertNotNull(stateBIntDoc);
        assertTrue("State B pure-PSI hover on -0b0 must report In Violation: " + stateBIntDoc,
            stateBIntDoc.contains("In Violation") && stateBIntDoc.contains("E009-ERR_INVALID_NUMERIC_LITERAL"));
        Map<Integer, List<String>> stateBInlays = collectInlaysByOffset(stateBFile);
        assertFalse("State B -0.0 must emit 0 scalar inlays",
            stateBInlays.containsKey(stateBFile.getText().indexOf("-0.0") + 4));
        assertFalse("State B -0b0 must emit 0 scalar inlays",
            stateBInlays.containsKey(stateBFile.getText().indexOf("-0b0") + 4));
    }

    private void assertSingleFixResolvesCleanly(
        String fileName,
        String source,
        String targetNeedle,
        String expectedFixLabel,
        String expectedMutatedSubstring
    ) {
        PsiFile file = myFixture.configureByText(fileName, source);
        myFixture.doHighlighting();
        int idx = file.getText().indexOf(targetNeedle);
        assertTrue("Missing target needle '" + targetNeedle + "' in " + fileName, idx >= 0);
        myFixture.getEditor().getCaretModel().moveToOffset(idx + 1);
        List<IntentionAction> matching = myFixture.filterAvailableIntentions(expectedFixLabel);
        assertEquals("Expected quick-fix '" + expectedFixLabel + "' on " + fileName + "; available="
            + myFixture.getAvailableIntentions().stream().map(IntentionAction::getText).toList(),
            1, matching.size());
        String preview = myFixture.getIntentionPreviewText(matching.get(0));
        assertTrue("Intention preview must contain '" + expectedMutatedSubstring + "', got:\n" + preview,
            preview.contains(expectedMutatedSubstring));
        myFixture.launchAction(matching.get(0));
        assertTrue("Mutated buffer must contain '" + expectedMutatedSubstring + "', got:\n" + myFixture.getFile().getText(),
            myFixture.getFile().getText().contains(expectedMutatedSubstring));
        if (!source.contains("-0.000")) {
            List<HighlightInfo> postErrors = myFixture.doHighlighting().stream()
                .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
                .toList();
            assertTrue("Expected 0 errors after applying '" + expectedFixLabel + "' in " + fileName
                + ", got: " + postErrors, postErrors.isEmpty());
        }
    }

    private void assertZeroReplacementSuppressed(
        String fileName,
        String source,
        String targetNeedle,
        String forbiddenFixLabel
    ) {
        PsiFile file = myFixture.configureByText(fileName, source);
        myFixture.doHighlighting();
        int idx = file.getText().indexOf(targetNeedle);
        assertTrue("Missing needle '" + targetNeedle + "'", idx >= 0);
        int caretOffset = targetNeedle.contains(" ")
            ? idx + targetNeedle.indexOf(' ') + 2
            : idx + 1;
        myFixture.getEditor().getCaretModel().moveToOffset(caretOffset);
        assertTrue("Quick-fix '" + forbiddenFixLabel + "' must be suppressed on " + targetNeedle,
            myFixture.filterAvailableIntentions(forbiddenFixLabel).isEmpty());
    }

    private @Nullable String generateDocAtSubstring(
        StvnDocumentationProvider provider,
        PsiFile file,
        String substring,
        int innerDelta
    ) {
        int idx = file.getText().indexOf(substring);
        assertTrue("Substring not found: " + substring, idx >= 0);
        PsiElement leaf = file.findElementAt(idx + innerDelta);
        assertNotNull("No PSI leaf at offset for " + substring, leaf);
        Editor editor = myFixture.getEditor();
        PsiElement target = provider.getCustomDocumentationElement(editor, file, leaf, idx + innerDelta);
        if (target == null) {
            target = leaf;
        }
        return provider.generateDoc(target, leaf);
    }

    private Map<Integer, List<String>> collectInlaysByOffset(PsiFile file) {
        Map<Integer, List<String>> byOffset = new LinkedHashMap<>();
        StvnInlayHintsCollector collector = new StvnInlayHintsCollector(myFixture.getEditor());
        collector.collect(file, myFixture.getEditor(), new InlayHintsSink() {
            @Override
            public void addInlineElement(
                int offset,
                boolean relatesToPrecedingText,
                @NotNull InlayPresentation presentation,
                boolean placeAtTheEndOfLine
            ) {
                byOffset.computeIfAbsent(offset, k -> new ArrayList<>()).add(presentation.toString());
            }

            @Override
            public void addBlockElement(
                int offset,
                boolean relatesToPrecedingText,
                boolean showAbove,
                int priority,
                @NotNull InlayPresentation presentation
            ) {
            }

            @Override
            public void addInlineElement(
                int offset,
                @NotNull RootInlayPresentation<?> presentation,
                @Nullable HorizontalConstraints constraints
            ) {
            }

            @Override
            public void addBlockElement(
                int logicalLine,
                boolean showAbove,
                @NotNull RootInlayPresentation<?> presentation,
                @Nullable BlockConstraints constraints
            ) {
            }
        });
        return byOffset;
    }

    private LocalInspectionTool[] instantiateAll30StvnInspections() {
        LocalInspectionTool[] tools = LocalInspectionEP.LOCAL_INSPECTION.getExtensionList().stream()
            .filter(ep -> "STVN".equals(ep.language))
            .map(ep -> (LocalInspectionTool) ep.instantiateTool())
            .toArray(LocalInspectionTool[]::new);
        assertEquals("Expected all 30 STVN local inspections registered in plugin.xml", 30, tools.length);
        return tools;
    }

    private List<ContractRow> loadContractRows(String relativeFixturePath) throws Exception {
        Path fixturePath = Paths.get(getTestDataPath(), relativeFixturePath);
        assertTrue("Mirrored fixture must exist: " + fixturePath, Files.exists(fixturePath));
        String fileName = fixturePath.getFileName().toString();
        String baseName = fileName.substring(0, fileName.lastIndexOf('.'));
        Path contractPath = fixturePath.resolveSibling(baseName + ".contract.stvn_i");
        assertTrue("Mirrored contract sidecar must exist: " + contractPath, Files.exists(contractPath));

        String content = Files.readString(contractPath, StandardCharsets.UTF_8);
        var compiled = StvnCompiler.compile(content, contractPath.toAbsolutePath().toString(), StvnParserConfig.DEFAULT);
        assertFalse("Contract compilation failed for " + contractPath + ": " + compiled.diagnostics(),
            compiled.hasErrors());
        var payload = compiled.document().orElseThrow().requirePayload();
        StvnValue.StvnSeq seq = (StvnValue.StvnSeq) payload;
        List<ContractRow> rows = new ArrayList<>(seq.elements().size());
        for (StvnValue elem : seq.elements()) {
            StvnValue.StvnTuple tuple = (StvnValue.StvnTuple) elem;
            String canon = ((StvnValue.StvnEnum) tuple.elements().get(0)).variantTag();
            String sym = ((StvnValue.StvnEnum) tuple.elements().get(1)).variantTag();
            int start = ((StvnValue.StvnInt) tuple.elements().get(5)).value().intValueExact();
            int end = ((StvnValue.StvnInt) tuple.elements().get(6)).value().intValueExact();
            String msg = ((StvnValue.StvnString) tuple.elements().get(7)).value();
            rows.add(new ContractRow(
                canon.startsWith("#") ? canon.substring(1) : canon,
                sym.startsWith("#") ? sym.substring(1) : sym,
                start,
                end,
                msg
            ));
        }
        return rows;
    }

    private static void assertExactErrorContractParity(
        String relativePath,
        String passLabel,
        List<HighlightInfo> highlights,
        List<ContractRow> expectedRows,
        StvnSourceOffsets offsets
    ) {
        List<HighlightInfo> errors = highlights.stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
            .toList();
        assertEquals(passLabel + " ERROR count mismatch in " + relativePath + ": " + errors,
            expectedRows.size(), errors.size());

        for (ContractRow row : expectedRows) {
            var utf16 = offsets.codePointRangeToUtf16(row.startOffset(), row.endOffset());
            String expectedTag = "[stvn-core:" + row.canonicalCode() + "-" + row.symbolicId() + "]";
            boolean matched = errors.stream().anyMatch(h ->
                h.getStartOffset() == utf16.startOffset()
                    && h.getEndOffset() == utf16.endOffset()
                    && h.getDescription() != null
                    && h.getDescription().contains(expectedTag)
                    && h.getDescription().contains(row.messageSubstring())
            );
            assertTrue(passLabel + " missing exact highlight " + expectedTag + " at UTF-16 ["
                + utf16.startOffset() + ", " + utf16.endOffset() + ") ('" + row.messageSubstring()
                + "') in " + relativePath + "; actual=" + errors, matched);
        }
    }
}
