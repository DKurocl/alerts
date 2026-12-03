package ua.olex.alerts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.Surface
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.toShape
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import ua.olex.family.Surfaces
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
    var found by rememberSaveable { mutableStateOf<List<String>?>(null) }
    var failed by rememberSaveable { mutableStateOf(false) }

    var towns by androidx.compose.runtime.remember { mutableStateOf(emptyList<AddressOption>()) }
    var streets by androidx.compose.runtime.remember { mutableStateOf(emptyList<AddressOption>()) }
    var houses by androidx.compose.runtime.remember { mutableStateOf(emptyList<String>()) }

    LaunchedEffect(town, townId) {
        if (townId != null || town.trim().length < 2) { towns = emptyList(); return@LaunchedEffect }
        delay(300)
        runCatching { lookup.settlements(town) }.onSuccess { towns = it; failed = false }.onFailure { failed = true }
    }
    LaunchedEffect(street, townId, streetId) {
        val parent = townId
        if (parent == null || streetId != null || street.trim().length < 2) { streets = emptyList(); return@LaunchedEffect }
        delay(300)
        runCatching { lookup.streets(parent, street) }.onSuccess { streets = it; failed = false }.onFailure { failed = true }
    }
    LaunchedEffect(streetId) {
        val id = streetId
        if (id == null) { houses = emptyList(); return@LaunchedEffect }
        runCatching { lookup.houses(id) }.onSuccess { houses = it; failed = false }.onFailure { failed = true }
    }
    LaunchedEffect(streetId, houseChosen) {
        val id = streetId; val number = houseChosen
        if (id == null || number == null) { found = null; return@LaunchedEffect }
        runCatching { lookup.queues(id, number) }.onSuccess { list ->
            failed = false
            found = list.map(QueueId::toString)
            if (list.size == 1) onPick(list.single())
        }.onFailure { failed = true }
    }

    PageScaffold("Subqueue", onBack) {
        if (current != null) {
            val card = powerColors(PowerMode.OFF)
            Surface(color = card.paper, contentColor = card.ink, shape = RoundedCornerShape(32.dp), modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Box(Modifier.size(56.dp).background(card.accent, MaterialShapes.Cookie9Sided.toShape()), contentAlignment = Alignment.Center) {
                        Symbol(Glyph.BOLT, size = 28.dp, color = card.onAccent, filled = true)
                    }
                    Column {
                        Text("Subqueue $current", style = MaterialTheme.typography.titleLarge)
                        Text("Find your address to check it", style = MaterialTheme.typography.bodyMedium, color = card.ink.copy(alpha = 0.9f))
                    }
                }
            }
        }
        Step("Town or village", town, { town = it; townId = null; street = ""; streetId = null; house = ""; houseChosen = null; found = null },
            townId?.let { town }, towns.map { it.label to it.id }) { label, id -> town = label; townId = id }
        if (townId != null) Step("Street", street, { street = it; streetId = null; house = ""; houseChosen = null; found = null },
            streetId?.let { street }, streets.map { it.label to it.id }) { label, id -> street = label; streetId = id }
        if (streetId != null && houseChosen == null) {
            PillField(house, { house = it }, "House number", ImeAction.Done)
            val shown = houses.filter { it.startsWith(house.trim(), ignoreCase = true) }.take(24)
            if (shown.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                shown.forEach { FamilyChip(it, false, { house = it; houseChosen = it }) }
            }
        }
        if (houseChosen != null) FamilyRow(RowPlace.Alone, "House $houseChosen", street, trailing = {
            IconButton(onClick = { houseChosen = null; found = null }, modifier = Modifier.semantics { contentDescription = "Change house" }) { Symbol(Glyph.CLOSE) }
        })
        found?.let { queues ->
            when {
                queues.isEmpty() -> FamilyRow(RowPlace.Alone, "No subqueue for this address", "Pick yours from the list")
                queues.size == 1 -> FamilyRow(RowPlace.Alone, "Subqueue ${queues.single()} is set", "From the operator for this address", leading = { EntryIcon(Glyph.CHECK_CIRCLE) })
                else -> {
                    Text("This building has several subqueues. Choose yours.", style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        queues.forEach { q -> FamilyChip(q, q == current?.toString(), { QueueId.parse(q)?.let(onPick) }) }
                    }
                }
            }
        }
        if (failed) Text("Could not reach Khmelnytskoblenergo. Check the connection and try again.", style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 4.dp))
        FamilyGroup(null, listOf { p: RowPlace -> FamilyRow(p, "Choose from the list", "All twelve subqueues", leading = { EntryIcon(Glyph.TUNE) }, onClick = onList) })
    }
}

/** A search field as Material 3 draws it: a pill in the card tone, a search symbol, no outline and no underline. */
@Composable
private fun PillField(value: String, onValue: (String) -> Unit, label: String, ime: ImeAction) {
    TextField(
        value, onValue, Modifier.fillMaxWidth(), placeholder = { Text(label) }, singleLine = true,
        leadingIcon = { Symbol(Glyph.SEARCH, color = MaterialTheme.colorScheme.onSurfaceVariant) },
        shape = RoundedCornerShape(50), keyboardOptions = KeyboardOptions(imeAction = ime),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = Surfaces.card, unfocusedContainerColor = Surfaces.card,
            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent, disabledIndicatorColor = Color.Transparent,
        ),
    )
}

/** One step of the address: a field with matches under it, or, once chosen, the answer as a row that can be taken back. */
@Composable
private fun Step(label: String, query: String, onQuery: (String) -> Unit, chosen: String?, matches: List<Pair<String, String>>, onChoose: (String, String) -> Unit) {
    if (chosen != null) {
        FamilyRow(RowPlace.Alone, chosen, label, leading = { EntryIcon(Glyph.LOCATION_ON) }, trailing = {
            IconButton(onClick = { onQuery("") }, modifier = Modifier.semantics { contentDescription = "Change ${label.lowercase()}" }) { Symbol(Glyph.CLOSE) }
        })
        return
    }
    PillField(query, onQuery, label, ImeAction.Search)
    FamilyGroup(null, matches.take(8).map { (text, id) -> { p: RowPlace -> FamilyRow(p, text, null, onClick = { onChoose(text, id) }) } })
}
