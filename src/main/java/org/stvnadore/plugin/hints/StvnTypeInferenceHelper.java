package org.stvnadore.plugin.hints;

import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.util.PsiTreeUtil;
import org.jetbrains.annotations.Nullable;
import org.jspecify.annotations.NullMarked;
import org.stvnadore.core.ir.StvnValue;
import org.stvnadore.plugin.reference.StvnTypeResolver;
import org.stvnadore.psi.*;

import java.util.HashSet;
import java.util.Set;

/**
 * Provides bounded-depth payload type inference and badge coordinate calculations
 * for STVN inlay hint rendering.
 */
@NullMarked
public final class StvnTypeInferenceHelper {

    private StvnTypeInferenceHelper() {}

    /**
     * Resolves display type label with a bounded recursion depth counter.
     *
     * @param value the PSI value to evaluate
     * @param maxDepth maximum recursion depth for resolving nested recursive structures
     * @return formatted type label, or null if unresolved
     */
    public static @Nullable String resolveValueTypeWithDepth(Value value, int maxDepth) {
        if (maxDepth <= 0) {
            return null;
        }
        return StvnTypeResolver.resolveValueType(value);
    }

    /**
     * Asserts whether a PSI value element matches the structural category of an expected schema.
     *
     * @param valueElement the AST value element
     * @param expectedSchema the expected schema type
     * @return true if structurally compatible, false otherwise
     */
    public static boolean isStructurallyCompatible(@Nullable Value valueElement, @Nullable SchemaType expectedSchema) {
        return isStructurallyCompatible(valueElement, expectedSchema, new HashSet<>(), new HashSet<>());
    }

    private static boolean isStructurallyCompatible(
        @Nullable Value valueElement,
        @Nullable SchemaType expectedSchema,
        Set<SchemaType> visited,
        Set<PsiElement> visitedConstants
    ) {
        if (valueElement == null || expectedSchema == null || !visited.add(expectedSchema)) {
            return false;
        }
        var resolved = StvnTypeResolver.unwrapNominalSchemaChain(expectedSchema);
        var toInspect = (resolved != null) ? resolved : expectedSchema;
        if (toInspect != expectedSchema && !visited.add(toInspect)) {
            return false;
        }

        var valKw = valueElement.getValueKeyword();
        if (valKw != null) {
            var enumCtor = toInspect.getSchemaConstructor();
            boolean isMatchingEnumVariant = enumCtor != null
                && enumCtor.getSumType() != null
                && enumCtor.getSumType().getEnumDef() != null
                && enumCtor.getSumType().getEnumDef().getValueKeywordList().stream()
                    .anyMatch(v -> v.getText().trim().equals(valKw.getText().trim()));
            if (!isMatchingEnumVariant) {
                var constDef = StvnTypeResolver.resolveContextAwareConstantDefinition(valKw);
                if (constDef != null) {
                    if (StvnTypeResolver.isPoisonedConstantDefinition(constDef) || !visitedConstants.add(constDef)) {
                        return StvnTypeResolver.isPoisonedSchemaStructurallyAssignable(
                            constDef.getSchemaType(),
                            expectedSchema
                        );
                    }
                    if (StvnTypeResolver.hasConstantNominalBrandMismatch(constDef, expectedSchema)) {
                        return false;
                    }
                    var constVal = constDef.getValue();
                    return constVal != null
                        && isStructurallyCompatible(constVal, expectedSchema, new HashSet<>(), visitedConstants);
                }
            }
        }

        var constructor = toInspect.getSchemaConstructor();
        if (constructor == null) {
            return true;
        }

        var collection = constructor.getCollectionType();
        if (collection != null) {
            var collVal = valueElement.getCollectionValue();
            if (collVal == null) {
                return false;
            }
            var firstChild = collection.getFirstChild();
            var tokenText = (firstChild != null) ? firstChild.getText() : "";
            if (org.stvnadore.core.StvnVocabulary.TYPE_MAP.equals(tokenText)) {
                return collVal.getMapLiteral() != null;
            } else if (org.stvnadore.core.StvnVocabulary.TYPE_SET.equals(tokenText) || org.stvnadore.core.StvnVocabulary.TYPE_SEQ.equals(tokenText)) {
                return collVal.getListLiteral() != null;
            }
            return true;
        }

        var product = constructor.getProductType();
        if (product != null) {
            var collVal = valueElement.getCollectionValue();
            return collVal != null && collVal.getTupleLiteral() != null;
        }

        var sum = constructor.getSumType();
        if (sum != null) {
            if (sum.getEnumDef() != null) {
                return valueElement.getValueKeyword() != null || (valueElement.getText() != null && valueElement.getText().startsWith(org.stvnadore.core.StvnVocabulary.SIGIL_VALUE));
            }
            var innerSchemas = PsiTreeUtil.getChildrenOfTypeAsList(sum, SchemaType.class);
            String sumText = sum.getText().trim();
            if (valueElement.getExplicitOptionValue() != null
                    && sumText.startsWith(org.stvnadore.core.StvnVocabulary.TYPE_OPTION)) {
                var innerOptVal = valueElement.getExplicitOptionValue().getValue();
                return innerOptVal == null
                    || (!innerSchemas.isEmpty()
                        && isStructurallyCompatible(innerOptVal, innerSchemas.get(0), new HashSet<>(visited), new HashSet<>(visitedConstants)));
            }
            if (valueElement.getExplicitEitherValue() != null
                    && sumText.startsWith(org.stvnadore.core.StvnVocabulary.TYPE_EITHER)
                    && innerSchemas.size() >= 2) {
                var expEither = valueElement.getExplicitEitherValue();
                boolean isLeft = expEither.getLeftLiteral() != null || expEither.getLeftShortLiteral() != null;
                var innerEitherVal = expEither.getValue();
                return innerEitherVal == null
                    || isStructurallyCompatible(innerEitherVal, innerSchemas.get(isLeft ? 0 : 1), new HashSet<>(visited), new HashSet<>(visitedConstants));
            }
            if (valueElement.getExplicitUnionValue() != null
                    && sumText.startsWith(org.stvnadore.core.StvnVocabulary.TYPE_UNION)) {
                var expUnion = valueElement.getExplicitUnionValue();
                var idxOpt = org.stvnadore.plugin.psi.StvnPsiLiteralEvaluator.resolveZeroBasedUnionBranchIndex(
                    expUnion.getUnionTagPrefix().getText().trim(),
                    innerSchemas.size()
                );
                if (idxOpt.isEmpty()) {
                    return false;
                }
                var innerUnionVal = expUnion.getValue();
                return innerUnionVal == null
                    || isStructurallyCompatible(innerUnionVal, innerSchemas.get(idxOpt.getAsInt()), new HashSet<>(visited), new HashSet<>(visitedConstants));
            }
            for (var branch : innerSchemas) {
                if (isStructurallyCompatible(valueElement, branch, new HashSet<>(visited), new HashSet<>(visitedConstants))) {
                    return true;
                }
            }
            return false;
        }

        var atomic = constructor.getAtomicType();
        if (atomic != null) {
            return valueElement.getCollectionValue() == null;
        }

        return true;
    }

