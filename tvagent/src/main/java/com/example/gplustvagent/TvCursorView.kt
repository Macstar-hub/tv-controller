package com.example.gplustvagent

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PointF
import android.view.View
import android.view.WindowManager

internal class TvCursorView(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = 2f
        strokeJoin = Paint.Join.ROUND
    }
    private val arrow = Path().apply {
        moveTo(0f, 0f)
        lineTo(0f, 25f)
        lineTo(6f, 19f)
        lineTo(11f, 28f)
        lineTo(15f, 26f)
        lineTo(10f, 17f)
        lineTo(19f, 17f)
        close()
    }
    private var cursorX = 0f
    private var cursorY = 0f

    fun overlayLayout() = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT,
    ).apply { setTitle("GPlus Mouse Pad") }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        cursorX = w / 2f
        cursorY = h / 2f
    }

    fun move(dx: Int, dy: Int) {
        cursorX = (cursorX + dx * density).coerceIn(0f, (width - 20 * density).coerceAtLeast(0f))
        cursorY = (cursorY + dy * density).coerceIn(0f, (height - 29 * density).coerceAtLeast(0f))
        invalidate()
    }

    fun positionOnScreen(): PointF? {
        if (!isLaidOut || !isShown) return null
        val origin = IntArray(2)
        getLocationOnScreen(origin)
        return PointF(origin[0] + cursorX + density, origin[1] + cursorY + density)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.save()
        canvas.translate(cursorX + density, cursorY + density)
        canvas.scale(density, density)
        paint.color = Color.WHITE
        paint.style = Paint.Style.FILL
        canvas.drawPath(arrow, paint)
        paint.color = Color.BLACK
        paint.style = Paint.Style.STROKE
        canvas.drawPath(arrow, paint)
        canvas.restore()
    }
}
