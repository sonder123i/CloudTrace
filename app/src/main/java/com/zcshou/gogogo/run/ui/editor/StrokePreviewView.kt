package com.zcshou.gogogo.run.ui.editor

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Point
import android.util.AttributeSet
import android.view.View
import com.zcshou.gogogo.run.ui.theme.ThemeHelper

/** 锁图时直接追加屏幕坐标，收笔后交回地图显示平滑后的地理轨迹。 */
class StrokePreviewView(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    private val path = Path()
    private val dark = ThemeHelper.isDark(context)
    private val core = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 1.5f * resources.displayMetrics.density
        color = if (dark) 0xFFE2E2E0.toInt() else 0xFF1D1D1F.toInt()
    }
    private val glow = Paint(core).apply {
        strokeWidth = 9f * resources.displayMetrics.density
        color = if (dark) 0x26FFFFFF else 0x261D1D1F
    }

    fun begin(previous: Point?, start: Point) {
        path.rewind()
        val first = previous ?: start
        path.moveTo(first.x.toFloat(), first.y.toFloat())
        if (previous != null) append(start.x.toFloat(), start.y.toFloat())
    }

    fun append(x: Float, y: Float) {
        path.lineTo(x, y)
        postInvalidateOnAnimation()
    }

    fun clear() {
        path.rewind()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawPath(path, glow)
        canvas.drawPath(path, core)
    }
}
