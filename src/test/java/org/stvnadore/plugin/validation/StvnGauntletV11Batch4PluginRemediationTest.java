package org.stvnadore.plugin.validation;

import com.intellij.codeInsight.daemon.impl.HighlightInfo;
import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.codeInsight.intention.IntentionActionDelegate;
import com.intellij.codeInsight.intention.PriorityAction;
import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiErrorElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.codeStyle.CodeStyleManager;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.stvnadore.plugin.browser.StvnNamespaceScope;
import org.stvnadore.plugin.browser.StvnNamespaceSymbolCollector;
import org.stvnadore.plugin.browser.StvnNamespaceSymbolEntry;
import org.stvnadore.plugin.intentions.StvnCollapseChildElementsIntention;
import org.stvnadore.plugin.intentions.StvnCollapseContainerIntention;
import org.stvnadore.plugin.intentions.StvnExpandAllMapEntriesIntention;
import org.stvnadore.plugin.settings.StvnSettings;
import org.stvnadore.plugin.validation.quickfix.StvnRemoveEmptyDirectiveStmtQuickFix;
import org.stvnadore.psi.UseMapAlias;

import java.util.List;

/**
 * End-to-end IntelliJ Platform integration suite verifying Gauntlet V11 Batch 4
 * plugin synchronization and IDE remediation across Targets 1 through 5:
 * <ul>
 *   <li>Target 1: Empty {@code :use []} and {@code :include []} grammar homology ({@code 0}
 *       {@link PsiErrorElement}s), {@code [lbrack, rbrack)} {@code E004} coordinate pinning across
 *       {@code Pass A} ({@code 0} inspections) and {@code Pass B} ({@code 30} inspections),
 *       {@link PriorityAction.Priority#TOP} surgical removal quick-fixes, and {@code PSI_STRUCTURE_PRESERVING}
 *       formatter parity.</li>
 *   <li>Target 2: Stage 10C multi-element {@code :include} per-element {@code StringLiteral}
 *       error pinning ({@code E005-MODULE_IMPORT_FAILED}) and clean sibling hover deconfliction.</li>
 *   <li>Target 3: Stage 10B {@code #DEFS_INCLUDE} package-scoped {@code :defs} symbol collection
 *       (including multi-package deduplication safety and empty {@code :use []} fault isolation)
 *       and Stage 10C cross-module 1-to-many VOP rebranding closures in {@code :type} and {@code :body}.</li>
 *   <li>Target 4: Stage 12 upward PSI traversal scope isolation in {@code StvnContainerLayoutUtil}
 *       and strict {@code [container.startOffset, container.endOffset]} inclusive bounds.</li>
 *   <li>Target 5: Universal collision-safe {@code [RAW]} forward fencing across plain and escaped
 *       strings (including {@code #regex} facets and {@code #*_REGEX} constants, bidirectional
 *       {@code [TAG]} collision escalation, and {@code [FENCE]} incomplete-opener recovery) plus
 *       4-Rule Simple-String Escape Bijection parity across UTF-8 and {@code \u005CuXXXX} modes.</li>
 * </ul>
 */
@NullMarked
public final class StvnGauntletV11Batch4PluginRemediationTest extends BasePlatformTestCase {

    private static final String PLAIN_TO_FENCED_TEXT = "Convert string literal to fenced string block";
    private static final String ESCAPED_TO_FENCED_TEXT = "Convert escaped string to fenced string";
    private static final String FENCED_TO_SIMPLE_TEXT = "Convert fenced string to escaped string";

    private static final String STAGE_10A_OPTICS_DOM_BASE = String.join("\n",
        "{",
        "  :meta {",
        "    #name   \"v11_stage10a_optics_dom_base\"",
        "    #domain \"subsea_optics\"",
        "    #kind   #DEFS",
        "  }",
        "  :defs {",
        "    :package :subsea/optics/dom {",
        "      :DomId           { #minSize 4 #maxSize 16 #regex \"^DOM-[0-9]{4}$\" } :String",
        "      :DomMode         :Enum[#DARK #CALIBRATING #ACTIVE #FAULT]",
        "      :GainMa          { #unsigned #size 16 #minIncl 50 #maxExcl 5000 } :Int",
        "      :Photoelectrons  { #unsigned #size 32 } :Int",
        "      #NOMINAL_GAIN_MA :GainMa 450",
        "    }",
        "  }",
        "}",
        ""
    );

