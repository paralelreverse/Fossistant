package org.fossistant.assistant.ui

import android.Manifest
import android.app.role.RoleManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.ComponentActivity
import org.fossistant.assistant.FossistantApp
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SmartDisplay
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import org.fossistant.assistant.engine.FastMultilingualTtsEngine
import org.fossistant.assistant.model.AiCharacterPersona
import org.fossistant.assistant.model.BlobMoodTheme
import org.fossistant.assistant.model.ChatMessage
import org.fossistant.assistant.model.FastTtsVoiceProfile
import org.fossistant.assistant.model.HardwareInferenceBackend
import org.fossistant.assistant.model.MediaAttachment
import org.fossistant.assistant.model.MediaModality
import org.fossistant.assistant.model.MemoryFact
import org.fossistant.assistant.model.ModelTier
import org.fossistant.assistant.model.PrimaryLlmModel
import org.fossistant.assistant.model.ResponseLengthPreference
import org.fossistant.assistant.model.SupportedLanguage
import org.fossistant.assistant.model.WhisperModelChoice
import org.fossistant.assistant.ui.components.BlobActivityState
import org.fossistant.assistant.ui.components.CameraLiveViewfinder
import org.fossistant.assistant.ui.components.CosmicAiBlob
import org.fossistant.assistant.ui.overlay.AssistOverlayActivity

class MainActivity : ComponentActivity() {

    private val viewModel: AssistantViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Never run prompts taken from launch intents: the launcher entry is exported, so any installed app
        // could otherwise make the assistant place calls or send messages. Opening a saved chat is harmless.
        handleOpenChatIntent(intent)
        // A fresh launch starts on the start page. Only when Android recreated the screen after reclaiming the app in
        // the background (savedInstanceState is set) does the chat come back, and only if it was used recently.
        if (savedInstanceState != null) viewModel.restoreLastChat()

