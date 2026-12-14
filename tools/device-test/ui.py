#!/usr/bin/env python3
"""Small helpers for driving an emulator in tools/device-test/run.sh.

    ui.py texts                 print every piece of text on screen
    ui.py has "Week"            exit 0 if that text is on screen
    ui.py tap "Week"            tap the first thing showing exactly that text
    ui.py tap-like "Allow"      tap the first thing whose text contains that
    ui.py wait "Settings" [s]   wait until that text appears (default 10 s)

Talks to one device only: the running emulator, picked by its serial (emulator-NNNN) and
checked to be an emulator before anything is sent. "adb -e" is not used: it means "any TCP/IP
device", which includes a phone on wireless debugging.
"""
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

def emulator() -> list:
    """adb arguments naming the one running emulator, or stop."""
    lines = subprocess.run(["adb", "devices"], capture_output=True, text=True).stdout.splitlines()[1:]
    serials = [l.split()[0] for l in lines if l.strip().endswith("device") and re.match(r"emulator-\d+\b", l)]
    if len(serials) != 1:
        sys.exit(f"need exactly one running emulator, found {len(serials)}")
    adb = ["adb", "-s", serials[0]]
    if subprocess.run(adb + ["shell", "getprop", "ro.kernel.qemu"], capture_output=True, text=True).stdout.strip() != "1":
        sys.exit("that device is not an emulator; refusing")
    return adb


ADB = emulator()


def dump():
    for _ in range(4):
        out = subprocess.run(ADB + ["exec-out", "uiautomator", "dump", "/dev/tty"], capture_output=True, text=True).stdout
        start, end = out.find("<?xml"), out.rfind("</hierarchy>")
        if start >= 0 and end > start:
            try:
                return ET.fromstring(out[start:end + len("</hierarchy>")])
            except ET.ParseError:
                pass
        time.sleep(0.6)
    sys.exit("could not read the screen")


def nodes():
    for n in dump().iter("node"):
        text = n.get("text") or n.get("content-desc") or ""
        if text:
            yield text, n.get("bounds", "")


def centre(bounds):
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", bounds))
    return (x1 + x2) // 2, (y1 + y2) // 2


def find(want, exact=True):
    for text, bounds in nodes():
        if (text == want) if exact else (want.lower() in text.lower()):
            return bounds
    return None


def main():
    cmd, args = (sys.argv[1] if len(sys.argv) > 1 else ""), sys.argv[2:]
    if cmd == "texts":
        for text, _ in nodes():
            print(text.replace("\n", " / "))
    elif cmd == "has" and args:
        sys.exit(0 if find(args[0], exact=False) else 1)
    elif cmd in ("tap", "tap-like") and args:
        bounds = find(args[0], exact=cmd == "tap")
        if not bounds:
            sys.exit(f"not on screen: {args[0]}")
        x, y = centre(bounds)
        subprocess.run(ADB + ["shell", "input", "tap", str(x), str(y)], check=True)
        time.sleep(0.8)
    elif cmd == "wait" and args:
        deadline = time.time() + (float(args[1]) if len(args) > 1 else 10)
        while time.time() < deadline:
            if find(args[0], exact=False):
                return
            time.sleep(0.5)
        sys.exit(f"never appeared: {args[0]}")
    else:
        sys.exit(__doc__)


if __name__ == "__main__":
    main()
