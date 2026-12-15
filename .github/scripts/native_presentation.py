"""Invoke the unchanged native gate once, then collect owned fixture PNGs."""

from pathlib import Path
from itertools import islice
import json
import os
import re
import shutil
import subprocess
import sys


ROOT = Path(__file__).resolve().parents[2]
NATIVE = [sys.executable, "-B", str(Path(__file__).with_name("native_journeys.py"))]
DESTINATION = ROOT / "app/build/reports/androidTests/completion-presentation"
THEME_DESTINATION = ROOT / "app/build/reports/androidTests/theme-foundation"
SOURCE = ROOT / "app/build/outputs/connected_android_test_additional_output"
PUSH_DESTINATION = ROOT / "app/build/reports/androidTests/push-presentation"
PUSH_NAME = re.compile(r"push-(light|dark)-(off|waiting|on|refused|needs-setup|explain|google|google-instead)\.png"
    r"|push-card-sending-(light|dark)-(default|font200)\.png")
STATUS_DESTINATION = ROOT / "app/build/reports/androidTests/status-presentation"
STATUS_NAME = re.compile(r"status-(light|dark)-(?:(?:default|font200)-"
    r"(?:storage|offline|tls|incompatible|stopped|refresh|rate|rate-unknown|offline-edge|waiting-room|waiting-dm|"
    r"refusal-refresh|refusal-refresh-short|refusal-storage|refusal-dialog-short|"
    r"refusal-not-ready-plain|refusal-export-not-ready|refusal-not-ready-dialog)|default-details)\.png")
NAV_DESTINATION = ROOT / "app/build/reports/androidTests/nav-presentation"
ONBOARDING_DESTINATION = ROOT / "app/build/reports/androidTests/onboarding-presentation"
CLEANUP_DESTINATION = ROOT / "app/build/reports/androidTests/device/completion-cleanup"
CLEANUP_NAME = re.compile(r"[A-Za-z][A-Za-z0-9_]{0,63}[.][A-Za-z][A-Za-z0-9_]{0,127}[.]txt")
CLEANUP_LINE = re.compile(r"test=([A-Za-z][A-Za-z0-9_]{0,63}[.][A-Za-z][A-Za-z0-9_]{0,127}) "
    r"sample=last_wait_predicate compose=(?:unobserved|-?(?:0|[1-9][0-9]{0,9})) "
    r"native1=(?:unobserved|unknown|hidden|visible) native2=(?:unobserved|unknown|hidden|visible)\n")
CLEANUP_MAX_FILES = 64
FORM_DIALOG_DESTINATION = ROOT / "app/build/reports/androidTests/form-dialog-presentation"
FORM_DIALOG_LINE = re.compile(r"case=[a-z0-9-]{1,64}(?: [A-Za-z0-9=.,;:()/ -]{1,1200})?")
# Raised from 32 lines and 16 KiB (TL, 2026-11-26): several tests share the file, and the total had passed 32 lines, so
# the whole file was dropped silently on every run since about #336. A rejection now says which limit failed, in the log
# and the job summary.
FORM_DIALOG_MAX_LINES = 128
FORM_DIALOG_MAX_BYTES = 32768
# #331a: the text-field accessibility node probe (text-field-names.md), one JSON file per API level, fixture strings only.
A11Y_NODES_DESTINATION = ROOT / "app/build/reports/androidTests/a11y-nodes"
A11Y_NODES_NAME = re.compile(r"text-field-nodes-api[0-9]{2}[.]json")
A11Y_NODES_MAX_BYTES = 262144
A11Y_NODES_MAX_ENTRIES = 64
A11Y_NODES_KEYS = {"case", "kind", "state", "className", "text", "hintText", "contentDescription", "labeledBy",
    "showingHintText", "password", "preceding", "stateDescription", "tooltipText", "error", "descendants", "atfSpeakable"}
# #331b: ATF's SpeakableTextPresentCheck verdict for the field.
A11Y_NODES_ATF = {"pass", "error", "warning", "info", "notrun"}
# #331b step 0: each field's descendant subtree, bounded.
A11Y_NODES_CHILD_KEYS = {"depth", "className", "text", "contentDescription", "important", "visible", "focusable",
    "screenReaderFocusable"}
A11Y_NODES_MAX_CHILDREN = 32
# Fixture strings and the app's own string resources only (typographic quotes, ellipsis, bullet masks); never user text.
A11Y_NODES_TEXT = re.compile(r"[A-Za-z0-9 .,:;!?'()/@*\u2018\u2019\u201c\u201d\u2026\u2022-]{0,160}")
CLEANUP_MAX_BYTES = 256
# #401: FontScaleTestActivity's re-show record (build-test-release.md): one line per re-show of a test's content on a
# relaunched instance, at most 8 per test file. An ordinary run writes none; any line is a sighting the PL's capture
# check and the per-line classification list for that run.
RESHOW_DESTINATION = ROOT / "app/build/reports/androidTests/device/fontscale-reshow"
RESHOW_NAME = re.compile(r"[A-Za-z][A-Za-z0-9_]{0,63}[.][A-Za-z][A-Za-z0-9_]{0,127}[.]txt")
RESHOW_LINE = re.compile(r"test=([A-Za-z][A-Za-z0-9_]{0,63}[.][A-Za-z][A-Za-z0-9_]{0,127}) "
    r"from=FontScaleTestActivity@[0-9a-f]{1,8} to=FontScaleTestActivity@[0-9a-f]{1,8} sinceShownMs=(?:0|[1-9][0-9]{0,7})")
RESHOW_MAX_FILES = 64
RESHOW_MAX_LINES = 8
RESHOW_MAX_BYTES = 2048
FIND_PEOPLE_DESTINATION = ROOT / "app/build/reports/androidTests/find-people-presentation"
POLICY_DESTINATION = ROOT / "app/build/reports/androidTests/policy-presentation"
POLICY_NAME = re.compile(r"policy-(light|dark)-(default|font200)-(hosted|external|unpublished|httpdialog|loading|failed|terms-hosted"
    r"|translation-top|translation-section|terms-translation-section)[.]png|policy-translation-metrics[.]txt")
RECOVERY_DESTINATION = ROOT / "app/build/reports/androidTests/recovery-presentation"
STEP_UP_DESTINATION = ROOT / "app/build/reports/androidTests/step-up-presentation"
DELETION_DESTINATION = ROOT / "app/build/reports/androidTests/deletion-presentation"
DELETION_NAME = re.compile(r"deletion-(light|dark)-(default|font200)-(row|explanation|explanation-actions|dialog|stepup|unknown|notdeleted|waiting|endedunknown|checkfailed|signedout|scheduled|scheduled-longdate|endedrefusal)[.]png")
STEP_UP_NAME = re.compile(r"stepup-(?:(light|dark)-(default|font200)-(export|replace|create|transfer|recovery|totp)|"
    r"light-font200-landscape-(top|end)|light-(default|font200)-(totp-unavailable-nocodes|passkey))[.]png")
RECOVERY_NAME = re.compile(r"recovery-(light|dark)-(default|font200)-(display(-api32|-reset)?(-end)?|dialog|exists|notset|notice)[.]png"
    r"|account-(light|dark)-(default|font200)-(password|unconfirmed|places|places-empty|changed)[.]png"
    r"|twostep-(light|dark)-(default|font200)-(off|setup|setup-key|setup-wrong|on|on-more|codes|passkey-add|passkey-name)[.]png"
    r"|methods-(light|dark)-(default|font200)-(list|last|confirm|confirm-waiting|connected|set-password)[.]png")
