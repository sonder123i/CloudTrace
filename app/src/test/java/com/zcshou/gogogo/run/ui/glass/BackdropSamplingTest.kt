package com.zcshou.gogogo.run.ui.glass

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackdropSamplingTest {
    @Test fun slowReadbackBacksOffImmediatelyAndRecoversGradually() {
        val sampling = BackdropSampling()
        sampling.record(0)
        assertEquals(8L, sampling.intervalMs)
        sampling.record(10)
        assertEquals(80L, sampling.intervalMs)
        sampling.record(1)
        assertTrue(sampling.intervalMs in 9L..79L)
        sampling.record(500)
        assertEquals(120L, sampling.intervalMs)
        repeat(25) { sampling.record(1) }
        assertEquals(8L, sampling.intervalMs)
    }
}
