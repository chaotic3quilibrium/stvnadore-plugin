package org.stvnadore.plugin.repository;

import com.intellij.diff.contents.DocumentContent;
import com.intellij.diff.requests.SimpleDiffRequest;
import com.intellij.notification.NotificationType;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.LightVirtualFile;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.jspecify.annotations.NullMarked;
import org.stvnadore.plugin.StvnFileType;
import org.stvnadore.plugin.repository.StvnConflictResolutionDialog.SealedConflictState;
import org.stvnadore.plugin.repository.StvnDiffViewerLauncher.RemoteCasDiffOutcome;
import org.stvnadore.plugin.repository.StvnRepositoryNotificationHelper.EmittedNotificationSnapshot;
import org.stvnadore.plugin.settings.ProfileEnvironmentTier;
import org.stvnadore.plugin.settings.ProfileScope;
import org.stvnadore.plugin.settings.StvnApplicationRegistries;
import org.stvnadore.plugin.settings.StvnProjectRegistries;
import org.stvnadore.plugin.settings.StvnRegistryProfile;
import org.stvnadore.plugin.settings.StvnRegistryProfileManager;
import org.stvnadore.plugin.settings.StvnWorkspaceRegistryState;
import org.stvnadore.repository.client.SandboxRebindOutcome;
import org.stvnadore.repository.codec.RepoApiWireCodec;
import org.stvnadore.repository.codec.RepoHttpHeaders;
import org.stvnadore.repository.codec.RepoMediaTypes;
import org.stvnadore.repository.protocol.AliasConflictDetail;
import org.stvnadore.repository.protocol.AuthMode;
import org.stvnadore.repository.protocol.ConflictError;
import org.stvnadore.repository.protocol.ConflictKind;
import org.stvnadore.repository.protocol.DomainForbiddenError;
import org.stvnadore.repository.protocol.RepoErrorEnvelope;
import org.stvnadore.repository.protocol.SandboxRebindReceipt;
import org.stvnadore.repository.protocol.SchemaCatalogEntry;
import org.stvnadore.repository.protocol.SchemaConflictDetail;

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
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Platform verification suite covering {@link StvnConflictResolutionDialog} exhaustive
 * {@code #Right :SchemaConflictDetail} vs. {@code #Left :AliasConflictDetail} handling,
 * public OpenAPI {@link StvnDiffViewerLauncher} side-by-side {@link SimpleDiffRequest}
 * construction from live {@code GET /api/v1/schemas/cas/{existingCasHash}} (including
 * {@code TamperedPayloadRejected} fail-closed blocking), authoritative schema workspace /
 * {@link LightVirtualFile} navigation, and live loopback {@code PUT /api/v1/sandbox/schemas/{name}}
 * {@code If-Match-CAS} draft rebinding ({@code 200 Rebound} + {@code 409 StaleCasPrecondition}
 * in-place refresh) ({@code US-PUB-13} AC 1–3).
 */
@NullMarked
public final class StvnConflictDiffAndSandboxRebindTest extends BasePlatformTestCase {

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
     * Verifies {@code #Right :SchemaConflictDetail} side-by-side public {@code DiffManager}
     * request construction, fail-closed {@code TamperedPayloadRejected} blocking, and live
     * {@code LOCAL_SANDBOX} {@code If-Match-CAS} draft rebinding across a {@code 409 StaleCasPrecondition}
     * concurrent race followed by a {@code 200 Rebound} success receipt.
     *
     * @throws Exception if loopback Pure-STVN server startup fails
     */
    public void testRightSchemaConflictPublicDiffTamperBlockStaleRefreshAndSandboxRebind() throws Exception {
        Path repoFixtures = resolveSharedFixturesRepositoryDir();
        String remoteDraftV1Source = Files.readString(
            repoFixtures.resolve("valid/orders.commerce.stvn_d"),
            StandardCharsets.UTF_8
        );
        VirtualFile remoteV1Temp = myFixture.addFileToProject("remote_v1/orders.commerce.stvn_d", remoteDraftV1Source)
            .getVirtualFile();
        PreparedSchemaArtifact remoteV1Art = evaluateReadyArtifact(remoteV1Temp);

        String remoteDraftV2Source = remoteDraftV1Source + "\n// Concurrent peer update in sandbox\n";
        // Modify a type bound so remoteDraftV2 has a distinct canonical flattened CAS hash!
        String distinctRemoteV2Source = """
            {
              :meta {
                #name "orders"
                #domain "commerce"
                #kind #DEFS
              }
              :defs {
                :OrderCount { #unsigned #size 32 } :Int
              }
            }
            """;
        VirtualFile remoteV2Temp = myFixture.addFileToProject("remote_v2/orders.commerce.stvn_d", distinctRemoteV2Source)
            .getVirtualFile();
        PreparedSchemaArtifact remoteV2Art = evaluateReadyArtifact(remoteV2Temp);

        String localCandidateSource = """
            {
              :meta {
                #name "orders"
                #domain "commerce"
                #kind #DEFS
              }
              :defs {
                :OrderCount { #unsigned #size 64 } :Int
                :PriorityFlag :Boolean
              }
            }
            """;
        VirtualFile localCandidateVf = myFixture.addFileToProject("local/orders.commerce.stvn_d", localCandidateSource)
            .getVirtualFile();
        PreparedSchemaArtifact localArt = evaluateReadyArtifact(localCandidateVf);

        assertFalse(remoteV1Art.casHash().equals(remoteV2Art.casHash()));
        assertFalse(remoteV2Art.casHash().equals(localArt.casHash()));

        AtomicBoolean tamperRemotePayload = new AtomicBoolean(false);
        AtomicReference<String> currentServerCas = new AtomicReference<>(remoteV2Art.casHash());
        AtomicReference<Optional<String>> lastReceivedIfMatchCas = new AtomicReference<>(Optional.empty());

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            server.createContext("/api/v1/schemas/cas/", exchange -> {
                String path = exchange.getRequestURI().getPath();
                String requestedHash = path.substring(path.lastIndexOf('/') + 1);
                String bodyText;
                if (tamperRemotePayload.get()) {
                    bodyText = localCandidateSource;
                } else if (requestedHash.equals(remoteV1Art.casHash())) {
                    bodyText = remoteDraftV1Source;
                } else {
                    bodyText = distinctRemoteV2Source;
                }
                byte[] bytes = bodyText.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set(
                    RepoHttpHeaders.CONTENT_TYPE,
                    RepoMediaTypes.APPLICATION_STVN_UTF8
                );
                exchange.getResponseHeaders().set(RepoHttpHeaders.X_STVN_DOCUMENT_CAS, requestedHash);
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
                exchange.close();
            });

            server.createContext("/api/v1/sandbox/schemas/", exchange -> {
                String ifMatch = exchange.getRequestHeaders().getFirst(RepoHttpHeaders.IF_MATCH_CAS);
                lastReceivedIfMatchCas.set(Optional.ofNullable(ifMatch));

                if (!currentServerCas.get().equals(ifMatch)) {
                    SchemaConflictDetail staleDetail = new SchemaConflictDetail(
                        ConflictKind.STALE_SANDBOX_CAS,
                        "orders.commerce.stvn_d",
                        "commerce",
                        currentServerCas.get(),
                        OffsetDateTime.of(2026, 12, 24, 17, 10, 0, 0, ZoneOffset.UTC),
                        localArt.canonicalSchemaName(),
                        localArt.casHash()
                    );
                    respondStvnBinary(
                        exchange,
                        409,
                        RepoApiWireCodec.encodeErrorEnvelopeBinary(
                            new RepoErrorEnvelope.Conflict(new ConflictError.SchemaConflict(staleDetail))
                        )
                    );
                    return;
                }

                String previousCas = currentServerCas.get();
                currentServerCas.set(localArt.casHash());
                SchemaCatalogEntry updated = new SchemaCatalogEntry(
                    localArt.canonicalSchemaName(),
                    localArt.domain(),
                    localArt.casHash(),
                    Optional.empty(),
                    OffsetDateTime.of(2026, 12, 24, 17, 15, 0, 0, ZoneOffset.UTC),
                    0
                );
                SandboxRebindReceipt receipt = new SandboxRebindReceipt(updated, previousCas, List.of());
                respondStvnBinary(
                    exchange,
                    200,
                    RepoApiWireCodec.encodeSandboxRebindReceiptBinary(receipt)
                );
            });
            server.start();
            int port = server.getAddress().getPort();

            StvnRegistryProfile sandboxProfile = new StvnRegistryProfile(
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
            StvnRegistryProfile stagingProfile = new StvnRegistryProfile(
                "team-staging",
                "Team Staging",
                ProfileScope.PROJECT_SHARED,
                ProfileEnvironmentTier.STAGING,
                "http://127.0.0.1:" + port,
                AuthMode.NONE,
                Optional.empty(),
                3_000,
                5_000
            );

            StvnRegistryProfileManager manager = StvnRegistryProfileManager.getInstance(getProject());
            StvnPublishWorkflowCoordinator coordinator = StvnPublishWorkflowCoordinator.getInstance(getProject());

            SchemaConflictDetail initialConflict = new SchemaConflictDetail(
                ConflictKind.SCHEMA_CONFLICT,
                "orders.commerce.stvn_d",
                "commerce",
                remoteV1Art.casHash(),
                OffsetDateTime.of(2026, 12, 24, 17, 0, 0, 0, ZoneOffset.UTC),
                localArt.canonicalSchemaName(),
                localArt.casHash()
            );

            // Verify IMMUTABLE STAGING profile hides/disables sandbox rebind while keeping Evolve Epoch visible
            StvnConflictResolutionDialog immutableDialog = new StvnConflictResolutionDialog(
                getProject(),
                localArt,
                stagingProfile,
                manager.credentialStore(),
                Optional.empty(),
                new SealedConflictState.RightSchema(initialConflict),
                coordinator.inFlightGuard(),
                ignored -> {
                }
            );
            try {
                assertFalse("STAGING profile must disable sandbox draft rebind",
                    immutableDialog.isSandboxRebindEnabled());
                assertTrue(immutableDialog.isEvolveEpochVisible());
                assertFalse(immutableDialog.isNavigateAuthoritativeVisible());
            } finally {
                Disposer.dispose(immutableDialog.getDisposable());
            }

            // Open LOCAL_SANDBOX conflict dialog seeing remoteV1Art.casHash() while server already moved to remoteV2Art
            StvnConflictResolutionDialog dialog = new StvnConflictResolutionDialog(
                getProject(),
                localArt,
                sandboxProfile,
                manager.credentialStore(),
                Optional.empty(),
                new SealedConflictState.RightSchema(initialConflict),
                coordinator.inFlightGuard(),
                ignored -> {
                }
            );
            try {
                assertEquals("STVN Schema Name Conflict (HTTP 409)", dialog.getConflictTitleText());
                assertTrue(dialog.isSandboxRebindEnabled());
                assertTrue(dialog.getStructuredDetailsText().contains(remoteV1Art.casHash()));

                // 1. Compare in Diff Viewer constructs public SimpleDiffRequest over StvnFileType.Defs.INSTANCE
                AtomicReference<Optional<SimpleDiffRequest>> capturedDiff = new AtomicReference<>(Optional.empty());
                StvnDiffViewerLauncher.setCustomDiffPresenter(
                    Optional.of((proj, req) -> capturedDiff.set(Optional.of(req)))
                );

                RemoteCasDiffOutcome diffOut = dialog.executeCompareInDiffNow();
                assertInstanceOf(diffOut, RemoteCasDiffOutcome.Opened.class);
                SimpleDiffRequest req = capturedDiff.get().orElseThrow();
                assertEquals(2, req.getContents().size());
                DocumentContent remotePane = (DocumentContent) req.getContents().get(0);
                DocumentContent localPane = (DocumentContent) req.getContents().get(1);
                assertEquals(StvnFileType.Defs.INSTANCE, remotePane.getContentType());
                assertEquals(StvnFileType.Defs.INSTANCE, localPane.getContentType());
                assertEquals(
                    remoteDraftV1Source.replace("\r\n", "\n"),
                    remotePane.getDocument().getText()
                );
                assertEquals(
                    localArt.publishableSource().replace("\r\n", "\n"),
                    localPane.getDocument().getText()
                );

                // 2. Tampered server payload is blocked cryptographically before DiffManager can open
                capturedDiff.set(Optional.empty());
                tamperRemotePayload.set(true);
                RemoteCasDiffOutcome tamperedOut = dialog.executeCompareInDiffNow();
                assertInstanceOf(tamperedOut, RemoteCasDiffOutcome.Failed.class);
                assertTrue(((RemoteCasDiffOutcome.Failed) tamperedOut).tampered());
                assertTrue("Tampered payload must never open DiffManager", capturedDiff.get().isEmpty());
                assertTrue(dialog.getInlineErrorBannerText().contains("Blocked tampered remote schema payload"));
                tamperRemotePayload.set(false);

                // 3. First sandbox rebind sends stale If-Match-CAS (V1) -> 409 #STALE_SANDBOX_CAS refreshes dialog in-place to V2
                Optional<SandboxRebindOutcome> staleAttempt = dialog.executeSandboxRebindNow();
                assertTrue(staleAttempt.isPresent());
                assertInstanceOf(staleAttempt.get(), SandboxRebindOutcome.StaleCasPrecondition.class);
                assertEquals(Optional.of(remoteV1Art.casHash()), lastReceivedIfMatchCas.get());
                assertEquals("Stale Local Sandbox Precondition (HTTP 409)", dialog.getConflictTitleText());
                assertTrue("Dialog must refresh in-place to newer remoteV2 CAS hash",
                    dialog.getStructuredDetailsText().contains(remoteV2Art.casHash()));

                // 4. Author diffs against refreshed V2 CAS and confirms rebind -> 200 Rebound receipt balloon!
                RemoteCasDiffOutcome refreshedDiff = dialog.executeCompareInDiffNow();
                assertInstanceOf(refreshedDiff, RemoteCasDiffOutcome.Opened.class);

                Optional<SandboxRebindOutcome> reboundAttempt = dialog.executeSandboxRebindNow();
                assertTrue(reboundAttempt.isPresent());
                assertInstanceOf(reboundAttempt.get(), SandboxRebindOutcome.Rebound.class);
                assertEquals(Optional.of(remoteV2Art.casHash()), lastReceivedIfMatchCas.get());

                EmittedNotificationSnapshot rebindReceipt =
                    StvnRepositoryNotificationHelper.getLastNotificationSnapshot().orElseThrow();
                assertEquals("Local Sandbox Draft Replaced (200 OK)", rebindReceipt.title());
                assertEquals(NotificationType.INFORMATION, rebindReceipt.type());
                assertTrue(rebindReceipt.htmlContent().contains(localArt.casHash()));
                assertTrue(rebindReceipt.htmlContent().contains(remoteV2Art.casHash()));
            } finally {
                Disposer.dispose(dialog.getDisposable());
            }
        } finally {
            server.stop(0);
        }
    }

    /**
     * Verifies {@code #Left :AliasConflictDetail} (1:1 Nominal Bijectivity Violation) presentation
     * and {@code Navigate to Existing Authoritative Schema} across both local workspace files and
     * remote-only verified read-only {@link LightVirtualFile} editors.
     *
     * @throws Exception if loopback server startup fails
     */
    public void testLeftAliasConflictPresentationAndLocalOrRemoteAuthoritativeNavigation() throws Exception {
        String authoritativeRemoteSource = """
            {
              :meta {
                #name "authoritative_orders"
                #domain "commerce"
                #kind #DEFS
              }
              :defs {
                :OrderToken { #minSize 1 #maxSize 32 } :String
              }
            }
            """;
        VirtualFile seedTempVf = myFixture.addFileToProject(
            "seed_only/authoritative_orders.commerce.stvn_d",
            authoritativeRemoteSource
        ).getVirtualFile();
        PreparedSchemaArtifact authoritativeArt = evaluateReadyArtifact(seedTempVf);

        // Delete local copy first to prove remote-only verified read-only LightVirtualFile navigation
        com.intellij.openapi.application.ApplicationManager.getApplication().runWriteAction(() -> {
            try {
                seedTempVf.delete(this);
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        });

        String duplicateCandidateSource = """
            {
              :meta {
                #name "duplicate_orders"
                #domain "commerce"
                #kind #DEFS
              }
              :defs {
                :OrderToken { #minSize 1 #maxSize 32 } :String
              }
            }
            """;
        VirtualFile candidateVf = myFixture.addFileToProject(
            "candidate/duplicate_orders.commerce.stvn_d",
            duplicateCandidateSource
        ).getVirtualFile();
        PreparedSchemaArtifact candidateArt = evaluateReadyArtifact(candidateVf);

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            server.createContext("/api/v1/schemas/cas/" + authoritativeArt.casHash(), exchange -> {
                byte[] bytes = authoritativeRemoteSource.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set(
                    RepoHttpHeaders.CONTENT_TYPE,
                    RepoMediaTypes.APPLICATION_STVN_UTF8
                );
                exchange.getResponseHeaders().set(
                    RepoHttpHeaders.X_STVN_DOCUMENT_CAS,
                    authoritativeArt.casHash()
                );
                exchange.sendResponseHeaders(200, bytes.length);
                exchange.getResponseBody().write(bytes);
                exchange.close();
            });
            server.start();
            int port = server.getAddress().getPort();

            StvnRegistryProfile profile = new StvnRegistryProfile(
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
            StvnRegistryProfileManager manager = StvnRegistryProfileManager.getInstance(getProject());
            StvnPublishWorkflowCoordinator coordinator = StvnPublishWorkflowCoordinator.getInstance(getProject());

            AliasConflictDetail aliasConflict = new AliasConflictDetail(
                candidateArt.canonicalSchemaName(),
                "authoritative_orders.commerce.stvn_d",
                authoritativeArt.casHash()
            );

            // 1. Remote-only authoritative schema opens verified read-only LightVirtualFile
            StvnConflictResolutionDialog remoteNavDialog = new StvnConflictResolutionDialog(
                getProject(),
                candidateArt,
                profile,
                manager.credentialStore(),
                Optional.empty(),
                new SealedConflictState.LeftAlias(aliasConflict),
                coordinator.inFlightGuard(),
                ignored -> {
                }
            );
            try {
                assertTrue(remoteNavDialog.getConflictTitleText().contains("Nominal Alias Conflict"));
                assertFalse(remoteNavDialog.isSandboxRebindEnabled());
                assertFalse(remoteNavDialog.isEvolveEpochVisible());
                assertTrue(remoteNavDialog.isNavigateAuthoritativeVisible());

                Optional<VirtualFile> openedRemoteOpt = remoteNavDialog.executeNavigateToAuthoritativeSchemaNow();
                assertTrue(openedRemoteOpt.isPresent());
                VirtualFile openedRemote = openedRemoteOpt.get();
                assertInstanceOf(openedRemote, LightVirtualFile.class);
                assertFalse("Remote LightVirtualFile must be read-only", openedRemote.isWritable());
                assertEquals("authoritative_orders.commerce.stvn_d", openedRemote.getName());
                assertTrue(FileEditorManager.getInstance(getProject()).isFileOpen(openedRemote));
            } finally {
                Disposer.dispose(remoteNavDialog.getDisposable());
            }

            // 2. When authoritative schema exists locally in workspace, Navigate opens the workspace VirtualFile
            VirtualFile localAuthVf = myFixture.addFileToProject(
                "workspace/authoritative_orders.commerce.stvn_d",
                authoritativeRemoteSource
            ).getVirtualFile();

            StvnConflictResolutionDialog localNavDialog = new StvnConflictResolutionDialog(
                getProject(),
                candidateArt,
                profile,
                manager.credentialStore(),
                Optional.empty(),
                new SealedConflictState.LeftAlias(aliasConflict),
                coordinator.inFlightGuard(),
                ignored -> {
                }
            );
            try {
                Optional<VirtualFile> openedLocalOpt = localNavDialog.executeNavigateToAuthoritativeSchemaNow();
                assertEquals(Optional.of(localAuthVf), openedLocalOpt);
                assertTrue(FileEditorManager.getInstance(getProject()).isFileOpen(localAuthVf));
            } finally {
                Disposer.dispose(localNavDialog.getDisposable());
            }
        } finally {
            server.stop(0);
        }
    }

    /**
     * Verifies Phase 5D Finding 5 on {@link StvnConflictResolutionDialog}: when a
     * {@code LOCAL_SANDBOX} {@code If-Match-CAS} rebind receives {@code HTTP 403 DomainForbidden},
     * the inline error banner displays a single non-duplicated Simplified Technical English sentence.
     *
     * @throws Exception if loopback Pure-STVN server startup fails
     */
    public void testSandboxRebindDomainForbiddenEmitsNonDuplicatedSteBanner() throws Exception {
        String billingDraftSource = """
            {
              :meta {
                #name "invoices"
                #domain "billing"
                #kind #DEFS
              }
              :defs {
                :InvoiceTotal { #unsigned #size 64 } :Int
              }
            }
            """;
        VirtualFile candidateVf = myFixture.addFileToProject("rebind_403/invoices.billing.stvn_d", billingDraftSource)
            .getVirtualFile();
        PreparedSchemaArtifact localArt = evaluateReadyArtifact(candidateVf);

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            server.createContext("/api/v1/sandbox/schemas/", exchange -> {
                DomainForbiddenError err = new DomainForbiddenError(
                    "jim-publisher",
                    "billing",
                    List.of("commerce", "gaming"),
                    "Principal 'jim-publisher' is not authorized to rebind sandbox schemas in domain 'billing'."
                );
                respondStvnBinary(
                    exchange,
                    403,
                    RepoApiWireCodec.encodeErrorEnvelopeBinary(new RepoErrorEnvelope.DomainForbidden(err))
                );
            });
            server.start();
            int port = server.getAddress().getPort();

            StvnRegistryProfile sandboxProfile = new StvnRegistryProfile(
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
            SchemaConflictDetail conflict = new SchemaConflictDetail(
                ConflictKind.SCHEMA_CONFLICT,
                "invoices.billing.stvn_d",
                "billing",
                "a".repeat(64),
                OffsetDateTime.of(2026, 12, 24, 18, 0, 0, 0, ZoneOffset.UTC),
                localArt.canonicalSchemaName(),
                localArt.casHash()
            );

            StvnRegistryProfileManager manager = StvnRegistryProfileManager.getInstance(getProject());
            StvnPublishWorkflowCoordinator coordinator = StvnPublishWorkflowCoordinator.getInstance(getProject());
            StvnConflictResolutionDialog dialog = new StvnConflictResolutionDialog(
                getProject(),
                localArt,
                sandboxProfile,
                manager.credentialStore(),
                Optional.empty(),
                new SealedConflictState.RightSchema(conflict),
                coordinator.inFlightGuard(),
                ignored -> {
                }
            );
            try {
                Optional<SandboxRebindOutcome> outcomeOpt = dialog.executeSandboxRebindNow();
                assertTrue(outcomeOpt.isPresent());
                assertInstanceOf(outcomeOpt.get(), SandboxRebindOutcome.DomainForbidden.class);
                assertEquals(
                    "Principal 'jim-publisher' is not authorized to rebind sandbox schemas in domain 'billing'.",
                    dialog.getInlineErrorBannerText()
                );
            } finally {
                Disposer.dispose(dialog.getDisposable());
            }
        } finally {
            server.stop(0);
        }
    }

    private PreparedSchemaArtifact evaluateReadyArtifact(VirtualFile file) {
        PreFlightEvaluationOutcome outcome =
            new StvnSchemaPreFlightService().evaluate(getProject(), file, Optional.empty());
        assertInstanceOf(outcome, PreFlightEvaluationOutcome.Ready.class);
        return ((PreFlightEvaluationOutcome.Ready) outcome).artifact();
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
