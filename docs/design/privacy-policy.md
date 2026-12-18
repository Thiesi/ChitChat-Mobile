# ChitChat Android app: privacy policy

Status: **approved 2026-11-08** by the maintainer (issue #1, comment 6719241315). **Publish after
the pre-publication checklist passes against the first Play build**, through Ops: Roanoke when
the first Play upload is prepared, not before: several statements describe features that aren't
shipped yet (photo location removal, share copies, push and FCM). Any later factual change to
this text goes back to the maintainer through the technical lead. Two factual changes (server
rules and documents, ChitChat#160; reports about people, ChitChat#159) were approved by the
maintainer on 2026-11-08 (issue #1, comment 6727725892). The password-reset addition to Account
details (ChitChat#155) was approved on 2026-11-09, the maintainer's local date (issue #1,
comments 6728485518 and 6728505611, posted 2026-11-08 23:11 and 23:13 UTC).
The profile-picture addition to "What you create" was approved on 2026-11-09 (issue #1,
comment 6734871007).
The Install Referrer addition to "What the app stores on your phone" was approved on 2026-11-24,
relayed by the technical lead and applied verbatim.
Six factual corrections from the pre-publication check against main 70efd14 (the profile picture,
reports about people, the session key, the notification keys and guidelines agreement, the
Direct labels and the Google Play read) were approved on 2026-11-28 (issue #1, comment
7245403516), relayed by the technical lead and applied verbatim.
Additions for two-step codes, passkeys, signing in with another service and sharing into the
app, and the "from ChitChat" clarification of the share-copy bullet, were approved by the owner
on 2026-12-15 (asked directly) and applied verbatim; they match NETWORK XXIII's central app text
(site main 241ea4d), which must not be contradicted.
The operator clause (NETWORK XXIII also runs ChitChat.NETWORKXXIII.de; short version, "Who is
responsible" and "Other requests", linking https://NETWORKXXIII.de/privacy/#dienst-chitchat) was
approved by the owner on 2026-12-15 (asked directly), raised by NETWORK XXIII: dev.
Web and mail addresses are spelled with NETWORKXXIII.de in capitals since 2026-12-18 (approved by the
owner, asked directly); only the capitalisation changed.
The "What you search for" line was approved by the owner on 2026-12-18 (asked directly) and applied verbatim, with a
new "Last updated" date.
It is built from the approved data safety facts (`play-readiness.md` §4) and the existing
in-app disclosures. It will be published at **https://ChitChat.NETWORKXXIII.de/app/privacy** (maintainer
decision, 2026-11-08). Publisher (NETWORK XXIII) and contact
(chitchat@NETWORKXXIII.de) are set; only the publication date remains, set at publication. Every factual statement must be re-verified against the shipped app before
publication. Placeholders are written as **[PLACEHOLDER]**.

Editorial notes for reviewers are in *italic brackets* and aren't part of the published text.

---

## Privacy policy for the ChitChat Android app

*Last updated: 18 December 2026*

### The short version

- ChitChat is an app for **self-hosted** chat servers. Your account and your messages live on
  the server you choose, run by that server's operators. The people who make this app don't
  receive your messages or account data, unless you use a server they run themselves, such as
  ChitChat.NETWORKXXIII.de.
- The app sends your data **only** to the server you chose, and, if you turn on notifications,
  encrypted notification payloads through the delivery app you chose.
- The app has **no analytics, no advertising and no crash-reporting services**.
- **Messages aren't end-to-end encrypted.** Your server's operators can technically access what
  is stored on their server.

### Who is responsible for your data

ChitChat servers are run independently by their operators, for example a family, club or
company. **The operator of your server decides how your data is stored, kept and used, and is
responsible for it** (in GDPR terms, the operator is the controller for the data on their
server). Questions or requests about your account and messages go to them.

The makers of this app (**NETWORK XXIII**) provide the app. We don't receive your account or
message data, unless you use a server NETWORK XXIII runs itself, such as ChitChat.NETWORKXXIII.de.
For that server we are its operator, and [its privacy notice](https://NETWORKXXIII.de/privacy/#dienst-chitchat) applies. *[Reviewer note:
the linked notice is NETWORK XXIII's English page; the German page
(https://NETWORKXXIII.de/datenschutz/#dienst-chitchat, same anchor) is binding.]*

### What the app sends, and where

**To the server you choose:**
- **Account details:** your username and password when you sign in or register, and, if you
  reset a forgotten password, your recovery key and new password. Registration can also send an
  optional birth date, which the server uses for age-restricted rooms. If you use two-step
  sign-in, the code from your authenticator app or a recovery code. If you sign in with a
  passkey, only your password manager's one-time answer to your server's request; when you add a
  passkey, its public part, which your server stores.
- **Signing in with another service** (only if your server offers it): you sign in to that
  service in your browser, and the app never sees that password. Your server's page sends back a
  one-use code, which the app exchanges with your server once.
- **What you create:** messages, replies, reactions, edits and deletions; files and photos you
  send; reports you submit about messages or people: the reason and any details you add (for a
  report about a person, your server also records their name and profile picture at that moment,
  as moderators see them).
- **What you search for:** when you search messages or look for people, the app sends what you
  typed to your server to find matches. Your server's operator decides whether its logs keep it.
- **Session data:** cookies and security tokens the server uses to keep you signed in.
- **Notification settings:** if you turn notifications on, the delivery address and encryption
  keys the server needs to send you notifications.

Before a photo is uploaded, the app **removes location information** (GPS data) from it by
default.

All connections to your server use **HTTPS**. The app connects only to the server address you
entered, and doesn't follow redirects.

**To the notification delivery app you choose** (only if you turn notifications on):
ChitChat doesn't run in the background. It uses UnifiedPush: a separate delivery app you choose
receives notifications from your server and wakes ChitChat. The notification content is
**encrypted** between your server and this app (Web Push encryption, RFC 8291), so the delivery
service can't read it. If no UnifiedPush delivery app is installed, ChitChat offers Google's
Firebase Cloud Messaging instead, used only if you choose Use Google, and Google then transports
these encrypted messages. Google can see that a notification was delivered to your device and
when, but not what it says. The app doesn't include Google's Firebase software; it uses
UnifiedPush's standard Web Push delivery.

**To anyone else:** nothing. The app contains no analytics, advertising or crash-reporting
software, and it doesn't sell or share your data.

### What the app stores on your phone

- **Your sign-in session**, encrypted with a key held in Android's keystore, in your phone's
  secure hardware where it has it. The key can't be exported.
- **Passkeys** (Android 14 and later) are created and kept by the password manager you chose in
  Android, not by ChitChat. You delete a passkey in the password manager.
- **Notification keys** (only if you turn notifications on): the delivery address and
  encryption keys for this phone, stored encrypted with a separate key in Android's keystore.
  They're deleted when you turn notifications off or sign out.
- **Your agreement to a server's guidelines:** the server, your account ID and the guidelines
  version you agreed to, so the app doesn't ask again. It's kept when you sign out and removed
  when you choose Forget server.
- **App settings:** the server address, appearance (light, dark, pure black) and similar
  preferences.
- If you installed the app from a ChitChat server's link on Google Play, the app asks
  Google Play, on your phone, for that server's address to fill it in for you, and stops asking
  once it has an answer. It isn't sent anywhere.
- **Unsent drafts and temporary display data** (for example images you opened) are kept **in
  memory only** while the app runs. They aren't saved to storage.
- When you **share** text, a link, a photo or a file **into** ChitChat from another app, it waits
  in memory, in the message field of the conversation you choose. It reaches your server only
  when you tap Send, and photos have their location removed, as with files you attach.
- When you **share** a file **from** ChitChat to another app, a temporary copy is made for that app. It is kept
  for 24 hours so the other app can finish opening it. After that it's deleted the next time
  you open the app or share a file. Signing out deletes it straight away.
- Files you **save** or **export** go to a location you choose, and stay there under your
  control. Exports aren't encrypted, and the app tells you so.
- The app **turns off Android cloud backup** for its data.

Signing out removes your session from the phone.

### Your server's own rules and practices

What happens to your data **on the server** (how long messages are kept, who can moderate, and
whether administrators can inspect direct messages) is decided by your server's operator. The
app shows what the server reports, for example the direct-message retention period and whether
inspection is enabled, under **Messaging details** in Direct and **Privacy and retention** in each
conversation.

Editing or deleting a message doesn't necessarily erase earlier versions that the server
keeps. *[Matches the existing in-app disclosure.]*

If your server publishes its own rules, privacy policy or legal notice, the app shows them or
links to them. Those documents come from your server's operator, not from the app maker. When
you agree to your server's rules, the app tells your server which version you agreed to, and
your server keeps that record with your account.

### Your choices and rights

- **Export your data:** You → Privacy and security → Export personal data saves a copy of your
  account data from your server to a file you choose.
- **Delete your account:** You → Privacy and security → Delete account closes your account on
  that server. You can restore it for 14 days. After that, your name is replaced with "Closed
  account" and your personal details are cleared. Messages you sent stay visible to the people
  who received them, under that server's retention policies. You can also close your account
  through your server's website or by contacting its operator.
- **Notifications:** turn them off at any time in You → Notifications or in Android's settings.
- **Other requests** (access, correction, erasure beyond the above) go to **your server's
  operator**, who holds the data. The app makers can't fulfil them, because we don't have your
  data, unless your server is one NETWORK XXIII runs, in which case we handle them as its
  operator.

### Children

The app isn't directed at children. Each server's operator decides who may join and may restrict
rooms by age.

### Changes to this policy

If this policy changes, we'll publish the new version here with a new date, and point to it from
the app.

### Contact

Questions about the app: **chitchat@NETWORKXXIII.de**.
Questions about your account or messages: the operator of your ChitChat server.

---

## Verification checklist before publication (not part of the published text)

- [ ] No analytics, ads or crash SDKs in the release build's dependency set.
- [ ] Session vault uses the Android Keystore AES-GCM key; backups are disabled
      (`allowBackup=false`, data extraction rules).
- [ ] Photo location removal ships as specified in `files-media.md`.
- [ ] Drafts and images aren't written to disk, and share copies expire after 24 hours, are deleted at the next start or share after that, and are deleted on sign-out.
- [x] Embedded FCM distributor ships (maintainer, 2026-11-08); the FCM sentence is final. Verify it's used only when no UnifiedPush distributor is installed.
- [x] Publisher (NETWORK XXIII) and contact (chitchat@NETWORKXXIII.de) filled in; confirm the mail alias works before publishing. URL: https://ChitChat.NETWORKXXIII.de/app/privacy.
- [ ] Re-verify the Install Referrer read (once, on device, host only, nothing sent) against the shipped build.
- [ ] Re-verify passkeys (Android 14+, Credential Manager only, nothing stored by the app), browser sign-in (one-use code, memory only) and share-in (memory only, nothing sent without Send, location removed) against the shipped build.
- [ ] Wording consistent with the data safety form answers.
