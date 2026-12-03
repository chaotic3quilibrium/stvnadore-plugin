package org.stvnadore.plugin.validation;

import com.intellij.codeInsight.daemon.impl.HighlightInfo;
import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.codeInspection.LocalInspectionEP;
import com.intellij.codeInspection.LocalInspectionTool;
import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.codeStyle.CodeStyleManager;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.stvnadore.core.StvnCompiler;
import org.stvnadore.core.ir.StvnDocument;
import org.stvnadore.plugin.browser.StvnNamespaceScope;
import org.stvnadore.plugin.browser.StvnNamespaceSymbolCollector;
import org.stvnadore.plugin.browser.StvnNamespaceSymbolEntry;
import org.stvnadore.plugin.documentation.StvnDocumentationProvider;
import org.stvnadore.plugin.ir.StvnCompiledDocumentCache;
import org.stvnadore.plugin.reference.StvnTypeResolver;
import org.stvnadore.plugin.settings.AliasExpansionMode;
import org.stvnadore.plugin.settings.StvnProjectSettings;
import org.stvnadore.psi.BodyEntry;
import org.stvnadore.psi.TupleLiteral;
import org.stvnadore.psi.Value;

import java.util.ArrayList;
import java.util.List;

/**
 * Dedicated end-to-end IntelliJ Platform verification suite for VOP Nominal {@code #CONST} Discipline
 * (Law 1 Symmetric Brand Partition &amp; Law 2 Nominal {@code #CONST} Schema Discipline) across
 * {@code Pass A}, {@code Pass B} (all {@code 30} local inspections), quick-fixes, inlay hints,
 * hover documentation, code completion, and Namespace Browser fault isolation.
 *
 * @since 2.0.0
 */
@NullMarked
public final class StvnVopNominalConstDisciplinePluginTest extends BasePlatformTestCase {

    private LocalInspectionTool[] createAll30Inspections() {
        List<LocalInspectionTool> tools = new ArrayList<>();
        for (LocalInspectionEP ep : LocalInspectionEP.LOCAL_INSPECTION.getExtensionList()) {
            if (ep.implementationClass != null && ep.implementationClass.startsWith("org.stvnadore.plugin.")) {
                tools.add((LocalInspectionTool) ep.instantiateTool());
            }
        }
        assertEquals("Expected all 30 registered STVN local inspections", 30, tools.size());
        return tools.toArray(LocalInspectionTool[]::new);
    }

