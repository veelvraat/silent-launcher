package io.github.veelvraat.silentlauncher

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import org.json.JSONException
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

/** Settings and home screens, in one small JSON file with the same format as an export. */
class ConfigStore(context: Context) {
    private val file = AtomicFile(File(context.filesDir, "launcher.json"))

    fun load(): LauncherConfig = try {
        LauncherConfig.fromJson(file.readFully().decodeToString())
    } catch (_: FileNotFoundException) {
        LauncherConfig()
    } catch (e: JSONException) {
        Log.e("SilentLauncher", "Unreadable settings, starting over", e)
        LauncherConfig()
    }

    fun save(config: LauncherConfig) {
        val out = file.startWrite()
        try {
            out.write(config.toJson(withWidgetIds = true).toByteArray())
            file.finishWrite(out)
        } catch (e: IOException) {
            file.failWrite(out)
            throw e
        }
    }
}
