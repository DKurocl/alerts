package ua.olex.alerts

import android.graphics.Bitmap
import androidx.core.content.edit
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onParent
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.click
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performImeAction
import ua.olex.alerts.sources.AddressOption
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import ua.olex.alerts.data.AirSnapshot
import ua.olex.alerts.data.ReportSnapshot
import ua.olex.alerts.model.ThreatType
import ua.olex.alerts.data.AlertHistory
import ua.olex.alerts.data.AlertSettings
import ua.olex.alerts.model.AirAlertState
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onFirst
import ua.olex.alerts.data.PollMode
import ua.olex.alerts.data.QueueSchedule
import ua.olex.alerts.data.SourceStatus
import ua.olex.alerts.model.ManualSchedule
import ua.olex.alerts.model.OutageKind
import ua.olex.alerts.model.QueueId
import ua.olex.family.Load
import ua.olex.family.FamilyTheme
import ua.olex.family.LocalInline
import java.io.File
import java.time.Instant
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GalleryTest {
    // Android dialogs create a separate Compose root. Apply the font scale before the test Activity starts.
    @get:Rule(order = 0) val dialogScale = org.junit.rules.TestRule { base, description ->
        if (description.methodName != "confirmationActionsAtDoubleFont") base else object : org.junit.runners.model.Statement() {
            override fun evaluate() {
                val original = org.robolectric.RuntimeEnvironment.getFontScale()
                try {
                    org.robolectric.RuntimeEnvironment.setFontScale(2f)
                    base.evaluate()
                } finally { org.robolectric.RuntimeEnvironment.setFontScale(original) }
            }
        }
    }
    @get:Rule(order = 1) val compose = createComposeRule()

    @Test fun addressSearchDropsOldRowsAndRetriesOnlyTheCurrentQuery() {
        val requests = mutableListOf<String>()
        val lookup = object : AddressLookup by NoAddressLookup {
            override suspend fun settlements(term: String): List<AddressOption> {
                requests.add(term)
                if (requests.size == 2) throw java.io.IOException("Offline fixture")
                return listOf(AddressOption(term, "Town $term"))
            }
        }
        compose.setContent { FamilyTheme { QueuePage(null, lookup, {}, {}, {}) } }
        val field = compose.onNode(hasSetTextAction())
        field.performTextInput("a")
        compose.onNodeWithText("Enter at least 2 letters").assertIsDisplayed()
        compose.runOnIdle { check(requests.isEmpty()) }
        field.performTextInput("a")
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("Town aa").assertIsDisplayed()
        field.performTextReplacement("bb")
        compose.onNodeWithText("Town aa").assertDoesNotExist()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("Town aa").assertDoesNotExist()
        compose.onNodeWithText("Retry").performClick()
        compose.mainClock.advanceTimeBy(500)
        compose.onNodeWithText("Town bb").assertIsDisplayed()
        compose.onNodeWithText("Retry").assertDoesNotExist()
        compose.onNodeWithText("Town bb").performClick()
        compose.onNodeWithText("Street").assertIsDisplayed()
        compose.runOnIdle { assertEquals(listOf("aa", "bb", "bb"), requests) }
    }

    @Test fun specificEventsOpenTodayAndNotificationCanRedirectAnOpenTab() {
        val pending = mutableStateOf<EntryPoint?>(null)
        compose.setContent {
            CompositionLocalProvider(LocalInline provides true) {
                FamilyTheme(dark = false) {
                    AlertsApp(app, appActions, initialTab = Tab.SCHEDULE, initialDay = 1,
                        pendingEntry = pending.value, onEntryHandled = { pending.value = null })
                }
            }
        }
        fun tab(name: String) = compose.onNode(androidx.compose.ui.test.hasText(name) and androidx.compose.ui.test.isSelectable())
        compose.onNodeWithText("Tomorrow").assertIsSelected()
        tab("Now").performClick()
        tab("Power").performClick()
        compose.onNodeWithText("Tomorrow").assertIsSelected()
        tab("Now").performClick()
        compose.onAllNodesWithText("Planned outage").onFirst().performClick()
        compose.onNodeWithText("Today").assertIsSelected()
        compose.runOnIdle { pending.value = EntryPoint(Tab.SCHEDULE, 1) }
        compose.onNodeWithText("Tomorrow").assertIsSelected()
        compose.runOnIdle { pending.value = EntryPoint(Tab.CLASSES) }
        tab("Classes").assertIsSelected()
        compose.onNodeWithText("Next lecture").assertIsDisplayed()
    }

    @Test fun rejectedTokenLinksToItsEditorAndBlockedChannelHasNoTestAction() {
        val blocked = mutableStateOf(false)
        compose.setContent {
            CompositionLocalProvider(LocalInline provides true) {
                FamilyTheme {
                    key(blocked.value) {
                        if (blocked.value) AlertsApp(app.copy(schedule = data.copy(access = data.access.copy(airChannelEnabled = false))),
                            appActions, initialOverlay = Overlay.ALERTS)
                        else AlertsApp(app.copy(airStatus = SourceStatus.UNAUTHORIZED), appActions)
                    }
                }
            }
        }
        compose.onNodeWithText("Check token").performClick()
        compose.onNodeWithText("alerts.in.ua token").assertIsDisplayed()
        compose.runOnIdle { blocked.value = true }
        compose.onNodeWithText("Open channel settings").assertIsDisplayed()
        compose.onNodeWithText("Test an alert").assertDoesNotExist()
    }

    @Test fun pairedSubqueuesStayVisibleAndDoNotReselectTheActiveNumber() {
        var calls = 0
        val selected = mutableStateOf(queue)
        compose.setContent { FamilyTheme { SubqueueList(selected.value, { calls++; selected.value = it }, {}) } }
        // FamilyRow exposes radio state on its Surface, and the click action on the inner row.
        compose.onNodeWithText("1.2").onParent().assertIsSelected()
        compose.onNodeWithText("1.2").performClick()
        compose.runOnIdle { assertEquals(0, calls) }
        compose.onNodeWithText("6.2").assertIsDisplayed().performClick()
        compose.onNodeWithText("6.2").onParent().assertIsSelected()
        compose.runOnIdle { assertEquals(QueueId(6, 2), selected.value); assertEquals(1, calls) }
    }

    @Test fun tokenEditorReturnsToTheHistoryThatOpenedIt() {
        compose.setContent { FamilyTheme {
            AlertsApp(app.copy(historyRead = Load.Ready(null), historyStatus = SourceStatus.UNAUTHORIZED),
                appActions, initialTab = Tab.MAP, initialOverlay = Overlay.HISTORY)
        } }
        compose.onNodeWithText("Check token").performClick()
        compose.onNodeWithText("Remove token").performScrollTo().performClick()
        compose.onNodeWithText("Cancel").performClick()
        compose.onNodeWithText("Save token").assertIsDisplayed()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("History unavailable").assertIsDisplayed()
    }

    @Test fun classEndShowsOneEmptyMessage() {
        val end = app.copy(schedule = data.copy(now = Instant.parse("2026-12-19T10:00:00Z")))
        compose.setContent { FamilyTheme { AlertsApp(end, appActions, initialTab = Tab.CLASSES) } }
        compose.onNodeWithText("No more classes this term").assertIsDisplayed()
        compose.onNodeWithText("No classes today").assertDoesNotExist()
    }

    @Test fun confirmationActionsFitAndCanAlwaysBeCancelled() =
        checkConfirmations(listOf(Variant("light", false, 1f), Variant("dark", true, 1f)))

    @Test fun confirmationActionsAtDoubleFont() = checkConfirmations(listOf(Variant("large-font", false, 2f)))

    private fun checkConfirmations(variants: List<Variant>) {
        val dest = File("build/reports/ui-previews").apply { mkdirs() }
        val cases = listOf(
            Page("remove-token", app, "Remove token?", overlay = Overlay.TOKEN, openText = "Remove token"),
            Page("replace-timetable", app.copy(schedule = data.copy(settings = settings.copy(timetableJson = "{}"))),
                "Use the built-in timetable?", overlay = Overlay.TIMETABLE, openText = "Use the built-in timetable"),
            Page("replace-power", app.copy(schedule = data.copy(current = Load.Ready(listOf(published.copy(manual = true))))),
                "Use provider schedule?", tab = Tab.SCHEDULE, openText = "Use provider schedule"),
        )
        val index = mutableIntStateOf(0)
        compose.setContent {
            val page = cases[index.intValue / variants.size]
            val variant = variants[index.intValue % variants.size]
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, variant.fontScale), LocalInline provides true) {
                FamilyTheme(dark = variant.dark) {
                    key(page.name, variant.name) {
                        AlertsApp(page.state, appActions, initialTab = page.tab, initialOverlay = page.overlay)
                    }
                }
            }
        }
        cases.forEachIndexed { i, page ->
            variants.forEachIndexed { j, variant ->
                compose.runOnIdle {
                    index.intValue = i * variants.size + j
                }
                compose.onNodeWithText(page.openText!!).performScrollTo().performClick()
                compose.onNodeWithText(page.heading).assertIsDisplayed()
                val cancel = compose.onNodeWithText("Cancel").assertIsDisplayed()
                compose.onNodeWithText(if (page.name == "remove-token") "Remove" else "Replace").assertIsDisplayed()
                val image = compose.onNode(androidx.compose.ui.test.isDialog(), useUnmergedTree = true)
                    .captureToImage().asAndroidBitmap()
                if (variant.fontScale > 1f) {
                    // The dialog title must have scaled inside the separate window as well.
                    val height = compose.onNodeWithText(page.heading).fetchSemanticsNode().boundsInRoot.height
                    check(height > 40f * compose.density.density) { "Unscaled dialog title: $height" }
                }
                dest.resolve("${page.name}-${variant.name}.png").outputStream().use {
                    check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
                cancel.performClick()
                compose.onNodeWithText(page.heading).assertDoesNotExist()
                compose.onNodeWithText(page.openText).assertIsDisplayed()
            }
        }
    }

    @Test fun manualModesKeepTheDraftAndSaveOnlyTheDisplayedChoice() {
        var value: String? = null
        val change = ScheduleActions({}, {}, { _, _, text -> value = text; null }, { _, _ -> }, {}, {}, {}, {}, {})
        compose.setContent { FamilyTheme { ScheduleApp(data, change, initialRoute = ScheduleRoute.EDIT) } }
        compose.onNode(hasSetTextAction()).performTextInput("08:00-11:00")
        compose.onNodeWithText("No outages").performClick()
        compose.onNode(hasSetTextAction()).assertDoesNotExist()
        compose.onRoot().performTouchInput { swipeRight() }
        compose.onNodeWithText("Times").assertIsSelected()
        compose.onNodeWithText("08:00-11:00").assertExists()
        compose.onNodeWithText("No outages").performClick()
        compose.runOnIdle { assertEquals(null, value) }
        compose.onNodeWithText("Save schedule").performClick()
        compose.runOnIdle { assertEquals("No outages", value) }
    }

    @Test fun restoringTheProviderRequiresAnExplicitDecision() {
        val removed = mutableListOf<Pair<LocalDate, QueueId>>()
        val schedule = data.copy(current = Load.Ready(listOf(published.copy(manual = true))))
        val change = ScheduleActions({}, {}, { _, _, _ -> null }, { d, q -> removed.add(d to q) }, {}, {}, {}, {}, {})
        compose.setContent { FamilyTheme { ScheduleApp(schedule, change) } }
        compose.onNodeWithText("Use provider schedule").performScrollTo().performClick()
        compose.onNodeWithText("Cancel").performClick()
        compose.runOnIdle { check(removed.isEmpty()) }
        compose.onNodeWithText("Use provider schedule").performClick()
        compose.onNodeWithText("Replace").performClick()
        compose.runOnIdle { assertEquals(listOf(date to queue), removed) }
    }

    @Test fun weekPreservesScrollAndUsesOnlyTheDateArrows() {
        compose.setContent { FamilyTheme { AlertsApp(app, appActions, initialTab = Tab.CLASSES) } }
        compose.onNodeWithText("Week").performClick()
        compose.onNodeWithContentDescription("Next week").performClick()
        compose.onNodeWithText("7–11 Dec").assertIsDisplayed()
        compose.onNodeWithText("Grade journal").performScrollTo()
        compose.onNodeWithText("Today").assertIsDisplayed().performClick()
        compose.onNodeWithText("Next lecture").assertIsDisplayed()
        compose.onNodeWithText("Week").performClick()
        compose.onNodeWithText("Grade journal").assertIsDisplayed()
        compose.onNodeWithContentDescription("Back to this week").assertDoesNotExist()
        compose.onNodeWithContentDescription("Previous week").performScrollTo().performClick()
        compose.onNodeWithText("30 Nov – 4 Dec").assertIsDisplayed()
        compose.onNodeWithContentDescription("Back to this week").assertDoesNotExist()
    }

    @Test fun classesRefreshesOnTodayAndKeepsWeekFreeOfCurrentWarnings() {
        var reads = 0
        val callbacks = appActionsFor(actions, onRefresh = { reads++ })
        val model = mutableStateOf(app.copy(air = air(AirAlertState.ACTIVE)))
        compose.setContent { FamilyTheme { AlertsApp(model.value, callbacks, initialTab = Tab.CLASSES) } }
        compose.onNodeWithText("Air alert").assertIsDisplayed()
        compose.runOnIdle {
            check(reads > 0)
            model.value = model.value.copy(airStatus = SourceStatus.UNAVAILABLE)
        }
        compose.onNodeWithText("Alert status unavailable").assertIsDisplayed()
        compose.onNodeWithText("Week").performClick()
        compose.onNodeWithText("Alert status unavailable").assertDoesNotExist()
        compose.runOnIdle {
            reads = 0
            model.value = model.value.copy(airStatus = SourceStatus.AVAILABLE)
        }
        compose.onNodeWithText("Air alert").assertDoesNotExist()
        compose.onNodeWithText("Today").performClick()
        compose.onNodeWithText("Air alert").assertIsDisplayed()
        compose.runOnIdle { check(reads > 0) }
    }

    @Test fun weeklyNavigationCommitsDatesAndLessonsTogether() {
        compose.setContent { FamilyTheme { AlertsApp(app, appActions, initialTab = Tab.CLASSES) } }
        compose.onNodeWithText("Week").performClick()
        compose.waitForIdle()
        val folder = File("build/reports/week-frames").apply { mkdirs() }
        compose.mainClock.autoAdvance = false
        try {
            listOf("Next week", "Previous week").forEachIndexed { direction, button ->
                compose.onNodeWithContentDescription(button).performClick()
                val current = direction == 1
                repeat(18) { frame ->
                    compose.mainClock.advanceTimeByFrame()
                    val present = if (current) 1 else 0
                    compose.onAllNodesWithText("30 Nov – 4 Dec").assertCountEquals(present)
                    compose.onAllNodesWithText("Monday, 30 Nov (today)").assertCountEquals(present)
                    compose.onAllNodesWithText("7–11 Dec").assertCountEquals(1 - present)
                    compose.onAllNodesWithText("Monday, 7 Dec").assertCountEquals(1 - present)
                    folder.resolve("$direction-$frame.png").outputStream().use {
                        check(compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it))
                    }
                }
            }
        } finally { compose.mainClock.autoAdvance = true }
    }

    @Test fun choosingFromStatisticsReturnsToThoseStatistics() {
        val model = mutableStateOf(data.copy(settings = settings.copy(queue = null)))
        val io = ScheduleActions({}, { model.value = data.copy(settings = settings.copy(queue = it)) },
            { _, _, _ -> null }, { _, _ -> }, {}, {}, {}, {}, {})
        compose.setContent { FamilyTheme { ScheduleApp(model.value, io) } }
        compose.onNodeWithContentDescription("Power statistics").performClick()
        compose.onNodeWithText("Choose subqueue").performClick()
        compose.onNodeWithText("Choose from list").performClick()
        compose.onNodeWithText("1.2").performClick()
        repeat(2) { compose.onNodeWithContentDescription("Back").performClick() }
        compose.onNodeWithText("Statistics").assertIsDisplayed()
        compose.onNodeWithText("Choose subqueue").assertDoesNotExist()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Power").assertIsDisplayed()
    }

    @Test fun powerResultsReplaceTheWholePeriodEvenDuringQuickReversals() {
        val loaded = data.copy(archive = Load.Ready(archive))
        compose.setContent { FamilyTheme { PowerStatsPage(loaded) {} } }
        val title = compose.onNodeWithText("Time without planned outages")
        val origin = title.fetchSemanticsNode().boundsInRoot.top
        compose.mainClock.autoAdvance = false
        try {
            for ((label, days) in listOf("7 days" to 7, "All" to 43, "30 days" to 30, "7 days" to 7)) {
                compose.onNodeWithText(label).performClick()
                repeat(4) {
                    compose.mainClock.advanceTimeByFrame()
                    compose.onNodeWithText("Subqueue 1.2 · $days recorded days").assertIsDisplayed()
                    assertEquals(origin, title.fetchSemanticsNode().boundsInRoot.top, 0f)
                }
            }
        } finally { compose.mainClock.autoAdvance = true }
        compose.onNodeWithText("7 days").assertIsSelected()
    }

    @Test fun powerHistoryCanReachPastTheOldThirtyDayCutoff() {
        val archive = (1..38).map { i ->
            val d = date.minusDays(i.toLong())
            QueueSchedule(d, queue, ManualSchedule.parseRanges(d, "07:00-08:00", OutageKind.PLANNED), now, false)
        }
        compose.setContent { FamilyTheme { PowerStatsPage(data.copy(archive = Load.Ready(archive))) {} } }
        compose.onNodeWithText("All").performClick()
        for (count in listOf(7, 21, 35)) {
            compose.onNodeWithText("Show more · $count of 39").performScrollTo().performClick()
        }
        compose.onNodeWithText(archive.last().date.format(dayFormat)).performScrollTo().assertIsDisplayed()
    }

    @Test fun timetableDraftKeepsValidationUntilTextChanges() {
        val restore = androidx.compose.ui.test.junit4.StateRestorationTester(compose)
        // The sheet has its own window. Attach its content to the registry under test.
        restore.setContent { FamilyTheme { TimetableImportContent(null, appActions, {}) } }
        compose.onNode(hasSetTextAction()).performTextInput("sample42")
        compose.onNodeWithText("Review timetable").performScrollTo().performClick()
        val error = reviewTimetable("sample42").exceptionOrNull()!!.message!!
        compose.waitUntil(5000) { compose.onAllNodesWithText(error).fetchSemanticsNodes().isNotEmpty() }
        restore.emulateSavedInstanceStateRestore()
        compose.onNodeWithText(error).assertExists()
        compose.onNode(hasSetTextAction()).performTextReplacement("edited")
        compose.onNodeWithText(error).assertDoesNotExist()
    }

    @Test fun timetableReviewKeepsTheCurrentDataUntilConfirmation() {
        val original = app.timetable.data
        val source = ua.olex.alerts.sources.TimetableImport.toJson(original)
        assertEquals(original, reviewTimetable(source).getOrThrow())
        check(reviewTimetable("{invalid").isFailure)
        check(reviewTimetable("і".repeat(TIMETABLE_LIMIT / 2 + 1)).isFailure)
        check(reviewTimetable(ua.olex.alerts.sources.TimetableImport.toJson(original.copy(fridayCycle = listOf(9)))).isFailure)
        var saved = 0
        compose.setContent {
            FamilyTheme {
                ImportTimetableSheet(true, original, appActionsFor(actions, onImport = { assertEquals(original, it); saved++ })) {}
            }
        }
        compose.onNodeWithText("Review timetable").assertIsDisplayed()
        compose.runOnIdle { assertEquals(0, saved) }
        compose.onNodeWithText("Import timetable").performClick()
        compose.runOnIdle { assertEquals(1, saved) }
    }

    @Test fun agendaSortsActiveThenFutureEventsAndKeepsUncertainWindowsDistinct() {
        val events = dayEvents(app)
        assertEquals(events.map { it.start }.sorted(), events.map { it.start })
        assertEquals(listOf("Planned outage", "Possible outage", "Planned outage"), events.filter { it.power }.map { it.title })
        assertEquals(2, events.count { !it.power })
        val later = app.copy(schedule = data.copy(now = Instant.parse("2026-11-30T10:45:00Z")))
        val remaining = dayEvents(later)
        assertEquals("Planned outage", remaining.first().title)
        check(remaining.all { it.end > later.schedule.now })
        check(remaining.first().start <= later.schedule.now)
        check(remaining.drop(1).all { it.start > later.schedule.now })
    }

    @Test fun briefYieldsToAnAlertAndCanBeHiddenWithoutHidingTheAgenda() {
        val state = mutableStateOf(app)
        compose.setContent { FamilyTheme { AlertsApp(state.value, appActions) } }
        compose.mainClock.advanceTimeBy(1400)
        fun top(title: String) = compose.onNodeWithText(title).fetchSemanticsNode().boundsInRoot.top
        check(top("Daily brief") < top("Up next in 10 min"))
        compose.runOnIdle { state.value = app.copy(air = air(AirAlertState.ACTIVE)) }
        check(top("Daily brief") > top("Up next in 10 min"))
        compose.onNodeWithContentDescription("Preparing daily brief", useUnmergedTree = true).assertDoesNotExist()
        compose.runOnIdle { state.value = app.copy(schedule = data.copy(settings = settings.copy(showBrief = false))) }
        compose.onNodeWithText("Daily brief").assertDoesNotExist()
        compose.onNodeWithText("Up next in 10 min").assertIsDisplayed()
    }

    @Test fun nextAndLaterEventsAlignAndReadAsTimeRanges() {
        compose.setContent { FamilyTheme { AlertsApp(app, appActions) } }
        fun left(title: String) = compose.onNodeWithText(title, useUnmergedTree = true)
            .fetchSemanticsNode().boundsInRoot.left
        assertEquals(left("Lecture · Room 1-210"), left("Practice · Room 1-116"), 1f)
        compose.onNodeWithText("11:10 to 12:30").assertIsDisplayed()
        compose.onNodeWithText("Up next in 10 min").assertIsDisplayed()
        compose.onNodeWithText("12:00 to 14:00").performClick()
        compose.onNodeWithText("Next planned outage").assertIsDisplayed()
        compose.onNodeWithText("12:00 to 14:00").assertIsDisplayed()
        compose.onNodeWithContentDescription("Subqueue 1.2. Change").performClick()
        compose.onNodeWithText("Subqueue").assertIsDisplayed()
    }

    @Test fun classesUseTheSameSpokenRangesAsNow() {
        compose.setContent { FamilyTheme { AlertsApp(app, appActions, initialTab = Tab.CLASSES) } }
        compose.onNodeWithText("11:10 to 12:30").assertIsDisplayed()
        compose.onNodeWithText("13:00 to 14:20").assertIsDisplayed()
    }

    @Test fun foregroundIncludesEveryActiveEventAndEveryTiedStart() {
        val events = dayEvents(app)
        assertEquals(events.take(1), foregroundEvents(events, now))
        val noon = events[1].start
        val atNoon = dayEvents(app.copy(schedule = data.copy(now = noon)))
        val active = foregroundEvents(atNoon, noon)
        assertEquals(listOf(false, true), active.map { it.power })
        val tied = listOf(events[0].copy(start = noon), events[1])
        assertEquals(tied, foregroundEvents(tied + events.drop(2), now))
        assertEquals(emptyList<DayEvent>(), foregroundEvents(emptyList(), now))
    }

    @Test fun restoredSelectionAndReducedMotionUseSettledArtwork() {
        val restoration = androidx.compose.ui.test.junit4.StateRestorationTester(compose)
        restoration.setContent {
            FamilyTheme(dark = false) {
                CompositionLocalProvider(ua.olex.family.LocalAnimationsDisabled provides true) {
                    AlertsApp(app, appActions)
                }
            }
        }
        compose.mainClock.autoAdvance = false
        for (label in listOf("Map", "Power", "Classes", "Now")) {
            val button = compose.onNode(androidx.compose.ui.test.hasText(label) and androidx.compose.ui.test.isSelectable())
            button.performClick()
            repeat(3) { compose.mainClock.advanceTimeByFrame(); compose.waitForIdle() }
            button.assertIsSelected()
            val before = button.captureToImage().asAndroidBitmap()
            button.performClick()
            compose.mainClock.advanceTimeBy(700)
            compose.waitForIdle()
            check(before.sameAs(button.captureToImage().asAndroidBitmap())) { "$label moved with animations disabled" }
            restoration.emulateSavedInstanceStateRestore()
            compose.mainClock.advanceTimeByFrame()
            compose.waitForIdle()
            button.assertIsSelected()
            check(before.sameAs(button.captureToImage().asAndroidBitmap())) { "$label did not restore at rest" }
        }
    }

    /** Capture the incoming tab in this app at the Compose clock's actual timestamps. */
    @Test @Config(qualifiers = "w448dp-h997dp-xxhdpi")
    fun appTabFilm() = recordTab(true)

    @Test @Config(qualifiers = "w448dp-h997dp-xxhdpi")
    fun appTabFilmLight() = recordTab(false)

    private fun recordTab(dark: Boolean) {
        compose.setContent { FamilyTheme(dark = dark) { AlertsApp(app, appActions) } }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        val tab = compose.onNode(androidx.compose.ui.test.hasText("Classes") and androidx.compose.ui.test.isSelectable())
        val bounds = tab.fetchSemanticsNode().boundsInRoot
        val folder = File(if (dark) "build/reports/app-tab-film" else "build/reports/light/app-tab-film").apply { mkdirs() }
        val contentFolder = folder.resolve("content").apply { mkdirs() }
        val times = mutableListOf<Long>()
        val origin = compose.mainClock.currentTime
        fun captureTab() {
            val t = compose.mainClock.currentTime - origin
            val root = compose.onRoot().captureToImage().asAndroidBitmap()
            // Compare only the page body. Omit the moving FAB, bar, system insets and status text.
            val body = Bitmap.createBitmap(root, root.width / 10, root.height / 5,
                root.width * 4 / 5, root.height / 3)
            val reduced = Bitmap.createScaledBitmap(body, 180, 180 * body.height / body.width, true)
            contentFolder.resolve("$t.png").outputStream().use { check(reduced.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            val b = Bitmap.createBitmap(root, bounds.left.toInt(), bounds.top.toInt(), bounds.width.toInt(), bounds.height.toInt())
            folder.resolve("$t.png").outputStream().use { check(b.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            check(t == compose.mainClock.currentTime - origin)
            times.add(t)
        }
        captureTab()
        val action = tab.fetchSemanticsNode().config[androidx.compose.ui.semantics.SemanticsActions.OnClick].action
        compose.runOnUiThread { check(action?.invoke() == true) }
        repeat(24) { compose.mainClock.advanceTimeByFrame(); captureTab() }
        val data = org.json.JSONObject().put("density", compose.density.density.toDouble()).put("times_ms", org.json.JSONArray(times))
        folder.resolve("capture.json").writeText(data.toString())
    }

    private val queue = QueueId(1, 2)
    private val date = LocalDate.of(2026, 11, 30)
    private val now = Instant.parse("2026-11-30T09:00:00Z")
    private val settings = AlertSettings(PollMode.OFF, queue, false, 50, false)
    private val published = QueueSchedule(
        date, queue,
        ManualSchedule.parseRanges(date, "12:00-14:00; 19:00-22:00", OutageKind.PLANNED) +
            ManualSchedule.parseRanges(date, "17:00-18:00", OutageKind.POSSIBLE),
        now, false,
    )
    /** The other eleven subqueues, from the Khmelnytskoblenergo schedule published for 1 December 2026. */
    private val others = listOf("06:00-08:00; 14:00-18:00; 21:00-23:00", "", "08:00-10:00; 13:00-17:00; 20:00-23:00",
        "08:00-10:00; 13:00-17:00; 21:00-24:00", "10:00-13:00; 17:00-20:00", "10:00-14:00; 17:00-20:00",
        "11:00-14:00; 18:00-22:00", "11:00-14:00; 18:00-22:00", "08:00-11:00; 14:00-18:00; 23:00-24:00",
        "08:00-11:00; 14:00-18:00; 23:00-24:00", "06:00-08:00; 18:00-21:00", "06:00-08:00; 11:00-14:00; 18:00-21:00")
        .zip(QueueId.all).filter { it.second != queue }
        .map { (ranges, q) -> QueueSchedule(date, q, ManualSchedule.parseRanges(date, ranges, OutageKind.PLANNED), now, false) }
    private fun point(name: String, lon: Double?, lat: Double?, uid: String? = null, role: ua.olex.alerts.model.PointRole = ua.olex.alerts.model.PointRole.AT, oblast: String? = null) =
        ua.olex.alerts.model.ThreatPoint(name, lon, lat, uid, role == ua.olex.alerts.model.PointRole.FROM, role = role, oblast = oblast)
    private val TO = ua.olex.alerts.model.PointRole.TO
    private val FROM = ua.olex.alerts.model.PointRole.FROM
    /** Reports as the Air Force channel words them: three under the gallery's alerts, one over a calm oblast that the map must not show. */
    private val threats = listOf(
        ua.olex.alerts.model.Threat("t1", now.minusSeconds(240), ua.olex.alerts.model.ThreatType.JET_DRONE, listOf(point("Чернігівщини", null, null, "25", FROM), point("Броварська", 30.79, 50.51, role = TO, oblast = "14")), "🏍 Реактивний БпЛА з Чернігівщини на Київщину у напрямку Броварів"),
        ua.olex.alerts.model.Threat("t2", now.minusSeconds(600), ua.olex.alerts.model.ThreatType.DRONE, listOf(point("Чугуївська", 36.69, 49.84, oblast = "22"), point("Харківська", 36.23, 49.99, role = TO, oblast = "22")), "🛵 БпЛА в районі Чугуєва курсом на Харків", 290.0),
        ua.olex.alerts.model.Threat("t3", now.minusSeconds(90), ua.olex.alerts.model.ThreatType.BALLISTIC, listOf(point("Харківщину", null, null, "22", TO)), "🚀 Загроза балістики на Харківщину"),
        ua.olex.alerts.model.Threat("t5", now.minusSeconds(180), ua.olex.alerts.model.ThreatType.BOMB, listOf(point("Куп'янська", 37.61, 49.71, oblast = "22")), "💣 КАБи на Куп'янськ"),
        ua.olex.alerts.model.Threat("t4", now.minusSeconds(1900), ua.olex.alerts.model.ThreatType.DRONE, listOf(point("Черкащини", null, null, "24")), "🛵 БпЛА на Черкащині"),
    )
    private val detail = ua.olex.alerts.model.AlertDetail(now.minusSeconds(40),
        listOf(
            ua.olex.alerts.model.HromadaAlert("1043", "19/Полтавський район", "Великорублівська", 34.7772, 49.8594, setOf(ua.olex.alerts.model.AlertKind.AIR), ua.olex.alerts.model.AirAlertLevel.YELLOW, now.minusSeconds(700)),
            ua.olex.alerts.model.HromadaAlert("1174", "20/Сумський район", "Бездрицька", 34.9373, 50.8978, setOf(ua.olex.alerts.model.AlertKind.SHELLING), ua.olex.alerts.model.AirAlertLevel.RED, now.minusSeconds(3000)),
        ),
        emptyMap(),
        mapOf("22" to setOf(ua.olex.alerts.model.AlertCause.DRONES, ua.olex.alerts.model.AlertCause.BALLISTIC, ua.olex.alerts.model.AlertCause.BOMBS), "14" to setOf(ua.olex.alerts.model.AlertCause.DRONES)),
        emptyMap(),
    )
    private val gridEvents = listOf(
        ua.olex.alerts.model.GridEvent("s", now.minusSeconds(3 * 3600), ua.olex.alerts.model.GridKind.SCHEDULES, emptySet(), 0.5, 3.5, date.plusDays(1), "Information about consumption limits"),
        ua.olex.alerts.model.GridEvent("a", now.minusSeconds(5 * 3600), ua.olex.alerts.model.GridKind.ATTACK, setOf("14", "22"), null, null, null, "State of the grid"),
    )
    private val pastWeek = (1..7).map { d -> QueueSchedule(date.minusDays(d.toLong()), queue, ManualSchedule.parseRanges(date.minusDays(d.toLong()), if (d % 2 == 0) "06:00-09:00; 18:00-21:00" else "08:00-12:00; 16:00-18:00", OutageKind.PLANNED), now, false) }
    private val data = ScheduleState(now, settings.copy(hasToken = true, mode = PollMode.LIVE), Load.Ready(listOf(published) + others), SourceStatus.AVAILABLE, false, ReminderAccess(true, false), Load.Ready(pastWeek),
        ua.olex.alerts.model.GridAssessment.assess(gridEvents, now, date, "3") { oblastNames[it] ?: it })
    private val actions = ScheduleActions({}, {}, { _, _, _ -> null }, { _, _ -> }, {}, {}, {}, {}, {})
    private fun appActionsFor(schedule: ScheduleActions, onImport: (ua.olex.alerts.model.TimetableData) -> Unit = {}, onRefresh: () -> Unit = {}, onReports: suspend () -> Unit = {}, openUrl: (String) -> Unit = {}) = AppActions(schedule, onRefreshAir = onRefresh, onSaveToken = { null }, onRemoveToken = {}, onMode = {}, onCharge = {},
        onAlarmStream = {}, onNeighbours = {}, onSmartPolling = {}, onNearbyFull = {}, onPowerBack = {}, onRaion = {}, onRefreshThreats = onReports, onWeekShift = {}, onFridayOffset = {}, onClassReminders = {}, onPickTimetable = {}, onImportTimetable = onImport, onDismissTimetable = {},
        onResetTimetable = {}, onTestAlert = {}, onDoNotDisturb = {}, onBattery = {}, onOpenUrl = openUrl)
    private val appActions = appActionsFor(actions)

    private fun air(value: AirAlertState, others: Map<String, AirAlertState> = emptyMap(), checked: Instant = now.minusSeconds(40)): AirSnapshot {
        val base = oblastNames.keys.associateWith { AirAlertState.NO_ALERT_REPORTED }
        val raions = buildMap<String, Instant?> {
            if (value == AirAlertState.ACTIVE) put("3/Хмельницький район", now.minusSeconds(2400))
            if (value == AirAlertState.PARTIAL) put("3/Шепетівський район", now.minusSeconds(900))
            if (others.isNotEmpty()) {
                listOf("Харківський", "Чугуївський", "Ізюмський", "Куп'янський", "Лозівський", "Богодухівський", "Берестинський").forEach { put("22/$it район", now.minusSeconds(5000)) }
                listOf("Бучанський", "Броварський", "Фастівський").forEach { put("14/$it район", now.minusSeconds(1200)) }
            }
        }
        // As the live feed has it: Kharkiv red (the front), Kyiv oblast yellow, and Crimea, Luhansk and Sevastopol under alert all the time.
        val levels = if (others.isEmpty()) emptyMap() else raions.keys.associateWith { if (it.startsWith("22/")) ua.olex.alerts.model.AirAlertLevel.RED else ua.olex.alerts.model.AirAlertLevel.YELLOW } +
            mapOf("16" to ua.olex.alerts.model.AirAlertLevel.RED)
        val always = if (others.isEmpty()) emptyMap() else mapOf("16" to AirAlertState.ACTIVE, "29" to AirAlertState.ACTIVE, "30" to AirAlertState.ACTIVE)
        // A single active raion makes the oblast partial.
        return AirSnapshot(base + always + others + (HOME_OBLAST to if (value == AirAlertState.ACTIVE) AirAlertState.PARTIAL else value), checked, raions, levels)
    }

    private fun period(start: String, end: String?) = ua.olex.alerts.model.AirAlertPeriod(start + end, "3", "3", Instant.parse(start), end?.let(Instant::parse), null)
    private val history = AlertHistory(listOf(
        period("2026-11-30T08:10:00Z", null), period("2026-11-29T19:00:00Z", "2026-11-29T21:40:00Z"),
        period("2026-11-27T02:20:00Z", "2026-11-27T04:05:00Z"), period("2026-11-20T10:00:00Z", "2026-11-20T10:50:00Z"),
    ), now.minusSeconds(600))
    /** Six weeks of every subqueue, as the phone would have saved them, for the statistics. */
    private val shapes = listOf("06:00-08:00; 14:00-18:00; 21:00-23:00", "no outages", "08:00-10:00; 13:00-17:00; 20:00-23:00", "10:00-13:00; 17:00-20:00",
        "11:00-14:00; 18:00-22:00", "08:00-11:00; 14:00-18:00; 23:00-24:00", "06:00-08:00; 18:00-21:00", "02:00-06:00; 14:00-18:00; 22:00-24:00")
    private val archive = (1..42).flatMap { d -> val day = date.minusDays(d.toLong()); QueueId.all.mapIndexed { i, q ->
        QueueSchedule(day, q, ManualSchedule.parseRanges(day, shapes[(i + d / 2) % shapes.size], OutageKind.PLANNED), now, false) } }
    private val outlookModel = ua.olex.alerts.data.parseOutlook(File("src/main/assets/predictor.json").readText())
    private val seen = ua.olex.alerts.model.ObservedLog(listOf(1L to 2L, 3L to 4L, 5L to 6L, 7L to 8L), 0,
        mapOf(ua.olex.alerts.model.RiskBand.LOW to ua.olex.alerts.model.BandCount(212, 3), ua.olex.alerts.model.RiskBand.RAISED to ua.olex.alerts.model.BandCount(41, 5)))
    private val app = AppState(data, air(AirAlertState.NO_ALERT_REPORTED), SourceStatus.AVAILABLE, Load.Ready(history), "1", outlook = outlookModel, observed = seen)
    private val pushData = data.copy(settings = settings.copy(mode = PollMode.PUSH))
    /** Three states of the phone, one push that arrived at a lower priority and one that never came. */
    private val pushLog = listOf(Triple(1, 1_200, "screen=1"), Triple(2, 2_900, "screen=1"), Triple(3, 2_100, "screen=0"), Triple(4, 6_300, "screen=0 asleep=1"),
        Triple(6, 48_000, "screen=0 asleep=1")).joinToString("\n") { (n, took, phone) ->
        val at = now.toEpochMilli() - 40_000_000 + n * 3_600_000L
        "R $at kind=test n=$n sent=${at - took} asked=1 priority=${if (n == 6) 2 else 1} $phone\nS $at shown 900\nS $at clock 1000 ahead=40 error=25"
    }
    private val halves = app.copy(schedule = data.copy(now = Instant.parse("2026-11-30T10:45:00Z"), current = Load.Ready(data.rows.map { if (it.queue == queue && it.date == date) it.copy(intervals =
        ManualSchedule.parseRanges(date, "12:30-14:00; 19:15-22:45", OutageKind.PLANNED) + ManualSchedule.parseRanges(date, "17:00-18:30", OutageKind.POSSIBLE)) else it })))
    private val noToken = app.copy(schedule = data.copy(settings = settings), air = null, airStatus = SourceStatus.NO_TOKEN, historyRead = Load.Ready(null))

    @Test fun powerWaitsForTheFirstReadWithoutHidingCivilAlerts() {
        val state = mutableStateOf(data.copy(current = Load.Loading, archive = Load.Loading))
        compose.setContent {
            CompositionLocalProvider(LocalInline provides true) { FamilyTheme { AlertsApp(app.copy(schedule = state.value), appActions) } }
        }
        compose.onNodeWithText("No alert reported").assertIsDisplayed()
        compose.onNodeWithText("Reading saved schedules").performScrollTo().assertIsDisplayed()
        compose.onNode(androidx.compose.ui.test.hasText("Power") and androidx.compose.ui.test.isSelectable()).performClick()
        compose.onNodeWithContentDescription("Reading saved schedules").assertIsDisplayed()
        compose.onNodeWithText("Choose your subqueue").assertDoesNotExist()
        compose.runOnIdle {
            state.value = state.value.copy(current = Load.Failed("Read failed") {
                state.value = state.value.copy(current = Load.Ready(emptyList()))
            })
        }
        compose.onNodeWithText("Retry").performClick()
        compose.onNodeWithContentDescription("Power statistics").performClick()
        compose.onNodeWithContentDescription("Reading schedule history").assertIsDisplayed()
        compose.onNodeWithText("Nothing saved yet").assertDoesNotExist()
        compose.runOnIdle { state.value = state.value.copy(archive = Load.Ready(emptyList())) }
        compose.mainClock.advanceTimeBy(1000)
        compose.onNodeWithText("Nothing saved yet").assertIsDisplayed()
    }

    @Test fun localAlertHistoryWaitsForThePhoneBeforeReportingNoRecords() {
        val state = mutableStateOf(noToken.copy(historyRead = Load.Loading))
        compose.setContent { FamilyTheme { AlertsApp(state.value, appActions, initialOverlay = Overlay.HISTORY) } }
        compose.onNodeWithContentDescription("Reading saved alert history").assertIsDisplayed()
        compose.onNodeWithText("No alerts recorded yet").assertDoesNotExist()
        compose.runOnIdle { state.value = noToken }
        compose.mainClock.advanceTimeBy(1000)
        compose.onNodeWithText("No alerts recorded yet").assertIsDisplayed()
    }

    @Test fun unmatchedSubqueueSchedulesExplainTheMissingComparison() {
        val saved = others.first().copy(date = date.minusDays(1), intervals = emptyList())
        val state = data.copy(current = Load.Ready(listOf(published)), archive = Load.Ready(listOf(saved)))
        compose.setContent { FamilyTheme { PowerStatsPage(state) {} } }
        compose.onNodeWithText("Subqueue 1.2 · 1 recorded day").assertIsDisplayed()
        compose.onNodeWithText("Planned outages · 30 Nov").assertIsDisplayed()
        compose.onNodeWithText("30 Nov").assertDoesNotExist()
        compose.onNodeWithContentDescription("Planned hours without power per day, 1 days.").assertDoesNotExist()
        compose.onNodeWithText("No dates in common.", substring = true).performScrollTo().assertIsDisplayed()
    }

    @Test fun historyPeriodFollowsTapAndSwipeAndKeepsExpandedStatistics() {
        compose.setContent { FamilyTheme { HistoryScreen(app, history, {}, {}, {}) } }
        compose.onNodeWithText("Statistics").performScrollTo().performClick()
        compose.onNodeWithText("30 days").assertIsDisplayed().performClick()
        compose.onNodeWithText("4 alerts in the last 30 days").assertIsDisplayed()
        compose.onNodeWithText("3 alerts in the last 7 days").assertDoesNotExist()
        compose.onRoot().performTouchInput { swipeRight() }
        compose.onNodeWithText("7 days").assertIsSelected()
        compose.onNodeWithText("3 alerts in the last 7 days").assertIsDisplayed()
        compose.onNodeWithText("Longest", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        compose.onRoot().performTouchInput { swipeRight() }
        compose.onNodeWithText("7 days").assertIsSelected()
    }

    @Test fun powerPeriodsSwipeWithoutWrappingAndReturnToSummary() {
        compose.setContent { FamilyTheme { PowerStatsPage(data) {} } }
        compose.onNodeWithText("30 days").assertIsSelected()
        compose.onRoot().performTouchInput { swipeLeft() }
        compose.onNodeWithText("All").assertIsSelected()
        compose.onRoot().performTouchInput { swipeLeft() }
        compose.onNodeWithText("All").assertIsSelected()
        compose.onNodeWithText("7 days").performClick()
        compose.onNodeWithText("7 days").assertIsSelected()
        compose.onRoot().performTouchInput { swipeLeft() }
        compose.onNodeWithText("30 days").assertIsSelected()
    }

    @Test fun oldSchedulesStayReachableOutsideTheDefaultRange() {
        val history = listOf(published.copy(date = date.minusDays(45), intervals = emptyList()))
        val state = data.copy(archive = Load.Ready(history), current = Load.Ready(emptyList()))
        compose.setContent { FamilyTheme { PowerStatsPage(state) {} } }
        compose.onNodeWithText("No records for this period").assertIsDisplayed()
        compose.onNodeWithText("Show all").performClick()
        compose.onNodeWithText("No planned outages").performScrollTo().assertIsDisplayed()
    }

    @Test fun emptyJournalRefreshKeepsGradesAndCorruptRowsCanBeRemoved() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val store = context.getSharedPreferences("personal-journal", android.content.Context.MODE_PRIVATE)
        val grades = listOf("Test" to "9")
        check(saveGrades(store, "Logic", grades))
        check(!saveGrades(store, "Logic", emptyList()))
        check(!saveGrades(store, "Logic", listOf("Test" to " ")))
        check(savedGrades(store.all["Logic"]) == grades)
        check(savedGrades("not-json") == null && savedGrades("[[1]]") == null)
        store.edit { putString("Logic", "[[null,2]]") }
        compose.setContent { FamilyTheme { JournalPage({}, {}) } }
        compose.onNodeWithText("Logic").performClick()
        compose.onNodeWithText("Could not read saved grades.", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Remove from device").performClick()
        compose.onNodeWithText("Remove").performClick()
        check(!store.contains("Logic"))
    }

    @Test fun removingASubjectRequiresConfirmationAndPausesAutomaticReimport() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
        val store = context.getSharedPreferences("personal-journal", android.content.Context.MODE_PRIVATE)
        val options = context.getSharedPreferences("journal-options", android.content.Context.MODE_PRIVATE)
        store.edit { putString("Logic", "[]") }
        options.edit { putString("subjects", "fixture") }
        compose.setContent { FamilyTheme { JournalPage({}, {}) } }
        compose.onNodeWithText("Logic").performClick()
        compose.onNodeWithText("Remove from device").performClick()
        compose.onNodeWithText("Cancel").performClick()
        check(store.contains("Logic") && !options.contains("refresh-paused"))
        compose.onNodeWithText("Remove from device").performClick()
        compose.onNodeWithText("Remove").performClick()
        compose.onNodeWithText("Sign in").assertIsDisplayed()
        check(!store.contains("Logic") && options.getBoolean("refresh-paused", false))
    }

    @Test fun allSubqueuesKeepTheirTimesAndChoiceAtBothTextSizes() {
        val folder = File("build/reports/ui-previews").apply { mkdirs() }
        val scale = mutableStateOf(1f)
        val selection = mutableStateOf<QueueId?>(queue)
        compose.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, scale.value)) {
                FamilyTheme(dark = scale.value == 1f) {
                    androidx.compose.material3.Surface {
                        androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.verticalScroll(
                            androidx.compose.foundation.rememberScrollState())) {
                            AllQueues(data, date, selection.value) { selection.value = it }
                        }
                    }
                }
            }
        }
        for (size in listOf(1f, 2f)) {
            compose.runOnIdle { scale.value = size }
            compose.onNodeWithText("All subqueues").performScrollTo()
            compose.onNodeWithText("* Possible").assertIsDisplayed()
            compose.onNodeWithContentDescription("Subqueue 1.2. Yours", substring = true).assertIsDisplayed()
            compose.waitForIdle()
            val name = if (size == 1f) "queues-dark" else "queues-large"
            folder.resolve("$name.png").outputStream().use {
                check(compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it))
            }
            compose.onNodeWithText("6.2", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
        }
        compose.onNodeWithContentDescription("Subqueue 6.2.", substring = true).performClick()
        compose.runOnIdle { assertEquals(QueueId(6, 2), selection.value) }
    }

    @Test
    fun rendersEveryScreenAndKeyStates() {
        val output = File("build/reports/ui-previews").apply { mkdirs() }
        val alert = app.copy(air = air(AirAlertState.ACTIVE, mapOf("22" to AirAlertState.ACTIVE, "14" to AirAlertState.PARTIAL)))
        val overlap = Instant.parse("2026-11-30T10:10:00Z")
        val during = app.copy(schedule = data.copy(now = overlap),
            air = air(AirAlertState.NO_ALERT_REPORTED, checked = overlap.minusSeconds(30)))
        val pages = listOf(
            Page("now-calm", app, "Now"),
            Page("brief", app, "Now"),
            Page("brief-revised", app.copy(schedule = data.copy(current = Load.Ready(listOf(published.copy(
                revision = ua.olex.alerts.data.ScheduleRevision(now.minusSeconds(180), listOf(published.intervals.first().copy(
                    start = published.intervals.first().start.minusSeconds(3600))) + published.intervals.drop(1))))))),
                "Now"),
            Page("brief-offline", app.copy(schedule = data.copy(source = SourceStatus.UNAVAILABLE)), "Now"),
            Page("brief-ask", app, "Ask Alerts", overlay = Overlay.ASK),
            Page("brief-answer", app, "Ask Alerts", overlay = Overlay.ASK, openText = "When can I charge?"),
            Page("brief-ai", app, "On-device AI", overlay = Overlay.NANO),
            Page("now-overlap", during, "Now"),
            Page("classes-live", during, "Classes", tab = Tab.CLASSES),
            Page("schedule-possible", app.copy(schedule = data.copy(now = Instant.parse("2026-11-30T15:15:00Z"))), "Power", tab = Tab.SCHEDULE),
            Page("now-alert", alert, "Now"),
            Page("now-red", alert.copy(air = air(AirAlertState.ACTIVE).copy(
                levels = mapOf(HOME_OBLAST to ua.olex.alerts.model.AirAlertLevel.RED))), "Now"),
            Page("now-rate-limited", app.copy(airStatus = SourceStatus.RATE_LIMITED), "Now"),
            Page("now-raised", app.copy(air = air(AirAlertState.NO_ALERT_REPORTED, mapOf("5" to AirAlertState.ACTIVE, "10" to AirAlertState.ACTIVE, "4" to AirAlertState.PARTIAL, "27" to AirAlertState.ACTIVE))), "Now"),
            Page("now-partial", app.copy(air = air(AirAlertState.PARTIAL)), "Now"),
            Page("now-stale", app.copy(air = air(AirAlertState.NO_ALERT_REPORTED, checked = now.minusSeconds(3 * 3600)), airStatus = SourceStatus.UNAVAILABLE), "Now"),
            Page("now-unauthorized", app.copy(airStatus = SourceStatus.UNAUTHORIZED), "Now"),
            Page("now-no-token", noToken, "Now"),
            Page("now-offline-empty", noToken.copy(airStatus = SourceStatus.UNAVAILABLE), "Now"),
            Page("now-no-queue", app.copy(schedule = data.copy(settings = data.settings!!.copy(queue = null))), "Now"),
            Page("map", alert.copy(reports = ReportSnapshot(threats, now), detail = detail), "Map", tab = Tab.MAP),
            Page("map-incomplete", alert.copy(air = air(AirAlertState.NO_ALERT_REPORTED).copy(
                states = air(AirAlertState.NO_ALERT_REPORTED).states - HOME_OBLAST)), "Map", tab = Tab.MAP),
            Page("map-search", alert, "Map details", tab = Tab.MAP),
            Page("map-no-matches", alert, "Map details", tab = Tab.MAP),
            Page("map-regions", alert, "Map details", tab = Tab.MAP),
            Page("map-empty", noToken, "Map", tab = Tab.MAP),
            Page("now-reading", app.copy(schedule = data.copy(current = Load.Loading)), "Now"),
            Page("schedule-reading", app.copy(schedule = data.copy(current = Load.Loading)), "Power", tab = Tab.SCHEDULE),
            Page("schedule-local-error", app.copy(schedule = data.copy(current = Load.Failed("Could not read saved schedules.") {})), "Could not load", tab = Tab.SCHEDULE),
            Page("schedule-compare", app, "Power", tab = Tab.SCHEDULE),
            Page("schedule", app, "Power", tab = Tab.SCHEDULE),
            Page("schedule-manual", app.copy(schedule = data.copy(current = Load.Ready(listOf(published.copy(manual = true))))), "Power", tab = Tab.SCHEDULE),
            Page("manual-empty-day", app, "Manual schedule", tab = Tab.SCHEDULE, openText = "Enter schedule manually"),
            Page("manual-editor", app, "Manual schedule", tab = Tab.SCHEDULE, openText = "Enter schedule manually"),
            Page("schedule-off", app.copy(schedule = data.copy(now = Instant.parse("2026-11-30T10:30:00Z"))), "Power", tab = Tab.SCHEDULE),
            Page("schedule-halves", halves, "Power", tab = Tab.SCHEDULE),
            Page("schedule-tomorrow", app.copy(schedule = data.copy(current = Load.Ready(data.rows + data.rows.map { it.copy(date = date.plusDays(1), intervals = it.intervals.map { w -> w.copy(start = w.start.plus(java.time.Duration.ofDays(1)), end = w.end.plus(java.time.Duration.ofDays(1))) }) }))), "Power", tab = Tab.SCHEDULE, day = 1),
            Page("schedule-tomorrow-empty", app, "Power", tab = Tab.SCHEDULE, day = 1),
            Page("schedule-overnight", app.copy(schedule = data.copy(current = Load.Ready(listOf(published.copy(
                intervals = ManualSchedule.parseRanges(date, "23:00-01:00", OutageKind.PLANNED)))))),
                "Power", tab = Tab.SCHEDULE, day = 1),
            Page("schedule-calm", app.copy(schedule = data.copy(current = Load.Ready(data.rows.map { if (it.queue == queue && it.date == date) it.copy(intervals = emptyList()) else it }))), "Power", tab = Tab.SCHEDULE),
            Page("schedule-no-queue", app.copy(schedule = data.copy(settings = data.settings.copy(queue = null))), "Power", tab = Tab.SCHEDULE),
            Page("schedule-offline", app.copy(schedule = data.copy(source = SourceStatus.UNAVAILABLE, current = Load.Ready(emptyList()))), "Power", tab = Tab.SCHEDULE),
            Page("classes", app, "Classes", tab = Tab.CLASSES),
            Page("grade-journal", app, "Grade journal", tab = Tab.CLASSES, overlay = Overlay.JOURNAL),
            Page("classes-alert", alert, "Classes", tab = Tab.CLASSES),
            Page("classes-last-weekend", app.copy(schedule = data.copy(now = Instant.parse("2026-12-19T10:00:00Z"))), "Classes", tab = Tab.CLASSES),
            Page("classes-end", app.copy(schedule = data.copy(now = Instant.parse("2026-12-29T10:00:00Z"))), "Classes", tab = Tab.CLASSES),
            Page("classes-next-week", app, "Classes", tab = Tab.CLASSES, openText = "Week"),
            Page("classes-expanded", app, "Classes", tab = Tab.CLASSES),
            Page("classes-week-view", app, "Classes", tab = Tab.CLASSES, openText = "Week"),
            Page("history", app, "Alert history", tab = Tab.MAP, overlay = Overlay.HISTORY),
            Page("history-expanded", app, "Statistics", tab = Tab.MAP, overlay = Overlay.HISTORY, openText = "Statistics"),
            Page("history-unavailable", app.copy(historyRead = Load.Ready(null), historyStatus = SourceStatus.UNAVAILABLE), "Alert history", tab = Tab.MAP, overlay = Overlay.HISTORY),
            Page("map-reports-offline", alert.copy(reports = ReportSnapshot(threats, now).unavailable()), "Map", tab = Tab.MAP),
            Page("map-stale", alert.copy(airStatus = SourceStatus.UNAVAILABLE), "Map", tab = Tab.MAP),
            Page("schedule-incomplete", app.copy(schedule = data.copy(settings = settings.copy(queue = null), current = Load.Ready(listOf(published)))), "Power", tab = Tab.SCHEDULE),
            Page("history-token", app.copy(historyRead = Load.Ready(null), historyStatus = SourceStatus.UNAUTHORIZED), "History unavailable", tab = Tab.MAP, overlay = Overlay.HISTORY),
            Page("history-limited", app.copy(historyRead = Load.Ready(null), historyStatus = SourceStatus.RATE_LIMITED), "History unavailable", tab = Tab.MAP, overlay = Overlay.HISTORY),
            Page("history-reading", noToken.copy(historyRead = Load.Loading), "Alert history", tab = Tab.MAP, overlay = Overlay.HISTORY),
            Page("history-local-error", noToken.copy(historyRead = Load.Failed("Could not read saved alert history.") {}), "Could not load", tab = Tab.MAP, overlay = Overlay.HISTORY),
            Page("history-loading", app.copy(historyRead = Load.Ready(null)), "Alert history", tab = Tab.MAP, overlay = Overlay.HISTORY),
            Page("history-no-token", noToken, "Alert history", tab = Tab.MAP, overlay = Overlay.HISTORY),
            Page("settings", app, "Settings", overlay = Overlay.SETTINGS),
            Page("settings-bare", noToken, "Settings", overlay = Overlay.SETTINGS),
            Page("settings-region-unset", noToken.copy(schedule = data.copy(settings = settings.copy(queue = null))), "Region", overlay = Overlay.REGION),
            Page("settings-region", app, "Region", overlay = Overlay.REGION),
            Page("settings-alerts", app, "Air alerts", overlay = Overlay.ALERTS),
            Page("air-channel-blocked", app.copy(schedule = data.copy(access = data.access.copy(airChannelEnabled = false))), "Air alerts", overlay = Overlay.ALERTS),
            Page("settings-reminders", app, "Reminders", overlay = Overlay.REMINDERS),
            Page("notifications-denied", app.copy(schedule = data.copy(access = ReminderAccess(false, true))), "Reminders", overlay = Overlay.REMINDERS),
            Page("exact-alarms-denied", app.copy(schedule = data.copy(access = ReminderAccess(true, false))), "Reminders", overlay = Overlay.REMINDERS),
            Page("raion", app, "Your raion", overlay = Overlay.RAION),
            Page("timetable-import", app, "Paste a timetable", overlay = Overlay.IMPORT_TIMETABLE),
            Page("timetable-review", app.copy(timetableFile = app.timetable.data), "Review timetable", overlay = Overlay.IMPORT_TIMETABLE),
            Page("settings-about", app, "About", overlay = Overlay.ABOUT),
            Page("timetable", app, "Timetable", overlay = Overlay.TIMETABLE),
            Page("token", app, "alerts.in.ua token", overlay = Overlay.TOKEN),
            Page("mode", app, "Monitoring", overlay = Overlay.MODE),
            Page("mode-no-push", app.copy(pushConfigured = false), "Monitoring", overlay = Overlay.MODE),
            Page("mode-push", app.copy(schedule = data.copy(settings = settings.copy(mode = ua.olex.alerts.data.PollMode.PUSH))), "Monitoring", overlay = Overlay.MODE),
            Page("push-speed", app.copy(schedule = pushData, pushSpeed = Load.Ready(PushSpeed())), "Push speed", overlay = Overlay.PUSH_SPEED),
            Page("push-speed-running", app.copy(schedule = pushData, pushSpeed = Load.Ready(PushSpeed(ua.olex.alerts.model.PushReport.of(pushLog), now.toEpochMilli() + 200_000_000))),
                "Push speed", overlay = Overlay.PUSH_SPEED),
            Page("settings-alerts-push", app.copy(schedule = pushData), "Air alerts", overlay = Overlay.ALERTS),
            Page("charge", app, "Charge reminder", overlay = Overlay.CHARGE),
            Page("outlook", app, "Outlook", overlay = Overlay.OUTLOOK),
            Page("power-stats-no-queue", app.copy(schedule = data.copy(settings = settings.copy(queue = null))),
                "Statistics", tab = Tab.SCHEDULE, openAction = "Power statistics"),
            Page("power-stats-single", app.copy(schedule = data.copy(current = Load.Ready(listOf(published)), archive = Load.Ready(emptyList()))),
                "Statistics", tab = Tab.SCHEDULE, openAction = "Power statistics"),
            Page("power-stats-list", app.copy(schedule = data.copy(archive = Load.Ready(archive))), "Statistics", tab = Tab.SCHEDULE, openAction = "Power statistics"),
            Page("power-stats-reading", app.copy(schedule = data.copy(archive = Load.Loading)), "Statistics", tab = Tab.SCHEDULE, openAction = "Power statistics"),
            Page("power-stats-older", app.copy(schedule = data.copy(archive = Load.Ready(listOf(published.copy(date = date.minusDays(45), intervals = emptyList()))),
                current = Load.Ready(emptyList()))), "Statistics", tab = Tab.SCHEDULE, openAction = "Power statistics"),
            Page("power-stats", app.copy(schedule = data.copy(archive = Load.Ready(archive))), "Statistics", tab = Tab.SCHEDULE, openAction = "Power statistics"),
            Page("power-stats-empty", app.copy(schedule = data.copy(archive = Load.Ready(emptyList()), current = Load.Ready(emptyList()))), "Statistics", tab = Tab.SCHEDULE, openAction = "Power statistics"),
            Page("queue", app, "Subqueue", overlay = Overlay.QUEUE),
            Page("queue-list-last", app.copy(schedule = data.copy(settings = settings.copy(queue = QueueId(6, 2)))), "Outage subqueue", overlay = Overlay.QUEUE_LIST),
            Page("queue-list", app, "Outage subqueue", overlay = Overlay.QUEUE_LIST),
        )
        val variants = listOf(Variant("light", false, 1f), Variant("dark", true, 1f), Variant("large-font", false, 2f))
        val index = mutableIntStateOf(0)
        compose.setContent {
            val page = pages[index.intValue / variants.size]
            val variant = variants[index.intValue % variants.size]
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalDensity provides Density(density, variant.fontScale), LocalInline provides true) {
                FamilyTheme(dark = variant.dark) {
                    key(page.name, variant.name) { AlertsApp(page.state, appActions, initialTab = page.tab, initialOverlay = page.overlay, initialDay = page.day) }
                }
            }
        }
        pages.forEachIndexed { pageIndex, page ->
            variants.forEachIndexed { variantIndex, variant ->
                compose.runOnIdle { index.intValue = pageIndex * variants.size + variantIndex }
                if (page.tab == Tab.NOW && page.overlay == null) {
                    // Let the new page enter composition before advancing its first sweep.
                    compose.waitForIdle()
                    compose.mainClock.advanceTimeBy(1400)
                    if (page.state.schedule.current != Load.Loading) {
                        compose.onNodeWithContentDescription("Preparing daily brief", useUnmergedTree = true).assertDoesNotExist()
                    }
                }
                page.openAction?.let { compose.onNodeWithContentDescription(it).performClick() }
                page.openText?.let { text ->
                    val item = compose.onNodeWithText(text)
                    if (text != "Week") item.performScrollTo()
                    item.assertIsDisplayed().performClick()
                }
                if (page.name == "schedule-compare") {
                    compose.onNodeWithText("Compare subqueues").assertDoesNotExist()
                    compose.onNodeWithText("6.2", useUnmergedTree = true).performScrollTo().assertIsDisplayed()
                    compose.onNodeWithText("All subqueues").performScrollTo()
                    compose.onNodeWithText("1.1", useUnmergedTree = true).assertIsDisplayed()
                    compose.onNodeWithText("1.2", useUnmergedTree = true).assertIsDisplayed()
                }
                if (page.name == "history-expanded") {
                    compose.onNodeWithText("Longest", useUnmergedTree = true).assertIsDisplayed()
                }
                if (page.tab == Tab.MAP && page.overlay == null && page.state.air != null) compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Show all of Ukraine").fetchSemanticsNodes().isNotEmpty() }
                when (page.name) {
                    "map-search", "map-no-matches", "map-regions" -> {
                        if (page.name == "map-regions") {
                            compose.onNodeWithContentDescription("Alerts and reports").performClick()
                        } else {
                            compose.onNodeWithContentDescription("More options").performClick()
                            compose.onNodeWithText("Search places").performClick()
                            val field = compose.onNode(hasSetTextAction())
                            field.performTextInput(if (page.name == "map-search") "Ки" else "zzzzq")
                            field.performImeAction()
                            if (page.name == "map-no-matches") compose.onNodeWithText("No matching places").assertIsDisplayed()
                            else compose.onNodeWithText("No matching places").assertDoesNotExist()
                        }
                    }
                    "power-stats-list" -> compose.onNodeWithText("Show more ·", substring = true)
                        .performScrollTo().assertIsDisplayed()
                    "classes-next-week" -> compose.onNodeWithContentDescription("Next week").performClick()
                    "classes-expanded" -> compose.onNodeWithText("Room 1-210").performClick()
                    "manual-empty-day" -> compose.onNodeWithText("No outages").performClick()
                }
                compose.onAllNodesWithText(page.heading).onFirst().assertIsDisplayed()
                val bitmap = if (page.overlay == Overlay.IMPORT_TIMETABLE) {
                    compose.mainClock.advanceTimeBy(900)
                    compose.waitForIdle()
                    val pageRoot = compose.onNode(androidx.compose.ui.test.isRoot() and
                        androidx.compose.ui.test.hasAnyDescendant(androidx.compose.ui.test.hasText("Paste text")),
                        useUnmergedTree = true)
                    val background = pageRoot.captureToImage().asAndroidBitmap().copy(Bitmap.Config.ARGB_8888, true)
                    val dialog = compose.onNode(androidx.compose.ui.test.isDialog(), useUnmergedTree = true)
                        .captureToImage().asAndroidBitmap()
                    check(background.width == dialog.width && background.height == dialog.height)
                    android.graphics.Canvas(background).drawBitmap(dialog, 0f, 0f, null)
                    background
                } else compose.onRoot().captureToImage().asAndroidBitmap()
                output.resolve("${page.name}-${variant.name}.png").outputStream().use {
                    check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
            }
        }
    }

    // Verify the host keeps the same navigation bar through tab changes.
    @Test
    fun theBarMovesWhenATabIsChosenInTheApp() {
        compose.setContent { CompositionLocalProvider(LocalInline provides true) { FamilyTheme(dark = false) { AlertsApp(app, appActions, initialTab = Tab.NOW) } } }
        compose.mainClock.autoAdvance = false
        compose.waitForIdle()
        val frames = ArrayList<Bitmap>()
        val pages = ArrayList<Bitmap>()
        fun grab() { val b = compose.onRoot().captureToImage().asAndroidBitmap(); val h = (80 * 2.0).toInt(); frames += Bitmap.createBitmap(b, 0, b.height - h, b.width, h); if (pages.size < 12) pages += Bitmap.createScaledBitmap(b, b.width / 3, b.height / 3, true) }
        val map = compose.onAllNodesWithText("Map").onFirst()
        map.performTouchInput { down(center) }
        compose.mainClock.advanceTimeBy(60)
        map.performTouchInput { up() }
        for (i in 0 until 14) { compose.mainClock.advanceTimeBy(40); grab() }
        compose.mainClock.advanceTimeBy(1200); grab()
        val sheet = Bitmap.createBitmap(frames[0].width, frames[0].height * frames.size, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(sheet)
        frames.forEachIndexed { i, b -> c.drawBitmap(b, 0f, (i * b.height).toFloat(), null) }
        File("build/reports/morph").apply { mkdirs() }.resolve("alerts-app-nav-film.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
        // The destination changes immediately. The bar finishes its motion over the following frames.
        val strip = Bitmap.createBitmap(pages[0].width * pages.size, pages[0].height, Bitmap.Config.ARGB_8888)
        val sc = android.graphics.Canvas(strip)
        pages.forEachIndexed { i, b -> sc.drawBitmap(b, (i * b.width).toFloat(), 0f, null) }
        File("build/reports/morph/alerts-app-page-film.png").outputStream().use { strip.compress(Bitmap.CompressFormat.PNG, 100, it) }
        // Early frames differ from the settled one: the pill is still opening and the map icon still unfolding.
        fun differs(a: Bitmap, b: Bitmap): Int { var n = 0; for (y in 0 until a.height step 2) for (x in 0 until a.width step 2) if (a.getPixel(x, y) != b.getPixel(x, y)) n++; return n }
        check(differs(frames[1], frames.last()) > 50) { "the bar arrived in its end state: nothing animated" }
    }

    @Test
    fun sharedScheduleUsesOnlyPublicIntervalsAndAllQueues() {
        val source = data.rows.filterNot { it.manual }
        val original = powerCard(source, date)
        val withOverride = powerCard(source + published.copy(manual = true, intervals = emptyList()), date)
        check(original.rows.map { it.queue } == QueueId.all.map(QueueId::toString))
        check(original.rows.map { it.times } == withOverride.rows.map { it.times })
        check(powerCard(emptyList(), date).rows.all { it.times == "Not published" })
        check(powerCard(listOf(published.copy(intervals = emptyList(), manual = false)), date)
            .rows.single { it.queue == published.queue.toString() }.times == "No outages planned")
    }

    @Test
    fun rendersTheWeekViewAndTheSharePictures() {
        val output = File("build/reports/ui-previews").apply { mkdirs() }
        compose.setContent { CompositionLocalProvider(LocalInline provides true) { FamilyTheme { AlertsApp(app, appActions, initialTab = Tab.CLASSES) } } }
        compose.onNodeWithText("Week").performClick()
        compose.waitForIdle()
        output.resolve("classes-week-light.png").outputStream().use { check(compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)) }
        val timetable = ua.olex.alerts.model.Timetable.builtIn
        val tuesday = LocalDate.of(2026, 12, 1)
        listOf(
            "share-classes-today" to classesCard(timetable, listOf(tuesday), false, 0, "Classes today"),
            "share-classes-week" to classesCard(timetable, timetable.weekDays(tuesday), false, 0, "Classes this week"),
            "share-power" to powerCard(data.rows, date),
            "share-map" to mapCard(ua.olex.alerts.model.UkraineMap.parse(File("src/main/assets/map.txt").readText()), air(AirAlertState.ACTIVE, mapOf("22" to AirAlertState.ACTIVE, "14" to AirAlertState.PARTIAL)), now, alertsInUa = true),
        ).forEach { (name, card) ->
            val face = SharePalette.font(androidx.test.core.app.ApplicationProvider.getApplicationContext())
            output.resolve("$name-dark.png").outputStream().use { check(ShareImage.render(card, SharePalette.of(androidx.compose.material3.darkColorScheme(), face)).compress(Bitmap.CompressFormat.PNG, 100, it)) }
            output.resolve("$name.png").outputStream().use { check(ShareImage.render(card, SharePalette.of(androidx.compose.material3.expressiveLightColorScheme(), face)).compress(Bitmap.CompressFormat.PNG, 100, it)) }
        }
    }

    @Test
    fun scrubbingTheDayShowsWhatThePowerIsDoingThen() {
        val output = File("build/reports/ui-previews").apply { mkdirs() }
        compose.setContent { CompositionLocalProvider(LocalInline provides true) { FamilyTheme { AlertsApp(halves, appActions, initialTab = Tab.SCHEDULE) } } }
        listOf(0.60f to "scrub-off", 0.36f to "scrub-on").forEach { (at, name) ->
            compose.onNode(androidx.compose.ui.test.SemanticsMatcher("day cells") { node ->
                node.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.ContentDescription)?.any { it.startsWith("Outage schedule.") } == true
            }).performTouchInput { click(androidx.compose.ui.geometry.Offset(width * at, height * 0.6f)) }
            compose.waitForIdle()
            output.resolve("schedule-$name-light.png").outputStream().use { check(compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)) }
        }
    }

    @Test
    fun filmsThePageTransitions() {
        compose.setContent { CompositionLocalProvider(LocalInline provides true) { FamilyTheme { AlertsApp(app, appActions) } } }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        val frames = ArrayList<Bitmap>()
        fun grab() { frames += compose.onRoot().captureToImage().asAndroidBitmap() }
        fun play(n: Int) { for (i in 0 until n) { compose.mainClock.advanceTimeBy(40); grab() } }
        compose.onNodeWithText("Classes").performClick()
        play(6)
        compose.mainClock.advanceTimeBy(800)
        compose.onNodeWithText("Now").performClick()
        compose.mainClock.advanceTimeBy(800)
        compose.onNodeWithContentDescription("Settings").performClick()
        play(6)
        val w = frames[0].width / 3; val h = frames[0].height / 3
        val sheet = Bitmap.createBitmap(w * 6, h * 2, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(sheet)
        frames.forEachIndexed { i, b -> c.drawBitmap(Bitmap.createScaledBitmap(b, w, h, true), ((i % 6) * w).toFloat(), ((i / 6) * h).toFloat(), null) }
        File("build/reports/morph").apply { mkdirs() }.resolve("alerts-page-film.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Frames of the Back gesture on a page (Air alerts, opened from Settings): held at 0 to 100 %, then let go, and the page before it showing. */
    @Test
    fun filmsThePredictiveBack() {
        var dispatcher: androidx.activity.OnBackPressedDispatcher? = null
        compose.setContent { CompositionLocalProvider(LocalInline provides true) { FamilyTheme {
            dispatcher = androidx.activity.compose.LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
            AlertsApp(app, appActions, initialOverlay = Overlay.ALERTS)
        } } }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        val frames = ArrayList<Bitmap>()
        fun grab() { frames += compose.onRoot().captureToImage().asAndroidBitmap() }
        fun event(progress: Float) = androidx.activity.BackEventCompat(10f, 900f + progress * 60f, progress, androidx.activity.BackEventCompat.EDGE_LEFT)
        compose.runOnUiThread { dispatcher!!.dispatchOnBackStarted(event(0f)) }
        compose.mainClock.advanceTimeBy(32)
        for (p in listOf(0.25f, 0.5f, 0.75f, 1f)) {
            compose.runOnUiThread { dispatcher!!.dispatchOnBackProgressed(event(p)) }
            compose.mainClock.advanceTimeBy(32); grab()
        }
        compose.runOnUiThread { dispatcher!!.onBackPressed() }
        for (i in 0 until 7) { compose.mainClock.advanceTimeBy(40); grab() }
        val w = frames[0].width / 3; val h = frames[0].height / 3
        val sheet = Bitmap.createBitmap(w * 6, h * 2, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(sheet)
        frames.forEachIndexed { i, b -> c.drawBitmap(Bitmap.createScaledBitmap(b, w, h, true), ((i % 6) * w).toFloat(), ((i / 6) * h).toFloat(), null) }
        File("build/reports/morph").apply { mkdirs() }.resolve("alerts-back-film.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Back on a page of the Power tab (Statistics) closes that page, and a second Back on Power itself is left to the system. */
    @Test
    fun backClosesAPageOfThePowerTab() {
        var dispatcher: androidx.activity.OnBackPressedDispatcher? = null
        compose.setContent { CompositionLocalProvider(LocalInline provides true) { FamilyTheme {
            dispatcher = androidx.activity.compose.LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
            AlertsApp(app, appActions, initialTab = Tab.SCHEDULE)
        } } }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Power statistics").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Back").assertIsDisplayed()
        compose.runOnUiThread { dispatcher!!.onBackPressed() }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Power statistics").assertIsDisplayed()
    }

    /** Frames of a view switch (Power, Today to Tomorrow) and of the map's list rising. */
    @Test
    fun filmsTheViewSwitches() {
        compose.setContent { CompositionLocalProvider(LocalInline provides true) { FamilyTheme { AlertsApp(app.copy(air = air(AirAlertState.PARTIAL, mapOf("22" to AirAlertState.ACTIVE))), appActions, initialTab = Tab.SCHEDULE) } } }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        val frames = ArrayList<Bitmap>()
        fun grab() { frames += compose.onRoot().captureToImage().asAndroidBitmap() }
        fun play(n: Int) { for (i in 0 until n) { compose.mainClock.advanceTimeBy(40); grab() } }
        compose.onNodeWithText("Tomorrow").performClick()
        play(6)
        compose.onNodeWithText("Map").performClick()
        compose.mainClock.autoAdvance = true
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Alerts and reports").fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        compose.onNodeWithContentDescription("Alerts and reports").performClick()
        play(6)
        val w = frames[0].width / 3; val h = frames[0].height / 3
        val sheet = Bitmap.createBitmap(w * 6, h * 2, Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(sheet)
        frames.forEachIndexed { i, b -> c.drawBitmap(Bitmap.createScaledBitmap(b, w, h, true), ((i % 6) * w).toFloat(), ((i / 6) * h).toFloat(), null) }
        File("build/reports/morph").apply { mkdirs() }.resolve("alerts-switch-film.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun pullsNowDownToRefresh() {
        val output = File("build/reports/ui-previews").apply { mkdirs() }
        compose.setContent { CompositionLocalProvider(LocalInline provides true) { FamilyTheme { AlertsApp(app, appActions) } } }
        compose.waitForIdle()
        val firstEvent = compose.onNodeWithText("Up next in 10 min")
        val settings = compose.onNodeWithContentDescription("Settings").fetchSemanticsNode().boundsInRoot
        assertEquals(48f * compose.density.density, settings.width, 1f)
        assertEquals(settings.width, settings.height, 1f)
        val startY = firstEvent.fetchSemanticsNode().boundsInRoot.top
        compose.mainClock.autoAdvance = false
        compose.onRoot().performTouchInput { down(androidx.compose.ui.geometry.Offset(centerX, 400f)); moveBy(androidx.compose.ui.geometry.Offset(0f, 150f)); moveBy(androidx.compose.ui.geometry.Offset(0f, 150f)); moveBy(androidx.compose.ui.geometry.Offset(0f, 150f)) }
        compose.mainClock.advanceTimeBy(100)
        assertEquals(startY, firstEvent.fetchSemanticsNode().boundsInRoot.top, 1f)
        output.resolve("now-pull-light.png").outputStream().use { check(compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)) }
        compose.onRoot().performTouchInput { up() }
        compose.mainClock.advanceTimeBy(300)
        output.resolve("now-refreshing-light.png").outputStream().use { check(compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)) }
        compose.mainClock.advanceTimeBy(1500)
        output.resolve("now-refreshed-light.png").outputStream().use { check(compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }

    @Test
    fun replayLight() = renderReplay(false)

    @Test fun replayDark() = renderReplay(true)

    private fun renderReplay(dark: Boolean) {
        val map = ua.olex.alerts.model.UkraineMap.parse(File("src/main/assets/map.txt").readText())
        val geometry = MapGeometry(map, emptyList())
        // An alert over the whole of one oblast and in two raions of another, the second observation the one shown.
        val zhytomyr = map.raionNames("10")
        val districts = org.json.JSONObject(zhytomyr.mapIndexed { i, name -> "10/$name" to if (i < 2) "YELLOW" else "CLEAR" }.toMap())
        val earlier = ReplayFrame(1000, 30000, org.json.JSONObject("""{"3":["ACTIVE","RED"]}"""), org.json.JSONObject())
        val data = org.json.JSONObject(oblastNames.keys.associateWith { listOf("NO_ALERT_REPORTED", null) })
        data.put("3", org.json.JSONArray(listOf("ACTIVE", "RED")))
        data.put("10", org.json.JSONArray(listOf("PARTIAL", null)))
        val frame = ReplayFrame(45000, 61000, data, districts)
        compose.setContent { FamilyTheme(dark = dark) {
            CivilReplay(geometry, {}, source = { ReplayDay(1000, 61000, listOf(earlier, frame)) },
                showReports = true, reportSource = {
                    replayReports(org.json.JSONObject("""{"version":1,"frames":[[50000,[
                        ["JET_DRONE",0,0,3,"HIGH",0,"Овруч"],["JET_DRONE",0,0,1,"MEDIUM",0,"Овруч"],
                        ["AIRCRAFT",0,0,1,"HIGH",0,"Овруч"],["JET_DRONE",0,0,1,"LOW",0,"Other"]
                    ]]]}"""))
                })
        } }
        compose.waitUntil(20000) { compose.onAllNodesWithContentDescription("Recorded civil alert map", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("2 of ${zhytomyr.size} raions", substring = true).assertIsDisplayed()
        // The archived posts and the civil map finish loading independently.
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Archived reports").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Archived reports").assertIsDisplayed()
        compose.onNodeWithText("Jet drone · Ovruch").assertIsDisplayed()
        compose.onAllNodesWithText("Unverified place mention · Est. north").assertCountEquals(1)
        compose.onNodeWithText("confidence", substring = true).assertDoesNotExist()
        val path = File("build/reports/ui-previews").apply { mkdirs() }
        File(path, "map-replay-${if (dark) "dark" else "light"}.png").outputStream().use {
            check(compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it))
        }
    }

    @Test fun replayOnlyBridgesConsecutiveObservationsWithinTheCollectorLimit() {
        val empty = org.json.JSONObject()
        val day = ReplayDay(0, 600_000, listOf(ReplayFrame(0, 10_000, empty, empty), ReplayFrame(40_000, 50_000, empty, empty)))
        assertEquals(0L, day.frameAt(25_000)?.first)
        assertEquals(40_000L, day.frameAt(40_000)?.first)
        assertEquals(40_000L, day.frameAt(50_000)?.first)
        assertEquals(null, day.frameAt(50_001))
        val gap = day.copy(frames = listOf(day.frames.first(), ReplayFrame(67_054, 70_000, empty, empty)))
        assertEquals(0L, gap.frameAt(10_000)?.first)
        assertEquals(null, gap.frameAt(10_001))
        assertEquals(null, gap.frameAt(67_053))
        assertEquals(67_054L, gap.frameAt(67_054)?.first)
        assertEquals(false, gap.frames.first().complete())
        val regions = org.json.JSONObject(oblastNames.keys.associateWith { listOf("NO_ALERT_REPORTED") })
        val complete = gap.frames.first().copy(oblasts = regions)
        assertEquals(true, complete.complete())
        regions.put(HOME_OBLAST, org.json.JSONArray(listOf("UNKNOWN")))
        assertEquals(false, complete.complete())
    }

    @Test
    @Config(qualifiers = "w915dp-h412dp-land-xhdpi")
    fun landscapeKeepsTheMapAndHomeStatusSideBySide() {
        compose.setContent {
            CompositionLocalProvider(LocalInline provides true, LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                FamilyTheme(dark = true) { AlertsApp(app, appActions, initialTab = Tab.MAP) }
            }
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Alerts and reports").fetchSemanticsNodes().isNotEmpty() }
        val map = compose.onNodeWithContentDescription("Map of Ukraine by raion", substring = true).fetchSemanticsNode().boundsInRoot
        val home = compose.onNodeWithText("Home · Khmelnytskyi raion").fetchSemanticsNode().boundsInRoot
        assertEquals(8 * compose.density.density, home.left - map.right, 1f)
        check(map.height >= 120 * compose.density.density)
        val folder = File("build/reports/ui-previews").apply { mkdirs() }
        folder.resolve("map-landscape-large-font.png").outputStream().use {
            check(compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it))
        }
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun compactPhoneAtDoubleFontKeepsCoreActionsInReach() {
        val output = File("build/reports/ui-previews").apply { mkdirs() }
        val tab = mutableStateOf(Tab.NOW)
        compose.setContent {
            CompositionLocalProvider(LocalInline provides true, LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                FamilyTheme(dark = true) { key(tab.value) { AlertsApp(app.copy(air = air(AirAlertState.ACTIVE)), appActions, initialTab = tab.value) } }
            }
        }
        for (page in Tab.entries) {
            compose.runOnIdle { tab.value = page }
            val title = when (page) { Tab.SCHEDULE -> "Power"; Tab.CLASSES -> "Class"; Tab.NOW -> "Now"; Tab.MAP -> "Map" }
            compose.onNode(androidx.compose.ui.test.hasText(title) and androidx.compose.ui.test.isSelectable()).assertIsSelected().assertIsDisplayed()
            if (page == Tab.MAP) {
                compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Alerts and reports").fetchSemanticsNodes().isNotEmpty() }
                val map = compose.onNodeWithContentDescription("Map of Ukraine by raion", substring = true)
                check(map.fetchSemanticsNode().boundsInRoot.height >= 200 * compose.density.density)
                compose.onNodeWithContentDescription("Map legend").assertIsDisplayed()
            }
            if (page == Tab.NOW) compose.onNodeWithText("Since 10:20\n40\u00a0min").assertIsDisplayed()
            if (page == Tab.SCHEDULE) {
                val today = compose.onNodeWithText("Today").fetchSemanticsNode().boundsInRoot
                val tomorrow = compose.onNodeWithText("Tomorrow").fetchSemanticsNode().boundsInRoot
                assertEquals(today.center.y, tomorrow.center.y, 1f)
                check(today.right <= tomorrow.left)
                compose.onNodeWithText("Starts in 1\u00a0h\n2\u00a0h long").assertIsDisplayed()
            }
            output.resolve("compact-${page.name.lowercase()}-large-font.png").outputStream().use {
                check(compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it))
            }
            if (page == Tab.MAP) {
                compose.onNodeWithContentDescription("Alerts and reports").performScrollTo().assertIsDisplayed()
                compose.onNodeWithContentDescription("More options").performClick()
                compose.onNodeWithText("Search places").performClick()
                compose.onNode(hasSetTextAction()).assertIsDisplayed()
                compose.onNode(hasSetTextAction()).performTextInput("xyzxx")
                compose.onNodeWithText("No matching places").assertIsDisplayed()
            }
        }
    }

    @Test fun briefDoesNotAnimateWithReducedMotionAndKeepsTheStatusAvailable() {
        val state = mutableStateOf(app)
        compose.setContent {
            FamilyTheme {
                CompositionLocalProvider(ua.olex.family.LocalAnimationsDisabled provides true) { AlertsApp(state.value, appActions) }
            }
        }
        compose.onNodeWithText("No alert reported").assertIsDisplayed()
        compose.onNodeWithText("The first break to charge", substring = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("Preparing daily brief", useUnmergedTree = true).assertDoesNotExist()
        compose.runOnIdle { state.value = app.copy(schedule = data.copy(current = Load.Loading)) }
        compose.onNodeWithContentDescription("Preparing daily brief", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("No alert reported").assertIsDisplayed()
    }

    @Test fun briefIgnoresEarlyTapsAndPowerSaverSettlesTheReveal() {
        val saving = mutableStateOf(false)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            FamilyTheme {
                CompositionLocalProvider(ua.olex.family.LocalPowerSave provides saving.value) {
                    DailyBriefCard(app, true)
                }
            }
        }
        compose.mainClock.advanceTimeBy(128L)
        val pending = compose.onNodeWithContentDescription("Preparing daily brief", useUnmergedTree = true)
        pending.assertIsDisplayed()
        compose.onNodeWithText("Daily brief").assertHasNoClickAction().performTouchInput { click(center) }
        compose.mainClock.advanceTimeByFrame()
        pending.assertIsDisplayed()
        compose.runOnIdle { saving.value = true }
        repeat(3) { compose.mainClock.advanceTimeByFrame(); compose.waitForIdle() }
        pending.assertDoesNotExist()
        compose.onNodeWithText("Daily brief").assertHasNoClickAction()
        compose.onNodeWithText("The first break to charge", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Highlight selected by Gemini Nano").assertDoesNotExist()
        compose.mainClock.autoAdvance = true
    }

    @Test fun briefComesBackImmediatelyButRecomputesTimesFromTheCurrentPlan() {
        val state = mutableStateOf(app)
        compose.setContent { FamilyTheme { AlertsApp(state.value, appActions) } }
        compose.mainClock.advanceTimeBy(1400)
        compose.onNodeWithText("The first break to charge", substring = true).assertIsDisplayed()
        fun tab(label: String) = compose.onNode(androidx.compose.ui.test.hasText(label) and androidx.compose.ui.test.isSelectable())
        tab("Classes").performClick()
        compose.runOnIdle {
            val revised = published.copy(intervals = listOf(published.intervals.first().copy(end = published.intervals.first().end.plusSeconds(3600))))
            state.value = app.copy(schedule = data.copy(current = Load.Ready(listOf(revised))))
        }
        tab("Now").performClick()
        compose.onNodeWithContentDescription("Preparing daily brief", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithText("15:00 to midnight", substring = true).assertIsDisplayed()
    }

    @Test fun briefAutomaticPickUsesOnlyAvailableTopicsOnceAndSkipsHiddenPages() {
        val visible = mutableStateOf(false)
        val time = mutableStateOf(now)
        var requests = 0
        val model = object : NanoEngine {
            override suspend fun status(context: android.content.Context, download: Boolean) = NanoStatus.READY
            override suspend fun choose(context: android.content.Context, prompt: String, choices: Collection<BriefTopic>): BriefTopic {
                check(!prompt.contains("1-210") && !prompt.contains("11:10") && !prompt.contains("Khmelnytskyi"))
                check(BriefTopic.OVERLAP in choices)
                requests++
                return BriefTopic.OVERLAP
            }
        }
        compose.setContent {
            val state = app.copy(schedule = data.copy(now = time.value, settings = settings.copy(nanoEnabled = true)))
            FamilyTheme { DailyBriefCard(state, visible.value, model) }
        }
        compose.runOnIdle { assertEquals(0, requests); visible.value = true }
        compose.waitForIdle()
        assertEquals(1, requests)
        compose.mainClock.advanceTimeBy(1400)
        compose.waitForIdle()
        compose.onNodeWithText("That includes 30 min", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Highlight selected by Gemini Nano").assertIsDisplayed()
        compose.runOnIdle { time.value = now.plusSeconds(60); visible.value = false }
        compose.runOnIdle { visible.value = true }
        compose.waitForIdle()
        assertEquals(1, requests)
    }

    @Test @Config(qualifiers = "w448dp-h1000dp-xhdpi")
    fun briefSweepInLight() = captureBrief(false)
    @Test @Config(qualifiers = "w448dp-h1000dp-xhdpi")
    fun briefSweepInDark() = captureBrief(true)

    @Test fun archiveKeepsNamesakesApartAndNeverInfersHeadingFromRowOrder() {
        val frame = org.json.JSONObject("""{"version":1,"frames":[[50000,[
            ["DRONE",1,1,1,"MEDIUM",90,"Example"],
            ["DRONE",1,2,1,"HIGH",0,"Example"],
            ["DRONE",1,1,1,"HIGH",270,"Example"],
            ["BOMB",1,1,1,"HIGH",0,"Example"],
            ["DRONE",null,null,1,"HIGH",-1,"Example"],
            ["DRONE",null,null,1,"HIGH",180,"Example"]
        ]]]}""")
        val archive = replayReports(frame)
        val rows = archive.at(50000)
        assertEquals(5, rows.size)
        assertEquals(5, rows.map { it.rowId }.distinct().size)
        assertEquals(ReportDirection.MIXED, rows.first().direction)
        assertEquals(ReportDirection.NORTH, rows[1].direction)
        assertEquals(ReportDirection.UNKNOWN, rows[3].direction)
        check(archive.at(49999).isEmpty() && archive.at(170001).isEmpty())
    }

    @Test fun disabledMotionShowsExactlyOneClassPanelOnEveryFrame() {
        compose.setContent {
            FamilyTheme(dark = false) {
                CompositionLocalProvider(ua.olex.family.LocalAnimationsDisabled provides true) {
                    AlertsApp(app, appActions, initialTab = Tab.CLASSES)
                }
            }
        }
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false
        try {
            for (label in listOf("Week", "Today", "Week")) {
                compose.onNodeWithText(label).performClick()
                repeat(3) {
                    compose.mainClock.advanceTimeByFrame()
                    val week = label == "Week"
                    compose.onAllNodesWithContentDescription("Next week").assertCountEquals(if (week) 1 else 0)
                    compose.onAllNodesWithText("Next lecture").assertCountEquals(if (week) 0 else 1)
                }
            }
        } finally { compose.mainClock.autoAdvance = true }
    }

    @Test fun tomorrowNeverShowsTodaysOutageInTheFirstFrame() {
        compose.setContent { FamilyTheme(dark = false) { AlertsApp(app, appActions, initialTab = Tab.SCHEDULE) } }
        compose.onNodeWithText("Next planned outage").assertIsDisplayed()
        compose.mainClock.autoAdvance = false
        try {
            compose.onNodeWithText("Tomorrow").performClick()
            repeat(8) {
                compose.mainClock.advanceTimeByFrame()
                compose.onNodeWithText("Next planned outage").assertDoesNotExist()
                compose.onNodeWithText("Not published yet").assertIsDisplayed()
            }
        } finally { compose.mainClock.autoAdvance = true }
    }

    @Test fun classCardPressCoversTheTimeAndNewlyRevealedDetails() {
        compose.setContent { FamilyTheme(dark = true) { AlertsApp(app, appActions, initialTab = Tab.CLASSES) } }
        val card = compose.onNode(androidx.compose.ui.test.hasText("Next lecture") and
            androidx.compose.ui.test.hasText("11:10 to 12:30") and androidx.compose.ui.test.hasText("Room 1-210"))
        val start = card.fetchSemanticsNode().boundsInRoot
        val gap = (6 * compose.density.density).toInt()
        val x = start.left.toInt() + 2 * gap
        val y = start.bottom.toInt()
        val folder = File("build/reports/class-press").apply { mkdirs() }
        fun frame(name: String): Bitmap {
            val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
            folder.resolve("$name.png").outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            return bitmap
        }
        val clock = compose.mainClock
        clock.autoAdvance = false
        try {
            val initial = frame("closed").getPixel(x, start.center.y.toInt())
            card.performTouchInput { down(androidx.compose.ui.geometry.Offset(center.x, 36.dp.toPx())) }
            clock.advanceTimeBy(280)
            val held = frame("held")
            check(held.getPixel(x, start.center.y.toInt()) != initial)
            check(held.getPixel(x, start.top.toInt() + 6 * gap) == held.getPixel(x, y - 6 * gap))
            card.performTouchInput { up() }
            clock.advanceTimeBy(112)
            val opening = frame("opening")
            // The first new pixels appear at the centre of the rounded bottom, inside the card padding.
            val middle = start.center.x.toInt()
            val growth = card.fetchSemanticsNode().boundsInRoot.bottom.toInt() - y
            check(growth > 1)
            val edge = y + growth / 2
            check(opening.getPixel(middle, edge) != initial)
            assertEquals(opening.getPixel(middle, y - gap), opening.getPixel(middle, edge))
            clock.advanceTimeBy(650)
            val open = frame("open")
            assertEquals(initial, open.getPixel(x, edge))
            card.performTouchInput { click(center) }
            clock.advanceTimeBy(700)
            assertEquals(start.height, card.fetchSemanticsNode().boundsInRoot.height, 1f)
        } finally { clock.autoAdvance = true }
    }

    @Test fun briefIsReadOnlyAndAskRemainsInTheHeader() {
        compose.setContent { FamilyTheme { AlertsApp(app, appActions) } }
        compose.mainClock.advanceTimeBy(1500)
        val brief = compose.onNodeWithText("Daily brief").assertHasNoClickAction()
        val agenda = compose.onNodeWithText("Up next in 10 min")
        val before = agenda.fetchSemanticsNode().boundsInRoot
        brief.performTouchInput { down(center); advanceEventTime(600); up() }
        compose.mainClock.advanceTimeBy(600)
        assertEquals(before, agenda.fetchSemanticsNode().boundsInRoot)
        compose.onNodeWithText("Ask Alerts").assertDoesNotExist()
        compose.onNodeWithContentDescription("Ask Alerts").assertIsDisplayed()
    }

    @Test fun briefThreeLinesLight() = captureBrief(false, threeLines = true)
    @Test fun briefThreeLinesDark() = captureBrief(true, threeLines = true)

    private fun captureBrief(dark: Boolean, threeLines: Boolean = false) {
        val theme = if (dark) "dark" else "light"
        val folder = File("build/reports/brief-film/" + if (threeLines) "$theme-tall" else theme).apply { mkdirs() }
        compose.mainClock.autoAdvance = false
        compose.setContent { FamilyTheme(dark = dark) { AlertsApp(app, appActions) } }
        compose.mainClock.advanceTimeByFrame()
        val loading = compose.onNodeWithContentDescription("Preparing daily brief", useUnmergedTree = true)
        val geometry = loading.fetchSemanticsNode().boundsInRoot
        folder.resolve("bounds.txt").writeText(listOf(geometry.left, geometry.top, geometry.width, geometry.height).joinToString(" "))
        val first = compose.mainClock.currentTime
        val agenda = compose.onNodeWithText("Up next in 10 min")
        val heading = compose.onNodeWithText("Daily brief", useUnmergedTree = true)
        val headerTop = heading.fetchSemanticsNode().boundsInRoot.top
        fun agendaTop() = agenda.fetchSemanticsNode().positionInRoot.y.toInt()
        val step = if (threeLines) 16L else 32L
        val tops = mutableListOf<Int>()
        val trace = StringBuilder("time_ms,agenda_top_px\n")
        repeat((2560L / step).toInt()) {
            val time = compose.mainClock.currentTime - first
            if (time == 1536L) heading.assertHasNoClickAction()
            if (time == 640L) loading.assertIsDisplayed()
            if (time == 1280L) {
                loading.assertDoesNotExist()
                compose.onNodeWithText("The first break to charge", substring = true).assertIsDisplayed()
            }
            if (time in 928L..1504L) assertEquals(headerTop, heading.fetchSemanticsNode().boundsInRoot.top, 0f)
            tops += agendaTop()
            trace.append("$time,${tops.last()}\n")
            val bitmap = compose.onRoot().captureToImage().asAndroidBitmap()
            folder.resolve("$time.png").outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            compose.mainClock.advanceTimeBy(step)
        }
        folder.resolve("movement.csv").writeText(trace.toString())
        val auto = tops.subList((928 / step).toInt(), (1536 / step).toInt())
        check(auto.zipWithNext().all { (a, b) -> a <= b }) { "Rebound after reveal: $auto" }
        if (threeLines) {
            check(auto.last() - auto.first() > 40 && auto.distinct().size >= 12) { "Expected three lines: $auto" }
            val half = (tops[1120 / 16] - auto.first()).toFloat() / (auto.last() - auto.first())
            check(half in 0.40f..0.58f && tops[1280 / 16] == auto.last()) { "Unexpected timing: $auto" }
        }
        check(tops.drop((1536 / step).toInt()).all { it == auto.last() })
        compose.onNodeWithContentDescription("Ask Alerts").assertIsDisplayed()
        compose.onNode(androidx.compose.ui.test.hasText("Now") and androidx.compose.ui.test.isSelectable()).assertIsSelected()
        compose.mainClock.autoAdvance = true
    }

    @Test fun briefRequiresOptInAndExplicitDownload() {
        var checks = 0
        var downloads = 0
        val enabled = mutableStateOf(false)
        val model = object : NanoEngine {
            override suspend fun status(context: android.content.Context, download: Boolean): NanoStatus {
                checks++
                if (download) downloads++
                return if (download) NanoStatus.READY else NanoStatus.DOWNLOADABLE
            }
            override suspend fun choose(context: android.content.Context, prompt: String, choices: Collection<BriefTopic>) =
                error("Settings should never run inference")
        }
        compose.setContent { FamilyTheme { NanoPage(enabled.value, appActions, {}, true, model) } }
        compose.waitForIdle()
        assertEquals(0, checks)
        compose.runOnIdle { enabled.value = true }
        compose.onNodeWithText("Download model").performScrollTo().assertIsDisplayed()
        assertEquals(0, downloads)
        compose.onNodeWithText("Download model").performClick()
        compose.onNodeWithText("Ready on this device").assertIsDisplayed()
        assertEquals(1, downloads)
        compose.runOnIdle { enabled.value = false }
        compose.onNodeWithText("Ready on this device").assertDoesNotExist()
    }

    @Test fun briefDiscardsLateModelResultsAndHandlesUnavailability() {
        val deferred = kotlinx.coroutines.CompletableDeferred<BriefTopic>()
        val visible = mutableStateOf(true)
        var requests = 0
        val model = object : NanoEngine {
            override suspend fun status(context: android.content.Context, download: Boolean) = NanoStatus.UNAVAILABLE
            override suspend fun choose(context: android.content.Context, prompt: String, choices: Collection<BriefTopic>): BriefTopic? {
                requests++
                return if (requests == 1) deferred.await() else null
            }
        }
        val enabled = app.copy(schedule = data.copy(settings = settings.copy(nanoEnabled = true)))
        compose.setContent { FamilyTheme { AskPage(enabled, {}, visible.value, model) } }
        compose.onNode(hasSetTextAction()).performTextInput("When can I juice up?")
        compose.onNodeWithText("Ask").performClick()
        compose.onNodeWithText("Checking").assertIsDisplayed()
        compose.onNode(hasSetTextAction()).performTextReplacement("When can I charge?")
        compose.onNodeWithText("Ask").performClick()
        compose.runOnIdle { deferred.complete(BriefTopic.CLASSES) }
        compose.onNodeWithText("Today · Time to charge").assertIsDisplayed()
        assertEquals(1, requests)
        compose.onNode(hasSetTextAction()).performTextReplacement("When can I juice up?")
        compose.runOnIdle { visible.value = false }
        compose.onNodeWithText("Ask").performClick()
        compose.waitForIdle()
        assertEquals(1, requests)
        compose.runOnIdle { visible.value = true }
        compose.onNodeWithText("Try a question", substring = true).assertIsDisplayed()
        assertEquals(2, requests)
    }

    @Test fun briefUsesLiveSchedulesAndAcceptsAQuestionWithoutAI() {
        val state = mutableStateOf(app)
        compose.setContent { FamilyTheme { AlertsApp(state.value, appActions) } }
        compose.onNodeWithContentDescription("Ask Alerts").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("When can I charge?")
        compose.onNodeWithText("Ask").performClick()
        compose.onNodeWithText("14:20 to 17:00", substring = true).assertIsDisplayed()
        compose.runOnIdle { state.value = app.copy(schedule = data.copy(source = SourceStatus.UNAVAILABLE)) }
        compose.onNodeWithText("14:20 to 17:00", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Power updates are unavailable", substring = true).assertIsDisplayed()
        compose.onNode(hasSetTextAction()).performTextReplacement("Am I safe?")
        compose.onNodeWithText("Ask").performClick()
        compose.onNodeWithText("Check Now", substring = true).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi")
    fun briefAtDoubleFontKeepsAskAndAnswersReachable() {
        compose.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                FamilyTheme { AlertsApp(app, appActions) }
            }
        }
        compose.onNodeWithContentDescription("Ask Alerts").performClick()
        compose.onNodeWithText("What changed?").performScrollTo().performClick()
        compose.onNodeWithText("Today · What changed").assertIsDisplayed()
    }

    @Test fun regionalHistoryNeverSuppliesAnUnverifiedDistrictTimer() {
        assertEquals(null, sinceText(app, AirAlertState.NO_ALERT_REPORTED))
        assertEquals(null, sinceText(app, AirAlertState.PARTIAL))
        val alert = app.copy(air = air(AirAlertState.ACTIVE))
        assertEquals(null, sinceText(alert.copy(airStatus = SourceStatus.UNAVAILABLE), AirAlertState.ACTIVE))
        val future = alert.air!!.copy(activeRaions = mapOf("$HOME_OBLAST/${ua.olex.alerts.data.DEFAULT_RAION}" to now.plusSeconds(300)))
        assertEquals(null, sinceText(alert.copy(air = future), AirAlertState.ACTIVE))
    }

    @Test fun selectedRaionHasEqualGapsAndTappingItAgainClosesTheCard() {
        // The civil layout with the report layer turned off by the owner (it is on by default).
        androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
            .getSharedPreferences("civil-map", android.content.Context.MODE_PRIVATE).edit(commit = true) { putBoolean("targets", false) }
        val output = File("build/reports/ui-previews").apply { mkdirs() }
        val state = app.copy(air = air(AirAlertState.NO_ALERT_REPORTED, mapOf("22" to AirAlertState.ACTIVE)))
        val variant = mutableIntStateOf(0)
        compose.setContent {
            val density = LocalDensity.current.density
            CompositionLocalProvider(LocalInline provides true, LocalDensity provides Density(density, if (variant.intValue == 2) 2f else 1f)) {
                FamilyTheme(dark = variant.intValue == 1) {
                    key(variant.intValue) { AlertsApp(state, appActions, initialTab = Tab.MAP) }
                }
            }
        }
        for ((index, name) in listOf("light", "dark", "large-font").withIndex()) {
            compose.runOnIdle { variant.intValue = index }
            compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Alerts and reports").fetchSemanticsNodes().isNotEmpty() }
            val map = compose.onNodeWithContentDescription("Map of Ukraine by raion", substring = true)
            val touchY = map.fetchSemanticsNode().boundsInRoot.height / 2f
            fun tap(dx: Float = 0f) {
                map.performTouchInput { click(androidx.compose.ui.geometry.Offset(center.x + dx * width, touchY)) }
                compose.mainClock.advanceTimeBy(1000)
                compose.waitForIdle()
            }
            tap()
            val marked = compose.onNodeWithContentDescription("Home selected.", substring = true)
            marked.assertIsDisplayed()
            compose.onNodeWithText("Khmelnytskyi raion").assertDoesNotExist()
            val home = compose.onNodeWithText("Home · Khmelnytskyi raion").fetchSemanticsNode().boundsInRoot
            val picture = map.fetchSemanticsNode().boundsInRoot
            val expected = 8 * compose.density.density
            assertEquals(expected, picture.top - home.bottom, 1f)
            val summary = compose.onNodeWithContentDescription("Alerts and reports")
            val control = summary.fetchSemanticsNode().boundsInRoot
            if (index == 2) {
                assertEquals(expected, control.top - picture.bottom, 1f)
            } else {
                val left = compose.onNodeWithContentDescription("Show all of Ukraine").fetchSemanticsNode().boundsInRoot
                val right = compose.onNodeWithContentDescription("Map legend").fetchSemanticsNode().boundsInRoot
                check(control.left >= left.right && control.right <= right.left)
                check(control.top > picture.top && control.bottom < picture.bottom)
                assertEquals(left.center.y, control.center.y, 1f)
                check(picture.height >= 640 * compose.density.density)
            }
            output.resolve("map-raion-$name.png").outputStream().use {
                check(compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it))
            }
            tap()
            marked.assertDoesNotExist()
            // Pick a different district and check all neighbouring gaps, then dismiss it.
            tap(0.30f)
            val card = compose.onNode(androidx.compose.ui.test.hasText(" raion", substring = true) and
                    !androidx.compose.ui.test.hasText("Home · ", substring = true) and
                    !androidx.compose.ui.test.hasText(" of ", substring = true))
            card.assertIsDisplayed()
            val chosen = card.fetchSemanticsNode().boundsInRoot
            val resized = map.fetchSemanticsNode().boundsInRoot
            assertEquals(expected, resized.top - home.bottom, 1f)
            assertEquals(expected, chosen.top - resized.bottom, 1f)
            if (index != 2) {
                val under = summary.fetchSemanticsNode().boundsInRoot
                check(under.bottom <= resized.bottom)
                assertEquals(picture.height - chosen.height - expected, resized.height, 1f)
                assertEquals(home.height, chosen.height, 1f)
            }
            output.resolve("map-other-$name.png").outputStream().use {
                check(compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it))
            }
            tap(0.30f)
            card.assertDoesNotExist()
        }
    }

    @Test fun reportLayerCanBeEnabledFromTheMapAndExplainsOffscreenAndListOnlyData() {
        val prefs = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
            .getSharedPreferences("civil-map", android.content.Context.MODE_PRIVATE)
        // Turned off by the owner: the layer is on by default since the fused targets.
        prefs.edit(commit = true) { putBoolean("targets", false) }
        val sample = ua.olex.alerts.sources.RelayTargets.parse("""{
            "version":2,"provider":"NEPTUN","generated":1,"channels":1,"answering":1,
            "targets":[
                {"id":"area","type":"DRONE","place":"Region","region":true,"updated":${now.toEpochMilli()},"sources":["NEPTUN"]},
                {"id":"point","type":"DRONE","place":"Example","lat":49.0,"lon":36.0,"updated":${now.toEpochMilli()},"sources":["NEPTUN"]}
            ]}""")
        val full = ReportSnapshot(sample.threats, now, neptun = true)
        val state = mutableStateOf(app.copy(air = air(AirAlertState.NO_ALERT_REPORTED), reports = full))
        var reads = 0
        val callbacks = appActionsFor(actions, onReports = { reads++ })
        val variant = mutableStateOf("light")
        compose.setContent {
            val scale = if (variant.value == "large-font") 2f else 1f
            CompositionLocalProvider(LocalInline provides true, LocalDensity provides Density(LocalDensity.current.density, scale)) {
                FamilyTheme(dark = variant.value == "dark") { AlertsApp(state.value, callbacks, initialTab = Tab.MAP) }
            }
        }
        fun save(name: String) {
            val out = File("build/reports/ui-previews").apply { mkdirs() }
            out.resolve("map-reports-$name.png").outputStream().use {
                check(compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Show reports on the map").fetchSemanticsNodes().isNotEmpty() }
        compose.runOnIdle { assertEquals(0, reads) }
        compose.onNodeWithContentDescription("Show reports on the map").assertIsDisplayed().performClick()
        compose.waitForIdle()
        compose.runOnIdle { check(reads > 0 && prefs.getBoolean("targets", false)) }
        for (mode in listOf("dark", "large-font", "light")) {
            compose.runOnIdle { variant.value = mode }
            compose.onNodeWithText("Outside view", substring = true, useUnmergedTree = true).assertIsDisplayed()
            compose.onNodeWithText("Show Ukraine").assertIsDisplayed()
            save("outside-$mode")
        }
        compose.onNodeWithText("Show Ukraine").performClick()
        compose.mainClock.advanceTimeBy(1500)
        compose.onNodeWithContentDescription("Zoom to my area").assertIsDisplayed()
        compose.onNodeWithText("Show Ukraine").assertDoesNotExist()
        compose.onNodeWithText("2 reports").assertIsDisplayed()
        compose.runOnIdle { state.value = state.value.copy(reports = full.copy(items = full.items.take(1))) }
        compose.onNodeWithText("List only", substring = true, useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("Show Ukraine").assertDoesNotExist()
        save("list-only-light")
        compose.runOnIdle { state.value = state.value.copy(reports = full.copy(items = emptyList())) }
        compose.onNodeWithText("No reports to display").assertIsDisplayed()
        compose.onNodeWithText("List only", substring = true, useUnmergedTree = true).assertDoesNotExist()
        compose.runOnIdle { state.value = state.value.copy(reports = full.unavailable()) }
        compose.onNodeWithText("Reports unavailable").assertIsDisplayed()
        compose.onNodeWithText("Show Ukraine").assertDoesNotExist()
        compose.onNodeWithText("Reports unavailable").performClick()
        compose.onNodeWithText("Reports on map and in replay").performClick()
        compose.runOnIdle { check(!prefs.getBoolean("targets", true)) }
    }

    @Test fun trackedTargetsShowRoutesCoursesAndGroupSizesByDefault() {
        val prefs = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
            .getSharedPreferences("civil-map", android.content.Context.MODE_PRIVATE)
        prefs.edit(commit = true) { remove("targets") }
        val t = now.toEpochMilli()
        val sample = ua.olex.alerts.sources.RelayTargets.parse("""{
            "version":3,"provider":"NEPTUN","generated":$t,"channels":92,"answering":90,
            "targets":[
                {"id":"f1","type":"DRONE","count":4,"lat":49.62,"lon":27.95,"place":"Старокостянтинів","approaching":false,"region":false,
                    "heading":285,"to":{"name":"Хмельницький","lat":49.42,"lon":26.98},"est":[49.6,27.85],"speed":180,"first":${t - 900_000},
                    "updated":${t - 120_000},"confidence":"HIGH","official":true,"sources":["kpszsu","NEPTUN"],
                    "trail":[[49.35,28.6,${t - 900_000}],[49.5,28.25,${t - 500_000}],[49.62,27.95,${t - 120_000}]]},
                {"id":"f2","type":"JET_DRONE","lat":50.1,"lon":27.0,"place":"Шепетівка","approaching":false,"region":false,"heading":170,
                    "first":${t - 300_000},"updated":${t - 60_000},"confidence":"MEDIUM","official":false,"sources":["khmlv"],
                    "trail":[[50.45,27.1,${t - 300_000}],[50.1,27.0,${t - 60_000}]]},
                {"id":"neptun:b","type":"BOMB","place":"Sumy","updated":$t,"first":$t,"approaching":false,"advisory":false,
                    "region":true,"confidence":"LOW","official":false,"sources":["NEPTUN"],"trail":[]}
            ]}""")
        var reads = 0
        val callbacks = appActionsFor(actions, onReports = { reads++ })
        val state = app.copy(air = air(AirAlertState.ACTIVE), reports = ReportSnapshot(sample.threats, now, neptun = sample.neptun))
        val dark = mutableStateOf(false)
        compose.setContent {
            CompositionLocalProvider(LocalInline provides true) {
                FamilyTheme(dark = dark.value) { AlertsApp(state, callbacks, initialTab = Tab.MAP) }
            }
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Map legend").fetchSemanticsNodes().isNotEmpty() }
        val out = File("build/reports/ui-previews").apply { mkdirs() }
        for (theme in listOf("light", "dark")) {
            compose.runOnIdle { dark.value = theme == "dark" }
            compose.mainClock.advanceTimeBy(7000)
            compose.onNodeWithContentDescription("Map of Ukraine by raion", substring = true).assertIsDisplayed()
            out.resolve("map-tracked-$theme.png").outputStream().use {
                check(compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        }
        compose.runOnIdle { check(reads > 0) }
    }

    /** Only in the measure-targets workflow: draws a real fused snapshot (MEASURED_TARGETS) around home and across Ukraine. */
    @Test fun measuredTargetsRender() = renderTargets(System.getenv("MEASURED_TARGETS"), "measured")

    // A quieter minute (the ten targets nearest home) where every mark is drawn with its route and uncertainty circle.
    @Test fun quietTargetsRender() = renderTargets(System.getenv("QUIET_TARGETS"), "quiet")

    private fun renderTargets(path: String?, prefix: String) {
        org.junit.Assume.assumeTrue(path != null && File(path).isFile)
        val feed = ua.olex.alerts.sources.RelayTargets.parse(File(path!!).readText())
        androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
            .getSharedPreferences("civil-map", android.content.Context.MODE_PRIVATE).edit(commit = true) { remove("targets") }
        // The oblasts the targets are in are under alert, as on the night they come from; home has its own raion alert.
        val alerted = feed.threats.mapNotNull { it.points.firstOrNull()?.oblast }.filter { it in oblastNames && it != HOME_OBLAST }
            .associateWith { AirAlertState.ACTIVE }
        val state = app.copy(air = air(AirAlertState.ACTIVE, alerted), reports = ReportSnapshot(feed.threats, now, neptun = feed.neptun))
        val dark = mutableStateOf(false)
        compose.setContent {
            CompositionLocalProvider(LocalInline provides true) {
                FamilyTheme(dark = dark.value) { AlertsApp(state, appActions, initialTab = Tab.MAP) }
            }
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Map legend").fetchSemanticsNodes().isNotEmpty() }
        val out = File("build/reports/ui-previews").apply { mkdirs() }
        fun save(name: String) = out.resolve("$prefix-$name.png").outputStream().use {
            check(compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it))
        }
        for (theme in listOf("light", "dark")) {
            compose.runOnIdle { dark.value = theme == "dark" }
            compose.mainClock.advanceTimeBy(3000)
            compose.waitForIdle()
            save("home-$theme")
        }
        compose.onNodeWithContentDescription("Show all of Ukraine").performClick()
        compose.mainClock.advanceTimeBy(2000)
        compose.waitForIdle()
        save("country-dark")
        compose.runOnIdle { dark.value = false }
        compose.mainClock.advanceTimeBy(1000)
        compose.waitForIdle()
        save("country-light")
    }

    @Test fun defaultMapShowsCivilUpdatesWithoutReportRequests() {
        val prefs = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
            .getSharedPreferences("civil-map", android.content.Context.MODE_PRIVATE)
        // The owner turned the report layer off: the map reads no reports (the layer is on by default).
        prefs.edit(commit = true) { putBoolean("targets", false) }
        var reads = 0
        val callbacks = appActionsFor(actions, onReports = { reads++ })
        val state = app.copy(air = air(AirAlertState.NO_ALERT_REPORTED), reports = ReportSnapshot(threats, now))
        val dark = mutableStateOf(false)
        compose.setContent {
            CompositionLocalProvider(LocalInline provides true) {
                FamilyTheme(dark = dark.value) { AlertsApp(state, callbacks, initialTab = Tab.MAP) }
            }
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Map legend").fetchSemanticsNodes().isNotEmpty() }
        val out = File("build/reports/ui-previews").apply { mkdirs() }
        for (theme in listOf("light", "dark")) {
            compose.runOnIdle { dark.value = theme == "dark" }
            compose.mainClock.advanceTimeBy(7000)
            compose.onNodeWithContentDescription("Area log").assertIsDisplayed()
            compose.onNodeWithContentDescription("Public reports:", substring = true).assertDoesNotExist()
            out.resolve("map-independent-$theme.png").outputStream().use {
                check(compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        }
        compose.runOnIdle { assertEquals(0, reads) }
        compose.onNodeWithContentDescription("Alerts and reports").performClick()
        compose.onNodeWithText("Reports").performClick()
        compose.onNodeWithText("Air Force").assertIsDisplayed()
        compose.onNodeWithText("Off").assertIsDisplayed()
        compose.onNodeWithText("Neptun", substring = true, ignoreCase = true).assertDoesNotExist()
        compose.onNodeWithText("Reading reports").performClick()
        compose.onNodeWithText("Reports grouped together").assertIsDisplayed()
        compose.onNodeWithText("Tracked targets show their reported route", substring = true).assertIsDisplayed()
        compose.onNodeWithText(REPORT_NOTE).assertIsDisplayed()
        compose.onNodeWithContentDescription("2 reports").assertIsDisplayed()
        for (theme in listOf("light", "dark")) {
            compose.runOnIdle { dark.value = theme == "dark" }
            compose.waitForIdle()
            out.resolve("map-guide-$theme.png").outputStream().use {
                check(compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        }
        compose.runOnIdle { assertEquals(0, reads) }
        compose.onNodeWithText("Reading reports").performClick()
        compose.onNodeWithText("Reports grouped together").assertDoesNotExist()
        compose.onNodeWithText("Reports on map and in replay").performClick()
        compose.onNodeWithText("Off").assertDoesNotExist()
        compose.runOnIdle { check(reads > 0 && prefs.getBoolean("targets", false)) }
    }

    @Test fun civilLogSeparatesGapsAndOpensOnlyOriginalPublicPosts() {
        val end = now.toEpochMilli()
        val area = ua.olex.alerts.model.MapOutline("22", "Sample", "Sample", intArrayOf(), intArrayOf())
        fun frame(first: Long, last: Long, value: String?) = ReplayFrame(end - first * 1000L, end - last * 1000L,
            org.json.JSONObject().put("22", org.json.JSONArray().put("PARTIAL")),
            org.json.JSONObject().apply { if (value != null) put(area.key, value) })
        val day = ReplayDay(end - 7_200_000, end, listOf(
            frame(7200, 4800, "CLEAR"), frame(4790, 4300, "CLEAR"), frame(4290, 4200, null),
            frame(4190, 2900, "RED"), frame(2800, 2700, "RED"), frame(2690, 1800, "YELLOW"), frame(1790, 0, "CLEAR")))
        val log = day.observations(area)
        assertEquals(7, log.size)
        assertEquals(AirAlertState.UNKNOWN, log[5].reading?.state)
        assertEquals(null, log[3].reading)
        assertEquals(end - 4_300_000L, log.last().last)
        val visits = java.util.concurrent.atomic.AtomicInteger()
        val loads = java.util.concurrent.atomic.AtomicInteger()
        val opened = mutableListOf<String>()
        val theme = mutableStateOf("light")
        val out = File("build/reports/ui-previews").apply { mkdirs() }
        compose.setContent {
            CompositionLocalProvider(LocalInline provides true, ua.olex.family.LocalAnimationsDisabled provides true,
                LocalDensity provides Density(LocalDensity.current.density, if (theme.value == "large") 2f else 1f)) {
                FamilyTheme(dark = theme.value == "dark") {
                    MapUpdates(area, 0, {}, { opened += it }, history = { loads.incrementAndGet(); day }, channel = {
                        if (visits.incrementAndGet() == 1) error("Offline")
                        listOf("kpszsu/1", "another/2", "kpszsu/1?to=bad", "kpszsu/1", "kpszsu/0").map {
                            ua.olex.alerts.sources.TgPost(it, now, "Sample public bulletin")
                        }
                    })
                }
            }
        }
        fun ready(text: String) = compose.waitUntil(10_000) {
            compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
        fun snapshot(name: String) {
            compose.waitForIdle()
            out.resolve("map-$name-${theme.value}.png").outputStream().use {
                check(compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        }
        ready("Observation gap")
        assertEquals(0, visits.get())
        for (variant in listOf("light", "dark", "large")) {
            compose.runOnIdle { theme.value = variant }
            snapshot("log")
            compose.onNodeWithText("Air Force").performClick()
            if (variant == "light") {
                ready("Channel unavailable")
                snapshot("offline")
                compose.onNodeWithText("Retry").performClick()
            }
            ready("Sample public bulletin")
            snapshot("bulletins")
            compose.onNodeWithText("Sample public bulletin").performClick()
            compose.onNodeWithText("Area log").performClick()
        }
        assertEquals(1, loads.get())
        assertEquals(2, visits.get())
        assertEquals(List(3) { "https://t.me/kpszsu/1" }, opened)
    }

    private fun enableReportFixtures() {
        androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
            .getSharedPreferences("civil-map", android.content.Context.MODE_PRIVATE)
            .edit(commit = true) { putBoolean("targets", true) }
    }

    @Test fun aFailedReportRefreshClearsTheSelectionAndDoesNotClaimTheFallbackAnswered() {
        enableReportFixtures()
        val fresh = ReportSnapshot(threats + threats, now, 6 to 4)
        val state = mutableStateOf(app.copy(air = air(AirAlertState.ACTIVE, mapOf("22" to AirAlertState.ACTIVE)), reports = fresh))
        compose.setContent {
            CompositionLocalProvider(LocalInline provides true) { FamilyTheme { AlertsApp(state.value, appActions, initialTab = Tab.MAP) } }
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Alerts and reports").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Alerts and reports").performClick()
        compose.onNodeWithText("Reports").performClick()
        compose.onNodeWithText("Ballistic missile", substring = true).performClick()
        compose.waitForIdle()
        compose.runOnIdle { state.value = state.value.copy(reports = fresh.unavailable()) }
        compose.onNodeWithText("Reports unavailable").assertIsDisplayed()
        compose.onNodeWithText("Ballistic missile", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Air Force channel", substring = true).assertDoesNotExist()
    }

    @Test fun selectedDistrictShowsOnlyCurrentCivilWarningTypesWithTheirScope() {
        val key = "3/Хмельницький район"
        val local = detail.copy(raionCauses = mapOf(key to setOf(
            ua.olex.alerts.model.AlertCause.DRONES, ua.olex.alerts.model.AlertCause.BOMBS)),
            causes = mapOf("3" to setOf(ua.olex.alerts.model.AlertCause.CRUISE)))
        val state = mutableStateOf(app.copy(air = air(AirAlertState.ACTIVE), detail = local))
        val variant = mutableIntStateOf(0)
        compose.setContent {
            CompositionLocalProvider(LocalInline provides true,
                LocalDensity provides Density(LocalDensity.current.density, if (variant.intValue == 2) 2f else 1f)) {
                FamilyTheme(dark = variant.intValue == 1) { AlertsApp(state.value, appActions, initialTab = Tab.MAP) }
            }
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Show all of Ukraine").fetchSemanticsNodes().isNotEmpty() }
        val map = compose.onNodeWithContentDescription("Map of Ukraine by raion", substring = true)
        map.performTouchInput { click(center) }
        compose.mainClock.advanceTimeBy(1000)
        compose.waitForIdle()
        compose.onNodeWithText("Warnings in this raion").assertIsDisplayed()
        compose.onNodeWithText("Attack drones · Guided bombs").assertIsDisplayed()
        compose.onNodeWithText("Cruise missiles", substring = true).assertDoesNotExist()
        val output = File("build/reports/ui-previews").apply { mkdirs() }
        val allTypes = local.copy(raionCauses = mapOf(key to setOf(ua.olex.alerts.model.AlertCause.DRONES,
            ua.olex.alerts.model.AlertCause.BALLISTIC, ua.olex.alerts.model.AlertCause.CRUISE, ua.olex.alerts.model.AlertCause.BOMBS)))
        for ((i, name) in listOf("light", "dark", "large-font").withIndex()) {
            compose.runOnIdle {
                variant.intValue = i
                state.value = state.value.copy(detail = if (i == 0) local else allTypes)
            }
            val badge = compose.onNodeWithContentDescription("Raion warnings: ", substring = true)
            badge.assertIsDisplayed()
            val bounds = badge.fetchSemanticsNode().boundsInRoot
            val frame = map.fetchSemanticsNode().boundsInRoot
            check(bounds.top > frame.top && bounds.left > frame.left && bounds.right < frame.right)
            check(bounds.bottom < compose.onNodeWithContentDescription("Map legend").fetchSemanticsNode().boundsInRoot.top)
            output.resolve("map-civil-warning-$name.png").outputStream().use {
                check(compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        }
        compose.runOnIdle {
            variant.intValue = 0
            state.value = state.value.copy(detail = local.copy(raionCauses = emptyMap()))
        }
        compose.onNodeWithContentDescription("Oblast warnings: Cruise missiles").assertIsDisplayed()
        compose.onNodeWithText("Warnings in this oblast").assertIsDisplayed()
        compose.onNodeWithText("Cruise missiles").assertIsDisplayed()
        compose.runOnIdle { state.value = state.value.copy(detail = local.copy(checkedAt = now.minusSeconds(3600))) }
        compose.onNodeWithText("Attack drones", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Cruise missiles").assertDoesNotExist()
        compose.onNodeWithContentDescription(" warnings: ", substring = true).assertDoesNotExist()
        compose.runOnIdle { state.value = state.value.copy(detail = local, air = air(AirAlertState.NO_ALERT_REPORTED)) }
        compose.onNodeWithContentDescription(" warnings: ", substring = true).assertDoesNotExist()
        compose.runOnIdle { state.value = state.value.copy(air = air(AirAlertState.ACTIVE), airStatus = SourceStatus.UNAVAILABLE) }
        compose.onNodeWithContentDescription(" warnings: ", substring = true).assertDoesNotExist()
    }

    @Test fun staleOrRateLimitedReadingsNeverUseALiveTone() {
        assertEquals(false, app.hasCachedAir)
        assertEquals(true, app.copy(airStatus = SourceStatus.RATE_LIMITED).hasCachedAir)
        assertEquals(true, app.copy(airStatus = SourceStatus.UNAVAILABLE).hasCachedAir)
        assertEquals(true, app.copy(air = air(AirAlertState.ACTIVE, checked = now.minusSeconds(3600))).hasCachedAir)
    }

    @Test fun incompleteMapNeverPaintsMissingDistrictsAsCalm() {
        val map = ua.olex.alerts.model.UkraineMap.parse(File("src/main/assets/map.txt").readText())
        val snapshot = air(AirAlertState.UNKNOWN)
        val missing = snapshot.copy(states = snapshot.states - HOME_OBLAST)
        for (s in listOf(snapshot, missing)) {
            val key = map.raions.first { it.uid == HOME_OBLAST }.key
            assertEquals(AirAlertState.UNKNOWN, s.stateOf(key))
            check(mapCard(map, s, now).legend.any { it.unknown })
            val withReport = s.copy(activeRaions = mapOf(key to now))
            assertEquals(AirAlertState.ACTIVE, withReport.stateOf(key))
            assertEquals(AirAlertState.ACTIVE, withReport.home(key.substringAfter('/')))
            assertEquals(setOf(HOME_OBLAST), withReport.oblastsReportingAlerts)
        }
    }

    @Test fun mapLegendAndChartLabelsScaleWithTheTheme() {
        val output = File("build/reports/ui-previews").apply { mkdirs() }
        val variants = listOf(Variant("light", false, 1f), Variant("dark", true, 1f), Variant("large-font", false, 2f))
        val index = mutableIntStateOf(0)
        val charts = mutableStateOf(false)
        compose.setContent {
            val variant = variants[index.intValue]
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, variant.fontScale), LocalInline provides true) {
                FamilyTheme(dark = variant.dark) {
                    val scheme = androidx.compose.material3.MaterialTheme.colorScheme
                    val palette = MapColors(scheme)
                    val a = palette.unknown.luminance()
                    val b = palette.land.luminance()
                    check((maxOf(a, b) + 0.05f) / (minOf(a, b) + 0.05f) >= 3f)
                    androidx.compose.material3.Surface {
                        androidx.compose.foundation.layout.Column(androidx.compose.ui.Modifier.padding(20.dp),
                            verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(16.dp)) {
                            if (charts.value) {
                                ua.olex.family.GroupTitle("Time under alert by hour")
                                HoursChart(ua.olex.alerts.model.AlertStats.of(history.periods, now, 7).timeByHour)
                                AlertRhythm(outlookModel)
                            } else {
                                androidx.compose.material3.Text("Map legend", style = androidx.compose.material3.MaterialTheme.typography.headlineSmall)
                                MapLegendContent(palette)
                            }
                        }
                    }
                }
            }
        }
        variants.forEachIndexed { i, variant ->
            for (showCharts in listOf(false, true)) {
                compose.runOnIdle { index.intValue = i; charts.value = showCharts }
                val name = if (showCharts) "history-charts" else "map-legend"
                compose.onNodeWithText(if (showCharts) "Historical alert patterns" else "No data").assertIsDisplayed()
                output.resolve("$name-${variant.name}.png").outputStream().use {
                    check(compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it))
                }
            }
        }
    }

    @Test fun regionalAlertWithoutAnyNamedRaionUsesOnlyLocalState() {
        val prefs = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>()
            .getSharedPreferences("civil-map", android.content.Context.MODE_PRIVATE)
        val before = prefs.all["targets"] as? Boolean
        prefs.edit(commit = true) { putBoolean("targets", false) }
        try {
            val reading = air(AirAlertState.PARTIAL).copy(activeRaions = emptyMap())
            val state = mutableStateOf(app.copy(air = reading))
            var reportReads = 0
            val callbacks = appActionsFor(actions, onReports = { reportReads++ })
            compose.setContent {
                CompositionLocalProvider(LocalInline provides true) {
                    FamilyTheme(dark = true) { AlertsApp(state.value, callbacks, initialTab = Tab.MAP) }
                }
            }
            compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Map legend").fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Alert in the oblast, district unknown").assertIsDisplayed()
            compose.onNodeWithText("Alert elsewhere in the oblast").assertDoesNotExist()
            val folder = File("build/reports/ui-previews").apply { mkdirs() }
            fun capture(name: String) {
                folder.resolve(name).outputStream().use {
                    check(compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it))
                }
            }
            capture("map-regional-dark.png")
            compose.runOnIdle { state.value = state.value.copy(airStatus = SourceStatus.UNAVAILABLE) }
            compose.onNodeWithText("Last known: alert in the oblast, district unknown").assertIsDisplayed()
            capture("map-regional-cached-dark.png")
            compose.runOnIdle { state.value = app.copy(air = air(AirAlertState.PARTIAL)) }
            compose.onNodeWithText("Alert elsewhere in the oblast").assertIsDisplayed()
            compose.runOnIdle { state.value = app.copy(air = reading) }
            compose.onAllNodesWithText("Now").onFirst().performClick()
            compose.onNodeWithText("Alert in the oblast").assertIsDisplayed()
            compose.onNodeWithText("District unknown", substring = true).assertIsDisplayed()
            capture("now-regional-dark.png")
            assertEquals(0, reportReads)
        } finally {
            prefs.edit(commit = true) { if (before == null) remove("targets") else putBoolean("targets", before) }
        }
    }

    @Test fun mapDetailsOmitSourceRowsAndStaleDataNeverGivesAnAllClear() {
        val snapshot = air(AirAlertState.NO_ALERT_REPORTED)
        val state = mutableStateOf(app.copy(air = snapshot, detail = detail))
        val opened = mutableListOf<String>()
        val callbacks = appActionsFor(actions) { opened.add(it) }
        compose.setContent {
            CompositionLocalProvider(LocalInline provides true) {
                FamilyTheme { AlertsApp(state.value, callbacks, initialTab = Tab.MAP) }
            }
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Alerts and reports").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Alerts and reports").performClick()
        compose.onNodeWithText("Open alert source").assertDoesNotExist()
        compose.onNodeWithText("Open local alert source").assertDoesNotExist()
        compose.onNodeWithText("alerts.in.ua", substring = true).assertDoesNotExist()
        assertEquals(0, opened.size)

        compose.runOnIdle { state.value = app.copy(air = snapshot, airStatus = SourceStatus.UNAVAILABLE) }
        compose.onNodeWithText("Current alert status unavailable").assertIsDisplayed()
        compose.onNodeWithText("No regional alerts reported").assertDoesNotExist()
        compose.runOnIdle { state.value = app.copy(air = snapshot.copy(states = snapshot.states - HOME_OBLAST)) }
        compose.onNodeWithText("Incomplete alert data").assertIsDisplayed()
        compose.runOnIdle { state.value = app.copy(air = snapshot) }
        compose.onNodeWithText("No regional alerts reported").assertIsDisplayed()
    }

    @Test fun newReplayKeepsDestinationsDistinctAndDoesNotPromoteGuesses() {
        val replay = replayReports(org.json.JSONObject("""{"version":1,"frames":[[1000,[
            ["DRONE",1,2,1,"HIGH",0,"Sample","place",false],
            ["DRONE",1,2,1,"HIGH",0,"Sample","toward",false],
            ["DRONE",1,2,1,"HIGH",0,"Sample","region",false],
            ["DRONE",1,2,1,"HIGH",0,"Another","place",true]
        ]]]}"""))
        assertEquals(listOf("Sample", "Toward Sample", "Area: Sample"), replay.at(1000L).map { it.place })
    }

    @Test fun homeDotFollowsTheFingerInBothAxesAndReturnsAfterOppositeDrags() {
        val state = app.copy(air = air(AirAlertState.NO_ALERT_REPORTED))
        compose.setContent {
            CompositionLocalProvider(LocalInline provides true) {
                FamilyTheme(dark = true) { AlertsApp(state, appActions, initialTab = Tab.MAP) }
            }
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Show all of Ukraine").fetchSemanticsNodes().isNotEmpty() }
        val map = compose.onNodeWithContentDescription("Map of Ukraine by raion.", substring = true)
        fun frame() = map.captureToImage().asAndroidBitmap()
        val first = frame()
        val cx = first.width / 2
        val cy = first.height / 2
        val homeColour = first.getPixel(cx, cy)
        fun checkHome(x: Int, y: Int) {
            val bitmap = frame()
            // Home is the central filled dot with a white ring at this fixture's 2x density.
            check(bitmap.getPixel(x, y) == homeColour && bitmap.getPixel(x + 10, y) == android.graphics.Color.WHITE &&
                bitmap.getPixel(x, y - 10) == android.graphics.Color.WHITE) { "Expected home at ($x, $y)" }
        }
        checkHome(cx, cy)
        map.performTouchInput { click(center); advanceEventTime(80); click(center) }
        compose.mainClock.advanceTimeBy(500)
        check(!first.sameAs(frame())) { "Double tap did not zoom" }
        checkHome(cx, cy)
        fun drag(x: Int, y: Int) {
            map.performTouchInput {
                down(center)
                moveBy(androidx.compose.ui.geometry.Offset(x.toFloat(), y.toFloat()))
                up()
            }
            compose.mainClock.advanceTimeBy(80)
        }
        drag(72, 0)
        checkHome(cx + 72, cy)
        drag(0, -64)
        checkHome(cx + 72, cy - 64)
        drag(-72, 0)
        checkHome(cx, cy - 64)
        drag(0, 64)
        checkHome(cx, cy)
    }

    @Test fun touchingTheMapStopsAutomaticZoomBeforeDragging() {
        val state = app.copy(air = air(AirAlertState.NO_ALERT_REPORTED))
        compose.setContent {
            CompositionLocalProvider(LocalInline provides true) {
                FamilyTheme(dark = true) { AlertsApp(state, appActions, initialTab = Tab.MAP) }
            }
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Show all of Ukraine").fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        val map = compose.onNodeWithContentDescription("Map of Ukraine by raion.", substring = true)
        fun centre(): Bitmap {
            val image = map.captureToImage().asAndroidBitmap()
            return Bitmap.createBitmap(image, image.width / 4, image.height / 4, image.width / 2, image.height / 2)
        }
        val start = centre()
        compose.mainClock.autoAdvance = false
        try {
            compose.onNodeWithContentDescription("Show all of Ukraine").performClick()
            compose.mainClock.advanceTimeBy(80)
            val moving = centre()
            check(!moving.sameAs(start)) { "Zoom never started" }
            map.performTouchInput { down(center) }
            compose.mainClock.advanceTimeBy(32)
            val held = centre()
            check(moving.sameAs(held)) { "Zoom advanced after touch down" }
            compose.mainClock.advanceTimeBy(700)
            check(held.sameAs(centre())) { "Map continued moving under a stationary finger" }
            map.performTouchInput { cancel() }
            compose.mainClock.advanceTimeBy(350)
            check(held.sameAs(centre())) { "Cancelled gesture restarted the zoom" }
        } finally {
            compose.mainClock.autoAdvance = true
        }
    }

    @Test fun stackedReportsShowHowManyMentionsCanBeMapped() {
        enableReportFixtures()
        val first = threats.first { it.id == "t5" }
        val second = ua.olex.alerts.model.Threat("another", now.minusSeconds(100),
            ua.olex.alerts.model.ThreatType.DRONE, first.points, "Test report")
        val state = app.copy(air = air(AirAlertState.PARTIAL, mapOf("22" to AirAlertState.ACTIVE)),
            reports = ReportSnapshot(listOf(first, second, threats.first { it.id == "t3" }), now), detail = detail)
        compose.setContent {
            CompositionLocalProvider(LocalInline provides true) {
                FamilyTheme(dark = true) { AlertsApp(state, appActions, initialTab = Tab.MAP) }
            }
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Show all of Ukraine").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Show all of Ukraine").performClick()
        compose.mainClock.advanceTimeBy(1500)
        compose.onNodeWithText("2 on map · 1 unpinned").assertIsDisplayed()
        val output = File("build/reports/ui-previews").apply { mkdirs() }
        output.resolve("map-mentions-dark.png").outputStream().use {
            check(compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it))
        }
        compose.onNodeWithContentDescription("Public reports: ", substring = true).performClick()
        compose.onNodeWithText("Positions are unverified", substring = true).assertIsDisplayed()
    }

    @Test fun neptunReportsShowNoCreditOnTheMapAndExposeListOnlyMentions() {
        enableReportFixtures()
        val sent = now.minusSeconds(60).toEpochMilli()
        val sample = ua.olex.alerts.sources.RelayTargets.parse("""{
            "version":2,"provider":"NEPTUN","generated":1,"channels":1,"answering":1,
            "targets":[
                {"id":"one","count":3,"type":"DRONE","place":"Example","heading":135,"lat":49.0,"lon":31.0,"updated":$sent,"sources":["NEPTUN"]},
                {"id":"two","type":"FPV","place":"Example","lat":49.0,"lon":31.0,"heading":135,"updated":$sent,"sources":["NEPTUN"]},
                {"id":"three","type":"BOMB","place":"Region","region":true,"updated":$sent,"sources":["NEPTUN"]},
                {"id":"four","type":"DRONE","place":"Example","region":true,"count":2,"approaching":true,
                    "heading":45,"updated":$sent,"sources":["NEPTUN"]}
            ]}""")
        val state = app.copy(air = air(AirAlertState.NO_ALERT_REPORTED),
            reports = ReportSnapshot(sample.threats, now, neptun = sample.neptun))
        val opened = mutableListOf<String>()
        val output = File("build/reports/ui-previews").apply { mkdirs() }
        fun save(name: String) {
            output.resolve(name).outputStream().use { check(compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)) }
        }
        val mapActions = appActionsFor(actions, openUrl = { opened += it })
        val variant = mutableStateOf("dark")
        compose.setContent {
            val scale = if (variant.value == "large-font") 2f else 1f
            CompositionLocalProvider(LocalInline provides true, LocalDensity provides Density(LocalDensity.current.density, scale)) {
                FamilyTheme(dark = variant.value == "dark") { AlertsApp(state, mapActions, initialTab = Tab.MAP) }
            }
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Show all of Ukraine").fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        save("neptun-home-dark.png")
        compose.onNodeWithContentDescription("Show all of Ukraine").performClick()
        compose.mainClock.advanceTimeBy(1500)
        val source = compose.onNodeWithText("2 on map · ${now.clock()}", useUnmergedTree = true)
        source.assertIsDisplayed()
        compose.onNodeWithText("4 reports").assertIsDisplayed()
        compose.onNodeWithText("Toward Example", substring = true, useUnmergedTree = true).assertDoesNotExist()
        save("neptun-map-dark.png")
        for (name in listOf("light", "large-font", "dark")) {
            compose.runOnIdle { variant.value = name }
            compose.waitForIdle()
            compose.onNodeWithText("4 reports").assertIsDisplayed()
            if (name != "dark") save("neptun-map-$name.png")
        }
        // NEPTUN is credited in About only (personal use, allowed by its admin): nothing on the map names or opens it.
        compose.onAllNodesWithText("Neptun", substring = true, ignoreCase = true, useUnmergedTree = true).assertCountEquals(0)
        compose.onNodeWithContentDescription("Public reports: ", substring = true).performClick()
        compose.waitForIdle()
        check(opened.isEmpty())
        compose.onNodeWithText("2 on map · 2 with course", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Direction unknown", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Follow official air alerts", substring = true).assertIsDisplayed()
        compose.onNodeWithText("Open the source map").assertDoesNotExist()
        compose.onAllNodesWithText("Neptun", substring = true, ignoreCase = true, useUnmergedTree = true).assertCountEquals(0)
        compose.onNodeWithText("Report snapshot 11:00:00", useUnmergedTree = true).assertIsDisplayed()
        compose.onNodeWithText("4 reports · 2 without a count", substring = true).assertIsDisplayed()
        compose.onNodeWithText("2 in list only · 1 with course", substring = true).assertIsDisplayed()
        compose.onNodeWithText("7 objects", substring = true).assertDoesNotExist()
        compose.onNodeWithText("×3", substring = true).assertIsDisplayed()
        save("neptun-list-dark.png")
        compose.onNodeWithText("Reading reports").performClick()
        compose.onNodeWithText("Reports grouped together").assertIsDisplayed()
        compose.onAllNodesWithText(REPORT_NOTE, substring = true).assertCountEquals(1)
        save("neptun-guide-dark.png")
        compose.onNodeWithText("Reading reports").performClick()
        for (name in listOf("light", "large-font")) {
            compose.runOnIdle { variant.value = name }
            compose.waitForIdle()
            compose.onNodeWithText("4 reports · 2 without a count", substring = true).assertIsDisplayed()
            save("neptun-list-$name.png")
        }
        compose.onNodeWithText("Reading reports").performClick()
        compose.onNodeWithText("Reports grouped together").performScrollTo().assertIsDisplayed()
        save("map-guide-large-font.png")
        compose.onNodeWithText("Reading reports").performScrollTo().performClick()
        val note = androidx.compose.ui.test.hasText("1 report gives only a destination", substring = true)
        compose.onNode(androidx.compose.ui.test.hasScrollToIndexAction()).performScrollToNode(note)
        compose.onNode(note).assertIsDisplayed()
        compose.onAllNodesWithText("Neptun", substring = true, ignoreCase = true, useUnmergedTree = true).assertCountEquals(0)
        check(opened.isEmpty())
    }

    /** Synthetic layout fixture. No live data is read or recorded by the screenshot test. */
    @Test fun groupTapReadsOnlyThoseReportsAndHandlesTheirRemoval() {
        enableReportFixtures()
        val meta = ua.olex.alerts.model.RelayReport(null, listOf("NEPTUN"),
            ua.olex.alerts.model.Confidence.UNVERIFIED, false, now.minusSeconds(180), false)
        fun sample(id: String, type: ThreatType, angle: Double?, x: Double = 31.0) =
            ua.olex.alerts.model.Threat(id, now.minusSeconds(120), type,
                listOf(point(if (x == 31.0) "Sample" else "Unrelated", x, 49.0)), "", heading = angle, relay = meta)
        val rows = listOf(sample("1", ThreatType.DRONE, 90.0), sample("2", ThreatType.FPV, 270.0),
            sample("3", ThreatType.RECON, null, 24.0))
        val state = mutableStateOf(app.copy(air = air(AirAlertState.NO_ALERT_REPORTED),
            reports = ReportSnapshot(rows, now, neptun = true)))
        compose.setContent {
            CompositionLocalProvider(LocalInline provides true, ua.olex.family.LocalAnimationsDisabled provides true) {
                FamilyTheme(dark = true) { AlertsApp(state.value, appActions, initialTab = Tab.MAP) }
            }
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Show all of Ukraine").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Show all of Ukraine").performClick()
        compose.mainClock.advanceTimeBy(650)
        compose.waitForIdle()
        val map = compose.onNodeWithContentDescription("Map of Ukraine by raion", substring = true)
        val g = requireNotNull(CivilMapGeometry.cached)
        val (x, y) = g.map.project(31.0, 49.0)
        map.performTouchInput {
            val size = androidx.compose.ui.unit.IntSize(width, height)
            click(g.clampView(size, androidx.compose.ui.geometry.Offset.Zero, 1f) +
                androidx.compose.ui.geometry.Offset(x, y) * g.fit(size))
        }
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        compose.onNodeWithText("Grouped reports").assertIsDisplayed()
        compose.onNodeWithText("2 min ago · Est. east").assertIsDisplayed()
        compose.onNodeWithText("2 min ago · Est. west").assertIsDisplayed()
        compose.onNodeWithText("Unrelated", substring = true).assertDoesNotExist()
        val output = File("build/reports/ui-previews").apply { mkdirs() }
        output.resolve("map-selected-group-dark.png").outputStream().use {
            check(compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it))
        }
        compose.runOnIdle { state.value = state.value.copy(reports = ReportSnapshot(rows.takeLast(1), now, neptun = true)) }
        compose.onNodeWithText("Reports no longer shown").assertIsDisplayed()
        compose.onNodeWithText("Unrelated", substring = true).assertDoesNotExist()
        compose.onNodeWithText("All reports").performClick()
        compose.onNodeWithText("Unrelated", substring = true).assertIsDisplayed()
    }

    @Test fun settlementLabelsShareTheMapWithSampleReports() {
        enableReportFixtures()
        val samples = listOf(24.3 to 50.1, 26.4 to 50.0, 28.8 to 49.0, 30.0 to 50.7, 32.8 to 50.1, 35.3 to 48.6)
        val icons = listOf(ThreatType.DRONE, ThreatType.FPV, ThreatType.JET_DRONE)
        val examples = samples.mapIndexed { i, (x, y) ->
            val meta = ua.olex.alerts.model.RelayReport(if (i == 3) 2 else null, listOf("NEPTUN"),
                ua.olex.alerts.model.Confidence.UNVERIFIED, false, now, false)
            ua.olex.alerts.model.Threat("sample-$i", now, icons[i % icons.size], listOf(point("Example", x, y)),
                "Layout test", heading = if (i % 3 == 1) null else 45.0 * i, relay = meta)
        }
        val data = app.copy(air = air(AirAlertState.PARTIAL, mapOf("22" to AirAlertState.ACTIVE, "14" to AirAlertState.PARTIAL)),
            reports = ReportSnapshot(examples, now, neptun = true))
        compose.setContent {
            CompositionLocalProvider(LocalInline provides true) {
                FamilyTheme(dark = true) { AlertsApp(data, appActions, initialTab = Tab.MAP) }
            }
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Show all of Ukraine").fetchSemanticsNodes().isNotEmpty() }
        val folder = File("build/reports/ui-previews").apply { mkdirs() }
        fun capture(name: String) {
            compose.waitForIdle()
            compose.onNodeWithText("6 reports").assertIsDisplayed()
            folder.resolve(name).outputStream().use { check(compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)) }
        }
        val names = compose.onNodeWithContentDescription("Place names")
        names.assertIsOn().assertIsDisplayed()
        capture("map-sample-towns-dark.png")
        names.performClick().assertIsOff()
        compose.mainClock.advanceTimeBy(650)
        capture("map-hidden-towns-dark.png")
        compose.onNodeWithContentDescription("Show all of Ukraine").performClick()
        compose.mainClock.advanceTimeBy(1500)
        names.assertIsOff()
        capture("map-hidden-country-dark.png")
        names.performClick().assertIsOn()
        compose.mainClock.advanceTimeBy(650)
        capture("map-sample-country-dark.png")
    }

    @Test fun changingOnlyTheReportCategoryChangesTheMapItself() {
        enableReportFixtures()
        val example = threats.first { it.id == "t5" }
        val state = mutableStateOf(app.copy(air = air(AirAlertState.PARTIAL, mapOf("22" to AirAlertState.ACTIVE)),
            reports = ReportSnapshot(emptyList(), now)))
        compose.setContent {
            CompositionLocalProvider(LocalInline provides true, ua.olex.family.LocalAnimationsDisabled provides true) {
                FamilyTheme { AlertsApp(state.value, appActions, initialTab = Tab.MAP) }
            }
        }
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Show all of Ukraine").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Show all of Ukraine").performClick()
        fun mapOnly(): Bitmap {
            compose.mainClock.advanceTimeBy(1500)
            compose.waitForIdle()
            val image = compose.onNodeWithContentDescription("Map of Ukraine by raion", substring = true)
                .captureToImage().asAndroidBitmap()
            // Omit the Reports shortcut, legend and bottom controls. Their icons must not satisfy this test.
            return Bitmap.createBitmap(image, 0, image.height / 4, image.width, image.height / 2)
        }
        val empty = mapOnly()
        val seen = mutableListOf<Bitmap>()
        for (type in ThreatType.entries) {
            compose.runOnIdle {
                val report = ua.olex.alerts.model.Threat(example.id, now.minusSeconds(30), type, example.points, "Test report")
                state.value = state.value.copy(reports = ReportSnapshot(listOf(report), now, neptun = true))
            }
            val image = mapOnly()
            check(!empty.sameAs(image)) { "Missing map pin for $type" }
            check(seen.none { it.sameAs(image) }) { "Repeated map symbol for $type" }
            seen.add(image)
        }
        assertEquals(ThreatType.entries.size, seen.size)
    }

    @Test fun zoomsTheMapToTheHomeOblast() {
        val output = File("build/reports/ui-previews").apply { mkdirs() }
        val alert = app.copy(air = air(AirAlertState.PARTIAL, mapOf("22" to AirAlertState.ACTIVE, "14" to AirAlertState.PARTIAL)), reports = ReportSnapshot(threats, now), detail = detail)
        compose.setContent { CompositionLocalProvider(LocalInline provides true) { FamilyTheme { AlertsApp(alert, appActions, initialTab = Tab.MAP) } } }
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Show all of Ukraine").fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Show all of Ukraine").performClick()
        compose.mainClock.advanceTimeBy(1500)
        compose.waitForIdle()
        output.resolve("map-overview-light.png").outputStream().use { check(compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)) }
        compose.onNodeWithContentDescription("Alerts and reports").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Map details").assertIsDisplayed()
        compose.onNodeWithContentDescription("Alerts and reports").assertDoesNotExist()
        output.resolve("map-menu-alerts-light.png").outputStream().use { check(compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)) }
        compose.onNode(androidx.compose.ui.test.hasText("Reports", substring = false)).performClick()
        compose.waitForIdle()
        output.resolve("map-menu-targets-light.png").outputStream().use { check(compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)) }
        compose.onNode(androidx.compose.ui.test.hasText("Alerts", substring = false)).performClick()
        compose.waitForIdle()
        compose.onNode(androidx.compose.ui.test.hasText("Kyiv", substring = true)).performClick()
        compose.mainClock.advanceTimeBy(1500)
        compose.waitForIdle()
        output.resolve("map-chip-light.png").outputStream().use { check(compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }

    @Test
    fun allClearRemovesTheTargetsItCoveredAndKeepsTheChannelClock() {
        enableReportFixtures()
        val state = app.copy(air = air(AirAlertState.NO_ALERT_REPORTED), reports = ReportSnapshot(threats, now))
        compose.setContent { CompositionLocalProvider(LocalInline provides true) { FamilyTheme { AlertsApp(state, appActions, initialTab = Tab.MAP) } } }
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Alerts and reports").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Alerts checked", substring = true).assertIsDisplayed()
        compose.onNodeWithContentDescription("Alerts and reports").performClick()
        compose.onNodeWithText("Reports").performClick()
        compose.onNodeWithText("Air Force channel read", substring = true).assertIsDisplayed()
        compose.onNodeWithText("31 min ago", substring = true).assertDoesNotExist()
        compose.onNodeWithText("No reports to display").assertIsDisplayed()
    }

    @Test
    fun aCivilAlertDoesNotVerifyAPost() {
        enableReportFixtures()
        val output = File("build/reports/ui-previews").apply { mkdirs() }
        val state = app.copy(air = air(AirAlertState.PARTIAL, mapOf("22" to AirAlertState.ACTIVE, "14" to AirAlertState.PARTIAL)), reports = ReportSnapshot(threats, now), detail = detail)
        compose.setContent { CompositionLocalProvider(LocalInline provides true) { FamilyTheme { AlertsApp(state, appActions, initialTab = Tab.MAP) } } }
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Alerts and reports").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Alerts and reports").performClick()
        compose.onNodeWithText("Reports").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Confirmed", substring = true).assertDoesNotExist()
        compose.onNodeWithText("Positions are unverified", substring = true).assertIsDisplayed()
        compose.onAllNodesWithText("ago · Air Force channel", substring = true).assertCountEquals(4)
        compose.onNodeWithText("31 min ago", substring = true).assertDoesNotExist()
        output.resolve("map-targets-list-light.png").outputStream().use { check(compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }

    @Test fun mapSharesFromTheHeaderAndKeepsSearchInTheMenu() {
        var shared: ShareCard? = null
        val io = ScheduleActions({}, {}, { _, _, _ -> null }, { _, _ -> }, {}, {}, {}, {}, { shared = it })
        compose.setContent { FamilyTheme { AlertsApp(app, appActionsFor(io), initialTab = Tab.MAP) } }
        compose.onNodeWithContentDescription("Search places").assertDoesNotExist()
        compose.onNodeWithContentDescription("Share as a picture").performClick()
        compose.waitUntil(10_000) { shared != null }
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Show all of Ukraine").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Search places").assertIsDisplayed()
        compose.onNodeWithText("Share map").assertDoesNotExist()
    }

    @Test fun historyOpensFromMapMenuAndBackRestoresMapActions() {
        compose.setContent { FamilyTheme { AlertsApp(app, appActions, initialTab = Tab.MAP) } }
        compose.onNodeWithContentDescription("More options").performClick()
        compose.onNodeWithText("Alert history").performClick()
        compose.mainClock.advanceTimeBy(1000)
        compose.onNodeWithText("Alert history").assertIsDisplayed()
        compose.onNodeWithContentDescription("More options").assertDoesNotExist()
        compose.onNodeWithContentDescription("Back").performClick()
        compose.mainClock.advanceTimeBy(1000)
        compose.onNodeWithText("Alert history").assertDoesNotExist()
        compose.onNodeWithContentDescription("More options").assertIsDisplayed()
    }

    @Test
    fun theChosenCardKeepsOneHeightForAnAreaAndATarget() {
        enableReportFixtures()
        // Changing selection must preserve the position of the list below the card.
        val output = File("build/reports/ui-previews").apply { mkdirs() }
        val state = app.copy(air = air(AirAlertState.PARTIAL, mapOf("22" to AirAlertState.ACTIVE, "14" to AirAlertState.PARTIAL)), reports = ReportSnapshot(threats, now), detail = detail)
        compose.setContent { CompositionLocalProvider(LocalInline provides true) { FamilyTheme { AlertsApp(state, appActions, initialTab = Tab.MAP) } } }
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Alerts and reports").fetchSemanticsNodes().isNotEmpty() }
        fun listTop() = compose.onNodeWithContentDescription("Alerts and reports").fetchSemanticsNode().boundsInRoot.top
        compose.onNodeWithContentDescription("Alerts and reports").performClick()
        compose.onAllNodesWithText("whole oblast", substring = true)[0].performClick()
        compose.mainClock.advanceTimeBy(1500)
        compose.waitForIdle()
        val underArea = listTop()
        output.resolve("map-chosen-area-light.png").outputStream().use { check(compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)) }
        compose.onNodeWithContentDescription("Alerts and reports").performClick()
        compose.onNodeWithText("Reports").performClick()
        compose.waitForIdle()
        compose.onAllNodesWithText("ago · Air Force channel", substring = true)[0].performClick()
        compose.mainClock.advanceTimeBy(1500)
        compose.waitForIdle()
        output.resolve("map-chosen-target-light.png").outputStream().use { check(compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)) }
        compose.onNodeWithText("Unverified position", substring = true).assertIsDisplayed()
        assertEquals(underArea, listTop(), 0.5f)
    }

    @Test
    fun relayReportsSayWhoReportedThemButNotAGuessedCount() {
        enableReportFixtures()
        // Reports from the relay's monitoring channels: a group near Horodnia reported by five channels, one jet drone the
        // Air Force reports, and a drone that only one regional channel saw. The relay's count (four) stays off the title:
        // separate reports may describe the same event.
        fun relay(id: String, type: ua.olex.alerts.model.ThreatType, name: String, lon: Double, lat: Double, ago: Long, count: Int?, sources: List<String>,
                  confidence: ua.olex.alerts.model.Confidence, official: Boolean = false, heading: Double? = null) =
            ua.olex.alerts.model.Threat("relay:$id", now.minusSeconds(ago), type, listOf(point(name, lon, lat, role = TO)), "", heading,
                ua.olex.alerts.model.RelayReport(count, sources, confidence, official, now.minusSeconds(ago + 600), false,
                    listOf(lon + 0.9 to lat + 0.5, lon + 0.5 to lat + 0.3, lon to lat)))
        val relayThreats = listOf(
            relay("1", ua.olex.alerts.model.ThreatType.JET_DRONE, "Городня", 31.59, 51.89, 60, 4, listOf("Northern_Sich_ukr", "RadarChernihiv", "horizon_of_war_Official", "monikppy", "rozvidkaneba"), ua.olex.alerts.model.Confidence.CONFIRMED, heading = 200.0),
            relay("2", ua.olex.alerts.model.ThreatType.JET_DRONE, "Харківська", 36.23, 49.99, 120, null, listOf("kpszsu", "kharkivlife"), ua.olex.alerts.model.Confidence.CONFIRMED, official = true),
            relay("3", ua.olex.alerts.model.ThreatType.DRONE, "Чугуївська", 36.69, 49.84, 300, 2, listOf("kharkov_media"), ua.olex.alerts.model.Confidence.LIKELY),
        )
        val output = File("build/reports/ui-previews").apply { mkdirs() }
        val state = app.copy(air = air(AirAlertState.PARTIAL, mapOf("22" to AirAlertState.ACTIVE, "25" to AirAlertState.ACTIVE)), reports = ReportSnapshot(relayThreats, now, 87 to 81))
        compose.setContent { CompositionLocalProvider(LocalInline provides true) { FamilyTheme { AlertsApp(state, appActions, initialTab = Tab.MAP) } } }
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Show all of Ukraine").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Show all of Ukraine").performClick()
        compose.mainClock.advanceTimeBy(1500)
        compose.waitForIdle()
        compose.onNodeWithText("Toward Horodnia").assertIsDisplayed()
        compose.onNodeWithText("3 unpinned").assertIsDisplayed()
        output.resolve("map-relay-targets-light.png").outputStream().use { check(compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)) }
        compose.onNodeWithContentDescription("Public reports: ", substring = true).assertIsDisplayed().performClick()
        compose.waitForIdle()
        compose.onNodeWithText("81 of 87 monitoring channels", substring = true).assertIsDisplayed()
        compose.onNodeWithText("3 received", substring = true).assertIsDisplayed()
        compose.onNodeWithText("×", substring = true).assertDoesNotExist()
        compose.onNodeWithText("5 channels", substring = true).assertIsDisplayed()
        output.resolve("map-relay-targets-list-light.png").outputStream().use { check(compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }

    @Test
    fun replayHonoursHiddenReports() {
        val map = ua.olex.alerts.model.UkraineMap.parse(File("src/main/assets/map.txt").readText())
        val geometry = MapGeometry(map, emptyList())
        val requested = java.util.concurrent.atomic.AtomicBoolean(false)
        compose.setContent {
            FamilyTheme {
                CivilReplay(geometry, {}, source = { ReplayDay(1, 61_000, emptyList()) },
                    showReports = false, reportSource = { requested.set(true); ReplayReports(emptyList()) })
            }
        }
        compose.waitUntil(20000) { compose.onAllNodesWithContentDescription("Recorded civil alert map", substring = true).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("No observation at this time").assertIsDisplayed()
        compose.onNodeWithText("Archived reports").assertDoesNotExist()
        assertEquals(false, requested.get())
    }

    @Test
    fun rendersTheMapInTheDarkTheme() {
        val output = File("build/reports/ui-previews").apply { mkdirs() }
        val alert = app.copy(air = air(AirAlertState.ACTIVE, mapOf("22" to AirAlertState.ACTIVE, "14" to AirAlertState.PARTIAL)), reports = ReportSnapshot(threats, now), detail = detail)
        compose.setContent { CompositionLocalProvider(LocalInline provides true) { FamilyTheme(dark = true) { AlertsApp(alert, appActions, initialTab = Tab.MAP) } } }
        compose.waitUntil(10_000) { compose.onAllNodesWithContentDescription("Show all of Ukraine").fetchSemanticsNodes().isNotEmpty() }
        output.resolve("map-dark-0.png").outputStream().use { check(compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)) }
        compose.onNodeWithContentDescription("Show all of Ukraine").performClick()
        compose.mainClock.advanceTimeBy(1500); compose.waitForIdle()
        output.resolve("map-dark-overview.png").outputStream().use { check(compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)) }
        compose.onNodeWithContentDescription("Alerts and reports").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Map details").assertIsDisplayed()
        compose.onNodeWithContentDescription("Alerts and reports").assertDoesNotExist()
        output.resolve("map-menu-alerts-dark.png").outputStream().use { check(compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)) }
        compose.onNode(androidx.compose.ui.test.hasText("Reports", substring = false)).performClick()
        compose.waitForIdle()
        output.resolve("map-menu-targets-dark.png").outputStream().use { check(compose.onRoot().captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }

    @Test
    fun showsAnOutageContinuingPastMidnightOnTomorrow() {
        val overnight = published.copy(intervals =
            ManualSchedule.parseRanges(date, "23:00-01:00", OutageKind.PLANNED))
        compose.setContent { FamilyTheme { AlertsApp(app.copy(schedule = data.copy(current = Load.Ready(listOf(overnight)))), appActions, initialTab = Tab.SCHEDULE) } }
        compose.onNodeWithText("Tomorrow").performClick()
        compose.onNode(androidx.compose.ui.test.hasContentDescription("00:00-01:00", substring = true)).assertIsDisplayed()
    }

    @Test
    fun choosesAQueueThenSavesAManualWindowForTomorrow() {
        val state = mutableStateOf(data.copy(settings = settings.copy(queue = null)))
        var saved: Triple<LocalDate, QueueId, String>? = null
        val interactions = ScheduleActions(
            {}, { state.value = state.value.copy(settings = settings.copy(queue = it)) },
            { day, queue, times -> saved = Triple(day, queue, times); null },
            { _, _ -> }, {}, {}, {}, {}, {},
        )
        var dispatcher: androidx.activity.OnBackPressedDispatcher? = null
        compose.setContent {
            CompositionLocalProvider(LocalInline provides true) {
                FamilyTheme {
                    dispatcher = androidx.activity.compose.LocalOnBackPressedDispatcherOwner.current?.onBackPressedDispatcher
                    AlertsApp(app.copy(schedule = state.value), appActionsFor(interactions), initialTab = Tab.SCHEDULE)
                }
            }
        }
        compose.onNodeWithText("Choose from list").performClick()
        compose.onNodeWithText(queue.toString()).performClick()
        // Choosing only marks it; Back closes the pages, as it does on every choice page.
        repeat(3) {
            compose.waitForIdle()
            if (compose.onAllNodesWithText("Tomorrow").fetchSemanticsNodes().isEmpty()) compose.runOnUiThread { dispatcher!!.onBackPressed() }
        }
        compose.waitForIdle()
        compose.onNodeWithText("Tomorrow").performClick()
        compose.onNodeWithText("Enter schedule manually").performScrollTo().performClick()
        compose.onNode(hasSetTextAction()).performTextInput("23:00-24:00")
        compose.onNodeWithText("Save schedule").performScrollTo().performClick()
        compose.runOnIdle { assertEquals(Triple(date.plusDays(1), queue, "23:00-24:00"), saved) }
    }

    private data class Variant(val name: String, val dark: Boolean, val fontScale: Float)
    private data class Page(val name: String, val state: AppState, val heading: String, val tab: Tab = Tab.NOW, val overlay: Overlay? = null, val day: Int = 0, val openText: String? = null, val openAction: String? = null)
}
