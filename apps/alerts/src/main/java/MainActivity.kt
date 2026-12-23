package ua.olex.alerts

import android.Manifest
import android.app.AlarmManager
import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import androidx.compose.runtime.remember
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.withContext
import java.io.File
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.view.doOnPreDraw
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

internal class ScheduleRefreshGate {
    var day: LocalDate? = null
        private set
    private var lastRead = 0L

    fun due(date: LocalDate, elapsed: Long): Boolean = day != date || elapsed - lastRead >= 180_000L

    fun record(date: LocalDate, elapsed: Long) {
        day = date
        lastRead = elapsed
    }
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
    private data class ReadySettings(val settings: AlertSettings, val timetable: ua.olex.alerts.model.Timetable)
    private val preferences = LocalRead<ReadySettings>("Could not read your settings.")
    private val schedules = LocalRead<List<QueueSchedule>>("Could not read saved schedules.")
    private val pastSchedules = LocalRead<List<QueueSchedule>>("Could not read schedule history.")
    private var source by mutableStateOf(SourceStatus.CHECKING)
    private var refreshing by mutableStateOf(false)
    private var access by mutableStateOf(ReminderAccess())
    private val air = LocalRead<ua.olex.alerts.data.AirSnapshot?>("Could not read the local alert status.")
    private var airStatus by mutableStateOf(SourceStatus.CHECKING)
    private var historyStatus by mutableStateOf(SourceStatus.CHECKING)
    private val history = LocalRead<ua.olex.alerts.data.AlertHistory?>("Could not read saved alert history.")
    private val observed = LocalRead<ua.olex.alerts.model.ObservedLog>("Could not read saved observations.")
    private val gridEvents = LocalRead<List<ua.olex.alerts.model.GridEvent>>("Could not read grid updates.")
    private var reports by mutableStateOf(ua.olex.alerts.data.ReportSnapshot())
    private val detail = LocalRead<ua.olex.alerts.model.AlertDetail?>("Could not read alert details.")
    private val battery = LocalRead<ua.olex.alerts.model.BatteryLog>("Could not read the battery log.")

    private val pushSpeed = LocalRead<PushSpeed>("Could not read the push log.")

