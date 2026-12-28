package org.fossistant.assistant

import android.app.ApplicationExitInfo
import org.fossistant.assistant.engine.ImageGenHistory
import org.fossistant.assistant.engine.ImageGenHistoryStore
import org.fossistant.assistant.engine.ImageGenSpeedTest
import org.fossistant.assistant.engine.ImageGenSpeedTest.Drawn
import org.fossistant.assistant.engine.ImageGenSpeedTest.Plan
import org.fossistant.assistant.model.HardwareInferenceBackend
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import kotlin.coroutines.cancellation.CancellationException

class ImageGenSpeedTestTest {

    private class FakeStore : ImageGenHistoryStore {
        var gpuMs: Long? = null
        var gpuRuns = 0
        val cpuMs = mutableMapOf<Int, Long>()
        var failures = 0
        var running = false
        var ranOnGpu = false
        override fun read(cpuThreads: Int) = ImageGenHistory(gpuMs, gpuRuns, cpuMs[cpuThreads], failures)
        override fun addTime(onGpu: Boolean, cpuThreads: Int, ms: Long) {
            if (onGpu) {
                gpuMs = minOf(gpuMs ?: ms, ms)
                gpuRuns++
            } else {
                cpuMs[cpuThreads] = minOf(cpuMs[cpuThreads] ?: ms, ms)
            }
        }
        override fun setStrikes(strikes: Int) { failures = strikes }
        override fun setGpuRunning(running: Boolean) {
            this.running = running
            ranOnGpu = ranOnGpu || running
        }
    }

    /** A phone that needs [gpuMs] (one per GPU picture, the last one repeats) or [cpuMs] for a picture. */
    private class Phone(private val gpuMs: List<Long>, private val cpuMs: Long) {
        val store = FakeStore()
        val plans = mutableListOf<Plan>()
        private var gpuPictures = 0

        fun picture(setting: HardwareInferenceBackend = HardwareInferenceBackend.AUTO, threads: Int = 6, textToImage: Boolean = true): String =
            ImageGenSpeedTest.run(store, setting, threads, textToImage) { plan ->
                plans += plan
                assertEquals("the crash marker is set exactly while the GPU works", plan.useGpu, store.running)
                val ms = if (plan.useGpu) gpuMs[minOf(gpuPictures++, gpuMs.lastIndex)] else cpuMs
                Drawn(Unit, plan.useGpu, freshLoad = true, ms = ms)
            }.summary.also { assertFalse(store.running) }
    }

    @Test
    fun `the first two pictures are the test and a faster GPU wins`() {
        val phone = Phone(gpuMs = listOf(23_000), cpuMs = 60_000)
        assertEquals("Here it is (23s on the GPU). I'll draw the next one on the CPU to see which is faster on this phone.", phone.picture())
        assertEquals("Here it is (60s on the CPU). The GPU is faster on this phone (23s against 60s), so I'll use it from now on.", phone.picture())
        assertEquals("Here it is (23s on the GPU).", phone.picture())
        assertEquals(listOf(Plan(true, true), Plan(false, true), Plan(true, false)), phone.plans)
    }

    @Test
    fun `a GPU that was close gets a second try, a much slower one doesn't`() {
        val close = Phone(gpuMs = listOf(70_000, 40_000), cpuMs = 60_000)
        close.picture()
        assertTrue(close.picture().endsWith("I'll draw the next one on the GPU to see which is faster on this phone."))
        assertTrue(close.picture().endsWith("The GPU is faster on this phone (40s against 60s), so I'll use it from now on."))
        assertEquals("Here it is (40s on the GPU).", close.picture())

        val slow = Phone(gpuMs = listOf(200_000), cpuMs = 60_000)
        slow.picture()
        assertTrue(slow.picture().endsWith("The CPU is faster on this phone (60s against 200s), so I'll use it from now on."))
        assertEquals("Here it is (60s on the CPU).", slow.picture())

        val stillSlower = Phone(gpuMs = listOf(70_000), cpuMs = 60_000)
        repeat(3) { stillSlower.picture() }
        assertEquals("Here it is (60s on the CPU).", stillSlower.picture())
    }

    @Test
    fun `the user's choice of processor is followed, and its times count`() {
        val phone = Phone(gpuMs = listOf(23_000), cpuMs = 60_000)
        assertEquals("Here it is (60s on the CPU).", phone.picture(HardwareInferenceBackend.CPU))
        assertEquals("Here it is (23s on the GPU).", phone.picture(HardwareInferenceBackend.GPU))
        phone.picture()
        assertEquals(Plan(useGpu = true, measure = false), phone.plans.last())
    }

