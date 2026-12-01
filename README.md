# Alerts

A small, private Android app for one person in Khmelnytskyi: air raid alerts for Khmelnytska oblast, the power outage schedule from Khmelnytskoblenergo, and the owner's university timetable, on one screen.

It runs on the owner's Pixel and has no accounts, no analytics, no ads and no server of its own. Everything is fetched by the phone itself and kept on the phone.

<p>
  <img src="docs/screenshots/now-alert-light.png" width="200" alt="Now: air alert in Khmelnytska oblast">
  <img src="docs/screenshots/now-calm-dark.png" width="200" alt="Now: no alert, next class and power status, dark theme">
  <img src="docs/screenshots/map-light.png" width="200" alt="Map of Ukraine coloured by alert state">
</p>
<p>
  <img src="docs/screenshots/schedule-no-queue-light.png" width="200" alt="Outage schedule for all twelve subqueues">
  <img src="docs/screenshots/classes-light.png" width="200" alt="Classes: the next class with room and time">
  <img src="docs/screenshots/history-light.png" width="200" alt="Alert history for the last 30 days">
</p>

## What it does

- **Now.** The alert state of Khmelnytska oblast in large words and colour (never colour alone), how long it has lasted, when it was last checked, the next class and whether the power is on according to the schedule.
- **Notifications.** An alert start and the all clear, optionally on the alarm stream so they sound in silent mode. A notice when the data is out of date, instead of a calm screen that might be wrong. An Android 16 Live Update while an alert is on.
- **Map.** Every oblast coloured by its state, drawn from a bundled boundary file. No map tiles, no map SDK.
- **Power.** Today and tomorrow for all twelve subqueues at a glance, the owner's subqueue highlighted. Reminders 30 and 10 minutes before an outage, a charge reminder when the battery is low, and a notice when a schedule is published or changed.
- **Classes.** The group timetable with numerator and denominator weeks, the class now or next with its room, and a reminder 10 minutes before.
- **History.** Alerts in the oblast over the last 30 days: count, total time, longest, and the busiest hours.
- **Widget and Quick Settings tile** with the same state.

## How it uses the alerts.in.ua API

Alerts is a single-user client. It reads only what one phone needs and is careful with the shared API:

| Request | When | Why |
|---|---|---|
| `GET /v1/iot/active_air_raid_alerts_by_oblast.json` | Every 30 s in Live mode, every 15 min in Saver mode, or only while the app is open | The cheapest endpoint: one 27 character string for the whole country. |
| `GET /v1/regions/3/alerts/month_ago.json` | At most once an hour, only while the app is open | The 30 day history for Khmelnytska oblast. |

- The token is sent only in the `Authorization: Bearer` header, never in a URL, and is stored encrypted with the Android Keystore.
- `If-Modified-Since` with the last `Last-Modified` value, so an unchanged state costs no body.
- Air checks are never closer than 30 seconds apart, however often the user taps refresh. On HTTP 429 the app waits for `Retry-After` (30 s to 1 h) before trying again.
- An unreachable API, a 401 or an unknown code is shown as a problem, never as "no alert".

Without a token the app falls back to the public feed at ubilling.net.ua, which has no partial alerts and no history.

## Other sources

- **Outage schedule:** the public schedule page and the daily forecast posts of [Khmelnytskoblenergo](https://hoe.com.ua/page/pogodinni-vidkljuchennja), parsed from HTML, including the late updates added above the schedule. A manual schedule can be entered or pasted when the site is down.
- Every source has recorded sample responses in [`testdata/`](testdata) and parser tests against them, so a changed format fails the build instead of showing wrong data. Details in [docs/SOURCES.md](docs/SOURCES.md).

## Battery

Measured on the CI emulator over 30 minutes with the screen off ([docs/BATTERY.md](docs/BATTERY.md)):

| Mode | Air checks | App CPU | Wake locks |
|---|---:|---:|---|
| Live | 60 | 3.7 s | 6.2 s over 59 short holds |
| Saver | 2 | 2.0 s | 7.0 s over 2 jobs |

## Build

Kotlin, Jetpack Compose with Material 3 Expressive, Room, DataStore, WorkManager. Android 15 (API 35) and newer.

```
./gradlew :core:model:test :core:sources:test :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

GitHub Actions builds every push, runs the tests and lint, renders every screen in light, dark and large font, and signs the release APK. Releases are published as `alerts-v<N>` and installed with Obtainium.

The product spec is in [SPEC.md](SPEC.md).
