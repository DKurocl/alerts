"""Trains the alert outlook model and writes apps/alerts/src/main/assets/predictor.json.

    python3 scripts/train_model.py <official_data_uk.csv> [--report docs/MODEL.md]

Data: https://github.com/Vadimkin/ukrainian-air-raid-sirens-dataset (datasets/official_data_uk.csv), every official alert
since 2022 by oblast and raion. Needs numpy and pandas only.

What is predicted, for each of the owner's possible raions and for the oblast as a whole: the chance that an alert is
running at some moment in the next 60 minutes, given that none is running now. Inputs are what the app can read at any
time from the live map and the clock, so there is no cold start and no gap between training and use:
hour and weekday, how many neighbouring oblasts are under alert, how many second-ring oblasts are, and how many oblasts in
the country are. A second table gives how long an alert lasts, by how long it has already lasted.

The split is by time: the model never sees the last 90 days, which are used for the numbers in the report. The same
three baselines are scored on the same days: a constant rate, the rate for that hour of the day, and the rate for that
hour and weekday.
"""
import json, math, sys
import numpy as np
import pandas as pd

BIN = 15  # minutes
HORIZON = 4  # bins, 60 minutes
BAND = 0.05  # model output at or above this is a raised risk
START = pd.Timestamp("2025-01-01", tz="UTC")
HOLDOUT_DAYS = 90
HOME = "Хмельницька область"
RAIONS = ["Хмельницький район", "Кам’янець-Подільський район", "Шепетівський район"]
RING1 = ["Рівненська область", "Тернопільська область", "Чернівецька область", "Вінницька область", "Житомирська область"]
RING2 = ["Львівська область", "Івано-Франківська область", "Волинська область", "Київська область", "Черкаська область", "Кіровоградська область"]


def grid(df, start, end):
    n = int((end - start) / pd.Timedelta(minutes=BIN)) + 1
    names = sorted(df.oblast.unique())
    state = {name: np.zeros(n, bool) for name in names}
    raion = {r: np.zeros(n, bool) for r in RAIONS}
    for row in df.itertuples():
        a = max(0, int((row.started_at - start) / pd.Timedelta(minutes=BIN)))
        b = int((row.finished_at - start) / pd.Timedelta(minutes=BIN))
        if b < 0 or a >= n:
            continue
        state[row.oblast][a:min(b, n - 1) + 1] = True
        if row.oblast == HOME and row.raion in raion:
            raion[row.raion][a:min(b, n - 1) + 1] = True
    return state, raion, n


def features(index, state, n):
    t = index.tz_convert("Europe/Kyiv")
    hour = t.hour.values + t.minute.values / 60
    angle = 2 * np.pi * hour / 24
    weekend = (t.dayofweek.values >= 5).astype(float)
    ring1 = np.sum([state[o] for o in RING1], axis=0).astype(float)
    ring2 = np.sum([state[o] for o in RING2], axis=0).astype(float)
    # Luhansk, Crimea and Sevastopol are under alert all the time in the live feed and are not events, so they are not counted.
    nation = np.sum([state[o] for o in state if o != "Луганська область"], axis=0).astype(float)
    cols = [np.sin(angle), np.cos(angle), np.sin(2 * angle), np.cos(2 * angle), weekend,
            ring1, (ring1 > 0).astype(float), ring2, nation / 10]
    return np.stack(cols, axis=1)


FEATURES = ["sin hour", "cos hour", "sin 2 hour", "cos 2 hour", "weekend", "ring 1 count", "ring 1 any", "ring 2 count", "nation / 10"]


def target(series, n):
    """True when the series is on at some bin in the next HORIZON bins (after the current one)."""
    ahead = np.zeros(n, bool)
    for k in range(1, HORIZON + 1):
        ahead[:n - k] |= series[k:]
    return ahead


HALF_LIFE_DAYS = 75  # the war changes: a month ago counts for more than a year ago


