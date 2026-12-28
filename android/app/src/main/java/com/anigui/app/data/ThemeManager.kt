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
    val epWatchedBorder: Color,
    val epWatchedBg: Color,
    val epWatchedAccent: Color,
    val epProgressBar: Color,
    val epNextBorder: Color,
    @DrawableRes val logoDrawableRes: Int,
    val aliasClassName: String,
    val isOledBlack: Boolean = false
) {
    Obsidian(
        id = "obsidian",
        englishName = "Obsidian Black",
        primaryAccent = Color(0xFFFFFFFF),
        softTint = Color(0x1EFFFFFF),
        accentHover = Color(0xFFE4E4E7),
        accentSubtle = Color(0xFF18181D),
        onAccent = Color(0xFF09090B),
        epWatchedBorder = Color(0x6110B981),
        epWatchedBg = Color(0x1410B981),
        epWatchedAccent = Color(0xFF10B981),
        epProgressBar = Color(0xFFE4E4E7),
        epNextBorder = Color(0xB8FFFFFF),
        logoDrawableRes = R.drawable.ema_logo_obsidian,
        aliasClassName = "com.anigui.app.LauncherObsidian",
        isOledBlack = true
    ),
    Crimson(
        id = "crimson",
        englishName = "Crimson",
        primaryAccent = Color(0xFFE50914),
        softTint = Color(0x2AE50914),
        accentHover = Color(0xFFFF3B45),
        accentSubtle = Color(0xFF331115),
        onAccent = Color.White,
        epWatchedBorder = Color(0x66F43F5E),
        epWatchedBg = Color(0x17E50914),
        epWatchedAccent = Color(0xFFFB7185),
        epProgressBar = Color(0xFFFF3B45),
        epNextBorder = Color(0xC7FF6B72),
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
        epWatchedBorder = Color(0x6100E5FF),
        epWatchedBg = Color(0x1700E5FF),
        epWatchedAccent = Color(0xFF22D3EE),
        epProgressBar = Color(0xFF5CF2FF),
        epNextBorder = Color(0xC75CF2FF),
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
        epWatchedBorder = Color(0x6BA855F7),
        epWatchedBg = Color(0x1AA855F7),
        epWatchedAccent = Color(0xFFC084FC),
        epProgressBar = Color(0xFFD8B4FE),
        epNextBorder = Color(0xCCC084FC),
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
        epWatchedBorder = Color(0x66F59E0B),
        epWatchedBg = Color(0x17F59E0B),
        epWatchedAccent = Color(0xFFFBBF24),
        epProgressBar = Color(0xFFFCD34D),
        epNextBorder = Color(0xC7FBBF24),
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
        epWatchedBorder = Color(0x6B34D399),
        epWatchedBg = Color(0x1A10B981),
        epWatchedAccent = Color(0xFF34D399),
        epProgressBar = Color(0xFF6EE7B7),
        epNextBorder = Color(0xCC6EE7B7),
        logoDrawableRes = R.drawable.ema_logo_emerald,
        aliasClassName = "com.anigui.app.LauncherEmerald"
    );

    companion object {
        fun fromId(id: String?): AppTheme {
            if (id.equals("black", ignoreCase = true)) return Obsidian
            return entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: Obsidian
        }
    }
}

