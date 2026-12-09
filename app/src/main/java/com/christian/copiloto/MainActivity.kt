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
    private lateinit var button: Button
    private lateinit var updateButton: Button
    private lateinit var assistant: VoiceAssistant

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
            addView(updateButton)
            addView(button, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply { setMargins(48, 48, 48, 96) })
        })

        assistant = VoiceAssistant(this) { text -> runOnUiThread { status.text = text } }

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
                button.text = "Read my messages"
                assistant.start() // opening the app = "read my messages"
            }
        }
    }

    override fun onPause() {
        super.onPause()
        assistant.shutdown()
    }

    private fun onButton() {
        when {
            !hasNotificationAccess() ->
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            !hasMic() ->
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
            else -> assistant.start()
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
