package org.stvnadore.plugin.repository;

import com.intellij.openapi.application.Application;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.EditorFactory;
import com.intellij.openapi.ide.CopyPasteManager;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.ui.EditorTextField;
import com.intellij.ui.JBColor;
import com.intellij.ui.SimpleListCellRenderer;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.components.JBTextArea;
import com.intellij.ui.table.JBTable;
import com.intellij.util.ui.FormBuilder;
import com.intellij.util.ui.JBUI;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.NullUnmarked;
import org.jspecify.annotations.Nullable;
import org.stvnadore.plugin.StvnBundle;
import org.stvnadore.plugin.StvnFileType;
import org.stvnadore.plugin.repository.StvnConflictResolutionDialog.SealedConflictState;
import org.stvnadore.plugin.repository.StvnDiffViewerLauncher.RemoteCasDiffOutcome;
import org.stvnadore.plugin.repository.StvnNominalEpochPlanner.SupersedesValidationOutcome;
import org.stvnadore.plugin.settings.ProfileEnvironmentTier;
import org.stvnadore.plugin.settings.StvnRegistryCredentialStore;
import org.stvnadore.plugin.settings.StvnRegistryProfile;
import org.stvnadore.plugin.settings.StvnRegistryProfileManager;
import org.stvnadore.plugin.settings.StvnWorkspaceRegistryState;
import org.stvnadore.repository.client.CatalogListOutcome;
import org.stvnadore.repository.client.CatalogQuery;
import org.stvnadore.repository.client.PublishOptions;
import org.stvnadore.repository.client.PublishOutcome;
import org.stvnadore.repository.client.StvnSchemaRegistryClient;
import org.stvnadore.repository.protocol.AuthMode;
import org.stvnadore.repository.protocol.SchemaCatalogEntry;

import javax.swing.BoxLayout;
import javax.swing.DefaultComboBoxModel;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.JTextField;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import javax.swing.plaf.TextUI;
import javax.swing.table.AbstractTableModel;
import javax.swing.text.View;
import java.awt.BorderLayout;
import java.awt.Component;
import java.awt.Container;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.Insets;
import java.awt.datatransfer.StringSelection;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

/**
 * Environment-Tiered Pre-Publish Review Dialog ({@code US-PUB-12}) presenting target registry
 * profile selection, canonical {@code <name>.<domain>.stvn_d} identity, 64-character Document
 * {@code cas_hash}, exported {@code :Type} Strategy {@code 0x07}/{@code 0x06} wire digests,
 * non-blocking {@code W002}/{@code W003} warnings, collapsible syntax-highlighted {@code .stvn_d}
 * source preview, optional {@code Supersedes CAS Hash} lineage selector, generation-cancelled
 * asynchronous {@code X-STVN-Dry-Run: true} verdict badge, and the mandatory irreversible
 * confirmation gate for {@link ProfileEnvironmentTier#PRODUCTION}.
 *
 * @since 2.1.0
 */
@NullMarked
public final class StvnPrePublishReviewDialog extends DialogWrapper {

    private static final int PROFILE_COMBO_MIN_WIDTH_PX = 420;
    private static final int SUPERSEDES_COMBO_MIN_WIDTH_PX = 520;
    private static final int SUBMISSION_ERROR_BOUNDED_WIDTH_PX = 520;

    private record InlineDiffTarget(String remoteSchemaName, String remoteCasHash) {
    }

    private record AsyncProbeSnapshot(
        PublishOutcome dryRunOutcome,
        List<String> formattedDomainCandidates
    ) {
    }

    /**
     * Read-only table model displaying exported {@code :Type} Strategy {@code 0x07} and {@code 0x06} wire digests.
     *
     * @since 2.1.0
     */
    public static final class ExportedTypeDigestsTableModel extends AbstractTableModel {
        private final List<TypeWireDigestSummary> rows;
        private final List<String> columnNames;

        private ExportedTypeDigestsTableModel(List<TypeWireDigestSummary> rows) {
            this.rows = List.copyOf(rows);
            this.columnNames = List.of(
                StvnBundle.message("stvn.registry.publish.review.types.col.fqni"),
                StvnBundle.message("stvn.registry.publish.review.types.col.kind"),
                StvnBundle.message("stvn.registry.publish.review.types.col.sha256"),
                StvnBundle.message("stvn.registry.publish.review.types.col.uuid")
            );
        }

        @Override
        public int getRowCount() {
            return rows.size();
        }

        @Override
        public int getColumnCount() {
            return columnNames.size();
        }

        @Override
        public String getColumnName(int column) {
            return columnNames.get(column);
        }

        @Override
        public Object getValueAt(int rowIndex, int columnIndex) {
            TypeWireDigestSummary row = rows.get(rowIndex);
            return switch (columnIndex) {
                case 0 -> row.fqni();
                case 1 -> row.rootKind().name();
                case 2 -> row.typeSha256Hex();
                case 3 -> row.typeUuidV8();
                default -> "";
            };
        }
    }

    private final Project project;
    private final PreparedSchemaArtifact artifact;
    private final StvnRegistryProfileManager profileManager;
    private final StvnInFlightPublishGuard inFlightGuard;
    private final StvnPublishWorkflowCoordinator coordinator;

    private final AtomicLong probeGeneration = new AtomicLong(0L);
    private final AtomicBoolean dialogDisposed = new AtomicBoolean(false);
    private boolean updatingSupersedesModel;

    private final ComboBox<StvnRegistryProfile> profileCombo;
    private final JBLabel environmentBadgeLabel = new JBLabel();
    private final JBLabel schemaNameValueLabel = new JBLabel();
    private final JBLabel domainValueLabel = new JBLabel();
    private final JBLabel inputKindValueLabel = new JBLabel();
    private final JBLabel casHashValueLabel = new JBLabel();
    private final JButton copyCasButton = new JButton();

    private final DefaultComboBoxModel<String> supersedesComboModel = new DefaultComboBoxModel<>();
    private final ComboBox<String> supersedesCombo = new ComboBox<>(supersedesComboModel);
    private Optional<String> validatedSupersedesCas = Optional.empty();
    private boolean supersedesInputValid = true;
    private String currentValidationErrorText = "";

    private final JBLabel dryRunStatusLabel = new JBLabel();
    private final JButton inlineCompareRemoteButton = new JButton();
    private Optional<InlineDiffTarget> inlineConflictTarget = Optional.empty();

    private final ExportedTypeDigestsTableModel typesTableModel;
    private final JBTable typesTable;

    private final JPanel warningsPanel = new JPanel(new BorderLayout(0, JBUI.scale(4)));
    private final JBTextArea warningsTextArea = new JBTextArea(3, 68);

    private final JButton togglePreviewButton = new JButton();
    private final JPanel previewContainerPanel = new JPanel(new BorderLayout());
    private final EditorTextField sourcePreviewField;
    private boolean previewExpanded;

