package org.stvnadore.plugin.browser;

import com.intellij.diff.requests.SimpleDiffRequest;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.application.Application;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.fileChooser.FileChooserFactory;
import com.intellij.openapi.fileChooser.FileSaverDescriptor;
import com.intellij.openapi.fileChooser.FileSaverDialog;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.ide.CopyPasteManager;
import com.intellij.openapi.options.ShowSettingsUtil;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ProjectRootManager;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.openapi.ui.JBPopupMenu;
import com.intellij.openapi.ui.popup.JBPopup;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VfsUtil;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.vfs.VirtualFileWrapper;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.testFramework.LightVirtualFile;
import com.intellij.ui.DocumentAdapter;
import com.intellij.ui.JBColor;
import com.intellij.ui.PopupHandler;
import com.intellij.ui.SearchTextField;
import com.intellij.ui.SimpleListCellRenderer;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBLoadingPanel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.table.JBTable;
import com.intellij.util.indexing.FileBasedIndex;
import com.intellij.util.ui.JBUI;
import org.jetbrains.annotations.NotNull;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.stvnadore.core.StvnVocabulary;
import org.stvnadore.plugin.StvnBundle;
import org.stvnadore.plugin.actions.StvnVopProjectionService;
import org.stvnadore.plugin.browser.StvnNamespaceBrowserPopup.PopupWindowBridge;
import org.stvnadore.plugin.browser.StvnRemoteRegistryBrowserFilter.CatalogRowView;
import org.stvnadore.plugin.browser.StvnRemoteRegistryBrowserFilter.CatalogSnapshotOutcome;
import org.stvnadore.plugin.browser.StvnRemoteRegistryBrowserFilter.SafeFileNameOutcome;
import org.stvnadore.plugin.repository.PreFlightEvaluationOutcome;
import org.stvnadore.plugin.repository.StvnDiffViewerLauncher;
import org.stvnadore.plugin.repository.StvnRegistryClientFactory;
import org.stvnadore.plugin.repository.StvnRepositoryNotificationHelper;
import org.stvnadore.plugin.repository.StvnSchemaPreFlightService;
import org.stvnadore.plugin.settings.NamespaceEllipsisMode;
import org.stvnadore.plugin.settings.StvnRegistryCredentialStore;
import org.stvnadore.plugin.settings.StvnRegistryProfile;
import org.stvnadore.plugin.settings.StvnRegistryProfileManager;
import org.stvnadore.plugin.settings.StvnRegistrySettingsConfigurable;
import org.stvnadore.plugin.settings.StvnSettings;
import org.stvnadore.plugin.settings.StvnWorkspaceRegistryState;
import org.stvnadore.repository.client.SchemaFetchOutcome;
import org.stvnadore.repository.client.StvnSchemaRegistryClient;
import org.stvnadore.repository.protocol.AuthMode;
import org.stvnadore.repository.protocol.SchemaCatalogEntry;

import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.DefaultComboBoxModel;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.event.DocumentEvent;
import javax.swing.table.JTableHeader;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.datatransfer.StringSelection;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;
import java.util.function.BooleanSupplier;

/**
 * Interactive 5-column {@code STVN Remote Schema Registry} browser popup powered directly by
 * {@link StvnNamespaceColumnManager.ColumnSchemaConfig} and {@link StvnPopupTableSupport}
 * ({@code US-PUB-14} AC 1, AC 2 &amp; {@code D6.2-A}).
 * <p>
 * Supports profile switching, live 5-column search filtering persisted to
 * {@link StvnWorkspaceRegistryState}, off-EDT generation-cancelled {@code :CatalogPage} loading,
 * SHA-256-verified read-only {@link LightVirtualFile} inspection ({@code Enter}), side-by-side
 * active-editor diffing (including pretty-projected modular {@code .stvn_di} buffers), and
 * path-traversal-guarded pure-Unix-{@code LF} {@code .stvn_d} workspace persistence.
 *
 * @since 2.1.0
 */
@NullMarked
public final class StvnRemoteRegistryBrowserPopup {

    private static final String DIMENSION_SERVICE_KEY = "Stvn.RemoteRegistryBrowserPopup";
    private static final int INITIAL_TARGET_VIEWPORT_WIDTH_PX = 960;

    /**
     * Observer callback notified when {@link #showPopup} or {@link #showForPublishedEntry}
     * constructs a {@link RemoteBrowserContent} instance in headless unit test mode.
     *
     * @since 2.1.0
     */
    @FunctionalInterface
    public interface BrowserPopupObserver {
        /**
         * Receives the initialized {@link RemoteBrowserContent} UI model.
         *
         * @param content initialized remote browser content
         */
        void onPopupCreated(RemoteBrowserContent content);
    }

    /**
     * Tier 1 sealed save-destination target supporting both VFS directories and NIO filesystem paths.
     *
     * @since 2.1.0
     */
    public sealed interface SaveTarget permits SaveTarget.VfsDirectoryTarget, SaveTarget.NioFileTarget {
        /**
         * Target file inside an existing workspace {@link VirtualFile} directory.
         *
         * @param directory target VFS parent directory
         * @param fileName  desired target filename
         * @since 2.1.0
         */
        record VfsDirectoryTarget(VirtualFile directory, String fileName) implements SaveTarget {
        }

        /**
         * Target file path selected through {@link FileSaverDialog} or a headless NIO test fixture.
         *
         * @param filePath target filesystem path
         * @since 2.1.0
         */
        record NioFileTarget(Path filePath) implements SaveTarget {
        }
    }

    private static final AtomicReference<Optional<BrowserPopupObserver>> POPUP_OBSERVER_REF =
        new AtomicReference<>(Optional.empty());

    private static final AtomicReference<Optional<BiFunction<Project, String, Optional<SaveTarget>>>>
        TEST_SAVE_TARGET_PROVIDER_REF = new AtomicReference<>(Optional.empty());

    private StvnRemoteRegistryBrowserPopup() {
    }

    /**
     * Installs or clears a headless {@link BrowserPopupObserver} for deterministic inspection of
     * {@link #showPopup} and {@link #showForPublishedEntry} in platform tests.
     *
     * @param observer optional popup observer
     */
    public static void setBrowserPopupObserver(Optional<BrowserPopupObserver> observer) {
        POPUP_OBSERVER_REF.set(observer);
    }

    /**
     * Installs or clears an interceptable {@link SaveTarget} provider for headless verification of
     * {@code Save .stvn_d to Workspace...} without opening native OS file dialogs.
     *
     * @param provider optional save-target provider receiving {@code (project, defaultFileName)}
     */
    public static void setTestSaveTargetProvider(
        Optional<BiFunction<Project, String, Optional<SaveTarget>>> provider
    ) {
        TEST_SAVE_TARGET_PROVIDER_REF.set(provider);
    }

    /**
     * Clears all test observer and save-target hooks.
     */
    public static void resetTestHooks() {
        POPUP_OBSERVER_REF.set(Optional.empty());
        TEST_SAVE_TARGET_PROVIDER_REF.set(Optional.empty());
    }

    /**
     * Opens the Remote Schema Registry Browser popup seeded from the active workspace profile and
     * persisted {@code lastBrowserDomainFilter}.
     *
     * @param project         active IntelliJ project
     * @param contextStvnFile optional active textual STVN virtual file context
     */
    public static void showPopup(Project project, Optional<VirtualFile> contextStvnFile) {
        showPopup(
            project,
            contextStvnFile,
            Optional.empty(),
            Optional.empty(),
            Optional.empty(),
            Optional.empty()
        );
    }

    /**
     * Default post-publish receipt-balloon callback ({@code US-PUB-14} AC 1): persists
     * {@code entry.domain()} into {@link StvnWorkspaceRegistryState} and opens the Remote Schema
     * Registry Browser targeted to {@code targetProfile} with {@code entry.casHash()} pre-selected.
     *
     * @param project       active IntelliJ project
     * @param targetProfile publishing registry profile
     * @param entry         published or rebound schema catalog entry
     */
    public static void showForPublishedEntry(
        Project project,
        StvnRegistryProfile targetProfile,
        SchemaCatalogEntry entry
    ) {
        if (project.isDisposed()) {
            return;
        }
        StvnWorkspaceRegistryState.getInstance(project).setLastBrowserDomainFilter(entry.domain());
        showPopup(
            project,
            Optional.empty(),
            Optional.of(targetProfile.id()),
            Optional.of(entry.domain()),
            Optional.of(entry.casHash()),
            Optional.of(entry.schemaName())
        );
    }

