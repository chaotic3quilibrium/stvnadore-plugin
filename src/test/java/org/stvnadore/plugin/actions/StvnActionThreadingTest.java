package org.stvnadore.plugin.actions;

import com.intellij.notification.NotificationGroupManager;
import com.intellij.openapi.actionSystem.ActionGroup;
import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.options.Configurable;
import com.intellij.openapi.options.ConfigurableEP;
import com.intellij.testFramework.TestActionEvent;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import org.jspecify.annotations.NullMarked;
import org.stvnadore.plugin.repository.StvnRepositoryNotificationHelper;
import org.stvnadore.plugin.settings.StvnConfigurable;
import org.stvnadore.plugin.settings.StvnRegistrySettingsConfigurable;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

/**
 * Platform test suite verifying that all 19 active STVN 2.1.0 plugin popup groups and actions
 * declare {@link ActionUpdateThread#BGT}, that {@code PublishSchemaAction},
 * {@code EvolveSchemaNominalEpochAction}, {@code BrowseRemoteSchemaRegistryAction}, and
 * Three-Tier {@code STVN Schema Registries} extensions are cleanly registered, and that retired
 * pre-GA {@code .idea/stvn_repository.xml} prototype extensions remain permanently absent.
 */
@NullMarked
public final class StvnActionThreadingTest extends BasePlatformTestCase {

    private static final String RETIRED_REPO_SETTINGS_CLASS =
        "org.stvnadore.plugin.settings.StvnRepositorySettings";
    private static final String RETIRED_REPO_CONFIGURABLE_CLASS =
        "org.stvnadore.plugin.settings.StvnRepositorySettingsConfigurable";
    private static final String RETIRED_REPO_DISPLAY_NAME = "STVN Schema Repository";
    private static final String RETIRED_REPO_NOTIFICATION_GROUP = "STVN Repository Group";
    private static final String ACTIVE_WORKSPACE_NOTIFICATION_GROUP = "STVN Workspace Group";
    private static final String ACTIVE_REGISTRY_NOTIFICATION_GROUP =
        StvnRepositoryNotificationHelper.NOTIFICATION_GROUP_ID;

    private static final List<String> REGISTERED_ACTION_IDS = List.of(
        PublishSchemaAction.ACTION_ID,
        EvolveSchemaNominalEpochAction.ACTION_ID,
        BrowseRemoteSchemaRegistryAction.ACTION_ID,
        "org.stvnadore.plugin.browser.StvnBrowseNamespaceAction",
        "org.stvnadore.plugin.actions.StvnEditorPopupMenu",
        "org.stvnadore.plugin.actions.StvnExtractSchemaMenuGroup",
        "org.stvnadore.plugin.actions.StvnExtractPayloadMenuGroup",
        "org.stvnadore.plugin.actions.StvnCanonicalizeInPlaceMenuGroup",
        "org.stvnadore.plugin.actions.StvnCopyHermeticSchemaPrettyAction",
        "org.stvnadore.plugin.actions.StvnCopyHermeticSchemaCompactCasAction",
        "org.stvnadore.plugin.actions.StvnExportHermeticSchemaPrettyAction",
        "org.stvnadore.plugin.actions.StvnExportHermeticSchemaCompactCasAction",
        "org.stvnadore.plugin.actions.StvnBuildExportSchemaCompactCasAction",
        "org.stvnadore.plugin.actions.StvnCopyHermeticPayloadPrettyAction",
        "org.stvnadore.plugin.actions.StvnCopyHermeticPayloadCompactAction",
        "org.stvnadore.plugin.actions.StvnExportHermeticPayloadPrettyAction",
        "org.stvnadore.plugin.actions.StvnExportHermeticPayloadCompactAction",
        "org.stvnadore.plugin.actions.StvnReplaceBufferPrettyIrAction",
        "org.stvnadore.plugin.actions.StvnReplaceBufferCompactIrAction"
    );

