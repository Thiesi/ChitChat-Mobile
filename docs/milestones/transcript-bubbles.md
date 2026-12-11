# Message bubbles in rooms and direct messages

The first slice of the [transcript restyle](../design/transcript-restyle.md) (P-80 to P-82, P-84). Presentation only:
no ViewModel, request, guard or authorization changed. The composer, its notices, the header and the jump pill follow in
their own slices.

## What people see

- A message is a bubble in both rooms and direct messages. Your own sit on the right in the outgoing color, everyone
  else's on the left. In rooms, the name stands above a run's first message and the person's pebble beside its last one.
- Messages from one person within five minutes form a run. A day change, the "New" line, and every deleted, `/me`, system,
  ignored or requested message splits it.
- A bubble shows the clock time, "edited", and "read" in direct messages. The day stands above the first message of each
  day. The full date, the sender and the note about earlier versions are in the message's actions.
- A tap or a long press on the bubble opens the message's actions, as before. In rooms these now include **View profile**
  and the ignore choice, so every message reaches both, not only the ones with a pebble or a name.
- A direct message no longer says "Sent": a message only appears once the server has confirmed it.

## Rules for later changes

- `transcriptPlaces` (`core/ui/TranscriptRuns.kt`) is the only place that decides runs and day separators. It's pure and
  affects nothing but the look.
- One message is one list item with its old key. The separator, the "New" line, the chit and the reactions are inside it,
  so read proof still measures the whole message.
- The pebble, the name, the TalkBack actions and the actions dialog call the same two functions (`openProfile`,
  `openIgnore`), with the guards the old buttons had.
- A bubble is one TalkBack node: sender, text, time, state (A-06). The sender comes from the bubble's own `text`
  semantics. Nothing merged into a bubble may set a content description, because TalkBack would read that instead of the
  message. The reply quote, a received file and their buttons are nodes of their own.
- On an own bubble, links and the caption use `onOutgoing`. Quotes, code and files sit on `surface` in every bubble.
- A `/me` line or a system notice has no bubble. A `/me` line can still carry a reply, a file and "edited".
- Width: four fifths of the transcript, at most 600dp (A-12), and the full width from 150% text size on.
