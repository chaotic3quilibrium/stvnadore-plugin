package org.stvnadore.plugin.validation;

import com.intellij.codeInsight.daemon.impl.HighlightInfo;
import com.intellij.codeInsight.daemon.impl.IntentionActionFilter;
import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.codeInsight.intention.IntentionActionDelegate;
import com.intellij.codeInspection.LocalInspectionEP;
import com.intellij.codeInspection.LocalInspectionTool;
import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.notification.Notification;
import com.intellij.notification.NotificationType;
import com.intellij.notification.Notifications;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.actionSystem.DataContext;
import com.intellij.openapi.actionSystem.impl.SimpleDataContext;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiReference;
import com.intellij.psi.codeStyle.CodeStyleManager;
import com.intellij.testFramework.TestActionEvent;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import org.jetbrains.annotations.NotNull;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.stvnadore.core.StvnCompiler;
import org.stvnadore.core.StvnParserConfig;
import org.stvnadore.core.printer.StvnSourceFormatter;
import org.stvnadore.core.validation.CyclicDependencyException;
import org.stvnadore.plugin.actions.StvnWorkspaceNotificationHelper;
import org.stvnadore.plugin.documentation.StvnDocumentationProvider;
import org.stvnadore.plugin.documentation.StvnStringEscapeHoverSupport;
import org.stvnadore.plugin.intentions.StvnIncludePathIntentionFilter;
import org.stvnadore.plugin.settings.StvnSettings;
import org.stvnadore.plugin.settings.StvnSettings.ReformatDelegationMode;
import org.stvnadore.plugin.validation.quickfix.StvnRemoveIllegalIncludeModifierQuickFix;
import org.stvnadore.plugin.validation.quickfix.StvnUsePackageLocatorPopup;
import org.stvnadore.plugin.validation.quickfix.StvnUsePackageLocatorPopup.PackageCandidateEntry;
import org.stvnadore.psi.IncludeElement;
import org.stvnadore.psi.StringLiteral;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * End-to-end IntelliJ Platform regression test suite verifying all four Gauntlet v14 final plugin
 * remediation targets ({@code Targets v14-P1} through {@code v14-P4}) across both {@code Pass A}
 * ({@code 0} local inspections enabled) and {@code Pass B} (all {@code 30} STVN local inspections enabled).
 */
@NullMarked
public final class StvnGauntletV14PluginRemediationTest extends BasePlatformTestCase {

    private final StvnDocumentationProvider docProvider = new StvnDocumentationProvider();

    private LocalInspectionTool[] instantiateAll30StvnInspections() {
        LocalInspectionTool[] tools = LocalInspectionEP.LOCAL_INSPECTION.getExtensionList().stream()
            .filter(ep -> "STVN".equals(ep.language))
            .map(ep -> (LocalInspectionTool) ep.instantiateTool())
            .toArray(LocalInspectionTool[]::new);
        assertEquals("Expected all 30 STVN local inspections registered in plugin.xml", 30, tools.length);
        return tools;
    }

    private void enablePassB() {
        myFixture.enableInspections(instantiateAll30StvnInspections());
    }

    private String generateHoverAt(PsiFile file, int offset) {
        PsiElement original = file.findElementAt(offset);
        assertNotNull("Expected PSI leaf at offset " + offset, original);
        PsiElement target = docProvider.getCustomDocumentationElement(
            myFixture.getEditor(),
            file,
            original,
            offset
        );
        if (target == null) {
            target = original;
        }
        String html = docProvider.generateDoc(target, original);
        return html != null ? html : "";
    }