def fit(x, y, age_days, steps=4000, l2=1e-3):
    sw = 0.5 ** (age_days / HALF_LIFE_DAYS); sw = sw / sw.mean()
    mean, std = x.mean(0), x.std(0) + 1e-9
    z = (x - mean) / std
    rate = float((sw * y).sum() / sw.sum())
    w = np.zeros(z.shape[1]); b = math.log(max(rate, 1e-6) / (1 - min(rate, 1 - 1e-6)))
    mw = np.zeros_like(w); vw = np.zeros_like(w); mb = vb = 0.0
    for i in range(1, steps + 1):
        p = 1 / (1 + np.exp(-(z @ w + b)))
        gw = z.T @ (sw * (p - y)) / len(y) + l2 * w; gb = float(np.mean(sw * (p - y)))
        mw = 0.9 * mw + 0.1 * gw; vw = 0.999 * vw + 0.001 * gw ** 2; mb = 0.9 * mb + 0.1 * gb; vb = 0.999 * vb + 0.001 * gb ** 2
        w -= 0.05 * (mw / (1 - 0.9 ** i)) / (np.sqrt(vw / (1 - 0.999 ** i)) + 1e-8)
        b -= 0.05 * (mb / (1 - 0.9 ** i)) / (math.sqrt(vb / (1 - 0.999 ** i)) + 1e-8)
    return w, b, mean, std


def predict(x, w, b, mean, std):
    return 1 / (1 + np.exp(-(((x - mean) / std) @ w + b)))


def auc(y, p):
    order = np.argsort(p); ranks = np.empty(len(p)); ranks[order] = np.arange(1, len(p) + 1)
    pos = y.sum(); neg = len(y) - pos
    return float((ranks[y == 1].sum() - pos * (pos + 1) / 2) / (pos * neg)) if pos and neg else float("nan")


def brier(y, p):
    return float(np.mean((p - y) ** 2))


def calibration(y, p, bins=(0, .05, .1, .2, .35, .5, .7, 1.01)):
    rows = []
    for lo, hi in zip(bins, bins[1:]):
        m = (p >= lo) & (p < hi)
        if m.sum() >= 30:
            rows.append((lo, hi, int(m.sum()), float(p[m].mean()), float(y[m].mean())))
    return rows


def durations(series, index):
    """Lengths in minutes of the runs of True, with the local hour each began."""
    runs = []; start = None
    for i, on in enumerate(series):
        if on and start is None: start = i
        if not on and start is not None: runs.append((start, i - start)); start = None
    return [(index[s].tz_convert("Europe/Kyiv").hour, l * BIN) for s, l in runs]


