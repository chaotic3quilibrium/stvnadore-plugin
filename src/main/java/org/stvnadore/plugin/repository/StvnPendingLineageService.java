package org.stvnadore.plugin.repository;

import com.intellij.openapi.project.Project;
import org.jspecify.annotations.NullMarked;
import org.stvnadore.core.StvnSchemaFlattener;

import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Project-scoped Tier 1 in-memory lineage handoff service recording pending
 * {@code supersedes_cas_hash} predecessor digests minted by Nominal Epoch Evolution
 * ({@code US-PUB-13} AC 4) for automatic pre-population in {@code StvnPrePublishReviewDialog}
 * ({@code US-PUB-12}).
 *
 * @since 2.1.0
 */
@NullMarked
public final class StvnPendingLineageService {

    private final Map<String, String> pendingSupersedesByNormalizedPath = new ConcurrentHashMap<>();

    /**
     * Constructs an empty {@link StvnPendingLineageService}.
     */
    public StvnPendingLineageService() {
    }

    /**
     * Resolves the {@link StvnPendingLineageService} instance registered on {@code project}.
     *
     * @param project active IntelliJ project
     * @return project-scoped pending lineage service
     */
    public static StvnPendingLineageService getInstance(Project project) {
        return project.getService(StvnPendingLineageService.class);
    }

    /**
     * Records a lowercase 64-hex {@code supersedes_cas_hash} predecessor for {@code rawFilePath}.
     *
     * @param rawFilePath       target evolved schema file path
     * @param supersedesCasHash predecessor 64-hex Document CAS Hash
     */
    public void recordPendingSupersedesCas(String rawFilePath, String supersedesCasHash) {
        Objects.requireNonNull(rawFilePath, "rawFilePath must not be null");
        Objects.requireNonNull(supersedesCasHash, "supersedesCasHash must not be null");
        String key = StvnSchemaFlattener.normalizePath(rawFilePath.trim());
        String normalizedHash = supersedesCasHash.trim().toLowerCase(Locale.ROOT);
        if (!key.isEmpty() && !normalizedHash.isEmpty()) {
            pendingSupersedesByNormalizedPath.put(key, normalizedHash);
        }
    }

    /**
     * Returns the pending {@code supersedes_cas_hash} recorded for {@code rawFilePath} without removing it.
     *
     * @param rawFilePath target schema file path
     * @return optional pending 64-hex predecessor CAS hash
     */
    public Optional<String> peekPendingSupersedesCas(String rawFilePath) {
        Objects.requireNonNull(rawFilePath, "rawFilePath must not be null");
        String key = StvnSchemaFlattener.normalizePath(rawFilePath.trim());
        return Optional.ofNullable(pendingSupersedesByNormalizedPath.get(key));
    }

    /**
     * Returns {@code true} when {@code rawFilePath} has a recorded pending {@code supersedes_cas_hash}.
     *
     * @param rawFilePath target schema file path
     * @return {@code true} if a pending predecessor hash exists
     */
    public boolean hasPendingSupersedesCas(String rawFilePath) {
        Objects.requireNonNull(rawFilePath, "rawFilePath must not be null");
        String key = StvnSchemaFlattener.normalizePath(rawFilePath.trim());
        return pendingSupersedesByNormalizedPath.containsKey(key);
    }

    /**
     * Removes and returns any pending {@code supersedes_cas_hash} recorded for {@code rawFilePath}.
     *
     * @param rawFilePath target schema file path
     * @return removed predecessor hash, if present
     */
    public Optional<String> clearPendingSupersedesCas(String rawFilePath) {
        Objects.requireNonNull(rawFilePath, "rawFilePath must not be null");
        String key = StvnSchemaFlattener.normalizePath(rawFilePath.trim());
        return Optional.ofNullable(pendingSupersedesByNormalizedPath.remove(key));
    }

    /**
     * Synchronizes pending lineage state during {@code UndoManager} {@code undo()} / {@code redo()} transitions.
     *
     * @param rawFilePath target schema file path
     * @param value       predecessor hash to record, or empty to clear
     */
    public void restoreOrClearPendingSupersedesCas(String rawFilePath, Optional<String> value) {
        Objects.requireNonNull(rawFilePath, "rawFilePath must not be null");
        Objects.requireNonNull(value, "value must not be null");
        if (value.isPresent()) {
            recordPendingSupersedesCas(rawFilePath, value.get());
        } else {
            clearPendingSupersedesCas(rawFilePath);
        }
    }

    /**
     * Clears all recorded pending lineage entries.
     */
    public void clearAll() {
        pendingSupersedesByNormalizedPath.clear();
    }
}
