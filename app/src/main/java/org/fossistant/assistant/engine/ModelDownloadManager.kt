package org.fossistant.assistant.engine

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.IBinder
import android.os.StatFs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import org.fossistant.assistant.FossistantApp
import org.fossistant.assistant.R
import org.fossistant.assistant.model.PrimaryLlmModel
import org.fossistant.assistant.model.WhisperModelChoice
import org.fossistant.assistant.util.AppLogger
import org.fossistant.assistant.util.ResumableFileDownloader
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/**
 * Downloads the models an APK doesn't carry (slim) straight into `files/models`, the folder the engines already
 * read from, so the phone keeps exactly one copy of each model (no copy inside the APK, no second unpacked copy).
 *
 * - Resumable: data goes to `<name>.part` with HTTP Range requests, so a dropped connection continues later.
 * - Pinned: size and SHA-256 must match the build the full APK bundles. For Gemma that is the MTP build; on top
 *   of the hash, LiteRT is asked whether the file really has its MTP drafter, and a file without one is deleted.
 * - Device preparation: LiteRT builds the GPU programs for this phone when the model is first loaded
 *   ([GemmaLiteRtEngine.ensureInitialized]), cached in `files/litertlm_compiled_shaders`.
 */
class ModelDownloadManager(private val context: Context) {

    enum class Phase { IDLE, WAITING_FOR_WIFI, DOWNLOADING, VERIFYING, PREPARING, DONE, ERROR }

    data class Progress(
        val phase: Phase = Phase.IDLE,
        val label: String = "",
        val downloadedBytes: Long = 0L,
        val totalBytes: Long = 0L,
        val bytesPerSecond: Long = 0L,
        val error: String? = null
    ) {
        val fraction: Float get() = if (totalBytes > 0) (downloadedBytes.toFloat() / totalBytes).coerceIn(0f, 1f) else 0f
    }

    private data class Item(
        val label: String,
        val fileName: String,
        val url: String,
        val sizeBytes: Long,
        val sha256: String,
        val requireMtp: Boolean
    )

    private val modelsDir = File(context.filesDir, "models").apply { mkdirs() }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val http = org.fossistant.assistant.util.SharedHttp.client.newBuilder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val _progress = MutableStateFlow(Progress())
    val progress: StateFlow<Progress> = _progress.asStateFlow()

    private var job: Job? = null
    val isRunning: Boolean get() = job?.isActive == true

    fun isPrimaryReady(model: PrimaryLlmModel): Boolean =
        File(modelsDir, model.filename).let { it.exists() && it.length() > model.minBytes }

    fun isWhisperReady(choice: WhisperModelChoice): Boolean =
        File(modelsDir, choice.filename).let { it.exists() && it.length() > choice.minBytes }

    /** Bytes still to fetch for [model] and [whisper] (already-downloaded parts of a `.part` file count). */
    fun missingBytes(model: PrimaryLlmModel, whisper: WhisperModelChoice): Long =
        itemsFor(model, whisper).sumOf { it.sizeBytes - File(modelsDir, it.fileName + ".part").length().coerceAtMost(it.sizeBytes) }

    fun freeBytes(): Long = runCatching { StatFs(context.filesDir.path).availableBytes }.getOrDefault(Long.MAX_VALUE)

    fun isOnUnmeteredNetwork(): Boolean = isOnUnmeteredNetwork(context)

    private suspend fun awaitUnmeteredNetwork() = awaitUnmeteredNetwork(context)

