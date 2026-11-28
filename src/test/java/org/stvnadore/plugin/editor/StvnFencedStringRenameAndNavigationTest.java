package org.stvnadore.plugin.editor;

import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.codeInsight.navigation.CtrlMouseData;
import com.intellij.codeInsight.navigation.SingleTargetElementInfo;
import com.intellij.codeInsight.navigation.actions.GotoDeclarationOrUsageHandler2;
import com.intellij.codeInsight.template.impl.TemplateManagerImpl;
import com.intellij.codeInsight.template.impl.TemplateState;
import com.intellij.openapi.actionSystem.DataContext;
import com.intellij.openapi.actionSystem.IdeActions;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.command.CommandProcessor;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.ex.EditorEx;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.fileEditor.OpenFileDescriptor;
import com.intellij.openapi.fileEditor.ex.IdeDocumentHistory;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.impl.FakePsiElement;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.util.concurrency.AppExecutorUtil;
import org.jetbrains.annotations.Nullable;
import org.jspecify.annotations.NullMarked;
import org.stvnadore.plugin.StvnBundle;
import org.stvnadore.plugin.documentation.StvnDocumentationProvider;
import org.stvnadore.plugin.navigation.StvnFenceDelimiterNavigationTarget;
import org.stvnadore.plugin.navigation.StvnGotoDeclarationHandler;
import org.stvnadore.plugin.settings.StvnConfigurable;
import org.stvnadore.plugin.settings.StvnSettings;
import org.stvnadore.plugin.util.StvnFencedStringDelimiterUtil;
import org.stvnadore.plugin.util.StvnFencedStringDelimiterUtil.DelimiterSide;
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
        int openAnchor = fenceStart + 3;
        int closeStart = code.indexOf("[SQL]\"\"\"");
        int closeAnchor = closeStart;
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
        assertEquals(TextRange.EMPTY_RANGE, cbHandler.getCodeBlockRange(fencedLeaf));

        editor.getCaretModel().moveToOffset(interiorSelectOffset);
        myFixture.performEditorAction("EditorCodeBlockStart");
        assertEquals("Ctrl+[ inside fenced body must jump to canonical opening '[' anchor",
            openAnchor, editor.getCaretModel().getOffset());

        editor.getCaretModel().moveToOffset(interiorSelectOffset);
        myFixture.performEditorAction("EditorCodeBlockEnd");
        assertEquals("Ctrl+] inside fenced body must jump to canonical closing '[' anchor",
            closeAnchor, editor.getCaretModel().getOffset());

        editor.getCaretModel().moveToOffset(interiorSelectOffset);
        myFixture.performEditorAction("EditorCodeBlockStartWithSelection");
        assertEquals(openAnchor, editor.getSelectionModel().getSelectionStart());
        assertEquals(interiorSelectOffset, editor.getSelectionModel().getSelectionEnd());
        editor.getSelectionModel().removeSelection();

        editor.getCaretModel().moveToOffset(interiorSelectOffset);
        myFixture.performEditorAction("EditorCodeBlockEndWithSelection");
        assertEquals(interiorSelectOffset, editor.getSelectionModel().getSelectionStart());
        assertEquals(closeAnchor, editor.getSelectionModel().getSelectionEnd());
        editor.getSelectionModel().removeSelection();

        // 3B. Ctrl+Shift+M (EditorMatchBrace) ping-pong between """|[SQL] and |[SQL]"""
        editor.getCaretModel().moveToOffset(fenceStart + 4);
        myFixture.performEditorAction("EditorMatchBrace");
        assertEquals("Ctrl+Shift+M on opening fence must jump to canonical closing '[' anchor",
            closeAnchor, editor.getCaretModel().getOffset());

        myFixture.performEditorAction("EditorMatchBrace");
        assertEquals("Ctrl+Shift+M on closing fence must jump back to canonical opening '[' anchor",
            openAnchor, editor.getCaretModel().getOffset());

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
        assertEquals(closeAnchor, openTargets[0].getTextOffset());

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
        assertEquals("Ctrl+B on opening delimiter must jump to canonical closing '[' anchor",
            closeAnchor, editor.getCaretModel().getOffset());

        // Back-stack verification (Ctrl+Alt+Left / IdeDocumentHistory.back)
        IdeDocumentHistory.getInstance(getProject()).back();
        assertEquals("Back navigation must return caret to opening delimiter origin",
            openClickOffset, editor.getCaretModel().getOffset());

        // Ping-pong forward and back via GotoDeclaration
        myFixture.performEditorAction(IdeActions.ACTION_GOTO_DECLARATION);
        assertEquals(closeAnchor, editor.getCaretModel().getOffset());
        myFixture.performEditorAction(IdeActions.ACTION_GOTO_DECLARATION);
        assertEquals("Ctrl+B on closing delimiter must ping-pong back to canonical opening '[' anchor",
            openAnchor, editor.getCaretModel().getOffset());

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

    public void testCtrlHoverFenceDelimiterQuickNavigateInfoGenerateDocAndNullGetTextSafety() throws Exception {
        String code = """
            {
              :type :Map(:String :String)
              :body {
                [
                  "escape_room"
                  \"\"\"[REGEX]
                    ^[a-z0-9_]+$
                  [REGEX]\"\"\"
                ]
              }
            }
            """;
        PsiFile psiFile = myFixture.configureByText("ctrl_hover_fence_delimiters.stvn", code);
        Editor editor = myFixture.getEditor();
        var gotoHandler = new StvnGotoDeclarationHandler();
        var docProvider = new StvnDocumentationProvider();

        int openHoverOffset = code.indexOf("\"\"\"[REGEX]") + 5;
        int closeHoverOffset = code.indexOf("[REGEX]\"\"\"") + 3;
        int interiorOffset = code.indexOf("^[a-z0-9_]+$") + 4;

        PsiElement openLeaf = psiFile.findElementAt(openHoverOffset);
        PsiElement closeLeaf = psiFile.findElementAt(closeHoverOffset);
        assertNotNull(openLeaf);
        assertNotNull(closeLeaf);

        // 1. Opening fence Ctrl+Hover -> targets closing delimiter on line 8
        PsiElement[] openTargets = gotoHandler.getGotoDeclarationTargets(openLeaf, openHoverOffset, editor);
        assertNotNull(openTargets);
        assertEquals(1, openTargets.length);
        var toCloseTarget = (StvnFenceDelimiterNavigationTarget) openTargets[0];
        assertEquals(DelimiterSide.CLOSE, toCloseTarget.targetSide());
        assertEquals("REGEX", toCloseTarget.tag());
        assertEquals("[REGEX]\"\"\"", toCloseTarget.getText());
        assertEquals("[REGEX]\"\"\"".length(), toCloseTarget.getTextLength());
        assertEquals(code.indexOf("[REGEX]\"\"\""), toCloseTarget.targetAnchorOffset());
        assertEquals(8, toCloseTarget.targetOneBasedLineNumber());
        assertEquals(
            "Closing fence delimiter [REGEX]\"\"\" (line 8)",
            docProvider.getQuickNavigateInfo(toCloseTarget, openLeaf)
        );
        assertEquals(
            "Closing fence delimiter [REGEX]\"\"\" (line 8)",
            docProvider.getQuickNavigateInfo(toCloseTarget, null)
        );
        assertEquals(
            "Closing fence delimiter [REGEX]\"\"\" (line 8)",
            SingleTargetElementInfo.generateInfo(toCloseTarget, openLeaf, true)
        );
        CtrlMouseData openMouseData = ReadAction.nonBlocking(
            () -> GotoDeclarationOrUsageHandler2.getCtrlMouseData(editor, psiFile, openHoverOffset)
        ).submit(AppExecutorUtil.getAppExecutorService()).get();
        assertNotNull(openMouseData);
        assertEquals("Closing fence delimiter [REGEX]\"\"\" (line 8)", openMouseData.getHintText());

        String closeDocHtml = docProvider.generateDoc(toCloseTarget, openLeaf);
        assertNotNull(closeDocHtml);
        assertTrue(closeDocHtml.contains("<b>Closing Fence Delimiter:</b> <code>[REGEX]\"\"\"</code>"));
        assertTrue(closeDocHtml.contains("<b>Discriminator Tag:</b> <code>REGEX</code>"));
        assertTrue(closeDocHtml.contains("<b>Target Line:</b> <code>8</code>"));

        // 2. Closing fence Ctrl+Hover -> targets opening delimiter on line 6
        PsiElement[] closeTargets = gotoHandler.getGotoDeclarationTargets(closeLeaf, closeHoverOffset, editor);
        assertNotNull(closeTargets);
        assertEquals(1, closeTargets.length);
        var toOpenTarget = (StvnFenceDelimiterNavigationTarget) closeTargets[0];
        assertEquals(DelimiterSide.OPEN, toOpenTarget.targetSide());
        assertEquals("REGEX", toOpenTarget.tag());
        assertEquals("\"\"\"[REGEX]", toOpenTarget.getText());
        assertEquals("\"\"\"[REGEX]".length(), toOpenTarget.getTextLength());
        assertEquals(code.indexOf("\"\"\"[REGEX]") + 3, toOpenTarget.targetAnchorOffset());
        assertEquals(6, toOpenTarget.targetOneBasedLineNumber());
        assertEquals(
            "Opening fence delimiter \"\"\"[REGEX] (line 6)",
            docProvider.getQuickNavigateInfo(toOpenTarget, closeLeaf)
        );
        assertEquals(
            "Opening fence delimiter \"\"\"[REGEX] (line 6)",
            docProvider.getQuickNavigateInfo(toOpenTarget, null)
        );
        assertEquals(
            "Opening fence delimiter \"\"\"[REGEX] (line 6)",
            SingleTargetElementInfo.generateInfo(toOpenTarget, closeLeaf, true)
        );
        CtrlMouseData closeMouseData = ReadAction.nonBlocking(
            () -> GotoDeclarationOrUsageHandler2.getCtrlMouseData(editor, psiFile, closeHoverOffset)
        ).submit(AppExecutorUtil.getAppExecutorService()).get();
        assertNotNull(closeMouseData);
        assertEquals("Opening fence delimiter \"\"\"[REGEX] (line 6)", closeMouseData.getHintText());

        String openDocHtml = docProvider.generateDoc(toOpenTarget, closeLeaf);
        assertNotNull(openDocHtml);
        assertTrue(openDocHtml.contains("<b>Opening Fence Delimiter:</b> <code>\"\"\"[REGEX]</code>"));
        assertTrue(openDocHtml.contains("<b>Discriminator Tag:</b> <code>REGEX</code>"));
        assertTrue(openDocHtml.contains("<b>Target Line:</b> <code>6</code>"));

        // 3. Interior body Ctrl+Hover produces null CtrlMouseData (no body underline)
        CtrlMouseData interiorMouseData = ReadAction.nonBlocking(
            () -> GotoDeclarationOrUsageHandler2.getCtrlMouseData(editor, psiFile, interiorOffset)
        ).submit(AppExecutorUtil.getAppExecutorService()).get();
        assertNull(interiorMouseData);

        // 4. Null-getText() synthetic FakePsiElement resilience across StvnDocumentationProvider
        FakePsiElement nullTextFake = new FakePsiElement() {
            @Override
            public PsiElement getParent() {
                return psiFile;
            }

            @Override
            public PsiFile getContainingFile() {
                return psiFile;
            }

            @Override
            public @Nullable String getText() {
                return null;
            }
        };
        assertEquals("Value Type: :String", docProvider.getQuickNavigateInfo(nullTextFake, openLeaf));
        assertNull(docProvider.getQuickNavigateInfo(nullTextFake, null));
        assertNotNull(docProvider.generateDoc(nullTextFake, openLeaf));
        assertNull(docProvider.generateDoc(nullTextFake, null));
    }

    public void testUnifiedBracketAnchorsInFourSlotMapEntriesClimbOutPingPongAndBackForwardHistory() {
        // Layout A: inline-closed 4-slot :Map entry (1-line distance < TextEditorState.MIN_CHANGE_DISTANCE = 4)
        String inlineClosedMapCode = """
            {
              :type :Map(:String :String)
              :body {
                [
                  "escape_room"
                  \"\"\"[REGEX]
                    ^[a-z0-9_]+$[REGEX]\"\"\"
                ]
              }
            }
            """;
        verifyFourSlotMapEntryNavigationAndHistory("post_1_escape_room_inline.stvn", inlineClosedMapCode, false);

        // Layout B: post_1_escape_room_fenced.stvn multi-line standalone closing-line 4-slot :Map entry (>= 4 lines apart)
        String standaloneClosedMapCode = """
            {
              :type :Map(:String :String)
              :body {
                [
                  "escape_room"
                  \"\"\"[REGEX]
                    ^[a-z0-9_]+$
                    alpha_segment
                    beta_segment
                    gamma_segment
                  [REGEX]\"\"\"
                ]
              }
            }
            """;
        verifyFourSlotMapEntryNavigationAndHistory("post_1_escape_room_standalone.stvn", standaloneClosedMapCode, true);

        // Layout C: compact adjacent container brace boundary yield (["""[RAW]\n  x\n[RAW]"""])
        String compactContainerCode = """
            {
              :type :Seq(:String)
              :body [\"\"\"[RAW]
                x
              [RAW]\"\"\"]
            }
            """;
        var compactVf = myFixture.addFileToProject("compact_brace_yield.stvn", compactContainerCode).getVirtualFile();
        myFixture.openFileInEditor(compactVf);
        myFixture.doHighlighting();
        Editor compactEditor = FileEditorManager.getInstance(getProject()).getSelectedTextEditor();
        assertNotNull(compactEditor);

        int seqLBrack = compactContainerCode.indexOf("[", compactContainerCode.indexOf(":body"));
        int seqRBrack = compactContainerCode.lastIndexOf("]");
        int rawStart = compactContainerCode.indexOf("\"\"\"[RAW]");
        int rawEnd = compactContainerCode.indexOf("[RAW]\"\"\"") + "[RAW]\"\"\"".length();
        assertEquals(seqLBrack + 1, rawStart);
        assertEquals(seqRBrack, rawEnd);

        // At [<caret>"""[RAW], adjacent LBRACK yields to originalHandler -> jumps to matching ']'
        compactEditor.getCaretModel().moveToOffset(rawStart);
        myFixture.performEditorAction("EditorCodeBlockEnd");
        assertEquals(seqRBrack, compactEditor.getCaretModel().getOffset());

        // At [RAW]"""<caret>], adjacent RBRACK yields to originalHandler -> jumps back to '[<caret>'
        compactEditor.getCaretModel().moveToOffset(rawEnd);
        myFixture.performEditorAction("EditorCodeBlockStart");
        assertEquals(seqLBrack + 1, compactEditor.getCaretModel().getOffset());
    }

    private void verifyFourSlotMapEntryNavigationAndHistory(String fileName, String code, boolean distinctHistoryLines) {
        var vFile = myFixture.addFileToProject(fileName, code).getVirtualFile();
        myFixture.openFileInEditor(vFile);
        // Trigger daemon passes (including IndentsPass) so editor.getIndentsModel() mirrors live runIde state
        myFixture.doHighlighting();

        Editor editor = FileEditorManager.getInstance(getProject()).getSelectedTextEditor();
        assertNotNull(editor);
        IdeDocumentHistory history = IdeDocumentHistory.getInstance(getProject());

        int bodyLBrace = code.indexOf("{", code.indexOf(":body"));
        int bodyRBrace = code.lastIndexOf("}", code.length() - 3);
        int entryLBrack = code.indexOf("[", bodyLBrace);
        int fenceStart = code.indexOf("\"\"\"[REGEX]");
        int openAnchor = fenceStart + 3;
        int closeStart = code.indexOf("[REGEX]\"\"\"");
        int closeAnchor = closeStart;
        int fenceEnd = closeStart + "[REGEX]\"\"\"".length();
        int entryRBrack = code.indexOf("]", fenceEnd);
        int interiorBodyOffset = code.indexOf("^[a-z0-9_]+$") + 4;

        // 1. Ctrl+] from outer-start, mid-quote, openAnchor, openTag, and interior body -> closeAnchor, then 2nd -> entry ']', 3rd -> body '}'
        int[] toCloseOrigins = { fenceStart, fenceStart + 1, openAnchor, fenceStart + 6, interiorBodyOffset };
        for (int origin : toCloseOrigins) {
            editor.getCaretModel().moveToOffset(origin);
            myFixture.performEditorAction("EditorCodeBlockEnd");
            assertEquals(
                fileName + ": 1st Ctrl+] from offset " + origin + " must land at closeAnchorOffset",
                closeAnchor,
                editor.getCaretModel().getOffset()
            );
            myFixture.performEditorAction("EditorCodeBlockEnd");
            assertEquals(
                fileName + ": 2nd Ctrl+] from closeAnchorOffset must climb to enclosing map entry ']'",
                entryRBrack,
                editor.getCaretModel().getOffset()
            );
            myFixture.performEditorAction("EditorCodeBlockEnd");
            assertEquals(
                fileName + ": 3rd Ctrl+] must climb to enclosing :body '}'",
                bodyRBrace,
                editor.getCaretModel().getOffset()
            );
        }

        // 2. Ctrl+[ from outer-end, closeTag, closeAnchor, openTagEnd, and interior body -> openAnchor, then 2nd -> entry '[', 3rd -> body '{'
        int[] toOpenOrigins = { fenceEnd, closeStart + 4, closeAnchor, fenceStart + 10, interiorBodyOffset };
        for (int origin : toOpenOrigins) {
            editor.getCaretModel().moveToOffset(origin);
            myFixture.performEditorAction("EditorCodeBlockStart");
            assertEquals(
                fileName + ": 1st Ctrl+[ from offset " + origin + " must land at openAnchorOffset",
                openAnchor,
                editor.getCaretModel().getOffset()
            );
            myFixture.performEditorAction("EditorCodeBlockStart");
            assertEquals(
                fileName + ": 2nd Ctrl+[ from openAnchorOffset must climb to enclosing map entry '['",
                entryLBrack + 1,
                editor.getCaretModel().getOffset()
            );
            myFixture.performEditorAction("EditorCodeBlockStart");
            assertEquals(
                fileName + ": 3rd Ctrl+[ must climb to enclosing :body '{'",
                bodyLBrace + 1,
                editor.getCaretModel().getOffset()
            );
        }

        // 3. Repeated Ctrl+] <-> Ctrl+[ ping-pong starting from outer-start (<caret>"""[REGEX]): zero premature map-entry escape
        editor.getCaretModel().moveToOffset(fenceStart);
        for (int i = 0; i < 4; i++) {
            myFixture.performEditorAction("EditorCodeBlockEnd");
            assertEquals(closeAnchor, editor.getCaretModel().getOffset());
            myFixture.performEditorAction("EditorCodeBlockStart");
            assertEquals(openAnchor, editor.getCaretModel().getOffset());
        }

        // 4. Ctrl+Shift+[ and Ctrl+Shift+] selection to canonical anchors + 2nd-press outward selection climb
        editor.getCaretModel().moveToOffset(interiorBodyOffset);
        myFixture.performEditorAction("EditorCodeBlockEndWithSelection");
        assertEquals(interiorBodyOffset, editor.getSelectionModel().getSelectionStart());
        assertEquals(closeAnchor, editor.getSelectionModel().getSelectionEnd());
        myFixture.performEditorAction("EditorCodeBlockEndWithSelection");
        assertEquals(interiorBodyOffset, editor.getSelectionModel().getSelectionStart());
        assertEquals(entryRBrack, editor.getSelectionModel().getSelectionEnd());
        editor.getSelectionModel().removeSelection();

        editor.getCaretModel().moveToOffset(interiorBodyOffset);
        myFixture.performEditorAction("EditorCodeBlockStartWithSelection");
        assertEquals(openAnchor, editor.getSelectionModel().getSelectionStart());
        assertEquals(interiorBodyOffset, editor.getSelectionModel().getSelectionEnd());
        myFixture.performEditorAction("EditorCodeBlockStartWithSelection");
        assertEquals(entryLBrack + 1, editor.getSelectionModel().getSelectionStart());
        assertEquals(interiorBodyOffset, editor.getSelectionModel().getSelectionEnd());
        editor.getSelectionModel().removeSelection();

        // 5. Ctrl+Shift+M ping-pong from outer edges and canonical anchors
        editor.getCaretModel().moveToOffset(fenceStart);
        myFixture.performEditorAction("EditorMatchBrace");
        assertEquals(closeAnchor, editor.getCaretModel().getOffset());
        myFixture.performEditorAction("EditorMatchBrace");
        assertEquals(openAnchor, editor.getCaretModel().getOffset());
        editor.getCaretModel().moveToOffset(fenceEnd);
        myFixture.performEditorAction("EditorMatchBrace");
        assertEquals(openAnchor, editor.getCaretModel().getOffset());

        // 6. Ctrl+B (GotoDeclaration) + Ctrl+Alt+Left (back) / Ctrl+Alt+Right (forward) canonical anchor history
        CommandProcessor.getInstance().executeCommand(
            getProject(),
            () -> {
                history.clearHistory();
                editor.getCaretModel().moveToOffset(openAnchor);
            },
            "SeedOpenAnchor",
            null
        );
        myFixture.performEditorAction(IdeActions.ACTION_GOTO_DECLARATION);
        assertEquals(closeAnchor, editor.getCaretModel().getOffset());
        myFixture.performEditorAction(IdeActions.ACTION_GOTO_DECLARATION);
        assertEquals(openAnchor, editor.getCaretModel().getOffset());

        if (distinctHistoryLines) {
            // When opening and closing fences are >= TextEditorState.MIN_CHANGE_DISTANCE (4) lines apart,
            // both anchors are stored as distinct PlaceInfo entries on the back/forward stack.
            history.back();
            assertEquals(closeAnchor, editor.getCaretModel().getOffset());
            history.back();
            assertEquals(openAnchor, editor.getCaretModel().getOffset());

            history.forward();
            assertEquals(closeAnchor, editor.getCaretModel().getOffset());
            history.forward();
            assertEquals(openAnchor, editor.getCaretModel().getOffset());

            // Also verify Ctrl+] -> Ctrl+[ back/forward stepping across canonical anchors
            CommandProcessor.getInstance().executeCommand(
                getProject(),
                () -> {
                    history.clearHistory();
                    editor.getCaretModel().moveToOffset(openAnchor);
                },
                "SeedCodeBlockAnchors",
                null
            );
            myFixture.performEditorAction("EditorCodeBlockEnd");
            assertEquals(closeAnchor, editor.getCaretModel().getOffset());
            myFixture.performEditorAction("EditorCodeBlockStart");
            assertEquals(openAnchor, editor.getCaretModel().getOffset());
            history.back();
            assertEquals(closeAnchor, editor.getCaretModel().getOffset());
            history.back();
            assertEquals(openAnchor, editor.getCaretModel().getOffset());
            history.forward();
            assertEquals(closeAnchor, editor.getCaretModel().getOffset());
            history.forward();
            assertEquals(openAnchor, editor.getCaretModel().getOffset());
        } else {
            // Within 3 lines (< MIN_CHANGE_DISTANCE = 4), TextEditorState.canBeMergedWith coalesces adjacent PlaceInfos,
            // stepping cleanly between closeAnchor and openAnchor without outer-edge drift.
            history.back();
            assertEquals(closeAnchor, editor.getCaretModel().getOffset());
            history.forward();
            assertEquals(openAnchor, editor.getCaretModel().getOffset());
        }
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
