package org.stvnadore.plugin.repository;

import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.stvnadore.repository.protocol.DomainForbiddenError;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * Pure-Java headless JUnit 5 test suite for {@link StvnRepositoryErrorFormatter}
 * executed under {@code gradlew unitTest} with zero {@code com.intellij.*} dependencies.
 */
@NullMarked
final class StvnRepositoryErrorFormatterUnitTest {

    @Test
    @DisplayName("Canonical server 403 DomainForbidden publish message emits a single crisp STE sentence without duplication")
    void testCanonicalServerPublishDomainForbiddenNotDuplicated() {
        DomainForbiddenError serverErr = new DomainForbiddenError(
            "jim-publisher",
            "billing",
            List.of("commerce", "gaming"),
            "Principal 'jim-publisher' is not authorized to publish schemas in domain 'billing'."
        );

        String formatted = StvnRepositoryErrorFormatter.formatDomainForbidden(serverErr);
        assertEquals(
            "Principal 'jim-publisher' is not authorized to publish schemas in domain 'billing'.",
            formatted
        );
        assertEquals(
            formatted.indexOf("jim-publisher"),
            formatted.lastIndexOf("jim-publisher"),
            "Principal identifier must appear once in formatted 403 message"
        );
        assertEquals(
            formatted.indexOf("billing"),
            formatted.lastIndexOf("billing"),
            "Attempted domain must appear once in formatted 403 message"
        );
        assertFalse(formatted.contains(": Principal"), "Must not duplicate Principal prefix clause");
    }

    @Test
    @DisplayName("Canonical server 403 DomainForbidden sandbox rebind message emits a single crisp STE sentence")
    void testCanonicalServerSandboxRebindDomainForbiddenNotDuplicated() {
        DomainForbiddenError rebindErr = new DomainForbiddenError(
            "jim-publisher",
            "billing",
            List.of("commerce"),
            "Principal 'jim-publisher' is not authorized to rebind sandbox schemas in domain 'billing'."
        );

        assertEquals(
            "Principal 'jim-publisher' is not authorized to rebind sandbox schemas in domain 'billing'.",
            StvnRepositoryErrorFormatter.formatSandboxRebindDomainForbidden(rebindErr)
        );
    }

    @Test
    @DisplayName("Custom proxy bare policy reasons and generic/whitespace 403 tokens fall back deterministically")
    void testCustomProxyBareReasonAndGenericForbiddenFallback() {
        DomainForbiddenError proxyPolicyErr = new DomainForbiddenError(
            "jim-publisher",
            "billing",
            List.of("commerce", "gaming"),
            "Domain ACL policy 'prod-lockdown' denied write access"
        );
        assertEquals(
            "Principal 'jim-publisher' is not authorized to publish schemas in domain 'billing': "
                + "Domain ACL policy 'prod-lockdown' denied write access.",
            StvnRepositoryErrorFormatter.formatDomainForbidden(proxyPolicyErr)
        );

        DomainForbiddenError genericForbidden = new DomainForbiddenError(
            "jim-publisher",
            "billing",
            List.of(),
            "HTTP 403 Forbidden"
        );
        assertEquals(
            "Principal 'jim-publisher' is not authorized to publish schemas in domain 'billing'.",
            StvnRepositoryErrorFormatter.formatDomainForbidden(genericForbidden)
        );

        DomainForbiddenError whitespaceMessage = new DomainForbiddenError(
            "jim-publisher",
            "billing",
            List.of(),
            "   "
        );
        assertEquals(
            "Principal 'jim-publisher' is not authorized to rebind sandbox schemas in domain 'billing'.",
            StvnRepositoryErrorFormatter.formatSandboxRebindDomainForbidden(whitespaceMessage)
        );

        DomainForbiddenError anonymousEmptyDomain = new DomainForbiddenError(
            "",
            "",
            List.of(),
            "Forbidden"
        );
        assertEquals(
            "Authenticated principal is not authorized to publish schemas in the requested domain.",
            StvnRepositoryErrorFormatter.formatDomainForbidden(anonymousEmptyDomain)
        );
    }

    @Test
    @DisplayName("401 AuthenticationFailed, 5xx ServerStorageFailure, and TransportFailure avoid redundant status or URL repetition")
    void testAuthenticationStorageAndTransportDeduplication() {
        assertEquals(
            "Invalid Bearer token.",
            StvnRepositoryErrorFormatter.formatAuthenticationFailure("Invalid Bearer token")
        );
        assertEquals(
            "Registry rejected Bearer credentials with HTTP 401 Unauthorized.",
            StvnRepositoryErrorFormatter.formatAuthenticationFailure("  ")
        );

        assertEquals(
            "Registry storage unavailable (HTTP 503): Physical CAS storage failed to persist schema shard.",
            StvnRepositoryErrorFormatter.formatServerStorageFailure(
                503,
                "Physical CAS storage failed to persist schema shard."
            )
        );
        assertEquals(
            "Registry server failed with HTTP status 503.",
            StvnRepositoryErrorFormatter.formatServerStorageFailure(
                503,
                "Registry server failed with HTTP status 503."
            )
        );
        assertEquals(
            "Registry storage unavailable (HTTP 502).",
            StvnRepositoryErrorFormatter.formatServerStorageFailure(502, "")
        );

        assertEquals(
            "Cannot reach registry endpoint 'http://127.0.0.1:8080/api/v1/schemas': "
                + "Cannot connect to registry endpoint; verify that the server is running and reachable.",
            StvnRepositoryErrorFormatter.formatTransportFailure(
                "http://127.0.0.1:8080/api/v1/schemas",
                "Cannot connect to registry endpoint; verify that the server is running and reachable."
            )
        );
        assertEquals(
            "Unexpected HTTP status 502 from health endpoint 'http://127.0.0.1:8080/api/v1/health'.",
            StvnRepositoryErrorFormatter.formatTransportFailure(
                "http://127.0.0.1:8080/api/v1/health",
                "Unexpected HTTP status 502 from health endpoint 'http://127.0.0.1:8080/api/v1/health'."
            )
        );
    }
}