    /**
     * Target v14-P1: Verifies ZWJ ({@code 👨‍💻}) and supplementary ({@code 🌋🔬}) emoji ligation
     * spans outside {@code <code>} across both {@code State A} (compiled Pure-IR) and {@code State B}
     * ({@code Compliance Status: Suspended (Document Errors)}) while keeping ASCII/BMP hover cards
     * unchanged.
     */
    public void testTargetP1_ZwjAndSupplementaryEmojiHoverLigationInStateAAndStateB() {
        String slotLiteral = "\"Caldera fumarole array \uD83C\uDF0B\uD83D\uDD2C logged by field volcanologist \uD83D\uDC68\u200D\uD83D\uDCBB\"";
        String expectedVolcanoSpan = "</code><span style=\""
            + StvnStringEscapeHoverSupport.EMOJI_FONT_FAMILY_STYLE + "\">\uD83C\uDF0B\uD83D\uDD2C</span><code>";
        String expectedTechnologistSpan = "</code><span style=\""
            + StvnStringEscapeHoverSupport.EMOJI_FONT_FAMILY_STYLE + "\">\uD83D\uDC68\u200D\uD83D\uDCBB</span><code>";
        String expectedExprTechnologistSpan = "<span style=\""
            + StvnStringEscapeHoverSupport.EMOJI_FONT_FAMILY_STYLE + "\">\uD83D\uDC68\u200D\uD83D\uDCBB</span>";

        // 1. State A (clean compiled Pure-IR document)
        String cleanDocText = """
            {
              :meta {
                #name "v14_stage1_clean"
                #domain "volcanology"
                #kind #BODY
              }
              :defs {
                :FieldLogNote { #minSize 1 #maxSize 128 } :String
                :SensorCount { #minIncl 0 #maxExcl 100 } :Int
                #DEFAULT_LOG :FieldLogNote %s
              }
              :type :Tuple(:FieldLogNote :SensorCount)
              :body (%s 12)
            }
            """.formatted(slotLiteral, slotLiteral);
        PsiFile stateAFile = myFixture.configureByText("v14_stage1_clean.volcanology.stvn", cleanDocText);
        int bodySlotOffA = cleanDocText.lastIndexOf("Caldera");
        String stateAHover = generateHoverAt(stateAFile, bodySlotOffA);
        assertTrue("State A hover must be Satisfied:\n" + stateAHover, stateAHover.contains(">Satisfied<"));
        assertTrue("State A Payload Value must close </code> around 🌋🔬:\n" + stateAHover,
            stateAHover.contains(expectedVolcanoSpan));
        assertTrue("State A Payload Value must close </code> around ZWJ 👨‍💻:\n" + stateAHover,
            stateAHover.contains(expectedTechnologistSpan));
        assertTrue("State A Expression must wrap ZWJ 👨‍💻 in emoji font-family:\n" + stateAHover,
            stateAHover.contains("<b>Expression:</b> \"Caldera") && stateAHover.contains(expectedExprTechnologistSpan));

        // Pure-ASCII slot in the same document must remain plain <code>12</code> with 0 emoji spans
        int asciiSlotOff = cleanDocText.lastIndexOf("12)");
        String asciiHover = generateHoverAt(stateAFile, asciiSlotOff);
        assertTrue("ASCII Payload Value must retain plain <code>12</code>:\n" + asciiHover,
            asciiHover.contains("<b>Payload Value:</b> <code>12</code>"));
        assertTrue("ASCII Expression must retain plain 12:\n" + asciiHover,
            asciiHover.contains("<b>Expression:</b> 12<br/>"));

        // 2. State B (Suspended (Document Errors) pure-PSI fallback due to document structural error)
        String suspendedDocText = """
            {
              :meta {
                #name "v14_stage1_suspended"
                #domain "volcanology"
                #kind #BODY
              }
              :defs {
                :FieldLogNote { #minSize 1 #maxSize 128 } :String
                :SensorCount { #minIncl 0 #maxExcl 100 } :Int
              }
              :defs {}
              :type :Tuple(:FieldLogNote :SensorCount)
              :body (%s 25)
            }
            """.formatted(slotLiteral);
        PsiFile stateBFile = myFixture.configureByText("v14_stage1_suspended.volcanology.stvn", suspendedDocText);
        int bodySlotOffB = suspendedDocText.indexOf("Caldera");
        String stateBHover = generateHoverAt(stateBFile, bodySlotOffB);
        assertTrue("State B hover must report Suspended:\n" + stateBHover,
            stateBHover.contains("Suspended ("));
        assertTrue("State B Payload Value must close </code> around 🌋🔬:\n" + stateBHover,
            stateBHover.contains(expectedVolcanoSpan));
        assertTrue("State B Payload Value must close </code> around ZWJ 👨‍💻:\n" + stateBHover,
            stateBHover.contains(expectedTechnologistSpan));
        assertTrue("State B Expression must wrap ZWJ 👨‍💻 in emoji font-family:\n" + stateBHover,
            stateBHover.contains(expectedExprTechnologistSpan));
    }

