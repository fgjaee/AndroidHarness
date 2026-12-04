package com.androidharness.app.local

import com.androidharness.app.llm.ProviderConfig
import com.androidharness.app.llm.ProviderType
import com.google.mlkit.genai.prompt.GenerateContentRequest
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.ImagePart
import com.google.mlkit.genai.prompt.ModelPreference
import com.google.mlkit.genai.prompt.ModelReleaseStage
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generationConfig
import com.google.mlkit.genai.prompt.modelConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Optional system-provided Nano models, distinct from the file-backed TPU engine. */
internal object NanoProvider {
    private val variants = listOf("nano-preview-fast", "nano-preview-full", "nano-stable-fast", "nano-stable-full")
    fun isNano(id: String) = id in variants
    val configs = variants.map { id ->
        val name = id.removePrefix("nano-").replace("-", " ")
        val providerId = LocalModelCatalog.PROVIDER_PREFIX + id
        ProviderConfig(providerId, "AICore · Gemini Nano $name", ProviderType.OPENAI_COMPAT,
            "local://$id", providerId)
    }

    suspend fun complete(id: String, prompt: String, image: ByteArray?, cap: Int): String = withContext(Dispatchers.IO) {
        require(isNano(id))
        val cfg = generationConfig {
            modelConfig = modelConfig {
                releaseStage = if (id.contains("-preview-")) ModelReleaseStage.PREVIEW else ModelReleaseStage.STABLE
                preference = if (id.endsWith("-full")) ModelPreference.FULL else ModelPreference.FAST
            }
        }
        val client = Generation.getClient(cfg)
        val state = client.checkStatus()
        check(state == 3) {
            when (state) {
                1 -> "Gemini Nano is downloadable. Enable and download this variant in AICore settings."
                2 -> "Gemini Nano is downloading in AICore."
                else -> "This AICore model variant is unavailable on this device."
            }
        }
        val text = TextPart(prompt)
        val builder = if (image != null) GenerateContentRequest.Builder(ImagePart(image), text)
            else GenerateContentRequest.Builder(text)
        builder.maxOutputTokens = cap
        // AICore enforces its own foreground policy. Never claim a forced accelerator.
        client.generateContent(builder.build()).candidates.firstOrNull()?.text.orEmpty()
    }
}
