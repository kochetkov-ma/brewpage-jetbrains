package app.brewpage.jetbrains;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import org.jetbrains.annotations.Nullable;

import javax.net.ssl.SSLHandshakeException;
import java.io.IOException;
import java.net.ConnectException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.stream.Collectors;

/** One blocking JSON request. Never call on the UI thread. */
final class Http {
    static final String JSON = "application/json";
    static final String FORM = "application/x-www-form-urlencoded";

    record Answer(int status, JsonObject body, HttpHeaders headers) {
        boolean ok() {
            return status >= 200 && status < 300;
        }

        /** The server's own words plus the wait time. */
        String error() {
            String message = text(body, "message");
            if (message == null && body.get("error") instanceof JsonObject error) message = text(error, "message");
            String said = message == null ? "BrewPage answered HTTP " + status + "." : message;
            String wait = text(body, "retryAfterSeconds");
            return said + retry(wait == null ? headers.firstValue("Retry-After").orElse(null) : wait);
        }
    }

    private final HttpClient client;
    private final String clientLabel;

    Http(HttpClient client, String version) {
        this.client = client;
        this.clientLabel = "jetbrains/" + version;
    }

    Answer send(String method, String url, String contentType, String body, Map<String, String> headers) throws PublishException {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(60))
                .header("Content-Type", contentType).header("Accept", "application/json, text/event-stream")
                .header("X-BrewPage-Client", clientLabel)
                .method(method, HttpRequest.BodyPublishers.ofString(body));
        headers.forEach(request::header);
        try {
            HttpResponse<String> response = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
            return new Answer(response.statusCode(), object(response.body()), response.headers());
        } catch (IOException e) {
            // With the IDE's proxy authenticator set, the JDK client fails on our 401 without WWW-Authenticate.
            if (String.valueOf(e.getMessage()).contains("WWW-Authenticate header missing")) {
                return new Answer(401, new JsonObject(), HttpHeaders.of(Map.of(), (name, value) -> true));
            }
            String message = "BrewPage did not answer. Check your connection and try again.";
            boolean unsent = e instanceof ConnectException || e instanceof HttpConnectTimeoutException || e instanceof SSLHandshakeException;
            throw unsent ? new PublishException(message) : new PublishException.LostAnswer(message);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PublishException("Stopped before BrewPage answered.");
        }
    }

    static String form(Map<String, String> fields) {
        return fields.entrySet().stream().map(field -> encode(field.getKey()) + "=" + encode(field.getValue()))
                .collect(Collectors.joining("&"));
    }

    static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    static JsonObject object(String json) {
        try {
            return JsonParser.parseString(json) instanceof JsonObject object ? object : new JsonObject();
        } catch (JsonParseException e) {
            return new JsonObject();
        }
    }

    static @Nullable String text(JsonObject object, String name) {
        JsonElement value = object.get(name);
        return value != null && value.isJsonPrimitive() ? value.getAsString() : null;
    }

    static String retry(@Nullable String seconds) {
        if (seconds == null || !seconds.matches("\\d{1,9}")) return "";
        long wait = Long.parseLong(seconds);
        return wait < 120 ? " Try again in " + wait + " s." : " Try again in " + (wait + 59) / 60 + " min.";
    }
}