    public void testTarget1And2_GauntletV12Stage2ExactReproductionLaw2ParityReuseAndExtractQuickFixes() {
        String stage2WithExistingType = """
            {
              :meta {
                #name "gauntlet_v12_stage2_coil"
                #kind #BODY
              }
              :defs {
                :CoilKa            { #unsigned #size 16 } :Int
                :FlatTopSolenoidKa { #unsigned #size 16 #minIncl 100 #maxExcl 60000 } :Int
                #BASE_COIL_KA      { #unsigned #size 16 } :Int 0x01F4
                #CHAINED_COIL_KA   :FlatTopSolenoidKa #BASE_COIL_KA
              }
              :type :FlatTopSolenoidKa
              :body #BASE_COIL_KA
            }
            """;

        // 1. Pass A (0 inspections) vs Pass B (30 inspections) 1:1 span and prose parity
        myFixture.configureByText("gauntlet_v12_stage2_coil.stvn", stage2WithExistingType);
        List<HighlightInfo> passAErrors = myFixture.doHighlighting(HighlightSeverity.ERROR);
        assertEquals("Pass A must emit strictly 1 Law 2 E008 error (0 E027 cascade on poisoned #BASE_COIL_KA): " + passAErrors,
            1, passAErrors.size());
        HighlightInfo passALaw2 = passAErrors.get(0);
        assertEquals("{ #unsigned #size 16 } :Int", passALaw2.getText());
        assertEquals(
            "Inline constant schema prohibited (#BASE_COIL_KA): extract a named ':Type' declaration in ':defs' or use unadorned ':Boolean', ':Int', ':Float', or ':String' [stvn-core:E008-ERR_INLINE_CONST_SCHEMA_PROHIBITED]",
            passALaw2.getDescription()
        );

        LocalInspectionTool[] all30 = createAll30Inspections();
        myFixture.enableInspections(all30);
        try {
            myFixture.configureByText("gauntlet_v12_stage2_coil.stvn", stage2WithExistingType);
            List<HighlightInfo> passBErrors = myFixture.doHighlighting(HighlightSeverity.ERROR);
            assertEquals("Pass B (all 30 inspections) must match Pass A 1:1 with count == 1: " + passBErrors,
                1, passBErrors.size());
            assertEquals(passALaw2.getStartOffset(), passBErrors.get(0).getStartOffset());
            assertEquals(passALaw2.getEndOffset(), passBErrors.get(0).getEndOffset());
            assertEquals(passALaw2.getDescription(), passBErrors.get(0).getDescription());

            // Safeguard 2: Verify Fix A ('Use existing nominal type') ranks ahead of Fix B ('Extract nominal type')
            int caretOnInlineSchema = stage2WithExistingType.indexOf("#unsigned #size 16 } :Int 0x01F4") + 2;
            myFixture.getEditor().getCaretModel().moveToOffset(caretOnInlineSchema);
            List<String> availableLabels = myFixture.getAvailableIntentions().stream()
                .map(IntentionAction::getText)
                .toList();
            int idxReuse = availableLabels.indexOf("Use existing nominal type ':CoilKa'");
            int idxExtract = availableLabels.indexOf("Extract nominal type ':BaseCoilKa' in ':defs'");
            assertTrue("Expected Fix A in available intentions: " + availableLabels, idxReuse >= 0);
            assertTrue("Expected Fix B in available intentions: " + availableLabels, idxExtract >= 0);
            assertTrue("Safeguard 2: Fix A (Priority.TOP) must rank ahead of Fix B (Priority.HIGH): " + availableLabels,
                idxReuse < idxExtract);

            IntentionAction reuseAction = myFixture.findSingleIntention("Use existing nominal type ':CoilKa'");
            String reusePreview = myFixture.getIntentionPreviewText(reuseAction);
            assertNotNull(reusePreview);
            assertTrue(reusePreview.contains("#BASE_COIL_KA") && reusePreview.contains(":CoilKa 0x01F4"));
            myFixture.launchAction(reuseAction);
            assertTrue(myFixture.getFile().getText().contains("#BASE_COIL_KA :CoilKa 0x01F4")
                || myFixture.getFile().getText().contains("#BASE_COIL_KA      :CoilKa 0x01F4"));

            // 2. Fix B sole-fix extraction, collision escalation (:BaseCoilKa2), Ctrl+Alt+L fixed-point, and Law 1 E027 follow-up
            String stage2ExtractOnly = """
                {
                  :meta {
                    #name "gauntlet_v12_stage2_extract"
                    #kind #BODY
                  }
                  :defs {
                    :BaseCoilKa        :String
                    :FlatTopSolenoidKa { #unsigned #size 16 #minIncl 100 #maxExcl 60000 } :Int
                    #BASE_COIL_KA      { #unsigned #size 16 } :Int 0x01F4
                    #CHAINED_COIL_KA   :FlatTopSolenoidKa #BASE_COIL_KA
                  }
                  :type :FlatTopSolenoidKa
                  :body #BASE_COIL_KA
                }
                """;
            PsiFile extractFile = myFixture.configureByText("gauntlet_v12_stage2_extract.stvn", stage2ExtractOnly);
            myFixture.doHighlighting();
            myFixture.getEditor().getCaretModel().moveToOffset(
                stage2ExtractOnly.indexOf("{ #unsigned #size 16 } :Int 0x01F4") + 2
            );
            IntentionAction extractAction = myFixture.findSingleIntention("Extract nominal type ':BaseCoilKa2' in ':defs'");
            String extractPreview = myFixture.getIntentionPreviewText(extractAction);
            assertNotNull(extractPreview);
            assertTrue(extractPreview.contains(":BaseCoilKa2") && extractPreview.contains("#BASE_COIL_KA"));

            myFixture.launchAction(extractAction);
            PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
            String postExtractText = extractFile.getText();
            assertTrue("Expected extracted :BaseCoilKa2 declaration:\n" + postExtractText,
                postExtractText.contains(":BaseCoilKa2"));

            // Verify 0-diff Ctrl+Alt+L fixed point on extracted declaration in :package as well
            String pkgExtractDoc = """
                {
                  :meta {
                    #name "pkg_extract"
                    #kind #DEFS
                  }
                  :defs {
                    :package :magnet/solenoid {
                      #BASE_COIL_KA { #unsigned #size 16 } :Int 0x01F4
                    }
                  }
                }
                """;
            PsiFile pkgFile = myFixture.configureByText("pkg_extract.stvn_d", pkgExtractDoc);
            myFixture.doHighlighting();
            myFixture.getEditor().getCaretModel().moveToOffset(pkgExtractDoc.indexOf("#unsigned") + 2);
            myFixture.launchAction(myFixture.findSingleIntention("Extract nominal type ':BaseCoilKa' in ':defs'"));
            PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
            String beforeReformat = pkgFile.getText();
            WriteCommandAction.runWriteCommandAction(getProject(), () -> {
                CodeStyleManager.getInstance(getProject()).reformat(pkgFile);
            });
            PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
            assertEquals("Extracted :package nominal type must be a Ctrl+Alt+L fixed point", beforeReformat, pkgFile.getText());

            // Back on stage2ExtractOnly: #CHAINED_COIL_KA and :body now emit Law 1 E027; rebranding #BASE_COIL_KA heals both!
            PsiFile healedStage2 = myFixture.configureByText("gauntlet_v12_stage2_extract.stvn", postExtractText);
            List<HighlightInfo> postExtractErrors = myFixture.doHighlighting(HighlightSeverity.ERROR);
            assertEquals("Expected 2 Law 1 E027 errors (#CHAINED_COIL_KA RHS + :body) after extracting :BaseCoilKa2: "
                + postExtractErrors, 2, postExtractErrors.size());
            assertTrue(postExtractErrors.stream().allMatch(h -> h.getDescription() != null
                && h.getDescription().contains("E027-ERR_INCOMPATIBLE_NOMINAL_TYPE")));

            int bodyRefOffset = postExtractText.lastIndexOf("#BASE_COIL_KA") + 2;
            myFixture.getEditor().getCaretModel().moveToOffset(bodyRefOffset);
            IntentionAction rebrandFix = myFixture.findSingleIntention("Change '#BASE_COIL_KA' type to ':FlatTopSolenoidKa'");
            assertNotNull(myFixture.getIntentionPreviewText(rebrandFix));
            myFixture.launchAction(rebrandFix);
            PsiDocumentManager.getInstance(getProject()).commitAllDocuments();

            List<HighlightInfo> finalErrors = myFixture.doHighlighting(HighlightSeverity.ERROR);
            assertTrue("Rebranding #BASE_COIL_KA to :FlatTopSolenoidKa must yield 0 errors across entire document: "
                + finalErrors, finalErrors.isEmpty());
            assertFalse(StvnCompiler.compile(healedStage2.getText()).hasErrors());
        } finally {
            myFixture.disableInspections(all30);
        }
    }

