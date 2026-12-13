package org.stvnadore.plugin.hints;

import com.intellij.codeInsight.daemon.DaemonCodeAnalyzer;
import com.intellij.codeInsight.hints.ChangeListener;
import com.intellij.codeInsight.hints.ImmediateConfigurable;
import com.intellij.codeInsight.hints.InlayHintsCollector;
import com.intellij.codeInsight.hints.InlayHintsProvider;
import com.intellij.codeInsight.hints.InlayHintsSettings;
import com.intellij.codeInsight.hints.InlayHintsSink;
import com.intellij.codeInsight.hints.SettingsKey;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.ProjectManager;
import com.intellij.psi.PsiFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jspecify.annotations.NullMarked;
import org.stvnadore.plugin.StvnBundle;
import org.stvnadore.plugin.StvnLanguage;
import org.stvnadore.plugin.settings.StvnProjectSettings;

import javax.swing.BoxLayout;
import javax.swing.JCheckBox;
import javax.swing.JComponent;
import javax.swing.JPanel;

/**
 * Provides inlay type hints in the editor for inferred sum variants, nominal lineages, and {@code :use} aliases.
 */
@NullMarked
public final class StvnTypeInlayHintsProvider implements InlayHintsProvider<StvnTypeInlayHintsProvider.Settings> {

    /** Constructs a {@code StvnTypeInlayHintsProvider} instance. */
    public StvnTypeInlayHintsProvider() {
    }

    /** Persistent settings key for STVN type inlay hints. */
    public static final SettingsKey<Settings> KEY = new SettingsKey<>("stvn.type.hints");

    /**
     * Persistent configuration state for STVN type inlay hints.
     */
    public static final class Settings {
        /**
         * When {@code true}, renders full canonical package paths (FQNIs) on all nominal hops;
         * when {@code false} (default), shortens FQNIs unambiguously bound in the active lexical scope.
         */
        public boolean showFullFqni = false;

        /** Constructs default inlay settings ({@code showFullFqni = false}). */
        public Settings() {
        }

        /**
         * Constructs inlay settings with an explicit {@code showFullFqni} mode.
         *
         * @param showFullFqni {@code true} to always display full canonical FQNIs; {@code false} to prefer short names
         */
        public Settings(boolean showFullFqni) {
            this.showFullFqni = showFullFqni;
        }

        @Override
        public boolean equals(@Nullable Object obj) {
            return this == obj || (obj instanceof Settings other && this.showFullFqni == other.showFullFqni);
        }

        @Override
        public int hashCode() {
            return Boolean.hashCode(showFullFqni);
        }
    }

    /**
     * Returns the persisted application-wide {@code showFullFqni} preference stored in {@link InlayHintsSettings}.
     *
     * @return {@code true} when full canonical FQNIs are always displayed; {@code false} by default
     */
    public static boolean isShowFullFqniEnabled() {
        if (ApplicationManager.getApplication() == null) {
            return false;
        }
        return InlayHintsSettings.instance()
            .findSettings(KEY, StvnLanguage.INSTANCE, Settings::new)
            .showFullFqni;
    }

    /**
     * Stores the application-wide {@code showFullFqni} preference in {@link InlayHintsSettings},
     * broadcasts {@code INLAY_SETTINGS_CHANGED}, and restarts {@link DaemonCodeAnalyzer} across open
     * projects so open STVN editors refresh immediately.
     *
     * @param showFullFqni {@code true} to always display full canonical FQNIs; {@code false} to prefer short names
     */
    public static void setShowFullFqniEnabled(boolean showFullFqni) {
        if (ApplicationManager.getApplication() == null) {
            return;
        }
        InlayHintsSettings.instance().storeSettings(
            KEY,
            StvnLanguage.INSTANCE,
            new Settings(showFullFqni)
        );
        ProjectManager projectManager = ProjectManager.getInstanceIfCreated();
        if (projectManager != null) {
            for (Project openProject : projectManager.getOpenProjects()) {
                if (!openProject.isDisposed()) {
                    DaemonCodeAnalyzer.getInstance(openProject)
                        .restart("StvnTypeInlayHintsProvider.setShowFullFqniEnabled");
                }
            }
        }
    }

    @Override
    public @NotNull Settings createSettings() {
        return new Settings();
    }

    @Override
    public @NotNull SettingsKey<Settings> getKey() {
        return KEY;
    }

    @Override
    public @NotNull String getName() {
        return "Type Inlay Hints";
    }

    @Override
    public @Nullable String getPreviewText() {
        return "{\n"
            + "  :defs {\n"
            + "    :package :org/ietf/json {\n"
            + "      :JsonString :String\n"
            + "      :JsonInt    { #size 54 } :Int\n"
            + "      :JsonObject :Map(:JsonString :JsonValue)\n"
            + "      :JsonValue  :Union(:JsonString :JsonInt :JsonObject)\n"
            + "    }\n"
            + "    :use [\n"
            + "      :org/ietf/json {\n"
            + "        #strip\n"
            + "      }\n"
            + "    ]\n"
            + "  }\n"
            + "  :type :JsonValue\n"
            + "  :body #3 {\n"
            + "    [\"format\" \"STVN\"]\n"
            + "    [\"version\" 2]\n"
            + "  }\n"
            + "}";
    }

    @Override
    public boolean isVisibleInSettings() {
        return true;
    }

    @Override
    public @NotNull ImmediateConfigurable createConfigurable(@NotNull Settings settings) {
        return new ImmediateConfigurable() {
            private @Nullable JCheckBox showFullFqniCheckBox;

            @Override
            public @NotNull JComponent createComponent(@NotNull ChangeListener changeListener) {
                JPanel panel = new JPanel();
                panel.setLayout(new BoxLayout(panel, BoxLayout.Y_AXIS));
                JCheckBox checkBox = new JCheckBox(
                    StvnBundle.message("stvn.inlay.settings.show.full.fqni"),
                    settings.showFullFqni
                );
                checkBox.setToolTipText(StvnBundle.message("stvn.inlay.settings.show.full.fqni.tooltip"));
                checkBox.setAlignmentX(JComponent.LEFT_ALIGNMENT);
                checkBox.addActionListener(e -> {
                    settings.showFullFqni = checkBox.isSelected();
                    changeListener.settingsChanged();
                });
                showFullFqniCheckBox = checkBox;
                panel.add(checkBox);
                return panel;
            }

            @Override
            public void reset() {
                JCheckBox checkBox = showFullFqniCheckBox;
                if (checkBox != null) {
                    checkBox.setSelected(settings.showFullFqni);
                }
            }
        };
    }

    @Nullable
    @Override
    public InlayHintsCollector getCollectorFor(
        @NotNull PsiFile file,
        @NotNull Editor editor,
        @NotNull Settings settings,
        @NotNull InlayHintsSink sink
    ) {
        var projectSettings = StvnProjectSettings.getInstance(file.getProject());
        if (projectSettings != null && !projectSettings.getState().showTypeHints) {
            return null;
        }
        return new StvnInlayHintsCollector(editor, settings.showFullFqni);
    }
}
