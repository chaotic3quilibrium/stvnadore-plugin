package org.stvnadore.plugin.prelude;

import com.intellij.codeInsight.completion.CompletionType;
import com.intellij.codeInsight.daemon.impl.HighlightInfo;
import com.intellij.codeInsight.hints.BlockConstraints;
import com.intellij.codeInsight.hints.HorizontalConstraints;
import com.intellij.codeInsight.hints.InlayHintsSink;
import com.intellij.codeInsight.hints.presentation.InlayPresentation;
import com.intellij.codeInsight.hints.presentation.RootInlayPresentation;
import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.codeInsight.lookup.LookupElement;
import com.intellij.codeInsight.lookup.LookupElementPresentation;
import com.intellij.codeInspection.LocalInspectionEP;
import com.intellij.codeInspection.LocalInspectionTool;
import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import org.jetbrains.annotations.NotNull;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.stvnadore.core.StvnCompiler;
import org.stvnadore.core.StvnParserConfig;
import org.stvnadore.core.StvnSourceOffsets;
import org.stvnadore.core.StvnVocabulary;
import org.stvnadore.core.ir.StvnValue;
import org.stvnadore.plugin.browser.StvnNamespaceScope;
import org.stvnadore.plugin.browser.StvnNamespaceSymbolCollector;
import org.stvnadore.plugin.browser.StvnNamespaceSymbolEntry;
import org.stvnadore.plugin.documentation.StvnDocumentationProvider;
import org.stvnadore.plugin.hints.StvnInlayHintsCollector;
import org.stvnadore.plugin.hints.StvnTypeInlayHintsProvider;
import org.stvnadore.plugin.navigation.StvnGotoDeclarationHandler;
import org.stvnadore.plugin.reference.StvnTypeReference;
import org.stvnadore.plugin.reference.StvnTypeResolver;
import org.stvnadore.psi.BodyEntry;
import org.stvnadore.psi.EnumDef;
import org.stvnadore.psi.TupleLiteral;
import org.stvnadore.psi.TypeDefinition;
import org.stvnadore.psi.TypeKeyword;
import org.stvnadore.psi.Value;
import org.stvnadore.psi.ValueKeyword;
import org.stvnadore.psi.VariantList;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * End-to-end IntelliJ Platform verification suite for the 4-package Two-Tier IEEE-754 and
 * RFC 8259 JSON Standard Library Prelude alignment ({@code stvnadore-core} 2.0.1).
 */
@NullMarked
public final class StvnIeee754AndJsonPreludePluginAlignmentTest extends BasePlatformTestCase {

    private static final Pattern DIAGNOSTIC_TAG_PATTERN =
        Pattern.compile("\\[(stvn-core|stvn-plugin):([A-Z0-9_-]+)]");

    private final StvnGotoDeclarationHandler gotoHandler = new StvnGotoDeclarationHandler();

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

