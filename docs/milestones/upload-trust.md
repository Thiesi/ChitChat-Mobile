# Upload trust (ChitChat #496)

ChitChat v3.24.0 (tag ee4b198, commit 994cd19) adds the operator setting "Uploads need trust". While it is on, only
accounts with trust may upload attachments or a profile picture. Trust comes from a steward (People → Manage) or the
central login's `chitchat-uploads` grant, and a Super-Administrator always may. The setting ships off; on a server
where it is off, every member may upload as before. Server contract: ChitChat `docs/api/upload-trust.md`, "Clients".

## What the app does

- **Reading the answer.** `session.php`'s `uploads_allowed` is read from the raw body at every bootstrap into
  `SessionState.uploadsAllowed` (`core/session/UploadTrust.kt`). Only exactly `true` allows; `false`, `null`, a
  string or any other value doesn't. A guest never may. Signed out, or signed in before the member's session has loaded,
  it is null (not read yet): the controls stay hidden and nothing is refused locally.
- **A missing field.** It means "not allowed" only on a server that reports 3.24.0 or newer. An older server (or one
  whose version can't be read) has no such setting, so its uploads stay as they were. The minimum server stays 3.10.0:
  no server can switch the setting on before it runs 3.24.0, so requiring it would only show the update screen to
  people who lose nothing.
- **The controls.** The paperclip in rooms and direct messages shows only while uploads are allowed. A file already
  attached keeps its card, with Send and Remove. The profile-picture screen shows "Your account can't upload pictures on
  this server yet. The people who run the server can allow it." in place of Choose. Remove stays: removing a picture
  uploads nothing.
- **The server's refusal.** `403 upload_trust_required` (room and DM attachment uploads, `account/avatar/upload.php`)
  is definite: the file, caption and reply stay attached, nothing is resent, and the card says "Your account can't send
  files on this server yet, so nothing was sent. The people who run the server can allow it." The transport also sets
  `uploadsAllowed` false at once, fenced to runtime, generation and account like the rules refusal. That is what a
  re-read of `session.php` would say, so no extra request is made; a later grant arrives as the event below.
- **The app's own refusal.** With `uploadsAllowed` false (the server's no, never "not read yet"), an upload of a file attached earlier is refused before any
  request (`LocalRefusal.UPLOADS_NOT_ALLOWED`, no status) with the same line. It is never one of `isLocalRefusal`'s
  session refusals ("still connecting").
- **The event.** `uploads_allowed_changed` is a hint only. Both the targeted form (`{"uploads_allowed": bool}`) and the
  broadcast (`{"uploads_allowed": null}`, sent when the setting is switched) re-read the session through the same
  refresh as `user_renamed`. The event's own value is never used.

## Not in this slice

- **The picture import (`account/avatar/import-save.php`).** The app doesn't use the provider-picture import.
- **`bin/chitchat-revoke`.** Its ended sign-ins answer `401 authentication_required`, which the app already handles as an
  ended session.
- **Trust management.** The steward's toggle (`moderation/upload-trust.php`) belongs to the moderation work.
