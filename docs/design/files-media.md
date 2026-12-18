# Files, images and sharing: presentation specification

Status: presentation spec for M5 files, media and sharing, written ahead of the engineering
slices (technical lead's plan, issue #1). It designs only what the existing APIs support and
follows the existing write contracts. Upload and download transport, storage and the
dependency choices are engineering decisions inside those slices. Mockups: `RoomFiles`,
`ShareIn` and `ImageViewer` on the canvas.

## What the server provides (ChitChat v3.2.1)

- **Upload:** one file per request, as multipart.
  - Rooms: `POST attachments/upload.php` with `room_id`, optional `caption` (≤ 4,000
    characters, mentions parsed), optional `reply_to_message_id`, and `file`. Persistent
    membership and the age policy are required.
  - DMs: `POST direct-messages/attachments/upload.php` with `recipient_user_id` and the same
    optional fields. Limited per hour per route (see the policy below). An empty caption
    makes the filename the body. A block returns `403 direct_message_unavailable`.
  - Success is `201` with the created message. The message, metadata and realtime event commit
    together. **There is no idempotency key**, so an interrupted upload has the same ambiguity
    as a text send.
- **Upload policy (ChitChat#156, merged in main `4db1147`, v3.3.0).** `GET session.php` carries
  a top-level `attachments` block: `{max_bytes, allowed_mime_types[], previewable_mime_types[],
  rate_limits: {room: {maximum_attempts, window_seconds}, direct_message: {…}}}`.
  - `null` when signed out and for guests. A **missing key** means an older server: the policy
    is unknown.
  - `max_bytes` is the effective limit, enforced exactly as advertised. **`max_bytes: 0` means
    uploads are unavailable on this server.**
  - **Invalid** (client state, M5g1/PR #143): the block is valid JSON but its settings can't be
    used (for example an impossible limit or inconsistent type lists). The client then disables
    **only uploads**. Sign-in, rooms, DMs and viewing files keep working. It's distinct from a
    missing key (Unknown), `null` (guests, Unavailable) and `max_bytes: 0`. The client knows only
    that it **couldn't read** the settings, not that the server refuses files, so the copy never
    says the server refuses them.
  - It is read from the existing bootstrap and refreshed with it. No new requests.
- **Refusals:** every size rejection is `413 attachment_too_large` with an integer
  `error.max_bytes`, including bodies PHP discarded (the old misleading 400 is gone). A reverse
  proxy may still answer with its own **non-JSON 413**: that's a definite "too large" refusal
  with an unknown limit, never unknown delivery. Other errors: `attachment_type_not_allowed`,
  `attachment_type_unknown`, `attachment_empty` and `membership_required`.
- **Quotas count attempts,** refused ones included (default 10 per hour per route). Pre-checks
  therefore protect the person's quota as well as their time.
- **Throttling:** `429 rate_limited` carries `error.retry_after_seconds` (ChitChat#157, merged).
  It's phrased per `status-presentation.md` "Waiting times". When it's absent the wait is
  unknown, and the client never parses the English text.
- **Image dimensions and previews** (ChitChat#158, merged in ChitChat main `6e736be`; contract
  and the technical lead's decisions in issue #1, comment 6729141144):
  - `width` and `height` (integer or null) are the **oriented** display dimensions of the
    original. They're null for non-images, older uploads and unreadable headers.
  - `preview` is `{url, width, height, mime_type: "image/webp", size_bytes, sha256}` or null.
    It's a WebP rendition with the long edge at most 1024 px, metadata stripped. A GIF's
    preview is a **static first frame**. `url` is a same-origin relative path, resolved
    against the chosen origin and used as given.
  - `variant=preview` downloads have the same authorization, deletion and retention checks as
    the original. They're `private, no-cache` with a quoted SHA-256 ETag (`If-None-Match` gets
    `304`). A missing rendition is `404 attachment_preview_unavailable`, never the original.
  - Client check: the presence of the `width`/`height` keys. A non-null `preview` advertises the
    rendition. Missing keys mean an older server, so everything below falls back to the
    no-dimensions behavior.
- **Metadata:** `{id, name, mime_type, size_bytes, sha256, previewable, width, height,
  preview}` in the upload response, room and DM history, realtime, search and export. DM
  history still needs the bounded metadata endpoint for visible IDs, which the client already
  uses.
- **Download:** `GET …/download.php?id=…` with the session cookie, plus `inline=1` for previewable
  images only (JPEG, PNG, GIF, WebP). `410` for deleted. Authorization is re-checked on every
  request. Responses are `no-store`.
- **Not end-to-end encrypted.** DM files follow DM retention. Guests can't upload.

Anything not listed here (multi-file messages, video, audio) is out of scope
until the server offers it.

## Principles

- **Your file, your explicit send.** Picking or sharing a file never sends it. Nothing is
  uploaded until the person presses Send, and an interrupted upload is never retried
  automatically.
- **Pictures are worth their bytes, but only when wanted.** The transcript shows the server's
  small preview, not the original. Images load automatically only when cheap (see Image
  loading), and the original comes only when the person asks for it or it's cheap too.
- **Files stay in the app unless the person moves them.** Bytes live in memory for display.
  Saving uses a document the person chooses, and sharing uses a temporary grant.

## Photo privacy: location removed before upload

**Decision (technical lead, 2026-11-07):** the server stores files exactly as sent and doesn't
remove metadata. A phone photo often carries the GPS location where it was taken, such as
someone's home. So by default the client removes location metadata from photos before
upload:

- **What is removed:** GPS and location EXIF tags (the GPS IFD and location fields) from JPEG
  and WebP, and any equivalent location metadata in PNG. Other metadata may be removed too,
  but **orientation is preserved**, so photos don't arrive sideways.
- **How:** edit the metadata segments **without re-encoding** the image where the format
  allows it (JPEG/WebP EXIF and XMP removal). Re-encode only when location can't be removed
  otherwise. Then keep quality high and dimensions unchanged.
- **Which bytes:** the upload sends the cleaned bytes, and the SHA-256 reconciliation evidence
  is computed over **exactly the bytes uploaded**.
- **Which files are photos** (technical lead, issue #1, comment 6739224912): the file's own
  header (its magic bytes) decides. The provider's type or the Photo Picker can only make a
  file count as a photo, never stop it counting as one.
- **Presentation:** the pending card for a photo shows a small line, "Location removed",
  after cleaning. After **Send anyway**, the line becomes "**Location not removed**", with the
  Lantern `warning` triangle in `unsureLine` (PR #190). A photo is **never** sent silently with its location. Each case below gets
  an explicit choice, **Send anyway** or **Remove**:
  - **cleaning failed** (JPEG, PNG or WebP): "Couldn't remove the location from this photo.";
  - **a photo the app can't clean:** a recognized but unsupported image format (HEIC/HEIF,
    AVIF, GIF, BMP, TIFF or raw), or an item from the Photo Picker, or with an image type,
    whose header isn't recognized. The card reads: "The app can't remove location from this
    kind of photo, so it may show where it was taken." It says "may" because the app can't
    tell whether location is there, and it never names a format it couldn't recognize.
  - **Not a photo:** a file whose header isn't an image and whose type isn't an image (or is
    unknown) is sent unchanged, with **no line and no prompt**: PDFs, ZIPs and other ordinary
    files go straight to the normal send flow.
- A per-send or global opt-out (keep location) isn't part of this slice.

## Composer: attaching

- **Entry:** a paperclip icon button (48dp, label "Attach") **beside** the message field, in
  the order field · Attach · Send (or, when the field is narrow, the stacked composer of
  transcript-restyle.md, P-216), with Send pinned to the field as before (presentation lead,
  PR #190: the field's own semantics and keyboard contracts win over placing it inside the
  field). The reserved emoji slot moves beside it when emoji arrives. The icon is the Lantern
  `attach` glyph in `textMuted`. Hidden where uploads aren't allowed: guests
  (`attachments` is `null`), reading-only rooms, a blocked DM, or no permission to send.
- **Server without uploads (`max_bytes: 0`):** the paperclip stays visible, so the absence is
  explained rather than mysterious. Its label is "Attach, not available on this server", and
  pressing it shows a level-1 line above the composer instead of the sheet: "This server
  doesn't accept files." No picker opens and nothing is requested. Share-in treats files the
  same way (see Share in).
- **Unreadable file settings (Invalid policy):** the paperclip stays visible, labelled
  "Attach, not available right now". Pressing it shows a level-1 line above the composer instead
  of the sheet: "**The app couldn't read {installation}'s file settings, so sending files is off
  for now.** Messages work as usual." with **Check again**.
  - **Check again** is the existing explicit session refresh (one GET). If the next bootstrap
    has a usable policy, the paperclip works again. If it's still Invalid, the same line returns.
    Nothing is retried automatically, and no other request is made.
  - It's never phrased as the server refusing files, and it never shows a limit or a type list,
    because none could be read.
  - If it persists, a second sentence appears after a Check again that's still Invalid: "If this
    keeps happening, tell the person who runs {installation}."
  - Downloading, viewing, saving and sharing out files that are already in conversations are
    unaffected.
- **Choice sheet** (modals spec), two rows:
  - **Photo**: the system Photo Picker, images only, no storage permission;
  - **File**: the system document picker.

  - **With a policy,** both pickers filter to `allowed_mime_types`. Photo lists only the
    allowed image types, and the row is left out when none are allowed.
  - **Without a policy** (missing key), there's no filter and no pre-check, and the server's
    answer is shown.
  - The server stays the authority either way: a type it rejects shows its answer.
  - Below the two rows, one muted line when `rate_limits` exists for this route: "Your server
    allows {n} uploads {per hour | every {m} minutes}, refused ones included." It's phrased from
    `maximum_attempts` and `window_seconds` (3600 reads "per hour"), never as a live counter.
- **Pending attachment card** above the composer field, in the composer notice stack directly
  under the reply chip:
  - images: a locally decoded, downsampled thumbnail (decoded on the device, never uploaded
    early), filename, size ("2.4 MB") and **Remove** (the Lantern `close` icon, 48dp);
  - other files: a type icon (PDF, archive, text, table, code), filename, type and size, and
    Remove.
  - **The 40dp tile** holds the photo's centred square, cropped to the tile's corners. Without
    a preview (too large for the 16-megapixel guard, not decodable, or no memory for it) it's
    the Lantern `image` glyph for images, and it's always `document` for everything else, 24dp
    in `textMuted`. While preparing or sending, the progress ring takes its place. The tile
    never holds text; the type stays in the detail line ("PDF · 2.4 MB"). The picture is
    decorative: TalkBack reads the file name beside it.
  - **Card lines** carry a 16dp leading glyph, top-aligned with the first line, so they never
    differ by color alone (A-05): privacy lines use the `warning` triangle in `unsureLine` with
    `text`-colored copy, and blocking lines (too large, type refused, unreadable, too large for
    this phone, server off, settings unreadable) use the `error` octagon with `error`-colored
    copy. No full level-2 block is drawn inside the card.
  - The field's text becomes the caption. Placeholder while a file is attached: "Add a
    caption".
- **One file per message.** A second pick replaces the first after the decision dialog
  "Replace the attached file?". Multi-select isn't offered, because the API takes one file per
  request.
- The attachment is part of the conversation's in-memory draft, alongside text and reply
  (existing draft rules). It is never persisted. A process death drops it, as it drops text
  drafts today, and the content URI permission wouldn't survive anyway.
- **Pre-send checks (with a policy).** They run when the file is attached, against the bytes
  that would actually be uploaded (after location removal, P-157):
  - **Too large:** the card shows a level-2 line, "This file is {size}. This server accepts
    files up to {limit}." Send is disabled for this attachment, and Remove or Replace is
    offered. No POST is made, so no quota attempt is spent.
  - **Type not allowed:** when the provider reports a type that isn't in
    `allowed_mime_types`, the card says "This server doesn't accept {kind}." with a plural
    noun phrase for `{kind}`: "HEIC images", "MP4 videos", or "{EXT} files" with the extension
    in capitals when there's no friendly name. Send is disabled for it.
  - **Unknown type** (no type, or `application/octet-stream`): no pre-check. The server
    decides.
  - **Size display:** file size and limit use the same system formatter. If both round to the
    same text (for example 10.4 MB against a 10.49 MB limit), add one decimal until they
    differ, so the sentence never contradicts itself.
  - The policy can change between bootstraps. A server refusal always wins over the cached
    policy, and the card then shows the server's figure.
- **Without a policy** (an older server): no size or type pre-check and no guessed limit. The
  server's refusal is shown.
- **Local preparation failures.** Before any upload, the app reads the picked file into a
  bounded in-memory copy (and removes photo location). Two failures can happen there. **No
  upload occurred** in either case, and neither is a server refusal:
  - **Unreadable or empty file:** the provider can't be read, the file has no bytes, or the
    permission was lost. The card shows a level-2 line, "This file can't be read. Choose it
    again, or pick another." Send is disabled for it, and Remove or Replace is offered.
  - **Too large for this phone to prepare:** the copy would exceed the app's memory budget,
    which is an engineering bound per file (up to 32 MiB, lower on some devices or callers),
    **never a server limit**. The card says "This file is too large for this phone to prepare
    for sending. Try a smaller file." It shows **no number**, because the budget varies by
    device and isn't the server's limit. It never uses the server's "This server accepts files
    up to …" wording. Send is disabled for it.
  - Both happen locally and immediately, cost no quota attempt and are never retried
    automatically. The server's own `413` refusal keeps its separate copy (P-152).
  - Share-in shows the same lines on the "Send to…" card.

## Sending and delivery states

These extend the composer delivery states in [transcript-restyle.md](transcript-restyle.md)
and [communication.md](communication.md). Nothing renders as a bubble before the server's 201.

| State | What the person sees | Actions |
|---|---|---|
| Uploading, body still sending | The card shows a determinate progress ring with "Sending 1.2 of 3.4 MB". Field and Send are locked | **Cancel**: aborts the request while its body is still being written. Only then may the card say nothing was delivered, and the attachment returns to the draft. If the transport reports that the full body was already written when the cancel took effect, the outcome is **Unknown** (below), never non-delivery |
| Uploaded, waiting for the server | Indeterminate ring, "Finishing…" | none. Cancel disappears here and nothing in this phase claims non-delivery. Any interruption after the full body is written (cancel race, connection loss, timeout, genuine background) is **Unknown** |
| Confirmed (201) | The canonical message appears as a bubble; draft and card clear | — |
| Definite failure (server error before commit, too large, type not allowed, membership, 429, block) | A level-2 notice with the server's meaning: "Your server refused this file: it's larger than the {limit} it accepts." (413 with `error.max_bytes`) or "Your server refused this file: it's too large." (a non-JSON 413 from a proxy, with an unknown limit, still a definite refusal and never Unknown) / "This file type isn't allowed on this server." / "You've reached the upload limit. Try again in {wait}." (429 with `retry_after_seconds`, phrased per status-presentation "Waiting times"), or "You've reached the upload limit. Try again later." when the delay is unknown. Send stays available, and nothing uploads by itself when the time is up. The file stays attached | Remove or replace, or send again later |
| **Unknown** (anything after the full body was written: connection lost, timeout, a cancel that lost the race, ambiguous transport error) | The `unsureLine` notice: **"Not sure your file arrived."** with **Check history**. The file and caption stay attached | Check history runs the existing explicit reconciliation. If the message isn't found, the duplicate-risk dialog follows: title **"Send again?"**, body "We couldn't find it in recent messages. It may still have arrived. Sending again may post it twice." (technical lead decision, #184 comment 6803701401). Accepting the risk only unlocks a later, separate Send |

- **Reconciliation evidence (approved by the technical lead, 2026-11-07, PR #105):** the client
  computes the SHA-256 of the picked file. During Check history, a message of the viewer's own
  with the same `sha256`, sent after the attempt started, is offered as **evidence** ("We found
  your file 'diagram.png' sent at 18:02. Is this it?"). Constraints:
  - one streaming read over **exactly the bytes uploaded** (after location removal), the digest
    never logged or persisted;
  - only the viewer's own messages after the attempt start;
  - the person must confirm, and a match never resolves the state automatically;
  - no match falls through to the existing duplicate-risk dialog (copy in the Unknown row
    above). No match never proves non-delivery: the history page is bounded and clocks can
    differ. Those limits belong in the engineering note, not the UI;
  - a message with no `sha256` is never evidence.

  This isn't text deduplication.
- **Send when back online doesn't apply to attachments.** Offline, Send with an attachment
  stays available and fails definitely if it can't reach the server, or it is disabled with
  "Attachments can't wait for the connection" if engineering prefers that. Attachment drafts
  are never queued for an automatic upload (large bodies, expiring URI grants).
- Upload progress runs only while the app is in the foreground and the conversation is the
  owner. Leaving the app follows the existing genuine-background rules for in-flight writes.
  Navigation never cancels or replays a POST.
- **Cancel is not proof by itself (technical lead decision, 2026-11-08, issue #1).** The progress
  ring and "Sending" label are presentation; they never prove non-commit. Non-delivery is
  claimed only when the transport shows the request body was still being written when it was
  aborted. Everything else follows the existing POST-uncertainty contract: Check history, the
  SHA-256 evidence, then duplicate-risk consent.

## In the transcript

Within the transcript spec's bubble, run and chit rules:

- **Previewable images** (`previewable: true`):
  - **A frame sized before loading, that never changes size.** Its size comes from the
    metadata, so loading, failing or decoding never resizes the message, the transcript doesn't
    jump, and read proof and anchors aren't disturbed.
    - **With `width` and `height`** (both positive integers): the frame takes the image's
      aspect ratio. Its width is the bubble's content width, at most 280dp, and never wider than
      the image's own width in pixels at 1px per dp (small images aren't upscaled). Its height
      follows from the aspect ratio, clamped to **96–320dp**. When the height hits 320dp, the
      width shrinks to keep the ratio, but never below 120dp. When a clamp applies (panoramas,
      very tall images), the image is fitted inside with `contain` scaling on the `raised`
      background, so nothing is cropped.
    - **Without them** (null, zero, negative, or keys missing on an older server): the fixed
      **240×180dp (4:3)** frame, with `contain` scaling on `raised`, as before.
    - Either way: 14dp inner corners, the caption below, and the full image in the viewer.
  - **What loads into the frame:** the **preview** (`variant=preview`) when `preview` is
    non-null. It's decoded with downsampling to the frame size. With a null preview, the
    original loads as before (`inline=1`), under the same auto-load rule.
  - **GIFs:** the preview is a static first frame. The frame shows it with a small "GIF" badge
    (Label style, on a scrim in the corner) and a centered play glyph. Tapping opens the viewer,
    and that tap is the explicit request for the original, which animates there. The
    transcript never animates (battery).
    - **On Android 8.0–8.1 (API 26–27)** GIFs can't animate. The badge stays, the play glyph
      is left out (it would promise animation), and the viewer treats the GIF as a still
      image (see Full-screen viewer).
- **Other files:** a file card inside the bubble: type icon, filename (two lines max, ellipsized
  in the middle so the extension stays visible), "PDF · 2.4 MB", plus **Open** and **Save**
  (48dp each). The caption goes below.
  - **APKs** are **Save only**: no Open button, and no Share anywhere (TL, 2026-11-19 and
    2026-11-20). A file is APK-like when its MIME type is `application/vnd.android.package-archive`
    **or** its sanitized name ends in .apk, .apks, .xapk or .apkm (any case); such a file is never
    previewed, even under an image type. The card reads "{name}, {type}, {size}, Save".
  - **No overflow on the card (PL, F5b):** the card keeps Open and Save; Share lives in the
    message actions and the viewer. Image frames get no Save or Share buttons either.
  - **Displayed names (PL, F5b):** the name and its TalkBack label drop the bidi controls
    (U+202A–202E, U+2066–2069, U+200E, U+200F, U+061C; ZWJ and ZWNJ stay) and the label wraps the
    name as an isolated run, so a right-to-left name can't reorder "· 2.4 MB". The type is the real
    last extension of that stripped name, except that an APK-like file (by either rule) always reads
    "APK", in the label too, so a Save-only card never claims another type (PL, F5b).
  - **Open** hands the file to another app through the same temporary private copy as Share
    (see Share out), with the server's declared MIME type, never a sniffed one.
- **Image states:**

  | State | Shows |
  |---|---|
  | Not loaded (policy) | A `raised` box with a picture icon, "Photo · 3.4 MB" (the original's size) and **Show**. Show loads the preview when there is one |
  | Loading | The same box with a small static progress ring. No shimmer (P-34) |
  | Loaded | The image |
  | Failed (network, or the bytes don't match the server's `sha256`) | The box with "Couldn't load the photo" and **Try again**, an explicit GET retry. Mismatched bytes are discarded and never shown |
  | Can't show right now (no memory budget available) | The box with "Couldn't show the photo right now" and **Try again**. Nothing retries by itself |
  | Too large to show (beyond the display caps: 32 MiB raw or 16 megapixels, TL 2026-11-19) | Decided from the metadata before any fetch where possible. The box, "Photo · 48 MB · too large to show here", with no Show. Tapping opens the viewer, where Save and Share work. Only reachable without a preview, since previews are at most 1024 px |
  | Preview unavailable (`404 attachment_preview_unavailable`) | Not an error: the frame falls back to the original under the auto-load rule (loads if cheap, else **Show**). It's never retried as a preview in that session |
  | Gone (410) | A dashed box, "This file was deleted" |
  | Not allowed (403 or 404) | The box, "You can't open this file anymore" |
  | Offline | The box, "Photo · 3.4 MB · available when you're back online", with Show disabled |

- **Deleted messages** keep the tombstone from the transcript spec. No file card or image.
- **Accessibility:** the image's description is "Photo from {sender}, {time}" ("GIF from
  {sender}, {time}" for GIFs). In any state but Loaded, the state line follows after a full stop,
  without its "Photo ·" prefix and with "·" read as a comma (for example "Photo from Ana, 10:42.
  48 MB, too large to show here"); Loading adds "Loading". The caption isn't repeated there: it's
  read with the message's actions node. The API has no alt text, so don't invent descriptions.
  File cards read as "{name}, {type}, {size}, Open, Save".
- **Placement and taps (TL/PL, 2026-11-19, F3):** the frame or card sits inside the message's
  actions target (long-press and tap for Reply, Copy and so on) as its own TalkBack node with no
  click or long-click action, so a pointer tap on it opens message actions, as on text.
  - An attachment-only message keeps a separate, labelled "Message actions" node of at least 48dp.
  - Show, Try again (and in F5, Open and Save) are their own 48dp buttons and take their own taps.
  - The pressed ripple is clipped to the frame's corners.
  - The frame's label is heard once, on the frame's own node.
  - **F4 changes the tap:** a tap on the frame opens the viewer and takes precedence, with the click
    label "Open photo"; long-press keeps the message actions.
- **Staged in F3 (PL):**
  - file cards have no buttons until F5 and read "{name}, {type}, {size}" (APKs too);
  - frames had no tap action until F4, and the "Too large" box was static text;
  - GIFs showed the badge only until F4.
- **From F4 (TL/PL):** a tap on the frame opens the viewer ("Open photo") and takes precedence, while
  long-press keeps the message actions. Gone and not allowed have nothing to show, so their frame has
  no tap. Too large and offline open the viewer with their line. GIF frames show the play glyph only
  where the phone animates GIFs (API 28+); on API 26–27 the badge stays alone.
- **Where frames never appear:** reply quotes (a quoted photo stays text-only), search results,
  notification rows and push. A room row collapsed because its author is ignored shows no frame
  and requests nothing until revealed. A blocked DM thread loads like any other; the server decides
  access (TL).

## Image loading policy

The policy is local and read from existing system state, with no new requests:

- **Automatic** loading only for what the frame would load ≤ **2 MiB** while the network is
  **unmetered** (`ConnectivityManager` metered flag) and the message is on screen. "What the
  frame would load" is the preview when there is one (its `preview.size_bytes`), else the
  original (`size_bytes`).
- Otherwise **tap to show** (Show). Once shown, the image stays shown for that message during
  the session.
- Requests use the existing authenticated session transport and same-origin rules: the
  preview URL is resolved against the chosen origin and is never followed elsewhere. Originals
  use `inline=1`. No external image loader or loader cache.
- **No disk cache** (technical lead decision, 2026-11-09, matching the approved privacy
  policy's "in memory only"). The server allows caching previews on disk, and CCM doesn't. Decoded
  previews and originals go into a bounded, account-scoped **memory-only** cache, cleared on
  sign-out, account switch and generation change. A held preview's ETag is kept beside it, so
  re-showing it within the process may revalidate with `If-None-Match`. A `304` keeps the held
  bitmap, and nothing is revalidated once it's been evicted. Changing this needs a
  maintainer-approved policy change.
- **Setting deferred** (technical lead, 2026-11-07): a "Show photos automatically: on Wi-Fi /
  always / never" setting belongs to the later settings work. The files slice ships only the
  fixed default above.

## Full-screen viewer

- Opened by tapping a loaded image, or a not-loaded one, which loads it first.
- **Preview first, original on request.** When the transcript shows a preview, the viewer opens
  on that preview at once (no second download).
  - The original loads automatically only under the same rule: `size_bytes` ≤ 2 MiB on an
    unmetered network.
  - Otherwise the bottom bar shows **Load full image · 3.4 MB** (a text button in `overlayText`; on
    the black ground persimmon falls to 3.71:1, so every viewer text button uses overlay text, at 38%
    when disabled; PL J3). Only
    that tap fetches it, with a small static progress ring. A failure shows "Couldn't load the
    full image" with **Try again**, and the preview stays.
  - When the original arrives, it replaces the preview in place and zoom resets. Nothing loads
    on its own after a failure.
  - **GIFs:** opening the viewer from a GIF is the explicit request, so the original loads
    straight away and animates when ready. Until then, and offline, the static preview shows
    with the GIF badge.
  - Without a preview, the viewer loads the original as before.
  - **Integrity:** an original whose bytes don't match the server's `sha256` is a failure
    ("Couldn't load the full image" with **Try again**); the preview stays.
  - **Can't show right now** (no memory budget): "Couldn't show the full image right now" with
    **Try again**, and the preview stays.
  - **Too large to show:** with a preview, the preview stays, and **Load full image** is
    replaced by a `textMuted` line in the bottom bar: "Too large to show here at full size. Save
    or share it to view it in another app." Without a preview, the black ground shows "Too
    large to show here. Save or share it to view it in another app." Level 1, never an error.
  - **GIFs on API 26–27:** a still image: preview first, and **Load full image** under the
    normal rule (a still first frame), with one `textMuted` line in the bottom bar: "Animation
    isn't available on this phone. Save or share it to play it in another app." No Android
    version is named.
- Save and Share always use the **original**, never the preview.
- Black ground, edge-to-edge. Pinch and double-tap zoom, pan. Swipe down or Back closes.
- The top bar is on a scrim: Close, sender and time, **Save** and **Share**. The caption shows at
  the bottom on a scrim, expandable when long.
- One image at a time (no swiping between messages in this slice). GIFs animate here, and stop
  when the viewer closes or the app backgrounds.
- The viewer is a choice-sheet-class surface for contract purposes: it suppresses read and
  typing proof while open, as other modals do (modals spec).
- Accessibility: zoom gestures have button alternatives (zoom in, zoom out, reset). The image
  description is as above.
- **Save and Share in the viewer (PL, F5b):** two 48dp icon buttons at the end of the top bar, **Save**
  then **Share** (Share outermost), the Lantern `save` and `share` icons in `overlayText`, 38% when
  disabled; TalkBack reads Close, sender and time, Save, Share. They're absent on gone and not allowed,
  present for too large, and disabled offline, where the line reads "You can load, save or share the
  full image when you're back online." No Share for an APK-like file. The lines carry their full
  Save-or-share sentences again (F4 staged them without).
- **Zoom group (PL J2):** a horizontal pill on the overlay scrim with a 1dp border in overlay text
  at 24%, at the bottom end directly above the bottom block, 8dp from the edge inside the side insets:
  three 48dp buttons, "Zoom in", "Zoom out", "Reset zoom". Zoom out and Reset zoom are disabled at fit
  scale, and Zoom in at the maximum. TalkBack order: Close, sender and time, the image, the zoom
  group, the bottom bar. The pill never reaches the top bar.
  - **Wide windows (PL J8):** in a window wider than tall, the pill sits beside the bottom block instead of above it: at
    the end, bottom-aligned, 8dp from the edge and inside the insets. The caption-and-line column narrows by the pill's
    width plus 8dp; its height cap is unchanged, so an expanded caption keeps at least two lines. Portrait is unchanged,
    and the TalkBack order stays Close, sender and time, the image, the zoom group, the bottom bar (an explicit traversal
    order).
  - **Shared row (PL J8):** in a wide window, More/Less shares one row with the image action (Load full image · {size}, or
    Try again): More/Less at the start, the action end-aligned at the far end of the column, never touching; two rows only
    when they can't fit side by side, More/Less first. State lines (offline, waiting, failed, can't show, too large,
    animation) keep their own row above it; disabled buttons stay as they are. With no caption the row is just the
    action, start-aligned. At 200% the expanded caption keeps at least two full lines in the offer state, and at least
    one with a state line. TalkBack reads the caption, More/Less, the state line, then the action.
- **Insets (PL J1):** the top bar takes the top and side insets only; the bottom block the bottom and
  side insets only.
- **Offline (PL J4):** "The full image is available when you're back online." above a disabled Load
  full image. Back online, the viewer makes the opening decision once: an original within the
  automatic rule may load, anything else returns to the offer and waits for the tap.
- **Waiting (PL):** a 429 wait shows status row 7's line above the disabled Load full image, since the
  viewer covers the status slot: "Try again in {wait}." / "Try again in less than a minute." from
  the server's positive wait, or "Try again in a little while." without one (shared strings and
  formatter, P-106: display only, never an invented number, announced at most once a minute, the
  countdown bound to the viewer's composition). When it ends, the offer returns: never an automatic
  load, so no burst.
- **GIF badge (PL J5):** a GIF shown as a still (its preview, offline, a failed original, or API
  26–27) keeps the badge at the top start of the fitted image, 8dp in; it hides while zoomed or
  animating.
- **Caption (PL):** collapsed to two lines with an ellipsis and a 48dp "More" / "Less" button;
  expanded, at most the smaller of 40% of the window height and the space that keeps the zoom pill
  clear of the top bar, scrolling inside. A tap can hide the chrome (F6, below). The sender is
  server text: it's never ellipsized, so at 200% it may take more than two lines and break mid-token.
  An explicit Close sits in the top bar, so swipe-down is never the only way out. Sizes keep their
  number and unit together (a no-break space, PL J6).
- **Tap to hide the chrome (PL spec, TL rulings, F6, 2026-11-20).** F4 ruled "no tap-to-hide". At 200% in a
  short landscape window that left almost no image. Measured in the F6 captures (640×320dp, x=300), the top bar
  with a two-line sender runs 0–140dp and the bottom block 226–320dp, which leaves an 86dp clear band without a
  caption. With a collapsed caption the two scrims meet and the band is 0. The TL ruled this a defect, fixed by
  slice F6, and approved reversing the F4 ruling.
  - **What toggles it:** a single tap anywhere that isn't a control, after the system double-tap timeout, so a
    double-tap zooms and never flickers the chrome. The scrims, the sender and time, a collapsed caption and the
    state lines are plain content, so a tap on them toggles too: at 200% landscape there may be nothing else to tap
    (PL, TL agreed).
  - **What doesn't:**
    - Controls keep their own taps, even when disabled: Close, Save, Share, More/Less, Load full image, Try again,
      the whole zoom pill, and the transfer notice's buttons.
    - The expanded caption's scroller keeps its taps.
    - Pan, pinch, swipe-down and long-press never toggle.
  - **Hidden means gone:**
    - The top bar, the bottom block, the zoom pill and the GIF badge all leave. Nothing of them stays in semantics or
      the focus order; their semantics clear as the fade starts.
    - The image doesn't move or rescale.
    - Motion is a 150 ms fade both ways, instant when animations are off.
    - System bars stay as they are: no immersive mode in F6, which is left to the visual overhaul.
  - **Always shown (the toggle is off):**
    - with no image to look at (the too-large ground without a preview, gone, not allowed, nothing decoded yet);
    - while a transfer runs;
    - while assistive input is on: touch exploration, or an enabled service that takes over input (touch
      exploration, gestures or key filtering), judged by capability, never by app, and read as on when in doubt.

    Whatever turns the toggle off shows the chrome at once.
  - **What brings it back:**
    - a state line appearing or changing (offline, waiting, failed, can't show), compared by kind, so a line already
      present at opening doesn't prevent hiding;
    - a transfer's result line, once (saved, or a stop that shows a line). Progress is never a trigger. A transfer
      starting shows the chrome by running (TL).
    - any key except system keys, Back and Esc: it first shows the chrome and moves focus to Close, and that key
      does nothing else.

    Back and Esc always close the viewer, hidden or not.
  - **Anything that opens over the viewer shows the chrome first.** Today nothing can open while the chrome is
    hidden: Save, Share, More and the first-use note all start from visible controls. A later way in, such as a
    long-press menu on the image, must follow this rule.
  - **Accessibility actions on the image (TL):**
    - while hidden, its click action reads **"Show controls"** (`viewer_show_controls`), restores the chrome and,
      outside touch mode, moves focus to Close;
    - while shown and hideable, a custom action reads **"Hide controls"** (`viewer_hide_controls`). It's absent when
      the toggle is off.

    A voice or node-action service the detection misses can always bring the chrome back. In touch mode, Show
    controls leaves accessibility focus with the service. TalkBack users always have the chrome shown.
  - **Rotation and reopening:** hidden survives a rotation unless a state line is present, and each new opening
    starts shown. There's no hint and no first-use note.

## Save (download to a chosen place)

What shipped in F5b is in "Save, Share and Open notices" below. Where this section differs (the progress line's
wording, the snackbar), the notices section wins.

- **Save** opens the system "create document" picker with the original filename and MIME type,
  then streams the download into the chosen document with a progress line in a level-1 notice
  ("Saving diagram.png… 40%").
- Success: "Saved to {app or folder name}" (a snackbar is acceptable, since the person can see
  the result).
- Failure mid-way: a level-2 notice, "Saving stopped. The file may be incomplete. Delete it
  in the place you chose if you don't need it." The app **never** deletes the person's chosen
  document silently (same rule as exports).
- **Integrity:** the hash is only known once the file is written. On a mismatch, a level-2
  notice: "The saved file may be damaged: it doesn't match the file on the server. Delete it in
  the place you chose if you don't need it, then save it again." No inline action; Save stays
  where it was. The document is never deleted or overwritten.
- Gone or forbidden: the same copy as the image states.
- The suggested document title is the server's file name, sanitized (no path separators,
  `..`, NUL or control characters; bounded length with the extension kept).

## Share out (to another app)

- **Share** (viewer, message actions) downloads the file into the app's
  private cache, then opens the system share sheet with a **temporary read grant** through a
  FileProvider URI. Authenticated URLs are never handed to other apps (feature-parity).
- **Lifetime of the copy (technical lead decision, 2026-11-08, issue #1).** Android gives no
  signal that the receiving app has finished reading: choosing a target, dismissing the sheet
  or returning to CCM proves nothing, and a mail or file app may open the URI minutes later.
  So:
  - Nothing is deleted or revoked when the chooser returns or CCM resumes.
  - Copies live in a dedicated **private cache subfolder** and are shared through **read-only**
    FileProvider grants.
  - A copy **expires after 24 hours**. Expired copies are deleted at the next app start or the
    next share, whichever comes first. There is no scheduled background cleanup (battery), so
    if CCM isn't opened again a copy can stay longer, until that next start or share (or until
    Android clears the cache). Texts never promise "deleted after 24 hours".
  - **Cancel before handoff** (the person backs out while the download is still running, or
    before the share sheet opens) deletes the copy immediately.
  - **Sign-out and account removal** delete that account's copies immediately. Trade-off,
    accepted: a receiver still reading a file at that moment loses access, and the person
    shares it again. Privacy on sign-out wins over a slow receiver.
  - The app never promises "deleted when sharing completes", because it can't observe that.
- **Open** on a file card uses the same copy, grant and lifetime rules.
- Each copy sits in its own random subfolder under a sanitized display name (server file names
  are never a path).
- **Integrity:** the hash is checked before handoff. On a mismatch the copy is deleted and never
  handed over, and the failure below shows.
- **Failures** (network, integrity, 403, 404, 410): a level-2 notice. Gone and forbidden use the
  image-state copy ("This file was deleted" / "You can't open this file anymore"); anything else
  is "Couldn't get the file ready. Try again." with **Try again** (an explicit GET). Cancel
  before handoff is silent.
- **No app opens it** (Open with no app for that type): the copy is deleted, no chooser opens,
  and a level-1 line says "No app on this phone opens this file type. Save it instead."
- A small first-use note, shown once for Open and Share together: "Opening or sharing lets the
  app you choose keep its own copy of the file." (It says what the person should understand:
  the receiving app can keep the file, beyond CCM's control.) **F5b (PL/TL):** a small dialog before
  the download starts, its body in DialogScrollBody, with Cancel and Continue. Cancel starts nothing
  (no picker, no request, no copy); "seen" is recorded only on Continue, as one per-install boolean in
  the backup-excluded settings store (sign-out and forgetting a server keep it). It counts as a
  conversation modal: no read proof and no typing while it shows.

## Save, Share and Open notices (PL, F5b, 2026-11-20)

- **Where:** the conversation's notice stack under the status slot, and the viewer's bottom block
  (its own row above the action row) while the viewer is open. A button disabled by a running
  transfer always has that transfer's notice on the same screen; the notice moves with the person.
- **Progress (PL J1, J2):** a determinate ring and two lines with fixed roles, the status and percent
  ("Saving… 40%" or "Getting the file ready… 40%", wrapping at large text) and then the name on one
  middle-elided line, with
  **Cancel** (48dp); with no reliable total, an indeterminate ring and no percent. TalkBack hears one
  stable line, "Saving {name}…" or "Getting {name} ready…" (the name an isolated bidi run, as in "Saved
  {name}"), announced politely, with the progress as
  range information; Cancel is its own node. Cancel and Try again are the ordinary primary text buttons
  in the conversation, overlay text only in the viewer (J4).
- **Long notices (PL J3):** a level-2 notice's text takes at most 30% of the window and scrolls inside
  with the 1dp outline edge; its actions stay visible and the composer keeps its size.
- **Success:** "Saved to {app or folder name}" (or "Saved {name}" when the provider gives no name),
  level 1, replacing the progress line, with no snackbar; it clears on the next transfer or when the
  person leaves the conversation. Share and Open clear at handoff, with no success line.
- **Save failing before any byte** (the document is opened only once bytes arrive, so a picked
  existing file stays unchanged; TL): "Nothing was saved. {reason} If you saved to a new file, it may
  be empty. Delete it if you don't need it." Reasons: "This file was deleted." (410), "You can't open
  this file anymore." (403/404), row 7's wait lines (429), "Saving stopped when you left the app."
  (background), otherwise "The download didn't get through." A Cancel before any byte drops the reason.
- **Save failing mid-way:** "Saving stopped. The file may be incomplete. …" (also when the provider
  runs out of space); after a genuine background, "Saving stopped when you left the app. The file may
  be incomplete. Delete it in the place you chose if you don't need it.", shown on return.
- **Share/Open during a 429 wait (PL J5):** "Couldn't get the file ready." as the lead, then row 7's wait
  sentence, with no inline Try again.
- **Share/Open:** not enough space is "There isn't enough space on this phone to get the file ready.
  Free up some space, then try again." (no inline Try again); a backgrounded or cancelled Share or
  Open ends silently.
- **Levels (PL, F5b):** what the person did, or a plain fact, is level 1 (a muted line): Saved, a Save
  they cancelled ("Nothing was saved. If you saved to a new file, it may be empty. …" before any byte,
  "Saving stopped. The file may be incomplete. …" after), and no app for the type. Failures are level 2
  (the warning notice): the pre-byte reasons, the mid-way stops, the background stop, damaged, no space,
  and Share/Open failures.
- **One at a time:** while one runs, the other Open, Save and Share buttons are disabled, not hidden.
  During the session's 429 wait they're disabled too, with no line on the card (the status slot has
  row 7); the viewer keeps its own row-7 line.
- **Message actions:** **Save** and **Share** after Reply and Copy for any message with a file ("Save
  photo" / "Share photo" for images and GIFs, "Save file" / "Share file" otherwise); no Share for an
  APK-like file.
- For DMs, the share sheet doesn't preselect any target, and the not-end-to-end-encrypted
  disclosure stays where it is. No extra warning is invented.

## Share in (from another app)

- CCM registers for `ACTION_SEND` with text and with single files (images and the allowlisted
  types). `ACTION_SEND_MULTIPLE` is **not** registered, because the API takes one file per
  message.
- **Flow:** the share target opens a **"Send to…"** screen: search plus recent DMs and joined
  rooms, in two sections, using the shared list rows from the lists spec. Choosing a
  conversation opens it with the file attached as a pending card, and shared text placed in
  the field. **Nothing is sent until the person presses Send.**
- **Not signed in:** onboarding first. The shared item is dropped with a notice ("Share again
  once you're signed in"). It is never held across sign-in.
- Destinations where uploads aren't allowed (guest, reading-only, blocked) appear disabled with
  a reason.
- **On a server without uploads (`max_bytes: 0`),** a shared file can't be attached anywhere.
  "Send to…" shows a notice, "This server doesn't accept files. You can still share text.",
  and offers shared text alone when the share contained any. A shared file that's too large or
  of a refused type goes through the normal pre-send checks once it's attached.
- **With unreadable file settings (Invalid policy),** "Send to…" shows "The app couldn't read
  this server's file settings, so files can't be sent right now. You can still share text." It
  offers shared text alone when there is any. The file isn't kept for later.
- Direct-share shortcuts in the system share sheet are out of scope for this slice.

## Tests

- **Unit:**
  - the state machine from pending to uploading, finishing, confirmed, definite failure and
    unknown;
  - Cancel is allowed only before the body completes;
  - policy parsing: `null` (guest), missing (unknown, no pre-checks), `max_bytes: 0`
    (unavailable), Invalid (uploads off with the "couldn't read" line and Check again, the rest of
    the session usable, no automatic refresh);
  - the size and type pre-checks block Send without a POST, unknown types pass, and size text
    never shows equal figures;
  - photo classification: header-first, with type and Picker only escalating; one test per
    image signature, including truncated or garbage headers; the can't-clean line and Send
    anyway for unsupported or unrecognized images; no line or prompt for non-photos;
  - a JSON 413 shows `error.max_bytes`, and a non-JSON 413 is a definite refusal, never
    Unknown;
  - unknown never auto-retries, and Check history leads to the duplicate-risk dialog;
  - the auto-load policy (size, metered, previewable), applied to `preview.size_bytes` when a
    preview exists and to `size_bytes` otherwise;
  - frame sizing from `width`/`height`: aspect ratio, the 280dp, 96–320dp and 120dp bounds, no
    upscaling, and the 240×180dp fallback for null, invalid or missing values;
  - `404 attachment_preview_unavailable` falls back to the original under the rule;
  - the viewer fetches the original only on Load full image, under the auto-load rule, or for
    a GIF; Save and Share use the original;
  - preview URLs resolve against the chosen origin only; the ETag is held only beside a held
    bitmap;
  - memory-cache clearing on account change;
  - Cancel during body writing yields non-delivery, while a cancel or interruption after the
    full body is written yields Unknown;
  - share copies: kept across chooser return and resume, deleted when older than 24 hours at
    start or next share, deleted at once on cancel before handoff and on sign-out or account
    removal;
  - integrity: a mismatch discards display bytes, deletes the share or open copy before
    handoff, and on Save shows the damaged notice without deleting the document;
  - too large versus can't show right now (decided from metadata before a fetch where
    possible); APKs offer Save only; sanitized names for copies and the suggested title,
    including traversal and long names.
- **Compose:**
  - the attach sheet and pending card (Remove, Replace confirmation);
  - progress semantics;
  - each image state;
  - file card actions;
  - viewer open and close suppressing read and typing proof;
  - the share-in "Send to…" flow never sends without Send.
- **Native:** the composer field and Send keep every existing input contract with a pending
  card shown. The card sits outside the scrollers with the composer.
- **Manual:** real providers (Photos, Files, a cloud provider) for pick, save and share-in; a
  metered network for the auto-load policy; one large file over the server limit.

## Acceptance

| ID | Requirement | Verify |
|---|---|---|
| P-150 | Only explicit Send uploads. One file per message. Nothing renders before 201. | C |
| P-151 | Cancel only while the body is still sending, and non-delivery is claimed only when the transport shows the body was still being written. Any cancel or interruption after the full body is written is Unknown. Unknown outcomes use Check history then the duplicate-risk dialog, never automatic retry. Attachments are never queued for Send when back online. | U, C |
| P-152 | Server refusals show their meaning and keep the file attached. A JSON 413 shows the server's limit, and a non-JSON 413 is a definite "too large" refusal, never Unknown. No limit is ever guessed when the policy is missing. | C |
| P-158 | With ChitChat#156's policy: pickers filter to allowed types, and attaching a file over `max_bytes` or of a reported, disallowed type shows the real figures ("This file is 14 MB. This server accepts files up to 10 MB.") and disables Send without any POST. `max_bytes: 0` keeps the paperclip with the reason "This server doesn't accept files." instead of a picker. Guests (`null`) see no paperclip. The policy comes only from the existing bootstrap. An Invalid policy keeps the paperclip with "Attach, not available right now", explains that the app couldn't read the file settings (never that the server refuses files), offers an explicit Check again, and leaves messages and viewing files working. | U, C |
| P-153 | Images follow the loading policy, use memory-only caching cleared on account change, render in a frame sized before loading that never resizes, and show every state in the table. | U, C |
| P-159 | With ChitChat#158: frames take the `width`/`height` aspect ratio within the stated bounds (240×180dp only when dimensions are null or invalid). The transcript loads the WebP preview, with the auto-load rule applied to its size and a fallback to the original when it's null or 404. The viewer fetches the original only on explicit request, under the auto-load rule, or when opened from a GIF. GIF frames are static with a badge. Previews are never cached on disk. | U, C |
| P-168 | Local preparation failures (an unreadable or empty file, or one over the app's memory budget) disable Send with their own copy, state that nothing was uploaded by never using server-refusal wording, show no number for the memory budget, and are never retried. | U, C |
| P-157 | Photos are uploaded without location metadata by default, orientation kept. The file's header decides what's a photo, and the provider's type or the Photo Picker can only escalate. A cleaning failure, an unsupported image format or an unrecognized image requires an explicit Send anyway with its own line. Non-photos are sent unchanged with no prompt. The SHA-256 evidence covers the uploaded bytes. | U, C |
| P-154 | Save uses a chosen document and never silently deletes it. Share-out uses read-only FileProvider grants on copies in a private cache subfolder, never hands out authenticated URLs, never deletes on chooser return, lets copies expire after 24 hours and deletes expired copies at the next start or share (no claim of deletion at exactly 24 hours), and deletes them at once on cancel before handoff and on sign-out or account removal. | U, C, R |
| P-155 | Share-in never sends by itself, drops items across sign-in, and supports one file. | C |
| P-156 | The viewer suppresses read and typing proof and offers zoom alternatives. | C |
| P-224 | The viewer's chrome hides on a single tap anywhere that isn't a control (controls, disabled ones included, keep their taps; double-tap, pan, pinch, swipe-down and long-press never toggle), leaves semantics and focus while hidden, and stays shown with no image, during a transfer and with assistive input. A new state line, a transfer result line or a key brings it back; Back and Esc close; "Show controls" and "Hide controls" are on the image when they apply. Hidden survives rotation unless a line is present; each opening starts shown (F6). | U, C |
| P-223 | Received files: an integrity mismatch is never shown or handed over, and on Save shows the damaged notice without deleting the document. "Too large to show" (level 1, Save and Share still offered) differs from "Couldn't show … right now" (Try again). GIFs on API 26–27 are still images with the badge, no play glyph and the animation line. APKs offer Save only. Open and Share share one copy mechanism and one first-use note. "No app opens this file type" opens no chooser. | U, C |