RESET_DESTINATION = ROOT / "app/build/reports/androidTests/reset-presentation"
REPORT_DESTINATION = ROOT / "app/build/reports/androidTests/report-presentation"
REPORT_NAME = re.compile(r"report-(?:light-(?:default|font200)-(?:actions-room|actions-dm|actions-own|form-room|form-dm|form-photo|"
    r"form-file|form-filled|form-toolong|sending|rate|unknown|unknown-nodetails|sent-sheet-room|sent-sheet-dm|already|refused|"
    r"notreportable|sending-line|review|busy)|light-font200-form-room-end|light-font200-landscape-short-ime|"
    r"light-font1[456]0-hide-end|"
    r"light-font200-diag-landscape-(?:form|form-field|form-end|unknown|stepup)|light-default-form-file-end|"
    r"dark-default-(?:form-room|sent-sheet-room))[.]png")
PERSON_REPORT_DESTINATION = ROOT / "app/build/reports/androidTests/person-report-presentation"
PERSON_REPORT_NAME = re.compile(r"report-person-(?:light-(?:default|font200)-(?:card-entry|card-reported|form-room|form-room-end|"
    r"unknown|didnotarrive|didnotarrive-notice|sheet-room|sent-room|sheet-dm|sent-dm|already-sheet|already|refused|notfound|review|snapshot)|"
    r"light-default-(?:form-global|form-nopicture|sending|rate|failed|picture-gone)|"
    r"light-font200-(?:form-room-landscape|form-room-landscape-end|form-room-keyboard|form-global-end|form-nopicture-end|form-longname|"
    r"card-entry-end|card-reported-end)|"
    r"dark-default-(?:card-entry|card-reported|form-room|form-room-end|unknown|didnotarrive|didnotarrive-notice|sheet-room|sheet-dm))[.]png")
# #323b1 (PL list items 1-4, 11, 12): the composer's own rate-wait line.
APP_PRIVACY_DESTINATION = ROOT / "app/build/reports/androidTests/app-privacy-presentation"
# The app's own privacy policy link (PL list, 2026-11-24): About, "Before you chat" (with and without server documents),
# the Welcome footer and the choice dialog; the app's legal notice choice (owner, PL 2026-11-28).
APP_PRIVACY_NAME = re.compile(r"app-privacy-(?:about-(?:light|dark)-(?:default|font200)|guidelines-(?:light|dark)-(?:default|font200)|"
    r"guidelines-plain-light-default|welcome-dark-(?:default|font200)|(?:impressum-)?choice-light-(?:default|font200))[.]png")
PREFILL_DESTINATION = ROOT / "app/build/reports/androidTests/prefill-presentation"
# Server prefill P1 (PL list, 2026-11-23): step 2 filled from a link, the offer beside typed text, Server found to step 2,
# the offer on an open form, the signed-in dialog, and the invalid-link line.
PREFILL_NAME = re.compile(r"prefill-(?:step2-(?:light|dark)-(?:default|font200)|offer-light-(?:default|font200)|"
    r"server-found-light-default|form-light-(?:default|font200)|signed-in-(?:light|dark)-(?:default|font200)|"
    r"invalid-light-default|referrer-step2-light-default|referrer-invalid-light-default)[.]png")
RATE_MUTATION_DESTINATION = ROOT / "app/build/reports/androidTests/rate-mutation-presentation"
# #323b2 (PL list 5-8): the shared mutation wait in the edit dialog, the delete dialog, an edit dialog opened during a
# wait a reaction started, and the reaction picker.
RATE_MUTATION_NAME = re.compile(r"rate-mutation-(?:edit-light-font200-landscape(?:-ime|-nowait)?|edit-light-font200-ime|edit-(?:light|dark)-(?:default|font200)|edit-opened-(?:light|dark)-(?:default|font200)|"
    r"delete-light-default|reactions-(?:light|dark)-(?:default|font200))[.]png|rate-mutation-traversal[.]txt")
RATE_DESTINATION = ROOT / "app/build/reports/androidTests/rate-presentation"
RATE_NAME = re.compile(r"rate-(?:room-send-(?:light|dark)-(?:default|font200)|dm-send-(?:light|dark)-(?:default|font200)|"
    r"room-send-light-font200-landscape-ime|room-ping-light-default|room-send-unknown-light-default|"
    r"room-conversation-light-default|room-send-twoline-light-font200-details|room-send-light-font200-landscape-after-tap|"
    r"broadcast-(?:light|dark)-(?:default|font200)|broadcast-unknown-light-default|room-send-twoline-light-font200|"
    r"search-(?:messages|people)-(?:light|dark)-(?:default|font200)|search-room-(?:light-default|dark-default|light-font200))[.]png"
    r"|rate-fit-log[.]txt")
AUTHOR_DESTINATION = ROOT / "app/build/reports/androidTests/author-presentation"
AUTHOR_NAME = re.compile(r"author-edit-(?:room-(?:light|dark)-(?:default|font200)-(?:unknown|reviewed|editing)|"
    r"room-light-(?:default|font200)-first|room-dark-font200-first|room-light-font150-(?:unknown|reviewed)|"
    r"room-light-font200-editing-landscape|dm-light-default-reviewed)[.]png")
RESET_NAME = re.compile(r"reset-(light|dark)-(default|font200)-(signin-forgot|form|mfa|stop|cancelled|passkey|failed|unknown|cancel-unknown)[.]png|"
    r"reset-light-(default|font200)-(429-known|mfa-totp|mfa-passkey)[.]png")
AUTH_DESTINATION = ROOT / "app/build/reports/androidTests/auth-presentation"
AUTH_NAME = re.compile(r"auth-(light|dark)-((default|font200)-(signin|create)-keyboard|font200-create-block|"
    r"font200-consent-(before-first-tap|after-first-tap|scrolled-to-create|submitted-find-your-people)|"
    r"(default|font200)-create-termsprivacy-block|font200-create-all-block|font200-consent-(termsprivacy|all)-before-first-tap|"
    r"(default|font200)-create-refused-username|(default|font200)-register-429-(known|unknown))[.]png|"
    r"auth-light-(default|font200)-(create-refused-block|register-429-ended)[.]png|"
    r"auth-(light|dark)-(default|font200)-mfa-(totp|passkey)[.]png|auth-light-(default|font200)-mfa-totp-(switched|invalid|unavailable)[.]png|"
    r"auth-invalidated-network-((light|dark)-(default|font200)|(light|dark)-font200-actions|endedrefusal-light-default)[.]png|"
    r"auth-invalidated-revoked-light-(default|font200)[.]png")
RULES_DESTINATION = ROOT / "app/build/reports/androidTests/rules-presentation"
RULES_NAME = re.compile(r"rules-(light|dark)-((default|font200)-dialog(-expanded)?|font200-banner(-offline)?)[.]png"
    r"|username-(light|dark)-(default|font200)-(chooser|taken|banner)[.]png")
GUIDELINES_DESTINATION = ROOT / "app/build/reports/androidTests/guidelines-presentation"
GUIDELINES_NAME = re.compile(r"guidelines-(light|dark)-(default|font200)-((plain|rules|outdated)(-actions)?|create(-dialog)?)[.]png|"
    r"guest-(light|dark)-(default|font200)-(explainer|agreement|you|ended|question)[.]png"
    r"|browser-(light|dark)-(default|font200)-(offer|waiting|sign-up)[.]png")
FIND_PEOPLE_NAME = re.compile(r"find-people-(light|dark)-(default|font200)-(top|joined|failed|uncertain)[.]png|"
    r"manage-room-(light|dark)-(default|font200)-(list|member|remove|unsure|settings|settings-guests|invite|create|create-taken)[.]png|"
    r"moderate-person-(light|dark)-(default|font200)-(sheet|mute|ban|unsure)[.]png|"
    r"reports-(light|dark)-(default|font200)-(list|message|close|direct)[.]png|"
    r"remove-message-(light|dark)-(default|font200)[.]png|"
    r"admin-(light|dark)-(default|font200)-(you|people|person|status|lockdown|lockdown-form)[.]png|"
    r"share-in-(light|dark)-(default|font200)-(places|guest)[.]png")
