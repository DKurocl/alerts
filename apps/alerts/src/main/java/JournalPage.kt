package ua.olex.alerts

import android.content.Context
import androidx.core.content.edit
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import ua.olex.alerts.sources.GradeJournal
import ua.olex.alerts.sources.JournalSubject
import ua.olex.family.*

@Composable
internal fun JournalPage(back: () -> Unit, openPortal: () -> Unit) {
    val context = LocalContext.current
    val store = remember(context) { context.getSharedPreferences("personal-journal", Context.MODE_PRIVATE) }
    var titles by remember { mutableStateOf(store.all.keys.sorted()) }
    var selected by remember { mutableStateOf<String?>(null) }
    var imported by remember { mutableStateOf<JournalSubject?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var updated by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var portalOpen by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val preferences = remember(context) { context.getSharedPreferences("journal-options", Context.MODE_PRIVATE) }
    var rememberRow by remember { mutableStateOf(preferences.contains("row")) }
    val cipher = remember { ua.olex.alerts.data.DeviceCipher("alerts_journal_links") }
    var queue by remember { mutableStateOf(emptyList<String>()) }
    var position by remember { mutableIntStateOf(0) }
    var batchName by remember { mutableStateOf<String?>(null) }
    val batch = queue.isNotEmpty()
    val currentUrl = queue.getOrNull(position) ?: universityPortal
    fun stopBatch() {
        queue = emptyList()
        position = 0
        batchName = null
        portalOpen = false
        imported = null
    }
    fun startBatch(links: List<String>) {
        updated = 0
        queue = links
        position = 0
        batchName = preferences.getString("row", null)
        portalOpen = true
        message = null
    }
    fun refreshSaved() {
        val saved = preferences.getString("subjects", null) ?: return
        val urls = runCatching {
            val array = JSONArray(cipher.decrypt(saved))
            (0 until array.length()).map { array.getString(it) }.filter(::subjectUrl).distinct()
        }.getOrDefault(emptyList())
        if (urls.isEmpty()) message = "Open the semester list to reconnect." else startBatch(urls)
    }
    LaunchedEffect(Unit) { if (rememberRow) refreshSaved() }
    fun save(subject: JournalSubject, student: ua.olex.alerts.sources.JournalStudent) {
        val entries = JSONArray()
        student.entries.forEach { (label, value) -> entries.put(JSONArray().put(label).put(value)) }
        store.edit { putString(subject.title, entries.toString()) }
        preferences.edit { if (rememberRow) putString("row", student.name) else remove("row") }
        titles = store.all.keys.sorted()
        imported = null
        if (!batch) {
            selected = subject.title
            portalOpen = false
        } else {
            batchName = student.name
            if (rememberRow) preferences.edit { putString("subjects", cipher.encrypt(JSONArray(queue).toString())) }
            if (position == queue.lastIndex) {
                updated = queue.size
                stopBatch()
            } else {
                position++
                portalOpen = true
            }
        }
    }
    fun readJournal(source: () -> java.io.InputStream?) {
        scope.launch {
            busy = true
            message = null
            try {
                val subject = withContext(Dispatchers.IO) {
                    source()?.use(GradeJournal::read)
                        ?: throw java.io.IOException()
                }
                val name = batchName ?: preferences.getString("row", null)
                val match = subject.students.singleOrNull { it.name == name }
                if (match != null) save(subject, match) else {
                    imported = subject
                    portalOpen = false
                }
            } catch (cancel: kotlinx.coroutines.CancellationException) {
                throw cancel
            } catch (invalid: IllegalArgumentException) {
                message = invalid.message ?: "Unsupported grade table."
            } catch (_: Exception) {
                message = "Could not read this file."
            } finally {
                busy = false
            }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) readJournal { context.contentResolver.openInputStream(uri) }
    }
    if (portalOpen) {
        key(currentUrl) {
            JournalPortal(currentUrl, if (batch) "Subject ${position + 1} of ${queue.size}" else null,
                { links -> if (queue.isEmpty()) startBatch(links) },
                { stopBatch(); message = null }, { html -> readJournal { html.byteInputStream() } }, message, busy)
        }
        return
    }
    fun close() {
        when {
            imported != null -> stopBatch()
            selected != null -> selected = null
            else -> back()
        }
    }
    androidx.activity.compose.BackHandler(imported != null || selected != null) { close() }
    PageScaffold("Grade journal", onBack = ::close) {
        val subject = imported
        val title = selected
        when {
            subject != null -> {
                Text(subject.title, style = MaterialTheme.typography.titleMedium)
                Text("Choose your row. Only its grades will be saved on this device.")
                SwitchRow(RowPlace.Alone, "Remember my row", "Select my name automatically next time", rememberRow) { rememberRow = it }
                subject.students.forEachIndexed { index, student ->
                    FamilyRow(RowPlace(index == 0, index == subject.students.lastIndex), student.name, null) {
                        save(subject, student)
                    }
                }
            }
            title != null -> {
                Text(title, style = MaterialTheme.typography.titleLarge)
                val entries = remember(title) { JSONArray(store.getString(title, "[]")) }
                if (entries.length() == 0) Text("No grades recorded in this row.")
                repeat(entries.length()) { i ->
                    val entry = entries.getJSONArray(i)
                    FamilyRow(RowPlace(i == 0, i == entries.length() - 1), entry.getString(0), entry.getString(1))
                }
                FamilyButton("Remove from device", {
                    store.edit { remove(title) }
                    titles = store.all.keys.sorted()
                    selected = null
                })
            }
            else -> {
                val saved = preferences.contains("subjects")
                message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (titles.isEmpty()) {
                    HeroCard {
                        Text("Connect your journal", style = MaterialTheme.typography.headlineSmall)
                        Text("Sign in, open the semester list and choose your row once.",
                            style = MaterialTheme.typography.bodyMedium)
                        FamilyButton("Sign in", { message = null; portalOpen = true }, kind = ButtonKind.PRIMARY, enabled = !busy)
                    }
                } else {
                    FamilyGroup("Subjects", titles.map { name -> { p ->
                        FamilyRow(p, name, null, leading = { EntryIcon(Glyph.DESCRIPTION) }, onClick = { selected = name })
                    } })
                    if (updated > 0) Text(if (updated == 1) "Updated 1 subject" else "Updated $updated subjects",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                FamilyGroup("Journal options", buildList {
                    if (saved) add { p -> FamilyRow(p, "Refresh semester", null, enabled = !busy,
                        leading = { EntryIcon(Glyph.REFRESH) }, onClick = ::refreshSaved) }
                    if (titles.isNotEmpty()) add { p -> FamilyRow(p, "Connect to university journal", null, enabled = !busy,
                        leading = { EntryIcon(Glyph.PERSON) }, onClick = { message = null; portalOpen = true }) }
                    add { p -> FamilyRow(p, if (busy) "Importing grades" else "Import HTML file", null,
                        leading = { EntryIcon(Glyph.FOLDER_OPEN) }, enabled = !busy,
                        onClick = { picker.launch(arrayOf("text/html", "application/xhtml+xml")) }) }
                    add { p -> FamilyRow(p, "Open in browser", "isu1.khmnu.edu.ua",
                        leading = { EntryIcon(Glyph.OPEN_IN_NEW) }, onClick = openPortal) }
                    if (rememberRow && preferences.contains("row")) add { p ->
                        FamilyRow(p, "Forget my row", "Keep saved grades on this device", enabled = !busy, onClick = {
                            preferences.edit { remove("row"); remove("subjects") }
                            rememberRow = false
                        })
                    }
                })
            }
        }
    }
}
