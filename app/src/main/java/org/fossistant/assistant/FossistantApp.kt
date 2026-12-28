package org.fossistant.assistant

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.fossistant.assistant.engine.AiMemoryManager
import org.fossistant.assistant.engine.FastMultilingualTtsEngine
import org.fossistant.assistant.engine.GemmaLiteRtEngine
import org.fossistant.assistant.engine.MultimodalChunkProcessor
import org.fossistant.assistant.engine.WhisperMultilingualSttEngine
import org.fossistant.assistant.model.BlobMoodTheme
import org.fossistant.assistant.model.HardwareInferenceBackend
import org.fossistant.assistant.model.PrimaryLlmModel
import org.fossistant.assistant.model.WhisperModelChoice
import org.fossistant.assistant.tools.DeviceAndWebToolExecutor

/**
 * Application singleton managing the Gemma 4 E2B engine, Multilingual TTS & Whisper STT engines,
 * Persistent On-Device AI Memory System, and RAM trim callbacks.
 */
class FossistantApp : Application() {

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Emits whenever the user barges in on the assistant in duplex voice mode. */
    val userInterruptions = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 4)

    lateinit var memoryManager: AiMemoryManager
        private set

    /** Saved chats, shared by the main screen and the assistant popup. */
    lateinit var chatHistoryStore: org.fossistant.assistant.ui.ChatHistoryStore
        private set

    lateinit var ttsEngine: FastMultilingualTtsEngine
        private set

    lateinit var sttEngine: WhisperMultilingualSttEngine
        private set

    lateinit var gemmaEngine: GemmaLiteRtEngine
        private set


    lateinit var toolExecutor: DeviceAndWebToolExecutor
        private set

    /** Skills, projects, scheduled tasks, connectors, recordings and Deep Research. */
    lateinit var features: org.fossistant.assistant.features.Features
        private set

    /** On-device image generation (Stable Diffusion 1.5 / LCM); its models download on first use. */
    private val imageGenLazy = lazy {
        org.fossistant.assistant.engine.ImageGenEngine(this, onFreed = {
            if (gemmaPausedForPicture) {
                gemmaPausedForPicture = false
                if (Companion.autoUnloadDelaySec == 0) prepareForUse()
            }
        })
    }
    val imageGenEngine by imageGenLazy

    /** Downloads Gemma (MTP build) and Whisper into private storage when this APK doesn't carry them (slim). */
    val modelDownloads by lazy { org.fossistant.assistant.engine.ModelDownloadManager(this) }

    private var appRescan: kotlinx.coroutines.Job? = null

    @Volatile
    private var initialWarmupFinished: Boolean = false

    /** Set by receivers that may have started the process (reminder, reboot): they don't need the models. */
    @Volatile
    var startedInBackground: Boolean = false

    private val warmUpRequested = kotlinx.coroutines.CompletableDeferred<Unit>()

    /** Loads the models now if that was put off because the process started in the background. */
    fun requestWarmUp() {
        warmUpRequested.complete(Unit)
    }

    /** Gemma made room for the image model and comes back when that one is freed (see [ImageGenEngine.onFreed]). */
    @Volatile
    var gemmaPausedForPicture: Boolean = false

    /**
     * Someone is about to ask something (the app or the assistant popup opened): loads Gemma now if it isn't in
     * memory, instead of when the question arrives.
     */
    fun prepareForUse() {
        requestWarmUp()
        if (!::gemmaEngine.isInitialized) return
        if (gemmaPausedForPicture) {
            imageGenEngine.release() // both don't fit in memory; Gemma follows once the picture is done
            return
        }
        gemmaEngine.cancelDeferredMemoryRelease()
        if (initialWarmupFinished &&
            !gemmaEngine.isNativeModelLoaded &&
            !gemmaEngine.isGeneratingActive &&
            !gemmaEngine.isLoadingMemory.value
        ) {
            appScope.launch(Dispatchers.IO) { gemmaEngine.ensureInitialized() }
        }
    }

    /** Returns when the models should load: at once when the app is opened, later when a receiver started it. */
    private suspend fun awaitWarmUp() {
        val opened = kotlinx.coroutines.withTimeoutOrNull(BACKGROUND_START_CHECK_MS) { warmUpRequested.await() }
        if (opened != null || !startedInBackground) return
        org.fossistant.assistant.util.AppLogger.i("FossistantApp", "Started in the background: models load when the app is opened")
        warmUpRequested.await()
    }

    /** Re-reads the app action list a few seconds after an app is installed, updated or removed. */
    private fun watchInstalledApps() {
        val filter = android.content.IntentFilter().apply {
            addAction(android.content.Intent.ACTION_PACKAGE_ADDED)
            addAction(android.content.Intent.ACTION_PACKAGE_REMOVED)
            addAction(android.content.Intent.ACTION_PACKAGE_CHANGED)
            addAction(android.content.Intent.ACTION_PACKAGE_REPLACED)
            addDataScheme("package")
        }
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(context: Context, intent: android.content.Intent) {
                org.fossistant.assistant.tools.FuzzyAppAndCommandMatcher.invalidateAppCache()
                val index = toolExecutor.appActions ?: return
                index.invalidate()
                appRescan?.cancel()
                appRescan = appScope.launch(Dispatchers.IO) {
                    kotlinx.coroutines.delay(5_000) // an install sends several broadcasts
                    index.actions()
                }
            }
        }
        runCatching {
            androidx.core.content.ContextCompat.registerReceiver(this, receiver, filter, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
        }.onFailure { org.fossistant.assistant.util.AppLogger.w("FossistantApp", "Can't watch app installs: ${it.message}") }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this

        // Initialize persistent 10,000-line crash-resilient AppLogger
        org.fossistant.assistant.util.AppLogger.init(this)
        val defaultUncaughtExceptionHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            org.fossistant.assistant.util.AppLogger.logFatalCrash(thread, throwable)
            org.fossistant.assistant.util.CrashReporter.recordJavaCrash(this, thread, throwable)
            defaultUncaughtExceptionHandler?.uncaughtException(thread, throwable)
        }

        loadPreferences(this)

        filesDir.resolve("models").mkdirs()
        memoryManager = AiMemoryManager(
            storageDir = filesDir,
            context = applicationContext,
            eagerLoad = false,
            asyncPersist = true
        )
        chatHistoryStore = org.fossistant.assistant.ui.ChatHistoryStore(filesDir, eagerLoad = false)
        ttsEngine = FastMultilingualTtsEngine(context = applicationContext)
        sttEngine = WhisperMultilingualSttEngine(context = applicationContext).apply {
            setHardwareBackend(whisperHardwareBackend)
            audioToGemma = Companion.voiceGoesToModel
        }
        toolExecutor = DeviceAndWebToolExecutor(context = applicationContext)
        watchInstalledApps()
        gemmaEngine = GemmaLiteRtEngine(
            context = applicationContext,
            toolExecutor = toolExecutor,
            chunkProcessor = MultimodalChunkProcessor(applicationContext),
            memoryManager = memoryManager
        ).apply {
            activeModel = primaryModelChoice
            hardwareBackend = primaryHardwareBackend
            limitCompute = Companion.limitCompute
            generationTemperature = Companion.generationTemperature
            maxContextTokensCap = Companion.maxContextTokensCap
            allowSpeculativeDecoding = Companion.useMtp
            strictToolCalls = Companion.strictToolCalls
            nativeVoiceInput = Companion.gemmaVoiceInput
            aiName = customAiName
            customPersonalityInstructions = this@FossistantApp.let { Companion.customPersonalityInstructions }
        }
        features = org.fossistant.assistant.features.Features(
            applicationContext,
            gemmaEngine,
            toolExecutor,
            eagerLoad = false
        )
        org.fossistant.assistant.features.TaskScheduler.ensureChannels(this)
        org.fossistant.assistant.features.Reminders.ensureChannel(this)

        // Wire Full Duplex & Real-Time Barge-In pipeline:
        // 1. Forward raw TTS 16-bit PCM to Software Acoustic Echo Canceler (AEC)
        ttsEngine.onAudioPcmAvailable = { pcmChunk ->
            sttEngine.onTtsPlaybackAudioChunk(pcmChunk)
        }
        // 2. Stage-1 Barge-in: Duck TTS volume down to 20% on tentative user speech
        sttEngine.onTentativeBargeIn = {
            ttsEngine.setDucked(true)
        }
        // 3. Un-duck TTS volume back to 100% on false alarm or backchannel
        sttEngine.onBargeInCleared = {
            ttsEngine.setDucked(false)
        }
        // 4. Suppress self-echo transcripts of assistant's own speech
        sttEngine.isSelfEchoChecker = { candidate ->
            ttsEngine.isLikelySelfEcho(candidate)
        }
        // 5. Hard user interruption: stop TTS, cancel ongoing LLM generation
        sttEngine.onUserInterruption = {
            ttsEngine.setDucked(false)
            ttsEngine.stop()
            gemmaEngine.cancelCurrentGeneration()
            // Lets view models cancel their streaming job so no leftover sentences get spoken.
            userInterruptions.tryEmit(Unit)
        }
        sttEngine.isTtsSpeakingProvider = { ttsEngine.isSpeaking.value }
        sttEngine.isAssistantBusyProvider = { ttsEngine.isSpeaking.value || gemmaEngine.isGeneratingActive }
        sttEngine.isEchoGuardActiveProvider = { ttsEngine.isEchoGuardActive() }
        // 6. Duplex speakerphone: play TTS on the voice-communication path so hardware AEC can cancel it
        sttEngine.onCommunicationModeChanged = { active ->
            ttsEngine.useCommunicationAudio = active
        }
        sttEngine.ttsAudioLevelProvider = { ttsEngine.ttsAudioLevel.value }

        // Cancel deferred background model unload (and re-warm if previously trimmed) when any UI resumes.
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: android.app.Activity) {
                // A new release on GitHub: one notification per version; tapping it updates the app.
                org.fossistant.assistant.util.UpdateChecker.checkIfDue(this@FossistantApp, appScope)
                // While a picture is drawn, Gemma stays out of memory on purpose.
                if (!gemmaPausedForPicture) prepareForUse()
            }
            override fun onActivityCreated(a: android.app.Activity, b: android.os.Bundle?) = requestWarmUp()
            override fun onActivityStarted(a: android.app.Activity) {}
            override fun onActivityPaused(a: android.app.Activity) {}
            override fun onActivityStopped(a: android.app.Activity) {}
            override fun onActivitySaveInstanceState(a: android.app.Activity, b: android.os.Bundle) {}
            override fun onActivityDestroyed(a: android.app.Activity) {}
        })

        // Load lightweight JSON stores off the Main thread; Gemma awaits this before building its first
        // Conversation so memory facts & MCP connectors are already populated (no first-turn rebuild).
        val storesLoaded = appScope.async(Dispatchers.IO) {
            memoryManager.loadIfNeeded()
            chatHistoryStore.loadIfNeeded()
            features.loadAllStoresAndMigrate()
            org.fossistant.assistant.features.TaskScheduler.scheduleAll(this@FossistantApp)
            org.fossistant.assistant.features.Reminders.scheduleAll(this@FossistantApp)
        }

        // Index installed app shortcuts independently so PackageManager queries never delay startup.
        appScope.launch(Dispatchers.IO) {
            toolExecutor.appActions?.actions()
        }
        appScope.launch(Dispatchers.IO) { modelDownloads.deleteRemovedModels() }

        // Pre-warm Gemma and Whisper in parallel instead of blocking Gemma behind Whisper loading.
        appScope.launch(Dispatchers.IO) {
            runCatching { storesLoaded.await() }
            awaitWarmUp()
            gemmaEngine.ensureInitialized()
            initialWarmupFinished = true
            if (BuildConfig.BUNDLES_MODELS) {
                // Unpack every LLM this APK carries once so a later slim update can still use all of them.
                PrimaryLlmModel.entries
                    .filter { org.fossistant.assistant.util.BundledModels.contains(this@FossistantApp, it.filename) }
                    .forEach { gemmaEngine.resolveModelFile(model = it) }
            }
        }
        appScope.launch(Dispatchers.IO) {
            awaitWarmUp()
            if (!Companion.voiceGoesToModel) {
                sttEngine.switchModel(whisperModelChoice, quietIfMissing = true)
            }
            if (BuildConfig.BUNDLES_MODELS) {
                WhisperModelChoice.entries.forEach { sttEngine.resolveOrExtractModelFile(it) }
            }
        }

        // Start background wake word service if enabled. Android 12+ refuses microphone foreground services from a
        // process starting in the background; MainActivity.onResume starts it once the app is on screen.
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.S) {
            org.fossistant.assistant.service.VoiceWakeWordService.startIfEnabled(this)
        }
    }

    @Suppress("DEPRECATION")
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level == ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            if (imageGenLazy.isInitialized()) imageGenEngine.release()
            return
        }
        if (!Companion.memorySmartEvictionEnabled) return
        val lowOrBackground =
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW ||
                level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
                level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND
        if (!lowOrBackground) return

        val immediateGemmaRelease =
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
                level >= ComponentCallbacks2.TRIM_MEMORY_COMPLETE

        org.fossistant.assistant.util.AppLogger.i(
            "FossistantApp",
            "OS memory trim level=$level: ${if (immediateGemmaRelease) "releasing native caches immediately" else "scheduling deferred Gemma release"}"
        )
        if (imageGenLazy.isInitialized()) {
            imageGenEngine.release()
        }
        if (::gemmaEngine.isInitialized && gemmaEngine.isNativeModelLoaded && !gemmaEngine.isGeneratingActive) {
            if (immediateGemmaRelease) {
                appScope.launch(Dispatchers.IO) {
                    gemmaEngine.releaseMemory()
                }
            } else if (Companion.autoUnloadDelaySec > 0) {
                gemmaEngine.scheduleDeferredMemoryRelease(delayMs = Companion.autoUnloadDelaySec * 1000L)
            }
        }
        val criticalMemory =
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL ||
                level >= ComponentCallbacks2.TRIM_MEMORY_MODERATE
        if (criticalMemory &&
            ::sttEngine.isInitialized &&
            !sttEngine.isListening.value &&
            !WhisperMultilingualSttEngine.isActiveSttSession
        ) {
            appScope.launch(Dispatchers.IO) {
                sttEngine.releaseWhisper()
            }
        }
    }

    override fun onTerminate() {
        if (::ttsEngine.isInitialized) ttsEngine.shutdown()
        if (::sttEngine.isInitialized) sttEngine.stopListening()
        if (imageGenLazy.isInitialized()) imageGenEngine.release()
        if (::gemmaEngine.isInitialized) {
            appScope.launch(Dispatchers.IO) {
                gemmaEngine.releaseMemory()
            }
        }
        super.onTerminate()
    }

    /**
     * Loads [model] as the language model, for example after its download, and gives Whisper back its job when
     * the model doesn't take recordings. Returns false when it couldn't be loaded.
     */
    suspend fun switchPrimaryModel(model: PrimaryLlmModel): Boolean {
        primaryModelChoice = model
        savePreferences(this)
        val loaded = gemmaEngine.switchModel(model)
        sttEngine.audioToGemma = voiceGoesToModel
        if (voiceGoesToModel) sttEngine.releaseWhisper() else sttEngine.switchModel(whisperModelChoice)
        return loaded
    }

    internal fun syncRuntimeSettings() {
        if (::memoryManager.isInitialized) {
            memoryManager.isMemoryEnabled = Companion.aiMemoryEnabled
        }
        if (::gemmaEngine.isInitialized) {
            gemmaEngine.isMemoryEnabled = Companion.aiMemoryEnabled
            gemmaEngine.aiName = Companion.customAiName
            gemmaEngine.characterPersona = Companion.characterPersona
            gemmaEngine.responseLength = Companion.responseLength
            gemmaEngine.customPersonalityInstructions = Companion.customPersonalityInstructions
            gemmaEngine.hardwareBackend = Companion.primaryHardwareBackend
            gemmaEngine.limitCompute = Companion.limitCompute
            gemmaEngine.generationTemperature = Companion.generationTemperature
            gemmaEngine.maxContextTokensCap = Companion.maxContextTokensCap
            gemmaEngine.allowSpeculativeDecoding = Companion.useMtp
            gemmaEngine.strictToolCalls = Companion.strictToolCalls
            gemmaEngine.nativeVoiceInput = Companion.gemmaVoiceInput
        }
        if (::sttEngine.isInitialized) {
            sttEngine.audioToGemma = Companion.voiceGoesToModel
        }
    }

    companion object {
        private const val PREFS_NAME = "fossistant_prefs"
        /** How long a start waits to see whether it is the user opening the app or just a receiver. */
        private const val BACKGROUND_START_CHECK_MS = 3_000L

        private val _settingsRevision = MutableStateFlow(0L)
        val settingsRevision: StateFlow<Long> = _settingsRevision.asStateFlow()

        @Volatile
        var instance: FossistantApp? = null
            private set

        /**
         * A prompt chosen in the share sheet / text-selection dialog, handed to MainActivity in-process
         * (deliberately not via intent extras, which any app could forge).
         */
        @Volatile
        var pendingSharedPrompt: String? = null

        /** A Deep Research question / project chat started from the Tools screen, handed over in-process. */
        @Volatile
        var pendingResearchQuestion: String? = null

        @Volatile
        var pendingProjectChatId: String? = null

        @Volatile
        var pendingSharedAttachments: List<org.fossistant.assistant.model.MediaAttachment> = emptyList()

        /** Home Assistant server (e.g. http://192.168.1.10:8123) and long-lived access token. */
        @Volatile
        var homeAssistantUrl: String = ""

        @Volatile
        var homeAssistantToken: String = ""

        @Volatile
        var lastCapturedScreenContext: String? = null

        @Volatile
        var lastCapturedScreenshotJpeg: ByteArray? = null

        /** When [lastCapturedScreenshotJpeg] was taken (the assist gesture), to ignore stale screenshots. */
        @Volatile
        var lastCapturedScreenshotAtMs: Long = 0L

        /** Language Whisper listens in during live screen sharing (the popup's selected language). */
        @Volatile
        var screenShareLanguage: org.fossistant.assistant.model.SupportedLanguage =
            org.fossistant.assistant.model.SupportedLanguage.AUTO

        @Volatile
        var isVoiceTriggerEnabled: Boolean = true

        @Volatile
        var wakeWordPhrase: String = "Hey Fossistant"

        @Volatile
        var wakeWordSensitivity: Float = 0.65f

        @Volatile
        var wakeWordScreenOnOnly: Boolean = false

        @Volatile
        var customAiName: String = "Fossistant"

        @Volatile
        var customPersonalityInstructions: String = ""

        @Volatile
        var currentMoodTheme: BlobMoodTheme = BlobMoodTheme.COSMIC_NEBULA

        @Volatile
        var colorMode: org.fossistant.assistant.model.AppColorMode =
            org.fossistant.assistant.model.AppColorMode.DARK

        @Volatile
        var syncLauncherIconWithTheme: Boolean = false

        @Volatile
        var characterPersona: org.fossistant.assistant.model.AiCharacterPersona =
            org.fossistant.assistant.model.AiCharacterPersona.EMPATHETIC_COMPANION

        @Volatile
        var responseLength: org.fossistant.assistant.model.ResponseLengthPreference =
            org.fossistant.assistant.model.ResponseLengthPreference.BALANCED

        @Volatile
        var aiMemoryEnabled: Boolean = true

        @Volatile
        var memorySmartEvictionEnabled: Boolean = true

        @Volatile
        var voiceProfilesEnabled: Boolean = true

        @Volatile
        var soundNotificationsEnabled: Boolean = true

        @Volatile
        var whisperHardwareBackend: HardwareInferenceBackend = HardwareInferenceBackend.AUTO

        @Volatile
        var primaryHardwareBackend: HardwareInferenceBackend = HardwareInferenceBackend.AUTO

        @Volatile
        var primaryModelChoice: PrimaryLlmModel = PrimaryLlmModel.GEMMA_4_E2B

        @Volatile
        var whisperModelChoice: WhisperModelChoice = WhisperModelChoice.WHISPER_TINY

        @Volatile
        var isVoiceDuplexMode: Boolean = false // Default to Turn-by-Turn mode

        /** Keep the phone responsive while a model runs (fewer threads, lower priority, paced tokens). */
        @Volatile
        var limitCompute: Boolean = false

        @Volatile
        var generationTemperature: Float = 0.7f

        /** Optional upper limit on context tokens (0 = Auto up to device limit). */
        @Volatile
        var maxContextTokensCap: Int = 0

        /** Seconds before releasing model memory in background (0 = keep loaded unless critical). */
        @Volatile
        var autoUnloadDelaySec: Int = 0

        @Volatile
        var useMtp: Boolean = true

        /** LiteRT constrained decoding for tool calls (Gemma can only write well-formed calls). */
        @Volatile
        var strictToolCalls: Boolean = true

        /** Experimental: spoken prompts go to Gemma as audio (its own audio encoder) instead of through Whisper. */
        @Volatile
        var gemmaVoiceInput: Boolean = false

        /** Voice prompts go to the language model as recordings: switched on, and the chosen model has ears. */
        val voiceGoesToModel: Boolean get() = gemmaVoiceInput && primaryModelChoice.supportsAudio

        /** The first-launch setup (language, voice, models, permissions, tour) has been finished. */
        @Volatile
        var isOnboardingCompleted: Boolean = false

        /** Only download models over Wi-Fi / unmetered networks. */
        @Volatile
        var downloadOverWifiOnly: Boolean = true

        /** Ask GitHub once a day whether there is a newer version of the app. */
        @Volatile
        var updateChecksEnabled: Boolean = true

        /** Language picked in the setup: Whisper listens in it and the voice speaks it (code, or "auto"). */
        @Volatile
        var preferredLanguageCode: String = org.fossistant.assistant.model.SupportedLanguage.AUTO_CODE

        fun completeOnboarding(context: Context) {
            isOnboardingCompleted = true
            savePreferences(context)
        }

        fun loadPreferences(context: Context) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            isVoiceTriggerEnabled = prefs.getBoolean("voice_trigger_enabled", true)
            wakeWordPhrase = prefs.getString("wake_word_phrase", "Hey Fossistant") ?: "Hey Fossistant"
            wakeWordSensitivity = prefs.getFloat("wake_word_sensitivity", 0.65f)
            wakeWordScreenOnOnly = prefs.getBoolean("wake_word_screen_on_only", false)
            customAiName = prefs.getString("custom_ai_name", "Fossistant") ?: "Fossistant"
            customPersonalityInstructions = prefs.getString("custom_personality_instructions", "") ?: ""
            val themeName = prefs.getString("blob_mood_theme", BlobMoodTheme.COSMIC_NEBULA.name)
            currentMoodTheme = BlobMoodTheme.entries.firstOrNull { it.name == themeName } ?: BlobMoodTheme.COSMIC_NEBULA
            val colorModeStr = prefs.getString("app_color_mode", org.fossistant.assistant.model.AppColorMode.DARK.name)
            colorMode = org.fossistant.assistant.model.AppColorMode.entries.firstOrNull { it.name == colorModeStr }
                ?: org.fossistant.assistant.model.AppColorMode.DARK
            syncLauncherIconWithTheme = prefs.getBoolean("sync_launcher_icon", false)
            val personaStr = prefs.getString("character_persona", null)
            characterPersona = org.fossistant.assistant.model.AiCharacterPersona.entries.firstOrNull { it.name == personaStr }
                ?: org.fossistant.assistant.model.AiCharacterPersona.EMPATHETIC_COMPANION
            val lengthStr = prefs.getString("response_length", null)
            responseLength = org.fossistant.assistant.model.ResponseLengthPreference.entries.firstOrNull { it.name == lengthStr }
                ?: org.fossistant.assistant.model.ResponseLengthPreference.BALANCED
            aiMemoryEnabled = prefs.getBoolean("ai_memory_enabled", true)
            memorySmartEvictionEnabled = prefs.getBoolean("memory_smart_eviction", true)
            voiceProfilesEnabled = prefs.getBoolean("voice_profiles_enabled", true)
            soundNotificationsEnabled = prefs.getBoolean("sound_notifications_enabled", true)
            val whisperBackendStr = prefs.getString("whisper_hardware_backend", HardwareInferenceBackend.AUTO.name)
            whisperHardwareBackend = HardwareInferenceBackend.entries.firstOrNull { it.name == whisperBackendStr } ?: HardwareInferenceBackend.AUTO
            val primaryBackendStr = prefs.getString("primary_hardware_backend", HardwareInferenceBackend.AUTO.name)
            primaryHardwareBackend = HardwareInferenceBackend.entries.firstOrNull { it.name == primaryBackendStr } ?: HardwareInferenceBackend.AUTO
            primaryModelChoice = PrimaryLlmModel.fromName(prefs.getString("primary_model_choice", null))
            // Whisper Tiny is the default again (Small took longer to transcribe than Gemma took to answer).
            // Installs that saved Small before Tiny came back move to Tiny once; a later pick of Small sticks.
            val whisperModelStr = prefs.getString("whisper_model_choice", null)
                .takeIf { prefs.getBoolean("whisper_tiny_is_back", false) }
            whisperModelChoice = WhisperModelChoice.entries.firstOrNull { it.name == whisperModelStr } ?: WhisperModelChoice.WHISPER_TINY
            isVoiceDuplexMode = prefs.getBoolean("voice_duplex_mode", false)
            limitCompute = prefs.getBoolean("limit_compute", false)
            generationTemperature = prefs.getFloat("generation_temperature", 0.7f).coerceIn(0.1f, 1.4f)
            maxContextTokensCap = prefs.getInt("max_context_tokens_cap", 0)
            // Gemma stays loaded in the background, so the assistant shortcut answers at once. Installs that saved the
            // old default of 2 minutes move over once; a delay picked after that sticks.
            autoUnloadDelaySec = if (prefs.getBoolean("stays_loaded_by_default", false)) {
                prefs.getInt("auto_unload_delay_sec", 0).coerceIn(0, 600)
            } else {
                0
            }
            useMtp = prefs.getBoolean("use_mtp", true)
            strictToolCalls = prefs.getBoolean("strict_tool_calls", true)
            gemmaVoiceInput = prefs.getBoolean("gemma_voice_input", false)
            // Installs from before the setup existed already have a saved model choice: skip the setup for them.
            isOnboardingCompleted = prefs.getBoolean("is_onboarding_completed", prefs.contains("primary_model_choice"))
            downloadOverWifiOnly = prefs.getBoolean("download_wifi_only", true)
            updateChecksEnabled = prefs.getBoolean("update_checks_enabled", true)
            preferredLanguageCode = prefs.getString("preferred_language", null)
                ?: org.fossistant.assistant.model.SupportedLanguage.AUTO_CODE
            homeAssistantUrl = prefs.getString("home_assistant_url", "") ?: ""
            homeAssistantToken = org.fossistant.assistant.util.SecretCipher.decrypt(
                prefs.getString("home_assistant_token", "") ?: ""
            )
        }

        fun savePreferences(context: Context) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                .putBoolean("voice_trigger_enabled", isVoiceTriggerEnabled)
                .putString("wake_word_phrase", wakeWordPhrase)
                .putFloat("wake_word_sensitivity", wakeWordSensitivity)
                .putBoolean("wake_word_screen_on_only", wakeWordScreenOnOnly)
                .putString("custom_ai_name", customAiName)
                .putString("custom_personality_instructions", customPersonalityInstructions)
                .putString("blob_mood_theme", currentMoodTheme.name)
                .putString("app_color_mode", colorMode.name)
                .putBoolean("sync_launcher_icon", syncLauncherIconWithTheme)
                .putString("character_persona", characterPersona.name)
                .putString("response_length", responseLength.name)
                .putBoolean("ai_memory_enabled", aiMemoryEnabled)
                .putBoolean("memory_smart_eviction", memorySmartEvictionEnabled)
                .putBoolean("voice_profiles_enabled", voiceProfilesEnabled)
                .putBoolean("sound_notifications_enabled", soundNotificationsEnabled)
                .putString("whisper_hardware_backend", whisperHardwareBackend.name)
                .putString("primary_hardware_backend", primaryHardwareBackend.name)
                .putString("primary_model_choice", primaryModelChoice.name)
                .putString("whisper_model_choice", whisperModelChoice.name)
                .putBoolean("whisper_tiny_is_back", true)
                .putString("home_assistant_url", homeAssistantUrl)
                .apply {
                    val encryptedHaToken = if (homeAssistantToken.isBlank()) {
                        ""
                    } else {
                        org.fossistant.assistant.util.SecretCipher.encryptOrNull(homeAssistantToken)
                    }
                    if (encryptedHaToken != null) {
                        putString("home_assistant_token", encryptedHaToken)
                    }
                }
                .putBoolean("voice_duplex_mode", isVoiceDuplexMode)
                .putBoolean("limit_compute", limitCompute)
                .putFloat("generation_temperature", generationTemperature)
                .putInt("max_context_tokens_cap", maxContextTokensCap)
                .putInt("auto_unload_delay_sec", autoUnloadDelaySec)
                .putBoolean("stays_loaded_by_default", true)
                .putBoolean("use_mtp", useMtp)
                .putBoolean("strict_tool_calls", strictToolCalls)
                .putBoolean("gemma_voice_input", gemmaVoiceInput)
                .putBoolean("is_onboarding_completed", isOnboardingCompleted)
                .putBoolean("download_wifi_only", downloadOverWifiOnly)
                .putBoolean("update_checks_enabled", updateChecksEnabled)
                .putString("preferred_language", preferredLanguageCode)
                .apply()
            instance?.syncRuntimeSettings()
            org.fossistant.assistant.ui.AssistantWidgetProvider.refreshAll(context)
            _settingsRevision.value = _settingsRevision.value + 1L
        }
    }
}
