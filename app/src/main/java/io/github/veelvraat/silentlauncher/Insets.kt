package io.github.veelvraat.silentlauncher

import android.os.Build
import android.view.View
import android.view.WindowInsets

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
        view.setPadding(insets.systemWindowInsetLeft, insets.systemWindowInsetTop, insets.systemWindowInsetRight, bottom)
    }
    insets
}
