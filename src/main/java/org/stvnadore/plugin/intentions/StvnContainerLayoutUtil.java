package org.stvnadore.plugin.intentions;

import com.intellij.codeInsight.intention.PriorityAction;
import com.intellij.codeInsight.intention.preview.IntentionPreviewUtils;
import com.intellij.lang.ASTNode;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.PsiComment;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.TokenType;
import com.intellij.psi.tree.IElementType;
import com.intellij.psi.util.PsiTreeUtil;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.stvnadore.core.StvnVocabulary;
import org.stvnadore.plugin.psi.StvnPsiLiteralEvaluator;
import org.stvnadore.plugin.settings.StvnSettings;
import org.stvnadore.psi.BodyEntry;
import org.stvnadore.psi.CollectionType;
import org.stvnadore.psi.ConstantDefinition;
import org.stvnadore.psi.DefsEntry;
import org.stvnadore.psi.EnumDef;
import org.stvnadore.psi.IncludeStmt;
import org.stvnadore.psi.ListLiteral;
import org.stvnadore.psi.MapEntry;
import org.stvnadore.psi.MapLiteral;
import org.stvnadore.plugin.psi.StvnMapEntryPsiUtil;
import org.stvnadore.psi.MetaBlock;
import org.stvnadore.psi.MetaEntry;
import org.stvnadore.psi.MetadataEntry;
import org.stvnadore.psi.MetadataMap;
import org.stvnadore.psi.MetadataValue;
import org.stvnadore.psi.NestedPackageIllegal;
import org.stvnadore.psi.PackageEnclosure;
import org.stvnadore.psi.ProductType;
import org.stvnadore.psi.SchemaConstructor;
import org.stvnadore.psi.SchemaType;
import org.stvnadore.psi.StringLiteral;
import org.stvnadore.psi.StvnTypes;
import org.stvnadore.psi.SumType;
import org.stvnadore.psi.TupleLiteral;
import org.stvnadore.psi.TypeDefinition;
import org.stvnadore.psi.TypeEntry;
import org.stvnadore.psi.UseAliasBlock;
import org.stvnadore.psi.UseElement;
import org.stvnadore.psi.UseMapAlias;
import org.stvnadore.psi.UseStmt;
import org.stvnadore.psi.Value;
import org.stvnadore.psi.ValueKeyword;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Stateless PSI layout synthesis utility backing {@link StvnExpandContainerIntention},
 * {@link StvnCollapseContainerIntention}, {@link StvnCollapseChildElementsIntention},
 * {@link StvnExpandMapEntryIntention}, {@link StvnCollapseMapEntryIntention},
 * {@link StvnExpandAllMapEntriesIntention}, and {@link StvnCollapseAllMapEntriesIntention}.
 *
 * @since 2.0.0
 */
@NullMarked
public final class StvnContainerLayoutUtil {

    private static final String INDENT_STEP = "  ";

    private StvnContainerLayoutUtil() {
    }

    /**
     * Pure text-replacement operation computed over an STVN {@link PsiFile}.
     *
     * @param range                      half-open document character range to replace
     * @param replacement                canonical single-line or multi-line STVN replacement text
     * @param priority                   caret-proximity intention priority ({@link PriorityAction.Priority#NORMAL} on container
     *                                   delimiters/whitespace, {@link PriorityAction.Priority#LOW} inside inner leaf tokens)
     * @param removedCommentCount        exact count of interior {@code //} comments removed by this operation
     * @param convertedFencedStringCount exact count of {@code LITERAL_STRING_FENCED} literals converted to escaped strings
     */
    public record LayoutOperation(
        TextRange range,
        String replacement,
        PriorityAction.Priority priority,
        int removedCommentCount,
        int convertedFencedStringCount
    ) {
        /**
         * Constructs a {@link LayoutOperation} with zero comment removals and zero fenced-string conversions.
         *
         * @param range       half-open document character range to replace
         * @param replacement canonical single-line or multi-line STVN replacement text
         * @param priority    caret-proximity intention priority
         */
        public LayoutOperation(TextRange range, String replacement, PriorityAction.Priority priority) {
            this(range, replacement, priority, 0, 0);
        }

        /**
         * Constructs a {@link LayoutOperation} with default {@link PriorityAction.Priority#NORMAL} priority
         * and zero comment/fenced-string transformation counts.
         *
         * @param range       half-open document character range to replace
         * @param replacement canonical single-line or multi-line STVN replacement text
         */
        public LayoutOperation(TextRange range, String replacement) {
            this(range, replacement, PriorityAction.Priority.NORMAL, 0, 0);
        }
    }

    private record CollapseMetrics(
        int removedComments,
        int convertedFencedStrings
    ) {}

    private record MapEntrySlice(
        ASTNode lbrack,
        PsiElement keyElement,
        @Nullable Value keyValue,
        Value entryValue,
        ASTNode rbrack
    ) {
        TextRange textRange() {
            return new TextRange(lbrack.getStartOffset(), rbrack.getTextRange().getEndOffset());
        }
    }

    /**
     * Applies {@code op} directly to {@code file}'s underlying {@link Document} and commits PSI,
     * operating cleanly on both physical editor buffers and non-physical {@code IntentionPreviewInfo.DIFF} copies.
     *
     * @param project active IntelliJ project
     * @param file    target physical or preview STVN file
     * @param op      precomputed layout replacement operation
     */
    public static void applyOperation(Project project, PsiFile file, LayoutOperation op) {
        Document document = file.getViewProvider().getDocument();
        if (document == null) {
            return;
        }
        PsiDocumentManager docManager = PsiDocumentManager.getInstance(project);
        boolean commitPhysical = file.isPhysical() && !IntentionPreviewUtils.isPreviewElement(file);
        if (commitPhysical) {
            docManager.doPostponedOperationsAndUnblockDocument(document);
        }
        document.replaceString(op.range().getStartOffset(), op.range().getEndOffset(), op.replacement());
        if (commitPhysical) {
            docManager.commitDocument(document);
        }
    }

    /**
     * Resolves an expand-to-multiple-lines operation for the innermost eligible non-empty single-line
     * container enclosing {@code caretOffset}.
     *
     * @param file        target STVN file
     * @param caretOffset 0-based editor caret offset
     * @return {@link LayoutOperation} if eligible, or {@code null}
     */
    public static @Nullable LayoutOperation findExpandOperation(PsiFile file, int caretOffset) {
        PsiElement leaf = findCaretLeaf(file, caretOffset);
        if (leaf == null) {
            return null;
        }
        CharSequence chars = file.getViewProvider().getContents();
        for (PsiElement cur = leaf; cur != null && !isDeclarationOrStructuralBoundary(cur); cur = cur.getParent()) {
            PsiElement candidate = normalizeEnumCandidate(cur);
            if (!isExpandableContainerKind(candidate) || !isCaretWithinContainerBounds(candidate, caretOffset)) {
                continue;
            }
            if (PsiTreeUtil.hasErrorElements(candidate)) {
                return null;
            }
            ASTNode open = findOpenDelim(candidate);
            ASTNode close = findCloseDelim(candidate);
            if (open == null || close == null) {
                return null;
            }
            if (!isSingleLineSpan(chars, open, close)) {
                return null;
            }
            if (isEmptyContainer(candidate)) {
                return null;
            }
            String baseIndent = lineIndentOfOffset(chars, candidate.getTextRange().getStartOffset());
            String expanded = renderExpandedContainer(candidate, chars, baseIndent);
            if (expanded == null) {
                return null;
            }
            TextRange targetRange = replacementRangeForContainer(candidate);
            return new LayoutOperation(
                targetRange,
                expanded,
                computeCaretProximityPriority(file, caretOffset, candidate, open, close)
            );
        }
        return null;
    }

    /**
     * Resolves a collapse-to-single-line operation for the innermost eligible multi-line container
     * enclosing {@code caretOffset}, removing interior {@code //} comments and converting enclosed
     * Rule {@code STR-04} fenced strings into canonically escaped simple strings.
     *
     * @param file        target STVN file
     * @param caretOffset 0-based editor caret offset
     * @return {@link LayoutOperation} if eligible, or {@code null}
     */
    public static @Nullable LayoutOperation findCollapseOperation(PsiFile file, int caretOffset) {
        PsiElement leaf = findCaretLeaf(file, caretOffset);
        if (leaf == null) {
            return null;
        }
        CharSequence chars = file.getViewProvider().getContents();
        boolean escapeNonAscii = resolveEscapeNonAscii(file);
        for (PsiElement cur = leaf; cur != null && !isDeclarationOrStructuralBoundary(cur); cur = cur.getParent()) {
            PsiElement candidate = normalizeEnumCandidate(cur);
            if (!isExpandableContainerKind(candidate) || !isCaretWithinContainerBounds(candidate, caretOffset)) {
                continue;
            }
            ASTNode open = findOpenDelim(candidate);
            ASTNode close = findCloseDelim(candidate);
            if (open == null || close == null) {
                return null;
            }
            if (isSingleLineSpan(chars, open, close)) {
                continue;
            }
            PsiElement ownerElement = (candidate instanceof EnumDef enumDef && enumDef.getParent() instanceof SumType sumType)
                ? sumType
                : candidate;
            if (PsiTreeUtil.hasErrorElements(ownerElement)) {
                return null;
            }
            TextRange targetRange = replacementRangeForContainer(candidate);
            CollapseMetrics metrics = analyzeCollapseWindow(
                ownerElement.getNode(),
                targetRange.getStartOffset(),
                targetRange.getEndOffset()
            );
            if (metrics == null) {
                return null;
            }
            String collapsed = renderCollapsedContainer(candidate, escapeNonAscii);
            if (collapsed == null) {
                return null;
            }
            PriorityAction.Priority priority = computeCaretProximityPriority(file, caretOffset, candidate, open, close);
            if (candidate instanceof UseAliasBlock aliasBlock) {
                LayoutOperation normalizedAliasOp = normalizeLayout1UseAliasCollapse(
                    aliasBlock,
                    open,
                    close,
                    chars,
                    collapsed,
                    priority,
                    metrics
                );
                if (normalizedAliasOp != null) {
                    return normalizedAliasOp;
                }
            }
            return new LayoutOperation(
                targetRange,
                withAdjacentCommentSpace(collapsed, chars, targetRange.getEndOffset()),
                priority,
                metrics.removedComments(),
                metrics.convertedFencedStrings()
            );
        }
        return null;
    }

