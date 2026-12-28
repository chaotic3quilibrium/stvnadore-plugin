package org.stvnadore.plugin.repository;

import org.jspecify.annotations.NullMarked;
import org.stvnadore.core.StvnVocabulary;
import org.stvnadore.plugin.psi.StvnNamespaceRules;

import java.math.BigInteger;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure-Java Tier 1 planner and validator for Nominal Epoch Evolution ({@code US-PUB-13} AC 4)
 * and {@code Supersedes CAS Hash} lineage selection ({@code US-PUB-12}).
 * <p>
 * Maintains zero IntelliJ Platform SDK imports, zero {@code null} literals or {@code null}
 * comparisons, and zero raw STVN vocabulary string literals so all identifier, package-path,
 * qualified-reference, and lineage rules execute inside the stripped headless {@code :unitTest} gate.
 *
 * @since 2.1.0
 */
@NullMarked
public final class StvnNominalEpochPlanner {

    /** Maximum character length of an STVN POSIX identifier ({@code 64}). */
    public static final int MAX_POSIX_IDENTIFIER_LENGTH = 64;

    private static final Pattern POSIX_ID_64_PATTERN = Pattern.compile("^[a-zA-Z0-9_-]{1,64}$");
    private static final Pattern EPOCH_NAME_SUFFIX_PATTERN = Pattern.compile("^(.+)_v([1-9][0-9]*)$");
    private static final Pattern PACKAGE_EPOCH_SUFFIX_PATTERN = Pattern.compile("^(.+)/v([1-9][0-9]*)$");
    private static final Pattern LOWERCASE_SHA256_HEX_PATTERN = Pattern.compile("^[0-9a-f]{64}$");
    private static final Pattern CANDIDATE_HASH_FIRST_PATTERN =
        Pattern.compile("^([0-9a-f]{64})\\s+(?:\\u2014|-)\\s+([a-zA-Z0-9_.-]+)$");
    private static final Pattern CANDIDATE_NAME_FIRST_PATTERN =
        Pattern.compile("^([a-zA-Z0-9_.-]+)\\s+(?:\\(([0-9a-f]{64})\\)|(?:\\u2014|-)\\s+([0-9a-f]{64}))$");

    private StvnNominalEpochPlanner() {
    }

    /**
     * Sealed outcome for advancing a single {@code :meta #name} identifier to its next Nominal Epoch.
     *
     * @since 2.1.0
     */
    public sealed interface NameEvolutionOutcome
        permits NameEvolutionOutcome.Evolved, NameEvolutionOutcome.Invalid {

        /**
         * Valid evolved {@code :meta #name} identifier ({@code <= 64} characters).
         *
         * @param evolvedName next nominal epoch identifier ({@code <base>_v<N+1>})
         * @since 2.1.0
         */
        record Evolved(String evolvedName) implements NameEvolutionOutcome {
        }

        /**
         * Rejected identifier evolution (malformed input or {@code > 64}-character overflow).
         *
         * @param message Simplified Technical English validation failure message
         * @since 2.1.0
         */
        record Invalid(String message) implements NameEvolutionOutcome {
        }
    }

