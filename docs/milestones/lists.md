# Rooms, direct messages, Activity and search as plain lists

The [lists restyle](../design/lists-restyle.md) (P-90 to P-96, P-215, P-218). No request, guard, read rule or membership rule changed.

## What people see

**Everywhere:** plain rows instead of cards, a short time ("14:02", "Yesterday", "Tue", "12 Oct"), and pulling down to
refresh (except search). Each list keeps a Refresh button for a keyboard, a switch or TalkBack.

**Rooms**
- Rooms stand under **Your rooms**, **Invitations** and **Open rooms**, always in the server's order.
- A tap on one of your rooms opens its conversation. It used to take two taps. Any other room shows its details first, with
  Join. Touching and holding one of your rooms shows its details too, which is also how you leave it; a line under your
  rooms says so.
- A row shows the room's tile, its name, "4 here now" and its information line, the time of the last message, the unread
  count, and an @ when you were mentioned. A private room has a small lock.
- **New room** stands beside "Your rooms" for people who may create one.

**Direct**
- A row shows the person, the last message and the unread count. Your unsent draft stands in place of the last message.
- Every draft is also listed under **Drafts**, with its own Discard button. That button still asks first.
- "Account no longer active", "You blocked this person" or "Messaging unavailable" starts the line where it applies. The
  conversation still opens.
- The not-end-to-end-encrypted line stays at the top, with Messaging details.

**Activity**
- A tap on an entry opens what it's about. A tick marks it as read. Unread entries have a tint and a dot.
- The server's text is never cut.

**Search**
- All, Rooms and Direct stand under the search field, so nobody has to open the details to choose.
- A result shows the room's or person's tile, the found text with its matches marked, who wrote it and when. A tap opens it.

## Rules for later changes

- `ListRow`, `ListSection`, `RoomLantern` and `MentionMark` (`core/ui/ListRow.kt`), `listTime` (`core/ui/ListTime.kt`) and
  `PullRefreshList` (`core/ui/PullRefresh.kt`) are shared. They decide nothing.
- A `ListRow` is one TalkBack node. Its content description gives the whole row in a sensible order, so anything new on a
  row must be added there too. An Activity entry instead reads its own text, with "Unread" first, and its
  "Mark as read" button names the entry.
- Above 1.3 times the normal text size, a row's time, unread count and @ stand under its text instead of beside it. Beside it, a
  date such as "Oct 12, 2025" left the name only a few letters (`ListRowTest`).
- `active_count`, `last_activity_at` and `unread_mention_count` come only with the room list the app already fetches.
  Missing or null means unknown and shows nothing, and so does a zero. Nothing polls for them.
- "Here now" and the glow are a snapshot, so they disappear while the list may be out of date. The glow never appears
  without the words. The unread count and the @ are a backlog and stay.
- A room's last-message time includes people you ignore, so it's only ever a time: no sender, no preview, no "new message".
- Opening one of your rooms isn't blocked while the list refreshes. It goes through the same `openRoom` guard as before.
- While a room change or a "mark as read" is unconfirmed, pulling and Refresh are off. Only **Check room list** or **Check**
  in the notice reads again, and nothing is resent.
- `peerState` shows at most one state. "Messaging unavailable" is neutral on purpose: the app never says or hints that the
  other person blocked someone.
- Opening an Activity entry never marks it as read, and marking it never marks the chat as read.

## Different from the design

- **New room** is a text button in the section line, not a floating button. Few people may create rooms, and a floating
  button would cover the room number field and the last row.
- Room details are still a dialog. The bottom sheet comes with the [modals slice](../design/modals-restyle.md).
- Finding a person stays a field at the top of Direct instead of a second screen. There are no filter chips: the drafts
  have their own section, and the unread count stands on each row.
- Activity isn't split into "New" and "Earlier". An entry would jump to another place the moment it's marked as read.
- An Activity entry has an icon for its kind, not the person's tile, because the server doesn't send who it was about.
