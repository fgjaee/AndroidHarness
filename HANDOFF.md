# AndroidHarness fork — development handoff

Last updated: 2026-12-17. Read this first, then `docs/DEV_CHECKLIST.md`.

## Debug APK version identity — 2026-12-17

User confirmed the older APK was installed during the Maps test because both packages reported `4.1 (41)`. Published Debug build workflow APKs now use `4.1-dev.<run number>.<attempt>-<commit>` and an increasing versionCode of `1000 + run_number * 100 + run_attempt`. The workflow verifies the embedded APK identity before upload. Release version, package IDs and permanent signing key are untouched. Local/PR debug builds without explicit stamping retain the base version and therefore cannot update a higher-version published APK without stamping or a downgrade; use the Debug build artifact for device updates. Rerunning an older workflow run does not supersede a newer run. User should install 3174561 to test adjustable zoom if desired; newer versioned build pending.

## Multi-step Maps test — 2026-12-17

User report: launched Google Maps, searched Tokyo Tower, enabled Satellite, and zoomed in. Layers map-type controls initially ignored taps/long presses/swipes while Traffic toggled; the agent used Settings to force-stop Maps and relaunched. The agent reported `zoom_percent` absent and substituted `pinch_out`; the tested APK version/tool schema is unconfirmed. Commit `3174561` does declare `zoom_percent`, and signed debug run 50079411274 passed. Verify installed version and start a fresh run before diagnosing a schema regression. The test was interrupted by an incoming Wi-Fi call which was accidentally answered, subsequently ended, and Maps restored. Rotation dispatch was interrupted and not verified; default map type restoration was not completed. Reconnect was correctly refused while device locked. Last verified state: Maps / Tokyo Tower / Satellite / zoomed in.

Next priorities: (1) verify installed build and adjustable zoom independently; (2) retest Layers sheet without force-stop or other settings changes, capture actual observation tree/element bounds and action arguments if taps fail; (3) investigate unexpected foreground app and overlay handling, especially call UI, with explicit target-app scope and no answering/declining calls during unrelated tasks; (4) distinguish recoverable interruption/retry from terminal action failure; (5) finish satellite-to-default and rotation verification on a fresh unlocked session. Do not treat successful tool dispatch as verified UI change. No code changes or new APK in this documentation update.

## Zoom retest and adjustable precision — 2026-12-17

Device report on signed build `8be76c4`: both native `zoom_in` and `zoom_out` visibly succeeded at x=500, y=1100, duration_ms=500, with fresh observation IDs. The first stale-observation attempt was rejected; re-observation recovered correctly. Zoom-in changed Tokyo Tower street view into building-footprint close-up; zoom-out exposed Imperial Palace, Tokyo Station, Rainbow Bridge and Tokyo Bay. Native zoom in/out, rotation and two-finger panning are now device-verified by the user's reports. The fixed original 6:1 contact-separation ratio caused a very large map change; exact app zoom ratio was not measured.

Added bounded `zoom_percent` (125–600; finger separation ratio times 100, not actual map zoom percentage). Example: 150 = 1.5:1, 200 = 2:1, 600 = 6:1. Default for explicit zoom actions is now 200; legacy physical pinch commands default to 600. Geometry tests check requested ratios, inverse gestures, and foldable edge protection. Next device test: `zoom_in` and `zoom_out` with zoom_percent=150, duration_ms=500, intermediate scale and fresh observations. App-specific zoom sensitivity and this refinement are not yet device-verified.

## Live Google Maps test — 2026-12-17

User-reported test on DeepSeek Flash, Balanced profile, 32.8K context: rotation reached a reported 44° against a 45° target, two-finger swipe visibly panned near Kikaishinko Kaikan, and one zoom direction visibly changed the Tokyo Tower map. The other reported pinch direction did not visibly change the map after two attempts (one 800 ms). Actual tool arguments and before/after map scale were not supplied, so neither a failed physical direction nor a gesture-engine defect is established. The report used the opposite zoom/pinch terminology from the existing implementation.

