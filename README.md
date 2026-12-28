# Publish to BrewPage for JetBrains IDEs

Publish the open file or the selected text to [BrewPage](https://brewpage.app) as a web page and get a link to share. Works in IntelliJ IDEA and the other JetBrains IDEs, version 2026.2 or newer.

## What is sent, and where

- **Only when you run the action**, the plugin sends the text and the file name to `https://brewpage.app`. It sends unsaved edits too. There is no telemetry and no background request.
- **Pages are unlisted**: they are not in the gallery or in search engines, but anyone with the link can open them. Do not publish secrets.
- **Pages expire.** The notification shows the date.
- Every request carries the label `X-BrewPage-Client: jetbrains/<version>`, which holds nothing personal.

[Privacy](https://brewpage.app/privacy) · [Terms](https://brewpage.app/terms)

## Use

Run **Publish to BrewPage** from the editor menu, the Project view or Find Action.

| You publish | You get |
|---|---|
| A file | A page. Publish the file again and the same page is updated, so the link stays |
| A file whose page has expired | A new page; the notification says so |
| A selection | A new page each time. Text identical to a page you published in the last day may return that page |

HTML (`.html`, `.htm`, `.xhtml`) and Markdown (`.md`, `.markdown`) become web pages. Any other text is shown as plain text. Images and other files next to the page are not uploaded. The limit is 5 MB.

The notification offers **Copy link** and **Open**. For a page made without an account it also offers **Copy private manage link**: with it you can edit, extend or delete the page. Whoever has that link can do the same.

A renamed or moved file counts as a new file.

## Sign in (optional)

You do not need an account. If you have one, open **Settings | Tools | BrewPage** and choose **Sign In**: your browser opens, you approve, and new pages are kept in your account.

- The plugin asks for permission to read and change your publications, nothing else.
- A page published before you signed in keeps updating with its own key. It is not moved to the account.
- If a page is in your account and you are signed out, the plugin asks you to sign in. It does not make a second page unless you choose that.
- If the sign-in ends, the plugin tells you and publishes nothing until you sign in again or sign out.
- **Sign Out** also ends the connection on BrewPage. If BrewPage does not answer, the plugin still signs out here and says so.

Without signing in you can set an **owner token** on the same page, so that new pages belong to that token. It is not used for new pages while you are signed in.

## Where private data is kept

The sign-in, the owner token and each page's key are kept only in the IDE's password store (**Settings | Appearance & Behavior | System Settings | Passwords**). They are not written to project files, settings files or logs. If that store is set to forget passwords on restart, the plugin also forgets which page belongs to which file.

## Develop

Needs JDK 25.

```bash
./gradlew test          # local fake server, no network
./gradlew runIde        # clean sandbox IDE with the plugin
./gradlew verifyPlugin  # JetBrains Plugin Verifier, 2026.2.7 and 2026.3.2
./gradlew signPlugin    # needs .secrets/ and PRIVATE_KEY_PASSWORD
```

To test against another BrewPage server, start the sandbox IDE with the JVM options `-Dbrewpage.origin=...` and `-Dbrewpage.issuer=...`.

A tag `vX.Y.Z` that matches the version in `build.gradle.kts` builds, verifies and signs the plugin and makes a GitHub release. It goes to the Marketplace only when the repository variable `MARKETPLACE_PUBLISH` is `true`; the first upload is done by hand on the website.

Release secrets: `CERTIFICATE_CHAIN`, `PRIVATE_KEY`, `PRIVATE_KEY_PASSWORD`, `PUBLISH_TOKEN`.

Questions: [info@brewpage.app](mailto:info@brewpage.app)

## License

[MIT](LICENSE)
