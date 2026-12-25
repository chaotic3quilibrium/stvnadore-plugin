package org.stvnadore.plugin.browser;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.ui.JBPopupMenu;
import com.intellij.ui.ComponentWithExpandableItems;
import com.intellij.ui.PopupHandler;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.table.JBTable;
import com.intellij.util.IconUtil;
import com.intellij.util.ui.JBUI;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.stvnadore.plugin.StvnBundle;
import org.stvnadore.plugin.settings.NamespaceEllipsisMode;

import javax.swing.Icon;
import javax.swing.JCheckBoxMenuItem;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JMenuItem;
import javax.swing.JTable;
import javax.swing.ScrollPaneConstants;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import javax.swing.border.Border;
import javax.swing.border.CompoundBorder;
import javax.swing.border.EmptyBorder;
import javax.swing.event.ChangeEvent;
import javax.swing.event.ListSelectionEvent;
import javax.swing.event.TableColumnModelEvent;
import javax.swing.event.TableColumnModelListener;
import javax.swing.table.DefaultTableCellRenderer;
import javax.swing.table.JTableHeader;
import javax.swing.table.TableCellRenderer;
import javax.swing.table.TableColumn;
import javax.swing.table.TableColumnModel;
import javax.swing.table.TableModel;
import javax.swing.table.TableRowSorter;
import java.awt.Component;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Insets;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.function.IntFunction;
import java.util.function.IntSupplier;
import java.util.function.Supplier;

/**
 * Spreadsheet-style column sizing, per-column width locking, divider double-click right-sizing,
 * sort-toggle deconfliction, and truncated-cell tooltip controller for {@link StvnNamespaceBrowserPopup}.
 */
@NullMarked
public final class StvnNamespaceColumnManager {

    static final int DIVIDER_HIT_TOLERANCE_PX = 4;
    static final int MAX_RIGHT_SIZED_COLUMN_WIDTH_PX = 4096;
    static final int MIN_WATERFILL_COLUMN_WIDTH_PX = 56;
    private static final int HEADER_ANTI_CLIP_GUARD_PX = 4;
    private static final int CELL_RIGHT_SIZE_GUARD_PX = 4;
    private static final int HEADER_LOCK_ICON_SIZE_PX = 11;
    private static final int HEADER_DUAL_ICON_GAP_PX = 2;
    private static final int HEADER_ICON_TEXT_GAP_PX = 3;
    private static final int USE_DEPTH_LEFT_INSET_PX = 6;
    private static final int CELL_HORIZONTAL_INSET_PX = 8;
    private static final int INITIAL_TARGET_VIEWPORT_WIDTH_PX = 900;

    /**
     * Parameterized column layout, header tooltip, and per-column ellipsis configuration for
     * spreadsheet-grade STVN popups.
     *
     * @param compactRightLockedColumnIndex model index of the default-locked right-aligned numeric count/depth column, or {@code -1} when all columns start unlocked
     * @param stretchUnlockedColumnIndex    model index of the primary wide unlocked column absorbing spare initial viewport width
     * @param targetInitialViewportWidthPx  target unscaled initial viewport width in pixels
     * @param initialUnlockedUnscaledWidths initial unscaled widths for unlocked columns prior to content measurement
     * @param contentCapUnscaledWidths      unscaled cap widths during initial content measurement
     * @param contentFloorUnscaledWidths    unscaled floor widths during initial content measurement
     * @param headerTooltipProvider         function returning a header tooltip for a given {@code modelCol}, or {@code null}
     * @param columnEllipsisModeProvider    function returning an optional per-column {@link NamespaceEllipsisMode} override for {@code modelCol}
     */
    public record ColumnSchemaConfig(
        int compactRightLockedColumnIndex,
        int stretchUnlockedColumnIndex,
        int targetInitialViewportWidthPx,
        int[] initialUnlockedUnscaledWidths,
        int[] contentCapUnscaledWidths,
        int[] contentFloorUnscaledWidths,
        IntFunction<@Nullable String> headerTooltipProvider,
        IntFunction<Optional<NamespaceEllipsisMode>> columnEllipsisModeProvider
    ) {
        /**
         * Backward-compatible constructor using the table-wide ellipsis mode supplier for all columns.
         *
         * @param compactRightLockedColumnIndex model index of the default-locked right-aligned numeric column, or {@code -1}
         * @param stretchUnlockedColumnIndex    model index of the primary stretch column
         * @param targetInitialViewportWidthPx  target unscaled initial viewport width in pixels
         * @param initialUnlockedUnscaledWidths initial unscaled widths for unlocked columns
         * @param contentCapUnscaledWidths      unscaled cap widths during initial content measurement
         * @param contentFloorUnscaledWidths    unscaled floor widths during initial content measurement
         * @param headerTooltipProvider         header tooltip provider by model column index
         */
        public ColumnSchemaConfig(
            int compactRightLockedColumnIndex,
            int stretchUnlockedColumnIndex,
            int targetInitialViewportWidthPx,
            int[] initialUnlockedUnscaledWidths,
            int[] contentCapUnscaledWidths,
            int[] contentFloorUnscaledWidths,
            IntFunction<@Nullable String> headerTooltipProvider
        ) {
            this(
                compactRightLockedColumnIndex,
                stretchUnlockedColumnIndex,
                targetInitialViewportWidthPx,
                initialUnlockedUnscaledWidths,
                contentCapUnscaledWidths,
                contentFloorUnscaledWidths,
                headerTooltipProvider,
                modelCol -> Optional.empty()
            );
        }
    }

