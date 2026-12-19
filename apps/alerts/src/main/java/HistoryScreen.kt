package ua.olex.alerts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import ua.olex.alerts.data.SourceStatus
import ua.olex.alerts.model.AlertStats
import ua.olex.alerts.model.OutageKind
import ua.olex.alerts.model.mergeOutages
import ua.olex.family.EmptyState
import ua.olex.family.FamilyDisclosure
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.stateDescription
import ua.olex.family.FamilyGroup
import ua.olex.family.FamilyRow
import ua.olex.family.Glyph
import ua.olex.family.HeaderAction
import ua.olex.family.PageScaffold
import java.time.Duration

/** The last 30 days: alerts in the oblast (count, total, longest, each one) and the outages that were scheduled for the chosen subqueue. */
@Composable
internal fun HistoryScreen(state: AppState, history: ua.olex.alerts.data.AlertHistory?, onBack: () -> Unit, onOutlook: () -> Unit, onRetry: () -> Unit, modifier: Modifier = Modifier, onToken: (() -> Unit)? = null) {
    val now = state.schedule.now
    var month by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val period = if (month) 1 else 0
    val page = if (history == null) modifier else modifier.periodSwipe(period, 1) { month = it == 1 }
    PageScaffold("Alert history", onBack = onBack, modifier = page, scroll = history == null) {
        val patterns: @Composable () -> Unit = {
            state.outlook?.let {
                FamilyGroup(null, listOf { place -> FamilyRow(place, "Historical patterns", "Compare past alerts with observations on this phone", leading = { ua.olex.family.EntryIcon(Glyph.HISTORY) },
                    trailing = { ua.olex.family.EntryIcon(Glyph.CHEVRON_RIGHT) }, onClick = onOutlook) })
            }
        }
        val periods = history?.periods?.filter { it.oblastUid == HOME_OBLAST || it.locationUid == HOME_OBLAST }.orEmpty()
        if (history == null && state.schedule.settings?.hasToken == false) {
            EmptyState(Glyph.HISTORY, "No alerts recorded yet", "Alerts in your area will appear here as this phone records them.")
        } else if (history == null && state.historyStatus in setOf(SourceStatus.UNAVAILABLE, SourceStatus.UNAUTHORIZED, SourceStatus.RATE_LIMITED)) {
            when (state.historyStatus) {
                SourceStatus.UNAUTHORIZED -> EmptyState(Glyph.VPN_KEY, "History unavailable",
                    "The saved token was rejected.", action = if (onToken != null) "Check token" else null, onAction = onToken)
                SourceStatus.RATE_LIMITED -> EmptyState(Glyph.SCHEDULE, "History unavailable",
                    "History requests are paused. Try again later.")
                else -> EmptyState(Glyph.CLOUD_OFF, "History unavailable", "Check your connection and try again.",
                    action = "Retry", onAction = onRetry)
            }
        } else if (history == null) {
            EmptyState(Glyph.HISTORY, "Loading history", "Checking the last 30 days for your oblast.",
                modifier = Modifier.semantics {
                    progressBarRangeInfo = androidx.compose.ui.semantics.ProgressBarRangeInfo.Indeterminate
                })
        } else {
            // The same choice of period as the power statistics: the last week against the last month (all that is loaded).
            val days = if (month) 30L else 7L
            // An open interval in an hourly archive only establishes the state at the last check.
            val official = periods.firstOrNull()?.id?.startsWith("own-") != true
            val asOf = minOf(now, if (official) history.fetchedAt else state.air?.checkedAt ?: history.fetchedAt)
            val since = asOf.minus(Duration.ofDays(days))
            val visible = periods.filter { minOf(it.finishedAt ?: asOf, asOf) > maxOf(since, it.startedAt) }
            ua.olex.family.GroupTitle(if (official) "Khmelnytskyi oblast" else "Home alert record")
            ua.olex.family.ConnectedChoice(listOf("7 days", "30 days"), period, { month = it == 1 }, Modifier.fillMaxWidth())
            var expanded by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
            PeriodResults(period) {
                val stats = AlertStats.of(periods, asOf, days)
                val haptics = ua.olex.family.rememberHaptics()
                val credit = if (official) "Checked " + history.fetchedAt.checkedAt(now) else
                    "On this phone · Since " + periods.minOf { it.startedAt }.dayClock()
                if (visible.isNotEmpty()) ua.olex.family.HeroCard {
                    val ink = MaterialTheme.colorScheme.onPrimaryContainer
                    Text("${stats.count} ${if (stats.count == 1) "alert" else "alerts"} in the last $days days",
                        style = MaterialTheme.typography.titleMedium, color = ink)
                    Text(if (stats.total.isZero) "0 min" else stats.total.words(),
                        style = MaterialTheme.typography.headlineLarge, color = ink)
                    Text(credit, style = MaterialTheme.typography.bodyMedium, color = ink)
                } else Text(credit, style = MaterialTheme.typography.bodyMedium)
                if (state.historyStatus.civilReadFailed && official) {
                    FamilyRow(ua.olex.family.RowPlace.Alone, "Saved history", "Update unavailable · Retry",
                        leading = { ua.olex.family.EntryIcon(Glyph.REFRESH) }, onClick = onRetry)
                }
                if (visible.isEmpty()) EmptyState(Glyph.CHECK_CIRCLE, "No alerts recorded", "Last $days days")
                else {
                    HistoryRows("Recent alerts", visible.sortedByDescending { it.startedAt }) { place, p ->
                        val end = minOf(p.finishedAt ?: asOf, asOf)
                        val length = Duration.between(p.startedAt, end)
                        val inClass = classesDuring(state.timetable, state.schedule.settings?.weekShift == true, state.schedule.settings?.fridayOffset ?: 0, p.startedAt, end)
                        FamilyRow(place, p.startedAt.dayClock(),
                            listOfNotNull(if (p.finishedAt != end) "Active at ${asOf.checkedAt(now)} · ${length.words()}" else "${length.words()}, until ${end.clock()}",
                                inClass.takeIf { it.isNotEmpty() }?.let { if (it.size == 1) "During a class" else "During ${it.size} classes" }).joinToString("\n"))
                    }
                }
                if (visible.isNotEmpty()) {
                    var reveal by remember { mutableStateOf(false) }
                    val firstStats = remember { BringIntoViewRequester() }
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        FamilyGroup("Explore", listOf { p ->
                            FamilyRow(p, "Statistics", "Duration, comparison and time of day",
                                modifier = Modifier.semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" },
                                leading = { ua.olex.family.EntryIcon(Glyph.INSIGHTS) },
                                trailing = { ua.olex.family.DisclosureArrow(expanded) },
                                onClick = { haptics.tick(); expanded = !expanded; reveal = expanded })
                        })
                        FamilyDisclosure(expanded) {
                            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                val before = if (!month && official) AlertStats.of(periods, asOf.minus(Duration.ofDays(7)), 7) else null
                                StatsCard(stats, days, before, official, firstStats)
                                if (reveal) LaunchedEffect(firstStats) {
                                    try { firstStats.bringIntoView() } finally { reveal = false }
                                }
                                state.outlook?.let { AlertRhythm(it) }
                            }
                        }
                    }
                }
                patterns()
            }
        }
        if (history == null) patterns()
    }
}

