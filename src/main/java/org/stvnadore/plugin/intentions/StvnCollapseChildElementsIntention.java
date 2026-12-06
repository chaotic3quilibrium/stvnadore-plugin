package org.stvnadore.plugin.intentions;

import com.intellij.codeInsight.intention.FileModifier.SafeFieldForPreview;
import com.intellij.codeInsight.intention.PriorityAction;
import com.intellij.codeInsight.intention.PsiElementBaseIntentionAction;
import com.intellij.codeInsight.intention.preview.IntentionPreviewInfo;
import com.intellij.codeInsight.intention.preview.IntentionPreviewUtils;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.util.IncorrectOperationException;
import org.jetbrains.annotations.NotNull;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.stvnadore.plugin.StvnLanguage;

/**
 * Intention action that collapses eligible multi-line direct child elements onto single lines
 * while preserving the enclosing parent container's multi-line layout and standalone comments,
 * guarded by configurable confirmation prompts when child comments are removed or fenced strings
 * are converted.
 *
 * @since 2.0.0
 */
@NullMarked
public final class StvnCollapseChildElementsIntention
        extends PsiElementBaseIntentionAction
        implements PriorityAction {

    /**
     * Canonical user-facing action text and family name.
     */
    public static final String TEXT = "Collapse child elements to single lines";

    @SafeFieldForPreview
    private volatile Priority currentPriority = Priority.NORMAL;

    /**
     * Constructs a new {@code StvnCollapseChildElementsIntention}.
     */
    public StvnCollapseChildElementsIntention() {
    }

    @Override
    public @NotNull Priority getPriority() {
        return currentPriority;
    }

    @Override
    public @NotNull String getText() {
        return TEXT;
    }

    @Override
    public @NotNull String getFamilyName() {
        return TEXT;
    }

    @Override
    public boolean isAvailable(@NotNull Project project, @Nullable Editor editor, @NotNull PsiElement element) {
        PsiFile file = element.getContainingFile();
        if (editor == null || file == null || !file.getLanguage().isKindOf(StvnLanguage.INSTANCE)) {
            return false;
        }
        var op = StvnContainerLayoutUtil.findCollapseChildrenOperation(file, editor.getCaretModel().getOffset());
        if (op == null) {
            return false;
        }
        this.currentPriority = op.priority();
        return true;
    }

    @Override
    public boolean startInWriteAction() {
        return false;
    }

    @Override
    public void invoke(@NotNull Project project, @Nullable Editor editor, @NotNull PsiElement element)
            throws IncorrectOperationException {
        PsiFile file = element.getContainingFile();
        if (editor == null || file == null) {
            return;
        }
        var op = StvnContainerLayoutUtil.findCollapseChildrenOperation(file, editor.getCaretModel().getOffset());
        if (op == null) {
            return;
        }
        if (!file.isPhysical() || IntentionPreviewUtils.isPreviewElement(file)) {
            StvnContainerLayoutUtil.applyOperation(project, file, op);
            return;
        }
        StvnCollapseConfirmationHelper.confirmAndApplyCollapse(project, file, getText(), op);
    }

    @Override
    public @NotNull IntentionPreviewInfo generatePreview(
            @NotNull Project project,
            @NotNull Editor editor,
            @NotNull PsiFile file
    ) {
        var op = StvnContainerLayoutUtil.findCollapseChildrenOperation(file, editor.getCaretModel().getOffset());
        if (op == null) {
            return IntentionPreviewInfo.EMPTY;
        }
        StvnContainerLayoutUtil.applyOperation(project, file, op);
        return IntentionPreviewInfo.DIFF;
    }
}
