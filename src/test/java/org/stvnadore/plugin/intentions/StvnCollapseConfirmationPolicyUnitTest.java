package org.stvnadore.plugin.intentions;

import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;
import org.stvnadore.plugin.intentions.StvnCollapseConfirmationPolicy.CollapseConfirmationChoice;
import org.stvnadore.plugin.intentions.StvnCollapseConfirmationPolicy.CollapseConfirmationRequest;
import org.stvnadore.plugin.intentions.StvnCollapseConfirmationPolicy.UpdatedToggleState;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure-JDK headless unit tests for {@link StvnCollapseConfirmationPolicy} verifying confirmation
 * trigger combinations, STE singular/plural dialog copy, omission of silenced secondary effects,
 * cancel no-op safety, and independent per-toggle "Do not ask again" routing.
 */
@NullMarked
public final class StvnCollapseConfirmationPolicyUnitTest {

    @Test
    public void testZeroCountsOrDisabledTogglesRequireZeroConfirmation() {
        assertNull(StvnCollapseConfirmationPolicy.evaluate(0, 0, true, true));
        assertNull(StvnCollapseConfirmationPolicy.evaluate(0, 0, true, false));
        assertNull(StvnCollapseConfirmationPolicy.evaluate(0, 0, false, true));
        assertNull(StvnCollapseConfirmationPolicy.evaluate(0, 0, false, false));

        assertNull(StvnCollapseConfirmationPolicy.evaluate(3, 0, false, true));
        assertNull(StvnCollapseConfirmationPolicy.evaluate(0, 2, true, false));
        assertNull(StvnCollapseConfirmationPolicy.evaluate(3, 2, false, false));
    }

    @Test
    public void testSingularAndPluralSteMessageFormattingAcrossAllActiveCombinations() {
        // 1. Comments only (singular & plural)
        CollapseConfirmationRequest oneComment = StvnCollapseConfirmationPolicy.evaluate(1, 0, true, true);
        assertNotNull(oneComment);
        assertTrue(oneComment.needCommentConfirm());
        assertFalse(oneComment.needFencedConfirm());
        assertEquals(StvnCollapseConfirmationPolicy.DIALOG_TITLE, oneComment.dialogTitle());
        assertEquals(
            "This collapse operation removes 1 '//' comment.\n\n"
                + "Press Ctrl+Z (Undo) to restore the original layout.\n"
                + "Do you want to continue?",
            oneComment.message()
        );

        CollapseConfirmationRequest threeComments = StvnCollapseConfirmationPolicy.evaluate(3, 0, true, true);
        assertNotNull(threeComments);
        assertEquals(
            "This collapse operation removes 3 '//' comments.\n\n"
                + "Press Ctrl+Z (Undo) to restore the original layout.\n"
                + "Do you want to continue?",
            threeComments.message()
        );

        // 2. Fenced strings only (singular & plural)
        CollapseConfirmationRequest oneFenced = StvnCollapseConfirmationPolicy.evaluate(0, 1, true, true);
        assertNotNull(oneFenced);
        assertFalse(oneFenced.needCommentConfirm());
        assertTrue(oneFenced.needFencedConfirm());
        assertEquals(
            "This collapse operation converts 1 fenced string to an escaped string.\n\n"
                + "Press Ctrl+Z (Undo) to restore the original layout.\n"
                + "Do you want to continue?",
            oneFenced.message()
        );

        CollapseConfirmationRequest twoFenced = StvnCollapseConfirmationPolicy.evaluate(0, 2, true, true);
        assertNotNull(twoFenced);
        assertEquals(
            "This collapse operation converts 2 fenced strings to escaped strings.\n\n"
                + "Press Ctrl+Z (Undo) to restore the original layout.\n"
                + "Do you want to continue?",
            twoFenced.message()
        );

        // 3. Combined (both unsilenced -> itemized 2-bullet STE message)
        CollapseConfirmationRequest combinedSingular = StvnCollapseConfirmationPolicy.evaluate(1, 1, true, true);
        assertNotNull(combinedSingular);
        assertTrue(combinedSingular.needCommentConfirm());
        assertTrue(combinedSingular.needFencedConfirm());
        assertEquals(
            "This collapse operation makes the following changes:\n"
                + "  \u2022 Remove 1 '//' comment\n"
                + "  \u2022 Convert 1 fenced string to an escaped string\n\n"
                + "Press Ctrl+Z (Undo) to restore the original layout.\n"
                + "Do you want to continue?",
            combinedSingular.message()
        );

        CollapseConfirmationRequest combinedPlural = StvnCollapseConfirmationPolicy.evaluate(3, 2, true, true);
        assertNotNull(combinedPlural);
        assertEquals(
            "This collapse operation makes the following changes:\n"
                + "  \u2022 Remove 3 '//' comments\n"
                + "  \u2022 Convert 2 fenced strings to escaped strings\n\n"
                + "Press Ctrl+Z (Undo) to restore the original layout.\n"
                + "Do you want to continue?",
            combinedPlural.message()
        );

        // 4. Secondary silenced effect is omitted from prompt body so "Do not ask again" maps 1:1
        CollapseConfirmationRequest fencedSilenced = StvnCollapseConfirmationPolicy.evaluate(2, 4, true, false);
        assertNotNull(fencedSilenced);
        assertTrue(fencedSilenced.needCommentConfirm());
        assertFalse(fencedSilenced.needFencedConfirm());
        assertEquals(
            "This collapse operation removes 2 '//' comments.\n\n"
                + "Press Ctrl+Z (Undo) to restore the original layout.\n"
                + "Do you want to continue?",
            fencedSilenced.message()
        );

        CollapseConfirmationRequest commentSilenced = StvnCollapseConfirmationPolicy.evaluate(5, 1, false, true);
        assertNotNull(commentSilenced);
        assertFalse(commentSilenced.needCommentConfirm());
        assertTrue(commentSilenced.needFencedConfirm());
        assertEquals(
            "This collapse operation converts 1 fenced string to an escaped string.\n\n"
                + "Press Ctrl+Z (Undo) to restore the original layout.\n"
                + "Do you want to continue?",
            commentSilenced.message()
        );
    }