    private static final String STAGE_10B_OPTICS_STRING_RELAY = String.join("\n",
        "{",
        "  :meta {",
        "    #name   \"v11_stage10b_optics_string_relay\"",
        "    #domain \"subsea_optics\"",
        "    #kind   #DEFS_INCLUDE",
        "  }",
        "  :defs {",
        "    :include [ \"v11_stage10a_optics_dom_base.subsea_optics.stvn_d\" ]",
        "    :package :subsea/optics/relay {",
        "      :use [",
        "        :subsea/optics/dom { #strip } {",
        "          :GainMa          :PrimaryGainMa",
        "          :GainMa          :BackupGainMa",
        "          #NOMINAL_GAIN_MA #RELAY_DEFAULT_GAIN_MA",
        "        }",
        "      ]",
        "      :ActiveDomMode    { #filterExcl [#FAULT] } :DomMode",
        "      #FALLBACK_GAIN_MA :BackupGainMa #RELAY_DEFAULT_GAIN_MA",
        "      :StringTelemetry  :Tuple(:DomId :ActiveDomMode :PrimaryGainMa :BackupGainMa :Photoelectrons)",
        "    }",
        "  }",
        "}",
        ""
    );

    private static final String STAGE_10C_ROV_ARRAY_TOP = String.join("\n",
        "{",
        "  :meta {",
        "    #name   \"v11_stage10c_rov_array_top\"",
        "    #domain \"subsea_optics\"",
        "    #kind   #BODY_INCLUDE",
        "  }",
        "  :defs {",
        "    :include [",
        "      \"v11_stage10a_optics_dom_base.subsea_optics.stvn_d\"",
        "      \"v11_stage10b_optics_string_relay.subsea_optics.stvn_di\"",
        "    ]",
        "    :use [ :subsea/optics/dom { #strip } ]",
        "    :use [ :subsea/optics/relay { #strip } ]",
        "    #DEFAULT_DOM_MODE :ActiveDomMode #ACTIVE",
        "    :DomChannelMap    { #maxSize 64 } :Map(:DomId :StringTelemetry)",
        "    :RovArrayFrame    :Tuple(:DomChannelMap :BackupGainMa)",
        "  }",
        "  :type :RovArrayFrame",
        "  :body (",
        "    {",
        "      [",
        "        \"DOM-0001\"",
        "        (\"DOM-0001\" #DEFAULT_DOM_MODE 500 #FALLBACK_GAIN_MA 12000)",
        "      ]",
        "    }",
        "    #FALLBACK_GAIN_MA",
        "  )",
        "}",
        ""
    );

    private void enableAll30StvnInspections() {
        myFixture.enableInspections(
            new StvnVariantStyleInspection(),
            new StvnBooleanValidityInspection(),
            new StvnMapStructuralInspection(),
            new StvnDegradedSchemaInspection(),
            new StvnDegenerateCompositeInspection(),
            new StvnEnumSubsetInspection(),
            new StvnFencedStringInspection(),
            new StvnLhsReservedTypeInspection(),
            new StvnConstantRangeInspection(),
            new StvnFlatDocumentIncludeInspection(),
            new StvnNestedPackageInspection(),
            new StvnTrailingSlashInspection(),
            new StvnMapCapacityInspection(),
            new StvnSeqCapacityInspection(),
            new StvnSetCapacityInspection(),
            new StvnStringCapacityInspection(),
            new StvnExcessiveExactFloatPrecisionInspection(),
            new StvnFloatPrecisionLossInspection(),
            new StvnMetadataFacetInspection(),
            new StvnStringCardinalityInspection(),
            new StvnDiscreteIntervalInspection(),
            new StvnTemporalModeInspection(),
            new StvnMetadataOrderInspection(),
            new StvnRedundantFacetOverrideInspection(),
            new StvnUnresolvedTypeInspection(),
            new StvnTabCharacterInspection(),
            new StvnMissingMetaInspection(),
            new StvnStemMismatchInspection(),
            new StvnSuspiciousEpochMagnitudeInspection(),
            new StvnStringEscapeScrutinyInspection()
        );
    }

