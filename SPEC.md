# Alerts: product and design spec

The owner's air raid alerts and power outage schedules for Khmelnytskyi, on his Pixel 10 Pro XL.
This file says what the app is. [PLAN.md](PLAN.md) says in what order to build it and how each
step is proven.

UI text is English. Never put U+2013 or U+2014 in any file, string or commit message; use a plain
hyphen.

## 1. Product

Alerts warns before things happen: an air raid alert in the owner's oblast, a power outage in 30 and
10 minutes for his queue, and a reminder to charge when an outage is coming and the battery is low.
It shows a map of alerts across Ukraine, today's and tomorrow's outage schedule, and the history.

- Name **Alerts**, package `ua.olex.alerts`, repository `DKurocl/alerts`.
- Region: Khmelnytskyi oblast, city Khmelnytskyi, power supplier Khmelnytskoblenergo (hoe.com.ua).
  Other regions selectable later, but everything is built and tested for this one first.
- minSdk and targetSdk per the pixel-apk skill, arm64-v8a only.
- Releases `alerts-v<versionCode>`, signed with the owner key, Obtainium (`^alerts-`).
- One owner-operated relay for regional civil alerts. No accounts, analytics or ads. The relay reads the public sources in section 2 and uses Firebase Cloud Messaging HTTP v1. A configured phone registers with Firebase and subscribes to its regional topic. Keep server credentials off the phone.
- Alerts is a convenience, not a replacement for official warning systems. The About page says so
  in one sentence, and the app never claims a delivery guarantee it has not measured.

## 2. Sources (verified in M1 before any UI depends on them)

| Data | Primary source | Notes |
|---|---|---|
| Air raid alerts | alerts.in.ua API (`/v1/iot/active_air_raid_alerts_by_oblast.json` for cheap polling, `/v1/alerts/active.json` for detail, history per region) | Needs the owner's free token, entered in Settings and kept in Keystore-encrypted storage. Respect its rate limits. |
| Alerts and raions | vadimklimenko.com/map (public JSON, 126 raions) | The default, so alerts work from the first launch. alerts.in.ua with the owner's token is the backup, and gives the 30 day history. |
| Grid and public reports | Ukrenergo, relay and Air Force channel previews | Publications are unverified and never drive an air alert notification. |
| Alerts fallback | ukrainealarm.com API | Only if alerts.in.ua is unreachable; also needs a key. |
| Outage schedule | Khmelnytskoblenergo (hoe.com.ua): the schedule by queue and sub-queue for today and tomorrow | M1 must find a machine-readable form (JSON, HTML table). If the supplier publishes only images, do not OCR-guess: use the manual schedule (below) and report it. |
| Queue lookup | hoe.com.ua "find your queue" by address | If it cannot be called reliably, the owner picks his queue from a list. |

Every source is wrapped in one interface per data type, with recorded sample responses checked in
under `testdata/` and parser tests against them. A changed format fails the parser tests in CI with
a clear message, never silently shows wrong data. Each value on screen carries its source and the
time it was fetched; data older than its validity says so in words.

