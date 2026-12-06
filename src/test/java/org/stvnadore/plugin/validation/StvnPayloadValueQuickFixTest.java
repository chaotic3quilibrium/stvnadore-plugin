package org.stvnadore.plugin.validation;

import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import java.util.List;
import org.jspecify.annotations.NullMarked;

/**
 * Platform integration test suite verifying smart temporal mode conversions, epoch timestamp
 * conversions, scalar bound clamping, case-conversion quick-fixes, and exemplar replacement
 * quick-fixes in {@code :body} and {@code #CONST} declarations.
 */
@NullMarked
public final class StvnPayloadValueQuickFixTest extends BasePlatformTestCase {

    public void testDateTimeZoneInOffsetSmartConversionAndCurrentExemplarInDeepTuple() {
        var text = """
            {
              :defs {
                :Port { #unsigned #size 16 #minIncl 1 #maxExcl 65536 } :Int
                :DeepFaultIsolationProbe :Union(
                  :String
                  :Tuple(
                    :Port
                    { #offset } :DateTime
                    { #unsigned #size 8 #maxExcl 100 } :Int
                  )
                )
                :FaultEnvelope :Option( :Either( :String :DeepFaultIsolationProbe ) )
              }
              :type :FaultEnvelope
              :body #Some #Right ( #2 ( 8080 "2026-11-03T20:45:00<caret>[America/Chicago]" 50 ) )
            }
            """;
        myFixture.configureByText("datetime_offset_fix.stvn", text);
        myFixture.doHighlighting();

        List<IntentionAction> intentions = myFixture.getAllQuickFixes();
        String expectedConvertLabel = "Convert to #offset :DateTime '\"2026-11-03T20:45:00-06:00\"'";
        IntentionAction convertFix = intentions.stream()
            .filter(a -> expectedConvertLabel.equals(a.getText()))
            .findFirst()
            .orElse(null);
        assertNotNull("Expected smart conversion quick-fix '" + expectedConvertLabel + "', found: "
            + intentions.stream().map(IntentionAction::getText).toList(), convertFix);

        boolean hasCurrentExemplar = intentions.stream()
            .anyMatch(a -> "Replace with current #offset :DateTime".equals(a.getText()));
        assertTrue("Expected 'Replace with current #offset :DateTime' quick-fix", hasCurrentExemplar);

        myFixture.launchAction(convertFix);
        assertTrue(
            "Document must contain converted #offset literal '\"2026-11-03T20:45:00-06:00\"'",
            myFixture.getEditor().getDocument().getText().contains("\"2026-11-03T20:45:00-06:00\"")
        );
    }

    public void testDateTimeOffsetInZonedAndAuditedMismatchSmartConversions() {
        var zonedText = """
            {
              :defs {
                :ZonedTs { #zoned } :DateTime
              }
              :type :ZonedTs
              :body "2026-11-03T20:45:00-06:00<caret>[America/Chicago]"
            }
            """;
        myFixture.configureByText("datetime_zoned_fix.stvn", zonedText);
        myFixture.doHighlighting();

        String expectedZonedLabel = "Convert to #zoned :DateTime '\"2026-11-03T20:45:00[America/Chicago]\"'";
        IntentionAction zonedFix = myFixture.getAllQuickFixes().stream()
            .filter(a -> expectedZonedLabel.equals(a.getText()))
            .findFirst()
            .orElse(null);
        assertNotNull("Expected '" + expectedZonedLabel + "'", zonedFix);
        myFixture.launchAction(zonedFix);
        assertTrue(
            myFixture.getEditor().getDocument().getText().contains("\"2026-11-03T20:45:00[America/Chicago]\"")
        );

        var auditedText = """
            {
              :defs {
                :AuditedTs { #audited } :DateTime
              }
              :type :AuditedTs
              :body "2026-11-03T20:45:00-04:00<caret>[America/Chicago]"
            }
            """;
        myFixture.configureByText("datetime_audited_fix.stvn", auditedText);
        myFixture.doHighlighting();

        String expectedAuditedLabel = "Convert to #audited :DateTime '\"2026-11-03T20:45:00-06:00[America/Chicago]\"'";
        IntentionAction auditedFix = myFixture.getAllQuickFixes().stream()
            .filter(a -> expectedAuditedLabel.equals(a.getText()))
            .findFirst()
            .orElse(null);
        assertNotNull("Expected '" + expectedAuditedLabel + "'", auditedFix);
        myFixture.launchAction(auditedFix);
        assertTrue(
            myFixture.getEditor().getDocument().getText().contains("\"2026-11-03T20:45:00-06:00[America/Chicago]\"")
        );
    }

    public void testTimeEpochStringToTicksConversionAndLiveExemplarInDeepTuple() {
        var isoEpochText = """
            {
              :defs {
                :NanoTs { #ns } :TimeEpoch
              }
              :type :NanoTs
              :body "2026-11-03T20:45:00<caret>Z"
            }
            """;
        myFixture.configureByText("epoch_iso_convert.stvn", isoEpochText);
        myFixture.doHighlighting();

        String expectedEpochConvert = "Convert timestamp to #ns :TimeEpoch '1793738700000000000'";
        IntentionAction convertEpochFix = myFixture.getAllQuickFixes().stream()
            .filter(a -> expectedEpochConvert.equals(a.getText()))
            .findFirst()
            .orElse(null);
        assertNotNull("Expected '" + expectedEpochConvert + "', found: "
            + myFixture.getAllQuickFixes().stream().map(IntentionAction::getText).toList(), convertEpochFix);
        myFixture.launchAction(convertEpochFix);
        assertTrue(
            myFixture.getEditor().getDocument().getText().contains(":body 1793738700000000000")
        );

        var unparseableEpochText = """
            {
              :defs {
                :DeepTelemetryMatrix :Union(
                  :String
                  :Tuple(
                    { #unsigned #size 16 #minIncl 1 #maxExcl 1000 } :Int
                    { #ns } :TimeEpoch
                    { #maxSize 4096 } :Set( :Tuple( { #unsigned #size 8 } :Int :Boolean ) )
                  )
                )
                :Envelope :Option( :Either( :String :DeepTelemetryMatrix ) )
              }
              :type :Envelope
              :body #Some #Right #2 ( 999 "not-an-<caret>epoch" [ (7 #TRUE) ] )
            }
            """;
        myFixture.configureByText("epoch_live_exemplar.stvn", unparseableEpochText);
        myFixture.doHighlighting();

        IntentionAction replaceEpochFix = myFixture.getAllQuickFixes().stream()
            .filter(a -> "Replace with current #ns :TimeEpoch".equals(a.getText()))
            .findFirst()
            .orElse(null);
        assertNotNull("Expected 'Replace with current #ns :TimeEpoch'", replaceEpochFix);
        myFixture.launchAction(replaceEpochFix);
        assertFalse(
            "Unparseable string literal must be replaced with integer epoch ticks",
            myFixture.getEditor().getDocument().getText().contains("\"not-an-epoch\"")
        );
    }

