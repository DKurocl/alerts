"""Trains the alert outlook model and writes apps/alerts/src/main/assets/predictor.json.

    python3 scripts/train_model.py <official_data_uk.csv> [--report docs/MODEL.md]

Data: https://github.com/Vadimkin/ukrainian-air-raid-sirens-dataset (datasets/official_data_uk.csv), every official alert
since 2022 by oblast and raion. Needs numpy and pandas only.

What is predicted, for each raion of the owner's oblast and for the oblast as a whole: the chance that an alert starts in
the next 60 minutes, given that none is running now. Inputs are what the app can read at that moment: which neighbouring
oblasts are under alert, how many are further out and in the country, and from the phone's own record how often alerts came
in the last 7 and 28 days and how long ago the last one ended. The record is what keeps the percentages right when the war
changes pace: from summer to November 2026 alerts here became about nine times as frequent.

The split is by time: the model that is scored never saw the last HOLDOUT_DAYS days. It is compared with the forecast anyone
could make without a model, the share of moments followed by an alert over the 14 days before.
"""
import json, sys
import numpy as np
import pandas as pd

STEP = 10  # minutes between the moments that are learned from and scored
HORIZON = 60  # minutes
BAND = 0.10  # model output at or above this is a raised risk
HALF_LIFE_DAYS = 150
L2 = 3.0
HOLDOUT_DAYS = 18
START = pd.Timestamp("2025-01-01", tz="UTC")
MIN = pd.Timedelta(minutes=1)
DAY = 1440
HOME = "Хмельницька область"
RAIONS = ["Хмельницький район", "Кам’янець-Подільський район", "Шепетівський район"]
# The order of the first five inputs; the app keeps the same order in Outlook.kt.
RING1 = ["Рівненська область", "Тернопільська область", "Чернівецька область", "Вінницька область", "Житомирська область"]
RING2 = ["Львівська область", "Івано-Франківська область", "Волинська область", "Київська область", "Черкаська область", "Кіровоградська область"]
# Near the front an alert can really last days. Elsewhere a row over a day long is an all-clear that the data missed.
FRONT = ["Донецька область", "Запорізька область", "Херсонська область", "Харківська область", "Сумська область", "Чернігівська область",
         "Дніпропетровська область", "Луганська область", "Миколаївська область"]
# Under alert all the time in the live feed, so not counted as events.
ALWAYS = ["Луганська область"]
FEATURES = ["Rivne", "Ternopil", "Chernivtsi", "Vinnytsia", "Zhytomyr", "ring 2 count", "nation / 10",
            "log alerts a day, 7 days", "log alerts a day, 28 days", "log hours since the last"]


def minutes(times):
    return ((times - START) / MIN).to_numpy(float)


def intervals(rows):
    """Merged [start, end) of the rows, in minutes since START."""
    out = []
    for a, b in sorted(zip(minutes(rows.started_at), minutes(rows.finished_at))):
        if out and a <= out[-1][1]: out[-1][1] = max(out[-1][1], b)
        else: out.append([a, b])
    return np.array(out, float).reshape(-1, 2)


def running(iv, t):
    i = np.searchsorted(iv[:, 0], t, side="right") - 1
    return (i >= 0) & (iv[np.maximum(i, 0), 1] > t)


def gaps(df):
    """Stretches of over a day in which no alert began anywhere in the country: the data stopped, not the war."""
    s = np.sort(minutes(df.started_at)); s = s[s >= 0]
    i = np.flatnonzero(np.diff(s) > DAY)
    # A stop is preceded by hours that are only partly recorded, so the whole day before and after goes too.
    return [(s[k] - DAY, s[k + 1] + DAY) for k in i]


def observed_days(t, window, holes):
    """How many of the [window] days before each moment the data covers."""
    lost = np.zeros(len(t))
    for a, b in holes:
        lost += np.clip(np.minimum(t, b) - np.maximum(t - window * DAY, a), 0, None)
    return window - lost / DAY


def features(t, state, iv, holes):
    ring1 = [state[o].astype(float) for o in RING1]
    ring2 = np.sum([state[o] for o in RING2], axis=0).astype(float)
    nation = np.sum([state[o] for o in state if o not in ALWAYS], axis=0).astype(float)
    upto = np.searchsorted(iv[:, 0], t, side="right")
    def rate(days):
        count = upto - np.searchsorted(iv[:, 0], t - days * DAY, side="right")
        return np.log((count + 0.5) / np.maximum(observed_days(t, days, holes), 1))
    since = np.where(upto > 0, t - iv[np.maximum(upto - 1, 0), 1], 1e9)
    return np.stack(ring1 + [ring2, nation / 10, rate(7), rate(28), np.log(np.clip(since, 5, DAY) / 60)], axis=1)


