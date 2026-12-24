package com.zcshou.gogogo.run.diagnostics

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.GnssStatus
import android.location.LocationManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.util.Locale

internal data class SkyFix(val at: Long, val visible: Int, val used: Int, val cn0: Double?) {
    fun description(now: Long): String {
        val signal = cn0?.let { String.format(Locale.ROOT, "%.1f dB-Hz", it) } ?: "未知"
        return "可见 $visible  ·  参与定位 $used  ·  平均 $signal\n最近回调 ${(now - at).coerceAtLeast(0) / 1000} 秒前"
    }
}

/** 只订阅系统状态，无主动定位请求。切换阶段时丢弃旧回调队列。 */
internal object SatelliteMonitor {
    private val main = Handler(Looper.getMainLooper())
    private var callback: GnssStatus.Callback? = null
    private var visible = false
    private var running = false
    private var status = "未监听"
    private var latest: SkyFix? = null
    private var before = "未采样"
    private var during = "未采样"
    private var stoppedAt: Long? = null
    private var lastClose = -1L

    @Synchronized fun page(context: Context, open: Boolean) {
        visible = open
        if (!open) lastClose = SystemClock.elapsedRealtime()
        listen(context.applicationContext)
    }

    @Synchronized fun start(context: Context) {
        val now = SystemClock.elapsedRealtime()
        before = if (stoppedAt != null && !visible && now - lastClose > 120_000) "未采样"
            else latest?.takeIf { now - it.at <= 120_000 }?.description(now) ?: status
        during = "等待采样"
        stoppedAt = null
        running = true
        reset(context)
    }

    @Synchronized fun stop(context: Context) {
        if (!running) return
        val now = SystemClock.elapsedRealtime()
        during = latest?.description(now) ?: status
        stoppedAt = now
        running = false
        reset(context)
    }

    private fun reset(context: Context) {
        unregister(context)
        latest = null
        listen(context)
    }

    private fun unregister(context: Context) {
        val old = callback ?: return
        callback = null
        runCatching { context.getSystemService(LocationManager::class.java)?.unregisterGnssStatusCallback(old) }
    }

    @SuppressLint("MissingPermission")
    private fun listen(context: Context) {
        if (!visible && !running) {
            unregister(context)
            status = "未监听"
            return
        }
        val manager = context.getSystemService(LocationManager::class.java)
        val blocked = when {
            manager == null -> "定位服务不可用"
            context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED -> "缺少精确定位权限"
            !runCatching { manager.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false) -> "GPS 未开启或不可用"
            else -> null
        }
        if (blocked != null || manager == null) {
            unregister(context)
            latest = null
            status = blocked ?: "不可用"
            return
        }
        if (callback != null) return
        val next = object : GnssStatus.Callback() {
            override fun onSatelliteStatusChanged(s: GnssStatus) {
                var used = 0
                var count = 0
                var sum = 0.0
                for (i in 0 until s.satelliteCount) {
                    if (s.usedInFix(i)) used++
                    val value = s.getCn0DbHz(i)
                    if (value.isFinite() && value > 0) { sum += value; count++ }
                }
                synchronized(this@SatelliteMonitor) {
                    if (callback === this) latest = SkyFix(SystemClock.elapsedRealtime(), s.satelliteCount,
                        used, if (count > 0) sum / count else null)
                }
            }
        }
        status = try {
            if (manager.registerGnssStatusCallback(next, main)) {
                callback = next
                "尚无卫星回调"
            } else "系统未接受监听"
        } catch (_: RuntimeException) { "监听不可用或权限受限" }
    }

    data class View(val sky: String, val stages: String, val stop: Long?, val last: Long?)

    @Synchronized fun snapshot(context: Context, now: Long): View {
        listen(context)
        val live = latest?.description(now) ?: status
        val pre = if (!running && stoppedAt == null) live else before
        val active = if (running) live else during
        val post = if (stoppedAt == null) "未结束" else live
        return View("GNSS 卫星状态\n$live\n仅监听系统回调。后台限制或没有定位请求时也可能收不到数据。",
            "阶段对比  ·  GNSS\n启动前  $pre\n模拟中  $active\n结束后  $post\n历史回调时间按该阶段结束时计算。",
            stoppedAt, latest?.at)
    }
}
