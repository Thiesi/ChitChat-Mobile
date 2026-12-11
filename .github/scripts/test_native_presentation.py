"""No real subprocess, device, credentials or report-directory writes."""

import io
import os
import re
from pathlib import Path
import subprocess
import sys
import unittest
from unittest.mock import patch

import native_presentation as runner


class PresentationGateTests(unittest.TestCase):
    def setUp(self):
        self.run = self.enterContext(patch.object(runner.subprocess, "run"))
        self.mkdir = self.enterContext(patch.object(Path, "mkdir"))
        self.glob = self.enterContext(patch.object(Path, "rglob", return_value=[Path("capture.png")]))
        self.copy = self.enterContext(patch.object(runner.shutil, "copyfile"))
        self.stderr = self.enterContext(patch("sys.stderr", new_callable=io.StringIO))
        # No test writes the real job summary (CI's unit-test step has one); summary_file() sets its own.
        self.enterContext(patch.dict(os.environ)); os.environ.pop("GITHUB_STEP_SUMMARY", None)

    def results(self, status):
        self.run.return_value = subprocess.CompletedProcess(runner.NATIVE, status)

    def assert_once(self):
        self.run.assert_called_once_with(
            [sys.executable, "-B", str(runner.ROOT / ".github/scripts/native_journeys.py")],
            cwd=runner.ROOT, check=False)

    def test_success_is_copied_without_another_gate(self):
        self.results(0)
        self.assertEqual(0, runner.main()); self.assert_once()
        self.mkdir.assert_called_once_with(parents=True, exist_ok=True)
        self.copy.assert_called_once_with(Path("capture.png"), runner.DESTINATION / "capture.png")

    def test_failed_gate_keeps_exact_status_and_still_collects(self):
        self.results(7)
        self.assertEqual(7, runner.main()); self.assert_once()

    def test_copy_failure_does_not_replace_a_successful_gate(self):
        self.results(0); self.copy.side_effect = OSError("private-canary")
        self.assertEqual(0, runner.main()); self.assert_once()
        self.assertNotIn("private-canary", self.stderr.getvalue())

    def test_copy_failure_cannot_turn_a_failed_gate_green(self):
        self.results(7); self.copy.side_effect = OSError("private-canary")
        self.assertEqual(7, runner.main()); self.assert_once()

    def test_missing_captures_retain_the_failure_without_a_device_command(self):
        self.results(7); self.glob.return_value = []
        self.assertEqual(7, runner.main()); self.assert_once()
        self.copy.assert_not_called()

    def test_directory_failure_never_falls_through_to_copy_or_replay(self):
        self.run.return_value = subprocess.CompletedProcess(runner.NATIVE, 7)
        self.mkdir.side_effect = OSError("private-canary")
        self.assertEqual(7, runner.main()); self.run.assert_called_once()
        self.assertNotIn("private-canary", self.stderr.getvalue())

    def test_unexpected_capture_error_still_keeps_the_original_status(self):
        self.results(7); self.glob.side_effect = ValueError("private-canary")
        self.assertEqual(7, runner.main()); self.assert_once()
        self.assertNotIn("private-canary", self.stderr.getvalue())

    def test_native_spawn_failure_is_nonzero_without_retry(self):
        self.run.side_effect = OSError("private-canary")
        self.assertEqual(1, runner.main()); self.assert_once()
        self.assertNotIn("private-canary", self.stderr.getvalue())

    def test_native_signal_cannot_wrap_into_success(self):
        self.results(-9)
        self.assertEqual(137, runner.main()); self.assert_once()

    def theme_files(self, files):
        self.glob.side_effect = lambda pattern: ([Path("capture.png")]
            if pattern == "ccm-completion-presentation/*.png" else iter(files))

    def test_theme_images_and_configuration_keep_the_single_failed_gate_status(self):
        self.results(7)
        files=[Path("theme-dark-font200-home.png"),Path("theme-dark-font200-configuration.json")]
        self.theme_files(files)
        self.assertEqual(7,runner.main());self.assert_once()
        self.assertEqual(3,self.copy.call_count)
        for path in files:self.copy.assert_any_call(path,runner.THEME_DESTINATION/path.name)

    def test_excess_theme_output_cannot_copy_or_replay(self):
        self.results(7)
        self.theme_files([Path(f"theme-light-default-{n}.png") for n in range(runner.THEME_MAX_FILES+1)])
        self.assertEqual(7,runner.main());self.assert_once()
        self.assertEqual(1,self.copy.call_count)
        self.mkdir.assert_called_once()

    def test_ambiguous_or_other_app_theme_files_are_rejected_before_copy(self):
        self.results(7)
        for files in ([Path("a/theme-dark-default-home.png"),Path("b/theme-dark-default-home.png")],
            [Path("other-app.png")]):
            self.copy.reset_mock();self.mkdir.reset_mock();self.theme_files(files)
            self.assertEqual(7,runner.main())
            self.assertEqual(1,self.copy.call_count);self.mkdir.assert_called_once()
        self.assertEqual(2,self.run.call_count)

    def test_every_name_the_theme_test_writes_is_collected_within_the_cap(self):
        # Reads the test's own source: a scene added there without a collector change fails here, not on a device.
        source=(runner.ROOT/"app/src/androidTest/java/io/github/thiesi/chitchat/theme/ThemePresentationJourneyTest.kt").read_text(encoding="utf-8")
        scenes=re.findall(r'capture\(label,"([^"]+)"\)',source)
        cases=re.findall(r'@Test fun captures\w+\(\)=captures\(([012]),(true|false)\)',source)
        self.assertGreaterEqual(len(scenes),19);self.assertEqual(len(scenes),len(set(scenes)));self.assertEqual(6,len(cases))
        modes={"0":"light","1":"dark","2":"black"}
        names=[f"theme-{modes[m]}-{'font200' if l=='true' else 'default'}-{n}" for m,l in cases
            for n in [f"{scene}.png" for scene in scenes]+["configuration.json"]]
        self.assertEqual([],[n for n in names if runner.THEME_NAME.fullmatch(n) is None])
        self.assertEqual(runner.THEME_MAX_FILES,len(names))

    def test_an_uncollected_family_names_itself_and_its_reason_in_the_job_summary(self):
        cases=(([Path("theme-light-default-room-attach-new.png"),Path("theme-light-default-home.png")],"1 of 2 names not accepted"),
            ([Path(f"theme-light-default-{n}.png") for n in range(runner.THEME_MAX_FILES+1)],f"over the {runner.THEME_MAX_FILES}-file cap"),
            ([Path("a/theme-dark-default-home.png"),Path("b/theme-dark-default-home.png")],"duplicate names"),
            ([],"no files"))
        for files,reason in cases:
            summary=self.summary_file();self.results(7);self.theme_files(files)
            self.assertEqual(7,runner.main())
            text=summary.read_text(encoding="utf-8")
            self.assertIn(f"Unavailable: Theme presentation captures ({reason}).",text)
            self.assertIn("Unavailable: Push presentation captures (ValueError).",text)  # No push files here.
            self.assertNotIn("room-attach-new",text)
        self.assertEqual(4,self.run.call_count)

    def test_a_collected_family_has_no_summary_line_and_an_error_gives_its_type_only(self):
        summary=self.summary_file();self.results(0)
        self.theme_files([Path("theme-dark-font200-home.png"),Path("theme-dark-font200-configuration.json")])
        self.assertEqual(0,runner.main())
        self.assertNotIn("Theme presentation captures",summary.read_text(encoding="utf-8"))
        summary=self.summary_file();self.glob.side_effect=ValueError("private-canary")
        self.assertEqual(0,runner.main())
        text=summary.read_text(encoding="utf-8")
        self.assertIn("Unavailable: Theme presentation captures (ValueError).",text)
        self.assertNotIn("private-canary",text+self.stderr.getvalue())

    def test_theme_collection_error_never_replaces_the_original_result_or_logs_details(self):
        self.results(7);self.theme_files([Path("theme-black-default-home.png")])
        def copy(source,destination):
            if destination.parent==runner.THEME_DESTINATION:raise OSError("private-canary")
        self.copy.side_effect=copy
        self.assertEqual(7,runner.main());self.assert_once()
        self.assertNotIn("private-canary",self.stderr.getvalue())

    def push_files(self, files):
        self.glob.side_effect = lambda pattern: (iter(files) if pattern == "ccm-push-presentation/*"
            else [Path("capture.png")] if pattern == "ccm-completion-presentation/*.png" else iter([]))

    def test_push_captures_are_copied_and_keep_the_original_status(self):
        self.results(7)
        files = [Path("push-light-off.png"), Path("push-dark-explain.png"), Path("push-card-sending-dark-font200.png")]
        self.push_files(files)
        self.assertEqual(7, runner.main()); self.assert_once()
        for path in files: self.copy.assert_any_call(path, runner.PUSH_DESTINATION / path.name)
        self.assertEqual(4, self.copy.call_count)

    def test_excess_ambiguous_or_foreign_push_output_is_rejected_before_copy(self):
        self.results(0)
        for files in ([Path(f"push-light-on-{n}.png") for n in range(21)],
            [Path("a/push-dark-on.png"), Path("b/push-dark-on.png")], [Path("other-app.png")],
            [Path("push-card-sending-light-font300.png")]):
            self.copy.reset_mock(); self.mkdir.reset_mock(); self.push_files(files)
            self.assertEqual(0, runner.main())
            self.assertEqual(1, self.copy.call_count); self.mkdir.assert_called_once()
        self.assertEqual(4, self.run.call_count)

    def test_push_copy_error_never_replaces_the_result_or_logs_details(self):
        self.results(7); self.push_files([Path("push-dark-refused.png")])
        def copy(source, destination):
            if destination.parent == runner.PUSH_DESTINATION: raise OSError("private-canary")
        self.copy.side_effect = copy
        self.assertEqual(7, runner.main()); self.assert_once()
        self.assertNotIn("private-canary", self.stderr.getvalue())

    def licences_files(self, files):
        self.glob.side_effect = lambda pattern: (iter(files) if pattern == "ccm-licences-presentation/*"
            else [Path("capture.png")] if pattern == "ccm-completion-presentation/*.png" else iter([]))

    def test_licences_captures_are_copied_and_keep_the_original_status(self):
        self.results(7)
        files = [Path("licences-light-default-list.png"), Path("licences-dark-font200-detail.png"),
            Path("licences-dark-font200-psl-detail.png")]
        self.licences_files(files)
        self.assertEqual(7, runner.main()); self.assert_once()
        for path in files: self.copy.assert_any_call(path, runner.LICENCES_DESTINATION / path.name)
        self.assertEqual(4, self.copy.call_count)

    def test_excess_ambiguous_or_foreign_licences_output_is_rejected_before_copy(self):
        self.results(0)
        valid = [Path(f"licences-{theme}-{size}-{kind}.png") for theme in ("light", "dark")
            for size in ("default", "font200") for kind in ("list", "detail", "psl-detail")]
        for files in ([Path(f"licences-light-default-list-{n}.png") for n in range(9)], valid[:11],
            [Path("licences-light-default-psl.png")],
            [Path("a/licences-dark-default-list.png"), Path("b/licences-dark-default-list.png")], [Path("other-app.png")]):
            self.copy.reset_mock(); self.mkdir.reset_mock(); self.licences_files(files)
            self.assertEqual(0, runner.main())
            self.assertEqual(1, self.copy.call_count); self.mkdir.assert_called_once()

    def dialog_files(self, files):
        self.glob.side_effect = lambda pattern: (iter(files) if pattern == "ccm-dialog-presentation/*"
            else [Path("capture.png")] if pattern == "ccm-completion-presentation/*.png" else iter([]))

    def test_dialog_captures_are_copied_and_keep_the_original_status(self):
        self.results(7)
        files = [Path("dialog-light-default-push-explain.png"), Path("dialog-dark-font200-rooms-leave.png")]
        self.dialog_files(files)
        self.assertEqual(7, runner.main()); self.assert_once()
        for path in files: self.copy.assert_any_call(path, runner.DIALOG_DESTINATION / path.name)
        self.assertEqual(3, self.copy.call_count)

    def test_excess_ambiguous_or_foreign_dialog_output_is_rejected_before_copy(self):
        self.results(0)
        for files in ([Path(f"dialog-light-default-push-explain-{n}.png") for n in range(41)],
            [Path("a/dialog-dark-default-push-none.png"), Path("b/dialog-dark-default-push-none.png")], [Path("other-app.png")]):
            self.copy.reset_mock(); self.mkdir.reset_mock(); self.dialog_files(files)
            self.assertEqual(0, runner.main())
            self.assertEqual(1, self.copy.call_count); self.mkdir.assert_called_once()

    def you_files(self, files):
        self.glob.side_effect = lambda pattern: (iter(files) if pattern == "ccm-you-presentation/*"
            else [Path("capture.png")] if pattern == "ccm-completion-presentation/*.png" else iter([]))

    def test_you_captures_are_copied_and_keep_the_original_status(self):
        self.results(7)
        files = [Path("you-light-default-header.png"), Path("you-dark-font200-pushedbar.png"),
            Path("you-dark-default-about-termsprivacy.png"), Path("you-light-font200-about-all.png"),
            Path("picture-dark-font200-crop.png"), Path("sheet-light-default-actions.png"), Path("invite-light-font200.png"),
            Path("sheet-dark-font200-help.png"), Path("sheet-light-default-commands.png"), Path("dateformat-dark-font200-formats.png"),
            Path("loading-light-font200.png")]
        self.you_files(files)
        self.assertEqual(7, runner.main()); self.assert_once()
        for path in files: self.copy.assert_any_call(path, runner.YOU_DESTINATION / path.name)
        self.assertEqual(12, self.copy.call_count)

    def bar_files(self, files):
        self.glob.side_effect = lambda pattern: (iter(files) if pattern == "ccm-bar-presentation/*"
            else [Path("capture.png")] if pattern == "ccm-completion-presentation/*.png" else iter([]))

    def test_bar_captures_are_copied_and_keep_the_original_status(self):
        self.results(7)
        files = [Path("bar-privacy-security-default.png"), Path("bar-conversation-font200.png"),
            Path("bar-activity-root-default.png"), Path("bar-privacy-security-font200-firstframe.png"),
            Path("bar-privacy-security-font200-settledcontent.png")]
        self.bar_files(files)
        self.assertEqual(7, runner.main()); self.assert_once()
        for path in files: self.copy.assert_any_call(path, runner.BAR_DESTINATION / path.name)
        self.assertEqual(6, self.copy.call_count)

    def test_excess_ambiguous_or_foreign_bar_output_is_rejected_before_copy(self):
        self.results(0)
        for files in ([Path(f"bar-search-default-{n}.png") for n in range(19)],
            [Path("a/bar-search-default.png"), Path("b/bar-search-default.png")],
            # Light only, and the first frame is the 2.0 privacy-security scene only.
            [Path("bar-search-dark-default.png")], [Path("bar-search-font200-firstframe.png")],
            [Path("bar-privacy-security-default-firstframe.png")], [Path("bar-search-font200-settledcontent.png")],
            [Path("other-app.png")]):
            self.copy.reset_mock(); self.mkdir.reset_mock(); self.bar_files(files)
            self.assertEqual(0, runner.main())
            self.assertEqual(1, self.copy.call_count); self.mkdir.assert_called_once()

    def test_excess_ambiguous_or_foreign_you_output_is_rejected_before_copy(self):
        self.results(0)
        for files in ([Path(f"you-light-default-session-{n}.png") for n in range(42)],
            [Path("a/you-dark-default-about.png"), Path("b/you-dark-default-about.png")], [Path("other-app.png")]):
            self.copy.reset_mock(); self.mkdir.reset_mock(); self.you_files(files)
            self.assertEqual(0, runner.main())
            self.assertEqual(1, self.copy.call_count); self.mkdir.assert_called_once()

    def a11y_files(self, files):
        self.glob.side_effect = lambda pattern: (iter(files) if pattern == "ccm-a11y-presentation/*"
            else [Path("capture.png")] if pattern == "ccm-completion-presentation/*.png" else iter([]))

    def test_a11y_captures_are_copied_and_keep_the_original_status(self):
        self.results(7)
        files = [Path("a11y-light-default-signin.png"), Path("a11y-dark-font200-dialog.png")]
        self.a11y_files(files)
        self.assertEqual(7, runner.main()); self.assert_once()
        for path in files: self.copy.assert_any_call(path, runner.A11Y_DESTINATION / path.name)
        self.assertEqual(3, self.copy.call_count)

    def test_excess_ambiguous_or_foreign_a11y_output_is_rejected_before_copy(self):
        self.results(0)
        for files in ([Path(f"a11y-light-default-you-{n}.png") for n in range(13)],
            [Path("a/a11y-dark-default-you.png"), Path("b/a11y-dark-default-you.png")], [Path("other-app.png")]):
            self.copy.reset_mock(); self.mkdir.reset_mock(); self.a11y_files(files)
            self.assertEqual(0, runner.main())
            self.assertEqual(1, self.copy.call_count); self.mkdir.assert_called_once()

    def update_files(self, files):
        self.glob.side_effect = lambda pattern: (iter(files) if pattern == "ccm-update-presentation/*"
            else [Path("capture.png")] if pattern == "ccm-completion-presentation/*.png" else iter([]))

    def test_update_captures_are_copied_and_keep_the_original_status(self):
        self.results(7)
        files = [Path("update-light-default-setup.png"), Path("update-dark-font200-session-actions.png")]
        self.update_files(files)
        self.assertEqual(7, runner.main()); self.assert_once()
        for path in files: self.copy.assert_any_call(path, runner.UPDATE_DESTINATION / path.name)
        self.assertEqual(3, self.copy.call_count)

    def test_excess_ambiguous_or_foreign_update_output_is_rejected_before_copy(self):
        self.results(0)
        for files in ([Path(f"update-light-default-setup-{n}.png") for n in range(17)],
            [Path("a/update-dark-default-setup.png"), Path("b/update-dark-default-setup.png")], [Path("other-app.png")]):
            self.copy.reset_mock(); self.mkdir.reset_mock(); self.update_files(files)
            self.assertEqual(0, runner.main())
            self.assertEqual(1, self.copy.call_count); self.mkdir.assert_called_once()

    def cleanup_files(self, contents):
        # Real temporary files (outside any report directory) so the collector's size and content checks run for real.
        import shutil, tempfile
        folder = Path(tempfile.mkdtemp(prefix="ccm-cleanup-test-"))
        self.addCleanup(shutil.rmtree, folder, ignore_errors=True) # The folder too, not only its files (TL).
        files = []
        for name, text in contents:
            path = folder / name; path.write_bytes(text.encode("utf-8")); files.append(path)
        self.glob.side_effect = lambda pattern: (iter(files) if pattern == "ccm-completion-cleanup/*"
            else [Path("capture.png")] if pattern == "ccm-completion-presentation/*.png" else iter([]))
        return files

    LINE = "sample=last_wait_predicate compose=259 native1=unobserved native2=unobserved"

    def test_cleanup_samples_are_copied_and_keep_the_original_status(self):
        self.results(4)
        files = self.cleanup_files([("CompletionJourneyTest.a.txt", f"test=CompletionJourneyTest.a {self.LINE}\n")])
        self.assertEqual(4, runner.main()); self.assert_once()
        self.copy.assert_any_call(files[0], runner.CLEANUP_DESTINATION / files[0].name)

    def test_foreign_malformed_mismatched_oversized_or_excess_samples_are_rejected_before_copy(self):
        self.results(0)
        for contents in (
            [("other.png", "x")],
            [("CompletionJourneyTest.a.txt", f"test=CompletionJourneyTest.a {self.LINE} extra\n")],
            [("CompletionJourneyTest.a.txt", "Hello world\n")],
            [("CompletionJourneyTest.a.txt", f"test=CompletionJourneyTest.b {self.LINE}\n")],
            [("CompletionJourneyTest.a.txt", f"test=CompletionJourneyTest.a {self.LINE}\n" + " " * 300)],
            [(f"CompletionJourneyTest.t{n}.txt", f"test=CompletionJourneyTest.t{n} {self.LINE}\n") for n in range(65)],
        ):
            self.copy.reset_mock(); self.cleanup_files(contents)
            self.assertEqual(0, runner.main())
            self.assertFalse(any(call.args[1].parent == runner.CLEANUP_DESTINATION for call in self.copy.call_args_list))

    def test_no_cleanup_samples_is_quiet(self):
        self.results(0); self.cleanup_files([])
        self.assertEqual(0, runner.main())
        self.assertNotIn("Completion cleanup samples unavailable", self.stderr.getvalue())

    def reshow_files(self, contents):
        # #401: real temporary files, as for the cleanup samples, so the size and line checks run for real.
        import shutil, tempfile
        folder = Path(tempfile.mkdtemp(prefix="ccm-reshow-test-"))
        self.addCleanup(shutil.rmtree, folder, ignore_errors=True)
        files = []
        for name, text in contents:
            path = folder / name; path.write_bytes(text.encode("utf-8")); files.append(path)
        self.glob.side_effect = lambda pattern: (iter(files) if pattern == "ccm-fontscale-reshow/*"
            else [Path("capture.png")] if pattern == "ccm-completion-presentation/*.png" else iter([]))
        return files

    def summary_file(self):
        import os, shutil, tempfile
        folder = Path(tempfile.mkdtemp(prefix="ccm-summary-test-"))
        self.addCleanup(shutil.rmtree, folder, ignore_errors=True)
        summary = folder / "summary.md"
        self.enterContext(patch.dict(os.environ, {"GITHUB_STEP_SUMMARY": str(summary)}))
        return summary

    RESHOW = "from=FontScaleTestActivity@c54f93d to=FontScaleTestActivity@bb80eb0 sinceShownMs=19"

    def test_reshow_records_are_copied_counted_and_keep_the_original_status(self):
        summary = self.summary_file()
        self.results(3)
        line = f"test=ReportFormLayoutTest.a {self.RESHOW}\n"
        files = self.reshow_files([("ReportFormLayoutTest.a.txt", line * 2), ("ReceivedViewerLayoutTest.b.txt",
            f"test=ReceivedViewerLayoutTest.b {self.RESHOW}\n")])
        self.assertEqual(3, runner.main()); self.assert_once()
        for path in files:
            self.copy.assert_any_call(path, runner.RESHOW_DESTINATION / path.name)
        self.assertIn("FontScale re-shows: 3 in 2 tests (device/fontscale-reshow).", summary.read_text(encoding="utf-8"))

    def test_foreign_malformed_mismatched_oversized_or_excess_reshows_are_rejected_before_copy(self):
        line = f"test=ReportFormLayoutTest.a {self.RESHOW}\n"
        for contents in (
            [("other.png", "x")],
            [("ReportFormLayoutTest.a.txt", line.replace("\n", " extra\n"))],
            [("ReportFormLayoutTest.a.txt", line.rstrip("\n"))],
            [("ReportFormLayoutTest.a.txt", "")],
            [("ReportFormLayoutTest.a.txt", line.replace("ReportFormLayoutTest.a", "ReportFormLayoutTest.b"))],
            [("ReportFormLayoutTest.a.txt", line.replace("sinceShownMs=19", "sinceShownMs=-1"))],
            [("ReportFormLayoutTest.a.txt", line.replace("@bb80eb0", "@Window"))],
            [("ReportFormLayoutTest.a.txt", line * 9)],
            [("ReportFormLayoutTest.a.txt", line + " " * 2100 + "\n")],
            [(f"ReportFormLayoutTest.t{n}.txt", f"test=ReportFormLayoutTest.t{n} {self.RESHOW}\n") for n in range(65)],
        ):
            summary = self.summary_file()
            self.results(0); self.copy.reset_mock(); self.reshow_files(contents)
            self.assertEqual(0, runner.main())
            self.assertFalse(any(call.args[1].parent == runner.RESHOW_DESTINATION for call in self.copy.call_args_list))
            self.assertIn("FontScale re-shows: rejected or unreadable.", summary.read_text(encoding="utf-8"))
            self.assertNotIn("bb80eb0", self.stderr.getvalue())

    def test_no_reshow_records_says_none_in_the_job_summary(self):
        summary = self.summary_file()
        self.results(0); self.reshow_files([])
        self.assertEqual(0, runner.main())
        self.assertIn("FontScale re-shows: none.", summary.read_text(encoding="utf-8"))
        self.assertNotIn("FontScale re-show records unavailable", self.stderr.getvalue())

    def policy_files(self, files):
        self.glob.side_effect = lambda pattern: (iter(files) if pattern == "ccm-policy-presentation/*"
            else [Path("capture.png")] if pattern == "ccm-completion-presentation/*.png" else iter([]))

    def test_policy_captures_are_copied_and_keep_the_original_status(self):
        self.results(3)
        files = [Path("policy-light-default-hosted.png"), Path("policy-dark-font200-unpublished.png"),
            Path("policy-light-font200-terms-hosted.png"), Path("policy-dark-font200-translation-section.png"),
            Path("policy-light-default-translation-top.png"), Path("policy-light-font200-terms-translation-section.png"),
            Path("policy-translation-metrics.txt")]
        self.policy_files(files)
        self.assertEqual(3, runner.main()); self.assert_once()
        for path in files: self.copy.assert_any_call(path, runner.POLICY_DESTINATION / path.name)
        self.assertEqual(8, self.copy.call_count)

    def test_excess_ambiguous_or_foreign_policy_output_is_rejected_before_copy(self):
        self.results(0)
        for files in ([Path(f"policy-light-default-hosted-{n}.png") for n in range(32)], [Path("policy-metrics.txt")],
            [Path("a/policy-dark-default-hosted.png"), Path("b/policy-dark-default-hosted.png")], [Path("other.png")]):
            self.copy.reset_mock(); self.mkdir.reset_mock(); self.policy_files(files)
            self.assertEqual(0, runner.main())
            self.assertEqual(1, self.copy.call_count); self.mkdir.assert_called_once()

    def find_people_files(self, files):
        self.glob.side_effect = lambda pattern: (iter(files) if pattern == "ccm-find-people-presentation/*"
            else [Path("capture.png")] if pattern == "ccm-completion-presentation/*.png" else iter([]))

    def test_find_people_captures_are_copied_and_keep_the_original_status(self):
        self.results(5)
        files = [Path("find-people-light-default-top.png"), Path("find-people-dark-font200-joined.png"),
            Path("manage-room-light-default-settings-guests.png"), Path("manage-room-dark-font200-unsure.png"),
            Path("moderate-person-dark-font200-mute.png"), Path("reports-light-default-close.png"),
            Path("remove-message-dark-font200.png"), Path("admin-dark-font200-lockdown-form.png"), Path("share-in-light-font200-places.png")]
        self.find_people_files(files)
        self.assertEqual(5, runner.main()); self.assert_once()
        for path in files: self.copy.assert_any_call(path, runner.FIND_PEOPLE_DESTINATION / path.name)
        self.assertEqual(10, self.copy.call_count)

    def test_excess_ambiguous_or_foreign_find_people_output_is_rejected_before_copy(self):
        self.results(0)
        for files in ([Path(f"find-people-light-default-top-{n}.png") for n in range(121)],
            [Path("a/find-people-dark-default-top.png"), Path("b/find-people-dark-default-top.png")], [Path("other.png")]):
            self.copy.reset_mock(); self.mkdir.reset_mock(); self.find_people_files(files)
            self.assertEqual(0, runner.main())
            self.assertEqual(1, self.copy.call_count); self.mkdir.assert_called_once()

    def recovery_files(self, files):
        self.glob.side_effect = lambda pattern: (iter(files) if pattern == "ccm-recovery-presentation/*"
            else [Path("capture.png")] if pattern == "ccm-completion-presentation/*.png" else iter([]))

    def test_recovery_captures_are_copied_and_keep_the_original_status(self):
        self.results(5)
        files = [Path("recovery-light-default-display-api32.png"), Path("recovery-dark-font200-display.png"),
            Path("recovery-dark-default-dialog.png"), Path("recovery-light-font200-display-end.png"),
            Path("recovery-light-font200-display-api32-end.png"), Path("recovery-dark-default-notset.png"),
            Path("recovery-light-font200-notice.png"), Path("account-dark-font200-places-empty.png"),
            Path("twostep-light-font200-setup-key.png"), Path("twostep-dark-default-codes.png"), Path("twostep-dark-font200-passkey-name.png"),
            Path("methods-dark-font200-confirm-waiting.png"), Path("methods-light-default-set-password.png")]
        self.recovery_files(files)
        self.assertEqual(5, runner.main()); self.assert_once()
        for path in files: self.copy.assert_any_call(path, runner.RECOVERY_DESTINATION / path.name)
        self.assertEqual(14, self.copy.call_count)

    def test_excess_ambiguous_or_foreign_recovery_output_is_rejected_before_copy(self):
        self.results(0)
        for files in ([Path(f"recovery-light-default-display-{n}.png") for n in range(107)],
            [Path("a/recovery-dark-default-dialog.png"), Path("b/recovery-dark-default-dialog.png")],
            [Path("recovery-dark-default-dialog-api32.png")], [Path("other.png")]):
            self.copy.reset_mock(); self.mkdir.reset_mock(); self.recovery_files(files)
            self.assertEqual(0, runner.main())
            self.assertEqual(1, self.copy.call_count); self.mkdir.assert_called_once()

    def step_up_files(self, files):
        self.glob.side_effect = lambda pattern: (iter(files) if pattern == "ccm-step-up-presentation/*"
            else [Path("capture.png")] if pattern == "ccm-completion-presentation/*.png" else iter([]))

    def test_step_up_captures_are_copied_and_keep_the_original_status(self):
        self.results(5)
        files = [Path("stepup-light-default-export.png"), Path("stepup-dark-font200-replace.png"),
            Path("stepup-light-font200-create.png"), Path("stepup-dark-default-transfer.png"),
            Path("stepup-light-default-recovery.png"), Path("stepup-light-font200-landscape-top.png"),
            Path("stepup-light-font200-landscape-end.png")]
        self.step_up_files(files)
        self.assertEqual(5, runner.main()); self.assert_once()
        for path in files: self.copy.assert_any_call(path, runner.STEP_UP_DESTINATION / path.name)
        self.assertEqual(8, self.copy.call_count) # The seven captures and the completion capture.

    def metrics_file(self, name, text):
        import shutil, tempfile
        folder = Path(tempfile.mkdtemp(prefix="ccm-form-dialog-test-"))
        self.addCleanup(shutil.rmtree, folder, ignore_errors=True)
        path = folder / name; path.write_bytes(text.encode("utf-8"))
        self.glob.side_effect = lambda pattern: (iter([path]) if pattern == "ccm-form-dialog-presentation/*"
            else [Path("capture.png")] if pattern == "ccm-completion-presentation/*.png" else iter([]))
        return path

    METRICS = ("case=stepup-font200-portrait modeImeHidden=pinned modeImeUp=column window=640px imeVisible=true "
        "imeBottom=283px imeTop=357px/357.0dp sendBottom=357.0px/357.0dp\n"
        "case=fit-compare display=1079x2339px density=2.625 form=Rect.fromLTRB(0.0, 0.0, 840.0, 894.0);"
        "Rect.fromLTRB(63.0, 63.0, 777.0, 231.0)\ncase=fixture-font200-portrait-6lines-caret caretBottom=244.0px imeTop=357px\n")

    def test_form_dialog_metrics_are_copied_and_keep_the_original_status(self):
        self.results(3)
        path = self.metrics_file("form-dialog-metrics.txt", self.METRICS)
        self.assertEqual(3, runner.main()); self.assert_once()
        self.copy.assert_any_call(path, runner.FORM_DIALOG_DESTINATION / "form-dialog-metrics.txt")

    def test_foreign_malformed_or_oversized_form_dialog_metrics_are_rejected_before_copy(self):
        import contextlib, io
        for name, text, reason in (("other.txt", self.METRICS, "a foreign or extra file"),
                ("form-dialog-metrics.txt", "secret=hunter2\n", "1 malformed of 1 lines, first at line 1"),
                ("form-dialog-metrics.txt", "case=a x=1\ncase=a body=\"hello\"\n", "1 malformed of 2 lines, first at line 2"),
                ("form-dialog-metrics.txt", "", "an empty metrics file"),
                ("form-dialog-metrics.txt", "case=a x=1\n" * 129, "129 lines, over the 128-line cap"),
                ("form-dialog-metrics.txt", "case=a " + "x" * 33000 + "\n", "over the 32768-byte cap")):
            self.results(0); self.copy.reset_mock()
            self.metrics_file(name, text)
            errors = io.StringIO()
            with contextlib.redirect_stderr(errors):
                self.assertEqual(0, runner.main())
            self.assertFalse(any(call.args[1].parent == runner.FORM_DIALOG_DESTINATION for call in self.copy.call_args_list), name)
            # #TL: the log names the limit that failed, and never a line's content.
            self.assertIn(reason, errors.getvalue(), name)
            self.assertNotIn("hunter2", errors.getvalue()); self.assertNotIn("hello", errors.getvalue())

    def test_missing_or_rejected_form_dialog_metrics_put_one_line_in_the_job_summary(self):
        # TL: a gap shows in the job summary at a glance, with the limit and the count, never a line's content.
        import os, shutil, tempfile
        folder = Path(tempfile.mkdtemp(prefix="ccm-summary-test-"))
        self.addCleanup(shutil.rmtree, folder, ignore_errors=True)
        summary = folder / "summary.md"
        with patch.dict(os.environ, {"GITHUB_STEP_SUMMARY": str(summary)}):
            self.results(0)
            self.metrics_file("form-dialog-metrics.txt", "case=a x=1\n" * 129)
            self.assertEqual(0, runner.main())
            self.assertIn("Form-dialog metrics: rejected (129 lines, over the 128-line cap).", summary.read_text(encoding="utf-8"))
            summary.write_text("", encoding="utf-8")
            self.results(0)
            self.metrics_file("form-dialog-metrics.txt", "case=a body=\"hello\"\n")
            self.assertEqual(0, runner.main())
            text = summary.read_text(encoding="utf-8")
            self.assertIn("Form-dialog metrics: rejected (1 malformed of 1 lines, first at line 1).", text)
            self.assertNotIn("hello", text)
            summary.write_text("", encoding="utf-8")
            self.results(0)
            self.glob.side_effect = lambda pattern: (Path("capture.png") for _ in range(1)) if pattern == "ccm-completion-presentation/*.png" else iter([])
            self.assertEqual(0, runner.main())
            self.assertIn("Form-dialog metrics: missing (no metrics file was written).", summary.read_text(encoding="utf-8"))

    def test_form_dialog_metrics_up_to_the_raised_cap_are_collected(self):
        # The shared file passed 32 lines (dropped silently since about #336); up to 128 lines are collected.
        self.results(0)
        path = self.metrics_file("form-dialog-metrics.txt", "case=a x=1\n" * 128)
        self.assertEqual(0, runner.main())
        self.copy.assert_any_call(path, runner.FORM_DIALOG_DESTINATION / "form-dialog-metrics.txt")

    def nodes_file(self, name, text):
        import shutil, tempfile
        folder = Path(tempfile.mkdtemp(prefix="ccm-a11y-nodes-test-"))
        self.addCleanup(shutil.rmtree, folder, ignore_errors=True)
        path = folder / name; path.write_bytes(text.encode("utf-8"))
        self.glob.side_effect = lambda pattern: (iter([path]) if pattern == "ccm-a11y-nodes/*"
            else [Path("capture.png")] if pattern == "ccm-completion-presentation/*.png" else iter([]))
        return path

    NODE = {"case": "message-input-string", "kind": "real", "state": "empty", "className": "android.widget.EditText",
        "text": None, "hintText": "Message", "contentDescription": None, "labeledBy": None, "showingHintText": True,
        "password": False, "preceding": "Fixture heading", "stateDescription": None, "tooltipText": None, "error": None,
        "descendants": [{"depth": 1, "className": "android.widget.TextView", "text": "Fixture label",
            "contentDescription": None, "important": True, "visible": True, "focusable": False,
            "screenReaderFocusable": False}], "atfSpeakable": "pass"}

    def test_the_node_probe_is_copied_and_keeps_the_original_status(self):
        import json
        self.results(2)
        path = self.nodes_file("text-field-nodes-api35.json", json.dumps({"api": 35, "entries": [self.NODE]}))
        self.assertEqual(2, runner.main()); self.assert_once()
        self.copy.assert_any_call(path, runner.A11Y_NODES_DESTINATION / "text-field-nodes-api35.json")

    def test_foreign_malformed_or_oversized_node_probe_output_is_rejected_before_copy(self):
        import json
        good = json.dumps({"api": 36, "entries": [self.NODE]})
        for name, text in (("other.json", good), ("text-field-nodes-api36.json", "not json"),
                ("text-field-nodes-api36.json", json.dumps({"api": 36, "entries": []})),
                ("text-field-nodes-api36.json", json.dumps({"api": "36", "entries": [self.NODE]})),
                ("text-field-nodes-api36.json", json.dumps({"api": 36, "entries": [dict(self.NODE, extra=1)]})),
                ("text-field-nodes-api36.json", json.dumps({"api": 36, "entries": [dict(self.NODE, text="secret\nline")]})),
                ("text-field-nodes-api36.json", json.dumps({"api": 36, "entries": [dict(self.NODE, password="yes")]})),
                ("text-field-nodes-api36.json", json.dumps({"api": 36, "entries": [self.NODE] * 65})),
                ("text-field-nodes-api36.json", json.dumps({"api": 36, "entries": [dict(self.NODE, text="x" * 70000)]})),
                ("text-field-nodes-api36.json", json.dumps({"api": 36, "entries": [dict(self.NODE, descendants="none")]})),
                ("text-field-nodes-api36.json", json.dumps({"api": 36, "entries": [dict(self.NODE, atfSpeakable="maybe")]})),
                ("text-field-nodes-api36.json", json.dumps({"api": 36, "entries": [dict(self.NODE,
                    descendants=[dict(self.NODE["descendants"][0], depth=0)])]})),
                ("text-field-nodes-api36.json", json.dumps({"api": 36, "entries": [dict(self.NODE,
                    descendants=[dict(self.NODE["descendants"][0], visible="yes")])]})),
                ("text-field-nodes-api36.json", json.dumps({"api": 36, "entries": [dict(self.NODE,
                    descendants=[dict(self.NODE["descendants"][0], extra=1)])]})),
                ("text-field-nodes-api36.json", json.dumps({"api": 36, "entries": [dict(self.NODE,
                    descendants=self.NODE["descendants"] * 33)]}))):
            self.results(0); self.copy.reset_mock()
            self.nodes_file(name, text)
            self.assertEqual(0, runner.main())
            self.assertFalse(any(call.args[1].parent == runner.A11Y_NODES_DESTINATION for call in self.copy.call_args_list), name)

    # Every capture the step-up presentation test writes (22 before #436) plus #436 T2's 6 and a passkey's 2.
    ALL_STEP_UP = ([f"stepup-{t}-{s}-{k}.png" for t in ("light", "dark") for s in ("default", "font200")
            for k in ("export", "replace", "create", "transfer", "recovery", "totp")]
        + [f"stepup-light-font200-landscape-{e}.png" for e in ("top", "end")]
        + [f"stepup-light-{s}-{k}.png" for s in ("default", "font200") for k in ("totp-unavailable-nocodes", "passkey")])

    def test_all_thirty_step_up_captures_are_accepted(self):
        self.results(5)
        files = [Path(name) for name in self.ALL_STEP_UP]
        self.assertEqual(30, len(files)); self.assertEqual(30, len(set(self.ALL_STEP_UP)))
        self.step_up_files(files)
        self.assertEqual(5, runner.main()); self.assert_once()
        for path in files: self.copy.assert_any_call(path, runner.STEP_UP_DESTINATION / path.name)
        self.assertEqual(31, self.copy.call_count)

    def test_excess_ambiguous_or_foreign_step_up_output_is_rejected_before_copy(self):
        self.results(0)
        for files in ([Path(f"stepup-light-default-export-{n}.png") for n in range(31)],
            [Path(name) for name in self.ALL_STEP_UP] + [Path("stepup-light-default-export-extra.png")],
            [Path("a/stepup-dark-default-export.png"), Path("b/stepup-dark-default-export.png")],
            [Path("stepup-dark-default-delete.png")], [Path("stepup-dark-font200-landscape-top.png")], [Path("other.png")],
            # #436 T2: the unavailable frame is light only, and only with no codes left.
            [Path("stepup-dark-default-totp-unavailable-nocodes.png")], [Path("stepup-light-default-totp-unavailable.png")]):
            self.copy.reset_mock(); self.mkdir.reset_mock(); self.step_up_files(files)
            self.assertEqual(0, runner.main())
            self.assertEqual(1, self.copy.call_count); self.mkdir.assert_called_once()

    def deletion_files(self, files):
        self.glob.side_effect = lambda pattern: (iter(files) if pattern == "ccm-deletion-presentation/*"
            else [Path("capture.png")] if pattern == "ccm-completion-presentation/*.png" else iter([]))

    def test_deletion_captures_are_copied_and_keep_the_original_status(self):
        self.results(5)
        files = [Path("deletion-light-default-row.png"), Path("deletion-dark-font200-explanation-actions.png"),
            Path("deletion-light-font200-scheduled-longdate.png"), Path("deletion-dark-default-checkfailed.png"),
            Path("deletion-light-default-endedrefusal.png")]
        self.deletion_files(files)
        self.assertEqual(5, runner.main()); self.assert_once()
        for path in files: self.copy.assert_any_call(path, runner.DELETION_DESTINATION / path.name)
        self.assertEqual(6, self.copy.call_count)

    def test_excess_ambiguous_or_foreign_deletion_output_is_rejected_before_copy(self):
        self.results(0)
        for files in ([Path(f"deletion-light-default-row-{n}.png") for n in range(54)],
            [Path("a/deletion-dark-default-row.png"), Path("b/deletion-dark-default-row.png")],
            [Path("deletion-dark-default-restore.png")], [Path("other.png")]):
            self.copy.reset_mock(); self.mkdir.reset_mock(); self.deletion_files(files)
            self.assertEqual(0, runner.main())
            self.assertEqual(1, self.copy.call_count); self.mkdir.assert_called_once()

    def received_files(self, files):
        self.glob.side_effect = lambda pattern: (iter(files) if pattern == "ccm-files-presentation/*"
            else [Path("capture.png")] if pattern == "ccm-completion-presentation/*.png" else iter([]))

    def test_files_captures_are_copied_and_keep_the_original_status(self):
        self.results(5)
        files = [Path("files-light-default-notloaded.png"), Path("files-dark-font200-card-long.png"),
            Path("files-light-font200-dm-out-long.png"), Path("files-light-font200-viewer-caption-open.png"),
            Path("files-dark-font200-panorama-retry.png"), Path("files-light-font200-viewer-chrome-caption-landscape-hidden.png")]
        self.received_files(files)
        self.assertEqual(5, runner.main()); self.assert_once()
        for path in files: self.copy.assert_any_call(path, runner.FILES_DESTINATION / path.name)
        self.assertEqual(7, self.copy.call_count)

    def test_excess_ambiguous_or_foreign_files_output_is_rejected_before_copy(self):
        self.results(0)
        for files in ([Path(f"files-light-default-normal-{n}.png") for n in range(204)],
            [Path("a/files-dark-default-gone.png"), Path("b/files-dark-default-gone.png")],
            [Path("files-black-font200-normal.png")], [Path("files-dark-font200-viewer-preview.png")], [Path("other.png")]):
            self.copy.reset_mock(); self.mkdir.reset_mock(); self.received_files(files)
            self.assertEqual(0, runner.main())
            self.assertEqual(1, self.copy.call_count); self.mkdir.assert_called_once()

    def test_all_two_hundred_three_files_captures_are_accepted(self):
        # #442: the 175 before it plus the 28 session-refusal captures, every name the collector expects.
        both = [f"{t}-{s}" for t in ("light", "dark") for s in ("default", "font200")]
        light = ["light-default", "light-font200"]
        f3 = ["notloaded", "loading", "failed", "nomemory", "toolarge", "gone", "notallowed", "offline", "normal", "panorama",
            "panorama-show", "panorama-retry", "tall", "small", "nodims", "gif", "card-short", "card-long", "card-apk", "reply",
            "dm-in-short", "dm-out-long", "preview-sheet"]
        f4 = [f"viewer-{v}" for v in ("preview", "loading", "original", "failed", "nomemory", "toolarge-preview", "toolarge",
            "gif", "gif-offline", "caption", "caption-open", "zoomed", "longsender", "gif-api27", "offline", "waiting")] + [
            "frame-gif", "frame-gif-api27"]
        f5 = [f"transfer-{v}" for v in ("cards", "save-progress", "share-progress", "saved", "save-nothing", "save-incomplete",
            "save-background", "no-space", "share-gone", "actions-photo", "actions-file", "actions-apk", "note", "viewer-bar",
            "viewer-offline", "viewer-progress")]
        new = [f"transfer-{p}-session-{c}" for p in ("save", "share") for c in ("refresh", "storage")] + [
            f"attach-{c}" for c in ("refresh", "storage", "notready")]
        names = ([f"{v}-{n}" for v in both for n in f3] + ["black-default-normal", "black-default-notloaded"]
            + [f"{v}-{n}" for v in light for n in f4] + ["light-font200-viewer-caption-open-landscape",
            "light-font200-viewer-failed-landscape", "light-default-viewer-preview-landscape",
            "light-default-viewer-caption-landscape", "dark-default-viewer-preview"]
            + [f"{v}-{n}" for v in light for n in f5] + ["dark-default-transfer-cards"]
            + [f"light-font200-viewer-chrome-{c}landscape{h}" for c in ("", "caption-") for h in ("", "-hidden")]
            + ["light-default-viewer-caption-hidden", "light-default-viewer-talkback-tap", "light-default-viewer-hidden-failed"]
            + [f"{v}-{n}" for v in both for n in new])
        files = [Path(f"files-{n}.png") for n in names]
        self.assertEqual(203, len(set(files)))
        self.results(0); self.received_files(files)
        self.assertEqual(0, runner.main())
        self.assertEqual(204, self.copy.call_count)

    def reset_files(self, files):
        self.glob.side_effect = lambda pattern: (iter(files) if pattern == "ccm-reset-presentation/*"
            else [Path("capture.png")] if pattern == "ccm-completion-presentation/*.png" else iter([]))

    def test_reset_captures_are_copied_and_keep_the_original_status(self):
        self.results(5)
        files = [Path("reset-light-default-signin-forgot.png"), Path("reset-dark-font200-cancel-unknown.png"),
            Path("reset-light-font200-failed.png"), Path("reset-dark-default-stop.png")]
        self.reset_files(files)
        self.assertEqual(5, runner.main()); self.assert_once()
        for path in files: self.copy.assert_any_call(path, runner.RESET_DESTINATION / path.name)
        self.assertEqual(5, self.copy.call_count)

    # Every capture the reset presentation test writes (24 on main 6190304, from its CI artifact) plus #476's 2.
    ALL_RESET = ([f"reset-{t}-{s}-{k}.png" for t in ("light", "dark") for s in ("default", "font200") for k in ("signin-forgot", "form", "mfa")]
        + [f"reset-{t}-default-{k}.png" for t in ("light", "dark") for k in ("stop", "cancelled")]
        + [f"reset-{t}-font200-{k}.png" for t in ("light", "dark") for k in ("passkey", "failed", "unknown", "cancel-unknown")]
        + [f"reset-light-{s}-429-known.png" for s in ("default", "font200")]
        + [f"reset-light-{s}-mfa-{k}.png" for s in ("default", "font200") for k in ("totp", "passkey")]) # #436 T2, passkeys

    def test_all_thirty_reset_captures_are_accepted(self):
        self.results(5)
        files = [Path(name) for name in self.ALL_RESET]
        self.assertEqual(30, len(files)); self.assertEqual(30, len(set(self.ALL_RESET)))
        self.reset_files(files)
        self.assertEqual(5, runner.main()); self.assert_once()
        for path in files: self.copy.assert_any_call(path, runner.RESET_DESTINATION / path.name)
        self.assertEqual(31, self.copy.call_count)

    def test_excess_ambiguous_or_foreign_reset_output_is_rejected_before_copy(self):
        self.results(0)
        for files in ([Path(f"reset-light-default-form-{n}.png") for n in range(27)],
            [Path(name) for name in self.ALL_RESET] + [Path("reset-light-default-form-extra.png")],
            # #476: the 429 frames are light only, and only the known form is captured.
            [Path("reset-dark-default-429-known.png")], [Path("reset-light-default-429-unknown.png")],
            # #436 T2: the authenticator view is light only.
            [Path("reset-dark-default-mfa-totp.png")], [Path("reset-light-default-mfa-totp-switched.png")],
            [Path("a/reset-dark-default-mfa.png"), Path("b/reset-dark-default-mfa.png")],
            [Path("reset-dark-default-key.png")], [Path("other.png")]):
            self.copy.reset_mock(); self.mkdir.reset_mock(); self.reset_files(files)
            self.assertEqual(0, runner.main())
            self.assertEqual(1, self.copy.call_count); self.mkdir.assert_called_once()

    def report_files(self, files):
        self.glob.side_effect = lambda pattern: (iter(files) if pattern == "ccm-report-presentation/*"
            else [Path("capture.png")] if pattern == "ccm-completion-presentation/*.png" else iter([]))

    def test_report_captures_are_copied_and_keep_the_original_status(self):
        self.results(5)
        files = [Path("report-light-default-form-room.png"), Path("report-light-font200-form-room-end.png"),
            Path("report-dark-default-sent-sheet-room.png"), Path("report-light-font200-busy.png"),
            Path("report-light-font200-diag-landscape-stepup.png"), Path("report-light-font200-diag-landscape-form-end.png"),
            Path("report-light-font200-diag-landscape-unknown.png"), Path("report-light-font200-landscape-short-ime.png"),
            Path("report-light-font150-hide-end.png"), Path("report-light-font140-hide-end.png")]
        self.report_files(files)
        self.assertEqual(5, runner.main()); self.assert_once()
        for path in files: self.copy.assert_any_call(path, runner.REPORT_DESTINATION / path.name)
        self.assertEqual(11, self.copy.call_count) # Ten captures and the completion capture.

    def test_excess_ambiguous_or_foreign_report_output_is_rejected_before_copy(self):
        self.results(0)
        for files in ([Path(f"report-light-default-form-room-{n}.png") for n in range(56)],
            [Path("a/report-light-default-review.png"), Path("b/report-light-default-review.png")],
            [Path("report-dark-default-review.png")], [Path("report-light-default-form-room-end.png")], [Path("other.png")]):
            self.copy.reset_mock(); self.mkdir.reset_mock(); self.report_files(files)
            self.assertEqual(0, runner.main())
            self.assertEqual(1, self.copy.call_count); self.mkdir.assert_called_once()

    def person_report_files(self, files):
        self.glob.side_effect = lambda pattern: (iter(files) if pattern == "ccm-person-report-presentation/*"
            else [Path("capture.png")] if pattern == "ccm-completion-presentation/*.png" else iter([]))

    def test_person_report_captures_are_copied_and_keep_the_original_status(self):
        self.results(5)
        files = [Path("report-person-light-default-card-entry.png"), Path("report-person-light-font200-form-longname.png"),
            Path("report-person-dark-default-sheet-dm.png"), Path("report-person-light-default-picture-gone.png"),
            Path("report-person-light-font200-form-room-landscape-end.png"), Path("report-person-dark-default-didnotarrive-notice.png"),
            Path("report-person-light-font200-card-reported-end.png")]
        self.person_report_files(files)
        self.assertEqual(5, runner.main()); self.assert_once()
        for path in files: self.copy.assert_any_call(path, runner.PERSON_REPORT_DESTINATION / path.name)
        self.assertEqual(8, self.copy.call_count) # Seven captures and the completion capture.

    def test_excess_ambiguous_or_foreign_person_report_output_is_rejected_before_copy(self):
        self.results(0)
        for files in ([Path(f"report-person-light-default-form-room-{n}.png") for n in range(58)],
            [Path("a/report-person-light-default-review.png"), Path("b/report-person-light-default-review.png")],
            # Not taken in these variants: dark review, a default-only shot at 200%, a 200%-only shot at default.
            [Path("report-person-dark-default-review.png")], [Path("report-person-light-font200-sending.png")],
            [Path("report-person-light-default-form-longname.png")], [Path("report-person-light-default-card-entry-end.png")],
            [Path("report-light-default-form-room.png")]):
            self.copy.reset_mock(); self.mkdir.reset_mock(); self.person_report_files(files)
            self.assertEqual(0, runner.main())
            self.assertEqual(1, self.copy.call_count); self.mkdir.assert_called_once()

    def author_files(self, files):
        self.glob.side_effect = lambda pattern: (iter(files) if pattern == "ccm-author-presentation/*"
            else [Path("capture.png")] if pattern == "ccm-completion-presentation/*.png" else iter([]))

    def test_author_captures_are_copied_and_keep_the_original_status(self):
        self.results(5)
        files = [Path("author-edit-room-light-default-unknown.png"), Path("author-edit-room-dark-font200-editing.png"),
            Path("author-edit-room-light-font200-editing-landscape.png"), Path("author-edit-dm-light-default-reviewed.png"),
            Path("author-edit-room-dark-font200-first.png"), Path("author-edit-room-light-font150-reviewed.png")]
        self.author_files(files)
        self.assertEqual(5, runner.main()); self.assert_once()
        for path in files: self.copy.assert_any_call(path, runner.AUTHOR_DESTINATION / path.name)
        self.assertEqual(7, self.copy.call_count) # Six captures and the completion capture.

    def test_excess_ambiguous_or_foreign_author_output_is_rejected_before_copy(self):
        self.results(0)
        for files in ([Path(f"author-edit-room-light-default-unknown-{n}.png") for n in range(20)],
            [Path("a/author-edit-room-light-default-reviewed.png"), Path("b/author-edit-room-light-default-reviewed.png")],
            # Not taken: dark landscape, a DM editing shot.
            [Path("author-edit-room-dark-font200-editing-landscape.png")], [Path("author-edit-dm-light-default-editing.png")],
            [Path("author-edit-room-dark-default-first.png")], [Path("author-edit-room-light-font150-editing.png")],
            [Path("other.png")]):
            self.copy.reset_mock(); self.mkdir.reset_mock(); self.author_files(files)
            self.assertEqual(0, runner.main())
            self.assertEqual(1, self.copy.call_count); self.mkdir.assert_called_once()

    def app_privacy_files(self, files):
        self.glob.side_effect = lambda pattern: (iter(files) if pattern == "ccm-app-privacy-presentation/*"
            else [Path("capture.png")] if pattern == "ccm-completion-presentation/*.png" else iter([]))

    def test_app_privacy_captures_are_copied_and_keep_the_original_status(self):
        self.results(4)
        files = [Path("app-privacy-about-light-default.png"), Path("app-privacy-about-dark-font200.png"),
            Path("app-privacy-guidelines-light-font200.png"), Path("app-privacy-guidelines-plain-light-default.png"),
            Path("app-privacy-welcome-dark-default.png"), Path("app-privacy-choice-light-font200.png"),
            Path("app-privacy-impressum-choice-light-default.png")]
        self.app_privacy_files(files)
        self.assertEqual(4, runner.main()); self.assert_once()
        for path in files: self.copy.assert_any_call(path, runner.APP_PRIVACY_DESTINATION / path.name)
        self.assertEqual(8, self.copy.call_count) # Seven captures and the completion capture.

    def test_excess_ambiguous_or_foreign_app_privacy_output_is_rejected_before_copy(self):
        self.results(0)
        for files in ([Path(f"app-privacy-about-light-default-{n}.png") for n in range(16)],
            [Path("a/app-privacy-choice-light-default.png"), Path("b/app-privacy-choice-light-default.png")],
            # Not taken: a light Welcome, a dark choice, a dark plain guidelines.
            [Path("app-privacy-welcome-light-default.png")], [Path("app-privacy-choice-dark-default.png")],
            [Path("app-privacy-guidelines-plain-dark-default.png")], [Path("app-privacy-impressum-choice-dark-default.png")],
            [Path("other.png")]):
            self.copy.reset_mock(); self.mkdir.reset_mock(); self.app_privacy_files(files)
            self.assertEqual(0, runner.main())
            self.assertEqual(1, self.copy.call_count); self.mkdir.assert_called_once()

    def prefill_files(self, files):
        self.glob.side_effect = lambda pattern: (iter(files) if pattern == "ccm-prefill-presentation/*"
            else [Path("capture.png")] if pattern == "ccm-completion-presentation/*.png" else iter([]))

    def test_prefill_captures_are_copied_and_keep_the_original_status(self):
        self.results(4)
        files = [Path("prefill-step2-light-default.png"), Path("prefill-step2-dark-font200.png"),
            Path("prefill-offer-light-font200.png"), Path("prefill-server-found-light-default.png"),
            Path("prefill-form-light-default.png"), Path("prefill-signed-in-dark-font200.png"),
            Path("prefill-invalid-light-default.png"), Path("prefill-referrer-step2-light-default.png"),
            Path("prefill-referrer-invalid-light-default.png")]
        self.prefill_files(files)
        self.assertEqual(4, runner.main()); self.assert_once()
        for path in files: self.copy.assert_any_call(path, runner.PREFILL_DESTINATION / path.name)
        self.assertEqual(10, self.copy.call_count) # Nine captures and the completion capture.

    def test_excess_ambiguous_or_foreign_prefill_output_is_rejected_before_copy(self):
        self.results(0)
        for files in ([Path(f"prefill-step2-light-default-{n}.png") for n in range(17)],
            [Path("a/prefill-invalid-light-default.png"), Path("b/prefill-invalid-light-default.png")],
            # Not taken: a dark offer, a 200% Server found, a dark invalid line.
            [Path("prefill-offer-dark-default.png")], [Path("prefill-server-found-light-font200.png")],
            [Path("prefill-invalid-dark-default.png")], [Path("prefill-referrer-step2-dark-default.png")], [Path("other.png")]):
            self.copy.reset_mock(); self.mkdir.reset_mock(); self.prefill_files(files)
            self.assertEqual(0, runner.main())
            self.assertEqual(1, self.copy.call_count); self.mkdir.assert_called_once()

    def rate_mutation_files(self, files):
        self.glob.side_effect = lambda pattern: (iter(files) if pattern == "ccm-rate-mutation-presentation/*"
            else [Path("capture.png")] if pattern == "ccm-completion-presentation/*.png" else iter([]))

    def test_rate_mutation_captures_are_copied_and_keep_the_original_status(self):
        self.results(4)
        files = [Path("rate-mutation-edit-light-default.png"), Path("rate-mutation-edit-opened-dark-font200.png"),
            Path("rate-mutation-delete-light-default.png"), Path("rate-mutation-reactions-dark-default.png"),
            Path("rate-mutation-traversal.txt"), Path("rate-mutation-edit-light-font200-landscape-ime.png")]
        self.rate_mutation_files(files)
        self.assertEqual(4, runner.main()); self.assert_once()
        for path in files: self.copy.assert_any_call(path, runner.RATE_MUTATION_DESTINATION / path.name)
        self.assertEqual(7, self.copy.call_count) # Five captures, the traversal record and the completion capture.

    def test_excess_ambiguous_or_foreign_rate_mutation_output_is_rejected_before_copy(self):
        self.results(0)
        for files in ([Path(f"rate-mutation-edit-light-default-{n}.png") for n in range(19)],
            [Path("a/rate-mutation-delete-light-default.png"), Path("b/rate-mutation-delete-light-default.png")],
            # Not taken: a dark delete, a 200% delete.
            [Path("rate-mutation-delete-dark-default.png")], [Path("rate-mutation-delete-light-font200.png")], [Path("other.png")]):
            self.copy.reset_mock(); self.mkdir.reset_mock(); self.rate_mutation_files(files)
            self.assertEqual(0, runner.main())
            self.assertEqual(1, self.copy.call_count); self.mkdir.assert_called_once()

    def rate_files(self, files):
        self.glob.side_effect = lambda pattern: (iter(files) if pattern == "ccm-rate-presentation/*"
            else [Path("capture.png")] if pattern == "ccm-completion-presentation/*.png" else iter([]))

    def test_rate_captures_are_copied_and_keep_the_original_status(self):
        self.results(4)
        files = [Path("rate-room-send-light-default.png"), Path("rate-dm-send-dark-font200.png"),
            Path("rate-room-send-light-font200-landscape-ime.png"), Path("rate-room-ping-light-default.png"),
            Path("rate-room-send-unknown-light-default.png"), Path("rate-room-conversation-light-default.png"),
            Path("rate-room-send-twoline-light-font200-details.png"), Path("rate-room-send-light-font200-landscape-after-tap.png"),
            Path("rate-broadcast-dark-font200.png"), Path("rate-broadcast-unknown-light-default.png"), Path("rate-fit-log.txt"),
            Path("rate-search-messages-light-default.png"), Path("rate-search-people-light-default.png"),
            Path("rate-search-room-light-font200.png")]
        self.rate_files(files)
        self.assertEqual(4, runner.main()); self.assert_once()
        for path in files: self.copy.assert_any_call(path, runner.RATE_DESTINATION / path.name)
        self.assertEqual(15, self.copy.call_count) # Thirteen captures, the fit log and the completion capture.

    def test_excess_ambiguous_or_foreign_rate_output_is_rejected_before_copy(self):
        self.results(0)
        for files in ([Path(f"rate-room-send-light-default-{n}.png") for n in range(33)],
            [Path("a/rate-room-ping-light-default.png"), Path("b/rate-room-ping-light-default.png")],
            # Not taken: a dark ping, a DM landscape shot, a 150% send.
            [Path("rate-room-ping-dark-default.png")], [Path("rate-dm-send-light-font200-landscape-ime.png")],
            [Path("rate-room-send-light-font150.png")], [Path("rate-dm-send-light-font200-details.png")],
            # Not taken: an unknown broadcast in dark.
            [Path("rate-broadcast-unknown-dark-default.png")], [Path("other.png")]):
            self.copy.reset_mock(); self.mkdir.reset_mock(); self.rate_files(files)
            self.assertEqual(0, runner.main())
            self.assertEqual(1, self.copy.call_count); self.mkdir.assert_called_once()

    def auth_files(self, files):
        self.glob.side_effect = lambda pattern: (iter(files) if pattern == "ccm-auth-presentation/*"
            else [Path("capture.png")] if pattern == "ccm-completion-presentation/*.png" else iter([]))

    def test_auth_captures_are_copied_and_keep_the_original_status(self):
        self.results(5)
        files = [Path("auth-light-default-signin-keyboard.png"), Path("auth-dark-font200-create-keyboard.png"),
            Path("auth-light-font200-create-block.png"), Path("auth-dark-default-create-termsprivacy-block.png"),
            Path("auth-light-font200-create-all-block.png"), Path("auth-light-font200-consent-termsprivacy-before-first-tap.png"),
            Path("auth-light-font200-consent-all-before-first-tap.png"), Path("auth-dark-font200-create-refused-username.png"),
            Path("auth-light-default-create-refused-block.png"), Path("auth-invalidated-network-dark-font200.png"),
            Path("auth-invalidated-network-endedrefusal-light-default.png"), Path("auth-invalidated-network-light-font200-actions.png")]
        self.auth_files(files)
        self.assertEqual(5, runner.main()); self.assert_once()
        for path in files: self.copy.assert_any_call(path, runner.AUTH_DESTINATION / path.name)
        self.assertEqual(13, self.copy.call_count)

    # Every capture the auth presentation tests write (34 on main d9baa2f, from its CI artifact) plus #445's 10.
    ALL_AUTH = ([f"auth-{t}-{s}-{k}-keyboard.png" for t in ("light", "dark") for s in ("default", "font200") for k in ("signin", "create")]
        + [f"auth-{t}-font200-create-block.png" for t in ("light", "dark")]
        + [f"auth-light-font200-consent-{c}.png" for c in ("before-first-tap", "after-first-tap", "scrolled-to-create",
            "submitted-find-your-people", "termsprivacy-before-first-tap", "all-before-first-tap")]
        + [f"auth-{t}-{s}-create-termsprivacy-block.png" for t in ("light", "dark") for s in ("default", "font200")]
        + ["auth-light-font200-create-all-block.png"]
        + [f"auth-{t}-{s}-create-refused-username.png" for t in ("light", "dark") for s in ("default", "font200")]
        + [f"auth-light-{s}-create-refused-block.png" for s in ("default", "font200")]
        + [f"auth-invalidated-network-{t}-{s}.png" for t in ("light", "dark") for s in ("default", "font200")]
        + [f"auth-invalidated-network-{t}-font200-actions.png" for t in ("light", "dark")]
        + ["auth-invalidated-network-endedrefusal-light-default.png"]
        + [f"auth-{t}-{s}-register-429-{w}.png" for t in ("light", "dark") for s in ("default", "font200") for w in ("known", "unknown")]
        + [f"auth-light-{s}-register-429-ended.png" for s in ("default", "font200")]
        # #436 T2: the authenticator step and its three light states.
        + [f"auth-{t}-{s}-mfa-{k}.png" for k in ("totp", "passkey") for t in ("light", "dark") for s in ("default", "font200")]
        + [f"auth-light-{s}-mfa-totp-{k}.png" for s in ("default", "font200") for k in ("switched", "invalid", "unavailable")]
        + [f"auth-invalidated-revoked-light-{s}.png" for s in ("default", "font200")])

    def test_all_sixty_auth_captures_are_accepted(self):
        self.results(5)
        files = [Path(name) for name in self.ALL_AUTH]
        self.assertEqual(60, len(files)); self.assertEqual(60, len(set(self.ALL_AUTH)))
        self.auth_files(files)
        self.assertEqual(5, runner.main()); self.assert_once()
        for path in files: self.copy.assert_any_call(path, runner.AUTH_DESTINATION / path.name)
        self.assertEqual(61, self.copy.call_count)

    def test_excess_ambiguous_or_foreign_auth_output_is_rejected_before_copy(self):
        self.results(0)
        for files in ([Path(f"auth-light-default-signin-keyboard-{n}.png") for n in range(11)],
            [Path(name) for name in self.ALL_AUTH] + [Path("auth-light-default-signin-keyboard-extra.png")],
            # #445: the ended frame is light only; no other 429 state is captured.
            [Path("auth-dark-default-register-429-ended.png")], [Path("auth-light-default-register-429-pending.png")],
            [Path("auth-light-default-register-503-known.png")],
            # #436 T2: the three states are light only; no other authenticator state is captured.
            [Path("auth-dark-default-mfa-totp-invalid.png")], [Path("auth-light-default-mfa-totp-expired.png")],
            [Path("a/auth-dark-default-signin-keyboard.png"), Path("b/auth-dark-default-signin-keyboard.png")],
            [Path("auth-dark-default-create-block.png")], [Path("auth-light-default-create-all-block.png")],
            [Path("auth-light-font200-consent-terms-before-first-tap.png")], [Path("other.png")],
            [Path("auth-dark-default-create-refused-block.png")], [Path("auth-light-default-create-refused-password.png")],
            [Path(f"auth-light-default-create-refused-username-{n}.png") for n in range(28)],
            # #430: not taken (the caption ordering is light default only; no other failure kind is captured).
            [Path("auth-invalidated-network-endedrefusal-dark-default.png")], [Path("auth-invalidated-tls-light-default.png")],
            # The actions frame is 2.0 only: at default nothing scrolls.
            [Path("auth-invalidated-network-light-default-actions.png")]):
            self.copy.reset_mock(); self.mkdir.reset_mock(); self.auth_files(files)
            self.assertEqual(0, runner.main())
            self.assertEqual(1, self.copy.call_count); self.mkdir.assert_called_once()

    def rules_files(self, files):
        self.glob.side_effect = lambda pattern: (iter(files) if pattern == "ccm-rules-presentation/*"
            else [Path("capture.png")] if pattern == "ccm-completion-presentation/*.png" else iter([]))

    def test_rules_captures_are_copied_and_keep_the_original_status(self):
        self.results(5)
        files = [Path("rules-light-default-dialog.png"), Path("rules-dark-font200-dialog-expanded.png"),
            Path("rules-light-font200-banner.png"), Path("rules-dark-font200-banner-offline.png"),
            Path("username-dark-font200-taken.png")]
        self.rules_files(files)
        self.assertEqual(5, runner.main()); self.assert_once()
        for path in files: self.copy.assert_any_call(path, runner.RULES_DESTINATION / path.name)
        self.assertEqual(6, self.copy.call_count)

    def test_excess_ambiguous_or_foreign_rules_output_is_rejected_before_copy(self):
        self.results(0)
        for files in ([Path(f"rules-light-default-dialog-{n}.png") for n in range(25)],
            [Path("a/rules-dark-default-dialog.png"), Path("b/rules-dark-default-dialog.png")],
            [Path("rules-dark-default-banner.png")], [Path("other.png")]):
            self.copy.reset_mock(); self.mkdir.reset_mock(); self.rules_files(files)
            self.assertEqual(0, runner.main())
            self.assertEqual(1, self.copy.call_count); self.mkdir.assert_called_once()

    def guidelines_files(self, files):
        self.glob.side_effect = lambda pattern: (iter(files) if pattern == "ccm-guidelines-presentation/*"
            else [Path("capture.png")] if pattern == "ccm-completion-presentation/*.png" else iter([]))

    def test_guidelines_captures_are_copied_and_keep_the_original_status(self):
        self.results(5)
        files = [Path("guidelines-light-default-plain.png"), Path("guidelines-dark-font200-rules-actions.png"),
            Path("guidelines-light-font200-outdated.png"), Path("guidelines-dark-font200-create-dialog.png"),
            Path("guest-dark-font200-question.png"), Path("browser-light-font200-sign-up.png")]
        self.guidelines_files(files)
        self.assertEqual(5, runner.main()); self.assert_once()
        for path in files: self.copy.assert_any_call(path, runner.GUIDELINES_DESTINATION / path.name)
        self.assertEqual(7, self.copy.call_count)

    def test_excess_ambiguous_or_foreign_guidelines_output_is_rejected_before_copy(self):
        self.results(0)
        for files in ([Path(f"guidelines-light-default-plain-{n}.png") for n in range(62)],
            [Path("a/guidelines-dark-default-plain.png"), Path("b/guidelines-dark-default-plain.png")],
            [Path("guidelines-dark-default-create-actions.png")], [Path("guest-dark-default-rooms.png")], [Path("other.png")]):
            self.copy.reset_mock(); self.mkdir.reset_mock(); self.guidelines_files(files)
            self.assertEqual(0, runner.main())
            self.assertEqual(1, self.copy.call_count); self.mkdir.assert_called_once()

    def onboarding_files(self, files):
        self.glob.side_effect = lambda pattern: (iter(files) if pattern == "ccm-onboarding-presentation/*"
            else [Path("capture.png")] if pattern == "ccm-completion-presentation/*.png" else iter([]))

    def test_onboarding_captures_are_copied_and_keep_the_original_status(self):
        self.results(7)
        files = [Path("onboarding-light-default-welcome.png"), Path("onboarding-dark-font200-found.png"),
            Path("onboarding-dark-default-found-termsprivacy.png"), Path("onboarding-light-font200-found-all.png"),
            Path("onboarding-light-default-about.png")]
        self.onboarding_files(files)
        self.assertEqual(7, runner.main()); self.assert_once()
        for path in files: self.copy.assert_any_call(path, runner.ONBOARDING_DESTINATION / path.name)
        self.assertEqual(6, self.copy.call_count)

    def test_excess_ambiguous_or_foreign_onboarding_output_is_rejected_before_copy(self):
        self.results(0)
        for files in ([Path(f"onboarding-light-default-welcome-{n}.png") for n in range(27)],
            [Path("a/onboarding-dark-default-found.png"), Path("b/onboarding-dark-default-found.png")], [Path("other-app.png")]):
            self.copy.reset_mock(); self.mkdir.reset_mock(); self.onboarding_files(files)
            self.assertEqual(0, runner.main())
            self.assertEqual(1, self.copy.call_count); self.mkdir.assert_called_once()

    def nav_files(self, files):
        self.glob.side_effect = lambda pattern: (iter(files) if pattern == "ccm-nav-presentation/*"
            else [Path("capture.png")] if pattern == "ccm-completion-presentation/*.png" else iter([]))

    def test_nav_captures_are_copied_and_keep_the_original_status(self):
        self.results(7)
        files = [Path("nav-light-default.png"), Path("nav-black-default.png")]
        self.nav_files(files)
        self.assertEqual(7, runner.main()); self.assert_once()
        for path in files: self.copy.assert_any_call(path, runner.NAV_DESTINATION / path.name)
        self.assertEqual(3, self.copy.call_count)

    def test_excess_ambiguous_or_foreign_nav_output_is_rejected_before_copy(self):
        self.results(0)
        for files in ([Path(f"nav-light-default-{n}.png") for n in range(6)],
            [Path("a/nav-dark-default.png"), Path("b/nav-dark-default.png")], [Path("other-app.png")]):
            self.copy.reset_mock(); self.mkdir.reset_mock(); self.nav_files(files)
            self.assertEqual(0, runner.main())
            self.assertEqual(1, self.copy.call_count); self.mkdir.assert_called_once()

    def transfer_files(self, files):
        self.glob.side_effect = lambda pattern: (iter(files) if pattern == "ccm-transfer-presentation/*"
            else [Path("capture.png")] if pattern == "ccm-completion-presentation/*.png" else iter([]))

    def test_transfer_captures_are_copied_and_keep_the_original_status(self):
        self.results(7)
        files = [Path("transfer-light-default-row.png"), Path("transfer-dark-font200-success.png")]
        self.transfer_files(files)
        self.assertEqual(7, runner.main()); self.assert_once()
        for path in files: self.copy.assert_any_call(path, runner.TRANSFER_DESTINATION / path.name)
        self.assertEqual(3, self.copy.call_count)

    def test_excess_ambiguous_or_foreign_transfer_output_is_rejected_before_copy(self):
        self.results(0)
        for files in ([Path(f"transfer-light-default-row-{n}.png") for n in range(25)],
            [Path("a/transfer-dark-default-row.png"), Path("b/transfer-dark-default-row.png")], [Path("other-app.png")]):
            self.copy.reset_mock(); self.mkdir.reset_mock(); self.transfer_files(files)
            self.assertEqual(0, runner.main())
            self.assertEqual(1, self.copy.call_count); self.mkdir.assert_called_once()

    def search_files(self, files):
        self.glob.side_effect = lambda pattern: (iter(files) if pattern == "ccm-search-presentation/*"
            else [Path("capture.png")] if pattern == "ccm-completion-presentation/*.png" else iter([]))

    def test_search_captures_are_copied_and_keep_the_original_status(self):
        self.results(7)
        files = [Path("search-light-default-results.png"), Path("search-dark-font200-results.png")]
        self.search_files(files)
        self.assertEqual(7, runner.main()); self.assert_once()
        for path in files: self.copy.assert_any_call(path, runner.SEARCH_DESTINATION / path.name)
        self.assertEqual(3, self.copy.call_count)

    def test_excess_ambiguous_or_foreign_search_output_is_rejected_before_copy(self):
        self.results(0)
        for files in ([Path(f"search-light-default-results-{n}.png") for n in range(9)],
            [Path("a/search-dark-default-results.png"), Path("b/search-dark-default-results.png")], [Path("other-app.png")]):
            self.copy.reset_mock(); self.mkdir.reset_mock(); self.search_files(files)
            self.assertEqual(0, runner.main())
            self.assertEqual(1, self.copy.call_count); self.mkdir.assert_called_once()

    def test_all_eight_search_captures_are_accepted(self):
        # #442 (h): the result rows and the plain still-connecting line, light and dark at default and 2.0.
        files = [Path(f"search-{t}-{s}-{c}.png") for t in ("light", "dark") for s in ("default", "font200")
            for c in ("results", "notready")]
        self.results(0); self.search_files(files)
        self.assertEqual(0, runner.main())
        self.assertEqual(9, self.copy.call_count)

    def status_files(self, files):
        self.glob.side_effect = lambda pattern: (iter(files) if pattern == "ccm-status-presentation/*"
            else [Path("capture.png")] if pattern == "ccm-completion-presentation/*.png" else iter([]))

    def test_status_captures_are_copied_and_keep_the_original_status(self):
        self.results(7)
        files = [Path("status-light-default-offline.png"), Path("status-dark-font200-rate-unknown.png"),
            Path("status-dark-default-details.png"), Path("status-light-default-refusal-not-ready-plain.png"),
            Path("status-dark-font200-refusal-export-not-ready.png"), Path("status-light-font200-refusal-not-ready-dialog.png")]
        self.status_files(files)
        self.assertEqual(7, runner.main()); self.assert_once()
        for path in files: self.copy.assert_any_call(path, runner.STATUS_DESTINATION / path.name)
        self.assertEqual(7, self.copy.call_count)

    def test_all_seventy_four_status_captures_are_accepted(self):
        # #442: 2 themes x 2 sizes x 18 rows, plus the default Details placement per theme.
        rows = ["storage", "offline", "tls", "incompatible", "stopped", "refresh", "rate", "rate-unknown", "offline-edge",
            "waiting-room", "waiting-dm", "refusal-refresh", "refusal-refresh-short", "refusal-storage",
            "refusal-dialog-short", "refusal-not-ready-plain", "refusal-export-not-ready", "refusal-not-ready-dialog"]
        files = [Path(f"status-{theme}-{size}-{row}.png") for theme in ("light", "dark")
            for size in ("default", "font200") for row in rows] + [Path(f"status-{t}-default-details.png") for t in ("light", "dark")]
        self.assertEqual(74, len(files))
        self.results(0); self.status_files(files)
        self.assertEqual(0, runner.main())
        self.assertEqual(75, self.copy.call_count)

    def test_excess_ambiguous_or_foreign_status_output_is_rejected_before_copy(self):
        self.results(0)
        for files in ([Path(f"status-light-default-offline-{n}.png") for n in range(47)],
            [Path("status-light-font200-details.png")], [Path("other-app.png")]):
            self.copy.reset_mock(); self.mkdir.reset_mock(); self.status_files(files)
            self.assertEqual(0, runner.main())
            self.assertEqual(1, self.copy.call_count); self.mkdir.assert_called_once()


if __name__ == "__main__":
    unittest.main()
