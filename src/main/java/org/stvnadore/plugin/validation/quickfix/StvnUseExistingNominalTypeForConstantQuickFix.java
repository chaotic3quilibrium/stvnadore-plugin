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
import com.intellij.psi.util.PsiTreeUtil;
import org.jetbrains.annotations.NotNull;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.stvnadore.plugin.psi.StvnElementFactory;
import org.stvnadore.psi.ConstantDefinition;
import org.stvnadore.psi.SchemaType;

/**
 * Surgical {@link PriorityAction.Priority#TOP} quick-fix that rewrites a Law-2-violating
 * {@code #CONST} inline schema to reference an already-declared matching nominal {@code :Type}
 * in the same {@code :defs} or {@code :package} scope.
 *
 * @since 2.0.0
 */
@NullMarked
public final class StvnUseExistingNominalTypeForConstantQuickFix
        extends LocalQuickFixAndIntentionActionOnPsiElement
        implements PriorityAction {

    @SafeFieldForPreview
    private final String existingTypeName;

    /**
     * Constructs a Law 2 nominal-type reuse quick-fix anchored to {@code constDef}'s {@link SchemaType}.
     *
     * @param schemaElement    target {@link SchemaType} on the offending {@link ConstantDefinition}
     * @param existingTypeName canonical local nominal type identifier (for example, {@code ":CoilKa"})
     */
    public StvnUseExistingNominalTypeForConstantQuickFix(PsiElement schemaElement, String existingTypeName) {
        super(schemaElement);
        this.existingTypeName = existingTypeName;
    }

    @Override
    public @NotNull Priority getPriority() {
        return Priority.TOP;
    }

    @Override
    public @NotNull String getText() {
        return "Use existing nominal type '" + existingTypeName + "'";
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
        ConstantDefinition constDef = startElement instanceof ConstantDefinition cd
            ? cd
            : PsiTreeUtil.getParentOfType(startElement, ConstantDefinition.class, false);
        SchemaType schemaType = startElement instanceof SchemaType st
            ? st
            : (constDef != null ? constDef.getSchemaType() : null);
        if (schemaType == null) {
            return;
        }

        Document document = file.getViewProvider().getDocument();
        if (document == null) {
            schemaType.replace(StvnElementFactory.createSchemaType(project, existingTypeName));
            return;
        }

        PsiDocumentManager docManager = PsiDocumentManager.getInstance(project);
        boolean commitPhysical = file.isPhysical()
            && !IntentionPreviewUtils.isPreviewElement(startElement)
            && !IntentionPreviewUtils.isPreviewElement(file);
        if (commitPhysical) {
            docManager.doPostponedOperationsAndUnblockDocument(document);
        }

        TextRange replaceRange = schemaType.getTextRange();
        document.replaceString(replaceRange.getStartOffset(), replaceRange.getEndOffset(), existingTypeName);
        if (commitPhysical) {
            docManager.commitDocument(document);
        }
    }
}
