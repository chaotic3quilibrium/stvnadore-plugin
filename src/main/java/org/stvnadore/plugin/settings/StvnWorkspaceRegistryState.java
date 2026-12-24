package org.stvnadore.plugin.settings;

import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.Storage;
import com.intellij.openapi.components.StoragePathMacros;
import com.intellij.openapi.project.Project;
import org.jspecify.annotations.NullMarked;

/**
 * Tier 3 developer-local workspace service persisted in {@code .idea/workspace.xml}
 * (excluded from Git version control).
 * <p>
 * Stores the developer's active registry profile selection, the {@code localFastPublishOnClean201}
 * preference prepared for Phase 5B ({@code US-PUB-12}), and the {@code lastBrowserDomainFilter}
 * state prepared for Phase 5C ({@code US-PUB-14}).
 *
 * @since 2.1.0
 */
@NullMarked
@State(
    name = "StvnWorkspaceRegistryState",
    storages = @Storage(StoragePathMacros.WORKSPACE_FILE)
)
public final class StvnWorkspaceRegistryState
        implements PersistentStateComponent<StvnWorkspaceRegistryState.XmlState> {

    /**
     * Tier 2 XML root state container persisted inside {@link StoragePathMacros#WORKSPACE_FILE}.
     */
    public static final class XmlState {
        /** Explicit active profile identifier selected for this workspace (empty uses deterministic default). */
        public String activeProfileId = "";
        /** Whether clean {@code HTTP 201 Created} uploads skip the receipt dialog in Local Sandbox mode. */
        public boolean localFastPublishOnClean201 = false;
        /** Last {@code #domain} filter entered in the Remote Registry Browser (Phase 5C seam). */
        public String lastBrowserDomainFilter = "";

        /**
         * Default constructor required by IntelliJ {@code XmlSerializer}.
         */
        public XmlState() {
        }
    }

    private XmlState myState = new XmlState();

    /**
     * Constructs a new {@link StvnWorkspaceRegistryState} workspace service instance.
     */
    public StvnWorkspaceRegistryState() {
    }

    /**
     * Resolves the {@link StvnWorkspaceRegistryState} service for {@code project}.
     *
     * @param project active IntelliJ project
     * @return workspace-local registry state service
     */
    public static StvnWorkspaceRegistryState getInstance(Project project) {
        return project.getService(StvnWorkspaceRegistryState.class);
    }

    @Override
    public synchronized XmlState getState() {
        return myState;
    }

    @Override
    public synchronized void loadState(XmlState state) {
        myState = state;
    }

    /**
     * Returns the explicitly selected active profile ID for this workspace, or an empty string
     * when deterministic fallback resolution applies.
     *
     * @return trimmed active profile ID or empty string
     */
    public synchronized String getActiveProfileId() {
        return myState.activeProfileId.trim();
    }

    /**
     * Updates the workspace-local active profile identifier.
     *
     * @param activeProfileId selected profile identifier (or empty string for automatic default)
     */
    public synchronized void setActiveProfileId(String activeProfileId) {
        myState.activeProfileId = activeProfileId.trim();
    }

    /**
     * Returns whether Local Sandbox fast-publish skips follow-up confirmation on clean {@code 201 Created}.
     *
     * @return {@code true} when fast-publish is enabled
     */
    public synchronized boolean isLocalFastPublishOnClean201() {
        return myState.localFastPublishOnClean201;
    }

    /**
     * Updates the Local Sandbox fast-publish preference.
     *
     * @param enabled {@code true} to enable fast-publish on clean {@code 201 Created}
     */
    public synchronized void setLocalFastPublishOnClean201(boolean enabled) {
        myState.localFastPublishOnClean201 = enabled;
    }

    /**
     * Returns the last {@code #domain} filter used in the Remote Registry Browser (Phase 5C seam).
     *
     * @return trimmed domain filter or empty string
     */
    public synchronized String getLastBrowserDomainFilter() {
        return myState.lastBrowserDomainFilter.trim();
    }

    /**
     * Updates the last {@code #domain} filter used in the Remote Registry Browser (Phase 5C seam).
     *
     * @param domainFilter POSIX domain filter or empty string
     */
    public synchronized void setLastBrowserDomainFilter(String domainFilter) {
        myState.lastBrowserDomainFilter = domainFilter.trim();
    }
}
