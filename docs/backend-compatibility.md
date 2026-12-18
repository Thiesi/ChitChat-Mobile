# Backend contract and compatibility

[M5g6a image/preview metadata](milestones/M5g6a-attachment-preview-metadata.md) consumes the existing v3.5.0 nullable dimensions and typed rendition descriptor, preserving both-key presence and exact room/DM namespace/attachment URL validation. Original geometry is a framing hint; no byte request/cache/original fallback is added. Identity-only upload ACKs remain independent of optional display metadata. No endpoint, minimum version, timeout or HTTP budget change.

[M5g5f DM upload reconciliation](milestones/M5g5f-direct-attachment-reconciliation-state.md) reuses one explicit bounded original-session DM context/history pass, with current disclosure checks before/after awaits. Own outgoing final-byte SHA matches after attempt start require person confirmation; absence is not non-delivery. No endpoint, minimum version, HTTP budget, upload or retry change. Existing independent mutation/read/relationship semantics remain separate; no live acceptance claim.

[M5g5e DM upload actor](milestones/M5g5e-direct-attachment-upload-state.md) adds original-bound serialized state over the existing multipart route. The concrete DM transport now validates the current disclosure after original access, independently of an older rendered snapshot, without bootstrap/replay. Positive201 precedes canonical GET and grants no read/block/send-unknown consent. No endpoint, minimum version, timeout or HTTP budget changes.

[M5g5d room upload reconciliation](milestones/M5g5d-room-attachment-reconciliation-state.md) reuses one explicit bounded room context/history/pings pass, with the existing original-session transport and timestamp/attachment metadata. Own final-byte SHA matches after attempt start are person-confirmed evidence, never deduplication or a synthetic receipt. No endpoint, baseline, HTTP budget, upload or retry change; no live acceptance claim.

[M5g5c room upload actor core](milestones/M5g5c-room-attachment-upload-state.md) consumes existing original-session multipart/ACK/refusal contracts with original-bound serialized state and scalar transport facts. No endpoint or minimum-version change. Confirmed ACK precedes GET; unknown outcomes remain locked for the following explicit evidence/consent consumer. No native/live parity claim.

[M5g5b retained upload ownership](milestones/M5g5b-retained-upload-ownership.md) adds no server contract: original-session room/DM multipart can hold the exact READY allocation until actual transport termination, without releasing a surviving draft or replaying a POST. Feature serialization, explicit uncertainty/reconciliation and native controls remain separate.

[M5g5a upload exchange evidence](milestones/M5g5a-upload-exchange-evidence.md) adds local per-attempt progress and actual callback/writer termination facts to the same original-session multipart routes. No endpoint, baseline, cookie/CSRF/policy/receipt, timeout or server-limit change. Server delivery and non-delivery require their own evidence; the later actor still owns explicit uncertainty/reconciliation consent.

[M5g4d explicit original-photo preparation](milestones/M5g4d-explicit-original-photo-preparation.md) adds only local original-bound state and final unchanged-byte evidence after an explicit privacy choice. No endpoint, backend baseline, policy or upload change. The future original-session upload must still recheck final-byte policy and serialized uncertainty; local readiness grants no POST authority.

[M5g4c final-byte policy](milestones/M5g4c-attachment-policy-state.md) shares the existing transport precheck predicates with room/DM state observations, without endpoint, baseline, server-policy or POST changes. Unknown MIME detection and final-byte size retain their current meanings. Original-session transport checks and the actual server answer remain authoritative; cached observations never grant upload permission.

[M5g4b DM attachment drafts](milestones/M5g4b-direct-attachment-draft-state.md) adds local DM ownership and shared room/DM allocation accounting, with no endpoint, backend baseline, server-limit or upload change. Local readiness never authorizes a POST; current original-session, final-byte policy and uncertainty contracts still bind the following upload consumer.

[M5g4a room attachment drafts](milestones/M5g4a-room-attachment-draft-state.md) adds local room draft ownership and process allocation accounting, with no endpoint, backend baseline, server-limit or POST change. Local completion grants no send/privacy consent; final uploaded-byte policy validation and serialized upload uncertainty remain separate consumers.

[M5g3i owned preparation](milestones/M5g3i-owned-preparation-task.md) connects local snapshot/cleaning/hash work to client memory reservations only. It changes no endpoint, baseline, server limit or upload authority. Original-session/native consent and final-byte server-policy checks remain feature-owned.

[M5g3h memory reservations](milestones/M5g3h-attachment-memory-budget.md) is a local allocation-ledger prerequisite, without endpoint, backend baseline or server-limit changes. Client charges must cover retained and preparing memory, not infer upload permission or server policy. Actual original-owner/native integration remains pending.

[M5g3e WebP privacy](milestones/M5g3e-webp-photo-privacy.md) is local static-WebP preparation without endpoint, policy, dependency or baseline changes. Future reconciliation and server size/type checks still apply to exactly the uploaded immutable bytes. No live upload or native provider authority is introduced.

[M5g3d PNG privacy](milestones/M5g3d-png-photo-privacy.md) is local static-PNG/TIFF preparation without endpoint, dependency or baseline changes. The future upload, size/type pre-checks and reconciliation evidence must still use exactly the immutable cleaned bytes. No native or live upload authority is added.

[M5g3c JPEG colour metadata](milestones/M5g3c-jpeg-colour-metadata.md) is local container preparation, without an endpoint, dependency or backend baseline change. Exact eventual uploaded bytes remain authoritative for policy checks and reconciliation; no live upload, native media or provider acceptance is added.

[M5g3b JPEG privacy](milestones/M5g3b-jpeg-photo-privacy.md) is local preparation only, with no endpoint or policy change. The server stores the actual uploaded bytes; eventual size/type checks and reconciliation evidence must use the cleaned output. No native/live upload or universal photo acceptance is added.

