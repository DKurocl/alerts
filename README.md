# Alerts

District air alerts, planned power outages and university classes in Khmelnytskyi. Android 15 or later.

<p>
  <img src="docs/screenshots/now.png" width="190" alt="Today’s district status and agenda">
  <img src="docs/screenshots/map.png" width="190" alt="Regional alerts and separate public reports">
  <img src="docs/screenshots/power.png" width="190" alt="Power schedule and upcoming outages">
  <img src="docs/screenshots/classes.png" width="190" alt="Classes">
</p>

<details>
<summary>More screenshots · sample data</summary>

<p>
  <img src="docs/screenshots/map-zoomed-dark.png" width="190" alt="Selected district and home, dark theme">
  <img src="docs/screenshots/history.png" width="190" alt="Regional summary and recent alerts">
  <img src="docs/screenshots/outlook.png" width="190" alt="How the outlook works and how well">
  <img src="docs/screenshots/reports.png" width="190" alt="Unverified reports in Map details">
</p>

<p>
  <img src="docs/screenshots/brief.png" width="190" alt="Daily brief with two class overlaps and a revised schedule">
  <img src="docs/screenshots/ask.png" width="190" alt="Ask Alerts and sample questions">
  <img src="docs/screenshots/answer.png" width="190" alt="A charging window calculated from the timetable and outage plan">
  <img src="docs/screenshots/nano.png" width="190" alt="Optional on-device AI controls">
</p>

</details>

## Data

Follow official air alert signals. Public reports may be delayed or inaccurate. A power schedule shows planned outages and cannot confirm whether a building has power.

| What | From | Notes |
|---|---|---|
| Alerts by raion | [vadimklimenko.com/map](https://vadimklimenko.com/map) | Public regional feed with conditional reads |
| Alert details, backup and 30-day history | [alerts.in.ua API](https://devs.alerts.in.ua/) with the owner's token | A rate limit pauses requests to that provider independently of the public feed |
| Grid | Ukrenergo's public channel preview | read at most every 20 minutes |
| Area log | Alerts relay | District or regional observations from the public feed, including gaps |
| Air Force | [Public posts](https://t.me/kpszsu) | On demand. Tap a post to open its original. |
| Optional reports | [NEPTUN](https://neptun.in.ua/) via the relay | The Reports switch applies to the map and replay. Credited in Settings > About only, with NEPTUN's permission for personal, never distributed use (docs/SOURCES.md). |
| Outage schedule | [Khmelnytskoblenergo](https://hoe.com.ua/page/pogodinni-vidkljuchennja) | parsed from HTML, including late updates added above the schedule |
| Boundaries and places | OCHA COD-AB Ukraine, CC BY-IGO | simplified to about half a kilometre |
| History for the outlook | [Vadimkin's dataset](https://github.com/Vadimkin/ukrainian-air-raid-sirens-dataset) | used at build time only |

[Sources](docs/SOURCES.md) · [Outlook model](docs/MODEL.md) · [Timetable import](docs/TIMETABLE.md) · [Battery tests](docs/BATTERY.md)

## Privacy

Preferences and history stay on the device. Push delivery requires a Firebase-enabled build.
The optional [on-device model](docs/DAILY-BRIEF.md) is off by default and requires a separate download. The app does not save a question history. ML Kit runs only after the owner opts in. The brief supplies topic names and a time-of-day category. For an unfamiliar English question Ask Alerts may give its text to the on-device model. The app does not attach the user's location, tokens, grades, contacts or alert history. Google processes usage and performance metrics. See the [ML Kit GenAI terms](https://developers.google.com/ml-kit/genai-terms), [supported devices and limitations](https://developers.google.com/ml-kit/genai) and [Prompt API setup](https://developers.google.com/ml-kit/genai/prompt/android/get-started).

## Build

Kotlin, Jetpack Compose with Material 3 Expressive, Room, DataStore, WorkManager. Android 15 (API 35) and newer.

```sh
./gradlew :core:model:test :core:sources:test :core:data:testDebugUnitTest :family:testDebugUnitTest :app:testDebugUnitTest :app:lintRelease :app:assembleRelease -Pheavy=true
```

[GitHub Actions](.github/workflows/release.yml) checks pull requests and pushes to main. Publishing requires a manual workflow run.
