package org.stvnadore.plugin.repository;

import com.intellij.diff.DiffContentFactory;
import com.intellij.diff.DiffManager;
import com.intellij.diff.contents.DocumentContent;
import com.intellij.diff.requests.SimpleDiffRequest;
import com.intellij.openapi.application.Application;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ProjectFileIndex;
import com.intellij.openapi.roots.ProjectRootManager;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.openapi.vfs.VfsUtilCore;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.LightVirtualFile;
import org.jspecify.annotations.NullMarked;
import org.stvnadore.plugin.StvnBundle;
import org.stvnadore.plugin.StvnFileType;
import org.stvnadore.plugin.settings.StvnRegistryCredentialStore;
import org.stvnadore.plugin.settings.StvnRegistryProfile;
import org.stvnadore.repository.client.SchemaFetchOutcome;
import org.stvnadore.repository.client.StvnSchemaRegistryClient;
import org.stvnadore.repository.codec.RepoContentNegotiation.WireRepresentation;

import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;

/**
 * Public OpenAPI side-by-side STVN schema diff and read-only remote schema viewer launcher
 * ({@code US-PUB-13} &amp; {@code HYGIENE-PLUGIN-04}).
 * <p>
 * Uses exclusively {@link DiffManager}, {@link DiffContentFactory}, {@link SimpleDiffRequest},
 * {@link FileEditorManager}, and {@link LightVirtualFile} with zero non-public diff
 * implementation references.
 *
 * @since 2.1.0
 */
@NullMarked
public final class StvnDiffViewerLauncher {

    private static final AtomicReference<Optional<BiConsumer<Project, SimpleDiffRequest>>> CUSTOM_PRESENTER =
        new AtomicReference<>(Optional.empty());

    private StvnDiffViewerLauncher() {
    }

    /**
     * Sealed outcome for fetching a cryptographically verified remote {@code .stvn_d} schema
     * by Document CAS Hash and opening it in IntelliJ's Diff Viewer or a read-only editor.
     *
     * @since 2.1.0
     */
    public sealed interface RemoteCasDiffOutcome
        permits RemoteCasDiffOutcome.Opened, RemoteCasDiffOutcome.Cancelled, RemoteCasDiffOutcome.Failed {

        /**
         * Cryptographically verified remote {@code .stvn_d} payload was fetched and presented.
         *
         * @param diffRequest       constructed {@link SimpleDiffRequest}
         * @param verifiedRemoteText verified remote {@code .stvn_d} UTF-8 text
         * @since 2.1.0
         */
        record Opened(SimpleDiffRequest diffRequest, String verifiedRemoteText) implements RemoteCasDiffOutcome {
        }

        /**
         * User cancelled the modal remote CAS fetch progress dialog.
         *
         * @since 2.1.0
         */
        record Cancelled() implements RemoteCasDiffOutcome {
        }

        /**
         * Remote fetch or client-side cryptographic SHA-256 preimage check failed closed.
         *
         * @param errorMessage Simplified Technical English remediation message
         * @param tampered     {@code true} when {@link SchemaFetchOutcome.TamperedPayloadRejected} tripped
         * @since 2.1.0
         */
        record Failed(String errorMessage, boolean tampered) implements RemoteCasDiffOutcome {
        }
    }

    /**
     * Installs or clears a custom {@link SimpleDiffRequest} presenter for headless platform tests.
     *
     * @param presenter optional diff request consumer
     */
    public static void setCustomDiffPresenter(Optional<BiConsumer<Project, SimpleDiffRequest>> presenter) {
        Objects.requireNonNull(presenter, "presenter must not be null");
        CUSTOM_PRESENTER.set(presenter);
    }

