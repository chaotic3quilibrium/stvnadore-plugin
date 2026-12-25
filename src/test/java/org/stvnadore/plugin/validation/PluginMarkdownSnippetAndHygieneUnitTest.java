package org.stvnadore.plugin.validation;

import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.stvnadore.core.StvnCompiler;
import org.stvnadore.core.StvnDiagnostic.DiagnosticSeverity;
import org.stvnadore.core.StvnParserConfig;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pure-Java headless JUnit 5 Markdown hygiene, {@code ```stvn} snippet-compilation, Mermaid
 * quote/HTML hygiene, and {@code META-INF/plugin.xml} registration-parity gate executed during
 * {@code gradlew unitTest}.
 * <p>
 * Maintains zero {@code com.intellij.*} imports so it executes directly inside the stripped
 * headless {@code :unitTest} classpath.
 */
@NullMarked
final class PluginMarkdownSnippetAndHygieneUnitTest {

    private static final Path REPO_ROOT = resolveRepoRoot();
    private static final Pattern STVN_BLOCK_PATTERN = Pattern.compile("```stvn\\s*\\n(.*?)```", Pattern.DOTALL);
    private static final Pattern FOREIGN_CODE_BLOCK_PATTERN =
        Pattern.compile("```(?!stvn\\b|mermaid\\b)[a-zA-Z0-9_+-]*\\s*\\n(.*?)```", Pattern.DOTALL);
    private static final Pattern MERMAID_BLOCK_PATTERN = Pattern.compile("```mermaid\\s*\\n(.*?)```", Pattern.DOTALL);
    private static final Pattern MERMAID_HTML_TAG_PATTERN = Pattern.compile("</?[a-zA-Z][a-zA-Z0-9]*\\b[^>]*>");
    private static final Pattern HEADING_PATTERN = Pattern.compile("(?m)^(#{1,6}\\s+.*)$");
    private static final Pattern NEGATIVE_HEADING_PATTERN =
        Pattern.compile("(?i)\\b(?:TRAP(?:\\s+\\d+)?|Invalid|Anti-Pattern|Negative\\s+Test\\s+Cases)\\b");
    private static final Pattern FILENAME_HINT_PATTERN =
        Pattern.compile("//\\s*(?:[A-Za-z0-9_ ]+:\\s*)?([a-zA-Z0-9_.-]+\\.stvn(?:_[a-z]+)?(?:\\.stvn)?)");
    private static final Pattern NEGATIVE_MARKER_PATTERN = Pattern.compile(
        "(?i)(//\\s*FATAL:|//\\s*INVALID:|//\\s*Before\\s+Quick-Fix|//\\s*Error\\s+highlights|TRAP\\s+\\d+|FATAL\\s+REJECTION)"
    );
    private static final Pattern REJECTION_CONTEXT_PATTERN = Pattern.compile(
        "(Compound Token Elimination|MALFORMED_FENCE|StvnFencedStringInspection`\\s+governs"
            + "|ConvertToFencedStringIntentionAction|FENCE_DELIMITER_MISMATCH|\\bE025\\b|\\bE034\\b)"
    );
    private static final Pattern DEPRECATION_WORD_PATTERN = Pattern.compile("(?i)\\bdeprecat[a-z]*\\b");

    /**
     * Non-contiguous regex character classes keep {@code src/test/java} free of raw {@code 1.x}
     * literal substrings scanned by {@code StvnVocabularyHygieneTest}.
     */
    private static final Pattern FORBIDDEN_PROSE_DRIFT_PATTERN = Pattern.compile(
        "\\.stvn_(?:[f]|df|inc[l]|incl[f]|bi[n]|bf|bdf)\\b"
            + "|\\.stvn_ca[s](?!\\.stvn)|\\.cas\\.stvn\\b"
            + "|:(?:Uint[A-Za-z0-9_]*\\b|Int(?:1|7|8|16|32|64|128)\\b|Float(?:32|64|Exact)\\b"
            + "|StringFixed\\w*|StringNonEmpty\\w*|String[0-9]+\\b"
            + "|SeqNonEmpty\\w*|SetNonEmpty\\w*|MapNonEmpty\\w*|MapInv\\w*"
            + "|DateTime(?:Offset|Zoned|Audited)\\b|Epoch(?:Seconds|Millis|Micros|Nanos)\\b"
            + "|TimeEpoch(?:S|Ms|Us|Ns)\\b|Map[E]ntry\\b|Prod[u]ct\\b)"
            + "|\\B#(?:unit|stric[t]|nonEmpt[y]|deprecate[d])\\b"
            + "|\"\"\"->|:org/stvnadore/prelude/(?:Uuid|Sha256|Email)\\b"
            + "|[0-9]+\\.[0-9]+\\.[0-9]+-SNAPSHOT|2\\.0\\.0-PROPOSAL|RFC Proposal|\\b2/62\\b|MCT\\s*§"
            + "|application/vnd\\.stvn"
            + "|\\b(?:StvnFlattenWorkspaceAction|StvnStringCapacity[U]tils|DEFAULT_UNBOUNDED_[S]TRING_CAPACITY"
            + "|StvnCanonicalDefinitionsResolver|openSelfDescribingBinary|StvnProd[u]ct|KW_MAP_[E]NTRY"
            + "|ERR_UNFENCED_BLOCK_[S]TRING_PROHIBITED)\\b"
    );

    private static final Pattern CLOSED_FENCED_STRING_PATTERN =
        Pattern.compile("\"\"\"\\[([a-zA-Z0-9_.-]{1,256})][ ]*\\n.*?\\[\\1]\"\"\"", Pattern.DOTALL);

    private static List<Path> markdownFiles = List.of();

    private static Path resolveRepoRoot() {
        Path cwd = Paths.get(System.getProperty("user.dir", ".")).toAbsolutePath().normalize();
        if (Files.exists(cwd.resolve("src/main/resources/META-INF/plugin.xml"))) {
            return cwd;
        }
        Path nested = cwd.resolve("ij_stvnadore_plugin");
        if (Files.exists(nested.resolve("src/main/resources/META-INF/plugin.xml"))) {
            return nested;
        }
        throw new IllegalStateException("Unable to locate ij_stvnadore_plugin root from user.dir=" + cwd);
    }

    @BeforeAll
    static void discoverMarkdownFiles() throws IOException {
        try (Stream<Path> walk = Files.walk(REPO_ROOT)) {
            markdownFiles = walk
                .filter(Files::isRegularFile)
                .filter(p -> p.getFileName().toString().endsWith(".md"))
                .filter(PluginMarkdownSnippetAndHygieneUnitTest::isTrackedDocumentationPath)
                .sorted(Comparator.comparing(p -> REPO_ROOT.relativize(p).toString().replace('\\', '/')))
                .toList();
        }
        assertFalse(markdownFiles.isEmpty(), "Expected tracked Markdown files in ij_stvnadore_plugin");
        assertEquals(
            4,
            markdownFiles.size(),
            "Expected 4 tracked Markdown files in ij_stvnadore_plugin, found: " + markdownFiles
        );
    }

    private static boolean isTrackedDocumentationPath(Path path) {
        Path rel = REPO_ROOT.relativize(path);
        for (Path part : rel) {
            String seg = part.toString();
            if (seg.equals(".git")
                || seg.equals("temp")
                || seg.equals("build")
                || seg.equals(".intellijPlatform")
                || seg.equals(".gradle")
                || seg.equals("out")) {
                return false;
            }
        }
        return true;
    }

    @Test
    @DisplayName("GATE-MD-01: Tracked Markdown files, .gitattributes, and .editorconfig enforce LF, EOF newline, zero tabs, and formatter immunity")
    void testLfEolZeroTabsAndEditorConfigProtection() throws IOException {
        List<String> violations = new ArrayList<>();

        Path editorConfig = REPO_ROOT.resolve(".editorconfig");
        assertTrue(Files.exists(editorConfig), "Missing root .editorconfig");
        byte[] ecBytes = Files.readAllBytes(editorConfig);
        assertZeroCrAndTrailingLf(".editorconfig", ecBytes, violations);
        String ecText = new String(ecBytes, StandardCharsets.UTF_8);
        assertTrue(
            ecText.contains("root = true")
                && ecText.contains("charset = utf-8")
                && ecText.contains("end_of_line = lf")
                && ecText.contains("insert_final_newline = true")
                && ecText.contains("[*.md]")
                && ecText.contains("ij_formatter_enabled = false")
                && ecText.contains("trim_trailing_whitespace = false"),
            ".editorconfig must enforce end_of_line = lf and disable IntelliJ formatter on [*.md]"
        );

        Path gitAttributes = REPO_ROOT.resolve(".gitattributes");
        assertTrue(Files.exists(gitAttributes), "Missing root .gitattributes");
        byte[] gaBytes = Files.readAllBytes(gitAttributes);
        assertZeroCrAndTrailingLf(".gitattributes", gaBytes, violations);
        String gaText = new String(gaBytes, StandardCharsets.UTF_8);
        assertTrue(
            Pattern.compile("(?m)^\\*\\s+text=auto\\s+eol=lf$").matcher(gaText).find(),
            ".gitattributes must enforce '* text=auto eol=lf'"
        );
        assertTrue(
            Pattern.compile("(?m)^\\*\\.md\\s+text\\s+eol=lf$").matcher(gaText).find(),
            ".gitattributes must enforce '*.md text eol=lf'"
        );
        assertTrue(
            Pattern.compile("(?m)^\\.editorconfig\\s+text\\s+eol=lf$").matcher(gaText).find(),
            ".gitattributes must enforce '.editorconfig text eol=lf'"
        );

        for (Path md : markdownFiles) {
            byte[] bytes = Files.readAllBytes(md);
            String rel = REPO_ROOT.relativize(md).toString().replace('\\', '/');
            assertZeroCrAndTrailingLf(rel, bytes, violations);

            String textWithoutFencedBodies = CLOSED_FENCED_STRING_PATTERN
                .matcher(new String(bytes, StandardCharsets.UTF_8))
                .replaceAll("");
            if (textWithoutFencedBodies.indexOf('\t') >= 0) {
                violations.add(rel + ": contains raw horizontal tab (0x09) outside closed STR-04 fenced string body");
            }
        }

        assertTrue(violations.isEmpty(), "Markdown/config EOL and tab hygiene violations:\n" + String.join("\n", violations));
    }

    private static void assertZeroCrAndTrailingLf(String label, byte[] bytes, List<String> violations) {
        for (int i = 0; i < bytes.length; i++) {
            if (bytes[i] == 0x0D) {
                violations.add(label + ": contains 0x0D (CR) byte at offset " + i);
                break;
            }
        }
        if (bytes.length > 0 && bytes[bytes.length - 1] != 0x0A) {
            violations.add(label + ": missing trailing LF (0x0A) newline at EOF");
        }
    }

    @Test
    @DisplayName("GATE-MD-02: Every fenced ```stvn block across plugin Markdown files compiles with 0 errors and 0 unannotated warnings (or fails if negative)")
    void testAllMarkdownStvnSnippetsCompileDeterministically(@TempDir Path tempDir) throws IOException {
        List<String> failures = new ArrayList<>();
        int positiveCount = 0;
        int negativeCount = 0;

        for (Path md : markdownFiles) {
            String rel = REPO_ROOT.relativize(md).toString().replace('\\', '/');
            Path fileSandbox = tempDir.resolve(rel.replace('/', '_').replace('.', '_'));
            Files.createDirectories(fileSandbox.resolve("types"));
            stageStandardMockIncludes(fileSandbox);

            String content = Files.readString(md, StandardCharsets.UTF_8);
            Matcher m = STVN_BLOCK_PATTERN.matcher(content);
            int idx = 0;
            while (m.find()) {
                String raw = m.group(1);
                String prefix = content.substring(0, m.start());
                int startLine = (int) prefix.lines().count() + 1;
                String trimmed = raw.trim();
                boolean isRoot = isRootEnclosedDocument(trimmed);
                boolean isNegative = isNegativeSnippet(prefix, trimmed);
                boolean allowW003 = trimmed.contains("// EXPECTED_W003");

                String virtualFile = resolveVirtualFilename(trimmed, isRoot, idx);
                if (!isNegative && isRoot && (virtualFile.endsWith(".stvn_d") || virtualFile.endsWith(".stvn_di"))) {
                    Path staged = fileSandbox.resolve(virtualFile);
                    Path parent = staged.getParent();
                    if (parent != null) {
                        Files.createDirectories(parent);
                    }
                    Files.writeString(staged, raw, StandardCharsets.UTF_8);
                }

                String toCompile = wrapFragmentIfNeeded(trimmed, isRoot, isNegative, idx);
                String effectiveFile = (!isRoot && (!isNegative || trimmed.startsWith(":defs")))
                    ? wrappedFilename(trimmed, idx)
                    : virtualFile;
                boolean isSystem = effectiveFile.contains(".stvn_core.")
                    || effectiveFile.contains(".stvn_ir.")
                    || effectiveFile.contains(".stvn_cas.")
                    || effectiveFile.contains(".stvn_repo.")
                    || toCompile.contains("#domain \"stvn_cas\"");
                StvnParserConfig cfg = isSystem ? StvnParserConfig.SYSTEM_STRICT : StvnParserConfig.STRICT;
                var result = StvnCompiler.compileToResult(
                    toCompile,
                    fileSandbox.resolve(effectiveFile).toString(),
                    cfg
                );

                if (isNegative) {
                    negativeCount++;
                    if (result.isSuccess() && !result.hasErrors()) {
                        failures.add(rel + ":" + startLine + " (block #" + idx + ") negative snippet compiled unexpectedly");
                    }
                } else {
                    positiveCount++;
                    boolean hasUnexpectedWarning = result.diagnostics().stream()
                        .anyMatch(d -> d.severity() == DiagnosticSeverity.WARNING
                            && !(allowW003 && ("W003".equals(d.canonicalCode().orElse(""))
                                || "WARN_REDUNDANT_METADATA_FACET".equals(d.errorCode().orElse("")))));
                    if (!result.isSuccess() || result.hasErrors() || hasUnexpectedWarning) {
                        failures.add(rel + ":" + startLine + " (block #" + idx + ", " + effectiveFile + ") -> "
                            + result.diagnostics());
                    }
                }
                idx++;
            }
        }

        assertEquals(16, positiveCount, "Expected 16 positive ```stvn snippets across ij_stvnadore_plugin Markdown files");
        assertEquals(3, negativeCount, "Expected 3 negative ```stvn snippets across ij_stvnadore_plugin Markdown files");
        assertTrue(failures.isEmpty(), "Plugin Markdown STVN snippet compilation failures:\n" + String.join("\n", failures));
    }

    @Test
    @DisplayName("GATE-MD-03 & GATE-MD-04: Prose and Mermaid blocks contain zero deprecated wording, drift tokens, unfenced triple quotes, or HTML/newline Mermaid hazards")
    void testProseVocabularyAndMermaidHygiene() throws IOException {
        List<String> violations = new ArrayList<>();
        int totalMermaidBlocks = 0;

        for (Path md : markdownFiles) {
            String rel = REPO_ROOT.relativize(md).toString().replace('\\', '/');
            String content = Files.readString(md, StandardCharsets.UTF_8);

            if (!rel.equals("LICENSE.md")) {
                String[] rawLines = content.split("\n", -1);
                for (int i = 0; i < rawLines.length; i++) {
                    Matcher depMatcher = DEPRECATION_WORD_PATTERN.matcher(rawLines[i]);
                    if (depMatcher.find()) {
                        violations.add(rel + ":" + (i + 1) + " forbidden deprecation word '" + depMatcher.group() + "'");
                    }
                }
            }

            String positiveOnly = stripNegativeStvnBlocksPreservingLines(content);
            scanForForbiddenDriftTokens(rel, positiveOnly, violations);

            String stvnAndProseOnly = replaceMatchesWithBlankLines(positiveOnly, FOREIGN_CODE_BLOCK_PATTERN);
            scanForUnfencedTripleQuotes(rel, stvnAndProseOnly, violations);

            Matcher mm = MERMAID_BLOCK_PATTERN.matcher(content);
            while (mm.find()) {
                totalMermaidBlocks++;
                int startLine = (int) content.substring(0, mm.start()).lines().count() + 1;
                String mermaid = mm.group(1);
                if (mermaid.contains("<br")
                    || mermaid.contains("<i>")
                    || MERMAID_HTML_TAG_PATTERN.matcher(mermaid).find()
                    || mermaid.contains("\\\"")
                    || mermaid.contains("\\n")) {
                    violations.add(rel + ":" + startLine
                        + " Mermaid block contains forbidden HTML tag (<br>, <i>, etc.), \\\", or \\n escape");
                }
            }
        }

        assertEquals(34, totalMermaidBlocks, "Expected 34 Mermaid diagrams across ij_stvnadore_plugin Markdown files");
        assertTrue(violations.isEmpty(), "Markdown prose/Mermaid hygiene violations:\n" + String.join("\n", violations));
    }

    @Test
    @DisplayName("GATE-MD-05: META-INF/plugin.xml 2.1.0 registration counts (30 inspections, 15 intentions, 19 actions) and Phase 5A/5B/5C registry surface match docs")
    void testPluginXmlRegistrationParityAndPhase5ARegistrySurface() throws IOException {
        Path pluginXmlPath = REPO_ROOT.resolve("src/main/resources/META-INF/plugin.xml");
        assertTrue(Files.exists(pluginXmlPath), "Missing META-INF/plugin.xml");
        String pluginXml = Files.readString(pluginXmlPath, StandardCharsets.UTF_8)
            .replaceAll("<!--[\\s\\S]*?-->", "");

        long localInspectionCount = Pattern.compile("<localInspection\\b").matcher(pluginXml).results().count();
        long intentionActionCount = Pattern.compile("<intentionAction\\b").matcher(pluginXml).results().count();
        assertEquals(30L, localInspectionCount, "Expected 30 <localInspection> registrations in plugin.xml");
        assertEquals(15L, intentionActionCount, "Expected 15 <intentionAction> registrations in plugin.xml");

        Matcher actionsSectionMatcher = Pattern.compile("<actions>([\\s\\S]*?)</actions>").matcher(pluginXml);
        assertTrue(actionsSectionMatcher.find(), "Expected <actions>...</actions> section in plugin.xml");
        String actionsBody = actionsSectionMatcher.group(1);
        long groupCount = Pattern.compile("<group\\b").matcher(actionsBody).results().count();
        long actionCount = Pattern.compile("<action\\b").matcher(actionsBody).results().count();
        assertEquals(4L, groupCount, "Expected 4 <group> menus inside <actions> in plugin.xml");
        assertEquals(15L, actionCount, "Expected 15 <action> commands inside <actions> in plugin.xml");
        assertEquals(19L, groupCount + actionCount, "Expected 19 active <group> + <action> entries inside <actions>");

        assertTrue(
            pluginXml.contains("Stvn.PublishSchemaToRepository")
                && pluginXml.contains("PublishSchemaAction")
                && pluginXml.contains("Publish Schema to Repository...")
                && pluginXml.contains("Stvn.EvolveSchemaNominalEpoch")
                && pluginXml.contains("EvolveSchemaNominalEpochAction")
                && pluginXml.contains("Evolve Schema to Next Nominal Epoch...")
                && pluginXml.contains("Stvn.BrowseRemoteSchemaRegistry")
                && pluginXml.contains("BrowseRemoteSchemaRegistryAction")
                && pluginXml.contains("Browse Remote Schema Registry..."),
            "Phase 5A/5B/5C: PublishSchemaAction, EvolveSchemaNominalEpochAction, and BrowseRemoteSchemaRegistryAction must be registered in plugin.xml"
        );
        assertTrue(
            pluginXml.contains("StvnApplicationRegistries")
                && pluginXml.contains("StvnProjectRegistries")
                && pluginXml.contains("StvnWorkspaceRegistryState")
                && pluginXml.contains("StvnPendingLineageService")
                && pluginXml.contains("StvnRegistrySettingsConfigurable")
                && pluginXml.contains("STVN Schema Registry"),
            "Phase 5A/5B: Three-Tier Registry Settings services, pending lineage service, configurable, and notification group must be registered"
        );
        assertFalse(
            pluginXml.contains("StvnRepositorySettings"),
            "Retired pre-GA StvnRepositorySettings / StvnRepositorySettingsConfigurable must remain permanently absent"
        );
        assertFalse(
            pluginXml.contains("STVN Repository Group"),
            "Retired pre-GA 'STVN Repository Group' notification group must remain permanently absent"
        );

        String readme = Files.readString(REPO_ROOT.resolve("README.md"), StandardCharsets.UTF_8);
        assertTrue(
            readme.contains("**30** `<localInspection>`")
                && readme.contains("**15** `<intentionAction>`")
                && readme.contains("**19** active `<actions>`")
                && readme.contains("Stvn.PublishSchemaToRepository")
                && readme.contains("Stvn.EvolveSchemaNominalEpoch")
                && readme.contains("Stvn.BrowseRemoteSchemaRegistry")
                && readme.contains("STVN Schema Registries"),
            "README.md must document 30 <localInspection>, 15 <intentionAction>, 19 active <actions>, and Phase 5A/5B/5C registry surface"
        );

        String pluginSpec = Files.readString(
            REPO_ROOT.resolve("docs/architecture/STVN_PLUGIN_SPEC.md"),
            StandardCharsets.UTF_8
        );
        assertTrue(
            pluginSpec.contains("**30** `<localInspection>`")
                && pluginSpec.contains("**15** `<intentionAction>`")
                && pluginSpec.contains("**19** active `<actions>`")
                && pluginSpec.contains("StvnPendingLineageService")
                && pluginSpec.contains("StvnRemoteRegistryBrowserPopup")
                && pluginSpec.contains("StvnRegistrySettingsConfigurable"),
            "STVN_PLUGIN_SPEC.md § 1.1 must document 30 <localInspection>, 15 <intentionAction>, 19 active <actions>, and Phase 5A/5B/5C registry surface"
        );
    }

    private static boolean isRootEnclosedDocument(String trimmed) {
        int idx = 0;
        int len = trimmed.length();
        while (idx < len) {
            while (idx < len && Character.isWhitespace(trimmed.charAt(idx))) {
                idx++;
            }
            if (idx + 1 < len && trimmed.charAt(idx) == '/' && trimmed.charAt(idx + 1) == '/') {
                int nl = trimmed.indexOf('\n', idx);
                if (nl < 0) {
                    return false;
                }
                idx = nl + 1;
            } else {
                break;
            }
        }
        return idx < len && trimmed.charAt(idx) == '{' && trimmed.endsWith("}");
    }

    private static boolean isNegativeSnippet(String markdownPrefix, String trimmedBlock) {
        if (NEGATIVE_MARKER_PATTERN.matcher(trimmedBlock).find()) {
            return true;
        }
        Matcher hm = HEADING_PATTERN.matcher(markdownPrefix);
        String lastHeading = "";
        int lastHeadingEnd = 0;
        while (hm.find()) {
            lastHeading = hm.group(1);
            lastHeadingEnd = hm.end();
        }
        if (!lastHeading.isEmpty() && NEGATIVE_HEADING_PATTERN.matcher(lastHeading).find()) {
            String sinceHeading = markdownPrefix.substring(lastHeadingEnd);
            boolean firstStvnUnderHeading = !sinceHeading.contains("```stvn");
            if (firstStvnUnderHeading && !trimmedBlock.contains("// VALID:")) {
                return true;
            }
        }
        return false;
    }

    private static String stripNegativeStvnBlocksPreservingLines(String content) {
        StringBuilder sb = new StringBuilder(content.length());
        Matcher m = STVN_BLOCK_PATTERN.matcher(content);
        int cursor = 0;
        while (m.find()) {
            sb.append(content, cursor, m.start());
            String prefix = content.substring(0, m.start());
            String trimmed = m.group(1).trim();
            if (isNegativeSnippet(prefix, trimmed)) {
                appendLineBreaksOnly(sb, m.group(0));
            } else {
                sb.append(m.group(0));
            }
            cursor = m.end();
        }
        sb.append(content, cursor, content.length());
        return sb.toString();
    }

    private static String replaceMatchesWithBlankLines(String content, Pattern pattern) {
        StringBuilder sb = new StringBuilder(content.length());
        Matcher m = pattern.matcher(content);
        int cursor = 0;
        while (m.find()) {
            sb.append(content, cursor, m.start());
            appendLineBreaksOnly(sb, m.group(0));
            cursor = m.end();
        }
        sb.append(content, cursor, content.length());
        return sb.toString();
    }

    private static void appendLineBreaksOnly(StringBuilder sb, String segment) {
        for (int i = 0; i < segment.length(); i++) {
            if (segment.charAt(i) == '\n') {
                sb.append('\n');
            }
        }
    }

    private static void scanForForbiddenDriftTokens(String rel, String positiveOnly, List<String> violations) {
        String[] lines = positiveOnly.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (rel.equals("docs/architecture/STVN_PLUGIN_SPEC.md")
                && REJECTION_CONTEXT_PATTERN.matcher(line).find()) {
                continue;
            }
            Matcher fm = FORBIDDEN_PROSE_DRIFT_PATTERN.matcher(line);
            if (fm.find()) {
                violations.add(rel + ":" + (i + 1) + " forbidden 1.x/drift token '" + fm.group() + "': " + line.trim());
            }
        }
    }

    private static void scanForUnfencedTripleQuotes(String rel, String stvnAndProseOnly, List<String> violations) {
        String[] lines = stvnAndProseOnly.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (rel.equals("docs/architecture/STVN_PLUGIN_SPEC.md")
                && REJECTION_CONTEXT_PATTERN.matcher(line).find()) {
                continue;
            }
            int tq = 0;
            while ((tq = line.indexOf("\"\"\"", tq)) != -1) {
                boolean validOpen = (tq + 3 < line.length()) && line.charAt(tq + 3) == '[';
                boolean validClose = (tq > 0) && line.charAt(tq - 1) == ']';
                if (!validOpen && !validClose) {
                    violations.add(rel + ":" + (i + 1) + " unfenced triple-quote token: " + line.trim());
                    break;
                }
                tq += 3;
            }
        }
    }

    private static void stageStandardMockIncludes(Path dir) throws IOException {
        Files.writeString(
            dir.resolve("types/network.types.stvn_di"),
            "{\n  :meta { #name \"network\" #domain \"types\" #kind #DEFS_INCLUDE }\n  :defs {\n"
                + "    :org/example/Endpoint :String\n    :org/example/TimeoutSec { #unsigned #size 8 } :Int\n"
                + "    #org/example/TIMEOUT :org/example/TimeoutSec 30\n  }\n}",
            StandardCharsets.UTF_8
        );
        Files.writeString(
            dir.resolve("shared_models.shared.stvn_di"),
            "{\n  :meta { #name \"shared_models\" #domain \"shared\" #kind #DEFS_INCLUDE }\n  :defs {\n"
                + "    :HostName :String\n    :Port { #unsigned #size 16 #minIncl 1 } :Int\n  }\n}",
            StandardCharsets.UTF_8
        );
    }

    private static String resolveVirtualFilename(String trimmed, boolean isRoot, int idx) {
        Matcher fn = FILENAME_HINT_PATTERN.matcher(trimmed);
        if (fn.find()) {
            return fn.group(1);
        }
        String domainStem = (!isRoot || trimmed.contains("#domain")) ? ".spec" : "";
        if (trimmed.contains("#kind #DEFS_INCLUDE")) {
            return "snippet_" + idx + domainStem + ".stvn_di";
        }
        if (trimmed.contains("#kind #DEFS")) {
            return "snippet_" + idx + domainStem + ".stvn_d";
        }
        if (trimmed.contains("#kind #BODY_INCLUDE")) {
            return "snippet_" + idx + domainStem + ".stvn_i";
        }
        if (trimmed.contains("#kind #BODY")) {
            return "snippet_" + idx + domainStem + ".stvn";
        }
        return "snippet_" + idx + ".stvn";
    }

    private static String wrapFragmentIfNeeded(String trimmed, boolean isRoot, boolean isNegative, int idx) {
        if (isRoot) {
            return trimmed;
        }
        if (trimmed.startsWith(":defs")) {
            return "{\n  :meta { #name \"snippet_" + idx + "\" #domain \"spec\" #kind #DEFS_INCLUDE }\n"
                + trimmed + "\n}";
        }
        if (isNegative) {
            return trimmed;
        }
        if ((trimmed.contains(":type") && trimmed.contains(":body"))
            || (trimmed.contains(":defs") && (trimmed.contains(":type") || trimmed.contains(":body")))) {
            return "{\n" + trimmed + "\n}";
        }
        return "{\n  :meta { #name \"snippet_" + idx + "\" #domain \"spec\" #kind #DEFS }\n  :defs {\n    "
            + trimmed + "\n  }\n}";
    }

    private static String wrappedFilename(String trimmed, int idx) {
        if (trimmed.startsWith(":defs")) {
            return "snippet_" + idx + ".spec.stvn_di";
        }
        if ((trimmed.contains(":type") && trimmed.contains(":body"))
            || (trimmed.contains(":defs") && (trimmed.contains(":type") || trimmed.contains(":body")))) {
            return "snippet_" + idx + ".stvn";
        }
        return "snippet_" + idx + ".spec.stvn_d";
    }
}
