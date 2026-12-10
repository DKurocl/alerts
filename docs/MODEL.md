# The outlook model

The Now screen says whether the next hour looks quieter or busier than usual for the owner's raion, and how long an alert in progress
usually lasts. This is what is behind it, how it was checked, and where it is weak.

## What it is

A small logistic regression with nine inputs, trained offline by [`scripts/train_model.py`](../scripts/train_model.py) on the official alert
history ([Vadimkin/ukrainian-air-raid-sirens-dataset](https://github.com/Vadimkin/ukrainian-air-raid-sirens-dataset)), one head for each of the
three raions of Khmelnytskyi oblast and one for the oblast. It is shipped as [`predictor.json`](../apps/alerts/src/main/assets/predictor.json), under 4 KB.

- **Asked:** if no alert is running in the raion now, will one run at some moment in the next 60 minutes?
- **Inputs, all readable from the live map and the clock:** the hour of the day (two harmonics), weekday or weekend, how many of the five
  neighbouring oblasts are under alert, how many of the six oblasts beyond them are, and how many oblasts in the country are.
- **Trained on:** 15 minute steps from 1 January 2025 to the end of the data, weighting recent weeks more (half life 75 days), because the war changes.
- **Duration:** a table of how much longer an alert lasts once it has lasted a given time, from the last twelve months of alerts in the oblast.

Because every input is on the live map, there is no cold start and no gap between training and use. The inputs are not history, so the
model cannot know about an attack that has not shown on the map yet.

## How it was checked

The model never saw the last 90 days of the data. Those days were scored with the Brier score (the mean squared error of the stated chance; lower is better) and
the AUC (the chance that a moment followed by an alert was ranked above one that was not; 0.5 is a coin toss), against three plain forecasts: a constant rate, the rate for that hour, and the
rate for that hour and weekday.

### oblast

Held out: 8474 moments over the last 90 days, 155 of them followed by an alert within the hour (1.8%).

| Forecast | Brier score (lower is better) | AUC (higher is better) |
|---|---:|---:|
| model | 0.0182 | 0.780 |
| constant | 0.0180 | 0.542 |
| hour of day | 0.0181 | 0.543 |
| hour and weekday | 0.0184 | 0.549 |

Brier skill over the constant rate: -1.1%.

Below 5% (7757 moments) an alert followed within the hour 1.0% of the time; at or above it (717 moments), 11.0%.

| Said | Moments | Average said | Actually happened |
|---|---:|---:|---:|
| 0% to 5% | 7757 | 1.3% | 1.0% |
| 5% to 10% | 196 | 7.0% | 10.2% |
| 10% to 20% | 231 | 14.5% | 10.0% |
| 20% to 35% | 253 | 26.6% | 13.0% |
| 35% to 50% | 37 | 38.8% | 8.1% |

### Хмельницький район

Held out: 8493 moments over the last 90 days, 132 of them followed by an alert within the hour (1.6%).

| Forecast | Brier score (lower is better) | AUC (higher is better) |
|---|---:|---:|
| model | 0.0153 | 0.760 |
| constant | 0.0153 | 0.538 |
| hour of day | 0.0153 | 0.546 |
| hour and weekday | 0.0154 | 0.549 |

Brier skill over the constant rate: +0.6%.

Below 5% (7816 moments) an alert followed within the hour 1.0% of the time; at or above it (677 moments), 8.0%.

| Said | Moments | Average said | Actually happened |
|---|---:|---:|---:|
| 0% to 5% | 7816 | 1.2% | 1.0% |
| 5% to 10% | 197 | 7.4% | 0.5% |
| 10% to 20% | 315 | 15.0% | 11.4% |
| 20% to 35% | 165 | 24.6% | 10.3% |

### Кам'янець-Подільський район

Held out: 8521 moments over the last 90 days, 107 of them followed by an alert within the hour (1.3%).

| Forecast | Brier score (lower is better) | AUC (higher is better) |
|---|---:|---:|
| model | 0.0122 | 0.773 |
| constant | 0.0124 | 0.481 |
| hour of day | 0.0124 | 0.583 |
| hour and weekday | 0.0125 | 0.568 |

Brier skill over the constant rate: +2.2%.

Below 5% (7905 moments) an alert followed within the hour 0.7% of the time; at or above it (616 moments), 7.8%.

| Said | Moments | Average said | Actually happened |
|---|---:|---:|---:|
| 0% to 5% | 7905 | 1.2% | 0.7% |
| 5% to 10% | 257 | 7.4% | 3.9% |
| 10% to 20% | 312 | 14.1% | 10.6% |
| 20% to 35% | 47 | 22.0% | 10.6% |

### Шепетівський район

Held out: 8501 moments over the last 90 days, 135 of them followed by an alert within the hour (1.6%).

| Forecast | Brier score (lower is better) | AUC (higher is better) |
|---|---:|---:|
| model | 0.0155 | 0.751 |
| constant | 0.0157 | 0.505 |
| hour of day | 0.0156 | 0.554 |
| hour and weekday | 0.0157 | 0.533 |

Brier skill over the constant rate: +1.2%.

Below 5% (7851 moments) an alert followed within the hour 1.0% of the time; at or above it (650 moments), 8.8%.

| Said | Moments | Average said | Actually happened |
|---|---:|---:|---:|
| 0% to 5% | 7851 | 1.2% | 1.0% |
| 5% to 10% | 219 | 7.7% | 5.5% |
| 10% to 20% | 319 | 14.8% | 10.3% |
| 20% to 35% | 112 | 23.3% | 10.7% |

### How long an alert lasts (oblast, last 12 months, 192 alerts)

| Already lasted | Median remaining | 25th to 80th percentile | Alerts |
|---|---:|---:|---:|
| 0 min | 60 min | 45 to 120 min | 192 |
| 15 min | 45 min | 30 to 105 min | 190 |
| 30 min | 45 min | 15 to 105 min | 156 |
| 45 min | 45 min | 30 to 126 min | 109 |
| 60 min | 45 min | 30 to 135 min | 87 |
| 90 min | 60 min | 30 to 165 min | 54 |
| 120 min | 75 min | 30 to 180 min | 36 |


## What the numbers say

- **It ranks well.** The AUC is about 0.75 to 0.78 against 0.50 to 0.58 for the hour of the day alone. It knows busy hours from quiet ones, mainly from how many oblasts are under alert at that moment.
- **Its percentages are not reliable.** In the last 90 days the busiest bins said 25% to 40% and about 10% followed, because those weeks were calmer than the weeks it learned from. The Brier score
  is only about 1% to 2% better than the constant rate, and for the oblast as a whole it is slightly worse.
- **So the app shows two bands.** Below 5% an alert followed about 1 hour in 100; at or above it, about 1 hour in 12. These are the held-out rates, and they are what the page says.
- **It learns on the phone.** Every check the phone makes is a forecast and, an hour later, an outcome. The app keeps those counts and blends them with the tested rates (60 pseudo-observations of prior), so the rates on screen follow the present weeks. Nothing leaves the phone.

## Limits

It does not predict an attack and never will. The data stops in early September 2026; the war since then is not in it. A forecast hour is not a warning, and the app says so wherever it shows one.

## Reproducing

```
python3 scripts/train_model.py official_data_uk.csv --report docs/MODEL.md
```

(The report is the table above; the script rewrites `predictor.json` and prints it.)
