#ifndef MyAppVersion
  #define MyAppVersion "0.0.0"
#endif
#ifndef NoticesFile
  #define NoticesFile "..\..\unsynced\dist\fresence-third-party-notices.txt"
#endif
#ifndef DesktopAppDir
  #define DesktopAppDir "..\..\unsynced\app\build\desktopApp\compose\binaries\main\app\Fresence"
#endif
#ifndef OutputDir
  #define OutputDir "..\..\unsynced\dist"
#endif

#define MyAppName "Fresence"
#define HelperExeName "fresence-helper.exe"
#define DesktopExeName "Fresence.exe"
#define TrayExeName "FresenceTray.exe"
#define AutostartKey "Software\Microsoft\Windows\CurrentVersion\Run"
#define DesktopExitWaitMs 30000
#define DesktopQuitWaitMs 10000

[Setup]
AppId={{CD8107E0-7AF4-4304-BB85-634928AB846F}
AppName={#MyAppName}
AppVersion={#MyAppVersion}
AppPublisher={#MyAppName}
DefaultDirName={localappdata}\Programs\{#MyAppName}
DisableProgramGroupPage=yes
PrivilegesRequired=lowest
ArchitecturesAllowed=x64
ArchitecturesInstallIn64BitMode=x64
OutputDir={#OutputDir}
OutputBaseFilename=fresence-windows-amd64-setup
Compression=lzma2
SolidCompression=yes
; The JVM rejects the AOT cache when a jar's modification time differs from the one it was trained with.
TimeStampRounding=0
WizardStyle=modern
UninstallDisplayIcon={app}\desktop\{#DesktopExeName}

[Files]
Source: "{#NoticesFile}"; DestDir: "{app}"; Flags: ignoreversion skipifsourcedoesntexist
Source: "{#DesktopAppDir}\*"; DestDir: "{app}\desktop"; Flags: ignoreversion recursesubdirs createallsubdirs

[InstallDelete]
Type: filesandordirs; Name: "{app}\desktop"

[Registry]
Root: HKCU; Subkey: "Software\Classes\fresence"; ValueType: string; ValueData: "URL:Fresence"; Flags: uninsdeletekey
Root: HKCU; Subkey: "Software\Classes\fresence"; ValueType: string; ValueName: "URL Protocol"; ValueData: ""
Root: HKCU; Subkey: "Software\Classes\fresence\DefaultIcon"; ValueType: string; ValueData: "{app}\desktop\{#DesktopExeName},0"
Root: HKCU; Subkey: "Software\Classes\fresence\shell\open\command"; ValueType: string; ValueData: """{app}\desktop\{#DesktopExeName}"" ""%1"""
Root: HKCU; Subkey: "{#AutostartKey}"; ValueType: string; ValueName: "{#MyAppName}"; ValueData: """{code:TrayLauncher}"" --tray"; Flags: uninsdeletevalue; Check: not AutostartRemoved

[Icons]
Name: "{autoprograms}\{#MyAppName}"; Filename: "{app}\desktop\{#DesktopExeName}"; AppUserModelID: "Fresence.Desktop"

[Run]
Filename: "{code:LauncherToStart}"; Description: "{cm:LaunchProgram,{#MyAppName}}"; Parameters: "{code:DesktopLaunchParams}"; Flags: nowait postinstall; Check: ShouldLaunchDesktop

[UninstallDelete]
Type: filesandordirs; Name: "{app}\desktop"
Type: filesandordirs; Name: "{app}\crashes"
Type: dirifempty; Name: "{app}"

[Code]
var
  DesktopWasRunning: Boolean;
  UpdateWithoutAutostart: Boolean;

function AutostartRemoved(): Boolean;
begin
  Result := UpdateWithoutAutostart;
end;

function TrayLauncher(Param: String): String;
begin
  Result := ExpandConstant('{app}\desktop\{#TrayExeName}');
  if not FileExists(Result) then
    Result := ExpandConstant('{app}\desktop\{#DesktopExeName}');
end;

procedure FindOwnProcesses(ExeName: String; var FirstPath, PidArguments: String);
var
  Locator, Service, Processes, Process: Variant;
  OwnDir, Path: String;
  I: Integer;
begin
  OwnDir := AnsiLowercase(ExpandConstant('{app}\'));
  try
    Locator := CreateOleObject('WbemScripting.SWbemLocator');
    Service := Locator.ConnectServer('.', 'root\CIMV2');
    Processes := Service.ExecQuery('SELECT * FROM Win32_Process WHERE Name = ''' + ExeName + '''');
    for I := 0 to Processes.Count - 1 do
    begin
      Process := Processes.ItemIndex(I);
      if not VarIsNull(Process.ExecutablePath) then
      begin
        Path := Process.ExecutablePath;
        if Pos(OwnDir, AnsiLowercase(Path)) = 1 then
        begin
          FirstPath := Path;
          PidArguments := PidArguments + ' /PID ' + IntToStr(Process.ProcessId);
        end;
      end;
    end;
  except
    Log('Could not list the processes of ' + ExeName + ': ' + GetExceptionMessage);
  end;
end;

procedure FindDesktop(var FirstPath, PidArguments: String);
begin
  FindOwnProcesses('{#DesktopExeName}', FirstPath, PidArguments);
  FindOwnProcesses('{#TrayExeName}', FirstPath, PidArguments);
end;

procedure ForceStop(PidArguments: String);
var
  ResultCode: Integer;
begin
  if PidArguments <> '' then
    Exec(ExpandConstant('{sys}\taskkill.exe'), '/F' + PidArguments, '', SW_HIDE, ewWaitUntilTerminated, ResultCode);
end;

// The desktop app and its helper lock the app-image files; both must be gone
// before [Files] can overwrite them. taskkill /F on the app leaves its helper
// child running.
procedure StopDesktop();
var
  Path, Desktop, Helper: String;
begin
  FindDesktop(Path, Desktop);
  ForceStop(Desktop);
  FindOwnProcesses('{#HelperExeName}', Path, Helper);
  ForceStop(Helper);
end;

function RunningDesktopPath(): String;
var
  PidArguments: String;
begin
  FindDesktop(Result, PidArguments);
end;

function DesktopRunning(): Boolean;
begin
  Result := RunningDesktopPath() <> '';
end;

// Keep in agreement with relaunchCommand in client/apps/desktop/.../DesktopUpdate.kt:
// the app updating itself starts setup with /LAUNCH=tray or /LAUNCH=window and exits.
function LaunchRequest(): String;
begin
  Result := ExpandConstant('{param:LAUNCH|}');
end;

function ShouldLaunchDesktop(): Boolean;
begin
  Result := (LaunchRequest() <> '') or not WizardSilent() or DesktopWasRunning;
end;

function DesktopLaunchParams(Param: String): String;
begin
  if LaunchRequest() = 'window' then
    Result := ''
  else if WizardSilent() then
    Result := '--tray'
  else
    Result := '';
end;

function LauncherToStart(Param: String): String;
begin
  if DesktopLaunchParams('') = '--tray' then
    Result := TrayLauncher('')
  else
    Result := ExpandConstant('{app}\desktop\{#DesktopExeName}');
end;

procedure WaitForDesktopExit(TimeoutMs: Integer);
var
  Waited: Integer;
begin
  Waited := 0;
  while DesktopRunning() and (Waited < TimeoutMs) do
  begin
    Sleep(250);
    Waited := Waited + 250;
  end;
end;

// taskkill /F skips the app's cleanup, and Windows keeps its tray icon until
// the pointer passes over it. Keep --quit in agreement with LaunchRequest.QUIT
// in client/apps/desktop/.../SingleInstance.kt.
procedure QuitDesktop();
var
  Path: String;
  ResultCode: Integer;
begin
  Path := RunningDesktopPath();
  if Path = '' then
    Exit;
  Exec(Path, '--quit', '', SW_HIDE, ewWaitUntilTerminated, ResultCode);
  WaitForDesktopExit({#DesktopQuitWaitMs});
end;

function InstalledBefore(): Boolean;
begin
  Result := RegKeyExists(HKCU, ExpandConstant('Software\Microsoft\Windows\CurrentVersion\Uninstall\{#SetupSetting("AppId")}_is1'));
end;

function PrepareToInstall(var NeedsRestart: Boolean): String;
begin
  UpdateWithoutAutostart := InstalledBefore() and not RegValueExists(HKCU, '{#AutostartKey}', '{#MyAppName}');
  if LaunchRequest() <> '' then
    WaitForDesktopExit({#DesktopExitWaitMs});
  DesktopWasRunning := DesktopRunning();
  QuitDesktop();
  StopDesktop();
  Result := '';
end;

procedure CurUninstallStepChanged(CurUninstallStep: TUninstallStep);
begin
  if CurUninstallStep = usUninstall then
  begin
    QuitDesktop();
    StopDesktop();
  end;
end;