Added explicit `zoom_in` (spread fingers) and `zoom_out` (contract fingers) action aliases; kept legacy physical names unchanged (`pinch_out` = zoom in, `pinch_in` = zoom out). Added alias and contraction-geometry unit tests. Next: run a short isolated bidirectional zoom test at intermediate map scale, capture fresh observations before/after each action and report exact action arguments and visible scale/landmarks. Do not use shell, root or ADB for this native-tool test. The screenshot also showed repeated context compactions (eight visible), 27 tool calls, two tool failures of unspecified cause, and 2m46s elapsed. Track separately; compaction cause and individual tool failures are not established.

See [integration handoff](docs/OpenPhoneUse-HANDOFF.md).

## Phone Agent Lite mode regression — 2026-12-17, ChatGPT

User reported that the successful initial integration APK did not expose any phone tools in Lite Agent mode. Root cause: `ExecutionProfiles.LITE_TOOLS` omitted all three tools, so AgentEngine filtered them out. Added the three native tools to the Economy allowlist and concise Lite prompt guidance; expanded the registry-source test to include the phone package and added a regression test. No change to the existing run consent, accessibility availability, workspace or Plan-mode checks. Existing build #6 passed, but the fix needs a new APK and device confirmation. Until installed, choose Balanced and retry the test with the accessibility service enabled.

## OpenPhoneUse integration — 2026-12-16, ChatGPT

Branch: `feature/google-drive`, base `3280b7b`. Imported the upstream screen tree/compression, occlusion and gesture geometry at revision `de9fb5dd645c2c9c1ef338f6e4e2f95019bb44ad` with MIT notice. Added AndroidHarness Phone Agent accessibility service and existing-agent tools `phone_start`, `phone_observe`, `phone_action`. Existing models, memory, automation, MCP, shell and signing infrastructure preserved. Native concurrent two-finger swipe, pinch and rotation are now available through the agent, alongside taps, launch, text and navigation. Run-scoped consent, fresh observation IDs and foreground revalidation are enforced. See [detailed handoff](docs/OpenPhoneUse-HANDOFF.md) for capabilities, current limitations, and test plan. This is an initial integration; build and device verification pending. No change to signing or main.

## Long-running Code reliability — 2026-12-14, ChatGPT

Branch `feature/google-drive`, base `113bbd8`. Owner's long local build suffered repeated compaction and a timed-out question incorrectly assuming the owner would drop in an input file. Extended existing mechanisms instead of replacing the agent:
- TaskProgressCheckpoint reconstructs bounded recent tool outcome evidence from the existing durable transcript on Resume and updates after committed results and steering. The latest failure, actual call IDs and active goal remain in model context independent of summary prose. No extra project files, raw credential logging or new authority. This is evidence of tool outcomes, not automatic completion detection; goal verification is still the existing /goal mechanism. A different chat is not automatically linked to this task.
- Apply context relief earlier and keep reductions even when they are insufficient to avoid compaction. Previously digested tool results can be tightened with original retrieval ID and bounded error excerpts. Full saved tool output is unchanged.
- Rapid pressure after a summary uses a local extractive rollover with the recent exchange boundary intact rather than repeatedly paying for model summaries. Normal older-history compaction remains model-based; full original history is kept. Does not guarantee the smallest model window can fit every request.
- Canonicalize tool argument JSON ordering for loop detection, reset the blocked streak on evidence of progress, and pause after six blocked calls without progress rather than letting the agent burn through repeated blocked requests.
- Suppress automatic recommended answers when text indicates a human upload, manual file transfer, credential/access prerequisite or waiting on a person. The heuristic is intentionally conservative; it is not a new file permission grant. An automatically selected answer is not evidence that a prerequisite was provided.
- Add tests for the journal, repeated pressure, loop signatures and pause, re-tightening tool output and human prerequisites. Full Android build and on-device validation remain pending. No signing changes, workspace isolation bypass, or unrelated KJMOD source edits. Owner's APKM can be imported with the file picker or a separately authorized Downloads workspace; the existing path guard is not disabled.

## Active Code task recovery — 2026-12-14, ChatGPT

