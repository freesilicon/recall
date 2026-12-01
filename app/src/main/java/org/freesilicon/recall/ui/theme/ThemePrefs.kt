package org.freesilicon.recall.ui.theme

import android.app.UiModeManager
import android.content.Context
import android.os.Build

enum class ThemeChoice(val label: String, val prefValue: String) {
    LIGHT("Light", "light"),
    DARK("Dark", "dark"),
    SYSTEM("System default", "system"),
    ;

    fun apply(context: Context) {
        val uiModeManager = context.getSystemService(UiModeManager::class.java) ?: return
        val mode = when (this) {
            LIGHT -> UiModeManager.MODE_NIGHT_NO
            DARK -> UiModeManager.MODE_NIGHT_YES
            SYSTEM -> UiModeManager.MODE_NIGHT_AUTO
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            uiModeManager.setApplicationNightMode(mode)
        }
    }

    companion object {
        fun fromPref(value: String?): ThemeChoice =
            entries.firstOrNull { it.prefValue == value } ?: SYSTEM
    }
}

object ThemePrefs {
    private const val PREFS_NAME = "recall_theme"
    private const val KEY_CHOICE = "theme_choice"

    fun read(context: Context): ThemeChoice {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return ThemeChoice.fromPref(prefs.getString(KEY_CHOICE, null))
    }

    fun choose(context: Context, choice: ThemeChoice) {
        val app = context.applicationContext
        app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CHOICE, choice.prefValue)
            .apply()
        choice.apply(app)
    }
}
