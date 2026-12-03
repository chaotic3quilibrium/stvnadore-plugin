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
 * Surgical Law 1 ({@code E027-ERR_INCOMPATIBLE_NOMINAL_TYPE}) quick-fix that updates a same-file
 * {@code #CONST} declaration's schema to {@code <targetTypeToken>} when verified by an in-memory
 * {@code StvnCompiler} probe to satisfy {@code <targetTypeToken>} with zero sibling regressions.
 *
 * @since 2.0.0
 */
@NullMarked
public final class StvnChangeConstantTypeQuickFix
        extends LocalQuickFixAndIntentionActionOnPsiElement
        implements PriorityAction {

    @SafeFieldForPreview
    private final String constantDisplayName;

    @SafeFieldForPreview
    private final String targetTypeToken;

    @SafeFieldForPreview
    private final Priority priority;

    /**
     * Constructs a Law 1 constant-rebranding quick-fix anchored to {@code constSchemaElement}.
     *
     * @param constSchemaElement  target {@link SchemaType} on the same-file {@link ConstantDefinition}
     * @param constantDisplayName constant identifier (for example, {@code "#RAW_COIL"})
     * @param targetTypeToken     target Law-2-compliant type token (for example, {@code ":FlatTopSolenoidKa"} or {@code ":Int"})
     * @param priority            intention display priority
     */
    public StvnChangeConstantTypeQuickFix(
            PsiElement constSchemaElement,
            String constantDisplayName,
            String targetTypeToken,
            Priority priority
    ) {
        super(constSchemaElement);
        this.constantDisplayName = constantDisplayName;
        this.targetTypeToken = targetTypeToken;
        this.priority = priority;
    }

    @Override
    public @NotNull Priority getPriority() {
        return priority;
    }

    @Override
    public @NotNull String getText() {
        return "Change '" + constantDisplayName + "' type to '" + targetTypeToken + "'";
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
            schemaType.replace(StvnElementFactory.createSchemaType(project, targetTypeToken));
            return;
        }

        PsiDocumentManager docManager = PsiDocumentManager.getInstance(project);
        boolean commitPhysical = file.isPhysical()
            && !IntentionPreviewUtils.isPreviewElement(startElement)
            && !IntentionPreviewUtils.isPreviewElement(file);
        if (commitPhysical) {
            docManager.doPostponedOperationsAndUnblockDocument(document);
        }

        TextRange range = schemaType.getTextRange();
        document.replaceString(range.getStartOffset(), range.getEndOffset(), targetTypeToken);
        if (commitPhysical) {
            docManager.commitDocument(document);
        }
    }
}
