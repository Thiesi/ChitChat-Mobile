# The frame around a conversation

The header, notices, jump pill and input field of the [transcript restyle](../design/transcript-restyle.md) (P-85, P-86,
P-216). The messages themselves are the [message bubbles](transcript-bubbles.md) slice. No request, guard, read rule or
send rule changed.

## What people see

- **The top bar names the conversation.** It shows the room's tile and name with "12 here", "Just you here", "You're
  reading this room" or "Who's here is unknown while offline" under it. A direct message shows the person and "Not
  end-to-end encrypted". A tap opens the details, which also keep their button beside the message field.
- **Nothing routine stands above the messages any more.** Refresh, private pings, unsent drafts, who's here and how long
  messages are kept are in the details. Only what needs attention stays above the messages: an error, a message or change
  the app isn't sure about, not being in the room yet, being muted or blocked.
- **Being unsure looks like a warning and says what to do:** "Not sure your last message arrived. Your text is kept. Check
  history before sending it again." with **Check history**, then **Allow sending again**.
- **A round "Latest" button** appears over the messages when the newest one isn't in view. It says "New messages" when
  there are some.
- **The message field** is a plain rounded field with "Message" inside, without the small floating label.

## Rules for later changes

- A conversation reports its bar through `ReportConversationBar` (`core/ui/ConversationBar.kt`). The bar uses a report only
  from the current navigation entry, and the name only from the loaded context of that room or person. Until then it keeps
  the generic title.
- "Here" counts this person too and comes only from current presence after entering. Offline, updating and not entered say
  so. The glow needs somebody else and the same current presence.
- "Not end-to-end encrypted" must stay visible in a direct message's bar. Retention and inspection stay in the details.
- `header(inDetails)` (rooms) and `ThreadFeedback(inDetails)` (direct messages) hold everything once. What's above the
  messages is always a part of what the details show.
- **Check history** is the explicit history check the duplicate-risk choice needs (rooms: `refresh()`, direct messages:
  `latest()`). Neither button of that notice sends anything.
- The list stays at its very end when the keyboard, a reply or a notice takes space from it (`StayAtEnd`); anywhere else
  what's being read keeps its place. The pill shows only once nothing of the newest message is in view, and at the end of an
  older range the list keeps room for it after the last message, so it never takes that message's taps.
- The pill is the same explicit `latest()` as in the details. It isn't shown in a compact window, is never proof of reading,
  and waits 300 ms so that following a new message doesn't flash it.
- An empty header measures 0 and gives the wait line nothing (`headerContent` starts at -1, "not measured yet").
- The field's placeholder is its name while it's empty; a filled field carries the same words as its description (#331b).

## Different from the design

- The line under a room's name doesn't give the number of members, because the server doesn't send it with a room.
- The placeholder is "Message", not "Message {room}". The name stands in the bar.
- The duplicate-risk choice stays in the notice instead of a dialog. It only unlocks Send, so nothing can be sent by
  mistake there.
- The details are still a dialog. The bottom sheet comes with the [modals slice](../design/modals-restyle.md).
