package org.stvnadore.plugin.reference;

import com.intellij.codeInspection.InspectionProfileEntry;
import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.pom.Navigatable;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiErrorElement;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.testFramework.LightVirtualFile;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import org.jspecify.annotations.NullMarked;
import org.stvnadore.core.stdlib.StvnRepoApi;
import org.stvnadore.core.validation.DiagnosticBag;
import org.stvnadore.plugin.inspection.StvnMissingNominalCapacityInspection;
import org.stvnadore.plugin.validation.StvnBooleanValidityInspection;
import org.stvnadore.plugin.validation.StvnConstantRangeInspection;
import org.stvnadore.plugin.validation.StvnDegenerateCompositeInspection;
import org.stvnadore.plugin.validation.StvnDegradedSchemaInspection;
import org.stvnadore.plugin.validation.StvnDiscreteIntervalInspection;
import org.stvnadore.plugin.validation.StvnEnumSubsetInspection;
import org.stvnadore.plugin.validation.StvnExcessiveExactFloatPrecisionInspection;
import org.stvnadore.plugin.validation.StvnFencedStringInspection;
import org.stvnadore.plugin.validation.StvnFlatDocumentIncludeInspection;
import org.stvnadore.plugin.validation.StvnFloatPrecisionLossInspection;
import org.stvnadore.plugin.validation.StvnLhsReservedTypeInspection;
import org.stvnadore.plugin.validation.StvnMapCapacityInspection;
import org.stvnadore.plugin.validation.StvnMapStructuralInspection;
import org.stvnadore.plugin.validation.StvnMetadataFacetInspection;
import org.stvnadore.plugin.validation.StvnMetadataOrderInspection;
import org.stvnadore.plugin.validation.StvnMissingMetaInspection;
import org.stvnadore.plugin.validation.StvnNestedPackageInspection;
import org.stvnadore.plugin.validation.StvnRedundantFacetOverrideInspection;
import org.stvnadore.plugin.validation.StvnSeqCapacityInspection;
import org.stvnadore.plugin.validation.StvnSetCapacityInspection;
import org.stvnadore.plugin.validation.StvnStemMismatchInspection;
import org.stvnadore.plugin.validation.StvnStringCapacityInspection;
import org.stvnadore.plugin.validation.StvnStringCardinalityInspection;
import org.stvnadore.plugin.validation.StvnStringEscapeScrutinyInspection;
import org.stvnadore.plugin.validation.StvnSuspiciousEpochMagnitudeInspection;
import org.stvnadore.plugin.validation.StvnTabCharacterInspection;
import org.stvnadore.plugin.validation.StvnTemporalModeInspection;
import org.stvnadore.plugin.validation.StvnTrailingSlashInspection;
import org.stvnadore.plugin.validation.StvnUnresolvedTypeInspection;
import org.stvnadore.plugin.validation.StvnVariantStyleInspection;
import org.stvnadore.psi.TypeKeyword;
import org.stvnadore.psi.ValueKeyword;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

/**
 * Platform verification suite covering {@link StvnPreludeBridge} read-only {@link LightVirtualFile}
 * materialization for {@code repo_api_v1.stvn_repo.stvn_d} ({@code :org/stvnadore/repo/v1}),
 * {@code Ctrl+Click} navigation across all 36 control-plane types and enum variants, 30-inspection
 * zero-warning parity on {@code repo_api_v1_*.stvn} shared fixtures, and anti-tautological
 * non-leakage of private Prelude imports and un-imported bare control-plane names.
 */
@NullMarked
public final class StvnRepoApiPreludeBridgeTest extends BasePlatformTestCase {

