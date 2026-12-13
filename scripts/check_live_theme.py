"""Run the kit's frame check on the actual Alerts timetable editor in a disposable emulator."""
import argparse
import json
import os
from pathlib import Path
import re
import subprocess as sp
import time
import xml.etree.ElementTree as ET

import numpy as np
from PIL import Image


def run(*args):
    return sp.check_output(args, encoding="utf-8", errors="replace", timeout=50).strip()


def pull_recording(device, remote, movie):
    """Retry transport errors only. Never replace a bad transition with a new take."""
    partial = movie.with_suffix(".part")
    for attempt in range(3):
        try:
            size = int(device.adb("shell", "stat", "-c", "%s", remote))
            if size <= 0:
                raise OSError("Empty screen recording")
            device.adb("pull", remote, partial)
            if partial.stat().st_size != size:
                raise OSError("Incomplete screen recording")
            partial.replace(movie)
            return
        except (sp.CalledProcessError, sp.TimeoutExpired, OSError, ValueError) as error:
            partial.unlink(missing_ok=True)
            if attempt == 2:
                raise
            print(f"Retrying {movie.name} transfer: {error}", flush=True)
            time.sleep(1 + attempt)


def check_frames(movie):
    width, height = 192, 320
    raw = sp.check_output(["ffmpeg", "-v", "error", "-i", str(movie), "-vf",
        f"crop=iw*0.9:ih*0.8,scale={width}:{height}", "-fps_mode", "passthrough",
        "-pix_fmt", "gray", "-f", "rawvideo", "-"], timeout=90)
    frames = np.frombuffer(raw, dtype=np.uint8).reshape(-1, height, width)
    if len(frames) < 3:
        raise RuntimeError("Too few encoded frames")
    bad = [i for i, f in enumerate(frames) if f.max() <= 6 or f.min() >= 249 or np.ptp(f) < 8]
    if bad:
        raise RuntimeError(f"Plain application frame at {bad}")
    return len(frames)


