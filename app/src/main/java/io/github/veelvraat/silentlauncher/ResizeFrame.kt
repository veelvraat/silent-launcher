package io.github.veelvraat.silentlauncher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs

/** A frame with four handles around a widget. A touch anywhere else closes it. Works in window coordinates. */
class ResizeFrame(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    private enum class Handle { LEFT, TOP, RIGHT, BOTTOM }

    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        strokeWidth = 2 * density
    }
    private var bounds = RectF()
    private var onResize: (RectF) -> RectF = { it }
    private var active: Handle? = null

    /** onResize gets the edges the user asks for and returns the ones the widget really has now. */
    fun show(bounds: RectF, onResize: (RectF) -> RectF) {
        this.bounds = bounds
        this.onResize = onResize
        visibility = VISIBLE
        invalidate()
    }

    fun hide() {
        visibility = INVISIBLE
        active = null
    }

    private fun center(handle: Handle) = when (handle) {
        Handle.LEFT -> bounds.left to bounds.centerY()
        Handle.TOP -> bounds.centerX() to bounds.top
        Handle.RIGHT -> bounds.right to bounds.centerY()
        Handle.BOTTOM -> bounds.centerX() to bounds.bottom
    }

    @SuppressLint("ClickableViewAccessibility") // There is nothing to click here.
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val origin = windowPosition()
        val x = event.x + origin[0]
        val y = event.y + origin[1]
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val reach = 28 * density
                active = Handle.entries
                    .map { it to center(it).let { (cx, cy) -> maxOf(abs(cx - x), abs(cy - y)) } }
                    .filter { it.second <= reach }.minByOrNull { it.second }?.first
                if (active == null) hide()
            }
            MotionEvent.ACTION_MOVE -> active?.let { handle ->
                val wanted = RectF(bounds)
                when (handle) {
                    Handle.LEFT -> wanted.left = minOf(x, bounds.right - 1)
                    Handle.TOP -> wanted.top = minOf(y, bounds.bottom - 1)
                    Handle.RIGHT -> wanted.right = maxOf(x, bounds.left + 1)
                    Handle.BOTTOM -> wanted.bottom = maxOf(y, bounds.top + 1)
                }
                bounds = onResize(wanted)
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> active = null
        }
        return true
    }

    override fun onDraw(canvas: Canvas) {
        val origin = windowPosition()
        canvas.translate(-origin[0].toFloat(), -origin[1].toFloat())
        paint.style = Paint.Style.STROKE
        canvas.drawRoundRect(bounds, 16 * density, 16 * density, paint)
        paint.style = Paint.Style.FILL
        for (handle in Handle.entries) {
            val (x, y) = center(handle)
            canvas.drawCircle(x, y, 9 * density, paint)
        }
    }
}
