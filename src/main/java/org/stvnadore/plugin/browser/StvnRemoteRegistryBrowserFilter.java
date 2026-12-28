package org.stvnadore.plugin.browser;

import org.jspecify.annotations.NullMarked;
import org.stvnadore.core.StvnVocabulary;
import org.stvnadore.repository.client.CatalogListOutcome;
import org.stvnadore.repository.client.CatalogQuery;
import org.stvnadore.repository.client.StvnSchemaRegistryClient;
import org.stvnadore.repository.protocol.CatalogPage;
import org.stvnadore.repository.protocol.SchemaCatalogEntry;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BooleanSupplier;

/**
 * Pure-Java Tier 1 catalog pagination accumulator, UTC ISO-8601 row projector, 5-column
 * case-insensitive search filter, and workspace save-filename sanitizer for
 * {@code StvnRemoteRegistryBrowserPopup} ({@code US-PUB-14} AC 2).
 * <p>
 * Maintains zero {@code com.intellij.*} imports so all filtering, pagination, sorting, and
 * path-traversal defenses execute directly inside the fast headless {@code :unitTest} gate.
 *
 * @since 2.1.0
 */
@NullMarked
public final class StvnRemoteRegistryBrowserFilter {

    /** Maximum page size supported by {@code repo_api_v1.stvn_repo.stvn_d} ({@code :CatalogEntryList #maxSize 1024}). */
    public static final int CATALOG_PAGE_LIMIT = 1024;

    /** Defensive upper bound on consecutive catalog page fetches ({@code 65,536} schemas). */
    public static final int MAX_CATALOG_PAGES = 64;

    /** Placeholder displayed in the {@code Supersedes} column when {@code supersedesCasHash} is {@code #None}. */
    public static final String NONE_SUPERSEDES_PLACEHOLDER = "\u2014";

    private static final Set<String> WINDOWS_RESERVED_BASENAMES = Set.of(
        "CON", "PRN", "AUX", "NUL",
        "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
        "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9"
    );

    private static final Comparator<SchemaCatalogEntry> DETERMINISTIC_CATALOG_ORDER = Comparator
        .comparing(SchemaCatalogEntry::domain, String.CASE_INSENSITIVE_ORDER)
        .thenComparing(SchemaCatalogEntry::schemaName, String.CASE_INSENSITIVE_ORDER)
        .thenComparing(
            (SchemaCatalogEntry e) -> e.createdAt().toInstant(),
            Comparator.reverseOrder()
        )
        .thenComparing(SchemaCatalogEntry::casHash, String.CASE_INSENSITIVE_ORDER);

    private StvnRemoteRegistryBrowserFilter() {
    }

    /**
     * Immutable pre-formatted 5-column row view backing {@code StvnRemoteRegistryCatalogTableModel}.
     *
     * @param entry               underlying protocol {@link SchemaCatalogEntry}
     * @param domain              POSIX {@code #domain} column text
     * @param schemaName          canonical {@code <name>.<domain>.stvn_d} column text
     * @param casHash             64-character lowercase hexadecimal Document CAS Hash column text
     * @param supersedesDisplay   64-character predecessor CAS hash or {@code "—"} when {@code #None}
     * @param createdAtUtcDisplay deterministic UTC ISO-8601 timestamp string ({@code ...Z})
     * @since 2.1.0
     */
    public record CatalogRowView(
        SchemaCatalogEntry entry,
        String domain,
        String schemaName,
        String casHash,
        String supersedesDisplay,
        String createdAtUtcDisplay
    ) {
        /**
         * Projects a protocol {@link SchemaCatalogEntry} into a formatted 5-column {@link CatalogRowView}.
         *
         * @param entry protocol catalog entry
         * @return formatted {@link CatalogRowView}
         */
        public static CatalogRowView fromEntry(SchemaCatalogEntry entry) {
            String supersedes = entry.supersedesCasHash()
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .orElse(NONE_SUPERSEDES_PLACEHOLDER);
            return new CatalogRowView(
                entry,
                entry.domain(),
                entry.schemaName(),
                entry.casHash(),
                supersedes,
                formatUtcTimestamp(entry.createdAt())
            );
        }
    }

