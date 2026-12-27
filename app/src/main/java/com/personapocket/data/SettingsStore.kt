package com.personapocket.data

import android.content.Context

enum class ThemeMode { SYSTEM, LIGHT, DARK }

data class AppSettings(
    val threads: Int = 4,
    val ctx: Int = 1536,
    val ultraLowKv: Boolean = false,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val lastPersonaId: String = "amina_mentor",
    val lastModelId: String? = null
)

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("personapocket_prefs", Context.MODE_PRIVATE)

    fun load(defaultCtx: Int): AppSettings {
        val themeStr = prefs.getString("theme_mode", ThemeMode.SYSTEM.name) ?: ThemeMode.SYSTEM.name
        val theme = runCatching { ThemeMode.valueOf(themeStr) }.getOrDefault(ThemeMode.SYSTEM)
        return AppSettings(
            threads = prefs.getInt("threads", 4).coerceIn(2, 4),
            ctx = prefs.getInt("ctx", defaultCtx).coerceIn(1024, 3072),
            ultraLowKv = prefs.getBoolean("ultra_low_kv", false),
            themeMode = theme,
            lastPersonaId = prefs.getString("last_persona_id", "amina_mentor") ?: "amina_mentor",
            lastModelId = prefs.getString("last_model_id", null)
        )
    }

    fun save(s: AppSettings) {
        prefs.edit()
            .putInt("threads", s.threads)
            .putInt("ctx", s.ctx)
            .putBoolean("ultra_low_kv", s.ultraLowKv)
            .putString("theme_mode", s.themeMode.name)
            .putString("last_persona_id", s.lastPersonaId)
            .putString("last_model_id", s.lastModelId)
            .apply()
    }
}
