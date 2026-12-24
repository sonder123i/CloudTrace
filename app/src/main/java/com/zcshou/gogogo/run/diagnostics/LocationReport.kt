package com.zcshou.gogogo.run.diagnostics

import com.zcshou.gogogo.run.diagnostics.InjectionJournal.Channel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 面板和导出共用相同字段。仅保留状态、时间和精度，不持有 Location。 */
internal data class LocationReport(
    val summary: String,
    val channels: List<String>,
    val events: String,
    val environment: String,
    val distances: String,
    val trends: String,
    val details: List<String> = emptyList()
) {
    fun text() = buildString {
        appendLine("云迹 · 定位诊断")
        appendLine(environment)
        appendLine(summary)
        details.forEach { appendLine(); appendLine(it) }
        channels.forEach { appendLine(); appendLine(it) }
        appendLine()
        appendLine(distances)
        appendLine()
        appendLine(trends)
        appendLine()
        appendLine("最近事件（本次进程）")
        appendLine(events)
        appendLine()
        appendLine("系统缓存仅代表云迹可读的结果，无法确认其他应用采用了哪个位置。")
    }

    enum class Source(val label: String, val channel: Channel? = null) {
        GPS("GPS", Channel.GPS), NETWORK("Network", Channel.NETWORK), FUSED("Fused")
    }

    data class Fix(val elapsedMs: Long, val accuracy: Float?, val mock: Boolean)
    data class Reading(val source: Source, val status: String, val fix: Fix? = null)

    companion object {
        fun render(
            environment: String, permission: String, allowed: Boolean,
            readings: List<Reading>, journal: InjectionJournal.Snapshot,
            now: Long, wall: Long, distances: String = "", trends: String? = null
        ): LocationReport {
            val format = SimpleDateFormat("HH:mm:ss", Locale.ROOT)
            fun clock(ms: Long) = format.format(Date(wall - (now - ms)))
            fun age(ms: Long): String {
                val seconds = (now - ms) / 1000
                return when {
                    ms < 0 || ms > now -> "时间未知"
                    seconds < 60 -> "${seconds} 秒前"
                    seconds < 3600 -> "${seconds / 60} 分钟前"
                    else -> "${seconds / 3600} 小时前"
                }
            }
            val summary = "${journal.state.label}  ·  ${clock(now)}\n" +
                "定位权限 $permission  ·  模拟位置${if (allowed) "已授权" else "未授权"}"
            val channels = readings.map { (source, status, fix) ->
                buildString {
                    append("${source.label}  ·  $status")
                    if (fix != null) {
                        val meters = fix.accuracy?.takeIf { it.isFinite() && it >= 0 }
                            ?.let { String.format(Locale.ROOT, "%.1f m", it) } ?: "精度未知"
                        val flag = if (fix.mock) "有模拟标记" else "无模拟标记"
                        append("\n缓存  ${age(fix.elapsedMs)}  ·  $meters  ·  $flag")
                    }
                    val stats = journal.channels[source.channel]
                    if (stats != null) {
                        val registration = when {
                            journal.state == InjectionJournal.State.STOPPED -> stats.release ?: "已停止写入"
                            stats.ready -> "已注册"
                            else -> "未注册"
                        }
                        append("\n云迹  $registration  ·  写入 ${stats.writes} 次  ·  异常 ${stats.failures} 次")
                        if (stats.writes >= 2) append("\n最长写入间隔  ${stats.longestGap} ms")
                        stats.lastWrite?.let { append("\n上次写入  ${clock(it)}  ·  ${age(it)}") }
                    } else if (source == Source.FUSED) {
                        append("\n仅查看系统融合定位缓存")
                    }
                }
            }
            val events = journal.events.joinToString("\n") { "${clock(it.elapsedMs)}  ${it.message}" }
                .ifBlank { "暂无记录。开始模拟后可查看服务状态变化。" }
            return LocationReport(summary, channels, events, environment, distances,
                trends ?: "尚未开始采样\n启动模拟后自动对比各通道的缓存变化。")
        }
    }
}
