package ua.olex.alerts

import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.stateDescription
import ua.olex.family.FamilyDisclosure
import ua.olex.family.rowFeedback
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.remember
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import ua.olex.alerts.model.AirAlertState
import ua.olex.alerts.model.ClassSlot
import ua.olex.alerts.model.Timetable
import ua.olex.alerts.model.WeekKind
import ua.olex.alerts.model.outageZone
import ua.olex.family.ConnectedChoice
import ua.olex.family.EmptyState
import ua.olex.family.FamilyGroup
import ua.olex.family.FamilyRow
import ua.olex.family.Glyph
import ua.olex.family.GroupTitle
import ua.olex.family.HeaderAction
import ua.olex.family.PageScaffold
import ua.olex.family.RowPlace
import ua.olex.family.Symbol
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

private val shortDate = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)

private fun DayOfWeek.word() = getDisplayName(TextStyle.FULL, Locale.ENGLISH)
private fun WeekKind.word() = if (this == WeekKind.NUMERATOR) "Numerator" else "Denominator"
private fun ClassSlot.hours() = "${timeFormat.format(start.atZone(outageZone))}-${timeFormat.format(end.atZone(outageZone))}"
// Keep initials together even when a large system font wraps the teacher's name.
private val initialGap = Regex("""(?<=\p{L}\.) (?=\p{L}\.)""")
private fun ClassSlot.teacherLabel() = lesson.displayTeacher.replace(initialGap, "\u00a0")
private fun ClassSlot.place() = if (lesson.room.isEmpty()) "room not announced" else "room ${lesson.room}"

/** "35 min left", "in 40 min", "today at 11:10", "tomorrow at 08:00", "Thursday, 3 Dec at 11:10". */
internal fun classWhen(slot: ClassSlot, now: Instant): String {
    val today = now.atZone(outageZone).toLocalDate()
    val at = timeFormat.format(slot.start.atZone(outageZone))
    return when {
        now in slot -> "${Duration.between(now, slot.end).toMinutes().coerceAtLeast(1)} min left, until ${timeFormat.format(slot.end.atZone(outageZone))}"
        slot.date == today && Duration.between(now, slot.start) < Duration.ofMinutes(90) -> "$at · in ${Duration.between(now, slot.start).toMinutes().coerceAtLeast(1)} min"
        slot.date == today -> "Today at $at"
        slot.date == today.plusDays(1) -> "Tomorrow at $at"
        else -> "${slot.date.dayOfWeek.word()}, ${slot.date.format(shortDate)} at $at"
    }
}

/** A day's classes as a picture-ready block; Friday says which weekday it follows. */
private fun dayBlock(timetable: Timetable, date: LocalDate, shift: Boolean, offset: Int, label: String): ShareCard.Classes.Day {
    val slots = timetable.slots(date, shift, offset)
    val follows = if (date.dayOfWeek == DayOfWeek.FRIDAY) timetable.fridayRepeats(date, offset)?.let { "Follows ${DayOfWeek.of(it).word()}" } else null
    return ShareCard.Classes.Day("$label, ${date.format(shortDate)}", follows ?: if (slots.isEmpty()) "No classes" else null,
        slots.map { ShareCard.Classes.Row(timeFormat.format(it.start.atZone(outageZone)), it.lesson.displaySubject, it.lesson.kind.label) })
}

internal fun classesCard(timetable: Timetable, dates: List<LocalDate>, shift: Boolean, offset: Int, title: String): ShareCard.Classes {
    val first = dates.first()
    val subtitle = (if (dates.size == 1) "${first.dayOfWeek.word()}, ${first.format(shortDate)}"
        else "${first.format(shortDate)} to ${dates.last().format(shortDate)}") +
        ", ${timetable.week(first, shift).word().lowercase()} week"
    return ShareCard.Classes(title, subtitle, dates.map { dayBlock(timetable, it, shift, offset, it.dayOfWeek.word()) })
}

