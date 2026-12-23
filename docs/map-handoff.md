# Target map: handoff

State on 2026-12-22, when PR #6 (map/targets-fusion) was merged into main. Written so that another model or person can carry on without the chat it came from. The dated details of each round are in docs/map/LOG.md, the source rules in docs/SOURCES.md.

## What the map is

- The relay (relay/, Kotlin) reads 91 public Telegram channels through their web previews (`t.me/s/<channel>`) and NEPTUN's public REST feed (every 5 s, the shortest interval its terms allow), and fuses them into tracks.
- Fusion lives in `core/sources/src/main/kotlin/ua/olex/alerts/sources/TargetFusion.kt` (class `Tracker`). Channel posts are parsed by `MonitorParser`; each report is fitted to an existing track by a cost (labels in the trace: near, same-place, passed, at-destination, same-destination, heading-to-here, ahead, origin-near, origin-at-fix, reach, revived, wide, late) or starts a new track. NEPTUN tracks keep their own id and never merge with each other.
- The relay writes `targets.json` version 3 (`relay targets OUTPUT`): tracks with trail, heading, speed, `est` (where the target can be by now, 30 s to 12 min after its last report), confidence and sources. `provider` is NEPTUN while NEPTUN data is in the file.
- The app (apps/alerts) draws the file: `MapReports.kt` (rows, stacks, home status, uncertainty radius), `MapScreen.kt` (drawing), `RelayTargets.kt` in core/sources (parsing). The home status line shows a target reported in the home raion or heading there, and "sky clear" posts from local channels.

## What the last rounds added

- Tracker: behind-the-way rule, oblast checks for region posts, guessed passes stamped when reachable, revive of an ended track further along its way, estimate frozen after 12 min, removal by life of the type.
- Groups: a stack of tracked marks shows "~N" (reported group sizes added up). "×N" on a single mark is that target's own reported group size.
- Uncertainty circle: 15 to 26 km for a drone, 14 to 40 km for a jet drone, growing with minutes since the last report; drawn only when 12 or fewer marks are on the map, or for the chosen mark.
- Busy recorder on the relay (`relay/src/main/kotlin/BusyRecorder.kt`): starts at 20 drones on the map, stops after 60 min under 10, keeps the newest 10 files `busy-yyyyMMdd-HHmm.jsonl.gz` in `ALERTS_RECORDINGS` (on the server `/var/lib/alerts-targets/recordings`, set in relay/alerts-targets.service; the home folder is hidden from the service by ProtectHome). Same line format as the corpora, so a recording replays with `replay-targets`. Works only after the relay is deployed.
- NEPTUN credit: one line in Settings > About ("Data: NEPTUN"), nothing on the map, report list, cards or replay. See "NEPTUN permission" below.

## NEPTUN permission

NEPTUN's terms (https://neptun.in.ua/api-terms, section 3) ask for a visible link next to the map or data. On 2026-12-22 NEPTUN's admin answered the owner in Telegram that an app used purely for personal use and not distributed may credit NEPTUN in its settings instead. The owner said the app will never be shared. If the app is ever shared, published or distributed, the link next to the map has to come back.

## Route and the home oblast (2026-12-23)

The relay adds `route` to a drone, jet drone, missile or recon drone outside Khmelnytskyi oblast, at most 150 km from its border and reported in the last 15 minutes (`relay/src/main/kotlin/HomeRoute.kt`): INTO when a report names a place in the oblast ahead, AWAY when its course misses the whole oblast by 60 degrees or more, else UNCLEAR. The phone only shows the word: in the chosen target's card, and INTO as a count on the home status line. No notification. Apps that do not know the field ignore it.

Replay of `hist` and `n23` (76 hours, Dec 19 to 23, channels only), counted once per target and word. "Came in": a later reported place in the oblast. "Stayed out": never in, and later at least 20 km further from the border.

| Oblast | INTO: in / out / lost | AWAY: in / out / lost | UNCLEAR: in / out / lost |
| --- | --- | --- | --- |
| Khmelnytskyi | 7 / 4 / 8 | 3 / 13 / 48 | 6 / 15 / 139 |
| Vinnytsia | 17 / 2 / 24 | 3 / 50 / 77 | 13 / 52 / 194 |
| Zhytomyr | 32 / 3 / 33 | 9 / 55 / 87 | 25 / 52 / 226 |
| Rivne | 7 / 0 / 13 | 0 / 14 / 25 | 3 / 7 / 98 |
| Ternopil | 4 / 0 / 3 | 1 / 3 / 24 | 5 / 5 / 59 |
| All five | 67 / 9 / 81 (88% in) | 16 / 135 / 261 (11% in) | 52 / 131 / 716 (28% in) |

