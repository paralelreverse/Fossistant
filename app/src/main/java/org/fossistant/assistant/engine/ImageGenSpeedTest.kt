package org.fossistant.assistant.engine

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import org.fossistant.assistant.model.HardwareInferenceBackend
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.abs

/** What this phone's pictures have shown so far. Times are for a whole picture, loading the model included. */
internal data class ImageGenHistory(
    val gpuBestMs: Long? = null,
    val gpuRuns: Int = 0,
    /** With the number of CPU threads in use now. */
    val cpuBestMs: Long? = null,
    /** Failed or crashed GPU pictures since the last good one. */
    val gpuStrikes: Int = 0
)

internal interface ImageGenHistoryStore {
    fun read(cpuThreads: Int): ImageGenHistory
    fun addTime(onGpu: Boolean, cpuThreads: Int, ms: Long)
    fun setStrikes(strikes: Int)

    /** Set while the GPU works. Still set in a new process: the app died during that picture. */
    fun setGpuRunning(running: Boolean)
}

/**
 * Picks the GPU or the CPU for image generation. Phone GPUs are not always the faster one, so the user's own first
 * pictures are the speed test: one on the GPU, one on the CPU, and the faster one is used from then on. A GPU that
 * fails is replaced by the CPU for that picture, and after [MAX_STRIKES] failures in a row it isn't used any more.
 */
internal object ImageGenSpeedTest {
    const val MAX_STRIKES = 2

    /** [measure]: load the model anew, so the time can be compared with the other one's. */
    data class Plan(val useGpu: Boolean, val measure: Boolean)

    /** One finished picture; [onGpu] is what really drew it, [ms] the time including loading if [freshLoad]. */
    class Drawn<T>(val value: T, val onGpu: Boolean, val freshLoad: Boolean, val ms: Long)

    class Outcome<T>(val value: T, val summary: String)

    /** [isTextToImage]: photo edits differ in size and steps, so they don't count for the test. */
    fun plan(setting: HardwareInferenceBackend, history: ImageGenHistory, isTextToImage: Boolean): Plan {
        val gpu = history.gpuBestMs
        val cpu = history.cpuBestMs
        return when {
            setting == HardwareInferenceBackend.CPU || history.gpuStrikes >= MAX_STRIKES -> Plan(useGpu = false, measure = false)
            setting == HardwareInferenceBackend.GPU -> Plan(useGpu = true, measure = false)
            gpu == null -> Plan(useGpu = true, measure = isTextToImage)
            cpu == null -> Plan(useGpu = !isTextToImage, measure = isTextToImage)
            gpu <= cpu -> Plan(useGpu = true, measure = false)
            // The first GPU picture also prepares the GPU's programs: when it was close, it gets a second try.
            history.gpuRuns < 2 && gpu < cpu * 2 && isTextToImage -> Plan(useGpu = true, measure = true)
            else -> Plan(useGpu = false, measure = false)
        }
    }

    /** Draws one picture with [draw] on the planned processor, and again on the CPU when the GPU fails. */
    fun <T> run(
        store: ImageGenHistoryStore,
        setting: HardwareInferenceBackend,
        cpuThreads: Int,
        isTextToImage: Boolean,
        draw: (Plan) -> Drawn<T>
    ): Outcome<T> {
        val before = store.read(cpuThreads)
        val plan = plan(setting, before, isTextToImage)
        var gpuFailed = false
        val drawn = if (plan.useGpu) {
            store.setGpuRunning(true)
            val onGpu = try {
                draw(plan)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            } finally {
                store.setGpuRunning(false)
            }
            // The engine may also have switched to the CPU by itself because the GPU couldn't load the model.
            gpuFailed = onGpu?.onGpu != true
            store.setStrikes(if (gpuFailed) before.gpuStrikes + 1 else 0)
            onGpu ?: draw(Plan(useGpu = false, measure = false))
        } else {
            draw(plan)
        }
        // After a failed GPU attempt the CPU's time may include that attempt, so it doesn't count.
        if (isTextToImage && drawn.freshLoad && !gpuFailed) store.addTime(drawn.onGpu, cpuThreads, drawn.ms)
        val after = store.read(cpuThreads)
        return Outcome(drawn.value, summary(drawn.ms, drawn.onGpu, gpuFailed, plan, plan(setting, after, true), after))
    }

    /** "Here it is (23s on the GPU)." plus what the speed test found or tries next. */
    fun summary(ms: Long, onGpu: Boolean, gpuFailed: Boolean, plan: Plan, next: Plan, after: ImageGenHistory): String {
        val done = "Here it is (${seconds(ms)} on the ${name(onGpu)})."
        return when {
            gpuFailed -> "$done The GPU had a problem, so the CPU drew it."
            !plan.measure -> done
            next.measure && next.useGpu == onGpu -> done
            next.measure -> "$done I'll draw the next one on the ${name(next.useGpu)} to see which is faster on this phone."
            after.gpuBestMs != null && after.cpuBestMs != null -> {
                val fast = if (next.useGpu) after.gpuBestMs else after.cpuBestMs
                val slow = if (next.useGpu) after.cpuBestMs else after.gpuBestMs
                "$done The ${name(next.useGpu)} is faster on this phone (${seconds(fast)} against ${seconds(slow)}), so I'll use it from now on."
            }
            else -> done
        }
    }

