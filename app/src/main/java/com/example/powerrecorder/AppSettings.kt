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

/** What the user presses (or does) to start or stop recording. */
enum class TriggerSource(val label: String, val noun: String, val minPresses: Int, val defaultPresses: Int) {
    VOLUME_ALTERNATE("Volume up and down, alternating", "presses", 3, 4),
    VOLUME_BOTH("Both volume buttons together", "times", 1, 2),
    ANY_BUTTON("Volume or power button", "presses", 2, 3),
    VOLUME_ANY("Volume button (up or down)", "presses", 2, 3),
    VOLUME_UP("Volume up only", "presses", 2, 3),
    VOLUME_DOWN("Volume down only", "presses", 2, 3),
    POWER("Power button", "presses", 2, 4),
    SHAKE("Shake the phone", "shakes", 2, 2),
    BACK_TAP("Tap the back of the phone", "taps", 2, 3),
    TWIST("Twist the wrist (quick flick)", "twists", 1, 2),
    FLIP_DOWN("Place the phone face down", "times", 1, 1),
    FLIP_UP("Turn the phone face up", "times", 1, 1),
    WAVE("Wave a hand over the screen", "waves", 1, 2),
    OFF("Off (app, notification or tile only)", "", 1, 1);

    val usesVolume get() = this == ANY_BUTTON || this == VOLUME_ANY || this == VOLUME_UP || this == VOLUME_DOWN ||
        this == VOLUME_ALTERNATE || this == VOLUME_BOTH
    /** Only works with the accessibility service (real key presses). */
    val needsKeyDetection get() = this == VOLUME_BOTH
    val usesPower get() = this == ANY_BUTTON || this == POWER
    val usesAccelerometer get() = this == SHAKE || this == BACK_TAP || this == FLIP_DOWN || this == FLIP_UP
    val usesGyroscope get() = this == TWIST
    val usesProximity get() = this == WAVE
    val isMotion get() = usesAccelerometer || usesGyroscope || usesProximity
}

/** Something the trigger service detected. */
enum class TriggerEvent { VOLUME_UP, VOLUME_DOWN, VOLUME_BOTH, POWER, SHAKE, BACK_TAP, TWIST, FLIP_DOWN, FLIP_UP, WAVE }

fun TriggerSource.matches(e: TriggerEvent): Boolean = when (this) {
    TriggerSource.ANY_BUTTON -> e == TriggerEvent.VOLUME_UP || e == TriggerEvent.VOLUME_DOWN || e == TriggerEvent.POWER
    TriggerSource.VOLUME_ANY -> e == TriggerEvent.VOLUME_UP || e == TriggerEvent.VOLUME_DOWN
    // Alternation (up, down, up, …) is enforced by the trigger service.
    TriggerSource.VOLUME_ALTERNATE -> e == TriggerEvent.VOLUME_UP || e == TriggerEvent.VOLUME_DOWN
    TriggerSource.VOLUME_BOTH -> e == TriggerEvent.VOLUME_BOTH
    TriggerSource.VOLUME_UP -> e == TriggerEvent.VOLUME_UP
    TriggerSource.VOLUME_DOWN -> e == TriggerEvent.VOLUME_DOWN
    TriggerSource.POWER -> e == TriggerEvent.POWER
    TriggerSource.SHAKE -> e == TriggerEvent.SHAKE
    TriggerSource.BACK_TAP -> e == TriggerEvent.BACK_TAP
    TriggerSource.TWIST -> e == TriggerEvent.TWIST
    TriggerSource.FLIP_DOWN -> e == TriggerEvent.FLIP_DOWN
    TriggerSource.FLIP_UP -> e == TriggerEvent.FLIP_UP
    TriggerSource.WAVE -> e == TriggerEvent.WAVE
    TriggerSource.OFF -> false
}

