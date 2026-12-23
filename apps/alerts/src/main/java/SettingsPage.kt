package ua.olex.alerts

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import ua.olex.family.FamilyButton
import ua.olex.family.ButtonKind
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.padding
import ua.olex.alerts.data.PollMode
import ua.olex.family.Accent
import ua.olex.family.AccentDisc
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
    "Whole phone with screen off: %.0f mA, %.1f%% per hour".format(it.milliAmps, it.percentPerHour)
}

private val chargeChoices = listOf(20, 30, 40, 50, 60, 70, 80)

/** The top level of Settings, as Android's own: one row per section, each with its coloured disc, each opening its page. */
@Composable
internal fun SettingsPage(state: AppState, actions: AppActions, go: (Overlay) -> Unit, onBack: () -> Unit) {
    val settings = state.schedule.settings
    val access = state.schedule.access
    PageScaffold("Settings", onBack) {
        FamilyGroup("Alerts and reminders", listOf(
            { p -> FamilyRow(p, "Air alerts", if (!access.notifications) "Notifications blocked" else if (!(if (settings?.alarmStream == true) access.alarmChannelEnabled else access.airChannelEnabled)) "Air alert channel blocked" else modeSummary(state, settings?.mode ?: PollMode.OFF), leading = { AccentDisc(Glyph.NOTIFICATIONS, Accent.SOUND) }, onClick = { go(Overlay.ALERTS) }) },
            { p -> FamilyRow(p, "Reminders", when { !access.notifications -> "Notifications blocked"; !access.exactAlarms -> "Exact alarms blocked"; else -> "Power and charge reminders" }, leading = { AccentDisc(Glyph.BATTERY_CHARGING_FULL, Accent.BATTERY) }, onClick = { go(Overlay.REMINDERS) }) },
        ))
        FamilyGroup("Location and timetable", listOf(
            { p -> FamilyRow(p, "Region", (settings?.raion ?: ua.olex.alerts.data.DEFAULT_RAION).raionShort() + " raion, subqueue " + (settings?.queue?.toString() ?: "not chosen"), leading = { AccentDisc(Glyph.LOCATION_ON, Accent.CONNECTION) }, onClick = { go(Overlay.REGION) }) },
            { p -> FamilyRow(p, "Classes", state.timetable.group.ifEmpty { "Built in timetable" }, leading = { AccentDisc(Glyph.SCHEDULE, Accent.DISPLAY) }, onClick = { go(Overlay.TIMETABLE) }) },
        ))
        FamilyGroup("Now", listOf(
            { p -> SwitchRow(p, "Daily brief", "Show a summary of your schedule on Now", settings?.showBrief != false,
                enabled = settings != null, onChange = actions.onShowBrief) },
        ))
        FamilyGroup("App", listOf(
            { p -> ua.olex.family.NanoSettingsRow(p, settings?.nanoEnabled == true) { go(Overlay.NANO) } },
            { p -> FamilyRow(p, "About", "Version " + state.versionName, leading = { AccentDisc(Glyph.INFO, Accent.SYSTEM) }, onClick = { go(Overlay.ABOUT) }) },
        ))
    }
}

@Composable
internal fun RegionPage(state: AppState, go: (Overlay) -> Unit, onBack: () -> Unit) {
    val settings = state.schedule.settings
    PageScaffold("Region", onBack) {
        FamilyGroup("Air alerts", listOf(
            { p -> FamilyRow(p, "Your raion", (settings?.raion ?: ua.olex.alerts.data.DEFAULT_RAION).raionShort() + " raion, Khmelnytskyi oblast",
                leading = { EntryIcon(Glyph.LOCATION_ON) }, onClick = { go(Overlay.RAION) }) },
        ))
        FamilyGroup("Power", listOf(
            { p -> FamilyRow(p, "Outage subqueue", settings?.queue?.toString() ?: "Find by address or choose from the list",
                leading = { EntryIcon(Glyph.BOLT) }, onClick = { go(Overlay.QUEUE) }) },
        ))
    }
}

