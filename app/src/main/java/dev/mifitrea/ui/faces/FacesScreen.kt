package dev.mifitrea.ui.faces

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import dev.mifitrea.R
import java.time.Clock
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay

private const val PAGE_CATALOG = "catalog"
private const val PAGE_LIBRARY = "library"
private const val PAGE_EDITOR = "editor"

/**
 * Own watch faces, drawn and stored on this phone. Nothing here is sent to the band and nothing is applied to
 * it: the active preview is only what this app shows. Complication values are examples.
 *
 * Back leaves the editor first, then calls [onBack]. [live] keeps the clock ticking; tests switch it off.
 */
@Composable
fun FacesScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    store: FaceLibraryStore = rememberFaceLibraryStore(),
    clock: Clock = Clock.systemDefaultZone(),
    live: Boolean = true,
) {
    val state = remember(store) { FaceLibraryState(store) }
    val library = state.library
    var now by remember(clock) { mutableStateOf(LocalDateTime.now(clock)) }
    if (live) {
        val owner = LocalLifecycleOwner.current
        LaunchedEffect(clock, owner) {
            owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) {
                    now = LocalDateTime.now(clock)
                    delay(1000L - now.nano / 1_000_000L)
                }
            }
        }
    }

    var page by rememberSaveable { mutableStateOf(PAGE_CATALOG) }
    var returnPage by rememberSaveable { mutableStateOf(PAGE_CATALOG) }
    var designId by rememberSaveable { mutableStateOf("") }
    var editingId by rememberSaveable { mutableStateOf("") }
    var accent by rememberSaveable { mutableStateOf(FaceAccent.TEAL.name) }
    var backdrop by rememberSaveable { mutableStateOf(FaceBackdrop.BLACK.name) }
    var comps by rememberSaveable { mutableStateOf("") }
    var draftName by rememberSaveable { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf("") }
    var categoryName by rememberSaveable { mutableStateOf("") }
    var favoritesOnly by rememberSaveable { mutableStateOf(false) }
    var deleteId by rememberSaveable { mutableStateOf("") }

    val editorDesign = FaceCatalog.byId(designId)
    val inEditor = page == PAGE_EDITOR && editorDesign != null
    val category = FaceCategory.entries.firstOrNull { it.name == categoryName }
    val texts = rememberFaceTexts(now)

    fun draft(design: FaceDesign) = FaceCustomization(
        accent = FaceAccent.entries.firstOrNull { it.name == accent } ?: design.accent,
        backdrop = FaceBackdrop.entries.firstOrNull { it.name == backdrop } ?: design.backdrop,
        complications = comps.split(',').filter { it.isNotEmpty() }
            .map { n -> Complication.entries.firstOrNull { it.name == n } ?: Complication.NONE },
    ).fitted(design)

    fun open(design: FaceDesign, custom: FaceCustomization, name: String?, saved: String, from: String) {
        designId = design.id
        editingId = saved
        accent = custom.accent.name
        backdrop = custom.backdrop.name
        comps = custom.fitted(design).complications.joinToString(",") { it.name }
        draftName = name.orEmpty()
        returnPage = from
        page = PAGE_EDITOR
        state.dismissMessage()
    }

    fun close() {
        page = returnPage
        state.dismissMessage()
    }

    val back: () -> Unit = { if (inEditor) close() else onBack() }
    BackHandler(onBack = back)

    Surface(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Header(back)
            state.message?.let { Message(it) }

            if (inEditor && editorDesign != null) {
                Editor(
                    design = editorDesign,
                    custom = draft(editorDesign),
                    name = draftName,
                    editing = editingId.isNotEmpty(),
                    now = now,
                    texts = texts,
                    onName = { draftName = it.take(MAX_NAME_LENGTH) },
                    onAccent = { accent = it.name },
                    onBackdrop = { backdrop = it.name },
                    onSlot = { slot ->
                        val current = draft(editorDesign)
                        val next = current.complications[slot].next()
                        comps = current.withComplication(editorDesign, slot, next).complications.joinToString(",") { it.name }
                    },
                    onReset = {
                        val defaults = FaceCustomization.defaultFor(editorDesign)
                        accent = defaults.accent.name
                        backdrop = defaults.backdrop.name
                        comps = defaults.complications.joinToString(",") { it.name }
                    },
                    onSave = {
                        val custom = draft(editorDesign)
                        val name = cleanName(draftName)
                        val ok = if (editingId.isNotEmpty()) {
                            state.update(editingId, name, custom)
                        } else {
                            state.add(editorDesign.id, name, custom) != null
                        }
                        if (ok) {
                            page = PAGE_LIBRARY
                        }
                    },
                    onDiscard = ::close,
                )
            } else {
                ActivePreview(library, now, texts, onReturn = { state.returnToPrevious() })
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = page != PAGE_LIBRARY,
                        onClick = { page = PAGE_CATALOG },
                        label = { Text(stringResource(R.string.faces_tab_catalog)) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("faces_tab_catalog"),
                    )
                    FilterChip(
                        selected = page == PAGE_LIBRARY,
                        onClick = { page = PAGE_LIBRARY },
                        label = { Text(stringResource(R.string.faces_tab_library, library.faces.size)) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("faces_tab_library"),
                    )
                }
                Filters(
                    query = query,
                    onQuery = { query = it },
                    category = category,
                    onCategory = { categoryName = it?.name.orEmpty() },
                    favoritesOnly = favoritesOnly,
                    onFavorites = if (page == PAGE_LIBRARY) ({ favoritesOnly = it }) else null,
                )
                if (page == PAGE_LIBRARY) {
                    Library(
                        library = library,
                        category = category,
                        query = query,
                        favoritesOnly = favoritesOnly,
                        now = now,
                        texts = texts,
                        onFavorite = { state.toggleFavorite(it) },
                        onPreview = { state.activate(it) },
                        onEdit = { face ->
                            FaceCatalog.byId(face.designId)?.let { open(it, face.customization, face.name, face.id, PAGE_LIBRARY) }
                        },
                        onDelete = { deleteId = it },
                    )
                } else {
                    Catalog(
                        category = category,
                        query = query,
                        now = now,
                        texts = texts,
                        onSelect = { open(it, FaceCustomization.defaultFor(it), null, "", PAGE_CATALOG) },
                    )
                }
            }
        }
    }

    val doomed = library.faces.firstOrNull { it.id == deleteId }
    if (doomed != null) {
        val name = faceName(doomed)
        AlertDialog(
            onDismissRequest = { deleteId = "" },
            title = { Text(stringResource(R.string.faces_delete_title)) },
            text = { Text(stringResource(R.string.faces_delete_text, name)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        state.remove(doomed.id)
                        deleteId = ""
                    },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("faces_delete_confirm"),
                ) { Text(stringResource(R.string.faces_delete_confirm)) }
            },
            dismissButton = {
                TextButton(onClick = { deleteId = "" }, modifier = Modifier.heightIn(min = 48.dp).testTag("faces_delete_cancel")) {
                    Text(stringResource(R.string.faces_cancel))
                }
            },
        )
    }
}

