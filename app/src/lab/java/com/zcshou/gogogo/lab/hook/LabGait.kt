package com.zcshou.gogogo.lab.hook

import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Lab 步频/步态参数。
 *
 * 配置文件放在 /data/local/tmp/cloudtrace_lab_gait.conf，Lab 管理界面和
 * LSPosed 注入进程都能读写。文件不存在时默认开启、176 步/分。
 */
internal data class LabGaitState(
    val enabled: Boolean = true,
    val cadenceSpm: Int = 176,
) {
    val cadence: Double get() = cadenceSpm.coerceIn(MIN_CADENCE, MAX_CADENCE).toDouble()

    companion object {
        const val MIN_CADENCE = 140
        const val MAX_CADENCE = 220
        const val DEFAULT_CADENCE = 176
        const val PATH = "/data/local/tmp/cloudtrace_lab_gait.conf"
    }
}

internal object LabGaitConfig {
    fun parse(text: String): LabGaitState {
        var enabled = true
        var cadence = LabGaitState.DEFAULT_CADENCE
        text.lineSequence().forEach { raw ->
            val line = raw.substringBefore('#').trim()
            if (line.isEmpty()) return@forEach
            val key = line.substringBefore('=', "").trim().lowercase()
            val value = line.substringAfter('=', "").trim()
            when (key) {
                "enabled" -> enabled = value != "0" && !value.equals("false", ignoreCase = true)
                "cadence", "spm" -> value.toIntOrNull()?.let {
                    cadence = it.coerceIn(LabGaitState.MIN_CADENCE, LabGaitState.MAX_CADENCE)
                }
            }
        }
        return LabGaitState(enabled, cadence)
    }

    fun read(): LabGaitState = runCatching {
        val file = File(LabGaitState.PATH)
        if (!file.isFile) LabGaitState() else parse(file.readText())
    }.getOrDefault(LabGaitState())

    fun serialize(state: LabGaitState): String = buildString {
        append("enabled=")
        append(if (state.enabled) "1" else "0")
        append('\n')
        append("cadence=")
        append(state.cadenceSpm.coerceIn(LabGaitState.MIN_CADENCE, LabGaitState.MAX_CADENCE))
        append('\n')
    }
}

/**
 * 跑步步态波形。
 *
 * 目标校园跑 App 用加速度计峰数估算步数/步频，而不是只读 TYPE_STEP_COUNTER。
 * 因此这里按「步相位」生成带尖峰的三轴加速度波形，并让步数、步频、步事件
 * 共用同一条时间轴，避免通道之间互相矛盾。
 *
 * 波形思路参考 GPL-3.0 项目 Tr928/runspoof 的 GaitEngine（高斯峰查表、
 * 零均值、左右脚不对称、跑步/步行平滑混合），为 CloudTrace Lab 做了精简。
 */
internal object LabGaitEngine {
    private const val GRAVITY = 9.80665
    private const val SHAPE_SAMPLES = 256
    private const val STEP_SALT = 0x57E9057EL
    private const val LEG_ASYMMETRY = 0.02
    private const val CADENCE_NOISE_PERIOD_A = 37.0
    private const val CADENCE_NOISE_PERIOD_B = 13.0

    private fun bump(p: Double, center: Double, width: Double): Double {
        var d = abs(p - center)
        if (d > 0.5) d = 1.0 - d
        return exp(-0.5 * (d / width) * (d / width))
    }

    private fun zeroMeanTable(shape: (Double) -> Double): DoubleArray {
        val table = DoubleArray(SHAPE_SAMPLES)
        var mean = 0.0
        for (i in 0 until SHAPE_SAMPLES) {
            table[i] = shape(i.toDouble() / SHAPE_SAMPLES)
            mean += table[i]
        }
        mean /= SHAPE_SAMPLES
        for (i in 0 until SHAPE_SAMPLES) table[i] -= mean
        return table
    }

    private fun lookup(table: DoubleArray, phase: Double): Double {
        val p = phase - floor(phase)
        val pos = p * table.size
        val i = floor(pos).toInt() % table.size
        val j = (i + 1) % table.size
        val frac = pos - floor(pos)
        return table[i] * (1.0 - frac) + table[j] * frac
    }