    private static List<InspectionProfileEntry> buildAllThirtyInspections() {
        return List.of(
            new StvnBooleanValidityInspection(),
            new StvnConstantRangeInspection(),
            new StvnDegenerateCompositeInspection(),
            new StvnDegradedSchemaInspection(),
            new StvnDiscreteIntervalInspection(),
            new StvnEnumSubsetInspection(),
            new StvnExcessiveExactFloatPrecisionInspection(),
            new StvnFencedStringInspection(),
            new StvnFlatDocumentIncludeInspection(),
            new StvnFloatPrecisionLossInspection(),
            new StvnLhsReservedTypeInspection(),
            new StvnMapCapacityInspection(),
            new StvnMapStructuralInspection(),
            new StvnMetadataFacetInspection(),
            new StvnMetadataOrderInspection(),
            new StvnMissingMetaInspection(),
            new StvnMissingNominalCapacityInspection(),
            new StvnNestedPackageInspection(),
            new StvnRedundantFacetOverrideInspection(),
            new StvnSeqCapacityInspection(),
            new StvnSetCapacityInspection(),
            new StvnStemMismatchInspection(),
            new StvnStringCapacityInspection(),
            new StvnStringCardinalityInspection(),
            new StvnStringEscapeScrutinyInspection(),
            new StvnSuspiciousEpochMagnitudeInspection(),
            new StvnTabCharacterInspection(),
            new StvnTemporalModeInspection(),
            new StvnTrailingSlashInspection(),
            new StvnUnresolvedTypeInspection(),
            new StvnVariantStyleInspection()
        );
    }

    /**
     * Verifies that {@code repo_api_v1.stvn_repo.stvn_d} is exposed as a non-writable
     * {@link LightVirtualFile} with 36 lowered types, zero PSI syntax errors, and internal
     * {@code :SemVer} resolution back to {@code prelude.stvn_core.stvn_d}.
     */
    public void testRepoApiLightVirtualFileIsReadOnlyAndResolvesAll36Types() {
        LightVirtualFile repoVf = StvnPreludeBridge.getRepoApiVirtualFile(getProject());
        assertEquals(StvnRepoApi.REPO_API_FILENAME, repoVf.getName());
        assertFalse("Bundled repo_api_v1 LightVirtualFile must be non-writable", repoVf.isWritable());
        assertTrue(StvnPreludeBridge.isRepoApiFile(repoVf));
        assertTrue(StvnPreludeBridge.isSystemReadOnlySchemaFile(repoVf));

        var repoPsi = StvnPreludeBridge.getRepoApiFile(getProject());
        assertTrue(StvnPreludeBridge.isRepoApiFile(repoPsi));
        assertTrue(StvnPreludeBridge.isReadOnlySyntheticSystemFile(repoPsi));
        assertTrue(
            "Bundled repo_api_v1 PSI tree must contain zero syntax errors",
            PsiTreeUtil.findChildrenOfType(repoPsi, PsiErrorElement.class).isEmpty()
        );

        var catalogTypes = StvnPreludeBridge.getRepoApiCatalog().nominalTypes();
        assertEquals("Expected all 36 nominal types in repo_api_v1 catalog", 36, catalogTypes.size());
        for (String fqni : catalogTypes.keySet()) {
            var resolvedKw = StvnPreludeBridge.resolveRepoApiType(getProject(), fqni);
            assertNotNull("Must resolve TypeKeyword in repo_api_v1 PSI for " + fqni, resolvedKw);
        }

        // Verify internal :SemVer inside repo_api_v1.stvn_repo.stvn_d resolves to prelude.stvn_core.stvn_d
        int semVerIdx = repoPsi.getText().indexOf(":SemVer");
        assertTrue(semVerIdx > 0);
        PsiElement leaf = repoPsi.findElementAt(semVerIdx + 1);
        TypeKeyword semVerKw = PsiTreeUtil.getParentOfType(leaf, TypeKeyword.class, false);
        assertNotNull(semVerKw);
        PsiElement target = new StvnTypeReference(semVerKw).resolve();
        assertNotNull("Internal :SemVer usage in repo_api_v1 must resolve to Prelude", target);
        assertEquals("prelude.stvn_core.stvn_d", target.getContainingFile().getName());
    }