Branch: `feature/google-drive`, base `e08da9e`. Owner observed DeepSeek Flash pause after both oversized-summary attempts, and DeepSeek V4 Pro lose the build objective after compaction. The previous capacity retry still threw after two failures, and the in-run request depended on model-generated history after the original prompt was compacted. Automatic Code compaction now falls back to a bounded, explicitly incomplete extractive checkpoint on repeated summary capacity failures or non-reducing merge rounds; never accepts partial provider output. Latest exchanges remain in context and original DB messages are retained by the existing compaction transaction. RunManager includes the durable active user request alongside existing pins, bounded for the context budget, with later user instructions taking precedence. No provider switch, fabricated tool outcome, permission change, or automatic retry of side effects. Filtering, transport, cancellation and task budgets retain their failure semantics. Manual compaction and normal Chat keep existing behavior. Added focused regression cases. Android compilation and device verification pending; no release build or signing change authorized. Verify with a long Code build, a forced oversized summary, repeated compactions and Resume; check the original objective survives and full history is readable. This does not guarantee recovery when the model cannot fit even the minimum context or when an unrelated provider/build failure occurs.

## Context compaction recovery — 2026-12-12, ChatGPT

Target branch: feature/google-drive (base aec369d). Owner reported GLM-5.3/OpenCode Go incomplete summary (length) and earlier DeepSeek oversized summary pausing active Code tasks. Actual cause in HistoryCompactor: one 4,096-token maximum summary request, hard rejection of length/oversize, no capacity retry. Added one automatic per-chunk capacity retry with shorter requested text, up to 8,192 output tokens, and conservative context headroom reserved before chunking. Buffer remains bounded; terminal/usage events still consumed. Partial summaries are discarded, successful earlier chunks retained within the run, original history remains intact if recovery fails. Filtering, transport errors, task budget and cancellation are not swallowed. Added focused regression cases for length, oversize, budget, usage and filtering. Full Android build/device behavior pending CI and installation. Existing permanent APK signing workflow unchanged. No change to model or agent permissions.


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
| `14ddb33` | HANDOFF.md, development checklist, saved benchmark report |
| `4e15f9e` | Profiles: documented request caps (60/120/250); safeguarded tools kept in Lite mode |
| `18b5c5c` | Side questions, goal checks, Live Mode and hook prompts count toward spending |
| `af12ab4` | Usage screen: per-task breakdown from `usage_events.turnId` |
| `6548364` | Opt-in summary model for compaction (cheap substep routing) |
| `f88f76a` | Adaptive context: tighter trimming under pressure, trim before summarizing |
| `c2d6bc8` | Build: optional local sources for the native (NDK) build |
| `0a43c9c` | Environment: backend capability dashboard |
| `f5dc4f3` | Diagnostics: JSON report summaries and troubleshooting playbooks (`/troubleshoot`) |
| `ef2632e` | Localization of every new string into the 21 app languages |
| `6a423c7` | HANDOFF.md and checklist update for the second round |
| (this commit) | Automation planner requests counted in usage and daily spend |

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

## Second round (items 1–13 of the follow-up request)

### 1. Per-task usage (`af12ab4`)
`usage_events.turnId` is now grouped by `SessionDao.taskUsageBetween` (session, turn, provider, model). The Usage screen has a **By task** card: the ten costliest tasks in the period, labeled with the first line of the prompt that started them (first 160 chars read in SQL, 80 shown), with tokens, requests, cost per request and cache hit rate. Side questions (`btw:`), goal checks (`goal:`) and Live Mode (`live:`) are grouped per chat under their own label instead of appearing as tasks. Logic in `ui/stats/StatsData.kt` (`taskBreakdown`), tested in `StatsDataTest`.

### 2. Backend capability dashboard (`0a43c9c`)
Settings → Environment opens with **What the agent can run**: one row each for the app shell, the Linux environment (Termux packages), Shizuku, Wireless ADB and root, with live state (Ready / needs action / unavailable), what it unlocks and the next step. Read only: it never requests access; **Check again** re-probes connections like the Troubleshooting page does. The same summary is appended to `env_status` so the agent sees it. An external Termux app is detected through a `<queries>` entry for `com.termux` and reported separately (its files are private to Termux). Logic in `data/env/BackendCapabilities.kt` (`BackendCapabilitiesTest`, 7 tests). The row texts are English: they are shared with the agent-facing `env_status` output.

### 3. Opt-in cheap substep routing (`6548364`)
Settings → Agent → Cost controls → **Summary model (optional)**, off by default. When the user picks a provider and model, compaction summaries use it, with the context window capped at 64K. It is skipped, and the chat's own model summarizes with a visible notice, when the model has no key, is unavailable, fails, or costs more than the chat's model by catalog price (`SubstepRouting.decide`, 6 tests). It never escalates to a more expensive model and never changes the chat's main model. Fallback routing is disabled inside the summary call.

