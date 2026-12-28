package org.stvnadore.plugin.validation.quickfix;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.MnemonicHelper;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.fileEditor.OpenFileDescriptor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.popup.JBPopup;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import com.intellij.openapi.ui.popup.JBPopupListener;
import com.intellij.openapi.ui.popup.LightweightWindowEvent;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.wm.IdeFocusManager;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiFile;
import com.intellij.psi.SmartPointerManager;
import com.intellij.psi.SmartPsiElementPointer;
import com.intellij.ui.DocumentAdapter;
import com.intellij.ui.SearchTextField;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.table.JBTable;
import com.intellij.util.ui.ColumnInfo;
import com.intellij.util.ui.JBFont;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.ListTableModel;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.annotations.TestOnly;
import org.jspecify.annotations.NullMarked;
import org.stvnadore.core.StvnSchemaFlattener;
import org.stvnadore.core.StvnVocabulary;
import org.stvnadore.core.stdlib.StvnRepoApi;
import org.stvnadore.plugin.StvnBundle;
import org.stvnadore.plugin.browser.StvnNamespaceBrowserPopup;
import org.stvnadore.plugin.browser.StvnNamespaceColumnManager;
import org.stvnadore.plugin.browser.StvnPopupTableSupport;
import org.stvnadore.plugin.psi.StvnPsiUtils;
import org.stvnadore.plugin.reference.StvnPreludeBridge;
import org.stvnadore.plugin.reference.StvnSchemaIndexHelper;
import org.stvnadore.plugin.settings.StvnSettings;
import org.stvnadore.plugin.validation.StvnFlatDocumentIncludeInspection;
import org.stvnadore.plugin.validation.quickfix.StvnUnresolvedUsePackageQuickFixProvider.DeclaredPackageInfo;
import org.stvnadore.plugin.validation.quickfix.StvnUnresolvedUsePackageQuickFixProvider.WorkspaceModuleCandidate;
import org.stvnadore.psi.UseTarget;

import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.event.DocumentEvent;
import javax.swing.table.JTableHeader;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Rectangle;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Interactive 4-column searchable package locator popup ({@code STVN Available Packages}) for
 * unresolved {@code :use} package targets across modular ({@code .stvn_i} / {@code .stvn_di},
 * {@code E030}) and hermetic ({@code .stvn} / {@code .stvn_d}, {@code E035}) compilation units.
 *
 * @since 2.0.0
 */
@NullMarked
public final class StvnUsePackageLocatorPopup {

    private static final int INITIAL_LOCATOR_VIEWPORT_WIDTH_PX = 880;

    private static volatile @Nullable Function<List<PackageCandidateEntry>, @Nullable LocatorTestSelection>
        testSelectionOverride;

    private StvnUsePackageLocatorPopup() {
    }

    /**
     * Provenance category for an indexed non-empty {@code :package} candidate.
     */
    public enum OriginKind {
        /** Standard Library Prelude ({@code :org/stvnadore/prelude} or {@code :org/stvnadore/prelude/meta}). */
        PRELUDE,
        /** Co-located {@code :package} or qualified prefix declared in the active file's {@code :defs}. */
        LOCAL_DEFS,
        /** Package exported by a module already {@code :include}d (directly or transitively) by the active file. */
        INCLUDED_MODULE,
        /** Package exported by an un-included workspace {@code .stvn_d} or {@code .stvn_di} module. */
        WORKSPACE_MODULE
    }

    /**
     * Action mode executed when a candidate is chosen in headless tests or interactive UI.
     */
    public enum LocatorActionMode {
        /** Replaces {@code UseTarget} (and auto-adds {@code :include} when modular workspace), or locates when hermetic external. */
        SELECT_OR_APPLY,
        /** Navigates directly to the candidate {@code :package} declaration ({@code F4}). */
        NAVIGATE_DECLARATION
    }

    /**
     * Deterministic selection instruction returned by {@link #setTestSelectionOverride}.
     *
     * @param packagePath target package path to match (for example, {@code ":rov/nav"})
     * @param actionMode  action to perform on the matched candidate
     */
    public record LocatorTestSelection(String packagePath, LocatorActionMode actionMode) {
    }

    /**
     * Immutable row entry in the 4-column interactive package locator table.
     *
     * @param packagePath            canonical colon-prefixed package path
     * @param originKind             provenance category
     * @param originLabel            clean unbracketed user-facing origin string
     * @param relativeIncludePath    formatted relative path for auto-{@code :include}, or {@code null}
     * @param targetNormalizedVfPath normalized virtual file path of the declaring module
     * @param exportedSymbolCount    total number of exported {@code :Type} and {@code #CONST} symbols ({@code >= 1})
     * @param exportedSymbolsPreview complete comma-separated list of exported symbol identifiers (untruncated)
     * @param allExportedSymbols     complete ordered list of exported symbol identifiers
     * @param targetVirtualFile      virtual file containing the {@code :package} declaration
     * @param navigationOffset       text offset of the {@code :package} declaration
     * @param canReplaceUseTarget    {@code true} when selecting this entry replaces {@code UseTarget} in-place
     */
    public record PackageCandidateEntry(
            String packagePath,
            OriginKind originKind,
            String originLabel,
            @Nullable String relativeIncludePath,
            String targetNormalizedVfPath,
            int exportedSymbolCount,
            String exportedSymbolsPreview,
            List<String> allExportedSymbols,
            @Nullable VirtualFile targetVirtualFile,
            int navigationOffset,
            boolean canReplaceUseTarget
    ) {
    }

