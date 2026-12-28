package io.github.veelvraat.silentlauncher

import android.content.Context
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.UserHandle
import kotlin.math.roundToInt

/** A shortcut on the home screen, as its app describes it now. */
class PinnedShortcut(val info: ShortcutInfo, val icon: Drawable?) {
    val label = info.shortLabel?.toString().orEmpty()
}

/** Actions that apps offer to launchers, such as writing a new message. Only the default launcher can see them. */
class Shortcuts(private val context: Context) {
    private val repository = AppRepository(context)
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

    fun idOf(shortcut: ShortcutInfo) =
        ShortcutId(PackageId(shortcut.`package`, repository.profileOf(shortcut.userHandle)), shortcut.id)

    /** What apps have put on the home screen. Slow, because it loads icons. */
    fun pinned(): Map<ShortcutId, PinnedShortcut> = repository.profiles.flatMap(::pinnedIn).associate {
        val density = context.resources.displayMetrics.densityDpi
        val icon = try {
            launcherApps.getShortcutBadgedIconDrawable(it, density)
        } catch (_: RuntimeException) {
            null
        }
        idOf(it) to PinnedShortcut(it, icon)
    }

    private fun pinnedIn(user: UserHandle): List<ShortcutInfo> = try {
        val query = LauncherApps.ShortcutQuery().setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED)
        if (launcherApps.hasShortcutHostPermission()) launcherApps.getShortcuts(query, user).orEmpty() else emptyList()
    } catch (_: RuntimeException) {
        emptyList()
    }

    /** Tells the system which shortcuts are on the home screen, because it keeps the others until they are given up. */
    fun keepOnly(used: Set<ShortcutId>) {
        if (!launcherApps.hasShortcutHostPermission()) return
        for (user in repository.profiles) {
            val profile = repository.profileOf(user)
            val pinned = pinnedIn(user).groupBy({ it.`package` }, { it.id })
            val wanted = used.filter { it.app.profile == profile }.groupBy({ it.app.name }, { it.id })
            for (name in pinned.keys + wanted.keys) {
                val ids = wanted[name].orEmpty()
                if (ids.toSet() == pinned[name].orEmpty().toSet()) continue
                try {
                    launcherApps.pinShortcuts(name, ids, user)
                } catch (_: RuntimeException) {
                    // The profile may be paused, or the app gone.
                }
            }
        }
    }

    /** Drawn in one size, because a menu shows icons as big as they are. */
    fun icon(shortcut: ShortcutInfo, sizeDp: Int = ICON_DP): Drawable? {
        val metrics = context.resources.displayMetrics
        val icon = try {
            launcherApps.getShortcutIconDrawable(shortcut, metrics.densityDpi)
        } catch (_: RuntimeException) {
            null
        } ?: return null
        val size = (sizeDp * metrics.density).roundToInt()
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