@Composable
private fun rememberFaceLibraryStore(): FaceLibraryStore {
    val app = LocalContext.current.applicationContext
    return remember(app) { SharedFaceLibraryStore(app) }
}

/** Labels and example values for the complications, and the date from the clock. */
@Composable
private fun rememberFaceTexts(now: LocalDateTime): FaceTexts {
    val locale = LocalConfiguration.current.locales[0]
    val labels = Complication.entries.associateWith { stringResource(it.labelRes) }
    val values = Complication.entries.associateWith { c ->
        if (c == Complication.DATE) DateTimeFormatter.ofPattern("EEE d", locale).format(now)
        else c.sampleRes?.let { stringResource(it) }.orEmpty()
    }
    return FaceTexts(labels, values)
}

@Composable
private fun faceName(face: SavedFace): String =
    face.name ?: FaceCatalog.byId(face.designId)?.let { stringResource(it.nameRes) }.orEmpty()

@Composable
private fun Header(onBack: () -> Unit) {
    TextButton(onBack, Modifier.heightIn(min = 48.dp).testTag("faces_back")) {
        Text(stringResource(R.string.faces_back))
    }
    Text(
        stringResource(R.string.faces_title),
        style = MaterialTheme.typography.headlineMedium,
        modifier = Modifier.semantics { heading() },
    )
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = Modifier.fillMaxWidth().testTag("faces_local_note"),
    ) {
        Text(
            stringResource(R.string.faces_local_note),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(16.dp),
        )
    }
}

