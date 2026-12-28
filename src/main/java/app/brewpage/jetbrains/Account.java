package app.brewpage.jetbrains;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpServer;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Optional BrewPage sign-in: OAuth code flow with PKCE in the system browser, tokens only in {@link Secrets}. */
final class Account {
    enum State { SIGNED_OUT, SIGNED_IN, ENDED }

    /** {@code access} is null once the server refused the refresh token: ended, but not signed out by the user. */
    record Session(String id, @Nullable String access, @Nullable String refresh, long expiresAt) {
        @Override
        public String toString() {
            return "Session[" + id + "]";
        }
    }

    static final String SESSION = "account session";
    static final String CLIENT = "account client";
    private static final String SCOPE = "publications:read publications:write";
    private static final Gson GSON = new Gson();
    private static final SecureRandom RANDOM = new SecureRandom();

    private final Http http;
    private final Secrets secrets;
    private final String origin;
    private final String issuer;

    Account(Http http, Secrets secrets, String origin, String issuer) {
        this.http = http;
        this.secrets = secrets;
        this.origin = origin;
        this.issuer = issuer;
    }

    State state() throws PublishException {
        Session session = load();
        return session == null ? State.SIGNED_OUT : session.access() == null ? State.ENDED : State.SIGNED_IN;
    }

    /** The live session, or null when signed out; refreshes a token that is expiring or was just {@code rejected}. */
    synchronized @Nullable Session session(@Nullable String rejected) throws PublishException {
        // Read every time: another JetBrains IDE may have rotated the tokens in the shared store.
        Session session = load();
        if (session == null) return null;
        if (session.access() == null) throw ended();
        if (!session.access().equals(rejected) && System.currentTimeMillis() < session.expiresAt() - 60_000) return session;
        Http.Answer answer = token(Map.of("grant_type", "refresh_token", "refresh_token", session.refresh(),
                "client_id", String.valueOf(secrets.get(CLIENT)), "resource", origin + "/mcp"));
        if (answer.ok()) return save(session.id(), answer);
        if (answer.status() == 401 || "invalid_grant".equals(Http.text(answer.body(), "error"))) throw end(session);
        throw new PublishException(answer.error());
    }

    /** Remembers that the sign-in is over, so nothing is published without the account by surprise. */
    synchronized PublishException end(Session session) throws PublishException {
        // A sign-out or a new sign-in made meanwhile stays.
        if (session.equals(load())) secrets.set(SESSION, GSON.toJson(new Session(session.id(), null, null, 0)));
        return ended();
    }

    /** Blocks until the browser answers, {@code cancelled} turns true or the time is over. */
    void signIn(Consumer<String> browser, BooleanSupplier cancelled, Duration timeout) throws PublishException {
        String clientId = clientId();
        String verifier = random();
        String state = random();
        CompletableFuture<Map<String, String>> answered = new CompletableFuture<>();
        HttpServer listener = listen(answered);
        String redirect = "http://127.0.0.1:" + listener.getAddress().getPort() + "/callback";
        Map<String, String> answer;
        try {
            Map<String, String> query = new LinkedHashMap<>();
            query.put("response_type", "code");
            query.put("client_id", clientId);
            query.put("redirect_uri", redirect);
            query.put("scope", SCOPE);
            query.put("state", state);
            query.put("code_challenge", challenge(verifier));
            query.put("code_challenge_method", "S256");
            query.put("resource", origin + "/mcp");
            browser.accept(issuer + "/oauth2/authorize?" + Http.form(query));
            answer = await(answered, cancelled, timeout);
        } finally {
            listener.stop(0);
        }
        if (!state.equals(answer.get("state")) || !issuer.equals(answer.get("iss"))) {
            throw new PublishException("The browser answer did not belong to this sign-in. Nothing was connected; try again.");
        }
        if ("access_denied".equals(answer.get("error"))) throw new PublishException("Sign-in was declined in the browser.");
        if (answer.get("code") == null) throw new PublishException("BrewPage did not complete the sign-in. Try again.");
        Http.Answer tokens = token(Map.of("grant_type", "authorization_code", "code", answer.get("code"),
                "redirect_uri", redirect, "client_id", clientId, "code_verifier", verifier, "resource", origin + "/mcp"));
        if (!tokens.ok()) throw new PublishException("BrewPage did not complete the sign-in. " + tokens.error());
        synchronized (this) {
            Session previous = load();
            save(UUID.randomUUID().toString(), tokens);
            if (previous != null && previous.refresh() != null) revoke(previous.refresh());
        }
    }

