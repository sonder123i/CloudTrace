package com.zcshou.gogogo.run.diagnostics

import com.zcshou.gogogo.run.diagnostics.LocationReport.Source
import com.zcshou.gogogo.run.diagnostics.InjectionJournal.State
import kotlin.math.abs

/** 时间阈值仅用于提示复查。缓存时间戳与成功写入时间单独统计。 */
internal class Continuity(private val start: Long) {
    private var previous = start
    private var gap = 0L
    private var age = 0L
    private var valid = 0
    private var missing = 0
    private var stale = 0
    private var mismatch = 0
    private var differences = emptyList<String>()

    fun observe(now: Long, points: Map<Source, CachePoint>) {
        gap = maxOf(gap, now - previous)
        previous = now
        val stamp = points[Source.GPS]?.fix?.elapsedMs
        if (stamp == null || stamp !in 1..now) missing++
        else {
            valid++
            age = maxOf(age, now - stamp)
            if (now - stamp > 5_000) stale++
        }
        differences = divergent(points, now)
        if (differences.isNotEmpty()) mismatch++
    }

    fun summary() = buildString {
        appendLine("模拟期间  ·  GPS 缓存")
        appendLine("有效样本 $valid  ·  无可用时间 $missing  ·  超过 5 秒 $stale 次")
        if (valid > 0) appendLine("最大缓存年龄 $age ms")
        appendLine("最大采样间隔 $gap ms  ·  通道偏离 $mismatch 次")
        if (gap > 5_000) appendLine("采样曾延迟，可能受休眠或后台调度影响。")
        append("每 2 秒读取缓存，采样间隔不等于 GPS 写入间隔。")
    }

    companion object {
        fun divergent(points: Map<Source, CachePoint>, now: Long): List<String> = buildList {
            val entries = points.entries.toList()
            for ((index, a) in entries.withIndex()) for (b in entries.drop(index + 1)) {
                val x = a.value.fix
                val y = b.value.fix
                if (x.elapsedMs <= 0 || y.elapsedMs <= 0 ||
                    now - x.elapsedMs !in 0L..15_000L || now - y.elapsedMs !in 0L..15_000L ||
                    abs(x.elapsedMs - y.elapsedMs) > 5_000) continue
                val radius = (x.accuracy ?: continue) + (y.accuracy ?: continue)
                if (!radius.isFinite() || radius < 0) continue
                if (CacheTrends.distance(a.value, b.value) > maxOf(100.0, radius.toDouble() * 2))
                    add("${a.key.label}/${b.key.label}")
            }
        }

        fun release(stop: Long?, points: Map<Source, CachePoint>, now: Long): String {
            if (stop == null) return "尚未记录停止操作"
            val fixes = points.filterValues { it.fix.elapsedMs in 1..now }
            val fresh = fixes.filterValues { it.fix.elapsedMs > stop }
            val marked = fresh.filterValues { it.fix.mock }.keys
            return when {
                marked.isNotEmpty() -> "停止后仍有新的模拟缓存 · " + marked.joinToString { it.label }
                fresh[Source.GPS]?.fix?.mock == false -> "已观察到停止后的无模拟标记 GPS 更新"
                fixes.any { it.value.fix.mock } -> "仅见旧模拟缓存，等待新 GPS 样本"
                else -> "等待停止后的 GPS 更新，暂不能确认恢复"
            }
        }

        fun findings(now: Long, journal: InjectionJournal.Snapshot, points: Map<Source, CachePoint>,
                     sky: SatelliteMonitor.View, warnings: List<String>): String {
            val notes = warnings.toMutableList()
            val gps = journal.channels[InjectionJournal.Channel.GPS]
            if (journal.state == State.SUSPENDED) notes.add("定位写入已挂起")
            if (gps != null && gps.failures > 0) notes.add("GPS 曾有注册或写入异常")
            if (gps != null && gps.longestGap > 5_000) notes.add("GPS 写入间隔曾超过 5 秒（含暂停）")
            if (journal.state == State.ACTIVE) {
                val write = gps?.lastWrite
                if (write == null) notes.add("等待首次 GPS 写入")
                else if (now - write > 5_000) notes.add("GPS 已超过 5 秒未写入，请核对暂停状态")
                for ((source, point) in points) {
                    val limit = if (source == Source.GPS) 5_000 else 15_000
                    if (point.fix.elapsedMs > 0 && now - point.fix.elapsedMs > limit)
                        notes.add("${source.label} 缓存超过 ${limit / 1000} 秒")
                }
                if (points[Source.GPS] == null) notes.add("无可读 GPS 缓存")
            }
            if (sky.stop != null) notes.add(release(sky.stop, points, now))
            val drift = divergent(points, now)
            if (drift.isNotEmpty()) notes.add("近期缓存相距较远 · " + drift.joinToString())
            if (sky.last == null) notes.add("无卫星样本，无法判断信号")
            else if (now - sky.last > 10_000) notes.add("卫星回调超过 10 秒未更新")
            return if (notes.isEmpty()) "当前样本未见明显异常" else notes.joinToString("\n• ", "复查提示\n• ")
        }
    }
}
