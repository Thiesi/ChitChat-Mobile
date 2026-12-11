# Sign in with another service

Google, Twitch or an installation's own central login (ChitChat `docs/api/native-auth.md`, read at v3.10.0 and v3.23.0).
The person signs in to the service in their own browser. The app never sees that password, and nothing of the browser's
cookies reaches the app.

- **When it's offered.** Only with an actual `capabilities.native_auth_handoff: true`, and then one "Continue with
  {label}" per entry of `sign_in_providers`, in the server's order and with its names. Without it the form says that
  signing in with another service isn't available on this server yet. The server must also trust the app's package
  (`NATIVE_ANDROID_APPS`); when it doesn't, one line says so and passwords keep working at once.
- **One attempt** (`BrowserAttempt`) holds a random state and PKCE verifier in the runtime's memory. `native-auth/start.php`
  returns the page to open. It must be `/native-auth.php` on the chosen server's own HTTPS origin, or the app won't open it.
  It opens in the person's browser, as a tab over the app where the browser can.
- **The way back** is `<application id>:/native-auth/callback`, handled by `BrowserReturnActivity` (no UI, the only
  exported handler of that address). Any app can call it, so it only counts with exactly one well-formed code, transaction
  and state that match the waiting attempt. It never chooses a server. `PendingBrowserReturn` holds it in memory until the
  session has been read.
- **One exchange**, never sent twice. A lost answer may have signed in, so one session read settles it: signed in, a
  username still to choose, or "The sign-in didn't finish."
- **Someone new** gets the Create form without a password: `oidc/register.php` with the same check, birth date and rules
  version. The account has no password and no recovery key. Back tells the server to drop the sign-up.
- **Restore** works the same way from the restore form, and two-step sign-in continues on the existing code screen.
- **Android may close the app** while the browser is in front. The secrets are gone with it, so the app says that the
  sign-in didn't finish and offers it again. Nothing is kept on disk for this.

Not here: connecting and disconnecting a service, setting a first password, confirming an action with a service, and
importing its picture.

**Delivery.** The protocol and session part comes first, with nothing on screen yet; the buttons, the waiting page, the
username form and the way back into the app follow.

Evidence: `SessionRepositoryTest` (from `aBrowserSignInNeedsTheServersOffer`) and `BrowserReturnTest`. No server is
configured for the app yet, so this hasn't run against a real one.