ONBOARDING_NAME = re.compile(r"onboarding-(light|dark)-(default|font200)-(welcome|address|foundtop|found|failure|found-termsprivacy|found-all|about)[.]png")
UPDATE_DESTINATION = ROOT / "app/build/reports/androidTests/update-presentation"
UPDATE_NAME = re.compile(r"update-(light|dark)-(default|font200)-(setup|session)(-actions)?[.]png")
A11Y_DESTINATION = ROOT / "app/build/reports/androidTests/a11y-presentation"
FILES_DESTINATION = ROOT / "app/build/reports/androidTests/files-presentation"
FILES_NAME = re.compile(r"files-(?:(?:light|dark)-(?:default|font200)-"
    r"(?:notloaded|loading|failed|nomemory|toolarge|gone|notallowed|offline|normal|panorama|panorama-show|panorama-retry|tall|small|"
    r"nodims|gif|"
    r"card-short|card-long|card-apk|reply|dm-in-short|dm-out-long|preview-sheet)|"
    r"light-(?:default|font200)-(?:viewer-(?:preview|loading|original|failed|nomemory|toolarge-preview|toolarge|gif|gif-offline|"
    r"caption|caption-open|zoomed|longsender|gif-api27|offline|waiting)|frame-gif|frame-gif-api27)|"
    r"light-font200-viewer-(?:caption-open|failed)-landscape|light-default-viewer-(?:preview|caption)-landscape|"
    r"light-font200-viewer-chrome-(?:caption-)?landscape(?:-hidden)?|light-default-viewer-(?:caption-hidden|talkback-tap|"
    r"hidden-failed)|"
    r"dark-default-viewer-preview|"
    r"light-(?:default|font200)-transfer-(?:cards|save-progress|share-progress|saved|save-nothing|save-incomplete|"
    r"save-background|no-space|share-gone|actions-photo|actions-file|actions-apk|note|viewer-bar|viewer-offline|"
    r"viewer-progress)|dark-default-transfer-cards|"
    r"black-default-(?:normal|notloaded)|"
    r"(?:light|dark)-(?:default|font200)-(?:transfer-(?:save|share)-session-(?:refresh|storage)|attach-(?:refresh|storage|notready)))[.]png")
A11Y_NAME = re.compile(r"a11y-(light|dark)-(default|font200)-(signin|you|dialog)[.]png")
YOU_DESTINATION = ROOT / "app/build/reports/androidTests/you-presentation"
BAR_DESTINATION = ROOT / "app/build/reports/androidTests/bar-presentation"
BAR_NAME = re.compile(r"bar-((privacy-security|notification-settings|licences|search|rooms-root|direct-root|activity-root|conversation)-"
    r"(default|font200)|privacy-security-font200-(firstframe|settledcontent))[.]png")
YOU_NAME = re.compile(r"you-(light|dark)-(default|font200)-(session|about|header|rootbar|pushedbar|about-termsprivacy|about-all)[.]png"
    r"|picture-(light|dark)-(default|font200)-(none|crop|saved|unknown)[.]png"
    r"|sheet-(light|dark)-(default|font200)-(actions|reactions|people|attach|reply|profile|room|details-room|details-dm|help)[.]png"
    r"|sheet-(light|dark)-default-commands[.]png"
    r"|invite-(light|dark)-(default|font200)[.]png"
    r"|dateformat-(light|dark)-(default|font200)-(section|formats)[.]png"
    r"|loading-(?:light-default|light-font200|dark-default)[.]png")
NAV_NAME = re.compile(r"nav-((light|dark)-(default|font200)|black-default)\.png")
DIALOG_DESTINATION = ROOT / "app/build/reports/androidTests/dialog-presentation"
DIALOG_NAME = re.compile(r"dialog-(light|dark)-(default|font200)-"
    r"(push-explain|push-choose|push-google|push-none|push-phone-off|push-remove|"
    r"forget-server|dm-discard|dm-block|rooms-leave)\.png")
TRANSFER_DESTINATION = ROOT / "app/build/reports/androidTests/transfer-presentation"
TRANSFER_NAME = re.compile(r"transfer-(light|dark)-(default|font200)-(row|none|failed|picker|confirm|success)\.png")
SEARCH_DESTINATION = ROOT / "app/build/reports/androidTests/search-presentation"
SEARCH_NAME = re.compile(r"search-(light|dark)-(default|font200)-(results|notready)\.png")
LICENCES_DESTINATION = ROOT / "app/build/reports/androidTests/licences-presentation"
LICENCES_NAME = re.compile(r"licences-(light|dark)-(default|font200)-(list|detail|psl-detail)\.png")
THEME_NAME = re.compile(r"theme-(light|dark|black)-(default|font200)-(?:"
    r"(?:server|auth|home|settings|rooms|room|direct|thread|activity|account|search|"
    r"room-attach-(?:photo|privacy|sending|unknown|too-large|settings)|room-marker-(?:failed|uncertain))\.png|"
    r"configuration\.json)")
# Six cases, nineteen PNG scenes and one manifest each. A Python row reads the test's scene names, so a new scene
# without a collector change fails there instead of leaving the folder silently uncollected (2026-11-12 to 2026-12-09).
THEME_MAX_FILES = 120


def collect_theme():
    files = list(islice(SOURCE.rglob("ccm-theme-presentation/*"), THEME_MAX_FILES + 1))
    if not files:
        raise CapturesRejected("no files")
    if len(files) > THEME_MAX_FILES:
        raise CapturesRejected(f"over the {THEME_MAX_FILES}-file cap")
    if len({p.name for p in files}) != len(files):
        raise CapturesRejected("duplicate names")
    rejected = sum(THEME_NAME.fullmatch(p.name) is None for p in files)
    if rejected:
        raise CapturesRejected(f"{rejected} of {len(files)} names not accepted")
    THEME_DESTINATION.mkdir(parents=True, exist_ok=True)
    for path in files:
        shutil.copyfile(path, THEME_DESTINATION / path.name)
    print(f"Theme presentation files collected: {len(files)} of {THEME_MAX_FILES}.")


def collect_push():
    # Two presentation cases (light, dark): eight notification-card scenes each; #433 adds the finishing card at two
    # font scales in each.
    files = list(islice(SOURCE.rglob("ccm-push-presentation/*"), 21))
    if (not files or len(files) > 20 or len({p.name for p in files}) != len(files)
        or any(PUSH_NAME.fullmatch(p.name) is None for p in files)):
        raise ValueError("Missing or ambiguous push presentation output")
    PUSH_DESTINATION.mkdir(parents=True, exist_ok=True)
    for path in files:
        shutil.copyfile(path, PUSH_DESTINATION / path.name)
    print(f"Push presentation captures collected: {len(files)} of 20.")


def collect_status():
    # Two presentation cases (light, dark): eight slot rows and the offline live-edge caption at two font
    # sizes, plus the Details placement. #428: the four session-refusal lines at two font sizes. #442: the three
    # not-ready lines at two font sizes.
    files = list(islice(SOURCE.rglob("ccm-status-presentation/*"), 75))
    if (not files or len(files) > 74 or len({p.name for p in files}) != len(files)
        or any(STATUS_NAME.fullmatch(p.name) is None for p in files)):
        raise ValueError("Missing or ambiguous status presentation output")
    STATUS_DESTINATION.mkdir(parents=True, exist_ok=True)
    for path in files:
        shutil.copyfile(path, STATUS_DESTINATION / path.name)
    print(f"Status presentation captures collected: {len(files)} of 74.")


