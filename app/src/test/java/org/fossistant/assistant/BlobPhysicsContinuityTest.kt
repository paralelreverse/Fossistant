package org.fossistant.assistant

import org.fossistant.assistant.ui.components.BLOB_RING_COUNT
import org.fossistant.assistant.ui.components.BlobActivityState
import org.fossistant.assistant.ui.components.BlobPhysics
import org.fossistant.assistant.ui.components.organicWave
import org.fossistant.assistant.ui.components.rippleWavePhase
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin

class BlobPhysicsContinuityTest {

    private companion object {
        const val DT = 1f / 60f
        const val TWO_PI_F = (2.0 * PI).toFloat()
        const val DEG_TO_RAD = (PI / 180.0)
    }

    private fun chordDistance(aRad: Double, bRad: Double): Double =
        hypot(cos(aRad) - cos(bRad), sin(aRad) - sin(bRad))

    private fun assertFrameSmooth(
        prevBubble: Float, currBubble: Float,
        prevCloud: Float, currCloud: Float,
        prevStar: Float, currStar: Float,
        prevGlass: Float, currGlass: Float,
        prevSweepDeg: Float, currSweepDeg: Float,
        prevScale: Float, currScale: Float,
        prevDistortion: Float, currDistortion: Float,
        prevMorphPhase: Double, currMorphPhase: Double,
        label: String
    ) {
        assertTrue("$label bubbleAngle out of [0, 2π): $currBubble", currBubble in 0f..<TWO_PI_F)
        assertTrue("$label cloudAngle out of [0, 2π): $currCloud", currCloud in 0f..<TWO_PI_F)
        assertTrue("$label starOrbitAngle out of [0, 2π): $currStar", currStar in 0f..<TWO_PI_F)
        assertTrue("$label glassLobeAngle out of [0, 2π): $currGlass", currGlass in 0f..<TWO_PI_F)
        assertTrue("$label sweepDeg out of [0, 360): $currSweepDeg", currSweepDeg in 0f..<360f)

        assertTrue("$label bubbleAngle jumped", chordDistance(currBubble.toDouble(), prevBubble.toDouble()) < 0.08)
        assertTrue("$label cloudAngle jumped", chordDistance(currCloud.toDouble(), prevCloud.toDouble()) < 0.08)
        assertTrue("$label starOrbitAngle jumped", chordDistance(currStar.toDouble(), prevStar.toDouble()) < 0.08)
        assertTrue("$label glassLobeAngle jumped", chordDistance(currGlass.toDouble(), prevGlass.toDouble()) < 0.08)
        assertTrue(
            "$label sweepDeg jumped",
            chordDistance(currSweepDeg * DEG_TO_RAD, prevSweepDeg * DEG_TO_RAD) < 0.08
        )
        assertTrue("$label scale jumped: $prevScale -> $currScale", abs(currScale - prevScale) < 0.035f)
        assertTrue(
            "$label distortion jumped: $prevDistortion -> $currDistortion",
            abs(currDistortion - prevDistortion) < 0.02f
        )

        val prevPhase = prevMorphPhase * 0.85 + 0.6
        val currPhase = currMorphPhase * 0.85 + 0.6
        for (k in 0 until 6) {
            val t = (k * (2.0 * PI / 6.0)).toFloat()
            val wPrev = organicWave(t, prevPhase, 3)
            val wCurr = organicWave(t, currPhase, 3)
            assertTrue("$label organicWave jumped at angle idx $k: $wPrev -> $wCurr", abs(wCurr - wPrev) < 0.08f)
        }
    }