    /**
     * Calculates the document offset for positioning an inlay badge relative to algebraic containers.
     *
     * @param valueElement the PSI value element being badged
     * @param coreNode the resolved core value representation
     * @return the document offset where the inlay badge should be anchored
     */
    public static int calculateInlayBadgeOffset(Value valueElement, @Nullable StvnValue coreNode) {
        var optPsi = valueElement.getExplicitOptionValue();
        if (optPsi != null && coreNode != null && StvnTypeResolver.isUnspooledContainer(optPsi, coreNode)) {
            var someLit = optPsi.getSomeLiteral();
            if (someLit != null) return someLit.getTextRange().getEndOffset();
            var someShortLit = optPsi.getSomeShortLiteral();
            if (someShortLit != null) return someShortLit.getTextRange().getEndOffset();
        }

        var eitherPsi = valueElement.getExplicitEitherValue();
        if (eitherPsi != null && coreNode != null && StvnTypeResolver.isUnspooledContainer(eitherPsi, coreNode)) {
            var leftLit = eitherPsi.getLeftLiteral();
            if (leftLit != null) return leftLit.getTextRange().getEndOffset();
            var leftShortLit = eitherPsi.getLeftShortLiteral();
            if (leftShortLit != null) return leftShortLit.getTextRange().getEndOffset();
            var rightLit = eitherPsi.getRightLiteral();
            if (rightLit != null) return rightLit.getTextRange().getEndOffset();
            var rightShortLit = eitherPsi.getRightShortLiteral();
            if (rightShortLit != null) return rightShortLit.getTextRange().getEndOffset();
        }

        var unionPsi = valueElement.getExplicitUnionValue();
        if (unionPsi != null && coreNode != null && StvnTypeResolver.isUnspooledContainer(unionPsi, coreNode)) {
            var tagPrefix = unionPsi.getUnionTagPrefix();
            if (tagPrefix != null) return tagPrefix.getTextRange().getEndOffset();
            var firstChild = unionPsi.getFirstChild();
            if (firstChild != null) return firstChild.getTextRange().getEndOffset();
        }

        return valueElement.getTextRange().getEndOffset();
    }

