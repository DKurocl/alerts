package ua.olex.alerts

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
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

internal enum class Tab { NOW, CLASSES, MAP, SCHEDULE, HISTORY }
internal enum class Overlay { SETTINGS, TOKEN, MODE, CHARGE, QUEUE, QUEUE_LIST, TIMETABLE, IMPORT_TIMETABLE, RAION, OUTLOOK }

/** The five tabs and the settings pages above them. */
@Composable
internal fun AlertsApp(state: AppState, actions: AppActions, modifier: Modifier = Modifier, messages: ua.olex.family.Messages = androidx.compose.runtime.remember { ua.olex.family.Messages() }, initialTab: Tab = Tab.NOW, initialOverlay: Overlay? = null, initialDay: Int = 0) {
    var tab by rememberSaveable { mutableIntStateOf(initialTab.ordinal) }
    var overlay by rememberSaveable { mutableStateOf(initialOverlay) }
    val items = androidx.compose.runtime.remember { listOf(NavItem("Now", "notifications"), NavItem("Classes", "schedule"), NavItem("Map", "map"), NavItem("Power", "bolt"), NavItem("History", "history")) }
    val nav: @Composable () -> Unit = { FamilyNavBar(items, tab, { tab = it }) }
    // Which way the next page arrives: deeper pages from the end, shallower ones from the start, another tab fades through.
    fun depth(o: Overlay?) = when (o) { null -> 0; Overlay.SETTINGS, Overlay.OUTLOOK -> 1; Overlay.QUEUE_LIST, Overlay.IMPORT_TIMETABLE -> 3; else -> 2 }
    val level = depth(overlay)
    var lastLevel by androidx.compose.runtime.remember { mutableIntStateOf(level) }
    var lastTab by androidx.compose.runtime.remember { mutableIntStateOf(tab) }
    val enter = when { level > lastLevel -> ua.olex.family.PageEnter.FORWARD; level < lastLevel -> ua.olex.family.PageEnter.BACK; tab != lastTab -> ua.olex.family.PageEnter.THROUGH; else -> null }
    androidx.compose.runtime.SideEffect { lastLevel = level; lastTab = tab }
    val back = { overlay = when (overlay) { Overlay.QUEUE_LIST -> Overlay.QUEUE; Overlay.TOKEN, Overlay.MODE, Overlay.CHARGE, Overlay.QUEUE, Overlay.TIMETABLE, Overlay.RAION -> Overlay.SETTINGS; Overlay.OUTLOOK -> null; Overlay.IMPORT_TIMETABLE -> Overlay.TIMETABLE; else -> null } }
    // Predictive Back: while the gesture is held the page shrinks and slides toward the edge it came from; letting go commits and the page
    // before it arrives, pulling back cancels and it springs back.
    val drag = androidx.compose.runtime.remember { androidx.compose.animation.core.Animatable(0f) }
    var fromRight by androidx.compose.runtime.remember { mutableStateOf(false) }
    androidx.activity.compose.PredictiveBackHandler(enabled = overlay != null) { events ->
        try {
            events.collect { e -> fromRight = e.swipeEdge == androidx.activity.BackEventCompat.EDGE_RIGHT; drag.snapTo(e.progress) }
            back()
            drag.snapTo(0f)
        } catch (c: kotlin.coroutines.cancellation.CancellationException) {
            drag.animateTo(0f, androidx.compose.animation.core.spring(dampingRatio = 0.8f, stiffness = 500f))
            throw c
        }
    }
    val travel = with(androidx.compose.ui.platform.LocalDensity.current) { 32.dp.toPx() }
    androidx.compose.foundation.layout.Box(modifier.fillMaxSize()) {
    androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().graphicsLayer {
        val p = drag.value
        val k = 1f - 0.1f * p
        scaleX = k; scaleY = k
        translationX = p * travel * (if (fromRight) -1f else 1f)
        shape = androidx.compose.foundation.shape.RoundedCornerShape((28 * p).dp)
        clip = p > 0f
    }) {
    androidx.compose.runtime.CompositionLocalProvider(ua.olex.family.LocalPageEnter provides enter, ua.olex.family.LocalBackHost provides true) { when (overlay) {
        Overlay.SETTINGS -> SettingsPage(state, actions, { overlay = it }, { overlay = null })
        Overlay.TIMETABLE -> TimetablePage(state, actions, { overlay = it }, back)
        Overlay.IMPORT_TIMETABLE -> ImportTimetablePage(actions, back)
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
                "Match the subqueue shown by Khmelnytskoblenergo for your address.") { actions.schedule.onQueue(queues[it]); overlay = Overlay.SETTINGS }
        }
        // One bar under every tab, outside the pages: a page is replaced when the tab changes, and a bar inside it would be
        // replaced with it, drawn at once in its end state, so the pill and the icon gestures would never play.
        null -> androidx.compose.foundation.layout.Column(Modifier.fillMaxSize()) {
            // Fade through, as Material asks for the destinations of a bottom bar: the page you leave fades out first (90 ms),
            // then the new one fades in as it grows from 92 % (210 ms). The bar stays where it is. The pages draw themselves
            // in once, so a tab page asks for no arrival of its own.
            val still = ua.olex.family.LocalPowerSave.current
            val decelerate = androidx.compose.animation.core.CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
            val accelerate = androidx.compose.animation.core.CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)
            androidx.compose.animation.AnimatedContent(
                targetState = tab,
                modifier = Modifier.weight(1f).background(ua.olex.family.Surfaces.page).consumeWindowInsets(WindowInsets.navigationBars),
                transitionSpec = {
                    if (still) androidx.compose.animation.EnterTransition.None togetherWith androidx.compose.animation.ExitTransition.None
                    else (androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(210, 90, decelerate)) +
                        androidx.compose.animation.scaleIn(androidx.compose.animation.core.tween(210, 90, decelerate), initialScale = 0.92f)) togetherWith
                        androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(90, 0, accelerate))
                },
                label = "tab",
            ) { shown ->
                val none: @Composable () -> Unit = {}
                androidx.compose.runtime.CompositionLocalProvider(ua.olex.family.LocalPageEnter provides ua.olex.family.PageEnter.NONE) {
                    when (Tab.entries[shown]) {
                        Tab.NOW -> NowScreen(state, actions, none, { overlay = Overlay.SETTINGS }, { tab = Tab.SCHEDULE.ordinal }, { tab = Tab.CLASSES.ordinal }, { overlay = Overlay.OUTLOOK })
                        Tab.CLASSES -> ClassesScreen(state, actions, none, { overlay = Overlay.TIMETABLE })
                        Tab.MAP -> MapScreen(state, actions, none)
                        Tab.SCHEDULE -> ScheduleApp(state.schedule, actions.schedule, initialDay = initialDay)
                        Tab.HISTORY -> HistoryScreen(state, none, { overlay = Overlay.SETTINGS })
                    }
                }
            }
            nav()
        }
    } }
    }
    // Messages sit above the bottom bar on a tab, and above the system bar on a page.
    ua.olex.family.MessageHost(messages, (if (overlay == null) 64.dp else 0.dp) + 8.dp, Modifier.fillMaxSize().navigationBarsPadding())
    }
}