        setContent {
            val uiState by viewModel.uiState.collectAsState()
            // The overlay popup has its own ViewModel but shares the single microphone engine; only the
            // foreground (resumed) screen may auto-start listening, otherwise the two keep stealing the mic.
            val lifecycleState by lifecycle.currentStateFlow.collectAsState()
            val isScreenResumed = lifecycleState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
            val moodTheme = uiState.moodTheme
            // The setup is always dark.
            val hasLightBackground = uiState.colorMode == org.fossistant.assistant.model.AppColorMode.LIGHT && !uiState.showOnboarding
            androidx.compose.runtime.SideEffect { matchSystemBars(hasLightBackground, Color(0xFFF3F6FB)) }

            // Dynamically update Activity Title, Recent Tasks label/icon, and Launcher <activity-alias> icon
            LaunchedEffect(uiState.aiName, uiState.moodTheme) {
                AppIconSwitcher.applyDynamicAppNameAndTaskDescription(
                    activity = this@MainActivity,
                    aiName = uiState.aiName,
                    theme = uiState.moodTheme
                )
            }

            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = moodTheme.primaryAccent,
                    secondary = moodTheme.secondaryAccent,
                    tertiary = moodTheme.tertiaryAccent,
                    background = Color.Black,
                    surface = moodTheme.coreNebulaColor
                )
            ) {
                // First launch (or reopened from Settings): the setup replaces the whole screen until it's finished.
                if (uiState.showOnboarding) {
                    org.fossistant.assistant.ui.onboarding.OnboardingScreen(uiState = uiState, viewModel = viewModel)
                    return@MaterialTheme
                }
                var showCustomizationDialog by remember { mutableStateOf(false) }
                var showPersonalityDialog by remember { mutableStateOf(false) }
                var showWakeWordDialog by remember { mutableStateOf(false) }
                var showVoiceProfilesDialog by remember { mutableStateOf(false) }
                var showMemoryDialog by remember { mutableStateOf(false) }
                var showIntegrationsDialog by remember { mutableStateOf(false) }
                var showHomeAssistantDialog by remember { mutableStateOf(false) }
                var pendingImportModel by remember { mutableStateOf<PrimaryLlmModel?>(null) }
                var showHardwareAccelerationDialog by remember { mutableStateOf(false) }
                var showLogsDialog by remember { mutableStateOf(false) }
                var showAiModelDialog by remember { mutableStateOf(false) }
                var showStorageDialog by remember { mutableStateOf(false) }
                var showInspectorDialog by remember { mutableStateOf(false) }

                val documentLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.GetContent()
                ) { uri -> uri?.let { viewModel.attachMediaUri(it, MediaModality.LARGE_TEXT) } }

                val videoLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.GetContent()
                ) { uri -> uri?.let { viewModel.attachMediaUri(it, MediaModality.VIDEO) } }

                val audioLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.GetContent()
                ) { uri -> uri?.let { viewModel.attachMediaUri(it, MediaModality.AUDIO) } }

                val imageLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.GetContent()
                ) { uri -> uri?.let { viewModel.attachMediaUri(it, MediaModality.IMAGE) } }

                // Plus menu: a photo taken with the camera app, and any document (text, PDF, Word)
                var pendingPhotoUriString by rememberSaveable { mutableStateOf<String?>(null) }
                val takePhotoLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.TakePicture()
                ) { saved ->
                    val uri = pendingPhotoUriString?.let { android.net.Uri.parse(it) }
                    pendingPhotoUriString = null
                    if (saved && uri != null) viewModel.attachMediaUri(uri, MediaModality.IMAGE)
                }
                fun launchCamera() {
                    val dir = java.io.File(cacheDir, "camera").apply { mkdirs() }
                    dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(20)?.forEach { it.delete() }
                    val file = java.io.File(dir, "photo_${System.currentTimeMillis()}.jpg")
                    val uri = androidx.core.content.FileProvider.getUriForFile(this@MainActivity, "$packageName.files", file)
                    pendingPhotoUriString = uri.toString()
                    takePhotoLauncher.launch(uri)
                }
                val photoPermissionLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission()
                ) { granted ->
                    if (granted) launchCamera() else viewModel.reportError("Camera permission is needed to take a photo.")
                }
                val filesLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.OpenDocument()
                ) { uri -> uri?.let { viewModel.attachMediaUri(it, MediaModality.LARGE_TEXT) } }

                // Settings > Export / Import data (optional passphrase encryption)
                var showExportPasswordDialog by remember { mutableStateOf(false) }
                var exportPasswordInput by remember { mutableStateOf("") }
                var pendingExportPassword by remember { mutableStateOf("") }
                val exportLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.CreateDocument("application/zip")
                ) { uri ->
                    val pwd = pendingExportPassword
                    pendingExportPassword = ""
                    uri?.let { viewModel.exportData(it, pwd) }
                }
                if (showExportPasswordDialog) {
                    AlertDialog(
                        onDismissRequest = { showExportPasswordDialog = false; exportPasswordInput = "" },
                        containerColor = Color(0xFF101420),
                        title = { Text("Export backup", color = Color.White, fontWeight = FontWeight.Bold) },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    "Optional password to encrypt the backup with AES-256. Leave blank for a standard .zip.",
                                    color = Color(0xFFCBD5E1),
                                    fontSize = 13.sp
                                )
                                OutlinedTextField(
                                    value = exportPasswordInput,
                                    onValueChange = { exportPasswordInput = it },
                                    label = { Text("Backup password (optional)") },
                                    singleLine = true,
                                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                pendingExportPassword = exportPasswordInput
                                exportPasswordInput = ""
                                showExportPasswordDialog = false
                                val ext = if (pendingExportPassword.isNotBlank()) "fossbak" else "zip"
                                val date = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
                                exportLauncher.launch("fossistant-backup-$date.$ext")
                            }) { Text("Choose location", color = Color(0xFFA78BFA)) }
                        },
                        dismissButton = {
                            TextButton(onClick = { showExportPasswordDialog = false; exportPasswordInput = "" }) {
                                Text("Cancel", color = Color(0xFF94A3B8))
                            }
                        }
                    )
                }
                var pendingImportUri by remember { mutableStateOf<android.net.Uri?>(null) }
                var importPasswordInput by remember { mutableStateOf("") }
                val importLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.OpenDocument()
                ) { uri ->
                    importPasswordInput = ""
                    pendingImportUri = uri
                }
                pendingImportUri?.let { uri ->
                    AlertDialog(
                        onDismissRequest = { pendingImportUri = null; importPasswordInput = "" },
                        containerColor = Color(0xFF101420),
                        title = { Text("Import data?", color = Color.White, fontWeight = FontWeight.Bold) },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(
                                    "Chats, memories, skills, projects, recordings and settings from the backup replace the ones " +
                                        "on this phone. Models aren't touched. Fossistant restarts afterwards.",
                                    color = Color(0xFFE2E8F0)
                                )
                                OutlinedTextField(
                                    value = importPasswordInput,
                                    onValueChange = { importPasswordInput = it },
                                    label = { Text("Password (if encrypted)") },
                                    singleLine = true,
                                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                val pwd = importPasswordInput
                                importPasswordInput = ""
                                pendingImportUri = null
                                viewModel.importData(uri, pwd)
                            }) { Text("Import", color = Color(0xFFA78BFA)) }
                        },
                        dismissButton = {
                            TextButton(onClick = { pendingImportUri = null; importPasswordInput = "" }) {
                                Text("Cancel", color = Color(0xFF94A3B8))
                            }
                        }
                    )
                }
                // A crash since the last launch: ask once whether to send the report (opens the email app).
                val crashContext = androidx.compose.ui.platform.LocalContext.current
                var crashReport by remember { mutableStateOf<String?>(null) }
                LaunchedEffect(Unit) {
                    crashReport = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        org.fossistant.assistant.util.CrashReporter.pendingReport(crashContext)
                    }
                }
                crashReport?.let { report ->
                    AlertDialog(
                        onDismissRequest = {},
                        containerColor = Color(0xFF101420),
                        title = { Text("Fossistant crashed last time", color = Color.White, fontWeight = FontWeight.Bold) },
                        text = {
                            Text(
                                "Send a crash report to help fix it? Your email app opens with the report (device model, " +
                                    "Android version, the error and the last app log lines) so you can read or edit it first. " +
                                    "Nothing is sent unless you send that email.",
                                color = Color(0xFFE2E8F0)
                            )
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                org.fossistant.assistant.util.CrashReporter.send(crashContext, report)
                                org.fossistant.assistant.util.CrashReporter.clear(crashContext)
                                crashReport = null
                            }) { Text("Send report", color = Color(0xFFA78BFA)) }
                        },
                        dismissButton = {
                            TextButton(onClick = {
                                org.fossistant.assistant.util.CrashReporter.clear(crashContext)
                                crashReport = null
                            }) { Text("Don't send", color = Color(0xFF94A3B8)) }
                        }
                    )
                }
                uiState.backupStatus?.let { status ->
                    AlertDialog(
                        onDismissRequest = { if (!uiState.isBackupRunning) viewModel.dismissBackupStatus() },
                        containerColor = Color(0xFF101420),
                        title = { Text(if (uiState.isBackupRunning) "Working..." else "Your data", color = Color.White, fontWeight = FontWeight.Bold) },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                if (uiState.isBackupRunning) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                Text(status, color = Color(0xFFE2E8F0))
                            }
                        },
                        confirmButton = {
                            if (!uiState.isBackupRunning) {
                                TextButton(onClick = { viewModel.dismissBackupStatus() }) {
                                    Text(if (uiState.backupNeedsRestart) "Restart" else "OK", color = Color(0xFFA78BFA))
                                }
                            }
                        }
                    )
                }

                val micPermissionLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission()
                ) { granted ->
                    if (granted) {
                        viewModel.setScreenMode(AppScreenMode.VOICE_MODE)
                        startDictation(uiState.selectedLanguage)
                    } else {
                        viewModel.reportError("Microphone permission is required for Whisper voice mode.")
                    }
                }

                // Dictation starts on the next hold once the microphone is allowed.
                val dictationPermissionLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission()
                ) { granted ->
                    if (!granted) viewModel.reportError("Microphone permission is needed for dictation.")
                }

                val cameraPermissionLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission()
                ) { granted ->
                    if (granted) {
                        viewModel.toggleLiveCamera(true)
                    } else {
                        viewModel.reportError("Camera permission is required for Live Camera Vision streaming.")
                    }
                }

                // Tool permissions (calls, SMS, contacts, calendar, location, notifications) are asked for in the setup,
                // each with its purpose, instead of all at once on every launch. Settings > Setup & guide asks again.
                @Suppress("UNUSED_VARIABLE")
                val directActionPermissionsLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestMultiplePermissions()
                ) { /* Permissions evaluated dynamically by DeviceAndWebToolExecutor */ }

                org.fossistant.assistant.ui.components.VoiceTurnTakingEffects(
                    context = this@MainActivity,
                    viewModel = viewModel,
                    uiState = uiState,
                    isActiveSurface = isScreenResumed && uiState.screenMode == AppScreenMode.VOICE_MODE,
                    watchdogIntervalMs = VOICE_MIC_CHECK_MS,
                    logTag = "MainActivity",
                    onStartListening = {
                        startDictation(
                            language = viewModel.uiState.value.selectedLanguage,
                            continuous = FossistantApp.isVoiceDuplexMode
                        )
                    }
                )

                BiomorphicFossistantApp(
                    uiState = uiState,
                    onSendPrompt = { viewModel.sendPrompt(it) },
                    onToggleReasoning = { viewModel.toggleReasoningMode() },
                    onMicButtonClick = {
                        if (uiState.isListeningVoice) {
                            // Tapping Mic while listening mutes the mic, NEVER ends the call
                            viewModel.stopVoiceCapture()
                        } else {
                            viewModel.stopVoiceAndTts()
                            viewModel.setVoiceMutedByUser(false)
                            if (uiState.screenMode != AppScreenMode.VOICE_MODE) {
                                viewModel.setScreenMode(AppScreenMode.VOICE_MODE)
                            }
                            if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.RECORD_AUDIO) ==
                                PackageManager.PERMISSION_GRANTED
                            ) {
                                startDictation(uiState.selectedLanguage)
                            } else {
                                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        }
                    },
                    onHangUp = {
                        // Classic red Nokia button ends the voice call session
                        viewModel.stopVoiceAndTts()
                        viewModel.setScreenMode(
                            if (uiState.messages.isEmpty()) AppScreenMode.OPEN_HOME else AppScreenMode.TEXT_CHAT
                        )
                    },
                    onToggleSideMenu = { viewModel.toggleSideMenu(it) },
                    onSelectPreviousChat = { viewModel.openPreviousChat(it) },
                    onDeleteChat = { viewModel.deleteChatSession(it) },
                    onClearAllChats = { viewModel.clearAllChatSessions() },
                    onSpeakMessage = { viewModel.speakMessage(it) },
                    onNewChat = { viewModel.startNewConversation() },
                    onNavigateSettings = { viewModel.setScreenMode(AppScreenMode.SETTINGS) },
                    featureActions = FeatureUiActions(
                        onOpenSetup = { viewModel.openOnboarding() },
                        onOpenTools = {
                            viewModel.toggleSideMenu(false)
                            org.fossistant.assistant.ui.features.FeaturesActivity.open(this@MainActivity)
                        },
                        onToggleTemporaryChat = { viewModel.setTemporaryChat(it) },
                        onShowLockedChats = { authenticateForLockedChats { viewModel.setLockedChatsUnlocked(true) } },
                        onToggleChatLock = { id, locked ->
                            if (locked) {
                                viewModel.setChatLocked(id, true)
                            } else {
                                authenticateForLockedChats { viewModel.setChatLocked(id, false) }
                            }
                        },
                        onRenameChat = { id, title -> viewModel.renameChatSession(id, title) },
                        onToggleChatPin = { id -> viewModel.toggleChatPinned(id) },
                        onLeaveProject = { viewModel.leaveProject() },
                        onTakePhoto = {
                            // The app declares CAMERA, so Android requires it before handing off to the camera app.
                            if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                                launchCamera()
                            } else {
                                photoPermissionLauncher.launch(Manifest.permission.CAMERA)
                            }
                        },
                        onPickFiles = {
                            filesLauncher.launch(
                                arrayOf(
                                    "text/*", "application/pdf", "application/json",
                                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
                                )
                            )
                        },
                        onSetResearchArmed = { viewModel.setResearchArmed(it) },
                        onPickImageModel = { viewModel.pickImageModel(it) },
                        onCancelImageDownload = { viewModel.cancelImageModelDownload(it) },
                        onDisarmImageGen = { viewModel.disarmImageGen() },
                        onPickProject = { viewModel.setChatProject(it) },
                        onOpenToolsAt = { screen ->
                            org.fossistant.assistant.ui.features.FeaturesActivity.open(this@MainActivity, screen)
                        },
                        onExportData = { showExportPasswordDialog = true },
                        onImportData = { importLauncher.launch(arrayOf("application/zip", "application/octet-stream")) },
                        onClearAllChats = { viewModel.clearAllChatSessions() },
                        onStartProjectChat = { viewModel.startProjectChat(it) },
                        onToggleMtp = { viewModel.setMtpEnabled(it) },
                        onToggleStrictToolCalls = { viewModel.setStrictToolCalls(it) },
                        onToggleGemmaVoice = { viewModel.setGemmaVoiceInput(it) },
                        onStopGeneration = { viewModel.stopGeneration() },
                        onRegenerateLast = { viewModel.regenerateLastResponse() },
                        onEditUserMessage = { id, newText -> viewModel.editAndResendUserMessage(id, newText) },
                        onConfirmTool = { viewModel.resolvePendingToolConfirmation(true) },
                        onCancelTool = { viewModel.resolvePendingToolConfirmation(false) },
                        onUndoTool = { viewModel.undoTool(it) },
                        onSelectColorMode = { viewModel.setColorMode(it) },
                        onToggleSyncLauncherIcon = { viewModel.toggleSyncLauncherIcon(it) },
                        onStartModelDownload = { viewModel.startModelDownload() },
                        onCancelModelDownload = { viewModel.cancelModelDownload() },
                        onOpenAiModel = { showAiModelDialog = true },
                        onOpenStorageManager = { showStorageDialog = true },
                        onOpenModelInspector = { showInspectorDialog = true },
                        onUnloadModel = { viewModel.releaseGemmaFromRamNow() },
                        onCompressContext = { viewModel.compressChatContext() },
                        onExportChatPdf = { session ->
                            lifecycleScope.launch {
                                org.fossistant.assistant.features.ChatExporter.exportPdf(this@MainActivity, session, uiState.aiName)
                            }
                        },
                        onExportChatMarkdown = { session ->
                            lifecycleScope.launch {
                                org.fossistant.assistant.features.ChatExporter.shareMarkdown(this@MainActivity, session, uiState.aiName)
                            }
                        },
                        onDictateStart = {
                            if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.RECORD_AUDIO) ==
                                PackageManager.PERMISSION_GRANTED
                            ) {
                                viewModel.startHoldDictation()
                            } else {
                                dictationPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        },
                        onDictateEnd = { viewModel.finishHoldDictation() },
                        onDictationConsumed = { viewModel.consumeDictatedText() },
                        voiceRmsProvider = viewModel.voiceRmsProvider,
                        ttsLevelProvider = viewModel.ttsLevelProvider
                    ),
                    onBackFromSettings = {
                        viewModel.setScreenMode(
                            if (uiState.messages.isEmpty()) AppScreenMode.OPEN_HOME else AppScreenMode.TEXT_CHAT
                        )
                    },
                    onAttachLargeText = { documentLauncher.launch("text/*") },
                    onAttachVideo = { videoLauncher.launch("video/*") },
                    onAttachAudio = { audioLauncher.launch("audio/*") },
                    onAttachImage = { imageLauncher.launch("image/*") },
                    onToggleLiveCamera = {
                        if (uiState.isLiveCameraActive) {
                            viewModel.toggleLiveCamera(false)
                        } else {
                            if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
                                PackageManager.PERMISSION_GRANTED
                            ) {
                                viewModel.toggleLiveCamera(true)
                            } else {
                                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                            }
                        }
                    },
                    onLiveCameraFrameCaptured = { viewModel.updateLiveCameraFrameJpeg(it) },
                    onRemoveAttachment = { viewModel.removeAttachment(it) },
                    onDismissError = { viewModel.dismissError() },
                    onToggleVoiceProfiles = { viewModel.toggleVoiceProfiles(it) },
                    onOpenVoiceProfiles = { showVoiceProfilesDialog = true },
                    onToggleVoiceTrigger = { viewModel.toggleVoiceTrigger(it) },
                    onOpenWakeWordSettings = { showWakeWordDialog = true },
                    onOpenPersonalitySettings = { showPersonalityDialog = true },
                    onToggleAiMemory = { viewModel.toggleAiMemory(it) },
                    onOpenMemoryManager = { showMemoryDialog = true },
                    onToggleSoundNotifications = { viewModel.toggleSoundNotifications(it) },
                    onOpenCustomization = { showCustomizationDialog = true },
                    onOpenIntegrations = { showIntegrationsDialog = true },
                    onOpenHardwareAcceleration = { showHardwareAccelerationDialog = true },
                    onToggleVoiceDuplexMode = { viewModel.toggleVoiceDuplexMode(it) },
                    onToggleLimitCompute = { viewModel.setLimitCompute(it) },
                    onBlobClick = {
                        viewModel.onBlobTapped {
                            startDictation(uiState.selectedLanguage, continuous = FossistantApp.isVoiceDuplexMode)
                        }
                    },
                    onOpenLogs = { showLogsDialog = true }
                )

                if (showVoiceProfilesDialog) {
                    VoiceProfilesDialog(
                        selectedLanguage = uiState.selectedLanguage,
                        selectedProfile = uiState.selectedVoiceProfile,
                        onSelectLanguage = { viewModel.selectLanguage(it) },
                        onSelectProfile = { viewModel.selectVoiceProfile(it) },
                        onPreviewVoice = { viewModel.previewSelectedVoice() },
                        onDismiss = { showVoiceProfilesDialog = false }
                    )
                }

                if (showWakeWordDialog) {
                    WakeWordSettingsDialog(
                        voiceTriggerEnabled = uiState.voiceTriggerEnabled,
                        wakeWordPhrase = uiState.wakeWordPhrase,
                        wakeWordSensitivity = uiState.wakeWordSensitivity,
                        wakeWordScreenOnOnly = uiState.wakeWordScreenOnOnly,
                        liveMicRmsDb = uiState.backgroundMicRmsDb,
                        isListeningTest = uiState.isListeningVoice,
                        moodTheme = uiState.moodTheme,
                        onToggleEnabled = { viewModel.toggleVoiceTrigger(it) },
                        onToggleScreenOnOnly = { viewModel.toggleWakeWordScreenOnOnly(it) },
                        onUpdateConfig = { phrase, sens ->
                            viewModel.updateWakeWordConfig(phrase, sens)
                        },
                        onTestMic = {
                            if (uiState.isListeningVoice) {
                                viewModel.stopVoiceCapture()
                            } else if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
                                PackageManager.PERMISSION_GRANTED
                            ) {
                                viewModel.sttEngine.startListening(
                                    scope = lifecycleScope,
                                    language = uiState.selectedLanguage,
                                    onPartial = { partial ->
                                        viewModel.setVoiceListeningState(true, partial, enterVoiceScreenMode = false)
                                    },
                                    onFinalResult = {
                                        viewModel.setVoiceListeningState(false, "", enterVoiceScreenMode = false)
                                    }
                                )
                            } else {
                                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        },
                        onDismiss = {
                            if (uiState.isListeningVoice) viewModel.stopVoiceCapture()
                            showWakeWordDialog = false
                        }
                    )
                }

                if (showPersonalityDialog) {
                    PersonalityAndIdentityDialog(
                        aiName = uiState.aiName,
                        characterPersona = uiState.characterPersona,
                        customInstructions = uiState.customPersonalityInstructions,
                        responseLength = uiState.responseLength,
                        moodTheme = uiState.moodTheme,
                        onSave = { newName, newPersona, newCustom, newLength ->
                            viewModel.updateAiIdentityAndPersonality(
                                aiName = newName,
                                persona = newPersona,
                                customInstructions = newCustom,
                                lengthPref = newLength
                            )
                        },
                        onDismiss = { showPersonalityDialog = false }
                    )
                }

                if (showCustomizationDialog) {
                    CustomizationDialog(
                        moodTheme = uiState.moodTheme,
                        colorMode = uiState.colorMode,
                        syncLauncherIcon = uiState.syncLauncherIconWithTheme,
                        characterPersona = uiState.characterPersona,
                        responseLength = uiState.responseLength,
                        onSelectMoodTheme = { viewModel.updateBlobMoodTheme(it) },
                        onSelectColorMode = { viewModel.setColorMode(it) },
                        onToggleSyncLauncherIcon = { viewModel.toggleSyncLauncherIcon(it) },
                        onSelectPersona = { viewModel.updateCharacterAndLength(persona = it) },
                        onSelectResponseLength = { viewModel.updateCharacterAndLength(lengthPref = it) },
                        onPreviewOverlayShortcut = {
                            startActivity(Intent(this, AssistOverlayActivity::class.java))
                        },
                        onDismiss = { showCustomizationDialog = false }
                    )
                }

                if (showMemoryDialog) {
                    MemoryManagerDialog(
                        aiMemoryEnabled = uiState.aiMemoryEnabled,
                        smartRamEvictionEnabled = uiState.memorySmartEvictionEnabled,
                        facts = uiState.memoryFacts,
                        onToggleAiMemory = { viewModel.toggleAiMemory(it) },
                        onToggleSmartEviction = { viewModel.toggleMemorySmartEviction(it) },
                        onAddFact = { viewModel.addMemoryFact(it) },
                        onRemoveFact = { viewModel.removeMemoryFact(it) },
                        onClearAll = { viewModel.clearAllMemories() },
                        onDismiss = { showMemoryDialog = false }
                    )
                }

                if (showIntegrationsDialog) {
                    IntegrationsDialog(
                        onRequestDefaultAssistantRole = { requestDefaultAssistantSetting() },
                        onOpenAccessibilitySettings = {
                            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                        },
                        onOpenNotificationListenerSettings = {
                            startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))
                        },
                        onRunSampleCapability = { cmd ->
                            showIntegrationsDialog = false
                            viewModel.sendPrompt(cmd)
                        },
                        onOpenHomeAssistant = {
                            showIntegrationsDialog = false
                            showHomeAssistantDialog = true
                        },
                        onDismiss = { showIntegrationsDialog = false }
                    )
                }

                val modelFilePicker = rememberLauncherForActivityResult(
                    ActivityResultContracts.OpenDocument()
                ) { uri ->
                    val model = pendingImportModel
                    pendingImportModel = null
                    if (uri != null && model != null) viewModel.importModel(model, uri)
                }
                uiState.modelImportRequest?.let { model ->
                    ModelImportDialog(
                        model = model,
                        onChooseFile = {
                            pendingImportModel = model
                            viewModel.dismissModelImport()
                            modelFilePicker.launch(arrayOf("*/*"))
                        },
                        onDismiss = { viewModel.dismissModelImport() }
                    )
                }
                uiState.modelImportProgress?.let { progress ->
                    AlertDialog(
                        onDismissRequest = {},
                        containerColor = Color(0xFF101420),
                        title = { Text("Importing model", color = Color.White, fontWeight = FontWeight.Bold) },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                                Text("${(progress * 100).toInt()}%", color = Color(0xFFE2E8F0))
                            }
                        },
                        confirmButton = {}
                    )
                }

                if (showHomeAssistantDialog) {
                    HomeAssistantDialog(
                        initialUrl = FossistantApp.homeAssistantUrl,
                        initialToken = FossistantApp.homeAssistantToken,
                        onTest = { url, token ->
                            val client = org.fossistant.assistant.tools.HomeAssistantClient({ url }, { token })
                            client.testConnection().summary
                        },
                        onSave = { url, token ->
                            FossistantApp.homeAssistantUrl = url.trim()
                            FossistantApp.homeAssistantToken = token.trim()
                            FossistantApp.savePreferences(this@MainActivity)
                            showHomeAssistantDialog = false
                        },
                        onDismiss = { showHomeAssistantDialog = false }
                    )
                }

                if (showHardwareAccelerationDialog) {
                    HardwareAccelerationDialog(
                        currentPrimaryBackend = uiState.primaryHardwareBackend,
                        primaryModelDisplayName = uiState.primaryModelDisplayName,
                        currentWhisperBackend = uiState.whisperHardwareBackend,
                        currentWhisperModel = uiState.whisperModelChoice,
                        whisperLatencyMs = uiState.whisperLastLatencyMs,
                        temperature = uiState.generationTemperature,
                        maxContextTokensCap = uiState.maxContextTokensCap,
                        autoUnloadDelaySec = uiState.autoUnloadDelaySec,
                        moodTheme = moodTheme,
                        onSelectPrimaryBackend = { viewModel.setPrimaryHardwareBackend(it) },
                        onSelectWhisperBackend = { viewModel.setWhisperHardwareBackend(it) },
                        onSelectWhisperModel = { viewModel.switchWhisperModel(it) },
                        onChangeTemperature = { viewModel.setGenerationTemperature(it) },
                        onSelectMaxContextCap = { viewModel.setMaxContextTokensCap(it) },
                        onSelectAutoUnloadDelay = { viewModel.setAutoUnloadDelaySec(it) },
                        onDismiss = { showHardwareAccelerationDialog = false }
                    )
                }

                if (showAiModelDialog) {
                    AiModelDialog(
                        uiState = uiState,
                        isOnPhone = viewModel::isModelOnPhone,
                        canDelete = viewModel::canDeleteModel,
                        missingBytes = viewModel::modelBytesMissing,
                        bytesOnPhone = viewModel::modelBytesOnPhone,
                        freeBytes = viewModel::freeStorageBytes,
                        onDownload = viewModel::startModelDownload,
                        onPause = viewModel::cancelModelDownload,
                        onImport = viewModel::requestModelImport,
                        onDelete = viewModel::deleteModel,
                        onSetWifiOnly = viewModel::setDownloadOverWifiOnly,
                        onDismiss = { showAiModelDialog = false }
                    )
                }

                if (showStorageDialog) {
                    StorageManagerDialog(
                        moodTheme = moodTheme,
                        onDismiss = { showStorageDialog = false }
                    )
                }

                if (showInspectorDialog) {
                    ModelContextInspectorDialog(
                        uiState = uiState,
                        onUnloadModel = { viewModel.releaseGemmaFromRamNow() },
                        onCompressContext = { viewModel.compressChatContext() },
                        onOpenHardwareSettings = { showHardwareAccelerationDialog = true },
                        onDismiss = { showInspectorDialog = false }
                    )
                }

                if (showLogsDialog) {
                    SystemLogsDialog(
                        moodTheme = moodTheme,
                        onDismiss = { showLogsDialog = false }
                    )
                }
            }
        }
    }

    private fun requestDefaultAssistantSetting() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val roleManager = getSystemService(RoleManager::class.java)
                if (roleManager != null && roleManager.isRoleAvailable(RoleManager.ROLE_ASSISTANT) &&
                    !roleManager.isRoleHeld(RoleManager.ROLE_ASSISTANT)
                ) {
                    val roleIntent = roleManager.createRequestRoleIntent(RoleManager.ROLE_ASSISTANT)
                    @Suppress("DEPRECATION")
                    startActivityForResult(roleIntent, 9101)
                    return
                }
            }
            startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS))
        } catch (_: Throwable) {
            runCatching { startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)) }
                .onFailure { startActivity(Intent(Settings.ACTION_SETTINGS)) }
        }
    }

    private fun startDictation(language: SupportedLanguage, continuous: Boolean = FossistantApp.isVoiceDuplexMode) {
        viewModel.startVoiceCapture(
            scope = lifecycleScope,
            language = language,
            continuous = continuous,
            enterVoiceScreenMode = true
        )
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleOpenChatIntent(intent)
    }

    private fun handleOpenChatIntent(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            ACTION_QUICK_VOICE -> {
                intent.action = null
                viewModel.stopVoiceAndTts()
                viewModel.setVoiceMutedByUser(false)
                viewModel.setScreenMode(AppScreenMode.VOICE_MODE)
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                    startDictation(viewModel.uiState.value.selectedLanguage)
                }
                return
            }
            ACTION_TEMP_CHAT -> {
                intent.action = null
                viewModel.startNewConversation()
                viewModel.setTemporaryChat(true)
                return
            }
            ACTION_CAMERA_VISION -> {
                intent.action = null
                viewModel.setScreenMode(AppScreenMode.TEXT_CHAT)
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                    viewModel.toggleLiveCamera(true)
                } else {
                    viewModel.reportError("Camera permission is needed for Live Camera Vision.")
                }
                return
            }
            ACTION_RECORD_MEMO -> {
                intent.action = null
                org.fossistant.assistant.ui.features.FeaturesActivity.open(this, "RECORDER")
                return
            }
            ACTION_INTERPRETER -> {
                intent.action = null
                org.fossistant.assistant.ui.features.FeaturesActivity.open(this, "INTERPRETER")
                return
            }
        }
        val projectId = intent.getStringExtra(EXTRA_OPEN_PROJECT_ID)
        if (!projectId.isNullOrBlank()) {
            intent.removeExtra(EXTRA_OPEN_PROJECT_ID)
            FossistantApp.pendingProjectChatId = projectId
            return
        }
        val chatId = intent.getStringExtra(EXTRA_OPEN_CHAT_ID) ?: return
        intent.removeExtra(EXTRA_OPEN_CHAT_ID)
        viewModel.openChatById(chatId)
    }

    /** Fingerprint, face or screen lock before locked chats are shown (framework API, no library). */
    private fun authenticateForLockedChats(onSuccess: () -> Unit) {
        val builder = android.hardware.biometrics.BiometricPrompt.Builder(this)
            .setTitle("Show locked chats")
            .setSubtitle("Confirm it's you")
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            builder.setAllowedAuthenticators(
                android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_WEAK or
                    android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL
            )
        } else {
            @Suppress("DEPRECATION")
            builder.setDeviceCredentialAllowed(true)
        }
        runCatching {
            builder.build().authenticate(
                android.os.CancellationSignal(),
                mainExecutor,
                object : android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: android.hardware.biometrics.BiometricPrompt.AuthenticationResult?) {
                        onSuccess()
                    }

                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                        if (errorCode != android.hardware.biometrics.BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED &&
                            errorCode != android.hardware.biometrics.BiometricPrompt.BIOMETRIC_ERROR_CANCELED
                        ) {
                            viewModel.reportError("Couldn't unlock: $errString. Locked chats need a screen lock on the phone.")
                        }
                    }
                }
            )
        }.onFailure { viewModel.reportError("Couldn't unlock: ${it.message}") }
    }

    override fun onStart() {
        super.onStart()
        viewModel.onAppForegrounded()
    }

    override fun onStop() {
        // A rotation also stops the activity for a moment; only really leaving the app frees the model.
        if (!isChangingConfigurations) {
            viewModel.stopVoiceAndTts()
            viewModel.onAppBackgrounded()
        }
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        // In the foreground the microphone foreground service may always start (e.g. after a reboot,
        // when the background start was refused).
        org.fossistant.assistant.service.VoiceWakeWordService.startIfEnabled(this)
        val sharedAttachments = FossistantApp.pendingSharedAttachments
        if (sharedAttachments.isNotEmpty()) {
            FossistantApp.pendingSharedAttachments = emptyList()
            viewModel.addPendingAttachments(sharedAttachments)
        }
        FossistantApp.pendingSharedPrompt?.let { prompt ->
            FossistantApp.pendingSharedPrompt = null
            viewModel.sendPrompt(prompt)
        }
        FossistantApp.pendingResearchQuestion?.let { question ->
            FossistantApp.pendingResearchQuestion = null
            viewModel.startDeepResearch(question)
        }
        FossistantApp.pendingProjectChatId?.let { projectId ->
            FossistantApp.pendingProjectChatId = null
            viewModel.startProjectChat(projectId)
        }
    }

    companion object {
        /** How often voice mode checks that the microphone is still on while nothing is playing. */
        private const val VOICE_MIC_CHECK_MS = 1500L

        /** Opens a saved chat (used by scheduled-task notifications and overlay handoff). */
        const val EXTRA_OPEN_CHAT_ID = "org.fossistant.assistant.OPEN_CHAT_ID"

        /** Opens a project workspace directly (used by Direct Share & launcher shortcuts). */
        const val EXTRA_OPEN_PROJECT_ID = "org.fossistant.assistant.OPEN_PROJECT_ID"

        const val ACTION_QUICK_VOICE = "org.fossistant.assistant.ACTION_QUICK_VOICE"
        const val ACTION_TEMP_CHAT = "org.fossistant.assistant.ACTION_TEMP_CHAT"
        const val ACTION_CAMERA_VISION = "org.fossistant.assistant.ACTION_CAMERA_VISION"
        const val ACTION_RECORD_MEMO = "org.fossistant.assistant.ACTION_RECORD_MEMO"
        const val ACTION_INTERPRETER = "org.fossistant.assistant.ACTION_INTERPRETER"
    }

    override fun onDestroy() {
        viewModel.sttEngine.stopListening()
        super.onDestroy()
    }
}

