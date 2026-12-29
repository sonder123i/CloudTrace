package com.zcshou.gogogo.lab.hook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.floor

class LabGaitTest {
    @Test fun configDefaultsAndParses() {
        val defaults = LabGaitConfig.parse("")
        assertTrue(defaults.enabled)
        assertEquals(LabGaitState.DEFAULT_CADENCE, defaults.cadenceSpm)

        val off = LabGaitConfig.parse("enabled=0\ncadence=180\n")
        assertFalse(off.enabled)
        assertEquals(180, off.cadenceSpm)

        val clamped = LabGaitConfig.parse("enabled=1\ncadence=999\n")
        assertEquals(LabGaitState.MAX_CADENCE, clamped.cadenceSpm)

        val roundTrip = LabGaitConfig.parse(LabGaitConfig.serialize(LabGaitState(true, 186)))
        assertTrue(roundTrip.enabled)
        assertEquals(186, roundTrip.cadenceSpm)
    }

    @Test fun stepsTrackCadence() {
        val steps = LabGaitEngine.stepsAt(60.0, 176.0)
        assertTrue("steps=$steps", steps in 175.0..177.0)
        assertTrue(LabGaitEngine.stepsAt(10.0, 176.0) > LabGaitEngine.stepsAt(5.0, 176.0))
    }

    @Test fun accelerometerHasOnePeakPerStep() {
        val cadence = 176.0
        val durationSec = 10.0
        for (hz in listOf(15.0, 50.0)) {
            val samples = IntArray((durationSec * hz).toInt()) { i ->
                val t = i / hz
                LabGaitEngine.accelerometer(LabGaitEngine.stepsAt(t, cadence))[2].toInt()
            }
            var peaks = 0
            for (i in 1 until samples.size - 1) {
                if (samples[i] > 14 && samples[i] >= samples[i - 1] && samples[i] > samples[i + 1]) {
                    peaks++
                }
            }
            val expected = cadence / 60.0 * durationSec
            assertTrue(
                "hz=$hz peaks=$peaks expected=$expected",
                peaks.toDouble() in (expected - 4.0)..(expected + 4.0),
            )
        }
    }

    @Test fun stepCounterAndDetectorStayAligned() {
        val steps = LabGaitEngine.stepsAt(12.34, 176.0)
        val base = 500.0
        val counter = LabGaitEngine.stepCounter(steps, base)
        assertEquals((base + floor(steps)).toFloat(), counter, 0.001f)
        assertEquals(1f, LabGaitEngine.stepDetector(), 0.001f)
        assertTrue(LabGaitEngine.stepCounter(LabGaitEngine.stepsAt(13.0, 176.0), base) > counter)
    }
}
