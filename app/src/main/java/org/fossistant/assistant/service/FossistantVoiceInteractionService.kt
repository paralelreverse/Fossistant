package org.fossistant.assistant.service

import android.Manifest
import android.app.Application
import android.app.DirectAction
import android.app.assist.AssistContent
import android.app.assist.AssistStructure
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.provider.Settings
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import android.speech.RecognitionService
import android.view.View
import android.view.WindowManager
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.fossistant.assistant.FossistantApp
import org.fossistant.assistant.features.LiveScreenShareService
import org.fossistant.assistant.ui.AssistantViewModel
import org.fossistant.assistant.ui.overlay.AssistOverlayActivity
import org.fossistant.assistant.ui.overlay.AssistOverlayScreen
import org.fossistant.assistant.ui.overlay.ScreenSearchAndCircleHost
import java.io.ByteArrayOutputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/**
 * Registers Fossistant as a system-wide Android Digital Assistant (`android.app.role.ASSISTANT`),
 * providing 1:1 compatibility with all system Assistant hooks:
 * - `onHandleAssist`: Extracts `AssistStructure` view tree & `AssistContent` web URI / JSON-LD.
 * - `onHandleScreenshot`: Receives the foreground screen `Bitmap` directly from WindowManager.
 * - `requestDirectActions` & `performDirectAction`: Queries and executes in-app `DirectAction`
 *   tasks exposed by the foreground `Activity.onGetDirectActions`.
 */
class FossistantVoiceInteractionService : VoiceInteractionService() {
    /**
     * The system binds the default assistant's service at boot. Starting the wake word's microphone
     * foreground service from here is allowed; from Application.onCreate in the background it is not.
     */
    override fun onReady() {
        super.onReady()
        activeService = this
        FossistantApp.instance?.requestWarmUp()
        VoiceWakeWordService.startIfEnabled(this)
    }

    override fun onShutdown() {
        if (activeService === this) activeService = null
        super.onShutdown()
    }

    override fun onDestroy() {
        if (activeService === this) activeService = null
        super.onDestroy()
    }

    fun triggerAssistSession(): Boolean = runCatching {
        showSession(
            Bundle().apply { putBoolean("voice_trigger", true) },
            VoiceInteractionSession.SHOW_WITH_ASSIST or VoiceInteractionSession.SHOW_WITH_SCREENSHOT
        )
        true
    }.getOrDefault(false)

    override fun onLaunchVoiceAssistFromKeyguard() {
        super.onLaunchVoiceAssistFromKeyguard()
        runCatching {
            showSession(
                Bundle(),
                VoiceInteractionSession.SHOW_WITH_ASSIST or VoiceInteractionSession.SHOW_WITH_SCREENSHOT
            )
        }
    }

    companion object {
        @Volatile
        var activeService: FossistantVoiceInteractionService? = null
            private set
    }
}

class FossistantVoiceInteractionSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession {
        return FossistantVoiceInteractionSession(this)
    }
}

