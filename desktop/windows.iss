[Setup]
AppId=SRTPrevajalnikDesktop
AppName=SRT Prevajalnik GPT
AppVersion=1.0.0
DefaultDirName={localappdata}\Programs\SRT Prevajalnik GPT
DisableProgramGroupPage=yes
PrivilegesRequired=lowest
ArchitecturesAllowed=x64compatible
ArchitecturesInstallIn64BitMode=x64compatible
MinVersion=10.0
OutputDir=build
OutputBaseFilename=SRT-Prevajalnik-GPT-1.0.0-x64
Compression=lzma2/fast
SolidCompression=yes
WizardStyle=modern
UninstallDisplayIcon={app}\runtime\bin\javaw.exe
SetupLogging=yes
[Files]
Source: "build\image\SRTStudio\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs createallsubdirs
[Icons]
Name: "{autoprograms}\SRT Prevajalnik GPT"; Filename: "{app}\runtime\bin\javaw.exe"; WorkingDir: "{app}\app"; Parameters: "-Xmx1024m -cp ""*"" si.srtprevajalnik.gpt.Studio"
Name: "{autodesktop}\SRT Prevajalnik GPT"; Filename: "{app}\runtime\bin\javaw.exe"; WorkingDir: "{app}\app"; Parameters: "-Xmx1024m -cp ""*"" si.srtprevajalnik.gpt.Studio"
[Run]
Filename: "{app}\runtime\bin\javaw.exe"; WorkingDir: "{app}\app"; Parameters: "-Xmx1024m -cp ""*"" si.srtprevajalnik.gpt.Studio"; Description: "SRT Prevajalnik GPT"; Flags: nowait postinstall skipifsilent
Filename: "{app}\runtime\bin\javaw.exe"; WorkingDir: "{app}\app"; Parameters: "-Xmx1024m -cp ""*"" si.srtprevajalnik.gpt.Studio"; Flags: nowait; Check: RestartRequested
[Code]
function RestartRequested(): Boolean;
begin
  Result := ExpandConstant('{param:restartapp|0}') = '1';
end;
