# AndroidHarness fork — development handoff

Last updated: 2026-12-10. Read this first, then `docs/DEV_CHECKLIST.md`.

## Repository and branches

| Item | Value |
| --- | --- |
| Fork | `fgjaee/AndroidHarness` |
| Upstream | `Sanuu7/AndroidHarness` (remote `upstream`) |
| Baseline | `main` = upstream `main` = `2fa9aa7` (v4.1, versionCode 41); fork was 0 ahead / 0 behind at the start |
| Work branch | `claude/pensive-cray-vvbmlf` (this work; not merged anywhere) |
| TPU branches | `feature/litert-tpu`, `fix/bundled-vulkan-runtime`, `fix/vulkan-asset-packaging` (separate app ID `com.androidharness.app.tpu`; see `docs/TENSOR_TPU_HANDOFF.md` on those branches). Not merged and not touched by this work. |

Nothing was force-pushed, nothing was merged into `main`, upstream was not merged, and no signing key was created or replaced.

## Commits on the work branch

| Commit | Milestone |
| --- | --- |
| `63e0bae` | Cut API input cost: cache-stable requests, execution profiles, spending limits |
| `f6706f0` | Loop guard and read-only Android diagnostics skill |
| `d05328a` | Usage screen: per-request averages, provider-reported cache share, conversations |
| `d0519cf` | CI: optional stable debug keystore, skip idle nightly builds |
| (this commit) | HANDOFF.md, development checklist, saved benchmark report |

## Architecture notes (the parts this work touched)

- `agent/AgentEngine.kt` builds each model request: system prompt, history, tool schemas. `agent/RunManager.kt` owns runs, budgets, pause/resume and usage accounting. `llm/OpenAiCompatProvider.kt` serializes OpenAI-compatible requests (DeepSeek, OpenCode Go, OpenRouter, local servers) and already parses every common cached-token field.
- Prompt caching on DeepSeek and OpenAI-compatible hosts is prefix based: any byte that changes early in the request invalidates everything after it.
- Tool outputs are kept in full on disk; `read_tool_output` lets the model fetch any part again. `ContextHygiene` shortens old outputs in what is sent.

## Where the input tokens were going (baseline findings)

Measured by instrumenting the real request builder (`RequestAudit`, sizes and hashes only, no content) and by the offline benchmark below.

1. The system prompt was rebuilt every round (`|| iterations > 1`) and embedded per-round state: the todo list with a "not updated for N rounds" counter, the repo map (changes after edits) and memory ranking. The first changing byte sits near the top of the request, so the provider cache missed almost the whole prompt on every round.
2. Stale tool output truncation rewrote one message in mid-history on every round, breaking the cache from that point each time.
3. `DEFAULT_MAX_CONTEXT = 1_000_000` with compaction at 80% meant long tasks resent 100K–300K tokens per request before compaction ever ran. Subagents never pruned their history.
4. Shell output was capped at 100K characters and logcat at 65K, so one noisy command could add ~25K tokens to every later request.
5. Fixed overhead: ~89 tool schemas plus a ~35K-character system prompt (rules, rich response guide, skills list, environment, memory) on every request.

## What changed

### API consumption (priority 2 and 3)
- **Cache-stable layout** (`PromptLayout`): the system prompt is now built once per turn and stays byte-identical; per-round state (todo list, hook notes, image notes) goes in a marked `<harness_context>` block appended to the newest user/tool message, i.e. at the end of the request where it cannot break the cached prefix.
- **Batched tool-output shrinking** (`ContextHygiene` + `HygienePolicy`): stale outputs are shortened in batches of 4, so mid-history rewrites happen at most once per four rounds (34 → ≤9 rewrites over a 40-round test).
- **Tool output digests** (`ToolOutputDigest`): fresh outputs over the profile limit are reduced to head, tail, error lines with line numbers and a collapsed-repeats note, plus a pointer to `read_tool_output` for the full text, which stays on disk.
- **Execution profiles** (`ExecutionProfile`): Economy, Balanced (default), Performance. They set the automatic context budget (32K / 128K / model window), hygiene limits, repo map size (0 / 6K / 10K chars), maximum thinking level and the default request cap per task. Economy is the **Lite Agent** mode: a short rule set (`LitePrompt`) and 26 core tools (MCP tools stay available).
- **Context budget**: Automatic (from profile), 8K, 16K, 32K, 64K or 128K. It only lowers the model's window, never raises it; compaction then triggers at 80% of the budget.
- **Subagents** now shrink old tool outputs before each request.
- **Request audit** (`RequestAudit`): per request it records sizes (system, tools, messages, tool results), counts and whether the stable header matched the previous request; it never stores text, keys or headers. Shown in Settings → Agent → Cost controls with a Clear button. File: `files/request-audit.jsonl` (rotates at 512 KB).