    /**
     * Tier 1 sealed algebraic outcome for multi-page remote catalog snapshot loading.
     *
     * @since 2.1.0
     */
    public sealed interface CatalogSnapshotOutcome permits
        CatalogSnapshotOutcome.Loaded,
        CatalogSnapshotOutcome.Cancelled,
        CatalogSnapshotOutcome.AuthenticationFailed,
        CatalogSnapshotOutcome.InsecureTransportBlocked,
        CatalogSnapshotOutcome.BadRequest,
        CatalogSnapshotOutcome.TransportFailure {

        /**
         * All catalog pages were fetched, deduplicated, and sorted deterministically.
         *
         * @param rows             deterministically sorted catalog row views
         * @param serverTotalCount authoritative {@code totalCount} reported by the registry
         * @since 2.1.0
         */
        record Loaded(List<CatalogRowView> rows, int serverTotalCount) implements CatalogSnapshotOutcome {
            /**
             * Freezes {@code rows} as an unmodifiable list.
             *
             * @param rows             catalog row views
             * @param serverTotalCount total count reported by server
             */
            public Loaded {
                rows = List.copyOf(rows);
            }
        }

        /**
         * Cooperative cancellation tripped via generation switch or popup disposal.
         *
         * @since 2.1.0
         */
        record Cancelled() implements CatalogSnapshotOutcome {
        }

        /**
         * {@code HTTP 401 Unauthorized}: Bearer token missing or rejected.
         *
         * @param message Simplified Technical English authentication failure message
         * @since 2.1.0
         */
        record AuthenticationFailed(String message) implements CatalogSnapshotOutcome {
        }

        /**
         * Offline security block: Cleartext Bearer token configured over non-loopback {@code http://}.
         *
         * @param targetUrl blocked endpoint URL
         * @since 2.1.0
         */
        record InsecureTransportBlocked(String targetUrl) implements CatalogSnapshotOutcome {
        }

        /**
         * {@code HTTP 400 Bad Request}: Invalid catalog query parameters.
         *
         * @param message Simplified Technical English validation message
         * @since 2.1.0
         */
        record BadRequest(String message) implements CatalogSnapshotOutcome {
        }

        /**
         * Network timeout, connection refusal, or protocol decoding failure.
         *
         * @param endpoint target endpoint URL
         * @param reason   Simplified Technical English failure description
         * @since 2.1.0
         */
        record TransportFailure(String endpoint, String reason) implements CatalogSnapshotOutcome {
        }
    }

    /**
     * Tier 1 sealed outcome for validating an untrusted remote {@code schemaName} before local disk writes.
     *
     * @since 2.1.0
     */
    public sealed interface SafeFileNameOutcome permits
        SafeFileNameOutcome.Valid,
        SafeFileNameOutcome.Rejected {

        /**
         * Sanitized single-segment {@code .stvn_d} filename safe for workspace persistence.
         *
         * @param fileName validated simple filename ending in {@code .stvn_d}
         * @since 2.1.0
         */
        record Valid(String fileName) implements SafeFileNameOutcome {
        }

        /**
         * Untrusted filename contained path-traversal sequences, directory separators, or illegal characters.
         *
         * @param reason Simplified Technical English rejection reason
         * @since 2.1.0
         */
        record Rejected(String reason) implements SafeFileNameOutcome {
        }
    }

    /**
     * Formats an {@link OffsetDateTime} into a canonical UTC ISO-8601 instant string ({@code ...Z}).
     *
     * @param timestamp source offset timestamp
     * @return UTC ISO-8601 string
     */
    public static String formatUtcTimestamp(OffsetDateTime timestamp) {
        return DateTimeFormatter.ISO_INSTANT.format(timestamp.withOffsetSameInstant(ZoneOffset.UTC).toInstant());
    }

    /**
     * Projects, deduplicates by lowercase {@code casHash}, and deterministically sorts raw
     * {@link SchemaCatalogEntry} records by {@code (domain ASC, schemaName ASC, createdAt DESC, casHash ASC)}.
     *
     * @param entries raw catalog entries
     * @return immutable sorted list of {@link CatalogRowView}
     */
    public static List<CatalogRowView> toSortedRows(List<SchemaCatalogEntry> entries) {
        if (entries.isEmpty()) {
            return List.of();
        }
        Map<String, SchemaCatalogEntry> uniqueByCas = new LinkedHashMap<>(entries.size());
        for (SchemaCatalogEntry entry : entries) {
            uniqueByCas.putIfAbsent(entry.casHash().trim().toLowerCase(Locale.ROOT), entry);
        }
        List<SchemaCatalogEntry> sorted = new ArrayList<>(uniqueByCas.values());
        sorted.sort(DETERMINISTIC_CATALOG_ORDER);

        List<CatalogRowView> views = new ArrayList<>(sorted.size());
        for (SchemaCatalogEntry entry : sorted) {
            views.add(CatalogRowView.fromEntry(entry));
        }
        return List.copyOf(views);
    }

