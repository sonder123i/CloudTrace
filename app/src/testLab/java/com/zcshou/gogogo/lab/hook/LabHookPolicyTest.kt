package com.zcshou.gogogo.lab.hook

import org.junit.Assert.*
import org.junit.Test

class LabHookPolicyTest {
    @Test fun onlyCampusAppsAreTargeted() {
        assertTrue(LabHookPolicy.isTarget("com.zjwh.android_wh_physicalfitness"))
        assertTrue(LabHookPolicy.isTarget("com.lptiyu.tanke"))
        assertFalse(LabHookPolicy.isTarget("com.zcshou.gogogo.lab"))
        assertFalse(LabHookPolicy.isTarget("com.tencent.mm"))
    }

    @Test fun syntheticConstellationIsFull() {
        val sats = LabHookPolicy.satellites(1_700_000_000L)
        assertEquals(LabHookPolicy.SATELLITE_COUNT, sats.size)
        assertEquals(LabHookPolicy.GPS_COUNT, sats.count { it.constellation == LabHookPolicy.GNSS_CONSTELLATION_GPS })
        assertEquals(LabHookPolicy.BEIDOU_COUNT, sats.count { it.constellation == LabHookPolicy.GNSS_CONSTELLATION_BEIDOU })
        assertTrue(sats.all { it.cn0DbHz in 28f..45f })
        assertTrue(sats.all { it.basebandCn0DbHz < it.cn0DbHz + 0.01f })
        assertTrue(sats.map { it.prn to it.constellation }.toSet().size == sats.size)
    }

    @Test fun weakStatusIsDetected() {
        assertTrue(LabHookPolicy.looksWeak(0, 0))
        assertTrue(LabHookPolicy.looksWeak(5, 2))
        assertTrue(LabHookPolicy.looksWeak(15, 3))
        assertFalse(LabHookPolicy.looksWeak(15, 10))
        assertFalse(LabHookPolicy.looksWeak(LabHookPolicy.SATELLITE_COUNT, LabHookPolicy.MIN_USED_IN_FIX))
    }
}
