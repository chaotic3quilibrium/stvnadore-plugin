package org.stvnadore.plugin.psi;

import com.intellij.lang.ASTNode;
import com.intellij.psi.PsiElement;
import com.intellij.psi.util.PsiTreeUtil;
import org.jetbrains.annotations.Nullable;
import org.jspecify.annotations.NullMarked;
import org.stvnadore.psi.ExplicitEitherValue;
import org.stvnadore.psi.ExplicitOptionValue;
import org.stvnadore.psi.ExplicitUnionValue;
import org.stvnadore.psi.MapEntry;
import org.stvnadore.psi.StvnTypes;
import org.stvnadore.psi.Value;

import java.util.List;

/**
 * Pure-PSI arity and binary prefix-tag decomposition helper for {@link MapEntry} nodes.
 */
@NullMarked
public final class StvnMapEntryPsiUtil {

    private StvnMapEntryPsiUtil() {
    }

    /**
     * Normalized key/value view of a structurally valid two-slot {@link MapEntry}.
     *
     * @param lbrack          opening {@code [} AST node
     * @param keyElement      AST element spanning the key slot ({@link Value} or prefix tag leaf)
     * @param keyValue        key {@link Value} when parsed as a two-value entry; {@code null} when unwrapped from a prefix tag
     * @param mappedValue     mapped value {@link Value}
     * @param rbrack          closing {@code ]} AST node
     * @param prefixUnwrapped {@code true} when decomposed from a single binary prefix-tagged {@code [ #Tag value ]} node
     */
    public record MapEntrySlots(
        ASTNode lbrack,
        PsiElement keyElement,
        @Nullable Value keyValue,
        Value mappedValue,
        ASTNode rbrack,
        boolean prefixUnwrapped
    ) {
    }

    /**
     * Extracts key and value slots from {@code entry}, returning {@code null} when {@code entry}
     * contains syntax error elements or has wrong arity ({@code 0}, non-prefix {@code 1}, or {@code >= 3}).
     *
     * @param entry candidate {@link MapEntry}
     * @return decomposed {@link MapEntrySlots}, or {@code null} when malformed
     */
    public static @Nullable MapEntrySlots extractSlots(@Nullable MapEntry entry) {
        if (entry == null || PsiTreeUtil.hasErrorElements(entry)) {
            return null;
        }
        ASTNode node = entry.getNode();
        ASTNode lbrack = node.findChildByType(StvnTypes.LBRACK);
        ASTNode rbrack = findLastDirectBracket(node, StvnTypes.RBRACK);
        if (lbrack == null || rbrack == null) {
            return null;
        }
        List<Value> values = entry.getValueList();
        if (values.size() == 2) {
            return new MapEntrySlots(lbrack, values.get(0), values.get(0), values.get(1), rbrack, false);
        }
        if (values.size() == 1) {
            return unwrapBinaryPrefixTaggedKey(lbrack, values.get(0), rbrack);
        }
        return null;
    }

    private static @Nullable MapEntrySlots unwrapBinaryPrefixTaggedKey(
            ASTNode lbrack,
            Value singleValue,
            ASTNode rbrack
    ) {
        ExplicitOptionValue opt = singleValue.getExplicitOptionValue();
        if (opt != null && opt.getValue() != null && opt.getFirstChild() != null && opt.getFirstChild() != opt.getValue()) {
            return new MapEntrySlots(lbrack, opt.getFirstChild(), null, opt.getValue(), rbrack, true);
        }
        ExplicitEitherValue either = singleValue.getExplicitEitherValue();
        if (either != null && either.getValue() != null && either.getFirstChild() != null && either.getFirstChild() != either.getValue()) {
            return new MapEntrySlots(lbrack, either.getFirstChild(), null, either.getValue(), rbrack, true);
        }
        ExplicitUnionValue union = singleValue.getExplicitUnionValue();
        if (union != null && union.getValue() != null && union.getFirstChild() != null && union.getFirstChild() != union.getValue()) {
            return new MapEntrySlots(lbrack, union.getFirstChild(), null, union.getValue(), rbrack, true);
        }
        return null;
    }

    private static @Nullable ASTNode findLastDirectBracket(ASTNode parent, com.intellij.psi.tree.IElementType type) {
        ASTNode found = null;
        for (ASTNode cur = parent.getFirstChildNode(); cur != null; cur = cur.getTreeNext()) {
            if (cur.getElementType() == type) {
                found = cur;
            }
        }
        return found;
    }
}
