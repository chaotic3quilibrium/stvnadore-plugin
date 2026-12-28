package org.stvnadore.plugin.settings;

import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.Storage;
import com.intellij.openapi.project.Project;
import org.jspecify.annotations.NullMarked;
import org.stvnadore.plugin.settings.StvnApplicationRegistries.ProfileXmlBean;

import java.util.ArrayList;
import java.util.List;

/**
 * Tier 2 VCS-shareable project service persisting team Staging and Production
 * STVN Schema Registry endpoint definitions in {@code .idea/stvnadore-registries.xml}.
 * <p>
 * Persists {@code schemaVersion = 1} and strictly non-secret endpoint metadata; each developer
 * supplies personal Bearer tokens locally via OS {@code PasswordSafe}.
 *
 * @since 2.1.0
 */
@NullMarked
@State(
    name = "StvnProjectRegistries",
    storages = @Storage("stvnadore-registries.xml")
)
public final class StvnProjectRegistries
        implements PersistentStateComponent<StvnProjectRegistries.XmlState> {

    /**
     * Tier 2 XML root state container for {@code .idea/stvnadore-registries.xml}.
     */
    public static final class XmlState {
        /** Schema version of the VCS-shared XML configuration. */
        public int schemaVersion = 1;
        /** Team-shared non-secret registry endpoint definitions. */
        public List<ProfileXmlBean> profiles = new ArrayList<>();

        /**
         * Default constructor required by IntelliJ {@code XmlSerializer}.
         */
        public XmlState() {
        }
    }

    private XmlState myState = new XmlState();

    /**
     * Constructs a new {@link StvnProjectRegistries} project service instance.
     */
    public StvnProjectRegistries() {
    }

    /**
     * Resolves the {@link StvnProjectRegistries} service for {@code project}.
     *
     * @param project active IntelliJ project
     * @return project-scoped registry settings service
     */
    public static StvnProjectRegistries getInstance(Project project) {
        return project.getService(StvnProjectRegistries.class);
    }

    @Override
    public synchronized XmlState getState() {
        return myState;
    }

    @Override
    public synchronized void loadState(XmlState state) {
        if (state.schemaVersion <= 0) {
            state.schemaVersion = 1;
        }
        myState = state;
    }

    /**
     * Returns all VCS-shared project registry profiles as immutable Tier 1 {@link StvnRegistryProfile} records.
     *
     * @return immutable list of project-scoped registry profiles
     */
    public synchronized List<StvnRegistryProfile> getProfiles() {
        List<StvnRegistryProfile> result = new ArrayList<>(myState.profiles.size());
        for (ProfileXmlBean bean : myState.profiles) {
            if (!bean.id.isBlank()) {
                result.add(bean.toDomain(ProfileScope.PROJECT_SHARED));
            }
        }
        return List.copyOf(result);
    }

    /**
     * Replaces the persisted project-shared registry profile list with {@code updatedProfiles}.
     *
     * @param updatedProfiles validated project-scoped registry profiles
     */
    public synchronized void setProfiles(List<StvnRegistryProfile> updatedProfiles) {
        XmlState next = new XmlState();
        next.schemaVersion = 1;
        for (StvnRegistryProfile profile : updatedProfiles) {
            next.profiles.add(ProfileXmlBean.fromDomain(profile.withScope(ProfileScope.PROJECT_SHARED)));
        }
        myState = next;
    }
}
