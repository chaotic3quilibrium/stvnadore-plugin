package org.stvnadore.plugin.validation;

import com.intellij.codeInsight.daemon.impl.HighlightInfo;
import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.codeInsight.intention.IntentionActionDelegate;
import com.intellij.codeInsight.intention.PriorityAction;
import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.codeStyle.CodeStyleManager;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import org.jspecify.annotations.NullMarked;
import org.stvnadore.core.StvnCompilationResult;
import org.stvnadore.core.StvnCompiler;
import org.stvnadore.core.ir.StvnDocument;
import org.stvnadore.plugin.ir.StvnCompiledDocumentCache;
import org.stvnadore.plugin.reference.StvnConstantReference;
import org.stvnadore.plugin.reference.StvnTypeReference;
import org.stvnadore.plugin.settings.StvnSettings;
import org.stvnadore.plugin.validation.quickfix.StvnConsolidateDuplicateUseEntryQuickFix;
import org.stvnadore.plugin.validation.quickfix.StvnRemoveDuplicateUseEntryQuickFix;
import org.stvnadore.psi.TypeKeyword;
import org.stvnadore.psi.ValueKeyword;

import java.util.List;

/**
 * Comprehensive IntelliJ Platform integration test suite verifying
 * {@link StvnConsolidateDuplicateUseEntryQuickFix} across {@code Pass A}
 * ({@link StvnExternalAnnotator}) and {@code Pass B}
 * ({@link StvnFlatDocumentIncludeInspection}), priority coordination with
 * {@link StvnRemoveDuplicateUseEntryQuickFix}, {@code IntentionPreviewInfo.DIFF}
 * non-physical previews, attached {@code //} comment relocation, blank-line
 * collapsing, lexical {@code :package} isolation, and {@code 100%} {@code Ctrl+Alt+L}
 * fixed-point parity across {@code CORE_SOURCE_FORMATTER} and {@code PSI_STRUCTURE_PRESERVING}.
 */
@NullMarked
public final class StvnConsolidateDuplicateUseQuickFixTest extends BasePlatformTestCase {

