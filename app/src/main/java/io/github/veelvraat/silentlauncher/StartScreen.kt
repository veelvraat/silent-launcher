package io.github.veelvraat.silentlauncher

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.MediaStore
import android.view.View

/** The apps this phone uses for calls, messages, the web and photos, for the first home screen. Some can be missing. */
fun startApps(context: Context, apps: AppList): List<AppEntry> = listOf(
    Intent(Intent.ACTION_DIAL),
    Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", "", null)),
    Intent(Intent.ACTION_VIEW, Uri.fromParts("http", "", null)).addCategory(Intent.CATEGORY_BROWSABLE),
    Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA),
).mapNotNull { intent ->
    val packages = context.packageManager
    // Without a default, the first is the system's own list to choose from, which is not in the app list.
    val found = listOfNotNull(packages.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)) +
        packages.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
    found.map { ComponentName(it.activityInfo.packageName, it.activityInfo.name) }.firstNotNullOfOrNull {
        apps.byId[AppId(it.flattenToShortString(), PERSONAL)] ?: apps.byPackage[PackageId(it.packageName, PERSONAL)]
    }
}.distinct()

/** A card with the gestures on the first page. Shown from the first start until it is closed. */
class WelcomeCard(activity: Activity, workspace: Workspace, isFirstStart: Boolean) {
    private val prefs = activity.getSharedPreferences("welcome", Context.MODE_PRIVATE)
    private val card: View = activity.findViewById(R.id.welcome)

    /** The page editor covers the pages. */
    var isCovered = false
        set(value) {
            field = value
            show()
        }

    init {
        if (!prefs.contains(OPEN)) prefs.edit().putBoolean(OPEN, isFirstStart).apply()
        val density = activity.resources.displayMetrics.density
        val screen = activity.resources.configuration
        card.layoutParams.width = minOf(screen.screenWidthDp - 2 * MARGIN_DP, MAX_WIDTH_DP).times(density).toInt()
        // On a phone held sideways, the card would reach the icons.
        if (screen.screenHeightDp < LOW_SCREEN_DP) card.findViewById<View>(R.id.welcome_title).visibility = View.GONE
        // It is not a child of the page, whose places are all for the user's items, but moves together with it.
        workspace.setOnScrollChangeListener { _, x, _, _, _ -> card.translationX = -x.toFloat() }
        card.findViewById<View>(R.id.welcome_guide).setOnClickListener { activity.openGuide() }
        card.findViewById<View>(R.id.welcome_close).setOnClickListener {
            prefs.edit().putBoolean(OPEN, false).apply()
            show()
        }
        show()
    }

    private fun show() {
        card.visibility = when {
            !prefs.getBoolean(OPEN, false) -> View.GONE
            isCovered -> View.INVISIBLE
            else -> View.VISIBLE
        }
    }

    private companion object {
        const val OPEN = "open"
        const val MARGIN_DP = 16
        const val MAX_WIDTH_DP = 480
        const val LOW_SCREEN_DP = 480
    }
}

/** The website, in the browser: the launcher itself has no network access. */
fun Activity.openGuide() = try {
    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(getString(R.string.guide_url))))
} catch (_: ActivityNotFoundException) {
    toast(R.string.launch_failed)
}
