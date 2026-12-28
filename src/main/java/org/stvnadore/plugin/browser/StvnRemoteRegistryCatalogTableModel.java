package org.stvnadore.plugin.browser;

import com.intellij.util.ui.ColumnInfo;
import com.intellij.util.ui.ListTableModel;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.stvnadore.plugin.StvnBundle;
import org.stvnadore.plugin.browser.StvnRemoteRegistryBrowserFilter.CatalogRowView;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Standardized 5-column sortable table model ({@code Domain | Schema Name | Document CAS Hash | Supersedes | Created At})
 * backing {@link StvnRemoteRegistryBrowserPopup} ({@code US-PUB-14} AC 2).
 *
 * @since 2.1.0
 */
@NullMarked
public final class StvnRemoteRegistryCatalogTableModel extends ListTableModel<CatalogRowView> {

    /** Column 0 index ({@code Domain}). */
    public static final int COL_DOMAIN = 0;

    /** Column 1 index ({@code Schema Name}). */
    public static final int COL_SCHEMA_NAME = 1;

    /** Column 2 index ({@code Document CAS Hash}). */
    public static final int COL_CAS_HASH = 2;

    /** Column 3 index ({@code Supersedes}). */
    public static final int COL_SUPERSEDES = 3;

    /** Column 4 index ({@code Created At}). */
    public static final int COL_CREATED_AT = 4;

    private static final ColumnInfo<CatalogRowView, String> DOMAIN_COLUMN =
        new ColumnInfo<>(StvnBundle.message("stvn.registry.browser.column.domain")) {
            @Override
            public String valueOf(CatalogRowView item) {
                return item.domain();
            }

            @Override
            public @Nullable Comparator<CatalogRowView> getComparator() {
                return Comparator.comparing(CatalogRowView::domain, String.CASE_INSENSITIVE_ORDER);
            }
        };

    private static final ColumnInfo<CatalogRowView, String> SCHEMA_NAME_COLUMN =
        new ColumnInfo<>(StvnBundle.message("stvn.registry.browser.column.schemaName")) {
            @Override
            public String valueOf(CatalogRowView item) {
                return item.schemaName();
            }

            @Override
            public @Nullable Comparator<CatalogRowView> getComparator() {
                return Comparator.comparing(CatalogRowView::schemaName, String.CASE_INSENSITIVE_ORDER);
            }
        };

    private static final ColumnInfo<CatalogRowView, String> CAS_HASH_COLUMN =
        new ColumnInfo<>(StvnBundle.message("stvn.registry.browser.column.casHash")) {
            @Override
            public String valueOf(CatalogRowView item) {
                return item.casHash();
            }

            @Override
            public @Nullable Comparator<CatalogRowView> getComparator() {
                return Comparator.comparing(CatalogRowView::casHash, String.CASE_INSENSITIVE_ORDER);
            }
        };

    private static final ColumnInfo<CatalogRowView, String> SUPERSEDES_COLUMN =
        new ColumnInfo<>(StvnBundle.message("stvn.registry.browser.column.supersedes")) {
            @Override
            public String valueOf(CatalogRowView item) {
                return item.supersedesDisplay();
            }

            @Override
            public @Nullable Comparator<CatalogRowView> getComparator() {
                return Comparator.comparing(CatalogRowView::supersedesDisplay, String.CASE_INSENSITIVE_ORDER);
            }
        };

    private static final ColumnInfo<CatalogRowView, String> CREATED_AT_COLUMN =
        new ColumnInfo<>(StvnBundle.message("stvn.registry.browser.column.createdAt")) {
            @Override
            public String valueOf(CatalogRowView item) {
                return item.createdAtUtcDisplay();
            }

            @Override
            public @Nullable Comparator<CatalogRowView> getComparator() {
                return Comparator.comparing(row -> row.entry().createdAt().toInstant());
            }
        };

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static final ColumnInfo<CatalogRowView, ?>[] COLUMNS = new ColumnInfo[]{
        DOMAIN_COLUMN,
        SCHEMA_NAME_COLUMN,
        CAS_HASH_COLUMN,
        SUPERSEDES_COLUMN,
        CREATED_AT_COLUMN
    };

    /**
     * Constructs a new 5-column remote registry catalog table model.
     *
     * @param initialRows initial catalog rows
     */
    public StvnRemoteRegistryCatalogTableModel(List<CatalogRowView> initialRows) {
        super(COLUMNS, new ArrayList<>(initialRows), 0);
    }

    /**
     * Replaces displayed rows in place via {@link #fireTableDataChanged()}, preserving user-adjusted
     * {@code TableColumn} pixel widths and per-column lock states across live filter keystrokes.
     *
     * @param rows updated visible catalog rows
     */
    public void updateView(List<CatalogRowView> rows) {
        List<CatalogRowView> backing = getItems();
        if (backing instanceof ArrayList<CatalogRowView> mutable) {
            mutable.clear();
            mutable.addAll(rows);
            fireTableDataChanged();
        } else {
            super.setItems(new ArrayList<>(rows));
        }
    }

    @Override
    public void setItems(List<CatalogRowView> items) {
        updateView(items);
    }
}
