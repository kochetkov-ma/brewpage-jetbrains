package app.brewpage.jetbrains;

/** A failure whose message is shown to the user; it never carries a token or a manage link. */
final class PublishException extends Exception {
    /** What the notification offers next to the message. */
    enum Fix { NONE, SIGN_IN, SIGN_IN_OR_NEW_PAGE, NEW_PAGE }

    final Fix fix;

    PublishException(String message) {
        this(message, Fix.NONE);
    }

    PublishException(String message, Fix fix) {
        super(message);
        this.fix = fix;
    }
}