    private static final List<Class<? extends AnAction>> ACTION_CLASSES = List.of(
        PublishSchemaAction.class,
        EvolveSchemaNominalEpochAction.class,
        BrowseRemoteSchemaRegistryAction.class,
        org.stvnadore.plugin.browser.StvnBrowseNamespaceAction.class,
        StvnEditorPopupMenuGroup.class,
        StvnExtractSchemaMenuGroup.class,
        StvnExtractPayloadMenuGroup.class,
        StvnCanonicalizeInPlaceMenuGroup.class,
        StvnCopyHermeticSchemaPrettyAction.class,
        StvnCopyHermeticSchemaCompactCasAction.class,
        StvnExportHermeticSchemaPrettyAction.class,
        StvnExportHermeticSchemaCompactCasAction.class,
        StvnBuildExportSchemaCompactCasAction.class,
        StvnCopyHermeticPayloadPrettyAction.class,
        StvnCopyHermeticPayloadCompactAction.class,
        StvnExportHermeticPayloadPrettyAction.class,
        StvnExportHermeticPayloadCompactAction.class,
        StvnReplaceBufferPrettyIrAction.class,
        StvnReplaceBufferCompactIrAction.class
    );

    /**
     * Verifies that all 19 active 2.1.0 actions and groups registered in {@code plugin.xml}
     * resolve in {@link ActionManager} and return {@link ActionUpdateThread#BGT}.
     */
    public void testRegisteredPluginActionsDeclareBgtUpdateThread() {
        assertEquals("Expected 19 active 2.1.0 registered STVN action/group IDs", 19, REGISTERED_ACTION_IDS.size());
        var actionManager = ActionManager.getInstance();
        for (var actionId : REGISTERED_ACTION_IDS) {
            var action = actionManager.getAction(actionId);
            assertNotNull("Action must be registered in ActionManager: " + actionId, action);
            assertEquals("Action '" + actionId + "' must declare ActionUpdateThread.BGT",
                ActionUpdateThread.BGT, action.getActionUpdateThread());
        }
    }

    /**
     * Verifies that each action and group class directly instantiates and declares {@link ActionUpdateThread#BGT}.
     *
     * @throws Exception if reflective instantiation fails
     */
    public void testActionClassesDeclareBgtUpdateThread() throws Exception {
        for (var clazz : ACTION_CLASSES) {
            var ctor = clazz.getDeclaredConstructor();
            ctor.setAccessible(true);
            AnAction action = ctor.newInstance();
            assertEquals("Class '" + clazz.getSimpleName() + "' must declare ActionUpdateThread.BGT",
                ActionUpdateThread.BGT, action.getActionUpdateThread());
        }
    }

