package org.stvnadore.plugin.browser;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;
import org.stvnadore.plugin.browser.StvnRemoteRegistryBrowserFilter.CatalogRowView;
import org.stvnadore.plugin.browser.StvnRemoteRegistryBrowserFilter.CatalogSnapshotOutcome;
import org.stvnadore.plugin.browser.StvnRemoteRegistryBrowserFilter.SafeFileNameOutcome;
import org.stvnadore.repository.client.StvnRegistryClientConfig;
import org.stvnadore.repository.client.StvnSchemaRegistryClient;
import org.stvnadore.repository.codec.RepoApiWireCodec;
import org.stvnadore.repository.codec.RepoHttpHeaders;
import org.stvnadore.repository.codec.RepoMediaTypes;
import org.stvnadore.repository.protocol.CatalogPage;
import org.stvnadore.repository.protocol.ProtocolError;
import org.stvnadore.repository.protocol.RepoErrorEnvelope;
import org.stvnadore.repository.protocol.SchemaCatalogEntry;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Fast headless pure-Java unit test suite for {@link StvnRemoteRegistryBrowserFilter}
 * ({@code US-PUB-14} AC 2).
 * <p>
 * Maintains zero {@code com.intellij.*} imports so all 5-column search, pagination, sorting, and
 * path-traversal invariants execute inside {@code :unitTest}.
 */
@NullMarked
class StvnRemoteRegistryBrowserFilterUnitTest {

    private static final String CAS_A = "a".repeat(64);
    private static final String CAS_B = "b".repeat(64);
    private static final String CAS_C = "c".repeat(64);
    private static final String CAS_PREV = "f0".repeat(32);

    @Test
    void formatsOffsetDateTimeDeterministicallyInUtcIso8601() {
        OffsetDateTime nonUtc = OffsetDateTime.of(2026, 12, 24, 18, 30, 15, 0, ZoneOffset.ofHours(-6));
        assertEquals("2026-12-25T00:30:15Z", StvnRemoteRegistryBrowserFilter.formatUtcTimestamp(nonUtc));
    }

    @Test
    void sortsDeterministicallyAndDeduplicatesByCasHash() {
        SchemaCatalogEntry billingOlder = new SchemaCatalogEntry(
            "invoice.billing.stvn_d",
            "billing",
            CAS_B,
            Optional.empty(),
            OffsetDateTime.parse("2026-12-20T10:00:00Z"),
            0
        );
        SchemaCatalogEntry commerceNewer = new SchemaCatalogEntry(
            "orders.commerce.stvn_d",
            "commerce",
            CAS_C,
            Optional.of(CAS_PREV),
            OffsetDateTime.parse("2026-12-24T12:00:00Z"),
            1
        );
        SchemaCatalogEntry commerceOlder = new SchemaCatalogEntry(
            "orders.commerce.stvn_d",
            "commerce",
            CAS_A,
            Optional.empty(),
            OffsetDateTime.parse("2026-12-22T12:00:00Z"),
            0
        );
        SchemaCatalogEntry duplicateCasUpper = new SchemaCatalogEntry(
            "invoice.billing.stvn_d",
            "billing",
            CAS_B.toUpperCase(),
            Optional.empty(),
            OffsetDateTime.parse("2026-12-20T10:00:00Z"),
            0
        );

        List<CatalogRowView> rows = StvnRemoteRegistryBrowserFilter.toSortedRows(
            List.of(commerceOlder, billingOlder, commerceNewer, duplicateCasUpper)
        );

        assertEquals(3, rows.size());
        assertEquals(CAS_B, rows.get(0).casHash());
        assertEquals(StvnRemoteRegistryBrowserFilter.NONE_SUPERSEDES_PLACEHOLDER, rows.get(0).supersedesDisplay());
        assertEquals(CAS_C, rows.get(1).casHash());
        assertEquals(CAS_PREV, rows.get(1).supersedesDisplay());
        assertEquals(CAS_A, rows.get(2).casHash());
    }

