package org.fossistant.assistant.ui

import android.app.Application
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.fossistant.assistant.FossistantApp
import org.fossistant.assistant.engine.FastMultilingualTtsEngine
import org.fossistant.assistant.engine.WhisperMultilingualSttEngine
import org.fossistant.assistant.model.AiCharacterPersona
import org.fossistant.assistant.model.BlobMoodTheme
import org.fossistant.assistant.model.ChatMessage
import org.fossistant.assistant.model.FastTtsVoiceProfile
import org.fossistant.assistant.model.HardwareInferenceBackend
import org.fossistant.assistant.model.MediaAttachment
import org.fossistant.assistant.model.MediaModality
import org.fossistant.assistant.model.MemoryFact
import org.fossistant.assistant.model.PrimaryLlmModel
import org.fossistant.assistant.model.ResponseLengthPreference
import org.fossistant.assistant.model.SupportedLanguage
import org.fossistant.assistant.model.WhisperModelChoice
import org.fossistant.assistant.service.FossistantAgentAccessibilityService
import org.fossistant.assistant.ui.components.BlobActivityState
import java.io.File
import java.util.UUID

/**
 * Primary screen states matching the uploaded biomorphic UI reference screens:
 * - [OPEN_HOME]: Initial open-app state where the Cosmic AI Blob is tucked behind the bottom text field.
 * - [VOICE_MODE]: Blob jumps from behind the text field to the center of the screen with concentric rings
 *   and the bottom iridescent waveform ribbon.
 * - [TEXT_CHAT]: Turn-based chat where the blob shrinks and docks to the left of the LAST LLM response bubble.
 * - [SETTINGS]: Glassmorphic settings screen (Voice Profiles, Voice Trigger, Personality & AI Name, Customization, Integrations, Memory, Privacy, Sound).
 */
enum class AppScreenMode {
    OPEN_HOME,
    VOICE_MODE,
    TEXT_CHAT,
    SETTINGS
}

@kotlinx.serialization.Serializable
data class PreviousChatSession(
    val id: String,
    val title: String,
    val messages: List<ChatMessage>,
    /** Hidden from the chat list until unlocked with fingerprint / screen lock. */
    val locked: Boolean = false,
    /** The project this chat belongs to, if any. */
    val projectId: String? = null,
    val pinned: Boolean = false,
    val updatedAtEpochMs: Long = 0L
)

/** Hold-to-talk dictation into the chat box: recording while the voice button is held, then transcribing. */
enum class DictationPhase {
    LISTENING,
    TRANSCRIBING
}

data class AssistantUiState(
    val screenMode: AppScreenMode = AppScreenMode.OPEN_HOME,
    val isSideMenuOpen: Boolean = false,
    val messages: List<ChatMessage> = emptyList(),
    val currentChatSessionId: String = UUID.randomUUID().toString(),
    val previousChats: List<PreviousChatSession> = emptyList(),
    val pendingAttachments: List<MediaAttachment> = emptyList(),
    val isListeningVoice: Boolean = false,
    /** Hold-to-talk dictation in progress (null = none). */
    val dictationPhase: DictationPhase? = null,
    /** Words just dictated, waiting for the chat box to take them. */
    val dictatedText: String? = null,
    val isVoiceMutedByUser: Boolean = false,
    val voiceRmsDb: Float = 0f,
    val ttsAudioLevel: Float = 0f,
    val liveVoicePartial: String = "",
    // Reasoning toggle in the composer bar (OFF by default when typing text)
    val isReasoningToggleEnabled: Boolean = false,
    val isReasoning: Boolean = false,
    val isGenerating: Boolean = false,
    val isTtsSpeaking: Boolean = false,
    val isGemmaLoadedInRam: Boolean = false,
    // Live Model Memory Loading & Processing Speed Telemetry for Top Status Cue
    val whisperMemoryStatus: String = "Loading...",
    val whisperLastLatencyMs: Long = 0L,
    val gemmaMemoryStatus: String = "Standby (2.58GB)",
    val isGemmaLoadingMemory: Boolean = false,
    val gemmaSpeedStatus: String = "Idle",
    val gemmaTokPerSec: Float = 0f,
    val errorMessage: String? = null,
    // Voice Trigger (Wake Word) & Multilingual TTS Voice settings
    val voiceTriggerEnabled: Boolean = FossistantApp.isVoiceTriggerEnabled,
    val wakeWordPhrase: String = FossistantApp.wakeWordPhrase,
    val wakeWordSensitivity: Float = FossistantApp.wakeWordSensitivity,
    val wakeWordScreenOnOnly: Boolean = FossistantApp.wakeWordScreenOnOnly,
    val backgroundMicRmsDb: Float = 0f,
    val voiceProfilesEnabled: Boolean = FossistantApp.voiceProfilesEnabled,
    val selectedLanguage: SupportedLanguage = SupportedLanguage.AUTO,
    val selectedVoiceProfile: FastTtsVoiceProfile = FastMultilingualTtsEngine.defaultProfileFor(SupportedLanguage.AUTO),
    // Blob Color & Whole-App Mood + AI Character, AI Name & Response Length Customization
    val moodTheme: BlobMoodTheme = FossistantApp.currentMoodTheme,
    val colorMode: org.fossistant.assistant.model.AppColorMode = FossistantApp.colorMode,
    val syncLauncherIconWithTheme: Boolean = FossistantApp.syncLauncherIconWithTheme,
    val aiName: String = FossistantApp.customAiName,
    val customPersonalityInstructions: String = FossistantApp.customPersonalityInstructions,
    val characterPersona: AiCharacterPersona = FossistantApp.characterPersona,
    val responseLength: ResponseLengthPreference = FossistantApp.responseLength,
    // Live Camera Viewfinder State
    val isLiveCameraActive: Boolean = false,
    // Persistent On-Device AI Memory System
    val aiMemoryEnabled: Boolean = FossistantApp.aiMemoryEnabled,
    val memoryFacts: List<MemoryFact> = emptyList(),
    val memorySmartEvictionEnabled: Boolean = FossistantApp.memorySmartEvictionEnabled,
    val soundNotificationsEnabled: Boolean = FossistantApp.soundNotificationsEnabled,
    // Hardware Acceleration Settings & Dynamic Model Display Name
    val primaryModelChoice: PrimaryLlmModel = FossistantApp.primaryModelChoice,
    val primaryModelDisplayName: String = FossistantApp.primaryModelChoice.displayName,
    val whisperModelChoice: WhisperModelChoice = FossistantApp.whisperModelChoice,
    val whisperHardwareBackend: HardwareInferenceBackend = FossistantApp.whisperHardwareBackend,
    val primaryHardwareBackend: HardwareInferenceBackend = FossistantApp.primaryHardwareBackend,
    val isLlmOnCpu: Boolean = false,
    val isVoiceDuplexMode: Boolean = FossistantApp.isVoiceDuplexMode,
    val limitCompute: Boolean = FossistantApp.limitCompute,
    val mtpEnabled: Boolean = FossistantApp.useMtp,
    val strictToolCalls: Boolean = FossistantApp.strictToolCalls,
    val gemmaVoiceInput: Boolean = FossistantApp.gemmaVoiceInput,
    val contextUsedTokens: Int = 0,
    val contextMaxTokens: Int = PrimaryLlmModel.GEMMA_4_E2B.startContextTokens,
    val generationTemperature: Float = FossistantApp.generationTemperature,
    val maxContextTokensCap: Int = FossistantApp.maxContextTokensCap,
    val autoUnloadDelaySec: Int = FossistantApp.autoUnloadDelaySec,
    /** An imported model the user picked that isn't on the device yet: the UI asks for its file. */
    val modelImportRequest: PrimaryLlmModel? = null,
    /** Progress of a running model import (0..1), or null. */
    val modelImportProgress: Float? = null,
    /** Temporary chat: not saved, nothing goes to memory. */
    val isTemporaryChat: Boolean = false,
    /** Project the current chat belongs to (its instructions and files go with every question). */
    val activeProjectId: String? = null,
    val activeProjectName: String? = null,
    /** Locked chats are shown in the list only after the user unlocked them in this session. */
    val lockedChatsUnlocked: Boolean = false,
    /** The next typed message starts Deep Research (switched on from the plus menu). */
    val isResearchArmed: Boolean = false,
    /** Image mode (picked in the plus menu): typed messages are drawn by this model until it's switched off. */
    val imageGenArmed: org.fossistant.assistant.model.ImageGenModelChoice? = null,
    /** Image models whose files are on the phone. */
    val imageGenReady: Set<org.fossistant.assistant.model.ImageGenModelChoice> = emptySet(),
    /** Image model downloads in progress or failed. */
    val imageGenDownloads: Map<org.fossistant.assistant.model.ImageGenModelChoice, org.fossistant.assistant.engine.ImageGenEngine.DownloadProgress> = emptyMap(),
    /** Export / import progress or result, shown in a dialog; null when idle. */
    val backupStatus: String? = null,
    val isBackupRunning: Boolean = false,
    /** An import finished: the app restarts when the user confirms. */
    val backupNeedsRestart: Boolean = false,
    /** First-launch setup is showing (also reopened from Settings > Setup & guide). */
    val showOnboarding: Boolean = !FossistantApp.isOnboardingCompleted,
    val modelDownload: org.fossistant.assistant.engine.ModelDownloadManager.Progress =
        org.fossistant.assistant.engine.ModelDownloadManager.Progress(),
    val downloadOverWifiOnly: Boolean = FossistantApp.downloadOverWifiOnly
)

class AssistantViewModel(application: Application) : AndroidViewModel(application) {

    private val app: FossistantApp = application as FossistantApp
    val sttEngine: WhisperMultilingualSttEngine = app.sttEngine

    private val _uiState = MutableStateFlow(
        AssistantUiState(
            memoryFacts = app.memoryManager.facts.value,
            selectedVoiceProfile = app.ttsEngine.activeProfile.value,
            voiceTriggerEnabled = FossistantApp.isVoiceTriggerEnabled,
            wakeWordPhrase = FossistantApp.wakeWordPhrase,
            wakeWordSensitivity = FossistantApp.wakeWordSensitivity,
            moodTheme = FossistantApp.currentMoodTheme,
            aiName = FossistantApp.customAiName,
            customPersonalityInstructions = FossistantApp.customPersonalityInstructions,
            isGemmaLoadedInRam = app.gemmaEngine.isNativeModelLoaded,
            whisperMemoryStatus = app.sttEngine.memoryStatus.value,
            gemmaMemoryStatus = app.gemmaEngine.memoryStatus.value,
            isGemmaLoadingMemory = app.gemmaEngine.isLoadingMemory.value,
            gemmaSpeedStatus = app.gemmaEngine.speedStatus.value,
            gemmaTokPerSec = app.gemmaEngine.currentTokPerSec.value,
            primaryModelChoice = FossistantApp.primaryModelChoice,
            primaryModelDisplayName = FossistantApp.primaryModelChoice.displayName,
            whisperModelChoice = FossistantApp.whisperModelChoice,
            whisperHardwareBackend = FossistantApp.whisperHardwareBackend,
            primaryHardwareBackend = FossistantApp.primaryHardwareBackend,
            isLlmOnCpu = FossistantApp.primaryHardwareBackend == HardwareInferenceBackend.CPU,
            isVoiceDuplexMode = FossistantApp.isVoiceDuplexMode
        )
    )
    val uiState: StateFlow<AssistantUiState> = _uiState.asStateFlow()

    private var activeGenerationJob: Job? = null

