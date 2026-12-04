# Tensor G5 TPU integration — alpha 1

Base: upstream AndroidHarness 2fa9aa7f876a581df579b766f745e834241c54e9.
Branch: feature/litert-tpu.

Native LiteRT-LM 0.18.1 and the Google Tensor runtime 2.3.0 (Google Maven) are pinned. No third-party binary is copied. The fork's application ID is com.androidharness.app.tpu (debug: com.androidharness.app.tpu.debug); minimum SDK is 29. Existing app remains separate.

Local models → My models → Import Tensor G5 .litertlm. Import a precompiled _Google_Tensor_G5.litertlm file; the original is retained. Select the model normally. Requests route to Backend.NPU with no fallback. Existing tool approvals and tool execution remain in Harness; LiteRT automatic tool execution is disabled. Tool schemas and results are translated by the adapter.

Scope: experimental text and native tool calls only; vision, LiteRT token-usage accounting, benchmarks, adjustable TPU presets and AICore are not implemented. Runtime compatibility, context capacity, cancellation, tool use and installation are unverified on device. No claim of successful build until CI completes.

Build: run existing Debug build workflow manually against feature/litert-tpu, or use ./gradlew :app:assembleDebug. The original upstream workflow only automatically builds pushes to main. Do not publish upstream GPU runtime artifacts. Verify the APK includes the Tensor dispatch library and the LiteRT JNI library before device testing.

References: https://github.com/google-ai-edge/LiteRT-LM/tree/v0.18.1 and https://github.com/google-ai-edge/litert-samples/tree/main/skills/litert-google-tensor.