    /**
     * Exposed UI component bundle for deterministic Swing verification in platform tests.
     *
     * @param panel                         root popup panel
     * @param searchField                   live filter search field
     * @param table                         4-column candidate table
     * @param tableModel                    sortable 4-column table model
     * @param filePrefixLabel               Row 1 bold {@code File:} prefix label aligned at {@code x = 0}
     * @param fileLabel                     Row 1 plain {@code <filename>} value label carrying relative-path tooltip
     * @param showExternalWorkspaceCheckBox Row 1 {@code Show External Workspace Modules (Alt+W)} toggle checkbox
     * @param targetPrefixLabel             Row 2 bold {@code Target:} prefix label aligned at {@code x = 0}
     * @param headerLabel                   Row 2 plain {@code <unresolvedPkg> — <N> available packages} value label
     * @param selectButton                  primary apply/locate button
     * @param navButton                     secondary {@code F4} declaration navigation button
     * @param columnManager                 shared spreadsheet column manager
     * @param filterFocusAction             popup-scoped {@code Alt+F}/{@code Ctrl+F}/{@code Meta+F} filter focus action
     * @param toggleWorkspaceAction         popup-scoped {@code Alt+W} workspace module toggle action
     * @param rightSizeAllUnlockedAction    popup-scoped {@code Alt+R}/{@code Ctrl+Alt+R} 2-stage right-size/fit action
     * @param fitWindowToContentAction      popup-scoped {@code Alt+Shift+R} direct water-fill window-fit action
     * @param popupWindowBridgeRef          mutable reference to the active {@link StvnNamespaceBrowserPopup.PopupWindowBridge}
     * @param northPanel                    structured 3-row header container panel
     * @param southPanel                    bottom action bar panel
     * @param scrollPane                    scrollable viewport wrapping {@code table}
     * @param popupTitle                    static window caption ({@code STVN Available Packages})
     */
    public record LocatorContent(
            JPanel panel,
            SearchTextField searchField,
            JBTable table,
            PackageTableModel tableModel,
            JBLabel filePrefixLabel,
            JBLabel fileLabel,
            JBCheckBox showExternalWorkspaceCheckBox,
            JBLabel targetPrefixLabel,
            JBLabel headerLabel,
            JButton selectButton,
            JButton navButton,
            StvnNamespaceColumnManager columnManager,
            AnAction filterFocusAction,
            AnAction toggleWorkspaceAction,
            AnAction rightSizeAllUnlockedAction,
            AnAction fitWindowToContentAction,
            AtomicReference<StvnNamespaceBrowserPopup.@Nullable PopupWindowBridge> popupWindowBridgeRef,
            JPanel northPanel,
            JPanel southPanel,
            JBScrollPane scrollPane,
            String popupTitle
    ) {
        /**
         * Returns the combined plain-text representation of Row 1 ({@code "File: <filename>"}).
         *
         * @return combined Row 1 file header text
         */
        public String fullFileHeaderText() {
            return filePrefixLabel.getText() + " " + fileLabel.getText();
        }

        /**
         * Returns the combined plain-text representation of Row 2 ({@code "Target: <pkg> — <N> available packages"}).
         *
         * @return combined Row 2 target summary text
         */
        public String fullTargetSummaryText() {
            return targetPrefixLabel.getText() + " " + headerLabel.getText();
        }

        /**
         * Executes the 2-stage progressive {@code Alt+R} / {@code Ctrl+Alt+R} workflow:
         * Stage 1 right-sizes unlocked columns in place when any unlocked column differs from its target width;
         * Stage 2 fits the popup window to visible rows and columns when all unlocked columns are already right-sized.
         */
        public void invokeProgressiveRightSizeOrFitWindow() {
            if (columnManager.hasAnyUnlockedColumn() && !columnManager.areAllUnlockedColumnsRightSized()) {
                columnManager.rightSizeAllUnlockedColumns();
                return;
            }
            fitPopupWindowToRowsAndColumns();
        }

        /**
         * Right-sizes unlocked columns via Two-Layer water-filling and fits the popup window within
         * the active monitor's usable work area.
         */
        public void fitPopupWindowToRowsAndColumns() {
            StvnPopupTableSupport.fitPopupWindowToRowsAndColumns(
                popupWindowBridgeRef.get(),
                panel,
                northPanel,
                southPanel,
                scrollPane,
                table,
                columnManager
            );
        }

        /**
         * Computes screen-clamped target popup bounds for deterministic geometry tests.
         *
         * @param currentPopupBounds current popup screen bounds
         * @param usableScreenRect   usable monitor work area
         * @return clamped target popup rectangle
         */
        public Rectangle computeFittedPopupBounds(Rectangle currentPopupBounds, Rectangle usableScreenRect) {
            return StvnPopupTableSupport.computeFittedPopupBounds(
                panel,
                northPanel,
                southPanel,
                scrollPane,
                table,
                columnManager,
                currentPopupBounds,
                usableScreenRect
            );
        }
    }

    /**
     * Installs or clears a deterministic headless selection callback for automated platform tests.
     *
     * @param override selection callback, or {@code null} to restore interactive popup display
     */
    @TestOnly
    public static void setTestSelectionOverride(
            @Nullable Function<List<PackageCandidateEntry>, @Nullable LocatorTestSelection> override
    ) {
        testSelectionOverride = override;
    }