[M5g3a picked-file snapshot](milestones/M5g3a-picked-file-snapshot.md) is local raw preparation only: no endpoint, request or server policy change. Its client memory budget is distinct from advertised upload limits, which apply to actual post-cleaning bytes. Photo/privacy, native provider and upload acceptance remain separate.

[M5g2b upload protocol](milestones/M5g2b-attachment-upload-protocol.md) uses existing released v3.4.0 multipart room/DM endpoints through the chosen-origin session transport. Exact original namespace/viewer/peer/reply201 receipts precede optional enrichment; DM metadata remains a later GET. No new API, automatic POST replay, live mutation authority or native file control is introduced.

[M5d4c native mention completion](milestones/M5d4c-native-mention-completion.md) uses the reviewed M5d4b state and existing original-session GET. Room broadcasts remain explicit; DM and local Tab completion use only their intended names. UI changes grant no send/read/typing/notification authority and add no backend API.

[M5d4a room mention candidates](milestones/M5d4a-room-mention-protocol.md) reuses existing GET rooms/mentionable-users.php and the same original-session transport, without another endpoint/cache or policy mutation. The slice's historical underscore LIKE behavior ([backend152](https://github.com/Thiesi/ChitChat/issues/152)) is fixed since v3.3.0 and retained in the minimum backend. Preserve server order; do not add a client-side prefix filter or query replay. Native controls are delivered in M5d4c.

[M5f2 native basic profiles](milestones/M5f2-native-basic-profiles.md) consumes existing M5f1 GET facts without another endpoint, transport, image URL, policy or management mutation. Original session/target/context and runtime fences remain authoritative; native controls never turn server hints into permissions.

[M5f1 basic profiles](milestones/M5f1-basic-profile-protocol.md) consumes existing `GET users/profile.php?user_id=...` with optional numeric room context, the current PHP session cookie and unchanged chosen-origin transport. GET carries no mutation CSRF header. Exact target/schema checks preserve guest visit meaning, nullable badge/version and legitimate avatar version0. Ignore/moderation enrichment and avatar/removal hints grant no mutation or policy authority. Native cards/images/management, guests and live acceptance remain separate; no backend change is required.

[M5c3a DM reaction state](milestones/M5c3a-direct-reaction-state.md) consumes the same original-session `react.php`/`unreact.php` protocol inside the serialized DM actor. Readable history remains distinct from send/block/author permissions and room ignores; no backend/API/SSE change is introduced. Native controls consume that actor in [M5c3b](milestones/M5c3b-native-direct-reactions.md); guest/live acceptance remains separate.

[M5c2b native room reactions](milestones/M5c2b-native-room-reactions.md) consumes the existing original-session add/remove protocol without backend/API/SSE changes. Retained deleted-row own removal follows the existing service permission; native rendering does not restore deleted bodies or imply data purge. Native DM controls are added separately in M5c3b; guests and live acceptance remain separate.

[M5c1](milestones/M5c1-reaction-protocol.md) reuses existing room/DM `react.php`/`unreact.php`, exact six-emoji vocabulary and complete reactor lists. Explicit add/remove is not a safe POST replay guarantee: both services mutate before summary/event publication. DM blocking does not revoke reactions on readable history; remove differs from add's deleted/mute checks. Member room/DM native consumers preserve this protocol; guests/live acceptance remain separate. No backend change is required.

[M5b3](milestones/M5b3-direct-author-controls.md) consumes unchanged M5b1 DM edit/delete endpoints. Both commit before metadata; no server CAS or safe POST replay is assumed. Block/mute restricts edit, not otherwise-authorized own deletion. No backend source/API/event change or new dependency issue is required; native/live verification remains separately recorded.

[M5b2](milestones/M5b2-room-author-controls.md), delivered in PR57, uses unchanged M5b1 APIs/capabilities, not server CAS. The [shared editor](milestones/shared-author-dialog.md) changes no contract or backend source. PR49 is merged; older open-gate narratives are historical. DM controls/live acceptance remain separate.

[System-routed keyboard test taps](milestones/system-native-taps.md) affect instrumentation only, not the HTTP/session/SSE/push contracts or backend baseline. Focused local native evidence is not live-server/device/provider acceptance; issue31/PR49 remain open pending their actual gates. No backend change or new endpoint is implied.

[M5b1](milestones/M5b1-author-mutation-protocol.md) implements existing room/DM author edit/delete contracts (`message_id`, optional edit `body`, HTTP200 `message` metadata). No backend changes, new event, native control or live acceptance is claimed. Both services commit before response metadata retrieval; failed writes must not automatically replay.

[M5a Reply/Copy](milestones/M5a-reply-composition.md) uses existing reply/canonical contracts, without new APIs, backend changes or POST replay. Live acceptance remains separate.

[M4c4c2](milestones/M4c4c2-native-notification-center.md) adds native list/read controls and unread-count consumption without another endpoint. Hidden-center count refresh uses existing `list.php?limit=1`, discards its body and preserves unknown read choices. Foreground/navigation refresh is not a guarantee of realtime delivery for arbitrary notices. General destinations and push remain pending; no backend mutation is required for these list/read controls.

[M4c4c1](milestones/M4c4c1-notification-state.md) consumes the existing notification page/read contracts through scoped presentation state and bounded canonical GET reconciliation, now used by M4c4c2's native list/read/count controls. Counts remain independent of loaded rows; View message and Mark as read stay separate. Its bounds/coverage/confirmed-read overlay are local state, not server fields or timestamps. No new endpoint, SSE event, authorization mechanism or backend checkout change is introduced; general-link consumption remains pending.