    private final JBCheckBox productionConfirmCheckBox = new JBCheckBox();
    private final WrappingErrorTextArea submissionErrorArea = new WrappingErrorTextArea();

    /**
     * Constructs a {@link StvnPrePublishReviewDialog} for {@code artifact}.
     *
     * @param project                  active IntelliJ project
     * @param artifact                 validated Gate 1/2 schema artifact
     * @param profileManager           three-tier registry profile manager
     * @param inFlightGuard            per-file concurrent submission guard
     * @param coordinator              owning publication workflow coordinator
     * @param initialSupersedesCasHash optional pre-populated {@code supersedes_cas_hash}
     */
    public StvnPrePublishReviewDialog(
        Project project,
        PreparedSchemaArtifact artifact,
        StvnRegistryProfileManager profileManager,
        StvnInFlightPublishGuard inFlightGuard,
        StvnPublishWorkflowCoordinator coordinator,
        Optional<String> initialSupersedesCasHash
    ) {
        super(project, true);
        this.project = Objects.requireNonNull(project, "project must not be null");
        this.artifact = Objects.requireNonNull(artifact, "artifact must not be null");
        this.profileManager = Objects.requireNonNull(profileManager, "profileManager must not be null");
        this.inFlightGuard = Objects.requireNonNull(inFlightGuard, "inFlightGuard must not be null");
        this.coordinator = Objects.requireNonNull(coordinator, "coordinator must not be null");

        List<StvnRegistryProfile> mergedProfiles = profileManager.getMergedProfiles();
        this.profileCombo = new ComboBox<>(mergedProfiles.toArray(new StvnRegistryProfile[0]));
        this.typesTableModel = new ExportedTypeDigestsTableModel(artifact.exportedTypes());
        this.typesTable = new JBTable(typesTableModel);

        Document previewDoc = EditorFactory.getInstance().createDocument(
            StringUtil.convertLineSeparators(artifact.publishableSource())
        );
        this.sourcePreviewField = new EditorTextField(
            previewDoc,
            project,
            StvnFileType.Defs.INSTANCE,
            true,
            false
        );

        setTitle(StvnBundle.message("stvn.registry.publish.review.title"));
        setOKButtonText(StvnBundle.message("stvn.registry.publish.review.button.publish"));

        configureComponents(mergedProfiles, initialSupersedesCasHash);
        init();
        onProfileSelectionChanged(shouldRunAutomaticAsyncProbes(), false);
    }

    @Override
    protected @Nullable JComponent createCenterPanel() {
        JPanel root = new JPanel();
        root.setLayout(new BoxLayout(root, BoxLayout.Y_AXIS));
        root.setBorder(JBUI.Borders.empty(6));

        JPanel profileRow = new JPanel(new BorderLayout(JBUI.scale(8), 0));
        profileRow.add(profileCombo, BorderLayout.CENTER);
        profileRow.add(environmentBadgeLabel, BorderLayout.EAST);

        JPanel casRow = new JPanel(new BorderLayout(JBUI.scale(8), 0));
        casRow.add(casHashValueLabel, BorderLayout.CENTER);
        casRow.add(copyCasButton, BorderLayout.EAST);

        JPanel supersedesRow = new JPanel(new BorderLayout());
        supersedesRow.setOpaque(false);
        supersedesRow.add(supersedesCombo, BorderLayout.CENTER);

        JPanel dryRunRow = new JPanel(new FlowLayout(FlowLayout.LEFT, JBUI.scale(8), 0));
        dryRunRow.add(dryRunStatusLabel);
        dryRunRow.add(inlineCompareRemoteButton);

        JPanel headerForm = FormBuilder.createFormBuilder()
            .addLabeledComponent(StvnBundle.message("stvn.registry.publish.review.profile.label"), profileRow, 1, false)
            .addLabeledComponent(
                StvnBundle.message("stvn.registry.publish.review.schema.label"),
                schemaNameValueLabel,
                1,
                false
            )
            .addLabeledComponent(
                StvnBundle.message("stvn.registry.publish.review.domain.label"),
                domainValueLabel,
                1,
                false
            )
            .addLabeledComponent(
                StvnBundle.message("stvn.registry.publish.review.input.label"),
                inputKindValueLabel,
                1,
                false
            )
            .addLabeledComponent(StvnBundle.message("stvn.registry.publish.review.cas.label"), casRow, 1, false)
            .addLabeledComponent(
                StvnBundle.message("stvn.registry.publish.review.supersedes.label"),
                supersedesRow,
                1,
                false
            )
            .addLabeledComponent(
                StvnBundle.message("stvn.registry.publish.review.dryrun.label"),
                dryRunRow,
                1,
                false
            )
            .getPanel();
        headerForm.setAlignmentX(0.0f);
        root.add(headerForm);

        JPanel typesSection = new JPanel(new BorderLayout(0, JBUI.scale(4)));
        typesSection.setBorder(JBUI.Borders.emptyTop(10));
        JBLabel typesHeader = new JBLabel(StvnBundle.message(
            "stvn.registry.publish.review.types.header",
            Integer.toString(artifact.exportedTypes().size())
        ));
        typesHeader.setFont(typesHeader.getFont().deriveFont(Font.BOLD));
        typesSection.add(typesHeader, BorderLayout.NORTH);
        JBScrollPane tableScroll = new JBScrollPane(typesTable);
        tableScroll.setPreferredSize(JBUI.size(720, 140));
        typesSection.add(tableScroll, BorderLayout.CENTER);
        typesSection.setAlignmentX(0.0f);
        root.add(typesSection);

        warningsPanel.setAlignmentX(0.0f);
        root.add(warningsPanel);

        JPanel previewSection = new JPanel(new BorderLayout(0, JBUI.scale(4)));
        previewSection.setBorder(JBUI.Borders.emptyTop(10));
        JPanel previewButtonBar = new JPanel(new FlowLayout(FlowLayout.LEFT, 0, 0));
        previewButtonBar.add(togglePreviewButton);
        previewSection.add(previewButtonBar, BorderLayout.NORTH);
        previewSection.add(previewContainerPanel, BorderLayout.CENTER);
        previewSection.setAlignmentX(0.0f);
        root.add(previewSection);

        JPanel footerPanel = new JPanel();
        footerPanel.setLayout(new BoxLayout(footerPanel, BoxLayout.Y_AXIS));
        footerPanel.setBorder(JBUI.Borders.emptyTop(10));
        productionConfirmCheckBox.setAlignmentX(0.0f);
        submissionErrorArea.setAlignmentX(0.0f);
        footerPanel.add(productionConfirmCheckBox);
        footerPanel.add(submissionErrorArea);
        footerPanel.setAlignmentX(0.0f);
        root.add(footerPanel);

        return root;
    }

    @Override
    protected void doOKAction() {
        executePublishNow();
    }