@Composable
private fun Message(message: FaceMessage) {
    Text(
        stringResource(if (message == FaceMessage.SAVE_FAILED) R.string.faces_save_failed else R.string.faces_library_full),
        color = MaterialTheme.colorScheme.error,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("faces_message"),
    )
}

@Composable
private fun previewDescription(design: FaceDesign, name: String, now: LocalDateTime): String =
    stringResource(R.string.faces_preview_description, name, digitalTime(now.toLocalTime()))

@Composable
private fun ActivePreview(library: FaceLibrary, now: LocalDateTime, texts: FaceTexts, onReturn: () -> Unit) {
    Surface(
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth().testTag("faces_active"),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.faces_active_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.semantics { heading() },
            )
            val active = library.active
            val design = FaceCatalog.byId(active?.designId)
            if (active == null || design == null) {
                Text(stringResource(R.string.faces_active_none))
            } else {
                val name = faceName(active)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    FacePreview(
                        design, active.customization, now, texts,
                        previewDescription(design, name, now), Modifier.width(96.dp),
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.testTag("faces_active_name"))
                        Text(stringResource(R.string.faces_active_caption), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            OutlinedButton(
                onClick = onReturn,
                enabled = library.previous != null,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("faces_return"),
            ) {
                val previous = library.previous
                Text(
                    if (previous == null) stringResource(R.string.faces_return_none)
                    else stringResource(R.string.faces_return, faceName(previous)),
                )
            }
        }
    }
}

