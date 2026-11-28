package org.stvnadore.plugin.util;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.stvnadore.core.StvnVocabulary;

import java.util.Optional;

/**
 * Pure-Java coordinate parser and delimiter-snapping utility for balanced STVN 2.0.0
 * Rule {@code STR-04} fenced string literals ({@code """[TAG]\n...[TAG]"""}).
 * <p>
 * Contains zero {@code com.intellij.*} dependencies so headless JUnit 5 {@code :unitTest}
 * suites verify all coordinate decomposition, nearest-delimiter snapping, and caret delta math directly.
 */
@NullMarked
public final class StvnFencedStringDelimiterUtil {

    /** Maximum permitted character length of a Rule {@code STR-04} fence discriminator tag. */
    public static final int MAX_FENCE_TAG_LENGTH = 256;

    private static final String TRIPLE_QUOTES = "\"\"\"";

    private StvnFencedStringDelimiterUtil() {
    }

    /**
     * Identifies either the opening ({@code """[TAG]}) or closing ({@code [TAG]"""}) fence delimiter.
     */
    public enum DelimiterSide {
        /** Opening {@code """[TAG]} delimiter. */
        OPEN,
        /** Closing {@code [TAG]"""} delimiter. */
        CLOSE
    }

    /**
     * Immutable half-open character offset interval {@code [startOffset, endOffset)}.
     *
     * @param startOffset inclusive 0-based start offset
     * @param endOffset   exclusive 0-based end offset ({@code >= startOffset})
     */
    public record SpanRange(int startOffset, int endOffset) {

        /**
         * Validates non-inverted interval bounds.
         */
        public SpanRange {
            if (startOffset < 0 || endOffset < startOffset) {
                throw new IllegalArgumentException(
                    "Invalid SpanRange bounds: "
                        + StvnVocabulary.DELIM_OPEN_BRACKET + startOffset + ", " + endOffset
                        + StvnVocabulary.DELIM_CLOSE_PAREN
                );
            }
        }

        /**
         * Returns the character length of this half-open span.
         *
         * @return {@code endOffset - startOffset}
         */
        public int length() {
            return endOffset - startOffset;
        }

        /**
         * Checks half-open containment ({@code startOffset <= offset && offset < endOffset}).
         *
         * @param offset 0-based document offset
         * @return {@code true} when {@code offset} lies strictly inside {@code [startOffset, endOffset)}
         */
        public boolean containsHalfOpen(int offset) {
            return offset >= startOffset && offset < endOffset;
        }

        /**
         * Checks inclusive caret containment ({@code startOffset <= caretOffset && caretOffset <= endOffset}).
         *
         * @param caretOffset 0-based editor caret offset
         * @return {@code true} when {@code caretOffset} lies on or between {@code startOffset} and {@code endOffset}
         */
        public boolean containsInclusive(int caretOffset) {
            return caretOffset >= startOffset && caretOffset <= endOffset;
        }
    }

