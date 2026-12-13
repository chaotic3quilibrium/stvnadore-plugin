package org.stvnadore.plugin.settings;

import com.intellij.codeInsight.daemon.DaemonCodeAnalyzer;
import com.intellij.openapi.options.SearchableConfigurable;
import com.intellij.openapi.options.Configurable;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.ui.JBIntSpinner;
import com.intellij.util.ui.JBUI;
import org.jetbrains.annotations.Nls;
import org.jetbrains.annotations.NotNull;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.stvnadore.core.StvnVocabulary;
import org.stvnadore.core.printer.NestedContainerWrapPolicy;
import org.stvnadore.plugin.StvnBundle;
import org.stvnadore.plugin.hints.StvnTypeInlayHintsProvider;

import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTabbedPane;
import javax.swing.JTextArea;
import javax.swing.BorderFactory;
import javax.swing.Icon;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.Font;

/**
 * Project-level settings configurable page for STVN options and code formatting.
 */
@NullMarked
public final class StvnConfigurable implements SearchableConfigurable {

    private final Project project;
    private @Nullable JPanel mainPanel;
    private @Nullable JCheckBox useLongFormSumTypesCheckBox;
    private @Nullable JCheckBox showTypeHintsCheckBox;
    private @Nullable JCheckBox showFullFqniInlayHintsCheckBox;
    private @Nullable JCheckBox showHoverDocsCheckBox;
    private @Nullable JCheckBox enableRedundantTagInspectionCheckBox;
    private @Nullable JCheckBox enableFormDiscrepancyInspectionCheckBox;
    private @Nullable JCheckBox preferImpliedSumTypesCheckBox;
    private @Nullable JCheckBox confirmDestructiveCanonicalizationCheckBox;
    private @Nullable JCheckBox escapeNonAsciiInSimpleStringsCheckBox;
    private @Nullable JCheckBox autoRenameFenceTagOnConversionCheckBox;
    private @Nullable JCheckBox restoreCaretAfterFenceTagRenameCheckBox;
    private @Nullable JCheckBox confirmRemoveCommentsOnSingleLineCollapseCheckBox;
    private @Nullable JCheckBox confirmConvertFencedStringsOnSingleLineCollapseCheckBox;
    private @Nullable JComboBox<StvnSettings.BlockStringEnterStyle> blockStringEnterStyleComboBox;
    private @Nullable JComboBox<AliasExpansionMode> aliasExpansionModeComboBox;
    private @Nullable JComboBox<StvnSettings.TimeEpochHourFormat> timeEpochHourFormatComboBox;
    private @Nullable JCheckBox showEpochMagnitudeWarningsCheckBox;
    private @Nullable JComboBox<StvnSettings.ReformatDelegationMode> reformatDelegationModeComboBox;
    private @Nullable ComboBox<NestedContainerWrapPolicy> schemaNestedWrapPolicyComboBox;
    private @Nullable ComboBox<NestedContainerWrapPolicy> payloadNestedWrapPolicyComboBox;
    private @Nullable ComboBox<NamespaceEllipsisMode> browserEllipsisModeComboBox;
    private @Nullable JBIntSpinner browserSuffixLengthSpinner;
    private @Nullable JLabel browserSuffixLengthLabel;
    private @Nullable JCheckBox defaultDirectTypeReferencesOnlyCheckBox;
    private @Nullable JBIntSpinner bodyClosureTimeoutSpinner;
    private @Nullable JTextArea templateStvnArea;
    private @Nullable JTextArea templateStvnIArea;
    private @Nullable JTextArea templateStvnDArea;
    private @Nullable JTextArea templateStvnDiArea;

    /**
     * Constructs a new StvnConfigurable instance for the specified project.
     *
     * @param project the active IntelliJ project
     */
    public StvnConfigurable(Project project) {
        this.project = project;
    }

    @Override
    public @NotNull String getId() {
        return "org.stvnadore.plugin.settings.StvnConfigurable";
    }

    @Nls(capitalization = Nls.Capitalization.Title)
    @Override
    public String getDisplayName() {
        return "STVN";
    }

