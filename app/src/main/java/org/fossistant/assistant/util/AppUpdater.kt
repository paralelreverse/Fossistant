package org.fossistant.assistant.util

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Updates Fossistant from inside the app: downloads the release's APK (a broken-off download continues where it
 * stopped), checks it, and hands it to Android's installer. Nothing starts without the user's tap. Android asks for
 * confirmation, and the first time for permission to install apps from Fossistant; from Android 12 on it may skip
 * the confirmation, because an app may update itself.
 */
internal object AppUpdater {
    private const val TAG = "AppUpdater"
    private const val PREFS = "fossistant_updates"
    private const val KEY_INSTALLING = "installing_update"

    sealed interface State {
        data object Idle : State
        data class Downloading(val bytes: Long, val total: Long) : State {
            val fraction: Float get() = if (total > 0) (bytes.toFloat() / total).coerceIn(0f, 1f) else 0f
        }
        data object Checking : State

        /** Downloaded and checked. The update dialog installs it, so the app never closes while the user is elsewhere. */
        data class Ready(val apk: File) : State
        data object Installing : State

        /** Android wants the user's confirmation; [prompt] shows it. */
        data class Confirm(val prompt: Intent) : State
        data class Failed(val message: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    /** The installation in progress. Android can answer twice, or still answer for an earlier one. */
    @Volatile
    private var currentSession = -1
    private val http by lazy {
        SharedHttp.client.newBuilder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
    }

    private fun updatesDir(context: Context) = File(context.cacheDir, "updates")

    /** Downloads and checks [release]; ends in [State.Ready] or [State.Failed]. Does nothing while it's at work. */
    @Synchronized
    fun download(context: Context, release: UpdateChecker.Release) {
        if (job?.isActive == true || _state.value is State.Installing || _state.value is State.Confirm) return
        val app = context.applicationContext
        val asset = release.apk
        _state.value = State.Downloading(0L, asset.sizeBytes)
        job = scope.launch {
            try {
                val target = File(updatesDir(app).apply { mkdirs() }, "Fossistant-${UpdateChecker.versionNumbers(release.tag).joinToString(".")}.apk")
                // Leftovers of other versions.
                target.parentFile?.listFiles()?.filterNot { it.name.startsWith(target.name) }?.forEach { it.delete() }
                if (target.length() != asset.sizeBytes || asset.sizeBytes <= 0) {
                    val part = File(target.path + ".part")
                    // The download, the installer's copy and the installed app.
                    val needed = asset.sizeBytes * 3 - part.length()
                    if (target.parentFile!!.usableSpace in 1 until needed) {
                        throw IllegalStateException("Not enough free space: about ${needed / MB} MB needed.")
                    }
                    ResumableFileDownloader.downloadToPart(
                        http = http,
                        url = asset.url,
                        target = target,
                        expectedSizeBytes = asset.sizeBytes,
                        label = "the update",
                        bufferSizeBytes = 256 * 1024,
                        reportStepBytes = MB
                    ) { bytes, _ -> _state.value = State.Downloading(bytes, asset.sizeBytes) }
                    if (asset.sizeBytes > 0 && part.length() != asset.sizeBytes) {
                        throw IllegalStateException("The download stopped early. Try again to continue it.")
                    }
                    ResumableFileDownloader.installPartFile(part, target, "the update")
                }
                _state.value = State.Checking
                val problem = problemWith(app, target, asset)
                if (problem != null) {
                    target.delete()
                    throw IllegalStateException(problem)
                }
                AppLogger.i(TAG, "Update ${release.tag} downloaded and checked")
                _state.value = State.Ready(target)
            } catch (e: CancellationException) {
                _state.value = State.Idle
                throw e
            } catch (e: Exception) {
                AppLogger.w(TAG, "Update failed: ${e.message}")
                _state.value = State.Failed(if (e is IllegalStateException) e.message.orEmpty() else "The download failed. Check your internet connection and try again.")
            }
        }
    }

    /** Stops the download; what arrived so far is kept for the next try. */
    @Synchronized
    fun cancel() {
        job?.cancel()
    }

    /** Forgets a failure (or an update that was never installed) so the next dialog starts fresh. */
    @Synchronized
    fun reset() {
        if (_state.value is State.Failed || _state.value is State.Ready) _state.value = State.Idle
    }

    /** Hands the checked APK to Android. The app closes when the installation starts. */
    @Synchronized
    fun install(context: Context) {
        val apk = (_state.value as? State.Ready)?.apk ?: return
        _state.value = State.Installing
        val app = context.applicationContext
        job = scope.launch {
            try {
                val installer = app.packageManager.packageInstaller
                installer.mySessions.forEach { old -> runCatching { installer.abandonSession(old.sessionId) } }
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                    setAppPackageName(app.packageName)
                    setSize(apk.length())
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                    }
                }
                val sessionId = installer.createSession(params)
                currentSession = sessionId
                installer.openSession(sessionId).use { session ->
                    session.openWrite("base.apk", 0, apk.length()).use { out ->
                        apk.inputStream().use { it.copyTo(out, 1024 * 1024) }
                        session.fsync(out)
                    }
                    // Mutable: the installer adds its answer to the intent. It names our own, non-exported receiver.
                    val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
                    val answer = PendingIntent.getBroadcast(
                        app,
                        sessionId,
                        Intent(app, AppUpdateReceiver::class.java).setAction(AppUpdateReceiver.ACTION_RESULT),
                        PendingIntent.FLAG_UPDATE_CURRENT or mutable
                    )
                    setInstalling(app, true)
                    session.commit(answer.intentSender)
                }
            } catch (e: Exception) {
                currentSession = -1
                setInstalling(app, false)
                AppLogger.w(TAG, "Installing the update failed: ${e.message}")
                _state.value = State.Failed("Android couldn't start the installation. Try again, or download it in the browser.")
            }
        }
    }