    public void testIntegerBoundClampingAndExemplarReplacement() {
        var maxClampText = """
            {
              :defs {
                :BoundedPort { #unsigned #size 16 #minIncl 1 #maxExcl 1000 } :Int
              }
              :type :BoundedPort
              :body 99<caret>99
            }
            """;
        myFixture.configureByText("int_max_clamp.stvn", maxClampText);
        myFixture.doHighlighting();

        IntentionAction maxClampFix = myFixture.getAllQuickFixes().stream()
            .filter(a -> "Clamp value to maximum bound '999'".equals(a.getText()))
            .findFirst()
            .orElse(null);
        assertNotNull("Expected \"Clamp value to maximum bound '999'\", found: "
            + myFixture.getAllQuickFixes().stream().map(IntentionAction::getText).toList(), maxClampFix);
        myFixture.launchAction(maxClampFix);
        assertTrue(myFixture.getEditor().getDocument().getText().contains(":body 999"));

        var minClampText = """
            {
              :defs {
                :BoundedPort { #unsigned #size 16 #minIncl 1 #maxExcl 1000 } :Int
              }
              :type :BoundedPort
              :body -<caret>5
            }
            """;
        myFixture.configureByText("int_min_clamp.stvn", minClampText);
        myFixture.doHighlighting();

        IntentionAction minClampFix = myFixture.getAllQuickFixes().stream()
            .filter(a -> "Clamp value to minimum bound '1'".equals(a.getText()))
            .findFirst()
            .orElse(null);
        assertNotNull("Expected \"Clamp value to minimum bound '1'\"", minClampFix);
        myFixture.launchAction(minClampFix);
        assertTrue(myFixture.getEditor().getDocument().getText().contains(":body 1"));

        var constOverflowText = """
            {
              :defs {
                :MaxByteMetric { #unsigned #size 8 #maxExcl 100 } :Int
                #MAX_BYTE :MaxByteMetric 2<caret>50
              }
              :type :Int
              :body 0
            }
            """;
        myFixture.configureByText("const_clamp.stvn", constOverflowText);
        myFixture.enableInspections(new StvnConstantRangeInspection());
        myFixture.doHighlighting();

        IntentionAction constClampFix = myFixture.getAllQuickFixes().stream()
            .filter(a -> "Clamp value to maximum bound '99'".equals(a.getText()))
            .findFirst()
            .orElse(null);
        assertNotNull("Expected \"Clamp value to maximum bound '99'\" on #CONST", constClampFix);
        myFixture.launchAction(constClampFix);
        assertTrue(myFixture.getEditor().getDocument().getText().contains("#MAX_BYTE :MaxByteMetric 99"));
    }

    public void testFloatSlotIntegerLiteralOffersAppendPointZeroAsFirstQuickFix() {
        var text = """
            {
              :defs {
                :ExactLatencyMs { #exact #maxSize 8 #minIncl 0.0 #maxExcl 500.0 } :Float
              }
              :type :ExactLatencyMs
              :body 25<caret>0
            }
            """;
        myFixture.configureByText("float_int_append.stvn", text);
        myFixture.doHighlighting();

        List<IntentionAction> quickFixes = myFixture.getAllQuickFixes();
        String expectedAppendLabel = "Append '.0' to integer value '250.0'";
        IntentionAction appendFix = quickFixes.stream()
            .filter(a -> expectedAppendLabel.equals(a.getText()))
            .findFirst()
            .orElse(null);
        assertNotNull("Expected '" + expectedAppendLabel + "', found: "
            + quickFixes.stream().map(IntentionAction::getText).toList(), appendFix);
        assertEquals("Expected Append '.0' quick-fix to be offered ahead of exemplar replacement",
            expectedAppendLabel, quickFixes.get(0).getText());

        myFixture.launchAction(appendFix);
        assertTrue("Expected integer 250 to be converted to 250.0",
            myFixture.getEditor().getDocument().getText().contains(":body 250.0"));
    }

    public void testExactFloatPrecisionOverflowOrdersRoundThenTruncateThenExemplar() {
        var text = """
            {
              :defs {
                :ExactPrice5Digits { #exact #maxSize 5 } :Float
              }
              :type :ExactPrice5Digits
              :body 123.<caret>456
            }
            """;
        myFixture.configureByText("exact_float_precision_priority.stvn", text);
        myFixture.doHighlighting();

        List<IntentionAction> quickFixes = myFixture.getAllQuickFixes();
        List<String> labels = quickFixes.stream().map(IntentionAction::getText).toList();
        assertTrue("Expected at least 3 quick-fixes on 123.456, found: " + labels, quickFixes.size() >= 3);
        assertEquals(
            "Index 0 must be Round quick-fix",
            "Round value to #maxSize 5 significant digits '123.46'",
            quickFixes.get(0).getText()
        );
        assertEquals(
            "Index 1 must be Truncate quick-fix",
            "Truncate value to #maxSize 5 significant digits '123.45'",
            quickFixes.get(1).getText()
        );
        assertEquals(
            "Index 2 must be Replace with exemplar quick-fix",
            "Replace with exemplar value '0.0'",
            quickFixes.get(2).getText()
        );

        myFixture.launchAction(quickFixes.get(0));
        assertTrue(
            "Expected 123.456 to be rounded to 123.46",
            myFixture.getEditor().getDocument().getText().contains(":body 123.46")
        );
    }

