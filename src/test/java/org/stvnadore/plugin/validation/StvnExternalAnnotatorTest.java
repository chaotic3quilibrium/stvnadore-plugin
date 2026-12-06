package org.stvnadore.plugin.validation;

import com.intellij.codeInsight.daemon.impl.AnnotationHolderImpl;
import com.intellij.codeInsight.daemon.impl.AnnotationSessionImpl;
import com.intellij.codeInsight.daemon.impl.HighlightInfoType;
import com.intellij.codeInsight.daemon.impl.MockWolfTheProblemSolver;
import com.intellij.codeInsight.daemon.impl.WolfTheProblemSolverImpl;
import com.intellij.lang.annotation.Annotation;
import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.colors.CodeInsightColors;
import com.intellij.openapi.vcs.FileStatus;
import com.intellij.openapi.vcs.FileStatusManager;
import com.intellij.problems.WolfTheProblemSolver;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.testFramework.PlatformTestUtil;
import com.intellij.testFramework.fixtures.BasePlatformTestCase;
import org.jspecify.annotations.NullMarked;
import org.stvnadore.core.validation.DiagnosticBag;
import org.stvnadore.core.StvnDiagnostic;
import org.stvnadore.core.StvnDiagnostic.DiagnosticSeverity;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.List;

/**
 * Platform test suite verifying cross-file diagnostic isolation and comment locus protection
 * in StvnExternalAnnotator.
 */
@NullMarked
public final class StvnExternalAnnotatorTest extends BasePlatformTestCase {

    /**
     * Verifies that diagnostics originating from an included file do not project
     * false-positive error squiggles onto parent document lines or comments.
     */
    public void testIncludedFileDiagnosticsDoNotLeakToParentComments() {
        var includedContent = """
            {
              // primitives.stvn_di
              :defs {
                :BadType { #regex "^[0-9]+$" } :Int
              }
            }
            """;
        myFixture.addFileToProject("primitives.stvn_di", includedContent);

        var parentContent = """
            {
              // Header comment in events.stvn_i that must never receive error squiggles
              :defs {
                :include [ "primitives.stvn_di" ]
                :EventId :String
              }
            }
            """;
        var parentFile = myFixture.configureByText("events.stvn_i", parentContent);

        var annotator = new StvnExternalAnnotator();
        var collected = annotator.collectInformation(parentFile);
        assertNotNull("Collected information must not be null", collected);

        var result = annotator.doAnnotate(collected);
        assertNotNull("Annotation result must not be null", result);

        int commentOffset = parentContent.indexOf("// Header comment");

        // When external annotator processes diagnostics, no annotations should land on the comment
        var highlights = myFixture.doHighlighting();
        for (var highlight : highlights) {
            if (highlight.getSeverity() == HighlightSeverity.ERROR) {
                var range = com.intellij.openapi.util.TextRange.create(highlight.getStartOffset(), highlight.getEndOffset());
                assertFalse("Error annotation must never intersect comment locus",
                    range.contains(commentOffset));
            }
        }
    }

    /**
     * Verifies that compiler prohibition and keyword diagnostics emitted for an included module
     * (such as obsolete compound string and integer keywords) do not leak into the parent document,
     * do not register on the parent buffer, and never project annotations onto indented comments or whitespace.
     */
    public void testProhibitedCompoundKeywordsInIncludedModuleDoNotLeakToParentComments() {
        var primitivesContent = """
            {
              // primitives.stvn_di
              :defs {
                :package :com/nyse/primitives {
                  // Legacy compound string keyword
                  :MicCode { #regex "^[A-Z]{4}$" } :StringFixed4

                  // Legacy compound integer keyword
                  :OrderId :Uint64
                }
              }
            }
            """;
        myFixture.addFileToProject("primitives.stvn_di", primitivesContent);

        var eventsContent = """
            {
              // events.stvn_i
              :defs {
                // 1. Ingest primitives module directly
                :include [ "primitives.stvn_di" ]

                // 2. Scoped Package Enclosure: entries expand to :com/nyse/events/*
                :package :com/nyse/events {
                  :use [ :com/nyse/primitives { #strip } ]

                  // Regulated financial execution tuple
                  :ExecutionReport :Tuple(
                    :MicCode
                    :OrderId
                  )
                }
              }
            }
            """;
        var eventsFile = myFixture.configureByText("events.stvn_i", eventsContent);

        var annotator = new StvnExternalAnnotator();
        var collected = annotator.collectInformation(eventsFile);
        assertNotNull("Collected information must not be null", collected);

        var result = annotator.doAnnotate(collected);
        assertNotNull("Annotation result must not be null", result);

        var highlights = myFixture.doHighlighting();

        // 1. Assert zero squiggles appear over any comment lines or whitespace across all severities
        for (var highlight : highlights) {
            for (int offset = highlight.getStartOffset(); offset < highlight.getEndOffset(); offset++) {
                var leaf = eventsFile.findElementAt(offset);
                assertFalse("No annotation must ever intersect a comment leaf element: " + highlight.getDescription(),
                    leaf instanceof com.intellij.psi.PsiComment);
            }
            var textSlice = eventsContent.substring(
                Math.min(highlight.getStartOffset(), eventsContent.length()),
                Math.min(highlight.getEndOffset(), eventsContent.length())
            );
            assertFalse("No annotation must ever cover only whitespace: " + highlight.getDescription(),
                textSlice.isBlank());
        }

        // 2. Assert no annotations containing :StringFixed4 or :Uint64 are registered on the parent buffer
        for (var highlight : highlights) {
            var desc = highlight.getDescription();
            if (desc != null) {
                assertFalse("Parent buffer must not receive :StringFixed4 undefined type error",
                    desc.contains(":StringFixed4"));
                assertFalse("Parent buffer must not receive :Uint64 undefined type error",
                    desc.contains(":Uint64"));
            }
        }
    }

    /**
     * Verifies that when an undefined or prohibited child type is referenced inside a type definition,
     * error coordinates pin strictly to the child type keyword without annotating preceding valid metadata facets.
     * Enforces the anti-tautological dual-assertion pattern.
     */
    public void testOffendingChildPinningLeavesPrecedingMetadataFacetUnannotated() {
        var content = """
            {
              :defs {
                :MicCode { #minSize 4 } :StringFixed4
              }
            }
            """;
        var file = myFixture.configureByText("pinning_test.stvn_di", content);
        var highlights = myFixture.doHighlighting();

        // 1. Positive Assertion: Assert error exists and pins strictly to :StringFixed4
        int typeOffset = content.indexOf(":StringFixed4");
        var typeRange = new com.intellij.openapi.util.TextRange(typeOffset, typeOffset + ":StringFixed4".length());
        boolean foundOffendingHighlight = false;
        for (var h : highlights) {
            if (h.getSeverity() == HighlightSeverity.ERROR && h.getDescription() != null && h.getDescription().contains(":StringFixed4")) {
                var hRange = new com.intellij.openapi.util.TextRange(h.getStartOffset(), h.getEndOffset());
                assertEquals("Error squiggly must pin exactly to the offending type keyword", typeRange, hRange);
                foundOffendingHighlight = true;
            }
        }
        assertTrue("Annotator must positively highlight the undefined type ':StringFixed4'", foundOffendingHighlight);

        // 2. Negative Assertion: Assert zero highlights intersect preceding metadata facet '#minSize 4'
        var minSizeOffset = content.indexOf("#minSize 4");
        var minSizeRange = new com.intellij.openapi.util.TextRange(minSizeOffset, minSizeOffset + "#minSize 4".length());
        for (var h : highlights) {
            if (h.getSeverity() == HighlightSeverity.ERROR) {
                var hRange = new com.intellij.openapi.util.TextRange(h.getStartOffset(), h.getEndOffset());
                assertFalse("Preceding valid metadata facet '#minSize 4' must not receive squiggly annotations: " + h.getDescription(),
                    hRange.intersects(minSizeRange));
            }
        }
    }

    /**
     * Verifies that an adorned definition with an undeclared type inside a package block
     * pins the error squiggly strictly to the undeclared type token while leaving metadata facets clean.
     */
    public void testAdornedDefinitionWithUndeclaredTypeInPackageBlockPinsExactToken() {
        var content = """
            {
              :defs {
                :package :com/nyse/primitives {
                  :MicCode { #minSize 4 #maxSize 4 #regex "^[A-Z]{4}$" } :StringFixed4
                }
              }
            }
            """;
        myFixture.configureByText("pkg_pinning_test.stvn_di", content);
        var highlights = myFixture.doHighlighting();

        // 1. Positive assertion on :StringFixed4
        int typeOffset = content.indexOf(":StringFixed4");
        var typeRange = new com.intellij.openapi.util.TextRange(typeOffset, typeOffset + ":StringFixed4".length());
        boolean foundError = false;
        for (var h : highlights) {
            if (h.getSeverity() == HighlightSeverity.ERROR && h.getDescription() != null && h.getDescription().contains(":StringFixed4")) {
                var hRange = new com.intellij.openapi.util.TextRange(h.getStartOffset(), h.getEndOffset());
                assertEquals("Package-enclosed error squiggly must pin exactly to :StringFixed4", typeRange, hRange);
                foundError = true;
            }
        }
        assertTrue("Package-enclosed undefined type must receive error annotation", foundError);

        // 2. Negative assertion on entire metadata block
        int metaStart = content.indexOf("{ #minSize 4");
        int metaEnd = content.indexOf("}", metaStart) + 1;
        var metaRange = new com.intellij.openapi.util.TextRange(metaStart, metaEnd);
        for (var h : highlights) {
            if (h.getSeverity() == HighlightSeverity.ERROR) {
                var hRange = new com.intellij.openapi.util.TextRange(h.getStartOffset(), h.getEndOffset());
                assertFalse("Metadata facet block must remain clean: " + h.getDescription(),
                    hRange.intersects(metaRange));
            }
        }
    }

    /**
     * Verifies that a local undefined type in a file containing an :include statement
     * highlights the local type keyword and does NOT falsely pin to the :include statement.
     */
    public void testLocalUndefinedTypeInFileWithIncludesPinsLocalTokenNotInclude() {
        var primitivesContent = """
            {
              :meta {
                #name "local_prim"
                #kind #DEFS_INCLUDE
              }
              :defs {
                :package :com/nyse/primitives {
                  :MicCode :String
                }
              }
            }
            """;
        myFixture.addFileToProject("local_prim.stvn_di", primitivesContent);

        var activeContent = """
            {
              :defs {
                :include [ "local_prim.stvn_di" ]
                :OrderId :Uint64
              }
            }
            """;
        myFixture.configureByText("local_active.stvn_i", activeContent);
        var highlights = myFixture.doHighlighting();

        // 1. Assert :Uint64 receives error highlight
        int uintOffset = activeContent.indexOf(":Uint64");
        var uintRange = new com.intellij.openapi.util.TextRange(uintOffset, uintOffset + ":Uint64".length());
        boolean foundUintError = false;
        for (var h : highlights) {
            if (h.getSeverity() == HighlightSeverity.ERROR && h.getDescription() != null && h.getDescription().contains(":Uint64")) {
                var hRange = new com.intellij.openapi.util.TextRange(h.getStartOffset(), h.getEndOffset());
                assertEquals("Local undefined type must pin to :Uint64", uintRange, hRange);
                foundUintError = true;
            }
        }
        assertTrue("Local undefined type ':Uint64' must be highlighted", foundUintError);

        // 2. Assert :include does NOT receive a pinned error for :Uint64
        int inclOffset = activeContent.indexOf(":include");
        for (var h : highlights) {
            if (h.getSeverity() == HighlightSeverity.ERROR && h.getDescription() != null && h.getDescription().contains("local_prim.stvn_di")) {
                fail("Local error must not pin to clean include statement: " + h.getDescription());
            }
        }
    }

    /**
     * Verifies that when an included child module contains an undefined nominal type error,
     * the child coordinates do not project onto parent constant alias tokens (#DEFAULT_MIC #PRIMARY_EXCHANGE),
     * and the diagnostic pins strictly to the parent :include statement.
     */
    public void testChildUndefinedTypeDoesNotProjectOffsetsOntoParentTokens() {
        var primitivesContent = """
            {
              :meta {
                #name "undef_primitives"
                #kind #DEFS_INCLUDE
              }
              :defs {
                :package :com/nyse/primitives {
                  :MicCode { #minSize 4 #maxSize 4 } :String
                  :SequenceNumber :Uint49
                  #DEFAULT_MIC :MicCode "XNYS"
                }
              }
            }
            """;
        myFixture.addFileToProject("undef_primitives.stvn_di", primitivesContent);

        var eventsContent = """
            {
              :defs {
                :include [ "undef_primitives.stvn_di" ]
                :package :com/nyse/events {
                  :use [ :com/nyse/primitives { #strip } { #DEFAULT_MIC #PRIMARY_EXCHANGE } ]
                }
              }
            }
            """;
        var eventsFile = myFixture.configureByText("undef_events.stvn_i", eventsContent);
        var highlights = myFixture.doHighlighting();

        // 1. Assert #DEFAULT_MIC and #PRIMARY_EXCHANGE receive ZERO error squiggles
        int useLineOffset = eventsContent.indexOf("#DEFAULT_MIC #PRIMARY_EXCHANGE");
        var useLineRange = new com.intellij.openapi.util.TextRange(useLineOffset, useLineOffset + "#DEFAULT_MIC #PRIMARY_EXCHANGE".length());

        for (var highlight : highlights) {
            if (highlight.getSeverity() == HighlightSeverity.ERROR) {
                var hRange = new com.intellij.openapi.util.TextRange(highlight.getStartOffset(), highlight.getEndOffset());
                assertFalse("Parent constant alias line must not receive child error squiggly: " + highlight.getDescription(),
                    hRange.intersects(useLineRange));
            }
        }

        // 2. Assert error pins strictly to the offending :include string literal
        String targetLit = "\"undef_primitives.stvn_di\"";
        int litStart = eventsContent.indexOf(targetLit);
        int litEnd = litStart + targetLit.length();
        boolean foundPinnedError = false;
        for (var highlight : highlights) {
            if (highlight.getSeverity() == HighlightSeverity.ERROR) {
                if (highlight.getStartOffset() == litStart && highlight.getEndOffset() == litEnd) {
                    foundPinnedError = true;
                    assertTrue("Pinned annotation must identify child error: " + highlight.getDescription(),
                        highlight.getDescription().contains("Undefined type: :Uint49"));
                }
            }
        }
        assertTrue("Offending :include string literal must receive pinned child error annotation", foundPinnedError);
    }

    /**
     * Verifies that when a child module at depth 2 contains a compilation error,
     * the error does not project onto root envelope definitions (:TradeBatch) at depth 0.
     */
    public void testTransitiveChildErrorDoesNotProjectOntoRootBatchEnvelope() {
        var primitivesContent = """
            {
              :defs {
                :package :com/nyse/primitives {
                  :SequenceNumber :Uint49
                }
              }
            }
            """;
        myFixture.addFileToProject("trans_primitives.stvn_di", primitivesContent);

        var eventsContent = """
            {
              :defs {
                :include [ "trans_primitives.stvn_di" ]
                :package :com/nyse/events {
                  :use [ :com/nyse/primitives { #strip } ]
                }
              }
            }
            """;
        myFixture.addFileToProject("trans_events.stvn_di", eventsContent);

        var orderBatchContent = """
            {
              :defs {
                :include [ "trans_events.stvn_di" ]
                :BatchId {#unsigned #size 32} :Int
                :ExecutionReport {#unsigned #size 64} :Int
                :TradeBatch :Tuple( :BatchId :ExecutionReport )
              }
            }
            """;
        var orderBatchFile = myFixture.configureByText("trans_order_batch.stvn", orderBatchContent);
        var highlights = myFixture.doHighlighting();

        // Assert :TradeBatch receives zero error annotations
        int tradeBatchOffset = orderBatchContent.indexOf(":TradeBatch");
        var tradeBatchRange = new com.intellij.openapi.util.TextRange(tradeBatchOffset, tradeBatchOffset + ":TradeBatch".length());

        for (var highlight : highlights) {
            if (highlight.getSeverity() == HighlightSeverity.ERROR) {
                var hRange = new com.intellij.openapi.util.TextRange(highlight.getStartOffset(), highlight.getEndOffset());
                assertFalse("Root :TradeBatch token must not receive transitive child error: " + highlight.getDescription(),
                    hRange.intersects(tradeBatchRange));
            }
        }
    }

    /**
     * Verifies that clean multi-file inclusions produce zero false-positive error annotations.
     */
    public void testCleanMultiFileInclusionProducesZeroAnnotations() {
        var primitivesContent = """
            {
              :meta {
                #name "clean_primitives"
                #domain "events"
                #kind #DEFS_INCLUDE
              }
              :defs {
                :package :com/nyse/primitives {
                  :MicCode { #minSize 4 #maxSize 4 #regex "^[A-Z]{4}$" } :String
                  :OrderId {#unsigned #size 64} :Int
                  :SequenceNumber {#unsigned #size 49} :Int
                  #DEFAULT_MIC :MicCode "XNYS"
                }
              }
            }
            """;
        myFixture.addFileToProject("clean_primitives.stvn_di", primitivesContent);

        var eventsContent = """
            {
              :meta {
                #name "clean_events"
                #domain "events"
                #kind #DEFS_INCLUDE
              }
              :defs {
                :include [ "clean_primitives.stvn_di" ]
                :package :com/nyse/events {
                  :use [ :com/nyse/primitives { #strip } { #DEFAULT_MIC #PRIMARY_EXCHANGE } ]
                  #VENUE_MIC :MicCode #PRIMARY_EXCHANGE
                }
              }
            }
            """;
        myFixture.configureByText("clean_events.stvn_di", eventsContent);
        var highlights = myFixture.doHighlighting();

        for (var highlight : highlights) {
            assertFalse("Clean multi-file inclusion must produce zero ERROR highlights: " + highlight.getDescription(),
                highlight.getSeverity() == HighlightSeverity.ERROR);
        }
    }

