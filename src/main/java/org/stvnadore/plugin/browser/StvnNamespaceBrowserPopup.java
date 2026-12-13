package org.stvnadore.plugin.browser;

import com.intellij.codeInsight.hint.HintManager;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.MnemonicHelper;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.CustomShortcutSet;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.ScrollType;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.fileEditor.OpenFileDescriptor;
import com.intellij.openapi.ide.CopyPasteManager;
import com.intellij.openapi.keymap.KeymapUtil;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.JBPopupMenu;
import com.intellij.openapi.ui.popup.JBPopup;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.util.TextRange;
import com.intellij.openapi.wm.IdeFocusManager;
import com.intellij.openapi.wm.WindowManager;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.ui.DocumentAdapter;
import com.intellij.ui.SearchTextField;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBLoadingPanel;
import com.intellij.ui.components.JBRadioButton;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.table.JBTable;
import com.intellij.util.concurrency.AppExecutorUtil;
import com.intellij.util.ui.JBFont;
import com.intellij.util.ui.JBUI;
import org.jetbrains.annotations.NotNull;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.stvnadore.core.StvnVocabulary;
import org.stvnadore.plugin.StvnBundle;
import org.stvnadore.plugin.psi.StvnPsiUtils;
import org.stvnadore.plugin.reference.StvnPreludeBridge;
import org.stvnadore.plugin.settings.StvnProjectSettings;
import org.stvnadore.plugin.settings.StvnSettings;
import org.stvnadore.psi.DefsEntry;
import org.stvnadore.psi.PackageEnclosure;
import org.stvnadore.psi.StvnTypes;
import org.stvnadore.psi.UseElement;
import org.stvnadore.psi.UseStmt;

import javax.swing.AbstractAction;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.ButtonGroup;
import javax.swing.JComponent;
import javax.swing.JMenuItem;
import javax.swing.JPanel;
import javax.swing.JRadioButton;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.event.DocumentEvent;
import javax.swing.table.JTableHeader;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.datatransfer.StringSelection;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * UI controller constructing and displaying the interactive 3-scope, 5-column
 * {@code STVN Namespace Dependencies} browser popup.
 */
@NullMarked
public final class StvnNamespaceBrowserPopup {

    /** Tooltip displayed on the enabled {@code :defs} scope button. */
    public static final String ENABLED_DEFS_SCOPE_TOOLTIP =
        StvnBundle.message("stvn.browser.scope.defs.enabled");

    /** Tooltip displayed on the enabled {@code :type} scope button. */
    public static final String ENABLED_TYPE_SCOPE_TOOLTIP =
        StvnBundle.message("stvn.browser.scope.type.enabled");

    /** Tooltip displayed on the disabled {@code :type} scope button when {@code :type} is absent. */
    public static final String DISABLED_TYPE_SCOPE_TOOLTIP =
        StvnBundle.message("stvn.browser.scope.type.disabled");

    /** Tooltip displayed on the enabled {@code :body} scope button. */
    public static final String ENABLED_BODY_SCOPE_TOOLTIP =
        StvnBundle.message("stvn.browser.scope.body.enabled");

    /** Tooltip displayed on the disabled {@code :body} scope button when {@code :body} is absent. */
    public static final String DISABLED_BODY_SCOPE_TOOLTIP =
        StvnBundle.message("stvn.browser.scope.body.disabled");

    /** Tooltip displayed on the live symbol filter field and its inner text editor. */
    public static final String FILTER_FIELD_TOOLTIP =
        StvnBundle.message("stvn.browser.filter.tooltip");

    /** Popup-scoped shortcut toggling {@code Show Standard Library Prelude} ({@code Alt+P} / {@code ⌥P}). */
    public static final KeyStroke PRELUDE_TOGGLE_KEYSTROKE =
        KeyStroke.getKeyStroke(KeyEvent.VK_P, InputEvent.ALT_DOWN_MASK);

    /** Popup-scoped shortcut toggling {@code Direct :type references only} ({@code Alt+D} / {@code ⌥D}). */
    public static final KeyStroke DIRECT_TYPE_TOGGLE_KEYSTROKE =
        StvnPopupTableSupport.ALT_D_KEYSTROKE;

    private StvnNamespaceBrowserPopup() {
    }

    /**
     * Testable abstraction over {@link JBPopup} screen geometry for deterministic window fitting.
     */
    public interface PopupWindowBridge {
        /**
         * Returns the popup's current screen rectangle, or {@code null} if unavailable.
         *
         * @return current popup bounds in screen coordinates, or {@code null}
         */
        @Nullable Rectangle getCurrentBounds();

        /**
         * Returns the usable monitor work area (excluding OS taskbars and docks) containing {@code anchorScreenPoint}.
         *
         * @param anchorScreenPoint reference point in screen coordinates
         * @return usable screen work rectangle
         */
        Rectangle getUsableScreenBounds(Point anchorScreenPoint);

        /**
         * Moves and resizes the popup window to {@code targetBounds}.
         *
         * @param targetBounds clamped target bounds in screen coordinates
         */
        void applyBounds(Rectangle targetBounds);
    }

