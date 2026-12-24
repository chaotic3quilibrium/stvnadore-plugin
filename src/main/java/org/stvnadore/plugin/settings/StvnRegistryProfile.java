package org.stvnadore.plugin.settings;

import org.jspecify.annotations.NullMarked;
import org.stvnadore.repository.protocol.AuthMode;

import java.util.Objects;
import java.util.Optional;

/**
 * Immutable Tier 1 domain record describing an STVN Schema Registry endpoint profile.
 * <p>
 * Secret Bearer tokens are intentionally excluded from this record and from all XML persistence
 * beans; credentials reside exclusively in IntelliJ {@code PasswordSafe} keyed by {@link #id()}.
 *
 * @param id               stable POSIX profile identifier ({@code ^[a-zA-Z0-9_-]{1,64}$})
 * @param name             human-readable profile display name
 * @param scope            persistence scope ({@link ProfileScope#IDE_APPLICATION} or {@link ProfileScope#PROJECT_SHARED})
 * @param tier             operational governance tier ({@link ProfileEnvironmentTier})
 * @param baseUrl          normalized HTTP or HTTPS registry base URL
 * @param authMode         configured authentication mode ({@link AuthMode#NONE} or {@link AuthMode#API_TOKEN})
 * @param defaultDomain    optional non-reserved POSIX default {@code #domain} filter or target
 * @param connectTimeoutMs TCP connect timeout in milliseconds ({@code [100, 120000]})
 * @param readTimeoutMs    HTTP response read timeout in milliseconds ({@code [100, 120000]})
 * @since 2.1.0
 */
@NullMarked
public record StvnRegistryProfile(
    String id,
    String name,
    ProfileScope scope,
    ProfileEnvironmentTier tier,
    String baseUrl,
    AuthMode authMode,
    Optional<String> defaultDomain,
    int connectTimeoutMs,
    int readTimeoutMs
) {
    /** Canonical identifier of the pre-seeded local sandbox profile. */
    public static final String LOCAL_SANDBOX_ID = "local-sandbox";

    /** Canonical display name of the pre-seeded local sandbox profile. */
    public static final String LOCAL_SANDBOX_NAME = "Local Sandbox";

    /** Default loopback URL of the pre-seeded local sandbox profile. */
    public static final String LOCAL_SANDBOX_URL = "http://127.0.0.1:8080";

    /** Default TCP connect timeout in milliseconds ({@code 3000 ms}). */
    public static final int DEFAULT_CONNECT_TIMEOUT_MS = 3_000;

    /** Default HTTP read timeout in milliseconds ({@code 10000 ms}). */
    public static final int DEFAULT_READ_TIMEOUT_MS = 10_000;

    /** Minimum configurable connect or read timeout in milliseconds ({@code 100 ms}). */
    public static final int MIN_TIMEOUT_MS = 100;

    /** Maximum configurable connect or read timeout in milliseconds ({@code 120000 ms}). */
    public static final int MAX_TIMEOUT_MS = 120_000;

    /**
     * Normalizes whitespace and defensive non-null invariants on profile components.
     *
     * @param id               POSIX profile identifier
     * @param name             human-readable profile name
     * @param scope            persistence scope
     * @param tier             environment tier
     * @param baseUrl          registry base URL
     * @param authMode         authentication mode
     * @param defaultDomain    optional default POSIX domain
     * @param connectTimeoutMs connect timeout in milliseconds
     * @param readTimeoutMs    read timeout in milliseconds
     */
    public StvnRegistryProfile {
        id = Objects.requireNonNull(id, "id must not be null").trim();
        name = Objects.requireNonNull(name, "name must not be null").trim();
        Objects.requireNonNull(scope, "scope must not be null");
        Objects.requireNonNull(tier, "tier must not be null");
        baseUrl = Objects.requireNonNull(baseUrl, "baseUrl must not be null").trim();
        Objects.requireNonNull(authMode, "authMode must not be null");
        defaultDomain = Objects.requireNonNull(defaultDomain, "defaultDomain must not be null")
            .map(String::trim)
            .filter(d -> !d.isEmpty());
    }

    /**
     * Creates the pre-seeded IDE-level {@code Local Sandbox} profile pointing at {@code http://127.0.0.1:8080}.
     *
     * @return immutable default {@code Local Sandbox} profile
     */
    public static StvnRegistryProfile createDefaultLocalSandbox() {
        return new StvnRegistryProfile(
            LOCAL_SANDBOX_ID,
            LOCAL_SANDBOX_NAME,
            ProfileScope.IDE_APPLICATION,
            ProfileEnvironmentTier.LOCAL_SANDBOX,
            LOCAL_SANDBOX_URL,
            AuthMode.NONE,
            Optional.empty(),
            DEFAULT_CONNECT_TIMEOUT_MS,
            DEFAULT_READ_TIMEOUT_MS
        );
    }

    /**
     * Clamps a raw timeout value in milliseconds into {@code [100, 120000]}.
     *
     * @param candidateMs raw timeout value in milliseconds
     * @return clamped timeout in milliseconds
     */
    public static int clampTimeoutMs(int candidateMs) {
        return Math.clamp(candidateMs, MIN_TIMEOUT_MS, MAX_TIMEOUT_MS);
    }

    /**
     * Returns a copy of this profile bound to the specified persistence {@code targetScope}.
     *
     * @param targetScope desired persistence scope
     * @return updated immutable {@link StvnRegistryProfile}
     */
    public StvnRegistryProfile withScope(ProfileScope targetScope) {
        return new StvnRegistryProfile(
            id,
            name,
            targetScope,
            tier,
            baseUrl,
            authMode,
            defaultDomain,
            connectTimeoutMs,
            readTimeoutMs
        );
    }
}