@Composable
internal fun AlertsSettingsPage(state: AppState, actions: AppActions, go: (Overlay) -> Unit, onBack: () -> Unit) {
    val settings = state.schedule.settings
    val access = state.schedule.access
    PageScaffold("Air alerts", onBack) {
        val channelEnabled = if (settings?.alarmStream == true) access.alarmChannelEnabled else access.airChannelEnabled
        val blocked = !access.notifications || !channelEnabled
        val quiet = rememberQuietComparison()
        if (blocked) {
            val cs = MaterialTheme.colorScheme
            ua.olex.family.HeroCard(container = cs.secondaryContainer) {
                Text("Air notifications blocked", style = MaterialTheme.typography.headlineSmall, color = cs.onSecondaryContainer)
                Text(if (!access.notifications) "Android has disabled notifications for Alerts."
                    else "The selected air alert channel is off in Android.",
                    style = MaterialTheme.typography.bodyLarge, color = cs.onSecondaryContainer)
                ua.olex.family.FamilyButton(if (!access.notifications) "Allow notifications" else "Open channel settings",
                    if (!access.notifications) actions.schedule.onNotifications else actions.onDoNotDisturb,
                    Modifier.fillMaxWidth(), kind = ua.olex.family.ButtonKind.PRIMARY)
            }
        }
        FamilyGroup("Alert delivery", buildList {
            add { p -> FamilyRow(p, "Monitoring", settings?.let { modeSummary(state, it.mode) } ?: "Loading",
                leading = { EntryIcon(Glyph.SPEED) }, onClick = { go(Overlay.MODE) }) }
            if (settings?.mode?.let(PushTopic::wanted) == true) add { p -> FamilyRow(p, "Push speed", "Measure how fast server pushes arrive",
                leading = { EntryIcon(Glyph.TIMER) }, onClick = { go(Overlay.PUSH_SPEED) }) }
            if (!blocked) add { p -> FamilyRow(p, "Test an alert",
                if (quiet) "Silent test on this phone · Quiet comparison is on" else "Play a sample notification on this phone",
                leading = { EntryIcon(Glyph.VOLUME_UP) }, onClick = actions.onTestAlert) }
            add { p -> FamilyRow(p, "Background activity", if (access.unrestricted) "Unrestricted" else "Optimized · Checks may be delayed",
                leading = { EntryIcon(Glyph.BATTERY_FULL) }, onClick = actions.onBattery) }
        })
        FamilyGroup("Sound", listOf(
            { p -> SwitchRow(p, "Use alarm volume", "Play alerts in silent mode", settings?.alarmStream == true, enabled = settings != null, onChange = actions.onAlarmStream) },
            { p -> FamilyRow(p, "Do Not Disturb", "Manage exceptions in Android", leading = { EntryIcon(Glyph.NOTIFICATIONS_OFF) }, onClick = actions.onDoNotDisturb) },
        ))
        FamilyGroup("Other areas", listOf(
            { p -> SwitchRow(p, "Sound for other raions", "Include the rest of your oblast", settings?.nearbyFull == true, enabled = settings != null, onChange = actions.onNearbyFull) },
            { p -> SwitchRow(p, "Neighbouring oblasts", "Notify me about alerts in nearby oblasts", settings?.neighbours == true, enabled = settings != null, onChange = actions.onNeighbours) },
        ))
        FamilyGroup("Sources", listOf(
            { p -> FamilyRow(p, "alerts.in.ua token", if (settings?.hasToken == true) "Saved · History and backup" else "Optional · History and backup", leading = { EntryIcon(Glyph.VPN_KEY) }, onClick = { go(Overlay.TOKEN) }) },
        ))
        QuietComparisonSettings()
    }
}

@Composable
internal fun RemindersPage(state: AppState, actions: AppActions, go: (Overlay) -> Unit, onBack: () -> Unit) {
    val settings = state.schedule.settings
    val access = state.schedule.access
    PageScaffold("Reminders", onBack) {
        FamilyGroup("System access", listOf(
            { p -> FamilyRow(p, "Notifications", if (access.notifications) "Allowed" else "Blocked in Android", leading = { EntryIcon(if (access.notifications) Glyph.NOTIFICATIONS else Glyph.NOTIFICATIONS_OFF) }, onClick = actions.schedule.onNotifications) },
            { p -> FamilyRow(p, "Live updates", when { !access.notifications -> "Requires notifications"; access.liveUpdates -> "Allowed · Countdown in status bar"; else -> "Blocked in Android" }, leading = { EntryIcon(Glyph.UPDATE) }, onClick = actions.schedule.onNotifications) },
            { p -> FamilyRow(p, "Exact alarms", if (access.exactAlarms) "Allowed" else "Off · Reminders may arrive late", leading = { EntryIcon(Glyph.TIMER) }, onClick = actions.schedule.onExact) },
        ))
        FamilyGroup("Power", listOf(
            { p -> SwitchRow(p, "Scheduled outages", "Show the planned end time and notify me when the interval ends", settings?.powerBack != false, enabled = settings != null, onChange = actions.onPowerBack) },
            { p -> FamilyRow(p, "Charge reminder", "Under ${settings?.chargeThreshold ?: 50}% before an outage", leading = { EntryIcon(Glyph.BATTERY_CHARGING_FULL) }, onClick = { go(Overlay.CHARGE) }) },
        ))
    }
}

