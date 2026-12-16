package com.christian.copiloto

import android.content.Context

/** Saved choices from the settings panel. */
object Prefs {
    private fun prefs(c: Context) = c.getSharedPreferences("copiloto", Context.MODE_PRIVATE)

    /** Read new messages out loud the moment they arrive (instead of only when asked). */
    fun autoRead(c: Context) = prefs(c).getBoolean("autoRead", false)
    fun setAutoRead(c: Context, on: Boolean) = prefs(c).edit().putBoolean("autoRead", on).apply()

    /** Language to translate incoming messages into before reading them, or null for off. */
    fun hearIn(c: Context): Lang? = langOf(prefs(c).getString("hearIn", "off"))
    fun setHearIn(c: Context, l: Lang?) = prefs(c).edit().putString("hearIn", l?.name ?: "off").apply()

    /** Language to translate your spoken replies into before sending, or null for off. */
    fun replyIn(c: Context): Lang? = langOf(prefs(c).getString("replyIn", "off"))
    fun setReplyIn(c: Context, l: Lang?) = prefs(c).edit().putString("replyIn", l?.name ?: "off").apply()

    private fun langOf(s: String?) = Lang.entries.firstOrNull { it.name == s }
}