    @Test
    fun idleAndReasoningOrbitsNeverSnapAcrossFullRevolutions() {
        val physics = BlobPhysics()

        // 180s in IDLE (>7 revolutions of the 25.7s old reset period)
        physics.state = BlobActivityState.IDLE
        physics.step(DT)
        var minBubble = physics.bubbleAngle
        var maxBubble = physics.bubbleAngle
        var bubbleWraps = 0

        for (frame in 1 until 10_800) {
            val pBubble = physics.bubbleAngle
            val pCloud = physics.cloudAngle
            val pStar = physics.starOrbitAngle
            val pGlass = physics.glassLobeAngle
            val pSweep = physics.sweepDeg
            val pScale = physics.scale
            val pDist = physics.distortion
            val pMorph = physics.morphPhase

            physics.step(DT)

            if (physics.bubbleAngle < pBubble) bubbleWraps++
            minBubble = minOf(minBubble, physics.bubbleAngle)
            maxBubble = maxOf(maxBubble, physics.bubbleAngle)

            assertFrameSmooth(
                pBubble, physics.bubbleAngle,
                pCloud, physics.cloudAngle,
                pStar, physics.starOrbitAngle,
                pGlass, physics.glassLobeAngle,
                pSweep, physics.sweepDeg,
                pScale, physics.scale,
                pDist, physics.distortion,
                pMorph, physics.morphPhase,
                label = "IDLE frame $frame"
            )
        }
        assertTrue("IDLE should wrap bubbleAngle multiple times, saw $bubbleWraps (range $minBubble..$maxBubble)", bubbleWraps >= 4)

        // 60s in AI_REASONING (12x the old 5s reset period)
        physics.state = BlobActivityState.AI_REASONING
        var reasoningWraps = 0
        for (frame in 0 until 3_600) {
            val pBubble = physics.bubbleAngle
            val pCloud = physics.cloudAngle
            val pStar = physics.starOrbitAngle
            val pGlass = physics.glassLobeAngle
            val pSweep = physics.sweepDeg
            val pScale = physics.scale
            val pDist = physics.distortion
            val pMorph = physics.morphPhase

            physics.step(DT)

            if (physics.bubbleAngle < pBubble) reasoningWraps++
            assertFrameSmooth(
                pBubble, physics.bubbleAngle,
                pCloud, physics.cloudAngle,
                pStar, physics.starOrbitAngle,
                pGlass, physics.glassLobeAngle,
                pSweep, physics.sweepDeg,
                pScale, physics.scale,
                pDist, physics.distortion,
                pMorph, physics.morphPhase,
                label = "AI_REASONING frame $frame"
            )
        }
        assertTrue("AI_REASONING should wrap bubbleAngle multiple times, saw $reasoningWraps", reasoningWraps >= 6)
    }

