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
import org.stvnadore.plugin.settings.StvnConfigurable;
import org.stvnadore.plugin.settings.StvnRepositorySettings;
import org.stvnadore.plugin.settings.StvnRepositorySettingsConfigurable;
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
 * Platform test suite verifying that all 16 active 2.0.0 GA STVN plugin popup groups and actions
 * declare {@link ActionUpdateThread#BGT} and that tucked prototype repository extensions remain
 * unregistered from the 2.0.0 GA runtime surface ({@code US-PUB-00} / {@code D0-A}).
 */
@NullMarked
public final class StvnActionThreadingTest extends BasePlatformTestCase {

    private static final String TUCKED_PUBLISH_ACTION_ID = "org.stvnadore.plugin.actions.PublishSchemaAction";
    private static final String TUCKED_REPO_SETTINGS_CLASS = StvnRepositorySettings.class.getName();
    private static final String TUCKED_REPO_CONFIGURABLE_CLASS = StvnRepositorySettingsConfigurable.class.getName();
    private static final String TUCKED_REPO_DISPLAY_NAME = "STVN Schema Repository";
    private static final String TUCKED_REPO_NOTIFICATION_GROUP = "STVN Repository Group";
    private static final String ACTIVE_WORKSPACE_NOTIFICATION_GROUP = "STVN Workspace Group";

    private static final List<String> REGISTERED_ACTION_IDS = List.of(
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
     * Verifies that all 16 active 2.0.0 GA actions and groups registered in {@code plugin.xml}
     * resolve in {@link ActionManager} and return {@link ActionUpdateThread#BGT}.
     */
    public void testRegisteredPluginActionsDeclareBgtUpdateThread() {
        assertEquals("Expected 16 active 2.0.0 GA registered STVN action/group IDs", 16, REGISTERED_ACTION_IDS.size());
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
     * Verifies {@code US-PUB-00} ({@code D0-A}) pre-2.0.0 GA surface hygiene: prototype repository
     * action, configurable, notification group, and project settings service are absent from active
     * runtime registries while active STVN settings, workspace notifications, and direct in-tree
     * {@link PublishSchemaAction} BGT threading remain intact.
     *
     * @throws Exception if {@code plugin.xml} DOM parsing fails
     */
    public void testPreGaPrototypeRepositorySurfaceUnregistered() throws Exception {
        var actionManager = ActionManager.getInstance();

        // 1. Prototype PublishSchemaAction is unregistered from ActionManager and popup menus
        assertNull(
            "Prototype PublishSchemaAction must not be registered in 2.0.0 GA ActionManager",
            actionManager.getAction(TUCKED_PUBLISH_ACTION_ID)
        );
        var probeEvent = TestActionEvent.createTestEvent();
        ActionGroup editorPopup = (ActionGroup) actionManager.getAction("EditorPopupMenu");
        ActionGroup projectViewPopup = (ActionGroup) actionManager.getAction("ProjectViewPopupMenu");
        assertNotNull(editorPopup);
        assertNotNull(projectViewPopup);
        assertTrue(
            "EditorPopupMenu must not contain top-level PublishSchemaAction in 2.0.0 GA",
            Arrays.stream(editorPopup.getChildren(probeEvent)).noneMatch(a -> a instanceof PublishSchemaAction)
        );
        assertTrue(
            "ProjectViewPopupMenu must not contain top-level PublishSchemaAction in 2.0.0 GA",
            Arrays.stream(projectViewPopup.getChildren(probeEvent)).noneMatch(a -> a instanceof PublishSchemaAction)
        );

        // 2. Neither PROJECT_CONFIGURABLE nor APPLICATION_CONFIGURABLE registers StvnRepositorySettingsConfigurable
        List<ConfigurableEP<Configurable>> projectConfigurables =
            Configurable.PROJECT_CONFIGURABLE.getExtensions(getProject());
        List<ConfigurableEP<Configurable>> appConfigurables =
            Configurable.APPLICATION_CONFIGURABLE.getExtensionList();
        assertNoTuckedRepositoryConfigurable(projectConfigurables, "Configurable.PROJECT_CONFIGURABLE");
        assertNoTuckedRepositoryConfigurable(appConfigurables, "Configurable.APPLICATION_CONFIGURABLE");
        assertTrue(
            "Active StvnConfigurable ('STVN') must remain registered in Configurable.PROJECT_CONFIGURABLE",
            projectConfigurables.stream().anyMatch(ep -> StvnConfigurable.class.getName().equals(ep.instanceClass))
        );

        // 3. StvnRepositorySettings service is never created or registered (.idea/stvn_repository.xml never materialized)
        var project = getProject();
        assertNull(
            "StvnRepositorySettings must not be instantiated on active project",
            project.getServiceIfCreated(StvnRepositorySettings.class)
        );
        assertNull(
            "StvnRepositorySettings must not be registered as a projectService in 2.0.0 GA",
            project.getService(StvnRepositorySettings.class)
        );
        String basePath = project.getBasePath();
        if (basePath != null) {
            Path legacyRepoXml = Path.of(basePath, ".idea", "stvn_repository.xml");
            assertFalse("Legacy .idea/stvn_repository.xml must never be created in 2.0.0 GA", Files.exists(legacyRepoXml));
        }
        assertRepositoryServiceAbsentFromPluginXml();

        // 4. Prototype notification group is unregistered while active VOP workspace group remains registered
        var notificationManager = NotificationGroupManager.getInstance();
        assertFalse(
            "Prototype 'STVN Repository Group' must not be registered in 2.0.0 GA",
            notificationManager.isGroupRegistered(TUCKED_REPO_NOTIFICATION_GROUP)
        );
        assertNull(notificationManager.getNotificationGroup(TUCKED_REPO_NOTIFICATION_GROUP));
        assertTrue(
            "Active 'STVN Workspace Group' must remain registered for VOP projection notifications",
            notificationManager.isGroupRegistered(ACTIVE_WORKSPACE_NOTIFICATION_GROUP)
        );
        assertNotNull(notificationManager.getNotificationGroup(ACTIVE_WORKSPACE_NOTIFICATION_GROUP));

        // 5. Direct in-tree instantiation of PublishSchemaAction retains ActionUpdateThread.BGT
        assertEquals(ActionUpdateThread.BGT, new PublishSchemaAction().getActionUpdateThread());
    }

    private static void assertNoTuckedRepositoryConfigurable(
            List<? extends ConfigurableEP<?>> configurables,
            String scopeLabel
    ) {
        for (ConfigurableEP<?> ep : configurables) {
            assertFalse(
                scopeLabel + " must not register instanceClass " + TUCKED_REPO_CONFIGURABLE_CLASS,
                TUCKED_REPO_CONFIGURABLE_CLASS.equals(ep.instanceClass)
            );
            assertFalse(
                scopeLabel + " must not register id " + TUCKED_REPO_CONFIGURABLE_CLASS,
                TUCKED_REPO_CONFIGURABLE_CLASS.equals(ep.id)
            );
            assertFalse(
                scopeLabel + " must not declare displayName '" + TUCKED_REPO_DISPLAY_NAME + "'",
                TUCKED_REPO_DISPLAY_NAME.equals(ep.displayName)
            );
            if ((ep.instanceClass != null && ep.instanceClass.startsWith("org.stvnadore."))
                    || (ep.id != null && ep.id.startsWith("org.stvnadore."))) {
                assertFalse(
                    scopeLabel + " STVN configurable must not resolve displayName '" + TUCKED_REPO_DISPLAY_NAME + "'",
                    TUCKED_REPO_DISPLAY_NAME.equals(ep.getDisplayName())
                );
            }
            if (ep.children != null && !ep.children.isEmpty()) {
                assertNoTuckedRepositoryConfigurable(ep.children, scopeLabel + " -> children");
            }
        }
    }

    private static void assertRepositoryServiceAbsentFromPluginXml() throws Exception {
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
                    "plugin.xml <" + tagName + "> must not register " + TUCKED_REPO_SETTINGS_CLASS,
                    TUCKED_REPO_SETTINGS_CLASS.equals(el.getAttribute("serviceImplementation"))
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
