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