    /**
     * Verifies that when a document contains only an include error originating from an invalid
     * child module, WolfTheProblemSolver positively identifies the parent file as a problem file.
     */
    public void testPinnedIncludeErrorMarksParentFileInWolfTheProblemSolver() {
        var primitivesContent = """
            {
              :defs {
                :package :com/nyse/primitives {
                  :SequenceNumber :Uint49
                }
              }
            }
            """;
        myFixture.addFileToProject("wolf_primitives.stvn_di", primitivesContent);

        var eventsContent = """
            {
              :defs {
                :include [ "wolf_primitives.stvn_di" ]
                :package :com/nyse/events {
                  :use [ :com/nyse/primitives { #strip } ]
                }
              }
            }
            """;
        var eventsFile = myFixture.configureByText("wolf_events.stvn_di", eventsContent);
        var virtualFile = eventsFile.getVirtualFile();
        assertNotNull("VirtualFile must not be null", virtualFile);

        var wolf = WolfTheProblemSolver.getInstance(getProject());
        if (wolf instanceof MockWolfTheProblemSolver mockWolf) {
            mockWolf.setDelegate(WolfTheProblemSolverImpl.createTestInstance(getProject()));
        }

        try {
            var highlights = myFixture.doHighlighting();
            PlatformTestUtil.dispatchAllEventsInIdeEventQueue();

            boolean hasPinnedError = highlights.stream().anyMatch(h ->
                h.getSeverity() == HighlightSeverity.ERROR &&
                h.getDescription() != null &&
                h.getDescription().contains("wolf_primitives.stvn_di"));
            assertTrue("Parent file must display pinned error highlight on include statement", hasPinnedError);

            assertTrue("WolfTheProblemSolver must report wolf_events.stvn_di as problem file for pinned include error",
                wolf.isProblemFile(virtualFile));
        } finally {
            if (wolf instanceof MockWolfTheProblemSolver mockWolf) {
                mockWolf.resetDelegate();
            }
        }
    }

    /**
     * Verifies that when an invalid included child module is fixed, re-annotating the parent document
     * cleanly removes all pinned include errors and clears the problem status in WolfTheProblemSolver.
     */
    public void testFixingChildModuleClearsParentProblemFileInWolfTheProblemSolver() throws Exception {
        var primitivesContent = """
            {
              :meta {
                #name "fixable_primitives"
                #domain "events"
                #kind #DEFS_INCLUDE
              }
              :defs {
                :package :com/nyse/primitives {
                  :SequenceNumber :Uint49
                }
              }
            }
            """;
        var primitivesFile = myFixture.addFileToProject("fixable_primitives.stvn_di", primitivesContent);

        var eventsContent = """
            {
              :meta {
                #name "fixable_events"
                #domain "events"
                #kind #DEFS_INCLUDE
              }
              :defs {
                :include [ "fixable_primitives.stvn_di" ]
                :package :com/nyse/events {
                  :use [ :com/nyse/primitives { #strip } ]
                  :EventSequence :SequenceNumber
                }
              }
            }
            """;
        var eventsFile = myFixture.configureByText("fixable_events.stvn_di", eventsContent);
        var eventsVf = eventsFile.getVirtualFile();
        assertNotNull("VirtualFile must not be null", eventsVf);

        var wolf = WolfTheProblemSolver.getInstance(getProject());
        if (wolf instanceof MockWolfTheProblemSolver mockWolf) {
            mockWolf.setDelegate(WolfTheProblemSolverImpl.createTestInstance(getProject()));
        }

        try {
            // 1. Initial invalid state
            myFixture.doHighlighting();
            PlatformTestUtil.dispatchAllEventsInIdeEventQueue();
            assertTrue("Parent file must initially be marked as problem file", wolf.isProblemFile(eventsVf));

            // 2. Fix the child module
            var validPrimitivesContent = """
                {
                  :meta {
                    #name "fixable_primitives"
                    #domain "events"
                    #kind #DEFS_INCLUDE
                  }
                  :defs {
                    :package :com/nyse/primitives {
                      :SequenceNumber {#unsigned #size 49} :Int
                    }
                  }
                }
                """;
            WriteCommandAction.runWriteCommandAction(getProject(), () -> {
                try {
                    primitivesFile.getVirtualFile().setBinaryContent(validPrimitivesContent.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                } catch (java.io.IOException e) {
                    throw new RuntimeException(e);
                }
            });

            var physicalPath = org.stvnadore.plugin.reference.StvnTypeResolver.resolvePhysicalPath(eventsVf, getProject(), eventsFile.getText());
            var tempParent = java.nio.file.Path.of(physicalPath).getParent();
            if (tempParent != null) {
                var childDiskFile = tempParent.resolve("fixable_primitives.stvn_di");
                java.nio.file.Files.writeString(childDiskFile, validPrimitivesContent, java.nio.charset.StandardCharsets.UTF_8);
            }

            WriteCommandAction.runWriteCommandAction(getProject(), () -> {
                myFixture.getEditor().getDocument().setText(eventsContent);
            });
            PsiDocumentManager.getInstance(getProject()).commitAllDocuments();

            // 3. Re-highlight parent file
            myFixture.openFileInEditor(eventsVf);
            var cleanHighlights = myFixture.doHighlighting();
            PlatformTestUtil.dispatchAllEventsInIdeEventQueue();

            boolean hasErrors = cleanHighlights.stream().anyMatch(h -> h.getSeverity() == HighlightSeverity.ERROR);
            assertFalse("Parent file must contain zero ERROR highlights after child module is fixed", hasErrors);

            assertFalse("WolfTheProblemSolver must clear problem status for events.stvn_di after child fix",
                wolf.isProblemFile(eventsVf));

            var fileStatus = FileStatusManager.getInstance(getProject()).getStatus(eventsVf);
            assertEquals("FileStatus must be NOT_CHANGED after fix",
                FileStatus.NOT_CHANGED, fileStatus);
        } finally {
            if (wolf instanceof MockWolfTheProblemSolver mockWolf) {
                mockWolf.resetDelegate();
            }
        }
    }

    /**
     * Verifies that undeclared legacy temporal keywords (:DateTimeOffset, :DateTimeZoned, :DateTimeAudited)
     * produce ERR_UNDEFINED_TYPE error annotations pinned directly to the offending token coordinates.
     */
    public void testUndeclaredLegacyTemporalKeywordsProduceUndefinedTypeErrorAnnotations() {
        for (String legacyType : List.of(":DateTimeOffset", ":DateTimeZoned", ":DateTimeAudited")) {
            var content = """
                {
                  :type %s
                  :body "2026-03-15T08:00:00Z"
                }
                """.formatted(legacyType);
            myFixture.configureByText("legacy_temporal_error_" + legacyType.substring(1) + ".stvn", content);

            var highlights = myFixture.doHighlighting();
            var errorHighlights = highlights.stream()
                .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
                .toList();

            assertFalse("Document containing legacy temporal keyword " + legacyType + " must produce error highlights", errorHighlights.isEmpty());
            assertTrue("Must contain undefined type error for " + legacyType,
                errorHighlights.stream().anyMatch(h -> h.getDescription() != null && h.getDescription().contains("Undefined type: " + legacyType)));

            // Verify precise token range pinning
            var offsetError = errorHighlights.stream()
                .filter(h -> h.getDescription() != null && h.getDescription().contains("Undefined type: " + legacyType))
                .findFirst()
                .orElseThrow();
            var targetText = content.substring(offsetError.getStartOffset(), offsetError.getEndOffset());
            assertEquals(legacyType, targetText);
        }
    }

    /**
     * Verifies that canonical STVN 2.0.0 :DateTime with mode facet produces zero errors.
     */
    public void testCanonicalDateTimeWithFacetProducesZeroErrors() {
        var content = """
            {
              :type { #offset } :DateTime
              :body "2026-03-15T08:00:00Z"
            }
            """;
        myFixture.configureByText("canonical_datetime_valid.stvn", content);
        var highlights = myFixture.doHighlighting();
        boolean hasErrors = highlights.stream().anyMatch(h -> h.getSeverity() == HighlightSeverity.ERROR);
        assertFalse("Valid canonical :DateTime declaration must produce zero errors", hasErrors);
    }

    /**
     * Verifies that pseudo-prelude path :org/stvnadore/prelude/DateTimeOffset fails closed as an
     * unresolved nominal reference without causing exceptions in the external annotator or doc provider.
     */
    public void testPseudoPreludeTemporalPathProducesUnresolvedTypeAnnotationWithoutCrashing() {
        var content = """
            {
              :type :org/stvnadore/prelude/DateTimeOffset
              :body "2026-03-15T08:00:00Z"
            }
            """;
        myFixture.configureByText("pseudo_prelude_temporal.stvn", content);
        var highlights = myFixture.doHighlighting();
        var error = highlights.stream().filter(h -> h.getSeverity() == HighlightSeverity.ERROR).findFirst().orElseThrow();
        assertTrue(
            error.getDescription() != null
                && (error.getDescription().contains("Purged legacy prelude alias is no longer available: :org/stvnadore/prelude/DateTimeOffset")
                    || error.getDescription().contains("Undefined type: :org/stvnadore/prelude/DateTimeOffset"))
        );
    }

    /**
     * Verifies that a composite :Tuple containing 16 invalid types receives all 16 error squigglies
     * simultaneously with distinct non-clobbered coordinate ranges.
     */
    public void testCompositeTupleWithSixteenInvalidTypesReceivesSixteenSimultaneousErrorSquigglies() {
        var content = """
            {
              :defs {
                :Values :Tuple (
                  :TimeEpochNs
                  :TimeEpochUs
                  :TimeEpochMs
                  :TimeEpochS

                  :DateTimeOffset
                  :DateTimeZoned
                  :DateTimeAudited

                  :org/stvnadore/prelude/TimeEpochNs
                  :org/stvnadore/prelude/TimeEpochUs
                  :org/stvnadore/prelude/TimeEpochMs
                  :org/stvnadore/prelude/TimeEpochS

                  :org/stvnadore/prelude/DateTimeOffset
                  :org/stvnadore/prelude/DateTimeZoned
                  :org/stvnadore/prelude/DateTimeAudited

                  {#offset} :org/stvnadore/prelude/DateTime
                  {#ns} :org/stvnadore/prelude/TimeEpoch
                )
              }
              :type :Values
              :body (
                1 2 3 4
                "2026-03-15T08:00:00Z" "2026-03-15T08:00:00Z" "2026-03-15T08:00:00Z"
                5 6 7 8
                "2026-03-15T08:00:00Z" "2026-03-15T08:00:00Z" "2026-03-15T08:00:00Z"
                "2026-03-15T08:00:00Z" 1789241400
              )
            }
            """;
        myFixture.configureByText("sixteen_errors.stvn", content);
        var highlights = myFixture.doHighlighting();
        var errorHighlights = highlights.stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
            .filter(h -> h.getDescription() != null
                && (h.getDescription().contains("Undefined type: ")
                    || h.getDescription().contains("Purged legacy prelude alias is no longer available: ")))
            .toList();

        assertEquals("Must produce exactly 16 undefined/purged type error highlights simultaneously", 16, errorHighlights.size());

        var distinctRanges = errorHighlights.stream()
            .map(h -> new com.intellij.openapi.util.TextRange(h.getStartOffset(), h.getEndOffset()))
            .distinct()
            .toList();
        assertEquals("All 16 error squigglies must possess distinct coordinate ranges", 16, distinctRanges.size());
    }

    /**
     * Verifies that placing a scalar literal in a map entry collection value slot
     * produces an ERR_TYPE_MISMATCH highlight pinned strictly to the offending scalar literal.
     */
    public void testMapEntryValueScalarForCollectionHighlightPinnedStrictly() {
        var content = """
            {
              :defs {
                :String8 { #maxSize 8 } :String
              }
              :type :Map( :String8 :Set( :String8 ) )
              :body {
                [ "" "" ]
              }
            }
            """;
        myFixture.configureByText("map_scalar_mismatch.stvn", content);
        var highlights = myFixture.doHighlighting();
        var mismatchErrors = highlights.stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
            .filter(h -> h.getDescription() != null && h.getDescription().contains("Type mismatch: expected collection constructor :Set, found scalar :String"))
            .toList();

        assertEquals("Must produce exactly 1 type mismatch error highlight", 1, mismatchErrors.size());
        var error = mismatchErrors.getFirst();
        int expectedStart = content.lastIndexOf("\"\"");
        int expectedEnd = expectedStart + 2;
        assertEquals("Highlight start offset must pin strictly to second string literal", expectedStart, error.getStartOffset());
        assertEquals("Highlight end offset must pin strictly to second string literal", expectedEnd, error.getEndOffset());
    }

    public void testOrderViolationDeduplicatedWhenInspectionActive() {
        var disorderedContent = """
            {
              :defs {
                :BadOrder { #size 16 #unsigned } :Int
              }
              :type :BadOrder
              :body 42
            }
            """;
        var file = myFixture.configureByText("disordered.stvn", disorderedContent);
        myFixture.enableInspections(new StvnMetadataOrderInspection());
        var annotator = new StvnExternalAnnotator();
        var collected = annotator.collectInformation(file);
        assertNotNull(collected);
        var result = annotator.doAnnotate(collected);
        assertNotNull(result);

        // Annotator should suppress ERR_FACET_ORDER_VIOLATION when inspection is registered
        boolean hasSuppressedOrderDiag = result.diagnostics().stream()
            .anyMatch(d -> d.errorCode().isPresent() && "ERR_FACET_ORDER_VIOLATION".equals(d.errorCode().get()));
        assertTrue("Compiler must have produced ERR_FACET_ORDER_VIOLATION", hasSuppressedOrderDiag);

        // Verifies isDiagnosticSuppressed returns true
        var orderDiag = result.diagnostics().stream().filter(d -> d.errorCode().isPresent() && "ERR_FACET_ORDER_VIOLATION".equals(d.errorCode().get())).findFirst().orElseThrow();
        assertTrue("External annotator must suppress order diagnostic when inspection active", annotator.isDiagnosticSuppressed(file, orderDiag));
    }

    /**
     * Verifies Single Diagnostic Highlight Invariant (Rule STR-01 / Invariant 10):
     * When StvnTabCharacterInspection is active, the external annotator suppresses
     * the raw compiler ERR_TAB_CHARACTER_FORBIDDEN diagnostic.
     */
    public void testTabCharacterDiagnosticSuppressedWhenInspectionActive() {
        myFixture.enableInspections(new StvnTabCharacterInspection());
        var content = "{\n\t:type :String\n  :body \"sample\"\n}";
        var file = myFixture.configureByText("tab_suppression.stvn", content);
        var annotator = new StvnExternalAnnotator();
        var collected = annotator.collectInformation(file);
        assertNotNull("Collected information must not be null", collected);
        var result = annotator.doAnnotate(collected);
        assertNotNull("Annotation result must not be null", result);

        var tabDiag = result.diagnostics().stream()
            .filter(d -> (d.errorCode().isPresent() && "ERR_TAB_CHARACTER_FORBIDDEN".equals(d.errorCode().get()))
                || d.message().contains("ERR_TAB_CHARACTER_FORBIDDEN")
                || d.message().contains("Tab character"))
            .findFirst()
            .orElseThrow(() -> new AssertionError("Compiler must produce ERR_TAB_CHARACTER_FORBIDDEN"));

        assertTrue("External annotator must suppress tab diagnostic when StvnTabCharacter inspection is active",
            annotator.isDiagnosticSuppressed(file, tabDiag));
    }

    public void testExternalAnnotatorSuppressesStemMismatchWhenInspectionActive() {
        var content = """
            {
              :meta {
                #name "json_example"
                #domain "place_holder"
                #kind #BODY_INCLUDE
              }
              :type :Seq(:Int)
              :body [ 1 2 3 ]
            }
            """;
        var file = myFixture.configureByText("json_example.stvn_i", content);
        myFixture.enableInspections(new StvnStemMismatchInspection());
        var annotator = new StvnExternalAnnotator();
        var collected = annotator.collectInformation(file);
        assertNotNull(collected);
        var result = annotator.doAnnotate(collected);
        assertNotNull(result);

        // Find domain omitted diagnostic from compiler result
        var domainDiag = result.diagnostics().stream()
            .filter(d -> (d.errorCode().isPresent() && DiagnosticBag.WARN_DOCUMENT_DOMAIN_OMITTED_IN_FILENAME.equals(d.errorCode().get()))
                || d.message().contains("WARN_DOCUMENT_DOMAIN_OMITTED_IN_FILENAME")
                || d.message().contains("is omitted from filename stem slot 1"))
            .findFirst()
            .orElseThrow(() -> new AssertionError("Compiler must produce WARN_DOCUMENT_DOMAIN_OMITTED_IN_FILENAME"));

        assertTrue("External annotator must suppress domain omitted diagnostic when StvnStemMismatch inspection is active",
            annotator.isDiagnosticSuppressed(file, domainDiag));

        var highlights = myFixture.doHighlighting();
        var domainWarnings = highlights.stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.WARNING)
            .filter(h -> h.getDescription() != null && h.getDescription().contains("is omitted from filename stem slot 1"))
            .toList();
        assertEquals("Editor must contain exactly 1 domain warning without duplication", 1, domainWarnings.size());
    }

    public void testUhohNineCasesNominalOverrideAndMutualExclusivityDiagnostics() {
        var content = """
            {
              :defs {
                :FloatExactA { #exact } :Float
                :Float32A { #size 32 } :Float
                :FloatExactAToExact { #exact } :Float32A
                :FloatExactATo32 { #size 32 } :FloatExactA
                :FloatExactATo64 { #size 64 } :FloatExactA
                :Float64A { #size 64 } :Float
                :Float32AToExact { #exact } :Float32A
                :Float32ATo32 { #size 32 } :Float32A
                :Float32ATo64 { #size 64 } :Float32A
                :Float64B { #size 64 } :Float
                :Float64AToExact { #exact } :Float64B
                :Float64ATo32 { #size 32 } :Float64B
                :Float64ATo64 { #size 64 } :Float64B
              }
              :type :Int
              :body 0
            }
            """;
        myFixture.configureByText("uhoh_nine.stvn", content);
        var highlights = myFixture.doHighlighting();
        var errorHighlights = highlights.stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
            .toList();
        var uhohHighlights = errorHighlights.stream()
            .filter(h -> h.getDescription() != null && !h.getDescription().contains("is redundant"))
            .toList();
        assertEquals("Must produce exactly 9 error highlights for the 9 uhoh cases", 9, uhohHighlights.size());

        // Verify lines 4, 8, 12 report mutual exclusivity for #exact
        long exactMutexCount = errorHighlights.stream()
            .filter(h -> h.getDescription() != null && h.getDescription().contains("mutually exclusive") && h.getText().contains("#exact"))
            .count();
        assertEquals("Lines 4, 8, 12 must report ERR_MUTUALLY_EXCLUSIVE on #exact", 3, exactMutexCount);

        // Verify lines 5, 6 report mutual exclusivity on #size over #exact
        long sizeMutexCount = errorHighlights.stream()
            .filter(h -> h.getDescription() != null && h.getDescription().contains("mutually exclusive") && h.getText().contains("#size"))
            .count();
        assertEquals("Lines 5, 6 must report ERR_MUTUALLY_EXCLUSIVE on #size over #exact", 2, sizeMutexCount);

        // Verify lines 9, 10, 13, 14 report non-overridable facet on derived #size
        long nonOverridableCount = errorHighlights.stream()
            .filter(h -> h.getDescription() != null && h.getDescription().contains("non-overridable") && h.getText().contains("#size"))
            .count();
        assertEquals("Lines 9, 10, 13, 14 must report ERR_NON_OVERRIDABLE_FACET on derived #size", 4, nonOverridableCount);
    }

