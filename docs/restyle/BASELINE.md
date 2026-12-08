# Alerts v72 review

Production source: 2799f13. The original CI run is [47547766335](https://github.com/DKurocl/alerts/actions/runs/47547766335). The v72-gallery branch adds fixtures to that source without changing production code.

Rule M counts each verified Expressive app once. The kit has no cross-app majority for destination transitions, press strength or a universal card size. The choices below use the kit's role-specific Clock and Settings observations. Weather, Calendar and Maps are task analogies, not additional measured votes.

| Surface | Visible issue in v72 | Design reference and decision |
| --- | --- | --- |
| Now | The next class name is truncated under the rolling hour strip. The source error occupies a separate card before the alert reading. | Put the observation, its age and its qualification together. Use wrapping Settings rows for the next class and outage. |
| Map | The empty state promises data on first answer even when the source is unreachable. The cached map has no persistent reading time. | Keep the canvas as the main surface. Put the age beside the regional reading, as a map detail. |
| Power | The hour strip needs scrubbing to read precise intervals. The personal schedule and comparison with other queues receive similar emphasis. | Follow a Calendar day view with an overview and a chronological agenda of labelled intervals. |
| Classes | The time until class follows the subject, teacher and room. At a glance the largest fact competes with week colour. | Follow Clock's next-event hierarchy: when first, then subject and room, with the week stated in text. |
| History | A model heat map precedes the selected period and its four measured results. | Put the selected period and readings first, as in a Settings usage breakdown. Keep the time-of-day detail below. |
| Settings | Region, delivery controls, timetable and app information form one continuous list. Denied reminder access is one line in its middle. | Use titled Settings groups to distinguish delivery, local schedules and app information. |
| About | Version occupies the first row, while the role of the app comes after its source list. | Lead with the app name and purpose. Keep sources and version in information rows. |
| Widget | On the compact widget, power occupies the only detail line even when the next outage time is known. | Give the next change a clock time. Preserve power and freshness in the expanded layout and spoken description. |
| Tile | The service always uses the app name as its label. A long subtitle can hide the outage time. | Let System UI draw the tile. Use the label for alert state and the subtitle for the next outage or current power. |

## Known gaps

The v72 CI screenshots are Robolectric renders. System UI owns the tile. The v72 run contains tile text assertions but no screenshot of the expanded Quick Settings panel.

## Later

No new reference recordings requested.
- Personal grade import: validate a consented, anonymized single-student export or a documented student API before building sync. Keep portal credentials, group records and session URLs out of the relay and public fixtures.