    private static @Nullable LayoutOperation normalizeLayout1UseAliasCollapse(
            UseAliasBlock aliasBlock,
            ASTNode aliasOpen,
            ASTNode aliasClose,
            CharSequence chars,
            String collapsedAliasBlock,
            PriorityAction.Priority priority,
            CollapseMetrics metrics
    ) {
        if (!(aliasBlock.getParent() instanceof UseElement useElem)
                || !(useElem.getParent() instanceof UseStmt useStmt)
                || PsiTreeUtil.hasErrorElements(useStmt)
                || useStmt.getUseElementList().size() != 1) {
            return null;
        }
        ASTNode stmtLbrack = useStmt.getNode().findChildByType(StvnTypes.LBRACK);
        ASTNode stmtRbrack = findLastDirectAstChild(useStmt.getNode(), StvnTypes.RBRACK);
        if (stmtLbrack == null || stmtRbrack == null) {
            return null;
        }
        if (lineOf(chars, stmtLbrack.getStartOffset()) != lineOf(chars, useElem.getTextRange().getStartOffset())
                || lineOf(chars, aliasClose.getStartOffset()) >= lineOf(chars, stmtRbrack.getStartOffset())) {
            return null;
        }
        boolean cleanBeforeAlias = lineOf(chars, stmtLbrack.getStartOffset()) == lineOf(chars, aliasOpen.getStartOffset())
            && !hasCommentsInWindow(
                useStmt.getNode(),
                stmtLbrack.getTextRange().getEndOffset(),
                aliasOpen.getStartOffset()
            );
        if (!cleanBeforeAlias) {
            return null;
        }
        int closeEnd = aliasClose.getTextRange().getEndOffset();
        if (isWhitespaceOnly(chars, closeEnd, stmtRbrack.getStartOffset())) {
            TextRange mergedRange = new TextRange(
                aliasBlock.getTextRange().getStartOffset(),
                stmtRbrack.getTextRange().getEndOffset()
            );
            String inlineStmtTail = collapsedAliasBlock + " " + StvnVocabulary.DELIM_CLOSE_BRACKET;
            return new LayoutOperation(
                mergedRange,
                withAdjacentCommentSpace(inlineStmtTail, chars, mergedRange.getEndOffset()),
                priority,
                metrics.removedComments(),
                metrics.convertedFencedStrings()
            );
        }
        String elemIndent = lineIndentOfOffset(chars, useStmt.getTextRange().getStartOffset()) + INDENT_STEP;
        String prefixBeforeAlias = chars.subSequence(
            useElem.getTextRange().getStartOffset(),
            aliasBlock.getTextRange().getStartOffset()
        ).toString();
        TextRange layout2Range = new TextRange(
            stmtLbrack.getTextRange().getEndOffset(),
            aliasBlock.getTextRange().getEndOffset()
        );
        String layout2Replacement = "\n" + elemIndent + prefixBeforeAlias + collapsedAliasBlock;
        return new LayoutOperation(
            layout2Range,
            withAdjacentCommentSpace(layout2Replacement, chars, layout2Range.getEndOffset()),
            priority,
            metrics.removedComments(),
            metrics.convertedFencedStrings()
        );
    }

    /**
     * Expands the single-line {@code [key value]} map entry enclosing {@code caretOffset} into
     * canonical 4-slot multi-line symmetry ({@code [\n  key\n  value\n]}).
     * <p>
     * When the enclosing {@link MapLiteral} is itself single-line, expands the outer {@link MapLiteral}
     * onto multiple lines while expanding only the targeted entry into 4-slot symmetry and keeping
     * sibling entries as canonical single-line {@code [k v]} rows.
     * </p>
     *
     * @param file        target STVN file
     * @param caretOffset 0-based editor caret offset
     * @return {@link LayoutOperation} if eligible, or {@code null}
     */
    public static @Nullable LayoutOperation findExpandMapEntryOperation(PsiFile file, int caretOffset) {
        PsiElement leaf = findCaretLeaf(file, caretOffset);
        if (leaf == null) {
            return null;
        }
        CharSequence chars = file.getViewProvider().getContents();
        MapLiteral mapLit = findInnermostBoundedMapLiteral(leaf, caretOffset);
        if (mapLit == null) {
            return null;
        }
        ASTNode mapOpen = findOpenDelim(mapLit);
        ASTNode mapClose = findCloseDelim(mapLit);
        if (mapOpen == null || mapClose == null) {
            return null;
        }
        MapEntrySlice targetSlice = findEnclosingMapEntrySlice(mapLit, caretOffset);
        if (targetSlice == null
                || !isSingleLineSpan(chars, targetSlice.lbrack(), targetSlice.rbrack())
                || PsiTreeUtil.hasErrorElements(targetSlice.keyElement())
                || PsiTreeUtil.hasErrorElements(targetSlice.entryValue())
                || !isRangeCommentAndFenceFree(mapLit.getNode(), targetSlice.lbrack(), targetSlice.rbrack())) {
            return null;
        }
        PriorityAction.Priority priority = computeSingleMapEntryPriority(file, caretOffset, targetSlice);
        if (isSingleLineSpan(chars, mapOpen, mapClose)) {
            if (PsiTreeUtil.hasErrorElements(mapLit)
                    || hasInvalidMapEntries(mapLit)
                    || !isRangeCommentAndFenceFree(mapLit.getNode(), mapOpen, mapClose)) {
                return null;
            }
            List<MapEntrySlice> slices = listMapEntrySlices(mapLit);
            String baseIndent = lineIndentOfOffset(chars, mapLit.getTextRange().getStartOffset());
            String childIndent = baseIndent + INDENT_STEP;
            StringBuilder sb = new StringBuilder(StvnVocabulary.DELIM_OPEN_BRACE);
            for (MapEntrySlice slice : slices) {
                sb.append('\n').append(childIndent);
                if (slice.lbrack() == targetSlice.lbrack()) {
                    sb.append(renderExpandedMapEntrySlice(slice, childIndent));
                } else {
                    sb.append(renderCollapsedMapEntry(slice, false));
                }
            }
            sb.append('\n').append(baseIndent).append(StvnVocabulary.DELIM_CLOSE_BRACE);
            return new LayoutOperation(mapLit.getTextRange(), sb.toString(), priority);
        }

        boolean precededOnLine = hasNonWhitespaceBeforeOnSameLine(chars, targetSlice.lbrack().getStartOffset());
        boolean followedOnLine = hasNonWhitespaceAfterOnSameLine(
            chars,
            targetSlice.rbrack().getTextRange().getEndOffset(),
            mapClose.getStartOffset()
        );
        if (!precededOnLine && !followedOnLine) {
            String sliceIndent = lineIndentOfOffset(chars, targetSlice.lbrack().getStartOffset());
            return new LayoutOperation(
                targetSlice.textRange(),
                renderExpandedMapEntrySlice(targetSlice, sliceIndent),
                priority
            );
        }
        String entryIndent = lineIndentOfOffset(chars, mapLit.getTextRange().getStartOffset()) + INDENT_STEP;
        int replaceStart = precededOnLine
            ? retreatHorizontalSpaces(chars, targetSlice.lbrack().getStartOffset())
            : targetSlice.lbrack().getStartOffset();
        int replaceEnd = followedOnLine
            ? advanceHorizontalSpaces(chars, targetSlice.rbrack().getTextRange().getEndOffset())
            : targetSlice.rbrack().getTextRange().getEndOffset();
        String expandedSlice = (precededOnLine ? "\n" + entryIndent : "")
            + renderExpandedMapEntrySlice(targetSlice, entryIndent)
            + (followedOnLine ? "\n" + entryIndent : "");
        return new LayoutOperation(new TextRange(replaceStart, replaceEnd), expandedSlice, priority);
    }

    /**
     * Collapses the multi-line {@code [key value]} map entry enclosing {@code caretOffset}
     * onto a single canonical line ({@code [key value]}), removing interior {@code //} comments
     * inside the entry brackets and converting enclosed fenced strings.
     *
     * @param file        target STVN file
     * @param caretOffset 0-based editor caret offset
     * @return {@link LayoutOperation} if eligible, or {@code null}
     */
    public static @Nullable LayoutOperation findCollapseMapEntryOperation(PsiFile file, int caretOffset) {
        PsiElement leaf = findCaretLeaf(file, caretOffset);
        if (leaf == null) {
            return null;
        }
        CharSequence chars = file.getViewProvider().getContents();
        MapLiteral mapLit = findInnermostBoundedMapLiteral(leaf, caretOffset);
        if (mapLit == null) {
            return null;
        }
        MapEntrySlice slice = findEnclosingMapEntrySlice(mapLit, caretOffset);
        if (slice == null
                || isSingleLineSpan(chars, slice.lbrack(), slice.rbrack())
                || PsiTreeUtil.hasErrorElements(slice.keyElement())
                || PsiTreeUtil.hasErrorElements(slice.entryValue())) {
            return null;
        }
        CollapseMetrics metrics = analyzeCollapseWindow(
            mapLit.getNode(),
            slice.lbrack().getTextRange().getEndOffset(),
            slice.rbrack().getStartOffset()
        );
        if (metrics == null) {
            return null;
        }
        boolean escapeNonAscii = resolveEscapeNonAscii(file);
        TextRange sliceRange = slice.textRange();
        String collapsed = withAdjacentCommentSpace(
            renderCollapsedMapEntry(slice, escapeNonAscii),
            chars,
            sliceRange.getEndOffset()
        );
        return new LayoutOperation(
            sliceRange,
            collapsed,
            computeSingleMapEntryPriority(file, caretOffset, slice),
            metrics.removedComments(),
            metrics.convertedFencedStrings()
        );
    }