    public void testFourPackagePreludeCompletionAndDirectUseIsolation() {
        myFixture.configureByText("prelude_pkg_completion.stvn", """
            {
              :meta {
                #name   "prelude_pkg_completion"
                #domain "test"
                #kind   #BODY
              }
              :defs {
                :use [ :<caret> ]
              }
              :type :Int
              :body 1
            }
            """);
        LookupElement[] pkgItems = myFixture.complete(CompletionType.BASIC);
        assertNotNull("Expected :use package completion items", pkgItems);

        Map<String, String> typeTextsByLookup = new LinkedHashMap<>();
        for (LookupElement item : pkgItems) {
            LookupElementPresentation pres = new LookupElementPresentation();
            item.renderElement(pres);
            typeTextsByLookup.put(item.getLookupString(), pres.getTypeText() != null ? pres.getTypeText() : "");
        }

        assertEquals("Standard Library Prelude (17 types, 8 constants)",
            typeTextsByLookup.get(StvnVocabulary.PRELUDE_PACKAGE));
        assertEquals("Standard Library Prelude (4 types)",
            typeTextsByLookup.get(StvnVocabulary.PRELUDE_META_PACKAGE));
        assertEquals("Standard Library Prelude (11 types)",
            typeTextsByLookup.get(StvnVocabulary.PRELUDE_IEEE754_PACKAGE));
        assertEquals("Standard Library Prelude (15 types)",
            typeTextsByLookup.get(StvnVocabulary.PRELUDE_IEEE754_BITS_PACKAGE));

        // Direct-package exported symbol completion on :org/stvnadore/prelude/ieee754 (11 direct types, 0 bits leak)
        myFixture.configureByText("prelude_direct_symbols.stvn", """
            {
              :meta {
                #name   "prelude_direct_symbols"
                #domain "test"
                #kind   #BODY
              }
              :defs {
                :use [ :org/stvnadore/prelude/ieee754 { :<caret> } ]
              }
              :type :Int
              :body 1
            }
            """);
        LookupElement[] symItems = myFixture.complete(CompletionType.BASIC);
        assertNotNull("Expected exported symbol completion items", symItems);
        Set<String> offeredSymbols = Arrays.stream(symItems)
            .map(LookupElement::getLookupString)
            .filter(s -> s.startsWith(":"))
            .collect(Collectors.toSet());
        assertEquals("Expected strictly 11 direct Tier 1 IEEE-754 types", 11, offeredSymbols.size());
        assertTrue(offeredSymbols.contains(":JsonRfc8259Float64"));
        assertTrue(offeredSymbols.contains(":Ieee754Float64"));
        assertFalse("Child sub-package :QuietNan64 must NOT leak into parent :ieee754 completion",
            offeredSymbols.contains(":QuietNan64"));
        assertFalse("Child sub-package :Ieee754BitExact64 must NOT leak into parent :ieee754 completion",
            offeredSymbols.contains(":Ieee754BitExact64"));

        // Multi-segment terminal short-name slicing verification
        assertEquals(":Ieee754Float64",
            StvnTypeReference.toShortPreludeTerminal(StvnVocabulary.PRELUDE_TYPE_IEEE754_FLOAT64));
        assertEquals(":QuietNan64",
            StvnTypeReference.toShortPreludeTerminal(StvnVocabulary.PRELUDE_TYPE_QUIET_NAN64));
        assertEquals(":Ieee754BitExact64",
            StvnTypeReference.toShortPreludeTerminal(StvnVocabulary.PRELUDE_TYPE_IEEE754_BIT_EXACT64));

        // Direct-package :use alias leak guard: :QuietNan64 inside :use [ :org/stvnadore/prelude/ieee754 { :QuietNan64 :Q64 } ] must NOT resolve!
        PsiFile leakProbe = myFixture.configureByText("prelude_alias_leak_guard.stvn", """
            {
              :meta {
                #name   "prelude_alias_leak_guard"
                #domain "test"
                #kind   #BODY
              }
              :defs {
                :use [ :org/stvnadore/prelude/ieee754 { :QuietNan64 :Q64 } ]
              }
              :type :Q64
              :body (#QUIET_NAN #POSITIVE 0)
            }
            """);
        int q64ImportOffset = leakProbe.getText().indexOf(":QuietNan64");
        TypeKeyword remoteKw = PsiTreeUtil.getParentOfType(leakProbe.findElementAt(q64ImportOffset + 1), TypeKeyword.class, false);
        assertNotNull(remoteKw);
        assertNull("UseMapAlias LHS :QuietNan64 under :org/stvnadore/prelude/ieee754 must NOT resolve child bits symbol",
            new StvnTypeReference(remoteKw).resolve());
        List<HighlightInfo> leakErrors = myFixture.doHighlighting().stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
            .toList();
        assertFalse("Expected E030 unresolved import symbol error on child leak attempt", leakErrors.isEmpty());
    }

    public void testUnresolvedPreludeSubPackageAltEnterImportEvenWhenRootPreludeImported() {
        String unimportedSrc = """
            {
              :meta {
                #name   "unresolved_subpkg_import"
                #domain "test"
                #kind   #BODY
              }
              :defs {
                :use [ :org/stvnadore/prelude { #strip } ]
                :LocalPort :Port
              }
              :type :JsonRfc8259Float<caret>64
              :body #NEGATIVE_ZERO
            }
            """;

        // 1. Pass A (0 inspections enabled) offers exact sub-package :use import
        myFixture.configureByText("unresolved_subpkg_import.test.stvn", unimportedSrc);
        myFixture.doHighlighting();
        String expectedJsonImportText =
            "Import ':JsonRfc8259Float64' from :org/stvnadore/prelude/ieee754 via :use (preserves type identity)";
        List<IntentionAction> passAFixes = myFixture.filterAvailableIntentions(expectedJsonImportText);
        assertEquals("Pass A must offer exact :org/stvnadore/prelude/ieee754 :use import", 1, passAFixes.size());

        // 2. Pass B (all 30 inspections enabled) offers exact sub-package :use import and heals buffer to 0 errors
        LocalInspectionTool[] all30 = instantiateAll30StvnInspections();
        myFixture.enableInspections(all30);
        try {
            myFixture.configureByText("unresolved_subpkg_import.test.stvn", unimportedSrc);
            myFixture.doHighlighting();
            List<IntentionAction> passBFixes = myFixture.filterAvailableIntentions(expectedJsonImportText);
            assertEquals("Pass B must offer exact :org/stvnadore/prelude/ieee754 :use import even when root Prelude is imported",
                1, passBFixes.size());
            myFixture.launchAction(passBFixes.get(0));
            PsiDocumentManager.getInstance(getProject()).commitAllDocuments();

            List<HighlightInfo> postErrors = myFixture.doHighlighting().stream()
                .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
                .toList();
            assertTrue("Buffer must have 0 errors after applying sub-package :use import, got: " + postErrors,
                postErrors.isEmpty());
            assertTrue(myFixture.getFile().getText().contains(":org/stvnadore/prelude/ieee754"));
        } finally {
            myFixture.disableInspections(all30);
        }
    }