    /**
     * Sealed outcome for planning a complete Nominal Epoch sibling file and local package evolution.
     *
     * @since 2.1.0
     */
    public sealed interface EpochPlanOutcome
        permits EpochPlanOutcome.Planned, EpochPlanOutcome.Invalid {

        /**
         * Validated Nominal Epoch plan ready for PSI span transformation and atomic VFS creation.
         *
         * @param oldName                  current {@code :meta #name} value
         * @param newName                  evolved {@code :meta #name} value ({@code <base>_v<N+1>})
         * @param domain                   preserved {@code :meta #domain} value
         * @param extension                preserved file extension ({@code .stvn_d} or {@code .stvn_di})
         * @param targetSiblingFileName    minted sibling filename ({@code <newName>.<domain><extension>})
         * @param evolvedPackagesByOldPath unmodifiable ordered map from local {@code :package} path to evolved path
         * @since 2.1.0
         */
        record Planned(
            String oldName,
            String newName,
            String domain,
            String extension,
            String targetSiblingFileName,
            Map<String, String> evolvedPackagesByOldPath
        ) implements EpochPlanOutcome {
            /**
             * Defensively copies {@code evolvedPackagesByOldPath} while preserving declaration order.
             *
             * @param oldName                  original schema name
             * @param newName                  evolved schema name
             * @param domain                   schema domain
             * @param extension                file extension
             * @param targetSiblingFileName    target sibling filename
             * @param evolvedPackagesByOldPath local package evolution map
             */
            public Planned {
                Objects.requireNonNull(oldName, "oldName must not be null");
                Objects.requireNonNull(newName, "newName must not be null");
                Objects.requireNonNull(domain, "domain must not be null");
                Objects.requireNonNull(extension, "extension must not be null");
                Objects.requireNonNull(targetSiblingFileName, "targetSiblingFileName must not be null");
                evolvedPackagesByOldPath = Collections.unmodifiableMap(
                    new LinkedHashMap<>(Objects.requireNonNull(
                        evolvedPackagesByOldPath,
                        "evolvedPackagesByOldPath must not be null"
                    ))
                );
            }
        }

        /**
         * Rejected Nominal Epoch plan before any VFS or PSI write occurs.
         *
         * @param message Simplified Technical English remediation message
         * @since 2.1.0
         */
        record Invalid(String message) implements EpochPlanOutcome {
        }
    }

    /**
     * Sealed validation outcome for the optional {@code Supersedes CAS Hash} input field.
     *
     * @since 2.1.0
     */
    public sealed interface SupersedesValidationOutcome
        permits SupersedesValidationOutcome.Valid, SupersedesValidationOutcome.Invalid {

        /**
         * Validated optional predecessor Document CAS Hash (empty or normalized 64-lowercase-hex).
         *
         * @param supersedesCasHash normalized 64-lowercase-hex predecessor CAS hash, or empty
         * @since 2.1.0
         */
        record Valid(Optional<String> supersedesCasHash) implements SupersedesValidationOutcome {
        }

        /**
         * Malformed or self-referential {@code Supersedes CAS Hash} input.
         *
         * @param errorMessage Simplified Technical English validation message for {@code DialogWrapper.setErrorText}
         * @since 2.1.0
         */
        record Invalid(String errorMessage) implements SupersedesValidationOutcome {
        }
    }

    /**
     * Advances a {@code :meta #name} POSIX identifier to its next Nominal Epoch:
     * increments trailing {@code _v<N>} ({@code N >= 1}) to {@code _v<N+1>}, or appends {@code _v2}
     * when no {@code _v<N>} suffix is present, enforcing {@code <= 64} characters.
     *
     * @param currentName current {@code :meta #name} identifier
     * @return total {@link NameEvolutionOutcome}
     */
    public static NameEvolutionOutcome evolveSchemaName(String currentName) {
        Objects.requireNonNull(currentName, "currentName must not be null");
        String trimmed = currentName.trim();
        if (!POSIX_ID_64_PATTERN.matcher(trimmed).matches()) {
            return new NameEvolutionOutcome.Invalid(
                "Current schema name '" + trimmed + "' must be a 1..64 character POSIX identifier."
            );
        }

        Matcher suffixMatcher = EPOCH_NAME_SUFFIX_PATTERN.matcher(trimmed);
        String candidate;
        if (suffixMatcher.matches()) {
            String base = suffixMatcher.group(1);
            BigInteger currentEpoch = new BigInteger(suffixMatcher.group(2));
            BigInteger nextEpoch = currentEpoch.add(BigInteger.ONE);
            candidate = base + "_v" + nextEpoch;
        } else {
            candidate = trimmed + "_v2";
        }

        if (candidate.length() > MAX_POSIX_IDENTIFIER_LENGTH || !POSIX_ID_64_PATTERN.matcher(candidate).matches()) {
            return new NameEvolutionOutcome.Invalid(
                "Evolved schema name '" + candidate + "' (" + candidate.length()
                    + " characters) exceeds the 64-character POSIX identifier limit."
            );
        }
        return new NameEvolutionOutcome.Evolved(candidate);
    }

