package ua.olex.alerts

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import ua.olex.alerts.data.AirSnapshot
import ua.olex.alerts.data.AlertSettings
import ua.olex.alerts.data.PollMode
import ua.olex.alerts.data.SourceStatus
import ua.olex.alerts.model.AirAlertState
import ua.olex.alerts.model.outageZone
import ua.olex.family.ChoicePage
import ua.olex.family.FamilyGroup
import ua.olex.family.FamilyRow
import ua.olex.family.Glyph
import ua.olex.family.HeaderAction
import ua.olex.family.PageScaffold
import ua.olex.family.RowPlace
import ua.olex.family.SwitchRow
import java.time.Instant
import java.time.format.DateTimeFormatter
import java.util.Locale

internal data class AirScreenState(
    val now: Instant,
    val settings: AlertSettings?,
    val source: SourceStatus,
    val snapshot: AirSnapshot?,
    val notifications: Boolean,
    val updatingToken: Boolean,
    val tokenError: Boolean,
)

internal class AirScreenActions(
    val refresh: () -> Unit,
    val token: (String?) -> Unit,
    val mode: (PollMode) -> Unit,
    val alarmSound: (Boolean) -> Unit,
    val notifications: () -> Unit,
    val requestToken: () -> Unit,
)

internal enum class AirRoute { STATUS, TOKEN, MODE }

@Composable
internal fun AirAlertsScreen(
    state: AirScreenState,
    actions: AirScreenActions,
    onBack: () -> Unit,
    initialRoute: AirRoute = AirRoute.STATUS,
) {
    var route by rememberSaveable { mutableStateOf(initialRoute) }
    val backToStatus = { route = AirRoute.STATUS }
    val preferences = state.settings
    when (route) {
        AirRoute.TOKEN -> TokenPage(state, actions, backToStatus)
        AirRoute.MODE -> ChoicePage(
            "Monitoring mode", PollMode.entries.map(::modeTitle), preferences?.mode?.ordinal ?: -1,
            onDismiss = backToStatus,
            footer = "Live monitors in the background. Saver checks periodically. Off fetches only when you open or refresh this page.",
            onSelect = { actions.mode(PollMode.entries[it]) },
        )
        AirRoute.STATUS -> PageScaffold("Air alerts", onBack, actions = {
            if (preferences?.hasToken == true) {
                HeaderAction(Glyph.REFRESH, "Refresh air alerts", actions.refresh)
            }
        }) {
            val checked = state.snapshot?.checkedAt?.atZone(outageZone)?.format(checkTime)
            val current = currentAirStatus(state)
            val title = when (current) {
                AirAlertState.ACTIVE -> "Air alert reported"
                AirAlertState.PARTIAL -> "Partial air alert reported"
                AirAlertState.NO_ALERT_REPORTED -> "No air alert reported"
                else -> "Current status unavailable"
            }
            val detail = when {
                current != null -> "Checked $checked"
                preferences == null || state.source == SourceStatus.CHECKING && preferences.hasToken -> "Checking alert status"
                !preferences.hasToken -> "Add an alerts.in.ua token to check this region"
                state.source == SourceStatus.UNAUTHORIZED -> "The provider rejected the token"
                state.source == SourceStatus.RATE_LIMITED -> "The provider is limiting requests"
                state.source == SourceStatus.UNAVAILABLE -> "Could not contact the provider"
                else -> "Refresh to check the current status"
            }
            FamilyGroup("Khmelnytska oblast", listOf(
                { place -> FamilyRow(place, title, detail, danger = current == AirAlertState.ACTIVE ||
                    current == AirAlertState.PARTIAL) },
                { place -> FamilyRow(place, "alerts.in.ua", if (current == null && checked != null && preferences?.hasToken == true)
                    "Last checked $checked" else null) },
            ))
            FamilyGroup("Monitoring", listOf(
                { place -> FamilyRow(place, "API token", if (preferences?.hasToken == true) "Configured" else "Add token",
                    enabled = preferences != null, onClick = { route = AirRoute.TOKEN }) },
                { place -> FamilyRow(place, "Mode", preferences?.mode?.let(::modeTitle),
                    enabled = preferences?.hasToken == true, onClick = { route = AirRoute.MODE }) },
                { place -> FamilyRow(place, "Notifications", if (state.notifications) "Allowed" else "Allow notifications",
                    onClick = actions.notifications) },
                { place -> SwitchRow(place, "Use alarm sound", "Use the device's alarm audio for air alerts",
                    checked = preferences?.alarmStream == true, enabled = preferences?.hasToken == true,
                    onChange = actions.alarmSound) },
            ))
            Text("Follow official warnings and local instructions.", Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

internal fun currentAirStatus(state: AirScreenState): AirAlertState? {
    val settings = state.settings ?: return null
    val snapshot = state.snapshot ?: return null
    if (!settings.hasToken || state.source != SourceStatus.AVAILABLE || !snapshot.isFresh(state.now, settings.mode)) return null
    return snapshot.states[AlertPolling.KH_MELNYTSKA_UID]?.takeUnless { it == AirAlertState.UNKNOWN }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun TokenPage(state: AirScreenState, actions: AirScreenActions, onBack: () -> Unit) {
    var token by remember { mutableStateOf("") }
    var confirmRemove by rememberSaveable { mutableStateOf(false) }
    val cleaned = token.trim()
    val valid = cleaned.length in 1..1024 && cleaned.all { it in '!'..'~' }
    if (confirmRemove) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text("Remove token?") },
            text = { Text("Air monitoring stops and local alert history is cleared.") },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = {
                    confirmRemove = false
                    actions.token(null)
                }) { Text("Remove") }
            },
            dismissButton = {
                androidx.compose.material3.TextButton(onClick = { confirmRemove = false }) { Text("Cancel") }
            },
        )
    }
    PageScaffold("API token", onBack, modifier = Modifier.imePadding()) {
        OutlinedTextField(token, { token = it }, Modifier.fillMaxWidth(),
            label = { Text("alerts.in.ua token") }, singleLine = true, isError = state.tokenError,
            enabled = !state.updatingToken, visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            supportingText = {
                Text(if (state.tokenError) "Could not update the token." else "Your token is encrypted on this device.")
            })
        Button(
            enabled = valid && !state.updatingToken,
            shapes = ButtonDefaults.shapes(),
            onClick = { actions.token(cleaned); token = "" },
        ) { Text(if (state.updatingToken) "Saving" else "Save token") }
        FamilyRow(RowPlace.Alone, "Request a token", "Open alerts.in.ua", onClick = actions.requestToken)
        if (state.settings?.hasToken == true) {
            FamilyRow(RowPlace.Alone, "Remove token", "Stop air monitoring", enabled = !state.updatingToken, danger = true,
                onClick = { confirmRemove = true })
        }
    }
}

private fun modeTitle(mode: PollMode): String = when (mode) {
    PollMode.LIVE -> "Live"
    PollMode.SAVER -> "Saver"
    PollMode.OFF -> "Off"
}

private val checkTime = DateTimeFormatter.ofPattern("d MMM, HH:mm", Locale.ENGLISH)
