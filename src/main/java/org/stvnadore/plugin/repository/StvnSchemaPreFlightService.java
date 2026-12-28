package org.stvnadore.plugin.repository;

import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ProjectFileIndex;
import com.intellij.openapi.roots.ProjectRootManager;
import com.intellij.openapi.vfs.VfsUtilCore;
import com.intellij.openapi.vfs.VirtualFile;
import org.jspecify.annotations.NullMarked;
import org.stvnadore.core.StvnDiagnostic;
import org.stvnadore.core.StvnSchemaFlattener;
import org.stvnadore.core.StvnVocabulary;
import org.stvnadore.core.validation.CatalogValidationOutcome;
import org.stvnadore.core.validation.StvnCatalogSchemaValidator;
import org.stvnadore.plugin.actions.StvnProjectionStemUtil;
import org.stvnadore.plugin.repository.StvnPreFlightCoordinateProjector.Utf16ProjectedCoordinates;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Off-EDT cancellable Gate 1 and Gate 2 schema publication pre-flight service ({@code US-PUB-11}).
 * <p>
 * Collects live unsaved editor {@link Document} buffers overlaid atop workspace VFS roots inside a
 * thread-safe {@link ReadAction}, invokes {@link StvnCatalogSchemaValidator#prepareForPublication},
 * resolves cross-file {@code :include} diagnostic targets to exact {@link VirtualFile} handles,
 * projects {@code 0}-based USV spans to {@code 0}-based UTF-16 editor offsets via
 * {@link StvnPreFlightCoordinateProjector}, and computes Strategy {@code 0x06}/{@code 0x07} wire
 * digests for all exported nominal types.
 *
 * @since 2.1.0
 */
@NullMarked
public final class StvnSchemaPreFlightService {

    private record WorkspaceSnapshot(
        String entryNormalizedPath,
        Map<String, String> sourcesByNormalizedPath,
        Map<String, VirtualFile> filesByNormalizedPath
    ) {
    }

    /**
     * Constructs a new {@link StvnSchemaPreFlightService}.
     */
    public StvnSchemaPreFlightService() {
    }

    /**
     * Evaluates local Gate 1 and Gate 2 catalog publication readiness for {@code entryFile}
     * without opening any network sockets.
     *
     * @param project   active IntelliJ project
     * @param entryFile target {@code .stvn_d} or {@code .stvn_di} virtual file
     * @param indicator optional background progress indicator for cooperative cancellation
     * @return total {@link PreFlightEvaluationOutcome} ({@code Ready} or {@code Rejected})
     */
    public PreFlightEvaluationOutcome evaluate(
        Project project,
        VirtualFile entryFile,
        Optional<ProgressIndicator> indicator
    ) {
        checkCanceled(indicator);
        WorkspaceSnapshot snapshot = ReadAction.compute(() -> collectWorkspaceSnapshot(project, entryFile, indicator));
        checkCanceled(indicator);

        CatalogValidationOutcome outcome = StvnCatalogSchemaValidator.prepareForPublication(
            snapshot.sourcesByNormalizedPath(),
            snapshot.entryNormalizedPath()
        );
        checkCanceled(indicator);

        return switch (outcome) {
            case CatalogValidationOutcome.Rejected rejected -> new PreFlightEvaluationOutcome.Rejected(
                entryFile,
                projectDiagnostics(rejected.errors(), snapshot),
                projectDiagnostics(rejected.warnings(), snapshot)
            );
            case CatalogValidationOutcome.Valid valid -> {
                boolean modularInput = entryFile.getName().endsWith(StvnVocabulary.EXT_STVN_DI);
                List<TypeWireDigestSummary> exportedTypes =
                    StvnPreFlightCoordinateProjector.computeExportedTypeDigests(
                        valid.document().defs(),
                        () -> {
                            checkCanceled(indicator);
                            return false;
                        }
                    );
                List<ProjectedDiagnostic> warnings = projectDiagnostics(valid.warnings(), snapshot);
                yield new PreFlightEvaluationOutcome.Ready(new PreparedSchemaArtifact(
                    entryFile,
                    modularInput,
                    valid.submittedSchemaName(),
                    valid.canonicalSchemaName(),
                    valid.domain(),
                    valid.publishableSource(),
                    valid.canonicalFlattened(),
                    valid.casHash(),
                    exportedTypes,
                    warnings
                ));
            }
        };
    }

    private static List<ProjectedDiagnostic> projectDiagnostics(
        List<StvnDiagnostic> diagnostics,
        WorkspaceSnapshot snapshot
    ) {
        if (diagnostics.isEmpty()) {
            return List.of();
        }
        List<ProjectedDiagnostic> result = new ArrayList<>(diagnostics.size());
        for (StvnDiagnostic diagnostic : diagnostics) {
            Utf16ProjectedCoordinates coords = StvnPreFlightCoordinateProjector.projectDiagnosticInWorkspace(
                diagnostic,
                snapshot.sourcesByNormalizedPath(),
                snapshot.entryNormalizedPath()
            );
            Optional<VirtualFile> targetVf = Optional.ofNullable(
                snapshot.filesByNormalizedPath().get(coords.resolvedSourceKey())
            );
            result.add(new ProjectedDiagnostic(
                diagnostic,
                targetVf,
                coords.displayFileName(),
                coords.utf16StartOffset(),
                coords.utf16EndOffset(),
                coords.editorLine1Based(),
                coords.editorColumn1Based()
            ));
        }
        return List.copyOf(result);
    }

    private static WorkspaceSnapshot collectWorkspaceSnapshot(
        Project project,
        VirtualFile entryFile,
        Optional<ProgressIndicator> indicator
    ) {
        Map<String, String> sources = new LinkedHashMap<>();
        Map<String, VirtualFile> files = new LinkedHashMap<>();
        FileDocumentManager docManager = FileDocumentManager.getInstance();

        ProjectFileIndex.getInstance(project).iterateContent(vf -> {
            checkCanceled(indicator);
            recordTextualStvnFile(vf, docManager, sources, files);
            return true;
        });

        for (VirtualFile contentRoot : ProjectRootManager.getInstance(project).getContentRoots()) {
            collectDirectoryRecursively(contentRoot, docManager, indicator, sources, files);
        }

        VirtualFile parent = entryFile.getParent();
        if (parent != null) {
            collectDirectoryRecursively(parent, docManager, indicator, sources, files);
        }

        String entryNormPath = StvnSchemaFlattener.normalizePath(entryFile.getPath());
        sources.put(entryNormPath, readLiveOrDiskText(entryFile, docManager));
        files.put(entryNormPath, entryFile);

        return new WorkspaceSnapshot(
            entryNormPath,
            Map.copyOf(sources),
            Map.copyOf(files)
        );
    }

    private static void collectDirectoryRecursively(
        VirtualFile rootDir,
        FileDocumentManager docManager,
        Optional<ProgressIndicator> indicator,
        Map<String, String> sources,
        Map<String, VirtualFile> files
    ) {
        VfsUtilCore.iterateChildrenRecursively(rootDir, null, vf -> {
            checkCanceled(indicator);
            recordTextualStvnFile(vf, docManager, sources, files);
            return true;
        });
    }

    private static void recordTextualStvnFile(
        VirtualFile vf,
        FileDocumentManager docManager,
        Map<String, String> sources,
        Map<String, VirtualFile> files
    ) {
        if (!vf.isDirectory() && StvnProjectionStemUtil.isTextualStvnFileName(vf.getName())) {
            String normPath = StvnSchemaFlattener.normalizePath(vf.getPath());
            if (!sources.containsKey(normPath)) {
                sources.put(normPath, readLiveOrDiskText(vf, docManager));
                files.put(normPath, vf);
            }
        }
    }

    private static String readLiveOrDiskText(VirtualFile vf, FileDocumentManager docManager) {
        Document cachedDoc = docManager.getCachedDocument(vf);
        if (cachedDoc != null) {
            return cachedDoc.getText();
        }
        try {
            return VfsUtilCore.loadText(vf);
        } catch (IOException e) {
            try {
                return new String(vf.contentsToByteArray(), StandardCharsets.UTF_8);
            } catch (IOException ignored) {
                return "";
            }
        }
    }

    private static void checkCanceled(Optional<ProgressIndicator> indicator) {
        indicator.ifPresent(ProgressIndicator::checkCanceled);
        ProgressManager.checkCanceled();
    }
}