### 4. Adaptive context and request reduction (`f88f76a`)
`ContextPressure`: when the last request used 60% or more of the compaction threshold, old tool outputs are trimmed harder (fewer recent outputs kept in full, smaller stale and fresh limits). Before a non-chat run compacts, a relief pass dedupes repeated identical tool outputs (≥400 chars; the older copy becomes a pointer to the newer one and to `read_tool_output`) and trims old outputs; if that brings the request under 85% of the threshold, compaction (an extra model request) is skipped and a notice says so. Full outputs stay on disk.

Benchmark (all workloads, see `docs/benchmarks/request-cost-benchmark.md`; a new "Repeated inspection" workload was added):

| Strategy | Requests | Input tokens | Modeled cache hit | Est. cost vs before |
| --- | ---: | ---: | ---: | ---: |
| Before (upstream 4.1) | 231 | 18.13M | 43.9% | — ($3.17) |
| Balanced without adaptive trimming | 240 (10 compactions) | 14.20M | 88.9% | −80% |
| Balanced (default, adaptive) | 231 (0 compactions) | 13.20M | 90.4% | −83% |
| Economy (Lite Agent) | 232 (5 compactions) | 4.92M | 86.2% | −90% |
| Performance | 231 | 24.15M | 90.1% | −71% |

On the long autonomous task, Balanced now needs no compaction request (10 before) and costs −87% vs upstream. The benchmark asserts adaptive Balanced never costs more than non-adaptive Balanced.

### 5. Spending and request-limit coverage audit (`18b5c5c`)
| Request source | Before | Now |
| --- | --- | --- |
| Main run requests, in-run compaction, foreground subagents | counted | counted |
| Background subagents | ledger and budget, but not the task's request count | fully counted |
| Side questions (`/btw`), Live Mode | usage stats only | also daily ledger and chat spend |
| Goal checks | tokens only; could run past a spending limit | fully counted; stops with "Goal needs you: <limit>" when a limit is reached |
| Plugin prompt hooks | not recorded at all | recorded, counted against task budget and limits |
| Compaction with the summary model | — | counted like main compaction |
| Retries | counted when the provider reports usage for the failed attempt (that is when it is billed); bounded by the retry policy | unchanged |
| Automation planner (`AutomationAiPlanner`, user-initiated "plan this automation") | not recorded | recorded in Usage (labeled "Automation planning") and charged to the daily ledger; it is not blocked by limits because the user starts it by hand |
| ChatGPT account probe (`ChatGptAccounts`) | not recorded | not recorded (a tiny connectivity check, open item) |

### 6. Profile request caps (`4e15f9e`)
The handoff said 60/120/250 but Balanced and Performance had no cap (0). Now `ExecutionProfile` sets 60 (Economy), 120 (Balanced), 250 (Performance) as named constants, the profile descriptions in the UI say so, and `ExecutionProfileTest` asserts them. A task's own request limit still overrides the profile default, and Resume after a pause is the explicit override.

### 7. Economy mode permissions and capabilities (`4e15f9e`)
Approvals, permission modes and hooks are enforced when a tool executes, not by which tools are offered, so Lite mode's smaller tool list cannot bypass them. Lite mode was missing tools that carry their own safeguards (approval cards, undo history, Android's storage-access prompt); these were added back: `create_dir`, `move_file`, `delete_file`, `file_history`, `file_restore`, `pkg_install`, `pkg_search`, `pkg_list`, `android_sdk_install`, `request_storage_access`, `skills_list`. A test checks every Lite tool name exists in the tool registry; another checks that `task` and browser tools stay out by design.

### 8–9. Diagnostics reporting and troubleshooting templates (`f5dc4f3`)
- `diagnose.sh` writes `<report>.json` next to each text report (schema 1: `topic`, `package`, `device`, `privilege`, `findings`, `unavailable`, `sections` with exit codes, `report`). The agent reads that small summary first; two runs give a before/after comparison. Values are JSON-escaped (tested with quotes and backslashes in the package argument).
- Playbooks in `android-diagnostics/templates/`: storage full, battery drain, app crash, APK install failure, slow or hot phone, network. Each lists the topics to run, how to read the numbers, which fixes are safe, all in preview → ask → act → verify order. `report.md` fixes the report headings (Answer, Device and access, Measured, Inferred, Not checked, Recommended actions, Verification, Files).
- New command `/troubleshoot <problem>` picks the matching playbook, checks `env_status` backend capabilities before using Shizuku or root, and asks one question when the problem is unclear.
- `TroubleshootingTemplatesTest` (4 tests) checks the command parses, every named template exists, every playbook only uses real script topics and keeps the fix order, and runs the script under `/bin/sh` to validate the JSON.

