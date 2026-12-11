# Looking after reports

Design: [moderation.md](../design/moderation.md). Server contract: ChitChat v3.10.0, `docs/api/moderation-reports.md`.

- **Where.** The You tab has "Looking after {installation}" with "Reports" and how many are open ("50+" past one page). The
  app asks only for accounts that may have reports at all (a global moderation role, or an owner's or moderator's room), each
  time the tab comes up; the row appears only after the server has answered. A refusal takes it away again, a lost
  connection doesn't. Nothing polls, and there's no dot on the tab.
- **The list** is newest first, 50 at a time, with filters for the status and for messages or people. A row says whom a
  report is about, its status, where it happened and how many reports there are, never what was written. Coming back reads
  the first page again.
- **One report.** The message as it was kept with each report (different versions stand side by side), or who the person was
  when they were first reported and the picture they had. Everything people wrote is plain text: no formatting, no link, no
  file to open. A reported direct message says that the rest of the conversation stays private.
- **Claim, Release, Close** are one POST each and never resent. A lost answer is settled by reading the report once; if that
  fails too, nothing more is sent until **Check** has read it. "Done" needs the report to be in the asked-for state with this
  account as the one who did it.
- **Take action…** loads the person's profile once, in the report's room if that still exists, and opens
  [moderating in place](moderation-in-place.md). It isn't there for a report about yourself.
- **Closing** asks one question with nothing preselected. "No rule was broken" dismisses the report and every other answer
  resolves it. It says that it only records the outcome, does nothing to the person or the message, and that the people who
  reported it aren't told. "Something else" needs a note; only moderators see notes.
- **All reports about {name}** goes back to the list with only that person's, any status. A server that ignores that filter is
  treated as unusable: everyone's reports never pass as one person's.
- **Waiting.** Reading shares `MODERATION_QUEUE`, deciding shares `MODERATION_ACTION`; each says its own wait.
- **Memory only.** Evidence, names, details, notes and the picture are never stored or logged. The evidence goes when the
  report's screen is left, and at once when the server stops allowing it. A decision that was already sent still finishes.

- **Remove message…** is there while the room still has the reported message and this account may remove it
  ([removing a message](moderation-in-place.md#removing-someones-message)); one read of the message's own state says so.

Not here yet: the rest of administration.

Tests: `ReportCaseProtocolTest`, `ReportCaseViewModelTest`, `ReportQueuePresentationTest` (captures `reports-*` in
`find-people-presentation`).