    private final JBTable table;
    private final ColumnSchemaConfig schemaConfig;
    private final StvnDividerGuardedRowSorter rowSorter;
    private final TableCellRenderer delegateHeaderRenderer;
    private final StvnNamespaceCellRenderer cellRenderer;
    private final Icon headerLockIcon;
    private final boolean[] lockedByModelColumn;
    private final int exactUseDepthHeaderWidth;
    private boolean userCustomizedWidths;
    private boolean initialContentWidthsApplied;
    private boolean measuringUnconstrainedPreferredWidth;
    private @Nullable Runnable fitWindowAction;
    private BooleanSupplier fitWindowEnabledSupplier = () -> true;
    private Supplier<StvnNamespaceScope> activeScopeSupplier = () -> StvnNamespaceScope.DEFS;
    private Supplier<NamespaceEllipsisMode> ellipsisModeSupplier = () -> NamespaceEllipsisMode.MIDDLE;
    private IntSupplier preservedSuffixLengthSupplier = () -> StvnCellTextEllipsizer.DEFAULT_SUFFIX_CODE_POINTS;

    StvnNamespaceColumnManager(JBTable table, JBScrollPane scrollPane, StvnNamespaceTableModel tableModel) {
        this(
            table,
            scrollPane,
            tableModel,
            new ColumnSchemaConfig(
                StvnNamespaceTableModel.COL_USE_DEPTH,
                StvnNamespaceTableModel.COL_RESOLVED_TYPE,
                INITIAL_TARGET_VIEWPORT_WIDTH_PX,
                new int[]{175, 160, 200, 270},
                new int[]{230, 210, 250, 420},
                new int[]{150, 140, 175, 250},
                modelCol -> null
            )
        );
    }

    /**
     * Constructs a parameterized spreadsheet column manager for {@code table}, {@code scrollPane}, and {@code tableModel}.
     *
     * @param table        target {@link JBTable}
     * @param scrollPane   enclosing {@link JBScrollPane}
     * @param tableModel   backing {@link TableModel}
     * @param schemaConfig column schema configuration
     */
    public StvnNamespaceColumnManager(
        JBTable table,
        JBScrollPane scrollPane,
        TableModel tableModel,
        ColumnSchemaConfig schemaConfig
    ) {
        this.table = table;
        this.schemaConfig = schemaConfig;
        this.lockedByModelColumn = new boolean[tableModel.getColumnCount()];
        int compactIdx = schemaConfig.compactRightLockedColumnIndex();
        if (compactIdx >= 0 && compactIdx < this.lockedByModelColumn.length) {
            this.lockedByModelColumn[compactIdx] = true;
        }

        Icon rawLock = AllIcons.Ide.Readonly;
        float scaleFactor = rawLock.getIconWidth() > 0
            ? (float) JBUI.scale(HEADER_LOCK_ICON_SIZE_PX) / rawLock.getIconWidth()
            : 0.7f;
        this.headerLockIcon = IconUtil.scale(rawLock, null, scaleFactor);

        this.rowSorter = new StvnDividerGuardedRowSorter(tableModel);
        table.setRowSorter(rowSorter);
        table.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
        table.setFillsViewportHeight(true);
        table.setExpandableItemsEnabled(false);

        scrollPane.setHorizontalScrollBarPolicy(ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED);
        scrollPane.setVerticalScrollBarPolicy(ScrollPaneConstants.VERTICAL_SCROLLBAR_AS_NEEDED);
        scrollPane.getViewport().setBackground(table.getBackground());

        JTableHeader header = table.getTableHeader();
        if (header instanceof ComponentWithExpandableItems<?> expandableHeader) {
            expandableHeader.setExpandableItemsEnabled(false);
        }
        this.delegateHeaderRenderer = header.getDefaultRenderer();
        header.setDefaultRenderer(new StvnHeaderRenderer());

        this.cellRenderer = new StvnNamespaceCellRenderer();
        table.setDefaultRenderer(String.class, this.cellRenderer);
        table.setDefaultRenderer(Integer.class, this.cellRenderer);
        table.setAutoCreateColumnsFromModel(false);

        int compactViewCol = compactIdx >= 0 ? table.convertColumnIndexToView(compactIdx) : -1;
        this.exactUseDepthHeaderWidth = compactViewCol >= 0
            ? computeExactUseDepthHeaderWidth(compactViewCol)
            : 0;

        initializeDefaultColumnWidths();
        installHeaderDividerAndContextMenuListeners(header);
    }

    void setActiveScopeSupplier(Supplier<StvnNamespaceScope> activeScopeSupplier) {
        this.activeScopeSupplier = activeScopeSupplier;
    }

    /**
     * Configures dynamic cell-ellipsis settings suppliers.
     *
     * @param ellipsisModeSupplier          supplier returning {@link NamespaceEllipsisMode}
     * @param preservedSuffixLengthSupplier supplier returning preserved trailing suffix length in code points
     */
    public void setEllipsisSettingsSuppliers(
        Supplier<NamespaceEllipsisMode> ellipsisModeSupplier,
        IntSupplier preservedSuffixLengthSupplier
    ) {
        this.ellipsisModeSupplier = ellipsisModeSupplier;
        this.preservedSuffixLengthSupplier = preservedSuffixLengthSupplier;
    }

    /**
     * Resolves the effective {@link NamespaceEllipsisMode} governing {@code modelCol}, preferring
     * any per-column override configured on {@link ColumnSchemaConfig#columnEllipsisModeProvider()}
     * before falling back to the table-wide ellipsis mode supplier.
     *
     * @param modelCol model column index
     * @return effective {@link NamespaceEllipsisMode}
     */
    public NamespaceEllipsisMode resolveEffectiveEllipsisMode(int modelCol) {
        return schemaConfig.columnEllipsisModeProvider().apply(modelCol).orElseGet(ellipsisModeSupplier);
    }