**Manual schedule**: the owner can enter or edit his queue's outage hours for a day, or paste the text
of a schedule post (from the supplier's site or channel) and the app parses the times from it. This
always works even when no source does.

## 3. Delivery and battery

Push is the intended default in builds with a verified relay and Firebase configuration. Released polling-only builds default to Live. Keep existing installations on the owner's selected mode. The owner chooses the mode in
Settings; the cost of each mode is measured in M6 and shown next to it in Settings.

| Mode | How | For |
|---|---|---|
| **Push** | The relay sends a collapsible FCM refresh hint when the set of raions under air alert in Khmelnytskyi oblast changes. The phone checks current data against its selected raion. Periodic checks also read the HTTPS heartbeat. No permanent notification. | A configured device with Google Play services. |
| **Live** | A foreground service of type `specialUse` with one ongoing low-priority notification, checking the public feed every 30 s (45 s in smart quiet periods), with a partial wake lock only for the request itself. | Frequent checks when Android allows network access. |
| **Saver** | WorkManager every 15 min (Android's minimum), no service. | Schedules and a rough alert state. |
| **Off** | Only when the app is open. | |

- A nearby alert has its own notification. An unchanged reading does not repeat it. Adding a raion updates the list, removing one updates the visible notice quietly. A home warning replaces the nearby notice. A local all-clear lists remaining nearby alerts in a single message. A push never decides the warning by itself. If a fresh hint beats the public feed, the worker can retry twice. A skipped or failed check keeps the bounded retry path.
- Restore the selected mode on opening Alerts, boot and app update. Removing the optional backup token preserves that mode. A fresh reading after a gap can notify a change from the last known home state. When monitoring first finds an active home alert without a recent baseline, it reports an alert in effect without a start timer.
- Outage reminders are exact alarms (`setExactAndAllowWhileIdle`) set from the cached schedule; no
  polling is needed for them. Schedules refresh every 2 hours in Live, every 15 min worth of jobs in
  Saver, and on app open.
- An alert start and end are high-importance notifications with their own channel and sound; the
  owner may pick the system "alarm" stream so they sound in silent mode (opt-in, off by default).
- Charge reminder: when an outage starts within 2 hours and the battery is under a threshold
  (default 50%), one notification "Outage at 14:00, battery 40%. Charge now."

## 4. Screens

Bottom destinations in order: **Now**, **Map**, **Power**, **Classes**. System Back returns to Now from another top-level destination. Settings opens from Now. Classes has a shortcut to timetable settings.

Local reads distinguish loading, failure and a successful empty result. Settings load before a home raion is shown. Now can show the home status during a schedule read. Power, its statistics and Alert history wait for their respective data and offer Retry on a first-read failure. A failed subscription after a successful read keeps its last value and offers a retry. A disconnected local civil alert subscription marks the last status as cached until a new reading arrives. Returning to the activity and the local-day observer share the three-minute automatic schedule refresh interval. A new Kyiv calendar day gets a fresh check.

The Reports list distinguishes a source that has never been read from a list with no current reports to display. The legend explains that a disappearing marker leaves the outcome unknown. Live and archived report titles omit numerical object estimates because separate reports may describe the same event. Replay labels these entries as archived reports.

In Map details, Open alert source opens the provider of the displayed regional snapshot. When current local detail comes from another provider, Open local alert source links to alerts.in.ua separately. Cached and incomplete regional readings have explicit labels, including when the list is empty. The Alerts tab searches the bundled town names offline. Selecting a result centres its location and selects its containing civil alert area when known. Double tap zooms in around the tap. The country button restores the overview.

A separate 1x1 Home alert widget shows a symbol and short status for the home area, opens Now, and distinguishes nearby, yellow, alert, no alert, missing and stale readings. It shares the cached snapshot and update triggers without a periodic refresh. The status widget offers a narrow text layout, a compact layout with a status symbol and a full layout. A cached reading has a dedicated check time. A local yellow alert uses amber with the local warning icon and keeps the Quick Settings tile active. A nearby alert uses a radar icon. Full information remains in the accessibility description.

The launcher offers separate country and home oblast civil map widgets. They draw the saved observation, label its date, time and source, and open Map on tap. Neither requests data or schedules a periodic update.

At close zoom, OCHA hromada borders appear over the reported district or oblast state. Map details searches hromadas and towns offline. Community borders alone do not indicate a separately reported alert.

Map replay opens from the toolbar menu. It requests the relay's rolling day of public civil observations only on entry or retry. The slider and play/pause select historical time. Only adjacent samples up to 30 seconds apart are bridged, matching the collector. Longer gaps and the unobserved tail say "No observation at this time". Incomplete regions are labelled and never imply an all-clear. Playback stops at the latest observation. Now and Back return to the live map.

The scrollable map legend puts labelled swatches first and credits the OCHA boundaries. Unknown areas use a separate neutral fill on the map, replay, widget and export. A missing oblast reading stays unknown for its districts unless a district alert is reported explicitly. The export labels missing data when shown. Place names scale with system type and skip collisions. Red is the scheme error colour in the light theme and a strong red (#E5383B) in the dark one; yellow is a strong amber (#F5A524), edged darker (#AD7000) on light land. The two levels are at least 23 apart in OKLab, 18 for deuteranopia. An unspecified active level uses the red. Both the map and its export use these colours, and the export carries a legend of the ones it shows. Fixed oblast IDs do not establish territorial control. The map displays civil alert state only.

- **Now** shows the home raion status, source problems and check time. The start time must refer to a fresh local observation. A stale response appears under an unknown status. Invalid credentials link to the token editor. The agenda foregrounds every active class and outage. If none is active, it foregrounds all events at the earliest upcoming time and shows the countdown. The remaining events follow in chronological order. Clock columns use the measured width of tabular figures and expose the range as a single phrase. Each card opens today's detail, while ordinary tab taps restore the previous visit. The power chart belongs to Power. Compact layouts stack the time and retain the subject. At 200% text in narrow windows the Classes tab is abbreviated to Class.
- **Map** uses the family spatial motion for camera changes and jumps directly in power saver or with animations disabled. It uses the canvas for all 126 raions and 27 oblasts. The header labels the civil alert check time and credits alerts.in.ua where used. A narrow screen, large text or cached reading moves the caption below the toolbar so it can wrap. Published reports sit in a separate Reports list with their publication age and the channel read time. Information pins identify specific place mentions. Reports start enabled, respect the saved switch on both maps and disappear when readings expire. Replay lists unverified mentions as text below the civil alerts. Aircraft, routes and object counts are hidden. The initial home camera is set at layout measurement. Above the map, a row names the home raion in the Now card's fixed tones (amber for a local yellow level, red for red or unspecified local alerts, a warning triangle for both, amber with a radar symbol for one elsewhere in the oblast, green when calm) and gives the reported local start time when available. The Now status opens the home map. The map names Home separately, gives more space to the canvas, and pairs a selected place with one summary opening the full oblast list. Search sits beside More options in the toolbar. The viewport toggle and legend remain on the map. On portrait screens at least 380 dp wide and 700 dp high with a font scale up to 1.15, the regional list opens from the count between those controls when data is current and complete. Otherwise a full summary stays below or beside the map. Neighbouring cards have 8 dp gaps. Zoom and pan survive a tab switch. On short screens the map and summary scroll together. Search ranks exact names before prefixes and substrings across towns and hromadas. A town pin names its raion status. A selected hromada shows its outline without inheriting a district reading. The full list keeps level, coverage and duration, using the start date from a week onward. Replay time stays beside the map title. Zoom, selection, the existing report layer and the share action remain available. Map details replaces the map canvas and header with a single page. Its civil warning list uses grouped family rows with a level dot. Back restores the map view. Place names (oblasts, then towns as the map zooms) default to hidden and the Alerts list remembers the display preference. The toolbar menu opens alert history, replay and sharing. Shared and interactive maps use the same civil alert palette. The shared civil alert map shows the national view, source and time. Bundled boundaries and licensing are unchanged.
- **Power** shows Today and Tomorrow, then the queue's day, scheduled clock time for the next change and scrubbable strip. Manual and cached schedules identify their source on Power and in the agenda on Now. The strip follows 23, 24 or 25 local hours. The strip only labels outage types present that day. Power describes scheduled availability. Power statistics opens from the toolbar. Schedule notices preserve the absolute date and resolve Today or Tomorrow when opened. Statistics shows scheduled availability over the recorded local days. The list and charts use the newest schedule for each day, splitting overnight intervals at midnight. Each hourly bar counts days with any planned outage during that hour, once per day. The personal percentage covers every available day in the chosen period. Subqueue averages and ranks use only dates shared by all participating subqueues. The comparison shows the number of shared days. Without shared dates it explains why no rank is available. Equal averages share a rank. Zero values have no bar. Chart labels scale with system text. The day switch stays visible. An active interval takes priority, followed by the earliest future interval. A possible outage remains explicitly labelled. The main card shows both endpoints. A single range replaces the arrow when space is tight. On a full-width screen, the subqueue action is next to the interval heading. On narrow screens and at large font scales it follows the strip. The gap between outage windows is a note above the schedule actions. Completed intervals fold into Earlier today, planned-only groups use a single label, and mixed groups name the kind on each row. Tomorrow reports missing schedules even before subqueue selection. Statistics place the recorded day count next to availability. When the next schedule is unpublished, an overnight interval shows its type, times and duration above the strip and in a single accessibility description. A general grid announcement directs the owner to their subqueue for times. Shared schedules use only operator data. Two equal columns pair the subqueues of each numbered group. Each tile lists exact clock ranges, with possible outages and missing publications in words. The export never reads the selected queue or marks the sender. Facts, grid updates, all queues, statistics, address lookup and manual editing are accessible from this screen. Address suggestions belong to the current query only. Lookup shows searching, empty or retry states and preserves the address on failure. The subqueue comparison announces expansion, shows availability when schedules are incomplete and brings the first rows into view on a tap. Statistics offers Show all when the current period excludes older records. Bars reflect the selected period immediately.
- **Classes** leads Today with the start time and time until the next class or the time remaining, subject, room, week type for that class date and any alert or outage note. A free day is announced once. Completed classes fold into Earlier today and the following list omits the class already shown. The next class uses the theme's card surface. A divider separates the scheduled outage note from the room and teacher. The progress wave for an ongoing class updates with elapsed time. The alert journal separates historical patterns from recorded alerts. Today and Week stay above the journal and Moodle shortcuts, with the last week available after term ends. The grade journal shows a sign-in action on first use, saved subjects first on later visits and grouped import and browser options. It opens the university portal on demand. After signing in, students can import the open subject or choose a local HTML file. The open portal recognizes the subject on page load and supports separate, aligned student and grade tables. The student selects their row and may remember the name for future unique matches. The semester journal list can refresh recognized subject links with the same authenticated session. Remembering the row also saves encrypted subject links locally. Only grades from the selected row are persisted. A new import replaces that subject. Removing saved grades requires confirmation and pauses automatic semester imports. A successful manual semester refresh can restore removed subjects and resumes automatic updates. Leaving an import cancels the current read. Moodle opens the university site. A time column anchors the agenda. Shared timetables omit group, teacher and room. Week preserves the repeating Friday and both numerator and denominator timetables.
- **Settings** includes silent comparison in the mode summary when enabled. Sound for other raions names its scope. Smart interval is shown for Live. About names the sources, the volunteer provider and data kept on the phone.
- **Alert history** under Map opens on the past week. Week/Month filters the summary and individual alert entries. Counts refer to records. Total time and the hourly distribution measure the union of their intervals clipped to the window. Repeated local hours share one bin. The chart identifies tied peaks and exposes durations to TalkBack. Both charts use scalable labels. The heading identifies the oblast or local phone record. The summary names its source. Recent records appear above the expandable Statistics section. The alert log precedes the long-term historical pattern. A phone-only record omits the percentage of the period under alert because coverage is unknown. Phone records explain how to get regional history and omit the hourly distribution chart. Individual alerts retain overlap with classes, and the scheduled outage archive lives in Power statistics.
- **Settings** groups delivery and reminders, then region and timetable, then app information. Pasted timetable text opens in a family editor sheet over the timetable settings. Both file and paste imports require review before replacing the previous timetable. Restoring the built-in timetable requires confirmation. The top-level Settings row flags blocked notifications. Air alerts groups delivery, sound, other areas and sources. A blocked permission or channel is shown first and replaces the test action with a path to Android settings. Below the alert controls, Quiet comparison posts civil warnings silently, logs the local posting time and lets the owner mark when they noticed a Pixel warning or enter its system date and time. The latest 48 entries stay on device. Air alerts identifies a blocked app permission or blocked channel and opens its Android setting. Server push subscribes to regional civil alert changes and retains scheduled backup checks. Live remains available during enrollment. Saver may be deferred while asleep. Detail pages retain delivery costs, permissions, data sources, token, alarm-stream opt-in and charge threshold.
- **About** explains the role of Alerts and directs the owner to official warnings, followed by version, sources and on-device storage.

## 5. System surfaces

- Quick Settings tile: compact alert status and the next scheduled power change or a short power status. Cached readings show the check time first. The accessibility description retains the full wording. The tile reads values from the cache in `onStartListening`.
- Widget (family style): all sizes lead with the alert state. The compact detail leads with the scheduled switch and clock time, or the last check when stale. The expanded card describes scheduled power, with clock times for planned changes. Updated when the poller sees a
  change or the schedule changes; never on a timer of its own.

## 6. Design

Exactly the family style in [docs/FAMILY-STYLE.md](docs/FAMILY-STYLE.md). Build every screen from the `:family` kit. Alert colours
come from the dynamic scheme's error and tertiary roles, so they follow the wallpaper and stay legible
in dark theme.

Every state designed: no token, source unreachable (last known with its age), schedule not published
yet, manual schedule, no queue chosen, notifications denied, exact alarms denied.

When relay freshness expires, show the last confirmed time, preserve the last known regional state, and offer the available local delivery modes. Missing heartbeats alone never clear an alert.
