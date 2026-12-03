package org.fossistant.assistant.ui.share

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.pm.ShortcutManagerCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fossistant.assistant.FossistantApp
import org.fossistant.assistant.engine.MultimodalChunkProcessor
import org.fossistant.assistant.features.Project
import org.fossistant.assistant.features.ProjectFile
import org.fossistant.assistant.features.ProjectFiles
import org.fossistant.assistant.features.ProjectShortcutsPublisher
import org.fossistant.assistant.features.WritingTools
import org.fossistant.assistant.model.MediaAttachment
import org.fossistant.assistant.model.MediaModality
import org.fossistant.assistant.ui.MainActivity
import java.io.File
import java.util.Locale
import java.util.UUID

/**
 * "Share to Fossistant" and the text-selection menu entry. Shows what was shared (text, images, audio,
 * PDFs/documents, or multiple files) and lets the user pick what to do with it or save it directly into a Project.
 */
class ShareToAssistantActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val sharedText = extractSharedText(intent)?.take(MAX_SHARED_CHARS)
        val sharedUris = extractSharedStreamUris(intent).take(MAX_SHARED_FILES)
        val sharedMime = intent?.type.orEmpty().lowercase(Locale.US)
        val directShortcutProjectId = ProjectShortcutsPublisher.projectIdFromShortcut(
            intent?.getStringExtra(ShortcutManagerCompat.EXTRA_SHORTCUT_ID)
                ?: intent?.getStringExtra(Intent.EXTRA_SHORTCUT_ID)
        )
        if (sharedText.isNullOrBlank() && sharedUris.isEmpty()) {
            finish()
            return
        }
        val translateTarget = Locale.getDefault().displayLanguage.ifBlank { "English" }
        val canReplace = intent?.action == Intent.ACTION_PROCESS_TEXT &&
            !intent.getBooleanExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, false)

        setContent {
            var question by remember { mutableStateOf("") }
            var result by remember { mutableStateOf("") }
            var busy by remember { mutableStateOf(false) }
            var preparedAttachments by remember { mutableStateOf<List<MediaAttachment>>(emptyList()) }
            var attachmentStatus by remember {
                mutableStateOf(
                    if (sharedUris.isNotEmpty()) {
                        "Preparing ${if (sharedUris.size == 1) "attachment" else "${sharedUris.size} attachments"}…"
                    } else ""
                )
            }
            val scope = rememberCoroutineScope()
            val features = FossistantApp.instance?.features
            val projects by (features?.projects?.items
                ?: kotlinx.coroutines.flow.MutableStateFlow(emptyList())).collectAsState()
            var selectedProjectId by remember { mutableStateOf(directShortcutProjectId) }

            LaunchedEffect(sharedUris, sharedMime) {
                if (sharedUris.isNotEmpty()) {
                    val prepared = withContext(Dispatchers.IO) {
                        val all = mutableListOf<MediaAttachment>()
                        val labels = mutableListOf<String>()
                        for (uri in sharedUris) {
                            val (items, status) = prepareSharedAttachment(uri, sharedMime)
                            all += items
                            if (status.isNotBlank()) labels += status
                        }
                        all to (labels.joinToString(", ").ifBlank { "Couldn't read shared file(s)." })
                    }
                    preparedAttachments = prepared.first
                    attachmentStatus = prepared.second
                    if (prepared.first.any { it.modality == MediaModality.IMAGE }) {
                        FossistantApp.instance?.gemmaEngine?.prewarmVisionAsync()
                    }
                }
            }

            val isMediaShare = sharedUris.isNotEmpty()
            val hasAudioTranscript = preparedAttachments.any {
                it.modality == MediaModality.AUDIO && !it.extractedTextPreview.isNullOrBlank()
            }
            val displayPreview = when {
                !sharedText.isNullOrBlank() -> sharedText
                preparedAttachments.isNotEmpty() -> {
                    val names = preparedAttachments.joinToString(", ") { it.fileName }
                    val audioTranscript = preparedAttachments.firstOrNull {
                        it.modality == MediaModality.AUDIO && !it.extractedTextPreview.isNullOrBlank()
                    }?.extractedTextPreview
                    if (!audioTranscript.isNullOrBlank()) "$names\n\n$audioTranscript" else names
                }
                else -> attachmentStatus
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .navigationBarsPadding()
                    .imePadding()
                    .clickable { finish() },
                contentAlignment = Alignment.BottomCenter
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp)
                        .clip(RoundedCornerShape(24.dp))
                        .background(Color(0xF00F172A))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {}
                        .padding(18.dp)
                ) {
                    Text("Fossistant", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = displayPreview,
                        color = Color(0xFFCBD5E1),
                        fontSize = 13.sp,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (busy) {
                        Spacer(Modifier.height(8.dp))
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    if (!isMediaShare && !sharedText.isNullOrBlank()) {
                        Spacer(Modifier.height(14.dp))
                        Text("Writing tools", color = Color(0xFF94A3B8), fontSize = 12.sp)
                        Spacer(Modifier.height(6.dp))
                        org.fossistant.assistant.ui.features.WritingActionButtons(enabled = !busy) { action ->
                            busy = true
                            result = "Working on it…"
                            scope.launch {
                                result = WritingTools.run(action, sharedText)
                                    ?: "Couldn't do that: ${FossistantApp.instance?.gemmaEngine?.lastEngineError ?: "the model isn't available"}"
                                busy = false
                            }
                        }
                    }
                    if (result.isNotBlank()) {
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = result,
                            color = Color.White,
                            fontSize = 14.sp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 220.dp)
                                .verticalScroll(rememberScrollState())
                        )
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (canReplace) {
                                ActionButton("Replace") {
                                    setResult(RESULT_OK, Intent().putExtra(Intent.EXTRA_PROCESS_TEXT, result))
                                    finish()
                                }
                            }
                            ActionButton("Copy") {
                                getSystemService(android.content.ClipboardManager::class.java)
                                    ?.setPrimaryClip(android.content.ClipData.newPlainText("Fossistant", result))
                            }
                        }
                    }
                    if (projects.isNotEmpty() && (!isMediaShare || preparedAttachments.isNotEmpty())) {
                        Spacer(Modifier.height(12.dp))
                        Text("Save to project", color = Color(0xFF94A3B8), fontSize = 12.sp)
                        Spacer(Modifier.height(6.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.horizontalScroll(rememberScrollState())
                        ) {
                            projects.forEach { project ->
                                val isDirectTarget = selectedProjectId == project.id
                                Button(
                                    onClick = {
                                        selectedProjectId = project.id
                                        saveShareToProject(project, sharedText, preparedAttachments)
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (isDirectTarget) Color(0xFF4F46E5) else Color(0xFF1E293B)
                                    )
                                ) {
                                    Text(
                                        if (isDirectTarget) "Add to ${project.name}" else project.name,
                                        fontSize = 12.sp
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    val readyToSend = !isMediaShare || preparedAttachments.isNotEmpty()
                    if (isMediaShare) {
                        val isImage = preparedAttachments.any { it.modality == MediaModality.IMAGE }
                        val isAudioOnly = !isImage && preparedAttachments.all { it.modality == MediaModality.AUDIO }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.horizontalScroll(rememberScrollState())
                        ) {
                            when {
                                isAudioOnly -> {
                                    ActionButton("Summarize", enabled = readyToSend) {
                                        val prompt = buildMediaPrompt(
                                            if (hasAudioTranscript) "Summarize the shared voice/audio message concisely."
                                            else "Listen to the shared audio and summarize it concisely.",
                                            sharedText
                                        )
                                        sendWithAttachments(prompt, preparedAttachments)
                                    }
                                    ActionButton("Transcribe", enabled = readyToSend) {
                                        val prompt = buildMediaPrompt("Provide a clean verbatim transcript.", sharedText)
                                        sendWithAttachments(prompt, preparedAttachments)
                                    }
                                    ActionButton("Action items", enabled = readyToSend) {
                                        val prompt = buildMediaPrompt("List any action items or next steps mentioned.", sharedText)
                                        sendWithAttachments(prompt, preparedAttachments)
                                    }
                                }
                                else -> {
                                    ActionButton(if (isImage) "Describe" else "Summarize", enabled = readyToSend) {
                                        val prompt = buildMediaPrompt(
                                            if (isImage) "Describe what you see in detail." else "Summarize the key points concisely.",
                                            sharedText
                                        )
                                        sendWithAttachments(prompt, preparedAttachments)
                                    }
                                    ActionButton("Extract text", enabled = readyToSend) {
                                        val prompt = buildMediaPrompt("Extract all visible text verbatim.", sharedText)
                                        sendWithAttachments(prompt, preparedAttachments)
                                    }
                                    ActionButton("Translate", enabled = readyToSend) {
                                        val prompt = buildMediaPrompt("Translate the text here into $translateTarget.", sharedText)
                                        sendWithAttachments(prompt, preparedAttachments)
                                    }
                                }
                            }
                        }
                    } else if (!sharedText.isNullOrBlank()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ActionButton("Explain") { send("Explain this simply:\n\n$sharedText") }
                            ActionButton("Translate") { send("Translate this into $translateTarget:\n\n$sharedText") }
                        }
                    }
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = question,
                        onValueChange = { question = it },
                        placeholder = { Text("Ask about it…") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    Button(
                        onClick = {
                            if (isMediaShare) {
                                sendWithAttachments(buildMediaPrompt(question.trim(), sharedText), preparedAttachments)
                            } else if (!sharedText.isNullOrBlank()) {
                                send("${question.trim()}\n\n$sharedText")
                            }
                        },
                        enabled = question.isNotBlank() && readyToSend,
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Ask") }
                }
            }
        }
    }

    private fun saveShareToProject(project: Project, sharedText: String?, attachments: List<MediaAttachment>) {
        val features = FossistantApp.instance?.features ?: return
        val newFiles = mutableListOf<ProjectFile>()
        if (!sharedText.isNullOrBlank()) {
            newFiles += ProjectFile(
                name = "Shared_Note_${System.currentTimeMillis() % 100_000}.txt",
                chunks = listOf(sharedText.take(MAX_SHARED_CHARS))
            )
        }
        attachments.forEach { att ->
            val content = att.extractedTextPreview?.takeIf { it.isNotBlank() }
                ?: runCatching {
                    val file = Uri.parse(att.uriString).path?.let { File(it) }
                    if (file != null && file.exists() && att.modality == MediaModality.LARGE_TEXT) {
                        ProjectFiles.import(this, Uri.fromFile(file)).getOrNull()?.chunks?.joinToString("\n\n")
                    } else null
                }.getOrNull()
            val finalChunks = if (!content.isNullOrBlank()) {
                listOf(content)
            } else {
                listOf("Shared attachment: ${att.fileName} (${att.mimeType})")
            }
            newFiles += ProjectFile(name = att.fileName, chunks = finalChunks)
        }
        if (newFiles.isNotEmpty()) {
            val latest = features.projects.get(project.id) ?: project
            features.projects.upsert(latest.copy(files = latest.files + newFiles))
        }
        FossistantApp.pendingProjectChatId = project.id
        if (attachments.isNotEmpty()) {
            FossistantApp.pendingSharedAttachments = attachments
        }
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        )
        finish()
    }

    @androidx.compose.runtime.Composable
    private fun ActionButton(label: String, enabled: Boolean = true, onClick: () -> Unit) {
        Button(
            onClick = onClick,
            enabled = enabled,
            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF312E81))
        ) { Text(label, fontSize = 13.sp) }
    }

    private fun buildMediaPrompt(instruction: String, extraText: String?): String =
        if (extraText.isNullOrBlank()) instruction else "$instruction\n\n$extraText"

    private fun sendWithAttachments(prompt: String, attachments: List<MediaAttachment>) {
        FossistantApp.pendingSharedAttachments = attachments
        send(prompt)
    }

    private fun send(prompt: String) {
        FossistantApp.pendingSharedPrompt = prompt
        startActivity(
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        )
        finish()
    }

    private suspend fun prepareSharedAttachment(uri: Uri, declaredMime: String): Pair<List<MediaAttachment>, String> {
        val resolver = contentResolver
        val resolvedMime = (resolver.getType(uri) ?: declaredMime).lowercase(Locale.US)
        var fileName = uri.lastPathSegment ?: "shared_file"
        runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0)?.takeIf { it.isNotBlank() }?.let { fileName = it }
            }
        }
        val safeName = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_").takeLast(80).ifEmpty { "shared_file" }
        val sharedDir = File(filesDir, "attachments").apply { mkdirs() }
        sharedDir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(24)?.forEach { it.delete() }
        val destFile = File(sharedDir, "${System.currentTimeMillis()}_$safeName")

        val copiedOk = runCatching {
            resolver.openInputStream(uri)?.use { input ->
                destFile.outputStream().use { output ->
                    val buf = ByteArray(16_384)
                    var total = 0L
                    while (total < MAX_SHARED_STREAM_BYTES) {
                        val read = input.read(buf, 0, minOf(buf.size.toLong(), MAX_SHARED_STREAM_BYTES - total).toInt())
                        if (read <= 0) break
                        output.write(buf, 0, read)
                        total += read
                    }
                }
            } != null
        }.getOrDefault(false)
        if (!copiedOk || !destFile.exists() || destFile.length() == 0L) {
            return emptyList<MediaAttachment>() to "Couldn't read shared file."
        }
        val localUri = Uri.fromFile(destFile)
        val lowerName = safeName.lowercase(Locale.US)

        if (resolvedMime == "application/pdf" || lowerName.endsWith(".pdf")) {
            val extracted = ProjectFiles.import(this, localUri).getOrNull()?.chunks?.joinToString("\n\n")
            if (!extracted.isNullOrBlank()) {
                return listOf(
                    MediaAttachment(
                        id = UUID.randomUUID().toString(),
                        uriString = localUri.toString(),
                        fileName = fileName,
                        modality = MediaModality.LARGE_TEXT,
                        mimeType = "application/pdf",
                        sizeBytes = destFile.length(),
                        extractedTextPreview = extracted.take(MAX_PDF_PREVIEW_CHARS)
                    )
                ) to fileName
            }
            val pageFiles = ProjectFiles.renderPdfPagesToJpegFiles(this, localUri, maxPages = 3)
            if (pageFiles.isNotEmpty()) {
                return pageFiles.mapIndexed { idx, pageFile ->
                    MediaAttachment(
                        id = UUID.randomUUID().toString(),
                        uriString = Uri.fromFile(pageFile).toString(),
                        fileName = "${fileName}_page_${idx + 1}.jpg",
                        modality = MediaModality.IMAGE,
                        mimeType = "image/jpeg",
                        sizeBytes = pageFile.length()
                    )
                } to "$fileName (${pageFiles.size} page image(s))"
            }
            return emptyList<MediaAttachment>() to "Couldn't read PDF."
        }

        if (resolvedMime.startsWith("audio/") || lowerName.endsWith(".wav") || lowerName.endsWith(".mp3") ||
            lowerName.endsWith(".m4a") || lowerName.endsWith(".ogg") || lowerName.endsWith(".opus")
        ) {
            val transcript = runCatching {
                val pcm = MultimodalChunkProcessor(this).decodeAudioUriTo16kMonoPcm(localUri) ?: return@runCatching null
                FossistantApp.instance?.sttEngine?.transcribePcm16(
                    pcm,
                    pcm.size,
                    org.fossistant.assistant.model.SupportedLanguage.fromCode(FossistantApp.preferredLanguageCode)
                )
            }.getOrNull()?.trim()
            return listOf(
                MediaAttachment(
                    id = UUID.randomUUID().toString(),
                    uriString = localUri.toString(),
                    fileName = fileName,
                    modality = MediaModality.AUDIO,
                    mimeType = resolvedMime.ifBlank { "audio/*" },
                    sizeBytes = destFile.length(),
                    extractedTextPreview = transcript?.takeIf { it.isNotBlank() }
                )
            ) to fileName
        }

        if (resolvedMime.startsWith("text/") || lowerName.endsWith(".txt") || lowerName.endsWith(".md") ||
            lowerName.endsWith(".csv") || lowerName.endsWith(".json") || lowerName.endsWith(".docx") ||
            resolvedMime.contains("wordprocessingml")
        ) {
            val extracted = ProjectFiles.import(this, localUri).getOrNull()?.chunks?.joinToString("\n\n")
            return listOf(
                MediaAttachment(
                    id = UUID.randomUUID().toString(),
                    uriString = localUri.toString(),
                    fileName = fileName,
                    modality = MediaModality.LARGE_TEXT,
                    mimeType = resolvedMime.ifBlank { "text/plain" },
                    sizeBytes = destFile.length(),
                    extractedTextPreview = extracted?.take(MAX_PDF_PREVIEW_CHARS)
                )
            ) to fileName
        }

        val effectiveMime = resolvedMime.ifBlank { "image/jpeg" }
        return listOf(
            MediaAttachment(
                id = UUID.randomUUID().toString(),
                uriString = Uri.fromFile(destFile).toString(),
                fileName = fileName,
                modality = MediaModality.IMAGE,
                mimeType = effectiveMime,
                sizeBytes = destFile.length()
            )
        ) to fileName
    }

    private fun extractSharedStreamUris(intent: Intent?): List<Uri> = when (intent?.action) {
        Intent.ACTION_SEND -> listOfNotNull(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_STREAM)
            }
        )
        Intent.ACTION_SEND_MULTIPLE -> {
            val list = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
            }
            list.orEmpty()
        }
        else -> emptyList()
    }

    private fun extractSharedText(intent: Intent?): String? = when (intent?.action) {
        Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> listOfNotNull(
            intent.getStringExtra(Intent.EXTRA_SUBJECT),
            intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
        ).joinToString("\n").trim().takeIf { it.isNotEmpty() }
        Intent.ACTION_PROCESS_TEXT -> intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()?.trim()
        else -> null
    }

    private companion object {
        const val MAX_SHARED_CHARS = 6000
        const val MAX_SHARED_STREAM_BYTES = 25L * 1024 * 1024
        const val MAX_PDF_PREVIEW_CHARS = 12_000
        const val MAX_SHARED_FILES = 4
    }
}