def collect_licences():
    # Two presentation cases (light, dark): list and detail at default and 2.0 font each, plus the Public Suffix
    # List detail at light default and dark 2.0 (#451).
    files = list(islice(SOURCE.rglob("ccm-licences-presentation/*"), 11))
    if (not files or len(files) > 10 or len({p.name for p in files}) != len(files)
        or any(LICENCES_NAME.fullmatch(p.name) is None for p in files)):
        raise ValueError("Missing or ambiguous licences presentation output")
    LICENCES_DESTINATION.mkdir(parents=True, exist_ok=True)
    for path in files:
        shutil.copyfile(path, LICENCES_DESTINATION / path.name)
    print(f"Licences presentation captures collected: {len(files)} of 10.")


def collect_search():
    # Two presentation cases (light, dark): highlighted result rows at default and 2.0 font each. #442 (h): the plain
    # still-connecting line, light and dark at default and 2.0 (4).
    files = list(islice(SOURCE.rglob("ccm-search-presentation/*"), 9))
    if (not files or len(files) > 8 or len({p.name for p in files}) != len(files)
        or any(SEARCH_NAME.fullmatch(p.name) is None for p in files)):
        raise ValueError("Missing or ambiguous search presentation output")
    SEARCH_DESTINATION.mkdir(parents=True, exist_ok=True)
    for path in files:
        shutil.copyfile(path, SEARCH_DESTINATION / path.name)
    print(f"Search presentation captures collected: {len(files)} of 8.")


def collect_you():
    # The You hub: both top bars, the header, the session group and About and privacy, default and 2.0, light and dark.
    # #429: About with terms and privacy (4) and with all three documents at light 2.0 (1). Your profile picture (16).
    # The bottom sheets (42). Invite someone (4). Date and time in Appearance (8). First loads (3).
    files = list(islice(SOURCE.rglob("ccm-you-presentation/*"), 99))
    if (not files or len(files) > 98 or len({p.name for p in files}) != len(files)
        or any(YOU_NAME.fullmatch(p.name) is None for p in files)):
        raise ValueError("Missing or ambiguous You presentation output")
    YOU_DESTINATION.mkdir(parents=True, exist_ok=True)
    for path in files:
        shutil.copyfile(path, YOU_DESTINATION / path.name)
    print(f"You presentation captures collected: {len(files)} of 98.")


def collect_bar():
    # #459 (P-222): the top bar of seven scenes, light, default and 2.0 at 320x640dp, and the bar's content below its
    # window inset on the first frame after a 2.0 relaunch and once settled (privacy-security), which must be equal.
    # A conversation's own bar, default and 2.0 (2).
    files = list(islice(SOURCE.rglob("ccm-bar-presentation/*"), 19))
    if (not files or len(files) > 18 or len({p.name for p in files}) != len(files)
        or any(BAR_NAME.fullmatch(p.name) is None for p in files)):
        raise ValueError("Missing or ambiguous bar presentation output")
    BAR_DESTINATION.mkdir(parents=True, exist_ok=True)
    for path in files:
        shutil.copyfile(path, BAR_DESTINATION / path.name)
    print(f"Bar presentation captures collected: {len(files)} of 18.")


def collect_a11y():
    # P-221: Sign in footer, the You row and the choice dialog, default and 2.0 font, light and dark.
    files = list(islice(SOURCE.rglob("ccm-a11y-presentation/*"), 13))
    if (not files or len(files) > 12 or len({p.name for p in files}) != len(files)
        or any(A11Y_NAME.fullmatch(p.name) is None for p in files)):
        raise ValueError("Missing or ambiguous accessibility feedback presentation output")
    A11Y_DESTINATION.mkdir(parents=True, exist_ok=True)
    for path in files:
        shutil.copyfile(path, A11Y_DESTINATION / path.name)
    print(f"Accessibility feedback presentation captures collected: {len(files)} of 12.")


def collect_update():
    # "This server needs an update": setup and revalidation, default and 2.0 font, light and dark.
    files = list(islice(SOURCE.rglob("ccm-update-presentation/*"), 17))
    if (not files or len(files) > 16 or len({p.name for p in files}) != len(files)
        or any(UPDATE_NAME.fullmatch(p.name) is None for p in files)):
        raise ValueError("Missing or ambiguous server update presentation output")
    UPDATE_DESTINATION.mkdir(parents=True, exist_ok=True)
    for path in files:
        shutil.copyfile(path, UPDATE_DESTINATION / path.name)
    print(f"Server update presentation captures collected: {len(files)} of 16.")


def collect_cleanup_samples():
    # The Completion cleanup's failure-only sample (completion-ime-cleanup-observations.md): exactly one allowlisted line
    # per file, named for its test; anything foreign, malformed, oversized or excess rejects the whole set before copying.
    files = list(islice(SOURCE.rglob("ccm-completion-cleanup/*"), CLEANUP_MAX_FILES + 1))
    if not files:
        return
    if len(files) > CLEANUP_MAX_FILES or len({p.name for p in files}) != len(files):
        raise ValueError("Excess or ambiguous Completion cleanup samples")
    for path in files:
        if CLEANUP_NAME.fullmatch(path.name) is None or path.stat().st_size > CLEANUP_MAX_BYTES:
            raise ValueError("Foreign or oversized Completion cleanup sample")
        match = CLEANUP_LINE.fullmatch(path.read_text(encoding="utf-8"))
        if match is None or f"{match.group(1)}.txt" != path.name:
            raise ValueError("Malformed Completion cleanup sample")
    CLEANUP_DESTINATION.mkdir(parents=True, exist_ok=True)
    for path in files:
        shutil.copyfile(path, CLEANUP_DESTINATION / path.name)
    print(f"Completion cleanup samples collected: {len(files)}.")


def collect_reshows():
    # #401: the re-show record. Validated whole before anything is copied: a fixed name per test, a size and line cap,
    # and every line allowlisted and naming its own file's test. The job summary always says how many there were.
    files = list(islice(SOURCE.rglob("ccm-fontscale-reshow/*"), RESHOW_MAX_FILES + 1))
    if not files:
        job_summary("FontScale re-shows: none.")
        return
    if len(files) > RESHOW_MAX_FILES or len({p.name for p in files}) != len(files):
        raise ValueError("Excess or ambiguous re-show records")
    count = 0
    for path in files:
        if RESHOW_NAME.fullmatch(path.name) is None or path.stat().st_size > RESHOW_MAX_BYTES:
            raise ValueError("Foreign or oversized re-show record")
        text = path.read_text(encoding="utf-8")
        lines = text.split("\n")
        if not text.endswith("\n") or len(lines) - 1 > RESHOW_MAX_LINES or len(lines) < 2:
            raise ValueError("Malformed re-show record")
        for line in lines[:-1]:
            match = RESHOW_LINE.fullmatch(line)
            if match is None or f"{match.group(1)}.txt" != path.name:
                raise ValueError("Malformed re-show record")
        count += len(lines) - 1
    RESHOW_DESTINATION.mkdir(parents=True, exist_ok=True)
    for path in files:
        shutil.copyfile(path, RESHOW_DESTINATION / path.name)
    print(f"FontScale re-shows collected: {count} in {len(files)} tests.")
    job_summary(f"FontScale re-shows: {count} in {len(files)} tests (device/fontscale-reshow).")


def job_summary(line):
    """One line in the job's step summary (GITHUB_STEP_SUMMARY), so a gap is visible at a glance; never fails the job."""
    path = os.environ.get("GITHUB_STEP_SUMMARY")
    if not path:
        return
    try:
        with open(path, "a", encoding="utf-8") as summary:
            summary.write(line + "\n")
    except OSError:
        pass


class CapturesRejected(ValueError):
    """A capture collector's own rejection: its message holds counts and limits only (never a path or a name)."""


