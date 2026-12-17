package dev.mifitrea.ui.device

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Memory-only preferences; [failWrites] simulates a storage that rejects changes. */
class FakeDevicePreferences(private val values: MutableMap<String, Int> = mutableMapOf()) : DevicePreferences {
    var failWrites = false
    override fun getInt(key: String, default: Int): Int = values[key] ?: default
    override fun putInt(key: String, value: Int): Boolean {
        if (failWrites) return false
        values[key] = value
        return true
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DeviceCatalogTest {

    private val allSettings get() = DeviceSection.entries.flatMap { it.settings }

    @Test
    fun keysAndSectionIdsAreUnique() {
        assertEquals(allSettings.size, allSettings.map { it.key }.toSet().size)
        assertEquals(DeviceSection.entries.size, DeviceSection.entries.map { it.id }.toSet().size)
    }

    @Test
    fun coversTheRequestedMenusAndAboutHasNoSettings() {
        val ids = DeviceSection.entries.map { it.id }.toSet()
        assertEquals(setOf("notifications", "sensors", "alarms", "health", "apps", "system", "about"), ids)
        assertTrue(DeviceSection.ABOUT.settings.isEmpty())
        assertNull(DeviceSection.fromId("missing"))
        assertNull(DeviceSection.fromId(null))
        assertEquals(DeviceSection.ALARMS, DeviceSection.fromId("alarms"))
    }

    @Test
    fun defaultsAreOffAndAlarmTimesAreValid() {
        val state = DeviceSettingsState(FakeDevicePreferences())
        allSettings.filterIsInstance<ToggleSetting>().forEach { assertFalse(it.key, state.toggle(it)) }
        allSettings.filterIsInstance<TimeSetting>().forEach { assertTrue(state.time(it) in 0 until MINUTES_PER_DAY) }
        allSettings.filterIsInstance<ChoiceSetting>().forEach { assertTrue(state.choice(it) in it.options.indices) }
    }

    @Test
    fun valuesAreStoredAndReadBack() {
        val prefs = FakeDevicePreferences()
        val toggle = ToggleSetting("t", 0)
        val time = TimeSetting("m", 0, 60)
        val choice = ChoiceSetting("c", 0, listOf(1, 2, 3), 1)
        DeviceSettingsState(prefs).run {
            setToggle(toggle, true)
            setTime(time, 6 * 60 + 45)
            setChoice(choice, 2)
        }
        // A new state over the same storage sees the values, as after restarting the app.
        val reopened = DeviceSettingsState(prefs)
        assertTrue(reopened.toggle(toggle))
        assertEquals(6 * 60 + 45, reopened.time(time))
        assertEquals(2, reopened.choice(choice))
    }

    @Test
    fun outOfRangeStoredValuesFallBackToTheDefault() {
        val prefs = FakeDevicePreferences(mutableMapOf("m" to 5000, "c" to 9))
        val state = DeviceSettingsState(prefs)
        assertEquals(60, state.time(TimeSetting("m", 0, 60)))
        assertEquals(1, state.choice(ChoiceSetting("c", 0, listOf(1, 2, 3), 1)))
        state.setChoice(ChoiceSetting("c", 0, listOf(1, 2, 3), 1), 7)
        assertEquals(9, prefs.getInt("c", 0))
    }

    @Test
    fun aFailedWriteKeepsTheOldValueAndIsReported() {
        val prefs = FakeDevicePreferences()
        val toggle = ToggleSetting("t", 0)
        val state = DeviceSettingsState(prefs)
        state.setToggle(toggle, true)
        prefs.failWrites = true
        state.setToggle(toggle, false)
        assertTrue(state.toggle(toggle))
        assertTrue(state.saveFailed)
        prefs.failWrites = false
        state.setToggle(toggle, false)
        assertFalse(state.toggle(toggle))
        assertFalse(state.saveFailed)
    }

    @Test
    fun timeSteppingWrapsAndNeverCarriesMinutes() {
        assertEquals(23 * 60 + 30, stepHour(30, -1))
        assertEquals(30, stepHour(23 * 60 + 30, 1))
        assertEquals(7 * 60 + 55, stepMinute(7 * 60 + 50, 1))
        assertEquals(7 * 60, stepMinute(7 * 60 + 55, 1))
        assertEquals(7 * 60 + 55, stepMinute(7 * 60, -1))
        assertEquals("07:05", formatMinutes(7 * 60 + 5))
        assertEquals("00:00", formatMinutes(0))
    }

    @Test
    fun sharedPreferencesSurviveANewInstance() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertTrue(SharedDevicePreferences(context).putInt("probe", 4))
        assertEquals(4, SharedDevicePreferences(context).getInt("probe", 0))
        assertEquals(0, SharedDevicePreferences(context).getInt("other", 0))
    }
}
