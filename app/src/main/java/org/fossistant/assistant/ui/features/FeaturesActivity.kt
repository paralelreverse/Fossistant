package org.fossistant.assistant.ui.features

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Cable
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Translate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import org.fossistant.assistant.ui.matchSystemBars
import kotlinx.coroutines.launch
import org.fossistant.assistant.FossistantApp
import org.fossistant.assistant.features.HealthData
import org.fossistant.assistant.features.WritingTools
import org.fossistant.assistant.model.AppColorMode
import org.fossistant.assistant.model.BlobMoodTheme
import org.fossistant.assistant.ui.MainActivity

/** Screens of the Tools hub. */
internal enum class ToolScreen(val title: String) {
    HUB("Tools"),
    INTERPRETER("Interpreter"),
    RECORDER("Record"),
    NOTES("Notes & lists"),
    REMINDERS("Reminders"),
    TASKS("Scheduled tasks"),
    RESEARCH("Deep Research"),
    SKILLS("Skills"),
    PROJECTS("Projects"),
    CONNECTORS("Connectors"),
    HEALTH("Health"),
    WRITING("Writing tools")
}

/**
 * The Tools hub: interpreter, record mode, offline notes, scheduled tasks and briefs, Deep Research, skills,
 * projects, connectors (MCP), Health Connect and writing tools.
 */
class FeaturesActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val startScreen = when {
            intent?.action == Intent.ACTION_VIEW_PERMISSION_USAGE -> ToolScreen.HEALTH
            else -> intent?.getStringExtra(EXTRA_SCREEN)?.let { name -> ToolScreen.entries.firstOrNull { it.name == name } }
                ?: ToolScreen.HUB
        }
        setContent {
            val settingsRev by FossistantApp.settingsRevision.collectAsState()
            val palette = remember(settingsRev) {
                featurePaletteFor(FossistantApp.currentMoodTheme, FossistantApp.colorMode)
            }
            val colorScheme = if (palette.isLight) {
                lightColorScheme(
                    primary = palette.accent,
                    secondary = palette.accent,
                    background = palette.background,
                    surface = palette.card
                )
            } else {
                darkColorScheme(
                    primary = palette.accent,
                    secondary = palette.accent,
                    background = palette.background,
                    surface = palette.card
                )
            }
            SideEffect { matchSystemBars(palette.isLight, palette.background) }
            CompositionLocalProvider(LocalFeaturePalette provides palette) {
                MaterialTheme(colorScheme = colorScheme) {
                    var screen by rememberSaveable { mutableStateOf(startScreen) }
                    BackHandler(enabled = screen != ToolScreen.HUB) { screen = ToolScreen.HUB }
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Background)
                            .statusBarsPadding()
                            .navigationBarsPadding()
                            .imePadding()
                    ) {
                        TopBar(screen.title) { if (screen == ToolScreen.HUB) finish() else screen = ToolScreen.HUB }
                        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                            when (screen) {
                                ToolScreen.HUB -> HubScreen { screen = it }
                                ToolScreen.INTERPRETER -> InterpreterScreen()
                                ToolScreen.RECORDER -> RecorderScreen(::openChatWithPrompt)
                                ToolScreen.NOTES -> NotesScreen(::openChatWithPrompt)
                                ToolScreen.REMINDERS -> RemindersScreen()
                                ToolScreen.TASKS -> TasksScreen()
                                ToolScreen.RESEARCH -> ResearchScreen { question ->
                                    FossistantApp.pendingResearchQuestion = question
                                    openMain()
                                }
                                ToolScreen.SKILLS -> SkillsScreen()
                                ToolScreen.PROJECTS -> ProjectsScreen { projectId ->
                                    FossistantApp.pendingProjectChatId = projectId
                                    openMain()
                                }
                                ToolScreen.CONNECTORS -> ConnectorsScreen()
                                ToolScreen.HEALTH -> HealthScreen()
                                ToolScreen.WRITING -> WritingScreen()
                            }
                        }
                    }
                }
            }
        }
    }

    private fun openChatWithPrompt(prompt: String) {
        FossistantApp.pendingSharedPrompt = prompt
        openMain()
    }

    private fun openMain() {
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        )
        finish()
    }

    companion object {
        const val EXTRA_SCREEN = "screen"

        fun open(context: Context, screen: String? = null) {
            context.startActivity(
                Intent(context, FeaturesActivity::class.java)
                    .apply { screen?.let { putExtra(EXTRA_SCREEN, it) } }
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}

// ---- Shared look (synced to user's mood theme and color mode) ----------------------------------------------

internal data class FeaturePalette(
    val background: Color,
    val card: Color,
    val cardBorder: Color,
    val accent: Color,
    val primaryButton: Color,
    val iconBadge: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val danger: Color,
    val isLight: Boolean
)

internal fun featurePaletteFor(mood: BlobMoodTheme, mode: AppColorMode): FeaturePalette = when (mode) {
    AppColorMode.LIGHT -> FeaturePalette(
        background = Color(0xFFF4F6FB),
        card = Color(0xFFFFFFFF),
        cardBorder = mood.primaryAccent.copy(alpha = 0.25f),
        accent = mood.primaryAccent,
        primaryButton = mood.primaryAccent,
        iconBadge = mood.primaryAccent.copy(alpha = 0.14f),
        textPrimary = Color(0xFF0F172A),
        textSecondary = Color(0xFF475569),
        danger = Color(0xFFDC2626),
        isLight = true
    )
    AppColorMode.AMOLED -> FeaturePalette(
        background = Color.Black,
        card = Color(0xFF0A0D14),
        cardBorder = mood.primaryAccent.copy(alpha = 0.30f),
        accent = mood.secondaryAccent,
        primaryButton = mood.primaryAccent,
        iconBadge = mood.coreNebulaColor,
        textPrimary = Color(0xFFE2E8F0),
        textSecondary = Color(0xFF94A3B8),
        danger = Color(0xFFF87171),
        isLight = false
    )
    AppColorMode.DARK -> FeaturePalette(
        background = Color(0xFF0B0F1A),
        card = Color(0xFF141A2A),
        cardBorder = mood.primaryAccent.copy(alpha = 0.28f),
        accent = mood.secondaryAccent,
        primaryButton = mood.primaryAccent,
        iconBadge = mood.coreNebulaColor,
        textPrimary = Color(0xFFE2E8F0),
        textSecondary = Color(0xFF94A3B8),
        danger = Color(0xFFF87171),
        isLight = false
    )
}

internal val LocalFeaturePalette = staticCompositionLocalOf {
    featurePaletteFor(BlobMoodTheme.COSMIC_NEBULA, AppColorMode.DARK)
}

internal val Background: Color @Composable get() = LocalFeaturePalette.current.background
internal val Card: Color @Composable get() = LocalFeaturePalette.current.card
internal val CardBorder: Color @Composable get() = LocalFeaturePalette.current.cardBorder
internal val Accent: Color @Composable get() = LocalFeaturePalette.current.accent
internal val PrimaryButtonBg: Color @Composable get() = LocalFeaturePalette.current.primaryButton
internal val IconBadgeBg: Color @Composable get() = LocalFeaturePalette.current.iconBadge
internal val TextPrimary: Color @Composable get() = LocalFeaturePalette.current.textPrimary
internal val TextSecondary: Color @Composable get() = LocalFeaturePalette.current.textSecondary
internal val Danger: Color @Composable get() = LocalFeaturePalette.current.danger

@Composable
private fun TopBar(title: String, onBack: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier.size(44.dp).clickable(onClick = onBack),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = TextPrimary)
        }
        Text(title, color = TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
internal fun FeatureCard(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(Card, RoundedCornerShape(18.dp))
            .border(1.dp, CardBorder, RoundedCornerShape(18.dp))
            .let { if (onClick != null) it.clickable(onClick = onClick) else it }
            .padding(16.dp),
        content = content
    )
}

@Composable
internal fun SectionText(text: String, modifier: Modifier = Modifier) {
    Text(text, color = TextSecondary, fontSize = 13.sp, lineHeight = 18.sp, modifier = modifier)
}

/**
 * A dialog with something to type in. It makes room for the keyboard, so Save and Cancel stay visible; [text]
 * has to scroll when it can get long.
 */
@Composable
internal fun EditorDialog(
    onDismissRequest: () -> Unit,
    title: @Composable () -> Unit,
    text: @Composable () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null
) = AlertDialog(
    onDismissRequest = onDismissRequest,
    modifier = Modifier.imePadding(),
    containerColor = Card,
    title = title,
    text = text,
    confirmButton = confirmButton,
    dismissButton = dismissButton,
    properties = DialogProperties(decorFitsSystemWindows = false)
)

@Composable
internal fun FieldColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = TextPrimary,
    unfocusedTextColor = TextPrimary,
    focusedBorderColor = Accent,
    unfocusedBorderColor = CardBorder,
    focusedLabelColor = Accent,
    unfocusedLabelColor = TextSecondary,
    cursorColor = Accent
)

