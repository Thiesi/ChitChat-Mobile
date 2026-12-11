# #436: authenticator codes (TOTP) as a proof

An account with an authenticator app could sign in to the app only by spending a recovery code. b2791a0 builds every
pending list as `['passkey', 'recovery_code']` and adds `totp` when the factor is usable (`MfaService.php:72–74`), so the
app never refused the sign-in. But each app sign-in used one of the account's ten codes. At 0 the app could no longer sign
the account in, and step-up was gone too.

#436 adds the authenticator code as a proof at three places: the pending sign-in or restoration, step-up, and the
pending reset's MFA step. Enrollment, removal, secret display and QR stay web-only (a later slice). Passkeys wait for B1.

- **T1** (this record): protocol and state, JVM tests only, no visible change.
- **T2** (below): the screens, with the PL's copy and captures.

Plan: TL approved, 2026-12-11. PL rulings (a)–(h) apply to T2.

## T1: protocol and state

All backend facts are from the released minimum, v3.10.0 (b2791a0); TOTP is in it (7ec86df, #236).

**One POST per code, never resent.**
- Each POST is `{"code": "<as typed>"}` with `X-CSRF-Token`:
  - `mfa/login-totp.php` (sign-in and restoration);
  - `mfa/step-up-totp.php`;
  - `password-reset/mfa-totp.php`.
- Each accepted step is consumed once across all purposes, and a lost success never permits replay (`docs/api/totp.md:76–80`).
- The verification runs inside one transaction that rolls back on any error (`TotpService.php:167–200`).
- The request type (`TotpRequest`) prints as `TotpRequest(redacted)`.

**The pending sign-in.**
- **The 202 gate:** a 202 is accepted when its `methods` lists at least one method the app can complete (`recovery_code` or `totp`). A 202 listing neither, for example `["passkey"]` alone, stays INCOMPATIBLE (TL); b2791a0 can't send it.
- **`SessionState.pendingMfa`:** holds those method names only, never saved. It's cleared once signed in, and goes with the state on sign-out, invalidation or a runtime change.
- **`completeTotp`:** sends only while the methods list `totp` and the authenticator hasn't answered unavailable. Restoration requires `restored: true`, as the recovery code does.
- **login-totp's reply:** carries no `recovery_codes_remaining`, so the count is null afterwards.

**Step-up.**
- **Where the choice comes from:** `VerificationMethods.totpUsable` comes from `account/mfa/status.php`'s `totp`. It's true only when MFA is on and both `enabled` and `available` are the JSON literal true; missing or malformed is false and never fails the read.
- **The proof kind:** the four step-up VMs (export, Delete account, Recovery key, room ownership transfer) and the dialog's callback take a `StepUpProof` (PASSWORD, RECOVERY_CODE, TOTP) instead of a Boolean. PASSWORD and RECOVERY_CODE keep their calls and checks.
- **TOTP's success check:** only an active step-up with method `"totp"` counts.

**The pending reset.** `completeResetTotp` mirrors `completeResetRecovery`: the same gate on `"totp"` in the pending methods, `409 reset_not_pending` as EXPIRED, and the same uncertain path with its created_at marker.

**Outcomes:**

| Answer | Sign-in | Step-up | Reset |
| --- | --- | --- | --- |
| `403 invalid_totp` | stays pending, typed error, another code may follow | dialog stays, typed error | pending kept |
| `503 totp_unavailable` (exactly) | definite: no wait, no refresh flag, `pendingMfa.totpUnavailable`; the recovery code is usable at once | definite: `totpUsable = false` for the rest of the dialog, the other choices remain | definite: pending kept with `totpUnavailable`, not Unknown, no refresh flag |
| any other 503 | today's 30 s wait (guard) | ends the action, as today (guard) | Unknown, as today (guard) |
| `401 mfa_login_expired` | invalidated, as recovery | n/a | n/a |
| 429 | the sign-in form's wait | session-wide (unmapped, below) | the step's general line |
| lost or other ambiguous | today's rule: refresh flag (transport), cancel and start again; never resent | the action ends; no "may be spent" notice (codes aren't finite); the next tap on the action is a fresh request | Unknown with its marker; never resent |

- **The exceptions are exact:** `503 totp_unavailable` (`ApiFailure.isTotpUnavailable()`) is excluded from:
  - `failLocked`'s 503 wait;
  - `resetFailed`'s 5xx-is-uncertain rule;
  - `failLocked`'s reset refresh flag;
  - and in each step-up VM, from ending the verification.
- **Its source:** it's thrown from decryption inside the rolled-back verification (`TotpCipher.php:62`, `TotpService.php:184/193`).
- **Guards:** each exception has a guard test that a codeless (proxy) 503 or another code keeps today's behaviour.
- **No server text:** server message text is never kept or shown.

**Rate limits.**
- **Three policies per attempt:**
  - `totp_verification_ip` (60/300 s per IP) and `totp_verification` (10/300 s per account) at `TotpService.php:218–219`;
  - then `mfa_assertion` (20/900 s per account and IP) at `:178`.
