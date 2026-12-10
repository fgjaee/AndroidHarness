# Battery drain

Inputs: when it started, whether the phone is warm, any newly installed app.

## Measure
1. `sh .harness/diagnostics/diagnose.sh battery` with `access="shizuku"` (batterystats and wakelocks need it)
2. `sh .harness/diagnostics/diagnose.sh background` with `access="shizuku"`
3. `sh .harness/diagnostics/diagnose.sh cpu`

## Interpret
| Finding | Meaning |
| --- | --- |
| One app leads "Estimated power use" by a wide margin | Main suspect; check its wakelocks and services |
| Long PARTIAL_WAKE_LOCK held by an app | Keeps the CPU awake with the screen off |
| Temperature above 40 C at rest | Something is busy; compare with the cpu topic |
| Many apps in the "active" standby bucket | Background work is not being deferred |
| Screen or cell radio at the top | Usage or weak signal, not an app fault |

## Fixes (preview, ask, act, verify)
- Prefer Android's own controls: Settings > Apps > <app> > Battery > Restricted. Name the app and what it will stop doing (sync, notifications).
- Force-stopping is temporary; say so. Uninstalling needs the user's explicit choice.
- Never change settings or standby buckets without approval.
- Verification needs time: ask the user to check again after a few hours of normal use, then re-run `battery`.

Write the result with `templates/report.md`.
