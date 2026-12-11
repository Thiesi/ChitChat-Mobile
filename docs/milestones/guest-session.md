# Guest visits G1: the session

Design: [guests.md](../design/guests.md) (P-195 to P-198). Server contract: ChitChat v3.10.0 `docs/api/guest-access.md`.
This part is the protocol and the session state. It adds no screen and nothing starts a visit yet; G2 adds the entry, the
explanation and the guest's app.

- **Offer.** `PublicSession.guestVisits` is true only for an actual `guest_access: true` in `session.php`.
- **Start.** `SessionController.startVisit(acceptedRulesVersion)` makes one fresh `GET guest/challenge.php`, solves it as
  registration does, and sends one `POST guest/start.php`. It never resends. Only a 201 with a guest user is a visit.
- **Outcomes** are typed in `SessionState.guestStart`: the server's own refusals (not offered, paused, blocked, full, rules
  changed) keep the sign-in forms usable and set no session-wide wait. Rules changed and paused read the session again. A
  lost answer is `UNKNOWN`; only a session read settles it, into the visit or `NOT_STARTED`.
- **Phase.** A guest stays in `SessionPhase.GUEST`, apart from members. `SessionState.signedIn` means a member or a guest.
- **Access is closed by default.** `openAccess`, `refreshedAccess` and `joinedAccess` refuse a guest unless the caller passes
  `guests = true`, as each server endpoint opts in with `requireUserOrGuest`. Open: rooms (list, detail, join, leave), room
  history, pings, send, read, edit, delete and reactions, presence and the event stream, typing in rooms, profiles, ignoring,
  notifications, reports, attachment downloads, profile pictures, and agreeing to the rules. Closed: direct messages, uploads, search,
  @-completion, push, account settings, creating a room and passing on ownership.
- **The shared screens** ask `signedIn`, so rooms, conversations, notifications, profiles, reports and files already work for a
  guest. A guest writes and reacts only where the room's `guest_access` is `write`. Guests have a dashed pebble with neither
  picture nor colour. Copies shared with other apps stay for the visit, and push never sees one.
- **The visit isn't stored.** It never reaches the vault, push or the settings store (G2 records only that guests here
  agreed to the app's guidelines); it ends with the app's process at the
  latest. `visitEnds` is the server's latest end, or null when its time can't be read.
- **The end.** A visit the server ended leaves `endedVisit` with the guest's name until the next connection. The app doesn't
  say why, because it can't know.