    /**
     * Advances a local non-reserved {@code :package} path to its next Nominal Epoch:
     * increments trailing {@code /v<N>} ({@code N >= 1}) to {@code /v<N+1>}, or appends {@code /v2},
     * while leaving reserved {@code :org/stvnadore/*} enclaves untouched.
     *
     * @param packagePath local {@code :package} path starting with {@code :}
     * @return evolved {@code :package} path (or unchanged reserved path)
     */
    public static String evolveLocalPackagePath(String packagePath) {
        Objects.requireNonNull(packagePath, "packagePath must not be null");
        String trimmed = packagePath.trim();
        if (!trimmed.startsWith(StvnVocabulary.SIGIL_TYPIC) || StvnNamespaceRules.isReservedPackage(trimmed)) {
            return trimmed;
        }
        Matcher pkgMatcher = PACKAGE_EPOCH_SUFFIX_PATTERN.matcher(trimmed);
        if (pkgMatcher.matches() && pkgMatcher.group(1).length() > StvnVocabulary.SIGIL_TYPIC.length()) {
            String basePrefix = pkgMatcher.group(1);
            BigInteger nextEpoch = new BigInteger(pkgMatcher.group(2)).add(BigInteger.ONE);
            return basePrefix + "/v" + nextEpoch;
        }
        return trimmed + "/v2";
    }

    /**
     * Plans a complete Nominal Epoch Evolution across {@code :meta #name}, target sibling filename,
     * and all local {@code :package} declarations inside a {@code .stvn_d} or {@code .stvn_di} schema.
     *
     * @param currentName       current {@code :meta #name}
     * @param domain            current {@code :meta #domain}
     * @param sourceFileName    source schema filename ({@code .stvn_d} or {@code .stvn_di})
     * @param localPackagePaths ordered list of local {@code :package} paths declared in the file
     * @return total {@link EpochPlanOutcome}
     */
    public static EpochPlanOutcome planEvolution(
        String currentName,
        String domain,
        String sourceFileName,
        List<String> localPackagePaths
    ) {
        Objects.requireNonNull(currentName, "currentName must not be null");
        Objects.requireNonNull(domain, "domain must not be null");
        Objects.requireNonNull(sourceFileName, "sourceFileName must not be null");
        Objects.requireNonNull(localPackagePaths, "localPackagePaths must not be null");

        String trimmedDomain = domain.trim();
        if (!POSIX_ID_64_PATTERN.matcher(trimmedDomain).matches()) {
            return new EpochPlanOutcome.Invalid(
                "Schema domain '" + trimmedDomain + "' must be an explicit 1..64 character POSIX identifier."
            );
        }

        String extension;
        if (sourceFileName.endsWith(StvnVocabulary.EXT_STVN_DI)) {
            extension = StvnVocabulary.EXT_STVN_DI;
        } else if (sourceFileName.endsWith(StvnVocabulary.EXT_STVN_D)) {
            extension = StvnVocabulary.EXT_STVN_D;
        } else {
            return new EpochPlanOutcome.Invalid(
                "Nominal Epoch Evolution is supported only for "
                    + StvnVocabulary.EXT_STVN_D + " and " + StvnVocabulary.EXT_STVN_DI + " schema files."
            );
        }

        NameEvolutionOutcome nameOutcome = evolveSchemaName(currentName);
        if (nameOutcome instanceof NameEvolutionOutcome.Invalid invalidName) {
            return new EpochPlanOutcome.Invalid(invalidName.message());
        }
        String newName = ((NameEvolutionOutcome.Evolved) nameOutcome).evolvedName();

        Map<String, String> packageMap = new LinkedHashMap<>();
        Set<String> targetPackagesSeen = new LinkedHashSet<>();
        for (String rawPkg : localPackagePaths) {
            String trimmedPkg = rawPkg.trim();
            if (trimmedPkg.isEmpty() || StvnNamespaceRules.isReservedPackage(trimmedPkg)) {
                continue;
            }
            if (packageMap.containsKey(trimmedPkg)) {
                continue;
            }
            String evolvedPkg = evolveLocalPackagePath(trimmedPkg);
            if (!targetPackagesSeen.add(evolvedPkg)) {
                return new EpochPlanOutcome.Invalid(
                    "Local packages evolve to colliding target package path '" + evolvedPkg + "'."
                );
            }
            packageMap.put(trimmedPkg, evolvedPkg);
        }

        String targetFileName = newName + "." + trimmedDomain + extension;
        return new EpochPlanOutcome.Planned(
            currentName.trim(),
            newName,
            trimmedDomain,
            extension,
            targetFileName,
            packageMap
        );
    }

