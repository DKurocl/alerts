# Sources

## Hromada cartography, 2026-12-09

Source: OCHA Ukraine, [Ukraine Subnational Administrative Boundaries](https://data.humdata.org/dataset/cod-ab-ukr). The HDX package metadata identifies CC BY-IGO. Input is `ukr_admin3.geojson` from resource `e65466f4-bdc6-4b11-b62f-23458aacf3c3`. Adaptations: clean and simplify shared arcs with mapshaper, quantize to the existing map projection and pack the polygon rings. English community names come from the dataset. Computed: 1,769 features, 414,124 asset bytes. Hromada boundaries provide geographic context. The public civil feed reports coarser administrative areas.

## Relay integration review, 2026-12-09

The token application links both the [API reference](https://devs.alerts.in.ua/) and the [binding Ukrainian service terms](https://alerts.in.ua/terms-of-usage) through its [embedded form](https://tally.so/embed/nGYpkO). Published terms version 1.4, dated 2025-07-19. The earlier phone instructions below describe the released client. Keep the new project token exclusively on the relay.

Use documented endpoints through a proxy. Keep credentials out of URLs and client builds. Conditional reads use each resource's Last-Modified value. Published limits per IP are 8 to 10 requests/minute soft, 12 hard, with 2/minute for history. Excessive daily totals also risk blocking. History is archival only. Proposed budget (computed): a conditional active snapshot every 10 seconds consumes 6/minute and up to 8,640/day. No redundant IoT reads. An archival read per minute would bring the total to 7/minute. All retries must share the same budget. The daily figure is not an approved quota.

Use for supplementary information. Verify critical information independently. Outages, deliberate delays, corrections, approximate times and machine interpretations are possible. Keep official and monitoring provenance. Link the volunteers at [alerts.in.ua](https://alerts.in.ua/) wherever their data is drawn, including shares, and in About. Preserve original credits on reused media. Never imply government endorsement. Private endpoints, interception, scraping, limit bypass, misleading reuse and unlawful use are prohibited.

Bulk caching or aggregation that recreates service functionality requires electronic consent (section 7.4). Commercial duplication also requires consent (17.5). Verify the scope of the existing grant before any national history backfill, persistent mirror or replay. Access to an endpoint does not establish redistribution rights. Authors retain rights in channel messages and provider materials. Official notices have separate open-data provisions. Terms cover privacy, warranty exclusions, liability, force majeure, disputes under Ukrainian law and updates by publication. Ukrainian text governs.

### Owner setup on the Oracle VM

Decision, 2026-12-09: exclude alerts.in.ua from national history and replay pending electronic consent. Replay may use only the relay's own observations of the independently sourced public civil feed. Preserve gaps. Keep the provider link visible on the map, details and exported images when the oblast fallback supplies data.

Run in interactive Bash after logging into the relay. Enter the token only at the hidden prompt. The consumer path is `/etc/alerts-relay/alerts-in-ua.token`. From the 2026-12-10 relay on, the collector reads it at every request (no restart needed to add or change it) and polls alerts.in.ua with it; see docs/relay/LOG.md.

```bash
sudo -v
sudo install -d -m 0750 -o root -g alerts-relay /etc/alerts-relay
(
  set -e
  set +x
  IFS= read -r -s -p 'alerts.in.ua token: ' relay_token
  printf '\n'
  test -n "$relay_token"
  tmp=$(sudo mktemp /etc/alerts-relay/.token.XXXXXXXX)
  trap 'sudo rm -f -- "$tmp"' EXIT
  printf '%s' "$relay_token" | sudo tee "$tmp" >/dev/null
  unset relay_token
  sudo chown alerts-relay:alerts-relay "$tmp"
  sudo chmod 600 "$tmp"
  sudo mv -T "$tmp" /etc/alerts-relay/alerts-in-ua.token
)
sudo stat -c '%U %a %n' /etc/alerts-relay/alerts-in-ua.token
```

Expected metadata: owner alerts-relay, mode 600. No live token request, CI secret or production service change during this review.

Research date: 2026-11-30, Europe/Kyiv. HTTP observations are from this research environment. A documented response shape and a successful authenticated request are different forms of evidence. Repository fixtures are offline examples and never serve as live state.

## alerts.in.ua

[API reference](https://devs.alerts.in.ua/) and [token request](https://alerts.in.ua/api-request). The owner requests a personal token, then enters it locally. Send it as `Authorization: Bearer <token>` to `https://api.alerts.in.ua`. The documentation also supports a query token. Prefer the header so URLs and diagnostics contain no secret. The unauthenticated IoT request returned HTTP 401 with a JSON message. No authenticated response was captured from this environment. The [official Python SDK test dataset](https://github.com/alerts-ua/alerts-in-ua-py/blob/fc46a14c8270bdbd2d932ea3ab99eb436a4bd228/tests/fixtures/active_alerts.json) is [explicitly sourced from a live response](https://github.com/alerts-ua/alerts-in-ua-py/commit/fc46a14c8270bdbd2d932ea3ab99eb436a4bd228) and supplies a historical active-alert payload.

| Endpoint | Contract |
|---|---|
| `GET /v1/iot/active_air_raid_alerts_by_oblast.json` | JSON string with exactly 27 ordered characters. `A` means oblast-wide alert, `P` partial alert, `N` no alert information reported. Khmelnytskyi is index 23 (zero based). |
| `GET /v2/iot/active_air_raid_alerts_by_oblast.json` | Same order and length. Splits v1 `A` into `R` and `Y`. Reserved for a future decision to expose levels. |
| `GET /v1/alerts/active.json` | JSON object with an `alerts` array. Filter `alert_type` and region. The upstream capture encodes `location_uid` as a string, `location_oblast_uid` as a number, and sometimes gives the subregion UID in both. Match the oblast using verified oblast identifiers or names, with no assumption that this field always contains the parent. |
| `GET /v1/regions/3/alerts/month_ago.json` | One month of history for Khmelnytskyi oblast, UID `3`. Use timestamps from the payload. The published JSON example has malformed punctuation. A valid authenticated capture is required before treating it as a wire fixture. |

The API documents a per-IP soft limit of 8 to 10 requests/minute and a hard limit of 12. History is capped at 2 requests/minute. A 30-second IoT poll uses two requests/minute before details, manual refreshes and retries. Share that budget and back off after HTTP 429. Use `If-Modified-Since` with the response's `Last-Modified` where available. HTTP 304 confirms the prior representation only when a matching cache already exists. Treat 401, invalid payloads and stale cache independently. An outage of the API or an unfamiliar IoT code never represents an all-clear.

## Public map feed (vadimklimenko.com)

`GET https://vadimklimenko.com/map/statuses.json` answered HTTP 200 JSON with no key on 2026-12-02: `{"version":10,"states":{"<oblast name>":{"enabled":bool,"districts":{"<raion name>":{"enabled":bool,"enabled_at":"...Z","alert_level":"red|yellow|null"}},"enabled_at":...}}}`.
27 entries and 126 raions (Crimea and Sevastopol have none). It is the default source. About 2 KB compressed, and it answers `If-Modified-Since` (Cloudflare, `Last-Modified`, ETag), so an unchanged state costs no body. An oblast is under alert in whole when its own `enabled` is true or every raion is; partial when some raion is. Luhansk, Crimea and Sevastopol are permanently on and are not events. `alert_level` is read: `red` and `yellow` colour the oblast or raion on the map and in the list, anything else counts as no level (drawn red when under alert). Luhansk, Crimea and Sevastopol are drawn in a dark occupied colour and listed last. The page asks anyone with questions to write to its author; the app reads one small file and never faster than every 30 seconds. A fixture is in `testdata/klymenko/`.

## Ukrenergo and the Air Force channel previews

`https://t.me/s/<channel>` is the public web preview of a Telegram channel: HTML, no login, no cookies needed, about 100 KB for the last twenty posts. Used for two institutional channels only: `ukrenergo` (grid) and `kpszsu` (the Air Force). Posts are read by `TelegramParser` with the sources' own HTML reader (`Html.kt`; HtmlTest holds it to jsoup, which it replaced, on every fixture and on a corpus of 512 saved channel pages).

- **Ukrenergo** posts are structured: announcements of hourly schedules with a date and a range of queues (`від 0.5 до 3.5 черг`), emergency outages with the oblasts named (written as `Київській`, `Кіровоградщині`, `у Харкові`), and state-of-the-grid summaries. `GridParser` reads them into findings; `OblastText` matches oblasts by stem. Fixture: `testdata/telegram/ukrenergo-2026-12-02.html`.
- **The Air Force** public preview is a fallback for the optional reports list. A post is a publication with a timestamp. The app cannot independently verify the event or position it describes. See the [recorded preview](../testdata/telegram/kpszsu-2026-12-02.html).

## OCHA boundaries and the alert history

Oblast and raion boundaries and the settlement centres are from the OCHA Common Operational Dataset for Ukraine (COD-AB), CC BY-IGO, from the Humanitarian Data Exchange. `scripts/make_map.py` and `scripts/make_places.py` build the assets. The outlook model is trained on the official alert history in [Vadimkin/ukrainian-air-raid-sirens-dataset](https://github.com/Vadimkin/ukrainian-air-raid-sirens-dataset) (`scripts/train_model.py`); the data is used at build time only.

## Ukraine Alarm fallback

[Access request](https://api.ukrainealarm.com/) and [official API client documentation](https://github.com/UkraineAlarm/UkraineAlarm-javascript/blob/master/docs/AlertsApi.md). Apply for separate access. The SDK documents the key directly in the `Authorization` header. Relevant endpoints are `GET /api/v3/regions` for the service's own region IDs, `GET /api/v3/alerts` for active alerts, `GET /api/v3/alerts/{regionId}` for a region, and `GET /api/v3/alerts/status` for a change counter. `GET /api/v3/alerts/regionHistory` covers the last 25 events and cannot stand in for a full month.

An anonymous request from the research environment received a Cloudflare HTTP 403 HTML block, outside the documented JSON API. This result establishes neither the provider's authenticated response nor a phone or local-network restriction. No authenticated fixture or confirmed numeric rate limit is available. The fallback needs a real response captured with its own key before enablement.

## Khmelnytskoblenergo schedule

The [current schedule page](https://hoe.com.ua/page/pogodinni-vidkljuchennja) returned HTTP 200 with machine-readable HTML. The relevant schedule is within the main content's post and uses paragraphs and line breaks for subqueues `1.1` to `6.2`. It includes the effective date, a section describing planned outage times, and plain-text time ranges that can end at `24:00`. This supplies an automatic schedule with no OCR required. Address spreadsheets on the page serve a different purpose.

[Daily forecast posts](https://hoe.com.ua/post/prognoz-gpv-na-30-listopada.html) provide a dated second representation. The example for November 30 was dated November 29. Tomorrow is available only once a separately dated schedule appears. The site does not promise a publication time. An [updated forecast](https://www.hoe.com.ua/post/prognoz-gpv-na-27-listopada.html) adds a separate 12:30 revision above the original schedule. [The operator confirms that updates can occur several times per day](https://www.hoe.com.ua/post/chomu-grafiki-zminjujutsjapo-kilka-raziv-na-den.html). Apply explicit additive sections to the base schedule and do not treat a replaced section as additive. Prefer the correct effective date, keep the fetch time, and never interpret missing or unrecognized intervals as a confirmed empty schedule. Manual entry remains available. Power at a location is inferred from the schedule.

## Queue by address

The [public queue form](https://hoe.com.ua/shutdown/queue) exposes same-origin requests in its own JavaScript. The settlement and street pickers returned HTTP 200 JSON for public city and street searches. The form advertises `GET /settlements/`, `GET /streets/{settlementId}`, `GET /houses/{streetId}`, and `POST /shutdown-queues` with form fields `streetId` and `house`. The first two are search lists; the house list is JSON and the final response is HTML according to the JavaScript. The published form is a website interface with no public API stability promise.

The full chain was run end to end against a public street (a city-centre street, house 1, then 5А) with the `X-Requested-With: XMLHttpRequest` header the page's own script sends: `GET /settlements?term=`, `GET /streets/{settlementId}?term=`, `GET /houses/{streetId}` and `POST /shutdown-queues` returned HTTP 200. The answer is an HTML notice with the hourly-outage subqueues in a `<strong>` element: one building answered `3.1`, another `3.1, 6.1, 6.2`. A house the operator does not know answers with an error page. The app asks the same four questions from the Subqueue page, sends only what the owner types, stores nothing, and when a building has several subqueues it asks which one is the owner's instead of choosing. Manual selection stays. Fixtures: `testdata/hoe/houses-heroiv-maidanu.json`, `testdata/hoe/shutdown-queues-multiple.html`.

## Capture status

- Real HTTP fixtures: unauthorized alerts.in.ua response, official SDK excerpt from a captured active-alert response, public schedule and update excerpts, and public settlement, street, house and queue responses.
- Documented examples: IoT v1 and v2 payloads for shape tests only.
- Pending: successful authenticated alerts.in.ua IoT and history payloads, a successful Ukraine Alarm payload.
- No warnings, notification delivery, or physical device behavior was tested in M1.

## Town names on the map

`assets/towns.txt` holds the 1,768 cities and towns that give Ukraine's oblasts, raions and hromadas their names (26 oblast capitals, 112 raion capitals, 1,630 hromada centres), with OCHA's own English spelling. It is generated by `scripts/make_towns.py` from the COD-AB admin capitals file (CC BY-IGO). The map shows oblast capitals first and adds the rest as it is zoomed.

## Alert history without a token

The statistics on the History screen come from the alerts.in.ua history when a token is set. Without one the phone records the alerts it sees itself: every poll says whether the owner's raion is under alert, and the public feed gives the raion's start time, so a span starts at the real start even if the app was closed. A span ends at the first poll that finds the raion clear. Kept for 90 days on the phone (`OwnHistory`).

### What the phone reads with the token (2026-12-10)

- The public feed stays the primary alert map. With a token the phone also reads `GET /v1/alerts/active.json` after each successful map refresh, at most every 25 seconds, with `If-Modified-Since`. That is at most 2.4 requests a minute, within the soft limit of 8 together with the History screen (one request an hour). HTTP 304 only renews the saved list's time; HTTP 429 pauses all alerts.in.ua requests for its Retry-After (30 s to 1 h). A failed read never clears the map.
- The home status and the alert notifications use both sources: an oblast or raion either source reports under alert is under alert, and the all-clear comes when both say so. If the public feed fails, the same `active.json` response draws the oblast and raion states instead. A rate limit from alerts.in.ua pauses only alerts.in.ua; the public feed keeps being read.
- A push from the relay makes the phone read both sources at once (5 seconds after its last read at the earliest), not at the next poll.
- Alert details add geographic coverage and source credit where available. An alert for an area cannot confirm an object or position from a publication.
- Location UIDs: `apps/alerts/src/main/assets/regions.txt`, built by `scripts/make_regions.py` from the [UID sheet](https://docs.google.com/spreadsheets/d/1XnTOzcPHd1LZUrarR1Fk43FUyl8Ae6a6M7pcwDRjNdA) linked in the API reference (27 oblasts, 126 raions, 1,469 hromadas). Hromada centres come from `places.txt`; 29 hromadas have none and fall back to their raion.
- Budget note: the limit is per IP. The relay runs on its own VM (docs/relay/SERVER.md: no WireGuard there), so its 6 requests a minute do not share the phone's budget. While the phone is on the owner's WireGuard server, the phone's requests count against that server's IP instead.
- Terms: the token stays on the phone (entered by the owner, never in the repository or logs). Nothing is archived beyond the current list (clause 7.4 needs consent for caching that emulates the service). alerts.in.ua is credited in About; shares of the map must carry the credit too (clauses 7.1, 7.2, 8.4). Not for critical use: the app is supplementary.

## Civil map updates (2026-12-20)

- Area log reads the same public-feed observations as replay from our relay's civil day file. It never reads the optional publication archive. The first and last timestamps are samples in Kyiv time. Missing district data in a partial oblast stays unknown. A gap above 30 seconds (configured replay tolerance) interrupts the interval even if both sides agree.
- Air Force opens the [public channel](https://t.me/kpszsu) listed by the [Center for Countering Disinformation](https://cpd.gov.ua/announcement/spysok-bezpechnyh-kanaliv-otrymannya-informacziyi/). On opening that tab or refreshing it, the device reads the public preview directly. Only text posts with the exact channel and a numeric post identifier are eligible. The screen links to each original. No redistribution licence is assumed. No archive, relay upload, extraction of positions, map markers or notifications from this reader.
- The external layer is optional. An installation with no explicit Reports choice makes no map or replay request for NEPTUN. A previous explicit choice is preserved. The relay continues serving that layer for clients that request it.

## Fused targets, version 3 (2026-12-22)

The NEPTUN-only feed of 2026-12-18 showed NEPTUN's snapshot as separate publications: no routes, no estimated motion, directions rounded to eight points and the layer off by default. The relay now runs its own channel fusion again (relay/Targets.kt with MonitorParser and Tracker, as on 2026-12-11) and adds NEPTUN as one source among the channels.

- NEPTUN is read every 5 seconds, the shortest interval its [terms](https://neptun.in.ua/api-terms) allow. Each track with a point becomes a report at `confirmedAt` (its dead-reckoning anchor, per the [developer page](https://neptun.in.ua/developers)) with `velocity` as heading and speed. Its track id keeps later reports on the same target however far it moved, two NEPTUN tracks never merge, and a target ends when NEPTUN drops its track unless a channel reported it in the last 15 minutes. `areaOnly`, `advisory` and destination rows keep no point and no extrapolated motion.
- Weight: NEPTUN counts like an intelligence channel (2). The Air Force or a score of 4 is high confidence, 2 is medium, so NEPTUN alone is medium and NEPTUN plus one regional or intelligence channel is high.
- `targets.json` version 3 has the version 1 fields plus `est` (where the target can be by now, from its last place along its course at its measured or usual speed, only 30 s to 12 min after the last report and only for drones and cruise missiles) and `speed`. `provider` is NEPTUN while NEPTUN data is in the file. Version 3 is new so that the released app, which has no such link for channel feeds, rejects the file instead of showing NEPTUN data without credit: deploy this relay only after the matching app is installed.
- Live measurements (2026-12-22, three 25-minute runs on a GitHub runner, `Measure targets` workflow): NEPTUN's `heading` matched each track's own movement within a degree, also where `velocity` was absent, so it is used whatever its confidence. Channel courses taken from compass words disagreed with the targets' own routes, so the course now comes from NEPTUN (last 3 minutes), then the route, then the way to a named destination, and a compass word last. Showing the newer of a place and a destination made marks jump back and forth, so the position is always the last place reported. Targets only the channels reported, below high confidence, were mostly front-line reports NEPTUN did not track; the app lists them but does not draw them.
- The map draws each target at its estimate or last place, turned to its exact course, with the reported route as a dotted line, a dashed step from the last report to the estimate, a ring where it is said to head, fainter when weaker or older, and its group size as a badge. The layer is on unless the owner turned it off.

## How the Android app presents channel reports

Civil warnings and channel reports are separate. The app stores the civil provider with the cached reading. Older cache entries can lack that attribution. The optional reports list has its own timestamp, channel information and error state. A failed refresh clears the list. The UI also hides reports when the report snapshot is older than two minutes by the display clock or the civil reading is stale. The clock advances once a minute.

Version 2 reads the [NEPTUN public feed](https://neptun.in.ua/developers) and keeps the latest active publication for each ID. The report total counts each ID once. Categories, badges, the map/list split and course totals count distinct publications. A positive source size is shown beside the relevant row. A total of those sizes is shown separately only when every row has a positive count. Absent or zero counts mean unspecified according to the [provider documentation](https://neptun.in.ua/developers) reviewed on 2026-12-20. The [terms](https://neptun.in.ua/api-terms) require a link next to the data. Neither the provider nor this comparison guarantees real-time agreement. The public type `uav` can cover multiple categories on the provider's website. The group total, number with a direction, number with a map point and number of visible symbols can all differ. Overlapping symbols share a badge. A combined arrow only appears when their published directions agree. A hollow symbol indicates that no single direction is shown. Selecting one report shows its own published direction in the card. A group with mixed types uses a neutral count. Its arrow stays hidden when a member lacks a direction or the directions differ. Reported group sizes are estimates and separate IDs may refer to the same event.

Offline comparison (computed from the synthetic GalleryTest case, 2026-12-20). Four publications contain counts of three, unspecified, unspecified and two. The previous fallback yielded seven objects. The new summary says four reports, two without a count. Two reports have a position in this fixture and two only appear in the list. The two reports at the same test point share a badge for two publications. No live positions were collected for comparison.

A destination can carry an estimated direction without an observed position. The relay retains a valid published heading at medium or high confidence, including zero for north. It withholds coordinates and nearby notifications for destination-only reports. Region-only reports and advisories have neither pins nor arrows. The map, list and replay name no provider; see the credit note below. No course is inferred from successive updates.

Credit. NEPTUN's [terms](https://neptun.in.ua/api-terms) ask for a visible link next to the map or data. On 2026-12-22 NEPTUN's admin answered the owner (Telegram, "Написати адміну"): an app used purely for personal use and not distributed anywhere may credit NEPTUN in its settings instead of on the map screen. This app is only for its owner's phone and is never distributed, so the credit is one line in Settings > About ("Data: NEPTUN") and the map shows none. This permission covers personal use only: anyone who shares, publishes or distributes the app must put the link back next to the map.

`NeptunTest`, `MapReportsTest` and `GalleryTest` exercise the current format. The dated relay notes below describe the earlier pipeline.

## Monitoring channels on the relay (targets.json), 2026-12-11

The Air Force channel alone posts a few movements an hour: on the night of 2026-12-11, 6 in the hour to 02:38 while the 88 monitoring channels NEPTUN lists at neptun.in.ua/dzherela posted about 150 lines that place a target. The relay now reads those channels (relay/src/main/resources/monitor-channels.txt: the Air Force, two intelligence channels, 63 regional observers with their oblasts, 21 aggregators; UkraineAlarmSignal is left out, it relays alert status only) and folds them into targets (core/sources, MonitorParser and Tracker); the phone reads the result.

- Reading: each channel's public preview, `https://t.me/s/<channel>?after=<last post>` (about 20 KB when nothing is new), the Air Force and the two intelligence channels every 15 s, regional observers every 40 s, aggregators every 60 s; a 429 pauses all of them for its Retry-After. Posts of the last 90 minutes are kept in memory, nothing on disk.
- A line is a report when it places a target (a word of movement: на, курс, повз, через, від, біля, в районі, also in Russian) and is not alert status, an all-clear, a result, a ballistic launch warning without a place, a request for money or a link. Slang is read ("реактив", "РБпЛА", "Герань-5", "турба" are jet drones; "мопед", "герань" drones; "КАБ" bombs). "2х", "6 реактивних", "дві" are counts; "15 хв" is not. A line with no kind takes the channel's last kind within 20 minutes. "Чернігівщина:" above lines places them in that oblast; a regional channel's own oblasts choose between two places of one name.
- Places: the app's places.txt, then villages.txt (53,182 names of 33,121 places from GeoNames UA, city sections included, Ukrainian and Russian spellings, CC BY 4.0, built by scripts/make_villages.py) for a word right after a preposition only, and only when the post's oblast or the place before it decides between villages of one name.
- Fusion: a report joins a target of a compatible kind when it is within 30 km of where the target was or was heading, names the target's place as where it came from, or, within 6 minutes, lies within reach of its speed (at most 70 km); lines of one post are separate targets. A line copied word for word by another channel is one source (the weightiest that posted it). Weights: Air Force 3, intelligence and regional 2, aggregator 0.5; shown at 1 or more, so an aggregator alone is not shown. High: the Air Force or 4 and more; medium: 2 and more; low otherwise. A target lives as long as its kind flies since its last report (jet drone 20 minutes).
- What leaves the relay: kind, count, place name and coordinates, heading, destination, confidence, the channel names that reported it, first and last report time, the last six places. Never the text of a post. The phone still applies TargetRules (alert map, stand-downs of the Air Force channel, life of the kind) and falls back to reading the Air Force channel itself when targets.json is older than two minutes or does not answer.
- Measured against NEPTUN's public API (`/api/v1/threats`, read once a minute for comparison only) from 00:50 to 00:52 UTC: NEPTUN 26 to 27 targets, the relay's fusion 24 to 27; 24 of NEPTUN's 26 to 27 lie within 40 km of one of ours, 16 to 17 of ours within 40 km of one of theirs. NEPTUN read "15 хв до Шостки" as fifteen drones; this reading does not.
- Added on 2026-12-11 after the first night: PpoUARadar, deraketaua and mon1tor_ua (national, they also name places in Khmelnytskyi oblast) and Khmelnytskyi LIVE (khmlv, regional for oblast 3). An arrow ("→Народичі/Овруч (2х)") is a direction. A village is looked up in the oblasts the line names and those its channel watches, and beats a town elsewhere that only shares its stem. The Air Force's all-clears ("Відбій загрози БпЛА") end the relay's targets of that kind.
- Tracking, from 2026-12-11 13:00 (asked by the owner: follow a target and its route, do not make a new one each time a channel reports it later): a target keeps every place reports put it at (its route, up to 40 places) and where it heads. A report fits a target when it is near where the target can be by now (from its last place towards where it heads, at its kind's speed, for at most 20 minutes), near where it heads, near a place it passed in the last 12 minutes (a late channel: a source, not a step back), when the target's last place is where the report says it came from, or, with no way known yet, within the target's reach plus a penalty; the best fit within 30 km wins. Two targets join when, where they are by now, they are within 20 km and fly the same way (within 40 degrees) or to the same place: a group flying together; when one post had named them at two places the counts add up, otherwise the larger stands. Measured on the night corpus (33 rounds, 00:38 to 01:42 UTC): 301 targets begun, 811 reports moved one, 47 only confirmed a place passed, 6 joins.
- Known gaps: city districts (Zaporizhzhia's "Кічкас", "Бомбей", Dnipro's "Авіаторське") are not places yet; a post edited after it was read is not read again; no Khmelnytskyi-only channel is known (NEPTUN lists none either).

## Dedicated relay measurements, 2026-12-08

| Source | Measured HTTP result and elapsed time | Delivery decision |
|---|---|---|
| Public regional alert feed | curl GET 200 in 61 ms, then 304 in 128 ms using its Last-Modified. Python urllib default agent received 403 in 132 ms. | Validate with the production HTTP client. Cache only after successful parsing. |
| Ukrenergo public preview | GET 200 in 150 ms | Reachable for civilian grid notices. |
| Operator schedule, December 8 daily post, queue form | GET 200 in 291, 571, 318 ms respectively | Reachable. These measurements cover HTTP only. Keep address lookup directly on the phone. |
| alerts.in.ua and optional UkraineAlarm | No authenticated server measurement | Keep existing on-device access. No owner credential was transferred. |

Known gaps: server-side schedule parsing and continuous source availability have not been measured.
Deployment follow-up: the production Kotlin client successfully parsed the regional feed on the dedicated server on 2026-12-08. The collector then committed a regional observation and freshness timestamp to SQLite.