    public void testIeee754BitExact64AndJsonValueMultiHopInlaysMaterializationCompletionAndGuard3() {
        try {
            // 1. :Ieee754BitExact64 untagged (#QUIET_NAN #POSITIVE 0) inlays + [#3] materialization
            PsiFile nanFile = myFixture.configureByText("bit_exact_nan_inlays.test.stvn", """
                {
                  :meta {
                    #name   "bit_exact_nan_inlays"
                    #domain "test"
                    #kind   #BODY
                  }
                  :defs {
                    :use [ :org/stvnadore/prelude/ieee754/bits { #strip } ]
                  }
                  :type :Ieee754BitExact64
                  :body (#QUIET_NAN #POSITIVE 0)
                }
                """);
            assertTrue(myFixture.doHighlighting().stream().noneMatch(h -> h.getSeverity() == HighlightSeverity.ERROR));

            Value bodyVal = requireBodyValue(nanFile);
            Map<Integer, List<String>> nanInlays = collectInlaysByOffset(nanFile);
            String outerNanBadge = nanInlays.get(bodyVal.getTextRange().getEndOffset()).getFirst();
            assertEquals(":Ieee754BitExact64 [#3] (-> :QuietNan64)", outerNanBadge);
            assertEquals(1, StvnInlayHintsCollector.extractBoundMaterializableTagSegments(bodyVal, outerNanBadge).size());

            List<Value> nanElems = bodyVal.getCollectionValue().getTupleLiteral().getValueList();
            assertEquals(3, nanElems.size());
            assertEquals(":QuietNanTag", nanInlays.get(nanElems.get(0).getTextRange().getEndOffset()).getFirst());
            assertEquals(":Ieee754Sign", nanInlays.get(nanElems.get(1).getTextRange().getEndOffset()).getFirst());
            assertEquals(":QuietNanPayload64", nanInlays.get(nanElems.get(2).getTextRange().getEndOffset()).getFirst());

            // Click [#3] -> materializes "#3 (#QUIET_NAN #POSITIVE 0)" and preserves all 3 interior inlays
            assertTrue(StvnInlayHintsCollector.materializeInferredSumStep(bodyVal, 0));
            PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
            assertTrue(nanFile.getText().contains(":body #3 (#QUIET_NAN #POSITIVE 0)"));

            Value explicitBodyVal = requireBodyValue(nanFile);
            Map<Integer, List<String>> explicitInlays = collectInlaysByOffset(nanFile);
            assertEquals(":Ieee754BitExact64 #3 (-> :QuietNan64)",
                explicitInlays.get(explicitBodyVal.getTextRange().getEndOffset()).getFirst());
            List<Value> explicitElems = explicitBodyVal.getExplicitUnionValue().getValue()
                .getCollectionValue().getTupleLiteral().getValueList();
            assertEquals(":QuietNanTag", explicitInlays.get(explicitElems.get(0).getTextRange().getEndOffset()).getFirst());
            assertEquals(":Ieee754Sign", explicitInlays.get(explicitElems.get(1).getTextRange().getEndOffset()).getFirst());
            assertEquals(":QuietNanPayload64", explicitInlays.get(explicitElems.get(2).getTextRange().getEndOffset()).getFirst());

            // 2. RFC 8259 :JsonValue multi-hop union trajectory + showFullFqni toggle
            PsiFile jsonFile = myFixture.configureByText("rfc8259_json_inlays.test.stvn", """
                {
                  :meta {
                    #name   "rfc8259_json_inlays"
                    #domain "test"
                    #kind   #BODY
                  }
                  :defs {
                    :package :org/ietf/rfc8259/json {
                      :use [ :org/stvnadore/prelude/ieee754 { #strip } ]
                      :JsonNull          :Enum[#NULL]
                      :JsonBoolean       :Boolean
                      :JsonNumberInteger :Int
                      :JsonNumberFloat   :JsonRfc8259Float64
                      :JsonString        :String
                      :JsonArray         :Seq(:JsonValue)
                      :JsonObject        :Map(:JsonString :JsonValue)
                      :JsonValue         :Union(:JsonNull :JsonBoolean :JsonNumberInteger :JsonNumberFloat :JsonString :JsonObject :JsonArray)
                    }
                    :use [ :org/ietf/rfc8259/json { #strip } ]
                  }
                  :type :Tuple(:JsonValue :JsonValue)
                  :body (
                    #NULL
                    #NEGATIVE_ZERO
                  )
                }
                """);
            assertTrue(myFixture.doHighlighting().stream().noneMatch(h -> h.getSeverity() == HighlightSeverity.ERROR));
            List<Value> jsonSlots = requireBodyValue(jsonFile).getCollectionValue().getTupleLiteral().getValueList();

            StvnTypeInlayHintsProvider.setShowFullFqniEnabled(false);
            Map<Integer, List<String>> shortJsonInlays = collectInlaysByOffset(jsonFile);
            assertEquals(":JsonValue [#1] (-> :JsonNull -> :Enum)",
                shortJsonInlays.get(jsonSlots.get(0).getTextRange().getEndOffset()).getFirst());
            String shortNegZeroBadge = shortJsonInlays.get(jsonSlots.get(1).getTextRange().getEndOffset()).getFirst();
            assertEquals(":JsonValue [#4] (-> :JsonNumberFloat [#2] (-> :JsonRfc8259Float64 -> :JsonRfc8259Alt))",
                shortNegZeroBadge);
            assertEquals(2,
                StvnInlayHintsCollector.extractBoundMaterializableTagSegments(jsonSlots.get(1), shortNegZeroBadge).size());

            StvnTypeInlayHintsProvider.setShowFullFqniEnabled(true);
            Map<Integer, List<String>> fullJsonInlays = collectInlaysByOffset(jsonFile);
            assertEquals(
                ":org/ietf/rfc8259/json/JsonValue [#4] (-> :org/ietf/rfc8259/json/JsonNumberFloat [#2] (-> :JsonRfc8259Float64 -> :JsonRfc8259Alt))",
                fullJsonInlays.get(jsonSlots.get(1).getTextRange().getEndOffset()).getFirst()
            );

            // 3. In-flight prefix completion inside untagged (#QUIET_NAN <caret>) on :Ieee754BitExact64
            myFixture.configureByText("nan_prefix_completion.test.stvn", """
                {
                  :meta {
                    #name   "nan_prefix_completion"
                    #domain "test"
                    #kind   #BODY
                  }
                  :defs {
                    :use [ :org/stvnadore/prelude/ieee754/bits { #strip } ]
                  }
                  :type :Ieee754BitExact64
                  :body (#QUIET_NAN #<caret>)
                }
                """);
            LookupElement[] signItems = myFixture.complete(CompletionType.BASIC);
            assertNotNull(signItems);
            Set<String> signVariants = Arrays.stream(signItems).map(LookupElement::getLookupString).collect(Collectors.toSet());
            assertTrue("Expected #POSITIVE in prefix-discriminated NaN tuple completion: " + signVariants,
                signVariants.contains("#POSITIVE"));
            assertTrue("Expected #NEGATIVE in prefix-discriminated NaN tuple completion: " + signVariants,
                signVariants.contains("#NEGATIVE"));

            // 4. Guard 3: Partially invalid discriminator-matched NaN tuple (#SIGNALING_NAN #POSITIVE "bad") recovers Branch #4
            PsiFile guard3File = myFixture.configureByText("guard3_snan_recovery.test.stvn", """
                {
                  :meta {
                    #name   "guard3_snan_recovery"
                    #domain "test"
                    #kind   #BODY
                  }
                  :defs {
                    :use [ :org/stvnadore/prelude/ieee754/bits { #strip } ]
                  }
                  :type :Ieee754BitExact64
                  :body (#SIGNALING_NAN #POSITIVE "bad")
                }
                """);
            Value guard3Body = requireBodyValue(guard3File);
            assertEquals(":Ieee754BitExact64 [#4] (-> :SignalingNan64)", StvnTypeResolver.resolveValueType(guard3Body));
            List<Value> guard3Elems = guard3Body.getCollectionValue().getTupleLiteral().getValueList();
            assertEquals(":SignalingNanTag", StvnTypeResolver.resolveValueType(guard3Elems.get(0)));
            assertEquals(":Ieee754Sign", StvnTypeResolver.resolveValueType(guard3Elems.get(1)));
        } finally {
            StvnTypeInlayHintsProvider.setShowFullFqniEnabled(false);
        }
    }

