---
name: troubleshoot
description: Guided Android troubleshooting from a ready-made template (storage full, battery drain, app crash, APK install failure, slow or hot phone, network). /troubleshoot <problem>
category: android
argument-hint: "<problem, e.g. battery drains overnight>"
command: true
---

# Troubleshoot: $ARGUMENTS

Work through a fixed troubleshooting template for this phone. It measures first, changes nothing without approval, and ends with a structured report.

1. Pick the template that matches "$ARGUMENTS":

   | Problem | Template |
   | --- | --- |
   | Storage full, can't save or download | `templates/storage-full.md` |
   | Battery drains fast, phone warm when idle | `templates/battery-drain.md` |
   | An app crashes, closes or freezes | `templates/app-crash.md` |
   | APK will not install or update | `templates/apk-install-failure.md` |
   | Slow, laggy or hot | `templates/slow-device.md` |
   | No internet, Wi-Fi or DNS problems | `templates/network.md` |

   If nothing matches or the problem is blank, ask the user one short question with `ask_user`, offering these six choices. If it fits two, run the first and mention the second.
2. Load it with `skill_view(name="android-diagnostics", file_path="templates/<file>")`, and load `skill_view(name="android-diagnostics")` for the script steps if `.harness/diagnostics/diagnose.sh` does not exist yet.
3. Call `env_status` once: its "Backend capabilities" lines say whether Shizuku, Wireless ADB or root can be used. Use `access="shizuku"` only when it says ready; never try to get around missing access.
4. Run the template's Measure steps in order. Each run writes a report and a `.json` summary; read the JSON first and only the report sections you need.
5. Write the answer with `skill_view(name="android-diagnostics", file_path="templates/report.md")`, every heading filled.
6. Fixes follow the template's preview, ask, act, verify order. Every change needs the user's approval first, and the normal approval card for anything destructive.
