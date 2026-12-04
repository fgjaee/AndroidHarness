# Tensor G5 TPU integration — alpha 1

Base: upstream AndroidHarness 2fa9aa7f876a581df579b766f745e834241c54e9.
Branch: feature/litert-tpu.

Native LiteRT-LM 0.18.1 and the Google Tensor runtime 2.3.0 (Google Maven) are pinned. No third-party binary is copied. The fork's application ID is com.androidharness.app.tpu (debug: com.androidharness.app.tpu.debug); minimum SDK is 29. Existing app remains separate.

Local models → My models → Import Tensor G5 .litertlm. Import a precompiled _Google_Tensor_G5.litertlm file; the original is retained. Select the model normally. Requests route to Backend.NPU with no fallback. Existing tool approvals and tool execution remain in Harness; LiteRT automatic tool execution is disabled. Tool schemas and results are translated by the adapter.

Scope: experimental text and native tool calls only; vision, LiteRT token-usage accounting, benchmarks, adjustable TPU presets and AICore are not implemented. Runtime compatibility, context capacity, cancellation, tool use and installation are unverified on device. No claim of successful build until CI completes.

Build: run existing Debug build workflow manually against feature/litert-tpu, or use ./gradlew :app:assembleDebug. The original upstream workflow only automatically builds pushes to main. Do not publish upstream GPU runtime artifacts. Verify the APK includes the Tensor dispatch library and the LiteRT JNI library before device testing.

References: https://github.com/google-ai-edge/LiteRT-LM/tree/v0.18.1 and https://github.com/google-ai-edge/litert-samples/tree/main/skills/litert-google-tensor.

## Full-version delivery gate (2026-12-04)

The alpha is an internal development checkpoint, not the user's deliverable. The goal is full AndroidHarness functionality with native on-device LiteRT inference on Pixel Tensor G5, without a separate server, cloud quota, or laptop. Do not hand the user intermediate APKs or require repeated manual smoke tests.

Before presenting an installable build as ready:
- Preserve existing GGUF CPU/Vulkan and agent functionality, settings, project handling and existing permission/approval paths.
- Support native precompiled Tensor G5 .litertlm model import, model selection, load/unload, cancellation, and truthful accelerator reporting; never silently fall back.
- Implement screenshot/image input for supported multimodal models, including correct message/media ordering; report explicitly when a model lacks vision.
- Complete tool schema conversion, tool-call validation, multiple tool responses, conversation continuity and error handling through the existing Harness tool dispatcher. Native automatic tool execution must stay disabled.
- Integrate appropriate context/output limits, memory lifecycle, usage reporting where supported, and TPU-specific performance information.
- Add AICore as a distinct optional provider if supported by its public SDK; do not represent AICore foreground restrictions as solved or assume it can run unattended. Native LiteRT TPU is the primary automation backend.
- Verify side-by-side APK package identity, provider authorities, signing/update behavior, and ordinary upstream functionality.
- Compile and run focused regression checks in CI; verify packaged native libraries. Hardware inference, vision, and tool use must not be claimed as verified until exercised on a compatible device.
- Consolidate necessary device validation into one short end-to-end check, not a sequence of interim user installations.

First CI run 47332236865 failed during Android SDK/NDK installation, before compilation. No APK was produced. Resolve the actual setup error as part of the final build; do not describe this as a failed TPU runtime test. No new partial APK is being requested by the user.

## Development checkpoint 2 — 2026-12-04

Implemented since alpha 1 (source changes, not yet verified):
- LiteRT vision: ordered screenshot/media markers are converted to ImageBytes; CPU vision encoder is selected only when needed, while the language model remains on explicit Tensor TPU. Model-specific image/role support is still to be validated; no CPU language-model fallback.
- TPU generation statistics: native benchmark counters feed usage events when available; decode speed is displayed in model status. Added a standalone short benchmark for each imported Tensor model. GGUF thread-tuning benchmark excludes LiteRT models.
- TPU settings: restored memory/context/output/thinking controls; hidden GGUF-only CPU/GPU and speculative controls.
- AICore ML Kit Prompt SDK: distinct preview/stable FAST/FULL local providers. Supports text and at most one image. Native tool calling is not exposed by this integration, and it explicitly refuses agent-tool requests; use the LiteRT model for automation. Backend selection remains controlled by AICore, with system foreground restrictions. Availability and download state are checked before generation.
- Added regression cases for missing/reported usage and distinct Nano provider identities. Existing dispatcher validation remains in use; no direct tool execution from LiteRT.
- CI: initial failure was missing platforms;android-37. Build now tries installed SDK 37 or SDK manager preview channels, then attempts SDK 36 with an explicit warning if 37 is unavailable. Target remains SDK 36. SDK 36 may not satisfy upstream dependency metadata; resolve any such failure from CI logs. Run unit tests, assemble, and inspect native library packaging; build checkout is pinned to the triggering commit.