### Spending controls
- Per-task limits: tokens, cost, minutes (existing) plus **requests** (new). Economy/Balanced/Performance set a default request cap per run (60/120/250).
- **Daily and per-chat USD limits** with a warning at 80% (`SpendingLimits`, `SpendLedger`). Reaching a limit pauses the task (status: awaiting authorization). Resuming it by hand is the explicit override for that task; automations never get it.
- Spending limits are deliberately **not** in the agent-adjustable settings catalog, so the model cannot raise them. Profile and context budget are adjustable only through the existing sensitive-setting approval.
- Costs are labeled as estimates from token counts and catalog prices. The ledger is `files/spend-ledger.json`.

### Usage dashboard (existing Usage screen, extended)
Already present: requests, total/fresh/cached/cache-write/output tokens, cache hit rate, estimated cost, by provider/model, Today/1 week/1 month/Lifetime. Added: input and output per request, cost per request, share of requests with **provider-reported** cache counts (the rest are app estimates), and the ten largest conversations with tokens, requests, hit rate and cost.

### Autonomous execution
- **Loop guard** (`LoopGuard`): an identical tool call (same name and arguments) that returned the same result three times is blocked with a note pointing to the earlier result; after three blocks the model is told to stop and report the blocker. Polling tools (`subagent_wait`, `bg_list`, …) are exempt.
- Existing infrastructure reused: task checkpoints and resume (`TaskControlStore`), pause reasons, bounded provider retries, cancellation.

### Android diagnostics
- New bundled skill `android-diagnostics` with `scripts/diagnose.sh`: read-only (never deletes, kills, installs, writes settings or calls `su`). Topics: storage, large-files, app-cache, crashes, cpu, memory, battery, background, network, apps, app-version, root, access, apk-install, logcat, all. Writes a full report to `.harness/diagnostics/reports/` and prints a short summary; sections needing Shizuku/ADB/root are listed as unavailable instead of failing.
- The skill text requires preview (dry run) → `ask_user` → normal approval card → re-measure for any fix.

### Provider reliability (audit result)
- `OpenAiCompatProvider` already reads cached tokens from `prompt_tokens_details.cached_tokens`, DeepSeek's `prompt_cache_hit_tokens`, `cache_read_input_tokens` and others, and requests `stream_options.include_usage`.
- Fallback routing is opt-in, limited to user-chosen targets, re-checks consent before every hop and shows "switched to <provider> · <model>". No silent switch to another model exists. No change was needed.

### CI and signing
- `nightly.yml` and `pr-build.yml` can restore `signing-keys/debug.keystore` from an optional `DEBUG_KEYSTORE_BASE64` secret; without it nothing changes. No key is generated.
- Scheduled nightly runs skip the build when `main` has no commit in the last 26 hours.
- No GitHub Actions run was triggered by this work.

## Test results (this container, JVM unit tests only)

| Run | Result |
| --- | --- |
| Baseline (before changes) | 2,602 tests, 2 failed, 4 skipped |
| After all changes (final full run, 2026-12-10) | 2,640 tests, 2 failed, 4 skipped |

The 2 failures are the same `PickedFolderAccessTest` cases before and after. They are environmental: the container runs as root (uid 0), which ignores `setReadable(false)`/`setWritable(false)`. Expect them to pass on CI and on a non-root machine.

Test categories:
- **Unit (JVM), run here**: everything above, including the new tests `ToolOutputDigestTest`, `PromptLayoutTest`, `ExecutionProfileTest`, `BatchedHygieneTest`, `SpendingControlsTest`, `RequestAuditTest`, `LoopGuardTest`, `StatsDataTest` (extended) and `RequestCostBenchmarkTest`.
- **Script smoke test, run here (Linux, not Android)**: `diagnose.sh` storage/memory/network/logcat/all and the unknown-topic path; Android-only commands degrade to "unavailable" as designed.
- **Integration / emulator**: not run (no emulator in this container).
- **Physical device**: **not run**. Everything below under "Needs device verification" is unverified.

## Benchmarks

Saved report: `docs/benchmarks/request-cost-benchmark.md` (regenerate with `./gradlew :app:testDebugUnitTest --tests '*RequestCostBenchmarkTest'`; output lands in `app/build/reports/request-cost-benchmark.md`).

