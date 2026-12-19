package ua.olex.alerts

import ua.olex.family.FamilySearchField

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.RadioButton
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import kotlinx.coroutines.ensureActive
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import ua.olex.alerts.model.QueueId
import ua.olex.alerts.sources.AddressOption
import ua.olex.family.EntryIcon
import ua.olex.family.FamilyChip
import ua.olex.family.FamilyGroup
import ua.olex.family.FamilyRow
import ua.olex.family.Glyph
import ua.olex.family.GroupTitle
import ua.olex.family.PageScaffold
import ua.olex.family.RowPlace
import ua.olex.family.Symbol

/** The operator's address form, one question at a time. Every call can fail on a bad network; the page then says so and keeps what was typed. */
internal interface AddressLookup {
    suspend fun settlements(term: String): List<AddressOption>
    suspend fun streets(settlementId: String, term: String): List<AddressOption>
    suspend fun houses(streetId: String): List<String>
    suspend fun queues(streetId: String, house: String): List<QueueId>
}

internal object NoAddressLookup : AddressLookup {
    override suspend fun settlements(term: String): List<AddressOption> = emptyList()
    override suspend fun streets(settlementId: String, term: String): List<AddressOption> = emptyList()
    override suspend fun houses(streetId: String): List<String> = emptyList()
    override suspend fun queues(streetId: String, house: String): List<QueueId> = emptyList()
}

private data class AddressQuery(val townId: String?, val streetId: String?, val term: String, val house: String?)
private data class AddressResult(
    val places: List<AddressOption> = emptyList(),
    val houses: List<String> = emptyList(),
    val queues: List<QueueId>? = null,
)

