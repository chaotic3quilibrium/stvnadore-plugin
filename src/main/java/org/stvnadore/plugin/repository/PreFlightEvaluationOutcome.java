package org.stvnadore.plugin.repository;

import com.intellij.openapi.vfs.VirtualFile;
import org.jspecify.annotations.NullMarked;

import java.util.List;
import java.util.Objects;

/**
 * Tier 1 sealed VOP outcome of local client-side Gate 1 and Gate 2 schema pre-flight evaluation.
 *
 * @since 2.1.0
 */
@NullMarked
public sealed interface PreFlightEvaluationOutcome permits
    PreFlightEvaluationOutcome.Ready,
    PreFlightEvaluationOutcome.Rejected {

    /**
     * Schema passed local Gate 1 and Gate 2 catalog validation and is ready for publication workflow handoff.
     *
     * @param artifact immutable validated publication artifact
     * @since 2.1.0
     */
    record Ready(PreparedSchemaArtifact artifact) implements PreFlightEvaluationOutcome {
        /**
         * Validates non-null artifact payload.
         *
         * @param artifact prepared schema artifact
         */
        public Ready {
            Objects.requireNonNull(artifact, "artifact must not be null");
        }
    }

    /**
     * Schema failed local Gate 1 or Gate 2 catalog validation; all network I/O is blocked and
     * diagnostics are projected to UTF-16 editor offsets.
     *
     * @param entryFile originating entry-point {@link VirtualFile}
     * @param errors    non-empty list of UTF-16-projected blocking error diagnostics
     * @param warnings  UTF-16-projected non-blocking warning diagnostics
     * @since 2.1.0
     */
    record Rejected(
        VirtualFile entryFile,
        List<ProjectedDiagnostic> errors,
        List<ProjectedDiagnostic> warnings
    ) implements PreFlightEvaluationOutcome {
        /**
         * Defensively freezes diagnostic lists.
         *
         * @param entryFile originating entry-point virtual file
         * @param errors    projected error diagnostics
         * @param warnings  projected warning diagnostics
         */
        public Rejected {
            Objects.requireNonNull(entryFile, "entryFile must not be null");
            errors = List.copyOf(Objects.requireNonNull(errors, "errors must not be null"));
            warnings = List.copyOf(Objects.requireNonNull(warnings, "warnings must not be null"));
        }
    }
}