    /**
     * Determines whether a PSI element is the direct wrapped payload of an explicit algebraic sum wrapper
     * (stopping at composite container boundaries so interior container elements retain their inlay hints).
     *
     * @param element the PSI element to test
     * @return {@code true} if {@code element} is a direct non-unspooled child of an explicit sum wrapper
     */
    public static boolean isInnerChildOfAlgebraicContainer(PsiElement element) {
        var curr = element.getParent();
        while (curr != null && !(curr instanceof PsiFile) && !(curr instanceof BodyEntry)) {
            if (curr instanceof CollectionValue
                    || curr instanceof MapLiteral
                    || curr instanceof MapEntry
                    || curr instanceof ListLiteral
                    || curr instanceof TupleLiteral) {
                return false;
            }
            if (curr instanceof ExplicitOptionValue || curr instanceof ExplicitEitherValue || curr instanceof ExplicitUnionValue) {
                if (StvnTypeResolver.isBinaryPrefixKeyMapEntryWrapper(curr)) {
                    curr = curr.getParent();
                    continue;
                }
                var containerVal = (curr instanceof Value) ? (Value) curr : PsiTreeUtil.getParentOfType(curr, Value.class);
                if (containerVal != null) {
                    var coreNode = StvnTypeResolver.resolveCoreValue(containerVal);
                    if (coreNode != null && StvnTypeResolver.isUnspooledContainer(curr, coreNode)) {
                        curr = curr.getParent();
                        continue;
                    }
                }
                return true;
            }
            curr = curr.getParent();
        }
        return false;
    }

    /**
     * Checks whether any enclosing composite container around {@code valueElement} inside {@code :body}
     * fails schema resolution or grounded structural compatibility across both its outer explicit-sum
     * slot root and the container literal itself (for example, Trap 8 {@code #Some ( 42 )} on
     * {@code :Option(:Int)}, {@code #99 { ... }} branch overflow, or {@code #Some #1 { ... }} on a scalar branch).
     *
     * @param valueElement the candidate {@code :body} {@link Value} element
     * @return {@code true} when an enclosing container is structurally incompatible with its slot schema
     */
    public static boolean hasIncompatibleEnclosingContainer(Value valueElement) {
        PsiElement curr = valueElement.getParent();
        while (curr != null && !(curr instanceof PsiFile) && !(curr instanceof BodyEntry)) {
            if (curr instanceof CollectionValue collVal && collVal.getParent() instanceof Value containerVal) {
                Value slotRoot = resolveEnclosingExplicitSlotRoot(containerVal);
                var slotInfo = StvnTypeResolver.resolveBaseTypeInfo(slotRoot);
                if (slotInfo == null || slotInfo.getSchema() == null) {
                    return true;
                }
                if (!StvnTypeResolver.isUngroundedSchemaType(slotInfo.getSchema())
                        && !isStructurallyCompatible(slotRoot, slotInfo.getSchema())) {
                    return true;
                }
                if (containerVal != slotRoot) {
                    var containerInfo = StvnTypeResolver.resolveBaseTypeInfo(containerVal);
                    if (containerInfo == null || containerInfo.getSchema() == null) {
                        return true;
                    }
                    if (!StvnTypeResolver.isUngroundedSchemaType(containerInfo.getSchema())
                            && !isStructurallyCompatible(containerVal, containerInfo.getSchema())) {
                        return true;
                    }
                }
                curr = slotRoot.getParent();
                continue;
            }
            curr = curr.getParent();
        }
        return false;
    }

    private static Value resolveEnclosingExplicitSlotRoot(Value startValue) {
        Value current = startValue;
        while (true) {
            PsiElement parent = current.getParent();
            if (!(parent instanceof ExplicitOptionValue
                    || parent instanceof ExplicitEitherValue
                    || parent instanceof ExplicitUnionValue)) {
                return current;
            }
            if (StvnTypeResolver.isBinaryPrefixKeyMapEntryWrapper(parent)) {
                return current;
            }
            if (!(parent.getParent() instanceof Value outerVal)) {
                return current;
            }
            var coreNode = StvnTypeResolver.resolveCoreValue(outerVal);
            if (coreNode != null && StvnTypeResolver.isUnspooledContainer(parent, coreNode)) {
                return current;
            }
            current = outerVal;
        }
    }
}
