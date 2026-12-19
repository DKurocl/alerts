package ua.olex.alerts

import android.content.Context
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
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

/** A single import cursor. A missing batch means the student is browsing or reading one file. */
internal data class JournalBatch(
    val links: List<String>,
    val name: String?,
    val index: Int = 0,
) {
    init { require(index in links.indices) }
    val url get() = links[index]
    val progress get() = "Subject ${index + 1} of ${links.size}"
    fun next(student: String) = if (index == links.lastIndex) null else copy(name = student, index = index + 1)
}

internal fun savedGrades(raw: Any?): List<Pair<String, String>>? = try {
    val entries = JSONArray(raw as? String ?: "invalid")
    List(entries.length()) { i ->
        val pair = entries.getJSONArray(i)
        require(pair.length() == 2)
        (pair.get(0) as String) to (pair.get(1) as String)
    }
} catch (_: org.json.JSONException) {
    null
} catch (_: IllegalArgumentException) {
    null
} catch (_: ClassCastException) {
    null
}

internal fun saveGrades(store: android.content.SharedPreferences, title: String, grades: List<Pair<String, String>>): Boolean {
    if (grades.none { it.second.isNotBlank() } && store.contains(title)) return false
    val entries = JSONArray()
    grades.forEach { (label, value) -> entries.put(JSONArray().put(label).put(value)) }
    store.edit { putString(title, entries.toString()) }
    return true
}

