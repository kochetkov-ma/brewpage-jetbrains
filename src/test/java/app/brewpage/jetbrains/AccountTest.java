package app.brewpage.jetbrains;

import app.brewpage.jetbrains.FakeBrewPage.Browser;
import app.brewpage.jetbrains.FakeBrewPage.Reply;
import app.brewpage.jetbrains.PublishException.Fix;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.net.ConnectException;
import java.net.Socket;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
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
        assertEquals(Map.of(), server.secrets, "nothing stored");
        assertListenerClosed();
    }

    @ParameterizedTest(name = "cancelled {0}")
    @CsvSource({"true, java.util.concurrent.CancellationException", "false, app.brewpage.jetbrains.PublishException"})
    void silentBrowserEndsByCancelOrTimeout(boolean cancelled, Class<? extends Exception> expected) throws Exception {
        // WHEN
        assertThrows(expected, () -> server.account.signIn(url -> server.redirect = redirectOf(url), () -> cancelled, Duration.ofMillis(1)),
                "sign-in must stop");

        // THEN
        assertEquals(Map.of(), server.secrets, "nothing stored");
        assertListenerClosed();
    }

    @Test
    void newSignInQuietlyCancelsTheWaitingOne() throws Exception {
        // GIVEN
        CountDownLatch opened = new CountDownLatch(1);
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            Future<?> waiting = threads.submit(() -> {
                server.account.signIn(url -> opened.countDown(), () -> false, LONG);
                return null;
            });
            opened.await();

            // WHEN
            server.account.signIn(server.browser(FakeBrewPage.APPROVES), () -> false, LONG);

            // THEN
            ExecutionException ended = assertThrows(ExecutionException.class, waiting::get, "the waiting sign-in must stop");
            assertEquals(CancellationException.class, ended.getCause().getClass(), "stopped as cancelled, not as failed");
            assertEquals("access-1", server.account.session(null).access(), "the new sign-in is kept");
        }
    }

    @Test
    void expiredTokenIsRefreshedOnce() throws Exception {
        // GIVEN
        server.signedIn(0);

        // WHEN
        List<String> tokens = List.of(server.account.session(null).access(), server.account.session(null).access());

        // THEN
        assertEquals(List.of("access-1", "access-1"), tokens, "the new token is kept");
        assertEquals(List.of("POST /oauth2/token 200"), server.calls, "one refresh");
    }

    @ParameterizedTest(name = "{0} {1}")
    @CsvSource({"400, invalid_grant, SIGN_IN, false", "401, invalid_client, SIGN_IN, false", "503, busy, NONE, true", "400, invalid_request, NONE, true"})
    void onlyARefusedRefreshEndsTheSession(int status, String error, Fix fix, boolean kept) throws Exception {
        // GIVEN
        server.signedIn(0);
        server.scripted.put("POST /oauth2/token", new Reply(status, "{\"error\":\"" + error + "\"}"));
        Map<String, String> before = Map.copyOf(server.secrets);

        // WHEN
        PublishException failure = assertThrows(PublishException.class, () -> server.account.session(null), "no token must come back");

        // THEN
        assertEquals(List.of(fix, kept), List.of(failure.fix, before.equals(server.secrets)), "offer, session kept");
    }

    @ParameterizedTest(name = "server up: {0}")
    @CsvSource({"true", "false"})
    void signOutAlwaysClearsThisSide(boolean up) throws Exception {
        // GIVEN
        server.signedIn(600);
        Runnable prepare = up ? () -> { } : server::stop;
        prepare.run();

        // WHEN
        boolean told = server.account.signOut();

        // THEN
        assertEquals(List.of(up, Map.of()), List.of(told, server.secrets), "told the server, what is left");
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