    public void testTarget1_EmptyUseAndIncludeGrammarBracketPinningQuickFixesAndPsiFormatterParity() {
        myFixture.addFileToProject("v11_stage10a_optics_dom_base.subsea_optics.stvn_d", STAGE_10A_OPTICS_DOM_BASE);

        String relayWithEmptyUse = STAGE_10B_OPTICS_STRING_RELAY.replace(
            "    :package :subsea/optics/relay {\n      :use [",
            "    :package :subsea/optics/relay {\n      :use []\n      :use ["
        );

        // 1. Pass A (0 inspections): 0 PsiErrorElements, exact [] span pinning, Priority.TOP DIFF quick-fix
        PsiFile passAFile = myFixture.configureByText("v11_stage10b_optics_string_relay.subsea_optics.stvn_di", relayWithEmptyUse);
        assertTrue(
            "Empty :use [] must parse with 0 PsiErrorElements",
            PsiTreeUtil.findChildrenOfType(passAFile, PsiErrorElement.class).isEmpty()
        );

        List<HighlightInfo> passAErrors = myFixture.doHighlighting().stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
            .toList();
        assertEquals("Pass A must emit strictly 1 E004 error on :use []: " + passAErrors, 1, passAErrors.size());
        int emptyUseBracketStart = relayWithEmptyUse.indexOf(":use []") + ":use ".length();
        assertEquals(emptyUseBracketStart, passAErrors.get(0).getStartOffset());
        assertEquals(emptyUseBracketStart + 2, passAErrors.get(0).getEndOffset());
        assertTrue(passAErrors.get(0).getDescription().contains("E004-ERR_EMPTY_DIRECTIVE_BLOCK"));

        myFixture.getEditor().getCaretModel().moveToOffset(emptyUseBracketStart + 1);
        IntentionAction passARemoveUse = myFixture.findSingleIntention(StvnRemoveEmptyDirectiveStmtQuickFix.REMOVE_EMPTY_USE_NAME);
        assertEquals(PriorityAction.Priority.TOP, unwrapPriority(passARemoveUse));
        assertEquals(STAGE_10B_OPTICS_STRING_RELAY, myFixture.getIntentionPreviewText(passARemoveUse));

        // 2. Pass B (all 30 inspections): 1:1 count == 1 parity + live quick-fix execution + Ctrl+Alt+L fixed point
        enableAll30StvnInspections();
        PsiFile passBFile = myFixture.configureByText("v11_stage10b_optics_string_relay.subsea_optics.stvn_di", relayWithEmptyUse);
        List<HighlightInfo> passBErrors = myFixture.doHighlighting().stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
            .toList();
        assertEquals("Pass B must emit strictly 1 deduplicated E004 error on :use []: " + passBErrors, 1, passBErrors.size());
        assertEquals(emptyUseBracketStart, passBErrors.get(0).getStartOffset());
        assertEquals(emptyUseBracketStart + 2, passBErrors.get(0).getEndOffset());
        assertEquals(passAErrors.get(0).getDescription(), passBErrors.get(0).getDescription());

        myFixture.getEditor().getCaretModel().moveToOffset(emptyUseBracketStart + 1);
        IntentionAction passBRemoveUse = myFixture.findSingleIntention(StvnRemoveEmptyDirectiveStmtQuickFix.REMOVE_EMPTY_USE_NAME);
        assertEquals(PriorityAction.Priority.TOP, unwrapPriority(passBRemoveUse));
        myFixture.launchAction(passBRemoveUse);
        assertEquals(STAGE_10B_OPTICS_STRING_RELAY, myFixture.getEditor().getDocument().getText());
        assertTrue(
            "Healed Stage 10B module must compile with 0 errors",
            myFixture.doHighlighting().stream().noneMatch(h -> h.getSeverity() == HighlightSeverity.ERROR)
        );

        // 3. Empty :include [] across Pass B + removal quick-fix + PSI formatter parity on padded/commented empty brackets
        String emptyIncDoc = String.join("\n",
            "{",
            "  :meta {",
            "    #name   \"empty_inc_probe\"",
            "    #domain \"subsea_optics\"",
            "    #kind   #BODY_INCLUDE",
            "  }",
            "  :defs {",
            "    :include [   ]",
            "    :include [ \"v11_stage10a_optics_dom_base.subsea_optics.stvn_d\" ]",
            "    :use [ :subsea/optics/dom { #strip } ]",
            "  }",
            "  :type :Photoelectrons",
            "  :body 42",
            "}",
            ""
        );
        PsiFile incFile = myFixture.configureByText("empty_inc_probe.subsea_optics.stvn_i", emptyIncDoc);
        assertTrue(PsiTreeUtil.findChildrenOfType(incFile, PsiErrorElement.class).isEmpty());

        var settings = StvnSettings.getInstance(getProject());
        var prevMode = settings.getState().reformatDelegationMode;
        try {
            settings.getState().reformatDelegationMode = StvnSettings.ReformatDelegationMode.PSI_STRUCTURE_PRESERVING;
            WriteCommandAction.runWriteCommandAction(getProject(), () -> {
                CodeStyleManager.getInstance(getProject()).reformat(incFile);
            });
            assertTrue(
                "PSI formatter must collapse ':include [   ]' to ':include []':\n" + incFile.getText(),
                incFile.getText().contains(":include []")
            );

            List<HighlightInfo> incErrors = myFixture.doHighlighting().stream()
                .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
                .toList();
            assertEquals("Pass B must emit strictly 1 E004 error on :include []: " + incErrors, 1, incErrors.size());
            int incBrackOff = incFile.getText().indexOf(":include []") + ":include ".length();
            assertEquals(incBrackOff, incErrors.get(0).getStartOffset());
            assertEquals(incBrackOff + 2, incErrors.get(0).getEndOffset());

            myFixture.getEditor().getCaretModel().moveToOffset(incBrackOff + 1);
            IntentionAction removeInc = myFixture.findSingleIntention(StvnRemoveEmptyDirectiveStmtQuickFix.REMOVE_EMPTY_INCLUDE_NAME);
            assertEquals(PriorityAction.Priority.TOP, unwrapPriority(removeInc));
            myFixture.launchAction(removeInc);
            assertFalse(myFixture.getEditor().getDocument().getText().contains(":include []"));
            assertTrue(myFixture.doHighlighting().stream().noneMatch(h -> h.getSeverity() == HighlightSeverity.ERROR));

            // Commented multi-line empty :use [\n  // note\n] formats cleanly without IndexOutOfBoundsException
            String commentedEmptyUse = String.join("\n",
                "{",
                "  :meta {",
                "    #name   \"commented_empty\"",
                "    #domain \"subsea_optics\"",
                "    #kind   #BODY",
                "  }",
                "  :defs {",
                "    :use [",
                "      // pending target",
                "    ]",
                "    :SampleId { #minSize 1 #maxSize 8 } :String",
                "  }",
                "  :type :SampleId",
                "  :body \"A\"",
                "}",
                ""
            );
            PsiFile commentedFile = myFixture.configureByText("commented_empty.subsea_optics.stvn", commentedEmptyUse);
            assertTrue(PsiTreeUtil.findChildrenOfType(commentedFile, PsiErrorElement.class).isEmpty());
            WriteCommandAction.runWriteCommandAction(getProject(), () -> {
                CodeStyleManager.getInstance(getProject()).reformat(commentedFile);
            });
            assertEquals(commentedEmptyUse, commentedFile.getText());
        } finally {
            settings.getState().reformatDelegationMode = prevMode;
        }

        // 4. Fault recovery: ':include [ {} ]' and unclosed ':use [' emit strictly E002 with 0 E004 stacking
        String illegalBraceInInclude = String.join("\n",
            "{",
            "  :meta {",
            "    #name   \"illegal_inc_brace\"",
            "    #domain \"subsea_optics\"",
            "    #kind   #DEFS_INCLUDE",
            "  }",
            "  :defs {",
            "    :include [ {} ]",
            "    :ValidType { #minSize 1 #maxSize 8 } :String",
            "  }",
            "}",
            ""
        );
        myFixture.configureByText("illegal_inc_brace.subsea_optics.stvn_di", illegalBraceInInclude);
        List<HighlightInfo> braceIncErrors = myFixture.doHighlighting().stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
            .toList();
        assertEquals("':include [ {} ]' must emit strictly 1 E002 error without E004 stacking: " + braceIncErrors,
            1, braceIncErrors.size());
        assertFalse(braceIncErrors.get(0).getDescription().contains("E004"));

        String unclosedUseDoc = String.join("\n",
            "{",
            "  :meta {",
            "    #name   \"unclosed_use\"",
            "    #domain \"subsea_optics\"",
            "    #kind   #DEFS",
            "  }",
            "  :defs {",
            "    :use [",
            "  }",
            "}",
            ""
        );
        myFixture.configureByText("unclosed_use.subsea_optics.stvn_d", unclosedUseDoc);
        List<HighlightInfo> unclosedErrors = myFixture.doHighlighting().stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
            .toList();
        assertFalse(unclosedErrors.isEmpty());
        assertTrue(
            "Unclosed ':use [' must never stack E004: " + unclosedErrors,
            unclosedErrors.stream().noneMatch(h -> h.getDescription() != null && h.getDescription().contains("E004"))
        );
    }

