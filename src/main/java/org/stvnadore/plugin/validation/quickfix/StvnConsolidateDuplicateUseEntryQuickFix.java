package org.stvnadore.plugin.validation.quickfix;

import com.intellij.codeInsight.intention.PriorityAction;
import com.intellij.codeInsight.intention.preview.IntentionPreviewUtils;
import com.intellij.codeInspection.LocalQuickFixAndIntentionActionOnPsiElement;
import com.intellij.lang.ASTNode;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.psi.PsiComment;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.util.PsiTreeUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jspecify.annotations.NullMarked;
import org.stvnadore.core.StvnVocabulary;
import org.stvnadore.plugin.psi.StvnPsiUtils;
import org.stvnadore.plugin.reference.StvnTypeReference;
import org.stvnadore.plugin.util.StvnMetaTemplateUtil;
import org.stvnadore.plugin.validation.StvnFlatDocumentIncludeInspection;
import org.stvnadore.plugin.validation.StvnTrailingSlashInspection;
import org.stvnadore.psi.DefsElement;
import org.stvnadore.psi.DefsEntry;
import org.stvnadore.psi.NestedPackageIllegal;
import org.stvnadore.psi.PackageElement;
import org.stvnadore.psi.PackageEnclosure;
import org.stvnadore.psi.StvnTypes;
import org.stvnadore.psi.UseAliasBlock;
import org.stvnadore.psi.UseElement;
import org.stvnadore.psi.UseMapAlias;
import org.stvnadore.psi.UseStmt;
import org.stvnadore.psi.UseTarget;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Surgical quick-fix consolidating a complementary duplicate {@link UseElement}
 * ({@code E005-DUPLICATE_MODULE_IMPORT}) into the first structurally valid {@link UseElement}
 * for the same package in the enclosing lexical scope ({@code root :defs} or {@code :package}),
 * preserving {@code #strip}, encounter-ordered {@link UseMapAlias} pairs, and attached {@code //}
 * comments while maintaining {@code 100%} {@code Ctrl+Alt+L} fixed-point formatting parity.
 *
 * @since 2.0.0
 */
@NullMarked
public final class StvnConsolidateDuplicateUseEntryQuickFix
        extends LocalQuickFixAndIntentionActionOnPsiElement
        implements PriorityAction {

    /**
     * Canonical STE quick-fix label.
     */
    public static final String QUICK_FIX_NAME =
        "Consolidate into earlier '" + StvnVocabulary.KEYWORD_USE + "' entry";

    private static final String LINE_COMMENT_PREFIX = "//";

    private record AliasItem(
        String rawLhs,
        String rawRhs,
        List<String> leadingComments,
        @Nullable String trailingComment
    ) {}

    private record ExtractedAliases(
        List<AliasItem> items,
        List<String> footerComments
    ) {}

    private record ExcisionPlan(
        int deleteStart,
        int deleteEnd,
        List<String> relocatedLeadingComments,
        @Nullable String relocatedTrailingComment
    ) {}

    private record ScopeAnchor(
        UseElement primaryElem,
        UseStmt primaryStmt,
        UseStmt duplicateStmt,
        String pkg,
        int scopeOpenEndOffset,
        boolean addsStrip,
        boolean mergedHasStrip,
        List<AliasItem> primaryAliases,
        List<String> primaryFooterComments,
        List<AliasItem> newAliases,
        List<String> duplicateFooterComments
    ) {}

    /**
     * Constructs a new {@code StvnConsolidateDuplicateUseEntryQuickFix}.
     *
     * @param duplicateElement duplicate later {@link UseElement} contributing non-redundant bindings
     */
    public StvnConsolidateDuplicateUseEntryQuickFix(UseElement duplicateElement) {
        super(duplicateElement);
    }

    /**
     * Builds the ordered quick-fix list for a duplicate {@link UseElement} ({@code E005}) across
     * {@code Pass A} ({@link org.stvnadore.plugin.validation.StvnExternalAnnotator}) and
     * {@code Pass B} ({@link StvnFlatDocumentIncludeInspection}).
     *
     * @param duplicateElement duplicate later {@link UseElement}
     * @return ordered list containing {@code Consolidate} ({@code TOP}) and {@code Remove} ({@code NORMAL})
     *         when complementary, or standalone {@code Remove} ({@code TOP}) when purely redundant
     */
    public static List<LocalQuickFixAndIntentionActionOnPsiElement> createDuplicateEntryFixes(
            UseElement duplicateElement
    ) {
        if (canConsolidateIntoPrimary(duplicateElement)) {
            return List.of(
                new StvnConsolidateDuplicateUseEntryQuickFix(duplicateElement),
                new StvnRemoveDuplicateUseEntryQuickFix(duplicateElement, Priority.NORMAL)
            );
        }
        return List.of(new StvnRemoveDuplicateUseEntryQuickFix(duplicateElement, Priority.TOP));
    }

    /**
     * Determines whether {@code duplicateElement} contributes at least one non-redundant {@code #strip}
     * option or {@code (canonicalLhs, rhs)} alias pair relative to the primary {@link UseElement} in scope.
     *
     * @param duplicateElement candidate duplicate {@link UseElement}
     * @return {@code true} when consolidation produces new bindings on the primary entry
     */
    public static boolean canConsolidateIntoPrimary(UseElement duplicateElement) {
        PsiFile file = duplicateElement.getContainingFile();
        Document doc = file != null ? file.getViewProvider().getDocument() : null;
        return resolveScopeAnchor(duplicateElement, doc) != null;
    }

    @Override
    public @NotNull String getText() {
        return QUICK_FIX_NAME;
    }

    @Override
    public @NotNull String getFamilyName() {
        return QUICK_FIX_NAME;
    }

    @Override
    public @NotNull Priority getPriority() {
        return Priority.TOP;
    }

    @Override
    public boolean isAvailable(
            @NotNull Project project,
            @NotNull PsiFile file,
            @NotNull PsiElement startElement,
            @NotNull PsiElement endElement
    ) {
        return startElement instanceof UseElement ue
            && ue.isValid()
            && canConsolidateIntoPrimary(ue);
    }

    @Override
    public void invoke(
            @NotNull Project project,
            @NotNull PsiFile file,
            @Nullable Editor editor,
            @NotNull PsiElement startElement,
            @NotNull PsiElement endElement
    ) {
        if (!(startElement instanceof UseElement duplicateElem) || !duplicateElem.isValid()) {
            return;
        }
        Document doc = file.getViewProvider().getDocument();
        if (doc == null) {
            return;
        }
        PsiDocumentManager docManager = PsiDocumentManager.getInstance(project);
        boolean commitPhysical = file.isPhysical() && !IntentionPreviewUtils.isPreviewElement(duplicateElem);
        if (commitPhysical) {
            docManager.doPostponedOperationsAndUnblockDocument(doc);
        }

        ScopeAnchor anchor = resolveScopeAnchor(duplicateElem, doc);
        if (anchor == null) {
            return;
        }

        ExcisionPlan excision = computeExcisionPlan(doc, anchor, duplicateElem);
        List<AliasItem> mergedAliases = new ArrayList<>(anchor.primaryAliases().size() + anchor.newAliases().size());
        mergedAliases.addAll(anchor.primaryAliases());

        List<String> headerRelocatedComments = new ArrayList<>();
        if (!anchor.newAliases().isEmpty()) {
            AliasItem firstNew = anchor.newAliases().get(0);
            List<String> firstNewLeading = new ArrayList<>(excision.relocatedLeadingComments());
            firstNewLeading.addAll(firstNew.leadingComments());
            String firstNewTrailing = firstNew.trailingComment();
            if (excision.relocatedTrailingComment() != null) {
                if (anchor.newAliases().size() == 1 && firstNewTrailing == null) {
                    firstNewTrailing = excision.relocatedTrailingComment();
                } else {
                    firstNewLeading.add(excision.relocatedTrailingComment());
                }
            }
            mergedAliases.add(new AliasItem(
                firstNew.rawLhs(),
                firstNew.rawRhs(),
                List.copyOf(firstNewLeading),
                firstNewTrailing
            ));
            for (int i = 1; i < anchor.newAliases().size(); i++) {
                mergedAliases.add(anchor.newAliases().get(i));
            }
        } else {
            headerRelocatedComments.addAll(excision.relocatedLeadingComments());
            if (excision.relocatedTrailingComment() != null) {
                headerRelocatedComments.add(excision.relocatedTrailingComment());
            }
        }

        List<String> mergedFooterComments = new ArrayList<>(anchor.primaryFooterComments());
        if (!anchor.newAliases().isEmpty()) {
            mergedFooterComments.addAll(anchor.duplicateFooterComments());
        }

        boolean multiLineAliasBlock = !mergedAliases.isEmpty() && (
            mergedAliases.size() >= 2
                || isMultiLineAliasBlock(doc, anchor.primaryElem().getUseAliasBlock())
                || isMultiLineAliasBlock(doc, duplicateElem.getUseAliasBlock())
                || hasAnyAliasComments(mergedAliases, mergedFooterComments)
        );

        UseStmt primaryStmt = anchor.primaryStmt();
        UseStmt duplicateStmt = anchor.duplicateStmt();
        int stmtSpaces = computeLineLeadingSpaces(doc, primaryStmt.getTextRange().getStartOffset());
        boolean primaryStmtSingleLine = isSingleLineStmt(doc, primaryStmt);
        boolean primaryHeaderAnchoredMultiLine = !primaryStmtSingleLine
            && isElementOnOpenBracketLine(doc, primaryStmt, anchor.primaryElem());

        int survivingCountInPrimaryStmt = primaryStmt == duplicateStmt
            ? primaryStmt.getUseElementList().size() - 1
            : primaryStmt.getUseElementList().size();

        boolean rewriteWholePrimaryStmt = (primaryStmtSingleLine && multiLineAliasBlock)
            || (primaryHeaderAnchoredMultiLine
                && !multiLineAliasBlock
                && survivingCountInPrimaryStmt == 1
                && !containsCommentsOutsideElement(primaryStmt, anchor.primaryElem(), duplicateElem));

        if (primaryStmt == duplicateStmt && rewriteWholePrimaryStmt) {
            String wholeReplacement = renderLayout2PrimaryStmt(
                anchor,
                duplicateElem,
                mergedAliases,
                mergedFooterComments,
                multiLineAliasBlock,
                headerRelocatedComments,
                stmtSpaces
            );
            int replaceStart = primaryStmt.getTextRange().getStartOffset();
            int replaceEnd = primaryStmt.getTextRange().getEndOffset();
            doc.replaceString(replaceStart, replaceEnd, wholeReplacement);
        } else if (rewriteWholePrimaryStmt) {
            String wholeReplacement = renderLayout2PrimaryStmt(
                anchor,
                null,
                mergedAliases,
                mergedFooterComments,
                multiLineAliasBlock,
                headerRelocatedComments,
                stmtSpaces
            );
            int replaceStart = primaryStmt.getTextRange().getStartOffset();
            int replaceEnd = primaryStmt.getTextRange().getEndOffset();
            if (replaceEnd > excision.deleteStart()) {
                return;
            }
            doc.deleteString(excision.deleteStart(), excision.deleteEnd());
            doc.replaceString(replaceStart, replaceEnd, wholeReplacement);
        } else {
            String elemReplacement = renderMergedUseElement(
                anchor.pkg(),
                anchor.mergedHasStrip(),
                mergedAliases,
                mergedFooterComments,
                multiLineAliasBlock,
                stmtSpaces
            );
            int replaceStart = anchor.primaryElem().getTextRange().getStartOffset();
            int replaceEnd = anchor.primaryElem().getTextRange().getEndOffset();
            String finalReplacement = elemReplacement;
            if (!headerRelocatedComments.isEmpty()) {
                boolean insertAboveStmt = primaryStmt.getUseElementList().size() == 1
                    || (primaryStmt == duplicateStmt && survivingCountInPrimaryStmt == 1)
                    || primaryStmtSingleLine;
                if (insertAboveStmt) {
                    replaceStart = primaryStmt.getTextRange().getStartOffset();
                    String prefix = formatCommentLines(headerRelocatedComments, stmtSpaces) + " ".repeat(stmtSpaces);
                    CharSequence chars = doc.getCharsSequence();
                    String origBeforeElem = chars.subSequence(
                        replaceStart,
                        anchor.primaryElem().getTextRange().getStartOffset()
                    ).toString();
                    finalReplacement = prefix + origBeforeElem + elemReplacement;
                } else {
                    String prefix = formatCommentLines(headerRelocatedComments, stmtSpaces + 2)
                        + " ".repeat(stmtSpaces + 2);
                    finalReplacement = prefix + elemReplacement;
                }
            }
            if (replaceEnd > excision.deleteStart()) {
                return;
            }
            doc.deleteString(excision.deleteStart(), excision.deleteEnd());
            doc.replaceString(replaceStart, replaceEnd, finalReplacement);
        }

        if (commitPhysical) {
            docManager.commitDocument(doc);
        }
    }

    private static @Nullable ScopeAnchor resolveScopeAnchor(UseElement duplicateElem, @Nullable Document doc) {
        if (!duplicateElem.isValid()
                || StvnMetaTemplateUtil.isInSecondaryRootSection(duplicateElem)
                || PsiTreeUtil.getParentOfType(duplicateElem, NestedPackageIllegal.class, false) != null
                || !StvnTypeReference.isStructurallyValidUseElementForDedup(duplicateElem)) {
            return null;
        }
        UseTarget dupTarget = duplicateElem.getUseTarget();
        UseStmt duplicateStmt = PsiTreeUtil.getParentOfType(duplicateElem, UseStmt.class, false);
        if (dupTarget == null || duplicateStmt == null) {
            return null;
        }
        String pkg = StvnTrailingSlashInspection.extractNonCommentText(dupTarget).trim();
        if (pkg.isEmpty() || StvnVocabulary.SIGIL_TYPIC.equals(pkg)) {
            return null;
        }

        List<UseStmt> scopeStmts = new ArrayList<>();
        int scopeOpenEndOffset;
        PackageEnclosure pkgEnc = PsiTreeUtil.getParentOfType(duplicateElem, PackageEnclosure.class, false);
        if (pkgEnc != null) {
            if (pkgEnc.getPackagePath() == null
                    || StvnTrailingSlashInspection.hasTrailingSlash(pkgEnc.getPackagePath())) {
                return null;
            }
            ASTNode lbrace = pkgEnc.getNode().findChildByType(StvnTypes.LBRACE);
            scopeOpenEndOffset = lbrace != null
                ? lbrace.getTextRange().getEndOffset()
                : pkgEnc.getTextRange().getStartOffset();
            for (PackageElement pe : pkgEnc.getPackageElementList()) {
                if (pe.getUseStmt() != null) {
                    scopeStmts.add(pe.getUseStmt());
                }
            }
        } else {
            DefsEntry defs = PsiTreeUtil.getParentOfType(duplicateElem, DefsEntry.class, false);
            if (defs == null || StvnMetaTemplateUtil.isInSecondaryRootSection(defs)) {
                return null;
            }
            ASTNode lbrace = defs.getNode().findChildByType(StvnTypes.LBRACE);
            scopeOpenEndOffset = lbrace != null
                ? lbrace.getTextRange().getEndOffset()
                : defs.getTextRange().getStartOffset();
            for (DefsElement de : defs.getDefsElementList()) {
                if (de.getUseStmt() != null) {
                    scopeStmts.add(de.getUseStmt());
                }
            }
        }

        if (!scopeStmts.contains(duplicateStmt)) {
            return null;
        }

        int dupStart = duplicateElem.getTextRange().getStartOffset();
        UseElement primaryElem = null;
        UseStmt primaryStmt = null;
        outer:
        for (UseStmt stmt : scopeStmts) {
            for (UseElement cand : stmt.getUseElementList()) {
                if (cand == duplicateElem || cand.getTextRange().getStartOffset() >= dupStart) {
                    break outer;
                }
                if (cand.getTextRange().getEndOffset() <= dupStart
                        && StvnTypeReference.isStructurallyValidUseElementForDedup(cand)
                        && cand.getUseTarget() != null) {
                    String candPkg = StvnTrailingSlashInspection.extractNonCommentText(cand.getUseTarget()).trim();
                    if (pkg.equals(candPkg)) {
                        primaryElem = cand;
                        primaryStmt = stmt;
                        break outer;
                    }
                }
            }
        }

        if (primaryElem == null || primaryStmt == null) {
            return null;
        }

        Set<String> seenCanonicalKeys = new HashSet<>();
        ExtractedAliases primaryExtracted = extractAliasesFromBlock(
            primaryElem.getUseAliasBlock(),
            pkg,
            doc,
            seenCanonicalKeys,
            true
        );
        if (primaryExtracted == null) {
            return null;
        }
        ExtractedAliases duplicateExtracted = extractAliasesFromBlock(
            duplicateElem.getUseAliasBlock(),
            pkg,
            doc,
            seenCanonicalKeys,
            false
        );
        if (duplicateExtracted == null) {
            return null;
        }

        boolean primaryHasStrip = StvnPsiUtils.hasValidStripOption(primaryElem.getUseOptionsBlock());
        boolean duplicateHasStrip = StvnPsiUtils.hasValidStripOption(duplicateElem.getUseOptionsBlock());
        boolean addsStrip = duplicateHasStrip && !primaryHasStrip;
        if (!addsStrip && duplicateExtracted.items().isEmpty()) {
            return null;
        }

        return new ScopeAnchor(
            primaryElem,
            primaryStmt,
            duplicateStmt,
            pkg,
            scopeOpenEndOffset,
            addsStrip,
            primaryHasStrip || duplicateHasStrip,
            primaryExtracted.items(),
            primaryExtracted.footerComments(),
            duplicateExtracted.items(),
            duplicateExtracted.footerComments()
        );
    }

    private static @Nullable ExtractedAliases extractAliasesFromBlock(
            @Nullable UseAliasBlock aliasBlock,
            String pkg,
            @Nullable Document doc,
            Set<String> seenCanonicalKeys,
            boolean isPrimary
    ) {
        if (aliasBlock == null) {
            return new ExtractedAliases(List.of(), List.of());
        }
        ASTNode closeBrace = aliasBlock.getNode().findChildByType(StvnTypes.RBRACE);
        List<UseMapAlias> rawAliases = aliasBlock.getUseMapAliasList();
        List<AliasItem> outItems = new ArrayList<>(rawAliases.size());

        List<PsiComment> blockComments = new ArrayList<>();
        for (PsiElement child = aliasBlock.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child instanceof PsiComment comment) {
                blockComments.add(comment);
            }
        }

        int commentIdx = 0;
        List<String> pendingOrphanComments = new ArrayList<>();
        for (int i = 0; i < rawAliases.size(); i++) {
            UseMapAlias alias = rawAliases.get(i);
            String lhs = StvnReplaceStripWithExplicitAliasesQuickFix.extractAliasLhsText(alias);
            String rhs = StvnReplaceStripWithExplicitAliasesQuickFix.extractAliasRhsText(alias);
            if (lhs == null || rhs == null) {
                return null;
            }
            int aliasStart = alias.getTextRange().getStartOffset();
            int aliasEnd = alias.getTextRange().getEndOffset();
            int nextLimit = (i + 1 < rawAliases.size())
                ? rawAliases.get(i + 1).getTextRange().getStartOffset()
                : (closeBrace != null ? closeBrace.getStartOffset() : aliasBlock.getTextRange().getEndOffset());

            List<String> leading = new ArrayList<>(pendingOrphanComments);
            pendingOrphanComments.clear();
            while (commentIdx < blockComments.size()
                    && blockComments.get(commentIdx).getTextRange().getStartOffset() < aliasStart) {
                leading.add(blockComments.get(commentIdx++).getText().trim());
            }
            while (commentIdx < blockComments.size()
                    && blockComments.get(commentIdx).getTextRange().getStartOffset() < aliasEnd) {
                commentIdx++;
            }
            String trailing = null;
            if (doc != null && commentIdx < blockComments.size()) {
                PsiComment cand = blockComments.get(commentIdx);
                int aliasEndLine = doc.getLineNumber(Math.max(aliasStart, aliasEnd - 1));
                if (cand.getTextRange().getStartOffset() < nextLimit
                        && doc.getLineNumber(cand.getTextRange().getStartOffset()) == aliasEndLine) {
                    trailing = cand.getText().trim();
                    commentIdx++;
                }
            }

            String key = StvnFlatDocumentIncludeInspection.canonicalizeUseAliasLhs(pkg, lhs) + "=>" + rhs;
            if (seenCanonicalKeys.add(key)) {
                outItems.add(new AliasItem(lhs, rhs, List.copyOf(leading), trailing));
            } else if (isPrimary && !leading.isEmpty()) {
                pendingOrphanComments.addAll(leading);
            }
        }

        List<String> footer = new ArrayList<>(pendingOrphanComments);
        int footerLimit = closeBrace != null ? closeBrace.getStartOffset() : aliasBlock.getTextRange().getEndOffset();
        while (commentIdx < blockComments.size()
                && blockComments.get(commentIdx).getTextRange().getStartOffset() < footerLimit) {
            footer.add(blockComments.get(commentIdx++).getText().trim());
        }
        return new ExtractedAliases(List.copyOf(outItems), List.copyOf(footer));
    }

    private static ExcisionPlan computeExcisionPlan(Document doc, ScopeAnchor anchor, UseElement duplicateElem) {
        UseStmt duplicateStmt = anchor.duplicateStmt();
        boolean exciseWholeStmt = duplicateStmt.getUseElementList().size() <= 1;
        PsiElement target = exciseWholeStmt ? duplicateStmt : duplicateElem;
        int boundaryFloor = computeBoundaryFloorOffset(anchor, duplicateElem, exciseWholeStmt);

        CharSequence chars = doc.getCharsSequence();
        int len = chars.length();
        int elemStart = target.getTextRange().getStartOffset();
        int elemEnd = target.getTextRange().getEndOffset();
        int startLine = doc.getLineNumber(elemStart);
        int endLine = doc.getLineNumber(Math.max(elemStart, elemEnd - 1));
        int startLineOffset = doc.getLineStartOffset(startLine);
        int endLineOffset = doc.getLineEndOffset(endLine);

        boolean ownsLinePrefix = onlySpacesOrTabs(chars, startLineOffset, elemStart);
        String afterOnEndLine = chars.subSequence(elemEnd, endLineOffset).toString().trim();
        boolean ownsLineSuffix = afterOnEndLine.isEmpty() || afterOnEndLine.startsWith(LINE_COMMENT_PREFIX);
        String trailingComment = afterOnEndLine.startsWith(LINE_COMMENT_PREFIX) ? afterOnEndLine : null;

        List<String> relocatedLeading = new ArrayList<>();
        int firstExcisedLine = startLine;
        if (ownsLinePrefix) {
            int scanLine = startLine - 1;
            while (scanLine >= 0) {
                int sOff = doc.getLineStartOffset(scanLine);
                if (sOff < boundaryFloor) {
                    break;
                }
                String trimmed = chars.subSequence(sOff, doc.getLineEndOffset(scanLine)).toString().trim();
                if (trimmed.startsWith(LINE_COMMENT_PREFIX)) {
                    relocatedLeading.add(0, trimmed);
                    firstExcisedLine = scanLine;
                    scanLine--;
                } else {
                    break;
                }
            }
        }

        if (ownsLinePrefix && ownsLineSuffix) {
            int lastExcisedLine = endLine;
            int totalLines = doc.getLineCount();
            boolean prevLineIsBlank = firstExcisedLine > 0 && isLineBlank(doc, chars, firstExcisedLine - 1);
            boolean prevLineHasOpenDelimAtEnd = firstExcisedLine > 0
                && lineEndsWithOpenBraceOrBracket(doc, chars, firstExcisedLine - 1);
            if (prevLineIsBlank || prevLineHasOpenDelimAtEnd) {
                while (lastExcisedLine + 1 < totalLines && isLineBlank(doc, chars, lastExcisedLine + 1)) {
                    lastExcisedLine++;
                }
            }
            if (nextNonBlankLineStartsWithCloseDelim(doc, chars, lastExcisedLine + 1)) {
                while (firstExcisedLine > 0 && isLineBlank(doc, chars, firstExcisedLine - 1)) {
                    int candidatePrevLineEnd = firstExcisedLine >= 2
                        ? doc.getLineEndOffset(firstExcisedLine - 2)
                        : -1;
                    if (candidatePrevLineEnd >= boundaryFloor) {
                        firstExcisedLine--;
                    } else {
                        break;
                    }
                }
            }

            int blockLineStart = doc.getLineStartOffset(firstExcisedLine);
            int blockLineEnd = doc.getLineEndOffset(lastExcisedLine);
            if (blockLineStart > 0 && chars.charAt(blockLineStart - 1) == '\n') {
                int delStart = (blockLineStart >= 2 && chars.charAt(blockLineStart - 2) == '\r')
                    ? blockLineStart - 2
                    : blockLineStart - 1;
                if (delStart >= boundaryFloor) {
                    return new ExcisionPlan(delStart, blockLineEnd, List.copyOf(relocatedLeading), trailingComment);
                }
            }
            if (blockLineEnd < len) {
                int delEnd = blockLineEnd;
                if (chars.charAt(delEnd) == '\r') {
                    delEnd++;
                }
                if (delEnd < len && chars.charAt(delEnd) == '\n') {
                    delEnd++;
                }
                if (blockLineStart >= boundaryFloor) {
                    return new ExcisionPlan(blockLineStart, delEnd, List.copyOf(relocatedLeading), trailingComment);
                }
            }
        }

        int delStart = elemStart;
        int delEnd = elemEnd;
        while (delStart > startLineOffset
                && delStart > boundaryFloor
                && (chars.charAt(delStart - 1) == ' ' || chars.charAt(delStart - 1) == '\t')) {
            delStart--;
        }
        if (delStart == elemStart) {
            while (delEnd < endLineOffset && (chars.charAt(delEnd) == ' ' || chars.charAt(delEnd) == '\t')) {
                delEnd++;
            }
        }
        return new ExcisionPlan(delStart, delEnd, List.of(), null);
    }

    private static int computeBoundaryFloorOffset(
            ScopeAnchor anchor,
            UseElement duplicateElem,
            boolean exciseWholeStmt
    ) {
        if (exciseWholeStmt) {
            return Math.max(anchor.scopeOpenEndOffset(), anchor.primaryStmt().getTextRange().getEndOffset());
        }
        UseStmt duplicateStmt = anchor.duplicateStmt();
        ASTNode lbrack = duplicateStmt.getNode().findChildByType(StvnTypes.LBRACK);
        int floor = lbrack != null
            ? lbrack.getTextRange().getEndOffset()
            : duplicateStmt.getTextRange().getStartOffset();
        for (UseElement sib : duplicateStmt.getUseElementList()) {
            if (sib == duplicateElem) {
                break;
            }
            floor = Math.max(floor, sib.getTextRange().getEndOffset());
        }
        if (anchor.primaryStmt() == duplicateStmt) {
            floor = Math.max(floor, anchor.primaryElem().getTextRange().getEndOffset());
        }
        return floor;
    }

    private static String renderLayout2PrimaryStmt(
            ScopeAnchor anchor,
            @Nullable UseElement skippedSibling,
            List<AliasItem> mergedAliases,
            List<String> mergedFooterComments,
            boolean multiLineAliasBlock,
            List<String> headerRelocatedComments,
            int stmtSpaces
    ) {
        StringBuilder sb = new StringBuilder();
        if (!headerRelocatedComments.isEmpty()) {
            sb.append(formatCommentLines(headerRelocatedComments, stmtSpaces))
                .append(" ".repeat(stmtSpaces));
        }
        sb.append(StvnVocabulary.KEYWORD_USE).append(' ').append(StvnVocabulary.DELIM_OPEN_BRACKET);
        String elemIndent = " ".repeat(stmtSpaces + 2);
        for (UseElement elem : anchor.primaryStmt().getUseElementList()) {
            if (elem == skippedSibling) {
                continue;
            }
            sb.append('\n').append(elemIndent);
            if (elem == anchor.primaryElem()) {
                sb.append(renderMergedUseElement(
                    anchor.pkg(),
                    anchor.mergedHasStrip(),
                    mergedAliases,
                    mergedFooterComments,
                    multiLineAliasBlock,
                    stmtSpaces
                ));
            } else {
                sb.append(elem.getText().trim());
            }
        }
        sb.append('\n')
            .append(" ".repeat(stmtSpaces))
            .append(StvnVocabulary.DELIM_CLOSE_BRACKET);
        return sb.toString();
    }

    private static String renderMergedUseElement(
            String pkg,
            boolean hasStrip,
            List<AliasItem> mergedAliases,
            List<String> footerComments,
            boolean multiLineAliasBlock,
            int stmtSpaces
    ) {
        StringBuilder sb = new StringBuilder();
        sb.append(pkg);
        if (hasStrip) {
            sb.append(' ')
                .append(StvnVocabulary.DELIM_OPEN_BRACE)
                .append(' ')
                .append(StvnVocabulary.FACET_KW_STRIP)
                .append(' ')
                .append(StvnVocabulary.DELIM_CLOSE_BRACE);
        }
        if (mergedAliases.isEmpty()) {
            return sb.toString();
        }
        sb.append(' ').append(StvnVocabulary.DELIM_OPEN_BRACE);
        if (!multiLineAliasBlock) {
            for (AliasItem item : mergedAliases) {
                sb.append(' ').append(item.rawLhs()).append(' ').append(item.rawRhs());
            }
            sb.append(' ').append(StvnVocabulary.DELIM_CLOSE_BRACE);
            return sb.toString();
        }

        String aliasIndent = " ".repeat(stmtSpaces + 4);
        String closeIndent = " ".repeat(stmtSpaces + 2);
        int maxLhsLen = 0;
        for (AliasItem item : mergedAliases) {
            maxLhsLen = Math.max(maxLhsLen, item.rawLhs().length());
        }
        for (AliasItem item : mergedAliases) {
            for (String comment : item.leadingComments()) {
                sb.append('\n').append(aliasIndent).append(comment);
            }
            int pad = (maxLhsLen - item.rawLhs().length()) + 1;
            sb.append('\n')
                .append(aliasIndent)
                .append(item.rawLhs())
                .append(" ".repeat(pad))
                .append(item.rawRhs());
            if (item.trailingComment() != null) {
                sb.append(' ').append(item.trailingComment());
            }
        }
        for (String footer : footerComments) {
            sb.append('\n').append(aliasIndent).append(footer);
        }
        sb.append('\n').append(closeIndent).append(StvnVocabulary.DELIM_CLOSE_BRACE);
        return sb.toString();
    }

    private static String formatCommentLines(List<String> comments, int indentSpaces) {
        String indent = " ".repeat(indentSpaces);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < comments.size(); i++) {
            if (i > 0) {
                sb.append(indent);
            }
            sb.append(comments.get(i)).append('\n');
        }
        return sb.toString();
    }

    private static boolean hasAnyAliasComments(List<AliasItem> items, List<String> footerComments) {
        if (!footerComments.isEmpty()) {
            return true;
        }
        for (AliasItem item : items) {
            if (!item.leadingComments().isEmpty() || item.trailingComment() != null) {
                return true;
            }
        }
        return false;
    }

    private static boolean isMultiLineAliasBlock(Document doc, @Nullable UseAliasBlock block) {
        if (block == null) {
            return false;
        }
        ASTNode open = block.getNode().findChildByType(StvnTypes.LBRACE);
        ASTNode close = block.getNode().findChildByType(StvnTypes.RBRACE);
        if (open == null || close == null) {
            return false;
        }
        return doc.getLineNumber(open.getStartOffset()) < doc.getLineNumber(close.getStartOffset());
    }

    private static boolean isSingleLineStmt(Document doc, UseStmt stmt) {
        ASTNode open = stmt.getNode().findChildByType(StvnTypes.LBRACK);
        ASTNode close = stmt.getNode().findChildByType(StvnTypes.RBRACK);
        if (open == null || close == null) {
            return false;
        }
        return doc.getLineNumber(open.getStartOffset()) == doc.getLineNumber(close.getStartOffset());
    }

    private static boolean isElementOnOpenBracketLine(Document doc, UseStmt stmt, UseElement elem) {
        ASTNode open = stmt.getNode().findChildByType(StvnTypes.LBRACK);
        return open != null
            && doc.getLineNumber(open.getStartOffset()) == doc.getLineNumber(elem.getTextRange().getStartOffset());
    }

    private static boolean containsCommentsOutsideElement(
            UseStmt stmt,
            UseElement primaryElem,
            UseElement duplicateElem
    ) {
        for (PsiComment comment : PsiTreeUtil.findChildrenOfType(stmt, PsiComment.class)) {
            if (!PsiTreeUtil.isAncestor(primaryElem, comment, false)
                    && !PsiTreeUtil.isAncestor(duplicateElem, comment, false)) {
                return true;
            }
        }
        return false;
    }

    private static boolean onlySpacesOrTabs(CharSequence chars, int from, int to) {
        for (int i = from; i < to; i++) {
            char c = chars.charAt(i);
            if (c != ' ' && c != '\t') {
                return false;
            }
        }
        return true;
    }

    private static boolean isLineBlank(Document doc, CharSequence chars, int line) {
        return onlySpacesOrTabs(chars, doc.getLineStartOffset(line), doc.getLineEndOffset(line));
    }

    private static boolean lineEndsWithOpenBraceOrBracket(Document doc, CharSequence chars, int line) {
        String trimmed = chars.subSequence(doc.getLineStartOffset(line), doc.getLineEndOffset(line)).toString().trim();
        return trimmed.endsWith(StvnVocabulary.DELIM_OPEN_BRACE)
            || trimmed.endsWith(StvnVocabulary.DELIM_OPEN_BRACKET);
    }

    private static boolean nextNonBlankLineStartsWithCloseDelim(Document doc, CharSequence chars, int startLine) {
        int totalLines = doc.getLineCount();
        for (int line = startLine; line < totalLines; line++) {
            String trimmed = chars.subSequence(doc.getLineStartOffset(line), doc.getLineEndOffset(line)).toString().trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            return trimmed.startsWith(StvnVocabulary.DELIM_CLOSE_BRACE)
                || trimmed.startsWith(StvnVocabulary.DELIM_CLOSE_BRACKET);
        }
        return false;
    }

    private static int computeLineLeadingSpaces(Document doc, int offset) {
        int line = doc.getLineNumber(offset);
        int lineStart = doc.getLineStartOffset(line);
        int lineEnd = doc.getLineEndOffset(line);
        CharSequence chars = doc.getCharsSequence();
        int spaces = 0;
        while (lineStart + spaces < lineEnd && chars.charAt(lineStart + spaces) == ' ') {
            spaces++;
        }
        return spaces;
    }
}