    /**
     * Downloads whatever of [model] and [whisper] isn't on the phone yet. [wifiOnly] waits instead of using
     * mobile data. [onPrimaryReady] runs once the language model is in place (to load it and build GPU programs).
     */
    fun start(
        model: PrimaryLlmModel,
        whisper: WhisperModelChoice,
        wifiOnly: Boolean,
        onPrimaryReady: suspend () -> Unit = {}
    ) {
        if (isRunning) return
        val items = itemsFor(model, whisper)
        if (items.isNotEmpty() || !isPrimaryReady(model)) {
            ModelDownloadService.start(context)
        }
        job = scope.launch {
            val total = items.sumOf { it.sizeBytes }
            try {
                if (items.isNotEmpty()) {
                    if (wifiOnly && !isOnUnmeteredNetwork()) {
                        _progress.value = Progress(Phase.WAITING_FOR_WIFI, "Waiting for Wi-Fi…", 0L, total)
                        awaitUnmeteredNetwork()
                    }
                    val needed = missingBytes(model, whisper) + SPACE_MARGIN_BYTES
                    if (freeBytes() < needed) {
                        throw IllegalStateException(
                            "Not enough free space: ${formatBytes(needed)} needed, ${formatBytes(freeBytes())} free."
                        )
                    }
                    var done = 0L
                    for (item in items) {
                        download(item) { bytes, speed ->
                            _progress.value = Progress(Phase.DOWNLOADING, item.label, done + bytes, total, speed)
                        }
                        _progress.value = Progress(Phase.VERIFYING, item.label, done + item.sizeBytes, total)
                        verifyAndInstall(item)
                        done += item.sizeBytes
                    }
                }
                if (isPrimaryReady(model)) {
                    _progress.value = Progress(Phase.PREPARING, "Optimizing ${model.displayName} for this phone", total, total)
                    onPrimaryReady()
                }
                _progress.value = Progress(Phase.DONE, "Ready", total, total)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) {
                    _progress.value = Progress(Phase.IDLE)
                    throw t
                }
                AppLogger.w(TAG, "Model download failed: ${t.message}", t)
                _progress.value = _progress.value.copy(phase = Phase.ERROR, error = t.message ?: "Download failed")
            }
        }
    }

    /** Pauses; the `.part` files stay so the next [start] resumes. */
    fun cancel() {
        job?.cancel()
        job = null
        _progress.value = Progress(Phase.IDLE)
    }

    private fun itemsFor(model: PrimaryLlmModel, whisper: WhisperModelChoice): List<Item> = buildList {
        if (!isPrimaryReady(model) && model.downloadUrl.isNotBlank()) {
            add(Item(model.displayName, model.filename, model.downloadUrl, model.downloadSizeBytes, model.downloadSha256, model.hasMtpDrafter))
        }
        if (!isWhisperReady(whisper)) {
            add(Item(whisper.displayName, whisper.filename, whisper.downloadUrl, whisper.downloadSizeBytes, whisper.downloadSha256, false))
        }
    }

    private suspend fun download(item: Item, onBytes: (Long, Long) -> Unit) {
        ResumableFileDownloader.downloadToPart(
            http = http,
            url = item.url,
            target = File(modelsDir, item.fileName),
            expectedSizeBytes = item.sizeBytes,
            label = item.label,
            onProgress = onBytes
        )
    }

    private fun verifyAndInstall(item: Item) {
        val part = File(modelsDir, item.fileName + ".part")
        if (item.sizeBytes > 0 && part.length() != item.sizeBytes) {
            throw IllegalStateException("${item.label} is incomplete (${part.length()} of ${item.sizeBytes} bytes); try again.")
        }
        if (item.sha256.isNotBlank() && !ResumableFileDownloader.sha256(part).equals(item.sha256, ignoreCase = true)) {
            part.delete()
            throw IllegalStateException(
                "${item.label} doesn't match the expected build" +
                    (if (item.requireMtp) " (the MTP version)" else "") + ". The download was deleted; try again."
            )
        }
        if (item.requireMtp && !hasMtpDrafter(part)) {
            part.delete()
            throw IllegalStateException("The downloaded ${item.label} has no MTP drafter, so it was rejected.")
        }
        val target = File(modelsDir, item.fileName)
        // Drop GPU programs built for an older file of the same name.
        File(context.filesDir, "litertlm_compiled_shaders").listFiles { f -> f.name.startsWith("${item.fileName}_") }
            ?.forEach { it.delete() }
        ResumableFileDownloader.installPartFile(part, target, item.label)
        AppLogger.i(TAG, "Installed ${item.label} (${target.length()} bytes) in ${target.parent}")
    }

    private fun hasMtpDrafter(file: File): Boolean = runCatching {
        com.google.ai.edge.litertlm.ModelInfo.from(file.absolutePath).use { info ->
            (info as? com.google.ai.edge.litertlm.ModelInfo.Llm)?.hasSpeculativeDecodingSupport() == true
        }
    }.getOrElse {
        // The pinned SHA-256 already identifies the MTP build; only an unreadable file without a hash fails here.
        AppLogger.w(TAG, "Couldn't read ${file.name}'s capabilities: ${it.message}")
        true
    }

    companion object {
        private const val TAG = "ModelDownloadManager"
        /** Headroom on top of the files themselves (GPU program cache, KV cache spill, the rest of the app). */
        const val SPACE_MARGIN_BYTES = 1_000_000_000L

        fun isOnUnmeteredNetwork(context: Context): Boolean {
            val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
            val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
            return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        }

        suspend fun awaitUnmeteredNetwork(context: Context) {
            if (isOnUnmeteredNetwork(context)) return
            val cm = context.getSystemService(ConnectivityManager::class.java) ?: return
            suspendCancellableCoroutine { cont ->
                val resumed = java.util.concurrent.atomic.AtomicBoolean(false)
                val callback = object : ConnectivityManager.NetworkCallback() {
                    override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                        if (networkCapabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) &&
                            resumed.compareAndSet(false, true)
                        ) {
                            runCatching { cm.unregisterNetworkCallback(this) }
                            if (cont.isActive) cont.resume(Unit)
                        }
                    }
                }
                cm.registerDefaultNetworkCallback(callback)
                cont.invokeOnCancellation {
                    runCatching { cm.unregisterNetworkCallback(callback) }
                }
                if (isOnUnmeteredNetwork(context) && resumed.compareAndSet(false, true)) {
                    runCatching { cm.unregisterNetworkCallback(callback) }
                    if (cont.isActive) cont.resume(Unit)
                }
            }
        }

        fun formatBytes(bytes: Long): String = when {
            bytes >= 1_000_000_000L -> "%.2f GB".format(bytes / 1_000_000_000.0)
            bytes >= 1_000_000L -> "%.0f MB".format(bytes / 1_000_000.0)
            else -> "%.0f KB".format(bytes / 1_000.0)
        }
    }
}