def unavailable(family, error):
    """An optional family that wasn't collected: the stderr line as before, plus one job-summary line naming the family
    and a reason, which the PL and TL read on every run (the theme set went uncollected 2026-11-12 to 2026-12-09 with
    only the stderr line). A collector's own rejection gives its counts; anything else only its type, never a path or
    text. Never fails the job; the native status is untouched."""
    reason = str(error) if isinstance(error, CapturesRejected) else type(error).__name__
    print(f"{family} unavailable; original native status retained.", file=sys.stderr)
    job_summary(f"Unavailable: {family} ({reason}).")


class MetricsRejected(ValueError):
    """A form-dialog metrics rejection: its message holds limits, counts and line numbers only (never content)."""


def collect_form_dialog_metrics():
    # The form-dialog scaffold's measured keyboard geometry (form-dialog-scaffold.md), for the PL's J record: one file
    # of scalar lines, each starting with its case; anything foreign, malformed, oversized or excess rejects it all.
    # Rejection messages carry limits, counts and line numbers only, never a line's content.
    files = list(islice(SOURCE.rglob("ccm-form-dialog-presentation/*"), 2))
    if not files:
        job_summary("Form-dialog metrics: missing (no metrics file was written).")
        return
    if len(files) != 1 or files[0].name != "form-dialog-metrics.txt":
        raise MetricsRejected("a foreign or extra file in the metrics folder")
    size = files[0].stat().st_size
    if size > FORM_DIALOG_MAX_BYTES:
        raise MetricsRejected(f"{size} bytes, over the {FORM_DIALOG_MAX_BYTES}-byte cap")
    lines = files[0].read_text(encoding="utf-8").splitlines()
    if not lines:
        raise MetricsRejected("an empty metrics file")
    if len(lines) > FORM_DIALOG_MAX_LINES:
        raise MetricsRejected(f"{len(lines)} lines, over the {FORM_DIALOG_MAX_LINES}-line cap")
    bad = [number for number, line in enumerate(lines, 1) if FORM_DIALOG_LINE.fullmatch(line) is None]
    if bad:
        raise MetricsRejected(f"{len(bad)} malformed of {len(lines)} lines, first at line {bad[0]}")
    FORM_DIALOG_DESTINATION.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(files[0], FORM_DIALOG_DESTINATION / files[0].name)
    print(f"Form-dialog metrics collected: {len(lines)} lines.")


def collect_a11y_nodes():
    # #331a: the probe's measured node facts for each text-field pattern. One file, validated whole: a fixed name, a
    # size cap, exact keys, scalar values and fixture-only text. Anything foreign, malformed or excess rejects it all.
    files = list(islice(SOURCE.rglob("ccm-a11y-nodes/*"), 2))
    if not files:
        return
    if len(files) != 1 or A11Y_NODES_NAME.fullmatch(files[0].name) is None or files[0].stat().st_size > A11Y_NODES_MAX_BYTES:
        raise ValueError("Foreign, excess or oversized node probe output")
    data = json.loads(files[0].read_text(encoding="utf-8"))
    entries = data.get("entries") if isinstance(data, dict) else None
    if (not isinstance(data, dict) or set(data) != {"api", "entries"} or not isinstance(data["api"], int)
            or not isinstance(entries, list) or not entries or len(entries) > A11Y_NODES_MAX_ENTRIES):
        raise ValueError("Malformed node probe output")
    for entry in entries:
        if not isinstance(entry, dict) or set(entry) != A11Y_NODES_KEYS:
            raise ValueError("Malformed node probe entry")
        for key, value in entry.items():
            if key in ("showingHintText", "password"):
                if not isinstance(value, bool):
                    raise ValueError("Malformed node probe flag")
            elif key == "atfSpeakable":
                if value not in A11Y_NODES_ATF:
                    raise ValueError("Malformed node probe ATF verdict")
            elif key == "descendants":
                if not isinstance(value, list) or len(value) > A11Y_NODES_MAX_CHILDREN:
                    raise ValueError("Malformed node probe subtree")
                for child in value:
                    if not isinstance(child, dict) or set(child) != A11Y_NODES_CHILD_KEYS:
                        raise ValueError("Malformed node probe child")
                    for ckey, cvalue in child.items():
                        if ckey == "depth":
                            if not isinstance(cvalue, int) or isinstance(cvalue, bool) or not 1 <= cvalue <= 16:
                                raise ValueError("Malformed node probe depth")
                        elif ckey in ("important", "visible", "focusable", "screenReaderFocusable"):
                            if not isinstance(cvalue, bool):
                                raise ValueError("Malformed node probe child flag")
                        elif cvalue is not None and (not isinstance(cvalue, str) or A11Y_NODES_TEXT.fullmatch(cvalue) is None):
                            raise ValueError("Malformed node probe child text")
            elif value is not None and (not isinstance(value, str) or A11Y_NODES_TEXT.fullmatch(value) is None):
                raise ValueError("Malformed node probe text")
    A11Y_NODES_DESTINATION.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(files[0], A11Y_NODES_DESTINATION / files[0].name)
    print(f"Text-field node probe collected: {len(entries)} entries.")


def collect_policy():
    # Policy documents (O3a2): hosted, external, not published at both sizes; the http dialog, loading and failure at 2.0.
    # #429: the hosted terms in their dialog, light, at both sizes (2).
    # #435 (PL): a German main text with its English translation, top and after the jump link's tap, light and dark x
    # default and 200% (8); the terms dialog after the tap, light at both sizes (2); the section captures' metrics (1).
    files = list(islice(SOURCE.rglob("ccm-policy-presentation/*"), 32))
    if (not files or len(files) > 31 or len({p.name for p in files}) != len(files)
        or any(POLICY_NAME.fullmatch(p.name) is None for p in files)):
        raise ValueError("Missing or ambiguous policy presentation output")
    POLICY_DESTINATION.mkdir(parents=True, exist_ok=True)
    for path in files:
        shutil.copyfile(path, POLICY_DESTINATION / path.name)
    print(f"Policy presentation captures collected: {len(files)} of 31.")


def collect_find_people():
    # Find your people (O2b): top, a confirmed row, a definite and an uncertain failure; default and 2.0, light and dark (16).
    # Manage room: the room and its people, one person's choices, removing them, a lost answer, the settings, guests about
    # to leave, Invite someone, and New room with and without a taken short name; the same four (36).
    # Moderating someone: what can be done, muting, banning, and a lost answer; the same four (16).
    # Reports: the list, a message, closing it, and a direct message; the same four (16).
    # Removing someone's message in a room; the same four (4).
    # Looking after the server: the You tab's rows, the people, one of them, the status, the lockdown and its form; the same four (24).
    # Sharing from another app: where it can go, and what a guest can't; the same four (8).
    files = list(islice(SOURCE.rglob("ccm-find-people-presentation/*"), 121))
    if (not files or len(files) > 120 or len({p.name for p in files}) != len(files)
        or any(FIND_PEOPLE_NAME.fullmatch(p.name) is None for p in files)):
        raise ValueError("Missing or ambiguous Find your people presentation output")
    FIND_PEOPLE_DESTINATION.mkdir(parents=True, exist_ok=True)
    for path in files:
        shutil.copyfile(path, FIND_PEOPLE_DESTINATION / path.name)
    print(f"Find your people presentation captures collected: {len(files)} of 120.")


