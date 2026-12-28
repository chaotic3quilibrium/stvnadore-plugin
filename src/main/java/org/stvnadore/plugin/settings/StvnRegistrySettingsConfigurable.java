package org.stvnadore.plugin.settings;

import com.intellij.icons.AllIcons;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.application.Application;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.options.ConfigurationException;
import com.intellij.openapi.options.SearchableConfigurable;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.ComboBox;
import com.intellij.ui.DocumentAdapter;
import com.intellij.ui.JBIntSpinner;
import com.intellij.ui.SimpleListCellRenderer;
import com.intellij.ui.ToolbarDecorator;
import com.intellij.ui.components.JBCheckBox;
import com.intellij.ui.components.JBPasswordField;
import com.intellij.ui.components.JBTextArea;
import com.intellij.ui.components.JBTextField;
import com.intellij.ui.table.JBTable;
import com.intellij.util.ui.ColumnInfo;
import com.intellij.util.ui.FormBuilder;
import com.intellij.util.ui.JBUI;
import com.intellij.util.ui.ListTableModel;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.NullUnmarked;
import org.jspecify.annotations.Nullable;
import org.stvnadore.plugin.StvnBundle;
import org.stvnadore.plugin.repository.StvnRegistryClientFactory;
import org.stvnadore.repository.client.HealthOutcome;
import org.stvnadore.repository.client.StvnSchemaRegistryClient;
import org.stvnadore.repository.protocol.AuthMode;
import org.stvnadore.repository.protocol.RegistryMode;
import org.stvnadore.repository.protocol.ServerHealth;

