# No internet or unreliable network

Inputs: Wi-Fi or mobile data, and whether other devices on the same network work.

## Measure
1. `sh .harness/diagnostics/diagnose.sh network` (with `access="shizuku"` for the connectivity section)
2. `web_fetch https://example.com` to test HTTP, since ICMP is often blocked
3. `env_status` for VPN and proxy hints

## Interpret
| Finding | Meaning |
| --- | --- |
| No IP address on wlan0 or rmnet | Not connected at all |
| IP but no default route | Connected without a gateway |
| Ping by IP works, by name fails | DNS; check Private DNS mode and specifier |
| Ping fails but web_fetch works | ICMP blocked; the network is fine |
| Android reports a network as not VALIDATED | Captive portal or no upstream internet |
| A tun interface exists | A VPN is routing traffic |

## Fixes (preview, ask, act, verify)
- Private DNS, airplane mode, Wi-Fi forget/rejoin and VPN changes are made by the user in Settings; give the exact path.
- Never change network settings without approval; `settings put` needs shell access and approval.
- Re-run `network` and `web_fetch` after the change.

Write the result with `templates/report.md`.
