package io.github.veelvraat.silentlauncher

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.FrameLayout
import android.widget.FrameLayout.LayoutParams
import android.window.OnBackInvokedDispatcher

/** Pusty ekran główny: tapeta i przycisk, którym można wrócić do innego launchera. */
class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val button = Button(this).apply {
            setText(R.string.change_launcher)
            setOnClickListener { startActivity(Intent(Settings.ACTION_HOME_SETTINGS)) }
        }
        setContentView(FrameLayout(this).apply {
            addView(button, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        })
        // Ekran główny nie ma dokąd wracać, więc gest i przycisk wstecz nic nie robią.
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) {}
        }
    }

    @SuppressLint("GestureBackNavigation") // Nowsze wersje obsługuje callback w onCreate.
    @Deprecated("Potrzebne na Androidzie 12 i starszych")
    override fun onBackPressed() = Unit
}
