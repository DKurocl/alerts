# Alerts

A private Android app for one person in Khmelnytskyi: air raid alerts down to the raion, the power outage schedule, what Ukrenergo says about the grid, and the university timetable, on one screen.

It runs on the owner's Pixel and has no accounts, no analytics, no ads and no server of its own. Everything is fetched by the phone itself and kept on the phone.

<p>
  <img src="docs/screenshots/now.png" width="190" alt="Now: next hour, grid, class, power">
  <img src="docs/screenshots/map.png" width="190" alt="Map of all 126 raions with alerts and targets">
  <img src="docs/screenshots/map-zoomed-dark.png" width="190" alt="Zoomed to the oblast, dark theme">
  <img src="docs/screenshots/history.png" width="190" alt="When alerts happen and power by day">
</p>
<p>
  <img src="docs/screenshots/power.png" width="190" alt="Power with the day in numbers">
  <img src="docs/screenshots/classes.png" width="190" alt="Classes">
  <img src="docs/screenshots/outlook.png" width="190" alt="How the outlook works and how well">
  <img src="docs/screenshots/threats.png" width="190" alt="One silhouette for each kind of target">
</p>

## What it does

- **Alerts to the raion.** All 126 raions on a map you can zoom, coloured by the live state. An alert in your raion is the full alert; one in another raion of the oblast is a quiet notice. An unknown or unreachable source is shown as a problem, never as calm.
- **Targets.** Drones, jet drones, missiles, guided bombs, aircraft and recon drones as their own silhouettes, turned to where they are heading, with a trail from where they came. Read from the Air Force's public channel and drawn only when a place or oblast in the post can be found. Approximate, labelled so, and never used for a notification.
- **Outlook.** Whether the next hour looks quieter or busier than usual, and how long an alert in progress usually lasts. A small model trained on the official history and checked on days it never saw; its numbers, and its weak points, are in [docs/MODEL.md](docs/MODEL.md). It learns on the phone from what the phone observes.
- **Grid.** What Ukrenergo reports: schedules announced for tomorrow with how many queues, emergency outages or cuts naming the oblast, and a note after attacks, since schedules change in the hours that follow.
- **Power.** Your subqueue first: whether the power is on, when the next outage is, the day as one bar and the times under it; three tiles (hours without power, the longest time with it, the busiest hour); the other eleven subqueues one tap away on the same bar. The subqueue is found from your address, the way the operator's own page does it, or picked from the list; a building with several subqueues asks which one is yours. Shared pictures follow the phone's Material 3 colours; reminders 30 and 10 minutes before an outage, a charge reminder, and a notice when a schedule is published or changes.
- **Classes.** The group timetable for today and for the whole week, numerator and denominator weeks, rotating Fridays, a reminder 10 minutes before, and an import for the next semester.
- **Share as a picture.** The map, the schedule or the timetable drawn to a picture, copied to the clipboard and opened in the share sheet in one tap.
- **History.** When alerts happen by weekday and hour, hours without power per day, and the 30 days of alerts with an alerts.in.ua token.
- **Notifications and surfaces.** Alert start and all clear, optionally on the alarm stream; an Android 16 Live Update while an alert is on; a notice when data is out of date; a widget and a Quick Settings tile.

## What it is, and what it is not

What Alerts puts in one place, for one person: alerts to the raion without an account, targets with a type and a heading, how long an alert usually lasts with the hit rate that estimate had on unseen days, the outage schedule with the day in numbers, what Ukrenergo says about the grid, the timetable, share as a picture, and the battery cost measured on the phone itself. No ads, accounts or analytics.

What other apps have that Alerts does not: push from a server (Alerts checks every 30 or 45 seconds instead), family circles, crowdsourced reports, a shelter map, an iPhone version. Alerts has no server by design, so it cannot do these.

I looked at the other air alert and outage apps once, on 2026-11-30, to decide what to build; this page does not claim anything about how they compare today.

## Known limits

- **Targets are text, not positions.** They come from short lines in a public channel and are placed only when a settlement or oblast in the line is found in a list of about 1,900 places. Misses and wrong matches happen. They never drive a notification.
- **The outlook is a guide.** Ranked well on unseen days, but its percentages drifted: the busiest bins promised 25% to 40% and about 10% happened. Only two bands are shown. See [docs/MODEL.md](docs/MODEL.md).
- **Public sources can change or go away.** The alert feed and the two channel previews are public pages that nobody promised to keep stable. Parsers fail loudly in tests when a format changes, and the app says "out of date" rather than showing calm. The alert feed asks anyone with questions to write to its author; this is one small request no faster than every 30 seconds.
- **Not checked on a phone for every screen.** Screens are rendered in tests, in light, dark and large font; the baseline profile run on an emulator in CI opens every tab. The battery figures appear only after the phone has measured itself for a few nights.

## Sources

| What | From | Notes |
|---|---|---|
| Alerts by raion | [vadimklimenko.com/map](https://vadimklimenko.com/map) | about 2 KB compressed, answers `If-Modified-Since`; the feed other alert apps build on |
| Alerts backup, 30 day history | alerts.in.ua API with the owner's token | the cheap country endpoint and a monthly history, never closer than 30 seconds apart; on HTTP 429 it waits for `Retry-After` |
| Grid | Ukrenergo's public channel preview | read at most every 20 minutes |
| Targets | the Air Force's public channel preview | read every 45 seconds, only while the map is open |
| Outage schedule | [Khmelnytskoblenergo](https://hoe.com.ua/page/pogodinni-vidkljuchennja) | parsed from HTML, including late updates added above the schedule |
| Boundaries and places | OCHA COD-AB Ukraine, CC BY-IGO | simplified to about half a kilometre |
| History for the outlook | [Vadimkin's dataset](https://github.com/Vadimkin/ukrainian-air-raid-sirens-dataset) | used at build time only |

Every source has recorded sample responses in [`testdata/`](testdata) and parser tests against them, so a changed format fails the build instead of showing wrong data. Details in [docs/SOURCES.md](docs/SOURCES.md). The channel previews are public web pages; nothing is sent about the reader.

## Battery

Live checks every 30 seconds, or every 45 while it is calm and nothing is happening near (the outlook model decides). The cost is the radio, not the processor, so the interval decides it. The app measures its own cost on the phone: it notes the battery every few minutes while a mode runs and counts only unplugged time with the screen off, so Live and Saver can be compared after a few nights. The emulator run in [docs/BATTERY.md](docs/BATTERY.md) counts requests and wake locks, not milliamps.

## Build

Kotlin, Jetpack Compose with Material 3 Expressive, Room, DataStore, WorkManager. Android 15 (API 35) and newer.

```
./gradlew :core:model:test :core:sources:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

GitHub Actions builds every push, runs the tests and lint, renders every screen in light, dark and large font, and signs the release APK. Releases are published as `alerts-v<N>` and installed with Obtainium. The map, the places and the model are generated by [`scripts/`](scripts); the product spec is in [SPEC.md](SPEC.md).