    @Test
    public void testPerToggleDoNotAskAgainMutatesStrictlyActiveTriggeredTogglesAndCancelIsNoOp() {
        // 1. Silencing fenced-only prompt keeps comment confirmation armed
        CollapseConfirmationRequest fencedOnlyReq = StvnCollapseConfirmationPolicy.evaluate(0, 1, true, true);
        assertNotNull(fencedOnlyReq);
        UpdatedToggleState afterFencedSilence = StvnCollapseConfirmationPolicy.computeUpdatedToggles(
            fencedOnlyReq,
            CollapseConfirmationChoice.PROCEED_DO_NOT_ASK_AGAIN,
            true,
            true
        );
        assertEquals(new UpdatedToggleState(true, false), afterFencedSilence);

        // 2. Silencing comment-only prompt keeps fenced confirmation armed
        CollapseConfirmationRequest commentOnlyReq = StvnCollapseConfirmationPolicy.evaluate(2, 0, true, true);
        assertNotNull(commentOnlyReq);
        UpdatedToggleState afterCommentSilence = StvnCollapseConfirmationPolicy.computeUpdatedToggles(
            commentOnlyReq,
            CollapseConfirmationChoice.PROCEED_DO_NOT_ASK_AGAIN,
            true,
            true
        );
        assertEquals(new UpdatedToggleState(false, true), afterCommentSilence);

        // 3. Silencing combined prompt disarms both active toggles
        CollapseConfirmationRequest bothReq = StvnCollapseConfirmationPolicy.evaluate(3, 1, true, true);
        assertNotNull(bothReq);
        UpdatedToggleState afterBothSilence = StvnCollapseConfirmationPolicy.computeUpdatedToggles(
            bothReq,
            CollapseConfirmationChoice.PROCEED_DO_NOT_ASK_AGAIN,
            true,
            true
        );
        assertEquals(new UpdatedToggleState(false, false), afterBothSilence);

        // 4. Silencing remaining active toggle when the other is already false yields (false, false)
        CollapseConfirmationRequest remCommentReq = StvnCollapseConfirmationPolicy.evaluate(3, 1, true, false);
        assertNotNull(remCommentReq);
        assertEquals(
            new UpdatedToggleState(false, false),
            StvnCollapseConfirmationPolicy.computeUpdatedToggles(
                remCommentReq,
                CollapseConfirmationChoice.PROCEED_DO_NOT_ASK_AGAIN,
                true,
                false
            )
        );

        CollapseConfirmationRequest remFencedReq = StvnCollapseConfirmationPolicy.evaluate(3, 1, false, true);
        assertNotNull(remFencedReq);
        assertEquals(
            new UpdatedToggleState(false, false),
            StvnCollapseConfirmationPolicy.computeUpdatedToggles(
                remFencedReq,
                CollapseConfirmationChoice.PROCEED_DO_NOT_ASK_AGAIN,
                false,
                true
            )
        );

        // 5. Cancel (even if paired with doNotAskAgain == true) never mutates toggles
        assertEquals(
            new UpdatedToggleState(true, true),
            StvnCollapseConfirmationPolicy.computeUpdatedToggles(
                bothReq,
                CollapseConfirmationChoice.CANCEL,
                true,
                true
            )
        );
        assertEquals(
            new UpdatedToggleState(true, true),
            StvnCollapseConfirmationPolicy.computeUpdatedToggles(
                bothReq,
                new CollapseConfirmationChoice(false, true),
                true,
                true
            )
        );

        // 6. Plain PROCEED without "Do not ask again" leaves toggles unchanged
        assertEquals(
            new UpdatedToggleState(true, true),
            StvnCollapseConfirmationPolicy.computeUpdatedToggles(
                bothReq,
                CollapseConfirmationChoice.PROCEED,
                true,
                true
            )
        );
    }
}
