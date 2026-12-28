package io.github.veelvraat.silentlauncher

import android.content.ComponentName
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import androidx.annotation.RequiresApi
import java.text.Collator

class AppEntry(
    val component: ComponentName,
    val user: UserHandle,
    val label: String,
    val icon: Drawable,
    /** [PERSONAL], [WORK], or a serial number for other profiles, such as cloned apps. */
    val profile: String,
    /** Component and profile serial number: stable across restarts. */
    val key: String,
    /** Apps that came with the phone cannot be uninstalled. */
    val canUninstall: Boolean = true,
    /** The user or the administrator has paused the work profile or this app. Android explains that when it is opened. */
    val isPaused: Boolean = false,
) {
    val searchName = normalize(label)
    val isWork get() = profile == WORK
    val id = AppId(component.flattenToShortString(), profile)
}

class AppList(
    val apps: List<AppEntry>,
    val hasWorkProfile: Boolean,
    /** What apps have put on the home screen. */
    val pinned: Map<ShortcutId, PinnedShortcut> = emptyMap(),
    val isWorkPaused: Boolean = false,
) {
    val byId = apps.associateBy { it.id }

    /** An app can have several icons; the first one stands for it. */
    val byPackage = apps.reversed().associateBy { it.id.packageId }

    fun withPinned(pinned: Map<ShortcutId, PinnedShortcut>) = AppList(apps, hasWorkProfile, pinned, isWorkPaused)
}

class AppRepository(private val context: Context) {
    private val launcherApps = context.getSystemService(LauncherApps::class.java)
    private val userManager = context.getSystemService(UserManager::class.java)

    /** Slow, because it loads icons. Call it off the main thread. */
    fun load(themedIcons: Boolean): AppList {
        val density = context.resources.displayMetrics.densityDpi
        val collator = Collator.getInstance()
        val profiles = profiles
        val apps = profiles.flatMap { user ->
            val profile = profileOf(user)
            val serial = userManager.getSerialNumberForUser(user)
            val isPaused = userManager.isQuietModeEnabled(user)
            // The profile can disappear while we load it.
            val activities = try {
                launcherApps.getActivityList(null, user)
            } catch (_: SecurityException) {
                emptyList()
            }
            activities.filter { it.componentName.packageName != context.packageName }.map {
                AppEntry(
                    it.componentName, user, it.label.toString(), it.icon(context, density, themedIcons), profile,
                    key = "${it.componentName.flattenToShortString()}#$serial",
                    canUninstall = it.applicationInfo.flags and ApplicationInfo.FLAG_SYSTEM == 0,
                    isPaused = isPaused || it.applicationInfo.flags and ApplicationInfo.FLAG_SUSPENDED != 0,
                )
            }
        }.sortedWith { a, b -> collator.compare(a.label, b.label) }
        val work = profiles.firstOrNull(::isWork)
        return AppList(apps, work != null, isWorkPaused = work != null && userManager.isQuietModeEnabled(work))
    }

    /** Only for the default launcher. When the profile needs a password first, the system asks for it. */
    @RequiresApi(28)
    fun pauseWork(paused: Boolean) {
        profiles.firstOrNull(::isWork)?.let { userManager.requestQuietModeEnabled(paused, it) }
    }

    fun profileOf(user: UserHandle): String = when {
        user == Process.myUserHandle() -> PERSONAL
        isWork(user) -> WORK
        else -> userManager.getSerialNumberForUser(user).toString()
    }

    fun userFor(profile: String): UserHandle? = profiles.firstOrNull { profileOf(it) == profile }

    val profiles: List<UserHandle> get() = launcherApps.profiles

    private fun isWork(user: UserHandle): Boolean {
        if (user == Process.myUserHandle()) return false
        // Android 15+ can tell a work profile from others, such as cloned apps.
        if (Build.VERSION.SDK_INT >= 35) {
            launcherApps.getLauncherUserInfo(user)?.let {
                return it.userType == UserManager.USER_TYPE_PROFILE_MANAGED
            }
        }
        return true
    }
}

/** Apps started from this launcher, newest first. */
class RecentApps(context: Context) {
    private val prefs = context.getSharedPreferences("recent", Context.MODE_PRIVATE)

    fun keys(): List<String> = prefs.getString("keys", "")!!.split('\n').filter { it.isNotEmpty() }

    fun add(key: String) =
        prefs.edit().putString("keys", (listOf(key) + (keys() - key)).take(LIMIT).joinToString("\n")).apply()

    private companion object { const val LIMIT = 40 }
}
