# Third-party licences

Account → **Open-source licences** lists every project the app ships, from
`app/src/main/assets/licenses/oss_licenses.json`, with the full licence texts bundled next to it. Each
entry's `covers` rules (`group:artifact`, `*` allowed) must match every artifact on the release runtime
classpath:
- `:app:checkLicenceCoverage`, run in CI's build job, fails on any uncovered artifact, including
  transitive ones;
- `OssLicencesTest` checks that each runtime dependency in the version catalog has its own entry at the
  catalog's version.

When either fails, add or update an entry, with its licence text if a new licence appears. None of the
runtime Apache-2.0 dependencies ships a NOTICE file (checked 2026-11-13).

This page records licence facts that need more than the dependency's metadata.

## UnifiedPush embedded FCM distributor 3.1.0

- **Dependency:** `org.unifiedpush.android:embedded-fcm-distributor:3.1.0`, an unmodified, separate AAR
  (no shading, no copied source). Its only dependencies are kotlin-stdlib and kotlinx-coroutines-core.
- **Conflict:** the 3.1.0 POM declares "The Apache License, Version 2.0". The
  [LICENSE at tag 3.1.0](https://codeberg.org/UnifiedPush/android-embedded_fcm_distributor/src/tag/3.1.0/LICENSE)
  is the GNU LGPL v2.1. Commit `2fe24cc532` (2026-11-04, after the tag) changed the repository's LICENSE
  to Apache 2.0 "to match what is published on Maven".
- **What we do:** comply with the stricter LGPL-2.1 reading (owner decision, 2026-11-13). The app shows
  "LGPL-2.1"; the discrepancy is recorded only here. The app's
  open-source notice credits it under LGPL-2.1, with a link to the source at tag 3.1.0 and its copyright
  line ("Copyright (C) 2022 Simon Gougeon", from the licence appendix). ChitChat's own source is public
  under BSD-2.
- **Later:** when a release tagged after 2026-11-04 carries Apache-2.0, move to it as a normal dependency
  update and update this entry.

## Google Play Install Referrer Library 2.2

- **Dependency:** `com.android.installreferrer:installreferrer:2.2`, used by server prefill P2 to read the
  Play referrer once on first launch (`docs/milestones/server-prefill.md`).
- **Licence:** its published POM declares the "Android Software Development Kit License"
  (https://developer.android.com/studio/terms.html). The AAR contains no licence or notice file. The terms
  page states no licence for its own text, so the app shows the agreement's name with a short notice file
  linking to it rather than a copy.
- **The gap (2026-11-24):** the agreement (version of July 27, 2021) has no explicit grant to redistribute
  library classes inside an app. §3.1 grants use "solely to develop applications for compatible
  implementations of Android"; §3.4 says "you may not copy (except for backup purposes), modify, adapt,
  redistribute, decompile, reverse engineer, disassemble, or create derivative works of the SDK or any part
  of the SDK", except as required by third-party licences; §3.5 hands components under an open-source
  licence to that licence, and this artifact declares none.
- **Owner decision 2026-11-24:** included, following Google's documented use; not legal advice; revisit if
  Google publishes a redistribution grant or the owner decides otherwise. It is the first component not
  under an OSI-approved licence.

## JSR-305 annotations 3.0.2

- **Dependency:** `com.google.code.findbugs:jsr305:3.0.2`, transitive.
- **Conflict:** its POM declares Apache-2.0, while the JSR-305 annotations project has long described the
  code as BSD-3-Clause.
- **What we do:** meet both cheaply (technical lead, 2026-11-13). The app shows "BSD-3-Clause" and
  bundles both texts; the discrepancy is recorded only here. The published artifact carries no
  copyright line.

## Protocol Buffers

`com.google.protobuf:protobuf-java` (via Tink) and AndroidX's repackaged
`datastore-preferences-external-protobuf` are BSD-3-Clause. The entry reproduces the notice with
"Copyright 2008 Google Inc.".

## Public Suffix List (in OkHttp)

- **What ships:** OkHttp 5.4.0's `okhttp-android` AAR bundles Mozilla's Public Suffix List as
  `assets/PublicSuffixDatabase.list`, a compiled form OkHttp generates from `public_suffix_list.dat`. The list is
  under MPL-2.0; we ship the file as is, unmodified, and MPL-2.0 applies to that file only (our code is a Larger
  Work, §3.3). `:app:checkLicenceCoverage` checks Maven artifacts, not files inside them, so this was found by a
  manual audit of the release APK (#451).
- **Version:** decoding the shipped asset (rules, then exceptions) gives exactly the 9,764 rules and 8 exceptions
  of `VERSION 2024-11-26_09-06-27_UTC`, `COMMIT bf32ba1ae6228a185ebf297d636f1c6541149c45`, the source copy in
  OkHttp's repository at tag `parent-5.4.0`; upstream's file at that commit has the same rules.
- **Notice:** the entry "Public Suffix List (in OkHttp)" shows a notice first (the list's Exhibit A header, copied
  verbatim, and where the Source Code Form is, §3.2(a)), then the MPL-2.0 text from mozilla.org, byte-exact.
- **On an OkHttp update:** `OssLicencesTest` fails until the notice names the new version. Decode the new asset,
  match its version and commit again, and update the notice, the entry's version and the source link.
- **Display:** the licence screen doesn't show plain-text rule lines or box borders (MPL's underlines and its
  §6/§7 asterisk boxes); the bundled files stay byte-exact.
