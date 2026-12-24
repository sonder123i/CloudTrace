package com.zcshou.gogogo.run.diagnostics

import com.zcshou.gogogo.run.diagnostics.InjectionJournal.Channel.GPS
import com.zcshou.gogogo.run.diagnostics.InjectionJournal.Channel.NETWORK
import com.zcshou.gogogo.run.diagnostics.LocationReport.Fix
import com.zcshou.gogogo.run.diagnostics.LocationReport.Reading
import com.zcshou.gogogo.run.diagnostics.LocationReport.Source
import org.junit.Assert.*
import org.junit.Test

class LocationReportTest {
    private var now = 10_000L
    private val journal = InjectionJournal { now }
    private fun render(vararg readings: Reading) = LocationReport.render(
        "Android", "未授权", false, readings.toList(), journal.snapshot(), now, 1_780_000_000_000L
    )

    @Test fun noPermissionAndUnsupportedChannelAreNotEmptyFixes() {
        val report = render(
            Reading(Source.GPS, "已开启 · 无定位权限"),
            Reading(Source.NETWORK, "已关闭 · 暂无缓存"),
            Reading(Source.FUSED, "Android 12 以下无公开接口")
        )
        assertTrue(report.summary.contains("尚未运行"))
        assertTrue(report.summary.contains("未授权"))
        assertTrue(report.channels[0].contains("无定位权限"))
        assertTrue(report.channels[1].contains("暂无缓存"))
        assertTrue(report.channels[2].contains("无公开接口"))
        assertFalse(report.text().contains("0.0 m"))
    }

    @Test fun writeTimeDoesNotReplaceCacheTimeOrMockFlag() {
        journal.start()
        journal.registered(NETWORK)
        journal.written(NETWORK)
        now += 2_000
        val report = render(
            Reading(Source.NETWORK, "已开启", Fix(7_000, 60f, true)),
            Reading(Source.FUSED, "已开启", Fix(1_000, null, false))
        )
        assertTrue(report.channels.first().contains("5 秒前  ·  60.0 m  ·  有模拟标记"))
        assertTrue(report.channels.first().endsWith("2 秒前"))
        assertTrue(report.channels.last().contains("精度未知  ·  无模拟标记"))
        assertFalse(report.channels.last().contains("已注册"))
    }

    @Test fun exceptionsAreCountedWithoutLoggingMessagesAndRecoveryIsVisible() {
        journal.start()
        journal.registered(GPS)
        repeat(50) { journal.failure(GPS, false, SecurityException("private-route 123.456")) }
        journal.suspended()
        val snapshot = journal.snapshot()
        assertEquals(InjectionJournal.State.SUSPENDED, snapshot.state)
        assertEquals(3, snapshot.events.size)
        journal.registered(GPS)
        journal.written(GPS)
        val text = render(Reading(Source.GPS, "已开启 · 暂无缓存")).text()
        assertTrue(text.contains("异常 50 次"))
        assertTrue(text.contains("写入恢复"))
        assertTrue(text.contains("权限异常"))
        assertFalse(text.contains("private-route"))
        assertFalse(text.contains("123.456"))
        assertEquals(0L, snapshot.channels.getValue(GPS).writes)
    }

    @Test fun releasePreservesLastSessionAndRestartClearsIt() {
        journal.start()
        journal.failure(NETWORK, true, IllegalArgumentException())
        journal.registered(GPS)
        journal.written(GPS)
        journal.stop()
        journal.stop()
        journal.written(GPS)
        val ended = journal.snapshot()
        assertEquals(1L, ended.channels.getValue(GPS).writes)
        assertFalse(ended.channels.getValue(GPS).ready)
        assertEquals(1L, ended.channels.getValue(NETWORK).failures)
        assertEquals(1, ended.events.count { it.message.contains("已释放") })
        journal.start()
        assertTrue(journal.snapshot().channels.isEmpty())
    }

    @Test fun historyIsBoundedAndNewestFirst() {
        journal.start()
        repeat(30) {
            now += 1_000
            journal.failure(GPS, false, IllegalArgumentException())
            journal.written(GPS)
        }
        val events = journal.snapshot().events
        assertEquals(12, events.size)
        assertEquals(now, events.first().elapsedMs)
        assertTrue(events.first().message.contains("恢复"))
    }
}
