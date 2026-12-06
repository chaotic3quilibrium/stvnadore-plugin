package org.stvnadore.plugin.util;

import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;
import org.stvnadore.plugin.util.StvnFencedStringDelimiterUtil.DelimiterSide;
import org.stvnadore.plugin.util.StvnFencedStringDelimiterUtil.FencedDelimiterSpan;
import org.stvnadore.plugin.util.StvnFencedStringDelimiterUtil.SpanRange;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Headless JUnit 5 unit tests verifying {@link StvnFencedStringDelimiterUtil} across Rule {@code STR-04}
 * tagged fenced strings, malformed input rejection, line-distance and offset tie-break snapping,
 * interior vs. delimiter caret boundary classification, and {@code finalTagDelta} caret restoration math.
 */
@NullMarked
final class StvnFencedStringDelimiterUtilUnitTest {

    @Test
    void parseTaggedRegexSingleLineBodyInlineClosingFence() {
        String token = "\"\"\"[REGEX]\n  ^[a-z0-9]+(?:\\.[a-z0-9]+)+$[REGEX]\"\"\"";
        int baseOffset = 42;

        FencedDelimiterSpan span = StvnFencedStringDelimiterUtil.parse(token, baseOffset).orElseThrow();

        assertEquals("REGEX", span.tag());
        assertEquals(new SpanRange(42, 42 + token.length()), span.fullRange());
        assertEquals(new SpanRange(42, 52), span.openDelimiterRange());
        assertEquals(new SpanRange(46, 51), span.openTagRange());
        assertEquals(45, span.openAnchorOffset());
        assertEquals(53, span.openLineBreakEndOffset());

        int expectedCloseStart = 42 + token.length() - 10;
        assertEquals(new SpanRange(52, expectedCloseStart), span.interiorBodyRange());
        assertEquals(new SpanRange(53, expectedCloseStart), span.bodyContentRange());
        assertEquals(new SpanRange(expectedCloseStart, 42 + token.length()), span.closeDelimiterRange());
        assertEquals(new SpanRange(expectedCloseStart + 1, 42 + token.length() - 4), span.closeTagRange());
        assertEquals(expectedCloseStart, span.closeAnchorOffset());
        assertTrue(span.isCaretOnOpenDelimiter(span.openAnchorOffset()));
        assertTrue(span.isCaretOnCloseDelimiter(span.closeAnchorOffset()));

        assertTrue(span.containsCaretInclusive(42));
        assertTrue(span.containsCaretInclusive(42 + token.length()));
        assertFalse(span.containsCaretInclusive(41));
        assertFalse(span.containsCaretInclusive(42 + token.length() + 1));
    }

    @Test
    void parseMultiLineBodyEmptyBodyAndAllHeaderLineEndings() {
        String multiLine = "\"\"\"[SQL_2026-v1]\n  SELECT id\n  FROM events;\n[SQL_2026-v1]\"\"\"";
        FencedDelimiterSpan sqlSpan = StvnFencedStringDelimiterUtil.parse(multiLine, 10).orElseThrow();
        assertEquals("SQL_2026-v1", sqlSpan.tag());
        assertEquals(new SpanRange(10, 26), sqlSpan.openDelimiterRange());
        assertEquals(new SpanRange(14, 25), sqlSpan.openTagRange());
        assertEquals(13, sqlSpan.openAnchorOffset());
        assertEquals(27, sqlSpan.openLineBreakEndOffset());
        assertEquals(new SpanRange(10 + multiLine.length() - 16, 10 + multiLine.length()), sqlSpan.closeDelimiterRange());
        assertEquals(10 + multiLine.length() - 16, sqlSpan.closeAnchorOffset());

        String emptyBody = "\"\"\"[A]\n[A]\"\"\"";
        FencedDelimiterSpan emptySpan = StvnFencedStringDelimiterUtil.parse(emptyBody, 0).orElseThrow();
        assertEquals("A", emptySpan.tag());
        assertEquals(3, emptySpan.openAnchorOffset());
        assertEquals(7, emptySpan.openLineBreakEndOffset());
        assertEquals(new SpanRange(6, 7), emptySpan.interiorBodyRange());
        assertEquals(new SpanRange(7, 7), emptySpan.bodyContentRange());
        assertEquals(7, emptySpan.closeAnchorOffset());
        assertTrue(emptySpan.openAnchorOffset() < emptySpan.closeAnchorOffset());
        assertFalse(emptySpan.isCaretInInteriorBody(7));

        String crlfHeader = "\"\"\"[RAW] \t\r\n  payload\r\n[RAW]\"\"\"";
        FencedDelimiterSpan crlfSpan = StvnFencedStringDelimiterUtil.parse(crlfHeader, 5).orElseThrow();
        assertEquals(8, crlfSpan.openAnchorOffset());
        assertEquals(5 + 12, crlfSpan.openLineBreakEndOffset());
        assertEquals(5 + crlfHeader.length() - 8, crlfSpan.closeAnchorOffset());
        assertFalse(crlfSpan.isCaretInInteriorBody(5 + 9));
        assertTrue(crlfSpan.isCaretInInteriorBody(5 + 12));

        String crHeader = "\"\"\"[RAW]\rpayload[RAW]\"\"\"";
        FencedDelimiterSpan crSpan = StvnFencedStringDelimiterUtil.parse(crHeader, 0).orElseThrow();
        assertEquals(3, crSpan.openAnchorOffset());
        assertEquals(9, crSpan.openLineBreakEndOffset());
        assertEquals(crHeader.length() - 8, crSpan.closeAnchorOffset());
    }

