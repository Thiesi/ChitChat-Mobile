# Copy deck

Status: audit of every user-facing string in `app/src/main/res/values/` (556 strings across
`strings.xml`, `conversation.xml`, `direct_strings.xml`, `rooms.xml` and
`room_composer_strings.xml`) against [communication.md](communication.md)'s voice and status
ladder. Requested by the technical lead (issue #1). **Docs only**: Codex applies each group inside
the slice that already touches those screens. Strings not listed are fine as they are.

**Applied 2026-12-11** (`feat/plain-words`): the general, account, typing, draft, ignore, reply, export and direct-message
lines below are in the app, with the sentences shortened where a screen needed it. The strings files are the truth; the
"Current" column is history. The direct-message disclosures were reworded too and keep every fact: not end-to-end
encrypted, how long messages are kept, who can read them and their earlier versions. An ended sign-in now says when it was
ended from another device (`session_revoked`), and a page that only lost its connection says that instead of
"not signed in". Left as they were: the anti-bot lines (#426 replaced them since), `presence_enter`, and the rows that need a
room or person in the sentence.

## How to use this deck

- Each slice section lists `resource name`, the current text, the proposed text, and notes.
  `{param}` marks a new format argument, which needs a small code change in the same slice.
- **Tests:** the "Tests asserting the exact text" column lists androidTest and test files that
  contain the current text as a literal. Those assertions must be updated in the same PR.
  Prefer switching them to `R.string` lookups or test tags, so future copy edits don't break
  journeys. Very short labels ("Private", "Message", "Refresh", "Account") may also match
  unrelated literals; check before editing.
- **Contract strings** (duplicate-risk consent, non-E2EE, retention and inspection disclosures,
  step-up, recovery, no-replay statements) are **not** in the slice tables. They are in the
  flagged section at the end and need the technical lead's sign-off first.
- **Development disclosures** ("not in this build" lines) stay as they are until the feature
  ships. `AGENTS.md` requires availability disclosures to stay accurate. Each slice updates its
  own. The general ones (`preview_limit`, `auth_preview_limit`, "What works in this preview") are
  gone since 2026-12-18: the app is a public release and nothing people expect is missing.

Voice reminders (communication.md):
- short, warm, plain;
- "you" over passive voice;
- no "please" and no exclamation marks in errors;
- installation name over "the server" where code can supply it. The name is
  `application.name` from the session (ChitChat#149), else the host; `{host}` in this deck
  means that display name. Where the real address is required (the operator note in
  server-update.md, invite links), specs use `{address}`, which is always the raw host;
- no internal terms (session events, canonical, reconcile, window, acknowledgement, ASCII).

## Onboarding slice (onboarding-restyle.md)

The onboarding spec's copy table already covers `welcome_title`, `welcome_body`, `server_hint`,
`save_server`, `invalid_server`, `https_required`, `server_origin_only`, `tls_error`,
`incompatible_server`, `server_unavailable`, `connected_to_server`, `create_account_title`,
`preparing_registration` and `registration_disabled`. Apply those as written there.

| Resource | Current | Proposed | Tests asserting the exact text |
|---|---|---|---|
| `checking_session` | Checking your server and session… | Looking for {host}… | — |
| `session_expired` | This session expired or changed. Sign in again. | You've been signed out. Sign in again. | — |
| `session_revoked` | (new) | You were signed out from another device. Sign in again. (settled, technical lead 2026-11-11; `401 session_revoked` or `forced_logout` `session_revoked`, account-security.md "Sessions") | — |
| `rate_limited` | Too many attempts. Please wait before trying again. | Too many attempts. Try again in a little while. (unknown delay) / Too many attempts. Try again in {wait}. (ChitChat#157, status-presentation "Waiting times") | — |
| `request_rejected` | The server rejected this request. Check your account or contact the server administrator. | Your server refused this. If it keeps happening, ask the person who runs it. | — |
| `redirect_error` | The server redirected this API request. Check the server address; credentials were not forwarded. | The server tried to send the app somewhere else. Check the address. Your password wasn't sent. | — |
| `mfa_setup_required` | This server requires MFA setup in the browser before this account can sign in. | This server needs you to set up two-step sign-in on its website first. | — |
| `providers_unavailable` | Signing in with another service isn’t available in the app on this server yet. | Applied with [browser sign-in](../milestones/browser-sign-in.md): shown only where the server doesn't offer it to the app. No password advice, since an account may not have one. | — |
| `maintenance_notice` | This server is in maintenance lockdown. Sign-in may be restricted. | {installation} is in maintenance. Signing in may not work right now. | — |
| `registration_policy` | An account is created on this server, not with the app publisher. The server decides your permissions. | Your account is created on {host}, not with the app maker. The server decides what you can do. | — |
| `username_change_required` | (new) | Choose a new username to send messages. (banner; play-readiness.md "Required username change", ChitChat#164 in v3.8.0) | — |
| `username_taken` | (new) | That username isn't available. Try a different one. (also reserved and placeholder-pattern names; never says why) | — |
| `username_change_not_required` | (new) | You don't need to choose a new username any more. | — |
| `username_policy` | Use 3–32 ASCII letters, numbers, dots, underscores or hyphens, starting with a letter or number. | 3–32 characters: letters (a–z), numbers, dots, underscores or hyphens. Start with a letter or number. | — |
| `password_policy` | Use 12–4096 characters without your username or control characters. The server checks the final password policy. | At least 12 characters, and not your username. Your server may have more rules. | — |
| `birth_date_explanation` | Birth date is optional. The server uses it for age-restricted rooms. | Optional. Only used for age-restricted rooms. | — |
| `registration_ready` | Anti-bot check ready. | Ready | AuthJourneyTest |
| `refresh_registration_check` | Refresh anti-bot check | Try again | AuthJourneyTest |
| `registration_check_failed` | The anti-bot check could not be completed. Refresh it before trying again. | That check didn't finish. Try again. | — |
| `registration_too_fast` | The server requires more time to fill in this form. Refresh the anti-bot check, wait a moment, then submit again. | That was a little fast for the server. Try the check again, wait a moment, then create your account. | — |
| `saved_server_invalid` | The saved server address was invalid and was not used. Enter your server again. | The saved server address couldn't be used. Enter your server again. | — |
| `settings_error` | Could not read or save your settings. Please try again. | Couldn't load or save your settings. Try again. | — |
| `forget_body` | Remove the saved server address from this device. | This removes the server address from this phone. Your account isn't affected. | — |
| `sign_out_to_change_server` | Sign out or cancel sign-in before changing servers. Resolve any session-clearing warning first. | Sign out before switching servers. If a sign-out warning is showing, deal with it first. | — |
| `session_not_available` | Session not available | You're not signed in right now | — |
| `signed_out` | Signed out on this device | You're signed out on this phone | — |
| `clear_local_session` | Clear local session | Forget this sign-in | — |
| `session_storage_warning` | Secure saving could not be confirmed. You may need to sign in again after closing the app. | Your sign-in couldn't be saved securely. You may need to sign in again after closing the app. | — |
| `session_clear_warning` | Saved-session removal could not be confirmed. Retry clearing it before leaving this device. | Your sign-in couldn't be fully removed from this phone. Try again before you leave this device. | — |
| `retry_secure_storage` | Retry secure storage | Try again | — |
| `secure_storage_unavailable` | Secure session storage is unavailable. Reconnect to discard the saved session and try again. | This phone couldn't keep your sign-in safely. Reconnect to clear it, then sign in again. | — |
| `logout_unconfirmed` | Server sign-out could not be confirmed. The remote session may remain until it expires; this device has discarded it. | Your server didn't confirm the sign-out. This phone has forgotten the session; the server ends it when it expires. | — |

## Navigation shell slice (navigation-shell.md: You hub, Activity tab)

| Resource | Current | Proposed | Tests asserting the exact text |
|---|---|---|---|
| `notifications_title` | Notifications | Activity (tab and screen title; keep "Notifications" for the push settings row) | — |
| `privacy_title` | Private by choice | Privacy | — |
| `session_retention` | Your session is encrypted on this device. Sign in again after seven inactive days or thirty days from sign-in. Your server may expire it earlier. | Your sign-in is stored encrypted on this phone. You'll need to sign in again after 7 days without use, or 30 days after signing in. Your server may end it sooner. | — |
| `typing_preference_scope` | (long account-wide explanation) | Applies on all your devices, in rooms and direct messages. When it's off, nobody sees when you type, and you don't see when others type. | — (keep the bilateral meaning exactly) |
| `typing_native_scope` | Native typing indicators work only while you view an eligible foreground conversation. Only your identity is signalled, never the text you type. | Typing shows only while a conversation is open on screen. Others see that you're typing, never what. | — |
| `room_drafts_title` | Saved room drafts | Drafts | RoomDraftJourneyTest |
| `room_drafts_count` (shipped) | Saved room drafts (%1$d) | Unsent drafts (%1$d) | — |
| `room_drafts_scope` | (long memory-scope text) | Drafts stay in this app's memory only. Signing out or closing the app clears them. Discarding a draft doesn't unsend anything. | — |

## Transcript slice (transcript-restyle.md)

| Resource | Current | Proposed | Tests asserting the exact text |
|---|---|---|---|
| `conversation_ignored` (shipped) | Ignored message · Reveal temporarily | Message from someone you ignore · Show | ConversationJourneyTest |
| `conversation_unread` (shipped) | Unread when you opened this room | New | — |
| `dm_new_divider` (shipped as `conversation_unread`) | Unread when first loaded | New | — |
| `conversation_jump_new` (shipped) | New messages available — jump to latest | New messages: jump to latest | — |
| `conversation_empty` (shipped) | No messages in this room yet. | It's quiet in here. Say something! | — |
| `dm_empty` (shipped) | No retained messages with this person. | Say hello to {name}. | — |
| `conversation_message` / `dm_message` | Message | Message {room} / Message {name} (placeholder) | CompletionJourneyTest, ConversationJourneyTest, DirectJourneyTest, NativeInputDialogJourneyTest (short literal: verify each) |
| `conversation_cancelled` (shipped) | Request cancelled. Your unsent draft is preserved. | Cancelled. Your text is still in the box. | — |
| `conversation_muted` (shipped) | Posting muted: %1$s. Until: %2$s. Refresh to check changes. | You can't post here right now: %1$s. Until: %2$s. | — |
| `conversation_membership` (shipped) | Join this room from its room details before posting. | Join this room to post. You can do that in the room list. | — |
| `conversation_guest_readonly` (shipped) | Guests may read this room but cannot post. | Guests can read this room but not post. | — |
| `conversation_unavailable` | This room or its history is unavailable, or your permission changed. Refresh to check access. | This room isn't available to you right now. Refresh to check. | — |
| `conversation_send_room_unavailable` | (new) | **This room isn't available any more.** Your message wasn't sent. (`404 room_not_found` on a room send, ChitChat #326; a definite refusal with no retry, and the draft stays) | — |
| `attachment_room_unavailable` | (new) | **This room isn't available any more.** Your file wasn't sent. (`404 room_not_found` on a room attachment upload, ChitChat #326; the caption and file stay) | — |
| `conversation_read_failed` (shipped) | Read acknowledgement could not be confirmed. Retry it or refresh; no message will be resent. | Couldn't mark this room as read. Try again; nothing will be sent twice. | — |
| `conversation_retry_read` (shipped) | Retry read acknowledgement | Mark as read again | — |
| `conversation_anchor_unavailable` (shipped) | Your previous position was removed from retained history. Showing the nearest available message. | That message is no longer kept. Showing the closest one. | — |
| `conversation_window` (shipped) | Showing a bounded contiguous history window. Newer messages were removed while loading older history; jump to latest to return. | Showing an earlier part of the conversation. Jump to latest to come back. | — |
| `conversation_latest_reset` (shipped) | Your previous position is outside the latest fetched page. The old range was replaced… | Showing the latest messages. Your earlier spot is no longer loaded. | — |
| `conversation_range_unavailable` (shipped) | This history range could not be synchronized within the app's bounded window… | Couldn't load this part of the conversation. Your place and text are kept. Refresh, or jump to latest. | — |
| `conversation_empty_range` / `dm_empty_range` (shipped) | No messages remain in this range. Jump to latest to check for newer messages. | Nothing left here. Jump to latest for newer messages. | — |
| `conversation_pings_private` | Only pings you sent or received are shown. Pings are private attention signals, not room messages. Ignored senders are hidden. | Only pings you sent or received appear here. Pings are private nudges, not room messages. People you ignore are hidden. | — |
| `message_copy_action` | Copy message | Copy text | — |
| `message_actions_unavailable` | This message changed or is no longer available in this view. Close this menu and select it again. | This message changed. Close and select it again. | — |
| `composer_reply_invalid` | The original is no longer available for this reply. Refresh before retrying. Choose another message or remove the reply; your text is kept. | The original message is gone. Choose another or remove the reply; your text is kept. | — |
| `author_temporarily_unavailable` | This action is currently unavailable. Wait for the current operation or refresh the session before trying again. | Not available right now. Wait a moment, or refresh. | — |
| `completion_failed` | Could not load suggestions. Your draft is safe. Refresh suggestions to try again. | Couldn't load names. Your draft is safe. (J-review note on #97) | — |
| `completion_retry` | Refresh suggestions | Try again | — |
| `conversation_attachment` | Attachment: … Downloads arrive in a later milestone. | Replaced by the file card in the files slice (files-media.md) | — |

## Lists slice (lists-restyle.md)

| Resource | Current | Proposed | Tests asserting the exact text |
|---|---|---|---|
| `rooms_joined` / `rooms_invited` / `rooms_discoverable` (shipped) | Joined / Invited / Available to discover | Section labels: Your rooms / Invitations / Open rooms (row labels go away) | RoomsJourneyTest (`rooms_invited`) |
| `rooms_refresh` (shipped) | Refresh rooms | Refresh | — |
| `rooms_reconcile` (shipped) | Check current room state | Check room list | RoomsJourneyTest |
| `rooms_stale` (shipped) | Room information may be out of date. Refresh before changing membership or creating a room. | The room list may be out of date. Refresh to update it. | — |
| `rooms_empty` (shipped) | No rooms are available to this account. | No rooms yet. When someone opens a room on this server, it shows up here. | AuthJourneyTest |
| `rooms_lookup_id` (shipped) | Room ID | Room number | LiveSessionTest |
| `rooms_lookup_hint` (shipped) | Have an unlisted room link? Enter its numeric room ID. Knowing an ID does not grant private-room access. | Have a link to a hidden room? Enter its room number. A number alone doesn't open private rooms. | — |
| `rooms_lookup` (shipped) | Look up room | Open room | — |
| `rooms_network` (shipped) | Room information could not be confirmed. Check your connection, then refresh. Existing details may be out of date. | Couldn't update the room list. Check your connection, then refresh. | — |
| `rooms_key_help` / `rooms_invalid_key` (shipped) | …ASCII letters… | 3–48 characters: letters, numbers, underscores or hyphens. Start with a letter or number. | — |
| `dm_search_help` (shipped) | Enter 2–32 username characters: letters, numbers, underscore, dot or hyphen. Results follow the server's prefix search. | Type the start of a username: at least 2 letters, numbers, dots, hyphens or underscores. | — |
| `dm_inbox_empty` (shipped) | No conversations yet. Find someone to start a conversation. | No conversations yet. Find someone above to start one. | — |
| `dm_inbox_cap` (shipped) | The server lists at most 100 recent conversations. Find a person to open an older conversation. | Showing your 100 most recent conversations. Find someone by name to open an older one. | — |
| `dm_stale` | History or counts may be out of date. Refresh before sending. | This may be out of date. Refresh before sending. | — |
| `dm_drafts` (shipped) | Saved drafts on this device session | Drafts | — |
| `dm_local_attention` (shipped) | %1$d new here (local attention) | %1$d new since you opened it | — |
| `notifications_empty` (shipped) | No notifications. | Nothing here yet. Mentions and pings will show up here. | — |
| `notifications_more` (shipped) | Older notifications | Load older | — |
| `notifications_stale` (shipped) | These notifications may be out of date. Refresh before changing read state. | This may be out of date. Refresh before marking anything read. | — |
| `notifications_historical` (shipped) | Showing an older window. Refresh keeps this range; Latest returns to new notifications. | Showing older activity. Latest brings you back to the newest. | — |
| `message_search_query` (shipped) | Search query | Search messages | — |
| `message_search_limit` / `message_search_validation` (shipped) | Use 2–200 characters after whitespace normalization, including a letter or number… | Use 2–200 characters, including a letter or number. | — |
| `message_search_rate` (shipped) | Too many requests. Please wait, then choose Search or Retry. | Too many searches. Wait a moment, then try again. (unknown delay) / Too many searches. Try again in {wait}. (ChitChat#157) | — |
| `message_search_incompatible` (shipped) | The server returned unavailable or incompatible search or privacy information. Refresh the session before trying again. | Search isn't available right now. Refresh in search details, then try again. | — |
| `message_search_empty` (shipped) | No visible messages matched this search. | Nothing found. Try fewer or different words. | — |

## Status slice (status-presentation.md, room-presence.md)

The status spec's copy table covers all `realtime_*` strings. Its tests (`RealtimeStatusTest`)
assert `realtime_connecting`, `realtime_live`, `realtime_offline`, `realtime_tls_error`,
`realtime_global_notice`, `realtime_view_notice` and `realtime_dismiss_notice` by text, and must
change with them.

| Resource | Current | Proposed | Tests asserting the exact text |
|---|---|---|---|
| `conversation_realtime` | Updates while the app is active. Refresh reconciles with the server. | (remove: nothing shows when live) | — |
| `conversation_syncing` / `rooms_syncing` | Updating conversation… / Updating rooms… | Updating… | — |
| `presence_warning` (shipped) | Room presence will end soon due to inactivity. | You'll leave the room soon because it's been quiet a while. | — |
| `presence_remaining` | About %1$d seconds remaining. | (merged into `presence_warning`) | — |
| `presence_expired` (shipped) | Active room presence ended due to inactivity. Your draft and loaded history were kept. | You left the room after a quiet while. Your text and the messages here are kept. | — |
| `presence_inactive` (shipped) | Room activity is paused. Enter the room to appear online and send messages. | You're not in the room yet. Enter it to show up and post. | — |
| `presence_reading_only` (shipped) | Reading without active room presence. | You're reading this room | — |
| `presence_failed` (shipped) | Active room presence is unavailable. Refresh permissions or enter the room again. | Couldn't enter the room. Try again. | — |
| `presence_entering` (shipped) | Entering room… | Entering… | — |
| `presence_enter` | Enter room | Join | — |
| `presence_stay` | Stay in room | Stay | ConversationRealtimeJourneyTest |
| `presence_list_stale` (shipped) | The online list is updating or unavailable. | Who's here is updating… | ConversationRealtimeJourneyTest |
| `presence_people_title` (shipped) | People online in this room | Here now | — |
| `presence_people` (shipped) | %1$d people online | %1$d here | — |
| `presence_nobody` (shipped) | No active people were returned. | Nobody else is here right now. | — |
| `presence_guest` | %1$s · guest | (Guest pill, room-presence.md) | — |
| `rooms_inactivity_value` (shipped) | Active presence expires after %1$d inactive seconds | People leave "here now" after %1$d seconds of quiet | — |

## Modals slice (modals-restyle.md, room-presence.md)

| Resource | Current | Proposed | Tests asserting the exact text |
|---|---|---|---|
| `rooms_leave_title` | Leave this room? | Leave {room}? | RoomsJourneyTest |
| `rooms_owner_explanation` (replaces `rooms_owner_immutable`, PR #238) | Owners can’t leave their room. Hand it to someone else first. | Applied in PR #238, with Transfer ownership… (administration.md P-217). | RoomsJourneyTest (asserts the resource) |
| `rooms_public_help` (shipped) | Public rooms are discoverable. Joining is required to post and receive room realtime events. | Open to everyone on this server. Join to post. | — |
| `rooms_unlisted_help` (shipped) | Unlisted rooms are hidden from ordinary discovery until joined or invited… | Hidden from the room list. Anyone with the link can see it and join. | — |
| `rooms_private_help` (shipped) | Private rooms require membership or privileged moderation access to read history… | Private, by invitation. Invited people can see its details and join. | — |
| `profile_read_only` | Basic profile details. Profile pictures and account actions are not available here yet. | (removed: profile pictures ship) | — |

## Contract strings: flagged for the technical lead (no change without sign-off)

**Sign-off (technical lead, 2026-11-08, on PR #111):** most rows are approved. Two conditions apply:
- **The "Send again" resend dialog** appears only after a completed history GET, never directly.
- **The edited-retention sentence** stays reachable (message details beside `author_retention`),
  and the tests that assert it move with it.

**Sign-off (technical lead, 2026-11-13, on PR #225):** the `dm_read_policy`, `dm_read_failed`
and `dm_additional_read` rows (item 12), applied in the transcript/lists slice with the other rows.



These carry contract meaning. The proposals keep the meaning and only change voice. Each needs
technical-lead sign-off, and the affected tests are listed.

| Resource | Current (abridged) | Proposed | Why flagged | Tests |
|---|---|---|---|---|
| `conversation_uncertain` (shipped) | The send may have succeeded. Your draft is preserved, but sending stays blocked… | Not sure your last message arrived. | Unknown-send contract | — |
| `conversation_allow_resend` / `dm_allow_duplicate` (shipped) | Allow another send despite duplicate risk | Allow sending again | Duplicate-risk consent | ConversationJourneyTest, DirectJourneyTest |
| `conversation_duplicate_choice` (shipped) | You accepted possible duplication. Nothing was resent automatically. | Okay. Nothing was sent; press Send when you're ready. | Consent outcome | — |
| `dm_unknown` (shipped) | Delivery is unknown. Check the latest history before deciding whether to send again; identical text is not proof… | Not sure your last message arrived. | Unknown-send contract | — |
| `room_draft_unknown` | Delivery was not confirmed. Check the room history explicitly before choosing another send. | Not sure this draft's last send arrived. Check the room history before sending again. | Unknown-send contract | — |
| `conversation_network` / `dm_network` | The request could not be confirmed… No send is retried automatically. | Couldn't confirm with the server. Nothing was resent. Check your connection, then refresh. | No-replay statement | — |
| `conversation_stale` | …it does not replay an interrupted send. | This may be out of date. Refresh to update it; refreshing never resends anything. | No-replay statement | — |
| `conversation_edited` (shipped) | Edited · previous versions may be retained by the server | Bubble caption "edited"; the retention sentence moves into message details next to `author_retention` | Retention disclosure placement | ConversationJourneyTest |
| `author_unconfirmed` / `reaction_unconfirmed` / `rooms_unconfirmed` / `notifications_unknown_read` / `typing_unconfirmed` / `ignore_unconfirmed` | (various "may have succeeded… will not be retried") | Pattern: "We're not sure your {change} went through. Check before choosing again; nothing is retried by itself." | Unknown-write contracts | TypingPreferenceJourneyTest (`typing_unconfirmed`) |
| `typing_preference_unknown` | …unknown does not mean enabled. | We couldn't confirm this setting. Until we can, typing isn't treated as on. Refresh, or choose on or off. | Unknown is not consent | — |
| `notifications_read_scope` / `notifications_all_body` | Reading a notification is separate from reading a chat… | Reading an item here doesn't mark the chat as read. / This also marks activity that isn't loaded yet or arrives meanwhile. It doesn't mark chats as read. | Read-scope disclosures | — |
| `dm_read_policy` (shipped) | Read confirmations apply to all unread messages from this person. This app refetches afterward and separately tracks arrivals… | This conversation is marked as read only when the newest message is on your screen. That covers every message from this person, not just the ones you see. | Whole-peer read contract (M4a, M4b1/M4b2): visible proof only, whole conversation, no read-up-to point | — |
| `dm_read_failed` (shipped) | Read confirmation failed or is unknown. Retry only after checking current history; the server marks all unread messages… | Not sure this conversation was marked as read. Check the latest messages, then try again. | Failed or unknown read is never retried automatically; the explicit try again follows a look at current history | — |
| `dm_additional_read` (shipped) | The server may have marked additional, unseen messages read. Check older history too. "New here" is local attention… | Messages you haven't seen here may have been marked as read too, so check further up. "New here" is this app's own marker, not the server's unread count. | After the re-fetch, arrivals keep the separate local marker; no restored server count | — |
| `privacy_body`, `dm_inspection`, `dm_no_inspection`, `dm_revision_review`, `dm_retained_edits`, `author_retention` | Non-E2EE, retention and inspection disclosures | **No change proposed**: wording matches the approved privacy policy | Disclosure contract | — |
| `dm_privacy_short` | Not end-to-end encrypted. Retention: %1$s. | Not end-to-end encrypted. Messages are kept %1$s. (The server fills in "permanently" or "for up to N days".) Owner-approved 2026-12-15 | Disclosure contract: the meaning is unchanged | — |
| `step_up_*`, `mfa_recovery_explanation`, `recovery_*`, `step_up_recovery_warning`, `registration_unknown`, `export_privacy`, `export_partial_warning` | Step-up, recovery and export disclosures | `step_up_title` is split into per-flow "Confirm it's you to …" titles (export your personal data / replace your recovery key / create your recovery key / transfer this room; delete your account comes with D2; see [per-flow step-up titles](../milestones/M2b-step-up-export.md#per-flow-step-up-titles)). `step_up_recovery_warning` and `step_up_retry_rejected`: TL-approved 2026-11-19, meaning unchanged: export-specific noun generalized. The remaining keys: **No change proposed** (the export network split, `exportError` and `network_error`, changes none of the listed keys) | Security contracts | — |

## Not changed, and why

- Single words and labels that already fit: Sign in, Username, Password, Back, Cancel, Send,
  Reply, Block, Unblock, Join room, Leave room, Create room, Mark as read, Mark all as read.
  Most are also asserted by text in tests.
- `push_body` (2026-12-15): only "Turn on notifications for this phone in Notifications." The
  delivery explanation ("A UnifiedPush delivery app you choose wakes ChitChat…; no publisher
  relay is needed") was jargon and no longer the whole story (Use Google, M6e); Notifications
  explains delivery. `dm_too_large` says the history is too large to load in the app and points
  to the server's website, like `export_too_large`; neither names the 16 MiB figure any more.
- Development disclosures (`preview_limit`, `auth_preview_limit`, `push_body`, `dm_no_push`,
  `conversation_commands`, `rooms_create_ownership`, `conversation_manual`): updated by the slice
  that ships the feature. `conversation_manual` is gone (2026-12-15): the app always has live
  updates, so it showed only in test fixtures. `notifications_link_pending` is still referenced
  in code; revisit its copy when the navigation slices touch that screen.
- **S2a (gap 1 honesty pass):**
  - `preview_limit` and `auth_preview_limit` become one short line naming only what's actually missing
    today: downloading, previewing and sharing files; profile pictures; guest invite links.
  - **Received files F3** (PL, 2026-11-19): inline photo previews ship, so both read "Not in the app yet: saving,
    opening and sharing files and photos, viewing photos full screen, profile pictures, and guest invite links."
    (`preview_limit` keeps its "This is a development build." prefix). Updated by F4 (drop "viewing photos full
    screen, "; the files-and-photos clause stays if the viewer has no Save or Share yet) and by F5 ("Not in the app
    yet: profile pictures and guest invite links.").
  - **F4 viewer offline** (PL J4): "The full image is available when you're back online." (`viewer_offline`), above the
    disabled Load full image. A 429 wait instead reuses status row 7's lines (`status_rate_limited*`, no new copy).
  - **F4** (PL): both now read "Not in the app yet: saving, opening and sharing files and photos, profile pictures, and
    guest invite links." (`preview_limit` keeps its prefix). The viewer's lines are `viewer_*`; the Save-or-share clauses
    return in F5. The frame's tap is "Open photo" (`image_open`).
  - **F3 frame labels** (PL, #310): "Photo from {sender}, {time}" (`image_description`), or "GIF from {sender}, {time}"
    (`image_description_gif`). In any state but Loaded, the state line follows after a full stop, without "Photo" and
    with "·" read as ", " (for example "Photo from Ana, 10:42. 48 MB, too large to show here"), built from the same
    parts as the visible line (`image_photo`, `image_too_large_part`, `image_offline_part`); Loading speaks "Loading"
    (`image_loading_spoken`). The caption isn't in the frame label: the message's actions node reads it.
  - **Received files F5** (PL, 2026-11-20): both disclosures now read "Not in the app yet: profile pictures and guest
    invite links." (`preview_limit` keeps its prefix). Save, Share and Open copy is in files-media.md "Save, Share and Open
    notices" (`transfer_*`, `action_save_*`/`action_share_*`, `file_open`/`file_save`, `viewer_save`/`viewer_share`);
    the viewer lines regain their Save-or-share sentences, and offline reads "You can load, save or share the full image
    when you're back online." A Save cancelled before any byte says "Nothing was saved. If you saved to a new file, it
    may be empty. Delete it if you don't need it." (`transfer_nothing_saved_plain`), as a level-1 line (PL, F5b J).
  - **Profile pictures, shown** (2026-12-11): both disclosures now read "Not in the app yet: changing your profile picture,
    and guest invite links." (`preview_limit` keeps its prefix), and `profile_read_only` is gone.
  - **Profile pictures** (2026-12-11): both disclosures now read "Not in the app yet: guest invite links."
    (`preview_limit` keeps its prefix), and `profile_read_only` is gone. The picture page's copy is `picture_*`.
  - **Public release** (2026-12-18): both disclosures and the "What works in this preview" sheet are removed.
  - **Choice sheets** (2026-12-11): spoken-only labels on the message sheet's reaction row, "Add reaction: {name}" and
    "Remove your reaction: {name}" (`reaction_quick_*`). A sheet's X is spoken as "Close".
  - **First loads** (2026-12-11): "Loading…" (`loading`, spoken for the still shapes) and, after two seconds, "Still
    loading…" (`still_loading`, visible and spoken).
  - **Received files F6** (PL, 2026-11-20): two spoken-only labels on the viewer's image, with no visible copy, hint or
    first-use note. "Show controls" (`viewer_show_controls`) is its click action while the chrome is hidden. "Hide
    controls" (`viewer_hide_controls`) is a custom action while the chrome is shown and can hide.
  - **Sizes** (PL J6, #313): a no-break space between number and unit (`attach_size_*`), so "3.4 MB" never splits
    across lines, everywhere sizes show (the composer card, upload lines and received frames).
  - `dm_no_push` no longer claims there's no background push, since push shipped in M6c–M6e. It now says
    direct-message alerts are optional and can be chosen in Account → Notifications. It shows always, because the DM screen doesn't know without a new request whether the server offers the preference (P-127).

  Wording approved by the presentation lead (PR224 J review).

## Copy added after this deck

New strings ruled by the presentation lead since the audit. Their behaviour is in the linked records, and each text
here matches `strings.xml` on main.

| Resource | Text | Where it shows | Ruled in |
|---|---|---|---|
| `session_retry_automatic` | ChitChat will try again when your phone reconnects or when you come back to the app. | Under "Session not available" when the session start failed in a way the app retries on its own (no live region) | #430, [session-start-retry.md](../milestones/session-start-retry.md) |
| `push_status_sending` | Turning on: finishing setup with your server | The push status card while the delivery app's address is held for the server | #433, [push-presentation.md](push-presentation.md) |
| `policy_translation_en` / `policy_translation_de` | English version / Deutsche Fassung | A hosted policy's translation heading and its jump link, in the translation's own language, as on the web page (not translatable) | #435, [policy-documents-o3a2.md](../milestones/policy-documents-o3a2.md) |
| `session_not_ready_plain` | Still connecting to the server. Try again in a moment. | A read refused on the phone while the session is still connecting (Notifications, Profile; message search from #442's third PR) | #442 (issue comment 7548685745) |
| `export_not_ready` | Nothing was exported: still connecting to the server. The file you chose may be empty. Delete it if you don’t need it, then try again in a moment. | An export refused on the phone while the session is still connecting; the file was chosen before any request | #442 (issue comment 7548685745) |
| `transfer_reason_session_refresh` / `transfer_reason_session_storage` | Your session needs a refresh. / This phone’s secure storage didn’t respond. | The reason sentence inside `transfer_nothing_saved` when the phone refused a Save before any request (the conversation stack and the viewer’s bottom block; Refresh session is never named) | #442 (e) (issue comment 7548643886), PR #474 |
| `transfer_share_session_refresh` / `transfer_share_session_storage` | Couldn’t get the file ready because your session needs a refresh. / Couldn’t get the file ready because this phone’s secure storage didn’t respond. Try again. | A Share or Open the phone refused before any request; "Try again." on the storage line only | #442 (e) (issue comment 7548643886), PR #474 |
| `registration_rate_wait` / `registration_rate_wait_unknown` | Your account wasn’t created because there were too many sign-up attempts from this network. Try again in %1$s. / Your account wasn’t created because there were too many sign-up attempts from this network. Try again later. | The block above Create after register’s own `429 rate_limited`, the wait in #323’s words, frozen per refusal | #445, PR #477 |
| `authenticator_code` | Authenticator code | The code field’s label when an authenticator is offered (sign-in, step-up, the reset’s MFA step) | #436 (c), PR #480 |
| `mfa_totp_explanation` | One more step: enter the 6-digit code from your authenticator app. (No password may have been used: [browser sign-in](../milestones/browser-sign-in.md).) | The pending sign-in’s lead with the authenticator view | #436 (f), PR #480 |
| `step_up_totp_explanation` | Enter the 6-digit code from your authenticator app. You won’t be asked again for a short while. | The step-up dialog’s lead with the authenticator view | #436 (f), PR #480 |
| `mfa_totp_continue` | Continue | The pending sign-in’s primary with the authenticator view | #436 (b), PR #480 |
| `mfa_use_recovery_instead` / `mfa_use_authenticator_instead` | Use a recovery code instead / Use your authenticator app instead | The 48dp switch between the two views (clears the field, never requests focus or the keyboard) | #436 (b), PR #480 |
| `mfa_restart_needed_totp` | Cancel this attempt and start sign-in again before entering another code. | A pending sign-in that has to start again before another authenticator code | #436 (e), PR #480 |
| `invalid_totp` | That code didn’t work. Wait for a new one and try again. | `403 invalid_totp`; the field clears | #436, PR #480 |
| `totp_unavailable_use_recovery` / `totp_unavailable_try_later` | Authenticator codes aren’t working on %1$s right now. Use a recovery code. / Authenticator codes aren’t working on %1$s right now. Try again later. | `503 totp_unavailable` until B1: the first while a recovery code can be entered here, the second otherwise ({installation}) | #436 (g), PR #480 |
| `username_change_refused` | Choose a new username to write. You can still read everything. | a write refused with `403 username_change_required`, rooms, direct messages and uploads | #438 |
| `forgot_password_check_failed` | The server didn’t answer. Try again in a moment. | under Forgot password? after its tap couldn't check | #438 |
| `share_hint` | Choose where it goes. Nothing is sent until you tap Send there. | Under what another app shared, on the Share screen | [share-in.md](../milestones/share-in.md) |
| `share_occupied` / `share_refused` | There’s already a file here, so the shared one wasn’t added. Send or remove it, then share again. / The shared file wasn’t added, because files can’t be sent here right now. | Above the message field, when a shared file couldn’t go in | [share-in.md](../milestones/share-in.md) |
| `incompatible_server` | The server sent a response this app couldn’t read. ChitChat for Android needs server version 3.10.0 or newer. | everywhere outside onboarding step 2 | #438 |

A write refused while connecting keeps `session_not_ready` ("Nothing was sent: …"). A read never says "Nothing was
sent".