    /**
     * Expands every single-line {@code [key value]} entry inside the innermost eligible {@link MapLiteral}
     * enclosing {@code caretOffset} into canonical 4-slot multi-line symmetry, preserving all comments
     * and already-multi-line entries.
     *
     * @param file        target STVN file
     * @param caretOffset 0-based editor caret offset
     * @return {@link LayoutOperation} if eligible, or {@code null}
     */
    public static @Nullable LayoutOperation findExpandAllMapEntriesOperation(PsiFile file, int caretOffset) {
        PsiElement leaf = findCaretLeaf(file, caretOffset);
        if (leaf == null) {
            return null;
        }
        CharSequence chars = file.getViewProvider().getContents();
        for (PsiElement cur = leaf; cur != null && !isDeclarationOrStructuralBoundary(cur); cur = cur.getParent()) {
            if (!(cur instanceof MapLiteral mapLit) || !isCaretWithinContainerBounds(mapLit, caretOffset)) {
                continue;
            }
            if (PsiTreeUtil.hasErrorElements(mapLit) || hasInvalidMapEntries(mapLit)) {
                return null;
            }
            ASTNode open = findOpenDelim(mapLit);
            ASTNode close = findCloseDelim(mapLit);
            if (open == null || close == null) {
                return null;
            }
            List<MapEntrySlice> slices = listMapEntrySlices(mapLit);
            if (slices.isEmpty()) {
                continue;
            }
            boolean hasExpandableSingleLineSlice = slices.stream()
                .anyMatch(s -> isSingleLineSpan(chars, s.lbrack(), s.rbrack())
                    && isRangeCommentAndFenceFree(mapLit.getNode(), s.lbrack(), s.rbrack()));
            if (!hasExpandableSingleLineSlice) {
                continue;
            }
            PriorityAction.Priority priority = computeWholeMapEntriesPriority(file, caretOffset, mapLit, open, close);
            String baseIndent = lineIndentOfOffset(chars, mapLit.getTextRange().getStartOffset());
            String childIndent = baseIndent + INDENT_STEP;

            if (isSingleLineSpan(chars, open, close)) {
                if (!isRangeCommentAndFenceFree(mapLit.getNode(), open, close)) {
                    return null;
                }
                StringBuilder sb = new StringBuilder(StvnVocabulary.DELIM_OPEN_BRACE);
                for (MapEntrySlice slice : slices) {
                    sb.append('\n').append(childIndent).append(renderExpandedMapEntrySlice(slice, childIndent));
                }
                sb.append('\n').append(baseIndent).append(StvnVocabulary.DELIM_CLOSE_BRACE);
                return new LayoutOperation(mapLit.getTextRange(), sb.toString(), priority);
            }

            StringBuilder rebuilt = new StringBuilder(mapLit.getText());
            int mapStart = mapLit.getTextRange().getStartOffset();
            for (int i = slices.size() - 1; i >= 0; i--) {
                MapEntrySlice slice = slices.get(i);
                if (!isSingleLineSpan(chars, slice.lbrack(), slice.rbrack())
                        || !isRangeCommentAndFenceFree(mapLit.getNode(), slice.lbrack(), slice.rbrack())) {
                    continue;
                }
                boolean splitBefore = hasNonWhitespaceBeforeOnSameLine(chars, slice.lbrack().getStartOffset());
                String sliceIndent = splitBefore
                    ? childIndent
                    : lineIndentOfOffset(chars, slice.lbrack().getStartOffset());
                String replacement = (splitBefore ? "\n" + sliceIndent : "")
                    + renderExpandedMapEntrySlice(slice, sliceIndent);
                int absStart = splitBefore
                    ? retreatHorizontalSpaces(chars, slice.textRange().getStartOffset())
                    : slice.textRange().getStartOffset();
                int relStart = absStart - mapStart;
                int relEnd = slice.textRange().getEndOffset() - mapStart;
                rebuilt.replace(relStart, relEnd, replacement);
            }
            return new LayoutOperation(mapLit.getTextRange(), rebuilt.toString(), priority);
        }
        return null;
    }

    /**
     * Collapses every multi-line {@code [key value]} entry inside the innermost eligible multi-line
     * {@link MapLiteral} enclosing {@code caretOffset} onto single lines while preserving outer
     * multi-line {@code { ... }} structure, standalone {@code //} comments between entries, and
     * trailing {@code //} comments after closing delimiters.
     *
     * @param file        target STVN file
     * @param caretOffset 0-based editor caret offset
     * @return {@link LayoutOperation} if eligible, or {@code null}
     */
    public static @Nullable LayoutOperation findCollapseAllMapEntriesOperation(PsiFile file, int caretOffset) {
        PsiElement leaf = findCaretLeaf(file, caretOffset);
        if (leaf == null) {
            return null;
        }
        CharSequence chars = file.getViewProvider().getContents();
        boolean escapeNonAscii = resolveEscapeNonAscii(file);
        for (PsiElement cur = leaf; cur != null && !isDeclarationOrStructuralBoundary(cur); cur = cur.getParent()) {
            if (!(cur instanceof MapLiteral mapLit) || !isCaretWithinContainerBounds(mapLit, caretOffset)) {
                continue;
            }
            if (PsiTreeUtil.hasErrorElements(mapLit) || hasInvalidMapEntries(mapLit)) {
                return null;
            }
            ASTNode open = findOpenDelim(mapLit);
            ASTNode close = findCloseDelim(mapLit);
            if (open == null || close == null || isSingleLineSpan(chars, open, close)) {
                continue;
            }
            CollapseMetrics allEntriesMetrics = analyzeAllMultiLineMapEntries(mapLit, chars);
            if (allEntriesMetrics == null) {
                continue;
            }
            List<MapEntrySlice> slices = listMapEntrySlices(mapLit);
            StringBuilder rebuilt = new StringBuilder(mapLit.getText());
            int mapStart = mapLit.getTextRange().getStartOffset();
            for (int i = slices.size() - 1; i >= 0; i--) {
                MapEntrySlice slice = slices.get(i);
                if (isSingleLineSpan(chars, slice.lbrack(), slice.rbrack())) {
                    continue;
                }
                TextRange sliceRange = slice.textRange();
                int relStart = sliceRange.getStartOffset() - mapStart;
                int relEnd = sliceRange.getEndOffset() - mapStart;
                String renderedSlice = withAdjacentCommentSpace(
                    renderCollapsedMapEntry(slice, escapeNonAscii),
                    chars,
                    sliceRange.getEndOffset()
                );
                rebuilt.replace(relStart, relEnd, renderedSlice);
            }
            PriorityAction.Priority priority = computeWholeMapEntriesPriority(file, caretOffset, mapLit, open, close);
            return new LayoutOperation(
                mapLit.getTextRange(),
                rebuilt.toString(),
                priority,
                allEntriesMetrics.removedComments(),
                allEntriesMetrics.convertedFencedStrings()
            );
        }
        return null;
    }

    private static boolean areAllMapEntriesCollapsible(MapLiteral mapLit, CharSequence chars) {
        return analyzeAllMultiLineMapEntries(mapLit, chars) != null;
    }

    private static @Nullable CollapseMetrics analyzeAllMultiLineMapEntries(MapLiteral mapLit, CharSequence chars) {
        if (hasInvalidMapEntries(mapLit)) {
            return null;
        }
        List<MapEntrySlice> slices = listMapEntrySlices(mapLit);
        if (slices.isEmpty()) {
            return null;
        }
        boolean hasMultiLine = false;
        int totalRemovedComments = 0;
        int totalConvertedFenced = 0;
        for (MapEntrySlice slice : slices) {
            if (!isSingleLineSpan(chars, slice.lbrack(), slice.rbrack())) {
                hasMultiLine = true;
                if (PsiTreeUtil.hasErrorElements(slice.keyElement())
                        || PsiTreeUtil.hasErrorElements(slice.entryValue())) {
                    return null;
                }
                CollapseMetrics sliceMetrics = analyzeCollapseWindow(
                    mapLit.getNode(),
                    slice.lbrack().getTextRange().getEndOffset(),
                    slice.rbrack().getStartOffset()
                );
                if (sliceMetrics == null) {
                    return null;
                }
                totalRemovedComments += sliceMetrics.removedComments();
                totalConvertedFenced += sliceMetrics.convertedFencedStrings();
            }
        }
        return hasMultiLine ? new CollapseMetrics(totalRemovedComments, totalConvertedFenced) : null;
    }

