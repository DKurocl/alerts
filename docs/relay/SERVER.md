# Relay host preflight

Measured over SSH on the dedicated VM on 2026-12-08: Ubuntu 24.04.5 LTS, x86_64, 2 visible logical CPUs, 952 MiB RAM with 725 MiB available, no swap, 42,989 MiB available on the root filesystem. Short vmstat samples during initial boot showed 30 to 69 percent CPU steal; steady-state performance is unmeasured. NTP synchronized and unattended upgrades active. Counted 24 running services and 6 INPUT-chain listing lines. No WireGuard interface on this VM.
