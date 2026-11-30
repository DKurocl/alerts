# Alerts

Alerts is a personal Android app for air-alert status and power-outage schedules in Khmelnytska oblast. The primary action is checking the current state. The completed app will keep cached status, schedule, reminders and preferences on the phone. See [SPEC.md](SPEC.md) and [PLAN.md](PLAN.md).

## Outage schedule preview

Choose your subqueue to view published schedules for today and tomorrow in Kyiv time. The outage schedule works without an API token. Use the editor to enter time ranges, paste a schedule post or confirm a day with no outages. A manual schedule overrides the provider for the selected day and subqueue until you remove it.

Enable notifications and exact alarms from the reminder settings. Background schedule refresh is optional. The preview covers outage schedules and reminders. Open Air alerts from the schedule screen to configure an alerts.in.ua token and check Khmelnytska oblast. The dashboard labels a reading current only while the provider is available and the reading is fresh. Map and history are outside this preview. Signed preview APKs are GitHub Actions artifacts. The Obtainium release is planned for M7.

CI runs the family and app tests, release lint, R8 and a Compose gallery. Signing on main requires the existing owner key in the four `OWNER_KEY*` repository secrets and verifies the shared owner certificate fingerprint pinned in the workflow. Run `./gradlew :core:model:test :core:sources:test :family:testDebugUnitTest :app:testDebugUnitTest :app:lintRelease :app:assembleRelease -Pheavy=true` with the pinned SDK and JDK 17.
