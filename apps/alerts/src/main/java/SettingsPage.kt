package ua.olex.alerts

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.padding
import ua.olex.alerts.data.PollMode
import ua.olex.family.ChoicePage
import ua.olex.family.EntryIcon
import ua.olex.family.FamilyGroup
import ua.olex.family.FamilyRow
import ua.olex.family.Glyph
import ua.olex.family.PageScaffold
import ua.olex.family.RowPlace
import ua.olex.family.SwitchRow

/** What a mode has cost on this phone, from its own readings while the screen was off; empty until there are a few hours of them. */
internal fun drainLine(state: AppState, mode: PollMode): String? = state.battery.drains()[mode.name]?.let {
    "%.0f mA with the screen off, %.1f%% of the battery an hour (measured here over %.0f h)".format(it.milliAmps, it.percentPerHour, it.hours)
}

private val chargeChoices = listOf(20, 30, 40, 50, 60, 70, 80)

@Composable
internal fun SettingsPage(state: AppState, actions: AppActions, go: (Overlay) -> Unit, onBack: () -> Unit) {
    val settings = state.schedule.settings
    val access = state.schedule.access
    PageScaffold("Settings", onBack) {
        FamilyGroup("Region", listOf(
            { p -> FamilyRow(p, "Khmelnytska oblast", "Khmelnytskyi, power from Khmelnytskoblenergo", leading = { EntryIcon(Glyph.LOCATION_ON) }) },
            { p -> FamilyRow(p, "Your raion", (settings?.raion ?: ua.olex.alerts.data.DEFAULT_RAION).raionShort() + " raion. An alert here is the full alert", leading = { EntryIcon(Glyph.LOCATION_ON) }, onClick = { go(Overlay.RAION) }) },
            { p -> FamilyRow(p, "Outage subqueue", settings?.queue?.toString() ?: "Not chosen", leading = { EntryIcon(Glyph.BOLT) }, onClick = { go(Overlay.QUEUE) }) },
            { p -> FamilyRow(p, "Find your subqueue", "Khmelnytskoblenergo address lookup", leading = { EntryIcon(Glyph.OPEN_IN_NEW) }, onClick = actions.schedule.onOfficialQueue) },
        ))
        FamilyGroup("Air alerts", listOf(
            { p -> FamilyRow(p, "alerts.in.ua token", if (settings?.hasToken == true) "Saved on this phone, encrypted. Adds partial alerts and history" else "Optional. Adds partial alerts and the 30 day history", leading = { EntryIcon(Glyph.VPN_KEY) }, onClick = { go(Overlay.TOKEN) }) },
            { p -> FamilyRow(p, "Monitoring", modeSummary(state, settings?.mode ?: PollMode.OFF), leading = { EntryIcon(Glyph.SPEED) }, onClick = { go(Overlay.MODE) }) },
            { p -> SwitchRow(p, "Alert sound on the alarm stream", "Sounds in silent mode. Off by default.", settings?.alarmStream == true, enabled = settings != null, onChange = actions.onAlarmStream) },
            { p -> SwitchRow(p, "Neighbouring oblasts", "Early notice when Rivne, Ternopil, Chernivtsi, Vinnytsia or Zhytomyr report an alert. Off by default.", settings?.neighbours == true, enabled = settings != null, onChange = actions.onNeighbours) },
            { p -> FamilyRow(p, "Test the alert", "Sends a sample alert on the real channel, with its sound", leading = { EntryIcon(Glyph.VOLUME_UP) }, onClick = actions.onTestAlert) },
            { p -> FamilyRow(p, "Background activity", if (access.unrestricted) "Unrestricted. Alerts arrive on time." else "Restricted by Android. Tap to lift it, or alerts can arrive late.", leading = { EntryIcon(Glyph.BATTERY_FULL) }, onClick = if (access.unrestricted) null else actions.onBattery) },
        ))
        FamilyGroup("Classes", listOf(
            { p -> FamilyRow(p, "Timetable", state.timetable.group.ifEmpty { "Built in" } + ", import a new one, week order, reminders", leading = { EntryIcon(Glyph.SCHEDULE) }, onClick = { go(Overlay.TIMETABLE) }) },
        ))
        FamilyGroup("Reminders", listOf(
            { p -> FamilyRow(p, "Notifications", if (access.notifications) "Allowed" else "Not allowed. Tap to allow.", leading = { EntryIcon(if (access.notifications) Glyph.NOTIFICATIONS else Glyph.NOTIFICATIONS_OFF) }, onClick = actions.schedule.onNotifications) },
            { p -> FamilyRow(p, "Exact alarms", if (access.exactAlarms) "Allowed. Outage reminders come 30 and 10 minutes before." else "Not allowed. Tap to allow the 30 and 10 minute reminders.", leading = { EntryIcon(Glyph.TIMER) }, onClick = actions.schedule.onExact) },
            { p -> FamilyRow(p, "Charge reminder", "When an outage is within 2 hours and the battery is under ${settings?.chargeThreshold ?: 50}%", leading = { EntryIcon(Glyph.BATTERY_CHARGING_FULL) }, onClick = { go(Overlay.CHARGE) }) },
        ))
        FamilyGroup("About", listOf(
            { p -> FamilyRow(p, "Version", state.versionName) },
            { p -> FamilyRow(p, "Sources", "Alerts and raions: the public map feed of vadimklimenko.com, with alerts.in.ua as the backup if you add a token. Outage schedules: hoe.com.ua. Alerts has no server of its own.", leading = { EntryIcon(Glyph.CLOUD) }) },
            { p -> FamilyRow(p, "Please note", "Alerts is a convenience, not a replacement for official warning systems.", leading = { EntryIcon(Glyph.INFO) }) },
        ))
    }
}

