# Status and connectivity presentation: implementation specification

Status: implementation-ready spec that turns [communication.md](communication.md)'s status
ladder and connectivity table into code. It can land after the theme foundation, in parallel
with the transcript and lists slices, and the coordinator schedules it. Mockups: `Offline`,
`DirectThread`, `ServerProblem` and the vocabulary sheet's "How CCM speaks".

**This slice changes what is shown, never what happens.** Connection management,
reconnects, reconciliation, session revalidation, rate limits and every write rule stay as
they are. The one new behavior, **Send when back online** (maintainer decision 2026-11-07),
is specified under Offline. It needs ViewModel work, so the coordinator plans it as its own
slice. It is not presentation-only.

## Today (2026-11-07)

- `AndroidRealtimeRuntime` already observes the default network
  (`registerDefaultNetworkCallback`, `onAvailable`/`onLost`). `RealtimeController` exposes
  `RealtimePhase { STOPPED, CONNECTING, LIVE, RECONNECTING, OFFLINE, ERROR }`.
- `RealtimeStatus` renders **a line in every phase**, including `LIVE` ("Session events
  connected. History may still be synchronizing."). It also shows a Retry button on `ERROR`
  and the newest server or room announcement with Read and Dismiss. It sits under the top bar
  on signed-in routes and is hidden in compact conversation heights. The DM inbox embeds it in
  its privacy details.
- Session-level feedback is repeated per screen (for example `RoomSessionFeedback`: checking
  session, "refresh needed" with Refresh session, rate-limit text). Screens add their own
  stale, syncing and error lines.

## One status slot

Each signed-in screen gets **one status slot** directly under its top bar. A pure function,
`resolveStatus(inputs) -> StatusNotice?`, chooses at most one notice. A shared composable
renders it, replacing the free-standing lines.

Inputs, all from existing state:
- realtime phase and error kind;
- session flags (`busy`, `refreshRequired`, `storageWarning`, `retryAtMillis`);
- the screen's own flags (stale, syncing, its error, uncertain states);
- whether the screen has readable content loaded.

### Precedence

Highest first. Only the highest applicable notice shows.

| # | Condition | Level | Copy | Action |
|---|---|---|---|---|
| 1 | Session storage warning (`storageWarning`) | 2 | Existing session-storage copy, unchanged in meaning | Existing retry or sign-out action |
| 2 | Device offline (`RealtimePhase.OFFLINE`) | 2 | **No connection.** You can read and write. Messages you send will go out when you're back, if you stay in the conversation. | none |
| 3 | Stream error, TLS (`ERROR` + TLS) | 2 | **Can't connect securely to {host}.** The certificate couldn't be verified; this can't be bypassed. | Retry (existing `retry`) |
| 4 | Stream error, incompatible or redirect | 2 | **{host} sent something ChitChat doesn't understand.** Live updates are off until you try again. | Retry |
| 5 | Stream error, other | 2 | **Live updates stopped.** New messages won't appear on their own until you try again. | Retry |
| 6 | Session refresh required (`refreshRequired`) | 2 | **Your session needs a refresh.** | Refresh session (existing, disabled until `retryAtMillis`) |
| 7 | Rate-limited (`now < retryAtMillis`) | 1 | Try again in {wait}, per "Waiting times" below. | none (existing gate and timer) |
| 8 | Reconnecting longer than 5 s (`RECONNECTING` or `CONNECTING`) | 2 | **Can't reach {host}.** We'll keep trying. | none |
| 9 | Recovery: the first `LIVE` after any of rows 2–5 or 8 | 2, auto-dismiss after about 2 s | Back online | none |
| 10 | Screen-specific uncertain state (rooms `mutationUncertain`, notifications `unknownRead`, …) | 2 | As specified in the lists and transcript specs | That spec's explicit action |
| 11 | Screen stale or syncing | 1 | "Updating…" (syncing) / "This may be out of date. Refresh to update it." (stale) | none |

- `{host}` is the installation's display name, `application.name` from the session
  (ChitChat#149, merged), else the host.
- **Row 2 copy** matches the shipped on-screen scope (S4b, PR #230: rooms and direct
  messages). If app-wide waiting (a possible S4c) ships, the line becomes "…Messages you send
  will go out when you're back, while ChitChat is open." Until then that wording is never
  shown (presentation lead, 2026-11-13). History: before S4a the line read "You can still
  read what's here. Sending needs a connection.", and S4a (rooms only) said "In a room,
  messages you send go out when you're back, if you stay in the room."
- `LIVE` alone shows **nothing**. The old "Session events connected" line is removed.
  Per-screen syncing and stale lines (row 11) carry the "history may still be synchronizing"
  honesty where it matters.
- Reconnecting under 5 s shows nothing in the slot. The conversation header subtitle may
  read "Reconnecting…" (level 1).
- `STOPPED` is only expected when the app isn't visible. If it is ever visible, show row 11's
  stale copy.

Rows 10 and 11 coexist with the screen's own content notices: the lists and transcript specs
place uncertain-state notices in their header area. The resolver lets each screen pass
its own row-10 notice, so there is never a second status line.

### Rendering

- Level 2: a full-width block under the top bar, with 12dp vertical padding and an icon plus one
  or two sentences, using the title in bold. Backgrounds:
  - `raised` for offline and reconnecting;
  - `presenceWash` for uncertainty and refresh needs;
  - `surface` with the `error` glyph (octagon) in `error` for stream errors. Warning-level
    notices use the `warning` triangle in `warning`, and information uses `info`.

  It announces through a polite live region, once per change of notice, not on every
  recomposition.
- Level 1: one caption line (`textMuted`) under the top bar, or in the header subtitle where a
  screen has one.
- The Back online notice (row 9) uses a timer bound to the slot's composition and cancelled on
  leaving or backgrounding (P-25). It never runs while the app isn't visible.
- The 5 s threshold for row 8 is a **one-shot delay**, not polling: it starts when the
  phase enters `RECONNECTING` or `CONNECTING`, keeps running while the phase moves between
  those two, is bound to the slot's composition, and is cancelled on `ON_STOP`, on leaving, or
  when the phase leaves `RECONNECTING`/`CONNECTING`. It never runs while the app isn't
  visible, and on return the slot starts from the current state, never from an
  elapsed time carried across the background.
- Hidden in compact conversation heights (today's `compactConversation`) and moved into
  Details there, as today. Hidden while the IME is open only if today's rules hide it.
- Screens without a top bar (onboarding) use the inline notice placement from
  `onboarding-restyle.md`.

## Waiting times (ChitChat#157)

ChitChat#157 is merged (main `52ebdb9`, ships in v3.3.0). A `429` with `rate_limited` or
`login_throttled` carries `error.retry_after_seconds`, a positive integer that is already rounded
up, plus the same value in `Retry-After`. Every screen phrases that wait the same way. The
delay is **display-only**: it never starts an automatic resend, replay or retry.

- **The value:** only a positive integer `error.retry_after_seconds` on a 429 counts. A missing,
  zero, negative, fractional or non-numeric value, or one on any other status, is **unknown**.
  The English `message` is never parsed. `guest_limit_reached` and other errors have no delay.
- **The deadline** is local: receipt time (monotonic) plus the value. Text is computed from the
  remaining time whenever the screen renders. It never uses a server clock.
- **Honest rounding, always up**, so the app never says "now" before the server allows it.
  `{wait}` is:

  | Remaining | `{wait}` |
  |---|---|
  | 1–59 s | `{s} s` (for example "12 s") |
  | 60–119 s | about a minute |
  | 2–59 min | about {m} minutes (seconds rounded up to the next whole minute) |
  | 60 min or more | about {h} hours (rounded up to the next whole hour) |

  Use Android quantity strings for the plurals.
- **Timers:** only a gate that already exists counts down (the session gate's `retryAtMillis`,
  P-25). Waits of a minute or more don't tick and simply re-render when the screen does. P-105
  stays unchanged: this adds no new timer.
- **Screen readers** (S1a, presentation lead, 2026-11-13): the spoken text may differ from
  the visible countdown. A seconds wait is announced once as "Try again in less than a
  minute." while the visible "{s} s" counts down; minute and hour waits re-announce at most
  once a minute. A live region never speaks every second.
- **When the delay is unknown,** each screen keeps its generic copy ("Try again in a little
  while"), and nothing shows a number. Any engineering fallback gate (for example the session
  layer's 30 s default) is never presented as the server's wait.
- **When the time is up,** the line disappears on the next render, and the action stays as the
  person left it. Nothing is sent, uploaded or retried until the person acts again.

### Per-policy waits (#323, PL rulings 2026-11-23 to 2026-11-25)

A `429 rate_limited` from a call site with its own server policy is local to that policy: it
sets no session-wide wait, and nothing appears in the status slot. The screen that was refused
shows its own muted line, with `{wait}` phrased as above:

| Policy | Line | Unknown wait |
|---|---|---|
| Room send, `/ping`, DM send | "You've sent a lot of messages recently. Try again in {wait}. Your message is kept." | "…Try again later. Your message is kept." |
| `@room` / `@here` | "You've used @room or @here a lot recently. You can send without it now, or try again in {wait}. Your message is kept." | "…or try again later. Your message is kept." |
| Edit, delete, reactions | "You've changed a lot of messages and reactions recently. Try again in {wait}." | "…Try again later." |
| Message search, people search | "You've searched a lot recently. Try again in {wait}." | "…Try again later." |

- **Where:**
  - the send lines sit on the composer, full, short or hidden by the space left;
  - the mutation line sits in the edit or delete dialog, or above the picker's emoji rows;
  - the search line sits outside the result list, above it.
- **The line carries the announcement:** one persistent polite carrier per screen, never a
  second live region.
- **Silent cases:**
  - @-completion goes quiet, with no line;
  - typing stays silent.
- **Details:** the placement rules, the full/short/hidden order, the announcement counting and
  the captures are in [rate-budgets.md](../milestones/rate-budgets.md). Its PL rulings are this
  section's source.
- **What still uses the session-wide wait:** a proxy's 429, an unbudgeted call site and every
  other failure keep status row 7.

## Announcements

Server and room announcements (`state.broadcasts`) are not status. They are messages from
the people who run the server. They render below the status slot as a dismissible card:
- `surface` with a 3dp start edge in `steward` (the only use of a side edge, marking "from
  the people who run this server");
- "Server announcement" or "Room announcement" as the label, then two lines of text;
- **Read** (opens the existing dialog with the full text and time) and **Dismiss**
  (existing `dismiss`).

At most one card shows, chosen as today (the first matching broadcast).

## Offline

### Send when back online (approved behavior, own slice)

> **Shipped scope, on screen only (technical lead, 2026-11-13; S4a PR #228 rooms, S4b PR #230
> direct messages).** Only clean text or reply drafts wait; attachments never do. A draft waits only
> while its conversation is on screen. Leaving the conversation, backgrounding, signing out or switching
> account drops the waiting flag, and the text stays an ordinary draft. Sending while the
> person is elsewhere in the app, and the list and drafts-manager "Waiting to send" labels,
> wait for a possible S4c. Copy: the composer notice reads "**Will send when you're
> back online, if you stay in this room.**" (in a direct message: "…if you stay in this
> conversation.") with **Cancel**; the Send button's clock
> and "Waiting to send" label are unchanged. Returning to a conversation whose flag was
> dropped shows the editable draft with nothing extra. The rest of this section is the full
> behavior; where it says "on any screen", the shipped scope means "in that conversation".

Pressing Send while `RealtimePhase.OFFLINE` doesn't start a request. It marks the
conversation's current draft **waiting to send**:

- **Only clean drafts can wait.** Pressing Send offline marks a draft waiting **only** if
  that conversation has no send in progress and its draft carries **no** delivery-unknown
  (uncertain-send) state, pending reconciliation or pending duplicate-risk choice. For any of
  those, Send keeps today's behavior: the existing Check history and duplicate-risk flow, which
  needs an online GET reconciliation first. It is never queued, because an automatic send
  could post a message that may already have arrived, skipping that explicit consent.
- **Waiting is not an attempt.** A waiting draft has not been sent and has no delivery state.
  It becomes a send attempt only at the moment the single automatic attempt actually starts.
  Cancel and dropping the flag only remove the waiting mark. They never create, clear or
  change a draft's delivery-unknown state or consent.
- **One per conversation.** It reuses the existing room or DM draft slot, which already holds
  one text plus its reply reference. While a draft waits, the field shows its text
  read-only. Above the composer, a notice reads **"Will send when you're back online."**
  with **Cancel**, which returns the text to an editable draft. Send shows a small clock and
  the accessible label "Waiting to send".
  **Notice layout:** Cancel sits beside the notice only while the notice fits in two lines at
  the available width. Otherwise the notice takes the full width and Cancel moves to its own
  row below it, end-aligned, keeping its 48dp target. Decide by the measured line count, never
  by font scale, so a narrow phone at 100 % gets the same fallback as 200 %. Reading order is
  notice, then Cancel. Room and direct-message variants share this rule.
- **One automatic attempt, foreground only, after fresh state.** `LIVE` alone is **not**
  the trigger: a connected stream doesn't mean policy and history are current. After a long
  offline period the person may have been muted, blocked or removed, or the reply target may
  be gone. The single attempt starts only when all of these hold, in this order:
  1. The network is back and the realtime phase has reached `LIVE`.
  2. The **session's post-reconnect revalidation** for the current generation has
     **completed** (bootstrap and fresh policy: ignores, mutes, display). Unknown policy is
     not empty: if revalidation fails or is still pending, wait (while visible) or drop the
     flag (on background).
  3. **That conversation's state has been reconciled after the reconnect**, using the same
     fresh-context reads its send path relies on today: room or peer access, the
     mute/block/author state, and the reply target's validity. For an open conversation,
     its normal post-reconnect reconciliation counts. For a conversation that isn't open, run
     that conversation's existing context GET first. That is a GET only, never part of the
     send.
  4. **Policy and target are re-read after the last await**, immediately before the send.
  5. The app is still visible, and the session generation and conversation scope are
     unchanged.

  Then the ViewModel starts exactly one send through the ordinary send path, with all of its
  existing guards (permissions, mute, block, rate limit, reply validity). The server's own
  authorization remains the final check.
  - "Visible" means the app is in the foreground, on any screen. The person doesn't need to be
    in that conversation.
  - Nothing runs while the app is backgrounded. No WorkManager, alarms or wake-ups.
- **Outcomes** use the existing contracts:
  - confirmed: the canonical row appears and the draft clears;
  - definite failure (the request never reached the server): the draft stays with the
    standard "Couldn't send" notice and is no longer waiting;
  - **ambiguous** result: the standard uncertain-send state with **Check history**, then the
    duplicate-risk choice. **Never a second automatic attempt.**
  - a guard refusal at send time (for example muted, blocked, room access lost or reply target
    gone): the draft stays editable with that guard's existing message.
- **When it does not send:**
  - The app goes to the background, the process dies, the session ends or changes generation,
    or the person signs out or switches account: the waiting flag is dropped. The text stays
    a normal draft wherever drafts survive today; drafts are memory-only and are cleared on
    account change and process death, as today. Nothing ever sends later without the person
    pressing Send again.
  - **Rate limits (technical lead decision, 2026-11-08), split by which request got the 429:**
    1. **429 on the reconnect's revalidation or reconciliation GETs**, before the draft's
       single attempt: wait in the foreground until the local deadline ("Waiting times"),
       then continue revalidation, reconciliation and the one attempt. The draft has never been
       attempted, so this is the first send the person explicitly asked for, not a replay. If
       `retry_after_seconds` is unknown, don't guess a timer: wait for the next ordinary
       foreground or connectivity trigger. If the app leaves the foreground first, drop the
       flag.
    2. **429 on the draft's send POST itself:** that *was* the one attempt, and it's a definite
       refusal (not committed). The waiting flag clears, and the draft returns to the normal
       composer with the wait shown ("Couldn't send. Try again in {wait}.", or "… Try again
       later." when unknown). Nothing is sent again automatically.
- **Ordering.** Several conversations may each have a waiting draft. They send one at a time,
  in the order Send was pressed, each only after the previous one finished with a confirmed or
  definite result. An ambiguous result in one conversation doesn't block the others.
- **Classification prerequisite.** The implementer must confirm that "could not reach the
  server" (no route, DNS failure, connection refused before the request body is written) is
  classified as a **definite** failure and anything after the write as ambiguous. If the
  transport can't make that distinction reliably, treat the attempt's failure as ambiguous.
- **Visibility.** The DM inbox and room list show a waiting draft as "**Waiting to send:**
  …" in the row. The drafts manager labels it too.

Other offline composer rules:
- Composer text, drafts and replies stay editable until Send is pressed.
- The offline notice (row 2) copy is in the table: "…if you stay in the conversation." It
  says "…while ChitChat is open." only if app-wide waiting (S4c) ships.
- Loaded content stays visible. No spinner covers readable content.
- At the transcript's live edge, a quiet caption: "Newer messages appear when you
  reconnect." Add a time ("Loaded at 17:58") only if the screen's state already records when
  it last loaded. Don't add tracking just for the caption.
- Presence: the header subtitle reads "Who's here is unknown while offline". Typing
  indicators clear, as the existing expiry already does.
- Where a list offers pull-to-refresh (the room directory, per lists-restyle.md), pulling while offline does nothing beyond today's behavior. It shows the offline
  notice instead of a spinner.

## Errors elsewhere

- Inline errors (`InlineError`) keep their placement next to the control they concern, restyled
  with an icon and `error` text. They follow communication.md's rule: what happened, what
  was affected, what you can do.
- Error copy that names failure kinds (network, TLS, incompatible, 503) is shared through one
  mapping, so the same failure reads the same everywhere. Strings that carry contract wording
  (registration ambiguity, recovery counts, step-up) keep their meaning verbatim.

## Copy changes

| Old (key) | New |
|---|---|
| `realtime_live`: "Session events connected. History may still be synchronizing." | removed (nothing shown when live) |
| `realtime_connecting`: "Connecting session events." | removed from the slot. Row 8 after 5 s |
| `realtime_reconnecting`: "Reconnecting session events." | "Reconnecting…" (header, level 1). Row 8 after 5 s |
| `realtime_offline`: "Offline. Loaded room chat may be out of date." | Row 2 copy |
| `realtime_tls_error` | Row 3 copy |
| `realtime_incompatible` | Row 4 copy |
| `realtime_error` | Row 5 copy |
| `realtime_stopped` | Row 11 stale copy |
| (new) | "Back online" |
| (new) | "Newer messages appear when you reconnect." |

## Tests

- **Unit:** `resolveStatus` precedence covers every row, ties, the 5-second reconnect threshold
  (injected clock), the recovery notice only after rows 2–5 or 8, `LIVE` with nothing, and
  each screen's row-10 input.
- **Compose:**
  - one slot at most;
  - polite announcement once per change;
  - the Back online timer cancels on leaving and on `ON_STOP`;
  - Send while offline marks the draft waiting; Cancel restores it;
  - Send while offline on an uncertain, busy or consent-pending draft is not marked waiting
    and keeps the existing Check history and duplicate-risk flow;
  - Cancel or dropping the flag never changes uncertain-send state or consent;
  - exactly one automatic attempt, and only after session revalidation and that
    conversation's reconciliation have completed (never on bare `LIVE`);
  - policy changed during the offline period (muted, blocked, removed, or reply target
    deleted): no send, and the draft stays editable with that guard's message;
  - no attempt after background or process death;
  - an ambiguous result enters the standard uncertain state with no second attempt;
  - several waiting conversations send in press order;
  - compact heights move the slot into Details;
  - the waiting notice moves Cancel below once the notice needs more than two lines;
  - announcements render as a card with Read and Dismiss.
- Existing realtime, reconnect and notification tests run unchanged. Screens with text-based
  selectors on the old realtime strings are updated in the same PR.

## Acceptance

| ID | Requirement | Verify |
|---|---|---|
| P-100 | Each signed-in screen shows at most one status notice, chosen by the precedence table. `LIVE` alone shows nothing. | U, C |
| P-101 | Copy, levels and actions match the table. Retry and Refresh session call the existing actions with their existing gating. | C |
| P-102 | Back online appears only after a recovery and dismisses after about 2 s, with a lifecycle-bound timer. | C |
| P-103 | Send when back online: one waiting draft per conversation, made only by pressing Send on a clean draft (never on an uncertain, busy or consent-pending one; waiting is not an attempt and never touches delivery-unknown state). At most one automatic attempt, only after reconnect, completed session revalidation and that conversation's post-reconnect reconciliation, while the app is visible, through the ordinary guarded send path with policy re-read after the last await. Never retried; ambiguous results use the existing uncertain-send flow; the waiting flag is dropped on background, sign-out, generation change or process death. No background work. | U, C (fakes), existing unknown-send tests |
| P-104 | Announcements render as one dismissible steward-edged card, separate from status. | C, S |
| P-105 | No new polling or background work, and no timers beyond P-102, P-25 and row 8's one-shot 5 s reconnect delay (bound to the slot's composition, cancelled on `ON_STOP`, leaving or when the phase leaves `RECONNECTING`/`CONNECTING`, never running while the app isn't visible). Connectivity comes from the existing callback. | R, C |
| P-106 | Rate-limit waits use only a positive integer `error.retry_after_seconds` on a 429, are rounded up per "Waiting times", fall back to generic copy when unknown, never show an invented number and never trigger an automatic send, upload or retry. A seconds countdown is announced once ("less than a minute"), and longer waits at most once a minute. | U, C |
| P-107 | Send when back online with a 429: on a reconnect revalidation or reconciliation GET it waits in the foreground for the known local deadline (or the next ordinary trigger when unknown) and then makes its single attempt; on the draft's send POST it clears the waiting flag, returns the draft to the composer with the wait shown, and never sends again automatically. | U, C (fakes) |
| P-108 | The waiting-to-send notice keeps Cancel inline only while the notice fits in two lines at the available width; otherwise Cancel takes its own end-aligned 48dp row below. The choice uses measured line count, not font scale. Captures show the read-only field, notice and clock Send for room and direct message at default and 200 % font, light and dark. | C, S |