    /**
     * Immutable absolute coordinate decomposition of a balanced {@code LITERAL_STRING_FENCED} token.
     *
     * @param baseOffset             0-based document start offset of the token
     * @param tag                    validated non-empty discriminator tag ({@code ^[a-zA-Z0-9_-]{1,256}$})
     * @param fullRange              full token range {@code [startOffset, endOffset)}
     * @param openDelimiterRange     opening {@code """[TAG]} range
     * @param openTagRange           opening {@code TAG} range inside {@code """[TAG]}
     * @param openLineBreakEndOffset absolute offset immediately after {@code [ \t]*(\r\n|\r|\n)} on the opening line
     * @param interiorBodyRange      range {@code [openDelimiterRange.endOffset, closeDelimiterRange.startOffset)}
     * @param bodyContentRange       range {@code [openLineBreakEndOffset, closeDelimiterRange.startOffset)}
     * @param closeDelimiterRange    closing {@code [TAG]"""} range
     * @param closeTagRange          closing {@code TAG} range inside {@code [TAG]"""}
     */
    public record FencedDelimiterSpan(
        int baseOffset,
        String tag,
        SpanRange fullRange,
        SpanRange openDelimiterRange,
        SpanRange openTagRange,
        int openLineBreakEndOffset,
        SpanRange interiorBodyRange,
        SpanRange bodyContentRange,
        SpanRange closeDelimiterRange,
        SpanRange closeTagRange
    ) {

        /**
         * Returns the canonical opening-delimiter caret anchor offset immediately left of {@code [}
         * in {@code """[TAG]} ({@code openTagRange.startOffset() - 1 == fullRange.startOffset() + 3}).
         *
         * @return 0-based document offset of {@code [} in {@code """[TAG]}
         */
        public int openAnchorOffset() {
            return openTagRange.startOffset() - 1;
        }

        /**
         * Returns the canonical closing-delimiter caret anchor offset immediately left of {@code [}
         * in {@code [TAG]"""} ({@code closeDelimiterRange.startOffset() == closeTagRange.startOffset() - 1}).
         *
         * @return 0-based document offset of {@code [} in {@code [TAG]"""}
         */
        public int closeAnchorOffset() {
            return closeDelimiterRange.startOffset();
        }

        /**
         * Checks whether {@code caretOffset} lies anywhere in {@code [fullRange.startOffset, fullRange.endOffset]}.
         *
         * @param caretOffset 0-based editor caret offset
         * @return {@code true} when {@code caretOffset} is within the inclusive full-token bounds
         */
        public boolean containsCaretInclusive(int caretOffset) {
            return fullRange.containsInclusive(caretOffset);
        }

        /**
         * Checks whether {@code caretOffset} lies on or immediately adjacent to {@code """[TAG]}.
         *
         * @param caretOffset 0-based editor caret offset
         * @return {@code true} when {@code openDelimiterRange.containsInclusive(caretOffset)} holds
         */
        public boolean isCaretOnOpenDelimiter(int caretOffset) {
            return openDelimiterRange.containsInclusive(caretOffset);
        }

        /**
         * Checks whether {@code caretOffset} lies on or immediately adjacent to {@code [TAG]"""}.
         *
         * @param caretOffset 0-based editor caret offset
         * @return {@code true} when {@code closeDelimiterRange.containsInclusive(caretOffset)} holds
         */
        public boolean isCaretOnCloseDelimiter(int caretOffset) {
            return closeDelimiterRange.containsInclusive(caretOffset);
        }

        /**
         * Checks whether {@code caretOffset} started strictly inside the fenced body content
         * (at or after {@code openLineBreakEndOffset} and strictly before {@code closeDelimiterRange.startOffset}).
         *
         * @param caretOffset 0-based editor caret offset
         * @return {@code true} when {@code caretOffset} lies inside {@code bodyContentRange}
         */
        public boolean isCaretInInteriorBody(int caretOffset) {
            return caretOffset >= openLineBreakEndOffset && caretOffset < closeDelimiterRange.startOffset();
        }
    }

