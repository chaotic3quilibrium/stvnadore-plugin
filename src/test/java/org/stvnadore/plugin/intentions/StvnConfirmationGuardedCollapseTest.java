package org.stvnadore.plugin.intentions;

import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.configurationStore.XmlSerializer;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.command.undo.UndoManager;
import com.intellij.openapi.fileEditor.FileEditor;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiFile;
import com.intellij.psi.codeStyle.CodeStyleManager;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import org.jdom.Element;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.stvnadore.core.StvnCompiler;
import org.stvnadore.core.printer.NestedContainerWrapPolicy;
import org.stvnadore.plugin.StvnBundle;
import org.stvnadore.plugin.intentions.StvnCollapseConfirmationPolicy.CollapseConfirmationChoice;
import org.stvnadore.plugin.intentions.StvnCollapseConfirmationPolicy.CollapseConfirmationRequest;
import org.stvnadore.plugin.settings.StvnConfigurable;
import org.stvnadore.plugin.settings.StvnSettings;

import javax.swing.JCheckBox;
import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Platform integration tests for confirmation-guarded single-line container and map-entry collapse,
 * verifying Stage 12 schema/payload collapse, schema-aware {@code #preserveIndent} conversion
 * (including STVN 2.0.0 Spec Section 5.3 Rule 6), interior vs. exterior {@code //} comment
 * boundaries, 4-Rule Simple-String Escape Bijection, {@code IntentionPreviewInfo.DIFF}, single-step
 * {@code Ctrl+Z} undo, {@code Ctrl+Alt+L} fixed-point idempotence, and independent
 * {@link StvnSettings} / {@link StvnConfigurable} confirmation toggles.
 */
@NullMarked
public final class StvnConfirmationGuardedCollapseTest extends BasePlatformTestCase {

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        StvnCollapseConfirmationHelper.setConfirmationHandlerForTesting(null);
        resetCollapseSettingsToDefaults();
    }

    @Override
    protected void tearDown() throws Exception {
        try {
            StvnCollapseConfirmationHelper.setConfirmationHandlerForTesting(null);
            if (getProject() != null && !getProject().isDisposed()) {
                resetCollapseSettingsToDefaults();
            }
        } finally {
            super.tearDown();
        }
    }

    private void resetCollapseSettingsToDefaults() {
        StvnSettings settings = getProject().getService(StvnSettings.class);
        if (settings != null) {
            settings.setConfirmRemoveCommentsOnSingleLineCollapse(true);
            settings.setConfirmConvertFencedStringsOnSingleLineCollapse(true);
            settings.getState().escapeNonAsciiInSimpleStrings = false;
            settings.getState().reformatDelegationMode = StvnSettings.ReformatDelegationMode.CORE_SOURCE_FORMATTER;
            settings.getState().schemaNestedWrapPolicy = NestedContainerWrapPolicy.PRESERVE_AUTHORED;
            settings.getState().payloadNestedWrapPolicy = NestedContainerWrapPolicy.PRESERVE_AUTHORED;
        }
    }

    public void testStage12SensorCodeAndPitchMillidegreesMetadataMapCollapsePreviewUndoAndFixedPoint() {
        String stage12Doc = """
            {
              :meta {
                #name   "v11_stage12_collapse"
                #domain "subsea"
                #kind   #BODY
              }
              :defs {
                :package :subsea/rov/capstone {
                  :SensorCode {
                    // Tier 1 bounds
                    #minSize 6
                    #maxSize 6
                    // Tier 4 pattern note
                    // Secondary pattern note
                    #regex \"\"\"[REGEX]
                      ^[A-Z]{3}_[0-9]{2}$[REGEX]\"\"\"
                  } :String
                  :PitchMillidegrees {
                    // Lower bound
                    #minIncl -45000
                    // Upper exclusive bound
                    #maxExcl 45001
                  } :Int
                }
                :use [
                  :subsea/rov/capstone { #strip }
                ]
              }
              :type :Tuple(:SensorCode :PitchMillidegrees)
              :body ("THR_03" -120)
            }
            """;

        List<CollapseConfirmationRequest> captured = new ArrayList<>();
        StvnCollapseConfirmationHelper.setConfirmationHandlerForTesting(req -> {
            captured.add(req);
            return CollapseConfirmationChoice.PROCEED;
        });

        PsiFile file = myFixture.configureByText("v11_stage12_collapse.subsea.stvn", stage12Doc);

        // 1. IntentionPreviewInfo.DIFF on :SensorCode MetadataMap triggers ZERO confirmation prompts
        myFixture.getEditor().getCaretModel().moveToOffset(
            file.getText().indexOf(":SensorCode {") + ":SensorCode ".length()
        );
        IntentionAction collapseSensor = myFixture.findSingleIntention(StvnCollapseContainerIntention.TEXT);
        String sensorPreview = myFixture.getIntentionPreviewText(collapseSensor);
        assertEquals("Intention preview must never invoke confirmation handler", 0, captured.size());
        assertTrue(
            "Preview must render single-line :SensorCode MetadataMap:\n" + sensorPreview,
            sensorPreview.contains(":SensorCode { #minSize 6 #maxSize 6 #regex \"^[A-Z]{3}_[0-9]{2}$\" } :String")
        );

        // 2. IntentionPreviewInfo.DIFF on :PitchMillidegrees MetadataMap triggers ZERO confirmation prompts
        myFixture.getEditor().getCaretModel().moveToOffset(
            file.getText().indexOf(":PitchMillidegrees {") + ":PitchMillidegrees ".length()
        );
        IntentionAction collapsePitchPreview = myFixture.findSingleIntention(StvnCollapseContainerIntention.TEXT);
        String pitchPreview = myFixture.getIntentionPreviewText(collapsePitchPreview);
        assertEquals("Intention preview must never invoke confirmation handler", 0, captured.size());
        assertTrue(
            "Preview must render single-line :PitchMillidegrees MetadataMap:\n" + pitchPreview,
            pitchPreview.contains(":PitchMillidegrees { #minIncl -45000 #maxExcl 45001 } :Int")
        );

        // 3. Live invocation on :SensorCode captures (3 comments, 1 fenced string), compiles cleanly, and undoes in 1 step
        myFixture.getEditor().getCaretModel().moveToOffset(
            file.getText().indexOf(":SensorCode {") + ":SensorCode ".length()
        );
        myFixture.launchAction(myFixture.findSingleIntention(StvnCollapseContainerIntention.TEXT));
        assertEquals(1, captured.size());
        assertEquals(3, captured.get(0).removedCommentCount());
        assertEquals(1, captured.get(0).convertedFencedStringCount());
        assertTrue(captured.get(0).needCommentConfirm());
        assertTrue(captured.get(0).needFencedConfirm());

        String afterSensorCollapse = file.getText();
        assertTrue(afterSensorCollapse.contains(":SensorCode { #minSize 6 #maxSize 6 #regex \"^[A-Z]{3}_[0-9]{2}$\" } :String"));
        assertFalse(
            "Collapsed Stage 12 document must compile with 0 errors",
            StvnCompiler.compileToResult(afterSensorCollapse, "v11_stage12_collapse.subsea.stvn").hasErrors()
        );

        // Single-step Ctrl+Z undo restores original text verbatim
        FileEditor editor = FileEditorManager.getInstance(getProject()).getSelectedEditor(file.getVirtualFile());
        assertNotNull(editor);
        assertTrue(UndoManager.getInstance(getProject()).isUndoAvailable(editor));
        UndoManager.getInstance(getProject()).undo(editor);
        PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
        assertEquals("Single Ctrl+Z must restore original Stage 12 document verbatim", stage12Doc, file.getText());

        // 4. Collapse both :SensorCode and :PitchMillidegrees and verify 100% Ctrl+Alt+L fixed-point parity
        captured.clear();
        myFixture.getEditor().getCaretModel().moveToOffset(
            file.getText().indexOf(":SensorCode {") + ":SensorCode ".length()
        );
        myFixture.launchAction(myFixture.findSingleIntention(StvnCollapseContainerIntention.TEXT));

        myFixture.getEditor().getCaretModel().moveToOffset(
            file.getText().indexOf(":PitchMillidegrees {") + ":PitchMillidegrees ".length()
        );
        myFixture.launchAction(myFixture.findSingleIntention(StvnCollapseContainerIntention.TEXT));
        assertEquals(2, captured.size());
        assertEquals(2, captured.get(1).removedCommentCount());
        assertEquals(0, captured.get(1).convertedFencedStringCount());
        assertTrue(captured.get(1).needCommentConfirm());
        assertFalse(captured.get(1).needFencedConfirm());

        assertCtrlAltLFixedPointAcrossBothEngines(file);
    }

    public void testStage12BodyMapEntryAllFourCollapseIntentionsAndExteriorTrailingCommentPreservation() {
        String mapDoc = """
            {
              :type :Map(:String :String)
              :body {
                // Primary sensor status
                [
                  // interior key comment
                  "SC_01"
                  "nominal"
                ] // trailing entry comment
                // Thruster brief
                [
                  "THR_03"
                  \"\"\"[BRIEF]
                    Starboard thruster trim
                    Hold 1,400 RPM[BRIEF]\"\"\"
                ]
              }// adjacent outer map comment
            }
            """;

        List<CollapseConfirmationRequest> captured = new ArrayList<>();
        StvnCollapseConfirmationHelper.setConfirmationHandlerForTesting(req -> {
            captured.add(req);
            return CollapseConfirmationChoice.PROCEED;
        });

        // 1. Collapse map entry to single line on THR_03 -> (0 comments, 1 fenced string)
        PsiFile entryFile = myFixture.configureByText("stage12_entry.stvn", mapDoc);
        myFixture.getEditor().getCaretModel().moveToOffset(entryFile.getText().indexOf("\"THR_03\""));
        IntentionAction collapseEntry = myFixture.findSingleIntention(StvnCollapseMapEntryIntention.TEXT);
        assertEquals(0, captured.size());
        String entryPreview = myFixture.getIntentionPreviewText(collapseEntry);
        assertEquals(0, captured.size());
        assertTrue(entryPreview.contains("[\"THR_03\" \"Starboard thruster trim\\nHold 1,400 RPM\"]"));

        myFixture.launchAction(collapseEntry);
        assertEquals(1, captured.size());
        assertEquals(0, captured.get(0).removedCommentCount());
        assertEquals(1, captured.get(0).convertedFencedStringCount());
        assertTrue(entryFile.getText().contains("// Primary sensor status"));
        assertTrue(entryFile.getText().contains("// interior key comment"));
        assertTrue(entryFile.getText().contains("] // trailing entry comment"));
        assertTrue(entryFile.getText().contains("// Thruster brief"));
        assertTrue(entryFile.getText().contains("[\"THR_03\" \"Starboard thruster trim\\nHold 1,400 RPM\"]"));

        // 2. Collapse all map entries to single lines -> Safeguard 1 counts strictly interior slice items (1 comment, 1 fenced)
        captured.clear();
        PsiFile allEntriesFile = myFixture.configureByText("stage12_all_entries.stvn", mapDoc);
        myFixture.getEditor().getCaretModel().moveToOffset(allEntriesFile.getText().indexOf(":body {") + ":body ".length());
        IntentionAction collapseAllEntries = myFixture.findSingleIntention(StvnCollapseAllMapEntriesIntention.TEXT);
        myFixture.launchAction(collapseAllEntries);
        assertEquals(1, captured.size());
        assertEquals(
            "Safeguard 1: standalone between-entry and trailing comments must not inflate removedCommentCount",
            1,
            captured.get(0).removedCommentCount()
        );
        assertEquals(1, captured.get(0).convertedFencedStringCount());
        myFixture.checkResult("""
            {
              :type :Map(:String :String)
              :body {
                // Primary sensor status
                ["SC_01" "nominal"] // trailing entry comment
                // Thruster brief
                ["THR_03" "Starboard thruster trim\\nHold 1,400 RPM"]
              }// adjacent outer map comment
            }
            """);

        // 3. Collapse container to single line on outer :body { ... } -> (4 interior comments, 1 fenced) + '} //' space normalization
        captured.clear();
        PsiFile containerFile = myFixture.configureByText("stage12_outer_map.stvn", mapDoc);
        myFixture.getEditor().getCaretModel().moveToOffset(containerFile.getText().indexOf(":body {") + ":body ".length());
        IntentionAction collapseOuterMap = myFixture.findSingleIntention(StvnCollapseContainerIntention.TEXT);
        myFixture.launchAction(collapseOuterMap);
        assertEquals(1, captured.size());
        assertEquals(4, captured.get(0).removedCommentCount());
        assertEquals(1, captured.get(0).convertedFencedStringCount());
        myFixture.checkResult("""
            {
              :type :Map(:String :String)
              :body {["SC_01" "nominal"] ["THR_03" "Starboard thruster trim\\nHold 1,400 RPM"]} // adjacent outer map comment
            }
            """);
        assertCtrlAltLFixedPointAcrossBothEngines(containerFile);

        // 4a. Collapse child elements to single lines on outer :Seq owning multi-line tuples + standalone/trailing comments
        captured.clear();
        String seqParentDoc = """
            {
              :type :Seq(:Tuple(:String :String))
              :body [
                // First command row
                (
                  // interior tuple comment
                  "SC_01"
                  "nominal"
                )// zero-space tuple trailing comment
                // Second command row
                (
                  "THR_03"
                  \"\"\"[BRIEF]
                    Hold 1,400 RPM[BRIEF]\"\"\"
                )
              ]
            }
            """;
        PsiFile seqFile = myFixture.configureByText("stage12_seq_children.stvn", seqParentDoc);
        myFixture.getEditor().getCaretModel().moveToOffset(seqFile.getText().indexOf(":body [") + ":body ".length());
        myFixture.launchAction(myFixture.findSingleIntention(StvnCollapseChildElementsIntention.TEXT));
        assertEquals(1, captured.size());
        assertEquals(1, captured.get(0).removedCommentCount());
        assertEquals(1, captured.get(0).convertedFencedStringCount());
        myFixture.checkResult("""
            {
              :type :Seq(:Tuple(:String :String))
              :body [
                // First command row
                ("SC_01" "nominal") // zero-space tuple trailing comment
                // Second command row
                ("THR_03" "Hold 1,400 RPM")
              ]
            }
            """);
        assertCtrlAltLFixedPointAcrossBothEngines(seqFile);

        // 4b. Collapse child elements on mixed MapLiteral where one sibling entry has a malformed fence
        captured.clear();
        String mixedMapDoc = """
            {
              :type :Map(:String :String)
              :body {
                // Keep standalone header
                [
                  "BROKEN"
                  \"\"\"[OPEN]
                    mismatched[CLOSE]\"\"\"
                ]
                [
                  "THR_03"
                  \"\"\"[BRIEF]
                    Hold 1,400 RPM[BRIEF]\"\"\"
                ]
              }
            }
            """;
        PsiFile mixedFile = myFixture.configureByText("stage12_mixed_map.stvn", mixedMapDoc);
        myFixture.getEditor().getCaretModel().moveToOffset(mixedFile.getText().indexOf(":body {") + ":body ".length());
        assertTrue(myFixture.filterAvailableIntentions(StvnCollapseAllMapEntriesIntention.TEXT).isEmpty());
        myFixture.launchAction(myFixture.findSingleIntention(StvnCollapseChildElementsIntention.TEXT));
        assertEquals(1, captured.size());
        assertEquals(0, captured.get(0).removedCommentCount());
        assertEquals(1, captured.get(0).convertedFencedStringCount());
        assertTrue(mixedFile.getText().contains("[\"THR_03\" \"Hold 1,400 RPM\"]"));
        assertTrue(mixedFile.getText().contains("// Keep standalone header"));
    }

    public void testPreserveIndentPayloadVsRegexFacetRule6NestedInlineSchemaFourRuleBijectionAndSimpleStrings() {
        String preserveDoc = """
            {
              :meta {
                #name   "preserve_and_bijection"
                #domain "subsea"
                #kind   #BODY
              }
              :defs {
                :package :subsea/text {
                  :IndentedBanner {
                    #minSize 1
                    #maxSize 256
                    #preserveIndent #TRUE
                    #regex \"\"\"[REGEX]
                      ^[\\s\\S]+$[REGEX]\"\"\"
                  } :String
                  :InlineTupleSchema :Tuple(
                    {
                      #regex \"\"\"[RAW]
                        ^ok$[RAW]\"\"\"
                    } :String
                    :Int
                  )
                }
                :use [ :subsea/text {
                    :IndentedBanner :LocalBanner
                  }
                ]
              }
              :type :Tuple(:LocalBanner :String)
              :body (
                \"\"\"[RAW]
                Line 1: "A\\B" / 4°C \uD83D\uDE80
                  Line 2:\tindented[RAW]\"\"\"
                "keep\\/verbatim\\u0041"
              )
            }
            """;

        List<CollapseConfirmationRequest> captured = new ArrayList<>();
        StvnCollapseConfirmationHelper.setConfirmationHandlerForTesting(req -> {
            captured.add(req);
            return CollapseConfirmationChoice.PROCEED;
        });

        PsiFile file = myFixture.configureByText("preserve_and_bijection.subsea.stvn", preserveDoc);

        // 1. Spec Section 5.3 Rule 6: collapsing :IndentedBanner MetadataMap forces preserveIndent == false on #regex
        myFixture.getEditor().getCaretModel().moveToOffset(
            file.getText().indexOf(":IndentedBanner {") + ":IndentedBanner ".length()
        );
        myFixture.launchAction(myFixture.findSingleIntention(StvnCollapseContainerIntention.TEXT));
        assertEquals(1, captured.size());
        assertEquals(0, captured.get(0).removedCommentCount());
        assertEquals(1, captured.get(0).convertedFencedStringCount());
        assertTrue(
            "MetadataMap #regex must strip common leading spaces even when #preserveIndent #TRUE is co-declared:\n"
                + file.getText(),
            file.getText().contains(":IndentedBanner { #minSize 1 #maxSize 256 #preserveIndent #TRUE #regex \"^[\\\\s\\\\S]+$\" } :String")
        );

        // 2. Safeguard 2: collapsing :InlineTupleSchema converts nested inline MetadataMap #regex fenced string
        captured.clear();
        myFixture.getEditor().getCaretModel().moveToOffset(
            file.getText().indexOf(":InlineTupleSchema :Tuple(") + ":InlineTupleSchema :Tuple".length()
        );
        myFixture.launchAction(myFixture.findSingleIntention(StvnCollapseContainerIntention.TEXT));
        assertEquals(1, captured.size());
        assertEquals(1, captured.get(0).convertedFencedStringCount());
        assertTrue(file.getText().contains(":InlineTupleSchema :Tuple({ #regex \"^ok$\" } :String :Int)"));

        // 3. Layout 1 UseAliasBlock collapse pulls closing ']' onto single line (:use [ :subsea/text { :IndentedBanner :LocalBanner } ])
        captured.clear();
        myFixture.getEditor().getCaretModel().moveToOffset(
            file.getText().indexOf(":use [ :subsea/text {") + ":use [ :subsea/text ".length()
        );
        myFixture.launchAction(myFixture.findSingleIntention(StvnCollapseContainerIntention.TEXT));
        assertEquals("Clean UseAliasBlock must not prompt", 0, captured.size());
        assertTrue(file.getText().contains(":use [ :subsea/text { :IndentedBanner :LocalBanner } ]"));

        // 4. Collapsing :body with escapeNonAscii == false preserves 4/6 leading spaces, unescaped '/', raw UTF-8, and verbatim simple string
        String beforeBodyCollapse = file.getText();
        captured.clear();
        myFixture.getEditor().getCaretModel().moveToOffset(
            file.getText().indexOf(":body (") + ":body ".length()
        );
        myFixture.launchAction(myFixture.findSingleIntention(StvnCollapseContainerIntention.TEXT));
        assertEquals(1, captured.size());
        assertEquals("Existing simple string must NOT be counted as converted fenced string",
            1, captured.get(0).convertedFencedStringCount());
        String utf8Collapsed = file.getText();
        assertTrue(
            "Collapsed :body must retain #preserveIndent leading spaces, 4-Rule escapes, raw UTF-8, and verbatim simple string:\n"
                + utf8Collapsed,
            utf8Collapsed.contains(
                ":body (\"    Line 1: \\\"A\\\\B\\\" / 4°C \uD83D\uDE80\\n      Line 2:\\tindented\" \"keep\\/verbatim\\u0041\")"
            )
        );
        assertFalse(StvnCompiler.compileToResult(utf8Collapsed, "preserve_and_bijection.subsea.stvn").hasErrors());

        // Verify 1-step Ctrl+Z undo on :body before VFS probe files are opened
        FileEditor editor = FileEditorManager.getInstance(getProject()).getSelectedEditor(file.getVirtualFile());
        assertNotNull(editor);
        assertTrue(UndoManager.getInstance(getProject()).isUndoAvailable(editor));
        UndoManager.getInstance(getProject()).undo(editor);
        PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
        assertTrue("Undo must restore multi-line fenced :body", file.getText().contains("\"\"\"[RAW]"));

        // Re-collapse UTF-8 :body and verify Ctrl+Alt+L fixed-point parity across both engines
        myFixture.getEditor().getCaretModel().moveToOffset(
            file.getText().indexOf(":body (") + ":body ".length()
        );
        myFixture.launchAction(myFixture.findSingleIntention(StvnCollapseContainerIntention.TEXT));
        assertCtrlAltLFixedPointAcrossBothEngines(file);

        // 5. Enable escapeNonAsciiInSimpleStrings == true and collapse :body -> uppercase \u00B0 and \uD83D\uDE80
        StvnSettings settings = getProject().getService(StvnSettings.class);
        settings.getState().escapeNonAsciiInSimpleStrings = true;
        PsiFile unicodeFile = myFixture.configureByText("preserve_and_bijection_unicode.subsea.stvn", beforeBodyCollapse);
        captured.clear();
        myFixture.getEditor().getCaretModel().moveToOffset(
            unicodeFile.getText().indexOf(":body (") + ":body ".length()
        );
        myFixture.launchAction(myFixture.findSingleIntention(StvnCollapseContainerIntention.TEXT));
        assertEquals(1, captured.size());
        assertTrue(
            "Collapsed :body under escapeNonAsciiInSimpleStrings == true must emit uppercase \\uXXXX while preserving existing simple string:\n"
                + unicodeFile.getText(),
            unicodeFile.getText().contains(
                ":body (\"    Line 1: \\\"A\\\\B\\\" / 4\\u00B0C \\uD83D\\uDE80\\n      Line 2:\\tindented\" \"keep\\/verbatim\\u0041\")"
            )
        );
        assertCtrlAltLFixedPointAcrossBothEngines(unicodeFile);
    }

    public void testFourTogglePermutationsCancelSafetyPerToggleDoNotAskAgainSettingsUiAndFailClosedGuards() {
        String combinedDoc = """
            {
              :type :Tuple(:Int :String)
              :body (
                1 // interior comment
                \"\"\"[RAW]
                  alpha[RAW]\"\"\"
              )
            }
            """;

        StvnSettings settings = getProject().getService(StvnSettings.class);
        List<CollapseConfirmationRequest> captured = new ArrayList<>();

        // 1. Cancel safety: zero document mutation and zero toggle mutation
        StvnCollapseConfirmationHelper.setConfirmationHandlerForTesting(req -> {
            captured.add(req);
            return CollapseConfirmationChoice.CANCEL;
        });
        PsiFile cancelFile = myFixture.configureByText("cancel_safety.stvn", combinedDoc);
        myFixture.getEditor().getCaretModel().moveToOffset(cancelFile.getText().indexOf(":body (") + ":body ".length());
        myFixture.launchAction(myFixture.findSingleIntention(StvnCollapseContainerIntention.TEXT));
        assertEquals(1, captured.size());
        assertEquals("Cancel must leave document completely unchanged", combinedDoc, cancelFile.getText());
        assertTrue(settings.isConfirmRemoveCommentsOnSingleLineCollapse());
        assertTrue(settings.isConfirmConvertFencedStringsOnSingleLineCollapse());

        // 2. All 4 toggle states on combined target: (true, true), (true, false), (false, true), (false, false)
        StvnCollapseConfirmationHelper.setConfirmationHandlerForTesting(req -> {
            captured.add(req);
            return CollapseConfirmationChoice.PROCEED;
        });

        captured.clear();
        settings.setConfirmRemoveCommentsOnSingleLineCollapse(true);
        settings.setConfirmConvertFencedStringsOnSingleLineCollapse(false);
        PsiFile tfFile = myFixture.configureByText("toggle_tf.stvn", combinedDoc);
        myFixture.getEditor().getCaretModel().moveToOffset(tfFile.getText().indexOf(":body (") + ":body ".length());
        myFixture.launchAction(myFixture.findSingleIntention(StvnCollapseContainerIntention.TEXT));
        assertEquals(1, captured.size());
        assertTrue(captured.get(0).needCommentConfirm());
        assertFalse(captured.get(0).needFencedConfirm());
        assertFalse("Silenced fenced-string effect must not appear in dialog message",
            captured.get(0).message().contains("fenced string"));

        captured.clear();
        settings.setConfirmRemoveCommentsOnSingleLineCollapse(false);
        settings.setConfirmConvertFencedStringsOnSingleLineCollapse(true);
        PsiFile ftFile = myFixture.configureByText("toggle_ft.stvn", combinedDoc);
        myFixture.getEditor().getCaretModel().moveToOffset(ftFile.getText().indexOf(":body (") + ":body ".length());
        myFixture.launchAction(myFixture.findSingleIntention(StvnCollapseContainerIntention.TEXT));
        assertEquals(1, captured.size());
        assertFalse(captured.get(0).needCommentConfirm());
        assertTrue(captured.get(0).needFencedConfirm());
        assertFalse("Silenced comment effect must not appear in dialog message",
            captured.get(0).message().contains("'//' comment"));

        captured.clear();
        settings.setConfirmRemoveCommentsOnSingleLineCollapse(false);
        settings.setConfirmConvertFencedStringsOnSingleLineCollapse(false);
        PsiFile ffFile = myFixture.configureByText("toggle_ff.stvn", combinedDoc);
        myFixture.getEditor().getCaretModel().moveToOffset(ffFile.getText().indexOf(":body (") + ":body ".length());
        myFixture.launchAction(myFixture.findSingleIntention(StvnCollapseContainerIntention.TEXT));
        assertEquals("Both toggles disabled must bypass confirmation prompt", 0, captured.size());
        assertTrue(ffFile.getText().contains(":body (1 \"alpha\")"));

        // 3. Independent "Do not ask again" persistence per toggle
        settings.setConfirmRemoveCommentsOnSingleLineCollapse(true);
        settings.setConfirmConvertFencedStringsOnSingleLineCollapse(true);
        AtomicInteger promptCounter = new AtomicInteger();
        StvnCollapseConfirmationHelper.setConfirmationHandlerForTesting(req -> {
            promptCounter.incrementAndGet();
            return CollapseConfirmationChoice.PROCEED_DO_NOT_ASK_AGAIN;
        });

        PsiFile fencedOnlyFile = myFixture.configureByText("do_not_ask_fenced.stvn", """
            {
              :type :Tuple(:Int :String)
              :body (
                1
                \"\"\"[RAW]
                  only_fenced[RAW]\"\"\"
              )
            }
            """);
        myFixture.getEditor().getCaretModel().moveToOffset(fencedOnlyFile.getText().indexOf(":body (") + ":body ".length());
        myFixture.launchAction(myFixture.findSingleIntention(StvnCollapseContainerIntention.TEXT));
        assertEquals(1, promptCounter.get());
        assertTrue("Comment confirmation must remain enabled after silencing fenced-only prompt",
            settings.isConfirmRemoveCommentsOnSingleLineCollapse());
        assertFalse("Fenced-string confirmation must be disabled after Do not ask again",
            settings.isConfirmConvertFencedStringsOnSingleLineCollapse());

        // Subsequent comment-removing collapse STILL prompts, and its Do not ask again disables comment toggle
        PsiFile commentOnlyFile = myFixture.configureByText("do_not_ask_comment.stvn", """
            {
              :type :Tuple(:Int :Int)
              :body (
                1 // still prompts
                2
              )
            }
            """);
        myFixture.getEditor().getCaretModel().moveToOffset(commentOnlyFile.getText().indexOf(":body (") + ":body ".length());
        myFixture.launchAction(myFixture.findSingleIntention(StvnCollapseContainerIntention.TEXT));
        assertEquals(2, promptCounter.get());
        assertFalse(settings.isConfirmRemoveCommentsOnSingleLineCollapse());
        assertFalse(settings.isConfirmConvertFencedStringsOnSingleLineCollapse());

        // 4. StvnConfigurable UI & XmlSerializer round-trip
        settings.setConfirmRemoveCommentsOnSingleLineCollapse(true);
        settings.setConfirmConvertFencedStringsOnSingleLineCollapse(true);
        StvnConfigurable configurable = new StvnConfigurable(getProject());
        try {
            var panel = configurable.createComponent();
            assertNotNull(panel);
            JCheckBox commentCb = findCheckBoxByText(panel, StvnBundle.message("stvn.settings.confirm.remove.comments.on.collapse"));
            JCheckBox fencedCb = findCheckBoxByText(panel, StvnBundle.message("stvn.settings.confirm.convert.fenced.strings.on.collapse"));
            assertNotNull("Expected comment-removal confirmation checkbox", commentCb);
            assertNotNull("Expected fenced-string confirmation checkbox", fencedCb);
            assertTrue(commentCb.isSelected());
            assertTrue(fencedCb.isSelected());
            assertFalse(configurable.isModified());

            commentCb.setSelected(false);
            assertTrue(configurable.isModified());
            configurable.apply();
            assertFalse(settings.isConfirmRemoveCommentsOnSingleLineCollapse());
            assertTrue(settings.isConfirmConvertFencedStringsOnSingleLineCollapse());

            fencedCb.setSelected(false);
            assertTrue(configurable.isModified());
            configurable.apply();
            assertFalse(settings.isConfirmConvertFencedStringsOnSingleLineCollapse());

            settings.setConfirmRemoveCommentsOnSingleLineCollapse(true);
            configurable.reset();
            assertTrue(commentCb.isSelected());
            assertFalse(fencedCb.isSelected());
        } finally {
            configurable.disposeUIResources();
        }

        StvnSettings.State stateToSerialize = new StvnSettings.State();
        stateToSerialize.confirmRemoveCommentsOnSingleLineCollapse = false;
        stateToSerialize.confirmConvertFencedStringsOnSingleLineCollapse = false;
        Element xml = XmlSerializer.serialize(stateToSerialize);
        assertNotNull(xml);
        StvnSettings.State deserialized = XmlSerializer.deserialize(xml, StvnSettings.State.class);
        assertFalse(deserialized.confirmRemoveCommentsOnSingleLineCollapse);
        assertFalse(deserialized.confirmConvertFencedStringsOnSingleLineCollapse);

        // 5. Fail-closed rejection on malformed fenced map entry and unclosed map entry
        PsiFile badEntryFile = myFixture.configureByText("bad_map_entry.stvn", """
            {
              :type :Map(:String :String)
              :body {
                [
                  "key"
                  \"\"\"untagged
                    broken\"\"\"
                ]
              }
            }
            """);
        myFixture.getEditor().getCaretModel().moveToOffset(badEntryFile.getText().indexOf("\"key\""));
        assertTrue(myFixture.filterAvailableIntentions(StvnCollapseMapEntryIntention.TEXT).isEmpty());
        assertTrue(myFixture.filterAvailableIntentions(StvnCollapseAllMapEntriesIntention.TEXT).isEmpty());
        assertTrue(myFixture.filterAvailableIntentions(StvnCollapseContainerIntention.TEXT).isEmpty());
    }

    private void assertCtrlAltLFixedPointAcrossBothEngines(PsiFile file) {
        StvnSettings settings = getProject().getService(StvnSettings.class);
        String collapsedText = file.getText();
        for (StvnSettings.ReformatDelegationMode mode : List.of(
            StvnSettings.ReformatDelegationMode.CORE_SOURCE_FORMATTER,
            StvnSettings.ReformatDelegationMode.PSI_STRUCTURE_PRESERVING
        )) {
            settings.getState().reformatDelegationMode = mode;
            PsiFile probe = myFixture.configureByText("fixed_point_" + mode.name().toLowerCase() + ".stvn", collapsedText);
            WriteCommandAction.runWriteCommandAction(getProject(), () -> {
                CodeStyleManager.getInstance(getProject()).reformat(probe);
            });
            PsiDocumentManager.getInstance(getProject()).commitAllDocuments();
            assertEquals(
                "Collapsed output must be a 100% Ctrl+Alt+L fixed point under " + mode,
                collapsedText,
                probe.getText()
            );
        }
        myFixture.configureFromExistingVirtualFile(file.getVirtualFile());
    }

    private static @Nullable JCheckBox findCheckBoxByText(Container root, String text) {
        for (Component comp : root.getComponents()) {
            if (comp instanceof JCheckBox cb && text.equals(cb.getText())) {
                return cb;
            }
            if (comp instanceof Container child) {
                JCheckBox nested = findCheckBoxByText(child, text);
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }
}