    /**
     * Collects and ranks all non-empty available {@code :package} candidates across Prelude, local {@code :defs},
     * already-{@code :include}d modules, and un-included workspace {@code .stvn_d}/{@code .stvn_di} files.
     * Empty {@code 0}-symbol {@code :package} blocks are excluded.
     *
     * @param project           active IntelliJ project
     * @param hostFile          STVN PSI file containing the unresolved {@code UseTarget}
     * @param unresolvedPackage current unresolved package text in {@code UseTarget}
     * @return ranked immutable list of non-empty {@link PackageCandidateEntry} rows
     */
    public static List<PackageCandidateEntry> collectCandidates(
            Project project,
            PsiFile hostFile,
            String unresolvedPackage
    ) {
        PsiFile originHost = hostFile.getOriginalFile();
        boolean isHermetic = StvnFlatDocumentIncludeInspection.isHermeticCompilationUnit(hostFile);
        boolean isModular = !isHermetic
            && (StvnPsiUtils.isModularDocument(hostFile) || StvnPsiUtils.isModularDocument(originHost));

        Map<String, PackageCandidateEntry> deduplicated = new LinkedHashMap<>();

        // 1. Local :defs packages (non-empty only)
        VirtualFile hostVf = originHost.getVirtualFile() != null
            ? originHost.getVirtualFile()
            : hostFile.getVirtualFile();
        String hostNormPath = hostVf != null ? StvnSchemaFlattener.normalizePath(hostVf.getPath()) : "";
        Map<String, DeclaredPackageInfo> localPkgs =
            StvnUnresolvedUsePackageQuickFixProvider.collectDeclaredPackagesInFile(hostFile, false);
        for (DeclaredPackageInfo info : localPkgs.values()) {
            if (info.exportedSymbols().isEmpty()) {
                continue;
            }
            String key = OriginKind.LOCAL_DEFS + "|" + info.packagePath();
            deduplicated.putIfAbsent(key, buildCandidateEntry(
                info,
                OriginKind.LOCAL_DEFS,
                StvnBundle.message("stvn.locator.origin.localDefs"),
                null,
                hostNormPath,
                hostVf,
                true
            ));
        }

        // 2. Already-:included modules (modular units only, non-empty only)
        Set<String> transitivelyIncludedVfPaths = new HashSet<>();
        if (isModular) {
            for (PsiFile incFile : StvnUnresolvedUsePackageQuickFixProvider.collectTransitiveIncludedFiles(hostFile)) {
                VirtualFile incVf = incFile.getOriginalFile().getVirtualFile();
                if (incVf == null) {
                    incVf = incFile.getVirtualFile();
                }
                String incNormPath = incVf != null ? StvnSchemaFlattener.normalizePath(incVf.getPath()) : "";
                if (!incNormPath.isEmpty()) {
                    transitivelyIncludedVfPaths.add(incNormPath);
                }
                String rawRel = StvnSchemaIndexHelper.computeRelativeIncludePath(originHost, incFile);
                String formattedIncRel = (rawRel == null || rawRel.isEmpty())
                    ? incFile.getName()
                    : StvnIncludeModuleForPackageQuickFix.formatIncludeRelativePath(hostFile, rawRel);
                String incOriginLabel = StvnBundle.message("stvn.locator.origin.included", formattedIncRel);

                Map<String, DeclaredPackageInfo> incPkgs =
                    StvnUnresolvedUsePackageQuickFixProvider.collectDeclaredPackagesInFile(incFile, false);
                for (DeclaredPackageInfo info : incPkgs.values()) {
                    if (info.exportedSymbols().isEmpty()) {
                        continue;
                    }
                    String key = OriginKind.INCLUDED_MODULE + "|" + info.packagePath() + "|" + incNormPath;
                    deduplicated.putIfAbsent(key, buildCandidateEntry(
                        info,
                        OriginKind.INCLUDED_MODULE,
                        incOriginLabel,
                        null,
                        incNormPath,
                        incVf,
                        true
                    ));
                }
            }
        }

        // 3. Un-included workspace .stvn_d / .stvn_di modules (non-empty only)
        for (WorkspaceModuleCandidate wsMod :
                StvnUnresolvedUsePackageQuickFixProvider.collectWorkspaceSchemaModules(project, hostFile)) {
            if (isModular && (wsMod.alreadyIncluded()
                    || transitivelyIncludedVfPaths.contains(wsMod.normalizedVfPath()))) {
                continue;
            }
            boolean canReplace = isModular && !wsMod.createsIncludeCycle();
            String originLabel = canReplace
                ? StvnBundle.message("stvn.locator.origin.workspaceInclude", wsMod.formattedRelPath())
                : StvnBundle.message("stvn.locator.origin.workspaceLocateOnly", wsMod.formattedRelPath());
            for (DeclaredPackageInfo info : wsMod.declaredPackages().values()) {
                if (info.exportedSymbols().isEmpty()) {
                    continue;
                }
                String key = OriginKind.WORKSPACE_MODULE + "|" + info.packagePath() + "|" + wsMod.normalizedVfPath();
                deduplicated.putIfAbsent(key, buildCandidateEntry(
                    info,
                    OriginKind.WORKSPACE_MODULE,
                    originLabel,
                    canReplace ? wsMod.formattedRelPath() : null,
                    wsMod.normalizedVfPath(),
                    wsMod.virtualFile(),
                    canReplace
                ));
            }
        }

        // 4. Standard Library Prelude & Bundled Control-Plane Schema packages
        PsiFile preludePsi = StvnPreludeBridge.getPreludeFile(project);
        VirtualFile preludeVf = StvnPreludeBridge.getPreludeVirtualFile(project);
        Map<String, DeclaredPackageInfo> preludePkgs =
            StvnUnresolvedUsePackageQuickFixProvider.collectDeclaredPackagesInFile(preludePsi, true);
        for (DeclaredPackageInfo info : preludePkgs.values()) {
            if (info.exportedSymbols().isEmpty()) {
                continue;
            }
            String key = OriginKind.PRELUDE + "|" + info.packagePath();
            deduplicated.putIfAbsent(key, buildCandidateEntry(
                info,
                OriginKind.PRELUDE,
                StvnBundle.message("stvn.locator.origin.prelude"),
                null,
                StvnVocabulary.PRELUDE_FILENAME,
                preludeVf,
                true
            ));
        }
        PsiFile repoApiPsi = StvnPreludeBridge.getRepoApiFile(project);
        VirtualFile repoApiVf = StvnPreludeBridge.getRepoApiVirtualFile(project);
        Map<String, DeclaredPackageInfo> repoApiPkgs =
            StvnUnresolvedUsePackageQuickFixProvider.collectDeclaredPackagesInFile(repoApiPsi, true);
        for (DeclaredPackageInfo info : repoApiPkgs.values()) {
            if (info.exportedSymbols().isEmpty()) {
                continue;
            }
            String key = OriginKind.PRELUDE + "|" + info.packagePath();
            deduplicated.putIfAbsent(key, buildCandidateEntry(
                info,
                OriginKind.PRELUDE,
                StvnBundle.message("stvn.locator.origin.repoApi"),
                null,
                StvnRepoApi.REPO_API_FILENAME,
                repoApiVf,
                true
            ));
        }

        List<PackageCandidateEntry> sorted = new ArrayList<>(deduplicated.values());
        sorted.sort(Comparator
            .comparingInt((PackageCandidateEntry e) -> computeRelevanceRank(e, unresolvedPackage))
            .thenComparingInt(e -> originPriority(e.originKind()))
            .thenComparing(PackageCandidateEntry::packagePath, String.CASE_INSENSITIVE_ORDER)
            .thenComparing(PackageCandidateEntry::originLabel, String.CASE_INSENSITIVE_ORDER));
        return List.copyOf(sorted);
    }