    @Override
    public @Nullable JComponent createComponent() {
        var panel = new JPanel();
        panel.setLayout(new javax.swing.BoxLayout(panel, javax.swing.BoxLayout.Y_AXIS));

        var cb1 = new JCheckBox("Use long-form variants for algebraic sum types (e.g., #Left instead of #L)");
        var cb2 = new JCheckBox("Show type inlay hints in editor");
        var cb2Fqni = new JCheckBox(StvnBundle.message("stvn.inlay.settings.show.full.fqni"));
        cb2Fqni.setToolTipText(StvnBundle.message("stvn.inlay.settings.show.full.fqni.tooltip"));
        var cb3 = new JCheckBox("Show type information on hover (Quick Doc)");
        var cb4 = new JCheckBox("Enable redundant tag warnings (e.g., explicit #Some when implied)");
        var cb5 = new JCheckBox("Enable tag form discrepancy warnings (e.g., #S vs #Some)");
        var cb6 = new JCheckBox("Prefer implied algebraic sum types");
        var cb7 = new JCheckBox("Prompt before in-place canonicalization removes authoring constructs");
        var cb8 = new JCheckBox(StvnBundle.message("stvn.settings.escape.non.ascii.simple.strings"));
        var cb9 = new JCheckBox(StvnBundle.message("stvn.settings.auto.rename.fence.tag.on.conversion"));
        var cb10 = new JCheckBox(StvnBundle.message("stvn.settings.restore.caret.after.fence.tag.rename"));
        var cb11 = new JCheckBox(StvnBundle.message("stvn.settings.confirm.remove.comments.on.collapse"));
        var cb12 = new JCheckBox(StvnBundle.message("stvn.settings.confirm.convert.fenced.strings.on.collapse"));

        cb1.setAlignmentX(JComponent.LEFT_ALIGNMENT);
        cb2.setAlignmentX(JComponent.LEFT_ALIGNMENT);
        cb2Fqni.setAlignmentX(JComponent.LEFT_ALIGNMENT);
        cb3.setAlignmentX(JComponent.LEFT_ALIGNMENT);
        cb4.setAlignmentX(JComponent.LEFT_ALIGNMENT);
        cb5.setAlignmentX(JComponent.LEFT_ALIGNMENT);
        cb6.setAlignmentX(JComponent.LEFT_ALIGNMENT);
        cb7.setAlignmentX(JComponent.LEFT_ALIGNMENT);
        cb8.setAlignmentX(JComponent.LEFT_ALIGNMENT);
        cb9.setAlignmentX(JComponent.LEFT_ALIGNMENT);
        cb10.setAlignmentX(JComponent.LEFT_ALIGNMENT);
        cb11.setAlignmentX(JComponent.LEFT_ALIGNMENT);
        cb12.setAlignmentX(JComponent.LEFT_ALIGNMENT);

        panel.add(cb1);
        panel.add(cb2);
        panel.add(cb2Fqni);
        panel.add(cb3);
        panel.add(cb4);
        panel.add(cb5);
        panel.add(cb6);
        panel.add(cb7);
        panel.add(cb8);
        panel.add(cb9);
        panel.add(cb10);
        panel.add(cb11);
        panel.add(cb12);
        escapeNonAsciiInSimpleStringsCheckBox = cb8;
        autoRenameFenceTagOnConversionCheckBox = cb9;
        restoreCaretAfterFenceTagRenameCheckBox = cb10;
        confirmRemoveCommentsOnSingleLineCollapseCheckBox = cb11;
        confirmConvertFencedStringsOnSingleLineCollapseCheckBox = cb12;

        panel.add(javax.swing.Box.createVerticalStrut(10));
        var aliasModeLabel = new JLabel("Nominal type alias expansion display mode:");
        aliasModeLabel.setAlignmentX(JComponent.LEFT_ALIGNMENT);
        panel.add(aliasModeLabel);

        var aliasModeCombo = new JComboBox<>(AliasExpansionMode.values());
        aliasModeCombo.setAlignmentX(JComponent.LEFT_ALIGNMENT);
        aliasModeCombo.setMaximumSize(new Dimension(Integer.MAX_VALUE, aliasModeCombo.getPreferredSize().height));
        panel.add(aliasModeCombo);

        panel.add(javax.swing.Box.createVerticalStrut(10));
        var styleLabel = new JLabel("Fenced string Enter-key auto-closing style:");
        styleLabel.setAlignmentX(JComponent.LEFT_ALIGNMENT);
        panel.add(styleLabel);

        var styleCombo = new JComboBox<>(StvnSettings.BlockStringEnterStyle.values());
        styleCombo.setRenderer(new javax.swing.DefaultListCellRenderer() {
            @Override
            public java.awt.Component getListCellRendererComponent(javax.swing.JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
                super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
                if (value == StvnSettings.BlockStringEnterStyle.EXPANDED_THREE_LINE) {
                    setText("Expanded (3 lines): Delimiter on line 3 (Default)");
                } else if (value == StvnSettings.BlockStringEnterStyle.TIGHT_TWO_LINE) {
                    setText("Tight (2 lines): Delimiter on line 2");
                }
                return this;
            }
        });
        styleCombo.setAlignmentX(JComponent.LEFT_ALIGNMENT);
        styleCombo.setMaximumSize(new Dimension(Integer.MAX_VALUE, styleCombo.getPreferredSize().height));
        panel.add(styleCombo);

        panel.add(javax.swing.Box.createVerticalStrut(10));
        var reformatModeLabel = new JLabel("Reformat Code (Ctrl+Alt+L) engine mode:");
        reformatModeLabel.setAlignmentX(JComponent.LEFT_ALIGNMENT);
        panel.add(reformatModeLabel);

        var reformatModeCombo = new JComboBox<>(StvnSettings.ReformatDelegationMode.values());
        reformatModeCombo.setRenderer(new javax.swing.DefaultListCellRenderer() {
            @Override
            public java.awt.Component getListCellRendererComponent(javax.swing.JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
                super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
                if (value == StvnSettings.ReformatDelegationMode.CORE_SOURCE_FORMATTER) {
                    setText("Core Source Formatter (Default: Non-Destructive CST + Comments)");
                } else if (value == StvnSettings.ReformatDelegationMode.PSI_STRUCTURE_PRESERVING) {
                    setText("PSI Structure-Preserving Formatter (Preserves comments & authoring sugar)");
                } else if (value == StvnSettings.ReformatDelegationMode.CORE_PRETTY_WHEN_LOSSLESS) {
                    setText("Core Pretty Printer When Lossless (AstPrettyPrinter when no comments/sugar are lost)");
                } else if (value == StvnSettings.ReformatDelegationMode.CORE_PRETTY_CANONICAL) {
                    setText("Core Canonical Pretty Printer (AstPrettyPrinter on all valid documents)");
                }
                return this;
            }
        });
        reformatModeCombo.setAlignmentX(JComponent.LEFT_ALIGNMENT);
        reformatModeCombo.setMaximumSize(new Dimension(Integer.MAX_VALUE, reformatModeCombo.getPreferredSize().height));
        panel.add(reformatModeCombo);

        panel.add(javax.swing.Box.createVerticalStrut(10));
        var schemaWrapLabel = new JLabel(
            "Schema nested container wrapping ("
                + StvnVocabulary.KEYWORD_DEFS + " & " + StvnVocabulary.KEYWORD_TYPE + "):"
        );
        schemaWrapLabel.setAlignmentX(JComponent.LEFT_ALIGNMENT);
        panel.add(schemaWrapLabel);

        var schemaWrapCombo = createWrapPolicyComboBox();
        panel.add(schemaWrapCombo);

        panel.add(javax.swing.Box.createVerticalStrut(10));
        var payloadWrapLabel = new JLabel(
            "Payload nested container wrapping ("
                + StvnVocabulary.KEYWORD_BODY + " & " + StvnVocabulary.SIGIL_VALUE + "CONST):"
        );
        payloadWrapLabel.setAlignmentX(JComponent.LEFT_ALIGNMENT);
        panel.add(payloadWrapLabel);

        var payloadWrapCombo = createWrapPolicyComboBox();
        panel.add(payloadWrapCombo);

        panel.add(javax.swing.Box.createVerticalStrut(15));
        var epochBorderPanel = new JPanel();
        epochBorderPanel.setLayout(new javax.swing.BoxLayout(epochBorderPanel, javax.swing.BoxLayout.Y_AXIS));
        epochBorderPanel.setBorder(BorderFactory.createTitledBorder("TimeEpoch Formatting"));
        epochBorderPanel.setAlignmentX(JComponent.LEFT_ALIGNMENT);

        var epochFormatLabel = new JLabel("Hover card UTC hour display format:");
        epochFormatLabel.setAlignmentX(JComponent.LEFT_ALIGNMENT);
        epochBorderPanel.add(epochFormatLabel);

        var epochCombo = new JComboBox<>(StvnSettings.TimeEpochHourFormat.values());
        epochCombo.setRenderer(new javax.swing.DefaultListCellRenderer() {
            @Override
            public java.awt.Component getListCellRendererComponent(javax.swing.JList<?> list, Object value, int index, boolean isSelected, boolean cellHasFocus) {
                super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
                if (value == StvnSettings.TimeEpochHourFormat.HOUR_12) {
                    setText("12-Hour format (e.g., Saturday, September 12, 2026, at 7:30:00 PM UTC)");
                } else if (value == StvnSettings.TimeEpochHourFormat.HOUR_24) {
                    setText("24-Hour format (e.g., Saturday, September 12, 2026, at 19:30:00 UTC)");
                }
                return this;
            }
        });
        epochCombo.setAlignmentX(JComponent.LEFT_ALIGNMENT);
        epochCombo.setMaximumSize(new Dimension(Integer.MAX_VALUE, epochCombo.getPreferredSize().height));
        epochBorderPanel.add(epochCombo);

        var epochWarnCb = new JCheckBox("Display warning on suspicious epoch magnitude in hover cards");
        epochWarnCb.setAlignmentX(JComponent.LEFT_ALIGNMENT);
        epochBorderPanel.add(epochWarnCb);
        panel.add(epochBorderPanel);

        panel.add(javax.swing.Box.createVerticalStrut(15));
        var browserBorderPanel = new JPanel();
        browserBorderPanel.setLayout(new javax.swing.BoxLayout(browserBorderPanel, javax.swing.BoxLayout.Y_AXIS));
        browserBorderPanel.setBorder(
            BorderFactory.createTitledBorder(StvnBundle.message("stvn.settings.browser.group.title"))
        );
        browserBorderPanel.setAlignmentX(JComponent.LEFT_ALIGNMENT);

        var ellipsisLabel = new JLabel(StvnBundle.message("stvn.settings.browser.ellipsis.label"));
        ellipsisLabel.setAlignmentX(JComponent.LEFT_ALIGNMENT);
        browserBorderPanel.add(ellipsisLabel);

        var ellipsisCombo = new ComboBox<>(NamespaceEllipsisMode.values());
        ellipsisCombo.setRenderer(new javax.swing.DefaultListCellRenderer() {
            @Override
            public java.awt.Component getListCellRendererComponent(
                    javax.swing.JList<?> list,
                    Object value,
                    int index,
                    boolean isSelected,
                    boolean cellHasFocus
            ) {
                super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
                if (value instanceof NamespaceEllipsisMode mode) {
                    setText(StvnBundle.message(mode.getBundleKey()).replace("\u001B", ""));
                }
                return this;
            }
        });
        ellipsisCombo.setAlignmentX(JComponent.LEFT_ALIGNMENT);
        ellipsisCombo.setMaximumSize(new Dimension(Integer.MAX_VALUE, ellipsisCombo.getPreferredSize().height));
        browserBorderPanel.add(ellipsisCombo);
        browserBorderPanel.add(javax.swing.Box.createVerticalStrut(JBUI.scale(6)));

        var suffixSpinnerRow = new JPanel();
        suffixSpinnerRow.setLayout(new javax.swing.BoxLayout(suffixSpinnerRow, javax.swing.BoxLayout.X_AXIS));
        suffixSpinnerRow.setAlignmentX(JComponent.LEFT_ALIGNMENT);
        var suffixLabel = new JLabel(StvnBundle.message("stvn.settings.browser.suffixLength.label"));
        var suffixSpinner = new JBIntSpinner(
            StvnSettings.State.DEFAULT_BROWSER_PRESERVED_SUFFIX_CHARS,
            StvnSettings.State.MIN_BROWSER_PRESERVED_SUFFIX_CHARS,
            StvnSettings.State.MAX_BROWSER_PRESERVED_SUFFIX_CHARS,
            1
        );
        suffixSpinner.setMaximumSize(suffixSpinner.getPreferredSize());
        suffixSpinnerRow.add(suffixLabel);
        suffixSpinnerRow.add(javax.swing.Box.createHorizontalStrut(JBUI.scale(8)));
        suffixSpinnerRow.add(suffixSpinner);
        suffixSpinnerRow.add(javax.swing.Box.createHorizontalGlue());
        browserBorderPanel.add(suffixSpinnerRow);
        ellipsisCombo.addActionListener(e -> {
            boolean middle = ellipsisCombo.getSelectedItem() == NamespaceEllipsisMode.MIDDLE;
            suffixLabel.setEnabled(middle);
            suffixSpinner.setEnabled(middle);
        });

        browserBorderPanel.add(javax.swing.Box.createVerticalStrut(JBUI.scale(6)));
        var directTypeDefaultCb = new JCheckBox(StvnBundle.message("stvn.settings.browser.directTypeDefault.checkbox"));
        directTypeDefaultCb.setToolTipText(StvnBundle.message("stvn.settings.browser.directTypeDefault.tooltip"));
        directTypeDefaultCb.setAlignmentX(JComponent.LEFT_ALIGNMENT);
        browserBorderPanel.add(directTypeDefaultCb);

        browserBorderPanel.add(javax.swing.Box.createVerticalStrut(JBUI.scale(6)));
        var bodyTimeoutRow = new JPanel();
        bodyTimeoutRow.setLayout(new javax.swing.BoxLayout(bodyTimeoutRow, javax.swing.BoxLayout.X_AXIS));
        bodyTimeoutRow.setAlignmentX(JComponent.LEFT_ALIGNMENT);
        var bodyTimeoutLabel = new JLabel(StvnBundle.message("stvn.settings.browser.bodyTimeout.label"));
        bodyTimeoutLabel.setToolTipText(StvnBundle.message("stvn.settings.browser.bodyTimeout.tooltip"));
        var bodyTimeoutSpin = new JBIntSpinner(
            StvnProjectSettings.DEFAULT_BODY_CLOSURE_TIMEOUT_MS,
            StvnProjectSettings.MIN_BODY_CLOSURE_TIMEOUT_MS,
            StvnProjectSettings.MAX_BODY_CLOSURE_TIMEOUT_MS,
            50
        );
        bodyTimeoutSpin.setToolTipText(StvnBundle.message("stvn.settings.browser.bodyTimeout.tooltip"));
        bodyTimeoutSpin.setMaximumSize(bodyTimeoutSpin.getPreferredSize());
        bodyTimeoutRow.add(bodyTimeoutLabel);
        bodyTimeoutRow.add(javax.swing.Box.createHorizontalStrut(JBUI.scale(8)));
        bodyTimeoutRow.add(bodyTimeoutSpin);
        bodyTimeoutRow.add(javax.swing.Box.createHorizontalGlue());
        browserBorderPanel.add(bodyTimeoutRow);
        panel.add(browserBorderPanel);

        panel.add(javax.swing.Box.createVerticalStrut(15));
        var templateBorderPanel = new JPanel(new BorderLayout());
        templateBorderPanel.setBorder(BorderFactory.createTitledBorder("Bootstrap Templates"));
        templateBorderPanel.setAlignmentX(JComponent.LEFT_ALIGNMENT);

        var tabbedPane = new JTabbedPane();

        var areaStvn = createTemplateEditorArea();
        var areaStvnI = createTemplateEditorArea();
        var areaStvnD = createTemplateEditorArea();
        var areaStvnDi = createTemplateEditorArea();

        tabbedPane.addTab("Payload (.stvn)", new JScrollPane(areaStvn));
        tabbedPane.addTab("Payload Include (.stvn_i)", new JScrollPane(areaStvnI));
        tabbedPane.addTab("Defs Schema (.stvn_d)", new JScrollPane(areaStvnD));
        tabbedPane.addTab("Defs Include (.stvn_di)", new JScrollPane(areaStvnDi));

        tabbedPane.setPreferredSize(new Dimension(550, 180));
        templateBorderPanel.add(tabbedPane, BorderLayout.CENTER);
        panel.add(templateBorderPanel);
        panel.add(javax.swing.Box.createVerticalGlue());

        mainPanel = panel;
        useLongFormSumTypesCheckBox = cb1;
        showTypeHintsCheckBox = cb2;
        showFullFqniInlayHintsCheckBox = cb2Fqni;
        showHoverDocsCheckBox = cb3;
        enableRedundantTagInspectionCheckBox = cb4;
        enableFormDiscrepancyInspectionCheckBox = cb5;
        preferImpliedSumTypesCheckBox = cb6;
        confirmDestructiveCanonicalizationCheckBox = cb7;
        blockStringEnterStyleComboBox = styleCombo;
        aliasExpansionModeComboBox = aliasModeCombo;
        timeEpochHourFormatComboBox = epochCombo;
        showEpochMagnitudeWarningsCheckBox = epochWarnCb;
        reformatDelegationModeComboBox = reformatModeCombo;
        schemaNestedWrapPolicyComboBox = schemaWrapCombo;
        payloadNestedWrapPolicyComboBox = payloadWrapCombo;
        browserEllipsisModeComboBox = ellipsisCombo;
        browserSuffixLengthSpinner = suffixSpinner;
        browserSuffixLengthLabel = suffixLabel;
        defaultDirectTypeReferencesOnlyCheckBox = directTypeDefaultCb;
        bodyClosureTimeoutSpinner = bodyTimeoutSpin;
        templateStvnArea = areaStvn;
        templateStvnIArea = areaStvnI;
        templateStvnDArea = areaStvnD;
        templateStvnDiArea = areaStvnDi;

        reset();
        return panel;
    }

