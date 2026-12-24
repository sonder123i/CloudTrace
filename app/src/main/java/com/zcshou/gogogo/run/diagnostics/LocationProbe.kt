package com.zcshou.gogogo.run.diagnostics

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import android.os.SystemClock
import com.zcshou.gogogo.BuildConfig
import com.zcshou.gogogo.run.diagnostics.LocationReport.Fix
import com.zcshou.gogogo.run.diagnostics.LocationReport.Reading
import com.zcshou.gogogo.run.diagnostics.LocationReport.Source
import com.zcshou.gogogo.run.engine.TrackMathUtils.LatLng
import com.zcshou.gogogo.run.guard.EnvGuardManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** 只读系统缓存。不要申请定位更新或切换 provider，否则会干扰正在排查的会话。 */
internal object LocationProbe {
    private class Sample(
        val permission: String,
        val readings: List<Reading>,
        val points: Map<Source, CachePoint>
    )

    private class Session(val app: Context) {
        @Volatile var summary = "已记录启动前状态，等待首次采样…"
        var job: Job? = null
    }

    @Volatile private var session: Session? = null
    @Volatile private var lastSummary: String? = null

    // 必须先读取原有缓存，再让 ServiceGo 注册测试通道。重复接管不重置基线。
    @JvmStatic @Synchronized fun startSession(context: Context) {
        if (session != null) return
        val app = context.applicationContext
        val initial = sample(app)
        val history = CacheTrends(initial.points, SystemClock.elapsedRealtime())
        val continuity = Continuity(SystemClock.elapsedRealtime())
        val active = Session(app)
        SatelliteMonitor.start(app)
        session = active
        lastSummary = null
        active.job = CoroutineScope(Dispatchers.IO).launch {
            while (isActive) {
                delay(2_000)
                val next = sample(app)
                val now = SystemClock.elapsedRealtime()
                history.observe(next.points, now)
                continuity.observe(now, next.points)
                active.summary = continuity.summary() + "\n\n" + history.summary()
            }
        }
    }

    @JvmStatic @Synchronized fun stopSession() {
        val active = session ?: return
        active.job?.cancel()
        SatelliteMonitor.stop(active.app)
        lastSummary = "上次模拟结束前的记录\n" + active.summary
        session = null
    }

    private fun sample(context: Context): Sample {
        val manager = context.getSystemService(LocationManager::class.java)
        fun granted(permission: String) =
            context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
        val fine = granted(Manifest.permission.ACCESS_FINE_LOCATION)
        val coarse = granted(Manifest.permission.ACCESS_COARSE_LOCATION)
        val permission = when {
            fine -> "精确"
            coarse -> "大致"
            else -> "未授权"
        }
        val points = mutableMapOf<Source, CachePoint>()
        val readings = Source.values().map { source ->
            if (manager == null) Reading(source, "定位服务不可用")
            else readChannel(manager, source, fine || coarse, points)
        }
        return Sample(permission, readings, points)
    }

    fun read(context: Context): LocationReport {
        val sample = sample(context)
        val now = SystemClock.elapsedRealtime()
        val sky = SatelliteMonitor.snapshot(context, now)
        val journal = InjectionJournal.shared.snapshot()
        val allowed = EnvGuardManager.isMockLocationAllowed(context)
        val system = SystemChecks.read(context, sample.permission)
        val issues = system.warnings.toMutableList()
        if (!allowed && journal.state == InjectionJournal.State.ACTIVE) issues.add("模拟位置未授权")
        val verdict = Continuity.findings(now, journal, sample.points, sky, issues)
        val report = LocationReport.render(
            "云迹 ${BuildConfig.VERSION_NAME} · 诊断 V3  ·  Android ${Build.VERSION.RELEASE}  ·  ${Build.MANUFACTURER} ${Build.MODEL}",
            sample.permission, allowed, sample.readings,
            journal, now, System.currentTimeMillis(),
            CacheTrends.distances(sample.points), session?.summary ?: lastSummary
        )
        return report.copy(summary = verdict + "\n\n" + report.summary,
            details = listOf(sky.sky, sky.stages, system.text))
    }

    @SuppressLint("MissingPermission") // read 已检查精确/大致权限，另处理检查后撤权。
    @Suppress("DEPRECATION")
    private fun readChannel(
        manager: LocationManager, source: Source, granted: Boolean,
        points: MutableMap<Source, CachePoint>
    ): Reading {
        val name = when (source) {
            Source.GPS -> LocationManager.GPS_PROVIDER
            Source.NETWORK -> LocationManager.NETWORK_PROVIDER
            Source.FUSED -> if (Build.VERSION.SDK_INT >= 31) LocationManager.FUSED_PROVIDER
                else return Reading(source, "Android 12 以下无公开接口")
        }
        return try {
            val present = if (Build.VERSION.SDK_INT >= 31) manager.hasProvider(name)
                else name in manager.allProviders
            if (!present) return Reading(source, "系统未提供")
            val status = if (manager.isProviderEnabled(name)) "已开启" else "已关闭"
            if (!granted) return Reading(source, "$status · 无定位权限")
            val location = manager.getLastKnownLocation(name)
                ?: return Reading(source, "$status · 暂无缓存")
            val mock = if (Build.VERSION.SDK_INT >= 31) location.isMock else location.isFromMockProvider
            val fix = Fix(
                location.elapsedRealtimeNanos / 1_000_000L,
                if (location.hasAccuracy()) location.accuracy else null,
                mock
            )
            if (location.latitude in -90.0..90.0 && location.longitude in -180.0..180.0) {
                points[source] = CachePoint(LatLng(location.latitude, location.longitude), fix)
            }
            Reading(source, status, fix)
        } catch (_: SecurityException) {
            Reading(source, "权限受限")
        } catch (_: RuntimeException) {
            Reading(source, "读取失败")
        }
    }
}
