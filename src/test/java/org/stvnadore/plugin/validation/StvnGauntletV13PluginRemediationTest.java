package org.stvnadore.plugin.validation;

import com.intellij.codeInsight.daemon.impl.HighlightInfo;
import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.codeInspection.LocalInspectionEP;
import com.intellij.codeInspection.LocalInspectionTool;
import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.stvnadore.plugin.documentation.StvnDocumentationProvider;
import org.stvnadore.plugin.documentation.StvnExemplarValueGenerator;
import org.stvnadore.plugin.navigation.StvnGotoDeclarationHandler;
import org.stvnadore.psi.MapEntry;
import org.stvnadore.psi.MapLiteral;
import org.stvnadore.psi.TypeDefinition;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * End-to-end IntelliJ Platform regression test suite verifying all eight Gauntlet v13 plugin
 * remediation targets ({@code Targets P1} through {@code P8}) across both {@code Pass A}
 * ({@code 0} local inspections enabled) and {@code Pass B} (all {@code 30} STVN local inspections enabled).
 */
@NullMarked
public final class StvnGauntletV13PluginRemediationTest extends BasePlatformTestCase {

    private final StvnDocumentationProvider docProvider = new StvnDocumentationProvider();
    private final StvnGotoDeclarationHandler gotoHandler = new StvnGotoDeclarationHandler();

    private LocalInspectionTool[] instantiateAll30StvnInspections() {
        LocalInspectionTool[] tools = LocalInspectionEP.LOCAL_INSPECTION.getExtensionList().stream()
            .filter(ep -> "STVN".equals(ep.language))
            .map(ep -> (LocalInspectionTool) ep.instantiateTool())
            .toArray(LocalInspectionTool[]::new);
        assertEquals("Expected all 30 STVN local inspections registered in plugin.xml", 30, tools.length);
        return tools;
    }

    private String generateHoverAt(PsiFile file, int offset) {
        PsiElement original = file.findElementAt(offset);
        assertNotNull("Expected PSI leaf at offset " + offset, original);
        PsiElement target = docProvider.getCustomDocumentationElement(
            myFixture.getEditor(),
            file,
            original,
            offset
        );
        if (target == null) {
            target = original;
        }
        String html = docProvider.generateDoc(target, original);
        return html != null ? html : "";
    }

    private @Nullable String generateQuickNavigateAt(PsiFile file, int offset) {
        PsiElement original = file.findElementAt(offset);
        assertNotNull("Expected PSI leaf at offset " + offset, original);
        PsiElement target = docProvider.getCustomDocumentationElement(
            myFixture.getEditor(),
            file,
            original,
            offset
        );
        if (target == null) {
            target = original;
        }
        return docProvider.getQuickNavigateInfo(target, original);
    }

    /**
     * Target P1: Verifies {@code :meta} ({@code KW_META}) navigation, underline range, {@code Ctrl+Hover},
     * and documentation hover resolution to {@code :StvnDocumentMeta} in {@code :org/stvnadore/prelude/meta}.
     */
    public void testTargetP1_MetaKeywordNavigationRangeQuickNavigateAndHoverParity() {
        String source = """
            {
              :meta {
                #name "v13_meta_nav"
                #domain "telemetry"
                #kind #BODY
              }
              :type :Int
              :body 42
            }
            """;
        PsiFile file = myFixture.configureByText("v13_meta_nav.telemetry.stvn", source);
        int metaOffset = source.indexOf(":meta") + 2;
        PsiElement metaLeaf = file.findElementAt(metaOffset);
        assertNotNull(metaLeaf);

        TextRange navRange = gotoHandler.getGotoDeclarationRange(metaLeaf, metaOffset, myFixture.getEditor());
        assertNotNull("Expected 5-char ':meta' underline range", navRange);
        assertEquals(":meta", source.substring(navRange.getStartOffset(), navRange.getEndOffset()));

        PsiElement[] targets = gotoHandler.getGotoDeclarationTargets(metaLeaf, metaOffset, myFixture.getEditor());
        assertNotNull("Expected Ctrl+Click target on ':meta'", targets);
        assertEquals(1, targets.length);
        assertTrue(targets[0] instanceof TypeDefinition);
        TypeDefinition metaTypeDef = (TypeDefinition) targets[0];
        assertEquals(":StvnDocumentMeta", metaTypeDef.getTypeDefTarget().getText().trim());
        assertEquals("prelude.stvn_core.stvn_d", metaTypeDef.getContainingFile().getName());

        String quickNav = generateQuickNavigateAt(file, metaOffset);
        assertNotNull(quickNav);
        assertTrue(quickNav.contains("Root Metadata Section: :meta -> :org/stvnadore/prelude/meta/StvnDocumentMeta"));

        String hoverHtml = generateHoverAt(file, metaOffset);
        assertTrue("Expected Root Metadata Section header on ':meta' hover:\n" + hoverHtml,
            hoverHtml.contains("<b>Root Metadata Section:</b> <code>:meta</code> &rarr; <code>:org/stvnadore/prelude/meta/StvnDocumentMeta</code>"));
        assertTrue("Expected delegated ':StvnDocumentMeta' schema documentation:\n" + hoverHtml,
            hoverHtml.contains(":StvnDocumentMeta"));
    }

