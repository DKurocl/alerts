# Connect Firebase for regional civil warnings

1. Sign in to the [Firebase console](https://console.firebase.google.com/), choose Create a project, name it Alerts, leave Analytics off, and create the project.
2. From Project overview, choose Add app, Android. Register the package `ua.olex.alerts`. Download `google-services.json` to Downloads.
3. In Project settings, Cloud Messaging, verify that Firebase Cloud Messaging API (V1) is enabled. For the relay use a dedicated service account with the Firebase Cloud Messaging API Admin role in Google Cloud IAM. Under IAM & Admin, Service Accounts, select that account, Keys, Add key, Create new key, JSON. Save the downloaded file locally. Keep both files outside the repository and chat.
4. The Android file is for the build. The private service credential belongs only on the relay with owner-only access. The present collector operates without either file.

[Android registration](https://firebase.google.com/docs/android/setup) and [FCM authorization](https://firebase.google.com/docs/cloud-messaging/send/v1-api).

## Physical Pixel acceptance

Once Push is integrated, record app version and mode for each run. With the screen locked for 30 minutes, send a diagnostic push and record device receipt and notification time. Repeat across Wi-Fi to mobile data, then after reboot without opening Alerts. Stop only the relay and observe the stale-server message and direct check after three missed hourly heartbeats. Restore the relay and verify automatic recovery. Compare one full night in Push and one in Live under comparable conditions using batterystats. Preserve source, detection, receipt and Live timestamps separately. Missing events are missing observations.

The diagnostic build reads apps/alerts/google-services.json at build time. The file is ignored by Git. Open Settings, Air alerts, Diagnostics, then enable Server test notifications. On the relay, send-test uses GOOGLE_APPLICATION_CREDENTIALS and the diagnostic topic. The phone records the receipt time and posts on the existing test channel. The opt-in is separate from production alert delivery. Monitoring stays in its selected mode.