/** Keeps Slim APK model downloads alive with a progress notification when the screen turns off. */
class ModelDownloadService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var observerJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL_DOWNLOAD) {
            FossistantApp.instance?.modelDownloads?.cancel()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        ensureChannel()
        val initial = buildNotification(ModelDownloadManager.Progress(ModelDownloadManager.Phase.DOWNLOADING, "Preparing download…"))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, initial, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            startForeground(NOTIFICATION_ID, initial)
        }
        val manager = FossistantApp.instance?.modelDownloads
        if (manager == null) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        if (observerJob?.isActive != true) {
            observerJob = scope.launch {
                val nm = getSystemService(NotificationManager::class.java)
                var seenActive = false
                manager.progress.collect { p ->
                    when (p.phase) {
                        ModelDownloadManager.Phase.WAITING_FOR_WIFI,
                        ModelDownloadManager.Phase.DOWNLOADING,
                        ModelDownloadManager.Phase.VERIFYING,
                        ModelDownloadManager.Phase.PREPARING -> {
                            seenActive = true
                            nm?.notify(NOTIFICATION_ID, buildNotification(p))
                        }
                        ModelDownloadManager.Phase.DONE,
                        ModelDownloadManager.Phase.ERROR -> {
                            stopForeground(STOP_FOREGROUND_REMOVE)
                            stopSelf()
                        }
                        ModelDownloadManager.Phase.IDLE -> {
                            if (seenActive || !manager.isRunning) {
                                stopForeground(STOP_FOREGROUND_REMOVE)
                                stopSelf()
                            }
                        }
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        AppLogger.w("ModelDownloadService", "Foreground timeout reached (type=$fgsType); pausing download")
        FossistantApp.instance?.modelDownloads?.cancel()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf(startId)
    }

    override fun onDestroy() {
        observerJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    private fun ensureChannel() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Model downloads", NotificationManager.IMPORTANCE_LOW)
        )
    }

    private fun buildNotification(progress: ModelDownloadManager.Progress): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            10,
            Intent(this, org.fossistant.assistant.ui.MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val pauseIntent = PendingIntent.getService(
            this,
            11,
            Intent(this, ModelDownloadService::class.java).setAction(ACTION_CANCEL_DOWNLOAD),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val subtitle = when (progress.phase) {
            ModelDownloadManager.Phase.WAITING_FOR_WIFI -> "Waiting for Wi-Fi…"
            ModelDownloadManager.Phase.VERIFYING -> "Verifying ${progress.label}…"
            ModelDownloadManager.Phase.PREPARING -> progress.label
            ModelDownloadManager.Phase.DOWNLOADING -> {
                val pct = (progress.fraction * 100).toInt()
                val speedMb = progress.bytesPerSecond / (1024f * 1024f)
                if (speedMb >= 0.1f) "$pct% (${"%.1f".format(speedMb)} MB/s)" else "$pct%"
            }
            else -> progress.label
        }
        val indeterminate = progress.phase != ModelDownloadManager.Phase.DOWNLOADING || progress.totalBytes <= 0L
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_tile_assistant)
            .setContentTitle(
                if (progress.label.isNotBlank() && progress.phase == ModelDownloadManager.Phase.DOWNLOADING) {
                    "Downloading ${progress.label}"
                } else {
                    "Fossistant Models"
                }
            )
            .setContentText(subtitle)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .setProgress(100, (progress.fraction * 100).toInt().coerceIn(0, 100), indeterminate)
            .addAction(Notification.Action.Builder(null, "Pause", pauseIntent).build())
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "model_downloads"
        private const val NOTIFICATION_ID = 4110
        private const val ACTION_CANCEL_DOWNLOAD = "org.fossistant.assistant.CANCEL_MODEL_DOWNLOAD"

        fun start(context: Context) {
            runCatching {
                context.startForegroundService(Intent(context, ModelDownloadService::class.java))
            }.onFailure {
                AppLogger.w("ModelDownloadService", "Could not start foreground download service: ${it.message}")
            }
        }
    }
}
