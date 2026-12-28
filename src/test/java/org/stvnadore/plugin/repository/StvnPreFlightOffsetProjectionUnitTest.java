package org.stvnadore.plugin.repository;

import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.stvnadore.core.StvnDiagnostic;
import org.stvnadore.core.validation.CatalogValidationOutcome;
import org.stvnadore.core.validation.StvnCatalogSchemaValidator;
import org.stvnadore.plugin.repository.StvnPreFlightCoordinateProjector.Utf16ProjectedCoordinates;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure-Java headless JUnit 5 test suite verifying {@link StvnPreFlightCoordinateProjector}
 * {@code 0}-based USV to {@code 0}-based UTF-16 offset projection on astral UTF-8 inputs
 * and Strategy {@code 0x06}/{@code 0x07} wire digest computation under {@code gradlew unitTest}.
 */
@NullMarked
final class StvnPreFlightOffsetProjectionUnitTest {

    @Test
    @DisplayName("Astral UTF-8 emoji comment header shifts UTF-16 offsets by +1 per surrogate pair in single-file .stvn_d")
    void testAstralEmojiUsvToUtf16ProjectionInSingleSchema() {
        // 3 astral supplementary emoji: U+1F6F0 (🛰), U+1F680 (🚀), U+1F9EA (🧪) -> +3 UTF-16 delta
        String source = """
            // 🛰️🚀🧪
            {
              :meta {
                #name "orders"
                #kind #DEFS
              }
              :defs {
                :OrderId :Int
              }
            }
            """;
        Map<String, String> workspace = Map.of("/workspace/orders.stvn_d", source);
        CatalogValidationOutcome outcome = StvnCatalogSchemaValidator.prepareForPublication(
            workspace,
            "/workspace/orders.stvn_d"
        );
        CatalogValidationOutcome.Rejected rejected =
            assertInstanceOf(CatalogValidationOutcome.Rejected.class, outcome);
        assertFalse(rejected.errors().isEmpty());

        StvnDiagnostic err = rejected.errors().getFirst();
        assertEquals("E031", err.canonicalCode().orElse(""));

        Utf16ProjectedCoordinates projected = StvnPreFlightCoordinateProjector.projectDiagnosticInWorkspace(
            err,
            workspace,
            "/workspace/orders.stvn_d"
        );
        assertEquals("orders.stvn_d", projected.displayFileName());
        assertEquals(err.startOffset() + 3, projected.utf16StartOffset());
        assertEquals(err.endOffset() + 3, projected.utf16EndOffset());
        String highlightedUtf16Slice = source.substring(projected.utf16StartOffset(), projected.utf16EndOffset());
        assertTrue(highlightedUtf16Slice.startsWith("{") || highlightedUtf16Slice.contains(":meta"));
    }

    @Test
    @DisplayName("Cross-file :include diagnostic in child .stvn_di resolves child buffer and projects child astral UTF-16 offset")
    void testCrossFileModularAstralOffsetProjection() {
        String rootSource = """
            {
              :meta {
                #name "checkout"
                #domain "commerce"
                #kind #DEFS_INCLUDE
              }
              :defs {
                :include [ "money.commerce.stvn_di" ]
                :OrderTotal :MoneyAmount
              }
            }
            """;
        // Child has 2 astral emoji (🚀🧪 -> +2 UTF-16 shift) before negative-zero -0.0 violation (E009)
        String childSource = """
            // 🚀🧪 child module
            {
              :meta {
                #name "money"
                #domain "commerce"
                #kind #DEFS_INCLUDE
              }
              :defs {
                :MoneyAmount :Float
                #BAD_ZERO :MoneyAmount -0.0
              }
            }
            """;
        Map<String, String> workspace = Map.of(
            "/ws/checkout.commerce.stvn_di", rootSource,
            "/ws/money.commerce.stvn_di", childSource
        );
        CatalogValidationOutcome outcome = StvnCatalogSchemaValidator.prepareForPublication(
            workspace,
            "/ws/checkout.commerce.stvn_di"
        );
        CatalogValidationOutcome.Rejected rejected =
            assertInstanceOf(CatalogValidationOutcome.Rejected.class, outcome);
        assertFalse(rejected.errors().isEmpty());

        StvnDiagnostic e009 = rejected.errors().stream()
            .filter(d -> "E009".equals(d.canonicalCode().orElse("")))
            .findFirst()
            .orElseThrow();

        Utf16ProjectedCoordinates projected = StvnPreFlightCoordinateProjector.projectDiagnosticInWorkspace(
            e009,
            workspace,
            "/ws/checkout.commerce.stvn_di"
        );
        assertEquals("/ws/money.commerce.stvn_di", projected.resolvedSourceKey());
        assertEquals("money.commerce.stvn_di", projected.displayFileName());
        assertEquals(e009.startOffset() + 2, projected.utf16StartOffset());
        assertEquals("-0.0", childSource.substring(projected.utf16StartOffset(), projected.utf16EndOffset()));
    }

