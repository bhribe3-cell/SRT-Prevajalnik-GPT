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


def purple_roundtrip(root):
    adb("shell", "am", "force-stop", APP)
    adb("shell", "am", "start", "-W", "-n", APP+"/.HomeActivity")
    tap("Pretvorba videa iz URL-povezave")
    tap("Filmi iz naprave in oblaka")
    tap("Izvirni govor brez prevoda", scroll=True)
    tap("Odpri iz oblaka", scroll=True)
    tap("WebDAV")
    open_remote("cloud-film.mp4")
    tap("cloud-film.mp4")
    queue = "files/video-subtitle-studio"
    deadline = time.monotonic() + 30
    while time.monotonic() < deadline:
        record = sp.run(["adb", "shell", "run-as", APP, "cat", queue+"/queue.json"],
                        capture_output=True, text=True)
        if record.returncode == 0 and record.stdout.strip():
            items = json.loads(record.stdout)["items"]
            if items:
                break
        time.sleep(1)
    else:
        raise AssertionError("The purple module did not import the cloud film")
    assert len(items) == 1 and items[0]["original"]
    # Supply a completed transcript checkpoint. This tests offline resume and actual
    # export through the authenticated provider without making a billed API call.
    fixture = "1\n00:00:00,400 --> 00:00:01,100\nČaj in žoga.\n"
    dest = f'{queue}/{items[0]["id"]}'
    adb("shell", "run-as", APP, "mkdir", "-p", dest)
    sp.run(["adb","shell",f"run-as {APP} sh -c 'cat > {dest}/transcript.srt'"],
           input=fixture.encode(),check=True)
    tap("Ustvari podnapise / nadaljuj", scroll=True)
    tap("Shrani v oblak", scroll=True, timeout=75)
    tap("WebDAV")
    tap("Shrani vse kot ZIP")
    if not any(n.get("text") == REMOTE for n in nodes()):
        pick_root(REMOTE)
    tap("Save", "android:id/button1", "com.google.android.documentsui:id/button_save")
    deadline = time.monotonic() + 60
    while time.monotonic() < deadline:
        try:
            with zipfile.ZipFile(root / "Podnapisi.zip") as zipped:
                assert zipped.namelist() == ["cloud-film.und.srt"]
                assert zipped.read(zipped.namelist()[0]).decode() == fixture
                print("Verified purple video import, offline resume, and ZIP on WebDAV.", flush=True)
                return
        except (FileNotFoundError, zipfile.BadZipFile):
            time.sleep(1)
    raise AssertionError("No complete subtitle ZIP arrived on WebDAV")


def url_roundtrip(root):
    # Exercise the URL screen, foreground service, document tree grant and a real remote upload.
    folder = root / "url-exports"
    adb("shell", "am", "force-stop", APP)
    adb("shell", "am", "start", "-W", "-n", APP+"/.HomeActivity")
    tap("Pretvorba videa iz URL-povezave", scroll=True)
    field = next(n for n in nodes() if n.get("class") == "android.widget.EditText")
    x, y, right, bottom = map(int, re.findall(r"\d+", field.get("bounds")))
    adb("shell", "input", "tap", str((x+right)//2), str((y+bottom)//2))
    link = ("https://raw.githubusercontent.com/bhribe3-cell/SRT-Prevajalnik-GPT/"
            "bc97f5054a36d1b93664fd579170f76ce475af20/app/src/androidTest/assets/burn-sync.mp4")
    adb("shell", "input", "text", link)
    assert any(n.get("class") == "android.widget.EditText" and n.get("text") == link for n in nodes())
    # Submit through the editor action. On edge-to-edge Android the soft keyboard may
    # still be animating over the location of the button when adb finishes typing.
    adb("shell", "input", "keyevent", "KEYCODE_ENTER")
    deadline = time.monotonic() + 100
    while time.monotonic() < deadline:
        catalog = sp.run(["adb", "shell", "run-as", APP, "cat", "no_backup/url-video/catalog.json"],
                         capture_output=True, text=True)
        if catalog.returncode == 0 and json.loads(catalog.stdout)["page"] == link:
            break
        time.sleep(1)
    else:
        raise AssertionError("The submitted HTTPS video was not inspected")
    tap("Shrani v napravo", scroll=True, timeout=100)
    tap("Izberi oblačno mapo", scroll=True)
    tap("WebDAV", scroll=True)
    open_remote("url-exports")
    tap("url-exports")
    tap("Use this folder", "android:id/button1", "com.google.android.documentsui:id/button_select")
    tap("Allow", "android:id/button1")
    tap("Začni prenos in pretvorbo", scroll=True)
    deadline = time.monotonic() + 100
    while time.monotonic() < deadline:
        for output in folder.glob("*.video.mp4"):
            probe = sp.run(["ffprobe", "-v", "error", "-select_streams", "v:0", "-show_entries",
                            "stream=width,height", "-of", "csv=p=0", str(output)], capture_output=True, text=True)
            if probe.returncode == 0 and probe.stdout.strip() == "640,360":
                print("Verified HTTPS conversion and the exported video on authenticated WebDAV.", flush=True)
                return
        time.sleep(1)
    raise AssertionError("URL conversion did not deliver a playable video to WebDAV")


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
    tap("Pretvorba videa v zvok ter zvoka v datoteko s podnapisi")
    tap("Naloži iz oblaka", scroll=True)
    tap("WebDAV")
    open_remote("cloud-film.mp4")
    tap("cloud-film.mp4")
    tap("Pretvori v zvok", scroll=True)
    tap("Shrani v oblak", scroll=True, timeout=75)
    tap("WebDAV")
    tap("Izvozi datoteko")
    # MediaActivity passes the last cloud location to the real system Save As dialog.
    open_remote("cloud-film.mp4")
    tap("Save", "android:id/button1", "com.google.android.documentsui:id/button_save")
    result = root / "cloud-film.mp3"
    deadline = time.monotonic() + 90
    while time.monotonic() < deadline:
        if result.is_file() and result.stat().st_size:
            codec = sp.run(["ffprobe","-v","error","-select_streams","a:0","-show_entries","stream=codec_name",
                            "-of","csv=p=0",str(result)], capture_output=True, text=True)
            if codec.returncode == 0 and codec.stdout.strip() == "mp3":
                print("Authenticated WebDAV input and playable MP3 upload verified on the server.", flush=True)
                return
        time.sleep(2)
    raise AssertionError("The WebDAV server did not receive a playable MP3")


if __name__ == "__main__":
    with tempfile.TemporaryDirectory() as location:
        temp = pathlib.Path(location)
        root = temp / "remote"
        root.mkdir()
        (root / "url-exports").mkdir()
        shutil.copy("app/src/androidTest/assets/burn-sync.mp4",root/"cloud-film.mp4")
        password = secrets.token_urlsafe(24)
        with (temp/"dav.log").open("w") as log:
            server = sp.Popen(["rclone","serve","webdav",str(root),"--addr",f"127.0.0.1:{PORT}",
                               "--user","test","--pass",password], stdout=log, stderr=log)
            try:
                run(root, password)
                purple_roundtrip(root)
                url_roundtrip(root)
            finally:
                server.terminate()
                server.wait(timeout=10)
