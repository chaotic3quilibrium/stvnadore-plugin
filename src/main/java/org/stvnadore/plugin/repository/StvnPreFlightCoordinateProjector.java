package org.stvnadore.plugin.repository;

import org.jspecify.annotations.NullMarked;
import org.stvnadore.core.StvnDiagnostic;
import org.stvnadore.core.StvnSchemaFlattener;
import org.stvnadore.core.StvnSourceOffsets;
import org.stvnadore.core.binary.StvnSchemaHasher;
import org.stvnadore.core.ir.StvnDefsCatalog;
import org.stvnadore.core.ir.StvnSchema;
import org.stvnadore.core.stdlib.StvnRepoApi;
import org.stvnadore.core.stdlib.StvnRepoApi.SymbolRootKind;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.BooleanSupplier;

/**
 * Pure-Java Tier 1 coordinate projector and wire-digest calculator for Gate 1 and Gate 2
 * schema publication pre-flight.
 * <p>
 * Maintains zero IntelliJ Platform SDK imports so {@code 0}-based Unicode Scalar Value (USV) to
 * {@code 0}-based UTF-16 {@code Document} offset projection across astral Unicode buffers and
 * Strategy {@code 0x06}/{@code 0x07} {@link StvnSchemaHasher} digest summaries execute directly
 * inside the stripped headless {@code :unitTest} runtime.
 *
 * @since 2.1.0
 */
@NullMarked
public final class StvnPreFlightCoordinateProjector {

    /**
     * Pure-Java UTF-16 projected coordinate tuple for a single {@link StvnDiagnostic}.
     *
     * @param resolvedSourceKey  normalized workspace key matched from {@link StvnDiagnostic#sourcePath()}
     * @param displayFileName    simple filename extracted from {@code resolvedSourceKey}
     * @param utf16StartOffset   inclusive {@code 0}-based UTF-16 start offset
     * @param utf16EndOffset     exclusive {@code 0}-based UTF-16 end offset
     * @param editorLine1Based   {@code 1}-based editor line number
     * @param editorColumn1Based {@code 1}-based editor column number
     * @since 2.1.0
     */
    public record Utf16ProjectedCoordinates(
        String resolvedSourceKey,
        String displayFileName,
        int utf16StartOffset,
        int utf16EndOffset,
        int editorLine1Based,
        int editorColumn1Based
    ) {
    }

    private StvnPreFlightCoordinateProjector() {
    }

    /**
     * Projects a single {@link StvnDiagnostic} against {@code workspaceSources} (keyed by
     * POSIX-normalized path), resolving cross-file {@code :include} provenance via
     * {@link StvnDiagnostic#sourcePath()} before mapping {@code 0}-based USV offsets to
     * {@code 0}-based UTF-16 offsets through {@link StvnSourceOffsets}.
     *
     * @param diagnostic          compiler or Gate 1/2 catalog diagnostic
     * @param workspaceSources    POSIX-normalized workspace path to UTF-8 text map
     * @param entryNormalizedPath POSIX-normalized entry-point schema path
     * @return projected UTF-16 coordinates and resolved source path key
     */
    public static Utf16ProjectedCoordinates projectDiagnosticInWorkspace(
        StvnDiagnostic diagnostic,
        Map<String, String> workspaceSources,
        String entryNormalizedPath
    ) {
        String targetKey = resolveWorkspaceSourceKey(diagnostic, workspaceSources, entryNormalizedPath);
        String targetText = workspaceSources.getOrDefault(targetKey, "");
        return projectAgainstText(diagnostic, targetKey, targetText);
    }

    /**
     * Projects a single {@link StvnDiagnostic} directly against {@code targetSourceText} using
     * {@link StvnSourceOffsets}.
     *
     * @param diagnostic        compiler or Gate 1/2 catalog diagnostic
     * @param resolvedSourceKey normalized path of the target file
     * @param targetSourceText  UTF-16 text of the target file
     * @return projected UTF-16 coordinates
     */
    public static Utf16ProjectedCoordinates projectAgainstText(
        StvnDiagnostic diagnostic,
        String resolvedSourceKey,
        String targetSourceText
    ) {
        String displayName = extractSimpleFileName(resolvedSourceKey);
        StvnSourceOffsets offsets = StvnSourceOffsets.fromSource(targetSourceText);

        Optional<StvnSourceOffsets.Utf16Span> spanOpt = offsets.diagnosticToUtf16Span(diagnostic);
        if (spanOpt.isPresent()) {
            StvnSourceOffsets.Utf16Span span = spanOpt.get();
            int clampedStartUsv = Math.max(0, Math.min(diagnostic.startOffset(), offsets.codePointLength()));
            StvnSourceOffsets.LineColumn lc = offsets.lineAndColumnAtCodePoint(clampedStartUsv);
            return new Utf16ProjectedCoordinates(
                resolvedSourceKey,
                displayName,
                span.startOffset(),
                span.endOffset(),
                lc.line(),
                lc.column() + 1
            );
        }

        int fallbackLine = Math.max(1, diagnostic.line());
        int fallbackCol = Math.max(1, diagnostic.column() + 1);
        return new Utf16ProjectedCoordinates(
            resolvedSourceKey,
            displayName,
            0,
            0,
            fallbackLine,
            fallbackCol
        );
    }

