package com.zcshou.gogogo.lab

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.baidu.mapapi.model.LatLng as BdLatLng
import com.baidu.mapapi.search.core.SearchResult
import com.baidu.mapapi.search.geocode.GeoCodeResult
import com.baidu.mapapi.search.geocode.GeoCoder
import com.baidu.mapapi.search.geocode.OnGetGeoCoderResultListener
import com.baidu.mapapi.search.geocode.ReverseGeoCodeOption
import com.baidu.mapapi.search.geocode.ReverseGeoCodeResult
import com.zcshou.gogogo.run.data.repository.RunRepository
import com.zcshou.gogogo.run.engine.CoordTransformUtil
import com.zcshou.gogogo.run.engine.TrackJsonCodec
import com.zcshou.gogogo.run.engine.TrackMathUtils
import com.zcshou.gogogo.run.ui.theme.ChinaMapGuard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.util.concurrent.atomic.AtomicBoolean
import java.util.function.Consumer
import kotlin.coroutines.resume
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Lab 地图中心兜底。
 *
 * MuMu 的虚拟定位在黄海海域，新建路线时如果直接按它放大到 18 级，画面只有海面，
 * 看起来像“地图没显示”。这里用反地理编码判断当前点是不是无地图数据的海域：
 *  - 有已保存路线 / 搜索历史时，优先回到用户最近使用的地点；
 *  - 没有任何用户数据时，回到默认城市中心，保证地图可见；
 *  - 正常陆地上的定位仍然使用设备位置，不影响手机端。
 *
 * 只在 Lab 变体里由 RouteEditorActivity / LabQuickRun 通过反射或直接调用。
 */
internal object LabMapCenter {
    private const val FAR_KM = 100.0
    private const val DEFAULT_LAT = 39.9042
    private const val DEFAULT_LNG = 116.4074
    private const val DEFAULT_SOURCE = "default"
    private const val SEARCH_PREFS = "pf_editor_search"
    private const val SEARCH_KEY = "history"

    data class Center(val lat: Double, val lng: Double, val source: String)

    /**
     * 异步解析自动定位的中心点。返回 true 表示已接管，最终会回调一次
     * [callback]（主线程），参数为 [lat, lng]。
     */
    @JvmStatic
    fun resolveAutoCenter(
        context: Context,
        lat: Double,
        lng: Double,
        callback: Consumer<DoubleArray>,
    ): Boolean {
        val app = context.applicationContext
        val main = Handler(Looper.getMainLooper())
        Thread {
            val fallback = fallbackCenter(app)
            val distance = distanceKm(lat, lng, fallback.lat, fallback.lng)
            main.post {
                startResolve(lat, lng, fallback, distance, callback)
            }
        }.apply {
            isDaemon = true
            name = "cloudtrace-lab-map-center"
            start()
        }
        return true
    }

    /** 给 LabQuickRun 的 suspend 版本：返回可用的默认路线中心。 */
    suspend fun safeCenter(
        context: Context,
        device: TrackMathUtils.LatLng,
    ): TrackMathUtils.LatLng {
        val app = context.applicationContext
        val fallback = withContext(Dispatchers.IO) { fallbackCenter(app) }
        val distance = distanceKm(device.lat, device.lng, fallback.lat, fallback.lng)
        if (distance <= FAR_KM) return device
        return suspendCancellableCoroutine { cont ->
            resolveAutoCenter(app, device.lat, device.lng) { arr ->
                if (cont.isActive) cont.resume(TrackMathUtils.LatLng(arr[0], arr[1]))
            }
        }
    }

