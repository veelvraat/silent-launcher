package io.github.veelvraat.silentlauncher

import android.annotation.SuppressLint
import android.appwidget.AppWidgetHostView
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.util.AttributeSet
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

    /** Replaces the children, without touching those that are already here. */
    fun show(items: List<Pair<HomeItem, View>>) {
        val wanted = items.map { it.second }.toSet()
        children().filter { it !in wanted }.forEach(::removeView)
        for ((item, view) in items) {
            if (view.parent === this) {
                if (view.item != item) view.layoutParams = Cells(item)
            } else {
                (view.parent as? ViewGroup)?.removeView(view)
                addView(view, Cells(item))
            }
        }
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
            val size = iconPxInCell(iconPx, width, height, labelHeight, density)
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

/** The icon that fits in one cell, never larger than the size from the settings. */
fun iconPxInCell(iconPx: Int, width: Int, height: Int, labelHeight: Int, density: Float) =
    minOf(iconPx, width - (8 * density).toInt(), height - labelHeight).coerceAtLeast(1)

/**
 * Icons in the drawer follow those on the home screen. The drawer always shows a caption,
 * so when the home screen does not, the icon is smaller and the caption still fits.
 */
fun drawerIconPx(homeIconPx: Int, homeShowsLabels: Boolean, captionPx: Int, maxPx: Int) =
    (if (homeShowsLabels) homeIconPx else homeIconPx - captionPx).coerceIn(1, maxPx.coerceAtLeast(1))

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

/** An app icon with the number of notifications in its corner. */
class BadgedIconView(context: Context, attrs: AttributeSet?) : ImageView(context, attrs) {
    private val density = resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = context.getColor(R.color.danger) }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }

    /** Nothing is shown for 0. */
    var badge = 0
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (badge == 0) return
        val text = if (badge > 99) "99+" else badge.toString()
        val height = maxOf(width * 0.38f, 16 * density)
        textPaint.textSize = height * 0.68f
        // Round for one digit, longer for more.
        val badgeWidth = maxOf(height, textPaint.measureText(text) + height * 0.5f)
        val left = if (layoutDirection == LAYOUT_DIRECTION_RTL) 0f else width - badgeWidth
        canvas.drawRoundRect(left, 0f, left + badgeWidth, height, height / 2, height / 2, fill)
        val baseline = height / 2 - (textPaint.ascent() + textPaint.descent()) / 2
        canvas.drawText(text, left + badgeWidth / 2, baseline, textPaint)
    }
}

/** Dots that show which page is open. The ring is the notifications page, immediately left of home. */
class PageIndicator(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private var count = 1
    private var current = 0
    private var home = 0

    fun show(count: Int, current: Int, home: Int = 0) {
        this.count = count
        this.current = current
        this.home = home
        contentDescription = if (current == Workspace.NOTIFICATIONS) resources.getString(R.string.notifications)
        else resources.getString(R.string.page_position, current + 1, count)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val density = resources.displayMetrics.density
        val dots = count + 1
        // Many pages still have to fit the width.
        val step = minOf(14 * density, width.toFloat() / dots)
        val radius = minOf(3 * density, step / 3)
        paint.strokeWidth = density
        for (slot in 0 until dots) {
            val page = when {
                slot < home -> slot
                slot == home -> Workspace.NOTIFICATIONS
                else -> slot - 1
            }
            val ring = page == Workspace.NOTIFICATIONS && page != current
            paint.style = if (ring) Paint.Style.STROKE else Paint.Style.FILL
            paint.alpha = if (page == current) 255 else if (ring) 170 else 110
            canvas.drawCircle(width / 2f + (slot - (dots - 1) / 2f) * step, height / 2f, radius, paint)
        }
    }
}
