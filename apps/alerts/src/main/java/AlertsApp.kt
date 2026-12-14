package ua.olex.alerts

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.ui.unit.dp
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
    val timetable: ua.olex.alerts.model.Timetable = ua.olex.alerts.model.Timetable.builtIn,
    val outlook: ua.olex.alerts.model.OutlookModel? = null,
    val observed: ua.olex.alerts.model.ObservedLog = ua.olex.alerts.model.ObservedLog(),
    val gridEvents: List<ua.olex.alerts.model.GridEvent> = emptyList(),
    val threats: List<ua.olex.alerts.model.Threat> = emptyList(),
    /** When the Air Force channel was last read; null before the first read. */
    val threatsReadAt: java.time.Instant? = null,
    val battery: ua.olex.alerts.model.BatteryLog = ua.olex.alerts.model.BatteryLog(),
    /** What the owner's alerts.in.ua token adds: hromada alerts, ground alerts, the threats behind each alert. Null without a token. */
    val detail: ua.olex.alerts.model.AlertDetail? = null,
    /** The Air Force channel's stand-downs, which clear older reports of their kind. */
    val standDowns: List<ua.olex.alerts.model.StandDown> = emptyList(),
    /** The relay's monitoring channels behind [threats]: how many it reads and how many answered lately; null for the Air Force channel alone. */
    val threatChannels: Pair<Int, Int>? = null,
    /** The relay did not answer with fresh targets: the map shows the Air Force channel alone. */
    val relayDown: Boolean = false,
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
    val onSmartPolling: (Boolean) -> Unit,
    val onNearbyFull: (Boolean) -> Unit,
    val onPowerBack: (Boolean) -> Unit,
    /** Reads the Air Force channel for the map (called while the map is open). */
    val onRefreshThreats: () -> Unit,
    /** The raion of the home oblast the owner is in. */
    val onRaion: (String) -> Unit,
    val onWeekShift: (Boolean) -> Unit,
    val onFridayOffset: (Int) -> Unit,
    val onClassReminders: (Boolean) -> Unit,
    /** Opens the system file picker for a timetable file. */
    val onPickTimetable: () -> Unit,
    /** Returns a message when the text is not a usable timetable, null once it is saved. */
    val onImportTimetable: (String) -> String?,
    val onResetTimetable: () -> Unit,
    val onTestAlert: () -> Unit,
    /** Opens the alert channel's settings, where Do Not Disturb can be overridden. */
    val onDoNotDisturb: () -> Unit,
    val onBattery: () -> Unit,
    val onOpenUrl: (String) -> Unit,
)

internal enum class Tab { NOW, MAP, SCHEDULE, CLASSES }
internal enum class Overlay { SETTINGS, REGION, ALERTS, REMINDERS, ABOUT, TOKEN, MODE, CHARGE, QUEUE, QUEUE_LIST, TIMETABLE, IMPORT_TIMETABLE, RAION, OUTLOOK, HISTORY, JOURNAL }

