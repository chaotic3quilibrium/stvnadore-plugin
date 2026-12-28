package org.stvnadore.plugin.repository;

import com.intellij.diff.contents.DocumentContent;
import com.intellij.diff.requests.SimpleDiffRequest;
import com.intellij.notification.Notification;
import com.intellij.notification.NotificationType;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.actionSystem.impl.SimpleDataContext;
import com.intellij.openapi.ide.CopyPasteManager;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.TestActionEvent;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.util.ui.JBUI;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.jspecify.annotations.NullMarked;
import org.stvnadore.plugin.StvnFileType;
import org.stvnadore.plugin.actions.PublishSchemaAction;
import org.stvnadore.plugin.repository.StvnConflictResolutionDialog.SealedConflictState;
import org.stvnadore.plugin.repository.StvnPrePublishReviewDialog.ExportedTypeDigestsTableModel;
import org.stvnadore.plugin.repository.StvnRepositoryNotificationHelper.EmittedNotificationSnapshot;
import org.stvnadore.plugin.settings.ProfileEnvironmentTier;
import org.stvnadore.plugin.settings.ProfileScope;
import org.stvnadore.plugin.settings.StvnApplicationRegistries;
import org.stvnadore.plugin.settings.StvnProjectRegistries;
import org.stvnadore.plugin.settings.StvnRegistryProfile;
import org.stvnadore.plugin.settings.StvnRegistryProfileManager;
import org.stvnadore.plugin.settings.StvnRegistrySettingsConfigurable;
import org.stvnadore.plugin.settings.StvnWorkspaceRegistryState;
import org.stvnadore.repository.client.PublishOutcome;
import org.stvnadore.repository.codec.RepoApiWireCodec;
import org.stvnadore.repository.codec.RepoHttpHeaders;
import org.stvnadore.repository.codec.RepoMediaTypes;
import org.stvnadore.repository.protocol.AuthMode;
import org.stvnadore.repository.protocol.CatalogPage;
import org.stvnadore.repository.protocol.CompileDiagnostic;
import org.stvnadore.repository.protocol.ConflictError;
import org.stvnadore.repository.protocol.ConflictKind;
import org.stvnadore.repository.protocol.DomainForbiddenError;
import org.stvnadore.repository.protocol.DryRunVerdict;
import org.stvnadore.repository.protocol.RepoErrorEnvelope;
import org.stvnadore.repository.protocol.SchemaCatalogEntry;
import org.stvnadore.repository.protocol.SchemaConflictDetail;

import java.awt.Font;
import java.awt.datatransfer.DataFlavor;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Platform verification suite covering {@link StvnPrePublishReviewDialog}, live Pure-STVN
 * Strategy {@code 0x07} ({@code 0x87}) {@code X-STVN-Dry-Run: true} status transitions,
 * {@code Supersedes CAS Hash} candidate loading and normalization, the Production irreversible
 * confirmation gate, {@code LOCAL_SANDBOX} fast-publish with per-file duplicate-click locking
 * and automatic {@code 409} fallback, and XML-escaped receipt balloons ({@code US-PUB-12}).
 */
@NullMarked
public final class StvnPrePublishReviewAndFastPathTest extends BasePlatformTestCase {

