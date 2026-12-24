package com.zcshou.gogogo.run.diagnostics

import com.zcshou.gogogo.run.diagnostics.LocationReport.Source.*
import com.zcshou.gogogo.run.engine.TrackMathUtils.LatLng
import org.junit.Assert.*
import org.junit.Test

class DiagnosticChecksTest {
    private fun point(time: Long, offset: Double = 0.0, mock: Boolean = true) =
        CachePoint(LatLng(25.123456 + offset, 110.765432), LocationReport.Fix(time, 6f, mock))

    @Test fun onlyNewMockFixesSuggestActivityAfterStop() {
        fun check(at: Long, mock: Boolean) = Continuity.release(30_000, mapOf(GPS to point(at, mock = mock)), 40_000)
        assertTrue(check(30_000, true).contains("旧模拟"))
        assertTrue(check(30_001, true).contains("仍有新的"))
        assertTrue(check(30_001, false).contains("无模拟标记"))
        assertTrue(check(40_001, true).contains("暂不能确认"))
        assertTrue(check(29_000, false).contains("暂不能确认"))
    }

    @Test fun ignoresStaleAndAsynchronousPositions() {
        fun check(at: Long) = Continuity.divergent(mapOf(GPS to point(40_000), FUSED to point(at, 0.01)), 40_000)
        assertTrue(check(1_000).isEmpty())
        assertTrue(check(34_000).isEmpty())
        assertEquals(listOf("GPS/Fused"), check(39_000))
    }

    @Test fun distinguishesSamplerDelayAndStaleFix() {
        val track = Continuity(20_000)
        track.observe(22_000, mapOf(GPS to point(14_000)))
        track.observe(32_000, emptyMap())
        val text = track.summary()
        assertTrue(text.contains("无可用时间 1"))
        assertTrue(text.contains("超过 5 秒 1 次"))
        assertTrue(text.contains("10000 ms"))
        assertFalse(text.contains("25.123456"))
    }

    @Test fun longestGapAndRemovalAreSessionScoped() {
        var now = 1000L
        val journal = InjectionJournal { now }
        val channel = InjectionJournal.Channel.GPS
        journal.start()
        journal.written(channel)
        now += 8000
        journal.written(channel)
        journal.removed(channel, true)
        assertNull(journal.snapshot().channels[channel]?.release)
        journal.stop()
        journal.removed(channel, false)
        journal.removed(channel, true)
        val record = journal.snapshot().channels.getValue(channel)
        assertEquals(8000L, record.longestGap)
        assertTrue(record.release!!.contains("未确认"))
        journal.start()
        assertTrue(journal.snapshot().channels.isEmpty())
    }

    @Test fun zeroSatellitesIsDifferentFromNoCallback() {
        val zero = SkyFix(1000, 0, 0, null).description(3000)
        assertTrue(zero.contains("可见 0"))
        assertTrue(zero.contains("平均 未知"))
        assertTrue(zero.contains("2 秒前"))
        val empty = SatelliteMonitor.View("", "", null, null)
        val journal = InjectionJournal { 3000 }.snapshot()
        val text = Continuity.findings(3000, journal, emptyMap(), empty, emptyList())
        assertTrue(text.contains("无卫星样本"))
        assertFalse(text.contains("可见 0"))
    }

    @Test fun exportContainsDiagnosticCardsButNoRawLocations() {
        val report = LocationReport("复查", listOf("GPS"), "", "V3",
            CacheTrends.distances(mapOf(GPS to point(10), NETWORK to point(10, 0.01))),
            "", listOf("GNSS", "阶段对比", "系统环境"))
        val text = report.text()
        for (label in report.details) assertTrue(text.contains(label))
        assertFalse(text.contains("25.123456"))
        assertFalse(text.contains("110.765432"))
    }
}
