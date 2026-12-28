package app.brewpage.jetbrains;

import com.intellij.ide.plugins.cl.PluginAwareClassLoader;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.Service;
import com.intellij.util.net.JdkProxyProvider;
import com.intellij.util.net.ssl.CertificateManager;

import java.net.http.HttpClient;
import java.time.Duration;

/** One per IDE, shared by all project windows. First use on a background thread. */
@Service
final class BrewPage {
    final Account account;
    final Publisher publisher;

    BrewPage() {
        Secrets secrets = new Secrets.Ide();
        // Both properties exist only for tests against a local BrewPage.
        String origin = System.getProperty("brewpage.origin", "https://brewpage.app");
        String issuer = System.getProperty("brewpage.issuer", "https://account.brewpage.app");
        JdkProxyProvider proxy = JdkProxyProvider.getInstance();
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10))
                .proxy(proxy.getProxySelector()).authenticator(proxy.getAuthenticator())
                .sslContext(CertificateManager.getInstance().getSslContext()).build();
        String version = ((PluginAwareClassLoader) BrewPage.class.getClassLoader()).getPluginDescriptor().getVersion();
        Http http = new Http(client, version);
        account = new Account(http, secrets, origin, issuer);
        publisher = new Publisher(new BrewPageClient(http, origin), account, secrets);
    }

    static BrewPage get() {
        return ApplicationManager.getApplication().getService(BrewPage.class);
    }
}