/** A gesture such as "power × 4". */
data class TriggerGesture(val source: TriggerSource, val presses: Int) {
    fun describe(): String {
        val n = if (presses > 1) " $presses×" else ""
        return when (source) {
            TriggerSource.OFF -> "off"
            TriggerSource.VOLUME_ALTERNATE -> "press volume up, down, up… ($presses presses)"
            TriggerSource.VOLUME_BOTH -> "press both volume buttons together" + if (presses > 1) " $presses times" else ""
            TriggerSource.ANY_BUTTON -> "press volume or power$n"
            TriggerSource.VOLUME_ANY -> "press volume$n"
            TriggerSource.VOLUME_UP -> "press volume up$n"
            TriggerSource.VOLUME_DOWN -> "press volume down$n"
            TriggerSource.POWER -> "press power$n"
            TriggerSource.SHAKE -> "shake$n"
            TriggerSource.BACK_TAP -> "tap the back$n"
            TriggerSource.TWIST -> "twist$n"
            TriggerSource.FLIP_DOWN -> "place face down" + if (presses > 1) " $presses times" else ""
            TriggerSource.FLIP_UP -> "turn face up" + if (presses > 1) " $presses times" else ""
            TriggerSource.WAVE -> "wave over the screen$n"
        }
    }
}

/** When the trigger is allowed to fire. */
enum class TriggerWhen(val label: String) {
    ALWAYS("Always"),
    SCREEN_OFF("Only when the screen is off / locked"),
    SCREEN_ON("Only when the screen is on"),
}

/** Sensitivity for shake, back tap and twist. */
enum class ShakeSensitivity(val label: String, val shakeG: Float, val tapMs2: Float, val twistRadS: Float) {
    LOW("Low (firm)", 3.2f, 5.0f, 7.0f),
    MEDIUM("Medium", 2.6f, 3.5f, 5.5f),
    HIGH("High (light)", 2.0f, 2.5f, 4.0f),
}

enum class RecordingQuality(val label: String, val detail: String, val channels: Int, val rate: Int, val bitrate: Int) {
    STANDARD("Standard", "Mono · 44.1 kHz · 96 kbps · ~42 MB/hour", 1, 44_100, 96_000),
    HIGH("High", "Stereo · 48 kHz · 192 kbps · ~85 MB/hour", 2, 48_000, 192_000),
    MAXIMUM("Maximum", "Stereo · 48 kHz · 320 kbps · ~140 MB/hour", 2, 48_000, 320_000),
}

enum class MicSource(val label: String, val detail: String) {
    AUTO("Automatic", "Best available: room stereo, falling back to the standard mic"),
    ROOM("Room / meeting", "Uses several mics, tuned for voices around the phone"),
    VOICE("Voice (less processing)", "Clearer for one nearby speaker; less noise filtering"),
    STANDARD("Standard mic", "The phone's default microphone setup"),
}

/**
 * User preferences, persisted in SharedPreferences and exposed as StateFlows so the UI and
 * services react to changes. Call [init] from any entry point before use; it is idempotent.
 */
object AppSettings {
    private const val FILE = "settings"
    const val MAX_PRESSES = 6
    val WINDOW_CHOICES = listOf(2000L, 3000L, 4000L, 5000L, 6000L)
    val STOP_GUARD_CHOICES = listOf(0L, 3_000L, 10_000L, 30_000L, 60_000L)
    /** 0 = never. */
    val AUTO_STOP_CHOICES = listOf(0L, 15L, 30L, 60L, 120L, 240L).map { it * 60_000L }

    private lateinit var prefs: SharedPreferences

    private val _theme = MutableStateFlow(ThemeMode.SYSTEM)
    private val _appLock = MutableStateFlow(false)
    private val _listenerEnabled = MutableStateFlow(false)
    private val _onboarded = MutableStateFlow(false)
    private val _sort = MutableStateFlow(SortOrder.NEWEST)
    private val _playbackSpeed = MutableStateFlow(1f)

    private val _startGesture = MutableStateFlow(TriggerGesture(TriggerSource.VOLUME_ALTERNATE, 4))
    private val _stopGesture = MutableStateFlow(TriggerGesture(TriggerSource.VOLUME_ALTERNATE, 4))
    private val _stopSameAsStart = MutableStateFlow(true)
    private val _pressWindowMs = MutableStateFlow(4000L)
    private val _callStartGesture = MutableStateFlow(TriggerGesture(TriggerSource.VOLUME_ALTERNATE, 4))
    private val _callStopGesture = MutableStateFlow(TriggerGesture(TriggerSource.VOLUME_ALTERNATE, 4))
    private val _callStopSameAsStart = MutableStateFlow(true)
    private val _stopGuardMs = MutableStateFlow(0L)
    private val _triggerWhen = MutableStateFlow(TriggerWhen.ALWAYS)
    private val _restoreVolume = MutableStateFlow(true)
    private val _vibrateFeedback = MutableStateFlow(true)
    private val _pressTicks = MutableStateFlow(false)
    private val _shakeSensitivity = MutableStateFlow(ShakeSensitivity.MEDIUM)
    private val _motionScreenOff = MutableStateFlow(false)