@Composable
private fun StatsCard(stats: AlertStats, days: Long, before: AlertStats?, official: Boolean, firstStats: BringIntoViewRequester) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        fun durationLabel(time: Duration) = if (time.isZero) "0 min" else
            time.words().replace(" min", "\u00a0min").replace(" h", "\u00a0h")
        val share = stats.total.toMillis() * 100.0 / Duration.ofDays(days).toMillis()
        ua.olex.family.StatGrid(listOfNotNull(
            "Longest" to durationLabel(stats.longest),
            if (official) "Time under alert" to (if (share < 10) "%.1f%%" else "%.0f%%").format(java.util.Locale.ENGLISH, share) else null,
        ), modifier = Modifier.bringIntoViewRequester(firstStats))
        before?.let { b ->
            val change = stats.count - b.count
            Text("Previous 7 days · ${b.count} ${if (b.count == 1) "alert" else "alerts"} · ${if (b.count == 0) "0 min" else b.total.words()}. " +
                when { change > 0 -> "$change more in the last 7 days."; change < 0 -> "${-change} fewer in the last 7 days."; else -> "Unchanged." },
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (!official) Text("Add a token in Settings for 30 days of regional history.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (official && stats.count > 0) {
            Text("Time under alert by hour", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            HoursChart(stats.timeByHour)
        }

    }
}
