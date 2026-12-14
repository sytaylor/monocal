#!/usr/bin/env python3
"""Hand one APK to a phone on the same Wi-Fi.

Serves a single file at a long random address, shows that address as a QR code, and stops by
itself: a minute and a half after the phone last asked for the file, or after ten minutes.
Nothing else on this Mac is reachable through it.

Know what this is. It is plain HTTP on the local network. The random address keeps the file
from anyone who is merely on the same Wi-Fi, but not from someone who can watch or redirect the
network's traffic, and the phone has no way to check that the file it received is the one this
Mac sent. Use it on a network you trust, such as your own home Wi-Fi. Anywhere else, use USB.

Usage: serve_apk.py path/to/Monocal.apk
"""
import http.server
import os
import secrets
import shutil
import socket
import subprocess
import sys
import threading
import time

LIFETIME = 600        # seconds before giving up
QUIET = 90            # seconds to stay up after the phone last asked (it may ask again once you confirm the download)


def lan_address() -> str:
    """The address the phone can reach this Mac on: the Wi-Fi one, not a VPN's."""
    # Ask macOS which device is the Wi-Fi, then for that device's address. With a VPN up, the
    # "route to the internet" is the VPN, and a phone on the Wi-Fi could never reach that address.
    try:
        ports = subprocess.run(["networksetup", "-listallhardwareports"], capture_output=True, text=True, timeout=5).stdout
        device, wifi = None, False
        for line in ports.splitlines():
            if line.startswith("Hardware Port:"):
                wifi = "Wi-Fi" in line or "AirPort" in line
            elif line.startswith("Device:") and wifi:
                device = line.split(":", 1)[1].strip()
                break
        if device:
            found = subprocess.run(["ipconfig", "getifaddr", device], capture_output=True, text=True, timeout=5).stdout.strip()
            if found:
                return found
    except (OSError, subprocess.SubprocessError):
        pass
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    try:
        s.connect(("192.0.2.1", 9))  # sends nothing: only asks the system which interface it would use
        return s.getsockname()[0]
    finally:
        s.close()


def main() -> int:
    if len(sys.argv) != 2 or not os.path.isfile(sys.argv[1]):
        print(__doc__)
        return 2
    sys.stdout.reconfigure(line_buffering=True)  # so the steps appear in order, even when output is piped
    apk = os.path.abspath(sys.argv[1])
    size = os.path.getsize(apk)
    path = "/" + secrets.token_urlsafe(18) + "/Monocal.apk"
    done = threading.Event()
    last = [0.0]          # when the phone last finished fetching the file

    class Handler(http.server.BaseHTTPRequestHandler):
        server_version = "Monocal"
        sys_version = ""

        def log_message(self, *_):  # keep the terminal quiet
            pass

        def _head(self) -> bool:
            if self.path != path:
                self.send_error(404)
                return False
            self.send_response(200)
            self.send_header("Content-Type", "application/vnd.android.package-archive")
            self.send_header("Content-Length", str(size))
            self.send_header("Content-Disposition", 'attachment; filename="Monocal.apk"')
            self.send_header("Cache-Control", "no-store")
            self.end_headers()
            return True

        def do_HEAD(self):
            self._head()

        def do_GET(self):
            if not self._head():
                return
            try:
                with open(apk, "rb") as f:
                    shutil.copyfileobj(f, self.wfile)
            except (BrokenPipeError, ConnectionResetError):
                return  # the phone hung up part way; it will ask again
            if not done.is_set():
                print("\nThe phone has asked for the file. Confirm the download on the phone, open it, and tap Install.")
            last[0] = time.time()
            done.set()

    try:
        host = lan_address()
    except OSError:
        print("This Mac is not on a network. Join the same Wi-Fi as the phone and run this again.")
        return 1
    if host.startswith("127."):
        print("Could not find this Mac's Wi-Fi address. Join the same Wi-Fi as the phone and run this again.")
        return 1

    server = http.server.ThreadingHTTPServer((host, 0), Handler)
    url = f"http://{host}:{server.server_address[1]}{path}"
    threading.Thread(target=server.serve_forever, daemon=True).start()

    print()
    if shutil.which("qrencode"):
        subprocess.run(["qrencode", "-t", "ANSIUTF8", "-m", "2", url], check=False)
    print(f"""
  1. Put the phone on the same Wi-Fi as this Mac.
  2. Point the phone's camera at the code above and open the link.
     (Or type it into the phone's browser: {url} )
  3. Open the downloaded file and tap Install. The first time, Android asks you to
     allow your browser to install apps: allow it, then go back and tap Install.

  If macOS asks whether Python may accept incoming connections, choose Allow.
  Only do this on a Wi-Fi you trust. The file is sent unencrypted.
  Waiting for the phone. This stops by itself; press Ctrl-C once the app is installed.""")

    started = time.time()
    try:
        while time.time() - started < LIFETIME:
            # Stay up until the phone has been quiet for a while: browsers often fetch a second
            # time once the user confirms, and that can be long after the first request.
            if done.wait(timeout=1) and time.time() - last[0] > QUIET:
                break
            if done.is_set():
                time.sleep(1)
        else:
            print("\nNo phone collected the file in ten minutes. Run ./install.sh again when ready.")
    except KeyboardInterrupt:
        print()
    server.shutdown()
    return 0 if done.is_set() else 1


if __name__ == "__main__":
    sys.exit(main())
