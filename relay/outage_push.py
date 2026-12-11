"""Which slow sources changed since the phone was last told (see send_outages in civil_push.py)."""


def changes(feed, told):
    """What changed in outages.json (written by the relay's OutageWatch) since the phone was last told: "schedule", "grid", both or
    neither, and the fingerprints to remember. The first reading is only remembered: a restart is no news."""
    now = {"schedule": feed.get("schedule"), "grid": feed.get("grid")}
    if not told:
        return [], now
    changed = [key for key in ("schedule", "grid") if now[key] and now[key] != told.get(key)]
    return changed, {key: now[key] or told.get(key) for key in now}
