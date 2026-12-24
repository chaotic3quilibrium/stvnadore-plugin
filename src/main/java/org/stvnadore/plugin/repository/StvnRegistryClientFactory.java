package org.stvnadore.plugin.repository;

import org.jspecify.annotations.NullMarked;
import org.stvnadore.plugin.settings.StvnRegistryCredentialStore;
import org.stvnadore.plugin.settings.StvnRegistryProfile;
import org.stvnadore.repository.client.StvnRegistryClientConfig;
import org.stvnadore.repository.client.StvnSchemaRegistryClient;
import org.stvnadore.repository.codec.RepoContentNegotiation.WireRepresentation;
import org.stvnadore.repository.protocol.AuthMode;

import java.util.Optional;
import java.util.function.Supplier;

/**
 * Factory constructing unshaded {@link StvnSchemaRegistryClient} and {@link StvnRegistryClientConfig}
 * instances bound to a {@link StvnRegistryProfile} and dynamic {@code PasswordSafe} Bearer token lookup.
 * <p>
 * Always negotiates {@code application/stvn-bin; proto=1} ({@link WireRepresentation#STVN_BINARY})
 * by default and enforces {@code allowInsecureHttpAuth = false} so Bearer credentials never
 * traverse non-loopback plain {@code http://} connections.
 *
 * @since 2.1.0
 */
@NullMarked
public final class StvnRegistryClientFactory {

    private StvnRegistryClientFactory() {
    }

    /**
     * Builds an immutable {@link StvnRegistryClientConfig} for {@code profile} backed by
     * {@code credentialStore} when {@link AuthMode#API_TOKEN} is active.
     *
     * @param profile         validated registry profile
     * @param credentialStore OS {@code PasswordSafe} credential store
     * @return immutable client configuration
     */
    public static StvnRegistryClientConfig buildConfig(
        StvnRegistryProfile profile,
        StvnRegistryCredentialStore credentialStore
    ) {
        Supplier<Optional<String>> tokenSupplier = profile.authMode() == AuthMode.API_TOKEN
            ? () -> credentialStore.getBearerToken(profile.id())
            : Optional::empty;
        return buildConfig(profile, tokenSupplier);
    }

    /**
     * Builds an immutable {@link StvnRegistryClientConfig} for {@code profile} with an explicit
     * {@code tokenSupplier} (used during live unsaved {@code Test Connection} probes in Settings).
     *
     * @param profile       validated registry profile
     * @param tokenSupplier lazy Bearer token supplier
     * @return immutable client configuration
     */
    public static StvnRegistryClientConfig buildConfig(
        StvnRegistryProfile profile,
        Supplier<Optional<String>> tokenSupplier
    ) {
        Supplier<Optional<String>> effectiveSupplier = profile.authMode() == AuthMode.API_TOKEN
            ? tokenSupplier
            : Optional::empty;
        return StvnRegistryClientConfig.builder(profile.baseUrl())
            .connectTimeoutMillis(StvnRegistryProfile.clampTimeoutMs(profile.connectTimeoutMs()))
            .readTimeoutMillis(StvnRegistryProfile.clampTimeoutMs(profile.readTimeoutMs()))
            .bearerTokenSupplier(effectiveSupplier)
            .allowInsecureHttpAuth(false)
            .preferredWireMode(WireRepresentation.STVN_BINARY)
            .build();
    }

    /**
     * Opens a new {@link StvnSchemaRegistryClient} for {@code profile} backed by {@code credentialStore}.
     *
     * @param profile         validated registry profile
     * @param credentialStore OS {@code PasswordSafe} credential store
     * @return ready-to-use {@link StvnSchemaRegistryClient}
     */
    public static StvnSchemaRegistryClient createClient(
        StvnRegistryProfile profile,
        StvnRegistryCredentialStore credentialStore
    ) {
        return new StvnSchemaRegistryClient(buildConfig(profile, credentialStore));
    }

    /**
     * Opens a new {@link StvnSchemaRegistryClient} for {@code profile} using an explicit {@code tokenSupplier}.
     *
     * @param profile       validated registry profile
     * @param tokenSupplier lazy Bearer token supplier
     * @return ready-to-use {@link StvnSchemaRegistryClient}
     */
    public static StvnSchemaRegistryClient createClient(
        StvnRegistryProfile profile,
        Supplier<Optional<String>> tokenSupplier
    ) {
        return new StvnSchemaRegistryClient(buildConfig(profile, tokenSupplier));
    }
}
