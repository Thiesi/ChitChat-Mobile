# Profile pictures

Everyone's picture beside their name. Choosing, cropping and removing your own follows as the next change. It follows
[account-security.md](../design/account-security.md) "Profile picture" (P-143). It builds on the transcript's pebbles and the
conversation bar.

## Other people's pictures

- **Where:** every `Pebble` (messages, lists, the conversation bar, You's header, a person's card, a report).
  Someone you ignore has neither a picture nor an identity color in a room's messages, and nothing is asked for there.
  Ignoring is for rooms only, so direct messages show the picture. So does a card or a report: you opened it yourself.
- **What the server says:** messages and lists don't tell who has a picture. A place that shows asks
  `avatars/show.php?user_id=N` once; a 404 means the initial. There's no limiter on that route at the minimum server.
- **`ProfilePictures`** (memory only, main thread) keeps one entry per account: at most 64 pictures that aren't on screen,
  and 500 remembered answers. It asks again after ten minutes with the ETag, after one minute when it failed, and only when a
  place shows. Nothing is timed. Nothing starts offline, during a rate wait, or while the session refreshes or needs
  attention; what's on screen catches up afterwards. A changed session, account or server drops everything.
- A 429 or 503, whether from the server or a proxy in front of it, pauses every picture for as long as it says (at least a
  minute). It sets no session-wide wait: a missing picture must never hold up a message. This is the one exception to
  [rate-budgets.md](rate-budgets.md). A 401 or a redirect ends the session as everywhere.
- A failure says nothing and keeps what shows. The reply is bounded (1 MiB, 512 pixels a side), must be an image, and a
  redirect is never followed.
- A profile that was just read decides: its `avatar_version` replaces an older picture, and null removes it at once.
- Screen readers hear the name, not the picture: it's decoration.

## Not included

Choosing and removing your own picture (next), and a moderator removing someone else's.

## Checks

JVM: `ProfilePicturesTest` (the store, and the route over HTTPS).
