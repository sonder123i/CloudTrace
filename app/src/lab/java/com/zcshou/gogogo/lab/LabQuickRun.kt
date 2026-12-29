package com.zcshou.gogogo.lab

import android.content.Context
import android.location.LocationManager
import androidx.core.content.ContextCompat
import com.zcshou.gogogo.run.data.db.RunRouteEntity
import com.zcshou.gogogo.run.data.prefs.RunPrefs
import com.zcshou.gogogo.run.data.repository.RunRepository
import com.zcshou.gogogo.run.engine.PaceStrategy
import com.zcshou.gogogo.run.engine.TrackFactory
import com.zcshou.gogogo.run.engine.TrackMathUtils
import com.zcshou.gogogo.run.service.RunSessionService
import kotlinx.coroutines.flow.first

/**
 * Lab 一键乐跑：没有路线就按当前位置建一个 400m 操场默认路线，
 * 然后按默认 3km / 5'40" 开跑；RunSessionService 会自动拉起目标跑步 App。
 */
internal object LabQuickRun {
    const val TARGET_WORLD = "com.zjwh.android_wh_physicalfitness"
    const val TARGET_LEPAO = "com.lptiyu.tanke"
    const val DEFAULT_KM = 3.0f
    const val DEFAULT_PACE = 340

    fun targets(context: Context): List<String> =
        listOf(TARGET_WORLD, TARGET_LEPAO).filter { installed(context, it) }

    fun targetLabel(pkg: String): String = when (pkg) {
        TARGET_WORLD -> "运动世界校园"
        TARGET_LEPAO -> "步道乐跑"
        else -> pkg
    }

    fun preferredTarget(context: Context): String? {
        val list = targets(context)
        val saved = RunPrefs.targetApp(context)
        return saved?.takeIf { it in list } ?: list.firstOrNull()
    }

    private fun installed(context: Context, pkg: String): Boolean =
        runCatching { context.packageManager.getPackageInfo(pkg, 0); true }.getOrDefault(false)

    private fun lastCenter(context: Context): TrackMathUtils.LatLng? {
        val lm = context.getSystemService(LocationManager::class.java) ?: return null
        return runCatching {
            listOf(
                LocationManager.GPS_PROVIDER,
                LocationManager.NETWORK_PROVIDER,
                "fused",
            ).mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
                .filter { it.latitude != 0.0 || it.longitude != 0.0 }
                .maxByOrNull { it.time }
        }.getOrNull()?.let { TrackMathUtils.LatLng(it.latitude, it.longitude) }
    }

    suspend fun ensureRoute(context: Context): RunRouteEntity? {
        val repo = RunRepository(context)
        val routes = repo.observeRoutes().first()
        routes.firstOrNull { it.isPinned }?.let { return it }
        routes.firstOrNull()?.let { return it }
        val device = lastCenter(context) ?: return null
        val center = LabMapCenter.safeCenter(context, device)
        val (json, length) = TrackFactory.denseJson(center)
        val id = repo.saveRoute(
            RunRouteEntity(
                name = "默认 400m 操场",
                buildMode = "TRACK_SPLINE",
                singleLapMeters = length,
                denseWaypointsJson = json,
                anchorNodesJson = "[]",
                lastTargetDistanceKm = DEFAULT_KM,
                lastTargetPaceSecPerKm = DEFAULT_PACE,
                isPinned = true,
                tag = "默认",
            )
        )
        return repo.getRoute(id)
    }

    /** 返回给界面展示的结果文本；真正开跑由 RunSessionService 执行。 */
    suspend fun start(context: Context): String {
        val target = preferredTarget(context)
            ?: return "请先安装 运动世界校园 或 步道乐跑"
        val route = ensureRoute(context)
            ?: return "拿不到当前位置：先打开地图页定位一次，再点开始"
        RunPrefs.setTargetApp(context, target)
        ContextCompat.startForegroundService(
            context,
            RunSessionService.startIntent(
                context,
                route.id,
                route.lastTargetDistanceKm.coerceIn(0.5f, 42f),
                route.lastTargetPaceSecPerKm.coerceIn(180, 600),
                laneDrift = true,
                cooldown = true,
                linkedPkg = target,
                paceStrategy = PaceStrategy.STEADY.name,
            ),
        )
        return "已开始 ${route.lastTargetDistanceKm} km，正在打开${targetLabel(target)}…"
    }
}
