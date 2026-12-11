# Change password and Where you're signed in

The first two account screens from [account-security.md](../design/account-security.md) ("Password" and "Sessions"),
both in Privacy and security. Server contracts read at b2791a0 (v3.10.0): `password.php`, `account/sessions/index.php`,
`revoke.php` and `revoke-others.php`.

## Change password

- **The row** shows only while `SessionState.recoveryKey` is `Known`, which is the one sign the session gives that the
  account has a password. Nothing shows under the update state. **Set a password** (provider-only accounts) is not built.
- **The form** keeps its three fields in composition memory only: cleared on ON_STOP, kept after a refusal, never saved or
  logged. The local check is the reset form's (`resetProblem`); the server decides. The screen says beforehand that other
  devices are signed out and, only when it applies, that this phone's notifications turn off and unsent messages are
  cleared.
- **The server** refuses before it commits (`403 invalid_current_password`, `400 weak_password`). On success it raises the
  session version, ends every sign-in of the account including this one, deletes their push subscriptions, and answers
  with a fresh cookie and CSRF token. There is no rate limit of its own.
- **The request** (`SessionRepository.changePassword`) runs on its own HTTP client with a copy of the cookies, so the old
  client can be retired cleanly, and isn't cancelled by leaving the screen or the app. It reads the session first: if that
  fails, nothing was sent and the failure is definite. Then exactly one POST.
  - **Changed:** the fresh sign-in is adopted under a new generation and sign-in time, so every old callback, draft and
    the push record are dropped by their own existing fences. The app goes to Rooms once for that
    sign-in, where one notice says so (`passwordChanged`, memory only), with **Turn notifications on** when they were on and can't
    [come back by themselves](M6b-push-registration.md#after-a-sign-in-that-ended-by-itself-437).
  - **A 4xx** is definite; the session is untouched.
  - **Anything else** is unknown. One session read on the old sign-in settles it: still signed in means nothing changed;
    signed out means it did, and the ended screen and the sign-in form say to try the new password first
    (`passwordUnconfirmed`); no answer leaves it unknown with **Check** (the ordinary refresh). Never resent.
  - **While it runs**, the old sign-in ending is expected: a `forced_logout` on the stream and an old request's 401 don't
    end the session. The outcome above decides.
  - **Signed out meanwhile:** the phone stays signed out, and the fresh sign-in is logged out too.

## Where you're signed in

- **The row** shows only with an actual `capabilities.signed_in_sessions: true`.
- **The list** is read on every start and decoded all or nothing (one current row, distinct 43-character IDs, real dates,
  a positive maximum). Labels are other clients' text: one line, control and format characters stripped, never a link.
  The first line is `device_label` or else `client_hint`. Activity is coarse (last hour, today, yesterday, a date),
  because the server updates it only every few minutes.
- **Sign out** on another row and **Sign out everywhere else** each ask first and are one POST; the second goes through
  `withStepUp`. Whatever the answer, the list is read again and is the truth: an already gone place counts as signed out,
  a lost answer says so above the fresh list, and a definite refusal reads nothing. Both use the `SESSIONS_MANAGEMENT` budget.
- Leaving the screen or a genuine background cancels what's running; a configuration change doesn't. A proof dialog still
  waiting for its code survives a background, so the code can be read in an authenticator app.

## Not built yet

Set a password for a provider-only account, and the "You were signed out from another device" wording for a phone that
someone signed out from elsewhere (it still shows the ordinary ended screen).

## Evidence

`SessionRepositoryTest` (the change's outcomes, the race with the old sign-in's end, signing out meanwhile),
`SignInSecurityViewModelTest` (view models, decoding, activity), `AccountSignInPresentationTest` (both screens and the
notice, light and dark, at 100% and 200%; captures `account-*` in `recovery-presentation`),
`RecoveryKeySettingsJourneyTest` (the change through the real root). No live account was used: a
password change on a real server is the owner's phone check.
