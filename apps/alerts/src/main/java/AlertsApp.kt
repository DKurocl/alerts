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
import kotlinx.coroutines.launch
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

internal enum class Tab { NOW, MAP, SCHEDULE, CLASSES, HISTORY }
internal enum class Overlay { SETTINGS, REGION, ALERTS, REMINDERS, ABOUT, TOKEN, MODE, CHARGE, QUEUE, QUEUE_LIST, TIMETABLE, IMPORT_TIMETABLE, RAION, OUTLOOK }

/** The five tabs and the settings pages above them. */
@Composable
internal fun AlertsApp(state: AppState, actions: AppActions, modifier: Modifier = Modifier, messages: ua.olex.family.Messages = androidx.compose.runtime.remember { ua.olex.family.Messages() }, initialTab: Tab = Tab.NOW, initialOverlay: Overlay? = null, initialDay: Int = 0) {
    var tab by rememberSaveable { mutableIntStateOf(initialTab.ordinal) }
    var overlay by rememberSaveable { mutableStateOf(initialOverlay) }
    val items = androidx.compose.runtime.remember { listOf(NavItem("Now", "notifications"), NavItem("Map", "map"), NavItem("Power", "bolt"), NavItem("Classes", "schedule"), NavItem("History", "history")) }
    val nav: @Composable () -> Unit = { FamilyNavBar(items, tab, { tab = it }) }
    // Pages move as Material's shared axis (X): the page you leave slides a little toward the start and fades out, the next one slides in from
    // the end and fades in; going back is the same in reverse. Deeper pages have a higher depth.
    fun depth(o: Overlay?) = when (o) { null -> 0; Overlay.SETTINGS, Overlay.OUTLOOK, Overlay.TIMETABLE -> 1; Overlay.REGION, Overlay.ALERTS, Overlay.REMINDERS, Overlay.ABOUT -> 2; Overlay.QUEUE_LIST, Overlay.IMPORT_TIMETABLE -> 4; else -> 3 }
    // Where Back leads from each page.
    fun backFrom(o: Overlay?): Overlay? = when (o) { Overlay.QUEUE_LIST -> Overlay.QUEUE; Overlay.QUEUE, Overlay.RAION -> Overlay.REGION; Overlay.TOKEN, Overlay.MODE -> Overlay.ALERTS; Overlay.CHARGE -> Overlay.REMINDERS; Overlay.REGION, Overlay.ALERTS, Overlay.REMINDERS, Overlay.ABOUT, Overlay.TIMETABLE -> Overlay.SETTINGS; Overlay.OUTLOOK -> null; Overlay.IMPORT_TIMETABLE -> Overlay.TIMETABLE; else -> null }
    val back = { overlay = backFrom(overlay) }
    // The page for each place, so the one you are on and the one under it (while Back is held) are drawn by the same code.
    // Each place keeps its own state (scroll position, open sections) while it is out of sight, so Back returns to it as it was left.
    val holder = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    val pageFor: @Composable (Overlay?) -> Unit = { shown -> holder.SaveableStateProvider(shown?.name ?: "tabs") { when (shown) {
        Overlay.SETTINGS -> SettingsPage(state, actions, { overlay = it }, { overlay = null })
        Overlay.REGION -> RegionPage(state, { overlay = it }, back)
        Overlay.ALERTS -> AlertsSettingsPage(state, actions, { overlay = it }, back)
        Overlay.REMINDERS -> RemindersPage(state, actions, { overlay = it }, back)
        Overlay.ABOUT -> AboutPage(state, back)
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
                "Match the subqueue shown by Khmelnytskoblenergo for your address.") { actions.schedule.onQueue(queues[it]) }
        }
        // One bar under every tab, outside the pages: a page is replaced when the tab changes, and a bar inside it would be
        // replaced with it, drawn at once in its end state, so the pill and the icon gestures would never play.
        // The tabs keep their own Back: Power opens pages of its own (Statistics, Manual schedule, Subqueue) that handle it themselves.
        null -> androidx.compose.runtime.CompositionLocalProvider(ua.olex.family.LocalBackHost provides false) { androidx.compose.foundation.layout.Column(Modifier.fillMaxSize()) {
            // Fade through, as Material asks for the destinations of a bottom bar: the page you leave fades out first (90 ms),
            // then the new one fades in as it grows from 96 % (210 ms). The bar stays where it is. The pages draw themselves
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
                        androidx.compose.animation.scaleIn(androidx.compose.animation.core.tween(210, 90, decelerate), initialScale = 0.96f)) togetherWith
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
        }
    } } }
    // Predictive Back, as Android's own back-to-previous: while the gesture is held the page you are on shrinks to 90 % and follows the finger
    // (up to the margin of the edge it was pulled from, and a little up or down with it) with rounded corners, and the page before it is
    // already there under it. Letting go finishes it: the page shrinks further and fades away. Pulling back cancels: it springs home.
    val drag = androidx.compose.runtime.remember { androidx.compose.animation.core.Animatable(0f) }
    var fromRight by androidx.compose.runtime.remember { mutableStateOf(false) }
    val lift = androidx.compose.runtime.remember { androidx.compose.animation.core.Animatable(0f) }
    var leaving by androidx.compose.runtime.remember { mutableStateOf(false) }
    var skipSlide by androidx.compose.runtime.remember { mutableStateOf(false) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val still = ua.olex.family.LocalPowerSave.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    androidx.activity.compose.PredictiveBackHandler(enabled = overlay != null) { events ->
        var startY = Float.NaN
        try {
            events.collect { e ->
                fromRight = e.swipeEdge == androidx.activity.BackEventCompat.EDGE_RIGHT
                if (startY.isNaN()) startY = e.touchY
                lift.snapTo(e.touchY - startY)
                drag.snapTo(e.progress)
            }
            // Committed: finish the shrink and fade, then show the page before it without a slide of its own.
            leaving = true
            drag.animateTo(1.35f, androidx.compose.animation.core.tween(if (still) 1 else 180, easing = androidx.compose.animation.core.CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)))
            skipSlide = true
            back()
            drag.snapTo(0f); lift.snapTo(0f); leaving = false
        } catch (c: kotlin.coroutines.cancellation.CancellationException) {
            kotlinx.coroutines.coroutineScope {
                this.launch { drag.animateTo(0f, androidx.compose.animation.core.spring(dampingRatio = 0.8f, stiffness = 500f)) }
                this.launch { lift.animateTo(0f, androidx.compose.animation.core.spring(dampingRatio = 0.8f, stiffness = 500f)) }
            }
            throw c
        }
    }
    androidx.compose.runtime.LaunchedEffect(overlay) { if (skipSlide) { androidx.compose.runtime.withFrameNanos { }; skipSlide = false } }
    val peeking = drag.value > 0f
    val slide = with(density) { 30.dp.roundToPx() }
    val margin = with(density) { 8.dp.toPx() }
    val maxLift = with(density) { 40.dp.toPx() }
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    androidx.compose.foundation.layout.Box(modifier.fillMaxSize().background(ua.olex.family.Surfaces.page)) {
    androidx.compose.runtime.CompositionLocalProvider(ua.olex.family.LocalPageEnter provides ua.olex.family.PageEnter.NONE, ua.olex.family.LocalBackHost provides true) {
        // Under the page being pulled away: the one Back leads to.
        if (peeking) androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
            val target = backFrom(overlay)
            pageFor(target)
            // A little shade on the page under, lifting as the top one is pulled away, as Android draws it.
            androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.16f * (1f - drag.value.coerceIn(0f, 1f)))))
        }
        androidx.compose.foundation.layout.Box(Modifier.fillMaxSize().graphicsLayer {
            val p = drag.value.coerceAtLeast(0f)
            val pull = p.coerceAtMost(1f)
            val k = 1f - 0.1f * pull - (if (p > 1f) 0.2f * (p - 1f) else 0f)
            scaleX = k; scaleY = k
            // The scaled page leaves a gap at the edge it was pulled from, less the margin Android keeps.
            val room = (size.width * (1f - k) / 2f - margin).coerceAtLeast(0f)
            translationX = pull * room * (if (fromRight) -1f else 1f)
            translationY = (lift.value / maxLift).coerceIn(-1f, 1f) * (size.height / 20f) * pull
            alpha = if (p > 1f) (1f - (p - 1f) / 0.35f).coerceIn(0f, 1f) else 1f
            val corner = 28.dp.toPx() * pull
            shape = androidx.compose.foundation.shape.RoundedCornerShape(with(density) { corner.toDp() })
            clip = pull > 0f
        }.background(ua.olex.family.Surfaces.page)) {
            // Pages move as Material's shared axis (X): the page you leave slides a little toward the start and fades out, the next one slides
            // in from the end and fades in; going back is the same in reverse. Deeper pages have a higher depth.
            androidx.compose.animation.AnimatedContent(
                targetState = overlay,
                modifier = Modifier.fillMaxSize(),
                transitionSpec = {
                    val forward = depth(targetState) > depth(initialState)
                    val sign = (if (forward) 1 else -1) * (if (rtl) -1 else 1)
                    if (still || skipSlide || depth(targetState) == depth(initialState)) androidx.compose.animation.EnterTransition.None togetherWith androidx.compose.animation.ExitTransition.None
                    else (androidx.compose.animation.slideInHorizontally(androidx.compose.animation.core.tween(300, 0, androidx.compose.animation.core.CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f))) { sign * slide } +
                        androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(210, 90, androidx.compose.animation.core.LinearOutSlowInEasing))) togetherWith
                        (androidx.compose.animation.slideOutHorizontally(androidx.compose.animation.core.tween(300, 0, androidx.compose.animation.core.CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f))) { -sign * slide } +
                            androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(90, 0, androidx.compose.animation.core.LinearEasing)))
                },
                label = "page",
            ) { shown -> pageFor(shown) }
        }
    }
    // Messages sit above the bottom bar on a tab, and above the system bar on a page.
    ua.olex.family.MessageHost(messages, (if (overlay == null) 64.dp else 0.dp) + 8.dp, Modifier.fillMaxSize().navigationBarsPadding())
    }
}
