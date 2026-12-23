"""The push log on the CI emulator (docs/PUSH-SPEED.md): does each stage get its line, and does Android let the reads after a push finish?

push_speed_check.py APK stages   every kind of push once, awake and in deep sleep
push_speed_check.py APK limit    three times two minutes of reads for an app Android gives five minutes a day

FCM itself cannot be tried here: only the relay can send. The app's own part starts from the moment FCM would hand it the push. For ten seconds the
app is on the list of apps that may work during deep sleep, as after a high priority push, and then the phone sleeps on.
"""
import re
import subprocess
import sys
import time

PACKAGE = "ua.olex.alerts"
FOLLOWED = 5  # reads after the first, FEED_LAG_PAUSES in CivilPush.kt
problems = []


def shell(command, check=True):
    done = subprocess.run(["adb", "shell", command], capture_output=True, text=True, timeout=120)
    if check and done.returncode:
        raise SystemExit(f"{command}: {done.stdout}{done.stderr}")
    return done.stdout


def log():
    return [line.split(" ", 2) for line in shell(f"run-as {PACKAGE} cat files/push-times.log", check=False).splitlines()]


def push(name, kind, limit, allowed=True):
    """One push and its own lines, once its first try ended or was stopped, or after [limit] seconds."""
    before = {words[1] for words in log()}
    if allowed:
        shell(f"cmd deviceidle tempwhitelist -d 10000 {PACKAGE}")
    shell(f"am broadcast -n {PACKAGE}/.PushReceiver --es push {kind}")
    deadline, lines = time.time() + limit, []
    while time.time() < deadline and not any(re.match(r"(end|stopped) ", rest) for _, _, rest in lines):
        time.sleep(1)
        lines = [words for words in log() if len(words) == 3 and words[1] not in before]
    print(f"== {name}")
    for head, _, rest in lines:
        print(f"  {head} {rest}")
    return "\n".join(f"{head} {rest}" for head, _, rest in lines)


def expect(text, *words, reads=0):
    problems.extend(f"no '{word}' in:\n{text}" for word in words if word not in text)
    good = len(re.findall(r"^S again .*changed=(?:true|false)", text, re.M))
    if good < reads:
        problems.append(f"{good} of {reads} later reads worked in:\n{text}")


def sleep_deeply():
    shell("input keyevent KEYCODE_SLEEP")
    shell("dumpsys battery unplug")
    shell("dumpsys deviceidle force-idle deep")
    state = shell("dumpsys deviceidle get deep").strip()
    if state != "IDLE":
        raise SystemExit("The emulator does not sleep: " + state)


def stages():
    awake = push("screen on", "test", 40)
    expect(awake, "screen=1", "S work ", "S read ", "changed=false", "S shown ", "ahead=", "S end ")
    if "Test push, not an alert" not in shell("dumpsys notification --noredact"):
        problems.append("The test's notice is not up")
    sleep_deeply()
    expect(push("deep sleep", "test", 40), "asleep=1", "changed=false", "S shown ", "ahead=", "S end ")
    expect(push("deep sleep, two minutes of reads", "follow", 170), "asleep=1", "S end ", reads=FOLLOWED)
    sleep_deeply()
    expect(push("deep sleep, a real push's work", "civil", 170), "asleep=1", "S end ", reads=FOLLOWED)
    # The other side of it, long after the ten seconds of the push before: what FCM's high priority is worth.
    time.sleep(12)
    sleep_deeply()
    push("deep sleep, without the ten seconds FCM gives", "test", 40, allowed=False)


def limit():
    # The smallest limit Android accepts, so that its end comes within minutes. It is 10 minutes in 24 hours for a seldom used app.
    subprocess.run(["adb", "root"], check=True)
    subprocess.run(["adb", "wait-for-device"], check=True)
    for bucket in ("rare", "restricted"):
        shell(f"cmd device_config put jobscheduler qc_ej_limit_{bucket}_ms 300000")
    shell(f"am set-standby-bucket {PACKAGE} rare")
    for number in range(1, 4):
        sleep_deeply()
        expect(push(f"seldom used app, two minutes of reads no. {number}", "follow", 170), "bucket=40", "S shown ")
        for line in shell(f"dumpsys jobscheduler {PACKAGE}").splitlines():
            if re.search(r"remaining in EJ quota|qc_ej_limit_rare", line):
                print("    " + line.strip())


def main(apk, part):
    subprocess.run(["adb", "install", "-r", apk], check=True)
    shell(f"pm grant {PACKAGE} android.permission.POST_NOTIFICATIONS")
    shell("input keyevent KEYCODE_WAKEUP; wm dismiss-keyguard")
    print("Android", shell("getprop ro.build.version.sdk").strip())
    shell(f"am start -W -n {PACKAGE}/.MeasureActivity --es mode PUSH")
    time.sleep(20)
    shell("input keyevent KEYCODE_HOME")
    {"stages": stages, "limit": limit}[part]()
    if problems:
        raise SystemExit("\n".join(problems))


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
