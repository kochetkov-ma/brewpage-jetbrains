package app.brewpage.jetbrains;

import app.brewpage.jetbrains.BrewPageClient.Doc;
import app.brewpage.jetbrains.BrewPageClient.Gone;
import app.brewpage.jetbrains.BrewPageClient.Page;
import app.brewpage.jetbrains.BrewPageClient.Receipt;
import app.brewpage.jetbrains.BrewPageClient.Unauthorized;
import app.brewpage.jetbrains.PublishException.Fix;
import com.google.gson.Gson;
import org.jetbrains.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Decides between a new page and an update, and between the account and no account. */
final class Publisher {
    enum Outcome { CREATED, UPDATED, REPLACED, ALREADY_PUBLISHED }

    record Published(String link, @Nullable String manageUrl, @Nullable String expiresAt, Outcome outcome) {
        @Override
        public String toString() {
            return outcome + " " + link;
        }
    }

    private interface Call {
        Receipt with(String accessToken) throws PublishException, Unauthorized, Gone;
    }

    private static final Gson GSON = new Gson();

    private final BrewPageClient client;
    private final Account account;
    private final Secrets secrets;
    private final Map<String, Object> locks = new ConcurrentHashMap<>();

    Publisher(BrewPageClient client, Account account, Secrets secrets) {
        this.client = client;
        this.account = account;
        this.secrets = secrets;
    }

    /** {@code file} null = always a new page (a selection); {@code newPage} forgets the page this file had. */
    Published publish(@Nullable String file, Doc doc, boolean newPage) throws PublishException {
        if (doc.content().isBlank()) throw new PublishException("There is nothing to publish: the text is empty.");
        if (file == null) return create(null, doc, Outcome.CREATED);
        String key = "page " + sha256(file);
        // Two quick clicks on one file must not make two pages.
        synchronized (locks.computeIfAbsent(key, ignored -> new Object())) {
            String stored = newPage ? null : secrets.get(key);
            if (stored == null) return create(key, doc, Outcome.CREATED);
            Page page = GSON.fromJson(stored, Page.class);
            try {
                return page.ownerToken() == null ? updateInAccount(key, page, doc) : saved(key, client.update(page, doc), null, Outcome.UPDATED);
            } catch (Gone e) {
                return create(key, doc, Outcome.REPLACED);
            }
        }
    }

    private Published updateInAccount(String key, Page page, Doc doc) throws PublishException, Gone {
        Account.Session session = account.session(null);
        if (session == null) {
            throw new PublishException("This file's page is in your BrewPage account. Sign in to update it.", Fix.SIGN_IN_OR_NEW_PAGE);
        }
        try {
            return saved(key, signedIn(session, token -> client.updateSignedIn(page, doc, token)), session.id(), Outcome.UPDATED);
        } catch (Gone e) {
            if (session.id().equals(page.session())) throw e;
            throw new PublishException("This file's page is not in the connected account. It expired, was deleted or belongs to another account.",
                    Fix.NEW_PAGE);
        }
    }

    private Published create(@Nullable String key, Doc doc, Outcome outcome) throws PublishException {
        Account.Session session = account.session(null);
        Receipt receipt;
        try {
            receipt = session == null ? client.create(doc, secrets.get(Secrets.OWNER_TOKEN))
                    : signedIn(session, token -> client.createSignedIn(doc, token));
        } catch (Gone e) {
            throw new PublishException("BrewPage did not create the page.");
        }
        if (receipt.existing()) {
            // That page may belong to another file: linking this file to it would overwrite the other's text later.
            if (key != null) secrets.set(key, null);
            return published(receipt, Outcome.ALREADY_PUBLISHED);
        }
        return saved(key, receipt, session == null ? null : session.id(), outcome);
    }

    private Receipt signedIn(Account.Session session, Call call) throws PublishException, Gone {
        try {
            return call.with(session.access());
        } catch (Unauthorized first) {
            Account.Session renewed = account.session(session.access());
            if (renewed == null) throw new PublishException("You signed out meanwhile. Nothing was published.");
            try {
                return call.with(renewed.access());
            } catch (Unauthorized second) {
                throw account.end(renewed);
            }
        }
    }

    private Published saved(@Nullable String key, Receipt receipt, @Nullable String session, Outcome outcome) {
        Page page = receipt.page();
        if (key != null) {
            secrets.set(key, GSON.toJson(new Page(page.namespace(), page.id(), page.link(), page.ownerToken(), page.manageUrl(), session)));
        }
        return published(receipt, outcome);
    }

    private static Published published(Receipt receipt, Outcome outcome) {
        return new Published(receipt.page().link(), receipt.page().manageUrl(), receipt.expiresAt(), outcome);
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