    /**
     * Target P2: Verifies {@code <ul><li>} multi-diagnostic bullet formatting, hovered escape sub-span bolding,
     * and Pass 1 lexical {@code Exemplar Value:} suppression (while preserving semantic {@code E012} exemplars).
     */
    public void testTargetP2_MultiErrorBulletListEscapeFocusAndLexicalExemplarSuppression() {
        String source = """
            {
              :meta {
                #name "v13_corrupt_strings"
                #kind #BODY
              }
              :defs {
                :ShortCode { #minSize 4 #maxSize 8 } :String
                #LEXICAL_BAD :ShortCode "a\\qb"
              }
              :type :Tuple( :ShortCode :ShortCode :ShortCode )
              :body (
                "x\\qy\\u12G4z"
                "ab"
                #LEXICAL_BAD
              )
            }
            """;
        PsiFile file = myFixture.configureByText("v13_corrupt_strings.stvn", source);
        myFixture.doHighlighting();

        // 1. Multi-error corrupt simple string renders <ul><li> bullets and bolds hovered non-hex escape
        int uEscOffset = source.indexOf("\\u12G4") + 2;
        String multiErrHover = generateHoverAt(file, uEscOffset);
        assertTrue("Multi-diagnostic string hover must render <ul><li> list:\n" + multiErrHover,
            multiErrHover.contains("<ul ") && multiErrHover.contains("<li>"));
        assertTrue("Hovered \\u12G4 escape error must be bolded:\n" + multiErrHover,
            multiErrHover.contains("<li><b>"));
        assertFalse("Pass 1 lexical E002 failure must suppress 'Exemplar Value:' on corrupt string:\n" + multiErrHover,
            multiErrHover.contains("Exemplar Value:"));

        // 2. Pass 1 lexical failure on #CONST reference in :body also suppresses Exemplar Value
        int constRefOffset = source.lastIndexOf("#LEXICAL_BAD") + 2;
        String constRefHover = generateHoverAt(file, constRefOffset);
        assertFalse("Pass 1 lexical failure on #CONST string must suppress 'Exemplar Value:':\n" + constRefHover,
            constRefHover.contains("Exemplar Value:"));

        // 3. Semantic E012 length violation on lexically valid "ab" retains Exemplar Value
        int semanticShortOffset = source.indexOf("\"ab\"") + 1;
        String semanticHover = generateHoverAt(file, semanticShortOffset);
        assertTrue("Semantic E012 violation on valid string must retain 'Exemplar Value:':\n" + semanticHover,
            semanticHover.contains("Exemplar Value:"));
    }

