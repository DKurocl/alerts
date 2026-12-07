"""Report differences, without making a platform implementation an app requirement."""
import json
import math
from pathlib import Path
import sys


def cubic(t, p):
    u = 1 - t
    return u**3*p[0] + 3*u*u*t*p[1] + 3*u*t*t*p[2] + t**3*p[3]


def curve(x, xs, ys):
    lo, hi = 0., 1.
    for _ in range(30):
        mid = (lo + hi) / 2
        if cubic(mid, xs) < x: lo = mid
        else: hi = mid
    return cubic((lo + hi) / 2, ys)


def emphasized(x):
    if x <= .166666:
        return curve(x, [0,.05,.133333,.166666], [0,0,.06,.4])
    return curve(x, [.166666,.208333,.25,1], [.4,.82,1,1])


def table(header, rows):
    print("| " + " | ".join(header) + " |")
    print("| " + " | ".join(["---"] * len(header)) + " |")
    for row in rows: print("| " + " | ".join(map(str,row)) + " |")


def read(root, name):
    return json.loads((root / name / "frames.json").read_text(encoding="utf8"))["frames"]


def interpolated_width(samples, time):
    for (left, w0), (right, w1) in zip(samples, samples[1:]):
        if left <= time <= right:
            fraction = (time - left) / (right - left)
            return w0 + fraction * (w1 - w0)
    raise ValueError(f"Width comparison outside film at {time} ms")


def width_table(label, clock, samples, kit_origin, clock_origin, ink):
    print(f"{label}: kit +{kit_origin - ink} ms, Clock +{clock_origin} ms from ink.")
    result = []
    for time, width in clock:
        age = time - clock_origin
        sampled_at = kit_origin + age
        value = interpolated_width(samples, sampled_at)
        delta = value - width
        result.append((time, age, sampled_at - ink, f"{value:.3f}", width, f"{delta:+.3f}", abs(delta) <= 1))
    table(["Clock from ink ms", "Age ms", "Kit from ink ms", "Interpolated kit dp",
           "Clock dp", "Kit minus Clock dp", "Within 1 dp"], result)
    print(f"{label}: {sum(row[-1] for row in result)}/{len(result)} within 1 dp at matched age.")
    return all(row[-1] for row in result)


def bar(root):
    rows = [(f["t_ms"], f["values"]["tab:Home"], f["values"]["tab:Apps"]) for f in read(root,"tab-bar")]
    ink = next(t for t,_,new in rows if new["selected"])
    new_start = next(t for t,_,new in rows if new["opacity"] > .001)
    old_start = next(t for t,old,_ in rows if old["opacity"] < 1)
    print("Clock and kit. Ink is time zero. First old fade: kit +%d ms, Clock +17 to +26. First new visible: kit +%d ms, Clock +26." % (old_start-ink,new_start-ink))
    table(["From ink ms","Old opacity","New width dp","New opacity"],
          [(t-ink, round(old["opacity"],3), round(new["widthDp"],2), round(new["opacity"],3)) for t,old,new in rows])
    clock = [(66,32),(75,36),(84,41),(93,44),(101,46),(109,47),(118,49),(127,50),(143,53),(159,54),(185,55.7),(193,56)]
    samples = [(t, new["widthDp"]) for t, _, new in rows if t >= ink]
    # Ignore the instantaneous width change on selection, before the spring is armed.
    kit_motion_start = next(t0 for (t0, w0), (_, w1) in zip(samples, samples[1:]) if w1 > w0)
    width_table("First visible alignment", clock, samples, new_start, 26, ink)
    all_widths_match = width_table("Motion start alignment", clock, samples, kit_motion_start, 30, ink)
    if abs(new_start-ink-26)>1000/120:
        raise AssertionError("First visible capsule must be within one phone frame of Clock +26 ms")
    if not all_widths_match or abs((kit_motion_start - ink) - 30) > 1000 / 120:
        raise AssertionError("Clock motion-start tolerance: 1 dp at every PTS and one phone frame at onset")

    # Keep the earlier discrete-frame joint tolerance as a separately identified diagnostic.
    comparisons = []
    for ct,cw in clock:
        age = ct-26
        # Every sample within one calibrated test frame is eligible for the joint tolerance.
        candidates = [(abs(new["widthDp"]-cw),abs((t-new_start)-age),t,new) for t,_,new in rows if abs((t-new_start)-age) <= 16]
        dw,dt,t,new = min(candidates,key=lambda c:c[:2])
        comparisons.append((ct,age,t-new_start,round(new["widthDp"],2),cw,round(new["widthDp"]-cw,2),dw<=1))
    print("Historical first-visible comparison: best width within a 16 ms time window.")
    table(["Clock from ink","Clock age","Kit age","Kit dp","Clock dp","Delta dp","Within 16 ms and 1 dp"],comparisons)
    print("Aligned width samples inside the joint tolerance: %d/%d." % (sum(r[-1] for r in comparisons), len(comparisons)))


def back(root, name):
    frames = read(root,name)
    print(name + ": measured kit foreground compared with public models. X measured from the centred unscaled position (dp), Y=0 for horizontal input.")
    print("Guide fade: requires zero at/after 35% on exit; before that point the guide does not specify a per-frame alpha. MDC keeps the view opaque. Shell response below conditions on delivered progress or ideal release without a fling term.")
    print("Phase, injected callback input, then (scale/X/alpha). Guide and MDC target: .90 and 10 dp; Shell target: .85 and 19 dp on this 360 dp scene. Radius is kit dp; the guide supplies no fixed radius.")
    release = max(f["t_ms"] for f in frames if not f["values"]["gesture"]["released"])
    rows=[]
    for f in frames:
        v=f["values"]; g=v["gesture"]; t=f["t_ms"]; raw=g["input"]
        p=raw
        phase="hold" if raw==1 else "drag"
        if g["released"]:
            phase="cancel" if name.endswith("cancel") else "commit"
        age=max(0,(t-release)/1000)
        if phase=="cancel":
            w=math.sqrt(1500)
            p=(1+w*age)*math.exp(-w*age)
        eased=curve(p,[0,.1,0,1],[0,.1,1,1])
        scale,x,alpha=1-.15*eased,19*eased,1
        if phase=="commit":
            elapsed=min(1,age/.450)
            fraction=(1-math.cos(math.pi*elapsed))/2
            easing=emphasized(fraction)
            scale=.85+.15*easing
            x=19+(142-19)*easing
            alpha=max(0,1-fraction*5)
        layer=v["foreground"]; child="page:Child" in v
        model=lambda s,x,a:f"{s:.3f}/{x:.1f}/{a:.2f}"
        mdc=model(1-.10*eased,10*eased,1) if phase in ("drag","hold") else "release"
        guide=("0" if raw>=.35 else "unspecified") if phase in ("drag","hold") else "release"
        kit=model(layer["scale"],layer["offsetXdp"],layer["opacity"]) if child else "removed"
        delta=model(layer["scale"]-scale,layer["offsetXdp"]-x,layer["opacity"]-alpha) if child else "removed"
        rows.append((t,phase,round(raw,3),kit,round(layer["cornerDp"],1) if child else "-",mdc,guide,model(scale,x,alpha),delta))
    table(["ms","Phase","Input","Kit","Corner","MDC","Guide exit alpha","Shell","Kit minus Shell"],rows)


if __name__ == "__main__":
    root=Path(sys.argv[1])
    bar(root)
    for name in ("predictive-back-commit","predictive-back-cancel"): back(root,name)
