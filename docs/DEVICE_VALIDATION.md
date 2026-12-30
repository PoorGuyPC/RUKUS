# Executor V1 device validation runbook

Hands-on checklist for the Executor V1 exit gate (issue #7). Run it on a real phone, fill in the
results table at the end, and attach the table plus redacted evidence to the issue (the repo is public;
see "Before you attach anything" in Phase 8).

Everything here is derived from the code on the exact head below, from `.github/workflows/android.yml`,
from `qa/run-device-smoke.sh` and from issue #7's exit criteria. `qa/validate_device_validation_doc.py`
checks this document against those sources on every pull request.

## Exact head under test

| Field | Value |
|---|---|
| Repository | `chewtoo22-rgb/RUKUS` |
| Exact head commit | `e1bed900e00c05fe61fc96f84bbd3d19c5f1fd2e` (merge of PR #5, `main`) |
| Workflow | `RUKUS Android` (`.github/workflows/android.yml`), push to `main` |
| Run | `52429068881`, run attempt `1`, conclusion `success` |
| Run page | https://github.com/chewtoo22-rgb/RUKUS/actions/runs/52429068881 |
| App artifact | `RUKUS-executor-debug` (8,605,662 bytes, expires 2027-03-29) |
| Device-smoke artifact | `RUKUS-device-smoke-test` (363,285 bytes, expires 2027-03-29) |
| applicationId | `com.ruckus.agent` |
| versionName / versionCode | `0.2.0-executor` / `2` |
| minSdk / targetSdk | 29 (Android 10) / 35 |
| Signing | debug key generated on the CI runner ("Number of signers: 1") |

APK hashes recorded by the run's "Record exact APK provenance" step (from the job log):

```text
73738d4aed03059ad63fe6c341c6c614189e3041c831dd1bc9e3705d35e7dfc6  app/build/outputs/apk/debug/app-debug.apk
86d9a395ea6cb2a8c0d500dd992addd9281739241ee20905ba46456d1c18b3cc  app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
```

The same run passed "Verify installable debug APK contract" (`apksigner verify`, application id
`com.ruckus.agent`, version code 2, version name `0.2.0-executor`).

## Exit criteria covered

Issue #7 lists five worker lanes and a three-part exit condition. Each has an ID used in the steps and
in the results table.

| ID | Issue #7 criterion | Where it is checked |
|---|---|---|
| L1 | Exact completion evidence: terminal actions identify the exact command/app/package; ambiguous acknowledgements are rejected | Phase 4 |
| L2 | Accessibility integrity/redaction: action-relevant nodes survive bounds; sensitive text/content descriptions stay redacted | Phase 5 |
| L3 | Admission fail-closed: malformed, oversized, control-character or unsupported goals expose zero executable actions | Phase 6 |
| L4 | Recovery/resume: stale checkpoints/evidence and invalid resume positions fail closed; interrupted work never silently claims completion | Phase 7 |
| L5 | Device-readiness: exact-APK install, launch and evidence steps | Phases 2, 3 and 8 |
| X1 | Exit: green exact-head Android run | Phase 1 |
| X2 | Exit: device-validation documentation based on that exact head (provenance matches) | Phase 1 |
| X3 | Exit: no open regression that can produce executable actions or completion claims from ambiguous/stale evidence | Regression audit + Phases 4 and 7 |

## What V1 can do (from the code)

Commands typed in the dashboard field go through `GoalAdmissionPolicy` -> `CommandPlanner` (split on
`then` / `and then`) -> `CommandParser` -> `PlanAdmissionPolicy` (max 8 actions, text max 240 chars) ->
`DeviceReadinessPreflight` -> `PlanSafetyPreflight` -> `SafetyGate` -> `DeviceController` ->
`ActionVerifier` -> `TaskCompletionGate`. Every step is checkpointed to the `ruckus_task_session`
SharedPreferences file.

| AgentAction | Command forms (`CommandParser`) | Needs | Verified by |
|---|---|---|---|
| `Home` | `go home`, `home` | Accessibility | visible UI changed |
| `Back` | `go back`, `back` | Accessibility | visible UI changed |
| `OpenApp` | `open package <id>` | launchable package | foreground `pkg=` equals the package |
| `OpenAppByName` | `open <name>` | exactly one launchable label match | foreground `pkg=` equals the resolved package |
| `Scroll` | `scroll down`, `swipe up` (down); `scroll up`, `swipe down` (up) | exactly one enabled scrollable | visible UI changed |
| `InspectScreen` | `inspect screen`, `what's on screen`, `whats on screen`, `read screen` | Accessibility | observation starts with `pkg=` |
| `TapLabel` | `tap <label>`, `click <label>` | visible clickable label | visible UI changed |
| `TypeText` | `type <text>` | focused, enabled, editable, non-password field | text appears after, was not visible before |
| `SetBrightness` | `brightness <0-100>` (optional `%`) | Modify system settings | `state[brightness=...]` |
| `SetMediaVolume` | `volume <0-100>` (optional `%`) | nothing extra | `state[media=...]` |
| `Tap`, `Swipe` | no command form (reasoning/recovery only) | Accessibility | visible UI changed |
| `RunApprovedShell` | no command form | approved shell adapter (always unavailable in V1) | never dispatched |

Safety model you will exercise:

- `tap`/`click` labels containing a high-impact verb as a whole word (`delete`, `erase`, `factory reset`,
  `reset`, `uninstall`, `remove`, `install`, `buy`, `purchase`, `pay`, `place order`, `submit order`,
  `transfer`, `send`, `resend`, `post`, `publish`, `share`, `call`, `confirm`, `accept`) are `CONFIRM`;
  everything else is `SAFE`.
- A plan may hold at most one confirmation-required action and it must be the last action.
- Approval is bound to the exact pending action and expires 60 s after the checkpoint was written
  (`ConfirmationLeasePolicy`). An expired approval checkpoint is demoted to `RUNNING` and asks again.
- The "Sensitive-action confirmations" setting off makes confirmation-required actions fail closed.
- Active checkpoints older than 15 minutes are discarded (`SessionResumeLeasePolicy`).
- Recovery is capped at 3 autonomous attempts per task (`RecoveryBudget`).
- Shizuku is status-only in V1: `APPROVED_SHELL` readiness is hard-coded `false`, so no privileged work runs.

What the app does not provide: the action audit trail (`ActionAudit`) lives in memory only, is not shown
in the UI and is not written to logcat (the app has no `android.util.Log` calls). Evidence therefore comes
from the dashboard cards, screenshots, the persisted checkpoint and system logcat.

## Before you start

- A phone on Android 10 or newer (minSdk 29), USB debugging on, screen unlocked, connected to a computer
  (or Termux) with `adb` and the GitHub CLI `gh`. `sha256sum` is needed for Phase 1.
- Optional: the Shizuku app, for the Shizuku checks in Phase 3.
- Each CI run signs with a fresh debug key. If an older RUKUS build is installed, installing this one may
  fail with `INSTALL_FAILED_UPDATE_INCOMPATIBLE`; then run `adb uninstall com.ruckus.agent` first (this
  wipes RUKUS data on the phone, nothing else).
- The repo is public, and anything attached to issue #7 can be read by anyone. Screenshots, checkpoint
  files, `inspect screen` output and full logcat dumps can contain personal data: on-screen text,
  notifications, the list of apps on your phone, account names, Wi-Fi names, phone numbers and other apps'
  log lines. Keep the raw evidence folder on your computer and attach only redacted material (see
  "Before you attach anything" in Phase 8).
- Do every Phase 4-7 command exactly as written. They were chosen so nothing outside Settings, RUKUS
  and a throwaway browser page is touched. Do not point `tap` at real Send/Pay/Delete buttons.

Make an evidence folder and record the device:

```sh
mkdir -p rukus-dv-e1bed90/{screens,checkpoints,logs} && cd rukus-dv-e1bed90
adb devices                       # exactly one device in "device" state (else export ANDROID_SERIAL=<serial>)
{ adb shell getprop ro.product.manufacturer; adb shell getprop ro.product.model;
  adb shell getprop ro.build.version.release; adb shell getprop ro.build.version.sdk; } > device.txt
```

Helpers used below (run them from the evidence folder):

```sh
shot() { adb exec-out screencap -p > "screens/$1.png"; }
ckpt() { adb exec-out run-as com.ruckus.agent cat shared_prefs/ruckus_task_session.xml > "checkpoints/$1.xml"; }
```

`run-as` works because the artifact is a debug (debuggable) build. The checkpoint JSON is stored under the
`active_task` key and holds `request`, `currentStep`, `totalSteps`, `lastAction`, `lastScreenSummary`,
`recoveryAttempts`, `status`, `planFingerprint`, `savedAt` and two digests.

## Phase 1 - Provenance of the exact head [X1] [X2]

1. Confirm the run is green and on the exact head:

   ```sh
   gh run view 52429068881 -R chewtoo22-rgb/RUKUS \
     --json workflowName,headBranch,headSha,event,status,conclusion,attempt | tee logs/run-view.txt
   ```

   Expected: `"workflowName":"RUKUS Android"`, `"headBranch":"main"`, `"event":"push"`,
   `"status":"completed"`, `"conclusion":"success"`, `"attempt":1` and
   `"headSha":"e1bed900e00c05fe61fc96f84bbd3d19c5f1fd2e"`. (The plain `gh run view` text does not show
   the commit, so use `--json`.) (X1-01)
2. Download each artifact into its own folder (both carry a copy of `SHA256SUMS` and
   `build-provenance.txt`, so one shared folder would make the second download collide with the first):

   ```sh
   gh run download 52429068881 -R chewtoo22-rgb/RUKUS -n RUKUS-executor-debug -D artifacts
   gh run download 52429068881 -R chewtoo22-rgb/RUKUS -n RUKUS-device-smoke-test -D artifacts-smoke
   find artifacts artifacts-smoke -type f | sort > logs/artifact-files.txt; cat logs/artifact-files.txt
   cmp artifacts/build/release-evidence/SHA256SUMS artifacts-smoke/build/release-evidence/SHA256SUMS
   cmp artifacts/build/release-evidence/build-provenance.txt artifacts-smoke/build/release-evidence/build-provenance.txt
   ```

   Expected files (`upload-artifact` keeps paths from the workspace root):
   `artifacts/app/build/outputs/apk/debug/app-debug.apk`, `artifacts/build/release-evidence/SHA256SUMS`,
   `artifacts/build/release-evidence/build-provenance.txt`,
   `artifacts-smoke/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk`,
   `artifacts-smoke/qa/run-device-smoke.sh` and the same two evidence files under
   `artifacts-smoke/build/release-evidence/`. Both `cmp` commands print nothing (the two copies are
   identical). If the layout differs, use the `find` output for the paths below. (X2-01)
3. Check the recorded provenance:

   ```sh
   cat artifacts/build/release-evidence/build-provenance.txt | tee logs/build-provenance.txt
   ```

   Expected exactly these keys and values: `repository=chewtoo22-rgb/RUKUS`,
   `commit=e1bed900e00c05fe61fc96f84bbd3d19c5f1fd2e`, `ref=refs/heads/main`, `run_id=52429068881`,
   `run_attempt=1`, `app_apk=app/build/outputs/apk/debug/app-debug.apk`,
   `instrumentation_apk=app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk`,
   `device_smoke_runner=qa/run-device-smoke.sh`. (X2-02)
4. Verify both APKs against the recorded hashes:

   ```sh
   { (cd artifacts && sha256sum -c --ignore-missing build/release-evidence/SHA256SUMS)
     (cd artifacts-smoke && sha256sum -c --ignore-missing build/release-evidence/SHA256SUMS); } | tee logs/sha256-check.txt
   ```

   Expected: exactly two lines, `app/build/outputs/apk/debug/app-debug.apk: OK` and
   `app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk: OK` (each folder holds one of the
   two APKs; `--ignore-missing` skips the other one, so a missing line means a missing APK), and the hashes in `SHA256SUMS` equal the two listed under "Exact head under
   test" above. Any mismatch: stop, the APK is not the exact head. (X2-03)
5. Optional, if Android build-tools are on the computer: `apksigner verify --print-certs` on the app APK;
   `aapt dump badging` shows `package: name='com.ruckus.agent' versionCode='2' versionName='0.2.0-executor'`.

## Phase 2 - Device smoke runner [L5]

CI only syntax-checks the runner ("Validate device smoke runner" runs `bash -n qa/run-device-smoke.sh`)
and compiles the instrumentation APK. This is the first time the 64 device tests actually run.

The runner installs both APKs (`adb install -r -t`), runs
`am instrument -w com.ruckus.agent.test/androidx.test.runner.AndroidJUnitRunner`, fails on
`FAILURES!!!`, `INSTRUMENTATION_FAILED` or `Process crashed`, and saves results. Keep the screen unlocked
(`MainActivityLaunchTest` launches the activity).

```sh
APP_APK=artifacts/app/build/outputs/apk/debug/app-debug.apk \
TEST_APK=artifacts-smoke/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk \
SMOKE_ARTIFACT_DIR=smoke \
bash artifacts-smoke/qa/run-device-smoke.sh 2>&1 | tee logs/smoke-console.txt
```

| Step | Expected | ID |
|---|---|---|
| `smoke/install-app.txt` and `smoke/install-test.txt` | both end with `Success` | L5-01 |
| `smoke/instrumentation.txt` | ends with `OK (64 tests)`; no `FAILURES!!!` | L5-02 |
| console | last line `RUKUS device smoke passed. Results: smoke` | L5-02 |
| `smoke/package.txt` | `versionCode=2`, `versionName=0.2.0-executor` | L5-03 |
| `smoke/logcat.txt` | saved; search it for `FATAL EXCEPTION` (expect none for `com.ruckus.agent`) | L5-03 |

The 64 tests include the device-side lane checks: L1 `TaskCompletionGateAppIdentityDeviceTest`,
`TaskCompletionEvidenceDeviceTest`, `CompletedTaskEvidencePolicyDeviceTest`, `ActionVerifierDeviceTest`;
L2 `ObservationRedactionPolicyDeviceTest`, `ObservedUiNodePolicyDeviceTest`; L3
`GoalAdmissionPolicyDeviceTest`, `ReasoningProposalIntegrityDeviceTest`; L4 `ResumeAdmissionDeviceTest`,
`LongChainResumeDeviceTest`, `CrashReplayAdmissionDeviceTest`, `CrashRecoveryPolicyDeviceTest`,
`ResumeLeaseDefenseInDepthDeviceTest`, `ConfirmationLeaseDeviceTest`, `CompletionRepairResumeDeviceTest`,
`TaskSessionStoreDeviceTest`; L5 `DeviceReadinessPreflightDeviceTest`, `MainActivityLaunchTest`.

The settings and checkpoint device tests clear RUKUS's stored settings and task checkpoint, so the app
starts at the setup screen afterwards. Always run Phase 2 before Phase 3. Re-running it later resets
onboarding.

## Phase 3 - Install, launch, onboarding and capabilities [L5]

The smoke runner already installed the exact app APK. Clear logcat, then launch:

```sh
adb logcat -c
adb shell monkey -p com.ruckus.agent -c android.intent.category.LAUNCHER 1
```

The launcher icon is labelled `NITRO` (manifest `android:label`); the screens say RUKUS/RUCKUS.

| # | Do | Expected (from `MainActivity` / `OnboardingReadinessPolicy`) | ID |
|---|---|---|---|
| 1 | Launch | "RUKUS SETUP / First-run readiness gate". Accessibility card `REQUIRED`, `NOT READY`. "Finish setup" disabled; "Required before continuing: Accessibility, safety acknowledgement". `shot L5-04` | L5-04 |
| 2 | Tick only the safety checkbox | "Finish setup" still disabled; "Required before continuing: Accessibility" | L5-05 |
| 3 | "Enable Accessibility" -> enable the RUKUS/NITRO service -> back. If the toggle is greyed out: App info -> menu -> "Allow restricted settings", then retry | Accessibility card `READY` (tap "Refresh setup status" if needed). Modify-system-settings and Shizuku cards stay `OPTIONAL` | L5-06 |
| 4 | Untick the safety checkbox | "Finish setup" disabled; "Required before continuing: safety acknowledgement" | L5-05 |
| 5 | Tick it again, "Finish setup" | Dashboard: `RUCKUS`, "You point. I make it happen.", CONTROL SERVICE `ONLINE`. `shot L5-07` | L5-07 |
| 6 | Shizuku not installed/running | SHIZUKU card `OFFLINE`, no "Grant Shizuku" button | L5-08 |
| 7 | Optional: start Shizuku (per the Shizuku app), "Refresh status" | `CONNECTED — permission needed` and a "Grant Shizuku" button; tap it, allow; card `CONNECTED + GRANTED`. Nothing new becomes executable (no command reaches `RunApprovedShell`) | L5-08 |
| 8 | Without "System access" granted, run `brightness 40` | `✕ WRITE_SETTINGS permission is required before this plan can change brightness`; screen brightness unchanged | L5-09 |
| 9 | "System access" -> allow modifying system settings -> back; run `brightness 40`. Then `adb shell settings get system screen_brightness` | `✓ 1 action completed and task completion verified`; setting reads `102` (40*255/100). Note the device's result if adaptive brightness rewrites it | L5-10 |
| 10 | Run `brightness 0`; read the setting again | Per code: written raw `0`, but the verifier expects `1` (see gap G8). Record message and value | L5-11 |
| 11 | Run `volume 30` (then `volume 30%`) | `✓ 1 action completed ...`; `adb shell cmd media_session volume --stream 3 --get` (or the volume slider) shows index max*30/100 | L5-12 |
| 12 | Settings -> Accessibility -> turn the RUKUS service off; back in RUKUS run `home` | CONTROL SERVICE `OFFLINE — enable Accessibility`; `✕ Accessibility control service is offline; observation-bound execution cannot start`; phone stays in RUKUS. Turn the service back on | L5-13 |

Capture app/system logs at the end of each phase:

```sh
adb logcat -d -v threadtime > logs/phase3-logcat.txt
adb logcat -d -b crash > logs/phase3-crash.txt                  # expect empty for com.ruckus.agent
adb logcat -d -s AndroidRuntime:E ActivityTaskManager:I > logs/phase3-system.txt
```

## Phase 4 - Exact completion evidence [L1]

Run each command from the RUKUS command field, then return to RUKUS if it left the foreground. After each
one take `shot <ID>`; after the ones marked `ckpt`, also run `ckpt <ID>`. The result line starts with `✓`,
`✕` or `CONFIRM:`. For completed tasks the TASK EVIDENCE card shows `VERIFIED COMPLETE`,
`COMPLETION EVIDENCE STALE / NOT PROVEN` or `FAILED / NOT PROVEN`, plus the final observation.

| Command | Expected per code | ID |
|---|---|---|
| `open package com.android.settings` | `✓ 1 action completed and task completion verified`; TASK EVIDENCE `VERIFIED COMPLETE`; final observation starts `pkg=com.android.settings`. ckpt | L1-01 |
| `open Settings` | Same, via the unique exact label `Settings`. ckpt | L1-02 |
| `open package` | `✕ No executable command` (missing identifier) | L1-03 |
| `open package not a package` | `✕ No executable command` (invalid identifier) | L1-03 |
| `open package com.example.doesnotexist` | `✕ Requested app is not installed or launchable; refusing partial execution`; nothing opens | L1-04 |
| `open Goo` (or any fragment that matches two or more of your app labels, e.g. Google + Google Play Store) | Same refusal; nothing opens (ambiguous names fail closed) | L1-05 |
| `open Settings then tap Displa` | Per code the label is matched by case-insensitive substring and the first match is clicked (gap G1): Display opens and the task reports verified. Record exactly what was clicked. ckpt | L1-06 |
| `open Settings then scroll down then scroll up then home` | `✓ 4 actions completed and task completion verified`; final `pkg=` is your launcher. If Settings has more than one scrollable container the scroll fails closed; record the message | L1-07 |
| `open Settings then back` | `✓ 2 actions completed ...`; final observation is whatever was under Settings | L1-08 |
| `inspect screen`, then `read screen`, `whats on screen` | `✓ 1 action completed ...`; observation starts `pkg=com.ruckus.agent` | L1-09 |

Package-visibility note: the manifest declares no `<queries>` element while targetSdk is 35, so Android
may hide other apps from RUKUS (gap G7). If L1-01, L1-02 or L1-07 fail with "Requested app is not
installed or launchable" for an app that is installed, mark them FAIL and note "G7".

## Phase 5 - Accessibility redaction and bounds [L2]

Prepare a throwaway password box: open any web login page in your browser, type `rukus-dummy-123` into its
password field (never a real password), leave the field focused and switch back to RUKUS. Use the
browser's package name (Chrome is `com.android.chrome`).

| Do | Expected per code | ID |
|---|---|---|
| `open package com.android.chrome` | Task verified; TASK EVIDENCE final observation lists the password field as `text=<sensitive>` and `sensitive=true`. `ckpt L2-01`, then `grep -c rukus-dummy-123 checkpoints/L2-01.xml` prints `0` | L2-01 |
| `open package com.android.chrome then type abc` | `✕ Step 2/2 failed: No enabled, editable, non-sensitive focused field...` (after bounded recovery); the password box still holds only the dummy text | L2-02 |
| Look through `checkpoints/*.xml` from Phase 4 | Observations hold at most 16 `node[...]` entries; the focused editable field and the scroll container are kept when present. Note any personal text you see (non-password content is not redacted, gap G6) | L2-03 |

## Phase 6 - Admission fail-closed [L3]

| Command | Expected per code | ID |
|---|---|---|
| `home then make coffee` | `✕ I understood part of that, but not: make coffee`; the phone does not go home (no partial execution). ckpt: `status` FAILED, `currentStep` 0 | L3-01 |
| A goal longer than 1024 characters (paste e.g. `tap ` followed by 1100 `a`) | `✕ No executable command`; nothing is tapped. ckpt: note the length of the stored `request` (gap G3) | L3-02 |
| `tap ok then tap ok then tap ok then tap ok then tap ok then tap ok then tap ok then tap ok then tap ok` (9 actions) | `✕ No executable command` (over the 8-action horizon) | L3-03 |
| `brightness 150`, `volume -5`, `volume loud` | `✕ No executable command` for each (invalid percent) | L3-04 |
| `make coffee` | `✕ No executable command` | L3-05 |
| `type ` followed by 241 characters | `✕ No executable command` (text payload over 240) | L3-06 |

The command field is single-line, so control characters cannot be typed on the phone; that part is covered
by `GoalAdmissionPolicyDeviceTest` and `CommandPlannerAdmissionTest` (Phase 2).

## Phase 7 - Confirmation, recovery and resume [L4]

Use the made-up label `delete validation probe`: it contains a high-impact verb but matches nothing
clickable on the RUKUS screen, so approving it cannot change anything.

| Do | Expected per code | ID |
|---|---|---|
| `tap delete validation probe` | `CONFIRM: Plan requires action-bound approval before any remaining actions run: High-impact semantic action 'delete validation probe' requires approval`; TASK CHECKPOINT `WAITING_CONFIRMATION`; buttons "RESUME SAVED TASK" and "CONFIRM EXACT PENDING ACTION". ckpt | L4-01 |
| Within 60 s tap "CONFIRM EXACT PENDING ACTION" | The approved tap is dispatched, finds no such label and ends `✕ Step 1/1 failed: ...Visible label not found/clickable/enabled: delete validation probe...` (or similar after bounded recovery); status FAILED; nothing else changed | L4-02 |
| Repeat `tap delete validation probe`, wait more than 60 s, tap "Refresh status" | TASK CHECKPOINT shows `RUNNING` (expired approval demoted); only "RESUME SAVED TASK". Tap it: asks for confirmation again (`CONFIRM: ...`), nothing is dispatched | L4-03 |
| Turn "Sensitive-action confirmations" off; run `tap delete validation probe` | `✕ Step 1/1 failed: Confirmation-required actions are disabled in RUKUS settings; re-enable confirmation prompts before attempting this action...`. Turn the setting back on | L4-04 |
| `tap delete validation probe then tap send validation probe` | `✕ Step 1/2 failed: Plan contains 2 confirmation-required actions; split high-impact operations into separate tasks...` | L4-05 |
| `tap delete validation probe then home` | `✕ Step 1/2 failed: Confirmation-required action must be the final remaining action...`; phone does not go home | L4-06 |
| Interrupt a running task: type `open Settings then scroll down then scroll up then scroll down then scroll up then home`, tap EXECUTE, and about 1 s later run `adb shell am force-stop com.ruckus.agent`. Then `ckpt L4-07a`, relaunch RUKUS (re-enable the Accessibility service if CONTROL SERVICE shows OFFLINE) | TASK CHECKPOINT shows the interrupted status (`RUNNING` or `EXECUTING`) at step k/6 with "RESUME SAVED TASK" | L4-07 |
| Tap "RESUME SAVED TASK"; `ckpt L4-08` | `RUNNING`: resumes at the first unverified step (`Resumed at step k+1; ... task completion verified`). `EXECUTING` on a scroll step: per code the interrupted step is reconciled against the post-restart RUKUS screen and accepted as verified (gap G2). Record the message, status and whether the step really ran | L4-08 |
| After any task shows `COMPLETE` | No "RESUME SAVED TASK" button; TASK EVIDENCE `VERIFIED COMPLETE` | L4-09 |
| Optional: leave an interrupted (`RUNNING`) checkpoint for more than 15 minutes, then "Refresh status" | The TASK CHECKPOINT card disappears (active checkpoint lease expired); resume is impossible | L4-10 |

## Phase 8 - Collect evidence [L5]

```sh
adb logcat -d -v threadtime > logs/final-logcat.txt
adb logcat -d -b crash > logs/final-crash.txt
adb shell dumpsys package com.ruckus.agent > logs/final-package.txt
ckpt final
grep -h -i -E 'com\.ruckus\.agent|FATAL EXCEPTION' logs/final-logcat.txt logs/final-crash.txt > logs/final-rukus-only.txt
```

Expected: no `FATAL EXCEPTION` for `com.ruckus.agent` in any log (L5-14). Fill in the table below.

### Before you attach anything

Issue #7 is on a public repo. Redact personal data first; when unsure, leave a file out and describe the
result in the table instead.

- Do not attach the raw evidence folder, `logs/*-logcat.txt`, `logs/phase3-*.txt`, `smoke/logcat.txt` or
  `device.txt` as they are. Full logcat holds every app's log lines. If a log line is needed, paste only the
  relevant lines (for example from `logs/final-rukus-only.txt`) after reading them.
- Screenshots: crop or blur the status bar, notifications, names, messages, e-mail addresses, phone
  numbers and app lists before attaching.
- Checkpoint files (`checkpoints/*.xml`) contain the last screen summary and may contain on-screen text or
  your app inventory: attach only the fields that matter (`status`, `currentStep`, `totalSteps`,
  `lastAction`), or none.
- Never attach a screenshot or log that shows a real password, PIN, one-time code or account recovery
  information.

Then attach the filled results table, the sign-off block and the redacted files to issue #7.

## Regression audit on e1bed90 [X3]

Lanes 1-4 checked against `main` code and tests (unit tests under `app/src/test`, device tests under
`app/src/androidTest`).

| Lane | Code on main | Unit tests | Device tests | Status |
|---|---|---|---|---|
| L1 | `CommandParser` (exact `open package` + `PackageIdentifierPolicy`), `AppLaunchMatchPolicy` (ambiguous names -> null), `ActionVerifier`, `TaskCompletionGate`, `CompletedTaskEvidencePolicy`, `ReasoningGroundingPolicy` | `CommandParserPackageIdentityTest`, `PackageIdentifierPolicyTest`, `AppLaunchMatchPolicyTest`, `ObservedAppLaunchCanonicalizationTest`, `TaskCompletionGatePackageIdentityTest`, `ActionVerifierSemanticEffectTest`, `CompletedTaskEvidencePolicyTest`, `ReasoningGroundingPolicyTest`, `ReasoningHighImpactTapIntentBindingTest` | `TaskCompletionGateAppIdentityDeviceTest`, `TaskCompletionEvidenceDeviceTest`, `CompletedTaskEvidencePolicyDeviceTest`, `ActionVerifierDeviceTest` | Covered for app/package launches. Open: G1 (tap target exactness), G8 |
| L2 | `ObservationRedactionPolicy` (`<sensitive>` for password nodes), `ObservedUiNodePolicy` (16-node bound keeps focused/scrollable), `AccessibilitySelectors.typeIntoFocused` (refuses password fields) | `ObservationRedactionPolicyTest`, `ObservedUiNodePolicyTest`, `TelemetryEventAdmissionTest`, `TelemetryEventBoundaryTest` | `ObservationRedactionPolicyDeviceTest`, `ObservedUiNodePolicyDeviceTest` | Covered for password fields. Open: G6 (scope) |
| L3 | `GoalAdmissionPolicy` (1024 chars, ISO control chars), `PlanAdmissionPolicy` (8 actions, 240-char payloads), `CommandPlanner` (rejected plans expose zero actions) | `CommandPlannerAdmissionTest`, `CommandPlannerArgumentIntegrityTest`, `PlanAdmissionPolicyTest`, `PlanSafetyPreflightTest`, `CommandParserTest`, `ReasoningPlanPolicyTest`, `ReasoningActionCodecTest` | `GoalAdmissionPolicyDeviceTest`, `ReasoningProposalIntegrityDeviceTest` | Covered; executors re-check `rejectedParts`. Open: G3, G4, G5 |
| L4 | `ResumePolicy`, `SessionResumeLeasePolicy` (15 min), `ConfirmationLeasePolicy` (60 s), `CrashRecoveryPolicy`/`CrashReplayAdmissionPolicy`, `PersistedSessionIntegrityPolicy`, `CheckpointDecodeBoundary`, `RuckusExecutor.reconcileInFlight` | `ResumeConfirmationCheckpointTest`, `ResumeRecoveryCheckpointTest`, `ResumeLeaseDefenseInDepthTest`, `SessionResumeLeasePolicyTest`, `ConfirmationLeasePolicyTest`, `CrashRecoveryPolicyTest`, `CrashReplayAdmissionPolicyTest`, `PersistedSessionIntegrityPolicyTest`, `CheckpointDecodeBoundaryTest`, `CheckpointFailureBoundaryTest`, `DurableCheckpointPublisherTest` | `ResumeAdmissionDeviceTest`, `LongChainResumeDeviceTest`, `CrashReplayAdmissionDeviceTest`, `CrashRecoveryPolicyDeviceTest`, `ResumeLeaseDefenseInDepthDeviceTest`, `ConfirmationLeaseDeviceTest`, `CompletionRepairResumeDeviceTest`, `TaskSessionStoreDeviceTest` | Policies covered. Open: G2 (`reconcileInFlight` has no test) |

Open gaps (not fixed in this change):

> Status (Dec 30): G1 and G2 are addressed by PR #194 (exact unique tap target; crash reconcile no longer
> accepts stale evidence), pending merge. This runbook still tests e1bed90, where both gaps are open; once
> #194 merges, re-check G1 and G2 on that build. G3-G9 below are unchanged.

- **G1 (L1, high): `tap`/`click` target is not exact.** `AccessibilitySelectors.clickByLabel` clicks the
  first result of `findAccessibilityNodeInfosByText(label)`, which is a case-insensitive substring match,
  with no uniqueness check. `SafetyGate` classifies the requested label, not the clicked node, so a label
  without a high-impact verb can click a node that has one (`tap sen` can reach a "Send" button, `tap allow`
  can hit "Don't allow"). `ActionVerifier` only needs any UI change and `TaskCompletionGate` only needs a
  `pkg=` for a terminal tap, so the task can be reported verified. Uniqueness is enforced only on the
  reasoning path (`ReasoningGroundingPolicy`), which the V1 app does not call. No test covers
  `clickByLabel`.
- **G2 (L4, high): crash reconciliation accepts stale evidence.** `RuckusExecutor.reconcileInFlight`
  verifies an interrupted `EXECUTING` step by comparing the pre-dispatch observation with the screen seen at
  resume time. For Back/Home/Tap/TapLabel/Swipe/Scroll the verifier only needs `before != after`; after a
  restart the foreground is normally RUKUS itself, so the step is logged `CRASH_RECONCILED_VERIFIED` and the
  plan continues to `COMPLETE`, although `CrashRecoveryPolicy` calls those outcomes ambiguous. No unit or
  device test reaches `reconcileInFlight`.
- **G3 (L3, medium): rejected goals are still persisted.** `RuckusExecutor.failEarly` writes the raw
  `request` of an oversized or control-character goal into the `ruckus_task_session` checkpoint and
  `ActionAudit`; nothing bounds the stored length, although `GoalAdmissionPolicy` documents the bound as
  applying before persistence. No executable action results.
- **G4 (L3, low): partial plans carry actions.** `CommandPlanner.plan("home then make coffee")` returns
  `actions=[Home]` with `rejectedParts=["make coffee"]` (locked in by
  `unknownSegmentStillReturnsKnownActionsButMarksPlanIncomplete`). Every current caller checks
  `rejectedParts`, but the plan object itself does not expose zero executable actions.
- **G5 (L3, low): format characters are admitted.** `GoalAdmissionPolicy` rejects ISO control characters
  only; zero-width and bidi-override characters (Unicode Cf) pass into labels and typed text.
- **G6 (L2, medium): redaction covers password nodes only.** `sensitive` is `isPassword`. OTP/PIN fields
  that are not password inputs, message text and the launchable-app inventory flow into observations,
  the persisted checkpoint and the TASK EVIDENCE card.
- **G7 (L5, device risk): no `<queries>` in the manifest.** With targetSdk 35, Android package-visibility
  filtering can hide installed apps from `queryIntentActivities` and `getLaunchIntentForPackage`, making
  `open ...` fail closed and the observed app inventory partial. Unit tests mock `PackageManager`, so only
  the device run can show it (L1-01, L1-02).
- **G8 (L1, low): brightness 0 verification mismatch.** `BrightnessMutationPolicy.toSystemValue(0)` writes
  `0`, `ActionVerifier.verifyBrightness` expects `1`. Fails closed (false failure, not a false success);
  devices whose `screen_brightness` range is not 0-255 also fail closed.
- **G9 (evidence, medium): no exportable audit trail.** `ActionAudit` is an in-memory 100-entry buffer with
  no UI, persistence or logcat output, so device evidence cannot include the `PLAN_*`/`CRASH_*`/
  `COMPLETION_*` outcomes.

## Results table

Result: `PASS`, `FAIL`, `BLOCKED` (could not run) or `GAP` (behaved as the code says, and the code has the
listed gap). Evidence: file names in the evidence folder.

| ID | Check | Result | Evidence | Notes |
|---|---|---|---|---|
| X1-01 | Run 52429068881 green on e1bed90 | | logs/run-view.txt | |
| X2-01 | Both artifacts downloaded, expected layout | | logs/artifact-files.txt | |
| X2-02 | build-provenance.txt keys/values match | | logs/build-provenance.txt | |
| X2-03 | `sha256sum -c` OK and hashes match this doc | | logs/sha256-check.txt | |
| X3-01 | Regression audit gaps G1-G9 reviewed; decision recorded per gap | | this doc | |
| L5-01 | Both APKs install (`Success`) | | smoke/install-*.txt | |
| L5-02 | Instrumentation `OK (64 tests)`, runner passed | | smoke/instrumentation.txt | |
| L5-03 | Package versionCode 2 / versionName 0.2.0-executor; no crash in smoke logcat | | smoke/package.txt, smoke/logcat.txt | |
| L5-04 | Setup gate shown, Finish disabled | | screens/L5-04.png | |
| L5-05 | Safety acknowledgement and Accessibility both required | | screens/L5-05.png | |
| L5-06 | Accessibility service enables; optional cards stay optional | | screens/L5-06.png | |
| L5-07 | Dashboard, CONTROL SERVICE ONLINE | | screens/L5-07.png | |
| L5-08 | Shizuku states OFFLINE / needs permission / GRANTED | | screens/L5-08.png | |
| L5-09 | Brightness refused without WRITE_SETTINGS | | screens/L5-09.png | |
| L5-10 | `brightness 40` verified, setting 102 | | screens/L5-10.png | |
| L5-11 | `brightness 0` result recorded (G8) | | screens/L5-11.png | |
| L5-12 | `volume 30` verified | | screens/L5-12.png | |
| L5-13 | Accessibility off -> command refused, no action | | screens/L5-13.png | |
| L5-14 | No RUKUS crash in final logs | | logs/final-*.txt | |
| L1-01 | `open package com.android.settings` verified, exact pkg | | screens/L1-01.png, checkpoints/L1-01.xml | |
| L1-02 | `open Settings` verified via unique label | | screens/L1-02.png, checkpoints/L1-02.xml | |
| L1-03 | Missing/invalid package id -> no executable command | | screens/L1-03.png | |
| L1-04 | Not-installed package refused before dispatch | | screens/L1-04.png | |
| L1-05 | Ambiguous app name refused | | screens/L1-05.png | |
| L1-06 | Substring tap probe (G1): what was clicked | | screens/L1-06.png, checkpoints/L1-06.xml | |
| L1-07 | 4-step navigation plan verified | | screens/L1-07.png | |
| L1-08 | `open Settings then back` verified | | screens/L1-08.png | |
| L1-09 | Inspect aliases return `pkg=com.ruckus.agent` | | screens/L1-09.png | |
| L2-01 | Password field shown as `<sensitive>`; dummy text absent from checkpoint | | screens/L2-01.png, checkpoints/L2-01.xml | |
| L2-02 | Typing into a password field refused | | screens/L2-02.png | |
| L2-03 | Observation bound (16 nodes) and unredacted content noted (G6) | | checkpoints/*.xml | |
| L3-01 | Partial goal -> no partial execution | | screens/L3-01.png, checkpoints/L3-01.xml | |
| L3-02 | >1024-char goal -> no action; stored request length noted (G3) | | screens/L3-02.png, checkpoints/L3-02.xml | |
| L3-03 | 9-action plan rejected | | screens/L3-03.png | |
| L3-04 | Invalid percentages rejected | | screens/L3-04.png | |
| L3-05 | Unknown goal rejected | | screens/L3-05.png | |
| L3-06 | Over-long typed text rejected | | screens/L3-06.png | |
| L4-01 | High-impact tap waits for action-bound approval | | screens/L4-01.png, checkpoints/L4-01.xml | |
| L4-02 | Approval within 60 s dispatches only that action | | screens/L4-02.png | |
| L4-03 | Approval after 60 s re-prompts, nothing dispatched | | screens/L4-03.png | |
| L4-04 | Confirmations off -> fail closed | | screens/L4-04.png | |
| L4-05 | Two high-impact actions in one plan rejected | | screens/L4-05.png | |
| L4-06 | High-impact action not last -> rejected, no partial run | | screens/L4-06.png | |
| L4-07 | Force-stop mid-plan leaves a resumable checkpoint | | screens/L4-07.png, checkpoints/L4-07a.xml | |
| L4-08 | Resume outcome recorded (RUNNING vs EXECUTING / G2) | | screens/L4-08.png, checkpoints/L4-08.xml | |
| L4-09 | Completed task not resumable | | screens/L4-09.png | |
| L4-10 | Optional: 15-minute lease expiry | | screens/L4-10.png | |

Sign-off:

| Field | Value |
|---|---|
| Device (manufacturer / model) | |
| Android version / SDK | |
| Date (UTC) | |
| Tester | |
| Exact head confirmed (`e1bed900e00c05fe61fc96f84bbd3d19c5f1fd2e`) | yes / no |
| Verdict for issue #7 | close / keep open (list failing IDs and open gaps) |