    /**
     * Target P3: Verifies 3-mode {@code :Float} hover clarity, root {@code :Float} representation switching,
     * and the 3-option empty {@code {} :Float} ({@code E003}) menu across {@code Pass A} and {@code Pass B}.
     */
    public void testTargetP3_FloatHoverModesRootRepresentationSwitcherAndEmptyBlockMenu() {
        String hoverDoc = """
            {
              :meta {
                #name "v13_float_modes"
                #kind #BODY
              }
              :defs {
                :DefaultGain :Float
                :SingleGain { #size 32 } :Float
                :ExactLedger { #exact #maxSize 18 } :Float
                :ContinuousOnly { #minExcl 0.0 #maxIncl 1.0 } :Float
                :DerivedGain :SingleGain
                #LAW2_FLOAT :Float 1.5
              }
              :type :Tuple( :DefaultGain :SingleGain :ExactLedger )
              :body ( 1.0 2.0 3.0 )
            }
            """;
        PsiFile file = myFixture.configureByText("v13_float_modes.stvn", hoverDoc);
        myFixture.doHighlighting();

        String defaultHover = generateHoverAt(file, hoverDoc.indexOf(":DefaultGain") + 2);
        assertTrue(defaultHover.contains("64-bit IEEE-754 double precision"));
        assertTrue(defaultHover.contains("omit '#size 64'"));

        String singleHover = generateHoverAt(file, hoverDoc.indexOf(":SingleGain") + 2);
        assertTrue(singleHover.contains("32-bit IEEE-754 single precision"));

        String exactHover = generateHoverAt(file, hoverDoc.indexOf(":ExactLedger") + 2);
        assertTrue(exactHover.contains("Arbitrary-precision decimal"));

        LocalInspectionTool[] all30 = instantiateAll30StvnInspections();
        for (boolean passB : new boolean[]{false, true}) {
            if (passB) {
                myFixture.enableInspections(all30);
            }
            try {
                myFixture.configureByText("v13_float_modes.stvn", hoverDoc);
                myFixture.doHighlighting();

                // Default 64-bit ':Float' offers '#size 32' and '#exact' (count == 1)
                myFixture.getEditor().getCaretModel().moveToOffset(
                    hoverDoc.indexOf(":Float", hoverDoc.indexOf(":DefaultGain")) + 2
                );
                IntentionAction cfg32 = myFixture.findSingleIntention("Configure as 32-bit IEEE-754 ':Float' ('#size 32')");
                IntentionAction cfgExact = myFixture.findSingleIntention("Configure as arbitrary-precision decimal ':Float' ('#exact')");
                assertTrue(myFixture.getIntentionPreviewText(cfg32).contains(":DefaultGain { #size 32 } :Float"));
                assertTrue(myFixture.getIntentionPreviewText(cfgExact).contains(":DefaultGain { #exact } :Float"));

                // '#size 32' offers default 64-bit removal and '#exact' replacement
                myFixture.getEditor().getCaretModel().moveToOffset(hoverDoc.indexOf("#size 32") + 2);
                IntentionAction use64 = myFixture.findSingleIntention("Use default 64-bit ':Float' (remove '#size 32')");
                IntentionAction toExact = myFixture.findSingleIntention("Replace '#size 32' with '#exact'");
                assertTrue(myFixture.getIntentionPreviewText(use64).contains(":SingleGain :Float"));
                assertTrue(myFixture.getIntentionPreviewText(toExact).contains(":SingleGain { #exact } :Float"));

                // '#exact' with '#maxSize 18' suppresses switching away from '#exact' (would trigger E008)
                myFixture.getEditor().getCaretModel().moveToOffset(hoverDoc.indexOf("#exact") + 2);
                assertTrue(myFixture.filterAvailableIntentions("Replace '#exact' with '#size 32'").isEmpty());

                // Continuous-only '#minExcl'/'#maxIncl' suppresses switching to '#exact'
                myFixture.getEditor().getCaretModel().moveToOffset(
                    hoverDoc.indexOf(":Float", hoverDoc.indexOf(":ContinuousOnly")) + 2
                );
                assertEquals(1, myFixture.filterAvailableIntentions("Configure as 32-bit IEEE-754 ':Float' ('#size 32')").size());
                assertTrue(myFixture.filterAvailableIntentions("Configure as arbitrary-precision decimal ':Float' ('#exact')").isEmpty());

                // '#CONST :Float' never offers inline facet mode switchers (Law 2)
                myFixture.getEditor().getCaretModel().moveToOffset(
                    hoverDoc.indexOf(":Float", hoverDoc.indexOf("#LAW2_FLOAT")) + 2
                );
                assertTrue(myFixture.filterAvailableIntentions("Configure as 32-bit IEEE-754 ':Float'").isEmpty());

                // Empty '{} :Float' vs '#CONST {} :Float' (P3.3)
                String emptyFloatDoc = """
                    {
                      :defs {
                        :EmptyGain {} :Float
                        #BAD_CONST {} :Float 1.0
                      }
                      :type :EmptyGain
                      :body 1.0
                    }
                    """;
                myFixture.configureByText("v13_empty_float.stvn", emptyFloatDoc);
                myFixture.doHighlighting();

                int emptyBraceOff = emptyFloatDoc.indexOf("{}");
                int emptyFloatTokOff = emptyFloatDoc.indexOf(":Float", emptyBraceOff) + 2;
                for (int caret : new int[]{emptyBraceOff + 1, emptyFloatTokOff}) {
                    myFixture.getEditor().getCaretModel().moveToOffset(caret);
                    IntentionAction e32 = myFixture.findSingleIntention(
                        "Configure as 32-bit IEEE-754 ':Float' ('{ #size 32 }')"
                    );
                    IntentionAction eEx = myFixture.findSingleIntention(
                        "Configure as arbitrary-precision decimal ':Float' ('{ #exact }')"
                    );
                    IntentionAction e64 = myFixture.findSingleIntention(
                        "Use default 64-bit ':Float' (remove empty '{}')"
                    );
                    assertTrue(myFixture.getIntentionPreviewText(e32).contains(":EmptyGain { #size 32 } :Float"));
                    assertTrue(myFixture.getIntentionPreviewText(eEx).contains(":EmptyGain { #exact } :Float"));
                    assertTrue(myFixture.getIntentionPreviewText(e64).contains(":EmptyGain :Float"));
                }

                // '#CONST {} :Float' offers only generic empty constraint block removal (0 Float mode fixes)
                int constEmptyOff = emptyFloatDoc.lastIndexOf("{}") + 1;
                myFixture.getEditor().getCaretModel().moveToOffset(constEmptyOff);
                assertTrue(myFixture.filterAvailableIntentions("Configure as 32-bit IEEE-754").isEmpty());
                IntentionAction removeConstEmpty = myFixture.findSingleIntention("Remove empty type constraint block '{}'");
                assertTrue(myFixture.getIntentionPreviewText(removeConstEmpty).contains("#BAD_CONST :Float 1.0"));
            } finally {
                if (passB) {
                    myFixture.disableInspections(all30);
                }
            }
        }
    }

