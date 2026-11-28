package org.stvnadore.plugin.editor;

import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.codeInsight.template.impl.TemplateManagerImpl;
import com.intellij.codeInsight.template.impl.TemplateState;
import com.intellij.openapi.actionSystem.DataContext;
import com.intellij.openapi.actionSystem.IdeActions;
import com.intellij.openapi.command.CommandProcessor;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.ex.EditorEx;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.fileEditor.OpenFileDescriptor;
import com.intellij.openapi.fileEditor.ex.IdeDocumentHistory;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiElement;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import org.jspecify.annotations.NullMarked;
import org.stvnadore.plugin.StvnBundle;
import org.stvnadore.plugin.navigation.StvnFenceDelimiterNavigationTarget;
import org.stvnadore.plugin.navigation.StvnGotoDeclarationHandler;
import org.stvnadore.plugin.settings.StvnConfigurable;
import org.stvnadore.plugin.settings.StvnSettings;
import org.stvnadore.plugin.util.StvnFencedStringDelimiterUtil;
import org.stvnadore.plugin.validation.StvnFencedStringInspection;

import javax.swing.JCheckBox;
import javax.swing.JComponent;
import java.awt.Component;
import java.awt.Container;
import java.util.ArrayList;
import java.util.List;

/**
 * IntelliJ Platform integration suite verifying full-span {@code Shift+F6} fence-tag renaming,
 * nearest-delimiter snapping, configurable interior caret restoration, post-conversion live-template
 * handoff, and the three fence-delimiter navigation mechanisms ({@code Ctrl+[}/{@code Ctrl+]},
 * {@code Ctrl+Shift+M}, and {@code Ctrl+Click}/{@code Ctrl+B} with back-stack support).
 */
