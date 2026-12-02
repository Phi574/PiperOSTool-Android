package com.piperostool

import android.content.Context

data class PiperFontChoice(
    val key: String,
    val name: String
)

/** Allows the device default font or the bundled Inter family. */
object PiperFontPreferences {
    const val SYSTEM = "system"
    const val INTER = "inter"

    private const val PREFS = "PiperPrefs"
    private const val KEY_SELECTED = "app_font"
    private val builtInKeys = setOf(SYSTEM, INTER)

    fun initialize(context: Context) {
        // Removed or unrecognized font selections fall back to System.
        val saved = prefs(context).getString(KEY_SELECTED, null)
        if (saved !in builtInKeys) {
            prefs(context).edit().putString(KEY_SELECTED, SYSTEM).apply()
        }
    }

    fun selectedKey(context: Context): String =
        prefs(context).getString(KEY_SELECTED, SYSTEM)?.takeIf { it in builtInKeys } ?: SYSTEM

    fun select(context: Context, key: String): Boolean {
        if (key !in builtInKeys) return false
        prefs(context).edit().putString(KEY_SELECTED, key).apply()
        return true
    }

    fun choices(context: Context): List<PiperFontChoice> = listOf(
        PiperFontChoice(SYSTEM, context.getString(R.string.settings_font_system)),
        PiperFontChoice(INTER, context.getString(R.string.settings_font_inter))
    )

    fun selectedName(context: Context): String =
        choices(context).firstOrNull { it.key == selectedKey(context) }?.name
            ?: context.getString(R.string.settings_font_system)

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
