# Play Console: what to enter for the first public release

Status: **proposal, 2026-12-18.** The owner submits everything in Play Console; nothing here is submitted. Listing text
and graphics are in [store-listing.md](store-listing.md), the approved privacy facts in
[play-readiness.md](play-readiness.md) §4. Check every line against the build that goes out.

## Order

1. Closed test with the release candidate, if Play asks for it before production (see below).
2. App content forms and the store listing (they can be filled in while the test runs).
3. Apply for production access, then release the tested build or a newer one with small fixes.
4. Once the listing is public: tell CC: dev (the store link on ChitChat sites, switched off until then) and
   NETWORK XXIII: dev (the app text on the central privacy page). Then publish the Play-signed APK on GitHub Releases.

**Closed test.** Play requires it for personal developer accounts created after 13 November 2023: at least 12 testers,
opted in without a break for at least 14 days, then an application whose review usually takes up to seven days
([Google](https://support.google.com/googleplay/android-developer/answer/14151465?hl=en)). Someone who leaves and
comes back starts their 14 days again, and Google also looks at whether testers used the app. Invite a few more than 12.

## App content

| Form | Proposed answer |
|---|---|
| Privacy policy | https://ChitChat.NETWORKXXIII.de/app/privacy |
| Ads | No |
| App access | Restricted: needs an account. Give the test account and steps below |
| Content rating | Communication app. Users interact and exchange content: yes. Location shared: no. Purchases: no. Moderation, reporting and blocking: yes |
| Target audience | 16–17 and 18+ (**owner decides**; TalkSquare asks for 16, and the privacy policy says the app isn't directed at children) |
| Data safety | See below |
| Account deletion | In the app, and https://ChitChat.NETWORKXXIII.de/app/delete-account |
| News, health, finance, government | No |
| Child safety standards | Required for the Social and Dating categories and for anonymous or random chat apps ([Google](https://support.google.com/googleplay/android-developer/answer/14747720?hl=en)). We use Communication. Guests choose a room and show a name, so this shouldn't apply. If Play Console asks anyway, it needs a public standards page and a named contact |

### App access: what the reviewer needs

A dedicated ordinary account on ChitChat.NETWORKXXIII.de, without two-step sign-in, that never expires. It should be
a member of one room with a few harmless messages and have one direct conversation with another test account. The owner
types the password into Play Console; it never goes into this repository, an issue or a chat.

> 1. Tap Get started. Enter ChitChat.NETWORKXXIII.de as the server and tap Continue.
> 2. Tap Sign in and enter the username and password given here. No code is needed.
> 3. Tap I agree on "Before you chat".
> 4. Rooms, Direct, Activity and You are at the bottom. Long-press someone's message to report it. Delete account is
>    under You, Privacy and security.

Walk through these steps on the release build before submitting and correct any label that differs.

### Data safety

Google counts data as collected when the app sends it off the phone, and the page doesn't exempt a server the person
chose. So this proposal declares it, and declares nothing as shared, because people send it to their own server by
their own action. **The owner decides the final answers.**

| Data type | Collected | Required | Purpose |
|---|---|---|---|
| User IDs (username) | Yes | Yes | App functionality, account management |
| Other personal info (birth date at sign-up) | Yes | Optional | App functionality, account management |
| Other in-app messages | Yes | Optional | App functionality |
| Photos, videos, audio, files and documents (attachments, profile picture) | Yes | Optional | App functionality |
| Other user-generated content (reports, reactions, room texts) | Yes | Optional | App functionality |
| Device or other IDs (the notification address, only with notifications on) | Yes | Optional | App functionality |
| In-app search history | Yes (see the note) | Optional | App functionality |
| Location, contacts, calendar, health, finance, browsing, crash logs, diagnostics | No | — | — |

- Search: ChitChat's code never stores a search term (CC: dev, v3.25.2). Message search sends it in the request body. People
  search and @-mention completion send the start of a username in the address, which a web server's access log can keep.
  That's up to each operator, so "processed only in memory" can't be promised.
- **Privacy policy gap:** it doesn't say that the app sends search terms to the server. Add a line before release, with
  the owner's approval.
- Encrypted in transit: yes. People can ask for deletion: yes, with the page above.
- Nothing is sold or used for advertising or analytics. The app has no such library (dependencies re-read 2026-12-18).

## Before the production release

| Check | State on 2026-12-18 |
|---|---|
| Owner's phone test of build 4 | In progress: works in general, small cosmetic issues |
| The session no longer gets stuck after a long break (#426) | Open: needs a few days of normal use |
| Notifications on a locked phone | Open |
| TalkBack walkthrough ([accessibility-verification.md](accessibility-verification.md) L5) | Open. The listing makes no TalkBack claim until it's done |
| Passkeys and browser sign-in against a real server | **Blocked:** ChitChat.NETWORKXXIII.de and TalkSquare.me both answer `native_passkey_origins` and `native_auth_handoff` with false, so the app can't offer them there. Ops must add the app's package and Play signing certificate to `NATIVE_ANDROID_APPS` |
| Opening from a server's Play link fills in the address | Open: only testable with a Play install |
| API 26 device | Open: emulator at least |
| Privacy and deletion pages | Live (200); privacy wording matches the app |
| Store graphics and screenshots | Open |
