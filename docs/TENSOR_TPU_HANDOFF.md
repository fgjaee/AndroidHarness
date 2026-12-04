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