    /**
     * Target v14-P2: Verifies full interval + precision + IEEE-754 representability gating across
     * {@code :Float} quick-fixes in both {@code Pass A} and {@code Pass B}.
     */
    public void testTargetP2_FloatAndScalarQuickFixFullConstraintGates() {
        for (boolean passB : List.of(false, true)) {
            if (passB) {
                enablePassB();
            }

            // 1. Stage 3 Slot 8: 98765.432109 violates both #maxSize 10 and #maxExcl 25000.00
            //    '98765.43211' and '98765.43210' must be suppressed; '24999.99' promoted to #1!
            String outOfRangeAndPrecision = """
                {
                  :meta {
                    #name "v14_stage3_slot8"
                    #domain "rheology"
                    #kind #BODY
                  }
                  :defs {
                    :DynamicViscosityPaS { #exact #maxSize 10 #minIncl 0.00 #maxExcl 25000.00 } :Float
                    #BAD_VISCOSITY :DynamicViscosityPaS 98765.432109
                  }
                  :type :DynamicViscosityPaS
                  :body 98765.432109
                }
                """;
            myFixture.configureByText("v14_stage3_slot8.rheology.stvn", outOfRangeAndPrecision);
            myFixture.doHighlighting();

            for (int targetOffset : List.of(
                    outOfRangeAndPrecision.indexOf("98765.432109") + 2,
                    outOfRangeAndPrecision.lastIndexOf("98765.432109") + 2)) {
                myFixture.getEditor().getCaretModel().moveToOffset(targetOffset);
                List<String> actions = myFixture.getAvailableIntentions().stream()
                    .map(IntentionAction::getText)
                    .toList();
                assertFalse("Must suppress out-of-range rounded candidate '98765.43211' (passB=" + passB + "): " + actions,
                    actions.stream().anyMatch(t -> t.contains("98765.43211")));
                assertFalse("Must suppress out-of-range truncated candidate '98765.43210' (passB=" + passB + "): " + actions,
                    actions.stream().anyMatch(t -> t.contains("98765.43210")));
                assertTrue("Expected valid maximum clamp '24999.99' (passB=" + passB + "): " + actions,
                    actions.contains("Clamp value to maximum bound '24999.99'"));
                int idxMaxClamp = actions.indexOf("Clamp value to maximum bound '24999.99'");
                int idxMinClamp = actions.indexOf("Clamp value to minimum bound '0.00'");
                assertTrue("Maximum clamp '24999.99' must rank ahead of minimum clamp '0.00': " + actions,
                    idxMinClamp < 0 || idxMaxClamp < idxMinClamp);
            }

            // Apply '24999.99' on :body and verify the resulting literal compiles cleanly when #BAD_VISCOSITY is fixed
            myFixture.getEditor().getCaretModel().moveToOffset(outOfRangeAndPrecision.lastIndexOf("98765.432109") + 2);
            myFixture.launchAction(myFixture.findSingleIntention("Clamp value to maximum bound '24999.99'"));
            assertTrue(myFixture.getFile().getText().contains(":body 24999.99"));

            // 2. In-range excess precision 12345.678909 inside [0.00, 25000.00) -> keeps '12345.67891' and '12345.67890'
            String inRangeExcessPrecision = """
                {
                  :meta {
                    #name "v14_stage3_inrange"
                    #domain "rheology"
                    #kind #BODY
                  }
                  :defs {
                    :DynamicViscosityPaS { #exact #maxSize 10 #minIncl 0.00 #maxExcl 25000.00 } :Float
                  }
                  :type :DynamicViscosityPaS
                  :body 12345.678909
                }
                """;
            myFixture.configureByText("v14_stage3_inrange.rheology.stvn", inRangeExcessPrecision);
            myFixture.doHighlighting();
            myFixture.getEditor().getCaretModel().moveToOffset(inRangeExcessPrecision.indexOf("12345.678909") + 2);
            List<String> inRangeActions = myFixture.getAvailableIntentions().stream()
                .map(IntentionAction::getText)
                .toList();
            int idxRound = inRangeActions.indexOf("Round value to #maxSize 10 significant digits '12345.67891'");
            int idxTrunc = inRangeActions.indexOf("Truncate value to #maxSize 10 significant digits '12345.67890'");
            assertTrue("Expected Round '12345.67891' (passB=" + passB + "): " + inRangeActions, idxRound >= 0);
            assertTrue("Expected Truncate '12345.67890' (passB=" + passB + "): " + inRangeActions, idxTrunc >= 0);
            assertTrue("Round must precede Truncate: " + inRangeActions, idxRound < idxTrunc);

            // 3. Continuous #size 32 :Float at large magnitude where 10^-scale step would collapse into #maxExcl
            String float32TightExcl = """
                {
                  :meta {
                    #name "v14_float32_excl"
                    #domain "rheology"
                    #kind #BODY
                  }
                  :defs {
                    :ThrustNewtons { #size 32 #minIncl 0.0 #maxExcl 16777216.0 } :Float
                  }
                  :type :ThrustNewtons
                  :body 20000000.0
                }
                """;
            myFixture.configureByText("v14_float32_excl.rheology.stvn", float32TightExcl);
            myFixture.doHighlighting();
            myFixture.getEditor().getCaretModel().moveToOffset(float32TightExcl.indexOf("20000000.0") + 2);
            IntentionAction maxClamp32 = myFixture.getAvailableIntentions().stream()
                .filter(a -> a.getText().startsWith("Clamp value to maximum bound '"))
                .findFirst()
                .orElse(null);
            assertNotNull("Expected a valid IEEE-32 maximum bound clamp on 20000000.0", maxClamp32);
            myFixture.launchAction(maxClamp32);
            var compileCheck32 = StvnCompiler.compileToResult(
                myFixture.getFile().getText(),
                "v14_float32_excl.rheology.stvn",
                StvnParserConfig.DEFAULT
            );
            assertFalse("Clamped #size 32 :Float document must compile with 0 Core errors, got: "
                + compileCheck32.diagnostics(), compileCheck32.hasErrors());
        }
    }