    /**
     * Constructs a syntax-highlighted side-by-side {@link SimpleDiffRequest} bound to
     * {@link StvnFileType.Defs#INSTANCE}.
     *
     * @param project     active IntelliJ project
     * @param dialogTitle diff window title
     * @param remoteTitle left-pane remote schema title
     * @param remoteText  verified remote {@code .stvn_d} source text
     * @param localTitle  right-pane local candidate title
     * @param localText   local publishable {@code .stvn_d} source text
     * @return configured {@link SimpleDiffRequest}
     */
    public static SimpleDiffRequest buildSideBySideDiffRequest(
        Project project,
        String dialogTitle,
        String remoteTitle,
        String remoteText,
        String localTitle,
        String localText
    ) {
        DiffContentFactory contentFactory = DiffContentFactory.getInstance();
        DocumentContent remoteContent = contentFactory.create(
            project,
            StringUtil.convertLineSeparators(remoteText),
            StvnFileType.Defs.INSTANCE
        );
        DocumentContent localContent = contentFactory.create(
            project,
            StringUtil.convertLineSeparators(localText),
            StvnFileType.Defs.INSTANCE
        );
        return new SimpleDiffRequest(dialogTitle, remoteContent, localContent, remoteTitle, localTitle);
    }

    /**
     * Opens IntelliJ's native side-by-side STVN Diff Viewer for {@code remoteText} vs. {@code localText}.
     *
     * @param project     active IntelliJ project
     * @param dialogTitle diff window title
     * @param remoteTitle left-pane remote schema title
     * @param remoteText  verified remote {@code .stvn_d} source text
     * @param localTitle  right-pane local candidate title
     * @param localText   local publishable {@code .stvn_d} source text
     * @return constructed {@link SimpleDiffRequest}
     */
    public static SimpleDiffRequest showSideBySideDiff(
        Project project,
        String dialogTitle,
        String remoteTitle,
        String remoteText,
        String localTitle,
        String localText
    ) {
        SimpleDiffRequest request = buildSideBySideDiffRequest(
            project,
            dialogTitle,
            remoteTitle,
            remoteText,
            localTitle,
            localText
        );
        Optional<BiConsumer<Project, SimpleDiffRequest>> custom = CUSTOM_PRESENTER.get();
        if (custom.isPresent()) {
            custom.get().accept(project, request);
        } else {
            DiffManager.getInstance().showDiff(project, request);
        }
        return request;
    }

