# Timetable import

The Classes tab shows a semester timetable. Import a new one in Settings, Timetable, either from a file or by pasting text. Alerts accepts two forms.

## JSON (version 1)

```json
{
  "version": 1,
  "group": "KI2-23-4",
  "term": { "start": "2026-09-01", "end": "2026-12-20" },
  "numeratorWeekStart": "2026-09-14",
  "friday": { "first": "2026-09-04", "cycle": [1, 2, 3, 4] },
  "bells": { "1": ["08:00", "09:20"], "2": ["09:35", "10:55"] },
  "lessons": [
    { "day": 1, "pair": 2, "weeks": "every", "kind": "practice",
      "subject": "English for professional purposes", "room": "4-333", "teacher": "Surname I.I." },
    { "day": 1, "pair": 3, "weeks": "numerator", "kind": "lab",
      "subject": "Computer networks", "room": "1-113", "teacher": "Surname I.I." }
  ]
}
```

- `numeratorWeekStart` is any Monday of a numerator week; weeks then alternate.
- `weeks` is `every`, `numerator` or `denominator`. `kind` is `lecture`, `lab` or `practice`.
- `day` is 1 (Monday) to 5 (Friday); `pair` is a key of `bells`.
- `friday` is optional. Use it when Friday repeats other weekdays in turn: `cycle` lists them, starting with the weekday that `first` follows. Without it, lessons with `day` 5 are used.
- `room` and `teacher` may be empty.

A file that does not validate is rejected with the reason and never replaces the current timetable.

## The timetable page

The single page timetable (`rozklad.html`) whose script holds `BELLS`, `S`, `ANCHOR`, `FRI_ANCHOR`, `TERM_START` and `TERM_END` is read directly; a fixture is in `testdata/timetable/`.

## Asking an assistant

Paste the new schedule (a photo, a spreadsheet or text) into an assistant together with the JSON above and ask it to fill in the same structure. Paste the result into Alerts.