    /**
     * Resolves a collapse-child-elements operation on the innermost eligible multi-line parent container
     * enclosing {@code caretOffset} that owns at least one collapsible multi-line direct child.
     *
     * @param file        target STVN file
     * @param caretOffset 0-based editor caret offset
     * @return {@link LayoutOperation} if eligible, or {@code null}
     */
    public static @Nullable LayoutOperation findCollapseChildrenOperation(PsiFile file, int caretOffset) {
        PsiElement leaf = findCaretLeaf(file, caretOffset);
        if (leaf == null) {
            return null;
        }
        CharSequence chars = file.getViewProvider().getContents();
        boolean escapeNonAscii = resolveEscapeNonAscii(file);
        for (PsiElement cur = leaf; cur != null && !isDeclarationOrStructuralBoundary(cur); cur = cur.getParent()) {
            if (!isParentEligibleForChildCollapse(cur) || !isCaretWithinContainerBounds(cur, caretOffset)) {
                continue;
            }
            ASTNode open = findOpenDelim(cur);
            ASTNode close = findCloseDelim(cur);
            if (open == null || close == null || isSingleLineSpan(chars, open, close)) {
                continue;
            }
            if (cur instanceof MapLiteral mapLit && areAllMapEntriesCollapsible(mapLit, chars)) {
                // Deconflict with StvnCollapseAllMapEntriesIntention when every map entry is collapsible
                continue;
            }
            List<LayoutOperation> childOps = collectCollapsibleDirectChildOps(cur, chars, escapeNonAscii);
            if (childOps.isEmpty()) {
                continue;
            }
            TextRange parentRange = cur.getTextRange();
            StringBuilder rebuilt = new StringBuilder(cur.getText());
            childOps.sort(Comparator.comparingInt((LayoutOperation op) -> op.range().getStartOffset()).reversed());
            int baseStart = parentRange.getStartOffset();
            int totalRemovedComments = 0;
            int totalConvertedFenced = 0;
            for (LayoutOperation childOp : childOps) {
                int relStart = childOp.range().getStartOffset() - baseStart;
                int relEnd = childOp.range().getEndOffset() - baseStart;
                rebuilt.replace(relStart, relEnd, childOp.replacement());
                totalRemovedComments += childOp.removedCommentCount();
                totalConvertedFenced += childOp.convertedFencedStringCount();
            }
            return new LayoutOperation(
                parentRange,
                rebuilt.toString(),
                computeCaretProximityPriority(file, caretOffset, cur, open, close),
                totalRemovedComments,
                totalConvertedFenced
            );
        }
        return null;
    }

    private static PriorityAction.Priority computeSingleMapEntryPriority(
            PsiFile file,
            int caretOffset,
            MapEntrySlice slice
    ) {
        if (isCaretInsideOrImmediatelyAfterStringLeaf(file, caretOffset)) {
            return PriorityAction.Priority.LOW;
        }
        int len = file.getTextLength();
        int clamped = Math.max(0, Math.min(caretOffset, len));
        PsiElement at = clamped < len ? file.findElementAt(clamped) : null;
        PsiElement prev = clamped > 0 ? file.findElementAt(clamped - 1) : null;
        if (at != null && at.getNode() != null) {
            ASTNode atNode = at.getNode();
            if (atNode == slice.lbrack() || atNode == slice.rbrack()) {
                return PriorityAction.Priority.HIGH;
            }
            if (atNode.getElementType() == TokenType.WHITE_SPACE
                    && (at.getParent() instanceof MapLiteral || at.getParent() instanceof MapEntry)) {
                return PriorityAction.Priority.HIGH;
            }
        }
        if (prev != null && prev.getNode() == slice.rbrack()) {
            return PriorityAction.Priority.HIGH;
        }
        return PriorityAction.Priority.LOW;
    }

    private static PriorityAction.Priority computeWholeMapEntriesPriority(
            PsiFile file,
            int caretOffset,
            MapLiteral mapLit,
            ASTNode openBrace,
            ASTNode closeBrace
    ) {
        if (isCaretInsideOrImmediatelyAfterStringLeaf(file, caretOffset)) {
            return PriorityAction.Priority.LOW;
        }
        MapEntrySlice enclosingSlice = findEnclosingMapEntrySlice(mapLit, caretOffset);
        int len = file.getTextLength();
        int clamped = Math.max(0, Math.min(caretOffset, len));
        PsiElement at = clamped < len ? file.findElementAt(clamped) : null;
        PsiElement prev = clamped > 0 ? file.findElementAt(clamped - 1) : null;
        if (enclosingSlice != null) {
            if (at != null && at.getNode() != null) {
                ASTNode atNode = at.getNode();
                if (atNode == enclosingSlice.lbrack()
                        || atNode == enclosingSlice.rbrack()
                        || (atNode.getElementType() == TokenType.WHITE_SPACE
                            && (at.getParent() == mapLit || at.getParent() instanceof MapEntry))) {
                    return PriorityAction.Priority.NORMAL;
                }
            }
            if (prev != null && prev.getNode() == enclosingSlice.rbrack()) {
                return PriorityAction.Priority.NORMAL;
            }
            return PriorityAction.Priority.LOW;
        }
        if (at != null && at.getNode() != null) {
            ASTNode atNode = at.getNode();
            if (atNode == openBrace || atNode == closeBrace
                    || (atNode.getElementType() == TokenType.WHITE_SPACE && at.getParent() == mapLit)) {
                return PriorityAction.Priority.HIGH;
            }
        }
        if (prev != null && prev.getNode() == closeBrace) {
            return PriorityAction.Priority.HIGH;
        }
        return PriorityAction.Priority.NORMAL;
    }