    private val _quality = MutableStateFlow(RecordingQuality.HIGH)
    private val _mic = MutableStateFlow(MicSource.AUTO)
    private val _autoStopMs = MutableStateFlow(0L)
    private val _notifySaved = MutableStateFlow(true)
    private val _autoDeleteDays = MutableStateFlow(0)

    val theme: StateFlow<ThemeMode> = _theme
    val appLock: StateFlow<Boolean> = _appLock
    /** The user wants the background listener on (restored automatically when the app opens). */
    val listenerEnabled: StateFlow<Boolean> = _listenerEnabled
    val onboarded: StateFlow<Boolean> = _onboarded
    val sort: StateFlow<SortOrder> = _sort
    val playbackSpeed: StateFlow<Float> = _playbackSpeed

    val startGesture: StateFlow<TriggerGesture> = _startGesture
    /** The stop gesture as configured; [effectiveStop] is what is actually active. */
    val stopGesture: StateFlow<TriggerGesture> = _stopGesture
    val stopSameAsStart: StateFlow<Boolean> = _stopSameAsStart
    /** Gestures used during a phone call, to start/stop recording the call. */
    val callStartGesture: StateFlow<TriggerGesture> = _callStartGesture
    val callStopGesture: StateFlow<TriggerGesture> = _callStopGesture
    val callStopSameAsStart: StateFlow<Boolean> = _callStopSameAsStart
    /** All presses of a gesture must happen within this time. */
    val pressWindowMs: StateFlow<Long> = _pressWindowMs
    /** Ignore the stop gesture for this long after recording starts (prevents accidental stops). */
    val stopGuardMs: StateFlow<Long> = _stopGuardMs
    val triggerWhen: StateFlow<TriggerWhen> = _triggerWhen
    /** Put the volume back where it was after a volume-button gesture. */
    val restoreVolume: StateFlow<Boolean> = _restoreVolume
    /** Long buzz on start, two short on stop. */
    val vibrateFeedback: StateFlow<Boolean> = _vibrateFeedback
    /** Tiny tick on each counted press. */
    val pressTicks: StateFlow<Boolean> = _pressTicks
    val shakeSensitivity: StateFlow<ShakeSensitivity> = _shakeSensitivity
    /** Keep motion gestures working with the screen off (holds the CPU awake: more battery). */
    val motionScreenOff: StateFlow<Boolean> = _motionScreenOff

    val quality: StateFlow<RecordingQuality> = _quality
    val mic: StateFlow<MicSource> = _mic
    val autoStopMs: StateFlow<Long> = _autoStopMs
    /** Show a "Recording saved" notification with Share/Open after each recording. */
    val notifySaved: StateFlow<Boolean> = _notifySaved
    /** Delete recordings older than this many days (starred ones are kept). 0 = never. */
    val autoDeleteDays: StateFlow<Int> = _autoDeleteDays

    fun effectiveStop(): TriggerGesture = if (_stopSameAsStart.value) _startGesture.value else _stopGesture.value

    fun effectiveCallStop(): TriggerGesture =
        if (_callStopSameAsStart.value) _callStartGesture.value else _callStopGesture.value

    private fun anySource(test: (TriggerSource) -> Boolean) =
        test(_startGesture.value.source) || test(effectiveStop().source) ||
            (Features.CALL_RECORDING &&
                (test(_callStartGesture.value.source) || test(effectiveCallStop().source)))

    fun needsAccelerometer(): Boolean = anySource { it.usesAccelerometer }
    fun needsGyroscope(): Boolean = anySource { it.usesGyroscope }
    fun needsProximity(): Boolean = anySource { it.usesProximity }
    fun needsMotion(): Boolean = anySource { it.isMotion }
    fun needs(source: TriggerSource): Boolean = anySource { it == source }

