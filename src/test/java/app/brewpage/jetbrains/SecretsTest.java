package app.brewpage.jetbrains;

import com.intellij.credentialStore.EncryptionSpec;
import com.intellij.credentialStore.EncryptionType;
import com.intellij.credentialStore.keePass.KeePassCredentialStore;
import com.intellij.ide.passwordSafe.PasswordSafe;
import com.intellij.ide.passwordSafe.impl.PasswordSafeImpl;
import com.intellij.ide.plugins.PluginManagerCore;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ex.ApplicationManagerEx;
import com.intellij.openapi.components.impl.stores.ComponentStoreOwner;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.testFramework.ServiceContainerUtil;
import com.intellij.testFramework.TestApplicationManager;
import kotlin.coroutines.EmptyCoroutineContext;
import kotlinx.coroutines.BuildersKt;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class SecretsTest {
    private final Disposable end = Disposer.newDisposable();

    @BeforeEach
    void startIde() {
        TestApplicationManager.getInstance();
    }

    @AfterEach
    void restoreIde() {
        Disposer.dispose(end);
    }

    @Test
    void deletedSecretStaysDeletedWhenTheIdeReadsItsKeePassFileAgain(@TempDir Path temp) throws Exception {
        // GIVEN a secret saved by an earlier IDE run
        Path file = temp.toRealPath().resolve("c.kdbx");
        Secrets secrets = new Secrets.Ide();
        PasswordSafeImpl safe = new PasswordSafeImpl();
        safe.setCurrentProvider(new KeePassCredentialStore(file, file.resolveSibling("c.pwd")));
        useAsIdeStore(safe);
        secrets.set(Account.SESSION, "session");
        ((KeePassCredentialStore) safe.getCurrentProvider()).save(new EncryptionSpec(EncryptionType.BUILT_IN, null));
        safe.closeCurrentStore(false, true);
        safe.setCurrentProvider(new KeePassCredentialStore(file, file.resolveSibling("c.pwd")));
        assertEquals("session", secrets.get(Account.SESSION), "secret of the earlier run");

        // WHEN
        secrets.set(Account.SESSION, null);
        VirtualFile seen = LocalFileSystem.getInstance().findFileByNioFile(file);
        Files.setLastModifiedTime(file, FileTime.from(Instant.now().plusSeconds(60)));
        seen.refresh(false, false);

        // THEN
        assertNull(secrets.get(Account.SESSION), "the deleted secret must not come back");
    }

    /** The IDE saves only stores it registered itself. */
    private void useAsIdeStore(PasswordSafeImpl safe) throws Exception {
        var app = ApplicationManagerEx.getApplicationEx();
        ServiceContainerUtil.replaceService(app, PasswordSafe.class, safe, end);
        BuildersKt.runBlocking(EmptyCoroutineContext.INSTANCE, (scope, next) ->
                ((ComponentStoreOwner) app).getComponentStore().initComponent(safe, null, PluginManagerCore.CORE_ID, null, next));
        app.setSaveAllowed(true);
        Disposer.register(end, () -> app.setSaveAllowed(false));
    }
}
