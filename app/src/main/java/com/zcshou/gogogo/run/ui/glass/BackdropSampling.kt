package com.zcshou.gogogo.run.ui.glass

/** 仅调节玻璃背后的整图采样，不限制地图或触控帧率。 */
internal class BackdropSampling {
    var intervalMs = 8L
        private set

    fun record(costMs: Long) {
        // 目标让采样占约 1/8 时间。慢帧立即退让，恢复时平滑缩短间隔。
        val target = costMs.coerceIn(1L, 15L) * 8L
        intervalMs = maxOf(target, (intervalMs * 3 + target) / 4)
    }
}
