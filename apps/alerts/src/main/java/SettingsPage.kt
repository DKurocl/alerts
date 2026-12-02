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

/** What each monitoring mode costs, as measured (see docs/BATTERY.md). Null until a measurement is committed: nothing is guessed. */
internal object MeasuredCost {
    /** From docs/BATTERY.md: 30 minute emulator runs, CI run 46534377677. */
    val live: String? = "Emulator: 60 checks, 3.7 s of CPU per 30 min."
    val saver: String? = "Emulator: 2 checks, 2 s of CPU per 30 min."
}

private fun costLine(value: String?) = value ?: "Battery cost not measured yet"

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
            { p -> FamilyRow(p, "Monitoring", modeSummary(settings?.mode ?: PollMode.OFF), leading = { EntryIcon(Glyph.SPEED) }, onClick = { go(Overlay.MODE) }) },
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

private fun modeSummary(mode: PollMode) = when (mode) {
    PollMode.LIVE -> "Live: every 30 seconds. " + costLine(MeasuredCost.live)
    PollMode.SAVER -> "Saver: every 15 minutes. " + costLine(MeasuredCost.saver)
    PollMode.OFF -> "Off: only while the app is open"
}

@Composable
internal fun ModePage(mode: PollMode, onMode: (PollMode) -> Unit, onBack: () -> Unit) {
    val modes = listOf(PollMode.LIVE, PollMode.SAVER, PollMode.OFF)
    ChoicePage("Monitoring", listOf(
        "Live. Alerts within a minute. One quiet notification stays on. ${costLine(MeasuredCost.live)}",
        "Saver. A check every 15 minutes, no notification. ${costLine(MeasuredCost.saver)}",
        "Off. Only while the app is open.",
    ), modes.indexOf(mode), onBack, footer = "Outage reminders do not need polling in any mode.") { onMode(modes[it]) }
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