    /**
     * Resolves which normalized key in {@code workspaceSources} owns {@code diagnostic}.
     *
     * @param diagnostic          diagnostic carrying optional {@code sourcePath()}
     * @param workspaceSources    POSIX-normalized workspace map
     * @param entryNormalizedPath fallback entry-point path
     * @return matched normalized key in {@code workspaceSources} (or {@code entryNormalizedPath})
     */
    public static String resolveWorkspaceSourceKey(
        StvnDiagnostic diagnostic,
        Map<String, String> workspaceSources,
        String entryNormalizedPath
    ) {
        if (diagnostic.sourcePath().isEmpty()) {
            return entryNormalizedPath;
        }
        String rawDiagPath = StvnSchemaFlattener.normalizePath(diagnostic.sourcePath().get());
        if (workspaceSources.containsKey(rawDiagPath)) {
            return rawDiagPath;
        }
        String stripped = rawDiagPath.replaceFirst("^/+", "");
        if (!stripped.isEmpty()) {
            for (String candidateKey : workspaceSources.keySet()) {
                if (candidateKey.equals(stripped) || candidateKey.endsWith("/" + stripped)) {
                    return candidateKey;
                }
            }
        }
        String baseName = extractSimpleFileName(rawDiagPath);
        for (String candidateKey : workspaceSources.keySet()) {
            if (extractSimpleFileName(candidateKey).equals(baseName)) {
                return candidateKey;
            }
        }
        return entryNormalizedPath;
    }

    /**
     * Computes deterministically sorted Strategy {@code 0x07} SHA-256 and Strategy {@code 0x06}
     * UUIDv8 wire digests for every non-system nominal type in {@code catalog.nominalTypes()}.
     *
     * @param catalog           validated pure-IR definitions catalog
     * @param cancellationCheck cooperative cancellation check invoked between types
     * @return immutable sorted list of {@link TypeWireDigestSummary} records
     */
    public static List<TypeWireDigestSummary> computeExportedTypeDigests(
        StvnDefsCatalog catalog,
        BooleanSupplier cancellationCheck
    ) {
        HexFormat hexFormat = HexFormat.of();
        Map<String, StvnSchema> nominalTypes = catalog.nominalTypes();
        List<TypeWireDigestSummary> summaries = new ArrayList<>(nominalTypes.size());
        for (Map.Entry<String, StvnSchema> entry : nominalTypes.entrySet()) {
            if (cancellationCheck.getAsBoolean()) {
                break;
            }
            String fqni = entry.getKey();
            if (StvnRepoApi.isBundledSystemSymbolFqni(fqni)) {
                continue;
            }
            StvnSchema schema = entry.getValue();
            String sha256Hex = hexFormat.formatHex(StvnSchemaHasher.computeSha256(schema));
            String uuidV8 = StvnSchemaHasher.hashSchema(schema).toString().toLowerCase(Locale.ROOT);
            summaries.add(new TypeWireDigestSummary(
                fqni,
                SymbolRootKind.fromSchema(schema),
                sha256Hex,
                uuidV8
            ));
        }
        summaries.sort(Comparator.comparing(TypeWireDigestSummary::fqni));
        return List.copyOf(summaries);
    }

    /**
     * Extracts the simple basename from a POSIX or Windows file path.
     *
     * @param pathOrName raw or normalized file path
     * @return simple filename
     */
    public static String extractSimpleFileName(String pathOrName) {
        String norm = pathOrName.replace('\\', '/');
        int slash = norm.lastIndexOf('/');
        return slash >= 0 ? norm.substring(slash + 1) : norm;
    }
}