    public void testStage5SiblingQuickFixesAndHoverCardsResilientWhileSlot0HasProhibitedUnderscores() {
        var text = """
            {
              :defs {
                :Uint128Token { #unsigned #size 128 #minIncl 100000000000000000000 } :Int
                :ExactPrice5Digits { #exact #maxSize 5 } :Float
                :Stage5Payload :Tuple(
                  :Uint128Token
                  :Uint128Token
                  :ExactPrice5Digits
                  :ExactPrice5Digits
                )
              }
              :type :Stage5Payload
              :body (
                0x1000_0000_0000_0000_0001
                500
                123.456
                250
              )
            }
            """;
        myFixture.configureByText("stage5_sibling_resilience.stvn", text);
        myFixture.doHighlighting();

        var docProvider = new org.stvnadore.plugin.documentation.StvnDocumentationProvider();
        var file = myFixture.getFile();
        var editor = myFixture.getEditor();

        // 1. Slot 0: 0x1000_0000_0000_0000_0001
        int slot0Offset = text.indexOf("0x1000_0000_0000_0000_0001") + 2;
        editor.getCaretModel().moveToOffset(slot0Offset);
        var slot0Fixes = myFixture.filterAvailableIntentions(
            "Remove prohibited underscores from numeric literal '0x10000000000000000001'"
        );
        assertFalse("Slot 0 must offer prohibited underscore removal quick-fix", slot0Fixes.isEmpty());
        var slot0Elem = file.findElementAt(slot0Offset);
        assertNotNull(slot0Elem);
        var slot0DocElem = docProvider.getCustomDocumentationElement(editor, file, slot0Elem, slot0Offset);
        assertNotNull("Slot 0 documentation element must not be null while underscores are present", slot0DocElem);
        String slot0Doc = docProvider.generateDoc(slot0DocElem, slot0Elem);
        assertNotNull("Slot 0 hover card must not be null", slot0Doc);
        assertTrue(
            "Slot 0 hover card must display violation status:\n" + slot0Doc,
            slot0Doc.contains("In Violation") || slot0Doc.contains("Violated")
        );

        // 2. Slot 1: 500 (while Slot 0 still has prohibited underscores!)
        int slot1Offset = text.indexOf("500") + 1;
        editor.getCaretModel().moveToOffset(slot1Offset);
        var slot1Fixes = myFixture.filterAvailableIntentions(
            "Clamp value to minimum bound '100000000000000000000'"
        );
        assertFalse(
            "Slot 1 (500) must offer Clamp quick-fix even while Slot 0 has prohibited underscores",
            slot1Fixes.isEmpty()
        );
        var slot1Elem = file.findElementAt(slot1Offset);
        assertNotNull(slot1Elem);
        var slot1DocElem = docProvider.getCustomDocumentationElement(editor, file, slot1Elem, slot1Offset);
        assertNotNull("Slot 1 documentation element must not be null while Slot 0 has underscores", slot1DocElem);
        String slot1Doc = docProvider.generateDoc(slot1DocElem, slot1Elem);
        assertNotNull("Slot 1 hover card must not be null", slot1Doc);
        assertTrue(
            "Slot 1 hover card must display violation status:\n" + slot1Doc,
            slot1Doc.contains("In Violation") || slot1Doc.contains("Violated")
        );

        // 3. Slot 2: 123.456 (while Slot 0 still has prohibited underscores!)
        int slot2Offset = text.indexOf("123.456") + 2;
        editor.getCaretModel().moveToOffset(slot2Offset);
        var slot2RoundFixes = myFixture.filterAvailableIntentions(
            "Round value to #maxSize 5 significant digits '123.46'"
        );
        var slot2TruncateFixes = myFixture.filterAvailableIntentions(
            "Truncate value to #maxSize 5 significant digits '123.45'"
        );
        assertFalse(
            "Slot 2 (123.456) must offer Round quick-fix while Slot 0 has underscores",
            slot2RoundFixes.isEmpty()
        );
        assertFalse(
            "Slot 2 (123.456) must offer Truncate quick-fix while Slot 0 has underscores",
            slot2TruncateFixes.isEmpty()
        );
        var slot2Elem = file.findElementAt(slot2Offset);
        assertNotNull(slot2Elem);
        var slot2DocElem = docProvider.getCustomDocumentationElement(editor, file, slot2Elem, slot2Offset);
        assertNotNull("Slot 2 documentation element must not be null while Slot 0 has underscores", slot2DocElem);
        String slot2Doc = docProvider.generateDoc(slot2DocElem, slot2Elem);
        assertNotNull("Slot 2 hover card must not be null", slot2Doc);
        assertTrue(
            "Slot 2 hover card must display violation status:\n" + slot2Doc,
            slot2Doc.contains("In Violation") || slot2Doc.contains("Violated")
        );

        // 4. Slot 3: 250 (while Slot 0 still has prohibited underscores!)
        int slot3Offset = text.indexOf("250") + 1;
        editor.getCaretModel().moveToOffset(slot3Offset);
        var slot3AppendFixes = myFixture.filterAvailableIntentions(
            "Append '.0' to integer value '250.0'"
        );
        assertFalse(
            "Slot 3 (250) must offer Append '.0' quick-fix while Slot 0 has underscores",
            slot3AppendFixes.isEmpty()
        );
        var slot3Elem = file.findElementAt(slot3Offset);
        assertNotNull(slot3Elem);
        var slot3DocElem = docProvider.getCustomDocumentationElement(editor, file, slot3Elem, slot3Offset);
        assertNotNull("Slot 3 documentation element must not be null while Slot 0 has underscores", slot3DocElem);
        String slot3Doc = docProvider.generateDoc(slot3DocElem, slot3Elem);
        assertNotNull("Slot 3 hover card must not be null", slot3Doc);
        assertTrue(
            "Slot 3 hover card must display violation status:\n" + slot3Doc,
            slot3Doc.contains("In Violation") || slot3Doc.contains("Violated")
        );
    }