    @Override
    protected void dispose() {
        dialogDisposed.set(true);
        probeGeneration.incrementAndGet();
        super.dispose();
    }

    /**
     * Returns the validated local {@link PreparedSchemaArtifact} under review.
     *
     * @return prepared schema artifact
     */
    public PreparedSchemaArtifact getArtifact() {
        return artifact;
    }

    /**
     * Returns the currently selected {@link StvnRegistryProfile}, if any.
     *
     * @return optional selected registry profile
     */
    public Optional<StvnRegistryProfile> getSelectedProfile() {
        Object item = profileCombo.getSelectedItem();
        if (item instanceof StvnRegistryProfile profile) {
            return Optional.of(profile);
        }
        return Optional.empty();
    }

    /**
     * Selects the target profile matching {@code profileId} in the profile selector.
     *
     * @param profileId target POSIX profile ID
     * @param runAsyncProbe {@code true} to trigger an off-EDT probe; {@code false} for deterministic tests
     * @return {@code true} when a matching profile was selected
     */
    public boolean selectProfileById(String profileId, boolean runAsyncProbe) {
        for (int i = 0; i < profileCombo.getItemCount(); i++) {
            StvnRegistryProfile candidate = profileCombo.getItemAt(i);
            if (candidate.id().equalsIgnoreCase(profileId.trim())) {
                profileCombo.setSelectedIndex(i);
                onProfileSelectionChanged(runAsyncProbe, true);
                return true;
            }
        }
        return false;
    }

    /**
     * Returns the environment tier badge text displayed beside the profile selector.
     *
     * @return environment tier badge text
     */
    public String getEnvironmentBadgeText() {
        return environmentBadgeLabel.getText();
    }

    /**
     * Returns the canonical catalog filename displayed in the header ({@code <name>.<domain>.stvn_d}).
     *
     * @return canonical schema filename
     */
    public String getCanonicalSchemaNameText() {
        return schemaNameValueLabel.getText();
    }

    /**
     * Returns the {@code #domain} text displayed in the header.
     *
     * @return schema domain
     */
    public String getDomainText() {
        return domainValueLabel.getText();
    }

    /**
     * Returns the input projection description ({@code .stvn_d} flat vs. {@code .stvn_di} modular pretty projection).
     *
     * @return input projection label
     */
    public String getInputKindText() {
        return inputKindValueLabel.getText();
    }

    /**
     * Returns the 64-character SHA-256 Document CAS Hash displayed in the header.
     *
     * @return 64-hex Document CAS Hash
     */
    public String getCasHashText() {
        return casHashValueLabel.getText();
    }

    /**
     * Copies the 64-character Document CAS Hash to the system clipboard.
     */
    public void executeCopyCasHashNow() {
        CopyPasteManager.getInstance().setContents(new StringSelection(artifact.casHash()));
    }

    /**
     * Returns the read-only exported {@code :Type} wire digest table model.
     *
     * @return exported type digests table model
     */
    public ExportedTypeDigestsTableModel getExportedTypesTableModel() {
        return typesTableModel;
    }

    /**
     * Returns {@code true} when the non-blocking {@code W002}/{@code W003} warnings panel is visible.
     *
     * @return {@code true} if warnings are present
     */
    public boolean isWarningsPanelVisible() {
        return warningsPanel.isVisible();
    }

    /**
     * Returns the formatted non-blocking warnings text.
     *
     * @return warnings summary text
     */
    public String getWarningsSummaryText() {
        return warningsTextArea.getText();
    }

    /**
     * Returns {@code true} when the collapsible {@code .stvn_d} source preview panel is expanded.
     *
     * @return {@code true} when expanded
     */
    public boolean isSourcePreviewExpanded() {
        return previewExpanded;
    }

    /**
     * Toggles expansion of the collapsible read-only {@code .stvn_d} source preview panel.
     */
    public void toggleSourcePreviewNow() {
        previewExpanded = !previewExpanded;
        previewContainerPanel.setVisible(previewExpanded);
        togglePreviewButton.setText(
            previewExpanded
                ? StvnBundle.message("stvn.registry.publish.review.preview.hide")
                : StvnBundle.message("stvn.registry.publish.review.preview.show")
        );
    }

    /**
     * Returns the read-only {@code .stvn_d} source text loaded in the preview {@link EditorTextField}.
     *
     * @return publishable {@code .stvn_d} source text
     */
    public String getSourcePreviewText() {
        return sourcePreviewField.getText();
    }

    /**
     * Sets the text in the editable {@code Supersedes CAS Hash} field and re-evaluates validation.
     *
     * @param rawText       raw 64-hex string, formatted dropdown candidate, or empty string
     * @param runAsyncProbe {@code true} to trigger an off-EDT dry-run refresh
     */
    public void setSupersedesCasText(String rawText, boolean runAsyncProbe) {
        updatingSupersedesModel = true;
        try {
            ComponentEditorAccess.setComboEditorText(supersedesCombo, rawText);
        } finally {
            updatingSupersedesModel = false;
        }
        onSupersedesInputChanged(runAsyncProbe);
    }

    /**
     * Returns the preferred pixel width of the {@code Supersedes CAS Hash (optional):} selector.
     *
     * @return preferred width in pixels
     */
    public int getSupersedesComboPreferredWidth() {
        return supersedesCombo.getPreferredSize().width;
    }

    /**
     * Returns the laid-out pixel width of the {@code Supersedes CAS Hash (optional):} selector.
     *
     * @return actual laid-out width in pixels
     */
    public int getSupersedesComboActualWidth() {
        return supersedesCombo.getWidth();
    }

    /**
     * Returns the font family configured on the editable {@code Supersedes CAS Hash (optional):} editor.
     *
     * @return editor font family name
     */
    public String getSupersedesEditorFontFamily() {
        return ComponentEditorAccess.getEditorFontFamily(supersedesCombo);
    }

    /**
     * Recursively lays out the dialog content hierarchy at {@code (width, height)} for deterministic
     * headless layout verification.
     *
     * @param width  target container width in pixels
     * @param height target container height in pixels
     */
    public void layoutDialogForTest(int width, int height) {
        ComponentEditorAccess.layoutHierarchyForTest(supersedesCombo, width, height);
    }

    /**
     * Returns the raw text currently present in the {@code Supersedes CAS Hash} field.
     *
     * @return raw editor text
     */
    public String getSupersedesCasText() {
        return ComponentEditorAccess.getComboEditorText(supersedesCombo);
    }

    /**
     * Returns the validated normalized 64-lowercase-hex {@code supersedes_cas_hash}, if present and valid.
     *
     * @return optional validated predecessor CAS hash
     */
    public Optional<String> getValidatedSupersedesCas() {
        return validatedSupersedesCas;
    }