def collect_guidelines():
    # Before you chat (O3b2): without and with server rules, the 409 line (each top and scrolled to the actions) and the
    # Create form's consent line; default and 2.0, light and dark; plus the document dialog over it (dark, 2.0): 29.
    # Signing in with another service: the buttons, waiting for the browser and choosing a username; the same four (12).
    # A guest visit (guests.md): what it is, the agreement, the You tab, its end and one question; the same four (20).
    files = list(islice(SOURCE.rglob("ccm-guidelines-presentation/*"), 62))
    if (not files or len(files) > 61 or len({p.name for p in files}) != len(files)
        or any(GUIDELINES_NAME.fullmatch(p.name) is None for p in files)):
        raise ValueError("Missing or ambiguous guidelines presentation output")
    GUIDELINES_DESTINATION.mkdir(parents=True, exist_ok=True)
    for path in files:
        shutil.copyfile(path, GUIDELINES_DESTINATION / path.name)
    print(f"Guidelines presentation captures collected: {len(files)} of 61.")


def collect_rules():
    # Rules re-acceptance (O3b3a): the dialog with "What changed" collapsed and expanded (default and 2.0) and the
    # conversation banner at 2.0, alone and under the offline slot notice; light and dark (12). Choose a new username:
    # the chooser, a taken name and the banner, default and 2.0, light and dark (12).
    files = list(islice(SOURCE.rglob("ccm-rules-presentation/*"), 25))
    if (not files or len(files) > 24 or len({p.name for p in files}) != len(files)
        or any(RULES_NAME.fullmatch(p.name) is None for p in files)):
        raise ValueError("Missing or ambiguous rules presentation output")
    RULES_DESTINATION.mkdir(parents=True, exist_ok=True)
    for path in files:
        shutil.copyfile(path, RULES_DESTINATION / path.name)
    print(f"Rules presentation captures collected: {len(files)} of 24.")


def collect_auth():
    # #275: Sign in and Create with the keyboard up (default and 2.0) and Create's pinned block at 2.0; light and dark.
    # #390: the consent line taller than its viewport at 2.0 in a short window (4, light).
    # #429: Create's block with terms and privacy (4) and all three at light 2.0 (1); the short window before the first
    # tap with terms and privacy and with all three (2, light).
    # #426 B: a refused username (light and dark, default and 2.0) and the block's refusal line (light, default and 2.0).
    # #430: "Session not available" with the automatic-retry line (light and dark, default and 2.0) and with a deletion
    # refusal caption above it (light, default); at 2.0 also scrolled to Clear local session (light and dark, PL).
    # #445: register()'s own 429 in the block, a known and an unknown wait (light and dark, default and 2.0), and the
    # wait ended with the fresh check preparing (light, default and 2.0).
    # #436 T2: the authenticator step (light and dark, default and 2.0), switched to a recovery code, a wrong code and the
    # authenticator unavailable (light, default and 2.0).
    # A passkey as the second step (light and dark, default and 2.0). Signed out from another device (light, default and 2.0).
    files = list(islice(SOURCE.rglob("ccm-auth-presentation/*"), 61))
    if (not files or len(files) > 60 or len({p.name for p in files}) != len(files)
        or any(AUTH_NAME.fullmatch(p.name) is None for p in files)):
        raise ValueError("Missing or ambiguous auth presentation output")
    AUTH_DESTINATION.mkdir(parents=True, exist_ok=True)
    for path in files:
        shutil.copyfile(path, AUTH_DESTINATION / path.name)
    print(f"Auth presentation captures collected: {len(files)} of 60.")


def collect_recovery():
    # O4a2a: the key display (top and end) and the confirmation dialog at default and 200% (12). O4a2b: the Recovery key
    # screen with a key and not set up (8), and the notice at both scales (4). O4b2: the display's reset variant (2).
    # Change password, its lost answer, where you're signed in (with and without others) and the Rooms notice (20).
    # Two-step sign-in: off, the authenticator setup with its key and a wrong code, on, and the recovery codes (28); adding a passkey and naming it (8).
    # Sign-in methods: the list, the only way in, confirming in the browser (2), connected, and the first password (24).
    files = list(islice(SOURCE.rglob("ccm-recovery-presentation/*"), 107))
    if (not files or len(files) > 106 or len({p.name for p in files}) != len(files)
        or any(RECOVERY_NAME.fullmatch(p.name) is None for p in files)):
        raise ValueError("Missing or ambiguous recovery presentation output")
    RECOVERY_DESTINATION.mkdir(parents=True, exist_ok=True)
    for path in files:
        shutil.copyfile(path, RECOVERY_DESTINATION / path.name)
    print(f"Recovery presentation captures collected: {len(files)} of 106.")


def collect_step_up():
    # Each step-up caller's own title (export, Replace key, Create key, room transfer) and the recovery-code warning, at
    # default and 200%, light and dark (20), plus the form-dialog scaffold's 200% landscape top and end (2).
    # #436 T2: the authenticator view (light and dark, default and 2.0) and the authenticator unavailable with no recovery
    # codes left (light, default and 2.0). A passkey (light, default and 2.0).
    files = list(islice(SOURCE.rglob("ccm-step-up-presentation/*"), 31))
    if (not files or len(files) > 30 or len({p.name for p in files}) != len(files)
        or any(STEP_UP_NAME.fullmatch(p.name) is None for p in files)):
        raise ValueError("Missing or ambiguous step-up presentation output")
    STEP_UP_DESTINATION.mkdir(parents=True, exist_ok=True)
    for path in files:
        shutil.copyfile(path, STEP_UP_DESTINATION / path.name)
    print(f"Step-up presentation captures collected: {len(files)} of 30.")


def collect_deletion():
    # D2: the row, the explanation screen, the decision and step-up dialogs, the live Unknown and "wasn't deleted", and the
    # ended-session screens (Waiting, Unknown, a failed Check, signed out, scheduled, the refusal caption), at default and
    # 200%, light and dark (52), plus one long-date scheduled capture (1).
    files = list(islice(SOURCE.rglob("ccm-deletion-presentation/*"), 54))
    if (not files or len(files) > 53 or len({p.name for p in files}) != len(files)
        or any(DELETION_NAME.fullmatch(p.name) is None for p in files)):
        raise ValueError("Missing or ambiguous deletion presentation output")
    DELETION_DESTINATION.mkdir(parents=True, exist_ok=True)
    for path in files:
        shutil.copyfile(path, DELETION_DESTINATION / path.name)
    print(f"Deletion presentation captures collected: {len(files)} of 53.")


def collect_files():
    # Received files F3: every image state, frame geometry (and short frames in interactive states), the GIF badge, file
    # cards, DM bubbles, a reply quoting a photo and the Welcome preview sheet, light and dark at default and 200% (92),
    # plus black for a loaded frame and the raised box (2). F4: the viewer and the GIF frames, light at default and 200%
    # (36), landscape: a 200% expanded caption and failed original plus a default preview and caption (4), and one dark
    # viewer (1). F5: Save, Share and Open (cards, notices, actions, the first-use note, the viewer bar), light at default
    # and 200% (32), and one dark card capture (1). F6: the chrome shown and hidden in landscape at 200% (4) and three
    # portrait captures at default (3). #442: the four session-refusal transfer lines (e) and the three local refusals in
    # the attachment card (f), light and dark at default and 200% (28).
    files = list(islice(SOURCE.rglob("ccm-files-presentation/*"), 204))
    if (not files or len(files) > 203 or len({p.name for p in files}) != len(files)
        or any(FILES_NAME.fullmatch(p.name) is None for p in files)):
        raise ValueError("Missing or ambiguous files presentation output")
    FILES_DESTINATION.mkdir(parents=True, exist_ok=True)
    for path in files:
        shutil.copyfile(path, FILES_DESTINATION / path.name)
    print(f"Files presentation captures collected: {len(files)} of 203.")


