package org.stvnadore.plugin.repository;

import com.intellij.openapi.vfs.VirtualFile;
import org.jspecify.annotations.NullMarked;

import java.util.List;
import java.util.Objects;

/**
 * Immutable Tier 1 artifact produced when an STVN {@code .stvn_d} or {@code .stvn_di} schema passes
 * local Gate 1 and Gate 2 pre-flight validation.
 * <p>
 * Serves as the clean handover payload between {@code StvnSchemaPreFlightService} ({@code US-PUB-11})
 * and {@code StvnPublishWorkflowCoordinator} (Phase 5A dry-run pre-check and Phase 5B Pre-Publish
 * Review Dialog, {@code 409} {@code DiffManager}, and Nominal Epoch Evolution).
 *
 * @param sourceFile          originating workspace {@code .stvn_d} or {@code .stvn_di} {@link VirtualFile}
 * @param modularInput        {@code true} when {@code sourceFile} is a modular {@code .stvn_di} unit projected into hermetic {@code .stvn_d}
 * @param submittedSchemaName normalized entry-point schema name submitted to the validator
 * @param canonicalSchemaName canonical two-stem catalog filename ({@code <name>.<domain>.stvn_d})
 * @param domain              validated non-reserved POSIX {@code #domain}
 * @param publishableSource   UTF-8 {@code .stvn_d} text transmitted over {@code application/stvn; charset=utf-8}
 * @param canonicalFlattened  zero-padded single-line Document CAS preimage
 * @param casHash             64-character lowercase hexadecimal SHA-256 Document CAS Hash
 * @param exportedTypes       deterministically sorted Strategy {@code 0x06}/{@code 0x07} wire digests for exported types
 * @param nonBlockingWarnings projected non-blocking warnings ({@code W002}, {@code W003})
 * @since 2.1.0
 */
@NullMarked
public record PreparedSchemaArtifact(
    VirtualFile sourceFile,
    boolean modularInput,
    String submittedSchemaName,
    String canonicalSchemaName,
    String domain,
    String publishableSource,
    String canonicalFlattened,
    String casHash,
    List<TypeWireDigestSummary> exportedTypes,
    List<ProjectedDiagnostic> nonBlockingWarnings
) {
    /**
     * Defensively copies collection fields and verifies non-null artifact components.
     *
     * @param sourceFile          originating virtual file
     * @param modularInput        whether input was modular {@code .stvn_di}
     * @param submittedSchemaName submitted schema filename
     * @param canonicalSchemaName canonical catalog filename
     * @param domain              validated POSIX domain
     * @param publishableSource   publishable {@code .stvn_d} source text
     * @param canonicalFlattened  canonical flattened CAS preimage
     * @param casHash             64-hex Document CAS Hash
     * @param exportedTypes       exported nominal type wire digests
     * @param nonBlockingWarnings non-blocking warnings
     */
    public PreparedSchemaArtifact {
        Objects.requireNonNull(sourceFile, "sourceFile must not be null");
        Objects.requireNonNull(submittedSchemaName, "submittedSchemaName must not be null");
        Objects.requireNonNull(canonicalSchemaName, "canonicalSchemaName must not be null");
        Objects.requireNonNull(domain, "domain must not be null");
        Objects.requireNonNull(publishableSource, "publishableSource must not be null");
        Objects.requireNonNull(canonicalFlattened, "canonicalFlattened must not be null");
        Objects.requireNonNull(casHash, "casHash must not be null");
        exportedTypes = List.copyOf(Objects.requireNonNull(exportedTypes, "exportedTypes must not be null"));
        nonBlockingWarnings = List.copyOf(
            Objects.requireNonNull(nonBlockingWarnings, "nonBlockingWarnings must not be null")
        );
    }
}
