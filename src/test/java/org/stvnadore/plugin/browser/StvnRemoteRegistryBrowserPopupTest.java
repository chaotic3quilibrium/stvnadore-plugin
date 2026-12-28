package org.stvnadore.plugin.browser;

import com.intellij.diff.contents.DocumentContent;
import com.intellij.diff.requests.SimpleDiffRequest;
import com.intellij.notification.Notification;
import com.intellij.notification.NotificationType;
import com.intellij.openapi.actionSystem.ActionGroup;
import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.actionSystem.impl.SimpleDataContext;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.ide.CopyPasteManager;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.LightVirtualFile;
import com.intellij.testFramework.TestActionEvent;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.stvnadore.plugin.StvnFileType;
import org.stvnadore.plugin.actions.BrowseRemoteSchemaRegistryAction;
import org.stvnadore.plugin.browser.StvnNamespaceBrowserPopup.PopupWindowBridge;
import org.stvnadore.plugin.browser.StvnRemoteRegistryBrowserPopup.RemoteBrowserContent;
import org.stvnadore.plugin.browser.StvnRemoteRegistryBrowserPopup.SaveTarget;
import org.stvnadore.plugin.repository.PreFlightEvaluationOutcome;
import org.stvnadore.plugin.repository.PreparedSchemaArtifact;
import org.stvnadore.plugin.repository.StvnDiffViewerLauncher;
import org.stvnadore.plugin.repository.StvnPendingLineageService;
import org.stvnadore.plugin.repository.StvnPrePublishReviewDialog;
import org.stvnadore.plugin.repository.StvnPublishWorkflowCoordinator;
import org.stvnadore.plugin.repository.StvnRepositoryNotificationHelper;
import org.stvnadore.plugin.repository.StvnRepositoryNotificationHelper.EmittedNotificationSnapshot;
import org.stvnadore.plugin.repository.StvnSchemaPreFlightService;
import org.stvnadore.plugin.settings.NamespaceEllipsisMode;
import org.stvnadore.plugin.settings.ProfileEnvironmentTier;
import org.stvnadore.plugin.settings.ProfileScope;
import org.stvnadore.plugin.settings.StvnApplicationRegistries;
import org.stvnadore.plugin.settings.StvnProjectRegistries;
import org.stvnadore.plugin.settings.StvnRegistryProfile;
import org.stvnadore.plugin.settings.StvnRegistryProfileManager;
import org.stvnadore.plugin.settings.StvnWorkspaceRegistryState;
import org.stvnadore.repository.codec.RepoApiWireCodec;
import org.stvnadore.repository.codec.RepoHttpHeaders;
import org.stvnadore.repository.codec.RepoMediaTypes;
import org.stvnadore.repository.protocol.AuthMode;
import org.stvnadore.repository.protocol.CatalogPage;
import org.stvnadore.repository.protocol.CompileDiagnostic;
import org.stvnadore.repository.protocol.SandboxRebindReceipt;
import org.stvnadore.repository.protocol.SchemaCatalogEntry;

import javax.swing.JComponent;
import javax.swing.table.TableCellRenderer;
import javax.swing.table.TableColumn;
import java.awt.Component;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.datatransfer.DataFlavor;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * End-to-end IntelliJ Platform verification suite for Phase 5C ({@code US-PUB-14} AC 1 &amp; AC 2):
 * {@link BrowseRemoteSchemaRegistryAction}, {@link StvnRemoteRegistryBrowserPopup}
 * ({@code ColumnSchemaConfig} 5-column layout, {@code MIDDLE}/{@code TRAILING} ellipsis,
 * water-fill sizing, live 5-column filtering, {@code Enter} read-only {@link LightVirtualFile},
 * flat {@code .stvn_d} and modular {@code .stvn_di} active-editor diffing, pure-Unix-{@code LF}
 * workspace saving, {@code TamperedPayloadRejected} and path-traversal fail-closed blocking),
 * and XML-escaped post-publish receipt balloons with default {@code Open in Remote Browser} launch.
 */
