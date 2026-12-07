package com.anigui.app.data

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.annotation.DrawableRes
import androidx.compose.ui.graphics.Color
import com.anigui.app.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class AppTheme(
    val id: String,
    val englishName: String,
    val primaryAccent: Color,
    val softTint: Color,
    val accentHover: Color,
    val accentSubtle: Color,
    val onAccent: Color,
    @DrawableRes val logoDrawableRes: Int,
    val aliasClassName: String
) {
    Crimson(
        id = "crimson",
        englishName = "Crimson",
        primaryAccent = Color(0xFFE50914),
        softTint = Color(0x2AE50914),
        accentHover = Color(0xFFFF3B45),
        accentSubtle = Color(0xFF331115),
        onAccent = Color.White,
        logoDrawableRes = R.drawable.ema_logo_crimson,
        aliasClassName = "com.anigui.app.LauncherCrimson"
    ),
    Cyan(
        id = "cyan",
        englishName = "Cyan",
        primaryAccent = Color(0xFF00E5FF),
        softTint = Color(0x2A00E5FF),
        accentHover = Color(0xFF5CF2FF),
        accentSubtle = Color(0xFF0D2B33),
        onAccent = Color(0xFF061318),
        logoDrawableRes = R.drawable.ema_logo_cyan,
        aliasClassName = "com.anigui.app.LauncherCyan"
    ),
    Purple(
        id = "purple",
        englishName = "Phantom Purple",
        primaryAccent = Color(0xFFA855F7),
        softTint = Color(0x2AA855F7),
        accentHover = Color(0xFFC084FC),
        accentSubtle = Color(0xFF28163A),
        onAccent = Color.White,
        logoDrawableRes = R.drawable.ema_logo_purple,
        aliasClassName = "com.anigui.app.LauncherPurple"
    ),
    Gold(
        id = "gold",
        englishName = "Cinema Gold",
        primaryAccent = Color(0xFFF59E0B),
        softTint = Color(0x2AF59E0B),
        accentHover = Color(0xFFFBBF24),
        accentSubtle = Color(0xFF33230A),
        onAccent = Color(0xFF140D02),
        logoDrawableRes = R.drawable.ema_logo_gold,
        aliasClassName = "com.anigui.app.LauncherGold"
    ),
    Emerald(
        id = "emerald",
        englishName = "Emerald",
        primaryAccent = Color(0xFF10B981),
        softTint = Color(0x2A10B981),
        accentHover = Color(0xFF34D399),
        accentSubtle = Color(0xFF0C2E24),
        onAccent = Color(0xFF041A12),
        logoDrawableRes = R.drawable.ema_logo_emerald,
        aliasClassName = "com.anigui.app.LauncherEmerald"
    );

    companion object {
        fun fromId(id: String?): AppTheme =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: Crimson
    }
}

class ThemeManager(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _activeTheme = MutableStateFlow(
        AppTheme.fromId(prefs.getString(KEY_THEME_ID, AppTheme.Crimson.id))
    )
    val activeTheme: StateFlow<AppTheme> = _activeTheme.asStateFlow()

    private val _syncAppIcon = MutableStateFlow(prefs.getBoolean(KEY_SYNC_APP_ICON, true))
    val syncAppIcon: StateFlow<Boolean> = _syncAppIcon.asStateFlow()

    private val _liquidGlassEnabled = MutableStateFlow(prefs.getBoolean(KEY_LIQUID_GLASS, true))
    val liquidGlassEnabled: StateFlow<Boolean> = _liquidGlassEnabled.asStateFlow()

    @Volatile
    private var pendingLauncherIconTheme: AppTheme? = null

    fun selectTheme(theme: AppTheme) {
        prefs.edit().putString(KEY_THEME_ID, theme.id).apply()
        _activeTheme.value = theme
        if (_syncAppIcon.value) {
            queueLauncherIconUpdate(theme)
        }
    }

    fun setSyncAppIcon(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SYNC_APP_ICON, enabled).apply()
        _syncAppIcon.value = enabled
        queueLauncherIconUpdate(if (enabled) _activeTheme.value else AppTheme.Crimson)
    }

    fun setLiquidGlassEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_LIQUID_GLASS, enabled).apply()
        _liquidGlassEnabled.value = enabled
    }

    /**
     * Defers launcher `<activity-alias>` mutations until the app moves cleanly to the background,
     * preventing MIUI/HyperOS and other OEM launchers from killing/minimizing the foreground Activity.
     */
    fun applyLauncherIcon(targetTheme: AppTheme) {
        queueLauncherIconUpdate(targetTheme)
    }

    fun applyPendingLauncherIconIfNeeded() {
        val target = pendingLauncherIconTheme ?: return
        pendingLauncherIconTheme = null
        applyLauncherIconNow(target)
    }

    private fun queueLauncherIconUpdate(targetTheme: AppTheme) {
        if (!isLauncherIconMatched(targetTheme)) {
            pendingLauncherIconTheme = targetTheme
        } else if (pendingLauncherIconTheme != null) {
            pendingLauncherIconTheme = null
        }
    }

    private fun isEnabledInLauncher(pm: PackageManager, pkg: String, entry: AppTheme): Boolean {
        val state = pm.getComponentEnabledSetting(ComponentName(pkg, entry.aliasClassName))
        return state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED ||
            (state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && entry == AppTheme.Crimson)
    }

    private fun isDisabledInLauncher(pm: PackageManager, pkg: String, entry: AppTheme): Boolean {
        val state = pm.getComponentEnabledSetting(ComponentName(pkg, entry.aliasClassName))
        return state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED ||
            (state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && entry != AppTheme.Crimson)
    }

    private fun isLauncherIconMatched(targetTheme: AppTheme): Boolean =
        runCatching {
            val pm = appContext.packageManager
            val pkg = appContext.packageName
            isEnabledInLauncher(pm, pkg, targetTheme) &&
                AppTheme.entries.filter { it != targetTheme }.all { isDisabledInLauncher(pm, pkg, it) }
        }.getOrDefault(true)

    fun applyLauncherIconNow(targetTheme: AppTheme) {
        runCatching {
            if (isLauncherIconMatched(targetTheme)) return@runCatching
            val pm = appContext.packageManager
            val pkg = appContext.packageName

            // Enable chosen alias FIRST so the launcher never sees zero active MAIN/LAUNCHER aliases.
            if (!isEnabledInLauncher(pm, pkg, targetTheme)) {
                pm.setComponentEnabledSetting(
                    ComponentName(pkg, targetTheme.aliasClassName),
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    PackageManager.DONT_KILL_APP
                )
            }
            for (entry in AppTheme.entries) {
                if (entry == targetTheme) continue
                if (!isDisabledInLauncher(pm, pkg, entry)) {
                    pm.setComponentEnabledSetting(
                        ComponentName(pkg, entry.aliasClassName),
                        PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        PackageManager.DONT_KILL_APP
                    )
                }
            }
        }
    }

    companion object {
        private const val PREFS_NAME = "anigui_theme_prefs"
        private const val KEY_THEME_ID = "theme_id"
        private const val KEY_SYNC_APP_ICON = "sync_app_icon"
        private const val KEY_LIQUID_GLASS = "liquid_glass_enabled"
    }
}
