package ua.olex.alerts

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import ua.olex.alerts.data.AlertHistory
import ua.olex.alerts.data.AirSnapshot
import ua.olex.alerts.data.AlertSettings
import ua.olex.alerts.data.PollMode
import ua.olex.alerts.data.QueueSchedule
import ua.olex.alerts.data.SourceStatus
import ua.olex.family.FamilyNavBar
import ua.olex.family.NavItem

/** Everything the screens show, gathered in one place so every tab reads the same moment. */
internal data class AppState(
    val schedule: ScheduleState,
    val air: AirSnapshot? = null,
    val airStatus: SourceStatus = SourceStatus.CHECKING,
    val history: AlertHistory? = null,
    val pastSchedules: List<QueueSchedule> = emptyList(),
    val versionName: String = "",
)

internal class AppActions(
    val schedule: ScheduleActions,
    val onRefreshAir: () -> Unit,
    /** Returns an error message, or null when the token was saved. */
    val onSaveToken: (String) -> String?,
    val onRemoveToken: () -> Unit,
    val onMode: (PollMode) -> Unit,
    val onCharge: (Int) -> Unit,
    val onAlarmStream: (Boolean) -> Unit,
    val onNeighbours: (Boolean) -> Unit,
    val onWeekShift: (Boolean) -> Unit,
    val onFridayOffset: (Int) -> Unit,
    val onClassReminders: (Boolean) -> Unit,
    val onTestAlert: () -> Unit,
    val onBattery: () -> Unit,
    val onOpenUrl: (String) -> Unit,
)

internal enum class Tab { NOW, CLASSES, MAP, SCHEDULE, HISTORY }
internal enum class Overlay { SETTINGS, TOKEN, MODE, CHARGE, QUEUE }

/** The five tabs and the settings pages above them. */
@Composable
internal fun AlertsApp(state: AppState, actions: AppActions, modifier: Modifier = Modifier, initialTab: Tab = Tab.NOW, initialOverlay: Overlay? = null) {
    var tab by rememberSaveable { mutableIntStateOf(initialTab.ordinal) }
    var overlay by rememberSaveable { mutableStateOf(initialOverlay) }
    val items = androidx.compose.runtime.remember { listOf(NavItem("Now", "notifications"), NavItem("Classes", "schedule"), NavItem("Map", "map"), NavItem("Power", "bolt"), NavItem("History", "history")) }
    val nav: @Composable () -> Unit = { FamilyNavBar(items, tab, { tab = it }) }
    val back = { overlay = if (overlay == Overlay.TOKEN || overlay == Overlay.MODE || overlay == Overlay.CHARGE || overlay == Overlay.QUEUE) Overlay.SETTINGS else null }
    when (overlay) {
        Overlay.SETTINGS -> SettingsPage(state, actions, { overlay = it }, { overlay = null })
        Overlay.TOKEN -> TokenPage(state.schedule.settings?.hasToken == true, actions, back)
        Overlay.MODE -> ModePage(state.schedule.settings?.mode ?: PollMode.OFF, { actions.onMode(it) }, back)
        Overlay.CHARGE -> ChargePage(state.schedule.settings?.chargeThreshold ?: 50, { actions.onCharge(it) }, back)
        Overlay.QUEUE -> androidx.compose.runtime.key("queue") {
            val queues = ua.olex.alerts.model.QueueId.all
            ua.olex.family.ChoicePage("Outage subqueue", queues.map { it.toString() }, state.schedule.settings?.queue?.let { queues.indexOf(it) } ?: -1, back,
                "Match the subqueue shown by Khmelnytskoblenergo for your address.") { actions.schedule.onQueue(queues[it]) }
        }
        null -> when (Tab.entries[tab]) {
            Tab.NOW -> NowScreen(state, actions, nav, { overlay = Overlay.SETTINGS }, { tab = Tab.SCHEDULE.ordinal }, { tab = Tab.CLASSES.ordinal }, modifier)
            Tab.CLASSES -> ClassesScreen(state, actions, nav, modifier)
            Tab.MAP -> MapScreen(state, nav, modifier)
            Tab.SCHEDULE -> ScheduleApp(state.schedule, actions.schedule, modifier, bottomBar = nav)
            Tab.HISTORY -> HistoryScreen(state, nav, { overlay = Overlay.SETTINGS }, modifier)
        }
    }
}
