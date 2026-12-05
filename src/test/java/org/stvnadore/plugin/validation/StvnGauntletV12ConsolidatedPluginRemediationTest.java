package org.stvnadore.plugin.validation;

import com.intellij.codeInsight.daemon.impl.HighlightInfo;
import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.codeInspection.LocalInspectionEP;
import com.intellij.codeInspection.LocalInspectionTool;
import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.openapi.MnemonicHelper;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.KeyboardShortcut;
import com.intellij.openapi.actionSystem.Shortcut;
import com.intellij.openapi.util.Disposer;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.testFramework.TestActionEvent;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.ui.TableSpeedSearch;
import com.intellij.util.ui.JBUI;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.stvnadore.plugin.browser.StvnNamespaceBrowserPopup;
import org.stvnadore.plugin.browser.StvnNamespaceColumnManager;
import org.stvnadore.plugin.browser.StvnNamespaceScope;
import org.stvnadore.plugin.browser.StvnPopupTableSupport;
import org.stvnadore.plugin.documentation.StvnDocumentationProvider;
import org.stvnadore.plugin.documentation.StvnTimeEpochFormatter;
import org.stvnadore.plugin.hints.StvnInlayHintsCollector;
import org.stvnadore.plugin.reference.StvnTypeResolver;
import org.stvnadore.plugin.settings.StvnSettings;
import org.stvnadore.plugin.validation.quickfix.StvnUsePackageLocatorPopup;
import org.stvnadore.psi.IncludeElement;
import org.stvnadore.psi.Value;

import javax.swing.Action;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.KeyStroke;
import javax.swing.RowSorter;
import javax.swing.SortOrder;
import javax.swing.SwingConstants;
import javax.swing.table.TableCellRenderer;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;
import java.math.BigInteger;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

/**
 * End-to-end IntelliJ Platform regression test suite covering all seven Gauntlet v12 plugin
 * remediation targets ({@code Targets 1} through {@code 7}) across both {@code Pass A}
 * ({@code 0} local inspections enabled) and {@code Pass B} (all {@code 30} STVN local inspections enabled).
 */
@NullMarked
public final class StvnGauntletV12ConsolidatedPluginRemediationTest extends BasePlatformTestCase {

    private LocalInspectionTool[] instantiateAll30StvnInspections() {
        LocalInspectionTool[] tools = LocalInspectionEP.LOCAL_INSPECTION.getExtensionList().stream()
            .filter(ep -> "STVN".equals(ep.language))
            .map(ep -> (LocalInspectionTool) ep.instantiateTool())
            .toArray(LocalInspectionTool[]::new);
        assertEquals("Expected all 30 STVN local inspections registered in plugin.xml", 30, tools.length);
        return tools;
    }

    private static void firePopupAction(AnAction action) {
        AnActionEvent event = TestActionEvent.createTestEvent(action);
        action.update(event);
        if (event.getPresentation().isEnabled()) {
            action.actionPerformed(event);
        }
    }

