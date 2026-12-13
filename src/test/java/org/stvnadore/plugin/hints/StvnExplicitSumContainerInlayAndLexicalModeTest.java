package org.stvnadore.plugin.hints;

import com.intellij.codeInsight.daemon.impl.HighlightInfo;
import com.intellij.codeInsight.hints.BlockConstraints;
import com.intellij.codeInsight.hints.HorizontalConstraints;
import com.intellij.codeInsight.hints.ImmediateConfigurable;
import com.intellij.codeInsight.hints.InlayHintsSink;
import com.intellij.codeInsight.hints.presentation.InlayPresentation;
import com.intellij.codeInsight.hints.presentation.RootInlayPresentation;
import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiManager;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import org.jetbrains.annotations.NotNull;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.stvnadore.plugin.StvnBundle;
import org.stvnadore.plugin.documentation.StvnDocumentationProvider;
import org.stvnadore.plugin.reference.StvnTypeResolver;
import org.stvnadore.plugin.settings.AliasExpansionMode;
import org.stvnadore.plugin.settings.StvnConfigurable;
import org.stvnadore.plugin.settings.StvnProjectSettings;
import org.stvnadore.plugin.settings.StvnSettings;
import org.stvnadore.plugin.validation.StvnVariantStyleInspection;
import org.stvnadore.psi.BodyEntry;
import org.stvnadore.psi.ListLiteral;
import org.stvnadore.psi.MapEntry;
import org.stvnadore.psi.MapLiteral;
import org.stvnadore.psi.PackageEnclosure;
import org.stvnadore.psi.TupleLiteral;
import org.stvnadore.psi.TypeDefinition;
import org.stvnadore.psi.UseMapAlias;
import org.stvnadore.psi.Value;

import javax.swing.JCheckBox;
import javax.swing.JComponent;
import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * End-to-end IntelliJ Platform regression suite covering Target A (recursive inlay descent through
 * explicit, implicit, and mixed sum variant wrappers into composite containers with single unified
 * closing-delimiter badges and structural compatibility guards) and Target B (scope-verified short
 * lexical nominal display mode vs. persistent Full-FQNI toggle and {@code Ctrl+Click} target invariance).
 */
@NullMarked
public final class StvnExplicitSumContainerInlayAndLexicalModeTest extends BasePlatformTestCase {

    private static final String RFC8259_JSON_SCHEMA = """
        // rfc8259_json.json_schema.stvn_d
        {
          :meta {
            #name "rfc8259_json"
            #domain "json_schema"
            #kind #DEFS
          }
          :defs {
            :package :org/ietf/rfc8259/json {
              :JsonNull    :Enum[#NULL]
              :JsonBoolean :Boolean
              :JsonInt     { #size 54 } :Int
              :JsonFloat   :Float
              :JsonString  :String
              :JsonObject  :Map(:JsonString :JsonValue)
              :JsonArray   :Seq(:JsonValue)
              :JsonValue   :Union(
                :JsonNull
                :JsonBoolean
                :JsonInt
                :JsonFloat
                :JsonString
                :JsonObject
                :JsonArray
              )
            }
          }
        }
        """;

