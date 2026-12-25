package org.stvnadore.plugin.repository;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.command.undo.BasicUndoableAction;
import com.intellij.openapi.command.undo.DocumentReference;
import com.intellij.openapi.command.undo.DocumentReferenceManager;
import com.intellij.openapi.command.undo.UndoManager;
import com.intellij.openapi.command.undo.UnexpectedUndoException;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.fileTypes.LanguageFileType;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.TextRange;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VfsUtil;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiFileFactory;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.util.indexing.FileBasedIndex;
import org.jspecify.annotations.NullMarked;
import org.stvnadore.core.StvnSchemaFlattener;
import org.stvnadore.core.StvnStringCharacterPolicy;
import org.stvnadore.core.StvnVocabulary;
import org.stvnadore.core.printer.StvnSourceFormatter;
import org.stvnadore.core.validation.CatalogValidationOutcome;
import org.stvnadore.core.validation.StvnCatalogSchemaValidator;
import org.stvnadore.plugin.StvnBundle;
import org.stvnadore.plugin.StvnFileType;
import org.stvnadore.plugin.actions.StvnVopProjectionService;
import org.stvnadore.plugin.psi.StvnPsiLiteralEvaluator;
import org.stvnadore.plugin.psi.StvnPsiUtils;
import org.stvnadore.plugin.repository.StvnNominalEpochPlanner.EpochPlanOutcome;
import org.stvnadore.psi.DefsEntry;
import org.stvnadore.psi.MetaBlock;
import org.stvnadore.psi.MetaDomainFacet;
import org.stvnadore.psi.MetaElement;
import org.stvnadore.psi.MetaEntry;
import org.stvnadore.psi.MetaNameFacet;
import org.stvnadore.psi.PackageEnclosure;
import org.stvnadore.psi.PackagePath;
import org.stvnadore.psi.PackagePathIllegal;
import org.stvnadore.psi.StringLiteral;
import org.stvnadore.psi.TypeKeyword;
import org.stvnadore.psi.UseTarget;
import org.stvnadore.psi.UseTargetIllegal;
import org.stvnadore.psi.ValueKeyword;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Undoable {@link WriteCommandAction} Nominal Epoch Evolution executor ({@code US-PUB-13} AC 4).
 * <p>
 * Parses a scratch Grammar-Kit {@link PsiFile} inside a {@link ReadAction}, collects strictly
 * disjoint non-overlapping token spans for {@code :meta #name}, local {@code :package} paths,
 * intra-document {@code :use} targets, and qualified {@code :pkg/Type} / {@code #pkg/CONST}
 * references, formats the result via {@link StvnSourceFormatter}, verifies zero-error
 * {@link StvnCatalogSchemaValidator#prepareForPublication} compliance before touching disk,
 * writes the sibling {@code <base>_v<N+1>.<domain>.<ext>} file in a single undoable command,
 * and records {@code supersedes_cas_hash} in {@link StvnPendingLineageService}.
 *
 * @since 2.1.0
 */
@NullMarked
public final class StvnNominalEpochEvolver {

    /** Undo group identifier for single-step {@code Ctrl+Z} Nominal Epoch Evolution. */
    public static final String UNDO_GROUP_ID = "Stvn.NominalEpochEvolution";

    private record RangeKey(int startOffset, int endOffset) {
    }

    private record SpanEdit(int startOffset, int endOffset, String replacement) {
    }

    private record PreparedEvolutionResult(
        Optional<EpochPlanOutcome.Planned> planned,
        String evolvedContent,
        Optional<String> error
    ) {
        static PreparedEvolutionResult failure(String reason) {
            return new PreparedEvolutionResult(Optional.empty(), "", Optional.of(reason));
        }

        static PreparedEvolutionResult success(EpochPlanOutcome.Planned plan, String formattedContent) {
            return new PreparedEvolutionResult(Optional.of(plan), formattedContent, Optional.empty());
        }
    }

    /**
     * Sealed outcome returned by {@link #evolveSchema}.
     *
     * @since 2.1.0
     */
    public sealed interface EvolutionOutcome
        permits EvolutionOutcome.Evolved, EvolutionOutcome.Rejected {

        /**
         * Minted sibling schema file and recorded evolutionary lineage metadata.
         *
         * @param createdFile               newly created sibling {@link VirtualFile}
         * @param newSchemaName             evolved {@code :meta #name}
         * @param domain                    preserved {@code :meta #domain}
         * @param evolvedContent            UTF-8 {@code LF}-normalized schema source text
         * @param newCasHash                64-character lowercase SHA-256 Document CAS Hash of the new epoch
         * @param recordedSupersedesCasHash recorded predecessor {@code supersedes_cas_hash}, if available
         * @since 2.1.0
         */
        record Evolved(
            VirtualFile createdFile,
            String newSchemaName,
            String domain,
            String evolvedContent,
            String newCasHash,
            Optional<String> recordedSupersedesCasHash
        ) implements EvolutionOutcome {
        }

        /**
         * Fail-closed rejection leaving workspace VFS, Undo history, and lineage state untouched.
         *
         * @param reason Simplified Technical English failure message
         * @since 2.1.0
         */
        record Rejected(String reason) implements EvolutionOutcome {
        }
    }

    private StvnNominalEpochEvolver() {
    }

    /**
     * Evolves {@code sourceFile} ({@code .stvn_d} or {@code .stvn_di}) into its next Nominal Epoch
     * sibling file inside a single undoable {@link WriteCommandAction}.
     *
     * @param project                      active IntelliJ project
     * @param sourceFile                   originating {@code .stvn_d} or {@code .stvn_di} file
     * @param explicitSupersedesCasHash    explicit predecessor CAS hash (for example from a {@code 409} conflict),
     *                                     or empty to derive from {@code sourceFile} when locally valid
     * @param openPrePublishReviewAfterward {@code true} to launch {@code StvnPublishWorkflowCoordinator} on the minted file
     * @return total {@link EvolutionOutcome}
     */
    public static EvolutionOutcome evolveSchema(
        Project project,
        VirtualFile sourceFile,
        Optional<String> explicitSupersedesCasHash,
        boolean openPrePublishReviewAfterward
    ) {
        Objects.requireNonNull(project, "project must not be null");
        Objects.requireNonNull(sourceFile, "sourceFile must not be null");
        Objects.requireNonNull(explicitSupersedesCasHash, "explicitSupersedesCasHash must not be null");

        VirtualFile parentDir = sourceFile.getParent();
        if (parentDir == null || !parentDir.isWritable()) {
            String msg = StvnBundle.message("stvn.registry.epoch.error.unwritable", sourceFile.getName());
            StvnRepositoryNotificationHelper.showEpochEvolutionRejected(project, msg);
            return new EvolutionOutcome.Rejected(msg);
        }

        String rawSourceText = StvnVopProjectionService.loadLatestBufferOrDiskText(sourceFile)
            .replace("\r\n", "\n")
            .replace("\r", "\n");
        Map<String, String> workspaceSources = StvnVopProjectionService.collectWorkspaceSources(project, sourceFile);
        String sourceNormPath = StvnSchemaFlattener.normalizePath(sourceFile.getPath());

        Optional<String> effectiveSupersedesCas = explicitSupersedesCasHash
            .map(String::trim)
            .filter(s -> !s.isEmpty());
        if (effectiveSupersedesCas.isEmpty()) {
            CatalogValidationOutcome currentValidation =
                StvnCatalogSchemaValidator.prepareForPublication(workspaceSources, sourceNormPath);
            if (currentValidation instanceof CatalogValidationOutcome.Valid validCurrent) {
                effectiveSupersedesCas = Optional.of(validCurrent.casHash());
            }
        }

        LanguageFileType fileType = sourceFile.getName().endsWith(StvnVocabulary.EXT_STVN_DI)
            ? StvnFileType.DefsInclude.INSTANCE
            : StvnFileType.Defs.INSTANCE;

        PreparedEvolutionResult prepared = ReadAction.compute(() ->
            prepareTransformedSource(project, sourceFile.getName(), fileType, rawSourceText)
        );
        if (prepared.error().isPresent() || prepared.planned().isEmpty()) {
            String reason = prepared.error().orElse("Failed to prepare Nominal Epoch Evolution.");
            StvnRepositoryNotificationHelper.showEpochEvolutionRejected(project, reason);
            return new EvolutionOutcome.Rejected(reason);
        }

        EpochPlanOutcome.Planned plan = prepared.planned().get();
        if (parentDir.findChild(plan.targetSiblingFileName()) != null) {
            String msg = StvnBundle.message(
                "stvn.registry.epoch.error.target.exists",
                plan.targetSiblingFileName(),
                parentDir.getName()
            );
            StvnRepositoryNotificationHelper.showEpochEvolutionRejected(project, msg);
            return new EvolutionOutcome.Rejected(msg);
        }

        String parentNormPath = StvnSchemaFlattener.normalizePath(parentDir.getPath());
        String targetNormPath = parentNormPath + "/" + plan.targetSiblingFileName();
        Map<String, String> simulatedWorkspace = new LinkedHashMap<>(workspaceSources);
        simulatedWorkspace.put(targetNormPath, prepared.evolvedContent());

        CatalogValidationOutcome postCheck =
            StvnCatalogSchemaValidator.prepareForPublication(simulatedWorkspace, targetNormPath);
        if (postCheck instanceof CatalogValidationOutcome.Rejected rejected) {
            String firstErr = rejected.errors().isEmpty()
                ? "Generated epoch schema failed catalog validation."
                : rejected.errors().getFirst().message();
            StvnRepositoryNotificationHelper.showEpochEvolutionRejected(project, firstErr);
            return new EvolutionOutcome.Rejected(firstErr);
        }
        CatalogValidationOutcome.Valid verifiedNew = (CatalogValidationOutcome.Valid) postCheck;

        String commandName = StvnBundle.message("stvn.registry.epoch.command.name");
        Optional<String> finalSupersedesCas = effectiveSupersedesCas;
        String evolvedText = prepared.evolvedContent();
        boolean manageNonLocalVfs = !LocalFileSystem.PROTOCOL.equals(parentDir.getFileSystem().getProtocol());

        Optional<VirtualFile> createdOpt = WriteCommandAction.writeCommandAction(project)
            .withName(commandName)
            .withGroupId(UNDO_GROUP_ID)
            .compute(() -> {
                VirtualFile createdVf;
                try {
                    createdVf = createAndPopulateSiblingFile(
                        parentDir,
                        plan.targetSiblingFileName(),
                        evolvedText
                    );
                } catch (IOException ioEx) {
                    return Optional.empty();
                }

                String createdPath = createdVf.getPath();
                StvnPendingLineageService lineageSvc = StvnPendingLineageService.getInstance(project);
                finalSupersedesCas.ifPresent(cas -> lineageSvc.recordPendingSupersedesCas(createdPath, cas));

                registerUndoableLineageAndTempVfsHook(
                    project,
                    sourceFile,
                    parentDir,
                    plan.targetSiblingFileName(),
                    evolvedText,
                    createdPath,
                    finalSupersedesCas,
                    manageNonLocalVfs
                );
                return Optional.of(createdVf);
            });

        if (createdOpt.isEmpty()) {
            String ioReason = StvnBundle.message("stvn.registry.epoch.error.io", plan.targetSiblingFileName());
            StvnRepositoryNotificationHelper.showEpochEvolutionRejected(project, ioReason);
            return new EvolutionOutcome.Rejected(ioReason);
        }

        VirtualFile createdVf = createdOpt.get();
        FileEditorManager.getInstance(project).openFile(createdVf, true);
        StvnRepositoryNotificationHelper.showEpochEvolutionSucceeded(
            project,
            plan.targetSiblingFileName(),
            finalSupersedesCas
        );

        if (openPrePublishReviewAfterward) {
            PreFlightEvaluationOutcome readyOut =
                new StvnSchemaPreFlightService().evaluate(project, createdVf, Optional.empty());
            if (readyOut instanceof PreFlightEvaluationOutcome.Ready(var evolvedArtifact)) {
                StvnPublishWorkflowCoordinator.getInstance(project).initiatePublish(evolvedArtifact);
            }
        }

        return new EvolutionOutcome.Evolved(
            createdVf,
            plan.newName(),
            plan.domain(),
            evolvedText,
            verifiedNew.casHash(),
            finalSupersedesCas
        );
    }

    private static PreparedEvolutionResult prepareTransformedSource(
        Project project,
        String sourceFileName,
        LanguageFileType fileType,
        String rawSourceText
    ) {
        PsiFile scratchPsi = PsiFileFactory.getInstance(project).createFileFromText(
            sourceFileName,
            fileType,
            rawSourceText,
            0L,
            false
        );

        MetaEntry primaryMeta = PsiTreeUtil.findChildOfType(scratchPsi, MetaEntry.class);
        if (primaryMeta == null) {
            return PreparedEvolutionResult.failure(
                "Schema '" + sourceFileName + "' is missing a root :meta block."
            );
        }
        MetaBlock metaBlock = primaryMeta.getMetaBlock();
        Optional<StringLiteral> nameLiteralOpt = Optional.empty();
        Optional<String> currentNameOpt = Optional.empty();
        Optional<String> domainOpt = Optional.empty();

        for (MetaElement element : metaBlock.getMetaElementList()) {
            MetaNameFacet nameFacet = element.getMetaNameFacet();
            if (nameFacet != null && nameLiteralOpt.isEmpty()) {
                StringLiteral lit = nameFacet.getStringLiteral();
                if (lit != null) {
                    nameLiteralOpt = Optional.of(lit);
                    currentNameOpt = StvnPsiLiteralEvaluator.resolveStringOrConst(null, lit.getText(), false);
                }
            }
            MetaDomainFacet domainFacet = element.getMetaDomainFacet();
            if (domainFacet != null && domainOpt.isEmpty()) {
                StringLiteral lit = domainFacet.getStringLiteral();
                if (lit != null) {
                    domainOpt = StvnPsiLiteralEvaluator.resolveStringOrConst(null, lit.getText(), false);
                }
            }
        }

        if (nameLiteralOpt.isEmpty() || currentNameOpt.isEmpty()) {
            return PreparedEvolutionResult.failure(
                "Schema '" + sourceFileName + "' must declare an explicit string #name in :meta."
            );
        }
        if (domainOpt.isEmpty()) {
            return PreparedEvolutionResult.failure(
                "Schema '" + sourceFileName + "' must declare an explicit POSIX #domain in :meta before epoch evolution."
            );
        }

        DefsEntry primaryDefs = PsiTreeUtil.findChildOfType(scratchPsi, DefsEntry.class);
        if (primaryDefs == null) {
            return PreparedEvolutionResult.failure(
                "Schema '" + sourceFileName + "' is missing a root :defs block."
            );
        }

        List<PackageEnclosure> packageEnclosures =
            new ArrayList<>(PsiTreeUtil.findChildrenOfType(primaryDefs, PackageEnclosure.class));
        List<String> localPackagePaths = new ArrayList<>();
        for (PackageEnclosure pkg : packageEnclosures) {
            if (StvnPsiUtils.hasIllegalTrailingSlash(pkg)) {
                continue;
            }
            PackagePath pkgPath = pkg.getPackagePath();
            TypeKeyword pkgKw = pkgPath != null ? pkgPath.getTypeKeyword() : null;
            if (pkgKw != null) {
                localPackagePaths.add(pkgKw.getText().trim());
            }
        }

        EpochPlanOutcome planOutcome = StvnNominalEpochPlanner.planEvolution(
            currentNameOpt.get(),
            domainOpt.get(),
            sourceFileName,
            localPackagePaths
        );
        if (planOutcome instanceof EpochPlanOutcome.Invalid invalidPlan) {
            return PreparedEvolutionResult.failure(invalidPlan.message());
        }
        EpochPlanOutcome.Planned plan = (EpochPlanOutcome.Planned) planOutcome;
        Map<String, String> evolvedPackages = plan.evolvedPackagesByOldPath();

        Map<RangeKey, SpanEdit> deduplicatedEdits = new LinkedHashMap<>();

        // 1. :meta #name string literal replacement
        TextRange nameRange = nameLiteralOpt.get().getTextRange();
        String quotedNewName = "\"" + StvnStringCharacterPolicy.escapeSimpleStringBody(plan.newName()) + "\"";
        Optional<String> nameConflict = recordDisjointCandidate(
            deduplicatedEdits,
            new SpanEdit(nameRange.getStartOffset(), nameRange.getEndOffset(), quotedNewName)
        );
        if (nameConflict.isPresent()) {
            return PreparedEvolutionResult.failure(nameConflict.get());
        }

        // 2. Local :package declaration paths
        for (PackageEnclosure pkg : packageEnclosures) {
            if (StvnPsiUtils.hasIllegalTrailingSlash(pkg)) {
                continue;
            }
            PackagePath pkgPath = pkg.getPackagePath();
            TypeKeyword pkgKw = pkgPath != null ? pkgPath.getTypeKeyword() : null;
            if (pkgKw != null) {
                String oldPath = pkgKw.getText().trim();
                Optional<String> nextPkg = Optional.ofNullable(evolvedPackages.get(oldPath));
                if (nextPkg.isPresent()) {
                    TextRange r = pkgKw.getTextRange();
                    Optional<String> err = recordDisjointCandidate(
                        deduplicatedEdits,
                        new SpanEdit(r.getStartOffset(), r.getEndOffset(), nextPkg.get())
                    );
                    if (err.isPresent()) {
                        return PreparedEvolutionResult.failure(err.get());
                    }
                }
            }
        }

        // 3. Intra-document :use targets pointing to evolved local packages
        for (UseTarget useTarget : PsiTreeUtil.findChildrenOfType(primaryDefs, UseTarget.class)) {
            if (useTarget.getUseTargetIllegal() != null) {
                continue;
            }
            TypeKeyword targetKw = useTarget.getTypeKeyword();
            if (targetKw != null) {
                String targetPath = targetKw.getText().trim();
                Optional<String> nextTarget = Optional.ofNullable(evolvedPackages.get(targetPath));
                if (nextTarget.isPresent()) {
                    TextRange r = targetKw.getTextRange();
                    Optional<String> err = recordDisjointCandidate(
                        deduplicatedEdits,
                        new SpanEdit(r.getStartOffset(), r.getEndOffset(), nextTarget.get())
                    );
                    if (err.isPresent()) {
                        return PreparedEvolutionResult.failure(err.get());
                    }
                }
            }
        }

        // 4. General qualified :pkg/path/TypeName references (skipping PackagePath and UseTarget children)
        for (TypeKeyword kw : PsiTreeUtil.findChildrenOfType(primaryDefs, TypeKeyword.class)) {
            PsiElement parent = kw.getParent();
            if (parent instanceof PackagePath
                    || parent instanceof PackagePathIllegal
                    || parent instanceof UseTarget
                    || parent instanceof UseTargetIllegal) {
                continue;
            }
            Optional<String> rewritten =
                StvnNominalEpochPlanner.rewriteQualifiedTypeReference(kw.getText(), evolvedPackages);
            if (rewritten.isPresent()) {
                TextRange r = kw.getTextRange();
                Optional<String> err = recordDisjointCandidate(
                    deduplicatedEdits,
                    new SpanEdit(r.getStartOffset(), r.getEndOffset(), rewritten.get())
                );
                if (err.isPresent()) {
                    return PreparedEvolutionResult.failure(err.get());
                }
            }
        }

        // 5. Qualified #pkg/path/CONST_NAME references
        for (ValueKeyword vkw : PsiTreeUtil.findChildrenOfType(primaryDefs, ValueKeyword.class)) {
            Optional<String> rewritten =
                StvnNominalEpochPlanner.rewriteQualifiedConstantReference(vkw.getText(), evolvedPackages);
            if (rewritten.isPresent()) {
                TextRange r = vkw.getTextRange();
                Optional<String> err = recordDisjointCandidate(
                    deduplicatedEdits,
                    new SpanEdit(r.getStartOffset(), r.getEndOffset(), rewritten.get())
                );
                if (err.isPresent()) {
                    return PreparedEvolutionResult.failure(err.get());
                }
            }
        }

        List<SpanEdit> sortedEdits = new ArrayList<>(deduplicatedEdits.values());
        sortedEdits.sort(
            Comparator.comparingInt(SpanEdit::startOffset)
                .thenComparingInt(SpanEdit::endOffset)
        );

        int sourceLength = rawSourceText.length();
        for (int i = 0; i < sortedEdits.size(); i++) {
            SpanEdit current = sortedEdits.get(i);
            if (current.startOffset() < 0
                    || current.endOffset() < current.startOffset()
                    || current.endOffset() > sourceLength) {
                return PreparedEvolutionResult.failure(
                    "Out-of-bounds PSI edit span [" + current.startOffset() + ", " + current.endOffset() + ")."
                );
            }
            if (i > 0) {
                SpanEdit previous = sortedEdits.get(i - 1);
                if (previous.endOffset() > current.startOffset()) {
                    return PreparedEvolutionResult.failure(
                        "Overlapping PSI edit spans detected between ["
                            + previous.startOffset() + ", " + previous.endOffset() + ") and ["
                            + current.startOffset() + ", " + current.endOffset() + ")."
                    );
                }
            }
        }

        StringBuilder transformed = new StringBuilder(rawSourceText);
        for (int i = sortedEdits.size() - 1; i >= 0; i--) {
            SpanEdit edit = sortedEdits.get(i);
            transformed.replace(edit.startOffset(), edit.endOffset(), edit.replacement());
        }

        String rewrittenSource = transformed.toString();
        String formatted = StvnSourceFormatter.tryFormat(rewrittenSource)
            .orElse(rewrittenSource)
            .replace("\r\n", "\n")
            .replace("\r", "\n");
        if (!formatted.endsWith("\n")) {
            formatted = formatted + "\n";
        }
        return PreparedEvolutionResult.success(plan, formatted);
    }

    private static Optional<String> recordDisjointCandidate(
        Map<RangeKey, SpanEdit> deduplicatedEdits,
        SpanEdit candidate
    ) {
        RangeKey key = new RangeKey(candidate.startOffset(), candidate.endOffset());
        SpanEdit existing = deduplicatedEdits.get(key);
        if (existing == null) {
            deduplicatedEdits.put(key, candidate);
            return Optional.empty();
        }
        if (existing.replacement().equals(candidate.replacement())) {
            return Optional.empty();
        }
        return Optional.of(
            "Conflicting PSI span replacements at [" + key.startOffset() + ", " + key.endOffset() + ")."
        );
    }

    private static VirtualFile createAndPopulateSiblingFile(
        VirtualFile parentDir,
        String targetFileName,
        String evolvedContent
    ) throws IOException {
        VirtualFile createdVf = parentDir.createChildData(StvnNominalEpochEvolver.class, targetFileName);
        createdVf.setDetectedLineSeparator("\n");
        createdVf.setBinaryContent(evolvedContent.getBytes(StandardCharsets.UTF_8));
        VfsUtil.markDirty(true, false, createdVf);
        FileBasedIndex.getInstance().requestReindex(createdVf);
        return createdVf;
    }

    private static void registerUndoableLineageAndTempVfsHook(
        Project project,
        VirtualFile sourceFile,
        VirtualFile parentDir,
        String targetFileName,
        String evolvedContent,
        String createdPath,
        Optional<String> supersedesCasHash,
        boolean manageNonLocalVfs
    ) {
        DocumentReferenceManager refManager = DocumentReferenceManager.getInstance();
        DocumentReference sourceRef = refManager.create(sourceFile);

        UndoManager.getInstance(project).undoableActionPerformed(new BasicUndoableAction(sourceRef) {
            @Override
            public void undo() throws UnexpectedUndoException {
                if (project.isDisposed()) {
                    return;
                }
                StvnPendingLineageService.getInstance(project).clearPendingSupersedesCas(createdPath);
                if (manageNonLocalVfs && parentDir.isValid()) {
                    VirtualFile child = parentDir.findChild(targetFileName);
                    if (child != null && child.isValid()) {
                        List<IOException> ioFailure = new ArrayList<>(1);
                        ApplicationManager.getApplication().runWriteAction(() -> {
                            try {
                                child.delete(StvnNominalEpochEvolver.class);
                            } catch (IOException ex) {
                                ioFailure.add(ex);
                            }
                        });
                        if (!ioFailure.isEmpty()) {
                            throw new UnexpectedUndoException("Failed to undo sibling epoch file creation.");
                        }
                    }
                }
            }

            @Override
            public void redo() throws UnexpectedUndoException {
                if (project.isDisposed()) {
                    return;
                }
                if (manageNonLocalVfs && parentDir.isValid() && parentDir.findChild(targetFileName) == null) {
                    List<IOException> ioFailure = new ArrayList<>(1);
                    ApplicationManager.getApplication().runWriteAction(() -> {
                        try {
                            createAndPopulateSiblingFile(parentDir, targetFileName, evolvedContent);
                        } catch (IOException ex) {
                            ioFailure.add(ex);
                        }
                    });
                    if (!ioFailure.isEmpty()) {
                        throw new UnexpectedUndoException("Failed to redo sibling epoch file creation.");
                    }
                }
                StvnPendingLineageService.getInstance(project)
                    .restoreOrClearPendingSupersedesCas(createdPath, supersedesCasHash);
            }

            @Override
            public boolean isGlobal() {
                return true;
            }
        });
    }
}