    /**
     * Verifies Phase 5A ({@code US-PUB-10} &amp; {@code US-PUB-11}) runtime registration parity
     * and permanent excision of the retired pre-GA {@code .idea/stvn_repository.xml} prototype.
     *
     * @throws Exception if {@code plugin.xml} DOM parsing fails
     */
    public void testPhase5ARegistrySurfaceRegisteredAndRetiredPrototypeExcised() throws Exception {
        var actionManager = ActionManager.getInstance();

        // 1. PublishSchemaAction is registered inside StvnEditorPopupMenu (STVN >) and BuildMenu, not cluttering top-level popups
        AnAction publishAction = actionManager.getAction(PublishSchemaAction.ACTION_ID);
        assertInstanceOf(publishAction, PublishSchemaAction.class);
        assertEquals("Publish Schema to Repository...", publishAction.getTemplatePresentation().getText());

        AnAction evolveAction = actionManager.getAction(EvolveSchemaNominalEpochAction.ACTION_ID);
        assertInstanceOf(evolveAction, EvolveSchemaNominalEpochAction.class);
        assertEquals("Evolve Schema to Next Nominal Epoch...", evolveAction.getTemplatePresentation().getText());

        AnAction browseRegistryAction = actionManager.getAction(BrowseRemoteSchemaRegistryAction.ACTION_ID);
        assertInstanceOf(browseRegistryAction, BrowseRemoteSchemaRegistryAction.class);
        assertEquals("Browse Remote Schema Registry...", browseRegistryAction.getTemplatePresentation().getText());

        var probeEvent = TestActionEvent.createTestEvent();
        ActionGroup stvnPopup = (ActionGroup) actionManager.getAction("org.stvnadore.plugin.actions.StvnEditorPopupMenu");
        ActionGroup buildMenu = (ActionGroup) actionManager.getAction("BuildMenu");
        ActionGroup toolsMenu = (ActionGroup) actionManager.getAction("ToolsMenu");
        ActionGroup editorPopup = (ActionGroup) actionManager.getAction("EditorPopupMenu");
        ActionGroup projectViewPopup = (ActionGroup) actionManager.getAction("ProjectViewPopupMenu");
        assertNotNull(stvnPopup);
        assertNotNull(buildMenu);
        assertNotNull(toolsMenu);
        assertNotNull(editorPopup);
        assertNotNull(projectViewPopup);

        assertTrue(
            "STVN popup menu group must contain PublishSchemaAction",
            Arrays.stream(stvnPopup.getChildren(probeEvent)).anyMatch(a -> a instanceof PublishSchemaAction)
        );
        assertTrue(
            "STVN popup menu group must contain EvolveSchemaNominalEpochAction",
            Arrays.stream(stvnPopup.getChildren(probeEvent)).anyMatch(a -> a instanceof EvolveSchemaNominalEpochAction)
        );
        assertTrue(
            "STVN popup menu group must contain BrowseRemoteSchemaRegistryAction",
            Arrays.stream(stvnPopup.getChildren(probeEvent)).anyMatch(a -> a instanceof BrowseRemoteSchemaRegistryAction)
        );
        assertTrue(
            "BuildMenu must contain PublishSchemaAction",
            Arrays.stream(buildMenu.getChildren(probeEvent)).anyMatch(a -> a instanceof PublishSchemaAction)
        );
        assertTrue(
            "ToolsMenu must contain BrowseRemoteSchemaRegistryAction",
            Arrays.stream(toolsMenu.getChildren(probeEvent)).anyMatch(a -> a instanceof BrowseRemoteSchemaRegistryAction)
        );
        assertTrue(
            "Top-level EditorPopupMenu must not directly list PublishSchemaAction, EvolveSchemaNominalEpochAction, or BrowseRemoteSchemaRegistryAction outside STVN >",
            Arrays.stream(editorPopup.getChildren(probeEvent))
                .noneMatch(a -> a instanceof PublishSchemaAction
                    || a instanceof EvolveSchemaNominalEpochAction
                    || a instanceof BrowseRemoteSchemaRegistryAction)
        );
        assertTrue(
            "Top-level ProjectViewPopupMenu must not directly list PublishSchemaAction, EvolveSchemaNominalEpochAction, or BrowseRemoteSchemaRegistryAction outside STVN >",
            Arrays.stream(projectViewPopup.getChildren(probeEvent))
                .noneMatch(a -> a instanceof PublishSchemaAction
                    || a instanceof EvolveSchemaNominalEpochAction
                    || a instanceof BrowseRemoteSchemaRegistryAction)
        );

        // 2. StvnRegistrySettingsConfigurable is registered under PROJECT_CONFIGURABLE (parentId="tools", nonDefaultProject="true")
        List<ConfigurableEP<Configurable>> projectConfigurables =
            Configurable.PROJECT_CONFIGURABLE.getExtensions(getProject());
        List<ConfigurableEP<Configurable>> appConfigurables =
            Configurable.APPLICATION_CONFIGURABLE.getExtensionList();
        assertNoRetiredRepositoryConfigurable(projectConfigurables, "Configurable.PROJECT_CONFIGURABLE");
        assertNoRetiredRepositoryConfigurable(appConfigurables, "Configurable.APPLICATION_CONFIGURABLE");
        assertTrue(
            "Active StvnConfigurable ('STVN') must remain registered",
            projectConfigurables.stream().anyMatch(ep -> StvnConfigurable.class.getName().equals(ep.instanceClass))
        );
        assertTrue(
            "StvnRegistrySettingsConfigurable ('STVN Schema Registries') must be registered under Tools",
            projectConfigurables.stream().anyMatch(ep ->
                StvnRegistrySettingsConfigurable.class.getName().equals(ep.instanceClass)
                    && "tools".equals(ep.parentId)
                    && ep.nonDefaultProject)
        );

        // 3. Retired .idea/stvn_repository.xml is never created or registered
        String basePath = getProject().getBasePath();
        if (basePath != null) {
            Path legacyRepoXml = Path.of(basePath, ".idea", "stvn_repository.xml");
            assertFalse("Retired .idea/stvn_repository.xml must never be created", Files.exists(legacyRepoXml));
        }
        assertRetiredRepositoryServiceAbsentFromPluginXml();

        // 4. Active notification groups registered while retired group stays absent
        var notificationManager = NotificationGroupManager.getInstance();
        assertFalse(
            "Retired 'STVN Repository Group' must remain unregistered",
            notificationManager.isGroupRegistered(RETIRED_REPO_NOTIFICATION_GROUP)
        );
        assertTrue(
            "Active 'STVN Workspace Group' must remain registered",
            notificationManager.isGroupRegistered(ACTIVE_WORKSPACE_NOTIFICATION_GROUP)
        );
        assertTrue(
            "Active 'STVN Schema Registry' notification group must be registered",
            notificationManager.isGroupRegistered(ACTIVE_REGISTRY_NOTIFICATION_GROUP)
        );
    }

