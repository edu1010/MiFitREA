package dev.mifitrea.ui.faces

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Memory-only store; [failWrites] simulates storage that rejects a change. */
class FakeFaceStore(var library: FaceLibrary = FaceLibrary()) : FaceLibraryStore {
    var failWrites = false
    override fun load(): FaceLibrary = library
    override fun save(library: FaceLibrary): Boolean {
        if (failWrites) return false
        this.library = library
        return true
    }
}

/** Invented faces only. Robolectric supplies org.json and SharedPreferences. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FaceModelTest {

    private val aurora = FaceCatalog.byId("aurora")!!
    private val orbit = FaceCatalog.byId("orbit")!!

    private fun custom(design: FaceDesign) = FaceCustomization.defaultFor(design)

    private fun library(count: Int): FaceLibrary {
        var lib = FaceLibrary()
        repeat(count) { lib = lib.add("aurora", "Cara $it", custom(aurora))!!.first }
        return lib
    }

    @Test
    fun catalogHasSixOriginalDesignsWithConsistentDefaults() {
        assertEquals(6, FaceCatalog.designs.size)
        assertEquals(FaceCatalog.designs.size, FaceCatalog.designs.map { it.id }.toSet().size)
        assertEquals(FaceStyle.entries.toSet(), FaceCatalog.designs.map { it.style }.toSet())
        FaceCatalog.designs.forEach { assertEquals(it.id, it.slots, it.complications.size) }
        assertEquals(FaceCategory.entries.toSet(), FaceCatalog.designs.map { it.category }.toSet())
        assertNull(FaceCatalog.byId("missing"))
    }

    @Test
    fun customizationAlwaysFitsTheSlotsOfItsDesign() {
        val long = FaceCustomization(FaceAccent.PINK, FaceBackdrop.NAVY, List(5) { Complication.STEPS })
        assertEquals(2, long.fitted(aurora).complications.size)
        val short = FaceCustomization(FaceAccent.PINK, FaceBackdrop.NAVY, listOf(Complication.DATE))
        assertEquals(listOf(Complication.DATE, Complication.NONE), short.fitted(aurora).complications)
        val changed = custom(aurora).withComplication(aurora, 1, Complication.CALORIES)
        assertEquals(Complication.CALORIES, changed.complications[1])
        assertEquals(custom(aurora), custom(aurora).withComplication(aurora, 7, Complication.CALORIES))
        assertEquals(Complication.NONE, Complication.DATE.next())
        assertEquals(Complication.STEPS, Complication.NONE.next())
    }

    @Test
    fun searchIgnoresCaseAndAccentsAndNeedsEveryWord() {
        assertTrue(matchesQuery("orbita", "Órbita"))
        assertTrue(matchesQuery("ÓRBITA", "orbita"))
        assertTrue(matchesQuery("orb ana", "Órbita", "Analógica"))
        assertFalse(matchesQuery("orb deporte", "Órbita", "Analógica"))
        assertTrue(matchesQuery("   ", "cualquiera"))
        assertFalse(matchesQuery("xyz", "Órbita"))
    }

    @Test
    fun designFilterCombinesCategoryAndText() {
        val names = mapOf("aurora" to "Aurora", "pulse" to "Pulse", "mono" to "Mono", "orbit" to "Orbit", "grid" to "Grid", "tide" to "Tide")
        val categories = FaceCategory.entries.associateWith { it.name.lowercase() }
        fun ids(category: FaceCategory?, query: String) =
            filterDesigns(FaceCatalog.designs, category, query, { names.getValue(it.id) }, { categories.getValue(it) }).map { it.id }

        assertEquals(6, ids(null, "").size)
        assertEquals(listOf("orbit", "grid"), ids(FaceCategory.ANALOG, ""))
        assertEquals(listOf("orbit"), ids(null, "orb"))
        assertEquals(listOf("orbit"), ids(FaceCategory.ANALOG, "orb"))
        assertTrue(ids(FaceCategory.SPORT, "orb").isEmpty())
        assertEquals(listOf("orbit", "grid"), ids(null, "analog"))
    }

    @Test
    fun handsFollowTheClockAndTwelveHoursWrap() {
        assertEquals(HandAngles(90f, 0f, 0f), handAngles(LocalTime.of(3, 0)))
        assertEquals(HandAngles(90f, 0f, 0f), handAngles(LocalTime.of(15, 0)))
        val half = handAngles(LocalTime.of(6, 30))
        assertEquals(195f, half.hour, 0.001f)
        assertEquals(180f, half.minute, 0.001f)
        val seconds = handAngles(LocalTime.of(0, 0, 30))
        assertEquals(180f, seconds.second, 0.001f)
        assertEquals(3f, seconds.minute, 0.001f)
        assertEquals("09:05", digitalTime(LocalTime.of(9, 5)))
    }

    @Test
    fun libraryAddsActivatesAndGoesBack() {
        val (one, first) = FaceLibrary().add("aurora", null, custom(aurora))!!
        val (two, second) = one.add("orbit", "Mi órbita", custom(orbit))!!
        assertEquals(listOf("f1", "f2"), two.faces.map { it.id })
        assertEquals(first.id, "f1")
        assertEquals(second.id, "f2")

        val a = two.activate("f1")
        assertEquals("f1", a.activeId)
        assertNull(a.previousId)
        val b = a.activate("f2")
        assertEquals("f2", b.activeId)
        assertEquals("f1", b.previousId)
        assertEquals(b, b.activate("f2"))
        assertEquals(b, b.activate("nope"))

        val back = b.returnToPrevious()
        assertEquals("f1", back.activeId)
        assertEquals("f2", back.previousId)
        assertEquals(a, a.returnToPrevious())
    }

    @Test
    fun removingFacesClearsTheReferencesToThem() {
        val lib = library(3).activate("f1").activate("f2")
        val noActive = lib.remove("f2")
        assertNull(noActive.activeId)
        assertEquals("f1", noActive.previousId)
        assertNull(noActive.active)
        val noPrevious = lib.remove("f1")
        assertNull(noPrevious.previousId)
        assertEquals("f2", noPrevious.activeId)
        assertEquals(listOf("f1", "f2").size, lib.remove("f3").faces.size)
        // Ids are not reused after a removal.
        assertEquals("f4", lib.remove("f3").add("aurora", null, custom(aurora))!!.second.id)
    }

    @Test
    fun libraryIsBoundedAndFavoritesComeFirst() {
        assertNull(library(MAX_FACES).add("aurora", null, custom(aurora)))
        assertTrue(library(MAX_FACES).isFull)
        val lib = library(3).toggleFavorite("f3")
        assertEquals(listOf("f3", "f1", "f2"), lib.ordered().map { it.id })
        assertEquals(listOf("f1", "f2", "f3"), lib.toggleFavorite("f3").ordered().map { it.id })
        val renamed = lib.update("f1", "Otro", custom(orbit).fitted(aurora))
        assertEquals("Otro", renamed.faces.first { it.id == "f1" }.name)
    }

    @Test
    fun namesAreTrimmedAndBounded() {
        assertNull(cleanName("   "))
        assertEquals("Hola", cleanName("  Hola "))
        assertEquals(MAX_NAME_LENGTH, cleanName("x".repeat(60))!!.length)
    }

    @Test
    fun codecRoundTripsEverything() {
        val lib = library(2)
            .update("f2", null, FaceCustomization(FaceAccent.LIME, FaceBackdrop.GRAPHITE, listOf(Complication.BATTERY, Complication.NONE)))
            .toggleFavorite("f1")
            .activate("f1")
            .activate("f2")
        assertEquals(lib, FaceLibraryCodec.decode(FaceLibraryCodec.encode(lib)))
    }

    @Test
    fun codecToleratesBrokenAndForeignData() {
        assertEquals(FaceLibrary(), FaceLibraryCodec.decode(null))
        assertEquals(FaceLibrary(), FaceLibraryCodec.decode(""))
        assertEquals(FaceLibrary(), FaceLibraryCodec.decode("{not json"))
        val text = """
            {"version":1,"serial":1,"active":"f9","previous":"f1","faces":[
              {"id":"f1","design":"aurora","name":null,"accent":"NOPE","backdrop":"NAVY","complications":["STEPS"],"favorite":true},
              {"id":"f1","design":"orbit"},
              {"id":"f5","design":"unknown"},
              {"id":"f7","design":"tide","name":"  Mar  ","complications":["HEART_RATE","BATTERY","DATE"]}
            ]}
        """.trimIndent()
        val lib = FaceLibraryCodec.decode(text)
        assertEquals(listOf("f1", "f7"), lib.faces.map { it.id })
        val first = lib.faces[0]
        assertEquals(FaceAccent.TEAL, first.customization.accent)
        assertEquals(FaceBackdrop.NAVY, first.customization.backdrop)
        assertEquals(listOf(Complication.STEPS, Complication.NONE), first.customization.complications)
        assertTrue(first.favorite)
        assertEquals("Mar", lib.faces[1].name)
        assertEquals(2, lib.faces[1].customization.complications.size)
        // Active points to a face that does not exist; previous is kept.
        assertNull(lib.activeId)
        assertEquals("f1", lib.previousId)
        // New ids never collide with the stored ones.
        assertEquals("f8", lib.add("aurora", null, custom(aurora))!!.second.id)
    }

    @Test
    fun stateOnlyShowsChangesThatWereStored() {
        val store = FakeFaceStore()
        val state = FaceLibraryState(store)
        val id = state.add("aurora", "Una", custom(aurora))
        assertEquals("f1", id)
        assertEquals("f1", state.library.activeId)
        assertEquals(state.library, store.library)

        store.failWrites = true
        assertNull(state.add("orbit", null, custom(orbit)))
        assertFalse(state.toggleFavorite("f1"))
        assertEquals(FaceMessage.SAVE_FAILED, state.message)
        assertEquals(1, state.library.faces.size)
        assertFalse(state.library.faces[0].favorite)

        store.failWrites = false
        assertTrue(state.toggleFavorite("f1"))
        assertNull(state.message)
        assertTrue(store.library.faces[0].favorite)
    }

    @Test
    fun aFullLibraryIsReportedAndNothingIsWritten() {
        val store = FakeFaceStore(library(MAX_FACES))
        val state = FaceLibraryState(store)
        assertNull(state.add("aurora", null, custom(aurora)))
        assertEquals(FaceMessage.LIBRARY_FULL, state.message)
        assertEquals(MAX_FACES, store.library.faces.size)
        state.dismissMessage()
        assertNull(state.message)
    }

    @Test
    fun sharedPreferencesKeepTheLibraryAcrossInstances() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val lib = library(2).activate("f2")
        assertTrue(SharedFaceLibraryStore(context).save(lib))
        assertEquals(lib, SharedFaceLibraryStore(context).load())
        assertNotNull(SharedFaceLibraryStore(context).load().active)
    }
}
