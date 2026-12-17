package dev.mifitrea.ui.health

import android.content.Context
import android.content.SharedPreferences

/**
 * What the Health tab remembers between runs: the daily goals and the order and visibility of its
 * cards. Nothing else. Health data and the demo mode are never stored here.
 */
interface HealthPreferences {
    var goals: HealthGoals

    /** Encoded card order and visibility; null when the user never changed it. */
    var cardLayout: String?
}

/** Limits shared by the goal controls and by reading stored values back. */
internal object GoalLimits {
    val steps = 500..100_000
    val minutes = 5..600
    val kcal = 25..5_000
}

/** Private SharedPreferences of this app. They are excluded from backups by the app rules. */
class SharedHealthPreferences(context: Context) : HealthPreferences {
    private val store: SharedPreferences =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** A missing, mistyped or out-of-range value falls back to the default of that goal. */
    override var goals: HealthGoals
        get() {
            val default = HealthGoals()
            fun read(key: String, range: IntRange, fallback: Int) =
                (store.all[key] as? Int)?.takeIf { it in range } ?: fallback
            return HealthGoals(
                read(STEPS, GoalLimits.steps, default.steps),
                read(MINUTES, GoalLimits.minutes, default.activeMinutes),
                read(KCAL, GoalLimits.kcal, default.activeKcal),
            )
        }
        set(value) {
            store.edit().putInt(STEPS, value.steps).putInt(MINUTES, value.activeMinutes).putInt(KCAL, value.activeKcal).apply()
        }

    override var cardLayout: String?
        get() = store.all[LAYOUT] as? String
        set(value) {
            store.edit().apply { if (value == null) remove(LAYOUT) else putString(LAYOUT, value) }.apply()
        }

    companion object {
        const val FILE = "health_ui"
        internal const val STEPS = "goal_steps"
        internal const val MINUTES = "goal_minutes"
        internal const val KCAL = "goal_kcal"
        internal const val LAYOUT = "card_layout"
    }
}
