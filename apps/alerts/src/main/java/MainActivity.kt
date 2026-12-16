package ua.olex.alerts

import android.Manifest
import android.app.AlarmManager
import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import ua.olex.alerts.data.AlertSettings
import ua.olex.alerts.data.AlertsRepository
import ua.olex.alerts.data.PollMode
import ua.olex.alerts.data.QueueSchedule
import ua.olex.alerts.data.SourceStatus
import ua.olex.alerts.sources.TimetableImport
import ua.olex.alerts.data.parseTimetable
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

internal fun Intent.alertEntry(today: LocalDate): EntryPoint? {
    val tab = Tab.entries.firstOrNull { it.name == getStringExtra("tab") } ?: return null
    // A notice about tomorrow may be opened after midnight.
    val day = if (tab == Tab.SCHEDULE && getStringExtra("date") == today.plusDays(1).toString()) 1 else 0
    return EntryPoint(tab, day)
}

class MainActivity : ComponentActivity() {
    private var pendingEntry by mutableStateOf<EntryPoint?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingEntry = intent.alertEntry(LocalDate.now(outageZone))
    }

    private val repository by lazy { AlertsRepository.Provider.get(this) }
    private var now by mutableStateOf(Instant.now())
    private var settings by mutableStateOf<AlertSettings?>(null)
    private var schedules by mutableStateOf(emptyList<QueueSchedule>())
    private var source by mutableStateOf(SourceStatus.CHECKING)
    private var refreshing by mutableStateOf(false)
    private var access by mutableStateOf(ReminderAccess())
    private var air by mutableStateOf<ua.olex.alerts.data.AirSnapshot?>(null)
    private var airStatus by mutableStateOf(SourceStatus.CHECKING)
    private var historyStatus by mutableStateOf(SourceStatus.CHECKING)
    private var history by mutableStateOf<ua.olex.alerts.data.AlertHistory?>(null)
    private var tokenHistory: ua.olex.alerts.data.AlertHistory? = null
    private var ownHistory = ua.olex.alerts.model.OwnHistory()

    /** The 30 days from alerts.in.ua when there is a token, else what this phone has recorded itself. */
    private fun pickHistory() {
        history = tokenHistory ?: ownHistory.takeIf { it.spans.isNotEmpty() }?.let { ua.olex.alerts.data.AlertHistory(it.periods(HOME_OBLAST, HOME_OBLAST), java.time.Instant.now()) }
    }
    private var pastSchedules by mutableStateOf(emptyList<QueueSchedule>())
    private var observed by mutableStateOf(ua.olex.alerts.model.ObservedLog())
    private var gridEvents by mutableStateOf(emptyList<ua.olex.alerts.model.GridEvent>())
    private var reports by mutableStateOf(ua.olex.alerts.data.ReportSnapshot())
    private var detail by mutableStateOf<ua.olex.alerts.model.AlertDetail?>(null)
    private var battery by mutableStateOf(ua.olex.alerts.model.BatteryLog())
    private val gazetteer by lazy { Places.get(this) }

    /** The operator's address form, called off the main thread; a failure reaches the page as an exception it shows in words. */
    private val operatorAddress = object : AddressLookup {
        private val source = ua.olex.alerts.sources.HoeAddressSource()
        override suspend fun settlements(term: String) = withContext(Dispatchers.IO) { source.settlements(term) }
        override suspend fun streets(settlementId: String, term: String) = withContext(Dispatchers.IO) { source.streets(settlementId, term) }
        override suspend fun houses(streetId: String) = withContext(Dispatchers.IO) { source.houses(streetId) }
        override suspend fun queues(streetId: String, house: String) = withContext(Dispatchers.IO) { source.queues(streetId, house).queues }
    }
    private val messages = ua.olex.family.Messages()
    private var refreshJob: Job? = null
    private var mutationJob: Job? = null

    private var timetableFile by mutableStateOf<ua.olex.alerts.model.TimetableData?>(null)
    private val pickTimetable = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        lifecycleScope.launch {
            val bytes = withContext(Dispatchers.IO) {
                runCatching { contentResolver.openInputStream(uri)?.use { it.readNBytes(TIMETABLE_LIMIT + 1) } }.getOrNull()
            }
            val result = when {
                bytes == null -> Result.failure(IllegalArgumentException("That file could not be opened."))
                bytes.size > TIMETABLE_LIMIT -> Result.failure(IllegalArgumentException("Choose a timetable file up to 2 MB."))
                else -> withContext(Dispatchers.Default) { reviewTimetable(bytes.decodeToString()) }
            }
            result.onSuccess { timetableFile = it }
                .onFailure { messages.show(it.message ?: "That timetable could not be read.") }
        }
    }

    /** Writes [text] to a file and opens the share sheet with it. */
    private fun shareFile(name: String, mime: String, text: String) {
        lifecycleScope.launch {
            val file = withContext(Dispatchers.IO) {
                val dir = File(cacheDir, "shared").apply { mkdirs(); listFiles()?.forEach(File::delete) }
                File(dir, name).also { it.writeText(text) }
            }
            val uri = FileProvider.getUriForFile(this@MainActivity, "$packageName.share", file)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = mime
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newUri(contentResolver, "Alerts", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(send, null))
        }
    }

    /** Grant temporary access through the share intent. Cancelling preserves the clipboard. */
    private fun shareImage(card: ShareCard) {
        lifecycleScope.launch {
            val file = withContext(Dispatchers.Default) {
                val dir = File(cacheDir, "shared").apply { mkdirs(); listFiles()?.forEach(File::delete) }
                File(dir, "alerts-${card.slug}.png").also { target ->
                    val bitmap = ShareImage.render(card, SharePalette.of(this@MainActivity))
                    target.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                    bitmap.recycle()
                }
            }
            val uri = FileProvider.getUriForFile(this@MainActivity, "$packageName.share", file)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newUri(contentResolver, "Alerts", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(send, null))
        }
    }

    private val askNotifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        readAccess()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        lifecycleScope.launch { prepareCivilMap(assets) }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                AlertPolling.restoreMode(this@MainActivity)
            }
        }
        lifecycleScope.launch(Dispatchers.IO) { AlertWidget.publishPreview(applicationContext) }
        val reveal = RevealState(start = if (savedInstanceState == null) 0f else 1f)
        SplashHandoff.install(this, reveal)
        window.decorView.postDelayed({ if (reveal.value < 1f) reveal.value = 1f }, 1500)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { repository.preferences.settings.collect { settings = it } }
                launch { repository.scheduleStatus.collect { source = it } }
                launch { repository.currentAir.collect { air = it } }
                launch { repository.alertStatus.collect { airStatus = it } }
                launch { repository.grid.collect { gridEvents = it } }
                launch { repository.reports.collect { reports = it } }
                launch { repository.detail.collect { detail = it } }
                launch { repository.noteFlow(BatteryStore.KEY).collect { battery = BatteryStore.decode(it) } }
                launch { repository.noteFlow(ObservedStore.KEY).collect { observed = ObservedStore.decode(it) } }
                launch { repository.historyStatus.collect { historyStatus = it } }
                launch { repository.history(AlertPolling.KH_MELNYTSKA_UID).collect { tokenHistory = it; pickHistory() } }
                launch { repository.noteFlow(AlertPolling.OWN_HISTORY).collect { ownHistory = ua.olex.alerts.model.OwnHistory.decode(it); pickHistory() } }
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
                                launch { repository.scheduleHistory(day).collect { pastSchedules = it } }
                            }
                            refresh()
                        }
                        delay(60_000L - Math.floorMod(now.toEpochMilli(), 60_000L))
                    }
                }
            }
        }
        val pushConfigured = com.google.firebase.FirebaseApp.getApps(this).isNotEmpty()
        val entry = intent.alertEntry(LocalDate.now(outageZone)) ?: EntryPoint(Tab.NOW)
        setContent {
            FamilyTheme {
                AlertsApp(
                    messages = messages,
                    initialTab = entry.tab, initialDay = entry.day,
                    pendingEntry = pendingEntry, onEntryHandled = { pendingEntry = null },
                    state = AppState(ScheduleState(now, settings, schedules, source, refreshing, access, pastSchedules,
                        ua.olex.alerts.model.GridAssessment.assess(gridEvents, now, now.atZone(outageZone).toLocalDate(), HOME_OBLAST) { oblastNames[it] ?: it }), air, airStatus, history, pastSchedules,
                        packageManager.getPackageInfo(packageName, 0).versionName.orEmpty(),
                        androidx.compose.runtime.remember(settings?.timetableJson) { parseTimetable(settings?.timetableJson) }, OutlookStore.get(this), observed, gridEvents, reports, battery, detail = detail, historyStatus = historyStatus, timetableFile = timetableFile, pushConfigured = pushConfigured),
                    actions = AppActions(
                        schedule = ScheduleActions(
                            onRefresh = ::refresh,
                            onQueue = { queue -> change { repository.preferences.setQueue(queue) } },
                            onSaveManual = ::saveManual,
                            onClearManual = { date, queue -> change { repository.clearManual(date, queue) } },
                            onNotifications = ::requestNotifications,
                            onExact = ::openExactAlarmSettings,
                            onBackgroundRefresh = { enabled -> selectMonitoringMode(if (enabled) PollMode.SAVER else PollMode.OFF) },
                            onShareImage = ::shareImage,
                            onSharePower = { date -> lifecycleScope.launch { shareImage(powerCard(repository.publishedSchedules(date), date)) } },
                            onShareFile = ::shareFile,
                            onOpenUrl = { url -> openSettings(Intent(Intent.ACTION_VIEW, url.toUri())) },
                            address = operatorAddress,
                            onOfficialQueue = { openSettings(Intent(Intent.ACTION_VIEW, "https://hoe.com.ua/shutdown/queue".toUri())) },
                        ),
                        onRefreshAir = ::refreshAir,
                        onSaveToken = ::saveToken,
                        onRemoveToken = { change { repository.updateToken(null) } },
                        onMode = ::selectMonitoringMode,
                        onCharge = { percent -> change { repository.preferences.setChargeThreshold(percent) } },
                        onAlarmStream = { enabled -> change { repository.preferences.setAlarmStream(enabled) } },
                        onRefreshThreats = { withContext(Dispatchers.Default) { repository.refreshThreats(gazetteer) } },
                        onRaion = { name -> change { repository.preferences.setRaion(name) } },
                        onNearbyFull = { enabled -> change { repository.preferences.setNearbyFull(enabled) } },
                        onPowerBack = { enabled -> change { repository.preferences.setPowerBack(enabled) } },
                        onSmartPolling = { enabled -> change { repository.preferences.setSmartPolling(enabled) } },
                        onNeighbours = { enabled -> change { repository.preferences.setNeighbours(enabled) } },
                        onWeekShift = { shift -> change { repository.preferences.setWeekShift(shift) } },
                        onFridayOffset = { offset -> change { repository.preferences.setFridayOffset(offset) } },
                        onClassReminders = { enabled -> change { repository.preferences.setClassReminders(enabled) } },
                        onPickTimetable = { pickTimetable.launch(arrayOf("application/json", "text/html", "text/plain", "*/*")) },
                        onDismissTimetable = { timetableFile = null },
                        onImportTimetable = { reviewed ->
                            change {
                                val json = withContext(Dispatchers.Default) { TimetableImport.toJson(reviewed) }
                                repository.preferences.setTimetable(json)
                                messages.show("Timetable imported")
                            }
                        },
                        onResetTimetable = { change { repository.preferences.setTimetable(null) } },
                        onDoNotDisturb = {
                            val channel = AlertNotifications(this).airChannel(settings?.alarmStream == true)
                            openSettings(Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName).putExtra(Settings.EXTRA_CHANNEL_ID, channel))
                        },
                        onTestAlert = { if (!access.notifications) requestNotifications() else AlertNotifications(this).test(settings?.alarmStream == true) },
                        onBattery = ::requestUnrestricted,
                        onOpenUrl = { url -> openSettings(Intent(Intent.ACTION_VIEW, url.toUri())) },
                    ),
                    modifier = Modifier.splashReveal(reveal),
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        readAccess()
        // The schedule page of the operator is asked again only after a few minutes, however often the app is opened and closed.
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastResumeRefresh > 3 * 60_000L) { lastResumeRefresh = now; refresh() }
        refreshAir()
    }
    private var lastResumeRefresh = -10 * 60_000L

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

    private fun refreshAir() {
        lifecycleScope.launch {
            AlertPolling.refresh(this@MainActivity, refreshSchedule = false, refreshAir = true)
            repository.refreshHistory(AlertPolling.KH_MELNYTSKA_UID)
        }
    }

    private fun saveToken(token: String): String? {
        if (token.length !in 1..1024 || !token.all { it in '!'..'~' }) return "That does not look like a token. Paste it exactly as alerts.in.ua gave it."
        change {
            repository.updateToken(token)
            // A token turns on Live unless the owner already chose a mode.
            val mode = repository.preferences.snapshot().mode
            AlertPolling.applyMode(this, mode)
            AlertPolling.refresh(this, refreshSchedule = false, refreshAir = true)
            repository.refreshHistory(AlertPolling.KH_MELNYTSKA_UID)
        }
        return null
    }

    private fun selectMonitoringMode(mode: PollMode) = change {
        val previous = repository.preferences.snapshot().mode
        // Push mode needs the topic before it is chosen; Live only listens to it, so it subscribes after and never waits on it.
        if (mode == PollMode.PUSH && !PushTopic.subscribe(repository)) {
            messages.show("Could not connect to server push. Try again.")
            return@change
        }
        repository.preferences.setMode(mode)
        AlertPolling.applyMode(this, mode)
        if (previous == PollMode.PUSH && mode != previous) RelayWatch.reset(this, repository)
        if (PushTopic.wanted(previous) && !PushTopic.wanted(mode)) PushTopic.unsubscribe(repository)
        if (mode == PollMode.LIVE) PushTopic.subscribe(repository)
    }

    private fun change(block: suspend () -> Unit) {
        val previous = mutationJob
        mutationJob = lifecycleScope.launch {
            previous?.join()
            block()
            OutageAlarms(this@MainActivity).reschedule()
            ClassAlarms(this@MainActivity).reschedule()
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
        val manager = getSystemService(android.app.NotificationManager::class.java)
        access = ReminderAccess(
            airChannelEnabled = manager.getNotificationChannel("air_alerts")?.importance != android.app.NotificationManager.IMPORTANCE_NONE,
            alarmChannelEnabled = manager.getNotificationChannel("air_alarm")?.importance != android.app.NotificationManager.IMPORTANCE_NONE,
            notifications = checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED &&
                getSystemService(android.app.NotificationManager::class.java).areNotificationsEnabled(),
            exactAlarms = getSystemService(AlarmManager::class.java).canScheduleExactAlarms(),
            unrestricted = getSystemService(android.os.PowerManager::class.java).isIgnoringBatteryOptimizations(packageName),
            // Live Updates are a permission of their own on Android 16: the status bar chip shows only when the app may promote.
            liveUpdates = android.os.Build.VERSION.SDK_INT < 36 || getSystemService(android.app.NotificationManager::class.java).canPostPromotedNotifications(),
        )
    }

    private fun requestNotifications() {
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            openSettings(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        }
    }

    /** An alert app is an accepted use of this request, and Alerts is not on Play. */
    @android.annotation.SuppressLint("BatteryLife")
    private fun requestUnrestricted() {
        // Already unrestricted: open the app's own page, where it can be taken back; the request itself would only say yes again.
        if (getSystemService(android.os.PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)) {
            openSettings(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:$packageName".toUri()))
            return
        }
        openSettings(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, "package:$packageName".toUri()))
    }

    private fun openExactAlarmSettings() {
        openSettings(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, "package:$packageName".toUri()))
    }

    private fun openSettings(intent: Intent) {
        try {
            startActivity(intent)
        } catch (_: android.content.ActivityNotFoundException) {
            messages.show("No app can open this page.")
        }
    }
}
