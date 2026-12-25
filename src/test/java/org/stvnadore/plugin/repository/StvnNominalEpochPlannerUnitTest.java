package org.stvnadore.plugin.repository;

import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.stvnadore.plugin.repository.StvnNominalEpochPlanner.EpochPlanOutcome;
import org.stvnadore.plugin.repository.StvnNominalEpochPlanner.NameEvolutionOutcome;
import org.stvnadore.plugin.repository.StvnNominalEpochPlanner.SupersedesValidationOutcome;
import org.stvnadore.plugin.settings.ProfileEnvironmentTier;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Fast headless JUnit 5 suite verifying {@link StvnNominalEpochPlanner} and
 * {@link StvnInFlightPublishGuard} under {@code :unitTest} ({@code 0} {@code com.intellij.*} imports).
 */
@NullMarked
final class StvnNominalEpochPlannerUnitTest {

    private static final String SAMPLE_CAS_A =
        "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String SAMPLE_CAS_B =
        "fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210";

    @Test
    @DisplayName("Nominal Epoch schema naming advances <base> -> <base>_v2, <base>_v<N> -> <base>_v<N+1>, and enforces <= 64 chars")
    void testNominalEpochSchemaNamingAndLengthBoundary() {
        assertEvolvedName("orders", "orders_v2");
        assertEvolvedName("orders_v1", "orders_v2");
        assertEvolvedName("orders_v2", "orders_v3");
        assertEvolvedName("orders_v9", "orders_v10");
        assertEvolvedName("orders_v99", "orders_v100");
        assertEvolvedName("v1", "v1_v2");
        assertEvolvedName("_v1", "_v1_v2");
        assertEvolvedName("orders_v0", "orders_v0_v2");

        // Exact 64-character boundary: 61 chars + "_v2" = 64 chars (accepted)
        String sixtyOneChars = "a".repeat(61);
        assertEvolvedName(sixtyOneChars, sixtyOneChars + "_v2");

        // 62 chars + "_v2" = 65 chars (rejected)
        String sixtyTwoChars = "a".repeat(62);
        NameEvolutionOutcome overflowUnversioned = StvnNominalEpochPlanner.evolveSchemaName(sixtyTwoChars);
        assertInstanceOf(NameEvolutionOutcome.Invalid.class, overflowUnversioned);

        // 61 chars + "_v9" = 64 chars -> 61 chars + "_v10" = 65 chars (rejected)
        String sixtyFourAtV9 = "b".repeat(61) + "_v9";
        assertEquals(64, sixtyFourAtV9.length());
        NameEvolutionOutcome overflowV9ToV10 = StvnNominalEpochPlanner.evolveSchemaName(sixtyFourAtV9);
        assertInstanceOf(NameEvolutionOutcome.Invalid.class, overflowV9ToV10);
    }

    @Test
    @DisplayName("Local :package evolution advances paths to /v2 or /v<N+1>, preserves :org/stvnadore/*, and detects collisions")
    void testPackagePathEvolutionReservedImmunityAndCollisionGuard() {
        assertEquals(":commerce/orders/v2", StvnNominalEpochPlanner.evolveLocalPackagePath(":commerce/orders"));
        assertEquals(":commerce/orders/v2", StvnNominalEpochPlanner.evolveLocalPackagePath(":commerce/orders/v1"));
        assertEquals(":commerce/orders/v3", StvnNominalEpochPlanner.evolveLocalPackagePath(":commerce/orders/v2"));
        assertEquals(":commerce/orders/v10", StvnNominalEpochPlanner.evolveLocalPackagePath(":commerce/orders/v9"));
        assertEquals(":orders/v2", StvnNominalEpochPlanner.evolveLocalPackagePath(":orders"));
        assertEquals(":v1/v2", StvnNominalEpochPlanner.evolveLocalPackagePath(":v1"));

        // Reserved system enclaves must remain strictly immutable
        assertEquals(":org/stvnadore", StvnNominalEpochPlanner.evolveLocalPackagePath(":org/stvnadore"));
        assertEquals(":org/stvnadore/prelude", StvnNominalEpochPlanner.evolveLocalPackagePath(":org/stvnadore/prelude"));
        assertEquals(
            ":org/stvnadore/prelude/meta",
            StvnNominalEpochPlanner.evolveLocalPackagePath(":org/stvnadore/prelude/meta")
        );
        assertEquals(":org/stvnadore/repo/v1", StvnNominalEpochPlanner.evolveLocalPackagePath(":org/stvnadore/repo/v1"));

        // Full plan over .stvn_d and .stvn_di
        EpochPlanOutcome plannedDefs = StvnNominalEpochPlanner.planEvolution(
            "orders",
            "commerce",
            "orders.commerce.stvn_d",
            List.of(":commerce/orders", ":commerce/payments/v1", ":org/stvnadore/prelude")
        );
        EpochPlanOutcome.Planned validPlan = assertInstanceOf(EpochPlanOutcome.Planned.class, plannedDefs);
        assertEquals("orders_v2", validPlan.newName());
        assertEquals("orders_v2.commerce.stvn_d", validPlan.targetSiblingFileName());
        assertEquals(
            Map.of(
                ":commerce/orders", ":commerce/orders/v2",
                ":commerce/payments/v1", ":commerce/payments/v2"
            ),
            validPlan.evolvedPackagesByOldPath()
        );

        EpochPlanOutcome plannedModular = StvnNominalEpochPlanner.planEvolution(
            "checkout_root_v1",
            "commerce",
            "checkout_root_v1.commerce.stvn_di",
            List.of(":commerce/checkout/v1")
        );
        EpochPlanOutcome.Planned validModular = assertInstanceOf(EpochPlanOutcome.Planned.class, plannedModular);
        assertEquals("checkout_root_v2.commerce.stvn_di", validModular.targetSiblingFileName());

        // Intra-file collision: :commerce/orders and :commerce/orders/v1 both map to :commerce/orders/v2
        EpochPlanOutcome colliding = StvnNominalEpochPlanner.planEvolution(
            "orders",
            "commerce",
            "orders.commerce.stvn_d",
            List.of(":commerce/orders", ":commerce/orders/v1")
        );
        assertInstanceOf(EpochPlanOutcome.Invalid.class, colliding);
    }

