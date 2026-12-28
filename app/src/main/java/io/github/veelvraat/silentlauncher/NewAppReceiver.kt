package io.github.veelvraat.silentlauncher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.UserHandle

/** Puts new apps on the home screen, when the user wants that. The system tells only the default launcher, even when it is not running. */
class NewAppReceiver : BroadcastReceiver() {
    @Suppress("DEPRECATION")
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != PackageInstaller.ACTION_SESSION_COMMITTED) return
        val session = intent.getParcelableExtra<PackageInstaller.SessionInfo>(PackageInstaller.EXTRA_SESSION)
        val user = intent.getParcelableExtra<UserHandle>(Intent.EXTRA_USER) ?: return
        val name = session?.appPackageName ?: return
        // Not the many apps that come from the administrator or with a restored backup.
        if (session.installReason != PackageManager.INSTALL_REASON_USER) return
        val store = ConfigStore(context)
        val layouts = store.layouts()
        if (!layouts.newApps || layouts.locked) return
        val profile = AppRepository(context).profileOf(user)
        // Other profiles, such as a private space, may be meant to stay out of sight.
        if (profile != PERSONAL && profile != WORK) return
        val icon = try {
            context.getSystemService(LauncherApps::class.java).getActivityList(name, user).firstOrNull()
        } catch (_: SecurityException) {
            null
        } ?: return
        val item = AppItem(AppId(icon.componentName.flattenToShortString(), profile), icon.label.toString())
        store.update { it.withNewApp(store.screen, item) }
        ConfigStore.onChangedElsewhere?.invoke()
    }
}