def fit(x, y, age_days):
    """Weighted logistic regression by Newton's method."""
    sw = 0.5 ** (age_days / HALF_LIFE_DAYS)
    mean = np.average(x, 0, sw); std = np.sqrt(np.average((x - mean) ** 2, 0, sw)) + 1e-9
    z = np.c_[(x - mean) / std, np.ones(len(x))]
    rate = np.average(y, weights=sw)
    b = np.zeros(z.shape[1]); b[-1] = np.log(rate / (1 - rate))
    penalty = np.eye(len(b)) * L2; penalty[-1, -1] = 0
    loss = lambda b: float(np.sum(sw * (np.logaddexp(0, z @ b) - y * (z @ b))) + 0.5 * b @ penalty @ b)
    now = loss(b)
    for _ in range(100):
        p = 1 / (1 + np.exp(-(z @ b)))
        step = np.linalg.solve((z * (sw * p * (1 - p))[:, None]).T @ z + penalty, z.T @ (sw * (p - y)) + penalty @ b)
        k = 1.0
        while loss(b - k * step) > now and k > 1e-6: k /= 2
        b = b - k * step; new = loss(b)
        if now - new < 1e-9 * abs(now): break
        now = new
    return b[:-1], float(b[-1]), mean, std


def predict(x, w, b, mean, std):
    return 1 / (1 + np.exp(-(((x - mean) / std) @ w + b)))


def auc(y, p):
    ranks = pd.Series(p).rank().to_numpy()
    pos = y.sum(); neg = len(y) - pos
    return float((ranks[y == 1].sum() - pos * (pos + 1) / 2) / (pos * neg)) if pos and neg else float("nan")


def log_loss(y, p):
    p = np.clip(p, 1e-4, 1 - 1e-4)
    return float(-np.mean(y * np.log(p) + (1 - y) * np.log(1 - p)))


def interval(days, ours, theirs):
    """Skill over another forecast with a 95% interval, resampling whole days: moments ten minutes apart are not independent."""
    rng = np.random.default_rng(1)
    _, d = np.unique(days, return_inverse=True); n = d.max() + 1
    a = np.bincount(d, ours, n); b = np.bincount(d, theirs, n)
    pick = rng.integers(0, n, (4000, n))
    lo, hi = np.quantile(1 - a[pick].sum(1) / b[pick].sum(1), [0.025, 0.975])
    return f"{1 - a.sum() / b.sum():+.1%} (95% interval {lo:+.1%} to {hi:+.1%})"


