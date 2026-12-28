package app.brewpage.jetbrains;

import com.intellij.ide.BrowserUtil;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.options.Configurable;
import com.intellij.openapi.options.ConfigurationException;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.ProgressManager;
import com.intellij.openapi.progress.Task;
import com.intellij.ui.components.JBLabel;
import com.intellij.ui.components.JBPasswordField;
import com.intellij.util.ui.FormBuilder;
import org.jetbrains.annotations.NotNull;

import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JPanel;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.util.concurrent.CancellationException;

/** Settings | Tools | BrewPage: optional sign-in and the optional owner token. */
public final class SettingsPage implements Configurable {
    private interface Work {
        String run(ProgressIndicator indicator) throws PublishException;
    }

    private JPanel panel;
    private JBLabel status;
    private JButton signIn;
    private JButton signOut;
    private JBPasswordField token;
    private String savedToken;

    @Override
    public String getDisplayName() {
        return "BrewPage";
    }

    @Override
    public JComponent createComponent() {
        status = new JBLabel("Checking...");
        signIn = new JButton("Sign In...");
        signOut = new JButton("Sign Out");
        token = new JBPasswordField();
        signIn.addActionListener(event -> run("Waiting for sign-in in the browser", indicator -> {
            BrewPage.get().account.signIn(BrowserUtil::browse, indicator::isCanceled, Notices.SIGN_IN_TIMEOUT);
            return null;
        }));
        signOut.addActionListener(event -> run("Signing out of BrewPage", indicator -> BrewPage.get().account.signOut() ? null
                : "Signed out here. BrewPage did not answer, so also disconnect \"JetBrains IDE\" in your account on brewpage.app."));
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.LEADING, 0, 0));
        buttons.add(signIn);
        buttons.add(signOut);
        JPanel form = FormBuilder.createFormBuilder()
                .addLabeledComponent("Account:", status)
                .addComponentToRightColumn(buttons)
                .addTooltip("Optional. Publishing works without an account; signed in, new pages are kept in yours.")
                .addVerticalGap(8)
                .addLabeledComponent("Owner token:", token)
                .addTooltip("Optional, kept in the IDE's password store. Not used for new pages while you are signed in.")
                .getPanel();
        panel = new JPanel(new BorderLayout());
        panel.add(form, BorderLayout.NORTH);
        busy();
        return panel;
    }

    @Override
    public void reset() {
        savedToken = null;
        busy();
        ApplicationManager.getApplication().executeOnPooledThread(() -> load(null, true));
    }

    @Override
    public boolean isModified() {
        return savedToken != null && !savedToken.equals(typed());
    }

    @Override
    public void apply() throws ConfigurationException {
        String typed = typed();
        // A stray character would make the request header invalid.
        if (!typed.matches("[\\x21-\\x7e]*")) throw new ConfigurationException("The owner token cannot contain spaces or line breaks.");
        ProgressManager.getInstance().runProcessWithProgressSynchronously(
                () -> BrewPage.get().secrets.set(Secrets.OWNER_TOKEN, typed.isEmpty() ? null : typed), "Saving the Owner Token", false, null);
        savedToken = typed;
    }

    @Override
    public void disposeUIResources() {
        panel = null;
    }

    private String typed() {
        return new String(token.getPassword()).trim();
    }

    private void busy() {
        signIn.setVisible(false);
        signOut.setVisible(false);
        token.setEnabled(savedToken != null);
    }

    private void run(String title, Work work) {
        new Task.Modal(null, panel, title, true) {
            @Override
            public void run(@NotNull ProgressIndicator indicator) {
                indicator.setIndeterminate(true);
                String message;
                try {
                    message = work.run(indicator);
                } catch (PublishException e) {
                    message = e.getMessage();
                } catch (CancellationException e) {
                    message = null;
                }
                load(message, false);
            }
        }.queue();
    }

    /** Background thread: reads the store, then shows it. {@code message} replaces the usual status line. */
    private void load(String message, boolean withToken) {
        String shown = message;
        String stored = null;
        Account.State state = Account.State.SIGNED_OUT;
        try {
            state = BrewPage.get().account.state();
            if (withToken) stored = BrewPage.get().secrets.get(Secrets.OWNER_TOKEN);
        } catch (PublishException e) {
            shown = e.getMessage();
        }
        String text = shown != null ? shown : switch (state) {
            case SIGNED_OUT -> "Not signed in";
            case SIGNED_IN -> "Signed in";
            case ENDED -> "Your sign-in has ended. Sign in again, or sign out to publish without an account.";
        };
        boolean canSignIn = state != Account.State.SIGNED_IN;
        boolean canSignOut = state != Account.State.SIGNED_OUT;
        String tokenText = stored == null ? "" : stored;
        ApplicationManager.getApplication().invokeLater(() -> {
            if (panel == null) return;
            status.setText(text);
            signIn.setVisible(canSignIn);
            signOut.setVisible(canSignOut);
            if (withToken) {
                token.setText(tokenText);
                savedToken = tokenText;
                token.setEnabled(true);
            }
        }, ModalityState.any());
    }
}