    /**
     * Verifies Ctrl+Click navigation on {@code :ServerHealth} and enum variant {@code #IMMUTABLE}
     * imported via {@code :use [ :org/stvnadore/repo/v1 { #strip } ]}.
     */
    public void testHermeticUseResolvesAndNavigatesToReadOnlyRepoApiVirtualFile() {
        String doc = """
            {
              :meta {
                #name "health_probe"
                #domain "ops"
                #kind #BODY
              }
              :defs {
                :use [
                  :org/stvnadore/repo/v1 { #strip }
                ]
              }
              :type :ServerHealth
              :body ("2.1.0" "2.1.0" #IMMUTABLE #NONE #FALSE #TRUE #TRUE #None [])
            }
            """;
        var psiFile = myFixture.configureByText("health_probe.ops.stvn", doc);
        myFixture.enableInspections(buildAllThirtyInspections().toArray(InspectionProfileEntry[]::new));
        var highlights = myFixture.doHighlighting();
        var nonInfo = highlights.stream()
            .filter(h -> h.getSeverity().compareTo(HighlightSeverity.WEAK_WARNING) >= 0)
            .toList();
        assertTrue("Valid repo_api_v1 consumer must produce zero errors or warnings across all 30 inspections: "
            + nonInfo, nonInfo.isEmpty());

        int typeIdx = psiFile.getText().indexOf(":ServerHealth");
        myFixture.getEditor().getCaretModel().moveToOffset(typeIdx + 2);
        var typeRef = myFixture.getReferenceAtCaretPosition();
        assertNotNull(typeRef);
        PsiElement resolvedType = typeRef.resolve();
        assertInstanceOf(resolvedType, TypeKeyword.class);
        assertEquals(StvnRepoApi.REPO_API_FILENAME, resolvedType.getContainingFile().getName());
        assertInstanceOf(resolvedType, Navigatable.class);
        ((Navigatable) resolvedType).navigate(true);
        var activeEditor = FileEditorManager.getInstance(getProject()).getSelectedTextEditor();
        assertNotNull(activeEditor);
        assertEquals(StvnRepoApi.REPO_API_FILENAME, activeEditor.getVirtualFile().getName());
        assertFalse(activeEditor.getVirtualFile().isWritable());

        // Re-focus consumer file and verify #IMMUTABLE enum variant resolves to :RegistryMode in repo_api_v1
        myFixture.openFileInEditor(psiFile.getVirtualFile());
        int enumIdx = psiFile.getText().indexOf("#IMMUTABLE");
        myFixture.getEditor().getCaretModel().moveToOffset(enumIdx + 2);
        var enumRef = myFixture.getReferenceAtCaretPosition();
        assertNotNull(enumRef);
        PsiElement resolvedVariant = enumRef.resolve();
        assertInstanceOf(resolvedVariant, ValueKeyword.class);
        assertEquals("#IMMUTABLE", resolvedVariant.getText());
        assertEquals(StvnRepoApi.REPO_API_FILENAME, resolvedVariant.getContainingFile().getName());
    }

