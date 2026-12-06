package org.stvnadore.plugin.editor;

import com.intellij.codeInsight.highlighting.CodeBlockSupportHandler;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiElement;
import org.jetbrains.annotations.NotNull;
import org.jspecify.annotations.NullMarked;

import java.util.Collections;
import java.util.List;

/**
 * Provides structural code-block delimiter highlighting, gutter scope lines, blank-line indent continuity,
 * and sticky off-screen scope hints for STVN Rule {@code STR-04} fenced string literals while leaving
 * {@code Ctrl+[} and {@code Ctrl+]} anchor navigation to {@link StvnCodeBlockNavigationActionHandler}.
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
        // Return EMPTY_RANGE so CodeBlockUtil never clamps outward second-press container climbs
        // to fullRange.startOffset / fullRange.endOffset when delegated from StvnCodeBlockNavigationActionHandler.
        return TextRange.EMPTY_RANGE;
    }
}
