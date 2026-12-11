# Room commands, and writing to someone from a room

The website's commands (`public/assets/js/slash-commands.js` and `app.js`, read at b2791a0), in the app's own way, plus
the everyday path they share: from someone in a room to a conversation with them.

## Commands

- **Only a message reaches the room.** `composerIntent` decides what Send does with a draft. `/me`, `/ping` and `/shrug`
  are messages; `/dm`, `/topic` and `/help` never are, and `ConversationViewModel.send` refuses them by itself too, whatever
  the screen does. Text that isn't a command goes out exactly as typed.
- **`/me` and `/ping` are sent in lower case with one space.** The server reads only that; a phone keyboard's
  `/Ping Ann …` must never go to the whole room.
- **`/shrug`** adds `¯\_(ツ)_/¯`. The field keeps what was typed until the server confirms, also after a lost answer.
- **`/dm name message`** looks the person up (one GET, the exact name in any case) and opens their conversation with the
  message in its field. Nothing is sent from the room: the direct conversation sends it, with its own rules for lost
  answers, blocks and privacy. (The website sends at once.) Something unsent there is never replaced: the room says so
  and keeps the text. Editing the draft or leaving the room forgets the lookup, so nothing opens later by itself.
- **`/topic text`** opens the room's settings with the info line filled in. Saving is the settings form's one POST. Only
  for someone who can manage the room.
- **`/help`**, and "Commands and formatting" in Details, lists what this person can use in this room.
- **The list** above the field shows while the field holds only `/` and the start of a word. A tap writes the command (Help
  opens the help) and never sends. Like the name suggestions it needs room: with large text or little height it isn't
  there, and Details has the same help.
- Guests have `/me`, `/shrug` and `/help`. Captions, direct messages and edits stay literal, as on the website.

## From a person to a conversation

- The profile card opened in a room offers **Message {name}**, for members, never for your own card, a guest, or over that
  person's own conversation. It opens the conversation and sends nothing.
- Each person in the list of who's here opens their profile card.

## Suggestions while the keyboard is composing

Phone keyboards mark nearly every word as composing while they still offer corrections. Suggestions used to wait for that
to end, so on a phone the names disappeared with the first letter after `@`. `mentionToken` now reads the word either way;
taking a suggestion replaces the word and ends the composition. Tab's name cycle still waits for it.

Evidence: `RoomCommandsTest`, `ComposerCompletionTest`, `ComposerCompletionUiTest`, `ConversationViewModelTest`,
`DirectStateTest`, `ManageRoomViewModelTest`, `ProfileJourneyTest` (the real app), and the captures `sheet-*-help` and
`sheet-*-commands`. Trying the suggestions with a real phone's keyboard is pending.