private fun moodBorderBrush(theme: BlobMoodTheme): Brush = Brush.linearGradient(
    colors = listOf(
        theme.primaryAccent,
        theme.tertiaryAccent,
        theme.secondaryAccent
    )
)

/**
 * Voice-mode subtitles synced to the speaker: words appear as they're spoken, the newest in the accent colour
 * fading to white as more follow, and only the last few lines stay (older ones scroll up under a fade).
 */
@Composable
private fun SpokenCaptions(moodTheme: BlobMoodTheme) {
    val captionFlow = remember {
        FossistantApp.instance?.ttsEngine?.caption
            ?: kotlinx.coroutines.flow.MutableStateFlow(FastMultilingualTtsEngine.SpeechCaption())
    }
    val speakingFlow = remember {
        FossistantApp.instance?.ttsEngine?.isSpeaking ?: kotlinx.coroutines.flow.MutableStateFlow(false)
    }
    val caption by captionFlow.collectAsState()
    val speaking by speakingFlow.collectAsState()
    val text = caption.text
    // Reveal whole words: extend the spoken position to the end of the word being said.
    var frontier = caption.spokenChars.coerceIn(0, text.length)
    if (frontier in 1 until text.length && !text[frontier - 1].isWhitespace()) {
        while (frontier < text.length && !text[frontier].isWhitespace()) frontier++
    }
    // Once everything has been spoken, the highlighted last words fade to white too.
    val settled = remember { androidx.compose.animation.core.Animatable(0f) }
    val finished = !speaking && text.isNotEmpty() && frontier >= text.length
    LaunchedEffect(finished, text) {
        if (finished) settled.animateTo(1f, androidx.compose.animation.core.tween(CAPTION_SETTLE_MS)) else settled.snapTo(0f)
    }
    if (frontier == 0) return
    // Keep a tail of a few lines; the box shows the bottom of it.
    var start = (frontier - CAPTION_TAIL_CHARS).coerceAtLeast(0)
    if (start > 0) start = text.indexOf(' ', start).let { if (it in start until frontier) it + 1 else start }
    val accent = moodTheme.secondaryAccent
    val styled = androidx.compose.ui.text.buildAnnotatedString {
        var i = start
        while (i < frontier) {
            var end = i
            while (end < frontier && !text[end].isWhitespace()) end++
            while (end < frontier && text[end].isWhitespace()) end++
            // Distance behind the voice, in characters (about 15 a second): the last word is accent, ~2 s back is white.
            val behind = (frontier - end).toFloat()
            val fade = maxOf((behind / CAPTION_FADE_CHARS).coerceIn(0f, 1f), settled.value)
            val color = androidx.compose.ui.graphics.lerp(accent, Color(0xFFF1F5F9), fade)
            withStyle(androidx.compose.ui.text.SpanStyle(color = color)) { append(text.substring(i, end)) }
            i = end
        }
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 28.dp, vertical = 8.dp)
            .height(104.dp)
            .graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                // Older lines fade out at the top instead of being cut off.
                drawRect(
                    brush = Brush.verticalGradient(0f to Color.Transparent, 0.45f to Color.Black),
                    blendMode = androidx.compose.ui.graphics.BlendMode.DstIn
                )
            }
            .clipToBounds(),
        contentAlignment = Alignment.BottomStart
    ) {
        Text(
            text = styled,
            fontSize = 19.sp,
            lineHeight = 26.sp,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.wrapContentHeight(align = Alignment.Bottom, unbounded = true)
        )
    }
}

private const val CAPTION_TAIL_CHARS = 220
private const val CAPTION_FADE_CHARS = 30f
private const val CAPTION_SETTLE_MS = 1200

