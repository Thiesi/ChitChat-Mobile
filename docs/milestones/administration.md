# Looking after the server

Design: [administration.md](../design/administration.md) (P-205 to P-207, P-209). Server contract: ChitChat v3.10.0,
`docs/api/admin.md`.

- **Where.** The You tab's "Looking after {installation}" section, which already had [Reports](report-queue.md), gets
  **People** and **Server status** for Administrators and Super-Administrators, **Lockdown** for Super-Administrators, and
  **More on the website** (roles, password resets, the audit log, all settings). Roles are only hints for what to show; the
  server decides on every request, and a 403 replaces the screen's contents. The website opens only through the choice that
  names where it goes. Managing a room stays where it is, in the room's details.
- **People** is a search for the start of a username, a filter with the server's counts, two orders and More. Typing asks
  for nothing: Search does, or the keyboard's own Search key. Every choice starts over, and another list's rows never stand
  in. A row says the one thing that matters: a ban, then a mute, then a closing account, then the last sign-in; a server-wide
  role comes first. Something no username can start with isn't sent.
- **A person.** One profile read and one directory read by their current name: the active ban with its reason and who set
  it, the active mute, a closing account, when they joined and last signed in. **Moderate {name}…** opens the sheet from
  [moderating in place](moderation-in-place.md), which says what may be done and does it; what it changed is read again once
  it closes. **Reports about {name}** opens the reports with only theirs.
- **Server status** is read on opening, returning and Refresh. What needs someone comes first (an overdue cleanup, delayed
  notifications, a failed or overdue backup), then the figures. Numbers and times only. A value this app doesn't know is left
  out, never guessed.
- **Lockdown** says what it does before it does it. Turning it on, changing it and turning it off are one POST each through
  `withStepUp`, never resent. Signing everyone out is a switch that starts off. The message is optional (500 characters,
  never cut off) and stays saved when the lockdown ends. A lost answer is settled by one read; if that fails too, nothing more
  is sent until **Check** has read it. Leaving while the proof is being asked for drops the change; one that was sent
  finishes, and its answer reaches nobody.
- **Waiting.** The list has its own budget, `ADMIN_USER_SEARCH`, and shows its wait in place.
- **Memory only.** Names, reasons, the search and the lockdown message are never stored or logged, and go with the screens.

On the website on purpose: global roles, password resets, the audit log, deleting and restoring rooms, the rules editor and
all other settings.

**Delivery.** The requests and the models come first, with nothing new on screen. The screens and their rows in the You tab
follow.

Tests: `AdministrationProtocolTest`, `AdministrationViewModelTest`.