def collect_reset():
    # O4b2: step 4a with Forgot password?, the reset form, the MFA step and its outcomes; light and dark.
    # #476: the 429 line with the server's wait in #323's words (light, default and 2.0).
    # #436 T2: the MFA step's authenticator view (light, default and 2.0), and with a passkey (the same).
    files = list(islice(SOURCE.rglob("ccm-reset-presentation/*"), 31))
    if (not files or len(files) > 30 or len({p.name for p in files}) != len(files)
        or any(RESET_NAME.fullmatch(p.name) is None for p in files)):
        raise ValueError("Missing or ambiguous reset presentation output")
    RESET_DESTINATION.mkdir(parents=True, exist_ok=True)
    for path in files:
        shutil.copyfile(path, RESET_DESTINATION / path.name)
    print(f"Reset presentation captures collected: {len(files)} of 30.")


def collect_report():
    # Reporting R2c: the message report (actions, the form in each state, the stack lines and the follow-up sheet), light
    # at default and 200% (42), the 200% form scrolled to its end (1), dark at default for the form and the sheet (2), and
    # the TL's 200% landscape geometry evidence: the form, the form at its field and the StepUpDialog (3), and the PL's
    # file form scrolled to its attachment line, light default (1).
    files = list(islice(SOURCE.rglob("ccm-report-presentation/*"), 56))
    if (not files or len(files) > 55 or len({p.name for p in files}) != len(files)
        or any(REPORT_NAME.fullmatch(p.name) is None for p in files)):
        raise ValueError("Missing or ambiguous report presentation output")
    REPORT_DESTINATION.mkdir(parents=True, exist_ok=True)
    for path in files:
        shutil.copyfile(path, REPORT_DESTINATION / path.name)
    print(f"Report presentation captures collected: {len(files)} of 55.")


def collect_person_report():
    # Reporting R3c: the person report (PL list of 2026-11-22). The card's entry and caption, the form in a room, global
    # and without a picture (top, end, landscape, keyboard, a long name), its in-form lines, Unknown with Check and its
    # didn't-arrive (and its notice in full), the stack outcomes with their sheets, and the card's row and caption at
    # 200% scrolled to: light at default and 200% (48), dark at default (9).
    files = list(islice(SOURCE.rglob("ccm-person-report-presentation/*"), 58))
    if (not files or len(files) > 57 or len({p.name for p in files}) != len(files)
        or any(PERSON_REPORT_NAME.fullmatch(p.name) is None for p in files)):
        raise ValueError("Missing or ambiguous person report presentation output")
    PERSON_REPORT_DESTINATION.mkdir(parents=True, exist_ok=True)
    for path in files:
        shutil.copyfile(path, PERSON_REPORT_DESTINATION / path.name)
    print(f"Person report presentation captures collected: {len(files)} of 57.")


def collect_author():
    # #70/#284 (PL list and ruling B, 2026-11-23): the author edit dialog in the real app root. Room light and dark at
    # default and 200% (unknown, reviewed, editing: 12), first edits (light default and 200%, dark 200%: 3), light 150%
    # unknown and reviewed (2), the 200% landscape editing (1) and a DM reviewed (1).
    files = list(islice(SOURCE.rglob("ccm-author-presentation/*"), 20))
    if (not files or len(files) > 19 or len({p.name for p in files}) != len(files)
        or any(AUTHOR_NAME.fullmatch(p.name) is None for p in files)):
        raise ValueError("Missing or ambiguous author presentation output")
    AUTHOR_DESTINATION.mkdir(parents=True, exist_ok=True)
    for path in files:
        shutil.copyfile(path, AUTHOR_DESTINATION / path.name)
    print(f"Author presentation captures collected: {len(files)} of 19.")


def collect_app_privacy():
    # PL list: About with a server privacy policy, light and dark x default and 200% (4); "Before you chat" with server
    # documents, the same (4), and without (1); the Welcome footer, dark, default and 200% (2); the choice (2); the
    # legal notice's choice (2).
    files = list(islice(SOURCE.rglob("ccm-app-privacy-presentation/*"), 16))
    if (not files or len(files) > 15 or len({p.name for p in files}) != len(files)
        or any(APP_PRIVACY_NAME.fullmatch(p.name) is None for p in files)):
        raise ValueError("Missing or ambiguous app privacy presentation output")
    APP_PRIVACY_DESTINATION.mkdir(parents=True, exist_ok=True)
    for path in files:
        shutil.copyfile(path, APP_PRIVACY_DESTINATION / path.name)
    print(f"App privacy presentation captures collected: {len(files)} of 15.")


def collect_prefill():
    # Server prefill P1 (PL list): step 2 filled, light and dark x default and 200% (4); the offer beside typed text at
    # default and 200% (2); Server found to step 2 (1); the offer on the sign-in form at default and 200% (2); the
    # signed-in dialog, light and dark x default and 200% (4); the invalid-link line (1). P2 (PL): the referrer's step 2
    # and its invalid case (2), proofs byte-identical to the link's step 2 and a plain step 2.
    files = list(islice(SOURCE.rglob("ccm-prefill-presentation/*"), 17))
    if (not files or len(files) > 16 or len({p.name for p in files}) != len(files)
        or any(PREFILL_NAME.fullmatch(p.name) is None for p in files)):
        raise ValueError("Missing or ambiguous prefill presentation output")
    PREFILL_DESTINATION.mkdir(parents=True, exist_ok=True)
    for path in files:
        shutil.copyfile(path, PREFILL_DESTINATION / path.name)
    print(f"Prefill presentation captures collected: {len(files)} of 16.")


def collect_rate_mutation():
    # #323b2 (PL): edit, light and dark x default and 200% (4); edit opened during a wait (4); delete (1); reactions (4).
    # Plus the opened-with-known-wait traversal record (TL), one line of text.
    # Plus the compact capture (200% landscape, the keyboard up).
    # Plus the 200% landscape pair without the keyboard (with and without a wait, PL) and 200% portrait with it.
    files = list(islice(SOURCE.rglob("ccm-rate-mutation-presentation/*"), 19))
    if (not files or len(files) > 18 or len({p.name for p in files}) != len(files)
        or any(RATE_MUTATION_NAME.fullmatch(p.name) is None for p in files)):
        raise ValueError("Missing or ambiguous rate mutation presentation output")
    RATE_MUTATION_DESTINATION.mkdir(parents=True, exist_ok=True)
    for path in files:
        shutil.copyfile(path, RATE_MUTATION_DESTINATION / path.name)
    print(f"Rate mutation presentation captures collected: {len(files)} of 18.")


def collect_rate():
    # #323b1 (PL list, 2026-11-23): room send with a draft and reply chip and DM send, light and dark at default and 200%
    # (8); room send at 200% landscape with the keyboard up (1); the ping line (1); the unknown-wait send line (1); a
    # conversation with a composer wait and no status row (1); PL refinement: Details at 200% with the full line first,
    # while the composer shows the short form (1); the 200% landscape case after a refused tap hid the keyboard (1).
    # #323b3 (PL): the @room/@here line, light and dark x default and 200%, and its unknown variant (5).
    # #364 (PL): the plain two-line draft at 200% with the header yielded (1); the fit decisions' log (TL, PL), text.
    # #323b3b (PL list 9-10): message and people search with the line, light and dark x default and 200% (8).
    # Search in one room, on the same screen (3).
    files = list(islice(SOURCE.rglob("ccm-rate-presentation/*"), 33))
    if (not files or len(files) > 32 or len({p.name for p in files}) != len(files)
        or any(RATE_NAME.fullmatch(p.name) is None for p in files)):
        raise ValueError("Missing or ambiguous rate presentation output")
    RATE_DESTINATION.mkdir(parents=True, exist_ok=True)
    for path in files:
        shutil.copyfile(path, RATE_DESTINATION / path.name)
    print(f"Rate presentation captures collected: {len(files)} of 32.")


