# Layout decisions

Use the v1.1.0 Clock navigation shell, kit surface roles and Settings row hierarchy. Rule M has no majority for a new root-tab transition. Task-specific arrangements below are design decisions.

| Screen | First question | Arrangement and parts |
| --- | --- | --- |
| Now | Is there an alert here, and how fresh is that reading? | HeroCard with glyph, words, age and qualification. Next class in a FamilyRow, then the rolling power outlook, then context links. |
| Map | What does the last regional reading show? | PageScaffold keeps its map canvas and selection. The header carries the observation time and stale state. |
| Power | When is the next change for my subqueue? | Day selector, HeroCard and scrubbable day strip, a chronological FamilyGroup of intervals, then facts, comparisons and editing. |
| Manual schedule | Which day's times am I editing? | Date above the multiline field, save beside the draft. Preserve the provider fallback. |
| Power statistics | How much power was available this period? | Period selector above the power share and daily chart, then records and comparisons. |
| Classes | When and where is my next class? | Today or Week, HeroCard with time, subject, room and week type, then agenda rows. Keep warnings and power conflicts in words. |
| History | What happened in the selected week or month? | ConnectedChoice above StatGrid for count, total, longest and share. Hour chart and rhythm follow, then alert and outage records. |
| Settings | Are alerts and reminders available? | FamilyGroup for delivery and reminders, one for location and timetable, then app information. |
| Region, subqueue and raion | Which area or queue am I changing? | FamilyRow opens the relevant address search or ChoicePage. Selection is explicit and Back returns to the caller. |
| Air alerts, monitoring and token | Which sources and delivery mode are available? | Source rows, choice and text entry; preserve live, saver and off, measured costs and battery controls. |
| Reminders and charge | Which system permissions or thresholds need attention? | System access first, followed by power settings, SwitchRow and threshold ChoicePage. |
| Timetable and import | Which group is active and what can I edit? | Group and term, import actions, calendar export and repeating-week controls. Keep drafts while editing. |
| Outlook | What explains the estimate? | Preserve its explanation, source and history beneath the selected reading. |
| About | What does this app do? | HeroCard with purpose and official-warning guidance, then version, sources and storage. |
| Widget | Is there an alert and when does power change? | Compact prioritises state and next change. Expanded gives power, next outage and reading age. |
| Quick Settings tile | What is the current alert state? | State as the system label, secondary line for cached age, upcoming outage or power. The state icon and accessibility description carry the same meaning. |
