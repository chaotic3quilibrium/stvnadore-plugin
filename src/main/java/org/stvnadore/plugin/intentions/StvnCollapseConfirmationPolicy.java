package org.stvnadore.plugin.intentions;

import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/**
 * Pure-JDK confirmation gating, Simplified Technical English (STE) warning prose, and
 * per-toggle "Do not ask again" transition logic for single-line container and map-entry
 * collapse intentions.
 * <p>
 * Free of {@code com.intellij.*} dependencies so headless {@code :unitTest} suites can verify
 * every toggle permutation and singular/plural message invariant directly.
 * </p>
 *
 * @since 2.0.0
 */
@NullMarked
public final class StvnCollapseConfirmationPolicy {

    /** Canonical STE confirmation dialog title. */
    public static final String DIALOG_TITLE = "Confirm Single-Line Collapse";

    /** Canonical STE primary confirmation button text. */
    public static final String COLLAPSE_BUTTON_TEXT = "Collapse";

    /** Canonical STE cancellation button text. */
    public static final String CANCEL_BUTTON_TEXT = "Cancel";

    /** Canonical STE "Do not ask again" checkbox text. */
    public static final String DO_NOT_ASK_AGAIN_TEXT = "Do not ask again";

    private StvnCollapseConfirmationPolicy() {
    }

    /**
     * Immutable confirmation prompt specification computed before opening a collapse dialog.
     *
     * @param dialogTitle                STE dialog window title
     * @param message                    dynamic singular/plural STE warning body
     * @param removedCommentCount        total interior {@code //} comments removed by the collapse
     * @param convertedFencedStringCount total {@code LITERAL_STRING_FENCED} literals converted by the collapse
     * @param needCommentConfirm         {@code true} when {@code removedCommentCount > 0 && confirmRemoveComments}
     * @param needFencedConfirm          {@code true} when {@code convertedFencedStringCount > 0 && confirmConvertFenced}
     */
    public record CollapseConfirmationRequest(
        String dialogTitle,
        String message,
        int removedCommentCount,
        int convertedFencedStringCount,
        boolean needCommentConfirm,
        boolean needFencedConfirm
    ) {}

    /**
     * User or test-harness decision returned from the confirmation dialog.
     *
     * @param proceed       {@code true} when {@code Collapse} was chosen; {@code false} when cancelled
     * @param doNotAskAgain {@code true} when the "Do not ask again" checkbox was selected on {@code Collapse}
     */
    public record CollapseConfirmationChoice(
        boolean proceed,
        boolean doNotAskAgain
    ) {
        /** Proceeds without changing persistent confirmation toggles. */
        public static final CollapseConfirmationChoice PROCEED = new CollapseConfirmationChoice(true, false);

        /** Proceeds and disables strictly the confirmation toggle(s) active on the prompt. */
        public static final CollapseConfirmationChoice PROCEED_DO_NOT_ASK_AGAIN = new CollapseConfirmationChoice(true, true);

        /** Cancels the collapse with zero document edits and zero toggle mutations. */
        public static final CollapseConfirmationChoice CANCEL = new CollapseConfirmationChoice(false, false);
    }

    /**
     * Resulting persistent toggle pair after applying a {@link CollapseConfirmationChoice}.
     *
     * @param confirmRemoveComments       updated {@code confirmRemoveCommentsOnSingleLineCollapse} state
     * @param confirmConvertFencedStrings updated {@code confirmConvertFencedStringsOnSingleLineCollapse} state
     */
    public record UpdatedToggleState(
        boolean confirmRemoveComments,
        boolean confirmConvertFencedStrings
    ) {}

    /**
     * Evaluates whether a confirmation dialog is required and builds the STE prompt specification.
     *
     * @param removedCommentCount         exact interior {@code //} comment count to remove
     * @param convertedFencedStringCount  exact fenced string literal count to convert
     * @param confirmRemoveComments       current {@code confirmRemoveCommentsOnSingleLineCollapse} toggle
     * @param confirmConvertFencedStrings current {@code confirmConvertFencedStringsOnSingleLineCollapse} toggle
     * @return {@link CollapseConfirmationRequest} when confirmation is required, or {@code null} when silent execution applies
     */
    public static @Nullable CollapseConfirmationRequest evaluate(
            int removedCommentCount,
            int convertedFencedStringCount,
            boolean confirmRemoveComments,
            boolean confirmConvertFencedStrings
    ) {
        boolean needCommentConfirm = removedCommentCount > 0 && confirmRemoveComments;
        boolean needFencedConfirm = convertedFencedStringCount > 0 && confirmConvertFencedStrings;
        if (!needCommentConfirm && !needFencedConfirm) {
            return null;
        }
        String message = buildMessage(
            removedCommentCount,
            convertedFencedStringCount,
            needCommentConfirm,
            needFencedConfirm
        );
        return new CollapseConfirmationRequest(
            DIALOG_TITLE,
            message,
            removedCommentCount,
            convertedFencedStringCount,
            needCommentConfirm,
            needFencedConfirm
        );
    }

    /**
     * Computes the post-dialog toggle state, mutating strictly the active confirmation gate(s)
     * when {@code choice.proceed() && choice.doNotAskAgain()} holds.
     *
     * @param request                     active prompt request
     * @param choice                      user dialog decision
     * @param confirmRemoveComments       current {@code confirmRemoveCommentsOnSingleLineCollapse} toggle
     * @param confirmConvertFencedStrings current {@code confirmConvertFencedStringsOnSingleLineCollapse} toggle
     * @return updated toggle state (unchanged on {@code Cancel} or when {@code !doNotAskAgain})
     */
    public static UpdatedToggleState computeUpdatedToggles(
            CollapseConfirmationRequest request,
            CollapseConfirmationChoice choice,
            boolean confirmRemoveComments,
            boolean confirmConvertFencedStrings
    ) {
        if (!choice.proceed() || !choice.doNotAskAgain()) {
            return new UpdatedToggleState(confirmRemoveComments, confirmConvertFencedStrings);
        }
        boolean nextComments = request.needCommentConfirm() ? false : confirmRemoveComments;
        boolean nextFenced = request.needFencedConfirm() ? false : confirmConvertFencedStrings;
        return new UpdatedToggleState(nextComments, nextFenced);
    }

    static String buildMessage(
            int removedComments,
            int convertedFencedStrings,
            boolean needCommentConfirm,
            boolean needFencedConfirm
    ) {
        StringBuilder sb = new StringBuilder();
        if (needCommentConfirm && needFencedConfirm) {
            sb.append("This collapse operation makes the following changes:\n")
                .append("  \u2022 Remove ").append(formatCommentNounPhrase(removedComments)).append('\n')
                .append("  \u2022 Convert ").append(formatFencedConversionPhrase(convertedFencedStrings)).append('\n');
        } else if (needCommentConfirm) {
            sb.append("This collapse operation removes ")
                .append(formatCommentNounPhrase(removedComments))
                .append(".\n");
        } else {
            sb.append("This collapse operation converts ")
                .append(formatFencedConversionPhrase(convertedFencedStrings))
                .append(".\n");
        }
        sb.append("\nPress Ctrl+Z (Undo) to restore the original layout.\n")
            .append("Do you want to continue?");
        return sb.toString();
    }

    private static String formatCommentNounPhrase(int count) {
        return count == 1 ? "1 '//' comment" : count + " '//' comments";
    }

    private static String formatFencedConversionPhrase(int count) {
        return count == 1
            ? "1 fenced string to an escaped string"
            : count + " fenced strings to escaped strings";
    }
}
