package ua.olex.alerts

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.luminance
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
import ua.olex.family.UiTokens
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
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
        slot.date == today && Duration.between(now, slot.start) < Duration.ofMinutes(90) -> "in ${Duration.between(now, slot.start).toMinutes().coerceAtLeast(1)} min"
        slot.date == today -> "today at $at"
        slot.date == today.plusDays(1) -> "tomorrow at $at"
        else -> "${slot.date.dayOfWeek.word()}, ${slot.date.format(shortDate)} at $at"
    }
}

/** A day's classes as a picture-ready block; Friday says which weekday it follows. */
private fun dayBlock(timetable: Timetable, date: LocalDate, shift: Boolean, offset: Int, label: String): ShareCard.Classes.Day {
    val slots = timetable.slots(date, shift, offset)
    val follows = if (date.dayOfWeek == DayOfWeek.FRIDAY) timetable.fridayRepeats(date, offset)?.let { "Follows ${DayOfWeek.of(it).word()}" } else null
    return ShareCard.Classes.Day("$label, ${date.format(shortDate)}", follows ?: if (slots.isEmpty()) "No classes" else null,
        slots.map { ShareCard.Classes.Row(timeFormat.format(it.start.atZone(outageZone)), it.lesson.subject, "${it.lesson.kind.label}, ${it.place()}, ${it.lesson.teacher}".trimEnd(',', ' ')) })
}

internal fun classesCard(timetable: Timetable, dates: List<LocalDate>, shift: Boolean, offset: Int, title: String): ShareCard.Classes {
    val first = dates.first()
    val subtitle = (if (dates.size == 1) "${first.dayOfWeek.word()}, ${first.format(shortDate)}"
        else "${first.format(shortDate)} to ${dates.last().format(shortDate)}") +
        ", ${timetable.week(first, shift).word().lowercase()} week" + if (timetable.group.isEmpty()) "" else ", group ${timetable.group}"
    return ShareCard.Classes(title, subtitle, dates.map { dayBlock(timetable, it, shift, offset, it.dayOfWeek.word()) })
}

