# Build, test and release

Current status: M1/M2a/M2b1 merged; M2b2 implements shared step-up and native personal-data export. [Current evidence](milestones/M2b-step-up-export.md) records actual gates and remaining acceptance; historical authentication evidence is in [M2a](milestones/M2a-session-auth.md). Historical M1 results remain in [PR #4](https://github.com/Thiesi/ChitChat-Mobile/pull/4). Compilation is not live-server or review acceptance. See [milestones](implementation-plan.md).

## Toolchain setup

M3a adds the [native room directory/membership/creation slice](milestones/M3a-room-directory.md). Its opt-in live case additionally GETs the authenticated room list and a visible room's details; provision at least one visible room for the dedicated account. It never joins/leaves/creates rooms, changes presence/reads or posts messages. Fixture/native tests and the remaining M3b/c chat/realtime acceptance are separate gates.

Install Android Studio or Android command-line tools, **JDK17**, Android SDK platform **36** and an API26+ device/emulator. Accept the Android SDK licenses. AGP uses build-tools35.0.0 by default and can install it when licenses allow. Set `JAVA_HOME` and `ANDROID_HOME` to your own installation paths, or use Android Studio's SDK location/local `local.properties`. The wrapper downloads checksum-verified **Gradle8.13**. AGP8.13.2, Kotlin2.3.21 and Compose BOM2026.06.01 are pinned in `gradle/libs.versions.toml`; compile/target SDK36, minimum26. These are a deliberately compatible stable set, not a claim of newest-available versions. Review upgrades together and rerun all gates. Keep `local.properties`, SDK paths and signing keys out of Git.

**Gradle heap (2026-12-14):** `gradle.properties` gives the Gradle daemon `-Xmx5g`, raised from 3 GB. R8 runs inside the daemon, so its heap is R8's limit. With the moderation, report and administration code, a reused 3 GB daemon failed in `minifyReleaseWithR8` with `OutOfMemoryError` (sima01 job 84). A full uncached build on a fresh 4 GB daemon (job 90, `--rerun-tasks`, sampled with `jcmd GC.heap_info`) peaked at about 3,861 MB used: above 3 GB for about 2.5 minutes, and at 94% of 4 GB. 5 GB leaves about a gigabyte above that peak, and keeps a 16 GB CI runner clear for the emulator and the Kotlin daemon (the daemon's RSS was about 6.8 GB at 4 GB). If minify nears the limit again, raise it here; never work around it by turning shrinking off.

For the agent validation environment, the JDK, SDK, Gradle cache and emulator were downloaded under ignored `.tooling/` and configured only per shell. They are not checked in and do not exist in a fresh clone. No Firebase project or `google-services.json` is needed. Windows restricted-profile execution can prevent adb finding its user directory; local connected tests used the approved unsandboxed runner, not weakened application security.

## Local checks

The separate manual [Linux native input observation](milestones/linux-native-input-observation.md) runs one fixed100-cycle method with the existing opt-in public input-session trace. Its dedicated workflow/artifact/concurrency group cannot replace ordinary unfiltered/untraced Android CI. Follow the recorded one-dispatch issue69 plan, preserve success or failure without retries, and never treat timing-affected observations as deadline or production-fix proof.

Native app fixtures use the debug manifest's `Theme.ChitChat` and `adjustResize` before window attachment,
matching MainActivity's native window configuration. The ui-test-manifest library explicitly assigns its
own platform theme to ComponentActivity, so the application theme alone does not supply that parity.
Keep the [recreation/keyboard geometry regression](milestones/recreated-composer-insets-observation.md),
original positive focus/IME predicates and5000ms deadlines; do not repair focus, replay input or force insets.

For keyboard/device journeys, `testing/NativeTap.kt` supplies one system-injected finger down/up at the clipped target's actual screen position. Use consistent `performNativeTap` routing for native input/modal controls; Compose `performClick` is direct View-level MotionEvent dispatch, not OS routing. The existing `tapNativeInput` still requires focus/display and, with `expectSoftKeyboard=true`, positive IME within the original5seconds. Seven native helper cases and a100-cycle legacy-production-editor/dialog fixture cover this test-only boundary. No tap retry, forced focus/show, extra readiness wait or window workaround is allowed; injection errors remain failures. Default-display instrumentation only. See [scope and actual gates](milestones/system-native-taps.md); isolated passes do not replace full native, device/provider or live acceptance.

