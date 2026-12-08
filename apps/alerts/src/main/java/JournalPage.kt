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
    var busy by remember { mutableStateOf(false) }
    var portalOpen by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val preferences = remember(context) { context.getSharedPreferences("journal-options", Context.MODE_PRIVATE) }
    var rememberRow by remember { mutableStateOf(preferences.contains("row")) }
    fun save(subject: JournalSubject, student: ua.olex.alerts.sources.JournalStudent) {
        val entries = JSONArray()
        student.entries.forEach { (label, value) -> entries.put(JSONArray().put(label).put(value)) }
        store.edit { putString(subject.title, entries.toString()) }
        preferences.edit { if (rememberRow) putString("row", student.name) else remove("row") }
        titles = store.all.keys.sorted()
        imported = null
        selected = subject.title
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
                val match = subject.students.singleOrNull { it.name == preferences.getString("row", null) }
                if (match == null) imported = subject else save(subject, match)
                portalOpen = false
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
        JournalPortal({ portalOpen = false; message = null }, { html ->
            readJournal { html.byteInputStream() }
        }, message, busy)
        return
    }
    fun close() {
        when {
            imported != null -> imported = null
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
                FamilyButton("Connect to university journal", { message = null; portalOpen = true })
                Text("Open a subject after signing in. Alerts reads its grade table when the page loads.")
                FamilyButton("Import HTML file", { picker.launch(arrayOf("text/html", "application/xhtml+xml")) }, enabled = !busy)
                FamilyButton("Open in browser", openPortal)
                message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (rememberRow && preferences.contains("row")) FamilyButton("Forget my row", { preferences.edit { remove("row") }; rememberRow = false })
                titles.forEachIndexed { index, name ->
                    FamilyRow(RowPlace(index == 0, index == titles.lastIndex), name, null) { selected = name }
                }
            }
        }
    }
}