    private fun name(gpu: Boolean) = if (gpu) "GPU" else "CPU"
    private fun seconds(ms: Long) = "${(ms + 500) / 1000}s"

    /**
     * How much the app's death during a GPU picture counts against the GPU. [exitReason] is Android's record of it,
     * null when there is none (Android 10). A native crash is the graphics driver's; when the user closed the app,
     * the GPU did nothing wrong.
     */
    fun strikesForExit(exitReason: Int?): Int = when (exitReason) {
        ApplicationExitInfo.REASON_CRASH_NATIVE -> MAX_STRIKES
        ApplicationExitInfo.REASON_USER_REQUESTED,
        ApplicationExitInfo.REASON_USER_STOPPED,
        ApplicationExitInfo.REASON_CRASH,
        ApplicationExitInfo.REASON_EXIT_SELF,
        ApplicationExitInfo.REASON_PERMISSION_CHANGE,
        ApplicationExitInfo.REASON_DEPENDENCY_DIED -> 0
        else -> 1
    }

    /** True for a picture of one single colour: what some graphics drivers return instead of an error. */
    fun looksBlank(rgb: ByteArray): Boolean {
        if (rgb.size < 3) return true
        for (i in rgb.indices) {
            if (abs((rgb[i].toInt() and 0xff) - (rgb[i % 3].toInt() and 0xff)) > 6) return false
        }
        return true
    }
}

/**
 * [ImageGenHistory] on this phone. It starts over after an Android update, which may bring another graphics driver.
 * Writes are synchronous: a driver crash right after one must not lose it.
 */
internal class ImageGenHistoryPrefs(private val context: Context) : ImageGenHistoryStore {
    private val prefs by lazy {
        context.getSharedPreferences("image_gen_speed", Context.MODE_PRIVATE).also { prefs ->
            val system = "$TEST_VERSION|${Build.FINGERPRINT}"
            if (prefs.getString(KEY_SYSTEM, null) != system) {
                prefs.edit().clear().putString(KEY_SYSTEM, system).commit()
            } else {
                settleLastProcess(prefs)
            }
        }
    }

    override fun read(cpuThreads: Int) = ImageGenHistory(
        gpuBestMs = prefs.getLong(KEY_GPU_MS, 0L).takeIf { it > 0 },
        gpuRuns = prefs.getInt(KEY_GPU_RUNS, 0),
        cpuBestMs = prefs.getLong(KEY_CPU_MS + cpuThreads, 0L).takeIf { it > 0 },
        gpuStrikes = prefs.getInt(KEY_STRIKES, 0)
    )

    override fun addTime(onGpu: Boolean, cpuThreads: Int, ms: Long) {
        val key = if (onGpu) KEY_GPU_MS else KEY_CPU_MS + cpuThreads
        val best = prefs.getLong(key, 0L).takeIf { it > 0 }?.let { minOf(it, ms) } ?: ms
        prefs.edit().putLong(key, best).apply {
            if (onGpu) putInt(KEY_GPU_RUNS, prefs.getInt(KEY_GPU_RUNS, 0) + 1)
        }.commit()
    }

    override fun setStrikes(strikes: Int) {
        prefs.edit().putInt(KEY_STRIKES, strikes).commit()
    }

    override fun setGpuRunning(running: Boolean) {
        prefs.edit().putInt(KEY_RUNNING_PID, if (running) android.os.Process.myPid() else 0).commit()
    }

    /** The app died while the GPU was drawing: find out why, once. */
    private fun settleLastProcess(prefs: android.content.SharedPreferences) {
        val pid = prefs.getInt(KEY_RUNNING_PID, 0)
        if (pid == 0) return
        val reason = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                context.getSystemService(ActivityManager::class.java)
                    ?.getHistoricalProcessExitReasons(context.packageName, pid, 1)?.firstOrNull()?.reason
            }.getOrNull()
        } else {
            null
        }
        val strikes = ImageGenSpeedTest.strikesForExit(reason)
        org.fossistant.assistant.util.AppLogger.w("ImageGenEngine", "The app ended during a GPU picture (reason $reason): $strikes strike(s)")
        prefs.edit().putInt(KEY_RUNNING_PID, 0).putInt(KEY_STRIKES, prefs.getInt(KEY_STRIKES, 0) + strikes).commit()
    }

    private companion object {
        /** Raise when a new model or libsd_jni.so changes the speeds. */
        const val TEST_VERSION = 1
        const val KEY_SYSTEM = "system"
        const val KEY_GPU_MS = "gpu_ms"
        const val KEY_GPU_RUNS = "gpu_runs"
        const val KEY_CPU_MS = "cpu_ms_"
        const val KEY_STRIKES = "gpu_strikes"
        const val KEY_RUNNING_PID = "gpu_running_pid"
    }
}