    /**
     * Target P4: Verifies both the mirrored {@code epigraphy_astral_usv_lexical_bounds_and_malformed_fences.epigraphy.stvn_i}
     * shared fixture and the full Stage 4 document (with {@code :defs} {@code E040}/{@code E008}, nested
     * {@code """[INNER]...[INNER]"""} inside {@code """[EPIGRAPH]...[EPIGRAPH]"""}, and multi-line {@code E025}/{@code E026})
     * under 30-inspection mode: all red {@code E012} squigglies fire with zero {@code PW004} stacking and valid astral USV padding.
     */
    public void testTargetP4_Stage4EpigraphyAstralUsvE012DeconflictionAndQuickFixPadding() throws IOException {
        LocalInspectionTool[] all30 = instantiateAll30StvnInspections();
        for (LocalInspectionTool tool : all30) {
            if (tool instanceof StvnStringCapacityInspection strCap) {
                strCap.inspectPayload = true;
                strCap.thresholdCapacity = 2;
            }
        }
        myFixture.enableInspections(all30);
        try {
            // 1. Mirrored upstream shared-fixture pair
            Path fixturesRoot = Path.of("src/test/resources/shared-fixtures/syntax/invalid/strings");
            String helperContent = Files.readString(
                fixturesRoot.resolve("epigraphy_defs_helper.epigraphy.stvn_di"),
                StandardCharsets.UTF_8
            );
            String epigraphyContent = Files.readString(
                fixturesRoot.resolve("epigraphy_astral_usv_lexical_bounds_and_malformed_fences.epigraphy.stvn_i"),
                StandardCharsets.UTF_8
            );
            myFixture.addFileToProject("epigraphy_defs_helper.epigraphy.stvn_di", helperContent);
            myFixture.configureByText(
                "epigraphy_astral_usv_lexical_bounds_and_malformed_fences.epigraphy.stvn_i",
                epigraphyContent
            );
            List<HighlightInfo> mirroredHighlights = myFixture.doHighlighting();
            List<HighlightInfo> mirroredE012 = mirroredHighlights.stream()
                .filter(h -> h.getSeverity() == HighlightSeverity.ERROR
                    && h.getDescription() != null
                    && h.getDescription().contains("[stvn-core:E012-ERR_CONSTRAINT_VIOLATION]"))
                .toList();
            assertEquals("Mirrored epigraphy fixture must emit all 5 red E012 squigglies: " + mirroredE012,
                5, mirroredE012.size());

            // 2. Full Stage 4 document with :defs E040 + E008, nested [INNER] inside [EPIGRAPH], and E025/E026 sibling fences
            String stage4Doc = """
                {
                  :meta {
                    #name "v13_stage4_epigraphy_strings_usv_fences_and_raw_tags"
                    #domain "epigraphy"
                    #kind #BODY_INCLUDE
                  }
                  :defs {
                    :GlyphPair { #minSize 2 #maxSize 2 } :String
                    :SteleCode { #minExcl "B0" #maxExcl "ZZ99" } :String
                    :TrapOverrideStringMax { #maxSize 4 } :GlyphPair
                    :TrapStringBitSize { #size 64 } :String
                  }
                  :type :Tuple(
                    :GlyphPair
                    :GlyphPair
                    :SteleCode
                    :SteleCode
                    :String
                    :String
                    :String
                  )
                  :body (
                    "\uD83D\uDD2C"
                    "\uD83D\uDD2C\uD83E\uDDEA\uD83C\uDF0B"
                    "B0"
                    "ZZ99"
                    \"\"\"[EPIGRAPH]
                      \"\"\"[INNER]
                        nested epigraph payload[INNER]\"\"\"[EPIGRAPH]\"\"\"
                    \"\"\"[ALPHA]
                      mismatched fence[BETA]\"\"\"
                    \"\"\"->[LEGACY]
                      prohibited arrow[LEGACY]\"\"\"
                  )
                }
                """;
            PsiFile stage4File = myFixture.configureByText(
                "v13_stage4_epigraphy_strings_usv_fences_and_raw_tags.epigraphy.stvn_i",
                stage4Doc
            );
            List<HighlightInfo> stage4Highlights = myFixture.doHighlighting();
            List<HighlightInfo> stage4E012 = stage4Highlights.stream()
                .filter(h -> h.getSeverity() == HighlightSeverity.ERROR
                    && h.getDescription() != null
                    && h.getDescription().contains("[stvn-core:E012-ERR_CONSTRAINT_VIOLATION]"))
                .toList();
            assertEquals("Stage 4 document must emit all 4 red E012 squigglies: " + stage4E012,
                4, stage4E012.size());
            int astralOverflowStart = stage4Doc.indexOf("\"\uD83D\uDD2C\uD83E\uDDEA\uD83C\uDF0B\"");
            int astralOverflowEnd = astralOverflowStart + "\"\uD83D\uDD2C\uD83E\uDDEA\uD83C\uDF0B\"".length();
            assertTrue("PW004 must yield on fatal #maxSize overflow (0 PW004 warnings on 3-USV astral slot)",
                stage4Highlights.stream().noneMatch(h ->
                    h.getStartOffset() == astralOverflowStart
                        && h.getEndOffset() == astralOverflowEnd
                        && h.getDescription() != null
                        && h.getDescription().contains("WARN_STRING_LITERAL_CAPACITY_OVERFLOW")));

            // Verify astral USV padding on "🔬" -> '"🔬_"' (no broken UTF-16 surrogate split)
            int shortAstralOff = stage4Doc.indexOf("\"\uD83D\uDD2C\"") + 1;
            myFixture.getEditor().getCaretModel().moveToOffset(shortAstralOff);
            List<IntentionAction> padFixes = myFixture.filterAvailableIntentions("Pad string to minimum length 2");
            assertEquals("Expected single astral pad quick-fix on '\"🔬\"'", 1, padFixes.size());
            String padPreview = myFixture.getIntentionPreviewText(padFixes.get(0));
            assertTrue("Astral pad preview must produce '\"🔬_\"':\n" + padPreview,
                padPreview.contains("\"\uD83D\uDD2C_\""));

            // Verify pure-PSI State B hover fallback emits [stvn-core:E012-ERR_CONSTRAINT_VIOLATION] on "ZZ99"
            String stateBDoc = stage4Doc.replace(":type :Tuple(", ":defs { :SuspendPass3 :Int }\n  :type :Tuple(");
            PsiFile stateBFile = myFixture.configureByText("v13_stage4_state_b.epigraphy.stvn_i", stateBDoc);
            myFixture.doHighlighting();
            String zzHover = generateHoverAt(stateBFile, stateBDoc.lastIndexOf("\"ZZ99\"") + 1);
            assertTrue("State B hover on '\"ZZ99\"' must report [stvn-core:E012-ERR_CONSTRAINT_VIOLATION]:\n" + zzHover,
                zzHover.contains("[stvn-core:E012-ERR_CONSTRAINT_VIOLATION]"));
        } finally {
            myFixture.disableInspections(all30);
        }
    }