    /**
     * Encapsulates the constructed Swing components, live scope buttons, filter input,
     * column manager, popup-scoped shortcuts, navigation callback, and async snapshot future.
     *
     * @param panel                      outer popup container panel
     * @param table                      5-column symbol table
     * @param showPreludeCheckBox        prelude toggle checkbox
     * @param directTypeOnlyCheckBox     Row 2 {@code Direct :type references only (Alt+D)} checkbox
     * @param filterField                live symbol filter field
     * @param scopeButtons               radio buttons keyed by {@link StvnNamespaceScope}
     * @param activeScopeRef             mutable reference tracking the currently selected scope
     * @param tableModel                 underlying 5-column {@link StvnNamespaceTableModel}
     * @param filePrefixLabel            Row 1 bold {@code File:} prefix label aligned at {@code x = 0}
     * @param fileLabel                  Row 1 plain {@code <filename>} value label carrying relative-path tooltip
     * @param scopeSummaryPrefixLabel    Row 2 bold {@code Scope:} prefix label aligned at {@code x = 0}
     * @param headerLabel                Row 2 plain dynamic scope and count summary value label
     * @param scopeSelectorPrefixLabel   Row 3 bold {@code Scope:} prefix label aligned at {@code x = 0}
     * @param columnManager              spreadsheet column sizing and width-lock manager
     * @param scopeShortcutActions       popup-scoped {@code Alt+1..3} {@link AnAction}s keyed by scope
     * @param filterFocusAction          popup-scoped {@code Alt+F} / {@code Ctrl+F} / {@code Meta+F} filter focus action
     * @param togglePreludeAction        popup-scoped {@code Alt+P} action toggling {@code showPreludeCheckBox}
     * @param toggleDirectTypeOnlyAction popup-scoped {@code Alt+D} action toggling {@code directTypeOnlyCheckBox}
     * @param rightSizeAllUnlockedAction popup-scoped 2-stage {@code Alt+R} action right-sizing columns then fitting window
     * @param fitWindowToContentAction   popup-scoped 1-step {@code Alt+Shift+R} action fitting window to rows and columns
     * @param popupWindowBridgeRef       mutable reference to the active {@link PopupWindowBridge}
     * @param initialAutoFitApplied      idempotent latch ensuring initial auto-water-fill runs at most once
     * @param northPanel                 structured 3-row header container panel
     * @param scrollPane                 scrollable viewport wrapping {@code table}
     * @param navigationHandlerRef       mutable callback invoked on {@code Enter} from {@code table} or {@code filterField}
     * @param popupTitle                 static window caption ({@code STVN Namespace Dependencies})
     * @param loadingPanel               asynchronous loading wrapper panel
     * @param analysisFuture             completion future resolving to {@link StvnNamespaceSymbolCollector.StvnNamespaceSnapshot}
     */
    public record BrowserContent(
        JPanel panel,
        JBTable table,
        JBCheckBox showPreludeCheckBox,
        JBCheckBox directTypeOnlyCheckBox,
        SearchTextField filterField,
        Map<StvnNamespaceScope, JRadioButton> scopeButtons,
        AtomicReference<StvnNamespaceScope> activeScopeRef,
        StvnNamespaceTableModel tableModel,
        JBLabel filePrefixLabel,
        JBLabel fileLabel,
        JBLabel scopeSummaryPrefixLabel,
        JBLabel headerLabel,
        JBLabel scopeSelectorPrefixLabel,
        StvnNamespaceColumnManager columnManager,
        Map<StvnNamespaceScope, AnAction> scopeShortcutActions,
        AnAction filterFocusAction,
        AnAction togglePreludeAction,
        AnAction toggleDirectTypeOnlyAction,
        AnAction rightSizeAllUnlockedAction,
        AnAction fitWindowToContentAction,
        AtomicReference<@Nullable PopupWindowBridge> popupWindowBridgeRef,
        AtomicBoolean initialAutoFitApplied,
        JPanel northPanel,
        JBScrollPane scrollPane,
        AtomicReference<Runnable> navigationHandlerRef,
        String popupTitle,
        JBLoadingPanel loadingPanel,
        CompletableFuture<StvnNamespaceSymbolCollector.StvnNamespaceSnapshot> analysisFuture
    ) {
        /**
         * Returns the combined plain-text representation of Row 1 ({@code "File: filename"}).
         *
         * @return combined Row 1 file header text
         */
        public String fullFileHeaderText() {
            return filePrefixLabel.getText() + " " + fileLabel.getText();
        }

        /**
         * Returns the combined plain-text representation of Row 2 ({@code "Scope: summary"}).
         *
         * @return combined Row 2 scope summary text
         */
        public String fullScopeSummaryText() {
            return scopeSummaryPrefixLabel.getText() + " " + headerLabel.getText();
        }

        /**
         * Executes the automatic initial {@code Alt+Shift+R} center-preserving water-fill column and window fit
         * once both async snapshot collection and {@link PopupWindowBridge} screen realization are ready,
         * skipping automatically if the user has already customized column widths.
         *
         * @return {@code true} if the initial water-fill fit is now applied
         */
        public boolean performInitialAutoFitIfReady() {
            if (!analysisFuture.isDone() || analysisFuture.isCompletedExceptionally()) {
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
                null,
                scrollPane,
                table,
                columnManager,
                true
            );
            return true;
        }

        /**
         * Executes the 2-stage progressive {@code Alt+R} workflow once async snapshot loading is complete:
         * Stage 1 right-sizes unlocked columns in place when any unlocked column differs from its target width;
         * Stage 2 fits the popup window to visible rows and columns when all unlocked columns are already right-sized
         * (or when zero columns are unlocked).
         */
        public void invokeProgressiveRightSizeOrFitWindow() {
            if (!analysisFuture.isDone() || analysisFuture.isCompletedExceptionally()) {
                return;
            }
            if (columnManager.hasAnyUnlockedColumn() && !columnManager.areAllUnlockedColumnsRightSized()) {
                columnManager.rightSizeAllUnlockedColumns();
                return;
            }
            fitPopupWindowToRowsAndColumns();
        }

        /**
         * Right-sizes all unlocked columns and fits the popup window to display all visible columns and rows
         * within the active monitor's usable work area (strict no-op while initial async snapshot loading is running).
         */
        public void fitPopupWindowToRowsAndColumns() {
            if (!analysisFuture.isDone() || analysisFuture.isCompletedExceptionally()) {
                return;
            }
            StvnPopupTableSupport.fitPopupWindowToRowsAndColumns(
                popupWindowBridgeRef.get(),
                panel,
                northPanel,
                null,
                scrollPane,
                table,
                columnManager
            );
        }

        /**
         * Computes the screen-clamped target popup bounds for the current outer popup chrome, 3-row header bar,
         * table column headers, and visible rows, shifting {@code (x, y)} left/up if expansion would overflow
         * usable monitor edges.
         *
         * @param currentPopupBounds current popup screen rectangle
         * @param usableScreenRect   active monitor usable work area (excluding OS taskbar/dock)
         * @return clamped and origin-shifted target popup bounds
         */
        public Rectangle computeFittedPopupBounds(Rectangle currentPopupBounds, Rectangle usableScreenRect) {
            return StvnPopupTableSupport.computeFittedPopupBounds(
                panel,
                northPanel,
                null,
                scrollPane,
                table,
                columnManager,
                currentPopupBounds,
                usableScreenRect
            );
        }

        int computeMaxColumnsViewportBudget(Rectangle currentPopupBounds, Rectangle usableScreenRect) {
            return StvnPopupTableSupport.computeMaxColumnsViewportBudget(
                panel,
                northPanel,
                null,
                scrollPane,
                table,
                currentPopupBounds,
                usableScreenRect
            );
        }

        int computeRequiredRowsHeight() {
            return StvnPopupTableSupport.computeRequiredRowsHeight(table);
        }

        /**
         * Waits for the background dependency snapshot analysis to complete.
         *
         * @param timeout maximum wait time
         * @param unit    time unit
         * @throws Exception if interrupted or timed out
         */
        public void waitForAnalysis(long timeout, TimeUnit unit) throws Exception {
            if (ApplicationManager.getApplication().isDispatchThread()) {
                long deadline = System.currentTimeMillis() + unit.toMillis(timeout);
                while (!analysisFuture.isDone()) {
                    if (System.currentTimeMillis() > deadline) {
                        throw new TimeoutException("Timed out waiting for namespace dependency analysis");
                    }
                    com.intellij.util.ui.UIUtil.dispatchAllInvocationEvents();
                    Thread.sleep(10);
                }
                analysisFuture.get(0, TimeUnit.MILLISECONDS);
            } else {
                analysisFuture.get(timeout, unit);
            }
        }
    }

    /**
     * Constructs the interactive {@code STVN Namespace Dependencies} browser UI model with a fresh disposable.
     *
     * @param project active IntelliJ project
     * @param file    source STVN file under inspection
     * @param scope   requested initial scope
     * @return constructed {@link BrowserContent} UI bundle
     */
    public static BrowserContent createBrowserContent(Project project, PsiFile file, StvnNamespaceScope scope) {
        return createBrowserContent(project, file, scope, Disposer.newDisposable(), null, null);
    }

    /**
     * Constructs the interactive {@code STVN Namespace Dependencies} browser UI model bound to {@code parentDisposable}.
     *
     * @param project          active IntelliJ project
     * @param file             source STVN file under inspection
     * @param initialScope     requested initial scope
     * @param parentDisposable disposable governing popup-scoped actions and background read actions
     * @return constructed {@link BrowserContent} UI bundle
     */
    public static BrowserContent createBrowserContent(
        Project project,
        PsiFile file,
        StvnNamespaceScope initialScope,
        Disposable parentDisposable
    ) {
        return createBrowserContent(project, file, initialScope, parentDisposable, null, null);
    }

    /**
     * Constructs the interactive {@code STVN Namespace Dependencies} browser UI model pre-attached to an
     * initial {@link PopupWindowBridge} so automatic initial {@code Alt+Shift+R} water-filling executes on load.
     *
     * @param project             active IntelliJ project
     * @param file                source STVN file under inspection
     * @param initialScope        requested initial scope
     * @param parentDisposable    disposable governing popup-scoped actions and background read actions
     * @param initialWindowBridge initial popup window geometry bridge, or {@code null}
     * @return constructed {@link BrowserContent} UI bundle
     */
    public static BrowserContent createBrowserContent(
        Project project,
        PsiFile file,
        StvnNamespaceScope initialScope,
        Disposable parentDisposable,
        @Nullable PopupWindowBridge initialWindowBridge
    ) {
        return createBrowserContent(project, file, initialScope, parentDisposable, initialWindowBridge, null);
    }