/** Shown while a model loads: what's happening and that the first load after an update takes longer. */
@Composable
private fun ModelPreparingBanner(modelName: String, status: String, moodTheme: BlobMoodTheme) {
    val transition = androidx.compose.animation.core.rememberInfiniteTransition(label = "preparing")
    val sweep by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = androidx.compose.animation.core.infiniteRepeatable(
            androidx.compose.animation.core.tween(1600, easing = androidx.compose.animation.core.LinearEasing)
        ),
        label = "sweep"
    )
    val detail = when {
        status.contains("Unpacking", ignoreCase = true) -> status.trimEnd('.')
        else -> "Loading onto the GPU"
    }
    Column(
        modifier = Modifier
            .padding(horizontal = 18.dp, vertical = 6.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Color(0xE6111726))
            .border(1.dp, moodTheme.secondaryAccent.copy(alpha = 0.35f), RoundedCornerShape(18.dp))
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CosmicAiBlob(
                activityState = BlobActivityState.AI_REASONING,
                moodTheme = moodTheme,
                modifier = Modifier.size(30.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column {
                Text("Preparing $modelName…", color = Color(0xFFE2E8F0), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Text(detail, color = Color(0xFF94A3B8), fontSize = 12.sp)
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
        // A light that sweeps along a thin track
        androidx.compose.foundation.layout.BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .height(3.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(Color(0xFF1E2638))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(0.35f)
                    .fillMaxHeight()
                    .offset(x = maxWidth * (sweep * 1.35f - 0.35f))
                    .background(Brush.horizontalGradient(listOf(Color.Transparent, moodTheme.secondaryAccent, Color.Transparent)))
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            "The first load after installing or updating takes longer; later loads reuse the prepared files.",
            color = Color(0xFF64748B),
            fontSize = 11.sp
        )
    }
}

/** Callbacks for the Tools hub, temporary and locked chats, projects and PDF export. */
data class FeatureUiActions(
    /** Reopens the first-launch setup (language, model download, permissions, tour). */
    val onOpenSetup: () -> Unit = {},
    val onOpenTools: () -> Unit = {},
    val onToggleTemporaryChat: (Boolean) -> Unit = {},
    val onShowLockedChats: () -> Unit = {},
    val onToggleChatLock: (String, Boolean) -> Unit = { _, _ -> },
    val onRenameChat: (String, String) -> Unit = { _, _ -> },
    val onToggleChatPin: (String) -> Unit = {},
    val onLeaveProject: () -> Unit = {},
    val onTakePhoto: () -> Unit = {},
    val onPickFiles: () -> Unit = {},
    val onSetResearchArmed: (Boolean) -> Unit = {},
    val onPickProject: (org.fossistant.assistant.features.Project?) -> Unit = {},
    val onOpenToolsAt: (String?) -> Unit = {},
    val onExportData: () -> Unit = {},
    val onImportData: () -> Unit = {},
    val onClearAllChats: () -> Unit = {},
    val onStartProjectChat: (String) -> Unit = {},
    val onToggleMtp: (Boolean) -> Unit = {},
    val onToggleStrictToolCalls: (Boolean) -> Unit = {},
    val onToggleGemmaVoice: (Boolean) -> Unit = {},
    val onPickImageModel: (org.fossistant.assistant.model.ImageGenModelChoice) -> Unit = {},
    val onCancelImageDownload: (org.fossistant.assistant.model.ImageGenModelChoice) -> Unit = {},
    val onDisarmImageGen: () -> Unit = {},
    val onStopGeneration: () -> Unit = {},
    val onRegenerateLast: () -> Unit = {},
    val onEditUserMessage: (String, String) -> Unit = { _, _ -> },
    val onConfirmTool: () -> Unit = {},
    val onCancelTool: () -> Unit = {},
    val onUndoTool: (org.fossistant.assistant.model.ToolExecutionResult) -> Unit = {},
    val onSelectColorMode: (org.fossistant.assistant.model.AppColorMode) -> Unit = {},
    val onToggleSyncLauncherIcon: (Boolean) -> Unit = {},
    val onStartModelDownload: () -> Unit = {},
    val onCancelModelDownload: () -> Unit = {},
    /** Settings > AI Model: the language model's download and what it can do. */
    val onOpenAiModel: () -> Unit = {},
    val onOpenStorageManager: () -> Unit = {},
    val onOpenModelInspector: () -> Unit = {},
    val onUnloadModel: () -> Unit = {},
    val onCompressContext: () -> Unit = {},
    val onExportChatPdf: (PreviousChatSession) -> Unit = {},
    val onExportChatMarkdown: (PreviousChatSession) -> Unit = {},
    /** Hold-to-talk dictation: the voice button is held / let go; the words went into the chat box. */
    val onDictateStart: () -> Unit = {},
    val onDictateEnd: () -> Unit = {},
    val onDictationConsumed: () -> Unit = {},
    val voiceRmsProvider: (() -> Float)? = null,
    val ttsLevelProvider: (() -> Float)? = null
)

@Composable
fun BiomorphicFossistantApp(
    uiState: AssistantUiState,
    featureActions: FeatureUiActions = FeatureUiActions(),
    onSendPrompt: (String) -> Unit,
    onToggleReasoning: () -> Unit,
    onMicButtonClick: () -> Unit,
    onHangUp: () -> Unit,
    onToggleSideMenu: (Boolean?) -> Unit,
    onSelectPreviousChat: (PreviousChatSession) -> Unit,
    onDeleteChat: (String) -> Unit,
    onClearAllChats: () -> Unit,
    onSpeakMessage: (String) -> Unit,
    onNewChat: () -> Unit,
    onNavigateSettings: () -> Unit,
    onBackFromSettings: () -> Unit,
    onAttachLargeText: () -> Unit,
    onAttachVideo: () -> Unit,
    onAttachAudio: () -> Unit,
    onAttachImage: () -> Unit,
    onToggleLiveCamera: () -> Unit,
    onLiveCameraFrameCaptured: (ByteArray) -> Unit,
    onRemoveAttachment: (String) -> Unit,
    onDismissError: () -> Unit,
    onToggleVoiceProfiles: (Boolean) -> Unit,
    onOpenVoiceProfiles: () -> Unit,
    onToggleVoiceTrigger: (Boolean) -> Unit,
    onOpenWakeWordSettings: () -> Unit,
    onOpenPersonalitySettings: () -> Unit,
    onToggleAiMemory: (Boolean) -> Unit,
    onOpenMemoryManager: () -> Unit,
    onToggleSoundNotifications: (Boolean) -> Unit,
    onOpenCustomization: () -> Unit,
    onOpenIntegrations: () -> Unit,
    onOpenHardwareAcceleration: () -> Unit,
    onToggleVoiceDuplexMode: (Boolean) -> Unit = {},
    onToggleLimitCompute: (Boolean) -> Unit = {},
    onBlobClick: () -> Unit = {},
    onOpenLogs: () -> Unit = {}
) {
    // Kept across rotation (the screen is rebuilt then), so a half-typed message isn't lost.
    var inputText by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    var typingPulseTrigger by remember { mutableIntStateOf(0) }
    var showAttachmentMenu by remember { mutableStateOf(false) }

    val moodTheme = uiState.moodTheme
    val aiName = uiState.aiName.ifBlank { "Fossistant" }

    var lastLlmBubbleCenterYInPx by remember { mutableFloatStateOf(0f) }
    val density = LocalDensity.current

    // Dictated words go into the chat box after anything already typed; they are never sent on their own.
    LaunchedEffect(uiState.dictatedText) {
        val words = uiState.dictatedText ?: return@LaunchedEffect
        inputText = listOf(inputText.trimEnd(), words).filter { it.isNotBlank() }.joinToString(" ")
        featureActions.onDictationConsumed()
    }

    val blobActivityState = when {
        // Dictating: the blob listens and swells with the voice; writing it down: the reasoning sweep.
        uiState.dictationPhase == DictationPhase.LISTENING -> BlobActivityState.USER_TALKING
        uiState.dictationPhase == DictationPhase.TRANSCRIBING -> BlobActivityState.AI_REASONING
        uiState.isReasoning -> BlobActivityState.AI_REASONING
        uiState.isGenerating || uiState.isTtsSpeaking -> BlobActivityState.AI_TALKING
        uiState.voiceRmsDb > 30f || inputText.isNotEmpty() -> BlobActivityState.USER_TALKING
        else -> BlobActivityState.IDLE
    }

    androidx.activity.compose.BackHandler(
        enabled = uiState.isSideMenuOpen ||
            showAttachmentMenu ||
            uiState.screenMode == AppScreenMode.SETTINGS ||
            uiState.screenMode == AppScreenMode.VOICE_MODE ||
            uiState.isGenerating ||
            uiState.isReasoning
    ) {
        when {
            uiState.isSideMenuOpen -> onToggleSideMenu(false)
            showAttachmentMenu -> showAttachmentMenu = false
            uiState.screenMode == AppScreenMode.SETTINGS -> onBackFromSettings()
            uiState.screenMode == AppScreenMode.VOICE_MODE -> onHangUp()
            uiState.isGenerating || uiState.isReasoning -> featureActions.onStopGeneration()
        }
    }

    val canvasBackground = when (uiState.colorMode) {
        org.fossistant.assistant.model.AppColorMode.AMOLED -> Brush.verticalGradient(listOf(Color.Black, Color.Black))
        org.fossistant.assistant.model.AppColorMode.LIGHT -> Brush.verticalGradient(listOf(Color(0xFFF3F6FB), Color(0xFFE6EDF7)))
        org.fossistant.assistant.model.AppColorMode.DARK -> Brush.radialGradient(
            colors = listOf(
                moodTheme.coreNebulaColor.copy(alpha = 0.38f),
                Color.Black
            )
        )
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(canvasBackground)
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding()
    ) {
        val screenWidthDp = maxWidth
        val screenHeightDp = maxHeight

        val lastLlmMsgId = uiState.messages.lastOrNull { !it.isUser }?.id
        val lastLlmYDp = with(density) { lastLlmBubbleCenterYInPx.toDp() }
        // Dictating in a chat: the small blob docked by the last answer comes out to listen above the voice button
        // (on the home screen and in an empty chat it is already big and in view).
        val blobListensAboveInput = uiState.dictationPhase != null &&
            uiState.screenMode == AppScreenMode.TEXT_CHAT && lastLlmMsgId != null

        val targetBlobSize = when (uiState.screenMode) {
            AppScreenMode.OPEN_HOME -> 290.dp
            AppScreenMode.VOICE_MODE -> 255.dp
            AppScreenMode.TEXT_CHAT -> when {
                blobListensAboveInput -> 150.dp
                lastLlmMsgId != null -> 42.dp
                else -> 240.dp
            }
            AppScreenMode.SETTINGS -> 0.dp
        }

        val targetBlobX = when (uiState.screenMode) {
            AppScreenMode.OPEN_HOME -> (screenWidthDp - targetBlobSize) / 2f
            AppScreenMode.VOICE_MODE -> (screenWidthDp - targetBlobSize) / 2f
            AppScreenMode.TEXT_CHAT -> if (lastLlmMsgId != null && !blobListensAboveInput) 14.dp else (screenWidthDp - targetBlobSize) / 2f
            AppScreenMode.SETTINGS -> (screenWidthDp / 2f)
        }

        val targetBlobY = when (uiState.screenMode) {
            AppScreenMode.OPEN_HOME -> ((screenHeightDp - targetBlobSize) * 0.40f).coerceAtLeast(80.dp)
            AppScreenMode.VOICE_MODE -> (screenHeightDp * 0.20f)
            AppScreenMode.TEXT_CHAT -> {
                if (blobListensAboveInput) {
                    // Just above the input bar (54 dp buttons with 14 dp padding above and below).
                    screenHeightDp - 92.dp - targetBlobSize
                } else if (lastLlmMsgId != null && lastLlmYDp > 40.dp) {
                    (lastLlmYDp - 21.dp).coerceIn(64.dp, screenHeightDp - 110.dp)
                } else {
                    screenHeightDp * 0.52f
                }
            }
            AppScreenMode.SETTINGS -> screenHeightDp
        }

        val animatedBlobSize by animateDpAsState(
            targetValue = targetBlobSize,
            animationSpec = spring(dampingRatio = 0.76f, stiffness = 190f),
            label = "blobSize"
        )
        val animatedBlobX by animateDpAsState(
            targetValue = targetBlobX,
            animationSpec = spring(dampingRatio = 0.76f, stiffness = 190f),
            label = "blobX"
        )
        val animatedBlobY by animateDpAsState(
            targetValue = targetBlobY,
            animationSpec = spring(dampingRatio = 0.76f, stiffness = 190f),
            label = "blobY"
        )

        // 1. Continuous Animated Cosmic Biomorphic AI Blob Layer (Synced with Mic + TTS Audio!)
        if (animatedBlobSize > 2.dp) {
            CosmicAiBlob(
                activityState = blobActivityState,
                moodTheme = moodTheme,
                typingPulseTrigger = typingPulseTrigger,
                voiceRmsLevel = uiState.voiceRmsDb,
                ttsAudioLevel = uiState.ttsAudioLevel,
                // Ripples while it listens: in voice mode, and while the voice button is held for dictation.
                showVoiceConcentricRings = uiState.screenMode == AppScreenMode.VOICE_MODE ||
                    uiState.dictationPhase == DictationPhase.LISTENING,
                voiceRmsProvider = featureActions.voiceRmsProvider,
                ttsLevelProvider = featureActions.ttsLevelProvider,
                modifier = Modifier
                    // In front of the chat while it listens above the input bar, so the bubbles don't cover it.
                    .zIndex(if (blobListensAboveInput) 1f else 0f)
                    .offset(x = animatedBlobX, y = animatedBlobY)
                    .size(animatedBlobSize)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        // Tapping the blob talks/interrupts only in voice mode; on the home and chat screens it's decoration.
                        enabled = uiState.screenMode == AppScreenMode.VOICE_MODE
                    ) {
                        onBlobClick()
                    }
            )
        }

        // 2. Foreground Screen Content based on AppScreenMode
        when (uiState.screenMode) {
            AppScreenMode.SETTINGS -> {
                BiomorphicSettingsScreen(
                    uiState = uiState,
                    onBack = onBackFromSettings,
                    onResetChat = onNewChat,
                    onToggleVoiceProfiles = onToggleVoiceProfiles,
                    onOpenVoiceProfiles = onOpenVoiceProfiles,
                    onToggleVoiceTrigger = onToggleVoiceTrigger,
                    onOpenWakeWordSettings = onOpenWakeWordSettings,
                    onOpenPersonalitySettings = onOpenPersonalitySettings,
                    onToggleAiMemory = onToggleAiMemory,
                    onOpenMemoryManager = onOpenMemoryManager,
                    onToggleSoundNotifications = onToggleSoundNotifications,
                    onOpenCustomization = onOpenCustomization,
                    onOpenIntegrations = onOpenIntegrations,
                    onOpenHardwareAcceleration = onOpenHardwareAcceleration,
                    onToggleVoiceDuplexMode = onToggleVoiceDuplexMode,
                    onToggleLimitCompute = onToggleLimitCompute,
                    onOpenLogs = onOpenLogs,
                    featureActions = featureActions
                )
            }

            AppScreenMode.VOICE_MODE -> {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    // Top-left Glowing 3-Bar Menu Button + AI Name Title
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        GlowingHamburgerButton(moodTheme = moodTheme, onClick = { onToggleSideMenu(null) })
                        Text(
                            text = aiName,
                            color = Color.White,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.size(42.dp))
                    }

                    // Diagnostic Error Banner in Voice Mode
                    DiagnosticErrorBanner(
                        errorMessage = uiState.errorMessage,
                        onDismiss = onDismissError
                    )

                    // Optional Live Camera Viewfinder in Voice Mode (Gemini Live style)
                    AnimatedVisibility(visible = uiState.isLiveCameraActive) {
                        if (uiState.isLiveCameraActive) {
                            CameraLiveViewfinder(
                                moodTheme = moodTheme,
                                onFrameCaptured = onLiveCameraFrameCaptured,
                                onClose = onToggleLiveCamera,
                                modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.weight(1f))

                    // Subtitles that follow the voice: only words already spoken, newest in the accent colour
                    SpokenCaptions(moodTheme = moodTheme)

                    // "Listening..." / live partial transcript under the centered Cosmic Blob
                    Text(
                        text = uiState.liveVoicePartial.ifEmpty {
                            when {
                                uiState.isReasoning -> "$aiName is reasoning..."
                                uiState.isGenerating && !uiState.isTtsSpeaking -> "$aiName is thinking..."
                                uiState.isTtsSpeaking -> "$aiName speaking (${uiState.selectedVoiceProfile.name})..."
                                uiState.isListeningVoice -> "Listening with Whisper..."
                                else -> "Tap Mic to speak with $aiName"
                            }
                        },
                        color = Color(0xFFCBD5E1),
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Normal,
                        modifier = Modifier.padding(horizontal = 28.dp, vertical = 14.dp)
                    )

                    Spacer(modifier = Modifier.height(16.dp))

                    // Bottom Control Row: Camera | Mic Mute | Reasoning | Nokia Red Hang-Up
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 18.dp)
                            .navigationBarsPadding(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // 1. Camera Live Viewfinder Button (bottom left)
                        FrostedCircleIconButton(
                            size = 52.dp,
                            moodTheme = moodTheme,
                            onClick = onToggleLiveCamera
                        ) {
                            Icon(
                                imageVector = Icons.Default.PhotoCamera,
                                contentDescription = "Toggle Live Camera Viewfinder",
                                tint = if (uiState.isLiveCameraActive) moodTheme.secondaryAccent else Color(0xFFE2E8F0),
                                modifier = Modifier.size(24.dp)
                            )
                        }

                        // 2. Mic Mute / Unmute Button (toggles mic capture without ending the call)
                        FrostedCircleIconButton(
                            size = 58.dp,
                            moodTheme = moodTheme,
                            onClick = onMicButtonClick
                        ) {
                            Icon(
                                imageVector = if (uiState.isListeningVoice) Icons.Default.MicOff else Icons.Default.Mic,
                                contentDescription = if (uiState.isListeningVoice) "Turn Mic Off" else "Start Listening",
                                tint = if (uiState.isListeningVoice) Color(0xFFEC4899) else moodTheme.secondaryAccent,
                                modifier = Modifier.size(28.dp)
                            )
                        }

                        // 3. Reasoning Toggle Button with LLM Status Indicator Dot
                        val statusDotColor = when {
                            uiState.errorMessage != null ||
                                uiState.gemmaMemoryStatus.contains("Error", ignoreCase = true) ||
                                uiState.gemmaMemoryStatus.contains("Missing", ignoreCase = true) -> Color(0xFFEF4444)
                            uiState.isGemmaLoadingMemory -> Color(0xFFF59E0B)
                            uiState.isGemmaLoadedInRam -> if (uiState.isLlmOnCpu) Color(0xFF3B82F6) else Color(0xFF10B981)
                            else -> Color(0xFF64748B)
                        }
                        Box(contentAlignment = Alignment.TopEnd) {
                            FrostedCircleIconButton(
                                size = 52.dp,
                                moodTheme = moodTheme,
                                onClick = onToggleReasoning
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Psychology,
                                    contentDescription = "Toggle Reasoning Mode",
                                    tint = if (uiState.isReasoningToggleEnabled) moodTheme.secondaryAccent else Color(0xFF94A3B8),
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .padding(top = 1.dp, end = 1.dp)
                                    .size(9.dp)
                                    .shadow(4.dp, CircleShape, spotColor = statusDotColor)
                                    .clip(CircleShape)
                                    .background(statusDotColor)
                                    .border(1.2.dp, Color.White.copy(alpha = 0.85f), CircleShape)
                            )
                        }

                        // 4. Hang Up Button: Classic Nokia Red Phone Button
                        Surface(
                            modifier = Modifier
                                .size(54.dp)
                                .clip(CircleShape)
                                .clickable { onHangUp() },
                            shape = CircleShape,
                            color = Color(0xFFDC2626), // Classic Nokia Red
                            shadowElevation = 8.dp
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = Icons.Default.CallEnd,
                                    contentDescription = "Hang Up Voice Mode",
                                    tint = Color.White,
                                    modifier = Modifier.size(26.dp)
                                )
                            }
                        }
                    }
                }
            }

            AppScreenMode.OPEN_HOME, AppScreenMode.TEXT_CHAT -> {
                val listState = rememberLazyListState()
                LaunchedEffect(uiState.messages.size) {
                    if (uiState.messages.isNotEmpty()) {
                        listState.animateScrollToItem(uiState.messages.lastIndex)
                    }
                }

                Column(modifier = Modifier.fillMaxSize()) {
                    // Top-left Glowing 3-Bar Menu Button + Dynamic AI Name + Live Context Pill / Export / Reasoning
                    val isLightMode = uiState.colorMode == org.fossistant.assistant.model.AppColorMode.LIGHT
                    var chatExportMenuOpen by remember { mutableStateOf(false) }
                    val pillDotColor = when {
                        uiState.errorMessage != null ||
                            uiState.gemmaMemoryStatus.contains("Error", ignoreCase = true) ||
                            uiState.gemmaMemoryStatus.contains("Missing", ignoreCase = true) -> Color(0xFFEF4444)
                        uiState.isGemmaLoadingMemory -> Color(0xFFF59E0B)
                        uiState.isGemmaLoadedInRam -> if (uiState.isLlmOnCpu) Color(0xFF3B82F6) else Color(0xFF10B981)
                        else -> Color(0xFF64748B)
                    }
                    val pillText = when {
                        uiState.isGemmaLoadingMemory -> "Loading"
                        uiState.gemmaTokPerSec > 0f && uiState.isGemmaLoadedInRam ->
                            "${if (uiState.isLlmOnCpu) "CPU" else "GPU"} • ${"%.1f".format(java.util.Locale.US, uiState.gemmaTokPerSec)} t/s"
                        uiState.isGemmaLoadedInRam -> if (uiState.isLlmOnCpu) "CPU" else "GPU"
                        else -> "Standby"
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 20.dp, vertical = 18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            GlowingHamburgerButton(moodTheme = moodTheme, onClick = { onToggleSideMenu(null) })
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = aiName,
                                color = if (isLightMode) Color(0xFF0F172A) else Color.White,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (uiState.isReasoningToggleEnabled) {
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(moodTheme.coreNebulaColor.copy(alpha = 0.85f))
                                        .border(1.dp, moodTheme.secondaryAccent, RoundedCornerShape(14.dp))
                                        .clickable { onToggleReasoning() }
                                        .padding(horizontal = 10.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Psychology,
                                        contentDescription = null,
                                        tint = moodTheme.secondaryAccent,
                                        modifier = Modifier.size(14.dp)
                                    )
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text(
                                        text = "Reasoning ON",
                                        color = moodTheme.secondaryAccent,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }

                            if (uiState.screenMode == AppScreenMode.TEXT_CHAT && uiState.messages.isNotEmpty()) {
                                Box {
                                    Box(
                                        modifier = Modifier
                                            .size(30.dp)
                                            .clip(CircleShape)
                                            .background(if (isLightMode) Color(0xDDF1F5F9) else Color(0xB20D111A))
                                            .border(0.8.dp, moodTheme.primaryAccent.copy(alpha = 0.35f), CircleShape)
                                            .clickable { chatExportMenuOpen = true },
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Share,
                                            contentDescription = "Export chat",
                                            tint = if (isLightMode) moodTheme.primaryAccent else moodTheme.secondaryAccent,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    }
                                    androidx.compose.material3.DropdownMenu(
                                        expanded = chatExportMenuOpen,
                                        onDismissRequest = { chatExportMenuOpen = false }
                                    ) {
                                        val activeTitle = uiState.previousChats
                                            .firstOrNull { it.id == uiState.currentChatSessionId }?.title
                                            ?: uiState.messages.firstOrNull { it.isUser }?.text?.trim()?.take(48).orEmpty()
                                                .ifBlank { "Conversation" }
                                        val activeSession = PreviousChatSession(
                                            id = uiState.currentChatSessionId,
                                            title = activeTitle,
                                            messages = uiState.messages,
                                            projectId = uiState.activeProjectId
                                        )
                                        androidx.compose.material3.DropdownMenuItem(
                                            text = { Text("Export chat as PDF") },
                                            onClick = {
                                                chatExportMenuOpen = false
                                                featureActions.onExportChatPdf(activeSession)
                                            }
                                        )
                                        androidx.compose.material3.DropdownMenuItem(
                                            text = { Text("Export chat as Markdown") },
                                            onClick = {
                                                chatExportMenuOpen = false
                                                featureActions.onExportChatMarkdown(activeSession)
                                            }
                                        )
                                    }
                                }
                            }

                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(if (isLightMode) Color(0xDDF1F5F9) else Color(0xB20D111A))
                                    .border(0.8.dp, moodTheme.primaryAccent.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                                    .clickable { featureActions.onOpenModelInspector() }
                                    .padding(horizontal = 9.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(pillDotColor)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = pillText,
                                    color = if (isLightMode) Color(0xFF1E293B) else Color(0xFFE2E8F0),
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Medium
                                )
                            }
                        }
                    }

                    // Diagnostic Error Banner in Home / Text Chat
                    DiagnosticErrorBanner(
                        errorMessage = uiState.errorMessage,
                        onDismiss = onDismissError
                    )

                    // A model is being prepared (first load after an update can take a minute)
                    AnimatedVisibility(visible = uiState.isGemmaLoadingMemory) {
                        ModelPreparingBanner(
                            modelName = uiState.primaryModelDisplayName,
                            status = uiState.gemmaMemoryStatus,
                            moodTheme = moodTheme
                        )
                    }

                    val dlPhase = uiState.modelDownload.phase
                    val languageModelMissing = !uiState.isGemmaLoadedInRam && !uiState.isGemmaLoadingMemory &&
                        uiState.gemmaMemoryStatus.contains("Missing", ignoreCase = true)
                    val voiceModelMissing = uiState.whisperMemoryStatus.contains("Missing", ignoreCase = true) &&
                        !FossistantApp.voiceGoesToModel
                    val showModelDownloadBanner = dlPhase != org.fossistant.assistant.engine.ModelDownloadManager.Phase.IDLE &&
                        dlPhase != org.fossistant.assistant.engine.ModelDownloadManager.Phase.DONE ||
                        languageModelMissing || voiceModelMissing
                    AnimatedVisibility(visible = showModelDownloadBanner) {
                        Row(
                            modifier = Modifier
                                .padding(horizontal = 18.dp, vertical = 4.dp)
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(Color(0xE6111726))
                                .border(1.dp, moodTheme.secondaryAccent.copy(alpha = 0.4f), RoundedCornerShape(16.dp))
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = when (dlPhase) {
                                        org.fossistant.assistant.engine.ModelDownloadManager.Phase.DOWNLOADING ->
                                            "Downloading ${uiState.modelDownload.label.ifBlank { uiState.primaryModelDisplayName }} (${(uiState.modelDownload.fraction * 100).toInt()}%)"
                                        org.fossistant.assistant.engine.ModelDownloadManager.Phase.WAITING_FOR_WIFI ->
                                            "Waiting for Wi-Fi to download models…"
                                        org.fossistant.assistant.engine.ModelDownloadManager.Phase.VERIFYING ->
                                            "Verifying downloaded model…"
                                        org.fossistant.assistant.engine.ModelDownloadManager.Phase.PREPARING ->
                                            "Preparing model for this device…"
                                        org.fossistant.assistant.engine.ModelDownloadManager.Phase.ERROR ->
                                            uiState.modelDownload.error ?: "Model download interrupted"
                                        else -> modelsToDownloadText(
                                            uiState.primaryModelDisplayName.takeIf { languageModelMissing },
                                            uiState.whisperModelChoice.takeIf { voiceModelMissing }
                                        )
                                    },
                                    color = Color(0xFFE2E8F0),
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Medium
                                )
                                if (dlPhase == org.fossistant.assistant.engine.ModelDownloadManager.Phase.DOWNLOADING) {
                                    Spacer(Modifier.height(6.dp))
                                    LinearProgressIndicator(
                                        progress = { uiState.modelDownload.fraction },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }
                            Spacer(Modifier.width(10.dp))
                            val isActiveDownload = dlPhase == org.fossistant.assistant.engine.ModelDownloadManager.Phase.DOWNLOADING ||
                                dlPhase == org.fossistant.assistant.engine.ModelDownloadManager.Phase.WAITING_FOR_WIFI ||
                                dlPhase == org.fossistant.assistant.engine.ModelDownloadManager.Phase.VERIFYING
                            if (dlPhase != org.fossistant.assistant.engine.ModelDownloadManager.Phase.PREPARING) Text(
                                text = when {
                                    isActiveDownload -> "Pause"
                                    dlPhase == org.fossistant.assistant.engine.ModelDownloadManager.Phase.ERROR -> "Retry"
                                    else -> "Download"
                                },
                                color = moodTheme.secondaryAccent,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable {
                                        if (isActiveDownload) featureActions.onCancelModelDownload()
                                        else featureActions.onStartModelDownload()
                                    }
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }

                    // Project / temporary chat indicator
                    if (uiState.activeProjectName != null || uiState.isTemporaryChat) {
                        Row(
                            modifier = Modifier
                                .padding(horizontal = 18.dp, vertical = 4.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(Color(0xCC111726))
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (uiState.isTemporaryChat) Icons.Default.VisibilityOff else Icons.Default.Folder,
                                contentDescription = null,
                                tint = moodTheme.secondaryAccent,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (uiState.isTemporaryChat) "Temporary chat: not saved, no memory"
                                else "Project: ${uiState.activeProjectName}",
                                color = Color(0xFFE2E8F0),
                                fontSize = 12.sp
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = if (uiState.isTemporaryChat) "End" else "Leave",
                                color = moodTheme.secondaryAccent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.clickable {
                                    if (uiState.isTemporaryChat) featureActions.onToggleTemporaryChat(false) else featureActions.onLeaveProject()
                                }
                            )
                        }
                    }

                    // Conversation Area
                    if (uiState.screenMode == AppScreenMode.TEXT_CHAT && uiState.messages.isNotEmpty()) {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            items(uiState.messages, key = { it.id }) { msg ->
                                val isLastLlmMessage = !msg.isUser && msg.id == lastLlmMsgId
                                BiomorphicChatBubbleRow(
                                    message = msg,
                                    moodTheme = moodTheme,
                                    isLightSurface = uiState.colorMode == org.fossistant.assistant.model.AppColorMode.LIGHT,
                                    modelDisplayName = uiState.primaryModelDisplayName,
                                    isLastLlmMessage = isLastLlmMessage,
                                    canRegenerate = isLastLlmMessage && !uiState.isGenerating && !uiState.isReasoning,
                                    canEdit = msg.isUser && !uiState.isGenerating && !uiState.isReasoning,
                                    onLastLlmPositioned = { centerY ->
                                        lastLlmBubbleCenterYInPx = centerY
                                    },
                                    onSpeakMessage = onSpeakMessage,
                                    onRegenerate = featureActions.onRegenerateLast,
                                    onEditMessage = { newText -> featureActions.onEditUserMessage(msg.id, newText) },
                                    onConfirmTool = featureActions.onConfirmTool,
                                    onCancelTool = featureActions.onCancelTool,
                                    onUndoTool = featureActions.onUndoTool
                                )
                            }
                        }
                    } else {
                        val starterProjects by (FossistantApp.instance?.features?.projects?.items
                            ?: kotlinx.coroutines.flow.MutableStateFlow(emptyList())).collectAsState()
                        val chipBg = if (isLightMode) Color(0xE8FFFFFF) else Color(0xCC0D111A)
                        val chipText = if (isLightMode) Color(0xFF0F172A) else Color(0xFFE2E8F0)
                        val chipIconTint = if (isLightMode) moodTheme.primaryAccent else moodTheme.secondaryAccent
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .padding(horizontal = 18.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.Bottom
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                val starters = buildList {
                                    add(Triple("Briefing", Icons.Default.Psychology) { onSendPrompt("Give me my daily briefing") })
                                    add(Triple("Camera", Icons.Default.PhotoCamera) { featureActions.onTakePhoto() })
                                    add(Triple("Record", Icons.Default.Mic) { featureActions.onOpenToolsAt("RECORDER") })
                                    add(Triple("Notes", Icons.Default.Description) { featureActions.onOpenToolsAt("NOTES") })
                                    add(Triple("Research", Icons.Default.TravelExplore) { featureActions.onSetResearchArmed(true) })
                                    starterProjects.firstOrNull()?.let { proj ->
                                        add(Triple(proj.name.take(18), Icons.Default.Folder) { featureActions.onStartProjectChat(proj.id) })
                                    }
                                }
                                starters.forEach { (label, icon, onTap) ->
                                    Row(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(18.dp))
                                            .background(chipBg)
                                            .border(0.9.dp, moodTheme.primaryAccent.copy(alpha = 0.35f), RoundedCornerShape(18.dp))
                                            .clickable(onClick = onTap)
                                            .padding(horizontal = 12.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(icon, contentDescription = null, tint = chipIconTint, modifier = Modifier.size(15.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(label, color = chipText, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                                    }
                                }
                            }
                        }
                    }

                    // Optional Multimodal Attachment Drawer (when user taps '+')
                    AnimatedVisibility(visible = uiState.pendingAttachments.isNotEmpty() || uiState.isResearchArmed || uiState.imageGenArmed != null) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 18.dp, vertical = 6.dp)
                        ) {
                            if (uiState.pendingAttachments.isNotEmpty()) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState())
                                        .padding(bottom = 6.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    uiState.pendingAttachments.forEach { att ->
                                        AttachmentChip(att, moodTheme = moodTheme, onRemove = { onRemoveAttachment(att.id) })
                                    }
                                }
                            }
                            if (uiState.isResearchArmed) {
                                // Mode chip: the next message starts Deep Research
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(moodTheme.secondaryAccent.copy(alpha = 0.16f))
                                        .border(1.dp, moodTheme.secondaryAccent.copy(alpha = 0.6f), RoundedCornerShape(16.dp))
                                        .clickable { featureActions.onSetResearchArmed(false) }
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Default.TravelExplore, contentDescription = null, tint = moodTheme.secondaryAccent, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Deep research", color = Color(0xFFE2E8F0), fontSize = 13.sp)
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Icon(Icons.Default.Close, contentDescription = "Turn off Deep research", tint = Color(0xFF94A3B8), modifier = Modifier.size(14.dp))
                                }
                            }
                            uiState.imageGenArmed?.let {
                                // Mode chip: typed messages are drawn as pictures (an attached photo is edited)
                                Row(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(16.dp))
                                        .background(moodTheme.secondaryAccent.copy(alpha = 0.16f))
                                        .border(1.dp, moodTheme.secondaryAccent.copy(alpha = 0.6f), RoundedCornerShape(16.dp))
                                        .clickable { featureActions.onDisarmImageGen() }
                                        .padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(Icons.Default.Palette, contentDescription = null, tint = moodTheme.secondaryAccent, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        if (uiState.pendingAttachments.any { it.modality == MediaModality.IMAGE }) "Edit photo"
                                        else "Create image",
                                        color = Color(0xFFE2E8F0),
                                        fontSize = 13.sp
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Icon(Icons.Default.Close, contentDescription = "Turn off image mode", tint = Color(0xFF94A3B8), modifier = Modifier.size(14.dp))
                                }
                            }
                        }
                    }

                    // Bottom Control Bar
                    val chatStatusDotColor = when {
                        uiState.errorMessage != null ||
                            uiState.gemmaMemoryStatus.contains("Error", ignoreCase = true) ||
                            uiState.gemmaMemoryStatus.contains("Missing", ignoreCase = true) -> Color(0xFFEF4444)
                        uiState.isGemmaLoadingMemory -> Color(0xFFF59E0B)
                        uiState.isGemmaLoadedInRam -> if (uiState.isLlmOnCpu) Color(0xFF3B82F6) else Color(0xFF10B981)
                        else -> Color(0xFF64748B)
                    }
                    if (showAttachmentMenu) {
                        PlusMenuSheet(
                            state = PlusMenuState(
                                isResearchArmed = uiState.isResearchArmed,
                                isReasoningOn = uiState.isReasoningToggleEnabled,
                                isTemporaryChat = uiState.isTemporaryChat,
                                activeProjectId = uiState.activeProjectId,
                                activeProjectName = uiState.activeProjectName,
                                imageGenArmed = uiState.imageGenArmed,
                                imageGenReady = uiState.imageGenReady,
                                imageGenDownloads = uiState.imageGenDownloads
                            ),
                            actions = PlusMenuActions(
                                onCamera = featureActions.onTakePhoto,
                                onPhotos = onAttachImage,
                                onFiles = featureActions.onPickFiles,
                                onAudio = onAttachAudio,
                                onVideo = onAttachVideo,
                                onToggleResearch = featureActions.onSetResearchArmed,
                                onToggleReasoning = onToggleReasoning,
                                onToggleTemporary = featureActions.onToggleTemporaryChat,
                                onPickSkill = { skill ->
                                    val trigger = skill.triggers.firstOrNull().orEmpty()
                                    inputText = if (trigger.isEmpty()) inputText else "$trigger: ${inputText.trimStart()}"
                                },
                                onPickProject = featureActions.onPickProject,
                                onMakePdf = { inputText = "Make a PDF about " },
                                onOpenTools = featureActions.onOpenToolsAt,
                                onPickImageModel = featureActions.onPickImageModel,
                                onCancelImageDownload = featureActions.onCancelImageDownload
                            ),
                            moodTheme = moodTheme,
                            onDismiss = { showAttachmentMenu = false }
                        )
                    }
                    BottomBiomorphicInputBar(
                        inputText = inputText,
                        aiName = if (uiState.isResearchArmed) "" else aiName,
                        moodTheme = moodTheme,
                        isReasoningEnabled = uiState.isReasoningToggleEnabled,
                        isListeningVoice = uiState.isListeningVoice,
                        isBusy = uiState.isGenerating || uiState.isReasoning,
                        statusDotColor = chatStatusDotColor,
                        onInputChange = { newText ->
                            inputText = newText
                            typingPulseTrigger++
                        },
                        showPlusButton = true,
                        onPlusClick = { showAttachmentMenu = !showAttachmentMenu },
                        onSendClick = {
                            if (inputText.isNotBlank() || uiState.pendingAttachments.isNotEmpty()) {
                                onSendPrompt(inputText)
                                inputText = ""
                                showAttachmentMenu = false
                            }
                        },
                        onStopClick = featureActions.onStopGeneration,
                        onToggleReasoningClick = onToggleReasoning,
                        onMicClick = onMicButtonClick,
                        dictationPhase = uiState.dictationPhase,
                        onMicHoldStart = featureActions.onDictateStart,
                        onMicHoldEnd = featureActions.onDictateEnd
                    )
                }
            }
        }

        // 3. Frosted Glass Side Menu Drawer Overlay (`SIDE MENU`)
        AnimatedVisibility(
            visible = uiState.isSideMenuOpen,
            enter = fadeIn() + slideInHorizontally(initialOffsetX = { -it }),
            exit = fadeOut() + slideOutHorizontally(targetOffsetX = { -it })
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { onToggleSideMenu(false) }
                    )
            ) {
                FrostedSideMenuDrawer(
                    previousChats = uiState.previousChats.filter { !it.locked || uiState.lockedChatsUnlocked },
                    currentChatSessionId = uiState.currentChatSessionId,
                    lockedHiddenCount = if (uiState.lockedChatsUnlocked) 0 else uiState.previousChats.count { it.locked },
                    isTemporaryChat = uiState.isTemporaryChat,
                    featureActions = featureActions,
                    moodTheme = moodTheme,
                    onSelectChat = onSelectPreviousChat,
                    onDeleteChat = onDeleteChat,
                    onClearAllChats = onClearAllChats,
                    onNewChat = onNewChat,
                    onOpenSettings = onNavigateSettings,
                    modifier = Modifier
                        .fillMaxHeight()
                        .width(290.dp)
                        .padding(12.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {}
                        )
                )
            }
        }
    }
}

