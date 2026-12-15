# Sharing into ChitChat

ChitChat stands in Android's share sheet for one text, link, photo or file. The person chooses a room or a direct
conversation, and what they shared waits in its message field. **Nothing is ever sent without Send.**

## What happens

1. `ShareEntryActivity` (`ACTION_SEND`, any type) is the only exported handler: no UI, no history, not in recents. It puts
   the share into the process's `PendingShare` and starts MainActivity like a server link does. Like the link and browser-return
   entries it runs in a task of its own (`taskAffinity=""`): as the root of the app's task a cold entry made a second,
   identical share only bring that task forward (it never arrived) and hid the app from Recents.
2. Signed in, the **Share** screen opens over whatever was on screen. It shows the file's name and the start of the text,
   and lists the joined rooms and the people with a conversation, with a search from nine places on. A room or person the
   server has already said can't be written to isn't listed.
3. Choosing one opens it. The text goes under whatever is already written there. The file becomes a picked file and takes
   the paperclip's own path: one read, location removal, the same limits and the same card.
4. Going back drops the share. While nobody is signed in it waits, and the screen opens after the sign-in.

## Rules

- **One at a time.** A newer share replaces one that hasn't been placed. Several files at once aren't offered, because a
  message holds one file.
- **Memory only.** The address, name and text are never logged, saved or put into a route. Once the process is gone, so is
  the share.
- **Only another app's content is opened.** `sharedAddressAllowed` takes `content:` addresses only and refuses everything
  of this app's own, also behind a user prefix. Otherwise a sender could have the app attach its own files.
- **The right to read follows MainActivity.** Android ties it to the screen it was given to, so the entry passes it on with
  its own intent. When MainActivity is gone the file can't be read any more, and the card says so.
- **The share stays until it's in.** Turning the phone while the conversation loads loses nothing. Leaving the conversation
  drops what hasn't gone in yet.
- **Guests** can share text, and only to rooms that let guests write. The screen says that the file stays behind.
- A file is never put over another one: "There's already a file here, so the shared one wasn't added."
- More than 20,000 characters aren't taken over. Anything longer than a message holds can be shortened before sending.

No server change and no new request. Opening the Share screen loads the room list and the conversations as their tabs do.

## Tests

`PendingShareTest` and `SharePlacesTest` (unit), `ShareJourneyTest` (the real root, rooms and direct messages),
`LinkEntryTest` (the entry, with a second package that shares its own protected file), `SharePresentationTest` (captures
`share-in-*`).
