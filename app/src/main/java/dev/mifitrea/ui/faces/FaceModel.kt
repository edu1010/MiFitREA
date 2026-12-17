package dev.mifitrea.ui.faces

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.mifitrea.R
import java.text.Normalizer
import java.time.LocalTime
import java.util.Locale
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/*
 * Modelo de las esferas propias. Todo es local: se dibujan en el teléfono y se guardan en el teléfono. Nada de
 * este paquete envía ni aplica una esfera a la pulsera. Los valores de las complicaciones son de ejemplo.
 */

enum class FaceCategory(val labelRes: Int) {
    DIGITAL(R.string.faces_category_digital),
    ANALOG(R.string.faces_category_analog),
    SPORT(R.string.faces_category_sport),
}

enum class FaceStyle { AURORA, PULSE, MONO, ORBIT, GRID, TIDE }

enum class FaceAccent(val argb: Long, val labelRes: Int) {
    TEAL(0xFF2BB7A3, R.string.faces_color_teal),
    MINT(0xFF7BE0AD, R.string.faces_color_mint),
    SKY(0xFF4FA8FF, R.string.faces_color_sky),
    VIOLET(0xFFA78BFA, R.string.faces_color_violet),
    PINK(0xFFFF6FA8, R.string.faces_color_pink),
    CORAL(0xFFFF7A59, R.string.faces_color_coral),
    AMBER(0xFFFFC145, R.string.faces_color_amber),
    LIME(0xFFB6E34A, R.string.faces_color_lime),
}

enum class FaceBackdrop(val argb: Long, val labelRes: Int) {
    BLACK(0xFF000000, R.string.faces_backdrop_black),
    GRAPHITE(0xFF1B1F23, R.string.faces_backdrop_graphite),
    NAVY(0xFF0B1630, R.string.faces_backdrop_navy),
}

enum class Complication(val labelRes: Int, val sampleRes: Int?) {
    NONE(R.string.faces_comp_none, null),
    STEPS(R.string.faces_comp_steps, R.string.faces_sample_steps),
    HEART_RATE(R.string.faces_comp_heart, R.string.faces_sample_heart),
    BATTERY(R.string.faces_comp_battery, R.string.faces_sample_battery),
    CALORIES(R.string.faces_comp_calories, R.string.faces_sample_calories),

    /** The only one derived from the clock; the others are example values. */
    DATE(R.string.faces_comp_date, null),
    ;

    /** The next option, wrapping around. */
    fun next(): Complication = entries[(ordinal + 1) % entries.size]
}

data class FaceDesign(
    val id: String,
    val nameRes: Int,
    val descriptionRes: Int,
    val category: FaceCategory,
    val style: FaceStyle,
    val slots: Int,
    val accent: FaceAccent,
    val backdrop: FaceBackdrop,
    val complications: List<Complication>,
)

/** Original designs drawn by the app. No images and no third-party artwork. */
object FaceCatalog {
    val designs: List<FaceDesign> = listOf(
        FaceDesign(
            "aurora", R.string.faces_design_aurora, R.string.faces_design_aurora_text, FaceCategory.DIGITAL,
            FaceStyle.AURORA, 2, FaceAccent.TEAL, FaceBackdrop.BLACK, listOf(Complication.STEPS, Complication.DATE),
        ),
        FaceDesign(
            "pulse", R.string.faces_design_pulse, R.string.faces_design_pulse_text, FaceCategory.SPORT,
            FaceStyle.PULSE, 3, FaceAccent.CORAL, FaceBackdrop.GRAPHITE,
            listOf(Complication.HEART_RATE, Complication.STEPS, Complication.CALORIES),
        ),
        FaceDesign(
            "mono", R.string.faces_design_mono, R.string.faces_design_mono_text, FaceCategory.DIGITAL,
            FaceStyle.MONO, 1, FaceAccent.MINT, FaceBackdrop.BLACK, listOf(Complication.DATE),
        ),
        FaceDesign(
            "orbit", R.string.faces_design_orbit, R.string.faces_design_orbit_text, FaceCategory.ANALOG,
            FaceStyle.ORBIT, 2, FaceAccent.VIOLET, FaceBackdrop.NAVY, listOf(Complication.BATTERY, Complication.DATE),
        ),
        FaceDesign(
            "grid", R.string.faces_design_grid, R.string.faces_design_grid_text, FaceCategory.ANALOG,
            FaceStyle.GRID, 1, FaceAccent.AMBER, FaceBackdrop.GRAPHITE, listOf(Complication.STEPS),
        ),
        FaceDesign(
            "tide", R.string.faces_design_tide, R.string.faces_design_tide_text, FaceCategory.DIGITAL,
            FaceStyle.TIDE, 2, FaceAccent.SKY, FaceBackdrop.NAVY, listOf(Complication.BATTERY, Complication.HEART_RATE),
        ),
    )

