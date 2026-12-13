package org.stvnadore.plugin.browser;

import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.util.Disposer;
import com.intellij.psi.PsiFile;
import com.intellij.testFramework.TestActionEvent;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.ui.JBIntSpinner;
import com.intellij.util.ui.JBUI;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.stvnadore.plugin.StvnBundle;
import org.stvnadore.plugin.settings.StvnConfigurable;
import org.stvnadore.plugin.settings.StvnProjectSettings;

import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JTable;
import javax.swing.JViewport;
import javax.swing.border.TitledBorder;
import javax.swing.table.JTableHeader;
import javax.swing.table.TableCellRenderer;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.KeyListener;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Comprehensive IntelliJ Platform integration and unit test suite covering Namespace Browser
 * Targets 1 through 4 and Guards 1 through 4:
 * <ul>
 *   <li>Target 1: True instantiated {@code :body} sum-branch and empty-collection pruning,
 *       selective {@code :use} cross-module branch resolution, zero-pre-scan {@code O(prefix)}
 *       saturation short-circuiting, and configurable {@code bodyClosureTimeoutMs} conservative
 *       upper-bound fallback with STE Row 2 notice and tooltip.</li>
 *   <li>Target 2: Configurable {@code :type} scope granularity (Option A schema closure default
 *       + Option B {@code Direct :type references only (Alt+D)} toggle and persistent settings default,
 *       including direct inline facet {@code #CONST} completeness).</li>
 *   <li>Target 3: Unified bottom-up constructive VOP {@code Use Depth} and in-place vertical row
 *       order stability across {@code :defs}, {@code :type} (Option A &amp; Option B), {@code :body},
 *       and {@code Alt+P} Prelude toggling.</li>
 *   <li>Target 4: Automatic center-preserving {@code Alt+Shift+R} water-fill column and window fit
 *       on initial {@code Ctrl+Alt+N} open with Row 2 {@code 12 px} header width-floor protection.</li>
 * </ul>
 */
@NullMarked
public final class StvnNamespaceBrowserBodyPruningTypeModeAndStableOrderTest extends BasePlatformTestCase {

    private static final String RFC8259_JSON_SCHEMA = """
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

    private static final String POST_6_JSON_FULL_PAYLOAD = """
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
          :body #6 {
            ["format" "STVN"]
            ["version" "2.0.0"]
            ["typed" #TRUE]
            ["legacy" #NULL]
            ["mixed" #7 ["text" 42 3.14 #FALSE]]
            ["metadata" #6 { ["epoch_ms" 1773579600000] ["rating" 4.95] }]
          }
        }
        """;

    /**
     * Target 1 + Guard 1: Verifies the {@code rfc8259_json} + {@code post_6_json_in_stvn} field reproducer
     * ({@code 8 -> 7 -> 2} symbols), selective {@code :use} without {@code #strip}, and 1-to-many
     * {@code UseMapAlias} sibling fidelity in {@code :body}.
     */
    public void testTarget1_Rfc8259JsonFieldReproducerPrunesUnchosenUnionBranchesAndSelectiveUseWithoutStrip() {
        myFixture.addFileToProject("json_repro/rfc8259_json.json_schema.stvn_d", RFC8259_JSON_SCHEMA);

        // 1. Full payload with ["legacy" #NULL] present -> 8 symbols in :defs, :type (Option A), and :body
        PsiFile fullFile = myFixture.addFileToProject("json_repro/post_6_json_in_stvn.json.stvn_i", POST_6_JSON_FULL_PAYLOAD);
        var fullSnapshot = StvnNamespaceSymbolCollector.collectSnapshot(getProject(), fullFile);
        assertEquals(8, fullSnapshot.entriesByScope().get(StvnNamespaceScope.DEFS).size());
        assertEquals(8, fullSnapshot.typeEntries(false).size());
        assertEquals(1, fullSnapshot.typeEntries(true).size());
        assertEquals(":JsonValue", fullSnapshot.typeEntries(true).get(0).name());
        assertEquals(8, fullSnapshot.entriesByScope().get(StvnNamespaceScope.BODY).size());
        assertNotNull(findByName(fullSnapshot.entriesByScope().get(StvnNamespaceScope.BODY), ":JsonNull"));

        // 2. Commenting out ["legacy" #NULL] -> :type still shows 8 symbols, :body drops :JsonNull -> 7 symbols!
        String withoutNullSrc = POST_6_JSON_FULL_PAYLOAD
            .replace("#name \"post_6_json_in_stvn\"", "#name \"post_6_without_null\"")
            .replace("    [\"legacy\" #NULL]", "    // [\"legacy\" #NULL]");
        PsiFile withoutNullFile = myFixture.addFileToProject(
            "json_repro/post_6_without_null.json.stvn_i",
            withoutNullSrc
        );
        var prunedSnapshot = StvnNamespaceSymbolCollector.collectSnapshot(getProject(), withoutNullFile);
        List<StvnNamespaceSymbolEntry> typeA = prunedSnapshot.typeEntries(false);
        List<StvnNamespaceSymbolEntry> prunedBody = prunedSnapshot.entriesByScope().get(StvnNamespaceScope.BODY);
        assertEquals("Option A :type closure must retain all 8 static schema types", 8, typeA.size());
        assertNotNull(findByName(typeA, ":JsonNull"));
        assertEquals("Commenting out #NULL must prune :JsonNull from :body (7 symbols): " + prunedBody,
            7, prunedBody.size());
        assertNull(":JsonNull must not appear in :body when zero #NULL values exist",
            findByName(prunedBody, ":JsonNull"));
        assertNotNull(findByName(prunedBody, ":JsonBoolean"));
        assertNotNull(findByName(prunedBody, ":JsonInt"));
        assertNotNull(findByName(prunedBody, ":JsonFloat"));
        assertNotNull(findByName(prunedBody, ":JsonString"));
        assertNotNull(findByName(prunedBody, ":JsonObject"));
        assertNotNull(findByName(prunedBody, ":JsonArray"));
        assertNotNull(findByName(prunedBody, ":JsonValue"));

        // 3. :body "STVN" -> strictly :JsonString (Use Depth 0) and :JsonValue (Use Depth 1) [2 symbols]
        String stringOnlySrc = """
            {
              :meta {
                #name "post_6_string_only"
                #domain "json"
                #kind #BODY_INCLUDE
              }
              :defs {
                :include [ "rfc8259_json.json_schema.stvn_d" ]
                :use [ :org/ietf/rfc8259/json { #strip } ]
              }
              :type :JsonValue
              :body "STVN"
            }
            """;
        PsiFile stringOnlyFile = myFixture.addFileToProject(
            "json_repro/post_6_string_only.json.stvn_i",
            stringOnlySrc
        );
        List<StvnNamespaceSymbolEntry> strBody = StvnNamespaceSymbolCollector.collectSymbols(
            stringOnlyFile,
            StvnNamespaceScope.BODY
        );
        assertEquals("Expected strictly 2 symbols (:JsonString and :JsonValue) on :body \"STVN\": " + strBody,
            2, strBody.size());
        assertEquals(":JsonString", strBody.get(0).name());
        assertEquals(0, strBody.get(0).useDepth());
        assertEquals(":JsonValue", strBody.get(1).name());
        assertEquals(1, strBody.get(1).useDepth());

        // 4. Guard 1: Selective :use without #strip (:use [ :org/ietf/rfc8259/json { :JsonValue :JsonValue } ])
        String selectiveUseSrc = """
            {
              :meta {
                #name "post_6_selective_use"
                #domain "json"
                #kind #BODY_INCLUDE
              }
              :defs {
                :include [ "rfc8259_json.json_schema.stvn_d" ]
                :use [ :org/ietf/rfc8259/json { :JsonValue :JsonValue } ]
              }
              :type :JsonValue
              :body "STVN"
            }
            """;
        PsiFile selectiveFile = myFixture.addFileToProject(
            "json_repro/post_6_selective_use.json.stvn_i",
            selectiveUseSrc
        );
        List<StvnNamespaceSymbolEntry> selectiveBody = StvnNamespaceSymbolCollector.collectSymbols(
            selectiveFile,
            StvnNamespaceScope.BODY
        );
        assertEquals("Selective :use on :body \"STVN\" must resolve package-internal :JsonString and local :JsonValue: "
            + selectiveBody, 2, selectiveBody.size());
        var pkgJsonStr = findByName(selectiveBody, ":org/ietf/rfc8259/json/JsonString");
        var localJsonVal = findByName(selectiveBody, ":JsonValue");
        assertNotNull(pkgJsonStr);
        assertNotNull(localJsonVal);
        assertEquals(":org/ietf/rfc8259/json", pkgJsonStr.source());
        assertEquals("\u2014", pkgJsonStr.upstreamTarget());
        assertEquals(":org/ietf/rfc8259/json", localJsonVal.source());
        assertEquals(":org/ietf/rfc8259/json/JsonValue", localJsonVal.upstreamTarget());
    }

    /**
     * Target 1: Verifies {@code :Option} {@code #None} vs. {@code #Some}, {@code :Either} {@code #Left} vs.
     * {@code #Right}, empty collection literals ({@code []} and {@code {}}), {@code #CONST} Law-2 subtype
     * spines and transitive {@code #CONST} dependencies, and {@code State B} broken-buffer PSI fallback.
     */
    public void testTarget1_OptionNoneEitherBranchesEmptyCollectionsConstSpinesAndStateBFallback() {
        String docSrc = """
            {
              :meta {
                #name "pruning_matrix"
                #domain "ops"
                #kind #BODY
              }
              :defs {
                :UnusedOptInner    :String
                :UsedOptInner      :Int
                :LeftUsed          :String
                :RightUnused       :Boolean
                :UnusedSeqElem     :Float
                :UnusedMapKey      :String
                :UnusedMapVal      :Int
                :BaseLimit         { #unsigned #size 16 } :Int
                :DerivedLimit      { #maxExcl 500 } :BaseLimit
                #SEQ_CAP           :Int 16
                #MAP_CAP           :Int 8
                #INNER_LIMIT       :DerivedLimit 100
                #OUTER_LIMIT       :DerivedLimit #INNER_LIMIT
                :OptUnusedBox      :Option(:UnusedOptInner)
                :OptUsedBox        :Option(:UsedOptInner)
                :EitherBox         :Either(:LeftUsed :RightUnused)
                :BoundedEmptySeq   { #maxSize #SEQ_CAP } :Seq(:UnusedSeqElem)
                :BoundedEmptyMap   { #maxSize #MAP_CAP } :Map(:UnusedMapKey :UnusedMapVal)
                :Envelope          :Tuple(
                  :OptUnusedBox
                  :OptUsedBox
                  :EitherBox
                  :BoundedEmptySeq
                  :BoundedEmptyMap
                  :BaseLimit
                )
              }
              :type :Envelope
              :body (
                #None
                7
                #Left "ok"
                []
                {}
                #OUTER_LIMIT
              )
            }
            """;
        PsiFile file = myFixture.configureByText("pruning_matrix.ops.stvn", docSrc);
        List<StvnNamespaceSymbolEntry> typeEntries = StvnNamespaceSymbolCollector.collectSymbols(file, StvnNamespaceScope.TYPE);
        List<StvnNamespaceSymbolEntry> bodyEntries = StvnNamespaceSymbolCollector.collectSymbols(file, StvnNamespaceScope.BODY);

        // Static :type includes all uninstantiated inner types, excludes body-only #OUTER_LIMIT / #INNER_LIMIT / :DerivedLimit
        assertNotNull(findByName(typeEntries, ":UnusedOptInner"));
        assertNotNull(findByName(typeEntries, ":RightUnused"));
        assertNotNull(findByName(typeEntries, ":UnusedSeqElem"));
        assertNotNull(findByName(typeEntries, ":UnusedMapKey"));
        assertNotNull(findByName(typeEntries, ":UnusedMapVal"));
        assertNull(findByName(typeEntries, ":DerivedLimit"));

        // Instantiated :body prunes #None inner type, unchosen :Either right branch, and 0-element [] / {} payload types
        assertNotNull(findByName(bodyEntries, ":Envelope"));
        assertNotNull(findByName(bodyEntries, ":OptUnusedBox"));
        assertNull("#None on :Option(:UnusedOptInner) must not instantiate :UnusedOptInner",
            findByName(bodyEntries, ":UnusedOptInner"));
        assertNotNull(findByName(bodyEntries, ":OptUsedBox"));
        assertNotNull(findByName(bodyEntries, ":UsedOptInner"));
        assertNotNull(findByName(bodyEntries, ":EitherBox"));
        assertNotNull(findByName(bodyEntries, ":LeftUsed"));
        assertNull("#Left on :Either(:LeftUsed :RightUnused) must not instantiate :RightUnused",
            findByName(bodyEntries, ":RightUnused"));

        // Empty [] and {} record outer collection nominal types + outer facet #CONSTs, but NOT 0-element payload types!
        assertNotNull(findByName(bodyEntries, ":BoundedEmptySeq"));
        assertNotNull(findByName(bodyEntries, "#SEQ_CAP"));
        assertNull("Empty [] must not instantiate :UnusedSeqElem", findByName(bodyEntries, ":UnusedSeqElem"));

        assertNotNull(findByName(bodyEntries, ":BoundedEmptyMap"));
        assertNotNull(findByName(bodyEntries, "#MAP_CAP"));
        assertNull("Empty {} must not instantiate :UnusedMapKey", findByName(bodyEntries, ":UnusedMapKey"));
        assertNull("Empty {} must not instantiate :UnusedMapVal", findByName(bodyEntries, ":UnusedMapVal"));

        // Referenced #OUTER_LIMIT records #OUTER_LIMIT, transitive #INNER_LIMIT, and Law-2 derived :DerivedLimit -> :BaseLimit
        assertNotNull(findByName(bodyEntries, "#OUTER_LIMIT"));
        assertNotNull(findByName(bodyEntries, "#INNER_LIMIT"));
        assertNotNull(findByName(bodyEntries, ":DerivedLimit"));
        assertNotNull(findByName(bodyEntries, ":BaseLimit"));

        // State B broken-buffer fallback: introduce a Pass 2 suspender (:defs duplicate) while keeping :body intact
        String stateBSrc = docSrc.replace(
            ":Envelope          :Tuple(",
            ":BrokenTrap        { } :Int\n                :Envelope          :Tuple("
        );
        PsiFile stateBFile = myFixture.configureByText("pruning_matrix_state_b.ops.stvn", stateBSrc);
        List<StvnNamespaceSymbolEntry> stateBBody = StvnNamespaceSymbolCollector.collectSymbols(
            stateBFile,
            StvnNamespaceScope.BODY
        );
        assertNull("State B PSI fallback must still prune #None :UnusedOptInner",
            findByName(stateBBody, ":UnusedOptInner"));
        assertNull("State B PSI fallback must still prune unchosen :RightUnused",
            findByName(stateBBody, ":RightUnused"));
        assertNull("State B PSI fallback must still prune empty [] :UnusedSeqElem",
            findByName(stateBBody, ":UnusedSeqElem"));
        assertNotNull("State B PSI fallback must retain #OUTER_LIMIT", findByName(stateBBody, "#OUTER_LIMIT"));
        assertNotNull("State B PSI fallback must retain #INNER_LIMIT", findByName(stateBBody, "#INNER_LIMIT"));
        assertNotNull("State B PSI fallback must retain :DerivedLimit", findByName(stateBBody, ":DerivedLimit"));
    }

    /**
     * Target 1: Proves zero-pre-scan {@code O(prefix)} saturation short-circuiting on a 2,000-element
     * {@code :Seq} (unimported implicit Prelude constants never block early saturation, while a lexical
     * {@code :defs} {@code #CONST} carrying a derived {@code :SubBrand} keeps saturation open until touched).
     */
    public void testTarget1_ZeroPreScanSaturationShortCircuitsPrefixOfLargeCollectionAndWaitsForSubtypeConst() {
        StringBuilder earlyElems = new StringBuilder();
        earlyElems.append("  #1 \"hello\"\n");
        earlyElems.append("  #2 #C_VAL\n");
        for (int i = 0; i < 1998; i++) {
            earlyElems.append("  #1 \"tail_").append(i).append("\"\n");
        }
        String earlySatDoc = """
            {
              :meta {
                #name "early_saturation"
                #domain "perf"
                #kind #BODY
              }
              :defs {
                :StrBranch :String
                :IntBranch :Int
                #C_VAL     :IntBranch 42
                :Item      :Union(:StrBranch :IntBranch)
                :ItemSeq   :Seq(:Item)
              }
              :type :ItemSeq
              :body [
            """ + earlyElems + """
              ]
            }
            """;
        PsiFile earlyFile = myFixture.configureByText("early_saturation.perf.stvn", earlySatDoc);
        AtomicLong earlySteps = new AtomicLong();
        var earlySnap = StvnNamespaceSymbolCollector.collectSnapshot(
            getProject(),
            earlyFile,
            TimeUnit.SECONDS.toNanos(5),
            500,
            earlySteps
        );
        assertFalse(earlySnap.bodyClosureTimedOut());
        assertEquals(5, earlySnap.entriesByScope().get(StvnNamespaceScope.BODY).size());
        assertTrue(
            "Expected O(prefix) saturation in < 60 walker steps across 2,000 elements, got: " + earlySteps.get(),
            earlySteps.get() < 60L
        );

        // Place a :defs #SUB_CONST (:SubInt -> :IntBranch, where :SubInt is NOT in :type closure) at index 250:
        // remainingCeiling contains #SUB_CONST, so walker must scan to index 250, record both #SUB_CONST and :SubInt,
        // and then short-circuit before scanning the remaining 1,750 elements!
        StringBuilder delayedElems = new StringBuilder();
        for (int i = 0; i < 250; i++) {
            delayedElems.append("  #1 \"head_").append(i).append("\"\n");
        }
        delayedElems.append("  #2 #SUB_CONST\n");
        for (int i = 0; i < 1749; i++) {
            delayedElems.append("  #1 \"after_").append(i).append("\"\n");
        }
        String delayedSatDoc = """
            {
              :meta {
                #name "delayed_saturation"
                #domain "perf"
                #kind #BODY
              }
              :defs {
                :StrBranch :String
                :IntBranch :Int
                :SubInt    { #minIncl 0 } :IntBranch
                #SUB_CONST :SubInt 99
                :Item      :Union(:StrBranch :IntBranch)
                :ItemSeq   :Seq(:Item)
              }
              :type :ItemSeq
              :body [
            """ + delayedElems + """
              ]
            }
            """;
        PsiFile delayedFile = myFixture.configureByText("delayed_saturation.perf.stvn", delayedSatDoc);
        AtomicLong delayedSteps = new AtomicLong();
        var delayedSnap = StvnNamespaceSymbolCollector.collectSnapshot(
            getProject(),
            delayedFile,
            TimeUnit.SECONDS.toNanos(5),
            500,
            delayedSteps
        );
        List<StvnNamespaceSymbolEntry> delayedBody = delayedSnap.entriesByScope().get(StvnNamespaceScope.BODY);
        assertNotNull("Derived #SUB_CONST at index 250 must be recorded", findByName(delayedBody, "#SUB_CONST"));
        assertNotNull("Derived :SubInt spine on #SUB_CONST must be recorded before short-circuit",
            findByName(delayedBody, ":SubInt"));
        assertTrue(
            "Walker must not short-circuit before reaching #SUB_CONST at index 250 (> 1500 steps), got: "
                + delayedSteps.get(),
            delayedSteps.get() > 1500L
        );
        assertTrue(
            "Walker must short-circuit immediately after index 250 (< 2500 steps vs ~14,000 full-scan steps), got: "
                + delayedSteps.get(),
            delayedSteps.get() < 2500L
        );
    }

    /**
     * Target 1: Verifies {@code bodyClosureTimeoutMs} clamping, deterministic timeout fallback sound upper bound
     * (zero false negatives on unscanned tail {@code #CONST}s and their nominal spines), and Row 2 STE notice + tooltip.
     *
     * @throws Exception if async UI analysis times out
     */
    public void testTarget1_BodyClosureTimeoutFallbackEmitsSoundUpperBoundClampsSettingsAndRendersSteBanner()
            throws Exception {
        var projSettings = StvnProjectSettings.getInstance(getProject());
        int prevTimeout = projSettings.getBodyClosureTimeoutMs();
        var disposable = Disposer.newDisposable("BodyTimeoutFallbackTest");
        try {
            assertEquals(50, StvnProjectSettings.clampBodyClosureTimeoutMs(5));
            assertEquals(500, StvnProjectSettings.clampBodyClosureTimeoutMs(500));
            assertEquals(30_000, StvnProjectSettings.clampBodyClosureTimeoutMs(99_999));

            var loadedState = new StvnProjectSettings.State();
            loadedState.bodyClosureTimeoutMs = 10;
            projSettings.loadState(loadedState);
            assertEquals(50, projSettings.getBodyClosureTimeoutMs());
            projSettings.setBodyClosureTimeoutMs(350);
            assertEquals(350, projSettings.getBodyClosureTimeoutMs());

            String timeoutDoc = """
                {
                  :meta {
                    #name "timeout_fallback"
                    #domain "ops"
                    #kind #BODY
                  }
                  :defs {
                    :UnusedUnionBranch :Boolean
                    :BaseScore         :Int
                    :DerivedScore      { #minIncl 0 } :BaseScore
                    #TAIL_SCORE        :DerivedScore 10
                    :Payload           :Union(:UnusedUnionBranch :BaseScore)
                  }
                  :type :Payload
                  :body #2 #TAIL_SCORE
                }
                """;
            PsiFile file = myFixture.configureByText("timeout_fallback.ops.stvn", timeoutDoc);

            var ui = StvnNamespaceBrowserPopup.createBrowserContent(
                getProject(),
                file,
                StvnNamespaceScope.BODY,
                disposable,
                null,
                0L
            );
            ui.waitForAnalysis(5, TimeUnit.SECONDS);

            var snap = ui.analysisFuture().get();
            assertTrue(snap.bodyClosureTimedOut());
            assertEquals(350, snap.bodyClosureTimeoutMs());

            List<StvnNamespaceSymbolEntry> fallbackRows = ui.tableModel().getItems();
            assertNotNull("Fallback must retain Option A :UnusedUnionBranch", findByName(fallbackRows, ":UnusedUnionBranch"));
            assertNotNull("Fallback must retain Option A :BaseScore", findByName(fallbackRows, ":BaseScore"));
            assertNotNull("Fallback must retain Option A :Payload", findByName(fallbackRows, ":Payload"));
            assertNotNull("Fallback must include :defs #TAIL_SCORE (0 false negatives)",
                findByName(fallbackRows, "#TAIL_SCORE"));
            assertNotNull("Fallback must include #TAIL_SCORE nominal spine :DerivedScore",
                findByName(fallbackRows, ":DerivedScore"));

            assertTrue(
                "Row 2 Scope summary must display STE timeout notice: " + ui.fullScopeSummaryText(),
                ui.fullScopeSummaryText().contains("; 350 ms limit reached \u2014 conservative upper bound")
            );
            String expectedTooltip = StvnBundle.message("stvn.browser.header.body.timeout.tooltip", "350");
            assertEquals(expectedTooltip, ui.headerLabel().getToolTipText());
            assertEquals(expectedTooltip, ui.scopeSummaryPrefixLabel().getToolTipText());

            // Switching to :type clears the :body timeout tooltip and notice
            ui.scopeButtons().get(StvnNamespaceScope.TYPE).doClick();
            assertFalse(ui.fullScopeSummaryText().contains("limit reached"));
            assertNull(ui.headerLabel().getToolTipText());
            assertNull(ui.scopeSummaryPrefixLabel().getToolTipText());
        } finally {
            projSettings.setBodyClosureTimeoutMs(prevTimeout);
            Disposer.dispose(disposable);
        }
    }

    /**
     * Target 2 + Guard 2: Verifies Option A ({@code Root :type Schema Closure}) vs. Option B
     * ({@code Direct :type References Only}, including direct inline facet {@code #CONST} completeness),
     * {@code Alt+D} shortcut and {@code SearchTextField} mnemonic guard, settings persistence in
     * {@link StvnConfigurable}, and {@code :body} ceiling independence from Option B.
     *
     * @throws Exception if async UI analysis times out
     */
    public void testTarget2_DirectTypeReferencesOnlyOptionBInlineFacetConstAltDShortcutAndConfigurablePersistence()
            throws Exception {
        var projSettings = StvnProjectSettings.getInstance(getProject());
        boolean prevDirectDefault = projSettings.isDefaultDirectTypeReferencesOnly();
        int prevTimeout = projSettings.getBodyClosureTimeoutMs();
        var disposable = Disposer.newDisposable("DirectTypeModeTest");
        try {
            // 1. Guard 2: Inline composite + inline facet #CONST in :type { #maxSize #LIM } :Map(:KeyType :ValUnion)
            String inlineCompositeDoc = """
                {
                  :meta {
                    #name "direct_type_inline"
                    #domain "ops"
                    #kind #BODY
                  }
                  :defs {
                    :InnerLeafA :Int
                    :InnerLeafB :Boolean
                    :KeyType    :String
                    :ValUnion   :Union(:InnerLeafA :InnerLeafB)
                    #LIM        :Int 32
                  }
                  :type { #maxSize #LIM } :Map(:KeyType :ValUnion)
                  :body { ["k" 7] }
                }
                """;
            PsiFile inlineFile = myFixture.configureByText("direct_type_inline.ops.stvn", inlineCompositeDoc);

            List<StvnNamespaceSymbolEntry> optionA = StvnNamespaceSymbolCollector.collectSymbols(
                inlineFile,
                StvnNamespaceScope.TYPE
            );
            List<StvnNamespaceSymbolEntry> optionB = StvnNamespaceSymbolCollector.collectDirectTypeSymbols(inlineFile);
            assertEquals("Option A must expand :InnerLeafA and :InnerLeafB (5 symbols)", 5, optionA.size());
            assertEquals("Option B must list strictly #LIM, :KeyType, and :ValUnion (3 symbols): " + optionB,
                3, optionB.size());
            assertNotNull(findByName(optionB, "#LIM"));
            assertNotNull(findByName(optionB, ":KeyType"));
            assertNotNull(findByName(optionB, ":ValUnion"));
            assertNull("Option B must not expand :ValUnion's inner :InnerLeafA", findByName(optionB, ":InnerLeafA"));
            assertNull("Option B must not expand :ValUnion's inner :InnerLeafB", findByName(optionB, ":InnerLeafB"));

            // 2. Live Alt+D toggle, scope-aware enablement/tooltips, and SearchTextField Alt+D consume guard
            myFixture.addFileToProject("json_mode/rfc8259_json.json_schema.stvn_d", RFC8259_JSON_SCHEMA);
            PsiFile jsonFile = myFixture.addFileToProject("json_mode/post_6_json_in_stvn.json.stvn_i", POST_6_JSON_FULL_PAYLOAD);

            projSettings.setDefaultDirectTypeReferencesOnly(false);
            var ui = StvnNamespaceBrowserPopup.createBrowserContent(
                getProject(),
                jsonFile,
                StvnNamespaceScope.DEFS,
                disposable
            );
            ui.waitForAnalysis(5, TimeUnit.SECONDS);

            assertFalse("Alt+D checkbox must default to unchecked (Option A)", ui.directTypeOnlyCheckBox().isSelected());
            assertFalse("Alt+D checkbox must be disabled when Scope: :defs is active", ui.directTypeOnlyCheckBox().isEnabled());
            assertEquals(
                StvnNamespaceBrowserPopup.resolveDirectTypeCheckboxTooltip(true, false),
                ui.directTypeOnlyCheckBox().getToolTipText()
            );
            // Pressing Alt+D while on :defs is a safe no-op
            firePopupAction(ui.toggleDirectTypeOnlyAction());
            assertFalse(ui.directTypeOnlyCheckBox().isSelected());

            // Switch to :type -> checkbox enables with Option A (8 symbols)
            ui.scopeButtons().get(StvnNamespaceScope.TYPE).doClick();
            assertTrue(ui.directTypeOnlyCheckBox().isEnabled());
            assertEquals(
                StvnNamespaceBrowserPopup.resolveDirectTypeCheckboxTooltip(true, true),
                ui.directTypeOnlyCheckBox().getToolTipText()
            );
            assertEquals(8, ui.tableModel().getRowCount());
            assertTrue(ui.fullScopeSummaryText().contains("Root :type Schema Closure (8 symbols)"));

            // Toggle Option B via Alt+D -> 1 symbol (:JsonValue) + updated subtitle!
            firePopupAction(ui.toggleDirectTypeOnlyAction());
            assertTrue(ui.directTypeOnlyCheckBox().isSelected());
            assertEquals(1, ui.tableModel().getRowCount());
            assertEquals(":JsonValue", ui.tableModel().getItem(0).name());
            assertTrue(ui.fullScopeSummaryText().contains("Direct :type References Only (1 symbols)"));

            // Verify Alt+D keyTyped on focused SearchTextField is consumed and never inserts 'd' or '∂'
            var editor = ui.filterField().getTextEditor();
            for (char ch : new char[]{'d', 'D', '\u2202', '\u00CE'}) {
                KeyEvent altTyped = new KeyEvent(
                    editor,
                    KeyEvent.KEY_TYPED,
                    0L,
                    InputEvent.ALT_DOWN_MASK,
                    KeyEvent.VK_UNDEFINED,
                    ch
                );
                for (KeyListener kl : editor.getKeyListeners()) {
                    kl.keyTyped(altTyped);
                }
                assertTrue("Alt+" + ch + " must be consumed on SearchTextField", altTyped.isConsumed());
            }
            assertEquals("", ui.filterField().getText());

            // Critical Invariant: switching to :body while Alt+D is checked still uses Option A for :body closure (8 symbols)
            ui.scopeButtons().get(StvnNamespaceScope.BODY).doClick();
            assertFalse(ui.directTypeOnlyCheckBox().isEnabled());
            assertTrue("Alt+D selection state is preserved while disabled on :body", ui.directTypeOnlyCheckBox().isSelected());
            assertEquals(8, ui.tableModel().getRowCount());

            // 3. .stvn_d schema module disables Alt+D with noTypeSection tooltip
            PsiFile defsOnlyFile = myFixture.configureByText("only_defs.json_schema.stvn_d", RFC8259_JSON_SCHEMA);
            var defsUi = StvnNamespaceBrowserPopup.createBrowserContent(
                getProject(),
                defsOnlyFile,
                StvnNamespaceScope.DEFS,
                disposable
            );
            defsUi.waitForAnalysis(5, TimeUnit.SECONDS);
            assertFalse(defsUi.directTypeOnlyCheckBox().isEnabled());
            assertEquals(
                StvnBundle.message("stvn.browser.directType.tooltip.noTypeSection"),
                defsUi.directTypeOnlyCheckBox().getToolTipText()
            );

            // 4. StvnConfigurable round-trip persistence for defaultDirectTypeReferencesOnly and bodyClosureTimeoutMs
            var configurable = new StvnConfigurable(getProject());
            JComponent settingsRoot = configurable.createComponent();
            assertNotNull(settingsRoot);
            JPanel browserGroup = findTitledPanel(settingsRoot, "Namespace Dependencies Browser");
            assertNotNull(browserGroup);

            JCheckBox directDefaultCb = findCheckBoxByText(
                browserGroup,
                StvnBundle.message("stvn.settings.browser.directTypeDefault.checkbox")
            );
            List<JBIntSpinner> spinners = new ArrayList<>();
            collectSpinners(browserGroup, spinners);
            assertNotNull(directDefaultCb);
            assertEquals("Expected 2 JBIntSpinners (suffix length + :body timeout)", 2, spinners.size());
            JBIntSpinner timeoutSpinner = spinners.get(1);
            assertEquals(500, timeoutSpinner.getNumber());
            assertEquals(50, timeoutSpinner.getMin());
            assertEquals(30_000, timeoutSpinner.getMax());

            directDefaultCb.setSelected(true);
            timeoutSpinner.setNumber(1250);
            assertTrue(configurable.isModified());
            configurable.apply();
            assertFalse(configurable.isModified());
            assertTrue(projSettings.isDefaultDirectTypeReferencesOnly());
            assertEquals(1250, projSettings.getBodyClosureTimeoutMs());

            // New browser popup initializes Alt+D checked from persisted setting!
            var uiFromDefault = StvnNamespaceBrowserPopup.createBrowserContent(
                getProject(),
                jsonFile,
                StvnNamespaceScope.TYPE,
                disposable
            );
            uiFromDefault.waitForAnalysis(5, TimeUnit.SECONDS);
            assertTrue(uiFromDefault.directTypeOnlyCheckBox().isSelected());
            assertEquals(1, uiFromDefault.tableModel().getRowCount());

            directDefaultCb.setSelected(false);
            timeoutSpinner.setNumber(750);
            assertTrue(configurable.isModified());
            configurable.reset();
            assertFalse(configurable.isModified());
            assertTrue(directDefaultCb.isSelected());
            assertEquals(1250, timeoutSpinner.getNumber());
            configurable.disposeUIResources();
        } finally {
            projSettings.setDefaultDirectTypeReferencesOnly(prevDirectDefault);
            projSettings.setBodyClosureTimeoutMs(prevTimeout);
            Disposer.dispose(disposable);
        }
    }

    /**
     * Target 3: Verifies unified constructive {@code Use Depth} and strict in-place vertical subset order
     * invariance across {@code :defs}, {@code :type} (Option A &amp; Option B), {@code :body}, and
     * {@code Alt+P} Prelude toggling (even when {@code :defs} declares composite types physically above leaf types).
     *
     * @throws Exception if async UI analysis times out
     */
    public void testTarget3_UnifiedConstructiveUseDepthAndInPlaceVerticalSubsetOrderAcrossAllScopesAndToggles()
            throws Exception {
        // Author composite :JsonValue and :Envelope physically ABOVE leaf types in :defs to verify canonical ascending Use Depth!
        String reverseDeclaredDoc = """
            {
              :meta {
                #name "reverse_order_stability"
                #domain "json"
                #kind #BODY
              }
              :defs {
                :RootChoice  :Union(:UnusedNull :LeafStr :NestedPair)
                :NestedPair  :Tuple(:LeafStr :LeafInt)
                #UNUSED_C    :LeafInt 9
                #USED_C      :LeafInt 5
                :UnusedNull  :Enum[#NULL]
                :LeafStr     :String
                :LeafInt     :Int
              }
              :type :RootChoice
              :body #3 ("alpha" #USED_C)
            }
            """;
        PsiFile file = myFixture.configureByText("reverse_order_stability.json.stvn", reverseDeclaredDoc);
        var disposable = Disposer.newDisposable("UnifiedOrderStabilityTest");
        try {
            var ui = StvnNamespaceBrowserPopup.createBrowserContent(
                getProject(),
                file,
                StvnNamespaceScope.DEFS,
                disposable
            );
            ui.waitForAnalysis(5, TimeUnit.SECONDS);

            List<StvnNamespaceSymbolEntry> defsRows = List.copyOf(ui.tableModel().getItems());
            assertAscendingUseDepth(defsRows);

            ui.scopeButtons().get(StvnNamespaceScope.TYPE).doClick();
            List<StvnNamespaceSymbolEntry> typeARows = List.copyOf(ui.tableModel().getItems());
            assertAscendingUseDepth(typeARows);
            assertExactVerticalSubsequenceWithIdenticalDepths(defsRows, typeARows);

            firePopupAction(ui.toggleDirectTypeOnlyAction());
            List<StvnNamespaceSymbolEntry> typeBRows = List.copyOf(ui.tableModel().getItems());
            assertEquals(1, typeBRows.size());
            assertExactVerticalSubsequenceWithIdenticalDepths(typeARows, typeBRows);
            firePopupAction(ui.toggleDirectTypeOnlyAction());

            ui.scopeButtons().get(StvnNamespaceScope.BODY).doClick();
            List<StvnNamespaceSymbolEntry> bodyRows = List.copyOf(ui.tableModel().getItems());
            assertAscendingUseDepth(bodyRows);
            assertNull(":UnusedNull must be pruned in :body", findByName(bodyRows, ":UnusedNull"));
            assertNull("#UNUSED_C must be pruned in :body", findByName(bodyRows, "#UNUSED_C"));
            assertNotNull(findByName(bodyRows, "#USED_C"));
            assertExactVerticalSubsequenceWithIdenticalDepths(defsRows, bodyRows);

            // Toggle Alt+P (Show Standard Library Prelude) ON across :defs and :body -> stays ascending and subsequence-invariant!
            ui.scopeButtons().get(StvnNamespaceScope.DEFS).doClick();
            firePopupAction(ui.togglePreludeAction());
            List<StvnNamespaceSymbolEntry> defsWithPrelude = List.copyOf(ui.tableModel().getItems());
            assertAscendingUseDepth(defsWithPrelude);
            assertExactVerticalSubsequenceWithIdenticalDepths(defsWithPrelude, defsRows);

            ui.scopeButtons().get(StvnNamespaceScope.BODY).doClick();
            List<StvnNamespaceSymbolEntry> bodyWithPrelude = List.copyOf(ui.tableModel().getItems());
            assertAscendingUseDepth(bodyWithPrelude);
            assertExactVerticalSubsequenceWithIdenticalDepths(defsWithPrelude, bodyWithPrelude);
            assertExactVerticalSubsequenceWithIdenticalDepths(bodyWithPrelude, bodyRows);
        } finally {
            Disposer.dispose(disposable);
        }
    }

    /**
     * Target 4 + Guard 3: Verifies that initial {@code Ctrl+Alt+N} open automatically applies the center-preserving
     * {@code Alt+Shift+R} water-fill column and window fit (displaying all 5 columns of
     * {@code post_6_json_in_stvn.json.stvn_i} unclipped with {@code 0} horizontal overflow), and preserves
     * {@code >= 12 px} Row 2 separation without clipping {@code Direct :type references only (Alt+D)} on compact
     * 1-symbol schemas and timed-out {@code :body} banners.
     *
     * @throws Exception if async UI analysis times out
     */
    public void testTarget4_InitialCtrlAltNOpenAutoAppliesCenterPreservingWaterFillAndGuard3Row2WidthFloor()
            throws Exception {
        myFixture.addFileToProject("autofit/rfc8259_json.json_schema.stvn_d", RFC8259_JSON_SCHEMA);
        PsiFile jsonFile = myFixture.addFileToProject("autofit/post_6_json_in_stvn.json.stvn_i", POST_6_JSON_FULL_PAYLOAD);

        var disposable = Disposer.newDisposable("InitialAutoWaterFillTest");
        try {
            // 1. Reproduce initial centered 920x440 open on 1920x1080 screen (center = (960, 540))
            JPanel outerPopupMock = new JPanel(new BorderLayout());
            outerPopupMock.setBorder(JBUI.Borders.empty(6, 6, 8, 6));
            JPanel mockCaptionBar = new JPanel();
            mockCaptionBar.setPreferredSize(new Dimension(400, JBUI.scale(44)));
            outerPopupMock.add(mockCaptionBar, BorderLayout.NORTH);

            AtomicReference<Rectangle> windowBoundsRef = new AtomicReference<>(new Rectangle(500, 320, 920, 440));
            Rectangle screen1920 = new Rectangle(0, 0, 1920, 1080);
            var uiHolder = new StvnNamespaceBrowserPopup.BrowserContent[1];

            Runnable layoutHierarchy = () -> {
                var activeUi = uiHolder[0];
                if (activeUi == null) {
                    return;
                }
                Rectangle b = windowBoundsRef.get();
                outerPopupMock.setBounds(0, 0, b.width, b.height);
                doLayoutRecursively(outerPopupMock);
                JTableHeader th = activeUi.table().getTableHeader();
                if (th != null) {
                    th.setSize(
                        Math.max(th.getWidth(), th.getPreferredSize().width),
                        Math.max(28, th.getPreferredSize().height)
                    );
                    th.doLayout();
                }
                activeUi.table().setSize(activeUi.table().getPreferredSize());
                activeUi.table().doLayout();
            };

            StvnNamespaceBrowserPopup.PopupWindowBridge bridge = new StvnNamespaceBrowserPopup.PopupWindowBridge() {
                @Override
                public @Nullable Rectangle getCurrentBounds() {
                    return windowBoundsRef.get();
                }

                @Override
                public Rectangle getUsableScreenBounds(Point anchorScreenPoint) {
                    return screen1920;
                }

                @Override
                public void applyBounds(Rectangle targetBounds) {
                    windowBoundsRef.set(targetBounds);
                    layoutHierarchy.run();
                }
            };

            var ui = StvnNamespaceBrowserPopup.createBrowserContent(
                getProject(),
                jsonFile,
                StvnNamespaceScope.BODY,
                disposable,
                bridge
            );
            uiHolder[0] = ui;
            outerPopupMock.add(ui.panel(), BorderLayout.CENTER);
            layoutHierarchy.run();

            ui.waitForAnalysis(5, TimeUnit.SECONDS);
            ui.performInitialAutoFitIfReady();
            layoutHierarchy.run();

            assertTrue("Initial auto-fit latch must fire automatically on open", ui.initialAutoFitApplied().get());
            Rectangle autoFittedBounds = windowBoundsRef.get();
            assertTrue(
                "Popup width (" + autoFittedBounds.width + ") must automatically expand beyond initial 920px",
                autoFittedBounds.width > 920
            );
            int fittedCenterX = autoFittedBounds.x + autoFittedBounds.width / 2;
            int fittedCenterY = autoFittedBounds.y + autoFittedBounds.height / 2;
            assertTrue("Initial auto-fit must preserve horizontal screen center (960 +- 2), got: " + fittedCenterX,
                Math.abs(fittedCenterX - 960) <= 2);
            assertTrue("Initial auto-fit must preserve vertical screen center (540 +- 2), got: " + fittedCenterY,
                Math.abs(fittedCenterY - 540) <= 2);

            JViewport viewport = ui.scrollPane().getViewport();
            Dimension extent = viewport.getExtentSize();
            int totalColsWidth = ui.columnManager().computeTotalColumnsWidth();
            assertTrue(
                "All 5 columns (" + totalColsWidth + ") must fit inside viewport width (" + extent.width
                    + ") with 0 horizontal scrollbar overflow",
                totalColsWidth <= extent.width
            );
            Rectangle useDepthRect = ui.table().getCellRect(0, 4, true);
            assertTrue(
                "Use Depth right edge (" + (useDepthRect.x + useDepthRect.width)
                    + ") must be 100% visible inside viewport (" + extent.width + ")",
                useDepthRect.x + useDepthRect.width <= extent.width
            );
            assertTrue(ui.columnManager().areAllUnlockedColumnsRightSized());

            // Verify 0 cells are ellipsized across all 8 rows and all 5 columns on 1920x1080!
            for (int row = 0; row < ui.table().getRowCount(); row++) {
                for (int col = 0; col < ui.table().getColumnCount(); col++) {
                    JLabel cellLabel = prepareCellLabel(ui.table(), row, col);
                    assertFalse(
                        "Cell (" + row + ", " + col + ") must not be ellipsized on initial open: " + cellLabel.getText(),
                        cellLabel.getText().contains("\u2026")
                    );
                    assertNull(cellLabel.getToolTipText());
                }
            }

            // 2. Guard 3: Compact 1-symbol schema with timed-out :body Row 2 banner never clips or overlaps Alt+D checkbox
            PsiFile compactFile = myFixture.configureByText("compact_row2.stvn", """
                {
                  :defs { :X :Int }
                  :type :X
                  :body 1
                }
                """);
            JPanel compactOuter = new JPanel(new BorderLayout());
            compactOuter.setBorder(JBUI.Borders.empty(6, 6, 8, 6));
            AtomicReference<Rectangle> compactBoundsRef = new AtomicReference<>(new Rectangle(500, 320, 620, 300));
            var compactHolder = new StvnNamespaceBrowserPopup.BrowserContent[1];
            Runnable layoutCompact = () -> {
                var cUi = compactHolder[0];
                if (cUi == null) {
                    return;
                }
                Rectangle b = compactBoundsRef.get();
                compactOuter.setBounds(0, 0, b.width, b.height);
                doLayoutRecursively(compactOuter);
            };
            StvnNamespaceBrowserPopup.PopupWindowBridge compactBridge = new StvnNamespaceBrowserPopup.PopupWindowBridge() {
                @Override
                public @Nullable Rectangle getCurrentBounds() {
                    return compactBoundsRef.get();
                }

                @Override
                public Rectangle getUsableScreenBounds(Point anchorScreenPoint) {
                    return screen1920;
                }

                @Override
                public void applyBounds(Rectangle targetBounds) {
                    compactBoundsRef.set(targetBounds);
                    layoutCompact.run();
                }
            };
            var compactUi = StvnNamespaceBrowserPopup.createBrowserContent(
                getProject(),
                compactFile,
                StvnNamespaceScope.BODY,
                disposable,
                compactBridge,
                0L
            );
            compactHolder[0] = compactUi;
            compactOuter.add(compactUi.panel(), BorderLayout.CENTER);
            layoutCompact.run();

            compactUi.waitForAnalysis(5, TimeUnit.SECONDS);
            compactUi.performInitialAutoFitIfReady();
            layoutCompact.run();

            JPanel row2 = (JPanel) compactUi.northPanel().getComponent(2);
            JPanel row2West = (JPanel) ((BorderLayout) row2.getLayout()).getLayoutComponent(BorderLayout.WEST);
            int westRightEdge = row2West.getX() + row2West.getWidth();
            int eastLeftEdge = compactUi.directTypeOnlyCheckBox().getX();
            assertTrue(
                "Row 2 must maintain >= 12px horizontal separation between summary label (" + westRightEdge
                    + ") and Alt+D checkbox (" + eastLeftEdge + ")",
                eastLeftEdge - westRightEdge >= JBUI.scale(12)
            );
            assertTrue(
                "Alt+D checkbox must fit 100% within Row 2 width without clipping",
                compactUi.directTypeOnlyCheckBox().getX() + compactUi.directTypeOnlyCheckBox().getWidth() <= row2.getWidth()
            );
        } finally {
            Disposer.dispose(disposable);
        }
    }

    private static @Nullable StvnNamespaceSymbolEntry findByName(
        List<StvnNamespaceSymbolEntry> entries,
        String targetName
    ) {
        for (StvnNamespaceSymbolEntry entry : entries) {
            if (targetName.equals(entry.name())) {
                return entry;
            }
        }
        return null;
    }

    private static void assertAscendingUseDepth(List<StvnNamespaceSymbolEntry> rows) {
        int prevDepth = -1;
        for (StvnNamespaceSymbolEntry row : rows) {
            assertTrue(
                "Use Depth must be monotonically non-decreasing: saw " + row.useDepth()
                    + " after " + prevDepth + " in " + rows,
                row.useDepth() >= prevDepth
            );
            prevDepth = row.useDepth();
        }
    }

    private static void assertExactVerticalSubsequenceWithIdenticalDepths(
        List<StvnNamespaceSymbolEntry> superset,
        List<StvnNamespaceSymbolEntry> subset
    ) {
        int superIdx = 0;
        for (StvnNamespaceSymbolEntry subEntry : subset) {
            boolean matched = false;
            while (superIdx < superset.size()) {
                StvnNamespaceSymbolEntry candidate = superset.get(superIdx++);
                if (candidate.name().equals(subEntry.name())
                        && candidate.source().equals(subEntry.source())
                        && candidate.upstreamTarget().equals(subEntry.upstreamTarget())) {
                    assertEquals(
                        "Symbol '" + subEntry.name() + "' must carry identical Use Depth across scopes",
                        candidate.useDepth(),
                        subEntry.useDepth()
                    );
                    matched = true;
                    break;
                }
            }
            assertTrue(
                "Subset row '" + subEntry.name() + "' broke relative vertical order of superset!\nSubset: "
                    + subset + "\nSuperset: " + superset,
                matched
            );
        }
    }

    private static JLabel prepareCellLabel(JTable table, int visualRow, int visualCol) {
        TableCellRenderer renderer = table.getCellRenderer(visualRow, visualCol);
        return (JLabel) table.prepareRenderer(renderer, visualRow, visualCol);
    }

    private static void firePopupAction(AnAction action) {
        AnActionEvent event = TestActionEvent.createTestEvent(action);
        action.update(event);
        if (event.getPresentation().isEnabled()) {
            action.actionPerformed(event);
        }
    }

    private static @Nullable JPanel findTitledPanel(Component root, String expectedTitle) {
        if (root instanceof JPanel panel && panel.getBorder() instanceof TitledBorder tb
                && expectedTitle.equals(tb.getTitle())) {
            return panel;
        }
        if (root instanceof Container container) {
            for (Component child : container.getComponents()) {
                JPanel found = findTitledPanel(child, expectedTitle);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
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

    private static void collectSpinners(Component root, List<JBIntSpinner> out) {
        if (root instanceof JBIntSpinner spinner) {
            out.add(spinner);
            return;
        }
        if (root instanceof Container container) {
            for (Component child : container.getComponents()) {
                collectSpinners(child, out);
            }
        }
    }

    private static void doLayoutRecursively(Component component) {
        component.doLayout();
        if (component instanceof Container container) {
            for (Component child : container.getComponents()) {
                doLayoutRecursively(child);
            }
            container.doLayout();
        }
    }
}
