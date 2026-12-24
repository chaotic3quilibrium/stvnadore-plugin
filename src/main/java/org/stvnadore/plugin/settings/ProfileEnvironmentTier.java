package org.stvnadore.plugin.settings;

import org.jspecify.annotations.NullMarked;

/**
 * Governance and operational safety tier of an STVN Schema Registry profile.
 *
 * @since 2.1.0
 */
@NullMarked
public enum ProfileEnvironmentTier {
    /**
     * Local inner-loop development registry permitting loopback {@code http://} connections
     * and optional compare-and-swap draft rebinding.
     */
    LOCAL_SANDBOX("stvn.registry.settings.tier.local", false),

    /**
     * Pre-production immutable staging registry requiring {@code https://} on non-loopback hosts
     * and rejecting servers operating in {@code LOCAL_SANDBOX} mode.
     */
    STAGING("stvn.registry.settings.tier.staging", true),

    /**
     * Authoritative immutable production registry requiring {@code https://} on non-loopback hosts
     * and rejecting servers operating in {@code LOCAL_SANDBOX} mode.
     */
    PRODUCTION("stvn.registry.settings.tier.production", true);

    private final String bundleKey;
    private final boolean requiresImmutableServer;

    ProfileEnvironmentTier(String bundleKey, boolean requiresImmutableServer) {
        this.bundleKey = bundleKey;
        this.requiresImmutableServer = requiresImmutableServer;
    }

    /**
     * Returns the {@code StvnBundle} localization key describing this environment tier.
     *
     * @return message bundle key
     */
    public String bundleKey() {
        return bundleKey;
    }

    /**
     * Returns {@code true} when this tier prohibits saving against a server that reports
     * {@code LOCAL_SANDBOX} mode during health introspection.
     *
     * @return {@code true} for {@link #STAGING} and {@link #PRODUCTION}
     */
    public boolean requiresImmutableServer() {
        return requiresImmutableServer;
    }
}
