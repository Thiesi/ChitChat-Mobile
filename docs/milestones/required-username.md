# Choose a new username

A moderator can require a new username (ChitChat `docs/api/username-change.md`, read at b2791a0). The screen, wording
and outcomes follow [play-readiness.md](../design/play-readiness.md), "Required username change".

- **Discovery.** `SessionState.requiredUsername` comes from `user.username_change` on the session and every sign-in
  reply; only an actual `required: true` requires anything. The moderator's reason is plain text, never logged.
- **When it opens.** `UsernameViewModel` shows the chooser once per requirement. Not now holds until a write is refused
  for it, or until the conversation banner, the You row or the notification (`/choose-username.php`) asks for it. While
  the rules need accepting, only they show; the chooser follows from the session.
- **A refused write.** `403 username_change_required` stays the definite refusal it was (#438). The transport also counts
  it (`usernameRefusal`), fenced like the rules refusal. If the session already knows about the requirement, the chooser
  opens again; if it doesn't, one session read runs once the session isn't busy. Nothing refused is ever sent again.
- **Save** is one `account/username.php` POST under the `USERNAME_CHANGE` budget, after the local check of the documented
  rules. The returned name is adopted into the same session, which the server doesn't rotate. Taken, reserved and
  placeholder names read the same, as the server intends. A lost answer offers only **Check**, one session read.
- **The dialog** sits over the composed shell like the rules dialog, laid out above the keyboard in its own window.
- **Renames.** `user_renamed` is a known event now: it re-reads the lists and the open conversation, and the session when
  it's this account under another name. No cue marks a rename (presentation decision).

Not here: the moderator's side, and the `edit` icon for the Activity row.

Evidence: `SessionRepositoryTest`, `UsernameViewModelTest`, `NotificationDestinationTest`, `RealtimeEventPolicyTest` and
`ChooseUsernamePresentationTest` (the root journey and the captures `username-*` in `rules-presentation`). Live
acceptance needs a moderator on a test server.
