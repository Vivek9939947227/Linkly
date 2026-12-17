; Linkly Windows PC Agent — Inno Setup 6 Installer Script
#define MyAppName "Linkly Windows Agent"
#define MyAppVersion "1.0.0"
#define MyAppPublisher "Linkly"
#define MyAppExeName "Linkly-Windows-Agent.exe"

[Setup]
AppId={{8D6B94E1-4F2C-4E7A-9B31-6C72D19F3A10}
AppName={#MyAppName}
AppVersion={#MyAppVersion}
AppPublisher={#MyAppPublisher}
DefaultDirName={autopf}\Linkly
DefaultGroupName=Linkly
DisableProgramGroupPage=yes
OutputDir=..\..\dist-installer
OutputBaseFilename=Linkly-Windows-Agent-Setup-{#MyAppVersion}
Compression=lzma2/ultra64
SolidCompression=yes
WizardStyle=modern
ArchitecturesInstallIn64BitMode=x64compatible
PrivilegesRequired=admin
UninstallDisplayIcon={app}\{#MyAppExeName}

[Languages]
Name: "english"; MessagesFile: "compiler:Default.isl"

[Tasks]
Name: "desktopicon"; Description: "{cm:CreateDesktopIcon}"; GroupDescription: "{cm:AdditionalIcons}"; Flags: unchecked

[Files]
Source: "..\..\dist-windows\{#MyAppExeName}"; DestDir: "{app}"; Flags: ignoreversion

[Icons]
Name: "{group}\Linkly Windows Agent"; Filename: "{app}\{#MyAppExeName}"
Name: "{group}\Uninstall Linkly Windows Agent"; Filename: "{uninstallexe}"
Name: "{autodesktop}\Linkly Windows Agent"; Filename: "{app}\{#MyAppExeName}"; Tasks: desktopicon

[Run]
; Allow incoming LAN pairing & low-latency UDP traffic only on Private networks
Filename: "netsh"; Parameters: "advfirewall firewall delete rule name=""Linkly PC Agent (TCP 48200)"""; Flags: runhidden; StatusMsg: "Refreshing Windows Firewall rule..."
Filename: "netsh"; Parameters: "advfirewall firewall add rule name=""Linkly PC Agent (TCP 48200)"" dir=in action=allow program=""{app}\{#MyAppExeName}"" protocol=TCP localport=48200 profile=private"; Flags: runhidden; StatusMsg: "Configuring Private network firewall rule (TCP 48200)..."
Filename: "netsh"; Parameters: "advfirewall firewall delete rule name=""Linkly PC Agent (UDP 48201)"""; Flags: runhidden; StatusMsg: "Refreshing UDP firewall rule..."
Filename: "netsh"; Parameters: "advfirewall firewall add rule name=""Linkly PC Agent (UDP 48201)"" dir=in action=allow program=""{app}\{#MyAppExeName}"" protocol=UDP localport=48201 profile=private"; Flags: runhidden; StatusMsg: "Configuring Private network firewall rule (UDP 48201)..."
; Launch Linkly non-elevated under the active user session
Filename: "{app}\{#MyAppExeName}"; Description: "{cm:LaunchProgram,{#StringChange(MyAppName, '&', '&&')}}"; Flags: nowait postinstall skipifsilent runasoriginaluser

[UninstallRun]
Filename: "netsh"; Parameters: "advfirewall firewall delete rule name=""Linkly PC Agent (TCP 48200)"""; Flags: runhidden
Filename: "netsh"; Parameters: "advfirewall firewall delete rule name=""Linkly PC Agent (UDP 48201)"""; Flags: runhidden
