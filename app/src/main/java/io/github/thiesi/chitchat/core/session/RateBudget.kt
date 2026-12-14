package io.github.thiesi.chitchat.core.session

/**
 * #323: one server rate-limit policy that a call site opts into with `authorized(access, budget = …)`. Its own
 * `429 rate_limited` then gates only that policy, locally and in memory, for the server's wait; the session and every
 * other action carry on. Each value is exactly one server policy (ChitChat v3.10.0, b2791a0), never broader: a missed
 * local gate only costs one more server 429, while over-gating would refuse what the server allows.
 *
 * Every limiter refusal comes from `src/Http/RateLimiter.php:108–114` (`429 rate_limited`, `retry_after_seconds` >= 1).
 * Each endpoint below consumes its policy before any write work, so a write's `rate_limited` 429 is definite.
 */
enum class RateBudget {
    /** `message_report`: `public/api/v1/reports/message.php:24`, before ReportService. */
    MESSAGE_REPORT,

    /** `user_report`: `public/api/v1/reports/user.php:24`, before UserReportService. */
    USER_REPORT,

    /**
     * `room_send`: `public/api/v1/rooms/send.php:31–32`, when `PingCommand::parse` (:29) finds no ping. A bare `/ping` is
     * that parse's 400, before any consume, and stays as it is. A guest also consumes `guest_room_send` (:37) for the same
     * action; guests are M7 and the app has none, so there's no budget for it.
     */
    ROOM_SEND,

    /**
     * `room_ping`: the same consume (`rooms/send.php:31–32`) for a ping. `isPrivatePingCommand` (phpTrim, then `/ping` or
     * `/ping `) mirrors `src/Realtime/PingCommand.php:14–15` exactly, so the client knows which policy a send hits.
     */
    ROOM_PING,

    /**
     * `room_broadcast_mention`: `public/api/v1/rooms/send.php:39–41`, consumed after `room_send` (:31–32) and before any
     * work, for a non-ping body where `MentionParser::containsBroadcastToken` (`src/Mentions/MentionParser.php:62–70`)
     * finds `@room` or `@here`; [io.github.thiesi.chitchat.core.conversation.containsBroadcastToken] mirrors it exactly.
     * The server's 429 doesn't say which of the two policies refused, so a broadcast body's refusal goes to this narrower
     * budget (gating only further broadcast sends; a plain message still goes to the server), never to `ROOM_SEND`.
     * A broadcast send is also gated by a known `ROOM_SEND` wait, since the server consumes that first.
     */
    ROOM_BROADCAST_MENTION,

    /** `message_search`: `public/api/v1/search/messages.php:23–24`, before the search (#323b3b). */
    MESSAGE_SEARCH,

    /** `direct_message_user_search`: `public/api/v1/direct-messages/users.php:21–22`, before the lookup (#323b3b). */
    DIRECT_MESSAGE_USER_SEARCH,

    /**
     * `room_mentionable_user_search`: `public/api/v1/rooms/mentionable-users.php:21–22`, before the lookup (#323b3b). The
     * @-completion goes quiet during its wait (PL): no line, no announcement, no status notice, the draft untouched.
     */
    ROOM_MENTIONABLE_USER_SEARCH,

    /** `room_invite`: `public/api/v1/rooms/invite.php:23–26`, before RoomService. */
    ROOM_INVITE,

    /** `room_invitable_user_search`: `public/api/v1/admin/rooms/search-users.php:21–24`, before the lookup. */
    ROOM_INVITABLE_USER_SEARCH,

    /** `direct_message_send`: `public/api/v1/direct-messages/send.php:23–24`, before DirectMessageService. */
    DIRECT_MESSAGE_SEND,

    /** `typing`: `public/api/v1/typing.php:30`, rooms and DMs alike, before TypingService. */
    TYPING,

    /**
     * `push_subscription_management`: `public/api/v1/push/update-preferences.php:23–24` and
     * `public/api/v1/push/revoke-device.php:23–24`, each before the service. Not `push/subscribe.php`, which can refuse
     * under `push_subscription_refresh` (`subscribe.php:23–24`) or this policy (`PushSubscriptionService.php:48/79`), so it
     * stays unmapped.
     */
    PUSH_SUBSCRIPTION_MANAGEMENT,

    /** `personal_data_export`: `public/api/v1/account/export.php:24–25`, before PersonalDataExportService. */
    PERSONAL_DATA_EXPORT,

    /** `attachment_upload`: `public/api/v1/attachments/upload.php:25–26`, before AttachmentService (room uploads),
     * and `account/avatar/upload.php:23`, which consumes the same policy before AvatarService (your profile picture). */
    ATTACHMENT_UPLOAD,

    /**
     * `direct_message_attachment_upload`: `public/api/v1/direct-messages/attachments/upload.php:25–26`, before
     * DirectMessageAttachmentService.
     */
    DIRECT_MESSAGE_ATTACHMENT_UPLOAD,

