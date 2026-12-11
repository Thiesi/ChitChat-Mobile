"""R8 push check (#438 a): push decryption and the Google registration call still work once the app is shrunk.

Runs after r8_smoke.py on the same emulator, which that script left with every network off. The `r8smoke` build type
shrinks exactly as release does and adds one activity (app/src/r8smoke). This script first compares the two R8 mappings, so
the build under test keeps no push class that release drops. Then it installs the APK, starts the activity once and reads:

- `decrypt=true`: Tink decrypted the RFC 8291 example through the app's own vault and key manager.
- the registration: offline, Google's services must answer with a refusal. Every failure after that call is reported as
  INTERNAL_ERROR, so the library's own log lines prove that the call was made and its answer read.

The job is visible and non-gating, with one attempt. Only booleans, fixed words and truncated fatal lines are kept.
"""

import json
from pathlib import Path
import re
import sys
import time

from r8_smoke import PACKAGE, POLL_SECONDS, ROOT, adb, fatal_lines

REPORT = ROOT / "app/build/reports/r8-smoke/push.json"
ACTIVITY = f"{PACKAGE}/io.github.thiesi.chitchat.smoke.PushSmokeActivity"
TAG = "CCMR8Push"
WAIT_SECONDS = 90
# The packages that ship no shrinker rules of their own.
PACKAGES = ("com.google.crypto.tink.", "org.unifiedpush.")
# R8 makes these itself for lambdas and the like, and numbers them per build ("X$$ExternalSyntheticLambda7"), so the number
# says nothing about which classes are kept. They count as the class they stand in.
GENERATED = re.compile(r"\$\$ExternalSynthetic\w+$")
CLASS = re.compile(r"^(\S+) -> \S+:$", re.MULTILINE)
# R8 may put similar classes into one, and picks the one that stays by the whole app's layout. Code that came from another
# class names it: "8:12:int com.example.Other.size():3:3 -> b". Such a class was kept under another name, not dropped.
CODE = re.compile(r"^    \d+:\d+:\S+ ([^\s(]+)\.[^\s(.]+\(", re.MULTILINE)
# From org.unifiedpush.android:embedded-fcm-distributor 3.1.0: MessengerIpcClient.kt ("Connecting to C2M service", "C2M
# service Connected", "Handling message with keys [...]") and C2mRequests.kt ("Couldn't register.", "Missing registration
# id"). Their log tags are class names, which shrinking renames, so only the messages are matched. Check them again when
# that library or org.unifiedpush.android:connector (3.3.5) changes.
# API 35 prints the key set as "android.util.MapCollections$KeySet@2eefaa", newer versions as "[ack, data]". Without the
# names, the bundle that the refusal quotes is the proof: only an answer's "data" holds one, never an ack or a timeout.
ANSWER = re.compile(r"Handling message with keys (?:\[([^\]]*)\]|\S+KeySet@\w+)")
REFUSAL = re.compile(r"Couldn't register\.\s*\n[^\n]*java\.lang\.Exception: Missing registration id([^\n]*)")
GOOGLE_ERRORS = ("SERVICE_NOT_AVAILABLE", "INVALID_PARAMETERS", "AUTHENTICATION_FAILED", "TIMEOUT", "INTERNAL_SERVER_ERROR")
STEPS = (("sameClasses", "the shrunk test build keeps push classes that release drops"),
         ("installed", "the test APK didn't install"),
         ("finished", "the check didn't finish"),
         ("decrypted", "push decryption failed"),
         ("connecting", "the call to Google's services never started"),
         ("connected", "Google's services didn't connect"),
         ("answered", "Google's services didn't answer"),
         ("refused", "the offline refusal wasn't read"),
         ("internalError", "the refusal's reason was lost"))


def codeless(mapping: str, name: str) -> bool:
    """Whether a class line has no code of its own below it, like an interface."""
    start = re.search(rf"^{re.escape(name)} -> \S+:$", mapping, re.MULTILINE)
    if start is None:
        return False
    end = CLASS.search(mapping, start.end())
    return re.search(r"^    \d+:\d+:", mapping[start.end():end.start() if end else len(mapping)], re.MULTILINE) is None