    @Test
    @DisplayName("Qualified :pkg/Type and #pkg/CONST reference rewriters update evolved local packages and ignore external/unqualified symbols")
    void testQualifiedTypeAndConstantReferenceRewriting() {
        Map<String, String> evolvedMap = Map.of(
            ":commerce/orders", ":commerce/orders/v2",
            ":commerce/discounts/v1", ":commerce/discounts/v2"
        );

        assertEquals(
            Optional.of(":commerce/orders/v2/OrderId"),
            StvnNominalEpochPlanner.rewriteQualifiedTypeReference(":commerce/orders/OrderId", evolvedMap)
        );
        assertEquals(
            Optional.of(":commerce/discounts/v2/CouponCode"),
            StvnNominalEpochPlanner.rewriteQualifiedTypeReference(":commerce/discounts/v1/CouponCode", evolvedMap)
        );
        assertEquals(
            Optional.empty(),
            StvnNominalEpochPlanner.rewriteQualifiedTypeReference(":OrderId", evolvedMap)
        );
        assertEquals(
            Optional.empty(),
            StvnNominalEpochPlanner.rewriteQualifiedTypeReference(":commerce/money/Currency", evolvedMap)
        );
        assertEquals(
            Optional.empty(),
            StvnNominalEpochPlanner.rewriteQualifiedTypeReference(":org/stvnadore/prelude/PosixId", evolvedMap)
        );

        assertEquals(
            Optional.of("#commerce/orders/v2/MAX_ITEMS"),
            StvnNominalEpochPlanner.rewriteQualifiedConstantReference("#commerce/orders/MAX_ITEMS", evolvedMap)
        );
        assertEquals(
            Optional.of("#commerce/discounts/v2/DEFAULT_RATE"),
            StvnNominalEpochPlanner.rewriteQualifiedConstantReference("#commerce/discounts/v1/DEFAULT_RATE", evolvedMap)
        );
        assertEquals(
            Optional.empty(),
            StvnNominalEpochPlanner.rewriteQualifiedConstantReference("#MAX_ITEMS", evolvedMap)
        );
        assertEquals(
            Optional.empty(),
            StvnNominalEpochPlanner.rewriteQualifiedConstantReference("#commerce/money/ZERO_CENTS", evolvedMap)
        );
    }