    init {
        // Apply saved AI name, personality, and hardware backend to Gemma engine on startup
        app.gemmaEngine.aiName = FossistantApp.customAiName
        app.gemmaEngine.customPersonalityInstructions = FossistantApp.customPersonalityInstructions
        app.gemmaEngine.hardwareBackend = FossistantApp.primaryHardwareBackend

        org.fossistant.assistant.util.AppLogger.i("AssistantViewModel", "AssistantViewModel initialized. Active model: ${FossistantApp.primaryModelChoice.displayName}")

        // Language and voice saved by the setup (or a later change in Settings).
        SupportedLanguage.fromCode(FossistantApp.preferredLanguageCode).takeIf { !it.isAuto }?.let { saved ->
            val voice = if (app.ttsEngine.activeProfile.value.language == saved) {
                app.ttsEngine.activeProfile.value
            } else {
                FastMultilingualTtsEngine.defaultProfileFor(saved).also { app.ttsEngine.selectVoiceProfile(it) }
            }
            _uiState.update { it.copy(selectedLanguage = saved, selectedVoiceProfile = voice) }
        }

        // Keep multi-window ViewModels (MainActivity, AssistOverlayActivity, VoiceInteractionSession) in sync
        viewModelScope.launch {
            FossistantApp.settingsRevision.collect {
                val preferredLang = SupportedLanguage.fromCode(FossistantApp.preferredLanguageCode)
                _uiState.update { state ->
                    state.copy(
                        voiceTriggerEnabled = FossistantApp.isVoiceTriggerEnabled,
                        wakeWordPhrase = FossistantApp.wakeWordPhrase,
                        wakeWordSensitivity = FossistantApp.wakeWordSensitivity,
                        wakeWordScreenOnOnly = FossistantApp.wakeWordScreenOnOnly,
                        moodTheme = FossistantApp.currentMoodTheme,
                        colorMode = FossistantApp.colorMode,
                        syncLauncherIconWithTheme = FossistantApp.syncLauncherIconWithTheme,
                        aiName = FossistantApp.customAiName,
                        characterPersona = FossistantApp.characterPersona,
                        responseLength = FossistantApp.responseLength,
                        customPersonalityInstructions = FossistantApp.customPersonalityInstructions,
                        aiMemoryEnabled = FossistantApp.aiMemoryEnabled,
                        memorySmartEvictionEnabled = FossistantApp.memorySmartEvictionEnabled,
                        voiceProfilesEnabled = FossistantApp.voiceProfilesEnabled,
                        soundNotificationsEnabled = FossistantApp.soundNotificationsEnabled,
                        primaryModelChoice = FossistantApp.primaryModelChoice,
                        primaryModelDisplayName = FossistantApp.primaryModelChoice.displayName,
                        whisperModelChoice = FossistantApp.whisperModelChoice,
                        whisperHardwareBackend = FossistantApp.whisperHardwareBackend,
                        primaryHardwareBackend = FossistantApp.primaryHardwareBackend,
                        isLlmOnCpu = app.gemmaEngine.activeBackendName.contains("CPU", ignoreCase = true) ||
                            FossistantApp.primaryHardwareBackend == HardwareInferenceBackend.CPU,
                        isVoiceDuplexMode = FossistantApp.isVoiceDuplexMode,
                        limitCompute = FossistantApp.limitCompute,
                        mtpEnabled = FossistantApp.useMtp,
                        strictToolCalls = FossistantApp.strictToolCalls,
                        gemmaVoiceInput = FossistantApp.gemmaVoiceInput,
                        generationTemperature = FossistantApp.generationTemperature,
                        maxContextTokensCap = FossistantApp.maxContextTokensCap,
                        autoUnloadDelaySec = FossistantApp.autoUnloadDelaySec,
                        showOnboarding = !FossistantApp.isOnboardingCompleted,
                        downloadOverWifiOnly = FossistantApp.downloadOverWifiOnly,
                        selectedLanguage = if (!preferredLang.isAuto) preferredLang else state.selectedLanguage,
                        selectedVoiceProfile = app.ttsEngine.activeProfile.value
                    )
                }
            }
        }

        // Model downloads for APKs without bundled models (slim).
        viewModelScope.launch {
            app.modelDownloads.progress.collect { p ->
                _uiState.update { it.copy(modelDownload = p) }
            }
        }

        // Image model downloads; a finished one arms image mode with that model.
        viewModelScope.launch {
            app.imageGenEngine.downloads.collect { downloads ->
                val ready = imageGenReadySet()
                _uiState.update { state ->
                    val justFinished = state.imageGenDownloads.keys.firstOrNull { it !in downloads && it in ready }
                    state.copy(
                        imageGenDownloads = downloads,
                        imageGenReady = ready,
                        imageGenArmed = justFinished ?: state.imageGenArmed
                    )
                }
            }
        }

        // Observe Whisper and Gemma 4 E2B telemetry
        viewModelScope.launch {
            app.sttEngine.memoryStatus.collect { status ->
                _uiState.update { it.copy(whisperMemoryStatus = status) }
            }
        }
        viewModelScope.launch {
            app.sttEngine.lastLatencyMs.collect { ms ->
                _uiState.update { it.copy(whisperLastLatencyMs = ms) }
            }
        }
        viewModelScope.launch {
            app.gemmaEngine.memoryStatus.collect { status ->
                val onCpu = app.gemmaEngine.activeBackendName.contains("CPU", ignoreCase = true) ||
                            app.gemmaEngine.hardwareBackend == HardwareInferenceBackend.CPU
                _uiState.update {
                    it.copy(
                        gemmaMemoryStatus = status,
                        isGemmaLoadedInRam = app.gemmaEngine.isNativeModelLoaded,
                        isLlmOnCpu = onCpu
                    )
                }
                org.fossistant.assistant.util.AppLogger.i("AssistantViewModel", "Gemma status: $status (Loaded: ${app.gemmaEngine.isNativeModelLoaded}, CPU: $onCpu)")
            }
        }
        viewModelScope.launch {
            app.gemmaEngine.isLoadingMemory.collect { loading ->
                _uiState.update { it.copy(isGemmaLoadingMemory = loading) }
            }
        }
        viewModelScope.launch {
            app.gemmaEngine.speedStatus.collect { speed ->
                _uiState.update { it.copy(gemmaSpeedStatus = speed) }
            }
        }
        viewModelScope.launch {
            app.gemmaEngine.currentTokPerSec.collect { tokPerSec ->
                _uiState.update { it.copy(gemmaTokPerSec = tokPerSec) }
            }
        }
        viewModelScope.launch {
            app.gemmaEngine.contextUsage.collect { (used, cap) ->
                _uiState.update { it.copy(contextUsedTokens = used, contextMaxTokens = cap) }
            }
        }

        // Saved chats are shared with the other screen's view model and persisted on disk
        viewModelScope.launch {
            app.chatHistoryStore.sessions.collect { sessions ->
                _uiState.update { state ->
                    val matchingSession = sessions.firstOrNull { it.id == state.currentChatSessionId }
                    val shouldSyncActiveMessages = !state.isGenerating &&
                        !state.isReasoning &&
                        !state.isTemporaryChat &&
                        matchingSession != null &&
                        (matchingSession.messages.size > state.messages.size ||
                            (matchingSession.messages.size == state.messages.size &&
                                matchingSession.messages.map { it.id to it.text } != state.messages.map { it.id to it.text }))
                    state.copy(
                        previousChats = sessions,
                        messages = if (shouldSyncActiveMessages) matchingSession!!.messages else state.messages
                    )
                }
            }
        }
        // Observe persistent AI memory facts
        viewModelScope.launch {
            app.memoryManager.facts.collect { updatedFacts ->
                _uiState.update { it.copy(memoryFacts = updatedFacts) }
            }
        }
        // Observe fast TTS speaking state
        viewModelScope.launch {
            var wasSpeaking = false
            app.ttsEngine.isSpeaking.collect { speaking ->
                _uiState.update { it.copy(isTtsSpeaking = speaking) }
                if (wasSpeaking && !speaking) {
                    // TTS finished speaking: reset live voice partial cue cleanly
                    _uiState.update { it.copy(liveVoicePartial = "") }
                }
                wasSpeaking = speaking
            }
        }
        // Observe fast TTS real-time audio envelope without triggering 40Hz root UI recompositions:
        // CosmicAiBlob polls ttsLevelProvider directly inside withFrameNanos; only Agent Mode overlay needs pushes.
        viewModelScope.launch {
            app.ttsEngine.ttsAudioLevel.collect { level ->
                if (FossistantAgentAccessibilityService.isAgentModeActive) {
                    val state = _uiState.value
                    val activityState = when {
                        state.isReasoning -> BlobActivityState.AI_REASONING
                        state.isGenerating || state.isTtsSpeaking -> BlobActivityState.AI_TALKING
                        sttEngine.currentRmsDb.value > 30f -> BlobActivityState.USER_TALKING
                        else -> BlobActivityState.IDLE
                    }
                    FossistantAgentAccessibilityService.updateFloatingBlobState(
                        activityState = activityState,
                        voiceRmsLevel = if (state.isListeningVoice) sttEngine.currentRmsDb.value else 0f,
                        ttsAudioLevel = level
                    )
                }
            }
        }
        // Observe TTS diagnostic errors
        viewModelScope.launch {
            app.ttsEngine.lastTtsError.collect { err ->
                if (!err.isNullOrBlank()) {
                    _uiState.update { it.copy(errorMessage = err) }
                }
            }
        }
        // Observe STT live RMS dB without triggering 30-50Hz whole-screen recompositions:
        // CosmicAiBlob polls voiceRmsProvider inside withFrameNanos; _uiState only flips across the 30 dB speech gate.
        viewModelScope.launch {
            sttEngine.currentRmsDb.collect { rms ->
                val aboveThreshold = rms > 30f
                val currentlyAbove = _uiState.value.voiceRmsDb > 30f
                if (aboveThreshold != currentlyAbove) {
                    _uiState.update { it.copy(voiceRmsDb = if (aboveThreshold) 40f else 0f) }
                }
                if (FossistantAgentAccessibilityService.isAgentModeActive) {
                    val state = _uiState.value
                    val activityState = when {
                        state.isReasoning -> BlobActivityState.AI_REASONING
                        state.isGenerating || state.isTtsSpeaking -> BlobActivityState.AI_TALKING
                        aboveThreshold -> BlobActivityState.USER_TALKING
                        else -> BlobActivityState.IDLE
                    }
                    FossistantAgentAccessibilityService.updateFloatingBlobState(
                        activityState = activityState,
                        voiceRmsLevel = rms,
                        ttsAudioLevel = app.ttsEngine.ttsAudioLevel.value
                    )
                }
            }
        }
        // Keep the UI's listening flag in sync when the engine stops on its own (error, timeout, another
        // screen taking over the microphone) so the auto-listen effects can restart it.
        viewModelScope.launch {
            sttEngine.isListening.collect { listening ->
                if (!listening && _uiState.value.isListeningVoice && !sttEngine.isListening.value) {
                    _uiState.update { it.copy(isListeningVoice = false, voiceRmsDb = 0f) }
                }
                // Dictation stopped from elsewhere (app left, voice mode started) never delivers its words.
                if (!listening && _uiState.value.dictationPhase != null) {
                    _uiState.update { it.copy(dictationPhase = null, voiceRmsDb = 0f) }
                }
            }
        }
        // Duplex barge-in: stop streaming the interrupted answer (TTS and the LLM are already stopped).
        viewModelScope.launch {
            app.userInterruptions.collect {
                activeGenerationJob?.cancel()
            }
        }
        // Observe STT live partial transcripts
        viewModelScope.launch {
            sttEngine.livePartial.collect { partial ->
                if (partial.isNotEmpty()) {
                    _uiState.update { it.copy(liveVoicePartial = partial) }
                }
            }
        }
        // Observe STT diagnostic errors
        viewModelScope.launch {
            sttEngine.lastError.collect { err ->
                if (!err.isNullOrBlank()) {
                    _uiState.update { it.copy(errorMessage = err) }
                }
            }
        }
        // Poll background wake-word mic RMS for the Settings Wake Word test meter
        viewModelScope.launch {
            while (isActive) {
                if (FossistantApp.isVoiceTriggerEnabled || sttEngine.isListening.value) {
                    val bgRms = maxOf(
                        WhisperMultilingualSttEngine.latestBackgroundMicRmsDb,
                        sttEngine.currentRmsDb.value
                    )
                    if (_uiState.value.backgroundMicRmsDb != bgRms) {
                        _uiState.update { it.copy(backgroundMicRmsDb = bgRms) }
                    }
                    delay(200)
                } else {
                    if (_uiState.value.backgroundMicRmsDb != 0f) {
                        _uiState.update { it.copy(backgroundMicRmsDb = 0f) }
                    }
                    delay(1000)
                }
            }
        }
        // Propagate state & audio levels to floating agent blob during Agent Mode
        viewModelScope.launch {
            _uiState.collect { state ->
                if (FossistantAgentAccessibilityService.isAgentModeActive) {
                    val liveRms = if (state.isListeningVoice) sttEngine.currentRmsDb.value else 0f
                    val activityState = when {
                        state.isReasoning -> BlobActivityState.AI_REASONING
                        state.isGenerating || state.isTtsSpeaking -> BlobActivityState.AI_TALKING
                        liveRms > 30f -> BlobActivityState.USER_TALKING
                        else -> BlobActivityState.IDLE
                    }
                    FossistantAgentAccessibilityService.updateFloatingBlobState(
                        activityState = activityState,
                        voiceRmsLevel = liveRms,
                        ttsAudioLevel = app.ttsEngine.ttsAudioLevel.value
                    )
                }
            }
        }
    }

    /** Zero-recomposition live audio level providers polled inside CosmicAiBlob's frame clock. */
    val voiceRmsProvider: () -> Float = {
        val state = _uiState.value
        if (state.isListeningVoice || state.dictationPhase == DictationPhase.LISTENING) sttEngine.currentRmsDb.value else 0f
    }
    val ttsLevelProvider: () -> Float = {
        app.ttsEngine.ttsAudioLevel.value
    }

    fun dismissError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    fun reportError(message: String) {
        _uiState.update { it.copy(errorMessage = message) }
    }

    /**
     * Resets live camera viewfinder state strictly for per-session privacy.
     */
    fun resetLiveCameraSession() {
        _uiState.update { state ->
            state.copy(
                isLiveCameraActive = false,
                pendingAttachments = state.pendingAttachments.filterNot { it.id == LIVE_CAMERA_ATTACHMENT_ID }
            )
        }
    }

    /**
     * Immediately stops any active Whisper microphone capture AND any ongoing TTS speech playback.
     * Called when the Assistant Popup closes or when the user cancels voice mode.
     */
    fun stopVoiceAndTts() {
        sttEngine.stopListening()
        activeGenerationJob?.cancel()
        app.ttsEngine.stop()
        app.gemmaEngine.cancelCurrentGeneration()
        app.imageGenEngine.cancelGeneration()
        _uiState.update {
            it.copy(
                isListeningVoice = false,
                voiceRmsDb = 0f,
                ttsAudioLevel = 0f,
                isTtsSpeaking = false,
                isGenerating = false,
                isReasoning = false,
                liveVoicePartial = "",
                isLiveCameraActive = false,
                pendingAttachments = it.pendingAttachments.filterNot { a -> a.id == LIVE_CAMERA_ATTACHMENT_ID }
            )
        }
    }

    /**
     * Immediately stops active Whisper microphone capture so tapping the mic button while listening
     * turns the microphone off right away.
     */
    fun stopVoiceCapture() {
        sttEngine.stopListening()
        _uiState.update {
            it.copy(
                isListeningVoice = false,
                isVoiceMutedByUser = true,
                voiceRmsDb = 0f,
                liveVoicePartial = ""
            )
        }
    }

    fun setVoiceMutedByUser(muted: Boolean) {
        _uiState.update { it.copy(isVoiceMutedByUser = muted) }
    }

