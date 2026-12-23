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
import androidx.compose.ui.layout.onSizeChanged
import ua.olex.alerts.data.AlertHistory
import ua.olex.alerts.data.AirSnapshot
import ua.olex.alerts.data.PollMode
import ua.olex.alerts.data.SourceStatus
import ua.olex.family.FamilyNavBar
import ua.olex.family.NavItem
import ua.olex.family.Load

/** Everything the screens show, gathered in one place so every tab reads the same moment. */
internal data class AppState(
    val schedule: ScheduleState,
    val air: AirSnapshot? = null,
    val airStatus: SourceStatus = SourceStatus.CHECKING,
    val historyRead: Load<AlertHistory?> = Load.Loading,
    val versionName: String = "",
    val timetable: ua.olex.alerts.model.Timetable = ua.olex.alerts.model.Timetable.builtIn,
    val outlook: ua.olex.alerts.model.OutlookModel? = null,
    val observed: ua.olex.alerts.model.ObservedLog = ua.olex.alerts.model.ObservedLog(),
    val reports: ua.olex.alerts.data.ReportSnapshot = ua.olex.alerts.data.ReportSnapshot(),
    val battery: ua.olex.alerts.model.BatteryLog = ua.olex.alerts.model.BatteryLog(),
    /** Optional district details from alerts.in.ua. */
    val detail: ua.olex.alerts.model.AlertDetail? = null,
    val historyStatus: SourceStatus = SourceStatus.CHECKING,
    val timetableFile: ua.olex.alerts.model.TimetableData? = null,
    val pushConfigured: Boolean = true,
    val pushSpeed: Load<PushSpeed> = Load.Loading,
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
    /** Reads the NEPTUN reports via the relay (called while the map is open). */
    val onRefreshThreats: suspend () -> Unit,
    val onRaion: (String) -> Unit,
    val onWeekShift: (Boolean) -> Unit,
    val onFridayOffset: (Int) -> Unit,
    val onClassReminders: (Boolean) -> Unit,
    /** Opens the system file picker for a timetable file. */
    val onPickTimetable: () -> Unit,
    val onImportTimetable: (ua.olex.alerts.model.TimetableData) -> Unit,
    val onDismissTimetable: () -> Unit,
    val onResetTimetable: () -> Unit,
    val onTestAlert: () -> Unit,
    /** Opens the alert channel's settings, where Do Not Disturb can be overridden. */
    val onDoNotDisturb: () -> Unit,
    val onBattery: () -> Unit,
    val onOpenUrl: (String) -> Unit,
    val onNano: (Boolean) -> Unit = {},
    val onShowBrief: (Boolean) -> Unit = {},
    val onSpeedTest: (Boolean) -> Unit = {},
    val onShareSpeed: () -> Unit = {},
)

internal enum class Tab { NOW, MAP, SCHEDULE, CLASSES }
internal enum class Overlay { SETTINGS, REGION, ALERTS, REMINDERS, ABOUT, TOKEN, MODE, CHARGE, QUEUE, QUEUE_LIST, TIMETABLE, IMPORT_TIMETABLE, RAION, OUTLOOK, HISTORY, JOURNAL, ASK, NANO, PUSH_SPEED }

internal data class EntryPoint(val tab: Tab, val day: Int = 0)

internal fun alertsNavItems(shortLabels: Boolean = false) = listOf(
    NavItem("Now", "notifications", replayOnTap = true),
    NavItem("Map", "radar", replayOnTap = true),
    NavItem("Power", "emoji_objects", replayOnTap = true),
    NavItem(if (shortLabels) "Class" else "Classes", "school", replayOnTap = true),
)