class FossistantVoiceInteractionSession(context: Context) :
    VoiceInteractionSession(context),
    LifecycleOwner,
    ViewModelStoreOwner,
    SavedStateRegistryOwner {

    private val directActionExecutor = Executors.newSingleThreadExecutor()

    private val lifecycleRegistry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle
        get() = lifecycleRegistry

    private val store = ViewModelStore()
    override val viewModelStore: ViewModelStore
        get() = store

    private val savedStateRegistryController = SavedStateRegistryController.create(this)
    override val savedStateRegistry: SavedStateRegistry
        get() = savedStateRegistryController.savedStateRegistry

    private val viewModel: AssistantViewModel by lazy {
        AssistantViewModel(context.applicationContext as Application)
    }

    private var isSessionShown by mutableStateOf(false)

    init {
        setTheme(org.fossistant.assistant.R.style.Theme_Fossistant_Overlay)
    }

    override fun onCreate() {
        super.onCreate()
        activeSession = this
        savedStateRegistryController.performAttach()
        savedStateRegistryController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
    }

    override fun onPrepareShow(args: Bundle?, showFlags: Int) {
        super.onPrepareShow(args, showFlags)
        // No Activity opens here, so nothing else would reload a model that was unloaded in the meantime.
        FossistantApp.instance?.prepareForUse()
        // Render our Compose overlay directly in VoiceInteractionSession's privileged TYPE_VOICE_INTERACTION window.
        setUiEnabled(true)
    }

    private fun configureSessionWindow() {
        window?.window?.let { win ->
            win.setFormat(android.graphics.PixelFormat.TRANSLUCENT)
            win.setLayout(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT
            )
            win.setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
            win.clearFlags(
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM or
                    WindowManager.LayoutParams.FLAG_DIM_BEHIND or
                    WindowManager.LayoutParams.FLAG_BLUR_BEHIND
            )
            win.addFlags(
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS or
                    WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
            )
            @Suppress("DEPRECATION")
            win.statusBarColor = android.graphics.Color.TRANSPARENT
            @Suppress("DEPRECATION")
            win.navigationBarColor = android.graphics.Color.TRANSPARENT
            win.setSoftInputMode(
                WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN or
                    WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
            )
            win.decorView.let { decor ->
                decor.setViewTreeLifecycleOwner(this)
                decor.setViewTreeViewModelStoreOwner(this)
                decor.setViewTreeSavedStateRegistryOwner(this)
                decor.findViewById<View>(android.R.id.content)?.let { content ->
                    content.setViewTreeLifecycleOwner(this)
                    content.setViewTreeViewModelStoreOwner(this)
                    content.setViewTreeSavedStateRegistryOwner(this)
                }
            }
        }
    }

    override fun onCreateContentView(): View {
        configureSessionWindow()
        return ComposeView(context).apply {
            setViewTreeLifecycleOwner(this@FossistantVoiceInteractionSession)
            setViewTreeViewModelStoreOwner(this@FossistantVoiceInteractionSession)
            setViewTreeSavedStateRegistryOwner(this@FossistantVoiceInteractionSession)
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)

            setContent {
                val uiState by viewModel.uiState.collectAsState()

                var isCircleOverlayActive by androidx.compose.runtime.remember { mutableStateOf(false) }

                org.fossistant.assistant.ui.components.VoiceTurnTakingEffects(
                    context = context,
                    viewModel = viewModel,
                    uiState = uiState,
                    isActiveSurface = isSessionShown && !isCircleOverlayActive,
                    watchdogIntervalMs = 1200L,
                    logTag = "VoiceInteraction",
                    onStartListening = { startVoiceCapture() }
                )

                ScreenSearchAndCircleHost(
                    viewModel = viewModel,
                    uiState = uiState,
                    onShareLive = { startLiveScreenShareFromSession() },
                    onCircleOverlayActiveChange = { active ->
                        isCircleOverlayActive = active
                        setImeInputMode(enableResize = active, showKeyboardImmediately = false)
                    }
                ) { openScreenTools ->
                    AssistOverlayScreen(
                        uiState = uiState,
                        onScreenShareAction = openScreenTools,
                        latestAssistantMessage = uiState.messages.lastOrNull { !it.isUser && it.id != "welcome" },
                    onMicMuteToggle = {
                        if (uiState.isListeningVoice) {
                            viewModel.stopVoiceCapture()
                            viewModel.setVoiceMutedByUser(true)
                        } else {
                            viewModel.stopVoiceAndTts()
                            viewModel.setVoiceMutedByUser(false)
                            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                                PackageManager.PERMISSION_GRANTED
                            ) {
                                startVoiceCapture()
                            } else {
                                launchOverlayActivityForPermission()
                            }
                        }
                    },
                    onSendPrompt = { promptText ->
                        viewModel.sendPrompt(
                            rawPrompt = promptText,
                            stayInVoiceMode = true,
                            forceSpeakResponse = true
                        )
                    },
                    onEndCallAction = {
                        viewModel.stopVoiceAndTts()
                        hide()
                    },
                    onOpenAccessibilitySettings = {
                        runCatching {
                            context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            })
                            hide()
                        }
                    },
                    onCameraAction = {
                        if (uiState.isLiveCameraActive) {
                            viewModel.toggleLiveCamera(false)
                        } else {
                            if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                                PackageManager.PERMISSION_GRANTED
                            ) {
                                viewModel.toggleLiveCamera(true)
                            } else {
                                launchOverlayActivityForPermission()
                            }
                        }
                    },
                    onLiveCameraFrameCaptured = { jpegBytes ->
                        viewModel.updateLiveCameraFrameJpeg(jpegBytes)
                    },
                    onCloseLiveCamera = {
                        viewModel.toggleLiveCamera(false)
                    },
                    onSpeakMessage = { text -> viewModel.speakMessage(text) },
                    onDismissError = { viewModel.dismissError() },
                    onBlobClick = {
                        viewModel.onBlobTapped {
                            if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                                PackageManager.PERMISSION_GRANTED
                            ) {
                                startVoiceCapture()
                            } else {
                                launchOverlayActivityForPermission()
                            }
                        }
                    },
                    onKeyboardToggle = { open ->
                        setImeInputMode(enableResize = open, showKeyboardImmediately = open)
                    },
                    onDismiss = {
                        viewModel.stopVoiceAndTts()
                        hide()
                    }
                )
                }
            }
        }
    }

    private fun setImeInputMode(enableResize: Boolean, showKeyboardImmediately: Boolean) {
        window?.window?.let { win ->
            win.clearFlags(
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM
            )
            win.setSoftInputMode(
                if (enableResize) {
                    (if (showKeyboardImmediately) WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
                    else WindowManager.LayoutParams.SOFT_INPUT_STATE_UNCHANGED) or
                        WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                } else {
                    WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN or
                        WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
                }
            )
        }
    }

    private fun startVoiceCapture() {
        viewModel.startVoiceCapture(
            scope = lifecycleScope,
            language = viewModel.uiState.value.selectedLanguage,
            continuous = FossistantApp.isVoiceDuplexMode,
            enterVoiceScreenMode = false
        )
    }

    private fun startLiveScreenShareFromSession() {
        when {
            FossistantAgentAccessibilityService.activeInstance == null -> viewModel.reportError(
                "Screen sharing needs the Fossistant accessibility service. Enable it in Android Settings > Accessibility."
            )
            !FossistantApp.primaryModelChoice.supportsVision -> viewModel.reportError(
                "${FossistantApp.primaryModelChoice.displayName} can't see images, so it can't look at your screen."
            )
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED ->
                launchOverlayActivityForPermission()
            else -> {
                viewModel.stopVoiceAndTts()
                FossistantApp.screenShareLanguage = viewModel.uiState.value.selectedLanguage
                LiveScreenShareService.start(context)
                hide()
            }
        }
    }

    /**
     * Used only when runtime permissions (RECORD_AUDIO / CAMERA) have not yet been granted,
     * since only an Activity can host the Android permission grant dialog.
     */
    private fun launchOverlayActivityForPermission() {
        val assistIntent = Intent(context, AssistOverlayActivity::class.java).apply {
            action = Intent.ACTION_ASSIST
            setPackage(context.packageName)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        }
        val started = runCatching {
            startAssistantActivity(assistIntent)
            true
        }.getOrElse {
            runCatching {
                context.startActivity(assistIntent)
                true
            }.getOrDefault(false)
        }
        if (started) {
            hide()
        } else {
            viewModel.reportError("Please open Fossistant and grant microphone permission.")
        }
    }

    override fun onDestroy() {
        isSessionShown = false
        viewModel.stopVoiceAndTts()
        viewModel.resetLiveCameraSession()
        if (lifecycleRegistry.currentState != Lifecycle.State.DESTROYED) {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        }
        store.clear()
        directActionExecutor.shutdownNow()
        activeDirectActions.clear()
        if (activeSession === this) {
            activeSession = null
        }
        super.onDestroy()
    }

    override fun onHandleAssist(state: AssistState) {
        super.onHandleAssist(state)
        // 1. Extract on-screen text hierarchy & structured web URI from the foreground app
        val structure: AssistStructure? = state.assistStructure
        val content: AssistContent? = state.assistContent
        val sb = StringBuilder()

        content?.webUri?.let { uri ->
            sb.appendLine("Active Web URL: $uri")
        }
        content?.structuredData?.let { jsonLd ->
            sb.appendLine("Structured Data: ${jsonLd.take(500)}")
        }
        if (structure != null) {
            val windowCount = structure.windowNodeCount
            for (i in 0 until windowCount) {
                val windowNode = structure.getWindowNodeAt(i)
                sb.appendLine("Window: ${windowNode.title}")
                traverseViewNode(windowNode.rootViewNode, sb, maxChars = 2500)
            }
        }
        if (sb.isNotEmpty()) {
            FossistantApp.lastCapturedScreenContext = sb.toString().trim()
        }

        // 2. Discover in-app DirectActions exposed by the foreground Activity (API 29+)
        val activityId = state.activityId
        if (activityId != null) {
            requestDirectActions(
                activityId,
                CancellationSignal(),
                directActionExecutor
            ) { actions ->
                activeDirectActions.clear()
                activeDirectActions.addAll(actions)
            }
        }
    }

    override fun onHandleScreenshot(screenshot: Bitmap?) {
        super.onHandleScreenshot(screenshot)
        if (screenshot != null) {
            // Copy & cap on caller thread while the framework Bitmap is valid, then JPEG-compress on IO.
            val maxDim = 1280
            val copy = runCatching {
                val scale = minOf(1f, maxDim.toFloat() / maxOf(screenshot.width, screenshot.height).coerceAtLeast(1))
                if (scale < 1f) {
                    Bitmap.createScaledBitmap(
                        screenshot,
                        (screenshot.width * scale).toInt().coerceAtLeast(1),
                        (screenshot.height * scale).toInt().coerceAtLeast(1),
                        true
                    )
                } else {
                    screenshot.copy(Bitmap.Config.ARGB_8888, false)
                }
            }.getOrNull() ?: return
            lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                try {
                    val bos = ByteArrayOutputStream(32_768)
                    copy.compress(Bitmap.CompressFormat.JPEG, 82, bos)
                    FossistantApp.lastCapturedScreenshotJpeg = bos.toByteArray()
                    FossistantApp.lastCapturedScreenshotAtMs = System.currentTimeMillis()
                } finally {
                    copy.recycle()
                }
            }
        }
    }

    /**
     * Executes a discovered foreground app `DirectAction` by ID (e.g., "play_media", "add_to_cart").
     */
    fun triggerForegroundDirectAction(
        actionId: String,
        argumentsBundle: Bundle = Bundle.EMPTY,
        onResult: (Bundle?) -> Unit = {}
    ): Boolean {
        val target = activeDirectActions.firstOrNull { it.id.equals(actionId, ignoreCase = true) }
            ?: return false
        performDirectAction(
            target,
            argumentsBundle,
            CancellationSignal(),
            directActionExecutor
        ) { resultBundle ->
            onResult(resultBundle)
        }
        return true
    }

    private fun traverseViewNode(
        node: AssistStructure.ViewNode?,
        out: StringBuilder,
        maxChars: Int
    ) {
        if (node == null || out.length >= maxChars) return
        val text = node.text?.toString()?.trim()
        val desc = node.contentDescription?.toString()?.trim()
        if (!text.isNullOrEmpty()) {
            out.append(text).append(' ')
        } else if (!desc.isNullOrEmpty()) {
            out.append('[').append(desc).append("] ")
        }
        for (i in 0 until node.childCount) {
            if (out.length >= maxChars) break
            traverseViewNode(node.getChildAt(i), out, maxChars)
        }
    }

    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        // If triggered via voice wake word and the user turned off Voice Trigger in Settings, ignore it
        val isVoiceWake = (args?.getBoolean("voice_trigger", false) == true)
        if (isVoiceWake && !FossistantApp.isVoiceTriggerEnabled) {
            hide()
            return
        }
        org.fossistant.assistant.util.AppLogger.i("VoiceInteraction", "onShow invoked (showFlags=$showFlags, isVoiceWake=$isVoiceWake)")

        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        viewModel.resetLiveCameraSession()
        viewModel.setVoiceMutedByUser(false)
        isSessionShown = true

        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            launchOverlayActivityForPermission()
        }
    }

    override fun onHide() {
        isSessionShown = false
        activeDirectActions.clear()
        viewModel.stopVoiceAndTts()
        viewModel.resetLiveCameraSession()
        if (lifecycleRegistry.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        }
        super.onHide()
    }

    override fun onBackPressed() {
        viewModel.stopVoiceAndTts()
        hide()
    }

    companion object {
        @Volatile
        var activeSession: FossistantVoiceInteractionSession? = null
            private set

        val activeDirectActions = CopyOnWriteArrayList<DirectAction>()

        fun activeDirectActionNames(): List<String> = activeDirectActions.map { it.id }

        fun dismissActiveSession() {
            runCatching { activeSession?.hide() }
        }
    }
}