    /**
     * Returns all formatted same-{@code #domain} remote candidate items currently loaded in the dropdown.
     *
     * @return immutable list of dropdown candidate strings
     */
    public List<String> getSupersedesCandidateItems() {
        List<String> items = new ArrayList<>(supersedesComboModel.getSize());
        for (int i = 0; i < supersedesComboModel.getSize(); i++) {
            String elem = supersedesComboModel.getElementAt(i);
            if (!elem.isEmpty()) {
                items.add(elem);
            }
        }
        return List.copyOf(items);
    }

    /**
     * Returns the current inline validation error message (empty when valid).
     *
     * @return validation error message
     */
    public String getValidationErrorMessage() {
        return currentValidationErrorText;
    }

    /**
     * Returns the current live dry-run status badge text.
     *
     * @return dry-run status badge text
     */
    public String getDryRunStatusBadgeText() {
        return dryRunStatusLabel.getText();
    }

    /**
     * Returns {@code true} when a {@code 409} dry-run verdict has exposed the inline
     * {@code Compare Remote in Diff Viewer...} button.
     *
     * @return {@code true} when inline remote diff comparison is available
     */
    public boolean isInlineCompareRemoteVisible() {
        return inlineCompareRemoteButton.isVisible() && inlineCompareRemoteButton.isEnabled();
    }

    /**
     * Opens IntelliJ's side-by-side STVN Diff Viewer for a {@code 409} conflict detected during dry-run.
     *
     * @return optional {@link RemoteCasDiffOutcome} (empty if no conflict target or profile is active)
     */
    public Optional<RemoteCasDiffOutcome> executeInlineCompareRemoteNow() {
        Optional<StvnRegistryProfile> profileOpt = getSelectedProfile();
        if (profileOpt.isEmpty() || inlineConflictTarget.isEmpty()) {
            return Optional.empty();
        }
        InlineDiffTarget target = inlineConflictTarget.get();
        RemoteCasDiffOutcome outcome = StvnDiffViewerLauncher.fetchByCasAndShowSideBySideDiff(
            project,
            profileOpt.get(),
            profileManager.credentialStore(),
            target.remoteSchemaName(),
            target.remoteCasHash(),
            artifact
        );
        if (outcome instanceof RemoteCasDiffOutcome.Failed failed) {
            showSubmissionError(failed.errorMessage());
        }
        return Optional.of(outcome);
    }

    /**
     * Returns {@code true} when the Production irreversible confirmation checkbox is visible.
     *
     * @return {@code true} strictly when {@link ProfileEnvironmentTier#PRODUCTION} is selected
     */
    public boolean isProductionConfirmCheckBoxVisible() {
        return productionConfirmCheckBox.isVisible();
    }

    /**
     * Returns {@code true} when the Production irreversible confirmation checkbox is checked.
     *
     * @return {@code true} when checked
     */
    public boolean isProductionConfirmed() {
        return productionConfirmCheckBox.isSelected();
    }

    /**
     * Sets the Production irreversible confirmation checkbox state and updates the {@code Publish} gate.
     *
     * @param confirmed desired checked state
     */
    public void setProductionConfirmed(boolean confirmed) {
        productionConfirmCheckBox.setSelected(confirmed);
        updatePublishButtonGate();
    }

    /**
     * Returns {@code true} when the {@code Publish} ({@code OK}) button is enabled.
     *
     * @return {@code true} when valid and Production confirmation requirements are satisfied
     */
    public boolean isPublishActionEnabled() {
        return isOKActionEnabled();
    }

    /**
     * Returns the inline submission error message rendered after a failed publish attempt (empty if none).
     *
     * @return submission error message
     */
    public String getSubmissionErrorText() {
        return submissionErrorArea.isVisible() ? submissionErrorArea.getText() : "";
    }

    /**
     * Synchronously executes the {@code X-STVN-Dry-Run: true} probe and same-{@code #domain}
     * catalog candidate query for the currently selected profile, updating dialog state immediately.
     *
     * @return optional {@link PublishOutcome} from the dry-run probe
     */
    public Optional<PublishOutcome> refreshDryRunAndCandidatesNow() {
        Optional<StvnRegistryProfile> profileOpt = getSelectedProfile();
        if (profileOpt.isEmpty() || !supersedesInputValid) {
            return Optional.empty();
        }
        long gen = probeGeneration.incrementAndGet();
        StvnRegistryProfile profile = profileOpt.get();
        Optional<String> supersedesSnapshot = validatedSupersedesCas;
        AsyncProbeSnapshot snapshot = executeProbeOffOrOnThread(
            profile,
            supersedesSnapshot,
            () -> dialogDisposed.get() || probeGeneration.get() != gen || project.isDisposed()
        );
        if (!dialogDisposed.get() && probeGeneration.get() == gen) {
            applyProbeSnapshotOnEdt(snapshot);
        }
        return Optional.of(snapshot.dryRunOutcome());
    }

    /**
     * Triggers an asynchronous off-EDT {@code X-STVN-Dry-Run: true} and same-{@code #domain}
     * catalog candidate probe guarded by {@code probeGeneration} cancellation.
     */
    public void triggerAsyncDryRunAndCandidatesProbe() {
        Optional<StvnRegistryProfile> profileOpt = getSelectedProfile();
        if (profileOpt.isEmpty() || !supersedesInputValid || dialogDisposed.get()) {
            return;
        }
        long gen = probeGeneration.incrementAndGet();
        StvnRegistryProfile profile = profileOpt.get();
        Optional<String> supersedesSnapshot = validatedSupersedesCas;

        dryRunStatusLabel.setText(StvnBundle.message("stvn.registry.publish.review.dryrun.checking"));
        inlineCompareRemoteButton.setVisible(false);
        inlineConflictTarget = Optional.empty();

        BooleanSupplier cancelPredicate =
            () -> dialogDisposed.get() || probeGeneration.get() != gen || project.isDisposed();

        Application app = ApplicationManager.getApplication();
        app.executeOnPooledThread(() -> {
            if (cancelPredicate.getAsBoolean()) {
                return;
            }
            AsyncProbeSnapshot snapshot = executeProbeOffOrOnThread(profile, supersedesSnapshot, cancelPredicate);
            if (cancelPredicate.getAsBoolean()) {
                return;
            }
            app.invokeLater(() -> {
                if (!cancelPredicate.getAsBoolean()) {
                    applyProbeSnapshotOnEdt(snapshot);
                }
            }, ModalityState.any());
        });
    }