Remaining gates: successful compile/test/package, device-side model and vision support, parallel-tool result semantics, cancellation, AICore availability, package/signing identity, background behavior. No user-ready APK has been delivered. First build did not reach compilation; subsequent CI runs are internal only.

## CI correction — December 4
Run 47340513422 reached :app:checkDebugAarMetadata but failed because 18 dependencies require compile SDK 37 and the previous workflow fell back to 36. SDK package names now include the minor version: platforms;android-37.0. Workflow commit 1345645ed56c27c5fef2191839749d031f5d60ad installs that official SDK package, creates the compatibility directory symlink if needed, verifies android.jar and removes the SDK 36 fallback. No dependency downgrades or AAR metadata bypasses. Source compilation and device validation remain unverified.

## CI correction — build 3
Run 47350509599 successfully installed SDK 37 and the NDK and reached Kotlin compilation. The logged compiler error was at LiteRtTpuRuntime.kt:173:62: Conversation.getBenchmarkInfo() requires ExperimentalApi opt-in. Commit d853357947e22143ccf3ac1690a423e318213b7a adds the scoped @OptIn(ExperimentalApi::class) to generate(), retaining benchmarking and all other functionality. A successful build and hardware validation remain outstanding.

## Upstream LiteRT history review — December 4
Official main (2fa9aa7) supports GGUF/safetensors and CPU/Vulkan; NPU driver discovery explicitly does not execute inference. Upstream commits e9bc7bd90bc8ad54f8875e4578d90de3e11ebb06 and 46cdaa4e4e5ed339d94bdafb103f648f73ffced4 on October 28 remove/clean up LiteRT catalog remnants. Inspected release tags v2.4-release through v2.9-release: their model format enums only list GGUF and SAFETENSORS and app Gradle files do not declare LiteRT. Thus historical experimental support/remnants are established, but a working shipped LiteRT/TPU backend is not established. No stated reason for removal was located in searched commit messages, issues, PRs or release documentation. Do not infer that upstream had functional Tensor G5 or tool calling through LiteRT. Our fork retains the current baseline and uses official pinned dependencies. Keep the native dispatch packaging, no silent language-model CPU fallback, model capability/vision checks, tool validation and cancellation/device checks as explicit acceptance gates. No inference source changes made on the basis of unverified historical assumptions.

## CI correction — build 4
Run 47364090443 passed Kotlin compilation and executed 2,605 tests; 30 failures were exclusively LocalizationResourcesTest. The new settings_local_models_format_litert string was translatable but had no localized entries. Commit c6fe0fa25a90d34d35f078b79259380364cdfb9b makes the label the invariant technical name "LiteRT-LM / TPU" (nontranslatable); the experimental warning remains elsewhere. No tests disabled, no inference functionality removed. The full suite and APK packaging still require successful verification on the next run.

## Vulkan install HTTP 404 — December 4
Installed TPU debug build attempted to fetch a content-addressed Vulkan artifact from the upstream developer's AH-GPU-Runtime release; our fork generates a different checksum and does not publish that exact file upstream. Fix: bundle both generated 64-bit Vulkan gzip packages in the APK, install offline using the existing bounded extraction, size, hash and read-only checks, remove WorkManager network requirement, and verify both APK asset manifests and payloads in CI. Version 4.1-tpu-dev.3 (42). Existing app data is retained on update with the same debug signer. GPU installation and hardware inference still need device confirmation; the TPU does not require Vulkan support.

## Vulkan asset packaging correction
Run 47377303486 completed :app:testDebugUnitTest and :app:assembleDebug successfully in 21m 1s, but APK inspection could not find the .so.gz asset specified by the embedded manifest. Android's asset packaging tooling can strip the .gz suffix and transparently decompress gzip assets. The fix retains the manifest's original content-addressed name and exact gzip bytes, but bundles them as <asset>.pack and uses that same suffix in the installer and APK verifier. Hash and size checks remain unchanged. Gradle cache writes enabled on this feature branch; prior run reported zero entries restored/saved with cache-read-only defaults. Changes staged on fix/vulkan-asset-packaging without triggering another build, to conserve the user's Actions minutes. The actual failed APK was not uploaded, so the exact transformed filename was not inspected; final packaging remains unverified.