    private static boolean isCaretInsideOrImmediatelyAfterStringLeaf(PsiFile file, int caretOffset) {
        int len = file.getTextLength();
        int clamped = Math.max(0, Math.min(caretOffset, len));
        PsiElement at = clamped < len ? file.findElementAt(clamped) : null;
        if (at != null && at.getNode() != null) {
            IElementType atType = at.getNode().getElementType();
            if (atType == StvnTypes.LITERAL_STRING_SIMPLE || atType == StvnTypes.LITERAL_STRING_FENCED) {
                return true;
            }
            if (atType == TokenType.WHITE_SPACE && clamped > 0) {
                PsiElement prev = file.findElementAt(clamped - 1);
                if (prev != null && prev.getNode() != null) {
                    IElementType prevType = prev.getNode().getElementType();
                    if (prevType == StvnTypes.LITERAL_STRING_SIMPLE || prevType == StvnTypes.LITERAL_STRING_FENCED) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    static PriorityAction.Priority computeCaretProximityPriority(
            PsiFile file,
            int caretOffset,
            PsiElement targetContainer,
            ASTNode openDelim,
            ASTNode closeDelim
    ) {
        if (targetContainer instanceof MapLiteral mapLit) {
            return computeWholeMapEntriesPriority(file, caretOffset, mapLit, openDelim, closeDelim);
        }
        int len = file.getTextLength();
        int clamped = Math.max(0, Math.min(caretOffset, len));
        PsiElement at = clamped < len ? file.findElementAt(clamped) : null;
        PsiElement prev = clamped > 0 ? file.findElementAt(clamped - 1) : null;

        if (at != null && at.getNode() != null) {
            ASTNode atNode = at.getNode();
            IElementType atType = atNode.getElementType();
            if (atNode == openDelim || atNode == closeDelim) {
                return PriorityAction.Priority.NORMAL;
            }
            if (atType == TokenType.WHITE_SPACE) {
                if (prev != null && prev.getNode() != null) {
                    IElementType prevType = prev.getNode().getElementType();
                    if (prevType == StvnTypes.LITERAL_STRING_SIMPLE
                            || prevType == StvnTypes.LITERAL_STRING_FENCED) {
                        return PriorityAction.Priority.LOW;
                    }
                    if (prev.getNode() == openDelim || prev.getNode() == closeDelim) {
                        return PriorityAction.Priority.NORMAL;
                    }
                }
                return at.getParent() == targetContainer
                    ? PriorityAction.Priority.NORMAL
                    : PriorityAction.Priority.LOW;
            }
            if (prev != null && prev.getNode() == closeDelim) {
                return PriorityAction.Priority.NORMAL;
            }
            return PriorityAction.Priority.LOW;
        }
        if (prev != null && prev.getNode() == closeDelim) {
            return PriorityAction.Priority.NORMAL;
        }
        return PriorityAction.Priority.LOW;
    }

    private static List<LayoutOperation> collectCollapsibleDirectChildOps(
            PsiElement parent,
            CharSequence chars,
            boolean escapeNonAscii
    ) {
        List<LayoutOperation> ops = new ArrayList<>();
        if (parent instanceof TupleLiteral tup) {
            for (Value childVal : tup.getValueList()) {
                addValueChildCollapseOp(childVal, chars, escapeNonAscii, ops);
            }
        } else if (parent instanceof ListLiteral list) {
            for (Value childVal : list.getValueList()) {
                addValueChildCollapseOp(childVal, chars, escapeNonAscii, ops);
            }
        } else if (parent instanceof MapLiteral map) {
            for (MapEntrySlice slice : listMapEntrySlices(map)) {
                if (!isSingleLineSpan(chars, slice.lbrack(), slice.rbrack())
                        && !PsiTreeUtil.hasErrorElements(slice.keyElement())
                        && !PsiTreeUtil.hasErrorElements(slice.entryValue())) {
                    CollapseMetrics m = analyzeCollapseWindow(
                        map.getNode(),
                        slice.lbrack().getTextRange().getEndOffset(),
                        slice.rbrack().getStartOffset()
                    );
                    if (m != null) {
                        TextRange sliceRange = slice.textRange();
                        String rendered = withAdjacentCommentSpace(
                            renderCollapsedMapEntry(slice, escapeNonAscii),
                            chars,
                            sliceRange.getEndOffset()
                        );
                        ops.add(new LayoutOperation(
                            sliceRange,
                            rendered,
                            PriorityAction.Priority.NORMAL,
                            m.removedComments(),
                            m.convertedFencedStrings()
                        ));
                    }
                }
            }
        } else if (parent instanceof ProductType prod) {
            for (SchemaType childSchema : prod.getSchemaTypeList()) {
                addSchemaTypeChildCollapseOp(childSchema, chars, escapeNonAscii, ops);
            }
        } else if (parent instanceof SumType sum && sum.getEnumDef() == null) {
            for (SchemaType childSchema : sum.getSchemaTypeList()) {
                addSchemaTypeChildCollapseOp(childSchema, chars, escapeNonAscii, ops);
            }
        } else if (parent instanceof CollectionType coll) {
            for (SchemaType childSchema : coll.getSchemaTypeList()) {
                addSchemaTypeChildCollapseOp(childSchema, chars, escapeNonAscii, ops);
            }
        }
        return ops;
    }

    private static void addValueChildCollapseOp(
            Value val,
            CharSequence chars,
            boolean escapeNonAscii,
            List<LayoutOperation> ops
    ) {
        TextRange r = val.getTextRange();
        if (lineOf(chars, r.getStartOffset()) >= lineOf(chars, Math.max(0, r.getEndOffset() - 1))) {
            return;
        }
        if (PsiTreeUtil.hasErrorElements(val)) {
            return;
        }
        CollapseMetrics m = analyzeCollapseWindow(val.getNode(), r.getStartOffset(), r.getEndOffset());
        if (m == null) {
            return;
        }
        ops.add(new LayoutOperation(
            r,
            withAdjacentCommentSpace(renderCollapsedValue(val, escapeNonAscii), chars, r.getEndOffset()),
            PriorityAction.Priority.NORMAL,
            m.removedComments(),
            m.convertedFencedStrings()
        ));
    }

    private static void addSchemaTypeChildCollapseOp(
            SchemaType schema,
            CharSequence chars,
            boolean escapeNonAscii,
            List<LayoutOperation> ops
    ) {
        TextRange r = schema.getTextRange();
        if (lineOf(chars, r.getStartOffset()) >= lineOf(chars, Math.max(0, r.getEndOffset() - 1))) {
            return;
        }
        if (PsiTreeUtil.hasErrorElements(schema)) {
            return;
        }
        CollapseMetrics m = analyzeCollapseWindow(schema.getNode(), r.getStartOffset(), r.getEndOffset());
        if (m == null) {
            return;
        }
        ops.add(new LayoutOperation(
            r,
            withAdjacentCommentSpace(renderCollapsedSchemaType(schema, escapeNonAscii), chars, r.getEndOffset()),
            PriorityAction.Priority.NORMAL,
            m.removedComments(),
            m.convertedFencedStrings()
        ));
    }

    private static @Nullable String renderExpandedContainer(PsiElement container, CharSequence chars, String baseIndent) {
        String childIndent = baseIndent + INDENT_STEP;
        if (container instanceof ProductType prod) {
            return renderExpandedSchemaParen(StvnVocabulary.TYPE_TUPLE, prod.getSchemaTypeList(), baseIndent, childIndent);
        }
        if (container instanceof CollectionType coll) {
            String head = resolveCollectionHead(coll);
            return head == null ? null : renderExpandedSchemaParen(head, coll.getSchemaTypeList(), baseIndent, childIndent);
        }
        if (container instanceof SumType sum) {
            String head = resolveParenSumHead(sum);
            return head == null ? null : renderExpandedSchemaParen(head, sum.getSchemaTypeList(), baseIndent, childIndent);
        }
        if (container instanceof EnumDef enumDef) {
            List<ValueKeyword> variants = enumDef.getValueKeywordList();
            if (variants.isEmpty()) {
                return null;
            }
            StringBuilder sb = new StringBuilder(StvnVocabulary.TYPE_ENUM)
                .append(StvnVocabulary.DELIM_OPEN_BRACKET);
            for (ValueKeyword vk : variants) {
                sb.append('\n').append(childIndent).append(vk.getText().trim());
            }
            sb.append('\n').append(baseIndent).append(StvnVocabulary.DELIM_CLOSE_BRACKET);
            return sb.toString();
        }
        if (container instanceof MetadataMap metaMap) {
            List<MetadataEntry> entries = metaMap.getMetadataEntryList();
            if (entries.isEmpty()) {
                return null;
            }
            StringBuilder sb = new StringBuilder(StvnVocabulary.DELIM_OPEN_BRACE);
            for (MetadataEntry entry : entries) {
                sb.append('\n').append(childIndent).append(renderCollapsedMetadataEntry(entry, false));
            }
            sb.append('\n').append(baseIndent).append(StvnVocabulary.DELIM_CLOSE_BRACE);
            return sb.toString();
        }
        if (container instanceof UseAliasBlock aliasBlock) {
            List<UseMapAlias> aliases = aliasBlock.getUseMapAliasList();
            if (aliases.isEmpty()) {
                return null;
            }
            StringBuilder sb = new StringBuilder(StvnVocabulary.DELIM_OPEN_BRACE);
            for (UseMapAlias alias : aliases) {
                sb.append('\n').append(childIndent).append(renderCollapsedUseMapAlias(alias));
            }
            sb.append('\n').append(baseIndent).append(StvnVocabulary.DELIM_CLOSE_BRACE);
            return sb.toString();
        }
        if (container instanceof TupleLiteral tup) {
            return renderExpandedValueList(
                StvnVocabulary.DELIM_OPEN_PAREN,
                StvnVocabulary.DELIM_CLOSE_PAREN,
                tup.getValueList(),
                baseIndent,
                childIndent
            );
        }
        if (container instanceof ListLiteral list) {
            return renderExpandedValueList(
                StvnVocabulary.DELIM_OPEN_BRACKET,
                StvnVocabulary.DELIM_CLOSE_BRACKET,
                list.getValueList(),
                baseIndent,
                childIndent
            );
        }
        if (container instanceof MapLiteral map) {
            if (hasInvalidMapEntries(map)) {
                return null;
            }
            List<MapEntrySlice> slices = listMapEntrySlices(map);
            if (slices.isEmpty()) {
                return null;
            }
            StringBuilder sb = new StringBuilder(StvnVocabulary.DELIM_OPEN_BRACE);
            for (MapEntrySlice slice : slices) {
                boolean sliceCollapsible = isRangeCommentAndFenceFree(map.getNode(), slice.lbrack(), slice.rbrack())
                    && isSingleLineSpan(chars, slice.keyElement().getNode(), slice.keyElement().getNode())
                    && isSingleLineSpan(chars, slice.entryValue().getNode(), slice.entryValue().getNode());
                sb.append('\n').append(childIndent);
                if (sliceCollapsible) {
                    sb.append(renderCollapsedMapEntry(slice, false));
                } else {
                    sb.append(renderExpandedMapEntrySlice(slice, childIndent));
                }
            }
            sb.append('\n').append(baseIndent).append(StvnVocabulary.DELIM_CLOSE_BRACE);
            return sb.toString();
        }
        return null;
    }

    private static @Nullable String renderExpandedSchemaParen(
            String head,
            List<SchemaType> args,
            String baseIndent,
            String childIndent
    ) {
        if (args.isEmpty()) {
            return null;
        }
        StringBuilder sb = new StringBuilder(head).append(StvnVocabulary.DELIM_OPEN_PAREN);
        for (SchemaType arg : args) {
            sb.append('\n').append(childIndent).append(renderCollapsedSchemaType(arg, false));
        }
        sb.append('\n').append(baseIndent).append(StvnVocabulary.DELIM_CLOSE_PAREN);
        return sb.toString();
    }

    private static @Nullable String renderExpandedValueList(
            String openDelim,
            String closeDelim,
            List<Value> values,
            String baseIndent,
            String childIndent
    ) {
        if (values.isEmpty()) {
            return null;
        }
        StringBuilder sb = new StringBuilder(openDelim);
        for (Value v : values) {
            sb.append('\n').append(childIndent).append(
                isSubtreeCommentAndFenceFree(v.getNode()) ? renderCollapsedValue(v, false) : v.getText().trim()
            );
        }
        sb.append('\n').append(baseIndent).append(closeDelim);
        return sb.toString();
    }

    private static @Nullable String renderCollapsedContainer(PsiElement container, boolean escapeNonAscii) {
        if (container instanceof ProductType prod) {
            return renderCollapsedSchemaParen(StvnVocabulary.TYPE_TUPLE, prod.getSchemaTypeList(), escapeNonAscii);
        }
        if (container instanceof CollectionType coll) {
            String head = resolveCollectionHead(coll);
            return head == null ? null : renderCollapsedSchemaParen(head, coll.getSchemaTypeList(), escapeNonAscii);
        }
        if (container instanceof SumType sum) {
            String head = resolveParenSumHead(sum);
            return head == null ? null : renderCollapsedSchemaParen(head, sum.getSchemaTypeList(), escapeNonAscii);
        }
        if (container instanceof EnumDef enumDef) {
            StringBuilder sb = new StringBuilder(StvnVocabulary.TYPE_ENUM)
                .append(StvnVocabulary.DELIM_OPEN_BRACKET);
            List<ValueKeyword> variants = enumDef.getValueKeywordList();
            for (int i = 0; i < variants.size(); i++) {
                if (i > 0) {
                    sb.append(' ');
                }
                sb.append(variants.get(i).getText().trim());
            }
            sb.append(StvnVocabulary.DELIM_CLOSE_BRACKET);
            return sb.toString();
        }
        if (container instanceof MetadataMap metaMap) {
            return renderCollapsedMetadataMap(metaMap, escapeNonAscii);
        }
        if (container instanceof UseAliasBlock aliasBlock) {
            return renderCollapsedUseAliasBlock(aliasBlock);
        }
        if (container instanceof TupleLiteral tup) {
            return renderCollapsedValueList(
                StvnVocabulary.DELIM_OPEN_PAREN,
                StvnVocabulary.DELIM_CLOSE_PAREN,
                tup.getValueList(),
                escapeNonAscii
            );
        }
        if (container instanceof ListLiteral list) {
            return renderCollapsedValueList(
                StvnVocabulary.DELIM_OPEN_BRACKET,
                StvnVocabulary.DELIM_CLOSE_BRACKET,
                list.getValueList(),
                escapeNonAscii
            );
        }
        if (container instanceof MapLiteral map) {
            if (hasInvalidMapEntries(map)) {
                return null;
            }
            List<MapEntrySlice> slices = listMapEntrySlices(map);
            StringBuilder sb = new StringBuilder(StvnVocabulary.DELIM_OPEN_BRACE);
            for (int i = 0; i < slices.size(); i++) {
                if (i > 0) {
                    sb.append(' ');
                }
                sb.append(renderCollapsedMapEntry(slices.get(i), escapeNonAscii));
            }
            sb.append(StvnVocabulary.DELIM_CLOSE_BRACE);
            return sb.toString();
        }
        return null;
    }

    private static String renderCollapsedSchemaType(SchemaType schema, boolean escapeNonAscii) {
        StringBuilder sb = new StringBuilder();
        if (schema.getMetadataMap() != null) {
            sb.append(renderCollapsedMetadataMap(schema.getMetadataMap(), escapeNonAscii)).append(' ');
        }
        if (schema.getTypeKeyword() != null) {
            sb.append(schema.getTypeKeyword().getText().trim());
        } else if (schema.getSchemaConstructor() != null) {
            SchemaConstructor ctor = schema.getSchemaConstructor();
            if (ctor.getAtomicType() != null) {
                sb.append(ctor.getAtomicType().getText().trim());
            } else if (ctor.getProductType() != null) {
                sb.append(renderCollapsedSchemaParen(
                    StvnVocabulary.TYPE_TUPLE,
                    ctor.getProductType().getSchemaTypeList(),
                    escapeNonAscii
                ));
            } else if (ctor.getCollectionType() != null) {
                String head = resolveCollectionHead(ctor.getCollectionType());
                sb.append(head != null
                    ? renderCollapsedSchemaParen(head, ctor.getCollectionType().getSchemaTypeList(), escapeNonAscii)
                    : ctor.getCollectionType().getText().trim());
            } else if (ctor.getSumType() != null) {
                SumType sum = ctor.getSumType();
                if (sum.getEnumDef() != null) {
                    String collapsedEnum = renderCollapsedContainer(sum.getEnumDef(), escapeNonAscii);
                    sb.append(collapsedEnum != null ? collapsedEnum : sum.getText().trim());
                } else {
                    String head = resolveParenSumHead(sum);
                    sb.append(head != null
                        ? renderCollapsedSchemaParen(head, sum.getSchemaTypeList(), escapeNonAscii)
                        : sum.getText().trim());
                }
            }
        }
        return sb.toString();
    }

    private static String renderCollapsedSchemaParen(String head, List<SchemaType> args, boolean escapeNonAscii) {
        StringBuilder sb = new StringBuilder(head).append(StvnVocabulary.DELIM_OPEN_PAREN);
        for (int i = 0; i < args.size(); i++) {
            if (i > 0) {
                sb.append(' ');
            }
            sb.append(renderCollapsedSchemaType(args.get(i), escapeNonAscii));
        }
        sb.append(StvnVocabulary.DELIM_CLOSE_PAREN);
        return sb.toString();
    }

    private static String renderCollapsedMetadataMap(MetadataMap metaMap, boolean escapeNonAscii) {
        List<MetadataEntry> entries = metaMap.getMetadataEntryList();
        if (entries.isEmpty()) {
            return StvnVocabulary.DELIM_OPEN_BRACE + StvnVocabulary.DELIM_CLOSE_BRACE;
        }
        StringBuilder sb = new StringBuilder(StvnVocabulary.DELIM_OPEN_BRACE);
        for (MetadataEntry entry : entries) {
            sb.append(' ').append(renderCollapsedMetadataEntry(entry, escapeNonAscii));
        }
        sb.append(' ').append(StvnVocabulary.DELIM_CLOSE_BRACE);
        return sb.toString();
    }

    private static String renderCollapsedMetadataEntry(MetadataEntry entry, boolean escapeNonAscii) {
        if (entry.getMetadataFilter() != null) {
            ASTNode kw = firstNonWsAstChild(entry.getMetadataFilter().getNode());
            String kwText = kw != null ? kw.getText().trim() : "";
            StringBuilder variants = new StringBuilder(StvnVocabulary.DELIM_OPEN_BRACKET);
            var list = entry.getMetadataFilter().getVariantList().getValueKeywordList();
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) {
                    variants.append(' ');
                }
                variants.append(list.get(i).getText().trim());
            }
            variants.append(StvnVocabulary.DELIM_CLOSE_BRACKET);
            return kwText + " " + variants;
        }
        ASTNode node = entry.getNode();
        ASTNode first = firstNonWsAstChild(node);
        if (first == null) {
            return entry.getText().trim();
        }
        if (first.getElementType() == StvnTypes.METADATA_BARE_FLAG
                || first.getElementType() == StvnTypes.METADATA_DIRECTIVE) {
            return first.getText().trim();
        }
        ASTNode key = (first.getElementType() == StvnTypes.METADATA_BOOL
                || first.getElementType() == StvnTypes.METADATA_TRAIT
                || first.getElementType() == StvnTypes.METADATA_UNKNOWN_ENTRY)
            ? firstNonWsAstChild(first)
            : first;
        if (key == null) {
            return entry.getText().trim();
        }
        ASTNode arg = nextNonWsAstSibling(key);
        if (arg == null && key.getTreeParent() != node) {
            arg = nextNonWsAstSibling(key.getTreeParent());
        }
        if (arg == null) {
            return key.getText().trim();
        }
        if (arg.getPsi() instanceof MetadataValue metaVal) {
            if (metaVal.getStringLiteral() != null) {
                return key.getText().trim() + " " + renderCollapsedStringLiteral(metaVal.getStringLiteral(), escapeNonAscii);
            }
            return key.getText().trim() + " " + metaVal.getText().trim();
        }
        if (arg.getPsi() instanceof Value valPsi) {
            return key.getText().trim() + " " + renderCollapsedValue(valPsi, escapeNonAscii);
        }
        if (arg.getPsi() instanceof SchemaType stPsi) {
            return key.getText().trim() + " " + renderCollapsedSchemaType(stPsi, escapeNonAscii);
        }
        return key.getText().trim() + " " + arg.getText().trim();
    }

    private static String renderCollapsedUseAliasBlock(UseAliasBlock aliasBlock) {
        List<UseMapAlias> aliases = aliasBlock.getUseMapAliasList();
        if (aliases.isEmpty()) {
            return StvnVocabulary.DELIM_OPEN_BRACE + StvnVocabulary.DELIM_CLOSE_BRACE;
        }
        StringBuilder sb = new StringBuilder(StvnVocabulary.DELIM_OPEN_BRACE);
        for (UseMapAlias alias : aliases) {
            sb.append(' ').append(renderCollapsedUseMapAlias(alias));
        }
        sb.append(' ').append(StvnVocabulary.DELIM_CLOSE_BRACE);
        return sb.toString();
    }

    private static String renderCollapsedUseMapAlias(UseMapAlias alias) {
        var typeKws = alias.getTypeKeywordList();
        if (typeKws.size() >= 2) {
            return typeKws.get(0).getText().trim() + " " + typeKws.get(1).getText().trim();
        }
        var valKws = alias.getValueKeywordList();
        if (valKws.size() >= 2) {
            return valKws.get(0).getText().trim() + " " + valKws.get(1).getText().trim();
        }
        return alias.getText().trim();
    }

    private static String renderCollapsedValue(Value val, boolean escapeNonAscii) {
        if (val.getStringLiteral() != null) {
            return renderCollapsedStringLiteral(val.getStringLiteral(), escapeNonAscii);
        }
        if (val.getCollectionValue() != null) {
            var coll = val.getCollectionValue();
            if (coll.getTupleLiteral() != null) {
                return renderCollapsedValueList(
                    StvnVocabulary.DELIM_OPEN_PAREN,
                    StvnVocabulary.DELIM_CLOSE_PAREN,
                    coll.getTupleLiteral().getValueList(),
                    escapeNonAscii
                );
            }
            if (coll.getListLiteral() != null) {
                return renderCollapsedValueList(
                    StvnVocabulary.DELIM_OPEN_BRACKET,
                    StvnVocabulary.DELIM_CLOSE_BRACKET,
                    coll.getListLiteral().getValueList(),
                    escapeNonAscii
                );
            }
            if (coll.getMapLiteral() != null) {
                String collapsed = renderCollapsedContainer(coll.getMapLiteral(), escapeNonAscii);
                return collapsed != null ? collapsed : coll.getMapLiteral().getText().trim();
            }
        }
        if (val.getExplicitOptionValue() != null) {
            var opt = val.getExplicitOptionValue();
            ASTNode tag = firstNonWsAstChild(opt.getNode());
            String tagText = tag != null ? tag.getText().trim() : "";
            return opt.getValue() != null ? tagText + " " + renderCollapsedValue(opt.getValue(), escapeNonAscii) : tagText;
        }
        if (val.getExplicitEitherValue() != null) {
            var eith = val.getExplicitEitherValue();
            ASTNode tag = firstNonWsAstChild(eith.getNode());
            String tagText = tag != null ? tag.getText().trim() : "";
            return eith.getValue() != null ? tagText + " " + renderCollapsedValue(eith.getValue(), escapeNonAscii) : tagText;
        }
        if (val.getExplicitUnionValue() != null) {
            var un = val.getExplicitUnionValue();
            ASTNode tag = firstNonWsAstChild(un.getNode());
            String tagText = tag != null ? tag.getText().trim() : "";
            return un.getValue() != null ? tagText + " " + renderCollapsedValue(un.getValue(), escapeNonAscii) : tagText;
        }
        return val.getText().trim();
    }

    private static String renderCollapsedStringLiteral(StringLiteral strLit, boolean escapeNonAscii) {
        ASTNode node = strLit.getNode();
        if (node != null && node.findChildByType(StvnTypes.LITERAL_STRING_FENCED) != null) {
            boolean preserveIndent = StvnPsiLiteralEvaluator.resolvePreserveIndentForStringLiteral(strLit);
            String decoded = StvnPsiLiteralEvaluator.decodeStringLiteral(strLit.getText(), preserveIndent)
                .orElse("");
            return StvnPsiLiteralEvaluator.formatCanonicalQuotedString(decoded, escapeNonAscii);
        }
        return strLit.getText().trim();
    }

    private static String renderCollapsedValueList(
            String openDelim,
            String closeDelim,
            List<Value> values,
            boolean escapeNonAscii
    ) {
        StringBuilder sb = new StringBuilder(openDelim);
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) {
                sb.append(' ');
            }
            sb.append(renderCollapsedValue(values.get(i), escapeNonAscii));
        }
        sb.append(closeDelim);
        return sb.toString();
    }