@NullMarked
public final class StvnRemoteRegistryBrowserPopupTest extends BasePlatformTestCase {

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
     * Verifies {@link BrowseRemoteSchemaRegistryAction} registration, {@link ActionUpdateThread#BGT},
     * {@code StvnEditorPopupMenu} and {@code ToolsMenu} placement, and empty-project enablement.
     */
    public void testBrowseRemoteSchemaRegistryActionRegistrationBgtAndEmptyProjectEnablement() {
        ActionManager am = ActionManager.getInstance();
        AnAction action = am.getAction(BrowseRemoteSchemaRegistryAction.ACTION_ID);
        assertInstanceOf(action, BrowseRemoteSchemaRegistryAction.class);
        assertEquals(ActionUpdateThread.BGT, action.getActionUpdateThread());
        assertEquals("Browse Remote Schema Registry...", action.getTemplatePresentation().getText());

        var probeEvent = TestActionEvent.createTestEvent();
        ActionGroup stvnPopup = (ActionGroup) am.getAction("org.stvnadore.plugin.actions.StvnEditorPopupMenu");
        ActionGroup toolsMenu = (ActionGroup) am.getAction("ToolsMenu");
        ActionGroup editorPopup = (ActionGroup) am.getAction("EditorPopupMenu");
        ActionGroup projectViewPopup = (ActionGroup) am.getAction("ProjectViewPopupMenu");
        assertNotNull(stvnPopup);
        assertNotNull(toolsMenu);
        assertNotNull(editorPopup);
        assertNotNull(projectViewPopup);

        assertTrue(
            Arrays.stream(stvnPopup.getChildren(probeEvent))
                .anyMatch(a -> a instanceof BrowseRemoteSchemaRegistryAction)
        );
        assertTrue(
            Arrays.stream(toolsMenu.getChildren(probeEvent))
                .anyMatch(a -> a instanceof BrowseRemoteSchemaRegistryAction)
        );
        assertTrue(
            Arrays.stream(editorPopup.getChildren(probeEvent))
                .noneMatch(a -> a instanceof BrowseRemoteSchemaRegistryAction)
        );
        assertTrue(
            Arrays.stream(projectViewPopup.getChildren(probeEvent))
                .noneMatch(a -> a instanceof BrowseRemoteSchemaRegistryAction)
        );

        // Enabled even when zero files are open in the project (empty project consumer flow)
        AnActionEvent emptyProjectEvent = TestActionEvent.createTestEvent(
            action,
            SimpleDataContext.getProjectContext(getProject())
        );
        action.update(emptyProjectEvent);
        assertTrue(emptyProjectEvent.getPresentation().isEnabledAndVisible());

        // Disabled when no project is open
        AnActionEvent noProjectEvent = TestActionEvent.createTestEvent(
            action,
            SimpleDataContext.EMPTY_CONTEXT
        );
        action.update(noProjectEvent);
        assertFalse(noProjectEvent.getPresentation().isEnabledAndVisible());
    }

    /**
     * Verifies the 5-column {@code ColumnSchemaConfig} layout, per-column {@code MIDDLE} vs.
     * {@code TRAILING} ellipsis with full 64-hex hover tooltips, Two-Layer water-fill popup fitting,
     * live 5-column {@code SearchTextField} filtering, {@code StvnWorkspaceRegistryState} persistence,
     * and missing-token STE banner handling against a live loopback {@code 0x87} Pure-STVN server.
     *
     * @throws Exception if loopback HTTP server startup fails
     */
    public void testColumnSchemaConfigFiveColumnsEllipsisWaterFillAndLiveSearchPersistence() throws Exception {
        Path repoFixtures = resolveSharedFixturesRepositoryDir();
        String ordersSource = Files.readString(
            repoFixtures.resolve("valid/orders.commerce.stvn_d"),
            StandardCharsets.UTF_8
        );
        VirtualFile ordersVf = myFixture.addFileToProject("seed/orders.commerce.stvn_d", ordersSource).getVirtualFile();
        PreparedSchemaArtifact ordersArt = evaluateReadyArtifact(ordersVf);

        String auditSource = """
            {
              :meta {
                #name "audit_events"
                #domain "security"
                #kind #DEFS
              }
              :defs {
                :AuditCode { #minSize 3 #maxSize 32 } :String
              }
            }
            """;
        VirtualFile auditVf = myFixture.addFileToProject("seed/audit_events.security.stvn_d", auditSource)
            .getVirtualFile();
        PreparedSchemaArtifact auditArt = evaluateReadyArtifact(auditVf);

        String priorAuditSupersedesCas = "deadbeef" + "9".repeat(56);
        SchemaCatalogEntry ordersEntry = new SchemaCatalogEntry(
            ordersArt.canonicalSchemaName(),
            ordersArt.domain(),
            ordersArt.casHash(),
            Optional.empty(),
            OffsetDateTime.parse("2026-12-24T10:15:30Z"),
            0
        );
        SchemaCatalogEntry auditEntry = new SchemaCatalogEntry(
            auditArt.canonicalSchemaName(),
            auditArt.domain(),
            auditArt.casHash(),
            Optional.of(priorAuditSupersedesCas),
            OffsetDateTime.parse("2026-12-24T11:45:00Z"),
            0
        );

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newCachedThreadPool());
        server.createContext("/api/v1/schemas", exchange -> {
            CatalogPage page = new CatalogPage(List.of(ordersEntry, auditEntry), 2, 1024, 0);
            respondStvnBinary(exchange, 200, RepoApiWireCodec.encodeCatalogPageBinary(page));
        });
        server.start();

        try {
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
            StvnRegistryProfile openProfile = new StvnRegistryProfile(
                "local-open",
                "Local Open Registry",
                ProfileScope.PROJECT_SHARED,
                ProfileEnvironmentTier.LOCAL_SANDBOX,
                baseUrl,
                AuthMode.NONE,
                Optional.empty(),
                3000,
                5000
            );
            StvnRegistryProfile tokenRequiredProfile = new StvnRegistryProfile(
                "staging-token",
                "Staging Token Registry",
                ProfileScope.PROJECT_SHARED,
                ProfileEnvironmentTier.STAGING,
                "https://staging.stvn.example",
                AuthMode.API_TOKEN,
                Optional.empty(),
                3000,
                5000
            );
            StvnRegistryProfileManager.getInstance(getProject()).applySettings(
                List.of(openProfile, tokenRequiredProfile),
                openProfile.id(),
                false,
                Map.of()
            );

            AtomicReference<Rectangle> windowBoundsRef =
                new AtomicReference<>(new Rectangle(120, 90, 720, 340));
            PopupWindowBridge mockBridge = new PopupWindowBridge() {
                @Override
                public @Nullable Rectangle getCurrentBounds() {
                    return windowBoundsRef.get();
                }

                @Override
                public Rectangle getUsableScreenBounds(Point anchorScreenPoint) {
                    return new Rectangle(0, 0, 1920, 1080);
                }

                @Override
                public void applyBounds(Rectangle targetBounds) {
                    windowBoundsRef.set(targetBounds);
                }
            };

            var popupDisposable = Disposer.newDisposable(getProject(), "testFiveColumnsAndWaterFill");
            try {
                RemoteBrowserContent content = StvnRemoteRegistryBrowserPopup.createBrowserContent(
                    getProject(),
                    Optional.empty(),
                    Optional.of(openProfile.id()),
                    Optional.empty(),
                    Optional.empty(),
                    Optional.empty(),
                    popupDisposable,
                    Optional.of(mockBridge)
                );
                content.reloadCatalogNow();

                // 1. Verify exact 5 normative column headers
                assertEquals(5, content.table().getColumnCount());
                assertEquals("Domain", content.tableModel().getColumnName(0));
                assertEquals("Schema Name", content.tableModel().getColumnName(1));
                assertEquals("Document CAS Hash", content.tableModel().getColumnName(2));
                assertEquals("Supersedes", content.tableModel().getColumnName(3));
                assertEquals("Created At", content.tableModel().getColumnName(4));
                assertEquals(2, content.table().getRowCount());

                // 2. Verify ColumnSchemaConfig MIDDLE ellipsis on CAS Hash & Supersedes vs TRAILING on others
                StvnNamespaceColumnManager colMgr = content.columnManager();
                assertEquals(NamespaceEllipsisMode.TRAILING, colMgr.resolveEffectiveEllipsisMode(0));
                assertEquals(NamespaceEllipsisMode.TRAILING, colMgr.resolveEffectiveEllipsisMode(1));
                assertEquals(NamespaceEllipsisMode.MIDDLE, colMgr.resolveEffectiveEllipsisMode(2));
                assertEquals(NamespaceEllipsisMode.MIDDLE, colMgr.resolveEffectiveEllipsisMode(3));
                assertEquals(NamespaceEllipsisMode.TRAILING, colMgr.resolveEffectiveEllipsisMode(4));

                // Narrow column 2 (Document CAS Hash) to force MIDDLE truncation & verify preserved 12-hex tail + tooltip
                TableColumn casCol = content.table().getColumnModel().getColumn(2);
                casCol.setPreferredWidth(150);
                casCol.setWidth(150);
                content.table().setSize(900, 200);
                content.table().doLayout();
                TableCellRenderer renderer = content.table().getCellRenderer(0, 2);
                Component rendered = content.table().prepareRenderer(renderer, 0, 2);
                assertInstanceOf(rendered, JComponent.class);
                javax.swing.JLabel casLabel = assertInstanceOf(rendered, javax.swing.JLabel.class);
                String expectedFullCas = ordersArt.casHash();
                assertTrue(
                    "Narrowed 64-hex CAS cell must apply single-glyph MIDDLE ellipsis: " + casLabel.getText(),
                    casLabel.getText().contains("\u2026")
                );
                assertTrue(
                    "MIDDLE ellipsis must preserve trailing 12-character hex tail: " + casLabel.getText(),
                    casLabel.getText().endsWith(expectedFullCas.substring(expectedFullCas.length() - 12))
                );
                assertEquals(expectedFullCas, casLabel.getToolTipText());

                // 3. Verify progressive Alt+R and 1-step Alt+Shift+R water-fill fitting
                content.invokeProgressiveRightSizeOrFitWindow();
                content.fitPopupWindowToRowsAndColumns();
                assertTrue(windowBoundsRef.get().width >= StvnPopupTableSupport.MIN_POPUP_WIDTH_PX);

                // 4. Verify live 5-column SearchTextField filtering + StvnWorkspaceRegistryState persistence
                content.searchField().setText("security");
                assertEquals(1, content.table().getRowCount());
                assertEquals("audit_events.security.stvn_d", content.selectedRow().orElseThrow().schemaName());
                assertEquals(
                    "security",
                    StvnWorkspaceRegistryState.getInstance(getProject()).getLastBrowserDomainFilter()
                );

                // Filter by Document CAS Hash (Column 2) and Supersedes CAS Hash (Column 3)
                content.searchField().setText(ordersArt.casHash().substring(0, 10));
                assertEquals(1, content.table().getRowCount());
                assertEquals("orders.commerce.stvn_d", content.selectedRow().orElseThrow().schemaName());

                content.searchField().setText("DEADBEEF99");
                assertEquals(1, content.table().getRowCount());
                assertEquals("audit_events.security.stvn_d", content.selectedRow().orElseThrow().schemaName());

                // Clear filter restores all 2 rows
                content.searchField().setText("");
                assertEquals(2, content.table().getRowCount());

                // 5. Switching to API_TOKEN profile with missing PasswordSafe token shows STE remediation banner
                content.profileComboBox().setSelectedItem(tokenRequiredProfile);
                assertEquals(0, content.table().getRowCount());
                assertTrue(content.statusValueLabel().getText().contains("PasswordSafe"));
            } finally {
                Disposer.dispose(popupDisposable);
            }
        } finally {
            server.stop(0);
        }
    }

