# Choice sheets

Everything that offers several things to do about one subject is now a bottom sheet: near the thumb, with an icon and a
plain name per choice. It follows [modals-restyle.md](../design/modals-restyle.md) "Choice sheets" (P-110 to P-115).

## What changed

- **Sheets:** message actions, reactions and who reacted, the profile card, attach, reply options, who's here, private
  pings, saved drafts, an announcement, a room's details, and "What works in this preview" before signing in (at 200% it
  used to open at half height).
- **Details** (the button at the top of a room, beside the message field in a direct conversation and in a compact room):
  what needs attention first, then the choices as rows, then what the server does with direct messages, in full. A room's
  sheet carries its name and description, who's here, jump to latest, refresh, private pings and unsent drafts; a direct
  conversation's carries the person, their profile, jump to latest, refresh and block. Suggestions that don't fit beside
  the keyboard still appear here.
- **Still dialogs:** decisions (leave, delete, block, replace a file…), forms, and the ignore choice.
- **`ChoiceSheet`** (`core/ui`) is the only bottom sheet. It opens fully, is at most 90% of the window high, scrolls
  inside, and closes with the Close button (an X at the top), Back, a swipe down or a tap outside. There's no Cancel row.
  A busy sheet refuses all four. When the caller keeps a sheet that was swiped away, it comes back, so nothing invisible
  covers the screen. With Pure black it has a thin edge.
- **`SheetRow`:** a 24dp icon, a label of any length, at least 52dp high. Red only for a choice that removes something.

## Message actions

Title: who and when; below it one line of the message's own text (not for a hidden or changed message). Then the six
reactions in a row, then Reply, Copy, Save, Share, links, Reactions, View profile, the person's options, Edit, Delete,
Report.

A tap on a reaction in the row is one explicit Add or Remove (its spoken label says which), through exactly the picker's
own request, guards and recovery: one POST, never resent. While it runs no picker shows; when it fails or isn't confirmed
the picker opens with its usual message and Check history.

## What didn't change

Reading and typing stay suppressed while a sheet is open, dismissals stay bound to the original request, a rotation keeps
the sheet, and leaving retires it. Every test tag stayed, except that a sheet's Close is `sheet_close` (or the older
`profile_close` and `reaction_close`).

## Tests

`ChoiceSheetPresentationTest` (Back, busy, a refused dismissal, the reaction row, and captures of nine sheets in
`you-presentation`), a new `RoomReactionJourneyTest` case for the row, and the existing journeys through the new Close.