    /**
     * Rewrites a qualified typic reference ({@code :pkg/path/TypeName}) when its package prefix
     * belongs to {@code evolvedPackagesByOldPath}, leaving unqualified and external references unchanged.
     *
     * @param rawTypeKeyword           raw typic keyword text
     * @param evolvedPackagesByOldPath local package evolution map
     * @return optional replacement typic token when rewritten, or empty if unchanged
     */
    public static Optional<String> rewriteQualifiedTypeReference(
        String rawTypeKeyword,
        Map<String, String> evolvedPackagesByOldPath
    ) {
        Objects.requireNonNull(rawTypeKeyword, "rawTypeKeyword must not be null");
        Objects.requireNonNull(evolvedPackagesByOldPath, "evolvedPackagesByOldPath must not be null");
        String trimmed = rawTypeKeyword.trim();
        int lastSlash = trimmed.lastIndexOf('/');
        if (!trimmed.startsWith(StvnVocabulary.SIGIL_TYPIC)
                || lastSlash <= StvnVocabulary.SIGIL_TYPIC.length()
                || lastSlash + 1 >= trimmed.length()) {
            return Optional.empty();
        }
        String pkgPrefix = trimmed.substring(0, lastSlash);
        String terminal = trimmed.substring(lastSlash + 1);
        return Optional.ofNullable(evolvedPackagesByOldPath.get(pkgPrefix))
            .map(evolvedPkg -> evolvedPkg + "/" + terminal);
    }

    /**
     * Rewrites a qualified constant reference ({@code #pkg/path/CONST_NAME}) when its package prefix
     * belongs to {@code evolvedPackagesByOldPath}, leaving unqualified and external constants unchanged.
     *
     * @param rawValueKeyword          raw value keyword text
     * @param evolvedPackagesByOldPath local package evolution map (keyed by {@code :pkg/path})
     * @return optional replacement constant token when rewritten, or empty if unchanged
     */
    public static Optional<String> rewriteQualifiedConstantReference(
        String rawValueKeyword,
        Map<String, String> evolvedPackagesByOldPath
    ) {
        Objects.requireNonNull(rawValueKeyword, "rawValueKeyword must not be null");
        Objects.requireNonNull(evolvedPackagesByOldPath, "evolvedPackagesByOldPath must not be null");
        String trimmed = rawValueKeyword.trim();
        int lastSlash = trimmed.lastIndexOf('/');
        if (!trimmed.startsWith(StvnVocabulary.SIGIL_VALUE)
                || lastSlash <= StvnVocabulary.SIGIL_VALUE.length()
                || lastSlash + 1 >= trimmed.length()) {
            return Optional.empty();
        }
        String typicPkgKey = StvnVocabulary.SIGIL_TYPIC
            + trimmed.substring(StvnVocabulary.SIGIL_VALUE.length(), lastSlash);
        String terminal = trimmed.substring(lastSlash + 1);
        return Optional.ofNullable(evolvedPackagesByOldPath.get(typicPkgKey))
            .filter(evolvedPkg -> evolvedPkg.startsWith(StvnVocabulary.SIGIL_TYPIC))
            .map(evolvedPkg -> StvnVocabulary.SIGIL_VALUE
                + evolvedPkg.substring(StvnVocabulary.SIGIL_TYPIC.length())
                + "/"
                + terminal);
    }