Documented minimum backend: **v3.10.0**, released at `b2791a0` (technical lead, 2026-11-14). The client always
opens the event stream with settled resume (`?resume=settled`, ChitChat#286): in the default mode a lower event ID
that commits after a higher one has been streamed is skipped, and there is no client-side fallback for that. The
server advertises it as `capabilities.realtime_settled_resume`; the client doesn't gate on that key, because the
minimum guarantees it. All three known instances (chitchat, talksquare, cctest) run v3.12.0 or later (deployed 2026-11-13, confirmed by the backend/web lead from session.php); no known installed base is below v3.10.0. Before that the minimum was **v3.9.0** (`8b790caca5686038adc3b12f3e4e09a02ffd03aa`), per the
[technical lead's decision](https://github.com/Thiesi/ChitChat-Mobile/pull/206#issuecomment-6836338017): room ownership transfer ships in v1 and has no capability key, so
it can't be detected on an older server. Before that it was v3.7.0 (`eba61e9`), per the
[maintainer's baseline decision](https://github.com/Thiesi/ChitChat-Mobile/issues/1#issuecomment-6747953068)
and [its activation](https://github.com/Thiesi/ChitChat-Mobile/issues/1#issuecomment-6806140508).
There are no older-server fallbacks. `MINIMUM_SERVER_VERSION` (`core/session/ServerUpdate.kt`) is 3.10.0, and
the setup and revalidation check is implemented ([server-update check](milestones/server-update-check.md)).
The source links below retain the original **v3.2.1 / `4f53ff497f5572072fddad42d8ac3979e9cdf0d1`**
audit; they are historical evidence, not a current minimum or tested-installation claim.
Only merged backend contracts may be adopted; pending work appears in [backend issues](backend-dependencies.md).

Released batch1 includes #149 application/capability metadata, #152 literal mention-prefix
matching, #153/#154 list enrichment and the merged #156/#157 contracts for files/media.
Released v3.4.0 adds batch2: #160 server policies, #159 person reporting, #155 recovery keys
and password reset, and #158 image dimensions/previews. These contracts do not make their
native clients implemented; registration's one-time recovery-key display, in particular,
remains pending onboarding work rather than full recovery parity.

Released v3.5.0 includes batch3 push (#147/#148/#150) and #191 staff fields; their
native consumers remain separate. Native passkeys (#145) and browser handoff (#146)
are **not in v3.5.0**; they belong to the next release.

Released v3.6.0 adds #211; released v3.7.0 completes batch5 with #205 signed-in sessions,
#233 SSE revocation and #204 TOTP. The app has the sessions list and its own line for
`session_revoked`; the TOTP proof is #436 (T1 protocol and state, T2 screens; enrollment stays
web-only). Migration 0051 signs every existing login out
once after deployment, app logins included; that is expected, not a client defect. The client
identifies itself with User-Agent `ChitChat-Mobile/<versionName> (Android <release>)` on every
`SessionHttp` request, including the event stream, and sends no device model.

ChitChat#429 (terms of service and policy languages) is merged in ChitChat main
([596169b](https://github.com/Thiesi/ChitChat/blob/596169b0ea8dab3870714c84809242842c38238c/docs/api/policies.md)) and released in ChitChat v3.17.0 (tag fedd055). The client reads
`policies.terms` (`null` or `{url, updated_at}`, no version) and `show.php?document=terms` only by presence: an older
server publishes no terms, so the minimum stays v3.10.0 and the update decision is unchanged. `lang` and `translation`
are not decoded yet (ignored as unknown keys); the main text is the binding one. Registration still sends only
`accepted_rules_version` ([terms](milestones/policy-documents-o3a2.md#terms-of-service-429)).

The setup/revalidation check and server-update state remain pending with
[onboarding/server-update](design/server-update.md). The newer baseline decision above
supersedes the brief's earlier version-informational-only wording: compare numeric
major.minor.patch from application.version (reliable since3.3.0). Unparseable versions are
unknown; show the update notice for unknown only when **all observable session-level
feature keys** are absent: policies at setup, plus user.recovery_key when signed in.
Any of those keys being present prevents the unknown-version trigger. Missing
capabilities.schema_version identifies pre3.3.0. Keep per-feature presence checks
for policies, user.recovery_key, profile can_report and attachment width/height; a missing
feature key alone disables only its own feature, never the whole client. Later profile
or attachment responses do not decide this session-level update state.
This documentation does not implement those checks or claim live interoperability.

## HTTP bootstrap, cookies, authentication

[M5g2a refusal metadata](milestones/M5g2a-attachment-refusal-metadata.md) consumes
released error.max_bytes for HTTP413 and positive JSON429 error.retry_after_seconds
through the existing bounded error path. Unknown/invalid optional hints never erase
the HTTP refusal/code. Retry-After keeps precedence and the existing86400-second
bound; no POST is replayed. A non-JSON proxy413 has an unknown limit. These facts add
no upload endpoint consumer, permission or live-media acceptance.

Requests are relative to the selected installation's root `/api/v1/`; use actual `.php` routes. JSON success payloads are returned directly, not under a universal `data` envelope. Errors are `{"error":{"code":"machine_code","message":"explanation"}}`. `Endpoint::run` maps typed API exceptions and JSON errors; responses set `Cache-Control:no-store`. [Endpoint](https://github.com/Thiesi/ChitChat/blob/4f53ff497f5572072fddad42d8ac3979e9cdf0d1/src/Http/Endpoint.php), [response](https://github.com/Thiesi/ChitChat/blob/4f53ff497f5572072fddad42d8ac3979e9cdf0d1/src/Http/JsonResponse.php).

`GET /api/v1/session.php` creates/reuses the PHP session cookie and returns CSRF. The v3.4.0 top-level fields are `application`, `capabilities`, `attachments`, `policies`, `csrf_token`, `user`, `preferences`, `ignored_user_ids`, `share_typing`, `muted_everywhere`, `sign_in_providers`, `pending_sign_up`, `guest_access`, `registration_enabled`, `lockdown`, `web_push`, `security`, `privacy`. User metadata includes ID/username/roles/session version and guest state/expiry. `application.name` is the effective installation name; `application.version` supplies the pending minimum-version comparison described above. The released capabilities have integer `schema_version=1` and Boolean `native_passkey_origins=false`, `native_auth_handoff=false`; the version does not authorize those unshipped native-auth contracts. `web_push.enabled` and its VAPID key do not imply FCM support. `/health.php` still returns configured application name/version without the DB-backed name override. This source inspection is not live-client acceptance. [Released bootstrap](https://github.com/Thiesi/ChitChat/blob/v3.4.0/public/api/v1/session.php), [metadata](https://github.com/Thiesi/ChitChat/blob/v3.4.0/src/Http/PublicSessionMetadata.php), [health](https://github.com/Thiesi/ChitChat/blob/v3.4.0/public/health.php).

Send the current `X-CSRF-Token` on POST, including anonymous login/register/restore, searches, inspection and multipart upload. CSRF uses the same cookie jar as the request. Cookies have lifetime zero, configurable name and Secure behavior, HttpOnly and SameSite attributes; native bounded persistence is specified in [architecture](architecture.md#network-and-session-security). The server validates account/session version, bans and guest expiry on authenticated access. Do not assume CORS or browser SameSite supplies native client authorization; ordinary native HTTP does not need browser CORS permission. [SessionManager](https://github.com/Thiesi/ChitChat/blob/4f53ff497f5572072fddad42d8ac3979e9cdf0d1/src/Auth/SessionManager.php#L15), [CSRF header](https://github.com/Thiesi/ChitChat/blob/4f53ff497f5572072fddad42d8ac3979e9cdf0d1/src/Http/Request.php#L134).

Example existing request: `POST /api/v1/login.php`, body `{"username":"Alice","password":"<entered password>"}`. Non-MFA success returns user and new CSRF/session state. MFA success of the first factor is **202** with new `csrf_token`, `mfa_required:true`, `methods:["passkey","recovery_code"]`, not a logged-in user. Pending MFA is short-lived and bound to source IP, session/account/version; switching networks can require sign-in again. Existing recovery completion: `POST /api/v1/mfa/login-recovery.php`, `{"recovery_code":"<one unused code>"}`. Adopt CSRF rotations from responses and rebootstrap when needed. Never retry an unsafe operation merely because the CSRF header became stale. [Login](https://github.com/Thiesi/ChitChat/blob/4f53ff497f5572072fddad42d8ac3979e9cdf0d1/public/api/v1/login.php#L16), [MFA](https://github.com/Thiesi/ChitChat/blob/4f53ff497f5572072fddad42d8ac3979e9cdf0d1/src/Auth/MfaService.php#L58).

Registration has username/password/optional `birth_date`, empty `website`, and session challenge fields `challenge_nonce`/`challenge_solution`. Challenge response is `{"challenge":{"nonce":"...","bits":16}}` or `{"challenge":null}`. Solve SHA-256 of `nonce + ":" + decimal_solution` for leading zero bits, off main thread. Minimum fill-time is operator-controlled and not returned in the challenge; fetch when form opens and handle `registration_too_fast` without guessing a fixed server delay. Every submission consumes the challenge; refresh after failure. Guest challenge has no minimum fill time. [RegistrationChallenge](https://github.com/Thiesi/ChitChat/blob/4f53ff497f5572072fddad42d8ac3979e9cdf0d1/src/Auth/RegistrationChallenge.php#L41).

Password-only step-up uses `/api/v1/step-up.php`; MFA accounts require passkey or `/api/v1/mfa/step-up-recovery.php`. `step_up_required` is a recoverable protected-action state; direct password step-up on MFA can return `passkey_step_up_required`. Retain intent and retry only once after explicit successful verification. Account closure destroys the session; password change rotates version and current session. Native passkey and browser provider flows are genuine B1/B2 dependencies; recovery does not count as native passkey support.

Handle HTTP 400 validation, 401 invalidation, 403 `csrf_failed` or resource authorization, resource-specific 404, 409 policy/conflict, 410 retained/deleted file absence, 429 throttles, and 503 lockdown/unavailable configuration. Do not interpret every 403 as expired login or automatically rerun protected writes. Honor `Retry-After` when supplied; current JSON error contracts do not guarantee retry timing, so use bounded backoff and explicit UI rather than invented response fields.

## Conversation and media contracts

[Upload trust](milestones/upload-trust.md) reads v3.24.0's `uploads_allowed` (top-level in `session.php`), its `uploads_allowed_changed` event and `403 upload_trust_required`. It doesn't raise the minimum: on a server older than 3.24.0, a missing field keeps uploads as they were.

[Room-draft retention](milestones/room-draft-retention.md) is entirely client-side; it adds no endpoint, idempotency key, event or send guarantee. Existing send timeouts/cancellation remain ambiguous across room navigation. A fresh automatic GET is not consent to retry: retain the unknown flag until explicit history reconciliation and a duplicate-risk choice, or explicit local discard. Discard cannot retract an accepted message.

| Existing request | Actual payload/response implications | Source |
|---|---|---|
| `GET rooms/list.php`, `detail.php?room_id=42` | Joined role/invitation/room restrictions, unread and `last_read_message_id`; public read does not imply joined realtime | [rooms](https://github.com/Thiesi/ChitChat/blob/4f53ff497f5572072fddad42d8ac3979e9cdf0d1/docs/api/rooms.md) |
| `GET rooms/messages.php?room_id=42&before_id=80&limit=50` | Exclusive older cursor; oldest-to-newest page; `{messages:[...]}`, no `has_more` or around/after cursor | [endpoint](https://github.com/Thiesi/ChitChat/blob/4f53ff497f5572072fddad42d8ac3979e9cdf0d1/public/api/v1/rooms/messages.php#L16) |
| `POST rooms/send.php` | `{room_id:42,body:"hello",reply_to_message_id:null}`; HTTP 201 message or `/ping` result; no idempotency/client-message-key contract | [send](https://github.com/Thiesi/ChitChat/blob/4f53ff497f5572072fddad42d8ac3979e9cdf0d1/public/api/v1/rooms/send.php) |
| `POST rooms/read.php` | `{room_id:42,message_id:80}`; monotonic clamped read cursor; capped unread count | [rooms](https://github.com/Thiesi/ChitChat/blob/4f53ff497f5572072fddad42d8ac3979e9cdf0d1/docs/api/rooms.md#room-discovery) |
| `GET direct-messages/conversations.php?limit=100` | Up to 100 recent conversations, no paging; per-peer unread count/last message | [DM service](https://github.com/Thiesi/ChitChat/blob/4f53ff497f5572072fddad42d8ac3979e9cdf0d1/src/DirectMessage/DirectMessageService.php#L84) |
| `GET direct-messages/history.php?user_id=7&before_id=80&limit=50` | Oldest-to-newest within page; viewer-specific sender/recipient/outgoing/read state; body/reply/mentions/reactions, not full mutation/file metadata | [DM history](https://github.com/Thiesi/ChitChat/blob/4f53ff497f5572072fddad42d8ac3979e9cdf0d1/src/DirectMessage/DirectMessageService.php#L173) |
| `POST direct-messages/send.php` | `{recipient_user_id:7,body:"hello",reply_to_message_id:null}`; 1-4000 trimmed characters; no self-send; generic blocked unavailability | [DM contract](https://github.com/Thiesi/ChitChat/blob/4f53ff497f5572072fddad42d8ac3979e9cdf0d1/docs/api/direct-messages.md#post-apiv1direct-messagessendphp) |
| `POST direct-messages/read.php` | `{user_id:7}` marks all incoming unread from peer as of server operation; no bounded through-ID field | [read implementation](https://github.com/Thiesi/ChitChat/blob/4f53ff497f5572072fddad42d8ac3979e9cdf0d1/src/DirectMessage/DirectMessageService.php#L353) |
| `rooms/message-mutations.php?room_id=42&message_ids=...` and `direct-messages/message-mutations.php?message_ids=...` | Batches up to 100 visible IDs; room query additionally requires room ID. Returns current body, deleted/edited flags and action permissions. Do not detect deleted DMs from placeholder text | [mutations](https://github.com/Thiesi/ChitChat/blob/4f53ff497f5572072fddad42d8ac3979e9cdf0d1/docs/api/message-mutations.md) |
| Room/DM `react.php` / `unreact.php` | `{message_id:80,emoji:"..."}`; fixed six-emoji set and idempotent add/remove | [vocabulary](https://github.com/Thiesi/ChitChat/blob/4f53ff497f5572072fddad42d8ac3979e9cdf0d1/src/Reactions/ReactionVocabulary.php#L9) |
| `POST attachments/upload.php` | Multipart `room_id`, optional `caption`, optional reply ID and `file`; separate DM path uses recipient field | [files](https://github.com/Thiesi/ChitChat/blob/4f53ff497f5572072fddad42d8ac3979e9cdf0d1/docs/api/attachments.md) |
| `GET direct-messages/attachments/metadata.php?message_ids=...` | Enrich DM history/SSE visible IDs with attachment metadata; participant authorization required for bytes | [DM files](https://github.com/Thiesi/ChitChat/blob/4f53ff497f5572072fddad42d8ac3979e9cdf0d1/docs/api/direct-message-attachments.md) |
| `POST search/messages.php` | `{query:"term",scope:"all",limit:25,offset:0}` with CSRF; query 2-200 chars, limit 1-50, offset at most 5000; `{results,has_more,next_offset}`; excerpt is plain text | [search](https://github.com/Thiesi/ChitChat/blob/4f53ff497f5572072fddad42d8ac3979e9cdf0d1/docs/api/message-search.md) |

Replies are server-resolved within the conversation. Unavailable targets are `available:false` with `message:null`. Mentions are resolved and authorized on the server; Android provides suggestions without creating notifications itself. Room reactions in shared SSE need viewer-ID recalculation. Block relationship contains only `blocked_by_me` and `messaging_available`. Ignore is separate room-only presentation/attention behavior. Retained revisions are not erased on participant edit/delete; attachment access disappears before physical retention cleanup.

M4a implements the [existing-session DM protocol prerequisite](milestones/M4a-direct-protocol.md), not native DM screens. Actual DM mentions have only `user_id`/`username`, and quoted targets have no room `type`; use distinct DTOs. History and inbox previews are enriched with current exact-ID mutations and file metadata. Omitted retained rows do not change raw pagination evidence. A confirmed201 send returns its validated ID before any fallible refresh. Read sends only `{user_id}` and may mark an arrival absent from rendered history; the consumer must refetch and maintain local unseen attention separately from server unread counts. Fresh bootstrap supplies non-E2EE/retention/inspection and separate revision-review policy; a missing disclosure disables DMs, not otherwise compatible room access.

M4b1’s [state prerequisite](milestones/M4b1-direct-state.md) uses those existing history/metadata operations for bounded canonical windows with one original session capability. Raw cursors progress through empty enriched pages; fixed upper bounds survive retention removing all rows. Read-race attention/extra-acknowledgment warnings are local deductions, not new server counts/cursors. Native viewport, navigation and event consumers remain M4b2.

M4b2 now supplies the [native inbox/thread consumer](milestones/M4b2-native-direct-messages.md), including original-session policy/bootstrap and canonical SSE/foreground reconciliation. It uses no additional endpoints and never interprets the absence of a block/read SSE event as unchanged state. Native read proof cannot turn whole-peer acknowledgment into a bounded atomic cursor; local attention remains explicitly separate. M4c typing/ignore/notification endpoints, M5 actions/media and M6 UnifiedPush remain separate compatibility slices. No live DM acceptance is implied.

The shared executor permits16MiB only for bounded room/DM history, DM conversation previews and mutation batches, still with25-second timeouts. PHP's [JSON encoder](https://github.com/Thiesi/ChitChat/blob/4f53ff497f5572072fddad42d8ac3979e9cdf0d1/src/Http/JsonResponse.php#L22) escapes supplementary Unicode into12-byte surrogate pairs:100 messages with4000-codepoint bodies and full quoted bodies can exceed9MiB without violating the API. Other small JSON/auth and every error response remain capped at1MiB; exports separately retain16MiB/120seconds. Excess bulk data fails explicitly without logging out or introducing an unbounded buffer. This is a client safety bound, not a server response-size guarantee.

M3b implements the room HTTP subset through the existing session transport; [source locations and verification](milestones/M3b1-conversation-protocol.md) distinguish it from realtime integration. History returns ascending, exclusive-before IDs without `has_more`; retain the raw cursor even when mutation enrichment omits unavailable exact IDs. Canonical tombstones clear body/reply/file details but retain reactions. `rooms/read.php` can return0 after retention or a cursor already advanced by another device. `rooms/pings.php` returns at most100 private sent/received pings, ascending in a separate ID namespace. Session ignore/mute/display policy must be refreshed before rendering; an absent required policy is an explicit compatibility failure. Message timestamps include PDO space-separated offsets, whereas pings use RFC3339; neither is interpreted in a guessed timezone.

Only `/me` and `/ping` are server commands. `/dm`, `/topic`, `/shrug`, `/help` are implemented by the browser through ordinary APIs/local behavior; port them intentionally. Formatting is ChitChat's restricted grammar, not arbitrary HTML or full Markdown. [Browser commands](https://github.com/Thiesi/ChitChat/blob/4f53ff497f5572072fddad42d8ac3979e9cdf0d1/public/assets/js/slash-commands.js), [formatting](https://github.com/Thiesi/ChitChat/blob/4f53ff497f5572072fddad42d8ac3979e9cdf0d1/public/assets/js/message-format.js).

## Room-ignore mutation prerequisite

[M4c3a](milestones/M4c3a-ignore-protocol.md) uses existing `POST users/ignore.php` with `{user_id,ignored}` and current session CSRF. Its complete `ignored_user_ids` result replaces confirmed IDs while preserving other policy. Unknown policy is not empty; original session scope, a shared runtime policy-write/bootstrap gate and non-cancellable fenced cleanup prevent stale replies. Failed/cancelled changes require explicit session GET, not POST replay. [M4c3b](milestones/M4c3b-native-ignore.md) adds native member controls and canonical reconciliation without a new route/event. This remains room presentation/attention, not DM blocking; native guest/live acceptance is separate.

## Account-wide typing preference

M4c1 consumes top-level optional `session.php.share_typing` and existing `POST account/typing.php` with current session CSRF and a JSON Boolean. Its HTTP200 Boolean is authoritative, not the requested value. Missing/null bootstrap values stay unknown; quoted Boolean strings are incompatible. Failed/cancelled changes need explicit session GET reconciliation, never POST replay. The setting is bilateral across rooms/DMs and all devices, not a notification toggle. See [preference contract/tests](milestones/M4c1-typing-privacy.md).

[M4c2](milestones/M4c2-foreground-typing.md) consumes existing `POST typing.php` with exactly one room/recipient ID and strict Boolean `signalled`, plus the existing `typing` event. False is normal suppression. No message text, stop endpoint, new stream or server timestamp field is added. Local monotonic receipt metadata bounds queued display; server8s expiry/browser6.5s display and4s attempts remain compatible. Original session scope and current privacy/permission rules gate foreground member consumers. Guest/native-live acceptance remains separate; no new backend capability is assumed.

## SSE, presence, and state recovery

`GET events/stream.php` authenticates via cookie and releases the PHP session lock before polling. Header `Last-Event-ID` wins over `after_id`. Since v3.10.0 the client always adds `?resume=settled` ([realtime.md at v3.10.0](https://github.com/Thiesi/ChitChat/blob/b2791a0/docs/api/realtime.md)): the frame `id:` is then a non-decreasing resume position that may be below `data.id`; a reconnect may resend events above it, de-duplicated by `data.id`; control frames keep their shape with no `id:`; bare `id:` lines are optional and OkHttp doesn't surface them. Stream duration is about 25 seconds, polling 500ms in batches of 100; comment heartbeat every ten seconds, `retry:1000`. [Stream source](https://github.com/Thiesi/ChitChat/blob/4f53ff497f5572072fddad42d8ac3979e9cdf0d1/public/api/v1/events/stream.php#L20).

Persistent frame:

```text
id: 1235
event: room_message
data: {"id":1235,"type":"room_message","room_id":42,"actor_user_id":17,"payload":{"message":{}},"created_at":"..."}
```

The empty message above illustrates nesting only; actual DTO fields come from room history. Persistent event vocabulary includes `room_message`, `message_deleted`, `direct_message`, `message_reaction_changed`, `rooms_changed`, `ping`, `typing`, `room_broadcast`, `global_broadcast`, `presence_changed`, `forced_logout`. Edits republish the canonical message ID; one transport event ID is not one new chat message. There are no verified DM-read or block-change events: refresh read/relationship state through existing HTTP APIs on entry/resume and after local actions. Unknown events must not crash the client. [Realtime docs](https://github.com/Thiesi/ChitChat/blob/4f53ff497f5572072fddad42d8ac3979e9cdf0d1/docs/api/realtime.md), [DM realtime vocabulary](https://github.com/Thiesi/ChitChat/blob/4f53ff497f5572072fddad42d8ac3979e9cdf0d1/docs/api/direct-messages.md#realtime-delivery).

There is also **unnumbered, unenveloped** forced invalidation:

```text
event: forced_logout
data: {"reason":"session_invalidated"}
```

Handle it before normal persistent-event parsing. The stream checks account validity on each poll. The reason is an open value: the v3.22.1 server also sends `session_revoked` when this session is removed under signed-in sessions on the web. Since [#431](milestones/M3c1-realtime-protocol.md#skipped-events-and-any-logout-reason-431) the client ends the session for every unnumbered `forced_logout`, whatever its reason, and shows or keeps no reason. [SseEncoder](https://github.com/Thiesi/ChitChat/blob/4f53ff497f5572072fddad42d8ac3979e9cdf0d1/src/Realtime/SseEncoder.php#L33).

The M3c1 [protocol foundation](milestones/M3c1-realtime-protocol.md) also accounts for two implementation details: standard SSE readers can carry a previous ID into that unnumbered control; and `RoomListSignal`'s empty PHP array serializes as `payload:[]`, not only the conceptual `{}`. Persistent forced-logout payloads include the newly assigned `session_version`; an equal/newer freshly authenticated version is not invalidated by a retained old event. The unnumbered server invalidation remains unconditional. No foreground consumer or cursor-storage guarantee follows merely from implementing these protocol operations.

M3c2's [foreground runtime](milestones/M3c2-foreground-runtime.md) consumes these operations without a backend change, with an in-memory validated cursor and canonical invalidation hints rather than a snapshot guarantee. It validates actual room/ping/reaction/presence/broadcast payloads before acknowledgement. `room_message` can represent an edit, not just a new row; room reaction `reacted_by_me` reflects the actor, so future UI consumers must re-read canonical personalized metadata. `rooms_changed`/unknown additive events trigger reconciliation. Presence cleanup/renewal must not silently recreate a pruned room lease on background or network return. M3c3 will connect the directory/transcript and deliberate presence UI; M3c2 does not claim those screens current merely because SSE opened.

M3c3a's [canonical room-window reader](milestones/M3c3a-canonical-history.md) uses only existing exclusive-before history and exact-ID metadata enrichment. Raw pagination can advance even if enrichment removes every row. Fresh history, not metadata alone, updates attachments and off-window quoted summaries. Coverage/older-availability fields are bounded client deductions, not new response fields or atomic snapshot guarantees; the same original session capability fences the entire traversal.

IDs are globally ordered but not contiguous per user. Current membership is checked on event reads; public history before joining does not grant room realtime. DMs publish separate perspective-correct events to the two participants. `rooms_changed` and `presence_changed` invalidate/refetch. Typing expires after eight seconds; room/presence invalidations after one hour, pings after one day; maintenance separately prunes the ledger by configured retention. `Last-Event-ID` alone is therefore insufficient after backgrounding. [Event selection](https://github.com/Thiesi/ChitChat/blob/4f53ff497f5572072fddad42d8ac3979e9cdf0d1/src/Realtime/EventRepository.php#L96), [cleanup](https://github.com/Thiesi/ChitChat/blob/4f53ff497f5572072fddad42d8ac3979e9cdf0d1/src/Maintenance/CleanupService.php#L39).

Presence POST is `{connection_id:"<UUID>",room_id:42,interacted:false}`. Renew foreground leases, set activity true only for deliberate interaction, use `room_id:null` for leaving presence. Response includes `idle_seconds`, `warning_seconds`, `expired`, `lease_seconds`. Membership survives expiry; refetch aggregate users instead of synthesizing them from events. Typing posts contain only room or recipient ID; account `share_typing` is bilateral; the browser sends at most every four seconds and displays about six seconds. [Presence](https://github.com/Thiesi/ChitChat/blob/4f53ff497f5572072fddad42d8ac3979e9cdf0d1/docs/api/presence.md).

## Notifications, policy, account, and administrative authorization

[M4c4a](milestones/M4c4a-notification-contracts.md) consumes existing `GET account/notifications/list.php` (`before_id>0`, `limit1..100`) and CSRF `POST account/notifications/read.php` with integer `ids` (max100, empty/duplicate valid) or `{all:true}`. List rows are ID-DESC/exclusive-before; raw last ID/page size derive local cursor/more evidence, not a server snapshot. `unread_count` is independent of the loaded page. Read returns `updated`/`unread_count`; zero is valid, foreign IDs are ignored, and All includes unloaded/new arrivals at server operation time. These IDs/read flags are not room/DM read cursors. Original-session access, bounded JSON, actual Boolean flags, explicit error handling and no implicit POST replay reuse the existing transport. M4c4c2 consumes native list/read/count state; general destinations remain pending.

The strict parser recognizes actual service-generated room/message/ping, numeric DM `user_id` or the v3.9.0 `with` (equal when both appear; not identity-by-`peer_name`), bare `/messages.php` as the Direct inbox, account and future guest-registration links only on the selected HTTPS origin/port. It rejects traversal-normalized paths, credentials, duplicate decoded keys, foreign origins and malformed IDs; an unknown link does not discard the notice text. Parsing is not navigation or authorization. Existing room/DM history can fetch an exact target plus older context with `before_id=target+1` (omit before for maximum signed ID); validate the exact returned ID and reauthorize, never silently show latest as the requested target. This requires no invented around endpoint. [Room implementation](https://github.com/Thiesi/ChitChat/blob/4f53ff497f5572072fddad42d8ac3979e9cdf0d1/src/Room/MessageService.php#L52), [DM implementation](https://github.com/Thiesi/ChitChat/blob/4f53ff497f5572072fddad42d8ac3979e9cdf0d1/src/DirectMessage/DirectMessageService.php#L173).

Compatibility/security detail: notification rendering can include usernames and mute reasons even though introductory backend documentation says otherwise. Treat returned text/details as private, untrusted plain text; no raw chat-body or blanket lock-screen-safety inference is made. Native guest consumption and notification/push consumers are separate slices; no new backend dependency or event was added here.

[M4c4b1](milestones/M4c4b1-message-target-state.md) implements the GET/state prerequisite for those exact numeric targets through one original-session capability and the existing history/metadata endpoints. Verify exact ID AND room/peer/viewer namespace; missing/omitted targets are unavailable and tombstones remain available. The bounded page retains raw older cursors; ping targets use only existing latest100 records. Fresh bootstrap/disclosure is mandatory, current ignore/mute policy is rebound after final awaits/consumption, and room-ignore never becomes DM block. This adds no backend requirement, read acknowledgment, native target screen or notification navigation claim.

[M4c4b2](milestones/M4c4b2-native-reply-targets.md) consumes those unchanged contracts for native same-conversation reply previews. Exact target adoption is a historical window, not an acknowledgment/idempotency/presence authority. Missing IDs differ from same-resource403/404 access loss: only the latter retires the current inaccessible pane, still bound to the original request/account/room or peer. Normal CSRF errors remain recoverable without resource revocation. Both panes preserve current policy, drafts/unknown writes and fixed bounds after retention empties a range. No new server dependency or browser-session bridge is introduced; center/ping/cross-conversation links remain separate.

Notifications list/read are account-scoped, durable and independent of transport; IDs/read state differ from room/DM read cursors. Server renders bounded text/links. Existing Web Push subscribe is `{endpoint:"https://...",p256dh:"...",auth:"..."}`; **never send a raw Firebase SDK token there**. UnifiedPush supplies the actual endpoint/key fields and can use this contract unchanged with the existing VAPID/`aes128gcm` worker on compatible HTTPS-443 endpoints. The current notification payload is `{title,body,link,app_name}`; no guaranteed notification ID or native binding may be assumed. Mention/ping push preferences and quiet hours exist. Security/policy kinds cannot be individually muted server-side, but OS/device permissions still control delivery. The dispatcher suppresses and marks quiet-hour notifications dispatched rather than queueing them until morning. Preserve that behavior. Ordinary DM arrival has no durable notification kind. [Web Push API](https://github.com/Thiesi/ChitChat/blob/4f53ff497f5572072fddad42d8ac3979e9cdf0d1/docs/api/web-push.md), [dispatcher](https://github.com/Thiesi/ChitChat/blob/4f53ff497f5572072fddad42d8ac3979e9cdf0d1/src/WebPush/WebPushDispatcher.php#L127). See [push compatibility, custom-port defect and hardening](push-architecture.md).

Account APIs cover avatars, date/clock, ignore, password, identities, MFA metadata, export/closure/restore. Guest opt-in is per endpoint; guests may report room messages/read their notifications/ignore/open profiles, but cannot use DM/upload/search/account/admin. Preserve session-only lifetime and read/write room controls. [Guest contract](https://github.com/Thiesi/ChitChat/blob/4f53ff497f5572072fddad42d8ac3979e9cdf0d1/docs/api/guest-access.md).

Moderation queues expose exact submitted evidence within current role scope, not surrounding DMs or attachment-download authority. Native message/user actions should consume server moderation capabilities; hidden controls do not replace backend checks. Admin role replacement/reset/policy changes and exact DM/revision inspection require step-up; ordinary reversible moderation does not uniformly require it. Exact revision review and canonical DM inspection are separate configurable capabilities, each requiring a reason and successful-access audit. Retain policy disclosures and never infer permission from a role string alone. [Admin](https://github.com/Thiesi/ChitChat/blob/4f53ff497f5572072fddad42d8ac3979e9cdf0d1/docs/api/admin.md), [reports](https://github.com/Thiesi/ChitChat/blob/4f53ff497f5572072fddad42d8ac3979e9cdf0d1/docs/api/moderation-reports.md), [review](https://github.com/Thiesi/ChitChat/blob/4f53ff497f5572072fddad42d8ac3979e9cdf0d1/docs/api/message-revision-review.md).

## Compatibility policy

The supported minimum is released [ChitChat v3.10.0, tag b2791a0](https://github.com/Thiesi/ChitChat/releases/tag/v3.10.0); settled SSE resume (`resume=settled`) is required
([server-update check](milestones/server-update-check.md)). Historical `/api/v1` deployments receive no guessed fallback.
Unknown JSON fields are tolerated, required security fields validated, unknown roles grant no
privilege. The [server-update check](milestones/server-update-check.md) compares numeric application.version
and checks the session/feature contract at setup/revalidation. Network failures keep their existing error handling,
not a guessed server-too-old result. Optional capability false/unknown states grant no permission and do
not trigger endpoint guessing. Record configured optional features and actual integration
results per tested installation, without secrets.

[M5g3f upload-byte evidence](milestones/M5g3f-upload-byte-evidence.md) adds only local
SHA-256/size evidence over the eventual immutable file bytes. Multipart fields and
original-session authorization are unchanged; no digest parameter, deduplication
endpoint or implicit retry is introduced. Native reconciliation/consent remains
a separate consumer of the existing history attachment metadata.

[M5g3g preparation routing](milestones/M5g3g-attachment-preparation-routing.md) is
local-only signature/cleaner selection. It neither changes multipart/session APIs
nor promotes unknown MIME into a server-policy fact. Size/type checks still apply
to the eventual payload; classification grants no membership, upload or retry
authority. Native original-choice handling and provider acceptance remain separate.

### Name lookups

Four lookups send the start of a username: direct message people search, @-mention completion, inviting someone to a room, and the administrators' list of people. With `capabilities.lookups_by_post: true` (ChitChat v3.26.0, `docs/api/lookups.md` there) `SessionHttp.lookup` sends it in a POST body with the session's token, so it stays out of the web server's access log. Any other server gets the GET form. The latest bootstrap decides, and a failed lookup is never sent again in the other form. Validation, answers, rate budgets and session fences are the same for both.
