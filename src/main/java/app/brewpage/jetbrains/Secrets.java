package app.brewpage.jetbrains;

import com.intellij.credentialStore.CredentialAttributes;
import com.intellij.credentialStore.CredentialAttributesKt;
import com.intellij.credentialStore.Credentials;
import com.intellij.ide.passwordSafe.PasswordSafe;
import com.intellij.openapi.application.ApplicationManager;
import org.jetbrains.annotations.Nullable;

/** Everything private lives here and nowhere else. Never call on the UI thread. */
interface Secrets {
    @Nullable String get(String key) throws PublishException;

    void set(String key, @Nullable String value);

    /** The IDE's password store (Keychain, KeePass or memory, as the user chose). */
    final class Ide implements Secrets {
        @Override
        public @Nullable String get(String key) throws PublishException {
            Credentials found = PasswordSafe.getInstance().get(attributes(key));
            // A refused read must not look like "signed out".
            if (found != null && (found == CredentialAttributesKt.getACCESS_TO_KEY_CHAIN_DENIED()
                    || found == CredentialAttributesKt.getCANNOT_UNLOCK_KEYCHAIN())) {
                throw new PublishException("The IDE cannot read its password store. Unlock it or allow access, then try again.");
            }
            return found == null ? null : found.getPasswordAsString();
        }

        @Override
        public void set(String key, @Nullable String value) {
            PasswordSafe.getInstance().set(attributes(key), value == null ? null : new Credentials(key, value));
            // The IDE re-reads its KeePass file at any time and drops what it has not written there yet.
            ApplicationManager.getApplication().saveSettings();
        }

        private static CredentialAttributes attributes(String key) {
            // Last flag off: else the IDE remembers a refusal, and every retry prolongs it.
            return new CredentialAttributes(CredentialAttributesKt.generateServiceName("BrewPage", key), key, false, false);
        }
    }
}