    public void testTarget2_Stage10cMultiElementIncludePerElementHighlightingAndHoverIsolation() {
        enableAll30StvnInspections();
        myFixture.addFileToProject("v11_stage10a_optics_dom_base.subsea_optics.stvn_d", STAGE_10A_OPTICS_DOM_BASE);

        String broken10b = STAGE_10B_OPTICS_STRING_RELAY.replace(
            ":ActiveDomMode    { #filterExcl [#FAULT] } :DomMode",
            ":ActiveDomMode    { #unknownFacet 99 } :DomMode"
        );
        myFixture.addFileToProject("v11_stage10b_optics_string_relay.subsea_optics.stvn_di", broken10b);

        myFixture.configureByText("v11_stage10c_rov_array_top.subsea_optics.stvn_i", STAGE_10C_ROV_ARRAY_TOP);
        List<HighlightInfo> errors = myFixture.doHighlighting().stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
            .toList();

        String cleanLit = "\"v11_stage10a_optics_dom_base.subsea_optics.stvn_d\"";
        String brokenLit = "\"v11_stage10b_optics_string_relay.subsea_optics.stvn_di\"";
        int cleanStart = STAGE_10C_ROV_ARRAY_TOP.indexOf(cleanLit);
        int cleanEnd = cleanStart + cleanLit.length();
        int brokenStart = STAGE_10C_ROV_ARRAY_TOP.indexOf(brokenLit);
        int brokenEnd = brokenStart + brokenLit.length();
        int kwIncludeStart = STAGE_10C_ROV_ARRAY_TOP.indexOf(":include");

        assertTrue(
            "Clean sibling '10a' string literal must have 0 overlapping errors: " + errors,
            errors.stream().noneMatch(h -> new TextRange(h.getStartOffset(), h.getEndOffset()).intersects(cleanStart, cleanEnd))
        );
        assertTrue(
            "':include' keyword must have 0 overlapping errors: " + errors,
            errors.stream().noneMatch(h -> new TextRange(h.getStartOffset(), h.getEndOffset()).containsOffset(kwIncludeStart))
        );

        List<HighlightInfo> e005Errors = errors.stream()
            .filter(h -> h.getDescription() != null && h.getDescription().contains("E005"))
            .toList();
        assertEquals("Expected strictly 1 E005 error on broken '10b' string literal: " + e005Errors, 1, e005Errors.size());
        HighlightInfo err = e005Errors.get(0);
        assertEquals(brokenStart, err.getStartOffset());
        assertEquals(brokenEnd, err.getEndOffset());

        // Quick-fix to open offending '10b' module must be attached at brokenStart and absent on clean '10a'
        myFixture.getEditor().getCaretModel().moveToOffset(brokenStart + 4);
        assertEquals(
            1,
            myFixture.filterAvailableIntentions(
                "Open included module 'v11_stage10b_optics_string_relay.subsea_optics.stvn_di'"
            ).size()
        );
        PsiElement brokenTarget = myFixture.getReferenceAtCaretPositionWithAssertion().resolve();
        assertTrue(brokenTarget instanceof PsiFile);
        assertEquals("v11_stage10b_optics_string_relay.subsea_optics.stvn_di", ((PsiFile) brokenTarget).getName());

        // Clean '10a' sibling literal has 0 error/quick-fix bleed from '10b' and resolves cleanly to '10a'
        myFixture.getEditor().getCaretModel().moveToOffset(cleanStart + 4);
        assertTrue(
            "Clean '10a' literal must not expose broken '10b' quick-fix",
            myFixture.filterAvailableIntentions(
                "Open included module 'v11_stage10b_optics_string_relay.subsea_optics.stvn_di'"
            ).isEmpty()
        );
        PsiElement cleanTarget = myFixture.getReferenceAtCaretPositionWithAssertion().resolve();
        assertTrue(cleanTarget instanceof PsiFile);
        assertEquals("v11_stage10a_optics_dom_base.subsea_optics.stvn_d", ((PsiFile) cleanTarget).getName());
    }