    /**
     * Verifies {@code Enter} ({@code Open Read-Only}), {@code Diff with Active Editor} across both
     * flat {@code .stvn_d} and modular {@code .stvn_di} active buffers, pure-Unix-{@code LF}
     * {@code Save .stvn_d to Workspace...}, and fail-closed blocking on {@code TamperedPayloadRejected}
     * and path-traversal {@code schemaName} entries.
     *
     * @throws Exception if loopback HTTP server or VFS operations fail
     */
    public void testOpenReadOnlyModularDiffPureLfSaveAndTamperOrPathTraversalBlocking() throws Exception {
        Path repoFixtures = resolveSharedFixturesRepositoryDir();
        String remoteOrdersLf = Files.readString(
            repoFixtures.resolve("valid/orders.commerce.stvn_d"),
            StandardCharsets.UTF_8
        );
        VirtualFile seedOrdersVf = myFixture.addFileToProject("seed_orders/orders.commerce.stvn_d", remoteOrdersLf)
            .getVirtualFile();
        PreparedSchemaArtifact remoteOrdersArt = evaluateReadyArtifact(seedOrdersVf);

        // Stage modular .stvn_di workspace fixtures (common_money + checkout_root) and remote checkout_root.stvn_d
        String commonMoneyDi = Files.readString(
            repoFixtures.resolve("projection/common_money.commerce.stvn_di"),
            StandardCharsets.UTF_8
        );
        String checkoutRootDi = Files.readString(
            repoFixtures.resolve("projection/checkout_root.commerce.stvn_di"),
            StandardCharsets.UTF_8
        );
        String remoteCheckoutDefs = Files.readString(
            repoFixtures.resolve("projection/checkout_root.commerce.stvn_d"),
            StandardCharsets.UTF_8
        );
        myFixture.addFileToProject("modular/common_money.commerce.stvn_di", commonMoneyDi);
        VirtualFile localModularCheckoutVf = myFixture.addFileToProject(
            "modular/checkout_root.commerce.stvn_di",
            checkoutRootDi
        ).getVirtualFile();
        VirtualFile seedRemoteCheckoutVf = myFixture.addFileToProject(
            "seed_checkout/checkout_root.commerce.stvn_d",
            remoteCheckoutDefs
        ).getVirtualFile();
        PreparedSchemaArtifact remoteCheckoutArt = evaluateReadyArtifact(seedRemoteCheckoutVf);

        SchemaCatalogEntry ordersEntry = new SchemaCatalogEntry(
            remoteOrdersArt.canonicalSchemaName(),
            remoteOrdersArt.domain(),
            remoteOrdersArt.casHash(),
            Optional.empty(),
            OffsetDateTime.parse("2026-12-24T09:00:00Z"),
            0
        );
        SchemaCatalogEntry checkoutEntry = new SchemaCatalogEntry(
            remoteCheckoutArt.canonicalSchemaName(),
            remoteCheckoutArt.domain(),
            remoteCheckoutArt.casHash(),
            Optional.empty(),
            OffsetDateTime.parse("2026-12-24T09:30:00Z"),
            0
        );
        SchemaCatalogEntry traversalEntry = new SchemaCatalogEntry(
            "../traversal.commerce.stvn_d",
            "commerce",
            "e".repeat(64),
            Optional.empty(),
            OffsetDateTime.parse("2026-12-24T09:45:00Z"),
            0
        );

        Map<String, String> casPayloads = new LinkedHashMap<>();
        // Serve CRLF over the wire for ordersEntry to prove Save normalizes to pure Unix LF (0 0x0D bytes)
        casPayloads.put(remoteOrdersArt.casHash(), remoteOrdersLf.replace("\n", "\r\n"));
        casPayloads.put(remoteCheckoutArt.casHash(), remoteCheckoutDefs);

        AtomicBoolean tamperPayloads = new AtomicBoolean(false);
        AtomicInteger casFetchRequests = new AtomicInteger();

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newCachedThreadPool());
        server.createContext("/api/v1/schemas/cas/", exchange -> {
            casFetchRequests.incrementAndGet();
            String reqPath = exchange.getRequestURI().getPath();
            String hash = reqPath.substring(reqPath.lastIndexOf('/') + 1);
            String payload = casPayloads.get(hash);
            if (payload == null) {
                exchange.sendResponseHeaders(404, -1);
                exchange.close();
                return;
            }
            if (tamperPayloads.get()) {
                payload = """
                    {
                      :meta {
                        #name "tampered_evil"
                        #domain "commerce"
                        #kind #DEFS
                      }
                      :defs {
                        :EvilInjectedType :Boolean
                      }
                    }
                    """;
            }
            byte[] utf8 = payload.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set(RepoHttpHeaders.CONTENT_TYPE, RepoMediaTypes.APPLICATION_STVN_UTF8);
            exchange.getResponseHeaders().set(RepoHttpHeaders.X_STVN_DOCUMENT_CAS, hash);
            exchange.sendResponseHeaders(200, utf8.length);
            exchange.getResponseBody().write(utf8);
            exchange.close();
        });
        server.createContext("/api/v1/schemas", exchange -> {
            CatalogPage page = new CatalogPage(
                List.of(ordersEntry, checkoutEntry, traversalEntry),
                3,
                1024,
                0
            );
            respondStvnBinary(exchange, 200, RepoApiWireCodec.encodeCatalogPageBinary(page));
        });
        server.start();

