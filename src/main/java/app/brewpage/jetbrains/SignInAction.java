package app.brewpage.jetbrains;

import app.brewpage.jetbrains.Account.State;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.project.DumbAware;
import org.jetbrains.annotations.NotNull;

/** Tools | Sign In to BrewPage: shown while signed out or after the sign-in ended. */
public final class SignInAction extends AnAction implements DumbAware {
    @Override
    public @NotNull ActionUpdateThread getActionUpdateThread() {
        return ActionUpdateThread.BGT;
    }

    @Override
    public void update(@NotNull AnActionEvent event) {
        State state = BrewPage.state();
        event.getPresentation().setEnabledAndVisible(state == State.SIGNED_OUT || state == State.ENDED);
    }

    @Override
    public void actionPerformed(@NotNull AnActionEvent event) {
        Notices.signIn(event.getProject());
    }
}