    /**
     * Verifies Single Diagnostic Highlight Invariant (Rule STR-04):
     * When StvnFencedStringInspection is active, the external annotator suppresses
     * the raw compiler syntax diagnostic for prohibited fence arrow delimiter,
     * ensuring exactly one error highlight with the in-place quick-fix appears.
     */
    public void testProhibitedFencedStringArrowSuppressedWhenInspectionActive() {
        myFixture.enableInspections(new StvnFencedStringInspection());
        var content = """
            {
              :defs {
                :NestedDocumentStore :String
              }
              :type :Tuple( :NestedDocumentStore )
              :body (
                \"\"\"->[EMBEDDED_STVN]
                {
                  :type :Seq( :Boolean )
                  :body [ #TRUE #FALSE ]
                }
                [EMBEDDED_STVN]\"\"\"
              )
            }
            """;
        myFixture.configureByText("syntax_torture_snippet.stvn", content);
        var highlights = myFixture.doHighlighting();
        var errorHighlights = highlights.stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
            .toList();
        assertEquals("Exactly one error highlight must exist on opening delimiter line", 1, errorHighlights.size());
        var error = errorHighlights.get(0);
        assertEquals("Rule STR-04 violation: Fenced string delimiter arrow '->' is prohibited [stvn-plugin:E026-ERR_PROHIBITED_FENCE_ARROW]", error.getDescription());
        assertFalse("Raw compiler syntax error duplicate must be suppressed", error.getDescription().contains("STVN Syntax Error:"));

        var quickFixes = myFixture.getAllQuickFixes();
        boolean hasRemoveArrowFix = quickFixes.stream()
            .anyMatch(f -> f.getText().contains("Remove prohibited '->' arrow"));
        assertTrue("Remove prohibited '->' arrow quick-fix must be available", hasRemoveArrowFix);
    }

    /**
     * Verifies that transitive include failure correctly attributes the grandchild module
     * and groups diagnostics on the parent include statement without stacked duplicate errors,
     * while offering quick-fixes for both files in the failure chain.
     */
    public void testTransitiveIncludeDiagnosticAttributionAndDeduplication() {
        var primitivesContent = """
            {
              :defs {
                :package :com/nyse/primitives {
                  :OrderId {#unsigned #size 64} :Int
                }
              }
            }
            """;
        myFixture.addFileToProject("primitives.stvn_d", primitivesContent);

        var eventsContent = """
            {
              :defs {
                :include [ "primitives.stvn_d" ]
              }
            }
            """;
        myFixture.addFileToProject("events.stvn_di", eventsContent);

        var orderBatchContent = """
            {
              :defs {
                :include [ "events.stvn_di" ]
              }
            }
            """;
        myFixture.configureByText("order_batch.stvn_i", orderBatchContent);
        var highlights = myFixture.doHighlighting();

        var includeErrors = highlights.stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
            .filter(h -> h.getDescription() != null && h.getDescription().contains("events.stvn_di"))
            .toList();

        assertEquals("Expected exactly one grouped annotation on include statement", 1, includeErrors.size());
        var errorDesc = includeErrors.get(0).getDescription();
        assertTrue("Expected attribution to transitive primitives.stvn_d", errorDesc.contains("primitives.stvn_d"));

        var quickFixes = myFixture.getAllQuickFixes();
        boolean hasEventsFix = quickFixes.stream()
            .anyMatch(f -> f.getText().contains("events.stvn_di"));
        boolean hasPrimitivesFix = quickFixes.stream()
            .anyMatch(f -> f.getText().contains("primitives.stvn_d"));
        assertTrue("Expected quick-fix to open direct include events.stvn_di", hasEventsFix);
        assertTrue("Expected quick-fix to open transitive include primitives.stvn_d", hasPrimitivesFix);
    }

    /**
     * Verifies that collectInformation flushes unsaved editor documents via saveAllDocuments()
     * and produces valid collected information.
     */
    public void testExternalAnnotatorCollectInformationFlushesDocuments() {
        var file = myFixture.configureByText("dummy.stvn", "{\n  :body 42\n}\n");
        var annotator = new StvnExternalAnnotator();
        var collected = annotator.collectInformation(file);
        assertNotNull("CollectedInfo must not be null", collected);
        assertEquals(file.getText(), collected.text());
    }

    /**
     * Verifies that when an included child module contains an adornment/empty metadata map error
     * (such as {#sizex 64}), the coordinates do not bleed onto parent tokens (such as :package),
     * and the diagnostic pins strictly to the parent :include statement.
     */
    public void testIncludedModuleEmptyMetadataMapDoesNotBleedCoordinatesToPackageEnclosure() {
        var primitivesContent = """
            {
              :defs {
                :package :com/nyse/primitives {
                  :OrderId {#unsigned #size 64} :Int
                  :Int64 {#sizex 64} :Int
                }
              }
            }
            """;
        myFixture.addFileToProject("prim_meta_err.stvn_d", primitivesContent);

        var eventsContent = """
            {
              :defs {
                :include [ "prim_meta_err.stvn_d" ]
                :package :com/nyse/events {
                  :AgencySide :Int
                }
              }
            }
            """;
        var eventsFile = myFixture.configureByText("events_meta_err.stvn_di", eventsContent);
        var highlights = myFixture.doHighlighting();

        // 1. Assert :package :com/nyse/events receives ZERO error squiggles
        int pkgOffset = eventsContent.indexOf(":package :com/nyse/events");
        var pkgRange = new com.intellij.openapi.util.TextRange(pkgOffset, pkgOffset + ":package :com/nyse/events".length());

        for (var highlight : highlights) {
            if (highlight.getSeverity() == HighlightSeverity.ERROR) {
                var hRange = new com.intellij.openapi.util.TextRange(highlight.getStartOffset(), highlight.getEndOffset());
                assertFalse("Parent package enclosure must not receive child error squiggly: " + highlight.getDescription(),
                    hRange.intersects(pkgRange));
            }
        }

        // 2. Assert error pins strictly to the offending :include string literal
        String targetLit = "\"prim_meta_err.stvn_d\"";
        int litStart = eventsContent.indexOf(targetLit);
        int litEnd = litStart + targetLit.length();
        boolean foundPinnedError = false;
        for (var highlight : highlights) {
            if (highlight.getSeverity() == HighlightSeverity.ERROR) {
                if (highlight.getStartOffset() == litStart && highlight.getEndOffset() == litEnd) {
                    foundPinnedError = true;
                    assertTrue("Pinned annotation must identify child include: " + highlight.getDescription(),
                        highlight.getDescription().contains("prim_meta_err.stvn_d"));
                }
            }
        }
        assertTrue("Offending :include string literal must receive pinned child error annotation", foundPinnedError);
    }

    /**
     * Verifies that hover tooltips on :include statements render clean HTML lists with <br/>
     * and &bull; bullet points instead of collapsed run-on paragraphs.
     */
    public void testIncludeTooltipRendersCleanHtmlWithoutRunOnParagraph() {
        var primitivesContent = """
            {
              :defs {
                :package :com/nyse/primitives {
                  :Bad1 :UndefType1
                  :Bad2 :UndefType2
                }
              }
            }
            """;
        myFixture.addFileToProject("html_tooltip_prim.stvn_d", primitivesContent);

        var eventsContent = """
            {
              :defs {
                :include [ "html_tooltip_prim.stvn_d" ]
              }
            }
            """;
        myFixture.configureByText("html_tooltip_events.stvn_di", eventsContent);
        var highlights = myFixture.doHighlighting();

        String tooltipLit = "\"html_tooltip_prim.stvn_d\"";
        int litStart = eventsContent.indexOf(tooltipLit);
        int litEnd = litStart + tooltipLit.length();
        com.intellij.codeInsight.daemon.impl.HighlightInfo pinnedHighlight = null;
        for (var highlight : highlights) {
            if (highlight.getSeverity() == HighlightSeverity.ERROR &&
                highlight.getStartOffset() == litStart && highlight.getEndOffset() == litEnd) {
                pinnedHighlight = highlight;
                break;
            }
        }
        assertNotNull("Include string literal must receive error highlight", pinnedHighlight);
        var tooltip = pinnedHighlight.getToolTip();
        assertNotNull("Highlight must provide rich HTML tooltip", tooltip);
        assertTrue("Tooltip must start with <html> tag: " + tooltip, tooltip.startsWith("<html>"));
        assertTrue("Tooltip must contain HTML line break <br/>: " + tooltip, tooltip.contains("<br/>"));
        assertTrue("Tooltip must contain bullet entity &bull;: " + tooltip, tooltip.contains("&bull;"));
        assertFalse("Tooltip must not contain repeated file prefix per bullet: " + tooltip,
            tooltip.contains("contains compilation errors: &bull; Included file"));
    }

    /**
     * Verifies that when a leaf dependency fails, the root cause structural error is prioritized
     * ahead of secondary cascading undefined type noise in the grouped diagnostics list.
     */
    public void testDeepestFailedDependencyPrioritizedOverCascadingUndefinedTypes() {
        var leafContent = """
            {
              :defs {
                :package :com/nyse/primitives {
                  :OrderId {#unsigned #size 64} :Int
                  :Int64 {#sizex 64} :Int
                }
              }
            }
            """;
        myFixture.addFileToProject("prio_leaf.stvn_d", leafContent);

        var intermediateContent = """
            {
              :defs {
                :include [ "prio_leaf.stvn_d" ]
                :package :com/nyse/events {
                  :ExecReport :Tuple( :OrderId )
                }
              }
            }
            """;
        myFixture.addFileToProject("prio_intermediate.stvn_di", intermediateContent);

        var rootContent = """
            {
              :defs {
                :include [ "prio_intermediate.stvn_di" ]
              }
            }
            """;
        myFixture.configureByText("prio_root.stvn_i", rootContent);
        var highlights = myFixture.doHighlighting();

        String prioLit = "\"prio_intermediate.stvn_di\"";
        int prioLitStart = rootContent.indexOf(prioLit);
        int prioLitEnd = prioLitStart + prioLit.length();
        com.intellij.codeInsight.daemon.impl.HighlightInfo pinnedHighlight = null;
        for (var highlight : highlights) {
            if (highlight.getSeverity() == HighlightSeverity.ERROR &&
                highlight.getStartOffset() == prioLitStart && highlight.getEndOffset() == prioLitEnd) {
                pinnedHighlight = highlight;
                break;
            }
        }
        assertNotNull("Root include string literal must receive error highlight", pinnedHighlight);
        var tooltip = pinnedHighlight.getToolTip();
        assertNotNull("Highlight must provide HTML tooltip", tooltip);

        // Root cause error in leaf (Unrecognized constraint facet #sizex) must appear prominently in tooltip
        int rootCauseIdx = tooltip.indexOf("Unrecognized constraint facet");
        assertTrue("Leaf root cause error must be present in tooltip: " + tooltip, rootCauseIdx >= 0);
        assertTrue("Tooltip must contain unrecognized facet tag: " + tooltip, tooltip.contains("#sizex"));
        assertTrue("Cascading undefined type errors must be collapsed in tooltip: " + tooltip,
            tooltip.contains("secondary cascading undefined type errors suppressed"));
        assertFalse("Cascading undefined type error must not appear as bullet in tooltip: " + tooltip,
            tooltip.contains("&bull; Undefined type: :OrderId"));
    }

    /**
     * Verifies Vector 1: Universal Coordinate Bleed Elimination.
     * When bleed_primitives.stvn_d contains a syntax error on line 11, line 11 of bleed_events.stvn_di
     * must receive zero error squiggles, and the error must pin strictly to :include.
     */
    public void testChildSyntaxErrorDoesNotBleedCoordinatesToParentPackageEnclosure() {
        var primitivesContent = """
            {
              :meta {
                #kind #DEFS
              }
              :defs {
                :package :com/nyse/primitives {
                  :OrderId1 :Int
                  :OrderId2 :Int
                  :OrderId3 :Int
                  :OrderId4 :Int
                  :BadLine {#sizex 64} :Int
                }
              }
            }
            """;
        myFixture.addFileToProject("bleed_primitives.stvn_d", primitivesContent);

        var eventsContent = """
            {
              :meta {
                #kind #DEFS_INCLUDE
              }
              :defs {
                :include [ "bleed_primitives.stvn_d" ]
                :Dummy1 :Int
                :Dummy2 :Int
                :Dummy3 :Int
                :Dummy4 :Int
                :package :com/nyse/events {
                  :AgencySide :Int
                }
              }
            }
            """;
        var eventsFile = myFixture.configureByText("bleed_events.stvn_di", eventsContent);
        var highlights = myFixture.doHighlighting();

        // 1. Negative Assertion: Assert line 11 / :package receives zero error squiggles
        int pkgOffset = eventsContent.indexOf(":package :com/nyse/events");
        var pkgRange = new com.intellij.openapi.util.TextRange(pkgOffset, pkgOffset + ":package :com/nyse/events".length());
        for (var h : highlights) {
            if (h.getSeverity() == HighlightSeverity.ERROR) {
                var hRange = new com.intellij.openapi.util.TextRange(h.getStartOffset(), h.getEndOffset());
                assertFalse("Parent package enclosure must not receive child syntax error: " + h.getDescription(),
                    hRange.intersects(pkgRange));
            }
        }

        // 2. Positive Assertion: Assert error pins strictly to the offending :include string literal
        String bleedLit = "\"bleed_primitives.stvn_d\"";
        int bleedLitStart = eventsContent.indexOf(bleedLit);
        int bleedLitEnd = bleedLitStart + bleedLit.length();
        boolean foundPinnedError = false;
        for (var h : highlights) {
            if (h.getSeverity() == HighlightSeverity.ERROR && h.getStartOffset() == bleedLitStart && h.getEndOffset() == bleedLitEnd) {
                foundPinnedError = true;
                assertTrue("Pinned annotation must identify child include: " + h.getDescription(),
                    h.getDescription().contains("bleed_primitives.stvn_d"));
            }
        }
        assertTrue("Offending :include string literal must receive pinned child syntax error annotation", foundPinnedError);
    }

    /**
     * Verifies Vector 2: Attribution Inversion Elimination.
     * Undefined type :OrderSide in undef_events.stvn_di must attribute to undef_events.stvn_di,
     * not inverted to undef_primitives.stvn_d which declared :OrderSide.
     */
    public void testUndefinedTypeAttributesToConsumerNotDeclarationSite() {
        var primitivesContent = """
            {
              :meta {
                #kind #DEFS
              }
              :defs {
                :package :com/nyse/primitives {
                  :OrderSide :Enum [ #BUY #SELL #CROSS ]
                }
              }
            }
            """;
        myFixture.addFileToProject("undef_primitives.stvn_d", primitivesContent);

        var eventsContent = """
            {
              :meta {
                #kind #DEFS_INCLUDE
              }
              :defs {
                :include [ "undef_primitives.stvn_d" ]
                :package :com/nyse/events {
                  :AgencySide :OrderSide
                }
              }
            }
            """;
        myFixture.addFileToProject("undef_events.stvn_di", eventsContent);

        var rootContent = """
            {
              :meta {
                #kind #BODY_INCLUDE
              }
              :defs {
                :include [ "undef_events.stvn_di" ]
              }
            }
            """;
        myFixture.configureByText("undef_order_batch.stvn_i", rootContent);
        var highlights = myFixture.doHighlighting();

        String undefEventsLit = "\"undef_events.stvn_di\"";
        int undefLitStart = rootContent.indexOf(undefEventsLit);
        int undefLitEnd = undefLitStart + undefEventsLit.length();
        com.intellij.codeInsight.daemon.impl.HighlightInfo pinnedHighlight = null;
        for (var h : highlights) {
            if (h.getSeverity() == HighlightSeverity.ERROR && h.getStartOffset() == undefLitStart && h.getEndOffset() == undefLitEnd) {
                pinnedHighlight = h;
                break;
            }
        }
        assertNotNull("Root include string literal must receive error highlight", pinnedHighlight);
        var tooltip = pinnedHighlight.getToolTip();
        assertNotNull("Highlight must provide HTML tooltip", tooltip);

        // Must NOT attribute :OrderSide to undef_primitives.stvn_d
        assertFalse("Undefined type :OrderSide must not be attributed to undef_primitives.stvn_d: " + tooltip,
            tooltip.contains("[undef_events.stvn_di -> undef_primitives.stvn_d] Undefined type: :OrderSide"));
        assertTrue("Tooltip must contain Undefined type: :OrderSide: " + tooltip,
            tooltip.contains("Undefined type: :OrderSide"));
        assertTrue("Tooltip must attribute error to consumer undef_events.stvn_di: " + tooltip,
            tooltip.contains("undef_events.stvn_di"));
    }

    /**
     * Verifies that unrecognized constraint facets in definitions do not emit spurious
     * ERR_EMPTY_METADATA_BLOCK inspection errors, emitting strictly the single compiler diagnostic
     * ERR_UNRECOGNIZED_METADATA_FACET.
     */
    public void testUnrecognizedFacetEliminatesSpuriousEmptyBlockDiagnostic() {
        var content = """
            {
              :meta {
                #name "primitives"
                #domain "nyse"
                #kind #DEFS
              }
              :defs {
                :Int64 {#sizex 64} :Int
              }
            }
            """;
        myFixture.enableInspections(new StvnMetadataFacetInspection());
        myFixture.configureByText("primitives.stvn_d", content);
        var highlights = myFixture.doHighlighting();
        var errorDescriptions = highlights.stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
            .map(h -> h.getDescription() != null ? h.getDescription() : "")
            .toList();

        assertEquals("Expected strictly single compiler diagnostic for unrecognized facet: " + errorDescriptions,
            1, errorDescriptions.size());
        assertTrue("Expected compiler diagnostic ERR_UNRECOGNIZED_METADATA_FACET: " + errorDescriptions.get(0),
            (errorDescriptions.get(0).contains("Unrecognized metadata facet '#sizex'") || errorDescriptions.get(0).contains("Unrecognized constraint facet '#sizex'"))
            && errorDescriptions.get(0).contains("ERR_UNRECOGNIZED_METADATA_FACET"));
        assertFalse("Spurious ERR_EMPTY_METADATA_BLOCK must be eliminated: " + errorDescriptions,
            errorDescriptions.stream().anyMatch(d -> d.contains("ERR_EMPTY_METADATA_BLOCK")));
    }