    @Test
    @DisplayName("Supersedes CAS Hash validator normalizes uppercase hex, extracts dropdown items, and rejects malformed or self-referential hashes")
    void testSupersedesCasHashValidationAndNormalization() {
        // 1. Empty input -> Valid(Optional.empty())
        SupersedesValidationOutcome emptyOut =
            StvnNominalEpochPlanner.validateSupersedesCasHash("   ", SAMPLE_CAS_B);
        assertEquals(
            Optional.empty(),
            assertInstanceOf(SupersedesValidationOutcome.Valid.class, emptyOut).supersedesCasHash()
        );

        // 2. Uppercase 64-hex input -> normalized lowercase 64-hex
        SupersedesValidationOutcome upperOut =
            StvnNominalEpochPlanner.validateSupersedesCasHash(SAMPLE_CAS_A.toUpperCase(), SAMPLE_CAS_B);
        assertEquals(
            Optional.of(SAMPLE_CAS_A),
            assertInstanceOf(SupersedesValidationOutcome.Valid.class, upperOut).supersedesCasHash()
        );

        // 3. Formatted dropdown item selected from same-#domain catalog query
        String formattedCandidate =
            StvnNominalEpochPlanner.formatSupersedesCandidateItem("orders.commerce.stvn_d", SAMPLE_CAS_A.toUpperCase());
        assertEquals(SAMPLE_CAS_A + " \u2014 orders.commerce.stvn_d", formattedCandidate);
        SupersedesValidationOutcome dropdownOut =
            StvnNominalEpochPlanner.validateSupersedesCasHash(formattedCandidate, SAMPLE_CAS_B);
        assertEquals(
            Optional.of(SAMPLE_CAS_A),
            assertInstanceOf(SupersedesValidationOutcome.Valid.class, dropdownOut).supersedesCasHash()
        );

        // 4. Self-referential hash (raw uppercase or formatted dropdown item) -> Invalid
        assertInstanceOf(
            SupersedesValidationOutcome.Invalid.class,
            StvnNominalEpochPlanner.validateSupersedesCasHash(SAMPLE_CAS_B.toUpperCase(), SAMPLE_CAS_B)
        );
        String selfDropdown = StvnNominalEpochPlanner.formatSupersedesCandidateItem("orders.commerce.stvn_d", SAMPLE_CAS_B);
        assertInstanceOf(
            SupersedesValidationOutcome.Invalid.class,
            StvnNominalEpochPlanner.validateSupersedesCasHash(selfDropdown, SAMPLE_CAS_B)
        );

        // 5. Malformed inputs (short, 65 chars, non-hex) -> Invalid
        assertInstanceOf(
            SupersedesValidationOutcome.Invalid.class,
            StvnNominalEpochPlanner.validateSupersedesCasHash("0123456789abcdef", SAMPLE_CAS_B)
        );
        assertInstanceOf(
            SupersedesValidationOutcome.Invalid.class,
            StvnNominalEpochPlanner.validateSupersedesCasHash(SAMPLE_CAS_A + "0", SAMPLE_CAS_B)
        );
        assertInstanceOf(
            SupersedesValidationOutcome.Invalid.class,
            StvnNominalEpochPlanner.validateSupersedesCasHash("g".repeat(64), SAMPLE_CAS_B)
        );
    }

    @Test
    @DisplayName("StvnInFlightPublishGuard enforces per-file locks across Windows/POSIX paths and evaluates all 16 fast-path combinations")
    void testInFlightPublishGuardAndFastPathEligibilityMatrix() {
        StvnInFlightPublishGuard guard = new StvnInFlightPublishGuard();
        String winPath = "C:\\Projects\\schemas\\orders.commerce.stvn_d";
        String posixPath = "C:/Projects/schemas/orders.commerce.stvn_d";
        String siblingPath = "C:/Projects/schemas/payments.commerce.stvn_d";

        Optional<StvnInFlightPublishGuard.Lease> firstLease = guard.tryAcquire(winPath);
        assertTrue(firstLease.isPresent());
        assertTrue(guard.isInFlight(posixPath));
        assertEquals(1, guard.activeCount());

        // Duplicate concurrent click on same file (even with POSIX slashes) must be blocked
        assertTrue(guard.tryAcquire(posixPath).isEmpty());

        // Different file in workspace remains unblocked
        Optional<StvnInFlightPublishGuard.Lease> secondLease = guard.tryAcquire(siblingPath);
        assertTrue(secondLease.isPresent());
        assertEquals(2, guard.activeCount());

        // Idempotent close inside finally releases strictly the closed file
        firstLease.get().close();
        firstLease.get().close();
        assertFalse(guard.isInFlight(winPath));
        assertTrue(guard.isInFlight(siblingPath));
        assertEquals(1, guard.activeCount());

        secondLease.get().close();
        assertEquals(0, guard.activeCount());

        // Verify all 24 combinations across 3 tiers x 2 fastPublish x 2 warnings x 2 pendingSupersedes
        for (ProfileEnvironmentTier tier : ProfileEnvironmentTier.values()) {
            for (boolean fastFlag : List.of(false, true)) {
                for (int warnings : List.of(0, 1)) {
                    for (boolean hasPendingSupersedes : List.of(false, true)) {
                        boolean expected = (tier == ProfileEnvironmentTier.LOCAL_SANDBOX)
                            && fastFlag
                            && (warnings == 0)
                            && !hasPendingSupersedes;
                        assertEquals(
                            expected,
                            StvnInFlightPublishGuard.isEligibleForLocalSandboxFastPath(
                                tier,
                                fastFlag,
                                warnings,
                                hasPendingSupersedes
                            )
                        );
                    }
                }
            }
        }
    }

    private static void assertEvolvedName(String input, String expected) {
        NameEvolutionOutcome out = StvnNominalEpochPlanner.evolveSchemaName(input);
        NameEvolutionOutcome.Evolved evolved = assertInstanceOf(NameEvolutionOutcome.Evolved.class, out);
        assertEquals(expected, evolved.evolvedName());
    }
}
