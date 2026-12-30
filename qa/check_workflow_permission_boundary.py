#!/usr/bin/env python3
"""Static guard: every GitHub Actions workflow declares least-privilege token permissions.

Rules (stdlib only, no YAML dependency):
  * each workflow has a top-level ``permissions:`` key, so the GITHUB_TOKEN never falls back to the
    repository default (which may be read/write);
  * no ``write-all`` / ``read-all`` wildcard, at workflow or job level;
  * no scope is granted ``write`` unless the (workflow file, scope) pair is listed in WRITE_ALLOWLIST.

This is a line scanner, not a YAML parser, so it fails closed: any ``permissions`` value it cannot read
(multi-line flow mapping, anchors/aliases, nested values, an empty value) is an error. A line inside a ``run: |`` block
that looks like a ``permissions:`` key is also checked, which can only cause a false failure.
"""
from __future__ import annotations

import re
import sys
from pathlib import Path

# (workflow file name, scope) pairs that may hold write access. Keep empty unless a reviewed workflow needs it.
WRITE_ALLOWLIST: frozenset[tuple[str, str]] = frozenset()

# The key may be bare or quoted ('permissions' / "permissions"); YAML accepts all three.
_PERMISSIONS_RE = re.compile(r"""^(?P<indent>\s*)(?P<q>["']?)permissions(?P=q)\s*:(?P<rest>.*)$""")
# One `scope: level` pair; scope and level may each be bare or quoted.
_PAIR_RE = re.compile(
    r"""^(?P<sq>["']?)(?P<scope>[A-Za-z][\w-]*)(?P=sq)\s*:\s*(?P<lq>["']?)(?P<level>[\w-]+)(?P=lq)$"""
)
_COMMENT_RE = re.compile(r"(?:^|\s)#.*$")


def _strip_comment(text: str) -> str:
    return _COMMENT_RE.sub("", text).strip()


def _unquote(text: str) -> str:
    if len(text) >= 2 and text[0] == text[-1] and text[0] in "'\"":
        return text[1:-1]
    return text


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
        value = _unquote(_strip_comment(match.group("rest")))

        grants: list[tuple[str, str]] = []
        if value in ("write-all", "read-all"):
            errors.append(f"{where}: wildcard permissions '{value}' are forbidden")
            continue
        if value.startswith("{"):
            # Inline flow mapping. Only single-line, flat `{ scope: level, ... }` is accepted; anything
            # else (multi-line flow, nesting, tags, aliases) fails closed instead of being skipped.
            if not value.endswith("}"):
                errors.append(f"{where}: permissions flow mapping must open and close on one line")
                continue
            for item in value[1:-1].split(","):
                item = item.strip()
                if not item:
                    continue
                pair = _PAIR_RE.match(item)
                if pair:
                    grants.append((pair.group("scope"), pair.group("level")))
                else:
                    errors.append(f"{where}: unparseable permissions entry '{item}'")
        elif value:
            errors.append(f"{where}: unrecognised permissions value '{value}'")
            continue
        else:
            children = 0
            for child in lines[index + 1:]:
                if _is_blank_or_comment(child):
                    continue
                if _indent(child) <= indent:
                    break
                children += 1
                pair = _PAIR_RE.match(_strip_comment(child))
                if pair:
                    grants.append((pair.group("scope"), pair.group("level")))
                else:
                    errors.append(f"{where}: unparseable permissions entry '{child.strip()}'")
            if not children:
                # A bare `permissions:` (or `permissions: ''`) is null/empty, not `{}`; don't assume
                # GitHub treats it as "no access". Require an explicit `{}` or scope list.
                errors.append(f"{where}: empty permissions value; use '{{}}' to grant nothing")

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
