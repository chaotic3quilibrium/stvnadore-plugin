package org.stvnadore.plugin.settings;

import com.intellij.credentialStore.CredentialAttributes;
import com.intellij.credentialStore.CredentialAttributesKt;
import com.intellij.credentialStore.Credentials;
import com.intellij.ide.passwordSafe.PasswordSafe;
import org.jspecify.annotations.NullMarked;

import java.util.Optional;
import java.util.Set;

/**
 * Tier 2 boundary service encapsulating IntelliJ Platform public OpenAPI {@link PasswordSafe}
 * storage for STVN Schema Registry Bearer credentials.
 * <p>
 * Credentials are keyed by {@code CredentialAttributesKt.generateServiceName("STVN Schema Registry", profileId)}
 * so zero Bearer tokens ever enter IDE or project XML configuration files.
 *
 * @since 2.1.0
 */
@NullMarked
public final class StvnRegistryCredentialStore {

    /** Canonical OS keyring service subsystem label for STVN Schema Registry tokens. */
    public static final String CREDENTIAL_SUBSYSTEM = "STVN Schema Registry";

    /**
     * Constructs a new {@link StvnRegistryCredentialStore} boundary facade.
     */
    public StvnRegistryCredentialStore() {
    }

    /**
     * Retrieves the trimmed Bearer token stored in {@link PasswordSafe} for {@code profileId}.
     *
     * @param profileId registry profile identifier
     * @return optional non-empty Bearer token
     */
    public Optional<String> getBearerToken(String profileId) {
        String cleanId = profileId.trim();
        if (cleanId.isEmpty()) {
            return Optional.empty();
        }
        String raw = PasswordSafe.getInstance().getPassword(attributesFor(cleanId));
        if (raw == null) {
            return Optional.empty();
        }
        String trimmed = raw.trim();
        return trimmed.isEmpty() ? Optional.empty() : Optional.of(trimmed);
    }

    /**
     * Persists or clears the Bearer token for {@code profileId} inside {@link PasswordSafe}.
     *
     * @param profileId   registry profile identifier
     * @param bearerToken optional Bearer token (empty or blank removes any stored credential)
     */
    public void setBearerToken(String profileId, Optional<String> bearerToken) {
        String cleanId = profileId.trim();
        if (cleanId.isEmpty()) {
            return;
        }
        CredentialAttributes attributes = attributesFor(cleanId);
        Optional<String> normalized = bearerToken.map(String::trim).filter(t -> !t.isEmpty());
        if (normalized.isPresent()) {
            PasswordSafe.getInstance().set(attributes, new Credentials(cleanId, normalized.get()));
        } else {
            PasswordSafe.getInstance().set(attributes, null);
        }
    }

    /**
     * Deletes any stored Bearer token for {@code profileId} from {@link PasswordSafe}.
     *
     * @param profileId registry profile identifier
     */
    public void deleteBearerToken(String profileId) {
        String cleanId = profileId.trim();
        if (!cleanId.isEmpty()) {
            PasswordSafe.getInstance().set(attributesFor(cleanId), null);
        }
    }

    /**
     * Purges orphaned {@link PasswordSafe} credentials for all deleted profile identifiers.
     *
     * @param deletedProfileIds identifiers of removed profiles absent from both IDE and Project scopes
     */
    public void purgeDeletedProfiles(Set<String> deletedProfileIds) {
        for (String deletedId : deletedProfileIds) {
            deleteBearerToken(deletedId);
        }
    }

    /**
     * Builds the public OpenAPI {@link CredentialAttributes} descriptor for {@code profileId}.
     *
     * @param profileId registry profile identifier
     * @return credential store attributes descriptor
     */
    public static CredentialAttributes attributesFor(String profileId) {
        return new CredentialAttributes(
            CredentialAttributesKt.generateServiceName(CREDENTIAL_SUBSYSTEM, profileId.trim())
        );
    }
}