    /**
     * Verifies that genuinely empty constraint blocks emit ERR_EMPTY_METADATA_BLOCK with clarified terminology.
     */
    public void testGenuinelyEmptyConstraintBlockReportsDiagnostic() {
        var content = """
            {
              :meta {
                #name "primitives"
                #domain "nyse"
                #kind #DEFS
              }
              :defs {
                :Int64 {} :Int
              }
            }
            """;
        myFixture.enableInspections(new StvnMetadataFacetInspection());
        myFixture.configureByText("primitives.stvn_d", content);
        var highlights = myFixture.doHighlighting();
        var errorDescriptions = highlights.stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
            .map(h -> h.getDescription() != null ? h.getDescription() : "")
            .toList();

        assertTrue("Expected Empty type constraint block diagnostic: " + errorDescriptions,
            errorDescriptions.stream().anyMatch(d -> d.contains("Empty type constraint block is invalid; remove '{}' or specify valid constraint facets [stvn-plugin:E003-ERR_EMPTY_METADATA_BLOCK]")));
    }

    /**
     * Vector 1: Verifies that omitting a root :meta block in a definitions schema (.stvn_d)
     * produces exactly ONE error diagnostic on line 1 '{' and exactly ONE quick-fix,
     * suppressing the external annotator duplicate when the inspection is active.
     */
    public void testMissingMetaProducesSingleDeduplicatedDiagnosticOnLine1() {
        myFixture.enableInspections(new StvnMissingMetaInspection());
        var content = """
            {
              :defs {
                :package :com/example {
                  :MyId :Int
                }
              }
            }
            """;
        myFixture.configureByText("missing_meta_root.stvn_d", content);
        var highlights = myFixture.doHighlighting();

        var lineOneErrors = highlights.stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
            .filter(h -> h.getStartOffset() == 0 || "{".equals(h.getText()))
            .toList();

        assertEquals("Expected exactly one error on line 1 '{'", 1, lineOneErrors.size());
        var desc = lineOneErrors.get(0).getDescription();
        assertTrue("Diagnostic must originate from inspection",
            desc.contains("[stvn-plugin:E031-ERR_DOCUMENT_KIND_MISMATCH]"));

        var actions = myFixture.filterAvailableIntentions("Insert missing root :meta block");
        assertEquals("Expected exactly one quick-fix intention", 1, actions.size());
    }

    /**
     * Vector 2: Verifies that when an included file (.stvn_d) misses :meta,
     * the error is pinned strictly to the :include statement in the active file (.stvn_di)
     * and NEVER leaks onto line 1 '{' of the active file buffer.
     */
    public void testChildMissingMetaDoesNotLeakToParentLineOne() {
        myFixture.enableInspections(new StvnMissingMetaInspection());
        var primitivesContent = """
            {
              :defs {
                :package :com/example {
                  :OrderId :Int
                }
              }
            }
            """;
        myFixture.addFileToProject("child_missing_meta.stvn_d", primitivesContent);

        var eventsContent = """
            {
              :meta {
                #name "events"
                #kind #DEFS_INCLUDE
              }
              :defs {
                :include [ "child_missing_meta.stvn_d" ]
              }
            }
            """;
        myFixture.configureByText("parent_events_v2.stvn_di", eventsContent);
        var highlights = myFixture.doHighlighting();

        // 1. Verify line 1 has zero errors because events.stvn_di has valid :meta
        var lineOneErrors = highlights.stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
            .filter(h -> h.getStartOffset() == 0 || "{".equals(h.getText()))
            .toList();
        assertTrue("Line 1 '{' must receive zero errors", lineOneErrors.isEmpty());

        // 2. Verify offending :include string literal receives the pinned error for child_missing_meta.stvn_d
        String childMissingLit = "\"child_missing_meta.stvn_d\"";
        int childMissingStart = eventsContent.indexOf(childMissingLit);
        int childMissingEnd = childMissingStart + childMissingLit.length();
        var includeErrors = highlights.stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
            .filter(h -> h.getStartOffset() == childMissingStart && h.getEndOffset() == childMissingEnd)
            .toList();
        assertEquals("Expected error pinned to offending :include string literal", 1, includeErrors.size());
        var incDesc = includeErrors.get(0).getDescription();
        assertTrue("Error must cite child_missing_meta.stvn_d", incDesc.contains("child_missing_meta.stvn_d"));
        assertTrue("Error must cite missing :meta", incDesc.contains("Mandatory :meta block missing"));
    }

    /**
     * Vector 3: Verifies that when an included module contains multiple errors (missing :meta
     * and invalid facet), both are collected and rendered cleanly under the direct include tooltip.
     */
    public void testChildMultipleErrorsRenderCleanGroupedIncludeTooltip() {
        myFixture.enableInspections(new StvnMissingMetaInspection());
        var primitivesContent = """
            {
              :meta {
                #name "primitives"
                #kind #BODY
                #sizex 64
              }
              :defs {
                :package :com/example {
                  :OrderId :Int
                }
              }
            }
            """;
        myFixture.addFileToProject("child_multi_err.stvn_d", primitivesContent);

        var eventsContent = """
            {
              :meta {
                #name "events"
                #kind #DEFS_INCLUDE
              }
              :defs {
                :include [ "child_multi_err.stvn_d" ]
              }
            }
            """;
        myFixture.configureByText("parent_events_v3.stvn_di", eventsContent);
        var highlights = myFixture.doHighlighting();

        String multiErrLit = "\"child_multi_err.stvn_d\"";
        int multiErrStart = eventsContent.indexOf(multiErrLit);
        int multiErrEnd = multiErrStart + multiErrLit.length();
        var pinnedHighlight = highlights.stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
            .filter(h -> h.getStartOffset() == multiErrStart && h.getEndOffset() == multiErrEnd)
            .findFirst()
            .orElse(null);

        assertNotNull("Include string literal must receive error highlight", pinnedHighlight);
        var tooltip = pinnedHighlight.getToolTip();
        assertNotNull("Highlight must provide rich HTML tooltip", tooltip);
        assertTrue("Tooltip must have direct file header",
            tooltip.contains("Included file 'child_multi_err.stvn_d' contains compilation errors:"));
        assertTrue("Tooltip must include invalid facet error",
            tooltip.contains("sizex"));
        assertTrue("Tooltip must include document kind mismatch error",
            tooltip.contains("Document kind") && tooltip.contains("does not match file extension"));
    }

    /**
     * Asserts that an unfenced block string receives exactly 1 syntax error annotation pinned
     * strictly to the opening delimiter span, leaving lines 10-11 clean and attaching
     * the ConvertToFencedStringIntentionAction quick-fix.
     */
    public void testUnfencedBlockStringSingleHighlightAndCoordinatePinning() {
        String code = "{\n  :defs {}\n  :type :String\n  :body \"\"\"<caret>\n    Line 1\n    Line 2\n  \"\"\"\n}\n";
        myFixture.configureByText("uhoh_test.stvn", code);
        var highlights = myFixture.doHighlighting();
        var errors = highlights.stream()
            .filter(h -> h.getSeverity().equals(com.intellij.lang.annotation.HighlightSeverity.ERROR))
            .filter(h -> h.getDescription() != null && h.getDescription().contains("Rule STR-04 violation"))
            .toList();
        assertEquals("Must report exactly 1 syntax error squiggle across entire document", 1, errors.size());
        var err = errors.get(0);
        int tripleOffset = code.indexOf("\"\"\"");
        assertEquals("Highlight range must pin strictly to opening fence line including newline (Rule STR-04 § 7.3)",
            new com.intellij.openapi.util.TextRange(tripleOffset, tripleOffset + 4),
            new com.intellij.openapi.util.TextRange(err.getStartOffset(), err.getEndOffset()));

        var fix = myFixture.findSingleIntention("Convert to fenced string '\"\"\"[FENCE]...[FENCE]\"\"\"'");
        assertNotNull("Expected Convert to fenced string quick-fix", fix);
        myFixture.launchAction(fix);
        String expected = "{\n  :defs {}\n  :type :String\n  :body \"\"\"[FENCE]\n    Line 1\n    Line 2\n  [FENCE]\"\"\"\n}\n";
        myFixture.checkResult(expected);
    }

    /**
     * Asserts that example_a.stvn produces exactly 3 error highlights on :defs, :type, and :body
     * with zero cascade on closing brace, zero duplicate tooltips, and correct intention availability.
     */
    public void testExampleABootstrapCoordinatePinningAndIntentions() {
        String code = "{\n  :defs\n  :type\n  :body\n}\n";
        myFixture.configureByText("example_a.stvn", code);
        var highlights = myFixture.doHighlighting();

        var errors = highlights.stream()
            .filter(h -> h.getSeverity().equals(com.intellij.lang.annotation.HighlightSeverity.ERROR))
            .toList();

        assertEquals("Expected exactly 3 syntax errors on incomplete clauses", 3, errors.size());

        int defsStart = code.indexOf(":defs");
        assertEquals(new com.intellij.openapi.util.TextRange(defsStart, defsStart + 5), new com.intellij.openapi.util.TextRange(errors.get(0).getStartOffset(), errors.get(0).getEndOffset()));
        assertTrue(errors.get(0).getDescription().contains("Incomplete ':defs' section"));

        int typeStart = code.indexOf(":type");
        assertEquals(new com.intellij.openapi.util.TextRange(typeStart, typeStart + 5), new com.intellij.openapi.util.TextRange(errors.get(1).getStartOffset(), errors.get(1).getEndOffset()));
        assertTrue(errors.get(1).getDescription().contains("Incomplete ':type' section"));

        int bodyStart = code.indexOf(":body");
        assertEquals(new com.intellij.openapi.util.TextRange(bodyStart, bodyStart + 5), new com.intellij.openapi.util.TextRange(errors.get(2).getStartOffset(), errors.get(2).getEndOffset()));
        assertTrue(errors.get(2).getDescription().contains("Incomplete ':body' section"));

        myFixture.getEditor().getCaretModel().moveToOffset(defsStart);
        assertNotNull(myFixture.findSingleIntention("Insert definition block '{ :Type :String }'"));

        myFixture.getEditor().getCaretModel().moveToOffset(typeStart);
        assertNotNull(myFixture.findSingleIntention("Insert schema type ':String'"));
    }

    /**
     * Asserts that example_b.stvn offers 'Remove redundant :defs {} block'.
     */
    public void testExampleBEmptyDefsInPayloadRemediation() {
        String code = "{\n  :defs {}\n  :type :String\n  :body \"hello\"\n}\n";
        myFixture.configureByText("example_b.stvn", code);
        var highlights = myFixture.doHighlighting();

        var errors = highlights.stream()
            .filter(h -> h.getSeverity().equals(com.intellij.lang.annotation.HighlightSeverity.ERROR))
            .toList();
        assertEquals("Expected exactly 1 error on empty :defs {}", 1, errors.size());
        assertTrue(errors.get(0).getDescription().contains(
            "Empty ':defs {}' section is prohibited; omit ':defs' or declare at least one type or constant definition"
        ));

        myFixture.getEditor().getCaretModel().moveToOffset(code.indexOf("{}"));
        var fix = myFixture.findSingleIntention("Remove empty ':defs {}' section");
        assertNotNull(fix);
        myFixture.launchAction(fix);
        myFixture.checkResult("{\n  :type :String\n  :body \"hello\"\n}\n");
    }

    /**
     * Asserts that line 12 of primitives.stvn_d offers 'Remove redundant facet' on :ShareQuantity
     * inside a scoped package enclosure and cleanly removes '#size 32' without AST deletion errors.
     */
    public void testRemoveRedundantFacetOnShareQuantityInPackage() {
        var text = """
            {
              :meta {
                #name "primitives"
                #kind #DEFS
              }
              :defs {
                :package :com/nyse/primitives {
                  :OrderId        {#unsigned #size 64} :Int
                  :SequenceNumber {#unsigned #size 49} :Int
                  :ShareQuantity  {#unsigned #size 32} :Int
                }
              }
            }
            """;
        myFixture.configureByText("primitives.stvn_d", text);
        var highlights = myFixture.doHighlighting();
        var redundantWarnings = highlights.stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.WARNING)
            .filter(h -> h.getDescription() != null && h.getDescription().contains("facet '#size 32' is redundant"))
            .toList();
        assertFalse("Expected warning W003 on #size 32", redundantWarnings.isEmpty());

        int offset = text.indexOf("#size 32");
        myFixture.getEditor().getCaretModel().moveToOffset(offset);
        var actions = myFixture.filterAvailableIntentions("Remove redundant facet");
        assertFalse("Expected 'Remove redundant facet' quick-fix to be available on #size 32", actions.isEmpty());
        myFixture.launchAction(actions.get(0));