    /**
     * Target P5: Verifies {@code MapEntry} BNF homology on 0-, 1-, and 4-element map entries,
     * whole-entry duplicate key deletion, and canonical {@code {["example" "example"]}} exemplar spacing.
     */
    public void testTargetP5_MapEntryHomologyMalformedArityIsolationDuplicateRemovalAndExemplar() {
        String malformedMapDoc = """
            {
              :meta {
                #name "v13_map_arity"
                #kind #BODY
              }
              :defs {
                :Table { #minSize 2 #maxSize 2 } :Map({ #maxSize 16 } :String :Int)
              }
              :type :Table
              :body {
                []
                ["only_key"]
                ["k" 1 "e1" "e2"]
                ["valid" 42]
              }
            }
            """;
        PsiFile file = myFixture.configureByText("v13_map_arity.stvn", malformedMapDoc);
        MapLiteral mapLiteral = PsiTreeUtil.findChildOfType(file, MapLiteral.class);
        assertNotNull(mapLiteral);
        List<MapEntry> entries = mapLiteral.getMapEntryList();
        assertEquals("MapLiteral must isolate all 4 bracketed MapEntry nodes", 4, entries.size());
        assertEquals(0, entries.get(0).getValueList().size());
        assertEquals(1, entries.get(1).getValueList().size());
        assertEquals(4, entries.get(2).getValueList().size());
        assertEquals(2, entries.get(3).getValueList().size());

        List<HighlightInfo> highlights = myFixture.doHighlighting();
        long e002Count = highlights.stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.ERROR
                && h.getDescription() != null
                && h.getDescription().contains("[stvn-core:E002-STVN_SYNTAX_ERROR]"))
            .count();
        assertEquals("Expected 3 Core E002 wrong-arity map entry errors", 3L, e002Count);