    public void testTarget3_Stage10bDefsIncludeAndStage10cCrossModuleVopRebrandingClosures() {
        myFixture.addFileToProject("v11_stage10a_optics_dom_base.subsea_optics.stvn_d", STAGE_10A_OPTICS_DOM_BASE);
        PsiFile file10b = myFixture.addFileToProject(
            "v11_stage10b_optics_string_relay.subsea_optics.stvn_di",
            STAGE_10B_OPTICS_STRING_RELAY
        );
        PsiFile file10c = myFixture.configureByText(
            "v11_stage10c_rov_array_top.subsea_optics.stvn_i",
            STAGE_10C_ROV_ARRAY_TOP
        );

        // 1. Defect 3A: Stage 10B (#DEFS_INCLUDE) :defs scope surfaces all 9 exported + package-scoped :use symbols
        List<StvnNamespaceSymbolEntry> defs10b = StvnNamespaceSymbolCollector.collectSymbols(file10b, StvnNamespaceScope.DEFS);
        assertEquals("Stage 10B #DEFS_INCLUDE must surface 9 :defs symbols: " + defs10b, 9, defs10b.size());
        assertNotNull(findByName(defs10b, ":subsea/optics/relay/ActiveDomMode"));
        assertNotNull(findByName(defs10b, "#subsea/optics/relay/FALLBACK_GAIN_MA"));
        assertNotNull(findByName(defs10b, ":subsea/optics/relay/StringTelemetry"));
        assertNotNull(findByName(defs10b, ":PrimaryGainMa"));
        assertNotNull(findByName(defs10b, ":BackupGainMa"));
        assertNotNull(findByName(defs10b, "#RELAY_DEFAULT_GAIN_MA"));
        assertNotNull(findByName(defs10b, ":DomId"));
        assertNotNull(findByName(defs10b, ":DomMode"));
        assertNotNull(findByName(defs10b, ":Photoelectrons"));
        assertNull("Evicted :GainMa must not leak via #strip", findByName(defs10b, ":GainMa"));
        assertNull("Evicted #NOMINAL_GAIN_MA must not leak via #strip", findByName(defs10b, "#NOMINAL_GAIN_MA"));

        // Fault isolation: adding empty :use [] inside :package :subsea/optics/relay preserves all 9 symbols
        PsiFile fault10b = myFixture.configureByText(
            "fault_10b.subsea_optics.stvn_di",
            STAGE_10B_OPTICS_STRING_RELAY.replace(
                "    :package :subsea/optics/relay {\n      :use [",
                "    :package :subsea/optics/relay {\n      :use []\n      :use ["
            )
        );
        assertEquals(9, StvnNamespaceSymbolCollector.collectSymbols(fault10b, StvnNamespaceScope.DEFS).size());

        // Safeguard 2: Two sibling :package blocks in the same #DEFS_INCLUDE file retain distinct stripped/aliased rows
        String dualPkgDefs = String.join("\n",
            "{",
            "  :meta {",
            "    #name   \"dual_pkg_relay\"",
            "    #domain \"subsea_optics\"",
            "    #kind   #DEFS_INCLUDE",
            "  }",
            "  :defs {",
            "    :include [ \"v11_stage10a_optics_dom_base.subsea_optics.stvn_d\" ]",
            "    :package :subsea/optics/alpha {",
            "      :use [ :subsea/optics/dom { :GainMa :SharedLocalGain } ]",
            "    }",
            "    :package :subsea/optics/beta {",
            "      :use [ :subsea/optics/dom { :GainMa :SharedLocalGain } ]",
            "    }",
            "  }",
            "}",
            ""
        );
        PsiFile dualPkgFile = myFixture.configureByText("dual_pkg_relay.subsea_optics.stvn_di", dualPkgDefs);
        long sharedGainCount = StvnNamespaceSymbolCollector.collectSymbols(dualPkgFile, StvnNamespaceScope.DEFS)
            .stream()
            .filter(e -> ":SharedLocalGain".equals(e.name()))
            .count();
        assertEquals("Both sibling :package blocks must retain their own :SharedLocalGain row", 2L, sharedGainCount);

        // 2. Defect 3B: Stage 10C (:type and :body) preserves distinct 1-to-many VOP rebrandings from 10B
        List<StvnNamespaceSymbolEntry> type10c = StvnNamespaceSymbolCollector.collectSymbols(file10c, StvnNamespaceScope.TYPE);
        StvnNamespaceSymbolEntry primaryTypeRow = findByName(type10c, ":PrimaryGainMa");
        StvnNamespaceSymbolEntry backupTypeRow = findByName(type10c, ":BackupGainMa");
        assertNotNull("Stage 10C :type closure must retain :PrimaryGainMa: " + type10c, primaryTypeRow);
        assertNotNull("Stage 10C :type closure must retain :BackupGainMa: " + type10c, backupTypeRow);
        assertEquals(":subsea/optics/dom/GainMa", primaryTypeRow.upstreamTarget());
        assertEquals(":subsea/optics/dom/GainMa", backupTypeRow.upstreamTarget());
        assertNotNull(primaryTypeRow.targetElement());
        assertTrue(PsiTreeUtil.getParentOfType(primaryTypeRow.targetElement(), UseMapAlias.class, false) != null);
        assertEquals("v11_stage10b_optics_string_relay.subsea_optics.stvn_di",
            primaryTypeRow.targetElement().getContainingFile().getName());

        List<StvnNamespaceSymbolEntry> body10c = StvnNamespaceSymbolCollector.collectSymbols(file10c, StvnNamespaceScope.BODY);
        assertNotNull(findByName(body10c, ":PrimaryGainMa"));
        assertNotNull(findByName(body10c, ":BackupGainMa"));
        StvnNamespaceSymbolEntry relayConstRow = findByName(body10c, "#RELAY_DEFAULT_GAIN_MA");
        assertNotNull("Stage 10C :body closure must retain #RELAY_DEFAULT_GAIN_MA: " + body10c, relayConstRow);
        assertEquals("#subsea/optics/dom/NOMINAL_GAIN_MA", relayConstRow.upstreamTarget());
    }

