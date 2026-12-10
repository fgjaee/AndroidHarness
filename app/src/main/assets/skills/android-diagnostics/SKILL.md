---
name: android-diagnostics
description: Diagnose this phone (storage, large files, caches, crashes, CPU, memory, battery, background work, network, apps, root/ADB/Shizuku, APK install failures, logcat) with a read-only script and a saved report.
category: android
---

# Android diagnostics

Find out why the phone is slow, full, hot, draining battery, offline, or why an app crashes or will not install. Measure first with a read-only script, report findings with numbers, then propose fixes. Nothing is changed without the user's approval.

## When to use
- "Why is my phone slow / full / hot / draining battery?"
- An app crashes, an APK will not install, the network misbehaves
- The user asks which apps, files or caches use the most space
- The user asks whether root, Shizuku or wireless ADB is available

## When not to use
- Debugging a crash in an app the user is building here (android-crash)
- Build errors (android-build)

## 1. Get the script (once per workspace)
1. `skill_view(name="android-diagnostics", file_path="scripts/diagnose.sh")`, then `write_file` it to `.harness/diagnostics/diagnose.sh`.
2. Skip this if the file already exists and its first line is `#!/system/bin/sh`.

## 2. Run the topic that matches the question
`shell`: `sh .harness/diagnostics/diagnose.sh <topic> [package]`

| Question | Topic |
| --- | --- |
| Storage full | `storage`, then `large-files`, `app-cache` |
| Slow / hot | `cpu`, `memory`, `background` |
| Battery drain | `battery`, `background` |
| App crashes | `crashes`, `logcat <package>` |
| No internet | `network` |
| What is installed / a version | `apps`, `app-version <package>` |
| Root, ADB, Shizuku | `access`, `root` (also call `env_status`) |
| APK will not install | `apk-install [package]` |
| Overview | `all` |

- Pass `access="shizuku"` to `shell` when Shizuku or wireless ADB is connected (check `env_status`): most `dumpsys` data needs it. Use `access="root"` only when the user has enabled root for this app. Never try to work around a missing permission.
- The script prints a short summary, the path of a full report under `.harness/diagnostics/reports/`, and a `.json` copy of the summary (schema 1: `findings`, `unavailable`, `sections` with exit codes, `device`, `privilege`). Read the JSON first, then only the report sections you need: `grep -n '=====' <report>`, then `read_file` with offset and limit.
- For a before/after check, keep the JSON path from the first run and compare its `findings` with the second run's.
- If the summary lists sections as unavailable, say what extra access would unlock them; do not guess their contents.

## Playbooks
Step-by-step templates for common problems, each with what to measure, how to read it and which fixes are safe: `templates/storage-full.md`, `battery-drain.md`, `app-crash.md`, `apk-install-failure.md`, `slow-device.md`, `network.md`. Load one with `skill_view(name="android-diagnostics", file_path="templates/<file>")`. The user can start one directly with `/troubleshoot <problem>`.

## 3. Report
Use `templates/report.md`: Answer, Device and access, Measured, Inferred, Not checked, Recommended actions, Verification, Files.
- Lead with the answer, then the evidence: numbers from the report (sizes in MB/GB, percentages, counts, package names).
- Separate what was measured from what is inferred.
- Name the report file so the user can open it.

## 4. Fixes: preview first, then ask
The script never changes anything. Any cleanup, kill, uninstall, setting change or cache clear is a separate step:
1. Preview: list exactly what would be affected and how much space or memory it would free (for example `du -sh <path>` or `ls -l` of the files). This is the dry run.
2. Ask the user with `ask_user`, naming each action and its target. Destructive commands also go through the normal approval card; never bypass it.
3. Prefer the safest route: Android Settings for clearing an app's cache or storage, `pm trim-caches` only with approval, never `rm -rf` on shared storage without an explicit file list the user confirmed.
4. After acting, re-run the same topic and report the before and after numbers. Do not report a fix as done without that check.

## Common findings
- `INSTALL_FAILED_UPDATE_INCOMPATIBLE`: the installed app was signed with a different key. Updating in place needs the original signing key; otherwise the user must uninstall first and loses that app's data. Say this before suggesting an uninstall.
- `INSTALL_FAILED_VERSION_DOWNGRADE`: the new APK has a lower versionCode.
- `INSTALL_FAILED_INSUFFICIENT_STORAGE`: run `storage`.
- No `0% packet loss` in reachability but a validated network: ICMP is often blocked; try `web_fetch` before calling the network broken.
