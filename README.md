# Publish to BrewPage for JetBrains IDEs

Publish the open file or the selected text to [BrewPage](https://brewpage.app) as a web page and get a link to share. Works in IntelliJ IDEA and the other JetBrains IDEs, version 2026.2 or newer.

## What is sent, and where

- **Only when you run the action**, the plugin sends the text and the file name to `https://brewpage.app`. It sends unsaved edits too. There is no telemetry and no background request.
- **Only if you sign in**, the plugin also talks to `https://account.brewpage.app`: to connect the IDE (it is listed there as "JetBrains IDE"), to renew the sign-in when you publish, and to sign out. Signed in, new pages and changes to pages in your account go to `https://brewpage.app/mcp`.
- **Pages are unlisted**: they are not in the gallery or in search engines, but anyone with the link can open them. Do not publish secrets.
- **Pages expire.** The notification shows the date.
- Every request carries the label `X-BrewPage-Client: jetbrains/<version>`, which holds nothing personal.

[Privacy](https://brewpage.app/privacy) · [Terms](https://brewpage.app/terms)

## Use

Run **Publish to BrewPage** from the editor menu, the Project view or Find Action.

| You publish | You get |
|---|---|
| A file | A page. Publish the file again and the same page is updated, so the link stays |
| A file whose page has expired or was deleted | Page made without an account: a new page, and the notification says so. Page in your account: a message with the button **Publish as a new page** |
| A selection | A new page each time |

HTML (`.html`, `.htm`, `.xhtml`) and Markdown (`.md`, `.markdown`) become web pages. Any other text is shown as plain text. Images and other files next to the page are not uploaded. The limit is 5 MB.

While you are signed in, a new page with the same text as a page you already have may return that page; the notification says so.

The notification offers **Copy link** and **Open**. For a page made without an account it also offers **Copy private manage link**: with it you can edit, extend or delete the page. Whoever has that link can do the same.

A renamed or moved file counts as a new file. A new file with the same path as an earlier one updates the page of the earlier one.

## Sign in (optional)

You do not need an account. If you have one, choose **Tools | Sign In to BrewPage** (or use Find Action): your browser opens, you approve, and new pages are kept in your account.

- The plugin asks for permission to read and change your publications, nothing else.
- A page published before you signed in keeps updating with its own key. It is not moved to the account.
- If a page is in your account and you are signed out, the plugin asks you to sign in. It does not make a second page unless you choose that.
- If the sign-in ends, the plugin tells you and publishes nothing to your account or as a new page until you sign in again or choose **Tools | Sign Out of BrewPage**.
- **Sign Out of BrewPage** also ends the connection on BrewPage. If BrewPage does not answer, the plugin still signs out here and says so.

## Where private data is kept

The sign-in and each page's key are kept only in the IDE's password store (**Settings | Appearance & Behavior | System Settings | Passwords**). They are not written to project files, settings files or logs. If that store is set to forget passwords on restart, the plugin also forgets which page belongs to which file.

## Develop

Needs JDK 25.

```bash
./gradlew test          # local fake server, no network
./gradlew runIde        # clean sandbox IDE with the plugin
./gradlew verifyPlugin  # JetBrains Plugin Verifier, 2026.2.7 and 2026.3.2
./gradlew signPlugin    # needs .secrets/ and PRIVATE_KEY_PASSWORD
```

To test against another BrewPage server, start the sandbox IDE with the JVM options `-Dbrewpage.origin=...` and `-Dbrewpage.issuer=...`.

Questions: [info@brewpage.app](mailto:info@brewpage.app)

## Links

- [brewpage.app](https://brewpage.app): free hosting for HTML, Markdown, files and small sites
- [Templates](https://brewpage.app/templates): games, forms, polls and planners that save what visitors enter ([source code](https://github.com/kochetkov-ma/brewpage-templates))
- [All integrations](https://brewpage.app/integrations): AI clients over MCP, editors, CI, command line
- [API docs](https://kochetkov-ma.github.io/brewpage-openapi/), [help](https://brewpage.app/help)

## License

[MIT](LICENSE)

---

Also by the author: [Yasna](https://yasna.bot) - a personal AI assistant for work and family in Telegram and MAX.
