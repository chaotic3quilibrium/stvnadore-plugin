package org.stvnadore.plugin.repository;

import com.intellij.openapi.vfs.VirtualFile;
import org.jspecify.annotations.NullMarked;
import org.stvnadore.core.StvnDiagnostic;

import java.util.Objects;
import java.util.Optional;

/**
 * Immutable Tier 1 record pairing a compiler or catalog {@link StvnDiagnostic} (originally emitted
 * in {@code 0}-based Unicode Scalar Value coordinates) with its target workspace {@link VirtualFile}
 * and projected {@code 0}-based UTF-16 {@code Document} span and {@code 1}-based editor line/column.
 *
 * @param diagnostic        originating Pure-IR compiler or catalog diagnostic
 * @param targetFile        resolved workspace {@link VirtualFile} (entry point or included {@code .stvn_di} module)
 * @param displayFileName   human-readable target filename for notification actions
 * @param utf16StartOffset  inclusive {@code 0}-based UTF-16 {@code Document} start offset
 * @param utf16EndOffset    exclusive {@code 0}-based UTF-16 {@code Document} end offset
 * @param editorLine1Based  {@code 1}-based editor line number
 * @param editorColumn1Based {@code 1}-based editor column number
 * @since 2.1.0
 */
@NullMarked
public record ProjectedDiagnostic(
    StvnDiagnostic diagnostic,
    Optional<VirtualFile> targetFile,
    String displayFileName,
    int utf16StartOffset,
    int utf16EndOffset,
    int editorLine1Based,
    int editorColumn1Based
) {
    /**
     * Validates non-null fields and non-negative UTF-16 / 1-based editor coordinates.
     *
     * @param diagnostic         originating diagnostic
     * @param targetFile         resolved target virtual file
     * @param displayFileName    human-readable filename
     * @param utf16StartOffset   0-based UTF-16 start offset
     * @param utf16EndOffset     0-based UTF-16 end offset
     * @param editorLine1Based   1-based editor line
     * @param editorColumn1Based 1-based editor column
     */
    public ProjectedDiagnostic {
        Objects.requireNonNull(diagnostic, "diagnostic must not be null");
        Objects.requireNonNull(targetFile, "targetFile must not be null");
        Objects.requireNonNull(displayFileName, "displayFileName must not be null");
        utf16StartOffset = Math.max(0, utf16StartOffset);
        utf16EndOffset = Math.max(utf16StartOffset, utf16EndOffset);
        editorLine1Based = Math.max(1, editorLine1Based);
        editorColumn1Based = Math.max(1, editorColumn1Based);
    }
}
