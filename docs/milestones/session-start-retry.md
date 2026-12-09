# A failed start keeps the session and retries an offline one (#430)

TL plan approved 2026-12-09; PL copy and placement ruled the same day.

## A: Reconnect no longer discards a valid session

Before this change, `SessionRepository.connect()` cleared the saved session on Reconnect whenever the start had ended INVALIDATED for anything other than NETWORK or TIMEOUT. That included a 5xx, a 429 and a TLS failure. None of those says anything about the session: `session.php` never refuses a gone session, it answers 200 with no user.

Every "the server ended this session" signal already clears inside the bootstrap through `invalidate()`:
- a 401;
- a 200 with another user or no user, for a saved account;
- an incompatible server or a redirect.

So `connect()` now discards only for a storage failure:
- an unreadable store, whose copy says Reconnect discards it;
- an ended session whose own clear failed (`storageWarning`), so its cookies are never sent again.

The changed-server, no-server, signed-out and `usableFor`/cookie checks are unchanged. "Clear local session" stays on the page for an explicit discard.

Rows in SessionRepositoryTest:
- 500, 503, 429 and TLS each keep the session, and Reconnect sends it;
- a 401 and a 200 with no user still clear;
- a failed clear is discarded on Reconnect;
- the existing unreadable-store row is unchanged.

## B: an offline start retries by itself

`retriesAutomatically()` is the one predicate for both the trigger and the line: INVALIDATED with NETWORK or TIMEOUT, and no storage warning.

Triggers:
- **A genuine foreground return.** This is the existing ON_START hook. A configuration recreation skips it (#448).
- **The phone reconnecting.** `NetworkReturns` receives the realtime runtime's existing callback, which exists only while the app is in the foreground, so there is no new registration.
  - It starts unknown. The first value after each foreground start is the baseline, never an edge.
  - Only a later change from unavailable to available emits.
  - Going to the background resets it.

Each trigger makes one `connect()`, the same as Reconnect. It is dropped while any operation runs, and a Reconnect tap during an automatic connect is ignored, so two `session.php` requests never run at once. There is no timer, poll, backoff or background work. A 5xx, a 429 (its wait gate stays), TLS, storage, an expired session and a 401 are never retried automatically.

The line `session_retry_automatic`: "ChitChat will try again when your phone reconnects or when you come back to the app."
- It sits under "Session not available", in EndedRefusalCaption's slot and style, after that caption when both show.
- It has no live region.
- An attempt leaves the page (CONNECTING), so no text shows during one.

Rows in AutomaticRetryTest (counted connects are `session.php` GETs):
- the predicate for each failure kind;
- a cold start makes one request;
- off→on makes one, on→on none;
- an offline baseline followed by available is an edge;
- a stop resets the baseline;
- a genuine return makes one, a recreation none;
- no other failure is retried;
- no overlap in either order.