### 10. Localization (`ef2632e`)
All 41 strings added on this branch are translatable and translated into the 21 app languages (formal/informal register matched to each locale's existing strings). Format arguments, `%%` and product names are preserved; resources compile for every locale and `LocalizationResourcesTest` passes (45 tests). Translations were written for this work and have not been reviewed by native speakers.

### 11. NDK-enabled APK (`c2d6bc8`)
- Built here with NDK 27.2.12479018, CMake 3.22.1 and `glslc`: `./gradlew :app:assembleDebug -Pharness.nativeSourcesDir=<dir>` → **BUILD SUCCESSFUL**, last at `6a423c7`. The APK (164 MB) contains `libharness_local.so`, `libllama.so`, `libggml*.so` and `libmtmd.so` for arm64-v8a and x86_64; armeabi-v7a and x86 get the small "unavailable" stub, as upstream designs it. GPU runtime packages are produced under `app/build/outputs/gpuRuntime/debug/`.
- This container could not download GitHub source tarballs (`codeload.github.com` refused for repositories outside this session), so `harness.nativeSourcesDir` was added: an optional Gradle property pointing at local checkouts in `llama/`, `vulkan_headers/`, `spirv_headers/` (pinned revisions from `app/src/main/cpp/CMakeLists.txt`). Without the property the build is unchanged and fetches as before (CI is unaffected).
- **Signing**: the APK built here is signed with this container's auto-generated debug key (SHA-256 `ed510100…13cedb`), not yours. It will not update your installed copy. Your `signing-keys/debug.keystore` is not in the repository or this container; no key was generated or replaced. To produce an updatable APK, build on a machine that has the keystore, or add it as the `DEBUG_KEYSTORE_BASE64` secret and run the Debug build workflow manually (it installs the NDK itself).
- Offline model support: the native library is what lets the app run GGUF models on the device; downloading and running a model still needs the phone.

### 12. Tests and benchmarks added this round
`ExecutionProfileTest` (+2), `SubstepRoutingTest` (6), `ContextPressureTest` (4), `StatsDataTest` (+2), `BackendCapabilitiesTest` (7), `TroubleshootingTemplatesTest` (4), `RequestCostBenchmarkTest` (new workload, adaptive strategy, guard rail).

### 13. Remaining checklist items that need no hardware
Done this round: per-task usage, backend card, substep routing, localization, NDK build. Also done: automation planner usage accounting. Still open without hardware: a CI run on this branch (deferred to save Actions minutes). Everything else open needs the phone.

## Test results (this container, JVM unit tests only)

| Run | Result |
| --- | --- |
| Baseline (before changes) | 2,602 tests, 2 failed, 4 skipped |
| After the first round (2026-12-10) | 2,640 tests, 2 failed, 4 skipped |
| After the second round (2026-12-10) | 2,664 tests, 2 failed, 4 skipped |

The 2 failures are the same `PickedFolderAccessTest` cases in every run. They are environmental: the container runs as root (uid 0), which ignores `setReadable(false)`/`setWritable(false)`. Expect them to pass on CI and on a non-root machine.

Test categories:
- **Unit (JVM), run here**: everything above, including the new tests `ToolOutputDigestTest`, `PromptLayoutTest`, `ExecutionProfileTest`, `BatchedHygieneTest`, `SpendingControlsTest`, `RequestAuditTest`, `LoopGuardTest`, `StatsDataTest` (extended) and `RequestCostBenchmarkTest`.
- **Script smoke test, run here (Linux, not Android)**: `diagnose.sh` storage/memory/network/logcat/all/app-version and the unknown-topic path; Android-only commands degrade to "unavailable" as designed, and the JSON summary parses. Part of this now runs as `TroubleshootingTemplatesTest`.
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

Local build used here: JDK 21, Android SDK at `/opt/android-sdk` (platforms;android-37.0, build-tools 37.0.0), Gradle 9.7.0; NDK 27.2.12479018 and CMake 3.22.1 for the native build.

```
export ANDROID_HOME=/path/to/sdk
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleDebug   # app/build/outputs/apk/debug/app-debug.apk
```

- Without NDK 27.2.12479018 the native local-model library (`libharness_local.so`) is skipped; the APK builds but on-device GGUF inference is missing. CI installs the NDK.
- With the NDK, where GitHub tarball downloads are blocked: `./gradlew :app:assembleDebug -Pharness.nativeSourcesDir=/path/to/native-src`, with `llama/` (llama.cpp at the commit pinned in `app/src/main/cpp/CMakeLists.txt`), `vulkan_headers/` and `spirv_headers/` checkouts in that folder. `glslc` must be on the PATH for the Vulkan shaders.
- The debug APKs built in this container (121.5 MB without NDK, 164 MB with it) are signed with a key generated by this container's toolchain, **not** your key. Do not install it over your existing copy: Android will refuse with `INSTALL_FAILED_UPDATE_INCOMPATIBLE`, and uninstalling first deletes the app's data.
- **To get an APK that updates in place**: build where `signing-keys/debug.keystore` (the key that signed your installed copy) exists, or add it as the `DEBUG_KEYSTORE_BASE64` repository secret (`base64 -w0 signing-keys/debug.keystore`) and run the Debug build workflow manually on this branch. The keystore must be a standard debug keystore (alias `androiddebugkey`, passwords `android`); if yours differs, the `signingConfigs.debug` block in `app/build.gradle.kts` needs its alias and passwords.
- Debug builds use `com.androidharness.app.debug`; release builds use `com.androidharness.app` and are signed with the same debug config (alpha distribution).

## Known issues and limits

- Translations of the new strings have not been reviewed by native speakers. The backend dashboard's row texts are English (shared with `env_status`).
- The summary model's price comparison uses catalog prices; a model missing from the catalog is treated as not cheaper, so the chat's own model summarizes.
- Spending limits act between requests: one in-flight request can overshoot a limit by its own cost.
- Cost figures are estimates from catalog prices, not provider invoices.
- Lite Agent mode has no `task` (subagent) tool and no browser tools by design; tools with their own safeguards are kept.
- `diagnose.sh` uses `dumpsys`; most system-wide sections need Shizuku/ADB shell or root.

## Needs device verification (Pixel 10 Pro Fold)

1. Install over the existing copy with the matching key; settings, chats and API keys remain.
2. Settings → Agent → Cost controls: switch profiles and budgets; set a daily limit of $0.01 and confirm a task pauses and resumes with permission.
3. Run a multi-step task on DeepSeek or OpenCode Go and check the Usage screen: cache hit rate, provider-reported share, per-conversation rows.
4. Request audit: header breaks should be near zero within a turn.
5. `android-diagnostics` and `/troubleshoot` with and without Shizuku; open a `.json` summary.
8. Settings → Environment: the backend card matches reality with Shizuku off/on, Wireless ADB paired/connected, root granted/denied, and with the Termux app installed.
9. Usage screen → By task: a task, a `/btw` question and a goal check appear as separate rows with sensible labels.
10. Summary model: pick a cheaper model, run a long chat to compaction, confirm the "Summarizing with …" notice; then pick a more expensive one and confirm the chat's own model is used with a notice.
11. NDK build: load a small GGUF model offline and run a prompt (needs an APK signed with your key).
6. Loop guard: a repeated failing command is blocked on the fourth identical run.
7. TPU work is on its own branches and is unverified on hardware; do not claim Tensor TPU acceleration until it has run on the device.

## Exact continuation point

All milestones above are committed and pushed to `claude/pensive-cray-vvbmlf`. Next, in order (also tracked in `docs/DEV_CHECKLIST.md`):
1. Device verification list above (needs the phone and an APK signed with your key).
2. When ready, one manual CI run of the Debug build workflow on this branch with `DEBUG_KEYSTORE_BASE64` set, to get an NDK APK signed with your key.
3. Native-speaker review of the new translations.
4. TPU: follow `docs/TENSOR_TPU_HANDOFF.md` on `feature/litert-tpu`; keep it isolated from this branch.
