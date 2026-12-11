import unittest

import r8_push_smoke as push

# What logcat prints for one good run: first raw, then with tags.
RAW = """Connecting to C2M service
C2M service Connected
Handling message with keys [ack, data]
Couldn't register.
java.lang.Exception: Missing registration id: Bundle[{error=SERVICE_NOT_AVAILABLE}]
\tat a.b.c(SourceFile:1)
"""
TAGGED = """I/CCMR8Push: decrypt=true
I/CCMR8Push: registration=INTERNAL_ERROR
I/CCMR8Push: cleanup=true
I/CCMR8Push: done
"""
GOOD = RAW + "\n" + TAGGED


def record(log: str) -> dict:
    return dict(sameClasses=True, installed=True, fatal=[], **push.read_log(log))


class PushSmoke(unittest.TestCase):
    def test_a_good_run_passes_and_names_googles_answer(self):
        result = record(GOOD)
        self.assertEqual("SERVICE_NOT_AVAILABLE", result["googleError"])
        self.assertTrue(push.summary(result).startswith("passed"))

    def test_the_reason_alone_proves_nothing(self):
        # A failed connection and a timeout end in the same INTERNAL_ERROR.
        self.assertEqual("FAILED: the call to Google's services never started", push.summary(record(TAGGED)))
        timeout = GOOD.replace("Handling message with keys [ack, data]\n", "").replace(
            "java.lang.Exception: Missing registration id: Bundle[{error=SERVICE_NOT_AVAILABLE}]",
            "java.util.concurrent.TimeoutException: No response after 10sec")
        self.assertEqual("FAILED: Google's services didn't answer", push.summary(record(timeout)))
        self.assertIsNone(push.read_log(timeout)["googleError"])
        # A key that only contains "data" isn't the answer, and neither is another exception.
        self.assertFalse(push.read_log(GOOD.replace("[ack, data]", "[metadata]"))["answered"])
        self.assertFalse(push.read_log(GOOD.replace("Missing registration id", "Invalid data"))["refused"])

    def test_an_unnamed_key_set_needs_the_quoted_answer(self):
        # As API 35 printed it on the first run (2026-12-11).
        unnamed = GOOD.replace("[ack, data]", "android.util.MapCollections$KeySet@2eefaa").replace(
            "SERVICE_NOT_AVAILABLE", "AUTHENTICATION_FAILED")
        self.assertTrue(push.summary(record(unnamed)).startswith("passed"))
        self.assertEqual("AUTHENTICATION_FAILED", push.read_log(unnamed)["googleError"])
        for nothing in ("null", "Bundle[EMPTY_PARCEL]"):
            self.assertFalse(push.read_log(unnamed.replace("Bundle[{error=AUTHENTICATION_FAILED}]", nothing))["answered"])

    def test_a_renamed_reason_or_a_failed_decryption_fails(self):
        self.assertEqual("FAILED: the refusal's reason was lost",
                         push.summary(record(GOOD.replace("registration=INTERNAL_ERROR", "registration=a"))))
        broken = record(GOOD.replace("decrypt=true", "decrypt=threw:java.lang.NoSuchMethodError"))
        self.assertEqual("FAILED: push decryption failed", push.summary(broken))
        self.assertEqual("threw:java.lang.NoSuchMethodError", broken["steps"]["decrypt"])

    def test_an_unknown_answer_is_never_quoted(self):
        self.assertEqual("other", push.read_log(GOOD.replace("SERVICE_NOT_AVAILABLE", "something new"))["googleError"])

    def test_an_unfinished_run_an_error_and_a_fatal_line_fail(self):
        self.assertEqual("FAILED: the check didn't finish", push.summary(record(GOOD.replace(": done", ": x"))))
        self.assertEqual("FAILED: OSError: x", push.summary(dict(error="OSError: x")))
        self.assertEqual("FAILED: 1 fatal line(s) in the app's log", push.summary(record(GOOD) | dict(fatal=["x"])))

    def test_only_push_classes_that_release_drops_count(self):
        release = "com.google.crypto.tink.A -> a.a:\n    1:1:void x():1:1 -> a\norg.unifiedpush.B -> a.b:\napp.C -> a.c:\n"
        smoke = release + "org.unifiedpush.B$D -> a.d:\napp.smoke.E -> app.smoke.E:\n"
        self.assertEqual(["org.unifiedpush.B$D"], push.extra_classes(release, smoke))
        self.assertEqual([], push.extra_classes(smoke, release))
        with self.assertRaises(RuntimeError):
            push.extra_classes("app.C -> a.c:\n", smoke)

    def test_a_generated_class_counts_as_the_class_it_stands_in(self):
        release = "org.unifiedpush.B$$ExternalSyntheticLambda6 -> a.b:\n"
        self.assertEqual([], push.extra_classes(release, release + "org.unifiedpush.B$$ExternalSyntheticLambda7 -> a.c:\n"))
        self.assertEqual(["org.unifiedpush.D"],
            push.extra_classes(release, release + "org.unifiedpush.D$$ExternalSyntheticLambda0 -> a.c:\n"))

    def test_a_class_merged_into_another_was_kept(self):
        # As in #498: the same wrappers in both builds, with another one of them as the merged class.
        wrapper = "com.google.crypto.tink.subtle.EngineWrapper"
        release = (f"com.google.crypto.tink.subtle.EngineFactory -> o5.a:\n    {wrapper} jceFactory -> b\n{wrapper}$TCipher -> o5.c:\n"
                   f"    1:3:javax.crypto.Mac {wrapper}$TMac.getInstance(java.lang.String):58:58 -> j\n")
        smoke = (f"com.google.crypto.tink.subtle.EngineFactory -> o5.a:\n{wrapper} -> o5.d:\n"
                 f"    java.lang.Object getInstance(java.lang.String) -> b\n{wrapper}$TMac -> o5.c:\n"
                 f"    1:3:javax.crypto.Mac getInstance(java.lang.String):58:58 -> b\n")
        self.assertEqual([], push.extra_classes(release, smoke))
        # Named only as a type, its code is gone; and an interface that release never names is gone too.
        dropped = release.replace(f"{wrapper}$TMac.getInstance(", f"getInstance({wrapper}$TMac,")
        self.assertEqual([f"{wrapper}$TMac"], push.extra_classes(dropped, smoke))
        self.assertEqual([wrapper], push.extra_classes(release.replace(f"    {wrapper} jceFactory -> b\n", ""), smoke))


if __name__ == "__main__":
    unittest.main()