    /**
     * Renders {@code val} onto a single canonical line without interior delimiter padding when
     * {@code val} is error-free and contains neither comments nor fenced strings; otherwise returns
     * {@code val.getText().trim()}.
     *
     * @param val STVN value PSI node
     * @return canonical single-line value text, or trimmed raw text when non-collapsible
     */
    public static String renderCollapsedOrTrimmedValue(Value val) {
        if (!PsiTreeUtil.hasErrorElements(val) && isSubtreeCommentAndFenceFree(val.getNode())) {
            return renderCollapsedValue(val, false);
        }
        return val.getText().trim();
    }

    private static String renderCollapsedMapEntry(MapEntrySlice slice, boolean escapeNonAscii) {
        String keyStr = slice.keyValue() != null
            ? renderCollapsedValue(slice.keyValue(), escapeNonAscii)
            : slice.keyElement().getText().trim();
        return StvnVocabulary.DELIM_OPEN_BRACKET
            + keyStr
            + " "
            + renderCollapsedValue(slice.entryValue(), escapeNonAscii)
            + StvnVocabulary.DELIM_CLOSE_BRACKET;
    }

    private static String renderExpandedMapEntrySlice(MapEntrySlice slice, String sliceIndent) {
        String slotIndent = sliceIndent + INDENT_STEP;
        String keyRendered;
        if (slice.keyValue() != null) {
            keyRendered = isSubtreeCommentAndFenceFree(slice.keyValue().getNode())
                ? renderCollapsedValue(slice.keyValue(), false)
                : reindentMultiLineValueText(slice.keyValue(), slotIndent);
        } else {
            keyRendered = slice.keyElement().getText().trim();
        }
        String valRendered = isSubtreeCommentAndFenceFree(slice.entryValue().getNode())
            ? renderCollapsedValue(slice.entryValue(), false)
            : reindentMultiLineValueText(slice.entryValue(), slotIndent);
        return StvnVocabulary.DELIM_OPEN_BRACKET
            + "\n" + slotIndent + keyRendered
            + "\n" + slotIndent + valRendered
            + "\n" + sliceIndent + StvnVocabulary.DELIM_CLOSE_BRACKET;
    }

