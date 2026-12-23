"""What Push mode's background work costs on the CI emulator: requests, bytes and time per 15-minute check and per push.

background_cost.py run APK LABEL OUT   drives one build on a running emulator, with tcpdump on the device
background_cost.py report OUT...       reads the captures with tshark and prints what each build used

Android runs each check as a real job (batterystats gives its time and wake lock). The emulator has no radio and no power profile, so no
milliamp hours come out of this. The token is made up: alerts.in.ua answers 401, the round trip of a real answer without its body.
"""
import collections
import json
import re
import subprocess
import sys
import time
from pathlib import Path

PACKAGE = "ua.olex.alerts"
HOSTS = {"vadimklimenko.com": "public feed", "api.alerts.in.ua": "alerts.in.ua", "92.5.67.232": "relay", "t.me": "Ukrenergo",
         "hoe.com.ua": "schedule page"}
CHECKS = 5


def adb(*args, check=True):
    return subprocess.run(["adb", *args], check=check, capture_output=True, text=True, timeout=120).stdout


def shell(*args, check=True):
    return adb("shell", *args, check=check)


def written(pid):
    values = dict(line.split(": ") for line in shell("cat", f"/proc/{pid}/io").splitlines())
    return int(values["wchar"]), int(values["write_bytes"])


def finished(done, limit):
    deadline = time.time() + limit
    while time.time() < deadline:
        if done():
            return
        time.sleep(1)
    raise SystemExit("The work did not finish; see the job dump")


def clock():
    """The device's own time: tcpdump and the log use it."""
    return float(shell("date", "+%s.%N"))


def phase(name, kind, count, gap, out):
    """Runs the work [count] times, at least [gap] s apart (reads closer than 30 s are coalesced), and saves what Android recorded."""
    shell("dumpsys", "batterystats", "--reset")
    adb("logcat", "-b", "all", "-c")
    pid = shell("pidof", PACKAGE).strip()
    before = written(pid)
    spans = []
    for number in range(1, count + 1):
        start, device = time.time(), clock()
        shell("am", "broadcast", "-n", f"{PACKAGE}/.MeasureReceiver", "--es", "run", kind)
        finished(lambda: len(re.findall("Worker result SUCCESS", adb("logcat", "-d", "-s", "WM-WorkerWrapper:I"))) >= number, 200)
        spans.append([device, clock()])
        time.sleep(max(0, gap - (time.time() - start)))
    if shell("pidof", PACKAGE).strip() != pid:
        raise SystemExit("The app's process was replaced during the measurement")
    after = written(pid)
    stats = shell("dumpsys", "batterystats", "--charged", PACKAGE)
    (out / f"batterystats-{name}.txt").write_text(stats)
    (out / f"log-{name}.txt").write_text(adb("logcat", "-d", "-v", "epoch", "-s", "AlertsPoll:I", "WM-WorkerWrapper:I"))
    lines = [" ".join(line.split()) for line in stats.splitlines()]
    return {"name": name, "count": count, "spans": spans, "written": [b - a for a, b in zip(before, after)],
            "jobs": [l for l in lines if l.startswith("Job ") and "SystemJobService" in l],
            "locks": [l for l in lines if l.startswith("Wake lock") and "realtime" in l],
            "cpu": [l for l in lines if l.startswith("Total cpu time")][:1]}


