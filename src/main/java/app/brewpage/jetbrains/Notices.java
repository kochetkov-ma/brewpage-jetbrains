package app.brewpage.jetbrains;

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
    static final Duration SIGN_IN_TIMEOUT = Duration.ofMinutes(5);

    private Notices() { }

    static void published(Project project, Published page) {
        String title = switch (page.outcome()) {
            case CREATED -> "Published to BrewPage";
            case UPDATED -> "BrewPage page updated";
            case REPLACED -> "Published to a new BrewPage page";
            case ALREADY_PUBLISHED -> "Already on BrewPage";
        };
        String note = switch (page.outcome()) {
            case CREATED, UPDATED -> "";
            case REPLACED -> "The earlier page has expired or was deleted, so the link is new.<br>";
            case ALREADY_PUBLISHED -> "You published the same text before. This is that page.<br>";
        };
        Notification notice = create(title, note + StringUtil.escapeXmlEntities(page.link()) + expiry(page.expiresAt()), NotificationType.INFORMATION)
                .addAction(NotificationAction.createSimple("Copy link", () -> copy(page.link())))
                .addAction(NotificationAction.createSimple("Open", () -> BrowserUtil.browse(page.link())));
        if (page.manageUrl() != null) {
            notice.addAction(NotificationAction.createSimple("Copy private manage link", () -> copy(page.manageUrl())));
        }
        notice.notify(project);
    }

    static void failed(@Nullable Project project, PublishException failure, Runnable newPage) {
        Notification notice = create("Not published to BrewPage", StringUtil.escapeXmlEntities(failure.getMessage()), NotificationType.ERROR);
        switch (failure.fix) {
            case NONE -> { }
            case SIGN_IN -> notice.addAction(signIn(project, "Sign in again"));
            case SIGN_IN_OR_NEW_PAGE -> notice.addAction(signIn(project, "Sign in")).addAction(newPage(newPage));
            case NEW_PAGE -> notice.addAction(newPage(newPage));
        }
        notice.notify(project);
    }

    private static NotificationAction newPage(Runnable newPage) {
        return NotificationAction.createSimpleExpiring("Publish as a new page", newPage);
    }

    private static NotificationAction signIn(@Nullable Project project, String text) {
        return NotificationAction.createSimpleExpiring(text, () -> new Task.Backgroundable(project, "Waiting for BrewPage sign-in in the browser", true) {
            @Override
            public void run(@NotNull ProgressIndicator indicator) {
                try {
                    BrewPage.get().account.signIn(BrowserUtil::browse, indicator::isCanceled, SIGN_IN_TIMEOUT);
                    create("Signed in to BrewPage", "Publish again to continue.", NotificationType.INFORMATION).notify(project);
                } catch (PublishException e) {
                    create("Not signed in to BrewPage", StringUtil.escapeXmlEntities(e.getMessage()), NotificationType.ERROR).notify(project);
                } catch (CancellationException e) {
                    // The user pressed Cancel: nothing to say.
                }
            }
        }.queue());
    }

    private static Notification create(String title, String content, NotificationType type) {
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