    /**
     * Displays the interactive package locator popup (or executes the {@link #setTestSelectionOverride}
     * callback when installed in automated tests).
     *
     * @param project           active IntelliJ project
     * @param editor            active text editor, or {@code null} when invoked without an editor
     * @param hostFile          STVN PSI file containing {@code useTarget}
     * @param useTarget         unresolved {@link UseTarget} PSI node
     * @param unresolvedPackage current unresolved package text
     */
    public static void showPopup(
            Project project,
            @Nullable Editor editor,
            PsiFile hostFile,
            UseTarget useTarget,
            String unresolvedPackage
    ) {
        PsiFile targetHostFile = hostFile.getOriginalFile();
        UseTarget physicalUseTarget = useTarget.getContainingFile() == targetHostFile
            ? useTarget
            : com.intellij.psi.util.PsiTreeUtil.findSameElementInCopy(useTarget, targetHostFile);

        List<PackageCandidateEntry> candidates = collectCandidates(project, targetHostFile, unresolvedPackage);
        SmartPsiElementPointer<UseTarget> targetPointer =
            SmartPointerManager.getInstance(project).createSmartPsiElementPointer(physicalUseTarget);

        var override = testSelectionOverride;
        if (override != null) {
            LocatorTestSelection chosen = override.apply(candidates);
            if (chosen != null) {
                PackageCandidateEntry matched = candidates.stream()
                    .filter(c -> c.packagePath().equals(chosen.packagePath()))
                    .findFirst()
                    .orElse(null);
                if (matched != null) {
                    if (chosen.actionMode() == LocatorActionMode.NAVIGATE_DECLARATION) {
                        navigateToCandidate(project, matched);
                    } else {
                        applyOrNavigateCandidate(project, editor, targetHostFile, targetPointer, matched);
                    }
                }
            }
            return;
        }

        Disposable popupDisposable = Disposer.newDisposable("StvnUsePackageLocatorPopup");
        JBPopup[] popupHolder = new JBPopup[1];
        boolean[] actionDispatched = {false};

        LocatorContent content = createLocatorContent(
            project,
            targetHostFile,
            unresolvedPackage,
            candidates,
            popupDisposable,
            selected -> {
                actionDispatched[0] = true;
                if (popupHolder[0] != null) {
                    popupHolder[0].cancel();
                }
                applyOrNavigateCandidate(project, editor, targetHostFile, targetPointer, selected);
            },
            selected -> {
                actionDispatched[0] = true;
                if (popupHolder[0] != null) {
                    popupHolder[0].cancel();
                }
                navigateToCandidate(project, selected);
            }
        );

        JBPopup popup = JBPopupFactory.getInstance()
            .createComponentPopupBuilder(content.panel(), content.searchField().getTextEditor())
            .setTitle(content.popupTitle())
            .setMovable(true)
            .setResizable(true)
            .setRequestFocus(true)
            .setCancelOnClickOutside(true)
            .setCancelKeyEnabled(true)
            .addListener(new JBPopupListener() {
                @Override
                public void onClosed(@NotNull LightweightWindowEvent event) {
                    if (!actionDispatched[0] && editor != null && !editor.isDisposed() && !project.isDisposed()) {
                        IdeFocusManager.getInstance(project).requestFocus(editor.getContentComponent(), true);
                    }
                }
            })
            .createPopup();

        Disposer.register(popup, popupDisposable);
        popupHolder[0] = popup;
        content.popupWindowBridgeRef().set(
            StvnPopupTableSupport.createJbPopupWindowBridge(popup, content.panel())
        );
        if (editor != null && !editor.isDisposed()) {
            popup.showInBestPositionFor(editor);
        } else {
            popup.showCenteredInCurrentWindow(project);
        }
        IdeFocusManager.getInstance(project).requestFocus(content.searchField().getTextEditor(), true);
    }

    /**
     * Convenience overload for unit/platform tests constructing a modular locator view over {@code allEntries}.
     *
     * @param allEntries         initial ranked candidate list
     * @param onApplySelection   callback invoked on {@code Enter}, double-click, or Select button
     * @param onNavigateSelected callback invoked on {@code F4} or Navigate button
     * @return assembled {@link LocatorContent}
     */
    public static LocatorContent createLocatorContent(
            List<PackageCandidateEntry> allEntries,
            Consumer<PackageCandidateEntry> onApplySelection,
            Consumer<PackageCandidateEntry> onNavigateSelected
    ) {
        return createLocatorContent(
            null,
            null,
            StvnVocabulary.SIGIL_TYPIC + "target",
            allEntries,
            Disposer.newDisposable("StvnUsePackageLocatorPopupTest"),
            onApplySelection,
            onNavigateSelected
        );
    }