/**
 * Top-left glowing 3-bar gradient menu icon themed by [moodTheme].
 */
@Composable
private fun GlowingHamburgerButton(
    moodTheme: BlobMoodTheme,
    onClick: () -> Unit
) {
    val barBrush = remember(moodTheme) {
        Brush.horizontalGradient(
            colors = listOf(moodTheme.primaryAccent, moodTheme.secondaryAccent)
        )
    }
    Box(
        modifier = Modifier
            .size(44.dp)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(30.dp, 22.dp)) {
            val barHeight = 3.6.dp.toPx()
            val spacing = (size.height - 3 * barHeight) / 2f
            for (i in 0..2) {
                val y = i * (barHeight + spacing)
                drawRoundRect(
                    brush = barBrush,
                    topLeft = Offset(0f, y),
                    size = Size(size.width, barHeight),
                    cornerRadius = CornerRadius(barHeight / 2f, barHeight / 2f)
                )
            }
        }
    }
}

/**
 * Compact, always-visible top visual cue displaying:
 * 1. Real-time memory loading status of the on-device models:
 *    - Whisper (multilingual STT)
 *    - Gemma 4 E2B (2.58GB LiteRT-LM multimodal LLM)
 * 2. Live processing speed (`tok/s`, TTFT `ms`, and STT latency `ms`).
 */
