package org.stvnadore.plugin.settings;

import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.stvnadore.repository.protocol.AuthMode;
import org.stvnadore.repository.protocol.RegistryMode;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure-Java headless JUnit 5 test suite for {@link StvnRegistryProfileValidator} and
 * {@link StvnRegistryProfile} executed under {@code gradlew unitTest}.
 */
@NullMarked
final class StvnRegistryProfileValidatorUnitTest {

    @Test
    @DisplayName("Default Local Sandbox profile pre-seeds loopback http://127.0.0.1:8080 and passes validation")
    void testDefaultLocalSandboxProfileValid() {
        StvnRegistryProfile sandbox = StvnRegistryProfile.createDefaultLocalSandbox();
        assertEquals("local-sandbox", sandbox.id());
        assertEquals("Local Sandbox", sandbox.name());
        assertEquals(ProfileScope.IDE_APPLICATION, sandbox.scope());
        assertEquals(ProfileEnvironmentTier.LOCAL_SANDBOX, sandbox.tier());
        assertEquals("http://127.0.0.1:8080", sandbox.baseUrl());
        assertEquals(AuthMode.NONE, sandbox.authMode());
        assertEquals(3_000, sandbox.connectTimeoutMs());
        assertEquals(10_000, sandbox.readTimeoutMs());
        assertTrue(StvnRegistryProfileValidator.validateProfile(sandbox).isEmpty());
    }

    @Test
    @DisplayName("Non-loopback HTTP is blocked for API_TOKEN, STAGING, and PRODUCTION while loopback HTTP is permitted")
    void testNonLoopbackHttpsEnforcement() {
        StvnRegistryProfile loopbackToken = new StvnRegistryProfile(
            "local-auth",
            "Local Auth",
            ProfileScope.IDE_APPLICATION,
            ProfileEnvironmentTier.STAGING,
            "http://[::1]:9090",
            AuthMode.API_TOKEN,
            Optional.of("commerce"),
            3_000,
            10_000
        );
        assertTrue(StvnRegistryProfileValidator.validateProfile(loopbackToken).isEmpty());

        StvnRegistryProfile remoteCleartextToken = new StvnRegistryProfile(
            "remote-cleartext",
            "Remote Cleartext",
            ProfileScope.IDE_APPLICATION,
            ProfileEnvironmentTier.LOCAL_SANDBOX,
            "http://registry.internal.example.com:8080",
            AuthMode.API_TOKEN,
            Optional.empty(),
            3_000,
            10_000
        );
        Optional<String> tokenErr = StvnRegistryProfileValidator.validateProfile(remoteCleartextToken);
        assertTrue(tokenErr.isPresent());
        assertTrue(tokenErr.get().contains("https://"));

        StvnRegistryProfile remoteCleartextStaging = new StvnRegistryProfile(
            "staging-http",
            "Staging HTTP",
            ProfileScope.PROJECT_SHARED,
            ProfileEnvironmentTier.STAGING,
            "http://staging.example.com",
            AuthMode.NONE,
            Optional.empty(),
            3_000,
            10_000
        );
        Optional<String> stagingErr = StvnRegistryProfileValidator.validateProfile(remoteCleartextStaging);
        assertTrue(stagingErr.isPresent());
        assertTrue(stagingErr.get().contains("https://"));
    }

    @Test
    @DisplayName("POSIX #domain validation rejects invalid syntax and reserved stvn_* system domains")
    void testDefaultDomainValidation() {
        StvnRegistryProfile reservedDomain = new StvnRegistryProfile(
            "bad-domain",
            "Reserved Domain",
            ProfileScope.PROJECT_SHARED,
            ProfileEnvironmentTier.PRODUCTION,
            "https://prod.example.com",
            AuthMode.API_TOKEN,
            Optional.of("stvn_repo"),
            3_000,
            10_000
        );
        Optional<String> err = StvnRegistryProfileValidator.validateProfile(reservedDomain);
        assertTrue(err.isPresent());
        assertTrue(err.get().contains("stvn_"));

        StvnRegistryProfile malformedDomain = new StvnRegistryProfile(
            "bad-chars",
            "Malformed Domain",
            ProfileScope.PROJECT_SHARED,
            ProfileEnvironmentTier.PRODUCTION,
            "https://prod.example.com",
            AuthMode.API_TOKEN,
            Optional.of("commerce/orders"),
            3_000,
            10_000
        );
        assertTrue(StvnRegistryProfileValidator.validateProfile(malformedDomain).isPresent());
    }

    @Test
    @DisplayName("STAGING and PRODUCTION profiles block save when health probe reports #LOCAL_SANDBOX mode")
    void testLocalSandboxModeSafetyLatchBlocksStagingAndProduction() {
        StvnRegistryProfile prodProfile = new StvnRegistryProfile(
            "corp-prod",
            "Corporate Production",
            ProfileScope.PROJECT_SHARED,
            ProfileEnvironmentTier.PRODUCTION,
            "https://prod.example.com",
            AuthMode.API_TOKEN,
            Optional.of("billing"),
            3_000,
            10_000
        );
        String key = StvnRegistryProfileValidator.probeKey(prodProfile);

        Optional<String> blocked = StvnRegistryProfileValidator.validateProfileCollection(
            List.of(prodProfile),
            Map.of(key, RegistryMode.LOCAL_SANDBOX)
        );
        assertTrue(blocked.isPresent());
        assertTrue(blocked.get().contains("#LOCAL_SANDBOX"));

        Optional<String> allowed = StvnRegistryProfileValidator.validateProfileCollection(
            List.of(prodProfile),
            Map.of(key, RegistryMode.IMMUTABLE)
        );
        assertTrue(allowed.isEmpty());
    }