    private static final String PRIMITIVES_NYSE_STVN_D = String.join("\n",
        "{",
        "  :meta {",
        "    #name   \"primitives\"",
        "    #domain \"nyse\"",
        "    #kind   #DEFS",
        "  }",
        "  :defs {",
        "    :package :com/nyse/primitives {",
        "      :MicCode        { #minSize 4 #maxSize 4 #regex \"^[A-Z]{4}$\" } :String",
        "      :OrderId        { #unsigned #size 64 } :Int",
        "      :SequenceNumber { #unsigned #size 49 } :Int",
        "      :ShareQuantity  { #unsigned } :Int",
        "      :ExecutionPrice :org/stvnadore/prelude/Currency",
        "      :OrderSide      :Enum[#BUY #SELL #CROSS]",
        "      #DEFAULT_MIC    :MicCode \"XNYS\"",
        "    }",
        "  }",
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

    public void testScenario1_EventsStvnDiStripAndConstantAliasConsolidationPassAPassBPreviewAndFixedPoint() {
        myFixture.addFileToProject("primitives.nyse.stvn_d", PRIMITIVES_NYSE_STVN_D);

        String eventsBefore = String.join("\n",
            "{",
            "  :meta {",
            "    #name   \"events\"",
            "    #domain \"nyse\"",
            "    #kind   #DEFS_INCLUDE",
            "  }",
            "  :defs {",
            "    // 1. Ingest primitives module directly",
            "    :include [ \"primitives.nyse.stvn_d\" ]",
            "",
            "    // 2. Scoped Package Enclosure: entries expand to :com/nyse/events/*",
            "    :package :com/nyse/events {",
            "      // In-File Shorthand: strip prefix from types AND constants in this block",
            "      :use [ :com/nyse/primitives { #strip } ]",
            "",
            "      // Explicit Constant Alias: rename imported constant locally",
            "      :use [ :com/nyse/primitives { #DEFAULT_MIC #PRIMARY_EXCHANGE } ]",
            "",
            "      // Monotonic Enum Subtype (Section 4.8): Agency execution strictly excludes #CROSS",
            "      :AgencySide { #filterIncl [#BUY #SELL] } :OrderSide",
            "",
            "      // Local venue constant referencing renamed #PRIMARY_EXCHANGE",
            "      #VENUE_MIC :MicCode #PRIMARY_EXCHANGE",
            "",
            "      // Regulated financial execution tuple",
            "      :ExecutionReport :Tuple(",
            "        :MicCode",
            "        :SequenceNumber",
            "        :OrderId",
            "        :AgencySide",
            "        :ShareQuantity",
            "        :ExecutionPrice",
            "        { #audited } :DateTime",
            "      )",
            "    }",
            "  }",
            "}",
            ""
        );

        String eventsExpectedAfter = String.join("\n",
            "{",
            "  :meta {",
            "    #name   \"events\"",
            "    #domain \"nyse\"",
            "    #kind   #DEFS_INCLUDE",
            "  }",
            "  :defs {",
            "    // 1. Ingest primitives module directly",
            "    :include [ \"primitives.nyse.stvn_d\" ]",
            "",
            "    // 2. Scoped Package Enclosure: entries expand to :com/nyse/events/*",
            "    :package :com/nyse/events {",
            "      // In-File Shorthand: strip prefix from types AND constants in this block",
            "      :use [",
            "        :com/nyse/primitives { #strip } {",
            "          // Explicit Constant Alias: rename imported constant locally",
            "          #DEFAULT_MIC #PRIMARY_EXCHANGE",
            "        }",
            "      ]",
            "",
            "      // Monotonic Enum Subtype (Section 4.8): Agency execution strictly excludes #CROSS",
            "      :AgencySide { #filterIncl [#BUY #SELL] } :OrderSide",
            "",
            "      // Local venue constant referencing renamed #PRIMARY_EXCHANGE",
            "      #VENUE_MIC :MicCode #PRIMARY_EXCHANGE",
            "",
            "      // Regulated financial execution tuple",
            "      :ExecutionReport :Tuple(",
            "        :MicCode",
            "        :SequenceNumber",
            "        :OrderId",
            "        :AgencySide",
            "        :ShareQuantity",
            "        :ExecutionPrice",
            "        { #audited } :DateTime",
            "      )",
            "    }",
            "  }",
            "}",
            ""
        );

        String dupElemText = ":com/nyse/primitives { #DEFAULT_MIC #PRIMARY_EXCHANGE }";
        int expectedDupStart = eventsBefore.indexOf(dupElemText);
        int expectedDupEnd = expectedDupStart + dupElemText.length();
        String expectedE005Desc =
            "Duplicate ':use' target ':com/nyse/primitives' in the same scope; consolidate bindings into a single ':use' entry [stvn-core:E005-DUPLICATE_MODULE_IMPORT]";

        // 1. Pass A (0 inspections): verify E005 span, priority ranking (#1 Consolidate TOP > #2 Remove NORMAL), and DIFF preview
        myFixture.configureByText("events.nyse.stvn_di", eventsBefore);
        List<HighlightInfo> passAE005 = myFixture.doHighlighting().stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.ERROR && expectedE005Desc.equals(h.getDescription()))
            .toList();
        assertEquals("Pass A must emit strictly 1 E005 duplicate-target error", 1, passAE005.size());
        assertEquals(expectedDupStart, passAE005.get(0).getStartOffset());
        assertEquals(expectedDupEnd, passAE005.get(0).getEndOffset());

        myFixture.getEditor().getCaretModel().moveToOffset(expectedDupStart + 4);
        assertConsolidateRankedAheadOfRemove();
        IntentionAction passAConsolidate = myFixture.findSingleIntention(
            StvnConsolidateDuplicateUseEntryQuickFix.QUICK_FIX_NAME
        );
        assertEquals(passAConsolidate.getFamilyName(), passAConsolidate.getText());
        String passAPreview = myFixture.getIntentionPreviewText(passAConsolidate);
        assertEquals(eventsExpectedAfter, passAPreview);
        assertEquals("Preview must never mutate physical document", eventsBefore, myFixture.getEditor().getDocument().getText());

        // 2. Pass B (all 30 inspections): verify count == 1 deduplication, priority ranking, and live 1-click consolidation
        enableAll30StvnInspections();
        PsiFile eventsFile = myFixture.configureByText("events.nyse.stvn_di", eventsBefore);
        List<HighlightInfo> passBE005 = myFixture.doHighlighting().stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.ERROR && expectedE005Desc.equals(h.getDescription()))
            .toList();
        assertEquals("Pass B must emit strictly 1 deduplicated E005 duplicate-target error", 1, passBE005.size());
        assertEquals(expectedDupStart, passBE005.get(0).getStartOffset());
        assertEquals(expectedDupEnd, passBE005.get(0).getEndOffset());

        myFixture.getEditor().getCaretModel().moveToOffset(expectedDupStart + 4);
        assertConsolidateRankedAheadOfRemove();
        IntentionAction passBConsolidate = myFixture.findSingleIntention(
            StvnConsolidateDuplicateUseEntryQuickFix.QUICK_FIX_NAME
        );
        myFixture.launchAction(passBConsolidate);

        String consolidatedText = myFixture.getEditor().getDocument().getText();
        assertEquals(eventsExpectedAfter, consolidatedText);

