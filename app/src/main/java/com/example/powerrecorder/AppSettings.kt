package com.example.powerrecorder

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class ThemeMode(val label: String) { SYSTEM("System"), LIGHT("Light"), DARK("Dark") }

enum class SortOrder(val label: String) {
    NEWEST("Newest first"),
    OLDEST("Oldest first"),
    LONGEST("Longest first"),
    LARGEST("Largest first"),
    NAME("Name (A–Z)"),
}

/**
 * User preferences, persisted in SharedPreferences and exposed as StateFlows so the UI and
 * services react to changes. Call [init] from any entry point before use; it is idempotent.
 */
object AppSettings {
    private const val FILE = "settings"
    private lateinit var prefs: SharedPreferences

    private val _theme = MutableStateFlow(ThemeMode.SYSTEM)
    private val _shakeEnabled = MutableStateFlow(false)
    private val _appLock = MutableStateFlow(false)
    private val _onboarded = MutableStateFlow(false)
    private val _sort = MutableStateFlow(SortOrder.NEWEST)
    private val _playbackSpeed = MutableStateFlow(1f)

    val theme: StateFlow<ThemeMode> = _theme
    val shakeEnabled: StateFlow<Boolean> = _shakeEnabled
    val appLock: StateFlow<Boolean> = _appLock
    val onboarded: StateFlow<Boolean> = _onboarded
    val sort: StateFlow<SortOrder> = _sort
    val playbackSpeed: StateFlow<Float> = _playbackSpeed

    @Synchronized
    fun init(context: Context) {
        if (::prefs.isInitialized) return
        prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        _theme.value = enumOr(prefs.getString("theme", null), ThemeMode.SYSTEM)
        _shakeEnabled.value = prefs.getBoolean("shake", false)
        _appLock.value = prefs.getBoolean("app_lock", false)
        _onboarded.value = prefs.getBoolean("onboarded", false)
        _sort.value = enumOr(prefs.getString("sort", null), SortOrder.NEWEST)
        _playbackSpeed.value = prefs.getFloat("speed", 1f)
    }

    fun setTheme(v: ThemeMode) { _theme.value = v; prefs.edit().putString("theme", v.name).apply() }
    fun setShakeEnabled(v: Boolean) { _shakeEnabled.value = v; prefs.edit().putBoolean("shake", v).apply() }
    fun setAppLock(v: Boolean) { _appLock.value = v; prefs.edit().putBoolean("app_lock", v).apply() }
    fun setOnboarded(v: Boolean) { _onboarded.value = v; prefs.edit().putBoolean("onboarded", v).apply() }
    fun setSort(v: SortOrder) { _sort.value = v; prefs.edit().putString("sort", v.name).apply() }
    fun setPlaybackSpeed(v: Float) { _playbackSpeed.value = v; prefs.edit().putFloat("speed", v).apply() }

    private inline fun <reified T : Enum<T>> enumOr(name: String?, default: T): T =
        name?.let { runCatching { enumValueOf<T>(it) }.getOrNull() } ?: default
}