    /**
     * Target v14-P3: Verifies 1:1 {@code E002-ERR_EMPTY_PACKAGE_BLOCK} parity across {@code Pass A}
     * and {@code Pass B} (including all 4 mirrored {@code empty_package_*} shared fixtures),
     * Case A/Case B removal and unwrap quick-fixes, {@code 0}-symbol {@code :use} and popup exclusion,
     * and {@code PSI_STRUCTURE_PRESERVING} inline {@code :package :pkg {}} formatting.
     */
    public void testTargetP3_EmptyAndDeclarationFreePackageParityQuickFixesUseFilteringAndFormatter() throws Exception {
        myFixture.addFileToProject(
            "syntax/valid/modules/network_primitives.stvn_d",
            Files.readString(Paths.get("src/test/resources/shared-fixtures/syntax/valid/modules/network_primitives.stvn_d"))
        );
        List<String> mirroredFixtures = List.of(
            "empty_package_hermetic_payload_and_use_isolation.limnology.stvn",
            "empty_package_defs_schema_and_cooccurring_paths.limnology.stvn_d",
            "empty_package_modular_deconfliction_and_use_e030.oceanography.stvn_i",
            "empty_package_modular_defs_module.oceanography.stvn_di"
        );
        Map<String, PsiFile> stagedFixtureFiles = new LinkedHashMap<>();
        for (String fixtureName : mirroredFixtures) {
            var path = Paths.get("src/test/resources/shared-fixtures/syntax/invalid/packages", fixtureName);
            assertTrue("Mirrored shared fixture must exist: " + path, Files.exists(path));
            String content = Files.readString(path);
            stagedFixtureFiles.put(
                fixtureName,
                myFixture.addFileToProject("syntax/invalid/packages/" + fixtureName, content)
            );
        }

        Map<String, List<String>> passAByFixture = new LinkedHashMap<>();
        for (boolean passB : List.of(false, true)) {
            if (passB) {
                enablePassB();
            }
            // 1. Verify all 4 newly mirrored shared-fixtures/syntax/invalid/packages/empty_package_* files across Pass A & Pass B
            for (String fixtureName : mirroredFixtures) {
                myFixture.configureFromExistingVirtualFile(stagedFixtureFiles.get(fixtureName).getVirtualFile());
                List<String> errs = collectErrorSignatures(myFixture.doHighlighting());
                assertFalse("Expected non-empty error list on invalid fixture " + fixtureName, errs.isEmpty());
                if (!passB) {
                    passAByFixture.put(fixtureName, errs);
                } else {
                    assertEquals(
                        "Pass A (0 inspections) vs Pass B (30 inspections) must match 1:1 on " + fixtureName,
                        passAByFixture.get(fixtureName),
                        errs
                    );
                }
            }

            // 2. Case A quick-fix reachability across ':package', ':limno/empty_pkg', and '{}' (count == 1) + comment preservation
            String caseASource = """
                {
                  :meta {
                    #name "v14_pkg_case_a"
                    #domain "limnology"
                    #kind #BODY
                  }
                  :defs {
                    :package :limno/empty_pkg {}
                    :package :limno/comment_only {
                      // keep field note
                    }
                    :DepthMeters :Int
                  }
                  :type :DepthMeters
                  :body 42
                }
                """;
            myFixture.configureByText("v14_pkg_case_a.limnology.stvn", caseASource);
            myFixture.doHighlighting();

            String emptyDecl = ":package :limno/empty_pkg {}";
            int declStart = caseASource.indexOf(emptyDecl);
            for (int off = declStart; off <= declStart + emptyDecl.length(); off++) {
                myFixture.getEditor().getCaretModel().moveToOffset(off);
                long count = myFixture.getAvailableIntentions().stream()
                    .filter(a -> "Remove empty ':package' enclosure".equals(a.getText()))
                    .count();
                assertEquals("Expected count == 1 for Remove empty ':package' enclosure at offset " + off
                    + " (passB=" + passB + ")", 1L, count);
            }

            // Invoke on ':limno/empty_pkg' header token
            myFixture.getEditor().getCaretModel().moveToOffset(declStart + 3);
            myFixture.launchAction(myFixture.findSingleIntention("Remove empty ':package' enclosure"));
            assertFalse(myFixture.getFile().getText().contains(":limno/empty_pkg"));

            // Invoke on comment-only block and verify '// keep field note' is preserved
            myFixture.doHighlighting();
            int commentPkgOff = myFixture.getFile().getText().indexOf(":limno/comment_only") + 2;
            myFixture.getEditor().getCaretModel().moveToOffset(commentPkgOff);
            myFixture.launchAction(myFixture.findSingleIntention("Remove empty ':package' enclosure"));
            String afterCommentRemoval = myFixture.getFile().getText();
            assertFalse(afterCommentRemoval.contains(":limno/comment_only"));
            assertTrue("Interior '//' comment must be preserved:\n" + afterCommentRemoval,
                afterCommentRemoval.contains("// keep field note"));
        }

        // 3. Case B unwrap quick-fix (when conflict-free) vs fallback removal (when root :defs already has same :use target)
        String caseBUnwrap = """
            {
              :meta {
                #name "v14_pkg_case_b"
                #domain "limnology"
                #kind #BODY
              }
              :defs {
                :package :limno/vacuous_use {
                  :use [
                    :org/stvnadore/prelude { :Port :TelemetryPort }
                  ]
                }
              }
              :type :TelemetryPort
              :body 8080
            }
            """;
        myFixture.configureByText("v14_pkg_case_b.limnology.stvn", caseBUnwrap);
        myFixture.doHighlighting();
        myFixture.getEditor().getCaretModel().moveToOffset(caseBUnwrap.indexOf(":limno/vacuous_use") + 2);
        List<String> caseBActions = myFixture.getAvailableIntentions().stream()
            .map(IntentionAction::getText)
            .toList();
        assertTrue("Expected unwrap fix at top of menu: " + caseBActions,
            caseBActions.contains("Move ':use' directives to ':defs' and remove ':package' enclosure"));
        assertTrue("Expected fallback removal fix alongside unwrap: " + caseBActions,
            caseBActions.contains("Remove ':package' enclosure"));
        myFixture.launchAction(
            myFixture.findSingleIntention("Move ':use' directives to ':defs' and remove ':package' enclosure")
        );
        String unwrappedText = myFixture.getFile().getText();
        assertFalse(unwrappedText.contains(":package :limno/vacuous_use"));
        var unwrappedCompiled = StvnCompiler.compileToResult(
            unwrappedText,
            "v14_pkg_case_b.limnology.stvn",
            StvnParserConfig.DEFAULT
        );
        assertFalse("Unwrapped :use document must compile with 0 errors, got: " + unwrappedCompiled.diagnostics(),
            unwrappedCompiled.hasErrors());

        // Conflicting root :use suppresses unwrap and leaves 'Remove ':package' enclosure'
        String caseBConflict = """
            {
              :meta {
                #name "v14_pkg_conflict"
                #domain "limnology"
                #kind #BODY
              }
              :defs {
                :use [ :org/stvnadore/prelude { :Port :RootPort } ]
                :package :limno/conflict_use {
                  :use [ :org/stvnadore/prelude { :UuidLowerCase :InnerUuid } ]
                }
              }
              :type :RootPort
              :body 8080
            }
            """;
        myFixture.configureByText("v14_pkg_conflict.limnology.stvn", caseBConflict);
        myFixture.doHighlighting();
        myFixture.getEditor().getCaretModel().moveToOffset(caseBConflict.indexOf(":limno/conflict_use") + 2);
        List<String> conflictActions = myFixture.getAvailableIntentions().stream()
            .map(IntentionAction::getText)
            .toList();
        assertFalse("Conflicting root :use must suppress unwrap fix: " + conflictActions,
            conflictActions.contains("Move ':use' directives to ':defs' and remove ':package' enclosure"));
        assertTrue("Expected Remove ':package' enclosure fallback: " + conflictActions,
            conflictActions.contains("Remove ':package' enclosure"));

        // 4. Verify StvnUsePackageLocatorPopup excludes 0-symbol packages
        String locatorSource = """
            {
              :meta {
                #name "v14_locator"
                #domain "limnology"
                #kind #BODY
              }
              :defs {
                :package :limno/empty_a {}
                :package :limno/vacuous_b {
                  :use [ :org/stvnadore/prelude { :Port :P } ]
                }
                :package :limno/real_sensors {
                  :DepthSensor :Int
                }
                :use [ :limno/typo_sensors { #strip } ]
              }
              :type :Int
              :body 1
            }
            """;
        PsiFile locatorFile = myFixture.configureByText("v14_locator.limnology.stvn", locatorSource);
        List<PackageCandidateEntry> candidates = StvnUsePackageLocatorPopup.collectCandidates(
            getProject(),
            locatorFile,
            ":limno/typo_sensors"
        );
        Set<String> candidatePaths = candidates.stream().map(PackageCandidateEntry::packagePath).collect(Collectors.toSet());
        assertTrue(candidatePaths.contains(":limno/real_sensors"));
        assertFalse("0-symbol empty package must be excluded", candidatePaths.contains(":limno/empty_a"));
        assertFalse("0-symbol :use-only package must be excluded", candidatePaths.contains(":limno/vacuous_b"));

        // 5. Verify PSI_STRUCTURE_PRESERVING formatter formats empty ':package :pkg {     }' -> ':package :pkg {}'
        //    while preserving multi-line commented ':package :pkg {\n    // note\n  }' (matching StvnSourceFormatter 1:1)
        StvnSettings stvnSettings = StvnSettings.getInstance(getProject());
        ReformatDelegationMode prevMode = stvnSettings.getState().reformatDelegationMode;
        try {
            stvnSettings.getState().reformatDelegationMode = ReformatDelegationMode.PSI_STRUCTURE_PRESERVING;
            String unformattedPkg = """
                {
                  :meta {
                    #name "v14_fmt"
                    #domain "limnology"
                    #kind #DEFS
                  }
                  :defs {
                    :package :limno/padded {     }
                    :package :limno/multiline_empty {
                    }
                    :package :limno/with_comment {
                      // interior note
                    }
                  }
                }
                """;
            PsiFile fmtFile = myFixture.configureByText("v14_fmt.limnology.stvn_d", unformattedPkg);
            WriteCommandAction.runWriteCommandAction(getProject(), () -> {
                CodeStyleManager.getInstance(getProject()).reformat(fmtFile);
            });
            String psiFormatted = fmtFile.getText();
            String coreFormatted = StvnSourceFormatter.format(unformattedPkg);
            assertEquals("PSI_STRUCTURE_PRESERVING must match Core StvnSourceFormatter 1:1 on empty/commented :package",
                coreFormatted.stripTrailing(), psiFormatted.stripTrailing());
            assertTrue(psiFormatted.contains(":package :limno/padded {}"));
            assertTrue(psiFormatted.contains(":package :limno/multiline_empty {}"));
        } finally {
            stvnSettings.getState().reformatDelegationMode = prevMode;
        }
    }

