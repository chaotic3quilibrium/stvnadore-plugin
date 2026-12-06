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
import org.stvnadore.core.StvnVocabulary;
import org.stvnadore.psi.ConstantDefinition;
import org.stvnadore.psi.PackageEnclosure;
import org.stvnadore.psi.SchemaType;

/**
 * Surgical Law 2 quick-fix that extracts an inline {@code #CONST} schema into a new collision-free
 * PascalCase nominal {@code :Type} declaration immediately above {@code #CONST} at canonical
 * {@code Ctrl+Alt+L} fixed-point indentation, then rewrites {@code #CONST} to reference {@code :<NewName>}.
 *
 * @since 2.0.0
 */
@NullMarked
public final class StvnExtractNominalTypeForConstantQuickFix
        extends LocalQuickFixAndIntentionActionOnPsiElement
        implements PriorityAction {

    @SafeFieldForPreview
    private final String extractedTypeName;

    @SafeFieldForPreview
    private final String extractedSchemaText;

    @SafeFieldForPreview
    private final Priority priority;

    /**
     * Constructs a Law 2 nominal-type extraction quick-fix anchored to {@code schemaElement}.
     *
     * @param schemaElement       target {@link SchemaType} on the offending {@link ConstantDefinition}
     * @param extractedTypeName   collision-free PascalCase nominal type identifier (for example, {@code ":BaseCoilKa"})
     * @param extractedSchemaText canonical STVN 2.0 schema text (for example, {@code "{ #unsigned #size 16 } :Int"})
     * @param priority            {@link Priority#TOP} when sole Law 2 fix, or {@link Priority#HIGH} behind reuse Fix A
     */
    public StvnExtractNominalTypeForConstantQuickFix(
            PsiElement schemaElement,
            String extractedTypeName,
            String extractedSchemaText,
            Priority priority
    ) {
        super(schemaElement);
        this.extractedTypeName = extractedTypeName;
        this.extractedSchemaText = extractedSchemaText;
        this.priority = priority;
    }

    @Override
    public @NotNull Priority getPriority() {
        return priority;
    }

    @Override
    public @NotNull String getText() {
        return "Extract nominal type '" + extractedTypeName + "' in '" + StvnVocabulary.KEYWORD_DEFS + "'";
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
        if (constDef == null) {
            return;
        }
        SchemaType schemaType = constDef.getSchemaType();
        if (schemaType == null) {
            return;
        }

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

        var valKw = constDef.getValueKeyword();
        var rhsVal = constDef.getValue();
        TextRange schemaRange = schemaType.getTextRange();
        if (valKw != null && rhsVal != null) {
            int kwEnd = valKw.getTextRange().getEndOffset();
            int valStart = rhsVal.getTextRange().getStartOffset();
            String betweenAfterSchema = document.getText(new TextRange(schemaRange.getEndOffset(), valStart));
            if (betweenAfterSchema.indexOf('\n') < 0
                    && document.getText(new TextRange(kwEnd, schemaRange.getStartOffset())).indexOf('\n') < 0) {
                document.replaceString(kwEnd, valStart, " " + extractedTypeName + " ");
            } else {
                document.replaceString(schemaRange.getStartOffset(), schemaRange.getEndOffset(), extractedTypeName);
            }
        } else {
            document.replaceString(schemaRange.getStartOffset(), schemaRange.getEndOffset(), extractedTypeName);
        }

        int constStartOffset = constDef.getTextRange().getStartOffset();
        int constLine = document.getLineNumber(constStartOffset);
        int lineStartOffset = document.getLineStartOffset(constLine);
        String indent = resolveDeclarationIndentation(document, lineStartOffset, constStartOffset, constDef);
        String extractedDeclLine = indent + extractedTypeName + " " + extractedSchemaText + "\n";
        document.insertString(lineStartOffset, extractedDeclLine);

        if (commitPhysical) {
            docManager.commitDocument(document);
        }
    }

    private static String resolveDeclarationIndentation(
            Document document,
            int lineStartOffset,
            int constStartOffset,
            ConstantDefinition constDef
    ) {
        if (constStartOffset > lineStartOffset) {
            String prefix = document.getText(new TextRange(lineStartOffset, constStartOffset));
            if (prefix.chars().allMatch(c -> c == ' ')) {
                return prefix;
            }
        }
        return PsiTreeUtil.getParentOfType(constDef, PackageEnclosure.class) != null
            ? "      "
            : "    ";
    }
}