    public void testTarget1And2_BareTemporalSynthesisEmptyBraceE003CycleE007And30InspectionAntiStacking() {
        LocalInspectionTool[] all30 = createAll30Inspections();
        myFixture.enableInspections(all30);
        try {
            // 1. Bare :TimeEpoch and :DateTime (#offset, #zoned, #audited) extraction synthesis -> 0 errors
            String bareTemporals = """
                {
                  :meta {
                    #name "bare_temporals"
                    #kind #DEFS
                  }
                  :defs {
                    #EPOCH_ZERO :TimeEpoch 0
                    #OFFSET_TS  :DateTime "2026-01-01T00:00:00Z"
                    #ZONED_TS   :DateTime "2026-08-18T18:00:00[America/Chicago]"
                    #AUDITED_TS :DateTime "2026-08-18T18:00:00-05:00[America/Chicago]"
                  }
                }
                """;
            PsiFile temporalFile = myFixture.configureByText("bare_temporals.stvn_d", bareTemporals);
            assertEquals("Expected strictly 4 Law 2 E008 errors on bare temporal #CONSTs (0 missing-temporal-facet stacking)",
                4, myFixture.doHighlighting(HighlightSeverity.ERROR).size());

            String[] extractNames = {
                "Extract nominal type ':EpochZero' in ':defs'",
                "Extract nominal type ':OffsetTs' in ':defs'",
                "Extract nominal type ':ZonedTs' in ':defs'",
                "Extract nominal type ':AuditedTs' in ':defs'"
            };
            String[] anchors = {"#EPOCH_ZERO", "#OFFSET_TS", "#ZONED_TS", "#AUDITED_TS"};
            for (int i = 0; i < extractNames.length; i++) {
                myFixture.doHighlighting();
                String curr = temporalFile.getText();
                int lineIdx = curr.indexOf(anchors[i]);
                int colonIdx = curr.indexOf(":", lineIdx);
                myFixture.getEditor().getCaretModel().moveToOffset(colonIdx + 2);
                myFixture.launchAction(myFixture.findSingleIntention(extractNames[i]));
                PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
            }

            String healedTemporals = temporalFile.getText();
            assertTrue(healedTemporals.contains("{ #ms } :TimeEpoch"));
            assertTrue(healedTemporals.contains("{ #offset } :DateTime"));
            assertTrue(healedTemporals.contains("{ #zoned } :DateTime"));
            assertTrue(healedTemporals.contains("{ #audited } :DateTime"));
            assertTrue("Synthesized temporal nominal types must compile with 0 errors: "
                + myFixture.doHighlighting(HighlightSeverity.ERROR),
                myFixture.doHighlighting(HighlightSeverity.ERROR).isEmpty());

            // 2. #INVALID_PORT {} :Int 8080 -> strictly E003 (0 E008); #BAD_SEQ {} :Seq(:Int) [1] -> strictly E008 (0 E003)
            String emptyBracePrecedence = """
                {
                  :meta {
                    #name "empty_brace_precedence"
                    #kind #DEFS
                  }
                  :defs {
                    #INVALID_PORT {} :Int 8080
                    #BAD_SEQ      {} :Seq(:Int) [1]
                  }
                }
                """;
            myFixture.configureByText("empty_brace_precedence.stvn_d", emptyBracePrecedence);
            List<HighlightInfo> braceErrors = myFixture.doHighlighting(HighlightSeverity.ERROR);
            assertEquals("Expected strictly 2 errors (1 E003 + 1 E008): " + braceErrors, 2, braceErrors.size());
            assertTrue(braceErrors.stream().anyMatch(h -> "{}".equals(h.getText())
                && h.getDescription() != null && h.getDescription().contains("E003-ERR_EMPTY_METADATA_BLOCK")));
            assertTrue(braceErrors.stream().anyMatch(h -> "{} :Seq(:Int)".equals(h.getText())
                && h.getDescription() != null && h.getDescription().contains("E008-ERR_INLINE_CONST_SCHEMA_PROHIBITED")));

            // 3. Facet cycle yields to Core cycle diagnostic (0 Law 2 E008 stacking) + 30-inspection anti-stacking on #MESSY
            String cycleAndMessy = """
                {
                  :meta {
                    #name "cycle_and_messy"
                    #kind #DEFS
                  }
                  :defs {
                    #FACET_A { #minIncl #FACET_B } :Int 10
                    #FACET_B { #minIncl #FACET_A } :Int 20
                    #MESSY   { #minIncl 50000 #size 8 #unsigned } :Int 99999
                  }
                }
                """;
            myFixture.configureByText("cycle_and_messy.stvn_d", cycleAndMessy);
            List<HighlightInfo> messyDiags = myFixture.doHighlighting().stream()
                .filter(h -> h.getSeverity() == HighlightSeverity.ERROR || h.getSeverity() == HighlightSeverity.WARNING)
                .toList();
            int messyLineStart = cycleAndMessy.indexOf("#MESSY");
            List<HighlightInfo> messyHighlights = messyDiags.stream()
                .filter(h -> h.getStartOffset() >= messyLineStart)
                .toList();
            assertEquals("30-inspection anti-stacking: #MESSY must emit strictly 1 diagnostic (Law 2 E008): "
                + messyHighlights, 1, messyHighlights.size());
            assertTrue(messyHighlights.get(0).getDescription().contains("E008-ERR_INLINE_CONST_SCHEMA_PROHIBITED"));

            myFixture.getEditor().getCaretModel().moveToOffset(cycleAndMessy.indexOf("#size 8") + 2);
            assertTrue("Reorder metadata facets intention must be suppressed on Law-2-violating #MESSY",
                myFixture.filterAvailableIntentions("Reorder metadata facets to canonical 5-tier order").isEmpty());
        } finally {
            myFixture.disableInspections(all30);
        }
    }