/**
 * Minimalist Top Status Cue: Clean single dot indicating the state of the main model.
 * - Green: Loaded into RAM
 * - Orange: Loading into RAM
 * - Red: Unavailable / Error
 * - Gray: Not loaded / Standby
 */
@Composable
fun ModelMemoryAndSpeedTopCueBar(
    uiState: AssistantUiState,
    modifier: Modifier = Modifier
) {
    val moodTheme = uiState.moodTheme
    val gemmaDotColor = when {
        uiState.errorMessage != null ||
            uiState.gemmaMemoryStatus.contains("Error", ignoreCase = true) ||
            uiState.gemmaMemoryStatus.contains("Missing", ignoreCase = true) -> Color(0xFFEF4444) // Red: unavailable
        uiState.isGemmaLoadingMemory -> Color(0xFFF59E0B) // Orange: loading
        uiState.isGemmaLoadedInRam -> Color(0xFF10B981) // Green: loaded
        else -> Color(0xFF64748B) // Gray: not loaded
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = Color(0xB20D111A),
            border = BorderStroke(0.8.dp, moodTheme.primaryAccent.copy(alpha = 0.28f))
        ) {
            Box(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(gemmaDotColor)
                )
            }
        }
    }
}

@Composable
private fun DiagnosticErrorBanner(
    errorMessage: String?,
    onDismiss: () -> Unit
) {
    AnimatedVisibility(visible = !errorMessage.isNullOrBlank()) {
        if (!errorMessage.isNullOrBlank()) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 6.dp),
                shape = RoundedCornerShape(16.dp),
                color = Color(0xF02A0A14)
            ) {
                Row(
                    modifier = Modifier
                        .border(1.2.dp, Color(0xFFEF4444), RoundedCornerShape(16.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = "Error",
                            tint = Color(0xFFF87171),
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = errorMessage,
                            color = Color(0xFFFECACA),
                            fontSize = 12.sp,
                            lineHeight = 16.sp
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(26.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Dismiss Error",
                            tint = Color(0xFFFCA5A5),
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }
    }
}

/**
 * Bottom Input Bar:
 * - Left: Circular frosted `+` button
 * - Center: Black pill text field with mood-themed gradient border and inner right Paper-Plane Send button
 * - Right:
 *   - When [inputText] is blank: Circular frosted **Voice Mode (Mic)** button. Tap: voice mode. Hold: dictation into
 *     the text field while held ([onMicHoldStart] / [onMicHoldEnd]).
 *   - When [inputText] is not blank (user is texting): Turns into a **Reasoning Toggle** button
 *     ([isReasoningEnabled] is OFF by default; when toggled ON, activates the model's reasoning).
 */
@Composable
private fun BottomBiomorphicInputBar(
    inputText: String,
    aiName: String,
    moodTheme: BlobMoodTheme,
    isReasoningEnabled: Boolean,
    isListeningVoice: Boolean,
    isBusy: Boolean = false,
    statusDotColor: Color,
    onInputChange: (String) -> Unit,
    showPlusButton: Boolean,
    onPlusClick: () -> Unit,
    onSendClick: () -> Unit,
    onStopClick: () -> Unit = {},
    onToggleReasoningClick: () -> Unit,
    onMicClick: () -> Unit,
    dictationPhase: DictationPhase? = null,
    onMicHoldStart: () -> Unit = {},
    onMicHoldEnd: () -> Unit = {}
) {
    val isUserTexting = inputText.isNotBlank()
    val borderBrush = moodBorderBrush(moodTheme)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { /* Consume taps on bottom bar to prevent fall-through */ }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (showPlusButton) {
            FrostedCircleIconButton(
                size = 54.dp,
                moodTheme = moodTheme,
                onClick = onPlusClick
            ) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = "Attach Media",
                    tint = moodTheme.secondaryAccent,
                    modifier = Modifier.size(26.dp)
                )
            }
        }

        val focusRequester = remember { FocusRequester() }

        // Center Black Pill with Gradient Border + Inner Paper-Plane Send Button
        Row(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 54.dp, max = 132.dp)
                .shadow(16.dp, RoundedCornerShape(27.dp), spotColor = moodTheme.secondaryAccent)
                .clip(RoundedCornerShape(27.dp))
                .background(Color(0xEE05070B))
                .border(1.4.dp, borderBrush, RoundedCornerShape(27.dp))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {
                    focusRequester.requestFocus()
                }
                .padding(start = 18.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = 6.dp),
                contentAlignment = Alignment.CenterStart
            ) {
                if (inputText.isEmpty()) {
                    Text(
                        text = when {
                            dictationPhase == DictationPhase.LISTENING -> "Listening… let go to finish"
                            dictationPhase == DictationPhase.TRANSCRIBING -> "Writing down what you said…"
                            aiName.isEmpty() -> "What should I research?"
                            else -> "Ask $aiName..."
                        },
                        color = if (dictationPhase != null) moodTheme.secondaryAccent else Color(0xFF64748B),
                        fontSize = 15.sp
                    )
                }
                BasicTextField(
                    value = inputText,
                    onValueChange = onInputChange,
                    singleLine = false,
                    maxLines = 4,
                    textStyle = TextStyle(
                        color = Color.White,
                        fontSize = 16.sp,
                        lineHeight = 21.sp
                    ),
                    cursorBrush = SolidColor(moodTheme.secondaryAccent),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { onSendClick() }),
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                )
            }

            // Inner Right Dark Circle with Paper-Plane Send Icon
            Box(
                modifier = Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(Color(0xFF161B26))
                    .clickable(onClick = onSendClick),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Outlined.Send,
                    contentDescription = "Send",
                    tint = moodTheme.secondaryAccent,
                    modifier = Modifier
                        .size(20.dp)
                        .rotate(-28f)
                )
            }
        }

        // Right Circular Button:
        // - Busy generating/reasoning -> Stop button
        // - User texting -> Reasoning Toggle (OFF by default)
        // - Empty input -> Voice Mode (Mic): tap for voice mode, hold to dictate into the text field
        Box(contentAlignment = Alignment.TopEnd) {
            when {
                isBusy -> {
                    Box(
                        modifier = Modifier
                            .size(54.dp)
                            .shadow(16.dp, CircleShape, spotColor = Color(0xFFEF4444))
                            .clip(CircleShape)
                            .background(
                                Brush.radialGradient(
                                    colors = listOf(Color(0xFF7F1D1D), Color(0xFF3F0E13))
                                )
                            )
                            .border(1.6.dp, Color(0xFFF87171), CircleShape)
                            .clickable(onClick = onStopClick),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = androidx.compose.material.icons.Icons.Default.Stop,
                            contentDescription = "Stop generating",
                            tint = Color(0xFFFEE2E2),
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }
                isUserTexting -> {
                    Box(
                        modifier = Modifier
                            .size(54.dp)
                            .shadow(
                                elevation = if (isReasoningEnabled) 18.dp else 8.dp,
                                shape = CircleShape,
                                spotColor = if (isReasoningEnabled) moodTheme.secondaryAccent else moodTheme.primaryAccent
                            )
                            .clip(CircleShape)
                            .background(
                                if (isReasoningEnabled) {
                                    Brush.radialGradient(
                                        colors = listOf(
                                            moodTheme.secondaryAccent.copy(alpha = 0.35f),
                                            moodTheme.coreNebulaColor
                                        )
                                    )
                                } else {
                                    Brush.radialGradient(
                                        colors = listOf(Color(0xCC1E2436), Color(0xDD111522))
                                    )
                                }
                            )
                            .border(
                                width = if (isReasoningEnabled) 2.dp else 1.2.dp,
                                brush = if (isReasoningEnabled) {
                                    Brush.linearGradient(listOf(moodTheme.secondaryAccent, Color.White))
                                } else {
                                    borderBrush
                                },
                                shape = CircleShape
                            )
                            .clickable(onClick = onToggleReasoningClick),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.Psychology,
                            contentDescription = if (isReasoningEnabled) "Reasoning Mode ON" else "Reasoning Mode OFF",
                            tint = if (isReasoningEnabled) moodTheme.secondaryAccent else Color(0xFF94A3B8),
                            modifier = Modifier.size(26.dp)
                        )
                    }
                }
                else -> {
                    FrostedCircleIconButton(
                        size = 54.dp,
                        moodTheme = moodTheme,
                        // While dictation is written down, a tap must not start voice mode (it would drop the words).
                        onClick = { if (dictationPhase == null) onMicClick() },
                        onHold = onMicHoldStart,
                        onHoldEnd = onMicHoldEnd,
                        onHoldLabel = "Hold to dictate"
                    ) {
                        when (dictationPhase) {
                            DictationPhase.LISTENING -> Icon(
                                imageVector = Icons.Default.GraphicEq,
                                contentDescription = "Dictating",
                                tint = moodTheme.secondaryAccent,
                                modifier = Modifier.size(27.dp)
                            )
                            DictationPhase.TRANSCRIBING -> CircularProgressIndicator(
                                color = moodTheme.secondaryAccent,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(22.dp)
                            )
                            null -> Icon(
                                imageVector = if (isListeningVoice) Icons.Default.MicOff else Icons.Default.Mic,
                                contentDescription = if (isListeningVoice) "Turn Mic Off" else "Voice Mode",
                                tint = if (isListeningVoice) Color(0xFFEC4899) else moodTheme.secondaryAccent,
                                modifier = Modifier.size(25.dp)
                            )
                        }
                    }
                }
            }
            Box(
                modifier = Modifier
                    .padding(top = 1.dp, end = 1.dp)
                    .size(9.dp)
                    .shadow(4.dp, CircleShape, spotColor = statusDotColor)
                    .clip(CircleShape)
                    .background(statusDotColor)
                    .border(1.2.dp, Color.White.copy(alpha = 0.85f), CircleShape)
            )
        }
    }
}

/**
 * A round frosted button. With [onHold], a long press calls it (with a vibration) and letting go afterwards calls
 * [onHoldEnd]; a short tap is still [onClick].
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun FrostedCircleIconButton(
    size: androidx.compose.ui.unit.Dp,
    moodTheme: BlobMoodTheme,
    onClick: () -> Unit,
    onHold: (() -> Unit)? = null,
    onHoldEnd: () -> Unit = {},
    onHoldLabel: String? = null,
    content: @Composable () -> Unit
) {
    val interactionSource = remember { MutableInteractionSource() }
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    var holding by remember { mutableStateOf(false) }
    val currentOnHoldEnd by androidx.compose.runtime.rememberUpdatedState(onHoldEnd)
    if (onHold != null) {
        // The press ends (finger lifted, or the gesture cancelled) after a long press: the hold is over.
        LaunchedEffect(interactionSource) {
            interactionSource.interactions.collect { interaction ->
                if (holding && (interaction is androidx.compose.foundation.interaction.PressInteraction.Release ||
                        interaction is androidx.compose.foundation.interaction.PressInteraction.Cancel)
                ) {
                    holding = false
                    currentOnHoldEnd()
                }
            }
        }
        // The button left the screen mid-hold (its release will never arrive): end the hold now.
        androidx.compose.runtime.DisposableEffect(Unit) {
            onDispose {
                if (holding) {
                    holding = false
                    currentOnHoldEnd()
                }
            }
        }
    }
    Box(
        modifier = Modifier
            .size(size)
            .shadow(14.dp, CircleShape, spotColor = moodTheme.primaryAccent)
            .clip(CircleShape)
            .background(
                Brush.radialGradient(
                    colors = listOf(
                        Color(0xCC1E2436),
                        Color(0xDD111522)
                    )
                )
            )
            .border(1.2.dp, moodBorderBrush(moodTheme), CircleShape)
            .then(
                if (onHold == null) {
                    Modifier.clickable(onClick = onClick)
                } else {
                    Modifier.combinedClickable(
                        interactionSource = interactionSource,
                        indication = androidx.compose.foundation.LocalIndication.current,
                        onLongClickLabel = onHoldLabel,
                        onLongClick = {
                            holding = true
                            haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                            onHold()
                        },
                        onClick = onClick
                    )
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        content()
    }
}

/**
 * Chat Bubble Row matching Image 2 Panel 3 (`TEXT CHAT`) and styled with [moodTheme]:
 * - User bubbles: Right-aligned frosted glass with [moodTheme] primary border.
 * - LLM bubbles: Left-aligned with a 48.dp left gutter so the single continuous [CosmicAiBlob]
 *   sits exclusively next to the **last** LLM response bubble!
 */