    fun needsVolume(): Boolean = anySource { it.usesVolume }

    fun needsPower(): Boolean = anySource { it.usesPower }

    @Synchronized
    fun init(context: Context) {
        if (::prefs.isInitialized) return
        prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        _theme.value = enumOr(prefs.getString("theme", null), ThemeMode.SYSTEM)
        _appLock.value = prefs.getBoolean("app_lock", false)
        _listenerEnabled.value = prefs.getBoolean("listener_enabled", false)
        _onboarded.value = prefs.getBoolean("onboarded", false)
        _sort.value = enumOr(prefs.getString("sort", null), SortOrder.NEWEST)
        _playbackSpeed.value = prefs.getFloat("speed", 1f)

        // v3 had a separate "shake" switch; carry it over as a shake start gesture.
        val legacyShake = prefs.getBoolean("shake", false)
        val startSrc = enumOr(prefs.getString("start_src", null), if (legacyShake) TriggerSource.SHAKE else TriggerSource.VOLUME_ALTERNATE)
        _startGesture.value = TriggerGesture(
            startSrc, prefs.getInt("start_n", startSrc.defaultPresses).coerceIn(startSrc.minPresses, MAX_PRESSES),
        )
        val stopSrc = enumOr(prefs.getString("stop_src", null), TriggerSource.VOLUME_ALTERNATE)
        _stopGesture.value = TriggerGesture(
            stopSrc, prefs.getInt("stop_n", stopSrc.defaultPresses).coerceIn(stopSrc.minPresses, MAX_PRESSES),
        )
        _stopSameAsStart.value = prefs.getBoolean("stop_same", true)
        val callStartSrc = enumOr(prefs.getString("call_start_src", null), TriggerSource.VOLUME_ALTERNATE)
        _callStartGesture.value = TriggerGesture(
            callStartSrc, prefs.getInt("call_start_n", callStartSrc.defaultPresses).coerceIn(callStartSrc.minPresses, MAX_PRESSES),
        )
        val callStopSrc = enumOr(prefs.getString("call_stop_src", null), TriggerSource.VOLUME_ALTERNATE)
        _callStopGesture.value = TriggerGesture(
            callStopSrc, prefs.getInt("call_stop_n", callStopSrc.defaultPresses).coerceIn(callStopSrc.minPresses, MAX_PRESSES),
        )
        _callStopSameAsStart.value = prefs.getBoolean("call_stop_same", true)
        _pressWindowMs.value = prefs.getLong("window_ms", 4000L)
        _stopGuardMs.value = prefs.getLong("stop_guard_ms", 0L)
        _triggerWhen.value = enumOr(prefs.getString("trigger_when", null), TriggerWhen.ALWAYS)
        _restoreVolume.value = prefs.getBoolean("restore_volume", true)
        _vibrateFeedback.value = prefs.getBoolean("vibrate", true)
        _pressTicks.value = prefs.getBoolean("press_ticks", false)
        _shakeSensitivity.value = enumOr(prefs.getString("shake_sens", null), ShakeSensitivity.MEDIUM)
        _motionScreenOff.value = prefs.getBoolean("motion_screen_off", false)

        _quality.value = enumOr(prefs.getString("quality", null), RecordingQuality.HIGH)
        _mic.value = enumOr(prefs.getString("mic", null), MicSource.AUTO)
        _autoStopMs.value = prefs.getLong("auto_stop_ms", 0L)
        _notifySaved.value = prefs.getBoolean("notify_saved", true)
        _autoDeleteDays.value = prefs.getInt("auto_delete_days", 0)
    }

    fun setTheme(v: ThemeMode) { _theme.value = v; put { putString("theme", v.name) } }
    fun setListenerEnabled(v: Boolean) { _listenerEnabled.value = v; put { putBoolean("listener_enabled", v) } }
    fun setAppLock(v: Boolean) { _appLock.value = v; put { putBoolean("app_lock", v) } }
    fun setOnboarded(v: Boolean) { _onboarded.value = v; put { putBoolean("onboarded", v) } }
    fun setSort(v: SortOrder) { _sort.value = v; put { putString("sort", v.name) } }
    fun setPlaybackSpeed(v: Float) { _playbackSpeed.value = v; put { putFloat("speed", v) } }