    /**
     * Returns the exact pixel width computed for the default-locked compact numeric column header.
     *
     * @return exact locked header pixel width
     */
    public int getExactUseDepthHeaderWidth() {
        return exactUseDepthHeaderWidth;
    }

    /**
     * Returns the divider-guarded row sorter attached to {@code table}.
     *
     * @return divider-guarded row sorter
     */
    public StvnDividerGuardedRowSorter getRowSorter() {
        return rowSorter;
    }

    /**
     * Returns whether {@code modelCol} currently has its width locked.
     *
     * @param modelCol model column index
     * @return {@code true} if locked
     */
    public boolean isModelColumnLocked(int modelCol) {
        return modelCol >= 0 && modelCol < lockedByModelColumn.length && lockedByModelColumn[modelCol];
    }

    /**
     * Returns whether the column at {@code viewCol} currently has its width locked.
     *
     * @param viewCol view column index
     * @return {@code true} if the column width is locked
     */
    public boolean isViewColumnLocked(int viewCol) {
        if (viewCol < 0 || viewCol >= table.getColumnCount()) {
            return false;
        }
        return isModelColumnLocked(table.convertColumnIndexToModel(viewCol));
    }

    /**
     * Binds the popup window-fit callback and readiness predicate invoked by the header context menu.
     *
     * @param fitWindowAction          callback fitting unlocked columns and popup window bounds
     * @param fitWindowEnabledSupplier readiness predicate returning {@code true} once async snapshot loading completes
     */
    public void setFitWindowAction(@Nullable Runnable fitWindowAction, BooleanSupplier fitWindowEnabledSupplier) {
        this.fitWindowAction = fitWindowAction;
        this.fitWindowEnabledSupplier = fitWindowEnabledSupplier;
    }

    /**
     * Returns whether at least one column in the table model is currently unlocked.
     *
     * @return {@code true} if any column is unlocked
     */
    public boolean hasAnyUnlockedColumn() {
        for (boolean locked : lockedByModelColumn) {
            if (!locked) {
                return true;
            }
        }
        return false;
    }

    /**
     * Returns whether the user has manually resized, locked/unlocked, or right-sized any column.
     *
     * @return {@code true} if column widths were customized after table construction
     */
    public boolean hasUserCustomizedWidths() {
        return userCustomizedWidths;
    }

