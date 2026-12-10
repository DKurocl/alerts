# Relay host preflight

Measured over SSH on the dedicated VM on 2026-12-08: Ubuntu 24.04.5 LTS, x86_64, 2 visible logical CPUs, 952 MiB RAM with 725 MiB available, no swap, 42,989 MiB available on the root filesystem. Short vmstat samples during initial boot showed 30 to 69 percent CPU steal; steady-state performance is unmeasured. NTP synchronized and unattended upgrades active. Counted 24 running services and 6 INPUT-chain listing lines. No WireGuard interface on this VM.

## Deploy from GitHub Actions

The Deploy relay workflow (manual) installs a green Regional relay build of main on this VM over SSH: the probe on `probe.db`, the switch and the automatic switch back from `scripts/deploy_relay.ps1`, then `relay/civil_push.py` (the previous one is kept beside it and put back if `alerts-push` fails to start), then service state, the last journal lines, when each source last answered and the replay file's time. Run it with mode `check` first; it only reads. The owner adds the SSH key once as the repository secret `RELAY_SSH_KEY` (Settings, Secrets and variables, Actions). The secret may hold several private keys pasted one after another; each is tried. The repository is public, so the workflow prints no key, token or token size. The alerts.in.ua token stays on the VM (docs/SOURCES.md, Owner setup on the Oracle VM).