    private static String reindentMultiLineValueText(Value val, String targetSlotIndent) {
        PsiElement strChild = val.getStringLiteral();
        if (strChild != null && strChild.getNode().findChildByType(StvnTypes.LITERAL_STRING_FENCED) != null) {
            boolean preserve = StvnPsiLiteralEvaluator.resolvePreserveIndentForStringLiteral(strChild);
            var decodedOpt = StvnPsiLiteralEvaluator.decodeStringLiteral(strChild.getText(), preserve);
            String raw = strChild.getText();
            int closeBrack = raw.indexOf(StvnVocabulary.DELIM_CLOSE_BRACKET, 4);
            if (decodedOpt.isPresent() && raw.startsWith("\"\"\"" + StvnVocabulary.DELIM_OPEN_BRACKET) && closeBrack > 4) {
                String tag = raw.substring(4, closeBrack);
                return StvnConvertEscapedStringToFencedIntention.renderFencedLiteral(
                    decodedOpt.get(),
                    tag,
                    preserve,
                    targetSlotIndent.length()
                );
            }
        }
        return val.getText().trim();
    }

    private static TextRange replacementRangeForContainer(PsiElement container) {
        if (container instanceof EnumDef enumDef && enumDef.getParent() instanceof SumType sumType) {
            return sumType.getTextRange();
        }
        return container.getTextRange();
    }

    private static PsiElement normalizeEnumCandidate(PsiElement element) {
        if (element instanceof SumType sum && sum.getEnumDef() != null) {
            return sum.getEnumDef();
        }
        return element;
    }

    private static @Nullable MapLiteral findInnermostBoundedMapLiteral(PsiElement leaf, int caretOffset) {
        for (PsiElement cur = leaf; cur != null && !isDeclarationOrStructuralBoundary(cur); cur = cur.getParent()) {
            if (cur instanceof MapLiteral mapLit && isCaretWithinContainerBounds(mapLit, caretOffset)) {
                return mapLit;
            }
        }
        return null;
    }

    private static boolean isDeclarationOrStructuralBoundary(PsiElement el) {
        return el instanceof TypeDefinition
            || el instanceof ConstantDefinition
            || el instanceof BodyEntry
            || el instanceof TypeEntry
            || el instanceof MetaEntry
            || el instanceof MetaBlock
            || el instanceof UseStmt
            || el instanceof IncludeStmt
            || el instanceof PackageEnclosure
            || el instanceof NestedPackageIllegal
            || el instanceof DefsEntry
            || el instanceof PsiFile;
    }

    private static boolean isCaretWithinContainerBounds(PsiElement container, int caretOffset) {
        TextRange range = replacementRangeForContainer(container);
        return caretOffset >= range.getStartOffset() && caretOffset <= range.getEndOffset();
    }

    private static boolean isExpandableContainerKind(PsiElement el) {
        if (el instanceof ProductType
                || el instanceof CollectionType
                || el instanceof EnumDef
                || el instanceof MetadataMap
                || el instanceof UseAliasBlock
                || el instanceof TupleLiteral
                || el instanceof ListLiteral
                || el instanceof MapLiteral) {
            return true;
        }
        return el instanceof SumType sum && sum.getEnumDef() == null;
    }

    private static boolean isParentEligibleForChildCollapse(PsiElement el) {
        if (el instanceof TupleLiteral
                || el instanceof ListLiteral
                || el instanceof MapLiteral
                || el instanceof ProductType
                || el instanceof CollectionType) {
            return true;
        }
        return el instanceof SumType sum && sum.getEnumDef() == null;
    }

    private static boolean isEmptyContainer(PsiElement container) {
        if (container instanceof ProductType prod) {
            return prod.getSchemaTypeList().isEmpty();
        }
        if (container instanceof CollectionType coll) {
            return coll.getSchemaTypeList().isEmpty();
        }
        if (container instanceof SumType sum) {
            return sum.getSchemaTypeList().isEmpty();
        }
        if (container instanceof EnumDef enumDef) {
            return enumDef.getValueKeywordList().isEmpty();
        }
        if (container instanceof MetadataMap metaMap) {
            return metaMap.getMetadataEntryList().isEmpty();
        }
        if (container instanceof UseAliasBlock aliasBlock) {
            return aliasBlock.getUseMapAliasList().isEmpty();
        }
        if (container instanceof TupleLiteral tup) {
            return tup.getValueList().isEmpty();
        }
        if (container instanceof ListLiteral list) {
            return list.getValueList().isEmpty();
        }
        if (container instanceof MapLiteral map) {
            return listMapEntrySlices(map).isEmpty();
        }
        return true;
    }

    private static @Nullable ASTNode findOpenDelim(PsiElement container) {
        ASTNode node = container.getNode();
        IElementType t = node.getElementType();
        if (t == StvnTypes.PRODUCT_TYPE || t == StvnTypes.COLLECTION_TYPE || t == StvnTypes.SUM_TYPE
                || t == StvnTypes.TUPLE_LITERAL) {
            return node.findChildByType(StvnTypes.LPAREN);
        }
        if (t == StvnTypes.ENUM_DEF || t == StvnTypes.LIST_LITERAL) {
            return node.findChildByType(StvnTypes.LBRACK);
        }
        if (t == StvnTypes.METADATA_MAP || t == StvnTypes.USE_ALIAS_BLOCK || t == StvnTypes.MAP_LITERAL) {
            return node.findChildByType(StvnTypes.LBRACE);
        }
        return null;
    }

    private static @Nullable ASTNode findCloseDelim(PsiElement container) {
        ASTNode node = container.getNode();
        IElementType t = node.getElementType();
        if (t == StvnTypes.PRODUCT_TYPE || t == StvnTypes.COLLECTION_TYPE || t == StvnTypes.SUM_TYPE
                || t == StvnTypes.TUPLE_LITERAL) {
            return findLastDirectAstChild(node, StvnTypes.RPAREN);
        }
        if (t == StvnTypes.ENUM_DEF || t == StvnTypes.LIST_LITERAL) {
            return findLastDirectAstChild(node, StvnTypes.RBRACK);
        }
        if (t == StvnTypes.METADATA_MAP || t == StvnTypes.USE_ALIAS_BLOCK || t == StvnTypes.MAP_LITERAL) {
            return findLastDirectAstChild(node, StvnTypes.RBRACE);
        }
        return null;
    }

    private static @Nullable String resolveCollectionHead(CollectionType coll) {
        ASTNode node = coll.getNode();
        if (node.findChildByType(StvnTypes.COLL_MAP) != null) {
            return StvnVocabulary.TYPE_MAP;
        }
        if (node.findChildByType(StvnTypes.COLL_SEQ) != null) {
            return StvnVocabulary.TYPE_SEQ;
        }
        if (node.findChildByType(StvnTypes.COLL_SET) != null) {
            return StvnVocabulary.TYPE_SET;
        }
        return null;
    }

    private static @Nullable String resolveParenSumHead(SumType sum) {
        ASTNode node = sum.getNode();
        if (node.findChildByType(StvnTypes.KW_OPTION) != null) {
            return StvnVocabulary.TYPE_OPTION;
        }
        if (node.findChildByType(StvnTypes.KW_EITHER) != null) {
            return StvnVocabulary.TYPE_EITHER;
        }
        if (node.findChildByType(StvnTypes.KW_UNION) != null) {
            return StvnVocabulary.TYPE_UNION;
        }
        return null;
    }

    private static boolean resolveEscapeNonAscii(PsiFile file) {
        Project project = file.getProject();
        StvnSettings settings = project.getService(StvnSettings.class);
        return settings != null && settings.isEscapeNonAsciiInSimpleStrings();
    }

