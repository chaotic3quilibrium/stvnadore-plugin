package org.stvnadore.plugin.repository;

import org.jspecify.annotations.NullMarked;
import org.stvnadore.core.StvnSchemaFlattener;
import org.stvnadore.plugin.settings.ProfileEnvironmentTier;

import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Pure-Java Tier 1 per-file concurrent submission lock and {@code LOCAL_SANDBOX} fast-path
 * eligibility evaluator ({@code US-PUB-12}).
 * <p>
 * Maintains zero IntelliJ Platform SDK imports so concurrency lock/unlock invariants and
 * environment-tiered fast-path predicates execute directly inside the stripped headless
 * {@code :unitTest} runtime.
 *
 * @since 2.1.0
 */
@NullMarked
public final class StvnInFlightPublishGuard {

    private final Set<String> activeNormalizedPaths = ConcurrentHashMap.newKeySet();

    /**
     * Constructs an empty {@link StvnInFlightPublishGuard}.
     */
    public StvnInFlightPublishGuard() {
    }

    /**
     * Idempotent {@link AutoCloseable} lease releasing a per-file publication or sandbox rebind lock.
     *
     * @since 2.1.0
     */
    public final class Lease implements AutoCloseable {
        private final String normalizedKey;
        private final AtomicBoolean released = new AtomicBoolean(false);

        private Lease(String normalizedKey) {
            this.normalizedKey = normalizedKey;
        }

        /**
         * Returns the POSIX-normalized file path guarded by this lease.
         *
         * @return normalized file path key
         */
        public String normalizedKey() {
            return normalizedKey;
        }

        /**
         * Releases this file lease at most once.
         */
        @Override
        public void close() {
            if (released.compareAndSet(false, true)) {
                activeNormalizedPaths.remove(normalizedKey);
            }
        }
    }

    /**
     * Normalizes a raw POSIX or Windows file path to a canonical per-file lock key.
     *
     * @param rawFilePath raw virtual file path
     * @return POSIX-normalized path key
     */
    public static String normalizeFileKey(String rawFilePath) {
        Objects.requireNonNull(rawFilePath, "rawFilePath must not be null");
        return StvnSchemaFlattener.normalizePath(rawFilePath.trim());
    }

    /**
     * Attempts to acquire an exclusive in-flight network submission lease for {@code rawFilePath}.
     *
     * @param rawFilePath target schema file path
     * @return acquired {@link Lease}, or {@link Optional#empty()} when another request is already running
     */
    public Optional<Lease> tryAcquire(String rawFilePath) {
        String key = normalizeFileKey(rawFilePath);
        if (key.isEmpty()) {
            return Optional.empty();
        }
        if (activeNormalizedPaths.add(key)) {
            return Optional.of(new Lease(key));
        }
        return Optional.empty();
    }

    /**
     * Returns {@code true} when a publication or sandbox rebind task is currently active for {@code rawFilePath}.
     *
     * @param rawFilePath target schema file path
     * @return {@code true} when locked
     */
    public boolean isInFlight(String rawFilePath) {
        return activeNormalizedPaths.contains(normalizeFileKey(rawFilePath));
    }

    /**
     * Returns the current number of active in-flight schema locks.
     *
     * @return active lock count
     */
    public int activeCount() {
        return activeNormalizedPaths.size();
    }

    /**
     * Clears all active locks (used during project disposal or test teardown).
     */
    public void clearAll() {
        activeNormalizedPaths.clear();
    }

    /**
     * Evaluates {@code D4-A} / {@code US-PUB-12} AC 2 eligibility for silent background
     * {@code LOCAL_SANDBOX} fast-publication.
     *
     * @param tier                       active registry profile environment tier
     * @param localFastPublishOnClean201 workspace fast-publish preference flag
     * @param nonBlockingWarningCount    count of non-blocking compiler warnings ({@code W002}, {@code W003})
     * @param hasPendingSupersedesCas    {@code true} when a recorded {@code supersedes_cas_hash} awaits review
     * @return {@code true} strictly when fast-path background publication is eligible
     */
    public static boolean isEligibleForLocalSandboxFastPath(
        ProfileEnvironmentTier tier,
        boolean localFastPublishOnClean201,
        int nonBlockingWarningCount,
        boolean hasPendingSupersedesCas
    ) {
        Objects.requireNonNull(tier, "tier must not be null");
        return tier == ProfileEnvironmentTier.LOCAL_SANDBOX
            && localFastPublishOnClean201
            && nonBlockingWarningCount == 0
            && !hasPendingSupersedesCas;
    }
}