    /**
     * Executes live schema publication ({@code POST /api/v1/schemas/{name}}) for the selected profile
     * and current {@code Supersedes CAS Hash} under the per-file {@link StvnInFlightPublishGuard}.
     *
     * @return optional {@link PublishOutcome} (empty if disabled, missing token, cancelled, or locked)
     */
    public Optional<PublishOutcome> executePublishNow() {
        clearSubmissionError();

        updatePublishButtonGate();
        if (!isPublishActionEnabled()) {
            return Optional.empty();
        }
        Optional<StvnRegistryProfile> profileOpt = getSelectedProfile();
        if (profileOpt.isEmpty()) {
            return Optional.empty();
        }
        StvnRegistryProfile profile = profileOpt.get();
        StvnWorkspaceRegistryState.getInstance(project).setActiveProfileId(profile.id());
        StvnRegistryCredentialStore credentialStore = profileManager.credentialStore();

        if (profile.authMode() == AuthMode.API_TOKEN
                && credentialStore.getBearerToken(profile.id()).isEmpty()) {
            String missingTokenMsg = StvnBundle.message("stvn.registry.publish.missing.token.body", profile.name());
            showSubmissionError(missingTokenMsg);
            return Optional.empty();
        }

        Optional<StvnInFlightPublishGuard.Lease> leaseOpt =
            inFlightGuard.tryAcquire(artifact.sourceFile().getPath());
        if (leaseOpt.isEmpty()) {
            StvnRepositoryNotificationHelper.showPublishAlreadyInFlight(
                project,
                artifact.sourceFile().getName()
            );
            return Optional.empty();
        }

        PublishOptions liveOptions = PublishOptions.of(
            Optional.of(artifact.casHash()),
            validatedSupersedesCas,
            false
        );

        Optional<PublishOutcome> outcomeOpt;
        StvnInFlightPublishGuard.Lease lease = leaseOpt.get();
        try {
            outcomeOpt = dispatchLivePublishUnderProgress(profile, credentialStore, liveOptions);
        } finally {
            lease.close();
        }
        if (outcomeOpt.isEmpty()) {
            return Optional.empty();
        }

        PublishOutcome outcome = outcomeOpt.get();
        switch (outcome) {
            case PublishOutcome.Created(var entry, var ignoredWarnings) -> {
                StvnPendingLineageService.getInstance(project)
                    .clearPendingSupersedesCas(artifact.sourceFile().getPath());
                StvnRepositoryNotificationHelper.showPublishCreatedReceipt(
                    project,
                    profile,
                    entry,
                    coordinator.buildRemoteBrowserCallback(profile, entry)
                );
                if (isShowing()) {
                    close(OK_EXIT_CODE);
                }
            }
            case PublishOutcome.IdempotentMatch(var entry) -> {
                StvnPendingLineageService.getInstance(project)
                    .clearPendingSupersedesCas(artifact.sourceFile().getPath());
                StvnRepositoryNotificationHelper.showPublishIdempotentReceipt(
                    project,
                    profile,
                    entry,
                    coordinator.buildRemoteBrowserCallback(profile, entry)
                );
                if (isShowing()) {
                    close(OK_EXIT_CODE);
                }
            }
            case PublishOutcome.IndexingDeferred(var entry) -> {
                StvnPendingLineageService.getInstance(project)
                    .clearPendingSupersedesCas(artifact.sourceFile().getPath());
                StvnRepositoryNotificationHelper.showPublishIndexingDeferredReceipt(
                    project,
                    profile,
                    entry,
                    coordinator.buildRemoteBrowserCallback(profile, entry)
                );
                if (isShowing()) {
                    close(OK_EXIT_CODE);
                }
            }
            case PublishOutcome.SchemaConflict(var conflict) -> {
                if (isShowing()) {
                    close(OK_EXIT_CODE);
                }
                coordinator.openConflictResolutionDialog(
                    artifact,
                    profile,
                    credentialStore,
                    validatedSupersedesCas,
                    new SealedConflictState.RightSchema(conflict)
                );
            }
            case PublishOutcome.AliasConflict(var conflict) -> {
                if (isShowing()) {
                    close(OK_EXIT_CODE);
                }
                coordinator.openConflictResolutionDialog(
                    artifact,
                    profile,
                    credentialStore,
                    validatedSupersedesCas,
                    new SealedConflictState.LeftAlias(conflict)
                );
            }
            case PublishOutcome.ValidationRejected(var diagnostics) -> {
                String formatted = StvnRepositoryNotificationHelper.formatRemoteDiagnosticsPlainText(
                    artifact.canonicalSchemaName(),
                    artifact.publishableSource(),
                    diagnostics
                );
                showSubmissionError(formatted);
            }
            case PublishOutcome.AuthenticationFailed(var message) ->
                showSubmissionError(StvnRepositoryErrorFormatter.formatAuthenticationFailure(message));
            case PublishOutcome.DomainForbidden(var domainErr) ->
                showSubmissionError(StvnRepositoryErrorFormatter.formatDomainForbidden(domainErr));
            case PublishOutcome.InsecureTransportBlocked(var url) ->
                showSubmissionError(
                    StvnBundle.message("stvn.registry.settings.test.insecure.blocked", url)
                );
            case PublishOutcome.ServerStorageFailure(var status, var message) ->
                showSubmissionError(
                    StvnRepositoryErrorFormatter.formatServerStorageFailure(status, message)
                );
            case PublishOutcome.TransportFailure(var endpoint, var reason) ->
                showSubmissionError(
                    StvnRepositoryErrorFormatter.formatTransportFailure(endpoint, reason)
                );
            case PublishOutcome.DryRunReady(var ignored) -> {
                // Live publish options explicitly pass dryRun = false
            }
        }
        return Optional.of(outcome);
    }

