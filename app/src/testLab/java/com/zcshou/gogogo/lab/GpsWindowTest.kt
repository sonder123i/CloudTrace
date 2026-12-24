package com.zcshou.gogogo.lab

import org.junit.Test
import org.junit.Assert.*

class GpsWindowTest {
    private val w = GpsWindow(10000).apply { satelliteListener = true }
    private fun signal() {
        for (i in 28L..30L) w.fix(i * 1000, i * 1000, false, 8f)
    }

    @Test fun requiresFreshUsedSatellites() {
        signal()
        assertFalse(w.ready(30000))
        assertTrue(w.result(30000).contains("没有卫星回调"))
        w.satellites(30000, 9, 0)
        assertFalse(w.ready(30000))
        assertTrue(w.result(30000).contains("未报告"))
        w.satellites(31000, 9, 4)
        assertTrue(w.ready(31000))
        assertFalse(w.ready(37000))
    }

    @Test fun excludesDuplicateFutureAndStale() {
        w.fix(9000,12000,false,4f)
        w.fix(17000,12000,false,4f)
        w.fix(12000,19000,false,4f)
        w.fix(18000,19000,false,4f)
        w.fix(18000,19000,false,4f)
        assertEquals(1,w.fixes)
        assertEquals(4,w.rejected)
    }

    @Test fun mockCannotCountAsRecovered() {
        signal()
        w.satellites(30000, 10, 7)
        w.fix(31000,31000,true,2f)
        assertFalse(w.ready(31000))
        assertTrue(w.result(31000).contains("模拟标记"))
        assertEquals(3,w.fixes)
    }

    @Test fun reportsClockMismatchWithoutSilentlyAcceptingSamples() {
        w.fix(70000, 20000, false, 6f, 12)
        w.fix(70000, 22000, false, 6f, 2012)
        assertTrue(w.result(22000).contains("时间异常"))
        assertTrue(w.summary(22000).contains("时间超前 1"))
        assertTrue(w.summary(22000).contains("重复 1"))
        assertEquals(0,w.fixes)
    }

    @Test fun requestsAtMostOneRetry() {
        assertFalse(w.retryOnce(39999))
        assertTrue(w.retryOnce(40000))
        assertFalse(w.retryOnce(50000))
        assertTrue(w.result(70000).contains("未收到"))
    }

    @Test fun noSuccessOnMissingAccuracyOrOldSky() {
        signal()
        w.satellites(16000, 13, 9)
        assertFalse(w.ready(30000))
        w.satellites(30000, 13, 9)
        w.fix(31000,31000,false,null)
        assertFalse(w.ready(31000))
    }

    @Test fun freshMonotonicFixesDoNotMaskBrokenWallTime() {
        repeat(7) { n ->
            val time = 11000L + 3000L * n
            w.fix(time, time + 1, false, 0.01f, 1798093212112L)
            w.satellites(time + 1, 11, 7)
        }
        assertTrue(w.result(31000).contains("系统时钟不一致"))
        assertTrue(w.summary(31000).contains("待核实"))
        assertTrue(w.summary(31000).contains("超过 30 秒：7 次"))
    }
}