    private fun startResolve(
        lat: Double,
        lng: Double,
        fallback: Center,
        distance: Double,
        callback: Consumer<DoubleArray>,
    ) {
        val main = Handler(Looper.getMainLooper())
        val done = AtomicBoolean(false)
        val geoCoder = runCatching { GeoCoder.newInstance() }.getOrNull()

        fun finish(useFallback: Boolean) {
            if (!done.compareAndSet(false, true)) return
            runCatching { geoCoder?.destroy() }
            val center = if (useFallback) fallback else Center(lat, lng, "device")
            main.post { callback.accept(doubleArrayOf(center.lat, center.lng)) }
        }

        // 境外点（如 Android 模拟器默认美国加州）直接回落，不发反地理编码请求也不拉境外瓦片。
        if (!ChinaMapGuard.isInsideChina(lat, lng)) {
            finish(true)
            return
        }
        // 设备点就在用户上次使用的地点附近：直接用设备点，不额外发网络请求。
        if (distance <= FAR_KM) {
            finish(false)
            return
        }
        if (geoCoder == null) {
            finish(fallback.source != DEFAULT_SOURCE)
            return
        }

        geoCoder.setOnGetGeoCodeResultListener(object : OnGetGeoCoderResultListener {
            override fun onGetGeoCodeResult(result: GeoCodeResult?) = Unit

            override fun onGetReverseGeoCodeResult(result: ReverseGeoCodeResult?) {
                when {
                    isWater(result) -> finish(true)
                    isUnknownError(result) -> finish(fallback.source != DEFAULT_SOURCE)
                    else -> finish(false)
                }
            }
        })

        val bd = CoordTransformUtil.wgs84ToBd09(lat, lng)
        val started = runCatching {
            geoCoder.reverseGeoCode(
                ReverseGeoCodeOption().location(BdLatLng(bd.lat, bd.lng))
            )
        }.getOrDefault(false)
        if (!started) {
            finish(fallback.source != DEFAULT_SOURCE)
        } else {
            main.postDelayed({
                finish(fallback.source != DEFAULT_SOURCE)
            }, 2500L)
        }
    }

    private fun isWater(result: ReverseGeoCodeResult?): Boolean {
        val error = result?.error ?: return false
        if (error == SearchResult.ERRORNO.RESULT_NOT_FOUND ||
            error == SearchResult.ERRORNO.NO_DATA_FOR_LATLNG
        ) {
            return true
        }
        if (error != SearchResult.ERRORNO.NO_ERROR) return false
        val address = result.address?.trim().orEmpty()
        val describe = listOf(
            result.sematicDescription,
            result.formattedPoiAddress,
            result.businessCircle,
        ).filterNotNull().joinToString(" ").trim()
        val hasPoi = result.poiList?.isNotEmpty() == true
        return address.isEmpty() && describe.isEmpty() && !hasPoi
    }

    private fun isUnknownError(result: ReverseGeoCodeResult?): Boolean {
        val error = result?.error ?: return true
        return error != SearchResult.ERRORNO.NO_ERROR &&
            error != SearchResult.ERRORNO.RESULT_NOT_FOUND &&
            error != SearchResult.ERRORNO.NO_DATA_FOR_LATLNG
    }

    private fun fallbackCenter(context: Context): Center {
        lastSearchCenter(context)?.let { return it }
        savedRouteCenter(context)?.let { return it }
        return Center(DEFAULT_LAT, DEFAULT_LNG, DEFAULT_SOURCE)
    }

    private fun savedRouteCenter(context: Context): Center? = runCatching {
        val routes = runBlocking {
            RunRepository(context).observeRoutes().first()
        }
        for (route in routes) {
            // LabQuickRun 在旧版本可能把默认路线建在海里；不把它当回退中心。
            if (route.tag == "默认" || route.name == "默认 400m 操场") continue
            val points = TrackJsonCodec.decode(route.denseWaypointsJson)
            if (points.size >= 2) {
                val mid = points[points.size / 2]
                if (ChinaMapGuard.isInsideChina(mid.lat, mid.lng)) {
                    return@runCatching Center(mid.lat, mid.lng, "route")
                }
            }
        }
        null
    }.getOrNull()

    private fun lastSearchCenter(context: Context): Center? = runCatching {
        val raw = context.getSharedPreferences(SEARCH_PREFS, Context.MODE_PRIVATE)
            .getString(SEARCH_KEY, null) ?: return@runCatching null
        val array = JSONArray(raw)
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val lat = obj.optDouble("lat", Double.NaN)
            val lng = obj.optDouble("lng", Double.NaN)
            if (ChinaMapGuard.isInsideChina(lat, lng)) {
                return@runCatching Center(lat, lng, "search")
            }
        }
        null
    }.getOrNull()

    private fun distanceKm(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val r = 6371.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLng = Math.toRadians(lng2 - lng1)
        val a = sin(dLat / 2).pow(2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLng / 2).pow(2)
        return 2 * r * asin(min(1.0, sqrt(a)))
    }
}
