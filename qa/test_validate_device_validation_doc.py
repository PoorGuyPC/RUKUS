#!/usr/bin/env python3
import shutil
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

from validate_device_validation_doc import (  # noqa: E402
    ACTIONS,
    DOC,
    GRADLE,
    PARSER,
    SMOKE_RUNNER,
    WORKFLOW,
    uploaded_artifacts,
    validate,
)

REPO = Path(__file__).resolve().parent.parent
INPUTS = (DOC, WORKFLOW, SMOKE_RUNNER, GRADLE, PARSER, ACTIONS)


class DeviceValidationDocContractTest(unittest.TestCase):
    def setUp(self):
        self._tmp = tempfile.TemporaryDirectory()
        self.root = Path(self._tmp.name)
        for rel in INPUTS:
            target = self.root / rel
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(REPO / rel, target)

    def tearDown(self):
        self._tmp.cleanup()

    def edit(self, rel, old, new):
        path = self.root / rel
        text = path.read_text(encoding="utf-8")
        self.assertIn(old, text, f"fixture drifted: {old!r} not in {rel}")
        path.write_text(text.replace(old, new), encoding="utf-8")

    def assertRejected(self, fragment):
        errors = validate(self.root)
        self.assertTrue(any(fragment in error for error in errors), f"{fragment!r} not in {errors}")

    def test_repository_doc_passes(self):
        self.assertEqual([], validate(self.root))

    def test_missing_exit_criterion_row_is_rejected(self):
        self.edit(DOC, "| L3-01 |", "| LX-01 |")
        self.edit(DOC, "| L3-02 |", "| LX-02 |")
        self.edit(DOC, "| L3-03 |", "| LX-03 |")
        self.edit(DOC, "| L3-04 |", "| LX-04 |")
        self.edit(DOC, "| L3-05 |", "| LX-05 |")
        self.edit(DOC, "| L3-06 |", "| LX-06 |")
        self.assertRejected("exit criterion L3 has no results-table row")

    def test_missing_section_marker_is_rejected(self):
        self.edit(DOC, "[L4]", "[lane four]")
        self.assertRejected("exit criterion L4 has no section marker")

    def test_new_parser_command_must_be_documented(self):
        self.edit(PARSER, 'q == "go home"', 'q == "go launcher" || q == "go home"')
        self.assertRejected("command form not covered in doc: `go launcher`")

    def test_new_action_type_must_be_documented(self):
        self.edit(ACTIONS, "data object Home : AgentAction", "data object Home : AgentAction\n    data object Recents : AgentAction")
        self.assertRejected("AgentAction type not covered in doc: `Recents`")

    def test_runner_drift_is_rejected(self):
        self.edit(SMOKE_RUNNER, "androidx.test.runner.AndroidJUnitRunner", "com.example.OtherRunner")
        self.assertRejected("instrumentation runner")

    def test_version_bump_marks_doc_stale(self):
        self.edit(GRADLE, 'versionName="0.2.0-executor"', 'versionName="0.3.0"')
        self.assertRejected("doc is stale: versionName")

    def test_renamed_artifact_must_be_documented(self):
        self.edit(WORKFLOW, "name: RUKUS-device-smoke-test", "name: RUKUS-device-smoke-v2")
        self.assertRejected("not described in doc: RUKUS-device-smoke-v2")

    def test_new_provenance_key_must_be_documented(self):
        self.edit(WORKFLOW, 'echo "run_attempt=${GITHUB_RUN_ATTEMPT}"',
                  'echo "run_attempt=${GITHUB_RUN_ATTEMPT}"\n            echo "runner_os=${RUNNER_OS}"')
        self.assertRejected("provenance key written by the workflow not covered in doc: runner_os=")

    def test_second_commit_sha_is_rejected(self):
        self.edit(DOC, "## Exact head under test", "## Exact head under test\n\nAlso 0123456789abcdef0123456789abcdef01234567.")
        self.assertRejected("exactly one 40-hex commit sha")

    def test_failure_only_uploads_are_not_required(self):
        names = uploaded_artifacts((REPO / WORKFLOW).read_text(encoding="utf-8"))
        self.assertIn("RUKUS-executor-debug", names)
        self.assertIn("RUKUS-device-smoke-test", names)
        self.assertNotIn("gradle-debug-unit-test-diagnostics", names)
        self.assertNotIn("android-lint-diagnostics", names)

    def test_missing_doc_is_reported(self):
        (self.root / DOC).unlink()
        with self.assertRaises(FileNotFoundError):
            validate(self.root)


if __name__ == "__main__":
    unittest.main()