    /**
     * Opens the Remote Schema Registry Browser popup with explicit profile, domain filter, and
     * row highlight preferences.
     *
     * @param project             active IntelliJ project
     * @param contextStvnFile     optional active textual STVN file for diffing
     * @param preferredProfileId  optional profile ID to pre-select
     * @param initialDomainFilter optional initial search query override
     * @param highlightCasHash    optional 64-hex CAS hash to pre-select
     * @param highlightSchemaName optional fallback schema filename to pre-select
     */
    public static void showPopup(
        Project project,
        Optional<VirtualFile> contextStvnFile,
        Optional<String> preferredProfileId,
        Optional<String> initialDomainFilter,
        Optional<String> highlightCasHash,
        Optional<String> highlightSchemaName
    ) {
        if (project.isDisposed()) {
            return;
        }
        Disposable popupDisposable = Disposer.newDisposable(project, "StvnRemoteRegistryBrowserPopup");
        Application app = ApplicationManager.getApplication();
        boolean headlessUnitTest = app == null || app.isUnitTestMode();

        RemoteBrowserContent content = createBrowserContent(
            project,
            contextStvnFile,
            preferredProfileId,
            initialDomainFilter,
            highlightCasHash,
            highlightSchemaName,
            popupDisposable,
            Optional.empty(),
            !headlessUnitTest
        );

        if (headlessUnitTest) {
            content.reloadCatalogNow();
            Optional<BrowserPopupObserver> observerOpt = POPUP_OBSERVER_REF.get();
            if (observerOpt.isPresent()) {
                observerOpt.get().onPopupCreated(content);
            } else {
                Disposer.dispose(popupDisposable);
            }
            return;
        }

        JBPopup popup = JBPopupFactory.getInstance()
            .createComponentPopupBuilder(content.panel(), content.searchField().getTextEditor())
            .setProject(project)
            .setTitle(content.popupTitle())
            .setResizable(true)
            .setMovable(true)
            .setRequestFocus(true)
            .setCancelOnClickOutside(true)
            .setCancelOnOtherWindowOpen(false)
            .setCancelKeyEnabled(true)
            .setDimensionServiceKey(project, DIMENSION_SERVICE_KEY, false)
            .createPopup();

        Disposer.register(popup, popupDisposable);
        content.attachLivePopup(popup);
        popup.showCenteredInCurrentWindow(project);
        content.performInitialAutoFitIfReady();
    }

    /**
     * Constructs a standalone {@link RemoteBrowserContent} UI model bound to {@code parentDisposable}
     * without starting an asynchronous background load (intended for deterministic UI and table tests).
     *
     * @param project             active IntelliJ project
     * @param contextStvnFile     optional active textual STVN file for diffing
     * @param preferredProfileId  optional profile ID to pre-select
     * @param initialDomainFilter optional initial search query override
     * @param highlightCasHash    optional 64-hex CAS hash to pre-select
     * @param highlightSchemaName optional fallback schema filename to pre-select
     * @param parentDisposable    disposable governing shortcuts and cancellation
     * @param initialWindowBridge optional window geometry bridge
     * @return constructed {@link RemoteBrowserContent}
     */
    public static RemoteBrowserContent createBrowserContent(
        Project project,
        Optional<VirtualFile> contextStvnFile,
        Optional<String> preferredProfileId,
        Optional<String> initialDomainFilter,
        Optional<String> highlightCasHash,
        Optional<String> highlightSchemaName,
        Disposable parentDisposable,
        Optional<PopupWindowBridge> initialWindowBridge
    ) {
        return createBrowserContent(
            project,
            contextStvnFile,
            preferredProfileId,
            initialDomainFilter,
            highlightCasHash,
            highlightSchemaName,
            parentDisposable,
            initialWindowBridge,
            false
        );
    }