    @Override
    public boolean isModified() {
        var cb1 = useLongFormSumTypesCheckBox;
        var cb2 = showTypeHintsCheckBox;
        var cb2Fqni = showFullFqniInlayHintsCheckBox;
        var cb3 = showHoverDocsCheckBox;
        var cb4 = enableRedundantTagInspectionCheckBox;
        var cb5 = enableFormDiscrepancyInspectionCheckBox;
        var cb6 = preferImpliedSumTypesCheckBox;
        var cb7 = confirmDestructiveCanonicalizationCheckBox;
        var cb8 = escapeNonAsciiInSimpleStringsCheckBox;
        var cb9 = autoRenameFenceTagOnConversionCheckBox;
        var cb10 = restoreCaretAfterFenceTagRenameCheckBox;
        var cb11 = confirmRemoveCommentsOnSingleLineCollapseCheckBox;
        var cb12 = confirmConvertFencedStringsOnSingleLineCollapseCheckBox;
        var combo = blockStringEnterStyleComboBox;
        var aliasCombo = aliasExpansionModeComboBox;
        var epCombo = timeEpochHourFormatComboBox;
        var epWarn = showEpochMagnitudeWarningsCheckBox;
        var refCombo = reformatDelegationModeComboBox;
        var schemaWrapCombo = schemaNestedWrapPolicyComboBox;
        var payloadWrapCombo = payloadNestedWrapPolicyComboBox;
        var ellipsisCombo = browserEllipsisModeComboBox;
        var suffixSpinner = browserSuffixLengthSpinner;
        var directTypeCb = defaultDirectTypeReferencesOnlyCheckBox;
        var bodyTimeoutSpin = bodyClosureTimeoutSpinner;

        if (cb1 == null || cb2 == null || cb2Fqni == null || cb3 == null || cb4 == null || cb5 == null || cb6 == null || cb7 == null
                || cb8 == null || cb9 == null || cb10 == null || cb11 == null || cb12 == null
                || combo == null || aliasCombo == null || epCombo == null || epWarn == null
                || refCombo == null || schemaWrapCombo == null || payloadWrapCombo == null
                || ellipsisCombo == null || suffixSpinner == null
                || directTypeCb == null || bodyTimeoutSpin == null) {
            return false;
        }

        var settings = StvnSettings.getInstance(project);
        var projSettings = StvnProjectSettings.getInstance(project);

        var a1 = templateStvnArea;
        var a2 = templateStvnIArea;
        var a3 = templateStvnDArea;
        var a4 = templateStvnDiArea;

        boolean templatesModified = (a1 != null && a2 != null && a3 != null && a4 != null) &&
               (!a1.getText().equals(settings.getState().bootstrapTemplateStvn) ||
                !a2.getText().equals(settings.getState().bootstrapTemplateStvnI) ||
                !a3.getText().equals(settings.getState().bootstrapTemplateStvnD) ||
                !a4.getText().equals(settings.getState().bootstrapTemplateStvnDi));

        int clampedSpinnerVal = Math.clamp(
            suffixSpinner.getNumber(),
            StvnSettings.State.MIN_BROWSER_PRESERVED_SUFFIX_CHARS,
            StvnSettings.State.MAX_BROWSER_PRESERVED_SUFFIX_CHARS
        );
        int clampedBodyTimeoutVal = StvnProjectSettings.clampBodyClosureTimeoutMs(bodyTimeoutSpin.getNumber());

        return templatesModified ||
               cb1.isSelected() != settings.getState().useLongFormSumTypes ||
               cb2.isSelected() != projSettings.getState().showTypeHints ||
               cb2Fqni.isSelected() != StvnTypeInlayHintsProvider.isShowFullFqniEnabled() ||
               cb3.isSelected() != projSettings.getState().showHoverDocs ||
               cb4.isSelected() != projSettings.getState().enableRedundantTagInspection ||
               cb5.isSelected() != projSettings.getState().enableFormDiscrepancyInspection ||
               cb6.isSelected() != projSettings.getState().preferImpliedSumTypes ||
               cb7.isSelected() != projSettings.getState().confirmDestructiveCanonicalization ||
               cb8.isSelected() != settings.isEscapeNonAsciiInSimpleStrings() ||
               cb9.isSelected() != settings.isAutoRenameFenceTagOnConversion() ||
               cb10.isSelected() != settings.isRestoreCaretAfterFenceTagRename() ||
               cb11.isSelected() != settings.isConfirmRemoveCommentsOnSingleLineCollapse() ||
               cb12.isSelected() != settings.isConfirmConvertFencedStringsOnSingleLineCollapse() ||
               combo.getSelectedItem() != settings.getState().blockStringEnterStyle ||
               epCombo.getSelectedItem() != settings.getState().timeEpochHourFormat ||
               epWarn.isSelected() != settings.getState().showEpochMagnitudeWarnings ||
               refCombo.getSelectedItem() != settings.getState().reformatDelegationMode ||
               schemaWrapCombo.getSelectedItem() != settings.getState().schemaNestedWrapPolicy ||
               payloadWrapCombo.getSelectedItem() != settings.getState().payloadNestedWrapPolicy ||
               ellipsisCombo.getSelectedItem() != settings.getBrowserEllipsisMode() ||
               clampedSpinnerVal != settings.getBrowserPreservedSuffixChars() ||
               directTypeCb.isSelected() != projSettings.isDefaultDirectTypeReferencesOnly() ||
               clampedBodyTimeoutVal != projSettings.getBodyClosureTimeoutMs() ||
               aliasCombo.getSelectedItem() != projSettings.getState().aliasExpansionMode;
    }

