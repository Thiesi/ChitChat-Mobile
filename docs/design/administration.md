# Administration (M7): presentation specification

Status: presentation spec for server administration on the phone, written ahead of the M7
engineering slices (technical lead, 2026-11-09). It's grounded in the ChitChat API at main
`c56a2b1`: `admin.md` (users, the #191 directory fields, audit filter), `rooms.md`,
`system-settings.md`, `guest-access.md` and `docs/operations/observability.md`. Vocabulary
matches the web's Stewarding rework (#191, web S6 #172), as agreed with the CC visual lead.
Mockup: `StaffPeople` on the canvas. Moderation (the Reports queue, acting on a person) is in
moderation.md.

**Minimum server version.** The #191 fields (directory `counts`, `next_cursor`, `active_ban`,
`active_mute`, `closing`, and the subject case counts) shipped in v3.5.0 and are inside CCM's
minimum server version (3.10.0 since 2026-11-14). The staff screens rely on them. There's no fallback
for older servers and no per-field version check (one rule: the minimum version).

## What belongs on a phone

An administrator on a phone is usually responding to something: a report, a troublemaker, an
outage. The app covers those moments, and leaves long-form or rare, consequential work to
{installation}'s website.

| In the app | Web only |
|---|---|
| Reports queue and decisions (moderation.md) | Whole-conversation DM inspection and edit-history review (moderation.md) |
| People directory (read view), a person's staff facts, mute, ban, lift, sign out everywhere | The audit log (including per-person audit), global role changes, administrator password reset |
| Room settings, members, moderators, invitations, for rooms you manage | Room deletion and restore |
| Server status (read only) | System settings: retention, registration, guest access, MFA policy, application name |
| Maintenance lockdown on/off (Super-Administrators, behind step-up) | Registration protection, the rules and privacy document editor |

Where a web-only task would naturally be looked for, the app shows a muted line, "**Do this on
{installation}'s website.**", with an explicit **Open website** text button (HTTPS origin only,
never opened automatically). It never pretends the feature doesn't exist.

## Stewarding

The staff area (moderation.md, "Entry"), titled **Stewarding** with the subline "{installation}
· {name}, {role}". Steward-colored throughout. Rows appear only for the viewer's powers:

- **Reports** (queue access);
- **People** (Super-Administrators and Administrators);
- **Rooms** (global room administrators, and owners of at least one room);
- **Server status** (Administrators and up);
- **Maintenance lockdown** (Super-Administrators).

**As built** ([administration](../milestones/administration.md)): the section sits on the You tab and is called "Looking after
{installation}"; there's no separate Rooms row, because the Rooms tab already leads to Manage room. "Closing" reads
**Leaving**, "ID" reads **Oldest accounts first**, and the lockdown is a form dialog like the moderation forms. The website
row lists everything that stays there.

## People (mockup `StaffPeople`)

- **Search:** a username prefix field (case-insensitive and literal, up to 32 characters).
- **Filter chips with counts:** **Everyone**, **Staff**, **Banned**, **Muted**, **Closing**, for
  example "Banned · 3". The counts follow the search and ignore the selected chip (server rule).
- **Sort:** **ID** (default) or **Recently signed in** (newest first, never-signed-in last).
- **Rows:** pebble, username, role badges (steward style), then one secondary line, the most
  important fact first:
  - "Banned until {date}" (or "Banned"), in rose;
  - "Muted everywhere until {date}", or "Muted in {room}" plus "and {n} more rooms";
  - "Closing on {date}" (from `closing.purge_at`);
  - otherwise "Signed in {relative time}" or "Never signed in".
- **Paging:** **More** from `next_cursor`. Changing search, chip or sort starts over. The list
  doesn't claim a frozen order: sign-in sorting can shift while someone is paging (server note).
- These fields are guaranteed by the minimum server version (above). A response missing them
  is a server problem shown with the existing status ladder, never a reduced directory.
- Guests aren't in the directory (server rule). Guest actions live on their profile cards.

