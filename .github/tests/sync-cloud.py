"""Exercise the Android file picker, RSAF and an authenticated loopback WebDAV server."""
import json
import zipfile
import pathlib
import re
import secrets
import shutil
import subprocess as sp
import tempfile
import time
import xml.etree.ElementTree as ET

APP = "si.srtprevajalnik.gpt"
PORT = 18443
REMOTE = "SubtitleCloud"


def adb(*args, **kwargs):
    return sp.check_output(["adb", *args], **kwargs).decode().strip()


def nodes():
    for _ in range(3):
        try:
            adb("shell", "uiautomator", "dump", "/data/local/tmp/cloud-ui.xml")
            return list(ET.fromstring(adb("exec-out", "cat", "/data/local/tmp/cloud-ui.xml")).iter("node"))
        except (ET.ParseError, sp.CalledProcessError):
            time.sleep(1)
    raise RuntimeError("Cannot read the emulator window")


def tap(*choices, scroll=False, timeout=35):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        items = nodes()
        for choice in choices:
            for node in items:
                values = [node.get(k, "").casefold() for k in ("text", "content-desc", "resource-id")]
                if choice.casefold() in values and node.get("enabled") == "true":
                    a, b, c, d = map(int, re.findall(r"\d+", node.get("bounds")))
                    if c > a and d > b:
                        adb("shell", "input", "tap", str((a+c)//2), str((b+d)//2))
                        time.sleep(.5)
                        return
        if scroll:
            adb("shell", "input", "swipe", "500", "1870", "500", "700", "450")
        time.sleep(.5)
    visible = [n.get("text") or n.get("content-desc") for n in items if n.get("text") or n.get("content-desc")]
    raise AssertionError(f"Missing {choices}. Visible controls: {visible}")


def pick_root(label):
    tap("Show roots", "Show navigation drawer", "Navigate up", "Open navigation drawer")
    tap(label)

def open_remote(expected):
    for _ in range(3):
        if any(n.get("text") == expected for n in nodes()):
            return
        pick_root(REMOTE)
        deadline = time.monotonic() + 8
        while time.monotonic() < deadline:
            if any(n.get("text") == expected for n in nodes()):
                return
            time.sleep(.5)
    raise AssertionError(f"WebDAV location did not display {expected!r}")


def run(root, password):
    sp.check_call(["adb", "reverse", f"tcp:{PORT}", f"tcp:{PORT}"])
    obscured = sp.check_output(["rclone", "obscure", password], text=True).strip()
    config = root.parent / "cloud-test.conf"
    config.write_text(f"[{REMOTE}]\ntype = webdav\nurl = http://localhost:{PORT}/\nvendor = other\nuser = test\npass = {obscured}\n")
    adb("push", str(config), "/sdcard/Download/cloud-test.conf")
    adb("shell", "am", "broadcast", "-a", "android.intent.action.MEDIA_SCANNER_SCAN_FILE",
        "-d", "file:///sdcard/Download/cloud-test.conf")
    adb("shell", "wm", "size", "1080x2340")
    adb("shell", "wm", "density", "420")
    adb("shell", "pm", "grant", "com.chiller3.rsaf", "android.permission.POST_NOTIFICATIONS")
    adb("shell", "am", "start", "-W", "-n", "com.chiller3.rsaf/.settings.SettingsActivity")
    tap("Import configuration", scroll=True)
    pick_root("Downloads")
    tap("cloud-test.conf")
    # Distinguish provider setup/network failures from Files UI navigation failures.
    # Only the disposable emulator shell runs this diagnostic. The app uses SAF.
    adb("root")
    adb("wait-for-device")
    adb("reverse", f"tcp:{PORT}", f"tcp:{PORT}")
    listing = ""
    for _ in range(8):
        listing = adb("shell", "content", "query", "--uri",
                      f"content://com.chiller3.rsaf.documents/document/{REMOTE}%3A/children",
                      "--projection", "_display_name")
        if "cloud-film.mp4" in listing:
            break
        time.sleep(1)
    else:
        raise AssertionError(f"RSAF could not list the WebDAV fixture: {listing}")
    print("RSAF listed the video over authenticated WebDAV.", flush=True)
    adb("shell", "pm", "grant", APP, "android.permission.POST_NOTIFICATIONS")
    adb("shell", "am", "start", "-W", "-n", APP+"/.HomeActivity")
    tap("AI-sinhronizacija in urejanje podnapisov", scroll=True)
    tap("Odpri iz oblaka", scroll=True)
    tap("WebDAV")
    tap("Dodaj serijo")
    open_remote("cloud-film.mp4")
    tap("cloud-film.mp4")
    time.sleep(2)
    tap("Odpri iz oblaka", scroll=True)
    tap("WebDAV")
    tap("Dodaj podnapise")
    open_remote("cloud-film.sl.srt")
    tap("cloud-film.sl.srt")
    tap("Sinhroniziraj vse", scroll=True,timeout=60)
    time.sleep(4)
    tap("Shrani v oblak", scroll=True,timeout=60)
    tap("WebDAV")
    tap("ZIP")
    tap("Nadaljuj")
    open_remote("url-exports")
    tap("url-exports")
    tap("Use this folder","android:id/button1","com.google.android.documentsui:id/button_select")
    tap("Allow","android:id/button1")
    deadline = time.monotonic() + 60
    while time.monotonic() < deadline:
        try:
            with zipfile.ZipFile(root / "url-exports" / "AI-Sync.zip") as zipped:
                assert zipped.namelist()==["cloud-film.sl.sync.srt"]
                result=zipped.read(zipped.namelist()[0]).decode()
                print(result,flush=True)
                assert "Živjo" in result and "00:00:01,4" in result and "00:00:10,2" in result
                print("Verified actual WebDAV video and SRT, local sync and exported ZIP",flush=True)
                return
        except (FileNotFoundError,zipfile.BadZipFile):
            time.sleep(1)
    raise AssertionError([n.get("text") for n in nodes()])

if __name__ == "__main__":
    with tempfile.TemporaryDirectory() as location:
        temp = pathlib.Path(location)
        root = temp / "remote"
        root.mkdir()
        (root / "url-exports").mkdir()
        shutil.copy("app/src/androidTest/assets/sync-dialogue.mp4",root/"cloud-film.mp4")
        (root / "cloud-film.sl.srt").write_text('14\n00:00:00,440 --> 00:00:01,040\nŽivjo!\n\n15\n00:00:03,540 --> 00:00:04,960\nPreizkus časa.\n\n16\n00:00:08,560 --> 00:00:09,260\nŠe se vidimo.\n')
        password = secrets.token_urlsafe(24)
        with (temp/"dav.log").open("w") as log:
            server = sp.Popen(["rclone","serve","webdav",str(root),"--addr",f"127.0.0.1:{PORT}",
                               "--user","test","--pass",password], stdout=log, stderr=log)
            try:
                run(root, password)
            finally:
                server.terminate()
                server.wait(timeout=10)
