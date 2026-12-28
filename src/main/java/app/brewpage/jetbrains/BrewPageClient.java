package app.brewpage.jetbrains;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Create and update a page: REST without an account, the MCP endpoint with one (account tokens work only there). */
final class BrewPageClient {
    /** What is sent: the text, its file name and html, markdown or txt. */
    record Doc(String content, String filename, String format) { }

    /** Where a page lives and what may update it; {@code ownerToken} is null for a page made while signed in. */
    record Page(String namespace, String id, String link, @Nullable String ownerToken, @Nullable String manageUrl) {
        @Override
        public String toString() {
            return "Page[" + link + "]";
        }
    }

    /** A saved page; {@code existing} = the server answered with an earlier page holding the same text. */
    record Receipt(Page page, @Nullable String expiresAt, boolean existing) { }

    /** The page to update is no longer there. */
    static final class Gone extends Exception { }

    /** The access token was refused before anything was written. */
    static final class Unauthorized extends Exception { }

    private static final Pattern TOOL_FAILURE = Pattern.compile("^Failed to [^(]*\\((\\d{3})\\)(?: (\\{.*}))?");
    private static final Pattern TOOL_WAIT = Pattern.compile("(?m)^Retry-After: (\\d+)$");

    private final Http http;
    private final String origin;

    BrewPageClient(Http http, String origin) {
        this.http = http;
        this.origin = origin;
    }

    Receipt create(Doc doc) throws PublishException {
        JsonObject body = body(doc);
        body.addProperty("filename", doc.filename());
        Http.Answer answer;
        try {
            answer = http.send("POST", origin + "/api/html?verbatim=true", Http.JSON, body.toString(), Map.of());
        } catch (PublishException.LostAnswer e) {
            throw maybePublished();
        }
        if (!answer.ok()) throw new PublishException(answer.error());
        return receipt(answer.body(), Http.text(answer.body(), "ownerToken"), Http.text(answer.body(), "manageUrl"), false);
    }

    Receipt update(Page page, Doc doc) throws PublishException, Gone {
        String url = origin + "/api/html/" + Http.encode(page.namespace()) + "/" + Http.encode(page.id()) + "?verbatim=true";
        Http.Answer answer = http.send("PUT", url, Http.JSON, body(doc).toString(), Map.of("X-Owner-Token", page.ownerToken()));
        if (answer.status() == 404 || answer.status() == 410) throw new Gone();
        if (!answer.ok()) throw new PublishException(answer.error(), fix(answer.body()));
        return receipt(answer.body(), page.ownerToken(), page.manageUrl(), false);
    }

    Receipt createSignedIn(Doc doc, String accessToken) throws PublishException, Unauthorized {
        JsonObject arguments = body(doc);
        arguments.addProperty("filename", doc.filename());
        arguments.addProperty("requireAccount", true);
        try {
            return callTool("publish", arguments, accessToken);
        } catch (Gone e) {
            throw new PublishException("BrewPage did not create the page.");
        } catch (PublishException.LostAnswer e) {
            throw maybePublished();
        }
    }

    private static PublishException maybePublished() {
        return new PublishException("BrewPage did not answer. The page may have been published; trying again can make a second one.",
                PublishException.Fix.CHECK_FIRST);
    }

    Receipt updateSignedIn(Page page, Doc doc, String accessToken) throws PublishException, Unauthorized, Gone {
        JsonObject arguments = body(doc);
        arguments.addProperty("kind", "html");
        arguments.addProperty("namespace", page.namespace());
        arguments.addProperty("id", page.id());
        return callTool("update_publication", arguments, accessToken);
    }

    private Receipt callTool(String tool, JsonObject arguments, String accessToken) throws PublishException, Unauthorized, Gone {
        arguments.addProperty("verbatim", true);
        JsonObject params = new JsonObject();
        params.addProperty("name", tool);
        params.add("arguments", arguments);
        JsonObject call = new JsonObject();
        call.addProperty("jsonrpc", "2.0");
        call.addProperty("id", 1);
        call.addProperty("method", "tools/call");
        call.add("params", params);
        Http.Answer answer = http.send("POST", origin + "/mcp", Http.JSON, call.toString(),
                Map.of("Authorization", "Bearer " + accessToken, "MCP-Protocol-Version", "2025-06-18"));
        if (answer.status() == 401) throw new Unauthorized();
        if (!(answer.body().get("result") instanceof JsonObject result)) throw new PublishException(answer.error());
        JsonObject data = result.get("structuredContent") instanceof JsonObject content ? content : new JsonObject();
        if (Http.text(data, "link") != null) return receipt(data, null, null, "true".equals(Http.text(data, "existing")));
        if ("not_found".equals(Http.text(data, "outcome"))) throw new Gone();
        throw toolFailure(result, answer.status());
    }

    private static PublishException toolFailure(JsonObject result, int httpStatus) throws Gone {
        String said = result.get("content") instanceof JsonArray content && !content.isEmpty()
                && content.get(0) instanceof JsonObject first ? Http.text(first, "text") : null;
        if (said == null) return new PublishException("BrewPage did not confirm the page.");
        if (httpStatus == 403) return new PublishException(said, PublishException.Fix.SIGN_IN);
        Matcher failure = TOOL_FAILURE.matcher(said);
        if (!failure.find()) return new PublishException(said);
        if (failure.group(1).equals("410")) throw new Gone();
        JsonObject details = failure.group(2) == null ? new JsonObject() : Http.object(failure.group(2));
        String message = Http.text(details, "message");
        // A 409 with a code means something else.
        if (failure.group(1).equals("409") && Http.text(details, "code") == null) message = "Another page in your account already has this text.";
        Matcher wait = TOOL_WAIT.matcher(said);
        return new PublishException((message == null ? "BrewPage answered HTTP " + failure.group(1) + "." : message)
                + Http.retry(wait.find() ? wait.group(1) : null), fix(details));
    }

    /** Only a lost right to the page offers a new page; refused content does not. */
    private static PublishException.Fix fix(JsonObject error) {
        String code = Http.text(error, "code");
        return code != null && code.startsWith("OWNER_") ? PublishException.Fix.NEW_PAGE : PublishException.Fix.NONE;
    }

    private static JsonObject body(Doc doc) {
        JsonObject body = new JsonObject();
        body.addProperty("content", doc.content());
        body.addProperty("format", doc.format());
        return body;
    }

    private static Receipt receipt(JsonObject body, @Nullable String ownerToken, @Nullable String manageUrl, boolean existing)
            throws PublishException {
        String namespace = Http.text(body, "namespace");
        String id = Http.text(body, "id");
        String link = Http.text(body, "link");
        if (namespace == null || id == null || link == null) throw new PublishException("BrewPage answered without a link.");
        return new Receipt(new Page(namespace, id, link, ownerToken, manageUrl), Http.text(body, "expiresAt"), existing);
    }
}
