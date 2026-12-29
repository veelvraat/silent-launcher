package io.github.veelvraat.silentlauncher

import android.app.Activity
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/** Short notes of what changed since the last named version. Empty [R.array.whats_new] after an official release. */
class WhatsNewActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_whats_new)
        findViewById<View>(R.id.root).padForSystemBars()
        val notes = findViewById<LinearLayout>(R.id.whats_new_notes)
        for (note in resources.getStringArray(R.array.whats_new)) {
            notes.addView((layoutInflater.inflate(R.layout.item_whats_new, notes, false) as TextView).apply { text = note })
        }
    }
}