    public void testStage7OptionSomeScalarArityOneTupleUnwrapQuickFix() {
        var text = """
            {
              :defs {
                :OptionalCount :Option({ #unsigned #size 16 } :Int)
              }
              :type :OptionalCount
              :body #Some (<caret>42)
            }
            """;
        myFixture.configureByText("stage7_option_some_tuple.stvn", text);
        myFixture.doHighlighting();

        List<IntentionAction> quickFixes = myFixture.getAllQuickFixes();
        List<String> labels = quickFixes.stream().map(IntentionAction::getText).toList();
        assertTrue("Expected at least 2 quick-fixes on (42), found: " + labels, quickFixes.size() >= 2);
        assertEquals(
            "Primary quick-fix must unwrap parentheses around scalar value '42'",
            "Unwrap parentheses around scalar value '42'",
            quickFixes.get(0).getText()
        );
        assertEquals(
            "Secondary quick-fix must be exemplar replacement",
            "Replace with exemplar value '0'",
            quickFixes.get(1).getText()
        );

        myFixture.launchAction(quickFixes.get(0));
        assertTrue(
            "Unwrapping (42) must produce ':body #Some 42'",
            myFixture.getEditor().getDocument().getText().contains(":body #Some 42")
        );
    }

    public void testStage8StringLexicographicalBoundsProximityOrderedClampQuickFixes() {
        var upperViolationText = """
            {
              :defs {
                :BoundedLexCode {
                  #minSize 4
                  #maxSize 4
                  #minIncl "B000"
                  #maxIncl "M999"
                } :String
              }
              :type :BoundedLexCode
              :body "Z9<caret>99"
            }
            """;
        myFixture.configureByText("stage8_string_upper_clamp.stvn", upperViolationText);
        myFixture.doHighlighting();

        List<IntentionAction> upperFixes = myFixture.getAllQuickFixes();
        List<String> upperLabels = upperFixes.stream().map(IntentionAction::getText).toList();
        assertEquals(
            "Expected proximity-ordered maximum then minimum clamp fixes without duplicate exemplar fix",
            List.of(
                "Clamp value to maximum bound '\"M999\"'",
                "Clamp value to minimum bound '\"B000\"'"
            ),
            upperLabels
        );
        myFixture.launchAction(upperFixes.get(0));
        assertTrue(myFixture.getEditor().getDocument().getText().contains(":body \"M999\""));

        var lowerViolationText = """
            {
              :defs {
                :BoundedLexCode {
                  #minSize 4
                  #maxSize 4
                  #minIncl "B000"
                  #maxIncl "M999"
                } :String
              }
              :type :BoundedLexCode
              :body "A0<caret>00"
            }
            """;
        myFixture.configureByText("stage8_string_lower_clamp.stvn", lowerViolationText);
        myFixture.doHighlighting();

        List<IntentionAction> lowerFixes = myFixture.getAllQuickFixes();
        List<String> lowerLabels = lowerFixes.stream().map(IntentionAction::getText).toList();
        assertEquals(
            "Expected proximity-ordered minimum then maximum clamp fixes without duplicate exemplar fix",
            List.of(
                "Clamp value to minimum bound '\"B000\"'",
                "Clamp value to maximum bound '\"M999\"'"
            ),
            lowerLabels
        );
        myFixture.launchAction(lowerFixes.get(0));
        assertTrue(myFixture.getEditor().getDocument().getText().contains(":body \"B000\""));
    }

    public void testStage9CrossFileIncludeAliasIntegerBoundClampingAndExemplarQuickFixes() {
        myFixture.addFileToProject(
            "gauntlet_v2_shared_defs.stvn_di",
            """
            {
              :meta {
                #name "gauntlet_v2_shared_defs"
                #kind #DEFS_INCLUDE
              }
              :defs {
                :package :com/acme/shared/ledger {
                  :LedgerChannel {
                    #unsigned
                    #size 16
                    #minIncl 1024
                  } :Int
                }
              }
            }
            """
        );
        var text = """
            {
              :meta {
                #name "stage9_imported_ledger"
                #kind #BODY_INCLUDE
              }
              :defs {
                :include [ "./gauntlet_v2_shared_defs.stvn_di" ]
                :use [
                  :com/acme/shared/ledger
                  { #strip }
                  {
                    :LedgerChannel :ImportedLedgerChannel
                  }
                ]
              }
              :type :ImportedLedgerChannel
              :body 5<caret>00
            }
            """;
        myFixture.configureByText("stage9_imported_ledger.stvn_i", text);
        myFixture.doHighlighting();

        List<IntentionAction> fixes = myFixture.getAllQuickFixes().stream()
            .filter(a -> !a.getText().startsWith("Open included module"))
            .toList();
        List<String> labels = fixes.stream().map(IntentionAction::getText).toList();
        assertEquals("Expected 2 non-duplicate clamp quick-fixes on 500, found: " + labels, 2, fixes.size());
        assertEquals("Clamp value to minimum bound '1024'", fixes.get(0).getText());
        assertEquals("Clamp value to maximum bound '65535'", fixes.get(1).getText());
        assertFalse("Exemplar duplicating minimum clamp '1024' must be suppressed", labels.contains("Replace with exemplar value '1024'"));

        myFixture.launchAction(fixes.get(0));
        assertTrue(myFixture.getEditor().getDocument().getText().contains(":body 1024"));
    }