    /**
     * Iterates {@code GET /api/v1/schemas} pages ({@code limit = 1024}) until all {@code totalCount}
     * catalog items are accumulated or {@code isCancelled} trips.
     *
     * @param client      configured Pure-STVN schema registry client
     * @param isCancelled cooperative cancellation predicate
     * @return total {@link CatalogSnapshotOutcome}
     */
    public static CatalogSnapshotOutcome fetchAllCatalogPages(
        StvnSchemaRegistryClient client,
        BooleanSupplier isCancelled
    ) {
        List<SchemaCatalogEntry> collected = new ArrayList<>();
        int offset = 0;
        int latestTotalCount = 0;

        for (int pageIndex = 0; pageIndex < MAX_CATALOG_PAGES; pageIndex++) {
            if (isCancelled.getAsBoolean() || Thread.currentThread().isInterrupted()) {
                return new CatalogSnapshotOutcome.Cancelled();
            }
            CatalogListOutcome outcome = client.listSchemas(
                new CatalogQuery(Optional.empty(), Optional.empty(), CATALOG_PAGE_LIMIT, offset),
                isCancelled
            );
            if (isCancelled.getAsBoolean() || Thread.currentThread().isInterrupted()) {
                return new CatalogSnapshotOutcome.Cancelled();
            }

            switch (outcome) {
                case CatalogListOutcome.Listed(CatalogPage page) -> {
                    latestTotalCount = page.totalCount();
                    List<SchemaCatalogEntry> pageItems = page.items();
                    collected.addAll(pageItems);
                    offset += pageItems.size();
                    if (pageItems.isEmpty() || offset >= page.totalCount()) {
                        return new CatalogSnapshotOutcome.Loaded(toSortedRows(collected), latestTotalCount);
                    }
                }
                case CatalogListOutcome.AuthenticationFailed(var msg) -> {
                    return new CatalogSnapshotOutcome.AuthenticationFailed(msg);
                }
                case CatalogListOutcome.InsecureTransportBlocked(var url) -> {
                    return new CatalogSnapshotOutcome.InsecureTransportBlocked(url);
                }
                case CatalogListOutcome.BadRequest(var msg) -> {
                    return new CatalogSnapshotOutcome.BadRequest(msg);
                }
                case CatalogListOutcome.TransportFailure(var endpoint, var reason) -> {
                    return new CatalogSnapshotOutcome.TransportFailure(endpoint, reason);
                }
            }
        }
        return new CatalogSnapshotOutcome.Loaded(toSortedRows(collected), Math.max(latestTotalCount, collected.size()));
    }

    /**
     * Filters {@code allRows} live in memory case-insensitively across all five columns
     * ({@code Domain}, {@code Schema Name}, {@code Document CAS Hash}, {@code Supersedes}, and
     * formatted UTC {@code Created At}). Multi-token whitespace-separated queries match when every
     * token matches at least one column in the row.
     *
     * @param allRows  complete sorted catalog rows
     * @param rawQuery raw search query from {@code SearchTextField}
     * @return immutable filtered sublist preserving {@code allRows} relative order
     */
    public static List<CatalogRowView> filterRows(List<CatalogRowView> allRows, String rawQuery) {
        String trimmed = rawQuery.trim();
        if (trimmed.isEmpty() || allRows.isEmpty()) {
            return List.copyOf(allRows);
        }
        String lowerFull = trimmed.toLowerCase(Locale.ROOT);
        String[] tokens = lowerFull.split("\\s+");

        List<CatalogRowView> matched = new ArrayList<>(allRows.size());
        for (CatalogRowView row : allRows) {
            if (matchesSingleToken(row, lowerFull) || matchesAllTokens(row, tokens)) {
                matched.add(row);
            }
        }
        return List.copyOf(matched);
    }

    private static boolean matchesAllTokens(CatalogRowView row, String[] lowerTokens) {
        for (String token : lowerTokens) {
            if (!token.isEmpty() && !matchesSingleToken(row, token)) {
                return false;
            }
        }
        return true;
    }