    @Test
    void filtersCaseInsensitivelyAcrossAllFiveColumnsAndMultiTokenQueries() {
        List<CatalogRowView> rows = StvnRemoteRegistryBrowserFilter.toSortedRows(List.of(
            new SchemaCatalogEntry(
                "orders.commerce.stvn_d",
                "commerce",
                "11223344" + "a".repeat(56),
                Optional.of(CAS_PREV),
                OffsetDateTime.parse("2026-12-24T08:15:00Z"),
                0
            ),
            new SchemaCatalogEntry(
                "ledger.finance.stvn_d",
                "finance",
                "99887766" + "b".repeat(56),
                Optional.empty(),
                OffsetDateTime.parse("2026-11-01T14:00:00Z"),
                0
            )
        ));

        // 1. Blank query returns all rows
        assertEquals(2, StvnRemoteRegistryBrowserFilter.filterRows(rows, "   ").size());

        // 2. Column 0 (Domain)
        List<CatalogRowView> byDomain = StvnRemoteRegistryBrowserFilter.filterRows(rows, "COMMERCE");
        assertEquals(1, byDomain.size());
        assertEquals("orders.commerce.stvn_d", byDomain.get(0).schemaName());

        // 3. Column 1 (Schema Name)
        List<CatalogRowView> byName = StvnRemoteRegistryBrowserFilter.filterRows(rows, "LEDGER.FINANCE");
        assertEquals(1, byName.size());
        assertEquals("finance", byName.get(0).domain());

        // 4. Column 2 (Document CAS Hash)
        List<CatalogRowView> byCas = StvnRemoteRegistryBrowserFilter.filterRows(rows, "11223344AA");
        assertEquals(1, byCas.size());
        assertEquals("orders.commerce.stvn_d", byCas.get(0).schemaName());

        // 5. Column 3 (Supersedes — both #Some hash and "—" placeholder)
        List<CatalogRowView> bySupersedes = StvnRemoteRegistryBrowserFilter.filterRows(rows, "F0F0F0");
        assertEquals(1, bySupersedes.size());
        assertEquals("orders.commerce.stvn_d", bySupersedes.get(0).schemaName());

        List<CatalogRowView> byRootPlaceholder = StvnRemoteRegistryBrowserFilter.filterRows(
            rows,
            StvnRemoteRegistryBrowserFilter.NONE_SUPERSEDES_PLACEHOLDER
        );
        assertEquals(1, byRootPlaceholder.size());
        assertEquals("ledger.finance.stvn_d", byRootPlaceholder.get(0).schemaName());

        // 6. Column 4 (Formatted UTC Created At)
        List<CatalogRowView> byUtcDate = StvnRemoteRegistryBrowserFilter.filterRows(rows, "2026-11-01t14:00");
        assertEquals(1, byUtcDate.size());
        assertEquals("ledger.finance.stvn_d", byUtcDate.get(0).schemaName());

        // 7. Multi-token cross-column query
        List<CatalogRowView> multiToken = StvnRemoteRegistryBrowserFilter.filterRows(rows, "commerce 2026-12-24");
        assertEquals(1, multiToken.size());
        assertEquals("orders.commerce.stvn_d", multiToken.get(0).schemaName());

        assertTrue(StvnRemoteRegistryBrowserFilter.filterRows(rows, "commerce 2026-11-01").isEmpty());
    }

    @Test
    void accumulatesMultiPageCatalogResponsesAndHonorsMidPageCancellation() throws IOException {
        SchemaCatalogEntry pageOneEntry = new SchemaCatalogEntry(
            "orders.commerce.stvn_d",
            "commerce",
            CAS_A,
            Optional.empty(),
            OffsetDateTime.parse("2026-12-24T01:00:00Z"),
            0
        );
        SchemaCatalogEntry pageTwoEntry = new SchemaCatalogEntry(
            "audit.security.stvn_d",
            "security",
            CAS_B,
            Optional.of(CAS_A),
            OffsetDateTime.parse("2026-12-24T02:00:00Z"),
            0
        );

        AtomicInteger requestCount = new AtomicInteger();
        AtomicBoolean cancelOnSecondPage = new AtomicBoolean(false);
        AtomicBoolean cancelledFlag = new AtomicBoolean(false);

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newCachedThreadPool());
        server.createContext("/api/v1/schemas", exchange -> {
            requestCount.incrementAndGet();
            String query = Optional.ofNullable(exchange.getRequestURI().getQuery()).orElse("");
            CatalogPage page;
            if (query.contains("offset=0")) {
                page = new CatalogPage(List.of(pageOneEntry), 2, 1, 0);
                if (cancelOnSecondPage.get()) {
                    cancelledFlag.set(true);
                }
            } else {
                page = new CatalogPage(List.of(pageTwoEntry), 2, 1, 1);
            }
            byte[] payload = RepoApiWireCodec.encodeCatalogPageBinary(page);
            sendBinaryResponse(exchange, 200, payload);
        });
        server.start();