@NullMarked
public final class StvnFencedStringRenameAndNavigationTest extends BasePlatformTestCase {

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        resetFenceSettingsToDefaults();
        TemplateManagerImpl.setTemplateTesting(getTestRootDisposable());
        myFixture.enableInspections(new StvnFencedStringInspection());
    }

    @Override
    protected void tearDown() throws Exception {
        try {
            resetFenceSettingsToDefaults();
        } finally {
            super.tearDown();
        }
    }

    private void resetFenceSettingsToDefaults() {
        var state = StvnSettings.getInstance(getProject()).getState();
        state.autoRenameFenceTagOnConversion = false;
        state.restoreCaretAfterFenceTagRename = true;
    }

    public void testFullSpanShiftF6AvailabilityAndAdjacentSymbolBoundarySafety() {
        String code = """
            {
              :defs {
                :MyTag :String
                #PREFIX :String "p"
              }
              :type :Tuple(:String :String)
              :body (
                \"\"\"[SQL]
                  SELECT 1;
                [SQL]\"\"\"
                (\"\"\"[RAW]
                  compact_tuple
                [RAW]\"\"\")
              )
            }
            """;
        var file = myFixture.configureByText("full_span_availability.stvn", code);
        Editor editor = myFixture.getEditor();
        var handler = new StvnFencedStringTagRenameHandler();

        int sqlStart = code.indexOf("\"\"\"[SQL]");
        var sqlSpan = StvnFencedStringDelimiterUtil.parse(
            code.substring(sqlStart, code.indexOf("[SQL]\"\"\"") + "[SQL]\"\"\"".length()),
            sqlStart
        ).orElseThrow();

        int[] activeOffsets = {
            sqlSpan.fullRange().startOffset(),
            sqlSpan.fullRange().startOffset() + 1,
            sqlSpan.openTagRange().startOffset(),
            sqlSpan.openDelimiterRange().endOffset(),
            sqlSpan.openLineBreakEndOffset(),
            code.indexOf("SELECT 1;") + 3,
            sqlSpan.closeDelimiterRange().startOffset(),
            sqlSpan.closeTagRange().startOffset() + 1,
            sqlSpan.fullRange().endOffset()
        };
        for (int offset : activeOffsets) {
            editor.getCaretModel().moveToOffset(offset);
            DataContext ctx = ((EditorEx) editor).getDataContext();
            assertTrue("Expected Shift+F6 availability at offset " + offset, handler.isAvailableOnDataContext(ctx));
        }

        // Container paren boundaries (<caret>"""[RAW] and [RAW]"""<caret>) are NOT symbol tokens -> available
        int rawStart = code.indexOf("\"\"\"[RAW]");
        int rawEnd = code.indexOf("[RAW]\"\"\"") + "[RAW]\"\"\"".length();
        editor.getCaretModel().moveToOffset(rawStart);
        assertTrue(handler.isAvailableOnDataContext(((EditorEx) editor).getDataContext()));
        editor.getCaretModel().moveToOffset(rawEnd);
        assertTrue(handler.isAvailableOnDataContext(((EditorEx) editor).getDataContext()));
        assertNotNull(file);

        // Compact adjacent symbol boundary (:MyType<caret>"""[RAW] and [RAW]"""<caret>#NEXT_CONST) -> yields to symbol rename
        String adjacentCode = """
            {
              :defs {
                #ADJ_CONST :MyType\"\"\"[RAW]
                  payload
                [RAW]\"\"\"
              }
              :type :Tuple(:String :String)
              :body (\"\"\"[RAW]
                x
              [RAW]\"\"\"#ADJ_CONST)
            }
            """;
        myFixture.configureByText("adjacent_symbol_boundary.stvn", adjacentCode);
        Editor adjEditor = myFixture.getEditor();

        int afterTypeKw = adjacentCode.indexOf(":MyType\"\"\"[RAW]") + ":MyType".length();
        adjEditor.getCaretModel().moveToOffset(afterTypeKw);
        assertFalse(
            "Must yield to :MyType symbol rename at startOffset when immediately preceded by TypeKeyword",
            handler.isAvailableOnDataContext(((EditorEx) adjEditor).getDataContext())
        );

        int beforeConstKw = adjacentCode.indexOf("[RAW]\"\"\"#ADJ_CONST") + "[RAW]\"\"\"".length();
        adjEditor.getCaretModel().moveToOffset(beforeConstKw);
        assertFalse(
            "Must yield to #ADJ_CONST symbol rename at endOffset when immediately followed by ValueKeyword",
            handler.isAvailableOnDataContext(((EditorEx) adjEditor).getDataContext())
        );
    }

    public void testNearestDelimiterSnappingTopBottomAndMidpointTieBreak() {
        StringBuilder bodyLines = new StringBuilder();
        for (int i = 1; i <= 120; i++) {
            bodyLines.append("    line_").append(String.format("%03d", i)).append("_payload\n");
        }
        String code = "{\n  :type :String\n  :body \"\"\"[RAW]\n" + bodyLines + "  [RAW]\"\"\"\n}\n";
        myFixture.configureByText("snapping_120_lines.stvn", code);
        Editor editor = myFixture.getEditor();
        var handler = new StvnFencedStringTagRenameHandler();

        // 1. Near-top interior line -> snaps to OPEN delimiter, renames both, restores interior caret
        int nearTopOffset = code.indexOf("line_005_payload") + 5;
        editor.getCaretModel().moveToOffset(nearTopOffset);
        DataContext ctx = ((EditorEx) editor).getDataContext();
        handler.invoke(getProject(), editor, myFixture.getFile(), ctx);

        TemplateState topState = TemplateManagerImpl.getTemplateState(editor);
        assertNotNull(topState);
        TextRange activeTopRange = topState.getCurrentVariableRange();
        assertNotNull(activeTopRange);
        assertEquals("Near-top caret must snap primary variable to opening [TAG]",
            code.indexOf("[RAW]") + 1, activeTopRange.getStartOffset());

        myFixture.type("TOP_SQL\n");
        String afterTop = editor.getDocument().getText();
        assertTrue(afterTop.contains("\"\"\"[TOP_SQL]\n"));
        assertTrue(afterTop.contains("  [TOP_SQL]\"\"\""));
        assertEquals(
            nearTopOffset + ("TOP_SQL".length() - "RAW".length()),
            editor.getCaretModel().getOffset()
        );

        // 2. Near-bottom interior line -> snaps to CLOSE delimiter, renames both, restores interior caret
        int nearBottomOffset = afterTop.indexOf("line_116_payload") + 5;
        editor.getCaretModel().moveToOffset(nearBottomOffset);
        handler.invoke(getProject(), editor, myFixture.getFile(), ((EditorEx) editor).getDataContext());

        TemplateState botState = TemplateManagerImpl.getTemplateState(editor);
        assertNotNull(botState);
        TextRange activeBotRange = botState.getCurrentVariableRange();
        assertNotNull(activeBotRange);
        assertEquals("Near-bottom caret must snap primary variable to closing [TAG]",
            afterTop.lastIndexOf("[TOP_SQL]") + 1, activeBotRange.getStartOffset());

        myFixture.type("Q\n");
        String afterBot = editor.getDocument().getText();
        assertTrue(afterBot.contains("\"\"\"[Q]\n"));
        assertTrue(afterBot.contains("  [Q]\"\"\""));
        assertEquals(
            nearBottomOffset + ("Q".length() - "TOP_SQL".length()),
            editor.getCaretModel().getOffset()
        );

        // 3. Equidistant middle line tie-break -> exact midpoint snaps to OPEN
        String eqCode = "{\n  :type :String\n  :body \"\"\"[RAW]\n0123456789\n[RAW]\"\"\"\n}\n";
        myFixture.configureByText("midpoint_tie.stvn", eqCode);
        Editor eqEditor = myFixture.getEditor();
        int fenceStart = eqCode.indexOf("\"\"\"[RAW]");
        int openDelimEnd = fenceStart + "\"\"\"[RAW]".length();
        int closeDelimStart = eqCode.lastIndexOf("[RAW]\"\"\"");
        int exactMidpoint = (openDelimEnd + closeDelimStart) / 2;
        assertEquals(exactMidpoint - openDelimEnd, closeDelimStart - exactMidpoint);

        eqEditor.getCaretModel().moveToOffset(exactMidpoint);
        handler.invoke(getProject(), eqEditor, myFixture.getFile(), ((EditorEx) eqEditor).getDataContext());
        TemplateState tieState = TemplateManagerImpl.getTemplateState(eqEditor);
        assertNotNull(tieState);
        assertNotNull(tieState.getCurrentVariableRange());
        assertEquals("Exact midpoint tie must break toward opening [TAG]",
            fenceStart + 4, tieState.getCurrentVariableRange().getStartOffset());
        tieState.cancelTemplate();
    }

    public void testInteriorCaretRestorationToggleEscapeAfterBackspaceToEmptyAndCollisionRollback() {
        String code = """
            {
              :type :String
              :body \"\"\"[OUTER]
                line_1
                [INNER]\"\"\"
                line_3
                line_4
                target_<caret>cursor
              [OUTER]\"\"\"
            }
            """;
        myFixture.configureByText("rollback_and_toggle.stvn", code);
        Editor editor = myFixture.getEditor();
        var handler = new StvnFencedStringTagRenameHandler();
        int initialCaret = editor.getCaretModel().getOffset();
        String cleanOriginalText = code.replace("<caret>", "");

        // 1. Backspace clearing tag to "" followed by Esc cancel restores [OUTER] cleanly without bracket corruption
        handler.invoke(getProject(), editor, myFixture.getFile(), ((EditorEx) editor).getDataContext());
        TemplateState emptyCancelState = TemplateManagerImpl.getTemplateState(editor);
        assertNotNull(emptyCancelState);
        myFixture.type("\b");
        assertTrue(editor.getDocument().getText().contains("\"\"\"[]"));
        assertTrue(editor.getDocument().getText().contains("[]\"\"\""));
        emptyCancelState.cancelTemplate();
        assertEquals(cleanOriginalText, editor.getDocument().getText());
        assertEquals(initialCaret, editor.getCaretModel().getOffset());

        // 2. Lengthened in-flight tag followed by Esc cancel restores [OUTER] and initialCaret
        handler.invoke(getProject(), editor, myFixture.getFile(), ((EditorEx) editor).getDataContext());
        TemplateState longCancelState = TemplateManagerImpl.getTemplateState(editor);
        assertNotNull(longCancelState);
        myFixture.type("VERY_LONG_IN_FLIGHT_DELIMITER_TAG_NAME");
        longCancelState.cancelTemplate();
        assertEquals(cleanOriginalText, editor.getDocument().getText());
        assertEquals(initialCaret, editor.getCaretModel().getOffset());

        // 3. Payload collision from CLOSE-snapped interior session rolls back and restores initialCaret
        handler.invoke(getProject(), editor, myFixture.getFile(), ((EditorEx) editor).getDataContext());
        TemplateState collisionState = TemplateManagerImpl.getTemplateState(editor);
        assertNotNull(collisionState);
        myFixture.type("INNER\n");
        assertEquals(cleanOriginalText, editor.getDocument().getText());
        assertEquals(initialCaret, editor.getCaretModel().getOffset());

        // 4. restoreCaretAfterFenceTagRename == false leaves caret on snapped closing delimiter
        StvnSettings.getInstance(getProject()).getState().restoreCaretAfterFenceTagRename = false;
        handler.invoke(getProject(), editor, myFixture.getFile(), ((EditorEx) editor).getDataContext());
        TemplateState stayState = TemplateManagerImpl.getTemplateState(editor);
        assertNotNull(stayState);
        myFixture.type("SAFE_TAG\n");
        String updated = editor.getDocument().getText();
        int expectedCloseCaret = updated.lastIndexOf("[SAFE_TAG]") + "[SAFE_TAG".length();
        assertEquals("When restoreCaretAfterFenceTagRename is false, caret must remain at snapped closing delimiter",
            expectedCloseCaret, editor.getCaretModel().getOffset());
    }

    public void testPostConversionAutoRenameHandoffAndPreviewSafetyAcrossBothIntentions() {
        String convertEscapedName = StvnBundle.message("stvn.intention.convert.escaped.to.fenced.text");
        String convertPlainOrCreateName = StvnBundle.message("stvn.intention.convert.string.to.fenced.text");

        // 1. Default autoRenameFenceTagOnConversion == false -> non-modal caret at """<caret>[RAW]
        myFixture.configureByText("escaped_default.stvn", """
            {
              :type :String
              :body "alpha\\n<caret>beta"
            }
            """);
        IntentionAction escIntention = myFixture.findSingleIntention(convertEscapedName);
        myFixture.launchAction(escIntention);
        assertNull("Template must not start when autoRenameFenceTagOnConversion is false",
            TemplateManagerImpl.getTemplateState(myFixture.getEditor()));
        String defaultEscText = myFixture.getEditor().getDocument().getText();
        assertEquals(defaultEscText.indexOf("\"\"\"[RAW]") + 3, myFixture.getEditor().getCaretModel().getOffset());

        // 2. Enable autoRenameFenceTagOnConversion == true
        StvnSettings.getInstance(getProject()).getState().autoRenameFenceTagOnConversion = true;

        // 2a. IntentionPreviewInfo.DIFF non-physical safety on escaped conversion (single-line MetadataMap)
        myFixture.configureByText("escaped_auto_rename.stvn", """
            {
              :defs {
                :Slug { #minSize 2 #regex "^[a-z]+\\\\.<caret>[0-9]+$" } :String
              }
            }
            """);
        IntentionAction regexIntention = myFixture.findSingleIntention(convertEscapedName);
        String previewText = myFixture.getIntentionPreviewText(regexIntention);
        assertNotNull(previewText);
        assertTrue(previewText.contains("\"\"\"[REGEX]"));
        assertNull("Intention preview must never start a live template on the physical editor",
            TemplateManagerImpl.getTemplateState(myFixture.getEditor()));

        // Now invoke physically: live template starts on [REGEX], typing PATTERN\n lands $END$ at """<caret>[PATTERN]
        myFixture.launchAction(regexIntention);
        TemplateState regexState = TemplateManagerImpl.getTemplateState(myFixture.getEditor());
        assertNotNull("Physical conversion must launch inline fence-tag rename", regexState);
        myFixture.type("PATTERN\n");
        String renamedRegexDoc = myFixture.getEditor().getDocument().getText();
        assertTrue(renamedRegexDoc.contains("\"\"\"[PATTERN]"));
        assertTrue(renamedRegexDoc.contains("[PATTERN]\"\"\""));
        assertEquals(
            "Converted existing string must place $END$ after opening triple quotes",
            renamedRegexDoc.indexOf("\"\"\"[PATTERN]") + 3,
            myFixture.getEditor().getCaretModel().getOffset()
        );

        // 2b. Case 1 plain string conversion inside a :Map entry -> 4-slot expansion + auto-rename + $END$ at """<caret>[TAG]
        myFixture.configureByText("plain_map_auto_rename.stvn", """
            {
              :type :Map(:String :String)
              :body { ["k" "plain_<caret>value"] }
            }
            """);
        IntentionAction plainIntention = myFixture.findSingleIntention(convertPlainOrCreateName);
        String plainPreview = myFixture.getIntentionPreviewText(plainIntention);
        assertNotNull(plainPreview);
        assertNull(TemplateManagerImpl.getTemplateState(myFixture.getEditor()));

        myFixture.launchAction(plainIntention);
        TemplateState plainState = TemplateManagerImpl.getTemplateState(myFixture.getEditor());
        assertNotNull(plainState);
        myFixture.type("TEXT\n");
        String renamedPlainDoc = myFixture.getEditor().getDocument().getText();
        assertTrue(renamedPlainDoc.contains("\"\"\"[TEXT]"));
        assertTrue(renamedPlainDoc.contains("[TEXT]\"\"\""));
        assertEquals(
            renamedPlainDoc.indexOf("\"\"\"[TEXT]") + 3,
            myFixture.getEditor().getCaretModel().getOffset()
        );

        // 2c. Case 2 incomplete """ opener recovery -> auto-rename [FENCE] -> SQL\n -> $END$ on blank indented body line!
        myFixture.configureByText("recovery_standalone_auto_rename.stvn", """
            {
              :type :String
              :body \"\"\"<caret>
            }
            """);
        IntentionAction recoveryIntention = myFixture.findSingleIntention(convertPlainOrCreateName);
        String recoveryPreview = myFixture.getIntentionPreviewText(recoveryIntention);
        assertNotNull(recoveryPreview);
        assertTrue(recoveryPreview.contains("\"\"\"[FENCE]"));
        assertNull(TemplateManagerImpl.getTemplateState(myFixture.getEditor()));

        myFixture.launchAction(recoveryIntention);
        TemplateState recoveryState = TemplateManagerImpl.getTemplateState(myFixture.getEditor());
        assertNotNull("Incomplete opener recovery must launch inline rename on [FENCE]", recoveryState);
        myFixture.type("SQL\n");
        String recoveredDoc = myFixture.getEditor().getDocument().getText();
        String expectedRecovered = """
            {
              :type :String
              :body \"\"\"[SQL]
                \n  [SQL]\"\"\"
            }
            """;
        assertEquals(expectedRecovered, recoveredDoc);
        int expectedBodyLineCaret = recoveredDoc.indexOf("\"\"\"[SQL]\n    ") + "\"\"\"[SQL]\n    ".length();
        assertEquals(
            "Incomplete opener recovery must land $END$ on the blank indented interior body line",
            expectedBodyLineCaret,
            myFixture.getEditor().getCaretModel().getOffset()
        );

        // 2d. Case 2 incomplete """ opener recovery inside single-line :Map entry -> 4-slot + $END$ on blank indented body line
        myFixture.configureByText("recovery_map_auto_rename.stvn", """
            {
              :type :Map(:String :String)
              :body { ["sql" \"\"\"<caret>] }
            }
            """);
        IntentionAction mapRecoveryIntention = myFixture.findSingleIntention(convertPlainOrCreateName);
        myFixture.launchAction(mapRecoveryIntention);
        TemplateState mapRecoveryState = TemplateManagerImpl.getTemplateState(myFixture.getEditor());
        assertNotNull(mapRecoveryState);
        myFixture.type("DDL\n");
        String mapRecoveredDoc = myFixture.getEditor().getDocument().getText();
        assertTrue(mapRecoveredDoc.contains("\"\"\"[DDL]\n        \n      [DDL]\"\"\""));
        int expectedMapBodyCaret = mapRecoveredDoc.indexOf("\"\"\"[DDL]\n        ") + "\"\"\"[DDL]\n        ".length();
        assertEquals(expectedMapBodyCaret, myFixture.getEditor().getCaretModel().getOffset());
    }

    public void testThreeDelimiterJumpMechanismsBackStackAndContainerBraceRegressions() {
        String code = """
            {
              :defs {
                :QueryText :String
                :Stage :Enum[#INIT #RUN]
                :Envelope :Tuple(:QueryText :Seq(:Int) :Map(:String :Stage))
              }
              :type :Envelope
              :body (
                \"\"\"[SQL]
                  SELECT id, status
                  FROM telemetry_events
                  WHERE active = 1;
                [SQL]\"\"\"
                [ 10 20 30 ]
                { [ "alpha" #RUN ] }
              )
            }
            """;
        var vFile = myFixture.addFileToProject("delimiter_jumps.stvn", code).getVirtualFile();
        myFixture.openFileInEditor(vFile);
        Editor editor = FileEditorManager.getInstance(getProject()).getSelectedTextEditor();
        assertNotNull(editor);
        var psiFile = myFixture.getFile();

        int fenceStart = code.indexOf("\"\"\"[SQL]");
        int closeStart = code.indexOf("[SQL]\"\"\"");
        int fenceEnd = closeStart + "[SQL]\"\"\"".length();
        int interiorSelectOffset = code.indexOf("FROM telemetry_events") + 5;

        // 3A. CodeBlockSupportHandler marker ranges + Ctrl+[ / Ctrl+] + Ctrl+Shift+[ / Ctrl+Shift+]
        var cbHandler = new StvnFencedStringCodeBlockSupportHandler();
        PsiElement fencedLeaf = psiFile.findElementAt(interiorSelectOffset);
        assertNotNull(fencedLeaf);
        assertEquals(
            List.of(new TextRange(fenceStart, fenceStart + 8), new TextRange(closeStart, fenceEnd)),
            cbHandler.getCodeBlockMarkerRanges(fencedLeaf)
        );
        assertEquals(new TextRange(fenceStart, fenceEnd), cbHandler.getCodeBlockRange(fencedLeaf));

        editor.getCaretModel().moveToOffset(interiorSelectOffset);
        myFixture.performEditorAction("EditorCodeBlockStart");
        assertEquals("Ctrl+[ inside fenced body must jump to opening fence start",
            fenceStart, editor.getCaretModel().getOffset());

        editor.getCaretModel().moveToOffset(interiorSelectOffset);
        myFixture.performEditorAction("EditorCodeBlockEnd");
        assertEquals("Ctrl+] inside fenced body must jump to closing fence end",
            fenceEnd, editor.getCaretModel().getOffset());

        editor.getCaretModel().moveToOffset(interiorSelectOffset);
        myFixture.performEditorAction("EditorCodeBlockStartWithSelection");
        assertEquals(fenceStart, editor.getSelectionModel().getSelectionStart());
        assertEquals(interiorSelectOffset, editor.getSelectionModel().getSelectionEnd());
        editor.getSelectionModel().removeSelection();

        editor.getCaretModel().moveToOffset(interiorSelectOffset);
        myFixture.performEditorAction("EditorCodeBlockEndWithSelection");
        assertEquals(interiorSelectOffset, editor.getSelectionModel().getSelectionStart());
        assertEquals(fenceEnd, editor.getSelectionModel().getSelectionEnd());
        editor.getSelectionModel().removeSelection();

        // 3B. Ctrl+Shift+M (EditorMatchBrace) ping-pong between """[SQL] and [SQL]"""
        editor.getCaretModel().moveToOffset(fenceStart + 4);
        myFixture.performEditorAction("EditorMatchBrace");
        assertEquals("Ctrl+Shift+M on opening fence must jump to closing delimiter start",
            closeStart, editor.getCaretModel().getOffset());

        myFixture.performEditorAction("EditorMatchBrace");
        assertEquals("Ctrl+Shift+M on closing fence must jump back to opening delimiter start",
            fenceStart, editor.getCaretModel().getOffset());

        // 3C. Ctrl+Click / Ctrl+B (GotoDeclaration) on delimiters + null on interior + Back-Stack + Shift+F6 deconfliction
        var gotoHandler = new StvnGotoDeclarationHandler();
        assertNull(
            "GotoDeclarationHandler must return null on interior fenced body characters",
            gotoHandler.getGotoDeclarationTargets(psiFile.findElementAt(interiorSelectOffset), interiorSelectOffset, editor)
        );
        assertNull(gotoHandler.getGotoDeclarationRange(psiFile.findElementAt(interiorSelectOffset), interiorSelectOffset, editor));

        int openClickOffset = fenceStart + 5;
        PsiElement[] openTargets = gotoHandler.getGotoDeclarationTargets(
            psiFile.findElementAt(openClickOffset), openClickOffset, editor
        );
        assertNotNull(openTargets);
        assertEquals(1, openTargets.length);
        assertTrue(openTargets[0] instanceof StvnFenceDelimiterNavigationTarget);
        assertEquals(closeStart, openTargets[0].getTextOffset());

        editor.getCaretModel().moveToOffset(openClickOffset);
        CommandProcessor.getInstance().executeCommand(
            getProject(),
            () -> {
                IdeDocumentHistory.getInstance(getProject()).includeCurrentCommandAsNavigation();
                new OpenFileDescriptor(getProject(), vFile, openClickOffset).navigate(true);
            },
            "PlaceOrigin",
            null
        );
        myFixture.performEditorAction(IdeActions.ACTION_GOTO_DECLARATION);
        assertEquals("Ctrl+B on opening delimiter must jump to closing delimiter start",
            closeStart, editor.getCaretModel().getOffset());

        // Back-stack verification (Ctrl+Alt+Left / IdeDocumentHistory.back)
        IdeDocumentHistory.getInstance(getProject()).back();
        assertEquals("Back navigation must return caret to opening delimiter origin",
            openClickOffset, editor.getCaretModel().getOffset());

        // Ping-pong forward and back via GotoDeclaration
        myFixture.performEditorAction(IdeActions.ACTION_GOTO_DECLARATION);
        assertEquals(closeStart, editor.getCaretModel().getOffset());
        myFixture.performEditorAction(IdeActions.ACTION_GOTO_DECLARATION);
        assertEquals("Ctrl+B on closing delimiter must ping-pong back to opening delimiter start",
            fenceStart, editor.getCaretModel().getOffset());

        // Verify Shift+F6 remains 100% functional on both delimiters alongside GotoDeclarationHandler
        var renameHandler = new StvnFencedStringTagRenameHandler();
        assertTrue(renameHandler.isAvailableOnDataContext(((EditorEx) editor).getDataContext()));
        editor.getCaretModel().moveToOffset(closeStart + 2);
        assertTrue(renameHandler.isAvailableOnDataContext(((EditorEx) editor).getDataContext()));

        // 3D. Regression verification: Ctrl+[, Ctrl+], and Ctrl+Shift+M on {...}, [...], and (...) containers
        // { ... } on :defs
        int defsLBrace = code.indexOf("{", code.indexOf(":defs"));
        int defsRBrace = code.indexOf("}", defsLBrace);
        editor.getCaretModel().moveToOffset(defsLBrace);
        myFixture.performEditorAction("EditorMatchBrace");
        assertEquals(defsRBrace + 1, editor.getCaretModel().getOffset());
        myFixture.performEditorAction("EditorMatchBrace");
        assertEquals(defsLBrace, editor.getCaretModel().getOffset());
        editor.getCaretModel().moveToOffset(code.indexOf(":QueryText"));
        myFixture.performEditorAction("EditorCodeBlockStart");
        assertEquals(defsLBrace + 1, editor.getCaretModel().getOffset());
        editor.getCaretModel().moveToOffset(code.indexOf(":QueryText"));
        myFixture.performEditorAction("EditorCodeBlockEnd");
        assertEquals(defsRBrace, editor.getCaretModel().getOffset());

        // [ ... ] on :Seq [ 10 20 30 ]
        int seqLBrack = code.indexOf("[ 10 20 30 ]");
        int seqRBrack = code.indexOf("]", seqLBrack);
        editor.getCaretModel().moveToOffset(seqLBrack);
        myFixture.performEditorAction("EditorMatchBrace");
        assertEquals(seqRBrack + 1, editor.getCaretModel().getOffset());
        myFixture.performEditorAction("EditorMatchBrace");
        assertEquals(seqLBrack, editor.getCaretModel().getOffset());
        int seqInterior = code.indexOf("20", seqLBrack);
        editor.getCaretModel().moveToOffset(seqInterior);
        myFixture.performEditorAction("EditorCodeBlockStart");
        assertEquals(seqLBrack + 1, editor.getCaretModel().getOffset());
        editor.getCaretModel().moveToOffset(seqInterior);
        myFixture.performEditorAction("EditorCodeBlockEnd");
        assertEquals(seqRBrack, editor.getCaretModel().getOffset());

        // ( ... ) on :body ( ... )
        int bodyLParen = code.indexOf("(", code.indexOf(":body"));
        int bodyRParen = code.lastIndexOf(")");
        editor.getCaretModel().moveToOffset(bodyLParen);
        myFixture.performEditorAction("EditorMatchBrace");
        assertEquals(bodyRParen + 1, editor.getCaretModel().getOffset());
        myFixture.performEditorAction("EditorMatchBrace");
        assertEquals(bodyLParen, editor.getCaretModel().getOffset());
        editor.getCaretModel().moveToOffset(seqLBrack);
        myFixture.performEditorAction("EditorCodeBlockStart");
        assertEquals(bodyLParen + 1, editor.getCaretModel().getOffset());
        editor.getCaretModel().moveToOffset(seqRBrack + 1);
        myFixture.performEditorAction("EditorCodeBlockEnd");
        assertEquals(bodyRParen, editor.getCaretModel().getOffset());
    }

    public void testStvnConfigurableCheckboxRoundTripAndStatePersistence() {
        var configurable = new StvnConfigurable(getProject());
        JComponent root = configurable.createComponent();
        assertNotNull(root);
        assertFalse(configurable.isModified());

        String autoRenameLabel = StvnBundle.message("stvn.settings.auto.rename.fence.tag.on.conversion");
        String restoreCaretLabel = StvnBundle.message("stvn.settings.restore.caret.after.fence.tag.rename");

        JCheckBox autoRenameCb = findCheckBoxByText(root, autoRenameLabel);
        JCheckBox restoreCaretCb = findCheckBoxByText(root, restoreCaretLabel);
        assertNotNull("Must locate autoRenameFenceTagOnConversion checkbox", autoRenameCb);
        assertNotNull("Must locate restoreCaretAfterFenceTagRename checkbox", restoreCaretCb);
        assertFalse(autoRenameCb.isSelected());
        assertTrue(restoreCaretCb.isSelected());

        autoRenameCb.setSelected(true);
        restoreCaretCb.setSelected(false);
        assertTrue(configurable.isModified());

        configurable.apply();
        assertFalse(configurable.isModified());
        assertTrue(StvnSettings.getInstance(getProject()).isAutoRenameFenceTagOnConversion());
        assertFalse(StvnSettings.getInstance(getProject()).isRestoreCaretAfterFenceTagRename());

        // Verify PersistentStateComponent round-trip
        StvnSettings.State saved = StvnSettings.getInstance(getProject()).getState();
        var reloaded = new StvnSettings();
        reloaded.loadState(saved);
        assertTrue(reloaded.isAutoRenameFenceTagOnConversion());
        assertFalse(reloaded.isRestoreCaretAfterFenceTagRename());

        // Toggle UI without apply -> reset() restores persisted state
        autoRenameCb.setSelected(false);
        restoreCaretCb.setSelected(true);
        assertTrue(configurable.isModified());
        configurable.reset();
        assertFalse(configurable.isModified());
        assertTrue(autoRenameCb.isSelected());
        assertFalse(restoreCaretCb.isSelected());

        configurable.disposeUIResources();
        assertFalse(configurable.isModified());
    }

    private static JCheckBox findCheckBoxByText(Container root, String text) {
        List<JCheckBox> boxes = new ArrayList<>();
        collectCheckBoxes(root, boxes);
        return boxes.stream()
            .filter(cb -> text.equals(cb.getText()))
            .findFirst()
            .orElseThrow(() -> new AssertionError("Missing checkbox with text: " + text));
    }

    private static void collectCheckBoxes(Container container, List<JCheckBox> out) {
        for (Component comp : container.getComponents()) {
            if (comp instanceof JCheckBox cb) {
                out.add(cb);
            }
            if (comp instanceof Container child) {
                collectCheckBoxes(child, out);
            }
        }
    }
}
