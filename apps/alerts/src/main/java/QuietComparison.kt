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
internal fun rememberQuietComparison(): Boolean {
    val context = LocalContext.current
    val prefs = remember(context) { QuietComparison.store(context) }
    var active by remember(prefs) { mutableStateOf(QuietComparison.enabled(context)) }
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key == "enabled") active = QuietComparison.enabled(context)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        active = QuietComparison.enabled(context)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    return active
}

@Composable
internal fun QuietComparisonSettings() {
    val context = LocalContext.current
    val prefs = remember(context) { QuietComparison.store(context) }
    val enabled = rememberQuietComparison()
    var entries by remember { mutableStateOf(prefs.getString("entries", "[]")) }
    DisposableEffect(prefs) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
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
    if (enabled) FamilyGroup(null, listOf(
        { p -> FamilyRow(p, "Mark Pixel warning now", "Tap when you notice a system warning", onClick = {
            QuietComparison.record(context, "Pixel warning noticed")
        }) },
        { p -> FamilyRow(p, "Enter Pixel warning time", "Copy the date and time shown by the system", onClick = {
            val now = java.time.ZonedDateTime.now()
            android.app.DatePickerDialog(context, { _, year, month, day ->
                android.app.TimePickerDialog(context, { _, hour, minute ->
                    val observed = java.time.LocalDateTime.of(year, month + 1, day, hour, minute).atZone(now.zone)
                    QuietComparison.record(context, "Pixel system time (entered to the minute)", observed.toInstant().toEpochMilli())
                }, now.hour, now.minute, android.text.format.DateFormat.is24HourFormat(context)).show()
            }, now.year, now.monthValue - 1, now.dayOfMonth).show()
        }) },
    ))
    val rows = remember(entries) { JSONArray(entries) }
    var expanded by remember { mutableStateOf(false) }
    if (rows.length() > 0) {
        val format = DateTimeFormatter.ofPattern("MMM d, HH:mm:ss").withZone(ZoneId.systemDefault())
        val first = if (expanded) 0 else maxOf(0, rows.length() - 2)
        FamilyGroup("Comparison log", (rows.length() - 1 downTo first).map { i -> { p ->
            val row = rows.getJSONArray(i)
            FamilyRow(p, row.getString(1), format.format(Instant.ofEpochMilli(row.getLong(0))))
        } })
        if (rows.length() > 2) ua.olex.family.FamilyButton(if (expanded) "Show less" else "Show all", { expanded = !expanded })
    }
}
