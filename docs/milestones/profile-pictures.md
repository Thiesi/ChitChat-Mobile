# Profile pictures

Everyone's picture beside their name, and your own picture: choosing, cropping, removing. It follows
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

## Your own picture

You → **Profile picture** (a pushed screen, not a sheet: the photo picker and the crop step need the room, and Back works
as everywhere). It isn't offered while the server needs an update.

- **Choose a photo** opens the system photo picker, so the app has no storage permission. The photo is read once, at most
  48 MB, and decoded on this phone.
- **Crop:** the photo under a round window; what's inside the circle is what people see. Fingers, the three buttons (zoom
  out, zoom in, start over) and TalkBack's move actions all work. The square never leaves the photo and never gets smaller
  than 128 pixels.
- **Use photo** sends the square as a new JPEG of at most 1024 pixels: pixels only, so the photo's location, camera and
  other data never leave the phone. One `account/avatar/upload.php` POST, never resent. Its `attachment_upload` limiter is
  the room uploads' own, so its wait is shared with them and with nothing else.
- **Remove picture** asks first, then makes one `account/avatar/remove.php` POST. "Already gone" counts as removed.
- **A lost answer** shows only **Check now**: one profile read, compared with the picture from before.
- A refusal (rate limit, community rules) keeps the photo and the crop. A photo that can't be read or that the server
  doesn't accept says so. A server with pictures turned off says that in place of the button.
- **Leaving** drops the chosen photo. A change already sent finishes on its own, also in the background: it's small, and
  its result is what the screen shows next. A changed session ends it.

## Not included

Using a Google or Twitch picture (it needs the provider's browser step), and a moderator removing someone else's picture.

## Checks

JVM: `PictureCropTest`, `PictureViewModelTest`, `ProfilePicturesTest` (the store, and both routes over HTTPS). On a device:
`PicturePresentationTest` with the real decoder, light and dark at font scales 1 and 2 (16 captures in
`you-presentation`). The system photo picker itself and a real camera photo are for a phone.