@Composable
internal fun PrimaryButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        colors = ButtonDefaults.buttonColors(containerColor = PrimaryButtonBg, contentColor = Color.White)
    ) { Text(text) }
}

@Composable
internal fun SecondaryButton(text: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, enabled = enabled, modifier = modifier) { Text(text, color = if (enabled) TextPrimary else TextSecondary) }
}

internal fun copyToClipboard(context: Context, text: String) {
    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Fossistant", text))
}

// ---- Hub ---------------------------------------------------------------------------------------------------

private data class HubEntry(val screen: ToolScreen, val icon: ImageVector, val description: String)

@Composable
private fun HubScreen(onOpen: (ToolScreen) -> Unit) {
    val entries = listOf(
        HubEntry(ToolScreen.INTERPRETER, Icons.Default.Translate, "Two people, two languages: speak and hear each other translated."),
        HubEntry(ToolScreen.RECORDER, Icons.Default.Mic, "Record a meeting or lecture. Transcribed, playable, and summarized on your phone."),
        HubEntry(ToolScreen.NOTES, Icons.Default.Description, "Offline notes and interactive checklists saved privately on your phone."),
        HubEntry(ToolScreen.REMINDERS, Icons.Default.Notifications, "Rings at a time you choose, once or repeating, with Done and Snooze."),
        HubEntry(ToolScreen.TASKS, Icons.Default.Schedule, "Morning brief, notification triage, and requests that run on a schedule."),
        HubEntry(ToolScreen.RESEARCH, Icons.Default.Search, "Searches several sources, reads them and writes a cited report."),
        HubEntry(ToolScreen.SKILLS, Icons.Default.AutoAwesome, "Saved instructions that kick in when you say a phrase."),
        HubEntry(ToolScreen.PROJECTS, Icons.Default.Folder, "Chats with their own instructions and files."),
        HubEntry(ToolScreen.CONNECTORS, Icons.Default.Cable, "Add tools from your own MCP servers, like Home Assistant."),
        HubEntry(ToolScreen.HEALTH, Icons.Default.Favorite, "Steps, sleep and heart rate from Health Connect."),
        HubEntry(ToolScreen.WRITING, Icons.Default.EditNote, "Proofread, rewrite or translate selected text in any app.")
    )
    LazyColumn(
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        items(entries) { entry ->
            FeatureCard(onClick = { onOpen(entry.screen) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier.size(40.dp).background(IconBadgeBg, RoundedCornerShape(12.dp)),
                        contentAlignment = Alignment.Center
                    ) { Icon(entry.icon, contentDescription = null, tint = Accent) }
                    Spacer(Modifier.size(14.dp))
                    Column {
                        Text(entry.screen.title, color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(2.dp))
                        SectionText(entry.description)
                    }
                }
            }
        }
    }
}