@Composable
internal fun ClassesScreen(state: AppState, actions: AppActions, bottomBar: @Composable () -> Unit, onTimetable: () -> Unit, onJournal: () -> Unit, modifier: Modifier = Modifier) {
    val settings = state.schedule.settings
    val timetable = state.timetable
    val shift = settings?.weekShift == true
    val offset = settings?.fridayOffset ?: 0
    val now = state.schedule.now
    val today = now.atZone(outageZone).toLocalDate()
    var view by rememberSaveable { mutableIntStateOf(0) }
    var weekIndex by rememberSaveable(today, timetable.termStart, timetable.termEnd) {
        val inTerm = today.coerceIn(timetable.termStart, timetable.termEnd)
        mutableIntStateOf(java.time.temporal.ChronoUnit.WEEKS.between(today.with(DayOfWeek.MONDAY), inTerm.with(DayOfWeek.MONDAY)).toInt())
    }
    val monday = today.with(DayOfWeek.MONDAY).plusWeeks(weekIndex.toLong())
    if (view == 0) RefreshCivilAlerts(actions.onRefreshAir)
    val inWeek = timetable.weekDays(monday)
    val upcoming = timetable.upcoming(now, shift, offset)
    val large = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.3f
    val day = if (view == 0) today else monday
    val weekLabel = if (timetable.inTerm(today)) timetable.week(today, shift).word() + " week" else null
    PageScaffold("Classes", onBack = null, scroll = false,
        subtitle = if (view == 1) null else listOfNotNull(today.format(shortDayFormat), weekLabel.takeUnless { large }).joinToString(" · "),
        modifier = modifier.periodSwipe(view, 1) { view = it }, bottomBar = bottomBar, actions = {
        HeaderAction(Glyph.SHARE, "Share as a picture", {
            actions.schedule.onShareImage(if (view == 0) classesCard(timetable, listOf(today), shift, offset, "Classes today")
                else classesCard(timetable, inWeek.filter(timetable::inTerm).ifEmpty { inWeek }, shift, offset, if (weekIndex == 0) "Classes this week" else "Weekly timetable"))
        })
        HeaderAction(Glyph.EDIT, "Timetable settings", onTimetable)
    }) {
        ConnectedChoice(listOf("Today", "Week"), view, { view = it }, Modifier.fillMaxWidth())
        SchedulePanel(view, day) { shown ->
            val local = state.air?.home(settings?.raion ?: ua.olex.alerts.data.DEFAULT_RAION)
            if (shown == 0 && local == AirAlertState.ACTIVE) {
                val tone = state.homeTone(local)
                val area = if (state.air.states[HOME_OBLAST] == AirAlertState.ACTIVE) "Whole oblast"
                    else if (state.air.activeRaions == null) "District unknown" else "Your raion"
                val checked = state.air.checkedAt.checkedAt(now)
                if (tone != null) {
                    HomeStatus("Air alert", "$area · Checked $checked", Glyph.WARNING, tone.paper, tone.ink, tone.accent)
                } else {
                    val colors = MaterialTheme.colorScheme
                    HomeStatus("Alert status unavailable", "Last report at $checked · Air alert",
                        Glyph.HISTORY, colors.surfaceContainerHigh, colors.onSurface, colors.onSurfaceVariant)
                }
            }
            val queue = settings?.queue
            val noteOf: (ClassSlot) -> String? = { slot -> powerNoteFor(state.schedule, queue, slot) }
            if (shown == 0 && today > timetable.termEnd) {
                EmptyState(Glyph.SCHEDULE, "The term is over", "It ended on ${timetable.termEnd.format(shortDate)}. Import the next one.", action = "Timetable settings", onAction = onTimetable)
            } else if (shown == 0) {
                NextClass(timetable, upcoming, now, shift, offset, noteOf)
                Today(timetable, today, now, shift, offset, upcoming, noteOf)
            } else Week(timetable, monday, today, now, shift, offset, weekIndex, { weekIndex = it }, noteOf)
            FamilyGroup("University", listOf(
                { p -> FamilyRow(p, "Grade journal", null, leading = { ua.olex.family.EntryIcon(Glyph.MENU_BOOK) }, onClick = onJournal) },
                { p -> FamilyRow(p, "Moodle", "msn.khmnu.edu.ua", leading = { ua.olex.family.EntryIcon(Glyph.OPEN_IN_NEW) },
                    onClick = { actions.schedule.onOpenUrl("https://msn.khmnu.edu.ua/") }) },
            ))
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun NextClass(timetable: Timetable, slot: ClassSlot?, now: Instant, shift: Boolean, offset: Int, note: (ClassSlot) -> String?) {
    val cs = MaterialTheme.colorScheme
    val paper = ua.olex.family.Surfaces.card
    val ink = cs.onSurface
    val large = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.3f
    val live = slot != null && now in slot
    val follows = slot?.date?.takeIf { it.dayOfWeek == DayOfWeek.FRIDAY }?.let { timetable.fridayRepeats(it, offset) }
    val today = now.atZone(outageZone).toLocalDate()
    if (slot == null) {
        val (title, detail) = when {
            today < timetable.termStart -> "The term hasn’t started" to "Classes start on ${timetable.termStart.format(shortDate)}."
            today.plusDays(20) < timetable.termEnd -> "No upcoming classes" to "Nothing scheduled in the next three weeks."
            else -> "No more classes this term" to "The term ends on ${timetable.termEnd.format(shortDate)}."
        }
        EmptyState(Glyph.SCHEDULE, title, detail)
        return
    }
    val kind = slot.lesson.kind.label
    val lede = if (live) "In progress · $kind" else "Next ${kind.lowercase(Locale.ENGLISH)}"
    val headline = slot.lesson.displaySubject
    val press = remember { MutableInteractionSource() }
    val haptics = ua.olex.family.rememberHaptics()
    val room = slot.place().replaceFirstChar { it.uppercase() }
    val teacher = slot.teacherLabel().takeIf { it.isNotBlank() }
    val extra = listOfNotNull(teacher,
        if (large || slot.date != today) timetable.week(slot.date, shift).word() + " week" else null,
        follows?.let { "Friday as ${DayOfWeek.of(it).word()}" }).joinToString(" · ")
    var open by rememberSaveable(slot.start, slot.lesson.displaySubject) { androidx.compose.runtime.mutableStateOf(false) }
    val expand = if (extra.isBlank()) Modifier else Modifier
        .clip(RoundedCornerShape(ua.olex.family.UiTokens.outerCorner))
        .rowFeedback(press)
        .clickable(
            interactionSource = press, indication = null,
            onClickLabel = if (open) "Hide class details" else "Show class details"
        ) { haptics.tick(); open = !open }
        .semantics { stateDescription = if (open) "Expanded" else "Collapsed" }
    // Use the card's coordinates for both the tap and the wave, including as details grow.
    ua.olex.family.HeroCard(modifier = expand, container = paper) {
        val timing = when {
            live -> "${Duration.between(now, slot.end).compactClock()} left"
            slot.date == today && Duration.between(now, slot.start) < Duration.ofMinutes(90) ->
                "In ${Duration.between(now, slot.start).compactClock()}"
            slot.date == today -> null
            slot.date == today.plusDays(1) -> "Tomorrow"
            else -> slot.date.format(shortDayFormat)
        }
        val type = MaterialTheme.typography
        androidx.compose.foundation.layout.FlowRow(
            Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(lede, Modifier.padding(end = 12.dp), style = type.titleMedium, color = cs.primary)
            if (timing != null) Text(timing, style = type.titleMedium, color = cs.primary)
        }
        ScheduleRange(slot.start.clock(), slot.end.clock(), ink)
        if (live) {
            val done = Duration.between(slot.start, now).toMillis().toFloat() / Duration.between(slot.start, slot.end).toMillis()
            LinearWavyProgressIndicator(progress = { done.coerceIn(0f, 1f) }, color = cs.primary,
                waveSpeed = 0.dp, modifier = Modifier.fillMaxWidth())
        }
        Column(Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(room, Modifier.weight(1f), style = type.titleMedium, color = cs.primary)
                if (extra.isNotBlank()) ua.olex.family.DisclosureArrow(open)
            }
            Text(headline, Modifier.padding(top = 4.dp), style = type.bodyLarge, color = ink)
            FamilyDisclosure(open && extra.isNotBlank()) {
                Text(extra, Modifier.padding(top = 8.dp), style = type.bodyMedium, color = cs.onSurfaceVariant)
            }
        }
        note(slot)?.let {
            androidx.compose.material3.HorizontalDivider(Modifier.padding(vertical = 4.dp), color = cs.outlineVariant)
            Text(it, style = type.bodyMedium, color = cs.onSurfaceVariant)
        }
    }
}

/** One row per class: the start and end time in a narrow column, then the subject and its details. */
@Composable
private fun slotRows(slots: List<ClassSlot>, now: Instant?, note: (ClassSlot) -> String? = { null }): List<@Composable (RowPlace) -> Unit> = slots.map { slot ->
    { place ->
        val noPower = note(slot)
        // A big system font leaves no room for a time column beside the subject: the times lead the details instead.
        val large = stackedAgenda()
        val start = slot.start.clock()
        val end = slot.end.clock()
        FamilyRow(place, if (large) "$start to $end" else slot.lesson.displaySubject, listOfNotNull(slot.lesson.displaySubject.takeIf { large }, listOf(slot.lesson.kind.label, slot.place().replace("room ", "room\u00a0"), slot.teacherLabel()).filter(String::isNotBlank).joinToString(" · "), noPower).joinToString("\n"),
            enabled = now == null || slot.end > now, highlighted = now != null && now in slot,
            leading = if (large) null else ({
                AgendaTime(start, end)
            }))
    }
}

@Composable
private fun Today(timetable: Timetable, today: LocalDate, now: Instant, shift: Boolean, offset: Int, upcoming: ClassSlot?, note: (ClassSlot) -> String?) {
    val todays = timetable.slots(today, shift, offset)
    val past = todays.filter { it.end <= now }
    if (todays.isEmpty() && upcoming != null && timetable.inTerm(today)) FamilyRow(RowPlace.Alone, "No classes today", null)
    if (upcoming != null) {
        val day = upcoming.date
        val later = timetable.slots(day, shift, offset).filter { it.end > now }.drop(1)
        if (later.isNotEmpty()) {
            val label = when (day) {
                today -> "Later today"
                today.plusDays(1) -> "Later tomorrow"
                else -> "Later on ${day.format(shortDate)}"
            }
            FamilyGroup(label, slotRows(later, now, note))
        }
    }
    if (past.isNotEmpty()) EarlierToday(today, slotRows(past, now, note))
}

@Composable
internal fun EarlierToday(date: LocalDate, rows: List<@Composable (RowPlace) -> Unit>) {
    val haptics = ua.olex.family.rememberHaptics()
    var open by rememberSaveable(date) { androidx.compose.runtime.mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        FamilyRow(RowPlace(true, !open), "Earlier today", null, modifier = Modifier.semantics {
            stateDescription = if (open) "Expanded" else "Collapsed"
        }, trailing = { ua.olex.family.DisclosureArrow(open) }) { haptics.tick(); open = !open }
        FamilyDisclosure(open) {
            val gap = ua.olex.family.UiTokens.rowGap
            Column(Modifier.padding(top = gap), verticalArrangement = Arrangement.spacedBy(gap)) {
                rows.forEachIndexed { index, row -> row(RowPlace(false, index == rows.lastIndex)) }
            }
        }
    }
}

@Composable
private fun Week(timetable: Timetable, monday: LocalDate, today: LocalDate, now: Instant, shift: Boolean, offset: Int, weekIndex: Int, onWeek: (Int) -> Unit, note: (ClassSlot) -> String?) {
    val first = timetable.termStart.with(DayOfWeek.MONDAY)
    val last = timetable.termEnd.with(DayOfWeek.MONDAY)
    val friday = monday.plusDays(4)
    val range = if (monday.month == friday.month) "${monday.dayOfMonth}–${friday.format(shortDate)}"
        else "${monday.format(shortDate)} – ${friday.format(shortDate)}"
    val haptics = ua.olex.family.rememberHaptics()
    val canBack = monday > first
    val canForward = monday < last
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        FilledTonalIconButton(onClick = { haptics.tick(); onWeek(weekIndex - 1) }, enabled = canBack, shapes = IconButtonDefaults.shapes(),
            modifier = Modifier.size(48.dp).semantics { contentDescription = "Previous week" }) { Symbol(Glyph.CHEVRON_LEFT) }
        ua.olex.family.ChoiceContent(weekIndex, Modifier.weight(1f).clipToBounds(), gap = 0.dp) {
            val center = androidx.compose.ui.text.style.TextAlign.Center
            Text(range, Modifier.fillMaxWidth(), textAlign = center,
                style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"))
            Text(timetable.week(monday, shift).word(), Modifier.fillMaxWidth(), textAlign = center,
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        FilledTonalIconButton(onClick = { haptics.tick(); onWeek(weekIndex + 1) }, enabled = canForward, shapes = IconButtonDefaults.shapes(),
            modifier = Modifier.size(48.dp).semantics { contentDescription = "Next week" }) { Symbol(Glyph.CHEVRON_RIGHT) }
    }
    ua.olex.family.ChoiceContent(weekIndex) {
        timetable.weekDays(monday).forEach { date ->
            val slots = timetable.slots(date, shift, offset)
            val follows = if (date.dayOfWeek == DayOfWeek.FRIDAY) timetable.fridayRepeats(date, offset)?.let { ". Follows ${DayOfWeek.of(it).word()}" }.orEmpty() else ""
            val title = buildString { append(date.dayOfWeek.word()).append(", ").append(date.format(shortDate)); if (date == today) append(" (today)"); append(follows) }
            if (slots.isEmpty()) FamilyGroup(title, listOf { p -> FamilyRow(p, if (timetable.inTerm(date)) "No classes" else "Outside the term", null, enabled = false) })
            else FamilyGroup(title, slotRows(slots, if (date == today) now else if (date < today) Instant.MAX else null, note))
        }
    }
}