Use the same Android user home for **all** app/test APK build invocations. In the agent environment this is ignored `.tooling/android-user-home` (`ANDROID_USER_HOME`, with `ANDROID_AVD_HOME` under its `avd/`); fresh shells must set it again along with JDK/SDK/Gradle paths. Mixing a test APK built with the default user home and an app APK built with the repository-local home can produce different debug certificates. Verify/rebuild both together; never weaken Android's instrumentation signature check or copy/delete signing keys to bypass it. Test-runner launch rejection is not a UI-test result.

CI already disables system animations. For comparable deterministic UI tests, use a **dedicated** emulator/device and disable window, transition and animator scales in Developer options, as [Android's Espresso setup guidance](https://developer.android.com/training/testing/espresso/setup) recommends. With an explicitly selected test serial, the equivalent commands are `adb -s SERIAL shell settings put global window_animation_scale 0`, `transition_animation_scale 0`, and `animator_duration_scale 0` (repeat the full command for each key). Record/restore previous values before separate animated/manual acceptance; do not change another user's device. This is test setup, not an application behavior change. Issue31 remains open for an intermittent animation-enabled suite-only IME failure; report such results separately, preserve failures and keep original tap/focus/IME assertions and timeouts.

From the repository root with JDK/SDK configured:

```powershell
.\gradlew.bat --version
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug :app:assembleRelease
.\gradlew.bat :app:connectedDebugAndroidTest
```

On Linux/macOS use `./gradlew` instead. Connected tests require an online supported device (`adb devices`); skipped tests never count as passed. Debug APK: `app/build/outputs/apk/debug/app-debug.apk`, package `de.networkxxiii.chitchat.debug` (public application ID `de.networkxxiii.chitchat`, owner decision on issue #1; the Kotlin package stays `io.github.thiesi.chitchat`); install with `adb install -r` and launch normally. M2a contacts the chosen server only after its address is saved, using verified HTTPS. Unit/lint reports are under `app/build/reports/`; connected reports under `app/build/reports/androidTests/connected/debug/`. Release is shrunk but unsigned, not a distributable artifact until separately signed. Signing and distribution (Play App Signing) remain separate release work. **Release bundle (2026-11-24):** CI's build job also runs `:app:bundleRelease`, so a broken release bundle fails a PR. Only pushes to `main` upload the `chitchat-unsigned-release-aab` artifact (30 days): `app-release.aab` (versionCode 4, versionName 1.0.0: the owner chose 1.0.0 on 2026-11-29. versionCode 4 (2026-12-15) is the internal-testing build with guests, room management, moderation, administration and sharing in; versionCode 3 carried the terms slice and, like everything until the app is finished, stayed in internal testing (owner, 2026-12-09); versionCode 2 and 1 were earlier internal builds, and no code is reused; debug builds say 1.0.0-dev) and R8's `mapping.txt` (about 70 MB, so PR runs upload nothing). The owner downloads it from the `main` run of the release commit and signs the bundle locally with the Play upload key, which never enters the repository, CI or any agent context, and uploads it with `mapping.txt` so Play can deobfuscate crash reports.

Ordinary connected journeys do not require a software keyboard on a hardware-keyboard device. To verify the explicit IME-open send precondition on a configured test emulator, enable its software keyboard (`adb shell settings put secure show_ime_with_hard_keyboard 1`) and add `'-Pandroid.testInstrumentationRunnerArguments.expectSoftKeyboard=true'` to the connected-test command (quote the property in PowerShell). CI declares that environment and checks a real positive IME inset before sending; typing into a field alone is not proof that the keyboard appeared. No click/POST retry or enlarged five-second predicate timeout is used. Restore test-device preferences afterward where applicable. Landscape/font-specific runs also accept `expectedOrientation=2` and `expectedFontScale=1.5` runner arguments, asserted per scoped conversation test; a requested rotation alone is not proof.

For dedicated-emulator landscape coverage, first record `adb -s SERIAL shell wm fixed-to-user-rotation`, `wm user-rotation`, and the current `settings get system font_scale`. Some test-host windows request NOSENSOR; a user rotation lock alone then leaves the display in portrait, including after background/resume. Temporarily use `adb -s SERIAL shell wm fixed-to-user-rotation enabled`, `adb -s SERIAL shell wm user-rotation lock 1`, and `adb -s SERIAL shell settings put system font_scale 1.5`. Before starting instrumentation, independently verify `adb -s SERIAL shell cmd activity get-config` reports `land` and retain the per-case `expectedOrientation=2`/`expectedFontScale=1.5` assertions. A requested lock is not evidence of actual configuration. Restore the recorded fixed-rotation policy, user-rotation policy and font scale afterward; never change another user's device or weaken configuration assertions. M4c4c2 preserves its initial orientation-precondition failures separately from corrected device coverage.

Presentation tests set `FontScaleTestActivity`'s content only through `showContent` (#401), never `setContent`. The content is held in a ViewModel on that activity, so it survives a configuration relaunch and is cleared when the activity finishes. The reason: a display change left over from a landscape test can relaunch the next test's activity just after its content was set, and the replacement instance then has no Compose root ("No compose hierarchies found"). This was measured on sima01 at diag 035917d: a display event preceded every relaunch (5/5) and no relaunch occurred without one (0/285). Each re-show writes one line (test, both instance ids, time since shown) to `ccm-fontscale-reshow`, collected as `device/fontscale-reshow` with a job-summary count. An ordinary run has none: a test that relaunches its own activity on teardown (FormDialogGeometryTest's landscape reset) calls `clearContent()` first, so that relaunch isn't recorded. Any line is a sighting, and a moved capture in that test is attributed to the re-show before it's accepted. `WarningGlyphFirstFrameTest` keeps its compose rule's own `setContent`: it measures a first frame, which a re-show would replace.

## Opt-in live authentication test

Ordinary `testDebugUnitTest` and CI entirely exclude `LiveSessionTest`. There is no hidden external-server test or automatic credential-file read during normal builds. To exercise the existing real password/session contracts explicitly:

1. Provision a dedicated **password-only, non-admin, non-production** test account. This test must not consume a person's MFA recovery codes. Never put production credentials in this repository or chat.
2. Create user-owned `.env.integration` at the repository root with `CHITCHAT_TEST_SERVER` (the test HTTPS origin), `CHITCHAT_TEST_USERNAME`, and `CHITCHAT_TEST_PASSWORD`, one `KEY=value` per line. Matching surrounding single/double quotes are supported; there is no shell expansion/evaluation. All three values must be nonempty. Keep values/whitespace inside a password as intended. Verify `git check-ignore .env.integration`; never stage it.
3. Run `.\gradlew.bat :app:liveSessionTest --console=plain --max-workers=2` (or `./gradlew`). Do not enable HTTP body logging, Gradle debug logging, or print the configuration. The test loads values directly; secrets are not Gradle task inputs or command-line arguments. The task is deliberately non-cacheable and reruns every invocation.
4. Inspect `app/build/reports/tests/liveSessionTest/`. The test signs in, refreshes, recreates the repository, GETs directory/detail plus fresh conversation context/history/mutation metadata/private pings for the first visible room, signs out and attempts reuse of the now-logged-out cookie. Provide at least one visible room whose history that account can access. It sends no message and changes no room read cursor, membership, presence, account or password; the server will record its normal authentication audit entries. Cleanup attempts server logout even after failure. Live send/read acceptance requires separate approval and a dedicated room; merely adding credentials does not authorize those mutations.

This is an actual JVM HTTP/server integration check using transient in-memory credential storage, not an Android Keystore/process-death/UI acceptance claim. Android encryption and forms have separate instrumented tests. Live results must be recorded separately from fixture counts. The supplied test URL and credentials are not baked into the application or public CI.

## Automated coverage and CI

`.github/workflows/android.yml` defines credential-free JDK17 build/unit/lint/release checks and an API36 Google APIs emulator journey job. Gradle setup validates wrapper JARs. Reports and the development APK are uploaded as artifacts. Workflows have read-only repository access and pinned action revisions; review upstream releases/security changes deliberately before updating pins and rerun gates. Public CI never authenticates to a real ChitChat account or embeds Firebase/service/signing secrets. Test-only fakes belong to test source sets. Separate [Claude review setup](claude-review-setup.md) needs a maintainer-supplied Actions secret and is not required to compile the app.

**System image cache ([#245](https://github.com/Thiesi/ChitChat-Mobile/issues/245) mitigation, 2026-11-14):** the API35 journey and the API36 observation restore their system image with `actions/cache/restore` before the emulator runner. The key names the runner OS and arch, the API level, `google_apis`, the pinned image revision (API35 rev9, API36 rev7) and emulator build16740729. With the pinned image installed, the runner's `sdkmanager --install` for it downloads nothing while that revision is the channel's latest. `pinned_image_cache.py` allows a save only when the installed image at the runner's fixed SDK path is verifiably the pinned revision, so a hit can never differ from the pin, and a miss installs exactly as before.

**Cache scope:** caches saved by a pull_request run are scoped to that PR's merge ref. Other PRs restore only caches saved on main, and each image (about 1.7–1.9 GB) counts against the repository's 10 GB cache quota. So saves happen only on pushes to main, and PRs only restore:
- **API35:** the journey's post-merge main run saves after its tests, also when they fail.
- **API36:** `api36-observation` runs only on PRs, so a separate main-push-only job, `api36-image-cache`, does it. On a miss it installs the image with sdkmanager as the runner does, runs the same pinned-revision check and saves. It runs no emulator and no tests, is never a PR or required check, and its result (`continue-on-error`) affects no gate. It covers image-install failures only. The runner (a421e43, unchanged in v2.38.0) always installs the latest emulator with sdkmanager and downloads the pinned emulator build with curl, so emulator download failures stay possible. The suite, API levels, image revisions, retries (none) and timeouts are unchanged.

**R8 smoke check (2026-11-24):** the visible, non-gating `r8-smoke` job builds the minified release APK, zip-aligns and
signs it with a throwaway key made in the job (never the Play upload key, which never enters CI), and installs it on the
pinned API35 emulator (the journey's image and emulator build, after the journey's own health precheck,
`native_environment.py`) with airplane mode on and Wi-Fi and mobile data off. `.github/scripts/r8_smoke.py` then launches it
to Welcome, taps Get started into "Where do you chat?", types an http address and taps Continue, which must show the
HTTPS line (`ServerAddress.parse` under R8; nothing can be requested). It fails on a missing screen, a dead process or an
allowlisted fatal signature (a crash, an R8 or serialization error) in the app's own log or a crash naming the app. Only
those truncated lines and booleans are kept, in the `r8-smoke-report` artifact, under a one-line summary (pass or fail,
the step reached and the reason); never raw logcat or field content. One
attempt, no retries. Whether it becomes gating is decided once it has run clean.

**R8 push check (2026-12-11, #438 a):** the same job then checks push in a shrunk build, since neither Tink nor the
UnifiedPush libraries ship shrinker rules. The build type `r8smoke` exists only with `-Pccm.r8Smoke`. It's release with the
debug key plus one activity (`app/src/r8smoke`), and it's never shipped. `.github/scripts/r8_push_smoke.py` compares its R8
mapping with release's (it may keep no push class that release drops; a class that R8 merged into another one was kept), installs it and starts the activity once, still
offline. The app's own vault and key manager must decrypt the public RFC 8291 example. The embedded Google distributor must
reach Google's services, read their offline refusal and report `INTERNAL_ERROR`. Every later failure has that same reason,
so the library's own log lines prove the call; they're tied to embedded-fcm-distributor 3.1.0. The check uses its own vault
file, Keystore alias and instance, and no server. `push.json` in the `r8-smoke-report` artifact keeps booleans, fixed words
and truncated fatal lines only. It does not prove that a real push arrives; that stays a check on a phone.

**Native job time limits (2026-11-20):** the API35 `journey` and the API36 `api36-observation` jobs have a 45-minute
limit (it was 30). Over the 40 PR runs before the change, completed runs took 19.6–29.3 minutes (journey, median 23.8)
and 21.0–29.6 (API36, median 25.1). Two were cancelled at 30 minutes, one of them (#315, run 44679216707) after the log
showed "538/538 completed (0 failed)", during teardown. A limit that cancels a finished suite is no gate. Only the
limits changed: the suite, filtering (none), retries (none), the wrappers, predicates, deadlines and the classification
are unchanged. The wrappers' own short `adb` timeouts are per command, not suite limits.

**Raised to 60 minutes (#352, 2026-11-24):** with the suite at 691 cases, the five PR runs before the change took 36.3–44.3
minutes for the journey's emulator step and 35.1–44.4 for API36's. Run 45328723298's API36 job was cancelled at 45
minutes, 14 seconds after the log showed "691/691 completed (2 failed)" and before the results XML existed, so its
observation was "incomplete, 0 tests" and its failures could only be recorded from the log. Raising the limit was chosen
over letting the classifier read results after a cancel: Gradle writes the results only when the suite task ends, so
there is nothing to read when the job is cancelled at that point, and a step-level limit below the job's would cut the
suite itself. Only the two limits changed, as in 2026-11-20.

**Raised to 90 minutes (2026-12-11):** the suite has 845 cases, and the features in preparation bring it to about 900. Whole
jobs now take 45.6–49.3 minutes for the journey and 45.6–55.8 for API36 (five PR runs of 2026-12-11; the longest was the 898-case
preview, #492). Run 48795428464's API36 job (#497) was cancelled at 60 minutes with no results, while three other PRs' runs were
going. Only the two limits changed, as before.

**An unreadable status is named, not counted (#362, 2026-11-25):** run 45426410650's report posted "incomplete, 0 tests"
although its status artifact was complete; the privileged reporter's fetch had failed and its fallback said nothing about
why. `report_api36_observation.py` now reads the status artifact once more after a failure (never the tests), logs only
the exception's class, and words the fallback comment "status unreadable" with that class instead of a zero count.

| Run | `journey` job (API35) | `api36-observation` job |
| --- | --- | --- |
| 45299066691 | 44.6 min | 36.0 min |
| 45307781872 | 39.2 min | 37.4 min |
| 45315793228 | 37.0 min | 37.7 min |
| 45322426256 | 44.9 min | 38.1 min |
| 45328723298 | 42.2 min | 45.1 min (cancelled at the limit) |

CI's `python3 -B .github/scripts/native_journeys.py` runs the original connected-test command once, preserving its exit status. On failure only, it attempts a15s `ImeTracker`/`TestRunner` capture and writes at most2000 allowlisted scalar/lifecycle records into the existing native-report artifact. It never writes raw logcat or falls back to arbitrary exception/body/window dumps; capture failure does not turn the gate green. Run its credential/device-free checks with `python3 -B -m unittest discover -s .github/scripts -p 'test_*.py'` (`python` on this Windows host). See [scope, recorded failures and verification](milestones/native-ime-diagnostics.md). This is fixture CI diagnostics, not permission to collect private live-conversation logs.

Start an owned local emulator from the stable repository root, not a transient worktree: Windows can keep its launch working directory open after Git unregisters a completed worktree. Preserve reports/APK hashes before normal worktree removal; stop only the verified owned emulator when needed for that owned-directory cleanup. Never reset a shared adb server or alter ACL/OneDrive attributes to force removal.

Cold-boot completion is not window readiness. Before a dedicated-emulator UI gate, inspect its actual focused window and awake/lock state locally (the scalar `mCurrentFocus`/`mFocusedApp`/power fields, not an exported raw private window dump). An unrelated preinstalled-app or System UI ANR can own focus even when `sys.boot_completed=1`. Preserve the first failure and its safe screenshot/metadata, stop an invalid run and correct that specific device fault before a fresh full gate. Record both attempts; never turn an aborted/failed run into a pass, automatically retry tests, force application/IME focus, enlarge assertions or disable critical system packages to hide it. M5a1 records an observed Digital Wellbeing/System UI cold-boot failure and clean owned-emulator recovery without a data wipe.

Lint warnings are fatal except `AndroidGradlePluginVersion`, `GradleDependency` and `NewerVersionAvailable`: these are newer-version suggestions, not code/security findings. They are excluded explicitly in `app/lint.xml` so unrelated online version changes cannot break a pinned build. This is not a general lint baseline or security-warning suppression.

The intentional M1 `targetSdk=36` declaration also has a narrowly scoped `OldTargetApi` exception in `app/lint.xml`: runners with newer SDKs otherwise disagree with the tested local SDK36 installation. API36 meets the [current 2026 Play submission floor](https://developer.android.com/google/play/requirements/target-sdk); [AGP8.13 supports at most36.1](https://developer.android.com/build/releases/agp-8-13-0-release-notes). This is not a production release waiver. Review the complete SDK/AGP/Kotlin set, current target requirements and Android17 local-network/privacy permissions before network/release acceptance. No other code/security lint rule is disabled.

| Area | Meaningful cases |
|---|---|
| Session/auth | Cookie and CSRF rotations, 202 pending MFA, invalidated version, restored process, source-IP MFA failure, anonymous/guest expiry, 401 vs 403, logout clearing and late-response isolation |
| Network/DTO | Actual payload union/envelopes, unknown optional fields/events, missing security fields, invalid JSON, 429/503, relative-route/redirect origin boundaries, no secret logging |
| Chat/cache | Room vs DM ID namespaces, oldest-to-newest pages, stable prepend anchors, send+SSE convergence, edit replay not new unread, deletion metadata, retained/unauthorized cache purging |
| Realtime | Normal 25-second EOF, heartbeat frames, retry hints, duplicate/out-of-order/expired events, reconnect/background cancellation, both forced-logout shapes, stale snapshot races |
| Offline writes | Draft retention, delivery-unknown send/upload, no unsafe automatic retry, user-authorized resend and unchanged text not mistaken for receipt |
| Policy/authorization | Private/unlisted/age/invitation rules, owner invariants, generic DM blocking, ignore vs block, mute/guest limits, scoped moderation evidence and reason/step-up |
| Notifications | Endpoint/key rotation/register failure, stale connector/job generations, offline logout/key destruction, duplicate/unknown/wrong-instance payloads, immutable tap routing, denied permissions/channels, installed distributors without GMS and optional embedded fallback compatibility |
| Compose journeys | Server -> sign-in -> room/DM, IME/multiline input, loading/empty/offline/errors, list/detail/back/rotation, attachment selection/share, search target, permission loss, accessible contextual actions |

Run focused tests per change and all required milestone checks before merge. Capture exact command/result/count and environment. Mock contract tests are not a real server integration; compilation is not a UX review. Do not add trivial tests merely mirroring layout constants.

## Development merge gates

On 2026-11-06 the maintainer approved [one limited development exception for PR76](https://github.com/Thiesi/ChitChat-Mobile/pull/76#issuecomment-6693834141), exact head d25d3763409b165bff7aa491bf0c3b88c059d9a2, merged as648f206. Its current run42269643726 remains FAILED185/186 in the existing RoomIgnore keyboard assertion; JVM878/lint/build and both reviews passed. The previous head passed186/186 with unchanged production/native-test sources and byte-identical local APKs. Independent post-merge main run42282284336 passed878 JVM/186 native/lint0; it does not resolve the earlier failure. Preserve all outcomes and artifacts. This was no retry, root-cause finding, PR71/future-head exception or live/device/release waiver; the ordinary current-head policy below remains in force.

On 2026-11-04 the maintainer approved the [development-only platform proposal](https://github.com/Thiesi/ChitChat-Mobile/pull/66#issuecomment-6637030821) and merged PR66. It originally required the full Linux/API36 native gate. The maintainer's [2026-11-08 decision](https://github.com/Thiesi/ChitChat-Mobile/issues/69#issuecomment-6720079251) moves that merge gate to **pinned API35 Google x86_64 revision9**, with emulator37.2.13.0/build16740729, and adds a visible **API36 Google revision7 full observation on every PR**. Compile/target SDK remain36.

Non-release slices require the complete current-head API35 **unfiltered/untraced** suite, JVM tests, app lint, debug/release builds, conflict-free scope, and written exact-head Claude review plus requested re-review with impact-based dispositions. Both native jobs invoke the same unchanged native_presentation/native_journeys path once, with every test, helper, input predicate and5000ms deadline preserved. Their suite-level precondition checks verify the selected image revision, actual device API, emulator, stock IME and disabled animations; wrong or unknown values stop before instrumentation. A new head requires current-head evidence.

API36's original process/test result remains visible and failed when it fails. Reports and a bounded scalar status artifact are retained for seven days; a separate default-branch workflow posts failures on their PR without executing PR code with a write token. Known strict IME failures are non-gating observations only when the original complete, unskipped suite/environment evidence matches: one native tap gained field focus, IME remained0, and the existing NativeInput helper timed out at5000ms. This classification does not prove a platform cause or absence of an app defect. Mixed/other failures, missing/truncated/contradictory reports or incomplete observations fail api36-product-defects and block delivery. Any demonstrated API36 product defect still blocks even if it matches the signature.

Additional or suppressed error causes in the same failed case are not classified as only the known IME signature; they block along with mixed failures across cases.
Pinned DDMLib emits failure stack text without an exception-type attribute. The classifier requires an explicit AssertionError root in that text and rejects contradictory type attributes; it never infers the class merely from an inner timeout.

The [owner's 2026-11-19 decision](https://github.com/Thiesi/ChitChat-Mobile/issues/1#issuecomment-7003053525) widens the API36 known signature narrowly.
- **What now counts:** a Tap-fixture failure with `IME=0, focusedBefore=true, focused=true` (focus already held before the native tap, as after a resume; first seen on PR #300, tracked in #302).
- **Only when** every structural condition above holds (the Tap fixture root, exactly one `Caused by` with the 5000 ms ComposeTimeoutException, `NativeInput.kt:20` and `:29`, no Suppressed).
- **And** exactly one complete bounded IME server dump in the same failure shows:
  - the input method with `mInputShown=true` and `mShowInputRequested=true`;
  - its window with `mHasSurface=false` and `isVisible=false`.
- **Anything else stays `other_failure` and blocks:** a missing, repeated or truncated (`limitReached=true`) dump, a malformed or repeated flag, other values, or both tap variants at once.
- **API36 observation only.** API35 gating, the ReplyComposer and #177 rules, and every product, privacy, security or protocol defect are unchanged, and a matching signature is no root-cause proof.

The [maintainer's temporary API35 rule](https://github.com/Thiesi/ChitChat-Mobile/issues/1#issuecomment-6727888625),
directly confirmed by the owner in the engineering thread on2026-11-09, applies to every PR.
Its only pinned-API35 failure may be the recorded ReplyComposerJourneyTest
DM-after-room-recreation signature (chooseReply, focused/displayed input, Compose IME 0
and native IME visible or shown). Record each original test, run ID and signature on
the PR, without retry or rewriting the failure status. Every other API35 case,
api36-product-defects, JVM/lint/debug/release build gate and BOTH written current-head
reviews must pass; the scope must be conflict-free. No other failure or API36/product
defect is covered. The rule ends when fixed or immediately if user impact is shown.
Release/device/accessibility gates remain required. **This rule ended on 2026-12-11** with the
[rotation correction](milestones/recreated-composer-insets-observation.md#cause-and-fix-2026-12-11): that failure now
blocks like any other. Earlier failures stay recorded as failed.

The earlier [Completion cleanup allowance](https://github.com/Thiesi/ChitChat-Mobile/issues/1#issuecomment-6729587072)
and its owner-confirmed [API36/product-guard extension](https://github.com/Thiesi/ChitChat-Mobile/issues/1#issuecomment-6737201774)
ended when the [cleanup correction](milestones/completion-ime-cleanup.md) merged (PR165).
They covered only the original @After line167 expected-false/actual-true assertion
without another cause; original failures and development exceptions remain recorded.
The corrected contract is hidden at cleanup completion: Compose IME 0 and both native
observations hidden inside the same 5000ms wait, with no extra hide, tap or focus action.
A later re-show from the test's own earlier tap is outside this completion-time contract.

The owner-confirmed [#177 rule](https://github.com/Thiesi/ChitChat-Mobile/issues/1#issuecomment-6832503284)
(2026-11-12) lets a PR merge when its only failures (until 2026-12-11, beyond the covered API35
ReplyComposer signature) are the exact #177 Completion cleanup timeout, on API35 or API36:
`CompletionJourneyTest` `@After` cleanup, `ComposeTimeoutException` 5000ms via
`CompletionImeCleanup.awaitCompletionImeHidden`, with the existing failure-only sample pattern
(Compose IME above 0, native observations unobserved) and no other cause. Record each occurrence
with its run ID and scalars on the PR and on #177; no retries. JVM tests, lint, debug/release
builds, conflict-free scope and BOTH written current-head reviews must pass, and
api36-product-defects may fail only because of this exact signature. The rule ends when #177
is fixed or immediately if user impact is shown; release, device and accessibility gates are
unchanged. PR205 was its first application.
PR131's classifier is delivered; no manual-classifier deferral remains. The bounded
pre-theme/current and real-MainActivity observations are recorded on issue69; the latter
covers only its measured synthetic API35 path. The ReplyComposer investigation is closed
(see the rotation correction above).

The reporter can be manually dispatched with a completed Android PR run ID to report existing artifacts idempotently; it never invokes tests or changes a result. The privileged job checks out only the default branch, validates the originating workflow/PR/head and bounds/checksums the single JSON artifact. Raw assertions, messages, logcat and credentials are not copied into PR comments.

The standalone comparison in [69/6720029615](https://github.com/Thiesi/ChitChat-Mobile/issues/69#issuecomment-6720029615) was a49/50, b50/50 and c48/50, with different bundled IME versions in API35/36. It reproduces the symptom without CCM account/chat state but establishes no framework root cause or keyboard fix. All prior API36 failures and per-head exceptions remain recorded. Revisit the gate choice when an API36 image newer than revision7 ships or a physical-API36 result exists; the conditional Firebase Test Lab path remains separately authorized infrastructure.

Windows failures in #55/#56/#65 and PR59/64 remain failed and preserved for investigation. An unexplained Windows-emulator-only discrepancy no longer by itself blocks development merges; a Windows full run is not a mandatory development merge gate. A demonstrated product, privacy, security or protocol defect still blocks on any platform. Keep every ordinary native test and strict input predicate enabled; never retry until green, force focus/IME, extend deadlines or weaken assertions.

This changes development merge policy only. Physical-device/API26/API36/current-Android, live integration, accessibility and release/signing/distribution acceptance remain mandatory where applicable, including API36/current-Android device/emulator acceptance before M8 release. Earlier gate statements in historical milestone evidence describe their then-current policy; the dated decisions supersede their platform-gate rules without rewriting results or transferring old exceptions.

## Manual/device acceptance

Use two accounts and representative staff/guest roles on a compatible non-production server. Exercise real room/DM/history/reconnect/block/edit/files/search/report/account/admin flows, password and configured MFA/provider paths, privacy disclosures and forced invalidation. Device review covers portrait/landscape, compact/expanded windows, font scaling, TalkBack, contrast, keyboard/focus, slow/intermittent network and app process death. Push acceptance needs two distributors and the optional embedded fallback as defined in [setup](firebase-setup.md#end-to-end-manual-test-once-implemented).

## Release gate

Before calling a build production-ready: all applicable parity rows completed or genuine blockers explicitly disclosed, full required CI green, release/shrinker build and install passed, real core-chat acceptance recorded, backend-dependent gaps and notification limitations clear. Produce signed APK and optionally AAB with maintainer-controlled keys after public identity/distribution is confirmed; never invent an approved production signing identity. Document actual SDK requirements, backend compatibility, application ID and privacy/data safety disclosures. Public alpha cannot claim complete native MFA or push while their relevant acceptance is outstanding.

When publication is authorized, verify the remote commit/tag/release, asset hash/signature and a freshly downloaded installation artifact. A local build or merged PR is not published-release verification. No release or Play deployment has been performed in discovery.

The [API35 development-gate decision](https://github.com/Thiesi/ChitChat-Mobile/issues/69#issuecomment-6720079251) preserves these release requirements, including API36/current-Android acceptance.
