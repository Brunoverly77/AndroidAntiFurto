@echo off
setlocal
pushd "%~dp0"
set "metadata=%SystemRoot%\System32\WinMetadata"
if not exist "bin" mkdir "bin"
set "appOutput=bin\AndroidAntiFurtoMonitor.exe"
if not "%~1"=="" set "appOutput=%~1"
"%SystemRoot%\Microsoft.NET\Framework64\v4.0.30319\csc.exe" /nologo /target:winexe /win32icon:AndroidAntiFurto.ico /out:"%appOutput%" ^
  /reference:System.Net.Http.dll,System.Security.dll,System.Xml.Linq.dll,System.Runtime.dll,Microsoft.CSharp.dll ^
  /reference:"%metadata%\Windows.Foundation.winmd","%metadata%\Windows.Devices.winmd","%metadata%\Windows.Media.winmd","%metadata%\Windows.Storage.winmd" ^
  AndroidAntiFurtoWindows.cs ProtecaoNativa.cs
set "compileResult=%errorlevel%"
popd
exit /b %compileResult%
