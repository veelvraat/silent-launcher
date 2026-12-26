package io.github.veelvraat.silentlauncher

import android.os.Build
import android.view.View
import android.view.Window
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager

/** Keeps the view's content clear of the system bars, and of the keyboard when asked. */
@Suppress("DEPRECATION")
fun View.padForSystemBars(keyboard: Boolean = false) = setOnApplyWindowInsetsListener { view, insets ->
    if (Build.VERSION.SDK_INT >= 30) {
        var types = WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
        if (keyboard) types = types or WindowInsets.Type.ime()
        val i = insets.getInsets(types)
        view.setPadding(i.left, i.top, i.right, i.bottom)
    } else {
        // Here the bottom inset may include the keyboard; the stable one never does.
        val bottom = if (keyboard) insets.systemWindowInsetBottom
        else minOf(insets.systemWindowInsetBottom, insets.stableInsetBottom)
        var left = insets.systemWindowInsetLeft
        var top = insets.systemWindowInsetTop
        var right = insets.systemWindowInsetRight
        // Without the status bar, only this keeps the content clear of the camera.
        if (Build.VERSION.SDK_INT >= 28) insets.displayCutout?.let {
            left = maxOf(left, it.safeInsetLeft)
            top = maxOf(top, it.safeInsetTop)
            right = maxOf(right, it.safeInsetRight)
        }
        view.setPadding(left, top, right, bottom)
    }
    insets
}

@Suppress("DEPRECATION")
private const val BEHIND_BARS = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
    View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION

@Suppress("DEPRECATION")
fun Window.drawBehindSystemBars() {
    if (Build.VERSION.SDK_INT >= 30) setDecorFitsSystemWindows(false) else decorView.systemUiVisibility = BEHIND_BARS
}

/** When hidden, a swipe from the top edge shows the bar for a moment. */
@Suppress("DEPRECATION")
fun Window.hideStatusBar(hide: Boolean) {
    if (Build.VERSION.SDK_INT >= 28) {
        // Otherwise the system leaves a black strip next to the camera when there is no status bar.
        val mode = if (hide) WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_DEFAULT
        if (attributes.layoutInDisplayCutoutMode != mode) attributes = attributes.apply { layoutInDisplayCutoutMode = mode }
    }
    if (Build.VERSION.SDK_INT >= 30) {
        val controller = decorView.windowInsetsController ?: return
        controller.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (hide) controller.hide(WindowInsets.Type.statusBars()) else controller.show(WindowInsets.Type.statusBars())
    } else {
        val hidden = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
        decorView.systemUiVisibility = if (hide) BEHIND_BARS or hidden else BEHIND_BARS
    }
}
