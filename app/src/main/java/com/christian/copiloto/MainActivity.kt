package com.christian.copiloto

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/**
 * One huge button, made to be used at a glance (or not at all):
 * opening the app ("Hey Google, open Copiloto") starts reading right away.
 */
class MainActivity : Activity() {

    private lateinit var status: TextView
    private lateinit var logView: TextView
    private lateinit var button: Button
    private lateinit var updateButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        status = TextView(this).apply {
            textSize = 22f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(48, 48, 48, 48)
        }
        button = Button(this).apply {
            textSize = 34f
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener { onButton() }
        }
        // Running log of what the app heard and did, so problems are easy to report.
        logView = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.LTGRAY)
            setPadding(48, 0, 48, 0)
            maxLines = 12
        }
        updateButton = Button(this).apply {
            textSize = 18f
            visibility = View.GONE
            setOnClickListener { Updater.install(this@MainActivity) }
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            gravity = Gravity.CENTER
            addView(status)
            addView(logView)
            addView(updateButton)
            addView(button, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply { setMargins(48, 48, 48, 96) })
        })

        // Quiet check for a newer version. Never interrupts reading; you tap to install.
        Updater.checkInBackground(this) { name ->
            runOnUiThread {
                updateButton.text = "Install update: $name"
                updateButton.visibility = View.VISIBLE
            }
        }
    }

    override fun onResume() {
        super.onResume()
        when {
            !hasNotificationAccess() -> {
                status.text = "Step 1: let Copiloto see your message notifications."
                button.text = "Allow access"
            }
            !hasMic() -> {
                status.text = "Step 2: let Copiloto hear your replies."
                button.text = "Allow microphone"
            }
            else -> {
                askForNotificationPermissionOnce()
                AssistantService.start(this) // opening the app = "read my messages"
            }
        }
        // Live log while the screen is open. Reading itself keeps going in the
        // background (AssistantService) when you leave, until it's done or you say stop.
        AssistantService.listener = { text -> runOnUiThread { addLog(text) } }
        showHistory()
        refreshButton()
    }

    override fun onPause() {
        super.onPause()
        AssistantService.listener = null
    }

    /** Android 13+: lets the "Copiloto is reading" notification with its Stop button show. */
    private fun askForNotificationPermissionOnce() {
        if (android.os.Build.VERSION.SDK_INT < 33) return
        val perm = "android.permission.POST_NOTIFICATIONS"
        if (checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED) return
        val prefs = getSharedPreferences("copiloto", MODE_PRIVATE)
        if (prefs.getBoolean("askedNotif", false)) return
        prefs.edit().putBoolean("askedNotif", true).apply()
        requestPermissions(arrayOf(perm), 2)
    }

    private fun onButton() {
        when {
            !hasNotificationAccess() ->
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            !hasMic() ->
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
            AssistantService.running -> AssistantService.stop(this)
            else -> AssistantService.start(this)
        }
        refreshButton()
    }

    private fun addLog(text: String) {
        if (text.isNotEmpty()) status.text = text
        showHistory()
        refreshButton()
    }

    private fun showHistory() {
        logView.text = synchronized(AssistantService.history) { AssistantService.history.joinToString("\n") }
    }

    private fun refreshButton() {
        if (hasNotificationAccess() && hasMic()) {
            button.text = if (AssistantService.running) "Stop" else "Read my messages"
        }
    }

    private fun hasMic() =
        checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun hasNotificationAccess(): Boolean {
        val enabled = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: return false
        val me = ComponentName(this, MessageListenerService::class.java).flattenToString()
        return enabled.split(":").any { it == me }
    }
}
