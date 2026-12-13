# Map work log

- 2026-12-13 Civil map: open both regional and local providers where applicable, preserve attribution and label stale and incomplete snapshots. Added regression coverage for source changes, missing regions, outages and recovery. Known gaps: final CI and device confirmation pending.

- 2026-12-13 Civil collector deployed from green relay run 49044110508 (7cd701b). Measured after restart: public confirmation age 3.7 s, alerts.in.ua 1.5 s, public replay database 3.7 s, zero systemd restarts. Only the regional collector class changed. Known gaps: no Pixel delivery timing.

- 2026-12-13 Main CI 187 failed: eight gallery tests still looked for the old Targets wording and a guessed count (×4). They now follow the Reports wording, check the Archived reports title in replay and that no count appears. The launcher icon is regenerated at the kit's 50 dp (Google's own icons measure about 69% of the visible 72 dp). Known gaps: physical phone.

- 2026-12-13 Emulator API 37: tapped Open alert source with injected public and fallback snapshots in an isolated debug build of 2d4bf08. Android delivered the respective HTTPS VIEW intents to Chrome. Regional relay CI 49044110508 passed. Known gaps: production SSH rejected the configured key, physical phone untested, no new Obtainium release.

- 2026-12-13 Map details links to the public provider of the regional snapshot. Known gaps: link interaction on a physical phone.

- 2026-12-13 Civil reports: omit inferred counts from map and replay titles. Regional API home summary keeps the highest overlapping published level independently of onset. Known gaps: deployment and device comparison.

- 2026-12-13 Civil map wording: distinguish unread sources and empty report lists in the map and details, label archived reports and explain marker disappearance. Known gaps: device verification pending.

- 2026-12-11 After the owner's look at alerts-v167 on the phone. Map replay was an empty page: each step of the slider threw away the picture and painted a whole share image again on a background thread, and that restarted whenever the theme handed over a new colour scheme, so on the phone nothing reached the screen, least of all while dragging. It now draws the outlines straight onto a canvas, as the live map does, in a card of the country's shape; under it, which oblasts were under alert at that moment (level, how many raions, since when); the time, slider and buttons stay at the bottom. An observation counts until two minutes after it was last seen: the relay reads every 10 to 40 s, and the old lookup said "No observation" in every gap between two readings. The card under the live map now always takes two lines (a long report folds; a tap unfolds it), so the list below it no longer jumps between a raion and a target; a target's title says where it is. Seen in Robolectric renders only.

