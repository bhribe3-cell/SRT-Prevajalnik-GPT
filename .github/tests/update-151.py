"""Install the public ARM64 APKs on a disposable Android 15 Google APIs emulator."""
import hashlib
import json
import re
import subprocess
import time
import xml.etree.ElementTree as ET


PACKAGE = "si.srtprevajalnik.gpt.preizkus"
ACTIVITY = f"{PACKAGE}/si.srtprevajalnik.gpt.MainActivity"
ITEM = "685c9da1-15f9-4807-981c-767224699f97"
TITLE = "Preizkus nadgradnje.mp4"
CAPTIONS = "1\n00:00:00,400 --> 00:00:01,100\nUrejeni podnapisi: č, š in ž.\n"
ROOT = f"/data/user/0/{PACKAGE}/files/media-captions"
RESULT = f"{ROOT}/{ITEM}/result.srt"


def adb(*args, data=None):
    return subprocess.run(["adb", *args], input=data, capture_output=False,
                          stdout=subprocess.PIPE, check=True).stdout


def launch(activity=ACTIVITY):
    adb("shell", "am", "start", "-W", "-n", activity)


def check_version(name):
    fields = adb("shell", "dumpsys", "package", PACKAGE).decode()
    assert f"versionName={name}" in fields, f"Expected {name}"
    print(f"Installed {PACKAGE} {name}", flush=True)


def click(label):
    deadline = time.monotonic() + 40
    labels = []
    while time.monotonic() < deadline:
        adb("shell", "uiautomator", "dump", "/data/local/tmp/update-ui.xml")
        tree = ET.fromstring(adb("exec-out", "cat", "/data/local/tmp/update-ui.xml"))
        labels = [node.get("text") for node in tree.iter("node") if node.get("text")]
        for node in tree.iter("node"):
            if node.get("text") == label:
                x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds")))
                adb("shell", "input", "tap", str((x1+x2)//2), str((y1+y2)//2))
                return
        time.sleep(0.5)
    raise AssertionError(f"Missing {label!r}. Visible labels: {labels}")


def file_digest(path):
    return hashlib.sha256(adb("exec-out", "cat", path)).digest()


print("Emulator ABIs:", adb("shell", "getprop", "ro.product.cpu.abilist").decode(), flush=True)
print(adb("install", "old.apk").decode(), flush=True)
check_version("1.5.0")
launch()
adb("shell", "am", "force-stop", PACKAGE)
adb("root")
adb("wait-for-device")
# Fixture only: simulate an existing edited result in 1.5.0's on-disk format.
owner = adb("shell", "stat", "-c", "%u:%g", f"/data/user/0/{PACKAGE}").decode().strip()
assert re.fullmatch(r"\d+:\d+", owner)
adb("shell", "mkdir", "-p", f"{ROOT}/{ITEM}")
queue = {"folder": "", "format": "MP3", "bitrate": 192, "items": [
    {"id": ITEM, "name": TITLE, "uri": "content://media/external/video/media/1",
     "status": "Končano", "error": "", "pending": ""}]}
adb("shell", f"cat > {ROOT}/queue.json", data=json.dumps(queue).encode())
adb("shell", f"cat > {RESULT}", data=CAPTIONS.encode())
adb("shell", "chown", "-R", owner, ROOT)
adb("shell", "restorecon", "-RF", ROOT)
files = [f"{ROOT}/queue.json", RESULT]
before = [file_digest(path) for path in files]
launch(f"{PACKAGE}/si.srtprevajalnik.gpt.HomeActivity")
click("Convert Video to Audio & Audio to SRT")
click("Podnapisi iz zvoka ali filma")
print(adb("install", "-r", "new.apk").decode(), flush=True)
check_version("1.5.1")
assert [file_digest(path) for path in files] == before, "Persisted data changed"
launch(f"{PACKAGE}/si.srtprevajalnik.gpt.HomeActivity")
click("Convert Video to Audio & Audio to SRT")
click("Zapeči podnapise v film")
click("Uporabi podnapise iz aplikacije")
click(f"Video in zvok · {TITLE} · sl")
click(f"Video in zvok · {TITLE} · sl")  # The accepted selection now appears as a label.
assert [file_digest(path) for path in files] == before
print("Updated in place and selected the existing edited Slovenian subtitles.", flush=True)