        var result = myFixture.getFile().getText();
        assertTrue("Result must cleanly retain #unsigned and excise #size 32:\n" + result,
            result.contains(":ShareQuantity  {#unsigned } :Int")
            || result.contains(":ShareQuantity  {#unsigned} :Int")
            || result.contains(":ShareQuantity  { #unsigned } :Int"));
        assertFalse("Result must not contain #size 32", result.contains("#size 32"));
    }

    /**
     * Asserts that example_d.stvn infers 0 for :Int body payload.
     */
    public void testExampleDInferredBodyValue() {
        String code = "{\n  :type :Int\n  :body\n}\n";
        myFixture.configureByText("example_d.stvn", code);
        myFixture.doHighlighting();

        myFixture.getEditor().getCaretModel().moveToOffset(code.indexOf(":body"));
        var fix = myFixture.findSingleIntention("Insert default body value");
        assertNotNull(fix);
        myFixture.launchAction(fix);
        myFixture.checkResult("{\n  :type :Int\n  :body 0\n}\n");
    }

    /**
     * Asserts that example_f.stvn_d renders exactly 2 canvas squiggles (root brace '{' and defs braces '{}')
     * with zero ghost errors, zero tooltips stacked, and appropriate intentions attached.
     */
    public void testExampleFZeroWidthGhostErrorRemediation() {
        myFixture.enableInspections(new StvnMissingMetaInspection());
        String code = "{\n  :defs {}\n}\n";
        myFixture.configureByText("example_f.stvn_d", code);
        var highlights = myFixture.doHighlighting();

        var errors = highlights.stream()
            .filter(h -> h.getSeverity().equals(com.intellij.lang.annotation.HighlightSeverity.ERROR))
            .toList();

        assertEquals("Expected exactly 2 canvas error squiggles on example_f.stvn_d", 2, errors.size());

        // First error on root opening brace '{'
        var metaError = errors.get(0);
        assertEquals("Missing meta error must pin to line 1 '{' [0, 1)", new com.intellij.openapi.util.TextRange(0, 1), new com.intellij.openapi.util.TextRange(metaError.getStartOffset(), metaError.getEndOffset()));
        assertTrue(metaError.getDescription().contains("Definitions schema requires root :meta block"));

        // Second error on empty defs braces '{}'
        var defsError = errors.get(1);
        int bracesStart = code.indexOf("{}");
        assertEquals("Empty defs error must pin to '{}' [10, 12)", new com.intellij.openapi.util.TextRange(bracesStart, bracesStart + 2), new com.intellij.openapi.util.TextRange(defsError.getStartOffset(), defsError.getEndOffset()));
        assertTrue(defsError.getDescription().contains(
            "Empty ':defs {}' section is prohibited; definitions schema (.stvn_d) requires at least one type or constant definition"
        ));

        myFixture.getEditor().getCaretModel().moveToOffset(0);
        var metaFix = myFixture.findSingleIntention("Insert missing root :meta block");
        assertNotNull(metaFix);

        myFixture.getEditor().getCaretModel().moveToOffset(bracesStart);
        var defsFix = myFixture.findSingleIntention("Insert type definition ':Type :String'");
        assertNotNull(defsFix);

        // Execute type definition fix
        myFixture.launchAction(defsFix);
        String expected = "{\n  :defs {\n    :Type :String\n  }\n}\n";
        myFixture.checkResult(expected);
    }

    /**
     * Asserts that { :meta :defs :type :body } produces exactly 4 distinct error squiggles
     * pinned strictly to the four keywords, with zero secondary cascade errors on '}' or EOF (§ 7.3.1).
     */
    public void testAcidTestFourClausesProducesExactlyFourErrorsPinned() {
        String code = "{\n  :meta\n  :defs\n  :type\n  :body\n}\n";
        myFixture.configureByText("acid_test.stvn", code);
        var highlights = myFixture.doHighlighting();

        var errors = highlights.stream()
            .filter(h -> h.getSeverity().equals(HighlightSeverity.ERROR))
            .toList();
        assertEquals("Must produce exactly 4 distinct clause errors", 4, errors.size());

        // Verify pinning to :meta
        int metaIdx = code.indexOf(":meta");
        assertEquals(new com.intellij.openapi.util.TextRange(metaIdx, metaIdx + 5),
            new com.intellij.openapi.util.TextRange(errors.get(0).getStartOffset(), errors.get(0).getEndOffset()));
        assertTrue(errors.get(0).getDescription().contains("Incomplete ':meta' section"));

        // Verify pinning to :defs
        int defsIdx = code.indexOf(":defs");
        assertEquals(new com.intellij.openapi.util.TextRange(defsIdx, defsIdx + 5),
            new com.intellij.openapi.util.TextRange(errors.get(1).getStartOffset(), errors.get(1).getEndOffset()));
        assertTrue(errors.get(1).getDescription().contains("Incomplete ':defs' section"));

        // Verify pinning to :type
        int typeIdx = code.indexOf(":type");
        assertEquals(new com.intellij.openapi.util.TextRange(typeIdx, typeIdx + 5),
            new com.intellij.openapi.util.TextRange(errors.get(2).getStartOffset(), errors.get(2).getEndOffset()));
        assertTrue(errors.get(2).getDescription().contains("Incomplete ':type' section"));

        // Verify pinning to :body
        int bodyIdx = code.indexOf(":body");
        assertEquals(new com.intellij.openapi.util.TextRange(bodyIdx, bodyIdx + 5),
            new com.intellij.openapi.util.TextRange(errors.get(3).getStartOffset(), errors.get(3).getEndOffset()));
        assertTrue(errors.get(3).getDescription().contains("Incomplete ':body' section"));
    }

    /**
     * Asserts that example_a.stvn does NOT report ERR_RESERVED_KEYWORD_ON_LHS or 'cannot be aliased' on :type.
     */
    public void testExampleANoSpuriousLhsReservedErrorOnType() {
        myFixture.enableInspections(new StvnLhsReservedTypeInspection());
        String code = "{\n  :defs\n  :type\n  :body\n}\n";
        myFixture.configureByText("example_a.stvn", code);
        var highlights = myFixture.doHighlighting();

        var errors = highlights.stream()
            .filter(h -> h.getSeverity().equals(HighlightSeverity.ERROR))
            .toList();

        for (var err : errors) {
            assertFalse("Must never report ERR_RESERVED_KEYWORD_ON_LHS on :type",
                err.getDescription().contains("ERR_RESERVED_KEYWORD_ON_LHS") ||
                err.getDescription().contains("cannot be aliased"));
        }
    }

    /**
     * Asserts that { :meta {} :defs {} :type :body } highlights both sets of empty '{}'
     * alongside syntax errors on :type and :body.
     */
    public void testEmptyBlocksWithSyntaxErrorsHighlightsBothEmptyBlocksAndSyntaxErrors() {
        String code = "{\n  :meta {}\n  :defs {}\n  :type\n  :body\n}\n";
        myFixture.configureByText("empty_blocks.stvn", code);
        var highlights = myFixture.doHighlighting();

        var errors = highlights.stream()
            .filter(h -> h.getSeverity().equals(HighlightSeverity.ERROR))
            .toList();
        assertEquals("Must report exactly 4 errors simultaneously", 4, errors.size());

        // Verify squiggles pin strictly to '{}'
        int metaBraces = code.indexOf("{}");
        int defsBraces = code.indexOf("{}", metaBraces + 2);
        assertEquals(new com.intellij.openapi.util.TextRange(metaBraces, metaBraces + 2),
            new com.intellij.openapi.util.TextRange(errors.get(0).getStartOffset(), errors.get(0).getEndOffset()));
        assertEquals(new com.intellij.openapi.util.TextRange(defsBraces, defsBraces + 2),
            new com.intellij.openapi.util.TextRange(errors.get(1).getStartOffset(), errors.get(1).getEndOffset()));
    }

    /**
     * Asserts that StvnBootstrapDocumentIntentionAction correctly bootstraps 0-byte documents
     * across all 4 canonical extensions and transforms them into 100% clean non-erred states.
     */
    public void testBootstrapDocumentIntentionOnZeroByteFiles() {
        myFixture.addFileToProject("primitives.common.stvn_d", """
            {
              :meta {
                #name "primitives"
                #domain "common"
                #kind #DEFS
              }
              :defs {
                :Primitive :String
              }
            }
            """);
        myFixture.addFileToProject("models.domain.stvn_di", """
            {
              :meta {
                #name "models"
                #domain "domain"
                #kind #DEFS_INCLUDE
              }
              :defs {
                :Model :String
              }
            }
            """);
        String[] extensions = { "order.stvn", "order.stvn_i", "order.stvn_d", "order.stvn_di" };
        for (var ext : extensions) {
            myFixture.configureByText(ext, "");
            var intention = myFixture.findSingleIntention("Initialize STVN document structure");
            assertNotNull("Intention must be available on 0-byte " + ext, intention);
            myFixture.launchAction(intention);

            // Re-highlight: Result must have ZERO errors
            var highlights = myFixture.doHighlighting();
            var errors = highlights.stream()
                .filter(h -> h.getSeverity().equals(HighlightSeverity.ERROR))
                .toList();
            assertEquals("Bootstrapped document for " + ext + " must compile cleanly with 0 errors", 0, errors.size());
        }
    }

    /**
     * Asserts that invoking the in-place :meta quick-fix on an incomplete clause
     * generates a valid :meta block without duplicating the :meta keyword.
     */
    public void testInPlaceMetaScaffoldingDoesNotDuplicateKeyword() {
        var initial = """
            {
              :meta
              :defs
            }
            """;
        myFixture.configureByText("example_i.stvn_di", initial);
        myFixture.doHighlighting();

        int metaOffset = initial.indexOf(":meta");
        myFixture.getEditor().getCaretModel().moveToOffset(metaOffset + 2);

        var actions = myFixture.filterAvailableIntentions("Insert metadata block");
        assertFalse("Expected in-place metadata block intention action to be available", actions.isEmpty());
        myFixture.launchAction(actions.get(0));

        myFixture.checkResult("""
            {
              :meta {
                #name "example_i"
                #domain "domain"
                #kind #DEFS_INCLUDE
              }
              :defs
            }
            """);
    }

    /**
     * Asserts that bootstrapping a compound file 'order.finance.stvn_d' from 0 bytes
     * inserts #name "order" and #domain "finance", compiling cleanly with 0 errors.
     */
    public void testBootstrapDocumentIntentionOnCompoundStem() {
        myFixture.configureByText("order.finance.stvn_d", "");
        var intention = myFixture.findSingleIntention("Initialize STVN document structure");
        assertNotNull("Intention must be available on 0-byte compound file", intention);
        myFixture.launchAction(intention);

        var text = myFixture.getEditor().getDocument().getText();
        assertTrue("Bootstrapped document must contain #name \"order\":\n" + text, text.contains("#name \"order\""));
        assertTrue("Bootstrapped document must contain #domain \"finance\":\n" + text, text.contains("#domain \"finance\""));

        var highlights = myFixture.doHighlighting();
        var errors = highlights.stream()
            .filter(h -> h.getSeverity().equals(HighlightSeverity.ERROR))
            .toList();
        assertEquals("Bootstrapped compound document must compile cleanly with 0 errors: " + errors, 0, errors.size());
    }

    /**
     * Asserts that an empty (0-byte) project file named 'prelude.stvn_core.stvn_d'
     * emits ERR_RESERVED_DOMAIN_PROHIBITED (E038) in Layer 1 identity ingress
     * without requiring any file content.
     */
    public void testEmptyReservedDomainProjectFileEmitsLayer1Error() {
        var file = myFixture.configureByText("prelude.stvn_core.stvn_d", "");
        var annotator = new StvnExternalAnnotator();
        var collected = annotator.collectInformation(file);
        assertNotNull("CollectedInfo must not be null", collected);
        var result = annotator.doAnnotate(collected);
        assertNotNull("AnnotationResult must not be null", result);
        var e038 = result.diagnostics().stream()
            .filter(d -> d.severity() == DiagnosticSeverity.ERROR
                && d.errorCode().isPresent()
                && DiagnosticBag.ERR_RESERVED_DOMAIN_PROHIBITED.equals(d.errorCode().get()))
            .findFirst();
        assertTrue("Empty prelude.stvn_core.stvn_d must emit ERR_RESERVED_DOMAIN_PROHIBITED in Layer 1", e038.isPresent());

        var wolf = WolfTheProblemSolver.getInstance(getProject());
        if (wolf instanceof MockWolfTheProblemSolver mockWolf) {
            mockWolf.setDelegate(WolfTheProblemSolverImpl.createTestInstance(getProject()));
        }
        try {
            List<Annotation> annotations = com.intellij.openapi.application.ApplicationManager.getApplication().executeOnPooledThread(() ->
                com.intellij.openapi.application.ReadAction.compute(() ->
                    AnnotationSessionImpl.computeWithSession(file, false, annotator, holder -> {
                        ((AnnotationHolderImpl) holder).applyExternalAnnotatorWithContext(file, result);
                        return (AnnotationHolderImpl) holder;
                    })
                )
            ).get(10, java.util.concurrent.TimeUnit.SECONDS);
            assertFalse("Emitted annotations must not be empty", annotations.isEmpty());
            var fileLevelAnnotation = annotations.stream()
                .filter(Annotation::isFileLevelAnnotation)
                .findFirst();
            assertTrue("Emitted annotation on prelude.stvn_core.stvn_d must be marked isFileLevelAnnotation", fileLevelAnnotation.isPresent());
            assertTrue("File-level annotation flag must be true", fileLevelAnnotation.get().isFileLevelAnnotation());
            assertTrue("WolfTheProblemSolver must report prelude.stvn_core.stvn_d as problem file", wolf.isProblemFile(file.getVirtualFile()));
        } catch (Exception e) {
            throw new RuntimeException(e);
        } finally {
            if (wolf instanceof MockWolfTheProblemSolver mockWolf) {
                mockWolf.resetDelegate();
            }
        }
    }

    /**
     * Asserts that 'Bootstrap STVN Document' intention action is suppressed
     * on dead-on-arrival compilation units violating Layer 1 identity invariants.
     */
    public void testBootstrapIntentionSuppressedOnLayer1InvalidFiles() {
        myFixture.configureByText("prelude.stvn_core.stvn_d", "");
        var reservedIntention = myFixture.filterAvailableIntentions("Initialize STVN document structure");
        assertTrue("Bootstrap intention must be unavailable on prelude.stvn_core.stvn_d", reservedIntention.isEmpty());

        myFixture.configureByText("test.stvn_unknown", "");
        var unrecognizedIntention = myFixture.filterAvailableIntentions("Initialize STVN document structure");
        assertTrue("Bootstrap intention must be unavailable on test.stvn_unknown", unrecognizedIntention.isEmpty());
    }

    /**
     * Verifies that a definitions schema (.stvn_d) declaring prohibited :type and :body
     * sections renders two distinct ERROR annotations on :type and :body tokens.
     */
    public void testDefinitionsSchemaWithIllegalTypeAndBodyRendersTwoErrors() {
        myFixture.enableInspections(new StvnMissingMetaInspection());
        var content = """
            {
              :meta {
                #name "defs_with_type_and_body"
                #kind #DEFS
              }
              :defs {
                :Port :Int
              }
              :type :Port
              :body 8080
            }
            """;
        myFixture.configureByText("defs_with_type_and_body.stvn_d", content);
        var highlights = myFixture.doHighlighting();

        var typeErrors = highlights.stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
            .filter(h -> h.getDescription() != null && h.getDescription().contains("cannot declare ':type'"))
            .toList();
        assertEquals("Expected exactly one error on illegal :type section", 1, typeErrors.size());
        int expectedTypeStart = content.indexOf(":type :Port");
        assertEquals(expectedTypeStart, typeErrors.get(0).getStartOffset());

        var bodyErrors = highlights.stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
            .filter(h -> h.getDescription() != null && h.getDescription().contains("cannot declare ':body'"))
            .toList();
        assertEquals("Expected exactly one error on illegal :body section", 1, bodyErrors.size());
        int expectedBodyStart = content.indexOf(":body 8080");
        assertEquals(expectedBodyStart, bodyErrors.get(0).getStartOffset());
    }

    /**
     * Verifies that invoking RemoveIllegalStructuralSectionQuickFix on :type cleanly excises
     * the prohibited :type section and normalizes whitespace without breaking document syntax.
     */
    public void testRemoveIllegalTypeSectionQuickFixCleanlyExcisesType() {
        myFixture.enableInspections(new StvnMissingMetaInspection());
        var content = """
            {
              :meta {
                #name "defs_with_type"
                #kind #DEFS
              }
              :defs {
                :Port :Int
              }
              :type :Port
            }
            """;
        myFixture.configureByText("defs_with_type.stvn_d", content);
        myFixture.doHighlighting();

        int typeOffset = content.indexOf(":type");
        myFixture.getEditor().getCaretModel().moveToOffset(typeOffset);

        var actions = myFixture.filterAvailableIntentions("Remove illegal section ':type'");
        assertEquals("Expected quick-fix action to be available on :type", 1, actions.size());
        myFixture.launchAction(actions.get(0));

        var updatedText = myFixture.getFile().getText();
        assertFalse("Document must no longer contain ':type'", updatedText.contains(":type"));
        assertFalse("Document must no longer contain ':Port' outside :defs", updatedText.contains(":type :Port"));
        assertTrue("Document must retain valid :defs block", updatedText.contains(":Port :Int"));
    }

    /**
     * Verifies that invoking RemoveIllegalStructuralSectionQuickFix on :body cleanly excises
     * the prohibited :body section and normalizes whitespace.
     */
    public void testRemoveIllegalBodySectionQuickFixCleanlyExcisesBody() {
        myFixture.enableInspections(new StvnMissingMetaInspection());
        var content = """
            {
              :meta {
                #name "defs_with_body"
                #kind #DEFS
              }
              :defs {
                :Port :Int
              }
              :body 8080
            }
            """;
        myFixture.configureByText("defs_with_body.stvn_d", content);
        myFixture.doHighlighting();

        int bodyOffset = content.indexOf(":body");
        myFixture.getEditor().getCaretModel().moveToOffset(bodyOffset);

        var actions = myFixture.filterAvailableIntentions("Remove illegal section ':body'");
        assertEquals("Expected quick-fix action to be available on :body", 1, actions.size());
        myFixture.launchAction(actions.get(0));

        var updatedText = myFixture.getFile().getText();
        assertFalse("Document must no longer contain ':body'", updatedText.contains(":body"));
        assertFalse("Document must no longer contain '8080'", updatedText.contains("8080"));
        assertTrue("Document must retain valid :defs block", updatedText.contains(":Port :Int"));
    }

    /**
     * Verifies that StvnExternalAnnotator suppresses compiler tab diagnostics
     * in user documents (Invariant 10) to give primacy to StvnTabCharacterInspection.
     */
    public void testIsDiagnosticSuppressedReturnsTrueForUserDocumentTab() {
        myFixture.enableInspections(new StvnTabCharacterInspection());
        var annotator = new StvnExternalAnnotator();
        var file = myFixture.configureByText("user_doc.stvn", "{\n\t:type :Int\n  :body 42\n}");
        var diag = new StvnDiagnostic(
            "Tab character ('\\t', U+0009) is strictly forbidden in STVN syntax outside fenced string literals",
            DiagnosticSeverity.ERROR,
            2, 0, 2, 3,
            null,
            java.util.Optional.of(DiagnosticBag.ERR_TAB_CHARACTER_FORBIDDEN)
        );
        assertTrue("Tab diagnostic must be suppressed on user document buffers under Invariant 10",
            annotator.isDiagnosticSuppressed(file, diag));
    }

    /**
     * Verifies that StvnExternalAnnotator preserves compiler tab diagnostics
     * in shared fixture files to satisfy contract test assertions.
     */
    public void testIsDiagnosticSuppressedReturnsFalseForSharedFixtureTab() {
        var annotator = new StvnExternalAnnotator();
        var file = myFixture.addFileToProject("shared-fixtures/syntax/invalid/lexical/tab_character_indent_disallowed.stvn", "{\n\t:type :Int\n  :body 42\n}");
        var diag = new StvnDiagnostic(
            "Tab character ('\\t', U+0009) is strictly forbidden in STVN syntax outside fenced string literals",
            DiagnosticSeverity.ERROR,
            2, 0, 2, 3,
            null,
            java.util.Optional.of(DiagnosticBag.ERR_TAB_CHARACTER_FORBIDDEN)
        );
        assertFalse("Tab diagnostic must not be suppressed on shared fixture files",
            annotator.isDiagnosticSuppressed(file, diag));
    }

    /**
     * Verifies ESC-CORE-02 upstream syntax-cascade suppression:
     * When a document contains a tab lexical error, the compiler emits ERR_TAB_CHARACTER_FORBIDDEN (E001)
     * and emits zero secondary cascading ERR_DOCUMENT_KIND_MISMATCH (E031) diagnostics.
     */
    public void testIsDiagnosticSuppressedSuppressesSecondaryCascadeOnRootBrace() {
        var annotator = new StvnExternalAnnotator();
        var file = myFixture.configureByText("cascade.stvn", "{\n  :type :String\t\n  :body \"sample\"\n}");
        var collected = annotator.collectInformation(file);
        assertNotNull(collected);
        var result = annotator.doAnnotate(collected);
        assertNotNull(result);

        boolean hasTabError = result.diagnostics().stream()
            .anyMatch(d -> d.symbolicId().filter(DiagnosticBag.ERR_TAB_CHARACTER_FORBIDDEN::equals).isPresent()
                || d.canonicalCode().filter("E001"::equals).isPresent()
                || d.errorCode().filter(DiagnosticBag.ERR_TAB_CHARACTER_FORBIDDEN::equals).isPresent());
        assertTrue("Compiler must emit primary ERR_TAB_CHARACTER_FORBIDDEN (E001) on tab character", hasTabError);

        var kindMismatchOpt = result.diagnostics().stream()
            .filter(d -> d.symbolicId().filter(DiagnosticBag.ERR_DOCUMENT_KIND_MISMATCH::equals).isPresent()
                || d.canonicalCode().filter("E031"::equals).isPresent()
                || d.errorCode().filter(DiagnosticBag.ERR_DOCUMENT_KIND_MISMATCH::equals).isPresent()
                || d.message().contains("Mandatory ':type' and ':body' sections missing"))
            .findFirst();
        assertTrue("ESC-CORE-02: Compiler must emit zero cascading ERR_DOCUMENT_KIND_MISMATCH (E031) on Pass 1 tab syntax error, got: " + result.diagnostics(),
            kindMismatchOpt.isEmpty());
    }

    /**
     * Verifies ESC-CORE-01 cross-file diagnostic provenance via diag.sourcePath() when child error offsets
     * collide numerically with valid tokens in the active parent buffer.
     */
    public void testCrossFileIncludeDiagnosticWithChildOffsetCollisionPinsStrictlyToIncludePath() {
        var childContent = """
            {
              :meta {
                #name "ledger_types"
                #domain "billing"
                #kind #DEFS
              }
              :defs {
                :InvalidPort { #unsigned #minExcl 0 } :Int
              }
            }
            """;
        myFixture.addFileToProject("ledger_types.billing.stvn_d", childContent);

        var parentContent = """
            {
              :meta {
                #name "invoice_batch"
                #domain "billing"
                #kind #BODY_INCLUDE
              }
              :defs {
                :BatchCode { #minSize 3 #maxSize 16 } :String
                :include [ "ledger_types.billing.stvn_d" ]
              }
              :type :BatchCode
              :body "INV-2026-001"
            }
            """;
        myFixture.configureByText("invoice_batch.billing.stvn_i", parentContent);
        var highlights = myFixture.doHighlighting();
        var errors = highlights.stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
            .toList();

        assertEquals("Expected exactly 1 error pinned to the offending :include string literal, got: " + errors, 1, errors.size());
        String ledgerLit = "\"ledger_types.billing.stvn_d\"";
        int litStart = parentContent.indexOf(ledgerLit);
        int litEnd = litStart + ledgerLit.length();
        var err = errors.get(0);
        assertEquals("Cross-file error must start on offending :include string literal", litStart, err.getStartOffset());
        assertEquals("Cross-file error must end at closing quote of offending :include string literal", litEnd, err.getEndOffset());
        assertTrue("Cross-file error description must attribute child file: " + err.getDescription(),
            err.getDescription() != null && err.getDescription().contains("ledger_types.billing.stvn_d"));

        int batchCodeStart = parentContent.indexOf(":BatchCode");
        int batchCodeEnd = parentContent.indexOf("\n", batchCodeStart);
        assertFalse("Valid sibling :BatchCode declaration in parent must have 0 overlapping errors",
            new com.intellij.openapi.util.TextRange(err.getStartOffset(), err.getEndOffset())
                .intersects(batchCodeStart, batchCodeEnd));
    }

    /**
     * Anti-tautological container isolation test (§ 11.1):
     * Asserts that an integer overflow at tuple slot K=2 highlights strictly element K=2,
     * leaves preceding valid siblings K=0 and K=1 with 0 errors, and leaves parent '(' and ')' delimiters with 0 errors.
     */
    public void testAntiTautologicalTupleSiblingAndDelimiterIsolationOnElementOverflow() {
        var docContent = """
            {
              :meta {
                #name "telemetry_packet"
                #domain "net"
                #kind #BODY
              }
              :defs {
                :NodeName { #minSize 1 #maxSize 32 } :String
                :SequenceNo { #unsigned #size 32 } :Int
                :TcpPort { #unsigned #size 16 #minIncl 1 } :Int
                :Packet :Tuple( :NodeName :SequenceNo :TcpPort )
              }
              :type :Packet
              :body ( "edge-gateway-01" 4096 70000 )
            }
            """;
        myFixture.configureByText("telemetry_packet.net.stvn", docContent);
        var highlights = myFixture.doHighlighting();
        var errors = highlights.stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
            .toList();

        assertEquals("Expected exactly 1 error on overflowing tuple element K=2 ('70000'), got: " + errors, 1, errors.size());

        int bodyIdx = docContent.indexOf(":body");
        int openParenIdx = docContent.indexOf("(", bodyIdx);
        int closeParenIdx = docContent.indexOf(")", openParenIdx);
        int sib0Start = docContent.indexOf("\"edge-gateway-01\"", openParenIdx);
        int sib0End = sib0Start + "\"edge-gateway-01\"".length();
        int sib1Start = docContent.indexOf("4096", sib0End);
        int sib1End = sib1Start + "4096".length();
        int badStart = docContent.indexOf("70000", sib1End);
        int badEnd = badStart + "70000".length();

        var err = errors.get(0);
        assertEquals("Offending element K=2 start offset must match '70000'", badStart, err.getStartOffset());
        assertEquals("Offending element K=2 end offset must match '70000'", badEnd, err.getEndOffset());

        var errRange = new com.intellij.openapi.util.TextRange(err.getStartOffset(), err.getEndOffset());
        assertFalse("Valid sibling K=0 must have 0 overlapping errors", errRange.intersectsStrict(sib0Start, sib0End));
        assertFalse("Valid sibling K=1 must have 0 overlapping errors", errRange.intersectsStrict(sib1Start, sib1End));
        assertFalse("Opening tuple delimiter '(' must have 0 error highlights", errRange.contains(openParenIdx));
        assertFalse("Closing tuple delimiter ')' must have 0 error highlights", errRange.contains(closeParenIdx));
    }

    /**
     * Verifies that generic substring 'invalid' does not disable tab suppression on user documents.
     */
    public void testIsDiagnosticSuppressedPreservesSuppressionOnUserPathWithInvalidSubstring() {
        myFixture.enableInspections(new StvnTabCharacterInspection());
        var annotator = new StvnExternalAnnotator();
        var file = myFixture.configureByText("tab_character.stvn", "{\n\t:type :Int\n  :body 42\n}");
        var diag = new StvnDiagnostic(
            "Tab character ('\\t', U+0009) is strictly forbidden in STVN syntax outside fenced string literals",
            DiagnosticSeverity.ERROR,
            2, 0, 2, 3,
            null,
            java.util.Optional.of(DiagnosticBag.ERR_TAB_CHARACTER_FORBIDDEN)
        );
        assertTrue("Tab diagnostic must be suppressed on tab_character.stvn user document",
            annotator.isDiagnosticSuppressed(file, diag));
    }

    /**
     * Verifies Strict Diagnostic Source Path Pinning (§ 7.3):
     * In-editor syntax errors on type definitions on line 10 must remain pinned to line 10
     * and must never produce error annotations or popups on sibling :include statements on line 8.
     */
    public void testActiveFileSyntaxErrorDoesNotPinToSiblingInclude() {
        var childContent = """
            {
              :meta {
                #name "child"
                #domain "common"
                #kind #DEFS
              }
              :defs {
                :ValidType :String
              }
            }
            """;
        myFixture.addFileToProject("child.common.stvn_d", childContent);

        var parentContent = """
            {
              :meta {
                #name "parent"
                #domain "test"
                #kind #DEFS_INCLUDE
              }
              :defs {
                :include [ "child.common.stvn_d" ]
                :GoodType :String
                :BrokenType { #minSize } :String
              }
            }
            """;
        var parentFile = myFixture.configureByText("parent.test.stvn_di", parentContent);

        var highlights = myFixture.doHighlighting();

        int includeOffset = parentContent.indexOf(":include");
        int brokenTypeOffset = parentContent.indexOf(":BrokenType");

        // 1. Line 8 :include must receive ZERO error annotations
        for (var highlight : highlights) {
            if (highlight.getSeverity() == HighlightSeverity.ERROR) {
                var range = new com.intellij.openapi.util.TextRange(highlight.getStartOffset(), highlight.getEndOffset());
                assertFalse("Include statement on line 8 must NOT receive error highlight for active file syntax error: " + highlight.getDescription(),
                    range.contains(includeOffset));
            }
        }

        // 2. Line 10 :BrokenType must receive the error highlight
        boolean brokenTypeHighlighted = highlights.stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
            .anyMatch(h -> h.getStartOffset() >= brokenTypeOffset && h.getStartOffset() <= brokenTypeOffset + 35);
        assertTrue("Syntax error on line 10 must remain pinned to :BrokenType line", brokenTypeHighlighted);
    }

    /**
     * Verifies anti-tautological sibling isolation on the 3-tuple {@code date_time.stvn} matrix:
     * Tuple 1 receives 0 error highlights, while all 6 invalid literals in Tuples 2 and 3
     * (including both {@code {#zoned} :DateTime} slots on lines 19 and 25) receive exact red error highlights.
     */
    public void testDateTimeTripartiteThreeTupleSiblingIsolationAndUnsuppressedE019() {
        var content = """
            {
              :defs {
                :DateTimes :Tuple (
                  {#offset} :DateTime
                  {#zoned} :DateTime
                  {#audited} :DateTime
                )
              }
              :type { #maxSize 4096 } :Seq(:DateTimes)
              :body [
                (
                  "2026-09-12T15:30:00.001-04:00"
                  "2026-09-12T15:30:00.002[America/New_York]"
                  "2026-09-12T15:30:00.003-04:00[America/New_York]"
                )

                (
                  "2026-09-12T15:30:00.004-04:00[America/New_York]"
                  "2026-09-12T15:30:00.005-04:00"
                  "2026-09-12T15:30:00.006[America/New_York]"
                )

                (
                  "2026-09-12T15:30:00.007[America/New_York]"
                  "2026-09-12T15:30:00.008-04:00[America/New_York]"
                  "2026-09-12T15:30:00.009-04:00"
                )
              ]
            }
            """;
        myFixture.configureByText("date_time.stvn", content);
        myFixture.enableInspections(new StvnTemporalModeInspection());

        var document = myFixture.getEditor().getDocument();
        assertEquals(19, document.getLineNumber(content.indexOf("\"2026-09-12T15:30:00.005-04:00\"")) + 1);
        assertEquals(25, document.getLineNumber(content.indexOf("\"2026-09-12T15:30:00.008-04:00[America/New_York]\"")) + 1);

        var errors = myFixture.doHighlighting().stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
            .toList();

        assertEquals("Expected all 6 invalid literals in Tuples 2 and 3 to render ERROR highlights: " + errors, 6, errors.size());

        var validLiterals = List.of(
            "\"2026-09-12T15:30:00.001-04:00\"",
            "\"2026-09-12T15:30:00.002[America/New_York]\"",
            "\"2026-09-12T15:30:00.003-04:00[America/New_York]\""
        );
        for (var validLit : validLiterals) {
            int start = content.indexOf(validLit);
            int end = start + validLit.length();
            boolean overlapsError = errors.stream()
                .anyMatch(h -> h.getStartOffset() < end && h.getEndOffset() > start);
            assertFalse("Valid Tuple 1 literal must have 0 error highlights: " + validLit, overlapsError);
        }

        var invalidExpectations = List.of(
            List.of("\"2026-09-12T15:30:00.004-04:00[America/New_York]\"", "Invalid { #offset } :DateTime literal: IANA time zone brackets '[...]' are prohibited"),
            List.of("\"2026-09-12T15:30:00.005-04:00\"", "Invalid { #zoned } :DateTime literal: UTC offset ('Z' or '±HH:mm') is prohibited and missing required IANA time zone '[Region/City]'"),
            List.of("\"2026-09-12T15:30:00.006[America/New_York]\"", "Invalid { #audited } :DateTime literal: missing required UTC offset ('Z' or '±HH:mm')"),
            List.of("\"2026-09-12T15:30:00.007[America/New_York]\"", "Invalid { #offset } :DateTime literal: IANA time zone brackets '[...]' are prohibited and missing required UTC offset ('Z' or '±HH:mm')"),
            List.of("\"2026-09-12T15:30:00.008-04:00[America/New_York]\"", "Invalid { #zoned } :DateTime literal: UTC offset ('Z' or '±HH:mm') is prohibited"),
            List.of("\"2026-09-12T15:30:00.009-04:00\"", "Invalid { #audited } :DateTime literal: missing required IANA time zone '[Region/City]'")
        );
        for (var entry : invalidExpectations) {
            String literal = entry.get(0);
            String expectedMsg = entry.get(1);
            int start = content.indexOf(literal);
            int end = start + literal.length();
            var match = errors.stream()
                .filter(h -> h.getStartOffset() == start && h.getEndOffset() == end)
                .findFirst();
            assertTrue("Expected exact error highlight pinned to " + literal + ", found: " + errors, match.isPresent());
            assertTrue("Expected unified 3-part message '" + expectedMsg + "', got: " + match.get().getDescription(),
                match.get().getDescription() != null && match.get().getDescription().contains(expectedMsg));
        }
    }

    public void testSharedTypesForwardReferencedConstRendersTwoE040ErrorsAndQuickFixes() {
        myFixture.enableInspections(new StvnRedundantFacetOverrideInspection(), new StvnMetadataFacetInspection());
        var code = """
            {
              :meta {
                #name "shared_types"
                #domain "core_test"
                #kind #DEFS_INCLUDE
              }
              :defs {
                :package :com/acme/gauntlet/common {
                  :SubPort { #unsigned #size 16 #minIncl 2 } :ServicePort
                  #DEFAULT_PORT { #unsigned #size 16 #minIncl 1 } :ServicePort 8080
                  :ServicePort { #unsigned #size 16 #minIncl 1 } :Int
                }
              }
            }
            """;
        var psiFile = myFixture.configureByText("shared_types.core_test.stvn_di", code);
        var highlights = myFixture.doHighlighting();
        var errors = highlights.stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
            .toList();

        assertEquals("Expected 2 E040 errors on :SubPort and 1 Law 2 E008 error on #DEFAULT_PORT: " + errors, 3, errors.size());

        var docText = psiFile.getText();
        var subPortIdx = docText.indexOf(":SubPort");
        var unsignedStart = docText.indexOf("#unsigned", subPortIdx);
        var unsignedEnd = unsignedStart + "#unsigned".length();
        var sizeStart = docText.indexOf("#size 16", subPortIdx);
        var sizeEnd = sizeStart + "#size 16".length();

        assertTrue("Expected E040 error pinned to #unsigned on :SubPort",
            errors.stream().anyMatch(e -> e.getStartOffset() == unsignedStart && e.getEndOffset() == unsignedEnd
                && e.getDescription() != null && e.getDescription().contains("NON_OVERRIDABLE_FACET")));
        assertTrue("Expected E040 error pinned to #size 16 on :SubPort",
            errors.stream().anyMatch(e -> e.getStartOffset() == sizeStart && e.getEndOffset() == sizeEnd
                && e.getDescription() != null && e.getDescription().contains("NON_OVERRIDABLE_FACET")));
        assertTrue("Expected Law 2 E008 error on #DEFAULT_PORT",
            errors.stream().anyMatch(e -> e.getDescription() != null
                && e.getDescription().contains("ERR_INLINE_CONST_SCHEMA_PROHIBITED")));

        // Invoke RemoveRedundantFacetQuickFix on :SubPort #unsigned and #size 16, plus Use existing nominal type on #DEFAULT_PORT
        myFixture.getEditor().getCaretModel().moveToOffset(unsignedStart + 2);
        var fixUnsigned = myFixture.findSingleIntention("Remove non-overridable facet '#unsigned'");
        myFixture.launchAction(fixUnsigned);

        var updatedText = myFixture.getEditor().getDocument().getText();
        var newSizeStart = updatedText.indexOf("#size 16", updatedText.indexOf(":SubPort"));
        myFixture.getEditor().getCaretModel().moveToOffset(newSizeStart + 2);
        myFixture.doHighlighting();
        var fixSize = myFixture.findSingleIntention("Remove non-overridable facet '#size 16'");
        myFixture.launchAction(fixSize);

        var afterSubPortText = myFixture.getEditor().getDocument().getText();
        var defaultPortMetaStart = afterSubPortText.indexOf("{ #unsigned", afterSubPortText.indexOf("#DEFAULT_PORT"));
        myFixture.getEditor().getCaretModel().moveToOffset(defaultPortMetaStart + 2);
        myFixture.doHighlighting();
        var useNominal = myFixture.findSingleIntention("Use existing nominal type ':ServicePort'");
        myFixture.launchAction(useNominal);

        myFixture.checkResult("""
            {
              :meta {
                #name "shared_types"
                #domain "core_test"
                #kind #DEFS_INCLUDE
              }
              :defs {
                :package :com/acme/gauntlet/common {
                  :SubPort { #minIncl 2 } :ServicePort
                  #DEFAULT_PORT :ServicePort 8080
                  :ServicePort { #unsigned #size 16 #minIncl 1 } :Int
                }
              }
            }
            """);
    }

    public void testGauntletTemporalFloatAndSubsetsCompositeFaultIsolation() {
        myFixture.enableInspections(
            new StvnMetadataFacetInspection(),
            new StvnTemporalModeInspection(),
            new StvnDiscreteIntervalInspection(),
            new StvnStringCardinalityInspection()
        );
        var code = """
            {
              :meta {
                #name "gauntlet_temporal_float_and_subsets"
                #domain "core_test"
                #kind #BODY_INCLUDE
              }
              :defs {
                :OffsetTs { #ms #offset } :DateTime
                :ZonedTs { #ms #zoned } :DateTime
                :AuditedDualTs { #us #offset #zoned #audited } :DateTime
                :EpochSec { #s } :TimeEpoch
                :ExactPrice { #exact } :Float
                :EventRow :Tuple(:OffsetTs :ZonedTs :AuditedDualTs :EpochSec :ExactPrice)
              }
              :type :Seq(:EventRow)
              :body [
                (
                  "2026-03-29T12:00:00Z"
                  "2026-03-29T08:00:00[America/New_York]"
                  "2026-03-29T08:00:00-04:00[America/New_York]"
                  1774785600
                  19.95
                )
                (
                  "2026-03-29T12:00:00Z"
                  "2026-03-29T08:00:00[America/New_York]"
                  "2026-03-29T08:00:00-04:00[America/New_York]"
                  1774785600
                  100
                )
              ]
            }
            """;
        myFixture.configureByText("gauntlet_temporal_float_and_subsets.core_test.stvn_i", code);
        var highlights = myFixture.doHighlighting();
        var errors = highlights.stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
            .toList();

        // 1. Verify #ms on :OffsetTs and :ZonedTs and #us on :AuditedDualTs are flagged as inapplicable with ERRORS_ATTRIBUTES (wavy squiggly underline, not WRONG_REF)
        int offsetMs = code.indexOf("#ms", code.indexOf(":OffsetTs"));
        int zonedMs = code.indexOf("#ms", code.indexOf(":ZonedTs"));
        int auditedUs = code.indexOf("#us", code.indexOf(":AuditedDualTs"));
        assertTrue("Expected ERRORS_ATTRIBUTES (wavy squiggly, not WRONG_REF) on #ms in :OffsetTs",
            errors.stream().anyMatch(e -> e.getStartOffset() == offsetMs
                && "#ms".equals(e.getText())
                && e.type != HighlightInfoType.WRONG_REF
                && CodeInsightColors.ERRORS_ATTRIBUTES.equals(e.type.getAttributesKey())));
        assertTrue("Expected ERRORS_ATTRIBUTES (wavy squiggly, not WRONG_REF) on #ms in :ZonedTs",
            errors.stream().anyMatch(e -> e.getStartOffset() == zonedMs
                && "#ms".equals(e.getText())
                && e.type != HighlightInfoType.WRONG_REF
                && CodeInsightColors.ERRORS_ATTRIBUTES.equals(e.type.getAttributesKey())));
        assertTrue("Expected ERRORS_ATTRIBUTES (wavy squiggly, not WRONG_REF) on #us in :AuditedDualTs",
            errors.stream().anyMatch(e -> e.getStartOffset() == auditedUs
                && "#us".equals(e.getText())
                && e.type != HighlightInfoType.WRONG_REF
                && CodeInsightColors.ERRORS_ATTRIBUTES.equals(e.type.getAttributesKey())));

        // 2. Verify 2nd+ conflicting mode facets (#zoned and #audited) on :AuditedDualTs are flagged as mutually exclusive while 1st (#offset) is preserved
        int auditedIdx = code.indexOf(":AuditedDualTs");
        int auditedOffset = code.indexOf("#offset", auditedIdx);
        int auditedZoned = code.indexOf("#zoned", auditedIdx);
        int auditedAudited = code.indexOf("#audited", auditedIdx);
        assertTrue("First mode facet #offset (i == 0) in :AuditedDualTs must not receive an error",
            errors.stream().noneMatch(e -> e.getStartOffset() == auditedOffset && "#offset".equals(e.getText())));
        assertTrue("Expected mutual exclusivity error on #zoned in :AuditedDualTs",
            errors.stream().anyMatch(e -> e.getStartOffset() == auditedZoned && "#zoned".equals(e.getText())));
        assertTrue("Expected mutual exclusivity error on #audited in :AuditedDualTs",
            errors.stream().anyMatch(e -> e.getStartOffset() == auditedAudited && "#audited".equals(e.getText())));

        // 3. Verify per-slot composite fault isolation: Slot 4 ('100' for :ExactPrice) in Row 1 is flagged with E028
        int int100Offset = code.lastIndexOf("100");
        assertTrue("Expected E028 type mismatch error on '100' in healthy Slot 4 (:ExactPrice), errors: " + errors,
            errors.stream().anyMatch(e -> e.getStartOffset() == int100Offset
                && "100".equals(e.getText())
                && e.getDescription() != null
                && e.getDescription().contains("Type mismatch: expected scalar :Float, found scalar :Int literal '100'")
                && e.getDescription().contains("ERR_TYPE_MISMATCH")));
    }

    public void testGauntletBoundsAndCrossHopRendersE040WithRemoveNonOverridableFixAndValidatesHealthyTupleSlot() {
        myFixture.enableInspections(
            new StvnMetadataFacetInspection(),
            new StvnTemporalModeInspection(),
            new StvnDiscreteIntervalInspection(),
            new StvnStringCardinalityInspection(),
            new StvnFencedStringInspection(),
            new StvnRedundantFacetOverrideInspection()
        );
        var code = """
            {
              :meta {
                #name "gauntlet_bounds_and_crosshop"
                #domain "core_test"
                #kind #BODY_INCLUDE
              }
              :defs {
                // 1. Cross-Hop Temporal Mode Conflict (Parent is #offset, Child tries #zoned -> Expect E008 / E040 error!)
                :BaseOffsetTs { #offset } :DateTime
                :ConflictingChildTs { #zoned } :BaseOffsetTs

                // 2. Inverted :DateTime ISO-8601 Bounds (minIncl > maxExcl -> Expect E011 inverted range error!)
                :InvertedWindow {
                  #offset
                  #minIncl "2026-12-31T23:59:59Z"
                  #maxExcl "2026-01-01T00:00:00Z"
                } :DateTime

                // 3. Inverted :String Lexicographical Bounds (minIncl "z" > maxExcl "a" -> Expect E011 inverted range error!)
                :InvertedLex { #minSize 1 #maxSize 16 #minIncl "zebra" #maxExcl "alpha" } :String

                // 4. Prohibited #size on :String TypeDefinition (Expect E012 + Alt+Enter Convert #size to #minSize/#maxSize!)
                :FixedCode { #size 8 } :String

                // 5. Incompatible Facet Argument Value Type (#minIncl integer on :DateTime -> Expect E009!)
                :BadArgType { #offset #minIncl 12345 } :DateTime

                // 6. Valid #preserveIndent #TRUE + #regex emits 0 errors; malformed #regex pattern emits ERR_INVALID_REGEX
                :ValidFencedRegex {
                  #maxSize 256
                  #preserveIndent #TRUE
                  #regex "^[a-z]+$"
                } :String
                :IllegalFencedRegex {
                  #maxSize 256
                  #preserveIndent #TRUE
                  #regex "[unclosed"
                } :String

                // 7. Healthy Sibling Slot in Tuple alongside 6 Broken Schemas Above
                :HealthyPort { #unsigned #size 16 #minIncl 1 #maxExcl 65535 } :Int

                :CompositeRow :Tuple(
                  :BaseOffsetTs
                  :HealthyPort
                )
              }

              :type :CompositeRow

              :body (
                "2026-11-03T14:00:00Z"
                // Expect E012 out-of-bounds error on 70000 (> 65535) even with errors in :defs above!
                70000
              )
            }
            """;
        myFixture.configureByText("gauntlet_bounds_and_crosshop.core_test.stvn_i", code);
        var highlights = myFixture.doHighlighting();
        var errors = highlights.stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
            .toList();

        // 1. Assert :ConflictingChildTs { #zoned } :BaseOffsetTs emits E040 with locked ancestor message
        int conflictingIdx = code.indexOf(":ConflictingChildTs");
        int zonedStart = code.indexOf("#zoned", conflictingIdx);
        int zonedEnd = zonedStart + "#zoned".length();
        assertTrue("Expected E040 error pinned to #zoned on :ConflictingChildTs, got: " + errors,
            errors.stream().anyMatch(e -> e.getStartOffset() == zonedStart
                && e.getEndOffset() == zonedEnd
                && e.getDescription() != null
                && e.getDescription().contains("NON_OVERRIDABLE_FACET")
                && e.getDescription().contains("temporal mode is already locked as '#offset' by ancestor :BaseOffsetTs and cannot be overridden")));

        // 2. Assert #zoned offers "Remove non-overridable facet '#zoned'" and does NOT offer "Keep only '#zoned'"
        myFixture.getEditor().getCaretModel().moveToOffset(zonedStart + 2);
        var removeNonOverridableFixes = myFixture.filterAvailableIntentions("Remove non-overridable facet '#zoned'");
        assertFalse("Expected 'Remove non-overridable facet '#zoned'' intention on #zoned", removeNonOverridableFixes.isEmpty());
        var keepOnlyFixes = myFixture.filterAvailableIntentions("Keep only '#zoned'");
        assertTrue("Must NOT offer 'Keep only '#zoned'' on single-facet cross-hop override", keepOnlyFixes.isEmpty());

        // 3. Assert :InvertedWindow, :InvertedLex, :FixedCode, :BadArgType, and :IllegalFencedRegex all emit ERROR diagnostics
        int invertedWindowStart = code.indexOf(":InvertedWindow");
        int invertedLexStart = code.indexOf(":InvertedLex");
        int fixedCodeStart = code.indexOf(":FixedCode");
        int badArgTypeStart = code.indexOf(":BadArgType");
        int validFencedRegexStart = code.indexOf(":ValidFencedRegex");
        int illegalFencedRegexStart = code.indexOf(":IllegalFencedRegex");
        int healthyPortStart = code.indexOf(":HealthyPort");

        assertTrue("Expected ERROR diagnostic inside :InvertedWindow",
            errors.stream().anyMatch(e -> e.getStartOffset() >= invertedWindowStart && e.getEndOffset() <= invertedLexStart));
        assertTrue("Expected ERROR diagnostic inside :InvertedLex",
            errors.stream().anyMatch(e -> e.getStartOffset() >= invertedLexStart && e.getEndOffset() <= fixedCodeStart));
        assertTrue("Expected ERROR diagnostic inside :FixedCode",
            errors.stream().anyMatch(e -> e.getStartOffset() >= fixedCodeStart && e.getEndOffset() <= badArgTypeStart
                && e.type != HighlightInfoType.WRONG_REF
                && CodeInsightColors.ERRORS_ATTRIBUTES.equals(e.type.getAttributesKey())));
        assertTrue("Expected ERROR diagnostic inside :BadArgType",
            errors.stream().anyMatch(e -> e.getStartOffset() >= badArgTypeStart && e.getEndOffset() <= validFencedRegexStart));
        assertTrue("Valid #preserveIndent #TRUE + #regex on :String must emit 0 ERROR diagnostics, got: " + errors,
            errors.stream().noneMatch(e -> e.getStartOffset() >= validFencedRegexStart && e.getEndOffset() <= illegalFencedRegexStart));
        assertTrue("Expected ERROR diagnostic inside :IllegalFencedRegex, got: " + errors,
            errors.stream().anyMatch(e -> e.getStartOffset() >= illegalFencedRegexStart && e.getEndOffset() <= healthyPortStart));

        // 4. Assert 70000 in :body (Slot 1 :HealthyPort) emits its out-of-bounds error
        int body70000Start = code.lastIndexOf("70000");
        int body70000End = body70000Start + "70000".length();
        assertTrue("Expected out-of-bounds error pinned to '70000' in :body, got: " + errors,
            errors.stream().anyMatch(e -> e.getStartOffset() == body70000Start
                && e.getEndOffset() == body70000End
                && e.getDescription() != null
                && (e.getDescription().contains("CONSTRAINT_VIOLATION")
                    || e.getDescription().contains("INTEGER_OVERFLOW")
                    || e.getDescription().contains("overflows"))));

        // 5. Invoke "Remove non-overridable facet '#zoned'" and verify { #zoned } is cleanly removed
        myFixture.launchAction(removeNonOverridableFixes.get(0));
        assertTrue("Expected :ConflictingChildTs { #zoned } :BaseOffsetTs to heal to :ConflictingChildTs :BaseOffsetTs",
            myFixture.getEditor().getDocument().getText().contains(":ConflictingChildTs :BaseOffsetTs"));
    }

    public void testUhohReproductionRendersE040WithPrioritizedChangeBaseTypeAndRemoveFacetQuickFixes() {
        var code = """
            {
              :meta {
                #name "uhoh"
                #kind #BODY
              }
              :defs {
                :Int32 :Int
                :Int16a { #size 16 } :Int
                :Int16b { <caret>#size 16 } :Int32
                :Values :Tuple(
                  :Int32
                  :Int16a
                  :Int16b
                )
              }
              :type :Values
              :body (
                1
                2
                3
              )
            }
            """;
        myFixture.configureByText("uhoh.stvn", code);
        var highlights = myFixture.doHighlighting();
        var errors = highlights.stream()
                .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
                .toList();
        assertEquals("Expected exactly 1 error on ':Int16b { #size 16 } :Int32'", 1, errors.size());
        assertTrue(errors.get(0).getDescription().contains("E040-ERR_NON_OVERRIDABLE_FACET"));
        assertEquals("#size 16", myFixture.getFile().getText().substring(errors.get(0).getStartOffset(), errors.get(0).getEndOffset()));

        var changeBaseFix = myFixture.findSingleIntention("Change base type from ':Int32' to primitive ':Int'");
        var removeFacetFix = myFixture.findSingleIntention("Remove non-overridable facet '#size 16'");
        assertNotNull("Expected 'Change base type from ':Int32' to primitive ':Int'' intention", changeBaseFix);
        assertNotNull("Expected 'Remove non-overridable facet '#size 16'' intention", removeFacetFix);

        var changePriority = com.intellij.codeInsight.intention.IntentionActionDelegate.unwrap(changeBaseFix) instanceof com.intellij.codeInsight.intention.PriorityAction pa
                ? pa.getPriority()
                : com.intellij.codeInsight.intention.PriorityAction.Priority.NORMAL;
        var removePriority = com.intellij.codeInsight.intention.IntentionActionDelegate.unwrap(removeFacetFix) instanceof com.intellij.codeInsight.intention.PriorityAction pa
                ? pa.getPriority()
                : com.intellij.codeInsight.intention.PriorityAction.Priority.NORMAL;
        assertEquals(com.intellij.codeInsight.intention.PriorityAction.Priority.TOP, changePriority);
        assertEquals(com.intellij.codeInsight.intention.PriorityAction.Priority.HIGH, removePriority);

        myFixture.launchAction(changeBaseFix);
        assertTrue(
                "Expected ':Int16b { #size 16 } :Int' after invoking ChangeBaseTypeToPrimitiveQuickFix",
                myFixture.getFile().getText().contains(":Int16b { #size 16 } :Int")
        );
        var postFixErrors = myFixture.doHighlighting().stream()
                .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
                .toList();
        assertTrue("Expected 0 errors after changing base type to ':Int'", postFixErrors.isEmpty());
    }

    public void testUhohRemoveNonOverridableFacetQuickFixRemovesEntireMetadataMapWithoutEmptyBlockResidue() {
        var code = """
            {
              :meta {
                #name "uhoh"
                #kind #BODY
              }
              :defs {
                :Int32 :Int
                :Int16a { #size 16 } :Int
                :Int16b { <caret>#size 16 } :Int32
                :Values :Tuple(
                  :Int32
                  :Int16a
                  :Int16b
                )
              }
              :type :Values
              :body (
                1
                2
                3
              )
            }
            """;
        myFixture.configureByText("uhoh.stvn", code);
        myFixture.doHighlighting();

        var removeFix = myFixture.findSingleIntention("Remove non-overridable facet '#size 16'");
        myFixture.launchAction(removeFix);

        String updatedText = myFixture.getFile().getText();
        assertTrue("Expected ':Int16b :Int32' with entire metadata map removed", updatedText.contains(":Int16b :Int32"));
        assertFalse("Must never leave empty '{}' metadata block behind", updatedText.contains("{}"));
        var postFixErrors = myFixture.doHighlighting().stream()
                .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
                .toList();
        assertTrue("Expected 0 errors after removing '#size 16'", postFixErrors.isEmpty());
    }

    public void testCrossHopFloatAndCollectionNominalQuickFixesPreserveConstructorArguments() {
        var code = """
            {
              :meta {
                #name "cross_hop_fixes"
                #kind #DEFS
              }
              :defs {
                :Float64 :Float
                :Float32b { <caret>#size 32 } :Float64
                :PlainMap :Map( :String :Int )
                :InvMap { #invertible } :PlainMap
              }
            }
            """;
        myFixture.configureByText("cross_hop_fixes.stvn_d", code);
        myFixture.doHighlighting();

        var floatFix = myFixture.findSingleIntention("Change base type from ':Float64' to primitive ':Float'");
        myFixture.launchAction(floatFix);
        assertTrue(myFixture.getFile().getText().contains(":Float32b { #size 32 } :Float"));

        int invOffset = myFixture.getFile().getText().indexOf("#invertible");
        myFixture.getEditor().getCaretModel().moveToOffset(invOffset + 2);
        myFixture.doHighlighting();

        var mapFix = myFixture.findSingleIntention("Change base type from ':PlainMap' to primitive ':Map'");
        myFixture.launchAction(mapFix);
        assertTrue(
                "Expected ':PlainMap' to be replaced with ':Map( :String :Int )' preserving type arguments",
                myFixture.getFile().getText().contains(":InvMap { #invertible } :Map( :String :Int )")
        );
        var postFixErrors = myFixture.doHighlighting().stream()
                .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
                .toList();
        assertTrue("Expected 0 errors after applying both quick-fixes", postFixErrors.isEmpty());
    }

    public void testStage4NominalBoundOverrideAndBodyBoundsSquiggliesAndHoverSync() {
        myFixture.enableInspections(
            new StvnDiscreteIntervalInspection(),
            new StvnRedundantFacetOverrideInspection()
        );
        var code = """
            {
              :meta {
                #name "gauntlet_v3_nominal_refinement_chains_and_trait_revocation"
                #domain "core_test"
                #kind #BODY_INCLUDE
              }
              :defs {
                :BaseClusterId          { #unsigned #size 16 #minIncl 100 #maxExcl 10000 } :Int
                :RegionClusterId        { #minIncl 500 #maxExcl 5000 } :BaseClusterId
                :ReplacedBoundsCluster  { #minIncl 200 #maxExcl 8000 } :RegionClusterId
                :StrictClusterId        { #minIncl 1000 #maxExcl 2000 } :ReplacedBoundsCluster
              }
              :type :Seq( :StrictClusterId )
              :body [
                1500
                750
                2500
              ]
            }
            """;
        var file = myFixture.configureByText(
            "gauntlet_v3_nominal_refinement_chains_and_trait_revocation.core_test.stvn_i",
            code
        );
        var highlights = myFixture.doHighlighting();
        var errors = highlights.stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
            .toList();

        assertEquals("Expected strictly 2 error highlights (on 750 and 2500 in :body), got: " + errors, 2, errors.size());

        int offset750 = code.indexOf("750");
        int offset2500 = code.indexOf("2500");
        assertTrue("Expected E012 constraint violation on 750",
            errors.stream().anyMatch(e -> e.getStartOffset() == offset750
                && "750".equals(e.getText())
                && e.getDescription() != null
                && e.getDescription().contains("E012-ERR_CONSTRAINT_VIOLATION")));
        assertTrue("Expected E012 constraint violation on 2500",
            errors.stream().anyMatch(e -> e.getStartOffset() == offset2500
                && "2500".equals(e.getText())
                && e.getDescription() != null
                && e.getDescription().contains("E012-ERR_CONSTRAINT_VIOLATION")));

        myFixture.getEditor().getCaretModel().moveToOffset(offset750 + 1);
        var minClampFixes = myFixture.filterAvailableIntentions("Clamp value to minimum bound '1000'");
        assertFalse("Expected \"Clamp value to minimum bound '1000'\" quick-fix on 750", minClampFixes.isEmpty());
        var maxClampFixes = myFixture.filterAvailableIntentions("Clamp value to maximum bound '1999'");
        assertFalse("Expected \"Clamp value to maximum bound '1999'\" quick-fix on 750", maxClampFixes.isEmpty());
        assertTrue(
            "Duplicate \"Replace with exemplar value '1000'\" must be suppressed when '1000' clamp is already offered",
            myFixture.filterAvailableIntentions("Replace with exemplar value '1000'").isEmpty()
        );

        var docProvider = new org.stvnadore.plugin.documentation.StvnDocumentationProvider();
        int strictDefOffset = code.indexOf(":StrictClusterId");
        var strictDefElem = com.intellij.psi.util.PsiTreeUtil.getParentOfType(
            file.findElementAt(strictDefOffset + 1),
            org.stvnadore.psi.TypeDefinition.class,
            false
        );
        assertNotNull(strictDefElem);
        var defsDoc = docProvider.generateDoc(strictDefElem, file.findElementAt(strictDefOffset + 1));
        assertNotNull(defsDoc);
        assertFalse(":StrictClusterId hover in :defs must not be degraded: " + defsDoc,
            defsDoc.contains("Degraded Schema Active"));
        assertTrue(":StrictClusterId hover in :defs must display [1000, 2000) bounds: " + defsDoc,
            defsDoc.contains("1000") && defsDoc.contains("2000"));

        var body750Elem = com.intellij.psi.util.PsiTreeUtil.getParentOfType(
            file.findElementAt(offset750),
            org.stvnadore.psi.Value.class,
            false
        );
        assertNotNull(body750Elem);
        var bodyDoc = docProvider.generateDoc(body750Elem, file.findElementAt(offset750));
        assertNotNull(bodyDoc);
        assertFalse("750 hover in :body must not report Degraded Schema Active: " + bodyDoc,
            bodyDoc.contains("Degraded Schema Active"));
        assertTrue("750 hover in :body must report out-of-range compliance against minimum bound 1000: " + bodyDoc,
            bodyDoc.contains("Value 750 is below minimum allowable bound 1000"));
    }

    public void testStage5Case2CDuplicateFilterVariantDeconflictionAndSingleDiagnostic() {
        myFixture.enableInspections(new StvnEnumSubsetInspection());
        var code = """
            {
              :meta {
                #name "gauntlet_v3_enum_subset_lattice_and_filter_traps"
                #domain "core_test"
                #kind #BODY_INCLUDE
              }
              :defs {
                :OrderLifecycle :Enum[
                  #NEW
                  #PENDING
                  #PARTIAL
                  #FILLED
                  #CANCELLED
                  #REJECTED
                  #EXPIRED
                  #SETTLED
                ]
                :DuplicateFilterTrap {
                  #filterIncl [ #PENDING #<caret>PENDING #SETTLED ]
                } :OrderLifecycle
              }
              :type :OrderLifecycle
              :body #NEW
            }
            """;
        myFixture.configureByText("gauntlet_v3_enum_subset_lattice_and_filter_traps.core_test.stvn_i", code);
        var highlights = myFixture.doHighlighting();
        var errors = highlights.stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
            .toList();

        assertEquals("Expected strictly 1 deduplicated error on second #PENDING, got: " + errors, 1, errors.size());
        assertEquals(
            "Enum subset violation (:DuplicateFilterTrap): duplicate variant '#PENDING' in filter list [stvn-plugin:E008-ERR_FILTER_DUPLICATE_VARIANT]",
            errors.get(0).getDescription()
        );

        var fix = myFixture.findSingleIntention("Remove duplicate variant '#PENDING'");
        myFixture.launchAction(fix);
        assertTrue(
            myFixture.getFile().getText().contains("#filterIncl [ #PENDING #SETTLED ]")
        );
        var postFixErrors = myFixture.doHighlighting().stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
            .toList();
        assertTrue("Expected 0 errors after removing duplicate #PENDING", postFixErrors.isEmpty());
    }

    public void testStage6Slot1FlatListInMapSlotSingleDiagnosticZeroInnerCascadeAndAutoHealer() {
        myFixture.enableInspections(new StvnMapStructuralInspection());
        var code = """
            {
              :meta {
                #name "gauntlet_v3_collections_maps_and_Structural_envelopes"
                #domain "core_test"
                #kind #BODY_INCLUDE
              }
              :defs {
                :ZoneTag  { #minSize 2 #maxSize 8 #regex "^[a-z]+$" } :String
                :Priority { #unsigned #size 8 #minIncl 1 #maxExcl 64 } :Int
                :RouteKey :Tuple( :ZoneTag :Priority )
                :CompositeRoutingTable { #minSize 1 #maxSize 4 } :Map( :RouteKey :Boolean )
                :BoundedRouteMap :CompositeRoutingTable
              }
              :type :BoundedRouteMap
              :body [
                [ <caret>("edge" 16) #TRUE ]
                [ ("core" 32) #FALSE ]
              ]
            }
            """;
        myFixture.configureByText("gauntlet_v3_collections_maps_and_Structural_envelopes.core_test.stvn_i", code);
        var highlights = myFixture.doHighlighting();
        var errors = highlights.stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.ERROR || h.getSeverity() == HighlightSeverity.WARNING)
            .toList();

        assertEquals("Expected strictly 1 diagnostic on outer flat list in :Map slot (zero inner cascading errors): " + errors,
            1, errors.size());
        assertTrue(errors.get(0).getDescription().contains("E028-ERR_FLAT_LIST_IN_MAP_SLOT"));

        var autoHealFixes = myFixture.filterAvailableIntentions("Convert flat list to canonical map literal '{ [ ... ] }'");
        assertEquals("Expected exactly 1 map auto-healer quick-fix", 1, autoHealFixes.size());
        myFixture.launchAction(autoHealFixes.get(0));

        String updated = myFixture.getFile().getText();
        assertFalse("Must never double-wrap inner map entries in '[ [ ... ] ]': " + updated,
            updated.contains("[ ["));
        assertTrue("Expected outer brackets replaced with '{ ... }' preserving inner '[ (\"edge\" 16) #TRUE ]' entries: " + updated,
            updated.contains(":body {\n    [ (\"edge\" 16) #TRUE ]\n    [ (\"core\" 32) #FALSE ]\n  }"));

        var postFixErrors = myFixture.doHighlighting().stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
            .toList();
        assertTrue("Expected 0 errors after map auto-healer rewrite, got: " + postFixErrors, postFixErrors.isEmpty());
    }

    public void testStage7SingleBranchUnionPoisoningAnnotatorAndDegradedInspection() {
        var degradedInspection = new StvnDegradedSchemaInspection();
        degradedInspection.highlightBodyValuesBoundToDegradedSchemas = true;
        myFixture.enableInspections(degradedInspection, new StvnMetadataFacetInspection(), new StvnDegenerateCompositeInspection());

        var code = """
            {
              :meta {
                #name "single_branch_union_poisoning"
                #domain "core_test"
                #kind #BODY_INCLUDE
              }
              :defs {
                :ErrorCode { #unsigned #size 16 #minIncl 400 #maxExcl 600 } :Int
                :TrapSingleBranchUnion <caret>:Union(:ErrorCode)
                :BoundedPort { #unsigned #size 16 #minIncl 1024 #maxExcl 4096 } :Int
                :Stage7PoisonEnvelope :Tuple(
                  :TrapSingleBranchUnion
                  :BoundedPort
                )
              }
              :type :Stage7PoisonEnvelope
              :body (
                #1 404
                5000
              )
            }
            """;
        myFixture.configureByText("single_branch_union_poisoning.core_test.stvn_i", code);
        var highlights = myFixture.doHighlighting();

        var errors = highlights.stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
            .toList();
        assertEquals("Expected exactly 2 errors (E010 in :defs and E012 on sibling 5000 in :body): " + errors,
            2, errors.size());
        assertTrue("Expected E010-MALFORMED_SCHEMA on :Union(:ErrorCode) even when StvnMetadataFacetInspection is enabled: " + errors,
            errors.stream().anyMatch(h -> h.getDescription().contains("E010-MALFORMED_SCHEMA")
                && h.getDescription().contains("Union schema requires at least 2 branch types")));
        assertTrue("Expected E012-ERR_CONSTRAINT_VIOLATION on sibling slot 5000: " + errors,
            errors.stream().anyMatch(h -> h.getDescription().contains("E012-ERR_CONSTRAINT_VIOLATION")
                && h.getDescription().contains("5000")));

        var weakWarnings = highlights.stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.WEAK_WARNING)
            .toList();
        assertEquals("Expected exactly 1 degraded schema weak warning on Slot 13 (#1 404): " + weakWarnings,
            1, weakWarnings.size());
        assertTrue("Expected ungrounded degraded schema message on #1 404: " + weakWarnings.get(0).getDescription(),
            weakWarnings.get(0).getDescription().contains("Value bound to degraded schema ':TrapSingleBranchUnion' (payload evaluation is suspended for ungrounded schema)"));

        var unwrapFixes = myFixture.filterAvailableIntentions("Unwrap degenerate composite to ':ErrorCode'");
        assertEquals("Expected unwrap quick-fix on single-branch :Union(:ErrorCode)", 1, unwrapFixes.size());
    }

    public void testGauntletV5Batch1DuplicateMetaAndBodyFaultIsolationWithAllInspectionsAndQuickFix() {
        myFixture.enableInspections(
            new StvnMissingMetaInspection(),
            new StvnMetadataFacetInspection(),
            new StvnStemMismatchInspection(),
            new StvnMetadataOrderInspection()
        );

        var code = """
            {
              :meta {
                #kind #BODY_INCLUDE
                #domain "stvn_reserved_trap"
                #name "gauntlet_v4_stage1_wrong_stem"
                #author "rogue_architect"
              }
              :meta {}
              :meta { #name "duplicate_meta_and_body_fault_isolation" #kind #BODY_INCLUDE }
              :defs {
                :BoundedPort { #unsigned #size 16 #minIncl 1024 #maxExcl 4096 } :Int
              }
              :type :BoundedPort
              :body 5000
            }""";
        myFixture.configureByText("duplicate_meta_and_body_fault_isolation.core_test.stvn_i", code);
        var highlights = myFixture.doHighlighting();

        var errors = highlights.stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
            .toList();
        var warnings = highlights.stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.WARNING)
            .toList();

        // Exactly 7 ERRORs and 1 WARNING matching duplicate_meta_and_body_fault_isolation.contract.stvn_i 1:1
        assertEquals("Expected strictly 7 ERROR highlights (zero false-positive E031/E039 and zero suppressed E033), got: " + errors,
            7, errors.size());
        assertEquals("Expected strictly 1 WARNING highlight (W001 on #name only; E038 suppresses #domain W001), got: " + warnings,
            1, warnings.size());

        // Verify disjoint keyword-pinned E008 vs. literal-pinned E038/W001 spans in primary :meta
        assertTrue("Expected keyword-pinned E008 on '#domain' at [40, 47): " + errors,
            errors.stream().anyMatch(e -> e.getStartOffset() == 40 && e.getEndOffset() == 47
                && "#domain".equals(e.getText())
                && e.getDescription() != null && e.getDescription().contains("E008-ERR_FACET_ORDER_VIOLATION")));
        assertTrue("Expected literal-pinned E038 on '\"stvn_reserved_trap\"' at [48, 68): " + errors,
            errors.stream().anyMatch(e -> e.getStartOffset() == 48 && e.getEndOffset() == 68
                && "\"stvn_reserved_trap\"".equals(e.getText())
                && e.getDescription() != null && e.getDescription().contains("E038-ERR_RESERVED_DOMAIN_PROHIBITED")));
        assertTrue("Expected keyword-pinned E008 on '#name' at [73, 78): " + errors,
            errors.stream().anyMatch(e -> e.getStartOffset() == 73 && e.getEndOffset() == 78
                && "#name".equals(e.getText())
                && e.getDescription() != null && e.getDescription().contains("E008-ERR_FACET_ORDER_VIOLATION")));
        assertTrue("Expected literal-pinned W001 on '\"gauntlet_v4_stage1_wrong_stem\"' at [79, 110): " + warnings,
            warnings.stream().anyMatch(w -> w.getStartOffset() == 79 && w.getEndOffset() == 110
                && "\"gauntlet_v4_stage1_wrong_stem\"".equals(w.getText())
                && w.getDescription() != null && w.getDescription().contains("W001-WARN_DOCUMENT_NAME_MISMATCH")));

        // Verify both duplicate :meta blocks receive red E033 errors at exact offsets 147..152 and 158..163
        assertTrue("Expected E033 on first duplicate ':meta {}' at [147, 152]: " + errors,
            errors.stream().anyMatch(e -> e.getStartOffset() == 147 && e.getEndOffset() == 152
                && e.getDescription() != null && e.getDescription().contains("E033-ERR_META_POSITION_INVALID")));
        assertTrue("Expected E033 on second duplicate ':meta { ... }' at [158, 163]: " + errors,
            errors.stream().anyMatch(e -> e.getStartOffset() == 158 && e.getEndOffset() == 163
                && e.getDescription() != null && e.getDescription().contains("E033-ERR_META_POSITION_INVALID")));
        assertTrue("Expected E012 on downstream ':body 5000' at [352, 356]: " + errors,
            errors.stream().anyMatch(e -> e.getStartOffset() == 352 && e.getEndOffset() == 356
                && e.getDescription() != null && e.getDescription().contains("E012-ERR_CONSTRAINT_VIOLATION")));

        // Verify "Remove duplicate ':meta' section" quick-fix cleanly removes both duplicate :meta sections
        myFixture.getEditor().getCaretModel().moveToOffset(148);
        var removeFirstDup = myFixture.findSingleIntention("Remove duplicate ':meta' section");
        myFixture.launchAction(removeFirstDup);

        int secondDupOffset = myFixture.getFile().getText().lastIndexOf(":meta");
        myFixture.getEditor().getCaretModel().moveToOffset(secondDupOffset + 1);
        myFixture.doHighlighting();
        var removeSecondDup = myFixture.findSingleIntention("Remove duplicate ':meta' section");
        myFixture.launchAction(removeSecondDup);

        var postFixErrors = myFixture.doHighlighting().stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
            .toList();
        assertFalse("Expected zero E033 errors after removing both duplicate :meta blocks: " + postFixErrors,
            postFixErrors.stream().anyMatch(e -> e.getDescription() != null && e.getDescription().contains("E033")));
        assertTrue("Expected downstream :body 5000 E012 error to remain intact: " + postFixErrors,
            postFixErrors.stream().anyMatch(e -> e.getDescription() != null && e.getDescription().contains("E012-ERR_CONSTRAINT_VIOLATION")));
    }

    public void testGauntletV5Batch1GroundedPoisonedSchemaBodySuspension() {
        myFixture.enableInspections(
            new StvnDiscreteIntervalInspection(),
            new StvnMetadataFacetInspection()
        );

        var code = """
            {
              :meta {
                #name "grounded_poisoned_schema_body_suspension"
                #domain "core_test"
                #kind #BODY_INCLUDE
              }
              :defs {
                :TrapIntMinExcl { #minExcl 10 #maxExcl 20 } :Int
                :ChildUnsignedTrap { #unsigned } :TrapIntMinExcl
                :BoundedPort { #unsigned #size 16 #minIncl 1024 #maxExcl 4096 } :Int
              }
              :type :Tuple(:TrapIntMinExcl :TrapIntMinExcl :BoundedPort)
              :body (15 999 5000)
            }""";
        myFixture.configureByText("grounded_poisoned_schema_body_suspension.core_test.stvn_i", code);
        var highlights = myFixture.doHighlighting();

        var errors = highlights.stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
            .toList();
        assertEquals("Expected strictly 3 ERRORs (E011 on #minExcl keyword, E040 on #unsigned, E012 on 5000; 0 errors on poisoned slots 15 and 999): " + errors,
            3, errors.size());
        assertTrue("Expected E011 at [149, 157]: " + errors,
            errors.stream().anyMatch(e -> e.getStartOffset() == 149 && e.getEndOffset() == 157));
        assertTrue("Expected E040 at [205, 214]: " + errors,
            errors.stream().anyMatch(e -> e.getStartOffset() == 205 && e.getEndOffset() == 214
                && e.getDescription() != null && e.getDescription().contains("E040-ERR_NON_OVERRIDABLE_FACET")));
        assertTrue("Expected E012 at [387, 391] on healthy sibling 5000: " + errors,
            errors.stream().anyMatch(e -> e.getStartOffset() == 387 && e.getEndOffset() == 391
                && e.getDescription() != null && e.getDescription().contains("E012-ERR_CONSTRAINT_VIOLATION")));

        var typeWarnings = highlights.stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.WARNING)
            .toList();
        assertEquals("Expected 2 :type anchor warnings on the two :TrapIntMinExcl references: " + typeWarnings,
            2, typeWarnings.size());
        for (var warn : typeWarnings) {
            assertEquals(
                "Schema ':TrapIntMinExcl' has constraint errors at definition site in :defs (underlying base ':Int') \u2014 payload evaluation is suspended [stvn-plugin:PW006-WARN_DEGRADED_SCHEMA_USAGE]",
                warn.getDescription()
            );
        }
    }

    public void testUpstreamKwMetaAuthorityWithoutClampingOnMirroredFixtures() throws IOException {
        var metadataDir = Paths.get("src", "test", "resources", "shared-fixtures", "syntax", "invalid", "metadata");
        var omittedDomainPath = metadataDir.resolve("meta_omitted_domain_with_body_error.core_test.stvn_i");
        var omittedKindPath = metadataDir.resolve("meta_omitted_kind_with_body_error.core_test.stvn_i");
        assertTrue("Mirrored omitted-domain fixture must exist: " + omittedDomainPath, Files.isRegularFile(omittedDomainPath));
        assertTrue("Mirrored omitted-kind fixture must exist: " + omittedKindPath, Files.isRegularFile(omittedKindPath));

        var omittedDomainCode = Files.readString(omittedDomainPath, StandardCharsets.UTF_8).replace("\r\n", "\n");
        var omittedDomainFile = myFixture.addFileToProject(
            "syntax/invalid/metadata/meta_omitted_domain_with_body_error.core_test.stvn_i",
            omittedDomainCode
        );
        myFixture.configureFromExistingVirtualFile(omittedDomainFile.getVirtualFile());
        var coreOnlyDomainHighlights = myFixture.doHighlighting();
        var coreW002 = coreOnlyDomainHighlights.stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.WARNING)
            .toList();
        var coreDomainBodyErr = coreOnlyDomainHighlights.stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
            .toList();
        assertEquals("Expected 1 upstream W002 warning without local inspections: " + coreW002, 1, coreW002.size());
        assertEquals(4, coreW002.get(0).getStartOffset());
        assertEquals(9, coreW002.get(0).getEndOffset());
        assertEquals(":meta", coreW002.get(0).getText());
        assertEquals("Expected 1 downstream :body E012 error without sibling cascade: " + coreDomainBodyErr, 1, coreDomainBodyErr.size());
        assertEquals(204, coreDomainBodyErr.get(0).getStartOffset());
        assertEquals(208, coreDomainBodyErr.get(0).getEndOffset());
        assertEquals("5000", coreDomainBodyErr.get(0).getText());

        var omittedKindCode = Files.readString(omittedKindPath, StandardCharsets.UTF_8).replace("\r\n", "\n");
        var omittedKindFile = myFixture.addFileToProject(
            "syntax/invalid/metadata/meta_omitted_kind_with_body_error.core_test.stvn_i",
            omittedKindCode
        );
        myFixture.configureFromExistingVirtualFile(omittedKindFile.getVirtualFile());
        var coreOnlyKindHighlights = myFixture.doHighlighting();
        var coreKindErrors = coreOnlyKindHighlights.stream()
            .filter(h -> h.getSeverity() == HighlightSeverity.ERROR)
            .toList();
        assertEquals("Expected exactly 2 upstream ERRORs (E031 on ':meta' + E012 on '5000'): " + coreKindErrors,
            2, coreKindErrors.size());
        assertTrue("Expected upstream E031 pinned directly to [4, 9) ':meta': " + coreKindErrors,
            coreKindErrors.stream().anyMatch(e -> e.getStartOffset() == 4 && e.getEndOffset() == 9
                && ":meta".equals(e.getText())
                && e.getDescription() != null
                && e.getDescription().contains("Root ':meta' section requires #kind facet matching file extension '.stvn_i' (expected '#BODY_INCLUDE')")));
        assertTrue("Expected downstream E012 pinned directly to [202, 206) '5000': " + coreKindErrors,
            coreKindErrors.stream().anyMatch(e -> e.getStartOffset() == 202 && e.getEndOffset() == 206
                && "5000".equals(e.getText())
                && e.getDescription() != null
                && e.getDescription().contains("E012-ERR_CONSTRAINT_VIOLATION")));
    }
}
