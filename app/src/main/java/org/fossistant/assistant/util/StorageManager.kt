package org.fossistant.assistant.util

import android.content.Context
import org.fossistant.assistant.FossistantApp
import java.io.File
import java.util.Locale

data class StorageItem(
    val id: String,
    val title: String,
    val subtitle: String,
    val bytes: Long,
    val canDelete: Boolean
)

data class StorageSummary(
    val totalBytes: Long,
    val items: List<StorageItem>
)

/**
 * Inspects and cleans on-device model weights, GPU shader caches, generated images, and temporary files.
 */
object StorageManager {

    fun formatBytes(bytes: Long): String {
        val b = bytes.coerceAtLeast(0L)
        return when {
            b < 1024L -> "$b B"
            b < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", b / 1024.0)
            b < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.1f MB", b / (1024.0 * 1024.0))
            else -> String.format(Locale.US, "%.2f GB", b / (1024.0 * 1024.0 * 1024.0))
        }
    }

    fun dirSizeBytes(file: File): Long {
        if (!file.exists()) return 0L
        if (file.isFile) return file.length()
        return file.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    fun inspect(context: Context): StorageSummary {
        val files = context.filesDir
        val modelsDir = File(files, "models")
        val modelFiles = modelsDir.listFiles().orEmpty()

        val llmBytes = modelFiles
            .filter { it.isFile && (it.name.contains(".litertlm", ignoreCase = true) || it.name.endsWith(".gguf", ignoreCase = true)) }
            .sumOf { it.length() }
        val whisperBytes = modelFiles
            .filter { it.isFile && !it.name.contains(".litertlm", ignoreCase = true) && !it.name.endsWith(".gguf", ignoreCase = true) }
            .sumOf { it.length() }
        val shaderBytes = dirSizeBytes(File(files, "litertlm_compiled_shaders"))
        val imageGenBytes = dirSizeBytes(File(files, "imagegen"))
        val generatedImagesBytes = dirSizeBytes(File(files, "generated_images"))
        val recordingsBytes = dirSizeBytes(File(files, "recordings"))
        val attachmentsBytes = dirSizeBytes(File(files, "attachments"))
        val cacheBytes = dirSizeBytes(context.cacheDir)

        val items = listOf(
            StorageItem(
                id = "llm",
                title = "AI Models",
                subtitle = "In use: ${FossistantApp.primaryModelChoice.displayName}. Manage them in Settings > AI Model",
                bytes = llmBytes,
                canDelete = false
            ),
            StorageItem(
                id = "whisper",
                title = "Whisper Speech Recognition",
                subtitle = "Active & downloaded speech model files",
                bytes = whisperBytes,
                canDelete = false
            ),
            StorageItem(
                id = "shaders",
                title = "GPU Shader Cache",
                subtitle = "Rebuilt automatically on next model load if cleared",
                bytes = shaderBytes,
                canDelete = shaderBytes > 0L
            ),
            StorageItem(
                id = "imagegen",
                title = "Image Generation Models",
                subtitle = "Downloaded Stable Diffusion / LCM weights",
                bytes = imageGenBytes,
                canDelete = imageGenBytes > 0L
            ),
            StorageItem(
                id = "generated_images",
                title = "Generated Pictures",
                subtitle = "Images created in chat",
                bytes = generatedImagesBytes,
                canDelete = generatedImagesBytes > 0L
            ),
            StorageItem(
                id = "recordings",
                title = "Voice Recordings",
                subtitle = "Manage individual memos in Tools > Record",
                bytes = recordingsBytes,
                canDelete = false
            ),
            StorageItem(
                id = "attachments",
                title = "Chat Attachments",
                subtitle = "Copied files and photos kept for chat history",
                bytes = attachmentsBytes,
                canDelete = false
            ),
            StorageItem(
                id = "cache",
                title = "Temporary Caches",
                subtitle = "Camera captures, screenshots, and share staging files",
                bytes = cacheBytes,
                canDelete = cacheBytes > 0L
            )
        )
        return StorageSummary(totalBytes = items.sumOf { it.bytes }, items = items)
    }

    fun clearItem(context: Context, itemId: String): Long {
        val files = context.filesDir
        val target: File? = when (itemId) {
            "shaders" -> File(files, "litertlm_compiled_shaders")
            "imagegen" -> {
                FossistantApp.instance?.let { runCatching { it.imageGenEngine.release() } }
                File(files, "imagegen")
            }
            "generated_images" -> File(files, "generated_images")
            "cache" -> context.cacheDir
            else -> null
        }
        target ?: return 0L
        val before = dirSizeBytes(target)
        if (itemId == "cache") {
            target.listFiles()?.forEach { runCatching { it.deleteRecursively() } }
        } else {
            target.listFiles()?.forEach { runCatching { it.deleteRecursively() } }
        }
        val after = dirSizeBytes(target)
        return (before - after).coerceAtLeast(0L)
    }
}