    /**
     * Parses a {@code LITERAL_STRING_FENCED} token text and document {@code baseOffset} into exact
     * immutable delimiter coordinates, rejecting malformed, untagged, unclosed, or mismatched tokens.
     *
     * @param tokenText  raw text of the candidate fenced string token
     * @param baseOffset 0-based document start offset ({@code >= 0})
     * @return populated {@link FencedDelimiterSpan}, or {@link Optional#empty()} if malformed
     */
    public static Optional<FencedDelimiterSpan> parse(@Nullable CharSequence tokenText, int baseOffset) {
        if (tokenText == null || baseOffset < 0) {
            return Optional.empty();
        }
        int len = tokenText.length();
        // Minimum well-formed token: """[A]\n[A]""" -> 6 + 1 + 6 = 13 chars
        if (len < 13 || !startsWith(tokenText, 0, TRIPLE_QUOTES) || tokenText.charAt(3) != '[') {
            return Optional.empty();
        }

        int openCloseBracket = -1;
        for (int i = 4; i < len; i++) {
            char ch = tokenText.charAt(i);
            if (ch == ']') {
                openCloseBracket = i;
                break;
            }
            if (ch == '\r' || ch == '\n') {
                return Optional.empty();
            }
        }
        if (openCloseBracket <= 4) {
            return Optional.empty();
        }

        String tag = tokenText.subSequence(4, openCloseBracket).toString();
        if (!isValidFenceTag(tag)) {
            return Optional.empty();
        }

        int cursor = openCloseBracket + 1;
        while (cursor < len && (tokenText.charAt(cursor) == ' ' || tokenText.charAt(cursor) == '\t')) {
            cursor++;
        }
        int relLineBreakEnd;
        if (cursor < len && tokenText.charAt(cursor) == '\r') {
            relLineBreakEnd = (cursor + 1 < len && tokenText.charAt(cursor + 1) == '\n') ? cursor + 2 : cursor + 1;
        } else if (cursor < len && tokenText.charAt(cursor) == '\n') {
            relLineBreakEnd = cursor + 1;
        } else {
            return Optional.empty();
        }

        int delimLen = 5 + tag.length();
        int relCloseDelimStart = len - delimLen;
        if (relCloseDelimStart < relLineBreakEnd) {
            return Optional.empty();
        }
        if (tokenText.charAt(relCloseDelimStart) != '['
                || tokenText.charAt(len - 4) != ']'
                || !startsWith(tokenText, len - 3, TRIPLE_QUOTES)) {
            return Optional.empty();
        }
        for (int k = 0; k < tag.length(); k++) {
            if (tokenText.charAt(relCloseDelimStart + 1 + k) != tag.charAt(k)) {
                return Optional.empty();
            }
        }

        CharSequence bodySlice = tokenText.subSequence(relLineBreakEnd, relCloseDelimStart);
        if (indexOfClosingFence(bodySlice, tag) >= 0) {
            return Optional.empty();
        }

        int fullStart = baseOffset;
        int fullEnd = baseOffset + len;
        SpanRange fullRange = new SpanRange(fullStart, fullEnd);
        SpanRange openDelimiterRange = new SpanRange(fullStart, fullStart + delimLen);
        SpanRange openTagRange = new SpanRange(fullStart + 4, fullStart + 4 + tag.length());
        int absOpenLineBreakEnd = fullStart + relLineBreakEnd;
        int absCloseDelimStart = fullStart + relCloseDelimStart;
        SpanRange interiorBodyRange = new SpanRange(openDelimiterRange.endOffset(), absCloseDelimStart);
        SpanRange bodyContentRange = new SpanRange(absOpenLineBreakEnd, absCloseDelimStart);
        SpanRange closeDelimiterRange = new SpanRange(absCloseDelimStart, fullEnd);
        SpanRange closeTagRange = new SpanRange(absCloseDelimStart + 1, fullEnd - 4);

        return Optional.of(new FencedDelimiterSpan(
            baseOffset,
            tag,
            fullRange,
            openDelimiterRange,
            openTagRange,
            absOpenLineBreakEnd,
            interiorBodyRange,
            bodyContentRange,
            closeDelimiterRange,
            closeTagRange
        ));
    }

    /**
     * Validates a proposed Rule {@code STR-04} fence discriminator tag ({@code ^[a-zA-Z0-9_-]{1,256}$}).
     *
     * @param tag candidate tag text
     * @return {@code true} if {@code tag} is non-null, has length {@code 1..256}, and matches {@code [a-zA-Z0-9_-]+}
     */
    public static boolean isValidFenceTag(@Nullable CharSequence tag) {
        if (tag == null || tag.isEmpty() || tag.length() > MAX_FENCE_TAG_LENGTH) {
            return false;
        }
        for (int i = 0; i < tag.length(); i++) {
            char ch = tag.charAt(i);
            boolean valid = (ch >= 'a' && ch <= 'z')
                || (ch >= 'A' && ch <= 'Z')
                || (ch >= '0' && ch <= '9')
                || ch == '_'
                || ch == '-';
            if (!valid) {
                return false;
            }
        }
        return true;
    }

