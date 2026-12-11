# Small robustness fixes (#438)

Findings of the 2026-12-09 robustness review that were too small for a slice of their own. The shrunk-build push check
(item a) is separate.

- **Saved sign-in.** The session was encrypted and synced to disk after every successful request, under the session lock.
  It's now saved when the sign-in or its cookies change, and otherwise at most once an hour to keep its last use current.
  A failure of that hourly save keeps the stored copy, which still restores the same sign-in, and shows nothing. A failure
  to save a changed sign-in still clears the stored copy and shows the storage notice.
- **Clock.** A phone clock that steps backwards no longer signs the person out, in the running app or at the next start:
  stored times in the future count as no time passed. The 7-day (last use) and 30-day (sign-in) limits are unchanged, and
  the server still decides whether the session is valid.
- **Room presence.** One lost heartbeat used to end the person's presence until they acted. A failure that may pass (no
  connection, a timeout, 429, 5xx, the app still connecting) is now retried with the stream's backoff (at most 30 s apart,
  or the server's longer wait) while the same room stays on screen in the foreground. The retry uses the same connection
  ID, so the server keeps the idle time of a lease that is still alive; the presence line stays until the server answers.
  After a lost heartbeat, changing rooms takes a new connection ID, so a late delivery can't move the person back. Every
  other refusal, an expired presence, the background and a lost network still wait for the person, as before.
- **Forgot password?** Only a 404 means the server has no reset. Any other failure of the check (`ResetSupport.UNAVAILABLE`)
  shows the button, and its tap checks again: a success opens the form, another failure adds one announced line. The app
  never repeats the check by itself.
- **`403 username_change_required`.** When a moderator requires a new username, the server refuses the writes that
  `rules_acceptance_required` covers, at the same check, so it's a definite refusal in the same way: content kept, nothing
  unknown, nothing resent. Rooms, direct messages and uploads name the reason and point to the server's website. Choosing
  the name in the app is a separate item (feature-parity.md).
- **Sign-out.** The logout and the push removal get 15 seconds instead of 5. Five was too short for a slow mobile
  connection, which left the session open on the server. It isn't the ordinary 25, because Back to sign-in waits for it.
- **`incompatible_server`** no longer names the v3.2.1 API.