    public void testTarget3IntProximityOrderedMinAndMaxClampFixesOnConstBounds() {
        var belowMinText = """
            {
              :defs {
                #PORT_MIN_INCL :Int 1024
                #PORT_MAX_EXCL :Int 4096
                :DynamicPortChannel {
                  #unsigned
                  #size 16
                  #minIncl #PORT_MIN_INCL
                  #maxExcl #PORT_MAX_EXCL
                } :Int
              }
              :type :DynamicPortChannel
              :body 5<caret>12
            }
            """;
        myFixture.configureByText("target3_int_below_min.stvn", belowMinText);
        myFixture.doHighlighting();

        List<IntentionAction> belowFixes = myFixture.getAllQuickFixes();
        List<String> belowLabels = belowFixes.stream().map(IntentionAction::getText).toList();
        assertEquals("Expected 2 proximity-ordered clamp quick-fixes on 512, found: " + belowLabels, 2, belowFixes.size());
        assertEquals("Clamp value to minimum bound '1024'", belowFixes.get(0).getText());
        assertEquals("Clamp value to maximum bound '4095'", belowFixes.get(1).getText());
        assertFalse("Duplicate exemplar '1024' must be suppressed", belowLabels.contains("Replace with exemplar value '1024'"));

        var aboveMaxText = """
            {
              :defs {
                #PORT_MIN_INCL :Int 1024
                #PORT_MAX_EXCL :Int 4096
                :DynamicPortChannel {
                  #unsigned
                  #size 16
                  #minIncl #PORT_MIN_INCL
                  #maxExcl #PORT_MAX_EXCL
                } :Int
              }
              :type :DynamicPortChannel
              :body 81<caret>92
            }
            """;
        myFixture.configureByText("target3_int_above_max.stvn", aboveMaxText);
        myFixture.doHighlighting();

        List<IntentionAction> aboveFixes = myFixture.getAllQuickFixes();
        List<String> aboveLabels = aboveFixes.stream().map(IntentionAction::getText).toList();
        assertEquals("Expected 2 proximity-ordered clamp quick-fixes on 8192, found: " + aboveLabels, 2, aboveFixes.size());
        assertEquals("Clamp value to maximum bound '4095'", aboveFixes.get(0).getText());
        assertEquals("Clamp value to minimum bound '1024'", aboveFixes.get(1).getText());
        assertFalse("Duplicate exemplar '1024' must be suppressed", aboveLabels.contains("Replace with exemplar value '1024'"));
    }

    public void testTarget4UuidLowerCaseConvertCaseRandomUuidAndValidExemplar() {
        var text = """
            {
              :defs {
                :use [
                  :org/stvnadore/prelude
                  { #strip }
                ]
              }
              :type :UuidLowerCase
              :body "550E8400-E29B-41D4-<caret>A716-446655440000"
            }
            """;
        myFixture.configureByText("target4_uuid_lowercase.stvn", text);
        myFixture.doHighlighting();

        List<IntentionAction> fixes = myFixture.getAllQuickFixes();
        List<String> labels = fixes.stream().map(IntentionAction::getText).toList();
        assertTrue("Expected at least 3 quick-fixes on uppercase UUID, found: " + labels, fixes.size() >= 3);

        assertEquals(
            "Top quick-fix must convert uppercase UUID to lowercase in-place",
            "Convert string to lowercase '\"550e8400-e29b-41d4-a716-446655440000\"'",
            fixes.get(0).getText()
        );
        assertTrue(
            "Must offer random lowercase UUID quick-fix, found: " + labels,
            labels.stream().anyMatch(l -> l.startsWith("Replace with random lowercase UUID '\""))
        );
        assertTrue(
            "Exemplar quick-fix must use canonical valid lowercase UUID, found: " + labels,
            labels.contains("Replace with exemplar value '\"550e8400-e29b-41d4-a716-446655440000\"'")
        );
        assertFalse(
            "Exemplar quick-fix must never offer invalid padded 'exampleaaa...'",
            labels.stream().anyMatch(l -> l.contains("exampleaaa"))
        );

        myFixture.launchAction(fixes.get(0));
        assertTrue(
            myFixture.getEditor().getDocument().getText().contains(":body \"550e8400-e29b-41d4-a716-446655440000\"")
        );
    }

    public void testTarget5DateTimeProximityOrderedClampFixesAheadOfLiveCurrentTime() {
        var text = """
            {
              :defs {
                #WINDOW_OPEN_ISO :String "2026-01-01T00:00:00Z"
                #WINDOW_CLOSE_ISO :String "2027-01-01T00:00:00Z"
                :BoundedAuditWindow {
                  #offset
                  #minIncl #WINDOW_OPEN_ISO
                  #maxExcl #WINDOW_CLOSE_ISO
                } :DateTime
              }
              :type :BoundedAuditWindow
              :body "2027-06-15<caret>T00:00:00Z"
            }
            """;
        myFixture.configureByText("target5_datetime_clamp.stvn", text);
        myFixture.doHighlighting();

        List<IntentionAction> fixes = myFixture.getAllQuickFixes();
        List<String> labels = fixes.stream().map(IntentionAction::getText).toList();
        assertTrue("Expected at least 3 quick-fixes on out-of-bounds DateTime, found: " + labels, fixes.size() >= 3);

        assertEquals("Clamp value to maximum bound '\"2026-12-31T23:59:59Z\"'", fixes.get(0).getText());
        assertEquals("Clamp value to minimum bound '\"2026-01-01T00:00:00Z\"'", fixes.get(1).getText());
        assertEquals("Replace with current #offset :DateTime", fixes.get(2).getText());

        myFixture.launchAction(fixes.get(0));
        assertTrue(
            myFixture.getEditor().getDocument().getText().contains(":body \"2026-12-31T23:59:59Z\"")
        );
    }