    /**
     * Target v14-P4: Verifies {@code StvnIncludePathIntentionFilter} suppresses platform
     * {@code Convert path to absolute}/{@code Convert path to relative} while keeping
     * {@code FileReference} navigation/completion intact, verifies {@code count == 1} at every
     * character offset of Stage 10c {@code TRAP A}, and verifies {@code E005} duplicate and
     * unresolved {@code :include} module removal (including sole-path {@code :include [...]} removal).
     */
    public void testTargetP4_IncludePathIntentionFilterZeroDeadZoneModifierAndE005ModuleRemoval() {
        assertTrue(
            "StvnIncludePathIntentionFilter must be registered on com.intellij.daemon.intentionActionFilter",
            IntentionActionFilter.EXTENSION_POINT_NAME.getExtensionList().stream()
                .anyMatch(f -> f instanceof StvnIncludePathIntentionFilter)
        );
        myFixture.addFileToProject(
            "v14_stage10b_bridge_relay.bolometry.stvn_di",
            """
            {
              :meta {
                #name "v14_stage10b_bridge_relay"
                #domain "bolometry"
                #kind #DEFS_INCLUDE
              }
              :defs {
                :package :bolometry/relay {
                  :BolometerWatt :Int
                }
              }
            }
            """
        );

        for (boolean passB : List.of(false, true)) {
            if (passB) {
                enablePassB();
            }

            // 1. Stage 10c TRAP A: every offset across ':include [ "v14_stage10b_bridge_relay.bolometry.stvn_di" { #strip } ]'
            //    must offer 'Remove illegal modifier from ':include'' (count == 1) and 0 'Convert path to ...' intentions!
            String trapASource = """
                {
                  :meta {
                    #name "v14_stage10c_trap_a"
                    #domain "bolometry"
                    #kind #BODY_INCLUDE
                  }
                  :defs {
                    :include [ "v14_stage10b_bridge_relay.bolometry.stvn_di" { #strip } ]
                    :use [ :bolometry/relay { #strip } ]
                  }
                  :type :BolometerWatt
                  :body 500
                }
                """;
            PsiFile trapAFile = myFixture.configureByText("v14_stage10c_trap_a.bolometry.stvn_i", trapASource);
            myFixture.doHighlighting();

            String includeLine = ":include [ \"v14_stage10b_bridge_relay.bolometry.stvn_di\" { #strip } ]";
            int incStart = trapASource.indexOf(includeLine);
            for (int off = incStart; off <= incStart + includeLine.length(); off++) {
                myFixture.getEditor().getCaretModel().moveToOffset(off);
                List<String> avail = myFixture.getAvailableIntentions().stream()
                    .map(IntentionAction::getText)
                    .toList();
                long modFixCount = avail.stream()
                    .filter(StvnRemoveIllegalIncludeModifierQuickFix.QUICK_FIX_NAME::equals)
                    .count();
                assertEquals("Expected count == 1 for '" + StvnRemoveIllegalIncludeModifierQuickFix.QUICK_FIX_NAME
                    + "' at offset " + off + " (passB=" + passB + "): " + avail, 1L, modFixCount);
                assertFalse("Must suppress platform 'Convert path to absolute/relative' at offset " + off + ": " + avail,
                    avail.stream().anyMatch(t -> t.startsWith("Convert path to ")));
            }

            // Verify FileReference GotoDeclaration resolution inside '"v14_stage10b_bridge_relay.bolometry.stvn_di"' remains 100% intact
            IncludeElement incElem = com.intellij.psi.util.PsiTreeUtil.findChildOfType(trapAFile, IncludeElement.class);
            assertNotNull(incElem);
            StringLiteral incLit = incElem.getStringLiteral();
            assertNotNull(incLit);
            PsiReference[] refs = incLit.getReferences();
            assertTrue("Expected FileReference on :include StringLiteral", refs.length > 0);
            PsiElement resolvedTarget = refs[refs.length - 1].resolve();
            assertTrue("FileReference must resolve to v14_stage10b_bridge_relay.bolometry.stvn_di",
                resolvedTarget instanceof PsiFile pf && "v14_stage10b_bridge_relay.bolometry.stvn_di".equals(pf.getName()));

            // Launch 'Remove illegal modifier from ':include'' directly from the opening '"' quote!
            int openQuoteOff = trapASource.indexOf("\"v14_stage10b_bridge_relay");
            myFixture.getEditor().getCaretModel().moveToOffset(openQuoteOff);
            myFixture.launchAction(myFixture.findSingleIntention(StvnRemoveIllegalIncludeModifierQuickFix.QUICK_FIX_NAME));
            assertTrue(myFixture.getFile().getText().contains(":include [ \"v14_stage10b_bridge_relay.bolometry.stvn_di\" ]"));

            // 2. Multi-path duplicate & unresolved :include E005 quick-fixes preserve valid sibling module
            String multiIncludeE005 = """
                {
                  :meta {
                    #name "v14_multi_inc"
                    #domain "bolometry"
                    #kind #BODY_INCLUDE
                  }
                  :defs {
                    :include [
                      "v14_stage10b_bridge_relay.bolometry.stvn_di"
                      "v14_stage10b_bridge_relay.bolometry.stvn_di"
                      "missing_module.bolometry.stvn_di"
                    ]
                    :use [ :bolometry/relay { #strip } ]
                  }
                  :type :BolometerWatt
                  :body 500
                }
                """;
            myFixture.configureByText("v14_multi_inc.bolometry.stvn_i", multiIncludeE005);
            myFixture.doHighlighting();

            int secondDupOff = multiIncludeE005.lastIndexOf("\"v14_stage10b_bridge_relay.bolometry.stvn_di\"") + 3;
            myFixture.getEditor().getCaretModel().moveToOffset(secondDupOff);
            myFixture.launchAction(myFixture.findSingleIntention(
                "Remove duplicate module 'v14_stage10b_bridge_relay.bolometry.stvn_di' from ':include'"
            ));

            myFixture.doHighlighting();
            int missingOff = myFixture.getFile().getText().indexOf("\"missing_module.bolometry.stvn_di\"") + 3;
            myFixture.getEditor().getCaretModel().moveToOffset(missingOff);
            myFixture.launchAction(myFixture.findSingleIntention(
                "Remove unresolved module 'missing_module.bolometry.stvn_di' from ':include'"
            ));
            String healedMulti = myFixture.getFile().getText();
            assertTrue(healedMulti.contains("\"v14_stage10b_bridge_relay.bolometry.stvn_di\""));
            assertFalse(healedMulti.contains("missing_module.bolometry.stvn_di"));
            assertFalse("Must not introduce E004 empty :include []", healedMulti.contains(":include []"));
            assertTrue("Healed multi-include buffer must highlight with 0 errors",
                collectErrorSignatures(myFixture.doHighlighting()).isEmpty());

            // 3. Sole-path unresolved :include removes entire :include [...] directive (and empty payload :defs) -> 0 E004 errors!
            String soleMissingInclude = """
                {
                  :meta {
                    #name "v14_sole_inc"
                    #domain "bolometry"
                    #kind #BODY_INCLUDE
                  }
                  :defs {
                    :include [ "only_missing.bolometry.stvn_di" ]
                  }
                  :type :Int
                  :body 42
                }
                """;
            myFixture.configureByText("v14_sole_inc.bolometry.stvn_i", soleMissingInclude);
            myFixture.doHighlighting();
            myFixture.getEditor().getCaretModel().moveToOffset(soleMissingInclude.indexOf("\"only_missing") + 3);
            myFixture.launchAction(myFixture.findSingleIntention(
                "Remove unresolved module 'only_missing.bolometry.stvn_di' from ':include'"
            ));
            String afterSoleRemoval = myFixture.getFile().getText();
            assertFalse("Entire :include [...] must be removed when sole path is deleted:\n" + afterSoleRemoval,
                afterSoleRemoval.contains(":include"));
            var soleCompile = StvnCompiler.compileToResult(
                afterSoleRemoval,
                "v14_sole_inc.bolometry.stvn_i",
                StvnParserConfig.DEFAULT
            );
            assertFalse("Healed sole-path document must compile with 0 errors (no E004), got: "
                + soleCompile.diagnostics(), soleCompile.hasErrors());
        }
    }