    private void configureComponents(
        List<StvnRegistryProfile> mergedProfiles,
        Optional<String> initialSupersedesCasHash
    ) {
        profileCombo.setMinimumAndPreferredWidth(JBUI.scale(PROFILE_COMBO_MIN_WIDTH_PX));
        profileCombo.setRenderer(SimpleListCellRenderer.create("", profile ->
            profile.name() + " [" + StvnBundle.message(profile.tier().bundleKey()) + "] \u2014 " + profile.baseUrl()
        ));
        Optional<StvnRegistryProfile> activeOpt = profileManager.resolveActiveProfile();
        activeOpt.ifPresent(active -> {
            for (int i = 0; i < mergedProfiles.size(); i++) {
                if (mergedProfiles.get(i).id().equalsIgnoreCase(active.id())) {
                    profileCombo.setSelectedIndex(i);
                    break;
                }
            }
        });
        profileCombo.addActionListener(e -> onProfileSelectionChanged(shouldRunAutomaticAsyncProbes(), true));

        Font monoFont = new Font(Font.MONOSPACED, Font.PLAIN, JBUI.scaleFontSize(12.0f));
        schemaNameValueLabel.setText(artifact.canonicalSchemaName());
        schemaNameValueLabel.setFont(monoFont);
        domainValueLabel.setText(artifact.domain());
        domainValueLabel.setFont(monoFont);
        inputKindValueLabel.setText(
            artifact.modularInput()
                ? StvnBundle.message("stvn.registry.publish.review.input.modular")
                : StvnBundle.message("stvn.registry.publish.review.input.flat")
        );
        casHashValueLabel.setText(artifact.casHash());
        casHashValueLabel.setFont(monoFont);

        copyCasButton.setText(StvnBundle.message("stvn.registry.publish.review.copy.cas"));
        copyCasButton.addActionListener(e -> executeCopyCasHashNow());

        supersedesCombo.setEditable(true);
        supersedesCombo.setMinimumAndPreferredWidth(JBUI.scale(SUPERSEDES_COMBO_MIN_WIDTH_PX));
        supersedesCombo.setFont(monoFont);
        ComponentEditorAccess.configureEditorFont(supersedesCombo, monoFont);
        supersedesComboModel.addElement("");
        initialSupersedesCasHash.ifPresent(preFill -> {
            supersedesComboModel.addElement(preFill);
            ComponentEditorAccess.setComboEditorText(supersedesCombo, preFill);
        });
        evaluateSupersedesValidationOnly();

        supersedesCombo.addActionListener(e -> {
            if (!updatingSupersedesModel) {
                onSupersedesInputChanged(shouldRunAutomaticAsyncProbes());
            }
        });
        ComponentEditorAccess.installDocumentListener(supersedesCombo, () -> {
            if (!updatingSupersedesModel) {
                onSupersedesInputChanged(shouldRunAutomaticAsyncProbes());
            }
        });

        dryRunStatusLabel.setText(StvnBundle.message("stvn.registry.publish.review.dryrun.checking"));
        inlineCompareRemoteButton.setText(StvnBundle.message("stvn.registry.publish.review.compare.remote"));
        inlineCompareRemoteButton.setVisible(false);
        inlineCompareRemoteButton.addActionListener(e -> executeInlineCompareRemoteNow());

        typesTable.setFont(monoFont);
        typesTable.setFillsViewportHeight(true);

        if (artifact.nonBlockingWarnings().isEmpty()) {
            warningsPanel.setVisible(false);
        } else {
            warningsPanel.setBorder(JBUI.Borders.emptyTop(8));
            JBLabel warningsHeader = new JBLabel(StvnBundle.message(
                "stvn.registry.publish.review.warnings.header",
                Integer.toString(artifact.nonBlockingWarnings().size())
            ));
            warningsHeader.setFont(warningsHeader.getFont().deriveFont(Font.BOLD));
            warningsPanel.add(warningsHeader, BorderLayout.NORTH);

            warningsTextArea.setEditable(false);
            warningsTextArea.setFont(monoFont);
            StringBuilder warnSb = new StringBuilder();
            for (int i = 0; i < artifact.nonBlockingWarnings().size(); i++) {
                if (i > 0) {
                    warnSb.append('\n');
                }
                ProjectedDiagnostic pd = artifact.nonBlockingWarnings().get(i);
                warnSb.append(pd.displayFileName())
                    .append(':')
                    .append(pd.editorLine1Based())
                    .append(':')
                    .append(pd.editorColumn1Based())
                    .append(' ')
                    .append(pd.diagnostic().message());
            }
            warningsTextArea.setText(warnSb.toString());
            warningsPanel.add(new JBScrollPane(warningsTextArea), BorderLayout.CENTER);
            warningsPanel.setVisible(true);
        }

        sourcePreviewField.setFontInheritedFromLAF(false);
        sourcePreviewField.setFont(monoFont);
        sourcePreviewField.setPreferredSize(JBUI.size(720, 220));
        sourcePreviewField.addSettingsProvider(editor -> {
            editor.getSettings().setLineNumbersShown(true);
            editor.setVerticalScrollbarVisible(true);
            editor.setHorizontalScrollbarVisible(true);
        });
        previewContainerPanel.add(sourcePreviewField, BorderLayout.CENTER);
        previewExpanded = false;
        previewContainerPanel.setVisible(false);
        togglePreviewButton.setText(StvnBundle.message("stvn.registry.publish.review.preview.show"));
        togglePreviewButton.addActionListener(e -> toggleSourcePreviewNow());

        productionConfirmCheckBox.setText(StvnBundle.message("stvn.registry.publish.review.production.confirm"));
        productionConfirmCheckBox.addActionListener(e -> updatePublishButtonGate());
    }

    private void onProfileSelectionChanged(boolean triggerAsyncProbe, boolean persistWorkspaceSelection) {
        productionConfirmCheckBox.setSelected(false);
        clearSubmissionError();
        inlineConflictTarget = Optional.empty();
        inlineCompareRemoteButton.setVisible(false);
        probeGeneration.incrementAndGet();

        Optional<StvnRegistryProfile> selectedOpt = getSelectedProfile();
        if (selectedOpt.isPresent()) {
            StvnRegistryProfile selected = selectedOpt.get();
            if (persistWorkspaceSelection) {
                StvnWorkspaceRegistryState.getInstance(project).setActiveProfileId(selected.id());
            }
            String tierText = StvnBundle.message(selected.tier().bundleKey());
            environmentBadgeLabel.setText(
                "[" + tierText + "] " + selected.authMode().name()
            );
            productionConfirmCheckBox.setVisible(selected.tier() == ProfileEnvironmentTier.PRODUCTION);
        } else {
            environmentBadgeLabel.setText("");
            productionConfirmCheckBox.setVisible(false);
        }

        updatePublishButtonGate();
        if (triggerAsyncProbe) {
            triggerAsyncDryRunAndCandidatesProbe();
        }
    }

    private void onSupersedesInputChanged(boolean triggerAsyncProbe) {
        probeGeneration.incrementAndGet();
        evaluateSupersedesValidationOnly();
        updatePublishButtonGate();
        if (supersedesInputValid && triggerAsyncProbe) {
            triggerAsyncDryRunAndCandidatesProbe();
        }
    }

    private void evaluateSupersedesValidationOnly() {
        String rawText = getSupersedesCasText();
        SupersedesValidationOutcome validation =
            StvnNominalEpochPlanner.validateSupersedesCasHash(rawText, artifact.casHash());
        switch (validation) {
            case SupersedesValidationOutcome.Valid(var normalizedOpt) -> {
                this.validatedSupersedesCas = normalizedOpt;
                this.supersedesInputValid = true;
                this.currentValidationErrorText = "";
                setErrorText(null);
            }
            case SupersedesValidationOutcome.Invalid(var errorMsg) -> {
                this.validatedSupersedesCas = Optional.empty();
                this.supersedesInputValid = false;
                this.currentValidationErrorText = errorMsg;
                setErrorText(errorMsg, supersedesCombo);
            }
        }
    }

    private void updatePublishButtonGate() {
        Optional<StvnRegistryProfile> selectedOpt = getSelectedProfile();
        boolean isProduction = selectedOpt
            .map(p -> p.tier() == ProfileEnvironmentTier.PRODUCTION)
            .orElse(false);
        boolean enabled = selectedOpt.isPresent()
            && supersedesInputValid
            && (!isProduction || productionConfirmCheckBox.isSelected());
        setOKActionEnabled(enabled);
    }

