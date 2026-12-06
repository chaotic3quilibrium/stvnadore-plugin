package org.stvnadore.plugin.intentions;

import com.intellij.codeInsight.daemon.impl.IntentionActionFilter;
import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.codeInsight.intention.IntentionActionDelegate;
import com.intellij.codeInsight.intention.impl.ConvertAbsolutePathToRelativeIntentionAction;
import com.intellij.codeInsight.intention.impl.ConvertRelativePathToAbsoluteIntentionAction;
import com.intellij.psi.PsiFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jspecify.annotations.NullMarked;
import org.stvnadore.plugin.StvnFile;

/**
 * Suppresses built-in IntelliJ Platform {@code FileReference} path-conversion intentions
 * ({@code Convert path to absolute} and {@code Convert path to relative}) inside {@link StvnFile}
 * buffers while keeping {@code FileReference} {@code GotoDeclaration}, file rename refactoring,
 * and relative module path auto-completion intact.
 *
 * @since 2.0.0
 */
@NullMarked
public final class StvnIncludePathIntentionFilter implements IntentionActionFilter {

    /**
     * Constructs a new {@code StvnIncludePathIntentionFilter} instance.
     */
    public StvnIncludePathIntentionFilter() {
    }

    @Override
    public boolean accept(@NotNull IntentionAction intentionAction, @Nullable PsiFile file) {
        if (!(file instanceof StvnFile)) {
            return true;
        }
        IntentionAction unwrapped = IntentionActionDelegate.unwrap(intentionAction);
        if (unwrapped instanceof ConvertRelativePathToAbsoluteIntentionAction
                || unwrapped instanceof ConvertAbsolutePathToRelativeIntentionAction) {
            return false;
        }
        String className = unwrapped.getClass().getName();
        if (className.endsWith("ConvertRelativePathToAbsoluteIntentionAction")
                || className.endsWith("ConvertAbsolutePathToRelativeIntentionAction")) {
            return false;
        }
        String familyName = unwrapped.getFamilyName();
        return !"Convert relative path to absolute".equals(familyName)
            && !"Convert absolute path to relative".equals(familyName)
            && !"Convert path to absolute".equals(familyName)
            && !"Convert path to relative".equals(familyName);
    }
}
