package dev.mifitrea.ui.scale

import android.content.Context

/** What the scale screens remember between runs. Only display choices and a target, no readings. */
internal interface ScaleSettings {
    var unit: WeightUnit

    /** Target weight in kg. Demo and real data keep separate targets. */
    fun goalKg(demo: Boolean): Double?

    fun setGoalKg(demo: Boolean, kg: Double?)
}

internal class PreferencesScaleSettings(context: Context) : ScaleSettings {
    private val prefs = context.applicationContext.getSharedPreferences("scale_ui", Context.MODE_PRIVATE)

    override var unit: WeightUnit
        get() = if (prefs.getString(UNIT, null) == WeightUnit.LB.name) WeightUnit.LB else WeightUnit.KG
        set(value) {
            prefs.edit().putString(UNIT, value.name).apply()
        }

    override fun goalKg(demo: Boolean): Double? = prefs.getString(goalKey(demo), null)?.toDoubleOrNull()

    override fun setGoalKg(demo: Boolean, kg: Double?) {
        prefs.edit().apply {
            if (kg == null) remove(goalKey(demo)) else putString(goalKey(demo), kg.toString())
        }.apply()
    }

    private fun goalKey(demo: Boolean) = if (demo) GOAL_DEMO else GOAL

    private companion object {
        const val UNIT = "unit"
        const val GOAL = "goal_kg"
        const val GOAL_DEMO = "goal_kg_demo"
    }
}