    static BrowserContent createBrowserContent(
        Project project,
        PsiFile file,
        StvnNamespaceScope initialScope,
        Disposable parentDisposable,
        @Nullable PopupWindowBridge initialWindowBridge,
        @Nullable Long overrideBodyTimeoutNanos
    ) {
        var tableModel = new StvnNamespaceTableModel(new ArrayList<>());
        var activeScopeRef = new AtomicReference<>(initialScope);
        var snapshotRef = new AtomicReference<StvnNamespaceSymbolCollector.@Nullable StvnNamespaceSnapshot>(null);
        var popupWindowBridgeRef = new AtomicReference<@Nullable PopupWindowBridge>(initialWindowBridge);
        var initialAutoFitApplied = new AtomicBoolean(false);
        var columnManagerHolder = new StvnNamespaceColumnManager[1];
        var table = new JBTable(tableModel) {
            @Override
            protected @NotNull JTableHeader createDefaultTableHeader() {
                var jbHeader = new JBTableHeader() {
                    @Override
                    public @Nullable String getToolTipText(@NotNull MouseEvent event) {
                        var mgr = columnManagerHolder[0];
                        if (mgr != null) {
                            String customTooltip = mgr.resolveHeaderTooltip(event.getPoint(), activeScopeRef.get());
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
        // Intentional: do NOT call StvnPrioritizedTableSpeedSearch.installOn(table) here so typing on JBTable
        // routes exclusively into filterField without opening a competing floating TableSpeedSearch bubble.

        var scrollPane = new JBScrollPane(table);
        var columnManager = new StvnNamespaceColumnManager(table, scrollPane, tableModel);
        columnManager.setActiveScopeSupplier(activeScopeRef::get);
        var stvnSettings = StvnSettings.getInstance(project);
        var projSettings = StvnProjectSettings.getInstance(project);
        columnManager.setEllipsisSettingsSuppliers(
            stvnSettings::getBrowserEllipsisMode,
            stvnSettings::getBrowserPreservedSuffixChars
        );
        columnManagerHolder[0] = columnManager;

        var panel = new JPanel(new BorderLayout(0, JBUI.scale(6)));
        panel.setBorder(JBUI.Borders.empty(8));
        panel.setPreferredSize(new Dimension(JBUI.scale(920), JBUI.scale(440)));

        var northPanel = new JPanel();
        northPanel.setLayout(new BoxLayout(northPanel, BoxLayout.Y_AXIS));
        northPanel.setBorder(JBUI.Borders.empty());

        // Row 1: Flush-left bold "File:" + plain "<filename>" (with relative-path tooltip) + right-aligned Prelude checkbox
        var fileRow = new JPanel(new BorderLayout(JBUI.scale(8), 0));
        fileRow.setBorder(JBUI.Borders.empty());
        fileRow.setAlignmentX(Component.LEFT_ALIGNMENT);

        var fileHeaderPanel = new JPanel();
        fileHeaderPanel.setLayout(new BoxLayout(fileHeaderPanel, BoxLayout.X_AXIS));
        fileHeaderPanel.setBorder(JBUI.Borders.empty());
        fileHeaderPanel.setOpaque(false);

        String fileTooltipPath = resolveFileTooltipPath(project, file);
        var filePrefixLabel = createBoldPrefixLabel(StvnBundle.message("stvn.browser.file.label"));
        var fileLabel = createPlainHeaderValueLabel(file.getName());
        filePrefixLabel.setToolTipText(fileTooltipPath);
        fileLabel.setToolTipText(fileTooltipPath);
        fileHeaderPanel.setToolTipText(fileTooltipPath);
        fileHeaderPanel.add(filePrefixLabel);
        fileHeaderPanel.add(Box.createHorizontalStrut(JBUI.scale(4)));
        fileHeaderPanel.add(fileLabel);
        fileRow.add(fileHeaderPanel, BorderLayout.WEST);

        var showPreludeCheckBox = new JBCheckBox(resolvePreludeCheckboxText(), false);
        showPreludeCheckBox.putClientProperty("html.disable", Boolean.TRUE);
        showPreludeCheckBox.putClientProperty(MnemonicHelper.DISABLE_MNEMONIC_PROCESSING, Boolean.TRUE);
        showPreludeCheckBox.setFont(JBFont.label().asPlain());
        showPreludeCheckBox.setMnemonic(0);
        showPreludeCheckBox.setToolTipText(resolvePreludeCheckboxTooltip());
        showPreludeCheckBox.setEnabled(false);
        fileRow.add(showPreludeCheckBox, BorderLayout.EAST);
        northPanel.add(fileRow);
        Component strut1 = Box.createVerticalStrut(JBUI.scale(4));
        if (strut1 instanceof JComponent jc1) {
            jc1.setAlignmentX(Component.LEFT_ALIGNMENT);
        }
        northPanel.add(strut1);

        // Row 2: Flush-left bold "Scope:" + plain "<scope> — <scopeTitle> (<count> symbols...)" + right-aligned Alt+D checkbox
        var summaryRow = new JPanel(new BorderLayout(JBUI.scale(12), 0));
        summaryRow.setBorder(JBUI.Borders.empty());
        summaryRow.setAlignmentX(Component.LEFT_ALIGNMENT);

        var scopeSummaryPanel = new JPanel();
        scopeSummaryPanel.setLayout(new BoxLayout(scopeSummaryPanel, BoxLayout.X_AXIS));
        scopeSummaryPanel.setBorder(JBUI.Borders.empty());
        scopeSummaryPanel.setOpaque(false);

        boolean initialDirectTypeOnly = projSettings.isDefaultDirectTypeReferencesOnly();
        String initialScopeTitle = resolveScopeDisplayTitle(initialScope, initialDirectTypeOnly);
        var scopeSummaryPrefixLabel = createBoldPrefixLabel(StvnBundle.message("stvn.browser.scope.label"));
        var headerLabel = createPlainHeaderValueLabel(
            StvnBundle.message(
                "stvn.browser.header.scope.analyzing.value",
                initialScope.getSectionKeyword(),
                initialScopeTitle
            )
        );
        scopeSummaryPanel.add(scopeSummaryPrefixLabel);
        scopeSummaryPanel.add(Box.createHorizontalStrut(JBUI.scale(4)));
        scopeSummaryPanel.add(headerLabel);
        summaryRow.add(scopeSummaryPanel, BorderLayout.WEST);

        var directTypeOnlyCheckBox = new JBCheckBox(resolveDirectTypeCheckboxText(), initialDirectTypeOnly);
        directTypeOnlyCheckBox.putClientProperty("html.disable", Boolean.TRUE);
        directTypeOnlyCheckBox.putClientProperty(MnemonicHelper.DISABLE_MNEMONIC_PROCESSING, Boolean.TRUE);
        directTypeOnlyCheckBox.setFont(JBFont.label().asPlain());
        directTypeOnlyCheckBox.setMnemonic(0);
        directTypeOnlyCheckBox.setToolTipText(
            resolveDirectTypeCheckboxTooltip(true, initialScope == StvnNamespaceScope.TYPE)
        );
        directTypeOnlyCheckBox.setEnabled(false);
        summaryRow.add(directTypeOnlyCheckBox, BorderLayout.EAST);

        northPanel.add(summaryRow);
        Component strut2 = Box.createVerticalStrut(JBUI.scale(4));
        if (strut2 instanceof JComponent jc2) {
            jc2.setAlignmentX(Component.LEFT_ALIGNMENT);
        }
        northPanel.add(strut2);

        // Row 3: Flush-left bold "Scope:" + plain :defs / :type / :body radios (zero leading inset) + live SearchTextField
        var controlsRow = new JPanel(new BorderLayout(JBUI.scale(10), 0));
        controlsRow.setBorder(JBUI.Borders.empty());
        controlsRow.setAlignmentX(Component.LEFT_ALIGNMENT);

        var scopeSelectorPanel = new JPanel();
        scopeSelectorPanel.setLayout(new BoxLayout(scopeSelectorPanel, BoxLayout.X_AXIS));
        scopeSelectorPanel.setBorder(JBUI.Borders.empty());
        scopeSelectorPanel.setOpaque(false);

        var scopeSelectorPrefixLabel = createBoldPrefixLabel(StvnBundle.message("stvn.browser.scope.label"));
        scopeSelectorPanel.add(scopeSelectorPrefixLabel);

        var scopeGroup = new ButtonGroup();
        Map<StvnNamespaceScope, JRadioButton> scopeButtons = new EnumMap<>(StvnNamespaceScope.class);
        for (StvnNamespaceScope candidateScope : StvnNamespaceScope.values()) {
            scopeSelectorPanel.add(Box.createHorizontalStrut(JBUI.scale(6)));
            var radio = new JBRadioButton(candidateScope.getSectionKeyword(), candidateScope == initialScope);
            radio.setFont(JBFont.label().asPlain());
            radio.setAlignmentY(Component.CENTER_ALIGNMENT);
            radio.setEnabled(false);
            radio.setToolTipText(resolveEnabledScopeTooltip(candidateScope));
            scopeGroup.add(radio);
            scopeButtons.put(candidateScope, radio);
            scopeSelectorPanel.add(radio);
        }
        controlsRow.add(scopeSelectorPanel, BorderLayout.WEST);

        var filterField = new SearchTextField(false);
        filterField.getTextEditor().getEmptyText().setText(StvnBundle.message("stvn.browser.filter.placeholder"));
        filterField.setToolTipText(FILTER_FIELD_TOOLTIP);
        filterField.getTextEditor().setToolTipText(FILTER_FIELD_TOOLTIP);
        filterField.setEnabled(false);
        controlsRow.add(filterField, BorderLayout.CENTER);

        northPanel.add(controlsRow);
        panel.add(northPanel, BorderLayout.NORTH);

        var loadingPanel = new JBLoadingPanel(new BorderLayout(), parentDisposable);
        loadingPanel.add(scrollPane, BorderLayout.CENTER);
        loadingPanel.setLoadingText(StvnBundle.message("stvn.browser.loading.text", initialScope.getSectionKeyword()));
        loadingPanel.startLoading();
        panel.add(loadingPanel, BorderLayout.CENTER);

        Runnable refreshView = () -> {
            var snapshot = snapshotRef.get();
            if (snapshot == null) {
                return;
            }
            StvnNamespaceScope currentScope = activeScopeRef.get();
            boolean showPrelude = showPreludeCheckBox.isSelected();
            boolean directTypeOnly = directTypeOnlyCheckBox.isSelected();
            String filterText = filterField.getText().trim();

            boolean typeOptionEnabled = snapshot.hasTypeSection() && currentScope == StvnNamespaceScope.TYPE;
            directTypeOnlyCheckBox.setEnabled(typeOptionEnabled);
            directTypeOnlyCheckBox.setToolTipText(
                resolveDirectTypeCheckboxTooltip(snapshot.hasTypeSection(), currentScope == StvnNamespaceScope.TYPE)
            );

            List<StvnNamespaceSymbolEntry> baseEntries = currentScope == StvnNamespaceScope.TYPE
                ? snapshot.typeEntries(directTypeOnly)
                : snapshot.entriesByScope().getOrDefault(currentScope, List.of());
            List<StvnNamespaceSymbolEntry> combined = mergeWithPrelude(baseEntries, snapshot.preludeEntries(), showPrelude);
            List<StvnNamespaceSymbolEntry> filtered = applyFilterQuery(combined, filterText);

            tableModel.updateView(filtered);
            if (!filtered.isEmpty()) {
                int targetViewRow = !filterText.isEmpty() ? table.convertRowIndexToView(0) : 0;
                if (targetViewRow < 0 || targetViewRow >= table.getRowCount()) {
                    targetViewRow = 0;
                }
                selectAndScrollTableRow(table, targetViewRow);
            }

            boolean showBodyTimeoutNotice = currentScope == StvnNamespaceScope.BODY && snapshot.bodyClosureTimedOut();
            headerLabel.setText(formatScopeSummaryValueText(
                currentScope,
                directTypeOnly,
                filtered.size(),
                combined.size(),
                showPrelude,
                !filterText.isEmpty(),
                showBodyTimeoutNotice,
                snapshot.bodyClosureTimeoutMs()
            ));
            String timeoutTooltip = showBodyTimeoutNotice
                ? StvnBundle.message(
                    "stvn.browser.header.body.timeout.tooltip",
                    Integer.toString(snapshot.bodyClosureTimeoutMs())
                )
                : null;
            scopeSummaryPrefixLabel.setToolTipText(timeoutTooltip);
            headerLabel.setToolTipText(timeoutTooltip);
            scopeSummaryPanel.setToolTipText(timeoutTooltip);
        };

        Consumer<StvnNamespaceScope> trySwitchScope = targetScope -> {
            JRadioButton btn = scopeButtons.get(targetScope);
            if (btn == null || !btn.isEnabled()) {
                return;
            }
            if (activeScopeRef.get() == targetScope && btn.isSelected()) {
                return;
            }
            btn.setSelected(true);
            activeScopeRef.set(targetScope);
            refreshView.run();
        };

        for (var entry : scopeButtons.entrySet()) {
            StvnNamespaceScope buttonScope = entry.getKey();
            JRadioButton radio = entry.getValue();
            radio.addActionListener(e -> {
                if (radio.isSelected() && radio.isEnabled()) {
                    activeScopeRef.set(buttonScope);
                    refreshView.run();
                }
            });
        }

        Map<StvnNamespaceScope, AnAction> scopeShortcutActions = new EnumMap<>(StvnNamespaceScope.class);
        scopeShortcutActions.put(
            StvnNamespaceScope.DEFS,
            registerScopeShortcut(panel, parentDisposable, KeyEvent.VK_1, StvnNamespaceScope.DEFS, scopeButtons, trySwitchScope)
        );
        scopeShortcutActions.put(
            StvnNamespaceScope.TYPE,
            registerScopeShortcut(panel, parentDisposable, KeyEvent.VK_2, StvnNamespaceScope.TYPE, scopeButtons, trySwitchScope)
        );
        scopeShortcutActions.put(
            StvnNamespaceScope.BODY,
            registerScopeShortcut(panel, parentDisposable, KeyEvent.VK_3, StvnNamespaceScope.BODY, scopeButtons, trySwitchScope)
        );

        var contentHolder = new BrowserContent[1];
        Runnable progressiveAltRRunnable = () -> {
            if (snapshotRef.get() == null) {
                return;
            }
            var bc = contentHolder[0];
            if (bc != null) {
                bc.invokeProgressiveRightSizeOrFitWindow();
            }
        };
        Runnable directFitWindowRunnable = () -> {
            if (snapshotRef.get() == null) {
                return;
            }
            var bc = contentHolder[0];
            if (bc != null) {
                bc.fitPopupWindowToRowsAndColumns();
            }
        };
        columnManager.setFitWindowAction(directFitWindowRunnable, () -> snapshotRef.get() != null);

        Runnable togglePreludeRunnable = () -> {
            if (snapshotRef.get() == null || !showPreludeCheckBox.isEnabled()) {
                return;
            }
            showPreludeCheckBox.doClick(0);
        };
        Runnable toggleDirectTypeRunnable = () -> {
            if (snapshotRef.get() == null || !directTypeOnlyCheckBox.isEnabled()) {
                return;
            }
            directTypeOnlyCheckBox.doClick(0);
        };

        AnAction filterFocusAction = StvnPopupTableSupport.registerFilterFocusShortcuts(
            panel,
            parentDisposable,
            "stvn.browser.filter.focus",
            filterField
        );
        AnAction togglePreludeAction = StvnPopupTableSupport.registerPopupKeyShortcuts(
            panel,
            parentDisposable,
            "stvn.browser.prelude.toggle",
            togglePreludeRunnable,
            PRELUDE_TOGGLE_KEYSTROKE
        );
        AnAction toggleDirectTypeOnlyAction = StvnPopupTableSupport.registerPopupKeyShortcuts(
            panel,
            parentDisposable,
            "stvn.browser.directType.toggle",
            toggleDirectTypeRunnable,
            DIRECT_TYPE_TOGGLE_KEYSTROKE
        );
        AnAction rightSizeAllUnlockedAction = StvnPopupTableSupport.registerPopupKeyShortcuts(
            panel,
            parentDisposable,
            "stvn.browser.columns.rightSizeAllUnlocked",
            progressiveAltRRunnable,
            StvnPopupTableSupport.ALT_R_KEYSTROKE,
            StvnPopupTableSupport.CTRL_ALT_R_KEYSTROKE
        );
        AnAction fitWindowToContentAction = StvnPopupTableSupport.registerPopupKeyShortcuts(
            panel,
            parentDisposable,
            "stvn.browser.window.fitToRowsAndColumns",
            directFitWindowRunnable,
            StvnPopupTableSupport.ALT_SHIFT_R_KEYSTROKE
        );

        AtomicReference<Runnable> navigationHandlerRef = new AtomicReference<>(() -> {
            int visualRow = table.getSelectedRow();
            if (visualRow < 0) {
                return;
            }
            int modelRow = table.convertRowIndexToModel(visualRow);
            var entry = tableModel.getItem(modelRow);
            navigateToSymbol(project, file, entry);
        });

        List<Component> nonEditorComponents = new ArrayList<>(scopeButtons.size() + 3);
        nonEditorComponents.addAll(scopeButtons.values());
        nonEditorComponents.add(showPreludeCheckBox);
        nonEditorComponents.add(directTypeOnlyCheckBox);
        nonEditorComponents.add(panel);
        StvnPopupTableSupport.installTypeAnywhereAndNavigationListeners(
            table,
            filterField,
            nonEditorComponents,
            () -> navigationHandlerRef.get().run(),
            null
        );

        showPreludeCheckBox.addActionListener(e -> refreshView.run());
        directTypeOnlyCheckBox.addActionListener(e -> refreshView.run());

        filterField.addDocumentListener(new DocumentAdapter() {
            @Override
            protected void textChanged(@NotNull DocumentEvent e) {
                refreshView.run();
            }
        });

        var analysisFuture = new CompletableFuture<StvnNamespaceSymbolCollector.StvnNamespaceSnapshot>();

        var promise = ReadAction.nonBlocking(() -> {
            ProgressManager.checkCanceled();
            int configuredTimeoutMs = StvnProjectSettings.getInstance(project).getBodyClosureTimeoutMs();
            long effectiveTimeoutNanos = overrideBodyTimeoutNanos != null
                ? overrideBodyTimeoutNanos
                : TimeUnit.MILLISECONDS.toNanos(configuredTimeoutMs);
            return StvnNamespaceSymbolCollector.collectSnapshot(
                project,
                file,
                effectiveTimeoutNanos,
                configuredTimeoutMs,
                null
            );
        })
        .inSmartMode(project)
        .expireWith(parentDisposable)
        .expireWhen(() -> !file.isValid() || project.isDisposed())
        .finishOnUiThread(ModalityState.any(), snapshot -> {
            snapshotRef.set(snapshot);
            StvnNamespaceScope resolvedScope = snapshot.resolveAvailableScope(initialScope);
            activeScopeRef.set(resolvedScope);

            var defsBtn = scopeButtons.get(StvnNamespaceScope.DEFS);
            defsBtn.setEnabled(true);
            defsBtn.setToolTipText(ENABLED_DEFS_SCOPE_TOOLTIP);

            var typeBtn = scopeButtons.get(StvnNamespaceScope.TYPE);
            typeBtn.setEnabled(snapshot.hasTypeSection());
            typeBtn.setToolTipText(snapshot.hasTypeSection()
                ? ENABLED_TYPE_SCOPE_TOOLTIP
                : DISABLED_TYPE_SCOPE_TOOLTIP);

            var bodyBtn = scopeButtons.get(StvnNamespaceScope.BODY);
            bodyBtn.setEnabled(snapshot.hasBodySection());
            bodyBtn.setToolTipText(snapshot.hasBodySection()
                ? ENABLED_BODY_SCOPE_TOOLTIP
                : DISABLED_BODY_SCOPE_TOOLTIP);

            scopeButtons.get(resolvedScope).setSelected(true);
            showPreludeCheckBox.setEnabled(true);
            filterField.setEnabled(true);

            refreshView.run();
            loadingPanel.stopLoading();
            analysisFuture.complete(snapshot);

            var bc = contentHolder[0];
            boolean autoFitted = bc != null && bc.performInitialAutoFitIfReady();
            if (!autoFitted) {
                columnManager.applyInitialContentWidthsIfUnmodified();
            }
            columnManager.markInitialSnapshotComplete();
        })
        .submit(AppExecutorUtil.getAppExecutorService());

        promise.onError(analysisFuture::completeExceptionally);

        var builtContent = new BrowserContent(
            panel,
            table,
            showPreludeCheckBox,
            directTypeOnlyCheckBox,
            filterField,
            Map.copyOf(scopeButtons),
            activeScopeRef,
            tableModel,
            filePrefixLabel,
            fileLabel,
            scopeSummaryPrefixLabel,
            headerLabel,
            scopeSelectorPrefixLabel,
            columnManager,
            Map.copyOf(scopeShortcutActions),
            filterFocusAction,
            togglePreludeAction,
            toggleDirectTypeOnlyAction,
            rightSizeAllUnlockedAction,
            fitWindowToContentAction,
            popupWindowBridgeRef,
            initialAutoFitApplied,
            northPanel,
            scrollPane,
            navigationHandlerRef,
            resolvePopupTitle(),
            loadingPanel,
            analysisFuture
        );
        contentHolder[0] = builtContent;
        return builtContent;
    }

    private static JBLabel createBoldPrefixLabel(String text) {
        return StvnPopupTableSupport.createBoldPrefixLabel(text);
    }

    private static JBLabel createPlainHeaderValueLabel(String text) {
        return StvnPopupTableSupport.createPlainHeaderValueLabel(text);
    }

    static String resolvePopupTitle() {
        return StvnBundle.message("stvn.browser.title");
    }

    /**
     * Returns the platform-formatted shortcut text for {@link #PRELUDE_TOGGLE_KEYSTROKE}
     * (for example {@code "Alt+P"} on Windows/Linux or {@code "⌥P"} on macOS).
     *
     * @return non-empty shortcut label
     */
    public static String resolvePreludeShortcutText() {
        String text = KeymapUtil.getKeystrokeText(PRELUDE_TOGGLE_KEYSTROKE);
        return text.isEmpty() ? "Alt+P" : text;
    }

    /**
     * Returns the localized checkbox caption including the platform-formatted {@code Alt+P} shortcut hint.
     *
     * @return checkbox caption text
     */
    public static String resolvePreludeCheckboxText() {
        return StvnBundle.message("stvn.browser.prelude.checkbox", resolvePreludeShortcutText());
    }

    /**
     * Returns the localized STE hover tooltip for the {@code Show Standard Library Prelude} checkbox.
     *
     * @return checkbox hover tooltip text
     */
    public static String resolvePreludeCheckboxTooltip() {
        return StvnBundle.message("stvn.browser.prelude.tooltip", resolvePreludeShortcutText());
    }

    /**
     * Returns the platform-formatted shortcut text for {@link #DIRECT_TYPE_TOGGLE_KEYSTROKE}
     * (for example {@code "Alt+D"} on Windows/Linux or {@code "⌥D"} on macOS).
     *
     * @return non-empty shortcut label
     */
    public static String resolveDirectTypeShortcutText() {
        String text = KeymapUtil.getKeystrokeText(DIRECT_TYPE_TOGGLE_KEYSTROKE);
        return text.isEmpty() ? "Alt+D" : text;
    }

    /**
     * Returns the localized checkbox caption for {@code Direct :type references only} including the
     * platform-formatted {@code Alt+D} shortcut hint.
     *
     * @return checkbox caption text
     */
    public static String resolveDirectTypeCheckboxText() {
        return StvnBundle.message("stvn.browser.directType.checkbox", resolveDirectTypeShortcutText());
    }

    /**
     * Returns the scope-sensitive STE hover tooltip for the {@code Direct :type references only} checkbox.
     *
     * @param hasTypeSection  {@code true} when the document declares a primary root {@code :type} section
     * @param typeScopeActive {@code true} when {@code Scope: :type} is currently active
     * @return localized STE hover tooltip text
     */
    public static String resolveDirectTypeCheckboxTooltip(boolean hasTypeSection, boolean typeScopeActive) {
        if (!hasTypeSection) {
            return StvnBundle.message("stvn.browser.directType.tooltip.noTypeSection");
        }
        if (typeScopeActive) {
            return StvnBundle.message("stvn.browser.directType.tooltip.enabled", resolveDirectTypeShortcutText());
        }
        return StvnBundle.message("stvn.browser.directType.tooltip.inactiveScope", resolveDirectTypeShortcutText());
    }

    static String resolveFileTooltipPath(Project project, PsiFile file) {
        return StvnPopupTableSupport.resolveFileTooltipPath(project, file);
    }

    private static String resolveEnabledScopeTooltip(StvnNamespaceScope scope) {
        return switch (scope) {
            case DEFS -> ENABLED_DEFS_SCOPE_TOOLTIP;
            case TYPE -> ENABLED_TYPE_SCOPE_TOOLTIP;
            case BODY -> ENABLED_BODY_SCOPE_TOOLTIP;
        };
    }

    private static String resolveScopeDisplayTitle(StvnNamespaceScope scope, boolean directTypeOnly) {
        if (scope == StvnNamespaceScope.TYPE && directTypeOnly) {
            return StvnBundle.message("stvn.browser.scope.type.direct.title");
        }
        return scope.getDisplayTitle();
    }

    private static AnAction registerScopeShortcut(
        JPanel rootPanel,
        Disposable parentDisposable,
        int keyCode,
        StvnNamespaceScope targetScope,
        Map<StvnNamespaceScope, JRadioButton> scopeButtons,
        Consumer<StvnNamespaceScope> trySwitchScope
    ) {
        KeyStroke keyStroke = KeyStroke.getKeyStroke(keyCode, InputEvent.ALT_DOWN_MASK);
        var action = new DumbAwareAction() {
            @Override
            public void update(@NotNull AnActionEvent e) {
                // Keep enabled inside popup so disabled Alt+2/Alt+3 do not leak to IDE tool windows
                e.getPresentation().setEnabled(true);
            }

            @Override
            public @NotNull ActionUpdateThread getActionUpdateThread() {
                return ActionUpdateThread.EDT;
            }

            @Override
            public void actionPerformed(@NotNull AnActionEvent e) {
                JRadioButton btn = scopeButtons.get(targetScope);
                if (btn == null || !btn.isEnabled()) {
                    return;
                }
                trySwitchScope.accept(targetScope);
            }
        };
        action.registerCustomShortcutSet(new CustomShortcutSet(keyStroke), rootPanel, parentDisposable);

        String actionKey = "stvn.browser.scope." + targetScope.name();
        rootPanel.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(keyStroke, actionKey);
        rootPanel.getActionMap().put(actionKey, new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                JRadioButton btn = scopeButtons.get(targetScope);
                if (btn != null && btn.isEnabled()) {
                    trySwitchScope.accept(targetScope);
                }
            }
        });
        return action;
    }

    static void focusAndSelectFilterField(SearchTextField filterField) {
        StvnPopupTableSupport.focusAndSelectFilterField(filterField);
    }

    static boolean isStvnTypeAnywhereFilterChar(char ch) {
        return StvnPopupTableSupport.isStvnTypeAnywhereFilterChar(ch);
    }

    private static void selectAndScrollTableRow(JBTable table, int visualRow) {
        StvnPopupTableSupport.selectAndScrollTableRow(table, visualRow);
    }

    private static String formatScopeSummaryValueText(
        StvnNamespaceScope scope,
        boolean directTypeOnly,
        int visibleCount,
        int totalInScopeCount,
        boolean preludeEnabled,
        boolean filterActive,
        boolean showBodyTimeoutNotice,
        int bodyTimeoutMs
    ) {
        String countPart = filterActive
            ? StvnBundle.message(
                "stvn.browser.header.symbols.filtered",
                Integer.toString(visibleCount),
                Integer.toString(totalInScopeCount)
            )
            : StvnBundle.message("stvn.browser.header.symbols.total", Integer.toString(visibleCount));
        String preludePart = preludeEnabled ? StvnBundle.message("stvn.browser.header.prelude.suffix") : "";
        String timeoutPart = showBodyTimeoutNotice
            ? StvnBundle.message("stvn.browser.header.body.timeout.suffix", Integer.toString(bodyTimeoutMs))
            : "";
        return StvnBundle.message(
            "stvn.browser.header.scope.summary.value",
            scope.getSectionKeyword(),
            resolveScopeDisplayTitle(scope, directTypeOnly),
            countPart,
            preludePart + timeoutPart
        );
    }

    private static List<StvnNamespaceSymbolEntry> mergeWithPrelude(
        List<StvnNamespaceSymbolEntry> scopeEntries,
        List<StvnNamespaceSymbolEntry> preludeEntries,
        boolean showPrelude
    ) {
        if (!showPrelude) {
            return List.copyOf(scopeEntries);
        }
        var merged = new ArrayList<>(scopeEntries);
        var existingNames = new HashSet<String>();
        for (var e : scopeEntries) {
            existingNames.add(e.name());
        }
        for (var pe : preludeEntries) {
            if (existingNames.add(pe.name())) {
                merged.add(pe);
            }
        }
        merged.sort(
            Comparator.comparingInt(StvnNamespaceSymbolEntry::useDepth)
                .thenComparing(StvnNamespaceSymbolEntry::isPrelude)
        );
        return List.copyOf(merged);
    }

    static List<StvnNamespaceSymbolEntry> applyFilterQuery(
        List<StvnNamespaceSymbolEntry> entries,
        String query
    ) {
        if (query.isEmpty()) {
            return entries;
        }
        String needle = query.toLowerCase(Locale.ROOT);
        record RankedEntry(StvnNamespaceSymbolEntry entry, int priority, int originalIndex) {}
        List<RankedEntry> matches = new ArrayList<>();
        for (int i = 0; i < entries.size(); i++) {
            StvnNamespaceSymbolEntry entry = entries.get(i);
            int priority = computeFilterMatchPriority(entry, needle);
            if (priority >= 0) {
                matches.add(new RankedEntry(entry, priority, i));
            }
        }
        matches.sort(Comparator.comparingInt(RankedEntry::priority).thenComparingInt(RankedEntry::originalIndex));
        return matches.stream().map(RankedEntry::entry).toList();
    }

    private static int computeFilterMatchPriority(StvnNamespaceSymbolEntry entry, String needle) {
        String nameLower = entry.name().toLowerCase(Locale.ROOT);
        String bareNameLower = stripLeadingSigil(nameLower);
        if (nameLower.equals(needle) || bareNameLower.equals(needle)) {
            return 0;
        }
        if (nameLower.startsWith(needle) || bareNameLower.startsWith(needle)) {
            return 1;
        }
        if (nameLower.contains(needle)) {
            return 2;
        }
        if (!StvnNamespaceSymbolEntry.LOCAL_UPSTREAM_DASH.equals(entry.upstreamTarget())
                && entry.upstreamTarget().toLowerCase(Locale.ROOT).contains(needle)) {
            return 3;
        }
        if (entry.source().toLowerCase(Locale.ROOT).contains(needle)) {
            return 4;
        }
        if (entry.resolvedType().toLowerCase(Locale.ROOT).contains(needle)) {
            return 5;
        }
        return -1;
    }

    private static String stripLeadingSigil(String text) {
        if (text.startsWith(StvnVocabulary.SIGIL_TYPIC) || text.startsWith(StvnVocabulary.SIGIL_VALUE)) {
            return text.substring(1);
        }
        return text;
    }

    /**
     * Constructs and displays the interactive 3-scope namespace browser popup.
     *
     * @param project the active IntelliJ project
     * @param file    the source STVN file
     * @param scope   the initial section scope resolved from caret or gutter icon
     */
    public static void showPopup(Project project, PsiFile file, StvnNamespaceScope scope) {
        var popupDisposable = Disposer.newDisposable("StvnNamespaceBrowserPopup");
        var popupRef = new JBPopup[1];
        var content = createBrowserContent(project, file, scope, popupDisposable);
        var panel = content.panel();
        var table = content.table();
        var tableModel = content.tableModel();

        Runnable navigationRunnable = () -> {
            int visualRow = table.getSelectedRow();
            if (visualRow < 0) {
                return;
            }
            int modelRow = table.convertRowIndexToModel(visualRow);
            var entry = tableModel.getItem(modelRow);

            if (popupRef[0] != null) {
                popupRef[0].cancel();
            }

            navigateToSymbol(project, file, entry);
        };
        content.navigationHandlerRef().set(navigationRunnable);

        table.addMouseListener(new MouseAdapter() {
            @Override
            public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2 && e.getButton() == MouseEvent.BUTTON1) {
                    navigationRunnable.run();
                }
                if (e.isPopupTrigger() || e.getButton() == MouseEvent.BUTTON3) {
                    showContextMenu(e, project, file, table, tableModel);
                }
            }

            @Override
            public void mousePressed(MouseEvent e) {
                if (e.isPopupTrigger()) {
                    showContextMenu(e, project, file, table, tableModel);
                }
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                if (e.isPopupTrigger()) {
                    showContextMenu(e, project, file, table, tableModel);
                }
            }
        });

        var popup = JBPopupFactory.getInstance()
            .createComponentPopupBuilder(panel, table)
            .setTitle(content.popupTitle())
            .setMovable(true)
            .setResizable(true)
            .setRequestFocus(true)
            .setCancelOnClickOutside(true)
            .setCancelKeyEnabled(true)
            .createPopup();

        Disposer.register(popup, popupDisposable);
        popupRef[0] = popup;
        content.popupWindowBridgeRef().set(StvnPopupTableSupport.createJbPopupWindowBridge(popup, panel));
        popup.showInFocusCenter();
        content.performInitialAutoFitIfReady();
        SwingUtilities.invokeLater(content::performInitialAutoFitIfReady);
    }

    private static void showContextMenu(
        MouseEvent e,
        Project project,
        PsiFile sourceFile,
        JBTable table,
        StvnNamespaceTableModel tableModel
    ) {
        int row = table.rowAtPoint(e.getPoint());
        if (row < 0) {
            return;
        }
        table.setRowSelectionInterval(row, row);
        int modelRow = table.convertRowIndexToModel(row);
        var entry = tableModel.getItem(modelRow);

        var popupMenu = buildContextMenu(project, sourceFile, entry);
        popupMenu.show(table, e.getX(), e.getY());
    }

    static JBPopupMenu buildContextMenu(
        Project project,
        PsiFile sourceFile,
        StvnNamespaceSymbolEntry entry
    ) {
        var popupMenu = new JBPopupMenu();
        var itemUse = new JMenuItem(StvnBundle.message("stvn.browser.row.menu.insertUse"));
        itemUse.addActionListener(ev -> WriteCommandAction.runWriteCommandAction(project, () ->
            insertUseReferenceInEditor(project, sourceFile, entry)
        ));
        popupMenu.add(itemUse);

        var itemCopyFqni = new JMenuItem(StvnBundle.message("stvn.browser.row.menu.copyFqni"));
        itemCopyFqni.addActionListener(ev -> copyFqniToClipboard(project, entry));
        popupMenu.add(itemCopyFqni);

        if (!isConstantSymbol(entry)) {
            var itemBrand = new JMenuItem(StvnBundle.message("stvn.browser.row.menu.brandNominal"));
            itemBrand.addActionListener(ev -> WriteCommandAction.runWriteCommandAction(project, () ->
                insertNominalBrandInDefs(project, sourceFile, entry)
            ));
            popupMenu.add(itemBrand);
        }

        return popupMenu;
    }

    static void insertUseReferenceInEditor(Project project, PsiFile sourceFile, StvnNamespaceSymbolEntry entry) {
        var doc = PsiDocumentManager.getInstance(project).getDocument(sourceFile);
        if (doc == null) {
            return;
        }

        String sigil = isConstantSymbol(entry) ? StvnVocabulary.SIGIL_VALUE : StvnVocabulary.SIGIL_TYPIC;
        String upstreamRef = StvnNamespaceSymbolEntry.LOCAL_UPSTREAM_DASH.equals(entry.upstreamTarget())
            ? entry.name()
            : entry.upstreamTarget();
        String remoteRawSegment = upstreamRef.contains("/")
            ? upstreamRef.substring(upstreamRef.lastIndexOf('/') + 1)
            : upstreamRef;
        String remoteClean = (remoteRawSegment.startsWith(StvnVocabulary.SIGIL_VALUE)
                || remoteRawSegment.startsWith(StvnVocabulary.SIGIL_TYPIC))
            ? remoteRawSegment.substring(1)
            : remoteRawSegment;
        String remoteSimpleName = sigil + remoteClean;

        String localSimpleName;
        if (!entry.name().contains("/")) {
            String localClean = (entry.name().startsWith(StvnVocabulary.SIGIL_VALUE)
                    || entry.name().startsWith(StvnVocabulary.SIGIL_TYPIC))
                ? entry.name().substring(1)
                : entry.name();
            localSimpleName = sigil + localClean;
        } else {
            localSimpleName = remoteSimpleName;
        }

        var enclosingPkg = PsiTreeUtil.findChildOfType(sourceFile, PackageEnclosure.class);
        if (enclosingPkg != null) {
            var existingUse = findExistingUse(enclosingPkg, entry.source());
            if (existingUse != null) {
                appendSymbolToExistingUse(doc, existingUse, remoteSimpleName, localSimpleName);
                PsiDocumentManager.getInstance(project).commitDocument(doc);
                return;
            }
        } else {
            var defsEntry = PsiTreeUtil.findChildOfType(sourceFile, DefsEntry.class);
            if (defsEntry != null) {
                var existingUse = findExistingUse(defsEntry, entry.source());
                if (existingUse != null) {
                    appendSymbolToExistingUse(doc, existingUse, remoteSimpleName, localSimpleName);
                    PsiDocumentManager.getInstance(project).commitDocument(doc);
                    return;
                }
            }
        }

        int insertOffset;
        String baseIndent;
        if (enclosingPkg != null) {
            var openBrace = enclosingPkg.getNode().findChildByType(StvnTypes.LBRACE);
            insertOffset = openBrace != null ? openBrace.getStartOffset() + 1 : enclosingPkg.getTextOffset();
            baseIndent = computeElementIndent(doc, enclosingPkg);
        } else {
            var defsEntry = StvnPsiUtils.getOrCreateDefsBlock(sourceFile);
            if (defsEntry != null) {
                var openBrace = defsEntry.getNode().findChildByType(StvnTypes.LBRACE);
                insertOffset = openBrace != null ? openBrace.getStartOffset() + 1 : defsEntry.getTextOffset();
                baseIndent = computeElementIndent(doc, defsEntry);
            } else {
                return;
            }
        }
        var childIndent = baseIndent + "  ";
        var importStatement = "\n" + childIndent + StvnVocabulary.KEYWORD_USE + " "
            + StvnVocabulary.DELIM_OPEN_BRACKET + " " + entry.source() + " "
            + StvnVocabulary.DELIM_OPEN_BRACE + " " + remoteSimpleName + " " + localSimpleName + " "
            + StvnVocabulary.DELIM_CLOSE_BRACE + " " + StvnVocabulary.DELIM_CLOSE_BRACKET;
        doc.insertString(insertOffset, importStatement);
        PsiDocumentManager.getInstance(project).commitDocument(doc);
    }

    private static @Nullable UseElement findExistingUse(PsiElement container, String targetSource) {
        for (var use : PsiTreeUtil.findChildrenOfType(container, UseStmt.class)) {
            if (container instanceof PackageEnclosure pkg) {
                if (PsiTreeUtil.getParentOfType(use, PackageEnclosure.class) != pkg) {
                    continue;
                }
            } else if (container instanceof DefsEntry defs) {
                if (PsiTreeUtil.getParentOfType(use, DefsEntry.class) != defs
                        || PsiTreeUtil.getParentOfType(use, PackageEnclosure.class) != null) {
                    continue;
                }
            }
            for (var useElem : use.getUseElementList()) {
                var target = useElem.getUseTarget();
                if (target != null && target.getText().equals(targetSource)) {
                    return useElem;
                }
            }
        }
        return null;
    }

    private static void appendSymbolToExistingUse(
        com.intellij.openapi.editor.Document doc,
        UseElement existingUse,
        String remoteSimpleName,
        String localSimpleName
    ) {
        if (StvnPsiUtils.hasValidStripOption(existingUse.getUseOptionsBlock())
                && remoteSimpleName.equals(localSimpleName)) {
            return;
        }
        var aliasBlock = existingUse.getUseAliasBlock();
        var chars = doc.getCharsSequence();
        if (aliasBlock != null) {
            for (var alias : aliasBlock.getUseMapAliasList()) {
                var tks = alias.getTypeKeywordList();
                if (tks.size() >= 2 && localSimpleName.equals(tks.get(1).getText())) {
                    return;
                }
                var vks = alias.getValueKeywordList();
                if (vks.size() >= 2 && localSimpleName.equals(vks.get(1).getText())) {
                    return;
                }
            }
            var rbrace = aliasBlock.getNode().findChildByType(StvnTypes.RBRACE);
            int rbraceOffset = rbrace != null ? rbrace.getStartOffset() : aliasBlock.getTextRange().getEndOffset() - 1;
            if (rbraceOffset > 0 && chars.charAt(rbraceOffset - 1) == ' ') {
                doc.insertString(rbraceOffset - 1, " " + remoteSimpleName + " " + localSimpleName);
            } else {
                doc.insertString(rbraceOffset, " " + remoteSimpleName + " " + localSimpleName + " ");
            }
        } else {
            int elemEndOffset = existingUse.getTextRange().getEndOffset();
            doc.insertString(
                elemEndOffset,
                " " + StvnVocabulary.DELIM_OPEN_BRACE + " "
                    + remoteSimpleName + " " + localSimpleName + " " + StvnVocabulary.DELIM_CLOSE_BRACE
            );
        }
    }

    static boolean isConstantSymbol(StvnNamespaceSymbolEntry entry) {
        var name = entry.name();
        if (name.startsWith(StvnVocabulary.SIGIL_VALUE)) {
            return true;
        }
        int lastSlash = name.lastIndexOf('/');
        return lastSlash >= 0 && lastSlash + 1 < name.length() && name.charAt(lastSlash + 1) == StvnVocabulary.SIGIL_VALUE.charAt(0);
    }

    static String resolveCanonicalFqni(StvnNamespaceSymbolEntry entry) {
        if (!StvnNamespaceSymbolEntry.LOCAL_UPSTREAM_DASH.equals(entry.upstreamTarget())
                && entry.upstreamTarget().contains("/")) {
            return entry.upstreamTarget();
        }
        if (isConstantSymbol(entry)) {
            if (entry.name().contains("/")) {
                var raw = entry.name();
                if (raw.startsWith(StvnVocabulary.SIGIL_TYPIC)) {
                    raw = StvnVocabulary.SIGIL_VALUE + raw.substring(1);
                }
                int lastSlash = raw.lastIndexOf('/');
                if (lastSlash >= 0 && lastSlash + 1 < raw.length() && raw.charAt(lastSlash + 1) == StvnVocabulary.SIGIL_VALUE.charAt(0)) {
                    return raw.substring(0, lastSlash + 1) + raw.substring(lastSlash + 2);
                }
                return raw;
            }
            var src = entry.source().startsWith(StvnVocabulary.SIGIL_TYPIC) ? entry.source().substring(1) : entry.source();
            var cleanName = entry.name().startsWith(StvnVocabulary.SIGIL_VALUE) ? entry.name().substring(1) : entry.name();
            return src.contains("/") ? StvnVocabulary.SIGIL_VALUE + src + "/" + cleanName : StvnVocabulary.SIGIL_VALUE + cleanName;
        } else {
            if (entry.name().contains("/")) {
                var raw = entry.name();
                return raw.startsWith(StvnVocabulary.SIGIL_TYPIC) ? raw : StvnVocabulary.SIGIL_TYPIC + raw;
            }
            var src = entry.source().startsWith(StvnVocabulary.SIGIL_TYPIC) ? entry.source().substring(1) : entry.source();
            var cleanName = entry.name().startsWith(StvnVocabulary.SIGIL_TYPIC) ? entry.name().substring(1) : entry.name();
            return src.contains("/") ? StvnVocabulary.SIGIL_TYPIC + src + "/" + cleanName : StvnVocabulary.SIGIL_TYPIC + cleanName;
        }
    }

    static void copyFqniToClipboard(Project project, StvnNamespaceSymbolEntry entry) {
        var fqni = resolveCanonicalFqni(entry);
        CopyPasteManager.getInstance().setContents(new StringSelection(fqni));
        var statusBar = WindowManager.getInstance().getStatusBar(project);
        if (statusBar != null) {
            statusBar.setInfo(StvnBundle.message("stvn.browser.status.copiedFqni", fqni));
        }
        var editor = FileEditorManager.getInstance(project).getSelectedTextEditor();
        if (editor != null) {
            HintManager.getInstance().showInformationHint(editor, StvnBundle.message("stvn.browser.hint.copiedFqni", fqni));
        }
    }

    static void insertNominalBrandInDefs(Project project, PsiFile sourceFile, StvnNamespaceSymbolEntry entry) {
        if (isConstantSymbol(entry)) {
            return;
        }
        var doc = PsiDocumentManager.getInstance(project).getDocument(sourceFile);
        if (doc == null) {
            return;
        }

        var defsEntry = StvnPsiUtils.getOrCreateDefsBlock(sourceFile);
        if (defsEntry != null) {
            var openBrace = defsEntry.getNode().findChildByType(StvnTypes.LBRACE);
            if (openBrace != null) {
                int insertOffset = openBrace.getStartOffset() + 1;
                var fqni = resolveCanonicalFqni(entry);
                var rawSegment = entry.name().contains("/")
                    ? entry.name().substring(entry.name().lastIndexOf('/') + 1)
                    : entry.name();
                var cleanSegment = rawSegment.startsWith(StvnVocabulary.SIGIL_VALUE) || rawSegment.startsWith(StvnVocabulary.SIGIL_TYPIC)
                    ? rawSegment.substring(1)
                    : rawSegment;
                var bareName = StvnVocabulary.SIGIL_TYPIC + cleanSegment;
                var baseIndent = computeElementIndent(doc, defsEntry);
                var childIndent = baseIndent + "  ";
                var brandStatement = "\n" + childIndent + bareName + " " + fqni;
                doc.insertString(insertOffset, brandStatement);
                PsiDocumentManager.getInstance(project).commitDocument(doc);
            }
        }
    }

    private static String computeElementIndent(com.intellij.openapi.editor.Document doc, PsiElement element) {
        int line = doc.getLineNumber(element.getTextOffset());
        int lineStart = doc.getLineStartOffset(line);
        int elemOffset = element.getTextOffset();
        if (elemOffset < lineStart) {
            return "  ";
        }
        String prefix = doc.getText(new TextRange(lineStart, elemOffset));
        var sb = new StringBuilder();
        for (int i = 0; i < prefix.length(); i++) {
            char c = prefix.charAt(i);
            if (c == ' ') {
                sb.append(' ');
            } else {
                break;
            }
        }
        return sb.toString();
    }

    static void navigateToSymbol(Project project, PsiFile sourceFile, StvnNamespaceSymbolEntry entry) {
        if (entry.isPrelude()) {
            var lightFile = StvnPreludeBridge.getPreludeVirtualFile(project);
            FileEditorManager.getInstance(project).openTextEditor(
                new OpenFileDescriptor(project, lightFile, entry.navigationOffset()),
                true
            );
            return;
        }

        var targetPsi = entry.targetElement();
        if (targetPsi != null) {
            var targetVirtualFile = ReadAction.compute(() -> {
                if (targetPsi.isValid()) {
                    var targetFile = targetPsi.getContainingFile();
                    return targetFile != null ? targetFile.getVirtualFile() : null;
                }
                return null;
            });
            if (targetVirtualFile != null) {
                FileEditorManager.getInstance(project).openTextEditor(
                    new OpenFileDescriptor(project, targetVirtualFile, entry.navigationOffset()),
                    true
                );
                return;
            }
        }

        var editor = FileEditorManager.getInstance(project).getSelectedTextEditor();
        if (editor != null) {
            editor.getCaretModel().moveToOffset(entry.navigationOffset());
            editor.getScrollingModel().scrollToCaret(ScrollType.CENTER);
            IdeFocusManager.getInstance(project).requestFocus(editor.getContentComponent(), true);
        }
    }
}