    fun byId(id: String?): FaceDesign? = designs.firstOrNull { it.id == id }
}

/** Colors and complications chosen for a design. Always exactly as many complications as the design has slots. */
data class FaceCustomization(
    val accent: FaceAccent,
    val backdrop: FaceBackdrop,
    val complications: List<Complication>,
) {
    fun fitted(design: FaceDesign): FaceCustomization =
        copy(complications = List(design.slots) { complications.getOrNull(it) ?: Complication.NONE })

    fun withComplication(design: FaceDesign, slot: Int, value: Complication): FaceCustomization {
        val fitted = fitted(design).complications
        if (slot !in fitted.indices) return fitted(design)
        return copy(complications = fitted.toMutableList().also { it[slot] = value })
    }

    companion object {
        fun defaultFor(design: FaceDesign) = FaceCustomization(design.accent, design.backdrop, design.complications)
    }
}

const val MAX_NAME_LENGTH = 24
const val MAX_FACES = 24

data class SavedFace(
    val id: String,
    val designId: String,
    /** Null when the user did not name it; the design name is shown then. */
    val name: String?,
    val customization: FaceCustomization,
    val favorite: Boolean = false,
)

fun cleanName(text: String): String? = text.trim().take(MAX_NAME_LENGTH).trim().ifEmpty { null }

/**
 * The saved faces, the one shown as the active preview and the one shown before it. The active preview is only
 * what this app displays; it is never the face on the band.
 */
data class FaceLibrary(
    val faces: List<SavedFace> = emptyList(),
    val activeId: String? = null,
    val previousId: String? = null,
    val nextSerial: Int = 1,
) {
    val active: SavedFace? get() = faces.firstOrNull { it.id == activeId }
    val previous: SavedFace? get() = faces.firstOrNull { it.id == previousId && it.id != activeId }
    val isFull: Boolean get() = faces.size >= MAX_FACES

    /** Adds a face and gives it an id; null when the library is full. */
    fun add(designId: String, name: String?, customization: FaceCustomization): Pair<FaceLibrary, SavedFace>? {
        if (isFull) return null
        val face = SavedFace("f$nextSerial", designId, name, customization)
        return copy(faces = faces + face, nextSerial = nextSerial + 1) to face
    }

    fun update(id: String, name: String?, customization: FaceCustomization): FaceLibrary =
        copy(faces = faces.map { if (it.id == id) it.copy(name = name, customization = customization) else it })

    fun toggleFavorite(id: String): FaceLibrary =
        copy(faces = faces.map { if (it.id == id) it.copy(favorite = !it.favorite) else it })

    fun remove(id: String): FaceLibrary = copy(
        faces = faces.filterNot { it.id == id },
        activeId = activeId.takeUnless { it == id },
        previousId = previousId.takeUnless { it == id },
    )

    /** Shows [id] as the active preview and remembers what was shown before. */
    fun activate(id: String): FaceLibrary {
        if (faces.none { it.id == id } || id == activeId) return this
        return copy(activeId = id, previousId = activeId)
    }

    /** Goes back to the preview shown before, and the current one becomes the one to go back to. */
    fun returnToPrevious(): FaceLibrary {
        val back = previous ?: return this
        return copy(activeId = back.id, previousId = activeId)
    }

    /** Favorites first, then in the order they were saved. */
    fun ordered(): List<SavedFace> = faces.sortedByDescending { it.favorite }
}

/** Where the library is kept. [save] is true only when the data was stored. */
interface FaceLibraryStore {
    fun load(): FaceLibrary
    fun save(library: FaceLibrary): Boolean
}

object FaceLibraryCodec {
    fun encode(library: FaceLibrary): String {
        val faces = JSONArray()
        library.faces.forEach { face ->
            faces.put(
                JSONObject()
                    .put("id", face.id)
                    .put("design", face.designId)
                    .put("name", face.name ?: JSONObject.NULL)
                    .put("accent", face.customization.accent.name)
                    .put("backdrop", face.customization.backdrop.name)
                    .put("complications", JSONArray(face.customization.complications.map { it.name }))
                    .put("favorite", face.favorite),
            )
        }
        return JSONObject()
            .put("version", 1)
            .put("faces", faces)
            .put("active", library.activeId ?: JSONObject.NULL)
            .put("previous", library.previousId ?: JSONObject.NULL)
            .put("serial", library.nextSerial)
            .toString()
    }