/**
 * System RecognitionService implementation required by Android's VoiceInteractionService contract.
 * Powered by WhisperMultilingualSttEngine to deliver speech recognition to any requesting app or system hook.
 */
class FossistantRecognitionService : RecognitionService() {
    private val serviceScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main + kotlinx.coroutines.SupervisorJob())
    private var sttEngine: org.fossistant.assistant.engine.WhisperMultilingualSttEngine? = null
    private var ownsSttEngine: Boolean = false

    override fun onCreate() {
        super.onCreate()
        val shared = (application as? FossistantApp)?.sttEngine
        if (shared != null) {
            sttEngine = shared
            ownsSttEngine = false
        } else {
            sttEngine = org.fossistant.assistant.engine.WhisperMultilingualSttEngine(this)
            ownsSttEngine = true
        }
    }

    override fun onStartListening(intent: Intent?, listener: Callback?) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            runCatching { listener?.error(android.speech.SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) }
            return
        }
        listener?.readyForSpeech(Bundle.EMPTY)
        listener?.beginningOfSpeech()
        val langCode = intent?.getStringExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE) ?: "en"
        val supportedLang = org.fossistant.assistant.model.SupportedLanguage.fromCode(langCode)

        sttEngine?.startListening(
            scope = serviceScope,
            language = supportedLang,
            continuous = false,
            onError = {
                runCatching { listener?.error(android.speech.SpeechRecognizer.ERROR_AUDIO) }
            },
            onPartial = { partial ->
                val bundle = Bundle().apply {
                    putStringArrayList(
                        android.speech.SpeechRecognizer.RESULTS_RECOGNITION,
                        arrayListOf(partial)
                    )
                }
                try {
                    listener?.partialResults(bundle)
                } catch (_: Throwable) {}
            },
            onFinalResult = { finalTranscript ->
                val bundle = Bundle().apply {
                    putStringArrayList(
                        android.speech.SpeechRecognizer.RESULTS_RECOGNITION,
                        arrayListOf(finalTranscript)
                    )
                }
                try {
                    listener?.endOfSpeech()
                    listener?.results(bundle)
                } catch (_: Throwable) {}
            }
        )
    }

    override fun onCancel(listener: Callback?) {
        sttEngine?.stopListening()
    }

    override fun onStopListening(listener: Callback?) {
        sttEngine?.stopListening()
    }

    override fun onDestroy() {
        val engine = sttEngine
        engine?.stopListening()
        if (ownsSttEngine && engine != null) {
            FossistantApp.instance?.appScope?.launch(kotlinx.coroutines.Dispatchers.IO) {
                engine.releaseWhisper()
            }
        }
        sttEngine = null
        serviceScope.cancel()
        super.onDestroy()
    }
}
