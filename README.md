# Alerts

Alerts is a personal Android app for air-alert status and power-outage schedules in Khmelnytska oblast. The primary action is checking the current state. The completed app will keep cached status, schedule, reminders and preferences on the phone. See [SPEC.md](SPEC.md) and [PLAN.md](PLAN.md).

## M0 build

The M0 app contains the family shell only. It does not fetch alerts, report safety status, or issue warnings. This milestone produces CI artifacts. The planned Obtainium release is at M7.

CI runs the family and app tests, release lint, R8 and a Compose gallery. Signing on main requires the existing owner key in the four `OWNER_KEY*` repository secrets and a trusted certificate fingerprint in the `OWNER_CERT_SHA256` repository variable. Run `./gradlew :family:testDebugUnitTest :app:testDebugUnitTest :app:lintRelease :app:assembleRelease -Pheavy=true` with the pinned SDK and JDK 17.
