# A clean Windows host, no system Java, FFmpeg or additional Python configuration required.
$ErrorActionPreference='Stop'
$exe=(Get-ChildItem ".\*.exe" | Select-Object -First 1).FullName
if ((Get-FileHash $exe).Hash -ne (Get-Content "$exe.sha256")) {throw 'Checksum mismatch'}
foreach ($n in 1,2) {
    $proc=Start-Process -FilePath $exe -ArgumentList '/VERYSILENT /NORESTART' -Wait -PassThru
    if ($proc.ExitCode -ne 0) {throw 'Installation failure'}
    $desktop=[IO.Path]::Combine([Environment]::GetFolderPath('DesktopDirectory'),'SRT Prevajalnik GPT.lnk')
    $lnk=(New-Object -ComObject WScript.Shell).CreateShortcut($desktop)
    $app=Start-Process -FilePath $lnk.TargetPath -WorkingDirectory $lnk.WorkingDirectory -PassThru
    try {
        for ($i=0; $i -lt 40; $i++) {
            Start-Sleep 1
            $app.Refresh()
            if ($app.HasExited) {throw "App terminated $($app.ExitCode)"}
            if ($app.MainWindowTitle -like 'SRT Prevajalnik GPT*') {break}
        }
        if ($app.MainWindowTitle -notlike 'SRT Prevajalnik GPT*') {throw 'Window not found'}
        Write-Output "Pass $n · $($app.MainWindowTitle)"
    } finally {
        if (!$app.HasExited) {Stop-Process -Id $app.Id -Force}
    }
}
