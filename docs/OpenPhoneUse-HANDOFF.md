# AndroidHarness Phone Agent — integration handoff

Date: 2026-12-16
Upstream: https://github.com/joungminsung/OpenPhoneUse
Pinned source: de9fb5dd645c2c9c1ef338f6e4e2f95019bb44ad
License: MIT; preserved in app/src/main/assets/licenses/OpenPhoneUse.txt.
Destination base: AndroidHarness feature/google-drive 3280b7b61978b48fcc762d2bf4c7cfa1f2ec10f6.

## Scope

Keep AndroidHarness's existing agent/model providers (including ChatGPT account support), chat memory, automation scheduler, MCP, local development, root/Shizuku/ADB/Dhizuku and GitHub integration. Do not import redundant versions of those subsystems.

Imported and namespaced in `app/phone/upstream`: OpenPhoneUse UiNode, TreeCompressor, Occlusion, AccessibilityTreeReader, ReadBudget, NodeMatch, EdgeGuard, TwoFingerGesture, with its tree-compression tests. Android package names and host-service references were adapted; password text/hints are not retained by the imported reader. The MIT attribution is bundled with the app. Future syncs should compare with the pinned revision and retain the adapter changes.

## First integration slice

- User-enabled Android accessibility service; Android 11+ for screenshot capture; existing app minimum SDK unchanged.
- Phone Start (explicit run-specific approval), Observe (compressed foreground UI and full-resolution screenshot for vision models), and Action (launcher discovery/opening, numbered/coordinate taps, long press, text replacement, swipe, two-finger swipe, pinch, rotation, system Back/Home).
- Native simultaneous two-contact gestures modeled on upstream. Screen coordinates are checked against current display geometry, including fold changes.
- One active run owns the controller; each screen action consumes a fresh observed ID. A changed foreground tree, expiration, lock screen, unavailable capture, password field, or disconnected service stops the action. Screenshot API is not bypassed via root.
- Actions are reported as dispatched, not task success. Agent must observe again after each action. Existing tool mode/approval rules still apply; start requires explicit confirmation even in automatic mode.
- No new login system, no new AI loop, no separate APK. Existing AndroidHarness tool registry uses the active model for phone operations.

## Testing

The existing Debug build workflow on feature/google-drive runs unit tests, signed debug assemble, certificate verification, and artifact upload. Commit marker [build apk] requests the build. Device test remains required: enable AndroidHarness Phone Agent in Accessibility settings; start an ordinary chat with tools enabled, request an action in a benign app, approve Phone Start, and observe the result. Also test a two-finger swipe on the Pixel Fold, cover-to-inner-display transition, pinch and rotate in a map, typing in a normal test field, protected capture, permission revocation, run cancellation, and concurrent chat rejection. Test on a non-rooted device too.

## Lite-mode fix (2026-12-17)

The original signed build passed CI, but Lite (Economy) filtered out all phone tools through the core tool allowlist. The correction includes phone_start, phone_observe and phone_action in that allowlist, retains the existing authorization checks and adds regression coverage. The earlier APK can be tested in Balanced mode. Verify the follow-up signed APK in Economy and Balanced with the accessibility service enabled; no shell fallback is necessary for this test.

## Remaining work

- Real device validation and screenshot/model-coordinate mapping on providers that resize images.
- Dedicated Phone Agent entry point/settings/status UI, stop button, session takeover feedback and explicit opt-in for unattended routines.
- Port upstream adaptive screen settling, screenshot mark overlays, safe action/result verification, and route replay after device tests. Current exact tree comparison intentionally refuses stale observations; dynamic text may require a retry.
- Extend native backends using existing AndroidHarness shell routing only when explicitly chosen, respecting existing authorization. Do not replace accessibility with shell by default.
- Evaluate upstream model and auth changes against AndroidHarness's own providers; do not duplicate account storage or authentication.
- Expand gesture and accessibility instrumentation tests before release. No device-tested claim is made for this initial integration.

## Live Google Maps test — 2026-12-17

User-reported test on DeepSeek Flash, Balanced profile, 32.8K context: rotation reached a reported 44° against a 45° target, two-finger swipe visibly panned near Kikaishinko Kaikan, and one zoom direction visibly changed the Tokyo Tower map. The other reported pinch direction did not visibly change the map after two attempts (one 800 ms). Actual tool arguments and before/after map scale were not supplied, so neither a failed physical direction nor a gesture-engine defect is established. The report used the opposite zoom/pinch terminology from the existing implementation.

Added explicit `zoom_in` (spread fingers) and `zoom_out` (contract fingers) action aliases; kept legacy physical names unchanged (`pinch_out` = zoom in, `pinch_in` = zoom out). Added alias and contraction-geometry unit tests. Next: run a short isolated bidirectional zoom test at intermediate map scale, capture fresh observations before/after each action and report exact action arguments and visible scale/landmarks. Do not use shell, root or ADB for this native-tool test. The screenshot also showed repeated context compactions (eight visible), 27 tool calls, two tool failures of unspecified cause, and 2m46s elapsed. Track separately; compaction cause and individual tool failures are not established.

## Zoom retest and adjustable precision — 2026-12-17

Device report on signed build `8be76c4`: both native `zoom_in` and `zoom_out` visibly succeeded at x=500, y=1100, duration_ms=500, with fresh observation IDs. The first stale-observation attempt was rejected; re-observation recovered correctly. Zoom-in changed Tokyo Tower street view into building-footprint close-up; zoom-out exposed Imperial Palace, Tokyo Station, Rainbow Bridge and Tokyo Bay. Native zoom in/out, rotation and two-finger panning are now device-verified by the user's reports. The fixed original 6:1 contact-separation ratio caused a very large map change; exact app zoom ratio was not measured.

Added bounded `zoom_percent` (125–600; finger separation ratio times 100, not actual map zoom percentage). Example: 150 = 1.5:1, 200 = 2:1, 600 = 6:1. Default for explicit zoom actions is now 200; legacy physical pinch commands default to 600. Geometry tests check requested ratios, inverse gestures, and foldable edge protection. Next device test: `zoom_in` and `zoom_out` with zoom_percent=150, duration_ms=500, intermediate scale and fresh observations. App-specific zoom sensitivity and this refinement are not yet device-verified.

## Multi-step Maps test — 2026-12-17

User report: launched Google Maps, searched Tokyo Tower, enabled Satellite, and zoomed in. Layers map-type controls initially ignored taps/long presses/swipes while Traffic toggled; the agent used Settings to force-stop Maps and relaunched. The agent reported `zoom_percent` absent and substituted `pinch_out`; the tested APK version/tool schema is unconfirmed. Commit `3174561` does declare `zoom_percent`, and signed debug run 50079411274 passed. Verify installed version and start a fresh run before diagnosing a schema regression. The test was interrupted by an incoming Wi-Fi call which was accidentally answered, subsequently ended, and Maps restored. Rotation dispatch was interrupted and not verified; default map type restoration was not completed. Reconnect was correctly refused while device locked. Last verified state: Maps / Tokyo Tower / Satellite / zoomed in.

Next priorities: (1) verify installed build and adjustable zoom independently; (2) retest Layers sheet without force-stop or other settings changes, capture actual observation tree/element bounds and action arguments if taps fail; (3) investigate unexpected foreground app and overlay handling, especially call UI, with explicit target-app scope and no answering/declining calls during unrelated tasks; (4) distinguish recoverable interruption/retry from terminal action failure; (5) finish satellite-to-default and rotation verification on a fresh unlocked session. Do not treat successful tool dispatch as verified UI change. No code changes or new APK in this documentation update.