        try {
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
            StvnRegistryProfile profile = new StvnRegistryProfile(
                "local-sandbox",
                "Local Sandbox",
                ProfileScope.IDE_APPLICATION,
                ProfileEnvironmentTier.LOCAL_SANDBOX,
                baseUrl,
                AuthMode.NONE,
                Optional.empty(),
                3000,
                5000
            );
            StvnRegistryProfileManager.getInstance(getProject()).applySettings(
                List.of(profile),
                profile.id(),
                false,
                Map.of()
            );

            // 1. Open Read-Only (Enter) opens a non-writable LightVirtualFile
            var popupDisp1 = Disposer.newDisposable(getProject(), "testOpenReadOnly");
            try {
                RemoteBrowserContent content = StvnRemoteRegistryBrowserPopup.createBrowserContent(
                    getProject(),
                    Optional.empty(),
                    Optional.of(profile.id()),
                    Optional.of("orders.commerce.stvn_d"),
                    Optional.of(ordersEntry.casHash()),
                    Optional.empty(),
                    popupDisp1,
                    Optional.empty()
                );
                content.reloadCatalogNow();
                assertEquals(1, content.table().getRowCount());

                Optional<LightVirtualFile> openedOpt = content.executeOpenReadOnlyNow();
                assertTrue(openedOpt.isPresent());
                LightVirtualFile readOnlyVf = openedOpt.get();
                assertFalse("Remote LightVirtualFile must be read-only", readOnlyVf.isWritable());
                assertEquals(StvnFileType.Defs.INSTANCE, readOnlyVf.getFileType());
                assertEquals("orders.commerce.stvn_d", readOnlyVf.getName());
                assertTrue(FileEditorManager.getInstance(getProject()).isFileOpen(readOnlyVf));
                FileEditorManager.getInstance(getProject()).closeFile(readOnlyVf);
            } finally {
                Disposer.dispose(popupDisp1);
            }

            // 2. Diff with Active Editor across flat .stvn_d and modular .stvn_di
            AtomicReference<Optional<SimpleDiffRequest>> capturedDiffRef =
                new AtomicReference<>(Optional.empty());
            StvnDiffViewerLauncher.setCustomDiffPresenter(
                Optional.of((proj, req) -> capturedDiffRef.set(Optional.of(req)))
            );

            // 2a. Flat .stvn_d active buffer diff
            VirtualFile localModifiedOrdersVf = myFixture.addFileToProject(
                "local_edit/orders.commerce.stvn_d",
                remoteOrdersLf + "\n// Local working draft comment\n"
            ).getVirtualFile();
            myFixture.configureFromExistingVirtualFile(localModifiedOrdersVf);

            var popupDisp2 = Disposer.newDisposable(getProject(), "testDiffFlatAndModular");
            try {
                RemoteBrowserContent flatDiffContent = StvnRemoteRegistryBrowserPopup.createBrowserContent(
                    getProject(),
                    Optional.of(localModifiedOrdersVf),
                    Optional.of(profile.id()),
                    Optional.of("orders.commerce.stvn_d"),
                    Optional.of(ordersEntry.casHash()),
                    Optional.empty(),
                    popupDisp2,
                    Optional.empty()
                );
                flatDiffContent.reloadCatalogNow();
                Optional<SimpleDiffRequest> flatDiffOpt = flatDiffContent.executeDiffWithActiveEditorNow();
                assertTrue(flatDiffOpt.isPresent());
                SimpleDiffRequest flatReq = capturedDiffRef.get().orElseThrow();
                assertEquals(2, flatReq.getContents().size());
                Document rightFlatDoc = ((DocumentContent) flatReq.getContents().get(1)).getDocument();
                assertTrue(rightFlatDoc.getText().contains("// Local working draft comment"));

                // 2b. Modular .stvn_di active buffer diff uses 2-space pretty-projected hermetic .stvn_d
                capturedDiffRef.set(Optional.empty());
                myFixture.configureFromExistingVirtualFile(localModularCheckoutVf);
                RemoteBrowserContent modDiffContent = StvnRemoteRegistryBrowserPopup.createBrowserContent(
                    getProject(),
                    Optional.of(localModularCheckoutVf),
                    Optional.of(profile.id()),
                    Optional.of("checkout_root.commerce.stvn_d"),
                    Optional.of(checkoutEntry.casHash()),
                    Optional.empty(),
                    popupDisp2,
                    Optional.empty()
                );
                modDiffContent.reloadCatalogNow();
                Optional<SimpleDiffRequest> modDiffOpt = modDiffContent.executeDiffWithActiveEditorNow();
                assertTrue(modDiffOpt.isPresent());
                SimpleDiffRequest modReq = capturedDiffRef.get().orElseThrow();
                assertTrue(
                    "Modular .stvn_di diff pane title must announce projected .stvn_d: " + modReq.getContentTitles().get(1),
                    modReq.getContentTitles().get(1).contains("projected .stvn_d")
                );
                Document rightProjectedDoc = ((DocumentContent) modReq.getContents().get(1)).getDocument();
                assertFalse(
                    "Projected .stvn_d diff content must inline includes without raw :include statements",
                    rightProjectedDoc.getText().contains(":include")
                );
                assertTrue(rightProjectedDoc.getText().contains("#kind #DEFS"));
            } finally {
                Disposer.dispose(popupDisp2);
            }

            // 3. Save .stvn_d to Workspace... writes pure Unix LF (0 0x0D CR bytes) and opens in FileEditorManager
            VirtualFile targetWorkspaceDir = myFixture.getTempDirFixture().findOrCreateDir("pulled_schemas");
            StvnRemoteRegistryBrowserPopup.setTestSaveTargetProvider(
                Optional.of((proj, defaultFileName) ->
                    Optional.of(new SaveTarget.VfsDirectoryTarget(targetWorkspaceDir, defaultFileName))
                )
            );

            var popupDisp3 = Disposer.newDisposable(getProject(), "testWorkspaceSaveAndTamper");
            try {
                RemoteBrowserContent saveContent = StvnRemoteRegistryBrowserPopup.createBrowserContent(
                    getProject(),
                    Optional.empty(),
                    Optional.of(profile.id()),
                    Optional.of("orders.commerce.stvn_d"),
                    Optional.of(ordersEntry.casHash()),
                    Optional.empty(),
                    popupDisp3,
                    Optional.empty()
                );
                saveContent.reloadCatalogNow();
                Optional<VirtualFile> savedVfOpt = saveContent.executeSaveToWorkspaceNow();
                assertTrue(savedVfOpt.isPresent());
                VirtualFile savedVf = savedVfOpt.get();
                assertEquals("orders.commerce.stvn_d", savedVf.getName());
                assertTrue(FileEditorManager.getInstance(getProject()).isFileOpen(savedVf));

                byte[] savedBytes = savedVf.contentsToByteArray();
                assertTrue(savedBytes.length > 0);
                for (int i = 0; i < savedBytes.length; i++) {
                    assertFalse("Saved .stvn_d must contain 0 CR (0x0D) bytes at offset " + i, savedBytes[i] == 0x0D);
                }
                assertEquals((byte) '\n', savedBytes[savedBytes.length - 1]);
                Document savedDoc = FileDocumentManager.getInstance().getDocument(savedVf);
                assertNotNull(savedDoc);

                // 4. TamperedPayloadRejected blocks Open Read-Only, Diff, and Save fail-closed!
                tamperPayloads.set(true);
                capturedDiffRef.set(Optional.empty());
                StvnRepositoryNotificationHelper.clearLastNotificationSnapshot();

                assertTrue(saveContent.executeOpenReadOnlyNow().isEmpty());
                EmittedNotificationSnapshot tamperSnap1 =
                    StvnRepositoryNotificationHelper.getLastNotificationSnapshot().orElseThrow();
                assertEquals(NotificationType.ERROR, tamperSnap1.type());
                assertEquals("STVN Remote CAS Verification Blocked", tamperSnap1.title());

                saveContent.searchField().setText("checkout_root.commerce.stvn_d");
                StvnRemoteRegistryBrowserPopup.setTestSaveTargetProvider(
                    Optional.of((proj, defaultFileName) ->
                        Optional.of(new SaveTarget.VfsDirectoryTarget(targetWorkspaceDir, "tampered_never_written.commerce.stvn_d"))
                    )
                );
                assertTrue(saveContent.executeDiffWithActiveEditorNow().isEmpty());
                assertTrue(capturedDiffRef.get().isEmpty());
                assertTrue(saveContent.executeSaveToWorkspaceNow().isEmpty());
                assertNull(
                    "Tampered remote payload must never create a workspace file",
                    targetWorkspaceDir.findChild("tampered_never_written.commerce.stvn_d")
                );

                // 5. Path-traversal remote schemaName ("../traversal.commerce.stvn_d") fails closed before network fetch
                tamperPayloads.set(false);
                int fetchesBeforeTraversal = casFetchRequests.get();
                saveContent.searchField().setText("traversal");
                assertEquals(1, saveContent.table().getRowCount());
                assertTrue(saveContent.executeSaveToWorkspaceNow().isEmpty());
                assertEquals(
                    "Unsafe path-traversal schemaName must be rejected before issuing a CAS network request",
                    fetchesBeforeTraversal,
                    casFetchRequests.get()
                );
            } finally {
                Disposer.dispose(popupDisp3);
            }
        } finally {
            server.stop(0);
        }
    }

    /**
     * Verifies {@code US-PUB-14} AC 1 across {@code 201 Created}, {@code 200 IdempotentMatch},
     * {@code 202 IndexingDeferred} ({@link NotificationType#WARNING}), and {@code 200 SandboxRebindReceipt}:
     * full XML entity escaping ({@code <}, {@code >}, {@code &}, {@code "}), {@code warningsCount > 0}
     * display, zero {@code shapeSignature} bloat, {@code Copy CAS Hash} / {@code Copy CAS URI} clipboard
     * actions, and default {@code Open in Remote Browser} launching {@link StvnRemoteRegistryBrowserPopup}
     * pre-targeted to the publishing profile, domain filter, and published CAS row with zero custom
     * {@code setRemoteBrowserLauncher} override.
     *
     * @throws Exception if loopback HTTP server or clipboard verification fails
     */
    public void testEscapedReceiptBalloonsAcross201And200And202WarningAndRebindWithDefaultBrowserLaunch()
        throws Exception {
        String casCreated = "1a".repeat(32);
        String casIdempotent = "2b".repeat(32);
        String casDeferred = "3c".repeat(32);
        String casRebound = "4d".repeat(32);
        String casPrev = "0f".repeat(32);

        SchemaCatalogEntry createdEntry = new SchemaCatalogEntry(
            "orders<v1>&draft.commerce.stvn_d",
            "commerce",
            casCreated,
            Optional.empty(),
            OffsetDateTime.parse("2026-12-24T12:00:00Z"),
            2
        );
        SchemaCatalogEntry idempotentEntry = new SchemaCatalogEntry(
            "payments.billing.stvn_d",
            "billing",
            casIdempotent,
            Optional.empty(),
            OffsetDateTime.parse("2026-12-24T12:05:00Z"),
            1
        );
        SchemaCatalogEntry deferredEntry = new SchemaCatalogEntry(
            "telemetry.observability.stvn_d",
            "observability",
            casDeferred,
            Optional.of(casCreated),
            OffsetDateTime.parse("2026-12-24T12:10:00Z"),
            3
        );
        SchemaCatalogEntry reboundEntry = new SchemaCatalogEntry(
            "cart.commerce.stvn_d",
            "commerce",
            casRebound,
            Optional.empty(),
            OffsetDateTime.parse("2026-12-24T12:15:00Z"),
            0
        );

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newCachedThreadPool());
        server.createContext("/api/v1/schemas", exchange -> {
            CatalogPage page = new CatalogPage(
                List.of(createdEntry, idempotentEntry, deferredEntry, reboundEntry),
                4,
                1024,
                0
            );
            respondStvnBinary(exchange, 200, RepoApiWireCodec.encodeCatalogPageBinary(page));
        });
        server.start();

        try {
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
            StvnRegistryProfile escapedNameProfile = new StvnRegistryProfile(
                "sandbox-xml",
                "Sandbox <Primary> & \"East\"",
                ProfileScope.PROJECT_SHARED,
                ProfileEnvironmentTier.LOCAL_SANDBOX,
                baseUrl,
                AuthMode.NONE,
                Optional.empty(),
                3000,
                5000
            );
            StvnRegistryProfileManager.getInstance(getProject()).applySettings(
                List.of(escapedNameProfile),
                escapedNameProfile.id(),
                false,
                Map.of()
            );

            StvnPublishWorkflowCoordinator coordinator = StvnPublishWorkflowCoordinator.getInstance(getProject());
            // Explicitly confirm ZERO custom RemoteBrowserLauncher override is installed!
            assertTrue(coordinator.getRemoteBrowserLauncher().isEmpty());

            AtomicReference<Optional<RemoteBrowserContent>> launchedPopupRef =
                new AtomicReference<>(Optional.empty());
            StvnRemoteRegistryBrowserPopup.setBrowserPopupObserver(
                Optional.of(content -> launchedPopupRef.set(Optional.of(content)))
            );

            // 1. 201 Created receipt balloon
            StvnRepositoryNotificationHelper.showPublishCreatedReceipt(
                getProject(),
                escapedNameProfile,
                createdEntry,
                coordinator.buildRemoteBrowserCallback(escapedNameProfile, createdEntry)
            );
            EmittedNotificationSnapshot snap201 =
                StvnRepositoryNotificationHelper.getLastNotificationSnapshot().orElseThrow();
            assertEquals(NotificationType.INFORMATION, snap201.type());
            assertReceiptEscapingWarningsAndActions(
                snap201,
                escapedNameProfile,
                createdEntry,
                2,
                launchedPopupRef
            );

            // 2. 200 IdempotentMatch receipt balloon
            StvnRepositoryNotificationHelper.showPublishIdempotentReceipt(
                getProject(),
                escapedNameProfile,
                idempotentEntry,
                coordinator.buildRemoteBrowserCallback(escapedNameProfile, idempotentEntry)
            );
            EmittedNotificationSnapshot snap200 =
                StvnRepositoryNotificationHelper.getLastNotificationSnapshot().orElseThrow();
            assertEquals(NotificationType.INFORMATION, snap200.type());
            assertReceiptEscapingWarningsAndActions(
                snap200,
                escapedNameProfile,
                idempotentEntry,
                1,
                launchedPopupRef
            );

            // 3. 202 IndexingDeferred receipt balloon (must render at NotificationType.WARNING)
            StvnRepositoryNotificationHelper.showPublishIndexingDeferredReceipt(
                getProject(),
                escapedNameProfile,
                deferredEntry,
                coordinator.buildRemoteBrowserCallback(escapedNameProfile, deferredEntry)
            );
            EmittedNotificationSnapshot snap202 =
                StvnRepositoryNotificationHelper.getLastNotificationSnapshot().orElseThrow();
            assertEquals(NotificationType.WARNING, snap202.type());
            assertTrue(snap202.htmlContent().contains("pending background sweep"));
            assertReceiptEscapingWarningsAndActions(
                snap202,
                escapedNameProfile,
                deferredEntry,
                3,
                launchedPopupRef
            );

            // 4. 200 SandboxRebindReceipt balloon (warnings populated via SandboxRebindReceipt.warnings())
            SandboxRebindReceipt rebindReceipt = new SandboxRebindReceipt(
                reboundEntry,
                casPrev,
                List.of(new CompileDiagnostic(
                    "Redundant facet <override> & advisory",
                    Optional.empty(),
                    Optional.of("W002"),
                    Optional.of("WARN_REDUNDANT_FACET")
                ))
            );
            StvnRepositoryNotificationHelper.showSandboxRebindReceipt(
                getProject(),
                escapedNameProfile,
                rebindReceipt,
                coordinator.buildRemoteBrowserCallback(escapedNameProfile, reboundEntry)
            );
            EmittedNotificationSnapshot snapRebind =
                StvnRepositoryNotificationHelper.getLastNotificationSnapshot().orElseThrow();
            assertEquals(NotificationType.INFORMATION, snapRebind.type());
            assertTrue(snapRebind.htmlContent().contains(casPrev));
            assertReceiptEscapingWarningsAndActions(
                snapRebind,
                escapedNameProfile,
                reboundEntry,
                1,
                launchedPopupRef
            );
        } finally {
            server.stop(0);
        }
    }

    /**
     * Verifies Phase 5D Finding 2 cross-UI synchronization: switching the {@code Registry:} selector
     * inside {@link StvnRemoteRegistryBrowserPopup} updates {@link StvnWorkspaceRegistryState} so
     * subsequent {@link StvnPrePublishReviewDialog} invocations open on the chosen registry profile.
     *
     * @throws Exception if loopback Pure-STVN server startup fails
     */
    public void testBrowserProfileSwitchSyncsWorkspaceActiveProfileIntoPrePublishReview() throws Exception {
        Path repoFixtures = resolveSharedFixturesRepositoryDir();
        String ordersSource = Files.readString(
            repoFixtures.resolve("valid/orders.commerce.stvn_d"),
            StandardCharsets.UTF_8
        );
        VirtualFile ordersVf = myFixture.addFileToProject("sync/orders.commerce.stvn_d", ordersSource)
            .getVirtualFile();
        PreparedSchemaArtifact ordersArt = evaluateReadyArtifact(ordersVf);

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/schemas", exchange -> {
            CatalogPage page = new CatalogPage(List.of(), 0, 1024, 0);
            respondStvnBinary(exchange, 200, RepoApiWireCodec.encodeCatalogPageBinary(page));
        });
        server.start();

        StvnRegistryProfileManager manager = StvnRegistryProfileManager.getInstance(getProject());
        try {
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
            StvnRegistryProfile localSandbox = new StvnRegistryProfile(
                "local-sandbox",
                "Local Sandbox",
                ProfileScope.IDE_APPLICATION,
                ProfileEnvironmentTier.LOCAL_SANDBOX,
                baseUrl,
                AuthMode.NONE,
                Optional.empty(),
                3000,
                5000
            );
            StvnRegistryProfile prodSim = new StvnRegistryProfile(
                "registry-2",
                "Local Production Sim",
                ProfileScope.PROJECT_SHARED,
                ProfileEnvironmentTier.PRODUCTION,
                baseUrl,
                AuthMode.API_TOKEN,
                Optional.empty(),
                3000,
                5000
            );
            manager.applySettings(
                List.of(localSandbox, prodSim),
                "local-sandbox",
                false,
                Map.of("registry-2", Optional.of("tok_sync_browser_123"))
            );
            assertEquals("local-sandbox", manager.resolveActiveProfile().orElseThrow().id());

            var popupDisposable = Disposer.newDisposable(getProject(), "testBrowserProfileSwitchSync");
            try {
                RemoteBrowserContent content = StvnRemoteRegistryBrowserPopup.createBrowserContent(
                    getProject(),
                    Optional.empty(),
                    Optional.empty(),
                    Optional.empty(),
                    Optional.empty(),
                    Optional.empty(),
                    popupDisposable,
                    Optional.empty()
                );
                assertEquals("local-sandbox", content.selectedProfile().orElseThrow().id());

                // User switches Registry dropdown inside Remote Registry Browser to 'Local Production Sim'
                content.profileComboBox().setSelectedItem(prodSim);
                assertEquals(
                    "registry-2",
                    StvnWorkspaceRegistryState.getInstance(getProject()).getActiveProfileId()
                );
                assertEquals("registry-2", manager.resolveActiveProfile().orElseThrow().id());
            } finally {
                Disposer.dispose(popupDisposable);
            }

            // Opening Pre-Publish Review immediately afterward must default to 'Local Production Sim' ('registry-2')
            StvnPublishWorkflowCoordinator coordinator = StvnPublishWorkflowCoordinator.getInstance(getProject());
            StvnPrePublishReviewDialog reviewDialog = new StvnPrePublishReviewDialog(
                getProject(),
                ordersArt,
                manager,
                coordinator.inFlightGuard(),
                coordinator,
                Optional.empty()
            );
            try {
                assertEquals("registry-2", reviewDialog.getSelectedProfile().orElseThrow().id());
                assertEquals("Local Production Sim", reviewDialog.getSelectedProfile().orElseThrow().name());
            } finally {
                Disposer.dispose(reviewDialog.getDisposable());
            }
        } finally {
            manager.credentialStore().deleteBearerToken("registry-2");
            server.stop(0);
        }
    }

    private void assertReceiptEscapingWarningsAndActions(
        EmittedNotificationSnapshot snapshot,
        StvnRegistryProfile expectedProfile,
        SchemaCatalogEntry expectedEntry,
        int expectedWarningsCount,
        AtomicReference<Optional<RemoteBrowserContent>> launchedPopupRef
    ) throws Exception {
        String html = snapshot.htmlContent();
        assertFalse("Unescaped '<Primary>' tag must never appear in receipt HTML: " + html, html.contains("<Primary>"));
        assertFalse("Unescaped '<v1>' tag must never appear in receipt HTML: " + html, html.contains("<v1>"));
        assertTrue("Escaped profile name must appear in receipt HTML: " + html, html.contains("&lt;Primary&gt;"));
        assertFalse("Raw shapeSignature text must never appear in receipt HTML", html.contains("shapeSignature"));
        assertTrue(
            "Expected non-blocking warnings count " + expectedWarningsCount + " in HTML: " + html,
            html.contains("Non-blocking compiler warnings: <b>" + expectedWarningsCount + "</b>")
        );

        assertEquals(3, snapshot.actions().size());
        AnAction copyHashAction = snapshot.actions().get(0);
        AnAction copyUriAction = snapshot.actions().get(1);
        AnAction openBrowserAction = snapshot.actions().get(2);
        assertEquals("Copy CAS Hash", copyHashAction.getTemplatePresentation().getText());
        assertEquals("Copy CAS URI", copyUriAction.getTemplatePresentation().getText());
        assertEquals("Open in Remote Browser", openBrowserAction.getTemplatePresentation().getText());

        var notificationCtx = SimpleDataContext.builder()
            .add(CommonDataKeys.PROJECT, getProject())
            .add(Notification.KEY, snapshot.notification().orElseThrow())
            .build();

        // Execute Copy CAS Hash & Copy CAS URI
        copyHashAction.actionPerformed(TestActionEvent.createTestEvent(copyHashAction, notificationCtx));
        assertEquals(
            expectedEntry.casHash(),
            CopyPasteManager.getInstance().getContents(DataFlavor.stringFlavor)
        );

        copyUriAction.actionPerformed(TestActionEvent.createTestEvent(copyUriAction, notificationCtx));
        assertEquals(
            StvnRepositoryNotificationHelper.buildCasEndpointUri(expectedProfile, expectedEntry.casHash()),
            CopyPasteManager.getInstance().getContents(DataFlavor.stringFlavor)
        );

        // Execute Open in Remote Browser (default wiring -> StvnRemoteRegistryBrowserPopup)
        launchedPopupRef.set(Optional.empty());
        openBrowserAction.actionPerformed(TestActionEvent.createTestEvent(openBrowserAction, notificationCtx));
        RemoteBrowserContent openedPopup = launchedPopupRef.get().orElseThrow();
        try {
            assertEquals(expectedProfile.id(), openedPopup.selectedProfile().orElseThrow().id());
            assertEquals(expectedEntry.domain(), openedPopup.searchField().getText());
            assertEquals(
                expectedEntry.domain(),
                StvnWorkspaceRegistryState.getInstance(getProject()).getLastBrowserDomainFilter()
            );
            assertEquals(expectedEntry.casHash(), openedPopup.selectedRow().orElseThrow().casHash());
        } finally {
            Disposer.dispose(openedPopup.disposable());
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
        StvnRemoteRegistryBrowserPopup.resetTestHooks();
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