@Composable
internal fun AboutPage(state: AppState, onBack: () -> Unit) {
    PageScaffold("About", onBack) {
        ua.olex.family.HeroCard {
            Text("Alerts", style = MaterialTheme.typography.headlineMedium)
            Text("Version " + state.versionName, style = MaterialTheme.typography.titleMedium)
            Text("Local air alerts, outage schedules and class reminders.", style = MaterialTheme.typography.bodyLarge)
        }
        FamilyGroup("Data sources", listOf(
            { p -> FamilyRow(p, "Air alerts", "vadimklimenko.com · Regional backup and history from alerts.in.ua") },
            { p -> FamilyRow(p, "Power", "Khmelnytskoblenergo (hoe.com.ua) and Ukrenergo") },
            // NEPTUN's terms ask for a link next to the map. Its admin allowed this app to credit NEPTUN here instead
            // (Telegram, 2026-12-22) only because the app is for the owner's personal use and is never distributed.
            // Anyone who shares or publishes the app has to put the credit back next to the map.
            { p -> FamilyRow(p, "Reports", "Data: NEPTUN · Place names: GeoNames (CC BY 4.0)") },
        ))
        Text("Follow official emergency instructions during alerts.", style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp))
        FamilyGroup("On this phone", listOf(
            { p -> FamilyRow(p, "Storage", "Timetable, grades, settings and local history stay on this phone.") },
        ))
    }
}

@Composable
private fun modeSummary(state: AppState, mode: PollMode): String {
    val quiet = rememberQuietComparison()
    val name = modeName(state, mode)
    return if (quiet && mode != PollMode.OFF) "$name · Silent comparison" else name
}

private fun modeName(state: AppState, mode: PollMode) = when (mode) {
    PollMode.PUSH -> if (state.pushConfigured) "Server push" else "Push unavailable · Choose another mode"
    PollMode.LIVE -> "Live" + (drainLine(state, mode)?.let { ". $it" }.orEmpty())
    PollMode.SAVER -> "Saver" + (drainLine(state, mode)?.let { ". $it" }.orEmpty())
    PollMode.OFF -> "Off"
}