def main():
    path = sys.argv[1]
    report = sys.argv[sys.argv.index("--report") + 1] if "--report" in sys.argv else None
    df = pd.read_csv(path, parse_dates=["started_at", "finished_at"]).dropna(subset=["finished_at"])
    df = df[df.finished_at >= START]
    end = df.finished_at.max().floor(f"{BIN}min")
    state, raion, n = grid(df, START, end)
    index = pd.date_range(START, periods=n, freq=f"{BIN}min")
    x = features(index, state, n)
    cut = n - HOLDOUT_DAYS * 24 * 60 // BIN
    out = {"trainedThrough": str(end.date()), "holdoutDays": HOLDOUT_DAYS, "band": BAND, "features": FEATURES, "heads": {}}
    lines = []
    targets = {"oblast": state[HOME], **{r.replace("’", "'"): raion[r] for r in RAIONS}}
    local = index.tz_convert("Europe/Kyiv")
    for name, series in targets.items():
        y = target(series, n).astype(float)
        calm = ~series  # only moments with no alert running now are scored
        tr = calm.copy(); tr[cut:] = False
        te = calm.copy(); te[:cut] = False
        tr[n - HORIZON:] = False; te[n - HORIZON:] = False
        age = (cut - np.arange(n)).clip(min=0) * BIN / 1440.0  # days before the held-out window
        w, b, mean, std = fit(x[tr], y[tr], age[tr])
        p = predict(x[te], w, b, mean, std); yt = y[te]
        base = float(np.average(y[tr], weights=0.5 ** (age[tr] / HALF_LIFE_DAYS)))
        hour_rate = np.array([y[tr & (local.hour.values == h)].mean() for h in range(24)])
        hw_rate = np.array([[y[tr & (local.hour.values == h) & (local.dayofweek.values == d)].mean() if (tr & (local.hour.values == h) & (local.dayofweek.values == d)).sum() else base for h in range(24)] for d in range(7)])
        p_const = np.full(len(yt), base)
        p_hour = hour_rate[local.hour.values[te]]
        p_hw = hw_rate[local.dayofweek.values[te], local.hour.values[te]]
        scores = {k: (brier(yt, v), auc(yt, v)) for k, v in {"model": p, "constant": p_const, "hour of day": p_hour, "hour and weekday": p_hw}.items()}
        skill = 1 - scores["model"][0] / scores["constant"][0]
        lines.append(f"### {name}\n\nHeld out: {int(te.sum())} moments over the last {HOLDOUT_DAYS} days, {int(yt.sum())} of them followed by an alert within the hour ({yt.mean():.1%}).\n")
        lines.append("| Forecast | Brier score (lower is better) | AUC (higher is better) |\n|---|---:|---:|")
        for k, (bs, a) in scores.items():
            lines.append(f"| {k} | {bs:.4f} | {a:.3f} |")
        lines.append(f"\nBrier skill over the constant rate: {skill:+.1%}.\n")
        low = p < BAND
        rates = (float(yt[low].mean()), float(yt[~low].mean()), int(low.sum()), int((~low).sum()))
        lines.append(f"Below {BAND:.0%} ({rates[2]} moments) an alert followed within the hour {rates[0]:.1%} of the time; at or above it ({rates[3]} moments), {rates[1]:.1%}.\n")
        lines.append("| Said | Moments | Average said | Actually happened |\n|---|---:|---:|---:|")
        for lo, hi, cnt, said, real in calibration(yt, p):
            lines.append(f"| {lo:.0%} to {min(hi, 1):.0%} | {cnt} | {said:.1%} | {real:.1%} |")
        lines.append("")
        # Final head: retrain on everything so the shipped model has seen the newest weeks too.
        full = calm.copy(); full[n - HORIZON:] = False
        age2 = (n - np.arange(n)).clip(min=0) * BIN / 1440.0
        w2, b2, mean2, std2 = fit(x[full], y[full], age2[full])
        out["heads"][name] = {"weights": [round(float(v), 5) for v in w2], "bias": round(float(b2), 5),
                              "mean": [round(float(v), 5) for v in mean2], "std": [round(float(v), 5) for v in std2],
                              "baseRate": round(float(y[full].mean()), 5),
                              "heldOut": {"moments": int(te.sum()), "positives": int(yt.sum()), "brier": round(scores["model"][0], 5),
                                          "brierConstant": round(scores["constant"][0], 5), "brierHour": round(scores["hour of day"][0], 5),
                                          "auc": round(scores["model"][1], 4), "lowRate": round(rates[0], 4), "raisedRate": round(rates[1], 4), "lowMoments": rates[2], "raisedMoments": rates[3], "aucHour": round(scores["hour of day"][1], 4), "skill": round(skill, 4)}}
    # How long an alert lasts: remaining minutes by how long it has already run, for the oblast (any raion), last 12 months.
    recent = index >= (end - pd.Timedelta(days=365))
    runs = [(h, m) for (h, m), s in zip(durations(state[HOME], index), range(10 ** 9))]
    starts = [i for i in range(1, n) if state[HOME][i] and not state[HOME][i - 1] and recent[i]]
    lengths = []
    for s in starts:
        e = s
        while e < n and state[HOME][e]: e += 1
        lengths.append((e - s) * BIN)
    lengths = np.array(lengths, float)
    table = {}
    for elapsed in (0, 15, 30, 45, 60, 90, 120, 180, 240):
        rest = lengths[lengths > elapsed] - elapsed
        if len(rest) >= 20:
            table[str(elapsed)] = {"median": int(np.percentile(rest, 50)), "p25": int(np.percentile(rest, 25)), "p80": int(np.percentile(rest, 80)), "n": int(len(rest))}
    out["remaining"] = table
    out["alertsLastYear"] = int(len(lengths))
    out["medianLength"] = int(np.median(lengths))
    # Rate by weekday and hour for the last 12 months, for the "typical night" and "quiet hours" views.
    r = recent & ~np.zeros(n, bool)
    rate = [[round(float(state[HOME][r & (local.dayofweek.values == d) & (local.hour.values == h)].mean()), 4) for h in range(24)] for d in range(7)]
    out["onShare"] = rate
    json.dump(out, open("apps/alerts/src/main/assets/predictor.json", "w"), ensure_ascii=False, separators=(",", ":"))
    lines.append(f"### How long an alert lasts (oblast, last 12 months, {len(lengths)} alerts)\n\n| Already lasted | Median remaining | 25th to 80th percentile | Alerts |\n|---|---:|---:|---:|")
    for k, v in table.items():
        lines.append(f"| {k} min | {v['median']} min | {v['p25']} to {v['p80']} min | {v['n']} |")
    text = "\n".join(lines)
    print(text)
    if report:
        open(report, "w").write(f"<!-- generated by scripts/train_model.py; data to {end.date()} -->\n" + text + "\n")


main()