    /**
     * Encapsulates the constructed Swing hierarchy, 5-column {@link StvnNamespaceColumnManager},
     * profile selector, live {@link SearchTextField}, generation-guarded loader, and action executors
     * for {@link StvnRemoteRegistryBrowserPopup}.
     *
     * @param project                    active IntelliJ project
     * @param disposable                 disposable governing popup resources and cancellation
     * @param panel                      outer root popup panel
     * @param northPanel                 top 3-row header panel
     * @param southPanel                 bottom action button bar panel
     * @param loadingPanel               loading wrapper around {@code scrollPane}
     * @param scrollPane                 scrollable viewport wrapping {@code table}
     * @param table                      5-column {@link JBTable}
     * @param tableModel                 backing {@link StvnRemoteRegistryCatalogTableModel}
     * @param columnManager              shared {@link StvnNamespaceColumnManager}
     * @param profileComboBox            registry profile selector
     * @param refreshButton              catalog refresh button
     * @param configureButton            registry settings button
     * @param statusPrefixLabel          bold {@code Status:} prefix label
     * @param statusValueLabel           dynamic status/error summary label
     * @param searchField                live 5-column {@link SearchTextField}
     * @param openReadOnlyButton         {@code Open Read-Only (Enter)} action button
     * @param diffWithActiveEditorButton {@code Diff with Active Editor} action button
     * @param saveToWorkspaceButton      {@code Save .stvn_d to Workspace...} action button
     * @param copyCasHashButton          {@code Copy CAS Hash} action button
     * @param copyCasUriButton           {@code Copy CAS URI} action button
     * @param filterFocusAction          popup-scoped {@code Alt+F} / {@code Ctrl+F} / {@code Meta+F} shortcut action
     * @param rightSizeAllUnlockedAction popup-scoped 2-stage {@code Alt+R} / {@code Ctrl+Alt+R} shortcut action
     * @param fitWindowToContentAction   popup-scoped 1-step {@code Alt+Shift+R} water-fill fit shortcut action
     * @param popupTitle                 localized popup window title
     * @param popupWindowBridgeRef       mutable reference to the active {@link PopupWindowBridge}
     * @param livePopupRef               mutable reference to the enclosing {@link JBPopup}, when shown interactively
     * @param snapshotLoaded             {@code true} once at least one catalog load cycle has completed
     * @param initialAutoFitApplied      idempotent latch ensuring initial center-preserving water-fill runs once
     * @param popupDisposed              cancellation latch flipped on disposal
     * @param loadGeneration             monotonic counter cancelling superseded profile loads
     * @param allLoadedRowsRef           latest unfiltered sorted {@link CatalogRowView} list
     * @param serverTotalCountRef        latest server-reported {@code totalCount}
     * @param pendingHighlightCasRef     optional CAS hash to select upon next load
     * @param pendingHighlightNameRef    optional fallback schema name to select upon next load
     * @param contextStvnFile            optional originating textual STVN file
     * @param syncReloadRunner           synchronous reload callback
     * @param asyncReloadRunner          asynchronous off-EDT reload callback
     * @param filterApplyRunner          in-memory filter &amp; selection refresh callback
     * @since 2.1.0
     */
    public record RemoteBrowserContent(
        Project project,
        Disposable disposable,
        JPanel panel,
        JPanel northPanel,
        JPanel southPanel,
        JBLoadingPanel loadingPanel,
        JBScrollPane scrollPane,
        JBTable table,
        StvnRemoteRegistryCatalogTableModel tableModel,
        StvnNamespaceColumnManager columnManager,
        ComboBox<StvnRegistryProfile> profileComboBox,
        JButton refreshButton,
        JButton configureButton,
        JBLabel statusPrefixLabel,
        JBLabel statusValueLabel,
        SearchTextField searchField,
        JButton openReadOnlyButton,
        JButton diffWithActiveEditorButton,
        JButton saveToWorkspaceButton,
        JButton copyCasHashButton,
        JButton copyCasUriButton,
        AnAction filterFocusAction,
        AnAction rightSizeAllUnlockedAction,
        AnAction fitWindowToContentAction,
        String popupTitle,
        AtomicReference<@Nullable PopupWindowBridge> popupWindowBridgeRef,
        AtomicReference<Optional<JBPopup>> livePopupRef,
        AtomicBoolean snapshotLoaded,
        AtomicBoolean initialAutoFitApplied,
        AtomicBoolean popupDisposed,
        AtomicLong loadGeneration,
        AtomicReference<List<CatalogRowView>> allLoadedRowsRef,
        AtomicReference<Integer> serverTotalCountRef,
        AtomicReference<Optional<String>> pendingHighlightCasRef,
        AtomicReference<Optional<String>> pendingHighlightNameRef,
        Optional<VirtualFile> contextStvnFile,
        Runnable syncReloadRunner,
        Runnable asyncReloadRunner,
        Runnable filterApplyRunner
    ) {
        /**
         * Attaches a live {@link JBPopup} and its geometry bridge after interactive popup creation.
         *
         * @param popup live {@link JBPopup}
         */
        public void attachLivePopup(JBPopup popup) {
            livePopupRef.set(Optional.of(popup));
            popupWindowBridgeRef.set(StvnPopupTableSupport.createJbPopupWindowBridge(popup, panel));
        }

        /**
         * Reloads the selected profile's catalog synchronously on the calling thread and updates
         * table rows, selection, initial column widths, and status text.
         */
        public void reloadCatalogNow() {
            syncReloadRunner.run();
        }

        /**
         * Triggers an asynchronous off-EDT catalog reload guarded by {@link #loadGeneration()}.
         */
        public void triggerAsyncCatalogLoad() {
            asyncReloadRunner.run();
        }

        /**
         * Re-applies the current {@link SearchTextField} query in memory across all loaded rows.
         */
        public void reapplyFilterNow() {
            filterApplyRunner.run();
        }

        /**
         * Returns the currently selected {@link StvnRegistryProfile} in {@link #profileComboBox()}.
         *
         * @return selected registry profile, if any
         */
        public Optional<StvnRegistryProfile> selectedProfile() {
            Object raw = profileComboBox.getSelectedItem();
            return raw instanceof StvnRegistryProfile p ? Optional.of(p) : Optional.empty();
        }

        /**
         * Returns the currently selected {@link CatalogRowView} in {@link #table()}, accounting for
         * active {@code TableRowSorter} view-to-model index conversion.
         *
         * @return selected catalog row view, if any
         */
        public Optional<CatalogRowView> selectedRow() {
            int viewRow = table.getSelectedRow();
            if (viewRow < 0 || viewRow >= table.getRowCount()) {
                return Optional.empty();
            }
            int modelRow = table.convertRowIndexToModel(viewRow);
            if (modelRow < 0 || modelRow >= tableModel.getRowCount()) {
                return Optional.empty();
            }
            return Optional.of(tableModel.getItem(modelRow));
        }

        /**
         * Executes the automatic initial center-preserving {@link StvnColumnWaterFillSolver} column
         * and window fit once catalog loading and {@link PopupWindowBridge} bounds are available.
         *
         * @return {@code true} if the initial water-fill fit is now applied
         */
        public boolean performInitialAutoFitIfReady() {
            if (!snapshotLoaded.get()) {
                return false;
            }
            PopupWindowBridge bridge = popupWindowBridgeRef.get();
            if (bridge == null || bridge.getCurrentBounds() == null) {
                return false;
            }
            if (columnManager.hasUserCustomizedWidths()) {
                initialAutoFitApplied.set(true);
                return false;
            }
            if (!initialAutoFitApplied.compareAndSet(false, true)) {
                return true;
            }
            StvnPopupTableSupport.fitPopupWindowToRowsAndColumns(
                bridge,
                panel,
                northPanel,
                southPanel,
                scrollPane,
                table,
                columnManager,
                true
            );
            return true;
        }

        /**
         * Executes the 2-stage progressive {@code Alt+R} / {@code Ctrl+Alt+R} workflow:
         * Stage 1 right-sizes unlocked columns in place; Stage 2 fits the popup window to rows and columns.
         */
        public void invokeProgressiveRightSizeOrFitWindow() {
            if (!snapshotLoaded.get()) {
                return;
            }
            if (columnManager.hasAnyUnlockedColumn() && !columnManager.areAllUnlockedColumnsRightSized()) {
                columnManager.rightSizeAllUnlockedColumns();
                return;
            }
            fitPopupWindowToRowsAndColumns();
        }

        /**
         * Executes 1-step {@code Alt+Shift+R} water-filling column and popup window fitting.
         */
        public void fitPopupWindowToRowsAndColumns() {
            if (!snapshotLoaded.get()) {
                return;
            }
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
         * Fetches and cryptographically verifies the selected row's {@code .stvn_d} schema by Document
         * CAS Hash and opens it in a read-only {@link LightVirtualFile} editor ({@code Enter}).
         *
         * @return opened read-only {@link LightVirtualFile}, or empty when blocked or cancelled
         */
        public Optional<LightVirtualFile> executeOpenReadOnlyNow() {
            Optional<StvnRegistryProfile> profileOpt = selectedProfile();
            Optional<CatalogRowView> rowOpt = selectedRow();
            if (profileOpt.isEmpty() || rowOpt.isEmpty() || project.isDisposed()) {
                return Optional.empty();
            }
            StvnRegistryProfile profile = profileOpt.get();
            CatalogRowView row = rowOpt.get();
            Optional<String> verifiedOpt = fetchVerifiedRemoteText(profile, row);
            if (verifiedOpt.isEmpty()) {
                return Optional.empty();
            }
            cancelLivePopupIfShowing();
            return Optional.of(
                StvnDiffViewerLauncher.openVerifiedRemoteSchemaInReadOnlyEditor(
                    project,
                    row.schemaName(),
                    verifiedOpt.get()
                )
            );
        }

        /**
         * Fetches and cryptographically verifies the selected row's {@code .stvn_d} schema and opens
         * IntelliJ's side-by-side {@code DiffManager} against the active textual STVN editor (comparing
         * against the 2-space pretty-projected hermetic {@code .stvn_d} when the active local buffer is
         * a valid modular {@code .stvn_di}).
         *
         * @return constructed {@link SimpleDiffRequest}, or empty when blocked or unavailable
         */
        public Optional<SimpleDiffRequest> executeDiffWithActiveEditorNow() {
            Optional<StvnRegistryProfile> profileOpt = selectedProfile();
            Optional<CatalogRowView> rowOpt = selectedRow();
            Optional<VirtualFile> localVfOpt = resolveEffectiveLocalStvnFile(project, contextStvnFile);
            if (profileOpt.isEmpty() || rowOpt.isEmpty() || localVfOpt.isEmpty() || project.isDisposed()) {
                return Optional.empty();
            }
            StvnRegistryProfile profile = profileOpt.get();
            CatalogRowView row = rowOpt.get();
            VirtualFile localFile = localVfOpt.get();

            Optional<String> verifiedRemoteOpt = fetchVerifiedRemoteText(profile, row);
            if (verifiedRemoteOpt.isEmpty()) {
                return Optional.empty();
            }

            LocalDiffCandidate localCandidate = prepareLocalDiffCandidate(project, localFile);
            String dialogTitle = StvnBundle.message("stvn.registry.browser.diff.title", row.schemaName());
            String remoteTitle = StvnBundle.message(
                "stvn.registry.conflict.diff.remote.title",
                row.schemaName(),
                abbreviateCas(row.casHash())
            );

            cancelLivePopupIfShowing();
            SimpleDiffRequest diffRequest = StvnDiffViewerLauncher.showSideBySideDiff(
                project,
                dialogTitle,
                remoteTitle,
                verifiedRemoteOpt.get(),
                localCandidate.title(),
                localCandidate.sourceText()
            );
            return Optional.of(diffRequest);
        }

        /**
         * Validates {@code row.schemaName()} against path traversal, fetches and cryptographically
         * verifies the remote {@code .stvn_d} schema by CAS hash, prompts for destination via
         * {@link FileSaverDialog} (or the test save hook), writes pure Unix {@code LF} UTF-8 bytes
         * without BOM inside a named {@link WriteCommandAction}, refreshes VFS, and opens the saved
         * workspace {@code .stvn_d} file in {@link FileEditorManager}.
         *
         * @return saved workspace {@link VirtualFile}, or empty when blocked or cancelled
         */
        public Optional<VirtualFile> executeSaveToWorkspaceNow() {
            Optional<StvnRegistryProfile> profileOpt = selectedProfile();
            Optional<CatalogRowView> rowOpt = selectedRow();
            if (profileOpt.isEmpty() || rowOpt.isEmpty() || project.isDisposed()) {
                return Optional.empty();
            }
            StvnRegistryProfile profile = profileOpt.get();
            CatalogRowView row = rowOpt.get();

            SafeFileNameOutcome nameCheck =
                StvnRemoteRegistryBrowserFilter.sanitizeWorkspaceSaveFileName(row.schemaName());
            if (nameCheck instanceof SafeFileNameOutcome.Rejected(var reason)) {
                reportBrowserError(StvnBundle.message("stvn.registry.browser.save.failed.title"), reason);
                return Optional.empty();
            }
            String safeDefaultFileName = ((SafeFileNameOutcome.Valid) nameCheck).fileName();

            Optional<String> verifiedRemoteOpt = fetchVerifiedRemoteText(profile, row);
            if (verifiedRemoteOpt.isEmpty()) {
                return Optional.empty();
            }
            String pureLfContent = normalizePureUnixLf(verifiedRemoteOpt.get());

            Optional<SaveTarget> saveTargetOpt = promptForSaveTarget(project, contextStvnFile, safeDefaultFileName);
            if (saveTargetOpt.isEmpty()) {
                return Optional.empty();
            }

            Optional<VirtualFile> writtenOpt = writeVerifiedDefsToWorkspace(
                project,
                saveTargetOpt.get(),
                pureLfContent,
                this::reportBrowserError
            );
            if (writtenOpt.isPresent()) {
                cancelLivePopupIfShowing();
                FileEditorManager.getInstance(project).openFile(writtenOpt.get(), true);
            }
            return writtenOpt;
        }

        /**
         * Copies the selected row's 64-character lowercase SHA-256 Document CAS Hash to the clipboard.
         *
         * @return copied CAS hash, or empty if no row is selected
         */
        public Optional<String> executeCopyCasHashNow() {
            Optional<CatalogRowView> rowOpt = selectedRow();
            if (rowOpt.isEmpty()) {
                return Optional.empty();
            }
            String cas = rowOpt.get().casHash().trim();
            CopyPasteManager.getInstance().setContents(new StringSelection(cas));
            return Optional.of(cas);
        }

        /**
         * Copies the selected row's canonical REST CAS URI ({@code <baseUrl>/api/v1/schemas/cas/<casHash>})
         * to the clipboard.
         *
         * @return copied CAS URI, or empty if no profile or row is selected
         */
        public Optional<String> executeCopyCasUriNow() {
            Optional<StvnRegistryProfile> profileOpt = selectedProfile();
            Optional<CatalogRowView> rowOpt = selectedRow();
            if (profileOpt.isEmpty() || rowOpt.isEmpty()) {
                return Optional.empty();
            }
            String uri = StvnRepositoryNotificationHelper.buildCasEndpointUri(
                profileOpt.get(),
                rowOpt.get().casHash()
            );
            CopyPasteManager.getInstance().setContents(new StringSelection(uri));
            return Optional.of(uri);
        }

        private Optional<String> fetchVerifiedRemoteText(StvnRegistryProfile profile, CatalogRowView row) {
            StvnRegistryCredentialStore credentialStore =
                StvnRegistryProfileManager.getInstance(project).credentialStore();
            Optional<SchemaFetchOutcome> fetchedOpt =
                StvnDiffViewerLauncher.fetchRemoteSchemaByCasUnderProgress(
                    project,
                    profile,
                    credentialStore,
                    row.casHash()
                );
            if (fetchedOpt.isEmpty()) {
                return Optional.empty();
            }
            return switch (fetchedOpt.get()) {
                case SchemaFetchOutcome.FoundText found -> Optional.of(found.stvnDefsSource());
                case SchemaFetchOutcome.TamperedPayloadRejected tampered -> {
                    String msg = StvnBundle.message(
                        "stvn.registry.conflict.diff.tampered",
                        tampered.expectedHash(),
                        tampered.computedHash()
                    );
                    reportBrowserError(StvnBundle.message("stvn.registry.browser.tampered.title"), msg);
                    yield Optional.empty();
                }
                case SchemaFetchOutcome.NotFound notFound -> {
                    String msg = "Remote schema CAS '" + notFound.key() + "' was not found in registry '"
                        + profile.name() + "'.";
                    reportBrowserError(StvnBundle.message("stvn.registry.browser.title"), msg);
                    yield Optional.empty();
                }
                case SchemaFetchOutcome.AuthenticationFailed auth -> {
                    String msg = StvnBundle.message("stvn.registry.browser.status.auth.failed", auth.message());
                    reportBrowserError(StvnBundle.message("stvn.registry.browser.title"), msg);
                    yield Optional.empty();
                }
                case SchemaFetchOutcome.InsecureTransportBlocked blocked -> {
                    String msg = StvnBundle.message(
                        "stvn.registry.browser.status.insecure.blocked",
                        blocked.targetUrl()
                    );
                    reportBrowserError(StvnBundle.message("stvn.registry.browser.title"), msg);
                    yield Optional.empty();
                }
                case SchemaFetchOutcome.TransportFailure transport -> {
                    String msg = StvnBundle.message(
                        "stvn.registry.browser.status.unreachable",
                        profile.name(),
                        transport.reason()
                    );
                    reportBrowserError(StvnBundle.message("stvn.registry.browser.title"), msg);
                    yield Optional.empty();
                }
                case SchemaFetchOutcome.FoundBinary ignored -> {
                    reportBrowserError(
                        StvnBundle.message("stvn.registry.browser.title"),
                        "Unexpected binary response when textual STVN schema source was requested."
                    );
                    yield Optional.empty();
                }
                case SchemaFetchOutcome.AmbiguousWireType ambiguous -> {
                    reportBrowserError(
                        StvnBundle.message("stvn.registry.browser.title"),
                        "Ambiguous wire digest response for '" + ambiguous.error().lookupKey() + "'."
                    );
                    yield Optional.empty();
                }
            };
        }

        private void reportBrowserError(String title, String plainMessage) {
            statusValueLabel.setForeground(JBColor.RED);
            statusValueLabel.setText(plainMessage);
            StvnRepositoryNotificationHelper.showTransportOrAuthFailure(project, title, plainMessage);
        }

        private void cancelLivePopupIfShowing() {
            livePopupRef.get().ifPresent(popup -> {
                if (!popup.isDisposed()) {
                    popup.cancel();
                }
            });
        }
    }

    private record LocalDiffCandidate(String title, String sourceText) {
    }

    private interface ErrorReporter {
        void report(String title, String plainMessage);
    }

    private static RemoteBrowserContent createBrowserContent(
        Project project,
        Optional<VirtualFile> contextStvnFile,
        Optional<String> preferredProfileId,
        Optional<String> initialDomainFilter,
        Optional<String> highlightCasHash,
        Optional<String> highlightSchemaName,
        Disposable parentDisposable,
        Optional<PopupWindowBridge> initialWindowBridge,
        boolean autoStartAsyncLoad
    ) {
        var tableModel = new StvnRemoteRegistryCatalogTableModel(List.of());
        var popupWindowBridgeRef = new AtomicReference<@Nullable PopupWindowBridge>(
            initialWindowBridge.orElse(null)
        );
        var livePopupRef = new AtomicReference<Optional<JBPopup>>(Optional.empty());
        var snapshotLoaded = new AtomicBoolean(false);
        var initialAutoFitApplied = new AtomicBoolean(false);
        var popupDisposed = new AtomicBoolean(false);
        var loadGeneration = new AtomicLong(0L);
        var allLoadedRowsRef = new AtomicReference<List<CatalogRowView>>(List.of());
        var serverTotalCountRef = new AtomicReference<>(0);
        var pendingHighlightCasRef = new AtomicReference<>(highlightCasHash);
        var pendingHighlightNameRef = new AtomicReference<>(highlightSchemaName);
        var suppressProfileComboEvents = new AtomicBoolean(false);

        Disposer.register(parentDisposable, () -> {
            popupDisposed.set(true);
            loadGeneration.incrementAndGet();
        });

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
        table.getEmptyText().setText(StvnBundle.message("stvn.registry.browser.empty.no.schemas"));

        var scrollPane = new JBScrollPane(table);
        var columnSchema = new StvnNamespaceColumnManager.ColumnSchemaConfig(
            -1,
            StvnRemoteRegistryCatalogTableModel.COL_SCHEMA_NAME,
            INITIAL_TARGET_VIEWPORT_WIDTH_PX,
            new int[]{130, 230, 210, 195, 195},
            new int[]{180, 320, 260, 240, 220},
            new int[]{100, 170, 165, 150, 165},
            StvnRemoteRegistryBrowserPopup::resolveColumnHeaderTooltip,
            modelCol -> Optional.of(
                (modelCol == StvnRemoteRegistryCatalogTableModel.COL_CAS_HASH
                        || modelCol == StvnRemoteRegistryCatalogTableModel.COL_SUPERSEDES)
                    ? NamespaceEllipsisMode.MIDDLE
                    : NamespaceEllipsisMode.TRAILING
            )
        );
        var columnManager = new StvnNamespaceColumnManager(table, scrollPane, tableModel, columnSchema);
        StvnSettings stvnSettings = StvnSettings.getInstance(project);
        columnManager.setEllipsisSettingsSuppliers(
            stvnSettings::getBrowserEllipsisMode,
            stvnSettings::getBrowserPreservedSuffixChars
        );
        columnManagerHolder[0] = columnManager;

        var panel = new JPanel(new BorderLayout(0, JBUI.scale(6)));
        panel.setBorder(JBUI.Borders.empty(8));
        panel.setPreferredSize(new Dimension(JBUI.scale(980), JBUI.scale(480)));

        var northPanel = new JPanel();
        northPanel.setLayout(new BoxLayout(northPanel, BoxLayout.Y_AXIS));
        northPanel.setBorder(JBUI.Borders.empty());

        // Row 1: Registry profile selector + Refresh + Configure...
        var profileRow = new JPanel(new BorderLayout(JBUI.scale(8), 0));
        profileRow.setBorder(JBUI.Borders.empty());
        profileRow.setAlignmentX(Component.LEFT_ALIGNMENT);

        var registryPrefixLabel = StvnPopupTableSupport.createBoldPrefixLabel(
            StvnBundle.message("stvn.registry.browser.header.registry.prefix")
        );
        profileRow.add(registryPrefixLabel, BorderLayout.WEST);

        var profileComboModel = new DefaultComboBoxModel<StvnRegistryProfile>();
        var profileComboBox = new ComboBox<>(profileComboModel);
        profileComboBox.setRenderer(SimpleListCellRenderer.create("", profile -> {
            if (profile == null) {
                return "";
            }
            String tierText = StvnBundle.message(profile.tier().bundleKey());
            return profile.name() + " [" + tierText + "] \u2014 " + profile.baseUrl();
        }));
        populateProfileCombo(project, profileComboModel, profileComboBox, preferredProfileId, suppressProfileComboEvents);
        profileRow.add(profileComboBox, BorderLayout.CENTER);

        var topButtonsPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT, JBUI.scale(4), 0));
        topButtonsPanel.setBorder(JBUI.Borders.empty());
        topButtonsPanel.setOpaque(false);
        var refreshButton = new JButton(StvnBundle.message("stvn.registry.browser.button.refresh"));
        var configureButton = new JButton(StvnBundle.message("stvn.registry.browser.button.configure"));
        topButtonsPanel.add(refreshButton);
        topButtonsPanel.add(configureButton);
        profileRow.add(topButtonsPanel, BorderLayout.EAST);
        northPanel.add(profileRow);