@Composable
private fun BiomorphicChatBubbleRow(
    message: ChatMessage,
    moodTheme: BlobMoodTheme,
    isLightSurface: Boolean = false,
    modelDisplayName: String = "Fossistant",
    isLastLlmMessage: Boolean,
    canRegenerate: Boolean = false,
    canEdit: Boolean = false,
    onLastLlmPositioned: (Float) -> Unit,
    onSpeakMessage: (String) -> Unit,
    onRegenerate: () -> Unit = {},
    onEditMessage: (String) -> Unit = {},
    onConfirmTool: () -> Unit = {},
    onCancelTool: () -> Unit = {},
    onUndoTool: (org.fossistant.assistant.model.ToolExecutionResult) -> Unit = {}
) {
    val isUser = message.isUser
    val context = androidx.compose.ui.platform.LocalContext.current
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var isEditing by remember(message.id) { mutableStateOf(false) }
    var draftText by remember(message.id, message.text) { mutableStateOf(message.text) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (isLastLlmMessage) {
                    Modifier.onGloballyPositioned { coords ->
                        val rootPos = coords.positionInRoot()
                        val centerY = rootPos.y + (coords.size.height / 2f)
                        onLastLlmPositioned(centerY)
                    }
                } else {
                    Modifier
                }
            ),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (!isUser) {
            Spacer(modifier = Modifier.width(48.dp))
        }

        val bubbleFill = remember(moodTheme, isLightSurface, isUser) {
            when {
                isLightSurface && isUser -> Brush.linearGradient(listOf(Color(0xFFDCEBFF), Color(0xFFCDE1FF)))
                isLightSurface -> Brush.linearGradient(listOf(Color(0xFFFFFFFF), Color(0xFFF3F6FB)))
                isUser -> Brush.linearGradient(colors = listOf(moodTheme.userBubbleStart, moodTheme.userBubbleEnd))
                else -> Brush.linearGradient(colors = listOf(moodTheme.aiBubbleStart, moodTheme.aiBubbleEnd))
            }
        }

        val bubbleBorder = remember(moodTheme, isUser) {
            if (isUser) {
                Brush.linearGradient(
                    colors = listOf(moodTheme.primaryAccent, moodTheme.tertiaryAccent)
                )
            } else {
                Brush.linearGradient(
                    colors = listOf(moodTheme.secondaryAccent, moodTheme.tertiaryAccent)
                )
            }
        }

        val bubbleTextColor = if (isLightSurface) Color(0xFF0F172A) else Color(0xFFF8FAFC)
        val metaTextColor = if (isLightSurface) Color(0xFF475569) else Color(0x9994A3B8)

        var isReasoningExpanded by remember(message.id) { mutableStateOf(false) }
        val hasReasoning = !message.reasoningTrace.isNullOrBlank() || message.isReasoningPhase
        val imageAttachments = message.attachments.filter { it.modality == MediaModality.IMAGE }
        val otherAttachments = message.attachments.filter {
            it.modality != MediaModality.IMAGE && it.id != "screen_context_live"
        }
        val hasVisuals = !isUser && org.fossistant.assistant.ui.components.hasToolVisuals(message.toolExecutions)

        Column(
            modifier = Modifier
                .widthIn(max = if (imageAttachments.isNotEmpty() || hasVisuals || isEditing) 340.dp else 292.dp)
                .shadow(
                    elevation = 12.dp,
                    shape = RoundedCornerShape(20.dp),
                    spotColor = if (isUser) moodTheme.primaryAccent else moodTheme.secondaryAccent
                )
                .clip(RoundedCornerShape(20.dp))
                .background(bubbleFill)
                .border(1.3.dp, bubbleBorder, RoundedCornerShape(20.dp))
                .padding(horizontal = 16.dp, vertical = 12.dp)
        ) {
            if (!isUser && hasReasoning) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 6.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (isLightSurface) Color(0x180F172A) else Color(0x66000000))
                        .border(0.8.dp, moodTheme.primaryAccent.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                        .clickable { isReasoningExpanded = !isReasoningExpanded }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CosmicAiBlob(
                            activityState = BlobActivityState.AI_REASONING,
                            moodTheme = moodTheme,
                            showVoiceConcentricRings = false,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (message.isReasoningPhase) "Reasoning..." else "Reasoning",
                            color = if (isLightSurface) moodTheme.primaryAccent else moodTheme.secondaryAccent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Text(
                        text = if (isReasoningExpanded) "▲" else "▼",
                        color = if (isLightSurface) moodTheme.primaryAccent else moodTheme.secondaryAccent,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                AnimatedVisibility(visible = isReasoningExpanded && !message.reasoningTrace.isNullOrBlank()) {
                    Text(
                        text = message.reasoningTrace.orEmpty()
                            .replace("<|think|>", "")
                            .replace("<think>", "")
                            .replace("</think>", "")
                            .trim(),
                        color = if (isLightSurface) Color(0xFF334155) else Color(0xFFCBD5E1),
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (isLightSurface) Color(0x140F172A) else Color(0x55000000))
                            .padding(8.dp)
                    )
                }
            }
            if (message.toolExecutions.isNotEmpty()) {
                org.fossistant.assistant.ui.components.ToolActivityChips(
                    tools = message.toolExecutions,
                    accent = moodTheme.secondaryAccent,
                    onConfirmTool = onConfirmTool,
                    onCancelTool = onCancelTool,
                    onUndoTool = onUndoTool,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
                org.fossistant.assistant.ui.components.ToolVisuals(
                    tools = message.toolExecutions,
                    accent = moodTheme.secondaryAccent,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
            }
            if (otherAttachments.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(bottom = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    otherAttachments.forEach { att ->
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (isLightSurface) Color(0x160F172A) else Color(0x55000000))
                                .border(0.8.dp, moodTheme.secondaryAccent.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = when (att.modality) {
                                    MediaModality.AUDIO -> Icons.Default.AudioFile
                                    MediaModality.VIDEO -> Icons.Default.SmartDisplay
                                    else -> Icons.Default.Description
                                },
                                contentDescription = null,
                                tint = moodTheme.secondaryAccent,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = att.fileName,
                                color = bubbleTextColor,
                                fontSize = 11.5.sp,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
            if (imageAttachments.isNotEmpty()) {
                org.fossistant.assistant.ui.components.ChatImages(
                    attachments = imageAttachments,
                    accent = moodTheme.secondaryAccent,
                    canSave = !isUser,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
            }
            val visibleMessageText = if (message.isReasoningPhase && message.text == "Thinking...") {
                ""
            } else {
                message.text
            }
            if (isUser && isEditing) {
                OutlinedTextField(
                    value = draftText,
                    onValueChange = { draftText = it },
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = {
                        isEditing = false
                        draftText = message.text
                    }) {
                        Text("Cancel", color = metaTextColor, fontSize = 12.sp)
                    }
                    TextButton(onClick = {
                        val trimmed = draftText.trim()
                        isEditing = false
                        if (trimmed.isNotEmpty() && trimmed != message.text) {
                            onEditMessage(trimmed)
                        }
                    }) {
                        Text("Send", color = moodTheme.secondaryAccent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            } else if (visibleMessageText.isNotEmpty() || !hasReasoning) {
                org.fossistant.assistant.ui.components.MarkdownMessageText(
                    text = visibleMessageText,
                    textColor = bubbleTextColor,
                    accentColor = if (isLightSurface) moodTheme.primaryAccent else moodTheme.secondaryAccent,
                    isLightSurface = isLightSurface
                )
            }

            if (isUser && !isEditing && visibleMessageText.isNotBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    BubbleMiniAction(
                        icon = androidx.compose.material.icons.Icons.Default.ContentCopy,
                        label = "Copy",
                        tint = metaTextColor,
                        onClick = {
                            clipboard.setText(androidx.compose.ui.text.AnnotatedString(visibleMessageText))
                        }
                    )
                    if (canEdit) {
                        Spacer(modifier = Modifier.width(6.dp))
                        BubbleMiniAction(
                            icon = androidx.compose.material.icons.Icons.Default.Edit,
                            label = "Edit",
                            tint = metaTextColor,
                            onClick = {
                                draftText = message.text
                                isEditing = true
                            }
                        )
                    }
                }
            } else if (!isUser) {
                Spacer(modifier = Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = if (message.modelTier == ModelTier.DIRECT_ACTION) {
                            "Direct action"
                        } else if (!message.reasoningTrace.isNullOrBlank()) {
                            "${message.modelName ?: modelDisplayName} (<think>)"
                        } else {
                            message.modelName ?: modelDisplayName
                        },
                        color = metaTextColor,
                        fontSize = 10.sp
                    )
                    if (!message.isStreaming && visibleMessageText.isNotBlank()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            val actionTint = if (isLightSurface) moodTheme.primaryAccent else moodTheme.secondaryAccent.copy(alpha = 0.85f)
                            BubbleMiniAction(
                                icon = Icons.AutoMirrored.Filled.VolumeUp,
                                label = "Read Aloud",
                                tint = actionTint,
                                onClick = { onSpeakMessage(visibleMessageText) }
                            )
                            BubbleMiniAction(
                                icon = androidx.compose.material.icons.Icons.Default.ContentCopy,
                                label = "Copy",
                                tint = actionTint,
                                onClick = {
                                    clipboard.setText(androidx.compose.ui.text.AnnotatedString(visibleMessageText))
                                }
                            )
                            BubbleMiniAction(
                                icon = androidx.compose.material.icons.Icons.Default.Share,
                                label = "Share",
                                tint = actionTint,
                                onClick = {
                                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_TEXT, visibleMessageText)
                                    }
                                    context.startActivity(Intent.createChooser(shareIntent, "Share reply"))
                                }
                            )
                            BubbleMiniAction(
                                icon = androidx.compose.material.icons.Icons.Default.PictureAsPdf,
                                label = "Save as PDF",
                                tint = actionTint,
                                onClick = {
                                    scope.launch {
                                        val res = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                            org.fossistant.assistant.features.PdfExporter.export(
                                                context,
                                                "Fossistant Reply",
                                                visibleMessageText
                                            )
                                        }
                                        res.onSuccess { saved ->
                                            org.fossistant.assistant.features.PdfExporter.open(context, saved.uri)
                                        }
                                    }
                                }
                            )
                            if (canRegenerate) {
                                BubbleMiniAction(
                                    icon = androidx.compose.material.icons.Icons.Default.Refresh,
                                    label = "Regenerate",
                                    tint = actionTint,
                                    onClick = onRegenerate
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BubbleMiniAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(32.dp)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier.size(16.dp)
        )
    }
}

/**
 * Frosted Glassmorphic Side Menu Drawer matching Image 2 Panel 1 (`SIDE MENU`).
 */
@Composable
private fun FrostedSideMenuDrawer(
    previousChats: List<PreviousChatSession>,
    currentChatSessionId: String = "",
    lockedHiddenCount: Int = 0,
    isTemporaryChat: Boolean = false,
    featureActions: FeatureUiActions = FeatureUiActions(),
    moodTheme: BlobMoodTheme,
    onSelectChat: (PreviousChatSession) -> Unit,
    onDeleteChat: (String) -> Unit,
    onClearAllChats: () -> Unit,
    onNewChat: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val borderBrush = moodBorderBrush(moodTheme)
    var searchQuery by remember { mutableStateOf("") }
    var renamingSession by remember { mutableStateOf<PreviousChatSession?>(null) }
    var renameInput by remember { mutableStateOf("") }
    var deletingSession by remember { mutableStateOf<PreviousChatSession?>(null) }

    renamingSession?.let { session ->
        AlertDialog(
            onDismissRequest = { renamingSession = null },
            containerColor = Color(0xFF101420),
            title = { Text("Rename chat", color = Color.White, fontWeight = FontWeight.Bold) },
            text = {
                OutlinedTextField(
                    value = renameInput,
                    onValueChange = { renameInput = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val title = renameInput.trim()
                    renamingSession = null
                    if (title.isNotEmpty()) {
                        featureActions.onRenameChat(session.id, title)
                    }
                }) { Text("Save", color = moodTheme.secondaryAccent) }
            },
            dismissButton = {
                TextButton(onClick = { renamingSession = null }) { Text("Cancel", color = Color(0xFF94A3B8)) }
            }
        )
    }

    deletingSession?.let { session ->
        AlertDialog(
            onDismissRequest = { deletingSession = null },
            containerColor = Color(0xFF101420),
            title = { Text("Delete chat?", color = Color.White, fontWeight = FontWeight.Bold) },
            text = { Text("\"${session.title}\" will be deleted permanently.", color = Color(0xFFE2E8F0)) },
            confirmButton = {
                TextButton(onClick = {
                    deletingSession = null
                    onDeleteChat(session.id)
                }) { Text("Delete", color = Color(0xFFEF4444)) }
            },
            dismissButton = {
                TextButton(onClick = { deletingSession = null }) { Text("Cancel", color = Color(0xFF94A3B8)) }
            }
        )
    }

    Column(
        modifier = modifier
            .shadow(24.dp, RoundedCornerShape(30.dp), spotColor = moodTheme.primaryAccent)
            .clip(RoundedCornerShape(30.dp))
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color(0xD8141826),
                        Color(0xDF0E111B)
                    )
                )
            )
            .border(1.4.dp, borderBrush, RoundedCornerShape(30.dp))
            .padding(20.dp)
    ) {
        // User Avatar Circle with Mood Glow
        Box(
            modifier = Modifier
                .size(48.dp)
                .shadow(12.dp, CircleShape, spotColor = moodTheme.secondaryAccent)
                .clip(CircleShape)
                .background(Color(0xFF1E2638))
                .border(1.dp, borderBrush, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Default.Person,
                contentDescription = "Profile",
                tint = Color(0xFFE2E8F0),
                modifier = Modifier.size(26.dp)
            )
        }

        Spacer(modifier = Modifier.height(14.dp))

        // Temporary chat
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp)
                    .clip(RoundedCornerShape(22.dp))
                    .background(if (isTemporaryChat) moodTheme.secondaryAccent.copy(alpha = 0.25f) else Color(0xCC111726))
                    .border(1.2.dp, borderBrush, RoundedCornerShape(22.dp))
                    .clickable { featureActions.onToggleTemporaryChat(!isTemporaryChat) },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Icon(Icons.Default.VisibilityOff, contentDescription = null, tint = moodTheme.secondaryAccent, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text(if (isTemporaryChat) "Temp: on" else "Temporary", color = Color(0xFFE2E8F0), fontSize = 13.sp)
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Projects: tap to start a chat inside one
        val projects by (org.fossistant.assistant.FossistantApp.instance?.features?.projects?.items
            ?: kotlinx.coroutines.flow.MutableStateFlow(emptyList())).collectAsState()
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("PROJECTS", color = Color(0xFF94A3B8), fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 1.1.sp)
            Text(
                text = "+ New",
                color = moodTheme.secondaryAccent,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { featureActions.onOpenToolsAt("PROJECTS") }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        if (projects.isEmpty()) {
            Text("No projects yet", color = Color(0xFF64748B), fontSize = 13.sp)
        } else {
            projects.take(4).forEach { project ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { featureActions.onStartProjectChat(project.id) }
                        .padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.Folder, contentDescription = null, tint = moodTheme.secondaryAccent, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(project.name, color = Color(0xFFCBD5E1), fontSize = 14.sp, maxLines = 1)
                }
            }
        }

        Spacer(modifier = Modifier.height(14.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "PREVIOUS CHATS",
                color = Color(0xFF94A3B8),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 1.1.sp
            )
        }

        Spacer(modifier = Modifier.height(8.dp))

        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = { Text("Search chats…", color = Color(0xFF64748B), fontSize = 13.sp) },
            leadingIcon = {
                Icon(
                    imageVector = androidx.compose.material.icons.Icons.Default.Search,
                    contentDescription = null,
                    tint = Color(0xFF94A3B8),
                    modifier = Modifier.size(18.dp)
                )
            },
            trailingIcon = if (searchQuery.isNotEmpty()) {
                {
                    IconButton(onClick = { searchQuery = "" }) {
                        Icon(Icons.Default.Close, contentDescription = "Clear search", tint = Color(0xFF94A3B8), modifier = Modifier.size(16.dp))
                    }
                }
            } else null,
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(modifier = Modifier.height(10.dp))

        if (lockedHiddenCount > 0) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(onClick = featureActions.onShowLockedChats)
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.Lock, contentDescription = null, tint = Color(0xFF94A3B8), modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(8.dp))
                Text("Locked chats ($lockedHiddenCount)", color = Color(0xFF94A3B8), fontSize = 13.sp)
            }
            Spacer(modifier = Modifier.height(6.dp))
        }

        val filteredChats = remember(previousChats, searchQuery) {
            val q = searchQuery.trim()
            val list = if (q.isEmpty()) {
                previousChats
            } else {
                previousChats.filter { session ->
                    session.title.contains(q, ignoreCase = true) ||
                        session.messages.any { it.text.contains(q, ignoreCase = true) }
                }
            }
            list.sortedByDescending { it.pinned }
        }

        if (filteredChats.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.CenterStart
            ) {
                Text(
                    text = if (searchQuery.isBlank()) {
                        "No previous chats yet.\nStart typing or speaking to begin!"
                    } else {
                        "No chats match \"$searchQuery\"."
                    },
                    color = Color(0xFF64748B),
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(filteredChats, key = { it.id }) { session ->
                    val isSelected = session.id == currentChatSessionId
                    var menuOpen by remember(session.id) { mutableStateOf(false) }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(
                                if (isSelected) moodTheme.secondaryAccent.copy(alpha = 0.16f) else Color.Transparent
                            )
                            .clickable { onSelectChat(session) }
                            .padding(start = 8.dp, end = 2.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (session.pinned) {
                            Icon(
                                imageVector = androidx.compose.material.icons.Icons.Default.PushPin,
                                contentDescription = "Pinned",
                                tint = moodTheme.secondaryAccent,
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                        }
                        if (session.locked) {
                            Icon(
                                imageVector = Icons.Default.Lock,
                                contentDescription = "Locked",
                                tint = Color(0xFF94A3B8),
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                        }
                        Text(
                            text = session.title,
                            color = if (isSelected) Color.White else Color(0xFFCBD5E1),
                            fontSize = 14.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1,
                            modifier = Modifier.weight(1f)
                        )
                        Box {
                            IconButton(
                                onClick = { menuOpen = true },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(
                                    imageVector = androidx.compose.material.icons.Icons.Default.MoreVert,
                                    contentDescription = "Chat actions",
                                    tint = Color(0xFF94A3B8),
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            androidx.compose.material3.DropdownMenu(
                                expanded = menuOpen,
                                onDismissRequest = { menuOpen = false }
                            ) {
                                androidx.compose.material3.DropdownMenuItem(
                                    text = { Text(if (session.pinned) "Unpin" else "Pin") },
                                    onClick = {
                                        menuOpen = false
                                        featureActions.onToggleChatPin(session.id)
                                    }
                                )
                                androidx.compose.material3.DropdownMenuItem(
                                    text = { Text("Rename") },
                                    onClick = {
                                        menuOpen = false
                                        renameInput = session.title
                                        renamingSession = session
                                    }
                                )
                                androidx.compose.material3.DropdownMenuItem(
                                    text = { Text(if (session.locked) "Unlock" else "Lock") },
                                    onClick = {
                                        menuOpen = false
                                        featureActions.onToggleChatLock(session.id, !session.locked)
                                    }
                                )
                                androidx.compose.material3.DropdownMenuItem(
                                    text = { Text("Export PDF") },
                                    onClick = {
                                        menuOpen = false
                                        featureActions.onExportChatPdf(session)
                                    }
                                )
                                androidx.compose.material3.DropdownMenuItem(
                                    text = { Text("Export Markdown") },
                                    onClick = {
                                        menuOpen = false
                                        featureActions.onExportChatMarkdown(session)
                                    }
                                )
                                androidx.compose.material3.DropdownMenuItem(
                                    text = { Text("Delete", color = Color(0xFFEF4444)) },
                                    onClick = {
                                        menuOpen = false
                                        deletingSession = session
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Bottom Row: [New Chat] and [⚙ Settings] Pill Buttons
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color(0xCC111726))
                    .border(1.2.dp, borderBrush, RoundedCornerShape(24.dp))
                    .clickable(onClick = onNewChat),
                contentAlignment = Alignment.Center
            ) {
                Text(text = "New Chat", color = Color(0xFFE2E8F0), fontSize = 13.sp)
            }

            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color(0xCC111726))
                    .border(1.2.dp, borderBrush, RoundedCornerShape(24.dp))
                    .clickable(onClick = onOpenSettings)
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = Icons.Default.Settings,
                    contentDescription = null,
                    tint = moodTheme.secondaryAccent,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(5.dp))
                Text(text = "Settings", color = Color(0xFFE2E8F0), fontSize = 13.sp)
            }
        }
    }
}

/**
 * Glassmorphic Settings Screen with categorized groups, clear submenu chevrons, and light/dark contrast.
 */
@Composable
private fun BiomorphicSettingsScreen(
    uiState: AssistantUiState,
    onBack: () -> Unit,
    onResetChat: () -> Unit,
    onToggleVoiceProfiles: (Boolean) -> Unit,
    onOpenVoiceProfiles: () -> Unit,
    onToggleVoiceTrigger: (Boolean) -> Unit,
    onOpenWakeWordSettings: () -> Unit,
    onOpenPersonalitySettings: () -> Unit,
    onToggleAiMemory: (Boolean) -> Unit,
    onOpenMemoryManager: () -> Unit,
    onToggleSoundNotifications: (Boolean) -> Unit,
    onOpenCustomization: () -> Unit,
    onOpenIntegrations: () -> Unit,
    onOpenHardwareAcceleration: () -> Unit,
    onToggleVoiceDuplexMode: (Boolean) -> Unit = {},
    onToggleLimitCompute: (Boolean) -> Unit = {},
    onOpenLogs: () -> Unit = {},
    featureActions: FeatureUiActions = FeatureUiActions()
) {
    var confirmDeleteChats by remember { mutableStateOf(false) }
    if (confirmDeleteChats) {
        AlertDialog(
            onDismissRequest = { confirmDeleteChats = false },
            containerColor = Color(0xFF101420),
            title = { Text("Delete all chats?", color = Color.White, fontWeight = FontWeight.Bold) },
            text = { Text("Every saved chat is deleted from this phone. This can't be undone (unless you exported a backup).", color = Color(0xFFE2E8F0)) },
            confirmButton = {
                TextButton(onClick = { confirmDeleteChats = false; featureActions.onClearAllChats() }) { Text("Delete all", color = Color(0xFFEF4444)) }
            },
            dismissButton = { TextButton(onClick = { confirmDeleteChats = false }) { Text("Cancel", color = Color(0xFF94A3B8)) } }
        )
    }
    val moodTheme = uiState.moodTheme
    val isLight = uiState.colorMode == org.fossistant.assistant.model.AppColorMode.LIGHT
    val headerTextColor = if (isLight) Color(0xFF0F172A) else Color.White
    val sectionColor = if (isLight) Color(0xFF475569) else Color(0xFF94A3B8)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Header: `< Back` | `Settings` | Exit Icon (all >= 48dp touch targets)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .clickable(onClick = onBack)
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                    contentDescription = "Back",
                    tint = if (isLight) moodTheme.primaryAccent else moodTheme.secondaryAccent,
                    modifier = Modifier.size(26.dp)
                )
                Text(
                    text = "Back",
                    color = if (isLight) Color(0xFF334155) else Color(0xFFCBD5E1),
                    fontSize = 16.sp
                )
            }

            Text(
                text = "Settings",
                color = headerTextColor,
                fontSize = 20.sp,
                fontWeight = FontWeight.SemiBold
            )

            IconButton(
                onClick = onResetChat,
                modifier = Modifier.size(48.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ExitToApp,
                    contentDescription = "Reset Session",
                    tint = if (isLight) Color(0xFF475569) else Color(0xFF94A3B8),
                    modifier = Modifier.size(24.dp)
                )
            }
        }

        SettingsSectionLabel("VOICE & SPEECH", sectionColor)

        SettingsGlassRowToggle(
            title = "Voice Profiles (${uiState.selectedVoiceProfile.name})",
            checked = uiState.voiceProfilesEnabled,
            moodTheme = moodTheme,
            onRowClick = onOpenVoiceProfiles,
            onCheckedChange = onToggleVoiceProfiles
        )

        SettingsGlassRowToggle(
            title = "Voice Trigger (\"${uiState.wakeWordPhrase}\")",
            checked = uiState.voiceTriggerEnabled,
            moodTheme = moodTheme,
            onRowClick = onOpenWakeWordSettings,
            onCheckedChange = onToggleVoiceTrigger
        )

        SettingsGlassRowToggle(
            title = if (uiState.isVoiceDuplexMode) "Voice Mode: Duplex (Barge-In)" else "Voice Mode: Turn-by-Turn",
            checked = uiState.isVoiceDuplexMode,
            moodTheme = moodTheme,
            onCheckedChange = onToggleVoiceDuplexMode
        )

        SettingsGlassRowToggle(
            title = "Sound & Notifications",
            checked = uiState.soundNotificationsEnabled,
            moodTheme = moodTheme,
            onCheckedChange = onToggleSoundNotifications
        )

        SettingsSectionLabel("APPEARANCE & PERSONA", sectionColor)

        SettingsGlassRowChevron(
            title = "Personality & AI Name (${uiState.aiName})",
            moodTheme = moodTheme,
            onClick = onOpenPersonalitySettings
        )

        SettingsGlassRowChevron(
            title = "Blob Color, Theme & Icon (${uiState.moodTheme.displayName} • ${uiState.colorMode.displayName})",
            moodTheme = moodTheme,
            onClick = onOpenCustomization
        )

        SettingsGlassRowChevron(
            title = "Integrations",
            moodTheme = moodTheme,
            onClick = onOpenIntegrations
        )

        SettingsSectionLabel("INTELLIGENCE & HARDWARE", sectionColor)

        SettingsGlassRowChevron(
            title = "AI Model (${uiState.primaryModelDisplayName})",
            moodTheme = moodTheme,
            onClick = featureActions.onOpenAiModel
        )

        val accelSubtitle = "Whisper: ${uiState.whisperHardwareBackend.shortBadge} • ${uiState.primaryModelDisplayName}: ${uiState.primaryHardwareBackend.shortBadge}"
        SettingsGlassRowChevron(
            title = "Hardware Acceleration ($accelSubtitle)",
            moodTheme = moodTheme,
            onClick = onOpenHardwareAcceleration
        )

        SettingsGlassRowToggle(
            title = if (uiState.limitCompute) "Limit Compute: On (phone stays responsive)" else "Limit Compute: Off (fastest)",
            checked = uiState.limitCompute,
            moodTheme = moodTheme,
            onCheckedChange = onToggleLimitCompute
        )

        // Only the settings that do something for the chosen model.
        if (uiState.primaryModelChoice.hasMtpDrafter) {
            SettingsGlassRowToggle(
                title = if (uiState.mtpEnabled) "Speculative Decoding (MTP): On" else "Speculative Decoding (MTP): Off",
                checked = uiState.mtpEnabled,
                moodTheme = moodTheme,
                onCheckedChange = featureActions.onToggleMtp
            )
        }

        SettingsGlassRowToggle(
            title = if (uiState.strictToolCalls) "Strict Tool Calls: On" else "Strict Tool Calls: Off",
            checked = uiState.strictToolCalls,
            moodTheme = moodTheme,
            onCheckedChange = featureActions.onToggleStrictToolCalls
        )

        if (uiState.primaryModelChoice.supportsAudio) {
            SettingsGlassRowToggle(
                title = if (uiState.gemmaVoiceInput) "Gemma Voice Input (Experimental): On" else "Gemma Voice Input (Experimental): Off",
                checked = uiState.gemmaVoiceInput,
                moodTheme = moodTheme,
                onCheckedChange = featureActions.onToggleGemmaVoice
            )
        }

        SettingsSectionLabel("MEMORY, PRIVACY & BACKUP", sectionColor)

        SettingsGlassRowToggle(
            title = "Memory & Privacy (${uiState.memoryFacts.size} facts)",
            checked = uiState.aiMemoryEnabled,
            moodTheme = moodTheme,
            onRowClick = onOpenMemoryManager,
            onCheckedChange = onToggleAiMemory
        )

        SettingsGlassRowChevron(
            title = "Storage & Downloaded Models",
            moodTheme = moodTheme,
            onClick = featureActions.onOpenStorageManager
        )

        SettingsGlassRowChevron(
            title = "Export Data (backup file)",
            moodTheme = moodTheme,
            onClick = featureActions.onExportData
        )
        SettingsGlassRowChevron(
            title = "Import Data (from a backup)",
            moodTheme = moodTheme,
            onClick = featureActions.onImportData
        )
        SettingsGlassRowChevron(
            title = "Delete All Chats",
            moodTheme = moodTheme,
            onClick = { confirmDeleteChats = true }
        )

        SettingsSectionLabel("SYSTEM", sectionColor)

        UpdateSettingsRows(moodTheme)
        SettingsGlassRowChevron(
            title = "Setup & guide (language, models, permissions)",
            moodTheme = moodTheme,
            onClick = featureActions.onOpenSetup
        )
        SettingsGlassRowChevron(
            title = "System Logs (${org.fossistant.assistant.util.AppLogger.getLineCount()} lines)",
            moodTheme = moodTheme,
            onClick = onOpenLogs
        )
    }
}

@Composable
private fun SettingsSectionLabel(title: String, color: Color) {
    Text(
        text = title,
        color = color,
        fontSize = 11.5.sp,
        fontWeight = FontWeight.SemiBold,
        letterSpacing = 1.1.sp,
        modifier = Modifier.padding(top = 6.dp, start = 6.dp)
    )
}

@Composable
internal fun SettingsGlassRowToggle(
    title: String,
    checked: Boolean,
    moodTheme: BlobMoodTheme,
    onRowClick: (() -> Unit)? = null,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .shadow(12.dp, RoundedCornerShape(22.dp), spotColor = moodTheme.secondaryAccent)
            .clip(RoundedCornerShape(22.dp))
            .background(
                Brush.horizontalGradient(
                    colors = listOf(Color(0xDD161B29), Color(0xDD101722))
                )
            )
            .border(1.3.dp, moodBorderBrush(moodTheme), RoundedCornerShape(22.dp))
            .then(if (onRowClick != null) Modifier.clickable(onClick = onRowClick) else Modifier)
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text = title, color = Color.White, fontSize = 15.sp, modifier = Modifier.weight(1f))
        if (onRowClick != null) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = "Open submenu",
                tint = Color(0xFF94A3B8),
                modifier = Modifier.padding(end = 6.dp)
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = moodTheme.secondaryAccent,
                checkedTrackColor = moodTheme.coreNebulaColor,
                uncheckedThumbColor = Color(0xFF64748B),
                uncheckedTrackColor = Color(0xFF0F172A)
            )
        )
    }
}

