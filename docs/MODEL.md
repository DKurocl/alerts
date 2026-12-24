# The outlook model

The app keeps an estimate of the chance that an alert starts in the owner's raion within the next hour. It sorts calm hours into low and raised risk,
and Live mode checks less often in a low one. This is what is behind it, how it was checked, and where it is weak.

## What it is

A small logistic regression with ten inputs, trained offline by [`scripts/train_model.py`](../scripts/train_model.py) on the official alert
history ([Vadimkin/ukrainian-air-raid-sirens-dataset](https://github.com/Vadimkin/ukrainian-air-raid-sirens-dataset)), one head for each of the
three raions of Khmelnytskyi oblast and one for the oblast. It is shipped as [`predictor.json`](../apps/alerts/src/main/assets/predictor.json), under 4 KB.

- **Asked:** if no alert is running in the raion now, will one start in the next 60 minutes?
- **From the live map:** whether each of the five neighbouring oblasts is under alert, how many of the six oblasts beyond them are, and how many oblasts in the country are.
- **From the phone's own record:** how many alerts a day there were at home over the last 7 and 28 days, and how long ago the last one ended.
- **Trained on:** a moment every 10 minutes from January 2025 to the end of the data, weighting recent months more (half life 150 days).
- **Duration:** a table of how much longer an alert lasts once it has lasted a given time, from the last twelve months of alerts in the oblast.

A phone that has recorded fewer than 28 days fills the rest with the rate the data ended with.

## Why the phone's record is in it

The file before this one (data to 7 September 2026) had only the clock and the map as inputs. In November alerts here became about nine times as
frequent as in summer, and it could not know. On 6 to 23 December, which neither model saw, over the three raions:

| | Said on average | Happened | Brier score |
|---|---:|---:|---:|
| The file before | 3.7% | 12.9% | 0.1155 |
| This model | 9.0% | 12.9% | 0.1047 |

That is 9.3% less error (95% interval 4.1% to 13.6%). For Khmelnytskyi raion alone it is 6.5%, and 18 days are too few to be sure of that one: the
interval runs from -1.2% to 12.5%. The gain is in the percentages. The order in which moments are ranked hardly changed.

The same inputs trained only on data to 7 September and scored on 15 November to 5 December said 11.8% where 10.7% happened, so the record
carries the model through a change of pace. That period was used to choose the inputs, so it is a sign and not a proof.

## Data that is missing or wrong

- The official history has no alerts from 7 September to 31 October 2026 and from 29 August to 2 September. The script finds such stops and leaves them out, with a day either side.
- Away from the front, a row over a day long is a missed all-clear. The volunteer history in the same repository shows no alert at those hours. Such rows are cut to one hour.
- Until August 2025 alerts were declared for whole oblasts. They count for every raion. The script before this one took them for no alert.

## How it was checked

The scored model never saw the last 18 days. It is compared with the share of moments followed by an alert over the 14 days before, a forecast that needs no
model. The Brier score is the mean squared error of the stated chance, the AUC the chance that a moment followed by an alert was ranked above one that was not (0.5 is a coin toss).
Intervals resample whole days, because moments ten minutes apart are not independent. Inputs and half life were chosen on 15 November to 5 December,
before the last 18 days were looked at. Afterwards the way the data gaps are counted was corrected once; the pooled score moved from 0.1049 to 0.1047.

<!-- tables -->
Data to 2026-12-23. Scored: 2026-12-06 to 2026-12-23. Not in the data: 2026-08-28 to 2026-09-03, 2026-09-06 to 2026-11-02.

The three raions together: Brier 0.1047 against 0.1122 for the 14 day rate, +6.7% (95% interval +1.6% to +12.1%). Said 9.0%, happened 12.9%.

### oblast

Held out: 2092 calm moments, 87 alerts; an alert followed within the hour 21.0% of the time.

| Forecast | Said on average | Brier score (lower is better) | Log loss (lower is better) | AUC (higher is better) |
|---|---:|---:|---:|---:|
| model | 14.3% | 0.1555 | 0.4905 | 0.723 |
| rate of the 14 days before | 21.0% | 0.1676 | 0.5189 | 0.472 |

Brier skill over the 14 day rate: +7.2% (95% interval -0.0% to +16.2%).

Below 10% (1184 moments) an alert followed 10.9% of the time; at or above it (908 moments), 34.2%.

| Said | Moments | Average said | Actually happened |
|---|---:|---:|---:|
| 0% to 5% | 533 | 3.9% | 6.8% |
| 5% to 10% | 651 | 7.2% | 14.3% |
| 10% to 20% | 483 | 14.0% | 26.9% |
| 20% to 35% | 203 | 25.8% | 37.4% |
| 35% to 50% | 122 | 42.3% | 45.1% |
| 50% to 100% | 100 | 59.6% | 50.0% |

### Хмельницький район

Held out: 2215 calm moments, 59 alerts; an alert followed within the hour 13.4% of the time.

| Forecast | Said on average | Brier score (lower is better) | Log loss (lower is better) | AUC (higher is better) |
|---|---:|---:|---:|---:|
| model | 9.8% | 0.1114 | 0.3779 | 0.715 |
| rate of the 14 days before | 13.0% | 0.1169 | 0.3980 | 0.470 |

Brier skill over the 14 day rate: +4.7% (95% interval -1.2% to +11.1%).

Below 10% (1637 moments) an alert followed 8.7% of the time; at or above it (578 moments), 26.6%.

| Said | Moments | Average said | Actually happened |
|---|---:|---:|---:|
| 0% to 5% | 1073 | 3.2% | 5.7% |
| 5% to 10% | 564 | 6.9% | 14.5% |
| 10% to 20% | 282 | 14.1% | 22.7% |
| 20% to 35% | 161 | 27.0% | 27.3% |
| 35% to 50% | 98 | 41.7% | 31.6% |
| 50% to 100% | 37 | 55.1% | 40.5% |

### Кам'янець-Подільський район

Held out: 2362 calm moments, 35 alerts; an alert followed within the hour 8.0% of the time.

| Forecast | Said on average | Brier score (lower is better) | Log loss (lower is better) | AUC (higher is better) |
|---|---:|---:|---:|---:|
| model | 7.0% | 0.0712 | 0.2603 | 0.734 |
| rate of the 14 days before | 9.8% | 0.0742 | 0.2812 | 0.528 |

Brier skill over the 14 day rate: +4.0% (95% interval -3.9% to +10.1%).

Below 10% (1896 moments) an alert followed 5.1% of the time; at or above it (466 moments), 20.0%.

| Said | Moments | Average said | Actually happened |
|---|---:|---:|---:|
| 0% to 5% | 1600 | 2.7% | 3.8% |
| 5% to 10% | 296 | 6.8% | 12.2% |
| 10% to 20% | 240 | 14.7% | 19.6% |
| 20% to 35% | 172 | 26.4% | 19.8% |
| 35% to 50% | 48 | 38.9% | 20.8% |

### Шепетівський район

Held out: 2155 calm moments, 72 alerts; an alert followed within the hour 17.7% of the time.

| Forecast | Said on average | Brier score (lower is better) | Log loss (lower is better) | AUC (higher is better) |
|---|---:|---:|---:|---:|
| model | 10.3% | 0.1345 | 0.4464 | 0.738 |
| rate of the 14 days before | 15.4% | 0.1491 | 0.4815 | 0.473 |

Brier skill over the 14 day rate: +9.7% (95% interval +2.1% to +18.6%).

Below 10% (1453 moments) an alert followed 10.3% of the time; at or above it (702 moments), 33.1%.

| Said | Moments | Average said | Actually happened |
|---|---:|---:|---:|
| 0% to 5% | 1050 | 2.8% | 7.1% |
| 5% to 10% | 403 | 7.1% | 18.6% |
| 10% to 20% | 369 | 13.8% | 24.7% |
| 20% to 35% | 209 | 26.7% | 36.4% |
| 35% to 50% | 93 | 41.7% | 41.9% |
| 50% to 100% | 31 | 57.5% | 83.9% |

### How long an alert lasts (oblast, last 12 months, 385 alerts)

| Already lasted | Median remaining | 25th to 80th percentile | Alerts |
|---|---:|---:|---:|
| 0 min | 32 min | 20 to 76 min | 385 |
| 15 min | 24 min | 10 to 70 min | 328 |
| 30 min | 28 min | 10 to 83 min | 212 |
| 45 min | 35 min | 13 to 86 min | 144 |
| 60 min | 38 min | 16 to 91 min | 104 |
| 90 min | 37 min | 18 to 87 min | 61 |
| 120 min | 48 min | 15 to 162 min | 35 |
<!-- /tables -->

## Do target reports help?

Not measurably yet. The relay's tracker was replayed over the 76 hours of channel posts on record (19 to 23 December, four nights, 24 alerts in the three
raions). Distance to the nearest drone or missile, how many were within 150 km and how many were flying towards the raion were each added to the model,
leaving one night out at a time. The best of them moved the log loss from 0.317 to 0.315, better on two nights, worse on one and the same on one.
That is within noise, so they are not in the model. It is worth repeating with several weeks of recordings.

## What the numbers say

- **It beats the plain rate**, by about 7% of the Brier score over the three raions together. That is a modest gain: most of whether an alert comes in the next hour is not visible an hour ahead.
- **It still says too little.** 9.0% said against 12.9% happened over the held-out days, and low chances are the most understated.
- **So the app shows two bands.** Below 10% and at or above it, with the rate each had on the held-out days.
- **It keeps score on the phone.** Every check is a forecast and, an hour later, an outcome. The page shows those counts beside the tested rates. They start again with a new model, because its bands mean something else. Nothing leaves the phone.

## Limits

It does not predict an attack and never will. A low hour is not a safe hour: on the held-out days about 1 in 11 in Khmelnytskyi raion ended in an alert.

## Reproducing

```
python3 scripts/train_model.py official_data_uk.csv --report docs/MODEL.md
```

The script rewrites `predictor.json` and the tables above. The comparison with the older file and the target replay were one-off checks.