    private static final String PRIOR_EPOCH_CAS =
        "1111111111111111111111111111111111111111111111111111111111111111";

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        resetRegistryAndWorkflowState();
    }

    @Override
    protected void tearDown() throws Exception {
        try {
            resetRegistryAndWorkflowState();
        } finally {
            super.tearDown();
        }
    }

    /**
     * Verifies {@link StvnPrePublishReviewDialog} across flat {@code .stvn_d} (authored comment-preserving
     * preview), modular {@code .stvn_di} ({@code AstPrettyPrinter} 2-space multi-line {@code .stvn_d}
     * preview + Strategy {@code 0x07}/{@code 0x06} wire digest table rows), non-blocking {@code W003}
     * warning panel visibility, live {@code X-STVN-Dry-Run: true} status transitions ({@code 201},
     * {@code 200}, {@code 409} inline diff viewer, {@code 422}), {@code Supersedes CAS Hash}
     * candidate extraction and uppercase normalization, and the Production irreversible confirmation gate.
     *
     * @throws Exception if loopback Pure-STVN server or clipboard operations fail
     */
    public void testPrePublishReviewDialogPreviewsDigestsDryRunLineageAndProductionGate() throws Exception {
        Path repoFixtures = resolveSharedFixturesRepositoryDir();

        // 1. Flat .stvn_d preserves authored '//' comments in publishableSource preview
        String commentedOrders = "// Preserved flat header comment\n"
            + Files.readString(repoFixtures.resolve("valid/orders.commerce.stvn_d"), StandardCharsets.UTF_8);
        VirtualFile flatOrdersVf = myFixture.addFileToProject("orders.commerce.stvn_d", commentedOrders)
            .getVirtualFile();
        PreparedSchemaArtifact flatArtifact = evaluateReadyArtifact(flatOrdersVf);
        assertFalse(flatArtifact.modularInput());
        assertTrue(flatArtifact.publishableSource().contains("// Preserved flat header comment"));

        // 2. Modular .stvn_di projects to 2-space multi-line hermetic .stvn_d and exposes 0x07/0x06 digests
        copyFixtureIntoProject(
            repoFixtures.resolve("projection/common_money.commerce.stvn_di"),
            "projection/common_money.commerce.stvn_di"
        );
        VirtualFile modularRootVf = copyFixtureIntoProject(
            repoFixtures.resolve("projection/checkout_root.commerce.stvn_di"),
            "projection/checkout_root.commerce.stvn_di"
        );
        PreparedSchemaArtifact modularArtifact = evaluateReadyArtifact(modularRootVf);
        assertTrue(modularArtifact.modularInput());
        assertFalse(modularArtifact.publishableSource().contains(":include"));
        assertTrue(modularArtifact.publishableSource().contains("\n  :meta {"));

        AtomicReference<String> dryRunMode = new AtomicReference<>("CREATE_201");
        AtomicReference<Optional<String>> capturedExpectedCas = new AtomicReference<>(Optional.empty());
        AtomicReference<Optional<String>> capturedSupersedesCas = new AtomicReference<>(Optional.empty());
        AtomicReference<Optional<String>> capturedDryRunHeader = new AtomicReference<>(Optional.empty());

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            server.createContext("/api/v1/schemas/cas/" + PRIOR_EPOCH_CAS, exchange -> {
                byte[] remoteBytes = commentedOrders.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set(
                    RepoHttpHeaders.CONTENT_TYPE,
                    RepoMediaTypes.APPLICATION_STVN_UTF8
                );
                exchange.getResponseHeaders().set(RepoHttpHeaders.X_STVN_DOCUMENT_CAS, flatArtifact.casHash());
                // Serve valid orders.commerce.stvn_d matching flatArtifact.casHash() when fetched by flatArtifact.casHash()
                exchange.sendResponseHeaders(200, remoteBytes.length);
                exchange.getResponseBody().write(remoteBytes);
                exchange.close();
            });
            server.createContext("/api/v1/schemas/cas/" + flatArtifact.casHash(), exchange -> {
                byte[] remoteBytes = commentedOrders.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set(
                    RepoHttpHeaders.CONTENT_TYPE,
                    RepoMediaTypes.APPLICATION_STVN_UTF8
                );
                exchange.getResponseHeaders().set(RepoHttpHeaders.X_STVN_DOCUMENT_CAS, flatArtifact.casHash());
                exchange.sendResponseHeaders(200, remoteBytes.length);
                exchange.getResponseBody().write(remoteBytes);
                exchange.close();
            });
            server.createContext("/api/v1/schemas", exchange -> {
                String method = exchange.getRequestMethod();
                String path = exchange.getRequestURI().getPath();
                if ("GET".equals(method) && "/api/v1/schemas".equals(path)) {
                    SchemaCatalogEntry priorEntry = new SchemaCatalogEntry(
                        "orders.commerce.stvn_d",
                        "commerce",
                        PRIOR_EPOCH_CAS,
                        Optional.empty(),
                        OffsetDateTime.of(2026, 12, 24, 12, 0, 0, 0, ZoneOffset.UTC),
                        0
                    );
                    SchemaCatalogEntry selfEntry = new SchemaCatalogEntry(
                        modularArtifact.canonicalSchemaName(),
                        modularArtifact.domain(),
                        modularArtifact.casHash(),
                        Optional.empty(),
                        OffsetDateTime.of(2026, 12, 24, 12, 5, 0, 0, ZoneOffset.UTC),
                        0
                    );
                    byte[] payload = RepoApiWireCodec.encodeCatalogPageBinary(
                        new CatalogPage(List.of(priorEntry, selfEntry), 2, 100, 0)
                    );
                    respondStvnBinary(exchange, 200, payload);
                    return;
                }

                capturedExpectedCas.set(
                    Optional.ofNullable(exchange.getRequestHeaders().getFirst(RepoHttpHeaders.X_STVN_EXPECTED_CAS))
                );
                capturedSupersedesCas.set(
                    Optional.ofNullable(exchange.getRequestHeaders().getFirst(RepoHttpHeaders.X_STVN_SUPERSEDES_CAS))
                );
                capturedDryRunHeader.set(
                    Optional.ofNullable(exchange.getRequestHeaders().getFirst(RepoHttpHeaders.X_STVN_DRY_RUN))
                );

                SchemaCatalogEntry projected = new SchemaCatalogEntry(
                    modularArtifact.canonicalSchemaName(),
                    modularArtifact.domain(),
                    modularArtifact.casHash(),
                    capturedSupersedesCas.get(),
                    OffsetDateTime.of(2026, 12, 24, 15, 0, 0, 0, ZoneOffset.UTC),
                    0
                );

                switch (dryRunMode.get()) {
                    case "CREATE_201" -> {
                        if ("true".equals(capturedDryRunHeader.get().orElse(""))) {
                            respondStvnBinary(
                                exchange,
                                200,
                                RepoApiWireCodec.encodeDryRunVerdictBinary(new DryRunVerdict(true, projected, List.of()))
                            );
                        } else {
                            respondStvnBinary(
                                exchange,
                                201,
                                RepoApiWireCodec.encodeSchemaCatalogEntryBinary(projected)
                            );
                        }
                    }
                    case "IDEMPOTENT_200" -> respondStvnBinary(
                        exchange,
                        200,
                        RepoApiWireCodec.encodeDryRunVerdictBinary(new DryRunVerdict(false, projected, List.of()))
                    );
                    case "CONFLICT_409" -> {
                        SchemaConflictDetail detail = new SchemaConflictDetail(
                            ConflictKind.SCHEMA_CONFLICT,
                            "orders.commerce.stvn_d",
                            "commerce",
                            flatArtifact.casHash(),
                            OffsetDateTime.of(2026, 12, 24, 10, 0, 0, 0, ZoneOffset.UTC),
                            modularArtifact.canonicalSchemaName(),
                            modularArtifact.casHash()
                        );
                        respondStvnBinary(
                            exchange,
                            409,
                            RepoApiWireCodec.encodeErrorEnvelopeBinary(
                                new RepoErrorEnvelope.Conflict(new ConflictError.SchemaConflict(detail))
                            )
                        );
                    }
                    case "REJECTED_422" -> respondStvnBinary(
                        exchange,
                        422,
                        RepoApiWireCodec.encodeErrorEnvelopeBinary(
                            new RepoErrorEnvelope.ValidationFailed(List.of(
                                CompileDiagnostic.unlocated(
                                    "E031",
                                    "ERR_INVALID_SUPERSEDES_LINEAGE",
                                    "Referenced predecessor CAS hash does not exist in domain 'commerce'."
                                )
                            ))
                        )
                    );
                    default -> exchange.sendResponseHeaders(500, -1);
                }
            });
            server.start();
            int port = server.getAddress().getPort();

            StvnRegistryProfile localProfile = new StvnRegistryProfile(
                "local-sandbox",
                "Local Sandbox",
                ProfileScope.IDE_APPLICATION,
                ProfileEnvironmentTier.LOCAL_SANDBOX,
                "http://127.0.0.1:" + port,
                AuthMode.NONE,
                Optional.empty(),
                3_000,
                5_000
            );
            StvnRegistryProfile prodProfile = new StvnRegistryProfile(
                "loopback-prod",
                "Loopback Production",
                ProfileScope.PROJECT_SHARED,
                ProfileEnvironmentTier.PRODUCTION,
                "http://127.0.0.1:" + port,
                AuthMode.API_TOKEN,
                Optional.of("commerce"),
                3_000,
                5_000
            );

            StvnRegistryProfileManager manager = StvnRegistryProfileManager.getInstance(getProject());
            manager.applySettings(
                List.of(localProfile, prodProfile),
                "local-sandbox",
                false,
                Map.of("loopback-prod", Optional.of("stvn_prod_secret_token"))
            );

            StvnPublishWorkflowCoordinator coordinator = StvnPublishWorkflowCoordinator.getInstance(getProject());

            // Verify flat .stvn_d dialog preserves '//' comment in preview
            StvnPrePublishReviewDialog flatDialog = new StvnPrePublishReviewDialog(
                getProject(),
                flatArtifact,
                manager,
                coordinator.inFlightGuard(),
                coordinator,
                Optional.empty()
            );
            try {
                assertTrue(flatDialog.getSourcePreviewText().contains("// Preserved flat header comment"));
                assertFalse(flatDialog.isSourcePreviewExpanded());
                flatDialog.toggleSourcePreviewNow();
                assertTrue(flatDialog.isSourcePreviewExpanded());
            } finally {
                Disposer.dispose(flatDialog.getDisposable());
            }

            // Verify modular .stvn_di dialog, Strategy 0x07/0x06 table, Copy CAS Hash, dry-run verdicts, and Production gate
            StvnPrePublishReviewDialog dialog = new StvnPrePublishReviewDialog(
                getProject(),
                modularArtifact,
                manager,
                coordinator.inFlightGuard(),
                coordinator,
                Optional.empty()
            );
            try {
                assertEquals("checkout_root.commerce.stvn_d", dialog.getCanonicalSchemaNameText());
                assertEquals("commerce", dialog.getDomainText());
                assertEquals(modularArtifact.casHash(), dialog.getCasHashText());
                assertTrue(dialog.getSourcePreviewText().contains("\n  :meta {"));

                dialog.executeCopyCasHashNow();
                assertEquals(
                    modularArtifact.casHash(),
                    CopyPasteManager.getInstance().getContents(DataFlavor.stringFlavor)
                );

                ExportedTypeDigestsTableModel tableModel = dialog.getExportedTypesTableModel();
                assertTrue("Expected exported :Type rows in wire digest table", tableModel.getRowCount() > 0);
                assertEquals(4, tableModel.getColumnCount());
                for (int r = 0; r < tableModel.getRowCount(); r++) {
                    String fqni = tableModel.getValueAt(r, 0).toString();
                    String sha256 = tableModel.getValueAt(r, 2).toString();
                    String uuidV8 = tableModel.getValueAt(r, 3).toString();
                    assertTrue(fqni.startsWith(":"));
                    assertEquals(64, sha256.length());
                    assertEquals(36, uuidV8.length());
                }

                // Dry-run 201 + domain catalog candidate population (excluding self-CAS)
                dialog.refreshDryRunAndCandidatesNow();
                assertEquals("Would Create New (201)", dialog.getDryRunStatusBadgeText());
                assertEquals(Optional.of(modularArtifact.casHash()), capturedExpectedCas.get());
                assertEquals(Optional.of("true"), capturedDryRunHeader.get());
                assertEquals(
                    List.of(PRIOR_EPOCH_CAS + " \u2014 orders.commerce.stvn_d"),
                    dialog.getSupersedesCandidateItems()
                );

                // Dry-run 200 Idempotent Match
                dryRunMode.set("IDEMPOTENT_200");
                dialog.refreshDryRunAndCandidatesNow();
                assertEquals("Idempotent Match (200)", dialog.getDryRunStatusBadgeText());

                // Dry-run 409 exposes inline Compare Remote in Diff Viewer...
                dryRunMode.set("CONFLICT_409");
                dialog.refreshDryRunAndCandidatesNow();
                assertEquals("Conflict Detected (409)", dialog.getDryRunStatusBadgeText());
                assertTrue(dialog.isInlineCompareRemoteVisible());

                AtomicReference<Optional<SimpleDiffRequest>> capturedInlineDiff = new AtomicReference<>(Optional.empty());
                StvnDiffViewerLauncher.setCustomDiffPresenter(
                    Optional.of((proj, req) -> capturedInlineDiff.set(Optional.of(req)))
                );
                assertTrue(dialog.executeInlineCompareRemoteNow().isPresent());
                assertTrue(capturedInlineDiff.get().isPresent());
                DocumentContent leftRemote = (DocumentContent) capturedInlineDiff.get().get().getContents().get(0);
                assertEquals(StvnFileType.Defs.INSTANCE, leftRemote.getContentType());
                assertTrue(leftRemote.getDocument().getText().contains("// Preserved flat header comment"));

                // Dry-run 422 Lineage / Validation Rejected
                dryRunMode.set("REJECTED_422");
                dialog.refreshDryRunAndCandidatesNow();
                assertEquals("Lineage / Validation Rejected (422)", dialog.getDryRunStatusBadgeText());

                // Supersedes CAS Hash validation: malformed & self-referential disable Publish; uppercase & dropdown normalize
                dialog.setSupersedesCasText("not-a-valid-64-hex", false);
                assertFalse(dialog.isPublishActionEnabled());
                assertFalse(dialog.getValidationErrorMessage().isEmpty());

                dialog.setSupersedesCasText(modularArtifact.casHash().toUpperCase(), false);
                assertFalse(dialog.isPublishActionEnabled());
                assertTrue(dialog.getValidationErrorMessage().contains("cannot equal"));

                dialog.setSupersedesCasText(PRIOR_EPOCH_CAS.toUpperCase(), false);
                assertTrue(dialog.isPublishActionEnabled());
                assertEquals(Optional.of(PRIOR_EPOCH_CAS), dialog.getValidatedSupersedesCas());

                dialog.setSupersedesCasText(dialog.getSupersedesCandidateItems().getFirst(), false);
                assertTrue(dialog.isPublishActionEnabled());
                assertEquals(Optional.of(PRIOR_EPOCH_CAS), dialog.getValidatedSupersedesCas());

                // Production Irreversible Confirmation Gate: switching to PRODUCTION disables Publish until checked
                dryRunMode.set("CREATE_201");
                assertTrue(dialog.selectProfileById("loopback-prod", false));
                assertTrue(dialog.isProductionConfirmCheckBoxVisible());
                assertFalse(dialog.isProductionConfirmed());
                assertFalse("Production Publish button must start disabled", dialog.isPublishActionEnabled());
                assertTrue("executePublishNow must refuse when Production checkbox is unchecked",
                    dialog.executePublishNow().isEmpty());

                dialog.setProductionConfirmed(true);
                assertTrue("Checking Production confirmation must enable Publish", dialog.isPublishActionEnabled());

                // Switching away and back to Production must reset the confirmation checkbox
                assertTrue(dialog.selectProfileById("local-sandbox", false));
                assertFalse(dialog.isProductionConfirmCheckBoxVisible());
                assertTrue(dialog.selectProfileById("loopback-prod", false));
                assertFalse("Switching profiles must reset Production confirmation checkbox",
                    dialog.isProductionConfirmed());
                assertFalse(dialog.isPublishActionEnabled());

                dialog.setProductionConfirmed(true);
                assertTrue(dialog.executePublishNow().isPresent());
                assertEquals(Optional.of(PRIOR_EPOCH_CAS), capturedSupersedesCas.get());
                EmittedNotificationSnapshot publishedNotif =
                    StvnRepositoryNotificationHelper.getLastNotificationSnapshot().orElseThrow();
                assertEquals("STVN Schema Published (201 Created)", publishedNotif.title());
            } finally {
                Disposer.dispose(dialog.getDisposable());
            }

            // 3. Verify non-blocking W003 warning makes warningsPanel visible in StvnPrePublishReviewDialog
            String w003Schema = """
                {
                  :meta {
                    #name "warn_orders"
                    #domain "commerce"
                    #kind #DEFS
                  }
                  :defs {
                    :BaseQty { #unsigned #size 16 #minIncl 0 } :Int
                  }
                }
                """;
            VirtualFile warnVf = myFixture.addFileToProject("warn_orders.commerce.stvn_d", w003Schema).getVirtualFile();
            PreparedSchemaArtifact warnArtifact = evaluateReadyArtifact(warnVf);
            assertFalse("Expected W003 redundant facet warning", warnArtifact.nonBlockingWarnings().isEmpty());
            StvnPrePublishReviewDialog warnDialog = new StvnPrePublishReviewDialog(
                getProject(),
                warnArtifact,
                manager,
                coordinator.inFlightGuard(),
                coordinator,
                Optional.empty()
            );
            try {
                assertTrue(warnDialog.isWarningsPanelVisible());
                assertTrue(warnDialog.getWarningsSummaryText().contains("warn_orders.commerce.stvn_d"));
            } finally {
                Disposer.dispose(warnDialog.getDisposable());
            }
        } finally {
            server.stop(0);
        }
    }

    /**
     * Verifies {@code LOCAL_SANDBOX} fast-publish on clean {@code 201} (including XML entity escaping
     * of {@code <}, {@code >}, {@code &}, {@code Copy CAS Hash}, {@code Copy CAS URI}, and Phase 5C
     * {@code Open in Remote Browser} hook), {@code 202 IndexingDeferred} advisory warning balloon,
     * per-file duplicate-click submission locking, and automatic {@code 409} fallback to
     * {@link StvnConflictResolutionDialog}.
     *
     * @throws Exception if loopback Pure-STVN server startup fails
     */
    public void testLocalSandboxFastPathDuplicateLockEscapedReceiptsAndAutomatic409Fallback() throws Exception {
        Path repoFixtures = resolveSharedFixturesRepositoryDir();
        VirtualFile ordersVf = copyFixtureIntoProject(
            repoFixtures.resolve("valid/orders.commerce.stvn_d"),
            "orders.commerce.stvn_d"
        );
        PreparedSchemaArtifact ordersArtifact = evaluateReadyArtifact(ordersVf);

        AtomicReference<String> serverBehavior = new AtomicReference<>("FAST_201");
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            server.createContext("/api/v1/schemas", exchange -> {
                SchemaCatalogEntry entry = new SchemaCatalogEntry(
                    ordersArtifact.canonicalSchemaName(),
                    ordersArtifact.domain(),
                    ordersArtifact.casHash(),
                    Optional.empty(),
                    OffsetDateTime.of(2026, 12, 24, 16, 0, 0, 0, ZoneOffset.UTC),
                    0
                );
                switch (serverBehavior.get()) {
                    case "FAST_201" -> respondStvnBinary(
                        exchange,
                        201,
                        RepoApiWireCodec.encodeSchemaCatalogEntryBinary(entry)
                    );
                    case "DEFERRED_202" -> respondStvnBinary(
                        exchange,
                        202,
                        RepoApiWireCodec.encodeSchemaCatalogEntryBinary(entry)
                    );
                    case "CONFLICT_409" -> {
                        SchemaConflictDetail conflict = new SchemaConflictDetail(
                            ConflictKind.SCHEMA_CONFLICT,
                            ordersArtifact.canonicalSchemaName(),
                            ordersArtifact.domain(),
                            PRIOR_EPOCH_CAS,
                            OffsetDateTime.of(2026, 12, 24, 9, 0, 0, 0, ZoneOffset.UTC),
                            ordersArtifact.canonicalSchemaName(),
                            ordersArtifact.casHash()
                        );
                        respondStvnBinary(
                            exchange,
                            409,
                            RepoApiWireCodec.encodeErrorEnvelopeBinary(
                                new RepoErrorEnvelope.Conflict(new ConflictError.SchemaConflict(conflict))
                            )
                        );
                    }
                    default -> exchange.sendResponseHeaders(500, -1);
                }
            });
            server.start();
            int port = server.getAddress().getPort();

            // Profile name deliberately includes '<', '>', '&' to prove XML entity escaping in receipt HTML
            StvnRegistryProfile unsafeNamedLocal = new StvnRegistryProfile(
                "local-sandbox",
                "Local <Sandbox> & \"Dev\"",
                ProfileScope.IDE_APPLICATION,
                ProfileEnvironmentTier.LOCAL_SANDBOX,
                "http://127.0.0.1:" + port,
                AuthMode.NONE,
                Optional.empty(),
                3_000,
                5_000
            );
            StvnRegistryProfileManager.getInstance(getProject()).applySettings(
                List.of(unsafeNamedLocal),
                "local-sandbox",
                true,
                Map.of()
            );

            StvnPublishWorkflowCoordinator coordinator = StvnPublishWorkflowCoordinator.getInstance(getProject());
            AtomicReference<Optional<SchemaCatalogEntry>> browserLaunchedEntry =
                new AtomicReference<>(Optional.empty());
            coordinator.setRemoteBrowserLauncher(
                Optional.of((proj, prof, entry) -> browserLaunchedEntry.set(Optional.of(entry)))
            );

            // 1. Per-file duplicate-click submission lock blocks concurrent invocation on the same file
            StvnInFlightPublishGuard.Lease heldLease =
                coordinator.inFlightGuard().tryAcquire(ordersVf.getPath()).orElseThrow();
            try {
                assertTrue(coordinator.inFlightGuard().isInFlight(ordersVf.getPath()));
                new PublishSchemaAction().actionPerformed(createActionEventForFile(ordersVf));
                EmittedNotificationSnapshot lockedNotif =
                    StvnRepositoryNotificationHelper.getLastNotificationSnapshot().orElseThrow();
                assertEquals("Publication Already in Progress", lockedNotif.title());
                assertEquals(NotificationType.WARNING, lockedNotif.type());
            } finally {
                heldLease.close();
            }

            // 2. Lease released -> LOCAL_SANDBOX fast-path publishes directly without opening Review Dialog
            StvnRepositoryNotificationHelper.clearLastNotificationSnapshot();
            AtomicReference<Boolean> reviewOpenedUnexpectedly = new AtomicReference<>(false);
            coordinator.setReviewDialogTestPresenter(Optional.of(dlg -> {
                reviewOpenedUnexpectedly.set(true);
                Disposer.dispose(dlg.getDisposable());
            }));

            new PublishSchemaAction().actionPerformed(createActionEventForFile(ordersVf));
            assertFalse("Clean 201 fast-path must skip modal Review Dialog", reviewOpenedUnexpectedly.get());

            EmittedNotificationSnapshot createdReceipt =
                StvnRepositoryNotificationHelper.getLastNotificationSnapshot().orElseThrow();
            assertEquals("STVN Schema Published (201 Created)", createdReceipt.title());
            assertEquals(NotificationType.INFORMATION, createdReceipt.type());
            assertFalse("Receipt HTML must escape raw '<Sandbox>'",
                createdReceipt.htmlContent().contains("<Sandbox>"));
            assertTrue("Receipt HTML must contain escaped '&lt;Sandbox&gt; &amp;'",
                createdReceipt.htmlContent().contains("&lt;Sandbox&gt; &amp;"));
            assertEquals(
                "Expected Copy CAS Hash, Copy CAS URI, and Open in Remote Browser actions",
                3,
                createdReceipt.actions().size()
            );

            // Invoke Copy CAS URI and Open in Remote Browser actions
            createdReceipt.actions().get(1).actionPerformed(createNotificationEvent(ordersVf, createdReceipt));
            assertEquals(
                "http://127.0.0.1:" + port + "/api/v1/schemas/cas/" + ordersArtifact.casHash(),
                CopyPasteManager.getInstance().getContents(DataFlavor.stringFlavor)
            );
            createdReceipt.actions().get(2).actionPerformed(createNotificationEvent(ordersVf, createdReceipt));
            assertTrue(browserLaunchedEntry.get().isPresent());
            assertEquals(
                "commerce",
                StvnWorkspaceRegistryState.getInstance(getProject()).getLastBrowserDomainFilter()
            );

            // 3. HTTP 202 IndexingDeferred renders advisory WARNING balloon
            serverBehavior.set("DEFERRED_202");
            StvnRepositoryNotificationHelper.clearLastNotificationSnapshot();
            new PublishSchemaAction().actionPerformed(createActionEventForFile(ordersVf));
            EmittedNotificationSnapshot deferredReceipt =
                StvnRepositoryNotificationHelper.getLastNotificationSnapshot().orElseThrow();
            assertEquals("STVN Schema CAS Durable, Index Pending (202 Accepted)", deferredReceipt.title());
            assertEquals(NotificationType.WARNING, deferredReceipt.type());

            // 4. HTTP 409 Conflict during fast-path automatically routes to StvnConflictResolutionDialog
            serverBehavior.set("CONFLICT_409");
            AtomicReference<Optional<SealedConflictState>> capturedConflict =
                new AtomicReference<>(Optional.empty());
            coordinator.setConflictDialogTestPresenter(Optional.of(conflictDlg -> {
                try {
                    capturedConflict.set(Optional.of(conflictDlg.getActiveConflictState()));
                } finally {
                    Disposer.dispose(conflictDlg.getDisposable());
                }
            }));

            new PublishSchemaAction().actionPerformed(createActionEventForFile(ordersVf));
            assertTrue("Fast-path 409 must automatically open Conflict Resolution Dialog",
                capturedConflict.get().isPresent());
            assertInstanceOf(capturedConflict.get().get(), SealedConflictState.RightSchema.class);
        } finally {
            server.stop(0);
        }
    }

    /**
     * Verifies Phase 5D Findings 2, 4, and 5 end-to-end:
     * (1) opening and cancelling {@link StvnPrePublishReviewDialog} does not silently pin
     * {@code "local-sandbox"} into an unpinned workspace;
     * (2) adding {@code registry-2} ({@code Local Production Sim}) in {@link StvnRegistrySettingsConfigurable}
     * and applying settings causes {@link StvnPrePublishReviewDialog} to default directly to
     * {@code Local Production Sim};
     * (3) {@code Supersedes CAS Hash (optional):} renders in {@link Font#MONOSPACED} at full column width
     * ({@code >= JBUI.scale(480)} preferred, {@code >= JBUI.scale(450)} laid out); and
     * (4) {@code HTTP 403 DomainForbidden} emits a single non-duplicated Simplified Technical English
     * sentence across both inline review submission errors and {@code LOCAL_SANDBOX} fast-path balloons.
     *
     * @throws Exception if loopback Pure-STVN server startup fails
     */
    public void testStageBSmokeActiveProfileSyncNonMutatingOpenSupersedesWidthAnd403Deduplication()
        throws Exception {
        String invoicesSource = """
            {
              :meta {
                #name "invoices"
                #domain "billing"
                #kind #DEFS
              }
              :defs {
                :InvoiceAmountCents { #unsigned #size 64 } :Int
              }
            }
            """;
        VirtualFile invoicesVf = myFixture.addFileToProject("invoices.billing.stvn_d", invoicesSource)
            .getVirtualFile();
        PreparedSchemaArtifact invoicesArt = evaluateReadyArtifact(invoicesVf);

        StvnRegistryProfileManager manager = StvnRegistryProfileManager.getInstance(getProject());
        StvnPublishWorkflowCoordinator coordinator = StvnPublishWorkflowCoordinator.getInstance(getProject());
        StvnWorkspaceRegistryState ws = StvnWorkspaceRegistryState.getInstance(getProject());

        // 1. Stage A: Opening and disposing Pre-Publish Review without switching profiles must leave workspace unpinned ("")
        assertEquals("", ws.getActiveProfileId());
        StvnPrePublishReviewDialog stageADialog = new StvnPrePublishReviewDialog(
            getProject(),
            invoicesArt,
            manager,
            coordinator.inFlightGuard(),
            coordinator,
            Optional.empty()
        );
        try {
            assertEquals("local-sandbox", stageADialog.getSelectedProfile().orElseThrow().id());
            assertEquals(
                "Merely opening Pre-Publish Review must not overwrite unpinned '' workspace activeProfileId",
                "",
                ws.getActiveProfileId()
            );
        } finally {
            Disposer.dispose(stageADialog.getDisposable());
        }

        // 2. Start loopback server returning canonical 403 DomainForbiddenError for 'jim-publisher' on domain 'billing'
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            DomainForbiddenError serverForbidden = new DomainForbiddenError(
                "jim-publisher",
                "billing",
                List.of("commerce", "gaming"),
                "Principal 'jim-publisher' is not authorized to publish schemas in domain 'billing'."
            );
            server.createContext("/api/v1/schemas", exchange -> {
                String method = exchange.getRequestMethod();
                String path = exchange.getRequestURI().getPath();
                if ("GET".equals(method) && "/api/v1/schemas".equals(path)) {
                    respondStvnBinary(
                        exchange,
                        200,
                        RepoApiWireCodec.encodeCatalogPageBinary(new CatalogPage(List.of(), 0, 100, 0))
                    );
                    return;
                }
                respondStvnBinary(
                    exchange,
                    403,
                    RepoApiWireCodec.encodeErrorEnvelopeBinary(new RepoErrorEnvelope.DomainForbidden(serverForbidden))
                );
            });
            server.start();
            int port = server.getAddress().getPort();

            // 3. Stage B: Configure 'registry-2' ('Local Production Sim', PROJECT_SHARED, PRODUCTION, API_TOKEN) via Settings
            StvnRegistrySettingsConfigurable configurable = new StvnRegistrySettingsConfigurable(getProject());
            try {
                configurable.createComponent();
                configurable.reset();

                StvnRegistryProfile localSandbox = new StvnRegistryProfile(
                    "local-sandbox",
                    "Local Sandbox",
                    ProfileScope.IDE_APPLICATION,
                    ProfileEnvironmentTier.LOCAL_SANDBOX,
                    "http://127.0.0.1:" + port,
                    AuthMode.NONE,
                    Optional.empty(),
                    3_000,
                    5_000
                );
                StvnRegistryProfile localProdSim = new StvnRegistryProfile(
                    "registry-2",
                    "Local Production Sim",
                    ProfileScope.PROJECT_SHARED,
                    ProfileEnvironmentTier.PRODUCTION,
                    "http://127.0.0.1:" + port,
                    AuthMode.API_TOKEN,
                    Optional.empty(),
                    3_000,
                    5_000
                );
                configurable.setEditedProfiles(List.of(localSandbox, localProdSim));
                configurable.setActiveProfileSelection("registry-2");
                configurable.setDraftBearerToken("registry-2", Optional.of("tok_jim_publisher_123"));
                configurable.apply();
                assertFalse(configurable.isModified());
            } finally {
                configurable.disposeUIResources();
            }

            // 4. Open Pre-Publish Review -> must default directly to 'Local Production Sim' ('registry-2')
            StvnPrePublishReviewDialog stageBDialog = new StvnPrePublishReviewDialog(
                getProject(),
                invoicesArt,
                manager,
                coordinator.inFlightGuard(),
                coordinator,
                Optional.of(PRIOR_EPOCH_CAS)
            );
            try {
                assertEquals("registry-2", stageBDialog.getSelectedProfile().orElseThrow().id());
                assertEquals("Local Production Sim", stageBDialog.getSelectedProfile().orElseThrow().name());
                assertTrue(stageBDialog.isProductionConfirmCheckBoxVisible());

                // Finding 4: Verify Supersedes CAS Hash preferred & laid-out width and monospace editor font
                assertTrue(
                    "Supersedes CAS Hash preferred width must be >= JBUI.scale(480), got: "
                        + stageBDialog.getSupersedesComboPreferredWidth(),
                    stageBDialog.getSupersedesComboPreferredWidth() >= JBUI.scale(480)
                );
                assertEquals(Font.MONOSPACED, stageBDialog.getSupersedesEditorFontFamily());
                stageBDialog.layoutDialogForTest(JBUI.scale(760), JBUI.scale(560));
                assertTrue(
                    "Supersedes CAS Hash laid-out width must stretch >= JBUI.scale(450), got: "
                        + stageBDialog.getSupersedesComboActualWidth(),
                    stageBDialog.getSupersedesComboActualWidth() >= JBUI.scale(450)
                );

                // Finding 5: Dry-run 403 + Live publish 403 must render single non-duplicated STE sentence
                stageBDialog.refreshDryRunAndCandidatesNow();
                assertEquals("Unauthorized / Domain Forbidden (401/403)", stageBDialog.getDryRunStatusBadgeText());

                stageBDialog.setProductionConfirmed(true);
                Optional<PublishOutcome> outcomeOpt = stageBDialog.executePublishNow();
                assertTrue(outcomeOpt.isPresent());
                assertInstanceOf(outcomeOpt.get(), PublishOutcome.DomainForbidden.class);
                assertEquals(
                    "Principal 'jim-publisher' is not authorized to publish schemas in domain 'billing'.",
                    stageBDialog.getSubmissionErrorText()
                );
            } finally {
                Disposer.dispose(stageBDialog.getDisposable());
            }

            // 5. Verify LOCAL_SANDBOX fast-path 403 notification balloon is also non-duplicated
            ws.setActiveProfileId("local-sandbox");
            ws.setLocalFastPublishOnClean201(true);
            StvnPendingLineageService.getInstance(getProject()).clearAll();
            StvnRepositoryNotificationHelper.clearLastNotificationSnapshot();

            new PublishSchemaAction().actionPerformed(createActionEventForFile(invoicesVf));
            EmittedNotificationSnapshot fast403 =
                StvnRepositoryNotificationHelper.getLastNotificationSnapshot().orElseThrow();
            assertEquals("STVN Registry Domain Forbidden (403)", fast403.title());
            assertEquals(NotificationType.ERROR, fast403.type());
            assertFalse(
                "Fast-path 403 balloon must not duplicate Principal clause: " + fast403.htmlContent(),
                fast403.htmlContent().contains(": Principal")
            );
            assertEquals(
                fast403.htmlContent().indexOf("jim-publisher"),
                fast403.htmlContent().lastIndexOf("jim-publisher")
            );
        } finally {
            manager.credentialStore().deleteBearerToken("registry-2");
            server.stop(0);
        }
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

    private AnActionEvent createActionEventForFile(VirtualFile file) {
        var ctx = SimpleDataContext.builder()
            .add(CommonDataKeys.PROJECT, getProject())
            .add(CommonDataKeys.VIRTUAL_FILE, file)
            .build();
        return TestActionEvent.createTestEvent(ctx);
    }

    private AnActionEvent createNotificationEvent(VirtualFile file, EmittedNotificationSnapshot snapshot) {
        var builder = SimpleDataContext.builder()
            .add(CommonDataKeys.PROJECT, getProject())
            .add(CommonDataKeys.VIRTUAL_FILE, file);
        snapshot.notification().ifPresent(n -> builder.add(Notification.KEY, n));
        AnAction first = snapshot.actions().getFirst();
        return TestActionEvent.createTestEvent(first, builder.build());
    }

    private void resetRegistryAndWorkflowState() {
        StvnApplicationRegistries.getInstance().noStateLoaded();
        StvnProjectRegistries.getInstance(getProject()).setProfiles(List.of());
        StvnWorkspaceRegistryState ws = StvnWorkspaceRegistryState.getInstance(getProject());
        ws.setActiveProfileId("");
        ws.setLocalFastPublishOnClean201(false);
        ws.setLastBrowserDomainFilter("");
        StvnPendingLineageService.getInstance(getProject()).clearAll();
        StvnPublishWorkflowCoordinator.getInstance(getProject()).resetTestHooks();
        StvnDiffViewerLauncher.setCustomDiffPresenter(Optional.empty());
        StvnRepositoryNotificationHelper.clearLastNotificationSnapshot();
    }

    private static void respondStvnBinary(HttpExchange exchange, int status, byte[] body) throws IOException {
        exchange.getResponseHeaders().set(
            RepoHttpHeaders.CONTENT_TYPE,
            RepoMediaTypes.APPLICATION_STVN_BIN_PROTO_1
        );
        exchange.sendResponseHeaders(status, body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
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
