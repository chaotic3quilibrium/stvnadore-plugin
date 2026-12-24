package org.stvnadore.plugin.actions;

import com.intellij.notification.Notification;
import com.intellij.notification.NotificationType;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.actionSystem.impl.SimpleDataContext;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.LightVirtualFile;
import com.intellij.testFramework.TestActionEvent;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.sun.net.httpserver.HttpServer;
import org.jspecify.annotations.NullMarked;
import org.stvnadore.core.stdlib.StvnPrelude;
import org.stvnadore.core.stdlib.StvnRepoApi;
import org.stvnadore.plugin.StvnFileType;
import org.stvnadore.plugin.reference.StvnPreludeBridge;
import org.stvnadore.plugin.repository.PreFlightEvaluationOutcome;
import org.stvnadore.plugin.repository.PreparedSchemaArtifact;
import org.stvnadore.plugin.repository.StvnPublishWorkflowCoordinator;
import org.stvnadore.plugin.repository.StvnRepositoryNotificationHelper;
import org.stvnadore.plugin.repository.StvnRepositoryNotificationHelper.EmittedNotificationSnapshot;
import org.stvnadore.plugin.repository.StvnSchemaPreFlightService;
import org.stvnadore.plugin.settings.ProfileEnvironmentTier;
import org.stvnadore.plugin.settings.ProfileScope;
import org.stvnadore.plugin.settings.StvnRegistryProfile;
import org.stvnadore.plugin.settings.StvnRegistryProfileManager;
import org.stvnadore.repository.protocol.AuthMode;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Platform verification suite covering {@link PublishSchemaAction} {@code D3.2-A} visibility and
 * enablement rules, {@link StvnSchemaPreFlightService} offline Gate 1 and Gate 2 rejection
 * ({@code 0} network requests), XML-escaped multi-diagnostic notifications, astral UTF-16
 * {@code OpenFileDescriptor} navigation across {@code .stvn_d} and {@code .stvn_di} modules,
 * unsaved {@link Document} buffer overlays, and mirrored {@code shared-fixtures/repository/**}
 * conformance.
 */
@NullMarked
public final class StvnPublishSchemaActionAndPreFlightTest extends BasePlatformTestCase {

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        StvnRepositoryNotificationHelper.clearLastNotificationSnapshot();
        StvnPublishWorkflowCoordinator.getInstance(getProject()).setWorkflowInterceptor(Optional.empty());
    }

    @Override
    protected void tearDown() throws Exception {
        try {
            StvnPublishWorkflowCoordinator.getInstance(getProject()).setWorkflowInterceptor(Optional.empty());
            StvnRepositoryNotificationHelper.clearLastNotificationSnapshot();
        } finally {
            super.tearDown();
        }
    }

    /**
     * Verifies {@code D3.2-A} visibility/enablement matrix across all 6 STVN file extensions
     * and both bundled read-only system schemas.
     */
    public void testPublishSchemaActionVisibilityAndEnablementMatrix() {
        PublishSchemaAction action = new PublishSchemaAction();

        assertActionEligible(action, new LightVirtualFile("orders.commerce.stvn_d", "{}"), true);
        assertActionEligible(action, new LightVirtualFile("checkout.commerce.stvn_di", "{}"), true);

        // Bundled system schemas must remain hidden and disabled
        assertActionEligible(action, StvnPreludeBridge.getPreludeVirtualFile(getProject()), false);
        assertActionEligible(action, StvnPreludeBridge.getRepoApiVirtualFile(getProject()), false);
        assertActionEligible(
            action,
            new LightVirtualFile("prelude.stvn_core.stvn_d", StvnFileType.Defs.INSTANCE, StvnPrelude.PRELUDE_STVN_D),
            false
        );
        assertActionEligible(
            action,
            new LightVirtualFile(StvnRepoApi.REPO_API_FILENAME, StvnFileType.Defs.INSTANCE, StvnRepoApi.REPO_API_V1_STVN_D),
            false
        );

        // Instance payloads, modular payloads, binary frames, and non-STVN files must be hidden/disabled
        assertActionEligible(action, new LightVirtualFile("payload.commerce.stvn", "{}"), false);
        assertActionEligible(action, new LightVirtualFile("payload.commerce.stvn_i", "{}"), false);
        assertActionEligible(action, new LightVirtualFile("frame.commerce.stvn_b", ""), false);
        assertActionEligible(action, new LightVirtualFile("schema.commerce.stvn_bd", ""), false);
        assertActionEligible(action, new LightVirtualFile("README.md", "# Doc"), false);
    }

    /**
     * Verifies that Gate 1/2 rejection opens zero network connections, HTML-escapes all diagnostics,
     * lists multiple errors without {@code .findFirst()} truncation, and navigates the active editor
     * caret to the exact UTF-16 offset after astral emoji {@code // 🛰️🚀🧪}.
     *
     * @throws Exception if loopback spy server startup fails
     */
    public void testOfflinePreFlightRejectionZeroNetworkIoXmlEscapingAndAstralNavigation() throws Exception {
        AtomicInteger spyHttpHits = new AtomicInteger(0);
        HttpServer spyServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        spyServer.createContext("/", exchange -> {
            spyHttpHits.incrementAndGet();
            exchange.sendResponseHeaders(500, -1);
            exchange.close();
        });
        spyServer.start();
        try {
            int port = spyServer.getAddress().getPort();
            StvnRegistryProfile spyProfile = new StvnRegistryProfile(
                "spy-local",
                "Spy Local",
                ProfileScope.IDE_APPLICATION,
                ProfileEnvironmentTier.LOCAL_SANDBOX,
                "http://127.0.0.1:" + port,
                AuthMode.NONE,
                Optional.empty(),
                2_000,
                2_000
            );
            StvnRegistryProfileManager.getInstance(getProject()).applySettings(
                List.of(spyProfile),
                "spy-local",
                false,
                Map.of()
            );

            // 1. Multi-error schema with unknown type (E030), malformed regex containing HTML metacharacters (E013),
            // and negative zero -0.0 (E009) after 3 astral emoji (+3 UTF-16 shift)
            String invalidAstralSchema = """
                // 🛰️🚀🧪
                {
                  :meta {
                    #name "bad_orders"
                    #domain "commerce"
                    #kind #DEFS
                  }
                  :defs {
                    :BrokenRef :MissingType
                    :BrokenRegex { #regex "<unsafe>&[unclosed" } :String
                    :Price :Float
                    #NEG_ZERO :Price -0.0
                  }
                }
                """;
            var psiFile = myFixture.configureByText("bad_orders.commerce.stvn_d", invalidAstralSchema);
            VirtualFile vf = psiFile.getVirtualFile();

            PublishSchemaAction action = new PublishSchemaAction();
            AnActionEvent event = createActionEventForFile(vf);
            action.actionPerformed(event);

            assertEquals("Failed pre-flight must open 0 HTTP requests", 0, spyHttpHits.get());

            Optional<EmittedNotificationSnapshot> notifOpt =
                StvnRepositoryNotificationHelper.getLastNotificationSnapshot();
            assertTrue("Expected pre-flight failure notification", notifOpt.isPresent());
            EmittedNotificationSnapshot notif = notifOpt.get();
            assertEquals("STVN Schema Pre-Flight Failed", notif.title());
            assertEquals(NotificationType.ERROR, notif.type());
            assertFalse("Notification HTML must not contain raw unescaped '<unsafe>'",
                notif.htmlContent().contains("<unsafe>"));
            assertTrue("Notification HTML must contain XML-escaped '&lt;unsafe&gt;&amp;' from E013 diagnostic",
                notif.htmlContent().contains("&lt;unsafe&gt;&amp;"));
            assertTrue("Notification must include all errors without .findFirst() truncation (E030, E013, and E009)",
                notif.actions().size() >= 3
                    && notif.htmlContent().contains("E030")
                    && notif.htmlContent().contains("E013")
                    && notif.htmlContent().contains("E009"));

            // Invoke the navigation action targeting the -0.0 E009 diagnostic and verify exact UTF-16 caret offset
            int expectedNegZeroUtf16 = invalidAstralSchema.indexOf("-0.0");
            assertTrue(expectedNegZeroUtf16 > 0);
            AnAction negZeroOpenAction = notif.actions().getLast();
            negZeroOpenAction.actionPerformed(createNotificationActionEvent(vf, notif));

            Editor selectedEditor = FileEditorManager.getInstance(getProject()).getSelectedTextEditor();
            assertNotNull(selectedEditor);
            assertEquals(expectedNegZeroUtf16, selectedEditor.getCaretModel().getOffset());

            // 2. 1-stem #domain-less orders.stvn_d is also rejected offline at Gate 2 (E031) with 0 HTTP requests
            StvnRepositoryNotificationHelper.clearLastNotificationSnapshot();
            var domainlessPsi = myFixture.configureByText(
                "orders.stvn_d",
                """
                {
                  :meta {
                    #name "orders"
                    #kind #DEFS
                  }
                  :defs {
                    :OrderId :Int
                  }
                }
                """
            );
            action.actionPerformed(createActionEventForFile(domainlessPsi.getVirtualFile()));
            assertEquals("Gate 2 #domain-less rejection must open 0 HTTP requests", 0, spyHttpHits.get());
            EmittedNotificationSnapshot gate2Notif =
                StvnRepositoryNotificationHelper.getLastNotificationSnapshot().orElseThrow();
            assertTrue(gate2Notif.htmlContent().contains("E031"));
        } finally {
            spyServer.stop(0);
        }
    }

    /**
     * Verifies unsaved in-memory {@link Document} overlay reading and cross-file {@code .stvn_di}
     * astral diagnostic navigation into an included child module.
     */
    public void testUnsavedDocumentOverlayAndCrossFileModularNavigation() {
        var childPsi = myFixture.addFileToProject(
            "money.commerce.stvn_di",
            """
            // 🚀🧪 child module on disk
            {
              :meta {
                #name "money"
                #domain "commerce"
                #kind #DEFS_INCLUDE
              }
              :defs {
                :Money :Float
              }
            }
            """
        );
        var rootPsi = myFixture.addFileToProject(
            "checkout.commerce.stvn_di",
            """
            {
              :meta {
                #name "checkout"
                #domain "commerce"
                #kind #DEFS_INCLUDE
              }
              :defs {
                :include [ "money.commerce.stvn_di" ]
                :OrderTotal :Money
              }
            }
            """
        );

        // Mutate child Document in memory WITHOUT flushing to disk, injecting -0.0 after 2 astral emoji
        String unsavedChildText = """
            // 🚀🧪 unsaved edit
            {
              :meta {
                #name "money"
                #domain "commerce"
                #kind #DEFS_INCLUDE
              }
              :defs {
                :Money :Float
                #UNSAVED_BAD :Money -0.0
              }
            }
            """;
        Document childDoc = FileDocumentManager.getInstance().getDocument(childPsi.getVirtualFile());
        assertNotNull(childDoc);
        com.intellij.openapi.command.WriteCommandAction.runWriteCommandAction(
            getProject(),
            () -> childDoc.setText(unsavedChildText)
        );

        PublishSchemaAction action = new PublishSchemaAction();
        AnActionEvent rootEvent = createActionEventForFile(rootPsi.getVirtualFile());
        action.actionPerformed(rootEvent);

        EmittedNotificationSnapshot notif = StvnRepositoryNotificationHelper.getLastNotificationSnapshot().orElseThrow();
        assertEquals("STVN Schema Pre-Flight Failed", notif.title());
        assertTrue(notif.htmlContent().contains("money.commerce.stvn_di"));
        assertFalse(notif.actions().isEmpty());

        notif.actions().getFirst().actionPerformed(
            createNotificationActionEvent(rootPsi.getVirtualFile(), notif)
        );
        Editor activeEditor = FileEditorManager.getInstance(getProject()).getSelectedTextEditor();
        assertNotNull(activeEditor);
        assertEquals("money.commerce.stvn_di", activeEditor.getVirtualFile().getName());
        assertEquals(unsavedChildText.indexOf("-0.0"), activeEditor.getCaretModel().getOffset());
    }

    /**
     * Verifies mirrored {@code shared-fixtures/repository/{valid,projection,rejected}} conformance
     * through {@link StvnSchemaPreFlightService}, confirming modular {@code .stvn_di -> .stvn_d}
     * projection preserves identical 64-character SHA-256 {@code casHash} values.
     *
     * @throws Exception if mirrored fixture files cannot be read
     */
    public void testMirroredRepositoryFixturesPreFlightAndModularCasEquivalence() throws Exception {
        Path repoFixtures = resolveSharedFixturesRepositoryDir();
        StvnSchemaPreFlightService service = new StvnSchemaPreFlightService();

        // 1. Valid hermetic schemas
        VirtualFile ordersVf = copyFixtureIntoProject(
            repoFixtures.resolve("valid/orders.commerce.stvn_d"),
            "valid/orders.commerce.stvn_d"
        );
        PreFlightEvaluationOutcome ordersOut = service.evaluate(getProject(), ordersVf, Optional.empty());
        assertInstanceOf(ordersOut, PreFlightEvaluationOutcome.Ready.class);
        PreparedSchemaArtifact ordersArtifact = ((PreFlightEvaluationOutcome.Ready) ordersOut).artifact();
        assertFalse(ordersArtifact.modularInput());
        assertEquals("orders.commerce.stvn_d", ordersArtifact.canonicalSchemaName());
        assertEquals("commerce", ordersArtifact.domain());
        assertEquals(64, ordersArtifact.casHash().length());
        assertFalse(ordersArtifact.exportedTypes().isEmpty());

        // 2. Modular .stvn_di projection vs sibling expected .stvn_d CAS equivalence
        copyFixtureIntoProject(
            repoFixtures.resolve("projection/common_money.commerce.stvn_di"),
            "projection/common_money.commerce.stvn_di"
        );
        VirtualFile modularRootVf = copyFixtureIntoProject(
            repoFixtures.resolve("projection/checkout_root.commerce.stvn_di"),
            "projection/checkout_root.commerce.stvn_di"
        );
        VirtualFile expectedHermeticVf = copyFixtureIntoProject(
            repoFixtures.resolve("projection/checkout_root.commerce.stvn_d"),
            "projection/checkout_root.commerce.stvn_d"
        );

        PreFlightEvaluationOutcome modularOut = service.evaluate(getProject(), modularRootVf, Optional.empty());
        PreFlightEvaluationOutcome hermeticOut = service.evaluate(getProject(), expectedHermeticVf, Optional.empty());
        assertInstanceOf(modularOut, PreFlightEvaluationOutcome.Ready.class);
        assertInstanceOf(hermeticOut, PreFlightEvaluationOutcome.Ready.class);

        PreparedSchemaArtifact modularArt = ((PreFlightEvaluationOutcome.Ready) modularOut).artifact();
        PreparedSchemaArtifact hermeticArt = ((PreFlightEvaluationOutcome.Ready) hermeticOut).artifact();
        assertTrue(modularArt.modularInput());
        assertEquals("checkout_root.commerce.stvn_d", modularArt.canonicalSchemaName());
        assertEquals(
            "Modular .stvn_di pretty projection must produce identical 64-hex CAS hash as hermetic .stvn_d",
            hermeticArt.casHash(),
            modularArt.casHash()
        );

        // 3. Rejected Gate 2 fixtures
        List<String> rejectedSchemaFixtures = List.of(
            "rejected/gate1_multi_stem_fragment.a.b.stvn_d",
            "rejected/gate2_domain_mismatch_slot1.commerce.stvn_d",
            "rejected/gate2_missing_domain_astral_usv.stvn_d",
            "rejected/gate2_name_mismatch_promoted.commerce.stvn_d",
            "rejected/gate2_negative_zero_const.commerce.stvn_d"
        );
        for (String relPath : rejectedSchemaFixtures) {
            VirtualFile badVf = copyFixtureIntoProject(repoFixtures.resolve(relPath), relPath);
            PreFlightEvaluationOutcome badOut = service.evaluate(getProject(), badVf, Optional.empty());
            assertTrue("Expected Rejected outcome for " + relPath, badOut instanceof PreFlightEvaluationOutcome.Rejected);
            assertFalse(((PreFlightEvaluationOutcome.Rejected) badOut).errors().isEmpty());
        }

        // 4. Verify PublishSchemaAction hands off Ready artifact cleanly to StvnPublishWorkflowCoordinator
        AtomicReference<Optional<PreparedSchemaArtifact>> handedOff = new AtomicReference<>(Optional.empty());
        StvnPublishWorkflowCoordinator.getInstance(getProject())
            .setWorkflowInterceptor(Optional.of(art -> handedOff.set(Optional.of(art))));
        new PublishSchemaAction().actionPerformed(createActionEventForFile(modularRootVf));
        assertTrue(handedOff.get().isPresent());
        assertEquals(modularArt.casHash(), handedOff.get().get().casHash());
    }

    private VirtualFile copyFixtureIntoProject(Path sourcePath, String targetRelativePath) throws Exception {
        assertTrue("Expected mirrored repository fixture: " + sourcePath, Files.exists(sourcePath));
        String content = Files.readString(sourcePath, StandardCharsets.UTF_8);
        return myFixture.addFileToProject(targetRelativePath, content).getVirtualFile();
    }

    private void assertActionEligible(PublishSchemaAction action, VirtualFile file, boolean expected) {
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

    private AnActionEvent createNotificationActionEvent(
        VirtualFile file,
        EmittedNotificationSnapshot snapshot
    ) {
        var builder = SimpleDataContext.builder()
            .add(CommonDataKeys.PROJECT, getProject())
            .add(CommonDataKeys.VIRTUAL_FILE, file);
        snapshot.notification().ifPresent(n -> builder.add(Notification.KEY, n));
        return TestActionEvent.createTestEvent(builder.build());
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
