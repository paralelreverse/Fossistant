package org.fossistant.assistant.features

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.fossistant.assistant.ui.PreviousChatSession
import java.io.File
import java.text.DateFormat
import java.util.Date

/**
 * Exports full conversations to formatted PDF or shareable Markdown files on-device.
 */
object ChatExporter {

    fun safeFileName(title: String, ext: String): String {
        val base = title.replace(Regex("[^\\p{L}\\p{N} _-]"), "")
            .trim()
            .replace(Regex("\\s+"), "_")
            .take(56)
            .ifBlank { "fossistant_chat" }
        val cleanExt = ext.trimStart('.').ifBlank { "md" }
        return "$base.$cleanExt"
    }

    fun formatMarkdown(
        session: PreviousChatSession,
        aiName: String,
        exportedAtMs: Long = System.currentTimeMillis()
    ): String = buildString {
        val cleanTitle = session.title.trim().ifBlank { "Conversation" }
        val cleanAi = aiName.trim().ifBlank { "Fossistant" }
        append("# ").append(cleanTitle).append("\n\n")
        append("_Exported ").append(DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(exportedAtMs))).append("_\n\n")
        for (msg in session.messages) {
            if (msg.text.isBlank() && msg.attachments.isEmpty() && msg.toolExecutions.isEmpty()) continue
            val speaker = if (msg.isUser) "You" else cleanAi
            append("## ").append(speaker).append("\n\n")
            if (msg.attachments.isNotEmpty()) {
                append("Attachments: ")
                append(msg.attachments.joinToString(", ") { it.fileName })
                append("\n\n")
            }
            if (msg.text.isNotBlank()) {
                append(msg.text.trim()).append("\n\n")
            }
            val toolLines = msg.toolExecutions.filter { !it.isPending && it.summary.isNotBlank() }
            if (toolLines.isNotEmpty()) {
                for (t in toolLines) {
                    append("- Tool `").append(t.toolName).append("`: ").append(t.summary.trim()).append('\n')
                }
                append('\n')
            }
        }
    }.trimEnd()

    suspend fun exportPdf(
        context: Context,
        session: PreviousChatSession,
        aiName: String
    ): Result<PdfExporter.Saved> = withContext(Dispatchers.IO) {
        val markdown = formatMarkdown(session, aiName)
        PdfExporter.export(context, session.title.ifBlank { "Fossistant Chat" }, markdown).also { result ->
            result.onSuccess { saved -> PdfExporter.open(context, saved.uri) }
        }
    }

    suspend fun shareMarkdown(
        context: Context,
        session: PreviousChatSession,
        aiName: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val markdown = formatMarkdown(session, aiName)
            val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
            val outFile = File(exportDir, safeFileName(session.title, "md"))
            outFile.writeText(markdown)
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", outFile)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "text/markdown"
                putExtra(Intent.EXTRA_SUBJECT, session.title.ifBlank { "Fossistant Chat" })
                putExtra(Intent.EXTRA_TEXT, markdown.take(4000))
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(
                Intent.createChooser(intent, "Export Markdown").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}
