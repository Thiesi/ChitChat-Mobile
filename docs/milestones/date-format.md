# Date format and clock

You → Appearance → **Date and time**: the account's date format and a 12- or 24-hour clock, as on the website's account
page (ChitChat `docs/api/account.md`, "Date and time display", read at b2791a0). The app already followed the choice in
conversations; now it can be made here.

- **Choices.** The fourteen formats the server accepts (`DATE_LOCALES`, its own order) and Automatic, which is this phone's
  language and clock setting. Each format is named in its own language and shows this moment in that format, so nobody has to
  know what "en-AU" means. A format chosen on a newer website that this app doesn't offer stays listed as the current one.
- **Saving.** A tap is one `account/display-preferences.php` POST with both settings, serialized against the session read
  like the ignore list. The screen shows only what the server confirmed. Nothing is sent again by itself; after a lost
  answer the app says so, and choosing again is safe because it sets a value. Leaving the screen lets the request finish;
  another account drops it.
- **Who.** Signed-in members, and only while the session's preferences are known. Guests and signed-out people follow the
  phone.
- **Every date follows it.** `LocalDisplayPreferences` carries the choice to the screens outside conversations (profile card,
  sign-in places and methods, two-step, recovery key, Manage room, people, documents, announcements, notification devices),
  which used only the phone's language before. New screens format with `shownLocale()`. The scheduled-deletion page and the
  password reset are shown signed out, so they keep the phone's format. The time zone is always the phone's.

Evidence: `SessionHttpTest`, `SessionRepositoryTest`, `DateFormatViewModelTest`, `NavShellJourneyTest`,
`DateFormatPresentationTest` (captures `dateformat-*` in `you-presentation`). Live acceptance pending.
