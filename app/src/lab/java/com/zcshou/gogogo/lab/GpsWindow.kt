package com.zcshou.gogogo.lab

import java.util.Locale

/** No coordinates, individual satellite IDs or NMEA sentences. All times use elapsedRealtime. */
internal class GpsWindow(val start: Long) {
    private val accuracy = ArrayDeque<Float>()
    private var first = 0L
    private var last = 0L
    private var lastSky = 0L
    private var lastUsed = 0L
    private var peakUsed = 0
    private var peakVisible = 0
    private var currentUsed = 0
    private var maximumGap = 0L
    private var seenStamp = 0L
    private var previousStamp: Long? = null
    private var duplicates = 0
    private var stale = 0
    private var future = 0
    private var invalid = 0
    private var outOfOrder = 0
    private var lastAge: Long? = null
    private var wallAge: Long? = null
    private var clockMismatches = 0
    private val clockMismatch get() = lastAge?.let { age ->
        wallAge?.let { it !in (age - 30_000)..(age + 30_000) }
    } == true
    var fixes = 0
        private set
    var mock = 0
        private set
    var rejected = 0
        private set
    var sky = 0
        private set
    var retried = false
        private set
    var satelliteListener = false

    fun fix(stamp: Long, now: Long, marked: Boolean, radius: Float?, wallDelta: Long? = null) {
        val previous = previousStamp
        previousStamp = stamp
        lastAge = if (stamp > 0) now - stamp else null
        wallAge = wallDelta
        if (clockMismatch) clockMismatches++
        if (marked) mock++
        when {
            stamp <= 0L -> invalid++
            stamp == previous -> duplicates++
            stamp > now -> future++
            stamp < start || now - stamp > 5000 -> stale++
            stamp <= seenStamp -> outOfOrder++
            else -> {
                seenStamp = stamp
                if (!marked) addFresh(stamp, radius)
                return
            }
        }
        rejected++
    }

    private fun addFresh(stamp: Long, radius: Float?) {
        if (fixes == 0) first = stamp
        else maximumGap = maxOf(maximumGap, stamp - last)
        last = stamp
        fixes++
        if (accuracy.size == 5) accuracy.removeFirst()
        accuracy.addLast(radius?.takeIf { it.isFinite() && it > 0f } ?: Float.POSITIVE_INFINITY)
    }

    fun satellites(now: Long, visible: Int, used: Int) {
        if (now < start || used !in 0..visible) return
        sky++
        lastSky = now
        currentUsed = used
        peakUsed = maxOf(peakUsed, used)
        peakVisible = maxOf(peakVisible, visible)
        if (used > 0) lastUsed = now
    }

    // Local sample-quality criteria only. No inference about another app's rating.
    private fun recentSky(now: Long) = sky > 0 && now - lastSky <= 10_000
    private fun recentFix(now: Long) = fixes > 0 && now - last <= 5000
    private fun goodAccuracy() = accuracy.size >= 3 && accuracy.takeLast(3).all { it <= 25f }

    fun ready(now: Long) = mock == 0 && now - start >= 20_000 && recentFix(now) &&
        goodAccuracy() && recentSky(now) && currentUsed > 0

    fun retryOnce(now: Long): Boolean {
        if (retried || mock > 0 || now - start < 30_000 || recentFix(now)) return false
        retried = true
        return true
    }

    fun result(now: Long): String = when {
        mock > 0 -> "仍有带模拟标记的位置。请结束所有模拟，在开发者选项把模拟位置信息应用设为“无”。"
        fixes == 0 && rejected > 0 -> when {
            future > 0 || invalid > 0 -> "收到了位置，但系统定位时间异常。请完整重启虚拟机或手机，检查系统定位服务。"
            duplicates > 0 -> "位置时间戳重复，没有新鲜位置。请检查宿主机定位及虚拟机的位置共享。"
            else -> "只收到旧位置或乱序样本。请检查宿主机定位是否在更新。"
        }
        fixes == 0 && sky == 0 -> "未收到新定位或卫星数据。检查系统定位；虚拟机还需检查宿主机权限和定位共享。"
        fixes == 0 -> "有卫星回调，但未取得新定位。请在开阔处确认手机自身能否定位。"
        !recentFix(now) -> "定位更新中断。请检查省电限制和虚拟机定位共享。"
        clockMismatch -> "位置在更新，但定位时间与系统时钟不一致。请核对宿主机与虚拟机的自动日期和时间。若只有虚拟机异常，建议改用真机。"
        !satelliteListener -> "系统未接受卫星监听。已有位置，卫星状态未知。"
        sky == 0 -> "有坐标，但没有卫星回调。虚拟机可能只提供位置，请在宿主手机上核对。"
        !recentSky(now) -> "卫星回调中断，暂时不能确认信号。"
        lastUsed == 0L -> "收到了卫星状态，但未报告参与定位的卫星。请在宿主手机上核对。"
        currentUsed == 0 -> "最新一帧没有参与定位的卫星，信号可能不稳定。"
        !goodAccuracy() -> "定位精度不足或有效样本太少。请到开阔处，检查精确定位权限。"
        else -> "系统位置与卫星数据持续更新。若仍提示弱，请核对运动世界的精确定位权限。"
    }

    fun summary(now: Long): String = buildString {
        appendLine("本轮 ${(now - start) / 1000} 秒  ·  新定位 $fixes 次  ·  模拟标记 $mock 次")
        if (fixes > 0) {
            val value = accuracy.last().takeIf { it.isFinite() }?.let {
                if (it < 0.1f) "系统报告 <0.1 m，待核实" else String.format(Locale.ROOT, "%.1f m", it)
            } ?: "未知"
            appendLine("首次定位 ${first - start} ms  ·  最近精度 $value")
            appendLine("最近位置距今 ${now - last} ms  ·  最长间隔 ${if (fixes > 1) "$maximumGap ms" else "样本不足"}")
        }
        if (sky > 0) appendLine("卫星回调 $sky 次  ·  可见峰值 $peakVisible\n参与定位 $currentUsed 颗  ·  峰值 $peakUsed 颗")
        else appendLine(if (satelliteListener) "尚无卫星回调" else "卫星监听不可用")
        if (rejected > 0) {
            appendLine("时间异常 $rejected 次  ·  过期 $stale  ·  重复 $duplicates")
            appendLine("时间超前 $future  ·  无时间 $invalid  ·  乱序 $outOfOrder")
        }
        lastAge?.let { appendLine("最近样本年龄（开机时钟） $it ms") }
        wallAge?.let { appendLine("最近样本年龄（系统时间） $it ms") }
        if (clockMismatches > 0) appendLine("两种样本年龄相差超过 30 秒：$clockMismatches 次")
        append(if (retried) "已重新请求定位" else "首次请求")
    }
}
