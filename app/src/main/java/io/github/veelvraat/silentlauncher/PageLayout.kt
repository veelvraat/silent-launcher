package io.github.veelvraat.silentlauncher

import android.annotation.SuppressLint
import android.appwidget.AppWidgetHostView
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import android.os.Bundle
import android.util.SizeF
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView

/** One home screen page: a grid whose children take up whole cells. */
@SuppressLint("ViewConstructor")
class PageLayout(context: Context) : ViewGroup(context) {
    class Cells(val item: HomeItem) : LayoutParams(0, 0)

    private var columns = 1
    private var rows = 1
    private var iconPx = 0
    private var target: HomeItem? = null
    private val density = resources.displayMetrics.density
    private val targetPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 2 * density
    }

    val cellWidth get() = width.toFloat() / columns
    val cellHeight get() = height.toFloat() / rows

    init { setWillNotDraw(false) }

    fun configure(config: LauncherConfig) {
        columns = config.columns
        rows = config.rows
        iconPx = (config.iconSize * density).toInt()
        requestLayout()
    }

    fun childAt(x: Float, y: Float): View? {
        val cx = (x / cellWidth).toInt()
        val cy = (y / cellHeight).toInt()
        return children().firstOrNull { it.item.covers(cx, cy) }
    }

    fun childFor(item: HomeItem): View? = children().firstOrNull { it.item == item }

    private fun children() = (0 until childCount).map(::getChildAt)

    /** Outlines the cells where a dragged item would land. */
    fun showTarget(item: HomeItem?) {
        if (target == item) return
        target = item
        invalidate()
    }

    fun boundsOf(i: HomeItem) =
        RectF(i.x * cellWidth, i.y * cellHeight, (i.x + i.w) * cellWidth, (i.y + i.h) * cellHeight)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val height = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(width, height)
        for (child in children()) {
            val item = child.item
            measureItem(child, width * item.w / columns, height * item.h / rows)
        }
    }

    /** Also used for a dragged icon, which is not on a page yet. */
    fun measureItem(view: View, width: Int, height: Int) {
        view.findViewById<ImageView>(R.id.icon)?.takeIf { view !is AppWidgetHostView }?.let { icon ->
            val label = view.findViewById<TextView>(R.id.label)
            val labelHeight = if (label.visibility == GONE) 0 else label.lineHeight + (6 * density).toInt()
            val size = minOf(iconPx, width - (8 * density).toInt(), height - labelHeight).coerceAtLeast(1)
            icon.layoutParams.width = size
            icon.layoutParams.height = size
            icon.requestLayout()
        }
        view.measure(
            MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY),
        )
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        for (child in children()) {
            val bounds = boundsOf(child.item)
            val left = bounds.left.toInt()
            val top = bounds.top.toInt()
            child.layout(left, top, left + child.measuredWidth, top + child.measuredHeight)
            if (child is AppWidgetHostView) reportSize(child)
        }
    }

    /** Tells the widget's app how much room there is, so that it can pick a matching layout. */
    @Suppress("DEPRECATION")
    private fun reportSize(view: AppWidgetHostView) {
        val size = SizeF(view.width / density, view.height / density)
        if (view.getTag(R.id.widget_size) == size) return
        view.setTag(R.id.widget_size, size)
        view.post {
            if (Build.VERSION.SDK_INT >= 31) {
                view.updateAppWidgetSize(Bundle(), listOf(size))
            } else {
                val w = size.width.toInt()
                val h = size.height.toInt()
                view.updateAppWidgetSize(null, w, h, w, h)
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        val bounds = target?.let(::boundsOf) ?: return
        val inset = 4 * density
        bounds.inset(inset, inset)
        canvas.drawRoundRect(bounds, 16 * density, 16 * density, targetPaint)
    }

    override fun checkLayoutParams(p: LayoutParams?) = p is Cells
    override fun shouldDelayChildPressedState() = true

    private val View.item get() = (layoutParams as Cells).item
}

/** Draws another view, scaled to its own width: page previews and dragged items. */
@SuppressLint("ViewConstructor")
class SnapshotView(context: Context, private val source: View) : View(context) {
    override fun onDraw(canvas: Canvas) {
        if (source.width == 0) return
        val scale = width.toFloat() / source.width
        canvas.scale(scale, scale)
        source.draw(canvas)
    }
}

/** Dots that show which page is open. */
class PageIndicator(context: Context, attrs: android.util.AttributeSet?) : View(context, attrs) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private var count = 1
    private var current = 0

    fun show(count: Int, current: Int) {
        this.count = count
        this.current = current
        contentDescription = resources.getString(R.string.page_position, current + 1, count)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (count < 2) return
        val density = resources.displayMetrics.density
        // Many pages still have to fit the width.
        val step = minOf(14 * density, width.toFloat() / count)
        val radius = minOf(3 * density, step / 3)
        for (i in 0 until count) {
            paint.alpha = if (i == current) 255 else 110
            canvas.drawCircle(width / 2f + (i - (count - 1) / 2f) * step, height / 2f, radius, paint)
        }
    }
}