@Composable
internal fun SettingsGlassRowChevron(
    title: String,
    moodTheme: BlobMoodTheme,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .shadow(12.dp, RoundedCornerShape(22.dp), spotColor = moodTheme.primaryAccent)
            .clip(RoundedCornerShape(22.dp))
            .background(
                Brush.horizontalGradient(
                    colors = listOf(Color(0xDD161B29), Color(0xDD101722))
                )
            )
            .border(1.3.dp, moodBorderBrush(moodTheme), RoundedCornerShape(22.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(text = title, color = Color.White, fontSize = 15.sp, modifier = Modifier.weight(1f))
        Icon(
            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
            contentDescription = null,
            tint = Color(0xFF94A3B8)
        )
    }
}

@Composable
private fun GlassAttachmentChip(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    moodTheme: BlobMoodTheme,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0xDD151B28))
            .border(1.dp, moodBorderBrush(moodTheme), RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = moodTheme.secondaryAccent,
            modifier = Modifier.size(16.dp)
        )
        Spacer(modifier = Modifier.width(6.dp))
        Text(text = label, color = Color.White, fontSize = 12.sp)
    }
}

@Composable
private fun AttachmentChip(
    attachment: MediaAttachment,
    moodTheme: BlobMoodTheme,
    onRemove: () -> Unit
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(Color(0xFF1E293B))
            .border(1.dp, moodBorderBrush(moodTheme), RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "${attachment.fileName} (${attachment.modality})",
            color = Color.White,
            fontSize = 12.sp
        )
        Spacer(modifier = Modifier.width(6.dp))
        Icon(
            imageVector = Icons.Default.Close,
            contentDescription = "Remove",
            tint = Color(0xFF94A3B8),
            modifier = Modifier
                .size(16.dp)
                .clickable(onClick = onRemove)
        )
    }
}