        try {
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
            try (var client = new StvnSchemaRegistryClient(StvnRegistryClientConfig.of(baseUrl))) {
                CatalogSnapshotOutcome loaded = StvnRemoteRegistryBrowserFilter.fetchAllCatalogPages(
                    client,
                    () -> false
                );
                CatalogSnapshotOutcome.Loaded ok = assertInstanceOf(CatalogSnapshotOutcome.Loaded.class, loaded);
                assertEquals(2, ok.serverTotalCount());
                assertEquals(2, ok.rows().size());
                assertEquals("commerce", ok.rows().get(0).domain());
                assertEquals("security", ok.rows().get(1).domain());

                // Verify cooperative cancellation between page 1 and page 2
                requestCount.set(0);
                cancelledFlag.set(false);
                cancelOnSecondPage.set(true);
                CatalogSnapshotOutcome cancelled = StvnRemoteRegistryBrowserFilter.fetchAllCatalogPages(
                    client,
                    cancelledFlag::get
                );
                assertInstanceOf(CatalogSnapshotOutcome.Cancelled.class, cancelled);
                assertEquals(1, requestCount.get());
            }
        } finally {
            server.stop(0);
        }
    }

    @Test
    void surfacesAuthenticationAndOfflineInsecureTransportOutcomes() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newSingleThreadExecutor());
        server.createContext("/api/v1/schemas", exchange -> {
            RepoErrorEnvelope err = new RepoErrorEnvelope.Protocol(
                new ProtocolError("ERR_UNAUTHORIZED", "Valid Bearer token is required.")
            );
            sendBinaryResponse(exchange, 401, RepoApiWireCodec.encodeErrorEnvelopeBinary(err));
        });
        server.start();

        try {
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
            try (var client = new StvnSchemaRegistryClient(StvnRegistryClientConfig.of(baseUrl))) {
                CatalogSnapshotOutcome authFailed = StvnRemoteRegistryBrowserFilter.fetchAllCatalogPages(
                    client,
                    () -> false
                );
                assertInstanceOf(CatalogSnapshotOutcome.AuthenticationFailed.class, authFailed);
            }

            // Non-loopback plain HTTP with Bearer token must be blocked offline with zero socket traffic
            StvnRegistryClientConfig insecureCfg = StvnRegistryClientConfig.builder(
                    URI.create("http://registry.internal.example:8080")
                )
                .bearerTokenSupplier(() -> Optional.of("secret-token"))
                .allowInsecureHttpAuth(false)
                .build();
            try (var insecureClient = new StvnSchemaRegistryClient(insecureCfg)) {
                CatalogSnapshotOutcome blocked = StvnRemoteRegistryBrowserFilter.fetchAllCatalogPages(
                    insecureClient,
                    () -> false
                );
                assertInstanceOf(CatalogSnapshotOutcome.InsecureTransportBlocked.class, blocked);
            }
        } finally {
            server.stop(0);
        }
    }

    @Test
    void blocksPathTraversalAndIllegalSaveFilenamesWhileAcceptingValidDefsNames() {
        List<String> maliciousNames = List.of(
            "",
            "   ",
            ".",
            "..",
            "../evil.commerce.stvn_d",
            "..\\evil.commerce.stvn_d",
            "orders..evil.stvn_d",
            "sub/orders.commerce.stvn_d",
            "sub\\orders.commerce.stvn_d",
            "C:orders.commerce.stvn_d",
            "CON.commerce.stvn_d",
            "lpt1.commerce.stvn_d",
            "orders<bad>.commerce.stvn_d",
            "orders|bad.commerce.stvn_d",
            "orders.commerce.stvn_d.",
            "orders\u0000.commerce.stvn_d"
        );
        for (String bad : maliciousNames) {
            SafeFileNameOutcome outcome = StvnRemoteRegistryBrowserFilter.sanitizeWorkspaceSaveFileName(bad);
            assertInstanceOf(SafeFileNameOutcome.Rejected.class, outcome, "Expected rejection for: " + bad);
        }

        SafeFileNameOutcome valid = StvnRemoteRegistryBrowserFilter.sanitizeWorkspaceSaveFileName(
            "  orders.commerce.stvn_d  "
        );
        assertEquals("orders.commerce.stvn_d", assertInstanceOf(SafeFileNameOutcome.Valid.class, valid).fileName());

        SafeFileNameOutcome appendedExt = StvnRemoteRegistryBrowserFilter.sanitizeWorkspaceSaveFileName(
            "orders.commerce"
        );
        assertEquals(
            "orders.commerce.stvn_d",
            assertInstanceOf(SafeFileNameOutcome.Valid.class, appendedExt).fileName()
        );
    }

    @Test
    void findsHighlightRowPreferringCasHashThenSchemaName() {
        List<CatalogRowView> rows = StvnRemoteRegistryBrowserFilter.toSortedRows(List.of(
            new SchemaCatalogEntry(
                "alpha.commerce.stvn_d",
                "commerce",
                CAS_A,
                Optional.empty(),
                OffsetDateTime.parse("2026-12-24T01:00:00Z"),
                0
            ),
            new SchemaCatalogEntry(
                "beta.commerce.stvn_d",
                "commerce",
                CAS_B,
                Optional.empty(),
                OffsetDateTime.parse("2026-12-24T02:00:00Z"),
                0
            )
        ));

        assertEquals(
            1,
            StvnRemoteRegistryBrowserFilter.findHighlightRowIndex(
                rows,
                Optional.of(CAS_B),
                Optional.of("alpha.commerce.stvn_d")
            )
        );
        assertEquals(
            0,
            StvnRemoteRegistryBrowserFilter.findHighlightRowIndex(
                rows,
                Optional.of(CAS_C),
                Optional.of("ALPHA.COMMERCE.STVN_D")
            )
        );
        assertEquals(
            -1,
            StvnRemoteRegistryBrowserFilter.findHighlightRowIndex(
                rows,
                Optional.of(CAS_C),
                Optional.of("missing.commerce.stvn_d")
            )
        );
    }

    private static void sendBinaryResponse(HttpExchange exchange, int status, byte[] body) throws IOException {
        exchange.getResponseHeaders().set(RepoHttpHeaders.CONTENT_TYPE, RepoMediaTypes.APPLICATION_STVN_BIN_PROTO_1);
        exchange.sendResponseHeaders(status, body.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(body);
        }
    }
}