def main():
    path = sys.argv[1]
    report = sys.argv[sys.argv.index("--report") + 1] if "--report" in sys.argv else None
    df = pd.read_csv(path, parse_dates=["started_at", "finished_at"], low_memory=False).dropna(subset=["finished_at"])
    df = df[df.finished_at >= START].copy()
    stuck = (df.finished_at - df.started_at > pd.Timedelta(days=1)) & ~df.oblast.isin(FRONT)
    df.loc[stuck, "finished_at"] = df.started_at[stuck] + pd.Timedelta(hours=1)
    end = df.started_at.max(); last = (end - START) / MIN
    holes = gaps(df)
    t = np.arange(0, last - HORIZON, STEP, dtype=float)
    index = START + pd.to_timedelta(t, unit="m")
    known = np.ones(len(t), bool)
    for a, b in holes: known &= ~((t + HORIZON >= a) & (t < b))
    # The first four weeks have no full record behind them, and nor has a week after a gap.
    ready = known & (t >= 28 * DAY) & (observed_days(t, 7, holes) >= 7)
    state = {o: running(intervals(g), t) for o, g in df.groupby("oblast")}
    home = df[df.oblast == HOME]
    # Until August 2025 alerts were declared for a whole oblast: such a row is an alert in every raion.
    targets = {"oblast": intervals(home), **{r.replace("’", "'"): intervals(home[(home.raion == r) | home.raion.isna()]) for r in RAIONS}}
    cut = (end.normalize() + pd.Timedelta(days=1) - pd.Timedelta(days=HOLDOUT_DAYS) - START) / MIN
    out = {"trainedThrough": str(end.date()), "holdoutDays": HOLDOUT_DAYS, "band": BAND, "features": FEATURES, "heads": {}}
    lines = [f"Data to {end.date()}. Scored: {(START + cut * MIN).date()} to {end.date()}. Not in the data: "
             + ", ".join(f"{(START + a * MIN).date()} to {(START + b * MIN).date()}" for a, b in holes) + ".\n"]
    day = (t // DAY).astype(int); pooled = []
    for name, iv in targets.items():
        x = features(t, state, iv, holes)
        nxt = np.searchsorted(iv[:, 0], t, side="right")
        y = ((nxt < len(iv)) & (iv[np.minimum(nxt, len(iv) - 1), 0] <= t + HORIZON)).astype(float)
        calm = known & ~running(iv, t)
        usable = ready & calm
        tr = usable & (t + HORIZON <= cut); te = usable & (t >= cut)
        p = predict(x[te], *fit(x[tr], y[tr], (cut - t[tr]) / DAY)); yt = y[te]
        def before(d):
            m = calm & (t + HORIZON <= d * DAY) & (t >= (d - 14) * DAY)
            return (y[m].sum() + 1) / (m.sum() + 10)
        rates = {d: before(d) for d in np.unique(day[te])}
        q = np.array([rates[d] for d in day[te]])
        if name != "oblast": pooled.append((day[te], yt, p, q))
        alerts = int(((iv[:, 0] >= cut)).sum())
        lines.append(f"### {name}\n\nHeld out: {int(te.sum())} calm moments, {alerts} alerts; an alert followed within the hour {yt.mean():.1%} of the time.\n")
        lines.append("| Forecast | Said on average | Brier score (lower is better) | Log loss (lower is better) | AUC (higher is better) |\n|---|---:|---:|---:|---:|")
        for k, v in {"model": p, "rate of the 14 days before": q}.items():
            lines.append(f"| {k} | {v.mean():.1%} | {np.mean((v - yt) ** 2):.4f} | {log_loss(yt, v):.4f} | {auc(yt, v):.3f} |")
        lines.append(f"\nBrier skill over the 14 day rate: {interval(day[te], (p - yt) ** 2, (q - yt) ** 2)}.\n")
        low = p < BAND
        held = {"moments": int(te.sum()), "positives": int(yt.sum()), "auc": round(auc(yt, p), 4), "brier": round(float(np.mean((p - yt) ** 2)), 5),
                "lowRate": round(float(yt[low].mean()), 4), "raisedRate": round(float(yt[~low].mean()), 4), "lowMoments": int(low.sum()), "raisedMoments": int((~low).sum()),
                "skill": round(float(1 - np.mean((p - yt) ** 2) / np.mean((q - yt) ** 2)), 4)}
        lines.append(f"Below {BAND:.0%} ({held['lowMoments']} moments) an alert followed {held['lowRate']:.1%} of the time; at or above it ({held['raisedMoments']} moments), {held['raisedRate']:.1%}.\n")
        lines.append("| Said | Moments | Average said | Actually happened |\n|---|---:|---:|---:|")
        for lo, hi in zip((0, .05, .1, .2, .35, .5), (.05, .1, .2, .35, .5, 1.01)):
            m = (p >= lo) & (p < hi)
            if m.sum() >= 30: lines.append(f"| {lo:.0%} to {min(hi, 1):.0%} | {int(m.sum())} | {p[m].mean():.1%} | {yt[m].mean():.1%} |")
        lines.append("")
        # Final head: retrained on everything, so the shipped model has seen the newest weeks too.
        w, b, mean, std = fit(x[usable], y[usable], (last - t[usable]) / DAY)
        month = (iv[:, 0] > last - 28 * DAY).sum() / 28
        out["heads"][name] = {"weights": [round(float(v), 5) for v in w], "bias": round(b, 5), "mean": [round(float(v), 5) for v in mean],
                              "std": [round(float(v), 5) for v in std], "recentRate": round(float(month), 3), "heldOut": held}
    d, y, p, q = (np.concatenate(v) for v in zip(*pooled))
    lines.insert(1, f"The three raions together: Brier {np.mean((p - y) ** 2):.4f} against {np.mean((q - y) ** 2):.4f} for the 14 day rate, "
                    f"{interval(d, (p - y) ** 2, (q - y) ** 2)}. Said {p.mean():.1%}, happened {y.mean():.1%}.\n")
    # How long an alert lasts: minutes left by how long it has already run, for the oblast (any raion), last 12 months.
    iv = targets["oblast"]; iv = iv[iv[:, 0] >= last - 365 * DAY]
    lengths = iv[:, 1] - iv[:, 0]
    table = {}
    for elapsed in (0, 15, 30, 45, 60, 90, 120, 180, 240):
        rest = lengths[lengths > elapsed] - elapsed
        if len(rest) >= 20:
            table[str(elapsed)] = {"median": int(np.percentile(rest, 50)), "p25": int(np.percentile(rest, 25)), "p80": int(np.percentile(rest, 80)), "n": int(len(rest))}
    out["remaining"] = table; out["alertsLastYear"] = int(len(lengths)); out["medianLength"] = int(np.median(lengths))
    # Share of the time under alert by weekday and hour over the last 12 months, for the rhythm chart.
    local = index.tz_convert("Europe/Kyiv"); recent = known & (t >= last - 365 * DAY)
    out["onShare"] = [[round(float(state[HOME][recent & (local.dayofweek == d) & (local.hour == h)].mean()), 4) for h in range(24)] for d in range(7)]
    json.dump(out, open("apps/alerts/src/main/assets/predictor.json", "w"), ensure_ascii=False, separators=(",", ":"))
    lines.append(f"### How long an alert lasts (oblast, last 12 months, {len(lengths)} alerts)\n\n| Already lasted | Median remaining | 25th to 80th percentile | Alerts |\n|---|---:|---:|---:|")
    lines += [f"| {k} min | {v['median']} min | {v['p25']} to {v['p80']} min | {v['n']} |" for k, v in table.items()]
    text = "\n".join(lines)
    print(text)
    if report:
        doc = open(report, encoding="utf-8").read()
        head, rest = doc.split("<!-- tables -->\n", 1); tail = rest.split("<!-- /tables -->", 1)[1]
        open(report, "w", encoding="utf-8").write(f"{head}<!-- tables -->\n{text}\n<!-- /tables -->{tail}")


main()