        // Hover on '{' reports 4 entries on 4-MapEntry literal and 1 entries on 1-MapEntry literal (never 1 / 2 == 0)
        int mapBraceOff = malformedMapDoc.indexOf(":body {") + ":body ".length();
        String braceHover = generateHoverAt(file, mapBraceOff);
        assertTrue("Map hover must count all 4 MapEntry nodes accurately:\n" + braceHover,
            braceHover.contains("4 entries"));

        String singleMalformedEntryDoc = """
            {
              :defs {
                :MinTwoTable { #minSize 2 #maxSize 4 } :Map({ #maxSize 16 } :String :Int)
              }
              :type :MinTwoTable
              :body { ["only_key"] }
            }
            """;
        PsiFile singleEntryFile = myFixture.configureByText("v13_single_malformed_map.stvn", singleMalformedEntryDoc);
        myFixture.doHighlighting();
        String singleEntryHover = generateHoverAt(
            singleEntryFile,
            singleMalformedEntryDoc.indexOf(":body {") + ":body ".length()
        );
        assertTrue("1-entry malformed map must report '1 entries', never '0 entries':\n" + singleEntryHover,
            singleEntryHover.contains("1 entries"));

        // Canonical zero-outer-padded '{["example" 0] ["example_1" 0]}' exemplar (and 1-entry '{["example" 0]}')
        TypeDefinition tableDef = PsiTreeUtil.findChildOfType(file, TypeDefinition.class);
        assertNotNull(tableDef);
        assertEquals(
            "{[\"example\" 0] [\"example_1\" 0]}",
            StvnExemplarValueGenerator.generateExemplar(tableDef.getSchemaType(), null)
        );