    public void testTarget2And3_Law1SymmetricBrandPartitionAcrossBodyConstRhsCompositesUnionsLineageAndMultiFileProbe() {
        LocalInspectionTool[] all30 = createAll30Inspections();
        myFixture.enableInspections(all30);
        try {
            // 1. Symmetric Law 1 across :body, #CONST RHS, composites, :Union, and derived bound lineage
            String law1Matrix = """
                {
                  :meta {
                    #name "law1_matrix"
                    #kind #BODY
                  }
                  :defs {
                    :Port      { #unsigned #size 16 #minIncl 1 #maxExcl 65536 } :Int
                    :TimeoutMs { #unsigned #size 32 #minIncl 10 #maxExcl 60000 } :Int
                    #RAW_INT      :Int 8080
                    #DEF_PORT     :Port 8080
                    #BASE_TIMEOUT :TimeoutMs 100
                    :ValidTimeoutBootstrap { #minIncl #RAW_INT } :TimeoutMs
                    :ValidTimeoutLineage   { #minIncl #BASE_TIMEOUT } :TimeoutMs
                    :InvalidTimeoutLineage { #minIncl #DEF_PORT } :TimeoutMs
                    #BAD_RHS_BRAND :Port #RAW_INT
                    :PortOrTimeout :Union(:Port :TimeoutMs)
                    :Envelope :Tuple(
                      :Port
                      :Int
                      :PortOrTimeout
                      :PortOrTimeout
                    )
                  }
                  :type :Envelope
                  :body (
                    #RAW_INT
                    #DEF_PORT
                    #DEF_PORT
                    #RAW_INT
                  )
                }
                """;
            myFixture.configureByText("law1_matrix.stvn", law1Matrix);
            List<HighlightInfo> passBErrors = myFixture.doHighlighting(HighlightSeverity.ERROR);
            // Expected 5 E027 errors: :InvalidTimeoutLineage (#DEF_PORT), #BAD_RHS_BRAND (#RAW_INT),
            // :body slot 0 (#RAW_INT -> :Port), slot 1 (#DEF_PORT -> :Int), slot 3 (#RAW_INT -> :Union(:Port :TimeoutMs))
            // while :ValidTimeoutBootstrap, :ValidTimeoutLineage, and slot 2 (#DEF_PORT -> :PortOrTimeout) pass cleanly!
            assertEquals("Expected strictly 5 Law 1 E027 errors with count == 1 parity: " + passBErrors,
                5, passBErrors.size());
            assertTrue(passBErrors.stream().allMatch(h -> h.getDescription() != null
                && h.getDescription().contains("E027-ERR_INCOMPATIBLE_NOMINAL_TYPE")));

            // Verify Inline constant quick-fix on metadata bound lineage E027 (#DEF_PORT in :InvalidTimeoutLineage)
            int lineagePortOffset = law1Matrix.indexOf("#DEF_PORT } :TimeoutMs") + 2;
            myFixture.getEditor().getCaretModel().moveToOffset(lineagePortOffset);
            IntentionAction inlineLineageFix = myFixture.findSingleIntention("Inline constant '#DEF_PORT' value");
            assertNotNull(myFixture.getIntentionPreviewText(inlineLineageFix));

            // 2. Safeguard 3 (:include multi-file probe) + shared-constant collateral-regression guard
            myFixture.addFileToProject(
                "vop_inc/net_types.core_test.stvn_di",
                """
                {
                  :meta {
                    #name "net_types"
                    #domain "core_test"
                    #kind #DEFS_INCLUDE
                  }
                  :defs {
                    :RemotePort { #unsigned #size 16 #minIncl 1 #maxExcl 65536 } :Int
                  }
                }
                """
            );
            String consumerDoc = """
                {
                  :meta {
                    #name "net_consumer"
                    #domain "core_test"
                    #kind #BODY_INCLUDE
                  }
                  :defs {
                    :include [ "./net_types.core_test.stvn_di" ]
                    #SINGLE_USE_RAW :Int 8080
                    #SHARED_RAW     :Int 4096
                  }
                  :type :Tuple(:RemotePort :Int :RemotePort)
                  :body (#SINGLE_USE_RAW #SHARED_RAW #SHARED_RAW)
                }
                """;
            PsiFile consumerFile = myFixture.addFileToProject("vop_inc/net_consumer.core_test.stvn_i", consumerDoc);
            myFixture.configureFromExistingVirtualFile(consumerFile.getVirtualFile());
            myFixture.doHighlighting();

            int bodyIdx = consumerDoc.indexOf(":body");
            // #SINGLE_USE_RAW is only used in :RemotePort -> multi-file probe succeeds and offers Change type!
            myFixture.getEditor().getCaretModel().moveToOffset(consumerDoc.indexOf("#SINGLE_USE_RAW", bodyIdx) + 2);
            assertEquals("Safeguard 3: multi-file :include probe must offer Change type on single-use constant",
                1, myFixture.filterAvailableIntentions("Change '#SINGLE_USE_RAW' type to ':RemotePort'").size());

            // #SHARED_RAW is ALSO used in unadorned :Int slot 1 -> rebranding would break slot 1, so Change type MUST be withheld!
            myFixture.getEditor().getCaretModel().moveToOffset(consumerDoc.lastIndexOf("#SHARED_RAW") + 2);
            assertTrue("Shared #SHARED_RAW must withhold Change type quick-fix to prevent collateral E027 regression",
                myFixture.filterAvailableIntentions("Change '#SHARED_RAW' type to ':RemotePort'").isEmpty());
            IntentionAction inlineShared = myFixture.findSingleIntention("Inline constant '#SHARED_RAW' value");
            myFixture.launchAction(inlineShared);
            assertTrue(consumerFile.getText().contains("(#SINGLE_USE_RAW #SHARED_RAW 4096)"));
        } finally {
            myFixture.disableInspections(all30);
        }
    }