/**
 * Where the subqueue is set: found from the address (the way the operator's own page does it), or picked from the list. A building
 * can sit on several subqueues; then the page asks which one is yours.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun QueuePage(current: QueueId?, lookup: AddressLookup, onPick: (QueueId) -> Unit, onList: () -> Unit, onBack: () -> Unit) {
    var town by rememberSaveable { mutableStateOf("") }
    var townId by rememberSaveable { mutableStateOf<String?>(null) }
    var street by rememberSaveable { mutableStateOf("") }
    var streetId by rememberSaveable { mutableStateOf<String?>(null) }
    var house by rememberSaveable { mutableStateOf("") }
    var houseChosen by rememberSaveable { mutableStateOf<String?>(null) }
    // Only the visible step owns a request. Typing a house number filters the existing list locally.
    val query = when {
        streetId != null -> AddressQuery(townId, streetId, "", houseChosen)
        townId != null -> street.trim().takeIf { it.length >= 2 }?.let { AddressQuery(townId, null, it, null) }
        else -> town.trim().takeIf { it.length >= 2 }?.let { AddressQuery(null, null, it, null) }
    }
    var attempt by remember(query) { androidx.compose.runtime.mutableIntStateOf(0) }
    var result by remember(query, attempt) { mutableStateOf<AddressResult?>(null) }
    var failed by remember(query, attempt) { mutableStateOf(false) }
    LaunchedEffect(query, attempt) {
        val q = query ?: return@LaunchedEffect
        val answer = try {
            if (q.streetId == null) delay(300)
            when {
                q.townId == null -> AddressResult(places = lookup.settlements(q.term))
                q.streetId == null -> AddressResult(places = lookup.streets(q.townId, q.term))
                q.house == null -> AddressResult(houses = lookup.houses(q.streetId))
                else -> AddressResult(queues = lookup.queues(q.streetId, q.house))
            }
        } catch (_: Exception) {
            ensureActive()
            failed = true
            return@LaunchedEffect
        }
        ensureActive()
        result = answer
        answer.queues?.singleOrNull()?.let { if (it != current) onPick(it) }
    }
    val options = result?.places.orEmpty().map { it.label to it.id }

    val focus = LocalFocusManager.current
    PageScaffold("Subqueue", onBack, modifier = Modifier.imePadding()) {
        if (current != null && townId == null) {
            FamilyRow(RowPlace.Alone, "Subqueue $current", "Currently selected")
        }
        GroupTitle("Find by address")
        Step("Town or village", town, { town = it; townId = null; street = ""; streetId = null; house = ""; houseChosen = null },
            townId?.let { town }, options) { label, id -> town = label; townId = id }
        if (townId != null) Step("Street", street, { street = it; streetId = null; house = ""; houseChosen = null },
            streetId?.let { street }, options) { label, id -> street = label; streetId = id }
        if (streetId != null && houseChosen == null) {
            FamilySearchField(house, { house = it }, "House number", ImeAction.Done)
            val matches = result?.houses.orEmpty().filter { it.startsWith(house.trim(), ignoreCase = true) }
            val shown = matches.take(24)
            if (shown.isEmpty() && result?.houses?.isNotEmpty() == true) {
                Text("No matching house number", style = MaterialTheme.typography.bodyMedium)
            }
            if (matches.size > shown.size) SearchHint("First 24 of ${matches.size}. Type a house number to narrow the list.")
            if (shown.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                shown.forEach { FamilyChip(it, false, { focus.clearFocus(); house = it; houseChosen = it }) }
            }
        }
        if (houseChosen != null) FamilyRow(RowPlace.Alone, "House $houseChosen", street, trailing = {
            IconButton(onClick = { houseChosen = null }, modifier = Modifier.semantics { contentDescription = "Change house" }) { Symbol(Glyph.CLOSE) }
        })
        result?.queues?.map(QueueId::toString)?.let { queues ->
            when {
                queues.isEmpty() -> FamilyRow(RowPlace.Alone, "No subqueue for this address", "Pick yours from the list")
                queues.size == 1 -> FamilyRow(RowPlace.Alone, "Subqueue ${queues.single()} is set", "From the operator for this address")
                else -> {
                    Text("This building has several subqueues. Choose yours.", style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        queues.forEach { q -> FamilyChip(q, q == current?.toString(), { QueueId.parse(q)?.let(onPick) }) }
                    }
                }
            }
        }
        when {
            failed -> {
                SearchHint("Could not reach Khmelnytskoblenergo.", error = true)
                ua.olex.family.FamilyButton("Retry", { attempt++ }, Modifier.fillMaxWidth(), glyph = Glyph.REFRESH)
            }
            query != null && result == null -> SearchHint("Searching")
            result != null && result?.queues == null && options.isEmpty() && result?.houses.orEmpty().isEmpty() ->
                SearchHint("No matches. Check the spelling or choose from the list.")
        }
        FamilyRow(RowPlace.Alone, "Choose from list", "All 12 subqueues", leading = { EntryIcon(Glyph.TUNE) },
            trailing = { EntryIcon(Glyph.CHEVRON_RIGHT) }, onClick = { focus.clearFocus(); onList() })
    }
}

/** One step of the address: a field with matches under it, or, once chosen, the answer as a row that can be taken back. */
@Composable
private fun Step(label: String, query: String, onQuery: (String) -> Unit, chosen: String?, matches: List<Pair<String, String>>, onChoose: (String, String) -> Unit) {
    if (chosen != null) {
        FamilyRow(RowPlace.Alone, chosen, label, trailing = {
            IconButton(onClick = { onQuery("") }, modifier = Modifier.semantics { contentDescription = "Change ${label.lowercase()}" }) { Symbol(Glyph.CLOSE) }
        })
        return
    }
    val focus = LocalFocusManager.current
    FamilySearchField(query, onQuery, label, ImeAction.Search, onSearch = { focus.clearFocus() })
    if (query.trim().length < 2) SearchHint("Enter at least 2 letters")
    if (matches.size > 8) SearchHint("Showing the first 8 matches. Keep typing to narrow the list.")
    FamilyGroup(null, matches.take(8).map { (text, id) -> { p: RowPlace -> FamilyRow(p, text, null, onClick = { focus.clearFocus(); onChoose(text, id) }) } })
}

@Composable
private fun SearchHint(text: String, error: Boolean = false) {
    val scheme = MaterialTheme.colorScheme
    Text(text, style = MaterialTheme.typography.bodyMedium, color = if (error) scheme.error else scheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp).semantics { liveRegion = LiveRegionMode.Polite })
}

/** The two variants of a group sit side by side. Selection stays open until Back, just like ChoicePage. */
@Composable
internal fun SubqueueList(current: QueueId?, onPick: (QueueId) -> Unit, onBack: () -> Unit) {
    val haptics = ua.olex.family.rememberHaptics()
    PageScaffold("Outage subqueue", onBack) {
        Text("Select the subqueue for your address.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        val density = androidx.compose.ui.platform.LocalDensity.current
        val width = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width / density.density
        val paired = width >= 304 + 52 * (density.fontScale - 1f).coerceAtLeast(0f)
        val groups = remember(paired) { QueueId.all.chunked(if (paired) 2 else 1) }
        Column(Modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(ua.olex.family.ROW_GAP_DP.dp)) {
            groups.forEachIndexed { i, pair ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pair.forEach { id ->
                        val chosen = id == current
                        Box(Modifier.weight(1f)) {
                            FamilyRow(RowPlace(i == 0, i == groups.lastIndex), id.toString(), null,
                                selected = chosen, leading = { RadioButton(chosen, onClick = null) }) {
                                if (!chosen) { haptics.tick(); onPick(id) }
                            }
                        }
                    }
                }
            }
        }
    }
}
