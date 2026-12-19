$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
Copy-Item vision.py build/kit/
Copy-Item desktop.txt build/kit/
Copy-Item ../app/src/main/assets build/kit/ -Recurse -Force
java -ea "-Dsrt.home=build/kit" "-Dsrt.data=build" -cp "build/*" si.srtprevajalnik.gpt.Checks
if ($LASTEXITCODE) {throw 'Desktop tests'}
java -ea "-Dsrt.home=build/kit" "-Dsrt.data=build" -cp "build/*" si.srtprevajalnik.gpt.WindowChecks
if ($LASTEXITCODE) {throw 'Window checks'}
java -ea "-Dsrt.home=build/kit" "-Dsrt.data=build" -cp "build/*" si.srtprevajalnik.gpt.NetworkChecks
if ($LASTEXITCODE) {throw 'Network checks'}