// ---- Deep Research -----------------------------------------------------------------------------------------

@Composable
private fun ResearchScreen(onStart: (String) -> Unit) {
    var question by rememberSaveable { mutableStateOf("") }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionText(
            "Fossistant plans a few searches, reads the best pages one by one, takes notes, and writes a report with " +
                "numbered sources and follow-up questions. It takes a few minutes on the phone. You can also type " +
                "\"research: your question\" in any chat."
        )
        OutlinedTextField(
            value = question,
            onValueChange = { question = it },
            label = { Text("What should I research?") },
            minLines = 3,
            colors = FieldColors(),
            modifier = Modifier.fillMaxWidth()
        )
        PrimaryButton("Start research", Modifier.fillMaxWidth(), enabled = question.isNotBlank()) { onStart(question.trim()) }
        SectionText("Reports can be saved as PDF from the chat.")
    }
}

// ---- Health ------------------------------------------------------------------------------------------------

@Composable
private fun HealthScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var granted by remember { mutableStateOf(HealthData.hasPermissions(context)) }
    var summary by remember { mutableStateOf("") }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        granted = HealthData.hasPermissions(context)
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        FeatureCard {
            Text("How Fossistant uses health data", color = TextPrimary, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            SectionText(
                "Fossistant reads your steps, sleep and heart rate from Health Connect only when you ask about them " +
                    "(\"how did I sleep?\", \"how many steps today?\") or in your morning brief. It never writes " +
                    "health data, and nothing leaves your phone: the answer is made by the on-device model."
            )
        }
        when {
            !HealthData.isSupported -> SectionText("Health Connect is built into Android 14 and newer. This phone runs an older version.")
            !granted -> PrimaryButton("Allow access in Health Connect", Modifier.fillMaxWidth()) { launcher.launch(HealthData.PERMISSIONS) }
            else -> {
                PrimaryButton("Show today's summary", Modifier.fillMaxWidth()) {
                    scope.launch { summary = HealthData.summary(context).summary }
                }
                if (summary.isNotBlank()) FeatureCard { Text(summary, color = TextPrimary) }
            }
        }
    }
}

// ---- Writing tools -----------------------------------------------------------------------------------------

@Composable
private fun WritingScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by rememberSaveable { mutableStateOf("") }
    var result by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionText(
            "In any app, select text and pick Fossistant from the menu (or share text to it). You can proofread, " +
                "rewrite, shorten, summarize, translate or draft a reply, and in text fields replace the selection " +
                "with the result. Try it here:"
        )
        OutlinedTextField(
            value = text,
            onValueChange = { text = it },
            label = { Text("Your text") },
            minLines = 4,
            colors = FieldColors(),
            modifier = Modifier.fillMaxWidth()
        )
        WritingActionButtons(enabled = text.isNotBlank() && !busy) { action ->
            busy = true
            result = "Working…"
            scope.launch {
                result = WritingTools.run(action, text) ?: "Couldn't do that: ${FossistantApp.instance?.gemmaEngine?.lastEngineError ?: "model unavailable"}"
                busy = false
            }
        }
        if (result.isNotBlank()) {
            FeatureCard {
                Text(result, color = TextPrimary)
                Spacer(Modifier.height(8.dp))
                SecondaryButton("Copy", enabled = !busy) { copyToClipboard(context, result) }
            }
        }
    }
}

/** The writing actions as a wrapping row of buttons; shared with the text-selection popup. */
@Composable
fun WritingActionButtons(enabled: Boolean, onAction: (WritingTools.Action) -> Unit) {
    val actions = WritingTools.actions
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        actions.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                row.forEach { action ->
                    Button(
                        onClick = { onAction(action) },
                        enabled = enabled,
                        modifier = Modifier.weight(1f).heightIn(min = 40.dp),
                        contentPadding = PaddingValues(horizontal = 4.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = PrimaryButtonBg, contentColor = Color.White)
                    ) { Text(action.label, fontSize = 12.sp, maxLines = 1) }
                }
                repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}