    public void testTarget6TimeEpochRescaleFixTopPriorityAheadOfBoundClampFixes() {
        var text = """
            {
              :defs {
                #EPOCH_2024_START_SEC :Int 1704067200
                #EPOCH_2025_END_SEC :Int 1735689600
                :BoundedEpochSec {
                  #s
                  #minIncl #EPOCH_2024_START_SEC
                  #maxExcl #EPOCH_2025_END_SEC
                } :TimeEpoch
              }
              :type :BoundedEpochSec
              :body 1711929<caret>600000
            }
            """;
        myFixture.configureByText("target6_epoch_rescale_priority.stvn", text);
        myFixture.enableInspections(new StvnSuspiciousEpochMagnitudeInspection());
        myFixture.doHighlighting();

        List<IntentionAction> fixes = myFixture.getAllQuickFixes();
        List<String> labels = fixes.stream().map(IntentionAction::getText).toList();
        assertTrue("Expected at least 4 quick-fixes on 1711929600000, found: " + labels, fixes.size() >= 4);

        assertEquals(
            "Top quick-fix must be scale-divisor rescaling",
            "Rescale literal to '1711929600' (match declared '#s' scale)",
            fixes.get(0).getText()
        );
        long rescaleCount = labels.stream()
            .filter(l -> l.equals("Rescale literal to '1711929600' (match declared '#s' scale)"))
            .count();
        assertEquals("Must not register duplicate rescale quick-fix from warning inspection", 1L, rescaleCount);
        assertEquals("Clamp value to maximum bound '1735689599'", fixes.get(1).getText());
        assertEquals("Clamp value to minimum bound '1704067200'", fixes.get(2).getText());

        myFixture.launchAction(fixes.get(0));
        assertTrue(
            myFixture.getEditor().getDocument().getText().contains(":body 1711929600")
        );
    }

    public void testCycleSafeExemplarGenerationOnGuardedAndUnguardedSchemas() {
        var text = """
            {
              :defs {
                :CycleAlpha :CycleBeta
                :CycleBeta :CycleAlpha
                :DerivedFromCycle :CycleAlpha
                :NodeWeight { #unsigned #size 16 #minIncl 1 } :Int
                :UnguardedTupleCycle :Tuple(:NodeWeight :UnguardedTupleCycle)
                :BadNonEmptySeqCycle :Tuple(:NodeWeight { #minSize 1 } :Seq(:BadNonEmptySeqCycle))
                :BadEitherCycle :Either(:BadEitherCycle :BadEitherCycle)
                :TreeNode :Tuple(:NodeWeight :Seq(:TreeNode))
                :LinkedListNode :Tuple(:Int :Option(:LinkedListNode))
                :DecisionNode :Either(:DecisionNode :Int)
                :LeftDecisionNode :Either(:Int :LeftDecisionNode)
                :UnionDecisionNode :Union(:UnionDecisionNode :Int)
                :EvenForest :Seq(:OddBranch)
                :OddBranch :Tuple(:Int :EvenForest)
              }
              :type :Int
              :body 0
            }
            """;
        var file = myFixture.configureByText("stage12_exemplars.stvn", text);

        for (String unguardedAlias : List.of(
                ":CycleAlpha",
                ":CycleBeta",
                ":DerivedFromCycle",
                ":UnguardedTupleCycle",
                ":BadNonEmptySeqCycle",
                ":BadEitherCycle")) {
            var td = org.stvnadore.plugin.reference.StvnTypeResolver.findTypeDefinition(file, unguardedAlias);
            assertNotNull("TypeDefinition must exist for " + unguardedAlias, td);
            var ir = org.stvnadore.plugin.reference.StvnTypeResolver.resolveIrSchemaByAlias(file, unguardedAlias);
            assertNull(
                "Unguarded cycle " + unguardedAlias + " must short-circuit to null exemplar (with IR)",
                org.stvnadore.plugin.documentation.StvnExemplarValueGenerator.generateExemplar(td.getSchemaType(), ir)
            );
            assertNull(
                "Unguarded cycle " + unguardedAlias + " must short-circuit to null exemplar (PSI only)",
                org.stvnadore.plugin.documentation.StvnExemplarValueGenerator.generateExemplar(td.getSchemaType(), null)
            );
        }

        assertExemplarForAlias(file, ":TreeNode", "(1 [])");
        assertExemplarForAlias(file, ":LinkedListNode", "(0 #None)");
        assertExemplarForAlias(file, ":DecisionNode", "#Right 0");
        assertExemplarForAlias(file, ":LeftDecisionNode", "#Left 0");
        assertExemplarForAlias(file, ":UnionDecisionNode", "#2 0");
        assertExemplarForAlias(file, ":EvenForest", "[]");
        assertExemplarForAlias(file, ":OddBranch", "(0 [])");
    }

    private void assertExemplarForAlias(com.intellij.psi.PsiFile file, String alias, String expectedExemplar) {
        var td = org.stvnadore.plugin.reference.StvnTypeResolver.findTypeDefinition(file, alias);
        assertNotNull("TypeDefinition must exist for " + alias, td);
        var ir = org.stvnadore.plugin.reference.StvnTypeResolver.resolveIrSchemaByAlias(file, alias);
        assertEquals(
            "Guarded recursive schema " + alias + " must produce minimal finite exemplar",
            expectedExemplar,
            org.stvnadore.plugin.documentation.StvnExemplarValueGenerator.generateExemplar(td.getSchemaType(), ir)
        );
    }

