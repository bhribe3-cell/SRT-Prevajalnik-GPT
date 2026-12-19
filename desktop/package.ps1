$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
Copy-Item build/*.jar build/kit/
Copy-Item *.md build/kit/
jpackage --type app-image --name SRTStudio --app-version 1.0.0 --input build/kit --main-jar desktop.jar --main-class si.srtprevajalnik.gpt.Studio --dest build/image --add-modules java.desktop,java.net.http,java.prefs,java.logging,java.naming,jdk.crypto.ec,jdk.charsets,jdk.localedata --java-options "-Xmx1024m"
if ($LASTEXITCODE) { throw 'Java image' }
$iscc = "${env:ProgramFiles(x86)}\Inno Setup 6\ISCC.exe"
if (!(Test-Path $iscc)) { $iscc=(Get-Command iscc).Source }
& $iscc /Qp windows.iss
if ($LASTEXITCODE) { throw 'Installer' }
$exe=(Resolve-Path build/SRT-Prevajalnik-GPT-1.0.0-x64.exe).Path
$dir="$env:RUNNER_TEMP\SRT Č Test"
$proc=Start-Process -FilePath $exe -ArgumentList "/VERYSILENT /NORESTART /DIR=`"$dir`"" -Wait -PassThru
if ($proc.ExitCode -ne 0) {throw 'Install failed'}
$app=Start-Process -FilePath "$dir\SRTStudio.exe" -PassThru
try {
    for ($i=0; $i -lt 50; $i++) {
        Start-Sleep 1
        $app.Refresh()
        if ($app.HasExited) {throw 'App terminated'}
        if ($app.MainWindowTitle -like 'SRT Prevajalnik GPT*') {break}
    }
    if ($app.MainWindowTitle -notlike 'SRT Prevajalnik GPT*') {throw "Window not found. $($app.MainWindowTitle)"}
    Write-Output "Installed app running: $($app.MainWindowTitle)"
} finally {
    if (!$app.HasExited) { Stop-Process -Id $app.Id -Force }
}
$proc=Start-Process -FilePath "$dir\unins000.exe" -ArgumentList '/VERYSILENT /NORESTART' -Wait -PassThru
if ($proc.ExitCode -ne 0 -or (Test-Path "$dir\SRTStudio.exe")) { throw 'Uninstall failed' }
(Get-FileHash $exe).Hash.ToLowerInvariant() | Set-Content -Encoding ascii "$exe.sha256"
