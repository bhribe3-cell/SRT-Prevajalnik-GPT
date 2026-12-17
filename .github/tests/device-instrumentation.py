"""Run the APK's AndroidJUnitRunner on the connected emulator and verify its exit report."""
import re
import subprocess

package = "si.srtprevajalnik.gpt"
classes = ["HomeNavigationDeviceTest", "MediaConversionDeviceTest", "VoiceDeviceTest", "UnburnDeviceTest", "InpaintingDeviceTest", "VideoSizeDeviceTest", "SubtitleStudioDeviceTest", "BlueMediaDeviceTest", "UrlVideoDeviceTest", "SyncDeviceTest"]
selected = ",".join(package + "." + cls for cls in classes)
result = subprocess.run(
    ["adb", "shell", "am", "instrument", "-w", "-e", "class", selected,
     package + ".test/androidx.test.runner.AndroidJUnitRunner"],
    stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True, check=True,
)
print(result.stdout, flush=True)
if not re.search(r"^OK \([1-9]\d* tests?\)\s*$", result.stdout, re.MULTILINE):
    raise SystemExit("Android instrumentation did not report a successful run.")