@Composable
internal fun JournalPage(back: () -> Unit, openPortal: () -> Unit) {
    val context = LocalContext.current
    val store = remember(context) { context.getSharedPreferences("personal-journal", Context.MODE_PRIVATE) }
    var titles by remember { mutableStateOf(store.all.keys.sorted()) }
    var selected by remember { mutableStateOf<String?>(null) }
    var imported by remember { mutableStateOf<JournalSubject?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var updated by remember { mutableIntStateOf(0) }
    var kept by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var portalOpen by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val preferences = remember(context) { context.getSharedPreferences("journal-options", Context.MODE_PRIVATE) }
    var rememberRow by remember { mutableStateOf(preferences.contains("row")) }
    val cipher = remember { ua.olex.alerts.data.DeviceCipher("alerts_journal_links") }
    var batch by remember { mutableStateOf<JournalBatch?>(null) }
    var request by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var confirmRemoval by remember { mutableStateOf(false) }
    fun stopBatch() {
        request?.cancel()
        request = null
        busy = false
        batch = null
        rememberRow = preferences.contains("row")
        portalOpen = false
        imported = null
    }
    fun startBatch(links: List<String>) {
        if (links.isEmpty() || busy || batch != null) return
        updated = 0
        kept = 0
        batch = JournalBatch(links, preferences.getString("row", null))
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
    LaunchedEffect(Unit) {
        if (rememberRow && !preferences.getBoolean("refresh-paused", false)) refreshSaved()
    }
    fun save(subject: JournalSubject, student: ua.olex.alerts.sources.JournalStudent) {
        val current = batch
        if (current == null) {
            updated = 0
            kept = 0
        }
        val written = saveGrades(store, subject.title, student.entries)
        if (!written) kept++ else if (current != null) updated++
        preferences.edit {
            if (written) putLong("updated:" + subject.title, System.currentTimeMillis())
            if (rememberRow) {
                putString("row", student.name)
                if (batch != null) remove("refresh-paused")
            } else {
                remove("row")
                remove("subjects")
                remove("refresh-paused")
            }
        }
        titles = store.all.keys.sorted()
        imported = null
        if (current == null) {
            selected = subject.title
            portalOpen = false
        } else {
            if (rememberRow) {
                val encrypted = runCatching { cipher.encrypt(JSONArray(current.links).toString()) }.getOrNull()
                preferences.edit { if (encrypted != null) putString("subjects", encrypted) else remove("subjects") }
                if (encrypted == null) message = "Grades saved. Reopen the semester list to refresh."
            }
            val next = current.next(student.name)
            if (next == null) {
                batch = null
                portalOpen = false
            } else {
                batch = next
                portalOpen = true
            }
        }
    }
    fun readJournal(source: () -> java.io.InputStream?) {
        if (busy) return
        busy = true
        message = null
        request = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                val subject = withContext(Dispatchers.IO) {
                    source()?.use(GradeJournal::read)
                        ?: throw java.io.IOException()
                }
                val name = batch?.name ?: preferences.getString("row", null)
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
                if (request === coroutineContext[kotlinx.coroutines.Job]) {
                    request = null
                    busy = false
                }
            }
        }
        request?.start()
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) readJournal { context.contentResolver.openInputStream(uri) }
    }
    if (portalOpen) {
        val currentUrl = batch?.url ?: universityPortal
        key(currentUrl) {
            JournalPortal(currentUrl, batch?.progress, ::startBatch,
                { stopBatch(); message = null }, { html -> readJournal { html.byteInputStream() } }, message, busy)
        }
        return
    }
    fun close() {
        when {
            imported != null -> stopBatch()
            selected != null -> { confirmRemoval = false; selected = null }
            else -> back()
        }
    }
    androidx.activity.compose.BackHandler(imported != null || selected != null) { close() }
    PageScaffold("Grade journal", onBack = ::close) {
        val subject = imported
        val title = selected
        if (kept > 0 && subject == null) Text("No new grades returned for " +
            (if (kept == 1) "1 subject." else "$kept subjects.") + " Kept the saved grades.",
            style = MaterialTheme.typography.bodyMedium)
        when {
            subject != null -> {
                Text(subject.title, style = MaterialTheme.typography.titleLarge)
                Text("Choose your row. Only its grades will be saved on this device.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                SwitchRow(RowPlace.Alone, "Remember my row", "Select my name automatically next time", rememberRow) { rememberRow = it }
                FamilyGroup("Students", subject.students.map { student -> { place ->
                    FamilyRow(place, student.name, null, leading = { EntryIcon(Glyph.PERSON) }) { save(subject, student) }
                } })
            }
            title != null -> {
                Text(title, style = MaterialTheme.typography.titleLarge)
                val entries = remember(title) { savedGrades(store.all[title]) }
                when {
                    entries == null -> Text("Could not read saved grades. Import this subject again.",
                        color = MaterialTheme.colorScheme.error)
                    entries.isEmpty() -> Text("No grades recorded in this row.")
                    else -> FamilyGroup("Saved grades", entries.map { entry -> { place ->
                        FamilyRow(place, entry.first, entry.second)
                    } })
                }
                FamilyButton("Remove from device", { confirmRemoval = true }, Modifier.fillMaxWidth(), kind = ButtonKind.OUTLINED)
                if (confirmRemoval) ConfirmChange("Remove saved grades?", "Remove", buildString {
                    append("This removes grades for $title from this phone. Your university record stays unchanged.")
                    if (preferences.contains("subjects")) append("\n\nAutomatic updates pause until you refresh the semester. Refreshing can restore this subject.")
                }, { confirmRemoval = false }) {
                    // An automatic semester import would bring this subject right back on next open.
                    if (preferences.contains("subjects")) preferences.edit { putBoolean("refresh-paused", true) }
                    store.edit { remove(title) }
                    preferences.edit { remove("updated:" + title) }
                    kept = 0
                    updated = 0
                    titles = store.all.keys.sorted()
                    confirmRemoval = false
                    selected = null
                }
            }
            else -> {
                val saved = preferences.contains("subjects")
                message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (titles.isEmpty()) {
                    HeroCard {
                        Text("Connect your journal", style = MaterialTheme.typography.headlineSmall)
                        Text("Sign in, open the semester list and choose your row once.",
                            style = MaterialTheme.typography.bodyMedium)
                        FamilyButton("Sign in", { message = null; portalOpen = true }, Modifier.fillMaxWidth(),
                            kind = ButtonKind.PRIMARY, glyph = Glyph.PERSON, enabled = !busy)
                    }
                } else {
                    FamilyGroup("Subjects", titles.map { name -> { p ->
                        val savedAt = preferences.getLong("updated:" + name, 0L)
                        val subtitle = remember(savedAt) {
                            if (savedAt == 0L) null else "Updated " +
                                java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM,
                                    java.text.DateFormat.SHORT).format(java.util.Date(savedAt))
                        }
                        FamilyRow(p, name, subtitle, leading = { EntryIcon(Glyph.DESCRIPTION) }, onClick = { selected = name })
                    } })
                    if (updated > 0) Text(if (updated == 1) "Updated 1 subject" else "Updated $updated subjects",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                FamilyGroup("Journal options", buildList {
                    if (saved) add { p -> FamilyRow(p, "Refresh semester",
                        if (preferences.getBoolean("refresh-paused", false)) "Resume updates and restore removed subjects" else null, enabled = !busy,
                        leading = { EntryIcon(Glyph.REFRESH) }, onClick = ::refreshSaved) }
                    if (titles.isNotEmpty()) add { p -> FamilyRow(p, "Connect to university journal", null, enabled = !busy,
                        leading = { EntryIcon(Glyph.PERSON) }, onClick = { message = null; portalOpen = true }) }
                    add { p -> FamilyRow(p, if (busy) "Importing grades" else "Import HTML file", "Use a saved journal page",
                        leading = { EntryIcon(Glyph.FOLDER_OPEN) }, enabled = !busy,
                        onClick = { picker.launch(arrayOf("text/html", "application/xhtml+xml")) }) }
                    add { p -> FamilyRow(p, "Open in browser", "isu1.khmnu.edu.ua",
                        leading = { EntryIcon(Glyph.OPEN_IN_NEW) }, onClick = openPortal) }
                    if (rememberRow && preferences.contains("row")) add { p ->
                        FamilyRow(p, "Forget my row", "Keep saved grades on this device", enabled = !busy, onClick = {
                            preferences.edit { remove("row"); remove("subjects"); remove("refresh-paused") }
                            rememberRow = false
                        })
                    }
                })
            }
        }
    }
}
