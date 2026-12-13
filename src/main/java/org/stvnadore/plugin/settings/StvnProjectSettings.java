package org.stvnadore.plugin.settings;

import com.intellij.openapi.components.PersistentStateComponent;
import com.intellij.openapi.components.State;
import com.intellij.openapi.components.Storage;
import com.intellij.openapi.project.Project;
import com.intellij.util.xmlb.annotations.Transient;
import org.jspecify.annotations.NullMarked;

/**
 * Project-level persistent settings for STVN editor inspections, hints, namespace browser, and documentation.
 */
@NullMarked
@State(
    name = "StvnProjectSettings",
    storages = @Storage("stvn_settings.xml")
)
public final class StvnProjectSettings implements PersistentStateComponent<StvnProjectSettings.State> {

    /** Default wall-clock budget in milliseconds for instantiated {@code :body} dependency analysis. */
    public static final int DEFAULT_BODY_CLOSURE_TIMEOUT_MS = 500;

    /** Minimum configurable wall-clock budget in milliseconds for instantiated {@code :body} analysis. */
    public static final int MIN_BODY_CLOSURE_TIMEOUT_MS = 50;

    /** Maximum configurable wall-clock budget in milliseconds for instantiated {@code :body} analysis. */
    public static final int MAX_BODY_CLOSURE_TIMEOUT_MS = 30_000;

    /**
     * Constructs a new StvnProjectSettings instance.
     */
    public StvnProjectSettings() {
    }

    /**
     * Serializable persistent state properties.
     */
    public static class State {
        /**
         * Constructs a new State instance with default settings.
         */
        public State() {
        }
        /** If true, renders inlay type hints in editor. */
        public boolean showTypeHints = true;
        /** Presentation mode for nominal type alias inlay hints. */
        public AliasExpansionMode aliasExpansionMode = AliasExpansionMode.FULL;
        /** If true, renders documentation on hover. */
        public boolean showHoverDocs = true;
        /** If true, inspects and warns on redundant tags. */
        public boolean enableRedundantTagInspection = true;
        /** If true, warns on type form discrepancies. */
        public boolean enableFormDiscrepancyInspection = true;
        /** If true, favors implied sum types during completion. */
        public boolean preferImpliedSumTypes = true;
        /** If true, displays a confirmation dialog before in-place canonicalization removes authoring constructs. */
        public boolean confirmDestructiveCanonicalization = true;
        /** If true, initializes {@code Scope: :type} in {@code STVN Namespace Dependencies} to direct references only. */
        public boolean defaultDirectTypeReferencesOnly = false;
        /** Maximum wall-clock budget in milliseconds for instantiated {@code :body} closure resolution ({@code [50, 30000]}). */
        public int bodyClosureTimeoutMs = DEFAULT_BODY_CLOSURE_TIMEOUT_MS;
        /** Transient in-memory test compatibility flag; superseded in XML persistence by {@link #confirmDestructiveCanonicalization}. */
        @Transient
        public boolean suppressCanonicalizationWarning = false;
    }

    private State myState = new State();

    /**
     * Returns the project-level StvnProjectSettings service instance.
     *
     * @param project the active IntelliJ project
     * @return settings component instance
     */
    public static StvnProjectSettings getInstance(Project project) {
        return project.getService(StvnProjectSettings.class);
    }

    /**
     * Clamps a candidate {@code :body} closure timeout in milliseconds into {@code [50, 30000]}.
     *
     * @param candidateMs raw timeout value in milliseconds
     * @return clamped timeout in milliseconds
     */
    public static int clampBodyClosureTimeoutMs(int candidateMs) {
        return Math.clamp(candidateMs, MIN_BODY_CLOSURE_TIMEOUT_MS, MAX_BODY_CLOSURE_TIMEOUT_MS);
    }

    @Override
    public State getState() {
        return myState;
    }

    @Override
    public void loadState(State state) {
        state.bodyClosureTimeoutMs = clampBodyClosureTimeoutMs(state.bodyClosureTimeoutMs);
        myState = state;
    }

    /**
     * Returns whether {@code STVN Namespace Dependencies} defaults {@code Scope: :type} to direct references only.
     *
     * @return {@code true} for Option B (direct {@code :type} references only); {@code false} for Option A (full closure)
     */
    public boolean isDefaultDirectTypeReferencesOnly() {
        return myState.defaultDirectTypeReferencesOnly;
    }

    /**
     * Sets whether {@code STVN Namespace Dependencies} defaults {@code Scope: :type} to direct references only.
     *
     * @param directOnly {@code true} to default to direct {@code :type} references only
     */
    public void setDefaultDirectTypeReferencesOnly(boolean directOnly) {
        myState.defaultDirectTypeReferencesOnly = directOnly;
    }

    /**
     * Returns the clamped wall-clock timeout in milliseconds for instantiated {@code :body} closure analysis.
     *
     * @return clamped timeout in {@code [50, 30000]} milliseconds
     */
    public int getBodyClosureTimeoutMs() {
        return clampBodyClosureTimeoutMs(myState.bodyClosureTimeoutMs);
    }

    /**
     * Updates the wall-clock timeout in milliseconds for instantiated {@code :body} closure analysis.
     *
     * @param timeoutMs candidate timeout in milliseconds (clamped to {@code [50, 30000]})
     */
    public void setBodyClosureTimeoutMs(int timeoutMs) {
        myState.bodyClosureTimeoutMs = clampBodyClosureTimeoutMs(timeoutMs);
    }
}
