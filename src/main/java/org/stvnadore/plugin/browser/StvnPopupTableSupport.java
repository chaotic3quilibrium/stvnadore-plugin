package org.stvnadore.plugin.browser;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.CustomShortcutSet;
import com.intellij.openapi.actionSystem.KeyboardShortcut;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.keymap.KeymapUtil;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ProjectFileIndex;
import com.intellij.openapi.ui.popup.JBPopup;
import com.intellij.openapi.util.io.FileUtil;
import com.intellij.openapi.vfs.VfsUtilCore;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.wm.IdeFocusManager;
import com.intellij.psi.PsiFile;
import com.intellij.ui.ScreenUtil;
import com.intellij.ui.SearchTextField;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.table.JBTable;
import com.intellij.util.ui.JBFont;
import com.intellij.util.ui.JBUI;
import org.jetbrains.annotations.NotNull;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.stvnadore.core.StvnVocabulary;

import javax.swing.AbstractAction;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JScrollBar;
import javax.swing.JViewport;
import javax.swing.KeyStroke;
import javax.swing.SwingUtilities;
import javax.swing.border.Border;
import javax.swing.table.JTableHeader;
import javax.swing.text.BadLocationException;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Dimension;
import java.awt.Insets;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.Window;
import java.awt.event.ActionEvent;
import java.awt.event.InputEvent;
import java.awt.event.KeyAdapter;
import java.awt.event.KeyEvent;
import java.util.List;

/**
 * Shared popup header typography, keyboard shortcut registration, type-anywhere {@link SearchTextField}
 * routing, and Two-Layer {@link StvnColumnWaterFillSolver} window-fitting utilities shared by
 * {@link StvnNamespaceBrowserPopup} and {@code StvnUsePackageLocatorPopup}.
 *
 * @since 2.0.0
 */
@NullMarked
public final class StvnPopupTableSupport {

    /** Primary popup shortcut for progressive column right-sizing and window fitting ({@code Alt+R}). */
    public static final KeyStroke ALT_R_KEYSTROKE =
        KeyStroke.getKeyStroke(KeyEvent.VK_R, InputEvent.ALT_DOWN_MASK);

    /** Secondary popup shortcut alias for progressive column right-sizing and window fitting ({@code Ctrl+Alt+R}). */
    public static final KeyStroke CTRL_ALT_R_KEYSTROKE =
        KeyStroke.getKeyStroke(KeyEvent.VK_R, InputEvent.CTRL_DOWN_MASK | InputEvent.ALT_DOWN_MASK);

    /** Direct 1-step water-filling window-fit shortcut ({@code Alt+Shift+R}). */
    public static final KeyStroke ALT_SHIFT_R_KEYSTROKE =
        KeyStroke.getKeyStroke(KeyEvent.VK_R, InputEvent.ALT_DOWN_MASK | InputEvent.SHIFT_DOWN_MASK);

    /** External workspace modules toggle shortcut ({@code Alt+W}). */
    public static final KeyStroke ALT_W_KEYSTROKE =
        KeyStroke.getKeyStroke(KeyEvent.VK_W, InputEvent.ALT_DOWN_MASK);

    /** Direct {@code :type} references toggle shortcut ({@code Alt+D}). */
    public static final KeyStroke ALT_D_KEYSTROKE =
        KeyStroke.getKeyStroke(KeyEvent.VK_D, InputEvent.ALT_DOWN_MASK);

    /** Minimum popup window width in unscaled pixels. */
    public static final int MIN_POPUP_WIDTH_PX = 620;

    /** Minimum popup window height in unscaled pixels. */
    public static final int MIN_POPUP_HEIGHT_PX = 260;

    /** Usable screen-edge margin in unscaled pixels. */
    public static final int SCREEN_FIT_MARGIN_PX = 24;

    /** Default scrollbar reserve thickness in unscaled pixels. */
    public static final int DEFAULT_SCROLLBAR_RESERVE_PX = 16;

    /** HiDPI viewport rounding cushion in unscaled pixels. */
    public static final int HIDPI_VIEWPORT_SAFETY_CUSHION_PX = 6;

    /** Closed-loop viewport shortfall cushion in unscaled pixels. */
    public static final int CLOSED_LOOP_SHORTFALL_CUSHION_PX = 2;

    private StvnPopupTableSupport() {
    }

