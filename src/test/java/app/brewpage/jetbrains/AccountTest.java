package app.brewpage.jetbrains;

import app.brewpage.jetbrains.Account.State;
import app.brewpage.jetbrains.FakeBrewPage.Browser;
import app.brewpage.jetbrains.FakeBrewPage.Reply;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.net.ConnectException;
import java.net.Socket;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AccountTest {
    private static final Duration LONG = Duration.ofSeconds(20);
    private FakeBrewPage server;

    @BeforeEach
    void start() throws Exception {
        server = new FakeBrewPage();
    }

    @AfterEach
    void stop() {
        server.close();
    }

    @Test
    void approvedSignInAsksOnlyForPublicationsAndKeepsTheSession() throws Exception {
        // WHEN
        server.account.signIn(server.browser(FakeBrewPage.APPROVES), () -> false, LONG);

        // THEN
        Map<String, String> sent = server.authorize;
        assertEquals(List.of("client-new", "code", "S256", "publications:read publications:write", server.origin + "/mcp"),
                List.of(sent.get("client_id"), sent.get("response_type"), sent.get("code_challenge_method"), sent.get("scope"), sent.get("resource")),
                "authorize request");
        assertEquals(List.of("POST /oauth2/register 201", "POST /oauth2/token 200"), server.calls, "server calls");
        assertEquals("access-1", server.account.session(null).access(), "stored access token");
        assertListenerClosed();
    }

    @ParameterizedTest(name = "{0} {1} {2}")
    @CsvSource(nullValues = "-", value = {
            "error=access_denied, -, -, Sign-in was declined in the browser.",
            "error=temporarily_unavailable, -, -, BrewPage did not complete the sign-in. Try again.",
            "code=x, other, -, The browser answer did not belong to this sign-in. Nothing was connected; try again.",
            "code=x, -, https://evil.test, The browser answer did not belong to this sign-in. Nothing was connected; try again."})
    void refusedAnswerConnectsNothing(String outcome, String state, String issuer, String message) throws Exception {
        // WHEN
        PublishException failure = assertThrows(PublishException.class,
                () -> server.account.signIn(server.browser(new Browser(outcome, state, issuer)), () -> false, LONG), "sign-in must fail");

        // THEN
        assertEquals(message, failure.getMessage(), "message");
        assertEquals(List.of("POST /oauth2/register 201"), server.calls, "the code must not be exchanged");
        assertEquals(State.SIGNED_OUT, server.account.state(), "state");
        assertListenerClosed();
    }

    @ParameterizedTest(name = "cancelled {0}")
    @CsvSource({"true, java.util.concurrent.CancellationException", "false, app.brewpage.jetbrains.PublishException"})
    void silentBrowserEndsByCancelOrTimeout(boolean cancelled, Class<? extends Exception> expected) throws Exception {
        // WHEN
        assertThrows(expected, () -> server.account.signIn(url -> server.redirect = redirectOf(url), () -> cancelled, Duration.ofMillis(1)),
                "sign-in must stop");

        // THEN
        assertEquals(State.SIGNED_OUT, server.account.state(), "state");
        assertListenerClosed();
    }

    @ParameterizedTest(name = "server knows the client: {0}")
    @CsvSource({"200, client-1", "401, client-new"})
    void registersAgainOnlyWhenTheServerForgotTheClient(int status, String clientId) throws Exception {
        // GIVEN
        server.secrets.put(Account.CLIENT, "client-1");
        server.scripted.put("POST /oauth2/revoke", new Reply(status, "{\"error\":\"invalid_client\"}"));

        // WHEN
        server.account.signIn(server.browser(FakeBrewPage.APPROVES), () -> false, LONG);

        // THEN
        assertEquals(clientId, server.authorize.get("client_id"), "client id");
    }

    @Test
    void parallelUseOfAnExpiredTokenRefreshesOnce() throws Exception {
        // GIVEN
        server.signedIn("s", 0);
        List<Callable<String>> uses = new ArrayList<>();
        for (int i = 0; i < 16; i++) uses.add(() -> server.account.session(null).access());

        // WHEN
        List<String> tokens = new ArrayList<>();
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            for (Future<String> use : threads.invokeAll(uses)) tokens.add(use.get());
        }

        // THEN
        assertEquals(java.util.Collections.nCopies(16, "access-1"), tokens, "every caller gets the new token");
        assertEquals(List.of("POST /oauth2/token 200"), server.calls, "one refresh");
    }

    @ParameterizedTest(name = "{0} {1}")
    @CsvSource({"400, invalid_grant, ENDED", "401, invalid_client, ENDED", "503, busy, SIGNED_IN", "400, invalid_request, SIGNED_IN"})
    void onlyARefusedRefreshEndsTheSession(int status, String error, State expected) throws Exception {
        // GIVEN
        server.signedIn("s", 0);
        server.scripted.put("POST /oauth2/token", new Reply(status, "{\"error\":\"" + error + "\"}"));

        // WHEN
        assertThrows(PublishException.class, () -> server.account.session(null), "no token must come back");

        // THEN
        assertEquals(expected, server.account.state(), "state");
    }

    @ParameterizedTest(name = "server up: {0}")
    @CsvSource({"true", "false"})
    void signOutAlwaysClearsThisSide(boolean up) throws Exception {
        // GIVEN
        server.signedIn("s", 600);
        Runnable prepare = up ? () -> { } : server::stop;
        prepare.run();

        // WHEN
        boolean told = server.account.signOut();

        // THEN
        assertEquals(List.of(up, Map.of(Account.CLIENT, "client-1")), List.of(told, server.secrets), "told the server, what is left");
    }

    private static String redirectOf(String url) {
        String query = URI.create(url).getQuery();
        String after = query.substring(query.indexOf("redirect_uri=") + "redirect_uri=".length());
        return after.substring(0, after.indexOf('&'));
    }

    private void assertListenerClosed() {
        int port = URI.create(server.redirect).getPort();
        assertThrows(ConnectException.class, () -> new Socket("127.0.0.1", port).close(), "the local listener must be closed");
    }
}
