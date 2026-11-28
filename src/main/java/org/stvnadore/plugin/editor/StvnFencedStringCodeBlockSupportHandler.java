package org.stvnadore.plugin.editor;

import com.intellij.codeInsight.highlighting.CodeBlockSupportHandler;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiElement;
import org.jetbrains.annotations.NotNull;
import org.jspecify.annotations.NullMarked;

import java.util.Collections;
import java.util.List;

/**
 * Provides structural code-block delimiter highlighting, sticky off-screen scope hints, and
 * {@code Ctrl+[} / {@code Ctrl+]} ({@code Ctrl+Shift+[} / {@code Ctrl+Shift+]}) block navigation
 * for STVN Rule {@code STR-04} fenced string literals.
 */
@NullMarked
public final class StvnFencedStringCodeBlockSupportHandler implements CodeBlockSupportHandler {

    /**
     * Constructs a new {@code StvnFencedStringCodeBlockSupportHandler} instance.
     */
    public StvnFencedStringCodeBlockSupportHandler() {
    }

    @Override
    public @NotNull List<TextRange> getCodeBlockMarkerRanges(@NotNull PsiElement elementAtCursor) {
        return StvnFencedStringPsiSupport.extractValidFencedString(elementAtCursor)
            .map(resolved -> List.of(
                StvnFencedStringPsiSupport.toTextRange(resolved.span().openDelimiterRange()),
                StvnFencedStringPsiSupport.toTextRange(resolved.span().closeDelimiterRange())
            ))
            .orElse(Collections.emptyList());
    }

    @Override
    public @NotNull TextRange getCodeBlockRange(@NotNull PsiElement elementAtCursor) {
        return StvnFencedStringPsiSupport.extractValidFencedString(elementAtCursor)
            .map(resolved -> StvnFencedStringPsiSupport.toTextRange(resolved.span().fullRange()))
            .orElse(TextRange.EMPTY_RANGE);
    }
}