    public void testHoverCardsAndMultiHopEnumVariantCtrlClickNavigation() {
        PsiFile file = myFixture.configureByText("hover_and_nav_prelude.test.stvn", """
            {
              :meta {
                #name   "hover_and_nav_prelude"
                #domain "test"
                #kind   #BODY
              }
              :defs {
                :use [
                  :org/stvnadore/prelude/ieee754 { #strip }
                  :org/stvnadore/prelude/ieee754/bits { #strip }
                ]
                :BridgeTuple :Tuple(
                  :JsonRfc8259Float64
                  :Ieee754BitExact64
                  :Ieee754NonNanAlt
                  :SignalingNanPayload64
                )
              }
              :type :BridgeTuple
              :body (
                #NEGATIVE_ZERO
                (#QUIET_NAN #POSITIVE 0)
                #NEGATIVE_INFINITY
                1
              )
            }
            """);
        StvnDocumentationProvider docProvider = new StvnDocumentationProvider();

        // 1. Hover on :JsonRfc8259Float64 and :SignalingNanPayload64
        PsiElement jsonTypeLeaf = file.findElementAt(file.getText().indexOf(":JsonRfc8259Float64") + 2);
        PsiElement jsonTypeTarget = resolveGotoTarget(jsonTypeLeaf);
        assertNotNull(jsonTypeTarget);
        String jsonDoc = docProvider.generateDoc(jsonTypeTarget, jsonTypeLeaf);
        assertNotNull(jsonDoc);
        assertTrue(jsonDoc.contains(":org/stvnadore/prelude/ieee754"));
        assertTrue(jsonDoc.contains("#comparable"));

        PsiElement snanPayloadLeaf = file.findElementAt(file.getText().indexOf(":SignalingNanPayload64") + 2);
        PsiElement snanPayloadTarget = resolveGotoTarget(snanPayloadLeaf);
        assertNotNull(snanPayloadTarget);
        String snanPayloadDoc = docProvider.generateDoc(snanPayloadTarget, snanPayloadLeaf);
        assertNotNull(snanPayloadDoc);
        assertTrue(snanPayloadDoc.contains(":org/stvnadore/prelude/ieee754/bits"));
        assertTrue(snanPayloadDoc.contains("#minIncl"));

        // 2. Multi-hop #VARIANT Ctrl+Click navigation: #NEGATIVE_ZERO -> :JsonRfc8259Alt (#filterIncl) -> root :Ieee754Alt
        PsiElement negZeroLeaf = file.findElementAt(file.getText().indexOf("#NEGATIVE_ZERO") + 2);
        PsiElement hop1NegZero = resolveGotoTarget(negZeroLeaf);
        assertNotNull("Hop 1 on #NEGATIVE_ZERO must resolve to :JsonRfc8259Alt #filterIncl list", hop1NegZero);
        assertNotNull(PsiTreeUtil.getParentOfType(hop1NegZero, VariantList.class));
        TypeDefinition hop1JsonAltDef = PsiTreeUtil.getParentOfType(hop1NegZero, TypeDefinition.class);
        assertNotNull(hop1JsonAltDef);
        assertEquals(":JsonRfc8259Alt", hop1JsonAltDef.getTypeKeyword().getText());

        PsiElement hop2NegZero = resolveGotoTarget(hop1NegZero.getFirstChild());
        assertNotNull("Hop 2 from :JsonRfc8259Alt #filterIncl must resolve to root :Ieee754Alt EnumDef", hop2NegZero);
        assertNotNull(PsiTreeUtil.getParentOfType(hop2NegZero, EnumDef.class));
        TypeDefinition hop2RootAltDef = PsiTreeUtil.getParentOfType(hop2NegZero, TypeDefinition.class);
        assertNotNull(hop2RootAltDef);
        assertEquals(":Ieee754Alt", hop2RootAltDef.getTypeKeyword().getText());

        // 3. Multi-hop #QUIET_NAN inside untagged (#QUIET_NAN #POSITIVE 0) -> :QuietNanTag -> :Ieee754NanKind
        PsiElement qnanLeaf = file.findElementAt(file.getText().indexOf("#QUIET_NAN") + 2);
        PsiElement hop1Qnan = resolveGotoTarget(qnanLeaf);
        assertNotNull(hop1Qnan);
        TypeDefinition hop1QnanDef = PsiTreeUtil.getParentOfType(hop1Qnan, TypeDefinition.class);
        assertNotNull(hop1QnanDef);
        assertEquals(":QuietNanTag", hop1QnanDef.getTypeKeyword().getText());

        PsiElement hop2Qnan = resolveGotoTarget(hop1Qnan.getFirstChild());
        assertNotNull(hop2Qnan);
        TypeDefinition hop2QnanRoot = PsiTreeUtil.getParentOfType(hop2Qnan, TypeDefinition.class);
        assertNotNull(hop2QnanRoot);
        assertEquals(":Ieee754NanKind", hop2QnanRoot.getTypeKeyword().getText());

        // 4. Stage 6 #filterExcl boundary halt: #NEGATIVE_INFINITY on :Ieee754NonNanAlt halts at TypeDefinition
        PsiElement negInfLeaf = file.findElementAt(file.getText().indexOf("#NEGATIVE_INFINITY") + 2);
        PsiElement hop1NegInf = resolveGotoTarget(negInfLeaf);
        assertNotNull(hop1NegInf);
        TypeDefinition nonNanDef = hop1NegInf instanceof TypeDefinition td
            ? td
            : PsiTreeUtil.getParentOfType(hop1NegInf, TypeDefinition.class, false);
        assertNotNull(nonNanDef);
        assertEquals(":Ieee754NonNanAlt", nonNanDef.getTypeKeyword().getText());
        assertNull("Must NOT jump onto excluded [#NAN] VariantList",
            PsiTreeUtil.getParentOfType(hop1NegInf, VariantList.class, false));

        // 5. In Violation E012 hover cards on 0 inside (#SIGNALING_NAN #POSITIVE 0) and #NAN inside :JsonRfc8259Float64
        PsiFile invalidHoverFile = myFixture.configureByText("invalid_hover_prelude.test.stvn", """
            {
              :meta {
                #name   "invalid_hover_prelude"
                #domain "test"
                #kind   #BODY
              }
              :defs {
                :use [
                  :org/stvnadore/prelude/ieee754 { #strip }
                  :org/stvnadore/prelude/ieee754/bits { #strip }
                ]
              }
              :type :Tuple(:JsonRfc8259Float64 :Ieee754BitExact64)
              :body (
                #NAN
                (#SIGNALING_NAN #POSITIVE 0)
              )
            }
            """);
        PsiElement nanLeaf = invalidHoverFile.findElementAt(invalidHoverFile.getText().indexOf("#NAN") + 1);
        ValueKeyword nanKw = PsiTreeUtil.getParentOfType(nanLeaf, ValueKeyword.class, false);
        String nanHover = docProvider.generateDoc(nanKw, nanLeaf);
        assertNotNull(nanHover);
        assertTrue("Expected In Violation on #NAN in :JsonRfc8259Float64: " + nanHover, nanHover.contains("In Violation"));

        int zeroPos = invalidHoverFile.getText().indexOf("#POSITIVE 0") + "#POSITIVE ".length();
        PsiElement zeroLeaf = invalidHoverFile.findElementAt(zeroPos);
        Value zeroVal = PsiTreeUtil.getParentOfType(zeroLeaf, Value.class, false);
        String zeroHover = docProvider.generateDoc(zeroVal, zeroLeaf);
        assertNotNull(zeroHover);
        assertTrue("Expected In Violation on 0 in (#SIGNALING_NAN #POSITIVE 0): " + zeroHover,
            zeroHover.contains("In Violation"));
    }

