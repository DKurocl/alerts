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
- **Power.** All twelve subqueues for today and tomorrow, yours marked; the day in numbers (hours without power, the longest time with it, the busiest hour); reminders 30 and 10 minutes before an outage, a charge reminder, and a notice when a schedule is published or changes.
- **Classes.** The group timetable for today and for the whole week, numerator and denominator weeks, rotating Fridays, a reminder 10 minutes before, and an import for the next semester.
- **Share as a picture.** The map, the schedule or the timetable drawn to a picture, copied to the clipboard and opened in the share sheet in one tap.
- **History.** When alerts happen by weekday and hour, hours without power per day, and the 30 days of alerts with an alerts.in.ua token.
- **Notifications and surfaces.** Alert start and all clear, optionally on the alarm stream; an Android 16 Live Update while an alert is on; a notice when data is out of date; a widget and a Quick Settings tile.

## Compared with other apps

Checked against the public listings and builds of the air alert and outage apps most used in Ukraine on 2026-11-30, in general terms:

| | Typical air alert app | Typical outage app | Alerts |
|---|---|---|---|
| Alerts down to the raion, no account | usually behind an account or a key | | yes, from a public feed, with a key as backup |
| Targets with a type and a heading | some, with people moderating | | yes, read automatically and labelled as approximate |
| Says how long an alert usually lasts | rarely | | yes, with the hit rate it had on unseen days |
| Outage schedule with the day in numbers | | schedule only | schedule, longest time with power, busiest hour, week by week |
| What Ukrenergo says, before the schedule moves | | rarely | yes, and a notice when tomorrow's schedules are announced |
| Share as a picture | | some | map, schedule and timetable |
| Battery cost shown | no | no | measured on the phone itself, Live against Saver |
| Alerts, outages and classes in one place | | | yes |
| Ads, accounts, analytics | common | common | none |

What others have that Alerts does not: push from a server (so the check is not every 30 seconds), family circles, crowdsourced reports, a shelter map, an iPhone version. Alerts has no server by design.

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
