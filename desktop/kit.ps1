$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
function Get-Archive($Url,$File,$Sha) {
  curl.exe -fLsS --retry 4 $Url -o $File
  if ($LASTEXITCODE -or (Get-FileHash $File).Hash -ne $Sha) { throw "Invalid package $File" }
}
New-Item -ItemType Directory -Force build/kit/python | Out-Null
Get-Archive https://www.python.org/ftp/python/3.12.10/python-3.12.10-embed-amd64.zip build/python.zip 4acbed6dd1c744b0376e3b1cf57ce906f9dc9e95e68824584c8099a63025a3c3
Expand-Archive build/python.zip build/kit/python -Force
python -m pip install --only-binary=:all: --no-compile -r requirements.txt -t build/kit/python/packages
if ($LASTEXITCODE) {throw 'pip'}
Add-Content build/kit/python/python312._pth "`npackages`nimport site" -Encoding ascii
& build/kit/python/python.exe -c "import tesserocr, numpy, av, yt_dlp; from PIL import Image; from ai_edge_litert.interpreter import Interpreter; n=Interpreter(model_path='../app/src/main/assets/inpainting/migan.tflite'); n.allocate_tensors(); print(n.get_input_details()[0]['shape']); print(av.__version__); print(tesserocr.tesseract_version())"
if ($LASTEXITCODE) {throw 'Python runtime'}
Get-Archive https://github.com/GyanD/codexffmpeg/releases/download/9.1/ffmpeg-9.1-essentials_build.zip build/ff.zip b9bbbb3acece000cbeec994f856649354e52c773807841e78908374b24d658fd
Expand-Archive build/ff.zip build/ff -Force
Copy-Item build/ff/*/bin/*.exe build/kit/
Copy-Item build/ff/*/LICENSE* build/kit/
& build/kit/ffmpeg.exe -hide_banner -filters | Select-String 'ass |arnndn|dialoguenhance'
if ($LASTEXITCODE) { throw 'FFmpeg' }
Get-Archive https://github.com/denoland/deno/releases/download/v2.9.9/deno-x86_64-pc-windows-msvc.zip build/deno.zip efdeb5d780faba02b4af2dddaaae6b360c188f97f0e43774df56e0240b7aeade
Expand-Archive build/deno.zip build/kit -Force
