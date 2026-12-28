package org.stvnadore.plugin;

import com.intellij.codeInsight.daemon.impl.HighlightInfo;
import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.problems.WolfTheProblemSolver;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.stvnadore.core.StvnSourceOffsets;
import org.stvnadore.plugin.actions.StvnSchemaSkeletonIntentionAction;
import org.stvnadore.plugin.validation.StvnDiagnosticFormatter;
import org.stvnadore.plugin.validation.StvnMapAutoHealerQuickFix;
import org.stvnadore.psi.ListLiteral;
import org.stvnadore.psi.TupleLiteral;
import org.stvnadore.psi.TypeKeyword;
import org.stvnadore.psi.ValueKeyword;
import org.stvnadore.psi.Value;
import org.stvnadore.plugin.reference.StvnTypeResolver;
import org.stvnadore.plugin.settings.StvnSettings;
import org.stvnadore.plugin.settings.StvnProjectSettings;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.regex.Pattern;

/**
 * Platform integration test suite verifying syntax errors, compiler diagnostics,
 * and semantic annotations against shared test fixtures.
 */
@NullMarked
public final class StvnDiagnosticsTest extends BasePlatformTestCase {

    @Override
    protected String getTestDataPath() {
        return "src/test/resources/shared-fixtures";
    }

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        myFixture.copyDirectoryToProject("", "");
        setUseLongFormSumTypes(false);
    }

    @Override
    protected void tearDown() throws Exception {
        setUseLongFormSumTypes(false);
        super.tearDown();
    }

    private static final java.util.List<String> PROHIBITED_COMPILER_JARGON = java.util.List.of(
        "token recognition error",
        "LexerNoViableAltException",
        "no viable alternative",
        "mismatched input",
        "extraneous input"
    );

    private record ErrorExpectation(
        String canonicalCode,
        String symbolicId,
        String severityTag,
        int line,
        int column,
        int startOffset,
        int endOffset,
        String messageSubstring
    ) {}

    private java.util.List<ErrorExpectation> parseErrorContract(Path contractPath, String targetFileName) throws Exception {
        var contractContent = Files.readString(contractPath);
        var compileOpt = org.stvnadore.core.StvnCompiler.compile(
            contractContent,
            contractPath.toAbsolutePath().toString(),
            org.stvnadore.core.StvnParserConfig.DEFAULT
        );
        assertFalse("Contract produced compilation errors for " + targetFileName + ": " + compileOpt.diagnostics(),
            compileOpt.hasErrors());
        assertTrue("Contract failed to produce IR document for " + targetFileName, compileOpt.document().isPresent());
        var payload = compileOpt.document().get().requirePayload();
        assertTrue("Contract payload must be StvnSeq for " + targetFileName + ", got: " + payload.getClass().getSimpleName(),
            payload instanceof org.stvnadore.core.ir.StvnValue.StvnSeq);
        var seq = (org.stvnadore.core.ir.StvnValue.StvnSeq) payload;
        assertFalse("Contract expectation sequence must not be empty for " + targetFileName, seq.elements().isEmpty());

        var expectations = new ArrayList<ErrorExpectation>();
        for (var elem : seq.elements()) {
            assertTrue("Contract element must be 8-tuple StvnTuple for " + targetFileName,
                elem instanceof org.stvnadore.core.ir.StvnValue.StvnTuple);
            var tuple = (org.stvnadore.core.ir.StvnValue.StvnTuple) elem;
            assertEquals("Contract tuple must have arity 8 for " + targetFileName, 8, tuple.elements().size());

            var codeTag = ((org.stvnadore.core.ir.StvnValue.StvnEnum) tuple.elements().get(0)).variantTag();
            var symTag = ((org.stvnadore.core.ir.StvnValue.StvnEnum) tuple.elements().get(1)).variantTag();
            var sevTag = ((org.stvnadore.core.ir.StvnValue.StvnEnum) tuple.elements().get(2)).variantTag();
            int line = ((org.stvnadore.core.ir.StvnValue.StvnInt) tuple.elements().get(3)).value().intValueExact();
            int col = ((org.stvnadore.core.ir.StvnValue.StvnInt) tuple.elements().get(4)).value().intValueExact();
            int startOff = ((org.stvnadore.core.ir.StvnValue.StvnInt) tuple.elements().get(5)).value().intValueExact();
            int endOff = ((org.stvnadore.core.ir.StvnValue.StvnInt) tuple.elements().get(6)).value().intValueExact();
            var msgSub = ((org.stvnadore.core.ir.StvnValue.StvnString) tuple.elements().get(7)).value();

            expectations.add(new ErrorExpectation(
                codeTag.startsWith("#") ? codeTag.substring(1) : codeTag,
                symTag.startsWith("#") ? symTag.substring(1) : symTag,
                sevTag,
                line,
                col,
                startOff,
                endOff,
                msgSub
            ));
        }
        return expectations;
    }

    private static @Nullable Path resolveContractPath(Path fixturePath) {
        var fileName = fixturePath.getFileName().toString();
        int lastDot = fileName.lastIndexOf('.');
        if (lastDot > 0) {
            var lastBase = fileName.substring(0, lastDot);
            var direct = fixturePath.resolveSibling(lastBase + ".contract.stvn_i");
            if (Files.exists(direct)) {
                return direct;
            }
        }
        int firstDot = fileName.indexOf('.');
        if (firstDot > 0) {
            var firstBase = fileName.substring(0, firstDot);
            var fallback = fixturePath.resolveSibling(firstBase + ".contract.stvn_i");
            if (Files.exists(fallback)) {
                return fallback;
            }
        }
        return null;
    }

    private void assertZeroRawCompilerJargon(java.util.List<HighlightInfo> highlights, String fileName) {
        for (var info : highlights) {
            var desc = info.getDescription();
            if (desc == null) {
                continue;
            }
            for (var jargon : PROHIBITED_COMPILER_JARGON) {
                assertFalse("Raw compiler-generator jargon '" + jargon + "' leaked into editor highlight on "
                    + fileName + ": " + desc, desc.contains(jargon));
            }
        }
    }

    public void testInvalidSyntaxFixtures() throws Exception {
        var invalidDir = Paths.get(getTestDataPath(), "syntax", "invalid");
        if (!Files.exists(invalidDir)) {
            fail("Invalid fixtures directory does not exist: " + invalidDir.toAbsolutePath());
        }

        int validatedContracts = 0;
        try (var stream = Files.walk(invalidDir)) {
            var fixtureFiles = stream
                .filter(Files::isRegularFile)
                .filter(p -> {
                    var s = p.getFileName().toString();
                    return (s.endsWith(".stvn") || s.endsWith(".stvn_d") || s.endsWith(".stvn_di") || s.endsWith(".stvn_i"))
                        && !s.endsWith(".contract.stvn_i");
                })
                .sorted()
                .toList();

            for (var fixturePath : fixtureFiles) {
                var fileName = fixturePath.getFileName().toString();
                var contractPath = resolveContractPath(fixturePath);
                if (contractPath == null) {
                    continue;
                }

                var expectations = parseErrorContract(contractPath, fileName);
                validatedContracts++;

                var relativePath = Paths.get(getTestDataPath()).relativize(fixturePath).toString().replace('\\', '/');
                myFixture.configureByFile(relativePath);

                var highlights = myFixture.doHighlighting();
                assertZeroRawCompilerJargon(highlights, fileName);

                for (var exp : expectations) {
                    boolean expectsWarning = "#WARNING".equals(exp.severityTag());
                    var found = false;
                    var foundMessages = new ArrayList<String>();
                    for (var info : highlights) {
                        boolean severityMatches = expectsWarning
                            ? (info.getSeverity().equals(HighlightSeverity.WARNING)
                                || info.getSeverity().equals(HighlightSeverity.WEAK_WARNING))
                            : info.getSeverity().equals(HighlightSeverity.ERROR);
                        if (!severityMatches) {
                            continue;
                        }
                        var description = info.getDescription();
                        if (description == null) {
                            continue;
                        }
                        foundMessages.add(description);
                        var expectedSubstring = exp.messageSubstring();
                        var cleanExpected = expectedSubstring.endsWith(".")
                            ? expectedSubstring.substring(0, expectedSubstring.length() - 1)
                            : expectedSubstring;
                        if (description.contains(expectedSubstring)
                                || description.contains(cleanExpected)
                                || description.contains(exp.symbolicId())) {
                            found = true;
                            break;
                        }
                        if (expectedSubstring.startsWith("STVN Syntax Error")
                                || exp.symbolicId().contains("SYNTAX_ERROR")) {
                            if (description.contains("expected")
                                    || description.contains("got")
                                    || description.contains("Syntax Error")) {
                                found = true;
                                break;
                            }
                        }
                    }

                    assertTrue("Expected " + exp.severityTag() + " [" + exp.canonicalCode() + " / " + exp.symbolicId()
                        + "] matching '" + exp.messageSubstring() + "' not found in " + fileName
                        + ". Found highlights: " + foundMessages, found);
                }
            }
        }
        assertTrue("Must validate non-zero .contract.stvn_i syntax contracts", validatedContracts > 100);
    }

    public void testInvalidBinaryFixtures() throws Exception {
        var invalidDir = Paths.get(getTestDataPath(), "syntax", "invalid");
        if (!Files.exists(invalidDir)) {
            fail("Invalid fixtures directory does not exist: " + invalidDir.toAbsolutePath());
        }

        int validatedBinaryContracts = 0;
        try (var stream = Files.walk(invalidDir)) {
            var binaryFixtures = stream
                .filter(Files::isRegularFile)
                .filter(p -> p.toString().endsWith(".stvn_b") || p.toString().endsWith(".stvn_bd"))
                .sorted()
                .toList();
            assertFalse("Must discover invalid .stvn_b / .stvn_bd fixtures", binaryFixtures.isEmpty());

            for (var binPath : binaryFixtures) {
                var fileName = binPath.getFileName().toString();
                var contractPath = resolveContractPath(binPath);
                assertNotNull("Contract (.contract.stvn_i) must exist for binary fixture: " + fileName, contractPath);

                var expectations = parseErrorContract(contractPath, fileName);
                validatedBinaryContracts++;

                var binBytes = Files.readAllBytes(binPath);
                var result = org.stvnadore.core.StvnCompiler.compile(
                    binBytes,
                    binPath.toAbsolutePath().toString(),
                    org.stvnadore.core.StvnParserConfig.DEFAULT
                );
                assertTrue("Expected binary compilation errors for " + fileName, result.hasErrors());

                for (var exp : expectations) {
                    boolean matched = result.diagnostics().stream().anyMatch(d -> {
                        boolean msgMatch = d.message().contains(exp.messageSubstring());
                        boolean codeMatch = d.canonicalCode().map(exp.canonicalCode()::equals).orElse(true);
                        boolean symMatch = d.symbolicId().map(exp.symbolicId()::equals).orElse(true);
                        return msgMatch && (codeMatch || symMatch);
                    });
                    assertTrue("Binary fixture " + fileName + " missing expected diagnostic ["
                        + exp.canonicalCode() + " / " + exp.symbolicId() + "] '" + exp.messageSubstring()
                        + "'. Actual diagnostics: " + result.diagnostics(), matched);
                }
            }
        }
        assertTrue("Must validate invalid binary fixtures", validatedBinaryContracts > 0);
    }

    public void testValidSyntaxFixtures() throws Exception {
        var validDir = Paths.get(getTestDataPath(), "syntax", "valid");
        if (!Files.exists(validDir)) {
            fail("Valid fixtures directory does not exist: " + validDir.toAbsolutePath());
        }

        try (var stream = Files.walk(validDir)) {
            var stvnFiles = stream
                .filter(Files::isRegularFile)
                .filter(p -> p.toString().endsWith(".stvn") || p.toString().endsWith(".stvn_d")
                    || p.toString().endsWith(".stvn_di") || p.toString().endsWith(".stvn_i"))
                .filter(p -> {
                    var name = p.getFileName().toString();
                    return !name.endsWith(".contract.stvn_i")
                        && !name.contains(".stvn_ir.")
                        && !name.contains(".stvn_core.")
                        && !name.contains(".stvn_cas.")
                        && !name.contains(".stvn_repo.");
                })
                .sorted()
                .toList();
            assertFalse("Must discover valid syntax fixtures", stvnFiles.isEmpty());
            for (var stvnPath : stvnFiles) {
                var baseName = stvnPath.getFileName().toString();
                var relativePath = Paths.get(getTestDataPath()).relativize(stvnPath).toString().replace('\\', '/');
                myFixture.configureByFile(relativePath);

                var highlights = myFixture.doHighlighting();
                assertZeroRawCompilerJargon(highlights, baseName);
                for (var info : highlights) {
                    if (info.getSeverity().equals(HighlightSeverity.ERROR)) {
                        fail("Unexpected error in valid file " + baseName + ": " + info.getDescription());
                    }
                }
            }
        }
    }

    public void testValidIrSubstrateSnapshotsAndBinaryFixtures() throws Exception {
        var validDir = Paths.get(getTestDataPath(), "syntax", "valid");
        if (!Files.exists(validDir)) {
            fail("Valid fixtures directory does not exist: " + validDir.toAbsolutePath());
        }

        int irSnapshotCount = 0;
        int binaryCount = 0;
        try (var stream = Files.walk(validDir)) {
            var allFiles = stream.filter(Files::isRegularFile).sorted().toList();
            for (var path : allFiles) {
                var name = path.getFileName().toString();
                if (name.endsWith(".stvn_ir.stvn_i")
                        || name.endsWith(".stvn_ir.stvn_d")
                        || name.endsWith(".stvn_repo.stvn_d")) {
                    irSnapshotCount++;
                    var content = Files.readString(path);
                    var res = org.stvnadore.core.StvnCompiler.compile(
                        content,
                        path.toAbsolutePath().toString(),
                        org.stvnadore.core.StvnParserConfig.SYSTEM
                    );
                    assertTrue("Option B2 IR snapshot produced unexpected diagnostics for " + name + ": " + res.diagnostics(),
                        res.diagnostics().isEmpty());
                    assertTrue("Option B2 IR snapshot failed to produce IR document for " + name,
                        res.document().isPresent());

                    var relativePath = Paths.get(getTestDataPath()).relativize(path).toString().replace('\\', '/');
                    var psiFile = myFixture.configureByFile(relativePath);
                    var psiErrors = PsiTreeUtil.findChildrenOfType(psiFile, com.intellij.psi.PsiErrorElement.class);
                    assertTrue("Grammar-Kit PSI parser produced syntax errors on Option B2 IR snapshot "
                        + name + ": " + psiErrors, psiErrors.isEmpty());
                } else if (name.endsWith(".stvn_b") || name.endsWith(".stvn_bd")) {
                    binaryCount++;
                    var bytes = Files.readAllBytes(path);
                    var res = org.stvnadore.core.StvnCompiler.compile(
                        bytes,
                        path.toAbsolutePath().toString(),
                        org.stvnadore.core.StvnParserConfig.DEFAULT
                    );
                    if (res.hasErrors()
                            && res.diagnostics().stream().anyMatch(d -> d.message().contains("No schema provided or discovered"))) {
                        String stem = name.substring(0, name.lastIndexOf('.'));
                        var siblingStvn = path.resolveSibling(stem + ".stvn");
                        var siblingStvnI = path.resolveSibling(stem + ".stvn_i");
                        var siblingPath = Files.exists(siblingStvn) ? siblingStvn : siblingStvnI;
                        assertTrue("Schemaless binary fixture must have sibling .stvn/.stvn_i schema: " + name,
                            Files.exists(siblingPath));
                        var siblingRes = org.stvnadore.core.StvnCompiler.compile(
                            siblingPath,
                            org.stvnadore.core.StvnParserConfig.DEFAULT
                        );
                        assertFalse("Sibling textual fixture produced errors for " + siblingPath.getFileName() + ": " + siblingRes.diagnostics(),
                            siblingRes.hasErrors());
                        var siblingRootSchema = siblingRes.document().orElseThrow().rootType().orElseThrow();
                        var decodedDoc = org.stvnadore.core.binary.StvnBinaryDecoder.decodeDocument(
                            java.nio.ByteBuffer.wrap(bytes),
                            siblingRootSchema
                        );
                        assertNotNull("Schemaless binary fixture failed to decode IR document for " + name, decodedDoc);
                    } else {
                        assertFalse("Valid binary fixture produced errors for " + name + ": " + res.diagnostics(),
                            res.hasErrors());
                        assertTrue("Valid binary fixture failed to decode IR document for " + name,
                            res.document().isPresent());
                    }
                }
            }
        }
        assertTrue("Must validate Option B2 .stvn_ir.stvn_i / .stvn_ir.stvn_d snapshots", irSnapshotCount > 0);
        assertTrue("Must validate positive .stvn_b / .stvn_bd binary fixtures", binaryCount > 0);
    }

    private static final int METADATA_FIXTURES_VALID_COUNT = 117;

    public void testValidMetadataFixtures() throws Exception {
        var validDir = Paths.get(getTestDataPath(), "metadata", "valid");
        if (!Files.exists(validDir)) {
            return;
        }

        try (var stream = Files.walk(validDir)) {
            var validFiles = stream
                .filter(p -> p.toString().endsWith(".stvn") || p.toString().endsWith(".stvn_d") || p.toString().endsWith(".stvn_di") || p.toString().endsWith(".stvn_i"))
                .sorted()
                .toList();
            assertEquals("Must validate all %d valid metadata fixtures".formatted(METADATA_FIXTURES_VALID_COUNT), METADATA_FIXTURES_VALID_COUNT, validFiles.size());

            for (var stvnPath : validFiles) {
                var baseName = stvnPath.getFileName().toString();
                var relativePath = Paths.get(getTestDataPath()).relativize(stvnPath).toString().replace('\\', '/');
                myFixture.configureByFile(relativePath);

                var highlights = myFixture.doHighlighting();
                assertZeroRawCompilerJargon(highlights, baseName);
                for (var info : highlights) {
                    if (info.getSeverity().equals(HighlightSeverity.ERROR)) {
                        fail("Unexpected error in valid metadata fixture " + baseName + ": " + info.getDescription());
                    }
                }
            }
        }
    }

    private static final int METADATA_FIXTURES_INVALID_COUNT = 40;

    public void testInvalidMetadataFixtures() throws Exception {
        var invalidDir = Paths.get(getTestDataPath(), "metadata", "invalid");
        if (!Files.exists(invalidDir)) {
            return;
        }

        var expectDiagPattern = Pattern.compile("^//\\s*EXPECT-DIAGNOSTIC:\\s*(\\w+)", Pattern.MULTILINE);
        var targetTokenPattern = Pattern.compile("^//\\s*TARGET-TOKEN:\\s*(\\S+)", Pattern.MULTILINE);

        try (var stream = Files.walk(invalidDir)) {
            var fixtureFiles = stream
                .filter(p -> p.toString().endsWith(".stvn"))
                .sorted()
                .toList();
            assertEquals("Must validate all %d invalid metadata fixtures".formatted(METADATA_FIXTURES_INVALID_COUNT), METADATA_FIXTURES_INVALID_COUNT, fixtureFiles.size());

            for (var fixturePath : fixtureFiles) {
                var fileName = fixturePath.getFileName().toString();
                var content = Files.readString(fixturePath);
                var diagMatcher = expectDiagPattern.matcher(content);
                assertTrue("Fixture missing // EXPECT-DIAGNOSTIC in " + fileName, diagMatcher.find());
                var expectedDiagnostic = diagMatcher.group(1);

                var tokenMatcher = targetTokenPattern.matcher(content);
                var targetToken = tokenMatcher.find() ? tokenMatcher.group(1) : null;

                var contractPath = resolveContractPath(fixturePath);
                assertNotNull("Metadata invalid fixture must have .contract.stvn_i: " + fileName, contractPath);
                var expectations = parseErrorContract(contractPath, fileName);

                var relativePath = Paths.get(getTestDataPath()).relativize(fixturePath).toString().replace('\\', '/');
                myFixture.configureByFile(relativePath);

                var highlights = myFixture.doHighlighting();
                assertZeroRawCompilerJargon(highlights, fileName);
                var errors = highlights.stream()
                    .filter(h -> h.getSeverity().equals(HighlightSeverity.ERROR))
                    .toList();
                var diagnosticsHighlights = highlights.stream()
                    .filter(h -> h.getSeverity().equals(HighlightSeverity.ERROR)
                        || h.getSeverity().equals(HighlightSeverity.WARNING)
                        || h.getSeverity().equals(HighlightSeverity.WEAK_WARNING))
                    .toList();

                boolean expectsError = expectations.stream().anyMatch(e -> "#ERROR".equals(e.severityTag()));
                if (expectsError) {
                    assertTrue("Expected error matching '" + expectedDiagnostic + "' not found in " + fileName, !errors.isEmpty());
                } else {
                    assertTrue("Expected diagnostic matching '" + expectedDiagnostic + "' not found in " + fileName, !diagnosticsHighlights.isEmpty());
                }

                for (var exp : expectations) {
                    var pool = "#WARNING".equals(exp.severityTag()) ? diagnosticsHighlights : errors;
                    boolean matched = pool.stream().anyMatch(e ->
                        e.getDescription() != null
                            && (e.getDescription().contains(exp.messageSubstring())
                                || e.getDescription().contains(exp.symbolicId())));
                    assertTrue("Metadata fixture " + fileName + " missing contract diagnostic ["
                        + exp.canonicalCode() + " / " + exp.symbolicId() + "] '" + exp.messageSubstring()
                        + "'. Found: " + pool, matched);
                }

                if (targetToken != null) {
                    var docText = myFixture.getEditor().getDocument().getText();
                    var tokenPinned = diagnosticsHighlights.stream().anyMatch(e -> {
                        var span = docText.substring(e.getStartOffset(), e.getEndOffset());
                        return span.equals(targetToken) || span.contains(targetToken);
                    });
                    assertTrue("Target token '" + targetToken + "' was not pinned in diagnostic coordinates for " + fileName + ". Diagnostics: " + diagnosticsHighlights, tokenPinned);

                    // VOP Localization Invariant: Delimiters '{' and '}' must maintain zero error squiggles
                    for (var err : errors) {
                        var span = docText.substring(err.getStartOffset(), err.getEndOffset()).trim();
                        assertFalse("Parent delimiter '{' must not have error squiggle in " + fileName, span.startsWith("{") && span.endsWith("}"));
                    }
                }
            }
        }
    }

    private static @Nullable String extractJsonField(String json, String fieldName) {
        var pattern = Pattern.compile("\"" + fieldName + "\"\\s*:\\s*\"((?:[^\\\\\"]|\\\\.)*)\"");
        var matcher = pattern.matcher(json);
        if (matcher.find()) {
            var value = matcher.group(1);
            return value.replace("\\\"", "\"").replace("\\n", "\n").replace("\\\\", "\\");
        }
        return null;
    }

    public void testConstantReferenceNavigation() {
        myFixture.configureByFile("syntax/valid/scalars/typed_constants.stvn");
        myFixture.doHighlighting();

        var text = myFixture.getEditor().getDocument().getText();
        var bodyIdx = text.indexOf(":body");
        var constUsageIdx = text.indexOf("#MAX_RETRY", bodyIdx);
        myFixture.getEditor().getCaretModel().moveToOffset(constUsageIdx);

        var constRef = myFixture.getReferenceAtCaretPosition();
        assertNotNull("Constant reference for #MAX_RETRY not found", constRef);
        var resolvedConst = constRef.resolve();
        assertNotNull("Could not resolve constant reference for #MAX_RETRY", resolvedConst);
        assertTrue("Resolved constant is not a ValueKeyword", resolvedConst instanceof ValueKeyword);
        assertEquals("#MAX_RETRY", resolvedConst.getText());
        assertTrue("Parent is not ConstantDefinition", resolvedConst.getParent() instanceof org.stvnadore.psi.ConstantDefinition);
    }

    public void testUhohEightAryCollisionTupleDiagnosticsAndInlays() {
        var psiFile = myFixture.configureByText(
            "uhoh_test.stvn",
            """
            {
              :defs {
                #Some  :Int 1
                #None  :Int 2
                #Left  :Int 3
                #Right :Int 4
                #TRUE  :Int 5
                #FALSE :Int 6
                #True  :Int 7
                #False :Int 8
              }
              :type :Tuple(
                :Int
                :Int
                :Int
                :Int
                :Int
                :Int
                :Int
                :Int
              )
              :body (
                #Some
                #None
                #Left
                #Right
                #TRUE
                #FALSE
                #True
                #False
              )
            }
            """
        );

        // 1. Assert 0 error highlights
        var highlights = myFixture.doHighlighting();
        for (var info : highlights) {
            if (info.getSeverity().equals(HighlightSeverity.ERROR)) {
                fail("Unexpected error in uhoh_test.stvn: " + info.getDescription());
            }
        }

        // 2. Assert navigation on #Some, #Left, #TRUE
        var text = psiFile.getText();
        var bodyIdx = text.indexOf(":body");

        var someIdx = text.indexOf("#Some", bodyIdx);
        myFixture.getEditor().getCaretModel().moveToOffset(someIdx);
        var someRef = myFixture.getReferenceAtCaretPosition();
        assertNotNull("Reference for #Some in body must exist", someRef);
        var resolvedSome = someRef.resolve();
        assertNotNull("Could not resolve #Some reference", resolvedSome);
        assertTrue("Resolved #Some is not a ValueKeyword", resolvedSome instanceof ValueKeyword);
        assertEquals("#Some", resolvedSome.getText());
        assertTrue("Parent is not ConstantDefinition", resolvedSome.getParent() instanceof org.stvnadore.psi.ConstantDefinition);

        var leftIdx = text.indexOf("#Left", bodyIdx);
        myFixture.getEditor().getCaretModel().moveToOffset(leftIdx);
        var leftRef = myFixture.getReferenceAtCaretPosition();
        assertNotNull("Reference for #Left in body must exist", leftRef);
        var resolvedLeft = leftRef.resolve();
        assertNotNull("Could not resolve #Left reference", resolvedLeft);
        assertTrue("Resolved #Left is not a ValueKeyword", resolvedLeft instanceof ValueKeyword);
        assertEquals("#Left", resolvedLeft.getText());
        assertTrue("Parent is not ConstantDefinition", resolvedLeft.getParent() instanceof org.stvnadore.psi.ConstantDefinition);

        var trueIdx = text.indexOf("#TRUE", bodyIdx);
        myFixture.getEditor().getCaretModel().moveToOffset(trueIdx);
        var trueRef = myFixture.getReferenceAtCaretPosition();
        assertNotNull("Reference for #TRUE in body must exist", trueRef);
        var resolvedTrue = trueRef.resolve();
        assertNotNull("Could not resolve #TRUE reference", resolvedTrue);
        assertTrue("Resolved #TRUE is not a ValueKeyword", resolvedTrue instanceof ValueKeyword);
        assertEquals("#TRUE", resolvedTrue.getText());
        assertTrue("Parent is not ConstantDefinition", resolvedTrue.getParent() instanceof org.stvnadore.psi.ConstantDefinition);
    }

    public void testMixedKeywordAndConstantNavigation() {
        var psiFile = myFixture.configureByText(
            "mixed_nav.stvn",
            """
            {
              :defs {
                :Mode :Enum [ #Left #Right ]
                #Left :Int 99
              }
              :type :Tuple( :Mode :Int )
              :body (
                #Left
                #Left
              )
            }
            """
        );

        myFixture.doHighlighting();
        var text = psiFile.getText();
        var bodyIdx = text.indexOf(":body");

        var firstLeftIdx = text.indexOf("#Left", bodyIdx);
        myFixture.getEditor().getCaretModel().moveToOffset(firstLeftIdx);
        var firstRef = myFixture.getReferenceAtCaretPosition();
        assertNotNull("Reference for first #Left must exist", firstRef);
        var resolvedFirst = firstRef.resolve();
        assertNotNull("Could not resolve first #Left reference", resolvedFirst);
        assertTrue("Resolved first #Left parent must be EnumDef", resolvedFirst.getParent() instanceof org.stvnadore.psi.EnumDef);

        var secondLeftIdx = text.indexOf("#Left", firstLeftIdx + 5);
        myFixture.getEditor().getCaretModel().moveToOffset(secondLeftIdx);
        var secondRef = myFixture.getReferenceAtCaretPosition();
        assertNotNull("Reference for second #Left must exist", secondRef);
        var resolvedSecond = secondRef.resolve();
        assertNotNull("Could not resolve second #Left reference", resolvedSecond);
        assertTrue("Resolved second #Left parent must be ConstantDefinition", resolvedSecond.getParent() instanceof org.stvnadore.psi.ConstantDefinition);
    }

    public void testCrossModuleNavigation() {
        // Configure the main file in the test project
        myFixture.configureByFile("syntax/valid/modules/include_legal.stvn_i");
        myFixture.doHighlighting(); // Force initialization of reference contributors

        // 1. Verify include path resolution
        var includeOffset = myFixture.getEditor().getDocument().getText().indexOf("module_a.stvn_di");
        myFixture.getEditor().getCaretModel().moveToOffset(includeOffset);
        var includeRef = myFixture.getReferenceAtCaretPosition();
        assertNotNull("Include reference not found", includeRef);
        var resolvedInclude = includeRef.resolve();
        assertNotNull("Could not resolve include reference", resolvedInclude);
        assertTrue("Resolved element is not a PsiFile", resolvedInclude instanceof com.intellij.psi.PsiFile);
        assertEquals("module_a.stvn_di", ((com.intellij.psi.PsiFile) resolvedInclude).getName());

        // 2. Verify type reference resolution (:TypeA)
        var typeAOffset = myFixture.getEditor().getDocument().getText().indexOf(":TypeA");
        myFixture.getEditor().getCaretModel().moveToOffset(typeAOffset);
        var typeARef = myFixture.getReferenceAtCaretPosition();
        assertNotNull("Type reference for :TypeA not found", typeARef);
        var resolvedTypeA = typeARef.resolve();
        assertNotNull("Could not resolve type reference for :TypeA", resolvedTypeA);
        assertTrue("Resolved type is not a TypeKeyword", resolvedTypeA instanceof TypeKeyword);
        assertEquals("module_a.stvn_di", resolvedTypeA.getContainingFile().getName());

        // 3. Verify aliased type reference resolution (:LocalConflictB resolves locally first)
        var text = myFixture.getEditor().getDocument().getText();
        var conflictDefOffset = text.indexOf(":ConflictTypeB :LocalConflictB");
        var localConflictBOffset = text.indexOf(":LocalConflictB", conflictDefOffset);
        myFixture.getEditor().getCaretModel().moveToOffset(localConflictBOffset);
        var conflictBRef = myFixture.getReferenceAtCaretPosition();
        assertNotNull("Type reference for :LocalConflictB not found", conflictBRef);
        var resolvedConflictB = conflictBRef.resolve();
        assertNotNull("Could not resolve type reference for :LocalConflictB", resolvedConflictB);
        assertTrue("Resolved type is not a TypeKeyword", resolvedConflictB instanceof TypeKeyword);
        assertEquals("include_legal.stvn_i", resolvedConflictB.getContainingFile().getName());
        assertTrue("Resolved type's parent is not UseMapAlias", resolvedConflictB.getParent() instanceof org.stvnadore.psi.UseMapAlias);

        // 4. Verify alias first keyword reference resolution (:ConflictType inside :use mapping resolves remotely)
        var conflictMappingOffset = text.indexOf(":ConflictType ");
        myFixture.getEditor().getCaretModel().moveToOffset(conflictMappingOffset);
        var mappingRef = myFixture.getReferenceAtCaretPosition();
        assertNotNull("Mapping reference not found", mappingRef);
        var resolvedMapping = mappingRef.resolve();
        assertNotNull("Could not resolve mapping reference", resolvedMapping);
        assertTrue("Resolved mapping is not a TypeKeyword", resolvedMapping instanceof TypeKeyword);
        assertEquals("module_b.stvn_di", resolvedMapping.getContainingFile().getName());
        assertEquals(":ConflictType", resolvedMapping.getText());

        // 5. Verify declaration isolation: RHS keyword of a use_map_alias should not return any references
        var aliasRhsOffset = text.indexOf(":LocalConflictB");
        myFixture.getEditor().getCaretModel().moveToOffset(aliasRhsOffset);
        var aliasRhsRef = myFixture.getReferenceAtCaretPosition();
        assertNull("RHS keyword should not have a reference (declaration isolation)", aliasRhsRef);

        // 6. Verify asymmetric eviction navigation using include_asymmetric_eviction.stvn_i
        myFixture.configureByFile("syntax/valid/modules/include_asymmetric_eviction.stvn_i");
        myFixture.doHighlighting();
        var textAsym = myFixture.getEditor().getDocument().getText();

        // 6a. :AliasedType (usage) resolves locally to RHS keyword `:AliasedType`
        var asymTupleOffset = textAsym.indexOf(":type :Tuple");
        var aliasedTypeOffset = textAsym.indexOf(":AliasedType", asymTupleOffset);
        myFixture.getEditor().getCaretModel().moveToOffset(aliasedTypeOffset);
        var aliasedTypeRef = myFixture.getReferenceAtCaretPosition();
        assertNotNull("Type reference for :AliasedType not found", aliasedTypeRef);
        var resolvedAliasedType = aliasedTypeRef.resolve();
        assertNotNull("Could not resolve :AliasedType", resolvedAliasedType);
        assertEquals("include_asymmetric_eviction.stvn_i", resolvedAliasedType.getContainingFile().getName());
        assertTrue("Parent should be UseMapAlias", resolvedAliasedType.getParent() instanceof org.stvnadore.psi.UseMapAlias);

        // 6b. LHS keyword `:ConflictType` in mapping resolves to remote definition in module_asym_a.stvn_di
        var asymLhsOffset = textAsym.indexOf(":ConflictType ");
        myFixture.getEditor().getCaretModel().moveToOffset(asymLhsOffset);
        var asymLhsRef = myFixture.getReferenceAtCaretPosition();
        assertNotNull("LHS mapping reference not found", asymLhsRef);
        var resolvedAsymLhs = asymLhsRef.resolve();
        assertNotNull("Could not resolve LHS mapping reference", resolvedAsymLhs);
        assertEquals("module_asym_a.stvn_di", resolvedAsymLhs.getContainingFile().getName());
        assertEquals(":ConflictType", resolvedAsymLhs.getText());

        // 6c. :ConflictType (usage in :Tuple) resolves to remote definition in module_asym_b.stvn_di (eviction wins)
        var asymUsageOffset = textAsym.indexOf(":ConflictType", asymTupleOffset);
        myFixture.getEditor().getCaretModel().moveToOffset(asymUsageOffset);
        var asymUsageRef = myFixture.getReferenceAtCaretPosition();
        assertNotNull("Type reference for :ConflictType usage not found", asymUsageRef);
        var resolvedAsymUsage = asymUsageRef.resolve();
        assertNotNull("Could not resolve :ConflictType usage", resolvedAsymUsage);
        assertEquals("module_asym_b.stvn_di", resolvedAsymUsage.getContainingFile().getName());
        assertEquals(":ConflictType", resolvedAsymUsage.getText());

        // 7. Verify dual eviction null resolution outcome using include_dual_eviction_unresolved.stvn_i
        myFixture.configureByFile("syntax/invalid/modules/include_dual_eviction_unresolved.stvn_i");
        myFixture.doHighlighting();
        var textDual = myFixture.getEditor().getDocument().getText();

        // :ConflictType (usage in :type) should resolve to null (evicted / colliding)
        var typeEntryOffset = textDual.indexOf(":type :ConflictType");
        var dualUsageOffset = textDual.indexOf(":ConflictType", typeEntryOffset);
        myFixture.getEditor().getCaretModel().moveToOffset(dualUsageOffset);
        var dualUsageRef = myFixture.getReferenceAtCaretPosition();
        assertNotNull("Type reference for colliding :ConflictType usage not found", dualUsageRef);
        var resolvedDualUsage = dualUsageRef.resolve();
        assertNull("Colliding usage should resolve to null", resolvedDualUsage);
    }

    public void testFindUsagesAcrossModules() {
        myFixture.configureByFile("syntax/valid/modules/include_legal.stvn_i");
        myFixture.doHighlighting();

        var text = myFixture.getEditor().getDocument().getText();

        // 1. Verify usage search for ':TypeA' defined in module_a.stvn_di
        var typeAOffset = text.indexOf(":TypeA");
        myFixture.getEditor().getCaretModel().moveToOffset(typeAOffset);
        var typeARef = myFixture.getReferenceAtCaretPosition();
        assertNotNull("Type reference for :TypeA not found", typeARef);
        var resolvedTypeA = typeARef.resolve();
        assertNotNull("Could not resolve :TypeA", resolvedTypeA);

        var typeAUsages = myFixture.findUsages(resolvedTypeA);
        assertEquals("Expected exactly 1 usage for :TypeA", 1, typeAUsages.size());

        // 2. Verify usage search for ':TypeB' defined in module_b.stvn_di
        var typeBOffset = text.indexOf(":TypeB");
        myFixture.getEditor().getCaretModel().moveToOffset(typeBOffset);
        var typeBRef = myFixture.getReferenceAtCaretPosition();
        assertNotNull("Type reference for :TypeB not found", typeBRef);
        var resolvedTypeB = typeBRef.resolve();
        assertNotNull("Could not resolve :TypeB", resolvedTypeB);

        var typeBUsages = myFixture.findUsages(resolvedTypeB);
        assertEquals("Expected exactly 1 usage for :TypeB", 1, typeBUsages.size());

        // 3. Verify usage search for ':LocalConflictB' (introduced via local RHS :use alias)
        var conflictBOffset = text.indexOf(":LocalConflictB");
        myFixture.getEditor().getCaretModel().moveToOffset(conflictBOffset);
        var declarationElement = myFixture.getElementAtCaret();
        assertNotNull("Declaration element not found at offset", declarationElement);

        var conflictBUsages = myFixture.findUsages(declarationElement);
        assertEquals("Expected exactly 1 usage for :LocalConflictB", 1, conflictBUsages.size());
    }

    public void testTypeInlayHints() {
      //intentional use of :Uid before it is defined, demonstrating eventual resolution (not forced order resolution)
      myFixture.configureByText(
            "dummy.stvn",
            """
                {
                  :defs {
                    :LId :UId
                    :UId :String
                  }
                  :type :Tuple( :LId :Int )
                  :body ( "user123"<hint text=":LId (-> :UId -> :String)"/> 42<hint text=":Int"/> )<hint text=":Tuple( :LId :Int )"/>
                }
                """);
        myFixture.testInlays(
                inlay -> {
                  var renderer = inlay.getRenderer();
                  try {
                    var getPresentationList = renderer.getClass().getMethod("getPresentationList");
                    var presentationList = getPresentationList.invoke(renderer);
                    if (presentationList != null) {
                      var getEntries = presentationList.getClass().getMethod("getEntries");
                      var entries = (Object[]) getEntries.invoke(presentationList);
                      if (entries != null && entries.length > 0) {
                        var sb = new StringBuilder();
                        for (var entry : entries) {
                          var getText = entry.getClass().getMethod("getText");
                          var text = (String) getText.invoke(entry);
                          if (text != null) {
                            sb.append(text);
                          }
                        }
                        return sb.toString();
                      }
                    }
                  } catch (Exception e) {
                    // Fallback
                  }
                  return renderer.toString();
                },
                inlay -> true
        );
    }

    public void testCrossModuleTypeInlayHints() {
        myFixture.configureByText(
            "include_legal_hints.stvn_i",
            """
                {
                  :meta {
                    #name "include_legal_hints"
                    #kind #BODY_INCLUDE
                  }
                  :defs {
                    :include [
                      "syntax/valid/modules/module_a.stvn_di"
                      "syntax/valid/modules/module_b.stvn_di"
                    ]
                    :use [
                      :org/example/mod_b {
                        :ConflictType :ConflictTypeB
                      }
                    ]
                  }
                  :type :Tuple( :TypeA :TypeB :ConflictType :ConflictTypeB )
                  :body ( 42<hint text=":TypeA (-> :Int)"/> "hello"<hint text=":TypeB (-> :String)"/> 100<hint text=":ConflictType (-> :Int)"/> "world"<hint text=":ConflictTypeB (-> :org/example/mod_b/ConflictType -> :String)"/> )<hint text=":Tuple( :TypeA :TypeB :ConflictType :org/example/mod_b/ConflictType )"/>
                }
                """);
        myFixture.testInlays(
                inlay -> {
                  var renderer = inlay.getRenderer();
                  try {
                    var getPresentationList = renderer.getClass().getMethod("getPresentationList");
                    var presentationList = getPresentationList.invoke(renderer);
                    if (presentationList != null) {
                      var getEntries = presentationList.getClass().getMethod("getEntries");
                      var entries = (Object[]) getEntries.invoke(presentationList);
                      if (entries != null && entries.length > 0) {
                        var sb = new StringBuilder();
                        for (var entry : entries) {
                          var getText = entry.getClass().getMethod("getText");
                          var text = (String) getText.invoke(entry);
                          if (text != null) {
                            sb.append(text);
                          }
                        }
                        return sb.toString();
                      }
                    }
                  } catch (Exception e) {
                    // Fallback
                  }
                  return renderer.toString();
                },
                inlay -> true
        );
    }

    private void runInlayVerification() {
        myFixture.testInlays(
                inlay -> {
                  var renderer = inlay.getRenderer();
                  try {
                    var getPresentationList = renderer.getClass().getMethod("getPresentationList");
                    var presentationList = getPresentationList.invoke(renderer);
                    if (presentationList != null) {
                      var getEntries = presentationList.getClass().getMethod("getEntries");
                      var entries = (Object[]) getEntries.invoke(presentationList);
                      if (entries != null && entries.length > 0) {
                        var sb = new StringBuilder();
                        for (var entry : entries) {
                          var getText = entry.getClass().getMethod("getText");
                          var text = (String) getText.invoke(entry);
                          if (text != null) {
                            sb.append(text);
                          }
                        }
                        return sb.toString();
                      }
                    }
                  } catch (Exception e) {
                    // Fallback to legacy PresentationRenderer
                    try {
                      var getPresentation = renderer.getClass().getMethod("getPresentation");
                      var presentation = getPresentation.invoke(renderer);
                      if (presentation != null) {
                        var getText = presentation.getClass().getMethod("getText");
                        var text = (String) getText.invoke(presentation);
                        if (text != null) {
                          return text;
                        }
                      }
                    } catch (Exception ex) {
                      // Fallback
                    }
                  }
                  return renderer.toString();
                },
                inlay -> true
        );
    }

    private void setUseLongFormSumTypes(boolean value) {
        var settings = StvnSettings.getInstance(getProject());
        settings.getState().useLongFormSumTypes = value;
    }

    public void testEitherTypeInlayHints() {
        // 1. Assert short form settings (false)
        setUseLongFormSumTypes(false);
        myFixture.configureByText(
            "either_hints_short.stvn",
            """
                {
                  :type :Tuple( :Either( :Int :String ) :Either( :Boolean :Float ) :Either( :String :Int ) )
                  :body ( #Left -105<hint text=":Either( :Int :String ) #L"/> #R 3.14<hint text=":Either( :Boolean :Float ) #R"/> 42<hint text=":Either( :String :Int ) [#R]"/> )<hint text=":Tuple( :Either( :Int :String ) :Either( :Boolean :Float ) :Either( :String :Int ) )"/>
                }
                """);
        runInlayVerification();

        // 2. Assert long form settings (true)
        setUseLongFormSumTypes(true);
        myFixture.configureByText(
            "either_hints_long.stvn",
            """
                {
                  :type :Tuple( :Either( :Int :String ) :Either( :Boolean :Float ) :Either( :String :Int ) )
                  :body ( #Left -105<hint text=":Either( :Int :String ) #Left"/> #R 3.14<hint text=":Either( :Boolean :Float ) #Right"/> 42<hint text=":Either( :String :Int ) [#Right]"/> )<hint text=":Tuple( :Either( :Int :String ) :Either( :Boolean :Float ) :Either( :String :Int ) )"/>
                }
                """);
        runInlayVerification();
    }

    public void testOptionAndUnionTypeInlayHints() {
        // 1. Assert short form settings (false)
        setUseLongFormSumTypes(false);
        myFixture.configureByText(
            "option_union_hints_short.stvn",
            """
                {
                  :defs {
                    :TypeA :Int
                    :TypeB :String
                  }
                  :type :Tuple( :Option( :Int ) :Option( :String ) :Union( :TypeA :TypeB ) :Union( :TypeA :TypeB ) )
                  :body ( 42<hint text=":Option( :Int ) [#S]"/> #None<hint text=":Option( :String ) #N"/> 100<hint text=":Union( :TypeA :TypeB ) [#1]"/> "world"<hint text=":Union( :TypeA :TypeB ) [#2]"/> )<hint text=":Tuple( :Option( :Int ) :Option( :String ) :Union( :TypeA :TypeB ) :Union( :TypeA :TypeB ) )"/>
                }
                """);
        runInlayVerification();

        // 2. Assert long form settings (true)
        setUseLongFormSumTypes(true);
        myFixture.configureByText(
            "option_union_hints_long.stvn",
            """
                {
                  :defs {
                    :TypeA :Int
                    :TypeB :String
                  }
                  :type :Tuple( :Option( :Int ) :Option( :String ) :Union( :TypeA :TypeB ) :Union( :TypeA :TypeB ) )
                  :body ( 42<hint text=":Option( :Int ) [#Some]"/> #None<hint text=":Option( :String ) #None"/> 100<hint text=":Union( :TypeA :TypeB ) [#1]"/> "world"<hint text=":Union( :TypeA :TypeB ) [#2]"/> )<hint text=":Tuple( :Option( :Int ) :Option( :String ) :Union( :TypeA :TypeB ) :Union( :TypeA :TypeB ) )"/>
                }
                """);
        runInlayVerification();
    }

    public void testHoverDocumentationForTypeAlias() {
        myFixture.configureByText("test.stvn",
            "{\n" +
            "  :defs {\n" +
            "    :Payload :Seq( :Int32 )\n" +
            "  }\n" +
            "  :type :Payload\n" +
            "  :body [ 1 2 3 ]\n" +
            "}"
        );
        
        var text = myFixture.getEditor().getDocument().getText();
        var offset = text.lastIndexOf(":Payload");
        myFixture.getEditor().getCaretModel().moveToOffset(offset);
        
        var ref = myFixture.getReferenceAtCaretPosition();
        assertNotNull("Type reference not found", ref);
        var resolved = ref.resolve();
        assertNotNull("Could not resolve reference", resolved);
        
        var originalElement = myFixture.getFile().findElementAt(offset);
        assertNotNull(originalElement);
        
        var provider = new org.stvnadore.plugin.documentation.StvnDocumentationProvider();
        var doc = provider.generateDoc(resolved, originalElement);
        assertNotNull("HTML documentation is null", doc);
        assertTrue("HTML does not contain Type Alias", doc.contains("Type Alias:</b> :Payload"));
        assertTrue("HTML does not contain Underlying Structure", doc.contains("Underlying Structure:</b> :Seq( :Int32 )"));
        
        var quickInfo = provider.getQuickNavigateInfo(resolved, originalElement);
        assertNotNull("Quick navigate info is null", quickInfo);
        assertEquals("Type Alias: :Payload", quickInfo);
    }

    public void testHoverDocumentationForValueToken() {
        myFixture.configureByText("test.stvn",
            "{\n" +
            "  :type :Seq( :Int )\n" +
            "  :body [ 42 ]\n" +
            "}"
        );
        
        var text = myFixture.getEditor().getDocument().getText();
        var offset = text.indexOf("42");
        var element = myFixture.getFile().findElementAt(offset);
        assertNotNull(element);
        
        var provider = new org.stvnadore.plugin.documentation.StvnDocumentationProvider();
        var doc = provider.generateDoc(element, element);
        assertNotNull("HTML documentation is null", doc);
        assertTrue("HTML does not contain Value Type", doc.contains("Value Type:</b> :Int"));
        assertTrue("HTML does not contain Expression", doc.contains("Expression:</b> 42"));
        
        var quickInfo = provider.getQuickNavigateInfo(element, element);
        assertNotNull("Quick navigate info is null", quickInfo);
        assertEquals("Value Type: :Int", quickInfo);
    }

    public void testCustomDocumentationElementForBodyValue() {
        myFixture.configureByText("test.stvn",
            "{\n" +
            "  :type :Int\n" +
            "  :body 42\n" +
            "}"
        );

        var text = myFixture.getEditor().getDocument().getText();
        var offset = text.indexOf("42");
        var element = myFixture.getFile().findElementAt(offset);
        assertNotNull(element);

        var provider = new org.stvnadore.plugin.documentation.StvnDocumentationProvider();
        var customElement = provider.getCustomDocumentationElement(
            myFixture.getEditor(),
            myFixture.getFile(),
            element,
            offset
        );

        assertNotNull("Custom documentation element is null", customElement);
        assertTrue("Custom documentation element is not an instance of Value", customElement instanceof Value);
        assertEquals("42", customElement.getText());
    }

    public void testHoverDocumentationWithSuffixes() {
        myFixture.configureByText(
            "suffix_hover_test.stvn",
            """
            {
              :defs {
                :TypeA :Int
                :TypeB :String
              }
              :type :Tuple( :Either( :Int :String ) :Union( :TypeA :TypeB ) )
              :body ( #Left -105 100 )
            }
            """
        );

        var text = myFixture.getEditor().getDocument().getText();
        var eitherOffset = text.indexOf("#Left");
        var unionOffset = text.indexOf("100");
        var eitherElement = myFixture.getFile().findElementAt(eitherOffset);
        var unionElement = myFixture.getFile().findElementAt(unionOffset);
        assertNotNull(eitherElement);
        assertNotNull(unionElement);

        var provider = new org.stvnadore.plugin.documentation.StvnDocumentationProvider();

        // 1. Validate with useLongFormSumTypes = false (Short Form)
        setUseLongFormSumTypes(false);
        var docEitherShort = provider.generateDoc(eitherElement, eitherElement);
        var docUnionShort = provider.generateDoc(unionElement, unionElement);

        assertNotNull(docEitherShort);
        assertTrue("Expected Either short suffix: " + docEitherShort, docEitherShort.contains("Value Type:</b> :Either( :Int :String ) #L"));
        assertNotNull(docUnionShort);
        assertTrue("Expected Union branch suffix: " + docUnionShort, docUnionShort.contains("Value Type:</b> :Union( :TypeA :TypeB ) [#1]"));

        // 2. Validate with useLongFormSumTypes = true (Long Form)
        setUseLongFormSumTypes(true);
        var docEitherLong = provider.generateDoc(eitherElement, eitherElement);
        var docUnionLong = provider.generateDoc(unionElement, unionElement);

        assertNotNull(docEitherLong);
        assertTrue("Expected Either long suffix: " + docEitherLong, docEitherLong.contains("Value Type:</b> :Either( :Int :String ) #Left"));
        assertNotNull(docUnionLong);
        assertTrue("Expected Union branch suffix to remain identical: " + docUnionLong, docUnionLong.contains("Value Type:</b> :Union( :TypeA :TypeB ) [#1]"));
    }

    public void testIconResourceLoading() {
        var icons = java.util.List.of(
            org.stvnadore.plugin.icons.StvnIcons.STVN,
            org.stvnadore.plugin.icons.StvnIcons.STVN_D,
            org.stvnadore.plugin.icons.StvnIcons.STVN_I,
            org.stvnadore.plugin.icons.StvnIcons.STVN_DI,
            org.stvnadore.plugin.icons.StvnIcons.STVN_B,
            org.stvnadore.plugin.icons.StvnIcons.STVN_BD,
            org.stvnadore.plugin.icons.StvnIcons.STVN_CAS,
            org.stvnadore.plugin.icons.StvnIcons.STVN_IR
        );
        for (var icon : icons) {
            assertNotNull("STVN icon resource handle must not be null", icon);
            assertTrue("STVN icon width must be greater than zero", icon.getIconWidth() > 0);
            assertTrue("STVN icon height must be greater than zero", icon.getIconHeight() > 0);
        }
    }

    public void testNonEmptyConstraintTargeting() {
        myFixture.configureByText(
            "nonempty_torture.stvn",
            """
            {
              :defs {
                :NonEmptySeq    { #minSize 1 } :Seq( :Int )
                :NonEmptySet    { #minSize 1 } :Set( :Int )
                :NonEmptyMap    { #minSize 1 } :Map( :Int :String )
                :NonEmptyInvMap { #invertible #minSize 1 } :Map( :Int :String )
              }
              :type :Tuple(
                :NonEmptySeq
                :NonEmptySet
                :NonEmptyMap
                :NonEmptyInvMap
              )
              :body ( [] [] {} {} )
            }
            """
        );

        var highlights = myFixture.doHighlighting();
        var errorCount = 0;
        var text = myFixture.getEditor().getDocument().getText();

        for (var info : highlights) {
            if (info.getSeverity().equals(HighlightSeverity.ERROR)) {
                var description = info.getDescription();
                if (description != null && description.contains("is marked as non-empty") && description.contains("but contains no elements")) {
                    errorCount++;
                    var startOffset = info.getStartOffset();
                    var endOffset = info.getEndOffset();
                    var matchedText = text.substring(startOffset, endOffset);
                    
                    // Assert the range matches the full empty array or empty map delimiter pair, NOT a single closing delimiter or parent tuple bounds.
                    assertTrue("Offending range must target full empty array/map delimiter pair ('[]' or '{}'), got: " + matchedText,
                            matchedText.equals("[]") || matchedText.equals("{}"));
                }
            }
        }
        assertEquals("Expected exactly 4 non-empty violations (SeqNonEmpty, SetNonEmpty, MapNonEmpty, MapInvNonEmpty)", 4, errorCount);
    }

    private void assertRootInlayHints(String code) {
        myFixture.configureByText("dummy.stvn", code);
        myFixture.testInlays(
            inlay -> {
              var renderer = inlay.getRenderer();
              try {
                var getPresentationList = renderer.getClass().getMethod("getPresentationList");
                var presentationList = getPresentationList.invoke(renderer);
                if (presentationList != null) {
                  var getEntries = presentationList.getClass().getMethod("getEntries");
                  var entries = (Object[]) getEntries.invoke(presentationList);
                  if (entries != null && entries.length > 0) {
                    var sb = new StringBuilder();
                    for (var entry : entries) {
                      var getText = entry.getClass().getMethod("getText");
                      var text = (String) getText.invoke(entry);
                      if (text != null) {
                        sb.append(text);
                      }
                    }
                    return sb.toString();
                  }
                }
              } catch (Exception e) {
                // Fallback
              }
              return renderer.toString();
            },
            inlay -> true
        );
    }

    public void testUniversalRootTypeInlayHints() {
        // 1. Root Tuple
        assertRootInlayHints("""
            {
              :type :Tuple( :Int :String )
              :body ( 42<hint text=":Int"/> "hello"<hint text=":String"/> )<hint text=":Tuple( :Int :String )"/>
            }
            """);

        // 2. Root Primitive
        assertRootInlayHints("""
            {
              :type :Int
              :body 100<hint text=":Int"/>
            }
            """);

        // 3. Root Open Collection (Seq)
        assertRootInlayHints("""
            {
              :type :Seq( :Int )
              :body [ 1<hint text=":Int"/> 2<hint text=":Int"/> 3<hint text=":Int"/> ]<hint text=":Seq( :Int )"/>
            }
            """);

        // 4. Root Custom Type Alias
        assertRootInlayHints("""
            {
              :defs {
                :MyAlias :Tuple( :Int :String )
              }
              :type :MyAlias
              :body ( 42<hint text=":Int"/> "hello"<hint text=":String"/> )<hint text=":MyAlias"/>
            }
            """);
    }

    public void testMapDuplicateKeyValidation() {
        myFixture.configureByText(
            "map_duplicate_key_torture.stvn",
            """
            {
              :defs {
                :use [ :org/stvnadore/prelude { #strip } ]
                :NonEmptyMap    { #minSize 1 } :Map(:UuidLowerCase :String)
                :NonEmptyInvMap { #invertible #minSize 1 } :Map(:String :Int)
              }
              :type :Tuple(
                      :NonEmptyMap
                      :NonEmptyInvMap)
              :body (
                {
                  ["12345678-1234-1234-1234-123456789012" "A"]
                  ["12345678-1234-1234-1234-123456789012" "B"]
                }
                {
                  ["1" 2]
                  ["1" 3]
                }
              )
            }
            """
        );

        var highlights = myFixture.doHighlighting();
        var errorCount = 0;
        var text = myFixture.getEditor().getDocument().getText();

        var foundUuidError = false;
        var foundOneError = false;

        for (var info : highlights) {
            if (info.getSeverity().equals(HighlightSeverity.ERROR)) {
                var description = info.getDescription();
                if (description != null && description.contains("Duplicate map key detected")) {
                    errorCount++;
                    var startOffset = info.getStartOffset();
                    var endOffset = info.getEndOffset();
                    var matchedText = text.substring(startOffset, endOffset);
                    System.out.println("Duplicate Key Violation range: " + startOffset + "-" + endOffset + " text: " + matchedText);
                    
                    if (description.equals(StvnDiagnosticFormatter.formatCore("Duplicate map key detected: '12345678-1234-1234-1234-123456789012'", "DUPLICATE_MAP_KEY"))) {
                        foundUuidError = true;
                        assertEquals("\"12345678-1234-1234-1234-123456789012\"", matchedText);
                    } else if (description.equals(StvnDiagnosticFormatter.formatCore("Duplicate map key detected: '1'", "DUPLICATE_MAP_KEY"))) {
                        foundOneError = true;
                        assertEquals("\"1\"", matchedText);
                    }
                }
            }
        }
        assertTrue("Expected duplicate map key error for UUID", foundUuidError);
        assertTrue("Expected duplicate map key error for '1'", foundOneError);
        assertEquals("Expected exactly 2 duplicate key violations", 2, errorCount);
    }

    public void testNestedSumTypeInference() {
        setUseLongFormSumTypes(true);
        var cleanText = """
                {
                  :type :Seq(:Option(:Either(:String :Option(:Either(:String :Float)))))
                  :body [
                    // =========================================================================
                    // EXPLICITLY TAGGED PERMUTATIONS (The baseline syntax paths)
                    // =========================================================================

                    #None                                              //Explicit case 1
                    #Some #Left "Explicit Outer Left"                  //Explicit case 2
                    #Some #Right #None                                 //Explicit case 3
                    #Some #Right #Some #Left "Explicit Inner Left"     //Explicit case 4
                    #Some #Right #Some #Right 3.14159                  //Explicit case 5

                    // =========================================================================
                    // VALID SPEC-COMPLIANT INFERENCE PATHWAYS (Asymmetric Happy-Paths)
                    // =========================================================================

                    // Path A: Partially Inferred Inner Empty - above Explicit case 3
                    #Right #None

                    // Path B: Total Fall-Through Inference (The Only Deep Leaf Path Allowed) - Explicit 5
                    2.71828
                  ]
                }
                """;
        myFixture.configureByText("sum_type_torture_clean.stvn", cleanText);
        var highlights = myFixture.doHighlighting();
        var errors = new ArrayList<HighlightInfo>();
        for (var info : highlights) {
            if (info.getSeverity().equals(HighlightSeverity.ERROR)) {
                errors.add(info);
            }
        }
        assertEquals("Expected no highlighting errors, but found: " + errors, 0, errors.size());

        var hintText = """
                {
                  :type :Seq(:Option(:Either(:String :Option(:Either(:String :Float)))))
                  :body [
                    // =========================================================================
                    // EXPLICITLY TAGGED PERMUTATIONS (The baseline syntax paths)
                    // =========================================================================

                    #None<hint text=":Option( :Either( :String :Option( :Either( :String :Float ) ) ) ) #None"/>                                              //Explicit case 1
                    #Some #Left "Explicit Outer Left"<hint text=":Option( :Either( :String :Option( :Either( :String :Float ) ) ) ) #Some #Left"/>                  //Explicit case 2
                    #Some #Right #None<hint text=":Option( :Either( :String :Option( :Either( :String :Float ) ) ) ) #Some #Right #None"/>                                 //Explicit case 3
                    #Some #Right #Some #Left "Explicit Inner Left"<hint text=":Option( :Either( :String :Option( :Either( :String :Float ) ) ) ) #Some #Right #Some #Left"/>     //Explicit case 4
                    #Some #Right #Some #Right 3.14159<hint text=":Option( :Either( :String :Option( :Either( :String :Float ) ) ) ) #Some #Right #Some #Right"/>                  //Explicit case 5

                    // =========================================================================
                    // VALID SPEC-COMPLIANT INFERENCE PATHWAYS (Asymmetric Happy-Paths)
                    // =========================================================================

                    // Path A: Partially Inferred Inner Empty - above Explicit case 3
                    #Right #None<hint text=":Option( :Either( :String :Option( :Either( :String :Float ) ) ) ) [#Some] #Right #None"/>

                    // Path B: Total Fall-Through Inference (The Only Deep Leaf Path Allowed) - Explicit 5
                    2.71828<hint text=":Option( :Either( :String :Option( :Either( :String :Float ) ) ) ) [#Some] [#Right] [#Some] [#Right]"/>
                  ]<hint text=":Seq( :Option( :Either( :String :Option( :Either( :String :Float ) ) ) ) )"/>
                }
                """;
        myFixture.configureByText("sum_type_torture_hints.stvn", hintText);
        runInlayVerification();
    }

    public void testInterleavedSumTypeInference() {
        setUseLongFormSumTypes(true);
        var cleanText = """
                {
                  :type :Seq(:Option(:Either(:String :Seq(:Option(:Either(:String :Float))))))
                  :body [
                    [ 2.71828 ]
                  ]
                }
                """;
        myFixture.configureByText("sum_type_interleaved_clean.stvn", cleanText);
        var highlights = myFixture.doHighlighting();
        var errors = new ArrayList<HighlightInfo>();
        for (var info : highlights) {
            if (info.getSeverity().equals(HighlightSeverity.ERROR)) {
                errors.add(info);
            }
        }
        assertEquals("Expected no highlighting errors, but found: " + errors, 0, errors.size());

        var hintText = """
                {
                  :type :Seq(:Option(:Either(:String :Seq(:Option(:Either(:String :Float))))))
                  :body [
                    [ 2.71828<hint text=":Option( :Either( :String :Float ) ) [#Some] [#Right]"/> ]<hint text=":Option( :Either( :String :Seq( :Option( :Either( :String :Float ) ) ) ) ) [#Some] [#Right]"/>
                  ]<hint text=":Seq( :Option( :Either( :String :Seq( :Option( :Either( :String :Float ) ) ) ) ) )"/>
                }
                """;
        myFixture.configureByText("sum_type_interleaved_hints.stvn", hintText);
        runInlayVerification();
    }

    public void testVariantStyleInspection() {
        myFixture.enableInspections(new org.stvnadore.plugin.validation.StvnVariantStyleInspection());
        var projSettings = StvnProjectSettings.getInstance(getProject());
        projSettings.getState().enableRedundantTagInspection = true;
        projSettings.getState().enableFormDiscrepancyInspection = true;
        projSettings.getState().preferImpliedSumTypes = true;

        // 1. Warning A (Redundant Tag Option #Some) and quick-fix
        var text1 = """
                {
                  :type :Option(:Int)
                  :body #Some 123
                }
                """;
        myFixture.configureByText("redundant_option.stvn", text1);
        var caretOffset1 = text1.indexOf("#Some");
        myFixture.getEditor().getCaretModel().moveToOffset(caretOffset1);
        myFixture.doHighlighting();
        var actions1 = myFixture.filterAvailableIntentions("Remove redundant tag");
        assertFalse("Expected Remove redundant tag quick-fix to be available", actions1.isEmpty());
        myFixture.launchAction(actions1.get(0));
        myFixture.checkResult("""
                {
                  :type :Option(:Int)
                  :body 123
                }
                """);

        // 2. Warning A (Redundant Tag Either #Right) and quick-fix
        var text2 = """
                {
                  :type :Either(:Int :String)
                  :body #Right "hello"
                }
                """;
        myFixture.configureByText("redundant_either.stvn", text2);
        var caretOffset2 = text2.indexOf("#Right");
        myFixture.getEditor().getCaretModel().moveToOffset(caretOffset2);
        myFixture.doHighlighting();
        var actions2 = myFixture.filterAvailableIntentions("Remove redundant tag");
        assertFalse("Expected Remove redundant tag quick-fix to be available", actions2.isEmpty());
        myFixture.launchAction(actions2.get(0));
        myFixture.checkResult("""
                {
                  :type :Either(:Int :String)
                  :body "hello"
                }
                """);

        // 3. Warning B (Form Discrepancy short to long) and quick-fix
        setUseLongFormSumTypes(true);
        var text3 = """
                {
                  :type :Option(:Int)
                  :body #S 123
                }
                """;
        myFixture.configureByText("form_option_to_long.stvn", text3);
        var caretOffset3 = text3.indexOf("#S");
        myFixture.getEditor().getCaretModel().moveToOffset(caretOffset3);
        myFixture.doHighlighting();
        var actions3 = myFixture.filterAvailableIntentions("Change tag to #Some");
        assertFalse("Expected Change tag to #Some quick-fix to be available", actions3.isEmpty());
        myFixture.launchAction(actions3.get(0));
        myFixture.checkResult("""
                {
                  :type :Option(:Int)
                  :body #Some 123
                }
                """);

        // 4. Warning B (Form Discrepancy long to short) and quick-fix
        setUseLongFormSumTypes(false);
        var text4 = """
                {
                  :type :Option(:Int)
                  :body #Some 123
                }
                """;
        myFixture.configureByText("form_option_to_short.stvn", text4);
        var caretOffset4 = text4.indexOf("#Some");
        myFixture.getEditor().getCaretModel().moveToOffset(caretOffset4);
        myFixture.doHighlighting();
        var actions4 = myFixture.filterAvailableIntentions("Change tag to #S");
        assertFalse("Expected Change tag to #S quick-fix to be available", actions4.isEmpty());
        myFixture.launchAction(actions4.get(0));
        myFixture.checkResult("""
                {
                  :type :Option(:Int)
                  :body #S 123
                }
                """);

        // 5. Non-redundant nested option (avoiding ambiguity)
        var text5 = """
                {
                  :type :Option(:Option(:Int))
                  :body #Some #None
                }
                """;
        myFixture.configureByText("non_redundant_nested.stvn", text5);
        var caretOffset5 = text5.indexOf("#Some");
        myFixture.getEditor().getCaretModel().moveToOffset(caretOffset5);
        myFixture.doHighlighting();
        var actions5 = myFixture.filterAvailableIntentions("Remove redundant tag");
        assertTrue("Expected no Remove redundant tag quick-fix for nested #None", actions5.isEmpty());

        // 6. Non-redundant ambiguous either (avoiding ambiguity)
        var text6 = """
                {
                  :type :Either(:Int :Int)
                  :body #Right 123
                }
                """;
        myFixture.configureByText("non_redundant_either.stvn", text6);
        var caretOffset6 = text6.indexOf("#Right");
        myFixture.getEditor().getCaretModel().moveToOffset(caretOffset6);
        myFixture.doHighlighting();
        var actions6 = myFixture.filterAvailableIntentions("Remove redundant tag");
        assertTrue("Expected no Remove redundant tag quick-fix for ambiguous either", actions6.isEmpty());

        // 7. Boolean form discrepancy: short to long
        setUseLongFormSumTypes(true);
        var text7 = """
                {
                  :type :Boolean
                  :body #T
                }
                """;
        myFixture.configureByText("form_boolean_true_to_long.stvn", text7);
        var caretOffset7 = text7.indexOf("#T");
        myFixture.getEditor().getCaretModel().moveToOffset(caretOffset7);
        myFixture.doHighlighting();
        var actions7 = myFixture.filterAvailableIntentions("Change tag to #TRUE");
        assertFalse("Expected Change tag to #TRUE quick-fix to be available", actions7.isEmpty());
        myFixture.launchAction(actions7.get(0));
        myFixture.checkResult("""
                {
                  :type :Boolean
                  :body #TRUE
                }
                """);

        var text8 = """
                {
                  :type :Boolean
                  :body #F
                }
                """;
        myFixture.configureByText("form_boolean_false_to_long.stvn", text8);
        var caretOffset8 = text8.indexOf("#F");
        myFixture.getEditor().getCaretModel().moveToOffset(caretOffset8);
        myFixture.doHighlighting();
        var actions8 = myFixture.filterAvailableIntentions("Change tag to #FALSE");
        assertFalse("Expected Change tag to #FALSE quick-fix to be available", actions8.isEmpty());
        myFixture.launchAction(actions8.get(0));
        myFixture.checkResult("""
                {
                  :type :Boolean
                  :body #FALSE
                }
                """);

        // 8. Boolean form discrepancy: long to short
        setUseLongFormSumTypes(false);
        var text9 = """
                {
                  :type :Boolean
                  :body #TRUE
                }
                """;
        myFixture.configureByText("form_boolean_true_to_short.stvn", text9);
        var caretOffset9 = text9.indexOf("#TRUE");
        myFixture.getEditor().getCaretModel().moveToOffset(caretOffset9);
        myFixture.doHighlighting();
        var actions9 = myFixture.filterAvailableIntentions("Change tag to #T");
        assertFalse("Expected Change tag to #T quick-fix to be available", actions9.isEmpty());
        myFixture.launchAction(actions9.get(0));
        myFixture.checkResult("""
                {
                  :type :Boolean
                  :body #T
                }
                """);

        var text10 = """
                {
                  :type :Boolean
                  :body #FALSE
                }
                """;
        myFixture.configureByText("form_boolean_false_to_short.stvn", text10);
        var caretOffset10 = text10.indexOf("#FALSE");
        myFixture.getEditor().getCaretModel().moveToOffset(caretOffset10);
        myFixture.doHighlighting();
        var actions10 = myFixture.filterAvailableIntentions("Change tag to #F");
        assertFalse("Expected Change tag to #F quick-fix to be available", actions10.isEmpty());
        myFixture.launchAction(actions10.get(0));
        myFixture.checkResult("""
                {
                  :type :Boolean
                  :body #F
                }
                """);

        // 9. Verify Boolean is exempt from Warning A (redundancy checks)
        var text11 = """
                {
                  :type :Boolean
                  :body #TRUE
                }
                """;
        myFixture.configureByText("boolean_no_redundant.stvn", text11);
        var caretOffset11 = text11.indexOf("#TRUE");
        myFixture.getEditor().getCaretModel().moveToOffset(caretOffset11);
        myFixture.doHighlighting();
        var actions11 = myFixture.filterAvailableIntentions("Remove redundant tag");
        assertTrue("Expected no Remove redundant tag quick-fix for Boolean", actions11.isEmpty());
    }

    public void testBooleanValidityInspection() {
        myFixture.enableInspections(new org.stvnadore.plugin.validation.StvnBooleanValidityInspection());
        setUseLongFormSumTypes(true);

        // 1. Invalid Casing Highlighting (#False in :Boolean context)
        var text1 = """
                {
                  :type :Boolean
                  :body #False
                }
                """;
        myFixture.configureByText("invalid_boolean_casing.stvn", text1);
        var highlights1 = myFixture.doHighlighting();
        var foundError1 = false;
        for (var info : highlights1) {
            var desc = info.getDescription();
            if (desc != null && desc.contains("Invalid boolean literal casing: '#False'")) {
                foundError1 = true;
                break;
            }
        }
        assertTrue("Expected invalid casing error to be highlighted on #False", foundError1);

        // 2. Quick-Fix Resolution - Long Form
        setUseLongFormSumTypes(true);
        var caretOffset1 = text1.indexOf("#False");
        myFixture.getEditor().getCaretModel().moveToOffset(caretOffset1);
        var actions1 = myFixture.filterAvailableIntentions("Change tag to #FALSE");
        assertFalse("Expected Change tag to #FALSE quick-fix to be available", actions1.isEmpty());
        myFixture.launchAction(actions1.get(0));
        myFixture.checkResult("""
                {
                  :type :Boolean
                  :body #FALSE
                }
                """);

        // 3. Quick-Fix Resolution - Short Form
        var text2 = """
                {
                  :type :Boolean
                  :body #False
                }
                """;
        setUseLongFormSumTypes(false);
        myFixture.configureByText("invalid_boolean_casing_short.stvn", text2);
        var caretOffset2 = text2.indexOf("#False");
        myFixture.getEditor().getCaretModel().moveToOffset(caretOffset2);
        myFixture.doHighlighting();
        var actions2 = myFixture.filterAvailableIntentions("Change tag to #F");
        assertFalse("Expected Change tag to #F quick-fix to be available", actions2.isEmpty());
        myFixture.launchAction(actions2.get(0));
        myFixture.checkResult("""
                {
                  :type :Boolean
                  :body #F
                }
                """);

        // 4. Valid Case: No Flagging
        var text3 = """
                {
                  :type :Boolean
                  :body #TRUE
                }
                """;
        myFixture.configureByText("valid_boolean.stvn", text3);
        var highlights3 = myFixture.doHighlighting();
        var foundError3 = false;
        for (var info : highlights3) {
            var desc = info.getDescription();
            if (desc != null && desc.contains("Invalid boolean literal casing")) {
                foundError3 = true;
            }
        }
        assertFalse("Expected no invalid boolean casing errors for #TRUE", foundError3);

        // 5. Enum Exclusion
        var text4 = """
                {
                  :defs {
                    type MyEnum :Enum [ #False #True ]
                  }
                  :type MyEnum
                  :body #False
                }
                """;
        myFixture.configureByText("enum_exclusion.stvn", text4);
        var highlights4 = myFixture.doHighlighting();
        var foundError4 = false;
        for (var info : highlights4) {
            var desc = info.getDescription();
            if (desc != null && desc.contains("Invalid boolean literal casing")) {
                foundError4 = true;
            }
        }
        assertFalse("Expected no invalid boolean casing errors for Enum tag #False", foundError4);

        // 6. Inlay Hints Verification when Boolean Error is present
        var text5 = """
                {
                  :type :Tuple(:Boolean :Int)
                  :body (
                    #False
                    42<hint text=":Int"/>
                  )<hint text=":Tuple( :Boolean :Int )"/>
                }
                """;
        myFixture.configureByText("boolean_error_inlay.stvn", text5);
        runInlayVerification();

        // 7. Explicit Option Context Casing Error (#Some #t in :Option(:Boolean))
        var text7 = """
                {
                  :type :Option(:Boolean)
                  :body #Some #t
                }
                """;
        myFixture.configureByText("explicit_option_boolean_error.stvn", text7);
        var highlights7 = myFixture.doHighlighting();
        var foundError7 = false;
        for (var info : highlights7) {
            var desc = info.getDescription();
            if (desc != null && desc.contains("Invalid boolean literal casing: '#t'")) {
                foundError7 = true;
                break;
            }
        }
        assertTrue("Expected invalid casing error on explicit option nested #t", foundError7);

        // 8. Implicit Option Context Casing Error (#t in :Option(:Boolean))
        var text8 = """
                {
                  :type :Option(:Boolean)
                  :body #t
                }
                """;
        myFixture.configureByText("implicit_option_boolean_error.stvn", text8);
        var highlights8 = myFixture.doHighlighting();
        var foundError8 = false;
        for (var info : highlights8) {
            var desc = info.getDescription();
            if (desc != null && desc.contains("Invalid boolean literal casing: '#t'")) {
                foundError8 = true;
                break;
            }
        }
        assertTrue("Expected invalid casing error on implicit option nested #t", foundError8);

        // 9. Nested Trajectory Context matching image_f1bf3b.png
        var text9 = """
                {
                  :defs {
                    :NonEmptyString { #minSize 1 } :String
                    :Pagoda :Either( :Int :NonEmptyString )
                    :Payload { #minSize 1 } :Seq(
                      :Tuple(
                        :Option(:Boolean)
                        :Pagoda
                        :Either(:Boolean :Float)
                        :Either(:Int :Float)
                      )
                    )
                  }
                  :type :Tuple( :String :Payload )
                  :body (
                    "test"
                    [
                      (
                        #S #t
                        #Left -105
                        #R 3.14
                        42.0
                      )
                      (
                        #False
                        "non-empty value"
                        #R 3.14
                        #Left 42
                      )
                    ]
                  )
                }
                """;
        myFixture.configureByText("nested_trajectory_boolean_error.stvn", text9);
        var highlights9 = myFixture.doHighlighting();
        var foundTError = false;
        var foundFalseError = false;
        for (var info : highlights9) {
            var desc = info.getDescription();
            if (desc != null) {
                if (desc.contains("Invalid boolean literal casing: '#t'")) {
                    foundTError = true;
                }
                if (desc.contains("Invalid boolean literal casing: '#False'")) {
                    foundFalseError = true;
                }
            }
        }
        assertTrue("Expected invalid casing error on nested #t", foundTError);
        assertTrue("Expected invalid casing error on nested #False", foundFalseError);

        for (var info : highlights9) {
            var desc = info.getDescription();
            if (desc != null && (desc.contains("Invalid boolean literal casing: '#t'") || desc.contains("Invalid boolean literal casing: '#False'"))) {
                assertEquals("Should be ERROR severity", HighlightSeverity.ERROR, info.getSeverity());
            }
        }
    }

    public void testBooleanValidityInspection_StrictWhitelist() {
        myFixture.enableInspections(new org.stvnadore.plugin.validation.StvnBooleanValidityInspection());

        // 1. Test completely invalid boolean literal casing (#TRUEx and #xxxxx)
        var text = """
                {
                  :type :Tuple(:Boolean :Boolean)
                  :body (
                    #TRUEx
                    #xxxxx
                  )
                }
                """;
        myFixture.configureByText("strict_whitelist_boolean_invalid.stvn", text);
        var highlights = myFixture.doHighlighting();
        
        var foundTruexError = false;
        var foundXxxxxError = false;
        for (var info : highlights) {
            var desc = info.getDescription();
            if (desc != null) {
                if (desc.contains("Value '#TRUEx' is not a valid boolean literal. Expected exactly #TRUE, #T, #FALSE, or #F")) {
                    foundTruexError = true;
                }
                if (desc.contains("Value '#xxxxx' is not a valid boolean literal. Expected exactly #TRUE, #T, #FALSE, or #F")) {
                    foundXxxxxError = true;
                }
            }
        }
        assertTrue("Expected error on #TRUEx", foundTruexError);
        assertTrue("Expected error on #xxxxx", foundXxxxxError);

        // 2. Verify toggle-aware dual-choice quick-fixes (Long Form)
        setUseLongFormSumTypes(true);
        myFixture.configureByText("strict_whitelist_boolean_invalid_long.stvn", text);
        var offsetTruex = text.indexOf("#TRUEx");
        myFixture.getEditor().getCaretModel().moveToOffset(offsetTruex);
        myFixture.doHighlighting();
        var actionsLong = myFixture.filterAvailableIntentions("Change to ");
        var actionNamesLong = actionsLong.stream().map(a -> a.getText()).toList();
        assertTrue("Expected 'Change to #TRUE' to be available", actionNamesLong.contains("Change to #TRUE"));
        assertTrue("Expected 'Change to #FALSE' to be available", actionNamesLong.contains("Change to #FALSE"));

        // Apply Change to #TRUE
        var trueAction = actionsLong.stream().filter(a -> a.getText().equals("Change to #TRUE")).findFirst().get();
        myFixture.launchAction(trueAction);
        myFixture.checkResult("""
                {
                  :type :Tuple(:Boolean :Boolean)
                  :body (
                    #TRUE
                    #xxxxx
                  )
                }
                """);

        // 3. Verify toggle-aware dual-choice quick-fixes (Short Form)
        var textShort = """
                {
                  :type :Tuple(:Boolean :Boolean)
                  :body (
                    #TRUE
                    #xxxxx
                  )
                }
                """;
        setUseLongFormSumTypes(false);
        myFixture.configureByText("strict_whitelist_boolean_invalid_short.stvn", textShort);
        var offsetXxxxx = textShort.indexOf("#xxxxx");
        myFixture.getEditor().getCaretModel().moveToOffset(offsetXxxxx);
        myFixture.doHighlighting();
        var actionsShort = myFixture.filterAvailableIntentions("Change to ");
        var actionNamesShort = actionsShort.stream().map(a -> a.getText()).toList();
        assertTrue("Expected 'Change to #T' to be available", actionNamesShort.contains("Change to #T"));
        assertTrue("Expected 'Change to #F' to be available", actionNamesShort.contains("Change to #F"));

        // Apply Change to #F
        var falseAction = actionsShort.stream().filter(a -> a.getText().equals("Change to #F")).findFirst().get();
        myFixture.launchAction(falseAction);
        myFixture.checkResult("""
                {
                  :type :Tuple(:Boolean :Boolean)
                  :body (
                    #TRUE
                    #F
                  )
                }
                """);
    }

    public void testWorkspaceCycleDetection() {
        var fileA = myFixture.addFileToProject("fileA.stvn_i", """
                {
                  :defs {
                    :include [
                      "fileB.stvn_di"
                    ]
                  }
                  :type :Int32
                  :body 42
                }
                """);
        var fileB = myFixture.addFileToProject("fileB.stvn_di", """
                {
                  :defs {
                    :include [
                      "fileA.stvn_i"
                    ]
                  }
                }
                """);
        
        java.util.Map<String, String> workspaceMap = new java.util.HashMap<>();
        workspaceMap.put(org.stvnadore.core.StvnSchemaFlattener.normalizePath(fileA.getVirtualFile().getPath()), fileA.getText());
        workspaceMap.put(org.stvnadore.core.StvnSchemaFlattener.normalizePath(fileB.getVirtualFile().getPath()), fileB.getText());
        
        String entryPointPath = org.stvnadore.core.StvnSchemaFlattener.normalizePath(fileA.getVirtualFile().getPath());
        
        try {
            org.stvnadore.core.StvnSchemaFlattener.flatten(workspaceMap, entryPointPath);
            fail("Expected CyclicDependencyException to be thrown");
        } catch (org.stvnadore.core.validation.CyclicDependencyException ex) {
            java.util.List<String> canonicalPaths = ex.getOffendingIncludePathsCanonical();
            assertTrue("Expected canonical paths in cycle to contain fileA",
                    canonicalPaths.stream().anyMatch(p -> p.endsWith("fileA.stvn_i")));
            assertTrue("Expected canonical paths in cycle to contain fileB",
                    canonicalPaths.stream().anyMatch(p -> p.endsWith("fileB.stvn_di")));
        }
    }

    public void testTrack5IdentityDependentCollections() {
        myFixture.configureByText(
            "identity_collections_invalid.stvn",
            "{\n" +
            "  :defs {\n" +
            "    :MyFloatSet :Set( :Float )\n" +
            "  }\n" +
            "  :type :MyFloatSet\n" +
            "  :body []\n" +
            "}\n"
        );
        var highlights = myFixture.doHighlighting();
        var found = false;
        for (var info : highlights) {
            if (info.getSeverity().equals(HighlightSeverity.ERROR)) {
                var desc = info.getDescription();
                if (desc != null && desc.contains("Set elements require types to be #equatable #TRUE")) {
                    found = true;
                    var start = info.getStartOffset();
                    var end = info.getEndOffset();
                    var matchedText = myFixture.getEditor().getDocument().getText().substring(start, end);
                    assertEquals(":Float", matchedText);
                }
            }
        }
        assertTrue("Expected equatability error highlighted on :Float", found);
    }

    public void testTrack6NominalConstraints() {
        myFixture.configureByText(
            "nominal_constraints_invalid.stvn",
            "{\n" +
            "  :defs {\n" +
            "    :MyInt { #minIncl 10 #minExcl 20 } :Int\n" +
            "  }\n" +
            "  :type :MyInt\n" +
            "  :body 15\n" +
            "}\n"
        );
        var highlights = myFixture.doHighlighting();
        var found = false;
        for (var info : highlights) {
            if (info.getSeverity().equals(HighlightSeverity.ERROR)) {
                var desc = info.getDescription();
                if (desc != null
                        && (desc.contains("prohibits bound '#minExcl'")
                            || desc.contains("Constraint violation (:MyInt): #minIncl and #minExcl are mutually exclusive"))) {
                    found = true;
                    var start = info.getStartOffset();
                    var end = info.getEndOffset();
                    var matchedText = myFixture.getEditor().getDocument().getText().substring(start, end);
                    assertTrue("Expected constraint error highlighted on #minExcl, #minExcl 20, or { #minIncl 10 #minExcl 20 }, found: " + matchedText,
                        matchedText.equals("#minExcl") || matchedText.equals("#minExcl 20") || matchedText.equals("{ #minIncl 10 #minExcl 20 }"));
                }
            }
        }
        assertTrue("Expected constraint error highlighted on #minExcl", found);
    }

    public void testTrack7TypeSuffixSizing() {
        myFixture.configureByText(
            "suffix_sizing_invalid.stvn",
            "{\n" +
            "  :type :String0\n" +
            "  :body \"\"\n" +
            "}\n"
        );
        var highlights = myFixture.doHighlighting();
        var found = false;
        for (var info : highlights) {
            if (info.getSeverity().equals(HighlightSeverity.ERROR)) {
                var desc = info.getDescription();
                if (desc != null && desc.contains("Undefined type: :String0")) {
                    found = true;
                    var start = info.getStartOffset();
                    var end = info.getEndOffset();
                    var matchedText = myFixture.getEditor().getDocument().getText().substring(start, end);
                    assertEquals(":String0", matchedText);
                }
            }
        }
        assertTrue("Expected undefined type error highlighted on :String0", found);
    }

    public void testTrack7SuffixSizingFallback() {
        var fileText = "{\n  :defs {\n    :BadSuffix :String0\n  }\n  :type :Int\n  :body 1\n}";
        var psiFile = myFixture.configureByText("suffix_error.stvn", fileText);
        var highlights = myFixture.doHighlighting();
        
        var targetHighlight = highlights.stream()
            .filter(h -> h.getDescription() != null && h.getDescription().contains("Undefined type: :String0"))
            .findFirst()
            .orElseThrow(() -> new AssertionError("Expected undefined type error for :String0"));
            
        var expectedStartIndex = fileText.indexOf(":String0");
        var expectedEndIndex = expectedStartIndex + ":String0".length();
        
        assertEquals("Fallback must highlight the undefined type token", 
            expectedStartIndex, targetHighlight.getStartOffset());
        assertEquals("Fallback boundary mismatch", 
            expectedEndIndex, targetHighlight.getEndOffset());
    }

    public void testTracks6NominalConstraintsFallback() {
        var fileText = "{\n  :defs {\n    :BrokenRegex { #regex \"[\" } :String\n  }\n  :type :Set(:BrokenRegex)\n  :body [ \"test\" ]\n}";
        var psiFile = myFixture.configureByText("nominal_error.stvn", fileText);
        var highlights = myFixture.doHighlighting();
        
        var targetHighlight = highlights.stream()
            .filter(h -> h.getDescription() != null && h.getDescription().contains("Constraint violation (:BrokenRegex)"))
            .findFirst()
            .orElseThrow(() -> new AssertionError("Expected Track 6 nominal constraint validation error highlights missing"));
            
        var expectedStartIndex = fileText.indexOf("#regex");
        var expectedEndIndex = fileText.indexOf("}", expectedStartIndex);
        
        assertTrue("Track 6 fallback range must encapsulate the specific offending metadata map entry",
            targetHighlight.getStartOffset() >= expectedStartIndex && targetHighlight.getEndOffset() <= expectedEndIndex);
    }

    public void testTrack5IdentityDependentCollectionsFallback() {
        var fileText = "{\n  :type :Set(:Float)\n  :body [ 1.1 2.2 ]\n}";
        var psiFile = myFixture.configureByText("collection_identity_error.stvn", fileText);
        var highlights = myFixture.doHighlighting();
        
        var targetHighlight = highlights.stream()
            .filter(h -> h.getDescription() != null && h.getDescription().contains("Set elements require types to be #equatable #TRUE"))
            .findFirst()
            .orElseThrow(() -> new AssertionError("Expected Track 5 identity-dependent collection error highlights missing"));
            
        var expectedStartIndex = fileText.indexOf(":Float");
        var expectedEndIndex = expectedStartIndex + ":Float".length();
        
        assertEquals("Track 5 fallback must target the precise non-equatable component schema layout within the type parameter",
            expectedStartIndex, targetHighlight.getStartOffset());
        assertEquals("Track 5 fallback boundary mismatch",
            expectedEndIndex, targetHighlight.getEndOffset());
    }

    public void testChooseByNameContributor() {
        myFixture.configureByFile("syntax/valid/scalars/typed_constants.stvn");
        myFixture.doHighlighting();

        var contributor = new org.stvnadore.plugin.reference.StvnChooseByNameContributor();
        var scope = com.intellij.psi.search.GlobalSearchScope.projectScope(getProject());

        var names = new ArrayList<String>();
        contributor.processNames(names::add, scope, null);
        assertTrue("Expected MAX_RETRY in symbol names", names.contains("MAX_RETRY"));
        assertTrue("Expected API_HOST in symbol names", names.contains("API_HOST"));

        var elements = new ArrayList<com.intellij.navigation.NavigationItem>();
        var params = com.intellij.util.indexing.FindSymbolParameters.wrap("MAX_RETRY", scope);
        contributor.processElementsWithName("MAX_RETRY", elements::add, params);
        assertFalse("Expected to find MAX_RETRY navigation item", elements.isEmpty());
        assertEquals("#MAX_RETRY", ((com.intellij.psi.PsiElement) elements.get(0)).getText());
    }

    public void testFindUsagesConstants() {
        myFixture.configureByFile("syntax/valid/scalars/typed_constants.stvn");
        myFixture.doHighlighting();

        var text = myFixture.getEditor().getDocument().getText();
        var defIdx = text.indexOf("#MAX_RETRY");
        myFixture.getEditor().getCaretModel().moveToOffset(defIdx);

        var usages = myFixture.findUsages(myFixture.getElementAtCaret());
        assertFalse("Expected usages of #MAX_RETRY in body", usages.isEmpty());
    }

    public void testConstantHoverDocumentationProvider() {
        myFixture.configureByFile("syntax/valid/scalars/typed_constants.stvn");
        myFixture.doHighlighting();

        var text = myFixture.getEditor().getDocument().getText();
        var constOffset = text.indexOf("#MAX_RETRY");
        myFixture.getEditor().getCaretModel().moveToOffset(constOffset);

        var docProvider = new org.stvnadore.plugin.documentation.StvnDocumentationProvider();
        var elementAtCaret = myFixture.getElementAtCaret();
        var doc = docProvider.generateDoc(elementAtCaret, null);
        assertNotNull("Expected documentation for #MAX_RETRY", doc);
        assertTrue("Expected documentation to contain #MAX_RETRY definition", doc.contains("#MAX_RETRY"));
        assertTrue("Expected documentation to contain Typed Constant", doc.contains("Typed Constant"));
    }

    public void testInlayHintsWithTrailingComments() {
        setUseLongFormSumTypes(true);
        myFixture.configureByText(
            "trailing_comments.stvn",
            """
                {
                  :defs {
                    :OptText :Option( :String ) // trailing comment on defs alias
                  }
                  :type :Tuple( :OptText :Int ) // trailing comment on root type
                  :body (
                    "hello"<hint text=":OptText [#Some] (-> :String)"/>
                    42<hint text=":Int"/>
                  )<hint text=":Tuple( :OptText :Int )"/>
                }
                """);
        runInlayVerification();
    }

    public void testInlayHintsWithMultiLineNestedComments() {
        setUseLongFormSumTypes(true);
        myFixture.configureByText(
            "nested_comments.stvn",
            """
                {
                  :defs {
                    :OptText :Option( // multi-line comment before inner
                      :String // comment on inner type
                    ) // comment on closing paren
                    :Config :Tuple(
                      :OptText // first parameter
                      :Int   // second parameter
                    )
                  }
                  :type :Tuple(
                    :Config // nested config tuple
                    :Map( :String :Int ) // map parameter
                  )
                  :body (
                    (
                      #None<hint text=":OptText #None"/>
                      100<hint text=":Int"/>
                    )<hint text=":Config"/>
                    {
                      [ "key"<hint text=":String"/> 200<hint text=":Int"/> ]
                    }<hint text=":Map( :String :Int )"/>
                  )<hint text=":Tuple( :Config :Map( :String :Int ) )"/>
                }
                """);
        runInlayVerification();
    }

    public void testHoverDocumentationWithCommentsInDefs() {
        myFixture.configureByText("hover_comments.stvn",
            """
                {
                  :defs {
                    :CommentedAlias :Seq( :Int ) // comment on seq alias
                    #CONST_VAL :Int // comment on constant type
                    42
                  }
                  :type :CommentedAlias
                  :body [ 1 2 3 ]
                }
                """
        );

        var text = myFixture.getEditor().getDocument().getText();
        var offset = text.lastIndexOf(":CommentedAlias");
        myFixture.getEditor().getCaretModel().moveToOffset(offset);

        var ref = myFixture.getReferenceAtCaretPosition();
        assertNotNull("Type reference not found", ref);
        var resolved = ref.resolve();
        assertNotNull("Could not resolve reference", resolved);

        var originalElement = myFixture.getFile().findElementAt(offset);
        assertNotNull(originalElement);

        var provider = new org.stvnadore.plugin.documentation.StvnDocumentationProvider();
        var doc = provider.generateDoc(resolved, originalElement);
        assertNotNull("HTML documentation is null", doc);
        assertTrue("HTML must contain Type Alias", doc.contains("Type Alias:</b> :CommentedAlias"));
        assertTrue("HTML must contain clean Underlying Structure without comments",
                doc.contains("Underlying Structure:</b> :Seq( :Int )"));
        assertFalse("HTML must not leak comment text", doc.contains("// comment on seq alias"));

        var quickInfo = provider.getQuickNavigateInfo(resolved, originalElement);
        assertNotNull("Quick navigate info is null", quickInfo);
        assertEquals("Type Alias: :CommentedAlias", quickInfo);
    }

    public void testUnionBranchTypeMismatchRangeTargeting() {
        var code = """
            {
              :defs {
                :DisjointUnion :Union( :Int :Boolean :Float :String )
              }
              :type :Tuple( :DisjointUnion )
              :body (
                #1 1024.0
              )
            }
            """;
        myFixture.configureByText("union_mismatch.stvn", code);
        var highlights = myFixture.doHighlighting();
        var documentText = myFixture.getEditor().getDocument().getText();

        var errorHighlights = highlights.stream()
            .filter(h -> h.getSeverity().equals(HighlightSeverity.ERROR))
            .toList();

        assertEquals("Expected exactly 1 error highlight for union branch type mismatch", 1, errorHighlights.size());

        var info = errorHighlights.get(0);
        assertTrue("Error message must indicate integer/float type mismatch",
            info.getDescription() != null
                && (info.getDescription().contains("Type mismatch: expected scalar :Int, found scalar :Float")
                    || info.getDescription().contains("Type mismatch: Expected integer, got float")));

        var start = info.getStartOffset();
        var end = info.getEndOffset();
        var matchedText = documentText.substring(start, end);

        assertEquals("Error highlight must target exactly '1024.0'", "1024.0", matchedText);

        // Defs & Type Immunity Invariant Assertions
        var defsIndex = documentText.indexOf(":defs");
        var typeIndex = documentText.indexOf(":type");
        var bodyIndex = documentText.indexOf(":body");

        assertTrue("Highlight must not cover root opening brace", start > 0);
        assertTrue("Highlight must start inside :body", start >= bodyIndex);
        assertFalse("Highlight must not overlap :defs", start <= defsIndex && end >= defsIndex);
        assertFalse("Highlight must not overlap :type", start <= typeIndex && end >= typeIndex);
    }

    public void testTupleElementTypeMismatchRangeTargeting() {
        var code = """
            {
              :type :Tuple( :Int :String )
              :body (
                42
                100
              )
            }
            """;
        myFixture.configureByText("tuple_elem_mismatch.stvn", code);
        var highlights = myFixture.doHighlighting();
        var documentText = myFixture.getEditor().getDocument().getText();

        var errorHighlights = highlights.stream()
            .filter(h -> h.getSeverity().equals(HighlightSeverity.ERROR))
            .toList();

        assertEquals("Expected exactly 1 error highlight for tuple element mismatch", 1, errorHighlights.size());
        var info = errorHighlights.get(0);
        var matchedText = documentText.substring(info.getStartOffset(), info.getEndOffset());
        assertEquals("Error highlight must target exactly '100'", "100", matchedText);

        var bodyIndex = documentText.indexOf(":body");
        assertTrue("Highlight must reside inside :body", info.getStartOffset() >= bodyIndex);
    }

    public void testCollectionElementTypeMismatchRangeTargeting() {
        var code = """
            {
              :type :Seq( :Int )
              :body [
                10
                "invalid_string"
                30
              ]
            }
            """;
        myFixture.configureByText("seq_elem_mismatch.stvn", code);
        var highlights = myFixture.doHighlighting();
        var documentText = myFixture.getEditor().getDocument().getText();

        var errorHighlights = highlights.stream()
            .filter(h -> h.getSeverity().equals(HighlightSeverity.ERROR))
            .toList();

        assertEquals("Expected exactly 1 error highlight for sequence element mismatch", 1, errorHighlights.size());
        var info = errorHighlights.get(0);
        var matchedText = documentText.substring(info.getStartOffset(), info.getEndOffset());
        assertEquals("Error highlight must target exactly '\"invalid_string\"'", "\"invalid_string\"", matchedText);
    }

    public void testMapEntryTypeMismatchRangeTargeting() {
        var code = """
            {
              :type :Map( :String :Int )
              :body {
                [ "key1" 100 ]
                [ "key2" #TRUE ]
              }
            }
            """;
        myFixture.configureByText("map_mismatch.stvn", code);
        var highlights = myFixture.doHighlighting();
        var documentText = myFixture.getEditor().getDocument().getText();

        var errorHighlights = highlights.stream()
            .filter(h -> h.getSeverity().equals(HighlightSeverity.ERROR))
            .toList();

        assertEquals("Expected exactly 1 error highlight for map value mismatch", 1, errorHighlights.size());
        var info = errorHighlights.get(0);
        var matchedText = documentText.substring(info.getStartOffset(), info.getEndOffset());
        assertEquals("Error highlight must target exactly '#TRUE'", "#TRUE", matchedText);
    }

    public void testUnlocatedDiagnosticAstFallbackTargeting() {
        var code = """
            {
              :defs {
                :TargetType :Int
              }
              :type :TargetType
              :body 99.99
            }
            """;
        myFixture.configureByText("fallback_targeting.stvn", code);
        var highlights = myFixture.doHighlighting();
        var documentText = myFixture.getEditor().getDocument().getText();

        var errorHighlights = highlights.stream()
            .filter(h -> h.getSeverity().equals(HighlightSeverity.ERROR))
            .toList();

        assertEquals(1, errorHighlights.size());
        var info = errorHighlights.get(0);

        var start = info.getStartOffset();
        var end = info.getEndOffset();
        var matchedText = documentText.substring(start, end);

        assertEquals("Error highlight must target exactly '99.99'", "99.99", matchedText);
        assertTrue("Start offset must be inside body", start >= documentText.indexOf(":body"));
    }

    public void testInferredOptionNominalAliasInlayHints() {
        setUseLongFormSumTypes(true);
        myFixture.configureByText(
            "inferred_option_nominal.stvn",
            """
                {
                  :defs {
                    :OptText :Option( :String )
                  }
                  :type :Tuple( :OptText :Int )
                  :body (
                    "hello"<hint text=":OptText [#Some] (-> :String)"/>
                    42<hint text=":Int"/>
                  )<hint text=":Tuple( :OptText :Int )"/>
                }
                """);
        runInlayVerification();
    }

    public void testExplicitVsInferredOptionVariantInlayHints() {
        setUseLongFormSumTypes(true);
        myFixture.configureByText(
            "explicit_vs_inferred_option.stvn",
            """
                {
                  :defs {
                    :OptText :Option( :String )
                  }
                  :type :Tuple( :OptText :OptText :OptText )
                  :body (
                    #Some "explicit long"<hint text=":OptText #Some (-> :String)"/>
                    #S "explicit short"<hint text=":OptText #Some (-> :String)"/>
                    "implicit"<hint text=":OptText [#Some] (-> :String)"/>
                  )<hint text=":Tuple( :OptText :OptText :OptText )"/>
                }
                """);
        runInlayVerification();
    }

    public void testInferredEitherNominalAliasInlayHints() {
        setUseLongFormSumTypes(true);
        myFixture.configureByText(
            "inferred_either_nominal.stvn",
            """
                {
                  :defs {
                    :Int32 :Int
                    :Disjoint :Either( :Int32 :String )
                  }
                  :type :Tuple( :Disjoint :Disjoint )
                  :body (
                    #Left 100<hint text=":Disjoint #Left (-> :Int32 -> :Int)"/>
                    "implicit right"<hint text=":Disjoint [#Right] (-> :String)"/>
                  )<hint text=":Tuple( :Disjoint :Disjoint )"/>
                }
                """);
        runInlayVerification();
    }

    public void testInferredUnionBranchInlayHints() {
        setUseLongFormSumTypes(true);
        myFixture.configureByText(
            "inferred_union_nominal.stvn",
            """
                {
                  :defs {
                    :Int32 :Int
                    :MultiBranch :Union( :Int32 :String :Boolean )
                  }
                  :type :Tuple( :MultiBranch :MultiBranch :MultiBranch :MultiBranch )
                  :body (
                    42<hint text=":MultiBranch [#1] (-> :Int32 -> :Int)"/>
                    #1 100<hint text=":MultiBranch #1 (-> :Int32 -> :Int)"/>
                    "hello"<hint text=":MultiBranch [#2] (-> :String)"/>
                    #3 #TRUE<hint text=":MultiBranch #3 (-> :Boolean)"/>
                  )<hint text=":Tuple( :MultiBranch :MultiBranch :MultiBranch :MultiBranch )"/>
                }
                """);
        runInlayVerification();
    }

    public void testMultiElementTupleDelimiterSpacing() {
        setUseLongFormSumTypes(true);
        myFixture.configureByText(
            "tuple_delimiter_spacing.stvn",
            """
                {
                  :defs {
                    :OptText :Option(:String)
                  }
                  :type :Tuple(:OptText :OptText :OptText)
                  :body (
                    "A"<hint text=":OptText [#Some] (-> :String)"/>
                    "B"<hint text=":OptText [#Some] (-> :String)"/>
                    "C"<hint text=":OptText [#Some] (-> :String)"/>
                  )<hint text=":Tuple( :OptText :OptText :OptText )"/>
                }
                """);
        runInlayVerification();
    }

    public void testShortFormInferredSumInlayHints() {
        setUseLongFormSumTypes(false);
        myFixture.configureByText(
            "short_form_inferred_sum.stvn",
            """
                {
                  :defs {
                    :Int32 :Int
                    :OptText :Option( :String )
                    :Disjoint :Either( :Int32 :String )
                  }
                  :type :Tuple( :OptText :Disjoint :OptText )
                  :body (
                    "hello"<hint text=":OptText [#S] (-> :String)"/>
                    "right"<hint text=":Disjoint [#R] (-> :String)"/>
                    #Some "hello"<hint text=":OptText #S (-> :String)"/>
                  )<hint text=":Tuple( :OptText :Disjoint :OptText )"/>
                }
                """);
        runInlayVerification();
    }

    public void testInferredUnionBranchWithBooleanPayloads() {
        setUseLongFormSumTypes(true);
        myFixture.configureByText(
            "inferred_union_boolean.stvn",
            """
                {
                  :defs {
                    :Int32 :Int
                    :Float64 :Float
                    :DisjointUnion :Union( :Int32 :Boolean :Float64 :String )
                  }
                  :type :Tuple( :DisjointUnion :DisjointUnion :DisjointUnion :DisjointUnion )
                  :body (
                    #FALSE<hint text=":DisjointUnion [#2] (-> :Boolean)"/>
                    #TRUE<hint text=":DisjointUnion [#2] (-> :Boolean)"/>
                    #F<hint text=":DisjointUnion [#2] (-> :Boolean)"/>
                    #T<hint text=":DisjointUnion [#2] (-> :Boolean)"/>
                  )<hint text=":Tuple( :DisjointUnion :DisjointUnion :DisjointUnion :DisjointUnion )"/>
                }
                """);
        runInlayVerification();
    }

    public void testInferredUnionBranchWithEnumVariantPayloads() {
        setUseLongFormSumTypes(true);
        myFixture.configureByText(
            "inferred_union_enum.stvn",
            """
                {
                  :defs {
                    :Int32 :Int
                    :DocStatus :Enum [ #Draft #Active #Archived ]
                    :ContentUnion :Union( :Int32 :DocStatus :String )
                  }
                  :type :Tuple( :ContentUnion :ContentUnion :ContentUnion )
                  :body (
                    100<hint text=":ContentUnion [#1] (-> :Int32 -> :Int)"/>
                    #Active<hint text=":ContentUnion [#2] (-> :DocStatus -> :Enum)"/>
                    "metadata"<hint text=":ContentUnion [#3] (-> :String)"/>
                  )<hint text=":Tuple( :ContentUnion :ContentUnion :ContentUnion )"/>
                }
                """);
        runInlayVerification();
    }

    public void testExplicitVsInferredUnionTagDiscrimination() {
        setUseLongFormSumTypes(true);
        myFixture.configureByText(
            "explicit_vs_inferred_union.stvn",
            """
                {
                  :defs {
                    :DisjointUnion :Union( :Int :Boolean :Float :String )
                  }
                  :type :Tuple( :DisjointUnion :DisjointUnion :DisjointUnion :DisjointUnion :DisjointUnion :DisjointUnion )
                  :body (
                    1024<hint text=":DisjointUnion [#1] (-> :Int)"/>
                    #1 1024<hint text=":DisjointUnion #1 (-> :Int)"/>
                    #FALSE<hint text=":DisjointUnion [#2] (-> :Boolean)"/>
                    #2 #FALSE<hint text=":DisjointUnion #2 (-> :Boolean)"/>
                    3.1415<hint text=":DisjointUnion [#3] (-> :Float)"/>
                    #4 "hello"<hint text=":DisjointUnion #4 (-> :String)"/>
                  )<hint text=":Tuple( :DisjointUnion :DisjointUnion :DisjointUnion :DisjointUnion :DisjointUnion :DisjointUnion )"/>
                }
                """);
        runInlayVerification();
    }

    public void testUnionTrajectoryInlayHintsWithUhohFixture() {
        setUseLongFormSumTypes(true);
        myFixture.addFileToProject(
            "network_primitives.stvn_di",
            """
            {
              :meta {
                #name "network_primitives"
                #kind #DEFS_INCLUDE
              }
              :defs {
                :package :net/prim {
                  :BitFlag        :Int
                  :UnixPermission :Int
                  :Port           { #minIncl 1 #maxExcl 65536 } :Int
                  :HostName       { #regex "^[a-zA-Z0-9.-]+$" } :String
                  :Protocol       :Enum [ #HTTP #HTTPS #TCP #UDP ]
                }
              }
            }
            """);
        myFixture.configureByText(
            "uhoh_trajectory.stvn_i",
            """
            {
              :meta {
                #name "uhoh_trajectory"
                #kind #BODY_INCLUDE
              }
              :defs {
                :include ["network_primitives.stvn_di"]
                :use [ :net/prim { :HostName :RemoteHost } ]
                :HostIPv4 { #regex "^(?:[0-9]{1,3}\\\\.){3}[0-9]{1,3}$" } :String
                :RouteTable { #invertible } :Map( :RemoteHost :IpAddress )
                :IpAddress :Union( :HostIPv4 :String )
              }

              :type :Tuple(
                :RouteTable
              )

              :body (
                {
                  [
                    "auth.internal"<hint text=":RemoteHost (-> :net/prim/HostName -> :String)"/>
                    #1 "10.0.0.1"<hint text=":IpAddress #1 (-> :HostIPv4 -> :String)"/>
                  ]
                  [
                    "db.internal"<hint text=":RemoteHost (-> :net/prim/HostName -> :String)"/>
                    #2 "100.000.000.002"<hint text=":IpAddress #2 (-> :String)"/>
                  ]
                }<hint text=":RouteTable"/>
              )<hint text=":Tuple( :RouteTable )"/>
            }
            """);
        runInlayVerification();
    }

    public void testOptionTrajectoryOverMultiHopAliasChain() {
        setUseLongFormSumTypes(true);
        myFixture.configureByText(
            "option_alias_chain.stvn",
            """
            {
              :defs {
                :StringNonEmpty64 :String
                :HostName { #regex "^[a-zA-Z0-9.-]+$" } :StringNonEmpty64
                :RemoteHost :HostName
                :HostOption :Option( :RemoteHost )
              }
              :type :Tuple( :HostOption :HostOption :HostOption )
              :body (
                "auth.internal"<hint text=":HostOption [#Some] (-> :RemoteHost -> :HostName -> :StringNonEmpty64 -> :String)"/>
                #Some "auth.internal"<hint text=":HostOption #Some (-> :RemoteHost -> :HostName -> :StringNonEmpty64 -> :String)"/>
                #None<hint text=":HostOption #None"/>
              )<hint text=":Tuple( :HostOption :HostOption :HostOption )"/>
            }
            """);
        runInlayVerification();
    }

    public void testEitherTrajectoryOverMultiHopAliasChain() {
        setUseLongFormSumTypes(true);
        myFixture.configureByText(
            "either_alias_chain.stvn",
            """
            {
              :defs {
                :StringNonEmpty64 :String
                :StringFixed15 :String
                :HostName { #regex "^[a-zA-Z0-9.-]+$" } :StringNonEmpty64
                :RemoteHost :HostName
                :HostIPv4 { #regex "^(?:[0-9]{1,3}\\.){3}[0-9]{1,3}$" } :StringNonEmpty64
                :IpAddress :Union( :HostIPv4 :StringFixed15 )
                :Endpoint :Either( :RemoteHost :IpAddress )
              }
              :type :Tuple( :Endpoint :Endpoint :Endpoint )
              :body (
                #Left "auth.internal"<hint text=":Endpoint #Left (-> :RemoteHost -> :HostName -> :StringNonEmpty64 -> :String)"/>
                #Right #1 "10.0.0.1"<hint text=":Endpoint #Right (-> :IpAddress #1 (-> :HostIPv4 -> :StringNonEmpty64 -> :String))"/>
                #Right #2 "100.000.000.002"<hint text=":Endpoint #Right (-> :IpAddress #2 (-> :StringFixed15 -> :String))"/>
              )<hint text=":Tuple( :Endpoint :Endpoint :Endpoint )"/>
            }
            """);
        runInlayVerification();
    }

    public void testNestedSumTypeSequenceInlays() {
        setUseLongFormSumTypes(true);
        myFixture.configureByText(
            "nested_seq_union.stvn",
            """
            {
              :defs {
                :StringNonEmpty64 :String
                :StringFixed15 :String
                :HostIPv4 { #regex "^(?:[0-9]{1,3}\\.){3}[0-9]{1,3}$" } :StringNonEmpty64
                :IpAddress :Union( :HostIPv4 :StringFixed15 )
                :RouteSeq :Seq( :IpAddress )
              }
              :type :RouteSeq
              :body [
                #1 "10.0.0.1"<hint text=":IpAddress #1 (-> :HostIPv4 -> :StringNonEmpty64 -> :String)"/>
                #1 "192.168.1.1"<hint text=":IpAddress #1 (-> :HostIPv4 -> :StringNonEmpty64 -> :String)"/>
                #2 "100.000.000.002"<hint text=":IpAddress #2 (-> :StringFixed15 -> :String)"/>
              ]<hint text=":RouteSeq"/>
            }
            """);
        runInlayVerification();
    }

    public void testAnonymousUnionInferredTagDiscrimination() {
        setUseLongFormSumTypes(true);
        myFixture.configureByText(
            "anonymous_union_hints.stvn",
            """
                {
                  :type :Tuple( :Union( :Int :Boolean ) :Union( :Int :Boolean ) )
                  :body (
                    #FALSE<hint text=":Union( :Int :Boolean ) [#2]"/>
                    #2 #FALSE<hint text=":Union( :Int :Boolean ) #2"/>
                  )<hint text=":Tuple( :Union( :Int :Boolean ) :Union( :Int :Boolean ) )"/>
                }
                """);
        runInlayVerification();
    }

    public void testFlatListToMapAutoHealerQuickFix() {
        myFixture.configureByText(
            "flat_map.stvn",
            """
            {
              :type :Map( :String :Int )
              :body [ "alpha" 100 "beta" 200 "gamma" 300 ]
            }
            """);

        var listLiteral = PsiTreeUtil.findChildOfType(myFixture.getFile(), ListLiteral.class);
        assertNotNull("ListLiteral must be parsed in editor AST", listLiteral);

        var quickFix = new StvnMapAutoHealerQuickFix(listLiteral);
        assertTrue("QuickFix must be available on flat list literal",
                   quickFix.isAvailable(getProject(), myFixture.getFile(), listLiteral, listLiteral));

        myFixture.launchAction(quickFix);

        myFixture.checkResult(
            """
            {
              :type :Map( :String :Int )
              :body { [ "alpha" 100 ] [ "beta" 200 ] [ "gamma" 300 ] }
            }
            """);

        var highlights = myFixture.doHighlighting();
        var hasErrors = highlights.stream().anyMatch(h -> h.getSeverity().equals(HighlightSeverity.ERROR));
        assertFalse("Repaired map must have zero compilation errors", hasErrors);
    }

    public void testOddNumberedFlatListHealerRecovery() {
        myFixture.configureByText(
            "odd_flat_map.stvn",
            """
            {
              :type :Map( :String :Int )
              :body [ "alpha" 100 "danglingKey" ]
            }
            """);

        var listLiteral = PsiTreeUtil.findChildOfType(myFixture.getFile(), ListLiteral.class);
        assertNotNull("ListLiteral must exist", listLiteral);

        var quickFix = new StvnMapAutoHealerQuickFix(listLiteral);
        myFixture.launchAction(quickFix);

        myFixture.checkResult(
            """
            {
              :type :Map( :String :Int )
              :body { [ "alpha" 100 ] } "danglingKey"
            }
            """);
    }

    public void testNestedExpressionsFlatListAutoHealer() {
        myFixture.configureByText(
            "nested_map.stvn",
            """
            {
              :defs {
                :Coordinate :Tuple( :Float :Float )
              }
              :type :Map( :String :Coordinate )
              :body [ "sf" ( 37.7749 -122.4194 ) "nyc" ( 40.7128 -74.0060 ) ]
            }
            """);

        var listLiteral = PsiTreeUtil.findChildOfType(myFixture.getFile(), ListLiteral.class);
        assertNotNull("ListLiteral must exist", listLiteral);

        var quickFix = new StvnMapAutoHealerQuickFix(listLiteral);
        myFixture.launchAction(quickFix);

        myFixture.checkResult(
            """
            {
              :defs {
                :Coordinate :Tuple( :Float :Float )
              }
              :type :Map( :String :Coordinate )
              :body { [ "sf" ( 37.7749 -122.4194 ) ] [ "nyc" ( 40.7128 -74.0060 ) ] }
            }
            """);

        var highlights = myFixture.doHighlighting();
        var hasErrors = highlights.stream().anyMatch(h -> h.getSeverity().equals(HighlightSeverity.ERROR));
        assertFalse("Repaired nested coordinate map must have zero compilation errors", hasErrors);
    }

    public void testMultiLineIndentedFlatListAutoHealer() {
        myFixture.configureByText(
            "multiline_map.stvn",
            """
            {
              :type :Map( :String :Int )
              :body [
                "alpha" 1
                "beta" 2
              ]
            }
            """);

        var listLiteral = PsiTreeUtil.findChildOfType(myFixture.getFile(), ListLiteral.class);
        assertNotNull(listLiteral);

        var quickFix = new StvnMapAutoHealerQuickFix(listLiteral);
        myFixture.launchAction(quickFix);

        myFixture.checkResult(
            """
            {
              :type :Map( :String :Int )
              :body {
                [ "alpha" 1 ]
                [ "beta" 2 ]
              }
            }
            """);
    }

    public void testInvertedMapFlatListAutoHealer() {
        myFixture.configureByText(
            "map_inv.stvn",
            """
            {
              :defs {
                :InvMap { #invertible } :Map( :String :Int )
              }
              :type :InvMap
              :body [ "a" 1 "b" 2 ]
            }
            """);

        var listLiteral = PsiTreeUtil.findChildOfType(myFixture.getFile(), ListLiteral.class);
        assertNotNull(listLiteral);

        var quickFix = new StvnMapAutoHealerQuickFix(listLiteral);
        myFixture.launchAction(quickFix);

        myFixture.checkResult(
            """
            {
              :defs {
                :InvMap { #invertible } :Map( :String :Int )
              }
              :type :InvMap
              :body { [ "a" 1 ] [ "b" 2 ] }
            }
            """);

        var highlights = myFixture.doHighlighting();
        var hasErrors = highlights.stream().anyMatch(h -> h.getSeverity().equals(HighlightSeverity.ERROR));
        assertFalse("Repaired inverted map must have zero compilation errors", hasErrors);
    }

    public void testMapSchemaSkeletonGeneration() {
        myFixture.configureByText(
            "map_skeleton.stvn",
            """
            {
              :type :Map( :String :Int )
              :body <caret>
            }
            """);

        var intention = new StvnSchemaSkeletonIntentionAction();
        var element = myFixture.getFile().findElementAt(myFixture.getCaretOffset());
        assertNotNull(element);
        assertTrue("Intention must be available on empty :body",
                   intention.isAvailable(getProject(), myFixture.getEditor(), element));

        myFixture.launchAction(intention);

        myFixture.checkResult(
            """
            {
              :type :Map( :String :Int )
              :body {
                [ "placeholder" 0 ]
              }
            }
            """);

        var highlights = myFixture.doHighlighting();
        var hasErrors = highlights.stream().anyMatch(h -> h.getSeverity().equals(HighlightSeverity.ERROR));
        assertFalse("Scaffolded map must pass compiler type checks with zero errors", hasErrors);
    }

    public void testTupleSchemaSkeletonGeneration() {
        myFixture.configureByText(
            "tuple_skeleton.stvn",
            """
            {
              :type :Tuple( :String :Float :Boolean )
              :body <caret>
            }
            """);

        var intention = new StvnSchemaSkeletonIntentionAction();
        var element = myFixture.getFile().findElementAt(myFixture.getCaretOffset());
        assertNotNull(element);
        assertTrue(intention.isAvailable(getProject(), myFixture.getEditor(), element));

        myFixture.launchAction(intention);

        myFixture.checkResult(
            """
            {
              :type :Tuple( :String :Float :Boolean )
              :body (
                "placeholder"
                0.0
                #FALSE
              )
            }
            """);

        var highlights = myFixture.doHighlighting();
        var hasErrors = highlights.stream().anyMatch(h -> h.getSeverity().equals(HighlightSeverity.ERROR));
        assertFalse("Scaffolded tuple must pass compiler checks with zero errors", hasErrors);
    }

    public void testUnionSchemaSkeletonGeneration() {
        myFixture.configureByText(
            "union_skeleton.stvn",
            """
            {
              :type :Union( :Int :String )
              :body <caret>
            }
            """);

        var intention = new StvnSchemaSkeletonIntentionAction();
        var element = myFixture.getFile().findElementAt(myFixture.getCaretOffset());
        assertNotNull(element);
        assertTrue(intention.isAvailable(getProject(), myFixture.getEditor(), element));

        myFixture.launchAction(intention);

        myFixture.checkResult(
            """
            {
              :type :Union( :Int :String )
              :body #1 0
            }
            """);

        var highlights = myFixture.doHighlighting();
        var hasErrors = highlights.stream().anyMatch(h -> h.getSeverity().equals(HighlightSeverity.ERROR));
        assertFalse("Scaffolded union default branch must compile with zero errors", hasErrors);
    }

    public void testNestedCompoundSchemaSkeletonGeneration() {
        myFixture.configureByText(
            "nested_skeleton.stvn",
            """
            {
              :defs {
                :Coord :Tuple( :Float :Float )
              }
              :type :Map( :String :Coord )
              :body <caret>
            }
            """);

        var intention = new StvnSchemaSkeletonIntentionAction();
        var element = myFixture.getFile().findElementAt(myFixture.getCaretOffset());
        assertNotNull(element);
        assertTrue(intention.isAvailable(getProject(), myFixture.getEditor(), element));

        myFixture.launchAction(intention);

        myFixture.checkResult(
            """
            {
              :defs {
                :Coord :Tuple( :Float :Float )
              }
              :type :Map( :String :Coord )
              :body {
                [ "placeholder" (
                  0.0
                  0.0
                ) ]
              }
            }
            """);

        var highlights = myFixture.doHighlighting();
        var hasErrors = highlights.stream().anyMatch(h -> h.getSeverity().equals(HighlightSeverity.ERROR));
        assertFalse("Scaffolded nested coordinate map must compile with zero errors", hasErrors);
    }

    public void testOptionAndEitherSchemaSkeletonGeneration() {
        myFixture.configureByText(
            "sum_skeleton.stvn",
            """
            {
              :type :Tuple( :Option( :Int ) :Either( :String :Boolean ) )
              :body <caret>
            }
            """);

        var intention = new StvnSchemaSkeletonIntentionAction();
        var element = myFixture.getFile().findElementAt(myFixture.getCaretOffset());
        assertNotNull(element);
        assertTrue(intention.isAvailable(getProject(), myFixture.getEditor(), element));

        myFixture.launchAction(intention);

        myFixture.checkResult(
            """
            {
              :type :Tuple( :Option( :Int ) :Either( :String :Boolean ) )
              :body (
                #Some 0
                #Right #FALSE
              )
            }
            """);

        var highlights = myFixture.doHighlighting();
        var hasErrors = highlights.stream().anyMatch(h -> h.getSeverity().equals(HighlightSeverity.ERROR));
        assertFalse("Scaffolded sum types must compile with zero errors", hasErrors);
    }

    public void testEnumSchemaSkeletonGeneration() {
        myFixture.configureByText(
            "enum_skeleton.stvn",
            """
            {
              :type :Enum [ #Active #Suspended #Archived ]
              :body <caret>
            }
            """);

        var intention = new StvnSchemaSkeletonIntentionAction();
        var element = myFixture.getFile().findElementAt(myFixture.getCaretOffset());
        assertNotNull(element);
        assertTrue(intention.isAvailable(getProject(), myFixture.getEditor(), element));

        myFixture.launchAction(intention);

        myFixture.checkResult(
            """
            {
              :type :Enum [ #Active #Suspended #Archived ]
              :body #Active
            }
            """);

        var highlights = myFixture.doHighlighting();
        var hasErrors = highlights.stream().anyMatch(h -> h.getSeverity().equals(HighlightSeverity.ERROR));
        assertFalse("Scaffolded enum must default to first variant tag with zero errors", hasErrors);
    }

    public void testIntentionUnavailableWhenBodyPopulated() {
        myFixture.configureByText(
            "populated_body.stvn",
            """
            {
              :type :Int32
              :body 42<caret>
            }
            """);

        var intention = new StvnSchemaSkeletonIntentionAction();
        var element = myFixture.getFile().findElementAt(myFixture.getCaretOffset());
        assertNotNull(element);
        assertFalse("Intention must not be available when body already has valid content",
                    intention.isAvailable(getProject(), myFixture.getEditor(), element));
    }

    public void testDateTimeOffsetHighlightingAndInlays() {
        // 1. Valid :AppDateTimeOffset with Inlay Hints
        var validCode = """
            {
              :defs {
                :use [ :org/stvnadore/prelude { #strip } ]
                :AppDateTimeOffset { #offset } :DateTime
              }
              :type :Seq( :AppDateTimeOffset )
              :body [ "2026-03-06T15:53:08Z"<hint text=":AppDateTimeOffset (-> { #offset } :DateTime)"/> "2026-03-06T15:53:08-06:00"<hint text=":AppDateTimeOffset (-> { #offset } :DateTime)"/> ]<hint text=":Seq( :AppDateTimeOffset )"/>
            }
            """;
        assertRootInlayHints(validCode);

        // 2. Invalid Zone Brackets Rejection & Precise Sub-Token Error Range
        var invalidCode = """
            {
              :defs {
                :use [ :org/stvnadore/prelude { #strip } ]
                :AppDateTimeOffset { #offset } :DateTime
              }
              :type :Seq( :AppDateTimeOffset )
              :body [ "2026-03-15T08:00:00-05:00[America/Chicago]" ]
            }
            """;
        myFixture.configureByText("datetime_offset_invalid.stvn", invalidCode);
        var highlights = myFixture.doHighlighting();
        var errorHighlights = highlights.stream()
            .filter(h -> h.getSeverity().equals(HighlightSeverity.ERROR))
            .toList();
        assertEquals(1, errorHighlights.size());
        var error = errorHighlights.get(0);
        assertTrue("Expected unified 3-part { #offset } :DateTime error, got: " + error.getDescription(),
            error.getDescription() != null
                && error.getDescription().contains("Invalid { #offset } :DateTime literal: IANA time zone brackets '[...]' are prohibited"));
        
        var documentText = myFixture.getEditor().getDocument().getText();
        var targetText = documentText.substring(error.getStartOffset(), error.getEndOffset());
        assertEquals("\"2026-03-15T08:00:00-05:00[America/Chicago]\"", targetText);
    }

    public void testDateTimeZonedHighlightingAndInlays() {
        // 1. Valid :AppDateTimeZoned with Inlay Hints
        var validCode = """
            {
              :defs {
                :use [ :org/stvnadore/prelude { #strip } ]
                :AppDateTimeZoned { #zoned } :DateTime
              }
              :type :Seq( :AppDateTimeZoned )
              :body [ "2026-03-15T08:00:00[America/Chicago]"<hint text=":AppDateTimeZoned (-> { #zoned } :DateTime)"/> "2026-08-18T18:30:00[Europe/London]"<hint text=":AppDateTimeZoned (-> { #zoned } :DateTime)"/> ]<hint text=":Seq( :AppDateTimeZoned )"/>
            }
            """;
        assertRootInlayHints(validCode);

        // 2. Explicit Offset Rejection
        var invalidOffsetCode = """
            {
              :defs {
                :use [ :org/stvnadore/prelude { #strip } ]
                :AppDateTimeZoned { #zoned } :DateTime
              }
              :type :Seq( :AppDateTimeZoned )
              :body [ "2026-03-15T08:00:00-05:00[America/Chicago]" ]
            }
            """;
        myFixture.configureByText("datetime_zoned_invalid_offset.stvn", invalidOffsetCode);
        var highlights = myFixture.doHighlighting();
        var error = highlights.stream().filter(h -> h.getSeverity().equals(HighlightSeverity.ERROR)).findFirst().orElseThrow();
        assertTrue("Expected unified 3-part { #zoned } :DateTime offset prohibition error, got: " + error.getDescription(),
            error.getDescription() != null
                && error.getDescription().contains("Invalid { #zoned } :DateTime literal: UTC offset ('Z' or '±HH:mm') is prohibited"));

        // 3. Missing Zone Brackets Rejection
        var missingZoneCode = """
            {
              :defs {
                :use [ :org/stvnadore/prelude { #strip } ]
                :AppDateTimeZoned { #zoned } :DateTime
              }
              :type :Seq( :AppDateTimeZoned )
              :body [ "2026-03-08T02:30:00" ]
            }
            """;
        myFixture.configureByText("datetime_zoned_gap.stvn", missingZoneCode);
        var gapHighlights = myFixture.doHighlighting();
        var gapError = gapHighlights.stream().filter(h -> h.getSeverity().equals(HighlightSeverity.ERROR)).findFirst().orElseThrow();
        assertTrue("Expected unified 3-part { #zoned } :DateTime missing zone error, got: " + gapError.getDescription(),
            gapError.getDescription() != null
                && gapError.getDescription().contains("Invalid { #zoned } :DateTime literal: missing required IANA time zone '[Region/City]'"));
    }

    public void testDateTimeAuditedHighlightingAndInlays() {
        // 1. Valid :AppDateTimeAudited with Inlay Hints
        var validCode = """
            {
              :defs {
                :use [ :org/stvnadore/prelude { #strip } ]
                :AppDateTimeAudited { #audited } :DateTime
              }
              :type :Seq( :AppDateTimeAudited )
              :body [ "2026-03-15T08:00:00-05:00[America/Chicago]"<hint text=":AppDateTimeAudited (-> { #audited } :DateTime)"/> "2026-01-15T08:00:00-06:00[America/Chicago]"<hint text=":AppDateTimeAudited (-> { #audited } :DateTime)"/> ]<hint text=":Seq( :AppDateTimeAudited )"/>
            }
            """;
        assertRootInlayHints(validCode);

        // 2. Missing Zone Rejection
        var missingZoneCode = """
            {
              :defs {
                :use [ :org/stvnadore/prelude { #strip } ]
                :AppDateTimeAudited { #audited } :DateTime
              }
              :type :Seq( :AppDateTimeAudited )
              :body [ "2026-03-15T08:00:00-05:00" ]
            }
            """;
        myFixture.configureByText("datetime_audited_missing_zone.stvn", missingZoneCode);
        var missingZoneHighlights = myFixture.doHighlighting();
        var missingZoneError = missingZoneHighlights.stream().filter(h -> h.getSeverity().equals(HighlightSeverity.ERROR)).findFirst().orElseThrow();
        assertTrue("Expected unified 3-part { #audited } :DateTime missing zone error, got: " + missingZoneError.getDescription(),
            missingZoneError.getDescription() != null
                && missingZoneError.getDescription().contains("Invalid { #audited } :DateTime literal: missing required IANA time zone '[Region/City]'"));

        // 3. Missing Offset Rejection
        var missingOffsetCode = """
            {
              :defs {
                :use [ :org/stvnadore/prelude { #strip } ]
                :AppDateTimeAudited { #audited } :DateTime
              }
              :type :Seq( :AppDateTimeAudited )
              :body [ "2026-03-15T08:00:00[America/Chicago]" ]
            }
            """;
        myFixture.configureByText("datetime_audited_contradictory.stvn", missingOffsetCode);
        var contradictoryHighlights = myFixture.doHighlighting();
        var contradictoryError = contradictoryHighlights.stream().filter(h -> h.getSeverity().equals(HighlightSeverity.ERROR)).findFirst().orElseThrow();
        assertTrue("Expected unified 3-part { #audited } :DateTime missing offset error, got: " + contradictoryError.getDescription(),
            contradictoryError.getDescription() != null
                && contradictoryError.getDescription().contains("Invalid { #audited } :DateTime literal: missing required UTC offset ('Z' or '±HH:mm')"));
        
        var documentText = myFixture.getEditor().getDocument().getText();
        var targetText = documentText.substring(contradictoryError.getStartOffset(), contradictoryError.getEndOffset());
        assertEquals("\"2026-03-15T08:00:00[America/Chicago]\"", targetText);
    }

    public void testDateTimeScaffoldingTemplates() {
        myFixture.configureByText(
            "temporal_skeleton.stvn",
            """
            {
              :defs {
                :use [ :org/stvnadore/prelude { #strip } ]
                :AppDateTimeOffset  { #offset } :DateTime
                :AppDateTimeZoned   { #zoned } :DateTime
                :AppDateTimeAudited { #audited } :DateTime
              }
              :type :Tuple( :AppDateTimeOffset :AppDateTimeZoned :AppDateTimeAudited )
              :body <caret>
            }
            """);

        var intention = new StvnSchemaSkeletonIntentionAction();
        var element = myFixture.getFile().findElementAt(myFixture.getCaretOffset());
        assertNotNull(element);
        assertTrue(intention.isAvailable(getProject(), myFixture.getEditor(), element));

        myFixture.launchAction(intention);

        myFixture.checkResult(
            """
            {
              :defs {
                :use [ :org/stvnadore/prelude { #strip } ]
                :AppDateTimeOffset  { #offset } :DateTime
                :AppDateTimeZoned   { #zoned } :DateTime
                :AppDateTimeAudited { #audited } :DateTime
              }
              :type :Tuple( :AppDateTimeOffset :AppDateTimeZoned :AppDateTimeAudited )
              :body (
                "2026-08-18T18:00:00-05:00"
                "2026-08-18T18:00:00[America/Chicago]"
                "2026-08-18T18:00:00-05:00[America/Chicago]"
              )
            }
            """);

        var highlights = myFixture.doHighlighting();
        var hasErrors = highlights.stream().anyMatch(h -> h.getSeverity().equals(HighlightSeverity.ERROR));
        assertFalse("Scaffolded temporal tripartite types must compile with zero errors, got: " + highlights.stream().map(h -> h.getSeverity() + ":" + h.getDescription()).toList(), hasErrors);
    }

    public void testHoverDocumentationForBuiltInTemporalTypes() {
        myFixture.configureByText("temporal_hover.stvn",
            """
            {
              :defs {
                :AppOffset  { #offset } :DateTime
                :AppZoned   { #zoned } :DateTime
                :AppAudited { #audited } :DateTime
              }
              :type :Tuple( :DateTime :TimeEpoch :DateTimeOffset )
              :body (
                "2026-08-18T18:00:00-05:00"
                1755532800
                "2026-08-18T18:00:00-05:00"
              )
            }
            """
        );
        var provider = new org.stvnadore.plugin.documentation.StvnDocumentationProvider();
        var text = myFixture.getEditor().getDocument().getText();

        // 1. Built-in canonical :DateTime
        var offset1 = text.indexOf(":DateTime ");
        var elem1 = myFixture.getFile().findElementAt(offset1);
        assertNotNull(elem1);
        var doc1 = provider.generateDoc(elem1, elem1);
        assertNotNull(doc1);
        assertTrue(doc1.contains("Built-in Temporal:</b> :DateTime"));
        assertTrue(doc1.contains("#offset"));
        var quick1 = provider.getQuickNavigateInfo(elem1, elem1);
        assertNotNull(quick1);
        assertTrue(quick1.contains(":DateTime"));

        // 2. Built-in canonical :TimeEpoch
        var offset2 = text.indexOf(":TimeEpoch");
        var elem2 = myFixture.getFile().findElementAt(offset2);
        assertNotNull(elem2);
        var doc2 = provider.generateDoc(elem2, elem2);
        assertNotNull(doc2);
        assertTrue(doc2.contains("Built-in Temporal:</b> :TimeEpoch"));
        assertTrue(doc2.contains("#s"));

        // 3. Undeclared legacy :DateTimeOffset must NOT produce primitive doc card
        var offset3 = text.indexOf(":DateTimeOffset");
        var elem3 = myFixture.getFile().findElementAt(offset3);
        assertNotNull(elem3);
        var doc3 = provider.generateDoc(elem3, elem3);
        assertNull("Undeclared legacy temporal keyword must not have primitive doc card", doc3);
    }

    public void testMultiErrorSequenceHighlightingAndInlayResilience() {
        var code = """
            {
              :type :Seq( :Int )
              :body [
                10
                20.5
                30
                "invalid_string"
                50
              ]
            }
            """;
        myFixture.configureByText("multi_error_seq.stvn", code);

        // 1. Assert exactly 2 concurrent ERROR highlights
        var highlights = myFixture.doHighlighting();
        var errors = highlights.stream()
            .filter(h -> h.getSeverity().equals(HighlightSeverity.ERROR))
            .toList();
        assertEquals("Expected exactly 2 concurrent errors in sequence", 2, errors.size());

        // 2. Verify Error #1 (Float literal)
        var err1 = errors.get(0);
        assertTrue(err1.getDescription() != null
            && (err1.getDescription().contains("expected scalar :Int, found scalar :Float")
                || err1.getDescription().contains("Expected integer, got float")));
        var doc = myFixture.getEditor().getDocument().getText();
        assertEquals("20.5", doc.substring(err1.getStartOffset(), err1.getEndOffset()));

        // 3. Verify Error #2 (String literal)
        var err2 = errors.get(1);
        assertTrue(err2.getDescription() != null
            && (err2.getDescription().contains("expected scalar :Int, found scalar :String")
                || err2.getDescription().contains("Expected integer, got string")));
        assertEquals("\"invalid_string\"", doc.substring(err2.getStartOffset(), err2.getEndOffset()));

        // 4. Verify Inlay Hints render on valid sibling elements
        var annotatedCode = """
            {
              :type :Seq( :Int )
              :body [
                10<hint text=":Int"/>
                20.5
                30<hint text=":Int"/>
                "invalid_string"
                50<hint text=":Int"/>
              ]<hint text=":Seq( :Int )"/>
            }
            """;
        myFixture.configureByText("multi_error_seq_hints.stvn", annotatedCode);
        runInlayVerification();
    }

    public void testMultiErrorTuplePositionalSlots() {
        var code = """
            {
              :type :Tuple( :Int :String :Boolean :Float )
              :body (
                "not_an_int"
                "valid_string"
                12345
                3.14159
              )
            }
            """;
        myFixture.configureByText("multi_error_tuple.stvn", code);

        var highlights = myFixture.doHighlighting();
        var errors = highlights.stream()
            .filter(h -> h.getSeverity().equals(HighlightSeverity.ERROR))
            .toList();
        assertEquals("Expected exactly 2 concurrent errors across tuple slots", 2, errors.size());

        var doc = myFixture.getEditor().getDocument().getText();

        // Slot 0 error check
        var err0 = errors.get(0);
        assertTrue(err0.getDescription() != null
            && (err0.getDescription().contains("expected scalar :Int, found scalar :String")
                || err0.getDescription().contains("Expected integer, got string")));
        assertEquals("\"not_an_int\"", doc.substring(err0.getStartOffset(), err0.getEndOffset()));

        // Slot 2 error check
        var err2 = errors.get(1);
        assertTrue(err2.getDescription() != null
            && (err2.getDescription().contains("expected scalar :Boolean, found scalar :Int")
                || err2.getDescription().contains("Expected boolean, got integer")));
        assertEquals("12345", doc.substring(err2.getStartOffset(), err2.getEndOffset()));

        // Verify Inlay Hints on valid slots 1 and 3
        var annotatedCode = """
            {
              :type :Tuple( :Int :String :Boolean :Float )
              :body (
                "not_an_int"
                "valid_string"<hint text=":String"/>
                12345
                3.14159<hint text=":Float"/>
              )<hint text=":Tuple( :Int :String :Boolean :Float )"/>
            }
            """;
        myFixture.configureByText("multi_error_tuple_hints.stvn", annotatedCode);
        runInlayVerification();
    }

    public void testMultiErrorMapDuplicateKeysAndInvalidValues() {
        var code = """
            {
              :type :Map( :String :Int )
              :body {
                [ "alpha" 100 ]
                [ "beta"  "not_an_int" ]
                [ "alpha" 300 ]
              }
            }
            """;
        myFixture.configureByText("multi_error_map.stvn", code);

        var highlights = myFixture.doHighlighting();
        var errors = highlights.stream()
            .filter(h -> h.getSeverity().equals(HighlightSeverity.ERROR))
            .toList();
        assertEquals("Expected duplicate key error and type mismatch error simultaneously", 2, errors.size());

        var doc = myFixture.getEditor().getDocument().getText();
        var hasDuplicateKeyError = errors.stream()
            .anyMatch(h -> h.getDescription() != null && h.getDescription().contains("Duplicate map key detected") &&
                           doc.substring(h.getStartOffset(), h.getEndOffset()).equals("\"alpha\""));
        var hasTypeMismatchError = errors.stream()
            .anyMatch(h -> h.getDescription() != null
                           && (h.getDescription().contains("expected scalar :Int, found scalar :String")
                               || h.getDescription().contains("Expected integer, got string")) &&
                           doc.substring(h.getStartOffset(), h.getEndOffset()).equals("\"not_an_int\""));

        assertTrue("Duplicate key must be highlighted", hasDuplicateKeyError);
        assertTrue("Type mismatch must be highlighted", hasTypeMismatchError);
    }

    public void testMultiErrorDiagnosticThresholdLimiting() {
        var sb = new StringBuilder("{\n  :type :Seq( :Int )\n  :body [\n");
        for (int i = 0; i < 110; i++) {
            sb.append("    \"string_error_").append(i).append("\"\n");
        }
        sb.append("  ]\n}\n");

        myFixture.configureByText("threshold_test.stvn", sb.toString());
        var highlights = myFixture.doHighlighting();

        var warnings = highlights.stream()
            .filter(h -> h.getSeverity().equals(HighlightSeverity.WARNING))
            .toList();
        assertTrue("Expected threshold truncation warning", 
            warnings.stream().anyMatch(w -> w.getDescription() != null && w.getDescription().contains("Diagnostic threshold limit")));
    }

    public void testHoverDocumentationForTypeReferencesInMapInv() {
        myFixture.addFileToProject(
            "network_primitives.stvn_di",
            """
            {
              :meta {
                #name "network_primitives"
                #kind #DEFS_INCLUDE
              }
              :defs {
                :package :net/prim {
                  :BitFlag        :Int
                  :UnixPermission :Int
                  :Port           { #minIncl 1 #maxExcl 65536 } :Int
                  :HostName       { #regex "^[a-zA-Z0-9.-]+$" } :String
                  :Protocol       :Enum [ #HTTP #HTTPS #TCP #UDP ]
                }
              }
            }
            """);
        myFixture.configureByText(
            "uhoh.stvn_i",
            """
            {
              :meta {
                #name "uhoh"
                #kind #BODY_INCLUDE
              }
              :defs {
                :include ["network_primitives.stvn_di"]
                :use [ :net/prim { :HostName :RemoteHost } ]
                :IPv4 { #regex "^(?:[0-9]{1,3}\\\\.){3}[0-9]{1,3}$" } :String
                :RouteTable :Map( :RemoteHost :IpAddress )
                :IpAddress :Union( :IPv4 :String )
              }
 
              :type :Tuple(
                :RouteTable
              )
 
              :body (
                {
                  [ "auth.internal" #1 "10.0.0.1" ]
                  [ "db.internal" #2 "100.000.000.002" ]
                }
              )
            }
            """);

        var text = myFixture.getEditor().getDocument().getText();
        var routeTableDefIdx = text.indexOf(":RouteTable :Map(");
        assertTrue(routeTableDefIdx != -1);

        var provider = new org.stvnadore.plugin.documentation.StvnDocumentationProvider();

        // 1. Hover over :RemoteHost (inside :RouteTable :Map( :RemoteHost :IpAddress ))
        var remoteHostOffset = text.indexOf(":RemoteHost", routeTableDefIdx);
        var remoteHostElem = myFixture.getFile().findElementAt(remoteHostOffset);
        assertNotNull(remoteHostElem);
        var customDocElem = provider.getCustomDocumentationElement(myFixture.getEditor(), myFixture.getFile(), remoteHostElem, remoteHostOffset);
        assertNotNull("Custom doc element for :RemoteHost in :Map is null", customDocElem);
        var remoteHostDoc = provider.generateDoc(customDocElem, remoteHostElem);
        assertNotNull("Hover documentation for :RemoteHost in :Map is null", remoteHostDoc);
        assertTrue("Doc must contain Renamed Reference", remoteHostDoc.contains("Renamed Reference:</b> :RemoteHost &rarr; :net/prim/HostName"));
        assertTrue("Doc must contain Source Namespace", remoteHostDoc.contains("Source Namespace:</b> :net/prim"));
        assertTrue("Doc must contain chained Type Alias", remoteHostDoc.contains("Type Alias:</b> :HostName"));
        assertTrue("Doc must contain underlying structure", remoteHostDoc.contains("Underlying Structure:</b> :String"));

        // 2. Hover over :IpAddress on line 5 (inside :RouteTable :Map( :RemoteHost :IpAddress ))
        var ipAddressOffset = text.indexOf(":IpAddress", routeTableDefIdx);
        var ipAddressElem = myFixture.getFile().findElementAt(ipAddressOffset);
        assertNotNull(ipAddressElem);
        var ipCustomDocElem = provider.getCustomDocumentationElement(myFixture.getEditor(), myFixture.getFile(), ipAddressElem, ipAddressOffset);
        assertNotNull("Custom doc element for :IpAddress in :Map is null", ipCustomDocElem);
        var ipAddressDoc = provider.generateDoc(ipCustomDocElem, ipAddressElem);
        assertNotNull("Hover documentation for :IpAddress in :Map is null", ipAddressDoc);
        assertTrue("Doc must contain Type Alias", ipAddressDoc.contains("Type Alias:</b> :IpAddress"));
        assertTrue("Doc must contain underlying structure", ipAddressDoc.contains("Underlying Structure:</b> :Union( :IPv4 :String )"));
    }

    public void testHoverDocumentationForTypeReferencesInUnion() {
        myFixture.addFileToProject(
            "network_primitives.stvn_di",
            """
            {
              :meta {
                #name "network_primitives"
                #kind #DEFS_INCLUDE
              }
              :defs {
                :package :net/prim {
                  :HostName { #regex "^[a-zA-Z0-9.-]+$" } :String
                }
              }
            }
            """);
        myFixture.configureByText(
            "uhoh.stvn_i",
            """
            {
              :meta {
                #name "uhoh"
                #kind #BODY_INCLUDE
              }
              :defs {
                :include ["network_primitives.stvn_di"]
                :use [ :net/prim { :HostName :RemoteHost } ]
                :IPv4 { #regex "^(?:[0-9]{1,3}\\\\.){3}[0-9]{1,3}$" } :String
                :RouteTable :Map( :RemoteHost :IpAddress )
                :IpAddress :Union( :IPv4 :String )
              }

              :type :Tuple(
                :RouteTable
              )

              :body (
                {
                  [ "auth.internal" #1 "10.0.0.1" ]
                }
              )
            }
            """);

        var text = myFixture.getEditor().getDocument().getText();
        var unionDefIdx = text.indexOf(":IpAddress :Union(");
        assertTrue(unionDefIdx != -1);

        var provider = new org.stvnadore.plugin.documentation.StvnDocumentationProvider();

        // Hover over :IPv4 on line 6 (inside :IpAddress :Union( :IPv4 :String ))
        var ipv4Offset = text.indexOf(":IPv4", unionDefIdx);
        var ipv4Elem = myFixture.getFile().findElementAt(ipv4Offset);
        assertNotNull(ipv4Elem);
        var customDocElem = provider.getCustomDocumentationElement(myFixture.getEditor(), myFixture.getFile(), ipv4Elem, ipv4Offset);
        assertNotNull(customDocElem);
        var ipv4Doc = provider.generateDoc(customDocElem, ipv4Elem);
        assertNotNull("Hover documentation for :IPv4 in :Union is null", ipv4Doc);
        assertTrue("Doc must contain Type Alias", ipv4Doc.contains("Type Alias:</b> :IPv4"));
        assertTrue("Doc must contain underlying structure", ipv4Doc.contains("Underlying Structure:</b> :String"));
    }

    public void testHoverDocumentationForTypeReferencesInTuple() {
        myFixture.addFileToProject(
            "network_primitives.stvn_di",
            """
            {
              :meta {
                #name "network_primitives"
                #kind #DEFS_INCLUDE
              }
              :defs {
                :package :net/prim {
                  :HostName { #regex "^[a-zA-Z0-9.-]+$" } :String
                }
              }
            }
            """);
        myFixture.configureByText(
            "uhoh.stvn_i",
            """
            {
              :meta {
                #name "uhoh"
                #kind #BODY_INCLUDE
              }
              :defs {
                :include ["network_primitives.stvn_di"]
                :use [ :net/prim { :HostName :RemoteHost } ]
                :IPv4 { #regex "^(?:[0-9]{1,3}\\\\.){3}[0-9]{1,3}$" } :String
                :RouteTable :Map( :RemoteHost :IpAddress )
                :IpAddress :Union( :IPv4 :String )
              }

              :type :Tuple(
                :RouteTable
              )

              :body (
                {
                  [ "auth.internal" #1 "10.0.0.1" ]
                }
              )
            }
            """);

        var text = myFixture.getEditor().getDocument().getText();
        var typeTupleIdx = text.indexOf(":type :Tuple(");
        assertTrue(typeTupleIdx != -1);

        var provider = new org.stvnadore.plugin.documentation.StvnDocumentationProvider();

        // Hover over :RouteTable on line 10 (inside :type :Tuple( :RouteTable ))
        var routeTableOffset = text.indexOf(":RouteTable", typeTupleIdx);
        var routeTableElem = myFixture.getFile().findElementAt(routeTableOffset);
        assertNotNull(routeTableElem);
        var customDocElem = provider.getCustomDocumentationElement(myFixture.getEditor(), myFixture.getFile(), routeTableElem, routeTableOffset);
        assertNotNull(customDocElem);
        var routeTableDoc = provider.generateDoc(customDocElem, routeTableElem);
        assertNotNull("Hover documentation for :RouteTable in :Tuple is null", routeTableDoc);
        assertTrue("Doc must contain Type Alias", routeTableDoc.contains("Type Alias:</b> :RouteTable"));
        assertTrue("Doc must contain underlying structure", routeTableDoc.contains("Underlying Structure:</b> :Map( :RemoteHost :IpAddress )"));
    }

    public void testGoToDefinitionForCompositeSchemaArguments() {
        myFixture.addFileToProject(
            "network_primitives.stvn_di",
            """
            {
              :meta {
                #name "network_primitives"
                #kind #DEFS_INCLUDE
              }
              :defs {
                :package :net/prim {
                  :HostName { #regex "^[a-zA-Z0-9.-]+$" } :String
                }
              }
            }
            """);
        myFixture.configureByText(
            "uhoh.stvn_i",
            """
            {
              :meta {
                #name "uhoh"
                #kind #BODY_INCLUDE
              }
              :defs {
                :include ["network_primitives.stvn_di"]
                :use [ :net/prim { :HostName :RemoteHost } ]
                :IPv4 { #regex "^(?:[0-9]{1,3}\\\\.){3}[0-9]{1,3}$" } :String
                :RouteTable :Map( :RemoteHost :IpAddress )
                :IpAddress :Union( :IPv4 :String )
              }

              :type :Tuple(
                :RouteTable
              )

              :body (
                {
                  [ "auth.internal" #1 "10.0.0.1" ]
                }
              )
            }
            """);

        var text = myFixture.getEditor().getDocument().getText();

        // 1. Navigation on :RemoteHost inside :Map(...) -> navigates to :use binding
        var routeTableDefIdx = text.indexOf(":RouteTable :Map(");
        var remoteHostOffset = text.indexOf(":RemoteHost", routeTableDefIdx);
        myFixture.getEditor().getCaretModel().moveToOffset(remoteHostOffset);
        var remoteRef = myFixture.getReferenceAtCaretPosition();
        assertNotNull("PsiReference not found for :RemoteHost in :Map", remoteRef);
        var resolvedRemote = remoteRef.resolve();
        assertNotNull("Could not resolve :RemoteHost in :Map", resolvedRemote);
        assertTrue("Resolved must be TypeKeyword", resolvedRemote instanceof org.stvnadore.psi.TypeKeyword);
        assertEquals(":RemoteHost", resolvedRemote.getText());
        assertTrue("Resolved parent must be UseMapAlias", resolvedRemote.getParent() instanceof org.stvnadore.psi.UseMapAlias);

        // 2. Navigation on :IPv4 inside :Union(...) -> navigates to :defs declaration
        var unionDefIdx = text.indexOf(":IpAddress :Union(");
        var ipv4Offset = text.indexOf(":IPv4", unionDefIdx);
        myFixture.getEditor().getCaretModel().moveToOffset(ipv4Offset);
        var ipv4Ref = myFixture.getReferenceAtCaretPosition();
        assertNotNull("PsiReference not found for :IPv4 in :Union", ipv4Ref);
        var resolvedIpv4 = ipv4Ref.resolve();
        assertNotNull("Could not resolve :IPv4 in :Union", resolvedIpv4);
        assertEquals(":IPv4", resolvedIpv4.getText());
        assertTrue("Resolved parent must be TypeDefinition", org.stvnadore.plugin.psi.StvnPsiUtils.getParentTypeDefinition(resolvedIpv4) != null);

        // 3. Navigation on :RouteTable inside :type :Tuple(...) -> navigates to :defs declaration
        var typeTupleIdx = text.indexOf(":type :Tuple(");
        var routeTableOffset = text.indexOf(":RouteTable", typeTupleIdx);
        myFixture.getEditor().getCaretModel().moveToOffset(routeTableOffset);
        var routeTableRef = myFixture.getReferenceAtCaretPosition();
        assertNotNull("PsiReference not found for :RouteTable in :Tuple", routeTableRef);
        var resolvedRouteTable = routeTableRef.resolve();
        assertNotNull("Could not resolve :RouteTable in :Tuple", resolvedRouteTable);
        assertEquals(":RouteTable", resolvedRouteTable.getText());
        assertTrue("Resolved parent must be TypeDefinition", org.stvnadore.plugin.psi.StvnPsiUtils.getParentTypeDefinition(resolvedRouteTable) != null);
    }

    public void testHoverDocumentationForBuiltInPrimitivesAndConstructors() {
        myFixture.configureByText(
            "primitives_constructors.stvn",
            """
            {
              :defs {
                :IPv4 :String
                :IpAddress :Union( :IPv4 :String )
              }
              :type :Tuple( :IpAddress :Map( :String :Int ) )
              :body ( #1 "10.0.0.1" { [ "a" 1 ] } )
            }
            """);

        var text = myFixture.getEditor().getDocument().getText();
        var provider = new org.stvnadore.plugin.documentation.StvnDocumentationProvider();

        // 1. Hover on :String (primitive)
        var strOffset = text.indexOf(":String");
        var strElem = myFixture.getFile().findElementAt(strOffset);
        assertNotNull(strElem);
        var strDocElem = provider.getCustomDocumentationElement(myFixture.getEditor(), myFixture.getFile(), strElem, strOffset);
        assertNotNull(strDocElem);
        var strDoc = provider.generateDoc(strDocElem, strElem);
        assertNotNull("Hover documentation for :String is null", strDoc);
        assertTrue(strDoc.contains("Built-in String Type:</b> :String"));

        // 2. Hover on :Tuple (product constructor)
        var tupleOffset = text.indexOf(":Tuple(");
        var tupleElem = myFixture.getFile().findElementAt(tupleOffset);
        assertNotNull(tupleElem);
        var tupleDocElem = provider.getCustomDocumentationElement(myFixture.getEditor(), myFixture.getFile(), tupleElem, tupleOffset);
        assertNotNull(tupleDocElem);
        var tupleDoc = provider.generateDoc(tupleDocElem, tupleElem);
        assertNotNull("Hover documentation for :Tuple is null", tupleDoc);
        assertTrue(tupleDoc.contains("Product Type Constructor:</b> :Tuple"));

        // 3. Hover on :Map (collection constructor)
        var mapOffset = text.indexOf(":Map(");
        var mapElem = myFixture.getFile().findElementAt(mapOffset);
        assertNotNull(mapElem);
        var mapDocElem = provider.getCustomDocumentationElement(myFixture.getEditor(), myFixture.getFile(), mapElem, mapOffset);
        assertNotNull(mapDocElem);
        var mapDoc = provider.generateDoc(mapDocElem, mapElem);
        assertNotNull("Hover documentation for :Map is null", mapDoc);
        assertTrue(mapDoc.contains("Collection Constructor:</b> :Map"));
    }

    public void testPreludeHoverDocumentation() {
        myFixture.configureByText(
            "prelude_hover_test.stvn",
            """
            {
              :defs {
                :UserIp :IPv4
                :UserId :UuidLowerCase
                :SessionId :Ulid
                :Digest :Sha256LowerCase
                :AppVersion :SemVer
                :Contact :EmailLowerCase
                :HttpPort :Port
                :CompletionRate :Percentage
                :RiskScore :Probability
                :Price :Currency
                :GeoLat :Latitude
                :GeoLon :Longitude
              }
              :type :Tuple(
                :UserIp
                :UserId
                :SessionId
                :Digest
                :AppVersion
                :Contact
                :HttpPort
                :CompletionRate
                :RiskScore
                :Price
                :GeoLat
                :GeoLon
              )
              :body (
                "127.0.0.1"
                "123e4567-e89b-12d3-a456-426614174000"
                "01ARZ3NDEKTSV4RRFFQ69G5FAV"
                "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
                "1.0.0"
                "developer@stvnadore.org"
                8080
                99.5
                0.75
                19.99
                37.7749
                -122.4194
              )
            }
            """);

        var text = myFixture.getEditor().getDocument().getText();
        var provider = new org.stvnadore.plugin.documentation.StvnDocumentationProvider();

        // 1. Assert :IPv4 Hover
        var ipv4Offset = text.indexOf(":IPv4");
        var ipv4Elem = myFixture.getFile().findElementAt(ipv4Offset);
        assertNotNull(ipv4Elem);
        var ipv4DocElem = provider.getCustomDocumentationElement(myFixture.getEditor(), myFixture.getFile(), ipv4Elem, ipv4Offset);
        assertNotNull(ipv4DocElem);
        var ipv4Doc = provider.generateDoc(ipv4DocElem, ipv4Elem);
        assertNotNull("Hover doc for :IPv4 must not be null", ipv4Doc);
        assertTrue(ipv4Doc.contains("Standard Library Prelude:</b> :IPv4"));
        assertTrue(ipv4Doc.contains("dotted-quad IPv4 internet protocol address"));
        assertTrue(ipv4Doc.contains("0.0.0.0"));

        // 2. Assert :UuidLowerCase Hover
        var uuidOffset = text.indexOf(":UuidLowerCase");
        var uuidElem = myFixture.getFile().findElementAt(uuidOffset);
        assertNotNull(uuidElem);
        var uuidDocElem = provider.getCustomDocumentationElement(myFixture.getEditor(), myFixture.getFile(), uuidElem, uuidOffset);
        assertNotNull(uuidDocElem);
        var uuidDoc = provider.generateDoc(uuidDocElem, uuidElem);
        assertNotNull("Hover doc for :UuidLowerCase must not be null", uuidDoc);
        assertTrue(uuidDoc.contains("Standard Library Prelude:</b> :UuidLowerCase"));
        assertTrue(uuidDoc.contains("RFC 4122 Universally Unique Identifier"));

        // 3. Assert :Ulid Hover
        var ulidOffset = text.indexOf(":Ulid");
        var ulidElem = myFixture.getFile().findElementAt(ulidOffset);
        assertNotNull(ulidElem);
        var ulidDocElem = provider.getCustomDocumentationElement(myFixture.getEditor(), myFixture.getFile(), ulidElem, ulidOffset);
        assertNotNull(ulidDocElem);
        var ulidDoc = provider.generateDoc(ulidDocElem, ulidElem);
        assertNotNull("Hover doc for :Ulid must not be null", ulidDoc);
        assertTrue(ulidDoc.contains("Standard Library Prelude:</b> :Ulid"));
        assertTrue(ulidDoc.contains("Crockford's Base32"));

        // 4. Assert :Sha256LowerCase Hover
        var sha256Offset = text.indexOf(":Sha256LowerCase");
        var sha256Elem = myFixture.getFile().findElementAt(sha256Offset);
        assertNotNull(sha256Elem);
        var sha256DocElem = provider.getCustomDocumentationElement(myFixture.getEditor(), myFixture.getFile(), sha256Elem, sha256Offset);
        assertNotNull(sha256DocElem);
        var sha256Doc = provider.generateDoc(sha256DocElem, sha256Elem);
        assertNotNull("Hover doc for :Sha256LowerCase must not be null", sha256Doc);
        assertTrue(sha256Doc.contains("Standard Library Prelude:</b> :Sha256LowerCase"));
        assertTrue(sha256Doc.contains("SHA-256 cryptographic hash"));
        assertTrue(sha256Doc.contains("#SHA256_LOWER_CASE_REGEX"));

        // 5. Assert :SemVer Hover
        var semVerOffset = text.indexOf(":SemVer");
        var semVerElem = myFixture.getFile().findElementAt(semVerOffset);
        assertNotNull(semVerElem);
        var semVerDocElem = provider.getCustomDocumentationElement(myFixture.getEditor(), myFixture.getFile(), semVerElem, semVerOffset);
        assertNotNull(semVerDocElem);
        var semVerDoc = provider.generateDoc(semVerDocElem, semVerElem);
        assertNotNull("Hover doc for :SemVer must not be null", semVerDoc);
        assertTrue(semVerDoc.contains("Standard Library Prelude:</b> :SemVer"));
        assertTrue(semVerDoc.contains("Semantic Versioning 2.0.0"));

        // 6. Assert :EmailLowerCase Hover
        var emailOffset = text.indexOf(":EmailLowerCase");
        var emailElem = myFixture.getFile().findElementAt(emailOffset);
        assertNotNull(emailElem);
        var emailDocElem = provider.getCustomDocumentationElement(myFixture.getEditor(), myFixture.getFile(), emailElem, emailOffset);
        assertNotNull(emailDocElem);
        var emailDoc = provider.generateDoc(emailDocElem, emailElem);
        assertNotNull("Hover doc for :EmailLowerCase must not be null", emailDoc);
        assertTrue(emailDoc.contains("Standard Library Prelude:</b> :EmailLowerCase"));
        assertTrue(emailDoc.contains("RFC 5322 electronic mail address"));

        // 7. Assert :Port Hover
        var portOffset = text.indexOf(":Port");
        var portElem = myFixture.getFile().findElementAt(portOffset);
        assertNotNull(portElem);
        var portDocElem = provider.getCustomDocumentationElement(myFixture.getEditor(), myFixture.getFile(), portElem, portOffset);
        assertNotNull(portDocElem);
        var portDoc = provider.generateDoc(portDocElem, portElem);
        assertNotNull("Hover doc for :Port must not be null", portDoc);
        assertTrue(portDoc.contains("Standard Library Prelude:</b> :Port"));
        assertTrue(portDoc.contains("65535"));

        // 8. Assert :Percentage Hover
        var percOffset = text.indexOf(":Percentage");
        var percElem = myFixture.getFile().findElementAt(percOffset);
        assertNotNull(percElem);
        var percDocElem = provider.getCustomDocumentationElement(myFixture.getEditor(), myFixture.getFile(), percElem, percOffset);
        assertNotNull(percDocElem);
        var percDoc = provider.generateDoc(percDocElem, percElem);
        assertNotNull("Hover doc for :Percentage must not be null", percDoc);
        assertTrue(percDoc.contains("Standard Library Prelude:</b> :Percentage"));
        assertTrue(percDoc.contains("100.0"));

        // 9. Assert :Probability Hover
        var probOffset = text.indexOf(":Probability");
        var probElem = myFixture.getFile().findElementAt(probOffset);
        assertNotNull(probElem);
        var probDocElem = provider.getCustomDocumentationElement(myFixture.getEditor(), myFixture.getFile(), probElem, probOffset);
        assertNotNull(probDocElem);
        var probDoc = provider.generateDoc(probDocElem, probElem);
        assertNotNull("Hover doc for :Probability must not be null", probDoc);
        assertTrue(probDoc.contains("Standard Library Prelude:</b> :Probability"));
        assertTrue(probDoc.contains("1.0"));

        // 10. Assert :Currency Hover
        var currencyOffset = text.indexOf(":Currency");
        var currencyElem = myFixture.getFile().findElementAt(currencyOffset);
        assertNotNull(currencyElem);
        var currencyDocElem = provider.getCustomDocumentationElement(myFixture.getEditor(), myFixture.getFile(), currencyElem, currencyOffset);
        assertNotNull(currencyDocElem);
        var currencyDoc = provider.generateDoc(currencyDocElem, currencyElem);
        assertNotNull("Hover doc for :Currency must not be null", currencyDoc);
        assertTrue(currencyDoc.contains("Standard Library Prelude:</b> :Currency"));
        assertTrue(currencyDoc.contains("arbitrary-precision exact decimal currency amount"));

        // 11. Assert :Latitude Hover
        var latOffset = text.indexOf(":Latitude");
        var latElem = myFixture.getFile().findElementAt(latOffset);
        assertNotNull(latElem);
        var latDocElem = provider.getCustomDocumentationElement(myFixture.getEditor(), myFixture.getFile(), latElem, latOffset);
        assertNotNull(latDocElem);
        var latDoc = provider.generateDoc(latDocElem, latElem);
        assertNotNull("Hover doc for :Latitude must not be null", latDoc);
        assertTrue(latDoc.contains("Standard Library Prelude:</b> :Latitude"));
        assertTrue(latDoc.contains("-90.0"));

        // 12. Assert :Longitude Hover
        var lonOffset = text.indexOf(":Longitude");
        var lonElem = myFixture.getFile().findElementAt(lonOffset);
        assertNotNull(lonElem);
        var lonDocElem = provider.getCustomDocumentationElement(myFixture.getEditor(), myFixture.getFile(), lonElem, lonOffset);
        assertNotNull(lonDocElem);
        var lonDoc = provider.generateDoc(lonDocElem, lonElem);
        assertNotNull("Hover doc for :Longitude must not be null", lonDoc);
        assertTrue(lonDoc.contains("Standard Library Prelude:</b> :Longitude"));
        assertTrue(lonDoc.contains("-180.0"));
    }

    /**
     * Verifies that qualified prelude temporal paths (:org/stvnadore/prelude/DateTime and
     * :org/stvnadore/prelude/TimeEpoch) return null for both hover docs and quick navigate info.
     */
    public void testPseudoPreludeHoverReturnsNull() {
        var text = """
            {
              :defs {
                :MyDate {#offset} :org/stvnadore/prelude/DateTime
                :MyTime {#ns} :org/stvnadore/prelude/TimeEpoch
              }
              :type :Tuple ( :MyDate :MyTime )
              :body ( "2026-10-03T12:00:00Z" 1789241400000000000 )
            }
            """;
        myFixture.configureByText("pseudo_prelude_hover.stvn", text);
        var provider = new org.stvnadore.plugin.documentation.StvnDocumentationProvider();

        var dtOffset = text.indexOf(":org/stvnadore/prelude/DateTime");
        var dtElem = myFixture.getFile().findElementAt(dtOffset);
        assertNotNull(dtElem);
        var dtDocElem = provider.getCustomDocumentationElement(myFixture.getEditor(), myFixture.getFile(), dtElem, dtOffset);
        assertNotNull(dtDocElem);
        assertNull("Hover doc for :org/stvnadore/prelude/DateTime must be null", provider.generateDoc(dtDocElem, dtElem));
        assertNull("Quick navigate info for :org/stvnadore/prelude/DateTime must be null", provider.getQuickNavigateInfo(dtDocElem, dtElem));

        var teOffset = text.indexOf(":org/stvnadore/prelude/TimeEpoch");
        var teElem = myFixture.getFile().findElementAt(teOffset);
        assertNotNull(teElem);
        var teDocElem = provider.getCustomDocumentationElement(myFixture.getEditor(), myFixture.getFile(), teElem, teOffset);
        assertNotNull(teDocElem);
        assertNull("Hover doc for :org/stvnadore/prelude/TimeEpoch must be null", provider.generateDoc(teDocElem, teElem));
        assertNull("Quick navigate info for :org/stvnadore/prelude/TimeEpoch must be null", provider.getQuickNavigateInfo(teDocElem, teElem));
    }

    public void testUndefinedTypeInSchemaHighlightsTypeSection() {
        myFixture.configureByText(
            "undefined_type_in_type_section.stvn",
            """
            {
              :defs {
                :RemoteHost :String
                :IpAddress :String
                :RouteTable :Map( :RemoteHost :IpAddress )
              }

              :type :Tuple(
                :RouteTabl
              )

              :body (
                {
                  [ "auth.internal" "10.0.0.1" ]
                }
              )
            }
            """);

        var highlights = myFixture.doHighlighting();
        var text = myFixture.getEditor().getDocument().getText();
        var typeIdx = text.indexOf(":type");
        var routeTablOffset = text.indexOf(":RouteTabl", typeIdx);
        var routeTablEnd = routeTablOffset + ":RouteTabl".length();

        var bodyIdx = text.indexOf(":body");

        var foundTargetError = false;
        for (var info : highlights) {
            if (info.getSeverity().equals(HighlightSeverity.ERROR)) {
                var desc = info.getDescription();
                if (desc != null && desc.contains("Undefined type: :RouteTabl")) {
                    assertEquals("Error start offset must match :RouteTabl token", routeTablOffset, info.getStartOffset());
                    assertEquals("Error end offset must match :RouteTabl token", routeTablEnd, info.getEndOffset());
                    foundTargetError = true;
                }
                // Assert no errors intersect the :body section
                assertTrue("Error must not be painted in :body section! Found at offset: " + info.getStartOffset(),
                           info.getStartOffset() < bodyIdx);
            }
        }

        assertTrue("Expected 'Undefined type: :RouteTabl' annotation on :RouteTabl token not found", foundTargetError);
    }

    public void testUndefinedTypeInDefsHighlightsOffendingKeyword() {
        myFixture.configureByText(
            "undefined_type_in_defs.stvn",
            """
            {
              :defs {
                :RemoteHost :String
                :RouteTable :Map( :RemoteHost :UndefinedTarget )
              }

              :type :Tuple( :RouteTable )

              :body (
                {
                  [ "auth.internal" "10.0.0.1" ]
                }
              )
            }
            """);

        var highlights = myFixture.doHighlighting();
        var text = myFixture.getEditor().getDocument().getText();
        var undefinedOffset = text.indexOf(":UndefinedTarget");
        var undefinedEnd = undefinedOffset + ":UndefinedTarget".length();

        var bodyIdx = text.indexOf(":body");

        var foundTargetError = false;
        for (var info : highlights) {
            if (info.getSeverity().equals(HighlightSeverity.ERROR)) {
                var desc = info.getDescription();
                if (desc != null && desc.contains("Undefined type: :UndefinedTarget")) {
                    assertEquals("Error start offset must match :UndefinedTarget token in :defs", undefinedOffset, info.getStartOffset());
                    assertEquals("Error end offset must match :UndefinedTarget token in :defs", undefinedEnd, info.getEndOffset());
                    foundTargetError = true;
                }
                assertTrue("Error must not be painted in :body section! Found at offset: " + info.getStartOffset(),
                           info.getStartOffset() < bodyIdx);
            }
        }

        assertTrue("Expected 'Undefined type: :UndefinedTarget' annotation on RHS of :defs not found", foundTargetError);
    }

    public void testSha256ValidLiteralAndInlayHints() {
        myFixture.configureByText(
            "sha256_valid.stvn",
            """
            {
              :defs {
                :use [ :org/stvnadore/prelude { #strip } ]
                :Digest :Sha256LowerCase
              }
              :type :Tuple( :Digest )
              :body (
                "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
              )
            }
            """);

        var highlights = myFixture.doHighlighting();
        for (var info : highlights) {
            assertFalse("Expected 0 ERROR annotations for valid :Sha256LowerCase literal, but found: " + info.getDescription(),
                        info.getSeverity().equals(HighlightSeverity.ERROR));
        }

        var tuple = PsiTreeUtil.findChildOfType(myFixture.getFile(), org.stvnadore.psi.TupleLiteral.class);
        assertNotNull(tuple);
        var tupleValues = tuple.getValueList();
        assertFalse(tupleValues.isEmpty());
        var elementValue = tupleValues.get(0);
        var resolvedType = org.stvnadore.plugin.reference.StvnTypeResolver.resolveValueType(elementValue);
        assertEquals(":Digest (-> :Sha256LowerCase)", resolvedType);
    }

    public void testSha256InvalidLengthDiagnostic() {
        myFixture.configureByText(
            "sha256_invalid_length.stvn",
            """
            {
              :defs {
                :use [ :org/stvnadore/prelude { #strip } ]
                :Digest :Sha256LowerCase
              }
              :type :Tuple( :Digest )
              :body (
                "da39a3ee5e6b4b0d3255bfef95601890afd80709"
              )
            }
            """);

        var highlights = myFixture.doHighlighting();
        var foundError = false;
        var text = myFixture.getEditor().getDocument().getText();
        var litOffset = text.indexOf("\"da39a3ee5e6b4b0d3255bfef95601890afd80709\"");

        for (var info : highlights) {
            if (info.getSeverity().equals(HighlightSeverity.ERROR)) {
                var desc = info.getDescription();
                if (desc != null) {
                    foundError = true;
                    assertEquals("Error start offset must target invalid string literal", litOffset, info.getStartOffset());
                }
            }
        }
        assertTrue("Expected error diagnostic for 40-character legacy digest under :Sha256LowerCase", foundError);
    }

    public void testSha256NonHexCharacterDiagnostic() {
        myFixture.configureByText(
            "sha256_non_hex.stvn",
            """
            {
              :defs {
                :use [ :org/stvnadore/prelude { #strip } ]
                :Digest :Sha256LowerCase
              }
              :type :Tuple( :Digest )
              :body (
                "ga7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
              )
            }
            """);

        var highlights = myFixture.doHighlighting();
        var foundError = false;
        var text = myFixture.getEditor().getDocument().getText();
        var litOffset = text.indexOf("\"ga7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad\"");

        for (var info : highlights) {
            if (info.getSeverity().equals(HighlightSeverity.ERROR)) {
                var desc = info.getDescription();
                if (desc != null) {
                    foundError = true;
                    assertEquals("Error start offset must target invalid string literal", litOffset, info.getStartOffset());
                }
            }
        }
        assertTrue("Expected error diagnostic for non-hex character in :Sha256LowerCase literal", foundError);
    }

    public void testUhohEightAryTupleInlayHintPlacements() {
        setUseLongFormSumTypes(true);
        myFixture.configureByText(
            "uhoh_inlays.stvn",
            """
            {
              :defs {
                #Some  :Int 1
                #None  :Int 2
                #Left  :Int 3
                #Right :Int 4
                #TRUE  :Int 5
                #FALSE :Int 6
                #True  :Int 7
                #False :Int 8
              }

              :type :Tuple(
                :Int
                :Int
                :Int
                :Int
                :Int
                :Int
                :Int
                :Int
              )

              :body (
                #Some<hint text=":Int"/>
                #None<hint text=":Int"/>
                #Left<hint text=":Int"/>
                #Right<hint text=":Int"/>
                #TRUE<hint text=":Int"/>
                #FALSE<hint text=":Int"/>
                #True<hint text=":Int"/>
                #False<hint text=":Int"/>
              )<hint text=":Tuple( :Int :Int :Int :Int :Int :Int :Int :Int )"/>
            }
            """);
        runInlayVerification();
    }

    public void testTrueSumContainerSuppressesInnerBadges() {
        setUseLongFormSumTypes(true);
        myFixture.configureByText(
            "true_sum_suppression.stvn",
            """
            {
              :defs {
                :Int32 :Int
                :OptInt :Option( :Int32 )
                :Disjoint :Either( :String :Int32 )
              }
              :type :Tuple( :OptInt :Disjoint )
              :body (
                #Some 42<hint text=":OptInt #Some (-> :Int32 -> :Int)"/>
                #Right 100<hint text=":Disjoint #Right (-> :Int32 -> :Int)"/>
              )<hint text=":Tuple( :OptInt :Disjoint )"/>
            }
            """);
        runInlayVerification();
    }

    public void testUnspooledProductWithNestedTrueSum() {
        setUseLongFormSumTypes(true);
        myFixture.configureByText(
            "unspooled_with_sum.stvn",
            """
            {
              :defs {
                #Some :Int 1
                :OptText :Option( :String )
              }
              :type :Tuple( :Int :OptText )
              :body (
                #Some<hint text=":Int"/>
                #Some "payload"<hint text=":OptText #Some (-> :String)"/>
              )<hint text=":Tuple( :Int :OptText )"/>
            }
            """);
        runInlayVerification();
    }

    public void testDeeplyNestedUnspooledEitherStructure() {
        setUseLongFormSumTypes(true);
        myFixture.configureByText(
            "nested_either_unspool.stvn",
            """
            {
              :defs {
                #Left :Int 10
                #Right :Int 20
              }
              :type :Tuple( :Int :Int :Int :Int :Int )
              :body (
                #Left<hint text=":Int"/>
                #Right<hint text=":Int"/>
                #Left<hint text=":Int"/>
                #Right<hint text=":Int"/>
                30<hint text=":Int"/>
              )<hint text=":Tuple( :Int :Int :Int :Int :Int )"/>
            }
            """);
        runInlayVerification();
    }

    public void testMixedEnumVsConstantTupleInlays() {
        setUseLongFormSumTypes(true);
        myFixture.configureByText(
            "mixed_enum_const_inlays.stvn",
            """
            {
              :defs {
                :Mode :Enum [ #Left #Right ]
                #Left :Int 99
              }
              :type :Tuple( :Mode :Int )
              :body (
                #Left<hint text=":Mode (-> :Enum)"/>
                #Left<hint text=":Int"/>
              )<hint text=":Tuple( :Mode :Int )"/>
            }
            """);
        runInlayVerification();
    }

    public void testUhohEnumAndConstantBooleanWarningsSuppression() {
        myFixture.enableInspections(
            new org.stvnadore.plugin.validation.StvnVariantStyleInspection(),
            new org.stvnadore.plugin.validation.StvnBooleanValidityInspection()
        );
        var projSettings = StvnProjectSettings.getInstance(getProject());
        projSettings.getState().enableRedundantTagInspection = true;
        projSettings.getState().enableFormDiscrepancyInspection = true;
        projSettings.getState().preferImpliedSumTypes = true;

        // 1. useLongFormSumTypes = true (Long Form)
        setUseLongFormSumTypes(true);
        var psiFile = myFixture.configureByText(
            "uhoh_guarded.stvn",
            """
            {
              :defs {
                :ReservedKeywordValue :Enum[ #None #N #Some #S #Left #L #Right #R #TRUE #T #FALSE #F]
                #None  :Uint5 1
                #N     :Uint5 2
                #Some  :Uint5 3
                #S     :Uint5 4
                #Left  :Uint5 5
                #L     :Uint5 6
                #Right :Uint5 7
                #R     :Uint5 8
                #TRUE  :Uint5 9
                #T     :Uint5 10
                #FALSE :Uint5 11
                #F     :Uint5 12
              }

              :type :Tuple(
                :ReservedKeywordValue :ReservedKeywordValue :ReservedKeywordValue
                :ReservedKeywordValue :ReservedKeywordValue :ReservedKeywordValue
                :ReservedKeywordValue :ReservedKeywordValue :ReservedKeywordValue
                :ReservedKeywordValue :ReservedKeywordValue :ReservedKeywordValue
                :Uint5 :Uint5 :Uint5 :Uint5 :Uint5 :Uint5
                :Uint5 :Uint5 :Uint5 :Uint5 :Uint5 :Uint5
              )

              :body (
                #None
                #N
                #Some
                #S
                #Left
                #L
                #Right
                #R
                #TRUE
                #T
                #FALSE
                #F
                #None
                #N
                #Some
                #S
                #Left
                #L
                #Right
                #R
                #TRUE
                #T
                #FALSE
                #F
              )
            }
            """
        );

        var highlights = myFixture.doHighlighting();
        for (var info : highlights) {
            var desc = info.getDescription();
            if (desc != null && (desc.contains("Use long-form tag") || desc.contains("Use short-form tag") || desc.contains("boolean literal"))) {
                fail("Spurious inspection warning found in uhoh.stvn: " + desc + " at offset " + info.getStartOffset());
            }
        }

        // 2. useLongFormSumTypes = false (Short Form)
        setUseLongFormSumTypes(false);
        myFixture.configureByText("uhoh_guarded_short.stvn", psiFile.getText());
        var highlightsShort = myFixture.doHighlighting();
        for (var info : highlightsShort) {
            var desc = info.getDescription();
            if (desc != null && (desc.contains("Use long-form tag") || desc.contains("Use short-form tag") || desc.contains("boolean literal"))) {
                fail("Spurious inspection warning found in uhoh.stvn with short form: " + desc + " at offset " + info.getStartOffset());
            }
        }
    }

    public void testLegitimateBooleanFormDiscrepancyGuards() {
        myFixture.enableInspections(new org.stvnadore.plugin.validation.StvnVariantStyleInspection());
        var projSettings = StvnProjectSettings.getInstance(getProject());
        projSettings.getState().enableFormDiscrepancyInspection = true;

        // 1. Legitimate :Boolean short to long (#T -> #TRUE)
        setUseLongFormSumTypes(true);
        var textT = """
            {
              :type :Boolean
              :body #T
            }
            """;
        myFixture.configureByText("legit_bool_t.stvn", textT);
        var caretOffsetT = textT.indexOf("#T");
        myFixture.getEditor().getCaretModel().moveToOffset(caretOffsetT);
        myFixture.doHighlighting();
        var actionsT = myFixture.filterAvailableIntentions("Change tag to #TRUE");
        assertFalse("Expected Change tag to #TRUE quick-fix to be available for :Boolean", actionsT.isEmpty());
        myFixture.launchAction(actionsT.get(0));
        myFixture.checkResult("""
            {
              :type :Boolean
              :body #TRUE
            }
            """);

        // 2. Legitimate :Boolean short to long (#F -> #FALSE)
        var textF = """
            {
              :type :Boolean
              :body #F
            }
            """;
        myFixture.configureByText("legit_bool_f.stvn", textF);
        var caretOffsetF = textF.indexOf("#F");
        myFixture.getEditor().getCaretModel().moveToOffset(caretOffsetF);
        myFixture.doHighlighting();
        var actionsF = myFixture.filterAvailableIntentions("Change tag to #FALSE");
        assertFalse("Expected Change tag to #FALSE quick-fix to be available for :Boolean", actionsF.isEmpty());
        myFixture.launchAction(actionsF.get(0));
        myFixture.checkResult("""
            {
              :type :Boolean
              :body #FALSE
            }
            """);

        // 3. Legitimate :Option(:Boolean) nested boolean (#Some #T -> #Some #TRUE)
        myFixture.configureByText(
            "legit_opt_bool.stvn",
            """
            {
              :type :Option(:Boolean)
              :body #Some #T
            }
            """
        );
        var textOpt = myFixture.getEditor().getDocument().getText();
        myFixture.getEditor().getCaretModel().moveToOffset(textOpt.indexOf("#T"));
        myFixture.doHighlighting();
        var actionsOptT = myFixture.filterAvailableIntentions("Change tag to #TRUE");
        assertFalse("Expected Change tag to #TRUE quick-fix to be available inside :Option(:Boolean)", actionsOptT.isEmpty());
        myFixture.launchAction(actionsOptT.get(0));
        myFixture.checkResult("""
            {
              :type :Option(:Boolean)
              :body #Some #TRUE
            }
            """);
    }

    public void testAlgebraicSumTagIsolationInEnumsAndConstants() {
        myFixture.enableInspections(new org.stvnadore.plugin.validation.StvnVariantStyleInspection());
        var projSettings = StvnProjectSettings.getInstance(getProject());
        projSettings.getState().enableRedundantTagInspection = true;
        projSettings.getState().enableFormDiscrepancyInspection = true;
        projSettings.getState().preferImpliedSumTypes = true;
        setUseLongFormSumTypes(true);

        var text = """
            {
              :defs {
                :TagEnum :Enum [ #S #N #L #R ]
                #S :Int32 100
                #N :Int32 200
              }
              :type :Tuple( :TagEnum :TagEnum :Int32 :Int32 )
              :body (
                #S
                #N
                #S
                #N
              )
            }
            """;
        myFixture.configureByText("algebraic_sum_isolation.stvn", text);
        var highlights = myFixture.doHighlighting();

        for (var info : highlights) {
            var desc = info.getDescription();
            if (desc != null && (desc.contains("Use long-form tag") || desc.contains("Redundant variant tag"))) {
                fail("Spurious sum-type inspection triggered on enum/constant tag: " + desc);
            }
        }
    }

    public void testNominalEnumMultiHopInlayTrajectory() {
        setUseLongFormSumTypes(true);
        myFixture.configureByText(
            "enum_multihop.stvn",
            """
            {
              :defs {
                :BaseStatus :Enum [ #Pending #Success #Failure ]
                :IntermediateStatus :BaseStatus
                :FinalStatus :IntermediateStatus
              }
              :type :Tuple( :FinalStatus :IntermediateStatus :BaseStatus )
              :body (
                #Pending<hint text=":FinalStatus (-> :IntermediateStatus -> :BaseStatus -> :Enum)"/>
                #Success<hint text=":IntermediateStatus (-> :BaseStatus -> :Enum)"/>
                #Failure<hint text=":BaseStatus (-> :Enum)"/>
              )<hint text=":Tuple( :FinalStatus :IntermediateStatus :BaseStatus )"/>
            }
            """);
        runInlayVerification();
    }

    public void testAnonymousEnumInlayFormatting() {
        setUseLongFormSumTypes(true);
        myFixture.configureByText(
            "anon_enum.stvn",
            """
            {
              :type :Tuple( :Enum [ #A #B ] )
              :body (
                #A<hint text=":Enum"/>
              )<hint text=":Tuple( :Enum [ #A #B ] )"/>
            }
            """);
        runInlayVerification();
    }

    public void testEnumAliasStructuralMetricHover() {
        myFixture.configureByText(
            "enum_metric_hover.stvn",
            """
            {
              :defs {
                :ReservedKeywordValue :Enum [
                  #KW_DEFS
                  #KW_TYPE
                  #KW_BODY
                  #KW_INCLUDE
                  #KW_TUPLE
                  #KW_MAP
                  #KW_MAP_INV
                  #KW_SEQ
                  #KW_SET
                  #KW_OPTION
                  #KW_EITHER
                  #KW_UNION
                ]
              }
              :type :Tuple( :ReservedKeywordValue )
              :body ( #KW_DEFS )
            }
            """);

        var text = myFixture.getEditor().getDocument().getText();
        var provider = new org.stvnadore.plugin.documentation.StvnDocumentationProvider();

        // 1. Hover on declaration site in :defs
        var defOffset = text.indexOf(":ReservedKeywordValue");
        var defElem = myFixture.getFile().findElementAt(defOffset);
        assertNotNull(defElem);
        var defDocElem = provider.getCustomDocumentationElement(myFixture.getEditor(), myFixture.getFile(), defElem, defOffset);
        assertNotNull(defDocElem);
        var defDoc = provider.generateDoc(defDocElem, defElem);
        assertNotNull("Hover documentation for :ReservedKeywordValue definition must not be null", defDoc);
        assertTrue("Expected 'Variant Count:</b> 12' in hover card", defDoc.contains("Variant Count:</b> 12"));
        assertTrue(defDoc.contains("Type Alias:</b> :ReservedKeywordValue"));

        // 2. Hover on usage site in :type
        var usageOffset = text.lastIndexOf(":ReservedKeywordValue");
        var usageElem = myFixture.getFile().findElementAt(usageOffset);
        assertNotNull(usageElem);
        var usageDocElem = provider.getCustomDocumentationElement(myFixture.getEditor(), myFixture.getFile(), usageElem, usageOffset);
        assertNotNull(usageDocElem);
        var usageDoc = provider.generateDoc(usageDocElem, usageElem);
        assertNotNull("Hover documentation for :ReservedKeywordValue usage site must not be null", usageDoc);
        assertTrue("Expected 'Variant Count:</b> 12' in usage site hover card", usageDoc.contains("Variant Count:</b> 12"));
    }

    public void testTupleAliasStructuralMetricHover() {
        myFixture.configureByText(
            "tuple_metric_hover.stvn",
            """
            {
              :defs {
                :ClusterMetrics8 :Tuple(
                  :Int32
                  :Int32
                  :Float64
                  :Float64
                  :StringFixed15
                  :Boolean
                  { #ms } :TimeEpoch
                  :UuidLowerCase
                )
              }
              :type :Tuple( :ClusterMetrics8 )
              :body (
                ( 1 2 3.14 0.5 "host-node-01" #TRUE 1755532800000 "123e4567-e89b-12d3-a456-426614174000" )
              )
            }
            """);

        var text = myFixture.getEditor().getDocument().getText();
        var provider = new org.stvnadore.plugin.documentation.StvnDocumentationProvider();

        var offset = text.indexOf(":ClusterMetrics8");
        var elem = myFixture.getFile().findElementAt(offset);
        assertNotNull(elem);
        var docElem = provider.getCustomDocumentationElement(myFixture.getEditor(), myFixture.getFile(), elem, offset);
        assertNotNull(docElem);
        var doc = provider.generateDoc(docElem, elem);
        assertNotNull("Hover documentation for :ClusterMetrics8 must not be null", doc);
        assertTrue("Expected 'Arity:</b> 8' in tuple hover card", doc.contains("Arity:</b> 8"));
        assertTrue(doc.contains("Type Alias:</b> :ClusterMetrics8"));
    }

    public void testUnionAliasStructuralMetricHover() {
        myFixture.configureByText(
            "union_metric_hover.stvn",
            """
            {
              :defs {
                :NetworkPayload3 :Union(
                  :IPv4
                  :StringFixed15
                  :Int32
                )
              }
              :type :Tuple( :NetworkPayload3 )
              :body ( #1 "127.0.0.1" )
            }
            """);

        var text = myFixture.getEditor().getDocument().getText();
        var provider = new org.stvnadore.plugin.documentation.StvnDocumentationProvider();

        var offset = text.indexOf(":NetworkPayload3");
        var elem = myFixture.getFile().findElementAt(offset);
        assertNotNull(elem);
        var docElem = provider.getCustomDocumentationElement(myFixture.getEditor(), myFixture.getFile(), elem, offset);
        assertNotNull(docElem);
        var doc = provider.generateDoc(docElem, elem);
        assertNotNull("Hover documentation for :NetworkPayload3 must not be null", doc);
        assertTrue("Expected 'Branch Count:</b> 3' in union hover card", doc.contains("Branch Count:</b> 3"));
        assertTrue(doc.contains("Type Alias:</b> :NetworkPayload3"));
    }

    public void testMultiHopAliasChainMetricHover() {
        myFixture.configureByText(
            "multihop_metric_hover.stvn",
            """
            {
              :defs {
                :BaseEnum :Enum [ #Alpha #Beta #Gamma #Delta ]
                :IntermediateEnum :BaseEnum
                :FinalStatus :IntermediateEnum
              }
              :type :Tuple( :FinalStatus )
              :body ( #Alpha )
            }
            """);

        var text = myFixture.getEditor().getDocument().getText();
        var provider = new org.stvnadore.plugin.documentation.StvnDocumentationProvider();

        var offset = text.indexOf(":FinalStatus");
        var elem = myFixture.getFile().findElementAt(offset);
        assertNotNull(elem);
        var docElem = provider.getCustomDocumentationElement(myFixture.getEditor(), myFixture.getFile(), elem, offset);
        assertNotNull(docElem);
        var doc = provider.generateDoc(docElem, elem);
        assertNotNull("Hover documentation for :FinalStatus must not be null", doc);
        assertTrue("Expected 'Variant Count:</b> 4' for multi-hop enum alias", doc.contains("Variant Count:</b> 4"));
        assertTrue(doc.contains("Resolution Path:</b> :FinalStatus &rarr; :IntermediateEnum &rarr; :BaseEnum &rarr; :Enum"));
    }

    public void testUhohUntaggedUnionBooleanInTupleZeroErrors() {
        setUseLongFormSumTypes(true);
        myFixture.configureByText(
            "uhoh_rule_c.stvn",
            """
            {
              // uhoh.stvn
              :defs {
                :DisjointUnion :Union( :Int :Boolean :Float :String )
              }

              :type :Tuple(
                :DisjointUnion
              )

              :body (
                #TRUE
              )
            }
            """);

        var highlights = myFixture.doHighlighting();
        var errorMessages = new ArrayList<String>();
        for (var info : highlights) {
            if (info.getSeverity().equals(HighlightSeverity.ERROR)) {
                errorMessages.add(info.getDescription());
            }
        }
        assertTrue("Expected 0 errors on uhoh.stvn with Rule C inference, but found: " + errorMessages, errorMessages.isEmpty());

        var tuple = PsiTreeUtil.findChildOfType(myFixture.getFile(), TupleLiteral.class);
        assertNotNull(tuple);
        var values = tuple.getValueList();
        assertEquals(1, values.size());
        assertEquals(":DisjointUnion [#2] (-> :Boolean)", StvnTypeResolver.resolveValueType(values.get(0)));
    }

    public void testUntaggedUnionAllPrimitivePayloadsInTuple() {
        setUseLongFormSumTypes(true);
        myFixture.configureByText(
            "all_primitives_union.stvn",
            """
            {
              :defs {
                :DisjointUnion :Union( :Int :Boolean :Float :String )
              }
              :type :Tuple( :DisjointUnion :DisjointUnion :DisjointUnion :DisjointUnion )
              :body (
                42
                #TRUE
                3.14159
                "production"
              )
            }
            """);

        var highlights = myFixture.doHighlighting();
        var errorMessages = new ArrayList<String>();
        for (var info : highlights) {
            if (info.getSeverity().equals(HighlightSeverity.ERROR)) {
                errorMessages.add(info.getDescription());
            }
        }
        assertTrue("Expected 0 errors on all-primitive union tuple, but found: " + errorMessages, errorMessages.isEmpty());

        var tuple = PsiTreeUtil.findChildOfType(myFixture.getFile(), TupleLiteral.class);
        assertNotNull(tuple);
        var values = tuple.getValueList();
        assertEquals(4, values.size());

        assertEquals(":DisjointUnion [#1] (-> :Int)", StvnTypeResolver.resolveValueType(values.get(0)));
        assertEquals(":DisjointUnion [#2] (-> :Boolean)", StvnTypeResolver.resolveValueType(values.get(1)));
        assertEquals(":DisjointUnion [#3] (-> :Float)", StvnTypeResolver.resolveValueType(values.get(2)));
        assertEquals(":DisjointUnion [#4] (-> :String)", StvnTypeResolver.resolveValueType(values.get(3)));
    }

    public void testMixedTaggedAndUntaggedUnionInTuple() {
        setUseLongFormSumTypes(true);
        myFixture.configureByText(
            "mixed_tagged_untagged_union.stvn",
            """
            {
              :defs {
                :DisjointUnion :Union( :Int :Boolean :Float :String )
              }
              :type :Tuple( :DisjointUnion :DisjointUnion )
              :body (
                #1 42
                #TRUE
              )
            }
            """);

        var highlights = myFixture.doHighlighting();
        var errorMessages = new ArrayList<String>();
        for (var info : highlights) {
            if (info.getSeverity().equals(HighlightSeverity.ERROR)) {
                errorMessages.add(info.getDescription());
            }
        }
        assertTrue("Expected 0 errors on mixed tagged and untagged union tuple, but found: " + errorMessages, errorMessages.isEmpty());

        var tuple = PsiTreeUtil.findChildOfType(myFixture.getFile(), TupleLiteral.class);
        assertNotNull(tuple);
        var values = tuple.getValueList();
        assertEquals(2, values.size());

        assertEquals(":DisjointUnion #1 (-> :Int)", StvnTypeResolver.resolveValueType(values.get(0)));
        assertEquals(":DisjointUnion [#2] (-> :Boolean)", StvnTypeResolver.resolveValueType(values.get(1)));
    }

    public void testAmbiguousUnionMatchGeneratesError() {
        myFixture.configureByText(
            "ambiguous_union.stvn",
            """
            {
              :defs {
                :UnsignedInt    { #unsigned } :Int
                :AmbiguousUnion :Union( :Int :UnsignedInt )
              }
              :type :Tuple( :AmbiguousUnion )
              :body (
                100
              )
            }
            """);

        var highlights = myFixture.doHighlighting();
        var foundAmbiguityError = false;
        for (var info : highlights) {
            if (info.getSeverity().equals(HighlightSeverity.ERROR)) {
                var desc = info.getDescription();
                if (desc != null && desc.contains("Ambiguous implicit resolution")) {
                    foundAmbiguityError = true;
                    var text = myFixture.getEditor().getDocument().getText();
                    var tokenIdx = text.indexOf("100");
                    assertTrue("Error must clamp to ambiguous token offset", info.getStartOffset() >= tokenIdx);
                }
            }
        }
        assertTrue("Expected ambiguity collision error for untagged value matching multiple union branches", foundAmbiguityError);
    }

    public void testBoundedStringPayloadZeroDiagnostics() {
        myFixture.configureByText(
            "uhoh.stvn",
            """
            {
              :defs {
                :BoundedText { #maxSize 64 } :String
              }
              :type :Tuple(
                :BoundedText
                :BoundedText
              )
              :body (
                "37-character-string-payload-sample-01"
                "37-character-string-payload-sample-02"
              )
            }
            """);

        var highlights = myFixture.doHighlighting();
        var errorHighlights = highlights.stream()
            .filter(h -> h.getSeverity().equals(HighlightSeverity.ERROR))
            .toList();
        assertTrue("Expected 0 error highlights on valid 37-character :String64 payloads, but found: " 
            + errorHighlights.stream().map(HighlightInfo::getDescription).toList(), 
            errorHighlights.isEmpty());
    }

    public void testBoundedStringExceedsMaxLengthClampedError() {
        myFixture.configureByText(
            "bounded_string_overflow.stvn",
            """
            {
              :defs {
                :BoundedText { #maxSize 64 } :String
              }
              :type :Tuple( :BoundedText )
              :body (
                "01234567890123456789012345678901234567890123456789012345678901234"
              )
            }
            """);

        var highlights = myFixture.doHighlighting();
        var errorHighlights = highlights.stream()
            .filter(h -> h.getSeverity().equals(HighlightSeverity.ERROR))
            .toList();
        assertEquals("Expected exactly 1 error highlight for string exceeding maximum length 64", 1, errorHighlights.size());

        var error = errorHighlights.get(0);
        assertNotNull(error.getDescription());
        assertTrue("Error message must indicate string length exceeded maximum",
            error.getDescription().contains("String length exceeds maximum length of 64 characters, got 65"));

        var documentText = myFixture.getEditor().getDocument().getText();
        var targetText = documentText.substring(error.getStartOffset(), error.getEndOffset());
        assertEquals("\"01234567890123456789012345678901234567890123456789012345678901234\"", targetText);
    }

    public void testFixedStringLengthRejection() {
        // 1. Under-length (37 characters) rejected by { #minSize 64 #maxSize 64 } :String
        myFixture.configureByText(
            "fixed_string_underlength.stvn",
            """
            {
              :defs {
                :FixedText { #minSize 64 #maxSize 64 } :String
              }
              :type :Tuple( :FixedText )
              :body (
                "37-character-string-payload-sample-01"
              )
            }
            """);

        var underHighlights = myFixture.doHighlighting();
        var underErrors = underHighlights.stream()
            .filter(h -> h.getSeverity().equals(HighlightSeverity.ERROR))
            .toList();
        assertEquals(1, underErrors.size());
        assertTrue(underErrors.get(0).getDescription() != null &&
            underErrors.get(0).getDescription().contains("Fixed string must be exactly 64 characters long, got 37"));

        // 2. Over-length (65 characters) rejected by { #minSize 64 #maxSize 64 } :String
        myFixture.configureByText(
            "fixed_string_overlength.stvn",
            """
            {
              :defs {
                :FixedText { #minSize 64 #maxSize 64 } :String
              }
              :type :Tuple( :FixedText )
              :body (
                "01234567890123456789012345678901234567890123456789012345678901234"
              )
            }
            """);

        var overHighlights = myFixture.doHighlighting();
        var overErrors = overHighlights.stream()
            .filter(h -> h.getSeverity().equals(HighlightSeverity.ERROR))
            .toList();
        assertEquals(1, overErrors.size());
        assertTrue(overErrors.get(0).getDescription() != null &&
            overErrors.get(0).getDescription().contains("Fixed string must be exactly 64 characters long, got 65"));
    }

    public void testUhohAllSumCombinationsZeroErrorsAndInlays() {
        setUseLongFormSumTypes(true);
        myFixture.configureByText(
            "uhoh_all_sums.stvn",
            """
            {
              :defs {
                :OptBool   :Option( :Boolean )
                :Disjoint  :Either( :Int :Boolean )
              }
              :type :Tuple(
                :OptBool
                :OptBool
                :Disjoint
                :Disjoint
              )
              :body (
                #Some #TRUE
                #S #TRUE
                #Right #FALSE
                #FALSE
              )
            }
            """);

        var highlights = myFixture.doHighlighting();
        var errorMessages = new ArrayList<String>();
        for (var info : highlights) {
            if (info.getSeverity().equals(HighlightSeverity.ERROR)) {
                errorMessages.add(info.getDescription());
            }
        }
        assertTrue("Expected 0 errors on uhoh sum combinations, but found: " + errorMessages, errorMessages.isEmpty());

        var tuple = PsiTreeUtil.findChildOfType(myFixture.getFile(), TupleLiteral.class);
        assertNotNull(tuple);
        var values = tuple.getValueList();
        assertEquals(4, values.size());

        // 1. Explicit Long Option: unbracketed #Some
        assertEquals(":OptBool #Some (-> :Boolean)", StvnTypeResolver.resolveValueType(values.get(0)));

        // 2. Explicit Short Option: unbracketed #Some (or #S)
        assertEquals(":OptBool #Some (-> :Boolean)", StvnTypeResolver.resolveValueType(values.get(1)));

        // 3. Explicit Long Either: unbracketed #Right
        assertEquals(":Disjoint #Right (-> :Boolean)", StvnTypeResolver.resolveValueType(values.get(2)));

        // 4. Implied Either (Rule B): bracketed [#Right]
        assertEquals(":Disjoint [#Right] (-> :Boolean)", StvnTypeResolver.resolveValueType(values.get(3)));
    }

    public void testShortFormExplicitVsInferredInlays() {
        setUseLongFormSumTypes(false);
        myFixture.configureByText(
            "short_explicit_vs_inferred.stvn",
            """
            {
              :defs {
                :OptBool :Option( :Boolean )
              }
              :type :Tuple( :OptBool :OptBool )
              :body (
                #S #TRUE
                #TRUE
              )
            }
            """);

        var tuple = PsiTreeUtil.findChildOfType(myFixture.getFile(), TupleLiteral.class);
        assertNotNull(tuple);
        var values = tuple.getValueList();
        assertEquals(2, values.size());

        // Explicit short form must NOT have square brackets
        assertEquals(":OptBool #S (-> :Boolean)", StvnTypeResolver.resolveValueType(values.get(0)));

        // Inferred Rule A must have square brackets
        assertEquals(":OptBool [#S] (-> :Boolean)", StvnTypeResolver.resolveValueType(values.get(1)));
    }

    public void testTupleCollectionErrorClampingToOffendingChildToken() {
        myFixture.configureByText(
            "tuple_clamped_error.stvn",
            """
            {
              :type :Tuple( :Int :Boolean :String )
              :body (
                100
                "invalid_boolean_string"
                "valid_string"
              )
            }
            """);

        var highlights = myFixture.doHighlighting();
        com.intellij.codeInsight.daemon.impl.HighlightInfo targetError = null;
        for (var info : highlights) {
            if (info.getSeverity().equals(HighlightSeverity.ERROR)) {
                targetError = info;
                break;
            }
        }
        assertNotNull("Expected type mismatch error", targetError);

        var text = myFixture.getEditor().getDocument().getText();
        var bodyIndex = text.indexOf(":body");
        var tupleStart = text.indexOf("(", bodyIndex);
        var tupleEnd = text.indexOf(")", bodyIndex) + 1;
        var badTokenStart = text.indexOf("\"invalid_boolean_string\"");
        var badTokenEnd = badTokenStart + "\"invalid_boolean_string\"".length();

        // Verify error does NOT encompass tuple delimiters
        assertTrue("Error must not start at tuple opening '('", targetError.getStartOffset() > tupleStart);
        assertTrue("Error must not end at tuple closing ')'", targetError.getEndOffset() < tupleEnd);

        // Verify error clamps strictly to offending child token
        assertEquals("Error start offset must match bad token start", badTokenStart, targetError.getStartOffset());
        assertEquals("Error end offset must match bad token end", badTokenEnd, targetError.getEndOffset());
    }

    public void testUnreferencedBrokenRegexInDefsEagerHighlighting() {
        var code = """
            {
              :defs {
                :BrokenRegex { #regex "[" } :String
              }
              :type :String
              :body "valid_payload"
            }
            """;
        myFixture.configureByText("uhoh_regex.stvn", code);

        // 1. Assert exactly 1 ERROR highlight across the entire document
        var highlights = myFixture.doHighlighting();
        var errors = highlights.stream()
            .filter(h -> h.getSeverity().equals(HighlightSeverity.ERROR))
            .toList();
        assertEquals("Expected exactly 1 eager error highlight in :defs", 1, errors.size());

        // 2. Assert error message content
        var err = errors.get(0);
        assertNotNull(err.getDescription());
        assertTrue("Error message must indicate invalid regex pattern",
            err.getDescription().contains("Invalid regex pattern: ["));

        // 3. Assert exact coordinate range clamped strictly to "["
        var docText = myFixture.getEditor().getDocument().getText();
        var highlightedText = docText.substring(err.getStartOffset(), err.getEndOffset());
        assertEquals("Squiggly must be clamped strictly to the invalid regex string token", "\"[\"", highlightedText);

        // 4. Assert Inlay Hint renders on valid body payload
        var annotatedCode = """
            {
              :defs {
                :BrokenRegex { #regex "[" } :String
              }
              :type :String
              :body "valid_payload"<hint text=":String"/>
            }
            """;
        myFixture.configureByText("uhoh_regex_hints.stvn", annotatedCode);
        runInlayVerification();
    }

    public void testMultipleSimultaneousDefsViolationsConcurrentHighlighting() {
        var code = """
            {
              :defs {
                :BrokenRegex      { #regex "[" } :String
                :InvertedRange    { #minIncl 100 #maxExcl 10 } :Int
                :CapacityOverflow { #size 8 #minIncl 500 } :Int
              }
              :type :Int
              :body 42
            }
            """;
        myFixture.configureByText("multi_defs_error.stvn", code);

        var highlights = myFixture.doHighlighting();
        var errors = highlights.stream()
            .filter(h -> h.getSeverity().equals(HighlightSeverity.ERROR))
            .toList();
        assertEquals("Expected exactly 3 concurrent errors across :defs entries, got: " + errors.stream().map(HighlightInfo::getDescription).toList(), 3, errors.size());

        var docText = myFixture.getEditor().getDocument().getText();

        // Verify Error #1: Broken Regex
        var hasRegexError = errors.stream().anyMatch(e ->
            e.getDescription() != null &&
            e.getDescription().contains("Invalid regex pattern") &&
            docText.substring(e.getStartOffset(), e.getEndOffset()).equals("\"[\"")
        );
        assertTrue("Must highlight broken regex token '['", hasRegexError);

        // Verify Error #2: Inverted Range
        var hasInvertedRangeError = errors.stream().anyMatch(e ->
            e.getDescription() != null &&
            e.getDescription().contains("effective range is invalid") &&
            (docText.substring(e.getStartOffset(), e.getEndOffset()).equals("#maxExcl") ||
             docText.substring(e.getStartOffset(), e.getEndOffset()).equals("#maxExcl 10") ||
             docText.substring(e.getStartOffset(), e.getEndOffset()).equals("#minIncl 100 #maxExcl 10"))
        );
        assertTrue("Must highlight inverted range metadata map", hasInvertedRangeError);

        // Verify Error #3: Capacity Overflow
        var hasCapacityError = errors.stream().anyMatch(e ->
            e.getDescription() != null &&
            e.getDescription().contains("out of bounds for physical capacity") &&
            (docText.substring(e.getStartOffset(), e.getEndOffset()).equals("500") ||
             docText.substring(e.getStartOffset(), e.getEndOffset()).equals("#minIncl 500"))
        );
        assertTrue("Must highlight capacity overflow facet '#minIncl 500'", hasCapacityError);
    }

    public void testModularHeaderMultiDiagnosticHighlighting() {
        myFixture.enableInspections(new org.stvnadore.plugin.validation.StvnFlatDocumentIncludeInspection());
        var headerCode = """
            {
              :defs {
                :include [ "sub_module.stvn_di" ]
                :MutuallyExclusive { #minIncl 10 #minExcl 10 } :Int
                :IncompatibleMeta  { #preserveIndent #TRUE } :Int
              }
            }
            """;
        myFixture.configureByText("header_multi_error.stvn_d", headerCode);

        var highlights = myFixture.doHighlighting();
        var errors = highlights.stream()
            .filter(h -> h.getSeverity().equals(HighlightSeverity.ERROR))
            .toList();
        assertTrue("Expected at least 3 concurrent errors in modular header", errors.size() >= 3);

        // 1. Hermetic Schema Include Restriction
        assertTrue("Must report hermetic schema include violation", errors.stream().anyMatch(e ->
            e.getDescription() != null && e.getDescription().contains(
                "Hermetic document or schema (.stvn, .stvn_d, .stvn_b, .stvn_bd) cannot contain include statements: header_multi_error.stvn_d")
        ));

        // 2. Mutually Exclusive / Prohibited Discrete Bounds
        assertTrue("Must report mutually exclusive or prohibited discrete bounds", errors.stream().anyMatch(e ->
            e.getDescription() != null
                && (e.getDescription().contains("are mutually exclusive")
                    || e.getDescription().contains("prohibits bound '#minExcl'"))
        ));

        // 3. Incompatible Metadata on Int
        assertTrue("Must report incompatible metadata", errors.stream().anyMatch(e ->
            e.getDescription() != null && e.getDescription().contains("preserveIndent") && e.getDescription().contains(":Int")
        ));
    }

    public void testDownstreamCascadeSuppressionOnBrokenTypeDefInType() {
        var code = """
            {
              :defs {
                :BrokenType { #regex "[" } :String
              }
              :type :BrokenType
              :body "hello"
            }
            """;
        myFixture.configureByText("cascade_suppression.stvn", code);

        var highlights = myFixture.doHighlighting();
        var errors = highlights.stream()
            .filter(h -> h.getSeverity().equals(HighlightSeverity.ERROR))
            .toList();

        // Assert that the only error highlighted is the root definition error on "["
        var docText = myFixture.getEditor().getDocument().getText();
        var bodyIdx = docText.indexOf(":body");

        for (var err : errors) {
            assertTrue("Error highlight must be within :defs, not inside :body",
                err.getEndOffset() <= bodyIdx);
        }

        assertTrue("Must contain invalid regex error on definition", errors.stream().anyMatch(e ->
            e.getDescription() != null && e.getDescription().contains("Invalid regex pattern: [")
        ));
    }

    public void testTypeAnchorWarningOnDegradedSchema() {
        var code = """
            {
              :defs {
                :BrokenRegex { #regex "[" } :String
              }
              :type :BrokenRegex
              :body "payload_value"
            }
            """;
        myFixture.configureByText("degraded_anchor.stvn", code);

        var highlights = myFixture.doHighlighting();

        // 1. Assert exactly 1 ERROR in :defs for the invalid regex
        var defsErrors = highlights.stream()
            .filter(h -> h.getSeverity().equals(HighlightSeverity.ERROR))
            .toList();
        assertEquals("Expected exactly 1 ERROR in :defs", 1, defsErrors.size());
        assertNotNull(defsErrors.get(0).getDescription());
        assertTrue(defsErrors.get(0).getDescription().contains("Invalid regex pattern"));

        // 2. Assert exactly 1 WARNING on the :type declaration
        var typeWarnings = highlights.stream()
            .filter(h -> h.getSeverity().equals(HighlightSeverity.WARNING))
            .toList();
        assertEquals("Expected exactly 1 WARNING on :type", 1, typeWarnings.size());
        assertNotNull(typeWarnings.get(0).getDescription());
        assertTrue(typeWarnings.get(0).getDescription().contains("underlying base ':String') \u2014 payload evaluation is suspended"));

        var text = myFixture.getEditor().getDocument().getText();
        var typeOffset = text.lastIndexOf(":BrokenRegex");
        assertEquals(typeOffset, typeWarnings.get(0).getStartOffset());

        // 3. Assert ZERO warnings/errors on the :body value
        var bodyOffset = text.indexOf("\"payload_value\"");
        var bodyHighlights = highlights.stream()
            .filter(h -> h.getStartOffset() >= bodyOffset && h.getEndOffset() <= bodyOffset + "\"payload_value\"".length())
            .toList();
        assertTrue("Body payload must have zero annotations by default", bodyHighlights.isEmpty());
    }

    public void testInlayHintDegradedPrefix() {
        var annotatedCode = """
            {
              :defs {
                :BrokenRegex { #regex "[" } :String
              }
              :type :BrokenRegex
              :body "hello_world"<hint text="⚠ :BrokenRegex (-> :String)"/>
            }
            """;
        myFixture.configureByText("degraded_inlay.stvn", annotatedCode);
        runInlayVerification();
    }

    public void testUhohPayloadInlayHintsDegradedAttribution() {
        var annotatedCode = """
            {
              :defs {
                :FloatExactA { #exact } :Float
                :Float32A { #size 32 } :Float
                :FloatExactAToExact { #exact } :FloatExactA
                :FloatExactATo32 { #size 32 } :FloatExactA
              }
              :type :Tuple( :FloatExactA :FloatExactAToExact :FloatExactATo32 )
              :body (
                0.1<hint text=":FloatExactA (-> :Float)"/>
                1.23<hint text="⚠ :FloatExactAToExact (-> :FloatExactA -> :Float)"/>
                -4.56<hint text="⚠ :FloatExactATo32 (-> :FloatExactA -> :Float)"/>
              )<hint text=":Tuple( :FloatExactA :FloatExactAToExact :FloatExactATo32 )"/>
            }
            """;
        myFixture.configureByText("uhoh_inlays.stvn", annotatedCode);
        runInlayVerification();
    }

    public void testQuickDocDegradedWarningBanner() {
        var code = """
            {
              :defs {
                :BrokenRegex { #regex "[" } :String
              }
              :type :BrokenRegex
              :body "payload_value"
            }
            """;
        myFixture.configureByText("degraded_doc.stvn", code);

        var text = myFixture.getEditor().getDocument().getText();
        var typeOffset = text.lastIndexOf(":BrokenRegex");
        var element = myFixture.getFile().findElementAt(typeOffset);
        assertNotNull(element);

        var provider = new org.stvnadore.plugin.documentation.StvnDocumentationProvider();
        var target = provider.getCustomDocumentationElement(myFixture.getEditor(), myFixture.getFile(), element, typeOffset);
        assertNotNull(target);

        var doc = provider.generateDoc(target, element);
        assertNotNull("Documentation must not be null", doc);
        assertTrue("Must contain warning banner icon/header", doc.contains("Degraded Schema Warning"));
        assertTrue("Must contain underlying base type description", doc.contains("underlying base type: <code>:String</code>"));
        assertTrue("Must state payload evaluation is suspended", doc.contains("Payload evaluation is suspended."));
        assertTrue("Must contain alias name", doc.contains(":BrokenRegex"));
    }

    public void testDeepNestedSumInferenceTrajectoryInlaysWithUhohFixture() {
        setUseLongFormSumTypes(true);
        myFixture.configureByText(
            "uhoh_nested_sums.stvn",
            """
            {
              :type :Seq(:Option(:Either(:String :Option(:Either(:String :Float)))))
              :body [
                #Some #Right #Some #Right 1.234<hint text=":Option( :Either( :String :Option( :Either( :String :Float ) ) ) ) #Some #Right #Some #Right"/>
                #Right #Some #Right 1.234<hint text=":Option( :Either( :String :Option( :Either( :String :Float ) ) ) ) [#Some] #Right #Some #Right"/>
                #Some #Right 1.234<hint text=":Option( :Either( :String :Option( :Either( :String :Float ) ) ) ) #Some #Right [#Some] [#Right]"/>
                #Right 1.234<hint text=":Option( :Either( :String :Option( :Either( :String :Float ) ) ) ) [#Some] #Right [#Some] [#Right]"/>
                1.234<hint text=":Option( :Either( :String :Option( :Either( :String :Float ) ) ) ) [#Some] [#Right] [#Some] [#Right]"/>
              ]<hint text=":Seq( :Option( :Either( :String :Option( :Either( :String :Float ) ) ) ) )"/>
            }
            """);
        runInlayVerification();
    }

    public void testZeroFalsePositiveErrorsOnDeepNestedSumFixture() {
        myFixture.configureByText(
            "uhoh_no_errors.stvn",
            """
            {
              :type :Seq(:Option(:Either(:String :Option(:Either(:String :Float)))))
              :body [
                #Some #Right #Some #Right 1.234
                #Right #Some #Right 1.234
                #Some #Right 1.234
                #Right 1.234
                1.234
              ]
            }
            """);
        var highlights = myFixture.doHighlighting();
        var errorHighlights = highlights.stream()
            .filter(h -> h.getSeverity().equals(HighlightSeverity.ERROR))
            .toList();

        assertEquals("Expected zero error highlights across all 5 nested sum lines", 0, errorHighlights.size());
    }

    public void testWolfTheProblemSolverSynchronization() {
        var invalidText = """
            {
              :defs {
                :BrokenRegex { #regex "[" } :String
              }
              :type :BrokenRegex
              :body "hello"
            }
            """;
        var psiFile = myFixture.configureByText("broken_regex_test.stvn", invalidText);
        var virtualFile = psiFile.getVirtualFile();
        assertNotNull("VirtualFile must not be null", virtualFile);

        var wolf = WolfTheProblemSolver.getInstance(getProject());
        if (wolf instanceof com.intellij.codeInsight.daemon.impl.MockWolfTheProblemSolver mockWolf) {
            mockWolf.setDelegate(com.intellij.codeInsight.daemon.impl.WolfTheProblemSolverImpl.createTestInstance(getProject()));
        }

        try {
            // 1. Run highlighting on invalid document -> DaemonCodeAnalyzer emits ERROR -> StvnExternalAnnotator reports to Wolf
            var highlights = myFixture.doHighlighting();
            var hasErrors = highlights.stream().anyMatch(h -> h.getSeverity().equals(HighlightSeverity.ERROR));
            assertTrue("Highlighting must emit ERROR for invalid regex constraint", hasErrors);
            com.intellij.testFramework.PlatformTestUtil.dispatchAllEventsInIdeEventQueue();
            assertTrue("WolfTheProblemSolver must report broken_regex_test.stvn as problem file",
                    wolf.isProblemFile(virtualFile));

            // 2. Fix document with valid regex constraint -> Commit document
            var validText = """
                {
                  :defs {
                    :ValidRegex { #regex "^[a-z]+$" } :String
                  }
                  :type :ValidRegex
                  :body "hello"
                }
                """;
            com.intellij.openapi.command.WriteCommandAction.runWriteCommandAction(getProject(), () -> {
                myFixture.getEditor().getDocument().setText(validText);
            });
            com.intellij.psi.PsiDocumentManager.getInstance(getProject()).commitAllDocuments();

            // 3. Re-run highlighting -> Zero errors -> StvnExternalAnnotator clears Wolf problem file
            var cleanHighlights = myFixture.doHighlighting();
            var cleanErrors = cleanHighlights.stream().anyMatch(h -> h.getSeverity().equals(HighlightSeverity.ERROR));
            assertFalse("Highlighting must emit zero ERRORs for valid document", cleanErrors);
            com.intellij.testFramework.PlatformTestUtil.dispatchAllEventsInIdeEventQueue();
            assertFalse("WolfTheProblemSolver must clear broken_regex_test.stvn after fix",
                    wolf.isProblemFile(virtualFile));
            var fileStatus = com.intellij.openapi.vcs.FileStatusManager.getInstance(getProject()).getStatus(virtualFile);
            assertNotNull("FileStatusManager must return non-null status", fileStatus);
            assertEquals("FileStatus must be NOT_CHANGED after fix", com.intellij.openapi.vcs.FileStatus.NOT_CHANGED, fileStatus);
        } finally {
            if (wolf instanceof com.intellij.codeInsight.daemon.impl.MockWolfTheProblemSolver mockWolf) {
                mockWolf.resetDelegate();
            }
        }
    }

    public void testMultiPassAnnotatorWolfProblemClearing() {
        var invalidText = """
            {
              :defs {
                :BrokenRegex { #regex "[" } :String
              }
              :type :BrokenRegex
              :body "hello"
            }
            """;
        var psiFile = myFixture.configureByText("multi_pass_wolf_test.stvn", invalidText);
        var virtualFile = psiFile.getVirtualFile();
        assertNotNull("VirtualFile must not be null", virtualFile);

        var wolf = WolfTheProblemSolver.getInstance(getProject());
        if (wolf instanceof com.intellij.codeInsight.daemon.impl.MockWolfTheProblemSolver mockWolf) {
            mockWolf.setDelegate(com.intellij.codeInsight.daemon.impl.WolfTheProblemSolverImpl.createTestInstance(getProject()));
        }

        try {
            // Pass 1: Highlight invalid regex syntax -> Error detected, Wolf reports problem file
            var highlights1 = myFixture.doHighlighting();
            var errors1 = highlights1.stream().filter(h -> h.getSeverity().equals(HighlightSeverity.ERROR)).toList();
            assertFalse("Pass 1 must detect compile error", errors1.isEmpty());
            com.intellij.testFramework.PlatformTestUtil.dispatchAllEventsInIdeEventQueue();
            assertTrue("WolfTheProblemSolver must report multi_pass_wolf_test.stvn as problem file on Pass 1",
                    wolf.isProblemFile(virtualFile));
            var status1 = com.intellij.openapi.vcs.FileStatusManager.getInstance(getProject()).getStatus(virtualFile);
            assertNotNull("FileStatusManager must return non-null status on Pass 1", status1);

            // Pass 2: Repair document with valid syntax -> Re-highlight -> Wolf clears problem file
            var validText = """
                {
                  :defs {
                    :ValidRegex { #regex "^[a-z]+$" } :String
                  }
                  :type :ValidRegex
                  :body "hello"
                }
                """;
            com.intellij.openapi.command.WriteCommandAction.runWriteCommandAction(getProject(), () -> {
                myFixture.getEditor().getDocument().setText(validText);
            });
            com.intellij.psi.PsiDocumentManager.getInstance(getProject()).commitAllDocuments();

            var highlights2 = myFixture.doHighlighting();
            var errors2 = highlights2.stream().filter(h -> h.getSeverity().equals(HighlightSeverity.ERROR)).toList();
            assertEquals("Pass 2 must detect zero compile errors", 0, errors2.size());
            com.intellij.testFramework.PlatformTestUtil.dispatchAllEventsInIdeEventQueue();
            assertFalse("WolfTheProblemSolver must clear problem file on Pass 2",
                    wolf.isProblemFile(virtualFile));
            var status2 = com.intellij.openapi.vcs.FileStatusManager.getInstance(getProject()).getStatus(virtualFile);
            assertNotNull("FileStatusManager must return non-null status on Pass 2", status2);
            assertEquals("FileStatus must be NOT_CHANGED on Pass 2", com.intellij.openapi.vcs.FileStatus.NOT_CHANGED, status2);

            // Pass 3: Introduce duplicate map key error -> Wolf reports problem file again
            var reBrokenText = """
                {
                  :type :Map( :String :Int )
                  :body {
                    [ "key" 1 ]
                    [ "key" 2 ]
                  }
                }
                """;
            com.intellij.openapi.command.WriteCommandAction.runWriteCommandAction(getProject(), () -> {
                myFixture.getEditor().getDocument().setText(reBrokenText);
            });
            com.intellij.psi.PsiDocumentManager.getInstance(getProject()).commitAllDocuments();

            var highlights3 = myFixture.doHighlighting();
            var errors3 = highlights3.stream().filter(h -> h.getSeverity().equals(HighlightSeverity.ERROR)).toList();
            assertFalse("Pass 3 must detect duplicate key error", errors3.isEmpty());
            com.intellij.testFramework.PlatformTestUtil.dispatchAllEventsInIdeEventQueue();
            assertTrue("WolfTheProblemSolver must report multi_pass_wolf_test.stvn as problem file on Pass 3",
                    wolf.isProblemFile(virtualFile));
            var status3 = com.intellij.openapi.vcs.FileStatusManager.getInstance(getProject()).getStatus(virtualFile);
            assertNotNull("FileStatusManager must return non-null status on Pass 3", status3);

            // Pass 4: Fix duplicate map key -> Wolf clears problem file again
            var reFixedText = """
                {
                  :type :Map( :String :Int )
                  :body {
                    [ "key1" 1 ]
                    [ "key2" 2 ]
                  }
                }
                """;
            com.intellij.openapi.command.WriteCommandAction.runWriteCommandAction(getProject(), () -> {
                myFixture.getEditor().getDocument().setText(reFixedText);
            });
            com.intellij.psi.PsiDocumentManager.getInstance(getProject()).commitAllDocuments();

            var highlights4 = myFixture.doHighlighting();
            var errors4 = highlights4.stream().filter(h -> h.getSeverity().equals(HighlightSeverity.ERROR)).toList();
            assertEquals("Pass 4 must detect zero compile errors", 0, errors4.size());
            com.intellij.testFramework.PlatformTestUtil.dispatchAllEventsInIdeEventQueue();
            assertFalse("WolfTheProblemSolver must clear problem file on Pass 4",
                    wolf.isProblemFile(virtualFile));
            var status4 = com.intellij.openapi.vcs.FileStatusManager.getInstance(getProject()).getStatus(virtualFile);
            assertNotNull("FileStatusManager must return non-null status on Pass 4", status4);
            assertEquals("FileStatus must be NOT_CHANGED on Pass 4", com.intellij.openapi.vcs.FileStatus.NOT_CHANGED, status4);
        } finally {
            if (wolf instanceof com.intellij.codeInsight.daemon.impl.MockWolfTheProblemSolver mockWolf) {
                mockWolf.resetDelegate();
            }
        }
    }

    public void testDisposedProjectAndInvalidVirtualFileResilience() {
        var annotator = new org.stvnadore.plugin.validation.StvnExternalAnnotator();
        var dummyFile = com.intellij.psi.PsiFileFactory.getInstance(getProject())
            .createFileFromText("in_memory.stvn", org.stvnadore.plugin.StvnFileType.Payload.INSTANCE, "{ :defs {} :type :String :body \"test\" }");
        assertNull("In-memory PSI file without VirtualFile should return null virtual file", dummyFile.getVirtualFile());

        var collected = annotator.collectInformation(dummyFile);
        assertNull("collectInformation should return null for in-memory PSI file", collected);

        var collectedWithEditor = annotator.collectInformation(dummyFile, null, false);
        assertNull("collectInformation with editor should return null for in-memory PSI file", collectedWithEditor);

        var info = new org.stvnadore.plugin.validation.StvnExternalAnnotator.CollectedInfo("{ :defs {} :type :String :body \"test\" }", "temp://dummy.stvn", dummyFile.getVirtualFile());
        var res = annotator.doAnnotate(info);
        assertNotNull("doAnnotate must return non-null AnnotationResult", res);
    }

    public void testDisjointUnionTupleFixtureWolfSynchronization() {
        var fixtureText = """
            {
              :defs {
                :DisjointUnion :Union( :Int :Boolean :Float :String )
              }
              :type :Tuple(
                :DisjointUnion
              )
              :body (
                #TRUE
              )
            }
            """;

        var psiFile = myFixture.configureByText("temp.stvn", fixtureText);
        var virtualFile = psiFile.getVirtualFile();
        assertNotNull("VirtualFile must not be null for temp.stvn", virtualFile);

        var wolf = WolfTheProblemSolver.getInstance(getProject());
        if (wolf instanceof com.intellij.codeInsight.daemon.impl.MockWolfTheProblemSolver mockWolf) {
            mockWolf.setDelegate(com.intellij.codeInsight.daemon.impl.WolfTheProblemSolverImpl.createTestInstance(getProject()));
        }

        try {
            var highlights = myFixture.doHighlighting();
            var errorHighlights = highlights.stream()
                .filter(h -> h.getSeverity().equals(HighlightSeverity.ERROR))
                .toList();

            assertEquals("temp.stvn must emit zero ERROR highlights in editor buffer", 0, errorHighlights.size());

            com.intellij.testFramework.PlatformTestUtil.dispatchAllEventsInIdeEventQueue();

            assertFalse("WolfTheProblemSolver must report isProblemFile == false for valid temp.stvn",
                    wolf.isProblemFile(virtualFile));

            var fileStatus = com.intellij.openapi.vcs.FileStatusManager.getInstance(getProject()).getStatus(virtualFile);
            assertNotNull("FileStatusManager must return non-null status", fileStatus);
            assertEquals("FileStatus must be NOT_CHANGED for temp.stvn",
                    com.intellij.openapi.vcs.FileStatus.NOT_CHANGED, fileStatus);
        } finally {
            if (wolf instanceof com.intellij.codeInsight.daemon.impl.MockWolfTheProblemSolver mockWolf) {
                mockWolf.resetDelegate();
            }
        }
    }

    public void testSyntheticUnlocatedErrorEditorBufferHighlighting() {
        var textWithRealError = """
            {
              :defs {
                :DisjointUnion :Union( :Int :Boolean :Float :String )
              }
              :type :Tuple(
                :DisjointUnion
              )
              :body (
                [ 1 2 3 ]
              )
            }
            """;

        var psiFile = myFixture.configureByText("real_error_test.stvn", textWithRealError);
        var virtualFile = psiFile.getVirtualFile();
        assertNotNull("VirtualFile must not be null", virtualFile);

        var wolf = WolfTheProblemSolver.getInstance(getProject());
        if (wolf instanceof com.intellij.codeInsight.daemon.impl.MockWolfTheProblemSolver mockWolf) {
            mockWolf.setDelegate(com.intellij.codeInsight.daemon.impl.WolfTheProblemSolverImpl.createTestInstance(getProject()));
        }

        try {
            var highlights = myFixture.doHighlighting();
            var errorHighlights = highlights.stream()
                .filter(h -> h.getSeverity().equals(HighlightSeverity.ERROR))
                .toList();

            assertFalse("Real type mismatch must produce visible ERROR highlight in editor buffer",
                    errorHighlights.isEmpty());

            com.intellij.testFramework.PlatformTestUtil.dispatchAllEventsInIdeEventQueue();

            assertTrue("WolfTheProblemSolver must report real_error_test.stvn as problem file",
                    wolf.isProblemFile(virtualFile));
        } finally {
            if (wolf instanceof com.intellij.codeInsight.daemon.impl.MockWolfTheProblemSolver mockWolf) {
                mockWolf.resetDelegate();
            }
        }
    }

    public void testEmptyCompositeSyntaxErrorsAndRangeExpansion() {
        var fixtureText = """
            {
              :defs {
                :Enum0 :Enum[]
                :Tuple0 :Tuple()
                :Union0 :Union()
                :Seq0 :Seq()
                :Set0 :Set()
                :Map0 :Map()
              }
              :type :Union(:Int32 :Enum[])
              :body 123
            }
            """;

        var psiFile = myFixture.configureByText("uhoh_empty_composites.stvn", fixtureText);
        var highlights = myFixture.doHighlighting();
        var errorHighlights = highlights.stream()
            .filter(h -> h.getSeverity().equals(HighlightSeverity.ERROR))
            .toList();

        // 1. Count Assertion: Exactly 7 syntax errors (1 per defective line: 3, 4, 5, 6, 7, 8, 10; 0 duplicate rows)
        var syntaxErrorHighlights = errorHighlights.stream()
            .filter(h -> h.getDescription() != null && h.getDescription().contains("STVN Syntax Error"))
            .toList();
        assertEquals("Must produce exactly 7 syntax error highlights for uhoh_empty_composites.stvn (no duplicates). Found: " + syntaxErrorHighlights,
                7, syntaxErrorHighlights.size());

        // 2. Deduplication Assertion: 0 Grammar-Kit default error descriptions
        for (var h : errorHighlights) {
            var desc = h.getDescription();
            assertNotNull(desc);
            assertFalse("Highlight contains raw Grammar-Kit expected token description: " + desc,
                    desc.contains("<schema type>") || desc.contains("<value keyword>") || desc.contains("expected, got"));
        }

        var text = psiFile.getText();

        // 3. Line 3: :Enum0 :Enum[] -> exact range of ':Enum[]'
        var enum0Offset = text.indexOf(":Enum[]");
        var enum0End = enum0Offset + ":Enum[]".length();
        var enum0Highlight = errorHighlights.stream()
            .filter(h -> h.getStartOffset() == enum0Offset && h.getEndOffset() == enum0End)
            .findFirst();
        assertTrue("Expected :Enum[] to be highlighted from offset " + enum0Offset + " to " + enum0End + 
                   ". Found highlights: " + errorHighlights, enum0Highlight.isPresent());
        assertTrue("Message must mention empty enum variant list",
                   enum0Highlight.get().getDescription().contains("empty enum variant list: :Enum[] requires at least one value keyword variant"));

        // 4. Line 4: :Tuple0 :Tuple() -> exact range of ':Tuple()'
        var tuple0Offset = text.indexOf(":Tuple()");
        var tuple0End = tuple0Offset + ":Tuple()".length();
        var tuple0Highlight = errorHighlights.stream()
            .filter(h -> h.getStartOffset() == tuple0Offset && h.getEndOffset() == tuple0End)
            .findFirst();
        assertTrue("Expected :Tuple() to be highlighted from offset " + tuple0Offset + " to " + tuple0End + 
                   ". Found highlights: " + errorHighlights, tuple0Highlight.isPresent());
        assertTrue("Message must mention empty composite argument list for :Tuple()",
                   tuple0Highlight.get().getDescription().contains("empty composite argument list: :Tuple() requires at least one schema type"));

        // 5. Line 5: :Union0 :Union() -> exact range of ':Union()'
        var union0Offset = text.indexOf(":Union()");
        var union0End = union0Offset + ":Union()".length();
        var union0Highlight = errorHighlights.stream()
            .filter(h -> h.getStartOffset() == union0Offset && h.getEndOffset() == union0End)
            .findFirst();
        assertTrue("Expected :Union() to be highlighted from offset " + union0Offset + " to " + union0End + 
                   ". Found highlights: " + errorHighlights, union0Highlight.isPresent());
        assertTrue("Message must mention empty composite argument list for :Union()",
                   union0Highlight.get().getDescription().contains("empty composite argument list: :Union() requires at least 2 schema types"));

        // 6. Line 6: :Seq0 :Seq() -> exact range of ':Seq()'
        var seq0Offset = text.indexOf(":Seq()");
        var seq0End = seq0Offset + ":Seq()".length();
        var seq0Highlight = errorHighlights.stream()
            .filter(h -> h.getStartOffset() == seq0Offset && h.getEndOffset() == seq0End)
            .findFirst();
        assertTrue("Expected :Seq() to be highlighted from offset " + seq0Offset + " to " + seq0End + 
                   ". Found highlights: " + errorHighlights, seq0Highlight.isPresent());
        assertTrue("Message must mention empty composite argument list for collection",
                   seq0Highlight.get().getDescription().contains("empty composite argument list: collection requires schema type argument"));

        // 7. Line 7: :Set0 :Set() -> exact range of ':Set()' & diagnostic uniformity with :Seq()
        var set0Offset = text.indexOf(":Set()");
        var set0End = set0Offset + ":Set()".length();
        var set0Highlight = errorHighlights.stream()
            .filter(h -> h.getStartOffset() == set0Offset && h.getEndOffset() == set0End)
            .findFirst();
        assertTrue("Expected :Set() to be highlighted from offset " + set0Offset + " to " + set0End + 
                   ". Found highlights: " + errorHighlights, set0Highlight.isPresent());
        assertTrue("Message for :Set() must match :Seq() canonical message",
                   set0Highlight.get().getDescription().contains("empty composite argument list: collection requires schema type argument"));

        // 8. Line 8: :Map0 :Map() -> exact range of ':Map()'
        var map0Offset = text.indexOf(":Map()");
        var map0End = map0Offset + ":Map()".length();
        var map0Highlight = errorHighlights.stream()
            .filter(h -> h.getStartOffset() == map0Offset && h.getEndOffset() == map0End)
            .findFirst();
        assertTrue("Expected :Map() to be highlighted from offset " + map0Offset + " to " + map0End + 
                   ". Found highlights: " + errorHighlights, map0Highlight.isPresent());
        assertTrue("Message must mention insufficient composite arguments for :Map()",
                   map0Highlight.get().getDescription().contains("insufficient composite arguments: expected 2 schema type arguments"));

        // 9. Line 10: :type :Union(:Int32 :Enum[]) -> exact range of nested ':Enum[]'
        var typeOffset = text.indexOf(":type");
        var nestedEnumOffset = text.indexOf(":Enum[]", typeOffset);
        var nestedEnumEnd = nestedEnumOffset + ":Enum[]".length();
        var nestedEnumHighlight = errorHighlights.stream()
            .filter(h -> h.getStartOffset() == nestedEnumOffset && h.getEndOffset() == nestedEnumEnd)
            .findFirst();
        assertTrue("Expected nested :Enum[] in :type to be highlighted from offset " + nestedEnumOffset + " to " + nestedEnumEnd + 
                   ". Found highlights: " + errorHighlights, nestedEnumHighlight.isPresent());
        assertTrue("Message for nested :Enum[] must mention empty enum variant list",
                   nestedEnumHighlight.get().getDescription().contains("empty enum variant list: :Enum[] requires at least one value keyword variant"));
    }

    public void testWhitespacePaddedEmptyCompositeRangeExpansion() {
        var fixtureText = """
            {
              :defs {
                :EnumPad :Enum [   ]
                :TuplePad :Tuple (   )
                :UnionPad :Union (   )
              }
              :type :TuplePad
              :body ()
            }
            """;

        var psiFile = myFixture.configureByText("padded_empty_composites.stvn", fixtureText);
        var highlights = myFixture.doHighlighting();
        var errorHighlights = highlights.stream()
            .filter(h -> h.getSeverity().equals(HighlightSeverity.ERROR))
            .toList();

        var text = psiFile.getText();

        // 1. :EnumPad :Enum [   ]
        var enumPadOffset = text.indexOf(":Enum [   ]");
        var enumPadEnd = enumPadOffset + ":Enum [   ]".length();
        var enumPadHighlight = errorHighlights.stream()
            .filter(h -> h.getStartOffset() == enumPadOffset && h.getEndOffset() == enumPadEnd)
            .findFirst();
        assertTrue("Expected ':Enum [   ]' to be highlighted across full construct. Found: " + errorHighlights, enumPadHighlight.isPresent());

        // 2. :TuplePad :Tuple (   )
        var tuplePadOffset = text.indexOf(":Tuple (   )");
        var tuplePadEnd = tuplePadOffset + ":Tuple (   )".length();
        var tuplePadHighlight = errorHighlights.stream()
            .filter(h -> h.getStartOffset() == tuplePadOffset && h.getEndOffset() == tuplePadEnd)
            .findFirst();
        assertTrue("Expected ':Tuple (   )' to be highlighted across full construct. Found: " + errorHighlights, tuplePadHighlight.isPresent());

        // 3. :UnionPad :Union (   )
        var unionPadOffset = text.indexOf(":Union (   )");
        var unionPadEnd = unionPadOffset + ":Union (   )".length();
        var unionPadHighlight = errorHighlights.stream()
            .filter(h -> h.getStartOffset() == unionPadOffset && h.getEndOffset() == unionPadEnd)
            .findFirst();
        assertTrue("Expected ':Union (   )' to be highlighted across full construct. Found: " + errorHighlights, unionPadHighlight.isPresent());
    }

    public void testUnionDisjointnessInspectionVerification() {
        myFixture.enableInspections(new org.stvnadore.plugin.validation.StvnVariantStyleInspection());
        var projSettings = StvnProjectSettings.getInstance(getProject());
        if (projSettings != null) {
            projSettings.getState().enableRedundantTagInspection = true;
            projSettings.getState().preferImpliedSumTypes = true;
        }

        var text = """
                {
                  :defs {
                    :DisjointUnion    :Union( :Int :String :Boolean )
                    :UnsignedInt      { #unsigned } :Int
                    :OverlappingUnion :Union( :Int :UnsignedInt )
                  }
                  :type :Tuple( :DisjointUnion :OverlappingUnion )
                  :body (
                    #1 100
                    #1 200
                  )
                }
                """;
        myFixture.configureByText("union_disjointness_integration.stvn", text);
        var highlights = myFixture.doHighlighting();

        var errors = highlights.stream().filter(h -> h.getSeverity() == HighlightSeverity.ERROR).toList();
        assertEquals("Expected 0 compilation errors", 0, errors.size());

        var redundant = highlights.stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.WARNING && "Redundant variant tag [stvn-plugin:PW006-WARN_REDUNDANT_VARIANT_TAG]".equals(h.getDescription()))
            .toList();
        assertEquals("Expected exactly 1 warning on element 0 (#1 100) and 0 warnings on element 1 (#1 200)", 1, redundant.size());
    }

    public void testEitherAmbiguityDiagnosticVerification() {
        var ambiguousText = """
                {
                  :defs {
                    :UnsignedInt  { #unsigned } :Int
                    :EitherRepeat :Either( :Int :UnsignedInt )
                  }
                  :type :EitherRepeat
                  :body 1
                }
                """;
        var psiFile = myFixture.configureByText("either_ambiguous.stvn", ambiguousText);
        var highlights = myFixture.doHighlighting();
        var errors = highlights.stream()
            .filter(h -> h.getSeverity().equals(HighlightSeverity.ERROR))
            .toList();

        assertFalse("Expected compilation error for ambiguous implicit :Either resolution", errors.isEmpty());
        var errorDescriptions = errors.stream().map(HighlightInfo::getDescription).toList();
        assertTrue(
            "Expected error containing 'Ambiguous implicit resolution: Value matches both Left and Right branches of :Either'. Found: " + errorDescriptions,
            errorDescriptions.stream().anyMatch(d -> d != null && d.contains("Ambiguous implicit resolution: Value matches both Left and Right branches of :Either"))
        );

        // Verify coordinate clamping on '1'
        var text = psiFile.getText();
        var bodyIdx = text.indexOf(":body");
        var oneOffset = text.indexOf("1", bodyIdx);
        var oneHighlight = errors.stream()
            .filter(h -> h.getStartOffset() == oneOffset && h.getEndOffset() == oneOffset + 1)
            .findFirst();
        assertTrue("Expected error highlight to clamp precisely to '1'", oneHighlight.isPresent());

        // Verify explicit #Left 1 produces 0 errors and 0 warnings
        setUseLongFormSumTypes(true);
        myFixture.enableInspections(new org.stvnadore.plugin.validation.StvnVariantStyleInspection());
        var projSettings = StvnProjectSettings.getInstance(getProject());
        if (projSettings != null) {
            projSettings.getState().enableRedundantTagInspection = true;
            projSettings.getState().preferImpliedSumTypes = true;
        }

        var leftText = """
                {
                  :defs {
                    :UnsignedInt  { #unsigned } :Int
                    :EitherRepeat :Either( :Int :UnsignedInt )
                  }
                  :type :EitherRepeat
                  :body #Left 1
                }
                """;
        myFixture.configureByText("either_explicit_left.stvn", leftText);
        var leftHighlights = myFixture.doHighlighting();
        assertEquals("Expected 0 errors for explicit #Left 1", 0, leftHighlights.stream().filter(h -> h.getSeverity() == HighlightSeverity.ERROR).count());
        assertEquals("Expected 0 warnings for explicit #Left 1", 0, leftHighlights.stream().filter(h -> h.getSeverity() == HighlightSeverity.WARNING).count());

        var rightText = """
                {
                  :defs {
                    :UnsignedInt  { #unsigned } :Int
                    :EitherRepeat :Either( :Int :UnsignedInt )
                  }
                  :type :EitherRepeat
                  :body #Right 1
                }
                """;
        myFixture.configureByText("either_explicit_right.stvn", rightText);
        var rightHighlights = myFixture.doHighlighting();
        assertEquals("Expected 0 errors for explicit #Right 1", 0, rightHighlights.stream().filter(h -> h.getSeverity() == HighlightSeverity.ERROR).count());
        assertEquals("Expected 0 warnings for explicit #Right 1", 0, rightHighlights.stream().filter(h -> h.getSeverity() == HighlightSeverity.WARNING).count());
    }

    public void testEitherRuleEViolationUntaggedLeftBranch() {
        var text = """
                {
                  :type :Either( :Int :String )
                  :body 42
                }
                """;
        var psiFile = myFixture.configureByText("either_rule_e_left.stvn", text);
        var highlights = myFixture.doHighlighting();
        var errors = highlights.stream().filter(h -> h.getSeverity() == HighlightSeverity.ERROR).toList();
        assertFalse("Expected compilation error for untagged Left branch under Rule E", errors.isEmpty());
        var errorDescriptions = errors.stream().map(HighlightInfo::getDescription).toList();
        assertTrue(
            "Expected error containing 'Rule E Violation: Untagged value matching Left branch of :Either is non-inferable; explicit #Left tag is required'. Found: " + errorDescriptions,
            errorDescriptions.stream().anyMatch(d -> d != null && d.contains("Rule E Violation: Untagged value matching Left branch of :Either is non-inferable; explicit #Left tag is required"))
        );

        // Verify coordinate clamping on '42'
        var docText = psiFile.getText();
        var bodyIdx = docText.indexOf(":body");
        var numOffset = docText.indexOf("42", bodyIdx);
        var numHighlight = errors.stream()
            .filter(h -> h.getStartOffset() == numOffset && h.getEndOffset() == numOffset + 2)
            .findFirst();
        assertTrue("Expected error highlight to clamp precisely to '42'", numHighlight.isPresent());
    }

    public void testEitherRuleFNormativeNegativeExample() {
        var text = """
                {
                  :type :Seq( :Option( :Either( :String :Float ) ) )
                  :body [ "test" ]
                }
                """;
        myFixture.configureByText("either_rule_f_negative.stvn", text);
        var highlights = myFixture.doHighlighting();
        var errors = highlights.stream().filter(h -> h.getSeverity() == HighlightSeverity.ERROR).toList();
        assertFalse("Expected compilation error for Section 8.1 Rule F normative negative example", errors.isEmpty());
        var errorDescriptions = errors.stream().map(HighlightInfo::getDescription).toList();
        assertTrue(
            "Expected error containing Rule E violation diagnostic for [ \"test\" ]. Found: " + errorDescriptions,
            errorDescriptions.stream().anyMatch(d -> d != null && d.contains("Rule E Violation: Untagged value matching Left branch of :Either is non-inferable; explicit #Left tag is required"))
        );
    }

    public void testEitherRuleFNormativePositiveExamples() {
        var text = """
                {
                  :type :Seq( :Option( :Either( :String :Float ) ) )
                  :body [
                    #Left "test"
                    42.5
                  ]
                }
                """;
        myFixture.configureByText("either_rule_f_positive.stvn", text);
        var highlights = myFixture.doHighlighting();
        var errors = highlights.stream().filter(h -> h.getSeverity() == HighlightSeverity.ERROR).toList();
        var warnings = highlights.stream().filter(h -> h.getSeverity() == HighlightSeverity.WARNING).toList();
        assertEquals("Expected 0 errors for Section 8.1 Rule F positive examples", 0, errors.size());
        assertEquals("Expected 0 warnings for Section 8.1 Rule F positive examples", 0, warnings.size());
    }

    public void testRuleStr04FencedStringInspectionAndWolfIntegration() {
        myFixture.enableInspections(new org.stvnadore.plugin.validation.StvnFencedStringInspection());
        String invalidText = """
            {
              :type :String
              :body \"\"\"[C++]
              int main() { return 0; }
              [C++]\"\"\"
            }
            """;
        var psiFile = myFixture.configureByText("str04_wolf_test.stvn", invalidText);
        var virtualFile = psiFile.getVirtualFile();
        assertNotNull("VirtualFile must not be null", virtualFile);

        var wolf = WolfTheProblemSolver.getInstance(getProject());
        if (wolf instanceof com.intellij.codeInsight.daemon.impl.MockWolfTheProblemSolver mockWolf) {
            mockWolf.setDelegate(com.intellij.codeInsight.daemon.impl.WolfTheProblemSolverImpl.createTestInstance(getProject()));
        }

        try {
            var highlights = myFixture.doHighlighting();
            var hasErrors = highlights.stream().anyMatch(h ->
                h.getSeverity().equals(HighlightSeverity.ERROR) &&
                h.getDescription() != null &&
                h.getDescription().contains("Rule STR-04 violation"));
            assertTrue("Highlighting must emit ERROR citing Rule STR-04 for illegal tag 'C++'", hasErrors);
            com.intellij.testFramework.PlatformTestUtil.dispatchAllEventsInIdeEventQueue();
            assertTrue("WolfTheProblemSolver must report str04_wolf_test.stvn as problem file",
                    wolf.isProblemFile(virtualFile));

            // Fix the opening and closing delimiters to valid identifier
            var validText = """
                {
                  :type :String
                  :body \"\"\"[CPP]
                  int main() { return 0; }
                  [CPP]\"\"\"
                }
                """;
            com.intellij.openapi.command.WriteCommandAction.runWriteCommandAction(getProject(), () -> {
                myFixture.getEditor().getDocument().setText(validText);
            });
            com.intellij.psi.PsiDocumentManager.getInstance(getProject()).commitAllDocuments();

            var cleanHighlights = myFixture.doHighlighting();
            var cleanErrors = cleanHighlights.stream().anyMatch(h ->
                h.getSeverity().equals(HighlightSeverity.ERROR));
            assertFalse("Highlighting must emit zero errors for valid fenced string", cleanErrors);
            com.intellij.testFramework.PlatformTestUtil.dispatchAllEventsInIdeEventQueue();
            assertFalse("WolfTheProblemSolver must clear str04_wolf_test.stvn after fix",
                    wolf.isProblemFile(virtualFile));
        } finally {
            if (wolf instanceof com.intellij.codeInsight.daemon.impl.MockWolfTheProblemSolver mockWolf) {
                mockWolf.resetDelegate();
            }
        }
    }

    public void testRuleStr04OrphanClosingDelimiterRejectedWithoutBlockTrigger() {
        String invalidText = """
            {
              :type :String
              :body [SQL]\"\"\"
            }
            """;
        myFixture.configureByText("str04_orphan_test.stvn", invalidText);
        var highlights = myFixture.doHighlighting();
        var hasOrphanError = highlights.stream().anyMatch(h ->
            h.getSeverity().equals(HighlightSeverity.ERROR) &&
            h.getDescription() != null &&
            h.getDescription().contains("Rule STR-04 violation: Orphan or unexpected closing fence delimiter"));
        assertTrue("Highlighting must emit ERROR citing Rule STR-04 orphan delimiter", hasOrphanError);
    }

    public void testUnionDuplicateNominalBranchesAmbiguousUntagged() {
        var psiFile = myFixture.configureByText(
            "union_duplicate_untagged.stvn",
            """
            {
              :defs {
                :MyInt { #minIncl 1 } :Int
                :BadUnion :Union( :MyInt :MyInt )
              }
              :type :BadUnion
              :body 42
            }
            """
        );

        var highlights = myFixture.doHighlighting();
        var errors = highlights.stream()
            .filter(h -> h.getSeverity().equals(HighlightSeverity.ERROR))
            .toList();

        assertFalse("Expected ambiguity compilation error for untagged payload targeting duplicate union branches", errors.isEmpty());
        var errorDescriptions = errors.stream().map(HighlightInfo::getDescription).toList();
        assertTrue(
            "Expected error containing 'Ambiguous implicit resolution: Value matches multiple branches'. Found: " + errorDescriptions,
            errorDescriptions.stream().anyMatch(d -> d != null && d.contains("Ambiguous implicit resolution: Value matches multiple branches"))
        );

        var text = psiFile.getText();
        var fortyTwoOffset = text.lastIndexOf("42");
        var errorAtToken = errors.stream()
            .filter(h -> h.getStartOffset() == fortyTwoOffset && h.getEndOffset() == fortyTwoOffset + 2)
            .findFirst();
        assertTrue("Expected error highlight to clamp precisely to '42'", errorAtToken.isPresent());
    }

    public void testEitherDuplicateNominalBranchesAmbiguousUntagged() {
        var psiFile = myFixture.configureByText(
            "either_duplicate_untagged.stvn",
            """
            {
              :defs {
                :IdenticalEither :Either( :Int :Int )
              }
              :type :IdenticalEither
              :body 42
            }
            """
        );

        var highlights = myFixture.doHighlighting();
        var errors = highlights.stream()
            .filter(h -> h.getSeverity().equals(HighlightSeverity.ERROR))
            .toList();

        assertFalse("Expected ambiguity compilation error for untagged payload targeting duplicate either branches", errors.isEmpty());
        var errorDescriptions = errors.stream().map(HighlightInfo::getDescription).toList();
        assertTrue(
            "Expected error containing 'Ambiguous implicit either: Both sides are identical (:Int), explicit #Left or #Right tag is required'. Found: " + errorDescriptions,
            errorDescriptions.stream().anyMatch(d -> d != null && d.contains("Ambiguous implicit either: Both sides are identical (:Int), explicit #Left or #Right tag is required"))
        );

        var text = psiFile.getText();
        var fortyTwoOffset = text.lastIndexOf("42");
        var errorAtToken = errors.stream()
            .filter(h -> h.getStartOffset() == fortyTwoOffset && h.getEndOffset() == fortyTwoOffset + 2)
            .findFirst();
        assertTrue("Expected error highlight to clamp precisely to '42'", errorAtToken.isPresent());
    }

    public void testSumTypeDuplicateNominalBranchesExplicitTagsZeroErrors() {
        setUseLongFormSumTypes(true);
        myFixture.enableInspections(new org.stvnadore.plugin.validation.StvnVariantStyleInspection());
        var projSettings = StvnProjectSettings.getInstance(getProject());
        if (projSettings != null) {
            projSettings.getState().enableRedundantTagInspection = true;
            projSettings.getState().preferImpliedSumTypes = true;
        }

        myFixture.configureByText(
            "sum_type_duplicate_explicit.stvn",
            """
            {
              :defs {
                :IdenticalEither :Either( :Int :Int )
                :IdenticalUnion  :Union( :Int :Int :Int )
                :RootPayload     :Tuple(
                  :IdenticalEither
                  :IdenticalEither
                  :IdenticalUnion
                  :IdenticalUnion
                  :IdenticalUnion
                )
              }
              :type :RootPayload
              :body (
                #Left 100
                #Right 200
                #1 300
                #2 400
                #3 500
              )
            }
            """
        );

        var highlights = myFixture.doHighlighting();
        var errors = highlights.stream()
            .filter(h -> h.getSeverity().equals(HighlightSeverity.ERROR))
            .toList();
        assertEquals("Expected 0 compilation errors for explicit variant tags on duplicate branches", 0, errors.size());

        var warnings = highlights.stream()
            .filter(h -> h.getSeverity().equals(HighlightSeverity.WARNING) && "Redundant variant tag [stvn-plugin:PW006-WARN_REDUNDANT_VARIANT_TAG]".equals(h.getDescription()))
            .toList();
        assertEquals("Explicit tags on identical branches are mandatory discriminators and must produce 0 redundant tag warnings", 0, warnings.size());
    }

    public void testTupleArityUnderflowPinsToClosingParen() {
        var psiFile = myFixture.configureByText(
            "tuple_underflow.stvn",
            """
            {
              :type :Tuple( :Int :Int )
              :body (
                10
              )
            }
            """
        );

        var highlights = myFixture.doHighlighting();
        var errors = highlights.stream()
            .filter(h -> h.getSeverity().equals(HighlightSeverity.ERROR))
            .toList();

        assertFalse("Expected tuple arity underflow error", errors.isEmpty());
        var arityError = errors.stream()
            .filter(h -> h.getDescription() != null && h.getDescription().contains("Tuple arity mismatch"))
            .findFirst();
        assertTrue("Expected error matching 'Tuple arity mismatch'", arityError.isPresent());
        assertEquals(StvnDiagnosticFormatter.formatCore("Tuple arity mismatch: Expected 2 elements, got 1 (1 missing)", "TUPLE_ARITY_MISMATCH"), arityError.get().getDescription());

        var text = psiFile.getText();
        var rparenOffset = text.lastIndexOf(')');
        assertEquals("Error highlight must start precisely at ')'", rparenOffset, arityError.get().getStartOffset());
        assertEquals("Error highlight must end precisely after ')'", rparenOffset + 1, arityError.get().getEndOffset());

        var tenOffset = text.indexOf("10");
        var childError = errors.stream()
            .filter(h -> h.getStartOffset() == tenOffset)
            .findFirst();
        assertTrue("Valid child value '10' must remain completely unblemished", childError.isEmpty());
    }

    public void testInFlightUnionTagBoundsEnforcement() {
        var text = """
            {
              :defs {
                :EitherA :Either( :Int :String )
                :EitherB :Either( :Int :String )
                :UnionLikeEitherC :Union( :Int :String )
              }
              :type :Tuple(
                :EitherA
                :EitherB
                :Boolean
                :UnionLikeEitherC
                :UnionLikeEitherC
                :UnionLikeEitherC
              )
              :body (
                #Right 9
                #Right 1
                #TRUE
                #1 1
                #2 2
                #3
              )
            }
            """;
        myFixture.configureByText("in_flight_union_bounds.stvn", text);

        var highlights = myFixture.doHighlighting();
        var boundsError = highlights.stream()
            .filter(h -> h.getSeverity().equals(HighlightSeverity.ERROR))
            .filter(h -> h.getDescription() != null && h.getDescription().contains("Union variant tag '#3' exceeds branch count (2)"))
            .findFirst();

        assertTrue("Expected in-flight Rule G error on '#3' before payload value is entered", boundsError.isPresent());
        var error = boundsError.get();
        var docText = myFixture.getEditor().getDocument().getText();
        var targetText = docText.substring(error.getStartOffset(), error.getEndOffset());
        assertEquals("Error range must clamp strictly to '#3'", "#3", targetText);
    }

    public void testChildFaultIsolationSingleErrorOnOutOfBoundsUnionTag() {
        var text = """
            {
              :defs {
                :EitherA :Either( :Int :String )
                :EitherB :Either( :Int :String )
                :UnionLikeEitherC :Union( :Int :String )
              }
              :type :Tuple(
                :EitherA
                :EitherB
                :Boolean
                :UnionLikeEitherC
                :UnionLikeEitherC
                :UnionLikeEitherC
              )
              :body (
                #Left 9
                #Left 1
                #TRUE
                #1 1
                #2 "ok"
                #3 3
              )
            }
            """;
        myFixture.configureByText("child_fault_isolation.stvn", text);

        var highlights = myFixture.doHighlighting();
        var errorHighlights = highlights.stream()
            .filter(h -> h.getSeverity().equals(HighlightSeverity.ERROR))
            .toList();

        assertEquals("Expected exactly 1 error highlight for '#3 3' in 6-element tuple", 1, errorHighlights.size());
        var error = errorHighlights.get(0);
        assertNotNull(error.getDescription());
        assertTrue("Error message must match canonical Rule G text",
            error.getDescription().contains("Union variant tag '#3' exceeds branch count (2)"));

        var docText = myFixture.getEditor().getDocument().getText();
        var targetText = docText.substring(error.getStartOffset(), error.getEndOffset());
        assertEquals("Error range must clamp strictly to variant tag '#3'", "#3", targetText);

        var hasArityMismatch = highlights.stream()
            .filter(h -> h.getSeverity().equals(HighlightSeverity.ERROR))
            .anyMatch(h -> h.getDescription() != null && h.getDescription().contains("Tuple arity mismatch"));
        assertFalse("Must have zero cascading TUPLE_ARITY_MISMATCH errors on closing delimiter ')'", hasArityMismatch);
    }

    public void testInFlightUnionTagOutOfBoundsZeroErrorsOnValidSiblings() {
        var text = """
            {
              :defs {
                :EitherA :Either( :Int32 :String )
                :EitherB :Either( :Int32 :String )
                :UnionLikeEitherC :Union( :Int32 :String )
              }
              :type :Tuple(
                :EitherA
                :EitherB
                :Boolean
                :UnionLikeEitherC
                :UnionLikeEitherC
                :UnionLikeEitherC
              )
              :body (
                #Right 9
                #Right 1
                #TRUE
                #1 1
                #2 2
                #3
              )
            }
            """;
        myFixture.configureByText("union_sibling_isolation.stvn", text);

        var highlights = myFixture.doHighlighting();
        var element4Offset = text.indexOf("#1 1");
        var element4End = element4Offset + "#1 1".length();

        var element4Errors = highlights.stream()
            .filter(h -> h.getSeverity().equals(HighlightSeverity.ERROR) || h.getSeverity().equals(HighlightSeverity.WARNING))
            .filter(h -> h.getStartOffset() >= element4Offset && h.getEndOffset() <= element4End)
            .toList();

        assertTrue("Element 4 ('#1 1') on line 30 must have zero errors and zero warnings when element 6 has '#3'",
            element4Errors.isEmpty());

        var boundsErrors = highlights.stream()
            .filter(h -> h.getSeverity().equals(HighlightSeverity.ERROR))
            .filter(h -> h.getDescription() != null && h.getDescription().contains("Union variant tag '#3' exceeds branch count (2)"))
            .toList();
        assertEquals("Expected exactly 1 Rule G bounds error on '#3'", 1, boundsErrors.size());
    }

    public void testInFlightBareHashZeroErrorsOnValidSiblings() {
        var text = """
            {
              :defs {
                :EitherA :Either( :Int32 :String )
                :EitherB :Either( :Int32 :String )
                :UnionLikeEitherC :Union( :Int32 :String )
              }
              :type :Tuple(
                :EitherA
                :EitherB
                :Boolean
                :UnionLikeEitherC
                :UnionLikeEitherC
                :UnionLikeEitherC
              )
              :body (
                #Right 9
                #Right 1
                #TRUE
                #1 1
                #2 2
                #
              )
            }
            """;
        myFixture.configureByText("bare_hash_sibling_isolation.stvn", text);

        var highlights = myFixture.doHighlighting();
        var element4Offset = text.indexOf("#1 1");
        var element4End = element4Offset + "#1 1".length();

        var element4Errors = highlights.stream()
            .filter(h -> h.getSeverity().equals(HighlightSeverity.ERROR) || h.getSeverity().equals(HighlightSeverity.WARNING))
            .filter(h -> h.getStartOffset() >= element4Offset && h.getEndOffset() <= element4End)
            .toList();

        assertTrue("Element 4 ('#1 1') on line 30 must have zero errors and zero warnings when element 6 has bare '#'",
            element4Errors.isEmpty());
    }

    public void testBareHashDisplaysSanitizedDomainMessageAndQuickFixes() {
        var text = """
            {
              :defs {
                :UnionLikeEitherC :Union( :Int32 :String )
              }
              :type :Tuple( :UnionLikeEitherC )
              :body (
                #
              )
            }
            """;
        myFixture.configureByText("bare_hash_sanitized.stvn", text);

        var highlights = myFixture.doHighlighting();
        var hashOffset = text.lastIndexOf("#");

        var tokenErrorPresent = highlights.stream()
            .anyMatch(h -> h.getDescription() != null && h.getDescription().contains("token recognition error"));
        assertFalse("Editor must never display raw ANTLR jargon 'token recognition error'", tokenErrorPresent);

        var sanitizedHighlight = highlights.stream()
            .filter(h -> h.getStartOffset() == hashOffset)
            .filter(h -> h.getDescription() != null
                && (h.getDescription().contains("Standalone hash '#' is prohibited in STVN syntax")
                    || h.getDescription().contains("Incomplete variant tag '#'")))
            .findFirst();
        assertTrue("Bare '#' highlight must display sanitized domain message",
            sanitizedHighlight.isPresent());

        var quickFixes = myFixture.getAllQuickFixes();
        var hasComplete1 = quickFixes.stream().anyMatch(f -> f.getText().contains("Complete with #1"));
        var hasComplete2 = quickFixes.stream().anyMatch(f -> f.getText().contains("Complete with #2"));
        assertTrue("Must offer quick-fix 'Complete with #1'", hasComplete1);
        assertTrue("Must offer quick-fix 'Complete with #2'", hasComplete2);
    }

    /**
     * Verifies that inlay type hints are completely suppressed for structurally mismatched AST literals.
     */
    public void testInlayHintsSuppressedOnStructuralKindMismatch() {
        var text = """
            {
              :defs {
                :String0 :String
              }
              :type :Map( :String0 :Set( :String0 ) )
              :body {
                [ ""<hint text=":String0 (-> :String)"/> "" ]
              }<hint text=":Map( :String0 :Set( :String0 ) )"/>
            }
            """;
        myFixture.configureByText("suppressed_inlay_mismatch.stvn", text);
        runInlayVerification();
    }

    public void testIntegerFacetBoundOverflowProjectsErrorAnnotation() {
        var text = """
            {
              :defs {
                :Int32 { #minIncl -2147483649 } :Int
              }
              :type :Int32
              :body 0
            }
            """;
        myFixture.configureByText("uhoh_facet_overflow.stvn", text);
        var highlights = myFixture.doHighlighting();

        var facetOffset = text.indexOf("#minIncl -2147483649");
        var facetEnd = facetOffset + "#minIncl -2147483649".length();

        var facetError = highlights.stream()
            .filter(h -> h.getSeverity().equals(HighlightSeverity.ERROR))
            .filter(h -> h.getStartOffset() >= facetOffset && h.getEndOffset() <= facetEnd)
            .filter(h -> h.getDescription() != null && h.getDescription().contains("Constraint violation (:Int32)"))
            .findFirst();

        assertTrue("Expected Line 3 ERR_INTEGER_OVERFLOW error annotation pinned to #minIncl -2147483649", facetError.isPresent());
    }

    public void testDegradedSchemaHoverDisplaysCleanFallbackAndInvalidBadge() {
        var text = """
            {
              :defs {
                :Int32 { #minIncl -2147483649 } :Int
              }
              :type :Int32
              :body 0
            }
            """;
        myFixture.configureByText("uhoh_hover.stvn", text);
        myFixture.doHighlighting();

        var provider = new org.stvnadore.plugin.documentation.StvnDocumentationProvider();
        var defOffset = text.indexOf(":Int32");
        var defElem = myFixture.getFile().findElementAt(defOffset);
        assertNotNull(defElem);
        var docElem = provider.getCustomDocumentationElement(myFixture.getEditor(), myFixture.getFile(), defElem, defOffset);
        assertNotNull(docElem);
        var doc = provider.generateDoc(docElem, defElem);
        assertNotNull("Hover documentation must not be null", doc);

        // 1. Amber warning banner must display clean underlying base type :Int and suspension notice
        assertTrue("Expected clean underlying base type (:Int) in degraded warning banner",
            doc.contains("underlying base type: <code>:Int</code>"));
        assertTrue("Expected payload suspension notice in degraded warning banner",
            doc.contains("Payload evaluation is suspended."));
        assertFalse("Degraded warning banner must NOT contain corrupted metadata map",
            doc.contains("underlying base type: <code>{ #minIncl -2147483649 } :Int</code>"));

        // 2. Zone 2 effective facets table must display #minIncl -2147483649 with status Invalid
        assertTrue("Zone 2 must display #minIncl facet", doc.contains("<code>#minIncl</code>"));
        assertTrue("Zone 2 must display -2147483649 effective value", doc.contains("<code>-2147483649</code>"));
        assertTrue("Zone 2 must display Invalid status badge", doc.contains(">Invalid</b>"));
        assertFalse("Zone 2 must NOT display Active status for violating facet", doc.contains(">Active</b>"));

        // 3. Zone 2 must restore default traits #equatable and #comparable
        assertTrue("Zone 2 must display #equatable trait row", doc.contains("<code>#equatable</code>"));
        assertTrue("Zone 2 must display #comparable trait row", doc.contains("<code>#comparable</code>"));

        // 4. Zone 3 must NOT display #equatable or #comparable as unset options
        var zone3Start = doc.indexOf("<b>Authoring Capabilities &amp; Context:</b>");
        var zone3 = zone3Start >= 0 ? doc.substring(zone3Start) : "";
        assertFalse("Zone 3 Configurable Options must NOT contain #equatable", zone3.contains("<code>#equatable</code>"));
        assertFalse("Zone 3 Configurable Options must NOT contain #comparable", zone3.contains("<code>#comparable</code>"));
    }

    public void testLargeStringCapacityQuickDocDoesNotOverflow() {
        var text = """
            {
              :defs {
                :LargeBlob { #maxSize 10995116277760 } :String
              }
              :type :LargeBlob
              :body "data"
            }
            """;
        myFixture.configureByText("large_blob_doc.stvn", text);
        myFixture.doHighlighting();

        var provider = new org.stvnadore.plugin.documentation.StvnDocumentationProvider();
        var blobOffset = text.indexOf(":LargeBlob");
        var blobElem = myFixture.getFile().findElementAt(blobOffset);
        assertNotNull(blobElem);
        var docElem = provider.getCustomDocumentationElement(myFixture.getEditor(), myFixture.getFile(), blobElem, blobOffset);
        assertNotNull(docElem);
        var doc = provider.generateDoc(docElem, blobElem);
        assertNotNull("Hover doc for :LargeBlob must not be null", doc);
        assertTrue("Hover doc must display 10995116277760 without NumberFormatException",
            doc.contains("10995116277760"));
    }

    public void testConstantInspectionAccepts128BitNanosecondEpoch() {
        var text = """
            {
              :defs {
                :NanoTimestamp { #ns } :TimeEpoch
                #TIMESTAMP :NanoTimestamp 18446744073709551615
              }
              :type :String
              :body "valid"
            }
            """;
        myFixture.configureByText("epoch_128bit_const.stvn", text);
        myFixture.enableInspections(new org.stvnadore.plugin.validation.StvnConstantRangeInspection());
        var highlights = myFixture.doHighlighting();

        var errors = highlights.stream()
            .filter(h -> h.getSeverity().equals(HighlightSeverity.ERROR))
            .filter(h -> h.getDescription() != null && h.getDescription().contains("out of range"))
            .toList();

        assertTrue("128-bit nanosecond epoch constant (18446744073709551615) must be accepted without overflow error",
            errors.isEmpty());
    }

    public void testMirroredDateTimeTripartiteModeMatrixMismatchFixtureRendersAllSixErrors() throws Exception {
        var fixturePath = Paths.get(getTestDataPath(), "syntax", "invalid", "date_time_tripartite_mode_matrix_mismatch.stvn");
        var contractPath = Paths.get(getTestDataPath(), "syntax", "invalid", "date_time_tripartite_mode_matrix_mismatch.contract.stvn_i");
        assertTrue("Mirrored fixture must exist: " + fixturePath, Files.isRegularFile(fixturePath));
        assertTrue("Mirrored contract must exist: " + contractPath, Files.isRegularFile(contractPath));

        var expectations = parseErrorContract(contractPath, fixturePath.getFileName().toString());
        assertEquals("Contract must specify 6 coordinate-pinned errors", 6, expectations.size());

        myFixture.configureByFile("syntax/invalid/date_time_tripartite_mode_matrix_mismatch.stvn");
        myFixture.enableInspections(new org.stvnadore.plugin.validation.StvnTemporalModeInspection());

        var errors = myFixture.doHighlighting().stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
            .toList();

        assertEquals("Headless editor must render all 6 errors with 0 suppressed E019 diagnostics: " + errors,
            6, errors.size());

        for (var exp : expectations) {
            var matched = errors.stream()
                .filter(h -> h.getStartOffset() == exp.startOffset() && h.getEndOffset() == exp.endOffset())
                .findFirst();
            assertTrue("Missing highlight at [" + exp.startOffset() + ", " + exp.endOffset() + "] for "
                + exp.canonicalCode() + "/" + exp.symbolicId() + "; actual=" + errors, matched.isPresent());
            assertTrue("Highlight description must contain contract message '" + exp.messageSubstring()
                + "', got: " + matched.get().getDescription(),
                matched.get().getDescription() != null && matched.get().getDescription().contains(exp.messageSubstring()));
        }
    }

    public void testMirroredUseNestedAndDomainOmittedInMetaSharedFixtures() {
        var warnPath = Paths.get(getTestDataPath(), "syntax", "valid", "metadata_warnings", "warn_domain_omitted_in_meta.json.stvn_i");
        var useNestedPath = Paths.get(getTestDataPath(), "syntax", "valid", "modules", "use_nested.json.stvn_i");
        assertTrue("Mirrored warn_domain_omitted_in_meta.json.stvn_i must exist", Files.isRegularFile(warnPath));
        assertTrue("Mirrored use_nested.json.stvn_i must exist", Files.isRegularFile(useNestedPath));

        myFixture.configureByFile("syntax/valid/metadata_warnings/warn_domain_omitted_in_meta.json.stvn_i");
        var warnHighlights = myFixture.doHighlighting();
        var warnErrors = warnHighlights.stream().filter(h -> h.getSeverity() == HighlightSeverity.ERROR).toList();
        assertTrue("warn_domain_omitted_in_meta.json.stvn_i must have zero errors: " + warnErrors, warnErrors.isEmpty());
        var domainWarnings = warnHighlights.stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.WARNING)
            .filter(h -> h.getDescription() != null && h.getDescription().contains("WARN_DOCUMENT_DOMAIN_OMITTED_IN_META"))
            .toList();
        assertEquals("Expected WARN_DOCUMENT_DOMAIN_OMITTED_IN_META on warn_domain_omitted_in_meta.json.stvn_i", 1, domainWarnings.size());

        myFixture.configureByFile("syntax/valid/modules/use_nested.json.stvn_i");
        myFixture.enableInspections(new org.stvnadore.plugin.validation.StvnStringCapacityInspection());
        var useNestedHighlights = myFixture.doHighlighting();
        var useNestedErrors = useNestedHighlights.stream().filter(h -> h.getSeverity() == HighlightSeverity.ERROR).toList();
        assertTrue("use_nested.json.stvn_i must have zero errors (no false-positive trailing slash or unresolved type): " + useNestedErrors,
            useNestedErrors.isEmpty());
        var useNestedDomainWarn = useNestedHighlights.stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.WARNING)
            .filter(h -> h.getDescription() != null && h.getDescription().contains("WARN_DOCUMENT_DOMAIN_OMITTED_IN_META"))
            .toList();
        assertTrue("use_nested.json.stvn_i declares #domain \"json\" and must have zero WARN_DOCUMENT_DOMAIN_OMITTED_IN_META warnings",
            useNestedDomainWarn.isEmpty());
        var useNestedCapacityWarn = useNestedHighlights.stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.WARNING)
            .filter(h -> h.getDescription() != null && h.getDescription().contains("WARN_NOMINAL_STRING_UNADORNED"))
            .toList();
        assertEquals("Expected WARN_NOMINAL_STRING_UNADORNED on inline :String in use_nested.json.stvn_i", 1, useNestedCapacityWarn.size());
    }

    public void testStage4GauntletMapDuplicateKeySetDuplicateAndBoundedBatchSeqUX() throws Exception {
        var fixturePath = Paths.get(
            getTestDataPath(),
            "metadata",
            "invalid",
            "map_constraints",
            "inv_map_duplicate_key_and_set_cardinality_stage4.stvn_i"
        );
        var contractPath = Paths.get(
            getTestDataPath(),
            "metadata",
            "invalid",
            "map_constraints",
            "inv_map_duplicate_key_and_set_cardinality_stage4.contract.stvn_i"
        );
        assertTrue("Mirrored Stage 4 fixture must exist: " + fixturePath, Files.isRegularFile(fixturePath));
        assertTrue("Mirrored Stage 4 contract must exist: " + contractPath, Files.isRegularFile(contractPath));

        var expectations = parseErrorContract(contractPath, fixturePath.getFileName().toString());
        assertEquals("Stage 4 contract must contain 3 expectations", 3, expectations.size());

        myFixture.configureByFile("metadata/invalid/map_constraints/inv_map_duplicate_key_and_set_cardinality_stage4.stvn_i");
        myFixture.enableInspections(
            new org.stvnadore.plugin.validation.StvnMapStructuralInspection(),
            new org.stvnadore.plugin.validation.StvnMapCapacityInspection(),
            new org.stvnadore.plugin.validation.StvnSeqCapacityInspection(),
            new org.stvnadore.plugin.validation.StvnSetCapacityInspection(),
            new org.stvnadore.plugin.validation.StvnStringCapacityInspection(),
            new org.stvnadore.plugin.validation.StvnStringCardinalityInspection(),
            new org.stvnadore.plugin.validation.StvnMetadataFacetInspection()
        );
        var highlights = myFixture.doHighlighting();
        var errors = highlights.stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
            .toList();
        assertEquals("Expected exactly 3 non-duplicate ERROR highlights on Stage 4 gauntlet fixture: " + errors, 3, errors.size());

        for (var exp : expectations) {
            var expectedTag = "[stvn-core:" + exp.canonicalCode() + "-" + exp.symbolicId() + "]";
            var matched = errors.stream()
                .filter(h -> h.getStartOffset() == exp.startOffset() && h.getEndOffset() == exp.endOffset())
                .findFirst();
            assertTrue("Missing Stage 4 highlight at [" + exp.startOffset() + ", " + exp.endOffset() + "] for "
                + expectedTag + "; actual=" + errors, matched.isPresent());
            var desc = matched.get().getDescription();
            assertNotNull(desc);
            assertTrue("Expected unified tag " + expectedTag + " in '" + desc + "'", desc.contains(expectedTag));
        }

        // Verify :BoundedBatchSeq is NOT falsely marked as degraded
        assertFalse(
            ":BoundedBatchSeq has valid :defs constraints and must NOT be marked degraded",
            StvnTypeResolver.isDegradedNominalAlias(myFixture.getFile(), ":BoundedBatchSeq")
        );

        var provider = new org.stvnadore.plugin.documentation.StvnDocumentationProvider();
        var fileText = myFixture.getFile().getText();
        var batchSeqOffset = fileText.indexOf(":BoundedBatchSeq");
        var batchSeqElem = myFixture.getFile().findElementAt(batchSeqOffset);
        assertNotNull(batchSeqElem);
        var batchSeqDocElem = provider.getCustomDocumentationElement(myFixture.getEditor(), myFixture.getFile(), batchSeqElem, batchSeqOffset);
        assertNotNull(batchSeqDocElem);
        var batchSeqDoc = provider.generateDoc(batchSeqDocElem, batchSeqElem);
        assertNotNull(batchSeqDoc);
        assertFalse("Valid :BoundedBatchSeq hover card must NOT contain Degraded Schema Warning",
            batchSeqDoc.contains("Degraded Schema Warning"));

        // Verify hover on 4th element 40 in [10 20 30 40] reports Violated
        var elem40Offset = fileText.indexOf("40]");
        var elem40Psi = myFixture.getFile().findElementAt(elem40Offset);
        assertNotNull(elem40Psi);
        var elem40DocElem = provider.getCustomDocumentationElement(myFixture.getEditor(), myFixture.getFile(), elem40Psi, elem40Offset);
        assertNotNull(elem40DocElem);
        var elem40Doc = provider.generateDoc(elem40DocElem, elem40Psi);
        assertNotNull(elem40Doc);
        assertTrue("Hover on 4th element 40 exceeding #maxSize 3 must report Violated",
            elem40Doc.contains("Violated"));

        // Verify quick-fixes on duplicate set element, duplicate map key, and excess element 40
        myFixture.getEditor().getCaretModel().moveToOffset(elem40Offset);
        var excessActions = myFixture.getAvailableIntentions().stream()
            .map(com.intellij.codeInsight.intention.IntentionAction::getText)
            .toList();
        assertTrue("Expected 'Remove excess element' quick-fix on 40, got: " + excessActions,
            excessActions.stream().anyMatch(t -> t.contains("Remove excess element '40' (exceeds #maxSize 3)")));
        assertFalse("Must NOT offer scalar exemplar '0' on excess container element 40: " + excessActions,
            excessActions.stream().anyMatch(t -> t.contains("Replace with exemplar value '0'")));
    }

    public void testStage5GauntletOverflowBoundsDiscreteFloatPrecisionAndUnderscoreLiteralUX() throws Exception {
        var metaFixturePath = Paths.get(
            getTestDataPath(),
            "metadata",
            "invalid",
            "precision_and_overflow",
            "inv_exact_float_precision_and_derived_maxsize_stage5.stvn_i"
        );
        var metaContractPath = Paths.get(
            getTestDataPath(),
            "metadata",
            "invalid",
            "precision_and_overflow",
            "inv_exact_float_precision_and_derived_maxsize_stage5.contract.stvn_i"
        );
        var synFixturePath = Paths.get(
            getTestDataPath(),
            "syntax",
            "invalid",
            "inv_numeric_underscore_resilient_body_stage5.stvn_i"
        );
        var synContractPath = Paths.get(
            getTestDataPath(),
            "syntax",
            "invalid",
            "inv_numeric_underscore_resilient_body_stage5.contract.stvn_i"
        );
        assertTrue("Mirrored Stage 5 metadata fixture must exist", Files.isRegularFile(metaFixturePath));
        assertTrue("Mirrored Stage 5 metadata contract must exist", Files.isRegularFile(metaContractPath));
        assertTrue("Mirrored Stage 5 syntax fixture must exist", Files.isRegularFile(synFixturePath));
        assertTrue("Mirrored Stage 5 syntax contract must exist", Files.isRegularFile(synContractPath));

        // 1. Validate Stage 5 metadata precision & overflow fixture
        var metaExpectations = parseErrorContract(metaContractPath, metaFixturePath.getFileName().toString());
        assertEquals(4, metaExpectations.size());

        myFixture.configureByFile("metadata/invalid/precision_and_overflow/inv_exact_float_precision_and_derived_maxsize_stage5.stvn_i");
        myFixture.enableInspections(
            new org.stvnadore.plugin.validation.StvnDiscreteIntervalInspection(),
            new org.stvnadore.plugin.validation.StvnMetadataFacetInspection(),
            new org.stvnadore.plugin.validation.StvnExcessiveExactFloatPrecisionInspection(),
            new org.stvnadore.plugin.validation.StvnMapCapacityInspection(),
            new org.stvnadore.plugin.validation.StvnSeqCapacityInspection(),
            new org.stvnadore.plugin.validation.StvnSetCapacityInspection(),
            new org.stvnadore.plugin.validation.StvnStringCapacityInspection(),
            new org.stvnadore.plugin.validation.StvnStringCardinalityInspection()
        );
        myFixture.doHighlighting();

        var floatPrecOffset = myFixture.getFile().getText().lastIndexOf("123.456");
        myFixture.getEditor().getCaretModel().moveToOffset(floatPrecOffset + 1);
        var floatActions = myFixture.getAvailableIntentions().stream()
            .map(com.intellij.codeInsight.intention.IntentionAction::getText)
            .toList();
        assertTrue("Expected rounding quick-fix '123.46' on 123.456, got: " + floatActions,
            floatActions.stream().anyMatch(t -> t.contains("Round value to #maxSize 5 significant digits '123.46'")));
        assertTrue("Expected truncation quick-fix '123.45' on 123.456, got: " + floatActions,
            floatActions.stream().anyMatch(t -> t.contains("Truncate value to #maxSize 5 significant digits '123.45'")));

        // Validate discrete #exact :Float #maxIncl quick-fix, #maxExcl 257 physical bound clamp, and PW005 warning
        var stage5DefsUxText = """
            {
              :defs {
                :BadUint8Bounds { #unsigned #size 8 #minIncl 0 #maxExcl 257 } :Int
                :BadExactFloatBounds { #exact #maxSize 6 #minIncl 0.0 #maxIncl 100.0 } :Float
                :HighPrec50Decimal { #exact #maxSize 50 } :Float
              }
              :type :HighPrec50Decimal
              :body 1.5
            }
            """;
        myFixture.configureByText("stage5_defs_ux.stvn", stage5DefsUxText);
        var metaHighlights = myFixture.doHighlighting();

        var maxInclFloatOffset = myFixture.getFile().getText().indexOf("#maxIncl 100.0");
        myFixture.getEditor().getCaretModel().moveToOffset(maxInclFloatOffset + 2);
        var boundActions = myFixture.getAvailableIntentions().stream()
            .map(com.intellij.codeInsight.intention.IntentionAction::getText)
            .toList();
        assertTrue("Expected '#maxIncl' -> '#maxExcl' quick-fix on discrete #exact :Float, got: " + boundActions,
            boundActions.stream().anyMatch(t -> t.contains("Replace '#maxIncl' with half-open bound '#maxExcl'")));

        var maxExcl257Offset = myFixture.getFile().getText().indexOf("#maxExcl 257");
        myFixture.getEditor().getCaretModel().moveToOffset(maxExcl257Offset + 10);
        var clampActions = myFixture.getAvailableIntentions().stream()
            .map(com.intellij.codeInsight.intention.IntentionAction::getText)
            .toList();
        assertTrue("Expected physical bound clamp quick-fix on #maxExcl 257, got: " + clampActions,
            clampActions.stream().anyMatch(t -> t.contains("Clamp '#maxExcl' to maximum physical bound '256'")));

        // Verify PW005 advisory warning on #maxSize 50 #exact :Float
        assertTrue("Expected [stvn-plugin:PW005-WARN_EXCESSIVE_EXACT_PRECISION] warning on :HighPrec50Decimal",
            metaHighlights.stream().anyMatch(h -> h.getSeverity() == HighlightSeverity.WARNING
                && h.getDescription() != null
                && h.getDescription().contains("[stvn-plugin:PW005-WARN_EXCESSIVE_EXACT_PRECISION]")));

        // 2. Validate Stage 5 underscore resilient body fixture
        var synExpectations = parseErrorContract(synContractPath, synFixturePath.getFileName().toString());
        assertEquals(4, synExpectations.size());

        myFixture.configureByFile("syntax/invalid/inv_numeric_underscore_resilient_body_stage5.stvn_i");
        var synHighlights = myFixture.doHighlighting();
        var synErrors = synHighlights.stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
            .toList();
        assertEquals("Expected all 4 resilient body errors on Stage 5 syntax fixture: " + synErrors,
            4, synErrors.size());
        assertTrue("Expected [stvn-core:E002-ERR_INVALID_NUMERIC_LITERAL] on prohibited underscore literal",
            synErrors.stream().anyMatch(h -> h.getDescription() != null
                && h.getDescription().contains("[stvn-core:E002-ERR_INVALID_NUMERIC_LITERAL]")));
        assertTrue("Expected [stvn-core:E012-CAPACITY_OVERFLOW] on resilient body sibling float literal",
            synErrors.stream().anyMatch(h -> h.getDescription() != null
                && h.getDescription().contains("[stvn-core:E012-CAPACITY_OVERFLOW]")));

        var underscoreOffset = myFixture.getFile().getText().indexOf("0x1000_0000_0000_0000_0001");
        myFixture.getEditor().getCaretModel().moveToOffset(underscoreOffset + 4);
        var underscoreActions = myFixture.getAvailableIntentions().stream()
            .map(com.intellij.codeInsight.intention.IntentionAction::getText)
            .toList();
        assertTrue("Expected underscore removal quick-fix on 0x1000_0000_0000_0000_0001, got: " + underscoreActions,
            underscoreActions.stream().anyMatch(t ->
                t.contains("Remove prohibited underscores from numeric literal '0x10000000000000000001'")));
    }

    private void assertDiagnosticContract(String relativeFixturePath) throws Exception {
        var fixturePath = Paths.get(getTestDataPath(), relativeFixturePath.split("/"));
        var contractPath = resolveContractPath(fixturePath);
        assertTrue("Mirrored fixture must exist: " + fixturePath, Files.isRegularFile(fixturePath));
        assertNotNull("Mirrored contract must exist for: " + fixturePath, contractPath);
        assertTrue("Mirrored contract file must exist: " + contractPath, Files.isRegularFile(contractPath));

        var fileName = fixturePath.getFileName().toString();
        var expectations = parseErrorContract(contractPath, fileName);
        assertFalse("Contract expectations must not be empty for " + fileName, expectations.isEmpty());

        myFixture.configureByFile(relativeFixturePath);
        var offsets = StvnSourceOffsets.fromSource(myFixture.getFile().getText());
        var highlights = myFixture.doHighlighting();
        assertZeroRawCompilerJargon(highlights, fileName);

        for (var exp : expectations) {
            var utf16Span = offsets.codePointRangeToUtf16(exp.startOffset(), exp.endOffset());
            boolean expectsWarning = "#WARNING".equals(exp.severityTag());
            var matched = highlights.stream()
                .filter(h -> expectsWarning
                    ? (h.getSeverity() == HighlightSeverity.WARNING || h.getSeverity() == HighlightSeverity.WEAK_WARNING)
                    : h.getSeverity() == HighlightSeverity.ERROR)
                .filter(h -> h.getStartOffset() == utf16Span.startOffset() && h.getEndOffset() == utf16Span.endOffset())
                .filter(h -> h.getDescription() != null
                    && (h.getDescription().contains(exp.messageSubstring())
                        || h.getDescription().contains(exp.symbolicId())
                        || h.getDescription().contains(":" + exp.canonicalCode() + "-")))
                .findFirst();
            assertTrue("Missing coordinate-pinned highlight at UTF-16 [" + utf16Span.startOffset() + ", "
                + utf16Span.endOffset() + "] (USV [" + exp.startOffset() + ", " + exp.endOffset() + "]) for "
                + exp.canonicalCode() + "/" + exp.symbolicId() + " ('" + exp.messageSubstring() + "') in " + fileName
                + "; actual=" + highlights, matched.isPresent());
        }
    }

    public void testInvalidStage8InvertibleMapRadixCollisionAndFloatEquatable() throws Exception {
        assertDiagnosticContract("syntax/invalid/defs/inv_stage8_invertible_map_radix_collision_and_float_equatable.stvn_i");
    }

    public void testInvalidStage10TautologyWarningsEmptyMetadataAndUnknownFacetRecovery() throws Exception {
        assertDiagnosticContract("syntax/invalid/defs/inv_stage10_tautology_warnings_empty_metadata_and_unknown_facet_recovery.stvn_i");
    }

    public void testInvalidStage12CircularTypeBodySuspensionAndFaultIsolation() throws Exception {
        assertDiagnosticContract("syntax/invalid/defs/inv_stage12_circular_type_body_suspension_and_fault_isolation.stvn_i");
    }

    public void testInvalidReservedKeywordOnLhs() throws Exception {
        assertDiagnosticContract("syntax/invalid/defs/inv_reserved_keyword_on_lhs.stvn_i");
    }

    public void testStage12CircularTypesNotSuppressedWithAllInspectionsEnabled() throws Exception {
        myFixture.enableInspections(
            new org.stvnadore.plugin.validation.StvnLhsReservedTypeInspection(),
            new org.stvnadore.plugin.validation.StvnUnresolvedTypeInspection(),
            new org.stvnadore.plugin.validation.StvnDegradedSchemaInspection()
        );
        assertDiagnosticContract("syntax/invalid/defs/inv_stage12_circular_type_body_suspension_and_fault_isolation.stvn_i");
    }

    public void testInvalidGauntletV4Stage1MetaMultiErrorAndBody() throws Exception {
        assertDiagnosticContract("syntax/invalid/metadata/gauntlet_v4_stage1_meta_multi_error_and_body.core_test.stvn_i");
    }

    public void testInvalidEmptyMetaBlockWithBodyError() throws Exception {
        assertDiagnosticContract("syntax/invalid/metadata/empty_meta_block_with_body_error.core_test.stvn_i");
    }

    public void testInvalidEmptyDefsBlockInPayload() throws Exception {
        assertDiagnosticContract("syntax/invalid/metadata/empty_defs_block_in_payload.core_test.stvn_i");
    }

    public void testInvalidStage7SingleBranchUnionPoisoning() throws Exception {
        assertDiagnosticContract("syntax/invalid/metadata/single_branch_union_poisoning.core_test.stvn_i");
    }

    public void testInvalidDuplicateMetaAndBodyFaultIsolation() throws Exception {
        assertDiagnosticContract("syntax/invalid/metadata/duplicate_meta_and_body_fault_isolation.core_test.stvn_i");
    }

    public void testInvalidDuplicateMetaAndBodyFaultIsolationWithAllMetaInspectionsEnabled() throws Exception {
        myFixture.enableInspections(
            new org.stvnadore.plugin.validation.StvnMissingMetaInspection(),
            new org.stvnadore.plugin.validation.StvnMetadataFacetInspection(),
            new org.stvnadore.plugin.validation.StvnStemMismatchInspection(),
            new org.stvnadore.plugin.validation.StvnMetadataOrderInspection()
        );
        assertDiagnosticContract("syntax/invalid/metadata/duplicate_meta_and_body_fault_isolation.core_test.stvn_i");
    }

    public void testGauntletV10Stage1MetaOrderKeywordPinningSharedContractsPassAAndPassB() throws Exception {
        String[] stage1Fixtures = {
            "syntax/invalid/metadata/meta_order_domain_before_name_smoke.cryo_biobank.stvn_i",
            "syntax/invalid/metadata/meta_order_keyword_pinning_disjoint_w001.cryo_biobank.stvn",
            "syntax/invalid/metadata/meta_order_keyword_pinning_disjoint_w002_1stem.stvn"
        };
        for (String fixture : stage1Fixtures) {
            assertDiagnosticContract(fixture);
        }
        var metaInspections = new com.intellij.codeInspection.InspectionProfileEntry[]{
            new org.stvnadore.plugin.validation.StvnMissingMetaInspection(),
            new org.stvnadore.plugin.validation.StvnMetadataFacetInspection(),
            new org.stvnadore.plugin.validation.StvnStemMismatchInspection(),
            new org.stvnadore.plugin.validation.StvnMetadataOrderInspection()
        };
        myFixture.enableInspections(metaInspections);
        try {
            assertDiagnosticContract("syntax/invalid/metadata/gauntlet_v4_stage1_meta_multi_error_and_body.core_test.stvn_i");
            for (String fixture : stage1Fixtures) {
                assertDiagnosticContract(fixture);
            }
        } finally {
            myFixture.disableInspections(metaInspections);
        }
    }

    public void testGauntletV10Batch4SchemaFacetOrderKeywordPinningSharedContractsPassAAndPassB() throws Exception {
        String[] batch4Fixtures = {
            "metadata/invalid/order_violation/inv_order_005_non_poisoning_const_and_body_bounds.stvn",
            "metadata/invalid/order_violation/inv_order_bounds_before_definition.stvn",
            "metadata/invalid/order_violation/inv_order_bounds_subtier_inversion.stvn",
            "metadata/invalid/order_violation/inv_order_constraint_before_bounds.stvn",
            "metadata/invalid/order_violation/inv_order_trait_before_definition.stvn",
            "syntax/invalid/intervals/inverted_bounds_sibling_facet_and_non_adjacent_pinning.stvn_d",
            "syntax/invalid/metadata/schema_facet_order_keyword_pinning_valve_tag.stvn",
            "syntax/invalid/metadata/standalone_orphan_type_filter_order_keyword_pinning.stvn"
        };
        for (String fixture : batch4Fixtures) {
            assertDiagnosticContract(fixture);
        }
        var allStvnInspections = com.intellij.codeInspection.LocalInspectionEP.LOCAL_INSPECTION.getExtensionList().stream()
            .filter(ep -> "STVN".equals(ep.language))
            .map(ep -> (com.intellij.codeInspection.LocalInspectionTool) ep.instantiateTool())
            .toArray(com.intellij.codeInspection.LocalInspectionTool[]::new);
        assertEquals("Expected all 30 STVN local inspections registered in plugin.xml", 30, allStvnInspections.length);
        myFixture.enableInspections(allStvnInspections);
        try {
            for (String fixture : batch4Fixtures) {
                assertDiagnosticContract(fixture);
            }
        } finally {
            myFixture.disableInspections(allStvnInspections);
        }
    }

    public void testInvalidGroundedPoisonedSchemaBodySuspension() throws Exception {
        myFixture.enableInspections(
            new org.stvnadore.plugin.validation.StvnDiscreteIntervalInspection(),
            new org.stvnadore.plugin.validation.StvnMetadataFacetInspection()
        );
        assertDiagnosticContract("syntax/invalid/metadata/grounded_poisoned_schema_body_suspension.core_test.stvn_i");
    }

    public void testInvalidMetaOmittedDomainAndKindWithBodyErrorWithoutLocalInspections() throws Exception {
        assertDiagnosticContract("syntax/invalid/metadata/meta_omitted_domain_with_body_error.core_test.stvn_i");
        assertDiagnosticContract("syntax/invalid/metadata/meta_omitted_kind_with_body_error.core_test.stvn_i");
    }

    public void testInvalidMetaOmittedDomainAndKindWithBodyErrorWithAllLocalInspectionsEnabled() throws Exception {
        var allStvnInspections = com.intellij.codeInspection.LocalInspectionEP.LOCAL_INSPECTION.getExtensionList().stream()
            .filter(ep -> "STVN".equals(ep.language))
            .map(ep -> (com.intellij.codeInspection.LocalInspectionTool) ep.instantiateTool())
            .toArray(com.intellij.codeInspection.LocalInspectionTool[]::new);
        assertEquals("Expected all 30 STVN local inspections registered in plugin.xml", 30, allStvnInspections.length);
        myFixture.enableInspections(allStvnInspections);

        assertDiagnosticContract("syntax/invalid/metadata/meta_omitted_domain_with_body_error.core_test.stvn_i");
        var domainHighlights = myFixture.doHighlighting().stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.WARNING || h.getSeverity() == HighlightSeverity.ERROR)
            .toList();
        assertEquals("Expected strictly 2 highlights (W002 + E012) with zero duplicates: " + domainHighlights, 2, domainHighlights.size());

        assertDiagnosticContract("syntax/invalid/metadata/meta_omitted_kind_with_body_error.core_test.stvn_i");
        var kindHighlights = myFixture.doHighlighting().stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.WARNING || h.getSeverity() == HighlightSeverity.ERROR)
            .toList();
        assertEquals("Expected strictly 2 highlights (E031 + E012) with zero duplicates: " + kindHighlights, 2, kindHighlights.size());
    }

    private static final java.util.List<String> GAUNTLET_V7_BATCH2_CONTRACT_FIXTURES = java.util.List.of(
        "syntax/invalid/strings/malformed_fenced_string_tuple_slot_isolation.stvn",
        "syntax/invalid/strings/unfenced_block_string_prohibited.stvn",
        "syntax/invalid/lexical/fenced_string_prohibited_arrow_rejected.stvn",
        "syntax/invalid/metadata/incomplete_trait_facets_and_reserved_keyword_boundary.stvn",
        "syntax/invalid/composites/const_nominal_enum_branding_and_conflict_filter_fallback.stvn",
        "syntax/invalid/composites/enum_subset_monotonic_narrowing_violation.stvn",
        "syntax/invalid/composites/enum_subset_root_ordering_violation.stvn",
        "syntax/invalid/composites/enum_subset_complete_exclusion_violation.stvn",
        "syntax/invalid/composites/enum_subset_mutual_exclusivity_violation.stvn",
        "syntax/invalid/composites/enum_subset_payload_not_in_subset.stvn",
        "syntax/invalid/composites/inline_metadata_missing_temporal_scale.stvn",
        "syntax/invalid/facets/temporal_epoch_missing_unit.stvn",
        "syntax/invalid/facets/temporal_datetime_missing_mode.stvn",
        "syntax/invalid/facets/temporal_epoch_conflicting_scales.stvn",
        "syntax/invalid/facets/temporal_datetime_conflicting_modes.stvn",
        "syntax/invalid/intervals/discrete_bound_prohibited_datetime_max_incl.stvn",
        "metadata/invalid/mutual_exclusion/inv_mutex_reverse_tier_no_order_cascade.stvn",
        "metadata/invalid/mutual_exclusion/inv_mutex_time_epoch_scales.stvn",
        "metadata/invalid/mutual_exclusion/inv_mutex_datetime_modes.stvn",
        "metadata/invalid/mutual_exclusion/inv_mutex_float_minincl_minexcl.stvn",
        "metadata/invalid/mutual_exclusion/inv_mutex_float_maxincl_maxexcl.stvn",
        "metadata/invalid/mutual_exclusion/inv_mutex_enum_filter_incl_excl.stvn"
    );

    public void testGauntletV7Batch2ContractsWithoutLocalInspections() throws Exception {
        for (String relativePath : GAUNTLET_V7_BATCH2_CONTRACT_FIXTURES) {
            assertDiagnosticContract(relativePath);
        }
    }

    public void testGauntletV7Batch2ContractsWithAll26LocalInspectionsEnabled() throws Exception {
        var allStvnInspections = com.intellij.codeInspection.LocalInspectionEP.LOCAL_INSPECTION.getExtensionList().stream()
            .filter(ep -> "STVN".equals(ep.language))
            .map(ep -> (com.intellij.codeInspection.LocalInspectionTool) ep.instantiateTool())
            .toArray(com.intellij.codeInspection.LocalInspectionTool[]::new);
        assertEquals("Expected all 30 STVN local inspections registered in plugin.xml", 30, allStvnInspections.length);
        myFixture.enableInspections(allStvnInspections);

        for (String relativePath : GAUNTLET_V7_BATCH2_CONTRACT_FIXTURES) {
            assertDiagnosticContract(relativePath);
        }
    }

    public void testValidMetadataWarningContractsZeroAndAllInspections() throws Exception {
        var warningsDir = Paths.get(getTestDataPath(), "syntax", "valid", "metadata_warnings");
        assertTrue("Metadata warnings directory must exist: " + warningsDir, Files.isDirectory(warningsDir));

        java.util.List<Path> fixtureFiles;
        try (var stream = Files.walk(warningsDir)) {
            fixtureFiles = stream
                .filter(Files::isRegularFile)
                .filter(p -> {
                    var name = p.getFileName().toString();
                    return (name.endsWith(".stvn") || name.endsWith(".stvn_i"))
                        && !name.endsWith(".contract.stvn_i")
                        && !name.contains(".stvn_ir.");
                })
                .sorted()
                .toList();
        }
        assertEquals("Expected all 7 metadata warning fixtures in syntax/valid/metadata_warnings", 7, fixtureFiles.size());

        int totalContractRows = 0;

        // Pass A: 0 local inspections enabled — StvnExternalAnnotator surfaces [stvn-core:...] warnings
        for (var fixturePath : fixtureFiles) {
            var fileName = fixturePath.getFileName().toString();
            var contractPath = resolveContractPath(fixturePath);
            assertNotNull("Missing .contract.stvn_i sidecar for " + fileName, contractPath);
            var expectations = parseErrorContract(contractPath, fileName);
            totalContractRows += expectations.size();

            var relativePath = Paths.get(getTestDataPath()).relativize(fixturePath).toString().replace('\\', '/');
            myFixture.configureByFile(relativePath);
            var offsets = StvnSourceOffsets.fromSource(myFixture.getFile().getText());
            var highlights = myFixture.doHighlighting();
            assertZeroRawCompilerJargon(highlights, fileName);

            var errors = highlights.stream().filter(h -> h.getSeverity().equals(HighlightSeverity.ERROR)).toList();
            assertTrue("Expected 0 ERROR highlights in Pass A for " + fileName + ", got: " + errors, errors.isEmpty());

            var warnings = highlights.stream()
                .filter(h -> h.getSeverity().equals(HighlightSeverity.WARNING)
                    || h.getSeverity().equals(HighlightSeverity.WEAK_WARNING))
                .toList();
            assertEquals("Expected exact warning count in Pass A (0 inspections) for " + fileName + ": " + warnings,
                expectations.size(), warnings.size());

            for (var exp : expectations) {
                var utf16Span = offsets.codePointRangeToUtf16(exp.startOffset(), exp.endOffset());
                String expectedTag = "[stvn-core:" + exp.canonicalCode() + "-" + exp.symbolicId() + "]";
                boolean matched = warnings.stream().anyMatch(h ->
                    h.getStartOffset() == utf16Span.startOffset()
                        && h.getEndOffset() == utf16Span.endOffset()
                        && h.getDescription() != null
                        && h.getDescription().contains(expectedTag)
                        && h.getDescription().contains(exp.messageSubstring())
                );
                assertTrue("Pass A missing exact warning [" + expectedTag + "] at UTF-16 [" + utf16Span.startOffset()
                    + ", " + utf16Span.endOffset() + ") in " + fileName + ". Actual warnings: " + warnings, matched);
            }
        }
        assertEquals("Expected 61 total warning contract rows across the 7 sidecars", 61, totalContractRows);

        // Pass B: All 26 STVN local inspections enabled — governed inspections surface [stvn-plugin:...] with 0 duplicates
        var allStvnInspections = com.intellij.codeInspection.LocalInspectionEP.LOCAL_INSPECTION.getExtensionList().stream()
            .filter(ep -> "STVN".equals(ep.language))
            .map(ep -> (com.intellij.codeInspection.LocalInspectionTool) ep.instantiateTool())
            .toArray(com.intellij.codeInspection.LocalInspectionTool[]::new);
        assertEquals("Expected all 30 STVN local inspections registered in plugin.xml", 30, allStvnInspections.length);
        myFixture.enableInspections(allStvnInspections);
        try {
            var tagPattern = Pattern.compile("\\[(stvn-core|stvn-plugin):([A-Z0-9_-]+)\\]");
            for (var fixturePath : fixtureFiles) {
                var fileName = fixturePath.getFileName().toString();
                var contractPath = resolveContractPath(fixturePath);
                assertNotNull(contractPath);
                var expectations = parseErrorContract(contractPath, fileName);

                var relativePath = Paths.get(getTestDataPath()).relativize(fixturePath).toString().replace('\\', '/');
                myFixture.configureByFile(relativePath);
                var offsets = StvnSourceOffsets.fromSource(myFixture.getFile().getText());
                var highlights = myFixture.doHighlighting();
                assertZeroRawCompilerJargon(highlights, fileName);

                var errors = highlights.stream().filter(h -> h.getSeverity().equals(HighlightSeverity.ERROR)).toList();
                assertTrue("Expected 0 ERROR highlights in Pass B for " + fileName + ", got: " + errors, errors.isEmpty());

                // Verify zero [stvn-core:...] leaks and zero duplicate (start, end, code) across all 26 inspections
                var seenKeys = new java.util.HashSet<String>();
                for (var h : highlights) {
                    var desc = h.getDescription();
                    if (desc == null) continue;
                    assertFalse("Governed warning in Pass B leaked [stvn-core:] in " + fileName + ": " + desc,
                        desc.contains("[stvn-core:"));
                    var m = tagPattern.matcher(desc);
                    if (m.find()) {
                        String key = h.getStartOffset() + ":" + h.getEndOffset() + ":" + m.group(2);
                        assertTrue("Duplicate diagnostic at " + key + " in " + fileName + ": " + desc, seenKeys.add(key));
                    }
                }

                var contractWarnings = highlights.stream()
                    .filter(h -> h.getSeverity().equals(HighlightSeverity.WARNING)
                        || h.getSeverity().equals(HighlightSeverity.WEAK_WARNING))
                    .filter(h -> h.getDescription() != null && !h.getDescription().contains("[stvn-plugin:PW"))
                    .toList();
                assertEquals("Expected exact W001/W002/W003 warning count in Pass B (26 inspections) for "
                    + fileName + ": " + contractWarnings, expectations.size(), contractWarnings.size());

                for (var exp : expectations) {
                    var utf16Span = offsets.codePointRangeToUtf16(exp.startOffset(), exp.endOffset());
                    String expectedTag = "[stvn-plugin:" + exp.canonicalCode() + "-" + exp.symbolicId() + "]";
                    boolean matched = contractWarnings.stream().anyMatch(h ->
                        h.getStartOffset() == utf16Span.startOffset()
                            && h.getEndOffset() == utf16Span.endOffset()
                            && h.getDescription() != null
                            && h.getDescription().contains(expectedTag)
                            && h.getDescription().contains(exp.messageSubstring())
                    );
                    assertTrue("Pass B missing exact warning [" + expectedTag + "] at UTF-16 ["
                        + utf16Span.startOffset() + ", " + utf16Span.endOffset() + ") in " + fileName
                        + ". Actual warnings: " + contractWarnings, matched);
                }
            }
        } finally {
            myFixture.disableInspections(allStvnInspections);
        }
    }

    public void testSimpleStringMultiEscapeFixturesZeroAndAll26LocalInspections() throws Exception {
        record FixtureExpectedCount(String relativePath, int expectedErrors) {}
        var targets = java.util.List.of(
            new FixtureExpectedCount("syntax/invalid/strings/simple_string_multi_escape_recovery.stvn", 8),
            new FixtureExpectedCount("syntax/invalid/strings/simple_string_escape_cascade_suppression.stvn", 10),
            new FixtureExpectedCount("syntax/invalid/strings/simple_string_escape_meta_and_facets.stvn", 9),
            new FixtureExpectedCount("syntax/invalid/strings/simple_string_escape_include_path.core_test.stvn_i", 2)
        );

        // Pass A: 0 local inspections enabled
        for (var target : targets) {
            var fixturePath = Paths.get(getTestDataPath(), target.relativePath());
            assertTrue("Mirrored Track A fixture must exist: " + fixturePath, Files.exists(fixturePath));
            var contractPath = resolveContractPath(fixturePath);
            assertNotNull("Contract sidecar must exist for " + target.relativePath(), contractPath);
            var expectations = parseErrorContract(contractPath, fixturePath.getFileName().toString());
            assertEquals("Contract row count mismatch for " + target.relativePath(),
                target.expectedErrors(), expectations.size());

            myFixture.configureByFile(target.relativePath());
            var offsets = StvnSourceOffsets.fromSource(myFixture.getFile().getText());
            var highlights = myFixture.doHighlighting();
            assertZeroRawCompilerJargon(highlights, target.relativePath());

            var errors = highlights.stream()
                .filter(h -> h.getSeverity().equals(HighlightSeverity.ERROR))
                .toList();
            assertEquals("Pass A (0 inspections) exact ERROR count mismatch in " + target.relativePath() + ": " + errors,
                target.expectedErrors(), errors.size());

            for (var exp : expectations) {
                var utf16Span = offsets.codePointRangeToUtf16(exp.startOffset(), exp.endOffset());
                boolean matched = errors.stream().anyMatch(h ->
                    h.getStartOffset() == utf16Span.startOffset()
                        && h.getEndOffset() == utf16Span.endOffset()
                        && h.getDescription() != null
                        && h.getDescription().contains(exp.messageSubstring())
                );
                assertTrue("Pass A missing exact ERROR [" + exp.canonicalCode() + " / " + exp.symbolicId()
                    + "] at UTF-16 [" + utf16Span.startOffset() + ", " + utf16Span.endOffset() + ") in "
                    + target.relativePath() + ". Actual errors: " + errors, matched);
            }
        }

        // Pass B: All 26 STVN local inspections enabled — verify zero secondary cascade leaks or duplicates
        var allStvnInspections = com.intellij.codeInspection.LocalInspectionEP.LOCAL_INSPECTION.getExtensionList().stream()
            .filter(ep -> "STVN".equals(ep.language))
            .map(ep -> (com.intellij.codeInspection.LocalInspectionTool) ep.instantiateTool())
            .toArray(com.intellij.codeInspection.LocalInspectionTool[]::new);
        assertEquals("Expected all 30 STVN local inspections registered in plugin.xml", 30, allStvnInspections.length);
        myFixture.enableInspections(allStvnInspections);
        try {
            var tagPattern = Pattern.compile("\\[(stvn-core|stvn-plugin):([A-Z0-9_-]+)\\]");
            for (var target : targets) {
                var fixturePath = Paths.get(getTestDataPath(), target.relativePath());
                var contractPath = resolveContractPath(fixturePath);
                assertNotNull(contractPath);
                var expectations = parseErrorContract(contractPath, fixturePath.getFileName().toString());

                myFixture.configureByFile(target.relativePath());
                var offsets = StvnSourceOffsets.fromSource(myFixture.getFile().getText());
                var highlights = myFixture.doHighlighting();
                assertZeroRawCompilerJargon(highlights, target.relativePath());

                var errors = highlights.stream()
                    .filter(h -> h.getSeverity().equals(HighlightSeverity.ERROR))
                    .toList();
                assertEquals("Pass B (26 inspections) exact ERROR count mismatch in " + target.relativePath() + ": " + errors,
                    target.expectedErrors(), errors.size());

                var seenKeys = new java.util.HashSet<String>();
                for (var h : highlights) {
                    var desc = h.getDescription();
                    if (desc == null) continue;
                    var m = tagPattern.matcher(desc);
                    if (m.find()) {
                        String key = h.getStartOffset() + ":" + h.getEndOffset() + ":" + m.group(2);
                        assertTrue("Duplicate diagnostic at " + key + " in " + target.relativePath() + ": " + desc,
                            seenKeys.add(key));
                    }
                }

                var specWarnings = highlights.stream()
                    .filter(h -> h.getSeverity().equals(HighlightSeverity.WARNING)
                        || h.getSeverity().equals(HighlightSeverity.WEAK_WARNING))
                    .filter(h -> h.getDescription() != null
                        && (h.getDescription().contains(":W001-")
                            || h.getDescription().contains(":W002-")
                            || h.getDescription().contains(":W003-")))
                    .toList();
                assertTrue("Pass B (26 inspections) must suppress all W001/W002/W003 spec warnings in "
                    + target.relativePath() + ", got: " + specWarnings, specWarnings.isEmpty());

                for (var exp : expectations) {
                    var utf16Span = offsets.codePointRangeToUtf16(exp.startOffset(), exp.endOffset());
                    boolean matched = errors.stream().anyMatch(h ->
                        h.getStartOffset() == utf16Span.startOffset()
                            && h.getEndOffset() == utf16Span.endOffset()
                            && h.getDescription() != null
                            && h.getDescription().contains(exp.messageSubstring())
                    );
                    assertTrue("Pass B missing exact ERROR [" + exp.canonicalCode() + " / " + exp.symbolicId()
                        + "] at UTF-16 [" + utf16Span.startOffset() + ", " + utf16Span.endOffset() + ") in "
                        + target.relativePath() + ". Actual errors: " + errors, matched);
                }
            }
        } finally {
            myFixture.disableInspections(allStvnInspections);
        }
    }

    public void testGauntletV12AstralOffsetsAndDuplicateMutexContractsPassAAndPassB() throws Exception {
        record FixtureExpectedCount(String relativePath, int expectedErrors) {}
        var targets = java.util.List.of(
            new FixtureExpectedCount("syntax/invalid/structure/astral_comment_section_order_and_bare_boolean.stvn", 3),
            new FixtureExpectedCount("syntax/invalid/strings/astral_scalar_pass1_pass2_pass3_and_intra_token_escapes.stvn", 8),
            new FixtureExpectedCount("syntax/invalid/facets/duplicate_same_keyword_across_mutex_groups.stvn", 11)
        );

        // Pass A: 0 local inspections enabled
        for (var target : targets) {
            assertDiagnosticContract(target.relativePath());
            var errors = myFixture.doHighlighting().stream()
                .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
                .toList();
            assertEquals("Pass A (0 inspections) exact ERROR count mismatch in " + target.relativePath() + ": " + errors,
                target.expectedErrors(), errors.size());
        }

        // Pass B: All 30 STVN local inspections enabled — verify zero secondary mutex stacking or duplicates
        var allStvnInspections = com.intellij.codeInspection.LocalInspectionEP.LOCAL_INSPECTION.getExtensionList().stream()
            .filter(ep -> "STVN".equals(ep.language))
            .map(ep -> (com.intellij.codeInspection.LocalInspectionTool) ep.instantiateTool())
            .toArray(com.intellij.codeInspection.LocalInspectionTool[]::new);
        assertEquals("Expected all 30 STVN local inspections registered in plugin.xml", 30, allStvnInspections.length);
        myFixture.enableInspections(allStvnInspections);
        try {
            var tagPattern = Pattern.compile("\\[(stvn-core|stvn-plugin):([A-Z0-9_-]+)\\]");
            for (var target : targets) {
                assertDiagnosticContract(target.relativePath());
                var highlights = myFixture.doHighlighting();
                var errors = highlights.stream()
                    .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
                    .toList();
                assertEquals("Pass B (30 inspections) exact ERROR count mismatch in " + target.relativePath() + ": " + errors,
                    target.expectedErrors(), errors.size());

                var seenKeys = new java.util.HashSet<String>();
                for (var h : highlights) {
                    var desc = h.getDescription();
                    if (desc == null) continue;
                    assertFalse("Zero ERR_MUTUALLY_EXCLUSIVE_FACETS stacking allowed on " + target.relativePath()
                        + ": " + desc, desc.contains("ERR_MUTUALLY_EXCLUSIVE_FACETS"));
                    var m = tagPattern.matcher(desc);
                    if (m.find()) {
                        String key = h.getStartOffset() + ":" + h.getEndOffset() + ":" + m.group(2);
                        assertTrue("Duplicate diagnostic at " + key + " in " + target.relativePath() + ": " + desc,
                            seenKeys.add(key));
                    }
                }
            }
        } finally {
            myFixture.disableInspections(allStvnInspections);
        }
    }
}




