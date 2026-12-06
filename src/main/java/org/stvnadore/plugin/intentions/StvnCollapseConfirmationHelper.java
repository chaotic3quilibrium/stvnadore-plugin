package org.stvnadore.plugin.intentions;

import com.intellij.openapi.application.Application;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.DoNotAskOption;
import com.intellij.openapi.ui.MessageDialogBuilder;
import com.intellij.openapi.ui.Messages;
import com.intellij.psi.PsiFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.TestOnly;
import org.jetbrains.annotations.VisibleForTesting;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.stvnadore.plugin.intentions.StvnCollapseConfirmationPolicy.CollapseConfirmationChoice;
import org.stvnadore.plugin.intentions.StvnCollapseConfirmationPolicy.CollapseConfirmationRequest;
import org.stvnadore.plugin.intentions.StvnCollapseConfirmationPolicy.UpdatedToggleState;
import org.stvnadore.plugin.intentions.StvnContainerLayoutUtil.LayoutOperation;
import org.stvnadore.plugin.settings.StvnSettings;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

/**
 * EDT-safe confirmation dialog coordinator and single-step {@link WriteCommandAction} executor
 * shared by all four single-line container and map-entry collapse intentions.
 *
 * @since 2.0.0
 */
@NullMarked
public final class StvnCollapseConfirmationHelper {

    private static volatile @Nullable Function<CollapseConfirmationRequest, CollapseConfirmationChoice> testConfirmationHandler;

    private StvnCollapseConfirmationHelper() {
    }

    /**
     * Installs or clears a deterministic confirmation handler for {@code BasePlatformTestCase} suites.
     *
     * @param handler test callback receiving each active {@link CollapseConfirmationRequest}, or {@code null} to clear
     */
    @TestOnly
    @VisibleForTesting
    public static void setConfirmationHandlerForTesting(
            @Nullable Function<CollapseConfirmationRequest, CollapseConfirmationChoice> handler
    ) {
        testConfirmationHandler = handler;
    }

    /**
     * Evaluates {@code op} against {@link StvnSettings}, shows at most one aggregated warning dialog
     * outside Write Action when confirmation is required, updates strictly the triggered toggle(s)
     * when "Do not ask again" is selected on {@code Collapse}, and applies {@code op} inside a single
     * {@link WriteCommandAction} for atomic 1-step {@code Ctrl+Z} undo.
     *
     * @param project    active IntelliJ project
     * @param file       target physical STVN PSI file
     * @param actionText canonical intention name recorded on {@code UndoManager}
     * @param op         precomputed collapse operation and counts
     * @return {@code true} if the collapse was applied; {@code false} if cancelled by the user
     */
    public static boolean confirmAndApplyCollapse(
            Project project,
            PsiFile file,
            String actionText,
            LayoutOperation op
    ) {
        StvnSettings settings = StvnSettings.getInstance(project);
        boolean confirmComments = settings.isConfirmRemoveCommentsOnSingleLineCollapse();
        boolean confirmFenced = settings.isConfirmConvertFencedStringsOnSingleLineCollapse();

        CollapseConfirmationRequest request = StvnCollapseConfirmationPolicy.evaluate(
            op.removedCommentCount(),
            op.convertedFencedStringCount(),
            confirmComments,
            confirmFenced
        );

        if (request != null) {
            CollapseConfirmationChoice choice = resolveChoice(project, request);
            if (!choice.proceed()) {
                return false;
            }
            if (choice.doNotAskAgain()) {
                UpdatedToggleState updated = StvnCollapseConfirmationPolicy.computeUpdatedToggles(
                    request,
                    choice,
                    confirmComments,
                    confirmFenced
                );
                settings.setConfirmRemoveCommentsOnSingleLineCollapse(updated.confirmRemoveComments());
                settings.setConfirmConvertFencedStringsOnSingleLineCollapse(updated.confirmConvertFencedStrings());
            }
        }

        WriteCommandAction.runWriteCommandAction(
            project,
            actionText,
            null,
            () -> StvnContainerLayoutUtil.applyOperation(project, file, op),
            file
        );
        return true;
    }

    private static CollapseConfirmationChoice resolveChoice(
            Project project,
            CollapseConfirmationRequest request
    ) {
        Function<CollapseConfirmationRequest, CollapseConfirmationChoice> handler = testConfirmationHandler;
        if (handler != null) {
            return handler.apply(request);
        }
        Application app = ApplicationManager.getApplication();
        if (app == null || app.isUnitTestMode() || app.isHeadlessEnvironment()) {
            return CollapseConfirmationChoice.PROCEED;
        }
        if (app.isDispatchThread()) {
            return showDialogOnEdt(project, request);
        }
        AtomicReference<CollapseConfirmationChoice> ref = new AtomicReference<>(CollapseConfirmationChoice.CANCEL);
        app.invokeAndWait(() -> ref.set(showDialogOnEdt(project, request)));
        return ref.get();
    }

    private static CollapseConfirmationChoice showDialogOnEdt(
            Project project,
            CollapseConfirmationRequest request
    ) {
        AtomicBoolean doNotAskSelected = new AtomicBoolean(false);
        DoNotAskOption doNotAsk = new DoNotAskOption.Adapter() {
            @Override
            public void rememberChoice(boolean isSelected, int exitCode) {
                if (isSelected && exitCode == Messages.YES) {
                    doNotAskSelected.set(true);
                }
            }

            @Override
            public @NotNull String getDoNotShowMessage() {
                return StvnCollapseConfirmationPolicy.DO_NOT_ASK_AGAIN_TEXT;
            }

            @Override
            public boolean shouldSaveOptionsOnCancel() {
                return false;
            }
        };

        boolean proceed = MessageDialogBuilder.yesNo(request.dialogTitle(), request.message())
            .yesText(StvnCollapseConfirmationPolicy.COLLAPSE_BUTTON_TEXT)
            .noText(StvnCollapseConfirmationPolicy.CANCEL_BUTTON_TEXT)
            .icon(Messages.getWarningIcon())
            .doNotAsk(doNotAsk)
            .ask(project);
        return new CollapseConfirmationChoice(proceed, proceed && doNotAskSelected.get());
    }
}
