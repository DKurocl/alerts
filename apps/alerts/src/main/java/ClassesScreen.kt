package ua.olex.alerts

import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.stateDescription
import ua.olex.family.familyExpand
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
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
        slots.map { ShareCard.Classes.Row(timeFormat.format(it.start.atZone(outageZone)), it.lesson.subject, it.lesson.kind.label) })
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
    val inWeek = timetable.weekDays(monday)
    PageScaffold("Classes", onBack = null, modifier = modifier.swipeSwitch(onNext = if (view == 0) ({ view = 1 }) else null, onPrevious = if (view == 1) ({ view = 0 }) else null), bottomBar = bottomBar, actions = {
        HeaderAction(Glyph.SHARE, "Share as a picture", {
            actions.schedule.onShareImage(if (view == 0) classesCard(timetable, listOf(today), shift, offset, "Classes today")
                else classesCard(timetable, inWeek.filter(timetable::inTerm).ifEmpty { inWeek }, shift, offset, if (weekIndex == 0) "Classes this week" else "Weekly timetable"))
        })
        HeaderAction(Glyph.EDIT, "Timetable settings", onTimetable)
    }) {
        ConnectedChoice(listOf("Today", "Week"), view, { view = it }, Modifier.fillMaxWidth())
        androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            ua.olex.family.FamilyButton("Grade journal", onJournal)
            ua.olex.family.FamilyButton("Moodle", { actions.schedule.onOpenUrl("https://msn.khmnu.edu.ua/") })
        }
        if (today > timetable.termEnd && view == 0) {
            EmptyState(Glyph.SCHEDULE, "The term is over", "It ended on ${timetable.termEnd.format(shortDate)}. Import the next one.", action = "Timetable settings", onAction = onTimetable)
            return@PageScaffold
        }
        val alert = !state.hasCachedAir && state.home == AirAlertState.ACTIVE
        val queue = settings?.queue
        val noteOf: (ClassSlot) -> String? = { slot -> powerNoteFor(state.schedule, queue, slot) }
        // The choice stays put at the top; the next class belongs to Today, the week has its own heading and needs the room.
        ua.olex.family.ChoiceContent(view) { shown ->
            if (shown == 0) {
                val upcoming = timetable.upcoming(now, shift, offset)
                NextClass(timetable, upcoming, now, timetable.week(upcoming?.date ?: today, shift), alert, offset, noteOf)
                Today(timetable, today, now, shift, offset, upcoming, noteOf)
            } else Week(timetable, monday, today, now, shift, offset, weekIndex, { weekIndex = it }, noteOf)
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun NextClass(timetable: Timetable, slot: ClassSlot?, now: Instant, week: WeekKind, alert: Boolean, offset: Int, note: (ClassSlot) -> String?) {
    val cs = MaterialTheme.colorScheme
    val dim = cs.surface.luminance() < 0.3f
    val paper = when {
        dim -> cs.surfaceContainerHigh
        week == WeekKind.NUMERATOR -> cs.primaryContainer
        else -> cs.tertiaryContainer
    }
    val ink = when {
        dim -> cs.onSurface
        week == WeekKind.NUMERATOR -> cs.onPrimaryContainer
        else -> cs.onTertiaryContainer
    }
    val live = slot != null && now in slot
    val follows = slot?.date?.takeIf { it.dayOfWeek == DayOfWeek.FRIDAY }?.let { timetable.fridayRepeats(it, offset) }
    val lede = (if (live) "In progress" else "Next class") + (follows?.let { ". Friday as ${DayOfWeek.of(it).word()}" } ?: "")
    val today = now.atZone(outageZone).toLocalDate()
    val headline = slot?.lesson?.subject ?: when {
        today < timetable.termStart -> "Term starts ${timetable.termStart.format(shortDate)}"
        today.plusDays(20) < timetable.termEnd -> "No classes in the next three weeks"
        else -> "No more classes this term"
    }
    val words = slot?.let { listOf(it.lesson.kind.label, it.lesson.teacher).filter(String::isNotBlank).joinToString(" · ") }
    ua.olex.family.HeroCard(container = paper) {
        if (slot != null) Text("$lede · ${week.word()} week", style = MaterialTheme.typography.labelLarge, color = ink)
        if (slot != null) {
            val range = "${slot.start.clock()} to ${slot.end.clock()}"
            val day = when (slot.date) {
                today -> ""
                today.plusDays(1) -> "Tomorrow · "
                else -> "${slot.date.format(shortDayFormat)} · "
            }
            Text(day + range, style = MaterialTheme.typography.headlineSmall, color = ink)
            val room = slot.place().replaceFirstChar { it.uppercase() }
            val timing = when {
                live -> "${Duration.between(now, slot.end).toMinutes().coerceAtLeast(1)} min left"
                slot.date == today && Duration.between(now, slot.start) < Duration.ofMinutes(90) ->
                    "In ${Duration.between(now, slot.start).toMinutes().coerceAtLeast(1)} min"
                else -> null
            }
            Text(listOfNotNull(room, timing).joinToString(" · "), style = MaterialTheme.typography.titleMedium, color = ink)
        }
        Text(headline, style = MaterialTheme.typography.titleMedium, color = ink)
        if (slot != null) {
            Text(words.orEmpty(), style = MaterialTheme.typography.bodyMedium, color = ink)
            if (live) {
                val done = Duration.between(slot.start, now).toMillis().toFloat() / Duration.between(slot.start, slot.end).toMillis()
                LinearWavyProgressIndicator(progress = { done.coerceIn(0f, 1f) }, color = ink,
                    modifier = Modifier.fillMaxWidth())
            }
            if (alert && slot.date == now.atZone(outageZone).toLocalDate()) {
                Text("Air alert in the oblast", style = MaterialTheme.typography.titleSmall, color = ink)
            }
            note(slot)?.let { Text(it, style = MaterialTheme.typography.titleSmall, color = ink) }
        }
    }
}

/** One row per class: the start and end time in a narrow column, then the subject and its details. */
@Composable
private fun slotRows(slots: List<ClassSlot>, now: Instant?, note: (ClassSlot) -> String? = { null }): List<@Composable (RowPlace) -> Unit> = slots.map { slot ->
    { place ->
        val noPower = note(slot)
        // A big system font leaves no room for a time column beside the subject: the times lead the details instead.
        val large = androidx.compose.ui.platform.LocalDensity.current.fontScale > 1.3f
        val times = timeFormat.format(slot.start.atZone(outageZone)) + " to " + timeFormat.format(slot.end.atZone(outageZone))
        FamilyRow(place, slot.lesson.subject, listOfNotNull(times.takeIf { large }, listOf(slot.lesson.kind.label, slot.place(), slot.lesson.teacher).filter(String::isNotBlank).joinToString(" · "), noPower).joinToString("\n"),
            enabled = now == null || slot.end > now, highlighted = now != null && now in slot,
            leading = if (large) null else ({
                // The times never wrap: the column grows with the system font instead.
                Column(Modifier.widthIn(min = 52.dp), horizontalAlignment = Alignment.Start) {
                    Text(timeFormat.format(slot.start.atZone(outageZone)), style = MaterialTheme.typography.titleSmall, maxLines = 1, softWrap = false)
                    Text(timeFormat.format(slot.end.atZone(outageZone)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false)
                }
            }))
    }
}

@Composable
private fun Today(timetable: Timetable, today: LocalDate, now: Instant, shift: Boolean, offset: Int, upcoming: ClassSlot?, note: (ClassSlot) -> String?) {
    val todays = timetable.slots(today, shift, offset)
    val past = todays.filter { it.end <= now }
    if (todays.isEmpty()) FamilyRow(RowPlace.Alone, "No classes today", if (timetable.inTerm(today)) null else "Outside the term")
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
    var open by rememberSaveable(date) { androidx.compose.runtime.mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().familyExpand()) {
        FamilyGroup(null, buildList {
            add { place ->
                FamilyRow(place, "Earlier today", null, modifier = Modifier.semantics {
                    stateDescription = if (open) "Expanded" else "Collapsed"
                }, trailing = { Symbol(Glyph.EXPAND_MORE, Modifier.rotate(if (open) 180f else 0f)) }) { open = !open }
            }
            if (open) addAll(rows)
        })
    }
}

@Composable
private fun Week(timetable: Timetable, monday: LocalDate, today: LocalDate, now: Instant, shift: Boolean, offset: Int, weekIndex: Int, onWeek: (Int) -> Unit, note: (ClassSlot) -> String?) {
    val first = timetable.termStart.with(DayOfWeek.MONDAY)
    val last = timetable.termEnd.with(DayOfWeek.MONDAY)
    val here = today.with(DayOfWeek.MONDAY)
    val canBack = monday > first
    val canForward = monday < last
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        FilledTonalIconButton(onClick = { onWeek(weekIndex - 1) }, enabled = canBack, shapes = IconButtonDefaults.shapes(),
            modifier = Modifier.size(48.dp).semantics { contentDescription = "Previous week" }) { Symbol(Glyph.CHEVRON_LEFT) }
        Column(Modifier.weight(1f)) {
            Text("${monday.format(shortDate)} to ${monday.plusDays(4).format(shortDate)}", style = MaterialTheme.typography.titleMedium)
            Text(timetable.week(monday, shift).word() + if (monday == here) ", this week" else if (monday == here.plusWeeks(1)) ", next week" else "",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        FilledTonalIconButton(onClick = { onWeek(weekIndex + 1) }, enabled = canForward, shapes = IconButtonDefaults.shapes(),
            modifier = Modifier.size(48.dp).semantics { contentDescription = "Next week" }) { Symbol(Glyph.CHEVRON_RIGHT) }
    }
    timetable.weekDays(monday).forEach { date ->
        val slots = timetable.slots(date, shift, offset)
        val follows = if (date.dayOfWeek == DayOfWeek.FRIDAY) timetable.fridayRepeats(date, offset)?.let { ". Follows ${DayOfWeek.of(it).word()}" }.orEmpty() else ""
        val title = buildString { append(date.dayOfWeek.word()).append(", ").append(date.format(shortDate)); if (date == today) append(" (today)"); append(follows) }
        if (slots.isEmpty()) FamilyGroup(title, listOf { p -> FamilyRow(p, if (timetable.inTerm(date)) "No classes" else "Outside the term", null, enabled = false) })
        else FamilyGroup(title, slotRows(slots, if (date == today) now else if (date < today) Instant.MAX else null, note))
    }
}