    private static final String POST_6_JSON_IN_STVN = """
        // post_6_json_in_stvn.json.stvn_i
        {
          :meta {
            #name "post_6_json_in_stvn"
            #domain "json"
            #kind #BODY_INCLUDE
          }
          :defs {
            :include [ "rfc8259_json.json_schema.stvn_d" ]
            :use [ :org/ietf/rfc8259/json { #strip } ]
          }
          :type :JsonValue
          :body {
            ["format" "STVN"]
            ["version" "2.0.0"]
            ["typed" #TRUE]
            ["legacy" #NULL]
            ["mixed" ["text" 42 3.14 #FALSE]]
            ["metadata" { ["epoch_ms" 1773579600000] ["rating" 4.95] }]
          }
        }
        """;

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        StvnSettings.getInstance(getProject()).getState().useLongFormSumTypes = true;
        StvnProjectSettings projSettings = StvnProjectSettings.getInstance(getProject());
        projSettings.getState().showTypeHints = true;
        projSettings.getState().aliasExpansionMode = AliasExpansionMode.FULL;
        StvnTypeInlayHintsProvider.setShowFullFqniEnabled(false);
    }

    @Override
    protected void tearDown() throws Exception {
        try {
            StvnTypeInlayHintsProvider.setShowFullFqniEnabled(false);
            StvnProjectSettings projSettings = StvnProjectSettings.getInstance(getProject());
            if (projSettings != null) {
                projSettings.getState().showTypeHints = true;
                projSettings.getState().aliasExpansionMode = AliasExpansionMode.FULL;
            }
        } finally {
            super.tearDown();
        }
    }

    public void testRfc8259JsonImplicitAndExplicitMaterializedContainerDescentAndDualLexicalModes() {
        try {
            PsiFile schemaFile = myFixture.addFileToProject("json/rfc8259_json.json_schema.stvn_d", RFC8259_JSON_SCHEMA);
            PsiFile payloadFile = myFixture.addFileToProject("json/post_6_json_in_stvn.json.stvn_i", POST_6_JSON_IN_STVN);
            myFixture.configureFromExistingVirtualFile(payloadFile.getVirtualFile());

            assertZeroHighlightErrors(payloadFile);

            // 1. Implicit Rule C baseline in default Short Lexical mode (showFullFqni = false)
            Map<Integer, List<String>> implicitShort = collectInlaysByOffset(payloadFile);
            Value bodyVal = requireBodyValue(payloadFile);
            assertEquals(
                List.of(":JsonValue [#6] (-> :JsonObject)"),
                implicitShort.get(bodyVal.getTextRange().getEndOffset())
            );
            assertAllPost6InteriorInlaysShort(payloadFile, implicitShort);

            // 2. Click [#6] on :body, [#7] on "mixed", and [#6] on "metadata" -> explicit #6 / #7 containers
            assertTrue(StvnInlayHintsCollector.materializeInferredSumStep(bodyVal, 0));
            Value mixedAfterBody = findMappedValueForKey(requireBodyValue(payloadFile), "\"mixed\"");
            assertTrue(StvnInlayHintsCollector.materializeInferredSumStep(mixedAfterBody, 0));
            Value metadataAfterMixed = findMappedValueForKey(requireBodyValue(payloadFile), "\"metadata\"");
            assertTrue(StvnInlayHintsCollector.materializeInferredSumStep(metadataAfterMixed, 0));

            String materializedText = payloadFile.getText();
            assertTrue(materializedText.contains(":body #6 {"));
            assertTrue(materializedText.contains("[\"mixed\" #7 ["));
            assertTrue(materializedText.contains("[\"metadata\" #6 {"));
            assertZeroHighlightErrors(payloadFile);

            // 3. Verify explicit containers keep 100% of interior inlays AND emit strictly 1 closing-delimiter badge
            Map<Integer, List<String>> explicitShort = collectInlaysByOffset(payloadFile);
            Value explicitBody = requireBodyValue(payloadFile);
            Value explicitMixed = findMappedValueForKey(explicitBody, "\"mixed\"");
            Value explicitMetadata = findMappedValueForKey(explicitBody, "\"metadata\"");

            assertEquals(
                "Outer :body #6 { ... } must emit strictly 1 unified closing badge",
                List.of(":JsonValue #6 (-> :JsonObject)"),
                explicitShort.get(explicitBody.getTextRange().getEndOffset())
            );
            assertEquals(
                "Explicit \"mixed\" #7 [ ... ] must emit strictly 1 unified closing badge",
                List.of(":JsonValue #7 (-> :JsonArray)"),
                explicitShort.get(explicitMixed.getTextRange().getEndOffset())
            );
            assertEquals(
                "Explicit \"metadata\" #6 { ... } must emit strictly 1 unified closing badge",
                List.of(":JsonValue #6 (-> :JsonObject)"),
                explicitShort.get(explicitMetadata.getTextRange().getEndOffset())
            );
            assertAllPost6InteriorInlaysShort(payloadFile, explicitShort);

            // 4. Toggle showFullFqni = true live without reopening file and verify Full FQNI rendering + Ctrl+Click parity
            Value stvnVal = findMappedValueForKey(explicitBody, "\"format\"");
            List<StvnInlayHintsCollector.ClickableTypeSegment> shortBodyLinks =
                StvnInlayHintsCollector.extractBoundClickableTypeSegments(explicitBody, ":JsonValue #6 (-> :JsonObject)");
            List<StvnInlayHintsCollector.ClickableTypeSegment> shortStvnLinks =
                StvnInlayHintsCollector.extractBoundClickableTypeSegments(stvnVal, ":JsonValue [#5] (-> :JsonString -> :String)");

            StvnTypeInlayHintsProvider.setShowFullFqniEnabled(true);
            Map<Integer, List<String>> explicitFull = collectInlaysThroughProvider(payloadFile);

            assertEquals(
                List.of(":org/ietf/rfc8259/json/JsonValue #6 (-> :org/ietf/rfc8259/json/JsonObject)"),
                explicitFull.get(explicitBody.getTextRange().getEndOffset())
            );
            assertEquals(
                List.of(":org/ietf/rfc8259/json/JsonValue #7 (-> :org/ietf/rfc8259/json/JsonArray)"),
                explicitFull.get(explicitMixed.getTextRange().getEndOffset())
            );
            assertEquals(
                List.of(":org/ietf/rfc8259/json/JsonValue #6 (-> :org/ietf/rfc8259/json/JsonObject)"),
                explicitFull.get(explicitMetadata.getTextRange().getEndOffset())
            );
            assertEquals(
                List.of(":org/ietf/rfc8259/json/JsonValue [#5] (-> :org/ietf/rfc8259/json/JsonString -> :String)"),
                explicitFull.get(stvnVal.getTextRange().getEndOffset())
            );

            List<StvnInlayHintsCollector.ClickableTypeSegment> fullBodyLinks =
                StvnInlayHintsCollector.extractBoundClickableTypeSegments(
                    explicitBody,
                    ":org/ietf/rfc8259/json/JsonValue #6 (-> :org/ietf/rfc8259/json/JsonObject)"
                );
            List<StvnInlayHintsCollector.ClickableTypeSegment> fullStvnLinks =
                StvnInlayHintsCollector.extractBoundClickableTypeSegments(
                    stvnVal,
                    ":org/ietf/rfc8259/json/JsonValue [#5] (-> :org/ietf/rfc8259/json/JsonString -> :String)"
                );

            assertSamePsiTargetsAcrossModes(shortBodyLinks, fullBodyLinks, schemaFile);
            assertSamePsiTargetsAcrossModes(shortStvnLinks, fullStvnLinks, schemaFile);
        } finally {
            StvnTypeInlayHintsProvider.setShowFullFqniEnabled(false);
        }
    }

    public void testAllThreeSumWrappersAcrossAllFourCompositeContainersAndFiveMultiHopSpineShapes() {
        try {
            myFixture.addFileToProject("spines/rfc8259_json.json_schema.stvn_d", RFC8259_JSON_SCHEMA);

            // Part A: ExplicitOptionValue (#Some/#S/#None), ExplicitEitherValue (#Left/#Right/#L/#R),
            // ExplicitUnionValue (#1..#4) over MapLiteral, Seq ListLiteral, Set ListLiteral, TupleLiteral (Rule 5.2.1),
            // plus binary-prefix :Enum-key map entry [ #Some 99 ] inside implicit & explicit sum-wrapped :Map
            String matrixSrc = """
                {
                  :meta {
                    #name "wrapper_container_matrix"
                    #domain "spines"
                    #kind #BODY
                  }
                  :defs {
                    :ControlKey :Enum[#Some #None #OK]
                    :KeyedMap   :Map(:ControlKey :Int)
                    :PairTuple  :Tuple(:String :Int)
                    :TagSet     :Set(:String)
                    :NumSeq     :Seq(:Int)
                    :MultiUnion :Union(:KeyedMap :NumSeq :TagSet :PairTuple)
                  }
                  :type :Tuple(
                    :Option(:Tuple(:String :Int))
                    :Option(:Set(:String))
                    :Either(:Map(:String :Int) :Tuple(:String :Boolean))
                    :Either(:Map(:String :Int) :Tuple(:String :Boolean))
                    :MultiUnion
                    :MultiUnion
                    :MultiUnion
                    :MultiUnion
                    :Option(:KeyedMap)
                    :Option(:KeyedMap)
                  )
                  :body (
                    #Some ("alpha" 42)
                    #S ["tag_a" "tag_b"]
                    #Left {["err_code" 500]}
                    #R ("ready" #TRUE)
                    #1 {[#Some 77]}
                    #2 [10 20]
                    #3 ["u1" "u2"]
                    #4 ("pair" 9)
                    {[#Some 88]}
                    #Some {[#Some 99]}
                  )
                }
                """;
            PsiFile matrixFile = myFixture.configureByText("wrapper_container_matrix.spines.stvn", matrixSrc);
            assertZeroHighlightErrors(matrixFile);
            Map<Integer, List<String>> matrixInlays = collectInlaysByOffset(matrixFile);

            List<Value> slots = unwrapOuterTupleSlots(requireBodyValue(matrixFile));
            assertEquals(10, slots.size());

            // Slot 0: Rule 5.2.1 #Some ("alpha" 42) on :Option(:Tuple(:String :Int))
            assertEquals(List.of(":Option( :Tuple( :String :Int ) ) #Some"), matrixInlays.get(slots.get(0).getTextRange().getEndOffset()));
            List<Value> s0Fields = unwrapInnerContainerElements(slots.get(0));
            assertEquals(List.of(":String"), matrixInlays.get(s0Fields.get(0).getTextRange().getEndOffset()));
            assertEquals(List.of(":Int"), matrixInlays.get(s0Fields.get(1).getTextRange().getEndOffset()));

            // Slot 1: #S ["tag_a" "tag_b"] on :Option(:Set(:String))
            assertEquals(List.of(":Option( :Set( :String ) ) #Some"), matrixInlays.get(slots.get(1).getTextRange().getEndOffset()));
            List<Value> s1Elems = unwrapInnerContainerElements(slots.get(1));
            assertEquals(List.of(":String"), matrixInlays.get(s1Elems.get(0).getTextRange().getEndOffset()));
            assertEquals(List.of(":String"), matrixInlays.get(s1Elems.get(1).getTextRange().getEndOffset()));

            // Slot 2 & 3: #Left {["err_code" 500]} and #R ("ready" #TRUE)
            assertEquals(
                List.of(":Either( :Map( :String :Int ) :Tuple( :String :Boolean ) ) #Left"),
                matrixInlays.get(slots.get(2).getTextRange().getEndOffset())
            );
            Value err500 = findMappedValueForKey(slots.get(2), "\"err_code\"");
            assertEquals(List.of(":Int"), matrixInlays.get(err500.getTextRange().getEndOffset()));

            assertEquals(
                List.of(":Either( :Map( :String :Int ) :Tuple( :String :Boolean ) ) #Right"),
                matrixInlays.get(slots.get(3).getTextRange().getEndOffset())
            );
            List<Value> s3Fields = unwrapInnerContainerElements(slots.get(3));
            assertEquals(List.of(":String"), matrixInlays.get(s3Fields.get(0).getTextRange().getEndOffset()));
            assertEquals(List.of(":Boolean"), matrixInlays.get(s3Fields.get(1).getTextRange().getEndOffset()));

            // Slots 4..7: ExplicitUnionValue #1 Map, #2 Seq, #3 Set, #4 Tuple
            assertEquals(List.of(":MultiUnion #1 (-> :KeyedMap)"), matrixInlays.get(slots.get(4).getTextRange().getEndOffset()));
            assertEquals(List.of(":MultiUnion #2 (-> :NumSeq)"), matrixInlays.get(slots.get(5).getTextRange().getEndOffset()));
            assertEquals(List.of(":MultiUnion #3 (-> :TagSet)"), matrixInlays.get(slots.get(6).getTextRange().getEndOffset()));
            assertEquals(List.of(":MultiUnion #4 (-> :PairTuple)"), matrixInlays.get(slots.get(7).getTextRange().getEndOffset()));
            assertEquals(List.of(":Int"), matrixInlays.get(unwrapInnerContainerElements(slots.get(5)).get(0).getTextRange().getEndOffset()));
            assertEquals(List.of(":String"), matrixInlays.get(unwrapInnerContainerElements(slots.get(6)).get(0).getTextRange().getEndOffset()));
            assertEquals(List.of(":Int"), matrixInlays.get(unwrapInnerContainerElements(slots.get(7)).get(1).getTextRange().getEndOffset()));

            // Slots 4, 8, 9: binary-prefix :Enum key [#Some 77], {[#Some 88]}, #Some {[#Some 99]}
            assertTrue("Binary-prefix map value 77 must render :Int", matrixInlays.containsKey(matrixFile.getText().indexOf("77") + 2));
            assertTrue("Implicit sum-wrapped binary-prefix map value 88 must render :Int", matrixInlays.containsKey(matrixFile.getText().indexOf("88") + 2));
            assertTrue("Explicit sum-wrapped binary-prefix map value 99 must render :Int", matrixInlays.containsKey(matrixFile.getText().indexOf("99") + 2));

            // Part B: All 5 multi-hop spine shapes on :OptJson :Option(:JsonValue)
            String fiveSpinesSrc = """
                {
                  :meta {
                    #name "five_spines"
                    #domain "spines"
                    #kind #BODY_INCLUDE
                  }
                  :defs {
                    :include [ "rfc8259_json.json_schema.stvn_d" ]
                    :use [ :org/ietf/rfc8259/json { #strip } ]
                    :OptJson :Option(:JsonValue)
                  }
                  :type :Tuple(:JsonValue :OptJson :OptJson :OptJson :JsonValue)
                  :body (
                    #6 {["s1" "v1"]}
                    #Some {["s2" "v2"]}
                    #6 {["s3" "v3"]}
                    #Some #6 {["s4" "v4"]}
                    #6 {
                      ["mixed" #7 [#5 "text" #3 42]]
                      ["metadata" #6 {["epoch_ms" #3 1773579600000]}]
                    }
                  )
                }
                """;
            PsiFile spinesFile = myFixture.addFileToProject("spines/five_spines.spines.stvn_i", fiveSpinesSrc);
            myFixture.configureFromExistingVirtualFile(spinesFile.getVirtualFile());
            assertZeroHighlightErrors(spinesFile);

            Map<Integer, List<String>> spineInlays = collectInlaysByOffset(spinesFile);
            List<Value> spineSlots = unwrapOuterTupleSlots(requireBodyValue(spinesFile));
            assertEquals(5, spineSlots.size());

            // 1. Explicit -> Container
            assertEquals(List.of(":JsonValue #6 (-> :JsonObject)"), spineInlays.get(spineSlots.get(0).getTextRange().getEndOffset()));
            assertEquals(
                List.of(":JsonValue [#5] (-> :JsonString -> :String)"),
                spineInlays.get(findMappedValueForKey(spineSlots.get(0), "\"s1\"").getTextRange().getEndOffset())
            );

            // 2. Explicit -> Implicit -> Container (#Some {["s2" "v2"]}) — inner [#6] must be clickable!
            String slot2Badge = ":OptJson #Some (-> :JsonValue [#6] (-> :JsonObject))";
            assertEquals(List.of(slot2Badge), spineInlays.get(spineSlots.get(1).getTextRange().getEndOffset()));
            assertEquals(
                List.of(":JsonValue [#5] (-> :JsonString -> :String)"),
                spineInlays.get(findMappedValueForKey(spineSlots.get(1), "\"s2\"").getTextRange().getEndOffset())
            );
            List<StvnInlayHintsCollector.MaterializableTagSegment> slot2ClickableTags =
                StvnInlayHintsCollector.extractBoundMaterializableTagSegments(spineSlots.get(1), slot2Badge);
            assertEquals("Inner [#6] on Explicit -> Implicit -> Container must remain clickable", 1, slot2ClickableTags.size());
            assertEquals("[#6]", slot2ClickableTags.getFirst().badgeToken());
            assertEquals(1, slot2ClickableTags.getFirst().stepIndex());

            // 3. Implicit -> Explicit -> Container (#6 {["s3" "v3"]} on :OptJson) — outer [#Some] clickable!
            String slot3Badge = ":OptJson [#Some] (-> :JsonValue #6 (-> :JsonObject))";
            assertEquals(List.of(slot3Badge), spineInlays.get(spineSlots.get(2).getTextRange().getEndOffset()));
            assertEquals(
                List.of(":JsonValue [#5] (-> :JsonString -> :String)"),
                spineInlays.get(findMappedValueForKey(spineSlots.get(2), "\"s3\"").getTextRange().getEndOffset())
            );
            List<StvnInlayHintsCollector.MaterializableTagSegment> slot3ClickableTags =
                StvnInlayHintsCollector.extractBoundMaterializableTagSegments(spineSlots.get(2), slot3Badge);
            assertEquals(1, slot3ClickableTags.size());
            assertEquals("[#Some]", slot3ClickableTags.getFirst().badgeToken());

            // 4. Explicit -> Explicit -> Container (#Some #6 {["s4" "v4"]}) — strictly 1 closing badge!
            assertEquals(
                List.of(":OptJson #Some (-> :JsonValue #6 (-> :JsonObject))"),
                spineInlays.get(spineSlots.get(3).getTextRange().getEndOffset())
            );
            assertEquals(
                List.of(":JsonValue [#5] (-> :JsonString -> :String)"),
                spineInlays.get(findMappedValueForKey(spineSlots.get(3), "\"s4\"").getTextRange().getEndOffset())
            );

            // 5. Deeply nested explicit containers + explicit scalar leaves
            Value deepSlot = spineSlots.get(4);
            assertEquals(List.of(":JsonValue #6 (-> :JsonObject)"), spineInlays.get(deepSlot.getTextRange().getEndOffset()));
            Value deepMixed = findMappedValueForKey(deepSlot, "\"mixed\"");
            assertEquals(List.of(":JsonValue #7 (-> :JsonArray)"), spineInlays.get(deepMixed.getTextRange().getEndOffset()));
            List<Value> deepMixedElems = unwrapInnerContainerElements(deepMixed);
            assertEquals(List.of(":JsonValue #5 (-> :JsonString -> :String)"), spineInlays.get(deepMixedElems.get(0).getTextRange().getEndOffset()));
            assertEquals(List.of(":JsonValue #3 (-> :JsonInt -> :Int)"), spineInlays.get(deepMixedElems.get(1).getTextRange().getEndOffset()));
            Value deepMeta = findMappedValueForKey(deepSlot, "\"metadata\"");
            assertEquals(List.of(":JsonValue #6 (-> :JsonObject)"), spineInlays.get(deepMeta.getTextRange().getEndOffset()));
            Value deepEpoch = findMappedValueForKey(deepMeta, "\"epoch_ms\"");
            assertEquals(List.of(":JsonValue #3 (-> :JsonInt -> :Int)"), spineInlays.get(deepEpoch.getTextRange().getEndOffset()));

            // Click inner [#6] on Slot 2 (#Some {["s2" "v2"]}) -> materializes #Some #6 {["s2" "v2"]}!
            assertTrue(StvnInlayHintsCollector.materializeInferredSumStep(spineSlots.get(1), 1));
            assertTrue(spinesFile.getText().contains("#Some #6 {[\"s2\" \"v2\"]}"));
            assertZeroHighlightErrors(spinesFile);
        } finally {
            StvnTypeInlayHintsProvider.setShowFullFqniEnabled(false);
        }
    }

    public void testAstralUtf16MultilineClickMaterializationPw006AndRemoveRedundantTagRoundTrip() {
        myFixture.enableInspections(new StvnVariantStyleInspection());
        StvnProjectSettings projSettings = StvnProjectSettings.getInstance(getProject());
        projSettings.getState().enableRedundantTagInspection = true;
        projSettings.getState().preferImpliedSumTypes = true;

        myFixture.addFileToProject("astral/rfc8259_json.json_schema.stvn_d", RFC8259_JSON_SCHEMA);
        String astralSource = """
            // astral_json.json.stvn_i — 🔬🚀 supplementary plane header
            {
              :meta {
                #name "astral_json"
                #domain "json"
                #kind #BODY_INCLUDE
              }
              :defs {
                :include [ "rfc8259_json.json_schema.stvn_d" ]
                :use [ :org/ietf/rfc8259/json { #strip } ]
              }
              :type :JsonValue
              :body {
                ["emoji_banner" "🔬🚀👨‍💻"]
                [
                  "metadata"
                  {
                    ["epoch_ms" 1773579600000]
                    ["rating" 4.95]
                  }
                ]
              }
            }
            """;
        PsiFile file = myFixture.addFileToProject("astral/astral_json.json.stvn_i", astralSource);
        myFixture.configureFromExistingVirtualFile(file.getVirtualFile());
        assertZeroHighlightErrors(file);

        Value metadataVal = findMappedValueForKey(requireBodyValue(file), "\"metadata\"");
        assertTrue(StvnInlayHintsCollector.materializeInferredSumStep(metadataVal, 0));

        String afterMaterialize = myFixture.getEditor().getDocument().getText();
        assertTrue(
            "Astral UTF-16 click must insert '#6 ' cleanly before multi-line '{':\n" + afterMaterialize,
            afterMaterialize.contains("      #6 {\n        [\"epoch_ms\" 1773579600000]")
        );

        Map<Integer, List<String>> inlaysAfterClick = collectInlaysByOffset(file);
        Value explicitMetadata = findMappedValueForKey(requireBodyValue(file), "\"metadata\"");
        assertEquals(
            List.of(":JsonValue #6 (-> :JsonObject)"),
            inlaysAfterClick.get(explicitMetadata.getTextRange().getEndOffset())
        );
        assertEquals(
            List.of(":JsonValue [#3] (-> :JsonInt -> :Int)"),
            inlaysAfterClick.get(findMappedValueForKey(explicitMetadata, "\"epoch_ms\"").getTextRange().getEndOffset())
        );

        // Verify PW006 pins strictly to the redundant '#6' token
        List<HighlightInfo> pw006 = myFixture.doHighlighting().stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.WARNING
                && "Redundant variant tag [stvn-plugin:PW006-WARN_REDUNDANT_VARIANT_TAG]".equals(h.getDescription()))
            .toList();
        assertEquals("Expected exact 1 PW006 warning on materialized #6", 1, pw006.size());
        assertEquals(
            "#6",
            afterMaterialize.substring(pw006.getFirst().getStartOffset(), pw006.getFirst().getEndOffset())
        );

        // Alt+Enter -> Remove redundant tag restores the exact implicit buffer byte-for-byte
        myFixture.getEditor().getCaretModel().moveToOffset(pw006.getFirst().getStartOffset() + 1);
        IntentionAction stripFix = myFixture.findSingleIntention("Remove redundant tag");
        myFixture.launchAction(stripFix);
        PsiDocumentManager.getInstance(getProject()).commitAllDocuments();

        assertEquals(astralSource, myFixture.getEditor().getDocument().getText());
        Map<Integer, List<String>> roundTrippedInlays = collectInlaysByOffset(file);
        Value restoredMetadata = findMappedValueForKey(requireBodyValue(file), "\"metadata\"");
        assertEquals(
            List.of(":JsonValue [#6] (-> :JsonObject)"),
            roundTrippedInlays.get(restoredMetadata.getTextRange().getEndOffset())
        );
        assertEquals(
            List.of(":JsonValue [#3] (-> :JsonInt -> :Int)"),
            roundTrippedInlays.get(findMappedValueForKey(restoredMetadata, "\"epoch_ms\"").getTextRange().getEndOffset())
        );
    }

    public void testInvalidBranchOverflowTrap8ScalarOptionTupleScalarBranchMismatchAndConstBarrierSafety() {
        try {
            myFixture.addFileToProject("guards/rfc8259_json.json_schema.stvn_d", RFC8259_JSON_SCHEMA);

            // 1. Guard 2: #99 {...} overflow, #1 {...} / #Some #1 {...} scalar-branch mismatch, and Trap 8 #Some (42)
            String invalidWrappers = """
                {
                  :meta {
                    #name "invalid_wrappers"
                    #domain "guards"
                    #kind #BODY_INCLUDE
                  }
                  :defs {
                    :include [ "rfc8259_json.json_schema.stvn_d" ]
                    :use [ :org/ietf/rfc8259/json { #strip } ]
                    :OptionalCount :Option(:Int)
                    :OptJson       :Option(:JsonValue)
                  }
                  :type :Tuple(:JsonValue :JsonValue :OptJson :OptionalCount :Int)
                  :body (
                    #99 {["bad_overflow" 1]}
                    #1 {["bad_null_branch" 2]}
                    #Some #1 {["bad_nested_branch" 3]}
                    #Some (42)
                    777
                  )
                }
                """;
            PsiFile invalidFile = myFixture.addFileToProject("guards/invalid_wrappers.guards.stvn_i", invalidWrappers);
            myFixture.configureFromExistingVirtualFile(invalidFile.getVirtualFile());
            Map<Integer, List<String>> invalidInlays = collectInlaysByOffset(invalidFile);

            List<Value> badSlots = unwrapOuterTupleSlots(requireBodyValue(invalidFile));
            assertEquals(5, badSlots.size());
            for (int i = 0; i < 4; i++) {
                int start = badSlots.get(i).getTextRange().getStartOffset();
                int end = badSlots.get(i).getTextRange().getEndOffset();
                for (int offset : invalidInlays.keySet()) {
                    assertFalse(
                        "Invalid wrapper slot " + i + " must emit 0 outer or interior inlays, found "
                            + invalidInlays.get(offset) + " at offset " + offset,
                        offset >= start && offset <= end
                    );
                }
            }
            // Healthy sibling slot 4 (777) continues rendering its :Int inlay
            assertEquals(List.of(":Int"), invalidInlays.get(badSlots.get(4).getTextRange().getEndOffset()));

            // Verify Trap 8 hover on inner 42 inside #Some (42) still renders 'In Violation'
            int offset42 = invalidFile.getText().indexOf("42");
            PsiElement leaf42 = invalidFile.findElementAt(offset42);
            assertNotNull(leaf42);
            StvnDocumentationProvider docProvider = new StvnDocumentationProvider();
            PsiElement customTarget = docProvider.getCustomDocumentationElement(
                myFixture.getEditor(),
                invalidFile,
                leaf42,
                offset42
            );
            assertNotNull(customTarget);
            String hoverHtml = docProvider.generateDoc(customTarget, leaf42);
            assertNotNull(hoverHtml);
            assertTrue("Trap 8 inner scalar hover must retain In Violation status:\n" + hoverHtml,
                hoverHtml.contains("In Violation"));

            // 2. #CONST sum-spine barrier safety across both Short Lexical and Full FQNI modes
            String constBarrierSrc = """
                {
                  :meta {
                    #name "const_barrier_modes"
                    #domain "guards"
                    #kind #BODY
                  }
                  :defs {
                    :package :astro/burn {
                      :BurnDurationMs       { #unsigned #size 16 } :Int
                      :NestedHopperEnvelope :Option(:Either(:String :BurnDurationMs))
                      #INIT_HOPPER          :NestedHopperEnvelope 450
                    }
                    :use [ :astro/burn { #strip } ]
                    :OuterDispatch :Option(:NestedHopperEnvelope)
                  }
                  :type :Tuple(:OuterDispatch :Option(:NestedHopperEnvelope))
                  :body (
                    #INIT_HOPPER
                    #INIT_HOPPER
                  )
                }
                """;
            PsiFile constFile = myFixture.configureByText("const_barrier_modes.guards.stvn", constBarrierSrc);
            assertZeroHighlightErrors(constFile);
            List<Value> constSlots = unwrapOuterTupleSlots(requireBodyValue(constFile));

            // Short Lexical mode (showFullFqni = false)
            StvnTypeInlayHintsProvider.setShowFullFqniEnabled(false);
            Map<Integer, List<String>> shortConstInlays = collectInlaysByOffset(constFile);
            String shortNominalBadge = shortConstInlays.get(constSlots.get(0).getTextRange().getEndOffset()).getFirst();
            String shortAnonBadge = shortConstInlays.get(constSlots.get(1).getTextRange().getEndOffset()).getFirst();
            assertEquals(":OuterDispatch [#Some] (-> :NestedHopperEnvelope [#Some] [#Right] (-> :BurnDurationMs -> :Int))", shortNominalBadge);
            assertEquals(":Option( :NestedHopperEnvelope ) [#Some] [#Some] [#Right]", shortAnonBadge);
            assertEquals(1, StvnInlayHintsCollector.extractBoundMaterializableTagSegments(constSlots.get(0), shortNominalBadge).size());
            assertEquals(1, StvnInlayHintsCollector.extractBoundMaterializableTagSegments(constSlots.get(1), shortAnonBadge).size());

            // Full FQNI mode (showFullFqni = true)
            StvnTypeInlayHintsProvider.setShowFullFqniEnabled(true);
            Map<Integer, List<String>> fullConstInlays = collectInlaysByOffset(constFile);
            String fullNominalBadge = fullConstInlays.get(constSlots.get(0).getTextRange().getEndOffset()).getFirst();
            String fullAnonBadge = fullConstInlays.get(constSlots.get(1).getTextRange().getEndOffset()).getFirst();
            assertEquals(
                ":OuterDispatch [#Some] (-> :astro/burn/NestedHopperEnvelope [#Some] [#Right] (-> :astro/burn/BurnDurationMs -> :Int))",
                fullNominalBadge
            );
            assertEquals(":Option( :astro/burn/NestedHopperEnvelope ) [#Some] [#Some] [#Right]", fullAnonBadge);
            assertEquals(1, StvnInlayHintsCollector.extractBoundMaterializableTagSegments(constSlots.get(0), fullNominalBadge).size());
            assertEquals(1, StvnInlayHintsCollector.extractBoundMaterializableTagSegments(constSlots.get(1), fullAnonBadge).size());
        } finally {
            StvnTypeInlayHintsProvider.setShowFullFqniEnabled(false);
        }
    }

    public void testGuard3LexicalScopeAccuracyStripIdentitySamePackageUseMapAliasCollisionAndSettingsUi() {
        try {
            // 1. Transitive unimported package (:pkg/origin) vs #strip (:pkg/bridge) vs identity UseMapAlias
            // vs renamed UseMapAlias vs unimported local :package (:pkg/local_enclave)
            String upstreamOrigin = """
                {
                  :meta {
                    #name "origin_defs"
                    #domain "lex"
                    #kind #DEFS
                  }
                  :defs {
                    :package :pkg/origin {
                      :TransitiveToken :String
                      :IdentityMetric  :Int
                      :RawSensorReading :Int
                    }
                  }
                }
                """;
            String midBridge = """
                {
                  :meta {
                    #name "bridge_defs"
                    #domain "lex"
                    #kind #DEFS_INCLUDE
                  }
                  :defs {
                    :include [ "origin_defs.lex.stvn_d" ]
                    :package :pkg/bridge {
                      :use [ :pkg/origin { #strip } ]
                      :BridgePair :Tuple(:TransitiveToken :Int)
                    }
                  }
                }
                """;
            String consumer = """
                {
                  :meta {
                    #name "scope_consumer"
                    #domain "lex"
                    #kind #BODY_INCLUDE
                  }
                  :defs {
                    :include [
                      "origin_defs.lex.stvn_d"
                      "bridge_defs.lex.stvn_di"
                    ]
                    :package :pkg/local_enclave {
                      :EnclaveCounter :Int
                      #ENCLAVE_SAMPLE :EnclaveCounter 12
                    }
                    :use [
                      :pkg/bridge { #strip }
                      :pkg/origin {
                        :IdentityMetric   :IdentityMetric
                        :RawSensorReading :AliasedReading
                      }
                    ]
                  }
                  :type :Tuple(
                    :BridgePair
                    :IdentityMetric
                    :AliasedReading
                    :pkg/local_enclave/EnclaveCounter
                  )
                  :body (
                    ("tok_01" 7)
                    42
                    99
                    12
                  )
                }
                """;
            myFixture.addFileToProject("lex/origin_defs.lex.stvn_d", upstreamOrigin);
            myFixture.addFileToProject("lex/bridge_defs.lex.stvn_di", midBridge);
            PsiFile consumerFile = myFixture.addFileToProject("lex/scope_consumer.lex.stvn_i", consumer);
            myFixture.configureFromExistingVirtualFile(consumerFile.getVirtualFile());
            assertZeroHighlightErrors(consumerFile);

            // Guard 3a: Same-:package co-location inside :package :pkg/local_enclave shortens to :EnclaveCounter,
            // while at root :body (where :pkg/local_enclave is NOT imported via :use) it MUST NOT shorten!
            PackageEnclosure localPkg = PsiTreeUtil.findChildOfType(consumerFile, PackageEnclosure.class);
            assertNotNull(localPkg);
            PsiElement insidePkgSite = localPkg.getPackageElementList().get(1);
            assertTrue(
                "Same-:package co-location inside :package :pkg/local_enclave must permit shortening",
                StvnTypeResolver.canShortenNominalFqniAtScope(insidePkgSite, ":pkg/local_enclave/EnclaveCounter")
            );

            List<Value> bodySlots = unwrapOuterTupleSlots(requireBodyValue(consumerFile));
            assertEquals(4, bodySlots.size());
            assertFalse(
                "Unimported :package :pkg/local_enclave must NOT shorten at root :body",
                StvnTypeResolver.canShortenNominalFqniAtScope(bodySlots.get(3), ":pkg/local_enclave/EnclaveCounter")
            );

            Map<Integer, List<String>> shortConsumerInlays = collectInlaysByOffset(consumerFile);
            // Slot 0: :BridgePair is #strip-imported -> :BridgePair; inner field 0 :pkg/origin/TransitiveToken is NOT imported in consumer -> full FQNI!
            assertEquals(List.of(":BridgePair"), shortConsumerInlays.get(bodySlots.get(0).getTextRange().getEndOffset()));
            List<Value> bridgeFields = unwrapInnerContainerElements(bodySlots.get(0));
            assertEquals(
                "Transitive unimported :pkg/origin/TransitiveToken must fall back to full FQNI",
                List.of(":pkg/origin/TransitiveToken (-> :String)"),
                shortConsumerInlays.get(bridgeFields.get(0).getTextRange().getEndOffset())
            );
            // Slot 1: Identity UseMapAlias {:IdentityMetric :IdentityMetric} shortens to :IdentityMetric (-> :Int)
            assertEquals(
                List.of(":IdentityMetric (-> :Int)"),
                shortConsumerInlays.get(bodySlots.get(1).getTextRange().getEndOffset())
            );
            // Slot 2: Renamed UseMapAlias {:RawSensorReading :AliasedReading} preserves two-hop chain (Stage 10 v14-s10-5)
            String renamedTwoHop = ":AliasedReading (-> :pkg/origin/RawSensorReading -> :Int)";
            assertEquals(List.of(renamedTwoHop), shortConsumerInlays.get(bodySlots.get(2).getTextRange().getEndOffset()));
            List<StvnInlayHintsCollector.ClickableTypeSegment> aliasLinks =
                StvnInlayHintsCollector.extractBoundClickableTypeSegments(bodySlots.get(2), renamedTwoHop);
            assertEquals(2, aliasLinks.size());
            assertTrue(aliasLinks.get(0).targetElement().getParent() instanceof UseMapAlias);
            assertNotNull(PsiTreeUtil.getParentOfType(aliasLinks.get(1).targetElement(), TypeDefinition.class, false));
            // Slot 3: Explicit :pkg/local_enclave/EnclaveCounter without :use falls back to full FQNI
            assertEquals(
                List.of(":pkg/local_enclave/EnclaveCounter (-> :Int)"),
                shortConsumerInlays.get(bodySlots.get(3).getTextRange().getEndOffset())
            );

            // Verify AliasExpansionMode interaction (FIRST_HOP & SYMBOL_ONLY honor showFullFqni)
            StvnProjectSettings projSettings = StvnProjectSettings.getInstance(getProject());
            projSettings.getState().aliasExpansionMode = AliasExpansionMode.SYMBOL_ONLY;
            assertEquals(
                List.of(":IdentityMetric"),
                collectInlaysByOffset(consumerFile).get(bodySlots.get(1).getTextRange().getEndOffset())
            );
            StvnTypeInlayHintsProvider.setShowFullFqniEnabled(true);
            assertEquals(
                List.of(":pkg/origin/IdentityMetric"),
                collectInlaysByOffset(consumerFile).get(bodySlots.get(1).getTextRange().getEndOffset())
            );
            projSettings.getState().aliasExpansionMode = AliasExpansionMode.FULL;
            StvnTypeInlayHintsProvider.setShowFullFqniEnabled(false);

            // Guard 3a-bis: Explicit { :JsonValue :JsonValue } identity-alias shortening in :body
            myFixture.addFileToProject("lex_json/rfc8259_json.json_schema.stvn_d", RFC8259_JSON_SCHEMA);
            String jsonIdentityConsumer = """
                {
                  :meta {
                    #name "json_identity_alias"
                    #domain "lex"
                    #kind #BODY_INCLUDE
                  }
                  :defs {
                    :include [ "rfc8259_json.json_schema.stvn_d" ]
                    :use [
                      :org/ietf/rfc8259/json {
                        :JsonValue  :JsonValue
                        :JsonString :JsonString
                        :JsonObject :JsonObject
                      }
                    ]
                  }
                  :type :JsonValue
                  :body #6 {
                    ["format" "STVN"]
                  }
                }
                """;
            PsiFile jsonIdentityFile = myFixture.addFileToProject(
                "lex_json/json_identity_alias.lex.stvn_i",
                jsonIdentityConsumer
            );
            myFixture.configureFromExistingVirtualFile(jsonIdentityFile.getVirtualFile());
            assertZeroHighlightErrors(jsonIdentityFile);
            Map<Integer, List<String>> jsonIdentityInlays = collectInlaysByOffset(jsonIdentityFile);
            Value jsonIdentityBody = requireBodyValue(jsonIdentityFile);
            assertEquals(
                List.of(":JsonValue #6 (-> :JsonObject)"),
                jsonIdentityInlays.get(jsonIdentityBody.getTextRange().getEndOffset())
            );
            assertEquals(
                List.of(":JsonValue [#5] (-> :JsonString -> :String)"),
                jsonIdentityInlays.get(findMappedValueForKey(jsonIdentityBody, "\"format\"").getTextRange().getEndOffset())
            );

            // 2. Guard 3b: E006 colliding #strip imports must fall back to full canonical FQNIs
            String e006CollisionSrc = """
                {
                  :meta {
                    #name "e006_collision_fallback"
                    #domain "lex"
                    #kind #BODY
                  }
                  :defs {
                    :package :pkg/alpha {
                      :SharedCode :Int
                    }
                    :package :pkg/beta {
                      :SharedCode :String
                    }
                    :use [
                      :pkg/alpha { #strip }
                      :pkg/beta  { #strip }
                    ]
                  }
                  :type :Tuple(:pkg/alpha/SharedCode :pkg/beta/SharedCode)
                  :body (10 "ten")
                }
                """;
            PsiFile collisionFile = myFixture.configureByText("e006_collision_fallback.lex.stvn", e006CollisionSrc);
            List<Value> collisionSlots = unwrapOuterTupleSlots(requireBodyValue(collisionFile));
            assertFalse(StvnTypeResolver.canShortenNominalFqniAtScope(collisionSlots.get(0), ":pkg/alpha/SharedCode"));
            assertFalse(StvnTypeResolver.canShortenNominalFqniAtScope(collisionSlots.get(1), ":pkg/beta/SharedCode"));
            Map<Integer, List<String>> collisionInlays = collectInlaysByOffset(collisionFile);
            assertEquals(List.of(":pkg/alpha/SharedCode (-> :Int)"), collisionInlays.get(collisionSlots.get(0).getTextRange().getEndOffset()));
            assertEquals(List.of(":pkg/beta/SharedCode (-> :String)"), collisionInlays.get(collisionSlots.get(1).getTextRange().getEndOffset()));

            // 3. Guard 1 & Settings UI: ImmediateConfigurable + StvnConfigurable synchronization
            StvnTypeInlayHintsProvider provider = new StvnTypeInlayHintsProvider();
            StvnTypeInlayHintsProvider.Settings workingSettings = provider.createSettings();
            assertFalse("Default showFullFqni must be false", workingSettings.showFullFqni);
            ImmediateConfigurable immConfig = provider.createConfigurable(workingSettings);
            AtomicInteger changeCount = new AtomicInteger();
            JComponent immPanel = immConfig.createComponent(changeCount::incrementAndGet);
            JCheckBox immCheckBox = findCheckBoxByText(immPanel, StvnBundle.message("stvn.inlay.settings.show.full.fqni"));
            assertNotNull("ImmediateConfigurable must expose Full-FQNI checkbox", immCheckBox);
            assertEquals(StvnBundle.message("stvn.inlay.settings.show.full.fqni.tooltip"), immCheckBox.getToolTipText());
            assertFalse(immCheckBox.isSelected());
            immCheckBox.doClick();
            assertTrue(workingSettings.showFullFqni);
            assertEquals(1, changeCount.get());
            workingSettings.showFullFqni = false;
            immConfig.reset();
            assertFalse(immCheckBox.isSelected());

            StvnConfigurable mainConfigurable = new StvnConfigurable(getProject());
            JComponent mainPanel = mainConfigurable.createComponent();
            assertNotNull(mainPanel);
            try {
                JCheckBox mainCheckBox = findCheckBoxByText(mainPanel, StvnBundle.message("stvn.inlay.settings.show.full.fqni"));
                assertNotNull("StvnConfigurable must expose synchronized Full-FQNI checkbox", mainCheckBox);
                assertFalse(mainCheckBox.isSelected());
                assertFalse(mainConfigurable.isModified());
                mainCheckBox.setSelected(true);
                assertTrue(mainConfigurable.isModified());
                mainConfigurable.apply();
                assertTrue(StvnTypeInlayHintsProvider.isShowFullFqniEnabled());
                assertFalse(mainConfigurable.isModified());
                StvnTypeInlayHintsProvider.setShowFullFqniEnabled(false);
                mainConfigurable.reset();
                assertFalse(mainCheckBox.isSelected());
            } finally {
                mainConfigurable.disposeUIResources();
            }
        } finally {
            StvnTypeInlayHintsProvider.setShowFullFqniEnabled(false);
        }
    }

    private void assertAllPost6InteriorInlaysShort(PsiFile payloadFile, Map<Integer, List<String>> inlaysByOffset) {
        Value rootBody = requireBodyValue(payloadFile);
        MapLiteral outerMap = unwrapMapLiteral(rootBody);
        assertEquals(6, outerMap.getMapEntryList().size());

        for (MapEntry entry : outerMap.getMapEntryList()) {
            List<Value> kv = entry.getValueList();
            assertEquals(2, kv.size());
            assertEquals(
                "Map key '" + kv.get(0).getText() + "' must render short :JsonString (-> :String)",
                List.of(":JsonString (-> :String)"),
                inlaysByOffset.get(kv.get(0).getTextRange().getEndOffset())
            );
        }

        assertEquals(
            List.of(":JsonValue [#5] (-> :JsonString -> :String)"),
            inlaysByOffset.get(findMappedValueForKey(rootBody, "\"format\"").getTextRange().getEndOffset())
        );
        assertEquals(
            List.of(":JsonValue [#5] (-> :JsonString -> :String)"),
            inlaysByOffset.get(findMappedValueForKey(rootBody, "\"version\"").getTextRange().getEndOffset())
        );
        assertEquals(
            List.of(":JsonValue [#2] (-> :JsonBoolean -> :Boolean)"),
            inlaysByOffset.get(findMappedValueForKey(rootBody, "\"typed\"").getTextRange().getEndOffset())
        );
        assertEquals(
            List.of(":JsonValue [#1] (-> :JsonNull -> :Enum)"),
            inlaysByOffset.get(findMappedValueForKey(rootBody, "\"legacy\"").getTextRange().getEndOffset())
        );

        Value mixedVal = findMappedValueForKey(rootBody, "\"mixed\"");
        List<Value> mixedElems = unwrapInnerContainerElements(mixedVal);
        assertEquals(4, mixedElems.size());
        assertEquals(List.of(":JsonValue [#5] (-> :JsonString -> :String)"), inlaysByOffset.get(mixedElems.get(0).getTextRange().getEndOffset()));
        assertEquals(List.of(":JsonValue [#3] (-> :JsonInt -> :Int)"), inlaysByOffset.get(mixedElems.get(1).getTextRange().getEndOffset()));
        assertEquals(List.of(":JsonValue [#4] (-> :JsonFloat -> :Float)"), inlaysByOffset.get(mixedElems.get(2).getTextRange().getEndOffset()));
        assertEquals(List.of(":JsonValue [#2] (-> :JsonBoolean -> :Boolean)"), inlaysByOffset.get(mixedElems.get(3).getTextRange().getEndOffset()));

        Value metadataVal = findMappedValueForKey(rootBody, "\"metadata\"");
        MapLiteral innerMap = unwrapMapLiteral(metadataVal);
        assertEquals(2, innerMap.getMapEntryList().size());
        for (MapEntry entry : innerMap.getMapEntryList()) {
            assertEquals(
                List.of(":JsonString (-> :String)"),
                inlaysByOffset.get(entry.getValueList().get(0).getTextRange().getEndOffset())
            );
        }
        assertEquals(
            List.of(":JsonValue [#3] (-> :JsonInt -> :Int)"),
            inlaysByOffset.get(findMappedValueForKey(metadataVal, "\"epoch_ms\"").getTextRange().getEndOffset())
        );
        assertEquals(
            List.of(":JsonValue [#4] (-> :JsonFloat -> :Float)"),
            inlaysByOffset.get(findMappedValueForKey(metadataVal, "\"rating\"").getTextRange().getEndOffset())
        );
    }

    private void assertSamePsiTargetsAcrossModes(
        List<StvnInlayHintsCollector.ClickableTypeSegment> shortLinks,
        List<StvnInlayHintsCollector.ClickableTypeSegment> fullLinks,
        PsiFile expectedSchemaFile
    ) {
        assertEquals(shortLinks.size(), fullLinks.size());
        assertFalse(shortLinks.isEmpty());
        PsiManager psiManager = PsiManager.getInstance(getProject());
        for (int i = 0; i < shortLinks.size(); i++) {
            PsiElement shortTarget = shortLinks.get(i).targetElement();
            PsiElement fullTarget = fullLinks.get(i).targetElement();
            assertEquals(expectedSchemaFile.getName(), shortTarget.getContainingFile().getName());
            assertTrue(
                "Short token '" + shortLinks.get(i).tokenText() + "' and full token '"
                    + fullLinks.get(i).tokenText() + "' must resolve to identical PsiElement declaration",
                psiManager.areElementsEquivalent(shortTarget, fullTarget)
            );
        }
    }

    private void assertZeroHighlightErrors(PsiFile file) {
        List<HighlightInfo> errors = myFixture.doHighlighting().stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
            .toList();
        assertTrue("Expected 0 highlight errors in " + file.getName() + ", found: " + errors, errors.isEmpty());
    }

    private Map<Integer, List<String>> collectInlaysByOffset(PsiFile file) {
        Map<Integer, List<String>> byOffset = new LinkedHashMap<>();
        StvnInlayHintsCollector collector = new StvnInlayHintsCollector(myFixture.getEditor());
        collector.collect(file, myFixture.getEditor(), createRecordingSink(byOffset));
        return byOffset;
    }

    private Map<Integer, List<String>> collectInlaysThroughProvider(PsiFile file) {
        Map<Integer, List<String>> byOffset = new LinkedHashMap<>();
        StvnTypeInlayHintsProvider provider = new StvnTypeInlayHintsProvider();
        StvnTypeInlayHintsProvider.Settings liveSettings =
            new StvnTypeInlayHintsProvider.Settings(StvnTypeInlayHintsProvider.isShowFullFqniEnabled());
        InlayHintsSink sink = createRecordingSink(byOffset);
        var collector = provider.getCollectorFor(file, myFixture.getEditor(), liveSettings, sink);
        assertNotNull(collector);
        collector.collect(file, myFixture.getEditor(), sink);
        return byOffset;
    }

    private static InlayHintsSink createRecordingSink(Map<Integer, List<String>> byOffset) {
        return new InlayHintsSink() {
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
        };
    }

    private static Value requireBodyValue(PsiFile file) {
        BodyEntry body = PsiTreeUtil.findChildOfType(file, BodyEntry.class);
        assertNotNull(body);
        Value val = body.getValue();
        assertNotNull(val);
        return val;
    }

    private static Value unwrapExplicitValue(Value start) {
        Value curr = start;
        while (true) {
            if (curr.getExplicitOptionValue() != null && curr.getExplicitOptionValue().getValue() != null) {
                curr = curr.getExplicitOptionValue().getValue();
            } else if (curr.getExplicitEitherValue() != null && curr.getExplicitEitherValue().getValue() != null) {
                curr = curr.getExplicitEitherValue().getValue();
            } else if (curr.getExplicitUnionValue() != null && curr.getExplicitUnionValue().getValue() != null) {
                curr = curr.getExplicitUnionValue().getValue();
            } else {
                return curr;
            }
        }
    }

    private static MapLiteral unwrapMapLiteral(Value candidate) {
        Value unwrapped = unwrapExplicitValue(candidate);
        assertNotNull(unwrapped.getCollectionValue());
        MapLiteral map = unwrapped.getCollectionValue().getMapLiteral();
        assertNotNull(map);
        return map;
    }

    private static Value findMappedValueForKey(Value mapOwner, String quotedKeyLiteral) {
        MapLiteral map = unwrapMapLiteral(mapOwner);
        for (MapEntry entry : map.getMapEntryList()) {
            List<Value> kv = entry.getValueList();
            if (kv.size() == 2 && quotedKeyLiteral.equals(kv.get(0).getText().trim())) {
                return kv.get(1);
            }
        }
        throw new AssertionError("Missing map key " + quotedKeyLiteral + " in " + map.getText());
    }

    private static List<Value> unwrapOuterTupleSlots(Value tupleOwner) {
        Value unwrapped = unwrapExplicitValue(tupleOwner);
        assertNotNull(unwrapped.getCollectionValue());
        TupleLiteral tuple = unwrapped.getCollectionValue().getTupleLiteral();
        assertNotNull(tuple);
        return tuple.getValueList();
    }

    private static List<Value> unwrapInnerContainerElements(Value containerOwner) {
        Value unwrapped = unwrapExplicitValue(containerOwner);
        assertNotNull(unwrapped.getCollectionValue());
        TupleLiteral tuple = unwrapped.getCollectionValue().getTupleLiteral();
        if (tuple != null) {
            return tuple.getValueList();
        }
        ListLiteral list = unwrapped.getCollectionValue().getListLiteral();
        assertNotNull(list);
        return list.getValueList();
    }

    private static @Nullable JCheckBox findCheckBoxByText(Component root, String expectedText) {
        if (root instanceof JCheckBox cb && expectedText.equals(cb.getText())) {
            return cb;
        }
        if (root instanceof Container container) {
            for (Component child : container.getComponents()) {
                JCheckBox found = findCheckBoxByText(child, expectedText);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }
}