    /** Tolerant: unreadable text gives an empty library, and a face of an unknown design is dropped. */
    fun decode(text: String?): FaceLibrary {
        if (text.isNullOrBlank()) return FaceLibrary()
        return try {
            val root = JSONObject(text)
            val array = root.optJSONArray("faces") ?: JSONArray()
            val faces = mutableListOf<SavedFace>()
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val id = item.optString("id")
                if (id.isEmpty() || faces.any { it.id == id }) continue
                val design = FaceCatalog.byId(item.optString("design")) ?: continue
                val comps = item.optJSONArray("complications")
                val custom = FaceCustomization(
                    accent = enumOr(item.optString("accent"), design.accent),
                    backdrop = enumOr(item.optString("backdrop"), design.backdrop),
                    complications = List(comps?.length() ?: 0) { enumOr(comps!!.optString(it), Complication.NONE) },
                ).fitted(design)
                val name = if (item.isNull("name")) null else cleanName(item.optString("name"))
                faces += SavedFace(id, design.id, name, custom, item.optBoolean("favorite"))
                if (faces.size == MAX_FACES) break
            }
            val ids = faces.map { it.id }.toSet()
            val serial = maxOf(root.optInt("serial", 1), faces.maxOfOrNull { it.id.drop(1).toIntOrNull() ?: 0 }?.plus(1) ?: 1)
            FaceLibrary(
                faces = faces,
                activeId = root.optStringOrNull("active")?.takeIf { it in ids },
                previousId = root.optStringOrNull("previous")?.takeIf { it in ids },
                nextSerial = serial,
            )
        } catch (_: JSONException) {
            FaceLibrary()
        }
    }

    private fun JSONObject.optStringOrNull(key: String): String? = if (isNull(key)) null else optString(key).ifEmpty { null }

    private inline fun <reified T : Enum<T>> enumOr(name: String, default: T): T =
        enumValues<T>().firstOrNull { it.name == name } ?: default
}

/** Private SharedPreferences of this app, excluded from backups by the app rules. */
class SharedFaceLibraryStore(context: Context) : FaceLibraryStore {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    override fun load(): FaceLibrary = FaceLibraryCodec.decode(prefs.getString(KEY, null))

    // commit() so the screen only claims a change that really reached storage. The text is small.
    override fun save(library: FaceLibrary): Boolean = prefs.edit().putString(KEY, FaceLibraryCodec.encode(library)).commit()

    private companion object {
        const val FILE = "faces_library"
        const val KEY = "library"
    }
}

enum class FaceMessage { SAVE_FAILED, LIBRARY_FULL }

/** The library as the screen sees it. A change appears only after it was stored. */
class FaceLibraryState(private val store: FaceLibraryStore) {
    var library by mutableStateOf(store.load())
        private set
    var message by mutableStateOf<FaceMessage?>(null)
        private set

    fun dismissMessage() {
        message = null
    }

    /** Saves a new face and makes it the active preview. Returns its id, or null when nothing was stored. */
    fun add(designId: String, name: String?, customization: FaceCustomization): String? {
        val (next, face) = library.add(designId, name, customization) ?: run {
            message = FaceMessage.LIBRARY_FULL
            return null
        }
        return if (commit(next.activate(face.id))) face.id else null
    }

    fun update(id: String, name: String?, customization: FaceCustomization) = commit(library.update(id, name, customization))
    fun toggleFavorite(id: String) = commit(library.toggleFavorite(id))
    fun remove(id: String) = commit(library.remove(id))
    fun activate(id: String) = commit(library.activate(id))
    fun returnToPrevious() = commit(library.returnToPrevious())

    private fun commit(next: FaceLibrary): Boolean {
        if (next == library) return true
        val stored = store.save(next)
        if (stored) {
            library = next
            message = null
        } else {
            message = FaceMessage.SAVE_FAILED
        }
        return stored
    }
}

/** Lower case without accents, so that "reloj" finds "Reló" and the other way round. */
fun fold(text: String): String =
    Normalizer.normalize(text, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").lowercase()

/** Every word of [query] has to appear in at least one of [texts]. An empty query matches everything. */
fun matchesQuery(query: String, vararg texts: String): Boolean {
    val words = fold(query).split(' ').filter { it.isNotEmpty() }
    if (words.isEmpty()) return true
    val haystack = texts.map(::fold)
    return words.all { word -> haystack.any { word in it } }
}

/** Angles in degrees clockwise from twelve o'clock. */
data class HandAngles(val hour: Float, val minute: Float, val second: Float)

fun handAngles(time: LocalTime): HandAngles {
    val seconds = time.second + time.nano / 1_000_000_000f
    val minutes = time.minute + seconds / 60f
    val hours = (time.hour % 12) + minutes / 60f
    return HandAngles(hours * 30f, minutes * 6f, seconds * 6f)
}

fun digitalHours(time: LocalTime): String = String.format(Locale.ROOT, "%02d", time.hour)
fun digitalMinutes(time: LocalTime): String = String.format(Locale.ROOT, "%02d", time.minute)
fun digitalTime(time: LocalTime): String = "${digitalHours(time)}:${digitalMinutes(time)}"
