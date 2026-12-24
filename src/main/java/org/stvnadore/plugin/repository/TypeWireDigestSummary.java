package org.stvnadore.plugin.repository;

import org.jspecify.annotations.NullMarked;
import org.stvnadore.core.stdlib.StvnRepoApi.SymbolRootKind;

import java.util.Objects;

/**
 * Immutable Tier 1 wire-identity digest summary for an exported nominal {@code :Type} in a
 * validated publication schema, prepared for Phase 5B Pre-Publish Review ({@code US-PUB-12}).
 *
 * @param fqni          canonical Fully Qualified Nominal Identifier of the exported type
 * @param rootKind      bijective {@link SymbolRootKind} root schema constructor classification
 * @param typeSha256Hex Strategy {@code 0x07} 64-character lowercase hexadecimal SHA-256 wire digest
 * @param typeUuidV8    Strategy {@code 0x06} 36-character lowercase RFC 9562 UUIDv8 wire digest
 * @since 2.1.0
 */
@NullMarked
public record TypeWireDigestSummary(
    String fqni,
    SymbolRootKind rootKind,
    String typeSha256Hex,
    String typeUuidV8
) {
    /**
     * Validates non-null wire digest components.
     *
     * @param fqni          canonical nominal type FQNI
     * @param rootKind      root schema constructor kind
     * @param typeSha256Hex 64-character lowercase SHA-256 hex digest
     * @param typeUuidV8    36-character lowercase UUIDv8 string
     */
    public TypeWireDigestSummary {
        Objects.requireNonNull(fqni, "fqni must not be null");
        Objects.requireNonNull(rootKind, "rootKind must not be null");
        Objects.requireNonNull(typeSha256Hex, "typeSha256Hex must not be null");
        Objects.requireNonNull(typeUuidV8, "typeUuidV8 must not be null");
    }
}
