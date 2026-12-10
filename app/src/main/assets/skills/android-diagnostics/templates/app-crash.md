# App crashes or freezes

Inputs: the app's name or package (find it with `diagnose.sh apps` if unknown), and what the user did before it crashed.

## Measure
1. `sh .harness/diagnostics/diagnose.sh crashes` with `access="shizuku"` (other apps' logs need it)
2. `sh .harness/diagnostics/diagnose.sh logcat <package>`
3. `sh .harness/diagnostics/diagnose.sh app-version <package>`
4. If the crash mentions space or I/O: `storage`

## Interpret
| Finding | Meaning |
| --- | --- |
| FATAL EXCEPTION with the package's own classes on top | App bug; an update or older version may help |
| OutOfMemoryError | Memory pressure; check the memory topic |
| SecurityException / permission denied | A permission was revoked or never granted |
| ANR entries in dropbox | The app froze on its main thread, not a crash |
| Fatal signal 11 (SIGSEGV) in a native library | Native crash; device or ROM specific |
| lastUpdateTime just before the crashes began | A recent update introduced it |

## Fixes (preview, ask, act, verify)
- Check for an app update first.
- Clearing the app's cache is low risk; clearing its storage loses its data: say so before suggesting it.
- Grant a missing permission through Android settings, never by working around it.
- Reproduce, then re-run `crashes` and report whether new entries appeared.
- An app the user is building in this workspace belongs to the android-crash skill instead.

Write the result with `templates/report.md`.