    fun setScreenMode(mode: AppScreenMode) {
        _uiState.update {
            val isModeChange = it.screenMode != mode
            it.copy(
                screenMode = mode,
                isSideMenuOpen = false,
                isLiveCameraActive = if (isModeChange) false else it.isLiveCameraActive,
                pendingAttachments = if (isModeChange) it.pendingAttachments.filterNot { a -> a.id == LIVE_CAMERA_ATTACHMENT_ID } else it.pendingAttachments
            )
        }
    }

    fun toggleSideMenu(open: Boolean? = null) {
        _uiState.update { state ->
            state.copy(isSideMenuOpen = open ?: !state.isSideMenuOpen)
        }
    }

    fun toggleReasoningMode(enabled: Boolean? = null) {
        _uiState.update { state ->
            state.copy(isReasoningToggleEnabled = enabled ?: !state.isReasoningToggleEnabled)
        }
    }

    fun toggleVoiceTrigger(enabled: Boolean) {
        val ctx = getApplication<Application>()
        FossistantApp.isVoiceTriggerEnabled = enabled
        FossistantApp.savePreferences(ctx)
        _uiState.update { it.copy(voiceTriggerEnabled = enabled) }
        if (enabled) {
            org.fossistant.assistant.service.VoiceWakeWordService.startIfEnabled(ctx)
        } else {
            org.fossistant.assistant.service.VoiceWakeWordService.stop(ctx)
        }
    }

    fun toggleWakeWordScreenOnOnly(enabled: Boolean) {
        val ctx = getApplication<Application>()
        FossistantApp.wakeWordScreenOnOnly = enabled
        FossistantApp.savePreferences(ctx)
        _uiState.update { it.copy(wakeWordScreenOnOnly = enabled) }
    }

    fun updateWakeWordConfig(phrase: String, sensitivity: Float) {
        val cleanPhrase = phrase.trim().ifEmpty { "Hey Fossistant" }
        val clampedSens = sensitivity.coerceIn(0.10f, 0.95f)
        val ctx = getApplication<Application>()
        FossistantApp.wakeWordPhrase = cleanPhrase
        FossistantApp.wakeWordSensitivity = clampedSens
        FossistantApp.savePreferences(ctx)
        _uiState.update {
            it.copy(
                wakeWordPhrase = cleanPhrase,
                wakeWordSensitivity = clampedSens
            )
        }
    }

    fun updateBlobMoodTheme(theme: BlobMoodTheme) {
        val ctx = getApplication<Application>()
        FossistantApp.currentMoodTheme = theme
        FossistantApp.savePreferences(ctx)
        AppIconSwitcher.applyLauncherIconForTheme(ctx, theme)
        _uiState.update { it.copy(moodTheme = theme) }
    }

    fun setColorMode(mode: org.fossistant.assistant.model.AppColorMode) {
        val ctx = getApplication<Application>()
        FossistantApp.colorMode = mode
        FossistantApp.savePreferences(ctx)
        _uiState.update { it.copy(colorMode = mode) }
    }

    fun toggleSyncLauncherIcon(enabled: Boolean) {
        val ctx = getApplication<Application>()
        FossistantApp.syncLauncherIconWithTheme = enabled
        FossistantApp.savePreferences(ctx)
        if (enabled) {
            AppIconSwitcher.applyLauncherIconForTheme(ctx, _uiState.value.moodTheme, force = true)
        }
        _uiState.update { it.copy(syncLauncherIconWithTheme = enabled) }
    }

    fun updateCharacterAndLength(
        persona: AiCharacterPersona = _uiState.value.characterPersona,
        lengthPref: ResponseLengthPreference = _uiState.value.responseLength
    ) {
        val ctx = getApplication<Application>()
        FossistantApp.characterPersona = persona
        FossistantApp.responseLength = lengthPref
        FossistantApp.savePreferences(ctx)
        _uiState.update {
            it.copy(
                characterPersona = persona,
                responseLength = lengthPref
            )
        }
        viewModelScope.launch {
            app.gemmaEngine.updateCustomization(
                persona = persona,
                lengthPref = lengthPref,
                customAiName = _uiState.value.aiName,
                customNotes = _uiState.value.customPersonalityInstructions
            )
        }
    }

    fun updateAiIdentityAndPersonality(
        aiName: String = _uiState.value.aiName,
        persona: AiCharacterPersona = _uiState.value.characterPersona,
        customInstructions: String = _uiState.value.customPersonalityInstructions,
        lengthPref: ResponseLengthPreference = _uiState.value.responseLength
    ) {
        val cleanName = aiName.trim().ifEmpty { "Fossistant" }
        val ctx = getApplication<Application>()
        FossistantApp.customAiName = cleanName
        FossistantApp.customPersonalityInstructions = customInstructions
        FossistantApp.characterPersona = persona
        FossistantApp.responseLength = lengthPref
        FossistantApp.savePreferences(ctx)
        _uiState.update {
            it.copy(
                aiName = cleanName,
                characterPersona = persona,
                customPersonalityInstructions = customInstructions,
                responseLength = lengthPref
            )
        }
        viewModelScope.launch {
            app.gemmaEngine.updateCustomization(
                persona = persona,
                lengthPref = lengthPref,
                customAiName = cleanName,
                customNotes = customInstructions
            )
        }
    }

    fun selectVoiceProfile(profile: FastTtsVoiceProfile) {
        app.ttsEngine.selectVoiceProfile(profile)
        FossistantApp.preferredLanguageCode = profile.language.whisperCode
        FossistantApp.savePreferences(getApplication())
        _uiState.update {
            it.copy(
                selectedLanguage = profile.language,
                selectedVoiceProfile = profile
            )
        }
    }

    fun selectLanguage(language: SupportedLanguage) {
        val defaultVoice = FastMultilingualTtsEngine.defaultProfileFor(language)
        selectVoiceProfile(defaultVoice)
    }

    fun previewSelectedVoice() {
        val profile = _uiState.value.selectedVoiceProfile
        val aiName = _uiState.value.aiName.ifBlank { "Fossistant" }
        val sampleText = when (profile.language) {
            SupportedLanguage.SPANISH -> "¡Hola! Soy $aiName hablando con la voz ${profile.name}."
            SupportedLanguage.FRENCH -> "Bonjour ! Je suis $aiName avec la voix ${profile.name}."
            SupportedLanguage.GERMAN -> "Hallo! Ich bin $aiName mit der Stimme ${profile.name}."
            SupportedLanguage.ITALIAN -> "Ciao! Sono $aiName e parlo con la voce ${profile.name}."
            SupportedLanguage.JAPANESE -> "こんにちは！${aiName}の音声プロファイル、${profile.name}です。"
            SupportedLanguage.POLISH -> "Cześć! Jestem $aiName i mówię głosem ${profile.name}."
            SupportedLanguage.PORTUGUESE -> "Olá! Eu sou o $aiName falando com a voz ${profile.name}."
            SupportedLanguage.DUTCH -> "Hallo! Ik ben $aiName en spreek met de stem ${profile.name}."
            SupportedLanguage.RUSSIAN -> "Привет! Я $aiName, говорю голосом ${profile.name}."
            SupportedLanguage.UKRAINIAN -> "Привіт! Я $aiName, розмовляю голосом ${profile.name}."
            SupportedLanguage.CHINESE -> "你好！我是 $aiName，正在使用 ${profile.name} 语音。"
            SupportedLanguage.KOREAN -> "안녕하세요! ${profile.name} 음성으로 말하는 $aiName 입니다."
            SupportedLanguage.TURKISH -> "Merhaba! Ben $aiName, ${profile.name} sesiyle konuşuyorum."
            SupportedLanguage.SWEDISH -> "Hej! Jag är $aiName och talar med rösten ${profile.name}."
            SupportedLanguage.VIETNAMESE -> "Xin chào! Tôi là $aiName đang nói bằng giọng ${profile.name}."
            SupportedLanguage.INDONESIAN -> "Halo! Saya $aiName berbicara dengan suara ${profile.name}."
            SupportedLanguage.ARABIC -> "مرحباً! أنا $aiName أتحدث بصوت ${profile.name}."
            SupportedLanguage.HINDI -> "नमस्ते! मैं $aiName हूँ, ${profile.name} आवाज़ में बात कर रहा हूँ।"
            SupportedLanguage.GREEK -> "Γεια σας! Είμαι ο $aiName και μιλάω με τη φωνή ${profile.name}."
            SupportedLanguage.CZECH -> "Ahoj! Jsem $aiName a mluvím hlasem ${profile.name}."
            SupportedLanguage.ROMANIAN -> "Bună! Sunt $aiName și vorbesc cu vocea ${profile.name}."
            SupportedLanguage.DANISH -> "Hej! Jeg er $aiName og taler med stemmen ${profile.name}."
            SupportedLanguage.HUNGARIAN -> "Helló! $aiName vagyok, és a(z) ${profile.name} hangon beszélek."
            SupportedLanguage.FINNISH -> "Hei! Olen $aiName ja puhun äänellä ${profile.name}."
            SupportedLanguage.NORWEGIAN -> "Hei! Jeg er $aiName og snakker med stemmen ${profile.name}."
            else -> "Hello! I am $aiName speaking with the ${profile.name} voice."
        }
        app.ttsEngine.speakFast(sampleText, flushQueue = true, languageTag = profile.language.code)
    }

    fun toggleAiMemory(enabled: Boolean) {
        FossistantApp.aiMemoryEnabled = enabled
        FossistantApp.savePreferences(getApplication())
        app.memoryManager.isMemoryEnabled = enabled
        app.gemmaEngine.isMemoryEnabled = enabled
        app.gemmaEngine.notifyMemoriesChanged()
        _uiState.update { it.copy(aiMemoryEnabled = enabled) }
    }

    fun addMemoryFact(factText: String, category: String = "USER_FACT") {
        if (factText.isBlank()) return
        app.memoryManager.rememberFact(factText, category)
    }

    fun removeMemoryFact(id: String) {
        app.memoryManager.removeFact(id)
    }

    fun clearAllMemories() {
        app.memoryManager.clearAll()
    }

    fun stopGeneration() {
        activeGenerationJob?.cancel()
        app.gemmaEngine.cancelCurrentGeneration()
        app.imageGenEngine.cancelGeneration()
        app.ttsEngine.stop()
        _uiState.update { state ->
            val updated = state.messages.map { msg ->
                if (msg.isStreaming || msg.isReasoningPhase) {
                    msg.copy(
                        isStreaming = false,
                        isReasoningPhase = false,
                        text = msg.text.ifBlank { "Stopped." }
                    )
                } else {
                    msg
                }
            }
            state.copy(messages = updated, isGenerating = false, isReasoning = false)
        }
    }

    fun renameChatSession(sessionId: String, newTitle: String) {
        app.chatHistoryStore.rename(sessionId, newTitle)
    }

    fun toggleChatPinned(sessionId: String) {
        val current = app.chatHistoryStore.sessions.value.firstOrNull { it.id == sessionId } ?: return
        app.chatHistoryStore.setPinned(sessionId, !current.pinned)
    }

    fun startNewConversation() {
        val currentMessages = _uiState.value.messages
        val currentSessionId = _uiState.value.currentChatSessionId
        if (currentMessages.isNotEmpty()) {
            saveCurrentChatSession(currentSessionId, currentMessages)
        }
        activeGenerationJob?.cancel()
        app.imageGenEngine.cancelGeneration()
        app.ttsEngine.stop()
        app.chatHistoryStore.lastOpenedChatId = null
        viewModelScope.launch {
            app.gemmaEngine.resetConversation()
        }
        _uiState.update {
            it.copy(
                messages = emptyList(),
                currentChatSessionId = UUID.randomUUID().toString(),
                screenMode = AppScreenMode.OPEN_HOME,
                isSideMenuOpen = false,
                pendingAttachments = emptyList(),
                activeProjectId = null,
                activeProjectName = null,
                isReasoning = false,
                isGenerating = false,
                liveVoicePartial = "",
                errorMessage = null,
                isGemmaLoadedInRam = app.gemmaEngine.isNativeModelLoaded
            )
        }
    }

    fun deleteChatSession(sessionId: String) {
        app.chatHistoryStore.delete(sessionId)
        _uiState.update { state ->
            val isCurrent = (state.currentChatSessionId == sessionId)
            state.copy(
                messages = if (isCurrent) emptyList() else state.messages,
                screenMode = if (isCurrent) AppScreenMode.OPEN_HOME else state.screenMode,
                currentChatSessionId = if (isCurrent) UUID.randomUUID().toString() else state.currentChatSessionId
            )
        }
    }

    fun clearAllChatSessions() {
        activeGenerationJob?.cancel()
        app.imageGenEngine.cancelGeneration()
        app.ttsEngine.stop()
        app.chatHistoryStore.clear()
        _uiState.update {
            it.copy(
                messages = emptyList(),
                currentChatSessionId = UUID.randomUUID().toString(),
                screenMode = AppScreenMode.OPEN_HOME,
                isSideMenuOpen = false
            )
        }
    }

    private fun saveCurrentChatSession(sessionId: String, messages: List<ChatMessage>) {
        if (messages.isEmpty() || _uiState.value.isTemporaryChat) return
        val firstUserMsg = messages.firstOrNull { it.isUser }?.text ?: "Chat Session"
        val title = firstUserMsg.take(34).trim().replaceFirstChar { it.uppercase() }
        val existing = app.chatHistoryStore.sessions.value.firstOrNull { it.id == sessionId }
        app.chatHistoryStore.lastOpenedChatId = sessionId
        app.chatHistoryStore.upsert(
            PreviousChatSession(
                id = sessionId,
                title = existing?.title ?: title,
                messages = messages,
                locked = existing?.locked ?: false,
                projectId = _uiState.value.activeProjectId,
                pinned = existing?.pinned ?: false,
                updatedAtEpochMs = System.currentTimeMillis()
            )
        )
    }

