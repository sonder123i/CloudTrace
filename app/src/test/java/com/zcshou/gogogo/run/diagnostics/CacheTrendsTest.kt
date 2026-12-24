package com.zcshou.gogogo.run.diagnostics

import com.zcshou.gogogo.run.diagnostics.LocationReport.Fix
import com.zcshou.gogogo.run.diagnostics.LocationReport.Source.FUSED
import com.zcshou.gogogo.run.diagnostics.LocationReport.Source.GPS
import com.zcshou.gogogo.run.diagnostics.LocationReport.Source.NETWORK
import com.zcshou.gogogo.run.engine.TrackMathUtils.LatLng
import org.junit.Assert.*
import org.junit.Test

class CacheTrendsTest {
    private val start = 20_000_000L
    private fun point(offset: Long, north: Double = 0.0, mock: Boolean = true) =
        CachePoint(LatLng(25.123456 + north, 110.765432), Fix(start + offset, 6f, mock))

    @Test fun distancesIncludeAllPairsWithoutCoordinates() {
        val distances = CacheTrends.distances(mapOf(
            GPS to point(0), NETWORK to point(0, 0.001), FUSED to point(0, 0.003)
        ))
        assertTrue(distances.contains("GPS ↔ Network   111 m"))
        assertTrue(distances.contains("GPS ↔ Fused   334 m"))
        assertTrue(distances.contains("Network ↔ Fused   222 m"))
        assertFalse(distances.contains("25.123456"))
        assertFalse(distances.contains("110.765432"))
    }

    @Test fun missingProviderIsNotZeroDistance() {
        val text = CacheTrends.distances(mapOf(GPS to point(0), NETWORK to point(0)))
        assertTrue(text.contains("GPS ↔ Network   0 m"))
        assertTrue(text.contains("GPS ↔ Fused   暂无对比"))
    }

    @Test fun staleFusedIsComparedToBaselineButNotCountedAsMovement() {
        val old = point(-18_000_000, mock = false)
        val history = CacheTrends(mapOf(FUSED to old, NETWORK to point(0, 0.001, false)), start)
        for (i in 1..5) {
            val offset = i * 2_000L
            history.observe(mapOf(GPS to point(offset, 0.002 + i * 0.00005), FUSED to old), start + offset)
        }
        val summary = history.summary()
        assertTrue(summary.contains("Fused 距启动前 Network  111 m"))
        assertTrue(summary.contains("5小时前·无标记"))
        assertTrue(summary.contains("更新 4 次  ·  位移 ≥3 m 共 4 次"))
        assertTrue(summary.contains("更新 0 次  ·  位移 ≥3 m 共 0 次"))
    }

    @Test fun registrationJumpIsExcludedAndStationaryUpdatesAreCounted() {
        val history = CacheTrends(mapOf(GPS to point(0, mock = false)), start)
        history.observe(mapOf(GPS to point(2_000, 0.006)), start + 2_000)
        history.observe(mapOf(GPS to point(4_000, 0.006)), start + 4_000)
        assertTrue(history.summary().contains("更新 1 次  ·  位移 ≥3 m 共 0 次"))
    }

    @Test fun gapsRegressionsAndSourceSwitchesAreNotMovement() {
        val history = CacheTrends(emptyMap(), start)
        history.observe(mapOf(GPS to point(2_000)), start + 2_000)
        history.observe(mapOf(GPS to point(1_000, 0.001)), start + 4_000)
        history.observe(emptyMap(), start + 6_000)
        history.observe(mapOf(GPS to point(8_000)), start + 8_000)
        history.observe(mapOf(GPS to point(10_000, 0.002, false)), start + 10_000)
        history.observe(mapOf(GPS to point(20_000, 0.005, false)), start + 20_000)
        assertFalse(history.summary().contains("位移 ≥3 m"))
    }

    @Test fun windowEvictsOldSamplesAndReportContainsOnlyAggregates() {
        val history = CacheTrends(emptyMap(), start)
        for (i in 1..40) {
            val offset = i * 2_000L
            history.observe(mapOf(GPS to point(offset)), start + offset)
        }
        val report = LocationReport.render(
            "Test", "精确", true, emptyList(), InjectionJournal { start }.snapshot(),
            start + 80_000, 1_780_000_000_000L, CacheTrends.distances(mapOf(GPS to point(0))), history.summary()
        ).text()
        assertTrue(report.contains("GPS   5  /  5  /  5  /  5  /  5  /  5"))
        assertTrue(report.contains("更新 30 次"))
        assertFalse(report.contains("25.123456"))
        assertFalse(report.contains("110.765432"))
        history.observe(emptyMap(), start + 150_000)
        assertFalse(history.summary().contains("位移 ≥3 m"))
    }
}
