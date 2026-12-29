package com.zcshou.gogogo.run.ui.editor

import com.zcshou.gogogo.run.engine.TrackMathUtils.LatLng

/** 只用于地图折线。距离、方向、预览跑步和保存始终读取原始密集轨迹。 */
internal object RouteDisplay {
    private const val BLOCK = 32
    private const val TOLERANCE = 0.10 // 米

    fun vertices(points: List<LatLng>): List<LatLng> {
        if (points.size < 128) return points
        val out = ArrayList<LatLng>()
        out.add(points.first())
        for (start in 0 until points.lastIndex step BLOCK) {
            append(points, start, minOf(start + BLOCK, points.lastIndex), out)
        }
        return out
    }

    // 每段最多二分 5 层。检查等比例插值误差，避免把共线折返当成直线删掉。
    private fun append(points: List<LatLng>, start: Int, end: Int, out: MutableList<LatLng>) {
        val a = points[start]
        val b = points[end]
        val dx = (b.lng - a.lng) / (end - start)
        val dy = (b.lat - a.lat) / (end - start)
        for (i in start + 1 until end) {
            val p = points[i]
            // 经纬度均用偏大的米/度，避免在高纬度放宽容差。
            val x = (p.lng - a.lng - dx * (i - start)) * 112000.0
            val y = (p.lat - a.lat - dy * (i - start)) * 112000.0
            if (x * x + y * y > TOLERANCE * TOLERANCE) {
                val mid = start + (end - start) / 2
                append(points, start, mid, out)
                append(points, mid, end, out)
                return
            }
        }
        out.add(b)
    }
}
