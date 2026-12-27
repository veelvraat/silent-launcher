package io.github.veelvraat.silentlauncher

import android.content.Context
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import kotlin.math.roundToInt

/** Actions that apps offer to launchers, such as writing a new message. Only the default launcher can see them. */
class Shortcuts(private val context: Context) {
    private val launcherApps = context.getSystemService(LauncherApps::class.java)

    /** The app's fixed ones first, then those it changes as it is used, both in the order it chose. */
    fun of(app: AppEntry): List<ShortcutInfo> {
        val query = LauncherApps.ShortcutQuery()
            .setActivity(app.component)
            .setPackage(app.component.packageName)
            .setQueryFlags(
                LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC
            )
        val found = try {
            if (launcherApps.hasShortcutHostPermission()) launcherApps.getShortcuts(query, app.user) else null
        } catch (_: RuntimeException) {
            // The profile may be paused, locked or just removed.
            null
        }
        return found.orEmpty().filter { it.isEnabled }
            .sortedWith(compareBy({ !it.isDeclaredInManifest }, { it.rank })).take(LIMIT)
    }

    /** Drawn in one size, because a menu shows icons as big as they are. */
    fun icon(shortcut: ShortcutInfo): Drawable? {
        val metrics = context.resources.displayMetrics
        val icon = try {
            launcherApps.getShortcutIconDrawable(shortcut, metrics.densityDpi)
        } catch (_: RuntimeException) {
            null
        } ?: return null
        val size = (ICON_DP * metrics.density).roundToInt()
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        icon.setBounds(0, 0, size, size)
        icon.draw(Canvas(bitmap))
        return BitmapDrawable(context.resources, bitmap)
    }

    /** Throws a [RuntimeException] when the shortcut or its app is gone or blocked. */
    fun start(shortcut: ShortcutInfo) = launcherApps.startShortcut(shortcut, null, null)

    private companion object {
        const val LIMIT = 5
        const val ICON_DP = 32
    }
}
