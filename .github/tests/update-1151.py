"""Install the public ARM64 APKs on a disposable Android 15 Google APIs emulator."""
import hashlib
import json
import re
import subprocess
import time
import xml.etree.ElementTree as ET


PACKAGE = "si.srtprevajalnik.gpt.preizkus"
ACTIVITY = f"{PACKAGE}/si.srtprevajalnik.gpt.HomeActivity"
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
    deadline = time.monotonic() + 65
    labels = []
    while time.monotonic() < deadline:
        adb("shell", "uiautomator", "dump", "/data/local/tmp/update-ui.xml")
        tree = ET.fromstring(adb("exec-out", "cat", "/data/local/tmp/update-ui.xml"))
        labels = [node.get("text") for node in tree.iter("node") if node.get("text")]
        # A cold Google APIs image can display this system dialog over a healthy activity.
        if "Pixel Launcher isn't responding" in labels:
            for node in tree.iter("node"):
                if node.get("text") == "Close app":
                    x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds")))
                    adb("shell", "input", "tap", str((x1+x2)//2), str((y1+y2)//2))
                    time.sleep(1)
                    launch()
                    break
            continue
        for node in tree.iter("node"):
            if node.get("text") == label:
                x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds")))
                adb("shell", "input", "tap", str((x1+x2)//2), str((y1+y2)//2))
                return
        if labels and label in {"Odpri iz oblaka","Zapečenje in odstranjevanje podnapisov","Sinhroniziraj vse","AI-sinhronizacija in urejanje podnapisov","Obstoječi.srt", TITLE, "Predogled in urejanje", "Odpri prejšnje opravilo", "Shrani delne podnapise SRT"}:
            width, height = map(int, re.findall(r"(\d+)x(\d+)", adb("shell", "wm", "size").decode())[-1])
            adb("shell", "input", "swipe", str(width//2), str(height*3//4), str(width//2), str(height//3), "420")
        time.sleep(0.5)
    print(adb("logcat","-d","-t","120","ActivityTaskManager:I","AndroidRuntime:E","*:S").decode(errors="replace"),flush=True)
    raise AssertionError(f"Missing {label!r}. Visible labels: {labels}")


def file_digest(path):
    return hashlib.sha256(adb("exec-out", "cat", path)).digest()


print("Emulator ABIs:", adb("shell", "getprop", "ro.product.cpu.abilist").decode(), flush=True)
print(adb("install", "old.apk").decode(), flush=True)
check_version("1.15.0")
launch()
adb("shell", "am", "force-stop", PACKAGE)
adb("root")
adb("wait-for-device")
# Fixture only: simulate an existing edited result in 1.15.0's on-disk format.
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
jobs = f"/data/user/0/{PACKAGE}/files/jobs"
jid = "91acd888-c88e-4323-bf31-b76d17b08bcc"
adb("shell", "mkdir", "-p", jobs)
record = dict(id=jid, name="Obstoječi.srt", status="Ustavljeno", done=1, total=2, sourceLanguage="en", targetLanguage="sl")
for name, data in [
    ("index.json", json.dumps([record]).encode()),
    (jid+".source", b"4\n00:00:02,000 --> 00:00:03,000\nHello\n\n6\n00:00:05,000 --> 00:00:07,000\nAgain\n"),
    (jid+".json", json.dumps({"c0_l0":"Zdravo"}).encode())
]:
    path = f"{jobs}/{name}"
    adb("shell", f"cat > {path}", data=data)
    files.append(path)
adb("shell", "chown", "-R", owner, jobs)
adb("shell", "restorecon", "-RF", jobs)
legacy = f"/data/user/0/{PACKAGE}/files/video_speech"
adb("shell","mkdir","-p",legacy)
old_job = dict(uri="content://media/external/video/media/1",name="Prejšnji film.mp4",target="sl",duration=10000,size=1000000,status="Ustavljeno",speechVersion=2,done=1,total=2)
for filename, data in [("job.json",json.dumps(old_job).encode()),("output.srt",CAPTIONS.encode())]:
    path = f"{legacy}/{filename}"
    adb("shell",f"cat > {path}",data=data)
    files.append(path)
adb("shell","chown","-R",owner,legacy)
adb("shell","restorecon","-RF",legacy)
# Seed an interrupted sync with one committed upload, without sending any audio.
sync = f"/data/user/0/{PACKAGE}/files/sync-studio"
plan = f"/data/user/0/{PACKAGE}/files/sync-plan.json"
movie = "93027ae7-9296-46ce-8206-fa18426a328f"
part_dir = f"{sync}/{movie}." + "a"*64
adb("shell","mkdir","-p",part_dir)
sub = dict(id=ITEM, name="Test.sl.srt",video=movie)
for path,data in [
    (sync+"/library.json",json.dumps(dict(videos=[dict(id=movie,name="Test.mp4",uri="content://media/external/video/media/1",bytes=123456)],subs=[sub]))),
    (sync+"/"+ITEM+".srt",CAPTIONS),
    (part_dir+"/odsek-0.json",json.dumps(dict(size=3840000,rows=[[200,700,"Hello"]]))),
    (plan,json.dumps(dict(action="ai",run=ITEM,items=[dict(id=ITEM,name="Test.mp4")],next=0)))
]:
    adb("shell",f"cat > {path}",data=data.encode())
    files.append(path)
adb("shell","chown","-R",owner,sync,plan)
adb("shell","restorecon","-RF",sync,plan)
before = [file_digest(path) for path in files]
launch()
click("Pretvorba videa v zvok ter zvoka v datoteko s podnapisi")
click("Zvok v podnapise")
print(adb("install", "-r", "new.apk").decode(), flush=True)
check_version("1.15.1")
assert [file_digest(path) for path in files] == before, "Persisted data changed"
launch()
click("Pretvorba videa v zvok ter zvoka v datoteko s podnapisi")
click("Zvok v podnapise")
click(TITLE)
click("Predogled in urejanje")
assert [file_digest(path) for path in files] == before
print("Updated in place and selected the existing edited Slovenian subtitles.", flush=True)

adb("shell","am","force-stop",PACKAGE)
launch()
click("Prevajanje in pretvorba podnapisov")
click("Obstoječi.srt")
assert [file_digest(path) for path in files] == before
print("The upgraded subtitle module loaded the original queue, source and confirmed translation.",flush=True)

adb("shell","am","force-stop",PACKAGE)
launch()
click("AI API ključ (AI API Key)")
click("gpt-4.1-mini")
click("GPT-6 Luna")
time.sleep(1)
adb("shell","am","force-stop",PACKAGE)
launch()
click("AI API ključ (AI API Key)")
click("GPT-6 Luna")
print("Confirmed that the new GPT-6 selection persists across app launches.",flush=True)

adb("shell","am","force-stop",PACKAGE)
launch()
click("AI-sinhronizacija in urejanje podnapisov")
time.sleep(2)
adb("shell","uiautomator","dump","/data/local/tmp/sync.xml")
ui=ET.fromstring(adb("exec-out","cat","/data/local/tmp/sync.xml"))
buttons={node.get("text") for node in ui.iter("node") if node.get("enabled")=="true"}
assert {"Nadaljuj","Prekliči"} <= buttons,buttons
assert [file_digest(path) for path in files] == before
print("Confirmed pending sync, unchanged speech checkpoint and enabled Resume after update.",flush=True)
# After verifying the pending plan, use another unlinked subtitle on this disposable emulator.
adb("shell","am","force-stop",PACKAGE)
adb("shell","rm",plan)
def library():
    return json.loads(adb("exec-out","cat",sync+"/library.json"))

data=library()
extra="f6f7a9a0-75f4-4c62-9cc8-04569626ffa0"
name="ER.S01E02.Day.One.NF.WEB-DL.en.sl.srt"
data["subs"].append(dict(id=extra,name=name))
adb("shell",f"cat > {sync}/library.json",data=json.dumps(data).encode())
adb("shell",f"cat > {sync}/{extra}.srt",data=CAPTIONS.encode())
adb("shell","chown","-R",owner,sync)
adb("shell","restorecon","-RF",sync)
launch()
click("AI-sinhronizacija in urejanje podnapisov")
click("Sinhroniziraj vse")
click(name)
click("Test.mp4")
time.sleep(1)
assert {s["id"]:s.get("video") for s in library()["subs"]}=={ITEM:movie,extra:movie}
assert adb("exec-out","cat",sync+"/"+extra+".srt")==CAPTIONS.encode()
print("Confirmed missing-video prompt, direct selection and two subtitles sharing a video.",flush=True)

for action in ["Zapeči podnapise v video","Odpeči podnapise iz videa"]:
    adb("shell","am","force-stop",PACKAGE)
    launch()
    click("Zapečenje in odstranjevanje podnapisov")
    time.sleep(1)
    click(action)
    time.sleep(1)
    adb("shell","rm","-f","/data/local/tmp/action.xml","/data/local/tmp/cloud.xml")
    adb("shell","uiautomator","dump","/data/local/tmp/action.xml")
    nodes=ET.fromstring(adb("exec-out","cat","/data/local/tmp/action.xml"))
    visible=[(n.get("text"),n.get("bounds")) for n in nodes.iter("node") if n.get("text")]
    print("After opening",action,visible,flush=True)
    if any(t=="Odpeči podnapise iz videa" for t,b in visible):
        click(action)
        time.sleep(1)
    click("Odpri iz oblaka")
    adb("shell","uiautomator","dump","/data/local/tmp/cloud.xml")
    labels={n.get("text") for n in ET.fromstring(adb("exec-out","cat","/data/local/tmp/cloud.xml")).iter("node")}
    assert {"Google Drive","OneDrive","pCloud"} <= labels,labels
    print("Cloud provider picker accessible in",action,flush=True)
    adb("shell","input","keyevent","KEYCODE_BACK")
    time.sleep(0.7)
    title = action.split()[0]+" podnapise za serijo (do 30 epizod)"
    click(title)
    time.sleep(1)
    adb("shell","uiautomator","dump","/data/local/tmp/series.xml")
    labels={n.get("text") for n in ET.fromstring(adb("exec-out","cat","/data/local/tmp/series.xml")).iter("node")}
    assert {title,"Dodaj serijo","Odpri iz oblaka"} <= labels,labels
    assert ("Dodaj podnapise" in labels)==action.startswith("Zapeči"),labels
    print("Confirmed series screen",title,flush=True)

# The partial export opens the Android file picker. Leave it as the last UI test.
adb("shell","am","force-stop",PACKAGE)
launch()
click("Pretvorba videa iz URL-povezave")
click("Filmi iz naprave in oblaka")
click("Odpri prejšnje opravilo")
click("Shrani delne podnapise SRT")
assert all(file_digest(p)==h for p,h in zip(files,before) if p not in {plan,sync+"/library.json"})
print("The purple module opened the existing job and its partial subtitle export.", flush=True)
