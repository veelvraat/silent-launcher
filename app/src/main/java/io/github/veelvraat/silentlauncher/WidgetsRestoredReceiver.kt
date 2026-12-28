package io.github.veelvraat.silentlauncher

import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Connects the widgets again after Android has restored a backup, such as on a new phone. */
class WidgetsRestoredReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != AppWidgetManager.ACTION_APPWIDGET_HOST_RESTORED) return
        if (intent.getIntExtra(AppWidgetManager.EXTRA_HOST_ID, 0) != Widgets.HOST_ID) return
        val old = intent.getIntArrayExtra(AppWidgetManager.EXTRA_APPWIDGET_OLD_IDS) ?: return
        val new = intent.getIntArrayExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS) ?: return
        ConfigStore(context).update { it.withRestoredWidgets(old.zip(new).toMap()) }
        ConfigStore.onChangedElsewhere?.invoke()
    }
}
