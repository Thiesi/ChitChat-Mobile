# Policy documents O3a2: the document screen and its entry points

Native consumers for [O3a1](policy-documents-o3a1.md), following
[play-readiness.md](../design/play-readiness.md) §1 "Document screen" and "Legal notice" (P-176, P-173). Released ChitChat
v3.10.0 [docs/api/policies.md](https://github.com/Thiesi/ChitChat/blob/b2791a0/docs/api/policies.md). Rules acceptance
and the Create-account consent line are O3b. Terms of service (ChitChat#429) follow [below](#terms-of-service-429).

## Reading

`PolicyReads.policyDocument(name, expected)`, implemented by `SessionRepository`, makes one public
`policies/show.php` read. It works signed in or signed out.
- It's fenced to the rendered session's server and generation: a missing server or a change during the read is a
  typed EXPIRED failure, so the screen offers Try again rather than staying on Loading.
- It's refused while the server-update state shows (nothing new starts, [server-update check](server-update-check.md)).

`PolicyDocumentViewModel` holds one document in memory while its screen is open. Retry is a fresh GET. A real departure
or a session change drops the document; a configuration change keeps it. Nothing is cached on disk. Each screen
instance owns what it opened: a leaving screen's late close (during its exit transition) can't wipe the document a
newer screen has just opened.

## The document screen

It's a pushed screen with Back. The title is "{installation}'s rules", "{installation}'s privacy policy" or
"{installation}'s terms of service"; the installation is the application name, else the host with the display-only dot
break.
- **Hosted:** the caption "Version {n} · Updated {date}" (rules) or "Updated {date}" (privacy and terms). The body is the
  Markdown through `PolicyDocumentFormatting`: headings in the Lantern Title role (level 2, Bricolage Bold) or the Label
  role (level 3 and below, system sans SemiBold, sentence case) with 8dp more space above them, body text,
  lists with markers, nesting (16dp per level) and 8dp between items, code as plain text, and no server HTML or WebView.
  Links are underlined in `steward`, like message links. The column is limited to the 640dp reading width.
- **External:** "{installation} publishes this document on its website.", the URL's host, and **Open in browser**,
  for `https` only. Anything else shows "This document's address isn't secure, so the app won't open it. Ask the person
  who runs the server." and no button.
- **NotPublished:** "{installation} hasn't published this document yet." This isn't an error.
- **Failure:** the error line with **Try again** (a GET).
- **Links:** every link in a document, and the external Open in browser, go through the shared **explicit external
  choice** (`ExternalLinkChoice`), which names the destination before anything opens:
  - `https` → the browser;
  - `mailto` → the mail app;
  - `http` (or anything else) → titled "Not a secure link": "This link to {host} isn't secure, so the app won't open
    it." with only Close.
  - The P-221 accessibility-feedback dialog now uses the same component, with its tags and copy unchanged.

## Entry points

Each row appears only when `policies` discovery publishes that document; missing (unknown) or None shows nothing.
- **Server found** (onboarding step 3): "{installation}'s privacy policy", "{installation}'s rules" and
  "{installation}'s terms of service", in that order, below the privacy line (the link O2a deferred). They're hidden
  while the server-update state shows.
- **You → About and privacy:** the same rows in the same order (also hidden while the update state shows), then
  "**{installation}'s legal notice**" with the open-external icon. The legal notice is a link only, with no document
  screen, and opens through the explicit choice.
- Every row (and the legal notice) wraps with `Lantern.wrappingButton`, the 24dp corner cap (P-78), so a label on three
  lines at 200% keeps its glyphs.

Signed out, the screens are onboarding destinations (`policy/rules`, `policy/privacy`, `policy/terms`). Signed in,
they're shell destinations under You (`you/policy/…`), so neither path crosses the other graph. Both sets are registered
from `PolicyDocumentName.entries`, and every split on a document name is an exhaustive `when` (the bar title, the title,
the caption, the route, the discovery entry), so a new name can't fall into another document's branch.

## Terms of service (#429)

ChitChat#429 adds a fourth installation document, merged in ChitChat main at
[596169b](https://github.com/Thiesi/ChitChat/blob/596169b0ea8dab3870714c84809242842c38238c/docs/api/policies.md), not yet released (ChitChat's changelog lists it under Unreleased, after v3.16.0). The minimum backend stays v3.10.0: `terms` is presence-gated, so
an older server simply publishes no terms.
- **Discovery:** `policies.terms` is `null` or `{url, updated_at}`, decoded like the other entries (`PolicyLink`, no
  version). Missing, null and malformed all mean no terms; only the `policies` object itself being absent means unknown.
  `terms` sits inside `policies`, so it never changes the [server-update](server-update-check.md) decision.
- **Reading:** `PolicyDocumentName.TERMS` reads `policies/show.php?document=terms` through the same fenced `PolicyReads`.
  Hosted terms send `version: 0`, which decodes to none (the existing ≥ 1 rule): the document is Hosted, with the caption
  "Updated {date}" only, never NotPublished or an error. `404 policy_document_not_found` is NotPublished.
- **Languages:** `lang` and `translation` (`{lang, html, markdown}` or null) are not decoded in this slice (TL ruling);
  the main `markdown` is the binding text. Showing a translation or marking the language for TalkBack is a later slice. That
  slice is #435 (below).
- **Bar and title:** "Terms of service" and "{installation}'s terms of service" (PL).
- **Rows:** on Server found and You → About, after privacy and rules (above). None on "Before you chat", the
  re-acceptance screens, or for guests.
- **The Create form's consent line** also shows when terms are published, with or without rules: see
  [O3b2's Create form](rules-acceptance-o3b2.md#create-form-onboarding-step-4b). Terms have no acceptance and no
  version: registration still sends only `accepted_rules_version`, and only with rules.

## Verification

- `PolicyReadsTest` (JVM, a real `SessionRepository` over fixture TLS): the read signed out and signed in; EXPIRED
  for another server's or an earlier generation's session; refused (INCOMPATIBLE) while the update state shows.
- `PolicyDocumentViewModelTest` (JVM): reopening the same document and scope keeps it; a newer scope reloads; close drops
  it and drops a late result; a leaving screen's late close keeps the newer screen's document (also for the same
  document reopened); Retry is a fresh read; a stray cancellation from the read becomes Failed with Try again,
  never a stuck Loading.

- `PolicyDocumentJourneyTest`:
  - Server found shows only published rows and opens a hosted document;
  - no discovery shows no rows;
  - document links go through the choice (https gets Open, http the insecure line with no Open);
  - per-link routing in a mixed paragraph: the second link, targeted by its own annotation, gets its own dialog in
    both orders (http after https, https after http);
  - external https opens through the choice, external http shows the insecure line;
  - NotPublished; a failure, then Retry as a fresh GET;
  - signed in, You shows both rows and the legal notice link through the choice, with a version caption.
- `PolicyDocumentPresentationTest`, light and dark: a hosted document with every element (H2, H3, a nested list,
  inline links including an http one, escaped HTML, a code span), external and not published at default and 200%;
  the http link's dialog, loading and failure at 200%. 18 captures (`ccm-policy-presentation`).
- #429 (terms):
  - `PolicyProtocolTest` (JVM): terms as an object, null, missing and malformed; version 0 read as none; hosted terms
    with `lang` and a non-null `translation` decode to the main Markdown only; external and NotPublished terms.
    `ServerUpdateTest`: terms inside `policies` never change the update decision. `PolicyReadsTest`: TERMS read and
    fenced like the others. `PolicyDocumentViewModelTest`: hosted terms without a version are Hosted.
    `SessionRepositoryTest`: terms without rules send no `accepted_rules_version` and nothing about terms.
  - `TermsPresentationTest`: the row order and separate 48dp rows on Server found and About, the terms row opening
    the terms document, "Before you chat" without terms, and the hosted terms dialog (bar, title, "Updated" caption
    only). Captures `onboarding-*-found-{termsprivacy,all}`, `you-*-about-{termsprivacy,all}` and
    `policy-light-{default,font200}-terms-hosted`.
  - `ConsentLineTest` (JVM): the six sentences and the two cases without a line, link ranges from argument positions
    (an installation name containing the terms' words can't move a link), and a change of terms alone resetting the
    review key. `TermsConsentJourneyTest`: the same eight cases on screen with each link on its own words, each link
    opening its own document, terms without rules (with and without privacy) following #390's first-tap rule and then
    submitting, all three documents, and the terms alone resetting the review. Captures
    `auth-*-create-termsprivacy-block`, `auth-light-font200-create-all-block` and
    `auth-light-font200-consent-{termsprivacy,all}-before-first-tap`.

## #435: translation section (2026-12-10)

PL layout: the binding main text always comes first, whatever the phone's language, with nothing saying either part is or
isn't binding. A translation (v3.17.0, presence-gated) adds a jump link under the caption, labelled with the section
heading (48dp, steward link style, the Lantern `arrow-down` glyph with no description), and after the main text the web's
section break: 32dp above a 1dp `outline` divider, 24dp below it, then "English version" or "Deutsche Fassung"
(`translatable="false"`, titleLarge, heading semantics) and the translation in the main text's block spacing. The tap
scrolls the heading to the scroller's top through `PinnedActionSlot`'s frame and `scrollBy` (ScreenContent and the
document dialog's pane) and moves no focus; TalkBack reaches the section by heading navigation (TL). Every part carries
its language as a `SpanStyle.localeList`, which Compose 1.11.4 turns into a LocaleSpan in the accessibility text
(`AndroidComposeViewAccessibilityDelegateCompat.android.kt:1205-1219`, `AndroidAccessibilitySpannableString.android.kt:186`,
`SpannableExtensions.android.kt:504-516`); what TalkBack speaks stays with the owner's checks. Captures
`policy-{light,dark}-{default,font200}-translation-{top,section}`, the terms dialog's
`policy-light-{default,font200}-terms-translation-section` (the consent path; TermsPresentationTest also checks the
divider, the English heading and text after the German main text) and `policy-translation-metrics.txt` (6 lines: link
height, heading top and divider gap); `policy-light-*-terms-hosted` now shows the jump link, a named change (PL), since
its fixture is the real v3.17 decode. The document pane's slot reaches only `PolicyDocumentScreen`: `PinnedAction` and
`RegistrationForm`, the other `LocalPinnedActions` readers, never compose inside it.
