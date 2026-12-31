#!/usr/bin/env python3
"""Drives the release APK on a running emulator, with synthetic data only.

A second device (bridge/examples/desktop_peer.rs) shares a vault through a
local WebDAV server. The phone joins, edits while the server and network are
down, and the edit must reach the other device after the connection returns,
with the app closed. Then a fresh phone joins a computer that keeps the store
itself, with a pairing code and no storage server. Last, the app updates
itself to a newer build while nobody is using it.

Usage: emulator_test.py <apk> <newer apk> <desktop_peer binary> <output dir>
Both APKs need the same key and DENOTE_TEST_UPDATE_SERVER=http://localhost:8334;
the newer one is built with DENOTE_TEST_VERSION=9.9.9.
Needs adb, rclone and an emulator that is safe to change.
"""

import functools
import hashlib
import http.server
import json
import re
import subprocess
import sys
import threading
import time
import xml.etree.ElementTree as ET
from pathlib import Path

PACKAGE = "dev.mbianchi.denote"
PORT = 8333
URL = f"http://localhost:{PORT}"

UPDATE_PORT = 8334
UPDATE_VERSION = "9.9.9"

apk, newer_apk, peer, output = sys.argv[1], Path(sys.argv[2]), sys.argv[3], Path(sys.argv[4])
output.mkdir(parents=True, exist_ok=True)
store, desktop = output / "store", output / "desktop"
server = None
computer = None


def run(*command, check=True, timeout=120):
    result = subprocess.run(command, capture_output=True, text=True, timeout=timeout)
    if check and result.returncode:
        raise RuntimeError(f"{' '.join(command)} failed:\n{result.stdout}{result.stderr}")
    return result.stdout


def adb(*command, **options):
    return run("adb", *command, **options)


def shell(command, **options):
    return adb("shell", command, **options)