    @Override
    public void apply() {
        var cb1 = useLongFormSumTypesCheckBox;
        var cb2 = showTypeHintsCheckBox;
        var cb2Fqni = showFullFqniInlayHintsCheckBox;
        var cb3 = showHoverDocsCheckBox;
        var cb4 = enableRedundantTagInspectionCheckBox;
        var cb5 = enableFormDiscrepancyInspectionCheckBox;
        var cb6 = preferImpliedSumTypesCheckBox;
        var cb7 = confirmDestructiveCanonicalizationCheckBox;
        var cb8 = escapeNonAsciiInSimpleStringsCheckBox;
        var cb9 = autoRenameFenceTagOnConversionCheckBox;
        var cb10 = restoreCaretAfterFenceTagRenameCheckBox;
        var cb11 = confirmRemoveCommentsOnSingleLineCollapseCheckBox;
        var cb12 = confirmConvertFencedStringsOnSingleLineCollapseCheckBox;
        var combo = blockStringEnterStyleComboBox;
        var aliasCombo = aliasExpansionModeComboBox;
        var epCombo = timeEpochHourFormatComboBox;
        var epWarn = showEpochMagnitudeWarningsCheckBox;
        var refCombo = reformatDelegationModeComboBox;
        var schemaWrapCombo = schemaNestedWrapPolicyComboBox;
        var payloadWrapCombo = payloadNestedWrapPolicyComboBox;
        var ellipsisCombo = browserEllipsisModeComboBox;
        var suffixSpinner = browserSuffixLengthSpinner;
        var directTypeCb = defaultDirectTypeReferencesOnlyCheckBox;
        var bodyTimeoutSpin = bodyClosureTimeoutSpinner;

        if (cb1 == null || cb2 == null || cb2Fqni == null || cb3 == null || cb4 == null || cb5 == null || cb6 == null || cb7 == null
                || cb8 == null || cb9 == null || cb10 == null || cb11 == null || cb12 == null
                || combo == null || aliasCombo == null || epCombo == null || epWarn == null
                || refCombo == null || schemaWrapCombo == null || payloadWrapCombo == null
                || ellipsisCombo == null || suffixSpinner == null
                || directTypeCb == null || bodyTimeoutSpin == null) {
            return;
        }

        var settings = StvnSettings.getInstance(project);
        var projSettings = StvnProjectSettings.getInstance(project);

        settings.getState().useLongFormSumTypes = cb1.isSelected();
        projSettings.getState().showTypeHints = cb2.isSelected();
        if (cb2Fqni.isSelected() != StvnTypeInlayHintsProvider.isShowFullFqniEnabled()) {
            StvnTypeInlayHintsProvider.setShowFullFqniEnabled(cb2Fqni.isSelected());
        }
        projSettings.getState().showHoverDocs = cb3.isSelected();
        projSettings.getState().enableRedundantTagInspection = cb4.isSelected();
        projSettings.getState().enableFormDiscrepancyInspection = cb5.isSelected();
        projSettings.getState().preferImpliedSumTypes = cb6.isSelected();
        projSettings.getState().confirmDestructiveCanonicalization = cb7.isSelected();
        settings.getState().escapeNonAsciiInSimpleStrings = cb8.isSelected();
        settings.getState().autoRenameFenceTagOnConversion = cb9.isSelected();
        settings.getState().restoreCaretAfterFenceTagRename = cb10.isSelected();
        settings.setConfirmRemoveCommentsOnSingleLineCollapse(cb11.isSelected());
        settings.setConfirmConvertFencedStringsOnSingleLineCollapse(cb12.isSelected());
        settings.getState().blockStringEnterStyle = (StvnSettings.BlockStringEnterStyle) combo.getSelectedItem();
        var selectedMode = (AliasExpansionMode) aliasCombo.getSelectedItem();
        if (selectedMode != null) {
            projSettings.getState().aliasExpansionMode = selectedMode;
        }
        var selectedEpochFormat = (StvnSettings.TimeEpochHourFormat) epCombo.getSelectedItem();
        if (selectedEpochFormat != null) {
            settings.getState().timeEpochHourFormat = selectedEpochFormat;
        }
        settings.getState().showEpochMagnitudeWarnings = epWarn.isSelected();
        var selectedReformatMode = (StvnSettings.ReformatDelegationMode) refCombo.getSelectedItem();
        if (selectedReformatMode != null) {
            settings.getState().reformatDelegationMode = selectedReformatMode;
        }
        var selectedSchemaWrap = (NestedContainerWrapPolicy) schemaWrapCombo.getSelectedItem();
        if (selectedSchemaWrap != null) {
            settings.getState().schemaNestedWrapPolicy = selectedSchemaWrap;
        }
        var selectedPayloadWrap = (NestedContainerWrapPolicy) payloadWrapCombo.getSelectedItem();
        if (selectedPayloadWrap != null) {
            settings.getState().payloadNestedWrapPolicy = selectedPayloadWrap;
        }
        var selectedEllipsisMode = (NamespaceEllipsisMode) ellipsisCombo.getSelectedItem();
        if (selectedEllipsisMode != null) {
            settings.getState().browserEllipsisMode = selectedEllipsisMode;
        }
        settings.getState().browserPreservedSuffixChars = Math.clamp(
            suffixSpinner.getNumber(),
            StvnSettings.State.MIN_BROWSER_PRESERVED_SUFFIX_CHARS,
            StvnSettings.State.MAX_BROWSER_PRESERVED_SUFFIX_CHARS
        );
        projSettings.setDefaultDirectTypeReferencesOnly(directTypeCb.isSelected());
        projSettings.setBodyClosureTimeoutMs(bodyTimeoutSpin.getNumber());

        var a1 = templateStvnArea;
        var a2 = templateStvnIArea;
        var a3 = templateStvnDArea;
        var a4 = templateStvnDiArea;
        if (a1 != null && a2 != null && a3 != null && a4 != null) {
            settings.getState().bootstrapTemplateStvn = a1.getText();
            settings.getState().bootstrapTemplateStvnI = a2.getText();
            settings.getState().bootstrapTemplateStvnD = a3.getText();
            settings.getState().bootstrapTemplateStvnDi = a4.getText();
        }

        DaemonCodeAnalyzer.getInstance(project).restart(this);
    }

