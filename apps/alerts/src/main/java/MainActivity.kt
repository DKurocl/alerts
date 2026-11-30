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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import ua.olex.alerts.data.AirSnapshot
import ua.olex.alerts.data.AlertSettings
import ua.olex.alerts.data.AlertsRepository
import ua.olex.alerts.data.PollMode
import ua.olex.alerts.data.QueueSchedule
import ua.olex.alerts.data.SourceStatus
import ua.olex.alerts.model.ManualSchedule
import ua.olex.alerts.model.QueueId
import ua.olex.alerts.model.ScheduleFormatException
import ua.olex.alerts.model.outageZone
import ua.olex.family.FamilyTheme
import ua.olex.family.RevealState
import ua.olex.family.SplashHandoff
import ua.olex.family.splashReveal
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
    private var showAir by mutableStateOf(false)
    private var airStatus by mutableStateOf(SourceStatus.CHECKING)
    private var airSnapshot by mutableStateOf<AirSnapshot?>(null)
    private var airRefreshJob: Job? = null
    private var updatingToken by mutableStateOf(false)
    private var tokenError by mutableStateOf(false)

    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        readAccess()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        showAir = savedInstanceState?.getBoolean("showAir") ?: false
        val reveal = RevealState(start = if (savedInstanceState == null) 0f else 1f)
        SplashHandoff.install(this, reveal)
        window.decorView.postDelayed({ if (reveal.value < 1f) reveal.value = 1f }, 1500)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { repository.preferences.settings.collect { settings = it } }
                launch { repository.scheduleStatus.collect { source = it } }
                launch { repository.alertStatus.collect { airStatus = it } }
                launch {
                    repository.currentAir.collect {
                        now = Instant.now()
                        airSnapshot = it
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
                            subscription = launch { repository.schedules(day).collect { schedules = it } }
                            refresh()
                        }
                        delay(60_000L - Math.floorMod(now.toEpochMilli(), 60_000L))
                    }
                }
            }
        }
        setContent {
            FamilyTheme {
                if (showAir) {
                    AirAlertsScreen(
                        state = AirScreenState(now, settings, airStatus, airSnapshot, access.notifications,
                            updatingToken, tokenError),
                        actions = AirScreenActions(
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
                        ),
                        onBack = { showAir = false },
                    )
                } else ScheduleApp(
                    state = ScheduleState(now, settings, schedules, source, refreshing, access),
                    actions = ScheduleActions(
                        onRefresh = ::refresh,
                        onQueue = { queue -> change { repository.preferences.setQueue(queue) } },
                        onSaveManual = ::saveManual,
                        onClearManual = { date, queue -> change { repository.clearManual(date, queue) } },
                        onNotifications = ::requestNotifications,
                        onExact = ::openExactAlarmSettings,
                        onBackgroundRefresh = { enabled ->
                            change {
                                val mode = if (enabled) PollMode.SAVER else PollMode.OFF
                                repository.preferences.setMode(mode)
                                AlertPolling.applyMode(this, mode)
                            }
                        },
                        onOfficialQueue = {
                            openSettings(Intent(Intent.ACTION_VIEW, "https://hoe.com.ua/shutdown/queue".toUri()))
                        },
                    ),
                    modifier = Modifier.splashReveal(reveal),
                    onAirAlerts = {
                        showAir = true
                        refreshAir()
                    },
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        readAccess()
        refresh()
        if (showAir) refreshAir()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("showAir", showAir)
        super.onSaveInstanceState(outState)
    }

    private fun refreshAir() {
        if (airRefreshJob?.isActive == true) return
        airRefreshJob = lifecycleScope.launch {
            AlertPolling.refreshAir(this@MainActivity, repository)
        }
    }

    private fun updateToken(value: String?) {
        if (updatingToken) return
        updatingToken = true
        tokenError = false
        change {
            try {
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
