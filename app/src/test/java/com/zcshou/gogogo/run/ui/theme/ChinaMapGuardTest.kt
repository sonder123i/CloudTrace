package com.zcshou.gogogo.run.ui.theme

import com.zcshou.gogogo.run.engine.TrackMathUtils.LatLng
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChinaMapGuardTest {

    @Test
    fun acceptsDomesticCoordinates() {
        assertTrue(ChinaMapGuard.isInsideChina(39.9042, 116.4074)) // 北京
        assertTrue(ChinaMapGuard.isInsideChina(18.2528, 109.5119)) // 三亚
        assertTrue(ChinaMapGuard.isInsideChina(45.8038, 126.5350)) // 哈尔滨
        assertTrue(ChinaMapGuard.isInsideChina(39.4677, 75.9898))  // 喀什
        assertTrue(ChinaMapGuard.isInsideChina(22.3193, 114.1694)) // 香港
        assertTrue(ChinaMapGuard.isInsideChina(25.0330, 121.5654)) // 台北
    }

    @Test
    fun rejectsOverseasAndInvalidCoordinates() {
        assertFalse(ChinaMapGuard.isInsideChina(0.0, 0.0))          // 脏点
        assertFalse(ChinaMapGuard.isInsideChina(37.4220, -122.0841)) // Android 模拟器默认美国加州
        assertFalse(ChinaMapGuard.isInsideChina(35.6762, 139.6503))  // 东京
        assertFalse(ChinaMapGuard.isInsideChina(Double.NaN, 116.4))
        assertFalse(ChinaMapGuard.isInsideChina(39.9, Double.POSITIVE_INFINITY))
    }

    @Test
    fun filtersDirtyPointsBeforeBuildingBounds() {
        val raw = listOf(
            LatLng(39.9042, 116.4074),
            LatLng(0.0, 0.0),
            LatLng(37.4220, -122.0841),
            LatLng(39.9092, 116.4124)
        )
        val filtered = ChinaMapGuard.filterChinaPoints(raw)
        assertEquals(2, filtered.size)
        assertTrue(filtered.all { ChinaMapGuard.isInsideChina(it.lat, it.lng) })
    }

    @Test
    fun fallsBackToBeijingWhenOutOfChina() {
        assertEquals(
            ChinaMapGuard.DEFAULT_LAT to ChinaMapGuard.DEFAULT_LNG,
            ChinaMapGuard.safeCenterOrFallback(37.4220, -122.0841)
        )
        assertEquals(
            31.2304 to 121.4737,
            ChinaMapGuard.safeCenterOrFallback(31.2304, 121.4737)
        )
    }
}