    public void testTarget3_StateAAndStateBPoisonedConstPW006InlaySuppressionAndHoverParity() {
        StvnProjectSettings projSettings = StvnProjectSettings.getInstance(getProject());
        boolean savedShow = projSettings.getState().showTypeHints;
        AliasExpansionMode savedMode = projSettings.getState().aliasExpansionMode;
        projSettings.getState().showTypeHints = true;
        projSettings.getState().aliasExpansionMode = AliasExpansionMode.FULL;

        LocalInspectionTool[] all30 = createAll30Inspections();
        myFixture.enableInspections(all30);
        try {
            String stateADoc = """
                {
                  :meta {
                    #name "state_ab_poison_and_hover"
                    #kind #BODY
                  }
                  :defs {
                    :FlatTopSolenoidKa { #unsigned #size 16 #minIncl 100 #maxExcl 60000 } :Int
                    :Port              { #unsigned #size 16 #minIncl 1 #maxExcl 65536 } :Int
                    #MIN_RAW           :Int 100
                    #DEF_PORT          :Port 8080
                    :ValidLineage      { #minIncl #MIN_RAW } :FlatTopSolenoidKa
                    :BadLineage        { #minIncl #DEF_PORT } :FlatTopSolenoidKa
                    #BAD_COIL          { #size 16 } :Int 500
                    #RAW_COIL          :Int 500
                    #RHS_MISMATCH      :FlatTopSolenoidKa #RAW_COIL
                  }
                  :type :Tuple(:FlatTopSolenoidKa :FlatTopSolenoidKa)
                  :body (#BAD_COIL #RAW_COIL)
                }
                """;

            PsiFile stateAFile = myFixture.configureByText("state_ab_poison_and_hover.stvn", stateADoc);
            assertTrue("State A must lower Pass 3 payload",
                StvnCompiledDocumentCache.getSnapshot(stateAFile).document().flatMap(StvnDocument::payload).isPresent());

            List<HighlightInfo> diags = myFixture.doHighlighting();
            int bodyStart = stateADoc.indexOf(":body");
            int badCoilBodyStart = stateADoc.indexOf("#BAD_COIL", bodyStart);
            assertTrue("Expected PW006 on Law-2-poisoned #BAD_COIL in :body: " + diags,
                diags.stream().anyMatch(h -> h.getStartOffset() == badCoilBodyStart
                    && h.getSeverity() == HighlightSeverity.WARNING
                    && h.getDescription() != null
                    && h.getDescription().contains("PW006-WARN_POISONED_CONSTANT_USAGE")));

            List<Value> stateASlots = extractBodyTupleSlots(stateAFile);
            assertEquals("\u26A0 :FlatTopSolenoidKa (-> :Int)", StvnTypeResolver.resolveValueType(stateASlots.get(0)));
            assertNull("Law 1 E027 #RAW_COIL must emit 0 inlay badges in State A",
                StvnTypeResolver.resolveValueType(stateASlots.get(1)));

            // Hover checks in State A
            StvnDocumentationProvider docProvider = new StvnDocumentationProvider();
            String badLhsHover = renderHover(docProvider, stateAFile, stateADoc.indexOf("#BAD_COIL          {") + 2);
            assertNotNull(badLhsHover);
            assertFalse("TB-02: Law-2-violating :defs LHS must omit Compliance Status", badLhsHover.contains("Compliance Status:"));
            assertFalse("Law-2-violating :defs LHS must omit Valid Lexical & Syntax Forms",
                badLhsHover.contains("Valid Lexical &amp; Syntax Forms:"));

            String bodyPoisonHover = renderHover(docProvider, stateAFile, badCoilBodyStart + 2);
            assertNotNull(bodyPoisonHover);
            assertTrue("Poisoned :body reference hover must show PW006:\n" + bodyPoisonHover,
                bodyPoisonHover.contains("PW006-WARN_POISONED_CONSTANT_USAGE"));

            String bodyE027Hover = renderHover(docProvider, stateAFile, stateADoc.indexOf("#RAW_COIL)", bodyStart) + 2);
            assertNotNull(bodyE027Hover);
            assertTrue("Law 1 :body E027 hover must show In Violation:\n" + bodyE027Hover,
                bodyE027Hover.contains("In Violation") && bodyE027Hover.contains("E027-ERR_INCOMPATIBLE_NOMINAL_TYPE"));

            String rhsE027Hover = renderHover(
                docProvider,
                stateAFile,
                stateADoc.indexOf("#RAW_COIL", stateADoc.indexOf("#RHS_MISMATCH")) + 2
            );
            assertNotNull(rhsE027Hover);
            assertTrue("#CONST RHS Law 1 E027 hover must show In Violation:\n" + rhsE027Hover,
                rhsE027Hover.contains("In Violation") && rhsE027Hover.contains("E027-ERR_INCOMPATIBLE_NOMINAL_TYPE"));

            String badLineageHover = renderHover(
                docProvider,
                stateAFile,
                stateADoc.indexOf("#DEF_PORT } :FlatTopSolenoidKa") + 2
            );
            assertNotNull(badLineageHover);
            assertTrue("Metadata bound lineage E027 hover must show In Violation:\n" + badLineageHover,
                badLineageHover.contains("In Violation") && badLineageHover.contains("E027-ERR_INCOMPATIBLE_NOMINAL_TYPE"));

            String validLineageHover = renderHover(
                docProvider,
                stateAFile,
                stateADoc.indexOf("#MIN_RAW } :FlatTopSolenoidKa") + 2
            );
            assertNotNull(validLineageHover);
            assertFalse("Safeguard 4.22: compliant metadata facet #CONST hover must omit Compliance Status:\n"
                + validLineageHover, validLineageHover.contains("Compliance Status:"));

            // State B (Pass-3-suspended via #kind #DEFS): 1:1 inlay & hover parity
            String stateBDoc = stateADoc.replace("#kind #BODY", "#kind #DEFS");
            PsiFile stateBFile = myFixture.configureByText("state_b_poison_and_hover.stvn", stateBDoc);
            assertTrue("State B must suspend Pass 3 payload lowering",
                StvnCompiledDocumentCache.getSnapshot(stateBFile).document().flatMap(StvnDocument::payload).isEmpty());
            List<Value> stateBSlots = extractBodyTupleSlots(stateBFile);
            assertEquals("\u26A0 :FlatTopSolenoidKa (-> :Int)", StvnTypeResolver.resolveValueType(stateBSlots.get(0)));
            assertNull("Law 1 E027 #RAW_COIL must emit 0 inlay badges in State B",
                StvnTypeResolver.resolveValueType(stateBSlots.get(1)));
        } finally {
            projSettings.getState().showTypeHints = savedShow;
            projSettings.getState().aliasExpansionMode = savedMode;
            myFixture.disableInspections(all30);
        }
    }