    /**
     * `room_message_mutation` (#323b2): `public/api/v1/rooms/edit-message.php`, `delete-own-message.php`, `react.php` and
     * `unreact.php`, each consuming at :23–24 after CSRF and the actor, before its service (:29). One shared budget, so an
     * edit, a delete and a reaction gate each other.
     */
    ROOM_MESSAGE_MUTATION,

    /**
     * `direct_message_mutation` (#323b2): `public/api/v1/direct-messages/edit.php`, `delete.php`, `react.php` and
     * `unreact.php`, each consuming at :23–24 after CSRF and the actor, before its service (:29). One shared budget.
     */
    DIRECT_MESSAGE_MUTATION,

    /**
     * `privileged_step_up`: `public/api/v1/step-up.php:24` via `src/Auth/PrivilegedStepUpService.php:37`, after only an MFA
     * read and before the credential check.
     */
    PRIVILEGED_STEP_UP,

    /**
     * `mfa_recovery`: `public/api/v1/mfa/step-up-recovery.php:22` via `src/Auth/MfaService.php:263`, before its
     * transaction (:269).
     */
    MFA_RECOVERY,

    /**
     * `mfa_assertion`: `src/Auth/MfaService.php:214` (a passkey's options) and `:238` (its answer), each before its work.
     * Only confirming while signed in is mapped; a pending sign-in or reset has no account session to keep it with.
     */
    MFA_ASSERTION,

    /**
     * `recovery_key_management`: `public/api/v1/account/recovery-key.php:22` via `src/Auth/RecoveryKeyService.php:27`,
     * before its transaction (:28).
     */
    RECOVERY_KEY_MANAGEMENT,

    /**
     * `sessions_management`: `public/api/v1/account/sessions/revoke.php:24` and `revoke-others.php:24`, each before the
     * step-up check and LoginSessionRepository. One shared budget. Listing has none.
     */
    SESSIONS_MANAGEMENT,

    /**
     * `native_auth_start`: `src/Auth/NativeAuth/NativeAuthTransactions.php:60–61` (per address and per app session), before
     * the step-up check. Only the signed-in starts are mapped; signing in has no session to keep it with.
     */
    NATIVE_AUTH_START,

    /** `username_change`: `public/api/v1/account/username.php:25`, before UsernameChangeService. */
    USERNAME_CHANGE,

    /**
     * `mfa_management`: `src/Auth/MfaService.php:120` and `:153` (adding a passkey), `:474` (recovery codes), `:499`
     * (rename), `:519` (remove) and `src/Auth/Totp/TotpService.php` `managementAttempt` (begin, cancel, remove), each before its work. Confirm also
     * spends the two code-verification policies, so it stays unmapped.
     */
    MFA_MANAGEMENT,

    /**
     * `moderation_action`: `public/api/v1/moderation/guest-end.php:24`, `guest-block.php:25`, `require-username-change.php:26`,
     * `claim.php:23` and `resolve.php:23`, each before its service. One shared budget. Muting, signing out and banning have
     * none.
     */
    MODERATION_ACTION,

    /**
     * `moderation_queue`: `public/api/v1/moderation/cases.php:21`, `case.php:21` and `case-avatar.php:20`, each before
     * ReportService. One shared budget for reading reports.
     */
    MODERATION_QUEUE,

    /** `admin_user_search`: `public/api/v1/admin/users.php:21–24`, before UserDirectoryService. */
    ADMIN_USER_SEARCH,
}

/**
 * Which rate refusal a screen shows (#323b): the budget its own `429 rate_limited` hit (server or local gate), and
 * whether the server gave a wait. A known wait shows until its deadline; an unknown one until the next interaction.
 */
data class RateLimitNotice(val budget: RateBudget, val knownWait: Boolean)

/** A policy's own `429 rate_limited`, the server's or the local gate's: never a proxy's 429. */
fun io.github.thiesi.chitchat.core.network.ApiFailure.isRateBudgetRefusal() = status == 429 && code == "rate_limited"

/** #323b: a known wait for display, on the monotonic clock, stamped with its generation and account. */
data class RateWait(val untilElapsed: Long, val generation: Long, val userId: Long)

/**
 * The remaining known wait for [budget] in milliseconds at [nowElapsed] (the same monotonic clock the repository uses),
 * or null when there's none, it's over, or it belongs to another generation or account.
 */
fun SessionState.rateWaitMillis(budget: RateBudget, nowElapsed: Long): Long? =
    rateWaits[budget]?.takeIf { it.generation == generation && it.userId == user?.id }
        ?.let { (it.untilElapsed - nowElapsed).takeIf { left -> left > 0 } }

/** A policy limiter's own refusal from the server: exactly `429 rate_limited`, never a local gate or a proxy's 429. */
internal fun io.github.thiesi.chitchat.core.network.ApiFailure.isServerRateBudget() =
    status == 429 && code == "rate_limited" && !localGate
