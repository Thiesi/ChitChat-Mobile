# Cancellation-safe shared policy bootstrap

## #426: the bootstrap belongs to the runtime (TL ruling, 2026-12-09)

The contract below (a cancelled caller cleared CSRF and required revalidation) stranded real sessions: a send stops
the conversation's sync (`ConversationViewModel.stopSync`), which cancelled the sync's bootstrap mid-GET, set
`refreshRequired`, and the send was then refused locally. The owner saw "Live updates stopped" and "Session
verification changed" with nothing in the server's logs.

- **One shared bootstrap.** `SessionRepository.launchBootstrap` starts one `Deferred` on the runtime's own scope
  (`SupervisorJob`), or returns the one already running. `connect` and `refreshFor` only `await` it (`join`), so
  concurrent callers make one `session.php` GET.
- **Callers can't cancel it.** A caller's cancellation ends only its own wait (rethrown to that caller). The
  bootstrap finishes and sets every state itself; a bootstrap nobody awaits any more still completes, with no
  unhandled exception (an `async`'s failure stays in its `Deferred`).
- **Only retirement cancels it.** Replacing or clearing `runtime` (sign-out, a session change, choosing another
  server, an ended session) cancels that runtime's scope. The fenced cleanup below still runs there and never touches
  the successor; a waiter whose bootstrap was retired returns normally, as an invalidated bootstrap always did.
- **Transient failures don't strand the session.** A dropped connection or a timeout on an ordinary authorized call
  belongs to that screen: no `refreshRequired`, nothing cleared, nothing resent (each write keeps its own
  possibly-committed handling). A later session read or anti-bot check that fails in transit keeps the token it already
  had. Only login, restore, register, reset, MFA, logout and account closure rotate the session (`SessionManager.php`
  at v3.22.1); none is an ordinary call, and their paths keep the old rule. A real server `csrf_failed` and an
  ambiguous registration or reset still require a refresh.
- **Stale sockets.** Both servers close an idle HTTP/1.1 connection after 5 s (Apache's KeepAliveTimeout), and OkHttp
  checks a pooled socket thoroughly only before a non-GET after 10 s idle. The pool keeps idle connections 3 s
  (`POOL_KEEP_ALIVE_SECONDS`), which covers every method. As a backstop, `StaleGetRetry` sends a GET once more, exactly
  once, only when it failed with an IOException on a reused connection before any response was read and the call isn't
  cancelled (facts from `StaleSocketEvents`, OkHttp's own `connectStart`/`responseHeadersStart`). Never any other
  method, never a timeout.
- **A bootstrap that ends its own session finishes the teardown.** `invalidate` clears `runtime`, which cancels the
  bootstrap's own scope. Once the reply has arrived, the reply and any refusal are applied under `NonCancellable`; an
  outside retirement is still caught by the `runtime !== active` fence.
- **#439, folded into A (TL).** A conversation write refused before any request goes out leaves history as current as
  it was (`stale` unchanged), so Send stays offered once the session is ready. That covers the app's own not-ready,
  refresh-needed, wait-timeout and storage refusals. The server's `403 csrf_failed` is treated the same way, because
  the backend checks the token before any work. This applies to room sends and other requests, room edits, deletes
  and reactions, and DM sends, edits, reactions and attachment checks.
  - Author and reaction uncertainty keeps M5b1's rule: only the rules refusal is definite there (O3b3b).
  - A refusal before any request never sets uncertainty, because the posting markers are set only inside the action.
  - Uploads never set `stale` on failure.

## #426 B: registration refusals on their field or above Create (TL, PL, 2026-12-09)

On TalkSquare.me a refused Create left its reason in the top line, out of view above the form, while the form looked
unchanged. Part A already prepares a fresh anti-bot check after every definite refusal (the proof is single-use).

- **Where it shows.** `SessionState.registrationRefusalPlace()` (REGISTER and ANONYMOUS only). Under Username:
  `username_taken`, `invalid_username` (new `username_refused`). Under Password: `weak_password` (new
  `password_refused`). Under the birth-date button, above Remove birth date: `invalid_birth_date`. First in the block
  above Create, above the consent line, pinned or in flow: every other 4xx refusing the form (the anti-bot check's
  `registration_*` codes, `rules_version_outdated`, `rules_acceptance_required`, `validation_error`, other 4xx). The
  screen's top line keeps transport and session failures, 401, 503 (its countdown is shared with Sign in), other 5xx,
  `registration_disabled` and the registration-unknown notice. register()'s own 429 moved to the block in #445 (below). A field refusal also puts that field in its
  error state.
- **Only register()'s own refusal has a place (TL, PL).** `SessionState.registrationRefusal` is the failure object
  `register` published (a refused submit or the expired proof); a place applies only while `error` is that object. Any
  failure from preparing a check (form open, the fresh check after a refusal or the expiry, Refresh anti-bot check)
  publishes a new object and stays on the top line with its own mapping, so no "Your account wasn’t created…" line can
  follow a check that never submitted. The solver's `408 registration_challenge_timeout` comes only from preparing and
  maps to `registration_check_timeout`, which names the Refresh anti-bot check row a FAILED form always shows.
- **The top line never says "wasn't created" (TL, PL; review).** By construction, not by a server inventory (the
  minimum backend is v3.10.0): on the registration form's top line, any `registration_*` code without a place (a
  preparation failure, register() with a 401 or 5xx carrying one, an older or newer server's code) maps by the row the
  form renders in the same composition. With Refresh anti-bot check (IDLE, FAILED): `registration_check_timeout`.
  Without it (PREPARING, READY, as after a 401's automatic fresh check): `registration_check_resubmit` ("Submit again
  once Create my account is available"). 429, 503 and `registration_disabled` keep their own lines.
- **One carrier per place.** Each line is one persistent node composed with the form: while its refusal is current, a
  polite live region whose description is the line. `SessionState.registrationAttempt` counts the Create taps that
  reached `register` (a POST, or an expired local proof with nothing sent). Its parity flips one trailing space, so each
  refused tap is one change on the same node, even for the same text twice. Otherwise the node lays out at zero height
  with no description, and clearing is silent. A new session starts at 0. While the keyboard is up the pinned block,
  and with it the block's line, is absent (#275).
- **Clearing.** An edit of the refused field (typing, a picked or removed birth date) clears that field's line, keyed on
  the attempt in saved state. A rotation keeps a line byte-identical and a cleared line cleared. The block's line stays
  until the next tap.
- **No focus, no keyboard.** The refused field and its line, or the in-flow block, come into view once per refused tap
  (`BringIntoViewRequester`). Nothing requests focus or the IME.
- **Where the bring lands (PL's D).** One bring per refused tap, its rect chosen from the sizes laid out at the bring
  (`refusalBringRect`): a field Column that fits the viewport comes whole; a taller one gets a viewport-high slice ending
  at its line's bottom, so the line is whole at the viewport's bottom with as much of the field as fits; a line taller
  than the viewport gets a viewport-high slice from its top. A rect exactly the viewport's height has one placement;
  the default spec otherwise aligns a taller child's nearer edge, which depends on where the scroll started (#444 CI:
  Password at 200% was top-aligned, its line 86 px below the viewport). With nothing focused the screen's spec falls
  through to the default (ScreenKeepInView: `val field = fieldInViewport() ?: return fallback…`).
- **Expired local proof.** Nothing is sent: `registration_challenge_expired` shows in the block and a fresh check
  follows at once (`prepareRegistration(keepError = true)`). If that check fails too, its failure replaces the block's
  line on the top line and the form shows Refresh anti-bot check (FAILED). The solver's 408 stays FAILED.
- **Copy (PL).** `registration_check_failed` and `registration_too_fast` now say the account wasn't created and when to
  tap again (register()'s own refusal only); `registration_check_timeout` and `registration_check_resubmit` are new;
  `status_stopped_body` uses a typographic apostrophe.

## #445: register()'s own 429 waits in the block, then one fresh check (TL, PL, 2026-12-10)

`register.php` consumes its rate limit before the anti-bot check and before creating the account (ChitChat b2791a0,
`register.php` :30), so its 429 is definite: the account wasn't created.

- **State.** register()'s catch sets IDLE (not FAILED) for a 429 and keeps the failure as `registrationRefusal`;
  `failLocked` stores the server's wait in `retryAtMillis` (the app's 30 s when the reply has none). Nothing is
  prepared or resent then, and `prepareRegistration` stays refused inside the wait. A 503 is unchanged: uncertain,
  FAILED, a refresh needed, registration-unknown shown.
- **Where it shows.** `registrationRefusalPlace()` returns BLOCK for register()'s own 429, so the line is first in the
  block above Create on the existing polite carrier, and the screen's top line and its countdown hide. A 429 from
  preparing a check, Sign in's 429 and the reset form's are unchanged (top line or their own line).
- **Copy (PL).** `registration_rate_wait` with {wait} in #323's words (`waitWords`: under a minute "less than a minute",
  otherwise `waitText(Wait.of(…))`), computed once per refusal and deadline from the stored deadline, so it never ticks;
  with no server wait, `registration_rate_wait_unknown`.
- **After the wait.** RegistrationForm takes the screen's `waiting`. One effect, keyed on the refusal, the preparation,
  busy, waiting and a needed refresh, calls `prepareRegistration()` once the form is IDLE with register()'s own 429
  current and the wait over: one challenge GET and the local solve, never register(). Preparing clears the refusal, so
  the line goes and the effect can't fire again for it. `waiting` comes from AuthScreen's composition-bound ticker
  (`repeatOnLifecycle(STARTED)`), so nothing runs in the background; a return after the deadline prepares exactly once.
  No other path prepares from here (the reset form's effect is unchanged).
- **Follow-up, done in #476.** The reset form's 429 line uses the same frozen words (`frozenWaitWords`) and the same
  rule: a wait only from the server's own value (password-reset-o4b2.md).

## #428: a confirmed result survives a flag; a flag before the request is a typed refusal (TL, 2026-12-09)

- **Part 1: after success, identity only.** `authorized()` used to drop a result the server had confirmed whenever
  another call had flagged the session while it was out (a concurrent `403 csrf_failed` sets `refreshRequired`; a
  failed vault save sets `storageWarning`). A delivered message then left its draft behind with no marker, and a second
  Send posted it twice. The check after success is now `ensureSameSession`: generation, phase, account and session
  version. The flag stays set (row 6 still shows and the next request is refused until Refresh session); only a flagged
  session isn't persisted. A changed identity still drops the result.
- **Part 1b: the same for three later steps.** `recoveryKeyCreated`, `recoveryConsumed` and `acceptRules`'s state write
  use the identity-only check. Replace has already rotated the key on the server, so dropping the one-shot key lost a
  secret. These write memory only, so there is no persist to skip. The key display may appear while row 6 is up. The
  `created_at` check after an Unknown Replace (`refreshFor` with an access) refuses a flagged session with the typed
  refusal, so it settles as UNRESOLVED instead of escaping as a cancellation and leaving the screen's spinner up.
- **Part 2: a flag before the request names its reason.** In `authorized()`, `refreshedAccess()` and `openAccess()`, a
  flag on an unchanged session throws `SessionState.flagRefusal()`: storage gives `FailureKind.STORAGE` with code
  `session_storage_unavailable`; a needed refresh gives code `session_refresh_required`. Neither has a status, so no
  server-status branch (401, 4xx, 5xx, 429) and no "session expired" branch can match. `ApiFailure.isLocalRefusal()`
  recognizes the three local codes. A changed identity and a cancelled caller job stay `CancellationException`.
  `openAccess`'s busy, bootstrap, policy-change and missing-token cases stay `EXPIRED` (follow-up issue), as does a
  pre-request token change (a cancellation).
- **Definite only for the write's own request.** Both actors treat a local refusal as definite only while that write's
  own POST was the call refused (room: `authorPosting`/`reactionPosting` for mutations, `postInFlight` for sends; DM: a
  non-null `write`): content kept, no unknown state, history as current, nothing resent. A follow-up read refused after
  an acknowledged write keeps the ordinary path and marks history stale.
- **Copy.** Only existing strings: every `needsSessionRefresh` mapper keeps its #426 choice. The session-storage
  refusal maps to `session_storage_failed` on Account (export and account actions) and Guidelines; a file sink's
  `STORAGE` keeps each site's file wording.

The original record follows.


Discovered while implementing native DM navigation after M4a. Cancelling a real TLS-backed `DirectOperations.context` during its shared `session.php` bootstrap left `SessionState.busy=true` indefinitely; ordinary refresh then refused to run. The deliberate failing regression XML is preserved under ignored `.tooling/bootstrap-cancel-initial-failure`. Room and DM contexts share this path; no backend change or new authentication mechanism is needed.

Bootstrap cancellation now performs local state cleanup in `NonCancellable` under the existing mutex, only if its exact runtime still owns the session. It releases busy and clears CSRF/requires a fresh ordinary bootstrap because response headers/cookies may already have arrived. A cancelled initial connection leaves the CONNECTING state so it can be retried; authenticated identity is not silently logged out. Cancellation is rethrown, not swallowed or retried. Cleanup cannot mutate a signed-out/replacement runtime. Cookies/TLS/rate limits and POST retry rules are unchanged; no credentials/content are logged.

Three TLS regressions cover cancelled authenticated policy refresh followed by successful revalidation/DM access, initial-connect recovery, and cancellation after sign-out without old-state resurrection. The debug/full JVM/lint/R8 unsigned-release/native-test-APK gate passed2m21s (129 tasks:75 executed,35 cached,19 up-to-date), **312 JVM cases**, zero failures/errors/skips; lint reports no issues. Full native regression passed **67/67 in3m** on API36/320×640/dpi160/font100%, zero failures/errors/skips, preserved under ignored `.tooling/bootstrap-cancel-final-67-native-pass`. Hosted/current-head review evidence belongs to the delivery PR; no incomplete review is approval. This is a shared-session fix, not native DM UI/live chat acceptance. The separate in-progress native DM worktree is intentionally preserved.

PR26's initial hosted run39396099119 passed build but66/67 native: an existing fake-backed server-address fixture could not find its HTTPS warning after Save. It does not use the changed SessionRepository; the report does not prove a production validator or exact input/IME cause. Preserved HTML: ignored `.tooling/ci-pr26-initial-journey-failure`; [issue27](https://github.com/Thiesi/ChitChat-Mobile/issues/27). Test-only setup now dismisses IME and asserts Save enabled/displayed before the original taps. The cleartext case additionally verifies entered text and `AddressError.HTTPS` on Main, retaining visible-warning/corrected-persistence assertions. No timeout increase, auto retry or weakened assertion. Three independent focused4-case rounds passed (12 cases total); full final-head local/hosted evidence must pass before merge. Prior clean reviews of dd65bc3 do not cover subsequent fixture changes.

After that fixture adjustment, the complete six-task debug/JVM/lint/R8 release/test-APK/connected gate passed **3m2s**,130 tasks (6 executed/124 up-to-date), **312 JVM and67 native** cases without failures/errors/skips. Its native report is preserved under ignored `.tooling/bootstrap-cancel-post-fixture-final-67-pass`; all three focused reports are preserved too. Fresh hosted/current-head review gates remain mandatory; passing reruns do not establish the original missing-warning cause or erase the failure.
