package com.zcshou.gogogo.run.diagnostics

import com.zcshou.gogogo.run.diagnostics.LocationReport.Source
import com.zcshou.gogogo.run.engine.TrackMathUtils
import com.zcshou.gogogo.run.engine.TrackMathUtils.LatLng
import kotlin.math.roundToInt

/** 原始点只留在采样协程内。历史窗口只存时间、是否更新和位移，不留轨迹。 */
internal class CachePoint(val position: LatLng, val fix: LocationReport.Fix)

internal class CacheTrends(
    private val before: Map<Source, CachePoint>,
    private val started: Long
) {
    private class Change(val at: Long, val updated: Boolean, val meters: Double)
    private val recent = Source.values().associateWith { ArrayDeque<Change>() }
    private var previous = emptyMap<Source, CachePoint>()
    private var sampled = started

    // 不把切换模拟时的起点跳变、缺失样本两侧或休眠期间的跨度算作连续移动。
    fun observe(points: Map<Source, CachePoint>, now: Long) {
        for ((source, history) in recent) {
            while (history.isNotEmpty() && now - history.first().at >= 60_000) history.removeFirst()
            val a = previous[source] ?: continue
            val b = points[source] ?: continue
            if (now - sampled !in 1L..5_000L || a.fix.mock != b.fix.mock) continue
            val time = b.fix.elapsedMs
            if (a.fix.elapsedMs <= 0 || time < a.fix.elapsedMs || time > now) continue
            val updated = time > a.fix.elapsedMs
            history.addLast(Change(now, updated, if (updated) distance(a, b) else 0.0))
        }
        previous = points
        sampled = now
    }

    fun summary(): String = buildString {
        appendLine("启动前 → 采样时  ·  已观察 ${(sampled - started) / 1000} 秒")
        for (source in Source.values()) {
            val a = before[source]
            val b = previous[source]
            append("${source.label}  ${describe(a, started)} → ${describe(b, sampled)}")
            if (a != null && b != null) append("  ·  相距 ${distance(a, b).roundToInt()} m")
            appendLine()
        }
        val fused = previous[Source.FUSED]
        if (fused != null) {
            for (source in listOf(Source.GPS, Source.NETWORK)) {
                val base = before[source] ?: continue
                appendLine("Fused 距启动前 ${source.label}  ${distance(fused, base).roundToInt()} m")
            }
        }
        appendLine()
        appendLine("近 60 秒  ·  从早到晚每 10 秒的缓存更新次数")
        for ((source, history) in recent) {
            val bins = IntArray(6) { -1 }
            for (change in history) {
                val index = 5 - ((sampled - change.at) / 10_000).toInt()
                bins[index] = bins[index].coerceAtLeast(0) + if (change.updated) 1 else 0
            }
            append(source.label + "   ")
            appendLine(bins.joinToString("  /  ") { if (it < 0) "–" else it.toString() })
            if (history.isNotEmpty()) {
                val moves = history.count { it.meters >= 3.0 }
                appendLine("更新 ${history.count { it.updated }} 次  ·  位移 ≥3 m 共 $moves 次")
            }
        }
        append("– 表示无可比样本。按缓存时间戳统计，位移可能包含漂移。")
    }

    private fun describe(point: CachePoint?, at: Long): String {
        val fix = point?.fix ?: return "无样本"
        val age = (at - fix.elapsedMs) / 1000
        val time = when {
            fix.elapsedMs <= 0 || fix.elapsedMs > at -> "时间未知"
            age < 60 -> "${age}秒前"
            age < 3600 -> "${age / 60}分前"
            else -> "${age / 3600}小时前"
        }
        return if (fix.mock) "$time·模拟" else "$time·无标记"
    }

    companion object {
        fun distance(a: CachePoint, b: CachePoint) =
            TrackMathUtils.distanceMeters(a.position, b.position)

        fun distances(points: Map<Source, CachePoint>): String = buildString {
            append("当前缓存间距")
            val sources = Source.values()
            for ((i, left) in sources.withIndex()) {
                for (right in sources.drop(i + 1)) {
                    val a = points[left]
                    val b = points[right]
                    val meters = if (a == null || b == null) "暂无对比" else "${distance(a, b).roundToInt()} m"
                    append("\n${left.label} ↔ ${right.label}   $meters")
                }
            }
            append("\n各通道缓存时间可能不同，间距不代表定位误差。")
        }
    }
}
