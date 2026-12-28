package app.brewpage.jetbrains;

import app.brewpage.jetbrains.BrewPageClient.Doc;
import app.brewpage.jetbrains.FakeBrewPage.Reply;
import app.brewpage.jetbrains.PublishException.Fix;
import app.brewpage.jetbrains.Publisher.Outcome;
import app.brewpage.jetbrains.Publisher.Published;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PublisherTest {
    private static final String FILE = "file:///work/notes.md";
    private FakeBrewPage server;

    @BeforeEach
    void start() throws Exception {
        server = new FakeBrewPage();
    }

    @AfterEach
    void stop() {
        server.close();
    }

    @ParameterizedTest(name = "signed in: {0}")
    @CsvSource({"false, owner-page1: two", "true, account: two"})
    void sameFileUpdatesItsPage(boolean signedIn, String stored) throws Exception {
        // GIVEN
        signIn(signedIn);

        // WHEN
        Published first = publish(FILE, "one");
        Published second = publish(FILE, "two");

        // THEN
        assertEquals(List.of(Outcome.CREATED, Outcome.UPDATED, link(first)), List.of(first.outcome(), second.outcome(), link(second)),
                "outcomes and link");
        assertEquals(Map.of("page1", stored), server.pages, "one page with the last text");
        assertEquals(List.of("verbatim=true", "verbatim=true"), server.verbatim, "both requests keep the text unchanged");
    }

    @Test
    void selectionIsAlwaysANewPage() throws Exception {
        // WHEN
        publish(null, "one");
        publish(null, "two");

        // THEN
        assertEquals(Map.of("page1", "owner-page1: one", "page2", "owner-page2: two"), server.pages, "two pages");
    }

    @ParameterizedTest(name = "HTTP {0}")
    @CsvSource({"404", "410"})
    void expiredPageIsReplacedAndSaidSo(int status) throws Exception {
        // GIVEN
        publish(FILE, "one");
        server.scripted.put("PUT /api/html/my/page1", new Reply(status, "{\"message\":\"gone\"}"));

        // WHEN
        Published replaced = publish(FILE, "two");
        Published next = publish(FILE, "three");

        // THEN
        assertEquals(List.of(Outcome.REPLACED, Outcome.UPDATED, "https://page2.test/"), List.of(replaced.outcome(), next.outcome(), link(next)),
                "new page, then updates of it");
    }

    @ParameterizedTest(name = "{0} {1}")
    @CsvSource(delimiter = '|', nullValues = "-", value = {
            "429 | {\"message\":\"Too many pages.\",\"retryAfterSeconds\":90} | Too many pages. Try again in 90 s.",
            "429 | {\"message\":\"Too many pages.\",\"retryAfterSeconds\":3541} | Too many pages. Try again in 60 min.",
            "403 | {\"message\":\"Upload refused.\"} | Upload refused.",
            "502 | <html>bad gateway</html> | BrewPage answered HTTP 502."})
    void serverErrorIsShownInItsOwnWords(int status, String body, String message) {
        // GIVEN
        server.scripted.put("POST /api/html", new Reply(status, body));

        // WHEN
        PublishException failure = assertThrows(PublishException.class, () -> publish(FILE, "one"), "publish must fail");

        // THEN
        assertEquals(List.of(message, Fix.NONE, Map.of()), List.of(failure.getMessage(), failure.fix, server.secrets), "message, offer, nothing stored");
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
            "Failed to publish (429) {\\\"message\\\":\\\"Too many pages.\\\"}\\nRetry-After: 30 | Too many pages. Try again in 30 s. | NONE",
            "Failed to update (403) {\\\"code\\\":\\\"OWNER_AUTHORIZATION_FAILED\\\",\\\"message\\\":\\\"Not yours.\\\"} | Not yours. | NEW_PAGE",
            "Failed to update_publication (409) {\\\"message\\\":\\\"Content already exists\\\"} | Another page in your account already has this text. | NONE",
            "Failed to update_publication (409) {\\\"code\\\":\\\"OLD\\\",\\\"message\\\":\\\"Read-only.\\\"} | Read-only. | NONE",
            "Plain refusal. | Plain refusal. | NONE"})
    void toolErrorIsShownInItsOwnWords(String text, String message, Fix fix) {
        // GIVEN
        signIn(true);
        server.scripted.put("POST /mcp", new Reply(200, "{\"result\":{\"isError\":true,\"content\":[{\"type\":\"text\",\"text\":\"" + text + "\"}]}}"));

        // WHEN
        PublishException failure = assertThrows(PublishException.class, () -> publish(FILE, "one"), "publish must fail");

        // THEN
        assertEquals(List.of(message, fix), List.of(failure.getMessage(), failure.fix), "message and offer");
    }

    @ParameterizedTest(name = "signed in: {0}")
    @CsvSource({"false, POST /api/html, PUT /api/html/my/page1", "true, POST /mcp, POST /mcp"})
    void onlyALostAnswerToANewPageSaysMaybePublished(boolean signedIn, String createRoute, String updateRoute) throws Exception {
        // GIVEN
        signIn(signedIn);
        Reply lost = new Reply(0, "");

        // WHEN
        server.scripted.put(createRoute, lost);
        PublishException create = assertThrows(PublishException.class, () -> publish(FILE, "one"), "create must fail");
        publish(FILE, "one");
        server.scripted.put(updateRoute, lost);
        PublishException update = assertThrows(PublishException.class, () -> publish(FILE, "two"), "update must fail");

        // THEN
        assertEquals(List.of(Fix.CHECK_FIRST, "BrewPage did not answer. The page may have been published; trying again can make a second one.",
                        Fix.NONE, "BrewPage did not answer. Check your connection and try again."),
                List.of(create.fix, create.getMessage(), update.fix, update.getMessage()), "offers and messages");
    }

    @Test
    void emptyTextIsNotSent() {
        // WHEN
        PublishException failure = assertThrows(PublishException.class, () -> publish(FILE, " "), "publish must fail");

        // THEN
        assertEquals("There is nothing to publish: the text is empty.", failure.getMessage(), "message");
        assertEquals(List.of(), server.calls, "no request");
    }

    @Test
    void pageMadeSignedOutKeepsItsOwnKeyAfterSignIn() throws Exception {
        // GIVEN
        publish(FILE, "one");
        signIn(true);

        // WHEN
        Published updated = publish(FILE, "two");

        // THEN
        assertEquals(Outcome.UPDATED, updated.outcome(), "outcome");
        assertEquals(Map.of("page1", "owner-page1: two"), server.pages, "same page, same owner");
    }

    @Test
    void accountPageIsNotCopiedAfterSignOut() throws Exception {
        // GIVEN
        signIn(true);
        publish(FILE, "one");
        server.account.signOut();
        server.calls.clear();

        // WHEN
        PublishException failure = assertThrows(PublishException.class, () -> publish(FILE, "two"), "publish must stop");

        // THEN
        assertEquals(List.of(Fix.SIGN_IN_OR_NEW_PAGE, List.of()), List.of(failure.fix, server.calls), "offer and no request");
    }

    @Test
    void missingAccountPageIsNotReplacedSilently() throws Exception {
        // GIVEN
        signIn(true);
        publish(FILE, "one");
        server.scripted.put("POST /mcp", new Reply(200,
                "{\"result\":{\"structuredContent\":{\"done\":false,\"outcome\":\"not_found\"}}}"));

        // WHEN
        PublishException failure = assertThrows(PublishException.class, () -> publish(FILE, "two"), "publish must stop");

        // THEN
        assertEquals(List.of(Fix.NEW_PAGE, Map.of("page1", "account: one")), List.of(failure.fix, server.pages), "offer and no second page");
    }

    @Test
    void parallelPublishesAfterARevokedTokenRefreshOnce() throws Exception {
        // GIVEN
        signIn(true);
        server.validAccess = "rotated";
        List<Callable<Outcome>> work = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            String file = FILE + i;
            work.add(() -> publish(file, "text").outcome());
        }

        // WHEN
        List<Outcome> outcomes = new ArrayList<>();
        try (var threads = Executors.newVirtualThreadPerTaskExecutor()) {
            for (Future<Outcome> done : threads.invokeAll(work)) outcomes.add(done.get());
        }

        // THEN
        assertEquals(java.util.Collections.nCopies(8, Outcome.CREATED), outcomes, "every publish succeeds");
        assertEquals(List.of("POST /oauth2/token 200"), server.calls.stream().filter(call -> call.contains("token")).toList(), "one refresh");
    }

    @Test
    void endedSignInNeverPublishesWithoutTheAccount() {
        // GIVEN
        server.signedIn(0);
        server.scripted.put("POST /oauth2/token", new Reply(400, "{\"error\":\"invalid_grant\"}"));

        // WHEN
        PublishException first = assertThrows(PublishException.class, () -> publish(FILE, "one"), "first publish must stop");
        PublishException second = assertThrows(PublishException.class, () -> publish(null, "one"), "next publish must stop too");

        // THEN
        assertEquals(List.of(Fix.SIGN_IN, Fix.SIGN_IN, Map.of()), List.of(first.fix, second.fix, server.pages), "offers and no page");
    }

    @Test
    void fileIsNotTiedToAnotherFilesPage() throws Exception {
        // GIVEN
        signIn(true);
        server.scripted.put("POST /mcp", new Reply(200, "{\"result\":{\"structuredContent\":"
                + "{\"namespace\":\"my\",\"id\":\"other\",\"link\":\"https://other.test/\",\"existing\":true}}}"));

        // WHEN
        Published existing = publish(FILE, "same text");
        Published changed = publish(FILE, "new text");

        // THEN
        assertEquals(List.of(Outcome.ALREADY_PUBLISHED, Outcome.CREATED), List.of(existing.outcome(), changed.outcome()), "outcomes");
        assertEquals(Map.of("page1", "account: new text"), server.pages, "the other page is untouched");
    }

    @Test
    void privateValuesStayOutOfPrintedObjects() throws Exception {
        // GIVEN
        server.signedIn(600);

        // WHEN
        String session = server.account.session(null).toString();
        server.account.signOut();
        String published = publish(FILE, "one").toString();

        // THEN
        assertEquals(List.of("Session[client-1]",
                "Published[receipt=Receipt[page=Page[https://page1.test/], expiresAt=null, existing=false], outcome=CREATED]"), List.of(session, published), "printed forms");
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource({"a.md, a-brewpage.md", "notes.md, notes.md", "a:b?.txt, a-b-.txt", "Dockerfile, Dockerfile", ".env, .env"})
    void filenameFitsTheServerRule(String name, String expected) {
        assertEquals(expected, PublishAction.filename(name), "file name");
    }

    @Test
    void longFilenameIsCutTo200AndKeepsARealExtension() {
        // GIVEN
        String tail = "n".repeat(300);

        // WHEN
        List<String> names = List.of(PublishAction.filename(tail + ".md"), PublishAction.filename("v1." + tail));

        // THEN
        assertEquals(List.of("n".repeat(197) + ".md", "v1." + "n".repeat(197)), names, "file names");
    }

    private void signIn(boolean signedIn) {
        Runnable prepare = signedIn ? () -> server.signedIn(600) : () -> { };
        prepare.run();
    }

    private static String link(Published published) {
        return published.receipt().page().link();
    }

    private Published publish(String file, String content) throws PublishException {
        return server.publisher.publish(file, new Doc(content, "notes.md", "markdown"), false);
    }
}