    @Override
    public void reset() {
        var cb1 = useLongFormSumTypesCheckBox;
        var cb2 = showTypeHintsCheckBox;
        var cb2Fqni = showFullFqniInlayHintsCheckBox;
        var cb3 = showHoverDocsCheckBox;
        var cb4 = enableRedundantTagInspectionCheckBox;
        var cb5 = enableFormDiscrepancyInspectionCheckBox;
        var cb6 = preferImpliedSumTypesCheckBox;
        var cb7 = confirmDestructiveCanonicalizationCheckBox;
        var cb8 = escapeNonAsciiInSimpleStringsCheckBox;
        var cb9 = autoRenameFenceTagOnConversionCheckBox;
        var cb10 = restoreCaretAfterFenceTagRenameCheckBox;
        var cb11 = confirmRemoveCommentsOnSingleLineCollapseCheckBox;
        var cb12 = confirmConvertFencedStringsOnSingleLineCollapseCheckBox;
        var combo = blockStringEnterStyleComboBox;
        var aliasCombo = aliasExpansionModeComboBox;
        var epCombo = timeEpochHourFormatComboBox;
        var epWarn = showEpochMagnitudeWarningsCheckBox;
        var refCombo = reformatDelegationModeComboBox;
        var schemaWrapCombo = schemaNestedWrapPolicyComboBox;
        var payloadWrapCombo = payloadNestedWrapPolicyComboBox;
        var ellipsisCombo = browserEllipsisModeComboBox;
        var suffixSpinner = browserSuffixLengthSpinner;
        var suffixLabel = browserSuffixLengthLabel;
        var directTypeCb = defaultDirectTypeReferencesOnlyCheckBox;
        var bodyTimeoutSpin = bodyClosureTimeoutSpinner;

        if (cb1 == null || cb2 == null || cb2Fqni == null || cb3 == null || cb4 == null || cb5 == null || cb6 == null || cb7 == null
                || cb8 == null || cb9 == null || cb10 == null || cb11 == null || cb12 == null
                || combo == null || aliasCombo == null || epCombo == null || epWarn == null
                || refCombo == null || schemaWrapCombo == null || payloadWrapCombo == null
                || ellipsisCombo == null || suffixSpinner == null
                || directTypeCb == null || bodyTimeoutSpin == null) {
            return;
        }

        var settings = StvnSettings.getInstance(project);
        var projSettings = StvnProjectSettings.getInstance(project);

        cb1.setSelected(settings.getState().useLongFormSumTypes);
        cb2.setSelected(projSettings.getState().showTypeHints);
        cb2Fqni.setSelected(StvnTypeInlayHintsProvider.isShowFullFqniEnabled());
        cb3.setSelected(projSettings.getState().showHoverDocs);
        cb4.setSelected(projSettings.getState().enableRedundantTagInspection);
        cb5.setSelected(projSettings.getState().enableFormDiscrepancyInspection);
        cb6.setSelected(projSettings.getState().preferImpliedSumTypes);
        cb7.setSelected(projSettings.getState().confirmDestructiveCanonicalization);
        cb8.setSelected(settings.isEscapeNonAsciiInSimpleStrings());
        cb9.setSelected(settings.isAutoRenameFenceTagOnConversion());
        cb10.setSelected(settings.isRestoreCaretAfterFenceTagRename());
        cb11.setSelected(settings.isConfirmRemoveCommentsOnSingleLineCollapse());
        cb12.setSelected(settings.isConfirmConvertFencedStringsOnSingleLineCollapse());
        combo.setSelectedItem(settings.getState().blockStringEnterStyle);
        aliasCombo.setSelectedItem(projSettings.getState().aliasExpansionMode);
        epCombo.setSelectedItem(settings.getState().timeEpochHourFormat);
        epWarn.setSelected(settings.getState().showEpochMagnitudeWarnings);
        refCombo.setSelectedItem(settings.getState().reformatDelegationMode);
        schemaWrapCombo.setSelectedItem(settings.getState().schemaNestedWrapPolicy);
        payloadWrapCombo.setSelectedItem(settings.getState().payloadNestedWrapPolicy);
        NamespaceEllipsisMode activeEllipsis = settings.getBrowserEllipsisMode();
        ellipsisCombo.setSelectedItem(activeEllipsis);
        suffixSpinner.setNumber(settings.getBrowserPreservedSuffixChars());
        boolean middle = activeEllipsis == NamespaceEllipsisMode.MIDDLE;
        suffixSpinner.setEnabled(middle);
        if (suffixLabel != null) {
            suffixLabel.setEnabled(middle);
        }
        directTypeCb.setSelected(projSettings.isDefaultDirectTypeReferencesOnly());
        bodyTimeoutSpin.setNumber(projSettings.getBodyClosureTimeoutMs());

        var a1 = templateStvnArea;
        var a2 = templateStvnIArea;
        var a3 = templateStvnDArea;
        var a4 = templateStvnDiArea;
        if (a1 != null && a2 != null && a3 != null && a4 != null) {
            a1.setText(settings.getState().bootstrapTemplateStvn);
            a2.setText(settings.getState().bootstrapTemplateStvnI);
            a3.setText(settings.getState().bootstrapTemplateStvnD);
            a4.setText(settings.getState().bootstrapTemplateStvnDi);
        }
    }