def collect_onboarding():
    # Onboarding O2a: Welcome, Where do you chat?, Server found (top and scrolled), default and 2.0 font, light and dark,
    # plus a step 2 failure notice at 2.0. #429: Server found with terms and privacy (4) and all three at light 2.0 (1).
    # The installation's own words below the choices (3).
    files = list(islice(SOURCE.rglob("ccm-onboarding-presentation/*"), 27))
    if (not files or len(files) > 26 or len({p.name for p in files}) != len(files)
        or any(ONBOARDING_NAME.fullmatch(p.name) is None for p in files)):
        raise ValueError("Missing or ambiguous onboarding presentation output")
    ONBOARDING_DESTINATION.mkdir(parents=True, exist_ok=True)
    for path in files:
        shutil.copyfile(path, ONBOARDING_DESTINATION / path.name)
    print(f"Onboarding presentation captures collected: {len(files)} of 26.")


def collect_nav():
    # Navigation shell bottom bar at default and 2.0 font, light and dark.
    files = list(islice(SOURCE.rglob("ccm-nav-presentation/*"), 6))
    if (not files or len(files) > 5 or len({p.name for p in files}) != len(files)
        or any(NAV_NAME.fullmatch(p.name) is None for p in files)):
        raise ValueError("Missing or ambiguous navigation presentation output")
    NAV_DESTINATION.mkdir(parents=True, exist_ok=True)
    for path in files:
        shutil.copyfile(path, NAV_DESTINATION / path.name)
    print(f"Navigation presentation captures collected: {len(files)} of 5.")


def collect_dialogs():
    # P-220 sweep: each converted dialog at default and 2.0 font, light and dark.
    files = list(islice(SOURCE.rglob("ccm-dialog-presentation/*"), 41))
    if (not files or len(files) > 40 or len({p.name for p in files}) != len(files)
        or any(DIALOG_NAME.fullmatch(p.name) is None for p in files)):
        raise ValueError("Missing or ambiguous dialog presentation output")
    DIALOG_DESTINATION.mkdir(parents=True, exist_ok=True)
    for path in files:
        shutil.copyfile(path, DIALOG_DESTINATION / path.name)
    print(f"Dialog presentation captures collected: {len(files)} of 40.")


def collect_transfer():
    # Two presentation cases (light, dark): six P-217 states at default and 2.0 font each.
    files = list(islice(SOURCE.rglob("ccm-transfer-presentation/*"), 25))
    if (not files or len(files) > 24 or len({p.name for p in files}) != len(files)
        or any(TRANSFER_NAME.fullmatch(p.name) is None for p in files)):
        raise ValueError("Missing or ambiguous transfer presentation output")
    TRANSFER_DESTINATION.mkdir(parents=True, exist_ok=True)
    for path in files:
        shutil.copyfile(path, TRANSFER_DESTINATION / path.name)
    print(f"Transfer presentation captures collected: {len(files)} of 24.")


def main() -> int:
    try:
        status = subprocess.run(NATIVE, cwd=ROOT, check=False).returncode
    except OSError:
        print("Native gate process could not start.", file=sys.stderr)
        status = 1
    try:
        DESTINATION.mkdir(parents=True, exist_ok=True)
        # AGP exports its runner-provided output directory before uninstalling APKs.
        files = list(islice(SOURCE.rglob("ccm-completion-presentation/*.png"), 9))
        if not files or len(files) > 8 or len({p.name for p in files}) != len(files):
            raise ValueError("Missing or ambiguous presentation output")
        for path in files:
            shutil.copyfile(path, DESTINATION / path.name)
        print(f"Presentation captures collected: {len(files)} of 8.")
    except Exception as error:
        # Optional presentation evidence must never replace the original result.
        # Do not print exception text, invoke another test or collect other-app UI.
        unavailable("Presentation captures", error)
    try:
        collect_theme()
    except Exception as error:
        unavailable("Theme presentation captures", error)
    try:
        collect_push()
    except Exception as error:
        unavailable("Push presentation captures", error)
    try:
        collect_licences()
    except Exception as error:
        unavailable("Licences presentation captures", error)
    try:
        collect_status()
    except Exception as error:
        unavailable("Status presentation captures", error)
    try:
        collect_search()
    except Exception as error:
        unavailable("Search presentation captures", error)
    try:
        collect_transfer()
    except Exception as error:
        unavailable("Transfer presentation captures", error)
    try:
        collect_dialogs()
    except Exception as error:
        unavailable("Dialog presentation captures", error)
    try:
        collect_you()
    except Exception as error:
        unavailable("You presentation captures", error)
    try:
        collect_bar()
    except Exception as error:
        unavailable("Bar presentation captures", error)
    try:
        collect_a11y()
    except Exception as error:
        unavailable("Accessibility feedback presentation captures", error)
    try:
        collect_update()
    except Exception as error:
        unavailable("Server update presentation captures", error)
    try:
        collect_cleanup_samples()
    except Exception as error:
        unavailable("Completion cleanup samples", error)
    try:
        collect_reshows()
    except Exception:
        print("FontScale re-show records unavailable; original native status retained.", file=sys.stderr)
        job_summary("FontScale re-shows: rejected or unreadable.")
    try:
        collect_policy()
    except Exception as error:
        unavailable("Policy presentation captures", error)
    try:
        collect_find_people()
    except Exception as error:
        unavailable("Find your people presentation captures", error)
    try:
        collect_guidelines()
    except Exception as error:
        unavailable("Guidelines presentation captures", error)
    try:
        collect_rules()
    except Exception as error:
        unavailable("Rules presentation captures", error)
    try:
        collect_auth()
    except Exception as error:
        unavailable("Auth presentation captures", error)
    try:
        collect_recovery()
    except Exception as error:
        unavailable("Recovery presentation captures", error)
    try:
        collect_step_up()
    except Exception as error:
        unavailable("Step-up presentation captures", error)
    try:
        collect_form_dialog_metrics()
    except MetricsRejected as error:  # The collector's own rejections: limits and counts only.
        print(f"Form-dialog metrics unavailable ({error}); original native status retained.", file=sys.stderr)
        job_summary(f"Form-dialog metrics: rejected ({error}).")
    except Exception as error:  # Anything else: its type only, never a path or text.
        print(f"Form-dialog metrics unavailable ({type(error).__name__}); original native status retained.", file=sys.stderr)
        job_summary(f"Form-dialog metrics: unavailable ({type(error).__name__}).")
    try:
        collect_a11y_nodes()
    except Exception as error:
        unavailable("Text-field node probe", error)
    try:
        collect_deletion()
    except Exception as error:
        unavailable("Deletion presentation captures", error)
    try:
        collect_reset()
    except Exception as error:
        unavailable("Reset presentation captures", error)
    try:
        collect_files()
    except Exception as error:
        unavailable("Files presentation captures", error)
    try:
        collect_report()
    except Exception as error:
        unavailable("Report presentation captures", error)
    try:
        collect_person_report()
    except Exception as error:
        unavailable("Person report presentation captures", error)
    try:
        collect_author()
    except Exception as error:
        unavailable("Author presentation captures", error)
    try:
        collect_rate()
    except Exception as error:
        unavailable("Rate presentation captures", error)
    try:
        collect_rate_mutation()
    except Exception as error:
        unavailable("Rate mutation presentation captures", error)
    try:
        collect_prefill()
    except Exception as error:
        unavailable("Prefill presentation captures", error)
    try:
        collect_app_privacy()
    except Exception as error:
        unavailable("App privacy presentation captures", error)
    try:
        collect_onboarding()
    except Exception as error:
        unavailable("Onboarding presentation captures", error)
    try:
        collect_nav()
    except Exception as error:
        unavailable("Navigation presentation captures", error)
    return 128 - status if status < 0 else status


if __name__ == "__main__":
    sys.exit(main())