    public void testPassAVsPassB12RowParityPw006RedundantTagAndPayloadQuickFixes() throws Exception {
        String validRel = "syntax/valid/prelude/ieee754_and_json_prelude_bridge.stvn";
        String invalidRel = "syntax/invalid/prelude/ieee754_and_json_prelude_bridge_violations.stvn";

        // 1. Pass A (0 inspections)
        myFixture.configureByFile(validRel);
        List<HighlightInfo> validPassAErrors = myFixture.doHighlighting().stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
            .toList();
        assertTrue("Expected 0 errors on valid bridge fixture in Pass A, got: " + validPassAErrors,
            validPassAErrors.isEmpty());

        List<ContractRow> contractRows = loadContractRows(invalidRel);
        assertEquals(12, contractRows.size());
        myFixture.configureByFile(invalidRel);
        StvnSourceOffsets offsetsA = StvnSourceOffsets.fromSource(myFixture.getFile().getText());
        assertExactErrorContractParity(invalidRel, "Pass A", myFixture.doHighlighting(), contractRows, offsetsA);

        // 2. Pass B (all 30 inspections)
        LocalInspectionTool[] all30 = instantiateAll30StvnInspections();
        myFixture.enableInspections(all30);
        try {
            myFixture.configureByFile(validRel);
            List<HighlightInfo> validPassBHighlights = myFixture.doHighlighting();
            List<HighlightInfo> validPassBErrors = validPassBHighlights.stream()
                .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
                .toList();
            assertTrue("Expected 0 errors on valid bridge fixture in Pass B, got: " + validPassBErrors,
                validPassBErrors.isEmpty());
            List<HighlightInfo> validPassBRedundantTags = validPassBHighlights.stream()
                .filter(h -> h.getDescription() != null && h.getDescription().contains("PW006-WARN_REDUNDANT_VARIANT_TAG"))
                .toList();
            assertTrue("Expected 0 PW006 redundant tag warnings on canonical valid bridge fixture, got: " + validPassBRedundantTags,
                validPassBRedundantTags.isEmpty());

            myFixture.configureByFile(invalidRel);
            StvnSourceOffsets offsetsB = StvnSourceOffsets.fromSource(myFixture.getFile().getText());
            List<HighlightInfo> passBHighlights = myFixture.doHighlighting();
            assertExactErrorContractParity(invalidRel, "Pass B", passBHighlights, contractRows, offsetsB);

            // Verify PW006 redundant variant tag on #3 (#QUIET_NAN #POSITIVE 0) and #4 (#SIGNALING_NAN #POSITIVE 1)
            myFixture.configureByText("redundant_nan_tags.test.stvn", """
                {
                  :meta {
                    #name   "redundant_nan_tags"
                    #domain "test"
                    #kind   #BODY
                  }
                  :defs {
                    :use [ :org/stvnadore/prelude/ieee754/bits { #strip } ]
                  }
                  :type :Tuple(:Ieee754BitExact64 :Ieee754BitExact64)
                  :body (
                    #<caret>3 (#QUIET_NAN #POSITIVE 0)
                    #4 (#SIGNALING_NAN #POSITIVE 1)
                  )
                }
                """);
            List<HighlightInfo> pw006Warnings = myFixture.doHighlighting().stream()
                .filter(h -> h.getDescription() != null && h.getDescription().contains("PW006-WARN_REDUNDANT_VARIANT_TAG"))
                .toList();
            assertEquals("Expected PW006 redundant tag warnings on both #3 and #4 NaN tuples", 2, pw006Warnings.size());
            List<IntentionAction> stripFixes = myFixture.filterAvailableIntentions("Remove redundant");
            assertFalse("Expected StripVariantTagQuickFix on #3 (#QUIET_NAN #POSITIVE 0)", stripFixes.isEmpty());
            myFixture.launchAction(stripFixes.get(0));
            PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
            assertTrue(myFixture.getFile().getText().contains("(#QUIET_NAN #POSITIVE 0)"));
            assertFalse(myFixture.getFile().getText().contains("#3 (#QUIET_NAN #POSITIVE 0)"));

            // Verify Alt+Enter Replace with '#NEGATIVE_ZERO' on #NAN in :JsonRfc8259Float64
            myFixture.configureByText("json_nan_quickfix.test.stvn", """
                {
                  :meta {
                    #name   "json_nan_quickfix"
                    #domain "test"
                    #kind   #BODY
                  }
                  :defs {
                    :use [ :org/stvnadore/prelude/ieee754 { #strip } ]
                  }
                  :type :JsonRfc8259Float64
                  :body #NA<caret>N
                }
                """);
            myFixture.doHighlighting();
            List<IntentionAction> negZeroFixes = myFixture.filterAvailableIntentions("Replace with '#NEGATIVE_ZERO'");
            assertEquals("Expected Replace with '#NEGATIVE_ZERO' quick-fix on #NAN", 1, negZeroFixes.size());
            myFixture.launchAction(negZeroFixes.get(0));
            PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
            assertTrue(myFixture.getFile().getText().contains(":body #NEGATIVE_ZERO"));

            // Verify Alt+Enter '1' clamping on 0 inside untagged (#SIGNALING_NAN #POSITIVE 0) on :Ieee754BitExact64
            myFixture.configureByText("snan_zero_clamp.test.stvn", """
                {
                  :meta {
                    #name   "snan_zero_clamp"
                    #domain "test"
                    #kind   #BODY
                  }
                  :defs {
                    :use [ :org/stvnadore/prelude/ieee754/bits { #strip } ]
                  }
                  :type :Ieee754BitExact64
                  :body (#SIGNALING_NAN #POSITIVE <caret>0)
                }
                """);
            myFixture.doHighlighting();
            List<IntentionAction> clampOneFixes = myFixture.filterAvailableIntentions("Clamp value to minimum bound '1'");
            assertEquals("Expected Clamp value to minimum bound '1' on sNaN payload 0", 1, clampOneFixes.size());
            myFixture.launchAction(clampOneFixes.get(0));
            PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
            assertTrue(myFixture.getFile().getText().contains("(#SIGNALING_NAN #POSITIVE 1)"));
        } finally {
            myFixture.disableInspections(all30);
        }
    }