        Component strut1 = Box.createVerticalStrut(JBUI.scale(4));
        if (strut1 instanceof JComponent jc1) {
            jc1.setAlignmentX(Component.LEFT_ALIGNMENT);
        }
        northPanel.add(strut1);

        // Row 2: Status summary / STE remediation banner
        var statusRow = new JPanel(new BorderLayout(JBUI.scale(6), 0));
        statusRow.setBorder(JBUI.Borders.empty());
        statusRow.setAlignmentX(Component.LEFT_ALIGNMENT);
        var statusPrefixLabel = StvnPopupTableSupport.createBoldPrefixLabel(
            StvnBundle.message("stvn.registry.browser.header.status.prefix")
        );
        var statusValueLabel = StvnPopupTableSupport.createPlainHeaderValueLabel("");
        Color defaultStatusColor = statusValueLabel.getForeground();
        statusRow.add(statusPrefixLabel, BorderLayout.WEST);
        statusRow.add(statusValueLabel, BorderLayout.CENTER);
        northPanel.add(statusRow);

        Component strut2 = Box.createVerticalStrut(JBUI.scale(4));
        if (strut2 instanceof JComponent jc2) {
            jc2.setAlignmentX(Component.LEFT_ALIGNMENT);
        }
        northPanel.add(strut2);

