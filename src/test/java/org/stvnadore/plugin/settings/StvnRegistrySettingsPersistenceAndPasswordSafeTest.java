package org.stvnadore.plugin.settings;

import com.intellij.configurationStore.XmlSerializer;
import com.intellij.openapi.options.ConfigurationException;
import com.intellij.openapi.util.JDOMUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import com.intellij.util.ui.JBUI;
import com.sun.net.httpserver.HttpServer;
import org.jdom.Element;
import org.jspecify.annotations.NullMarked;
import org.stvnadore.repository.client.HealthOutcome;
import org.stvnadore.repository.codec.RepoApiWireCodec;
import org.stvnadore.repository.protocol.AuthMode;
import org.stvnadore.repository.protocol.RegistryMode;
import org.stvnadore.repository.protocol.ServerHealth;

import javax.swing.JComponent;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Platform verification suite covering the Three-Tier STVN Schema Registry settings persistence
 * topology, public OpenAPI {@code PasswordSafe} Bearer token round-trips and orphan cleanup,
 * zero-secret XML serialization guarantees, and live {@code application/stvn-bin; proto=1}
 * {@code Test Connection} probes enforcing the {@code #LOCAL_SANDBOX} mode safety latch on
 * {@code STAGING} and {@code PRODUCTION} profiles ({@code US-PUB-10}).
 */
@NullMarked
public final class StvnRegistrySettingsPersistenceAndPasswordSafeTest extends BasePlatformTestCase {

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        StvnApplicationRegistries.getInstance().noStateLoaded();
        StvnProjectRegistries.getInstance(getProject()).setProfiles(List.of());
        StvnWorkspaceRegistryState ws = StvnWorkspaceRegistryState.getInstance(getProject());
        ws.setActiveProfileId("");
        ws.setLocalFastPublishOnClean201(false);
        ws.setLastBrowserDomainFilter("");
    }

    /**
     * Verifies pre-seeding of {@code Local Sandbox}, zero Bearer token substrings anywhere in
     * serialized IDE / Project / Workspace XML trees, and automatic {@code PasswordSafe} orphan
     * token deletion when profiles are removed.
     */
    public void testThreeTierPersistencePasswordSafeRoundTripZeroXmlSecretsAndOrphanPurge() {
        StvnRegistryProfileManager manager = StvnRegistryProfileManager.getInstance(getProject());
        StvnRegistryCredentialStore creds = manager.credentialStore();

        // 1. Pre-seeded Local Sandbox
        List<StvnRegistryProfile> initialIde = manager.getIdeProfiles();
        assertEquals(1, initialIde.size());
        assertEquals(StvnRegistryProfile.LOCAL_SANDBOX_ID, initialIde.getFirst().id());
        assertEquals("http://127.0.0.1:8080", initialIde.getFirst().baseUrl());

        // 2. Save IDE + Project profiles with sensitive Bearer tokens
        String secretIdeToken = "stvn_tok_IDE_SUPER_SECRET_991122";
        String secretProjToken = "stvn_tok_PROJ_SUPER_SECRET_883344";

        StvnRegistryProfile personalOrg = new StvnRegistryProfile(
            "personal-org",
            "Personal Org Registry",
            ProfileScope.IDE_APPLICATION,
            ProfileEnvironmentTier.STAGING,
            "https://personal.registry.example.com",
            AuthMode.API_TOKEN,
            Optional.of("analytics"),
            4_000,
            12_000
        );
        StvnRegistryProfile sharedProd = new StvnRegistryProfile(
            "team-prod",
            "Team Production",
            ProfileScope.PROJECT_SHARED,
            ProfileEnvironmentTier.PRODUCTION,
            "https://prod.registry.example.com",
            AuthMode.API_TOKEN,
            Optional.of("commerce"),
            5_000,
            20_000
        );

        manager.applySettings(
            List.of(initialIde.getFirst(), personalOrg, sharedProd),
            "team-prod",
            true,
            Map.of(
                "personal-org", Optional.of(secretIdeToken),
                "team-prod", Optional.of(secretProjToken)
            )
        );
        StvnWorkspaceRegistryState.getInstance(getProject()).setLastBrowserDomainFilter("commerce");

        try {
            // Verify PasswordSafe retrieval
            assertEquals(Optional.of(secretIdeToken), creds.getBearerToken("personal-org"));
            assertEquals(Optional.of(secretProjToken), creds.getBearerToken("team-prod"));

            // Verify serialized XML across all 3 tiers contains ZERO secret token substrings
            Element appXml = XmlSerializer.serialize(StvnApplicationRegistries.getInstance().getState());
            Element projXml = XmlSerializer.serialize(StvnProjectRegistries.getInstance(getProject()).getState());
            Element wsXml = XmlSerializer.serialize(StvnWorkspaceRegistryState.getInstance(getProject()).getState());

            String appXmlText = appXml != null ? JDOMUtil.writeElement(appXml) : "";
            String projXmlText = projXml != null ? JDOMUtil.writeElement(projXml) : "";
            String wsXmlText = wsXml != null ? JDOMUtil.writeElement(wsXml) : "";

            assertFalse("Application XML must never contain Bearer token", appXmlText.contains(secretIdeToken));
            assertFalse("Application XML must never contain Bearer token", appXmlText.contains(secretProjToken));
            assertFalse("Project XML must never contain Bearer token", projXmlText.contains(secretIdeToken));
            assertFalse("Project XML must never contain Bearer token", projXmlText.contains(secretProjToken));
            assertFalse("Workspace XML must never contain Bearer token", wsXmlText.contains(secretIdeToken));
            assertFalse("Workspace XML must never contain Bearer token", wsXmlText.contains(secretProjToken));

            assertTrue("Project XML must persist team-prod profile ID", projXmlText.contains("team-prod"));
            assertEquals("team-prod", manager.resolveActiveProfile().orElseThrow().id());
            assertTrue(StvnWorkspaceRegistryState.getInstance(getProject()).isLocalFastPublishOnClean201());
            assertEquals("commerce", StvnWorkspaceRegistryState.getInstance(getProject()).getLastBrowserDomainFilter());

            // 3. Delete personal-org and verify orphaned PasswordSafe token is automatically purged
            manager.applySettings(
                List.of(initialIde.getFirst(), sharedProd),
                "team-prod",
                false,
                Map.of()
            );
            assertTrue(
                "Deleted profile credential must be purged from PasswordSafe",
                creds.getBearerToken("personal-org").isEmpty()
            );
            assertEquals(
                "Retained profile credential must remain intact in PasswordSafe",
                Optional.of(secretProjToken),
                creds.getBearerToken("team-prod")
            );
        } finally {
            creds.deleteBearerToken("personal-org");
            creds.deleteBearerToken("team-prod");
        }
    }

    /**
     * Verifies {@link StvnRegistrySettingsConfigurable} live {@code Test Connection} over canonical
     * {@code 0x87} {@code application/stvn-bin; proto=1} frames and confirms {@code apply()} throws
     * {@link ConfigurationException} when a {@code STAGING} or {@code PRODUCTION} profile probes a
     * server reporting {@link RegistryMode#LOCAL_SANDBOX}.
     *
     * @throws Exception if loopback HTTP server startup fails
     */
    public void testConfigurableLiveTestConnectionAndLocalSandboxMismatchBlock() throws Exception {
        AtomicReference<RegistryMode> reportedMode = new AtomicReference<>(RegistryMode.LOCAL_SANDBOX);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/health", exchange -> {
            ServerHealth health = new ServerHealth(
                "2.1.0",
                "2.1.0",
                reportedMode.get(),
                AuthMode.API_TOKEN,
                false,
                true,
                true,
                Optional.of("ci-publisher"),
                List.of("commerce")
            );
            byte[] payload = RepoApiWireCodec.encodeServerHealthBinary(health);
            exchange.getResponseHeaders().set("Content-Type", "application/stvn-bin; proto=1");
            exchange.sendResponseHeaders(200, payload.length);
            exchange.getResponseBody().write(payload);
            exchange.close();
        });
        server.start();

        StvnRegistryCredentialStore creds =
            StvnRegistryProfileManager.getInstance(getProject()).credentialStore();
        try {
            int port = server.getAddress().getPort();
            StvnRegistrySettingsConfigurable configurable = new StvnRegistrySettingsConfigurable(getProject());
            configurable.createComponent();

            StvnRegistryProfile stagingLoopback = new StvnRegistryProfile(
                "loopback-staging",
                "Loopback Staging",
                ProfileScope.PROJECT_SHARED,
                ProfileEnvironmentTier.STAGING,
                "http://127.0.0.1:" + port,
                AuthMode.API_TOKEN,
                Optional.of("commerce"),
                3_000,
                5_000
            );
            configurable.setEditedProfiles(List.of(stagingLoopback));
            configurable.setDraftBearerToken("loopback-staging", Optional.of("tok_loopback_test_123"));

            // 1. Server reports #LOCAL_SANDBOX against STAGING profile -> Test Connection warns & apply() throws ConfigurationException
            HealthOutcome sandboxOutcome = configurable.runTestConnectionForProfile(stagingLoopback);
            assertInstanceOf(sandboxOutcome, HealthOutcome.Healthy.class);
            assertTrue(configurable.getLastConnectionVerdictText().contains("#LOCAL_SANDBOX"));

            try {
                configurable.apply();
                fail("Expected ConfigurationException when saving STAGING profile probed as #LOCAL_SANDBOX");
            } catch (ConfigurationException expected) {
                assertTrue(String.valueOf(expected.getMessageHtml()).contains("#LOCAL_SANDBOX"));
            }

            // 2. Switch server to #IMMUTABLE and re-run Test Connection -> apply() succeeds!
            reportedMode.set(RegistryMode.IMMUTABLE);
            HealthOutcome immutableOutcome = configurable.runTestConnectionForProfile(stagingLoopback);
            assertInstanceOf(immutableOutcome, HealthOutcome.Healthy.class);
            assertTrue(configurable.getLastConnectionVerdictText().contains("IMMUTABLE"));

            configurable.apply();
            assertFalse(configurable.isModified());
            assertEquals(1, StvnRegistryProfileManager.getInstance(getProject()).getProjectProfiles().size());
            assertEquals(Optional.of("tok_loopback_test_123"), creds.getBearerToken("loopback-staging"));
            configurable.disposeUIResources();
        } finally {
            creds.deleteBearerToken("loopback-staging");
            server.stop(0);
        }
    }

    /**
     * Verifies Phase 5D Finding 1 and Finding 2 on {@link StvnRegistrySettingsConfigurable}:
     * non-blank initial {@code Local Sandbox} selection and {@code >= 360 px} scaled width,
     * zero blank {@code ""} items in {@code activeProfileCombo}, live {@code idField}/{@code nameField}
     * active-profile tracking and staged Bearer token migration across Swing {@code setText}
     * remove/insert cycles, clean {@code isModified() == false} after {@code apply()} when IDE and
     * Project profiles coexist, active-only dirty detection, and deterministic fallback selection
     * upon deleting ({@code -}) the active row.
     *
     * @throws Exception if {@code ConfigurationException} occurs unexpectedly
     */
    public void testInitialActiveProfileComboNonBlankWidthLiveEditSyncTokenMigrationAndDeleteFallback()
        throws Exception {
        StvnRegistryProfileManager manager = StvnRegistryProfileManager.getInstance(getProject());
        StvnRegistryCredentialStore creds = manager.credentialStore();
        StvnRegistrySettingsConfigurable configurable = new StvnRegistrySettingsConfigurable(getProject());
        try {
            configurable.createComponent();
            configurable.reset();

            // 1. Finding 1: Initial open on fresh project (workspace activeProfileId == "") renders Local Sandbox at readable width
            assertEquals("", StvnWorkspaceRegistryState.getInstance(getProject()).getActiveProfileId());
            assertFalse(
                "activeProfileCombo must never contain a blank '' entry",
                configurable.getActiveProfileComboItemIds().contains("")
            );
            assertEquals("local-sandbox", configurable.getSelectedActiveProfileId());
            assertEquals(
                "Local Sandbox [Local Sandbox] \u2014 http://127.0.0.1:8080",
                configurable.getRenderedActiveProfileText()
            );
            assertTrue(
                "activeProfileCombo preferred width must be >= JBUI.scale(360), got: "
                    + configurable.getActiveProfileComboPreferredWidth(),
                configurable.getActiveProfileComboPreferredWidth() >= JBUI.scale(360)
            );
            assertFalse("Unmodified settings page must not start dirty", configurable.isModified());

            // 2. Stage B '+' workflow: add Project (.idea) row, stage Bearer token, then rename ID & display name
            configurable.clickAddProfileForTest();
            assertEquals("registry-2", configurable.getSelectedActiveProfileId());
            configurable.typeSelectedRowBearerTokenForTest("tok_stage_b_migrated_secret");

            // JTextField.setText exercises AbstractDocument.replace (removeUpdate "" -> insertUpdate "local-prod-sim")
            configurable.editSelectedRowFieldsForTest(
                ProfileScope.PROJECT_SHARED,
                "local-prod-sim",
                "Local Production Sim",
                ProfileEnvironmentTier.PRODUCTION,
                "http://127.0.0.1:8080",
                AuthMode.API_TOKEN
            );
            assertEquals("local-prod-sim", configurable.getSelectedActiveProfileId());
            assertEquals(
                "Local Production Sim [Production] \u2014 http://127.0.0.1:8080",
                configurable.getRenderedActiveProfileText()
            );
            assertTrue(configurable.isModified());

            configurable.apply();
            assertFalse(
                "isModified() must reset to false after apply() even when IDE and Project profiles coexist",
                configurable.isModified()
            );
            assertEquals("local-prod-sim", manager.resolveActiveProfile().orElseThrow().id());
            assertEquals(
                Optional.of("tok_stage_b_migrated_secret"),
                creds.getBearerToken("local-prod-sim")
            );

            // 3. Changing ONLY activeProfileCombo must mark configurable dirty and persist on apply()
            configurable.selectActiveProfileInComboForTest("local-sandbox");
            assertEquals("local-sandbox", configurable.getSelectedActiveProfileId());
            assertTrue("Changing only activeProfileCombo must trigger isModified() == true", configurable.isModified());
            configurable.apply();
            assertFalse(configurable.isModified());
            assertEquals("local-sandbox", manager.resolveActiveProfile().orElseThrow().id());

            // 4. Re-select 'local-prod-sim' as active, duplicate, then delete ('-') the active row -> deterministic fallback
            configurable.selectActiveProfileInComboForTest("local-prod-sim");
            configurable.apply();
            assertEquals("local-prod-sim", configurable.getSelectedActiveProfileId());

            configurable.selectProfileTableRowForTest(1);
            configurable.clickDuplicateProfileForTest();
            assertTrue(configurable.getActiveProfileComboItemIds().contains("local-prod-sim-2"));

            // Select row 1 ('local-prod-sim') and remove it -> active selection falls back deterministically (never blank)
            configurable.selectProfileTableRowForTest(1);
            configurable.clickRemoveProfileForTest();
            assertFalse(configurable.getSelectedActiveProfileId().isEmpty());
            assertFalse(configurable.getRenderedActiveProfileText().isEmpty());
            assertEquals("local-prod-sim-2", configurable.getSelectedActiveProfileId());
        } finally {
            configurable.disposeUIResources();
            creds.deleteBearerToken("registry-2");
            creds.deleteBearerToken("local-prod-sim");
            creds.deleteBearerToken("local-prod-sim-2");
        }
    }

    /**
     * Verifies Phase 5D Finding 3: a long (~200-character) {@code Test Connection} verdict renders
     * inside a word-wrapping read-only component without expanding {@code rootPanel}'s preferred
     * horizontal width.
     *
     * @throws Exception if loopback HTTP server startup fails
     */
    public void testLongTestConnectionVerdictWrapsMultiLineWithoutHorizontalExpansion() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/v1/health", exchange -> {
            ServerHealth health = new ServerHealth(
                "2.1.0",
                "2.1.0",
                RegistryMode.LOCAL_SANDBOX,
                AuthMode.NONE,
                false,
                true,
                true,
                Optional.empty(),
                List.of()
            );
            byte[] payload = RepoApiWireCodec.encodeServerHealthBinary(health);
            exchange.getResponseHeaders().set("Content-Type", "application/stvn-bin; proto=1");
            exchange.sendResponseHeaders(200, payload.length);
            exchange.getResponseBody().write(payload);
            exchange.close();
        });
        server.start();

        StvnRegistrySettingsConfigurable configurable = new StvnRegistrySettingsConfigurable(getProject());
        try {
            int port = server.getAddress().getPort();
            JComponent rootComp = configurable.createComponent();
            configurable.reset();
            assertTrue(configurable.isTestConnectionStatusWordWrapped());

            int baselinePrefWidth = rootComp.getPreferredSize().width;
            StvnRegistryProfile longNamedStaging = new StvnRegistryProfile(
                "corp-staging-west",
                "Enterprise Corporate Staging Registry West-2",
                ProfileScope.PROJECT_SHARED,
                ProfileEnvironmentTier.STAGING,
                "http://127.0.0.1:" + port,
                AuthMode.NONE,
                Optional.empty(),
                3_000,
                5_000
            );
            configurable.setEditedProfiles(List.of(longNamedStaging));

            configurable.runTestConnectionForProfile(longNamedStaging);
            String verdict = configurable.getLastConnectionVerdictText();
            assertTrue("Expected >= 180-char status message, got: " + verdict.length(), verdict.length() >= 180);
            assertEquals(
                "Long Test Connection status readout must wrap without widening rootPanel preferred width",
                baselinePrefWidth,
                rootComp.getPreferredSize().width
            );
        } finally {
            configurable.disposeUIResources();
            server.stop(0);
        }
    }
}