        // Verify 0 compiler diagnostics and 0 highlight errors after consolidation
        String resolvedPath = StvnCompiledDocumentCache.resolvePhysicalPath(
            eventsFile.getVirtualFile(),
            getProject(),
            consolidatedText
        );
        StvnCompilationResult<StvnDocument> compileRes = StvnCompiler.compileToResult(consolidatedText, resolvedPath);
        assertTrue(
            "Consolidated events.nyse.stvn_di must compile with 0 diagnostics: " + compileRes.diagnostics(),
            compileRes.diagnostics().isEmpty()
        );
        List<HighlightInfo> postFixErrors = myFixture.doHighlighting().stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
            .toList();
        assertTrue("Expected 0 remaining ERROR highlights: " + postFixErrors, postFixErrors.isEmpty());

        // Verify :MicCode, :OrderSide, and #PRIMARY_EXCHANGE resolve cleanly while bare #DEFAULT_MIC is evicted
        int micOff = consolidatedText.indexOf(":MicCode #PRIMARY_EXCHANGE") + 1;
        int orderSideOff = consolidatedText.indexOf(":OrderSide") + 1;
        int primaryExchangeOff = consolidatedText.indexOf("#PRIMARY_EXCHANGE\n\n      // Regulated") + 1;
        PsiElement micKw = eventsFile.findElementAt(micOff).getParent();
        PsiElement orderSideKw = eventsFile.findElementAt(orderSideOff).getParent();
        PsiElement primaryExchangeKw = eventsFile.findElementAt(primaryExchangeOff).getParent();
        assertTrue(micKw instanceof TypeKeyword);
        assertTrue(orderSideKw instanceof TypeKeyword);
        assertTrue(primaryExchangeKw instanceof ValueKeyword);
        assertNotNull(new StvnTypeReference((TypeKeyword) micKw).resolve());
        assertNotNull(new StvnTypeReference((TypeKeyword) orderSideKw).resolve());
        assertNotNull(new StvnConstantReference((ValueKeyword) primaryExchangeKw).resolve());
        assertNull(
            "Bare #DEFAULT_MIC must be evicted from #strip inside :com/nyse/events",
            StvnConstantReference.resolveConstantAtContext(primaryExchangeKw, "#DEFAULT_MIC")
        );

        // Verify 100% Ctrl+Alt+L fixed-point parity across CORE_SOURCE_FORMATTER and PSI_STRUCTURE_PRESERVING
        assertCtrlAltLFixedPoint("events.nyse.stvn_di", eventsExpectedAfter);

