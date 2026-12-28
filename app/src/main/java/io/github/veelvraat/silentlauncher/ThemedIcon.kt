package io.github.veelvraat.silentlauncher

import android.content.Context
import android.content.pm.LauncherActivityInfo
import android.content.res.Configuration
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import androidx.annotation.RequiresApi

/** With the badge of its profile. */
fun LauncherActivityInfo.icon(context: Context, density: Int, themed: Boolean): Drawable {
    val icon = if (themed && Build.VERSION.SDK_INT >= 33) getIcon(density)?.themed(context) else null
    return if (icon != null) context.packageManager.getUserBadgedIcon(icon, user) else getBadgedIcon(density)
}

/** The app's one-color picture in the colors that Android takes from the wallpaper. Null when the app has no such picture. */
@RequiresApi(33)
private fun Drawable.themed(context: Context): Drawable? {
    val picture = (this as? AdaptiveIconDrawable)?.monochrome?.mutate() ?: return null
    val mode = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
    val isDark = mode == Configuration.UI_MODE_NIGHT_YES
    // The same shades as in Android's own launcher.
    val back = if (isDark) android.R.color.system_accent2_800 else android.R.color.system_accent1_100
    picture.setTint(context.getColor(if (isDark) android.R.color.system_accent1_200 else android.R.color.system_accent1_700))
    return AdaptiveIconDrawable(ColorDrawable(context.getColor(back)), picture)
}
