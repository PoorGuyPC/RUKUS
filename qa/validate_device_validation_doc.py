#!/usr/bin/env python3
"""Contract: docs/DEVICE_VALIDATION.md must stay in sync with the code it validates.

Checks that the Executor V1 device-validation runbook
- covers every issue #7 exit criterion (lanes L1-L5, exit conditions X1-X3) with a section marker
  and at least one results-table row,
- pins one exact 40-hex commit and a numeric run id,
- names the artifacts that .github/workflows/android.yml actually uploads,
- lists every provenance key that the workflow's "Record exact APK provenance" step writes,
- uses the instrumentation runner that qa/run-device-smoke.sh uses by default,
- states the applicationId, versionName and versionCode from app/build.gradle.kts,
- mentions every command form CommandParser accepts and every AgentAction type.

Standard library only; run from the repository root (CI does).
"""
from __future__ import annotations

import re
import sys
from pathlib import Path

DOC = Path("docs/DEVICE_VALIDATION.md")
WORKFLOW = Path(".github/workflows/android.yml")
SMOKE_RUNNER = Path("qa/run-device-smoke.sh")
GRADLE = Path("app/build.gradle.kts")
PARSER = Path("app/src/main/java/com/ruckus/agent/core/CommandParser.kt")
ACTIONS = Path("app/src/main/java/com/ruckus/agent/core/AgentAction.kt")

# Issue #7: five worker lanes plus the three-part exit condition.
CRITERIA = ("L1", "L2", "L3", "L4", "L5", "X1", "X2", "X3")


def _read(root: Path, rel: Path) -> str:
    path = root / rel
    if not path.is_file():
        raise FileNotFoundError(f"missing required file: {rel}")
    return path.read_text(encoding="utf-8")


def uploaded_artifacts(workflow: str) -> list[str]:
    """Names of artifacts a successful run uploads (failure-only diagnostics are skipped)."""
    names = []
    for step in re.split(r"\n(?=\s*- (?:name|uses):)", workflow):
        if "actions/upload-artifact@" not in step or re.search(r"^\s*if:\s*failure\(\)", step, re.M):
            continue
        match = re.search(r"^\s*name:\s*(\S+)\s*$", step.split("with:", 1)[-1], re.M)
        if match:
            names.append(match.group(1))
    return names


def provenance_keys(workflow: str) -> list[str]:
    match = re.search(r"name:\s*Record exact APK provenance(.*?)(?:\n\s*- (?:name|uses):|\Z)", workflow, re.S)
    if not match:
        return []
    return re.findall(r'echo\s+"([a-z_]+)=', match.group(1))


def default_runner(runner_script: str) -> str | None:
    match = re.search(r'INSTRUMENTATION_RUNNER:-([^}"]+)\}', runner_script)
    return match.group(1) if match else None


def gradle_value(gradle: str, key: str) -> str | None:
    match = re.search(rf'\b{key}\s*=\s*"?([^"\s;]+)"?', gradle)
    return match.group(1) if match else None


def parser_command_forms(parser: str) -> list[str]:
    forms = re.findall(r'q\s*==\s*"([^"]+)"', parser)
    forms += re.findall(r'q\.startsWith\("([^"]+)"\)', parser)
    forms += re.findall(r'const val OPEN_PACKAGE_(?:PREFIX|COMMAND)\s*=\s*"([^"]+)"', parser)
    return sorted({form.strip() for form in forms if form.strip()})


def action_types(actions: str) -> list[str]:
    return re.findall(r"^\s*data (?:class|object)\s+(\w+)", actions, re.M)


def validate(root: Path) -> list[str]:
    errors: list[str] = []
    doc = _read(root, DOC)
    workflow = _read(root, WORKFLOW)
    runner_script = _read(root, SMOKE_RUNNER)
    gradle = _read(root, GRADLE)
    parser = _read(root, PARSER)
    actions = _read(root, ACTIONS)

    for criterion in CRITERIA:
        if f"[{criterion}]" not in doc:
            errors.append(f"exit criterion {criterion} has no section marker [{criterion}]")
        if not re.search(rf"^\|\s*{criterion}-\d+\s*\|", doc, re.M):
            errors.append(f"exit criterion {criterion} has no results-table row ({criterion}-NN)")

    shas = set(re.findall(r"\b[0-9a-f]{40}\b", doc))
    # SHA-256 hashes are 64 hex chars and do not match the 40-char word boundary pattern.
    if len(shas) != 1:
        errors.append(f"doc must pin exactly one 40-hex commit sha, found {sorted(shas) or 'none'}")
    else:
        sha = next(iter(shas))
        if f"commit={sha}" not in doc:
            errors.append("doc must show the expected provenance line commit=<pinned sha>")
    run_ids = set(re.findall(r"actions/runs/(\d+)", doc))
    if len(run_ids) != 1:
        errors.append(f"doc must link exactly one Actions run, found {sorted(run_ids) or 'none'}")
    elif f"run_id={next(iter(run_ids))}" not in doc:
        errors.append("doc must show the expected provenance line run_id=<linked run>")

    artifacts = uploaded_artifacts(workflow)
    if not artifacts:
        errors.append(f"no upload-artifact names found in {WORKFLOW}")
    for name in artifacts:
        if name not in doc:
            errors.append(f"artifact uploaded by {WORKFLOW} not described in doc: {name}")

    keys = provenance_keys(workflow)
    if not keys:
        errors.append(f"'Record exact APK provenance' step with echo key=... lines not found in {WORKFLOW}")
    for key in keys:
        if f"{key}=" not in doc:
            errors.append(f"provenance key written by the workflow not covered in doc: {key}=")

    runner = default_runner(runner_script)
    if not runner:
        errors.append(f"default INSTRUMENTATION_RUNNER not found in {SMOKE_RUNNER}")
    elif runner not in doc:
        errors.append(f"doc does not use the smoke runner's instrumentation runner: {runner}")

    for key in ("applicationId", "versionName", "versionCode"):
        value = gradle_value(gradle, key)
        if not value:
            errors.append(f"{key} not found in {GRADLE}")
        elif f"`{value}`" not in doc:
            errors.append(f"doc is stale: {key} in {GRADLE} is {value!r}; refresh the runbook for the new head")

    forms = parser_command_forms(parser)
    if not forms:
        errors.append(f"no command forms found in {PARSER}")
    for form in forms:
        if f"`{form}" not in doc:
            errors.append(f"CommandParser command form not covered in doc: `{form}`")

    types = action_types(actions)
    if not types:
        errors.append(f"no AgentAction types found in {ACTIONS}")
    for action_type in types:
        if f"`{action_type}`" not in doc:
            errors.append(f"AgentAction type not covered in doc: `{action_type}`")

    return errors


def main(argv: list[str]) -> int:
    root = Path(argv[1]) if len(argv) > 1 else Path(".")
    try:
        errors = validate(root)
    except FileNotFoundError as exc:
        print(exc, file=sys.stderr)
        return 1
    if errors:
        print("Device validation runbook contract: FAIL", file=sys.stderr)
        for error in errors:
            print(f"- {error}", file=sys.stderr)
        return 1
    print(f"Device validation runbook contract: PASS ({DOC})")
    return 0


if __name__ == "__main__":
    raise SystemExit(main(sys.argv))