    public void testTarget4_Stage12ContainerLayoutScopeIsolationAndExactContainerBounds() {
        String stage12Doc = String.join("\n",
            "{",
            "  :meta {",
            "    #name   \"v11_stage12_five_tier_and_capstone\"",
            "    #domain \"subsea\"",
            "    #kind   #BODY",
            "  }",
            "  :defs {",
            "    :package :subsea/rov/capstone {",
            "      :SensorCode {",
            "        #minSize 2",
            "        #maxSize 6",
            "      } :String",
            "      :PitchMillidegrees {",
            "        #minIncl -45000",
            "        #maxExcl 45001",
            "      } :Int",
            "      :BriefText { #minSize 1 #maxSize 32 } :String",
            "      :ProbeReading :Either(",
            "        :PitchMillidegrees",
            "        :BriefText",
            "      )",
            "    }",
            "    :use [ :subsea/rov/capstone { #strip } ]",
            "  }",
            "  :type :Map(:SensorCode :ProbeReading)",
            "  :body { [\"SC-01\" -120] [\"SC-02\" \"nominal\"] }",
            "}",
            ""
        );

        PsiFile file = myFixture.configureByText("v11_stage12_five_tier_and_capstone.subsea.stvn", stage12Doc);
        String text = file.getText();

        int[] isolatedOffsets = {
            text.indexOf(":SensorCode {") + 2,
            text.indexOf("#maxSize 6") + 2,
            text.indexOf(":PitchMillidegrees {") + 2,
            text.indexOf("#minIncl -45000") + 2,
            text.indexOf(":defs {") + ":defs ".length(),
            text.indexOf(":package :subsea/rov/capstone {") + ":package :subsea/rov/capstone ".length(),
            text.indexOf(":use [") + ":use ".length()
        };
        for (int off : isolatedOffsets) {
            myFixture.getEditor().getCaretModel().moveToOffset(off);
            assertTrue(
                "Collapse child elements must never leak across declarations at offset " + off,
                myFixture.filterAvailableIntentions(StvnCollapseChildElementsIntention.TEXT).isEmpty()
            );
        }

        // Inside :ProbeReading :Either(...) -> Collapse container to single line IS available
        myFixture.getEditor().getCaretModel().moveToOffset(text.indexOf(":Either(") + ":Either".length());
        assertEquals(1, myFixture.filterAvailableIntentions(StvnCollapseContainerIntention.TEXT).size());

        // Strict [mapLiteral.startOffset, mapLiteral.endOffset] inclusive bounds on :body { ... }
        int bodyKwOff = text.indexOf(":body {") + 2;
        int spaceBeforeBraceOff = text.indexOf(":body {") + ":body".length();
        int mapOpenOff = text.indexOf(":body {") + ":body ".length();
        int mapCloseRightEdgeOff = text.indexOf("[\"SC-02\" \"nominal\"] }") + "[\"SC-02\" \"nominal\"] }".length();

        myFixture.getEditor().getCaretModel().moveToOffset(bodyKwOff);
        assertTrue(myFixture.filterAvailableIntentions(StvnExpandAllMapEntriesIntention.TEXT).isEmpty());

        myFixture.getEditor().getCaretModel().moveToOffset(spaceBeforeBraceOff);
        assertTrue(myFixture.filterAvailableIntentions(StvnExpandAllMapEntriesIntention.TEXT).isEmpty());

        myFixture.getEditor().getCaretModel().moveToOffset(mapOpenOff);
        assertEquals(1, myFixture.filterAvailableIntentions(StvnExpandAllMapEntriesIntention.TEXT).size());

        myFixture.getEditor().getCaretModel().moveToOffset(mapCloseRightEdgeOff);
        assertEquals(1, myFixture.filterAvailableIntentions(StvnExpandAllMapEntriesIntention.TEXT).size());
    }

