# Manage room

Design: [administration.md](../design/administration.md), "Rooms" (P-208). For a room's owner and the roles that manage every
room (Super-Administrator, Administrator, Chat Administrator); the server decides again on every request.

- **Where.** "Manage room" in the room's details, in the room list and inside the room. Three screens: the room with its
  members and open invitations, **Room settings**, and **Invite someone**. Deleting a room stays on the website, and a line
  says so.
- **One read.** `admin/rooms/snapshot.php` on opening, on returning and on Try again. "Here now" is true for that moment, not
  live. A 403 or 404 takes the room off the screen and says why.
- **One change at a time**, each one CSRF POST, never resent. None needs a fresh proof of who you are. A confirmed change is
  applied to what's shown. A refusal that means the list is old (403, 404, 409) keeps its line and reads the room again.
- **A lost answer** reads the room once. That says what happened: done, or "That change didn't go through." If the read fails
  too, nothing more can be sent until **Check** has read the room.
- **Settings** send the whole room. What's typed stays while the room's screens are open, also through a new read; **Discard
  changes** goes back. The guest choice only counts while the room is public without a minimum age, and a line warns before a
  save that shuts guests out. The quiet time is chosen in minutes and hours; a time set elsewhere stays in the list.
- **Members.** Make or remove a moderator, or remove someone, after a question that can also tell the room (the server's own
  sentence, shown word for word). The owner and the person themselves have no choices, only the reason. From eleven people
  on there's a filter.
- **Invite someone** looks names up on an explicit tap (`ROOM_INVITABLE_USER_SEARCH`), then asks (`ROOM_INVITE`). Both waits
  have their own line.
- **Leaving** drops everything; a change that was already sent still finishes. Nothing about a room's people is stored or
  logged.

- **New room** (for the roles that may create one) uses the same form, full screen over the list. Its short name (the server's
  room key) follows the room's name until it's typed by hand. The guest choice is kept while the room doesn't qualify, but not
  sent. A refusal about one field shows under it; a lost answer offers only the check of the list.

Not here yet: an Ownership section in Room settings (the transfer stays in the room's details), and ending guest visits.

**Delivery.** The requests and `ManageRoomViewModel` came first, with nothing new on screen. Then the room form
(`RoomFormFields` in `RoomSettingsForm.kt`): New room uses it now, with a short name that follows the room's name until it's
typed by hand, the quiet time as a choice, and each refusal under its own field. Manage room's screens and their ways in
follow, with the same form for a room's settings.

Tests: `RoomHttpTest` (the five writes, the snapshot, the lookup), `ManageRoomViewModelTest`, `RoomsViewModelTest` and
`RoomsJourneyTest` (New room's form).