        // 3. Comment-free single-alias variant -> renders compact single-line :use [ :pkg { #strip } { #A #B } ]
        String compactBefore = String.join("\n",
            "{",
            "  :meta {",
            "    #name   \"events_compact\"",
            "    #domain \"nyse\"",
            "    #kind   #DEFS_INCLUDE",
            "  }",
            "  :defs {",
            "    :include [ \"primitives.nyse.stvn_d\" ]",
            "    :package :com/nyse/events {",
            "      :use [ :com/nyse/primitives { #strip } ]",
            "      :use [ :com/nyse/primitives { #DEFAULT_MIC #PRIMARY_EXCHANGE } ]",
            "      #VENUE_MIC :MicCode #PRIMARY_EXCHANGE",
            "    }",
            "  }",
            "}",
            ""
        );
        String compactExpected = String.join("\n",
            "{",
            "  :meta {",
            "    #name   \"events_compact\"",
            "    #domain \"nyse\"",
            "    #kind   #DEFS_INCLUDE",
            "  }",
            "  :defs {",
            "    :include [ \"primitives.nyse.stvn_d\" ]",
            "    :package :com/nyse/events {",
            "      :use [ :com/nyse/primitives { #strip } { #DEFAULT_MIC #PRIMARY_EXCHANGE } ]",
            "      #VENUE_MIC :MicCode #PRIMARY_EXCHANGE",
            "    }",
            "  }",
            "}",
            ""
        );
        myFixture.configureByText("events_compact.nyse.stvn_di", compactBefore);
        myFixture.doHighlighting();
        myFixture.getEditor().getCaretModel().moveToOffset(
            compactBefore.indexOf(":com/nyse/primitives { #DEFAULT_MIC") + 3
        );
        myFixture.launchAction(myFixture.findSingleIntention(StvnConsolidateDuplicateUseEntryQuickFix.QUICK_FIX_NAME));
        assertEquals(compactExpected, myFixture.getEditor().getDocument().getText());
        assertCtrlAltLFixedPoint("events_compact.nyse.stvn_di", compactExpected);
    }

    public void testScenario2_ReversedOrderAliasesFirstThenStripInSingleListAndSeparateUseStmts() {
        myFixture.addFileToProject("primitives.nyse.stvn_d", PRIMITIVES_NYSE_STVN_D);
        enableAll30StvnInspections();

        // 2A. Single :use [...] list: { aliases } first, { #strip } second
        String singleListBefore = String.join("\n",
            "{",
            "  :meta {",
            "    #name   \"rev_single\"",
            "    #domain \"nyse\"",
            "    #kind   #DEFS_INCLUDE",
            "  }",
            "  :defs {",
            "    :include [ \"primitives.nyse.stvn_d\" ]",
            "    :package :com/nyse/events {",
            "      :use [ :com/nyse/primitives { #DEFAULT_MIC #PRIMARY_EXCHANGE } :com/nyse/primitives { #strip } ]",
            "      #VENUE_MIC :MicCode #PRIMARY_EXCHANGE",
            "    }",
            "  }",
            "}",
            ""
        );
        String singleListExpected = String.join("\n",
            "{",
            "  :meta {",
            "    #name   \"rev_single\"",
            "    #domain \"nyse\"",
            "    #kind   #DEFS_INCLUDE",
            "  }",
            "  :defs {",
            "    :include [ \"primitives.nyse.stvn_d\" ]",
            "    :package :com/nyse/events {",
            "      :use [ :com/nyse/primitives { #strip } { #DEFAULT_MIC #PRIMARY_EXCHANGE } ]",
            "      #VENUE_MIC :MicCode #PRIMARY_EXCHANGE",
            "    }",
            "  }",
            "}",
            ""
        );
        PsiFile singleFile = myFixture.configureByText("rev_single.nyse.stvn_di", singleListBefore);
        myFixture.doHighlighting();
        myFixture.getEditor().getCaretModel().moveToOffset(
            singleListBefore.lastIndexOf(":com/nyse/primitives { #strip }") + 4
        );
        assertConsolidateRankedAheadOfRemove();
        myFixture.launchAction(myFixture.findSingleIntention(StvnConsolidateDuplicateUseEntryQuickFix.QUICK_FIX_NAME));
        assertEquals(singleListExpected, myFixture.getEditor().getDocument().getText());
        String singleResolved = StvnCompiledDocumentCache.resolvePhysicalPath(
            singleFile.getVirtualFile(),
            getProject(),
            singleListExpected
        );
        assertTrue(StvnCompiler.compileToResult(singleListExpected, singleResolved).diagnostics().isEmpty());
        assertCtrlAltLFixedPoint("rev_single.nyse.stvn_di", singleListExpected);

        // 2B. Separate :use statements: { aliases } first, commented { #strip } second -> comment relocates above primaryStmt
        String separateBefore = String.join("\n",
            "{",
            "  :meta {",
            "    #name   \"rev_separate\"",
            "    #domain \"nyse\"",
            "    #kind   #DEFS_INCLUDE",
            "  }",
            "  :defs {",
            "    :include [ \"primitives.nyse.stvn_d\" ]",
            "    :package :com/nyse/events {",
            "      :use [ :com/nyse/primitives { #DEFAULT_MIC #PRIMARY_EXCHANGE } ]",
            "",
            "      // Strip remaining primitive types into package scope",
            "      :use [ :com/nyse/primitives { #strip } ]",
            "      #VENUE_MIC :MicCode #PRIMARY_EXCHANGE",
            "    }",
            "  }",
            "}",
            ""
        );
        String separateExpected = String.join("\n",
            "{",
            "  :meta {",
            "    #name   \"rev_separate\"",
            "    #domain \"nyse\"",
            "    #kind   #DEFS_INCLUDE",
            "  }",
            "  :defs {",
            "    :include [ \"primitives.nyse.stvn_d\" ]",
            "    :package :com/nyse/events {",
            "      // Strip remaining primitive types into package scope",
            "      :use [ :com/nyse/primitives { #strip } { #DEFAULT_MIC #PRIMARY_EXCHANGE } ]",
            "",
            "      #VENUE_MIC :MicCode #PRIMARY_EXCHANGE",
            "    }",
            "  }",
            "}",
            ""
        );
        PsiFile sepFile = myFixture.configureByText("rev_separate.nyse.stvn_di", separateBefore);
        myFixture.doHighlighting();
        myFixture.getEditor().getCaretModel().moveToOffset(
            separateBefore.indexOf(":com/nyse/primitives { #strip }") + 4
        );
        assertConsolidateRankedAheadOfRemove();
        myFixture.launchAction(myFixture.findSingleIntention(StvnConsolidateDuplicateUseEntryQuickFix.QUICK_FIX_NAME));
        assertEquals(separateExpected, myFixture.getEditor().getDocument().getText());
        String sepResolved = StvnCompiledDocumentCache.resolvePhysicalPath(
            sepFile.getVirtualFile(),
            getProject(),
            separateExpected
        );
        assertTrue(StvnCompiler.compileToResult(separateExpected, sepResolved).diagnostics().isEmpty());
        assertCtrlAltLFixedPoint("rev_separate.nyse.stvn_di", separateExpected);
    }

    public void testScenario3_MergingDisjointAliasBlocksOneToManyVopRebrandingAndNormalizedPartialOverlap() {
        myFixture.addFileToProject("primitives.nyse.stvn_d", PRIMITIVES_NYSE_STVN_D);
        enableAll30StvnInspections();

        // 3A. Disjoint alias blocks -> multi-line column-aligned Layout 2
        String disjointBefore = String.join("\n",
            "{",
            "  :meta {",
            "    #name   \"merge_disjoint\"",
            "    #domain \"nyse\"",
            "    #kind   #DEFS_INCLUDE",
            "  }",
            "  :defs {",
            "    :include [ \"primitives.nyse.stvn_d\" ]",
            "    :use [ :com/nyse/primitives { :MicCode :VenueMic } ]",
            "    :use [ :com/nyse/primitives { :SequenceNumber :ExecSeq } ]",
            "    :Pair :Tuple(:VenueMic :ExecSeq)",
            "  }",
            "}",
            ""
        );
        String disjointExpected = String.join("\n",
            "{",
            "  :meta {",
            "    #name   \"merge_disjoint\"",
            "    #domain \"nyse\"",
            "    #kind   #DEFS_INCLUDE",
            "  }",
            "  :defs {",
            "    :include [ \"primitives.nyse.stvn_d\" ]",
            "    :use [",
            "      :com/nyse/primitives {",
            "        :MicCode        :VenueMic",
            "        :SequenceNumber :ExecSeq",
            "      }",
            "    ]",
            "    :Pair :Tuple(:VenueMic :ExecSeq)",
            "  }",
            "}",
            ""
        );
        PsiFile disjointFile = myFixture.configureByText("merge_disjoint.nyse.stvn_di", disjointBefore);
        myFixture.doHighlighting();
        myFixture.getEditor().getCaretModel().moveToOffset(
            disjointBefore.indexOf(":com/nyse/primitives { :SequenceNumber") + 4
        );
        myFixture.launchAction(myFixture.findSingleIntention(StvnConsolidateDuplicateUseEntryQuickFix.QUICK_FIX_NAME));
        assertEquals(disjointExpected, myFixture.getEditor().getDocument().getText());
        String disjointPath = StvnCompiledDocumentCache.resolvePhysicalPath(
            disjointFile.getVirtualFile(),
            getProject(),
            disjointExpected
        );
        assertTrue(StvnCompiler.compileToResult(disjointExpected, disjointPath).diagnostics().isEmpty());
        assertCtrlAltLFixedPoint("merge_disjoint.nyse.stvn_di", disjointExpected);

        // 3B. 1-to-Many VOP Nominal Rebranding ({ :OrderId :PrimaryOrderId } + { :OrderId :BackupOrderId })
        String vopBefore = String.join("\n",
            "{",
            "  :meta {",
            "    #name   \"merge_vop\"",
            "    #domain \"nyse\"",
            "    #kind   #BODY_INCLUDE",
            "  }",
            "  :defs {",
            "    :include [ \"primitives.nyse.stvn_d\" ]",
            "    :use [ :com/nyse/primitives { #strip } { :OrderId :PrimaryOrderId } ]",
            "    :use [ :com/nyse/primitives { :OrderId :BackupOrderId #DEFAULT_MIC #BACKUP_EXCHANGE } ]",
            "    :AuditPair :Tuple(:PrimaryOrderId :BackupOrderId :MicCode)",
            "  }",
            "  :type :AuditPair",
            "  :body (1001 1002 #BACKUP_EXCHANGE)",
            "}",
            ""
        );
        String vopExpected = String.join("\n",
            "{",
            "  :meta {",
            "    #name   \"merge_vop\"",
            "    #domain \"nyse\"",
            "    #kind   #BODY_INCLUDE",
            "  }",
            "  :defs {",
            "    :include [ \"primitives.nyse.stvn_d\" ]",
            "    :use [",
            "      :com/nyse/primitives { #strip } {",
            "        :OrderId     :PrimaryOrderId",
            "        :OrderId     :BackupOrderId",
            "        #DEFAULT_MIC #BACKUP_EXCHANGE",
            "      }",
            "    ]",
            "    :AuditPair :Tuple(:PrimaryOrderId :BackupOrderId :MicCode)",
            "  }",
            "  :type :AuditPair",
            "  :body (1001 1002 #BACKUP_EXCHANGE)",
            "}",
            ""
        );
        PsiFile vopFile = myFixture.configureByText("merge_vop.nyse.stvn_i", vopBefore);
        myFixture.doHighlighting();
        myFixture.getEditor().getCaretModel().moveToOffset(
            vopBefore.indexOf(":com/nyse/primitives { :OrderId :BackupOrderId") + 4
        );
        assertConsolidateRankedAheadOfRemove();
        myFixture.launchAction(myFixture.findSingleIntention(StvnConsolidateDuplicateUseEntryQuickFix.QUICK_FIX_NAME));
        assertEquals(vopExpected, myFixture.getEditor().getDocument().getText());
        String vopPath = StvnCompiledDocumentCache.resolvePhysicalPath(
            vopFile.getVirtualFile(),
            getProject(),
            vopExpected
        );
        assertTrue(StvnCompiler.compileToResult(vopExpected, vopPath).diagnostics().isEmpty());
        assertNull(
            "Bare :OrderId must be evicted from #strip under 1-to-many rebranding",
            StvnTypeReference.resolveTypeAtContext(vopFile, ":OrderId")
        );
        assertCtrlAltLFixedPoint("merge_vop.nyse.stvn_i", vopExpected);

        // 3C. Partial overlap with relative (:MicCode) vs qualified (:com/nyse/primitives/MicCode) normalization
        String overlapBefore = String.join("\n",
            "{",
            "  :meta {",
            "    #name   \"merge_overlap\"",
            "    #domain \"nyse\"",
            "    #kind   #DEFS_INCLUDE",
            "  }",
            "  :defs {",
            "    :include [ \"primitives.nyse.stvn_d\" ]",
            "    :use [",
            "      :com/nyse/primitives {",
            "        :MicCode :VenueMic",
            "        #DEFAULT_MIC #PRIMARY_EXCHANGE",
            "      }",
            "    ]",
            "    :use [",
            "      :com/nyse/primitives {",
            "        :com/nyse/primitives/MicCode :VenueMic",
            "        #com/nyse/primitives/DEFAULT_MIC #PRIMARY_EXCHANGE",
            "        :OrderSide :VenueSide",
            "      }",
            "    ]",
            "    :Header :Tuple(:VenueMic :VenueSide)",
            "  }",
            "}",
            ""
        );
        String overlapExpected = String.join("\n",
            "{",
            "  :meta {",
            "    #name   \"merge_overlap\"",
            "    #domain \"nyse\"",
            "    #kind   #DEFS_INCLUDE",
            "  }",
            "  :defs {",
            "    :include [ \"primitives.nyse.stvn_d\" ]",
            "    :use [",
            "      :com/nyse/primitives {",
            "        :MicCode     :VenueMic",
            "        #DEFAULT_MIC #PRIMARY_EXCHANGE",
            "        :OrderSide   :VenueSide",
            "      }",
            "    ]",
            "    :Header :Tuple(:VenueMic :VenueSide)",
            "  }",
            "}",
            ""
        );
        PsiFile overlapFile = myFixture.configureByText("merge_overlap.nyse.stvn_di", overlapBefore);
        myFixture.doHighlighting();
        myFixture.getEditor().getCaretModel().moveToOffset(
            overlapBefore.indexOf(":com/nyse/primitives/MicCode") - 12
        );
        myFixture.launchAction(myFixture.findSingleIntention(StvnConsolidateDuplicateUseEntryQuickFix.QUICK_FIX_NAME));
        assertEquals(overlapExpected, myFixture.getEditor().getDocument().getText());
        String overlapPath = StvnCompiledDocumentCache.resolvePhysicalPath(
            overlapFile.getVirtualFile(),
            getProject(),
            overlapExpected
        );
        assertTrue(StvnCompiler.compileToResult(overlapExpected, overlapPath).diagnostics().isEmpty());
        assertCtrlAltLFixedPoint("merge_overlap.nyse.stvn_di", overlapExpected);
    }

    public void testScenario4_PurelyRedundantDuplicateSuppressesConsolidateAndKeepsRemoveAtPriorityTop() {
        myFixture.addFileToProject("primitives.nyse.stvn_d", PRIMITIVES_NYSE_STVN_D);

        String redundantDoc = String.join("\n",
            "{",
            "  :meta {",
            "    #name   \"redundant_dup\"",
            "    #domain \"nyse\"",
            "    #kind   #DEFS_INCLUDE",
            "  }",
            "  :defs {",
            "    :include [ \"primitives.nyse.stvn_d\" ]",
            "    :package :com/nyse/strip_dup {",
            "      :use [ :com/nyse/primitives { #strip } ]",
            "      :use [ :com/nyse/primitives { #strip } ]",
            "      :LocalMic :MicCode",
            "    }",
            "    :package :com/nyse/alias_dup {",
            "      :use [ :com/nyse/primitives { :MicCode :VenueMic } ]",
            "      :use [ :com/nyse/primitives { :com/nyse/primitives/MicCode :VenueMic } ]",
            "      :LocalMic :VenueMic",
            "    }",
            "    :package :com/nyse/subset_dup {",
            "      :use [ :com/nyse/primitives { #strip } { :MicCode :VenueMic } ]",
            "      :use [ :com/nyse/primitives { #strip } ]",
            "      :LocalMic :VenueMic",
            "    }",
            "  }",
            "}",
            ""
        );

        int dupStripOff = redundantDoc.indexOf(
            ":com/nyse/primitives { #strip }",
            redundantDoc.indexOf(":com/nyse/primitives { #strip }") + 1
        ) + 4;
        int dupAliasOff = redundantDoc.indexOf(":com/nyse/primitives { :com/nyse/primitives/MicCode") + 4;
        int dupSubsetOff = redundantDoc.lastIndexOf(":com/nyse/primitives { #strip }") + 4;

        // Verify in Pass A (0 inspections)
        myFixture.configureByText("redundant_dup.nyse.stvn_di", redundantDoc);
        assertEquals(3, myFixture.doHighlighting().stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
            .count());
        for (int off : List.of(dupStripOff, dupAliasOff, dupSubsetOff)) {
            myFixture.getEditor().getCaretModel().moveToOffset(off);
            assertTrue(
                "Purely redundant duplicate must suppress Consolidate in Pass A",
                myFixture.filterAvailableIntentions(StvnConsolidateDuplicateUseEntryQuickFix.QUICK_FIX_NAME).isEmpty()
            );
            IntentionAction removeFix = myFixture.findSingleIntention(StvnRemoveDuplicateUseEntryQuickFix.QUICK_FIX_NAME);
            assertEquals(PriorityAction.Priority.TOP, unwrapPriority(removeFix));
        }

        // Verify in Pass B (all 30 inspections)
        enableAll30StvnInspections();
        myFixture.configureByText("redundant_dup.nyse.stvn_di", redundantDoc);
        assertEquals(3, myFixture.doHighlighting().stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
            .count());
        for (int off : List.of(dupStripOff, dupAliasOff, dupSubsetOff)) {
            myFixture.getEditor().getCaretModel().moveToOffset(off);
            assertTrue(
                "Purely redundant duplicate must suppress Consolidate in Pass B",
                myFixture.filterAvailableIntentions(StvnConsolidateDuplicateUseEntryQuickFix.QUICK_FIX_NAME).isEmpty()
            );
            IntentionAction removeFix = myFixture.findSingleIntention(StvnRemoveDuplicateUseEntryQuickFix.QUICK_FIX_NAME);
            assertEquals(PriorityAction.Priority.TOP, unwrapPriority(removeFix));
        }
    }

    public void testScenario5_LexicalScopeIsolationRootDefsVsSiblingPackages() {
        myFixture.addFileToProject("primitives.nyse.stvn_d", PRIMITIVES_NYSE_STVN_D);
        enableAll30StvnInspections();

        String multiScopeBefore = String.join("\n",
            "{",
            "  :meta {",
            "    #name   \"scope_isolation\"",
            "    #domain \"nyse\"",
            "    #kind   #DEFS_INCLUDE",
            "  }",
            "  :defs {",
            "    :include [ \"primitives.nyse.stvn_d\" ]",
            "",
            "    :use [ :com/nyse/primitives { :OrderId :RootOrderId } ]",
            "",
            "    :package :com/nyse/alpha {",
            "      :use [ :com/nyse/primitives { :MicCode :AlphaMic } ]",
            "      :AlphaSlot :AlphaMic",
            "    }",
            "",
            "    :package :com/nyse/beta {",
            "      :use [ :com/nyse/primitives { #strip } ]",
            "      :use [ :com/nyse/primitives { #DEFAULT_MIC #BETA_EXCHANGE } ]",
            "      #BETA_MIC :MicCode #BETA_EXCHANGE",
            "    }",
            "",
            "    :RootEnvelope :Tuple(:RootOrderId :com/nyse/alpha/AlphaSlot)",
            "  }",
            "}",
            ""
        );

        String multiScopeExpected = String.join("\n",
            "{",
            "  :meta {",
            "    #name   \"scope_isolation\"",
            "    #domain \"nyse\"",
            "    #kind   #DEFS_INCLUDE",
            "  }",
            "  :defs {",
            "    :include [ \"primitives.nyse.stvn_d\" ]",
            "",
            "    :use [ :com/nyse/primitives { :OrderId :RootOrderId } ]",
            "",
            "    :package :com/nyse/alpha {",
            "      :use [ :com/nyse/primitives { :MicCode :AlphaMic } ]",
            "      :AlphaSlot :AlphaMic",
            "    }",
            "",
            "    :package :com/nyse/beta {",
            "      :use [ :com/nyse/primitives { #strip } { #DEFAULT_MIC #BETA_EXCHANGE } ]",
            "      #BETA_MIC :MicCode #BETA_EXCHANGE",
            "    }",
            "",
            "    :RootEnvelope :Tuple(:RootOrderId :com/nyse/alpha/AlphaSlot)",
            "  }",
            "}",
            ""
        );

        PsiFile file = myFixture.configureByText("scope_isolation.nyse.stvn_di", multiScopeBefore);
        List<HighlightInfo> e005Errors = myFixture.doHighlighting().stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.ERROR
                && h.getDescription() != null
                && h.getDescription().contains("E005-DUPLICATE_MODULE_IMPORT"))
            .toList();
        assertEquals("Only :com/nyse/beta contains a same-scope duplicate :use entry", 1, e005Errors.size());
        int betaDupStart = multiScopeBefore.indexOf(":com/nyse/primitives { #DEFAULT_MIC #BETA_EXCHANGE }");
        assertEquals(betaDupStart, e005Errors.get(0).getStartOffset());

        // Root :defs and :com/nyse/alpha :use entries must offer zero Consolidate intentions
        myFixture.getEditor().getCaretModel().moveToOffset(
            multiScopeBefore.indexOf(":com/nyse/primitives { :OrderId :RootOrderId }") + 4
        );
        assertTrue(myFixture.filterAvailableIntentions(StvnConsolidateDuplicateUseEntryQuickFix.QUICK_FIX_NAME).isEmpty());

        myFixture.getEditor().getCaretModel().moveToOffset(
            multiScopeBefore.indexOf(":com/nyse/primitives { :MicCode :AlphaMic }") + 4
        );
        assertTrue(myFixture.filterAvailableIntentions(StvnConsolidateDuplicateUseEntryQuickFix.QUICK_FIX_NAME).isEmpty());

        // Consolidating inside :com/nyse/beta merges strictly into :com/nyse/beta's primary :use entry
        myFixture.getEditor().getCaretModel().moveToOffset(betaDupStart + 4);
        myFixture.launchAction(myFixture.findSingleIntention(StvnConsolidateDuplicateUseEntryQuickFix.QUICK_FIX_NAME));
        assertEquals(multiScopeExpected, myFixture.getEditor().getDocument().getText());

        String resolvedPath = StvnCompiledDocumentCache.resolvePhysicalPath(
            file.getVirtualFile(),
            getProject(),
            multiScopeExpected
        );
        assertTrue(StvnCompiler.compileToResult(multiScopeExpected, resolvedPath).diagnostics().isEmpty());
        assertCtrlAltLFixedPoint("scope_isolation.nyse.stvn_di", multiScopeExpected);
    }

    private void assertConsolidateRankedAheadOfRemove() {
        List<IntentionAction> available = myFixture.getAvailableIntentions();
        List<String> texts = available.stream().map(IntentionAction::getText).toList();
        int consolidateIdx = texts.indexOf(StvnConsolidateDuplicateUseEntryQuickFix.QUICK_FIX_NAME);
        int removeIdx = texts.indexOf(StvnRemoveDuplicateUseEntryQuickFix.QUICK_FIX_NAME);
        assertTrue("Expected Consolidate quick-fix in available intentions: " + texts, consolidateIdx >= 0);
        assertTrue("Expected Remove quick-fix in available intentions: " + texts, removeIdx >= 0);
        assertEquals(
            "Consolidate must attach strictly once",
            1,
            myFixture.filterAvailableIntentions(StvnConsolidateDuplicateUseEntryQuickFix.QUICK_FIX_NAME).size()
        );
        assertEquals(
            "Remove must attach strictly once",
            1,
            myFixture.filterAvailableIntentions(StvnRemoveDuplicateUseEntryQuickFix.QUICK_FIX_NAME).size()
        );
        assertEquals(PriorityAction.Priority.TOP, unwrapPriority(available.get(consolidateIdx)));
        assertEquals(PriorityAction.Priority.NORMAL, unwrapPriority(available.get(removeIdx)));
        assertTrue(
            "Consolidate (Priority.TOP) must rank ahead of Remove (Priority.NORMAL): " + texts,
            consolidateIdx < removeIdx
        );
    }

    private void assertCtrlAltLFixedPoint(String fileName, String expectedText) {
        StvnSettings settings = StvnSettings.getInstance(getProject());
        StvnSettings.ReformatDelegationMode prevMode = settings.getState().reformatDelegationMode;
        try {
            settings.getState().reformatDelegationMode = StvnSettings.ReformatDelegationMode.CORE_SOURCE_FORMATTER;
            PsiFile coreFmtFile = myFixture.configureByText(fileName, expectedText);
            WriteCommandAction.runWriteCommandAction(getProject(), () -> {
                CodeStyleManager.getInstance(getProject()).reformat(coreFmtFile);
            });
            assertEquals("Expected 100% Ctrl+Alt+L fixed point under CORE_SOURCE_FORMATTER", expectedText, coreFmtFile.getText());

            settings.getState().reformatDelegationMode = StvnSettings.ReformatDelegationMode.PSI_STRUCTURE_PRESERVING;
            PsiFile psiFmtFile = myFixture.configureByText(fileName, expectedText);
            WriteCommandAction.runWriteCommandAction(getProject(), () -> {
                CodeStyleManager.getInstance(getProject()).reformat(psiFmtFile);
            });
            assertEquals("Expected 100% Ctrl+Alt+L fixed point under PSI_STRUCTURE_PRESERVING", expectedText, psiFmtFile.getText());
        } finally {
            settings.getState().reformatDelegationMode = prevMode;
        }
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