    public void testTarget5_UniversalRawForwardFencingBidirectionalEscalationAndFourRuleEscapeBijection() {
        String doc = String.join("\n",
            "{",
            "  :meta {",
            "    #name   \"v11_batch4_strings\"",
            "    #domain \"subsea\"",
            "    #kind   #BODY",
            "  }",
            "  :defs {",
            "    :PlainRegexStr   { #minSize 1 #maxSize 64 #regex \"^[a-z]+$\" } :String",
            "    :EscapedRegexStr { #minSize 1 #maxSize 64 #regex \"^a\\nb$\" } :String",
            "    #SLUG_REGEX      :String \"^[a-z0-9_]+$\"",
            "    :Envelope        :Tuple(:String :String :String)",
            "  }",
            "  :type :Envelope",
            "  :body (",
            "    \"header\\n\\\"\\\"\\\"[RAW]\\nbody\"",
            "    \"open \\\"\\\"\\\"[RAW] and close [RAW_1]\\\"\\\"\\\"\\nend\"",
            "    \"\"\"[SQL]",
            "      SELECT \"a\"/\"b\"",
            "      FROM t[SQL]\"\"\"",
            "  )",
            "}",
            ""
        );

        PsiFile file = myFixture.configureByText("v11_batch4_strings.subsea.stvn", doc);

        // 1. Escape-free #regex "^[a-z]+$" -> universal [RAW]
        myFixture.getEditor().getCaretModel().moveToOffset(file.getText().indexOf("^[a-z]+$") + 2);
        myFixture.launchAction(myFixture.findSingleIntention(PLAIN_TO_FENCED_TEXT));
        assertTrue(myFixture.getFile().getText().contains("#regex \"\"\"[RAW]\n        ^[a-z]+$[RAW]\"\"\""));

        // 2. Escaped #regex "^a\\nb$" -> universal [RAW]
        myFixture.getEditor().getCaretModel().moveToOffset(myFixture.getFile().getText().indexOf("^a\\nb$") + 2);
        myFixture.launchAction(myFixture.findSingleIntention(ESCAPED_TO_FENCED_TEXT));
        assertTrue(myFixture.getFile().getText().contains("#regex \"\"\"[RAW]\n        ^a\n        b$[RAW]\"\"\""));

        // 3. Escape-free #SLUG_REGEX -> universal [RAW]
        myFixture.getEditor().getCaretModel().moveToOffset(myFixture.getFile().getText().indexOf("^[a-z0-9_]+$") + 2);
        myFixture.launchAction(myFixture.findSingleIntention(PLAIN_TO_FENCED_TEXT));
        assertTrue(myFixture.getFile().getText().contains("#SLUG_REGEX      :String \"\"\"[RAW]\n      ^[a-z0-9_]+$[RAW]\"\"\""));

        // 4. Bidirectional collision check: opening """[RAW] escalates to [RAW_1]; both """[RAW] and [RAW_1]""" escalate to [RAW_2]
        myFixture.getEditor().getCaretModel().moveToOffset(myFixture.getFile().getText().indexOf("header\\n") + 2);
        myFixture.launchAction(myFixture.findSingleIntention(ESCAPED_TO_FENCED_TEXT));
        assertTrue(myFixture.getFile().getText().contains("\"\"\"[RAW_1]\n      header\n      \"\"\"[RAW]\n      body[RAW_1]\"\"\""));

        myFixture.getEditor().getCaretModel().moveToOffset(myFixture.getFile().getText().indexOf("open \\\"\\\"\\\"[RAW]") + 2);
        myFixture.launchAction(myFixture.findSingleIntention(ESCAPED_TO_FENCED_TEXT));
        assertTrue(myFixture.getFile().getText().contains("\"\"\"[RAW_2]\n      open \"\"\"[RAW] and close [RAW_1]\"\"\"\n      end[RAW_2]\"\"\""));

        // 5. Reverse conversion preserves unescaped '/' under 4-Rule Simple-String Escape Bijection
        myFixture.getEditor().getCaretModel().moveToOffset(myFixture.getFile().getText().indexOf("SELECT") + 2);
        myFixture.launchAction(myFixture.findSingleIntention(FENCED_TO_SIMPLE_TEXT));
        assertTrue(myFixture.getFile().getText().contains("\"SELECT \\\"a\\\"/\\\"b\\\"\\nFROM t\""));

        // 6. Incomplete opener still heals to [FENCE]
        String incompleteDoc = "{\n  :type :String\n  :body " + "\"\"\"" + "\n}\n";
        PsiFile recFile = myFixture.configureByText("incomplete_fence.stvn", incompleteDoc);
        myFixture.getEditor().getCaretModel().moveToOffset(recFile.getText().indexOf("\"\"\"") + 3);
        String recPreview = myFixture.getIntentionPreviewText(myFixture.findSingleIntention(PLAIN_TO_FENCED_TEXT));
        assertTrue(recPreview.contains("\"\"\"[FENCE]"));
    }

    private static @Nullable StvnNamespaceSymbolEntry findByName(List<StvnNamespaceSymbolEntry> entries, String name) {
        return entries.stream()
            .filter(e -> name.equals(e.name()))
            .findFirst()
            .orElse(null);
    }

    private static PriorityAction.Priority unwrapPriority(IntentionAction action) {
        IntentionAction cur = action;
        while (cur instanceof IntentionActionDelegate delegate) {
            IntentionAction next = delegate.getDelegate();
            if (next == cur) {
                break;
            }
            cur = next;
        }
        return cur instanceof PriorityAction pa ? pa.getPriority() : PriorityAction.Priority.NORMAL;
    }
}