The percentages leave out the lost ones: more than half of the targets were never reported again (shot down, or no more posts), so they say nothing of those. At home the numbers are too small to stand alone. INTO comes late: a median 3 minutes before the first place in Khmelnytskyi oblast, 2 to 12 in the others. UNCLEAR is on 73% of the near targets' minutes at home. A course that points at the oblast, without a named place, was right about every second time, so it is not called INTO. NEPTUN was in none of these nights.

To repeat: `ROUTE_OBLAST=4 relay replay-targets CORPUS OUTDIR`, then `python3 scripts/map/route_check.py OUTDIR --oblast 4` (3 is Khmelnytskyi and the default).

## Measuring offline

- Build: `./gradlew :relay:test :core:sources:test :relay:installDist` (JVM only, no Android SDK needed). The app itself builds only in GitHub Actions ("Alerts build").
- Replay: `relay/build/install/relay/bin/relay replay-targets CORPUS.jsonl OUTDIR` writes one snapshot a minute. `TRACE=1` adds `trace.txt` with the cost label of every fit. `MUTE=a,b` replays without those channels.
- Metrics: `python3 scripts/measure_targets.py OUTDIR RENDER.json` prints impossible moves (a drawn mark that would need more than the type's top speed between two reported places), drawn-mark leaps over 25 km, same-place duplicates (same kind, last reports within 5 km), track ages, and channel tracks never near a NEPTUN point. `scripts/approach_check.py` checks how often "heading home" came true.
- Helpers in `scripts/map/` (set `CORPUS_DIR`, default `~/alerts-corpus`, one folder per corpus with `corpus.jsonl`):
  - `replay.sh RUN [OUT]`: replay plus metrics.
  - `variant.sh NAME`: replay the 60 h history with `MUTE=` and print the counts used to judge a variant.
  - `nightcount.py`: drone tracks per night, to compare with the Air Force's morning summary.
  - `splits.py`, `handoff.py`: tracks that end where another starts further along the way (one drone split in two).
  - `causes.py`, `trackkinds.py`, `channels.py`, `esterr.py`, `track.py`: causes of impossible moves, per-kind counts, per-channel errors, estimate error, one track's history.
  - `decrypt.sh LOG OUTDIR`: decrypts a corpus printed by a workflow; needs `MEASURE_KEY`, the private half of `scripts/measure-key.pub.pem`.
- Corpora are never committed: the repo is public and they hold post texts. Copies are in the owner's Claude project folder (alerts-map/corpus: run7 and run8 live 25 min with NEPTUN, night and hist from channel history, Dec 19 17:00 to Dec 22 05:00 UTC, 26 599 posts, no NEPTUN). The private key was kept only in a session sandbox and is not preserved. To make new corpora, generate a new RSA key pair, replace `scripts/measure-key.pub.pem`, and run the `Measure targets` (live) or `History targets` workflow; both print the corpus encrypted to that key.
- Renders: the `Render targets` workflow draws `apps/alerts/src/test/resources/targets/busy-night.json` (66 targets) and `quiet-night.json` (10 nearest home) in both themes and prints the PNGs base64 in its log.

## Numbers before and after (60 h history, Air Force summaries in the same corpus)

| Measure | Before | After |
| --- | --- | --- |
| Impossible moves (of about 46 000 steps) | 674 | 394 |
| Same-place duplicate pairs | 22 | 3 |
| Drone tracks, night to Dec 20 (Air Force: 311) | 414 | 355 |
| Drone tracks, night to Dec 21 (Air Force: 126) | 251 | 213 |
| Live runs with NEPTUN: impossible moves, duplicates | 1 of 266 (run 6) | 0, 0 |

Estimate closer to the next reported place than the last fix: about 93% of cases. Named destination came true in 37% of 150 cases, a course alone in 6%, so the app shows no arrival time.

## Open problems

1. Night to Dec 21: 1.7 times more drone tracks than the Air Force count. Cause not found. Part may be front-line drones the summary does not count, part splits; not measured apart.
2. A big attack has never been measured with NEPTUN live. Live runs with NEPTUN had zero impossible moves, so the real accuracy will show only there. The busy recorder will catch the first one after the relay is deployed.
3. The map was never checked on the phone, only in Robolectric renders.
4. Drones flying one corridor in a stream can still merge into one mark for hours.
5. Choosing channels did not help: muting the worst channel cut errors but lost 58 of 213 guided-bomb tracks; all 91 channels stay.

## Deploy order

1. Install the signed app built from main (Alerts build on main, artifact `alerts-signed`).
2. Only then deploy the relay (`Deploy relay` workflow, manual, with a green `Regional relay` run on main). The released app before this one rejects version 3 files, so the relay must not go first.

## Next steps

1. After the app is on the phone and the relay is deployed, wait for the first big attack; replay the busy recording and compare with that night's Air Force summary.
2. Look at the phone in light and dark: home status line, "~N" badges, circles, report line.
3. Dig into the night to Dec 21 with `nightcount.py` and `splits.py` on `hist`, separating front-line kinds from long-range drones.
