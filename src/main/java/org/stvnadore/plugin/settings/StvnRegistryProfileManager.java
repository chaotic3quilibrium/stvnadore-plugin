package org.stvnadore.plugin.settings;

import com.intellij.openapi.project.Project;
import org.jspecify.annotations.NullMarked;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Project-scoped coordinator merging IDE-level ({@link StvnApplicationRegistries}),
 * VCS-shared project ({@link StvnProjectRegistries}), and developer-local workspace
 * ({@link StvnWorkspaceRegistryState}) STVN Schema Registry settings with
 * {@link StvnRegistryCredentialStore} credential lifecycle management.
 *
 * @since 2.1.0
 */
@NullMarked
public final class StvnRegistryProfileManager {

    private final Project project;
    private final StvnRegistryCredentialStore credentialStore;

    /**
     * Constructs a {@link StvnRegistryProfileManager} bound to {@code project}.
     *
     * @param project active IntelliJ project
     */
    public StvnRegistryProfileManager(Project project) {
        this.project = project;
        this.credentialStore = new StvnRegistryCredentialStore();
    }

    /**
     * Resolves the {@link StvnRegistryProfileManager} service for {@code project}.
     *
     * @param project active IntelliJ project
     * @return project profile manager instance
     */
    public static StvnRegistryProfileManager getInstance(Project project) {
        return project.getService(StvnRegistryProfileManager.class);
    }

    /**
     * Returns the {@link StvnRegistryCredentialStore} managing {@code PasswordSafe} Bearer tokens.
     *
     * @return credential store facade
     */
    public StvnRegistryCredentialStore credentialStore() {
        return credentialStore;
    }

    /**
     * Returns all persisted IDE-scoped profiles.
     *
     * @return immutable list of IDE profiles
     */
    public List<StvnRegistryProfile> getIdeProfiles() {
        return StvnApplicationRegistries.getInstance().getProfiles();
    }

    /**
     * Returns all persisted VCS-shared project profiles.
     *
     * @return immutable list of project profiles
     */
    public List<StvnRegistryProfile> getProjectProfiles() {
        return StvnProjectRegistries.getInstance(project).getProfiles();
    }

    /**
     * Returns the deterministically merged list of Project and IDE registry profiles.
     *
     * @return immutable merged profile list
     */
    public List<StvnRegistryProfile> getMergedProfiles() {
        return StvnRegistryProfileValidator.mergeProfiles(getProjectProfiles(), getIdeProfiles());
    }

    /**
     * Resolves the effective active {@link StvnRegistryProfile} for this project workspace.
     *
     * @return active registry profile, or empty when all profiles have been removed
     */
    public Optional<StvnRegistryProfile> resolveActiveProfile() {
        return StvnRegistryProfileValidator.resolveActiveProfile(
            getProjectProfiles(),
            getIdeProfiles(),
            StvnWorkspaceRegistryState.getInstance(project).getActiveProfileId()
        );
    }

    /**
     * Atomically applies updated IDE profiles, project profiles, workspace flags, and edited
     * {@code PasswordSafe} tokens while purging credentials for deleted profile identifiers.
     *
     * @param allProfiles               validated combined profile list partitioned by {@link StvnRegistryProfile#scope()}
     * @param selectedActiveProfileId   desired workspace active profile ID
     * @param localFastPublishOnClean201 Local Sandbox fast-publish preference
     * @param editedTokensByProfileId   map of profile IDs whose Bearer token was explicitly modified in the UI
     */
    public void applySettings(
        List<StvnRegistryProfile> allProfiles,
        String selectedActiveProfileId,
        boolean localFastPublishOnClean201,
        Map<String, Optional<String>> editedTokensByProfileId
    ) {
        Set<String> previousIds = new HashSet<>();
        for (StvnRegistryProfile prev : getIdeProfiles()) {
            previousIds.add(prev.id());
        }
        for (StvnRegistryProfile prev : getProjectProfiles()) {
            previousIds.add(prev.id());
        }

        List<StvnRegistryProfile> nextIde = new ArrayList<>();
        List<StvnRegistryProfile> nextProject = new ArrayList<>();
        Set<String> retainedLowerIds = new HashSet<>();

        for (StvnRegistryProfile profile : allProfiles) {
            retainedLowerIds.add(profile.id().toLowerCase(Locale.ROOT));
            if (profile.scope() == ProfileScope.PROJECT_SHARED) {
                nextProject.add(profile);
            } else {
                nextIde.add(profile);
            }
        }

        StvnApplicationRegistries.getInstance().setProfiles(nextIde);
        StvnProjectRegistries.getInstance(project).setProfiles(nextProject);

        StvnWorkspaceRegistryState workspaceState = StvnWorkspaceRegistryState.getInstance(project);
        workspaceState.setActiveProfileId(selectedActiveProfileId);
        workspaceState.setLocalFastPublishOnClean201(localFastPublishOnClean201);

        for (Map.Entry<String, Optional<String>> tokenEdit : editedTokensByProfileId.entrySet()) {
            String profileId = tokenEdit.getKey();
            if (retainedLowerIds.contains(profileId.toLowerCase(Locale.ROOT))) {
                credentialStore.setBearerToken(profileId, tokenEdit.getValue());
            }
        }

        Set<String> deletedIds = new HashSet<>();
        for (String prevId : previousIds) {
            if (!retainedLowerIds.contains(prevId.toLowerCase(Locale.ROOT))) {
                deletedIds.add(prevId);
            }
        }
        credentialStore.purgeDeletedProfiles(deletedIds);
    }
}
