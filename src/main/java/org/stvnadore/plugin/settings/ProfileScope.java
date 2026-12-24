package org.stvnadore.plugin.settings;

import org.jspecify.annotations.NullMarked;

/**
 * Persistence scope of an STVN Schema Registry connection profile.
 *
 * @since 2.1.0
 */
@NullMarked
public enum ProfileScope {
    /**
     * Personal or organization-wide IDE profile stored inside IDE configuration
     * {@code stvnadore-registries.xml} (never committed to project version control).
     */
    IDE_APPLICATION("stvn.registry.settings.scope.ide"),

    /**
     * Team-shared project profile stored inside {@code .idea/stvnadore-registries.xml}
     * with zero secret fields (Bearer tokens remain in each developer's local {@code PasswordSafe}).
     */
    PROJECT_SHARED("stvn.registry.settings.scope.project");

    private final String bundleKey;

    ProfileScope(String bundleKey) {
        this.bundleKey = bundleKey;
    }

    /**
     * Returns the {@code StvnBundle} localization key describing this persistence scope.
     *
     * @return message bundle key
     */
    public String bundleKey() {
        return bundleKey;
    }
}
