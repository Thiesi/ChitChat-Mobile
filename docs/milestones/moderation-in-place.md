# Moderating in place

Design: [moderation.md](../design/moderation.md). Server contract: ChitChat v3.10.0, `docs/api/admin.md` ("Moderating in
place"), `guest-access.md` and `username-change.md`.

- **Where.** "Moderate {name}…" on the profile card, only when the card's own profile says this account may do something to
  the person, and never on your own card. The sheet takes over from the card in the same frame and belongs to the screen it
  was opened from.
- **What's offered** comes only from `profile.moderation` and `can_remove_avatar`, never from a role name. A `moderation`
  that's missing, malformed or about another room offers nothing; the card still opens. The server decides again on every
  request.
- **Sections.** *In {room}*: make or remove a moderator, mute, remove. *Everywhere*: mute, require a new username, remove the
  picture, sign out, ban. *Their visit* (guests): end it, block guests from that connection. A mute or ban that applies now
  stands above its choices with its end and its reason.
- **The question** says what happens, asks how long where that matters (nothing is preselected), takes a reason, and says
  whether the person will read it: a mute's and a required new username's reason are shown to them, a ban's and a blocked
  connection's aren't. Only a required new username needs a reason. "Tell the room" is off until it's chosen and quotes the
  server's own sentence. Taking something back (lifting a mute or a ban, moderator rights) happens right away.
- **One POST per decision**, never resent. Then the profile is read once, which refreshes what's offered and settles a lost
  answer: done, or "That didn't go through." If that read fails too, nothing more is sent until **Check** has read it. A
  profile can't tell whether someone was signed out or a connection was blocked; the sheet says that the answer got lost.
- **When something ends** is counted on the server's clock (its `Date` header), so a phone with a wrong clock can't mute
  someone for a year.
- **Waiting.** Ending a visit, blocking a connection and requiring a new username share `MODERATION_ACTION`; the wait shows in
  the question. Muting, signing out and banning have no limit of their own.
- **Memory only.** The reason is never stored or logged. Leaving the screen drops the sheet; a decision that was already sent
  still finishes.

The queue of reports opens the same sheet ([reports](report-queue.md)). Not here yet: the rest of administration.

## Removing someone's message

- "Remove message…" is in a room message's actions, only where `message-mutations.php` says `can_moderate` for that message;
  missing means no. It's never there for your own messages, which you delete, and never in direct messages.
- The question says that the message and its file disappear for everyone and that the author is told a moderator did it. The
  optional reason goes into the server's log only, and the form says so.
- It's a third kind of author change in the conversation's own actor (`AuthorChangeKind.REMOVE`): one POST, never resent, the
  confirmed removal shown before any reload, and a lost answer kept as unknown until **Check the message** has read the room.
  The endpoint names no limiter, so it has no wait line of its own.
- A report about a room message offers the same, as long as the room still has the message. The report stays open; its number
  is the reason in the log, as on the website.

Tests: `MessageMutationProtocolTest`, `RoomAuthorChangeTest`, `ReportCaseProtocolTest`, `ReportCaseViewModelTest`.

**Delivery.** The question about a message and its ways in follow the sheet.

Tests: `ModerationProtocolTest` (every request, the clock, unusable facts), `ModerationViewModelTest`,
`ModerationPresentationTest` (captures `moderate-person-*` in `find-people-presentation`).