@Composable
internal fun ModePage(state: AppState, onMode: (PollMode) -> Unit, onSmart: (Boolean) -> Unit, onBack: () -> Unit) {
    val mode = state.schedule.settings?.mode ?: PollMode.OFF
    val modes = listOf(PollMode.PUSH, PollMode.LIVE, PollMode.SAVER, PollMode.OFF)
    val titles = listOf("Server push" to "Server updates with occasional checks on this phone", "Live" to "Frequent checks with a persistent notification", "Saver" to "Less frequent checks, at least 15 minutes apart", "Off" to "Only while the app is open")
    val haptics = ua.olex.family.rememberHaptics()
    PageScaffold("Monitoring", onBack) {
        androidx.compose.foundation.layout.Column(Modifier.selectableGroup()) {
            FamilyGroup(null, modes.mapIndexed { i, m -> { p: ua.olex.family.RowPlace ->
                val available = m != PollMode.PUSH || state.pushConfigured
                val description = if (available) titles[i].second else "Unavailable in this build. Choose Live or Saver."
                val drain = if (available && m != PollMode.OFF) drainLine(state, m)?.let { ". $it" }.orEmpty() else ""
                FamilyRow(p, titles[i].first, description + drain, selected = m == mode, enabled = available,
                    leading = { androidx.compose.material3.RadioButton(selected = m == mode, enabled = available, onClick = null) },
                    onClick = { if (available && m != mode) { haptics.tick(); onMode(m) } })
            } })
        }
        ua.olex.family.FamilyDisclosure(mode == PollMode.LIVE) {
            FamilyGroup(null, listOf { p -> SwitchRow(p, "Smart interval", "Every 30 s near alerts. Otherwise every 2 min with push or 45 s without it.", state.schedule.settings?.smartPolling != false, enabled = state.schedule.settings != null && mode == PollMode.LIVE, onChange = onSmart) })
        }
        // Honest about deep sleep: Android may stretch the wait of an app that is not unrestricted while the phone sleeps unplugged.
        if (!state.schedule.access.unrestricted && mode != PollMode.OFF) Text("Android may delay checks while your phone sleeps.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp))
    }
}

@Composable
internal fun ChargePage(threshold: Int, onCharge: (Int) -> Unit, onBack: () -> Unit) {
    ChoicePage("Charge reminder", chargeChoices.map { "Under $it%" }, chargeChoices.indexOf(threshold).let { if (it < 0) 3 else it }, onBack,
        footer = "One reminder if your battery is below this level within 2 hours of an outage.") { onCharge(chargeChoices[it]) }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun TokenPage(hasToken: Boolean, actions: AppActions, onBack: () -> Unit) {
    var token by androidx.compose.runtime.remember { mutableStateOf("") }
    // The secret is not restored. Its validation message has the same lifetime.
    var error by androidx.compose.runtime.remember { mutableStateOf<String?>(null) }
    val focus = androidx.compose.ui.platform.LocalFocusManager.current
    fun save() {
        if (token.isBlank()) return
        error = actions.onSaveToken(token)
        if (error == null) { focus.clearFocus(); onBack() }
    }
    PageScaffold("alerts.in.ua token", onBack, modifier = Modifier.imePadding()) {
        Text("Use a free token for regional history and a backup source for air alerts.",
            style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        FamilyGroup(null, listOf { p -> FamilyRow(p, "Request a token", "alerts.in.ua/api-request", leading = { EntryIcon(Glyph.OPEN_IN_NEW) }, onClick = { actions.onOpenUrl("https://alerts.in.ua/api-request") }) })
        androidx.compose.material3.TextField(token, { token = it.trim(); error = null }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(if (hasToken) "New token" else "Token") },
            isError = error != null, supportingText = error?.let { message -> { Text(message) } }, visualTransformation = PasswordVisualTransformation(),
            shape = androidx.compose.foundation.shape.RoundedCornerShape(28.dp),
            colors = editorColors(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false,
                imeAction = androidx.compose.ui.text.input.ImeAction.Done),
            keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { save() }))
        Text("Stored encrypted on this phone and sent only to alerts.in.ua.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        ua.olex.family.FamilyButton("Save token", ::save,
            Modifier.fillMaxWidth(), kind = ua.olex.family.ButtonKind.PRIMARY, enabled = token.isNotBlank())
        if (hasToken) {
            var confirming by rememberSaveable { mutableStateOf(false) }
            ua.olex.family.FamilyButton("Remove token", { focus.clearFocus(); confirming = true },
                Modifier.fillMaxWidth(), kind = ua.olex.family.ButtonKind.OUTLINED)
            if (confirming) ConfirmChange("Remove token?", "Remove",
                "Regional history and backup alerts from alerts.in.ua will be unavailable until you add a token again.",
                { confirming = false }) {
                confirming = false
                actions.onRemoveToken()
                onBack()
            }
        }
    }
}

/** Match the surrounding cards while keeping focus and validation states visible. */
@Composable
internal fun editorColors() = androidx.compose.material3.TextFieldDefaults.colors(
    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    unfocusedContainerColor = ua.olex.family.Surfaces.card,
    errorContainerColor = MaterialTheme.colorScheme.errorContainer,
    errorTextColor = MaterialTheme.colorScheme.onErrorContainer,
    focusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
    unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
    errorIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
)

/** One decision pattern for replacing or removing local data. The buttons stay outside the scroll area. */
@Composable
internal fun ConfirmChange(title: String, action: String, message: String, dismiss: () -> Unit, confirm: () -> Unit) {
    ua.olex.family.FamilyDialog(title, dismiss, {
        FamilyButton(action, confirm, kind = ButtonKind.PRIMARY)
    }, {
        FamilyButton("Cancel", dismiss, kind = ButtonKind.OUTLINED)
    }) {
        Text(message, Modifier.verticalScroll(rememberScrollState()))
    }
}