        // Row 3: Live 5-column SearchTextField seeded from initialDomainFilter or StvnWorkspaceRegistryState
        var searchField = new SearchTextField(false);
        String searchTooltip = StvnBundle.message("stvn.registry.browser.search.tooltip");
        searchField.setToolTipText(searchTooltip);
        searchField.getTextEditor().setToolTipText(searchTooltip);
        searchField.getTextEditor().getEmptyText().setText(
            StvnBundle.message("stvn.registry.browser.search.placeholder")
        );
        searchField.setAlignmentX(Component.LEFT_ALIGNMENT);
        String seededQuery = initialDomainFilter.orElseGet(
            () -> StvnWorkspaceRegistryState.getInstance(project).getLastBrowserDomainFilter()
        );
        if (!seededQuery.isEmpty()) {
            searchField.setText(seededQuery);
        }
        northPanel.add(searchField);

        // Center: JBLoadingPanel wrapping scrollPane
        var loadingPanel = new JBLoadingPanel(new BorderLayout(), parentDisposable, 150);
        loadingPanel.add(scrollPane, BorderLayout.CENTER);

        // South: Action bar buttons
        var southPanel = new JPanel(new FlowLayout(FlowLayout.RIGHT, JBUI.scale(6), 0));
        southPanel.setBorder(JBUI.Borders.emptyTop(2));
        var openReadOnlyButton = new JButton(StvnBundle.message("stvn.registry.browser.button.open.readonly"));
        var diffWithActiveButton = new JButton(StvnBundle.message("stvn.registry.browser.button.diff.active"));
        var saveToWorkspaceButton = new JButton(StvnBundle.message("stvn.registry.browser.button.save.workspace"));
        var copyCasHashButton = new JButton(StvnBundle.message("stvn.registry.browser.button.copy.hash"));
        var copyCasUriButton = new JButton(StvnBundle.message("stvn.registry.browser.button.copy.uri"));
        southPanel.add(copyCasHashButton);
        southPanel.add(copyCasUriButton);
        southPanel.add(diffWithActiveButton);
        southPanel.add(saveToWorkspaceButton);
        southPanel.add(openReadOnlyButton);

        panel.add(northPanel, BorderLayout.NORTH);
        panel.add(loadingPanel, BorderLayout.CENTER);
        panel.add(southPanel, BorderLayout.SOUTH);

        var contentHolder = new RemoteBrowserContent[1];

        Runnable updateButtonStates = () -> {
            var content = contentHolder[0];
            boolean hasProfile = profileComboBox.getSelectedItem() instanceof StvnRegistryProfile;
            boolean hasSelectedRow = content != null && content.selectedRow().isPresent();
            boolean hasActiveLocalStvn = resolveEffectiveLocalStvnFile(project, contextStvnFile).isPresent();
            refreshButton.setEnabled(hasProfile && !popupDisposed.get());
            openReadOnlyButton.setEnabled(hasProfile && hasSelectedRow);
            diffWithActiveButton.setEnabled(hasProfile && hasSelectedRow && hasActiveLocalStvn);
            saveToWorkspaceButton.setEnabled(hasProfile && hasSelectedRow);
            copyCasHashButton.setEnabled(hasSelectedRow);
            copyCasUriButton.setEnabled(hasProfile && hasSelectedRow);
        };

        Runnable applyFilterAndSelection = () -> {
            List<CatalogRowView> allRows = allLoadedRowsRef.get();
            String query = searchField.getText();
            Optional<String> previouslySelectedCas = Optional.empty();
            int existingViewRow = table.getSelectedRow();
            if (existingViewRow >= 0 && existingViewRow < table.getRowCount()) {
                int existingModelRow = table.convertRowIndexToModel(existingViewRow);
                if (existingModelRow >= 0 && existingModelRow < tableModel.getRowCount()) {
                    previouslySelectedCas = Optional.of(tableModel.getItem(existingModelRow).casHash());
                }
            }

            List<CatalogRowView> filtered = StvnRemoteRegistryBrowserFilter.filterRows(allRows, query);
            tableModel.updateView(filtered);

            if (allRows.isEmpty()) {
                table.getEmptyText().setText(StvnBundle.message("stvn.registry.browser.empty.no.schemas"));
            } else if (filtered.isEmpty()) {
                table.getEmptyText().setText(
                    StvnBundle.message("stvn.registry.browser.empty.no.matches", query.trim())
                );
            }

            Object selObj = profileComboBox.getSelectedItem();
            if (selObj instanceof StvnRegistryProfile activeProfile && snapshotLoaded.get()) {
                String tierLabel = StvnBundle.message(activeProfile.tier().bundleKey());
                statusValueLabel.setForeground(defaultStatusColor);
                if (query.trim().isEmpty()) {
                    statusValueLabel.setText(StvnBundle.message(
                        "stvn.registry.browser.status.loaded.all",
                        activeProfile.name(),
                        tierLabel,
                        allRows.size()
                    ));
                } else {
                    statusValueLabel.setText(StvnBundle.message(
                        "stvn.registry.browser.status.loaded.filtered",
                        activeProfile.name(),
                        tierLabel,
                        filtered.size(),
                        allRows.size()
                    ));
                }
            }

            if (!filtered.isEmpty()) {
                Optional<String> reqCas = pendingHighlightCasRef.getAndSet(Optional.empty());
                Optional<String> reqName = pendingHighlightNameRef.getAndSet(Optional.empty());
                int targetModelIdx = -1;
                if (reqCas.isPresent() || reqName.isPresent()) {
                    targetModelIdx = StvnRemoteRegistryBrowserFilter.findHighlightRowIndex(filtered, reqCas, reqName);
                }
                if (targetModelIdx < 0 && previouslySelectedCas.isPresent()) {
                    targetModelIdx = StvnRemoteRegistryBrowserFilter.findHighlightRowIndex(
                        filtered,
                        previouslySelectedCas,
                        Optional.empty()
                    );
                }
                int chosenModelIdx = targetModelIdx >= 0 ? targetModelIdx : 0;
                int chosenViewIdx = table.convertRowIndexToView(chosenModelIdx);
                if (chosenViewIdx < 0) {
                    chosenViewIdx = 0;
                }
                StvnPopupTableSupport.selectAndScrollTableRow(table, chosenViewIdx);
            }
            updateButtonStates.run();
        };