    @Override
    public void disposeUIResources() {
        mainPanel = null;
        useLongFormSumTypesCheckBox = null;
        showTypeHintsCheckBox = null;
        showFullFqniInlayHintsCheckBox = null;
        showHoverDocsCheckBox = null;
        enableRedundantTagInspectionCheckBox = null;
        enableFormDiscrepancyInspectionCheckBox = null;
        preferImpliedSumTypesCheckBox = null;
        confirmDestructiveCanonicalizationCheckBox = null;
        escapeNonAsciiInSimpleStringsCheckBox = null;
        autoRenameFenceTagOnConversionCheckBox = null;
        restoreCaretAfterFenceTagRenameCheckBox = null;
        confirmRemoveCommentsOnSingleLineCollapseCheckBox = null;
        confirmConvertFencedStringsOnSingleLineCollapseCheckBox = null;
        blockStringEnterStyleComboBox = null;
        aliasExpansionModeComboBox = null;
        timeEpochHourFormatComboBox = null;
        showEpochMagnitudeWarningsCheckBox = null;
        reformatDelegationModeComboBox = null;
        schemaNestedWrapPolicyComboBox = null;
        payloadNestedWrapPolicyComboBox = null;
        browserEllipsisModeComboBox = null;
        browserSuffixLengthSpinner = null;
        browserSuffixLengthLabel = null;
        defaultDirectTypeReferencesOnlyCheckBox = null;
        bodyClosureTimeoutSpinner = null;
        templateStvnArea = null;
        templateStvnIArea = null;
        templateStvnDArea = null;
        templateStvnDiArea = null;
    }

    private static ComboBox<NestedContainerWrapPolicy> createWrapPolicyComboBox() {
        var combo = new ComboBox<>(NestedContainerWrapPolicy.values());
        combo.setRenderer(new javax.swing.DefaultListCellRenderer() {
            @Override
            public java.awt.Component getListCellRendererComponent(
                    javax.swing.JList<?> list,
                    Object value,
                    int index,
                    boolean isSelected,
                    boolean cellHasFocus
            ) {
                super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
                if (value == NestedContainerWrapPolicy.PRESERVE_AUTHORED) {
                    setText("Preserve authored single-line / multi-line layout (Default)");
                } else if (value == NestedContainerWrapPolicy.EXPAND_NESTED) {
                    setText("Expand nested containers to multiple lines");
                }
                return this;
            }
        });
        combo.setAlignmentX(JComponent.LEFT_ALIGNMENT);
        combo.setMaximumSize(new Dimension(Integer.MAX_VALUE, combo.getPreferredSize().height));
        return combo;
    }

    private static JTextArea createTemplateEditorArea() {
        var area = new JTextArea();
        area.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 12));
        area.setTabSize(2);
        return area;
    }

}