private fun modeSummary(state: AppState, mode: PollMode) = when (mode) {
    PollMode.LIVE -> "Live: every 30 to 45 seconds. " + (drainLine(state, mode) ?: "Cost not measured on this phone yet")
    PollMode.SAVER -> "Saver: every 15 minutes. " + (drainLine(state, mode) ?: "Cost not measured on this phone yet")
    PollMode.OFF -> "Off: only while the app is open"
}

@Composable
internal fun ModePage(state: AppState, onMode: (PollMode) -> Unit, onSmart: (Boolean) -> Unit, onBack: () -> Unit) {
    val mode = state.schedule.settings?.mode ?: PollMode.OFF
    val modes = listOf(PollMode.LIVE, PollMode.SAVER, PollMode.OFF)
    val titles = listOf("Live" to "Alerts within a minute. One quiet notification stays on.", "Saver" to "A check every 15 minutes, no notification.", "Off" to "Only while the app is open.")
    PageScaffold("Monitoring", onBack) {
        FamilyGroup(null, modes.mapIndexed { i, m -> { p: ua.olex.family.RowPlace ->
            FamilyRow(p, titles[i].first, titles[i].second + (if (m != PollMode.OFF) " " + (drainLine(state, m) ?: "Not measured on this phone yet.") else ""), selected = m == mode,
                leading = { androidx.compose.material3.RadioButton(selected = m == mode, onClick = null) }, onClick = { if (m != mode) onMode(m) })
        } })
        FamilyGroup("Live", listOf { p -> SwitchRow(p, "Smart interval", "Checks every 45 seconds while it is calm and nothing is happening near, every 30 otherwise. Fewer radio wakeups for most of the day.",
            state.schedule.settings?.smartPolling != false, enabled = state.schedule.settings != null, onChange = onSmart) })
        FamilyGroup("Battery", listOf(
            { p -> FamilyRow(p, "Measured on this phone", "The app notes the battery every few minutes while a mode runs, and counts only the time the phone was unplugged with the screen off. After a few nights Live and Saver can be compared here.", leading = { EntryIcon(Glyph.BATTERY_FULL) }) },
            { p -> FamilyRow(p, "What costs the most", "The radio, not the processor: every check wakes the mobile connection for a few seconds. That is why the interval, not the work per check, decides the cost.", leading = { EntryIcon(Glyph.SPEED) }) },
        ))
        Text("Outage reminders do not need polling in any mode.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp))
    }
}

@Composable
internal fun ChargePage(threshold: Int, onCharge: (Int) -> Unit, onBack: () -> Unit) {
    ChoicePage("Charge reminder", chargeChoices.map { "Under $it%" }, chargeChoices.indexOf(threshold).let { if (it < 0) 3 else it }, onBack,
        footer = "One notification when an outage is within 2 hours and the battery is below this.") { onCharge(chargeChoices[it]) }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun TokenPage(hasToken: Boolean, actions: AppActions, onBack: () -> Unit) {
    var token by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf<String?>(null) }
    PageScaffold("alerts.in.ua token", onBack, modifier = Modifier.imePadding()) {
        Text("The token is free. Request it on alerts.in.ua, then paste it here. It is stored encrypted and sent only to alerts.in.ua.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FamilyGroup(null, listOf { p -> FamilyRow(p, "Request a token", "alerts.in.ua/api-request", leading = { EntryIcon(Glyph.OPEN_IN_NEW) }, onClick = { actions.onOpenUrl("https://alerts.in.ua/api-request") }) })
        OutlinedTextField(token, { token = it.trim(); error = null }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(if (hasToken) "New token" else "Token") },
            isError = error != null, supportingText = { error?.let { Text(it) } }, visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false))
        Button(onClick = { error = actions.onSaveToken(token); if (error == null) onBack() }, enabled = token.isNotBlank(), shapes = ButtonDefaults.shapes()) { Text("Save token") }
        if (hasToken) OutlinedButton(onClick = { actions.onRemoveToken(); onBack() }, shapes = ButtonDefaults.shapes(), modifier = Modifier.padding(top = 4.dp)) { Text("Remove token") }
    }
}