    /**
     * Fetches {@code GET /api/v1/schemas/cas/{remoteCasHash}} under cancellable progress,
     * verifies the SHA-256 Document CAS preimage locally, and opens the side-by-side STVN Diff Viewer.
     *
     * @param project          active IntelliJ project
     * @param profile          target registry profile
     * @param credentialStore  OS {@code PasswordSafe} credential store
     * @param remoteSchemaName remote registered schema filename
     * @param remoteCasHash    expected 64-hex remote Document CAS Hash
     * @param artifact         local validated {@link PreparedSchemaArtifact}
     * @return total {@link RemoteCasDiffOutcome}
     */
    public static RemoteCasDiffOutcome fetchByCasAndShowSideBySideDiff(
        Project project,
        StvnRegistryProfile profile,
        StvnRegistryCredentialStore credentialStore,
        String remoteSchemaName,
        String remoteCasHash,
        PreparedSchemaArtifact artifact
    ) {
        Optional<SchemaFetchOutcome> fetchedOpt = fetchRemoteSchemaByCasUnderProgress(
            project,
            profile,
            credentialStore,
            remoteCasHash
        );
        if (fetchedOpt.isEmpty()) {
            return new RemoteCasDiffOutcome.Cancelled();
        }
        return switch (fetchedOpt.get()) {
            case SchemaFetchOutcome.FoundText found -> {
                String dialogTitle = StvnBundle.message(
                    "stvn.registry.conflict.diff.title",
                    artifact.canonicalSchemaName()
                );
                String remoteTitle = StvnBundle.message(
                    "stvn.registry.conflict.diff.remote.title",
                    remoteSchemaName,
                    abbreviateCas(found.casHash())
                );
                String localTitle = StvnBundle.message(
                    "stvn.registry.conflict.diff.local.title",
                    artifact.canonicalSchemaName(),
                    abbreviateCas(artifact.casHash())
                );
                SimpleDiffRequest request = showSideBySideDiff(
                    project,
                    dialogTitle,
                    remoteTitle,
                    found.stvnDefsSource(),
                    localTitle,
                    artifact.publishableSource()
                );
                yield new RemoteCasDiffOutcome.Opened(request, found.stvnDefsSource());
            }
            case SchemaFetchOutcome.TamperedPayloadRejected tampered -> {
                String msg = StvnBundle.message(
                    "stvn.registry.conflict.diff.tampered",
                    tampered.expectedHash(),
                    tampered.computedHash()
                );
                yield new RemoteCasDiffOutcome.Failed(msg, true);
            }
            case SchemaFetchOutcome.NotFound notFound ->
                new RemoteCasDiffOutcome.Failed(
                    "Remote schema CAS '" + notFound.key() + "' was not found in registry '" + profile.name() + "'.",
                    false
                );
            case SchemaFetchOutcome.AuthenticationFailed auth ->
                new RemoteCasDiffOutcome.Failed(auth.message(), false);
            case SchemaFetchOutcome.InsecureTransportBlocked blocked ->
                new RemoteCasDiffOutcome.Failed(
                    StvnBundle.message("stvn.registry.settings.test.insecure.blocked", blocked.targetUrl()),
                    false
                );
            case SchemaFetchOutcome.TransportFailure transport ->
                new RemoteCasDiffOutcome.Failed(
                    StvnBundle.message(
                        "stvn.registry.settings.test.unreachable",
                        transport.endpoint(),
                        transport.reason()
                    ),
                    false
                );
            case SchemaFetchOutcome.FoundBinary ignored ->
                new RemoteCasDiffOutcome.Failed(
                    "Unexpected binary response when textual STVN schema source was requested.",
                    false
                );
            case SchemaFetchOutcome.AmbiguousWireType ambiguous ->
                new RemoteCasDiffOutcome.Failed(
                    "Ambiguous wire digest response for '" + ambiguous.error().lookupKey() + "'.",
                    false
                );
        };
    }

    /**
     * Fetches {@code GET /api/v1/schemas/cas/{remoteCasHash}} under cancellable progress when
     * invoked from an interactive UI session, or directly in headless unit test mode.
     *
     * @param project         active IntelliJ project
     * @param profile         target registry profile
     * @param credentialStore OS {@code PasswordSafe} credential store
     * @param remoteCasHash   64-character hexadecimal Document CAS Hash
     * @return fetched {@link SchemaFetchOutcome}, or empty when cancelled by the user
     */
    public static Optional<SchemaFetchOutcome> fetchRemoteSchemaByCasUnderProgress(
        Project project,
        StvnRegistryProfile profile,
        StvnRegistryCredentialStore credentialStore,
        String remoteCasHash
    ) {
        Application app = ApplicationManager.getApplication();
        if (app == null || app.isUnitTestMode() || !app.isDispatchThread()) {
            return Optional.of(fetchByCasDirect(
                profile,
                credentialStore,
                remoteCasHash,
                () -> Thread.currentThread().isInterrupted()
            ));
        }

        AtomicReference<Optional<SchemaFetchOutcome>> resultRef = new AtomicReference<>(Optional.empty());
        String progressTitle = StvnBundle.message(
            "stvn.registry.conflict.fetch.progress",
            abbreviateCas(remoteCasHash)
        );
        boolean completed = ProgressManager.getInstance().runProcessWithProgressSynchronously(
            () -> {
                ProgressIndicator indicator = ProgressManager.getInstance().getProgressIndicator();
                BooleanSupplier cancelled = indicator != null
                    ? indicator::isCanceled
                    : () -> Thread.currentThread().isInterrupted();
                SchemaFetchOutcome outcome = fetchByCasDirect(profile, credentialStore, remoteCasHash, cancelled);
                if (indicator == null || !indicator.isCanceled()) {
                    resultRef.set(Optional.of(outcome));
                }
            },
            progressTitle,
            true,
            project
        );
        return completed ? resultRef.get() : Optional.empty();
    }