class ThemeManager(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun resolveInitialTheme(): AppTheme {
        val migrated = prefs.getBoolean(KEY_DEFAULT_THEME_MIGRATED_OBSIDIAN, false)
        val savedId = prefs.getString(KEY_THEME_ID, null)
        if (!migrated) {
            // One-time default migration: fresh installs and legacy default (Crimson) boot cleanly into Obsidian Black,
            // while preserving any explicitly customized non-default theme (Cyan, Purple, Gold, Emerald).
            val target = if (savedId.isNullOrBlank() || savedId.equals(AppTheme.Crimson.id, ignoreCase = true)) {
                AppTheme.Obsidian
            } else {
                AppTheme.fromId(savedId)
            }
            prefs.edit()
                .putString(KEY_THEME_ID, target.id)
                .putBoolean(KEY_DEFAULT_THEME_MIGRATED_OBSIDIAN, true)
                .apply()
            return target
        }
        return AppTheme.fromId(savedId ?: AppTheme.Obsidian.id)
    }

    private val _activeTheme = MutableStateFlow(resolveInitialTheme())
    val activeTheme: StateFlow<AppTheme> = _activeTheme.asStateFlow()

    private val _liquidGlassEnabled = MutableStateFlow(prefs.getBoolean(KEY_LIQUID_GLASS, true))
    val liquidGlassEnabled: StateFlow<Boolean> = _liquidGlassEnabled.asStateFlow()

    private val _launcherIconFollowsTheme = MutableStateFlow(prefs.getBoolean(KEY_ICON_FOLLOWS, true))
    val launcherIconFollowsTheme: StateFlow<Boolean> = _launcherIconFollowsTheme.asStateFlow()

    init {
        // Self-heal: make sure the launcher alias matches the persisted theme (applied on next background).
        if (_launcherIconFollowsTheme.value && prefs.getString(KEY_PENDING_ALIAS, null) == null) {
            scheduleLauncherAlias(_activeTheme.value)
        }
    }

    /** In-app colors change immediately; the launcher icon swap is only scheduled. */
    fun selectTheme(theme: AppTheme) {
        prefs.edit()
            .putString(KEY_THEME_ID, theme.id)
            .putBoolean(KEY_DEFAULT_THEME_MIGRATED_OBSIDIAN, true)
            .apply()
        _activeTheme.value = theme
        if (_launcherIconFollowsTheme.value) scheduleLauncherAlias(theme)
    }

    fun setLauncherIconFollowsTheme(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ICON_FOLLOWS, enabled).apply()
        _launcherIconFollowsTheme.value = enabled
        // ON -> follow current theme; OFF -> clean revert to default icon.
        scheduleLauncherAlias(if (enabled) _activeTheme.value else AppTheme.Obsidian)
    }

    private fun scheduleLauncherAlias(theme: AppTheme) {
        prefs.edit().putString(KEY_PENDING_ALIAS, theme.id).apply()
    }

    /**
     * Applies a pending launcher alias swap. Call ONLY when the app is in the background
     * (Activity.onStop) so DONT_KILL_APP swaps never disturb the user mid-session.
     */
    fun applyPendingLauncherIcon() {
        val pendingId = prefs.getString(KEY_PENDING_ALIAS, null) ?: return
        applyLauncherIconNow(AppTheme.fromId(pendingId))
        prefs.edit().remove(KEY_PENDING_ALIAS).apply()
    }

    private fun isEnabledInLauncher(pm: PackageManager, pkg: String, entry: AppTheme): Boolean {
        val state = pm.getComponentEnabledSetting(ComponentName(pkg, entry.aliasClassName))
        return state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED ||
            (state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && entry == AppTheme.Obsidian)
    }

    private fun isDisabledInLauncher(pm: PackageManager, pkg: String, entry: AppTheme): Boolean {
        val state = pm.getComponentEnabledSetting(ComponentName(pkg, entry.aliasClassName))
        return state == PackageManager.COMPONENT_ENABLED_STATE_DISABLED ||
            (state == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && entry != AppTheme.Obsidian)
    }

    fun applyLauncherIconNow(targetTheme: AppTheme) {
        runCatching {
            val pm = appContext.packageManager
            val pkg = appContext.packageName
            // Enable the target alias FIRST so there is never zero launcher entries.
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

    fun setLiquidGlassEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_LIQUID_GLASS, enabled).apply()
        _liquidGlassEnabled.value = enabled
    }

    companion object {
        private const val PREFS_NAME = "anigui_theme_prefs"
        private const val KEY_THEME_ID = "theme_id"
        private const val KEY_DEFAULT_THEME_MIGRATED_OBSIDIAN = "default_theme_migrated_obsidian_v1"
        private const val KEY_LIQUID_GLASS = "liquid_glass_enabled"
        private const val KEY_ICON_FOLLOWS = "launcher_icon_follows_theme"
        private const val KEY_PENDING_ALIAS = "pending_launcher_alias"
    }
}