**A person (staff view)** opens from a row: the profile card's facts, plus:

- roles, "Joined {date}", "Last signed in {date}" or "Never signed in";
- **Active ban:** reason, "by {name}", "since {date}", "until {date}" or "until lifted", with
  **Lift ban**;
- **Active mute:** scope and "until …", with **Lift mute** (room mutes list their room);
- **Closing:** "Their account closes for good on {date}. Until then they can restore it.";
- **Reports about them:** the subject counts (moderation.md, History), which open the filtered
  queue;
- actions from `profile.moderation.everywhere` only: **Mute everywhere**, **Sign out
  everywhere**, **Ban** (forms and disclosures in moderation.md);
- web-only lines: "Roles, password reset and this person's audit history: do this on
  {installation}'s website."

## Rooms

- **List:** rooms the viewer can manage (global room administrators: every listed room; owners:
  their rooms), from the existing room list, in server order. Deleted rooms aren't listed.
  "Deleting and restoring rooms: do this on {installation}'s website."
- **Room settings** (also reachable as **Manage room** from room details for owners), a form
  screen with **Save**:
  - name, info line, visibility (public, unlisted, private, with their existing explanations),
    minimum age, inactivity timeout (the existing presets), guest access (closed, read, write;
    only for public rooms without a minimum age);
  - closing a room to guests or adding a minimum age shows: "Guests in this room will be
    removed now.";
  - the request sends the complete editable state (server rule). It's never retried, and Unknown
    re-reads the room before showing the form again.
- **Members** (from the room snapshot): pebble, name, room role, "joined {date}", and a presence
  dot when connected. Row actions, by rank: **Make moderator** / **Remove moderator**, **Remove
  from room** (with "Tell the room" and the verbatim announcement, as in moderation.md). The
  owner can't be removed and has no actions.
- **Invitations:** pending invitations with the inviter, plus **Revoke**. **Invite someone**
  searches with the room-scoped search (2–32 characters; members and already-invited people are
  excluded), then confirms "Invite {name} to {room}?".
- **As built** ([room-management.md](../milestones/room-management.md)): **Manage room** is a screen of its own, reached from
  the room's details, with rows to Room settings and Invite someone above invitations and members. Choices open in a sheet,
  not inline. "Revoke" reads **Withdraw invitation**. The quiet time is chosen in minutes and hours.