    /**
     * Creates a bold header prefix label with HTML rendering disabled and zero border insets.
     *
     * @param text prefix text (for example {@code "File:"} or {@code "Target:"})
     * @return configured {@link JBLabel}
     */
    public static JBLabel createBoldPrefixLabel(String text) {
        var label = new JBLabel();
        label.putClientProperty("html.disable", Boolean.TRUE);
        label.setFont(JBFont.label().asBold());
        label.setBorder(JBUI.Borders.empty());
        label.setAlignmentY(Component.CENTER_ALIGNMENT);
        label.setText(text);
        return label;
    }

    /**
     * Creates a regular-weight header value label with HTML rendering disabled and zero border insets.
     *
     * @param text value text
     * @return configured {@link JBLabel}
     */
    public static JBLabel createPlainHeaderValueLabel(String text) {
        var label = new JBLabel();
        label.putClientProperty("html.disable", Boolean.TRUE);
        label.setFont(JBFont.label().asPlain());
        label.setBorder(JBUI.Borders.empty());
        label.setAlignmentY(Component.CENTER_ALIGNMENT);
        label.setText(text);
        return label;
    }

    /**
     * Formats a {@link KeyStroke} using platform keymap conventions, falling back to {@code fallbackText}
     * when headless environments return an empty keystroke string.
     *
     * @param keyStroke    target keystroke
     * @param fallbackText non-empty fallback text (for example {@code "Alt+W"})
     * @return formatted shortcut string
     */
    public static String formatKeyStrokeText(KeyStroke keyStroke, String fallbackText) {
        String text = KeymapUtil.getKeystrokeText(keyStroke);
        return text.isEmpty() ? fallbackText : text;
    }

