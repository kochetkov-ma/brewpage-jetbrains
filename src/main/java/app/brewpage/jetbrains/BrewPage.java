package app.brewpage.jetbrains;

import com.intellij.ide.plugins.PluginManagerCore;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.extensions.PluginId;
import com.intellij.util.net.JdkProxyProvider;
import com.intellij.util.net.ssl.CertificateManager;

import java.net.http.HttpClient;
import java.time.Duration;

/** One per IDE, shared by all project windows. First use on a background thread. */
@Service
final class BrewPage {
    final Secrets secrets = new Secrets.Ide();
    final Account account;
    final Publisher publisher;

    BrewPage() {
        // Both properties exist only for tests against a local BrewPage.
        String origin = System.getProperty("brewpage.origin", "https://brewpage.app");
        String issuer = System.getProperty("brewpage.issuer", "https://account.brewpage.app");
        JdkProxyProvider proxy = JdkProxyProvider.getInstance();
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
                .proxy(proxy.getProxySelector()).authenticator(proxy.getAuthenticator())
                .sslContext(CertificateManager.getInstance().getSslContext()).build();
        Http http = new Http(client, PluginManagerCore.getPlugin(PluginId.getId("app.brewpage.jetbrains")).getVersion());
        account = new Account(http, secrets, origin, issuer);
        publisher = new Publisher(new BrewPageClient(http, origin), account, secrets);
    }

    static BrewPage get() {
        return ApplicationManager.getApplication().getService(BrewPage.class);
    }
}
