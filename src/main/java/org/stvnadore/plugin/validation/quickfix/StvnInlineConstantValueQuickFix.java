package org.stvnadore.plugin.validation.quickfix;

import com.intellij.codeInsight.intention.FileModifier.SafeFieldForPreview;
import com.intellij.codeInsight.intention.PriorityAction;
import com.intellij.codeInsight.intention.preview.IntentionPreviewUtils;
import com.intellij.codeInspection.LocalQuickFixAndIntentionActionOnPsiElement;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import org.jetbrains.annotations.NotNull;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

/**
 * Surgical Law 1 ({@code E027-ERR_INCOMPATIBLE_NOMINAL_TYPE}) quick-fix that replaces an
 * incompatible {@code #CONST} reference at the usage site with its resolved literal value text.
 *
 * @since 2.0.0
 */
@NullMarked
public final class StvnInlineConstantValueQuickFix
        extends LocalQuickFixAndIntentionActionOnPsiElement
        implements PriorityAction {

    @SafeFieldForPreview
    private final String constantDisplayName;

    @SafeFieldForPreview
    private final String inlineValueText;

    @SafeFieldForPreview
    private final Priority priority;

    /**
     * Constructs a Law 1 constant-inlining quick-fix anchored to {@code usageElement}.
     *
     * @param usageElement        offending {@code ValueKeyword} or {@code MetadataValue} reference node
     * @param constantDisplayName authored constant token (for example, {@code "#RAW_COIL"})
     * @param inlineValueText     resolved RHS literal text (for example, {@code "0x01F4"})
     * @param priority            intention display priority
     */
    public StvnInlineConstantValueQuickFix(
            PsiElement usageElement,
            String constantDisplayName,
            String inlineValueText,
            Priority priority
    ) {
        super(usageElement);
        this.constantDisplayName = constantDisplayName;
        this.inlineValueText = inlineValueText;
        this.priority = priority;
    }

    @Override
    public @NotNull Priority getPriority() {
        return priority;
    }

    @Override
    public @NotNull String getText() {
        return "Inline constant '" + constantDisplayName + "' value";
    }

    @Override
    public @NotNull String getFamilyName() {
        return getText();
    }

    @Override
    public void invoke(
            @NotNull Project project,
            @NotNull PsiFile file,
            @Nullable Editor editor,
            @NotNull PsiElement startElement,
            @NotNull PsiElement endElement
    ) {
        Document document = file.getViewProvider().getDocument();
        if (document == null) {
            return;
        }

        PsiDocumentManager docManager = PsiDocumentManager.getInstance(project);
        boolean commitPhysical = file.isPhysical()
            && !IntentionPreviewUtils.isPreviewElement(startElement)
            && !IntentionPreviewUtils.isPreviewElement(file);
        if (commitPhysical) {
            docManager.doPostponedOperationsAndUnblockDocument(document);
        }

        TextRange range = startElement.getTextRange();
        document.replaceString(range.getStartOffset(), range.getEndOffset(), inlineValueText);
        if (commitPhysical) {
            docManager.commitDocument(document);
        }
    }
}