    @Test
    void parseRecursivelyNestedFencedStringTargetsOuterDelimitersOnly() {
        String nested = "\"\"\"[OUTER]\n  \"\"\"[INNER]\n  nested\n  [INNER]\"\"\"\n[OUTER]\"\"\"";
        FencedDelimiterSpan span = StvnFencedStringDelimiterUtil.parse(nested, 20).orElseThrow();

        assertEquals("OUTER", span.tag());
        assertEquals(new SpanRange(20, 30), span.openDelimiterRange());
        assertEquals(23, span.openAnchorOffset());
        assertEquals(new SpanRange(20 + nested.length() - 10, 20 + nested.length()), span.closeDelimiterRange());
        assertEquals(20 + nested.length() - 10, span.closeAnchorOffset());
        assertTrue(StvnFencedStringDelimiterUtil.hasPayloadCollision(
            nested.substring(11, nested.length() - 10), "INNER"
        ));
        assertFalse(StvnFencedStringDelimiterUtil.hasPayloadCollision(
            nested.substring(11, nested.length() - 10), "ENCLOSING"
        ));
    }

    @Test
    void rejectsMalformedUntaggedEmptyMismatchedUnclosedAndPrematurelyClosedTokens() {
        assertTrue(StvnFencedStringDelimiterUtil.parse(null, 0).isEmpty());
        assertTrue(StvnFencedStringDelimiterUtil.parse("\"\"\"[RAW]\n[RAW]\"\"\"", -1).isEmpty());
        assertTrue(StvnFencedStringDelimiterUtil.parse("\"\"\"\nhello\n\"\"\"", 0).isEmpty());
        assertTrue(StvnFencedStringDelimiterUtil.parse("\"\"\"[]\nhello\n[]\"\"\"", 0).isEmpty());
        assertTrue(StvnFencedStringDelimiterUtil.parse("\"\"\"[RAW]single_line[RAW]\"\"\"", 0).isEmpty());
        assertTrue(StvnFencedStringDelimiterUtil.parse("\"\"\"[RAW] extra\nhello\n[RAW]\"\"\"", 0).isEmpty());
        assertTrue(StvnFencedStringDelimiterUtil.parse("\"\"\"[C++]\nhello\n[C++]\"\"\"", 0).isEmpty());
        assertTrue(StvnFencedStringDelimiterUtil.parse("\"\"\"[RAW 1]\nhello\n[RAW 1]\"\"\"", 0).isEmpty());
        assertTrue(StvnFencedStringDelimiterUtil.parse("\"\"\"[OPEN]\nhello\n[CLOSE]\"\"\"", 0).isEmpty());
        assertTrue(StvnFencedStringDelimiterUtil.parse("\"\"\"[UNCLOSED]\nhello", 0).isEmpty());
        assertTrue(StvnFencedStringDelimiterUtil.parse("\"\"\"[RAW]\nmid[RAW]\"\"\"\ntail[RAW]\"\"\"", 0).isEmpty());

        String overlongTag = "A".repeat(257);
        assertTrue(StvnFencedStringDelimiterUtil.parse(
            "\"\"\"[" + overlongTag + "]\nx\n[" + overlongTag + "]\"\"\"", 0
        ).isEmpty());

        String maxValidTag = "A".repeat(256);
        assertTrue(StvnFencedStringDelimiterUtil.parse(
            "\"\"\"[" + maxValidTag + "]\nx\n[" + maxValidTag + "]\"\"\"", 0
        ).isPresent());

        assertThrows(IllegalArgumentException.class, () -> new SpanRange(10, 9));
    }