    /**
     * Formats a same-{@code #domain} remote catalog entry for display inside the editable
     * {@code Supersedes CAS Hash} dropdown in {@code StvnPrePublishReviewDialog}.
     *
     * @param schemaName remote catalog schema filename ({@code <name>.<domain>.stvn_d})
     * @param casHash    64-character hexadecimal Document CAS Hash
     * @return formatted candidate display string ({@code <64-lowercase-hex> — <schemaName>})
     */
    public static String formatSupersedesCandidateItem(String schemaName, String casHash) {
        Objects.requireNonNull(schemaName, "schemaName must not be null");
        Objects.requireNonNull(casHash, "casHash must not be null");
        return casHash.trim().toLowerCase(Locale.ROOT) + " \u2014 " + schemaName.trim();
    }

    /**
     * Validates and normalizes the optional {@code Supersedes CAS Hash} input from
     * {@code StvnPrePublishReviewDialog}.
     * <p>
     * Supports empty input ({@link Optional#empty()}), raw 64-character hexadecimal strings
     * (normalizing uppercase {@code A-F} to lowercase {@code a-f} via {@link Locale#ROOT}),
     * and formatted dropdown items produced by {@link #formatSupersedesCandidateItem(String, String)},
     * while rejecting malformed or self-referential ({@code == currentArtifactCasHash}) hashes.
     *
     * @param rawInput               raw editor or selected combo-box text
     * @param currentArtifactCasHash 64-character SHA-256 Document CAS Hash of the local schema artifact
     * @return total {@link SupersedesValidationOutcome}
     */
    public static SupersedesValidationOutcome validateSupersedesCasHash(
        String rawInput,
        String currentArtifactCasHash
    ) {
        Objects.requireNonNull(rawInput, "rawInput must not be null");
        Objects.requireNonNull(currentArtifactCasHash, "currentArtifactCasHash must not be null");
        String trimmed = rawInput.trim();
        if (trimmed.isEmpty()) {
            return new SupersedesValidationOutcome.Valid(Optional.empty());
        }

        Optional<String> extractedHexOpt = extractNormalizedHexCandidate(trimmed);
        if (extractedHexOpt.isEmpty()) {
            return new SupersedesValidationOutcome.Invalid(
                "Supersedes CAS Hash must be empty or a 64-character hexadecimal SHA-256 digest."
            );
        }

        String normalizedHex = extractedHexOpt.get();
        String normalizedCurrent = currentArtifactCasHash.trim().toLowerCase(Locale.ROOT);
        if (normalizedHex.equals(normalizedCurrent)) {
            return new SupersedesValidationOutcome.Invalid(
                "Supersedes CAS Hash cannot equal the current schema Document CAS Hash."
            );
        }
        return new SupersedesValidationOutcome.Valid(Optional.of(normalizedHex));
    }

    private static Optional<String> extractNormalizedHexCandidate(String trimmedInput) {
        String lowered = trimmedInput.toLowerCase(Locale.ROOT);
        if (LOWERCASE_SHA256_HEX_PATTERN.matcher(lowered).matches()) {
            return Optional.of(lowered);
        }
        Matcher hashFirst = CANDIDATE_HASH_FIRST_PATTERN.matcher(lowered);
        if (hashFirst.matches()) {
            return Optional.of(hashFirst.group(1));
        }
        Matcher nameFirst = CANDIDATE_NAME_FIRST_PATTERN.matcher(lowered);
        if (nameFirst.matches()) {
            return Optional.ofNullable(nameFirst.group(2))
                .or(() -> Optional.ofNullable(nameFirst.group(3)));
        }
        return Optional.empty();
    }
}