/** The main destinations and their detail pages. */
@Composable
internal fun AlertsApp(state: AppState, actions: AppActions, modifier: Modifier = Modifier, messages: ua.olex.family.Messages = androidx.compose.runtime.remember { ua.olex.family.Messages() }, initialTab: Tab = Tab.NOW, initialOverlay: Overlay? = null, initialDay: Int = 0) {
    var savedTab by rememberSaveable { mutableIntStateOf(initialTab.ordinal) }
    val tab = savedTab.takeIf { it in Tab.entries.indices } ?: Tab.MAP.ordinal
    var overlay by rememberSaveable { mutableStateOf(initialOverlay) }
    val items = androidx.compose.runtime.remember { listOf(NavItem("Now", "notifications", replayOnTap = true), NavItem("Map", "radar", replayOnTap = true), NavItem("Power", "emoji_objects", replayOnTap = true), NavItem("Classes", "school", replayOnTap = true)) }
    androidx.activity.compose.BackHandler(enabled = overlay == null && tab != Tab.NOW.ordinal) { savedTab = Tab.NOW.ordinal }
    val palette = androidx.compose.material3.MaterialTheme.colorScheme
    val navigationPalette = androidx.compose.runtime.remember(palette) { palette.copy(surfaceContainer = palette.surfaceContainerHigh) }
    val nav: @Composable () -> Unit = {
        androidx.compose.material3.MaterialTheme(colorScheme = navigationPalette) {
            FamilyNavBar(items, tab, { savedTab = it })
        }
    }
    var homeMapVisit by rememberSaveable { mutableIntStateOf(0) }
    var timetableFromRoot by rememberSaveable { mutableStateOf(false) }
    fun open(destination: Overlay) {
        if (destination == Overlay.TIMETABLE) timetableFromRoot = overlay == null
        overlay = destination
    }
    fun parent(page: Overlay?): Overlay? = when (page) {
        Overlay.QUEUE_LIST -> Overlay.QUEUE
        Overlay.QUEUE, Overlay.RAION -> Overlay.REGION
        Overlay.TOKEN, Overlay.MODE -> Overlay.ALERTS
        Overlay.CHARGE -> Overlay.REMINDERS
        Overlay.REGION, Overlay.ALERTS, Overlay.REMINDERS, Overlay.ABOUT -> Overlay.SETTINGS
        Overlay.TIMETABLE -> if (timetableFromRoot) null else Overlay.SETTINGS
        Overlay.OUTLOOK -> Overlay.HISTORY
        Overlay.IMPORT_TIMETABLE -> Overlay.TIMETABLE
        else -> null
    }
    fun depth(page: Overlay?): Int = if (page == null) 0 else 1 + depth(parent(page))
    val back = { overlay = parent(overlay) }
    val presented = if (overlay == Overlay.IMPORT_TIMETABLE) Overlay.TIMETABLE else overlay
    androidx.compose.foundation.layout.Box(modifier.fillMaxSize()) {
        ua.olex.family.PageHost(presented, ::parent, ::depth, back) { shown ->
            when (shown) {
                Overlay.SETTINGS -> SettingsPage(state, actions, ::open, { overlay = null })
                Overlay.REGION -> RegionPage(state, ::open, back)
                Overlay.ALERTS -> AlertsSettingsPage(state, actions, ::open, back)
                Overlay.REMINDERS -> RemindersPage(state, actions, ::open, back)
                Overlay.ABOUT -> AboutPage(state, back)
                Overlay.TIMETABLE -> TimetablePage(state, actions, ::open, back)
                Overlay.IMPORT_TIMETABLE -> Unit
                Overlay.JOURNAL -> JournalPage(back) { actions.schedule.onOpenUrl("https://isu1.khmnu.edu.ua/isu/") }
                Overlay.HISTORY -> HistoryScreen(state, back, { open(Overlay.OUTLOOK) })
                Overlay.OUTLOOK -> OutlookPage(state, back)
                Overlay.RAION -> androidx.compose.runtime.key("raion") {
                    val raions = HOME_RAIONS
                    ua.olex.family.ChoicePage("Your raion", raions.map { it.raionShort() + " raion" }, raions.indexOf(state.schedule.settings?.raion).takeIf { it >= 0 } ?: 0, back,
                        "An alert in your raion is the full alert. Another raion is a quiet notice.") { actions.onRaion(raions[it]) }
                }
                Overlay.TOKEN -> TokenPage(state.schedule.settings?.hasToken == true, actions, back)
                Overlay.MODE -> ModePage(state, { actions.onMode(it) }, actions.onSmartPolling, back)
                Overlay.CHARGE -> ChargePage(state.schedule.settings?.chargeThreshold ?: 50, { actions.onCharge(it) }, back)
                Overlay.QUEUE -> QueuePage(state.schedule.settings?.queue, actions.schedule.address, actions.schedule.onQueue, { overlay = Overlay.QUEUE_LIST }, back)
                Overlay.QUEUE_LIST -> androidx.compose.runtime.key("queue") {
                    val queues = ua.olex.alerts.model.QueueId.all
                    ua.olex.family.ChoicePage("Outage subqueue", queues.map { it.toString() }, state.schedule.settings?.queue?.let { queues.indexOf(it) } ?: -1, back,
                        "Match the subqueue shown by Khmelnytskoblenergo for your address.") { actions.schedule.onQueue(queues[it]) }
                }
                null -> {
                    val tabs = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
                    androidx.compose.foundation.layout.Column(Modifier.fillMaxSize()) {
                        androidx.compose.foundation.layout.Box(Modifier.weight(1f).consumeWindowInsets(WindowInsets.navigationBars)) {
                            tabs.SaveableStateProvider(Tab.entries[tab].name) {
                                val none: @Composable () -> Unit = {}
                                when (Tab.entries[tab]) {
                                    Tab.NOW -> NowScreen(state, actions, none, { open(Overlay.SETTINGS) },
                                        { savedTab = Tab.SCHEDULE.ordinal }, { savedTab = Tab.CLASSES.ordinal },
                                        onMap = { homeMapVisit++; savedTab = Tab.MAP.ordinal })
                                    Tab.CLASSES -> ClassesScreen(state, actions, none, { open(Overlay.TIMETABLE) }, { open(Overlay.JOURNAL) })
                                    Tab.MAP -> androidx.compose.runtime.key(homeMapVisit) {
                                        MapScreen(state, actions, none, onHistory = { open(Overlay.HISTORY) })
                                    }
                                    Tab.SCHEDULE -> ScheduleApp(state.schedule, actions.schedule, initialDay = initialDay)
                                }
                            }
                        }
                        nav()
                    }
                }
            }
        }
        ua.olex.family.MessageHost(messages, (if (overlay == null) 64.dp else 0.dp) + 8.dp,
            Modifier.fillMaxSize().navigationBarsPadding())
        ImportTimetableSheet(overlay == Overlay.IMPORT_TIMETABLE, actions, back)
    }
}
