package dev.mifitrea.ui.device

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.mifitrea.R
import java.util.Locale

/** Local storage of the device preferences. Integers only: switches are 0 or 1, times are minutes of the day. */
interface DevicePreferences {
    fun getInt(key: String, default: Int): Int

    /** True only when the value was stored. */
    fun putInt(key: String, value: Int): Boolean
}

/** Private SharedPreferences of this app. They are excluded from backups by the app rules. */
class SharedDevicePreferences(context: Context) : DevicePreferences {
    private val store = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    override fun getInt(key: String, default: Int): Int = store.getInt(PREFIX + key, default)

    // commit() so that the screen only shows a change that really reached storage. The file is tiny.
    override fun putInt(key: String, value: Int): Boolean = store.edit().putInt(PREFIX + key, value).commit()

    private companion object {
        const val FILE = "device_preferences"
        const val PREFIX = "device."
    }
}

internal sealed interface DeviceSetting {
    val key: String
    val title: Int
}

internal data class ToggleSetting(override val key: String, override val title: Int) : DeviceSetting

/** Time of day, in minutes. */
internal data class TimeSetting(override val key: String, override val title: Int, val default: Int) : DeviceSetting

internal data class ChoiceSetting(
    override val key: String,
    override val title: Int,
    val options: List<Int>,
    val default: Int,
) : DeviceSetting

internal enum class DeviceSection(
    val id: String,
    val title: Int,
    val summary: Int,
    val settings: List<DeviceSetting>,
) {
    NOTIFICATIONS(
        "notifications", R.string.device_notifications, R.string.device_notifications_summary,
        listOf(
            ToggleSetting("notify_calls", R.string.device_notify_calls),
            ToggleSetting("notify_apps", R.string.device_notify_apps),
        ),
    ),
    SENSORS(
        "sensors", R.string.device_sensors, R.string.device_sensors_summary,
        listOf(
            ToggleSetting("sensor_heart_rate", R.string.device_sensor_heart_rate),
            ToggleSetting("sensor_spo2", R.string.device_sensor_spo2),
            ToggleSetting("sensor_stress", R.string.device_sensor_stress),
        ),
    ),
    ALARMS(
        "alarms", R.string.device_alarms, R.string.device_alarms_summary,
        listOf(
            ToggleSetting("alarm_1", R.string.device_alarm_1),
            TimeSetting("alarm_1_time", R.string.device_alarm_1, 7 * 60),
            ToggleSetting("alarm_2", R.string.device_alarm_2),
            TimeSetting("alarm_2_time", R.string.device_alarm_2, 7 * 60 + 30),
        ),
    ),
    HEALTH(
        "health", R.string.device_health, R.string.device_health_summary,
        listOf(
            ToggleSetting("health_sleep", R.string.device_health_sleep),
            ToggleSetting("health_auto_pause", R.string.device_health_auto_pause),
            ToggleSetting("health_statistics", R.string.device_health_statistics),
            ToggleSetting("health_vitality", R.string.device_health_vitality),
        ),
    ),
    APPS(
        "apps", R.string.device_apps, R.string.device_apps_summary,
        listOf(
            ToggleSetting("app_music", R.string.device_app_music),
            ToggleSetting("app_alarm", R.string.device_app_alarm),
            ToggleSetting("app_tasks", R.string.device_app_tasks),
            ToggleSetting("app_weather", R.string.device_app_weather),
            ToggleSetting("app_world_clock", R.string.device_app_world_clock),
        ),
    ),
    SYSTEM(
        "system", R.string.device_system, R.string.device_system_summary,
        listOf(
            ToggleSetting("system_protection", R.string.device_system_protection),
            ToggleSetting("system_vibration", R.string.device_system_vibration),
            ChoiceSetting(
                "system_vibration_level", R.string.device_system_vibration_level,
                listOf(R.string.device_level_low, R.string.device_level_medium, R.string.device_level_high), 1,
            ),
        ),
    ),

    /** Read-only information, without settings. */
    ABOUT("about", R.string.device_about, R.string.device_about_summary, emptyList()),
    ;

    companion object {
        fun fromId(id: String?): DeviceSection? = entries.firstOrNull { it.id == id }
    }
}

/** Current values over [DevicePreferences]. A change shows up only after it was stored. */
internal class DeviceSettingsState(private val prefs: DevicePreferences) {
    private val cache = mutableStateMapOf<String, Int>()

    /** Set after a write failed; cleared by the next write that succeeds. */
    var saveFailed by mutableStateOf(false)
        private set

    fun toggle(setting: ToggleSetting): Boolean = raw(setting.key, 0) != 0

    fun time(setting: TimeSetting): Int =
        raw(setting.key, setting.default).takeIf { it in 0 until MINUTES_PER_DAY } ?: setting.default

    fun choice(setting: ChoiceSetting): Int =
        raw(setting.key, setting.default).takeIf { it in setting.options.indices } ?: setting.default

    fun setToggle(setting: ToggleSetting, on: Boolean) = write(setting.key, if (on) 1 else 0)

    fun setTime(setting: TimeSetting, minutes: Int) = write(setting.key, minutes.coerceIn(0, MINUTES_PER_DAY - 1))

    fun setChoice(setting: ChoiceSetting, index: Int) {
        if (index in setting.options.indices) write(setting.key, index)
    }

    private fun raw(key: String, default: Int): Int = cache[key] ?: prefs.getInt(key, default)

    private fun write(key: String, value: Int) {
        val stored = prefs.putInt(key, value)
        if (stored) cache[key] = value
        saveFailed = !stored
    }
}

internal const val MINUTES_PER_DAY = 24 * 60

/** Moves the hour by [delta], wrapping around midnight. The minutes stay. */
internal fun stepHour(minutes: Int, delta: Int): Int =
    Math.floorMod(minutes / 60 + delta, 24) * 60 + minutes % 60

/** Moves the minutes by [delta] steps of five inside the same hour, wrapping without carrying into the hour. */
internal fun stepMinute(minutes: Int, delta: Int): Int =
    minutes / 60 * 60 + Math.floorMod(minutes % 60 + delta * 5, 60)

/** 24-hour clock, the same in every language. */
internal fun formatMinutes(minutes: Int): String =
    String.format(Locale.ROOT, "%02d:%02d", minutes / 60, minutes % 60)
