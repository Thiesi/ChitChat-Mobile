# Sign-in methods

You → Account → **Sign-in methods**: the services an account signs in with, its password, and what else can be connected
(ChitChat `docs/api/account.md` "Sign-in methods" and `docs/api/native-auth.md`, read at v3.10.0). It builds on
[signing in with another service](browser-sign-in.md).

- **The list** is one GET of `account/identities/list.php`, all or nothing. The row shows whenever the server has sign-in
  services; connecting also needs its offer to open them from the app. After every change, whatever it came to, the list is
  read again and is the truth.
- **Connect** and **Disconnect** are one request each, never resent, and both need a confirmation that it's the person.
  Disconnecting the only way in isn't sent: the question offers to set a password first. The server's own
  `409 last_sign_in_method` says the same.
- **Confirming without a password.** `StepUpProof.PROVIDER`: the shared dialog offers "Continue with {label}" for each
  connected service the server still offers, beside the password field when there is one, never with two-step sign-in
  (the server doesn't take it there). Every screen that asks who you are has it. The dialog isn't busy while the browser is
  open, so Cancel works, and it survives the switch to the browser like a proof that waits for its code. A refusal stays in
  the dialog.
- **The first password** (`password.php` with an empty current password) asks for the same confirmation and, like a
  change, gives this phone a new sign-in and ends the others. The new password waits in memory while the person confirms.

## The session changes under running requests

The server answers both kinds of exchange with a new session ID and CSRF token for the same sign-in, and deletes the old
session. So `SessionRepository.finishSignedIn`:

- waits for a running session read, then holds everything else back: new requests are refused as busy, with nothing sent;
- takes the new token only for the same account and session version, and keeps the generation, so screens, drafts and the
  live stream carry on;
- treats a 401, a `csrf_failed` or a cookie in the answer to any request that was sent with the old session as no news.
  `OriginCookieJar` ignores such a cookie, because it belongs to a new, signed-out session;
- never sends a code twice. A refusal leaves the old session as it was. After a lost answer one session read says whether
  this phone is still signed in.

A flow that waited for the confirmation carries on with the new token. Any other access opened before it is refused once and
opened again by its screen.

Not here: importing a service's picture (the server's `picture` purpose), and passkeys.

**Delivery.** The protocol, the session and the shared confirmation logic come first, with nothing new on screen. The page,
the dialog's buttons and the first-password form follow.

Evidence: `SessionRepositoryTest` (from `connectingAServiceKeepsTheSignInUnderItsNewIdAndToken`). No server is configured
for the app yet, so this hasn't run against a real one.
