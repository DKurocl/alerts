# Alerts

A private Android app for one person in Khmelnytskyi: air raid alerts down to the raion, the power outage schedule, what Ukrenergo says about the grid, and the university timetable, on one screen.

The app keeps preferences and history on the owner's Pixel. It reads public sources and can use the owner's alerts.in.ua token. A relay supplies map replay, optional channel reports and push updates for configured builds.

The screenshots below are test renders with sample data.

<p>
  <img src="docs/screenshots/now.png" width="190" alt="Today’s district status and agenda">
  <img src="docs/screenshots/map.png" width="190" alt="Regional alerts and separate public reports">
  <img src="docs/screenshots/map-zoomed-dark.png" width="190" alt="Selected district and home, dark theme">
  <img src="docs/screenshots/history.png" width="190" alt="Regional summary and recent alerts">
</p>
<p>
  <img src="docs/screenshots/power.png" width="190" alt="Power schedule and upcoming outages">
  <img src="docs/screenshots/classes.png" width="190" alt="Classes">
  <img src="docs/screenshots/outlook.png" width="190" alt="How the outlook works and how well">
  <img src="docs/screenshots/reports.png" width="190" alt="Unverified reports in Map details">
</p>

## What it does

- **Now.** The home district comes first. Current and upcoming classes and power windows share one agenda. Active events appear together. Otherwise the first events starting at the same time share the top spot. Tapping a specific event opens the current day even if you were previously viewing the week or tomorrow. The time of a district alert comes from a fresh district record.

- **Alerts to the raion.** All 126 raions on a map you can zoom, coloured by the live state. An alert in your raion is the full alert; one in another raion of the oblast is a quiet notice. An unknown or unreachable source is shown as a problem, never as calm.
- **Map and reports.** Tap an area to see its status, then tap it again to clear the selection. Open Map details from the region count on the map or from the summary below it. Use Search to find a place. More options opens history, replay and sharing. The Reports switch lives in Map details. Optional reports show places mentioned in public posts. The map and replay keep them separate from civil alerts. The Android client ignores unverified report pushes. Only civil and schedule refresh requests can start a source check.
- **Outlook.** Whether the next hour looks quieter or busier than usual, and how long an alert in progress usually lasts. A small model trained on the official history and checked on days it never saw; its numbers, and its weak points, are in [docs/MODEL.md](docs/MODEL.md). It learns on the phone from what the phone observes.
- **Grid.** What Ukrenergo reports: schedules announced for tomorrow with how many queues, emergency outages or cuts naming the oblast, and a note after attacks, since schedules change in the hours that follow.
- **Power.** The first card shows a current or upcoming interval, its duration and the selected subqueue. Planned and possible outages are labelled separately. The strip follows the local day, including clock changes. Address lookup, manual editing, subqueue comparison and statistics are available here. A schedule describes the operator's plan and cannot confirm mains power. The subqueue chart compares only dates shared by the available schedules. The individual summary uses every recorded day in the selected period. If the selected period has no records, Show all reveals older schedules when available.
- **Classes.** Today and Week cover the group timetable, alternating weeks and rotating Fridays. The next class shows its time range, room and any overlap with your subqueue. Review the group, term and number of entries before importing a file or pasted timetable. Removing saved grades requires confirmation and pauses automatic semester imports. Refresh semester resumes updates and can restore removed subjects.
- **Share as a picture.** The map, the schedule or the timetable drawn to a picture, opened in the share sheet without replacing the clipboard.
- **History.** Browse recent alerts, then expand Statistics for duration and comparisons. Regional history uses an alerts.in.ua token. Local records cover only what the phone has observed.
- **Notifications and surfaces.** Air alert notices, optional alarm audio, Android Live Updates, widgets and a Quick Settings tile. Tapping a schedule notification opens its date if available. Class reminders open Classes. A blocked channel links to Android settings. Server push requires a Firebase-enabled build.

## Known limits

- **A place mention cannot confirm a flight.** A post can refer to an entire region or a destination. The map uses information pins only for specific place mentions. Aircraft reports are hidden nationwide, including in replay. Matching titles are grouped, so separate posts can appear as one row. Rows, channel totals and pins cannot establish how many objects exist. Follow official emergency instructions.
- **The outlook is a guide.** Ranked well on unseen days, but its percentages drifted: the busiest bins promised 25% to 40% and about 10% happened. Only two bands are shown. See [docs/MODEL.md](docs/MODEL.md).
- **Public sources can change or go away.** Check the timestamp and coverage before relying on a reading. An update failure or an incomplete response can leave the status unknown. Archived snapshots have gaps.
- **Test renders have limits.** The gallery covers light and dark themes, enlarged text and selected landscape cases. Actual notification delivery, battery use and launcher behaviour still require device checks.

## Sources

| What | From | Notes |
|---|---|---|
| Alerts by raion | [vadimklimenko.com/map](https://vadimklimenko.com/map) | Public regional feed with conditional reads |
| Alert details, backup and 30-day history | [alerts.in.ua API](https://devs.alerts.in.ua/) with the owner's token | A rate limit pauses requests to that provider independently of the public feed |
| Grid | Ukrenergo's public channel preview | read at most every 20 minutes |
| Optional reports | Relay and public Air Force channel preview | Refresh while the live map is visible with reports enabled and a recent civil reading. Replay uses a separate archive. |
| Outage schedule | [Khmelnytskoblenergo](https://hoe.com.ua/page/pogodinni-vidkljuchennja) | parsed from HTML, including late updates added above the schedule |
| Boundaries and places | OCHA COD-AB Ukraine, CC BY-IGO | simplified to about half a kilometre |
| History for the outlook | [Vadimkin's dataset](https://github.com/Vadimkin/ukrainian-air-raid-sirens-dataset) | used at build time only |

Parser tests use recorded responses in [testdata](testdata). They can catch regressions in supported formats. They cannot establish that a live service still uses those formats or that a publication is accurate. See [docs/SOURCES.md](docs/SOURCES.md).

## Battery

Live checks every 30 seconds, or every 45 while it is calm and nothing is happening near (the outlook model decides). The cost is the radio, not the processor, so the interval decides it. The app measures its own cost on the phone: it notes the battery every few minutes while a mode runs and counts only unplugged time with the screen off, so Live and Saver can be compared after a few nights. The emulator run in [docs/BATTERY.md](docs/BATTERY.md) counts requests and wake locks, not milliamps.

## Build

Kotlin, Jetpack Compose with Material 3 Expressive, Room, DataStore, WorkManager. Android 15 (API 35) and newer.

```
./gradlew :core:model:test :core:sources:test :core:data:testDebugUnitTest :family:testDebugUnitTest :app:testDebugUnitTest :app:lintRelease :app:assembleRelease -Pheavy=true
```

[GitHub Actions](.github/workflows/release.yml) verifies pull requests and main builds. Owner signing runs on main with the configured secrets. Publishing an `alerts-v<N>` release requires the manual workflow and the release checks. See [SPEC.md](SPEC.md) for the product spec.
