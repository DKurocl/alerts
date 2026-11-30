# Alerts: build plan

Build in this order. Do not start a milestone until the previous one's checks pass in CI. Each
milestone ends with a commit; the release happens once, at M7. What the app is: [SPEC.md](SPEC.md).

## Architecture

| Module | Kind | Holds |
|---|---|---|
| `:core:model` | pure Kotlin (JVM) | alert states, schedule intervals and queue maths, reminder planning, manual schedule text parser |
| `:core:sources` | pure Kotlin (JVM, OkHttp) | one interface per data type, alerts.in.ua, ukrainealarm, hoe.com.ua clients and parsers |
| `:core:data` | Android library | Room cache, DataStore settings, encrypted token |
| `:app` | application | Compose UI, poller service, workers, alarms, notifications, tile, widget, map |

Rules: nothing outside `:core:sources` knows a URL or a response format; every parser has fixtures.

## M0. Scaffold and delivery

- Copy the pixel-apk skill from DKurocl/pixel-apk into `.agents/skills/pixel-apk/`, scaffold with
  `new_app.py`, package `ua.olex.alerts`, modules above, owner's pins.
- The scaffold already contains the `:family` kit; do not copy parts from other apps.
- CI: build, tests, lint, R8 release, owner-key signing and certificate check, publish `alerts-v<versionCode>`.
- Done when: CI publishes a signed APK of an empty family-style screen.

## M1. Sources research (no UI yet)

- Find and document in `docs/SOURCES.md`: the alerts.in.ua endpoints, limits and token process; the
  ukrainealarm fallback; how hoe.com.ua publishes schedules today (format, URL, update times,
  sub-queues) and whether "find your queue" can be called.
- Save real sample responses under `testdata/` (no tokens in them).
- Report to the owner in Ukrainian what is machine-readable and what is not, before M2. If the schedule
  is image-only, say so; the manual schedule becomes the primary path for outages.
- Done when: `docs/SOURCES.md` and fixtures are committed and the owner has the report.

## M2. Model and parsers

- Parsers for every fixture, schedule intervals across midnight, sub-queues, "possible" vs "planned",
  reminder planning (30 and 10 min, charge reminder), manual text parser for typical schedule posts.
- JVM tests from tables, including format-changed fixtures that must fail loudly.
- Done when: tests pass in under 2 seconds.

## M3. Data, poller and reminders

- Room cache, encrypted token, the three modes of SPEC 3: Live foreground service, Saver worker, Off.
- Exact alarms for outage reminders, rescheduled when the schedule changes, after reboot and after
  time zone changes.
- Robolectric tests: mode switches start and stop the right component; alarms set for the right times.
- Done when: tests pass.

## M4. UI

- Now, Map (bundled boundaries with licence), Schedule with manual edit, History, Settings, every
  state of SPEC 6. Design gallery renders, light, dark, 200% font, reviewed by eye.
- Done when: renders exist from real composables and UI tests pass.

## M5. Tile, widget, notifications

- Tile, widget, alert and outage notification channels, alarm-stream opt-in.
- Done when: content builder tests pass and both render in the gallery.

## M6. Battery measurement

- On the emulator: `dumpsys batterystats` over 1 hour in Live and in Saver, wake lock count and time,
  network requests count. Record the numbers in the commit and show them in Settings next to the modes
  as "Measured on emulator", until the owner measures on the phone.
- Done when: the measurements are committed.

## M7. Polish and release

- Accessibility, baseline profile, cold start measured, lint clean, no TODO or placeholder text.
- Release `alerts-v<versionCode>`.
- Report in Ukrainian: Перевірено, Лише на папері, Не вдалося, with the M6 measurements and the M1
  source findings.