        // Helper applying a finished CatalogSnapshotOutcome onto UI components
        var applyOutcomeToUi = new OutcomeConsumer() {
            @Override
            public void accept(StvnRegistryProfile profile, CatalogSnapshotOutcome outcome) {
                loadingPanel.stopLoading();
                switch (outcome) {
                    case CatalogSnapshotOutcome.Loaded(var rows, var totalCount) -> {
                        allLoadedRowsRef.set(rows);
                        serverTotalCountRef.set(totalCount);
                        snapshotLoaded.set(true);
                        applyFilterAndSelection.run();
                        if (table.getRowCount() > 0) {
                            columnManager.applyInitialContentWidthsIfUnmodified();
                        } else {
                            columnManager.markInitialSnapshotComplete();
                        }
                        var bc = contentHolder[0];
                        if (bc != null) {
                            bc.performInitialAutoFitIfReady();
                        }
                    }
                    case CatalogSnapshotOutcome.Cancelled() -> {
                        // Superseded by newer profile selection or popup disposal
                    }
                    case CatalogSnapshotOutcome.AuthenticationFailed(var message) -> {
                        clearRowsWithError(
                            StvnBundle.message("stvn.registry.browser.status.auth.failed", message)
                        );
                    }
                    case CatalogSnapshotOutcome.InsecureTransportBlocked(var targetUrl) -> {
                        clearRowsWithError(
                            StvnBundle.message("stvn.registry.browser.status.insecure.blocked", targetUrl)
                        );
                    }
                    case CatalogSnapshotOutcome.BadRequest(var message) -> {
                        clearRowsWithError(message);
                    }
                    case CatalogSnapshotOutcome.TransportFailure(var ignoredEndpoint, var reason) -> {
                        clearRowsWithError(
                            StvnBundle.message("stvn.registry.browser.status.unreachable", profile.name(), reason)
                        );
                    }
                }
                updateButtonStates.run();
            }

            private void clearRowsWithError(String steError) {
                allLoadedRowsRef.set(List.of());
                serverTotalCountRef.set(0);
                snapshotLoaded.set(true);
                tableModel.updateView(List.of());
                statusValueLabel.setForeground(JBColor.RED);
                statusValueLabel.setText(steError);
                table.getEmptyText().setText(steError);
                columnManager.markInitialSnapshotComplete();
            }
        };

        Runnable syncReloadRunner = () -> {
            long gen = loadGeneration.incrementAndGet();
            if (popupDisposed.get() || project.isDisposed()) {
                return;
            }
            Object selected = profileComboBox.getSelectedItem();
            if (!(selected instanceof StvnRegistryProfile profile)) {
                allLoadedRowsRef.set(List.of());
                tableModel.updateView(List.of());
                snapshotLoaded.set(true);
                String msg = StvnBundle.message("stvn.registry.browser.status.no.profiles");
                statusValueLabel.setForeground(JBColor.RED);
                statusValueLabel.setText(msg);
                table.getEmptyText().setText(msg);
                updateButtonStates.run();
                return;
            }
            StvnRegistryCredentialStore credentialStore =
                StvnRegistryProfileManager.getInstance(project).credentialStore();
            if (profile.authMode() == AuthMode.API_TOKEN
                    && credentialStore.getBearerToken(profile.id()).isEmpty()) {
                allLoadedRowsRef.set(List.of());
                tableModel.updateView(List.of());
                snapshotLoaded.set(true);
                String msg = StvnBundle.message("stvn.registry.browser.status.missing.token", profile.name());
                statusValueLabel.setForeground(JBColor.RED);
                statusValueLabel.setText(msg);
                table.getEmptyText().setText(msg);
                updateButtonStates.run();
                return;
            }

            BooleanSupplier cancelCheck = () ->
                popupDisposed.get() || loadGeneration.get() != gen || project.isDisposed();
            CatalogSnapshotOutcome outcome;
            try (StvnSchemaRegistryClient client = StvnRegistryClientFactory.createClient(profile, credentialStore)) {
                outcome = StvnRemoteRegistryBrowserFilter.fetchAllCatalogPages(client, cancelCheck);
            }
            if (cancelCheck.getAsBoolean()) {
                return;
            }
            applyOutcomeToUi.accept(profile, outcome);
        };

        Runnable asyncReloadRunner = () -> {
            Application app = ApplicationManager.getApplication();
            if (app == null || app.isUnitTestMode()) {
                syncReloadRunner.run();
                return;
            }
            long gen = loadGeneration.incrementAndGet();
            if (popupDisposed.get() || project.isDisposed()) {
                return;
            }
            Object selected = profileComboBox.getSelectedItem();
            if (!(selected instanceof StvnRegistryProfile profile)) {
                syncReloadRunner.run();
                return;
            }
            StvnRegistryCredentialStore credentialStore =
                StvnRegistryProfileManager.getInstance(project).credentialStore();
            if (profile.authMode() == AuthMode.API_TOKEN
                    && credentialStore.getBearerToken(profile.id()).isEmpty()) {
                syncReloadRunner.run();
                return;
            }

            statusValueLabel.setForeground(defaultStatusColor);
            statusValueLabel.setText(StvnBundle.message("stvn.registry.browser.status.loading", profile.name()));
            loadingPanel.setLoadingText(StvnBundle.message("stvn.registry.browser.loading.text", profile.name()));
            loadingPanel.startLoading();
            updateButtonStates.run();

            BooleanSupplier cancelCheck = () ->
                popupDisposed.get() || loadGeneration.get() != gen || project.isDisposed();
            app.executeOnPooledThread(() -> {
                if (cancelCheck.getAsBoolean()) {
                    return;
                }
                CatalogSnapshotOutcome outcome;
                try (StvnSchemaRegistryClient client =
                         StvnRegistryClientFactory.createClient(profile, credentialStore)) {
                    outcome = StvnRemoteRegistryBrowserFilter.fetchAllCatalogPages(client, cancelCheck);
                }
                if (cancelCheck.getAsBoolean()) {
                    return;
                }
                app.invokeLater(() -> {
                    if (!cancelCheck.getAsBoolean()) {
                        applyOutcomeToUi.accept(profile, outcome);
                    }
                }, ModalityState.any());
            });
        };

        // Keyboard shortcuts: Alt+F / Ctrl+F / Meta+F, Alt+R / Ctrl+Alt+R, Alt+Shift+R
        AnAction filterFocusAction = StvnPopupTableSupport.registerFilterFocusShortcuts(
            panel,
            parentDisposable,
            "stvn.registry.browser.filter.focus",
            searchField
        );
        Runnable progressiveAltRRunnable = () -> {
            var bc = contentHolder[0];
            if (bc != null) {
                bc.invokeProgressiveRightSizeOrFitWindow();
            }
        };
        Runnable directFitWindowRunnable = () -> {
            var bc = contentHolder[0];
            if (bc != null) {
                bc.fitPopupWindowToRowsAndColumns();
            }
        };
        columnManager.setFitWindowAction(directFitWindowRunnable, snapshotLoaded::get);

        AnAction rightSizeAllUnlockedAction = StvnPopupTableSupport.registerPopupKeyShortcuts(
            panel,
            parentDisposable,
            "stvn.registry.browser.columns.rightSizeAllUnlocked",
            progressiveAltRRunnable,
            StvnPopupTableSupport.ALT_R_KEYSTROKE,
            StvnPopupTableSupport.CTRL_ALT_R_KEYSTROKE
        );
        AnAction fitWindowToContentAction = StvnPopupTableSupport.registerPopupKeyShortcuts(
            panel,
            parentDisposable,
            "stvn.registry.browser.window.fitToRowsAndColumns",
            directFitWindowRunnable,
            StvnPopupTableSupport.ALT_SHIFT_R_KEYSTROKE
        );

        Runnable onEnterOpenReadOnly = () -> {
            var bc = contentHolder[0];
            if (bc != null) {
                bc.executeOpenReadOnlyNow();
            }
        };

        List<Component> nonEditorComponents = List.of(
            panel,
            refreshButton,
            configureButton,
            openReadOnlyButton,
            diffWithActiveButton,
            saveToWorkspaceButton,
            copyCasHashButton,
            copyCasUriButton
        );
        StvnPopupTableSupport.installTypeAnywhereAndNavigationListeners(
            table,
            searchField,
            nonEditorComponents,
            onEnterOpenReadOnly,
            null
        );