        // Whole-entry deletion on duplicate map key (E016)
        String dupMapDoc = """
            {
              :type :Map(:String :Int)
              :body {["dup" 1] ["dup" 2]}
            }
            """;
        myFixture.configureByText("v13_dup_map.stvn", dupMapDoc);
        myFixture.doHighlighting();
        myFixture.getEditor().getCaretModel().moveToOffset(dupMapDoc.lastIndexOf("\"dup\"") + 1);
        IntentionAction removeDup = myFixture.findSingleIntention("Remove duplicate map entry");
        assertTrue("Remove duplicate map entry must delete the entire second '[k v]' MapEntry:\n"
            + myFixture.getIntentionPreviewText(removeDup),
            myFixture.getIntentionPreviewText(removeDup).contains(":body {[\"dup\" 1]}"));
    }

    /**
     * Target P6: Verifies {@code Insert '#domain "<domain>"' in ':meta'} across {@code KW_META} and
     * {@code MetaBlock}, single-line vs. aligned multi-line preservation, and non-POSIX slot1 guard.
     */
    public void testTargetP6_InsertMetaDomainQuotedLabelMetaBlockReachabilityAndAlignment() {
        LocalInspectionTool[] all30 = instantiateAll30StvnInspections();
        for (boolean passB : new boolean[]{false, true}) {
            if (passB) {
                myFixture.enableInspections(all30);
            }
            try {
                String alignedMetaDoc = """
                    {
                      :meta {
                        #name     "sensor_grid"
                        #kind     #BODY
                      }
                      :type :Int
                      :body 7
                    }
                    """;
                myFixture.configureByText("sensor_grid.cryo_lab.stvn", alignedMetaDoc);
                myFixture.doHighlighting();

                String expectedLabel = "Insert '#domain \"cryo_lab\"' in ':meta'";
                int kwMetaCaret = alignedMetaDoc.indexOf(":meta") + 2;
                int insideBlockCaret = alignedMetaDoc.indexOf("#name") + 2;
                for (int caret : new int[]{kwMetaCaret, insideBlockCaret}) {
                    myFixture.getEditor().getCaretModel().moveToOffset(caret);
                    IntentionAction action = myFixture.findSingleIntention(expectedLabel);
                    String preview = myFixture.getIntentionPreviewText(action);
                    assertTrue("Multi-line aligned #name/#kind columns must align inserted #domain:\n" + preview,
                        preview.contains("    #name     \"sensor_grid\"\n    #domain   \"cryo_lab\"\n    #kind     #BODY"));
                }

                // Single-line :meta preservation
                String singleLineMetaDoc = """
                    {
                      :meta { #name "sensor_grid" #kind #BODY }
                      :type :Int
                      :body 7
                    }
                    """;
                myFixture.configureByText("sensor_grid.cryo_lab.stvn", singleLineMetaDoc);
                myFixture.doHighlighting();
                myFixture.getEditor().getCaretModel().moveToOffset(singleLineMetaDoc.indexOf("#kind") + 2);
                IntentionAction singleAction = myFixture.findSingleIntention(expectedLabel);
                assertTrue(myFixture.getIntentionPreviewText(singleAction)
                    .contains(":meta { #name \"sensor_grid\" #domain \"cryo_lab\" #kind #BODY }"));
            } finally {
                if (passB) {
                    myFixture.disableInspections(all30);
                }
            }
        }
    }

    /**
     * Target P7: Verifies {@code #F5A623} yellow warning banners on circular ({@code E007}) and poisoned
     * ({@code E008}, degraded {@code :Type}, Pass 2 error) {@code :defs} {@code ConstantDefinition} hovers,
     * with zero warning banner and zero {@code Compliance Status:} row on healthy {@code :defs} constants.
     */
    public void testTargetP7_CircularAndPoisonedDefsConstantHoverWarningBanners() {
        String source = """
            {
              :meta {
                #name "v13_const_banners"
                #kind #DEFS
              }
              :defs {
                :HealthyInt :Int
                :BrokenRange { #minIncl 50 #maxExcl 10 } :Int
                #HEALTHY_CONST :HealthyInt 42
                #CYCLE_A :Int #CYCLE_B
                #CYCLE_B :Int #CYCLE_A
                #LAW2_INLINE { #unsigned } :Int 5
                #DEGRADED_SCHEMA_CONST :BrokenRange 20
                #OUT_OF_RANGE_CONST { #minIncl 10 } :HealthyInt 1
              }
            }
            """;
        String cleanSource = source.replace(
            "#OUT_OF_RANGE_CONST { #minIncl 10 } :HealthyInt 1",
            ":AtLeastTen { #minIncl 10 } :Int\n    #OUT_OF_RANGE_CONST :AtLeastTen 1"
        );
        PsiFile file = myFixture.configureByText("v13_const_banners.stvn_d", cleanSource);
        myFixture.doHighlighting();

        String healthyHover = generateHoverAt(file, cleanSource.indexOf("#HEALTHY_CONST") + 2);
        assertFalse(healthyHover.contains("Constant Warning"));
        assertFalse(healthyHover.contains("Compliance Status:"));

        String cycleHover = generateHoverAt(file, cleanSource.indexOf("#CYCLE_A") + 2);
        assertTrue("Expected Circular Constant Warning banner:\n" + cycleHover,
            cycleHover.contains("Circular Constant Warning") && cycleHover.contains("#F5A623"));
        assertFalse(cycleHover.contains("Compliance Status:"));

        String law2Hover = generateHoverAt(file, cleanSource.indexOf("#LAW2_INLINE") + 2);
        assertTrue("Expected Poisoned Constant Warning banner on Law 2 constant:\n" + law2Hover,
            law2Hover.contains("Poisoned Constant Warning") && law2Hover.contains("prohibited inline constant schema"));

        String degradedHover = generateHoverAt(file, cleanSource.indexOf("#DEGRADED_SCHEMA_CONST") + 2);
        assertTrue("Expected Poisoned Constant Warning banner on degraded-schema constant:\n" + degradedHover,
            degradedHover.contains("Poisoned Constant Warning") && degradedHover.contains("degraded or unresolved"));

        String valueErrHover = generateHoverAt(file, cleanSource.indexOf("#OUT_OF_RANGE_CONST") + 2);
        assertTrue("Expected Poisoned Constant Warning banner on out-of-range constant:\n" + valueErrHover,
            valueErrHover.contains("Poisoned Constant Warning")
                && valueErrHover.contains("contains a constant definition error"));
    }

    /**
     * Target P8: Verifies {@code E032-ERR_INVALID_FILENAME_STEM} editor-visible pinning on {@code :meta}
     * ({@code KW_META}) or root {@code {}}, {@code W001}/{@code W002} suppression, Pass 3 {@code :body}
     * {@code E012} + {@code PW006} continuation, and 1-click {@code StvnMatchMetaFileRenameQuickFix} execution.
     */
    public void testTargetP8_InvalidFilenameStemPinningPass3ContinuationAndOneClickRename() {
        LocalInspectionTool[] all30 = instantiateAll30StvnInspections();
        for (boolean passB : new boolean[]{false, true}) {
            if (passB) {
                myFixture.enableInspections(all30);
            }
            try {
                String docName = passB ? "clean_doc_pass_b" : "clean_doc_pass_a";
                // 1. Multi-stem file WITH :meta pins E032 to 5-char ':meta', suppresses W001/W002, and continues Pass 3 E012
                String multiStemWithMeta = """
                    {
                      :meta {
                        #name "%s"
                        #domain "telemetry"
                        #kind #BODY
                      }
                      :defs {
                        :PositiveInt { #minIncl 1 } :Int
                        :BadCase :Enum [ #snake_case ]
                      }
                      :type :Tuple( :PositiveInt :BadCase )
                      :body ( 0 #snake_case )
                    }
                    """.formatted(docName);
                PsiFile metaFile = myFixture.configureByText(
                    "this.is.a.file.domain.stvn",
                    multiStemWithMeta
                );
                List<HighlightInfo> highlights = myFixture.doHighlighting();
                List<HighlightInfo> e032List = highlights.stream()
                    .filter(h -> h.getSeverity() == HighlightSeverity.ERROR
                        && h.getDescription() != null
                        && h.getDescription().contains("[stvn-core:E032-ERR_INVALID_FILENAME_STEM]"))
                    .toList();
                assertEquals("Expected strictly 1 E032 error on ':meta': " + e032List, 1, e032List.size());
                assertEquals(":meta", e032List.get(0).getText());

                // W001 and W002 must be suppressed under E032
                assertTrue(highlights.stream().noneMatch(h ->
                    h.getDescription() != null
                        && (h.getDescription().contains("W001-") || h.getDescription().contains("W002-"))));

                // Pass 3 :body E012 (and PW006 in Pass B) must still fire!
                assertTrue("Pass 3 :body E012 must remain active alongside E032",
                    highlights.stream().anyMatch(h ->
                        h.getDescription() != null
                            && h.getDescription().contains("[stvn-core:E012-ERR_CONSTRAINT_VIOLATION]")));
                if (passB) {
                    assertTrue("PW006 variant style warning must remain active alongside E032",
                        highlights.stream().anyMatch(h ->
                            h.getDescription() != null
                                && h.getDescription().contains("PW006")));
                }

                // StvnMatchMetaFileRenameQuickFix reachable on both ':meta' and inside MetaBlock
                String expectedTargetFile = docName + ".telemetry.stvn";
                String renameLabel = "Rename file to '" + expectedTargetFile + "' (match :meta)";
                myFixture.getEditor().getCaretModel().moveToOffset(multiStemWithMeta.indexOf("#name") + 2);
                IntentionAction renameFix = myFixture.findSingleIntention(renameLabel);
                myFixture.launchAction(renameFix);
                assertEquals(expectedTargetFile, metaFile.getVirtualFile().getName());

                // 2. Empty-stem file WITHOUT :meta pins E032 to 1-char root '{'
                String noMetaDoc = "{\n  :type :Int\n  :body 10\n}\n";
                myFixture.configureByText("empty_stem_segment..stvn", noMetaDoc);
                List<HighlightInfo> noMetaHighlights = myFixture.doHighlighting();
                List<HighlightInfo> braceE032 = noMetaHighlights.stream()
                    .filter(h -> h.getSeverity() == HighlightSeverity.ERROR
                        && h.getDescription() != null
                        && h.getDescription().contains("[stvn-core:E032-ERR_INVALID_FILENAME_STEM]"))
                    .toList();
                assertEquals("Expected strictly 1 E032 error pinned to root '{': " + braceE032, 1, braceE032.size());
                assertEquals("{", braceE032.get(0).getText());
            } finally {
                if (passB) {
                    myFixture.disableInspections(all30);
                }
            }
        }
    }
}