    private AsyncProbeSnapshot executeProbeOffOrOnThread(
        StvnRegistryProfile profile,
        Optional<String> supersedesForDryRun,
        BooleanSupplier isCancelled
    ) {
        StvnRegistryCredentialStore credentialStore = profileManager.credentialStore();
        if (profile.authMode() == AuthMode.API_TOKEN
                && credentialStore.getBearerToken(profile.id()).isEmpty()) {
            return new AsyncProbeSnapshot(
                new PublishOutcome.AuthenticationFailed(
                    StvnBundle.message("stvn.registry.publish.missing.token.body", profile.name())
                ),
                List.of()
            );
        }

        PublishOptions dryRunOptions = PublishOptions.dryRun(
            Optional.of(artifact.casHash()),
            supersedesForDryRun
        );

        try (StvnSchemaRegistryClient client = StvnRegistryClientFactory.createClient(profile, credentialStore)) {
            PublishOutcome dryOutcome = client.publishTextSchema(
                artifact.canonicalSchemaName(),
                artifact.publishableSource(),
                dryRunOptions,
                isCancelled
            );
            if (isCancelled.getAsBoolean()) {
                return new AsyncProbeSnapshot(dryOutcome, List.of());
            }

            List<String> domainCandidates = new ArrayList<>();
            CatalogListOutcome catalogOutcome = client.listSchemas(
                new CatalogQuery(Optional.of(artifact.domain()), Optional.empty(), 100, 0),
                isCancelled
            );
            if (catalogOutcome instanceof CatalogListOutcome.Listed(var page)) {
                for (SchemaCatalogEntry entry : page.items()) {
                    if (!entry.casHash().equalsIgnoreCase(artifact.casHash())) {
                        domainCandidates.add(
                            StvnNominalEpochPlanner.formatSupersedesCandidateItem(
                                entry.schemaName(),
                                entry.casHash()
                            )
                        );
                    }
                }
            }
            return new AsyncProbeSnapshot(dryOutcome, List.copyOf(domainCandidates));
        }
    }

    private void applyProbeSnapshotOnEdt(AsyncProbeSnapshot snapshot) {
        inlineConflictTarget = Optional.empty();
        inlineCompareRemoteButton.setVisible(false);
        inlineCompareRemoteButton.setEnabled(false);
        ComponentEditorAccess.clearToolTipText(dryRunStatusLabel);

        switch (snapshot.dryRunOutcome()) {
            case PublishOutcome.DryRunReady(var verdict) ->
                dryRunStatusLabel.setText(
                    verdict.wouldCreate()
                        ? StvnBundle.message("stvn.registry.publish.review.dryrun.create")
                        : StvnBundle.message("stvn.registry.publish.review.dryrun.idempotent")
                );
            case PublishOutcome.Created(var ignoredEntry, var ignoredWarn) ->
                dryRunStatusLabel.setText(StvnBundle.message("stvn.registry.publish.review.dryrun.create"));
            case PublishOutcome.IdempotentMatch(var ignoredEntry) ->
                dryRunStatusLabel.setText(StvnBundle.message("stvn.registry.publish.review.dryrun.idempotent"));
            case PublishOutcome.IndexingDeferred(var ignoredEntry) ->
                dryRunStatusLabel.setText(StvnBundle.message("stvn.registry.publish.review.dryrun.create"));
            case PublishOutcome.SchemaConflict(var detail) -> {
                dryRunStatusLabel.setText(StvnBundle.message("stvn.registry.publish.review.dryrun.conflict"));
                inlineConflictTarget = Optional.of(
                    new InlineDiffTarget(detail.existingSchemaName(), detail.existingCasHash())
                );
                inlineCompareRemoteButton.setVisible(true);
                inlineCompareRemoteButton.setEnabled(true);
            }
            case PublishOutcome.AliasConflict(var detail) -> {
                dryRunStatusLabel.setText(StvnBundle.message("stvn.registry.publish.review.dryrun.conflict"));
                inlineConflictTarget = Optional.of(
                    new InlineDiffTarget(detail.existingSchemaName(), detail.casHash())
                );
                inlineCompareRemoteButton.setVisible(true);
                inlineCompareRemoteButton.setEnabled(true);
            }
            case PublishOutcome.AuthenticationFailed(var authMsg) -> {
                dryRunStatusLabel.setText(StvnBundle.message("stvn.registry.publish.review.dryrun.auth"));
                dryRunStatusLabel.setToolTipText(
                    StvnRepositoryErrorFormatter.formatAuthenticationFailure(authMsg)
                );
            }
            case PublishOutcome.DomainForbidden(var domainErr) -> {
                dryRunStatusLabel.setText(StvnBundle.message("stvn.registry.publish.review.dryrun.auth"));
                dryRunStatusLabel.setToolTipText(
                    StvnRepositoryErrorFormatter.formatDomainForbidden(domainErr)
                );
            }
            case PublishOutcome.InsecureTransportBlocked(var url) -> {
                dryRunStatusLabel.setText(StvnBundle.message("stvn.registry.publish.review.dryrun.auth"));
                dryRunStatusLabel.setToolTipText(
                    StvnBundle.message("stvn.registry.settings.test.insecure.blocked", url)
                );
            }
            case PublishOutcome.ValidationRejected(var diagnostics) -> {
                dryRunStatusLabel.setText(StvnBundle.message("stvn.registry.publish.review.dryrun.rejected"));
                dryRunStatusLabel.setToolTipText(
                    StvnRepositoryNotificationHelper.formatRemoteDiagnosticsPlainText(
                        artifact.canonicalSchemaName(),
                        artifact.publishableSource(),
                        diagnostics
                    )
                );
            }
            case PublishOutcome.ServerStorageFailure(var ignoredStatus, var ignoredMsg) ->
                dryRunStatusLabel.setText(StvnBundle.message("stvn.registry.publish.review.dryrun.unreachable"));
            case PublishOutcome.TransportFailure(var ignoredEndpoint, var ignoredReason) ->
                dryRunStatusLabel.setText(StvnBundle.message("stvn.registry.publish.review.dryrun.unreachable"));
        }

        String preservedUserText = getSupersedesCasText();
        updatingSupersedesModel = true;
        try {
            supersedesComboModel.removeAllElements();
            supersedesComboModel.addElement("");
            for (String candidate : snapshot.formattedDomainCandidates()) {
                supersedesComboModel.addElement(candidate);
            }
            ComponentEditorAccess.setComboEditorText(supersedesCombo, preservedUserText);
        } finally {
            updatingSupersedesModel = false;
        }
    }

