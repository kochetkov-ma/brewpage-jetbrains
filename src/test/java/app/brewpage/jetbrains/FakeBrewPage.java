package app.brewpage.jetbrains;

import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.Authenticator;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/** REST, MCP and authorization server in one, plus the browser that answers a sign-in. */
final class FakeBrewPage implements AutoCloseable {
    record Reply(int status, String body, Map<String, String> headers) {
        Reply(int status, String body) {
            this(status, body, Map.of());
        }
    }

    /** What the browser sends back; the defaults are an approved sign-in. */
    record Browser(String outcome, String state, String issuer) { }

    static final Browser APPROVES = new Browser("code=the-code", null, null);

    final List<String> calls = new CopyOnWriteArrayList<>();
    final Map<String, String> pages = new TreeMap<>();
    final Map<String, String> secrets = new ConcurrentHashMap<>();
    /** What each page request said about keeping the text unchanged. */
    final List<String> verbatim = new CopyOnWriteArrayList<>();
    /** One-off answers by "METHOD path"; status 0 = the answer is lost. */
    final Map<String, Reply> scripted = new ConcurrentHashMap<>();
    volatile String validAccess = "none";
    volatile String redirect;
    volatile Map<String, String> authorize;
    private final AtomicInteger created = new AtomicInteger();
    private final AtomicInteger issued = new AtomicInteger();
    private final HttpServer server;
    final String origin;
    final Account account;
    final Publisher publisher;
    final Secrets store = new Secrets() {
        @Override
        public String get(String key) {
            return secrets.get(key);
        }

        @Override
        public void set(String key, String value) {
            secrets.compute(key, (ignored, old) -> value);
        }
    };

    FakeBrewPage() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        server.createContext("/", this::answer);
        server.start();
        origin = "http://127.0.0.1:" + server.getAddress().getPort();
        // The IDE passes its proxy authenticator, which changes how the JDK client treats a 401.
        Http http = new Http(HttpClient.newBuilder().authenticator(new Authenticator() { }).build(), "1.0.0");
        account = new Account(http, store, origin, origin);
        publisher = new Publisher(new BrewPageClient(http, origin), account, store);
    }

    /** A session whose access token the server accepts for {@code seconds} more. */
    void signedIn(long seconds) {
        validAccess = "access-0";
        secrets.put(Account.SESSION, "{\"clientId\":\"client-1\",\"access\":\"access-0\",\"refresh\":\"refresh-0\",\"expiresAt\":"
                + (System.currentTimeMillis() + seconds * 1000) + "}");
    }

    Consumer<String> browser(Browser browser) {
        return url -> {
            authorize = form(URI.create(url).getRawQuery());
            redirect = authorize.get("redirect_uri");
            String state = browser.state() == null ? authorize.get("state") : browser.state();
            String issuer = browser.issuer() == null ? origin : browser.issuer();
            try (HttpClient client = HttpClient.newHttpClient()) {
                client.send(HttpRequest.newBuilder(URI.create(redirect + "?" + browser.outcome() + "&state=" + state + "&iss=" + Http.encode(issuer)))
                        .build(), HttpResponse.BodyHandlers.ofString());
            } catch (IOException | InterruptedException e) {
                throw new IllegalStateException(e);
            }
        };
    }

    void stop() {
        server.stop(0);
    }

    @Override
    public void close() {
        stop();
    }

    private void answer(HttpExchange exchange) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        String route = exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath();
        String bearer = exchange.getRequestHeaders().getFirst("Authorization");
        String owner = exchange.getRequestHeaders().getFirst("X-Owner-Token");
        Reply reply = scripted.remove(route);
        if (reply == null) {
            reply = switch (exchange.getRequestURI().getPath()) {
                case "/oauth2/register" -> new Reply(201, "{\"client_id\":\"client-new\"}");
                case "/oauth2/revoke" -> new Reply(200, "");
                case "/oauth2/token" -> tokens(form(body));
                case "/mcp" -> mcp(Http.object(body), bearer);
                default -> rest(exchange.getRequestURI(), exchange.getRequestMethod(), Http.object(body), owner);
            };
        }
        calls.add(route + " " + reply.status());
        if (reply.status() == 0) {
            exchange.close();
            return;
        }
        reply.headers().forEach(exchange.getResponseHeaders()::set);
        byte[] bytes = reply.body().getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(reply.status(), bytes.length == 0 ? -1 : bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private Reply rest(URI uri, String method, JsonObject body, String owner) {
        String path = uri.getPath();
        verbatim.add(uri.getQuery());
        String id = method.equals("POST") ? "page" + created.incrementAndGet() : path.substring(path.lastIndexOf('/') + 1);
        String token = owner == null ? "owner-" + id : owner;
        pages.put(id, token + ": " + Http.text(body, "content"));
        String secret = method.equals("POST") ? ",\"ownerToken\":\"" + token + "\",\"manageUrl\":\"" + origin + "/manage#k=key-" + id + "\"" : "";
        return new Reply(method.equals("POST") ? 201 : 200, receipt(id, secret));
    }

    private Reply mcp(JsonObject call, String bearer) {
        if (!("Bearer " + validAccess).equals(bearer)) {
            return new Reply(401, "{\"result\":{\"isError\":true}}", Map.of("WWW-Authenticate", "Bearer error=\"invalid_token\""));
        }
        JsonObject params = call.getAsJsonObject("params");
        JsonObject arguments = params.getAsJsonObject("arguments");
        verbatim.add("verbatim=" + Http.text(arguments, "verbatim"));
        String id = "publish".equals(Http.text(params, "name")) ? "page" + created.incrementAndGet() : Http.text(arguments, "id");
        pages.put(id, "account: " + Http.text(arguments, "content"));
        return new Reply(200, "{\"result\":{\"structuredContent\":" + receipt(id, ",\"existing\":false") + "}}");
    }

    private Reply tokens(Map<String, String> form) {
        boolean proven = "refresh_token".equals(form.get("grant_type")) || sha256(form.get("code_verifier")).equals(authorize.get("code_challenge"));
        int number = issued.incrementAndGet();
        validAccess = "access-" + number;
        return proven ? new Reply(200, "{\"access_token\":\"access-" + number + "\",\"refresh_token\":\"refresh-" + number + "\",\"expires_in\":600}")
                : new Reply(400, "{\"error\":\"invalid_grant\"}");
    }

    private String receipt(String id, String more) {
        return "{\"namespace\":\"my\",\"id\":\"" + id + "\",\"link\":\"https://" + id + ".test/\"" + more + "}";
    }

    private static Map<String, String> form(String encoded) {
        Map<String, String> fields = new TreeMap<>();
        for (String pair : encoded.split("&")) {
            String[] field = pair.split("=", 2);
            fields.put(field[0], URLDecoder.decode(field[1], StandardCharsets.UTF_8));
        }
        return fields;
    }

    private static String sha256(String value) {
        try {
            return Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.US_ASCII)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
