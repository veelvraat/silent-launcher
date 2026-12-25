package io.github.veelvraat.silentlauncher

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * All pages side by side. Swiping sideways changes the page; a long press is reported with its position.
 * The first child comes from the layout and is the notifications page, to the left of page 0.
 */
class Workspace(context: Context, attrs: AttributeSet?) : ViewGroup(context, attrs) {
    var onLongPress: (x: Float, y: Float) -> Unit = { _, _ -> }
    var onPageChanged: () -> Unit = {}

    var currentPage = 0
        private set
    var isScrolling = false
        private set

    private val config = ViewConfiguration.get(context)
    private var animator: ValueAnimator? = null
    private var velocity: VelocityTracker? = null
    private var downX = 0f
    private var downY = 0f
    private var downScroll = 0
    private val longPress = Runnable { onLongPress(downX, downY) }

    val pageCount get() = childCount - 1
    val showsNotifications get() = currentPage == NOTIFICATIONS

    fun page(index: Int) = getChildAt(index + 1) as PageLayout

    /** Only when a home screen page is open, not the notifications. */
    fun current() = page(currentPage)

    fun showPage(index: Int, animate: Boolean = true) {
        val page = index.coerceIn(NOTIFICATIONS, (pageCount - 1).coerceAtLeast(0))
        val changed = page != currentPage
        currentPage = page
        animator?.cancel()
        if (animate && width > 0) {
            animator = ValueAnimator.ofInt(scrollX, page * width).apply {
                duration = 250
                addUpdateListener { scrollTo(it.animatedValue as Int, 0) }
                start()
            }
        } else {
            scrollTo(page * width, 0)
        }
        if (changed) onPageChanged()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        val w = MeasureSpec.makeMeasureSpec(measuredWidth, MeasureSpec.EXACTLY)
        val h = MeasureSpec.makeMeasureSpec(measuredHeight, MeasureSpec.EXACTLY)
        for (i in 0 until childCount) getChildAt(i).measure(w, h)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val width = r - l
        for (i in 0 until childCount) getChildAt(i).layout((i - 1) * width, 0, i * width, b - t)
        if (changed) scrollTo(currentPage * width, 0)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        // Done here, because a widget can keep onInterceptTouchEvent from being called.
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                removeCallbacks(longPress)
                postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_MOVE -> if (movedBeyondSlop(event)) removeCallbacks(longPress)
            else -> removeCallbacks(longPress)
        }
        return super.dispatchTouchEvent(event)
    }

    private fun movedBeyondSlop(event: MotionEvent) =
        maxOf(abs(event.x - downX), abs(event.y - downY)) > config.scaledTouchSlop

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        track(event)
        return isScrolling
    }

    @SuppressLint("ClickableViewAccessibility") // Only swipes end up here, never clicks.
    override fun onTouchEvent(event: MotionEvent): Boolean {
        track(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> if (isScrolling) {
                val last = (pageCount - 1) * width
                scrollTo((downScroll + downX - event.x).roundToInt().coerceIn(NOTIFICATIONS * width, last), 0)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (isScrolling) {
                isScrolling = false
                showPage(pageAfterSwipe(cancelled = event.actionMasked == MotionEvent.ACTION_CANCEL))
            }
        }
        return true
    }

    private fun track(event: MotionEvent) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                velocity?.recycle()
                velocity = VelocityTracker.obtain()
                animator?.cancel()
                downScroll = scrollX
                // Catches a page that is still moving.
                isScrolling = width > 0 && scrollX % width != 0
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = abs(event.x - downX)
                if (dx > config.scaledTouchSlop && dx > abs(event.y - downY)) isScrolling = true
            }
        }
        velocity?.addMovement(event)
    }

    private fun pageAfterSwipe(cancelled: Boolean): Int {
        val speed = velocity?.run { computeCurrentVelocity(1000); xVelocity } ?: 0f
        return when {
            cancelled -> currentPage
            speed < -config.scaledMinimumFlingVelocity * 4 -> scrollX.floorDiv(width) + 1
            speed > config.scaledMinimumFlingVelocity * 4 -> (scrollX - 1).floorDiv(width)
            else -> (scrollX.toFloat() / width).roundToInt()
        }
    }

    /** True when a view under the finger scrolls vertically, such as a list in a widget. */
    fun scrollsVerticallyAt(x: Float, y: Float): Boolean {
        val location = IntArray(2)
        fun scrolls(view: View): Boolean {
            view.getLocationInWindow(location)
            val inside = x >= location[0] && x < location[0] + view.width &&
                y >= location[1] && y < location[1] + view.height
            if (!inside || view.visibility != VISIBLE) return false
            if (view.canScrollVertically(1) || view.canScrollVertically(-1)) return true
            return view is ViewGroup && (0 until view.childCount).any { scrolls(view.getChildAt(it)) }
        }
        return scrolls(getChildAt(currentPage + 1))
    }

    companion object {
        /** The position of the notifications page. */
        const val NOTIFICATIONS = -1
    }
}
