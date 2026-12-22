# Relay host preflight

## Regional civil delivery

The collector merges the coverage of all three Khmelnytskyi raions from the existing public and optional API reads. Each raion enters on the first report and leaves when no fresh source still reports it. Configured freshness is 90 seconds. A new district, a replacement or the last end produces one combined observation. A change of severity alone or confirmation of the same coverage does not. The collector obtains a full reading for each legacy source at its next scheduled check, without another polling loop. The additive SQLite column area_mask is nullable for existing rows.

The push process sends only civil_refresh and detected time to the existing topic. The notification wording and local priority depend on the phone's verified reading and selected area. The durable cursor advances after FCM accepts a request. It skips the initial baseline and stale records. FCM acceptance does not measure device delivery.

Measured over SSH on the dedicated VM on 2026-12-08: Ubuntu 24.04.5 LTS, x86_64, 2 visible logical CPUs, 952 MiB RAM with 725 MiB available, no swap, 42,989 MiB available on the root filesystem. Short vmstat samples during initial boot showed 30 to 69 percent CPU steal; steady-state performance is unmeasured. NTP synchronized and unattended upgrades active. Counted 24 running services and 6 INPUT-chain listing lines. No WireGuard interface on this VM.

## Deploy from GitHub Actions

The Deploy relay workflow (manual) installs a green Regional relay build of main on this VM over SSH: the probe on `probe.db`, the switch and the automatic switch back from `scripts/deploy_relay.ps1`, then `relay/civil_push.py` (the previous one is kept beside it and put back if `alerts-push` fails to start), then service state, the last journal lines, when each source last answered and the replay file's time. Run it with mode `check` first; it only reads. The owner adds the SSH key once as the repository secret `RELAY_SSH_KEY` (Settings, Secrets and variables, Actions). The secret may hold several private keys pasted one after another; each is tried. The repository is public, so the workflow prints no key, token or token size. The alerts.in.ua token stays on the VM (docs/SOURCES.md, Owner setup on the Oracle VM).

## Targets service and target notifications (2026-12-11)

- `alerts-targets.service` runs the same build as the collector (`relay targets /var/www/alerts-replay/targets.json`, 128 MiB heap, unit limit 320 MiB). It reads the channels of `relay/src/main/resources/monitor-channels.txt` and writes `targets.json` every 5 seconds and `targets-day.json.gz` (the day's targets, one picture a minute) every minute; since 2026-12-11 a restart reads that file back, so a deploy or reboot no longer starts the day's target replay again. Measured after deployment: about 105 to 140 MiB resident, all 91 channels answering within minutes of a start.
- nginx serves both under `/civil/` with the pinned certificate (`relay/replay.nginx`, installed as `/etc/nginx/conf.d/replay.conf`; the previous file is kept as `replay.conf.previous`). Since 2026-12-11 the Deploy relay workflow installs it too, runs `nginx -t` and puts the previous file back if nginx refuses the new one.
- `civil_push.py` also reads `targets.json` and, through `target_push.py`, sends a `target_near` message on the alert topic when a medium or high confidence target is placed, or heads, within 60 km of the middle of Khmelnytskyi raion; once per target, again only when it came 15 km closer. What was told is kept in `/var/lib/alerts-push/targets-told.json`. The Deploy relay workflow installs both scripts and the targets unit together. Since 2026-12-22 `target_near` goes at normal priority: the phone takes no action on it yet, and FCM lowers an app's high priority messages when they keep ending without a notification, which would slow `civil_refresh` too.
- The alerts.in.ua token is in `/etc/alerts-relay/alerts-in-ua.token` (root:alerts-relay, 640) since 2026-12-11; the collector reads it at each request.
- SSH: since 2026-12-11 the VM accepts only the key `relay-key-2026-12-11` (on the owner's PC); the 2026-12-08 key is removed (`~/.ssh/authorized_keys.before-2026-12-11` is the old list). `RELAY_SSH_KEY` must hold the new key for the workflow.

## Push heartbeat and host hardening (2026-12-11)

- `civil_push.py` writes `/var/www/alerts-replay/health.json` on every loop (every 2 seconds while healthy): the loop's time and when each alert source last answered (`validators.confirmed`). nginx serves it at `/civil/health.json`; `alerts-push.service` has `ReadWritePaths=/var/www/alerts-replay` for it. In Push mode the phone's 15-minute check reads it (`RelayWatch.kt`): a heartbeat older than 3 minutes, or no source answer within 10, for 10 minutes posts "Server push is not answering"; the first healthy read removes it.
- The `civil_refresh` push lives one hour on FCM (was 2 minutes), collapsed to the newest, so a phone that was offline still gets the hint when it reconnects.
- Relay builds since 2026-12-11 read pages with `Html.kt`, JSON with `Json.kt` and HTTP with the JVM's own `HttpURLConnection` (jsoup, Gson in core and OkHttp are gone from the app; the relay keeps Gson for its own files). Checked on the VM before the switch: `relay probe` answered from both sources; `relay probe-targets` read the channels in 19.8 s at 124 MB resident, the previous build in 22.4 s at 126 MB.
- A 1 GiB swap file (`/swapfile`, `vm.swappiness=10` in `/etc/sysctl.d/90-alerts-swap.conf`) since 2026-12-11: before it the 1 GB VM had no swap, and `/proc/pressure/memory` showed 67 s of full memory stall in three days of uptime.
- Open on 2026-12-11: `/var/run/reboot-required` is set (kernel update installed, not running); every service is enabled and starts on boot. The VM is an Always Free `VM.Standard.E2.1.Micro`; Oracle may stop Always Free instances it finds idle for 7 days (95th percentile CPU and network under 20%, https://docs.oracle.com/iaas/Content/FreeTier/resourceref.htm). This relay idles far below that. Upgrading the account to Pay As You Go keeps Always Free resources free and exempts them from idle reclamation.

## Outage watch (2026-12-11)

The targets service also runs `OutageWatch` on a thread of its own: every five minutes it reads the outage schedule and Ukrenergo's channel and writes `/var/www/alerts-replay/outages.json` (fingerprints and when each last changed; no schedule or post text). `civil_push.py` sends `outage_refresh` (high priority, six hours on FCM, collapsed) when a fingerprint changes; what was told is in `/var/lib/alerts-push/outages-told.json`, and the first reading after a fresh install is only remembered. `health.json` carries the watch's last round as `outages`, so the phone stops leaving the schedule to the relay when the watch stops.

## Client health and failure isolation

Run `python3 scripts/check_relay_health.py` from a network that can reach the relay directly, or run **Relay client health** in Actions. This read-only diagnostic checks the Android trust anchor, capped downloads, archive bounds and timestamps. It prints timing and source counts only. A passing check cannot confirm FCM receipt, source accuracy or the state of the VM. Use the separate **Deploy relay** workflow in **check** mode to inspect services.

The push loop now retries each operation separately. It only refreshes the civil heartbeat after a successful civil check. When the schedule check fails, it omits the outage timestamp until recovery. The Android client can then fall back to its own schedule checks. Unchanged records skip disk writes. Each HTTP send is still synchronous and can hold up the next iteration until it returns or times out.

Run `cd relay && python3 -m unittest discover -v` to exercise failure, recovery and cursor handling without contacting a device. An Android release does not deploy the server scripts.