    /** Android's answer to [install]. After a success this process is already gone, see [onAppReplaced]. */
    fun onInstallResult(context: Context, sessionId: Int, status: Int, detail: String?, prompt: Intent?) {
        if (sessionId != currentSession) return
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION && prompt != null) {
            _state.value = State.Confirm(prompt)
            return
        }
        currentSession = -1
        if (status == PackageInstaller.STATUS_SUCCESS) return
        setInstalling(context, false)
        AppLogger.w(TAG, "Update not installed: status $status, $detail")
        _state.value = State.Failed(failureText(status))
    }

    /** The app was just replaced: removes the APK. True when this updater did it (and not a manual install). */
    fun onAppReplaced(context: Context): Boolean {
        val byUs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_INSTALLING, false)
        setInstalling(context, false)
        updatesDir(context).deleteRecursively()
        return byUs
    }

    private fun setInstalling(context: Context, installing: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_INSTALLING, installing).commit()
    }

    internal fun failureText(status: Int): String = when (status) {
        PackageInstaller.STATUS_FAILURE_ABORTED -> "The update wasn't installed. You can try again; it's already downloaded."
        PackageInstaller.STATUS_FAILURE_STORAGE -> "There isn't enough free space to install the update."
        PackageInstaller.STATUS_FAILURE_BLOCKED -> "This phone blocked the installation."
        PackageInstaller.STATUS_FAILURE_CONFLICT, PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "This update doesn't fit the installed app or this phone."
        else -> "Android couldn't install the update. Try again, or download it in the browser."
    }

    /** Why [apk] must not be installed, or null when it's the file GitHub lists and a newer Fossistant. */
    private fun problemWith(context: Context, apk: File, asset: UpdateChecker.ReleaseAsset): String? {
        if (asset.sha256 != null && !ResumableFileDownloader.sha256(apk).equals(asset.sha256, ignoreCase = true)) return DAMAGED
        val pm = context.packageManager
        @Suppress("DEPRECATION")
        val new = pm.getPackageArchiveInfo(apk.path, PackageManager.GET_SIGNING_CERTIFICATES) ?: return DAMAGED
        val installed = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
        // Android checks the key again when it installs; when it can't be read here, that check decides.
        val newKey = signers(new)
        return packageProblem(
            isFossistant = new.packageName == context.packageName,
            newCode = new.longVersionCode,
            installedCode = installed.longVersionCode,
            sameKey = newKey.isEmpty() || newKey == signers(installed)
        )
    }

    private fun signers(info: PackageInfo): Set<String> =
        info.signingInfo?.apkContentsSigners?.map { it.toCharsString() }.orEmpty().toSet()

    internal fun packageProblem(isFossistant: Boolean, newCode: Long, installedCode: Long, sameKey: Boolean): String? = when {
        !isFossistant || !sameKey -> "The downloaded file isn't a genuine Fossistant update, so it was deleted."
        newCode <= installedCode -> "The downloaded file isn't newer than the installed version."
        else -> null
    }

    private const val MB = 1024L * 1024
    private const val DAMAGED = "The downloaded file is damaged, so it was deleted. Try again."
}

/** Android's answers to an installation, and the restart as the new version. Only the system and the app can call it. */
class AppUpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_RESULT -> {
                @Suppress("DEPRECATION")
                val prompt = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                AppUpdater.onInstallResult(
                    context,
                    intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1),
                    intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE),
                    intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE),
                    prompt
                )
            }
            Intent.ACTION_MY_PACKAGE_REPLACED -> if (AppUpdater.onAppReplaced(context)) UpdateChecker.notifyUpdated(context)
        }
    }

    companion object {
        const val ACTION_RESULT = "org.fossistant.assistant.UPDATE_RESULT"
    }
}