class Emulator:
    def __init__(self):
        devices = re.findall(r"^(emulator-\d+)\s+device$", run("adb", "devices"), re.M)
        serial = os.environ.get("ANDROID_SERIAL")
        if serial is None and len(devices) == 1:
            serial = devices[0]
        if serial not in devices:
            raise RuntimeError(f"Expected an emulator serial, available {devices}")
        self.prefix = ["adb", "-s", serial]
        if "1" not in (self.adb("shell", "getprop", "ro.kernel.qemu"), self.adb("shell", "getprop", "ro.boot.qemu")):
            raise RuntimeError("A disposable emulator is required")

    def adb(self, *args):
        return run(*self.prefix, *map(str, args))

    def keyboard_visible(self):
        # The input method service may still be switching focus immediately after typing.
        for attempt in range(3):
            try:
                return "mInputShown=true" in self.adb("shell", "dumpsys", "input_method")
            except (sp.CalledProcessError, sp.TimeoutExpired):
                if attempt == 2:
                    raise
                time.sleep(.5 * (attempt + 1))

    def find(self, label, attribute="text", tap_target=False, contains=False, timeout=40):
        deadline = time.monotonic() + timeout
        visible = []
        while time.monotonic() < deadline:
            path = "/data/local/tmp/alerts-theme.xml"
            try:
                if "dumped to" not in self.adb("shell", "uiautomator", "dump", path):
                    time.sleep(.25)
                    continue
                root = ET.fromstring(self.adb("shell", "cat", path))
            except (sp.CalledProcessError, sp.TimeoutExpired, ET.ParseError):
                if time.monotonic() >= deadline:
                    raise
                time.sleep(.25)
                continue
            parents = {child: parent for parent in root.iter() for child in parent}
            visible = [(n.get("text") or n.get("content-desc")) for n in root.iter("node")
                       if n.get("text") or n.get("content-desc")]
            for n in root.iter("node"):
                value = n.get(attribute, "")
                matches = label in value if contains else value == label
                if matches:
                    if tap_target:
                        while n.get("clickable") != "true" and n in parents:
                            n = parents[n]
                    return list(map(int, re.findall(r"-?\d+", n.get("bounds"))))
            time.sleep(.25)
        raise RuntimeError(f"Missing {attribute} {label}. Visible labels: {visible}")

    def tap(self, bounds):
        x1, y1, x2, y2 = bounds
        self.adb("shell", "input", "tap", (x1 + x2) // 2, (y1 + y2) // 2)

    def install(self, apk):
        self.adb("install", "-r", "-d", apk)
        self.adb("shell", "pm", "grant", "ua.olex.alerts", "android.permission.POST_NOTIFICATIONS")
        self.adb("shell", "am", "start", "-W", "-n", "ua.olex.alerts/.MainActivity")

    def screenshot(self, path):
        path.write_bytes(sp.check_output([*self.prefix, "exec-out", "screencap", "-p"], timeout=20))


def tile(device, output):
    component = "ua.olex.alerts/.AlertTile"
    original = device.adb("shell", "settings", "get", "secure", "sysui_qs_tiles")
    try:
        device.adb("shell", "cmd", "statusbar", "add-tile", component)
        device.adb("shell", "settings", "put", "secure", "sysui_qs_tiles", "'custom(" + component + ")'")
        for theme, mode in (("light", "no"), ("dark", "yes")):
            device.adb("shell", "cmd", "uimode", "night", mode)
            device.adb("shell", "cmd", "statusbar", "collapse")
            time.sleep(.5)
            device.adb("shell", "input", "keyevent", "KEYCODE_HOME")
            device.adb("shell", "cmd", "statusbar", "expand-settings")
            # A fresh installation has no outage subqueue. Android composes this
            # tile description with the current alert label on some releases.
            try:
                bounds = device.find("Choose your subqueue", "content-desc", contains=True)
            except RuntimeError:
                # System UI can collapse the shade as the new theme is applied.
                device.adb("shell", "cmd", "statusbar", "expand-settings")
                bounds = device.find("Choose your subqueue", "content-desc", contains=True)
            time.sleep(.4)
            screen = output / f"quick-settings-{theme}.png"
            device.screenshot(screen)
            with Image.open(screen) as image:
                image.crop(tuple(bounds)).save(output / f"tile-{theme}.png")
            device.adb("shell", "cmd", "statusbar", "collapse")
    finally:
        device.adb("shell", "cmd", "statusbar", "collapse")
        if original == "null":
            device.adb("shell", "settings", "delete", "secure", "sysui_qs_tiles")
        else:
            device.adb("shell", "settings", "put", "secure", "sysui_qs_tiles", "'" + original + "'")


def editor(device, output):
    device.adb("shell", "cmd", "uimode", "night", "no")
    device.adb("shell", "am", "start", "-S", "-W", "-n", "ua.olex.alerts/.MainActivity")
    device.tap(device.find("Classes", tap_target=True))
    for attempt in range(3):
        device.tap(device.find("Timetable settings", "content-desc", tap_target=True))
        try:
            initial = device.find("Paste text", timeout=8)
            break
        except RuntimeError:
            if attempt == 2:
                raise
            # Retry only while the Classes toolbar is still on screen.
            device.find("Timetable settings", "content-desc", timeout=4)
    device.adb("shell", "input", "swipe", 400, 910, 400, 760, 500)
    anchor = device.find("Paste text")
    if anchor == initial:
        raise RuntimeError("Scroll fixture did not move")
    device.tap(anchor)
    device.tap(device.find("android.widget.EditText", "class"))
    device.adb("shell", "input", "text", "PixelSample")
    device.find("PixelSample")
    if device.keyboard_visible():
        device.adb("shell", "input", "keyevent", "KEYCODE_BACK")
        device.find("PixelSample")
    device.screenshot(output / "editor-before.png")
    results = []
    for theme, mode in (("dark", "yes"), ("light", "no")):
        remote = f"/data/local/tmp/alerts-{theme}-{time.monotonic_ns()}.mp4"
        movie = output / f"editor-{theme}.mp4"
        recorder = sp.Popen([*device.prefix, "shell", "screenrecord", "--size", "480x800", "--time-limit", "9", remote])
        try:
            time.sleep(1.5)
            if recorder.poll() is not None:
                raise RuntimeError("Screen recording did not start")
            device.adb("shell", "cmd", "uimode", "night", mode)
            device.find("Paste a timetable")
            device.find("PixelSample")
            if recorder.wait(timeout=18):
                raise RuntimeError("Recording failed")
        finally:
            if recorder.poll() is None:
                recorder.terminate()
        pull_recording(device, remote, movie)
        device.screenshot(output / f"editor-{theme}.png")
        results.append(dict(theme=theme, frames=check_frames(movie)))
    def luminance(theme):
        with Image.open(output / f"editor-{theme}.png") as im:
            return float(np.median(np.asarray(im.convert("L"))[im.height//2:im.height*8//10]))
    if luminance("light") < luminance("dark") + 30:
        raise RuntimeError("The editor did not visibly change palette")
    device.adb("shell", "input", "keyevent", "KEYCODE_BACK")
    if device.find("Paste text") != anchor:
        raise RuntimeError("Underlying timetable lost its scroll position")
    (output / "live-theme.json").write_text(json.dumps(dict(anchor=anchor, transitions=results), indent=2), encoding="utf8")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("--tile-only", action="store_true")
    args = parser.parse_args()
    args.output.mkdir(parents=True, exist_ok=True)
    device = Emulator()
    device.adb("shell", "wm", "size", "824x1400")
    device.adb("shell", "wm", "density", "320")
    device.adb("shell", "input", "keyevent", "KEYCODE_WAKEUP")
    device.adb("shell", "wm", "dismiss-keyguard")
    device.install(args.apk)
    if not args.tile_only:
        editor(device, args.output)
    tile(device, args.output)