    @Test
    void selectNearestDelimiterUsesLineDistanceThenCharOffsetThenOpenTieBreak() {
        // """[RAW]\n0123456789\n[RAW]""" -> len = 8 + 1 + 10 + 1 + 8 = 28
        // openDelimiterRange = [0, 8), openLineBreakEnd = 9, closeDelimiterRange = [20, 28)
        String equidistant = "\"\"\"[RAW]\n0123456789\n[RAW]\"\"\"";
        FencedDelimiterSpan span = StvnFencedStringDelimiterUtil.parse(equidistant, 0).orElseThrow();

        // Direct delimiter hits
        assertEquals(DelimiterSide.OPEN, StvnFencedStringDelimiterUtil.selectNearestDelimiter(span, 0, 0, 0, 2));
        assertEquals(DelimiterSide.OPEN, StvnFencedStringDelimiterUtil.selectNearestDelimiter(span, 8, 0, 0, 2));
        assertEquals(DelimiterSide.CLOSE, StvnFencedStringDelimiterUtil.selectNearestDelimiter(span, 20, 2, 0, 2));
        assertEquals(DelimiterSide.CLOSE, StvnFencedStringDelimiterUtil.selectNearestDelimiter(span, 28, 2, 0, 2));

        // Multi-hundred-line body: line distance wins strictly
        assertEquals(DelimiterSide.OPEN, StvnFencedStringDelimiterUtil.selectNearestDelimiter(span, 19, 15, 10, 300));
        assertEquals(DelimiterSide.CLOSE, StvnFencedStringDelimiterUtil.selectNearestDelimiter(span, 9, 290, 10, 300));

        // Single-line inline-closed body (openTagLine = 5, caretLine = 6, closeTagLine = 6 -> closeLineDist = 0)
        assertEquals(DelimiterSide.CLOSE, StvnFencedStringDelimiterUtil.selectNearestDelimiter(span, 10, 6, 5, 6));

        // Equidistant middle line (openLineDist == 1 == closeLineDist):
        // openDelimiterEnd = 8, closeDelimiterStart = 20 -> midpoint = 14 (|14 - 8| == 6 == |20 - 14|)
        assertEquals(DelimiterSide.OPEN, StvnFencedStringDelimiterUtil.selectNearestDelimiter(span, 11, 1, 0, 2));
        assertEquals(DelimiterSide.CLOSE, StvnFencedStringDelimiterUtil.selectNearestDelimiter(span, 17, 1, 0, 2));
        assertEquals(DelimiterSide.OPEN, StvnFencedStringDelimiterUtil.selectNearestDelimiter(span, 14, 1, 0, 2));
    }

    @Test
    void interiorCaretBoundaryAndRestoredCaretOffsetDeltaMath() {
        String token = "\"\"\"[FENCE]\n  SELECT 1;\n  [FENCE]\"\"\"";
        FencedDelimiterSpan span = StvnFencedStringDelimiterUtil.parse(token, 100).orElseThrow();

        for (int offset = 100; offset < span.openLineBreakEndOffset(); offset++) {
            assertFalse(span.isCaretInInteriorBody(offset), "Header offset " + offset + " must not be interior");
        }
        for (int offset = span.openLineBreakEndOffset(); offset < span.closeDelimiterRange().startOffset(); offset++) {
            assertTrue(span.isCaretInInteriorBody(offset), "Body offset " + offset + " must be interior");
        }
        for (int offset = span.closeDelimiterRange().startOffset(); offset <= span.fullRange().endOffset(); offset++) {
            assertFalse(span.isCaretInInteriorBody(offset), "Closing delimiter offset " + offset + " must not be interior");
        }

        // Lengthening FENCE (5) -> POSTGRES_SQL (12): +7
        assertEquals(127, StvnFencedStringDelimiterUtil.computeRestoredInteriorCaretOffset(120, 5, 12, 500));
        // Shortening FENCE (5) -> F (1): -4
        assertEquals(116, StvnFencedStringDelimiterUtil.computeRestoredInteriorCaretOffset(120, 5, 1, 500));
        // Same length: +0
        assertEquals(120, StvnFencedStringDelimiterUtil.computeRestoredInteriorCaretOffset(120, 5, 5, 500));
        // Clamping at 0 and documentLength
        assertEquals(0, StvnFencedStringDelimiterUtil.computeRestoredInteriorCaretOffset(2, 10, 1, 500));
        assertEquals(50, StvnFencedStringDelimiterUtil.computeRestoredInteriorCaretOffset(48, 1, 10, 50));
    }
}
