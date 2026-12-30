#!/usr/bin/env python3
"""Static guard: every GitHub Actions workflow declares least-privilege token permissions.

Rules (stdlib only, no YAML dependency):
  * each workflow has a top-level ``permissions:`` key, so the GITHUB_TOKEN never falls back to the
    repository default (which may be read/write);
  * no ``write-all`` / ``read-all`` wildcard, at workflow or job level;
  * no scope is granted ``write`` unless the (workflow file, scope) pair is listed in WRITE_ALLOWLIST.
"""
from __future__ import annotations

import re
import sys
from pathlib import Path

# (workflow file name, scope) pairs that may hold write access. Keep empty unless a reviewed workflow needs it.
WRITE_ALLOWLIST: frozenset[tuple[str, str]] = frozenset()

_PERMISSIONS_RE = re.compile(r"^(?P<indent>\s*)permissions\s*:\s*(?P<value>.*?)\s*(?:#.*)?$")
_ENTRY_RE = re.compile(r"^\s*(?P<scope>[A-Za-z][\w-]*)\s*:\s*(?P<level>[\w-]+)\s*(?:#.*)?$")
_FLOW_ENTRY_RE = re.compile(r"(?P<scope>[A-Za-z][\w-]*)\s*:\s*(?P<level>[\w-]+)")


def _indent(line: str) -> int:
    return len(line) - len(line.lstrip(" "))


def _is_blank_or_comment(line: str) -> bool:
    stripped = line.strip()
    return not stripped or stripped.startswith("#")


def check(path: Path) -> list[str]:
    lines = path.read_text(encoding="utf-8").splitlines()
    errors: list[str] = []
    has_top_level = False

    for index, line in enumerate(lines):
        match = _PERMISSIONS_RE.match(line)
        if not match:
            continue
        indent = len(match.group("indent"))
        where = f"{path}:{index + 1}"
        if indent == 0:
            has_top_level = True
        value = match.group("value").strip("'\"")

        grants: list[tuple[str, str]] = []
        if value in ("write-all", "read-all"):
            errors.append(f"{where}: wildcard permissions '{value}' are forbidden")
            continue
        if value.startswith("{"):
            grants = [(m.group("scope"), m.group("level")) for m in _FLOW_ENTRY_RE.finditer(value)]
        elif value:
            errors.append(f"{where}: unrecognised permissions value '{value}'")
            continue
        else:
            for child in lines[index + 1:]:
                if _is_blank_or_comment(child):
                    continue
                if _indent(child) <= indent:
                    break
                entry = _ENTRY_RE.match(child)
                if entry:
                    grants.append((entry.group("scope"), entry.group("level")))
                else:
                    errors.append(f"{where}: unparseable permissions entry '{child.strip()}'")

        for scope, level in grants:
            if level not in ("read", "none", "write"):
                errors.append(f"{where}: unknown permission level '{scope}: {level}'")
            elif level == "write" and (path.name, scope) not in WRITE_ALLOWLIST:
                errors.append(f"{where}: '{scope}: write' is not allowlisted")

    if not has_top_level:
        errors.insert(0, f"{path}: missing top-level permissions block")
    return errors


def workflow_files(root: Path) -> list[Path]:
    return sorted({*root.glob("*.yml"), *root.glob("*.yaml")})


def main(argv: list[str]) -> int:
    root = Path(argv[1]) if len(argv) > 1 else Path(".github/workflows")
    files = workflow_files(root)
    if not files:
        print(f"workflow permission boundary: no workflows found under {root}", file=sys.stderr)
        return 1
    errors = [error for path in files for error in check(path)]
    if errors:
        print("\n".join(errors), file=sys.stderr)
        return 1
    print(f"workflow permission boundary: PASS ({len(files)} workflows)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv))