def extra_classes(release: str, smoke: str) -> list[str]:
    """Push classes kept in the test build but not in release. The other direction can't hide a release failure.

    Kept means a class line, or code inside another class. An interface without code also counts if release still names it:
    R8 can fold it into its only implementation.
    """
    def ours(names: list[str]) -> set[str]:
        return {GENERATED.sub("", name) for name in names if name.startswith(PACKAGES)}
    if not ours(CLASS.findall(release)):
        raise RuntimeError("No push classes in the release mapping")
    extra = ours(CLASS.findall(smoke)) - ours(CLASS.findall(release)) - ours(CODE.findall(release))
    return sorted(name for name in extra
                  if not (codeless(smoke, name) and re.search(rf"(?<![\w.$]){re.escape(name)}(?![\w$])", release)))


def results(log: str) -> dict[str, str]:
    return dict(re.findall(rf"{TAG}\s*: (\w+)=(\S+)", log))


def read_log(log: str) -> dict:
    """What the app process's own log proves."""
    values = results(log)
    refusal = REFUSAL.search(log)
    quoted = refusal is not None and "Bundle[{" in refusal.group(1)
    answers = ["data" in keys.group(1).split(", ") if keys.group(1) is not None else quoted for keys in ANSWER.finditer(log)]
    code = next((name for name in GOOGLE_ERRORS if refusal and name in refusal.group(1)), "other") if refusal else None
    return dict(finished=re.search(rf"{TAG}\s*: done", log) is not None,
                decrypted=values.get("decrypt") == "true",
                connecting="Connecting to C2M service" in log,
                connected="C2M service Connected" in log,
                answered=any(answers),
                refused=refusal is not None,
                internalError=values.get("registration") == "INTERNAL_ERROR",
                googleError=code,
                steps={step: values.get(step, "missing")[:120] for step in ("decrypt", "registration", "cleanup")})


def summary(record: dict) -> str:
    if record.get("error"):
        return f"FAILED: {record['error']}"
    for key, reason in STEPS:
        if not record.get(key):
            return f"FAILED: {reason}"
    if record.get("fatal"):
        return f"FAILED: {len(record['fatal'])} fatal line(s) in the app's log"
    return "passed: a push decrypted and the Google registration call answered, shrunk and offline"


def main(argv: list[str]) -> int:
    record = {key: False for key, _ in STEPS} | dict(fatal=[])
    try:
        apk, release, smoke = (Path(value) for value in argv[1:4])
        extra = extra_classes(release.read_text(encoding="utf-8"), smoke.read_text(encoding="utf-8"))
        record["sameClasses"] = not extra
        record["extraClasses"] = extra[:20]
        adb("uninstall", PACKAGE)  # The same application ID with another signature can't be updated in place.
        record["installed"] = adb("install", "-r", str(apk), timeout=180).returncode == 0
        if record["installed"]:
            adb("logcat", "-c")
            adb("shell", "am", "start", "-W", "-n", ACTIVITY)
            deadline = time.monotonic() + WAIT_SECONDS
            while time.monotonic() < deadline and not re.search(
                    rf"{TAG}\s*: done", adb("logcat", "-d", "-v", "tag", "-s", f"{TAG}:I").stdout):
                time.sleep(POLL_SECONDS)
            pid = adb("shell", "pidof", PACKAGE).stdout.strip()
            # "raw" keeps the exception line directly under its message; "tag" names the tag of our own lines.
            log = "\n".join(adb("logcat", "-d", "-v", style, f"--pid={pid}").stdout for style in ("raw", "tag")) \
                if pid.isdigit() else ""
            record |= read_log(log)
            record["fatal"] = fatal_lines(adb("logcat", "-d", "-b", "crash").stdout, log)
    except Exception as error:  # Recorded, never hidden: the check fails.
        record["error"] = type(error).__name__ + ": " + str(error)[:240]
    line = summary(record)
    passed = line.startswith("passed")
    REPORT.parent.mkdir(parents=True, exist_ok=True)
    REPORT.write_text(json.dumps(dict(summary=line, passed=passed, **record), indent=1), encoding="utf-8")
    print(f"R8 push check: {line}")
    for fatal in record["fatal"]:
        print("  " + fatal)
    return 0 if passed else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv))
