package org.fossistant.assistant.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.fossistant.assistant.engine.FastMultilingualTtsEngine
import org.fossistant.assistant.model.AiCharacterPersona
import org.fossistant.assistant.model.BlobMoodTheme
import org.fossistant.assistant.model.FastTtsVoiceProfile
import org.fossistant.assistant.model.HardwareInferenceBackend
import org.fossistant.assistant.model.MemoryFact
import org.fossistant.assistant.engine.ModelDownloadManager
import org.fossistant.assistant.model.PrimaryLlmModel
import org.fossistant.assistant.model.ResponseLengthPreference
import org.fossistant.assistant.model.SupportedLanguage
import org.fossistant.assistant.model.WhisperModelChoice

/**
 * Dedicated Voice Profiles Submenu:
 * Lets the user browse all supported languages, select Fast TTS styles, and preview voices.
 */
@Composable
internal fun VoiceProfilesDialog(
    selectedLanguage: SupportedLanguage,
    selectedProfile: FastTtsVoiceProfile,
    onSelectLanguage: (SupportedLanguage) -> Unit,
    onSelectProfile: (FastTtsVoiceProfile) -> Unit,
    onPreviewVoice: () -> Unit,
    onDismiss: () -> Unit
) {
    val voicesForLang = FastMultilingualTtsEngine.profilesForLanguage(selectedLanguage)

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF101420),
        title = {
            Text("Language & Voice", color = Color.White, fontWeight = FontWeight.Bold)
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Language (${SupportedLanguage.entries.size - 1} languages; Automatic detects what you speak):",
                    color = Color(0xFF94A3B8),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
                var languageQuery by remember { mutableStateOf("") }
                OutlinedTextField(
                    value = languageQuery,
                    onValueChange = { languageQuery = it },
                    placeholder = { Text("Search languages") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                val visibleLanguages = SupportedLanguage.entries.filter {
                    languageQuery.isBlank() || it.displayName.contains(languageQuery, ignoreCase = true)
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(190.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xFF161B26))
                        .verticalScroll(rememberScrollState())
                ) {
                    visibleLanguages.forEach { lang ->
                        val isSelected = lang == selectedLanguage
                        Text(
                            text = lang.displayName,
                            color = if (isSelected) Color(0xFF5EEAD4) else Color.White,
                            fontSize = 13.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(if (isSelected) Color(0xFF312E81) else Color.Transparent)
                                .clickable { onSelectLanguage(lang) }
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Voice style for ${selectedLanguage.displayName}:",
                    color = Color(0xFF94A3B8),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )

                voicesForLang.forEach { profile ->
                    val isCurrent = profile.id == selectedProfile.id
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(if (isCurrent) Color(0xFF1E1B4B) else Color(0xFF161B26))
                            .border(
                                1.dp,
                                if (isCurrent) Color(0xFF5EEAD4) else Color(0xFF263042),
                                RoundedCornerShape(14.dp)
                            )
                            .clickable { onSelectProfile(profile) }
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(profile.name, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            Text(
                                "${profile.styleDescription} • ${profile.speechRate}x speed",
                                color = Color(0xFF94A3B8),
                                fontSize = 11.sp
                            )
                        }
                        if (isCurrent) {
                            Text("Active", color = Color(0xFF5EEAD4), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                TextButton(onClick = onPreviewVoice) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.VolumeUp,
                        contentDescription = null,
                        tint = Color(0xFF5EEAD4),
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Test Selected Fast Voice", color = Color(0xFF5EEAD4))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Done", color = Color(0xFFA78BFA))
            }
        }
    )
}

/**
 * Dedicated Wake Word ("Voice Trigger") Submenu in Settings.
 */
@Composable
internal fun WakeWordSettingsDialog(
    voiceTriggerEnabled: Boolean,
    wakeWordPhrase: String,
    wakeWordSensitivity: Float,
    wakeWordScreenOnOnly: Boolean,
    liveMicRmsDb: Float,
    isListeningTest: Boolean,
    moodTheme: BlobMoodTheme,
    onToggleEnabled: (Boolean) -> Unit,
    onToggleScreenOnOnly: (Boolean) -> Unit,
    onUpdateConfig: (String, Float) -> Unit,
    onTestMic: () -> Unit,
    onDismiss: () -> Unit
) {
    var phraseInput by remember(wakeWordPhrase) { mutableStateOf(wakeWordPhrase) }
    var sensitivityInput by remember(wakeWordSensitivity) { mutableFloatStateOf(wakeWordSensitivity) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF101420),
        title = {
            Text("Voice Trigger (Wake Word Setup)", color = Color.White, fontWeight = FontWeight.Bold)
        },
        text = {
            Column(
                modifier = Modifier
                    .height(430.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "When Voice Trigger is enabled, Fossistant listens locally on-device for your wake phrase using Whisper Multilingual without sending audio to the cloud. When detected, it vibrates and opens the Assistant Popup in live voice mode.",
                    color = Color(0xFFCBD5E1),
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Enable Hands-Free Wake Word",
                        color = Color.White,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Switch(
                        checked = voiceTriggerEnabled,
                        onCheckedChange = onToggleEnabled
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = "Only while screen is on",
                            color = Color.White,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "Saves battery and prevents pocket triggers when the screen is off.",
                            color = Color(0xFF94A3B8),
                            fontSize = 11.sp
                        )
                    }
                    Switch(
                        checked = wakeWordScreenOnOnly,
                        onCheckedChange = onToggleScreenOnOnly
                    )
                }

                Text(
                    text = "1. Wake Word Phrase:",
                    color = moodTheme.secondaryAccent,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
                OutlinedTextField(
                    value = phraseInput,
                    onValueChange = {
                        phraseInput = it
                        onUpdateConfig(it, sensitivityInput)
                    },
                    placeholder = { Text("e.g. Hey Fossistant", fontSize = 12.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                // Preset Wake Phrase Chips
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf("Hey Fossistant", "Hey Assistant", "OK Fossistant", "Hey Jarvis", "Computer").forEach { preset ->
                        val isSelected = phraseInput.equals(preset, ignoreCase = true)
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (isSelected) moodTheme.coreNebulaColor else Color(0xFF1E293B))
                                .border(
                                    1.dp,
                                    if (isSelected) moodTheme.secondaryAccent else Color(0xFF334155),
                                    RoundedCornerShape(12.dp)
                                )
                                .clickable {
                                    phraseInput = preset
                                    onUpdateConfig(preset, sensitivityInput)
                                }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text(preset, color = Color.White, fontSize = 11.sp)
                        }
                    }
                }

                Text(
                    text = "2. Detection Sensitivity: ${(sensitivityInput * 100).toInt()}%",
                    color = moodTheme.secondaryAccent,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Slider(
                    value = sensitivityInput,
                    onValueChange = {
                        sensitivityInput = it
                        onUpdateConfig(phraseInput, it)
                    },
                    valueRange = 0.15f..0.95f
                )
                Text(
                    text = "Higher sensitivity triggers more easily in quiet rooms; lower sensitivity reduces false triggers in noisy environments.",
                    color = Color(0xFF94A3B8),
                    fontSize = 11.sp
                )

                // Live Microphone Level Meter
                Text(
                    text = "3. Live Microphone Signal (${liveMicRmsDb.toInt()} dB):",
                    color = moodTheme.secondaryAccent,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
                LinearProgressIndicator(
                    progress = { (liveMicRmsDb / 85f).coerceIn(0f, 1f) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(10.dp)
                        .clip(RoundedCornerShape(5.dp)),
                    color = moodTheme.secondaryAccent,
                    trackColor = Color(0xFF1E293B)
                )

                TextButton(onClick = onTestMic) {
                    Icon(
                        imageVector = if (isListeningTest) Icons.Default.MicOff else Icons.Default.Mic,
                        contentDescription = null,
                        tint = moodTheme.secondaryAccent,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (isListeningTest) "Stop Microphone Test" else "Test Wake Phrase with Whisper Mic Now",
                        color = moodTheme.secondaryAccent
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onUpdateConfig(phraseInput, sensitivityInput)
                    onDismiss()
                }
            ) {
                Text("Save & Close", color = moodTheme.primaryAccent, fontWeight = FontWeight.Bold)
            }
        }
    )
}

/**
 * Dedicated Personality & AI Name Submenu in Settings.
 */
@Composable
internal fun PersonalityAndIdentityDialog(
    aiName: String,
    characterPersona: AiCharacterPersona,
    customInstructions: String,
    responseLength: ResponseLengthPreference,
    moodTheme: BlobMoodTheme,
    onSave: (String, AiCharacterPersona, String, ResponseLengthPreference) -> Unit,
    onDismiss: () -> Unit
) {
    var nameInput by remember(aiName) { mutableStateOf(aiName) }
    var selectedPersona by remember(characterPersona) { mutableStateOf(characterPersona) }
    var customInput by remember(customInstructions) { mutableStateOf(customInstructions) }
    var selectedLength by remember(responseLength) { mutableStateOf(responseLength) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF101420),
        title = {
            Text("Personality & AI Name", color = Color.White, fontWeight = FontWeight.Bold)
        },
        text = {
            Column(
                modifier = Modifier
                    .height(430.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "1. AI Name (Updates App Name & Assistant Identity):",
                    color = moodTheme.secondaryAccent,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
                OutlinedTextField(
                    value = nameInput,
                    onValueChange = {
                        nameInput = it
                        onSave(it, selectedPersona, customInput, selectedLength)
                    },
                    placeholder = { Text("e.g. Fossistant, Nova, Jarvis, Aria", fontSize = 12.sp) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Text(
                    text = "2. AI Character Persona:",
                    color = moodTheme.secondaryAccent,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
                AiCharacterPersona.entries.forEach { persona ->
                    val isSelected = persona == selectedPersona
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (isSelected) moodTheme.coreNebulaColor else Color(0xFF161B26))
                            .border(
                                1.dp,
                                if (isSelected) moodTheme.primaryAccent else Color(0xFF263042),
                                RoundedCornerShape(12.dp)
                            )
                            .clickable {
                                selectedPersona = persona
                                onSave(nameInput, persona, customInput, selectedLength)
                            }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(persona.displayName, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            Text(persona.systemTraitInstruction, color = Color(0xFF94A3B8), fontSize = 11.sp)
                        }
                        if (isSelected) {
                            Text("✓", color = moodTheme.primaryAccent, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                Text(
                    text = "3. Custom Personality Instructions:",
                    color = moodTheme.secondaryAccent,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
                OutlinedTextField(
                    value = customInput,
                    onValueChange = {
                        customInput = it
                        onSave(nameInput, selectedPersona, it, selectedLength)
                    },
                    placeholder = {
                        Text(
                            "Optional custom traits (e.g. 'Speak like a sci-fi ship AI and call me Captain')",
                            fontSize = 12.sp
                        )
                    },
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )

                Text(
                    text = "4. Response Length:",
                    color = moodTheme.secondaryAccent,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ResponseLengthPreference.entries.forEach { pref ->
                        val isSelected = pref == selectedLength
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (isSelected) moodTheme.coreNebulaColor else Color(0xFF161B26))
                                .border(
                                    1.dp,
                                    if (isSelected) moodTheme.secondaryAccent else Color(0xFF263042),
                                    RoundedCornerShape(12.dp)
                                )
                                .clickable {
                                    selectedLength = pref
                                    onSave(nameInput, selectedPersona, customInput, pref)
                                }
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = pref.name.lowercase().replaceFirstChar { it.uppercase() },
                                color = Color.White,
                                fontSize = 12.sp
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(nameInput, selectedPersona, customInput, selectedLength)
                    onDismiss()
                }
            ) {
                Text("Save", color = moodTheme.primaryAccent, fontWeight = FontWeight.Bold)
            }
        }
    )
}

/**
 * Dialog for customizing Blob Color, Whole-App Mood & Dynamic Home-Screen App Icon.
 */
@Composable
internal fun CustomizationDialog(
    moodTheme: BlobMoodTheme,
    colorMode: org.fossistant.assistant.model.AppColorMode = org.fossistant.assistant.model.AppColorMode.DARK,
    syncLauncherIcon: Boolean = false,
    characterPersona: AiCharacterPersona,
    responseLength: ResponseLengthPreference,
    onSelectMoodTheme: (BlobMoodTheme) -> Unit,
    onSelectColorMode: (org.fossistant.assistant.model.AppColorMode) -> Unit = {},
    onToggleSyncLauncherIcon: (Boolean) -> Unit = {},
    onSelectPersona: (AiCharacterPersona) -> Unit,
    onSelectResponseLength: (ResponseLengthPreference) -> Unit,
    onPreviewOverlayShortcut: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF101420),
        title = {
            Text("Appearance & Mood Style", color = Color.White, fontWeight = FontWeight.Bold)
        },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "1. Surface Brightness Mode:",
                    color = moodTheme.secondaryAccent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    org.fossistant.assistant.model.AppColorMode.entries.forEach { mode ->
                        val active = mode == colorMode
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (active) moodTheme.primaryAccent.copy(alpha = 0.25f) else Color(0xFF161B26))
                                .border(1.dp, if (active) moodTheme.secondaryAccent else Color(0xFF263042), RoundedCornerShape(10.dp))
                                .clickable { onSelectColorMode(mode) }
                                .padding(horizontal = 6.dp, vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = mode.displayName.substringBefore(' '),
                                color = Color.White,
                                fontSize = 12.sp,
                                fontWeight = if (active) FontWeight.Bold else FontWeight.Medium
                            )
                        }
                    }
                }

                Text(
                    text = "2. Blob Color & App Mood:",
                    color = moodTheme.secondaryAccent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
                BlobMoodTheme.entries.forEach { theme ->
                    val isSelected = theme == moodTheme
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (isSelected) theme.coreNebulaColor else Color(0xFF161B26))
                            .border(
                                1.2.dp,
                                if (isSelected) theme.secondaryAccent else Color(0xFF263042),
                                RoundedCornerShape(12.dp)
                            )
                            .clickable { onSelectMoodTheme(theme) }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(26.dp)
                                    .clip(CircleShape)
                                    .background(
                                        Brush.linearGradient(
                                            listOf(theme.primaryAccent, theme.secondaryAccent)
                                        )
                                    )
                                    .border(1.dp, Color.White.copy(alpha = 0.7f), CircleShape)
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text(theme.displayName, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                Text(theme.moodSubtitle, color = Color(0xFF94A3B8), fontSize = 11.sp)
                            }
                        }
                        if (isSelected) {
                            Text("✓ Active", color = theme.secondaryAccent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text("Sync Launcher Icon", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                        Text(
                            "Match home-screen icon to mood (some launchers reset shortcuts on switch)",
                            color = Color(0xFF94A3B8),
                            fontSize = 11.sp
                        )
                    }
                    Switch(
                        checked = syncLauncherIcon,
                        onCheckedChange = onToggleSyncLauncherIcon
                    )
                }

                TextButton(onClick = onPreviewOverlayShortcut) {
                    Text("Preview Default Assistant Shortcut Popup UI", color = moodTheme.secondaryAccent)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Done", color = moodTheme.primaryAccent)
            }
        }
    )
}

/**
 * Dialog for viewing, adding, and deleting facts in the Persistent On-Device AI Memory System.
 */
@Composable
internal fun MemoryManagerDialog(
    aiMemoryEnabled: Boolean,
    smartRamEvictionEnabled: Boolean,
    facts: List<MemoryFact>,
    onToggleAiMemory: (Boolean) -> Unit,
    onToggleSmartEviction: (Boolean) -> Unit,
    onAddFact: (String) -> Unit,
    onRemoveFact: (String) -> Unit,
    onClearAll: () -> Unit,
    onDismiss: () -> Unit
) {
    var newFactText by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF101420),
        title = {
            Text("On-Device AI Memory System", color = Color.White, fontWeight = FontWeight.Bold)
        },
        text = {
            Column(
                modifier = Modifier.height(380.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Auto-Remember User Facts", color = Color.White, fontSize = 13.sp)
                    Switch(checked = aiMemoryEnabled, onCheckedChange = onToggleAiMemory)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("8GB RAM Smart Eviction", color = Color.White, fontSize = 13.sp)
                    Switch(checked = smartRamEvictionEnabled, onCheckedChange = onToggleSmartEviction)
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedTextField(
                        value = newFactText,
                        onValueChange = { newFactText = it },
                        placeholder = { Text("Add a memory (e.g. I love jazz)", fontSize = 12.sp) },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = {
                            if (newFactText.isNotBlank()) {
                                onAddFact(newFactText)
                                newFactText = ""
                            }
                        }
                    ) {
                        Text("Add", color = Color(0xFF5EEAD4))
                    }
                }

                Text(
                    text = "Stored Memories (${facts.size}):",
                    color = Color(0xFF94A3B8),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )

                if (facts.isEmpty()) {
                    Text(
                        text = "No memories stored yet. Tell Fossistant \"Remember that...\" or \"My name is...\" in chat, or add one above.",
                        color = Color(0xFF64748B),
                        fontSize = 12.sp
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        items(facts, key = { it.id }) { item ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color(0xFF161B26))
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "• ${item.fact}",
                                    color = Color(0xFFE2E8F0),
                                    fontSize = 12.sp,
                                    modifier = Modifier.weight(1f)
                                )
                                Icon(
                                    imageVector = Icons.Default.Delete,
                                    contentDescription = "Delete Memory",
                                    tint = Color(0xFFEF4444),
                                    modifier = Modifier
                                        .size(18.dp)
                                        .clickable { onRemoveFact(item.id) }
                                )
                            }
                        }
                    }
                }
            }
        },
        dismissButton = {
            if (facts.isNotEmpty()) {
                TextButton(onClick = onClearAll) {
                    Text("Clear All", color = Color(0xFFEF4444))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Done", color = Color(0xFFA78BFA))
            }
        }
    )
}

@Composable
internal fun IntegrationsDialog(
    onRequestDefaultAssistantRole: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onOpenNotificationListenerSettings: () -> Unit,
    onRunSampleCapability: (String) -> Unit,
    onOpenHomeAssistant: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF101420),
        title = {
            Text("Assistant APIs & 17+ Capabilities", color = Color.White, fontWeight = FontWeight.Bold)
        },
        text = {
            Column(
                modifier = Modifier.height(340.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                TextButton(onClick = onRequestDefaultAssistantRole) {
                    Text("1. Set as Default Digital Assistant (ROLE_ASSISTANT)", color = Color(0xFF5EEAD4))
                }
                TextButton(onClick = onOpenAccessibilitySettings) {
                    Text("2. Enable Live Screen Sharing (Accessibility)", color = Color(0xFF5EEAD4))
                }
                TextButton(onClick = onOpenNotificationListenerSettings) {
                    Text("3. Enable Notification Reply & MediaSession Access", color = Color(0xFF5EEAD4))
                }
                TextButton(onClick = onOpenHomeAssistant) {
                    Text("4. Home Assistant (smart home control)", color = Color(0xFF5EEAD4))
                }
                Text(
                    text = "Tap any Google Assistant capability below to test:",
                    color = Color(0xFF94A3B8),
                    fontSize = 12.sp
                )
                LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val sampleCommands = listOf(
                        "Play audiobook Dune",
                        "Set a music alarm for 7:30 am playing Jazz",
                        "Show recipe for classic carbonara",
                        "Start stopwatch",
                        "Broadcast to family: Dinner is ready!",
                        "Send an email to alex@example.com saying Let's meet at 3",
                        "Reschedule dentist appointment to tomorrow at 4pm",
                        "Start driving mode to Work",
                        "Schedule a Family Bell",
                        "Meditate for 10 minutes",
                        "Start my running workout",
                        "How did I sleep?",
                        "Video call Mom",
                        "How is my commute to work?",
                        "Check my flight status",
                        "What is John's contact info?",
                        "Make a reservation at Olive Garden"
                    )
                    items(sampleCommands) { cmd ->
                        Text(
                            text = "• \"$cmd\"",
                            color = Color(0xFFE2E8F0),
                            fontSize = 13.sp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onRunSampleCapability(cmd) }
                                .padding(vertical = 4.dp)
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", color = Color(0xFFA78BFA))
            }
        }
    )
}

/**
 * Settings > AI Model: pick the language model. One card per model with what it can do and where it is; a model
 * that isn't on the phone downloads first and is switched to when it's ready.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun AiModelDialog(
    uiState: AssistantUiState,
    isOnPhone: (PrimaryLlmModel) -> Boolean,
    canDelete: (PrimaryLlmModel) -> Boolean,
    missingBytes: (PrimaryLlmModel) -> Long,
    bytesOnPhone: (PrimaryLlmModel) -> Long,
    freeBytes: () -> Long,
    onChoose: (PrimaryLlmModel) -> Unit,
    onPause: () -> Unit,
    onImport: (PrimaryLlmModel) -> Unit,
    onDelete: (PrimaryLlmModel) -> Unit,
    onSetWifiOnly: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val moodTheme = uiState.moodTheme
    val download = uiState.modelDownload
    var confirmDelete by remember { mutableStateOf<PrimaryLlmModel?>(null) }
    var deletions by remember { mutableIntStateOf(0) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF101420),
        title = { Text("AI Model", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp) },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    "Your chat, memory and settings stay the same when you switch.",
                    color = Color(0xFF94A3B8),
                    fontSize = 12.sp
                )
                PrimaryLlmModel.entries.forEach { model ->
                    // Read again when a download changes phase, an import ends or a model was deleted.
                    val importing = uiState.modelImportProgress != null
                    val onPhone = remember(model, download.phase, deletions, importing) { isOnPhone(model) }
                    val deletable = remember(model, download.phase, deletions, importing, uiState.primaryModelChoice) { canDelete(model) }
                    val missing = remember(model, download.phase, deletions, importing) { missingBytes(model) }
                    ModelCard(
                        model = model,
                        moodTheme = moodTheme,
                        selected = model == uiState.primaryModelChoice,
                        status = when {
                            model == uiState.primaryModelChoice && uiState.isGemmaLoadingMemory -> "Loading…"
                            model == uiState.primaryModelChoice && onPhone -> "In use"
                            onPhone -> "On this phone"
                            missing < model.downloadSizeBytes -> "${ModelDownloadManager.formatBytes(missing)} left to download"
                            else -> "${ModelDownloadManager.formatBytes(model.downloadSizeBytes)} download"
                        }
                    ) {
                        if (download.model == model && download.isActive) {
                            ModelDownloadProgress(download, moodTheme, onPause)
                        } else {
                            if (download.model == model && download.phase == ModelDownloadManager.Phase.ERROR) {
                                Text(download.error ?: "Download failed", color = Color(0xFFF87171), fontSize = 12.sp)
                            }
                            // Wraps: "Resume download", "From file" and "Delete" don't fit one line on a narrow phone.
                            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                val busy = download.isActive || uiState.isGemmaLoadingMemory
                                if (!onPhone) {
                                    TextButton(enabled = !busy, onClick = { onChoose(model) }) {
                                        Text(
                                            if (missing < model.downloadSizeBytes) "Resume download" else "Download and use",
                                            color = if (busy) Color(0xFF64748B) else moodTheme.secondaryAccent,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                    TextButton(enabled = !busy, onClick = { onImport(model) }) {
                                        Text("From file", color = Color(0xFF94A3B8))
                                    }
                                } else if (model != uiState.primaryModelChoice) {
                                    TextButton(enabled = !busy, onClick = { onChoose(model) }) {
                                        Text(
                                            "Use this model",
                                            color = if (busy) Color(0xFF64748B) else moodTheme.secondaryAccent,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                                if (deletable) {
                                    TextButton(enabled = !busy, onClick = { confirmDelete = model }) {
                                        Text("Delete", color = Color(0xFFF87171))
                                    }
                                }
                            }
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Download over Wi-Fi only", color = Color.White, fontSize = 13.sp)
                        Text(
                            "${ModelDownloadManager.formatBytes(remember(download.phase, deletions, uiState.modelImportProgress != null) { freeBytes() })} free on this phone",
                            color = Color(0xFF94A3B8),
                            fontSize = 11.sp
                        )
                    }
                    Switch(checked = uiState.downloadOverWifiOnly, onCheckedChange = onSetWifiOnly)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Done", color = moodTheme.secondaryAccent, fontWeight = FontWeight.Bold) }
        }
    )

    confirmDelete?.let { model ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            containerColor = Color(0xFF101420),
            title = { Text("Delete ${model.displayName}?", color = Color.White, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    "This frees ${ModelDownloadManager.formatBytes(remember(model) { bytesOnPhone(model) })}. You can download it again later.",
                    color = Color(0xFFE2E8F0),
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    onDelete(model)
                    deletions++
                    confirmDelete = null
                }) { Text("Delete", color = Color(0xFFF87171)) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancel", color = Color(0xFF94A3B8)) } }
        )
    }
}

/** A language model's card: name, [status], description and what it can do; [actions] go below. */
@Composable
internal fun ModelCard(
    model: PrimaryLlmModel,
    moodTheme: BlobMoodTheme,
    selected: Boolean,
    status: String,
    modifier: Modifier = Modifier,
    actions: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit = {}
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) moodTheme.coreNebulaColor else Color(0xFF161B26))
            .border(1.2.dp, if (selected) moodTheme.secondaryAccent else Color(0xFF263042), RoundedCornerShape(14.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(model.displayName, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Text(status, color = if (selected) moodTheme.secondaryAccent else Color(0xFF94A3B8), fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        }
        Text(model.detailedExplanation, color = Color(0xFFCBD5E1), fontSize = 12.sp, lineHeight = 16.sp)
        Text(
            listOfNotNull(
                "Phone actions",
                "Photos".takeIf { model.supportsVision },
                "Reasoning".takeIf { model.supportsThinking },
                "Voice input".takeIf { model.supportsAudio },
                "Faster replies (MTP)".takeIf { model.hasMtpDrafter }
            ).joinToString("  •  "),
            color = Color(0xFF94A3B8),
            fontSize = 11.sp
        )
        actions()
    }
}

@Composable
private fun ModelDownloadProgress(download: ModelDownloadManager.Progress, moodTheme: BlobMoodTheme, onPause: () -> Unit) {
    val downloading = download.phase == ModelDownloadManager.Phase.DOWNLOADING
    Text(
        when (download.phase) {
            ModelDownloadManager.Phase.WAITING_FOR_WIFI -> "Waiting for Wi-Fi"
            ModelDownloadManager.Phase.VERIFYING -> "Checking ${download.label}"
            ModelDownloadManager.Phase.PREPARING -> "Getting it ready for this phone (once, up to a minute)"
            else -> "${ModelDownloadManager.formatBytes(download.downloadedBytes)} of ${ModelDownloadManager.formatBytes(download.totalBytes)}" +
                if (download.bytesPerSecond > 0) "  •  ${ModelDownloadManager.formatBytes(download.bytesPerSecond)}/s" else ""
        },
        color = Color(0xFFE2E8F0),
        fontSize = 12.sp
    )
    if (downloading) {
        LinearProgressIndicator(progress = { download.fraction }, modifier = Modifier.fillMaxWidth(), color = moodTheme.secondaryAccent)
    } else {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = moodTheme.secondaryAccent)
    }
    if (downloading || download.phase == ModelDownloadManager.Phase.WAITING_FOR_WIFI) {
        TextButton(onClick = onPause) { Text("Pause", color = Color(0xFF94A3B8)) }
    }
}

/** Explains how to get an imported model onto the phone and opens the file picker. */
@Composable
internal fun ModelImportDialog(
    model: PrimaryLlmModel,
    onChooseFile: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF101420),
        title = { Text("Import ${model.displayName}", color = Color.White, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Already have ${model.filename} (${ModelDownloadManager.formatBytes(model.downloadSizeBytes)})? Copy it to " +
                        "the phone, for example into Downloads, and choose it here. It's kept across every app update.",
                    color = Color(0xFFE2E8F0),
                    fontSize = 13.sp
                )
                if (model.sourceUrl.isNotBlank()) Text("Source: ${model.sourceUrl}", color = Color(0xFF94A3B8), fontSize = 12.sp)
                Text(
                    "Or push it with adb to /sdcard/Android/data/org.fossistant.assistant/files/models/",
                    color = Color(0xFF94A3B8),
                    fontSize = 12.sp
                )
            }
        },
        confirmButton = { TextButton(onClick = onChooseFile) { Text("Choose file", color = Color(0xFFA78BFA)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel", color = Color(0xFF94A3B8)) } }
    )
}

/**
 * Home Assistant connection settings: server address and a long-lived access token.
 */
@Composable
internal fun HomeAssistantDialog(
    initialUrl: String,
    initialToken: String,
    onTest: suspend (url: String, token: String) -> String,
    onSave: (url: String, token: String) -> Unit,
    onDismiss: () -> Unit
) {
    var url by remember { mutableStateOf(initialUrl) }
    var token by remember { mutableStateOf(initialToken) }
    var status by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF101420),
        title = { Text("Home Assistant", color = Color.White, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Lets the assistant control your lights, switches, thermostats, blinds, locks and scenes. " +
                        "Create a token in Home Assistant under Profile > Security > Long-lived access tokens.",
                    color = Color(0xFF94A3B8),
                    fontSize = 12.sp
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it; status = null },
                    label = { Text("Server address") },
                    placeholder = { Text("http://192.168.1.10:8123") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = token,
                    onValueChange = { token = it; status = null },
                    label = { Text("Long-lived access token") },
                    singleLine = true,
                    visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                status?.let { Text(it, color = Color(0xFFE2E8F0), fontSize = 13.sp) }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(url, token) }) { Text("Save", color = Color(0xFFA78BFA)) }
        },
        dismissButton = {
            Row {
                TextButton(
                    enabled = !testing && url.isNotBlank() && token.isNotBlank(),
                    onClick = {
                        testing = true
                        scope.launch {
                            status = onTest(url, token)
                            testing = false
                        }
                    }
                ) { Text(if (testing) "Testing…" else "Test connection", color = Color(0xFF5EEAD4)) }
                TextButton(onClick = onDismiss) { Text("Cancel", color = Color(0xFF94A3B8)) }
            }
        }
    )
}

