# Guest visits G2: the app

Design: [guests.md](../design/guests.md) (P-195 to P-198). Builds on [G1](guest-session.md), the session.

- **Entry.** "Look around as a guest" on Server found, only while the server offers visits and isn't in maintenance. The
  next screen says what a visit is, then "Before you chat" shows the guidelines and the server's rules. **I agree** starts
  the visit with the rules version on screen. A later visit skips that page only if this phone already agreed to the current
  guidelines for guests there **and** the server has no rules of its own: every guest is new to the server.
- **One start.** While it runs, the form can't be left. Each refusal has its line; a lost answer offers only Check.
- **The guest's app.** Rooms, Activity and You. Direct messages, search, files, pings and account pages are left out, not
  disabled. Feature guards ask `SessionState.signedIn`; whatever is for members asks for `AUTHENTICATED`.
- **Rooms.** A guest writes and reacts only where `guest_access` is `write`. Elsewhere one line and the way to an account
  take the composer's place; Details stays.
- **You.** Name, latest end, the two-hour rule, Create an account (Sign in while sign-up is closed), Leave visit, then
  Appearance and About. Guests have a dashed pebble here, in the people list and on their card.
- **Leaving** always asks first, then signs out before anything else. For an account it opens the form on the same server.
  If the server didn't confirm the sign-out, the ordinary signed-out page says so and nothing opens over it.
- **The end.** Ten minutes before the latest end, one line says when (a lifecycle-bound one-shot, no countdown). Afterwards
  "Your visit has ended" never gives a reason. **Continue** reads the server again and shows Server found, which lists what
  it offers now; so the ended page has no buttons of its own for a new visit or an account.
- **On the phone.** The only record is that guests here agreed to the app's guidelines (server and version, no name), removed
  with the server. Copies shared with other apps stay until the visit ends and are deleted with it.