    public void testNamespaceBrowser55PreludeSymbolsAndStateABodyPruning() {
        List<StvnNamespaceSymbolEntry> preludeSymbols = StvnNamespaceSymbolCollector.collectPreludeSymbols(getProject());
        assertEquals("Expected 55 total Prelude symbols (47 types + 8 constants)", 55, preludeSymbols.size());

        // 1. State A (valid Pure-IR): :body instantiates (#QUIET_NAN #POSITIVE 0) -> prunes :SignalingNan64 subtree
        PsiFile stateAFile = myFixture.configureByText("browser_prune_state_a.test.stvn", """
            {
              :meta {
                #name   "browser_prune_state_a"
                #domain "test"
                #kind   #BODY
              }
              :defs {
                :use [ :org/stvnadore/prelude/ieee754/bits { #strip } ]
              }
              :type :Ieee754BitExact64
              :body (#QUIET_NAN #POSITIVE 0)
            }
            """);
        Set<String> typeNamesA = StvnNamespaceSymbolCollector.collectSymbols(stateAFile, StvnNamespaceScope.TYPE)
            .stream().map(StvnNamespaceSymbolEntry::name).collect(Collectors.toSet());
        Set<String> bodyNamesA = StvnNamespaceSymbolCollector.collectSymbols(stateAFile, StvnNamespaceScope.BODY)
            .stream().map(StvnNamespaceSymbolEntry::name).collect(Collectors.toSet());
        assertTrue(typeNamesA.contains(":QuietNan64"));
        assertTrue(typeNamesA.contains(":SignalingNan64"));
        assertTrue(bodyNamesA.contains(":QuietNan64"));
        assertTrue(bodyNamesA.contains(":QuietNanTag"));
        assertTrue(bodyNamesA.contains(":QuietNanPayload64"));
        assertFalse("State A :body must prune unchosen :SignalingNan64", bodyNamesA.contains(":SignalingNan64"));
        assertFalse("State A :body must prune unchosen :SignalingNanTag", bodyNamesA.contains(":SignalingNanTag"));
        assertFalse("State A :body must prune unchosen :SignalingNanPayload64", bodyNamesA.contains(":SignalingNanPayload64"));

        // 2. State B (forced PSI fallback via sibling integer bound violation): prunes :SignalingNan64 identically
        PsiFile stateBFile = myFixture.configureByText("browser_prune_state_b.test.stvn", """
            {
              :meta {
                #name   "browser_prune_state_b"
                #domain "test"
                #kind   #BODY
              }
              :defs {
                :use [ :org/stvnadore/prelude/ieee754/bits { #strip } ]
                :SmallBound { #minIncl 10 } :Int
              }
              :type :Tuple(:Ieee754BitExact64 :SmallBound)
              :body (
                (#QUIET_NAN #POSITIVE 0)
                1
              )
            }
            """);
        Set<String> bodyNamesB = StvnNamespaceSymbolCollector.collectSymbols(stateBFile, StvnNamespaceScope.BODY)
            .stream().map(StvnNamespaceSymbolEntry::name).collect(Collectors.toSet());
        assertTrue(bodyNamesB.contains(":QuietNan64"));
        assertTrue(bodyNamesB.contains(":QuietNanTag"));
        assertTrue(bodyNamesB.contains(":QuietNanPayload64"));
        assertFalse("State B PSI fallback :body must prune unchosen :SignalingNan64",
            bodyNamesB.contains(":SignalingNan64"));
        assertFalse("State B PSI fallback :body must prune unchosen :SignalingNanTag",
            bodyNamesB.contains(":SignalingNanTag"));
        assertFalse("State B PSI fallback :body must prune unchosen :SignalingNanPayload64",
            bodyNamesB.contains(":SignalingNanPayload64"));
    }