    private val WALK_VERTICAL = zeroMeanTable { p ->
        1.00 * bump(p, 0.00, 0.045) -
            0.45 * bump(p, 0.13, 0.070) +
            0.55 * bump(p, 0.42, 0.090) -
            0.65 * bump(p, 0.72, 0.130)
    }
    private val WALK_FORWARD = zeroMeanTable { p ->
        -0.50 * bump(p, 0.03, 0.05) +
            0.45 * bump(p, 0.40, 0.09) -
            0.15 * bump(p, 0.75, 0.15)
    }
    private val RUN_VERTICAL = zeroMeanTable { p ->
        // 一个主落地峰 + 一个负向腾空谷：50Hz 采样下每步只产生一个可数峰，
        // 避免目标 App 的峰计数把支撑期次峰也算成一步。
        // 峰宽按 15Hz 采样（运动世界校园实际注册 66667us）留足宽度，
        // 否则 66ms 才采一次，窄峰会漏掉约一半的步。
        1.00 * bump(p, 0.00, 0.120) -
            0.85 * bump(p, 0.55, 0.220)
    }
    private val RUN_FORWARD = zeroMeanTable { p ->
        -0.60 * bump(p, 0.02, 0.04) +
            0.50 * bump(p, 0.25, 0.08)
    }

    private fun smoothstep(edge0: Double, edge1: Double, x: Double): Double {
        var t = (x - edge0) / (edge1 - edge0)
        t = max(0.0, min(1.0, t))
        return t * t * (3.0 - 2.0 * t)
    }

    private fun hashUnit(n: Long): Double {
        var x = STEP_SALT xor (n * -0x61c8864680b583ebL)
        x = (x xor (x ushr 33)) * -0xae502812aa7333L
        x = (x xor (x ushr 33)) * -0x3b314601e57a13adL
        x = x xor (x ushr 33)
        return (x ushr 11).toDouble() / (1L shl 53).toDouble() * 2.0 - 1.0
    }

    /**
     * 从开始到 tSec 的连续累计步数。步频带 ±2% 的缓慢起伏，积分后仍然
     * 与步数/步事件同源。
     */
    fun stepsAt(tSec: Double, cadenceSpm: Double): Double {
        val base = cadenceSpm.coerceIn(
            LabGaitState.MIN_CADENCE.toDouble(),
            LabGaitState.MAX_CADENCE.toDouble(),
        ) / 60.0
        val a = 0.02 * (CADENCE_NOISE_PERIOD_A / (2.0 * PI)) *
            sin(2.0 * PI * tSec / CADENCE_NOISE_PERIOD_A)
        val b = 0.01 * (CADENCE_NOISE_PERIOD_B / (2.0 * PI)) *
            sin(2.0 * PI * tSec / CADENCE_NOISE_PERIOD_B)
        return base * (tSec + a + b)
    }

    /**
     * 生成当前步相位下的三轴加速度（m/s²，含重力）。
     * X 左右、Y 前后、Z 竖直；峰值位置与 stepsAt() 的整数步边界对齐。
     */
    fun accelerometer(stepsFloat: Double, speed: Double = 2.8): FloatArray {
        val stepIndex = floor(stepsFloat).toLong()
        val phase = stepsFloat - stepIndex
        val runW = smoothstep(1.8, 2.8, speed)
        val walkAmp = 2.0 + 1.0 * speed
        val runAmp = 6.0 + 1.5 * speed
        val amp = walkAmp * (1.0 - runW) + runAmp * runW

        val vertical = lookup(WALK_VERTICAL, phase) * (1.0 - runW) +
            lookup(RUN_VERTICAL, phase) * runW
        val forward = lookup(WALK_FORWARD, phase) * (1.0 - runW) +
            lookup(RUN_FORWARD, phase) * runW

        val strength = 1.0 + 0.12 * hashUnit(stepIndex)
        val legSign = if (stepIndex % 2L == 0L) 1.0 else -1.0
        val legScale = strength * (1.0 + LEG_ASYMMETRY * legSign)
        val side = if (stepIndex % 2L == 0L) 1.0 else -1.0
        val lateral = 0.12 * amp * sin(PI * stepsFloat) +
            0.1 * amp * side * bump(phase, 0.02, 0.05)

        val z = max(0.0, GRAVITY + legScale * amp * vertical)
        return floatArrayOf(
            (legScale * lateral).toFloat(),
            (legScale * 0.35 * amp * forward).toFloat(),
            z.toFloat(),
        )
    }

    fun stepCounter(stepsFloat: Double, base: Double): Float =
        (base + floor(stepsFloat)).toFloat()

    fun stepDetector(): Float = 1f
}
