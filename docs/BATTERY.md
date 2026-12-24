# Battery cost of monitoring

Measured by `scripts/battery.sh` in the `battery` job of CI run 46534377677 (workflow_dispatch, commit 4bb16e9),
on the Android 15 x86_64 CI emulator. Each mode ran 30 minutes with the screen off, the device unplugged,
Doze disabled and batterystats reset before the run. The token was made up, so every air check got a 401
from alerts.in.ua: the same round trip as a real answer.

| Mode  | Air checks | Schedule checks | App CPU (user + kernel) | Partial wake locks                       |
|-------|-----------:|----------------:|------------------------:|------------------------------------------|
| Live  | 60         | 1               | 2.37 s + 1.32 s         | source-request: 6.2 s over 59 holds, max 266 ms |
| Saver | 2          | 2               | 1.64 s + 0.36 s         | WorkManager job: 7.0 s over 2 runs, max 4.0 s   |

Live also kept one foreground service running for the whole 30 minutes.

What this does not show:

- Milliamp hours. The emulator has no real power profile, so batterystats estimates are not reported.
- Radio cost. The emulator's per-app network counters stayed at 0 bytes sent, so they are not trustworthy here.
  On the phone the cellular radio tail after each check is the main cost of Live mode.
- Doze. It was disabled for the run. On the phone Saver jobs will be batched into maintenance windows.

The raw `dumpsys batterystats`, poll logs and service dumps are in the run's `alerts-battery` artifact.

## Measured on the phone

The emulator run above counts requests and wake locks, not milliamps. The app measures its own cost where it matters: while a monitoring mode runs it notes the battery charge counter, percent, mode, whether the phone is plugged in and whether the screen is on, every five minutes at most, and keeps two weeks of them (`BatteryLog`). Only stretches where the phone was unplugged with the screen off at both ends, with no change of mode, are counted, so a night on Live and a night on Saver can be compared on the same phone. The result is shown on Settings, Monitoring, once there are two hours of such time.

Live also checks every 45 seconds instead of 30 while nothing is happening near (no alert at home or in the eleven oblasts around, and the outlook model sees a quiet hour); any sign of activity brings back 30 seconds. The cost of a check is the radio, not the processor.

## Push carries the slow sources (2026-12-11)

What changed, and why it saves battery (the numbers below are request counts from the code, not measurements):

- The relay watches the outage schedule (hoe.com.ua) and Ukrenergo's channel every five minutes (`relay/src/main/kotlin/OutageWatch.kt`) and sends an `outage_refresh` push when either changes (`relay/civil_push.py`, `relay/outage_push.py`). The phone then reads that source itself.
- In Push mode the 15-minute check used to read the schedule pages (about 50 KB, plus the news page when a day was missing) on every run, 96 times a day, and Ukrenergo's page (about 95 KB) at most every 20 minutes. It now skips both while the relay's outage watch is healthy, FCM confirmed the topic and the schedule was read within three hours: about 8 reads a day plus one per actual change. The decision is `AlertPolling.outagesCovered`, tested in `PushCoverTest`.
- Live now listens to the same topic. While nothing is happening near (the condition that already gave 45 s), it checks every 2 minutes instead of 45 s when FCM confirmed the topic and the relay's heartbeat is healthy (read at most every ten minutes): a change arrives by push within seconds, and the poll is the safety net. That is 30 radio wakeups an hour instead of 80 for the calm hours. With an alert at home or near, 30 s as before. Smart interval off keeps 30 s always.
- A push that finds a source not answering retries (four times for alerts, twice for the schedule) instead of waiting for the next periodic check.

## What Push mode costs in the background (2026-12-23)

Measured by the `Background cost` workflow (`scripts/background_cost.py`, `scripts/source_sizes.py`), which runs main and a branch on the same Android 15 CI emulator: each check as the job Android runs, with tcpdump on the device. The emulator has no radio and no power profile, so there are no milliamp hours here, and nothing below was measured on the phone. The token is made up, so alerts.in.ua answers 401 without a body.

What wakes the phone (from the code): the 15-minute check, 96 a day; a `civil_refresh` push for each change of the alert area in the oblast (17 changes a day on average from 1 November to 23 December in the official raion data, counted, not measured on FCM); an `outage_refresh` push; and the outage and class alarms, a few a day. No wake lock of the app's own runs in Push mode, only the job's.

One 15-minute check, 32.7 KB on the network in all, the same in main and in the branch (run 51386727234):

| Source | Bytes a check | When |
|---|---:|---|
| Public feed | 5.1 KB | always |
| alerts.in.ua | 2.6 KB (401; a real list is larger) | with a token |
| Relay | 3.5 KB | always (heartbeat), and its schedule file while the outage watch is down |
| Schedule page | 21.4 KB | only while the relay's outage watch is down, or every third hour |

On that day the relay's `health.json` had no `outages` stamp (Relay client health failed on it at 15:12, 15:33 and 16:09 UTC; it was there on 22 December at 09:26), so every check read the schedule page itself: 1.6 to 1.8 s of each check. Deploying the relay with the parser of PR #10 ends that. The app has nothing to fix there: reading the page itself is the fallback it should have.

What changed:

| | Before | After | How known |
|---|---:|---:|---|
| One check, start to result | 4.12 s median (1.65 to 4.72) | 2.60 s median (2.22 to 3.77) | emulator, 12 checks each, order main, branch, branch, main |
| Written per battery reading | 61.8 KB | 2.2 KB on average | encoded size, unit test |
| Target file reads in the background after a home alert on the Now page | one every 30 s until Android freezes the app | 0 | unit test with a real window; how soon the phone freezes the app was not measured |

- The heartbeat is read beside the alerts. A relay that does not answer also no longer delays the alert reading by its timeout (6 s to connect, 8 s to read).
- The battery log keeps one note a day. The old single note stays readable until it is two weeks old.
- `RefreshOnScreen` stops with the screen. A plain effect does not: Compose pauses drawing in the background, not coroutines.

Left as it is, because each would trade reliability:

- The 15-minute interval. It is the safety net for a push that did not come. Every 30 minutes while the relay is healthy would halve the checks (96 to 48 a day), and an alert whose push was lost would show up to 30 minutes late instead of 15.
- A push whose change the phone's sources do not show yet keeps the phone awake up to two minutes (123 s measured, six readings). That is what finds an alert the feed shows late.
- Subscribing to the topic again each time the app is opened (one small request): it heals a lost subscription.

Seen outside the app's background work: `target_near` pushes from the relay wake the app, which ignores them; the open map reads the whole target file every 6 s (3.2 KB gzipped on a calm evening).

On the phone, with a computer and adb: `adb shell dumpsys batterystats --reset`, unplug it and use it as usual for a night, plug it in again and at once run `adb shell dumpsys batterystats --charged ua.olex.alerts > alerts-battery.txt`. The file holds the app's milliamp hours, jobs, wake locks and network for that night.