@Composable
internal fun HardwareAccelerationDialog(
    currentPrimaryBackend: HardwareInferenceBackend,
    primaryModelDisplayName: String,
    currentWhisperBackend: HardwareInferenceBackend,
    currentWhisperModel: WhisperModelChoice,
    whisperLatencyMs: Long,
    temperature: Float = 0.7f,
    maxContextTokensCap: Int = 0,
    autoUnloadDelaySec: Int = 120,
    moodTheme: BlobMoodTheme,
    onSelectPrimaryBackend: (HardwareInferenceBackend) -> Unit,
    onSelectWhisperBackend: (HardwareInferenceBackend) -> Unit,
    onSelectWhisperModel: (WhisperModelChoice) -> Unit,
    onChangeTemperature: (Float) -> Unit = {},
    onSelectMaxContextCap: (Int) -> Unit = {},
    onSelectAutoUnloadDelay: (Int) -> Unit = {},
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF101420),
        title = {
            Text(
                text = "⚡ Hardware Acceleration",
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .height(480.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0x2210B981))
                        .border(1.dp, Color(0x5510B981), RoundedCornerShape(12.dp))
                        .padding(10.dp)
                ) {
                    Text(
                        text = "GPU offload uses Vulkan / OpenCL compute shaders with automatic CPU SIMD fallback. Optional NPU acceleration targets Android NNAPI & Tensor TPU.",
                        color = Color(0xFFE2E8F0),
                        fontSize = 11.sp,
                        lineHeight = 15.sp
                    )
                }

                Text(
                    text = "1. Primary AI Model ($primaryModelDisplayName):",
                    color = moodTheme.secondaryAccent,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold
                )

                HardwareInferenceBackend.entries.forEach { backend ->
                    val isSelected = backend == currentPrimaryBackend
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (isSelected) moodTheme.coreNebulaColor else Color(0xFF161B26))
                            .border(
                                1.2.dp,
                                if (isSelected) moodTheme.secondaryAccent else Color(0xFF263042),
                                RoundedCornerShape(12.dp)
                            )
                            .clickable { onSelectPrimaryBackend(backend) }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = backend.displayName,
                                color = if (isSelected) Color.White else Color(0xFFCBD5E1),
                                fontSize = 12.5.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                            )
                            Text(
                                text = backend.subtitle,
                                color = Color(0xFF94A3B8),
                                fontSize = 10.sp
                            )
                        }
                        if (isSelected) {
                            Text(
                                text = "ACTIVE",
                                color = moodTheme.secondaryAccent,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))

                Text(
                    text = "2. Whisper Multilingual STT:",
                    color = moodTheme.secondaryAccent,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold
                )

                WhisperModelChoice.entries.forEach { model ->
                    val isSelected = model == currentWhisperModel
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (isSelected) moodTheme.coreNebulaColor else Color(0xFF161B26))
                            .border(
                                1.2.dp,
                                if (isSelected) moodTheme.secondaryAccent else Color(0xFF263042),
                                RoundedCornerShape(12.dp)
                            )
                            .clickable { onSelectWhisperModel(model) }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = model.displayName,
                                color = if (isSelected) Color.White else Color(0xFFCBD5E1),
                                fontSize = 12.5.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                            )
                            Text(
                                text = model.shortDescription,
                                color = Color(0xFF94A3B8),
                                fontSize = 10.sp
                            )
                        }
                        if (isSelected) {
                            Text(
                                text = "ACTIVE",
                                color = moodTheme.secondaryAccent,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                Text(
                    text = "Whisper runs on:",
                    color = Color(0xFF94A3B8),
                    fontSize = 11.sp
                )

                HardwareInferenceBackend.entries.forEach { backend ->
                    val isSelected = backend == currentWhisperBackend
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (isSelected) moodTheme.coreNebulaColor else Color(0xFF161B26))
                            .border(
                                1.2.dp,
                                if (isSelected) moodTheme.secondaryAccent else Color(0xFF263042),
                                RoundedCornerShape(12.dp)
                            )
                            .clickable { onSelectWhisperBackend(backend) }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = backend.displayName,
                                color = if (isSelected) Color.White else Color(0xFFCBD5E1),
                                fontSize = 12.5.sp,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                            )
                            Text(
                                text = backend.subtitle,
                                color = Color(0xFF94A3B8),
                                fontSize = 10.sp
                            )
                        }
                        if (isSelected) {
                            Text(
                                text = "ACTIVE",
                                color = moodTheme.secondaryAccent,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))

                Text(
                    text = "3. Live Hardware Telemetry:",
                    color = moodTheme.secondaryAccent,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF0F1522))
                        .border(1.dp, Color(0xFF1E293B), RoundedCornerShape(12.dp))
                        .padding(10.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Whisper STT Latency:", color = Color(0xFF94A3B8), fontSize = 11.sp)
                            Text(
                                text = if (whisperLatencyMs > 0) "${whisperLatencyMs}ms (⚡ Hardware Accelerated)" else "Standby (75MB in RAM)",
                                color = if (whisperLatencyMs > 0) Color(0xFF10B981) else Color(0xFFCBD5E1),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Compute Acceleration:", color = Color(0xFF94A3B8), fontSize = 11.sp)
                            Text("Vulkan / OpenCL / NNAPI", color = Color(0xFF38BDF8), fontSize = 11.sp)
                        }
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))

                Text(
                    text = "4. Advanced Inference Controls:",
                    color = moodTheme.secondaryAccent,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold
                )
                var sliderTemp by remember(temperature) { mutableFloatStateOf(temperature) }
                val tempStyle = when {
                    sliderTemp < 0.45f -> "Precise"
                    sliderTemp < 0.9f -> "Balanced"
                    else -> "Creative"
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF0F1522))
                        .border(1.dp, Color(0xFF1E293B), RoundedCornerShape(12.dp))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Sampling Temperature", color = Color(0xFFCBD5E1), fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                        Text("${"%.1f".format(java.util.Locale.US, sliderTemp)} • $tempStyle", color = moodTheme.secondaryAccent, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Slider(
                        value = sliderTemp,
                        onValueChange = { sliderTemp = (it * 10f).toInt() / 10f },
                        onValueChangeFinished = { onChangeTemperature(sliderTemp) },
                        valueRange = 0.1f..1.4f
                    )

                    Text("Max Context Window", color = Color(0xFFCBD5E1), fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(0 to "Auto", 8192 to "8K", 16384 to "16K", 32768 to "32K").forEach { (cap, label) ->
                            val active = maxContextTokensCap == cap
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (active) moodTheme.primaryAccent.copy(alpha = 0.28f) else Color(0xFF161B26))
                                    .border(1.dp, if (active) moodTheme.secondaryAccent else Color(0xFF263042), RoundedCornerShape(8.dp))
                                    .clickable { onSelectMaxContextCap(cap) }
                                    .padding(vertical = 7.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(label, color = Color.White, fontSize = 11.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Normal)
                            }
                        }
                    }

                    Text("Background RAM Unload", color = Color(0xFFCBD5E1), fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(60 to "1 min", 120 to "2 min", 300 to "5 min", 0 to "Off").forEach { (sec, label) ->
                            val active = autoUnloadDelaySec == sec
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (active) moodTheme.primaryAccent.copy(alpha = 0.28f) else Color(0xFF161B26))
                                    .border(1.dp, if (active) moodTheme.secondaryAccent else Color(0xFF263042), RoundedCornerShape(8.dp))
                                    .clickable { onSelectAutoUnloadDelay(sec) }
                                    .padding(vertical = 7.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(label, color = Color.White, fontSize = 11.sp, fontWeight = if (active) FontWeight.Bold else FontWeight.Normal)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", color = moodTheme.secondaryAccent, fontWeight = FontWeight.Bold)
            }
        }
    )
}