    private static void assertNoRetiredRepositoryConfigurable(
            List<? extends ConfigurableEP<?>> configurables,
            String scopeLabel
    ) {
        for (ConfigurableEP<?> ep : configurables) {
            assertFalse(
                scopeLabel + " must not register retired " + RETIRED_REPO_CONFIGURABLE_CLASS,
                RETIRED_REPO_CONFIGURABLE_CLASS.equals(ep.instanceClass)
            );
            assertFalse(
                scopeLabel + " must not declare retired displayName '" + RETIRED_REPO_DISPLAY_NAME + "'",
                RETIRED_REPO_DISPLAY_NAME.equals(ep.displayName)
            );
            if (ep.children != null && !ep.children.isEmpty()) {
                assertNoRetiredRepositoryConfigurable(ep.children, scopeLabel + " -> children");
            }
        }
    }

    private static void assertRetiredRepositoryServiceAbsentFromPluginXml() throws Exception {
        Path pluginXml = findProjectRoot().toPath().resolve("src/main/resources/META-INF/plugin.xml");
        assertTrue("Expected META-INF/plugin.xml at " + pluginXml, Files.isRegularFile(pluginXml));
        Document xmlDoc = DocumentBuilderFactory.newInstance()
            .newDocumentBuilder()
            .parse(pluginXml.toFile());
        for (String tagName : List.of("projectService", "applicationService")) {
            NodeList serviceNodes = xmlDoc.getElementsByTagName(tagName);
            for (int i = 0; i < serviceNodes.getLength(); i++) {
                Element el = (Element) serviceNodes.item(i);
                assertFalse(
                    "plugin.xml <" + tagName + "> must not register retired " + RETIRED_REPO_SETTINGS_CLASS,
                    RETIRED_REPO_SETTINGS_CLASS.equals(el.getAttribute("serviceImplementation"))
                );
            }
        }
    }

    private static File findProjectRoot() {
        File current = new File(".").getAbsoluteFile();
        while (current != null) {
            if (new File(current, "build.gradle.kts").exists() && new File(current, "src/main/resources").exists()) {
                return current;
            }
            current = current.getParentFile();
        }
        return new File(".");
    }
}