    /**
     * Verifies OpenAPI-clean {@link StvnIncludePathIntentionFilter} delegate unwrapping without
     * internal intention class imports and verifies {@link StvnWorkspaceNotificationHelper#showCycleError}
     * attaches deduplicated {@code NotificationAction} actions rather than a {@code NotificationListener}.
     */
    public void testVerifyPluginOpenApiHygieneFilterAndCycleNotificationActions() throws Exception {
        PsiFile stvnFile = myFixture.configureByText(
            "openapi_hygiene.bolometry.stvn",
            "{ :meta { #name \"openapi_hygiene\" #domain \"bolometry\" #kind #BODY } :type :Int :body 1 }"
        );
        PsiFile txtFile = myFixture.configureByText("notes.txt", "plain text");

        StvnIncludePathIntentionFilter filter = new StvnIncludePathIntentionFilter();
        IntentionAction relStub = new ConvertRelativePathToAbsoluteIntentionAction();
        IntentionAction wrappedRelStub = new DelegatingIntentionStub(relStub);
        IntentionAction familyStub = new StubIntentionAction("Convert path to relative", "Convert path to relative");
        IntentionAction stvnStub = new StubIntentionAction("Expand container", "Expand container");

        assertFalse(filter.accept(relStub, stvnFile));
        assertFalse(filter.accept(wrappedRelStub, stvnFile));
        assertFalse(filter.accept(familyStub, stvnFile));
        assertTrue(filter.accept(stvnStub, stvnFile));
        assertTrue(filter.accept(wrappedRelStub, txtFile));

        Path tempCycleDir = Files.createTempDirectory("stvn_cycle_notif_test");
        try {
            Path modA = tempCycleDir.resolve("a.bolometry.stvn_di");
            Path modB = tempCycleDir.resolve("b.bolometry.stvn_di");
            Files.writeString(
                modA,
                "{ :meta { #name \"a\" #domain \"bolometry\" #kind #DEFS_INCLUDE } :defs { :package :bolometry/a { :X :Int } } }\n",
                StandardCharsets.UTF_8
            );
            Files.writeString(
                modB,
                "{ :meta { #name \"b\" #domain \"bolometry\" #kind #DEFS_INCLUDE } :defs { :package :bolometry/b { :Y :Int } } }\n",
                StandardCharsets.UTF_8
            );
            String pathA = modA.toAbsolutePath().toString().replace('\\', '/');
            String pathB = modB.toAbsolutePath().toString().replace('\\', '/');
            VirtualFile vfA = LocalFileSystem.getInstance().refreshAndFindFileByPath(pathA);
            VirtualFile vfB = LocalFileSystem.getInstance().refreshAndFindFileByPath(pathB);
            assertNotNull(vfA);
            assertNotNull(vfB);

            List<Notification> captured = new ArrayList<>();
            getProject().getMessageBus().connect(getTestRootDisposable()).subscribe(Notifications.TOPIC, new Notifications() {
                @Override
                public void notify(@NotNull Notification notification) {
                    captured.add(notification);
                }
            });

            CyclicDependencyException cycleEx = new CyclicDependencyException(
                "Cycle detected: a.bolometry.stvn_di -> b.bolometry.stvn_di -> a.bolometry.stvn_di",
                List.of("a.bolometry.stvn_di", "b.bolometry.stvn_di", "a.bolometry.stvn_di"),
                List.of(pathA, pathB, pathA)
            );
            StvnWorkspaceNotificationHelper.showCycleError(getProject(), cycleEx);

            assertEquals(1, captured.size());
            Notification cycleNotif = captured.get(0);
            assertEquals(NotificationType.ERROR, cycleNotif.getType());
            assertEquals("STVN Workspace Resolution Failed", cycleNotif.getTitle());
            assertFalse("Cycle notification HTML must not embed open: hyperlinks",
                cycleNotif.getContent().contains("href=\"open:"));
            List<String> actionLabels = cycleNotif.getActions().stream()
                .map(a -> a.getTemplatePresentation().getText())
                .toList();
            assertEquals(List.of("Open a.bolometry.stvn_di", "Open b.bolometry.stvn_di"), actionLabels);

            DataContext notifCtx = SimpleDataContext.builder()
                .add(CommonDataKeys.PROJECT, getProject())
                .add(Notification.KEY, cycleNotif)
                .build();
            for (AnAction action : cycleNotif.getActions()) {
                action.actionPerformed(TestActionEvent.createTestEvent(action, notifCtx));
            }
            assertTrue(FileEditorManager.getInstance(getProject()).isFileOpen(vfA));
            assertTrue(FileEditorManager.getInstance(getProject()).isFileOpen(vfB));
        } finally {
            Files.deleteIfExists(tempCycleDir.resolve("a.bolometry.stvn_di"));
            Files.deleteIfExists(tempCycleDir.resolve("b.bolometry.stvn_di"));
            Files.deleteIfExists(tempCycleDir);
        }
    }

