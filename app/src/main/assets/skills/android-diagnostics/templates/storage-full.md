# Storage full

Inputs: none needed. Optional: a package the user suspects.

## Measure
1. `sh .harness/diagnostics/diagnose.sh storage`
2. `sh .harness/diagnostics/diagnose.sh large-files`
3. `sh .harness/diagnostics/diagnose.sh app-cache` (with `access="shizuku"` when connected: per-app sizes need it)

## Interpret
| Finding | Meaning |
| --- | --- |
| /data at 90% or more | Android slows down and installs fail; free at least 10% |
| One /sdcard folder is most of the use (DCIM, Download, WhatsApp, Movies) | User files, not system: the user decides what goes |
| Large `Android/data/<pkg>/cache` folders | Safe to clear per app; the app rebuilds it |
| Files over 100 MB in Download | Usually old installers, videos or archives |
| Free space fine but installs fail | Not storage: use the apk-install-failure template |

## Fixes (preview, ask, act, verify)
- Clear one app's cache: preview `du -sh /sdcard/Android/data/<pkg>/cache`; suggest Settings > Apps > <app> > Storage > Clear cache. Never clear *storage* (data) without saying the app loses its data.
- System-wide cache trim: `pm trim-caches <bytes>` needs shell access and explicit approval.
- Large files: show the exact list (`ls -l`) and ask per file or folder. Never `rm -rf` a shared-storage folder without an explicit confirmed file list.
- Re-run `storage` and report the change in /data use.

Write the result with `templates/report.md`.
