package app.brewpage.jetbrains;

import app.brewpage.jetbrains.Account.State;
import com.intellij.notification.NotificationType;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.Task;
import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.text.StringUtil;
import org.jetbrains.annotations.NotNull;

/** Tools | Sign Out of BrewPage: shown while signed in or after the sign-in ended. */
public final class SignOutAction extends AnAction implements DumbAware {
    @Override
    public @NotNull ActionUpdateThread getActionUpdateThread() {
        return ActionUpdateThread.BGT;
    }

    @Override
    public void update(@NotNull AnActionEvent event) {
        State state = BrewPage.state();
        event.getPresentation().setEnabledAndVisible(state == State.SIGNED_IN || state == State.ENDED);
    }

    @Override
    public void actionPerformed(@NotNull AnActionEvent event) {
        Project project = event.getProject();
        new Task.Backgroundable(project, "Signing out of BrewPage", false) {
            @Override
            public void run(@NotNull ProgressIndicator indicator) {
                try {
                    String text = BrewPage.get().account.signOut() ? "New pages are published without an account."
                            : "Signed out here. BrewPage did not answer, so also disconnect \"JetBrains IDE\" in your account on brewpage.app.";
                    Notices.create("Signed out of BrewPage", text, NotificationType.INFORMATION).notify(project);
                } catch (PublishException e) {
                    Notices.create("Not signed out of BrewPage", StringUtil.escapeXmlEntities(e.getMessage()), NotificationType.ERROR).notify(project);
                }
            }
        }.queue();
    }
}