@Composable
private fun Filters(
    query: String,
    onQuery: (String) -> Unit,
    category: FaceCategory?,
    onCategory: (FaceCategory?) -> Unit,
    favoritesOnly: Boolean,
    onFavorites: ((Boolean) -> Unit)?,
) {
    OutlinedTextField(
        value = query,
        onValueChange = onQuery,
        label = { Text(stringResource(R.string.faces_search)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().testTag("faces_search"),
    )
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(
            selected = category == null,
            onClick = { onCategory(null) },
            label = { Text(stringResource(R.string.faces_category_all)) },
            modifier = Modifier.heightIn(min = 48.dp).testTag("faces_filter_ALL"),
        )
        FaceCategory.entries.forEach { c ->
            FilterChip(
                selected = category == c,
                onClick = { onCategory(c) },
                label = { Text(stringResource(c.labelRes)) },
                modifier = Modifier.heightIn(min = 48.dp).testTag("faces_filter_${c.name}"),
            )
        }
        if (onFavorites != null) {
            FilterChip(
                selected = favoritesOnly,
                onClick = { onFavorites(!favoritesOnly) },
                label = { Text(stringResource(R.string.faces_filter_favorites)) },
                modifier = Modifier.heightIn(min = 48.dp).testTag("faces_filter_favorites"),
            )
        }
    }
}

/** Designs that pass the category and the search text, in catalog order. */
internal fun filterDesigns(
    designs: List<FaceDesign>,
    category: FaceCategory?,
    query: String,
    nameOf: (FaceDesign) -> String,
    categoryName: (FaceCategory) -> String,
): List<FaceDesign> = designs.filter { d ->
    (category == null || d.category == category) && matchesQuery(query, nameOf(d), categoryName(d.category))
}

@Composable
private fun Catalog(
    category: FaceCategory?,
    query: String,
    now: LocalDateTime,
    texts: FaceTexts,
    onSelect: (FaceDesign) -> Unit,
) {
    val names = FaceCatalog.designs.associateWith { stringResource(it.nameRes) }
    val categories = FaceCategory.entries.associateWith { stringResource(it.labelRes) }
    val shown = filterDesigns(FaceCatalog.designs, category, query, { names.getValue(it) }, { categories.getValue(it) })
    ResultCount(shown.size)
    if (shown.isEmpty()) Text(stringResource(R.string.faces_no_match), Modifier.testTag("faces_empty"))
    shown.forEach { design ->
        val name = names.getValue(design)
        Surface(
            onClick = { onSelect(design) },
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.fillMaxWidth().testTag("faces_design_${design.id}"),
        ) {
            Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                FacePreview(
                    design, FaceCustomization.defaultFor(design), now, texts,
                    previewDescription(design, name, now), Modifier.width(84.dp),
                )
                Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.weight(1f)) {
                    Text(name, style = MaterialTheme.typography.titleMedium)
                    Text(categories.getValue(design.category), style = MaterialTheme.typography.labelLarge)
                    Text(stringResource(design.descriptionRes), style = MaterialTheme.typography.bodyMedium)
                    Text(
                        stringResource(R.string.faces_customize),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
}

@Composable
private fun ResultCount(count: Int) {
    Text(
        pluralStringResource(R.plurals.faces_result_count, count, count),
        style = MaterialTheme.typography.labelLarge,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
private fun Library(
    library: FaceLibrary,
    category: FaceCategory?,
    query: String,
    favoritesOnly: Boolean,
    now: LocalDateTime,
    texts: FaceTexts,
    onFavorite: (String) -> Unit,
    onPreview: (String) -> Unit,
    onEdit: (SavedFace) -> Unit,
    onDelete: (String) -> Unit,
) {
    if (library.faces.isEmpty()) {
        Text(stringResource(R.string.faces_library_empty), Modifier.testTag("faces_library_empty"))
        return
    }
    val designNames = FaceCatalog.designs.associate { it.id to stringResource(it.nameRes) }
    val categories = FaceCategory.entries.associateWith { stringResource(it.labelRes) }
    val shown = library.ordered().filter { face ->
        val design = FaceCatalog.byId(face.designId) ?: return@filter false
        (category == null || design.category == category) &&
            (!favoritesOnly || face.favorite) &&
            matchesQuery(query, face.name.orEmpty(), designNames.getValue(design.id), categories.getValue(design.category))
    }
    ResultCount(shown.size)
    if (shown.isEmpty()) Text(stringResource(R.string.faces_no_match), Modifier.testTag("faces_empty"))
    shown.forEach { face ->
        val design = FaceCatalog.byId(face.designId) ?: return@forEach
        val name = faceName(face)
        val isActive = face.id == library.activeId
        Surface(
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainer,
            modifier = Modifier.fillMaxWidth().testTag("faces_saved_${face.id}"),
        ) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    FacePreview(
                        design, face.customization, now, texts,
                        previewDescription(design, name, now), Modifier.width(84.dp),
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.weight(1f)) {
                        Text(name, style = MaterialTheme.typography.titleMedium)
                        Text(
                            stringResource(R.string.faces_saved_from, designNames.getValue(design.id), categories.getValue(design.category)),
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        if (isActive) {
                            Text(
                                stringResource(R.string.faces_is_active),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    FilterChip(
                        selected = face.favorite,
                        onClick = { onFavorite(face.id) },
                        label = {
                            Text(stringResource(if (face.favorite) R.string.faces_favorite_on else R.string.faces_favorite_off))
                        },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("faces_fav_${face.id}"),
                    )
                    FilledTonalButton(
                        onClick = { onPreview(face.id) },
                        enabled = !isActive,
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("faces_preview_${face.id}"),
                    ) {
                        Text(stringResource(if (isActive) R.string.faces_is_active else R.string.faces_preview))
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { onEdit(face) },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("faces_edit_${face.id}"),
                    ) { Text(stringResource(R.string.faces_edit)) }
                    OutlinedButton(
                        onClick = { onDelete(face.id) },
                        modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("faces_delete_${face.id}"),
                    ) { Text(stringResource(R.string.faces_delete)) }
                }
            }
        }
    }
}

@Composable
private fun Editor(
    design: FaceDesign,
    custom: FaceCustomization,
    name: String,
    editing: Boolean,
    now: LocalDateTime,
    texts: FaceTexts,
    onName: (String) -> Unit,
    onAccent: (FaceAccent) -> Unit,
    onBackdrop: (FaceBackdrop) -> Unit,
    onSlot: (Int) -> Unit,
    onReset: () -> Unit,
    onSave: () -> Unit,
    onDiscard: () -> Unit,
) {
    val designName = stringResource(design.nameRes)
    Text(
        stringResource(R.string.faces_editor_title, designName),
        style = MaterialTheme.typography.titleLarge,
        modifier = Modifier.semantics { heading() },
    )
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        FacePreview(
            design, custom, now, texts,
            previewDescription(design, cleanName(name) ?: designName, now), Modifier.width(180.dp).testTag("faces_editor_preview"),
        )
    }
    Text(stringResource(R.string.faces_editor_caption), style = MaterialTheme.typography.bodyMedium)

    OutlinedTextField(
        value = name,
        onValueChange = onName,
        label = { Text(stringResource(R.string.faces_name)) },
        supportingText = { Text(stringResource(R.string.faces_name_hint, MAX_NAME_LENGTH)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth().testTag("faces_name"),
    )

    SectionTitle(R.string.faces_accent)
    Swatches(FaceAccent.entries, custom.accent, { Color(it.argb) }, { stringResource(it.labelRes) }, { "faces_accent_${it.name}" }, onAccent)
    SectionTitle(R.string.faces_backdrop)
    Swatches(FaceBackdrop.entries, custom.backdrop, { Color(it.argb) }, { stringResource(it.labelRes) }, { "faces_backdrop_${it.name}" }, onBackdrop)

    if (design.slots > 0) {
        SectionTitle(R.string.faces_complications)
        Text(stringResource(R.string.faces_complications_hint), style = MaterialTheme.typography.bodyMedium)
        custom.complications.forEachIndexed { index, c ->
            val label = stringResource(c.labelRes)
            FilledTonalButton(
                onClick = { onSlot(index) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("faces_slot_$index"),
            ) {
                Text(stringResource(R.string.faces_slot, index + 1, label))
            }
        }
    }

    OutlinedButton(onReset, Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("faces_reset")) {
        Text(stringResource(R.string.faces_reset))
    }
    Button(onSave, Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("faces_save")) {
        Text(stringResource(if (editing) R.string.faces_save_changes else R.string.faces_save_new))
    }
    TextButton(onDiscard, Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("faces_discard")) {
        Text(stringResource(R.string.faces_cancel))
    }
}

@Composable
private fun SectionTitle(text: Int) {
    Text(stringResource(text), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
}

/** Round color choices, four to a row so that each stays at least 48 dp wide on a narrow phone. */
@Composable
private fun <T> Swatches(
    options: List<T>,
    selected: T,
    color: (T) -> Color,
    label: @Composable (T) -> String,
    tag: (T) -> String,
    onSelect: (T) -> Unit,
) {
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        options.chunked(4).forEach { row ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { option ->
                    val isSelected = option == selected
                    val name = label(option)
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 56.dp)
                            .testTag(tag(option))
                            .selectable(selected = isSelected, role = Role.RadioButton) { onSelect(option) }
                            .semantics { contentDescription = name },
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(color(option))
                                // The chosen color gets a ring, so the choice never depends on color alone.
                                .border(
                                    if (isSelected) 4.dp else 1.dp,
                                    if (isSelected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline,
                                    CircleShape,
                                ),
                        )
                    }
                }
                // Keep the columns of a short last row the same width.
                repeat(4 - row.size) { Box(Modifier.weight(1f)) }
            }
        }
    }
}
