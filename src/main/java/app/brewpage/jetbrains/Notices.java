package app.brewpage.jetbrains;

import app.brewpage.jetbrains.BrewPageClient.Page;
import app.brewpage.jetbrains.BrewPageClient.Receipt;
import app.brewpage.jetbrains.Publisher.Published;
import com.intellij.ide.BrowserUtil;
import com.intellij.notification.Notification;
import com.intellij.notification.NotificationAction;
import com.intellij.notification.NotificationGroupManager;
import com.intellij.notification.NotificationType;
import com.intellij.openapi.ide.CopyPasteManager;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.Task;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.text.StringUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.awt.datatransfer.StringSelection;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.concurrent.CancellationException;

/** Notifications and the sign-in started from them. The manage link is offered as a button, never shown as text. */
final class Notices {
    private Notices() { }

    static void published(Project project, Published published) {
        Receipt receipt = published.receipt();
        Page page = receipt.page();
        String title = switch (published.outcome()) {
            case CREATED -> "Published to BrewPage";
            case UPDATED -> "BrewPage page updated";
            case REPLACED -> "Published to a new BrewPage page";
            case ALREADY_PUBLISHED -> "Already on BrewPage";
        };
        String note = switch (published.outcome()) {
            case CREATED, UPDATED -> "";
            case REPLACED -> "The earlier page has expired or was deleted, so the link is new.<br>";
            case ALREADY_PUBLISHED -> "You published the same text before. This is that page. If you change the text and publish again, it gets a new page.<br>";
        };
        Notification notice = create(title, note + StringUtil.escapeXmlEntities(page.link()) + expiry(receipt.expiresAt()), NotificationType.INFORMATION)
                .addAction(NotificationAction.createSimple("Copy link", () -> copy(page.link())))
                .addAction(NotificationAction.createSimple("Open", () -> BrowserUtil.browse(page.link())));
        if (page.manageUrl() != null) {
            notice.addAction(NotificationAction.createSimple("Copy private manage link", () -> copy(page.manageUrl())));
        }
        notice.notify(project);
    }

    static void failed(@Nullable Project project, PublishException failure, Runnable newPage) {
        String title = failure.fix == PublishException.Fix.CHECK_FIRST ? "No answer from BrewPage" : "Not published to BrewPage";
        Notification notice = create(title, StringUtil.escapeXmlEntities(failure.getMessage()), NotificationType.ERROR);
        switch (failure.fix) {
            case NONE, CHECK_FIRST -> { }
            case SIGN_IN -> notice.addAction(signInButton(project, "Sign in again"));
            case SIGN_IN_OR_NEW_PAGE -> notice.addAction(signInButton(project, "Sign in")).addAction(newPage(newPage));
            case NEW_PAGE -> notice.addAction(newPage(newPage));
        }
        notice.notify(project);
    }

    private static NotificationAction newPage(Runnable newPage) {
        return NotificationAction.createSimpleExpiring("Publish as a new page", newPage);
    }

    private static NotificationAction signInButton(@Nullable Project project, String text) {
        return NotificationAction.createSimpleExpiring(text, () -> signIn(project));
    }

    static void signIn(@Nullable Project project) {
        new Task.Backgroundable(project, "Waiting for BrewPage sign-in in the browser", true) {
            @Override
            public void run(@NotNull ProgressIndicator indicator) {
                try {
                    BrewPage.get().account.signIn(BrowserUtil::browse, indicator::isCanceled, Duration.ofMinutes(5));
                    create("Signed in to BrewPage", "You can publish now. New pages are kept in your account.", NotificationType.INFORMATION).notify(project);
                } catch (PublishException e) {
                    create("Not signed in to BrewPage", StringUtil.escapeXmlEntities(e.getMessage()), NotificationType.ERROR).notify(project);
                } catch (CancellationException e) {
                    // The user pressed Cancel or started another sign-in: nothing to say.
                }
            }
        }.queue();
    }

    static Notification create(String title, String content, NotificationType type) {
        return NotificationGroupManager.getInstance().getNotificationGroup("BrewPage").createNotification(title, content, type);
    }

    private static void copy(String text) {
        CopyPasteManager.getInstance().setContents(new StringSelection(text));
    }

    private static String expiry(@Nullable String expiresAt) {
        if (expiresAt == null) return "";
        return "<br>Expires " + OffsetDateTime.parse(expiresAt).atZoneSameInstant(ZoneId.systemDefault())
                .format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM));
    }
}