    @Test
    fun `photo edits and other thread counts don't mix into the test`() {
        val phone = Phone(gpuMs = listOf(23_000), cpuMs = 60_000)
        assertEquals("Here it is (23s on the GPU).", phone.picture(textToImage = false))
        assertEquals(null, phone.store.gpuMs)
        phone.picture()
        phone.picture(threads = 6)
        phone.picture(threads = 2) // "Limit Compute" was switched on: the CPU needs its own time
        assertEquals(Plan(useGpu = false, measure = true), phone.plans.last())
    }

    @Test
    fun `a failing GPU is replaced by the CPU and given up after two failures`() {
        val store = FakeStore()
        val used = mutableListOf<Boolean>()
        fun picture() = ImageGenSpeedTest.run(store, HardwareInferenceBackend.AUTO, 6, true) { plan ->
            used += plan.useGpu
            if (plan.useGpu) throw IllegalStateException("device lost")
            Drawn("cat", onGpu = false, freshLoad = true, ms = 60_000)
        }
        assertEquals("Here it is (60s on the CPU). The GPU had a problem, so the CPU drew it.", picture().summary)
        assertEquals("cat", picture().value)
        assertEquals("Here it is (60s on the CPU).", picture().summary)
        assertEquals(listOf(true, false, true, false, false), used)
        assertEquals(null, store.gpuMs)
        assertFalse(store.running)
    }

    @Test
    fun `a GPU the engine itself skipped counts as failed, and a good picture clears old failures`() {
        val store = FakeStore()
        val summary = ImageGenSpeedTest.run(store, HardwareInferenceBackend.AUTO, 6, true) {
            Drawn(Unit, onGpu = false, freshLoad = true, ms = 90_000)
        }.summary
        assertTrue(summary, summary.endsWith("so the CPU drew it."))
        assertEquals(1, store.failures)
        assertTrue("the time includes the failed GPU load", store.cpuMs.isEmpty())
        ImageGenSpeedTest.run(store, HardwareInferenceBackend.AUTO, 6, true) { Drawn(Unit, it.useGpu, true, 23_000) }
        assertEquals(0, store.failures)
    }

    @Test
    fun `a stopped picture is neither retried nor held against the GPU`() {
        val store = FakeStore()
        var draws = 0
        try {
            ImageGenSpeedTest.run<Unit>(store, HardwareInferenceBackend.AUTO, 6, true) {
                draws++
                throw CancellationException("stopped")
            }
            fail("must stay cancelled")
        } catch (e: CancellationException) {
            assertEquals("stopped", e.message)
        }
        assertEquals(1, draws)
        assertEquals(0, store.failures)
        assertFalse(store.running)
    }

    @Test
    fun `only the GPU's own crashes switch it off at once`() {
        assertEquals(ImageGenSpeedTest.MAX_STRIKES, ImageGenSpeedTest.strikesForExit(ApplicationExitInfo.REASON_CRASH_NATIVE))
        assertEquals(1, ImageGenSpeedTest.strikesForExit(ApplicationExitInfo.REASON_LOW_MEMORY))
        assertEquals(1, ImageGenSpeedTest.strikesForExit(null))
        assertEquals(0, ImageGenSpeedTest.strikesForExit(ApplicationExitInfo.REASON_USER_REQUESTED))
        val crashed = ImageGenHistory(gpuBestMs = 23_000, gpuRuns = 1, cpuBestMs = 60_000, gpuStrikes = ImageGenSpeedTest.MAX_STRIKES)
        HardwareInferenceBackend.entries.forEach { assertFalse(ImageGenSpeedTest.plan(it, crashed, true).useGpu) }
    }

    @Test
    fun `a picture of one colour is recognised as a GPU failure`() {
        assertTrue(ImageGenSpeedTest.looksBlank(ByteArray(300)))
        assertTrue(ImageGenSpeedTest.looksBlank(ByteArray(300) { listOf(200, 100, 50)[it % 3].toByte() }))
        assertFalse(ImageGenSpeedTest.looksBlank(ByteArray(300).also { it[299] = 40 }))
        assertFalse(ImageGenSpeedTest.looksBlank(ByteArray(300) { (it / 2).toByte() }))
    }
}
