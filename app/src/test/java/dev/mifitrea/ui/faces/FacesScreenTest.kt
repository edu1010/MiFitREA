package dev.mifitrea.ui.faces

import android.content.ComponentName
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import dev.mifitrea.ui.theme.MiFitReaTheme
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val ES = "es-rES-w411dp-h3000dp"

/** Invented faces, a fixed clock and a memory store: no storage of the phone and no band. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = ES)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FacesScreenTest {
    private val host = object : ExternalResource() {
        override fun before() {
            val context = ApplicationProvider.getApplicationContext<Context>()
            shadowOf(context.packageManager)
                .addActivityIfNotPresent(ComponentName(context.packageName, ComponentActivity::class.java.name))
        }
    }
    private val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule val rules: RuleChain = RuleChain.outerRule(host).around(compose)

    private val clock = Clock.fixed(Instant.parse("2026-12-17T09:09:30Z"), ZoneOffset.UTC)
    private var backs = 0
    private val aurora = FaceCatalog.byId("aurora")!!
    private val orbit = FaceCatalog.byId("orbit")!!

    private fun show(store: FakeFaceStore = FakeFaceStore()): FakeFaceStore {
        compose.setContent {
            MiFitReaTheme { FacesScreen(onBack = { backs++ }, store = store, clock = clock, live = false) }
        }
        return store
    }

    private fun libraryOf(vararg faces: Triple<FaceDesign, String?, Boolean>): FaceLibrary {
        var lib = FaceLibrary()
        faces.forEach { (design, name, favorite) ->
            val (next, face) = lib.add(design.id, name, FaceCustomization.defaultFor(design))!!
            lib = if (favorite) next.toggleFavorite(face.id) else next
        }
        return lib
    }

    private fun tap(tag: String) = compose.onNodeWithTag(tag).performScrollTo().performClick()
    private fun exists(tag: String) = compose.onNodeWithTag(tag).assertExists()
    private fun absent(tag: String) = compose.onNodeWithTag(tag).assertDoesNotExist()

    @Test
    fun localModeIsAlwaysSaidAndThereIsNoApplyAction() {
        show(FakeFaceStore(libraryOf(Triple(aurora, null, false)).activate("f1")))
        compose.onNodeWithTag("faces_local_note").assertIsDisplayed()
        compose.onNode(hasText("Modo local", substring = true)).assertIsDisplayed()
        compose.onNode(hasText("No se envía nada a la pulsera", substring = true)).assertIsDisplayed()
        compose.onAllNodes(hasText("Aplicar", substring = true, ignoreCase = true)).assertCountEquals(0)
        tap("faces_tab_library")
        compose.onAllNodes(hasText("Aplicar", substring = true, ignoreCase = true)).assertCountEquals(0)
        tap("faces_edit_f1")
        compose.onAllNodes(hasText("Aplicar", substring = true, ignoreCase = true)).assertCountEquals(0)
        compose.onAllNodes(hasText("Enviar", substring = true, ignoreCase = true)).assertCountEquals(0)
        exists("faces_local_note")
    }

    @Test
    fun catalogListsTheSixDesignsAndTheRealTimeIsDescribed() {
        show()
        FaceCatalog.designs.forEach { exists("faces_design_${it.id}") }
        compose.onNode(hasText("6 esferas")).assertIsDisplayed()
        // Every preview says the time of the clock, and that the values are examples.
        val described = compose.onAllNodes(hasContentDescription("09:09", substring = true)).fetchSemanticsNodes()
        assertEquals(6, described.size)
        compose.onAllNodes(hasContentDescription("son ejemplos", substring = true)).assertCountEquals(6)
    }

    @Test
    fun searchFoldsAccentsAndFiltersByCategory() {
        show()
        compose.onNodeWithTag("faces_search").performTextInput("orbita")
        exists("faces_design_orbit")
        absent("faces_design_aurora")
        compose.onNode(hasText("1 esfera")).assertIsDisplayed()

        compose.onNodeWithTag("faces_search").performTextInput("zzz")
        exists("faces_empty")
        absent("faces_design_orbit")
    }

    @Test
    fun categoryChipsFilterAndCanBeCleared() {
        show()
        tap("faces_filter_ANALOG")
        compose.onNodeWithTag("faces_filter_ANALOG").assertIsSelected()
        exists("faces_design_orbit")
        exists("faces_design_grid")
        absent("faces_design_tide")
        tap("faces_filter_SPORT")
        exists("faces_design_pulse")
        absent("faces_design_orbit")
        tap("faces_filter_ALL")
        FaceCatalog.designs.forEach { exists("faces_design_${it.id}") }
    }

    @Test
    fun customizingAndSavingStoresTheFaceAndMakesItTheActivePreview() {
        val store = show()
        tap("faces_design_aurora")
        exists("faces_editor_preview")
        absent("faces_design_orbit")

        tap("faces_accent_CORAL")
        compose.onNodeWithTag("faces_accent_CORAL").assertIsSelected()
        tap("faces_backdrop_NAVY")
        compose.onNode(hasText("Hueco 1: Pasos")).assertIsDisplayed()
        tap("faces_slot_0")
        compose.onNode(hasText("Hueco 1: Pulso")).assertIsDisplayed()
        compose.onNodeWithTag("faces_name").performTextInput("Mi aurora")
        tap("faces_save")

        // Back on the library with the new face, shown as the active preview.
        exists("faces_saved_f1")
        compose.onNodeWithTag("faces_active_name").assertIsDisplayed()
        assertTrue(compose.onAllNodes(hasText("Mi aurora"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())
        val saved = store.library.faces.single()
        assertEquals("Mi aurora", saved.name)
        assertEquals(FaceAccent.CORAL, saved.customization.accent)
        assertEquals(FaceBackdrop.NAVY, saved.customization.backdrop)
        assertEquals(listOf(Complication.HEART_RATE, Complication.DATE), saved.customization.complications)
        assertEquals("f1", store.library.activeId)
    }

    @Test
    fun resetRestoresTheDesignDefaults() {
        show()
        tap("faces_design_pulse")
        tap("faces_accent_LIME")
        tap("faces_slot_2")
        tap("faces_reset")
        compose.onNodeWithTag("faces_accent_CORAL").assertIsSelected()
        compose.onNode(hasText("Hueco 3: Calorías")).assertIsDisplayed()
    }

    @Test
    fun theSavedLibraryReturnsOnANewScreenWithFavoritesFirst() {
        show(FakeFaceStore(libraryOf(Triple(aurora, "Primera", false), Triple(orbit, "Segunda", true))))
        tap("faces_tab_library")
        compose.onNode(hasText("Mis esferas (2)")).assertIsDisplayed()
        val first = compose.onNodeWithTag("faces_saved_f1").getUnclippedBoundsInRoot()
        val second = compose.onNodeWithTag("faces_saved_f2").getUnclippedBoundsInRoot()
        assertTrue("favorite first", second.top < first.top)
    }

    @Test
    fun favoritesAreStoredAndCanBeFiltered() {
        val store = show(FakeFaceStore(libraryOf(Triple(aurora, "Primera", false), Triple(orbit, "Segunda", false))))
        tap("faces_tab_library")
        tap("faces_fav_f2")
        assertTrue(store.library.faces.first { it.id == "f2" }.favorite)
        tap("faces_filter_favorites")
        exists("faces_saved_f2")
        absent("faces_saved_f1")
        tap("faces_filter_favorites")
        exists("faces_saved_f1")
    }

    @Test
    fun anEmptyLibraryExplainsItself() {
        show()
        tap("faces_tab_library")
        exists("faces_library_empty")
        compose.onNode(hasText("Mis esferas (0)")).assertIsDisplayed()
    }

    @Test
    fun theLibraryHasItsOwnSearchAndFilters() {
        show(FakeFaceStore(libraryOf(Triple(aurora, "Playa", false), Triple(orbit, null, false))))
        tap("faces_tab_library")
        compose.onNode(hasText("2 esferas")).assertIsDisplayed()
        compose.onNodeWithTag("faces_search").performTextInput("playa")
        exists("faces_saved_f1")
        absent("faces_saved_f2")
        compose.onNodeWithTag("faces_search").performTextInput("xx")
        exists("faces_empty")
    }

    @Test
    fun previewSwitchesTheActiveFaceAndReturnGoesBack() {
        val store = show(FakeFaceStore(libraryOf(Triple(aurora, "Primera", false), Triple(orbit, "Segunda", false)).activate("f1")))
        compose.onNodeWithTag("faces_return").assertIsNotEnabled()
        tap("faces_tab_library")
        compose.onNodeWithTag("faces_preview_f1").assertIsNotEnabled()
        tap("faces_preview_f2")
        assertEquals("f2", store.library.activeId)
        assertEquals("f1", store.library.previousId)
        compose.onNodeWithTag("faces_return").assertIsEnabled()
        compose.onNode(hasText("Volver a la vista previa anterior: Primera")).assertExists()
        tap("faces_return")
        assertEquals("f1", store.library.activeId)
        assertEquals("f2", store.library.previousId)
    }

    @Test
    fun deletingAsksFirstAndNothingChangesOnCancel() {
        val store = show(FakeFaceStore(libraryOf(Triple(aurora, "Primera", false), Triple(orbit, "Segunda", false))))
        tap("faces_tab_library")
        tap("faces_delete_f1")
        compose.onNode(hasText("¿Eliminar esta esfera?")).assertIsDisplayed()
        compose.onNodeWithTag("faces_delete_cancel").performClick()
        assertEquals(2, store.library.faces.size)
        exists("faces_saved_f1")

        tap("faces_delete_f1")
        compose.onNodeWithTag("faces_delete_confirm").performClick()
        absent("faces_saved_f1")
        assertEquals(listOf("f2"), store.library.faces.map { it.id })
    }

    @Test
    fun editingASavedFaceUpdatesItInPlace() {
        val store = show(FakeFaceStore(libraryOf(Triple(orbit, "Segunda", false))))
        tap("faces_tab_library")
        tap("faces_edit_f1")
        compose.onNode(hasText("Guardar cambios")).assertIsDisplayed()
        tap("faces_accent_PINK")
        tap("faces_save")
        val face = store.library.faces.single()
        assertEquals("f1", face.id)
        assertEquals(FaceAccent.PINK, face.customization.accent)
        assertEquals("Segunda", face.name)
        exists("faces_saved_f1")
    }

    @Test
    fun backLeavesTheEditorFirstAndThenTheScreen() {
        show()
        tap("faces_design_grid")
        exists("faces_save")
        tap("faces_back")
        absent("faces_save")
        exists("faces_design_grid")
        assertEquals(0, backs)

        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
        assertEquals(1, backs)
        tap("faces_back")
        assertEquals(2, backs)
    }

    @Test
    fun discardingTheEditorSavesNothing() {
        val store = show()
        tap("faces_design_mono")
        tap("faces_accent_PINK")
        tap("faces_discard")
        absent("faces_save")
        assertTrue(store.library.faces.isEmpty())
    }

    @Test
    fun aRejectedWriteKeepsTheEditorAndSaysSo() {
        val store = FakeFaceStore().also { it.failWrites = true }
        show(store)
        tap("faces_design_tide")
        tap("faces_save")
        compose.onNodeWithTag("faces_message").assertIsDisplayed()
        compose.onNode(hasText("No se pudo guardar el cambio", substring = true)).assertIsDisplayed()
        exists("faces_save")
        assertTrue(store.library.faces.isEmpty())

        store.failWrites = false
        tap("faces_save")
        exists("faces_saved_f1")
        absent("faces_message")
    }

    @Test
    fun aFullLibraryRefusesAnotherFaceWithoutWriting() {
        var lib = FaceLibrary()
        repeat(MAX_FACES) { lib = lib.add("aurora", null, FaceCustomization.defaultFor(aurora))!!.first }
        val store = show(FakeFaceStore(lib))
        tap("faces_design_orbit")
        tap("faces_save")
        compose.onNode(hasText("Tu biblioteca está llena", substring = true)).assertIsDisplayed()
        assertEquals(MAX_FACES, store.library.faces.size)
    }
}