    /**
     * Constructs the full 3-row header and 4-column spreadsheet UI hierarchy for {@code STVN Available Packages}.
     *
     * @param project            active IntelliJ project, or {@code null} in standalone tests
     * @param hostFile           source STVN PSI file, or {@code null} in standalone tests
     * @param unresolvedPackage  unresolved {@code :use} target text
     * @param allEntries         complete ranked list of non-empty candidate packages
     * @param parentDisposable   disposable governing popup-scoped keyboard actions
     * @param onApplySelection   callback invoked on {@code Enter}, double-click, or Select button
     * @param onNavigateSelected callback invoked on {@code F4} or Navigate button
     * @return assembled {@link LocatorContent}
     */
    public static LocatorContent createLocatorContent(
            @Nullable Project project,
            @Nullable PsiFile hostFile,
            String unresolvedPackage,
            List<PackageCandidateEntry> allEntries,
            Disposable parentDisposable,
            Consumer<PackageCandidateEntry> onApplySelection,
            Consumer<PackageCandidateEntry> onNavigateSelected
    ) {
        boolean isHermetic = hostFile != null
            && StvnFlatDocumentIncludeInspection.isHermeticCompilationUnit(hostFile);
        boolean defaultShowExternalWorkspace = !isHermetic;
        String fileName = hostFile != null ? hostFile.getName() : "module.stvn_i";
        String fileTooltipPath = (project != null && hostFile != null)
            ? StvnPopupTableSupport.resolveFileTooltipPath(project, hostFile)
            : fileName;

        var tableModel = new PackageTableModel(new ArrayList<>());
        var popupWindowBridgeRef = new AtomicReference<StvnNamespaceBrowserPopup.@Nullable PopupWindowBridge>(null);
        var columnManagerHolder = new StvnNamespaceColumnManager[1];

        var table = new JBTable(tableModel) {
            @Override
            protected @NotNull JTableHeader createDefaultTableHeader() {
                var jbHeader = new JBTableHeader() {
                    @Override
                    public @Nullable String getToolTipText(@NotNull MouseEvent event) {
                        var mgr = columnManagerHolder[0];
                        if (mgr != null) {
                            String customTooltip = mgr.resolveHeaderTooltip(event.getPoint());
                            if (customTooltip != null) {
                                return customTooltip;
                            }
                        }
                        return super.getToolTipText(event);
                    }

                    @Override
                    protected void packColumn(int column) {
                        var mgr = columnManagerHolder[0];
                        if (mgr != null) {
                            try {
                                mgr.rightSizeViewColumnIfUnlocked(column);
                            } finally {
                                mgr.getRowSorter().setSuppressSortToggle(false);
                            }
                            return;
                        }
                        super.packColumn(column);
                    }
                };
                jbHeader.setExpandableItemsEnabled(false);
                return jbHeader;
            }

            @Override
            public @Nullable String getToolTipText(@NotNull MouseEvent event) {
                var mgr = columnManagerHolder[0];
                return mgr != null ? mgr.resolveTruncatedCellTooltip(event) : super.getToolTipText(event);
            }
        };
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.getEmptyText().setText(StvnBundle.message("stvn.locator.empty.noPackages"));

        var scrollPane = new JBScrollPane(table);
        String symbolsHeaderTooltip = StvnBundle.message("stvn.locator.column.symbols.tooltip");
        var columnSchema = new StvnNamespaceColumnManager.ColumnSchemaConfig(
            PackageTableModel.COL_SYMBOLS,
            PackageTableModel.COL_EXPORTED_SYMBOLS,
            INITIAL_LOCATOR_VIEWPORT_WIDTH_PX,
            new int[]{195, 225, 360},
            new int[]{250, 290, 440},
            new int[]{150, 175, 250},
            modelCol -> modelCol == PackageTableModel.COL_SYMBOLS ? symbolsHeaderTooltip : null
        );
        var columnManager = new StvnNamespaceColumnManager(table, scrollPane, tableModel, columnSchema);
        if (project != null) {
            var stvnSettings = StvnSettings.getInstance(project);
            columnManager.setEllipsisSettingsSuppliers(
                stvnSettings::getBrowserEllipsisMode,
                stvnSettings::getBrowserPreservedSuffixChars
            );
        }
        columnManagerHolder[0] = columnManager;

        var northPanel = new JPanel();
        northPanel.setLayout(new BoxLayout(northPanel, BoxLayout.Y_AXIS));
        northPanel.setBorder(JBUI.Borders.empty());

        // Row 1: Flush-left bold "File:" + plain "<fileName>" (WEST) + "Show External Workspace Modules (Alt+W)" (EAST)
        var fileRow = new JPanel(new BorderLayout(JBUI.scale(8), 0));
        fileRow.setBorder(JBUI.Borders.empty());
        fileRow.setAlignmentX(Component.LEFT_ALIGNMENT);

        var fileHeaderPanel = new JPanel();
        fileHeaderPanel.setLayout(new BoxLayout(fileHeaderPanel, BoxLayout.X_AXIS));
        fileHeaderPanel.setBorder(JBUI.Borders.empty());
        fileHeaderPanel.setOpaque(false);

        var filePrefixLabel = StvnPopupTableSupport.createBoldPrefixLabel(
            StvnBundle.message("stvn.locator.header.file.prefix")
        );
        var fileLabel = StvnPopupTableSupport.createPlainHeaderValueLabel(fileName);
        filePrefixLabel.setToolTipText(fileTooltipPath);
        fileLabel.setToolTipText(fileTooltipPath);
        fileHeaderPanel.setToolTipText(fileTooltipPath);
        fileHeaderPanel.add(filePrefixLabel);
        fileHeaderPanel.add(Box.createHorizontalStrut(JBUI.scale(4)));
        fileHeaderPanel.add(fileLabel);
        fileRow.add(fileHeaderPanel, BorderLayout.WEST);

        String altWText = StvnPopupTableSupport.formatKeyStrokeText(StvnPopupTableSupport.ALT_W_KEYSTROKE, "Alt+W");
        var showExternalWorkspaceCheckBox = new JBCheckBox(
            StvnBundle.message("stvn.locator.workspace.checkbox", altWText),
            defaultShowExternalWorkspace
        );
        showExternalWorkspaceCheckBox.putClientProperty("html.disable", Boolean.TRUE);
        showExternalWorkspaceCheckBox.putClientProperty(MnemonicHelper.DISABLE_MNEMONIC_PROCESSING, Boolean.TRUE);
        showExternalWorkspaceCheckBox.setFont(JBFont.label().asPlain());
        showExternalWorkspaceCheckBox.setMnemonic(0);
        showExternalWorkspaceCheckBox.setToolTipText(
            StvnBundle.message(
                isHermetic ? "stvn.locator.workspace.tooltip.hermetic" : "stvn.locator.workspace.tooltip.modular",
                altWText
            )
        );
        fileRow.add(showExternalWorkspaceCheckBox, BorderLayout.EAST);
        northPanel.add(fileRow);

        Component strut1 = Box.createVerticalStrut(JBUI.scale(4));
        if (strut1 instanceof JComponent jc1) {
            jc1.setAlignmentX(Component.LEFT_ALIGNMENT);
        }
        northPanel.add(strut1);

        // Row 2: Flush-left bold "Target:" + plain "<unresolvedPkg> — <N> available packages"
        var targetRow = new JPanel(new BorderLayout(JBUI.scale(8), 0));
        targetRow.setBorder(JBUI.Borders.empty());
        targetRow.setAlignmentX(Component.LEFT_ALIGNMENT);

        var targetSummaryPanel = new JPanel();
        targetSummaryPanel.setLayout(new BoxLayout(targetSummaryPanel, BoxLayout.X_AXIS));
        targetSummaryPanel.setBorder(JBUI.Borders.empty());
        targetSummaryPanel.setOpaque(false);

        var targetPrefixLabel = StvnPopupTableSupport.createBoldPrefixLabel(
            StvnBundle.message("stvn.locator.header.target.prefix")
        );
        var headerLabel = StvnPopupTableSupport.createPlainHeaderValueLabel(
            formatTargetSummaryValueText(unresolvedPackage, 0)
        );
        targetSummaryPanel.add(targetPrefixLabel);
        targetSummaryPanel.add(Box.createHorizontalStrut(JBUI.scale(4)));
        targetSummaryPanel.add(headerLabel);
        targetRow.add(targetSummaryPanel, BorderLayout.WEST);
        northPanel.add(targetRow);

        Component strut2 = Box.createVerticalStrut(JBUI.scale(4));
        if (strut2 instanceof JComponent jc2) {
            jc2.setAlignmentX(Component.LEFT_ALIGNMENT);
        }
        northPanel.add(strut2);

        // Row 3: Flush-left full-width SearchTextField
        var searchRow = new JPanel(new BorderLayout(0, 0));
        searchRow.setBorder(JBUI.Borders.empty());
        searchRow.setAlignmentX(Component.LEFT_ALIGNMENT);

        var searchField = new SearchTextField(false);
        String searchPlaceholder = StvnBundle.message("stvn.locator.search.placeholder");
        String searchTooltip = StvnBundle.message("stvn.locator.search.tooltip");
        searchField.getTextEditor().getEmptyText().setText(searchPlaceholder);
        searchField.setToolTipText(searchTooltip);
        searchField.getTextEditor().setToolTipText(searchTooltip);
        searchRow.add(searchField, BorderLayout.CENTER);
        northPanel.add(searchRow);

        var selectButton = new JButton("Select Package (Enter)");
        var navButton = new JButton("Navigate to Declaration (F4)");

        Runnable updateButtonStates = () -> {
            PackageCandidateEntry sel = getSelectedEntry(table, tableModel);
            boolean hasSel = sel != null;
            selectButton.setEnabled(hasSel);
            navButton.setEnabled(hasSel && sel.targetVirtualFile() != null);
            if (sel != null && !sel.canReplaceUseTarget()) {
                selectButton.setText("Locate Declaration (Enter)");
            } else {
                selectButton.setText("Select Package (Enter)");
            }
        };

        Runnable refreshView = () -> {
            boolean includeExternalWorkspace = showExternalWorkspaceCheckBox.isSelected();
            String rawQuery = searchField.getText().trim();
            String lowerQuery = rawQuery.toLowerCase(Locale.ROOT);

            List<PackageCandidateEntry> visible = new ArrayList<>(allEntries.size());
            for (PackageCandidateEntry entry : allEntries) {
                if (!includeExternalWorkspace && entry.originKind() == OriginKind.WORKSPACE_MODULE) {
                    continue;
                }
                if (!lowerQuery.isEmpty() && !matchesFilterQuery(entry, lowerQuery)) {
                    continue;
                }
                visible.add(entry);
            }

            tableModel.setItems(visible);
            table.getEmptyText().setText(
                rawQuery.isEmpty()
                    ? StvnBundle.message("stvn.locator.empty.noPackages")
                    : StvnBundle.message("stvn.locator.empty.noMatches", rawQuery)
            );
            headerLabel.setText(formatTargetSummaryValueText(unresolvedPackage, visible.size()));
            if (table.getRowCount() > 0) {
                int targetViewRow = !lowerQuery.isEmpty() ? table.convertRowIndexToView(0) : 0;
                if (targetViewRow < 0 || targetViewRow >= table.getRowCount()) {
                    targetViewRow = 0;
                }
                StvnPopupTableSupport.selectAndScrollTableRow(table, targetViewRow);
            }
            updateButtonStates.run();
        };

        table.getSelectionModel().addListSelectionListener(e -> updateButtonStates.run());

        Runnable triggerApply = () -> {
            PackageCandidateEntry sel = getSelectedEntry(table, tableModel);
            if (sel != null) {
                onApplySelection.accept(sel);
            }
        };
        Runnable triggerNavigate = () -> {
            PackageCandidateEntry sel = getSelectedEntry(table, tableModel);
            if (sel != null) {
                onNavigateSelected.accept(sel);
            }
        };

        selectButton.addActionListener(e -> triggerApply.run());
        navButton.addActionListener(e -> triggerNavigate.run());
        showExternalWorkspaceCheckBox.addActionListener(e -> refreshView.run());

        searchField.addDocumentListener(new DocumentAdapter() {
            @Override
            protected void textChanged(@NotNull DocumentEvent e) {
                refreshView.run();
            }
        });

        table.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && SwingUtilities.isLeftMouseButton(e)) {
                    triggerApply.run();
                }
            }
        });

        var southPanel = new JPanel(new BorderLayout(JBUI.scale(8), 0));
        var hintLabel = new JBLabel("Enter: Apply  |  F4: Navigate to declaration  |  Esc: Cancel");
        var buttonsPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT, JBUI.scale(6), 0));
        buttonsPanel.add(navButton);
        buttonsPanel.add(selectButton);
        southPanel.add(hintLabel, BorderLayout.WEST);
        southPanel.add(buttonsPanel, BorderLayout.EAST);

        var rootPanel = new JPanel(new BorderLayout(0, JBUI.scale(6)));
        rootPanel.setBorder(JBUI.Borders.empty(8));
        rootPanel.setPreferredSize(new Dimension(JBUI.scale(900), JBUI.scale(420)));
        rootPanel.add(northPanel, BorderLayout.NORTH);
        rootPanel.add(scrollPane, BorderLayout.CENTER);
        rootPanel.add(southPanel, BorderLayout.SOUTH);

        var contentHolder = new LocatorContent[1];
        Runnable progressiveAltRRunnable = () -> {
            var lc = contentHolder[0];
            if (lc != null) {
                lc.invokeProgressiveRightSizeOrFitWindow();
            }
        };
        Runnable directFitWindowRunnable = () -> {
            var lc = contentHolder[0];
            if (lc != null) {
                lc.fitPopupWindowToRowsAndColumns();
            }
        };
        columnManager.setFitWindowAction(directFitWindowRunnable, () -> true);

        Runnable toggleWorkspaceRunnable = () -> {
            if (showExternalWorkspaceCheckBox.isEnabled()) {
                showExternalWorkspaceCheckBox.doClick(0);
            }
        };

        AnAction filterFocusAction = StvnPopupTableSupport.registerFilterFocusShortcuts(
            rootPanel,
            parentDisposable,
            "stvn.locator.filter.focus",
            searchField
        );
        AnAction toggleWorkspaceAction = StvnPopupTableSupport.registerPopupKeyShortcuts(
            rootPanel,
            parentDisposable,
            "stvn.locator.workspace.toggle",
            toggleWorkspaceRunnable,
            StvnPopupTableSupport.ALT_W_KEYSTROKE
        );
        AnAction rightSizeAllUnlockedAction = StvnPopupTableSupport.registerPopupKeyShortcuts(
            rootPanel,
            parentDisposable,
            "stvn.locator.columns.rightSizeAllUnlocked",
            progressiveAltRRunnable,
            StvnPopupTableSupport.ALT_R_KEYSTROKE,
            StvnPopupTableSupport.CTRL_ALT_R_KEYSTROKE
        );
        AnAction fitWindowToContentAction = StvnPopupTableSupport.registerPopupKeyShortcuts(
            rootPanel,
            parentDisposable,
            "stvn.locator.window.fitToRowsAndColumns",
            directFitWindowRunnable,
            StvnPopupTableSupport.ALT_SHIFT_R_KEYSTROKE
        );

        StvnPopupTableSupport.installTypeAnywhereAndNavigationListeners(
            table,
            searchField,
            List.of(rootPanel, showExternalWorkspaceCheckBox, selectButton, navButton),
            triggerApply,
            triggerNavigate
        );

        refreshView.run();
        columnManager.applyInitialContentWidthsIfUnmodified();
        columnManager.markInitialSnapshotComplete();

        LocatorContent built = new LocatorContent(
            rootPanel,
            searchField,
            table,
            tableModel,
            filePrefixLabel,
            fileLabel,
            showExternalWorkspaceCheckBox,
            targetPrefixLabel,
            headerLabel,
            selectButton,
            navButton,
            columnManager,
            filterFocusAction,
            toggleWorkspaceAction,
            rightSizeAllUnlockedAction,
            fitWindowToContentAction,
            popupWindowBridgeRef,
            northPanel,
            southPanel,
            scrollPane,
            StvnBundle.message("stvn.locator.title")
        );
        contentHolder[0] = built;
        return built;
    }

    private static String formatTargetSummaryValueText(String unresolvedPackage, int count) {
        return count == 1
            ? StvnBundle.message("stvn.locator.header.target.value.one", unresolvedPackage)
            : StvnBundle.message("stvn.locator.header.target.value.many", unresolvedPackage, Integer.toString(count));
    }

    private static void applyOrNavigateCandidate(
            Project project,
            @Nullable Editor editor,
            PsiFile hostFile,
            SmartPsiElementPointer<UseTarget> targetPointer,
            PackageCandidateEntry entry
    ) {
        if (!entry.canReplaceUseTarget()) {
            navigateToCandidate(project, entry);
            return;
        }
        WriteCommandAction.runWriteCommandAction(
            project,
            "STVN: Select Package in " + StvnVocabulary.KEYWORD_USE,
            null,
            () -> {
                UseTarget liveTarget = targetPointer.getElement();
                if (liveTarget == null || !liveTarget.isValid()) {
                    return;
                }
                PsiDocumentManager docManager = PsiDocumentManager.getInstance(project);
                Document doc = hostFile.getViewProvider().getDocument();
                if (doc == null) {
                    doc = docManager.getDocument(hostFile);
                }
                if (doc == null) {
                    return;
                }
                if (hostFile.isPhysical()) {
                    docManager.doPostponedOperationsAndUnblockDocument(doc);
                }
                // Step 1: Replace UseTarget first before inserting :include above it so offsets never drift
                var range = liveTarget.getTextRange();
                doc.replaceString(range.getStartOffset(), range.getEndOffset(), entry.packagePath());
                docManager.commitDocument(doc);

                // Step 2: Auto-append module path to :include [...] when choosing an un-included workspace module
                if (entry.originKind() == OriginKind.WORKSPACE_MODULE && entry.relativeIncludePath() != null) {
                    StvnIncludeModuleForPackageQuickFix.insertOrAppendIncludePath(
                        project,
                        hostFile,
                        entry.relativeIncludePath(),
                        entry.targetNormalizedVfPath()
                    );
                }
            }
        );
        if (editor != null && !editor.isDisposed() && !project.isDisposed()) {
            IdeFocusManager.getInstance(project).requestFocus(editor.getContentComponent(), true);
        }
    }

    private static void navigateToCandidate(Project project, PackageCandidateEntry entry) {
        VirtualFile vf = entry.targetVirtualFile();
        if (vf == null || !vf.isValid() || project.isDisposed()) {
            return;
        }
        FileEditorManager.getInstance(project).openTextEditor(
            new OpenFileDescriptor(project, vf, Math.max(0, entry.navigationOffset())),
            true
        );
    }

    private static @Nullable PackageCandidateEntry getSelectedEntry(JBTable table, PackageTableModel model) {
        int visualRow = table.getSelectedRow();
        if (visualRow < 0 || visualRow >= table.getRowCount()) {
            return null;
        }
        int modelRow = table.convertRowIndexToModel(visualRow);
        return modelRow >= 0 && modelRow < model.getRowCount() ? model.getItem(modelRow) : null;
    }

    private static boolean matchesFilterQuery(PackageCandidateEntry entry, String lowerQuery) {
        if (entry.packagePath().toLowerCase(Locale.ROOT).contains(lowerQuery)
                || entry.originLabel().toLowerCase(Locale.ROOT).contains(lowerQuery)
                || entry.exportedSymbolsPreview().toLowerCase(Locale.ROOT).contains(lowerQuery)) {
            return true;
        }
        for (String sym : entry.allExportedSymbols()) {
            if (sym.toLowerCase(Locale.ROOT).contains(lowerQuery)) {
                return true;
            }
        }
        return false;
    }

    private static PackageCandidateEntry buildCandidateEntry(
            DeclaredPackageInfo info,
            OriginKind originKind,
            String originLabel,
            @Nullable String relativeIncludePath,
            String targetNormVfPath,
            @Nullable VirtualFile targetVf,
            boolean canReplaceUseTarget
    ) {
        List<String> symbols = List.copyOf(info.exportedSymbols());
        int count = symbols.size();
        String fullJoinedSymbols = String.join(", ", symbols);
        return new PackageCandidateEntry(
            info.packagePath(),
            originKind,
            originLabel,
            relativeIncludePath,
            targetNormVfPath,
            count,
            fullJoinedSymbols,
            symbols,
            targetVf,
            info.navigationOffset(),
            canReplaceUseTarget
        );
    }

    private static int computeRelevanceRank(PackageCandidateEntry entry, String unresolvedPkg) {
        String cand = entry.packagePath();
        String normUnresolved = unresolvedPkg.trim();
        if (cand.equals(normUnresolved)) {
            return 0;
        }
        String candLower = cand.toLowerCase(Locale.ROOT);
        String targetLower = normUnresolved.toLowerCase(Locale.ROOT);
        if (candLower.equals(targetLower)) {
            return 1;
        }
        if (candLower.startsWith(targetLower) || targetLower.startsWith(candLower)) {
            return 2;
        }
        String lastSeg = extractLeafSegment(targetLower);
        String candLeaf = extractLeafSegment(candLower);
        if (!lastSeg.isEmpty() && (candLeaf.contains(lastSeg) || lastSeg.contains(candLeaf))) {
            return 3;
        }
        int sharedPrefix = sharedPathPrefixSegments(candLower, targetLower);
        if (sharedPrefix > 0) {
            return 4;
        }
        if (levenshteinBounded(candLower, targetLower, 4) <= 3) {
            return 5;
        }
        return 6;
    }

    private static String extractLeafSegment(String pkg) {
        int slash = pkg.lastIndexOf('/');
        if (slash >= 0 && slash + 1 < pkg.length()) {
            return pkg.substring(slash + 1);
        }
        return pkg.startsWith(StvnVocabulary.SIGIL_TYPIC) ? pkg.substring(1) : pkg;
    }

    private static int sharedPathPrefixSegments(String a, String b) {
        String[] partsA = a.replaceFirst("^" + StvnVocabulary.SIGIL_TYPIC, "").split("/");
        String[] partsB = b.replaceFirst("^" + StvnVocabulary.SIGIL_TYPIC, "").split("/");
        int limit = Math.min(partsA.length, partsB.length);
        int shared = 0;
        for (int i = 0; i < limit; i++) {
            if (partsA[i].equals(partsB[i])) {
                shared++;
            } else {
                break;
            }
        }
        return shared;
    }

    private static int levenshteinBounded(String a, String b, int maxDist) {
        if (Math.abs(a.length() - b.length()) > maxDist) {
            return maxDist + 1;
        }
        int[] prev = new int[b.length() + 1];
        int[] curr = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) {
            prev[j] = j;
        }
        for (int i = 1; i <= a.length(); i++) {
            curr[0] = i;
            int rowMin = curr[0];
            char ca = a.charAt(i - 1);
            for (int j = 1; j <= b.length(); j++) {
                int cost = ca == b.charAt(j - 1) ? 0 : 1;
                curr[j] = Math.min(Math.min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
                rowMin = Math.min(rowMin, curr[j]);
            }
            if (rowMin > maxDist) {
                return maxDist + 1;
            }
            int[] tmp = prev;
            prev = curr;
            curr = tmp;
        }
        return prev[b.length()];
    }

    private static int originPriority(OriginKind kind) {
        return switch (kind) {
            case LOCAL_DEFS -> 0;
            case INCLUDED_MODULE -> 1;
            case WORKSPACE_MODULE -> 2;
            case PRELUDE -> 3;
        };
    }

    /**
     * Sortable four-column table model ({@code Package | Origin | Exported Symbols | Symbols})
     * for {@link StvnUsePackageLocatorPopup}.
     */
    public static final class PackageTableModel extends ListTableModel<PackageCandidateEntry> {

        /** Model column index for {@code Package}. */
        public static final int COL_PACKAGE = 0;

        /** Model column index for {@code Origin}. */
        public static final int COL_ORIGIN = 1;

        /** Model column index for {@code Exported Symbols}. */
        public static final int COL_EXPORTED_SYMBOLS = 2;

        /** Model column index for default-locked numeric {@code Symbols} count. */
        public static final int COL_SYMBOLS = 3;

        private static final ColumnInfo<PackageCandidateEntry, String> PACKAGE_COLUMN =
            new ColumnInfo<>(StvnBundle.message("stvn.locator.column.package")) {
                @Override
                public String valueOf(PackageCandidateEntry item) {
                    return item.packagePath();
                }

                @Override
                public @Nullable Comparator<PackageCandidateEntry> getComparator() {
                    return Comparator.comparing(PackageCandidateEntry::packagePath, String.CASE_INSENSITIVE_ORDER);
                }
            };

        private static final ColumnInfo<PackageCandidateEntry, String> ORIGIN_COLUMN =
            new ColumnInfo<>(StvnBundle.message("stvn.locator.column.origin")) {
                @Override
                public String valueOf(PackageCandidateEntry item) {
                    return item.originLabel();
                }

                @Override
                public @Nullable Comparator<PackageCandidateEntry> getComparator() {
                    return Comparator.comparing(PackageCandidateEntry::originLabel, String.CASE_INSENSITIVE_ORDER);
                }
            };

        private static final ColumnInfo<PackageCandidateEntry, String> EXPORTED_SYMBOLS_COLUMN =
            new ColumnInfo<>(StvnBundle.message("stvn.locator.column.exportedSymbols")) {
                @Override
                public String valueOf(PackageCandidateEntry item) {
                    return item.exportedSymbolsPreview();
                }

                @Override
                public @Nullable Comparator<PackageCandidateEntry> getComparator() {
                    return Comparator.comparing(PackageCandidateEntry::exportedSymbolsPreview, String.CASE_INSENSITIVE_ORDER);
                }
            };

        private static final ColumnInfo<PackageCandidateEntry, Integer> SYMBOLS_COUNT_COLUMN =
            new ColumnInfo<>(StvnBundle.message("stvn.locator.column.symbols")) {
                @Override
                public Integer valueOf(PackageCandidateEntry item) {
                    return item.exportedSymbolCount();
                }

                @Override
                public Class<?> getColumnClass() {
                    return Integer.class;
                }

                @Override
                public @Nullable Comparator<PackageCandidateEntry> getComparator() {
                    return Comparator.comparingInt(PackageCandidateEntry::exportedSymbolCount);
                }
            };

        @SuppressWarnings({"rawtypes", "unchecked"})
        private static final ColumnInfo<PackageCandidateEntry, ?>[] COLUMNS = new ColumnInfo[]{
            PACKAGE_COLUMN,
            ORIGIN_COLUMN,
            EXPORTED_SYMBOLS_COLUMN,
            SYMBOLS_COUNT_COLUMN
        };

        /**
         * Constructs a new sortable 4-column table model initialized with {@code items}.
         *
         * @param items initial candidate rows
         */
        public PackageTableModel(List<PackageCandidateEntry> items) {
            super(COLUMNS, items, 0);
        }
    }
}
