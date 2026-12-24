package com.zcshou.gogogo.lab.hook

/**
 * 云迹 Lab · LSPosed 模块的判定策略。
 *
 * 只对下面这两个校园跑应用生效，其他应用即使被误勾选也不会做任何事。
 * 这里都是纯 Kotlin/常量，不依赖 Android，便于单元测试。
 */
internal object LabHookPolicy {

    val targetPackages: Set<String> = setOf(
        "com.zjwh.android_wh_physicalfitness", // 运动世界校园
        "com.lptiyu.tanke",                      // 步道乐跑
    )

    fun isTarget(packageName: String): Boolean = packageName in targetPackages

    /** 12 颗 GPS + 5 颗北斗；参照 LocationMockPro 的合成卫星分布。 */
    const val GPS_COUNT = 12
    const val BEIDOU_COUNT = 5
    const val SATELLITE_COUNT = GPS_COUNT + BEIDOU_COUNT

    /** 低于这两个值才认为系统上报的卫星状态不够（会换成合成状态）。 */
    const val MIN_SATELLITE_COUNT = 12
    const val MIN_USED_IN_FIX = 8

    data class Sat(
        val constellation: Int,
        val prn: Int,
        val cn0DbHz: Float,
        val elevationDegrees: Float,
        val azimuthDegrees: Float,
        val carrierFrequencyHz: Float,
        val basebandCn0DbHz: Float,
    )

    fun satellites(epochSeconds: Long): List<Sat> {
        val baseCn0 = 34.5f
        val out = ArrayList<Sat>(SATELLITE_COUNT)
        for (i in 1..GPS_COUNT) {
            val jitter = kotlin.math.sin((epochSeconds + i * 3L) * 0.45).toFloat() * 1.1f
            val cn0 = (baseCn0 + (i % 5) * 1.3f + jitter).coerceIn(31.0f, 42.5f)
            out += Sat(
                GNSS_CONSTELLATION_GPS, i, cn0,
                (32.0f + (i * 4) % 45).toFloat(),
                ((i * 29.0f) % 360f).toFloat(),
                1575420000.0f,
                (cn0 - 3.0f).coerceAtLeast(28.0f),
            )
        }
        for (i in 1..BEIDOU_COUNT) {
            val jitter = kotlin.math.cos((epochSeconds + i * 5L) * 0.4).toFloat() * 1.0f
            val cn0 = (baseCn0 + 1.5f + (i % 3) * 1.5f + jitter).coerceIn(32.5f, 43.0f)
            out += Sat(
                GNSS_CONSTELLATION_BEIDOU, i, cn0,
                (50.0f + (i * 5) % 30).toFloat(),
                ((i * 71.0f) % 360f).toFloat(),
                1561098000.0f,
                (cn0 - 2.8f).coerceAtLeast(29.0f),
            )
        }
        return out
    }

    /** 系统回调的卫星状态是否“弱”到需要替换。 */
    fun looksWeak(visible: Int, usedInFix: Int): Boolean =
        visible < MIN_SATELLITE_COUNT || usedInFix < MIN_USED_IN_FIX

    /** android.location.GnssStatus 的公开常量值，避免单测依赖 Android 框架。 */
    const val GNSS_CONSTELLATION_GPS = 1
    const val GNSS_CONSTELLATION_BEIDOU = 5
}
