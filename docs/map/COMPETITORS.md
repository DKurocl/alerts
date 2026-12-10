# Civil alert maps

Evidence reviewed 2026-12-09. A populated cell is seen in the linked publisher page, listing or identified source code, not measured on hardware. Install bands are published lower bounds, not a market ranking. Unknown includes untested and unavailable evidence. Weather and navigation columns cover map craft only.

| Capability | [Air Alert app](https://www.ukrainealarm.com) | [Ukraine Alarm web](https://map.ukrainealarm.com) | [alerts.in.ua web](https://alerts.in.ua/terms-of-usage) | [alerts.in.ua Android](https://play.google.com/store/apps/details?id=org.ukrzen.alertsinua) | [alerts.com.ua](https://alerts.com.ua) | [eTryvoga](https://map.etryvoga.com) | [Kyiv Digital](https://dsk.kyivcity.gov.ua/news/u-miskomu-zastosunku-kiiv-tsifroviy-zyavilasya-oflayn-mapa-ukrittiv) | Neptune | [Liveuamap](https://liveuamap.com) | [Karta Tryvoh](https://play.google.com/store/apps/details?id=trivogamap.in.ua) | [Q-Alerts](https://play.google.com/store/apps/details?id=ua.pp.qalerts.twa) | [MapAlertUA](https://play.google.com/store/apps/details?id=com.antoshkin.mapalertua) | [Jurfix](https://play.google.com/store/apps/details?id=com.jurfixgame.airraidmap) | [Google Maps](https://support.google.com/accessibility/answer/6396990) | [Pixel Weather](https://support.google.com/pixelphone/answer/15266029) | [Zoom Earth](https://zoom.earth) | [Alerts v146](../../apps/alerts/src/main/java/MapScreen.kt) |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| Play install lower bound | unknown | unknown | unknown | 500k+ | unknown | unknown | unknown | unknown | unknown | 1M+ | 1k+ | 100k+ | 100k+ | unknown | unknown | unknown | Obtainium release |
| Finest documented alert area | unknown | unknown | city names visible; alert geometry unverified | unknown | unknown | raion | unknown | unknown | unknown | raion | unknown | unknown | raion | unknown | unknown | unknown | raion |
| Civil alert types | unknown | air | air | unknown | unknown | air | air | unknown | unknown | air | unknown | air | air, artillery, street fighting, chemical, radiation | unknown | unknown | unknown | air alert |
| Encoding | unknown | red and yellow entries in opened legend | red and yellow counters | unknown | unknown | event type toggles and oblast/city labels | unknown | unknown | unknown | unknown | unknown | unknown | type hue and list | unknown | unknown | unknown | level fill and outline, home dot |
| Elapsed duration | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | widget timer | unknown | map/list | unknown | unknown | unknown | district duration if onset supplied |
| Start time | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | home since if supplied |
| Recently ended | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | time since all-clear | unknown | unknown | unknown | unknown | unknown | no ended tint |
| History | unknown | statistics control | unknown | unknown | unknown | events feed | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | history and statistics screen |
| Replay | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | bottom timeline (weather) | unknown | no map timeline |
| Reports distinguished from official status | unknown | unknown | monitoring sources labelled in terms | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | optional report clocks |
| Start/end first-seen delay | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | needs matched events |
| Offline behaviour | unknown | unknown | unknown | unknown | unknown | unknown | downloaded shelter map | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | bundled geometry, cached reading with check time |
| Place search | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | no search control |
| Location use | unknown | manual place pin | unknown | unknown | unknown | My location control | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | configured home district, no GPS read |
| Tap details | unknown | unknown | unknown | unknown | unknown | unknown | shelter details and feedback | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | selected area card with state and optional duration |
| Legend or words | unknown | named levels | counters named in words | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | text list | unknown | unknown | unknown | level words in detail list |
| Light and dark | unknown | unknown | light/dark control | unknown | unknown | auto, light, dark | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | system scheme |
| Colour vision testing | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unmeasured |
| Large text | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | Compose text, overflow unmeasured |
| Map widget | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | status widget, no map bitmap |
| Open time | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unmeasured |
| Pan/zoom frame times | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unmeasured |
| Screen-off battery | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unmeasured |
| Ads | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | no ad surface in map code |
| Trackers | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | runtime traffic unmeasured |
| Account required | unknown | unknown | map opens without sign-in | unknown | unknown | map opens without sign-in | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | unknown | civil map opens without sign-in |
| Interaction reference | unknown | unknown | manual refresh, mini-map, collapse header | unknown | unknown | zoom buttons, map/feed/settings, share and screenshot | unknown | unknown | unknown | unknown | unknown | unknown | unknown | one-handed zoom | pan and scrub time independently | unknown | pan, focal pinch, double tap, home zoom |

## Browser observations, 2026-12-09

Chromium opened all five requested origins using a 412 by 915 CSS pixel viewport (configured dimensions). Ukraine Alarm opened its civil legend with both named levels. Alerts.in.ua showed separate level counters, a theme switch, city labels and mini-map mode. eTryvoga settings exposed base-map styles, event filters and separate oblast and city label controls. Its map carried attribution. No location permission was granted. alerts.com.ua displayed a 404 page at the requested root. Liveuamap stopped at the browser verification page. Neither result establishes which features those products implement.

The Alerts column describes the release code in MapScreen.kt, HistoryScreen.kt, ShareImage.kt, AlertsRepository.kt and the app widget implementation. Runtime timing, network tracking and colour-vision results require measurements.

## Where competitors lead

Kyiv Digital documents shelter lookup offline and feedback from a shelter sheet. Jurfix exposes the hazard name in a list as well as its colour. Q-Alerts documents a timer after stand-down. Pixel Weather preserves the map while the user explores time. Comparable device measurements are missing for the other products.

## Opportunities to test

Can a reader distinguish stale, recently ended and never checked in grayscale? Can they restore live time after replay without losing the selected place? Unknown cells cannot establish a market first.

## Phone evidence requested

For the official app and Alerts on the same Pixel, retain notification history and Alerts diagnostics across the same three days (requested observation period). Include missed deliveries and periods with the phone offline. For each installed competitor, a suggested one-minute recording covers a cold open, selecting the same region, airplane mode and returning online. Hide exact location and personal notifications. Battery and frame times require diagnostics rather than video.

Only the physical Pixel can establish receipt during its actual overnight idle, battery cost for this installation and frame timing at its selected refresh rate. Requested: official app and Alerts notification histories over the same three days, battery usage before and after one screen-off night per mode, and a 30-second pan/zoom trace per app. Durations are proposed protocols. Collect the frame trace without screen recording to avoid recorder overhead. Browser challenges and missing web routes are separate access gaps.