    public void testTarget3_CompletionFilteringAcrossNominalPrimitiveSumAndMetadataFacetSlots() {
        String defsPrefix = """
              :defs {
                :Port      { #unsigned #size 16 #minIncl 1 #maxExcl 65536 } :Int
                :TimeoutMs { #unsigned #size 32 #minIncl 10 #maxExcl 60000 } :Int
                #RAW_INT     :Int 500
                #DEF_PORT    :Port 8080
                #DEF_TIMEOUT :TimeoutMs 1000
                #BAD_PORT    { #size 16 } :Int 8080
              }
            """;

        // 1. Nominal :Port slot -> offers #DEF_PORT; excludes #RAW_INT, #DEF_TIMEOUT, #BAD_PORT
        myFixture.configureByText("cmp_port.stvn", "{\n" + defsPrefix + "  :type :Port\n  :body <caret>\n}");
        myFixture.completeBasic();
        List<String> portLookups = myFixture.getLookupElementStrings();
        assertNotNull(portLookups);
        assertTrue(portLookups.contains("#DEF_PORT"));
        assertFalse(portLookups.contains("#RAW_INT"));
        assertFalse(portLookups.contains("#DEF_TIMEOUT"));
        assertFalse(portLookups.contains("#BAD_PORT"));

        // 2. Unadorned :Int slot -> offers #RAW_INT; excludes #DEF_PORT, #DEF_TIMEOUT, #BAD_PORT
        myFixture.configureByText("cmp_int.stvn", "{\n" + defsPrefix + "  :type :Int\n  :body <caret>\n}");
        myFixture.completeBasic();
        List<String> intLookups = myFixture.getLookupElementStrings();
        assertNotNull(intLookups);
        assertTrue(intLookups.contains("#RAW_INT"));
        assertFalse(intLookups.contains("#DEF_PORT"));
        assertFalse(intLookups.contains("#DEF_TIMEOUT"));
        assertFalse(intLookups.contains("#BAD_PORT"));

        // 3. :Union(:Port :TimeoutMs) -> offers #DEF_PORT and #DEF_TIMEOUT; excludes #RAW_INT and #BAD_PORT
        myFixture.configureByText(
            "cmp_union.stvn",
            "{\n" + defsPrefix + "  :type :Union(:Port :TimeoutMs)\n  :body <caret>\n}"
        );
        myFixture.completeBasic();
        List<String> unionLookups = myFixture.getLookupElementStrings();
        assertNotNull(unionLookups);
        assertTrue(unionLookups.contains("#DEF_PORT"));
        assertTrue(unionLookups.contains("#DEF_TIMEOUT"));
        assertFalse(unionLookups.contains("#RAW_INT"));
        assertFalse(unionLookups.contains("#BAD_PORT"));

        // 4. Metadata facet on #CONST offers 0 #facet keywords
        myFixture.configureByText(
            "cmp_const_meta.stvn_d",
            "{\n  :defs {\n    #ILLEGAL_META { <caret> } :Int 1\n  }\n}"
        );
        myFixture.completeBasic();
        List<String> constMetaLookups = myFixture.getLookupElementStrings();
        if (constMetaLookups != null) {
            assertFalse(constMetaLookups.contains("#unsigned"));
            assertFalse(constMetaLookups.stream().anyMatch(s -> s.startsWith("#size")));
        }

        // 5. Derived nominal bound slot (:SafeTimeout { #minIncl <caret> } :TimeoutMs) -> offers #RAW_INT + #DEF_TIMEOUT;
        // excludes #DEF_PORT, #BAD_PORT, and sibling #facet keywords!
        myFixture.configureByText(
            "cmp_derived_bound.stvn_d",
            """
            {
              :defs {
                :Port        { #unsigned #size 16 #minIncl 1 #maxExcl 65536 } :Int
                :TimeoutMs   { #unsigned #size 32 #minIncl 10 #maxExcl 60000 } :Int
                #RAW_INT     :Int 500
                #DEF_PORT    :Port 8080
                #DEF_TIMEOUT :TimeoutMs 1000
                #BAD_PORT    { #size 16 } :Int 8080
                :SafeTimeout { #minIncl #<caret> } :TimeoutMs
              }
            }
            """
        );
        myFixture.completeBasic();
        List<String> boundLookups = myFixture.getLookupElementStrings();
        assertNotNull(boundLookups);
        assertTrue("Expected bootstrap #RAW_INT in derived bound completion: " + boundLookups,
            boundLookups.contains("#RAW_INT"));
        assertTrue("Expected ancestor-branded #DEF_TIMEOUT in derived bound completion: " + boundLookups,
            boundLookups.contains("#DEF_TIMEOUT"));
        assertFalse("Unrelated brand #DEF_PORT must be excluded: " + boundLookups,
            boundLookups.contains("#DEF_PORT"));
        assertFalse("Law-2-poisoned #BAD_PORT must be excluded: " + boundLookups,
            boundLookups.contains("#BAD_PORT"));
        assertFalse("Sibling #maxExcl facet keyword must not pollute bound argument slot: " + boundLookups,
            boundLookups.stream().anyMatch(s -> s.startsWith("#maxExcl")));
    }

