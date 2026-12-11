# Two-step sign-in

**Status:** the server calls, the state and the QR code drawing are built. The screens, `OnScreenLeft`, `SecureWindow`,
`OnceDisplay` and `TwoStepPresentationTest` described below come with the next change.

The screen behind Privacy and security → **Two-step sign-in**, from [account-security.md](../design/account-security.md).
Server contracts read at b2791a0 (v3.10.0): `account/mfa/status.php`, `rename.php`, `remove.php`,
`recovery-regenerate.php`, `disable.php` and `account/mfa/totp/*`.

- **The row** shows while the server offers an authenticator app (`capabilities.totp`, only an actual `true`) or the account
  already has, or could have, another method. Its line says what's on; a status that can't be read leaves the line out.
- A passkey whose name has nothing to show reads "Passkey". It never hides the rest of the status.
- **The status** (`TwoStepStatus`) is decoded all or nothing, because a method missing from the list would hide a way into
  the account from its owner. It's read on every start and after every change, and is the truth. After a failed read no old
  status stays up.
- **Every write** is one POST through `withStepUp`, never resent. They share the `MFA_MANAGEMENT` budget, except confirming
  a setup (three server policies, so its 429 stays session-wide).

## Setting up an authenticator app

- The server's setup link is drawn as a QR code on the device (ZXing's encoder only) and never opened as a link. "Can't scan
  it, or using this phone?" shows the key, with Copy (sensitive flag). The key and link are memory only.
- **Switching to another app keeps the setup.** An authenticator app on the same phone is the usual case, so only leaving
  the screen inside the app ends it (`OnScreenLeft`). That sends one `cancel.php` with no retry. The proof dialogs of
  both screens wait the same way. This is a deliberate exception to the M2b2 rule that a background ends a pending proof;
  the typed secret is still cleared.
- **The codes can't be lost by leaving.** Once the 6-digit code is on its way, leaving doesn't cancel or cancel-post
  anything, and the recovery codes in the answer still show.
- A wrong code clears the field. An expired setup offers only **Start again**. A lost answer offers only **Check**, one
  status read: on, or (for a new phone) on with a newer date than before, counts as turned on; otherwise Start again. If
  the first recovery codes were lost with the answer, the screen says to make new ones.

## Recovery codes

Any short printable code is shown as it came: the server already counts it as handed over, so an unexpected shape must not
lose it.

Shown once over the shell, under the recovery key's rules (`OnceDisplay`): out of screenshots and autofill, Copy with the
sensitive flag, Save to a file with the unencrypted warning, and "Saved your recovery codes?" on Continue and Back. They
stay up through a rotation and until the person says they're saved. New codes whose answer was lost are said to be
possibly lost, with the advice to make new ones.

`SecureWindow` counts the secret screens of a window, so the setup screen's late disposal can't uncover the codes.

## Removing and turning off

- Remove shows only where the server allows it (an authenticator needs a usable passkey beside it; the last passkey needs a
  working authenticator). `409 last_mfa_method` and `last_passkey` say so and read the status again.
- **Turn off** ends every sign-in, this one included, and answers with a new one, so it runs through the password change's
  exchange (`SessionRepository.renewSignIn`, [account sign-in](account-sign-in.md)). Its dialog says when this phone's
  notifications turn off and unsent messages are cleared. A lost answer never touches what the app says about the password.

## Not here

Adding a passkey (B1; the screen names the website), and signing in with one.

## Evidence

`TwoStepViewModelTest` (every outcome, decoding, and the QR code read back by a decoder), `SessionRepositoryTest` (turning
off), `TwoStepPresentationTest` (light and dark at 100% and 200%; captures `twostep-*` in `recovery-presentation`). No
live account was used: scanning the code with a real authenticator app is the owner's phone check.
