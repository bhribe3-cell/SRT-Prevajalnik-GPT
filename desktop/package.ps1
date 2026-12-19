$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
Copy-Item build/*.jar build/kit/
Copy-Item *.md build/kit/
$dir="build/image/SRTStudio"
New-Item -ItemType Directory -Force $dir | Out-Null
Copy-Item build/kit "$dir/app" -Recurse
jlink --add-modules "java.desktop,java.net.http,java.prefs,java.logging,java.naming,jdk.crypto.ec,jdk.charsets,jdk.localedata,jdk.unsupported,jdk.accessibility" --strip-debug --no-header-files --no-man-pages --output "$dir/runtime"
if ($LASTEXITCODE) {throw 'Java image'}
& ./launcher.bat
if ($LASTEXITCODE) {throw 'Native launcher'}
$iscc = "${env:ProgramFiles(x86)}\Inno Setup 6\ISCC.exe"
if (!(Test-Path $iscc)) { $iscc=(Get-Command iscc).Source }
& $iscc /Qp windows.iss
if ($LASTEXITCODE) { throw 'Installer' }
$exe=(Resolve-Path build/SRT-Prevajalnik-GPT-1.0.0-x64.exe).Path
$dir="$env:RUNNER_TEMP\SRT Č Test"
$proc=Start-Process -FilePath $exe -ArgumentList "/VERYSILENT /NORESTART /DIR=`"$dir`"" -Wait -PassThru
if ($proc.ExitCode -ne 0) {throw 'Install failed'}
Get-Item "$dir\runtime\bin\java.dll","$dir\runtime\bin\server\jvm.dll","$dir\app\desktop.jar" | Select-Object Name,Length
$env:SRT_TEST_ROOT = $PWD.Path
$test=Start-Process -FilePath "$dir\SRTStudio.exe" -ArgumentList '--check' -PassThru -RedirectStandardError "$env:RUNNER_TEMP\checks.log"
if (!$test.WaitForExit(90000)) { Stop-Process -Id $test.Id -Force; throw 'Check timed out' }
Get-Content "$env:RUNNER_TEMP\checks.log"
$checks=$test.ExitCode
Write-Output "Installed test result $checks"
$link=[IO.Path]::Combine([Environment]::GetFolderPath('Programs'),'SRT Prevajalnik GPT.lnk')
if (!(Test-Path $link)) { throw 'No Start menu shortcut' }
Start-Process -FilePath $link
Start-Sleep 3
$app=Get-Process SRTStudio -ErrorAction SilentlyContinue | Select-Object -First 1
if (!$app) { throw 'Start menu shortcut failed' }
try {
    for ($i=0; $i -lt 50; $i++) {
        Start-Sleep 1
        $app.Refresh()
        if ($app.HasExited) {throw "App terminated $($app.ExitCode)"}
        if ($app.MainWindowTitle -like 'SRT Prevajalnik GPT*') {break}
    }
    if ($app.MainWindowTitle -notlike 'SRT Prevajalnik GPT*') {throw "Window not found. $($app.MainWindowTitle)"}
    Write-Output "Installed app running: $($app.MainWindowTitle)"
    if ($checks) {throw 'Installed app test'}
} finally {
    if (!$app.HasExited) { Stop-Process -Id $app.Id -Force }
}
$proc=Start-Process -FilePath "$dir\unins000.exe" -ArgumentList '/VERYSILENT /NORESTART' -Wait -PassThru
if ($proc.ExitCode -ne 0 -or (Test-Path "$dir\SRTStudio.exe")) { throw 'Uninstall failed' }
(Get-FileHash $exe).Hash.ToLowerInvariant() | Set-Content -Encoding ascii "$exe.sha256"