    /**
     * Returns {@code true} when every unlocked column is already within {@code +-1px} of its target
     * right-sized pixel width (or when zero columns are unlocked).
     *
     * @return {@code true} if no unlocked column requires horizontal right-sizing
     */
    public boolean areAllUnlockedColumnsRightSized() {
        TableColumnModel cm = table.getColumnModel();
        for (int viewCol = 0; viewCol < cm.getColumnCount(); viewCol++) {
            if (!isViewColumnLocked(viewCol)) {
                TableColumn col = cm.getColumn(viewCol);
                int targetWidth = computeRightSizedWidth(viewCol);
                if (Math.abs(col.getWidth() - targetWidth) > 1) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * Computes the authoritative total pixel width required across all visible columns in {@code table},
     * taking the maximum of summed {@link TableColumn#getWidth()}, {@link TableColumnModel#getTotalColumnWidth()},
     * and {@link JTable#getPreferredSize()}{@code .width}.
     *
     * @return total pixel width across all columns
     */
    public int computeTotalColumnsWidth() {
        TableColumnModel cm = table.getColumnModel();
        int summedWidths = 0;
        for (int viewCol = 0; viewCol < cm.getColumnCount(); viewCol++) {
            summedWidths += cm.getColumn(viewCol).getWidth();
        }
        return Math.max(table.getPreferredSize().width, Math.max(summedWidths, cm.getTotalColumnWidth()));
    }

    /**
     * Locks or unlocks {@code viewCol} at its current pixel width.
     *
     * @param viewCol view column index
     * @param locked  {@code true} to lock width; {@code false} to unlock
     */
    public void setViewColumnLocked(int viewCol, boolean locked) {
        if (viewCol < 0 || viewCol >= table.getColumnCount()) {
            return;
        }
        int modelCol = table.convertColumnIndexToModel(viewCol);
        TableColumn col = table.getColumnModel().getColumn(viewCol);
        int currentWidth = col.getWidth() > 0 ? col.getWidth() : col.getPreferredWidth();
        lockedByModelColumn[modelCol] = locked;
        userCustomizedWidths = true;

        if (locked) {
            applyLockedWidth(col, currentWidth);
        } else {
            int floor = Math.min(currentWidth, computeMinHeaderFloorWidth(viewCol));
            applyUnlockedWidth(col, currentWidth, floor);
        }
        refreshTableAndHeaderLayout();
    }

    /**
     * Right-sizes {@code viewCol} to its unconstrained header and cell content width when unlocked.
     *
     * @param viewCol view column index
     * @return {@code true} if {@code viewCol} was unlocked and right-sized
     */
    public boolean rightSizeViewColumnIfUnlocked(int viewCol) {
        if (viewCol < 0 || viewCol >= table.getColumnCount() || isViewColumnLocked(viewCol)) {
            return false;
        }
        userCustomizedWidths = true;
        TableColumn col = table.getColumnModel().getColumn(viewCol);
        int targetWidth = computeRightSizedWidth(viewCol);
        col.setPreferredWidth(targetWidth);
        col.setWidth(targetWidth);
        refreshTableAndHeaderLayout();
        return true;
    }

    /**
     * Right-sizes every unlocked column in the table to fit its header and visible cell contents,
     * leaving all locked columns at their exact pixel widths.
     */
    public void rightSizeAllUnlockedColumns() {
        boolean changed = false;
        for (int viewCol = 0; viewCol < table.getColumnCount(); viewCol++) {
            if (!isViewColumnLocked(viewCol)) {
                TableColumn col = table.getColumnModel().getColumn(viewCol);
                int targetWidth = computeRightSizedWidth(viewCol);
                col.setPreferredWidth(targetWidth);
                col.setWidth(targetWidth);
                changed = true;
            }
        }
        if (changed) {
            userCustomizedWidths = true;
            refreshTableAndHeaderLayout();
        }
    }

    /**
     * Fits unlocked columns to {@code maxColsBudget} via bounded water-filling cap compression:
     * applies full unconstrained natural widths when {@code sum <= maxColsBudget}, or caps only the
     * widest unlocked column(s) to fit within {@code maxColsBudget} while preserving all locked columns.
     *
     * @param maxColsBudget maximum total horizontal pixel budget available across all visible columns
     */
    public void fitUnlockedColumnsToBudget(int maxColsBudget) {
        TableColumnModel cm = table.getColumnModel();
        int colCount = cm.getColumnCount();
        if (colCount <= 0) {
            return;
        }
        int[] naturalWidths = new int[colCount];
        boolean[] locked = new boolean[colCount];
        int[] minFloors = new int[colCount];
        for (int viewCol = 0; viewCol < colCount; viewCol++) {
            TableColumn col = cm.getColumn(viewCol);
            locked[viewCol] = isViewColumnLocked(viewCol);
            naturalWidths[viewCol] = locked[viewCol] ? col.getWidth() : computeRightSizedWidth(viewCol);
            minFloors[viewCol] = locked[viewCol] ? col.getWidth() : computeMinHeaderFloorWidth(viewCol);
        }
        int[] fittedWidths = StvnColumnWaterFillSolver.solveFittedColumnWidths(
            naturalWidths,
            locked,
            minFloors,
            JBUI.scale(MIN_WATERFILL_COLUMN_WIDTH_PX),
            maxColsBudget
        );
        boolean changed = false;
        for (int viewCol = 0; viewCol < colCount; viewCol++) {
            if (!locked[viewCol]) {
                TableColumn col = cm.getColumn(viewCol);
                applyUnlockedWidth(col, fittedWidths[viewCol], minFloors[viewCol]);
                changed = true;
            }
        }
        if (changed) {
            userCustomizedWidths = true;
            refreshTableAndHeaderLayout();
        }
    }

    /**
     * Applies initial bounded content widths once on the first non-empty table load unless the user
     * has already customized column widths.
     */
    public void applyInitialContentWidthsIfUnmodified() {
        if (userCustomizedWidths || initialContentWidthsApplied || table.getRowCount() == 0) {
            return;
        }
        initialContentWidthsApplied = true;
        int[] unscaledCaps = schemaConfig.contentCapUnscaledWidths();
        int[] unscaledFloors = schemaConfig.contentFloorUnscaledWidths();
        int totalAssigned = 0;
        TableColumnModel cm = table.getColumnModel();
        for (int viewCol = 0; viewCol < cm.getColumnCount(); viewCol++) {
            int modelCol = table.convertColumnIndexToModel(viewCol);
            TableColumn col = cm.getColumn(viewCol);
            if (isModelColumnLocked(modelCol)) {
                totalAssigned += col.getWidth();
                continue;
            }
            int rightSized = computeRightSizedWidth(viewCol);
            int cap = JBUI.scale(unscaledCaps[Math.min(modelCol, unscaledCaps.length - 1)]);
            int floor = JBUI.scale(unscaledFloors[Math.min(modelCol, unscaledFloors.length - 1)]);
            int initialW = Math.max(floor, Math.min(cap, rightSized));
            col.setPreferredWidth(initialW);
            col.setWidth(initialW);
            totalAssigned += initialW;
        }
        int targetViewport = JBUI.scale(schemaConfig.targetInitialViewportWidthPx());
        int stretchModelCol = schemaConfig.stretchUnlockedColumnIndex();
        int stretchViewCol = stretchModelCol >= 0 ? table.convertColumnIndexToView(stretchModelCol) : -1;
        if (totalAssigned < targetViewport
                && stretchViewCol >= 0
                && !isModelColumnLocked(stretchModelCol)) {
            TableColumn stretchCol = cm.getColumn(stretchViewCol);
            int expanded = stretchCol.getWidth() + (targetViewport - totalAssigned);
            stretchCol.setPreferredWidth(expanded);
            stretchCol.setWidth(expanded);
        }
        refreshTableAndHeaderLayout();
    }

    /**
     * Marks initial content width calculation complete.
     */
    public void markInitialSnapshotComplete() {
        this.initialContentWidthsApplied = true;
    }

    int findDividerViewColumn(JTableHeader header, Point point) {
        int headerHeight = header.getHeight();
        if (point.y < 0 || (headerHeight > 0 && point.y > headerHeight)) {
            return -1;
        }
        int tolerance = JBUI.scale(DIVIDER_HIT_TOLERANCE_PX);
        int bestCol = -1;
        int bestDist = Integer.MAX_VALUE;
        for (int viewCol = 0; viewCol < header.getColumnModel().getColumnCount(); viewCol++) {
            Rectangle rect = header.getHeaderRect(viewCol);
            int rightEdgeX = rect.x + rect.width;
            int dist = Math.abs(point.x - rightEdgeX);
            if (dist <= tolerance && dist < bestDist) {
                bestDist = dist;
                bestCol = viewCol;
            }
        }
        return bestCol;
    }

    /**
     * Computes the unconstrained right-sized pixel width for {@code viewCol}.
     *
     * @param viewCol view column index
     * @return unconstrained right-sized column width in pixels
     */
    public int computeRightSizedWidth(int viewCol) {
        int modelCol = table.convertColumnIndexToModel(viewCol);
        int headerReq = measureHeaderWidth(viewCol, isModelColumnLocked(modelCol), true);
        int maxCellReq = 0;
        measuringUnconstrainedPreferredWidth = true;
        try {
            for (int row = 0; row < table.getRowCount(); row++) {
                TableCellRenderer renderer = table.getCellRenderer(row, viewCol);
                Component comp = table.prepareRenderer(renderer, row, viewCol);
                maxCellReq = Math.max(maxCellReq, comp.getPreferredSize().width);
            }
        } finally {
            measuringUnconstrainedPreferredWidth = false;
        }
        int floor = computeMinHeaderFloorWidth(viewCol);
        int paddedCellWidth = maxCellReq > 0 ? maxCellReq + JBUI.scale(CELL_RIGHT_SIZE_GUARD_PX) : 0;
        int raw = Math.max(floor, Math.max(headerReq, paddedCellWidth));
        return Math.min(JBUI.scale(MAX_RIGHT_SIZED_COLUMN_WIDTH_PX), raw);
    }

    /**
     * Resolves the custom header tooltip at {@code headerPoint} using {@link ColumnSchemaConfig#headerTooltipProvider()}.
     *
     * @param headerPoint point in {@link JTableHeader} coordinates
     * @return localized STE header tooltip, or {@code null}
     */
    public @Nullable String resolveHeaderTooltip(Point headerPoint) {
        JTableHeader header = table.getTableHeader();
        if (header == null) {
            return null;
        }
        int viewCol = header.columnAtPoint(headerPoint);
        if (viewCol < 0 || viewCol >= table.getColumnCount()) {
            return null;
        }
        int modelCol = table.convertColumnIndexToModel(viewCol);
        String configured = schemaConfig.headerTooltipProvider().apply(modelCol);
        if (configured != null) {
            return configured;
        }
        if (modelCol == schemaConfig.compactRightLockedColumnIndex()
                && modelCol == StvnNamespaceTableModel.COL_USE_DEPTH) {
            return resolveUseDepthHeaderTooltip(activeScopeSupplier.get());
        }
        return null;
    }

    /**
     * Resolves the constructive VOP grounding header tooltip when hovering the {@code Use Depth} column
     * header ({@link StvnNamespaceTableModel#COL_USE_DEPTH}), returning {@code null} for all other headers.
     *
     * @param headerPoint point in {@link JTableHeader} coordinates
     * @param activeScope active namespace browser scope ({@code :defs}, {@code :type}, or {@code :body})
     * @return localized STE tooltip for {@code Use Depth}, or {@code null}
     */
    public @Nullable String resolveHeaderTooltip(Point headerPoint, StvnNamespaceScope activeScope) {
        JTableHeader header = table.getTableHeader();
        if (header == null) {
            return null;
        }
        int viewCol = header.columnAtPoint(headerPoint);
        if (viewCol < 0 || viewCol >= table.getColumnCount()) {
            return null;
        }
        int modelCol = table.convertColumnIndexToModel(viewCol);
        String configured = schemaConfig.headerTooltipProvider().apply(modelCol);
        if (configured != null) {
            return configured;
        }
        if (modelCol != StvnNamespaceTableModel.COL_USE_DEPTH) {
            return null;
        }
        return resolveUseDepthHeaderTooltip(activeScope);
    }

    static String resolveUseDepthHeaderTooltip(StvnNamespaceScope activeScope) {
        return StvnBundle.message("stvn.browser.column.useDepth.tooltip.defs");
    }

    /**
     * Builds the header right-click context menu for {@code viewCol}.
     *
     * @param viewCol view column index
     * @return constructed {@link JBPopupMenu}
     */
    public JBPopupMenu buildHeaderContextMenu(int viewCol) {
        var menu = new JBPopupMenu();
        boolean currentlyLocked = isViewColumnLocked(viewCol);

        var lockItem = new JCheckBoxMenuItem(
            StvnBundle.message("stvn.browser.header.menu.lockWidth"),
            currentlyLocked
        );
        lockItem.addActionListener(e -> setViewColumnLocked(viewCol, lockItem.isSelected()));
        menu.add(lockItem);

        var rightSizeSingle = new JMenuItem(StvnBundle.message("stvn.browser.header.menu.rightSizeColumn"));
        rightSizeSingle.setEnabled(!currentlyLocked);
        rightSizeSingle.addActionListener(e -> rightSizeViewColumnIfUnlocked(viewCol));
        menu.add(rightSizeSingle);

        var rightSizeAll = new JMenuItem(StvnBundle.message("stvn.browser.header.menu.rightSizeAllUnlocked"));
        rightSizeAll.setEnabled(hasAnyUnlockedColumn());
        rightSizeAll.addActionListener(e -> rightSizeAllUnlockedColumns());
        menu.add(rightSizeAll);

        var fitWindowItem = new JMenuItem(
            StvnBundle.message("stvn.browser.header.menu.fitWindowToContent").replace("\u001B", "")
        );
        fitWindowItem.setEnabled(fitWindowAction != null && fitWindowEnabledSupplier.getAsBoolean());
        fitWindowItem.addActionListener(e -> {
            if (fitWindowAction != null && fitWindowEnabledSupplier.getAsBoolean()) {
                fitWindowAction.run();
            }
        });
        menu.add(fitWindowItem);

        return menu;
    }

    /**
     * Resolves the full-text hover tooltip when hovering an ellipsized table cell.
     *
     * @param e mouse event in {@link JBTable} coordinates
     * @return full untruncated cell string if truncated, or {@code null}
     */
    public @Nullable String resolveTruncatedCellTooltip(MouseEvent e) {
        Point p = e.getPoint();
        int row = table.rowAtPoint(p);
        int col = table.columnAtPoint(p);
        if (row < 0 || col < 0) {
            return null;
        }
        TableCellRenderer renderer = table.getCellRenderer(row, col);
        Component comp = table.prepareRenderer(renderer, row, col);
        return comp instanceof JComponent jc ? jc.getToolTipText() : null;
    }

    private void initializeDefaultColumnWidths() {
        int[] unscaled = schemaConfig.initialUnlockedUnscaledWidths();
        int targetTotal = JBUI.scale(schemaConfig.targetInitialViewportWidthPx());
        int stretchModelCol = schemaConfig.stretchUnlockedColumnIndex();
        int nonStretchSum = exactUseDepthHeaderWidth;
        int[] initialUnlocked = new int[unscaled.length];
        for (int i = 0; i < unscaled.length; i++) {
            initialUnlocked[i] = JBUI.scale(unscaled[i]);
            if (i != stretchModelCol) {
                nonStretchSum += initialUnlocked[i];
            }
        }
        if (stretchModelCol >= 0 && stretchModelCol < initialUnlocked.length) {
            initialUnlocked[stretchModelCol] = Math.max(
                initialUnlocked[stretchModelCol],
                targetTotal - nonStretchSum
            );
        }

        TableColumnModel cm = table.getColumnModel();
        for (int viewCol = 0; viewCol < cm.getColumnCount(); viewCol++) {
            int modelCol = table.convertColumnIndexToModel(viewCol);
            TableColumn col = cm.getColumn(viewCol);
            if (modelCol == schemaConfig.compactRightLockedColumnIndex()) {
                applyLockedWidth(col, exactUseDepthHeaderWidth);
            } else {
                int floor = computeMinHeaderFloorWidth(viewCol);
                int width = Math.max(floor, initialUnlocked[Math.min(modelCol, initialUnlocked.length - 1)]);
                applyUnlockedWidth(col, width, floor);
            }
        }
    }

    private void installHeaderDividerAndContextMenuListeners(JTableHeader header) {
        table.getColumnModel().addColumnModelListener(new TableColumnModelListener() {
            @Override
            public void columnAdded(TableColumnModelEvent e) {
            }

            @Override
            public void columnRemoved(TableColumnModelEvent e) {
            }

            @Override
            public void columnMoved(TableColumnModelEvent e) {
            }

            @Override
            public void columnMarginChanged(ChangeEvent e) {
                if (header.getResizingColumn() != null) {
                    userCustomizedWidths = true;
                }
            }

            @Override
            public void columnSelectionChanged(ListSelectionEvent e) {
            }
        });

        header.addMouseListener(new MouseAdapter() {
            @Override
            public void mousePressed(MouseEvent e) {
                if (SwingUtilities.isLeftMouseButton(e)) {
                    int divCol = findDividerViewColumn(header, e.getPoint());
                    rowSorter.setSuppressSortToggle(divCol >= 0);
                    if (divCol >= 0 && !isViewColumnLocked(divCol)) {
                        userCustomizedWidths = true;
                    }
                }
            }

            @Override
            public void mouseReleased(MouseEvent e) {
                if (SwingUtilities.isLeftMouseButton(e) && rowSorter.isSuppressSortToggle()) {
                    SwingUtilities.invokeLater(() -> rowSorter.setSuppressSortToggle(false));
                }
            }

            @Override
            public void mouseClicked(MouseEvent e) {
                if (SwingUtilities.isLeftMouseButton(e)) {
                    try {
                        int divCol = findDividerViewColumn(header, e.getPoint());
                        if (divCol >= 0) {
                            e.consume();
                            if (e.getClickCount() == 2) {
                                rightSizeViewColumnIfUnlocked(divCol);
                            }
                        }
                    } finally {
                        rowSorter.setSuppressSortToggle(false);
                    }
                }
            }
        });

        header.addMouseListener(new PopupHandler() {
            @Override
            public void invokePopup(Component comp, int x, int y) {
                int viewCol = header.columnAtPoint(new Point(x, y));
                if (viewCol >= 0) {
                    buildHeaderContextMenu(viewCol).show(comp, x, y);
                }
            }
        });
    }

    private int computeExactUseDepthHeaderWidth(int viewCol) {
        int headerReq = measureHeaderWidth(viewCol, true, true);
        Component sampleComp = cellRenderer.getTableCellRendererComponent(table, 999, false, false, -1, viewCol);
        int sampleCellReq = sampleComp.getPreferredSize().width + JBUI.scale(HEADER_ANTI_CLIP_GUARD_PX);
        return Math.max(headerReq, sampleCellReq);
    }

    int computeMinHeaderFloorWidth(int viewCol) {
        return measureHeaderWidth(viewCol, false, false);
    }

    int measureHeaderWidth(int viewCol, boolean includeLockIcon, boolean includeSortReserve) {
        Object headerValue = table.getColumnModel().getColumn(viewCol).getHeaderValue();
        Component comp = delegateHeaderRenderer.getTableCellRendererComponent(
            table, headerValue, false, false, -1, viewCol
        );
        int modelCol = table.convertColumnIndexToModel(viewCol);
        boolean isCompactRight = modelCol == schemaConfig.compactRightLockedColumnIndex();
        Icon sortReserve = includeSortReserve ? createSortReserveIcon() : null;
        configureHeaderComponent(comp, isCompactRight, includeLockIcon, sortReserve);
        return comp.getPreferredSize().width + JBUI.scale(HEADER_ANTI_CLIP_GUARD_PX);
    }

    private void configureHeaderComponent(
        Component comp,
        boolean isUseDepth,
        boolean includeLockIcon,
        @Nullable Icon sortIcon
    ) {
        if (comp instanceof JComponent jc) {
            normalizeHeaderHorizontalBorder(jc, isUseDepth);
        }
        if (comp instanceof JLabel label) {
            Icon combined = composeHeaderIcons(includeLockIcon ? headerLockIcon : null, sortIcon);
            label.setHorizontalAlignment(isUseDepth ? SwingConstants.RIGHT : SwingConstants.LEFT);
            label.setHorizontalTextPosition(SwingConstants.LEADING);
            label.setIconTextGap(combined != null ? JBUI.scale(HEADER_ICON_TEXT_GAP_PX) : 0);
            label.setIcon(combined);
        }
    }

    private static void normalizeHeaderHorizontalBorder(JComponent comp, boolean isUseDepth) {
        Border border = comp.getBorder();
        int targetLeft = JBUI.scale(isUseDepth ? USE_DEPTH_LEFT_INSET_PX : CELL_HORIZONTAL_INSET_PX);
        int targetRight = JBUI.scale(CELL_HORIZONTAL_INSET_PX);
        if (border instanceof CompoundBorder cb) {
            Border outer = cb.getOutsideBorder();
            Border inner = cb.getInsideBorder();
            Insets outerIns = outer != null ? outer.getBorderInsets(comp) : JBUI.emptyInsets();
            Insets innerIns = inner != null ? inner.getBorderInsets(comp) : JBUI.emptyInsets();
            if (outer instanceof EmptyBorder && inner instanceof EmptyBorder) {
                comp.setBorder(JBUI.Borders.empty(
                    outerIns.top + innerIns.top,
                    targetLeft,
                    outerIns.bottom + innerIns.bottom,
                    targetRight
                ));
                return;
            }
            if (outer instanceof EmptyBorder && inner != null) {
                int extraLeft = Math.max(0, targetLeft - innerIns.left);
                int extraRight = Math.max(0, targetRight - innerIns.right);
                comp.setBorder(new CompoundBorder(
                    JBUI.Borders.empty(outerIns.top, extraLeft, outerIns.bottom, extraRight),
                    inner
                ));
                return;
            }
            if (inner instanceof EmptyBorder && outer != null) {
                int extraLeft = Math.max(0, targetLeft - outerIns.left);
                int extraRight = Math.max(0, targetRight - outerIns.right);
                comp.setBorder(new CompoundBorder(
                    outer,
                    JBUI.Borders.empty(innerIns.top, extraLeft, innerIns.bottom, extraRight)
                ));
                return;
            }
        } else if (border instanceof EmptyBorder eb) {
            Insets ins = eb.getBorderInsets(comp);
            comp.setBorder(JBUI.Borders.empty(ins.top, targetLeft, ins.bottom, targetRight));
        }
    }

    private Icon createSortReserveIcon() {
        Icon asc = UIManager.getIcon("Table.ascendingSortIcon");
        Icon desc = UIManager.getIcon("Table.descendingSortIcon");
        int actualSortW = Math.max(asc != null ? asc.getIconWidth() : 0, desc != null ? desc.getIconWidth() : 0);
        int w = actualSortW > 0 ? actualSortW : JBUI.scale(10);
        int h = Math.max(JBUI.scale(10), headerLockIcon.getIconHeight());
        return new EmptyReserveIcon(w, h);
    }

    private static @Nullable Icon composeHeaderIcons(@Nullable Icon first, @Nullable Icon second) {
        if (first == null) {
            return second;
        }
        if (second == null) {
            return first;
        }
        return new DualHeaderIcon(first, JBUI.scale(HEADER_DUAL_ICON_GAP_PX), second);
    }

    private static void applyLockedWidth(TableColumn col, int width) {
        col.setMinWidth(0);
        col.setMaxWidth(Integer.MAX_VALUE);
        col.setPreferredWidth(width);
        col.setWidth(width);
        col.setMinWidth(width);
        col.setMaxWidth(width);
        col.setResizable(false);
    }

    private static void applyUnlockedWidth(TableColumn col, int width, int minFloor) {
        int dragFloor = Math.min(minFloor, JBUI.scale(MIN_WATERFILL_COLUMN_WIDTH_PX));
        int safeFloor = Math.max(JBUI.scale(32), Math.min(width, Math.max(dragFloor, JBUI.scale(MIN_WATERFILL_COLUMN_WIDTH_PX))));
        col.setMinWidth(safeFloor);
        col.setMaxWidth(Integer.MAX_VALUE);
        col.setPreferredWidth(width);
        col.setWidth(width);
        col.setResizable(true);
    }

    private void refreshTableAndHeaderLayout() {
        JTableHeader header = table.getTableHeader();
        if (header != null) {
            header.revalidate();
            header.repaint();
        }
        table.revalidate();
        table.repaint();
    }

    /**
     * Table row sorter that suppresses sort-order toggles while double-clicking or dragging a header divider.
     */
    public static final class StvnDividerGuardedRowSorter extends TableRowSorter<TableModel> {
        private boolean suppressSortToggle;

        /**
         * Constructs a divider-guarded row sorter for {@code model}.
         *
         * @param model backing table model
         */
        public StvnDividerGuardedRowSorter(TableModel model) {
            super(model);
        }

        /**
         * Returns whether sort-order toggles are currently suppressed due to divider interaction.
         *
         * @return {@code true} if suppressed
         */
        public boolean isSuppressSortToggle() {
            return suppressSortToggle;
        }

        /**
         * Enables or disables sort-order toggle suppression.
         *
         * @param suppressSortToggle {@code true} to suppress sort toggles
         */
        public void setSuppressSortToggle(boolean suppressSortToggle) {
            this.suppressSortToggle = suppressSortToggle;
        }

        @Override
        public void toggleSortOrder(int column) {
            if (suppressSortToggle) {
                return;
            }
            super.toggleSortOrder(column);
        }
    }

    private final class StvnHeaderRenderer implements TableCellRenderer {
        @Override
        public Component getTableCellRendererComponent(
            JTable tbl,
            @Nullable Object value,
            boolean isSelected,
            boolean hasFocus,
            int row,
            int column
        ) {
            Component comp = delegateHeaderRenderer.getTableCellRendererComponent(
                tbl, value, isSelected, hasFocus, row, column
            );
            int modelCol = tbl.convertColumnIndexToModel(column);
            boolean isCompactRight = modelCol == schemaConfig.compactRightLockedColumnIndex();
            Icon sortIcon = comp instanceof JLabel label ? label.getIcon() : null;
            configureHeaderComponent(comp, isCompactRight, isModelColumnLocked(modelCol), sortIcon);
            if (comp instanceof JComponent jc) {
                String configuredTooltip = schemaConfig.headerTooltipProvider().apply(modelCol);
                if (configuredTooltip != null) {
                    jc.setToolTipText(configuredTooltip);
                } else {
                    jc.setToolTipText(
                        (isCompactRight && modelCol == StvnNamespaceTableModel.COL_USE_DEPTH)
                            ? resolveUseDepthHeaderTooltip(activeScopeSupplier.get())
                            : null
                    );
                }
            }
            return comp;
        }
    }

    private final class StvnNamespaceCellRenderer extends DefaultTableCellRenderer {
        @Override
        public Component getTableCellRendererComponent(
            JTable tbl,
            @Nullable Object value,
            boolean isSelected,
            boolean hasFocus,
            int row,
            int column
        ) {
            Component comp = super.getTableCellRendererComponent(tbl, value, isSelected, hasFocus, row, column);
            int modelCol = tbl.convertColumnIndexToModel(column);
            setHorizontalAlignment(
                modelCol == schemaConfig.compactRightLockedColumnIndex()
                    ? SwingConstants.RIGHT
                    : SwingConstants.LEFT
            );
            setBorder(JBUI.Borders.empty(0, CELL_HORIZONTAL_INSET_PX));

            String fullText = value == null ? "" : value.toString();
            if (measuringUnconstrainedPreferredWidth
                    || row < 0
                    || column < 0
                    || column >= tbl.getColumnCount()
                    || fullText.isEmpty()) {
                setText(fullText);
                setToolTipText(null);
                return comp;
            }

            int cellWidth = tbl.getCellRect(row, column, false).width;
            if (cellWidth <= 0) {
                cellWidth = tbl.getColumnModel().getColumn(column).getWidth() - tbl.getIntercellSpacing().width;
            }
            if (cellWidth <= 0) {
                setText(fullText);
                setToolTipText(null);
                return comp;
            }

            Insets insets = getInsets();
            int availableTextWidth = Math.max(0, cellWidth - insets.left - insets.right);
            FontMetrics fm = getFontMetrics(getFont());
            StvnCellTextEllipsizer.EllipsisResult ellipsized = StvnCellTextEllipsizer.ellipsize(
                fullText,
                availableTextWidth,
                fm::stringWidth,
                resolveEffectiveEllipsisMode(modelCol),
                preservedSuffixLengthSupplier.getAsInt()
            );
            setText(ellipsized.displayText());
            setToolTipText(ellipsized.truncated() ? fullText : null);
            return comp;
        }
    }

    /**
     * Side-by-side header icon pairing a column lock badge with an active sort indicator.
     *
     * @param left  leading icon
     * @param gap   horizontal pixel gap
     * @param right trailing icon
     */
    public record DualHeaderIcon(Icon left, int gap, Icon right) implements Icon {
        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
            int totalH = getIconHeight();
            int leftY = y + Math.max(0, (totalH - left.getIconHeight()) / 2);
            int rightY = y + Math.max(0, (totalH - right.getIconHeight()) / 2);
            left.paintIcon(c, g, x, leftY);
            right.paintIcon(c, g, x + left.getIconWidth() + gap, rightY);
        }

        @Override
        public int getIconWidth() {
            return left.getIconWidth() + gap + right.getIconWidth();
        }

        @Override
        public int getIconHeight() {
            return Math.max(left.getIconHeight(), right.getIconHeight());
        }
    }

    private record EmptyReserveIcon(int width, int height) implements Icon {
        @Override
        public void paintIcon(Component c, Graphics g, int x, int y) {
        }

        @Override
        public int getIconWidth() {
            return width;
        }

        @Override
        public int getIconHeight() {
            return height;
        }
    }
}