    /**
     * Resolves a project-relative POSIX path tooltip for {@code file}.
     *
     * @param project active IntelliJ project
     * @param file    source PSI file
     * @return project-relative or content-root-relative POSIX path string
     */
    public static String resolveFileTooltipPath(Project project, PsiFile file) {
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

    /**
     * Creates a live {@link StvnNamespaceBrowserPopup.PopupWindowBridge} backed by {@code popup} and {@code panel}.
     *
     * @param popup live {@link JBPopup} instance
     * @param panel root popup content panel
     * @return live window geometry bridge
     */
    public static StvnNamespaceBrowserPopup.PopupWindowBridge createJbPopupWindowBridge(JBPopup popup, JPanel panel) {
        return new StvnNamespaceBrowserPopup.PopupWindowBridge() {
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
        };
    }

    /**
     * Registers a popup-scoped {@link DumbAwareAction} and ancestor {@code InputMap} binding for one or
     * more {@link KeyStroke}s (for example binding both {@code Alt+R} and {@code Ctrl+Alt+R}).
     *
     * @param rootPanel        root popup panel
     * @param parentDisposable disposable governing shortcut lifetime
     * @param actionKey        unique Swing {@code ActionMap} key
     * @param handler          callback invoked on EDT
     * @param keyStrokes       one or more keystrokes to bind
     * @return registered {@link AnAction}
     */
    public static AnAction registerPopupKeyShortcuts(
        JPanel rootPanel,
        Disposable parentDisposable,
        String actionKey,
        Runnable handler,
        KeyStroke... keyStrokes
    ) {
        KeyboardShortcut[] shortcuts = new KeyboardShortcut[keyStrokes.length];
        for (int i = 0; i < keyStrokes.length; i++) {
            shortcuts[i] = new KeyboardShortcut(keyStrokes[i], null);
        }
        var action = new DumbAwareAction() {
            @Override
            public void update(@NotNull AnActionEvent e) {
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
        action.registerCustomShortcutSet(new CustomShortcutSet(shortcuts), rootPanel, parentDisposable);

        var inputMap = rootPanel.getInputMap(JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT);
        for (KeyStroke ks : keyStrokes) {
            inputMap.put(ks, actionKey);
        }
        rootPanel.getActionMap().put(actionKey, new AbstractAction() {
            @Override
            public void actionPerformed(ActionEvent e) {
                handler.run();
            }
        });
        return action;
    }

    /**
     * Registers {@code Alt+F}, {@code Ctrl+F}, and {@code Meta+F} shortcuts that focus and select all text
     * inside {@code filterField}.
     *
     * @param rootPanel        root popup panel
     * @param parentDisposable disposable governing shortcut lifetime
     * @param actionKey        unique Swing {@code ActionMap} key
     * @param filterField      target {@link SearchTextField}
     * @return registered {@link AnAction}
     */
    public static AnAction registerFilterFocusShortcuts(
        JPanel rootPanel,
        Disposable parentDisposable,
        String actionKey,
        SearchTextField filterField
    ) {
        KeyStroke altF = KeyStroke.getKeyStroke(KeyEvent.VK_F, InputEvent.ALT_DOWN_MASK);
        KeyStroke ctrlF = KeyStroke.getKeyStroke(KeyEvent.VK_F, InputEvent.CTRL_DOWN_MASK);
        KeyStroke metaF = KeyStroke.getKeyStroke(KeyEvent.VK_F, InputEvent.META_DOWN_MASK);
        return registerPopupKeyShortcuts(
            rootPanel,
            parentDisposable,
            actionKey,
            () -> focusAndSelectFilterField(filterField),
            altF,
            ctrlF,
            metaF
        );
    }

    /**
     * Focuses {@code filterField} and selects its full query text when enabled.
     *
     * @param filterField target {@link SearchTextField}
     */
    public static void focusAndSelectFilterField(SearchTextField filterField) {
        if (!filterField.isEnabled()) {
            return;
        }
        var editor = filterField.getTextEditor();
        IdeFocusManager.getGlobalInstance().requestFocus(editor, true);
        editor.requestFocusInWindow();
        editor.selectAll();
    }

    /**
     * Returns {@code true} if {@code ch} is a valid STVN identifier/path character eligible for
     * type-anywhere routing into {@link SearchTextField}.
     *
     * @param ch typed character
     * @return {@code true} when eligible for type-anywhere filter routing
     */
    public static boolean isStvnTypeAnywhereFilterChar(char ch) {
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

    /**
     * Returns {@code true} when {@code e} carries zero command/mnemonic modifiers ({@code Ctrl}, {@code Alt},
     * {@code Meta}, or {@code AltGraph}).
     *
     * @param e key event to inspect
     * @return {@code true} if unmodified
     */
    public static boolean hasNoCommandModifiers(KeyEvent e) {
        int forbidden = InputEvent.CTRL_DOWN_MASK
            | InputEvent.ALT_DOWN_MASK
            | InputEvent.META_DOWN_MASK
            | InputEvent.ALT_GRAPH_DOWN_MASK;
        return (e.getModifiersEx() & forbidden) == 0;
    }

    /**
     * Installs type-anywhere character routing, {@code BackSpace} delegation, {@code Up}/{@code Down}/
     * {@code PageUp}/{@code PageDown}/{@code Enter}/{@code F4} table navigation, and {@code Alt}/{@code Ctrl+Alt}
     * mnemonic leak guards across {@code filterField}, {@code table}, and {@code nonEditorComponents}.
     *
     * @param table               target {@link JBTable}
     * @param filterField         live {@link SearchTextField}
     * @param nonEditorComponents popup components that route unmodified typing into {@code filterField}
     * @param onEnter             callback invoked on {@code Enter}
     * @param onF4                optional callback invoked on {@code F4}, or {@code null}
     */
    public static void installTypeAnywhereAndNavigationListeners(
        JBTable table,
        SearchTextField filterField,
        List<? extends Component> nonEditorComponents,
        Runnable onEnter,
        @Nullable Runnable onF4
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
                    onEnter.run();
                    e.consume();
                } else if (e.getKeyCode() == KeyEvent.VK_F4 && hasNoCommandModifiers(e) && onF4 != null) {
                    onF4.run();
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
        for (Component comp : nonEditorComponents) {
            if (comp != table && comp != editor) {
                comp.addKeyListener(nonEditorListener);
            }
        }

        editor.addKeyListener(new KeyAdapter() {
            @Override
            public void keyTyped(KeyEvent e) {
                if ((e.getModifiersEx() & InputEvent.ALT_DOWN_MASK) != 0) {
                    char ch = e.getKeyChar();
                    if (isGuardedAltMnemonicChar(ch)) {
                        e.consume();
                    }
                }
            }

            @Override
            public void keyPressed(KeyEvent e) {
                if (!e.isConsumed()
                        && (e.getModifiersEx() & InputEvent.ALT_DOWN_MASK) != 0
                        && isGuardedAltActionKeyCode(e.getKeyCode())) {
                    return;
                }
                if (e.isConsumed() || !hasNoCommandModifiers(e)) {
                    return;
                }
                int code = e.getKeyCode();
                if (code == KeyEvent.VK_ENTER) {
                    onEnter.run();
                    e.consume();
                    return;
                }
                if (code == KeyEvent.VK_F4 && onF4 != null) {
                    onF4.run();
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

    private static boolean isGuardedAltMnemonicChar(char ch) {
        return ch < 0x20
            || ch == 'r' || ch == 'R' || ch == '\u00AE' || ch == '\u2030'
            || ch == 'p' || ch == 'P' || ch == '\u03C0' || ch == '\u220F'
            || ch == 'd' || ch == 'D' || ch == '\u2202' || ch == '\u00CE'
            || ch == 'w' || ch == 'W' || ch == '\u2211' || ch == '\u201E'
            || ch == 'f' || ch == 'F' || ch == '\u0192'
            || ch == '1' || ch == '2' || ch == '3';
    }

    private static boolean isGuardedAltActionKeyCode(int keyCode) {
        return keyCode == KeyEvent.VK_R
            || keyCode == KeyEvent.VK_P
            || keyCode == KeyEvent.VK_D
            || keyCode == KeyEvent.VK_W
            || keyCode == KeyEvent.VK_F
            || keyCode == KeyEvent.VK_1
            || keyCode == KeyEvent.VK_2
            || keyCode == KeyEvent.VK_3;
    }

    /**
     * Selects {@code visualRow} in {@code table} and scrolls it into view.
     *
     * @param table     target {@link JBTable}
     * @param visualRow visual row index
     */
    public static void selectAndScrollTableRow(JBTable table, int visualRow) {
        if (visualRow < 0 || visualRow >= table.getRowCount()) {
            return;
        }
        table.setRowSelectionInterval(visualRow, visualRow);
        table.scrollRectToVisible(table.getCellRect(visualRow, 0, true));
    }

    /**
     * Computes the page-up / page-down row step for {@code table}.
     *
     * @param table target {@link JBTable}
     * @return positive row step count
     */
    public static int computeTablePageStep(JBTable table) {
        int rowHeight = Math.max(1, table.getRowHeight());
        int visibleHeight = table.getVisibleRect().height;
        if (visibleHeight <= 0 && table.getParent() != null) {
            visibleHeight = table.getParent().getHeight();
        }
        int visibleRows = visibleHeight > 0 ? (visibleHeight / rowHeight) : 10;
        return Math.max(1, visibleRows - 1);
    }

    /**
     * Executes Two-Layer water-filling column sizing and closed-loop popup window fitting within
     * {@code bridge}'s usable monitor bounds, anchoring the popup's top-left origin unless screen-edge
     * clamping shifts it inward.
     *
     * @param bridge        popup window geometry bridge
     * @param panel         root popup panel
     * @param northPanel    top header container
     * @param southPanel    optional bottom action bar container, or {@code null}
     * @param scrollPane    table scroll pane
     * @param table         target {@link JBTable}
     * @param columnManager column manager governing width locks and water-fill budgets
     */
    public static void fitPopupWindowToRowsAndColumns(
        StvnNamespaceBrowserPopup.@Nullable PopupWindowBridge bridge,
        JPanel panel,
        JPanel northPanel,
        @Nullable JComponent southPanel,
        JBScrollPane scrollPane,
        JBTable table,
        StvnNamespaceColumnManager columnManager
    ) {
        fitPopupWindowToRowsAndColumns(
            bridge,
            panel,
            northPanel,
            southPanel,
            scrollPane,
            table,
            columnManager,
            false
        );
    }

    /**
     * Executes Two-Layer water-filling column sizing and closed-loop popup window fitting within
     * {@code bridge}'s usable monitor bounds, optionally preserving the popup's screen center point
     * on initial open.
     *
     * @param bridge         popup window geometry bridge
     * @param panel          root popup panel
     * @param northPanel     top header container
     * @param southPanel     optional bottom action bar container, or {@code null}
     * @param scrollPane     table scroll pane
     * @param table          target {@link JBTable}
     * @param columnManager  column manager governing width locks and water-fill budgets
     * @param preserveCenter {@code true} to expand symmetrically around the current popup screen center;
     *                       {@code false} to keep the current top-left origin unless clamped by screen edges
     */
    public static void fitPopupWindowToRowsAndColumns(
        StvnNamespaceBrowserPopup.@Nullable PopupWindowBridge bridge,
        JPanel panel,
        JPanel northPanel,
        @Nullable JComponent southPanel,
        JBScrollPane scrollPane,
        JBTable table,
        StvnNamespaceColumnManager columnManager,
        boolean preserveCenter
    ) {
        if (bridge == null) {
            return;
        }
        Rectangle currentBounds = bridge.getCurrentBounds();
        if (currentBounds == null) {
            return;
        }
        int centerX = currentBounds.x + Math.max(0, currentBounds.width / 2);
        int centerY = currentBounds.y + Math.max(0, currentBounds.height / 2);
        Point anchor = new Point(centerX, centerY);
        Rectangle usableScreenRect = bridge.getUsableScreenBounds(anchor);
        if (columnManager.hasAnyUnlockedColumn()) {
            int maxColsBudget = computeMaxColumnsViewportBudget(
                panel,
                northPanel,
                southPanel,
                scrollPane,
                table,
                currentBounds,
                usableScreenRect
            );
            columnManager.fitUnlockedColumnsToBudget(maxColsBudget);
        }
        Rectangle fittedBounds = computeFittedPopupBounds(
            panel,
            northPanel,
            southPanel,
            scrollPane,
            table,
            columnManager,
            currentBounds,
            usableScreenRect,
            preserveCenter
        );

        Dimension panelSizeBefore = panel.getSize();
        JViewport viewport = scrollPane.getViewport();
        Dimension extentBefore = viewport != null ? viewport.getExtentSize() : new Dimension();

        bridge.applyBounds(fittedBounds);
        validatePopupHierarchy(panel, scrollPane);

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
                int requiredRowsHeight = computeRequiredRowsHeight(table);
                int scrollChromeW = computeScrollChromeWidth(scrollPane);
                int vBarReserve = computeVerticalScrollBarReserve(scrollPane);

                boolean verticalScrollActive = requiredRowsHeight > extentAfter.height;
                boolean usesOverlayVerticalScrollBar = scrollPane.getWidth() > 0
                    && extentAfter.width >= scrollPane.getWidth() - scrollChromeW - 2;
                int requiredEffectiveViewportWidth = (verticalScrollActive && usesOverlayVerticalScrollBar)
                    ? requiredColsWidth + vBarReserve
                    : requiredColsWidth;

                int colsShortfallW = requiredEffectiveViewportWidth - extentAfter.width;
                int requiredNorthContentW = computeNorthContentPreferredWidth(northPanel);
                int northShortfallW = northPanel.getWidth() > 0
                    ? Math.max(0, requiredNorthContentW - northPanel.getWidth())
                    : 0;
                int shortfallW = Math.max(colsShortfallW, northShortfallW);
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
                    int desiredX = preserveCenter
                        ? centerX - correctedWidth / 2
                        : fittedBounds.x;
                    int desiredY = preserveCenter
                        ? centerY - correctedHeight / 2
                        : fittedBounds.y;
                    Rectangle correctedBounds = clampPopupOrigin(
                        desiredX,
                        desiredY,
                        correctedWidth,
                        correctedHeight,
                        availX,
                        availY,
                        availW,
                        availH
                    );
                    if (!correctedBounds.equals(fittedBounds)) {
                        bridge.applyBounds(correctedBounds);
                        validatePopupHierarchy(panel, scrollPane);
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
                    validatePopupHierarchy(panel, scrollPane);
                }
            }
        }

        panel.revalidate();
        panel.repaint();
        table.revalidate();
        table.repaint();
    }

    /**
     * Computes screen-clamped popup bounds fitting the header, optional south bar, column headers, and rows.
     *
     * @param panel              root popup panel
     * @param northPanel         top header panel
     * @param southPanel         optional bottom bar panel, or {@code null}
     * @param scrollPane         table scroll pane
     * @param table              target {@link JBTable}
     * @param columnManager      column manager
     * @param currentPopupBounds current popup screen bounds
     * @param usableScreenRect   usable monitor bounds
     * @return clamped target popup rectangle
     */
    public static Rectangle computeFittedPopupBounds(
        JPanel panel,
        JPanel northPanel,
        @Nullable JComponent southPanel,
        JBScrollPane scrollPane,
        JBTable table,
        StvnNamespaceColumnManager columnManager,
        Rectangle currentPopupBounds,
        Rectangle usableScreenRect
    ) {
        return computeFittedPopupBounds(
            panel,
            northPanel,
            southPanel,
            scrollPane,
            table,
            columnManager,
            currentPopupBounds,
            usableScreenRect,
            false
        );
    }

    /**
     * Computes screen-clamped popup bounds fitting the header, optional south bar, column headers, and rows,
     * optionally preserving the popup's current screen center point.
     *
     * @param panel              root popup panel
     * @param northPanel         top header panel
     * @param southPanel         optional bottom bar panel, or {@code null}
     * @param scrollPane         table scroll pane
     * @param table              target {@link JBTable}
     * @param columnManager      column manager
     * @param currentPopupBounds current popup screen bounds
     * @param usableScreenRect   usable monitor bounds
     * @param preserveCenter     {@code true} to center around {@code currentPopupBounds} center;
     *                           {@code false} to anchor at {@code currentPopupBounds.(x, y)}
     * @return clamped target popup rectangle
     */
    public static Rectangle computeFittedPopupBounds(
        JPanel panel,
        JPanel northPanel,
        @Nullable JComponent southPanel,
        JBScrollPane scrollPane,
        JBTable table,
        StvnNamespaceColumnManager columnManager,
        Rectangle currentPopupBounds,
        Rectangle usableScreenRect,
        boolean preserveCenter
    ) {
        int margin = JBUI.scale(SCREEN_FIT_MARGIN_PX);
        int availX = usableScreenRect.x + margin;
        int availY = usableScreenRect.y + margin;
        int availW = Math.max(JBUI.scale(MIN_POPUP_WIDTH_PX), usableScreenRect.width - 2 * margin);
        int availH = Math.max(JBUI.scale(MIN_POPUP_HEIGHT_PX), usableScreenRect.height - 2 * margin);

        int outerWidthOverhead = computeOuterWidthOverhead(panel, scrollPane, currentPopupBounds);
        int outerAndHeaderHeightOverhead =
            computeOuterAndHeaderHeightOverhead(panel, northPanel, southPanel, scrollPane, currentPopupBounds);
        int scrollChromeW = computeScrollChromeWidth(scrollPane);
        int scrollChromeH = computeScrollChromeHeight(scrollPane);

        int colHeaderHeight = computeColumnHeaderHeight(scrollPane, table);
        int rowsHeight = computeRequiredRowsHeight(table);
        int columnsWidth = columnManager.computeTotalColumnsWidth();
        int safetyCushion = JBUI.scale(HIDPI_VIEWPORT_SAFETY_CUSHION_PX);

        int vBarReserve = computeVerticalScrollBarReserve(scrollPane);
        int hBarReserve = computeHorizontalScrollBarReserve(scrollPane);

        int baseIdealWidth = outerWidthOverhead + scrollChromeW + columnsWidth + safetyCushion;
        int baseIdealHeight =
            outerAndHeaderHeightOverhead + scrollChromeH + colHeaderHeight + rowsHeight + safetyCushion;

        boolean needsVerticalScroll = baseIdealHeight > availH;
        int idealWidthWithVScroll = baseIdealWidth + (needsVerticalScroll ? vBarReserve : 0);
        boolean needsHorizontalScroll = idealWidthWithVScroll > availW;
        int idealHeightWithHScroll = baseIdealHeight + (needsHorizontalScroll ? hBarReserve : 0);
        if (!needsVerticalScroll && idealHeightWithHScroll > availH) {
            idealWidthWithVScroll = baseIdealWidth + vBarReserve;
        }

        Insets panelInsets = panel.getInsets();
        int panelHorizontalInsets = panelInsets != null ? panelInsets.left + panelInsets.right : 0;
        int headerOuterW = Math.max(outerWidthOverhead, panelHorizontalInsets);
        int northPrefWidth = computeNorthContentPreferredWidth(northPanel) + headerOuterW;
        int southPrefWidth = southPanel != null ? southPanel.getPreferredSize().width + headerOuterW : 0;
        int minFloorWidth = Math.min(
            availW,
            Math.max(JBUI.scale(MIN_POPUP_WIDTH_PX), Math.max(northPrefWidth, southPrefWidth))
        );
        int minFloorHeight = Math.min(availH, JBUI.scale(MIN_POPUP_HEIGHT_PX));

        int targetWidth = Math.max(minFloorWidth, Math.min(availW, idealWidthWithVScroll));
        int targetHeight = Math.max(minFloorHeight, Math.min(availH, idealHeightWithHScroll));

        int desiredX = preserveCenter
            ? currentPopupBounds.x + (currentPopupBounds.width - targetWidth) / 2
            : currentPopupBounds.x;
        int desiredY = preserveCenter
            ? currentPopupBounds.y + (currentPopupBounds.height - targetHeight) / 2
            : currentPopupBounds.y;

        return clampPopupOrigin(
            desiredX,
            desiredY,
            targetWidth,
            targetHeight,
            availX,
            availY,
            availW,
            availH
        );
    }

    private static int computeNorthContentPreferredWidth(JPanel northPanel) {
        northPanel.invalidate();
        int maxRowPrefW = northPanel.getPreferredSize().width;
        for (Component child : northPanel.getComponents()) {
            child.invalidate();
            int rowPrefW = child.getPreferredSize().width;
            if (child instanceof JPanel rowPanel && rowPanel.getLayout() instanceof BorderLayout bl) {
                Component west = bl.getLayoutComponent(BorderLayout.WEST);
                Component center = bl.getLayoutComponent(BorderLayout.CENTER);
                Component east = bl.getLayoutComponent(BorderLayout.EAST);
                int hgap = Math.max(0, bl.getHgap());
                int explicitRowW = 0;
                int presentCount = 0;
                if (west != null) {
                    west.invalidate();
                    explicitRowW += west.getPreferredSize().width;
                    presentCount++;
                }
                if (center != null) {
                    center.invalidate();
                    explicitRowW += center.getPreferredSize().width;
                    presentCount++;
                }
                if (east != null) {
                    east.invalidate();
                    explicitRowW += east.getPreferredSize().width;
                    presentCount++;
                }
                if (presentCount > 1) {
                    explicitRowW += (presentCount - 1) * hgap;
                }
                rowPrefW = Math.max(rowPrefW, explicitRowW);
            }
            maxRowPrefW = Math.max(maxRowPrefW, rowPrefW);
        }
        return maxRowPrefW;
    }

    /**
     * Computes the maximum total pixel budget available across visible columns within {@code usableScreenRect}.
     *
     * @param panel              root popup panel
     * @param northPanel         top header panel
     * @param southPanel         optional bottom bar panel, or {@code null}
     * @param scrollPane         table scroll pane
     * @param table              target {@link JBTable}
     * @param currentPopupBounds current popup screen bounds
     * @param usableScreenRect   usable monitor bounds
     * @return maximum horizontal column budget in pixels
     */
    public static int computeMaxColumnsViewportBudget(
        JPanel panel,
        JPanel northPanel,
        @Nullable JComponent southPanel,
        JBScrollPane scrollPane,
        JBTable table,
        Rectangle currentPopupBounds,
        Rectangle usableScreenRect
    ) {
        int margin = JBUI.scale(SCREEN_FIT_MARGIN_PX);
        int availW = Math.max(JBUI.scale(MIN_POPUP_WIDTH_PX), usableScreenRect.width - 2 * margin);
        int availH = Math.max(JBUI.scale(MIN_POPUP_HEIGHT_PX), usableScreenRect.height - 2 * margin);
        int outerWidthOverhead = computeOuterWidthOverhead(panel, scrollPane, currentPopupBounds);
        int outerAndHeaderHeightOverhead =
            computeOuterAndHeaderHeightOverhead(panel, northPanel, southPanel, scrollPane, currentPopupBounds);
        int scrollChromeW = computeScrollChromeWidth(scrollPane);
        int scrollChromeH = computeScrollChromeHeight(scrollPane);
        int colHeaderHeight = computeColumnHeaderHeight(scrollPane, table);
        int rowsHeight = computeRequiredRowsHeight(table);
        int safetyCushion = JBUI.scale(HIDPI_VIEWPORT_SAFETY_CUSHION_PX);
        int vBarReserve = computeVerticalScrollBarReserve(scrollPane);
        int baseIdealHeight =
            outerAndHeaderHeightOverhead + scrollChromeH + colHeaderHeight + rowsHeight + safetyCushion;
        boolean needsVerticalScroll = baseIdealHeight > availH;
        return availW - outerWidthOverhead - scrollChromeW - safetyCushion
            - (needsVerticalScroll ? vBarReserve : 0);
    }

    /**
     * Computes the total pixel height required to display all rows currently in {@code table}.
     *
     * @param table target {@link JBTable}
     * @return required rows height in pixels
     */
    public static int computeRequiredRowsHeight(JBTable table) {
        int rowCount = table.getRowCount();
        if (rowCount <= 0) {
            return 0;
        }
        int rowHeight = Math.max(1, table.getRowHeight());
        Rectangle lastRowRect = table.getCellRect(rowCount - 1, 0, true);
        int lastRowBottom = lastRowRect.y + lastRowRect.height;
        return Math.max(table.getPreferredSize().height, Math.max(rowCount * rowHeight, lastRowBottom));
    }

    private static int computeColumnHeaderHeight(JBScrollPane scrollPane, JBTable table) {
        JViewport colHeaderViewport = scrollPane.getColumnHeader();
        JTableHeader tableHeader = table.getTableHeader();
        return Math.max(
            colHeaderViewport != null ? colHeaderViewport.getHeight() : 0,
            tableHeader != null ? Math.max(tableHeader.getHeight(), tableHeader.getPreferredSize().height) : 0
        );
    }

    private static int computeOuterWidthOverhead(
        JPanel panel,
        JBScrollPane scrollPane,
        Rectangle currentPopupBounds
    ) {
        Insets panelInsets = panel.getInsets();
        int fallbackChromeW = panelInsets != null ? panelInsets.left + panelInsets.right : 0;
        if (scrollPane.getWidth() > 0
                && (scrollPane.isShowing()
                    || currentPopupBounds.width >= Math.max(panel.getWidth(), scrollPane.getWidth()))) {
            return Math.max(fallbackChromeW, currentPopupBounds.width - scrollPane.getWidth());
        }
        return fallbackChromeW;
    }

    private static int computeOuterAndHeaderHeightOverhead(
        JPanel panel,
        JPanel northPanel,
        @Nullable JComponent southPanel,
        JBScrollPane scrollPane,
        Rectangle currentPopupBounds
    ) {
        Insets panelInsets = panel.getInsets();
        int panelChromeH = panelInsets != null ? panelInsets.top + panelInsets.bottom : 0;
        int borderGapY = panel.getLayout() instanceof BorderLayout bl ? bl.getVgap() : JBUI.scale(6);
        int northHeight = Math.max(northPanel.getHeight(), northPanel.getPreferredSize().height);
        int southHeight = southPanel != null
            ? Math.max(southPanel.getHeight(), southPanel.getPreferredSize().height) + borderGapY
            : 0;
        int fallbackChromeH = northHeight + borderGapY + southHeight + panelChromeH;
        if (scrollPane.getHeight() > 0
                && (scrollPane.isShowing()
                    || currentPopupBounds.height >= Math.max(panel.getHeight(), scrollPane.getHeight()))) {
            return Math.max(fallbackChromeH, currentPopupBounds.height - scrollPane.getHeight());
        }
        return fallbackChromeH;
    }

    private static int computeScrollChromeWidth(JBScrollPane scrollPane) {
        Insets scrollInsets = scrollPane.getInsets();
        Border vpBorder = scrollPane.getViewportBorder();
        Insets vpInsets = vpBorder != null ? vpBorder.getBorderInsets(scrollPane) : null;
        return (scrollInsets != null ? scrollInsets.left + scrollInsets.right : 0)
            + (vpInsets != null ? vpInsets.left + vpInsets.right : 0);
    }

    private static int computeScrollChromeHeight(JBScrollPane scrollPane) {
        Insets scrollInsets = scrollPane.getInsets();
        Border vpBorder = scrollPane.getViewportBorder();
        Insets vpInsets = vpBorder != null ? vpBorder.getBorderInsets(scrollPane) : null;
        return (scrollInsets != null ? scrollInsets.top + scrollInsets.bottom : 0)
            + (vpInsets != null ? vpInsets.top + vpInsets.bottom : 0);
    }

    private static int computeVerticalScrollBarReserve(JBScrollPane scrollPane) {
        JScrollBar vBar = scrollPane.getVerticalScrollBar();
        return Math.max(
            JBUI.scale(DEFAULT_SCROLLBAR_RESERVE_PX),
            vBar != null ? Math.max(vBar.getWidth(), vBar.getPreferredSize().width) : 0
        );
    }

    private static int computeHorizontalScrollBarReserve(JBScrollPane scrollPane) {
        JScrollBar hBar = scrollPane.getHorizontalScrollBar();
        return Math.max(
            JBUI.scale(DEFAULT_SCROLLBAR_RESERVE_PX),
            hBar != null ? Math.max(hBar.getHeight(), hBar.getPreferredSize().height) : 0
        );
    }

    private static void validatePopupHierarchy(JPanel panel, JBScrollPane scrollPane) {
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
}