    /**
     * Opens a cryptographically verified remote {@code .stvn_d} schema inside a read-only
     * {@link LightVirtualFile} editor tab.
     *
     * @param project          active IntelliJ project
     * @param schemaName       canonical remote schema filename ({@code <name>.<domain>.stvn_d})
     * @param verifiedStvnDefs verified UTF-8 {@code .stvn_d} source text
     * @return opened read-only {@link LightVirtualFile}
     */
    public static LightVirtualFile openVerifiedRemoteSchemaInReadOnlyEditor(
        Project project,
        String schemaName,
        String verifiedStvnDefs
    ) {
        LightVirtualFile remoteVf = new LightVirtualFile(
            schemaName,
            StvnFileType.Defs.INSTANCE,
            StringUtil.convertLineSeparators(verifiedStvnDefs)
        );
        remoteVf.setWritable(false);
        FileEditorManager.getInstance(project).openFile(remoteVf, true);
        return remoteVf;
    }

    /**
     * Searches project content roots and {@code referenceFile}'s parent directory for an existing
     * local workspace {@link VirtualFile} matching {@code existingSchemaName}.
     *
     * @param project            active IntelliJ project
     * @param referenceFile      originating local schema file
     * @param existingSchemaName authoritative schema filename ({@code <name>.<domain>.stvn_d})
     * @return matching workspace {@link VirtualFile}, if present locally
     */
    public static Optional<VirtualFile> findLocalAuthoritativeSchemaFile(
        Project project,
        VirtualFile referenceFile,
        String existingSchemaName
    ) {
        return ReadAction.compute(() -> {
            VirtualFile parent = referenceFile.getParent();
            if (parent != null) {
                VirtualFile sibling = parent.findChild(existingSchemaName);
                if (sibling != null && !sibling.isDirectory() && sibling.isValid()) {
                    return Optional.of(sibling);
                }
            }

            AtomicReference<Optional<VirtualFile>> found = new AtomicReference<>(Optional.empty());
            ProjectFileIndex.getInstance(project).iterateContent(vf -> {
                if (!vf.isDirectory() && vf.isValid() && existingSchemaName.equals(vf.getName())) {
                    found.set(Optional.of(vf));
                    return false;
                }
                return true;
            });
            if (found.get().isPresent()) {
                return found.get();
            }

            for (VirtualFile root : ProjectRootManager.getInstance(project).getContentRoots()) {
                VfsUtilCore.iterateChildrenRecursively(root, null, vf -> {
                    if (!vf.isDirectory() && vf.isValid() && existingSchemaName.equals(vf.getName())) {
                        found.set(Optional.of(vf));
                        return false;
                    }
                    return true;
                });
                if (found.get().isPresent()) {
                    return found.get();
                }
            }
            return Optional.empty();
        });
    }

    /**
     * Abbreviates a 64-character hexadecimal CAS hash to a readable 12-character prefix for tab titles.
     *
     * @param casHash full 64-character CAS hash
     * @return abbreviated CAS label
     */
    public static String abbreviateCas(String casHash) {
        String trimmed = casHash.trim();
        return trimmed.length() > 12 ? trimmed.substring(0, 12) + "..." : trimmed;
    }

    private static SchemaFetchOutcome fetchByCasDirect(
        StvnRegistryProfile profile,
        StvnRegistryCredentialStore credentialStore,
        String remoteCasHash,
        BooleanSupplier isCancelled
    ) {
        try (StvnSchemaRegistryClient client = StvnRegistryClientFactory.createClient(profile, credentialStore)) {
            return client.fetchByCasHash(remoteCasHash, WireRepresentation.STVN_TEXT, isCancelled);
        }
    }
}
