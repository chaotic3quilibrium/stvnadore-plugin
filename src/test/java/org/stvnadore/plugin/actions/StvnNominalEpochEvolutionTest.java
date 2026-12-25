package org.stvnadore.plugin.actions;

import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.actionSystem.impl.SimpleDataContext;
import com.intellij.openapi.command.undo.UndoManager;
import com.intellij.openapi.fileEditor.FileEditor;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.LightVirtualFile;
import com.intellij.testFramework.PsiTestUtil;
import com.intellij.testFramework.TestActionEvent;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import org.jspecify.annotations.NullMarked;
import org.stvnadore.core.StvnCompilationResult;
import org.stvnadore.core.StvnCompiler;
import org.stvnadore.core.StvnParserConfig;
import org.stvnadore.core.ir.StvnDocument;
import org.stvnadore.core.printer.StvnSourceFormatter;
import org.stvnadore.core.stdlib.StvnPrelude;
import org.stvnadore.core.stdlib.StvnRepoApi;
import org.stvnadore.plugin.StvnFileType;
import org.stvnadore.plugin.reference.StvnPreludeBridge;
import org.stvnadore.plugin.repository.PreFlightEvaluationOutcome;
import org.stvnadore.plugin.repository.PreparedSchemaArtifact;
import org.stvnadore.plugin.repository.StvnConflictResolutionDialog;
import org.stvnadore.plugin.repository.StvnConflictResolutionDialog.SealedConflictState;
import org.stvnadore.plugin.repository.StvnNominalEpochEvolver;
import org.stvnadore.plugin.repository.StvnNominalEpochEvolver.EvolutionOutcome;
import org.stvnadore.plugin.repository.StvnPendingLineageService;
import org.stvnadore.plugin.repository.StvnPrePublishReviewDialog;
import org.stvnadore.plugin.repository.StvnPublishWorkflowCoordinator;
import org.stvnadore.plugin.repository.StvnRepositoryNotificationHelper;
import org.stvnadore.plugin.repository.StvnSchemaPreFlightService;
import org.stvnadore.plugin.settings.StvnApplicationRegistries;
import org.stvnadore.plugin.settings.StvnProjectRegistries;
import org.stvnadore.plugin.settings.StvnRegistryProfile;
import org.stvnadore.plugin.settings.StvnRegistryProfileManager;
import org.stvnadore.plugin.settings.StvnWorkspaceRegistryState;
import org.stvnadore.repository.protocol.ConflictKind;
import org.stvnadore.repository.protocol.SchemaConflictDetail;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Platform verification suite covering {@link EvolveSchemaNominalEpochAction} {@code D3.2-A}
 * visibility matrix, undoable {@code WriteCommandAction} Nominal Epoch Evolution across
 * {@code .stvn_d} and modular {@code .stvn_di} schemas (updating {@code :meta #name}, local
 * {@code :package .../v<N+1>}, intra-file {@code :use} targets, and qualified {@code :pkg/Type} /
 * {@code #pkg/CONST} references while preserving {@code //} comments, {@code :org/stvnadore/*}
 * enclaves, {@code 0}-error / {@code 0}-warning compilation, and {@link StvnSourceFormatter}
 * idempotency), single-step {@link UndoManager} undo/redo, and {@code 409}-triggered
 * {@code supersedes_cas_hash} pre-population in {@link StvnPrePublishReviewDialog} ({@code US-PUB-13} AC 4).
 */
@NullMarked
public final class StvnNominalEpochEvolutionTest extends BasePlatformTestCase {

    private static final String REMOTE_CONFLICT_CAS =
        "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        resetState();
    }

    @Override
    protected void tearDown() throws Exception {
        try {
            resetState();
        } finally {
            super.tearDown();
        }
    }

    /**
     * Verifies {@code D3.2-A} visibility/enablement matrix across all 6 STVN file extensions,
     * non-STVN files, and both bundled read-only system schemas.
     */
    public void testEvolveSchemaNominalEpochActionVisibilityMatrix() {
        EvolveSchemaNominalEpochAction action = new EvolveSchemaNominalEpochAction();

        assertActionEligible(action, new LightVirtualFile("orders.commerce.stvn_d", "{}"), true);
        assertActionEligible(action, new LightVirtualFile("checkout_root.commerce.stvn_di", "{}"), true);

        assertActionEligible(action, StvnPreludeBridge.getPreludeVirtualFile(getProject()), false);
        assertActionEligible(action, StvnPreludeBridge.getRepoApiVirtualFile(getProject()), false);
        assertActionEligible(
            action,
            new LightVirtualFile("prelude.stvn_core.stvn_d", StvnFileType.Defs.INSTANCE, StvnPrelude.PRELUDE_STVN_D),
            false
        );
        assertActionEligible(
            action,
            new LightVirtualFile(
                StvnRepoApi.REPO_API_FILENAME,
                StvnFileType.Defs.INSTANCE,
                StvnRepoApi.REPO_API_V1_STVN_D
            ),
            false
        );

        assertActionEligible(action, new LightVirtualFile("payload.commerce.stvn", "{}"), false);
        assertActionEligible(action, new LightVirtualFile("payload.commerce.stvn_i", "{}"), false);
        assertActionEligible(action, new LightVirtualFile("wire.commerce.stvn_b", ""), false);
        assertActionEligible(action, new LightVirtualFile("wire.commerce.stvn_bd", ""), false);
        assertActionEligible(action, new LightVirtualFile("README.md", "# Guide"), false);
    }

    /**
     * Verifies {@code orders -> orders_v2 -> orders_v3} evolution on a commented {@code .stvn_d}
     * schema with intra-document {@code :use}, qualified {@code :pkg/Type} and {@code #pkg/CONST}
     * references, {@code StvnSourceFormatter} idempotency, {@code 0}-error/{@code 0}-warning
     * compilation, existing-file collision guard, and single-step {@code UndoManager} undo/redo.
     *
     * @throws Exception if VFS contents cannot be read
     */
    public void testHermeticDefsEpochEvolutionFormatterIdempotencyAndSingleStepUndoRedo() throws Exception {
        String ordersV1 = """
            // Domain header comment preserved across Nominal Epoch Evolution
            {
              :meta {
                #name   "orders"
                #domain "commerce"
                #kind   #DEFS
              }
              :defs {
                :package :commerce/orders {
                  :use [
                    :org/stvnadore/prelude { #strip }
                  ]

                  // Core order primitives
                  :OrderId  :PosixId
                  :ItemQty  { #unsigned #size 64 #minIncl 1 } :Int
                  #MAX_QTY  :ItemQty 500
                }

                :package :commerce/fulfillment/v1 {
                  :use [
                    :commerce/orders { :OrderId :LinkedOrderId }
                  ]

                  :BatchCap { #unsigned #size 64 #maxExcl #commerce/orders/MAX_QTY } :Int
                  :Shipment :Tuple(
                    :LinkedOrderId
                    :commerce/orders/ItemQty
                    :BatchCap
                  )
                }
              }
            }
            """;

        var ordersPsi = myFixture.configureByText("orders.commerce.stvn_d", ordersV1);
        VirtualFile ordersVf = ordersPsi.getVirtualFile();
        PreparedSchemaArtifact v1Artifact = evaluateReadyArtifact(ordersVf);

        EvolveSchemaNominalEpochAction action = new EvolveSchemaNominalEpochAction();
        action.actionPerformed(createActionEventForFile(ordersVf));

        VirtualFile parentDir = ordersVf.getParent();
        assertNotNull(parentDir);
        VirtualFile ordersV2Vf = parentDir.findChild("orders_v2.commerce.stvn_d");
        assertNotNull("Expected minted sibling orders_v2.commerce.stvn_d", ordersV2Vf);
        assertTrue("Minted file must open in FileEditorManager",
            FileEditorManager.getInstance(getProject()).isFileOpen(ordersV2Vf));

        String v2Text = new String(ordersV2Vf.contentsToByteArray(), StandardCharsets.UTF_8);
        assertFalse("Evolved file must contain 0 CR bytes", v2Text.contains("\r"));
        assertTrue(v2Text.endsWith("\n"));
        assertTrue(v2Text.contains("// Domain header comment preserved across Nominal Epoch Evolution"));
        assertTrue(v2Text.contains("// Core order primitives"));
        assertTrue(v2Text.contains("#name   \"orders_v2\"") || v2Text.contains("#name \"orders_v2\""));
        assertTrue(v2Text.contains(":package :commerce/orders/v2"));
        assertTrue(v2Text.contains(":package :commerce/fulfillment/v2"));
        assertTrue(v2Text.contains(":commerce/orders/v2"));
        assertTrue(v2Text.contains("#commerce/orders/v2/MAX_QTY"));
        assertTrue(v2Text.contains(":commerce/orders/v2/ItemQty"));
        assertTrue("Bundled :org/stvnadore/prelude must remain untouched",
            v2Text.contains(":org/stvnadore/prelude"));

        // 0 errors and 0 warnings under StvnCompiler.compileToResult (STRICT) + StvnSourceFormatter idempotency
        StvnCompilationResult<StvnDocument> compiledV2 = StvnCompiler.compileToResult(
            v2Text,
            "orders_v2.commerce.stvn_d",
            StvnParserConfig.STRICT
        );
        assertTrue("Expected 0 errors and 0 warnings on orders_v2, got: " + compiledV2.diagnostics(),
            compiledV2.isSuccess() && !compiledV2.hasErrors() && compiledV2.diagnostics().isEmpty());
        assertEquals("Evolved schema must satisfy StvnSourceFormatter idempotency with trailing LF",
            v2Text, StvnSourceFormatter.format(v2Text) + "\n");

        // StvnPendingLineageService records v1Artifact.casHash() for orders_v2.commerce.stvn_d
        StvnPendingLineageService lineageService = StvnPendingLineageService.getInstance(getProject());
        assertEquals(
            Optional.of(v1Artifact.casHash()),
            lineageService.peekPendingSupersedesCas(ordersV2Vf.getPath())
        );

        // Existing sibling file guard: re-running evolution on orders.commerce.stvn_d fails closed cleanly
        EvolutionOutcome duplicateAttempt = StvnNominalEpochEvolver.evolveSchema(
            getProject(),
            ordersVf,
            Optional.empty(),
            false
        );
        assertInstanceOf(duplicateAttempt, EvolutionOutcome.Rejected.class);

        // Evolving orders_v2.commerce.stvn_d advances cleanly to orders_v3.commerce.stvn_d (:package .../v3)
        EvolutionOutcome v3Out = StvnNominalEpochEvolver.evolveSchema(
            getProject(),
            ordersV2Vf,
            Optional.empty(),
            false
        );
        assertInstanceOf(v3Out, EvolutionOutcome.Evolved.class);
        VirtualFile ordersV3Vf = parentDir.findChild("orders_v3.commerce.stvn_d");
        assertNotNull(ordersV3Vf);
        String v3Text = new String(ordersV3Vf.contentsToByteArray(), StandardCharsets.UTF_8);
        assertTrue(v3Text.contains(":package :commerce/orders/v3"));
        assertTrue(v3Text.contains(":package :commerce/fulfillment/v3"));

        // Single-step Undo on TempFileSystem removes orders_v3.commerce.stvn_d and clears pending lineage
        String v3Path = ordersV3Vf.getPath();
        UndoManager undoManager = UndoManager.getInstance(getProject());
        FileEditor sourceEditor = FileEditorManager.getInstance(getProject()).getSelectedEditor(ordersV2Vf);
        assertTrue(undoManager.isUndoAvailable(sourceEditor));
        undoManager.undo(sourceEditor);

        assertNull("Undo must remove orders_v3.commerce.stvn_d", parentDir.findChild("orders_v3.commerce.stvn_d"));
        assertEquals(Optional.empty(), lineageService.peekPendingSupersedesCas(v3Path));

        // Full LocalFileSystem Undo + Redo round-trip via LocalHistory + FileUndoProvider + StvnPendingLineageService
        Path localDiskDir = Files.createTempDirectory("stvn_epoch_lfs_");
        VirtualFile localRootVf = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(localDiskDir);
        assertNotNull(localRootVf);
        PsiTestUtil.addContentRoot(getModule(), localRootVf);
        try {
            Path diskOrdersPath = localDiskDir.resolve("orders.commerce.stvn_d");
            Files.writeString(diskOrdersPath, ordersV1, StandardCharsets.UTF_8);
            VirtualFile diskOrdersVf = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(diskOrdersPath);
            assertNotNull(diskOrdersVf);
            FileEditorManager.getInstance(getProject()).openFile(diskOrdersVf, true);

            EvolutionOutcome diskV2Out = StvnNominalEpochEvolver.evolveSchema(
                getProject(),
                diskOrdersVf,
                Optional.empty(),
                false
            );
            assertInstanceOf(diskV2Out, EvolutionOutcome.Evolved.class);
            VirtualFile diskV2Vf = localRootVf.findChild("orders_v2.commerce.stvn_d");
            assertNotNull(diskV2Vf);
            String diskV2Path = diskV2Vf.getPath();
            assertTrue(lineageService.peekPendingSupersedesCas(diskV2Path).isPresent());

            FileEditor diskSourceEditor = FileEditorManager.getInstance(getProject()).getSelectedEditor(diskOrdersVf);
            assertTrue(undoManager.isUndoAvailable(diskSourceEditor));
            undoManager.undo(diskSourceEditor);
            assertNull("LocalFileSystem Undo must remove orders_v2.commerce.stvn_d",
                localRootVf.findChild("orders_v2.commerce.stvn_d"));
            assertEquals(Optional.empty(), lineageService.peekPendingSupersedesCas(diskV2Path));

            assertTrue(undoManager.isRedoAvailable(diskSourceEditor));
            undoManager.redo(diskSourceEditor);
            VirtualFile restoredDiskV2Vf = localRootVf.findChild("orders_v2.commerce.stvn_d");
            assertNotNull("LocalFileSystem Redo must restore orders_v2.commerce.stvn_d", restoredDiskV2Vf);
            assertTrue(lineageService.peekPendingSupersedesCas(restoredDiskV2Vf.getPath()).isPresent());
        } finally {
            PsiTestUtil.removeContentEntry(getModule(), localRootVf);
            try (Stream<Path> walk = Files.walk(localDiskDir)) {
                for (Path p : walk.sorted(Comparator.reverseOrder()).toList()) {
                    Files.deleteIfExists(p);
                }
            }
        }
    }

    /**
     * Verifies modular {@code .stvn_di} Nominal Epoch Evolution preserving external {@code :include}
     * imports and verifies 1-click {@code 409} Conflict Resolution evolution pre-filling
     * {@code supersedes_cas_hash = <existingCasHash>} inside {@link StvnPrePublishReviewDialog}.
     *
     * @throws Exception if mirrored fixtures cannot be read
     */
    public void testModularDefsIncludeEvolutionAnd409PreFilledSupersedesHandoff() throws Exception {
        Path repoFixtures = resolveSharedFixturesRepositoryDir();
        copyFixtureIntoProject(
            repoFixtures.resolve("projection/common_money.commerce.stvn_di"),
            "projection/common_money.commerce.stvn_di"
        );
        VirtualFile checkoutRootVf = copyFixtureIntoProject(
            repoFixtures.resolve("projection/checkout_root.commerce.stvn_di"),
            "projection/checkout_root.commerce.stvn_di"
        );
        PreparedSchemaArtifact rootArtifact = evaluateReadyArtifact(checkoutRootVf);

        StvnRegistryProfile localProfile = StvnRegistryProfile.createDefaultLocalSandbox();
        StvnRegistryProfileManager manager = StvnRegistryProfileManager.getInstance(getProject());
        StvnPublishWorkflowCoordinator coordinator = StvnPublishWorkflowCoordinator.getInstance(getProject());

        // Enable fast-publish flag to ALSO prove that recorded pending lineage bypasses fast-path and opens Review Dialog!
        StvnWorkspaceRegistryState.getInstance(getProject()).setLocalFastPublishOnClean201(true);

        AtomicReference<Optional<String>> capturedReviewPreFilledSupersedes =
            new AtomicReference<>(Optional.empty());
        AtomicReference<Optional<String>> capturedReviewSchemaName =
            new AtomicReference<>(Optional.empty());
        coordinator.setReviewDialogTestPresenter(Optional.of((StvnPrePublishReviewDialog reviewDlg) -> {
            try {
                capturedReviewSchemaName.set(Optional.of(reviewDlg.getCanonicalSchemaNameText()));
                capturedReviewPreFilledSupersedes.set(reviewDlg.getValidatedSupersedesCas());
            } finally {
                Disposer.dispose(reviewDlg.getDisposable());
            }
        }));

        SchemaConflictDetail conflictDetail = new SchemaConflictDetail(
            ConflictKind.SCHEMA_CONFLICT,
            "checkout_root.commerce.stvn_d",
            "commerce",
            REMOTE_CONFLICT_CAS,
            OffsetDateTime.of(2026, 12, 24, 11, 30, 0, 0, ZoneOffset.UTC),
            rootArtifact.canonicalSchemaName(),
            rootArtifact.casHash()
        );

        StvnConflictResolutionDialog conflictDialog = new StvnConflictResolutionDialog(
            getProject(),
            rootArtifact,
            localProfile,
            manager.credentialStore(),
            Optional.empty(),
            new SealedConflictState.RightSchema(conflictDetail),
            coordinator.inFlightGuard(),
            ignored -> {
            }
        );
        try {
            EvolutionOutcome outcome = conflictDialog.executeEvolveEpochNow(true);
            assertInstanceOf(outcome, EvolutionOutcome.Evolved.class);
            EvolutionOutcome.Evolved evolved = (EvolutionOutcome.Evolved) outcome;
            assertEquals("checkout_root_v2.commerce.stvn_di", evolved.createdFile().getName());
            assertTrue("External :include must remain preserved in evolved .stvn_di",
                evolved.evolvedContent().contains("\"common_money.commerce.stvn_di\""));
            assertEquals(Optional.of(REMOTE_CONFLICT_CAS), evolved.recordedSupersedesCasHash());
        } finally {
            Disposer.dispose(conflictDialog.getDisposable());
        }

        // Verify Pre-Publish Review Dialog opened automatically for checkout_root_v2.commerce.stvn_d
        // with Supersedes CAS Hash pre-filled to REMOTE_CONFLICT_CAS
        assertEquals(Optional.of("checkout_root_v2.commerce.stvn_d"), capturedReviewSchemaName.get());
        assertEquals(Optional.of(REMOTE_CONFLICT_CAS), capturedReviewPreFilledSupersedes.get());
    }

    private PreparedSchemaArtifact evaluateReadyArtifact(VirtualFile file) {
        PreFlightEvaluationOutcome outcome =
            new StvnSchemaPreFlightService().evaluate(getProject(), file, Optional.empty());
        assertInstanceOf(outcome, PreFlightEvaluationOutcome.Ready.class);
        return ((PreFlightEvaluationOutcome.Ready) outcome).artifact();
    }

    private VirtualFile copyFixtureIntoProject(Path sourcePath, String targetRelativePath) throws Exception {
        assertTrue("Expected mirrored repository fixture: " + sourcePath, Files.exists(sourcePath));
        String content = Files.readString(sourcePath, StandardCharsets.UTF_8);
        return myFixture.addFileToProject(targetRelativePath, content).getVirtualFile();
    }

    private void assertActionEligible(EvolveSchemaNominalEpochAction action, VirtualFile file, boolean expected) {
        AnActionEvent event = createActionEventForFile(file);
        action.update(event);
        assertEquals("Unexpected enabled state for " + file.getName(), expected, event.getPresentation().isEnabled());
        assertEquals("Unexpected visible state for " + file.getName(), expected, event.getPresentation().isVisible());
    }

    private AnActionEvent createActionEventForFile(VirtualFile file) {
        var ctx = SimpleDataContext.builder()
            .add(CommonDataKeys.PROJECT, getProject())
            .add(CommonDataKeys.VIRTUAL_FILE, file)
            .build();
        return TestActionEvent.createTestEvent(ctx);
    }

    private void resetState() {
        StvnApplicationRegistries.getInstance().noStateLoaded();
        StvnProjectRegistries.getInstance(getProject()).setProfiles(List.of());
        StvnWorkspaceRegistryState ws = StvnWorkspaceRegistryState.getInstance(getProject());
        ws.setActiveProfileId("");
        ws.setLocalFastPublishOnClean201(false);
        ws.setLastBrowserDomainFilter("");
        StvnPendingLineageService.getInstance(getProject()).clearAll();
        StvnPublishWorkflowCoordinator.getInstance(getProject()).resetTestHooks();
        StvnRepositoryNotificationHelper.clearLastNotificationSnapshot();
    }

    private static Path resolveSharedFixturesRepositoryDir() {
        Path cwd = Paths.get(System.getProperty("user.dir", ".")).toAbsolutePath().normalize();
        Path direct = cwd.resolve("src/test/resources/shared-fixtures/repository");
        if (Files.exists(direct)) {
            return direct;
        }
        return cwd.resolve("ij_stvnadore_plugin/src/test/resources/shared-fixtures/repository");
    }
}
