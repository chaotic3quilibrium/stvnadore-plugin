package org.stvnadore.plugin.settings;

import org.jspecify.annotations.NullMarked;
import org.stvnadore.repository.client.StvnRegistryClientConfig;
import org.stvnadore.repository.protocol.AuthMode;
import org.stvnadore.repository.protocol.RegistryMode;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Pure-Java Tier 1 validator and deterministic merge resolver for {@link StvnRegistryProfile}
 * configurations.
 * <p>
 * Maintains zero IntelliJ Platform SDK dependencies so profile validation, non-loopback
 * {@code https://} enforcement, POSIX {@code #domain} verification, three-tier merge precedence,
 * and {@code LOCAL_SANDBOX} server-mode safety latches execute directly inside headless unit tests.
 *
 * @since 2.1.0
 */
@NullMarked
public final class StvnRegistryProfileValidator {

    /** Canonical POSIX identifier pattern for profile IDs and default {@code #domain} names. */
    public static final Pattern POSIX_ID_64_PATTERN = Pattern.compile("^[a-zA-Z0-9_-]{1,64}$");

    private static final String RESERVED_SYSTEM_DOMAIN_PREFIX = "stvn_";
    private static final int MAX_PROFILE_NAME_LENGTH = 128;

    private StvnRegistryProfileValidator() {
    }

    /**
     * Computes the cache key binding a profile identifier and normalized endpoint URL to its most
     * recent health-probe {@link RegistryMode}.
     *
     * @param profile target registry profile
     * @return deterministic probe latch key
     */
    public static String probeKey(StvnRegistryProfile profile) {
        return profile.id().toLowerCase(Locale.ROOT) + "|" + normalizeEndpointKey(profile.baseUrl());
    }

    /**
     * Validates a single {@link StvnRegistryProfile} against URI, transport security, POSIX domain,
     * and timeout invariants.
     *
     * @param profile candidate registry profile
     * @return empty when valid, or a Simplified Technical English error message when invalid
     */
    public static Optional<String> validateProfile(StvnRegistryProfile profile) {
        if (profile.id().isEmpty() || !POSIX_ID_64_PATTERN.matcher(profile.id()).matches()) {
            return Optional.of(
                "Profile identifier '" + profile.id()
                    + "' must match POSIX identifier pattern ^[a-zA-Z0-9_-]{1,64}$."
            );
        }
        if (profile.name().isEmpty() || profile.name().length() > MAX_PROFILE_NAME_LENGTH) {
            return Optional.of(
                "Profile '" + profile.id() + "' must declare a display name between 1 and "
                    + MAX_PROFILE_NAME_LENGTH + " characters."
            );
        }

        URI normalizedUri;
        try {
            normalizedUri = StvnRegistryClientConfig.of(profile.baseUrl()).baseUri();
        } catch (IllegalArgumentException ex) {
            return Optional.of(
                "Profile '" + profile.name() + "' has an invalid HTTP or HTTPS endpoint URL: " + ex.getMessage()
            );
        }

        String scheme = Optional.ofNullable(normalizedUri.getScheme())
            .map(s -> s.toLowerCase(Locale.ROOT))
            .orElse("");
        String host = Optional.ofNullable(normalizedUri.getHost()).orElse("");
        boolean loopback = StvnRegistryClientConfig.isLoopbackHost(host);

        if ("http".equals(scheme) && !loopback) {
            if (profile.authMode() == AuthMode.API_TOKEN) {
                return Optional.of(
                    "Profile '" + profile.name()
                        + "' requires an https:// endpoint URL for non-loopback Bearer token authentication."
                );
            }
            if (profile.tier().requiresImmutableServer()) {
                return Optional.of(
                    "Profile '" + profile.name() + "' is configured as " + profile.tier()
                        + " and requires an https:// endpoint URL for non-loopback communication."
                );
            }
        }

        if (profile.defaultDomain().isPresent()) {
            String domain = profile.defaultDomain().get();
            if (!POSIX_ID_64_PATTERN.matcher(domain).matches()) {
                return Optional.of(
                    "Profile '" + profile.name() + "' default domain '" + domain
                        + "' must match POSIX identifier pattern ^[a-zA-Z0-9_-]{1,64}$."
                );
            }
            if (domain.toLowerCase(Locale.ROOT).startsWith(RESERVED_SYSTEM_DOMAIN_PREFIX)) {
                return Optional.of(
                    "Profile '" + profile.name() + "' default domain '" + domain
                        + "' cannot use the reserved 'stvn_' system domain prefix."
                );
            }
        }

        if (profile.connectTimeoutMs() < StvnRegistryProfile.MIN_TIMEOUT_MS
                || profile.connectTimeoutMs() > StvnRegistryProfile.MAX_TIMEOUT_MS) {
            return Optional.of(
                "Profile '" + profile.name() + "' connect timeout must be between "
                    + StvnRegistryProfile.MIN_TIMEOUT_MS + " and "
                    + StvnRegistryProfile.MAX_TIMEOUT_MS + " ms."
            );
        }
        if (profile.readTimeoutMs() < StvnRegistryProfile.MIN_TIMEOUT_MS
                || profile.readTimeoutMs() > StvnRegistryProfile.MAX_TIMEOUT_MS) {
            return Optional.of(
                "Profile '" + profile.name() + "' read timeout must be between "
                    + StvnRegistryProfile.MIN_TIMEOUT_MS + " and "
                    + StvnRegistryProfile.MAX_TIMEOUT_MS + " ms."
            );
        }
        return Optional.empty();
    }

    /**
     * Validates a complete collection of edited profiles, enforcing per-profile structural validity,
     * globally unique profile IDs, unique display names within each persistence scope, and the
     * {@code LOCAL_SANDBOX} server-mode safety latch on {@code STAGING} and {@code PRODUCTION} profiles.
     *
     * @param profiles                edited registry profiles across IDE and Project scopes
     * @param probedModesByProfileKey map from {@link #probeKey(StvnRegistryProfile)} to probed {@link RegistryMode}
     * @return empty when all profiles are valid, or a Simplified Technical English error message blocking save
     */
    public static Optional<String> validateProfileCollection(
        List<StvnRegistryProfile> profiles,
        Map<String, RegistryMode> probedModesByProfileKey
    ) {
        Set<String> seenIds = new HashSet<>();
        Set<String> seenScopedNames = new HashSet<>();

        for (StvnRegistryProfile profile : profiles) {
            Optional<String> singleError = validateProfile(profile);
            if (singleError.isPresent()) {
                return singleError;
            }
            String lowerId = profile.id().toLowerCase(Locale.ROOT);
            if (!seenIds.add(lowerId)) {
                return Optional.of(
                    "Duplicate registry profile identifier '" + profile.id()
                        + "'. Each registry profile must declare a unique identifier."
                );
            }
            String scopedNameKey = profile.scope().name() + "|" + profile.name().toLowerCase(Locale.ROOT);
            if (!seenScopedNames.add(scopedNameKey)) {
                return Optional.of(
                    "Duplicate registry profile name '" + profile.name() + "' in "
                        + profile.scope() + " scope. Choose a distinct profile name."
                );
            }
            if (profile.tier().requiresImmutableServer()) {
                RegistryMode probedMode = probedModesByProfileKey.get(probeKey(profile));
                if (probedMode == RegistryMode.LOCAL_SANDBOX) {
                    return Optional.of(
                        "Profile '" + profile.name() + "' is configured as " + profile.tier()
                            + ", but the remote server reported #LOCAL_SANDBOX mode. "
                            + "Select an #IMMUTABLE server endpoint or change the profile tier to Local Sandbox."
                    );
                }
            }
        }
        return Optional.empty();
    }

    /**
     * Merges VCS-shared project profiles and IDE-level application profiles deterministically,
     * giving {@link ProfileScope#PROJECT_SHARED} definitions precedence on any colliding profile ID.
     *
     * @param projectProfiles profiles loaded from {@code .idea/stvnadore-registries.xml}
     * @param ideProfiles     profiles loaded from IDE {@code stvnadore-registries.xml}
     * @return immutable deterministically ordered merged profile list
     */
    public static List<StvnRegistryProfile> mergeProfiles(
        List<StvnRegistryProfile> projectProfiles,
        List<StvnRegistryProfile> ideProfiles
    ) {
        Map<String, StvnRegistryProfile> mergedByLowerId = new LinkedHashMap<>();
        for (StvnRegistryProfile projectProfile : projectProfiles) {
            mergedByLowerId.put(
                projectProfile.id().toLowerCase(Locale.ROOT),
                projectProfile.withScope(ProfileScope.PROJECT_SHARED)
            );
        }
        for (StvnRegistryProfile ideProfile : ideProfiles) {
            mergedByLowerId.putIfAbsent(
                ideProfile.id().toLowerCase(Locale.ROOT),
                ideProfile.withScope(ProfileScope.IDE_APPLICATION)
            );
        }
        return List.copyOf(new ArrayList<>(mergedByLowerId.values()));
    }

    /**
     * Resolves the effective active profile for a project workspace, preferring an explicit
     * {@code workspaceActiveProfileId} match, then the first VCS-shared project profile, then
     * {@code local-sandbox}, and finally the first remaining IDE profile.
     *
     * @param projectProfiles          profiles loaded from {@code .idea/stvnadore-registries.xml}
     * @param ideProfiles              profiles loaded from IDE {@code stvnadore-registries.xml}
     * @param workspaceActiveProfileId developer-local {@code activeProfileId} from {@code workspace.xml}
     * @return resolved active {@link StvnRegistryProfile}, or empty if zero profiles exist
     */
    public static Optional<StvnRegistryProfile> resolveActiveProfile(
        List<StvnRegistryProfile> projectProfiles,
        List<StvnRegistryProfile> ideProfiles,
        String workspaceActiveProfileId
    ) {
        List<StvnRegistryProfile> merged = mergeProfiles(projectProfiles, ideProfiles);
        if (merged.isEmpty()) {
            return Optional.empty();
        }
        String desiredId = workspaceActiveProfileId.trim();
        if (!desiredId.isEmpty()) {
            for (StvnRegistryProfile candidate : merged) {
                if (candidate.id().equalsIgnoreCase(desiredId)) {
                    return Optional.of(candidate);
                }
            }
        }
        if (!projectProfiles.isEmpty()) {
            String firstProjectId = projectProfiles.getFirst().id();
            for (StvnRegistryProfile candidate : merged) {
                if (candidate.id().equalsIgnoreCase(firstProjectId)) {
                    return Optional.of(candidate);
                }
            }
        }
        for (StvnRegistryProfile candidate : merged) {
            if (StvnRegistryProfile.LOCAL_SANDBOX_ID.equalsIgnoreCase(candidate.id())) {
                return Optional.of(candidate);
            }
        }
        return Optional.of(merged.getFirst());
    }

    /**
     * Filters {@code profiles} to those matching {@code targetScope}, preserving encounter order.
     *
     * @param profiles    combined draft or persisted profile list
     * @param targetScope desired persistence scope
     * @return immutable list of profiles bound to {@code targetScope}
     */
    public static List<StvnRegistryProfile> partitionByScope(
        List<StvnRegistryProfile> profiles,
        ProfileScope targetScope
    ) {
        List<StvnRegistryProfile> filtered = new ArrayList<>();
        for (StvnRegistryProfile profile : profiles) {
            if (profile.scope() == targetScope) {
                filtered.add(profile);
            }
        }
        return List.copyOf(filtered);
    }

    /**
     * Resolves the effective active {@link StvnRegistryProfile} across an in-memory combined draft
     * profile list (such as {@code StvnRegistrySettingsConfigurable}'s table rows), ignoring rows
     * whose identifier is currently blank and applying the canonical three-tier fallback order
     * (explicit {@code requestedActiveProfileId} -> first {@link ProfileScope#PROJECT_SHARED}
     * profile -> {@code local-sandbox} -> first remaining profile).
     *
     * @param combinedProfiles         combined draft profiles across scopes
     * @param requestedActiveProfileId explicit workspace or draft active profile ID (may be empty)
     * @return resolved active {@link StvnRegistryProfile}, or empty when zero non-blank profiles exist
     */
    public static Optional<StvnRegistryProfile> resolveEffectiveDraftActiveProfile(
        List<StvnRegistryProfile> combinedProfiles,
        String requestedActiveProfileId
    ) {
        List<StvnRegistryProfile> nonBlank = new ArrayList<>(combinedProfiles.size());
        for (StvnRegistryProfile candidate : combinedProfiles) {
            if (!candidate.id().isEmpty()) {
                nonBlank.add(candidate);
            }
        }
        return resolveActiveProfile(
            partitionByScope(nonBlank, ProfileScope.PROJECT_SHARED),
            partitionByScope(nonBlank, ProfileScope.IDE_APPLICATION),
            requestedActiveProfileId
        );
    }

    private static String normalizeEndpointKey(String rawUrl) {
        String trimmed = rawUrl.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed.toLowerCase(Locale.ROOT);
    }
}
