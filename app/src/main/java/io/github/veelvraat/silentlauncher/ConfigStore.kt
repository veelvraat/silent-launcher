package io.github.veelvraat.silentlauncher

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import org.json.JSONException
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

/**
 * Settings and home screens, in one small JSON file with the same format as an export.
 * [load] and [save] are about the screen on which the store was created.
 */
class ConfigStore(context: Context) {
    val screen = context.currentScreen()
    private val file = AtomicFile(File(context.filesDir, "launcher.json"))

    /** Nothing has been saved yet. */
    val isNew get() = !file.baseFile.exists()

    fun load() = layouts().forScreen(screen)
    fun save(config: LauncherConfig) = update { it.with(screen, config) }

    fun layouts(): Layouts {
        val stored = read()
        val claimed = stored.claimed(screen)
        // At once, or the next screen would get the layout too.
        if (claimed != stored) write(claimed)
        return claimed
    }

    fun update(change: (Layouts) -> Layouts) {
        val stored = layouts()
        val changed = change(stored)
        if (changed != stored) write(changed)
    }

    private fun read(): Layouts = try {
        Layouts.fromJson(file.readFully().decodeToString())
    } catch (_: FileNotFoundException) {
        Layouts()
    } catch (e: JSONException) {
        Log.e("SilentLauncher", "Unreadable settings, starting over", e)
        Layouts()
    }

    private fun write(layouts: Layouts) {
        val out = file.startWrite()
        try {
            out.write(layouts.toJson(withWidgetIds = true).toByteArray())
            file.finishWrite(out)
        } catch (e: IOException) {
            file.failWrite(out)
            throw e
        }
    }

    companion object {
        /** Set while the home screen is visible, which it can be next to the window that changes the file. */
        var onChangedElsewhere: (() -> Unit)? = null
    }
}