    private static boolean matchesSingleToken(CatalogRowView row, String lowerToken) {
        return row.domain().toLowerCase(Locale.ROOT).contains(lowerToken)
            || row.schemaName().toLowerCase(Locale.ROOT).contains(lowerToken)
            || row.casHash().toLowerCase(Locale.ROOT).contains(lowerToken)
            || row.supersedesDisplay().toLowerCase(Locale.ROOT).contains(lowerToken)
            || row.createdAtUtcDisplay().toLowerCase(Locale.ROOT).contains(lowerToken);
    }

    /**
     * Validates an untrusted remote {@code schemaName} (or user-edited save dialog filename) for
     * local workspace persistence, blocking path-traversal segments ({@code ..}), directory separators
     * ({@code /}, {@code \}), drive colons, control characters, and Windows reserved device names,
     * while guaranteeing a trailing {@code .stvn_d} extension.
     *
     * @param untrustedName untrusted remote schema filename or dialog filename
     * @return total {@link SafeFileNameOutcome}
     */
    public static SafeFileNameOutcome sanitizeWorkspaceSaveFileName(String untrustedName) {
        String trimmed = untrustedName.trim();
        if (trimmed.isEmpty()) {
            return new SafeFileNameOutcome.Rejected("Schema filename must not be empty.");
        }
        if (trimmed.equals(".") || trimmed.equals("..") || trimmed.contains("..")) {
            return new SafeFileNameOutcome.Rejected(
                "Blocked unsafe schema filename '" + trimmed + "' containing path-traversal segments."
            );
        }
        for (int i = 0; i < trimmed.length(); i++) {
            char ch = trimmed.charAt(i);
            if (ch == '/' || ch == '\\' || ch == ':') {
                return new SafeFileNameOutcome.Rejected(
                    "Blocked unsafe schema filename '" + trimmed + "' containing directory or drive separators."
                );
            }
            if (ch < 0x20 || ch == '<' || ch == '>' || ch == '"' || ch == '|' || ch == '?' || ch == '*') {
                return new SafeFileNameOutcome.Rejected(
                    "Blocked unsafe schema filename '" + trimmed + "' containing illegal filesystem characters."
                );
            }
        }
        if (trimmed.endsWith(".") || trimmed.endsWith(" ")) {
            return new SafeFileNameOutcome.Rejected(
                "Blocked unsafe schema filename '" + trimmed + "' ending with a trailing dot or space."
            );
        }

        int firstDot = trimmed.indexOf('.');
        String leadingStem = (firstDot > 0 ? trimmed.substring(0, firstDot) : trimmed).toUpperCase(Locale.ROOT);
        if (WINDOWS_RESERVED_BASENAMES.contains(leadingStem)) {
            return new SafeFileNameOutcome.Rejected(
                "Blocked reserved OS device name '" + trimmed + "'."
            );
        }

        String normalized = trimmed.endsWith(StvnVocabulary.EXT_STVN_D)
            ? trimmed
            : trimmed + StvnVocabulary.EXT_STVN_D;
        return new SafeFileNameOutcome.Valid(normalized);
    }

    /**
     * Locates the index of a target schema in {@code visibleRows} preferring exact 64-hex {@code casHash}
     * parity and falling back to case-insensitive {@code schemaName} parity.
     *
     * @param visibleRows         currently visible table rows
     * @param highlightCasHash    optional target Document CAS Hash
     * @param highlightSchemaName optional fallback target schema filename
     * @return zero-based row index in {@code visibleRows}, or {@code -1} if absent
     */
    public static int findHighlightRowIndex(
        List<CatalogRowView> visibleRows,
        Optional<String> highlightCasHash,
        Optional<String> highlightSchemaName
    ) {
        if (visibleRows.isEmpty()) {
            return -1;
        }
        if (highlightCasHash.isPresent()) {
            String targetCas = highlightCasHash.get().trim();
            if (!targetCas.isEmpty()) {
                for (int i = 0; i < visibleRows.size(); i++) {
                    if (visibleRows.get(i).casHash().equalsIgnoreCase(targetCas)) {
                        return i;
                    }
                }
            }
        }
        if (highlightSchemaName.isPresent()) {
            String targetName = highlightSchemaName.get().trim();
            if (!targetName.isEmpty()) {
                for (int i = 0; i < visibleRows.size(); i++) {
                    if (visibleRows.get(i).schemaName().equalsIgnoreCase(targetName)) {
                        return i;
                    }
                }
            }
        }
        return -1;
    }
}
