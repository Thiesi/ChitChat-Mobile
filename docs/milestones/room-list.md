# The room list

The first slice of the [lists restyle](../design/lists-restyle.md) (P-90 to P-92 for rooms). Direct messages, Activity and
search follow in their own slices and use the same row. No request, guard or membership rule changed.

## What people see

- Rooms are plain rows under **Your rooms**, **Invitations** and **Open rooms**, always in the server's order.
- A tap on one of your rooms opens its conversation. It used to take two taps. Any other room shows its details first, with
  Join. Touching and holding one of your rooms shows its details too, which is also how you leave it; a line under your
  rooms says so.
- A row shows the room's tile, its name, "4 here now" and its information line, the time of the last message, the unread
  count, and an @ when you were mentioned. A private room has a small lock.
- Pulling down refreshes, and so does the Refresh button at the end. **New room** stands beside "Your rooms" for people
  who may create one.

## Rules for later changes

- `ListRow`, `ListSection` and `RoomLantern` (`core/ui/ListRow.kt`) and `listTime` (`core/ui/ListTime.kt`) are shared.
  They decide nothing.
- A row is one TalkBack node. Its content description gives the whole row in a sensible order, so anything new on a row
  must be added there too.
- `active_count`, `last_activity_at` and `unread_mention_count` come only with the list the app already fetches. Missing or
  null means unknown and shows nothing, and so does a zero. Nothing polls for them.
- "Here now" and the glow are a snapshot, so they disappear while the list may be out of date. The glow never appears
  without the words. The unread count and the @ are a backlog and stay.
- The last message's time includes people you ignore, so it's only ever a time: no sender, no preview, no "new message".
- Opening one of your rooms isn't blocked while the list refreshes. It goes through the same `openRoom` guard as before.
- While a room change is unconfirmed, pulling and Refresh are off. Only **Check room list** in the notice reads the list
  again, and nothing is resent.

## Different from the design

- **New room** is a text button in the section line, not a floating button. Few people may create rooms, and a floating
  button would cover the room number field and the last row.
- Room details are still a dialog. The bottom sheet comes with the [modals slice](../design/modals-restyle.md).
