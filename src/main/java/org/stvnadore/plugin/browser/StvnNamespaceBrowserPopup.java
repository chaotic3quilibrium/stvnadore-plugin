package org.stvnadore.plugin.browser;

import com.intellij.codeInsight.hint.HintManager;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.MnemonicHelper;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.CustomShortcutSet;
import com.intellij.openapi.actionSystem.KeyboardShortcut;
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
import com.intellij.openapi.roots.ProjectFileIndex;
import com.intellij.openapi.ui.JBPopupMenu;
import com.intellij.openapi.ui.popup.JBPopup;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.util.TextRange;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.openapi.vfs.VfsUtilCore;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.wm.IdeFocusManager;
import com.intellij.openapi.wm.WindowManager;
import com.intellij.psi.PsiDocumentManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.ui.DocumentAdapter;
import com.intellij.ui.ScreenUtil;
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
import org.jetbrains.annotations.Nullable;
import org.jspecify.annotations.NullMarked;
import org.stvnadore.core.StvnVocabulary;
import org.stvnadore.plugin.StvnBundle;
import org.stvnadore.plugin.psi.StvnPsiUtils;
import org.stvnadore.plugin.reference.StvnPreludeBridge;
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
import javax.swing.JScrollBar;
import javax.swing.JViewport;
import javax.swing.KeyStroke;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.border.Border;
import javax.swing.event.DocumentEvent;
import javax.swing.table.JTableHeader;
import javax.swing.text.BadLocationException;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Insets;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.Window;
import java.awt.datatransfer.StringSelection;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyAdapter;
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

    private static final int MIN_POPUP_WIDTH_PX = 620;
    private static final int MIN_POPUP_HEIGHT_PX = 260;
    private static final int SCREEN_FIT_MARGIN_PX = 24;
    private static final int DEFAULT_SCROLLBAR_RESERVE_PX = 16;
    private static final int HIDPI_VIEWPORT_SAFETY_CUSHION_PX = 6;
    private static final int CLOSED_LOOP_SHORTFALL_CUSHION_PX = 2;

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
     * @param rightSizeAllUnlockedAction popup-scoped 2-stage {@code Alt+R} action right-sizing columns then fitting window
     * @param fitWindowToContentAction   popup-scoped 1-step {@code Alt+Shift+R} action fitting window to rows and columns
     * @param popupWindowBridgeRef       mutable reference to the active {@link PopupWindowBridge}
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
        AnAction rightSizeAllUnlockedAction,
        AnAction fitWindowToContentAction,
        AtomicReference<@Nullable PopupWindowBridge> popupWindowBridgeRef,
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
            PopupWindowBridge bridge = popupWindowBridgeRef.get();
            if (bridge == null) {
                return;
            }
            Rectangle currentBounds = bridge.getCurrentBounds();
            if (currentBounds == null) {
                return;
            }
            Point anchor = new Point(
                currentBounds.x + Math.max(0, currentBounds.width / 2),
                currentBounds.y + Math.max(0, currentBounds.height / 2)
            );
            Rectangle usableScreenRect = bridge.getUsableScreenBounds(anchor);
            if (columnManager.hasAnyUnlockedColumn()) {
                int maxColsBudget = computeMaxColumnsViewportBudget(currentBounds, usableScreenRect);
                columnManager.fitUnlockedColumnsToBudget(maxColsBudget);
            }
            Rectangle fittedBounds = computeFittedPopupBounds(currentBounds, usableScreenRect);

            Dimension panelSizeBefore = panel.getSize();
            JViewport viewport = scrollPane.getViewport();
            Dimension extentBefore = viewport != null ? viewport.getExtentSize() : new Dimension();

            bridge.applyBounds(fittedBounds);
            validatePopupHierarchy();

            if (viewport != null) {
                Dimension extentAfter = viewport.getExtentSize();
                boolean hierarchyResponded = scrollPane.isShowing()
                    || !panel.getSize().equals(panelSizeBefore)
                    || !extentAfter.equals(extentBefore);
                if (hierarchyResponded && extentAfter.width > 0 && extentAfter.height > 0) {
                    int margin = JBUI.scale(SCREEN_FIT_MARGIN_PX);
                    int availX = usableScreenRect.x + margin;
                    int availY = usableScreenRect.y + margin;
                    int availW = Math.max(JBUI.scale(MIN_POPUP_WIDTH_PX), usableScreenRect.width - 2 * margin);
                    int availH = Math.max(JBUI.scale(MIN_POPUP_HEIGHT_PX), usableScreenRect.height - 2 * margin);

                    int requiredColsWidth = columnManager.computeTotalColumnsWidth();
                    int requiredRowsHeight = computeRequiredRowsHeight();
                    int scrollChromeW = computeScrollChromeWidth();
                    int vBarReserve = computeVerticalScrollBarReserve();

                    boolean verticalScrollActive = requiredRowsHeight > extentAfter.height;
                    boolean usesOverlayVerticalScrollBar = scrollPane.getWidth() > 0
                        && extentAfter.width >= scrollPane.getWidth() - scrollChromeW - 2;
                    int requiredEffectiveViewportWidth = (verticalScrollActive && usesOverlayVerticalScrollBar)
                        ? requiredColsWidth + vBarReserve
                        : requiredColsWidth;

                    int shortfallW = requiredEffectiveViewportWidth - extentAfter.width;
                    int shortfallH = requiredRowsHeight - extentAfter.height;

                    boolean growW = shortfallW > 0 && fittedBounds.width < availW;
                    boolean growH = shortfallH > 0 && fittedBounds.height < availH;
                    if (growW || growH) {
                        int cushion = JBUI.scale(CLOSED_LOOP_SHORTFALL_CUSHION_PX);
                        int correctedWidth = growW
                            ? Math.min(availW, fittedBounds.width + shortfallW + cushion)
                            : fittedBounds.width;
                        int correctedHeight = growH
                            ? Math.min(availH, fittedBounds.height + shortfallH + cushion)
                            : fittedBounds.height;
                        Rectangle correctedBounds = clampPopupOrigin(
                            fittedBounds.x,
                            fittedBounds.y,
                            correctedWidth,
                            correctedHeight,
                            availX,
                            availY,
                            availW,
                            availH
                        );
                        if (!correctedBounds.equals(fittedBounds)) {
                            bridge.applyBounds(correctedBounds);
                            validatePopupHierarchy();
                        }
                    }

                    Dimension finalExtent = viewport.getExtentSize();
                    boolean finalVerticalScroll = requiredRowsHeight > finalExtent.height;
                    boolean finalOverlayVBar = scrollPane.getWidth() > 0
                        && finalExtent.width >= scrollPane.getWidth() - scrollChromeW - 2;
                    int exactViewportColsBudget = finalExtent.width
                        - ((finalVerticalScroll && finalOverlayVBar) ? vBarReserve : 0)
                        - JBUI.scale(CLOSED_LOOP_SHORTFALL_CUSHION_PX);
                    if (columnManager.hasAnyUnlockedColumn()
                            && exactViewportColsBudget > 0
                            && columnManager.computeTotalColumnsWidth() > exactViewportColsBudget) {
                        columnManager.fitUnlockedColumnsToBudget(exactViewportColsBudget);
                        validatePopupHierarchy();
                    }
                }
            }

            panel.revalidate();
            panel.repaint();
            table.revalidate();
            table.repaint();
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
            int margin = JBUI.scale(SCREEN_FIT_MARGIN_PX);
            int availX = usableScreenRect.x + margin;
            int availY = usableScreenRect.y + margin;
            int availW = Math.max(JBUI.scale(MIN_POPUP_WIDTH_PX), usableScreenRect.width - 2 * margin);
            int availH = Math.max(JBUI.scale(MIN_POPUP_HEIGHT_PX), usableScreenRect.height - 2 * margin);

            int outerWidthOverhead = computeOuterWidthOverhead(currentPopupBounds);
            int outerAndHeaderHeightOverhead = computeOuterAndHeaderHeightOverhead(currentPopupBounds);
            int scrollChromeW = computeScrollChromeWidth();
            int scrollChromeH = computeScrollChromeHeight();

            int colHeaderHeight = computeColumnHeaderHeight();
            int rowsHeight = computeRequiredRowsHeight();
            int columnsWidth = columnManager.computeTotalColumnsWidth();
            int safetyCushion = JBUI.scale(HIDPI_VIEWPORT_SAFETY_CUSHION_PX);

            int vBarReserve = computeVerticalScrollBarReserve();
            int hBarReserve = computeHorizontalScrollBarReserve();

            int baseIdealWidth = outerWidthOverhead + scrollChromeW + columnsWidth + safetyCushion;
            int baseIdealHeight = outerAndHeaderHeightOverhead + scrollChromeH + colHeaderHeight + rowsHeight + safetyCushion;

            boolean needsVerticalScroll = baseIdealHeight > availH;
            int idealWidthWithVScroll = baseIdealWidth + (needsVerticalScroll ? vBarReserve : 0);
            boolean needsHorizontalScroll = idealWidthWithVScroll > availW;
            int idealHeightWithHScroll = baseIdealHeight + (needsHorizontalScroll ? hBarReserve : 0);
            if (!needsVerticalScroll && idealHeightWithHScroll > availH) {
                idealWidthWithVScroll = baseIdealWidth + vBarReserve;
            }

            int northPrefWidth = northPanel.getPreferredSize().width + outerWidthOverhead;
            int minFloorWidth = Math.min(availW, Math.max(JBUI.scale(MIN_POPUP_WIDTH_PX), northPrefWidth));
            int minFloorHeight = Math.min(availH, JBUI.scale(MIN_POPUP_HEIGHT_PX));

            int targetWidth = Math.max(minFloorWidth, Math.min(availW, idealWidthWithVScroll));
            int targetHeight = Math.max(minFloorHeight, Math.min(availH, idealHeightWithHScroll));

            return clampPopupOrigin(
                currentPopupBounds.x,
                currentPopupBounds.y,
                targetWidth,
                targetHeight,
                availX,
                availY,
                availW,
                availH
            );
        }

        int computeMaxColumnsViewportBudget(Rectangle currentPopupBounds, Rectangle usableScreenRect) {
            int margin = JBUI.scale(SCREEN_FIT_MARGIN_PX);
            int availW = Math.max(JBUI.scale(MIN_POPUP_WIDTH_PX), usableScreenRect.width - 2 * margin);
            int availH = Math.max(JBUI.scale(MIN_POPUP_HEIGHT_PX), usableScreenRect.height - 2 * margin);
            int outerWidthOverhead = computeOuterWidthOverhead(currentPopupBounds);
            int outerAndHeaderHeightOverhead = computeOuterAndHeaderHeightOverhead(currentPopupBounds);
            int scrollChromeW = computeScrollChromeWidth();
            int scrollChromeH = computeScrollChromeHeight();
            int colHeaderHeight = computeColumnHeaderHeight();
            int rowsHeight = computeRequiredRowsHeight();
            int safetyCushion = JBUI.scale(HIDPI_VIEWPORT_SAFETY_CUSHION_PX);
            int vBarReserve = computeVerticalScrollBarReserve();
            int baseIdealHeight = outerAndHeaderHeightOverhead + scrollChromeH + colHeaderHeight + rowsHeight + safetyCushion;
            boolean needsVerticalScroll = baseIdealHeight > availH;
            return availW - outerWidthOverhead - scrollChromeW - safetyCushion
                - (needsVerticalScroll ? vBarReserve : 0);
        }

        private int computeColumnHeaderHeight() {
            JViewport colHeaderViewport = scrollPane.getColumnHeader();
            JTableHeader tableHeader = table.getTableHeader();
            return Math.max(
                colHeaderViewport != null ? colHeaderViewport.getHeight() : 0,
                tableHeader != null ? Math.max(tableHeader.getHeight(), tableHeader.getPreferredSize().height) : 0
            );
        }

        private int computeOuterWidthOverhead(Rectangle currentPopupBounds) {
            Insets panelInsets = panel.getInsets();
            int fallbackChromeW = panelInsets != null ? panelInsets.left + panelInsets.right : 0;
            if (scrollPane.getWidth() > 0
                    && (scrollPane.isShowing()
                        || currentPopupBounds.width >= Math.max(panel.getWidth(), scrollPane.getWidth()))) {
                return Math.max(fallbackChromeW, currentPopupBounds.width - scrollPane.getWidth());
            }
            return fallbackChromeW;
        }

        private int computeOuterAndHeaderHeightOverhead(Rectangle currentPopupBounds) {
            Insets panelInsets = panel.getInsets();
            int panelChromeH = panelInsets != null ? panelInsets.top + panelInsets.bottom : 0;
            int borderGapY = panel.getLayout() instanceof BorderLayout bl ? bl.getVgap() : JBUI.scale(6);
            int northHeight = Math.max(northPanel.getHeight(), northPanel.getPreferredSize().height);
            int fallbackChromeH = northHeight + borderGapY + panelChromeH;
            if (scrollPane.getHeight() > 0
                    && (scrollPane.isShowing()
                        || currentPopupBounds.height >= Math.max(panel.getHeight(), scrollPane.getHeight()))) {
                return Math.max(fallbackChromeH, currentPopupBounds.height - scrollPane.getHeight());
            }
            return fallbackChromeH;
        }

        private int computeScrollChromeWidth() {
            Insets scrollInsets = scrollPane.getInsets();
            Border vpBorder = scrollPane.getViewportBorder();
            Insets vpInsets = vpBorder != null ? vpBorder.getBorderInsets(scrollPane) : null;
            return (scrollInsets != null ? scrollInsets.left + scrollInsets.right : 0)
                + (vpInsets != null ? vpInsets.left + vpInsets.right : 0);
        }

        private int computeScrollChromeHeight() {
            Insets scrollInsets = scrollPane.getInsets();
            Border vpBorder = scrollPane.getViewportBorder();
            Insets vpInsets = vpBorder != null ? vpBorder.getBorderInsets(scrollPane) : null;
            return (scrollInsets != null ? scrollInsets.top + scrollInsets.bottom : 0)
                + (vpInsets != null ? vpInsets.top + vpInsets.bottom : 0);
        }

        private int computeVerticalScrollBarReserve() {
            JScrollBar vBar = scrollPane.getVerticalScrollBar();
            return Math.max(
                JBUI.scale(DEFAULT_SCROLLBAR_RESERVE_PX),
                vBar != null ? Math.max(vBar.getWidth(), vBar.getPreferredSize().width) : 0
            );
        }

        private int computeHorizontalScrollBarReserve() {
            JScrollBar hBar = scrollPane.getHorizontalScrollBar();
            return Math.max(
                JBUI.scale(DEFAULT_SCROLLBAR_RESERVE_PX),
                hBar != null ? Math.max(hBar.getHeight(), hBar.getPreferredSize().height) : 0
            );
        }

        int computeRequiredRowsHeight() {
            int rowCount = table.getRowCount();
            if (rowCount <= 0) {
                return 0;
            }
            int rowHeight = Math.max(1, table.getRowHeight());
            Rectangle lastRowRect = table.getCellRect(rowCount - 1, 0, true);
            int lastRowBottom = lastRowRect.y + lastRowRect.height;
            return Math.max(table.getPreferredSize().height, Math.max(rowCount * rowHeight, lastRowBottom));
        }

        private void validatePopupHierarchy() {
            Window ancestorWindow = SwingUtilities.getWindowAncestor(panel);
            if (ancestorWindow != null) {
                ancestorWindow.validate();
            } else {
                panel.validate();
            }
            scrollPane.validate();
        }

        private static Rectangle clampPopupOrigin(
            int currentX,
            int currentY,
            int targetWidth,
            int targetHeight,
            int availX,
            int availY,
            int availW,
            int availH
        ) {
            int targetX = currentX;
            int targetY = currentY;
            int maxAllowedX = availX + availW - targetWidth;
            int maxAllowedY = availY + availH - targetHeight;
            if (targetX > maxAllowedX) {
                targetX = maxAllowedX;
            }
            if (targetX < availX) {
                targetX = availX;
            }
            if (targetY > maxAllowedY) {
                targetY = maxAllowedY;
            }
            if (targetY < availY) {
                targetY = availY;
            }
            return new Rectangle(targetX, targetY, targetWidth, targetHeight);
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
        return createBrowserContent(project, file, scope, Disposer.newDisposable());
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
        var tableModel = new StvnNamespaceTableModel(new ArrayList<>());
        var activeScopeRef = new AtomicReference<>(initialScope);
        var snapshotRef = new AtomicReference<StvnNamespaceSymbolCollector.@Nullable StvnNamespaceSnapshot>(null);
        var popupWindowBridgeRef = new AtomicReference<@Nullable PopupWindowBridge>(null);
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

        // Row 2: Flush-left bold "Scope:" + plain "<scope> — <scopeTitle> (<count> symbols...)" directly under File:
        var summaryRow = new JPanel(new BorderLayout(JBUI.scale(8), 0));
        summaryRow.setBorder(JBUI.Borders.empty());
        summaryRow.setAlignmentX(Component.LEFT_ALIGNMENT);

        var scopeSummaryPanel = new JPanel();
        scopeSummaryPanel.setLayout(new BoxLayout(scopeSummaryPanel, BoxLayout.X_AXIS));
        scopeSummaryPanel.setBorder(JBUI.Borders.empty());
        scopeSummaryPanel.setOpaque(false);

        var scopeSummaryPrefixLabel = createBoldPrefixLabel(StvnBundle.message("stvn.browser.scope.label"));
        var headerLabel = createPlainHeaderValueLabel(
            StvnBundle.message(
                "stvn.browser.header.scope.analyzing.value",
                initialScope.getSectionKeyword(),
                initialScope.getDisplayTitle()
            )
        );
        scopeSummaryPanel.add(scopeSummaryPrefixLabel);
        scopeSummaryPanel.add(Box.createHorizontalStrut(JBUI.scale(4)));
        scopeSummaryPanel.add(headerLabel);
        summaryRow.add(scopeSummaryPanel, BorderLayout.WEST);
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
            String filterText = filterField.getText().trim();

            List<StvnNamespaceSymbolEntry> baseEntries = snapshot.entriesByScope()
                .getOrDefault(currentScope, List.of());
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
            headerLabel.setText(formatScopeSummaryValueText(
                currentScope, filtered.size(), combined.size(), showPrelude, !filterText.isEmpty()
            ));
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

        AnAction filterFocusAction = registerFilterFocusShortcut(panel, parentDisposable, filterField);
        AnAction togglePreludeAction = registerPopupKeyShortcut(
            panel,
            parentDisposable,
            PRELUDE_TOGGLE_KEYSTROKE,
            "stvn.browser.prelude.toggle",
            togglePreludeRunnable
        );
        AnAction rightSizeAllUnlockedAction = registerPopupKeyShortcut(
            panel,
            parentDisposable,
            KeyStroke.getKeyStroke(KeyEvent.VK_R, InputEvent.ALT_DOWN_MASK),
            "stvn.browser.columns.rightSizeAllUnlocked",
            progressiveAltRRunnable
        );
        AnAction fitWindowToContentAction = registerPopupKeyShortcut(
            panel,
            parentDisposable,
            KeyStroke.getKeyStroke(KeyEvent.VK_R, InputEvent.ALT_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK),
            "stvn.browser.window.fitToRowsAndColumns",
            directFitWindowRunnable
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

        installTypeAnywhereAndNavigationListeners(
            panel,
            table,
            scopeButtons,
            showPreludeCheckBox,
            filterField,
            navigationHandlerRef
        );

        showPreludeCheckBox.addActionListener(e -> refreshView.run());

        filterField.addDocumentListener(new DocumentAdapter() {
            @Override
            protected void textChanged(@NotNull DocumentEvent e) {
                refreshView.run();
            }
        });

        var analysisFuture = new CompletableFuture<StvnNamespaceSymbolCollector.StvnNamespaceSnapshot>();

        var promise = ReadAction.nonBlocking(() -> {
            ProgressManager.checkCanceled();
            return StvnNamespaceSymbolCollector.collectSnapshot(project, file);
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
            columnManager.applyInitialContentWidthsIfUnmodified();
            columnManager.markInitialSnapshotComplete();
            loadingPanel.stopLoading();
            analysisFuture.complete(snapshot);
        })
        .submit(AppExecutorUtil.getAppExecutorService());

        promise.onError(analysisFuture::completeExceptionally);

        var builtContent = new BrowserContent(
            panel,
            table,
            showPreludeCheckBox,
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
            rightSizeAllUnlockedAction,
            fitWindowToContentAction,
            popupWindowBridgeRef,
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
        var label = new JBLabel();
        label.putClientProperty("html.disable", Boolean.TRUE);
        label.setFont(JBFont.label().asBold());
        label.setBorder(JBUI.Borders.empty());
        label.setAlignmentY(Component.CENTER_ALIGNMENT);
        label.setText(text);
        return label;
    }

    private static JBLabel createPlainHeaderValueLabel(String text) {
        var label = new JBLabel();
        label.putClientProperty("html.disable", Boolean.TRUE);
        label.setFont(JBFont.label().asPlain());
        label.setBorder(JBUI.Borders.empty());
        label.setAlignmentY(Component.CENTER_ALIGNMENT);
        label.setText(text);
        return label;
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

    static String resolveFileTooltipPath(Project project, PsiFile file) {
        return ReadAction.compute(() -> {
            PsiFile originFile = file.getOriginalFile();
            VirtualFile vf = originFile.getVirtualFile() != null
                ? originFile.getVirtualFile()
                : file.getVirtualFile();
            if (vf == null) {
                return file.getName();
            }
            String vfPath = FileUtil.toSystemIndependentName(vf.getPath());
            String basePath = project.getBasePath();
            if (basePath != null && !basePath.isEmpty()) {
                String normBase = FileUtil.toSystemIndependentName(basePath);
                if (normBase.endsWith("/")) {
                    normBase = normBase.substring(0, normBase.length() - 1);
                }
                if (vfPath.startsWith(normBase + "/")) {
                    return vfPath.substring(normBase.length() + 1);
                }
            }
            if (!project.isDisposed()) {
                VirtualFile contentRoot = ProjectFileIndex.getInstance(project).getContentRootForFile(vf);
                if (contentRoot != null) {
                    String rel = VfsUtilCore.getRelativePath(vf, contentRoot, '/');
                    if (rel != null && !rel.isEmpty()) {
                        return rel;
                    }
                }
            }
            return vfPath;
        });
    }

    private static String resolveEnabledScopeTooltip(StvnNamespaceScope scope) {
        return switch (scope) {
            case DEFS -> ENABLED_DEFS_SCOPE_TOOLTIP;
            case TYPE -> ENABLED_TYPE_SCOPE_TOOLTIP;
            case BODY -> ENABLED_BODY_SCOPE_TOOLTIP;
        };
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

    private static AnAction registerFilterFocusShortcut(
        JPanel rootPanel,
        Disposable parentDisposable,
        SearchTextField filterField
    ) {
        KeyStroke altF = KeyStroke.getKeyStroke(KeyEvent.VK_F, InputEvent.ALT_DOWN_MASK);
        KeyStroke ctrlF = KeyStroke.getKeyStroke(KeyEvent.VK_F, InputEvent.CTRL_DOWN_MASK);
        KeyStroke metaF = KeyStroke.getKeyStroke(KeyEvent.VK_F, InputEvent.META_DOWN_MASK);

        var action = new DumbAwareAction() {
            @Override
            public void update(@NotNull AnActionEvent e) {
                // Keep enabled inside popup so Alt+F / Ctrl+F / Cmd+F never leak to IDE File menu or editor Find bar
                e.getPresentation().setEnabled(true);
            }

            @Override
            public @NotNull ActionUpdateThread getActionUpdateThread() {
                return ActionUpdateThread.EDT;
            }

            @Override
            public void actionPerformed(@NotNull AnActionEvent e) {
                focusAndSelectFilterField(filterField);
            }
        };
        action.registerCustomShortcutSet(
            new CustomShortcutSet(
                new KeyboardShortcut(altF, null),
                new KeyboardShortcut(ctrlF, null),
                new KeyboardShortcut(metaF, null)
            ),
            rootPanel,
            parentDisposable
        );

        String actionKey = "stvn.browser.filter.focus";
        var inputMap = rootPanel.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT);
        inputMap.put(altF, actionKey);
        inputMap.put(ctrlF, actionKey);
        inputMap.put(metaF, actionKey);
        rootPanel.getActionMap().put(actionKey, new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                focusAndSelectFilterField(filterField);
            }
        });
        return action;
    }

    private static AnAction registerPopupKeyShortcut(
        JPanel rootPanel,
        Disposable parentDisposable,
        KeyStroke keyStroke,
        String actionKey,
        Runnable handler
    ) {
        var action = new DumbAwareAction() {
            @Override
            public void update(@NotNull AnActionEvent e) {
                // Keep enabled inside popup so Alt+R / Alt+Shift+R never leak to global IDE Run/Refactor actions
                e.getPresentation().setEnabled(true);
            }

            @Override
            public @NotNull ActionUpdateThread getActionUpdateThread() {
                return ActionUpdateThread.EDT;
            }

            @Override
            public void actionPerformed(@NotNull AnActionEvent e) {
                handler.run();
            }
        };
        action.registerCustomShortcutSet(new CustomShortcutSet(keyStroke), rootPanel, parentDisposable);

        rootPanel.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).put(keyStroke, actionKey);
        rootPanel.getActionMap().put(actionKey, new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                handler.run();
            }
        });
        return action;
    }

    static void focusAndSelectFilterField(SearchTextField filterField) {
        if (!filterField.isEnabled()) {
            return;
        }
        var editor = filterField.getTextEditor();
        IdeFocusManager.getGlobalInstance().requestFocus(editor, true);
        editor.requestFocusInWindow();
        editor.selectAll();
    }

    static boolean isStvnTypeAnywhereFilterChar(char ch) {
        return (ch >= 'A' && ch <= 'Z')
            || (ch >= 'a' && ch <= 'z')
            || (ch >= '0' && ch <= '9')
            || ch == StvnVocabulary.SIGIL_TYPIC.charAt(0)
            || ch == StvnVocabulary.SIGIL_VALUE.charAt(0)
            || ch == '/'
            || ch == '_'
            || ch == '.'
            || ch == '-';
    }

    private static boolean hasNoCommandModifiers(KeyEvent e) {
        int forbidden = InputEvent.CTRL_DOWN_MASK
            | InputEvent.ALT_DOWN_MASK
            | InputEvent.META_DOWN_MASK
            | InputEvent.ALT_GRAPH_DOWN_MASK;
        return (e.getModifiersEx() & forbidden) == 0;
    }

    private static void installTypeAnywhereAndNavigationListeners(
        JPanel rootPanel,
        JBTable table,
        Map<StvnNamespaceScope, JRadioButton> scopeButtons,
        JBCheckBox showPreludeCheckBox,
        SearchTextField filterField,
        AtomicReference<Runnable> navigationHandlerRef
    ) {
        var editor = filterField.getTextEditor();

        KeyAdapter nonEditorListener = new KeyAdapter() {
            @Override
            public void keyTyped(KeyEvent e) {
                if (e.isConsumed() || !filterField.isEnabled() || e.getComponent() == editor) {
                    return;
                }
                if (!hasNoCommandModifiers(e)) {
                    return;
                }
                char ch = e.getKeyChar();
                if (!isStvnTypeAnywhereFilterChar(ch)) {
                    return;
                }
                IdeFocusManager.getGlobalInstance().requestFocus(editor, true);
                editor.requestFocusInWindow();
                if (editor.getSelectionStart() == editor.getSelectionEnd()) {
                    editor.setCaretPosition(editor.getDocument().getLength());
                }
                editor.replaceSelection(String.valueOf(ch));
                e.consume();
            }

            @Override
            public void keyPressed(KeyEvent e) {
                if (e.isConsumed() || e.getComponent() != table) {
                    return;
                }
                if (e.getKeyCode() == KeyEvent.VK_ENTER && hasNoCommandModifiers(e)) {
                    navigationHandlerRef.get().run();
                    e.consume();
                } else if (e.getKeyCode() == KeyEvent.VK_BACK_SPACE
                        && hasNoCommandModifiers(e)
                        && filterField.isEnabled()
                        && !filterField.getText().isEmpty()) {
                    IdeFocusManager.getGlobalInstance().requestFocus(editor, true);
                    editor.requestFocusInWindow();
                    if (editor.getSelectionStart() < editor.getSelectionEnd()) {
                        editor.replaceSelection("");
                    } else {
                        int len = editor.getDocument().getLength();
                        if (len > 0) {
                            try {
                                editor.getDocument().remove(len - 1, 1);
                                editor.setCaretPosition(editor.getDocument().getLength());
                            } catch (BadLocationException ignored) {
                            }
                        }
                    }
                    e.consume();
                }
            }
        };

        table.addKeyListener(nonEditorListener);
        for (JRadioButton radio : scopeButtons.values()) {
            radio.addKeyListener(nonEditorListener);
        }
        showPreludeCheckBox.addKeyListener(nonEditorListener);
        rootPanel.addKeyListener(nonEditorListener);

        editor.addKeyListener(new KeyAdapter() {
            @Override
            public void keyTyped(KeyEvent e) {
                if ((e.getModifiersEx() & InputEvent.ALT_DOWN_MASK) != 0) {
                    char ch = e.getKeyChar();
                    if (ch == 'r' || ch == 'R' || ch == '\u00AE' || ch == '\u2030'
                            || ch == 'p' || ch == 'P' || ch == '\u03C0' || ch == '\u220F') {
                        e.consume();
                    }
                }
            }

            @Override
            public void keyPressed(KeyEvent e) {
                if (!e.isConsumed()
                        && (e.getModifiersEx() & InputEvent.ALT_DOWN_MASK) != 0
                        && (e.getKeyCode() == KeyEvent.VK_R || e.getKeyCode() == KeyEvent.VK_P)) {
                    return;
                }
                if (e.isConsumed() || !hasNoCommandModifiers(e)) {
                    return;
                }
                int code = e.getKeyCode();
                if (code == KeyEvent.VK_ENTER) {
                    navigationHandlerRef.get().run();
                    e.consume();
                    return;
                }
                int rowCount = table.getRowCount();
                if (rowCount <= 0) {
                    return;
                }
                int current = table.getSelectedRow();
                if (code == KeyEvent.VK_DOWN) {
                    int next = current < 0 ? 0 : Math.min(rowCount - 1, current + 1);
                    selectAndScrollTableRow(table, next);
                    e.consume();
                } else if (code == KeyEvent.VK_UP) {
                    int prev = current < 0 ? 0 : Math.max(0, current - 1);
                    selectAndScrollTableRow(table, prev);
                    e.consume();
                } else if (code == KeyEvent.VK_PAGE_DOWN) {
                    int step = computeTablePageStep(table);
                    int next = current < 0 ? 0 : Math.min(rowCount - 1, current + step);
                    selectAndScrollTableRow(table, next);
                    e.consume();
                } else if (code == KeyEvent.VK_PAGE_UP) {
                    int step = computeTablePageStep(table);
                    int prev = current < 0 ? 0 : Math.max(0, current - step);
                    selectAndScrollTableRow(table, prev);
                    e.consume();
                }
            }
        });
    }

    private static void selectAndScrollTableRow(JBTable table, int visualRow) {
        if (visualRow < 0 || visualRow >= table.getRowCount()) {
            return;
        }
        table.setRowSelectionInterval(visualRow, visualRow);
        table.scrollRectToVisible(table.getCellRect(visualRow, 0, true));
    }

    private static int computeTablePageStep(JBTable table) {
        int rowHeight = Math.max(1, table.getRowHeight());
        int visibleHeight = table.getVisibleRect().height;
        if (visibleHeight <= 0 && table.getParent() != null) {
            visibleHeight = table.getParent().getHeight();
        }
        int visibleRows = visibleHeight > 0 ? (visibleHeight / rowHeight) : 10;
        return Math.max(1, visibleRows - 1);
    }

    private static String formatScopeSummaryValueText(
        StvnNamespaceScope scope,
        int visibleCount,
        int totalInScopeCount,
        boolean preludeEnabled,
        boolean filterActive
    ) {
        String countPart = filterActive
            ? StvnBundle.message(
                "stvn.browser.header.symbols.filtered",
                Integer.toString(visibleCount),
                Integer.toString(totalInScopeCount)
            )
            : StvnBundle.message("stvn.browser.header.symbols.total", Integer.toString(visibleCount));
        String preludePart = preludeEnabled ? StvnBundle.message("stvn.browser.header.prelude.suffix") : "";
        return StvnBundle.message(
            "stvn.browser.header.scope.summary.value",
            scope.getSectionKeyword(),
            scope.getDisplayTitle(),
            countPart,
            preludePart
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
        content.popupWindowBridgeRef().set(new PopupWindowBridge() {
            @Override
            public @Nullable Rectangle getCurrentBounds() {
                if (popup.isDisposed() || !panel.isShowing()) {
                    return null;
                }
                Window window = SwingUtilities.getWindowAncestor(panel);
                if (window != null && window.isShowing() && window.getWidth() > 0 && window.getHeight() > 0) {
                    return window.getBounds();
                }
                Point loc = popup.getLocationOnScreen();
                Dimension sz = popup.getSize();
                if (sz.width <= 0 || sz.height <= 0) {
                    sz = panel.getSize();
                }
                return new Rectangle(loc.x, loc.y, sz.width, sz.height);
            }

            @Override
            public Rectangle getUsableScreenBounds(Point anchorScreenPoint) {
                return ScreenUtil.getScreenRectangle(anchorScreenPoint);
            }

            @Override
            public void applyBounds(Rectangle targetBounds) {
                if (popup.isDisposed()) {
                    return;
                }
                JComponent popupContent = popup.getContent();
                Insets contentInsets = popupContent.getInsets();
                int insetLeft = contentInsets != null ? contentInsets.left : 0;
                int insetRight = contentInsets != null ? contentInsets.right : 0;
                int insetTop = contentInsets != null ? contentInsets.top : 0;
                int insetBottom = contentInsets != null ? contentInsets.bottom : 0;

                Point contentLoc = new Point(targetBounds.x + insetLeft, targetBounds.y + insetTop);
                Dimension contentBoxSize = new Dimension(
                    Math.max(1, targetBounds.width - insetLeft - insetRight),
                    Math.max(1, targetBounds.height - insetTop - insetBottom)
                );
                popup.setLocation(contentLoc);
                popup.setSize(contentBoxSize);

                Window window = SwingUtilities.getWindowAncestor(panel);
                if (window != null && window.isShowing()) {
                    if (!window.getBounds().equals(targetBounds)) {
                        window.setBounds(targetBounds);
                    }
                    window.validate();
                }
            }
        });
        popup.showInFocusCenter();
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
        return lastSlash >= 0 && lastSlash + 1 < name.length() && name.charAt(lastSlash + 1) == '#';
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
                if (lastSlash >= 0 && lastSlash + 1 < raw.length() && raw.charAt(lastSlash + 1) == '#') {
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