    /**
     * Checks whether {@code payloadText} contains {@code [candidateTag]"""} or {@code """[candidateTag]}.
     *
     * @param payloadText  interior payload slice between the opening header newline and closing delimiter
     * @param candidateTag candidate discriminator tag
     * @return {@code true} if renaming to {@code candidateTag} collides with interior delimiter text
     */
    public static boolean hasPayloadCollision(CharSequence payloadText, String candidateTag) {
        String payload = payloadText.toString();
        String closingFence = StvnVocabulary.DELIM_OPEN_BRACKET
            + candidateTag
            + StvnVocabulary.DELIM_CLOSE_BRACKET
            + TRIPLE_QUOTES;
        String openingFence = TRIPLE_QUOTES
            + StvnVocabulary.DELIM_OPEN_BRACKET
            + candidateTag
            + StvnVocabulary.DELIM_CLOSE_BRACKET;
        return payload.contains(closingFence) || payload.contains(openingFence);
    }

    /**
     * Selects the nearest fence delimiter using line distance first, breaking line-distance ties
     * by character offset distance to {@code openDelimiterRange.endOffset} vs.
     * {@code closeDelimiterRange.startOffset}, and breaking exact ties toward {@link DelimiterSide#OPEN}.
     *
     * @param span         parsed fenced delimiter coordinates
     * @param caretOffset  0-based document caret offset
     * @param caretLine    0-based logical line of {@code caretOffset}
     * @param openTagLine  0-based logical line of {@code openTagRange.startOffset}
     * @param closeTagLine 0-based logical line of {@code closeTagRange.startOffset}
     * @return {@link DelimiterSide#OPEN} or {@link DelimiterSide#CLOSE}
     */
    public static DelimiterSide selectNearestDelimiter(
            FencedDelimiterSpan span,
            int caretOffset,
            int caretLine,
            int openTagLine,
            int closeTagLine
    ) {
        if (span.isCaretOnOpenDelimiter(caretOffset)) {
            return DelimiterSide.OPEN;
        }
        if (span.isCaretOnCloseDelimiter(caretOffset)) {
            return DelimiterSide.CLOSE;
        }
        int openLineDist = Math.abs(caretLine - openTagLine);
        int closeLineDist = Math.abs(closeTagLine - caretLine);
        if (openLineDist < closeLineDist) {
            return DelimiterSide.OPEN;
        }
        if (closeLineDist < openLineDist) {
            return DelimiterSide.CLOSE;
        }
        int openCharDist = Math.abs(caretOffset - span.openDelimiterRange().endOffset());
        int closeCharDist = Math.abs(span.closeDelimiterRange().startOffset() - caretOffset);
        return closeCharDist < openCharDist ? DelimiterSide.CLOSE : DelimiterSide.OPEN;
    }

    /**
     * Computes the clamped restored interior caret offset after an opening tag length change.
     *
     * @param initialCaretOffset   pre-rename interior caret offset
     * @param initialOpenTagLength original opening tag character length
     * @param finalOpenTagLength   committed final opening tag character length
     * @param documentLength       total document length after commit
     * @return {@code initialCaretOffset + (finalOpenTagLength - initialOpenTagLength)} clamped to {@code [0, documentLength]}
     */
    public static int computeRestoredInteriorCaretOffset(
            int initialCaretOffset,
            int initialOpenTagLength,
            int finalOpenTagLength,
            int documentLength
    ) {
        long finalTagDelta = (long) finalOpenTagLength - initialOpenTagLength;
        long candidate = (long) initialCaretOffset + finalTagDelta;
        return (int) Math.clamp(candidate, 0L, Math.max(0, documentLength));
    }

    private static boolean startsWith(CharSequence seq, int offset, String needle) {
        if (offset < 0 || offset + needle.length() > seq.length()) {
            return false;
        }
        for (int i = 0; i < needle.length(); i++) {
            if (seq.charAt(offset + i) != needle.charAt(i)) {
                return false;
            }
        }
        return true;
    }

    private static int indexOfClosingFence(CharSequence bodySlice, String tag) {
        String needle = StvnVocabulary.DELIM_OPEN_BRACKET
            + tag
            + StvnVocabulary.DELIM_CLOSE_BRACKET
            + TRIPLE_QUOTES;
        return bodySlice.toString().indexOf(needle);
    }
}
