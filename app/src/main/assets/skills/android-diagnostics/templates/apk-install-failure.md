# APK will not install or update

Inputs: the APK path, and the package if it updates an installed app.

## Measure
1. `sh .harness/diagnostics/diagnose.sh apk-install <package>` with `access="shizuku"`
2. `sh .harness/diagnostics/diagnose.sh app-version <package>` (installed versionCode and signer)
3. Inspect the APK without installing it: `aapt2 dump badging <apk>` or `apksigner verify --print-certs <apk>` when the Linux environment has them.
4. `sh .harness/diagnostics/diagnose.sh storage` if space may be the cause.

## Interpret
| Code | Meaning | What it takes |
| --- | --- | --- |
| INSTALL_FAILED_UPDATE_INCOMPATIBLE | Signed with a different key than the installed app | The original signing key, or uninstalling first, which loses that app's data |
| INSTALL_FAILED_VERSION_DOWNGRADE | Lower versionCode than installed | A newer build, or uninstalling first |
| INSTALL_FAILED_INSUFFICIENT_STORAGE | Not enough free space | The storage-full template |
| INSTALL_FAILED_NO_MATCHING_ABIS | Built for another CPU (e.g. x86 on arm64) | The matching APK |
| INSTALL_FAILED_OLDER_SDK | minSdk above this Android version | A build with a lower minSdk |
| INSTALL_PARSE_FAILED_NO_CERTIFICATES | Unsigned or damaged APK | A signed APK; re-download it |
| INSTALL_FAILED_USER_RESTRICTED | Installs from this source are blocked | Settings > Install unknown apps, by the user |

## Fixes (preview, ask, act, verify)
- Never suggest uninstalling without saying the app's data will be lost, and ask first.
- Never generate or substitute a signing key to get past a signature mismatch.
- Installs go through Android's installer and its confirmation; do not bypass it.
- After installing, re-run `app-version <package>` and report the new versionCode.

Write the result with `templates/report.md`.
