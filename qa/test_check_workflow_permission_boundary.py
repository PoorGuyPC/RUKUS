#!/usr/bin/env python3

import tempfile
import textwrap
import unittest
from pathlib import Path

import check_workflow_permission_boundary as boundary

REPO_WORKFLOWS = Path(__file__).resolve().parent.parent / ".github" / "workflows"


class WorkflowPermissionBoundaryTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name)

    def tearDown(self):
        self.tmp.cleanup()

    def errors_for(self, body: str) -> list[str]:
        path = self.root / "wf.yml"
        path.write_text(textwrap.dedent(body).lstrip(), encoding="utf-8")
        return boundary.check(path)

    def test_read_only_top_level_block_passes(self):
        self.assertEqual([], self.errors_for("""
            on: push
            permissions:
              contents: read
            jobs:
              a:
                runs-on: ubuntu-latest
        """))

    def test_empty_and_inline_read_only_pass(self):
        self.assertEqual([], self.errors_for("on: push\npermissions: {}\njobs: {}\n"))
        self.assertEqual([], self.errors_for("on: push\npermissions: { contents: read, actions: none }\n"))

    def test_missing_top_level_permissions_fails(self):
        errors = self.errors_for("""
            on: push
            jobs:
              a:
                permissions:
                  contents: read
        """)
        self.assertTrue(any("missing top-level permissions" in e for e in errors), errors)

    def test_wildcards_fail_at_any_level(self):
        self.assertTrue(self.errors_for("on: push\npermissions: write-all\n"))
        self.assertTrue(self.errors_for("on: push\npermissions: read-all\n"))
        errors = self.errors_for("""
            on: push
            permissions:
              contents: read
            jobs:
              a:
                permissions: write-all
        """)
        self.assertTrue(any("wildcard" in e for e in errors), errors)

    def test_write_scope_fails_in_block_inline_and_job_level(self):
        self.assertTrue(self.errors_for("on: push\npermissions:\n  contents: write\n"))
        self.assertTrue(self.errors_for("on: push\npermissions: { pull-requests: write }\n"))
        errors = self.errors_for("""
            on: push
            permissions:
              contents: read
            jobs:
              a:
                permissions:
                  # comment lines are skipped
                  id-token: write
                runs-on: ubuntu-latest
        """)
        self.assertTrue(any("'id-token: write'" in e for e in errors), errors)

    def test_allowlisted_write_scope_passes(self):
        original = boundary.WRITE_ALLOWLIST
        boundary.WRITE_ALLOWLIST = frozenset({("wf.yml", "contents")})
        try:
            self.assertEqual([], self.errors_for("on: push\npermissions:\n  contents: write\n"))
        finally:
            boundary.WRITE_ALLOWLIST = original

    def test_unknown_level_fails(self):
        self.assertTrue(self.errors_for("on: push\npermissions:\n  contents: read-write\n"))

    def test_multiline_flow_mapping_fails_closed(self):
        errors = self.errors_for("on: push\npermissions: {\n  contents: write\n}\n")
        self.assertTrue(any("one line" in e for e in errors), errors)

    def test_quoted_scopes_and_levels_are_checked(self):
        self.assertTrue(self.errors_for('on: push\npermissions: { "contents": "write" }\n'))
        self.assertTrue(self.errors_for("on: push\npermissions: {contents: 'write'}\n"))
        self.assertTrue(self.errors_for('on: push\npermissions:\n  "contents": write\n'))
        self.assertEqual([], self.errors_for("on: push\npermissions:\n  'contents': 'read'  # ok\n"))
        self.assertEqual([], self.errors_for('on: push\npermissions: { "contents": read, }\n'))

    def test_quoted_permissions_key_is_checked(self):
        errors = self.errors_for("""
            on: push
            permissions: {}
            jobs:
              a:
                'permissions': write-all
        """)
        self.assertTrue(any("wildcard" in e for e in errors), errors)
        self.assertEqual([], self.errors_for('on: push\n"permissions":\n  contents: read\n'))

    def test_unreadable_values_fail_closed(self):
        self.assertTrue(self.errors_for("on: push\npermissions: &p\n  contents: read\n"))
        self.assertTrue(self.errors_for("on: push\npermissions: {contents: read} extra\n"))
        self.assertTrue(self.errors_for("on: push\npermissions: {contents: {nested: write}}\n"))

    def test_bare_null_permissions_fail_closed(self):
        errors = self.errors_for("on: push\npermissions:\njobs:\n  a:\n    runs-on: ubuntu-latest\n")
        self.assertTrue(any("empty permissions value" in e for e in errors), errors)
        self.assertTrue(self.errors_for("on: push\npermissions: ''\n"))
        errors = self.errors_for("""
            on: push
            permissions: {}
            jobs:
              a:
                permissions:
                runs-on: ubuntu-latest
        """)
        self.assertTrue(any("empty permissions value" in e for e in errors), errors)

    def test_empty_workflow_dir_fails(self):
        self.assertEqual(1, boundary.main(["prog", str(self.root)]))

    def test_repository_workflows_pass(self):
        self.assertEqual(0, boundary.main(["prog", str(REPO_WORKFLOWS)]))


if __name__ == "__main__":
    unittest.main()
