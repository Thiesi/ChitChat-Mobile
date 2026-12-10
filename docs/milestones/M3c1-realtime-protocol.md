# M3c1: authenticated SSE and presence protocol foundation

This independently buildable prerequisite adds the existing backend's streaming and presence contracts to the shared session transport. It is not yet a foreground lifecycle coordinator or a live room UI: M3b still explicitly uses manual refresh until M3c2 connects the consumer. No background service, message cache, parallel cookie jar, guessed endpoint or live mutation was introduced.

## Contract and implementation

Source baseline remains ChitChat v3.2.1 / `4f53ff497f5572072fddad42d8ac3979e9cdf0d1`, independently checked against GitHub before branching. Backend graph coverage was checked at generation2026-10-17T18:56:58Z and material source read directly; the backend checkout was not fetched, reindexed or modified. The Android branch started from current, clean `d857756`.

- `SessionHttp.events` uses `GET events/stream.php`, `Accept:text/event-stream` and numeric `Last-Event-ID`; no CSRF is added to this read. The derived client shares the existing origin/TLS/redirect/cookie/dispatcher/retirement policy. [Stream implementation](https://github.com/Thiesi/ChitChat/blob/4f53ff497f5572072fddad42d8ac3979e9cdf0d1/public/api/v1/events/stream.php) releases PHP's session lock, requests1000ms retry, sends comments and normally ends at25 seconds.
- Pinned `okhttp-sse:5.4.0` supplies standard framing, not a custom SSE parser. Its [implementation](https://github.com/square/okhttp/blob/parent-5.4.0/okhttp-sse/src/main/kotlin/okhttp3/sse/internal/RealEventSource.kt) does not reconnect or expose retry changes and disables full-call timeout for open streams. A later foreground coordinator must own reconnection/lifetime;1000ms is the verified current-server hint, not an assumed event field. Read timeout and cancellation remain effective.
- A decompressed response budget of8MiB, individual event JSON budget of1MiB and bounded16-signal queue prevent unbounded frame/buffer growth. Overflow fails explicitly and cancels the source; it never silently acknowledges a dropped event. HTTP status/code/Retry-After and TLS/timeout failures remain safe metadata without bodies or low-level exception strings. No transport-owned cursor is advanced.
- The [pinned reader](https://github.com/square/okhttp/blob/parent-5.4.0/okhttp-sse/src/main/kotlin/okhttp3/sse/internal/ServerSentEventReader.kt) carries the preceding event ID into unnumbered frames. Decode the direct `forced_logout` control shape before persistent-envelope ID matching. An unterminated data line at EOF can raise `IllegalArgumentException` in that reader; classify that incomplete transport as reconnectable, not a delivered frame.
- Persistent envelopes require a numeric frame position (see below), a positive envelope ID, matching types, valid nullable room/actor IDs and an offset-aware timestamp. Known room/global event scopes are checked; additive unknown types remain explicit events for safe consumer invalidation. Payload-specific application/reduction and cursor acknowledgment remain the consumer's responsibility.
- Actual [RoomListSignal](https://github.com/Thiesi/ChitChat/blob/4f53ff497f5572072fddad42d8ac3979e9cdf0d1/src/Room/RoomListSignal.php) supplies PHP `[]`, serialized as an empty JSON array, despite the conceptual object in documentation. Both empty representations are accepted for `rooms_changed`; nonempty arrays are not arbitrary payload objects.
- Current persistent forced-logout publishers include the newly assigned `session_version` (for example [AdminService](https://github.com/Thiesi/ChitChat/blob/4f53ff497f5572072fddad42d8ac3979e9cdf0d1/src/Admin/AdminService.php#L228)). It invalidates older versions; replay must not sign out a freshly authenticated version equal to or newer than it. Missing version remains fail-safe invalidation. The stream's unnumbered invalidation is always immediate. Both use the existing generation/vault/runtime clearing path; HTTP401 still uses the ordinary global invalidation path.
- Presence uses existing CSRF `POST presence/heartbeat.php` and `GET rooms/presence.php?room_id=...`, not a guessed presence-list route. Required typed status/user fields include the actual `guest` flag. UUID normalization/versions/variant, room/expiry/idle/warning consistency, configured lease bounds and unique aggregate users are validated. No arbitrary100-user cap is invented. [PresenceService](https://github.com/Thiesi/ChitChat/blob/4f53ff497f5572072fddad42d8ac3979e9cdf0d1/src/Presence/PresenceService.php), [configuration](https://github.com/Thiesi/ChitChat/blob/4f53ff497f5572072fddad42d8ac3979e9cdf0d1/src/Config.php#L72).

## Consumer requirements retained for M3c2

One process-owned connection for the active authenticated generation; no screen-owned duplicate or permanent background service. Stop on background/account/server invalidation, reconcile on foreground and maintain only a generation-scoped cursor until transactional encrypted content storage actually exists. A failed reduction must not advance it (since #431 a stored event that fails validation is moved past with a reconcile instead; see [Skipped events](#skipped-events-and-any-logout-reason-431)). IDs have legal gaps; event IDs are not message IDs. Retention/permission filtering prevents replay from replacing authoritative refresh.

Presence is not membership. Use a stable generation-bound connection UUID and serialize/coalesce its room writes. Passive renewals, draft typing, scrolling, realtime traffic and returning from background must not invent deliberate interaction. The browser's deliberate sources are explicit room selection and successful send/ping; an explicit Stay/Return action is also appropriate on Android. On `expired:true`, the server returns `room_id:null` and idle0: stop renewing the old room until explicit reentry. Sending that room again automatically would reenter/reset idle because the server considers it a room change. Background null cleanup is best effort, never credential retention or a foreground/background blocker; protect new room state from late cleanup callbacks. Refetch aggregate presence instead of inferring it from invalidation events. See [browser presence](https://github.com/Thiesi/ChitChat/blob/4f53ff497f5572072fddad42d8ac3979e9cdf0d1/public/assets/js/presence.js).

M3c2 must integrate visible live/reconnecting/offline/recovery states, authoritative mutation/history reconciliation, send/event convergence, directory invalidation, presence warnings/expiry/reentry and broadcast presentation. Typing remains M4. The live two-account/lifecycle acceptance gate is still open; no account credentials were displayed or consumed by these ordinary fixture tests.

## Verification status

An early debug/unit command compiled successfully but passed224/225 units: the new unfinished-frame test exposed the reader exception classification. The adapter and regression were adjusted; this failed6m22s run is not a successful milestone gate. The corrected focused nine-test SSE HTTP suite plus debug assembly passed in19s.

The complete frozen-source command `:app:assembleDebug :app:testDebugUnitTest :app:lintDebug :app:assembleRelease :app:assembleDebugAndroidTest --console=plain --max-workers=2` then passed in5m12s (129 tasks:76 executed,11 cached,42 up-to-date). All225 fixture units passed, zero failures/errors/skips; lint reported no issues. Debug, test and shrunk unsigned-release APKs built. Native libraries were packaged unchanged when symbol stripping was unavailable; SDK metadata-version warning did not fail the build. No tool/security suppression was added.

Coverage includes real local TLS HTTP/SSE fixtures, framing/comments/CRLF/multiline, cookie/cursor/CSRF separation, truncation, bounded bodies, status/rate/redirect/MIME errors, cancellation and shared-client reuse, both logout shapes/old versions and vault clearing, failed consumer/replay, presence UUID/status/list validation and policy errors without POST replay. All three new Android TLS/SSE fixture tests then actually passed on the owned API36 emulator at320×640dp/font100% in37s, zero failures/errors/skips. Full current-head hosted/native regression suites and completed Claude review/re-review remain required before merge, not inferred from the focused pass. No live SSE connection, room heartbeat, message, read cursor or membership was changed for this prerequisite.

## Settled resume (v3.10.0)

The minimum backend is v3.10.0, so the stream is always opened as `GET events/stream.php?resume=settled`
([contract](https://github.com/Thiesi/ChitChat/blob/b2791a0/docs/api/realtime.md), ChitChat#286). In the default
mode a lower event ID that commits after a higher one was streamed is skipped; this mode never skips it.

- **Position, not identity.** The decoder reads the frame `id:` as a non-negative position (`[0-9]{1,19}`) and
  never compares it with `data.id`, which stays the event's identity (still positive and strictly checked).
  `RealtimeEvent.position` carries it. Control frames (`forced_logout`, `error`) keep their unnumbered shapes.
- **What is stored.** The coordinator stores only the last frame position, as `max(cursor, position)`, so it never
  moves back, even when a new connection's first frames carry a lower position. It is sent back as
  `Last-Event-ID`. The first connection is unchanged: a fresh runtime sends `Last-Event-ID: 0`, exactly as before.
  A received position of 0 is stored and sent like any other. The cursor lives only in memory per runtime, so an
  app update starts fresh and the default-to-settled switch-over (realtime.md:56) never applies.
- **No duplicates, no losses.** A reconnect may resend events above the position. They are dropped by `data.id`
  through a seen-set of the IDs processed above the stored position: at most 1,000, oldest first (like the web
  client's `realtime-seen.js`), pruned once the position passes them. The old "ID at or below the cursor" drop is
  gone, because it discarded exactly the late commits this mode delivers.
- **Overflow is harmless.** If more than 1,000 unsettled IDs pile up, the oldest is forgotten and a resend of it
  could pass. Message events only invalidate (a coalesced canonical GET, idempotent by message ID), typing and
  presence duplicates only refresh state that expires or is re-read, and broadcasts are listed once per event ID.
- **Protocol break.** A position lower than the previous frame within one connection is a server contract
  violation. It throws `INCOMPATIBLE` through the existing incompatible-frame path: the connection stops in
  `RealtimePhase.ERROR`, the status slot shows its existing incompatible row, and nothing reconnects until the
  person chooses Retry. There is no fast reconnect loop.
- **Bare `id:` lines** are optional per the contract; OkHttp doesn't surface them, and the next event's `id:`
  carries the position.
- **Known, unchanged: backlog replay on a fresh runtime.** `Last-Event-ID: 0` means "after 0", so a fresh session
  receives the retained events (`realtime_event_retention_hours`), bounded by current membership (#276); typing
  expires. They only invalidate canonical reads. Whether a fresh runtime should omit the header is a separate
  decision.
- **Not adopted:** the room list's `unread_settled_message_id` and `unread_counted_ids`. The client doesn't count
  live unread messages; it reconciles by GET.

## Skipped events and any logout reason (#431)

Before #431, one stored event the client couldn't validate stopped live updates until it left the server's retention: the
failure was terminal (INCOMPATIBLE), the cursor never moved past it, and Retry fetched it again. A session removed under
signed-in sessions on the web showed the incompatible notice instead of signing out, because only the reason
`session_invalidated` was accepted.

- **Any logout reason.** Every unnumbered `forced_logout` control frame whose data is a JSON object ends the session through
  the existing realtime invalidation, whatever its reason (`session_invalidated`, v3.22.1's `session_revoked`, none, or a
  future value). The reason is never shown or kept; the person sees the ordinary expired-session line.
- **Skipped events.** A frame with a valid position (`[0-9]{1,19}`) whose data fails validation (JSON, envelope types and
  IDs, timestamp, payload shape, room scope, a persistent `forced_logout`'s `session_version`, or a known type's payload
  check) is skipped: `RealtimeSignal.Skipped(position)` from the decoder, or the same path in the coordinator for a payload
  check. It takes the unknown-type path (no delivery, `reconcile()`), so every consumer re-reads on the one
  `reconcileVersion` signal. The order check still applies; then the cursor moves past it. Nothing else happens: no
  delivery, broadcast, presence read or seen-set entry, and the phase stays LIVE with no notice.
- **A persistent logout with a malformed version is skipped, not a sign-out.** Treating it as missing would sign every fresh
  login out again on each replay until retention ends. A real revocation still ends the session: the server ends each
  stream after 25 s, and the next connection's authenticated GET gets 401, which takes the ordinary global invalidation
  path (`LoginSessionRepository` rejects a session whose version differs from the account's).
- **Still terminal:** a frame with no valid position (nothing to move past, so a skip would loop), a position decrease
  within one connection, and a frame over the 1 MiB budget. OkHttp 5.4.0's `ServerSentEventReader` buffers a frame's whole
  data before dispatching it, with `id:` in any order, so an oversized frame has already been read past the budget (bounded
  only by the 8 MiB response budget); it isn't skipped. Known limit: one such stored event still stops live updates
  until it leaves the server's retention, with Retry as before. The 8 MiB response budget, TLS, redirects and a non-200 open are
  unchanged.
- **An unknown `error` code** reconnects like the known `stream_error` and `internal_error` (NETWORK, the existing capped
  backoff); only a known code is kept as the failure's code.

## Certificate failures and dropped TLS sockets (#432)

Before #432 any `SSLException` in a failure's chain was TLS, and TLS stops the stream until Retry. Conscrypt reports
plain resets on a TLS socket (a Wi-Fi to mobile handover, a tunnel) as `SSLException`, even during the handshake
(`SSLHandshakeException`), so a handover showed "The certificate couldn't be verified" and live updates stayed off.

- **TLS needs certificate evidence** anywhere in the chain, causes and suppressed: `SSLPeerUnverifiedException`
  (OkHttp's hostname mismatch) or a `CertificateException` / `CertPathValidatorException` (the trust manager: unknown
  CA, expired, not yet valid, path). Conscrypt keeps that exception as the cause of its `SSLHandshakeException` on its
  engine socket (`ConscryptEngine.handshake` → `SSLUtils.toSSLHandshakeException`, the JNI handshake returning with the
  verify callback's pending exception) and its file-descriptor socket (`catch (CertificateException e)` → `initCause`).
  Every other `SSLException` is NETWORK (or TIMEOUT by the existing rule). The bundled platform Conscrypt is a fork whose
  wrapping wasn't checked per API level.
- **Known trade-off:** a server with a real protocol or cipher mismatch now reads as "Can't reach {host}. We'll keep
  trying." and retries with the capped backoff, instead of the certificate notice. It bypasses nothing.
- **One automatic attempt.** A terminal TLS failure (only TLS; incompatible, redirect and too-large stay terminal) is
  retried once on the next foreground entry and on a network change while in the foreground. A handover never reached
  `setNetworkAvailable` (the new network's `onAvailable` arrives while one is in use, and the old one's `onLost` is
  ignored), so `DefaultNetworkTracker` reports a different default network than the last available one as
  `networkChanged()`; the same network, or the first after none, is not a change. Backgrounded, a network change does
  nothing. While the attempt runs the state stays `ERROR` with the TLS failure, so row 3 stays as it was (PL); an
  accepted Opened goes LIVE, a different failure takes its own path, and a failed attempt leaves the state untouched.
  An attempt stopped by a background before it settles leaves the failure terminal. No timer, no loop. The explicit
  Retry is unchanged.
- **Write uncertainty is unchanged:** every `ambiguous()` set treats TLS and NETWORK alike.
