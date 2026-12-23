# How fast a push reaches the phone

Settings, Air alerts, Push speed (shown in Server push and Live). The page gives the usual and the slowest time from the relay's send to the notice, apart for screen on, screen off and deep sleep, and shares the whole log as a text file.

## The way of a push

| Stage | Where the time comes from | Clock |
|---|---|---|
| The relay reads a changed source | `detected` in the push | relay |
| The relay sends to FCM | `sent` in the push, taken just before the request | relay |
| FCM takes the message | `RemoteMessage.getSentTime()`, in the log as `accepted` | Google |
| The app receives it | the first line of `CivilPush.onMessageReceived` | phone |
| Its work starts, the feed is read | `work`, `read`, later reads `again` | phone's steady clock |
| The system takes the notice | `StatusBarNotification.getPostTime()`, in the log as `shown` | phone |

What is not in it: the seconds between the change at the source and the relay's reading (the relay asks each source every ten seconds), and the sound or the drawing on the screen after the system took the notice.

The log also says what the phone was doing: `screen`, `asleep` (deep Doze), `dozing` (light Doze), `saver`, `unrestricted` (battery optimization off for the app), `restricted`, `bucket` (App Standby: 5 exempted, 10 active, 20 working set, 30 frequent, 40 rare, 45 restricted), `net`, `charging`, and `up`, the ms since Android asked for the app's process: a small number means the push had to start the app. `asked` and `priority` are 1 for high and 2 for normal: a 2 after a 1 is FCM lowering the app's pushes. `stopped reason=` is `WorkInfo`'s stop reason (10 is the quota).

## Clocks

After each push, once its notice is up, the phone asks `time.google.com` for the time (SNTP, one packet each way). `ahead` is what to add to the phone's clock, `error` is half of the round trip, the most the answer can be off by. The relay's clock is kept by NTP. It is checked by the log itself: FCM takes a message between `sent` and `sent` + `took` (in the next test push: how long FCM took to answer), so `accepted` outside of that is the relay's clock being off by the difference. A push without a clock check uses the nearest one within six hours; without any it is not counted.

## Test pushes

The relay sends numbered tests to a topic of their own, `alerts-speed-test-v1`: at random gaps of 10 to 180 minutes, 22 a day on average, the same service, priority and way through the app as `civil_refresh`. Never while any raion of the oblast is under alert, nor within ten minutes of a change. A phone hears them only while its switch is on, three days at most. Each ends in a silent notice, "Test push, not an alert". A gap in the numbers is a push that never came: tests have no collapse key and live an hour on FCM, so a phone that was offline gets them late, not never.

Each test ends in a notice for a reason: FCM looks at seven days of an app's behaviour on a phone and lowers high priority pushes that keep ending without one ([Firebase](https://firebase.google.com/docs/cloud-messaging/android-message-priority)). Every eighth test also makes the two minutes of reads that may follow a real push. Those count against Android's limit for expedited jobs, 30 minutes in 24 hours for an active app and 10 for a seldom used one ([Android](https://developer.android.com/topic/performance/power/power-details)), so they are not made at every test.

Real pushes are logged the same way at all times.

## On the emulator

`scripts/push_speed_check.py`, in the workflow Push speed, starts the app's part from the moment FCM would hand it the push, on Android 15 and 16, awake and in forced deep sleep. FCM itself cannot be tried there, and an emulator says nothing of HyperOS.

Run 51405694365 (2026-12-23), from the app's receiving a push to the system's taking the notice, the read of the alert feed included: 0.1 to 1.3 s over 14 tests, mostly in forced deep sleep. The two minutes of reads after a push all finished with the screen off, 10 runs of 10 with every read answered, six of them for an app in the bucket `rare` (App Standby 40). Together they stayed under Android's daily limit for such an app, so what happens past that limit was not seen. A job that Android ended early was logged as `stopped` with its reason (run 51410430899).