    // ---- Temporary chats, locked chats and projects ----------------------------------------------------

    /** Starts a temporary chat (not saved, no memory), or leaves it for a normal new chat. */
    fun setTemporaryChat(enabled: Boolean) {
        startNewConversation()
        app.gemmaEngine.isTemporaryChat = enabled
        _uiState.update { it.copy(isTemporaryChat = enabled) }
    }

    fun setChatLocked(sessionId: String, locked: Boolean) {
        val session = app.chatHistoryStore.sessions.value.firstOrNull { it.id == sessionId } ?: return
        app.chatHistoryStore.upsert(session.copy(locked = locked))
    }

    fun setLockedChatsUnlocked(unlocked: Boolean) {
        _uiState.update { it.copy(lockedChatsUnlocked = unlocked) }
    }

    /**
     * Reopens the chat that was open when the app last closed (after an update or restart), with its history
     * given back to the model. Locked chats stay closed.
     */
    fun restoreLastChat() {
        if (_uiState.value.messages.isNotEmpty()) return
        viewModelScope.launch {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                app.chatHistoryStore.loadIfNeeded()
            }
            if (_uiState.value.messages.isNotEmpty()) return@launch
            val store = app.chatHistoryStore
            if (System.currentTimeMillis() - store.lastChatUsedAtMs > RESUME_CHAT_WINDOW_MS) return@launch
            val id = store.lastOpenedChatId ?: return@launch
            val session = store.sessions.value.firstOrNull { it.id == id } ?: return@launch
            if (session.locked || session.messages.isEmpty()) return@launch
            openPreviousChat(session)
        }
    }

    private var backgroundedAtMs = 0L

    /** The main screen went to the background: remember when, so a much later return starts fresh. */
    fun onAppBackgrounded() {
        backgroundedAtMs = System.currentTimeMillis()
        if (_uiState.value.messages.isNotEmpty() && !_uiState.value.isTemporaryChat) app.chatHistoryStore.touchLastChat()
    }

    /**
     * The main screen is visible again. Back within [RESUME_CHAT_WINDOW_MS]: the chat stays. Later than that: the
     * start page with a new chat (the old one is saved in the menu), like opening the app fresh.
     */
    fun onAppForegrounded() {
        val away = if (backgroundedAtMs == 0L) 0L else System.currentTimeMillis() - backgroundedAtMs
        backgroundedAtMs = 0L
        val state = _uiState.value
        if (away > RESUME_CHAT_WINDOW_MS && state.messages.isNotEmpty() && !state.isGenerating && !state.isReasoning &&
            state.screenMode != AppScreenMode.VOICE_MODE
        ) {
            if (state.isTemporaryChat) setTemporaryChat(false) else startNewConversation()
        }
    }

    /** Opens a saved chat by id (e.g. from a scheduled-task notification); locked chats stay closed. */
    fun openChatById(sessionId: String) {
        viewModelScope.launch {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                app.chatHistoryStore.loadIfNeeded()
            }
            val session = app.chatHistoryStore.sessions.value.firstOrNull { it.id == sessionId } ?: return@launch
            if (session.locked && !_uiState.value.lockedChatsUnlocked) {
                reportError("That chat is locked. Unlock locked chats in the menu first.")
                return@launch
            }
            openPreviousChat(session)
        }
    }

    /** Starts a new chat inside a project. */
    fun startProjectChat(projectId: String) {
        viewModelScope.launch {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                app.features.projects.loadIfNeeded()
            }
            val project = app.features.projects.get(projectId) ?: return@launch
            startNewConversation()
            _uiState.update {
                it.copy(activeProjectId = project.id, activeProjectName = project.name, screenMode = AppScreenMode.TEXT_CHAT)
            }
        }
    }

    fun exportData(target: Uri, password: String = "") {
        _uiState.update { it.copy(isBackupRunning = true, backupStatus = "Exporting your data...") }
        viewModelScope.launch {
            val result = org.fossistant.assistant.features.DataBackup.export(getApplication(), target, password)
            _uiState.update {
                it.copy(
                    isBackupRunning = false,
                    backupStatus = result.fold(
                        { s ->
                            val encNote = if (password.isNotBlank()) " (AES-256 encrypted)" else ""
                            "Exported ${s.chats} chats, ${s.attachments} pictures and files, and ${s.files} other files (memories, skills, projects, recordings, settings)$encNote."
                        },
                        { e -> "Export failed: ${e.message}" }
                    )
                )
            }
        }
    }

    fun importData(source: Uri, password: String = "") {
        _uiState.update { it.copy(isBackupRunning = true, backupStatus = "Importing your data...") }
        viewModelScope.launch {
            val result = org.fossistant.assistant.features.DataBackup.import(getApplication(), source, password)
            _uiState.update {
                it.copy(
                    isBackupRunning = false,
                    backupNeedsRestart = result.isSuccess,
                    backupStatus = result.fold(
                        { s -> "Imported ${s.chats} chats, ${s.attachments} pictures and files, and ${s.files} other files. Fossistant restarts to load them." },
                        { e -> "Import failed: ${e.message}" }
                    )
                )
            }
        }
    }

    fun dismissBackupStatus() {
        val restart = _uiState.value.backupNeedsRestart
        _uiState.update { it.copy(backupStatus = null, backupNeedsRestart = false) }
        if (restart) org.fossistant.assistant.features.DataBackup.restartApp(getApplication())
    }

    fun setResearchArmed(armed: Boolean) {
        _uiState.update { it.copy(isResearchArmed = armed) }
    }

    private fun imageGenReadySet() =
        org.fossistant.assistant.model.ImageGenModelChoice.entries.filter { app.imageGenEngine.isReady(it) }.toSet()

    /**
     * Picked in the plus menu: a downloaded model switches image mode on (or off when it's already on);
     * a missing one starts its download, which then switches image mode on when it finishes.
     */
    fun pickImageModel(choice: org.fossistant.assistant.model.ImageGenModelChoice) {
        if (app.imageGenEngine.isReady(choice)) {
            _uiState.update {
                it.copy(
                    imageGenArmed = if (it.imageGenArmed == choice) null else choice,
                    imageGenReady = imageGenReadySet(),
                    isResearchArmed = false
                )
            }
        } else {
            app.imageGenEngine.startDownload(choice)
        }
    }

    fun cancelImageModelDownload(choice: org.fossistant.assistant.model.ImageGenModelChoice) {
        app.imageGenEngine.cancelDownload(choice)
    }

    fun disarmImageGen() {
        app.imageGenEngine.cancelGeneration()
        app.imageGenEngine.release()
        _uiState.update { it.copy(imageGenArmed = null) }
    }

    /**
     * Draws [prompt] with [choice]. An attached photo is edited instead (img2img). The answer bubble shows the
     * step count while it works and the finished picture as an image attachment.
     */
    private fun startImageGeneration(
        prompt: String,
        choice: org.fossistant.assistant.model.ImageGenModelChoice,
        attachments: List<MediaAttachment>
    ) {
        val source = attachments.firstOrNull { it.modality == MediaModality.IMAGE }
        val userMessage = ChatMessage(id = UUID.randomUUID().toString(), isUser = true, text = prompt, attachments = attachments)
        val answerId = UUID.randomUUID().toString()
        activeGenerationJob?.cancel()
        app.imageGenEngine.cancelGeneration()
        app.ttsEngine.stop()
        app.gemmaEngine.cancelCurrentGeneration()
        val verb = if (source != null) "Editing your picture" else "Drawing"
        _uiState.update {
            it.copy(
                screenMode = AppScreenMode.TEXT_CHAT,
                isSideMenuOpen = false,
                messages = it.messages + userMessage + ChatMessage(
                    id = answerId,
                    isUser = false,
                    text = "$verb with ${choice.displayName}…",
                    isStreaming = true,
                    modelName = choice.displayName
                ),
                pendingAttachments = emptyList(),
                isGenerating = true,
                isReasoning = false,
                errorMessage = null
            )
        }
        val targetSessionId = _uiState.value.currentChatSessionId
        fun post(message: ChatMessage, busy: Boolean) = _uiState.update { state ->
            if (state.currentChatSessionId != targetSessionId) return@update state
            val index = state.messages.indexOfFirst { it.id == answerId }
            val list = if (index >= 0) state.messages.toMutableList().apply { set(index, message) } else state.messages + message
            state.copy(messages = list, isGenerating = busy)
        }
        activeGenerationJob = viewModelScope.launch {
            var initBitmap: android.graphics.Bitmap? = null
            try {
                // Free Gemma weights before loading Stable Diffusion so 8 GB devices don't OOM.
                app.gemmaPausedForPicture = true
                app.gemmaEngine.releaseMemory()
                initBitmap = source?.let { loadAttachmentBitmap(it) }
                val picture = app.imageGenEngine.generate(choice, prompt, initImage = initBitmap) { step, steps ->
                    post(
                        ChatMessage(id = answerId, isUser = false, text = "$verb with ${choice.displayName}… step $step of $steps", isStreaming = true, modelName = choice.displayName),
                        true
                    )
                }
                val file = picture.file
                val image = MediaAttachment(
                    id = "generated_${file.name}",
                    uriString = file.absolutePath,
                    fileName = file.name,
                    modality = MediaModality.IMAGE,
                    mimeType = "image/png",
                    sizeBytes = file.length()
                )
                post(
                    ChatMessage(id = answerId, isUser = false, text = picture.summary, attachments = listOf(image), modelName = choice.displayName),
                    false
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                post(ChatMessage(id = answerId, isUser = false, text = "Stopped.", modelName = choice.displayName), false)
                throw e
            } catch (e: Throwable) {
                post(
                    ChatMessage(id = answerId, isUser = false, text = "I couldn't make that picture.", errorMessage = e.message, modelName = choice.displayName),
                    false
                )
            } finally {
                initBitmap?.let { if (!it.isRecycled) runCatching { it.recycle() } }
                val current = _uiState.value
                if (current.currentChatSessionId == targetSessionId) {
                    _uiState.update { it.copy(isGenerating = false) }
                    saveCurrentChatSession(targetSessionId, _uiState.value.messages)
                }
            }
        }
    }

    private suspend fun loadAttachmentBitmap(attachment: MediaAttachment): android.graphics.Bitmap? =
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val uri = Uri.parse(attachment.uriString)
                val isLocalFile = uri.scheme == null || uri.scheme == "file"
                val localPath = if (isLocalFile) (uri.path ?: attachment.uriString) else null
                val orientation = runCatching {
                    if (localPath != null) {
                        android.media.ExifInterface(localPath).getAttributeInt(
                            android.media.ExifInterface.TAG_ORIENTATION,
                            android.media.ExifInterface.ORIENTATION_NORMAL
                        )
                    } else {
                        getApplication<Application>().contentResolver.openInputStream(uri)?.use {
                            android.media.ExifInterface(it).getAttributeInt(
                                android.media.ExifInterface.TAG_ORIENTATION,
                                android.media.ExifInterface.ORIENTATION_NORMAL
                            )
                        }
                    }
                }.getOrNull() ?: android.media.ExifInterface.ORIENTATION_NORMAL
                val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                if (localPath != null) {
                    android.graphics.BitmapFactory.decodeFile(localPath, bounds)
                } else {
                    getApplication<Application>().contentResolver.openInputStream(uri)?.use { input ->
                        android.graphics.BitmapFactory.decodeStream(input, null, bounds)
                    } ?: return@runCatching null
                }
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
                // Decode near 512 px so a 50 MP photo doesn't take hundreds of MB in heap.
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 512) sample *= 2
                val decodeOpts = android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }
                val bmp = if (localPath != null) {
                    android.graphics.BitmapFactory.decodeFile(localPath, decodeOpts)
                } else {
                    getApplication<Application>().contentResolver.openInputStream(uri)?.use { input ->
                        android.graphics.BitmapFactory.decodeStream(input, null, decodeOpts)
                    }
                } ?: return@runCatching null
                org.fossistant.assistant.engine.MultimodalChunkProcessor(getApplication()).applyExifOrientation(bmp, orientation)
            }.getOrNull()
        }

    /** Moves the current chat into [project] (or out of any project); an empty chat just starts in it. */
    fun setChatProject(project: org.fossistant.assistant.features.Project?) {
        if (project != null && _uiState.value.messages.isEmpty()) {
            startProjectChat(project.id)
            return
        }
        _uiState.update { it.copy(activeProjectId = project?.id, activeProjectName = project?.name) }
        saveCurrentChatSession(_uiState.value.currentChatSessionId, _uiState.value.messages)
    }

    fun leaveProject() {
        _uiState.update { it.copy(activeProjectId = null, activeProjectName = null) }
    }

    // ---- PDF export, screen context ---------------------------------------------------------------------

    /** Saves [text] as a PDF in Downloads/Fossistant and opens it. */
    fun saveAsPdf(text: String, title: String? = null) {
        val ctx = getApplication<Application>()
        val docTitle = title ?: text.lineSequence().firstOrNull { it.isNotBlank() }
            ?.trim()?.trimStart('#', ' ')?.take(60) ?: "Fossistant answer"
        viewModelScope.launch {
            val result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                org.fossistant.assistant.features.PdfExporter.export(ctx, docTitle, text)
            }
            result.onSuccess { saved ->
                org.fossistant.assistant.features.PdfExporter.open(ctx, saved.uri)
            }.onFailure { reportError("Couldn't save the PDF: ${it.message}") }
        }
    }

    fun hasAssistScreenshot(): Boolean {
        val jpeg = FossistantApp.lastCapturedScreenshotJpeg ?: return false
        return jpeg.isNotEmpty() &&
            System.currentTimeMillis() - FossistantApp.lastCapturedScreenshotAtMs < SCREENSHOT_MAX_AGE_MS
    }

    fun canUseCircleToSearch(): Boolean =
        hasAssistScreenshot() || FossistantAgentAccessibilityService.activeInstance != null

    /**
     * Supplies a fresh screenshot JPEG for Circle to Search: uses the recent assist screenshot if
     * available, otherwise waits briefly for overlay UI to hide and captures via Accessibility.
     */
    fun ensureScreenshotForCircleToSearch(onResult: (ByteArray?) -> Unit) {
        val existing = FossistantApp.lastCapturedScreenshotJpeg
        if (existing != null && hasAssistScreenshot()) {
            onResult(existing)
            return
        }
        val service = FossistantAgentAccessibilityService.activeInstance
        if (service == null) {
            onResult(null)
            return
        }
        viewModelScope.launch {
            val captured = try {
                delay(180L)
                service.captureScreenshotJpeg(maxDimension = 1280)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (t: Throwable) {
                org.fossistant.assistant.util.AppLogger.w("AssistantViewModel", "Circle to Search screenshot capture failed", t)
                null
            }
            if (captured != null) {
                FossistantApp.lastCapturedScreenshotJpeg = captured
                FossistantApp.lastCapturedScreenshotAtMs = System.currentTimeMillis()
            }
            onResult(captured)
        }
    }

    /**
     * Attaches a cropped Circle to Search JPEG region to the next prompt without attaching the
     * full screenshot or unrelated screen-wide text dump.
     */
    suspend fun attachCroppedScreenshotRegionAsync(croppedJpeg: ByteArray): Boolean {
        if (croppedJpeg.isEmpty()) return false
        val imageAttachment = writeCachedScreenAttachmentAsync(
            jpeg = croppedJpeg,
            filePrefix = "circle_search_",
            displayName = "Circled_Screen_Region.jpg"
        )
        _uiState.update { state ->
            state.copy(
                pendingAttachments = state.pendingAttachments.filterNot {
                    it.id == "assist_screenshot" || it.id == "screen_context_live"
                } + imageAttachment
            )
        }
        return true
    }

    private suspend fun writeCachedScreenAttachmentAsync(
        jpeg: ByteArray,
        filePrefix: String,
        displayName: String
    ): MediaAttachment {
        val ctx = getApplication<Application>()
        val file = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val shotDir = File(ctx.cacheDir, "screenshots").apply { mkdirs() }
            val target = File(shotDir, "$filePrefix${System.currentTimeMillis()}.jpg").apply { writeBytes(jpeg) }
            runCatching {
                shotDir.listFiles { f -> f.name.startsWith(filePrefix) && f != target }?.forEach { it.delete() }
            }
            target
        }
        return MediaAttachment(
            id = "assist_screenshot",
            uriString = file.absolutePath,
            fileName = displayName,
            modality = MediaModality.IMAGE,
            mimeType = "image/jpeg",
            sizeBytes = jpeg.size.toLong()
        )
    }

    /**
     * Attaches the screenshot Android took when the assistant was opened over another app (needs "Use
     * screenshot" in the default assistant settings), plus the screen text. Returns false if none is available.
     */
    suspend fun attachAssistScreenshotAsync(): Boolean {
        val jpeg = FossistantApp.lastCapturedScreenshotJpeg
        if (jpeg == null || !hasAssistScreenshot()) return false
        val imageAttachment = writeCachedScreenAttachmentAsync(
            jpeg = jpeg,
            filePrefix = "assist_screen_",
            displayName = "Screen"
        )
        val screenText = FossistantApp.lastCapturedScreenContext?.takeIf { it.isNotBlank() }
        val textAttachment = screenText?.let { dump ->
            MediaAttachment(
                id = "screen_context_live",
                uriString = "screen://current",
                fileName = "Active_Screen_Context.txt",
                modality = MediaModality.LARGE_TEXT,
                mimeType = "text/plain",
                sizeBytes = dump.length.toLong(),
                extractedTextPreview = dump
            )
        }
        val replacedIds = setOfNotNull(imageAttachment.id, textAttachment?.id)
        _uiState.update { state ->
            state.copy(
                pendingAttachments = state.pendingAttachments.filterNot { it.id in replacedIds } +
                    listOfNotNull(imageAttachment, textAttachment)
            )
        }
        return true
    }

    // ---- Deep Research ---------------------------------------------------------------------------------

    /** Runs Deep Research on [question]: progress shows as the answer's status, then the cited report. */
    fun startDeepResearch(question: String) {
        val q = question.trim()
        if (q.isEmpty()) return
        val targetSessionId = _uiState.value.currentChatSessionId
        val userMessage = ChatMessage(id = UUID.randomUUID().toString(), isUser = true, text = "Deep research: $q")
        val answerId = UUID.randomUUID().toString()
        activeGenerationJob?.cancel()
        app.imageGenEngine.cancelGeneration()
        app.gemmaEngine.cancelCurrentGeneration()
        app.ttsEngine.stop()
        _uiState.update {
            it.copy(
                screenMode = AppScreenMode.TEXT_CHAT,
                isSideMenuOpen = false,
                messages = it.messages + userMessage,
                isReasoning = true,
                isGenerating = false,
                errorMessage = null
            )
        }
        activeGenerationJob = viewModelScope.launch {
            try {
                app.features.research.run(q).collect { update ->
                    val message = ChatMessage(
                        id = answerId,
                        isUser = false,
                        text = update.report ?: update.status,
                        isStreaming = !update.done,
                        isReasoningPhase = !update.done,
                        errorMessage = if (update.failed) update.status else null
                    )
                    _uiState.update { state ->
                        if (state.currentChatSessionId != targetSessionId) return@update state
                        val index = state.messages.indexOfFirst { it.id == answerId }
                        val list = if (index >= 0) state.messages.toMutableList().apply { set(index, message) } else state.messages + message
                        state.copy(messages = list, isReasoning = !update.done, isGenerating = false)
                    }
                }
                if (_uiState.value.currentChatSessionId == targetSessionId) {
                    app.gemmaEngine.recordExternalTurn(
                        userMessage.text,
                        _uiState.value.messages.lastOrNull { it.id == answerId }?.text.orEmpty()
                    )
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (t: Throwable) {
                org.fossistant.assistant.util.AppLogger.e("AssistantViewModel", "Deep research failed", t)
                if (_uiState.value.currentChatSessionId == targetSessionId) {
                    _uiState.update { it.copy(errorMessage = "Deep research failed: ${t.message}") }
                }
            } finally {
                if (_uiState.value.currentChatSessionId == targetSessionId) {
                    _uiState.update { it.copy(isReasoning = false, isGenerating = false) }
                    saveCurrentChatSession(targetSessionId, _uiState.value.messages)
                }
            }
        }
    }

    fun openPreviousChat(session: PreviousChatSession) {
        val currentMessages = _uiState.value.messages
        val currentSessionId = _uiState.value.currentChatSessionId
        if (currentMessages.isNotEmpty() && currentSessionId != session.id) {
            saveCurrentChatSession(currentSessionId, currentMessages)
        }
        activeGenerationJob?.cancel()
        app.imageGenEngine.cancelGeneration()
        app.gemmaEngine.cancelCurrentGeneration()
        app.ttsEngine.stop()
        sttEngine.stopListening()
        if (session.messages.isNotEmpty()) {
            app.chatHistoryStore.lastOpenedChatId = session.id
            // Give Gemma the reopened chat as its conversation history, so it remembers what was said there.
            app.gemmaEngine.loadConversation(session.messages)
            val project = session.projectId?.let { id -> app.features.projects.get(id) }
            _uiState.update {
                it.copy(
                    messages = session.messages,
                    currentChatSessionId = session.id,
                    activeProjectId = project?.id,
                    activeProjectName = project?.name,
                    pendingAttachments = emptyList(),
                    isReasoning = false,
                    isGenerating = false,
                    isListeningVoice = false,
                    liveVoicePartial = "",
                    screenMode = AppScreenMode.TEXT_CHAT,
                    isSideMenuOpen = false
                )
            }
        } else {
            _uiState.update {
                it.copy(
                    messages = emptyList(),
                    currentChatSessionId = session.id,
                    pendingAttachments = emptyList(),
                    isReasoning = false,
                    isGenerating = false,
                    isListeningVoice = false,
                    liveVoicePartial = "",
                    screenMode = AppScreenMode.OPEN_HOME,
                    isSideMenuOpen = false
                )
            }
            sendPrompt(session.title)
        }
    }

    /** On-device language identification (Android's TextClassifier); null when unsure. */
    private suspend fun detectTextLanguageTag(text: String): String? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
        runCatching {
            val manager = getApplication<Application>()
                .getSystemService(android.view.textclassifier.TextClassificationManager::class.java)
            val result = manager.textClassifier.detectLanguage(
                android.view.textclassifier.TextLanguage.Request.Builder(text).build()
            )
            if (result.localeHypothesisCount == 0) return@runCatching null
            val best = result.getLocale(0)
            if (result.getConfidenceScore(best) >= 0.5f) best.toLanguageTag() else null
        }.getOrNull()
    }

    fun speakMessage(text: String) {
        if (text.isNotBlank()) {
            app.ttsEngine.speakFast(text, flushQueue = true)
        }
    }

    fun sendPrompt(
        rawPrompt: String,
        stayInVoiceMode: Boolean = false,
        forceSpeakResponse: Boolean = false
    ) {
        // Experimental Gemma voice input: the "prompt" is a recording, sent to Gemma as audio with no words.
        val voiceClipPath = WhisperMultilingualSttEngine.voiceAudioPath(rawPrompt)
        val voiceClip = voiceClipPath?.let { File(it) }?.takeIf { it.exists() }
        if (voiceClipPath != null && voiceClip == null) return
        val prompt = if (voiceClip != null) "" else rawPrompt.trim()
        val stateSnapshot = _uiState.value
        if (stateSnapshot.isResearchArmed && prompt.isNotEmpty() && stateSnapshot.screenMode != AppScreenMode.VOICE_MODE) {
            _uiState.update { it.copy(isResearchArmed = false) }
            startDeepResearch(prompt)
            return
        }
        stateSnapshot.imageGenArmed?.let { choice ->
            if (prompt.isNotEmpty() && stateSnapshot.screenMode != AppScreenMode.VOICE_MODE) {
                startImageGeneration(prompt, choice, stateSnapshot.pendingAttachments.filterNot { it.id == LIVE_CAMERA_ATTACHMENT_ID })
                return
            }
        }
        DEEP_RESEARCH_PREFIX.find(prompt)?.let { match ->
            if (stateSnapshot.pendingAttachments.isEmpty() && stateSnapshot.screenMode != AppScreenMode.VOICE_MODE) {
                startDeepResearch(prompt.substring(match.range.last + 1))
                return
            }
        }
        val rawAttachments = stateSnapshot.pendingAttachments + listOfNotNull(voiceClip?.let {
            MediaAttachment(
                id = UUID.randomUUID().toString(),
                uriString = it.absolutePath,
                fileName = "Voice message",
                modality = MediaModality.AUDIO,
                mimeType = "audio/wav",
                sizeBytes = it.length()
            )
        })
        if (prompt.isEmpty() && rawAttachments.isEmpty()) return

        val enableReasoning = stateSnapshot.isReasoningToggleEnabled
        val userMessageId = UUID.randomUUID().toString()
        val userMessage = ChatMessage(
            id = userMessageId,
            isUser = true,
            text = if (voiceClip != null) "(Voice message)" else prompt.ifEmpty { "[Attached ${rawAttachments.size} file(s)]" },
            attachments = rawAttachments
        )

        // Keep live camera frame attachment if Live Camera Viewfinder is still active
        val retainedAttachments = if (stateSnapshot.isLiveCameraActive) {
            stateSnapshot.pendingAttachments.filter { it.id == LIVE_CAMERA_ATTACHMENT_ID }
        } else {
            emptyList()
        }

        // Enter AI_REASONING (only if enabled) or AI_TALKING/generating state
        _uiState.update { state ->
            val isInVoice = stayInVoiceMode || state.screenMode == AppScreenMode.VOICE_MODE
            val shouldListen = isInVoice && !state.isVoiceMutedByUser && FossistantApp.isVoiceDuplexMode
            state.copy(
                screenMode = if (isInVoice) AppScreenMode.VOICE_MODE else AppScreenMode.TEXT_CHAT,
                isSideMenuOpen = false,
                messages = state.messages + userMessage,
                pendingAttachments = retainedAttachments,
                isListeningVoice = shouldListen,
                isReasoning = enableReasoning,
                isGenerating = !enableReasoning,
                liveVoicePartial = "",
                errorMessage = null
            )
        }
        if (!FossistantApp.isVoiceDuplexMode) {
            sttEngine.stopListening()
        }
        saveCurrentChatSession(_uiState.value.currentChatSessionId, _uiState.value.messages)

        val isVoiceSession = stayInVoiceMode || stateSnapshot.screenMode == AppScreenMode.VOICE_MODE || forceSpeakResponse
        app.gemmaEngine.isVoiceMode = isVoiceSession

        // A turn whose answer is already shown may still be finishing Gemma's hidden second pass (at most a few
        // seconds): let it end and start after it, since cancelling LiteRT mid-pass leaves a stale cancel behind.
        val previousTurn = activeGenerationJob
        val previousTurnAnswered = app.gemmaEngine.isFinishingAnsweredTurn
        if (!previousTurnAnswered) {
            previousTurn?.cancel()
            app.gemmaEngine.cancelCurrentGeneration()
        }
        app.ttsEngine.stop()
        activeGenerationJob = viewModelScope.launch {
            if (previousTurnAnswered) previousTurn?.join()
            try {
                // The live camera keeps overwriting one frame file; snapshot off the Main thread so each
                // question keeps its own frame copy without blocking UI rendering or prefill start.
                val attachments = if (rawAttachments.any { it.id == LIVE_CAMERA_ATTACHMENT_ID }) {
                    val snapshotted = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        rawAttachments.map { attachment ->
                            if (attachment.id == LIVE_CAMERA_ATTACHMENT_ID) snapshotLiveFrame(attachment) else attachment
                        }
                    }
                    _uiState.update { state ->
                        val idx = state.messages.indexOfFirst { it.id == userMessageId }
                        if (idx >= 0) {
                            val updated = state.messages.toMutableList()
                            updated[idx] = updated[idx].copy(attachments = snapshotted)
                            state.copy(messages = updated)
                        } else {
                            state
                        }
                    }
                    snapshotted
                } else {
                    rawAttachments
                }

                val shouldSpeak = isVoiceSession && stateSnapshot.voiceProfilesEnabled && stateSnapshot.soundNotificationsEnabled
                // Language the answer is spoken in: skipped entirely in text chat; when needed for speech,
                // TextClassifier runs in parallel with LLM prefill instead of delaying prompt submission.
                var resolvedReplyLanguage: String? = when {
                    !shouldSpeak -> null
                    !stateSnapshot.selectedLanguage.isAuto -> stateSnapshot.selectedLanguage.code
                    // No transcript to detect the language from: keep the voice's current language.
                    voiceClip != null -> null
                    isVoiceSession && sttEngine.lastDetectedLanguage.value != null ->
                        SupportedLanguage.fromCode(sttEngine.lastDetectedLanguage.value).code
                    else -> null
                }
                val needsTextLanguageId = shouldSpeak &&
                    stateSnapshot.selectedLanguage.isAuto &&
                    voiceClip == null &&
                    resolvedReplyLanguage == null &&
                    prompt.isNotBlank()
                val replyLanguageDeferred = if (needsTextLanguageId) {
                    async(kotlinx.coroutines.Dispatchers.Default) { detectTextLanguageTag(prompt) }
                } else {
                    null
                }
                var languageResolved = !needsTextLanguageId
                suspend fun resolveReplyLanguage(): String? {
                    if (!languageResolved) {
                        resolvedReplyLanguage = replyLanguageDeferred?.await()
                        languageResolved = true
                    }
                    return resolvedReplyLanguage
                }

                var spokenCharCount = 0
                var spokenText = ""
                var isFirstTtsChunk = true
                var lastUiEmitMs = 0L
                var lastUiReasoningPhase: Boolean? = null
                var lastUiToolCount = -1

                val turnContext = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    app.features.turnContext(prompt, stateSnapshot.activeProjectId)
                }
                app.gemmaEngine.processUserTurn(
                    prompt = if (voiceClip != null) "" else prompt.ifEmpty { "Describe what you see in the attached image or context." },
                    attachments = attachments,
                    enableReasoning = enableReasoning,
                    turnContext = turnContext
                ).collect { assistantMsg ->
                    val nowMs = android.os.SystemClock.elapsedRealtime()
                    val phaseChanged = lastUiReasoningPhase != assistantMsg.isReasoningPhase
                    val toolsChanged = lastUiToolCount != assistantMsg.toolExecutions.size
                    val mustFlushUi = lastUiEmitMs == 0L ||
                        !assistantMsg.isStreaming ||
                        phaseChanged ||
                        toolsChanged ||
                        assistantMsg.errorMessage != null ||
                        (nowMs - lastUiEmitMs) >= 50L
                    if (mustFlushUi) {
                        lastUiEmitMs = nowMs
                        lastUiReasoningPhase = assistantMsg.isReasoningPhase
                        lastUiToolCount = assistantMsg.toolExecutions.size
                        _uiState.update { state ->
                            val existingIdx = state.messages.indexOfFirst { it.id == assistantMsg.id }
                            val updatedList = if (existingIdx >= 0) {
                                state.messages.toMutableList().apply { set(existingIdx, assistantMsg) }
                            } else {
                                state.messages + assistantMsg
                            }
                            state.copy(
                                messages = updatedList,
                                // Stay in AI_REASONING while the model is in its <think> phase;
                                // once visible answer tokens stream, switch to AI_TALKING!
                                isReasoning = assistantMsg.isReasoningPhase,
                                isGenerating = assistantMsg.isStreaming && !assistantMsg.isReasoningPhase,
                                isGemmaLoadedInRam = app.gemmaEngine.isNativeModelLoaded,
                                errorMessage = assistantMsg.errorMessage ?: state.errorMessage
                            )
                        }
                    }

                    // Streaming Parallel TTS: Speak sentences in parallel as tokens stream from the model!
                    if (shouldSpeak && !assistantMsg.isReasoningPhase) {
                        if (spokenText.isNotEmpty() && !assistantMsg.text.startsWith(spokenText)) {
                            // Text was rewritten (e.g. final cleanup); re-anchor after the longest spoken prefix.
                            spokenCharCount = assistantMsg.text.commonPrefixWith(spokenText).length
                        }
                    }
                    if (shouldSpeak && !assistantMsg.isReasoningPhase && assistantMsg.text.length > spokenCharCount) {
                        var unhandled = assistantMsg.text.substring(spokenCharCount)
                        var match = SENTENCE_SPLIT_REGEX.find(unhandled)
                        while (match != null) {
                            val endIdx = match.range.last + 1
                            val clause = unhandled.substring(0, match.range.first + 1).trim()
                            if (clause.isNotEmpty()) {
                                app.ttsEngine.speakFast(clause, flushQueue = isFirstTtsChunk, languageTag = resolveReplyLanguage())
                                isFirstTtsChunk = false
                            }
                            spokenCharCount += endIdx
                            spokenText = assistantMsg.text.substring(0, spokenCharCount)
                            unhandled = assistantMsg.text.substring(spokenCharCount)
                            match = SENTENCE_SPLIT_REGEX.find(unhandled)
                        }
                        // Lower time-to-first-audio: flush the first chunk early on a natural clause boundary.
                        if (isFirstTtsChunk && unhandled.length >= FIRST_CLAUSE_MIN_CHARS) {
                            val clauseMatch = FIRST_CLAUSE_SPLIT_REGEX.find(unhandled)
                            if (clauseMatch != null && clauseMatch.range.first >= FIRST_CLAUSE_MIN_BREAK_INDEX) {
                                val endIdx = clauseMatch.range.last + 1
                                val clause = unhandled.substring(0, clauseMatch.range.first + 1).trim()
                                if (clause.isNotEmpty()) {
                                    app.ttsEngine.speakFast(clause, flushQueue = true, languageTag = resolveReplyLanguage())
                                    isFirstTtsChunk = false
                                    spokenCharCount += endIdx
                                    spokenText = assistantMsg.text.substring(0, spokenCharCount)
                                }
                            }
                        }
                    }
                    // The answer is final (an action's own reply can arrive before Gemma's hidden second pass
                    // ends): speak the rest now instead of after the stream closes.
                    if (shouldSpeak && !assistantMsg.isStreaming && !assistantMsg.isReasoningPhase && assistantMsg.text.length > spokenCharCount) {
                        val remaining = assistantMsg.text.substring(spokenCharCount).trim()
                        if (remaining.isNotEmpty()) {
                            app.ttsEngine.speakFast(remaining, flushQueue = isFirstTtsChunk, languageTag = resolveReplyLanguage())
                            isFirstTtsChunk = false
                        }
                        spokenCharCount = assistantMsg.text.length
                        spokenText = assistantMsg.text
                    }
                }

                // Speak any trailing sentence/clause that did not end in explicit trailing delimiter
                if (shouldSpeak) {
                    val finalAssistantMsg = _uiState.value.messages.lastOrNull { !it.isUser }?.text.orEmpty()
                    if (spokenText.isNotEmpty() && !finalAssistantMsg.startsWith(spokenText)) {
                        spokenCharCount = finalAssistantMsg.commonPrefixWith(spokenText).length
                    }
                    if (finalAssistantMsg.length > spokenCharCount) {
                        val remaining = finalAssistantMsg.substring(spokenCharCount).trim()
                        if (remaining.isNotEmpty()) {
                            app.ttsEngine.speakFast(remaining, flushQueue = isFirstTtsChunk, languageTag = resolveReplyLanguage())
                        }
                    }
                }

                // Automatically persist session with dynamically generated title from user prompt
                val finalMessages = _uiState.value.messages
                saveCurrentChatSession(_uiState.value.currentChatSessionId, finalMessages)

                val currentState = _uiState.value
                val isInVoice = (currentState.screenMode == AppScreenMode.VOICE_MODE) || isVoiceSession
                if (isInVoice && !currentState.isVoiceMutedByUser && !app.ttsEngine.isSpeaking.value) {
                    _uiState.update {
                        it.copy(
                            liveVoicePartial = ""
                        )
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (t: Throwable) {
                org.fossistant.assistant.util.AppLogger.e("AssistantViewModel", "sendPrompt failed", t)
                _uiState.update { it.copy(errorMessage = "Generation error: ${t.message}") }
            } finally {
                // Ensure reasoning and generating flags are ALWAYS cleanly cleared when generation concludes or cancels
                _uiState.update {
                    it.copy(
                        isReasoning = false,
                        isGenerating = false
                    )
                }
            }
        }
    }

    fun resolvePendingToolConfirmation(confirmed: Boolean) {
        viewModelScope.launch {
            val result = app.gemmaEngine.resolvePendingConfirmation(confirmed) ?: return@launch
            val currentMessages = _uiState.value.messages
            val idx = currentMessages.indexOfLast { msg ->
                !msg.isUser && msg.toolExecutions.any { it.awaitingConfirmation }
            }
            if (idx >= 0) {
                val updated = currentMessages.toMutableList()
                val old = updated[idx]
                val newTools = old.toolExecutions.map { tool ->
                    if (tool.awaitingConfirmation) result else tool
                }
                val note = result.summary.takeIf { it.isNotBlank() }
                    ?: if (confirmed) "Done." else "Action cancelled."
                val newText = if (old.text.isBlank()) note else "${old.text.trimEnd()}\n\n$note"
                updated[idx] = old.copy(text = newText, toolExecutions = newTools)
                _uiState.update { it.copy(messages = updated) }
                saveCurrentChatSession(_uiState.value.currentChatSessionId, updated)
            }
        }
    }

    /** The Undo button on a chip: takes the event out of the calendar, or puts the list or reminder back. */
    fun undoTool(tool: org.fossistant.assistant.model.ToolExecutionResult) {
        val event = tool.undo
        val saved = tool.undoSaved
        if (event == null && saved == null) return
        viewModelScope.launch {
            val problem = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                if (event != null) org.fossistant.assistant.tools.CalendarEvents.undo(app, event) else app.features.undoSaved(saved!!)
            }
            if (problem != null) {
                _uiState.update { it.copy(errorMessage = problem) }
                return@launch
            }
            val summary = if (event != null) "The user took this back: \"${event.title}\" is no longer in the calendar."
            else "The user took this back: \"${saved!!.label}\" is as it was before."
            fun isThis(other: org.fossistant.assistant.model.ToolExecutionResult) = other.undo == event && other.undoSaved == saved
            _uiState.update { state ->
                state.copy(messages = state.messages.map { msg ->
                    if (msg.toolExecutions.none(::isThis)) msg
                    else msg.copy(toolExecutions = msg.toolExecutions.map { other ->
                        if (isThis(other)) other.copy(undo = null, undoSaved = null, undone = true, needsUser = false, summary = summary) else other
                    })
                })
            }
            app.gemmaEngine.recordExternalTurn(if (event != null) "Undo adding \"${event.title}\" to the calendar" else "Undo the change to \"${saved!!.label}\"", summary)
            saveCurrentChatSession(_uiState.value.currentChatSessionId, _uiState.value.messages)
        }
    }

    fun regenerateLastResponse(forceReasoning: Boolean? = null) {
        val current = _uiState.value.messages
        val lastUserIdx = current.indexOfLast { it.isUser }
        if (lastUserIdx < 0) return
        val userMsg = current[lastUserIdx]
        val prior = current.take(lastUserIdx)
        activeGenerationJob?.cancel()
        app.imageGenEngine.cancelGeneration()
        app.gemmaEngine.cancelCurrentGeneration()
        app.ttsEngine.stop()
        app.gemmaEngine.loadConversation(prior)
        _uiState.update { state ->
            state.copy(
                messages = prior,
                pendingAttachments = userMsg.attachments,
                isReasoningToggleEnabled = forceReasoning ?: state.isReasoningToggleEnabled,
                isReasoning = false,
                isGenerating = false
            )
        }
        val promptToSend = if (userMsg.text == "(Voice message)" || userMsg.text.startsWith("[Attached ")) "" else userMsg.text
        sendPrompt(promptToSend)
    }

    fun editAndResendUserMessage(messageId: String, newText: String) {
        val trimmed = newText.trim()
        val current = _uiState.value.messages
        val idx = current.indexOfFirst { it.id == messageId && it.isUser }
        if (idx < 0) return
        val oldMsg = current[idx]
        if (trimmed.isEmpty() && oldMsg.attachments.isEmpty()) return
        val prior = current.take(idx)
        activeGenerationJob?.cancel()
        app.imageGenEngine.cancelGeneration()
        app.gemmaEngine.cancelCurrentGeneration()
        app.ttsEngine.stop()
        app.gemmaEngine.loadConversation(prior)
        _uiState.update { state ->
            state.copy(
                messages = prior,
                pendingAttachments = oldMsg.attachments,
                isReasoning = false,
                isGenerating = false
            )
        }
        sendPrompt(trimmed)
    }

    fun toggleVoiceProfiles(enabled: Boolean) {
        FossistantApp.voiceProfilesEnabled = enabled
        FossistantApp.savePreferences(getApplication())
        _uiState.update { it.copy(voiceProfilesEnabled = enabled) }
        if (!enabled) {
            app.ttsEngine.stop()
        }
    }

    fun toggleMemorySmartEviction(enabled: Boolean) {
        FossistantApp.memorySmartEvictionEnabled = enabled
        FossistantApp.savePreferences(getApplication())
        _uiState.update { it.copy(memorySmartEvictionEnabled = enabled) }
        if (enabled) {
            releaseGemmaFromRamNow()
        }
    }

    /** Experimental: voice prompts go to Gemma as recordings, and Whisper is unloaded. */
    fun setGemmaVoiceInput(enabled: Boolean) {
        FossistantApp.gemmaVoiceInput = enabled
        FossistantApp.savePreferences(getApplication())
        app.gemmaEngine.nativeVoiceInput = enabled
        sttEngine.audioToGemma = FossistantApp.voiceGoesToModel
        if (FossistantApp.voiceGoesToModel) viewModelScope.launch { sttEngine.releaseWhisper() }
        _uiState.update { it.copy(gemmaVoiceInput = enabled) }
        org.fossistant.assistant.util.AppLogger.i("AssistantViewModel", "Gemma voice input switched ${if (enabled) "on" else "off"} by the user")
    }

    fun setStrictToolCalls(enabled: Boolean) {
        FossistantApp.strictToolCalls = enabled
        FossistantApp.savePreferences(getApplication())
        app.gemmaEngine.strictToolCalls = enabled
        _uiState.update { it.copy(strictToolCalls = enabled) }
        org.fossistant.assistant.util.AppLogger.i("AssistantViewModel", "Strict tool calls switched ${if (enabled) "on" else "off"} by the user")
    }

    fun setMtpEnabled(enabled: Boolean) {
        FossistantApp.useMtp = enabled
        FossistantApp.savePreferences(getApplication())
        app.gemmaEngine.allowSpeculativeDecoding = enabled
        _uiState.update { it.copy(mtpEnabled = enabled) }
        org.fossistant.assistant.util.AppLogger.i("AssistantViewModel", "MTP speculative decoding switched ${if (enabled) "on" else "off"} by the user")
    }

    fun setLimitCompute(enabled: Boolean) {
        FossistantApp.limitCompute = enabled
        FossistantApp.savePreferences(getApplication())
        app.gemmaEngine.limitCompute = enabled
        _uiState.update { it.copy(limitCompute = enabled) }
        org.fossistant.assistant.util.AppLogger.i("AssistantViewModel", "Compute cap: $enabled")
    }

    fun setGenerationTemperature(temp: Float) {
        val clamped = temp.coerceIn(0.1f, 1.4f)
        FossistantApp.generationTemperature = clamped
        FossistantApp.savePreferences(getApplication())
        app.gemmaEngine.generationTemperature = clamped
        _uiState.update { it.copy(generationTemperature = clamped) }
    }

    fun setMaxContextTokensCap(cap: Int) {
        FossistantApp.maxContextTokensCap = cap
        FossistantApp.savePreferences(getApplication())
        app.gemmaEngine.maxContextTokensCap = cap
        _uiState.update { it.copy(maxContextTokensCap = cap) }
    }

    fun setAutoUnloadDelaySec(seconds: Int) {
        val clamped = seconds.coerceIn(0, 600)
        FossistantApp.autoUnloadDelaySec = clamped
        FossistantApp.savePreferences(getApplication())
        _uiState.update { it.copy(autoUnloadDelaySec = clamped) }
    }

    fun compressChatContext() {
        viewModelScope.launch {
            app.gemmaEngine.compressConversationContext()
        }
    }

    fun toggleVoiceDuplexMode(enabled: Boolean) {
        FossistantApp.isVoiceDuplexMode = enabled
        FossistantApp.savePreferences(getApplication())
        _uiState.update { it.copy(isVoiceDuplexMode = enabled) }
        org.fossistant.assistant.util.AppLogger.i("AssistantViewModel", "Voice delivery mode switched: Duplex=$enabled (Turn-by-turn=${!enabled})")
    }

    /**
     * Tapping the Cosmic AI Blob:
     * If the assistant is talking or generating (especially in Turn-by-Turn mode),
     * it immediately interrupts speech/generation and enables the microphone!
     */
    fun onBlobTapped(onStartVoiceListening: () -> Unit) {
        val state = _uiState.value
        org.fossistant.assistant.util.AppLogger.i("AssistantViewModel", "onBlobTapped: isTtsSpeaking=${state.isTtsSpeaking}, isGenerating=${state.isGenerating}, isReasoning=${state.isReasoning}, isListeningVoice=${state.isListeningVoice}, isDuplex=${state.isVoiceDuplexMode}")

        if (state.isTtsSpeaking || state.isGenerating || state.isReasoning) {
            // Interrupt talking/generating immediately and open the mic!
            stopVoiceAndTts()
            _uiState.update {
                it.copy(
                    isListeningVoice = true,
                    isVoiceMutedByUser = false,
                    liveVoicePartial = "Listening with Whisper..."
                )
            }
            onStartVoiceListening()
        } else if (state.isListeningVoice) {
            stopVoiceCapture()
        } else {
            _uiState.update {
                it.copy(
                    isListeningVoice = true,
                    isVoiceMutedByUser = false,
                    liveVoicePartial = "Listening with Whisper..."
                )
            }
            onStartVoiceListening()
        }
    }

    fun toggleSoundNotifications(enabled: Boolean) {
        FossistantApp.soundNotificationsEnabled = enabled
        FossistantApp.savePreferences(getApplication())
        _uiState.update { it.copy(soundNotificationsEnabled = enabled) }
        if (!enabled) {
            app.ttsEngine.stop()
        }
    }

    /** Pre-loads Gemma's vision encoder in the background when the user opens a visual flow. */
    fun prewarmVisionEngine() {
        app.gemmaEngine.prewarmVisionAsync()
    }

    fun toggleLiveCamera(active: Boolean? = null) {
        var becameActive = false
        _uiState.update { state ->
            val next = active ?: !state.isLiveCameraActive
            becameActive = next && !state.isLiveCameraActive
            val updatedAttachments = if (!next) {
                state.pendingAttachments.filterNot { it.id == LIVE_CAMERA_ATTACHMENT_ID }
            } else {
                state.pendingAttachments
            }
            state.copy(
                isLiveCameraActive = next,
                pendingAttachments = updatedAttachments
            )
        }
        if (becameActive) {
            prewarmVisionEngine()
        }
    }

    /**
     * Saves the latest JPEG frame captured from [org.fossistant.assistant.ui.components.CameraLiveViewfinder]
     * and attaches it to [AssistantUiState.pendingAttachments] so Gemma 4 E2B Vision receives the
     * real-time camera image whenever the user speaks or sends a prompt.
     */
    private fun snapshotLiveFrame(attachment: MediaAttachment): MediaAttachment {
        val ctx = getApplication<Application>()
        return runCatching {
            val dir = File(ctx.cacheDir, "live_frames").apply { mkdirs() }
            val copy = File(dir, "frame_${System.currentTimeMillis()}.jpg")
            File(Uri.parse(attachment.uriString).path ?: return attachment).copyTo(copy, overwrite = true)
            dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(MAX_SAVED_FRAMES)?.forEach { it.delete() }
            attachment.copy(id = "live_frame_${copy.name}", uriString = copy.absolutePath, fileName = "Camera")
        }.getOrDefault(attachment)
    }

    private val liveCameraFrameMutex = kotlinx.coroutines.sync.Mutex()

    fun updateLiveCameraFrameJpeg(jpegBytes: ByteArray) {
        if (jpegBytes.isEmpty()) return
        val ctx = getApplication<Application>()
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            liveCameraFrameMutex.lock()
            try {
                runCatching {
                    val frameFile = File(ctx.cacheDir, "live_camera_frame.jpg")
                    val tempFile = File(ctx.cacheDir, "live_camera_frame.jpg.tmp")
                    tempFile.writeBytes(jpegBytes)
                    if (!tempFile.renameTo(frameFile)) {
                        tempFile.copyTo(frameFile, overwrite = true)
                        tempFile.delete()
                    }
                    val liveAttachment = MediaAttachment(
                        id = LIVE_CAMERA_ATTACHMENT_ID,
                        uriString = Uri.fromFile(frameFile).toString(),
                        fileName = "Live_Camera_Stream.jpg",
                        modality = MediaModality.IMAGE,
                        mimeType = "image/jpeg",
                        sizeBytes = jpegBytes.size.toLong()
                    )
                    _uiState.update { state ->
                        val withoutOld = state.pendingAttachments.filterNot { it.id == LIVE_CAMERA_ATTACHMENT_ID }
                        state.copy(pendingAttachments = withoutOld + liveAttachment)
                    }
                }
            } finally {
                liveCameraFrameMutex.unlock()
            }
        }
    }

    fun addPendingAttachments(items: List<MediaAttachment>) {
        if (items.isEmpty()) return
        _uiState.update { it.copy(pendingAttachments = it.pendingAttachments + items) }
        if (items.any { it.modality == MediaModality.IMAGE || it.modality == MediaModality.VIDEO }) {
            prewarmVisionEngine()
        }
    }

    fun attachMediaUri(uri: Uri, explicitModality: MediaModality? = null) {
        val ctx = getApplication<Application>()
        val cr = ctx.contentResolver
        val mime = cr.getType(uri) ?: "application/octet-stream"
        var fileName = uri.lastPathSegment ?: "attachment"
        var sizeBytes = 0L

        cr.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx >= 0) fileName = cursor.getString(nameIdx) ?: fileName
                if (sizeIdx >= 0) sizeBytes = cursor.getLong(sizeIdx)
            }
        }

        val modality = explicitModality ?: when {
            mime.startsWith("image/") -> MediaModality.IMAGE
            mime.startsWith("video/") -> MediaModality.VIDEO
            mime.startsWith("audio/") -> MediaModality.AUDIO
            else -> MediaModality.LARGE_TEXT
        }

        val attachment = MediaAttachment(
            id = UUID.randomUUID().toString(),
            uriString = uri.toString(),
            fileName = fileName,
            modality = modality,
            mimeType = mime,
            sizeBytes = sizeBytes
        )
        val lower = fileName.lowercase()
        val isPdf = mime == "application/pdf" || lower.endsWith(".pdf")
        val needsExtraction = modality == MediaModality.LARGE_TEXT &&
            (isPdf || lower.endsWith(".docx") || mime.contains("wordprocessingml"))
        if (modality == MediaModality.IMAGE && uri.scheme == "content") {
            prewarmVisionEngine()
            viewModelScope.launch {
                val persisted = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val safeName = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_").takeLast(60).ifEmpty { "image.jpg" }
                    val dir = File(ctx.filesDir, "attachments").apply { mkdirs() }
                    val dest = File(dir, "${System.currentTimeMillis()}_$safeName")
                    runCatching {
                        cr.openInputStream(uri)?.use { input ->
                            dest.outputStream().use { out -> input.copyTo(out) }
                        }
                        if (dest.exists() && dest.length() > 0L) dest else null
                    }.getOrNull()
                }
                val finalAttachment = if (persisted != null) {
                    attachment.copy(uriString = Uri.fromFile(persisted).toString(), sizeBytes = persisted.length())
                } else {
                    attachment
                }
                _uiState.update { it.copy(pendingAttachments = it.pendingAttachments + finalAttachment) }
            }
            return
        }
        if (modality == MediaModality.AUDIO && !FossistantApp.voiceGoesToModel) {
            viewModelScope.launch {
                val transcript = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val pcm = org.fossistant.assistant.engine.MultimodalChunkProcessor(ctx).decodeAudioUriTo16kMonoPcm(uri)
                        ?: return@withContext null
                    app.sttEngine.transcribePcm16(pcm, pcm.size, _uiState.value.selectedLanguage)
                }?.trim()
                val enriched = if (!transcript.isNullOrBlank()) {
                    attachment.copy(extractedTextPreview = transcript)
                } else {
                    attachment
                }
                _uiState.update { it.copy(pendingAttachments = it.pendingAttachments + enriched) }
            }
            return
        }
        if (!needsExtraction) {
            _uiState.update { it.copy(pendingAttachments = it.pendingAttachments + attachment) }
            if (modality == MediaModality.IMAGE || modality == MediaModality.VIDEO) {
                prewarmVisionEngine()
            }
            return
        }
        // PDFs and Word files are binary: read their text once (same reader as project files).
        // For scanned/API<35 PDFs with blank extracted text, render first pages to JPEG for vision.
        viewModelScope.launch {
            val imported = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                org.fossistant.assistant.features.ProjectFiles.import(ctx, uri)
            }
            val extracted = imported.getOrNull()?.chunks?.joinToString("\n\n")?.take(MAX_DOCUMENT_CHARS).orEmpty()
            if (extracted.isNotBlank()) {
                _uiState.update {
                    it.copy(pendingAttachments = it.pendingAttachments + attachment.copy(extractedTextPreview = extracted))
                }
                return@launch
            }
            if (isPdf) {
                val pageFiles = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    org.fossistant.assistant.features.ProjectFiles.renderPdfPagesToJpegFiles(ctx, uri)
                }
                if (pageFiles.isNotEmpty()) {
                    val pageAttachments = pageFiles.mapIndexed { idx, file ->
                        MediaAttachment(
                            id = UUID.randomUUID().toString(),
                            uriString = android.net.Uri.fromFile(file).toString(),
                            fileName = "$fileName (p.${idx + 1})",
                            modality = MediaModality.IMAGE,
                            mimeType = "image/jpeg",
                            sizeBytes = file.length()
                        )
                    }
                    addPendingAttachments(pageAttachments)
                    return@launch
                }
            }
            val failure = imported.exceptionOrNull()
            if (failure != null) {
                reportError("Couldn't read $fileName: ${failure.message}")
            } else {
                _uiState.update { it.copy(pendingAttachments = it.pendingAttachments + attachment) }
            }
        }
    }

    /**
     * Captures live screen hierarchy or screenshot context from [FossistantApp.lastCapturedScreenContext]
     * or [org.fossistant.assistant.service.FossistantAgentAccessibilityService].
     * Returns true if real screen context was captured, or false if Accessibility / Assist context is not yet enabled.
     */
    fun attachScreenContextIfAvailable(): Boolean {
        val accessibilityDump = org.fossistant.assistant.service.FossistantAgentAccessibilityService.activeInstance?.dumpCurrentScreenSummary()
        val assistDump = FossistantApp.lastCapturedScreenContext
        val screenDump = accessibilityDump ?: assistDump

        if (screenDump.isNullOrBlank()) {
            _uiState.update {
                it.copy(
                    errorMessage = "Screen Agent requires either the Fossistant Accessibility Service to be enabled or invoking Fossistant via the Android Assistant gesture."
                )
            }
            return false
        }

        val attachment = MediaAttachment(
            id = "screen_context_live",
            uriString = "screen://current",
            fileName = "Active_Screen_Context.txt",
            modality = MediaModality.LARGE_TEXT,
            mimeType = "text/plain",
            sizeBytes = screenDump.length.toLong(),
            extractedTextPreview = screenDump
        )
        _uiState.update { state ->
            val withoutOld = state.pendingAttachments.filterNot { it.id == "screen_context_live" }
            state.copy(
                pendingAttachments = withoutOld + attachment,
                errorMessage = null
            )
        }
        return true
    }

    fun removeAttachment(id: String) {
        _uiState.update { state ->
            state.copy(pendingAttachments = state.pendingAttachments.filterNot { it.id == id })
        }
    }

    fun setVoiceListeningState(listening: Boolean, partialText: String = "", enterVoiceScreenMode: Boolean = true) {
        _uiState.update {
            it.copy(
                isListeningVoice = listening,
                isVoiceMutedByUser = if (listening) false else it.isVoiceMutedByUser,
                voiceRmsDb = if (listening) it.voiceRmsDb else 0f,
                liveVoicePartial = partialText,
                screenMode = if (listening && enterVoiceScreenMode) AppScreenMode.VOICE_MODE else it.screenMode
            )
        }
    }

    /**
     * Unified voice dictation & hands-free turn-taking starter used by MainActivity,
     * AssistOverlayActivity, and FossistantVoiceInteractionSession.
     */
    fun startVoiceCapture(
        scope: kotlinx.coroutines.CoroutineScope = viewModelScope,
        language: SupportedLanguage = _uiState.value.selectedLanguage,
        continuous: Boolean = FossistantApp.isVoiceDuplexMode,
        enterVoiceScreenMode: Boolean = true,
        initialPromptLabel: String = if (enterVoiceScreenMode) {
            "Listening with Whisper (${language.displayName})..."
        } else {
            "Listening with Whisper..."
        }
    ) {
        setVoiceListeningState(
            listening = true,
            partialText = initialPromptLabel,
            enterVoiceScreenMode = enterVoiceScreenMode
        )
        sttEngine.startListening(
            scope = scope,
            language = language,
            continuous = continuous,
            onPartial = { partial ->
                setVoiceListeningState(
                    listening = true,
                    partialText = partial,
                    enterVoiceScreenMode = enterVoiceScreenMode
                )
            },
            onError = { error ->
                org.fossistant.assistant.util.AppLogger.w("AssistantViewModel", "Listening stopped: $error")
                setVoiceListeningState(false, enterVoiceScreenMode = enterVoiceScreenMode)
            },
            onFinalResult = { transcript ->
                if (transcript.isNotBlank()) {
                    if (!continuous) {
                        sttEngine.stopListening()
                    }
                    sendPrompt(
                        rawPrompt = transcript,
                        stayInVoiceMode = true,
                        forceSpeakResponse = true
                    )
                } else if (!continuous) {
                    setVoiceListeningState(false, enterVoiceScreenMode = enterVoiceScreenMode)
                }
            }
        )
    }

    /**
     * Hold-to-talk dictation into the chat box (the voice button is being held): records until
     * [finishHoldDictation], then puts the words in [AssistantUiState.dictatedText]. Never sends them.
     */
    fun startHoldDictation() {
        if (_uiState.value.dictationPhase != null) return
        app.ttsEngine.stop()
        _uiState.update { it.copy(dictationPhase = DictationPhase.LISTENING, dictatedText = null) }
        sttEngine.startHoldToTalk(viewModelScope, _uiState.value.selectedLanguage) { words ->
            _uiState.update { it.copy(dictationPhase = null, dictatedText = words.takeIf { w -> w.isNotBlank() }) }
        }
    }

    /** The voice button was let go: transcribe what was said. */
    fun finishHoldDictation() {
        if (_uiState.value.dictationPhase != DictationPhase.LISTENING) return
        _uiState.update { it.copy(dictationPhase = DictationPhase.TRANSCRIBING) }
        sttEngine.finishHoldToTalk()
    }

    /** The chat box took the dictated words. */
    fun consumeDictatedText() {
        _uiState.update { it.copy(dictatedText = null) }
    }

    fun updateVoiceRms(rmsDb: Float) {
        _uiState.update { it.copy(voiceRmsDb = rmsDb.coerceAtLeast(0f)) }
    }

    fun releaseGemmaFromRamNow() {
        viewModelScope.launch {
            app.gemmaEngine.releaseMemory()
            _uiState.update { it.copy(isGemmaLoadedInRam = false) }
        }
    }

    fun dismissModelImport() {
        _uiState.update { it.copy(modelImportRequest = null) }
    }

    /** Copies the picked file for [model] into the app, then loads it. */
    fun importModel(model: PrimaryLlmModel, uri: Uri) {
        _uiState.update { it.copy(modelImportRequest = null, modelImportProgress = 0f) }
        viewModelScope.launch {
            val error = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                app.gemmaEngine.importModelFile(model, uri) { progress ->
                    _uiState.update { it.copy(modelImportProgress = progress) }
                }
            }
            _uiState.update { it.copy(modelImportProgress = null) }
            if (error != null) {
                reportError(error)
            } else {
                switchPrimaryModel(model)
            }
        }
    }

    fun setPrimaryHardwareBackend(backend: HardwareInferenceBackend) {
        FossistantApp.primaryHardwareBackend = backend
        FossistantApp.savePreferences(getApplication())
        app.gemmaEngine.hardwareBackend = backend
        if (backend != HardwareInferenceBackend.CPU) app.imageGenEngine.retryGpu()
        _uiState.update { it.copy(primaryHardwareBackend = backend) }
        viewModelScope.launch {
            app.gemmaEngine.releaseMemory()
            app.gemmaEngine.ensureInitialized()
        }
    }

    fun setWhisperHardwareBackend(backend: HardwareInferenceBackend) {
        FossistantApp.whisperHardwareBackend = backend
        FossistantApp.savePreferences(getApplication())
        app.sttEngine.setHardwareBackend(backend)
        _uiState.update { it.copy(whisperHardwareBackend = backend) }
    }

    // ---- First-launch setup & model download ----

    /** The chosen language model and Whisper model are both in private storage. */
    fun areModelsReady(model: PrimaryLlmModel = FossistantApp.primaryModelChoice): Boolean =
        app.gemmaEngine.isModelAvailable(model) &&
            (app.modelDownloads.isWhisperReady(FossistantApp.whisperModelChoice) ||
                org.fossistant.assistant.util.BundledModels.contains(getApplication(), FossistantApp.whisperModelChoice.filename))

    fun modelBytesToDownload(model: PrimaryLlmModel = FossistantApp.primaryModelChoice): Long =
        app.modelDownloads.missingBytes(model, FossistantApp.whisperModelChoice)

    fun freeStorageBytes(): Long = app.modelDownloads.freeBytes()

    fun setDownloadOverWifiOnly(enabled: Boolean) {
        FossistantApp.downloadOverWifiOnly = enabled
        FossistantApp.savePreferences(getApplication())
        app.modelDownloads.setWifiOnly(enabled)
        _uiState.update { it.copy(downloadOverWifiOnly = enabled) }
    }

    /**
     * Downloads [model] and Whisper if they're missing, then loads them, so LiteRT builds this phone's GPU programs now and not on the first question.
     */
    fun startModelDownload(model: PrimaryLlmModel = FossistantApp.primaryModelChoice) {
        app.modelDownloads.start(
            model = model,
            whisper = FossistantApp.whisperModelChoice,
            wifiOnly = FossistantApp.downloadOverWifiOnly
        ) {
            // The app loads it, not this screen, so it also happens when the download ends in the background.
            if (!app.switchPrimaryModel(model)) {
                throw IllegalStateException("${model.displayName} couldn't start: ${app.gemmaEngine.lastEngineError}")
            }
        }
    }

    fun cancelModelDownload() = app.modelDownloads.cancel()

    // ---- The language model (Settings > AI Model) ----

    /** [model] can be used right away: on the phone, or inside this APK. */
    fun isModelOnPhone(model: PrimaryLlmModel): Boolean = app.gemmaEngine.isModelAvailable(model)

    /** A half-finished download can be thrown away; the finished model is needed to answer at all. */
    fun canDeleteModel(model: PrimaryLlmModel): Boolean =
        modelBytesOnPhone(model) > 0L && !app.modelDownloads.isPrimaryReady(model) &&
            !org.fossistant.assistant.util.BundledModels.contains(getApplication(), model.filename)

    fun modelBytesOnPhone(model: PrimaryLlmModel): Long = app.modelDownloads.bytesOnPhone(model)

    fun modelBytesMissing(model: PrimaryLlmModel): Long = app.modelDownloads.primaryMissingBytes(model)

    fun deleteModel(model: PrimaryLlmModel) {
        if (canDeleteModel(model)) app.modelDownloads.delete(model)
    }

    fun requestModelImport(model: PrimaryLlmModel) = _uiState.update { it.copy(modelImportRequest = model) }

    fun setAiName(name: String) = updateAiIdentityAndPersonality(aiName = name)

    fun openOnboarding() = _uiState.update { it.copy(showOnboarding = true) }

    fun finishOnboarding() {
        FossistantApp.completeOnboarding(getApplication())
        _uiState.update { it.copy(showOnboarding = false, screenMode = AppScreenMode.OPEN_HOME) }
    }

    fun switchPrimaryModel(model: PrimaryLlmModel) {
        if (_uiState.value.primaryModelChoice == model && _uiState.value.isGemmaLoadedInRam) {
            return
        }
        activeGenerationJob?.cancel()
        app.gemmaEngine.cancelCurrentGeneration()
        _uiState.update {
            it.copy(
                primaryModelChoice = model,
                primaryModelDisplayName = model.displayName,
                isGemmaLoadingMemory = true,
                isGenerating = false,
                isReasoning = false,
                gemmaMemoryStatus = "Loading ${model.displayName}..."
            )
        }
        viewModelScope.launch {
            var err: String? = null
            try {
                val success = app.switchPrimaryModel(model)
                if (!success) {
                    err = app.gemmaEngine.lastEngineError
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (t: Throwable) {
                org.fossistant.assistant.util.AppLogger.e("AssistantViewModel", "Loading failed for ${model.displayName}", t)
                err = "Couldn't load ${model.displayName}: ${t.message}"
            } finally {
                val isLoaded = app.gemmaEngine.isNativeModelLoaded
                val memStatus = app.gemmaEngine.memoryStatus.value
                _uiState.update {
                    it.copy(
                        primaryModelChoice = FossistantApp.primaryModelChoice,
                        primaryModelDisplayName = FossistantApp.primaryModelChoice.displayName,
                        isGemmaLoadingMemory = false,
                        gemmaMemoryStatus = memStatus,
                        isGemmaLoadedInRam = isLoaded,
                        errorMessage = err ?: it.errorMessage
                    )
                }
            }
        }
    }

    fun switchWhisperModel(model: WhisperModelChoice) {
        if (_uiState.value.whisperModelChoice == model) return
        FossistantApp.whisperModelChoice = model
        FossistantApp.savePreferences(getApplication())
        _uiState.update { it.copy(whisperModelChoice = model) }
        viewModelScope.launch {
            app.sttEngine.switchModel(model)
        }
    }

    companion object {
        const val LIVE_CAMERA_ATTACHMENT_ID = "live_camera_frame"
        /** Coming back within this time keeps the chat; later (or a fresh launch) starts a new one. */
        const val RESUME_CHAT_WINDOW_MS = 10 * 60 * 1000L
        /** Text kept from an attached PDF / Word file (~3K tokens). */
        private const val MAX_DOCUMENT_CHARS = 12_000
        private const val MAX_SAVED_FRAMES = 40
        private const val SCREENSHOT_MAX_AGE_MS = 10 * 60 * 1000L
        /** "deep research: …" or "research: …" starts Deep Research instead of a normal answer. */
        val DEEP_RESEARCH_PREFIX = Regex("^(?i)(deep research|research)\\s*[:\\-]\\s*")
        private val SENTENCE_SPLIT_REGEX = Regex("(?<=[.!?\\n])\\s+")
        private val FIRST_CLAUSE_SPLIT_REGEX = Regex("(?<=[,;:—–])\\s+")
        private const val FIRST_CLAUSE_MIN_CHARS = 36
        private const val FIRST_CLAUSE_MIN_BREAK_INDEX = 12
    }
}