    /** The operator's address form, called off the main thread; a failure reaches the page as an exception it shows in words. */
    private val operatorAddress = object : AddressLookup {
        private val source = ua.olex.alerts.sources.HoeAddressSource()
        override suspend fun settlements(term: String) = withContext(Dispatchers.IO) { source.settlements(term) }
        override suspend fun streets(settlementId: String, term: String) = withContext(Dispatchers.IO) { source.streets(settlementId, term) }
        override suspend fun houses(streetId: String) = withContext(Dispatchers.IO) { source.houses(streetId) }
        override suspend fun queues(streetId: String, house: String) = withContext(Dispatchers.IO) { source.queues(streetId, house).queues }
    }
    private var outlook by mutableStateOf<ua.olex.alerts.model.OutlookModel?>(null)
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
        // Open the settings store and Room in parallel with window and Compose setup.
        val storage = lifecycleScope.async(Dispatchers.IO) { repository }
        enableEdgeToEdge()
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                withStorage("Could not restore monitoring settings.") {
                    withContext(Dispatchers.IO) { AlertPolling.restoreMode(this@MainActivity) }
                }
            }
        }
        // Let the first screen draw before starting optional warm-up. A direct Map entry loads itself.
        window.decorView.doOnPreDraw { root ->
            root.post {
                lifecycleScope.launch { outlook = withContext(Dispatchers.IO) { OutlookStore.get(applicationContext) } }
                lifecycleScope.launch { prepareCivilMap(assets) }
                lifecycleScope.launch(Dispatchers.IO) { AlertWidget.publishPreview(applicationContext) }
            }
        }
        // Android may skip the exit callback. Only an actual splash can hide content.
        val reveal = RevealState(start = 1f)
        if (savedInstanceState == null && !intent.getBooleanExtra(AlertWidget.FROM_WIDGET, false)) {
            SplashHandoff.install(this, reveal, waitForIcon = false)
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                val store = storage.await()
                launch {
                    // LocalRead runs its upstream on Default. Publish each import together with
                    // its settings, never a new selection with the previous timetable.
                    var last = preferences.value
                    var toldUnreadable: String? = null
                    val prepared = store.preferences.settings.map { settings ->
                        val same = last?.takeIf { it.settings.timetableJson == settings.timetableJson }
                        val json = settings.timetableJson
                        // A stored timetable that this version can no longer read falls back to the built-in one. Say so once,
                        // rather than show someone else's classes as if they were the owner's.
                        if (same == null && json != null && json != toldUnreadable && ua.olex.alerts.data.timetableError(json) != null) {
                            toldUnreadable = json
                            messages.show("Your imported timetable could not be read. Import it again in Settings.")
                        }
                        ReadySettings(settings, same?.timetable ?: parseTimetable(json)).also { last = it }
                    }
                    preferences.observe(prepared, messages)
                }
                launch { repository.scheduleStatus.collect { source = it } }
                launch { air.observe(repository.currentAir, messages, notifyFailure = true) }
                launch { repository.alertStatus.collect { airStatus = it } }
                launch { gridEvents.observe(repository.grid, messages) }
                launch { repository.reports.collect { reports = it } }
                launch { detail.observe(repository.detail, messages, notifyFailure = true) }
                launch { battery.observe(repository.noteFlow(BatteryStore.KEY).map(BatteryStore::decode), messages, notifyFailure = true) }
                launch { observed.observe(repository.noteFlow(ObservedStore.KEY).map(ObservedStore::decode), messages, notifyFailure = true) }
                launch { repository.historyStatus.collect { historyStatus = it } }
                launch { pushSpeed.observe(PushLog.flow(applicationContext), messages) }
                launch {
                    // Wait for both local sources before concluding that the phone has no records.
                    val records = repository.history(AlertPolling.KH_MELNYTSKA_UID)
                        .combine(repository.noteFlow(AlertPolling.OWN_HISTORY)) { regional, own ->
                            regional ?: ua.olex.alerts.model.OwnHistory.decode(own).takeIf { it.spans.isNotEmpty() }?.let {
                                ua.olex.alerts.data.AlertHistory(it.periods(HOME_OBLAST, HOME_OBLAST), Instant.now())
                            }
                        }
                    history.observe(records, messages)
                }
                launch {
                    var observedDay: LocalDate? = null
                    var subscription: Job? = null
                    while (true) {
                        now = Instant.now()
                        val day = now.atZone(outageZone).toLocalDate()
                        if (day != observedDay) {
                            observedDay = day
                            subscription?.cancelAndJoin()
                            subscription = launch {
                                launch { schedules.observe(repository.schedules(day), messages) }
                                launch { pastSchedules.observe(repository.scheduleHistory(day), messages) }
                            }
                            refreshWhenDue(day)
                        }
                        delay(60_000L - Math.floorMod(now.toEpochMilli(), 60_000L))
                    }
                }
            }
        }
        val pushConfigured = com.google.firebase.FirebaseApp.getApps(this).isNotEmpty()
        val entry = intent.alertEntry(LocalDate.now(outageZone)) ?: EntryPoint(Tab.NOW)
        val version = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        setContent {
            FamilyTheme {
                LocalPage(preferences.state, "Alerts", "Reading your settings", messages) { ready ->
                    val settings = ready.settings
                    val events = gridEvents.value
                    val grid = remember(events, now) {
                        events?.let {
                            ua.olex.alerts.model.GridAssessment.assess(it, now, now.atZone(outageZone).toLocalDate(), HOME_OBLAST) { id -> oblastNames[id] ?: id }
                        }
                    }
                    AlertsApp(
                        messages = messages,
                        initialTab = entry.tab, initialDay = entry.day,
                        pendingEntry = pendingEntry, onEntryHandled = { pendingEntry = null },
                        state = AppState(ScheduleState(now, settings, schedules.state, source, refreshing, access, pastSchedules.state, grid,
                            gridEvents.state as? ua.olex.family.Load.Failed),
                            air.value, if (air.interrupted) SourceStatus.UNAVAILABLE else airStatus, history.state, version,
                            ready.timetable, outlook, observed.value ?: ua.olex.alerts.model.ObservedLog(), reports,
                            battery.value ?: ua.olex.alerts.model.BatteryLog(), detail = detail.value,
                            historyStatus = if (history.interrupted) SourceStatus.UNAVAILABLE else historyStatus,
                            timetableFile = timetableFile, pushConfigured = pushConfigured, pushSpeed = pushSpeed.state),
                        actions = remember(settings.alarmStream) { appActions(settings.alarmStream) },
                        modifier = Modifier.splashReveal(reveal),
                    )
                }
            }
        }
    }

    private fun appActions(alarmStream: Boolean) = AppActions(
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
        onRefreshThreats = { withContext(Dispatchers.Default) { repository.refreshThreats() } },
        onRaion = { name -> change { repository.preferences.setRaion(name) } },
        onNearbyFull = { enabled -> change { repository.preferences.setNearbyFull(enabled) } },
        onShowBrief = { show ->
            lifecycleScope.launch {
                withStorage("Couldn’t save your Now layout.") {
                    repository.preferences.setShowBrief(show)
                }
            }
        },
        onNano = { enabled ->
            lifecycleScope.launch {
                withStorage("Couldn’t save the on-device AI setting.") {
                    repository.preferences.setNanoEnabled(enabled)
                }
            }
        },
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
            val channel = AlertNotifications(this).airChannel(alarmStream)
            openSettings(Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName).putExtra(Settings.EXTRA_CHANNEL_ID, channel))
        },
        onTestAlert = { if (!access.notifications) requestNotifications() else AlertNotifications(this).test(alarmStream) },
        onBattery = ::requestUnrestricted,
        onSpeedTest = { run ->
            lifecycleScope.launch {
                if (!run) SpeedTest.stop(applicationContext)
                else if (!SpeedTest.start(applicationContext)) messages.show("Could not start the speed test. Try again.")
            }
        },
        onShareSpeed = {
            lifecycleScope.launch {
                val log = withContext(Dispatchers.IO) { PushLog.export(applicationContext, "v" + packageManager.getPackageInfo(packageName, 0).versionName) }
                shareFile("alerts-push-speed.txt", "text/plain", log)
            }
        },
        onOpenUrl = { url -> openSettings(Intent(Intent.ACTION_VIEW, url.toUri())) },
    )

    override fun onResume() {
        super.onResume()
        readAccess()
        refreshWhenDue(LocalDate.now(outageZone))
        refreshAir()
    }

    private val scheduleGate = ScheduleRefreshGate()

    private fun refreshWhenDue(day: LocalDate) {
        if (scheduleGate.due(day, android.os.SystemClock.elapsedRealtime())) refresh()
    }

    private fun refresh() {
        schedules.retryIfNeeded()
        pastSchedules.retryIfNeeded()
        gridEvents.retryIfNeeded()
        val today = LocalDate.now(outageZone)
        if (refreshJob?.isActive == true && scheduleGate.day == today) return
        // Crossing midnight must not drop the new request behind the previous day's fetch.
        val previous = refreshJob
        scheduleGate.record(today, android.os.SystemClock.elapsedRealtime())
        refreshJob = lifecycleScope.launch {
            previous?.join()
            refreshing = true
            try {
                withStorage("Could not update saved schedules.") {
                    withContext(Dispatchers.IO) {
                        AlertPolling.refresh(this@MainActivity, refreshSchedule = true, refreshAir = false)
                    }
                }
            } finally {
                refreshing = false
            }
        }
    }

    private fun refreshAir() {
        val widget = intent.getBooleanExtra(AlertWidget.FROM_WIDGET, false)
        if (widget) intent.removeExtra(AlertWidget.FROM_WIDGET)
        air.retryIfNeeded()
        detail.retryIfNeeded()
        history.retryIfNeeded()
        lifecycleScope.launch {
            withStorage("Could not update local alerts.") {
                withContext(Dispatchers.IO) {
                    AlertPolling.refreshAir(this@MainActivity, repository, force = widget, syncSurfaces = widget)
                    repository.refreshHistory(AlertPolling.KH_MELNYTSKA_UID)
                }
            }
        }
    }

    private fun saveToken(token: String): String? {
        if (token.length !in 1..1024 || !token.all { it in '!'..'~' }) return "That does not look like a token. Paste it exactly as alerts.in.ua gave it."
        change {
            repository.updateToken(token)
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

    private suspend fun withStorage(problem: String, operation: suspend () -> Unit) {
        try {
            operation()
        } catch (_: java.io.IOException) {
            messages.show(problem)
        } catch (_: android.database.sqlite.SQLiteException) {
            messages.show(problem)
        }
    }

    private fun change(block: suspend () -> Unit) {
        val previous = mutationJob
        mutationJob = lifecycleScope.launch {
            previous?.join()
            withStorage("Could not finish saving changes. Check your settings and reminders.") {
                block()
                OutageAlarms(this@MainActivity).reschedule()
                ClassAlarms(this@MainActivity).reschedule()
            }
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