    /** Always signs out here; false = the server could not be told, so the connection there is still open. */
    synchronized boolean signOut() throws PublishException {
        Session session = load();
        try {
            return session == null || session.refresh() == null || revoke(session.refresh());
        } finally {
            secrets.set(SESSION, null);
        }
    }

    private static PublishException ended() {
        return new PublishException("Your BrewPage sign-in has ended. Nothing was published.", PublishException.Fix.SIGN_IN);
    }

    private @Nullable Session load() throws PublishException {
        String stored = secrets.get(SESSION);
        return stored == null ? null : GSON.fromJson(stored, Session.class);
    }

    private Session save(String id, Http.Answer answer) throws PublishException {
        String access = Http.text(answer.body(), "access_token");
        String refresh = Http.text(answer.body(), "refresh_token");
        String seconds = Http.text(answer.body(), "expires_in");
        if (access == null || refresh == null || seconds == null) throw new PublishException("BrewPage did not complete the sign-in.");
        Session session = new Session(id, access, refresh, System.currentTimeMillis() + Long.parseLong(seconds) * 1000);
        secrets.set(SESSION, GSON.toJson(session));
        return session;
    }

    private Http.Answer token(Map<String, String> fields) throws PublishException {
        return http.send("POST", issuer + "/oauth2/token", Http.FORM, Http.form(fields), Map.of());
    }

    private boolean revoke(String token) throws PublishException {
        try {
            return revokeAnswer(token, String.valueOf(secrets.get(CLIENT))).ok();
        } catch (PublishException e) {
            return false;
        }
    }

    private Http.Answer revokeAnswer(String token, String clientId) throws PublishException {
        return http.send("POST", issuer + "/oauth2/revoke", Http.FORM,
                Http.form(Map.of("token", token, "token_type_hint", "refresh_token", "client_id", clientId)), Map.of());
    }

    /** Registers once. The server drops an unused client after a day, so a stored id is checked with a harmless revoke. */
    private synchronized String clientId() throws PublishException {
        String stored = secrets.get(CLIENT);
        if (stored != null && revokeAnswer("none", stored).status() != 401) return stored;
        JsonArray redirects = new JsonArray();
        redirects.add("http://127.0.0.1/callback");
        JsonObject body = new JsonObject();
        body.addProperty("client_name", "JetBrains IDE");
        body.add("redirect_uris", redirects);
        body.addProperty("token_endpoint_auth_method", "none");
        Http.Answer answer = http.send("POST", issuer + "/oauth2/register", Http.JSON, body.toString(), Map.of());
        String clientId = Http.text(answer.body(), "client_id");
        if (!answer.ok() || clientId == null) throw new PublishException(answer.error());
        secrets.set(CLIENT, clientId);
        return clientId;
    }

    private static HttpServer listen(CompletableFuture<Map<String, String>> answered) throws PublishException {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", exchange -> {
                boolean callback = exchange.getRequestURI().getPath().equals("/callback");
                byte[] page = (callback ? "You can close this tab and return to your IDE." : "Not found").getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "text/plain; charset=utf-8");
                exchange.sendResponseHeaders(callback ? 200 : 404, page.length);
                exchange.getResponseBody().write(page);
                exchange.close();
                if (callback) answered.complete(query(exchange.getRequestURI().getRawQuery()));
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new PublishException("The IDE could not open a local port for the sign-in answer.");
        }
    }

    private static Map<String, String> await(CompletableFuture<Map<String, String>> answered, BooleanSupplier cancelled, Duration timeout)
            throws PublishException {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (true) {
            if (cancelled.getAsBoolean()) throw new CancellationException();
            try {
                return answered.get(100, TimeUnit.MILLISECONDS);
            } catch (TimeoutException e) {
                if (System.nanoTime() > deadline) throw new PublishException("Sign-in timed out. Try again when you are ready.");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new CancellationException();
            } catch (ExecutionException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    private static Map<String, String> query(@Nullable String raw) {
        Map<String, String> values = new HashMap<>();
        for (String pair : raw == null ? new String[0] : raw.split("&")) {
            int equals = pair.indexOf('=');
            if (equals > 0) values.put(pair.substring(0, equals), URLDecoder.decode(pair.substring(equals + 1), StandardCharsets.UTF_8));
        }
        return values;
    }

    private static String random() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String challenge(String verifier) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