    @Test
    @DisplayName("Three-tier merge gives PROJECT_SHARED precedence and resolves active profile deterministically")
    void testThreeTierMergeAndActiveProfileFallback() {
        StvnRegistryProfile ideSandbox = StvnRegistryProfile.createDefaultLocalSandbox();
        StvnRegistryProfile ideStaging = new StvnRegistryProfile(
            "team-staging",
            "Personal Staging Override",
            ProfileScope.IDE_APPLICATION,
            ProfileEnvironmentTier.STAGING,
            "https://old-staging.example.com",
            AuthMode.API_TOKEN,
            Optional.empty(),
            3_000,
            10_000
        );
        StvnRegistryProfile projectStaging = new StvnRegistryProfile(
            "team-staging",
            "Team Staging",
            ProfileScope.PROJECT_SHARED,
            ProfileEnvironmentTier.STAGING,
            "https://staging.example.com",
            AuthMode.API_TOKEN,
            Optional.of("telemetry"),
            5_000,
            15_000
        );

        List<StvnRegistryProfile> merged = StvnRegistryProfileValidator.mergeProfiles(
            List.of(projectStaging),
            List.of(ideSandbox, ideStaging)
        );
        assertEquals(2, merged.size());
        assertEquals("https://staging.example.com", merged.get(0).baseUrl());
        assertEquals(ProfileScope.PROJECT_SHARED, merged.get(0).scope());
        assertEquals("local-sandbox", merged.get(1).id());

        // When workspace activeProfileId is blank, first project profile wins over local-sandbox
        Optional<StvnRegistryProfile> defaultWithProject = StvnRegistryProfileValidator.resolveActiveProfile(
            List.of(projectStaging),
            List.of(ideSandbox),
            ""
        );
        assertTrue(defaultWithProject.isPresent());
        assertEquals("team-staging", defaultWithProject.get().id());

        // When zero project profiles exist and workspace activeProfileId is blank, local-sandbox wins
        Optional<StvnRegistryProfile> defaultIdeOnly = StvnRegistryProfileValidator.resolveActiveProfile(
            List.of(),
            List.of(ideStaging, ideSandbox),
            ""
        );
        assertTrue(defaultIdeOnly.isPresent());
        assertEquals("local-sandbox", defaultIdeOnly.get().id());
    }

    @Test
    @DisplayName("Draft scope partitioning and effective active profile resolution handle mixed scopes, deleted IDs, and transient blank rows")
    void testPartitionByScopeAndResolveEffectiveDraftActiveProfile() {
        StvnRegistryProfile ideSandbox = StvnRegistryProfile.createDefaultLocalSandbox();
        StvnRegistryProfile projectProd = new StvnRegistryProfile(
            "registry-2",
            "Local Production Sim",
            ProfileScope.PROJECT_SHARED,
            ProfileEnvironmentTier.PRODUCTION,
            "http://127.0.0.1:8080",
            AuthMode.API_TOKEN,
            Optional.empty(),
            3_000,
            10_000
        );
        StvnRegistryProfile transientBlankRow = new StvnRegistryProfile(
            "",
            "Editing Row",
            ProfileScope.PROJECT_SHARED,
            ProfileEnvironmentTier.STAGING,
            "https://staging.example.com",
            AuthMode.API_TOKEN,
            Optional.empty(),
            3_000,
            10_000
        );

        // Draft table order after clicking '+' appends PROJECT_SHARED after pre-seeded IDE_APPLICATION
        List<StvnRegistryProfile> draftTableRows = List.of(ideSandbox, projectProd, transientBlankRow);
        assertEquals(
            List.of(projectProd, transientBlankRow),
            StvnRegistryProfileValidator.partitionByScope(draftTableRows, ProfileScope.PROJECT_SHARED)
        );
        assertEquals(
            List.of(ideSandbox),
            StvnRegistryProfileValidator.partitionByScope(draftTableRows, ProfileScope.IDE_APPLICATION)
        );

        // Blank workspace activeProfileId promotes PROJECT_SHARED 'registry-2' while ignoring transient blank-ID rows
        assertEquals(
            Optional.of("registry-2"),
            StvnRegistryProfileValidator.resolveEffectiveDraftActiveProfile(draftTableRows, "")
                .map(StvnRegistryProfile::id)
        );

        // Explicit 'local-sandbox' workspace activeProfileId is honored when still present
        assertEquals(
            Optional.of("local-sandbox"),
            StvnRegistryProfileValidator.resolveEffectiveDraftActiveProfile(draftTableRows, "local-sandbox")
                .map(StvnRegistryProfile::id)
        );

        // Deleted/stale workspace activeProfileId falls back deterministically to first project profile, then local-sandbox
        assertEquals(
            Optional.of("registry-2"),
            StvnRegistryProfileValidator.resolveEffectiveDraftActiveProfile(draftTableRows, "deleted-profile")
                .map(StvnRegistryProfile::id)
        );
        assertEquals(
            Optional.of("local-sandbox"),
            StvnRegistryProfileValidator.resolveEffectiveDraftActiveProfile(
                List.of(ideSandbox, transientBlankRow),
                "deleted-profile"
            ).map(StvnRegistryProfile::id)
        );
        assertTrue(
            StvnRegistryProfileValidator.resolveEffectiveDraftActiveProfile(List.of(transientBlankRow), "").isEmpty()
        );
    }
}
