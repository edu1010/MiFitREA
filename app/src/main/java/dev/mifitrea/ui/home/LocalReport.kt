package dev.mifitrea.ui.home

import dev.mifitrea.domain.Provenance
import dev.mifitrea.domain.WorkoutSession
import dev.mifitrea.domain.scale.ScaleOrigin
import dev.mifitrea.domain.scale.ScaleReading
import org.json.JSONArray
import org.json.JSONObject

/** Explicit allowlist. No source-specific IDs, traces, coordinates, free text from workouts or sample streams. */
internal fun localReport(sessions: List<WorkoutSession>, readings: List<ScaleReading>) = JSONObject().apply {
    put("schema", "mifitrea.summary.v1")
    put("profile", "local")
    put("workouts", JSONArray().apply {
        sessions.filter { it.source.provenance != Provenance.DEMO && it.isCanonical }.forEach { s ->
            put(JSONObject().apply {
                put("origin", s.source.provenance.name)
                put("sport", s.sport.name)
                put("start", s.interval.start.toString())
                put("end", s.interval.end.toString())
                put("zone", s.zone.id)
                put("activeSeconds", s.activeDuration?.seconds)
                put("distanceM", s.totals.distanceM)
                put("steps", s.totals.steps)
                put("activeKcal", s.totals.energy?.activeKcal)
                put("totalKcal", s.totals.energy?.totalKcal)
            })
        }
    })
    put("weighings", JSONArray().apply {
        readings.filter { it.origin != ScaleOrigin.DEMO }.forEach { r ->
            put(JSONObject().apply {
                put("origin", r.origin.name)
                put("at", r.at.toString())
                put("zone", r.zone.id)
                put("bodyType", r.bodyType)
                put("calculated", JSONArray(r.calculated.map { it.name }))
                put("values", JSONObject(r.values.mapKeys { it.key.name }))
            })
        }
    })
}