    public void testGauntletV6Stage3Slot12ExactDecimalCapacityOverflowPriorityAndZeroErrorCompilation() {
        var template = """
            {
              :defs {
                :PrecisionRate9 {
                  #exact
                  #maxSize 9
                  #minIncl -1000.00000
                  #maxExcl 1000.00000
                } :Float
              }
              :type :PrecisionRate9
              :body 1234.56<caret>7891
            }
            """;
        myFixture.configureByText("stage3_slot12.stvn", template);
        myFixture.doHighlighting();

        List<String> labels = myFixture.getAllQuickFixes().stream()
            .map(IntentionAction::getText)
            .toList();
        // 1. Out-of-range 1234.567891 violates both #maxSize 9 and #maxExcl 1000.00000:
        //    '1234.56789' is suppressed so every offered fix resolves all constraints in a single action!
        assertEquals(
            "Out-of-range Slot 12 must suppress out-of-bounds Round/Truncate and promote Clamp max to #1",
            List.of(
                "Clamp value to maximum bound '999.99999'",
                "Clamp value to minimum bound '-1000.00000'",
                "Replace with exemplar value '0.0'"
            ),
            labels
        );

        assertQuickFixCompilesWithZeroErrors("stage3_slot12_max.stvn", template, "Clamp value to maximum bound '999.99999'");
        assertQuickFixCompilesWithZeroErrors("stage3_slot12_min.stvn", template, "Clamp value to minimum bound '-1000.00000'");
        assertQuickFixCompilesWithZeroErrors("stage3_slot12_ex.stvn", template, "Replace with exemplar value '0.0'");

        // 2. In-range 234.5678919 violates #maxSize 9 while satisfying [-1000.00000, 1000.00000):
        //    offers [Round, Truncate, Exemplar] and all 3 compile with 0 errors!
        var inRangeTemplate = """
            {
              :defs {
                :PrecisionRate9 {
                  #exact
                  #maxSize 9
                  #minIncl -1000.00000
                  #maxExcl 1000.00000
                } :Float
              }
              :type :PrecisionRate9
              :body 234.56<caret>78919
            }
            """;
        myFixture.configureByText("stage3_slot12_in_range.stvn", inRangeTemplate);
        myFixture.doHighlighting();
        List<String> inRangeLabels = myFixture.getAllQuickFixes().stream()
            .map(IntentionAction::getText)
            .toList();
        assertEquals(
            "In-range Slot 12 must offer [Round, Truncate, Exemplar] in exact priority order",
            List.of(
                "Round value to #maxSize 9 significant digits '234.567892'",
                "Truncate value to #maxSize 9 significant digits '234.567891'",
                "Replace with exemplar value '0.0'"
            ),
            inRangeLabels
        );
        assertQuickFixCompilesWithZeroErrors("stage3_slot12_in_round.stvn", inRangeTemplate, "Round value to #maxSize 9 significant digits '234.567892'");
        assertQuickFixCompilesWithZeroErrors("stage3_slot12_in_trunc.stvn", inRangeTemplate, "Truncate value to #maxSize 9 significant digits '234.567891'");
    }

    public void testGauntletV6Stage3Slot13ExactDecimalMaxExclAndUnderflowProximityClampsCompileCleanly() {
        var slot13Template = """
            {
              :defs {
                :PrecisionRate9 {
                  #exact
                  #maxSize 9
                  #minIncl -1000.00000
                  #maxExcl 1000.00000
                } :Float
              }
              :type :PrecisionRate9
              :body 1000.00<caret>000
            }
            """;
        myFixture.configureByText("stage3_slot13.stvn", slot13Template);
        myFixture.doHighlighting();

        List<String> slot13Labels = myFixture.getAllQuickFixes().stream()
            .map(IntentionAction::getText)
            .toList();
        assertEquals(
            "Slot 13 (#maxExcl 1000.00000) must step down by 1e-5 to '999.99999' ahead of '-1000.00000' and '0.0'",
            List.of(
                "Clamp value to maximum bound '999.99999'",
                "Clamp value to minimum bound '-1000.00000'",
                "Replace with exemplar value '0.0'"
            ),
            slot13Labels
        );
        assertQuickFixCompilesWithZeroErrors("stage3_slot13_max.stvn", slot13Template, "Clamp value to maximum bound '999.99999'");
        assertQuickFixCompilesWithZeroErrors("stage3_slot13_min.stvn", slot13Template, "Clamp value to minimum bound '-1000.00000'");

        var underflowTemplate = """
            {
              :defs {
                :PrecisionRate9 {
                  #exact
                  #maxSize 9
                  #minIncl -1000.00000
                  #maxExcl 1000.00000
                } :Float
              }
              :type :PrecisionRate9
              :body -200<caret>0.0
            }
            """;
        myFixture.configureByText("stage3_underflow.stvn", underflowTemplate);
        myFixture.doHighlighting();

        List<String> underflowLabels = myFixture.getAllQuickFixes().stream()
            .map(IntentionAction::getText)
            .toList();
        assertEquals(
            "Underflow (-2000.0) must rank minimum clamp '-1000.00000' (TOP) ahead of maximum clamp '999.99999' (HIGH)",
            List.of(
                "Clamp value to minimum bound '-1000.00000'",
                "Clamp value to maximum bound '999.99999'",
                "Replace with exemplar value '0.0'"
            ),
            underflowLabels
        );
        assertQuickFixCompilesWithZeroErrors("stage3_underflow_min.stvn", underflowTemplate, "Clamp value to minimum bound '-1000.00000'");
        assertQuickFixCompilesWithZeroErrors("stage3_underflow_max.stvn", underflowTemplate, "Clamp value to maximum bound '999.99999'");
    }