def nodes():
    """Visible nodes as (label, centre x, centre y)."""
    shell("uiautomator dump /sdcard/ui.xml", check=False)
    try:
        root = ET.fromstring(adb("exec-out", "cat", "/sdcard/ui.xml", check=False))
    except ET.ParseError:
        return []
    found = []
    for node in root.iter("node"):
        left, top, right, bottom = map(int, re.findall(r"-?\d+", node.get("bounds", "[0,0][0,0]")))
        for label in {node.get("text"), node.get("content-desc")} - {"", None}:
            found.append((label, (left + right) // 2, (top + bottom) // 2))
    return found


def locate(label, seconds=30, scroll=False, partial=False):
    deadline = time.monotonic() + seconds
    while True:
        seen = nodes()
        for text, x, y in seen:
            if text == label or (partial and label in text):
                return x, y
        if time.monotonic() > deadline:
            raise AssertionError(f"{label!r} never appeared. On screen: {[text for text, _, _ in seen]}")
        if scroll:
            shell("input swipe 540 1400 540 900 300")
        time.sleep(0.5)


def tap(label, **options):
    x, y = locate(label, **options)
    shell(f"input tap {x} {y}")
    time.sleep(0.7)


def tap_start(label, **options):
    """Taps the start of a text, where a link that opens its line sits."""
    _, y = locate(label, **options)
    shell(f"input tap 100 {y}")
    time.sleep(0.7)


def type_text(text):
    shell("input text '" + text.replace(" ", "%s") + "'")
    time.sleep(0.5)


def hide_keyboard():
    if "mInputShown=true" in shell("dumpsys input_method"):
        shell("input keyevent KEYCODE_BACK")
        time.sleep(0.7)


def fill(label, text):
    tap(label, scroll=True)
    type_text(text)
    hide_keyboard()


def launch():
    shell(f"am start -W -n {PACKAGE}/.MainActivity")


def start_server():
    global server
    server = subprocess.Popen(
        ["rclone", "serve", "webdav", str(store), "--addr", f"localhost:{PORT}",
         "--user", "tester", "--pass", "synthetic"],
        stderr=(output / "webdav.log").open("a"),
    )
    time.sleep(2)
    if server.poll() is not None:
        raise RuntimeError("The WebDAV server did not start")


def stop_server():
    if server and server.poll() is None:
        server.terminate()
        server.wait(timeout=10)


def step(title):
    print(f"-- {title}", flush=True)


def test():
    step("The other device shares a vault")
    store.mkdir(exist_ok=True)
    start_server()
    assert "from the desktop" in run(peer, "seed", str(desktop), URL)

    step("The app starts")
    adb("install", "-r", apk)
    # Fails before Android 13, which has no such permission.
    shell(f"pm grant {PACKAGE} android.permission.POST_NOTIFICATIONS", check=False)
    adb("reverse", f"tcp:{PORT}", f"tcp:{PORT}")
    adb("logcat", "-c")
    launch()
    locate("No vaults on this phone", seconds=60)

    step("A note survives a restart")
    tap("New vault")
    fill("Name", "Phone")
    tap("Create")
    tap("Phone")
    tap("New note")
    fill("Name", "Idea")
    tap("Create")
    locate("Saved")
    shell("input tap 540 1000")
    type_text("typed on the phone")
    locate("typed on the phone")
    locate("Saved")
    shell(f"am force-stop {PACKAGE}")
    launch()
    tap("Phone", seconds=60)
    tap("Idea.md")
    locate("typed on the phone")

    step("A link opens another note, and one leaving the app asks first")
    tap("Back")
    tap("New note")
    fill("Name", "Links")
    tap("Create")
    locate("Saved")
    shell("input tap 540 1000")
    type_text("[[Idea]]")
    shell("input keyevent KEYCODE_ENTER")
    shell("input keyevent KEYCODE_ENTER")
    type_text("[site](https://example.com)")
    locate("example.com", partial=True)
    locate("Saved")
    hide_keyboard()
    tap("Preview")
    tap_start("Idea")
    locate("typed on the phone")
    tap("Back")
    tap_start("site")
    locate("Open this link?")
    locate("https://example.com")
    tap("Cancel")
    locate("Links.md")
    assert "Open this link?" not in [text for text, _, _ in nodes()], "Cancel left the question open"
    tap("Back")
    tap("Back")

    step("HTTPS certificates are verified by Android")
    tap("Sync")
    tap("Set up WebDAV or S3 storage instead")
    fill("Sync passphrase", "synthetic-passphrase")
    fill("WebDAV URL", "https://example.com/denote")
    fill("Username", "tester")
    fill("Password", "synthetic")
    adb("logcat", "-c")
    tap("Join sync", scroll=True)
    failure = ""
    deadline = time.monotonic() + 60
    while "Setting up sync failed" not in failure:
        assert time.monotonic() < deadline, "example.com was accepted as a sync store"
        time.sleep(1)
        failure = adb("logcat", "-d", "-s", "Denote")
    print(failure)
    for problem in ("unexpectedly", "certificate", "Unable to reach", "connect"):
        assert problem not in failure, f"HTTPS did not work: {problem!r}"

    step("The phone joins and downloads the shared vault")
    shell("input swipe 540 900 540 1400 300")
    tap("https://example.com/denote")
    shell("input keycombination 113 29")
    shell("input keyevent KEYCODE_DEL")
    type_text(URL)
    hide_keyboard()
    tap("Join sync", scroll=True)
    tap("Sync now", seconds=90)
    tap("Download to this phone", seconds=90, scroll=True)
    locate("Stop syncing", seconds=90, scroll=True)
    tap("Back")
    tap("Notes")
    tap("inbox.md")
    locate("from the desktop", partial=True)
    tap("Edit")
    x, y = locate("from the desktop", partial=True)

    step("Offline: edit, then close the app")
    stop_server()
    shell("svc wifi disable; svc data disable")
    shell(f"input tap {x} {y}")
    shell("input keycombination 113 123")
    type_text("edited offline")
    locate("edited offline", partial=True)
    locate("Saved")
    shell("input keyevent KEYCODE_HOME")
    time.sleep(3)
    shell(f"am kill {PACKAGE}")
    assert not shell(f"pidof {PACKAGE}", check=False).strip(), "The app is still running"

    step("Back online: the edit reaches the other device")
    start_server()
    assert "edited offline" not in run(peer, "sync", str(desktop), URL)
    shell("svc wifi enable; svc data enable")
    deadline = time.monotonic() + 300
    while "edited offline" not in run(peer, "sync", str(desktop), URL):
        assert time.monotonic() < deadline, "The offline edit never arrived"
        time.sleep(5)

    step("The store holds no plaintext")
    for file in store.rglob("*"):
        if file.is_file():
            assert b"edited offline" not in file.read_bytes(), f"{file} holds plaintext"
    stop_server()

    test_pairing()
    test_update()
    print("Passed")


def pairing_code(directory):
    """Starts a computer that keeps the store itself. The emulator reaches this machine at 10.0.2.2."""
    global computer
    computer = subprocess.Popen([peer, "serve", str(directory)], stdout=subprocess.PIPE, text=True)
    code = computer.stdout.readline().strip()
    assert code.startswith("denote-pair:"), f"No pairing code: {code!r}"
    return re.sub(r"h=[^&]*", "h=10.0.2.2", code)


def test_pairing():
    step("The scanner opens the camera")
    shell(f"pm clear {PACKAGE}")
    shell(f"pm grant {PACKAGE} android.permission.CAMERA")
    launch()
    locate("No vaults on this phone", seconds=60)
    tap("Sync")
    tap("Scan QR code")
    locate("Camera preview")
    tap("Close")

    step("The phone joins with a pairing code, without external storage")
    directory = output / "computer"
    code = pairing_code(directory)
    tap("Enter the code instead")
    fill("Pairing code", code)
    tap("Pair", scroll=True)
    # Clearing the app's data withdrew the permission, so it asks once sync is set up.
    tap("ALLOW", seconds=90)
    locate("Paired with Synthetic desktop", seconds=90)
    tap("Download to this phone", seconds=90, scroll=True)
    locate("Stop syncing", seconds=90, scroll=True)
    tap("Back")
    tap("Notes")
    tap("inbox.md")
    locate("from the desktop", partial=True)
    tap("Edit")
    x, y = locate("from the desktop", partial=True)

    step("An edit reaches the computer over the local network")
    shell(f"input tap {x} {y}")
    shell("input keycombination 113 123")
    type_text("edited after pairing")
    locate("edited after pairing", partial=True)
    locate("Saved")
    note = directory / "vaults/Notes/inbox.md"
    deadline = time.monotonic() + 120
    while "edited after pairing" not in note.read_text():
        assert time.monotonic() < deadline, "The edit never arrived"
        time.sleep(2)


def installed_version():
    return re.search(r"versionName=(\S+)", shell(f"dumpsys package {PACKAGE}")).group(1)


def serve_update():
    folder = output / "update"
    folder.mkdir()
    content = newer_apk.read_bytes()
    (folder / "denote.apk").write_bytes(content)
    (folder / "latest.json").write_text(json.dumps({
        "tag_name": f"v{UPDATE_VERSION}",
        "assets": [{
            "name": "denote.apk",
            "size": len(content),
            "digest": f"sha256:{hashlib.sha256(content).hexdigest()}",
            "browser_download_url": f"http://localhost:{UPDATE_PORT}/denote.apk",
        }],
    }))
    handler = functools.partial(http.server.SimpleHTTPRequestHandler, directory=str(folder))
    updates = http.server.ThreadingHTTPServer(("localhost", UPDATE_PORT), handler)
    threading.Thread(target=updates.serve_forever, daemon=True).start()
    adb("reverse", f"tcp:{UPDATE_PORT}", f"tcp:{UPDATE_PORT}")


def test_update():
    step("The app offers a new version")
    assert installed_version() != UPDATE_VERSION
    serve_update()
    shell(f"am force-stop {PACKAGE}")
    launch()
    locate(f"Denote {UPDATE_VERSION} is available", seconds=60)
    locate("Update")

    step("Once allowed, it installs by itself after the user leaves")
    shell(f"appops set {PACKAGE} REQUEST_INSTALL_PACKAGES allow")
    launch()
    locate(f"Denote {UPDATE_VERSION} is available", seconds=60)
    shell("input keyevent KEYCODE_HOME")
    deadline = time.monotonic() + 300
    while installed_version() != UPDATE_VERSION:
        assert time.monotonic() < deadline, "The update was never installed"
        time.sleep(5)

    step("The vaults are still there")
    # versionName flips before the install commits, which can still kill a launch.
    deadline = time.monotonic() + 120
    while True:
        launch()
        try:
            tap("Notes", seconds=15)
            break
        except AssertionError:
            if time.monotonic() > deadline:
                raise
    tap("inbox.md")
    locate("edited after pairing", partial=True)


try:
    test()
except BaseException:
    (output / "logcat.txt").write_text(adb("logcat", "-d", check=False))
    (output / "screen.xml").write_text(adb("exec-out", "cat", "/sdcard/ui.xml", check=False))
    (output / "screen.png").write_bytes(
        subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True).stdout
    )
    raise
finally:
    stop_server()
    if computer:
        computer.kill()