    fun setStartGesture(g: TriggerGesture) {
        _startGesture.value = g
        put { putString("start_src", g.source.name).putInt("start_n", g.presses) }
    }
    fun setStopGesture(g: TriggerGesture) {
        _stopGesture.value = g
        put { putString("stop_src", g.source.name).putInt("stop_n", g.presses) }
    }
    fun setCallStartGesture(g: TriggerGesture) {
        _callStartGesture.value = g
        put { putString("call_start_src", g.source.name).putInt("call_start_n", g.presses) }
    }
    fun setCallStopGesture(g: TriggerGesture) {
        _callStopGesture.value = g
        put { putString("call_stop_src", g.source.name).putInt("call_stop_n", g.presses) }
    }
    fun setCallStopSameAsStart(v: Boolean) { _callStopSameAsStart.value = v; put { putBoolean("call_stop_same", v) } }
    fun setStopSameAsStart(v: Boolean) { _stopSameAsStart.value = v; put { putBoolean("stop_same", v) } }
    fun setPressWindowMs(v: Long) { _pressWindowMs.value = v; put { putLong("window_ms", v) } }
    fun setStopGuardMs(v: Long) { _stopGuardMs.value = v; put { putLong("stop_guard_ms", v) } }
    fun setTriggerWhen(v: TriggerWhen) { _triggerWhen.value = v; put { putString("trigger_when", v.name) } }
    fun setRestoreVolume(v: Boolean) { _restoreVolume.value = v; put { putBoolean("restore_volume", v) } }
    fun setVibrateFeedback(v: Boolean) { _vibrateFeedback.value = v; put { putBoolean("vibrate", v) } }
    fun setPressTicks(v: Boolean) { _pressTicks.value = v; put { putBoolean("press_ticks", v) } }
    fun setShakeSensitivity(v: ShakeSensitivity) { _shakeSensitivity.value = v; put { putString("shake_sens", v.name) } }
    fun setMotionScreenOff(v: Boolean) { _motionScreenOff.value = v; put { putBoolean("motion_screen_off", v) } }

    fun setQuality(v: RecordingQuality) { _quality.value = v; put { putString("quality", v.name) } }
    fun setMic(v: MicSource) { _mic.value = v; put { putString("mic", v.name) } }
    fun setNotifySaved(v: Boolean) { _notifySaved.value = v; put { putBoolean("notify_saved", v) } }
    fun setAutoDeleteDays(v: Int) { _autoDeleteDays.value = v; put { putInt("auto_delete_days", v) } }
    val AUTO_DELETE_CHOICES = listOf(0, 7, 30, 90, 365)
    fun setAutoStopMs(v: Long) { _autoStopMs.value = v; put { putLong("auto_stop_ms", v) } }

    /** Restores every trigger option to its default. */
    fun resetTriggers() {
        setStartGesture(TriggerGesture(TriggerSource.VOLUME_ALTERNATE, 4))
        setStopGesture(TriggerGesture(TriggerSource.VOLUME_ALTERNATE, 4))
        setStopSameAsStart(true)
        setCallStartGesture(TriggerGesture(TriggerSource.VOLUME_ALTERNATE, 4))
        setCallStopGesture(TriggerGesture(TriggerSource.VOLUME_ALTERNATE, 4))
        setCallStopSameAsStart(true)
        setPressWindowMs(4000L)
        setStopGuardMs(0L)
        setTriggerWhen(TriggerWhen.ALWAYS)
        setRestoreVolume(true)
        setVibrateFeedback(true)
        setPressTicks(false)
        setShakeSensitivity(ShakeSensitivity.MEDIUM)
        setMotionScreenOff(false)
    }

    private inline fun put(block: SharedPreferences.Editor.() -> SharedPreferences.Editor) {
        prefs.edit().block().apply()
    }

    private inline fun <reified T : Enum<T>> enumOr(name: String?, default: T): T =
        name?.let { runCatching { enumValueOf<T>(it) }.getOrNull() } ?: default
}