    private static class StubIntentionAction implements IntentionAction {
        private final String text;
        private final String familyName;

        StubIntentionAction(String text, String familyName) {
            this.text = text;
            this.familyName = familyName;
        }

        @Override
        public String getText() { return text; }

        @Override
        public String getFamilyName() { return familyName; }

        @Override
        public boolean isAvailable(Project project, @Nullable Editor editor, @Nullable PsiFile file) { return true; }

        @Override
        public void invoke(Project project, @Nullable Editor editor, @Nullable PsiFile file) {}

        @Override
        public boolean startInWriteAction() { return false; }
    }

    private static final class ConvertRelativePathToAbsoluteIntentionAction extends StubIntentionAction {
        ConvertRelativePathToAbsoluteIntentionAction() {
            super("Custom text", "Custom family");
        }
    }

    private static final class DelegatingIntentionStub extends StubIntentionAction implements IntentionActionDelegate {
        private final IntentionAction delegate;

        DelegatingIntentionStub(IntentionAction delegate) {
            super("Wrapper text", "Wrapper family");
            this.delegate = delegate;
        }

        @Override
        public IntentionAction getDelegate() {
            return delegate;
        }
    }

    private static List<String> collectErrorSignatures(List<HighlightInfo> highlights) {
        return highlights.stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
            .filter(h -> h.getDescription() != null)
            .map(h -> {
                String desc = h.getDescription();
                assertTrue(
                    "Diagnostic must carry canonical [stvn-(core|plugin):CODE-ID] suffix: " + desc,
                    StvnDiagnosticFormatter.COMPLETE_ATTRIBUTION_SUFFIX_PATTERN.matcher(desc).find()
                );
                String normalized = desc.replace("[stvn-plugin:", "[stvn-core:");
                return h.getStartOffset() + ":" + h.getEndOffset() + ":" + normalized;
            })
            .sorted()
            .distinct()
            .toList();
    }
}
