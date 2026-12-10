# Phone is slow, laggy or hot

Inputs: since when, and whether it is slow everywhere or in one app.

## Measure
1. `sh .harness/diagnostics/diagnose.sh cpu` with `access="shizuku"`
2. `sh .harness/diagnostics/diagnose.sh memory` with `access="shizuku"`
3. `sh .harness/diagnostics/diagnose.sh background` with `access="shizuku"`
4. `sh .harness/diagnostics/diagnose.sh storage` (a nearly full /data also slows the phone)
5. `sh .harness/diagnostics/diagnose.sh battery` for temperature

## Interpret
| Finding | Meaning |
| --- | --- |
| One process above 30% CPU at rest | Runaway app or service |
| Load average above the core count | The CPU is saturated |
| MemAvailable below 10% of MemTotal | Apps are being killed and reloaded |
| /data at 90% or more | Storage is slowing writes |
| Battery temperature above 40 C | Thermal throttling likely |

## Fixes (preview, ask, act, verify)
- Name the process and app before suggesting anything.
- Force-stop is temporary; restricting background use or uninstalling is the lasting fix, each with approval.
- A restart clears transient load; suggest it, never trigger it.
- Re-run `cpu` and `memory` after the change and compare.

Write the result with `templates/report.md`.
