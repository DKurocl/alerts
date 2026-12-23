"""The push log on the CI emulator (docs/PUSH-SPEED.md): does each stage get its line, and does Android let the reads after a push finish?

FCM itself cannot be tried here: only the relay can send. The app's own part starts from the moment FCM would hand it the push. For ten seconds the
app is on the list of apps that may work during deep sleep, as after a high priority push, and then the phone sleeps on.
"""
import re
import subprocess
import sys
import time

PACKAGE = "ua.olex.alerts"


def shell(command, check=True):
    return subprocess.run(["adb", "shell", command], check=check, capture_output=True, text=True, timeout=120).stdout


def log():
    return shell(f"run-as {PACKAGE} cat files/push-times.log", check=False)


def push(name, kind, limit, allowed=True):
    """One push; its lines once the work ended or was stopped, or what there is after [limit] seconds."""
    before = len(log().splitlines())
    if allowed:
        shell(f"cmd deviceidle tempwhitelist -d 10000 {PACKAGE}")
    shell(f"am broadcast -n {PACKAGE}/.PushReceiver --es push {kind}")
    deadline = time.time() + limit
    lines = []
    while time.time() < deadline:
        lines = log().splitlines()[before:]
        if any(re.search(r" (end|stopped) \d", line) for line in lines):
            break
        time.sleep(1)
    print(f"== {name}")
    for line in lines:
        print("  " + re.sub(r"^(\w) \d+", r"\1", line))
    return "\n".join(lines)


def asleep():
    shell("input keyevent KEYCODE_SLEEP")
    shell("dumpsys battery unplug")
    shell("dumpsys deviceidle force-idle deep")
    state = shell("dumpsys deviceidle get deep").strip()
    if state != "IDLE":
        raise SystemExit("The emulator does not sleep: " + state)


def main(apk):
    subprocess.run(["adb", "install", "-r", apk], check=True)
    shell(f"pm grant {PACKAGE} android.permission.POST_NOTIFICATIONS")
    shell("input keyevent KEYCODE_WAKEUP; wm dismiss-keyguard")
    print("Android", shell("getprop ro.build.version.sdk").strip())
    shell(f"am start -W -n {PACKAGE}/.MeasureActivity --es mode PUSH")
    time.sleep(20)
    shell("input keyevent KEYCODE_HOME")
    problems = []

    def expect(text, *words):
        problems.extend(f"no '{word}' in: {text or 'an empty log'}" for word in words if word not in text)

    on = push("screen on", "test", 40)
    expect(on, "screen=1", " work ", " read ", " shown ", " clock ", " end ")
    notice = shell("dumpsys notification --noredact")
    expect(notice, "Test push, not an alert")
    asleep()
    expect(push("deep sleep", "test", 40), "asleep=1", " shown ", " end ")
    print("   (without the ten seconds FCM gives)")
    push("deep sleep, not allowed to work", "test", 20, allowed=False)
    asleep()
    expect(push("deep sleep, two minutes of reads", "follow", 170), "asleep=1")
    push("deep sleep, a real push's work", "civil", 170)
    # The smallest limit Android accepts, so that the end of it comes within minutes: it is 10 minutes in 24 hours for such an app.
    shell("cmd device_config put jobscheduler qc_ej_limit_rare_ms 300000")
    shell("cmd device_config put jobscheduler qc_ej_limit_restricted_ms 300000")
    shell(f"am set-standby-bucket {PACKAGE} rare")
    for number in range(1, 4):
        asleep()
        push(f"seldom used app, five minutes a day, two minutes of reads no. {number}", "follow", 170)
    jobs = shell(f"dumpsys jobscheduler {PACKAGE}")
    for line in jobs.splitlines():
        if re.search(r"qc_ej_limit|EJ|expedited", line):
            print("  " + line.strip()[:160])
    if problems:
        raise SystemExit("\n".join(problems))


if __name__ == "__main__":
    main(sys.argv[1])
