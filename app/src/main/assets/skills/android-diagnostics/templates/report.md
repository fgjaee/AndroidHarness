# Diagnostic report template

Fill every heading. Write "none" rather than dropping a heading, so reports stay comparable.

## Answer
One or two sentences: the most likely cause and what to do about it.

## Device and access
- Device, Android version (from the report header or `<report>.json` `device`).
- Privilege the script ran with (`privilege`: app, shell or root) and the backends from `env_status` ("Backend capabilities").

## Measured
Facts read from the report, each with its number and section name, e.g. "/data is 94% full (df)".

## Inferred
Conclusions drawn from the measurements, each marked with how sure you are (likely / possible) and why.

## Not checked
Every entry in `unavailable`, with the access that would unlock it (Shizuku, Wireless ADB or root). Do not guess their contents.

## Recommended actions
A numbered list, safest first. For each: what it changes, what it frees or fixes, the risk (data loss? reversible?), and the preview command that shows exactly what it would affect. Nothing here has been done yet.

## Verification
After any approved action: the same topic re-run, with before and after numbers. Otherwise: "No changes made."

## Files
The report and JSON paths under `.harness/diagnostics/reports/`.