- **Transfer ownership** (ChitChat#273, v3.9.0; **in v1**, presentation lead with the
  technical lead, 2026-11-12, because "owners can't leave" would otherwise trap an owner):
  - **Gating:** the endpoint is guaranteed by the minimum server version (3.10.0; first
    raised to 3.9.0 for this by the technical lead on 2026-11-12; one rule, server-update.md),
    and CCM never probes it or falls back on a 404. Who may hand the room to whom comes from
    the v3.10.0 viewer flags (ChitChat#302; presentation lead with the technical lead,
    2026-11-14): each member row of `admin/rooms/snapshot.php` carries
    `can_transfer_ownership`, meaning "allowed now, after step-up". A room's owner can load
    that snapshot for their own room, as can Super-Administrators, Administrators and Chat
    Admins. The flags are hints: they can be stale, and for an owner they ignore bans. The
    outcome lines below decide, and the app never re-checks a flag before submitting. There's
    no role-based fallback. `can_take_ownership` (self-takeover) stays unused.
  - **Where (v1):** the owner explanation "Owners can't leave their room. Hand it to someone
    else first.", shown in place of Leave. Until the header room details sheet
    (room-presence.md) is built, it lives in the Rooms directory's room detail dialog, where it
    replaces the old "Room ownership cannot be transferred here…" line; the header sheet
    inherits it when it ships (technical lead and presentation lead, 2026-11-14). A
    **Transfer ownership…** row shows there only when at least one member row has
    `can_transfer_ownership` true. When none do, the owner sees "No one in this room can take
    it over right now." in place of the row. Administrators reach it the same way.
    - **Loading the flags:** one `admin/rooms/snapshot.php` GET when the dialog or sheet opens,
      and only for the room's owner or a viewer with a global room-management role (never for
      ordinary members). While it loads, the explanation shows alone, with no spinner or
      placeholder row. A network or server failure shows "Couldn't check who can take
      over." with **Try again** (one explicit GET, never automatic), and no row. A `403`
      means the viewer no longer manages the room (for example, it was handed on meanwhile):
      no row and no Try again, and the room is re-read once so the dialog shows its current
      state. A `404 room_not_found` takes the existing room-unavailable path.
    - **Stacking:** Transfer ownership… opens the picker in place of the dialog, never over
      it. Back or Cancel returns to the dialog or sheet. An **Ownership** section in Room settings ("Owner:
    **{name}**" and the same row) comes with Room settings later; it isn't a v1 prerequisite.
  - **Choose:** a full-screen picker titled "Transfer ownership", listing only the members whose row has
    `can_transfer_ownership` true, with pebble, name and room role, and a local filter field
    ("Filter members") when there are more than 10. Rows that are false or missing aren't listed, never shown
    disabled, and the app never explains eligibility it can't know.
  - **Confirm:** a level-3 decision dialog, "**Make {name} the owner of {room}?**"
    - owner acting: "{name} gets full control of the room: its settings, moderators and
      members. You'll stay in the room as a moderator and can leave afterwards. You can't
      undo this yourself.";
    - administrator acting: "{name} gets full control of the room. {owner} stays in the
      room as a moderator.";
    - buttons **Cancel** and **Make owner** (`signature`, not `error`: nothing is deleted).
  - **Step-up:** the request goes through `withStepUp` (only `403 step_up_required`, one
    retry after confirmation), never another retry. The step-up dialog is titled "Confirm
    it's you to transfer this room" (every step-up dialog names its own action; see
    [step-up titles](../milestones/M2b-step-up-export.md#per-flow-step-up-titles)).
  - **Outcomes** (never resent; every refusal keeps the picker's choice so the person can
    pick again):
    - success: the room is re-rendered from the returned `room`, and the picker closes back
      to the dialog or sheet it came from. An owner who handed the room on sees "**{name}** now owns
      {room}. You're a moderator now." (level 1) and now has Leave room. An administrator
      sees the sheet with the new owner;
    - `409 already_owner`: "{name} already owns this room." and the room is re-read;
    - `409 transfer_target_not_eligible`: "**{name} can't own this room.** Choose someone
      else." It never gives a reason: for an owner the flags ignore bans, so this covers a
      banned member without revealing the ban (rooms.md "Bans"). The person stays listed
      after this refusal, because hiding them would hint at the cause;
    - `404 membership_not_found`: "{name} isn't in this room any more." and the member list
      is re-read;
    - `409 ownership_changed`: "**The room's owner or members changed.** Check the room and
      try again." with **Check room** (one room GET, then the picker reopens on the fresh
      list);
    - `403 forbidden`: "You can't hand on this room." and the room is re-read (this covers
      a room that was handed on meanwhile and an owner whose role is higher);
    - `403 birth_date_required` / `minimum_age_not_met` can't occur here, because CCM never
      offers an administrator's self-takeover;
    - unknown (no response): "**Not sure the transfer went through.**" with **Check room**,
      which re-reads the room once and shows its owner. Nothing is resent. If the person
      leaves the picker before checking, the room detail dialog shows the same line and
      **Check room** in place of Transfer ownership… until the room has been checked.
  - **Later (not in v1):** an administrator taking over a room they aren't in (naming
    themselves, ChitChat#273). That stays on the website.

## Server status (read only)

From `admin/system-status.php` (Administrators and up). No usernames, bodies, names of files or
addresses are ever shown (server rule).

- **Version:** application version and environment.
- **Health:** database status and query time, database size, file storage used and free.
- **Activity:** live connections and distinct people connected, people present in rooms,
  failed sign-ins in the last 24 hours.
- **Maintenance:** last run and last successful cleanup. When cleanup is overdue, a honey
  level-2 notice: "Maintenance hasn't completed recently. Ask whoever runs the server to check
  it."
- Rate-limit tables and other detailed figures: "More detail is on {installation}'s website."
- Refreshes only on entry and with an explicit **Refresh**.

## Maintenance lockdown (Super-Administrators)

An emergency switch, so it's on the phone, behind step-up.

- **Status card:** "Lockdown is off", or "**Lockdown is on** since {time}", with the message
  people see.
- **Turn on** opens a form screen:
  - the message people see (optional, up to 500 characters; empty uses the server's default
    text);
  - a switch "**Also sign everyone out now**" (off by default), with "Everyone except
    Super-Administrators is signed out at once and sees your message.";
  - what lockdown does, in plain words: "Nobody can sign in or create an account except
    Super-Administrators. People already signed in keep working unless you sign them out.";
  - **Turn on lockdown** (`error`), through `withStepUp`.
  - Success: "Lockdown is on. {n} people were signed out." (the count only when the switch was
    on).
- **Turn off:** a decision dialog, "Turn off lockdown? People can sign in again.", then
  `withStepUp`.
- Unknown results re-read the lockdown status. Nothing is resent.
- While lockdown is on, every member sees the existing lockdown notice (status-presentation.md),
  including this administrator.

## Tests

- **Unit:** Stewarding rows per role; chips, counts and cursor reset on any change; the
  row secondary-line priority; staff facts from
  `active_ban`, `active_mute` and `closing`; room settings send the full state; guest-removal
  warning conditions; lockdown sign-out count only when requested; no automatic resend
  anywhere; web-only rows never open a browser by themselves.
- **Compose:** steward styling; lockdown form copy and the `error` action; status overdue
  notice.
- **Native:** search, reason, message and room fields follow the native input contracts.

## Acceptance

| ID | Requirement | Verify |
|---|---|---|
| P-205 | Stewarding shows only the rows the viewer's role allows. Web-only tasks show "Do this on {installation}'s website." with an explicit Open website, never an automatic browser. | U, C |
| P-206 | People uses search, the Everyone/Staff/Banned/Muted/Closing chips with server counts, the two sorts and cursor paging, and relies on the minimum server version (3.10.0), which includes #191 (no older-server fallback). Rows show the most important restriction or sign-in fact. | U, C |
| P-207 | A person's staff view shows roles, dates, active ban and mute, closing date and report counts, with only the server-allowed everywhere actions. Roles, password reset and audit stay web-only. | U, C |
| P-208 | Room settings send the full editable state, warn before removing guests, and never resend. Members and invitations follow the ranks. Delete and restore stay web-only. | U, C |
| P-217 | (Endpoint guaranteed by the 3.10.0 minimum; no probe or fallback.) Transfer ownership is reached in v1 from the owner explanation in the Rooms directory's room detail dialog (the header room details sheet inherits it). The flags come from one snapshot GET for owners and room-management roles only; while loading only the explanation shows, a network or server failure shows "Couldn't check who can take over." with an explicit Try again; a 403 hides the row and re-reads the room; a 404 takes the room-unavailable path. The row shows only when at least one `admin/rooms/snapshot.php` member row has `can_transfer_ownership` true, and otherwise reads "No one in this room can take it over right now." The picker lists only those flagged members (no disabled rows, no role fallback); flags are hints and are never re-checked before submitting. It confirms with the actor-specific dialog, goes through `withStepUp`, and is never resent. already_owner, transfer_target_not_eligible (no reason given, the person stays listed), membership_not_found, ownership_changed, forbidden and unknown each show their own line, and the re-reads are explicit. A former owner returns to the room details sheet as a moderator. Self-takeover stays web-only. | U, C |
| P-209 | Server status is read-only and shows no personal data. Lockdown is Super-Administrator-only, explains its effects, needs step-up, and reports the sign-out count. | U, C |