def run(apk, label, out):
    out.mkdir(parents=True, exist_ok=True)
    adb("root")
    adb("wait-for-device")
    shell("pm", "uninstall", PACKAGE, check=False)
    adb("install", apk)
    shell("pm", "grant", PACKAGE, "android.permission.POST_NOTIFICATIONS")
    shell("dumpsys", "battery", "unplug")
    shell("dumpsys", "deviceidle", "disable", "all")
    shell("am", "start", "-W", "-n", f"{PACKAGE}/.MeasureActivity", "--es", "mode", "PUSH", "--es", "token", "measurement-token-401")
    # The periodic check runs once by itself right after the mode is set; the measured ones start from its saved reading.
    finished(lambda: "Saver worker finished" in adb("logcat", "-d", "-s", "AlertsPoll:I"), 90)
    shell("input", "keyevent", "KEYCODE_HOME")
    shell("input", "keyevent", "KEYCODE_SLEEP")
    time.sleep(32)
    capture = "/data/local/tmp/cost.pcap"
    # Only the headers and the TLS hello are needed, not what was sent.
    tcpdump = subprocess.Popen(["adb", "shell", "tcpdump", "-i", "any", "-U", "-s", "2000", "-w", capture, "tcp"], stderr=subprocess.PIPE, text=True)
    time.sleep(2)
    if tcpdump.poll() is not None:
        raise SystemExit("tcpdump did not start: " + tcpdump.stderr.read())
    result = {"label": label, "phases": [phase("check", "check", CHECKS, 34, out), phase("push", "push", 1, 0, out)]}
    shell("pkill", "-INT", "tcpdump", check=False)
    tcpdump.wait(20)
    adb("pull", capture, str(out / "cost.pcap"))
    (out / "result.json").write_text(json.dumps(result, indent=1))


def packets(capture):
    """(time, stream, bytes) of every TCP packet to the app's sources, and each stream's host, by its TLS server name or address."""
    fields = ["frame.time_epoch", "tcp.stream", "ip.src", "ip.dst", "frame.len", "tls.handshake.extensions_server_name"]
    command = ["tshark", "-r", str(capture), "-Y", "tcp", "-T", "fields"] + [a for f in fields for a in ("-e", f)]
    rows = [line.split("\t") for line in subprocess.check_output(command, text=True).splitlines()]
    hosts = {}
    for _, stream, source, target, _, name in rows:
        for value in (name, source, target):
            host = value.removeprefix("www.")
            if host in HOSTS:
                hosts[stream] = HOSTS[host]
    return [(float(at), stream, int(size)) for at, stream, _, _, size, _ in rows if stream in hosts], hosts


def report(outs):
    for out in outs:
        rows, hosts = packets(out / "cost.pcap")
        result = json.loads((out / "result.json").read_text())
        for part in result["phases"]:
            count, busy = part["count"], 0.0
            size, opened = collections.Counter(), collections.defaultdict(set)
            for start, end in part["spans"]:
                mine = [row for row in rows if start - 0.5 <= row[0] <= end + 0.5]
                if mine:
                    busy += max(r[0] for r in mine) - min(r[0] for r in mine)
                for _, stream, length in mine:
                    size[hosts[stream]] += length
                    opened[hosts[stream]].add(stream)
            print(f"COST {result['label']} {part['name']} x{count}: network from first to last packet {busy / count:.2f} s each, "
                  f"{sum(size.values()) / count / 1024:.1f} KB each, written {part['written'][0] / count / 1024:.0f} KB each "
                  f"(to storage {part['written'][1] / count / 1024:.0f} KB)")
            for host in sorted(size):
                print(f"  {host}: {size[host] / count / 1024:.1f} KB each, {len(opened[host])} connections in all")
            start = part["spans"][-1][0]
            for line in (out / f"log-{part['name']}.txt").read_text().splitlines():
                stamp = re.match(r"\s*(\d+\.\d+)\s+\S+\s+\S+\s+\S\s+(.*)", line)
                if stamp and float(stamp[1]) >= start:
                    print(f"  +{float(stamp[1]) - start:.2f} s {stamp[2][:110]}")
            for line in part["jobs"] + part["locks"] + part["cpu"]:
                print("  " + line)


if __name__ == "__main__":
    if sys.argv[1] == "run":
        run(sys.argv[2], sys.argv[3], Path(sys.argv[4]))
    else:
        report([Path(p) for p in sys.argv[2:]])