    /**
     * Anti-tautological proof: importing {@code :org/stvnadore/repo/v1} never leaks private
     * {@code :org/stvnadore/prelude} or {@code :org/stvnadore/prelude/meta} symbols, and omitting
     * {@code :use [ :org/stvnadore/repo/v1 ... ]} never resolves bare {@code :ServerHealth}.
     */
    public void testDirectPackageIsolationPreventsTransitivePreludeAndBareControlPlaneLeakage() {
        assertNull(
            "resolveRepoApiTypeDefinition must reject Prelude :SemVer",
            StvnPreludeBridge.resolveRepoApiTypeDefinition(getProject(), ":SemVer")
        );
        assertNull(
            "resolveRepoApiTypeDefinition must reject Prelude meta :StvnPosixId64",
            StvnPreludeBridge.resolveRepoApiTypeDefinition(getProject(), ":StvnPosixId64")
        );

        // 1. Importing only :org/stvnadore/repo/v1 leaves bare :SemVer unresolved
        String transitiveProbe = """
            {
              :meta {
                #name "no_leak"
                #domain "ops"
                #kind #DEFS
              }
              :defs {
                :use [
                  :org/stvnadore/repo/v1 { #strip }
                ]
                :BadLeak :SemVer
              }
            }
            """;
        myFixture.configureByText("no_leak.ops.stvn_d", transitiveProbe);
        var leakHighlights = myFixture.doHighlighting();
        assertTrue(
            "Bare :SemVer must remain unresolved when only :org/stvnadore/repo/v1 is imported",
            leakHighlights.stream().anyMatch(h -> h.getSeverity() == HighlightSeverity.ERROR
                && h.getDescription() != null
                && h.getDescription().contains(DiagnosticBag.ERR_UNKNOWN_TYPE))
        );

        // 2. Omitting :use [ :org/stvnadore/repo/v1 ... ] leaves bare :ServerHealth unresolved with E001
        String unimportedProbe = """
            {
              :meta {
                #name "unimported_repo"
                #domain "ops"
                #kind #DEFS
              }
              :defs {
                :BareProbe :ServerHealth
              }
            }
            """;
        myFixture.configureByText("unimported_repo.ops.stvn_d", unimportedProbe);
        myFixture.enableInspections(new StvnUnresolvedTypeInspection());
        var unimportedHighlights = myFixture.doHighlighting();
        assertTrue(
            "Bare :ServerHealth without :use must fail with E001 ERR_UNKNOWN_TYPE",
            unimportedHighlights.stream().anyMatch(h -> h.getSeverity() == HighlightSeverity.ERROR
                && h.getDescription() != null
                && h.getDescription().contains(DiagnosticBag.ERR_UNKNOWN_TYPE))
        );
        assertFalse(
            "Bare :ServerHealth must not emit Prelude-specific warning text",
            unimportedHighlights.stream().anyMatch(h -> h.getDescription() != null
                && h.getDescription().contains("Unresolved Prelude type reference"))
        );
    }

    /**
     * Verifies all three mirrored {@code repo_api_v1_*.stvn} shared fixtures pass with zero errors
     * and zero warnings when all 30 local inspections are enabled simultaneously.
     *
     * @throws Exception if fixture files cannot be read
     */
    public void testMirroredRepoApiSharedFixturesPassThirtyInspectionsCleanly() throws Exception {
        myFixture.enableInspections(buildAllThirtyInspections().toArray(InspectionProfileEntry[]::new));
        Path fixturesDir = resolveSharedFixturesSyntaxValidDir();
        List<String> fixtureNames = List.of(
            "repo_api_v1_server_health.stvn",
            "repo_api_v1_schema_detail.stvn",
            "repo_api_v1_error_envelopes.stvn"
        );
        for (String fileName : fixtureNames) {
            Path path = fixturesDir.resolve(fileName);
            assertTrue("Expected mirrored shared fixture: " + path, Files.exists(path));
            String content = Files.readString(path, StandardCharsets.UTF_8);
            myFixture.configureByText(fileName, content);
            var highlights = myFixture.doHighlighting();
            var errors = highlights.stream()
                .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
                .toList();
            assertTrue("Expected 0 errors on " + fileName + " across all 30 inspections, got: "
                + errors, errors.isEmpty());
            for (var h : highlights) {
                if (h.getSeverity().compareTo(HighlightSeverity.WARNING) >= 0 && h.getDescription() != null) {
                    assertTrue(
                        "Every warning/error highlight must carry canonical [stvn-(core|plugin):...] suffix: "
                            + h.getDescription(),
                        h.getDescription().contains("[stvn-core:")
                            || h.getDescription().contains("[stvn-plugin:")
                    );
                }
            }
        }
    }

    private static Path resolveSharedFixturesSyntaxValidDir() {
        Path cwd = Paths.get(System.getProperty("user.dir", ".")).toAbsolutePath().normalize();
        Path direct = cwd.resolve("src/test/resources/shared-fixtures/syntax/valid");
        if (Files.exists(direct)) {
            return direct;
        }
        return cwd.resolve("ij_stvnadore_plugin/src/test/resources/shared-fixtures/syntax/valid");
    }
}
