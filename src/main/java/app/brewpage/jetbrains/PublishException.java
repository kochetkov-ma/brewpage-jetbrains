package app.brewpage.jetbrains;

/** A failure whose message is shown to the user; it never carries a token or a manage link. */
class PublishException extends Exception {
    /** What the notification offers next to the message; CHECK_FIRST = nothing, the page may have been published. */
    enum Fix { NONE, SIGN_IN, SIGN_IN_OR_NEW_PAGE, NEW_PAGE, CHECK_FIRST }

    /** The request may have reached the server, its answer did not come back. */
    static final class LostAnswer extends PublishException {
        LostAnswer(String message) {
            super(message);
        }
    }

    final Fix fix;

    PublishException(String message) {
        this(message, Fix.NONE);
    }

    PublishException(String message, Fix fix) {
        super(message);
        this.fix = fix;
    }
}