Method: simulated workloads through the real request builder and real OpenAI-compatible serialization; tokens are chars/4; cache is modeled as DeepSeek-style longest common prefix with the previous request; prices are the app's table for `deepseek-v4.1-flash` at peak rate. Rounds are held equal, so this measures request construction, not task success.

| Strategy | Input tokens vs before | Uncached input vs before | Modeled cache hit | Est. cost vs before |
| --- | ---: | ---: | ---: | ---: |
| Performance | +35% | −76% | 90.1% | −71% |
| Balanced (default) | −25% | −85% | 88.8% | −81% |
| Economy (Lite Agent) | −75% | −93% | 83.9% | −90% |

Before: 43.7% modeled hit, $2.74 across all workloads. Long autonomous task average input per request: 107K before, 65K Balanced, 21K Economy.

Against the 70–90% target: billable (uncached) input fell 76–93% and estimated cost 71–90% in this simulation. Raw input tokens fell 25% (Balanced) and 75% (Economy); Performance sends more raw tokens because it keeps more history, but nearly all of it is cached. These are simulated results; real provider-reported cache hit rates still need to be read from the Usage screen after real tasks.

## Build and install

Local build used here: JDK 21, Android SDK at `/opt/android-sdk` (platforms;android-37.0, build-tools 37.0.0), Gradle 9.7.0, no NDK.

```
export ANDROID_HOME=/path/to/sdk
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleDebug   # app/build/outputs/apk/debug/app-debug.apk
```

- Without NDK 27.2.12479018 the native local-model library (`libharness_local.so`) is skipped; the APK builds but on-device GGUF inference is missing. CI installs the NDK.
- The debug APK built in this container (121.5 MB) is signed with a key generated by this container's toolchain, **not** your key. Do not install it over your existing copy: Android will refuse with `INSTALL_FAILED_UPDATE_INCOMPATIBLE`, and uninstalling first deletes the app's data.
- **To get an APK that updates in place**: build where `signing-keys/debug.keystore` (the key that signed your installed copy) exists, or add it as the `DEBUG_KEYSTORE_BASE64` repository secret (`base64 -w0 signing-keys/debug.keystore`) and run the Debug build workflow manually on this branch. The keystore must be a standard debug keystore (alias `androiddebugkey`, passwords `android`); if yours differs, the `signingConfigs.debug` block in `app/build.gradle.kts` needs its alias and passwords.
- Debug builds use `com.androidharness.app.debug`; release builds use `com.androidharness.app` and are signed with the same debug config (alpha distribution).

## Known issues and limits

- New UI strings (`strings_cost_controls.xml`) are English only and marked `translatable="false"`; they need translation into the 21 supported locales before being made translatable.
- Spending limits act between requests: one in-flight request can overshoot a limit by its own cost.
- Cost figures are estimates from catalog prices, not provider invoices.
- Lite Agent mode has no `task` (subagent) tool and no browser tools by design.
- `diagnose.sh` uses `dumpsys`; most system-wide sections need Shizuku/ADB shell or root.

## Needs device verification (Pixel 10 Pro Fold)

1. Install over the existing copy with the matching key; settings, chats and API keys remain.
2. Settings → Agent → Cost controls: switch profiles and budgets; set a daily limit of $0.01 and confirm a task pauses and resumes with permission.
3. Run a multi-step task on DeepSeek or OpenCode Go and check the Usage screen: cache hit rate, provider-reported share, per-conversation rows.
4. Request audit: header breaks should be near zero within a turn.
5. `android-diagnostics` with and without Shizuku.
6. Loop guard: a repeated failing command is blocked on the fourth identical run.
7. TPU work is on its own branches and is unverified on hardware; do not claim Tensor TPU acceleration until it has run on the device.

## Exact continuation point

All milestones above are committed and pushed. Next, in order (also tracked in `docs/DEV_CHECKLIST.md`):
1. Device verification list above (needs the phone).
2. Translate `strings_cost_controls.xml` and flip `translatable` back on.
3. Per-task (not only per-conversation) usage rows: `usage_events.turnId` exists; group by it in a new query.
4. Optional model routing for cheap sub-steps (compaction, titles) only when explicitly configured by the user.
5. Backend capability health card (shell/root/Shizuku/wireless ADB/Termux) reusing `env_status` data.
6. TPU: follow `docs/TENSOR_TPU_HANDOFF.md` on `feature/litert-tpu`; keep it isolated from this branch.
