package com.zcshou.gogogo.run.ui.theme

import com.baidu.mapapi.map.BaiduMap
import com.baidu.mapapi.model.LatLng
import com.baidu.mapapi.model.LatLngBounds
import com.zcshou.gogogo.run.engine.CoordTransformUtil
import com.zcshou.gogogo.run.engine.TrackMathUtils

/**
 * 国内范围与最小缩放守卫。
 *
 * 本应用仅在国内使用，用于防止模拟器默认海外位置、异常脏点 (0, 0)、
 * 或用户缩放到全球视野/拖动到境外时触发百度「地图SDK境外底图」突发并发请求。
 */
object ChinaMapGuard {

    /** 兜底国内中心点（北京天安门附近，WGS-84） */
    const val DEFAULT_LAT = 39.9042
    const val DEFAULT_LNG = 116.4074

    /** 最小缩放级别：可浏览多省范围，避免缩放到全球视野拉取境外瓦片 */
    const val MIN_ZOOM = 6f

    /** 国内常用范围（含大陆、海南、港澳台） */
    private const val MIN_LAT = 18.0
    private const val MAX_LAT = 53.6
    private const val MIN_LNG = 73.5
    private const val MAX_LNG = 135.1

    private val chinaBounds: LatLngBounds by lazy {
        val sw = CoordTransformUtil.wgs84ToBd09(MIN_LAT, MIN_LNG)
        val ne = CoordTransformUtil.wgs84ToBd09(MAX_LAT, MAX_LNG)
        LatLngBounds.Builder()
            .include(LatLng(sw.lat, sw.lng))
            .include(LatLng(ne.lat, ne.lng))
            .build()
    }

    /** 判断 WGS-84 坐标是否在国内有效范围内（排除 NaN / Infinity / (0, 0) / 海外） */
    fun isInsideChina(lat: Double, lng: Double): Boolean {
        if (!lat.isFinite() || !lng.isFinite()) return false
        if (lat == 0.0 && lng == 0.0) return false
        return lat in MIN_LAT..MAX_LAT && lng in MIN_LNG..MAX_LNG
    }

    /** 过滤出适合用于计算地图视野边界的国内有效点，避免脏点把视野拉成全球 */
    fun filterChinaPoints(points: List<TrackMathUtils.LatLng>): List<TrackMathUtils.LatLng> =
        points.filter { isInsideChina(it.lat, it.lng) }

    /** 若坐标不在国内范围，则回退到国内默认中心点 */
    fun safeCenterOrFallback(lat: Double, lng: Double): Pair<Double, Double> =
        if (isInsideChina(lat, lng)) lat to lng else DEFAULT_LAT to DEFAULT_LNG

    /** 给百度地图实例统一施加最小缩放级别与国内中心边界限制 */
    fun apply(map: BaiduMap) {
        runCatching {
            val maxZoom = map.maxZoomLevel.coerceAtLeast(19f)
            map.setMaxAndMinZoomLevel(maxZoom, MIN_ZOOM)
        }
        runCatching {
            map.setMapStatusLimits(chinaBounds)
        }
    }
}
