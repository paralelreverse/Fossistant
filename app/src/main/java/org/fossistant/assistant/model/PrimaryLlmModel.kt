package org.fossistant.assistant.model

/**
 * Inference runtime for a primary model.
 * - [LITERT_LM]: Google LiteRT-LM (`.litertlm` bundles), GPU via OpenCL / ML Drift.
 */
enum class LlmRuntimeEngine(val badge: String) {
    LITERT_LM("LiteRT")
}

/**
 * How a model file gets onto the device.
 * - [BUNDLED]: inside the full APK; unpacked to private storage on first launch and reused by slim updates. Slim
 *   downloads it.
 */
enum class ModelDelivery { BUNDLED }

/**
 * Primary on-device language models. New, more capable small models only need an entry here: the runtime,
 * context size and capabilities are data, so the rest of the app (routing, tools, chips, voice) is unchanged.
 */
enum class PrimaryLlmModel(
    val filename: String,
    val displayName: String,
    val ramBadge: String,
    val minBytes: Long,
    val supportsThinking: Boolean,
    val supportsVision: Boolean,
    val runtimeEngine: LlmRuntimeEngine,
    val shortDescription: String,
    val detailedExplanation: String,
    val delivery: ModelDelivery = ModelDelivery.BUNDLED,
    val supportsTools: Boolean = true,
    /**
     * The context window starts at [startContextTokens] (8K by default, leaving ample room past the system prompt
     * and tool schemas without an immediate first-turn reload while keeping KV-cache allocation half of 16K), and
     * doubles automatically whenever less than 2K tokens remain free, up to [maxContextTokens] (16K on <12 GB RAM,
     * 32K otherwise).
     */
    val startContextTokens: Int = 8192,
    val maxContextTokens: Int = 32768,
    /** Where to get the file (shown when it has to be imported). */
    val sourceUrl: String = "",
    /** The .litertlm bundle includes a multi-token-prediction drafter (LiteRT speculative decoding). */
    val hasMtpDrafter: Boolean = false,
    /** Takes voice prompts as recordings (Gemma Voice Input). */
    val supportsAudio: Boolean = false,
    /**
     * Download for APKs that don't carry the model (slim). The file is streamed straight into private storage,
     * so the phone keeps exactly one copy. [downloadSha256] pins the exact build (for Gemma: the one the full APK
     * bundles); empty skips the hash check. The URL must name a fixed revision, never `main`: files there get
     * replaced, and every new download then fails the check.
     */
    val downloadUrl: String = "",
    val downloadSizeBytes: Long = 0L,
    val downloadSha256: String = ""
) {
    GEMMA_4_E2B(
        filename = "gemma-4-E2B-it.litertlm",
        displayName = "Gemma 4 E2B",
        ramBadge = "1.87GB",
        minBytes = 1_500_000_000L,
        supportsThinking = true,
        supportsVision = true,
        runtimeEngine = LlmRuntimeEngine.LITERT_LM,
        shortDescription = "Google Gemma 4 E2B (GPU • ~1.9GB RAM)",
        detailedExplanation = "Google's 2B model. The best choice for alarms, calls, media and other phone actions. Also sees photos and can hear your voice directly.",
        hasMtpDrafter = true,
        supportsAudio = true,
        // The 2026-12-14 build, with the MTP drafter (the same bytes as the two parts in the full APK:
        // 1_293_942_784 + 1_187_889_152). Phones that already have the 2_588_147_712-byte build keep using it.
        downloadUrl = org.fossistant.assistant.BuildConfig.GEMMA_MODEL_URL,
        downloadSizeBytes = 2_481_831_936L,
        downloadSha256 = "3bbd6af6e175fec302cf1a0ebbbf13a0dd15a446215e20abec980042d9f27415"
    );

    companion object {
        /**
         * Models earlier versions could download and this one no longer has. Their files are deleted at start-up,
         * so an update gives their space back.
         */
        val REMOVED_MODEL_FILES = listOf("LFM3-VL-2B_int4_32k.litertlm")

        fun fromName(name: String?): PrimaryLlmModel = entries.firstOrNull { it.name == name } ?: GEMMA_4_E2B
    }
}