import javax.swing.DefaultComboBoxModel;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JPanel;
import javax.swing.ListSelectionModel;
import javax.swing.event.DocumentEvent;
import javax.swing.plaf.TextUI;
import javax.swing.text.View;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.Insets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Project-scoped settings configurable registered at
 * {@code Settings | Tools | STVN Schema Registries}.
 * <p>
 * Manages IDE-wide ({@link ProfileScope#IDE_APPLICATION}), VCS-shared
 * ({@link ProfileScope#PROJECT_SHARED}), and workspace-local ({@link StvnWorkspaceRegistryState})
 * registry profile definitions, OS {@code PasswordSafe} Bearer tokens, and cancellable
 * {@code application/stvn-bin} {@code Test Connection} probes enforcing the
 * {@code LOCAL_SANDBOX} mode safety latch on {@code STAGING} and {@code PRODUCTION} profiles.
 *
 * @since 2.1.0
 */
@NullMarked
public final class StvnRegistrySettingsConfigurable implements SearchableConfigurable {

    /** Canonical configurable ID registered in {@code META-INF/plugin.xml}. */
    public static final String CONFIGURABLE_ID =
        "org.stvnadore.plugin.settings.StvnRegistrySettingsConfigurable";

    private static final int ACTIVE_PROFILE_COMBO_MIN_WIDTH_PX = 420;
    private static final int TEST_STATUS_BOUNDED_PREF_WIDTH_PX = 320;

    private final Project project;
    private final Map<String, Optional<String>> editedTokensByProfileId = new LinkedHashMap<>();
    private final Map<String, Optional<String>> loadedTokensCache = new ConcurrentHashMap<>();
    private final Map<String, RegistryMode> probedModesByProfileKey = new ConcurrentHashMap<>();

    private List<StvnRegistryProfile> draftProfiles = new ArrayList<>();
    private String draftActiveProfileId = "";
    private int draftActiveProfileIndex = -1;
    private boolean rawWorkspaceActiveIdWasBlank = true;
    private boolean draftFastPublishOnClean201 = false;
    private String lastConnectionVerdictText = "";
    private boolean updatingControls = false;

    private @Nullable JPanel rootPanel;
    private @Nullable ListTableModel<StvnRegistryProfile> tableModel;
    private @Nullable JBTable profileTable;
    private @Nullable ComboBox<String> activeProfileCombo;
    private @Nullable JBCheckBox fastPublishCheckBox;
    private @Nullable ComboBox<ProfileScope> scopeCombo;
    private @Nullable JBTextField idField;
    private @Nullable JBTextField nameField;
    private @Nullable ComboBox<ProfileEnvironmentTier> tierCombo;
    private @Nullable JBTextField urlField;
    private @Nullable ComboBox<AuthMode> authModeCombo;
    private @Nullable JBPasswordField bearerTokenField;
    private @Nullable JBTextField defaultDomainField;
    private @Nullable JBIntSpinner connectTimeoutSpinner;
    private @Nullable JBIntSpinner readTimeoutSpinner;
    private @Nullable WrappingStatusTextArea testStatusArea;

    /**
     * Constructs a {@link StvnRegistrySettingsConfigurable} for {@code project}.
     *
     * @param project active non-default IntelliJ project
     */
    public StvnRegistrySettingsConfigurable(Project project) {
        this.project = project;
        loadDraftFromServices();
    }

    @Override
    public String getId() {
        return CONFIGURABLE_ID;
    }

    @Override
    public String getDisplayName() {
        return StvnBundle.message("stvn.registry.settings.display.name");
    }

    @Override
    public JComponent createComponent() {
        ListTableModel<StvnRegistryProfile> model = new ListTableModel<>(createColumns(), new ArrayList<>(), 0);
        JBTable table = new JBTable(model);
        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setPreferredScrollableViewportSize(new Dimension(JBUI.scale(680), JBUI.scale(150)));

        ComboBox<String> activeCombo = new ComboBox<>();
        activeCombo.setMinimumAndPreferredWidth(JBUI.scale(ACTIVE_PROFILE_COMBO_MIN_WIDTH_PX));
        activeCombo.setRenderer(SimpleListCellRenderer.create("", profileId -> {
            if (profileId == null || profileId.isEmpty()) {
                return "";
            }
            return findDraftProfileById(profileId)
                .map(StvnRegistrySettingsConfigurable::formatActiveProfileLabel)
                .orElse(profileId);
        }));
        JBCheckBox fastCheck = new JBCheckBox(
            StvnBundle.message("stvn.registry.settings.fast.publish.checkbox")
        );

        ComboBox<ProfileScope> scopeBox = new ComboBox<>(ProfileScope.values());
        JBTextField profileIdInput = new JBTextField();
        JBTextField profileNameInput = new JBTextField();
        ComboBox<ProfileEnvironmentTier> tierBox = new ComboBox<>(ProfileEnvironmentTier.values());
        JBTextField urlInput = new JBTextField();
        ComboBox<AuthMode> authBox = new ComboBox<>(AuthMode.values());
        JBPasswordField tokenInput = new JBPasswordField();
        JBTextField domainInput = new JBTextField();
        JBIntSpinner connectSpinner = new JBIntSpinner(
            StvnRegistryProfile.DEFAULT_CONNECT_TIMEOUT_MS,
            StvnRegistryProfile.MIN_TIMEOUT_MS,
            StvnRegistryProfile.MAX_TIMEOUT_MS,
            500
        );
        JBIntSpinner readSpinner = new JBIntSpinner(
            StvnRegistryProfile.DEFAULT_READ_TIMEOUT_MS,
            StvnRegistryProfile.MIN_TIMEOUT_MS,
            StvnRegistryProfile.MAX_TIMEOUT_MS,
            500
        );
        JButton testButton = new JButton(
            StvnBundle.message("stvn.registry.settings.test.connection.button")
        );
        WrappingStatusTextArea statusArea = new WrappingStatusTextArea();

        this.tableModel = model;
        this.profileTable = table;
        this.activeProfileCombo = activeCombo;
        this.fastPublishCheckBox = fastCheck;
        this.scopeCombo = scopeBox;
        this.idField = profileIdInput;
        this.nameField = profileNameInput;
        this.tierCombo = tierBox;
        this.urlField = urlInput;
        this.authModeCombo = authBox;
        this.bearerTokenField = tokenInput;
        this.defaultDomainField = domainInput;
        this.connectTimeoutSpinner = connectSpinner;
        this.readTimeoutSpinner = readSpinner;
        this.testStatusArea = statusArea;

        JPanel decoratedTable = ToolbarDecorator.createDecorator(table)
            .setAddAction(button -> addNewProfileRow())
            .setRemoveAction(button -> removeSelectedProfileRow())
            .addExtraAction(new DumbAwareAction(
                StvnBundle.message("stvn.registry.settings.duplicate.button"),
                null,
                AllIcons.Actions.Copy
            ) {
                @Override
                public ActionUpdateThread getActionUpdateThread() {
                    return ActionUpdateThread.EDT;
                }

                @Override
                public void update(AnActionEvent e) {
                    e.getPresentation().setEnabled(getSelectedModelIndex() >= 0);
                }

                @Override
                public void actionPerformed(AnActionEvent e) {
                    duplicateSelectedProfileRow();
                }
            })
            .disableUpDownActions()
            .createPanel();

        table.getSelectionModel().addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) {
                populateEditorFromSelection();
            }
        });

        DocumentAdapter fieldListener = new DocumentAdapter() {
            @Override
            protected void textChanged(DocumentEvent e) {
                syncSelectedRowFromEditor();
            }
        };
        profileIdInput.getDocument().addDocumentListener(fieldListener);
        profileNameInput.getDocument().addDocumentListener(fieldListener);
        urlInput.getDocument().addDocumentListener(fieldListener);
        domainInput.getDocument().addDocumentListener(fieldListener);

        scopeBox.addActionListener(e -> syncSelectedRowFromEditor());
        tierBox.addActionListener(e -> syncSelectedRowFromEditor());
        authBox.addActionListener(e -> {
            updateTokenFieldEnablement();
            syncSelectedRowFromEditor();
        });
        connectSpinner.addChangeListener(e -> syncSelectedRowFromEditor());
        readSpinner.addChangeListener(e -> syncSelectedRowFromEditor());

        tokenInput.getDocument().addDocumentListener(new DocumentAdapter() {
            @Override
            protected void textChanged(DocumentEvent e) {
                if (!updatingControls) {
                    int idx = getSelectedModelIndex();
                    if (idx >= 0 && idx < draftProfiles.size()) {
                        String pid = draftProfiles.get(idx).id();
                        String rawToken = new String(tokenInput.getPassword()).trim();
                        editedTokensByProfileId.put(
                            pid,
                            rawToken.isEmpty() ? Optional.empty() : Optional.of(rawToken)
                        );
                    }
                }
            }
        });

        activeCombo.addActionListener(e -> {
            if (!updatingControls) {
                Object sel = activeCombo.getSelectedItem();
                if (sel instanceof String s && !s.isEmpty()) {
                    draftActiveProfileId = s;
                    draftActiveProfileIndex = indexOfDraftProfileId(s);
                    rawWorkspaceActiveIdWasBlank = false;
                }
            }
        });
        fastCheck.addActionListener(e -> {
            if (!updatingControls) {
                draftFastPublishOnClean201 = fastCheck.isSelected();
            }
        });
        testButton.addActionListener(e -> {
            int idx = getSelectedModelIndex();
            if (idx >= 0 && idx < draftProfiles.size()) {
                runTestConnectionForProfile(draftProfiles.get(idx));
            }
        });

        JPanel testButtonAnchor = new JPanel(new BorderLayout());
        testButtonAnchor.setOpaque(false);
        testButtonAnchor.add(testButton, BorderLayout.NORTH);

        JPanel testBar = new JPanel(new BorderLayout(JBUI.scale(10), 0));
        testBar.setOpaque(false);
        testBar.add(testButtonAnchor, BorderLayout.WEST);
        testBar.add(statusArea, BorderLayout.CENTER);

        JPanel detailForm = FormBuilder.createFormBuilder()
            .addLabeledComponent(StvnBundle.message("stvn.registry.settings.field.scope"), scopeBox)
            .addLabeledComponent(StvnBundle.message("stvn.registry.settings.field.id"), profileIdInput)
            .addLabeledComponent(StvnBundle.message("stvn.registry.settings.field.name"), profileNameInput)
            .addLabeledComponent(StvnBundle.message("stvn.registry.settings.field.tier"), tierBox)
            .addLabeledComponent(StvnBundle.message("stvn.registry.settings.field.url"), urlInput)
            .addLabeledComponent(StvnBundle.message("stvn.registry.settings.field.auth"), authBox)
            .addLabeledComponent(StvnBundle.message("stvn.registry.settings.bearer.token.label"), tokenInput)
            .addLabeledComponent(StvnBundle.message("stvn.registry.settings.field.domain"), domainInput)
            .addLabeledComponent(StvnBundle.message("stvn.registry.settings.connect.timeout.label"), connectSpinner)
            .addLabeledComponent(StvnBundle.message("stvn.registry.settings.read.timeout.label"), readSpinner)
            .addComponent(testBar)
            .getPanel();

        JPanel activeComboRow = new JPanel(new BorderLayout());
        activeComboRow.setOpaque(false);
        activeComboRow.add(activeCombo, BorderLayout.CENTER);

        JPanel topWorkspaceBar = FormBuilder.createFormBuilder()
            .addLabeledComponent(StvnBundle.message("stvn.registry.settings.active.profile.label"), activeComboRow)
            .addComponent(fastCheck)
            .getPanel();

        JPanel panel = new JPanel(new BorderLayout(0, JBUI.scale(10)));
        panel.setBorder(JBUI.Borders.empty(8));
        panel.add(topWorkspaceBar, BorderLayout.NORTH);
        panel.add(decoratedTable, BorderLayout.CENTER);
        panel.add(detailForm, BorderLayout.SOUTH);

        this.rootPanel = panel;
        refreshUiFromDraft();
        return panel;
    }

    @Override
    public boolean isModified() {
        StvnRegistryProfileManager mgr = StvnRegistryProfileManager.getInstance(project);
        StvnWorkspaceRegistryState ws = StvnWorkspaceRegistryState.getInstance(project);
        List<StvnRegistryProfile> draftProject =
            StvnRegistryProfileValidator.partitionByScope(draftProfiles, ProfileScope.PROJECT_SHARED);
        List<StvnRegistryProfile> draftIde =
            StvnRegistryProfileValidator.partitionByScope(draftProfiles, ProfileScope.IDE_APPLICATION);

        String persistedEffectiveActiveId = mgr.resolveActiveProfile()
            .map(StvnRegistryProfile::id)
            .orElse("");
        String draftEffectiveActiveId = resolveEffectiveDraftActiveId();

        return !mgr.getProjectProfiles().equals(draftProject)
            || !mgr.getIdeProfiles().equals(draftIde)
            || !persistedEffectiveActiveId.equalsIgnoreCase(draftEffectiveActiveId)
            || ws.isLocalFastPublishOnClean201() != draftFastPublishOnClean201
            || !editedTokensByProfileId.isEmpty();
    }

    @Override
    public void apply() throws ConfigurationException {
        Optional<String> validationError = StvnRegistryProfileValidator.validateProfileCollection(
            draftProfiles,
            probedModesByProfileKey
        );
        if (validationError.isPresent()) {
            throw new ConfigurationException(validationError.get());
        }
        String effectiveActiveId = resolveEffectiveDraftActiveId();
        StvnRegistryProfileManager.getInstance(project).applySettings(
            List.copyOf(draftProfiles),
            effectiveActiveId,
            draftFastPublishOnClean201,
            Map.copyOf(editedTokensByProfileId)
        );
        this.draftActiveProfileId = effectiveActiveId;
        this.draftActiveProfileIndex = indexOfDraftProfileId(effectiveActiveId);
        this.rawWorkspaceActiveIdWasBlank = effectiveActiveId.isEmpty();
        loadedTokensCache.putAll(editedTokensByProfileId);
        editedTokensByProfileId.clear();
    }

    @Override
    public void reset() {
        loadDraftFromServices();
        refreshUiFromDraft();
    }

    @Override
    public void disposeUIResources() {
        rootPanel = null;
        tableModel = null;
        profileTable = null;
        activeProfileCombo = null;
        fastPublishCheckBox = null;
        scopeCombo = null;
        idField = null;
        nameField = null;
        tierCombo = null;
        urlField = null;
        authModeCombo = null;
        bearerTokenField = null;
        defaultDomainField = null;
        connectTimeoutSpinner = null;
        readTimeoutSpinner = null;
        testStatusArea = null;
    }

    /**
     * Returns an immutable snapshot of the currently edited draft registry profiles.
     *
     * @return immutable list of draft profiles
     */
    public List<StvnRegistryProfile> getEditedProfiles() {
        return List.copyOf(draftProfiles);
    }

    /**
     * Replaces the draft profile list (for programmatic UI or platform test configuration).
     *
     * @param profiles replacement draft profile list
     */
    public void setEditedProfiles(List<StvnRegistryProfile> profiles) {
        this.draftProfiles = new ArrayList<>(profiles);
        this.draftActiveProfileId = StvnRegistryProfileValidator
            .resolveEffectiveDraftActiveProfile(this.draftProfiles, this.draftActiveProfileId)
            .map(StvnRegistryProfile::id)
            .orElse("");
        this.draftActiveProfileIndex = indexOfDraftProfileId(this.draftActiveProfileId);
        refreshUiFromDraft();
    }

    /**
     * Sets the draft workspace active profile ID.
     *
     * @param profileId active profile ID
     */
    public void setActiveProfileSelection(String profileId) {
        String trimmed = profileId.trim();
        this.rawWorkspaceActiveIdWasBlank = trimmed.isEmpty();
        this.draftActiveProfileId = StvnRegistryProfileValidator
            .resolveEffectiveDraftActiveProfile(this.draftProfiles, trimmed)
            .map(StvnRegistryProfile::id)
            .orElse(trimmed);
        this.draftActiveProfileIndex = indexOfDraftProfileId(this.draftActiveProfileId);
        refreshActiveComboItems();
    }

    /**
     * Returns the currently selected active profile identifier in the top workspace selector.
     *
     * @return selected active profile ID, or empty string when zero profiles exist
     */
    public String getSelectedActiveProfileId() {
        if (activeProfileCombo != null && activeProfileCombo.getSelectedItem() instanceof String s) {
            return s;
        }
        return resolveEffectiveDraftActiveId();
    }

    /**
     * Returns all profile ID items currently loaded in {@code activeProfileCombo}.
     *
     * @return immutable list of combo box profile IDs
     */
    public List<String> getActiveProfileComboItemIds() {
        if (activeProfileCombo == null) {
            return List.of();
        }
        List<String> ids = new ArrayList<>(activeProfileCombo.getItemCount());
        for (int i = 0; i < activeProfileCombo.getItemCount(); i++) {
            String item = activeProfileCombo.getItemAt(i);
            if (item != null) {
                ids.add(item);
            }
        }
        return List.copyOf(ids);
    }

    /**
     * Returns the human-readable label rendered for the currently selected active profile in
     * {@code activeProfileCombo}.
     *
     * @return rendered active profile label (empty when zero profiles exist)
     */
    public String getRenderedActiveProfileText() {
        String selectedId = getSelectedActiveProfileId();
        if (selectedId.isEmpty()) {
            return "";
        }
        return findDraftProfileById(selectedId)
            .map(StvnRegistrySettingsConfigurable::formatActiveProfileLabel)
            .orElse(selectedId);
    }

    /**
     * Returns the preferred pixel width of {@code activeProfileCombo} when initialized.
     *
     * @return preferred width in pixels, or {@code 0} before {@link #createComponent()}
     */
    public int getActiveProfileComboPreferredWidth() {
        return activeProfileCombo != null ? activeProfileCombo.getPreferredSize().width : 0;
    }

    /**
     * Returns whether the {@code Test Connection} status readout uses a read-only word-wrapping
     * plain-text component rather than an unwrapped single-line label.
     *
     * @return {@code true} when word-wrapping plain-text layout is active
     */
    public boolean isTestConnectionStatusWordWrapped() {
        return testStatusArea != null
            && testStatusArea.getLineWrap()
            && testStatusArea.getWrapStyleWord()
            && !testStatusArea.isEditable();
    }

    void selectActiveProfileInComboForTest(String profileId) {
        if (activeProfileCombo != null) {
            activeProfileCombo.setSelectedItem(profileId);
        }
    }

    void clickAddProfileForTest() {
        addNewProfileRow();
    }

    void clickDuplicateProfileForTest() {
        duplicateSelectedProfileRow();
    }

    void clickRemoveProfileForTest() {
        removeSelectedProfileRow();
    }

    void selectProfileTableRowForTest(int viewRow) {
        if (profileTable != null && viewRow >= 0 && viewRow < profileTable.getRowCount()) {
            profileTable.getSelectionModel().setSelectionInterval(viewRow, viewRow);
        }
    }

    void editSelectedRowFieldsForTest(
        ProfileScope scope,
        String id,
        String displayName,
        ProfileEnvironmentTier tier,
        String endpointUrl,
        AuthMode authMode
    ) {
        if (scopeCombo != null) {
            scopeCombo.setSelectedItem(scope);
        }
        if (idField != null) {
            idField.setText(id);
        }
        if (nameField != null) {
            nameField.setText(displayName);
        }
        if (tierCombo != null) {
            tierCombo.setSelectedItem(tier);
        }
        if (urlField != null) {
            urlField.setText(endpointUrl);
        }
        if (authModeCombo != null) {
            authModeCombo.setSelectedItem(authMode);
        }
    }

    void typeSelectedRowBearerTokenForTest(String token) {
        if (bearerTokenField != null) {
            bearerTokenField.setText(token);
        }
    }

    /**
     * Sets the draft {@code localFastPublishOnClean201} workspace flag.
     *
     * @param enabled fast-publish flag value
     */
    public void setFastPublishSelection(boolean enabled) {
        this.draftFastPublishOnClean201 = enabled;
        if (fastPublishCheckBox != null) {
            updatingControls = true;
            try {
                fastPublishCheckBox.setSelected(enabled);
            } finally {
                updatingControls = false;
            }
        }
    }

    /**
     * Stages a draft Bearer token edit for {@code profileId} to be committed to {@code PasswordSafe}
     * upon {@link #apply()}.
     *
     * @param profileId registry profile identifier
     * @param token     optional Bearer token value
     */
    public void setDraftBearerToken(String profileId, Optional<String> token) {
        editedTokensByProfileId.put(
            profileId.trim(),
            token.map(String::trim).filter(t -> !t.isEmpty())
        );
    }

    /**
     * Returns the plain-text or HTML status message produced by the most recent
     * {@link #runTestConnectionForProfile(StvnRegistryProfile)} execution.
     *
     * @return last connection verdict text
     */
    public String getLastConnectionVerdictText() {
        return lastConnectionVerdictText;
    }

    /**
     * Executes a cancellable {@code GET /api/v1/health} probe against {@code profile}, recording
     * the server's {@link RegistryMode} for the {@code STAGING}/{@code PRODUCTION} safety latch
     * and updating the dialog verdict label.
     *
     * @param profile target registry profile to probe
     * @return total {@link HealthOutcome}
     */
    public HealthOutcome runTestConnectionForProfile(StvnRegistryProfile profile) {
        Optional<String> validationErr = StvnRegistryProfileValidator.validateProfile(profile);
        if (validationErr.isPresent()) {
            HealthOutcome invalid = new HealthOutcome.Unreachable(profile.baseUrl(), validationErr.get());
            updateStatusBanner(formatHealthOutcomeMessage(profile, invalid));
            return invalid;
        }

        Optional<String> effectiveToken = resolveDraftOrStoredToken(profile.id());
        AtomicReference<HealthOutcome> outcomeRef = new AtomicReference<>(
            new HealthOutcome.Unreachable(profile.baseUrl(), "Connection test was cancelled.")
        );

        Runnable probeTask = () -> {
            ProgressIndicator indicator = ProgressManager.getInstance().getProgressIndicator();
            try (StvnSchemaRegistryClient client = StvnRegistryClientFactory.createClient(
                    profile,
                    () -> effectiveToken
            )) {
                HealthOutcome probed = client.checkHealth(
                    indicator != null ? indicator::isCanceled : () -> Thread.currentThread().isInterrupted()
                );
                outcomeRef.set(probed);
            }
        };

        Application app = ApplicationManager.getApplication();
        if (app != null && app.isDispatchThread() && !app.isUnitTestMode()) {
            ProgressManager.getInstance().runProcessWithProgressSynchronously(
                probeTask,
                StvnBundle.message("stvn.registry.settings.test.connection.progress", profile.name()),
                true,
                project
            );
        } else {
            probeTask.run();
        }

        HealthOutcome outcome = outcomeRef.get();
        recordProbedRegistryMode(profile, outcome);
        updateStatusBanner(formatHealthOutcomeMessage(profile, outcome));
        return outcome;
    }

    private void recordProbedRegistryMode(StvnRegistryProfile profile, HealthOutcome outcome) {
        String key = StvnRegistryProfileValidator.probeKey(profile);
        switch (outcome) {
            case HealthOutcome.Healthy(var server) -> probedModesByProfileKey.put(key, server.registryMode());
            case HealthOutcome.Unhealthy(var server) -> probedModesByProfileKey.put(key, server.registryMode());
            default -> probedModesByProfileKey.remove(key);
        }
    }

    private String formatHealthOutcomeMessage(StvnRegistryProfile profile, HealthOutcome outcome) {
        return switch (outcome) {
            case HealthOutcome.Healthy(var server) -> formatServerHealthVerdict(profile, server, true);
            case HealthOutcome.Unhealthy(var server) -> formatServerHealthVerdict(profile, server, false);
            case HealthOutcome.AuthRequired(var message) ->
                StvnBundle.message("stvn.registry.settings.test.auth.required", message);
            case HealthOutcome.InsecureTransportBlocked(var targetUrl) ->
                StvnBundle.message("stvn.registry.settings.test.insecure.blocked", targetUrl);
            case HealthOutcome.Unreachable(var endpoint, var reason) ->
                StvnBundle.message("stvn.registry.settings.test.unreachable", endpoint, reason);
            case HealthOutcome.ProtocolMismatch(var statusCode, var details) ->
                StvnBundle.message(
                    "stvn.registry.settings.test.protocol.mismatch",
                    Integer.toString(statusCode),
                    details
                );
        };
    }

    private static String formatServerHealthVerdict(
        StvnRegistryProfile profile,
        ServerHealth server,
        boolean healthy
    ) {
        if (profile.tier().requiresImmutableServer() && server.registryMode() == RegistryMode.LOCAL_SANDBOX) {
            return StvnBundle.message(
                "stvn.registry.settings.error.sandbox.mode.mismatch",
                profile.name(),
                profile.tier().name()
            );
        }
        if (!healthy) {
            return StvnBundle.message(
                "stvn.registry.settings.test.unhealthy",
                server.registryMode().name(),
                Boolean.toString(server.databaseHealthy()),
                Boolean.toString(server.casWritable())
            );
        }
        return StvnBundle.message(
            "stvn.registry.settings.test.healthy",
            server.serverVersion(),
            server.stvnSpecVersion(),
            server.registryMode().name(),
            server.authMode().name(),
            Boolean.toString(server.databaseHealthy()),
            Boolean.toString(server.casWritable())
        );
    }

    private void updateStatusBanner(String plainText) {
        this.lastConnectionVerdictText = plainText;
        if (testStatusArea != null) {
            testStatusArea.setText(plainText);
            testStatusArea.revalidate();
            testStatusArea.repaint();
        }
    }

    private Optional<String> resolveDraftOrStoredToken(String profileId) {
        String cleanId = profileId.trim();
        if (editedTokensByProfileId.containsKey(cleanId)) {
            return editedTokensByProfileId.getOrDefault(cleanId, Optional.empty());
        }
        return loadedTokensCache.computeIfAbsent(
            cleanId,
            id -> StvnRegistryProfileManager.getInstance(project).credentialStore().getBearerToken(id)
        );
    }

    private void loadDraftFromServices() {
        this.draftProfiles = new ArrayList<>(collectPersistedProfiles());
        StvnWorkspaceRegistryState ws = StvnWorkspaceRegistryState.getInstance(project);
        String persistedRawActiveId = ws.getActiveProfileId();
        this.rawWorkspaceActiveIdWasBlank = persistedRawActiveId.isEmpty();
        this.draftActiveProfileId = StvnRegistryProfileValidator
            .resolveEffectiveDraftActiveProfile(this.draftProfiles, persistedRawActiveId)
            .map(StvnRegistryProfile::id)
            .orElse("");
        this.draftActiveProfileIndex = indexOfDraftProfileId(this.draftActiveProfileId);
        this.draftFastPublishOnClean201 = ws.isLocalFastPublishOnClean201();
        this.editedTokensByProfileId.clear();
        this.loadedTokensCache.clear();
        this.probedModesByProfileKey.clear();
        this.lastConnectionVerdictText = "";
        if (testStatusArea != null) {
            testStatusArea.setText("");
        }
    }

    private List<StvnRegistryProfile> collectPersistedProfiles() {
        StvnRegistryProfileManager mgr = StvnRegistryProfileManager.getInstance(project);
        List<StvnRegistryProfile> combined = new ArrayList<>();
        combined.addAll(mgr.getProjectProfiles());
        combined.addAll(mgr.getIdeProfiles());
        return List.copyOf(combined);
    }

    private void refreshUiFromDraft() {
        if (tableModel == null || profileTable == null) {
            return;
        }
        updatingControls = true;
        try {
            tableModel.setItems(new ArrayList<>(draftProfiles));
            refreshActiveComboItems();
            if (fastPublishCheckBox != null) {
                fastPublishCheckBox.setSelected(draftFastPublishOnClean201);
            }
            if (!draftProfiles.isEmpty()) {
                profileTable.getSelectionModel().setSelectionInterval(0, 0);
            }
        } finally {
            updatingControls = false;
        }
        populateEditorFromSelection();
    }

    private void refreshActiveComboItems() {
        if (activeProfileCombo == null) {
            return;
        }
        updatingControls = true;
        try {
            DefaultComboBoxModel<String> comboModel = new DefaultComboBoxModel<>();
            for (StvnRegistryProfile profile : draftProfiles) {
                if (!profile.id().isEmpty()) {
                    comboModel.addElement(profile.id());
                }
            }
            activeProfileCombo.setModel(comboModel);
            String effectiveId = resolveEffectiveDraftActiveId();
            if (!effectiveId.isEmpty() && comboModel.getIndexOf(effectiveId) >= 0) {
                activeProfileCombo.setSelectedItem(effectiveId);
            } else if (comboModel.getSize() > 0) {
                activeProfileCombo.setSelectedIndex(0);
            }
            activeProfileCombo.repaint();
        } finally {
            updatingControls = false;
        }
    }

    private int getSelectedModelIndex() {
        if (profileTable == null) {
            return -1;
        }
        int viewRow = profileTable.getSelectedRow();
        if (viewRow < 0) {
            return -1;
        }
        return profileTable.convertRowIndexToModel(viewRow);
    }

    private void populateEditorFromSelection() {
        if (scopeCombo == null || idField == null || nameField == null || tierCombo == null
                || urlField == null || authModeCombo == null || bearerTokenField == null
                || defaultDomainField == null || connectTimeoutSpinner == null || readTimeoutSpinner == null) {
            return;
        }
        int idx = getSelectedModelIndex();
        boolean hasSelection = idx >= 0 && idx < draftProfiles.size();
        scopeCombo.setEnabled(hasSelection);
        idField.setEnabled(hasSelection);
        nameField.setEnabled(hasSelection);
        tierCombo.setEnabled(hasSelection);
        urlField.setEnabled(hasSelection);
        authModeCombo.setEnabled(hasSelection);
        defaultDomainField.setEnabled(hasSelection);
        connectTimeoutSpinner.setEnabled(hasSelection);
        readTimeoutSpinner.setEnabled(hasSelection);

        updatingControls = true;
        try {
            if (!hasSelection) {
                idField.setText("");
                nameField.setText("");
                urlField.setText("");
                defaultDomainField.setText("");
                bearerTokenField.setText("");
                bearerTokenField.setEnabled(false);
                return;
            }
            StvnRegistryProfile selected = draftProfiles.get(idx);
            scopeCombo.setSelectedItem(selected.scope());
            idField.setText(selected.id());
            nameField.setText(selected.name());
            tierCombo.setSelectedItem(selected.tier());
            urlField.setText(selected.baseUrl());
            authModeCombo.setSelectedItem(selected.authMode());
            defaultDomainField.setText(selected.defaultDomain().orElse(""));
            connectTimeoutSpinner.setNumber(selected.connectTimeoutMs());
            readTimeoutSpinner.setNumber(selected.readTimeoutMs());

            if (editedTokensByProfileId.containsKey(selected.id())) {
                bearerTokenField.setText(editedTokensByProfileId.get(selected.id()).orElse(""));
            } else {
                loadTokenIntoFieldAsync(selected.id(), bearerTokenField);
            }
            updateTokenFieldEnablement();
        } finally {
            updatingControls = false;
        }
    }

    private void loadTokenIntoFieldAsync(String profileId, JBPasswordField targetField) {
        if (loadedTokensCache.containsKey(profileId)) {
            targetField.setText(loadedTokensCache.get(profileId).orElse(""));
            return;
        }
        Application app = ApplicationManager.getApplication();
        if (app == null || app.isUnitTestMode()) {
            Optional<String> token = StvnRegistryProfileManager.getInstance(project)
                .credentialStore()
                .getBearerToken(profileId);
            loadedTokensCache.put(profileId, token);
            targetField.setText(token.orElse(""));
            return;
        }
        targetField.setText("");
        app.executeOnPooledThread(() -> {
            if (project.isDisposed()) {
                return;
            }
            Optional<String> token = StvnRegistryProfileManager.getInstance(project)
                .credentialStore()
                .getBearerToken(profileId);
            loadedTokensCache.put(profileId, token);
            app.invokeLater(() -> {
                int idx = getSelectedModelIndex();
                if (!project.isDisposed()
                        && idx >= 0
                        && idx < draftProfiles.size()
                        && draftProfiles.get(idx).id().equals(profileId)
                        && !editedTokensByProfileId.containsKey(profileId)) {
                    updatingControls = true;
                    try {
                        targetField.setText(token.orElse(""));
                    } finally {
                        updatingControls = false;
                    }
                }
            });
        });
    }

    private void updateTokenFieldEnablement() {
        if (bearerTokenField != null && authModeCombo != null) {
            bearerTokenField.setEnabled(
                authModeCombo.isEnabled() && authModeCombo.getSelectedItem() == AuthMode.API_TOKEN
            );
        }
    }

    private void syncSelectedRowFromEditor() {
        if (updatingControls || tableModel == null || scopeCombo == null || idField == null
                || nameField == null || tierCombo == null || urlField == null || authModeCombo == null
                || defaultDomainField == null || connectTimeoutSpinner == null || readTimeoutSpinner == null) {
            return;
        }
        int idx = getSelectedModelIndex();
        if (idx < 0 || idx >= draftProfiles.size()) {
            return;
        }
        StvnRegistryProfile previous = draftProfiles.get(idx);
        ProfileScope scope = scopeCombo.getItem() != null ? scopeCombo.getItem() : ProfileScope.IDE_APPLICATION;
        ProfileEnvironmentTier tier = tierCombo.getItem() != null
            ? tierCombo.getItem()
            : ProfileEnvironmentTier.LOCAL_SANDBOX;
        AuthMode auth = authModeCombo.getItem() != null ? authModeCombo.getItem() : AuthMode.NONE;
        String domainText = defaultDomainField.getText().trim();
        Optional<String> domainOpt = domainText.isEmpty() ? Optional.empty() : Optional.of(domainText);

        StvnRegistryProfile updated = new StvnRegistryProfile(
            idField.getText().trim(),
            nameField.getText().trim(),
            scope,
            tier,
            urlField.getText().trim(),
            auth,
            domainOpt,
            connectTimeoutSpinner.getNumber(),
            readTimeoutSpinner.getNumber()
        );

        if (!previous.id().equals(updated.id()) && editedTokensByProfileId.containsKey(previous.id())) {
            Optional<String> stagedToken = editedTokensByProfileId.getOrDefault(previous.id(), Optional.empty());
            if (!containsProfileIdExceptIndex(previous.id(), idx)) {
                editedTokensByProfileId.remove(previous.id());
            }
            editedTokensByProfileId.put(updated.id(), stagedToken);
        }

        draftProfiles.set(idx, updated);
        tableModel.setItem(idx, updated);

        if (idx == draftActiveProfileIndex) {
            draftActiveProfileId = updated.id();
        } else if (draftActiveProfileIndex < 0 && !updated.id().isEmpty()) {
            draftActiveProfileId = resolveEffectiveDraftActiveId();
            draftActiveProfileIndex = indexOfDraftProfileId(draftActiveProfileId);
        }
        refreshActiveComboItems();
    }

    private void addNewProfileRow() {
        if (tableModel == null || profileTable == null) {
            return;
        }
        int suffix = draftProfiles.size() + 1;
        String candidateId = "registry-" + suffix;
        while (containsProfileId(candidateId)) {
            suffix++;
            candidateId = "registry-" + suffix;
        }
        StvnRegistryProfile created = new StvnRegistryProfile(
            candidateId,
            "Registry " + suffix,
            ProfileScope.PROJECT_SHARED,
            ProfileEnvironmentTier.STAGING,
            "https://registry.example.com",
            AuthMode.API_TOKEN,
            Optional.empty(),
            StvnRegistryProfile.DEFAULT_CONNECT_TIMEOUT_MS,
            StvnRegistryProfile.DEFAULT_READ_TIMEOUT_MS
        );
        draftProfiles.add(created);
        tableModel.addRow(created);
        int newRow = draftProfiles.size() - 1;
        if (draftActiveProfileIndex < 0 || rawWorkspaceActiveIdWasBlank) {
            draftActiveProfileId = StvnRegistryProfileValidator
                .resolveEffectiveDraftActiveProfile(
                    draftProfiles,
                    rawWorkspaceActiveIdWasBlank ? "" : draftActiveProfileId
                )
                .map(StvnRegistryProfile::id)
                .orElse(created.id());
            draftActiveProfileIndex = indexOfDraftProfileId(draftActiveProfileId);
        }
        profileTable.getSelectionModel().setSelectionInterval(newRow, newRow);
        refreshActiveComboItems();
    }

    private void duplicateSelectedProfileRow() {
        if (tableModel == null || profileTable == null) {
            return;
        }
        int idx = getSelectedModelIndex();
        if (idx < 0 || idx >= draftProfiles.size()) {
            return;
        }
        StvnRegistryProfile src = draftProfiles.get(idx);
        int suffix = 2;
        String candidateId = src.id() + "-" + suffix;
        while (containsProfileId(candidateId)) {
            suffix++;
            candidateId = src.id() + "-" + suffix;
        }
        StvnRegistryProfile copy = new StvnRegistryProfile(
            candidateId,
            src.name() + " (" + suffix + ")",
            src.scope(),
            src.tier(),
            src.baseUrl(),
            src.authMode(),
            src.defaultDomain(),
            src.connectTimeoutMs(),
            src.readTimeoutMs()
        );
        draftProfiles.add(copy);
        tableModel.addRow(copy);
        int newRow = draftProfiles.size() - 1;
        if (draftActiveProfileIndex < 0) {
            draftActiveProfileId = StvnRegistryProfileValidator
                .resolveEffectiveDraftActiveProfile(draftProfiles, draftActiveProfileId)
                .map(StvnRegistryProfile::id)
                .orElse(copy.id());
            draftActiveProfileIndex = indexOfDraftProfileId(draftActiveProfileId);
        }
        profileTable.getSelectionModel().setSelectionInterval(newRow, newRow);
        refreshActiveComboItems();
    }

    private void removeSelectedProfileRow() {
        if (tableModel == null || profileTable == null) {
            return;
        }
        int idx = getSelectedModelIndex();
        if (idx < 0 || idx >= draftProfiles.size()) {
            return;
        }
        boolean removedWasActive = (idx == draftActiveProfileIndex)
            || draftProfiles.get(idx).id().equalsIgnoreCase(draftActiveProfileId);
        StvnRegistryProfile removed = draftProfiles.remove(idx);
        editedTokensByProfileId.remove(removed.id());
        tableModel.removeRow(idx);

        if (draftProfiles.isEmpty()) {
            draftActiveProfileId = "";
            draftActiveProfileIndex = -1;
        } else if (removedWasActive) {
            draftActiveProfileId = StvnRegistryProfileValidator
                .resolveEffectiveDraftActiveProfile(draftProfiles, "")
                .map(StvnRegistryProfile::id)
                .orElse("");
            draftActiveProfileIndex = indexOfDraftProfileId(draftActiveProfileId);
        } else {
            draftActiveProfileIndex = indexOfDraftProfileId(draftActiveProfileId);
        }
        refreshActiveComboItems();
        if (!draftProfiles.isEmpty()) {
            int nextSel = Math.min(idx, draftProfiles.size() - 1);
            profileTable.getSelectionModel().setSelectionInterval(nextSel, nextSel);
        } else {
            populateEditorFromSelection();
        }
    }

    private String resolveEffectiveDraftActiveId() {
        if (draftActiveProfileIndex >= 0 && draftActiveProfileIndex < draftProfiles.size()) {
            String pinnedRowId = draftProfiles.get(draftActiveProfileIndex).id();
            if (!pinnedRowId.isEmpty()) {
                return pinnedRowId;
            }
        }
        return StvnRegistryProfileValidator
            .resolveEffectiveDraftActiveProfile(draftProfiles, draftActiveProfileId)
            .map(StvnRegistryProfile::id)
            .orElse("");
    }

    private int indexOfDraftProfileId(String targetId) {
        if (targetId.isEmpty()) {
            return -1;
        }
        for (int i = 0; i < draftProfiles.size(); i++) {
            if (draftProfiles.get(i).id().equalsIgnoreCase(targetId)) {
                return i;
            }
        }
        return -1;
    }

    private Optional<StvnRegistryProfile> findDraftProfileById(String targetId) {
        int idx = indexOfDraftProfileId(targetId);
        return idx >= 0 ? Optional.of(draftProfiles.get(idx)) : Optional.empty();
    }

    private boolean containsProfileIdExceptIndex(String candidateId, int excludedIndex) {
        String lower = candidateId.toLowerCase(Locale.ROOT);
        for (int i = 0; i < draftProfiles.size(); i++) {
            if (i != excludedIndex && draftProfiles.get(i).id().toLowerCase(Locale.ROOT).equals(lower)) {
                return true;
            }
        }
        return false;
    }

    private static String formatActiveProfileLabel(StvnRegistryProfile profile) {
        String displayName = profile.name().isEmpty() ? profile.id() : profile.name();
        String tierLabel = StvnBundle.message(profile.tier().bundleKey());
        if (profile.baseUrl().isEmpty()) {
            return displayName + " [" + tierLabel + "]";
        }
        return displayName + " [" + tierLabel + "] \u2014 " + profile.baseUrl();
    }

    @NullUnmarked
    private static final class WrappingStatusTextArea extends JBTextArea {
        WrappingStatusTextArea() {
            super(2, 0);
            setEditable(false);
            setLineWrap(true);
            setWrapStyleWord(true);
            setOpaque(false);
            setFocusable(false);
            setFont(JBUI.Fonts.label());
            setBorder(JBUI.Borders.empty(2, 0, 0, 0));
        }

        @Override
        public Dimension getPreferredSize() {
            int boundedWidth = JBUI.scale(TEST_STATUS_BOUNDED_PREF_WIDTH_PX);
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
            return new Dimension(JBUI.scale(160), pref.height);
        }
    }

    private boolean containsProfileId(String candidateId) {
        String lower = candidateId.toLowerCase(Locale.ROOT);
        for (StvnRegistryProfile existing : draftProfiles) {
            if (existing.id().toLowerCase(Locale.ROOT).equals(lower)) {
                return true;
            }
        }
        return false;
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static ColumnInfo<StvnRegistryProfile, ?>[] createColumns() {
        ColumnInfo<StvnRegistryProfile, String> scopeCol =
            new ColumnInfo<>(StvnBundle.message("stvn.registry.settings.table.column.scope")) {
                @Override
                public String valueOf(StvnRegistryProfile item) {
                    return StvnBundle.message(item.scope().bundleKey());
                }
            };
        ColumnInfo<StvnRegistryProfile, String> nameCol =
            new ColumnInfo<>(StvnBundle.message("stvn.registry.settings.table.column.name")) {
                @Override
                public String valueOf(StvnRegistryProfile item) {
                    return item.name();
                }
            };
        ColumnInfo<StvnRegistryProfile, String> tierCol =
            new ColumnInfo<>(StvnBundle.message("stvn.registry.settings.table.column.tier")) {
                @Override
                public String valueOf(StvnRegistryProfile item) {
                    return StvnBundle.message(item.tier().bundleKey());
                }
            };
        ColumnInfo<StvnRegistryProfile, String> urlCol =
            new ColumnInfo<>(StvnBundle.message("stvn.registry.settings.table.column.url")) {
                @Override
                public String valueOf(StvnRegistryProfile item) {
                    return item.baseUrl();
                }
            };
        ColumnInfo<StvnRegistryProfile, String> authCol =
            new ColumnInfo<>(StvnBundle.message("stvn.registry.settings.table.column.auth")) {
                @Override
                public String valueOf(StvnRegistryProfile item) {
                    return item.authMode().name();
                }
            };
        ColumnInfo<StvnRegistryProfile, String> domainCol =
            new ColumnInfo<>(StvnBundle.message("stvn.registry.settings.table.column.domain")) {
                @Override
                public String valueOf(StvnRegistryProfile item) {
                    return item.defaultDomain().orElse("");
                }
            };
        return new ColumnInfo[]{scopeCol, nameCol, tierCol, urlCol, authCol, domainCol};
    }
}
