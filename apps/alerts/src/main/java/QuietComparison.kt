package ua.olex.alerts

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.edit
import org.json.JSONArray
import ua.olex.family.FamilyGroup
import ua.olex.family.FamilyRow
import ua.olex.family.SwitchRow
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal object QuietComparison {
    const val CHANNEL = "civil_comparison"
    fun store(context: Context): SharedPreferences =
        context.getSharedPreferences("civil-comparison", Context.MODE_PRIVATE)

    fun enabled(context: Context) = store(context).getBoolean("enabled", false)

    @Synchronized
    fun record(context: Context, title: String, now: Long = System.currentTimeMillis()) {
        val prefs = store(context)
        val rows = JSONArray(prefs.getString("entries", "[]"))
        while (rows.length() >= 48) rows.remove(0)
        rows.put(JSONArray().put(now).put(title))
        prefs.edit { putString("entries", rows.toString()) }
    }
}

@Composable
internal fun QuietComparisonSettings() {
    val context = LocalContext.current
    val prefs = remember(context) { QuietComparison.store(context) }
    var enabled by remember { mutableStateOf(QuietComparison.enabled(context)) }
    var entries by remember { mutableStateOf(prefs.getString("entries", "[]")) }
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            enabled = QuietComparison.enabled(context)
            entries = prefs.getString("entries", "[]")
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    FamilyGroup("Delivery comparison", listOf { p ->
        SwitchRow(p, "Quiet comparison", "Silent air alerts. Pixel system warnings keep their own settings.", enabled) {
            prefs.edit { putBoolean("enabled", it) }
        }
    })
    if (enabled) FamilyGroup(null, listOf { p ->
        FamilyRow(p, "Mark Pixel warning now", "Tap when you notice a system warning", onClick = {
            QuietComparison.record(context, "Pixel warning noticed")
        })
    })
    val rows = remember(entries) { JSONArray(entries) }
    if (rows.length() > 0) {
        val format = DateTimeFormatter.ofPattern("MMM d, HH:mm:ss").withZone(ZoneId.systemDefault())
        FamilyGroup("Comparison log", (rows.length() - 1 downTo 0).map { i -> { p ->
            val row = rows.getJSONArray(i)
            FamilyRow(p, row.getString(1), format.format(Instant.ofEpochMilli(row.getLong(0))))
        } })
    }
}