    private static String withAdjacentCommentSpace(String rendered, CharSequence chars, int endOffset) {
        if (endOffset >= 0
                && endOffset + 1 < chars.length()
                && chars.charAt(endOffset) == '/'
                && chars.charAt(endOffset + 1) == '/') {
            return rendered + " ";
        }
        return rendered;
    }

    private static boolean isWhitespaceOnly(CharSequence chars, int startOffset, int endOffset) {
        int end = Math.min(chars.length(), endOffset);
        for (int i = Math.max(0, startOffset); i < end; i++) {
            char c = chars.charAt(i);
            if (c != ' ' && c != '\t' && c != '\r' && c != '\n') {
                return false;
            }
        }
        return true;
    }

    private static boolean hasCommentsInWindow(ASTNode node, int startOffset, int endOffset) {
        TextRange r = node.getTextRange();
        if (r.getEndOffset() <= startOffset || r.getStartOffset() >= endOffset) {
            return false;
        }
        if (node.getElementType() == StvnTypes.COMMENT || node.getPsi() instanceof PsiComment) {
            return true;
        }
        for (ASTNode c = node.getFirstChildNode(); c != null; c = c.getTreeNext()) {
            if (hasCommentsInWindow(c, startOffset, endOffset)) {
                return true;
            }
        }
        return false;
    }

    private static @Nullable CollapseMetrics analyzeCollapseWindow(ASTNode root, int startOffset, int endOffset) {
        int[] counts = { 0, 0 };
        if (!scanCollapseWindowRec(root, startOffset, endOffset, counts)) {
            return null;
        }
        return new CollapseMetrics(counts[0], counts[1]);
    }

    private static boolean scanCollapseWindowRec(ASTNode node, int startOffset, int endOffset, int[] counts) {
        TextRange r = node.getTextRange();
        if (r.getEndOffset() <= startOffset || r.getStartOffset() >= endOffset) {
            return true;
        }
        IElementType t = node.getElementType();
        if (t == StvnTypes.MALFORMED_FENCE
                || t == TokenType.ERROR_ELEMENT
                || t == TokenType.BAD_CHARACTER) {
            return false;
        }
        if (t == StvnTypes.COMMENT || node.getPsi() instanceof PsiComment) {
            counts[0]++;
            return true;
        }
        if (t == StvnTypes.LITERAL_STRING_FENCED) {
            PsiElement psi = node.getPsi();
            boolean preserveIndent = StvnPsiLiteralEvaluator.resolvePreserveIndentForStringLiteral(psi);
            if (StvnPsiLiteralEvaluator.decodeStringLiteral(node.getText(), preserveIndent).isEmpty()) {
                return false;
            }
            counts[1]++;
            return true;
        }
        for (ASTNode c = node.getFirstChildNode(); c != null; c = c.getTreeNext()) {
            if (!scanCollapseWindowRec(c, startOffset, endOffset, counts)) {
                return false;
            }
        }
        return true;
    }

    private static boolean isRangeCommentAndFenceFree(ASTNode ownerNode, ASTNode openDelim, ASTNode closeDelim) {
        int start = openDelim.getTextRange().getEndOffset();
        int end = closeDelim.getStartOffset();
        return isWindowCommentAndFenceFree(ownerNode, start, end);
    }

    private static boolean isSubtreeCommentAndFenceFree(ASTNode root) {
        return isWindowCommentAndFenceFree(root, root.getStartOffset(), root.getTextRange().getEndOffset());
    }

    private static boolean isWindowCommentAndFenceFree(ASTNode node, int startOffset, int endOffset) {
        TextRange r = node.getTextRange();
        if (r.getEndOffset() <= startOffset || r.getStartOffset() >= endOffset) {
            return true;
        }
        IElementType t = node.getElementType();
        if (t == StvnTypes.COMMENT
                || t == StvnTypes.LITERAL_STRING_FENCED
                || t == StvnTypes.MALFORMED_FENCE
                || t == TokenType.ERROR_ELEMENT
                || t == TokenType.BAD_CHARACTER
                || node.getPsi() instanceof PsiComment) {
            return false;
        }
        for (ASTNode c = node.getFirstChildNode(); c != null; c = c.getTreeNext()) {
            if (!isWindowCommentAndFenceFree(c, startOffset, endOffset)) {
                return false;
            }
        }
        return true;
    }

    private static boolean hasInvalidMapEntries(MapLiteral map) {
        for (MapEntry entry : map.getMapEntryList()) {
            if (StvnMapEntryPsiUtil.extractSlots(entry) == null) {
                return true;
            }
        }
        return false;
    }

    private static List<MapEntrySlice> listMapEntrySlices(MapLiteral map) {
        List<MapEntrySlice> result = new ArrayList<>();
        for (MapEntry entry : map.getMapEntryList()) {
            var slots = StvnMapEntryPsiUtil.extractSlots(entry);
            if (slots != null) {
                result.add(new MapEntrySlice(
                    slots.lbrack(),
                    slots.keyElement(),
                    slots.keyValue(),
                    slots.mappedValue(),
                    slots.rbrack()
                ));
            }
        }
        return result;
    }

    private static @Nullable MapEntrySlice findEnclosingMapEntrySlice(MapLiteral map, int caretOffset) {
        for (MapEntrySlice slice : listMapEntrySlices(map)) {
            TextRange r = slice.textRange();
            if (caretOffset >= r.getStartOffset() && caretOffset <= r.getEndOffset()) {
                return slice;
            }
        }
        return null;
    }

    private static @Nullable PsiElement findCaretLeaf(PsiFile file, int caretOffset) {
        int len = file.getTextLength();
        if (len == 0) {
            return null;
        }
        int clamped = Math.max(0, Math.min(caretOffset, len));
        if (clamped < len) {
            PsiElement at = file.findElementAt(clamped);
            if (at != null && at.getNode().getElementType() != TokenType.WHITE_SPACE) {
                return at;
            }
        }
        if (clamped > 0) {
            PsiElement prev = file.findElementAt(clamped - 1);
            if (prev != null) {
                IElementType pt = prev.getNode().getElementType();
                if (pt == StvnTypes.RPAREN || pt == StvnTypes.RBRACK || pt == StvnTypes.RBRACE || clamped == len) {
                    return prev;
                }
            }
        }
        return clamped < len ? file.findElementAt(clamped) : file.findElementAt(len - 1);
    }

    private static boolean isSingleLineSpan(CharSequence chars, @Nullable ASTNode open, @Nullable ASTNode close) {
        if (open == null || close == null) {
            return false;
        }
        return lineOf(chars, open.getStartOffset()) == lineOf(chars, close.getStartOffset());
    }

    private static int lineOf(CharSequence chars, int offset) {
        int clamped = Math.max(0, Math.min(offset, chars.length()));
        int line = 0;
        for (int i = 0; i < clamped; i++) {
            if (chars.charAt(i) == '\n') {
                line++;
            }
        }
        return line;
    }

    private static String lineIndentOfOffset(CharSequence chars, int offset) {
        int clamped = Math.max(0, Math.min(offset, chars.length()));
        int lineStart = clamped;
        while (lineStart > 0 && chars.charAt(lineStart - 1) != '\n' && chars.charAt(lineStart - 1) != '\r') {
            lineStart--;
        }
        int wsEnd = lineStart;
        while (wsEnd < clamped && chars.charAt(wsEnd) == ' ') {
            wsEnd++;
        }
        return chars.subSequence(lineStart, wsEnd).toString();
    }

    private static boolean hasNonWhitespaceBeforeOnSameLine(CharSequence chars, int offset) {
        for (int i = offset - 1; i >= 0; i--) {
            char c = chars.charAt(i);
            if (c == '\n' || c == '\r') {
                return false;
            }
            if (c != ' ' && c != '\t') {
                return true;
            }
        }
        return false;
    }

    private static boolean hasNonWhitespaceAfterOnSameLine(CharSequence chars, int startOffset, int limitOffset) {
        int end = Math.min(chars.length(), limitOffset);
        for (int i = Math.max(0, startOffset); i < end; i++) {
            char c = chars.charAt(i);
            if (c == '\n' || c == '\r') {
                return false;
            }
            if (c != ' ' && c != '\t') {
                return true;
            }
        }
        return false;
    }

    private static int retreatHorizontalSpaces(CharSequence chars, int offset) {
        int cur = Math.max(0, Math.min(offset, chars.length()));
        while (cur > 0 && (chars.charAt(cur - 1) == ' ' || chars.charAt(cur - 1) == '\t')) {
            cur--;
        }
        return cur;
    }

    private static int advanceHorizontalSpaces(CharSequence chars, int offset) {
        int cur = Math.max(0, Math.min(offset, chars.length()));
        while (cur < chars.length() && (chars.charAt(cur) == ' ' || chars.charAt(cur) == '\t')) {
            cur++;
        }
        return cur;
    }

    private static @Nullable ASTNode findLastDirectAstChild(ASTNode parent, IElementType type) {
        ASTNode found = null;
        for (ASTNode c = parent.getFirstChildNode(); c != null; c = c.getTreeNext()) {
            if (c.getElementType() == type) {
                found = c;
            }
        }
        return found;
    }

    private static @Nullable ASTNode firstNonWsAstChild(ASTNode parent) {
        for (ASTNode c = parent.getFirstChildNode(); c != null; c = c.getTreeNext()) {
            if (c.getElementType() != TokenType.WHITE_SPACE && c.getElementType() != StvnTypes.COMMENT) {
                return c;
            }
        }
        return null;
    }

    private static @Nullable ASTNode nextNonWsAstSibling(ASTNode node) {
        for (ASTNode c = node.getTreeNext(); c != null; c = c.getTreeNext()) {
            if (c.getElementType() != TokenType.WHITE_SPACE && c.getElementType() != StvnTypes.COMMENT) {
                return c;
            }
        }
        return null;
    }
}
