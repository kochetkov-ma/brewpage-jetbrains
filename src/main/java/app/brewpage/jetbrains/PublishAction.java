package app.brewpage.jetbrains;

import app.brewpage.jetbrains.BrewPageClient.Doc;
import com.intellij.openapi.actionSystem.ActionUpdateThread;
import com.intellij.openapi.actionSystem.AnAction;
import com.intellij.openapi.actionSystem.AnActionEvent;
import com.intellij.openapi.actionSystem.CommonDataKeys;
import com.intellij.openapi.application.ReadAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.Task;
import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.vfs.VirtualFile;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;

/** Publishes the selection as a new page, or the file as its own page that later publishes update. */
public final class PublishAction extends AnAction implements DumbAware {
    private static final long MAX_BYTES = 5L * 1024 * 1024;

    @Override
    public @NotNull ActionUpdateThread getActionUpdateThread() {
        return ActionUpdateThread.BGT;
    }

    @Override
    public void update(@NotNull AnActionEvent event) {
        boolean selection = selection(event) != null;
        boolean usable = event.getProject() != null && (selection || textFile(event) != null);
        event.getPresentation().setText(selection ? "Publish Selection to BrewPage" : "Publish to BrewPage");
        event.getPresentation().setEnabled(usable);
        event.getPresentation().setVisible(usable || !event.isFromContextMenu());
    }

    @Override
    public void actionPerformed(@NotNull AnActionEvent event) {
        Project project = event.getProject();
        String selection = selection(event);
        VirtualFile file = event.getData(CommonDataKeys.VIRTUAL_FILE);
        if (project == null) return;
        if (selection != null) publish(project, null, new Doc(selection, filename(file), format(file)), false);
        else if (textFile(event) != null) publish(project, file, null, false);
    }

    /** {@code doc} null = read the whole {@code file}, unsaved edits included. */
    private static void publish(Project project, @Nullable VirtualFile file, @Nullable Doc doc, boolean newPage) {
        new Task.Backgroundable(project, "Publishing to BrewPage", false) {
            @Override
            public void run(@NotNull ProgressIndicator indicator) {
                indicator.setIndeterminate(true);
                try {
                    Doc sent = doc == null ? read(file) : doc;
                    // Files outside the disk (scratch buffers, diffs) have no stable address: always a new page.
                    String key = file != null && file.isInLocalFileSystem() ? file.getUrl() : null;
                    Notices.published(project, BrewPage.get().publisher.publish(key, sent, newPage));
                } catch (PublishException e) {
                    Notices.failed(project, e, () -> publish(project, file, doc, true));
                }
            }
        }.queue();
    }

    private static Doc read(VirtualFile file) throws PublishException {
        // The IDE loads only the start of a very large file, so stop before that.
        if (file.getLength() > MAX_BYTES) throw new PublishException("The file is larger than 5 MB, the limit for one page.");
        String text = ReadAction.computeBlocking(() -> {
            Document document = file.isValid() ? FileDocumentManager.getInstance().getDocument(file) : null;
            return document == null ? null : document.getText();
        });
        if (text == null) throw new PublishException("The IDE cannot read this file as text.");
        return new Doc(text, filename(file), format(file));
    }

    private static @Nullable String selection(AnActionEvent event) {
        Editor editor = event.getData(CommonDataKeys.EDITOR);
        String text = editor == null ? null : editor.getSelectionModel().getSelectedText(true);
        return text == null || text.isBlank() ? null : text;
    }

    private static @Nullable VirtualFile textFile(AnActionEvent event) {
        VirtualFile[] files = event.getData(CommonDataKeys.VIRTUAL_FILE_ARRAY);
        VirtualFile file = event.getData(CommonDataKeys.VIRTUAL_FILE);
        boolean single = files == null || files.length <= 1;
        return single && file != null && !file.isDirectory() && !file.getFileType().isBinary() ? file : null;
    }

    static String format(@Nullable VirtualFile file) {
        String extension = file == null || file.getExtension() == null ? "" : file.getExtension().toLowerCase(Locale.ROOT);
        return switch (extension) {
            case "html", "htm", "xhtml" -> "html";
            case "md", "markdown" -> "markdown";
            default -> "txt";
        };
    }

    private static String filename(@Nullable VirtualFile file) {
        return filename(file == null ? "selection.txt" : file.getName());
    }

    /** The server refuses separators, control characters, base names under 4 characters and names over 200. */
    static String filename(String name) {
        String clean = name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]+", "-");
        int dot = clean.lastIndexOf('.');
        // A dot far from the end belongs to the name.
        if (dot <= 0 || clean.length() - dot > 20) dot = clean.length();
        String base = clean.substring(0, dot);
        String extension = clean.substring(dot);
        if (base.length() < 4) base += "-brewpage";
        return base.substring(0, Math.min(base.length(), 200 - extension.length())) + extension;
    }
}