    private @Nullable PsiElement resolveGotoTarget(@Nullable PsiElement leaf) {
        assertNotNull(leaf);
        PsiElement[] targets = gotoHandler.getGotoDeclarationTargets(leaf, leaf.getTextOffset(), myFixture.getEditor());
        return (targets != null && targets.length > 0) ? targets[0] : null;
    }

    private Value requireBodyValue(PsiFile file) {
        BodyEntry body = PsiTreeUtil.findChildOfType(file, BodyEntry.class);
        assertNotNull(body);
        Value val = body.getValue();
        assertNotNull(val);
        return val;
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

        Set<String> seenSpanCodes = new HashSet<>();
        for (HighlightInfo h : errors) {
            String desc = h.getDescription();
            assertNotNull(desc);
            Matcher m = DIAGNOSTIC_TAG_PATTERN.matcher(desc);
            assertTrue(passLabel + " missing standardized diagnostic suffix in: " + desc, m.find());
            String key = h.getStartOffset() + ":" + h.getEndOffset() + ":" + m.group(2);
            assertTrue(passLabel + " duplicate stacked highlight at " + key + ": " + desc, seenSpanCodes.add(key));
        }

        for (ContractRow row : expectedRows) {
            var utf16 = offsets.codePointRangeToUtf16(row.startOffset(), row.endOffset());
            String expectedCodeSuffix = ":" + row.canonicalCode() + "-" + row.symbolicId() + "]";
            boolean matched = errors.stream().anyMatch(h ->
                h.getStartOffset() == utf16.startOffset()
                    && h.getEndOffset() == utf16.endOffset()
                    && h.getDescription() != null
                    && h.getDescription().contains(expectedCodeSuffix)
                    && h.getDescription().contains(row.messageSubstring())
            );
            assertTrue(passLabel + " missing exact highlight *" + expectedCodeSuffix + " at UTF-16 ["
                + utf16.startOffset() + ", " + utf16.endOffset() + ") ('" + row.messageSubstring()
                + "') in " + relativePath + "; actual=" + errors, matched);
        }
    }
}