    @Test
    @DisplayName("Mirrored shared-fixtures gate2_missing_domain_astral_usv.stvn_d projects exact UTF-16 span and computes valid wire digests")
    void testMirroredAstralFixtureAndWireDigestComputation() throws Exception {
        Path root = resolvePluginRoot();
        Path astralFixture = root.resolve(
            "src/test/resources/shared-fixtures/repository/rejected/gate2_missing_domain_astral_usv.stvn_d"
        );
        assertTrue(Files.exists(astralFixture), "Expected mirrored fixture: " + astralFixture);
        String astralSource = Files.readString(astralFixture, StandardCharsets.UTF_8);

        Map<String, String> rejectedWs = Map.of("gate2_missing_domain_astral_usv.stvn_d", astralSource);
        CatalogValidationOutcome rejectedOut = StvnCatalogSchemaValidator.prepareForPublication(
            rejectedWs,
            "gate2_missing_domain_astral_usv.stvn_d"
        );
        CatalogValidationOutcome.Rejected rejected =
            assertInstanceOf(CatalogValidationOutcome.Rejected.class, rejectedOut);
        StvnDiagnostic diag = rejected.errors().getFirst();
        Utf16ProjectedCoordinates coords = StvnPreFlightCoordinateProjector.projectDiagnosticInWorkspace(
            diag,
            rejectedWs,
            "gate2_missing_domain_astral_usv.stvn_d"
        );
        assertTrue(coords.utf16StartOffset() > diag.startOffset());

        Path validFixture = root.resolve(
            "src/test/resources/shared-fixtures/repository/valid/orders.commerce.stvn_d"
        );
        assertTrue(Files.exists(validFixture), "Expected mirrored fixture: " + validFixture);
        String validSource = Files.readString(validFixture, StandardCharsets.UTF_8);
        CatalogValidationOutcome validOut = StvnCatalogSchemaValidator.prepareForPublication(
            Map.of("orders.commerce.stvn_d", validSource),
            "orders.commerce.stvn_d"
        );
        CatalogValidationOutcome.Valid valid =
            assertInstanceOf(CatalogValidationOutcome.Valid.class, validOut);
        List<TypeWireDigestSummary> digests = StvnPreFlightCoordinateProjector.computeExportedTypeDigests(
            valid.document().defs(),
            () -> false
        );
        assertFalse(digests.isEmpty());
        for (TypeWireDigestSummary summary : digests) {
            assertEquals(64, summary.typeSha256Hex().length());
            assertEquals(36, summary.typeUuidV8().length());
        }
    }

    private static Path resolvePluginRoot() {
        Path cwd = Paths.get(System.getProperty("user.dir", ".")).toAbsolutePath().normalize();
        if (Files.exists(cwd.resolve("src/main/resources/META-INF/plugin.xml"))) {
            return cwd;
        }
        return cwd.resolve("ij_stvnadore_plugin");
    }
}
