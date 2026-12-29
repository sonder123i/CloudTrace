package com.zcshou.gogogo.run.ui.editor

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.View
import com.zcshou.gogogo.R
import com.zcshou.gogogo.run.ui.theme.FiberStyle
import com.zcshou.gogogo.run.ui.theme.ThemeHelper
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * V4.0 光学取景目镜（Optical Reticle）。
 *
 * - 外圈徕卡/蔡司风格游标刻度环：每 5° 细刻度、45° 主刻度、0/90/180/270 方位强调；
 * - 中心十字准星 + 角度游标点；
 * - 双层光纤跑道框：12dp 15% 漫反射光晕 + 2.5dp 100% 锐利核心线；
 * - 合焦反馈：旋转到 0° / ±90° / 180° 的 ±0.75° 内触发一次微闪烁 + CLOCK_TICK 机械触觉。
 *
 * API 与旧 TrackCrosshairView 保持一致，Activity 侧只需换类型。
 */
class OpticalReticleView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val track = Path()
    private var templatePoints: List<Pair<Double, Double>> = emptyList()
    private var rotationDeg = 0.0
    private var scale = 0f
    private var extent = 0f

    /** 模板点由 TrackTemplates 缓存。平移不改变比例时，复用整张准星。 */
    fun setTrack(points: List<Pair<Double, Double>>, angle: Double, pixelsPerUnit: Float) {
        if (points === templatePoints && rotationDeg == angle && scale == pixelsPerUnit) return
        if (points !== templatePoints || rotationDeg != angle) checkFocus(angle)
        templatePoints = points
        rotationDeg = angle
        scale = pixelsPerUnit
        rebuildTrack()
        invalidate()
    }

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = v * density

    private val accent = context.getColor(R.color.pf_volt)
    private val accentSoft = context.getColor(R.color.pf_cyan)
    private val inkSecondary = context.getColor(R.color.pf_text_secondary)
    private val inkPrimary = context.getColor(R.color.pf_text_primary)

    private val isDark = ThemeHelper.isDark(context)

    /** 跑道外描边：6dp / 22% 靛蓝柔光，任何地图上都保持锐利边界。 */
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(6f)
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
        color = FiberStyle.glowColor(context)
        alpha = FiberStyle.GLOW_ALPHA
    }
    /** 跑道核心实线：3dp 光纤渐变（靛蓝 → 冰青 → 紫罗兰）。 */
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(3f)
        strokeJoin = Paint.Join.ROUND
        color = if (isDark) 0xFFFFFFFF.toInt() else 0xFF1D1D1F.toInt()
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = accent
        alpha = 15 // 6%
    }

    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(0.8f)
        color = inkSecondary
        alpha = 110
    }
    private val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
        color = inkSecondary
        alpha = 160
    }
    private val cardinalPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1.6f)
        color = accentSoft
        alpha = 220
    }
    private val crossGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(5f)
        color = if (isDark) 0xFF5CE1E6.toInt() else 0xFFFFFFFF.toInt()
        alpha = if (isDark) 0x66 else 0x55
    }
    private val crossPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2f)
        color = if (isDark) 0xFFFFFFFF.toInt() else 0xFF1D1D1F.toInt()
        alpha = 255
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = accent
    }
    private val needlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = accentSoft
    }
    private val flashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(2f)
        color = accentSoft
    }
    private val dash = DashPathEffect(floatArrayOf(dp(6f), dp(5f)), 0f)

    private var flashAlpha = 0f
    private var flashAnimator: ValueAnimator? = null
    private var lastFocusKey: Int = Int.MIN_VALUE

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0) trackPaint.shader = FiberStyle.linear(context, w, h)
        rebuildTrack()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f

        val ringRadius = max(dp(120f), extent + dp(26f))

        drawTickRing(canvas, cx, cy, ringRadius)
        drawCornerFrame(canvas, cx, cy, ringRadius)
        drawCrosshair(canvas, cx, cy)
        if (flashAlpha > 0f) {
            flashPaint.alpha = (flashAlpha * 255).toInt().coerceIn(0, 255)
            canvas.drawCircle(cx, cy, ringRadius, flashPaint)
        }

        canvas.drawPath(track, fillPaint)
        canvas.drawPath(track, glowPaint)
        canvas.drawPath(track, trackPaint)
    }

    // ---------------------------------------------------------------- 刻度环

    /** 四角取景框线：徕卡取景器式 L 形括号，强化「正在瞄准」的镜头感。 */
    private fun drawCornerFrame(canvas: Canvas, cx: Float, cy: Float, ringRadius: Float) {
        val half = ringRadius + dp(7f)
        val arm = dp(18f)
        val inset = dp(2f)
        val paint = if (flashAlpha > 0f) flashPaint else ringPaint
        // 记录原始描边参数，画完按各自初值恢复（ringPaint 是 0.8dp，不能统一写成 1px）
        val originalStroke = paint.strokeWidth
        val originalAlpha = paint.alpha
        paint.strokeWidth = dp(1.2f)
        paint.alpha = if (flashAlpha > 0f) {
            (flashAlpha * 240).toInt().coerceIn(0, 255)
        } else {
            150
        }
        // 左上
        canvas.drawLine(cx - half, cy - half + arm, cx - half, cy - half + inset, paint)
        canvas.drawLine(cx - half + inset, cy - half, cx - half + arm, cy - half, paint)
        // 右上
        canvas.drawLine(cx + half - arm, cy - half, cx + half - inset, cy - half, paint)
        canvas.drawLine(cx + half, cy - half + inset, cx + half, cy - half + arm, paint)
        // 左下
        canvas.drawLine(cx - half, cy + half - arm, cx - half, cy + half - inset, paint)
        canvas.drawLine(cx - half + inset, cy + half, cx - half + arm, cy + half, paint)
        // 右下
        canvas.drawLine(cx + half - arm, cy + half, cx + half - inset, cy + half, paint)
        canvas.drawLine(cx + half, cy + half - arm, cx + half, cy + half - inset, paint)
        // 恢复描边参数，避免影响后续刻度绘制
        paint.strokeWidth = originalStroke
        paint.alpha = originalAlpha
    }

    private val tickX = FloatArray(72) { sin(Math.toRadians(it * 5.0)).toFloat() }
    private val tickY = FloatArray(72) { -cos(Math.toRadians(it * 5.0)).toFloat() }
    private val ticks = FloatArray(72 * 4)

    private fun drawTickRing(canvas: Canvas, cx: Float, cy: Float, radius: Float) {
        canvas.drawCircle(cx, cy, radius, ringPaint)

        // 64 个小刻度、4 个斜向大刻度、4 个正向刻度，按画笔批量提交。
        var minor = 0
        var major = 64 * 4
        var cardinal = 68 * 4
        for (i in tickX.indices) {
            val index: Int
            val len: Float
            when {
                i % 18 == 0 -> { index = cardinal; cardinal += 4; len = dp(14f) }
                i % 9 == 0 -> { index = major; major += 4; len = dp(9f) }
                else -> { index = minor; minor += 4; len = dp(4.5f) }
            }
            ticks[index] = cx + tickX[i] * radius
            ticks[index + 1] = cy + tickY[i] * radius
            ticks[index + 2] = cx + tickX[i] * (radius - len)
            ticks[index + 3] = cy + tickY[i] * (radius - len)
        }
        canvas.drawLines(ticks, 0, 64 * 4, ringPaint)
        canvas.drawLines(ticks, 64 * 4, 4 * 4, tickPaint)
        canvas.drawLines(ticks, 68 * 4, 4 * 4, cardinalPaint)

        // 当前角度游标
        val rad = Math.toRadians(rotationDeg)
        val nx = cx + sin(rad).toFloat() * radius
        val ny = cy - cos(rad).toFloat() * radius
        canvas.drawCircle(nx, ny, dp(3.2f), needlePaint)
        canvas.drawCircle(nx, ny, dp(6.5f), ringPaint)
    }

    private fun drawCrosshair(canvas: Canvas, cx: Float, cy: Float) {
        val len = dp(26f)
        val gap = dp(8f)
        // 双层光学线：先画高对比外光晕，再压 2dp 核心实线
        crossGlowPaint.pathEffect = dash
        canvas.drawLine(cx - len, cy, cx - gap, cy, crossGlowPaint)
        canvas.drawLine(cx + gap, cy, cx + len, cy, crossGlowPaint)
        canvas.drawLine(cx, cy - len, cx, cy - gap, crossGlowPaint)
        canvas.drawLine(cx, cy + gap, cx, cy + len, crossGlowPaint)
        crossGlowPaint.pathEffect = null
        canvas.drawCircle(cx, cy, dp(8f), crossGlowPaint)

        crossPaint.pathEffect = dash
        canvas.drawLine(cx - len, cy, cx - gap, cy, crossPaint)
        canvas.drawLine(cx + gap, cy, cx + len, cy, crossPaint)
        canvas.drawLine(cx, cy - len, cx, cy - gap, crossPaint)
        canvas.drawLine(cx, cy + gap, cx, cy + len, crossPaint)
        crossPaint.pathEffect = null
        canvas.drawCircle(cx, cy, dp(6.5f), crossPaint)
        canvas.drawCircle(cx, cy, dp(2f), dotPaint)
    }

    // ---------------------------------------------------------------- 光纤跑道

    private fun rebuildTrack() {
        track.rewind()
        extent = 0f
        if (templatePoints.size < 3 || scale <= 0f) return
        val cx = width / 2f
        val cy = height / 2f
        val rad = Math.toRadians(rotationDeg)
        val cosR = cos(rad).toFloat()
        val sinR = sin(rad).toFloat()
        var radiusSquared = 0f
        templatePoints.forEachIndexed { index, (x, y) ->
            val mx = (x * scale).toFloat()
            val my = (y * scale).toFloat()
            radiusSquared = max(radiusSquared, mx * mx + my * my)
            val east = mx * cosR + my * sinR
            val north = -mx * sinR + my * cosR
            if (index == 0) track.moveTo(cx + east, cy - north)
            else track.lineTo(cx + east, cy - north)
        }
        track.close()
        extent = kotlin.math.sqrt(radiusSquared)
    }

    // ---------------------------------------------------------------- 合焦反馈

    /** 归一化到 (-180, 180]。 */
    private fun normalize(angle: Double): Double {
        var a = angle % 360.0
        if (a > 180) a -= 360
        if (a <= -180) a += 360
        return a
    }

    private fun checkFocus(angle: Double) {
        val normalized = normalize(angle)
        val target = FOCUS_ANGLES.minByOrNull { abs(normalize(normalized - it)) } ?: return
        val delta = abs(normalize(normalized - target))
        if (delta > FOCUS_TOLERANCE_DEG) {
            lastFocusKey = Int.MIN_VALUE
            return
        }
        val key = (target * 10).toInt()
        if (key == lastFocusKey) return
        lastFocusKey = key
        playFocusFlash()
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }

    private fun playFocusFlash() {
        flashAnimator?.cancel()
        flashAlpha = 1f
        flashAnimator = ValueAnimator.ofFloat(1f, 0f).apply {
            duration = 180L
            addUpdateListener {
                flashAlpha = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        flashAnimator?.cancel()
        flashAnimator = null
        super.onDetachedFromWindow()
    }

    private companion object {
        const val FOCUS_TOLERANCE_DEG = 0.75
        val FOCUS_ANGLES = doubleArrayOf(0.0, 90.0, 180.0, -90.0)
    }
}
