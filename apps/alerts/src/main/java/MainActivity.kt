package ua.olex.alerts

import android.Manifest
import android.app.AlarmManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import ua.olex.alerts.data.AirSnapshot
import ua.olex.alerts.data.AlertHistory
import ua.olex.alerts.data.AlertSettings
import ua.olex.alerts.data.AlertsRepository
import ua.olex.alerts.data.PollMode
import ua.olex.alerts.data.QueueSchedule
import ua.olex.alerts.data.SourceStatus
import ua.olex.alerts.data.toDays
import ua.olex.alerts.model.ManualSchedule
import ua.olex.alerts.model.OutageKind
import ua.olex.alerts.model.QueueId
import ua.olex.alerts.model.ScheduledPower
import ua.olex.alerts.model.ScheduleFormatException
import ua.olex.alerts.model.outageZone
import ua.olex.alerts.model.scheduledPowerAt
import ua.olex.family.FamilyNavBar
import ua.olex.family.FamilyTheme
import ua.olex.family.NavItem
import ua.olex.family.RevealState
import ua.olex.family.SplashHandoff
import ua.olex.family.splashReveal
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

class MainActivity : ComponentActivity() {
    private val repository by lazy { AlertsRepository.Provider.get(this) }
    private var now by mutableStateOf(Instant.now())
    private var settings by mutableStateOf<AlertSettings?>(null)
    private var schedules by mutableStateOf(emptyList<QueueSchedule>())
    private var source by mutableStateOf(SourceStatus.CHECKING)
    private var refreshing by mutableStateOf(false)
    private var access by mutableStateOf(ReminderAccess())
    private var refreshJob: Job? = null
    private var mutationJob: Job? = null
    private var tab by mutableStateOf(AlertsTab.NOW)
    private var airStatus by mutableStateOf(SourceStatus.CHECKING)
    private var airSnapshot by mutableStateOf<AirSnapshot?>(null)
    private var airRefreshJob: Job? = null
    private var updatingToken by mutableStateOf(false)
    private var tokenError by mutableStateOf(false)
    private var airHistory by mutableStateOf<AlertHistory?>(null)
    private var outageHistory by mutableStateOf(emptyList<QueueSchedule>())
    private var historyState by mutableStateOf(HistoryState.WAITING)
    private var historyJob: Job? = null

    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        readAccess()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        tab = AlertsTab.entries.getOrElse(savedInstanceState?.getInt("tab") ?: 0) { AlertsTab.NOW }
        val reveal = RevealState(start = if (savedInstanceState == null) 0f else 1f)
        SplashHandoff.install(this, reveal)
        window.decorView.postDelayed({ if (reveal.value < 1f) reveal.value = 1f }, 1500)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    repository.preferences.settings.collect {
                        val gainedToken = settings?.hasToken != true && it.hasToken
                        settings = it
                        if (gainedToken && tab == AlertsTab.HISTORY) refreshHistory()
                    }
                }
                launch { repository.scheduleStatus.collect { source = it } }
                launch { repository.alertStatus.collect { airStatus = it } }
                launch { repository.history(AlertPolling.KH_MELNYTSKA_UID).collect { airHistory = it } }
                launch {
                    combine(repository.currentAir, repository.preferences.settings) { snapshot, preferences ->
                        snapshot to preferences.mode
                    }.collectLatest { (snapshot, mode) ->
                        now = Instant.now()
                        airSnapshot = snapshot
                        if (snapshot?.isFresh(now, mode) == true) {
                            delay(Duration.between(now, snapshot.expiresAt(mode)).toMillis() + 1)
                            now = Instant.now()
                        }
                    }
                }
                launch {
                    var observedDay: LocalDate? = null
                    var subscription: Job? = null
                    while (true) {
                        now = Instant.now()
                        val day = now.atZone(outageZone).toLocalDate()
                        if (day != observedDay) {
                            observedDay = day
                            subscription?.cancel()
                            subscription = launch {
                                launch { repository.schedules(day).collect { schedules = it } }
                                launch { repository.outageHistory(day).collect { outageHistory = it } }
                            }
                            refresh()
                        }
                        delay(60_000L - Math.floorMod(now.toEpochMilli(), 60_000L))
                    }
                }
            }
        }
        setContent {
            FamilyTheme {
                val saveable = rememberSaveableStateHolder()
                val air = AirScreenState(now, settings, airStatus, airSnapshot, access.notifications,
                    updatingToken, tokenError, airHistory, historyState)
                val navigation: @Composable () -> Unit = {
                    FamilyNavBar(AlertsTab.items, tab.ordinal, { selectTab(AlertsTab.entries[it]) })
                }
                Box(Modifier.fillMaxSize().splashReveal(reveal)) {
                    saveable.SaveableStateProvider(tab.name) {
                        when (tab) {
                            AlertsTab.NOW -> AirAlertsScreen(
                                state = air,
                                actions = airActions(),
                                onBack = null,
                                bottomBar = navigation,
                                powerSummary = powerSummary(),
                                nextOutage = nextOutage(),
                            )
                            AlertsTab.MAP -> AirMapScreen(air, onBack = null, bottomBar = navigation)
                            AlertsTab.SCHEDULE -> ScheduleApp(
                                state = ScheduleState(now, settings, schedules, source, refreshing, access),
                                actions = scheduleActions(),
                                bottomBar = navigation,
                                title = "Schedule",
                            )
                            AlertsTab.HISTORY -> AirHistoryScreen(air, ::refreshHistory, onBack = null,
                                bottomBar = navigation, outageRows = outageHistory)
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        readAccess()
        refresh()
        refreshActiveTab()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("tab", tab.ordinal)
        super.onSaveInstanceState(outState)
    }

    private fun selectTab(value: AlertsTab) {
        if (tab == value) return
        tab = value
        refreshActiveTab()
    }

    private fun refreshActiveTab() {
        when (tab) {
            AlertsTab.NOW, AlertsTab.MAP -> refreshAir()
            AlertsTab.HISTORY -> refreshHistory()
            AlertsTab.SCHEDULE -> Unit
        }
    }

    private fun airActions() = AirScreenActions(
        refresh = ::refreshAir,
        token = ::updateToken,
        mode = { mode -> change {
            if (repository.preferences.snapshot().hasToken) {
                repository.preferences.setMode(mode)
                AlertPolling.applyMode(this, mode)
            }
        } },
        alarmSound = { enabled -> change { repository.preferences.setAlarmStream(enabled) } },
        notifications = ::requestNotifications,
        requestToken = { openSettings(Intent(Intent.ACTION_VIEW, "https://alerts.in.ua/api-request".toUri())) },
        refreshHistory = ::refreshHistory,
    )

    private fun scheduleActions() = ScheduleActions(
        onRefresh = ::refresh,
        onQueue = { queue -> change { repository.preferences.setQueue(queue) } },
        onSaveManual = ::saveManual,
        onClearManual = { date, queue -> change { repository.clearManual(date, queue) } },
        onNotifications = ::requestNotifications,
        onExact = ::openExactAlarmSettings,
        onBackgroundRefresh = { enabled -> change {
            val mode = if (enabled) PollMode.SAVER else PollMode.OFF
            repository.preferences.setMode(mode)
            AlertPolling.applyMode(this, mode)
        } },
        onOfficialQueue = { openSettings(Intent(Intent.ACTION_VIEW, "https://hoe.com.ua/shutdown/queue".toUri())) },
    )

    private fun powerSummary(): String {
        val queue = settings?.queue ?: return "Choose your subqueue in Schedule"
        return when (scheduledPowerAt(schedules.toDays(), queue, now)) {
            ScheduledPower.UNKNOWN -> "Schedule unavailable"
            ScheduledPower.NO_SCHEDULED_OUTAGE -> "No outage scheduled for this time"
            ScheduledPower.POSSIBLE_OUTAGE -> "Possible outage scheduled"
            ScheduledPower.PLANNED_OUTAGE -> "Planned outage scheduled"
        }
    }

    private fun nextOutage(): Instant? {
        val queue = settings?.queue ?: return null
        return schedules.asSequence().filter { it.queue == queue }.flatMap { it.intervals.asSequence() }
            .filter { it.kind == OutageKind.PLANNED && it.start > now }.minOfOrNull { it.start }
    }

    private fun refreshAir() {
        if (airRefreshJob?.isActive == true) return
        airRefreshJob = lifecycleScope.launch {
            AlertPolling.refreshAir(this@MainActivity, repository)
        }
    }

    private fun refreshHistory() {
        if (historyJob?.isActive == true || settings?.hasToken != true) return
        historyJob = lifecycleScope.launch {
            historyState = HistoryState.LOADING
            historyState = if (repository.refreshHistory(AlertPolling.KH_MELNYTSKA_UID))
                HistoryState.AVAILABLE else HistoryState.UNAVAILABLE
        }
    }

    private fun updateToken(value: String?) {
        if (updatingToken) return
        updatingToken = true
        tokenError = false
        change {
            try {
                historyJob?.cancel()
                historyState = HistoryState.WAITING
                repository.updateToken(value)
                val mode = repository.preferences.snapshot().mode
                if (value == null && mode == PollMode.LIVE) {
                    repository.preferences.setMode(PollMode.OFF)
                }
                AlertPolling.applyMode(this, repository.preferences.snapshot().mode)
                if (value != null) AlertPolling.refreshAir(this, repository)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                tokenError = true
            } finally {
                updatingToken = false
            }
        }
    }

    private fun refresh() {
        if (refreshJob?.isActive == true) return
        refreshJob = lifecycleScope.launch {
            refreshing = true
            try {
                AlertPolling.refresh(this@MainActivity, refreshSchedule = true, refreshAir = false)
            } finally {
                refreshing = false
            }
        }
    }

    private fun change(block: suspend () -> Unit) {
        val previous = mutationJob
        mutationJob = lifecycleScope.launch {
            previous?.join()
            block()
            OutageAlarms(this@MainActivity).reschedule()
            AlertSurfaces.update(this@MainActivity)
        }
    }

    private fun saveManual(date: LocalDate, queue: QueueId, text: String): String? {
        val intervals = try {
            ManualSchedule.parsePost(date, queue, text)
        } catch (error: ScheduleFormatException) {
            return error.message
        }
        change { repository.saveManual(date, queue, intervals) }
        return null
    }

    private fun readAccess() {
        access = ReminderAccess(
            notifications = checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED &&
                getSystemService(android.app.NotificationManager::class.java).areNotificationsEnabled(),
            exactAlarms = getSystemService(AlarmManager::class.java).canScheduleExactAlarms(),
        )
    }

    private fun requestNotifications() {
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            openSettings(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        }
    }

    private fun openExactAlarmSettings() {
        openSettings(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, "package:$packageName".toUri()))
    }

    private fun openSettings(intent: Intent) {
        try {
            startActivity(intent)
        } catch (_: android.content.ActivityNotFoundException) {
            android.widget.Toast.makeText(this, "No app can open this page.", android.widget.Toast.LENGTH_SHORT).show()
        }
    }
}


internal enum class AlertsTab(label: String, icon: String) {
    NOW("Now", "home"),
    MAP("Map", "map"),
    SCHEDULE("Schedule", "schedule"),
    HISTORY("History", "history");

    val item = NavItem(label, icon)

    companion object {
        val items = entries.map { it.item }
    }
}
