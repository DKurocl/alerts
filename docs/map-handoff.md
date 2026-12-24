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

## After the merge (branch map/split-tracks)

- Night to Dec 21, where the extra tracks are: 216 jet tracks drawn, 107 of them with at most one place on the route, 112 from a single channel, mostly on the front side (east of 34.5 E: 79 of 174 jet tracks). Only 14 pairs of jet tracks flew side by side on one course, so duplicates are not the cause; jet drones quiet for more than 20 minutes were.
- Change: a jet drone keeps its track 30 minutes instead of 20 (still shown only while reported in the last 15 minutes), and a jet track quiet past 20 minutes is taken up only further along its way, as an ended one was.
- Replay of the same 60 h (drawn drone tracks night to Dec 20 / night to Dec 21, impossible moves, same-place duplicate pairs, jet leaps over 25 km): before 355 / 213, 394, 3, 963; after 331 / 182, 360, 2, 1188. Live runs with NEPTUN stay at 0 impossible moves and 0 duplicates. Tried and dropped: 40 minutes (fewer tracks, more leaps); any hidden track taken up by any fitting report (183 tracks but 423 impossible moves).
- Against the Air Force: 1.06 and 1.44 times now (was 1.14 and 1.69).
- The extra jet leaps are catch-ups, not errors: per jet mark-minute the leap rate is the same (3.06% before, 3.10% after). Leaps from a place under 15 minutes old fell 322 to 291; those from a place 15 to 30 minutes old rose 92 to 226, which is the drone a split used to show as a new mark. Letting a jet estimate fly 20 minutes instead of 12 cut leaps only 818 to 808 and was dropped.
- Single-channel jet tracks with one place on the night to Dec 21 are now 15 of 156 drawn (9 alone, 5 near another jet, 1 near another type), so they are not the remaining gap either. The remaining 1.38 times on jet drones (156 drawn, Air Force 113) has no cause found in the data; cutting it further without a reference would only fit the count.

- Third night in the same 60 h corpus: the night to Dec 22, Air Force summary 154 attack drones, 112 of them jet (Interfax, 2026-12-22 08:55). Drone tracks drawn: before 201 (138 jet), after 178 (123 jet), so 1.31 times the count before and 1.16 after.
- Fresh night to Dec 23 (`History targets` run on 2026-12-23, 16 hours, 12 401 reads, corpus n23 in the project folder): drone tracks drawn 227 before, 200 after; impossible moves 74 of 9 323 steps before, 80 of 9 798 after (0.8% both). The Air Force summary for that night was not out yet when this was measured. A stricter behind-the-way distance (10 or 5 km instead of 20) changed nothing beyond noise and was dropped.

## Read pace (branch map/split-tracks)

- Regional channels and aggregators were read every 40 and 60 seconds whatever they did. Now a channel that posted in the last 15 minutes is read every 30 s, a quiet one every 40 s while all channels together posted 30 times in the last 10 minutes, and every 3 minutes otherwise (`ReadPace` in relay/src/main/kotlin/Targets.kt). The Air Force and the intelligence channels stay at 15 s, NEPTUN at 5 s.
- Simulated on the 60 recorded hours with the real post times (26 489 posts): reads 453 thousand to 508 thousand (+12%), half of all posts read within 15 s instead of 21, nine in ten within 29 s instead of 39, the first post of a channel after 15 quiet minutes as before (median 21 s, 90% 40 s). Rejected: a pace without the busy floor read such first posts in 54 s instead of 22.
- Live check, two 25-minute daytime runs on a GitHub runner one after the other (2026-12-22, 10:17 and 10:41 UTC, `scripts/map/livedelay.py`, every new post): old pace 164 posts, median 53 s, 90% within 83 s, 2.09 reads a second; new pace 186 posts, median 46 s, 90% within 75 s, 2.51 reads a second (+19%, more than the simulated +12%). Aggregators gained most (69 s to 37 s), regional channels stayed at 47 s. Small daytime samples in different windows, so this shows the direction, not the size. Watch the relay for Telegram 429 answers after deploying.
- The rest of the delay is not the read schedule: reads came on time (regional every 34 to 42 s), yet the median post waited about 25 s more than half the read gap, while some were read 2 s after posting. Where those seconds go (the preview page lagging behind the channel, caching) is not found; t.me cannot be reached from the session sandbox, so its headers were not checked. Corpora run9 (old pace) and run10 (new pace) are in the project folder.

## Open problems

1. Night to Dec 21: still 1.44 times the Air Force count. The rest are mostly single-channel, one-place jet tracks on the front side; whether the summary counts those is not known.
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
