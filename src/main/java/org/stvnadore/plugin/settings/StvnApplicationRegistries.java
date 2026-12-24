package org.stvnadore.plugin.settings;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.Storage;
import org.jspecify.annotations.NullMarked;
import org.stvnadore.repository.protocol.AuthMode;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Tier 1 IDE-wide application service persisting non-secret personal and organization
 * STVN Schema Registry profile metadata in {@code stvnadore-registries.xml}.
 * <p>
 * Pre-seeds the {@code Local Sandbox} ({@code http://127.0.0.1:8080}) profile on initial load
 * while storing all Bearer credentials exclusively in OS {@code PasswordSafe}.
 *
 * @since 2.1.0
 */
@NullMarked
@State(
    name = "StvnApplicationRegistries",
    storages = @Storage("stvnadore-registries.xml")
)
public final class StvnApplicationRegistries
        implements PersistentStateComponent<StvnApplicationRegistries.XmlState> {

    /**
     * Tier 2 XML serialization bean for a single non-secret registry profile entry.
     */
    public static final class ProfileXmlBean {
        /** Stable POSIX profile identifier. */
        public String id = "";
        /** Human-readable display name. */
        public String name = "";
        /** Operational environment tier name. */
        public String tier = ProfileEnvironmentTier.LOCAL_SANDBOX.name();
        /** Base HTTP or HTTPS endpoint URL. */
        public String baseUrl = "";
        /** Authentication mode name ({@code NONE} or {@code API_TOKEN}). */
        public String authMode = AuthMode.NONE.name();
        /** Optional default POSIX {@code #domain} string (empty when unset). */
        public String defaultDomain = "";
        /** TCP connect timeout in milliseconds. */
        public int connectTimeoutMs = StvnRegistryProfile.DEFAULT_CONNECT_TIMEOUT_MS;
        /** HTTP read timeout in milliseconds. */
        public int readTimeoutMs = StvnRegistryProfile.DEFAULT_READ_TIMEOUT_MS;

        /**
         * Default constructor required by IntelliJ {@code XmlSerializer}.
         */
        public ProfileXmlBean() {
        }

        static ProfileXmlBean fromDomain(StvnRegistryProfile profile) {
            ProfileXmlBean bean = new ProfileXmlBean();
            bean.id = profile.id();
            bean.name = profile.name();
            bean.tier = profile.tier().name();
            bean.baseUrl = profile.baseUrl();
            bean.authMode = profile.authMode().name();
            bean.defaultDomain = profile.defaultDomain().orElse("");
            bean.connectTimeoutMs = StvnRegistryProfile.clampTimeoutMs(profile.connectTimeoutMs());
            bean.readTimeoutMs = StvnRegistryProfile.clampTimeoutMs(profile.readTimeoutMs());
            return bean;
        }

        StvnRegistryProfile toDomain(ProfileScope scope) {
            ProfileEnvironmentTier resolvedTier = parseTier(tier);
            AuthMode resolvedAuth = parseAuthMode(authMode);
            Optional<String> domainOpt = defaultDomain.isBlank()
                ? Optional.empty()
                : Optional.of(defaultDomain.trim());
            return new StvnRegistryProfile(
                id,
                name,
                scope,
                resolvedTier,
                baseUrl,
                resolvedAuth,
                domainOpt,
                StvnRegistryProfile.clampTimeoutMs(connectTimeoutMs),
                StvnRegistryProfile.clampTimeoutMs(readTimeoutMs)
            );
        }

        private static ProfileEnvironmentTier parseTier(String raw) {
            for (ProfileEnvironmentTier candidate : ProfileEnvironmentTier.values()) {
                if (candidate.name().equalsIgnoreCase(raw.trim())) {
                    return candidate;
                }
            }
            return ProfileEnvironmentTier.LOCAL_SANDBOX;
        }

        private static AuthMode parseAuthMode(String raw) {
            for (AuthMode candidate : AuthMode.values()) {
                if (candidate.name().equalsIgnoreCase(raw.trim())) {
                    return candidate;
                }
            }
            return AuthMode.NONE;
        }
    }

    /**
     * Tier 2 XML root state container for {@link StvnApplicationRegistries}.
     */
    public static final class XmlState {
        /** Schema version of the persisted XML state. */
        public int schemaVersion = 1;
        /** Latch recording whether initial {@code Local Sandbox} pre-seeding has executed. */
        public boolean seededLocalSandbox = false;
        /** Persisted IDE-level profile beans (zero secret fields). */
        public List<ProfileXmlBean> profiles = new ArrayList<>();

        /**
         * Default constructor required by IntelliJ {@code XmlSerializer}.
         */
        public XmlState() {
        }
    }

    private XmlState myState = createInitialSeededState();

    /**
     * Constructs a new {@link StvnApplicationRegistries} service instance.
     */
    public StvnApplicationRegistries() {
    }

    /**
     * Resolves the IDE-wide {@link StvnApplicationRegistries} application service.
     *
     * @return singleton application service instance
     */
    public static StvnApplicationRegistries getInstance() {
        return ApplicationManager.getApplication().getService(StvnApplicationRegistries.class);
    }

    private static XmlState createInitialSeededState() {
        XmlState seeded = new XmlState();
        seeded.schemaVersion = 1;
        seeded.seededLocalSandbox = true;
        seeded.profiles.add(ProfileXmlBean.fromDomain(StvnRegistryProfile.createDefaultLocalSandbox()));
        return seeded;
    }

    @Override
    public synchronized XmlState getState() {
        ensureSeededLocked();
        return myState;
    }

    @Override
    public synchronized void loadState(XmlState state) {
        myState = state;
        ensureSeededLocked();
    }

    @Override
    public synchronized void noStateLoaded() {
        myState = createInitialSeededState();
    }

    /**
     * Returns all IDE-level registry profiles as immutable Tier 1 {@link StvnRegistryProfile} records.
     *
     * @return immutable list of IDE-scoped registry profiles
     */
    public synchronized List<StvnRegistryProfile> getProfiles() {
        ensureSeededLocked();
        List<StvnRegistryProfile> result = new ArrayList<>(myState.profiles.size());
        for (ProfileXmlBean bean : myState.profiles) {
            if (!bean.id.isBlank()) {
                result.add(bean.toDomain(ProfileScope.IDE_APPLICATION));
            }
        }
        return List.copyOf(result);
    }

    /**
     * Replaces the persisted IDE-level registry profile list with {@code updatedProfiles}.
     *
     * @param updatedProfiles validated IDE-scoped registry profiles
     */
    public synchronized void setProfiles(List<StvnRegistryProfile> updatedProfiles) {
        XmlState next = new XmlState();
        next.schemaVersion = 1;
        next.seededLocalSandbox = true;
        for (StvnRegistryProfile profile : updatedProfiles) {
            next.profiles.add(ProfileXmlBean.fromDomain(profile.withScope(ProfileScope.IDE_APPLICATION)));
        }
        myState = next;
    }

    private void ensureSeededLocked() {
        if (!myState.seededLocalSandbox) {
            if (myState.profiles.isEmpty()) {
                myState.profiles.add(ProfileXmlBean.fromDomain(StvnRegistryProfile.createDefaultLocalSandbox()));
            }
            myState.seededLocalSandbox = true;
        }
    }
}
