# Google Play store listing

Status: the owner approved the listing text, icon, feature graphic and screenshots on 2026-12-18. The owner submits
everything in Play Console. Facts in the listing must match the build being released: features not shipped at release
are left out, never promised. What to enter in the Play Console forms is in [play-console.md](play-console.md).

Fixed by maintainer decisions: CCM is the **generic ChitChat app**, the publisher is **NETWORK
XXIII**, and the public pages are at **https://ChitChat.NETWORKXXIII.de**.

## Listing fields

| Field | Proposal | Limit |
|---|---|---|
| App name | **ChitChat: Community Chat** (alternative: "ChitChat for your server") | 30 characters |
| Short description | **Chat with your own community, on your own server. Rooms, DMs, no ads.** (71) | 80 characters |
| Category | Communication | — |
| Tags (Play's list) | Messaging, Group chat (pick from Play's available tags at submission) | up to 5 |
| Contact email | chitchat@NETWORKXXIII.de | — |
| Website | https://ChitChat.NETWORKXXIII.de | — |
| Privacy policy | https://ChitChat.NETWORKXXIII.de/app/privacy | required |
| Account deletion URL | https://ChitChat.NETWORKXXIII.de/app/delete-account | required |
| Ads | None | — |
| In-app purchases | None | — |

### Full description (≤ 4,000 characters)

Rewritten against build 4; approved by the owner on 2026-12-18.

> **Your community's chat, on your community's server.**
>
> ChitChat is the app for ChitChat servers: chat that families, clubs, teams and friends run themselves. Enter your
> server's address, sign in or create an account, and you're in. Some servers also let you look around as a guest.
>
> **Rooms where people gather.** See who's here right now, join the rooms you like, and pick up conversations where
> you left them.
>
> **Direct messages** with the people on your server, plus replies, reactions, mentions and search.
>
> **Photos and files.** Send pictures and documents, or share them into ChitChat from other apps. Location data is
> removed from photos before they're sent, unless you choose to send the original.
>
> **Notifications your way.** ChitChat works with UnifiedPush and the delivery app you choose. Don't have one? Use
> Google's delivery instead. Either way, the delivery service can't read what a notification says.
>
> **Calm by design.** No ads, no tracking, no analytics. Light, dark and pure-black themes.
>
> **Look after your community.** Manage your rooms, invite people with a QR code, handle reports and moderate from
> your phone.
>
> **Honest about privacy.** Your messages are stored on your server, run by the people you chose. They aren't
> end-to-end encrypted, and the app tells you how long your server keeps direct messages and whether its
> administrators can inspect them.
>
> **Report, ignore, block.** Report messages and people, ignore people in rooms, and block them in direct messages.
>
> ChitChat needs a ChitChat server. If someone invited you, they'll know the address. The app is open source.

Passkeys and signing in through the browser aren't mentioned until they've worked against a real server.

Rules for the description:
- No claims about features not in the release build.
- Never say "secure messaging" or "encrypted chat" without the "not end-to-end encrypted" line.
- Accessibility claims ("built for TalkBack…") only after the release accessibility gate
  (accessibility-verification.md L5) has passed.

## Graphics

### App icon (512×512)

`assets/store/icon-512.png`, rendered from `assets/store/icon.html`: the Lantern mark from [app-mark.md](app-mark.md) on
Night ink, a full-bleed square (Play applies its own mask), no text and no glow. It's framed on the mark (80 of the
108 units), because Play shows the whole square while a launcher crops the outer part of the adaptive icon.

### Feature graphic (1024×500)

`assets/store/feature-graphic-1024x500.png`, rendered from `assets/store/feature-graphic.html`. Approved by the
owner on 2026-12-18, with the icon:
- Night ink background with one soft honey glow behind the mark (the only place besides Welcome
  where the glow belongs to the mark);
- the Lantern mark on the left third;
- the wordmark "ChitChat" in Bricolage Grotesque 800 and the line "Your community's chat" in
  `textMuted`;
- no screenshots, no device frames, and no small text. Play may crop or overlay the edges, so
  keep important content inside the central 80%.

### Phone screenshots (1080×1920)

Seven portrait screenshots in `assets/store/screenshots/`, approved by the owner on 2026-12-18, in this order:

| # | File | Screen | Caption |
|---|---|---|---|
| 1 | `1-room.png` | A room with a photo, reactions and a mention | "Where your people gather" |
| 2 | `2-rooms.png` | Rooms | "All your rooms at a glance" |
| 3 | `3-direct.png` | Direct | "Direct messages, simply" |
| 4 | `4-welcome.png` | Welcome | "Your community. Your server." |
| 5 | `5-photo.png` | A photo ready to send | "Photos without your location" |
| 6 | `6-black.png` | The room from 1 in the pure-black theme | "Easy on OLED, easy on eyes" |
| 7 | `7-report.png` | The report form | "Something off? Report it." |

- They show the app's own screens, captured on an emulator from a debug build of the build 5 code with made-up people,
  rooms and messages. No real server, user or message appears. One emulator icon was removed from the status bar. The
  capture code was never merged.
- The two photos are from StockSnap under CC0: [Sunset Sky](https://stocksnap.io/photo/sunset-sky-AEZFIY52F7) (1 and 6)
  and [Tomatoes Garden](https://stocksnap.io/photo/tomatoes-garden-CJTVRG2IOX) (5).
- `assets/store/frame_screenshots.py` adds the Night ink background, the honey glow and the caption. It takes the folder
  of raw captures, an output folder, the Bricolage Grotesque font file and the path to Microsoft Edge.
- Retake a screenshot when its screen changes visibly. Never edit the app's content in an image.
- Tablet screenshots aren't proposed until a tablet layout exists.

## Content rating and policy notes (for the maintainer)

- **User-generated content:** yes. Covered by guidelines acceptance, message reporting,
  reporting a person (ChitChat#159, reporting.md), ignore and block.
- **Users interact:** yes (chat). **Shares location:** no (photo location is removed).
  **Digital purchases:** none.
- **Data safety:** use the approved facts in `play-readiness.md` §4.
- **Account deletion:** in-app (Delete account) plus the web page URL above.

## Acceptance

| ID | Requirement | Verify |
|---|---|---|
| P-190 | Every listing claim matches the release build. Bracketed sections are removed unless shipped. | R |
| P-191 | Screenshots show the app's real screens, unchanged in the release build, on fictional demo data and in the order above. | R |
| P-192 | Icon and feature graphic follow app-mark.md (no glow in the icon, glow allowed in the feature graphic). | R |
| P-193 | Name, description, graphics and submission are approved by the maintainer. | R |