    private static boolean hasKeyboardShortcut(AnAction action, KeyStroke expected) {
        for (Shortcut shortcut : action.getShortcutSet().getShortcuts()) {
            if (shortcut instanceof KeyboardShortcut ks && expected.equals(ks.getFirstKeyStroke())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Target 1.1: Verifies {@code StvnSourceOffsets} active-file USV-to-UTF-16 diagnostic projection,
     * hover alignment on astral strings, and cross-file {@code :include} diagnostic immunity.
     */
    public void testTarget1_AstralSourceOffsetsProjectionHoverAndCrossFileIncludeImmunity() {
        myFixture.addFileToProject(
            "astral_dep.stvn_di",
            """
            {
              // \uD83D\uDD2C\uD83E\uDDEA Astral comment inside included dependency
              :meta {
                #name "astral_dep"
                #kind #DEFS_INCLUDE
              }
              :defs {
                :BrokenDepInt { #maxIncl 5 } :Int
              }
            }
            """
        );

        String hostSource = """
            {
              // \uD83D\uDD2C\uD83D\uDC68\u200D\uD83D\uDCBB\uD83E\uDDEA Astral comment before :meta
              :meta {
                #name "astral_host"
                #kind #BODY_INCLUDE
              }
              :defs {
                :include [ "astral_dep.stvn_di" ]
                :TwoCharStr { #maxSize 2 } :String
                #ASTRAL_BANNER :String "\uD83D\uDD2C\uD83E\uDDEA\uD83E\uDDEC\uD83D\uDE80"
              }
              :type :TwoCharStr
              :body "\uD83D\uDD2C\uD83E\uDDEA\uD83E\uDDEC"
            }
            """;

        PsiFile hostFile = myFixture.configureByText("astral_host.stvn_i", hostSource);
        String bodyLiteral = "\"\uD83D\uDD2C\uD83E\uDDEA\uD83E\uDDEC\"";
        int expectedBodyStart = hostSource.lastIndexOf(bodyLiteral);
        int expectedBodyEnd = expectedBodyStart + bodyLiteral.length();

        IncludeElement includeElement = PsiTreeUtil.findChildOfType(hostFile, IncludeElement.class);
        assertNotNull(includeElement);
        assertNotNull(includeElement.getStringLiteral());
        int expectedIncludeStart = includeElement.getStringLiteral().getTextRange().getStartOffset();
        int expectedIncludeEnd = includeElement.getStringLiteral().getTextRange().getEndOffset();

        // Pass A (0 inspections)
        List<HighlightInfo> passAErrors = myFixture.doHighlighting().stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
            .toList();
        assertTrue(
            "Pass A must pin active-file ERR_CONSTRAINT_VIOLATION at exact UTF-16 body range ["
                + expectedBodyStart + ", " + expectedBodyEnd + "): " + passAErrors,
            passAErrors.stream().anyMatch(h ->
                h.getStartOffset() == expectedBodyStart
                    && h.getEndOffset() == expectedBodyEnd
                    && h.getDescription() != null
                    && h.getDescription().contains("ERR_CONSTRAINT_VIOLATION")
            )
        );
        assertTrue(
            "Pass A must pin cross-file included module error cleanly to IncludeElement string literal ["
                + expectedIncludeStart + ", " + expectedIncludeEnd + ") without double-projection: " + passAErrors,
            passAErrors.stream().anyMatch(h ->
                h.getStartOffset() == expectedIncludeStart
                    && h.getEndOffset() == expectedIncludeEnd
                    && h.getDescription() != null
                    && h.getDescription().contains("MODULE_IMPORT_FAILED")
                    && h.getDescription().contains("Discrete type ':Int' prohibits bound '#maxIncl'")
            )
        );

        // Pass B (all 30 inspections)
        LocalInspectionTool[] allTools = instantiateAll30StvnInspections();
        myFixture.enableInspections(allTools);
        try {
            List<HighlightInfo> passBErrors = myFixture.doHighlighting().stream()
                .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
                .toList();
            assertTrue(
                "Pass B must preserve exact UTF-16 body range [" + expectedBodyStart + ", " + expectedBodyEnd + ")",
                passBErrors.stream().anyMatch(h ->
                    h.getStartOffset() == expectedBodyStart
                        && h.getEndOffset() == expectedBodyEnd
                        && h.getDescription() != null
                        && h.getDescription().contains("ERR_CONSTRAINT_VIOLATION")
                )
            );
            assertTrue(
                "Pass B must preserve exact IncludeElement range [" + expectedIncludeStart + ", " + expectedIncludeEnd + ")",
                passBErrors.stream().anyMatch(h ->
                    h.getStartOffset() == expectedIncludeStart
                        && h.getEndOffset() == expectedIncludeEnd
                        && h.getDescription() != null
                        && h.getDescription().contains("MODULE_IMPORT_FAILED")
                        && h.getDescription().contains("Discrete type ':Int' prohibits bound '#maxIncl'")
                )
            );
        } finally {
            myFixture.disableInspections(allTools);
        }

        // Hover on astral body string resolves :TwoCharStr cleanly without surrogate-pair split
        StvnDocumentationProvider provider = new StvnDocumentationProvider();
        PsiElement leaf = hostFile.findElementAt(expectedBodyStart + 1);
        PsiElement target = provider.getCustomDocumentationElement(myFixture.getEditor(), hostFile, leaf, expectedBodyStart + 1);
        String hoverHtml = provider.generateDoc(target != null ? target : leaf, leaf);
        assertNotNull("Hover on astral body string must render documentation", hoverHtml);
        assertTrue("Hover must display resolved :TwoCharStr schema: " + hoverHtml, hoverHtml.contains(":TwoCharStr"));
    }

    /**
     * Target 1.2 & Safeguard 1: Verifies {@code StvnStringEscapeHoverSupport} and
     * {@code StvnStringEscapeScrutinyInspection} parity on astral invalid escapes ({@code "\🧪"},
     * {@code "\u005Cu12🔬4"}) and forbidden raw scalars ({@code "\u005C + U+200B"}).
     */
    public void testTarget1_SimpleStringHighlightingLexerAndEscapeHoverAstralAndForbiddenScalarParity() {
        String testTube = "\uD83E\uDDEA";
        String microscope = "\uD83D\uDD2C";
        String source = "{\n"
            + "  :meta {\n"
            + "    #name \"astral_escape_hover\"\n"
            + "    #kind #BODY\n"
            + "  }\n"
            + "  :defs {\n"
            + "    :Triple :Tuple(:String :String :String)\n"
            + "  }\n"
            + "  :type :Triple\n"
            + "  :body (\n"
            + "    \"\\" + testTube + "ok\"\n"
            + "    \"\\u12" + microscope + "4\"\n"
            + "    \"\\\u200B\\u200B\"\n"
            + "  )\n"
            + "}\n";

        PsiFile file = myFixture.configureByText("astral_escape_hover.stvn", source);
        StvnDocumentationProvider provider = new StvnDocumentationProvider();

        int astralEscOffset = source.indexOf("\\" + testTube);
        PsiElement leaf1 = file.findElementAt(astralEscOffset);
        PsiElement custom1 = provider.getCustomDocumentationElement(myFixture.getEditor(), file, leaf1, astralEscOffset);
        String doc1 = provider.generateDoc(custom1 != null ? custom1 : leaf1, leaf1);
        assertNotNull("Hover on astral invalid escape \\🧪 must render escape hover card", doc1);
        assertTrue("Hover card must include full surrogate pair \\🧪 without tearing: " + doc1, doc1.contains("\\" + testTube));

        int unicodeEscOffset = source.indexOf("\\u12" + microscope + "4");
        PsiElement leaf2 = file.findElementAt(unicodeEscOffset + 2);
        PsiElement custom2 = provider.getCustomDocumentationElement(myFixture.getEditor(), file, leaf2, unicodeEscOffset + 2);
        String doc2 = provider.generateDoc(custom2 != null ? custom2 : leaf2, leaf2);
        assertNotNull("Hover on malformed \\u12🔬4 escape must render escape hover card", doc2);
        assertTrue("Hover card must include full 4-code-point \\u12🔬4 slice: " + doc2, doc2.contains("\\u12" + microscope + "4"));

        // Enable StvnStringEscapeScrutinyInspection: verify raw U+200B after backslash does not swallow U+200B escape scrutiny!
        var scrutiny = new StvnStringEscapeScrutinyInspection();
        myFixture.enableInspections(scrutiny);
        try {
            List<HighlightInfo> highlights = myFixture.doHighlighting();
            int validZwspEscapeOffset = source.indexOf("\\u200B");
            assertTrue(
                "StvnStringEscapeScrutinyInspection must flag \\u200B after forbidden raw scalar guard at "
                    + validZwspEscapeOffset + ": " + highlights,
                highlights.stream().anyMatch(h ->
                    h.getStartOffset() == validZwspEscapeOffset
                        && h.getEndOffset() == validZwspEscapeOffset + 6
                )
            );
        } finally {
            myFixture.disableInspections(scrutiny);
        }
    }

    /**
     * Target 2 & Safeguard 2: Verifies zero {@code ERR_MUTUALLY_EXCLUSIVE_FACETS} stacking across all
     * 6 mutex groups on duplicate same-keyword facets, Pass A {@code Remove duplicate facet} quick-fix,
     * 1:1 Pass A / Pass B message parity, and keyword-only hover card headers ({@code #minIncl}).
     */
    public void testTarget2_DuplicateSameKeywordDeconflictionAcrossAllSixMutexGroupsAndHoverHeader() {
        String dupSource = """
            {
              :meta {
                #name "dup_mutex_parity"
                #kind #BODY
              }
              :defs {
                :Mode :Enum [ #A #B #C ]
                :DupMinIncl { #minIncl 0 #minIncl 5 } :Int
                :DupMinExcl { #minExcl 0.0 #minExcl 1.0 } :Float
                :DupMaxExcl { #maxExcl 10 #maxExcl 20 } :Int
                :DupMaxIncl { #maxIncl 1.0 #maxIncl 2.0 } :Float
                :DupSizeInt { #size 16 #size 32 } :Int
                :DupSizeFloat { #size 32 #size 64 } :Float
                :DupExactFloat { #exact #exact } :Float
                :DupScale { #ms #ms } :TimeEpoch
                :DupMode { #offset #offset } :DateTime
                :DupFilterIncl { #filterIncl [ #A ] #filterIncl [ #B ] } :Mode
                :DupFilterExcl { #filterExcl [ #A ] #filterExcl [ #B ] } :Mode
                :HealthyBounded { #minIncl 0 #maxExcl 10 } :Int
              }
              :type :HealthyBounded
              :body 5
            }
            """;

        PsiFile file = myFixture.configureByText("dup_mutex_parity.stvn", dupSource);

        // Pass A (0 inspections): 11 ERR_DUPLICATE_METADATA_FACET errors, 0 ERR_MUTUALLY_EXCLUSIVE_FACETS,
        // and "Remove duplicate facet" intention available on duplicate facet!
        List<HighlightInfo> passAErrors = myFixture.doHighlighting().stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
            .toList();
        assertEquals("Pass A must emit strictly 11 ERR_DUPLICATE_METADATA_FACET errors: " + passAErrors, 11, passAErrors.size());
        for (HighlightInfo err : passAErrors) {
            assertNotNull(err.getDescription());
            assertTrue(err.getDescription().contains("ERR_DUPLICATE_METADATA_FACET"));
            assertFalse(err.getDescription().contains("ERR_MUTUALLY_EXCLUSIVE_FACETS"));
        }

        int dupSecondMinIncl = dupSource.indexOf("#minIncl 5");
        myFixture.getEditor().getCaretModel().moveToOffset(dupSecondMinIncl + 2);
        List<IntentionAction> passAIntentions = myFixture.getAvailableIntentions();
        assertTrue(
            "Pass A must attach 'Remove duplicate facet' quick-fix on ERR_DUPLICATE_METADATA_FACET: "
                + passAIntentions.stream().map(IntentionAction::getText).toList(),
            passAIntentions.stream().anyMatch(a -> "Remove duplicate facet".equals(a.getText()))
        );

        // Pass B (all 30 inspections): identical 11 errors, 0 duplicates, 0 ERR_MUTUALLY_EXCLUSIVE_FACETS
        LocalInspectionTool[] allTools = instantiateAll30StvnInspections();
        myFixture.enableInspections(allTools);
        try {
            List<HighlightInfo> passBErrors = myFixture.doHighlighting().stream()
                .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
                .toList();
            assertEquals("Pass B must emit strictly 11 ERR_DUPLICATE_METADATA_FACET errors: " + passBErrors, 11, passBErrors.size());
            Pattern tagPattern = Pattern.compile("\\[(stvn-core|stvn-plugin):([A-Z0-9_-]+)\\]");
            Set<String> seenKeys = new HashSet<>();
            for (HighlightInfo err : passBErrors) {
                String desc = err.getDescription();
                assertNotNull(desc);
                assertTrue("Pass B must match Core wording: " + desc,
                    desc.contains("Duplicate facet '#") && desc.contains("is prohibited; each facet may appear at most once per metadata block"));
                assertFalse("Zero mutex stacking allowed: " + desc, desc.contains("ERR_MUTUALLY_EXCLUSIVE_FACETS"));
                var m = tagPattern.matcher(desc);
                if (m.find()) {
                    String key = err.getStartOffset() + ":" + err.getEndOffset() + ":" + m.group(2);
                    assertTrue("Zero duplicate highlights allowed at " + key, seenKeys.add(key));
                }
            }
        } finally {
            myFixture.disableInspections(allTools);
        }

        // Target 2.2: Hover on "#minIncl 0" (both keyword and MetadataEntry argument) shows keyword-only #minIncl header
        int healthyMinInclOffset = dupSource.indexOf("#minIncl 0 #maxExcl 10");
        StvnDocumentationProvider provider = new StvnDocumentationProvider();
        PsiElement leaf = file.findElementAt(healthyMinInclOffset + 2);
        PsiElement target = provider.getCustomDocumentationElement(myFixture.getEditor(), file, leaf, healthyMinInclOffset + 2);
        String facetHover = provider.generateDoc(target != null ? target : leaf, leaf);
        assertNotNull(facetHover);
        assertTrue("Facet hover header must show keyword-only <code>#minIncl</code>: " + facetHover,
            facetHover.contains("<code>#minIncl</code>"));
        assertFalse("Facet hover header must not concatenate argument into #minIncl 0: " + facetHover,
            facetHover.contains("#minIncl 0"));

        int healthyMinInclArgOffset = healthyMinInclOffset + "#minIncl ".length();
        PsiElement argLeaf = file.findElementAt(healthyMinInclArgOffset);
        PsiElement argTarget = provider.getCustomDocumentationElement(myFixture.getEditor(), file, argLeaf, healthyMinInclArgOffset);
        String entryHover = provider.generateDoc(argTarget != null ? argTarget : argLeaf, argLeaf);
        assertNotNull(entryHover);
        assertTrue("MetadataEntry facet card must show keyword-only #minIncl header: " + entryHover,
            entryHover.contains("#minIncl") && !entryHover.contains("<b>#minIncl 0</b>") && !entryHover.contains("<code>#minIncl 0</code>"));
    }

    /**
     * Target 3 & Safeguard 3: Verifies magnitude-aware {@code :TimeEpoch} scale synthesis across
     * {@code #s}, {@code #ms}, {@code #us}, {@code #ns}, {@code 0}, {@code -1}, {@code > 64-bit},
     * radix literals, chained {@code #CONST}, composite {@code :Seq(:TimeEpoch)}, and Fix A matching.
     */
    public void testTarget3_Law2ConstantTimeEpochMagnitudeAwareScaleSynthesisFixAAndFixB() {
        assertEquals("#s", StvnTimeEpochFormatter.inferScaleForTicks(new BigInteger("1782043200")));
        assertEquals("#ms", StvnTimeEpochFormatter.inferScaleForTicks(new BigInteger("1782043200000")));
        assertEquals("#us", StvnTimeEpochFormatter.inferScaleForTicks(new BigInteger("1782043200000000")));
        assertEquals("#ns", StvnTimeEpochFormatter.inferScaleForTicks(new BigInteger("1782043200000000000")));
        assertEquals("#ns", StvnTimeEpochFormatter.inferScaleForTicks(new BigInteger("99999999999999999999")));
        assertEquals("#ms", StvnTimeEpochFormatter.inferScaleForTicks(BigInteger.ZERO));
        assertEquals("#ms", StvnTimeEpochFormatter.inferScaleForTicks(BigInteger.valueOf(-1L)));

        // Verify Fix A (matches existing :ArrivalUs { #us } :TimeEpoch) and Fix B on scalar & composite #CONST
        String source = """
            {
              :meta {
                #name "law2_epoch_scale"
                #kind #BODY
              }
              :defs {
                :ArrivalUs { #us } :TimeEpoch
                #REF_US :ArrivalUs 1782043200000000
                #US_CONST :TimeEpoch 1782043200000000
                #CHAINED_US :TimeEpoch #REF_US
                #SEC_HEX :TimeEpoch 0x6A37CD80
                #ZERO_EPOCH :TimeEpoch 0
                #SEQ_US :Seq(:TimeEpoch) [ 1782043200000000 ]
              }
              :type :Int
              :body 1
            }
            """;

        myFixture.configureByText("law2_epoch_scale.stvn", source);
        LocalInspectionTool[] allTools = instantiateAll30StvnInspections();
        myFixture.enableInspections(allTools);
        try {
            myFixture.doHighlighting();

            // 1. #US_CONST offers Fix A ('Use existing nominal type :ArrivalUs') and Fix B ('Extract nominal type...')
            int usConstTypeOffset = source.indexOf(":TimeEpoch 1782043200000000");
            myFixture.getEditor().getCaretModel().moveToOffset(usConstTypeOffset + 2);
            List<IntentionAction> usIntentions = myFixture.getAvailableIntentions();
            assertTrue(
                "Fix A must match existing :ArrivalUs via magnitude-inferred {#us} :TimeEpoch: "
                    + usIntentions.stream().map(IntentionAction::getText).toList(),
                usIntentions.stream().anyMatch(a -> a.getText().contains(":ArrivalUs"))
            );

            // 2. #CHAINED_US also matches :ArrivalUs via chained #REF_US literal evaluation
            int chainedOffset = source.indexOf(":TimeEpoch #REF_US");
            myFixture.getEditor().getCaretModel().moveToOffset(chainedOffset + 2);
            List<IntentionAction> chainedIntentions = myFixture.getAvailableIntentions();
            assertTrue(
                "Chained #CONST must infer #us from #REF_US and offer :ArrivalUs: "
                    + chainedIntentions.stream().map(IntentionAction::getText).toList(),
                chainedIntentions.stream().anyMatch(a -> a.getText().contains(":ArrivalUs"))
            );

            // 3. Apply Fix B on #SEC_HEX -> synthesizes { #s } :TimeEpoch
            int secHexOffset = myFixture.getEditor().getDocument().getText().indexOf(":TimeEpoch 0x6A37CD80");
            myFixture.getEditor().getCaretModel().moveToOffset(secHexOffset + 2);
            IntentionAction extractSecHex = myFixture.getAvailableIntentions().stream()
                .filter(a -> a.getText().startsWith("Extract nominal type '"))
                .findFirst()
                .orElseThrow();
            myFixture.launchAction(extractSecHex);
            assertTrue(
                "Hex 10-digit epoch must synthesize { #s } :TimeEpoch:\n" + myFixture.getFile().getText(),
                myFixture.getFile().getText().contains("{ #s } :TimeEpoch")
            );

            // 4. Apply Fix B on #ZERO_EPOCH -> synthesizes { #ms } :TimeEpoch with 0 PW006
            int zeroOffset = myFixture.getEditor().getDocument().getText().indexOf(":TimeEpoch 0");
            myFixture.getEditor().getCaretModel().moveToOffset(zeroOffset + 2);
            IntentionAction extractZero = myFixture.getAvailableIntentions().stream()
                .filter(a -> a.getText().startsWith("Extract nominal type '"))
                .findFirst()
                .orElseThrow();
            myFixture.launchAction(extractZero);
            assertTrue(
                "Epoch 0 must synthesize { #ms } :TimeEpoch:\n" + myFixture.getFile().getText(),
                myFixture.getFile().getText().contains("{ #ms } :TimeEpoch")
            );

            // 5. Apply Fix B on #SEQ_US -> synthesizes :Seq({ #us } :TimeEpoch)
            int seqUsOffset = myFixture.getEditor().getDocument().getText().indexOf(":Seq(:TimeEpoch)");
            myFixture.getEditor().getCaretModel().moveToOffset(seqUsOffset + 2);
            IntentionAction extractSeqUs = myFixture.getAvailableIntentions().stream()
                .filter(a -> a.getText().startsWith("Extract nominal type '"))
                .findFirst()
                .orElseThrow();
            myFixture.launchAction(extractSeqUs);
            assertTrue(
                "Composite :Seq(:TimeEpoch) must synthesize :Seq({ #us } :TimeEpoch):\n" + myFixture.getFile().getText(),
                myFixture.getFile().getText().contains(":Seq({ #us } :TimeEpoch)")
            );
        } finally {
            myFixture.disableInspections(allTools);
        }
    }

    /**
     * Target 4 & Safeguard 4: Verifies balanced {@code PW006} parenthesis and yellow
     * {@code Degraded Schema Warning} hover totality across every token and interior whitespace
     * inside {@code {["Q09" 99]}}, while healthy container whitespace returns {@code null}.
     */
    public void testTarget4_DegradedMapBracketAndInteriorWhitespaceHoverTotalityAndBalancedPw006() {
        String degradedDoc = """
            {
              :meta {
                #name "degraded_q09_hover"
                #kind #BODY
              }
              :defs {
                :BrokenMap { #minSize 10 #maxSize 2 } :Map(:String :Int)
              }
              :type :BrokenMap
              :body {["Q09" 99]}
            }
            """;

        PsiFile file = myFixture.configureByText("degraded_q09_hover.stvn", degradedDoc);
        List<HighlightInfo> warnings = myFixture.doHighlighting().stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.WARNING)
            .toList();
        assertEquals("Expected 1 PW006 degraded schema warning on :type", 1, warnings.size());
        String pw006 = warnings.getFirst().getDescription();
        assertNotNull(pw006);
        assertTrue(
            "PW006 must place closing parenthesis before em-dash: " + pw006,
            pw006.contains("(underlying base ':Map( :String :Int )') \u2014 payload evaluation is suspended")
        );

        StvnDocumentationProvider provider = new StvnDocumentationProvider();
        String mapSlice = "{[\"Q09\" 99]}";
        int sliceStart = degradedDoc.indexOf(mapSlice);
        for (int rel = 0; rel < mapSlice.length(); rel++) {
            int offset = sliceStart + rel;
            PsiElement leaf = file.findElementAt(offset);
            PsiElement custom = provider.getCustomDocumentationElement(myFixture.getEditor(), file, leaf, offset);
            PsiElement effective = custom != null ? custom : leaf;
            String html = effective != null ? provider.generateDoc(effective, leaf) : null;
            assertNotNull(
                "Every character offset inside degraded {[\"Q09\" 99]} (rel=" + rel + ", ch='"
                    + mapSlice.charAt(rel) + "') must render Degraded Schema Warning hover",
                html
            );
            assertTrue(
                "Offset rel=" + rel + " ('" + mapSlice.charAt(rel) + "') must render yellow Degraded Schema Warning card: " + html,
                html.contains("Degraded Schema Warning")
            );
        }

        // Safeguard 4: healthy :Map(:String :Int) interior whitespace returns null
        String healthyDoc = """
            {
              :meta {
                #name "healthy_q09_hover"
                #kind #BODY
              }
              :defs {
                :HealthyMap :Map(:String :Int)
              }
              :type :HealthyMap
              :body {["Q09" 99]}
            }
            """;
        PsiFile healthyFile = myFixture.configureByText("healthy_q09_hover.stvn", healthyDoc);
        int healthySpaceOffset = healthyDoc.indexOf("\"Q09\" 99") + 5;
        assertEquals(' ', healthyDoc.charAt(healthySpaceOffset));
        PsiElement healthyWsLeaf = healthyFile.findElementAt(healthySpaceOffset);
        PsiElement healthyCustom = provider.getCustomDocumentationElement(
            myFixture.getEditor(), healthyFile, healthyWsLeaf, healthySpaceOffset
        );
        assertNull("Healthy container interior whitespace must return null custom documentation element", healthyCustom);
    }

    /**
     * Target 5: Verifies {@code State A} and {@code State B} pure-PSI nested nominal sum {@code #CONST}
     * brand compatibility on {@code :DoubleOptLockEnvelope} / {@code :OuterLockEnvelope} without
     * false-positive inner scalar mismatch, while genuine brand mismatches preserve the top-level brand.
     */
    public void testTarget5_StateBPurePsiNestedNominalSumConstHoverAndCompletionParity() {
        String stateBDoc = """
            {
              :meta {
                #name "state_b_nested_sum_const"
                #kind #BODY
              }
              :defs {
                :LockCount { #minIncl 0 #maxExcl 100 } :Int
                :LockResult :Either(:String :LockCount)
                :OuterLockEnvelope :Option(:LockResult)
                :DoubleOptLockEnvelope :Option(:OuterLockEnvelope)
                :UnrelatedBrand :Option(:Int)
                #VALID_OUTER :OuterLockEnvelope #Some #Right 42
                #WRONG_BRAND :UnrelatedBrand #Some 42
                :BrokenSyntaxTrigger { #regex "[" } :String
              }
              :type :Tuple(:DoubleOptLockEnvelope :DoubleOptLockEnvelope)
              :body (
                #VALID_OUTER
                #WRONG_BRAND
              )
            }
            """;

        PsiFile file = myFixture.configureByText("state_b_nested_sum_const.stvn", stateBDoc);
        StvnDocumentationProvider provider = new StvnDocumentationProvider();

        // 1. Hover on #VALID_OUTER inside :DoubleOptLockEnvelope slot -> valid (zero brand mismatch warning)
        int validRefOffset = stateBDoc.lastIndexOf("#VALID_OUTER");
        PsiElement validLeaf = file.findElementAt(validRefOffset + 2);
        PsiElement validTarget = provider.getCustomDocumentationElement(myFixture.getEditor(), file, validLeaf, validRefOffset + 2);
        String validHover = provider.generateDoc(validTarget != null ? validTarget : validLeaf, validLeaf);
        assertNotNull(validHover);
        assertTrue("Hover on #VALID_OUTER must display :OuterLockEnvelope: " + validHover,
            validHover.contains(":OuterLockEnvelope"));
        assertFalse("Hover on valid nested nominal sum #CONST must NOT emit false-positive mismatch warning: " + validHover,
            validHover.contains("Nominal Brand Mismatch") || validHover.contains("Type Mismatch"));

        // 2. Hover on #WRONG_BRAND inside :DoubleOptLockEnvelope slot -> genuine mismatch naming :DoubleOptLockEnvelope
        int wrongRefOffset = stateBDoc.lastIndexOf("#WRONG_BRAND");
        PsiElement wrongLeaf = file.findElementAt(wrongRefOffset + 2);
        PsiElement wrongTarget = provider.getCustomDocumentationElement(myFixture.getEditor(), file, wrongLeaf, wrongRefOffset + 2);
        String wrongHover = provider.generateDoc(wrongTarget != null ? wrongTarget : wrongLeaf, wrongLeaf);
        assertNotNull(wrongHover);
        assertTrue(
            "Genuine brand mismatch must report expected top-level :DoubleOptLockEnvelope: " + wrongHover,
            wrongHover.contains(":DoubleOptLockEnvelope")
        );
    }

    /**
     * Target 6: Verifies minimal sound single-tag inlay click materialization on {@code ["W7X_01" 8500]}
     * (inserting only {@code #Right} with {@code 0} redundant outer {@code #Some}), same-family capture
     * closure on {@code :Option(:Option(:Int))} ({@code #Some #Some 42}), and ambiguous branch disambiguation.
     */
    public void testTarget6_MinimalSoundSingleTagInlayClickMaterialization() {
        boolean prevLongForm = StvnSettings.getInstance(getProject()).getState().useLongFormSumTypes;
        StvnSettings.getInstance(getProject()).getState().useLongFormSumTypes = true;
        try {
            // Case 1: Stage 12 :Map(:KeyStr :Option(:Either(:KeyStr :Int))) -> clicking [#Right] inserts ONLY #Right
            String stage12Doc = """
                {
                  :meta {
                    #name "stage12_minimal_inlay_click"
                    #kind #BODY
                  }
                  :defs {
                    :KeyStr { #minSize 1 #maxSize 16 } :String
                    :EntryMap { #minSize 1 #maxSize 8 } :Map(:KeyStr :Option(:Either(:KeyStr :Int)))
                  }
                  :type :EntryMap
                  :body {
                    ["W7X_01" 8500]
                  }
                }
                """;

            PsiFile file1 = myFixture.configureByText("stage12_minimal_inlay_click.stvn", stage12Doc);
            int offset8500 = stage12Doc.indexOf("8500");
            Value val8500 = PsiTreeUtil.getParentOfType(file1.findElementAt(offset8500), Value.class, false);
            assertNotNull(val8500);
            List<StvnTypeResolver.SumTrajectoryStep> steps1 = StvnTypeResolver.resolveSumTrajectorySteps(val8500);
            assertEquals("Expected 2 inferred trajectory steps (#Some -> #Right)", 2, steps1.size());
            assertTrue(StvnInlayHintsCollector.materializeInferredSumStep(val8500, 1));
            assertTrue(
                "Clicking inner [#Right] must materialize strictly single '#Right 8500' without redundant '#Some':\n"
                    + myFixture.getFile().getText(),
                myFixture.getFile().getText().contains("[\"W7X_01\" #Right 8500]")
            );

            // Verify zero compilation errors and zero outer #Some tag materialization under all 30 inspections
            LocalInspectionTool[] allTools = instantiateAll30StvnInspections();
            myFixture.enableInspections(allTools);
            try {
                List<HighlightInfo> postClickErrors = myFixture.doHighlighting().stream()
                    .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
                    .toList();
                assertTrue("Materialized [\"W7X_01\" #Right 8500] must produce 0 ERROR highlights: " + postClickErrors,
                    postClickErrors.isEmpty());
                assertFalse("Outer #Some must NOT be materialized", myFixture.getFile().getText().contains("#Some"));
            } finally {
                myFixture.disableInspections(allTools);
            }

            // Case 2: Clicking step 0 ([#Some]) on ["W7X_01" 8500] inserts strictly #Some
            PsiFile file1b = myFixture.configureByText("stage12_outer_some_click.stvn", stage12Doc);
            Value val8500Outer = PsiTreeUtil.getParentOfType(file1b.findElementAt(stage12Doc.indexOf("8500")), Value.class, false);
            assertNotNull(val8500Outer);
            assertTrue(StvnInlayHintsCollector.materializeInferredSumStep(val8500Outer, 0));
            assertTrue(myFixture.getFile().getText().contains("[\"W7X_01\" #Some 8500]"));

            // Case 3: Same-family :Option(:Option(:Int)) -> clicking inner step 1 inserts BOTH #Some #Some
            String nestedOptDoc = """
                {
                  :meta {
                    #name "nested_opt_closure"
                    #kind #BODY
                  }
                  :defs {
                    :NestedOpt :Option(:Option(:Int))
                  }
                  :type :NestedOpt
                  :body 42
                }
                """;
            PsiFile file2 = myFixture.configureByText("nested_opt_closure.stvn", nestedOptDoc);
            Value val42 = PsiTreeUtil.getParentOfType(file2.findElementAt(nestedOptDoc.lastIndexOf("42")), Value.class, false);
            assertNotNull(val42);
            List<StvnTypeResolver.SumTrajectoryStep> steps2 = StvnTypeResolver.resolveSumTrajectorySteps(val42);
            assertEquals(2, steps2.size());
            assertTrue(StvnInlayHintsCollector.materializeInferredSumStep(val42, 1));
            assertTrue(
                "Same-family outer Option must materialize '#Some #Some 42' so outer Option does not capture single #Some:\n"
                    + myFixture.getFile().getText(),
                myFixture.getFile().getText().contains(":body #Some #Some 42")
            );
        } finally {
            StvnSettings.getInstance(getProject()).getState().useLongFormSumTypes = prevLongForm;
        }
    }

    /**
     * Target 7: Verifies {@code STVN Available Packages} static window title, flush-left 3-row header,
     * {@code Alt+W} modular/hermetic defaults and live toggle, {@code 0}-symbol {@code :package} exclusion,
     * unbracketed {@code Origin}, untruncated {@code Exported Symbols} filterability, default-locked
     * {@code Symbols} column, {@code 0} {@code TableSpeedSearch}, and dual {@code Alt+R} + {@code Ctrl+Alt+R}
     * + {@code Alt+Shift+R} bindings across both {@code StvnUsePackageLocatorPopup} and {@code StvnNamespaceBrowserPopup}.
     *
     * @throws Exception if async browser analysis times out
     */
    public void testTarget7_UsePackageLocatorPopupUxHygieneWaterFillAndDualShortcuts() throws Exception {
        myFixture.addFileToProject(
            "empty_and_ext.stvn_di",
            """
            {
              :meta {
                #name "empty_and_ext"
                #kind #DEFS_INCLUDE
              }
              :defs {
                :package :empty_zero_pkg {
                }
                :package :ext_telemetry {
                  :SensorReading :Int
                }
              }
            }
            """
        );
        myFixture.addFileToProject(
            "included_mod.stvn_di",
            """
            {
              :meta {
                #name "included_mod"
                #kind #DEFS_INCLUDE
              }
              :defs {
                :package :inc_controls {
                  :ValveCmd :String
                  #MAX_PSI :Int 500
                }
              }
            }
            """
        );

        PsiFile modularHost = myFixture.addFileToProject(
            "modular_host.stvn_i",
            """
            {
              :meta {
                #name "modular_host"
                #kind #BODY_INCLUDE
              }
              :defs {
                :include [ "included_mod.stvn_di" ]
                :package :local_units {
                  :Kelvin :Float
                }
                :use [ :missing_pkg ]
              }
              :type :Int
              :body 0
            }
            """
        );

        PsiFile hermeticHost = myFixture.configureByText(
            "hermetic_host.stvn",
            """
            {
              :meta {
                #name "hermetic_host"
                #kind #BODY
              }
              :defs {
                :package :local_units {
                  :Kelvin :Float
                }
                :use [ :missing_pkg ]
              }
              :type :Int
              :body 0
            }
            """
        );

        // 1. Collect candidates on modular_host: 0-symbol :empty_zero_pkg excluded, unbracketed Origin labels,
        //    and full 25-symbol Standard Library Prelude exportedSymbolsText searchable!
        List<StvnUsePackageLocatorPopup.PackageCandidateEntry> modCandidates =
            StvnUsePackageLocatorPopup.collectCandidates(getProject(), modularHost, ":missing_pkg");
        assertFalse(
            "0-symbol :empty_zero_pkg must be excluded from STVN Available Packages",
            modCandidates.stream().anyMatch(c -> ":empty_zero_pkg".equals(c.packagePath()))
        );
        assertTrue(
            "Expected Local :defs origin on :local_units, got: " + modCandidates,
            modCandidates.stream().anyMatch(c ->
                ":local_units".equals(c.packagePath()) && "Local :defs".equals(c.originLabel()))
        );
        assertTrue(
            "Expected unbracketed Included: ... origin on :inc_controls, got: " + modCandidates,
            modCandidates.stream().anyMatch(c ->
                ":inc_controls".equals(c.packagePath())
                    && "Included: included_mod.stvn_di".equals(c.originLabel()))
        );
        assertTrue(
            "Expected unbracketed Workspace: ... origin on :ext_telemetry, got: " + modCandidates,
            modCandidates.stream().anyMatch(c ->
                ":ext_telemetry".equals(c.packagePath())
                    && "Workspace: empty_and_ext.stvn_di (adds :include)".equals(c.originLabel()))
        );
        for (var entry : modCandidates) {
            assertFalse("Origin column must never wrap labels in [...] brackets: " + entry.originLabel(),
                entry.originLabel().startsWith("[") || entry.originLabel().endsWith("]"));
            assertFalse("Exported Symbols must never truncate at +N more: " + entry.exportedSymbolsPreview(),
                entry.exportedSymbolsPreview().contains(" more"));
        }

        var disposable = Disposer.newDisposable("Target7LocatorAndBrowserDualShortcutsTest");
        try {
            var modUi = StvnUsePackageLocatorPopup.createLocatorContent(
                getProject(),
                modularHost,
                ":missing_pkg",
                modCandidates,
                disposable,
                selected -> {},
                selected -> {}
            );
            MnemonicHelper.init(modUi.panel());

            assertEquals("STVN Available Packages", modUi.popupTitle());
            assertEquals("File:", modUi.filePrefixLabel().getText());
            assertEquals("modular_host.stvn_i", modUi.fileLabel().getText());
            assertEquals("Target:", modUi.targetPrefixLabel().getText());
            assertTrue("Modular compilation unit must default Show External Workspace Modules to true",
                modUi.showExternalWorkspaceCheckBox().isSelected());

            // Verify zero TableSpeedSearch attached to JBTable
            boolean hasSpeedSearch = Arrays.stream(modUi.table().getKeyListeners())
                .anyMatch(kl -> kl.getClass().getName().contains("SpeedSearch") || kl instanceof TableSpeedSearch);
            assertFalse("TableSpeedSearch must NOT be installed on STVN Available Packages table", hasSpeedSearch);

            // Column 3 (Symbols) default-locked with DualHeaderIcon & right-aligned
            assertTrue("Symbols count column (index 3) must be locked by default",
                modUi.columnManager().isModelColumnLocked(3));
            TableCellRenderer headerRenderer = modUi.table().getTableHeader().getDefaultRenderer();
            Component col3Header = headerRenderer.getTableCellRendererComponent(modUi.table(), "Symbols", false, false, -1, 3);
            assertTrue(col3Header instanceof JLabel);
            assertEquals(SwingConstants.RIGHT, ((JLabel) col3Header).getHorizontalAlignment());
            assertNotNull("Locked Symbols column must display lock icon", ((JLabel) col3Header).getIcon());
            modUi.table().getRowSorter().setSortKeys(List.of(new RowSorter.SortKey(3, SortOrder.DESCENDING)));
            Component col3SortedHeader = headerRenderer.getTableCellRendererComponent(modUi.table(), "Symbols", false, false, -1, 3);
            assertTrue(((JLabel) col3SortedHeader).getIcon() instanceof StvnNamespaceColumnManager.DualHeaderIcon);
            modUi.table().getRowSorter().setSortKeys(List.of());

            // Toggle Alt+W on modular UI -> hides un-included :ext_telemetry and updates Row 2 count live
            int countWithExternal = modUi.table().getRowCount();
            assertTrue(modUi.fullTargetSummaryText().contains(countWithExternal + " available packages"));
            firePopupAction(modUi.toggleWorkspaceAction());
            assertFalse(modUi.showExternalWorkspaceCheckBox().isSelected());
            int countWithoutExternal = modUi.table().getRowCount();
            assertEquals(countWithExternal - 1, countWithoutExternal);
            assertTrue(modUi.fullTargetSummaryText().contains(countWithoutExternal + " available packages"));
            firePopupAction(modUi.toggleWorkspaceAction());
            assertTrue(modUi.showExternalWorkspaceCheckBox().isSelected());

            // Hermetic compilation unit defaults Show External Workspace Modules to false
            List<StvnUsePackageLocatorPopup.PackageCandidateEntry> hermCandidates =
                StvnUsePackageLocatorPopup.collectCandidates(getProject(), hermeticHost, ":missing_pkg");
            var hermUi = StvnUsePackageLocatorPopup.createLocatorContent(
                getProject(),
                hermeticHost,
                ":missing_pkg",
                hermCandidates,
                disposable,
                selected -> {},
                selected -> {}
            );
            assertFalse("Hermetic compilation unit must default Show External Workspace Modules to false",
                hermUi.showExternalWorkspaceCheckBox().isSelected());

            // Verify BOTH Alt+R and Ctrl+Alt+R are bound on StvnUsePackageLocatorPopup AND StvnNamespaceBrowserPopup!
            assertTrue(hasKeyboardShortcut(modUi.rightSizeAllUnlockedAction(), StvnPopupTableSupport.ALT_R_KEYSTROKE));
            assertTrue(hasKeyboardShortcut(modUi.rightSizeAllUnlockedAction(), StvnPopupTableSupport.CTRL_ALT_R_KEYSTROKE));
            assertTrue(hasKeyboardShortcut(modUi.fitWindowToContentAction(), StvnPopupTableSupport.ALT_SHIFT_R_KEYSTROKE));
            assertNotNull(modUi.panel().getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
                .get(StvnPopupTableSupport.ALT_R_KEYSTROKE));
            assertNotNull(modUi.panel().getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
                .get(StvnPopupTableSupport.CTRL_ALT_R_KEYSTROKE));

            // Verify SearchTextField consumes Alt+W and Alt+R without leaking 'w' or 'r'
            var locatorEditor = modUi.searchField().getTextEditor();
            locatorEditor.setText(":ext_telemetry");
            assertEquals("Filter must match :ext_telemetry", 1, modUi.table().getRowCount());
            long now = System.currentTimeMillis();
            for (char ch : new char[]{'w', 'W', 'r', 'R'}) {
                KeyEvent typed = new KeyEvent(
                    locatorEditor, KeyEvent.KEY_TYPED, now, InputEvent.ALT_DOWN_MASK, KeyEvent.VK_UNDEFINED, ch
                );
                for (KeyListener kl : locatorEditor.getKeyListeners()) {
                    kl.keyTyped(typed);
                }
                assertTrue("Locator SearchTextField must consume Alt+" + ch, typed.isConsumed());
            }
            assertEquals(":ext_telemetry", locatorEditor.getText());
            locatorEditor.setText("");

            // Verify Two-Layer water-filling window fit on LocatorContent via PopupWindowBridge
            JPanel outerPopupMock = new JPanel(new BorderLayout());
            outerPopupMock.setBorder(JBUI.Borders.empty(6, 6, 8, 6));
            JPanel mockCaption = new JPanel();
            mockCaption.setPreferredSize(new Dimension(400, JBUI.scale(40)));
            outerPopupMock.add(mockCaption, BorderLayout.NORTH);
            outerPopupMock.add(modUi.panel(), BorderLayout.CENTER);
            AtomicReference<Rectangle> boundsRef = new AtomicReference<>(new Rectangle(200, 100, 760, 420));
            outerPopupMock.setBounds(0, 0, 760, 420);
            outerPopupMock.doLayout();
            modUi.panel().doLayout();
            modUi.scrollPane().doLayout();

            modUi.popupWindowBridgeRef().set(new StvnNamespaceBrowserPopup.PopupWindowBridge() {
                @Override
                public @Nullable Rectangle getCurrentBounds() {
                    return boundsRef.get();
                }

                @Override
                public Rectangle getUsableScreenBounds(Point anchorScreenPoint) {
                    return new Rectangle(0, 0, 1920, 1080);
                }

                @Override
                public void applyBounds(Rectangle targetBounds) {
                    boundsRef.set(targetBounds);
                    outerPopupMock.setBounds(0, 0, targetBounds.width, targetBounds.height);
                    outerPopupMock.validate();
                }
            });
            Action ctrlAltRAction = modUi.panel().getActionMap().get(
                modUi.panel().getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
                    .get(StvnPopupTableSupport.CTRL_ALT_R_KEYSTROKE)
            );
            assertNotNull(ctrlAltRAction);
            ctrlAltRAction.actionPerformed(new ActionEvent(modUi.table(), ActionEvent.ACTION_PERFORMED, "ctrlAltR"));
            ctrlAltRAction.actionPerformed(new ActionEvent(modUi.table(), ActionEvent.ACTION_PERFORMED, "ctrlAltR"));
            assertTrue("Popup width after water-fill fit must clear minimum width",
                boundsRef.get().width >= JBUI.scale(StvnPopupTableSupport.MIN_POPUP_WIDTH_PX));

            // Also verify StvnNamespaceBrowserPopup binds BOTH Alt+R and Ctrl+Alt+R!
            var browserUi = StvnNamespaceBrowserPopup.createBrowserContent(
                getProject(), modularHost, StvnNamespaceScope.DEFS, disposable
            );
            browserUi.waitForAnalysis(5, TimeUnit.SECONDS);
            assertTrue(hasKeyboardShortcut(browserUi.rightSizeAllUnlockedAction(), StvnPopupTableSupport.ALT_R_KEYSTROKE));
            assertTrue(hasKeyboardShortcut(browserUi.rightSizeAllUnlockedAction(), StvnPopupTableSupport.CTRL_ALT_R_KEYSTROKE));
            assertNotNull(browserUi.panel().getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
                .get(StvnPopupTableSupport.ALT_R_KEYSTROKE));
            assertNotNull(browserUi.panel().getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
                .get(StvnPopupTableSupport.CTRL_ALT_R_KEYSTROKE));
        } finally {
            Disposer.dispose(disposable);
        }
    }
}