    private Optional<PublishOutcome> dispatchLivePublishUnderProgress(
        StvnRegistryProfile profile,
        StvnRegistryCredentialStore credentialStore,
        PublishOptions liveOptions
    ) {
        Application app = ApplicationManager.getApplication();
        if (app == null || app.isUnitTestMode() || !app.isDispatchThread()) {
            return Optional.of(executeLivePublishDirect(
                profile,
                credentialStore,
                liveOptions,
                () -> Thread.currentThread().isInterrupted()
            ));
        }

        AtomicReference<Optional<PublishOutcome>> resultRef = new AtomicReference<>(Optional.empty());
        String progressTitle = StvnBundle.message(
            "stvn.registry.publish.submit.progress",
            artifact.canonicalSchemaName(),
            profile.name()
        );
        boolean completed = ProgressManager.getInstance().runProcessWithProgressSynchronously(
            () -> {
                ProgressIndicator indicator = ProgressManager.getInstance().getProgressIndicator();
                BooleanSupplier cancelled = indicator != null
                    ? indicator::isCanceled
                    : () -> Thread.currentThread().isInterrupted();
                PublishOutcome outcome = executeLivePublishDirect(
                    profile,
                    credentialStore,
                    liveOptions,
                    cancelled
                );
                if (indicator == null || !indicator.isCanceled()) {
                    resultRef.set(Optional.of(outcome));
                }
            },
            progressTitle,
            true,
            project
        );
        return completed ? resultRef.get() : Optional.empty();
    }

    private PublishOutcome executeLivePublishDirect(
        StvnRegistryProfile profile,
        StvnRegistryCredentialStore credentialStore,
        PublishOptions liveOptions,
        BooleanSupplier isCancelled
    ) {
        try (StvnSchemaRegistryClient client = StvnRegistryClientFactory.createClient(profile, credentialStore)) {
            return client.publishTextSchema(
                artifact.canonicalSchemaName(),
                artifact.publishableSource(),
                liveOptions,
                isCancelled
            );
        }
    }

    private void showSubmissionError(String plainErrorMessage) {
        String trimmed = plainErrorMessage.trim();
        if (trimmed.isEmpty()) {
            clearSubmissionError();
            return;
        }
        submissionErrorArea.setText(trimmed);
        submissionErrorArea.setVisible(true);
        submissionErrorArea.revalidate();
        submissionErrorArea.repaint();
    }

    private void clearSubmissionError() {
        submissionErrorArea.setText("");
        submissionErrorArea.setVisible(false);
        submissionErrorArea.revalidate();
        submissionErrorArea.repaint();
    }

    private static boolean shouldRunAutomaticAsyncProbes() {
        Application app = ApplicationManager.getApplication();
        return app != null && !app.isUnitTestMode();
    }

    @NullUnmarked
    private static final class WrappingErrorTextArea extends JBTextArea {
        WrappingErrorTextArea() {
            super(1, 0);
            setEditable(false);
            setLineWrap(true);
            setWrapStyleWord(true);
            setOpaque(false);
            setFocusable(false);
            setFont(JBUI.Fonts.label());
            setForeground(JBColor.RED);
            setBorder(JBUI.Borders.empty(4, 0, 0, 0));
            setVisible(false);
        }

        @Override
        public Dimension getPreferredSize() {
            int boundedWidth = JBUI.scale(SUBMISSION_ERROR_BOUNDED_WIDTH_PX);
            int wrapWidth = getWidth() > 0 ? getWidth() : boundedWidth;
            Insets insets = getInsets();
            int contentWidth = Math.max(1, wrapWidth - insets.left - insets.right);
            TextUI textUi = getUI();
            View rootView = textUi != null ? textUi.getRootView(this) : null;
            if (rootView != null) {
                rootView.setSize((float) contentWidth, Float.MAX_VALUE);
                int prefHeight = (int) Math.ceil(rootView.getPreferredSpan(View.Y_AXIS))
                    + insets.top + insets.bottom;
                return new Dimension(boundedWidth, Math.max(JBUI.scale(22), prefHeight));
            }
            Dimension base = super.getPreferredSize();
            return new Dimension(boundedWidth, base.height);
        }

        @Override
        public Dimension getMinimumSize() {
            Dimension pref = getPreferredSize();
            return new Dimension(JBUI.scale(200), pref.height);
        }
    }

    /**
     * Tier 2 Swing boundary isolating nullable editable {@link ComboBox} editor component lookups
     * and {@code null}-argument Swing tooltip unregistration.
     */
    @NullUnmarked
    private static final class ComponentEditorAccess {
        private ComponentEditorAccess() {
        }

        static void clearToolTipText(JComponent component) {
            component.setToolTipText(null);
        }

        static void layoutHierarchyForTest(JComponent target, int width, int height) {
            Container top = target.getParent();
            if (top == null) {
                target.setBounds(0, 0, width, height);
                target.doLayout();
                return;
            }
            while (top.getParent() != null) {
                top = top.getParent();
            }
            top.setBounds(0, 0, width, height);
            layoutContainerRecursively(top);
        }

        private static void layoutContainerRecursively(Container container) {
            container.doLayout();
            for (Component child : container.getComponents()) {
                if (child instanceof Container childContainer) {
                    layoutContainerRecursively(childContainer);
                }
            }
        }

        static void configureEditorFont(ComboBox<String> comboBox, Font font) {
            if (comboBox.getEditor() != null && comboBox.getEditor().getEditorComponent() != null) {
                comboBox.getEditor().getEditorComponent().setFont(font);
            }
        }

        static String getEditorFontFamily(ComboBox<String> comboBox) {
            if (comboBox.getEditor() != null
                    && comboBox.getEditor().getEditorComponent() != null
                    && comboBox.getEditor().getEditorComponent().getFont() != null) {
                return comboBox.getEditor().getEditorComponent().getFont().getFamily();
            }
            return comboBox.getFont() != null ? comboBox.getFont().getFamily() : "";
        }

        static String getComboEditorText(ComboBox<String> comboBox) {
            if (comboBox.getEditor() != null
                    && comboBox.getEditor().getEditorComponent() instanceof JTextField textField) {
                String text = textField.getText();
                return text != null ? text : "";
            }
            Object selected = comboBox.getSelectedItem();
            return selected != null ? selected.toString() : "";
        }

        static void setComboEditorText(ComboBox<String> comboBox, String value) {
            comboBox.getEditor().setItem(value);
            if (comboBox.getEditor().getEditorComponent() instanceof JTextField textField) {
                textField.setText(value);
            }
        }

        static void installDocumentListener(ComboBox<String> comboBox, Runnable onChange) {
            if (comboBox.getEditor() != null
                    && comboBox.getEditor().getEditorComponent() instanceof JTextField textField) {
                textField.getDocument().addDocumentListener(new DocumentListener() {
                    @Override
                    public void insertUpdate(DocumentEvent e) {
                        onChange.run();
                    }

                    @Override
                    public void removeUpdate(DocumentEvent e) {
                        onChange.run();
                    }

                    @Override
                    public void changedUpdate(DocumentEvent e) {
                        onChange.run();
                    }
                });
            }
        }
    }
}