    public void testTarget3And4_NamespaceBrowserFaultIsolationAndConformanceHygiene() {
        String mixedFaultDoc = """
            {
              :meta {
                #name "browser_fault_isolation"
                #kind #BODY
              }
              :defs {
                :CoilKa         { #unsigned #size 16 } :Int
                #HEALTHY_COIL   :CoilKa 500
                #BOOTSTRAP_GAIN :Int 10
                #POISONED_COIL  { #unsigned #size 16 } :Int 500
              }
              :type :Tuple(:CoilKa :Int)
              :body (#HEALTHY_COIL #BOOTSTRAP_GAIN)
            }
            """;
        PsiFile file = myFixture.configureByText("browser_fault_isolation.stvn", mixedFaultDoc);

        List<StvnNamespaceSymbolEntry> defsSymbols = StvnNamespaceSymbolCollector.collectSymbols(file, StvnNamespaceScope.DEFS);
        List<StvnNamespaceSymbolEntry> typeSymbols = StvnNamespaceSymbolCollector.collectSymbols(file, StvnNamespaceScope.TYPE);
        List<StvnNamespaceSymbolEntry> bodySymbols = StvnNamespaceSymbolCollector.collectSymbols(file, StvnNamespaceScope.BODY);

        assertTrue(defsSymbols.stream().anyMatch(e -> ":CoilKa".equals(e.name())));
        assertTrue(defsSymbols.stream().anyMatch(e -> "#HEALTHY_COIL".equals(e.name())));
        assertTrue(defsSymbols.stream().anyMatch(e -> "#BOOTSTRAP_GAIN".equals(e.name())));
        assertTrue(typeSymbols.stream().anyMatch(e -> ":CoilKa".equals(e.name())));
        assertTrue(bodySymbols.stream().anyMatch(e -> "#HEALTHY_COIL".equals(e.name())));
        assertTrue(bodySymbols.stream().anyMatch(e -> "#BOOTSTRAP_GAIN".equals(e.name())));
    }

    private static List<Value> extractBodyTupleSlots(PsiFile file) {
        BodyEntry body = PsiTreeUtil.findChildOfType(file, BodyEntry.class);
        assertNotNull(body);
        assertNotNull(body.getValue());
        assertNotNull(body.getValue().getCollectionValue());
        TupleLiteral tuple = body.getValue().getCollectionValue().getTupleLiteral();
        assertNotNull(tuple);
        return tuple.getValueList();
    }

    private @Nullable String renderHover(StvnDocumentationProvider provider, PsiFile file, int offset) {
        PsiElement leaf = file.findElementAt(offset);
        assertNotNull(leaf);
        PsiElement target = provider.getCustomDocumentationElement(myFixture.getEditor(), file, leaf, offset);
        if (target == null) {
            var ref = file.findReferenceAt(offset);
            target = ref != null ? ref.resolve() : leaf;
        }
        return target != null ? provider.generateDoc(target, leaf) : null;
    }
}