@Composable
internal fun StorageManagerDialog(
    moodTheme: BlobMoodTheme,
    onDismiss: () -> Unit
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    var summary by remember { mutableStateOf<org.fossistant.assistant.util.StorageSummary?>(null) }
    var lastMessage by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        summary = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            org.fossistant.assistant.util.StorageManager.inspect(context)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF101420),
        title = {
            Column {
                Text("Storage & Models", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                summary?.let {
                    Text(
                        "Total used: ${org.fossistant.assistant.util.StorageManager.formatBytes(it.totalBytes)}",
                        color = moodTheme.secondaryAccent,
                        fontSize = 12.sp
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                lastMessage?.let { msg ->
                    Text(msg, color = Color(0xFF10B981), fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
                val current = summary
                if (current == null) {
                    Text("Calculating storage usage…", color = Color(0xFF94A3B8), fontSize = 13.sp)
                } else {
                    current.items.forEach { item ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color(0xFF161B26))
                                .border(1.dp, Color(0xFF263042), RoundedCornerShape(12.dp))
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(item.title, color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                                Text(item.subtitle, color = Color(0xFF94A3B8), fontSize = 10.5.sp)
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    org.fossistant.assistant.util.StorageManager.formatBytes(item.bytes),
                                    color = moodTheme.secondaryAccent,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            if (item.canDelete) {
                                TextButton(onClick = {
                                    scope.launch {
                                        val freed = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                            org.fossistant.assistant.util.StorageManager.clearItem(context, item.id)
                                        }
                                        summary = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                            org.fossistant.assistant.util.StorageManager.inspect(context)
                                        }
                                        lastMessage = "Freed ${org.fossistant.assistant.util.StorageManager.formatBytes(freed)}"
                                    }
                                }) {
                                    Text("Clear", color = Color(0xFFF87171), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Done", color = moodTheme.secondaryAccent, fontWeight = FontWeight.Bold)
            }
        }
    )
}

@Composable
internal fun ModelContextInspectorDialog(
    uiState: AssistantUiState,
    onUnloadModel: () -> Unit,
    onCompressContext: () -> Unit,
    onSwitchModel: () -> Unit,
    onOpenHardwareSettings: () -> Unit,
    onDismiss: () -> Unit
) {
    val moodTheme = uiState.moodTheme
    val maxTokens = uiState.contextMaxTokens.coerceAtLeast(1)
    val usedTokens = uiState.contextUsedTokens.coerceAtLeast(0)
    val fillFraction = (usedTokens.toFloat() / maxTokens.toFloat()).coerceIn(0f, 1f)
    val statusText = when {
        uiState.errorMessage != null -> "Error"
        uiState.isGemmaLoadingMemory -> uiState.gemmaMemoryStatus
        uiState.isGemmaLoadedInRam -> if (uiState.isLlmOnCpu) "Loaded (CPU)" else "Loaded (GPU)"
        else -> "Standby"
    }
    val jvmUsedMb = remember(uiState.isGemmaLoadedInRam, uiState.messages.size) {
        val rt = Runtime.getRuntime()
        ((rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L)).toInt()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF101420),
        title = {
            Text(uiState.primaryModelDisplayName, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF161B26))
                        .border(1.dp, Color(0xFF263042), RoundedCornerShape(12.dp))
                        .padding(12.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("State", color = Color(0xFF94A3B8), fontSize = 12.sp)
                            Text(statusText, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Decode speed", color = Color(0xFF94A3B8), fontSize = 12.sp)
                            Text(
                                if (uiState.gemmaTokPerSec > 0f) "${"%.1f".format(java.util.Locale.US, uiState.gemmaTokPerSec)} tok/s" else uiState.gemmaSpeedStatus,
                                color = moodTheme.secondaryAccent,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Whisper STT", color = Color(0xFF94A3B8), fontSize = 12.sp)
                            Text(
                                if (uiState.whisperLastLatencyMs > 0L) "${uiState.whisperLastLatencyMs} ms" else uiState.whisperMemoryStatus,
                                color = Color(0xFFCBD5E1),
                                fontSize = 12.sp
                            )
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("App heap", color = Color(0xFF94A3B8), fontSize = 12.sp)
                            Text("$jvmUsedMb MB", color = Color(0xFFCBD5E1), fontSize = 12.sp)
                        }
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFF161B26))
                        .border(1.dp, Color(0xFF263042), RoundedCornerShape(12.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Context window", color = Color(0xFF94A3B8), fontSize = 12.sp)
                        Text(
                            "$usedTokens / $maxTokens tokens",
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    LinearProgressIndicator(
                        progress = { fillFraction },
                        modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                        color = moodTheme.secondaryAccent,
                        trackColor = Color(0xFF263042)
                    )
                    Text(
                        "Temperature ${"%.1f".format(java.util.Locale.US, uiState.generationTemperature)} • Cap ${if (uiState.maxContextTokensCap > 0) "${uiState.maxContextTokensCap / 1024}K" else "Auto"}",
                        color = Color(0xFF94A3B8),
                        fontSize = 11.sp
                    )
                }

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(
                        onClick = {
                            onCompressContext()
                            onDismiss()
                        },
                        enabled = uiState.isGemmaLoadedInRam && !uiState.isGenerating,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Compress Context", color = moodTheme.secondaryAccent, fontSize = 12.sp)
                    }
                    TextButton(
                        onClick = {
                            onUnloadModel()
                            onDismiss()
                        },
                        enabled = uiState.isGemmaLoadedInRam && !uiState.isGenerating,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Unload RAM", color = Color(0xFFF87171), fontSize = 12.sp)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", color = moodTheme.secondaryAccent, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = {
                    onDismiss()
                    onSwitchModel()
                }) { Text("Switch Model", color = Color(0xFFCBD5E1)) }
                TextButton(onClick = {
                    onDismiss()
                    onOpenHardwareSettings()
                }) { Text("Tune", color = Color(0xFFCBD5E1)) }
            }
        }
    )
}

@Composable
internal fun SystemLogsDialog(
    moodTheme: BlobMoodTheme,
    onDismiss: () -> Unit
) {
    val clipboardManager = androidx.compose.ui.platform.LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var copiedFeedback by remember { mutableStateOf(false) }
    var refreshTick by remember { mutableIntStateOf(0) }
    val logLines by produceState<List<String>>(initialValue = emptyList(), refreshTick) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            org.fossistant.assistant.util.AppLogger.getRecentLogs(1000)
        }
    }
    val lineCount = remember(logLines, refreshTick) {
        org.fossistant.assistant.util.AppLogger.getLineCount()
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Color(0xFF0D111A),
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "System Logs & Diagnostics",
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 17.sp
                    )
                    Text(
                        text = "$lineCount / 10,000 lines retained",
                        color = moodTheme.secondaryAccent,
                        fontSize = 12.sp
                    )
                }
                TextButton(
                    onClick = {
                        scope.launch {
                            // Binder transactions fail over ~1 MB; copy the newest ~180k chars cleanly.
                            val boundedLogs = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                val allLogs = org.fossistant.assistant.util.AppLogger.getAllLogsAsText()
                                if (allLogs.length > 180_000) "...(truncated oldest)...\n" + allLogs.takeLast(180_000) else allLogs
                            }
                            clipboardManager.setText(androidx.compose.ui.text.AnnotatedString(boundedLogs))
                            copiedFeedback = true
                        }
                    }
                ) {
                    Text(
                        text = if (copiedFeedback) "Copied!" else "Copy All",
                        color = if (copiedFeedback) Color(0xFF10B981) else moodTheme.secondaryAccent,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(420.dp)
            ) {
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(12.dp)),
                    shape = RoundedCornerShape(12.dp),
                    color = Color(0xFF080C14)
                ) {
                    val listState = rememberLazyListState()
                    LaunchedEffect(logLines.size) {
                        if (logLines.isNotEmpty()) {
                            listState.scrollToItem(logLines.lastIndex)
                        }
                    }
                    if (logLines.isEmpty()) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(12.dp),
                            contentAlignment = Alignment.CenterStart
                        ) {
                            Text(
                                text = if (lineCount == 0) "No logs recorded yet." else "Loading logs...",
                                color = Color(0xFF94A3B8),
                                fontSize = 11.sp
                            )
                        }
                    } else {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(10.dp)
                        ) {
                            items(logLines) { line ->
                                Text(
                                    text = line,
                                    style = TextStyle(
                                        fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace,
                                        fontSize = 10.5.sp,
                                        lineHeight = 14.sp,
                                        color = Color(0xFFCBD5E1)
                                    )
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                TextButton(
                    onClick = {
                        org.fossistant.assistant.util.AppLogger.clear()
                        refreshTick++
                    }
                ) {
                    Text("Clear Logs", color = Color(0xFFEF4444), fontSize = 13.sp)
                }
                TextButton(onClick = onDismiss) {
                    Text("Close", color = Color.White, fontSize = 13.sp)
                }
            }
        }
    )
}
