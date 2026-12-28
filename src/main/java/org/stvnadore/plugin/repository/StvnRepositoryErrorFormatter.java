package org.stvnadore.plugin.repository;

import org.jspecify.annotations.NullMarked;
import org.stvnadore.repository.protocol.DomainForbiddenError;

import java.util.Locale;

/**
 * Pure-Java Tier 1 Simplified Technical English formatter for repository control-plane and
 * transport failure outcomes.
 * <p>
 * Maintains zero {@code com.intellij.*} dependencies so {@code HTTP 403 DomainForbiddenError},
 * {@code HTTP 401}, {@code HTTP 5xx}, and transport error deduplication rules execute directly
 * inside headless {@code :unitTest} suites.
 *
 * @since 2.1.0
 */
@NullMarked
public final class StvnRepositoryErrorFormatter {

    private StvnRepositoryErrorFormatter() {
    }

    /**
     * Formats an {@code HTTP 403} {@link DomainForbiddenError} returned during schema publication
     * or dry-run evaluation without duplicating the principal and domain clause when the server
     * message already states them.
     *
     * @param error decoded domain authorization error
     * @return single crisp Simplified Technical English error sentence
     */
    public static String formatDomainForbidden(DomainForbiddenError error) {
        return formatDomainForbiddenInternal(error, "publish schemas in");
    }

    /**
     * Formats an {@code HTTP 403} {@link DomainForbiddenError} returned during a
     * {@code LOCAL_SANDBOX} {@code If-Match-CAS} draft rebind operation without duplicating the
     * principal and domain clause.
     *
     * @param error decoded domain authorization error
     * @return single crisp Simplified Technical English error sentence
     */
    public static String formatSandboxRebindDomainForbidden(DomainForbiddenError error) {
        return formatDomainForbiddenInternal(error, "rebind sandbox schemas in");
    }

    /**
     * Formats an {@code HTTP 401} authentication failure message without redundant status prefixes.
     *
     * @param rawMessage server or client authentication error text
     * @return normalized Simplified Technical English authentication failure message
     */
    public static String formatAuthenticationFailure(String rawMessage) {
        String trimmed = rawMessage.trim();
        if (trimmed.isEmpty()) {
            return "Registry rejected Bearer credentials with HTTP 401 Unauthorized.";
        }
        return ensureTerminalPunctuation(trimmed);
    }

    /**
     * Formats an {@code HTTP 5xx} storage or server availability failure without repeating the
     * HTTP status code when the message already reports it.
     *
     * @param statusCode HTTP {@code 5xx} status code
     * @param rawMessage server or client storage failure description
     * @return normalized Simplified Technical English storage error message
     */
    public static String formatServerStorageFailure(int statusCode, String rawMessage) {
        String trimmed = rawMessage.trim();
        String statusToken = Integer.toString(statusCode);
        if (trimmed.isEmpty()) {
            return "Registry storage unavailable (HTTP " + statusToken + ").";
        }
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.contains("http " + statusToken) || lower.contains("http status " + statusToken)) {
            return ensureTerminalPunctuation(trimmed);
        }
        return "Registry storage unavailable (HTTP " + statusToken + "): "
            + ensureTerminalPunctuation(trimmed);
    }

    /**
     * Formats a network transport failure without echoing the endpoint URL twice when {@code reason}
     * already contains {@code endpoint}.
     *
     * @param endpoint target registry URL
     * @param reason   sanitized transport failure description
     * @return normalized Simplified Technical English transport error message
     */
    public static String formatTransportFailure(String endpoint, String reason) {
        String cleanEndpoint = endpoint.trim();
        String cleanReason = reason.trim();
        if (cleanReason.isEmpty()) {
            return "Cannot reach registry endpoint '" + cleanEndpoint + "'.";
        }
        if (!cleanEndpoint.isEmpty()
                && cleanReason.toLowerCase(Locale.ROOT).contains(cleanEndpoint.toLowerCase(Locale.ROOT))) {
            return ensureTerminalPunctuation(cleanReason);
        }
        return "Cannot reach registry endpoint '" + cleanEndpoint + "': "
            + ensureTerminalPunctuation(cleanReason);
    }

    private static String formatDomainForbiddenInternal(
        DomainForbiddenError error,
        String actionVerbPhrase
    ) {
        String principal = error.principalId().trim();
        String domain = error.attemptedDomain().trim();
        String message = error.message().trim();

        String canonicalClause = buildCanonicalDomainClause(principal, domain, actionVerbPhrase);
        if (message.isEmpty() || isGenericForbiddenToken(message)) {
            return canonicalClause + ".";
        }
        if (alreadyStatesPrincipalAndDomain(message, principal, domain)) {
            return ensureTerminalPunctuation(message);
        }
        return canonicalClause + ": " + ensureTerminalPunctuation(message);
    }

    private static String buildCanonicalDomainClause(
        String principal,
        String domain,
        String actionVerbPhrase
    ) {
        String subject = principal.isEmpty()
            ? "Authenticated principal"
            : "Principal '" + principal + "'";
        if (domain.isEmpty()) {
            return subject + " is not authorized to " + actionVerbPhrase + " the requested domain";
        }
        return subject + " is not authorized to " + actionVerbPhrase + " domain '" + domain + "'";
    }

    private static boolean alreadyStatesPrincipalAndDomain(
        String message,
        String principal,
        String domain
    ) {
        String lowerMsg = message.toLowerCase(Locale.ROOT);
        boolean mentionsPrincipal = principal.isEmpty()
            || lowerMsg.contains(principal.toLowerCase(Locale.ROOT));
        boolean mentionsDomain = domain.isEmpty()
            || lowerMsg.contains(domain.toLowerCase(Locale.ROOT));
        boolean mentionsAuthConcept = lowerMsg.contains("not authorized")
            || lowerMsg.contains("forbidden")
            || lowerMsg.contains("permission")
            || lowerMsg.contains("unauthorized");
        return mentionsPrincipal && mentionsDomain && mentionsAuthConcept;
    }

    private static boolean isGenericForbiddenToken(String message) {
        String lower = message.toLowerCase(Locale.ROOT);
        return "forbidden".equals(lower)
            || "forbidden.".equals(lower)
            || "403".equals(lower)
            || "http 403".equals(lower)
            || "http 403 forbidden".equals(lower)
            || "http 403 forbidden.".equals(lower);
    }

    private static String ensureTerminalPunctuation(String text) {
        if (text.isEmpty()) {
            return text;
        }
        char last = text.charAt(text.length() - 1);
        if (last == '.' || last == '!' || last == '?') {
            return text;
        }
        return text + ".";
    }
}