    public void testGauntletV6Stage3Slot10OpenRatio32AndSlot11RawFloat32ClampsCompileCleanly() {
        var slot10Template = """
            {
              :defs {
                :OpenRatio32 {
                  #size 32
                  #minExcl -1.0
                  #maxExcl 1.0
                } :Float
              }
              :type :OpenRatio32
              :body -1.<caret>0
            }
            """;
        myFixture.configureByText("stage3_slot10.stvn", slot10Template);
        myFixture.doHighlighting();

        List<String> slot10Labels = myFixture.getAllQuickFixes().stream()
            .filter(a -> a.isAvailable(getProject(), myFixture.getEditor(), myFixture.getFile()))
            .map(IntentionAction::getText)
            .toList();
        assertEquals(
            List.of(
                "Clamp value to minimum bound '-0.9'",
                "Clamp value to maximum bound '0.9'",
                "Replace with exemplar value '0.0'"
            ),
            slot10Labels
        );
        assertQuickFixCompilesWithZeroErrors("stage3_slot10_min.stvn", slot10Template, "Clamp value to minimum bound '-0.9'");
        assertQuickFixCompilesWithZeroErrors("stage3_slot10_max.stvn", slot10Template, "Clamp value to maximum bound '0.9'");

        var slot11Template = """
            {
              :defs {
                :RawFloat32 { #size 32 } :Float
              }
              :type :RawFloat32
              :body 3.50<caret>e+38
            }
            """;
        myFixture.configureByText("stage3_slot11.stvn", slot11Template);
        myFixture.doHighlighting();

        List<String> slot11Labels = myFixture.getAllQuickFixes().stream()
            .filter(a -> a.isAvailable(getProject(), myFixture.getEditor(), myFixture.getFile()))
            .map(IntentionAction::getText)
            .toList();
        assertEquals(
            List.of(
                "Clamp value to maximum bound '3.4028235e+38'",
                "Clamp value to minimum bound '-3.4028235e+38'",
                "Replace with exemplar value '0.0'"
            ),
            slot11Labels
        );
        assertQuickFixCompilesWithZeroErrors("stage3_slot11_max.stvn", slot11Template, "Clamp value to maximum bound '3.4028235e+38'");
        assertQuickFixCompilesWithZeroErrors("stage3_slot11_min.stvn", slot11Template, "Clamp value to minimum bound '-3.4028235e+38'");
    }

    public void testNarrowOpenIntervalAndTightMaxSizeExactDecimalClampEdgeCases() {
        var narrowTemplate = """
            {
              :defs {
                :NarrowBand { #minExcl 0.0 #maxExcl 0.1 } :Float
              }
              :type :NarrowBand
              :body 0.<caret>0
            }
            """;
        myFixture.configureByText("narrow_band.stvn", narrowTemplate);
        myFixture.doHighlighting();

        List<String> narrowLabels = myFixture.getAllQuickFixes().stream()
            .filter(a -> a.isAvailable(getProject(), myFixture.getEditor(), myFixture.getFile()))
            .map(IntentionAction::getText)
            .toList();
        assertEquals(
            "Narrow open interval (0.0, 0.1) must refine step scale to s=2 ('0.01' and '0.09') and suppress duplicate exemplar",
            List.of(
                "Clamp value to minimum bound '0.01'",
                "Clamp value to maximum bound '0.09'"
            ),
            narrowLabels
        );
        assertQuickFixCompilesWithZeroErrors("narrow_band_min.stvn", narrowTemplate, "Clamp value to minimum bound '0.01'");
        assertQuickFixCompilesWithZeroErrors("narrow_band_max.stvn", narrowTemplate, "Clamp value to maximum bound '0.09'");

        var tightExactTemplate = """
            {
              :defs {
                :TwoSigPercent { #exact #maxSize 2 #minIncl 0.0 #maxExcl 100.0 } :Float
              }
              :type :TwoSigPercent
              :body 1.0<caret>e+2
            }
            """;
        myFixture.configureByText("tight_exact.stvn", tightExactTemplate);
        myFixture.doHighlighting();

        List<String> tightLabels = myFixture.getAllQuickFixes().stream()
            .map(IntentionAction::getText)
            .toList();
        assertEquals(
            "Tight #maxSize 2 on #maxExcl 100.0 must format 99 as scientific '9.9e+1' (precision=2) and suppress duplicate '0.0' exemplar",
            List.of(
                "Clamp value to maximum bound '9.9e+1'",
                "Clamp value to minimum bound '0.0'"
            ),
            tightLabels
        );
        assertQuickFixCompilesWithZeroErrors("tight_exact_max.stvn", tightExactTemplate, "Clamp value to maximum bound '9.9e+1'");
        assertQuickFixCompilesWithZeroErrors("tight_exact_min.stvn", tightExactTemplate, "Clamp value to minimum bound '0.0'");
    }

    private void assertQuickFixCompilesWithZeroErrors(String fileName, String contentWithCaret, String targetFixLabel) {
        myFixture.configureByText(fileName, contentWithCaret);
        myFixture.doHighlighting();
        IntentionAction fix = myFixture.getAllQuickFixes().stream()
            .filter(a -> targetFixLabel.equals(a.getText()))
            .findFirst()
            .orElseThrow(() -> new AssertionError("Missing quick-fix: " + targetFixLabel));
        String preview = myFixture.getIntentionPreviewText(fix);
        assertNotNull("Intention Preview must render DIFF for: " + targetFixLabel, preview);
        myFixture.launchAction(fix);

        String updatedText = myFixture.getFile().getText();
        var compileResult = org.stvnadore.core.StvnCompiler.compileToResult(
            updatedText,
            fileName,
            org.stvnadore.core.StvnParserConfig.DEFAULT
        );
        var errors = compileResult.diagnostics().stream()
            .filter(d -> d.severity() == org.stvnadore.core.StvnDiagnostic.DiagnosticSeverity.ERROR)
            .toList();
        assertTrue(
            "Clamped document after '" + targetFixLabel + "' must compile with 0 errors, found: "
                + errors + "\nUpdated text:\n" + updatedText,
            errors.isEmpty()
        );
    }
}
