# Development checklist

Persistent status for the fork's development work. `[x]` done and verified as stated, `[~]` done but only partly verified, `[ ]` open. Details and measurements are in `HANDOFF.md`.

## 1. Inspection and baseline
- [x] Fork vs upstream compared (0 ahead / 0 behind at `2fa9aa7`)
- [x] Branches and TPU work inventoried; kept isolated
- [x] Local build environment (JDK 21, SDK 37.0, Gradle 9.7.0)
- [x] Baseline unit tests: 2,602 run, 2 environmental failures (root container)
- [ ] Baseline with NDK (native local-model library)

## 2–3. API consumption
- [x] Request instrumentation without content (`RequestAudit`)
- [x] Root causes found (system prompt churn, mid-history rewrites, 1M context default, large tool outputs)
- [x] Cache-stable system prompt + per-round context block
- [x] Batched stale-output shrinking
- [x] Tool output digests with on-demand full retrieval
- [x] Execution profiles (Economy/Balanced/Performance) and Lite Agent mode
- [x] Context budgets (Automatic, 8K–128K)
- [x] Subagent history pruning
- [x] Offline benchmark with saved report
- [ ] Real provider measurements on device (Usage screen after real tasks)

## Spending controls
- [x] Per-task tokens/cost/minutes/requests
- [x] Daily and per-chat USD limits, warning threshold, pause, resume with permission
- [x] Limits not adjustable by the agent
- [~] Settings UI (compiles, unit-tested logic; not seen on device)

## Usage dashboard
- [x] Requests, input/output/cached/fresh tokens, hit rate, cost, by provider/model, day/week/month/lifetime (existing)
- [x] Per-request averages, provider-reported vs estimated cache share, by conversation
- [ ] By task (group by `turnId`)

## 4. Stability and build
- [x] `assembleDebug` succeeds (without NDK)
- [x] CI: optional stable debug keystore, idle nightly skip
- [ ] CI run on this branch (deferred to save Actions minutes; run manually when ready)

## 5. Autonomous execution
- [x] Loop guard for identical repeated calls
- [x] Request cap per run
- [x] Existing checkpoints/resume/cancel/bounded retries reviewed
- [ ] Device run of a long task with pause and resume

## 6. Device diagnostics
- [~] `android-diagnostics` skill (smoke-tested on Linux only)
- [ ] Verify on device with app uid, Shizuku and root
- [ ] Backend capability health card (shell/root/Shizuku/wireless ADB/Termux)

## 7. Providers
- [x] Cached-token parsing audit (DeepSeek, OpenAI-compatible, Anthropic, Responses)
- [x] Fallback routing audit: opt-in, visible, no silent switch
- [ ] Optional explicit routing of cheap sub-steps to a cheaper model

## 9. UX and localization
- [ ] Translate `strings_cost_controls.xml` into the 21 locales, then mark translatable

## 10. Experimental hardware acceleration
- [ ] Tensor G5 TPU (`feature/litert-tpu`): build passes in CI, device verification outstanding. Do not claim TPU acceleration until verified on the device.

## Deployment
- [x] Debug APK builds
- [ ] APK signed with the user's existing key (needs `signing-keys/debug.keystore` or the `DEBUG_KEYSTORE_BASE64` secret)
- [ ] Install over existing copy on the phone with data preserved