- 2026-12-10 Release check of the merge: the map details search is now the same pill field as the address search (main's outlined box stood out among the rounded rows), the home row on Map gives only the time for an alert that began today, as Now does, and the oblast map widget says Khmelnytskyi oblast.

- 2026-12-10 Merged main's 2026-12-09 work (legend, OCHA hromada boundaries and search, town search, map widgets, relay history and replay) with this branch. As SPEC says the map shows civil alert state only, the occupied row, fill and key are gone: Crimea, Luhansk and Sevastopol are listed, coloured and counted like any oblast under alert. The levels keep the strong red and amber the owner asked for (SPEC updated: the error container as yellow was a pale pink beside the red). The legend button sits bottom right, the list and view buttons bottom left. The relay keeps main's public map history and adds the alerts.in.ua polling; the replay export still reads only the public feed's history. Fixed the three lint errors that failed main's last build (the map widget's overdraw, its picture's description, a KTX bitmap).

- 2026-12-10 Home status in fixed family tones on Now, Map, the widget and the tile: red only for an alert in the owner's raion, amber with a radar symbol for one elsewhere in the oblast (the dynamic third tone was the same pink as the alert, OKLab difference 2.3; now 7.0 plus a different symbol), green when calm. The always-on row keeps to one summary line. Khmelnytska is now Khmelnytskyi, like Kharkiv and Kyiv, in the app, its tests and the docs.

- 2026-12-10 Design pass after the owner's review. The map card takes the country's shape (3 % margin), so the overview has no empty sea; under it a list says what the map shows: the chosen area's card (no longer laid over the map, with the same dot as its row), every oblast under alert (occupied ones in one row), and the targets; a row flies the map there. The map's two buttons moved to the bottom left, over Moldova and Romania: top right, on the fitted map, they hid the north-east border. The home raion row takes the Now card's tone (red, third tone, green, neutral when old). Map details: the alerts are grouped rows like the targets; target rows say "4 min ago · Confirmed". Light amber is #F5A524 with a #AD7000 edge (was #AD7000 alone: ochre, ΔE 15.4 from the red, 9.3 for deuteranopia; now 30.8 and 28.4). The shared map counts oblasts under alert without the occupied ones and has a legend; its alert areas are edged as in the app. The Now card no longer says "Air alert status" over "Air alert". Outage reminders: one notice per outage, replaced charge, 30, 10 minutes, counting down, gone at the start or when the schedule drops it; "Power should be back" lasts an hour; schedule notices end with their day and name another day by its weekday. Seen in Robolectric renders only, not on a phone. "Khmelnytska" kept, as SPEC.md names the oblast.

- 2026-12-10 Channel reading checked against 260 live posts of the day (00:29 to 18:51 UTC). Before: 255 targets, 173 at a town, several at the wrong one ("Волині" read as Волицька in Zhytomyr oblast, "Велику Олександрівку" as Oleksandriia, "Оболонь" in Poltava oblast) and 8 posts of several lines folded into one target. After: one target per line, 266 targets, 191 at a town, those misreadings fixed; 75 remain at their oblast (villages outside the list, or posts naming only an oblast).

- 2026-12-10 Targets and alerts.in.ua detail. Targets are gated by the alert map, cleared by stand-downs and expire by kind; positions follow "в районі" rather than "курсом на"; confidence from alerts.in.ua causes. With the token the map shows hromada alerts, ground alerts and causes; regions.txt maps every API UID. Not yet seen on a phone or against a live authenticated response. Known gaps: towns missing from the gazetteer (Велика Багачка, Ромни), empty sea above and below the country at overview, map share image has no alerts.in.ua credit, the relay does not read the token.

- 2026-12-09 M5 gallery review: retain a whole-oblast warning when its child district is absent from an archived observation. Partial areas with missing district data remain unknown. Known gaps: signed emulator verification and publication.

- 2026-12-09 M5: deployed the civil replay export and its HTTPS endpoint to the dedicated VM. External TLS verification returned HTTP 200. Added Android playback, scrubbing, gaps, retry, Now and two gallery cases. Known gaps: final emulator, CI and signed APK verification pending.

- 2026-12-09 M2: imported OCHA ADM3 with CC BY-IGO attribution, shared-arc simplification, visible-area culling and offline community search. Computed 1,769 features and 414,124 packed bytes. Known gaps: independent community alert data and device frame-time measurements.

- 2026-12-09 M7: added launcher choices for the country and home oblast, snapshot time and source on each bitmap widget, plus light/dark gallery cases. Known gaps: release and launcher verification pending.

- 2026-12-09 M3 partial: one-tap civil legend and matching error-family levels on the map and share image. Removed hardcoded occupied classifications, with no licensed control boundary supplied. Known gaps: CVD validation, ended-state age, type symbols, gallery inspection.
- 2026-12-09 M5 deployment: relay CI 48391136391 passed including the observation-gap regression. Deployed its checked distribution to the dedicated instance. Production SQLite measured one interval with confirmations spanning 10.561 seconds. No national alerts.in.ua archive. Client playback is pending.

- 2026-12-09 M4 partial: offline town search, place selection and focal double tap zoom-in. Known gaps: hromada search coverage, fling, two-finger tap, coarse location, multi-stop sheet and gesture films.

- 2026-12-09 M5 partial: record public civil snapshots and confirmation intervals in the existing collector transaction, with no extra polling loop. A migrated database requests a full baseline. No alerts.in.ua archive. Known gaps: production deployment, replay endpoint, timeline UI, films and phone comparisons. M2-M4, M7-M9 incomplete. No new release.

- 2026-12-09 M1 attribution: credit the volunteer fallback on the map, details and exported map bitmap, and in About. Excluded alerts.in.ua history from national replay pending consent. Known gaps: updated client visuals, server-only token integration and authenticated comparison.

- 2026-12-09 M0 second session. Opened the five requested web origins in Chromium, inspected civil map controls and filled the release code column. Known gaps: Liveuamap verification, alerts.com.ua root returned 404, competitor device recordings and measured rankings.

- 2026-12-09 M1 partial. Recorded provider rules, a computed shared budget and owner-only secret provisioning in docs/SOURCES.md. Known gaps: relay implementation, confirmation of archival grant, device fallback migration, live observations and three-day comparison.

- 2026-12-09 M0 partial. Published a source-linked civil map comparison. Known gaps: install ranking, on-device trials, Neptune UI, frame and delivery benchmarks. M1-M5 and M7-M9 pending. M6 operational military tracking excluded. No new release.