        // Table selection, double-click, and row right-click context menu
        table.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                updateButtonStates.run();
            }
        });
        table.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (SwingUtilities.isLeftMouseButton(e) && e.getClickCount() == 2) {
                    int clickedRow = table.rowAtPoint(e.getPoint());
                    if (clickedRow >= 0) {
                        StvnPopupTableSupport.selectAndScrollTableRow(table, clickedRow);
                        onEnterOpenReadOnly.run();
                    }
                }
            }
        });
        table.addMouseListener(new PopupHandler() {
            @Override
            public void invokePopup(Component comp, int x, int y) {
                int clickedRow = table.rowAtPoint(new Point(x, y));
                if (clickedRow >= 0) {
                    StvnPopupTableSupport.selectAndScrollTableRow(table, clickedRow);
                }
                var bc = contentHolder[0];
                if (bc != null && bc.selectedRow().isPresent()) {
                    buildRowContextMenu(bc).show(comp, x, y);
                }
            }
        });

        // SearchTextField live filtering + workspace persistence
        searchField.addDocumentListener(new DocumentAdapter() {
            @Override
            protected void textChanged(@NotNull DocumentEvent e) {
                if (!project.isDisposed()) {
                    StvnWorkspaceRegistryState.getInstance(project)
                        .setLastBrowserDomainFilter(searchField.getText());
                }
                applyFilterAndSelection.run();
            }
        });

        // Top and bottom button listeners
        profileComboBox.addActionListener(e -> {
            if (!suppressProfileComboEvents.get()) {
                if (!project.isDisposed()
                        && profileComboBox.getSelectedItem() instanceof StvnRegistryProfile selectedProfile) {
                    StvnWorkspaceRegistryState.getInstance(project).setActiveProfileId(selectedProfile.id());
                }
                asyncReloadRunner.run();
            }
        });
        refreshButton.addActionListener(e -> asyncReloadRunner.run());
        configureButton.addActionListener(e -> {
            if (project.isDisposed()) {
                return;
            }
            ShowSettingsUtil.getInstance().showSettingsDialog(project, StvnRegistrySettingsConfigurable.class);
            populateProfileCombo(
                project,
                profileComboModel,
                profileComboBox,
                Optional.empty(),
                suppressProfileComboEvents
            );
            asyncReloadRunner.run();
        });
        openReadOnlyButton.addActionListener(e -> onEnterOpenReadOnly.run());
        diffWithActiveButton.addActionListener(e -> {
            var bc = contentHolder[0];
            if (bc != null) {
                bc.executeDiffWithActiveEditorNow();
            }
        });
        saveToWorkspaceButton.addActionListener(e -> {
            var bc = contentHolder[0];
            if (bc != null) {
                bc.executeSaveToWorkspaceNow();
            }
        });
        copyCasHashButton.addActionListener(e -> {
            var bc = contentHolder[0];
            if (bc != null) {
                bc.executeCopyCasHashNow();
            }
        });
        copyCasUriButton.addActionListener(e -> {
            var bc = contentHolder[0];
            if (bc != null) {
                bc.executeCopyCasUriNow();
            }
        });

        String popupTitle = StvnBundle.message("stvn.registry.browser.title");
        var content = new RemoteBrowserContent(
            project,
            parentDisposable,
            panel,
            northPanel,
            southPanel,
            loadingPanel,
            scrollPane,
            table,
            tableModel,
            columnManager,
            profileComboBox,
            refreshButton,
            configureButton,
            statusPrefixLabel,
            statusValueLabel,
            searchField,
            openReadOnlyButton,
            diffWithActiveButton,
            saveToWorkspaceButton,
            copyCasHashButton,
            copyCasUriButton,
            filterFocusAction,
            rightSizeAllUnlockedAction,
            fitWindowToContentAction,
            popupTitle,
            popupWindowBridgeRef,
            livePopupRef,
            snapshotLoaded,
            initialAutoFitApplied,
            popupDisposed,
            loadGeneration,
            allLoadedRowsRef,
            serverTotalCountRef,
            pendingHighlightCasRef,
            pendingHighlightNameRef,
            contextStvnFile,
            syncReloadRunner,
            asyncReloadRunner,
            applyFilterAndSelection
        );
        contentHolder[0] = content;
        updateButtonStates.run();

        if (autoStartAsyncLoad) {
            asyncReloadRunner.run();
        }
        return content;
    }

    private interface OutcomeConsumer {
        void accept(StvnRegistryProfile profile, CatalogSnapshotOutcome outcome);
    }

    private static JBPopupMenu buildRowContextMenu(RemoteBrowserContent content) {
        var menu = new JBPopupMenu();

        var openItem = new JMenuItem(StvnBundle.message("stvn.registry.browser.button.open.readonly"));
        openItem.setEnabled(content.openReadOnlyButton().isEnabled());
        openItem.addActionListener(e -> content.executeOpenReadOnlyNow());
        menu.add(openItem);

        var diffItem = new JMenuItem(StvnBundle.message("stvn.registry.browser.button.diff.active"));
        diffItem.setEnabled(content.diffWithActiveEditorButton().isEnabled());
        diffItem.addActionListener(e -> content.executeDiffWithActiveEditorNow());
        menu.add(diffItem);

        var saveItem = new JMenuItem(StvnBundle.message("stvn.registry.browser.button.save.workspace"));
        saveItem.setEnabled(content.saveToWorkspaceButton().isEnabled());
        saveItem.addActionListener(e -> content.executeSaveToWorkspaceNow());
        menu.add(saveItem);

        menu.addSeparator();

        var copyHashItem = new JMenuItem(StvnBundle.message("stvn.registry.browser.button.copy.hash"));
        copyHashItem.setEnabled(content.copyCasHashButton().isEnabled());
        copyHashItem.addActionListener(e -> content.executeCopyCasHashNow());
        menu.add(copyHashItem);

        var copyUriItem = new JMenuItem(StvnBundle.message("stvn.registry.browser.button.copy.uri"));
        copyUriItem.setEnabled(content.copyCasUriButton().isEnabled());
        copyUriItem.addActionListener(e -> content.executeCopyCasUriNow());
        menu.add(copyUriItem);

        return menu;
    }

    private static void populateProfileCombo(
        Project project,
        DefaultComboBoxModel<StvnRegistryProfile> comboModel,
        ComboBox<StvnRegistryProfile> comboBox,
        Optional<String> preferredProfileId,
        AtomicBoolean suppressEvents
    ) {
        suppressEvents.set(true);
        try {
            comboModel.removeAllElements();
            StvnRegistryProfileManager profileManager = StvnRegistryProfileManager.getInstance(project);
            List<StvnRegistryProfile> merged = profileManager.getMergedProfiles();
            for (StvnRegistryProfile profile : merged) {
                comboModel.addElement(profile);
            }
            if (merged.isEmpty()) {
                return;
            }
            String targetId = preferredProfileId
                .filter(id -> !id.isBlank())
                .orElseGet(() -> profileManager.resolveActiveProfile().map(StvnRegistryProfile::id).orElse(""));
            StvnRegistryProfile toSelect = merged.get(0);
            for (StvnRegistryProfile candidate : merged) {
                if (candidate.id().equalsIgnoreCase(targetId)) {
                    toSelect = candidate;
                    break;
                }
            }
            comboBox.setSelectedItem(toSelect);
        } finally {
            suppressEvents.set(false);
        }
    }

    private static @Nullable String resolveColumnHeaderTooltip(int modelCol) {
        return switch (modelCol) {
            case StvnRemoteRegistryCatalogTableModel.COL_DOMAIN ->
                StvnBundle.message("stvn.registry.browser.column.domain.tooltip");
            case StvnRemoteRegistryCatalogTableModel.COL_SCHEMA_NAME ->
                StvnBundle.message("stvn.registry.browser.column.schemaName.tooltip");
            case StvnRemoteRegistryCatalogTableModel.COL_CAS_HASH ->
                StvnBundle.message("stvn.registry.browser.column.casHash.tooltip");
            case StvnRemoteRegistryCatalogTableModel.COL_SUPERSEDES ->
                StvnBundle.message("stvn.registry.browser.column.supersedes.tooltip");
            case StvnRemoteRegistryCatalogTableModel.COL_CREATED_AT ->
                StvnBundle.message("stvn.registry.browser.column.createdAt.tooltip");
            default -> null;
        };
    }

    static Optional<VirtualFile> resolveEffectiveLocalStvnFile(
        Project project,
        Optional<VirtualFile> contextStvnFile
    ) {
        if (project.isDisposed()) {
            return Optional.empty();
        }
        if (contextStvnFile.isPresent()) {
            VirtualFile ctx = contextStvnFile.get();
            if (ctx.isValid() && StvnVopProjectionService.isTextualStvnVirtualFile(ctx)) {
                return Optional.of(ctx);
            }
        }
        Editor selectedEditor = FileEditorManager.getInstance(project).getSelectedTextEditor();
        if (selectedEditor != null) {
            VirtualFile editorVf = FileDocumentManager.getInstance().getFile(selectedEditor.getDocument());
            if (editorVf != null && editorVf.isValid()
                    && StvnVopProjectionService.isTextualStvnVirtualFile(editorVf)) {
                return Optional.of(editorVf);
            }
        }
        for (VirtualFile selectedVf : FileEditorManager.getInstance(project).getSelectedFiles()) {
            if (selectedVf.isValid() && StvnVopProjectionService.isTextualStvnVirtualFile(selectedVf)) {
                return Optional.of(selectedVf);
            }
        }
        return Optional.empty();
    }

    private static LocalDiffCandidate prepareLocalDiffCandidate(Project project, VirtualFile localFile) {
        if (localFile.getName().toLowerCase(Locale.ROOT).endsWith(StvnVocabulary.EXT_STVN_DI)) {
            PreFlightEvaluationOutcome preFlight = StvnVopProjectionService.computeUnderProgress(
                project,
                StvnBundle.message("stvn.registry.browser.loading.text", localFile.getName()),
                () -> new StvnSchemaPreFlightService().evaluate(
                    project,
                    localFile,
                    Optional.ofNullable(ProgressManager.getInstance().getProgressIndicator())
                )
            );
            if (preFlight instanceof PreFlightEvaluationOutcome.Ready(var artifact)) {
                String projectedTitle = StvnBundle.message(
                    "stvn.registry.browser.diff.local.projected.title",
                    localFile.getName(),
                    abbreviateCas(artifact.casHash())
                );
                return new LocalDiffCandidate(projectedTitle, artifact.publishableSource());
            }
        }
        String rawBufferText = StvnVopProjectionService.loadLatestBufferOrDiskText(localFile);
        String bufferTitle = StvnBundle.message(
            "stvn.registry.browser.diff.local.buffer.title",
            localFile.getName()
        );
        return new LocalDiffCandidate(bufferTitle, rawBufferText);
    }

    private static Optional<SaveTarget> promptForSaveTarget(
        Project project,
        Optional<VirtualFile> contextStvnFile,
        String safeDefaultFileName
    ) {
        Optional<BiFunction<Project, String, Optional<SaveTarget>>> testHook = TEST_SAVE_TARGET_PROVIDER_REF.get();
        if (testHook.isPresent()) {
            return testHook.get().apply(project, safeDefaultFileName);
        }
        Application app = ApplicationManager.getApplication();
        if (app == null || app.isUnitTestMode()) {
            return Optional.empty();
        }
        FileSaverDescriptor descriptor = new FileSaverDescriptor(
            StvnBundle.message("stvn.registry.browser.save.dialog.title"),
            StvnBundle.message("stvn.registry.browser.save.dialog.description")
        );
        FileSaverDialog saveDialog = FileChooserFactory.getInstance().createSaveFileDialog(descriptor, project);
        VirtualFile defaultBaseDir = resolveDefaultSaveBaseDir(project, contextStvnFile);
        VirtualFileWrapper wrapper = saveDialog.save(defaultBaseDir, safeDefaultFileName);
        if (wrapper == null) {
            return Optional.empty();
        }
        return Optional.of(new SaveTarget.NioFileTarget(wrapper.getFile().toPath()));
    }

    private static @Nullable VirtualFile resolveDefaultSaveBaseDir(
        Project project,
        Optional<VirtualFile> contextStvnFile
    ) {
        Optional<VirtualFile> localOpt = resolveEffectiveLocalStvnFile(project, contextStvnFile);
        if (localOpt.isPresent()) {
            VirtualFile parent = localOpt.get().getParent();
            if (parent != null && parent.isValid() && parent.isInLocalFileSystem()) {
                return parent;
            }
        }
        VirtualFile[] contentRoots = ProjectRootManager.getInstance(project).getContentRoots();
        if (contentRoots.length > 0) {
            return contentRoots[0];
        }
        String basePath = project.getBasePath();
        return basePath != null ? LocalFileSystem.getInstance().findFileByPath(basePath) : null;
    }

    private static Optional<VirtualFile> writeVerifiedDefsToWorkspace(
        Project project,
        SaveTarget saveTarget,
        String pureLfContent,
        ErrorReporter errorReporter
    ) {
        String rawRequestedFileName = switch (saveTarget) {
            case SaveTarget.VfsDirectoryTarget(var ignoredDir, var fileName) -> fileName;
            case SaveTarget.NioFileTarget(var path) -> {
                Path fileNamePart = path.getFileName();
                yield fileNamePart != null ? fileNamePart.toString() : "";
            }
        };
        SafeFileNameOutcome targetNameOutcome =
            StvnRemoteRegistryBrowserFilter.sanitizeWorkspaceSaveFileName(rawRequestedFileName);
        if (targetNameOutcome instanceof SafeFileNameOutcome.Rejected(var reason)) {
            errorReporter.report(StvnBundle.message("stvn.registry.browser.save.failed.title"), reason);
            return Optional.empty();
        }
        String validatedFileName = ((SafeFileNameOutcome.Valid) targetNameOutcome).fileName();
        byte[] utf8LfBytes = pureLfContent.getBytes(StandardCharsets.UTF_8);

        AtomicReference<Optional<VirtualFile>> savedFileRef = new AtomicReference<>(Optional.empty());
        AtomicReference<Optional<String>> ioFailureRef = new AtomicReference<>(Optional.empty());
        String commandTitle = StvnBundle.message("stvn.registry.browser.save.command.name");

        WriteCommandAction.runWriteCommandAction(project, commandTitle, null, () -> {
            try {
                VirtualFile targetVf;
                switch (saveTarget) {
                    case SaveTarget.VfsDirectoryTarget(var directory, var ignoredName) -> {
                        VirtualFile existing = directory.findChild(validatedFileName);
                        targetVf = existing != null
                            ? existing
                            : directory.createChildData(StvnRemoteRegistryBrowserPopup.class, validatedFileName);
                        writePureLfBytesToVirtualFile(project, targetVf, pureLfContent, utf8LfBytes);
                    }
                    case SaveTarget.NioFileTarget(var rawPath) -> {
                        Path parentDir = rawPath.toAbsolutePath().normalize().getParent();
                        if (parentDir == null) {
                            ioFailureRef.set(Optional.of("Selected save path has no valid parent directory."));
                            return;
                        }
                        Files.createDirectories(parentDir);
                        Path normalizedTargetPath = parentDir.resolve(validatedFileName);
                        VirtualFile parentVf =
                            LocalFileSystem.getInstance().refreshAndFindFileByNioFile(parentDir);
                        if (parentVf != null) {
                            VirtualFile existing = parentVf.findChild(validatedFileName);
                            targetVf = existing != null
                                ? existing
                                : parentVf.createChildData(StvnRemoteRegistryBrowserPopup.class, validatedFileName);
                            writePureLfBytesToVirtualFile(project, targetVf, pureLfContent, utf8LfBytes);
                        } else {
                            Files.write(normalizedTargetPath, utf8LfBytes);
                            targetVf = LocalFileSystem.getInstance()
                                .refreshAndFindFileByNioFile(normalizedTargetPath);
                        }
                    }
                }
                if (targetVf != null) {
                    VfsUtil.markDirty(true, false, targetVf);
                    FileBasedIndex.getInstance().requestReindex(targetVf);
                    savedFileRef.set(Optional.of(targetVf));
                } else {
                    ioFailureRef.set(Optional.of("Failed to refresh saved STVN schema file in workspace VFS."));
                }
            } catch (IOException ex) {
                String msg = ex.getMessage();
                ioFailureRef.set(Optional.of(
                    msg != null && !msg.isBlank()
                        ? "Failed to write verified schema file: " + msg
                        : "Failed to write verified schema file to disk."
                ));
            }
        });

        ioFailureRef.get().ifPresent(
            err -> errorReporter.report(StvnBundle.message("stvn.registry.browser.save.failed.title"), err)
        );
        return savedFileRef.get();
    }

    private static void writePureLfBytesToVirtualFile(
        Project project,
        VirtualFile targetVf,
        String pureLfContent,
        byte[] utf8LfBytes
    ) throws IOException {
        targetVf.setDetectedLineSeparator("\n");
        Document cachedDoc = FileDocumentManager.getInstance().getCachedDocument(targetVf);
        if (cachedDoc != null) {
            cachedDoc.setText(pureLfContent);
            PsiDocumentManager.getInstance(project).commitDocument(cachedDoc);
            FileDocumentManager.getInstance().saveDocument(cachedDoc);
        }
        targetVf.setBinaryContent(utf8LfBytes);
    }

    static String normalizePureUnixLf(String source) {
        String lf = source.replace("\r\n", "\n").replace('\r', '\n');
        if (!lf.isEmpty() && !lf.endsWith("\n")) {
            return lf + "\n";
        }
        return lf;
    }

    private static String abbreviateCas(String casHash) {
        String trimmed = casHash.trim();
        return trimmed.length() <= 16 ? trimmed : trimmed.substring(0, 12) + "\u2026";
    }
}