/** The main destinations and their detail pages. */
@Composable
internal fun AlertsApp(state: AppState, actions: AppActions, modifier: Modifier = Modifier, messages: ua.olex.family.Messages = androidx.compose.runtime.remember { ua.olex.family.Messages() }, initialTab: Tab = Tab.NOW, initialOverlay: Overlay? = null, initialDay: Int = 0,
    pendingEntry: EntryPoint? = null, onEntryHandled: () -> Unit = {},
) {
    var savedTab by rememberSaveable { mutableIntStateOf(initialTab.ordinal) }
    val tab = savedTab.takeIf { it in Tab.entries.indices } ?: Tab.MAP.ordinal
    var overlay by rememberSaveable { mutableStateOf(initialOverlay) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val shortLabels = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width <
        density.density * density.fontScale * 184f
    // Keep the map background and bounded text layouts across visits.
    val mapLabels = androidx.compose.ui.text.rememberTextMeasurer(cacheSize = 128)
    val mapBackdrop = rememberMapBackdrop(state, tab == Tab.NOW.ordinal && overlay == null, mapLabels)
    val items = androidx.compose.runtime.remember(shortLabels) { alertsNavItems(shortLabels) }
    androidx.activity.compose.BackHandler(enabled = overlay == null && tab != Tab.NOW.ordinal) { savedTab = Tab.NOW.ordinal }
    val palette = androidx.compose.material3.MaterialTheme.colorScheme
    val navigationPalette = androidx.compose.runtime.remember(palette) { palette.copy(surfaceContainer = palette.surfaceContainerHigh) }
    // The bar's real height, gesture inset included: with a large font its labels wrap to two lines and it grows past 64 dp.
    var navHeight by androidx.compose.runtime.remember { mutableIntStateOf(0) }
    val nav: @Composable () -> Unit = {
        androidx.compose.material3.MaterialTheme(colorScheme = navigationPalette) {
            androidx.compose.foundation.layout.Box(Modifier.onSizeChanged { navHeight = it.height }) {
                FamilyNavBar(items, tab, { savedTab = it })
            }
        }
    }
    // Tab taps restore the previous visit. A specific event opens a fresh visit to just that destination.
    val tabs = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    var visits by rememberSaveable { mutableStateOf(IntArray(Tab.entries.size)) }
    var powerDay by rememberSaveable { mutableIntStateOf(initialDay) }
    fun tabKey(index: Int) = Tab.entries[index].name + visits[index]
    fun visit(destination: Tab, day: Int = 0) {
        val index = destination.ordinal
        tabs.removeState(tabKey(index))
        visits = visits.copyOf().also { it[index]++ }
        if (destination == Tab.SCHEDULE) powerDay = day
        overlay = null
        savedTab = index
    }
    androidx.compose.runtime.LaunchedEffect(pendingEntry) {
        if (pendingEntry != null) {
            visit(pendingEntry.tab, pendingEntry.day)
            onEntryHandled()
        }
    }
    var timetableFromRoot by rememberSaveable { mutableStateOf(false) }
    var nanoFromSettings by rememberSaveable { mutableStateOf(false) }
    var tokenParent by rememberSaveable { mutableStateOf<Overlay?>(Overlay.ALERTS) }
    fun open(destination: Overlay) {
        if (destination == Overlay.TOKEN && overlay != Overlay.TOKEN) tokenParent = overlay
        if (destination == Overlay.NANO) nanoFromSettings = overlay == Overlay.SETTINGS
        if (destination == Overlay.TIMETABLE) timetableFromRoot = overlay == null
        overlay = destination
    }
    fun parent(page: Overlay?): Overlay? = when (page) {
        Overlay.NANO -> if (nanoFromSettings) Overlay.SETTINGS else null
        Overlay.QUEUE_LIST -> Overlay.QUEUE
        Overlay.QUEUE, Overlay.RAION -> Overlay.REGION
        Overlay.TOKEN -> tokenParent
        Overlay.MODE, Overlay.PUSH_SPEED -> Overlay.ALERTS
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
                Overlay.ASK -> AskPage(state, back, shown == overlay)
                Overlay.NANO -> NanoPage(state.schedule.settings?.nanoEnabled == true, actions, back, shown == overlay)
                Overlay.SETTINGS -> SettingsPage(state, actions, ::open, { overlay = null })
                Overlay.REGION -> RegionPage(state, ::open, back)
                Overlay.ALERTS -> AlertsSettingsPage(state, actions, ::open, back)
                Overlay.REMINDERS -> RemindersPage(state, actions, ::open, back)
                Overlay.ABOUT -> AboutPage(state, back)
                Overlay.TIMETABLE -> TimetablePage(state, actions, ::open, back)
                Overlay.IMPORT_TIMETABLE -> Unit
                Overlay.JOURNAL -> JournalPage(back) { actions.schedule.onOpenUrl("https://isu1.khmnu.edu.ua/isu/") }
                Overlay.HISTORY -> LocalPage(state.historyRead, "Alert history", "Reading saved alert history", messages, back) { history ->
                    HistoryScreen(state, history, back, { open(Overlay.OUTLOOK) }, actions.onRefreshAir,
                        onToken = { open(Overlay.TOKEN) })
                }
                Overlay.OUTLOOK -> OutlookPage(state, back)
                Overlay.RAION -> androidx.compose.runtime.key("raion") {
                    val raions = HOME_RAIONS
                    ua.olex.family.ChoicePage("Your raion", raions.map { it.raionShort() + " raion" }, raions.indexOf(state.schedule.settings?.raion).takeIf { it >= 0 } ?: 0, back,
                        if (state.schedule.settings?.nearbyFull == true) "Sound is also enabled for other raions in your oblast."
                        else "You get a full alert for your raion and a quiet notice for other raions in your oblast.") { actions.onRaion(raions[it]) }
                }
                Overlay.TOKEN -> TokenPage(state.schedule.settings?.hasToken == true, actions, back)
                Overlay.MODE -> ModePage(state, { actions.onMode(it) }, actions.onSmartPolling, back)
                Overlay.PUSH_SPEED -> LocalPage(state.pushSpeed, "Push speed", "Reading the push log", messages, back) { PushSpeedPage(it, state, actions, back) }
                Overlay.CHARGE -> ChargePage(state.schedule.settings?.chargeThreshold ?: 50, { actions.onCharge(it) }, back)
                Overlay.QUEUE -> QueuePage(state.schedule.settings?.queue, actions.schedule.address, actions.schedule.onQueue, { overlay = Overlay.QUEUE_LIST }, back)
                Overlay.QUEUE_LIST -> SubqueueList(state.schedule.settings?.queue, actions.schedule.onQueue, back)
                null -> {
                    androidx.compose.foundation.layout.Column(Modifier.fillMaxSize()) {
                        androidx.compose.foundation.layout.Box(Modifier.weight(1f).consumeWindowInsets(WindowInsets.navigationBars)) {
                            tabs.SaveableStateProvider(tabKey(tab)) {
                                val none: @Composable () -> Unit = {}
                                when (Tab.entries[tab]) {
                                    Tab.NOW -> NowScreen(state, actions, none, { open(Overlay.SETTINGS) },
                                        { visit(Tab.SCHEDULE) }, { visit(Tab.CLASSES) }, onMap = { visit(Tab.MAP) },
                                        onManageToken = { open(Overlay.TOKEN) }, onAsk = { open(Overlay.ASK) },
                                        visible = overlay == null)
                                    Tab.CLASSES -> ClassesScreen(state, actions, none, { open(Overlay.TIMETABLE) }, { open(Overlay.JOURNAL) })
                                    Tab.MAP -> MapScreen(state, actions, none, mapLabels, mapBackdrop, onHistory = { open(Overlay.HISTORY) })
                                    Tab.SCHEDULE -> LocalPage(state.schedule.current, "Power", "Reading saved schedules", messages) {
                                        ScheduleApp(state.schedule, actions.schedule, initialDay = powerDay, messages = messages,
                                            dayBrief = { tomorrow -> BriefDay(state, tomorrow) })
                                    }
                                }
                            }
                        }
                        nav()
                    }
                }
            }
        }
        // Messages sit 8 dp above the tab bar as measured; before the first measurement, and over pages without the bar, as before.
        val aboveBar = overlay == null && navHeight > 0
        ua.olex.family.MessageHost(messages,
            if (aboveBar) with(androidx.compose.ui.platform.LocalDensity.current) { navHeight.toDp() } + 8.dp
            else (if (overlay == null) 64.dp else 0.dp) + 8.dp,
            if (aboveBar) Modifier.fillMaxSize() else Modifier.fillMaxSize().navigationBarsPadding())
        ImportTimetableSheet(overlay == Overlay.IMPORT_TIMETABLE, state.timetableFile, actions) {
            actions.onDismissTimetable()
            if (overlay == Overlay.IMPORT_TIMETABLE) back()
        }
    }
}
