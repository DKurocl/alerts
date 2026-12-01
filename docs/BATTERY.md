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
