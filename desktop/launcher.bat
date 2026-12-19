@echo off
setlocal
for /f "usebackq tokens=*" %%i in (`"%ProgramFiles(x86)%\Microsoft Visual Studio\Installer\vswhere.exe" -latest -products * -requires Microsoft.VisualStudio.Component.VC.Tools.x86.x64 -property installationPath`) do set "VS=%%i"
call "%VS%\VC\Auxiliary\Build\vcvars64.bat"
if errorlevel 1 exit /b 1
cl.exe /nologo /O2 /MT /std:c++17 /EHsc /I"%JAVA_HOME%\include" /I"%JAVA_HOME%\include\win32" launcher.cpp /Fo:build\launcher.obj /Fe:build\image\SRTStudio\SRTStudio.exe /link /STACK:4194304 /SUBSYSTEM:WINDOWS /MANIFEST:EMBED /MANIFESTINPUT:app.manifest