    @Test
    fun ripplesStayContinuousAcrossFlowWrapsOutwardAndInward() {
        val physics = BlobPhysics()
        physics.showRings = true

        // Outward ripples (AI_TALKING)
        physics.state = BlobActivityState.AI_TALKING
        physics.ttsLevel = 0.6f
        physics.step(DT)
        var outwardWraps = 0
        var maxOutwardNonWrapWaveDelta = 0f
        for (frame in 1 until 1_200) {
            val prevFlow = physics.ringFlow
            val prevMorph = physics.morphPhase
            physics.step(DT)
            val currFlow = physics.ringFlow
            val currMorph = physics.morphPhase

            assertTrue("ringFlow out of [0, 1): $currFlow", currFlow in 0f..<1f)

            if (prevFlow > 0.85f && currFlow < 0.15f) {
                outwardWraps++
                // Surviving physical rings shift index i -> i + 1
                for (i in 0 until BLOB_RING_COUNT - 1) {
                    val prevPos = (i + prevFlow) / BLOB_RING_COUNT
                    val currPos = (i + 1 + currFlow) / BLOB_RING_COUNT
                    assertTrue("Outward wrap pos jumped: $prevPos -> $currPos", abs(currPos - prevPos) < 0.02f)

                    val prevStrength = (prevPos / 0.12f).coerceAtMost(1f) * (1f - prevPos).pow(1.4f)
                    val currStrength = (currPos / 0.12f).coerceAtMost(1f) * (1f - currPos).pow(1.4f)
                    assertTrue("Outward wrap strength jumped", abs(currStrength - prevStrength) < 0.05f)

                    val wPrev = organicWave(0.7f, rippleWavePhase(prevMorph, prevPos, BLOB_RING_COUNT), 5)
                    val wCurr = organicWave(0.7f, rippleWavePhase(currMorph, currPos, BLOB_RING_COUNT), 5)
                    val delta = abs(wCurr - wPrev)
                    assertTrue("Outward wrap wave snapped: $wPrev -> $wCurr", delta < 0.08f && delta <= maxOutwardNonWrapWaveDelta + 0.005f)
                }
                val spawnPos = currFlow / BLOB_RING_COUNT
                val spawnAlpha = (spawnPos / 0.12f).coerceAtMost(1f) * (1f - spawnPos).pow(1.4f)
                assertTrue("Newly spawned inner ring alpha should fade in cleanly: $spawnAlpha", spawnAlpha < 0.2f)
            } else {
                for (i in 0 until BLOB_RING_COUNT) {
                    val prevPos = (i + prevFlow) / BLOB_RING_COUNT
                    val currPos = (i + currFlow) / BLOB_RING_COUNT
                    val wPrev = organicWave(0.7f, rippleWavePhase(prevMorph, prevPos, BLOB_RING_COUNT), 5)
                    val wCurr = organicWave(0.7f, rippleWavePhase(currMorph, currPos, BLOB_RING_COUNT), 5)
                    maxOutwardNonWrapWaveDelta = maxOf(maxOutwardNonWrapWaveDelta, abs(wCurr - wPrev))
                }
            }
        }
        assertTrue("Expected >= 3 outward ringFlow wraps, got $outwardWraps", outwardWraps >= 3)

        // Inward ripples (USER_TALKING)
        physics.state = BlobActivityState.USER_TALKING
        physics.micLevel = 0.7f
        // Let ringDirection flip and stabilize inward
        repeat(120) { physics.step(DT) }

        var inwardWraps = 0
        var maxInwardNonWrapWaveDelta = 0f
        for (frame in 0 until 1_200) {
            val prevFlow = physics.ringFlow
            val prevMorph = physics.morphPhase
            physics.step(DT)
            val currFlow = physics.ringFlow
            val currMorph = physics.morphPhase

            assertTrue("ringFlow out of [0, 1): $currFlow", currFlow in 0f..<1f)

            if (prevFlow < 0.15f && currFlow > 0.85f) {
                inwardWraps++
                // Surviving physical rings shift index (i + 1) -> i
                for (i in 0 until BLOB_RING_COUNT - 1) {
                    val prevPos = (i + 1 + prevFlow) / BLOB_RING_COUNT
                    val currPos = (i + currFlow) / BLOB_RING_COUNT
                    assertTrue("Inward wrap pos jumped: $prevPos -> $currPos", abs(currPos - prevPos) < 0.02f)

                    val prevStrength = (prevPos / 0.12f).coerceAtMost(1f) * (1f - prevPos).pow(1.4f)
                    val currStrength = (currPos / 0.12f).coerceAtMost(1f) * (1f - currPos).pow(1.4f)
                    assertTrue("Inward wrap strength jumped", abs(currStrength - prevStrength) < 0.05f)

                    val wPrev = organicWave(1.3f, rippleWavePhase(prevMorph, prevPos, BLOB_RING_COUNT), 5)
                    val wCurr = organicWave(1.3f, rippleWavePhase(currMorph, currPos, BLOB_RING_COUNT), 5)
                    val delta = abs(wCurr - wPrev)
                    assertTrue("Inward wrap wave snapped: $wPrev -> $wCurr", delta < 0.08f && delta <= maxInwardNonWrapWaveDelta + 0.005f)
                }
                val outerSpawnPos = ((BLOB_RING_COUNT - 1) + currFlow) / BLOB_RING_COUNT
                val outerSpawnAlpha = (outerSpawnPos / 0.12f).coerceAtMost(1f) * (1f - outerSpawnPos).pow(1.4f)
                assertTrue("Outer ring entering inward should fade cleanly: $outerSpawnAlpha", outerSpawnAlpha < 0.2f)
            } else {
                for (i in 0 until BLOB_RING_COUNT) {
                    val prevPos = (i + prevFlow) / BLOB_RING_COUNT
                    val currPos = (i + currFlow) / BLOB_RING_COUNT
                    val wPrev = organicWave(1.3f, rippleWavePhase(prevMorph, prevPos, BLOB_RING_COUNT), 5)
                    val wCurr = organicWave(1.3f, rippleWavePhase(currMorph, currPos, BLOB_RING_COUNT), 5)
                    maxInwardNonWrapWaveDelta = maxOf(maxInwardNonWrapWaveDelta, abs(wCurr - wPrev))
                }
            }
        }
        assertTrue("Expected >= 3 inward ringFlow wraps, got $inwardWraps", inwardWraps >= 3)
    }