- **Unmapped:** under #323's one-policy rule, `step-up-totp` has no RateBudget, so its 429 takes the session-wide path (rate-budgets.md).
- **Sign-in and reset:** they're anonymous flows on their own forms' lines.

**Tests (JVM, HTTP/1.1 fixtures):**
- SessionRepositoryTest `issue436*`: sign-in, the gate, restoration, sign-out, the reset, and each exception with its guard.
- TotpHttpTest: status decoding, the step-up envelope and method, typed refusals, the redacted request, and the exact predicate.
- One TOTP test or more in each step-up VM's suite.
- The existing recovery-code sign-in, recovery step-up and password step-up tests run unchanged.

**No visible change in T1.** StepUpDialog still offers only the password or the recovery code. No screen calls `completeTotp` or `completeResetTotp` yet.

## T2: the screens

PL rulings (a)–(h), 2026-12-11; error lines from account-security.md. The reset's authenticator button was ruled
"Reset password" (PL).

**Where it shows:**
- **Pending sign-in or restoration:** the authenticator view first when `pendingMfa.totpOffered`.
- **Step-up:** the authenticator view first when `VerificationMethods.totpUsable`.
- **Reset MFA step:** the authenticator view first when the pending reset lists `totp` and hasn't answered unavailable.
- **Without it, or after `503 totp_unavailable`:** every view is today's recovery-code view, unchanged.

**Each view:**

| | Lead | Field | Primary | Switch |
| --- | --- | --- | --- | --- |
| Sign-in authenticator | "Your password was accepted, but you’re not signed in yet. Enter the 6-digit code from your authenticator app." | Authenticator code | Continue | Use a recovery code instead |
| Sign-in recovery (with totp) | mfa_recovery_explanation | Recovery code | Use recovery code | Use your authenticator app instead |
| Step-up authenticator | step_up_totp_explanation (no passkey line) | Authenticator code | Verify and continue | Use a recovery code instead (codes left only) |
| Step-up recovery (with totp) | the remaining count and the emergency warning (no passkey line) | Recovery code | Verify and continue | Use your authenticator app instead |
| Reset authenticator | reset_mfa_lead | Authenticator code (no not-your-key line, no warning) | Reset password | Use a recovery code instead |
| Reset recovery (with totp) | reset_mfa_lead | Sign-in recovery code, as today | Use recovery code | Use your authenticator app instead |

- **The field** (PL c, h): unmasked, digit keyboard, Done submits.
  - Autofill is the authenticator-app one-time-code hint `2faAppOTPCode`, through Compose 1.11.4's public Android `ContentType(String)`. It is never the SMS hint.
  - One field serves both views. The code lives in composition memory only and clears on submit, on a switch and on ON_STOP.
- **The switch** (PL b): a 48dp text button that clears the field and doesn't move focus or ask for the keyboard (#70).
  - It sits below the primary on sign-in and in step-up's body after the field.
  - On the reset step it is in flow where the pinned action's call is, since the primary is pinned.
- **The restart line** (PL e): with `totp` in the pending methods, "Cancel this attempt and start sign-in again before entering another code."; otherwise mfa_restart_needed.
- **The view choice:** survives a recreation (a saved Boolean, no secret). The code doesn't.

**Lines:**
- **`403 invalid_totp`:** "That code didn’t work. Wait for a new one and try again." Shown on the sign-in top line and in every step-up mapper (account, export, rooms).
- **`503 totp_unavailable`** (exact, `isTotpUnavailable`): "Authenticator codes aren’t working on {installation} right now." followed by either:
  - "Use a recovery code." while one can still be entered (sign-in or reset with `recovery_code`, step-up with codes left);
  - otherwise "Try again later."
  - Step-up shows it from the dialog itself (`failure`, `installation`), so the callers' 503 line never replaces it.

**Tests:**
- **JVM:** `AuthenticatorCodeTextTest` covers the mappers, the unavailable line's choice and the hint.
- **androidTest:**
  - `AuthenticatorCodeJourneyTest` (J2, J3): the switch clears and never moves focus; one call per code; empty after ON_STOP and a recreation; step-up's TOTP proof; no switch with no codes left.
  - `TextFieldNodeNamesTest` (J5): "Authenticator code", empty and filled.

**Captures (18):**
- Auth (`AuthMfaPresentationTest`):
  - `auth-{light,dark}-{default,font200}-mfa-totp`;
  - `auth-light-{default,font200}-mfa-totp-{switched,invalid,unavailable}`.
- Step-up (`StepUpPresentationTest`, the existing `stepup-` prefix):
  - `stepup-{light,dark}-{default,font200}-totp`;
  - `stepup-light-{default,font200}-totp-unavailable-nocodes`.
- Reset (`ResetPresentationTest`): `reset-light-{default,font200}-mfa-totp`.
- Collector caps: auth 54, step-up 28, reset 28. The no-authenticator captures are unchanged (J4).
