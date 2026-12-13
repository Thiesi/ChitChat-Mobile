# Passkeys

Signing in, restoring an account, finishing a password reset and confirming it's you with a passkey, and adding one from the
phone (ChitChat `docs/api/mfa.md` and `docs/operations/passkeys.md`, read at v3.10.0). A passkey is a second step here, never
a replacement for the password.

## When it's offered

- `PublicSession.passkeys`: `capabilities.native_passkey_origins` is an actual `true` and the phone can use passkeys
  (Android 14 with `FEATURE_CREDENTIALS`). The capability says that the server trusts some app, not that it trusts this one;
  a server that doesn't answers `webauthn_origin_mismatch`, and the passkey isn't offered again in that step.
- **Android 13 and older have no passkeys here.** AndroidX needs `credentials-play-services-auth` there, which is Google Play
  services, and the app ships none. Codes work as before, and the texts say a passkey "can't be used here". Lint's
  `CredentialDependency` asks for that artifact, so it's off (`app/build.gradle.kts`).
- The server lists `passkey` for **every** pending sign-in and reset, whether or not the account has one. So with an
  authenticator app it's only "Use your passkey instead" beside the code; without one it comes first. `409
  passkey_not_configured` takes it away (`PasskeyProblem.lasting`), and the codes stay.
- Confirming who you are offers it only when `usable_methods` in the account's own status lists it.

## Which server may ask

Every server sees the same app, and Android checks only whether the app may use a site's passkeys, not which server is
asking. A dishonest server could therefore pass on another server's question and use the answer there. So
`passkeyOptions` does what a browser does: the options' site must be the connected server's own host, or a parent domain of
it that isn't a public suffix (OkHttp's list). Anything else never reaches the phone (`passkey_other_server`).

## How it runs

- Two POSTs with the phone's own window in between: the server's one-use question, then the answer. Neither is ever resent.
  Both are opaque to the app, memory only and never logged; the question goes to the phone unchanged.
- `PasskeyPrompts` hands one question at a time to `PasskeyWindow` at the app's root, which asks Android's Credential Manager
  while the app is in front. A rotation asks again; giving up in the app closes the phone's window.
- **Before the answer is sent nothing can have happened.** A closed window, no passkey on the phone, a lost question or a
  refusal leaves the sign-in or reset pending, with every other way open and no forced restart. Only a lost *answer* takes
  the recovery code's path: cancel and start again for a sign-in, "uncertain" for a reset.
- **Confirming** is `StepUpProof.PASSKEY`: like the browser confirmation the dialog isn't busy meanwhile, Cancel works, and
  a refusal stays in the dialog. Every `withStepUp` screen has it.
- A `503 webauthn_not_configured` is the operator's setting and sets no session-wide wait.

## Adding one

Two-step sign-in → **Add a passkey**, only when the app can use them; otherwise the line naming the website stays. The person
names it first. The field starts with the phone's model, which they see and can change; nothing else about the phone is sent.
The first second step of an account brings its recovery codes, shown once as for an authenticator app. If that answer is
lost, the status is read: two-step sign-in being on now means the passkey is there without its codes, and the screen says to
make new ones. Closing the phone's window says "No passkey was added", not an error.

A phone may keep a passkey the server never accepted (a refusal after the phone saved it). The app can't delete it; it's
harmless, and the phone's password manager lists it.

**Delivery.** The protocol, the session and the phone's passkeys come first, with nothing new on screen. The buttons and
Add a passkey follow.

## Evidence

`PasskeysTest`, `SessionRepositoryTest` (sign-in, restoration, reset, confirming, adding, every refusal and lost answer) and
`PasskeySiteTest` (the public suffix list on a device).

**Not verified:** the phone's window itself. It needs a server whose `NATIVE_ANDROID_APPS` lists this app's package and
signing certificate (the owner's decision, as for [browser sign-in](browser-sign-in.md)) and a real phone.