    @Test
    fun stateTransitionsReducedMotionAndLongUptimeStaySmooth() {
        val physics = BlobPhysics()
        val states = listOf(
            BlobActivityState.IDLE,
            BlobActivityState.AI_REASONING,
            BlobActivityState.AI_TALKING,
            BlobActivityState.USER_TALKING,
            BlobActivityState.IDLE
        )
        physics.step(DT)

        for (reduced in listOf(false, true)) {
            physics.reducedMotion = reduced
            for (s in states) {
                physics.state = s
                physics.ttsLevel = if (s == BlobActivityState.AI_TALKING) 0.5f else 0f
                physics.micLevel = if (s == BlobActivityState.USER_TALKING) 0.5f else 0f

                for (frame in 0 until 180) {
                    val pBubble = physics.bubbleAngle
                    val pCloud = physics.cloudAngle
                    val pStar = physics.starOrbitAngle
                    val pGlass = physics.glassLobeAngle
                    val pSweep = physics.sweepDeg
                    val pScale = physics.scale
                    val pDist = physics.distortion
                    val pMorph = physics.morphPhase

                    physics.step(DT)

                    assertFrameSmooth(
                        pBubble, physics.bubbleAngle,
                        pCloud, physics.cloudAngle,
                        pStar, physics.starOrbitAngle,
                        pGlass, physics.glassLobeAngle,
                        pSweep, physics.sweepDeg,
                        pScale, physics.scale,
                        pDist, physics.distortion,
                        pMorph, physics.morphPhase,
                        label = "state=$s reduced=$reduced frame=$frame"
                    )
                }
            }
        }

        // Verify typing kick + decay stays bounded and smooth on subsequent frames
        physics.reducedMotion = false
        physics.state = BlobActivityState.USER_TALKING
        physics.micLevel = 0.2f
        physics.kickTyping()
        physics.step(DT)
        assertTrue("scale out of bounds after kickTyping: ${physics.scale}", physics.scale in 0.9f..1.3f)
        repeat(60) { frame ->
            val pScale = physics.scale
            val pDist = physics.distortion
            physics.step(DT)
            assertTrue("post-kick scale jumped at frame $frame", abs(physics.scale - pScale) < 0.02f)
            assertTrue("post-kick distortion jumped at frame $frame", abs(physics.distortion - pDist) < 0.02f)
        }

        // Long-uptime Double precision check (phase ~ 100,000 rad)
        val longPhaseA = 100_000.0
        val longPhaseB = longPhaseA + (0.55 * DT)
        for (k in 0 until 6) {
            val t = (k * (2.0 * PI / 6.0)).toFloat()
            val wA = organicWave(t, longPhaseA, 3)
            val wB = organicWave(t, longPhaseB, 3)
            assertTrue("Long-uptime organicWave imprecise or jumped at idx $k: $wA -> $wB", abs(wB - wA) < 0.08f)
        }
    }
}