@Composable
internal fun ClassesScreen(state: AppState, actions: AppActions, bottomBar: @Composable () -> Unit, onTimetable: () -> Unit, modifier: Modifier = Modifier) {
    val settings = state.schedule.settings
    val timetable = state.timetable
    val shift = settings?.weekShift == true
    val offset = settings?.fridayOffset ?: 0
    val now = state.schedule.now
    val today = now.atZone(outageZone).toLocalDate()
    var view by rememberSaveable { mutableIntStateOf(0) }
    var weekIndex by rememberSaveable { mutableIntStateOf(0) }
    val monday = today.with(DayOfWeek.MONDAY).plusWeeks(weekIndex.toLong())
    val inWeek = timetable.weekDays(monday)
    PageScaffold("Classes", onBack = null, modifier = modifier.swipeSwitch(onNext = if (view == 0) ({ view = 1 }) else null, onPrevious = if (view == 1) ({ view = 0 }) else null), bottomBar = bottomBar, actions = {
        HeaderAction(Glyph.SHARE, "Share as a picture", {
            actions.schedule.onShareImage(if (view == 0) classesCard(timetable, listOf(today), shift, offset, "Classes today")
                else classesCard(timetable, inWeek.filter(timetable::inTerm).ifEmpty { inWeek }, shift, offset, "Classes this week"))
        })
        // The two sites of the university live behind one button: they are rarely needed and no longer take a row of their own.
        var links by remember { mutableStateOf(false) }
        Box {
            HeaderAction(Glyph.LINK, "University sites", { links = true })
            androidx.compose.material3.DropdownMenu(expanded = links, onDismissRequest = { links = false }) {
                for ((name, url) in listOf("Timetable site" to "https://isu1.khmnu.edu.ua/isu/", "Student portal" to "https://msn.khmnu.edu.ua/")) {
                    androidx.compose.material3.DropdownMenuItem(text = { Text(name) }, leadingIcon = { Symbol(Glyph.OPEN_IN_NEW, size = 20.dp) }, onClick = { links = false; actions.schedule.onOpenUrl(url) })
                }
            }
        }
        HeaderAction(Glyph.SETTINGS, "Timetable settings", onTimetable)
    }) {
        if (today > timetable.termEnd && view == 0) {
            EmptyState(Glyph.SCHEDULE, "The term is over", "It ended on ${timetable.termEnd.format(shortDate)}. Import the next one.", action = "Timetable settings", onAction = onTimetable)
            return@PageScaffold
        }
        val alert = state.home == AirAlertState.ACTIVE
        val queue = settings?.queue
        val noteOf: (ClassSlot) -> String? = { slot -> powerNoteFor(state.schedule, queue, slot) }
        // The choice stays put at the top; the next class belongs to Today, the week has its own heading and needs the room.
        ConnectedChoice(listOf("Today", "Week"), view, { view = it }, Modifier.fillMaxWidth())
        ua.olex.family.ChoiceContent(view) { shown ->
            if (shown == 0) NextClass(timetable, timetable.upcoming(now, shift, offset), now, timetable.week(today, shift), alert, offset, noteOf)
            if (shown == 0) Today(timetable, today, now, shift, offset, noteOf) else Week(timetable, monday, today, now, shift, offset, weekIndex, { weekIndex = it }, noteOf)
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun NextClass(timetable: Timetable, slot: ClassSlot?, now: Instant, week: WeekKind, alert: Boolean, offset: Int, note: (ClassSlot) -> String?) {
    val cs = MaterialTheme.colorScheme
    // The week is told by the hue (numerator primary, denominator tertiary). At night the container goes deeper, and the text is pushed to 7:1 on it.
    val dark = cs.surface.luminance() < 0.5f
    val basePaper = if (week == WeekKind.NUMERATOR) cs.primaryContainer else cs.tertiaryContainer
    val groundTarget = when {
        dark -> androidx.compose.ui.graphics.lerp(basePaper, androidx.compose.ui.graphics.Color.Black, 0.4f)
        basePaper.luminance() < 0.3f -> androidx.compose.ui.graphics.lerp(basePaper, androidx.compose.ui.graphics.Color.Black, 0.3f)
        else -> basePaper
    }
    val inkTarget = (if (week == WeekKind.NUMERATOR) cs.onPrimaryContainer else cs.onTertiaryContainer).withContrast(groundTarget, 7f)
    val paper by animateColorAsState(groundTarget, label = "Week paper")
    val ink by animateColorAsState(inkTarget, label = "Week ink")
    val live = slot != null && now in slot
    val follows = slot?.date?.takeIf { it.dayOfWeek == DayOfWeek.FRIDAY }?.let { timetable.fridayRepeats(it, offset) }
    val lede = (if (live) "Now" else "Next") + (follows?.let { ". Friday as ${DayOfWeek.of(it).word()}" } ?: "")
    val headline = slot?.lesson?.subject ?: "No more classes this term"
    val words = slot?.let { "${it.lesson.kind.label}, ${it.place()}, ${it.lesson.teacher}" }
    Surface(color = paper, contentColor = ink, shape = RoundedCornerShape(UiTokens.outerCorner),
        modifier = Modifier.fillMaxWidth().semantics(mergeDescendants = true) {
            contentDescription = listOfNotNull(lede, headline, words, slot?.let { classWhen(it, now) }).joinToString(". ")
        }) {
        Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(lede, style = MaterialTheme.typography.labelLarge)
            Text(headline, style = MaterialTheme.typography.titleLarge)
            if (slot != null) {
                Text(words!!, style = MaterialTheme.typography.bodyMedium)
                Text(classWhen(slot, now), style = MaterialTheme.typography.titleMedium)
                if (live) {
                    val done = Duration.between(slot.start, now).toMillis().toFloat() / Duration.between(slot.start, slot.end).toMillis()
                    LinearWavyProgressIndicator(progress = { done.coerceIn(0f, 1f) }, color = ink, trackColor = ink.copy(alpha = 0.22f),
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                }
                if (alert && slot.date == now.atZone(outageZone).toLocalDate()) {
                    Text("Air alert in the oblast now", style = MaterialTheme.typography.titleSmall, color = cs.error)
                }
                note(slot)?.let { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Symbol(Glyph.POWER_SETTINGS_NEW, size = 20.dp, color = ink, bold = true)
                    Text(it, style = MaterialTheme.typography.titleSmall)
                } }
            }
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
        FamilyRow(place, slot.lesson.subject, listOfNotNull(times.takeIf { large }, "${slot.lesson.kind.label}, ${slot.place()}, ${slot.lesson.teacher}".trimEnd(',', ' '), noPower).joinToString("\n"),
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
private fun Today(timetable: Timetable, today: LocalDate, now: Instant, shift: Boolean, offset: Int, note: (ClassSlot) -> String?) {
    val todays = timetable.slots(today, shift, offset)
    val rest = todays.filter { it.end > now }
    GroupTitle(buildString {
        append("Today, ").append(today.format(shortDate))
        if (today.dayOfWeek == DayOfWeek.FRIDAY) timetable.fridayRepeats(today, offset)?.let { append(". Follows ").append(DayOfWeek.of(it).word()) }
    })
    if (todays.isEmpty()) FamilyRow(RowPlace.Alone, "No classes today", if (timetable.inTerm(today)) "A free day" else "Outside the term")
    else FamilyGroup(null, slotRows(todays, now, note))
    if (rest.isEmpty()) {
        // Nothing left today: show the next day with classes so the answer to "what is tomorrow" is here.
        val next = (1L..14L).map { today.plusDays(it) }.firstOrNull { timetable.slots(it, shift, offset).isNotEmpty() }
        if (next != null) {
            GroupTitle(if (next == today.plusDays(1)) "Tomorrow, ${next.format(shortDate)}" else "${next.dayOfWeek.word()}, ${next.format(shortDate)}")
            FamilyGroup(null, slotRows(timetable.slots(next, shift, offset), null, note))
        }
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
            modifier = Modifier.semantics { contentDescription = "Previous week" }) { Symbol(Glyph.CHEVRON_LEFT) }
        Column(Modifier.weight(1f)) {
            Text("${monday.format(shortDate)} to ${monday.plusDays(4).format(shortDate)}", style = MaterialTheme.typography.titleMedium)
            Text(timetable.week(monday, shift).word() + if (monday == here) ", this week" else if (monday == here.plusWeeks(1)) ", next week" else "",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        FilledTonalIconButton(onClick = { onWeek(weekIndex + 1) }, enabled = canForward, shapes = IconButtonDefaults.shapes(),
            modifier = Modifier.semantics { contentDescription = "Next week" }) { Symbol(Glyph.CHEVRON_RIGHT) }
    }
    timetable.weekDays(monday).forEach { date ->
        val slots = timetable.slots(date, shift, offset)
        val follows = if (date.dayOfWeek == DayOfWeek.FRIDAY) timetable.fridayRepeats(date, offset)?.let { ". Follows ${DayOfWeek.of(it).word()}" }.orEmpty() else ""
        val title = buildString { append(date.dayOfWeek.word()).append(", ").append(date.format(shortDate)); if (date == today) append(" (today)"); append(follows) }
        if (slots.isEmpty()) FamilyGroup(title, listOf { p -> FamilyRow(p, if (timetable.inTerm(date)) "No classes" else "Outside the term", null, enabled = false) })
        else FamilyGroup(title, slotRows(slots, if (date == today) now else if (date < today) Instant.MAX else null, note))
    }
}
