; Installeur Windows d'Or Note To Be (Inno Setup 6)
; Installation pour l'utilisateur seul : pas de mot de passe administrateur.
#ifndef Version
  #define Version "1.0.0"
#endif
#define Nom "Or Note To Be"

[Setup]
AppId={{7C0B6B5E-2F0E-4B43-9B0B-0A5E4C1D8F27}
AppName={#Nom}
AppVersion={#Version}
AppVerName={#Nom}
AppPublisher={#Nom}
VersionInfoVersion={#Version}
DefaultDirName={localappdata}\Programs\{#Nom}
DisableDirPage=yes
DisableProgramGroupPage=yes
DisableReadyPage=yes
PrivilegesRequired=lowest
MinVersion=10.0.17763
ArchitecturesInstallIn64BitMode=x64compatible
OutputDir=sortie
OutputBaseFilename=Or-Note-To-Be-Installer
SetupIconFile=icone.ico
UninstallDisplayIcon={app}\{#Nom}.exe
UninstallDisplayName={#Nom}
WizardStyle=modern
WizardSmallImageFile=petit-logo.bmp
Compression=lzma2/max
SolidCompression=yes
CloseApplications=yes
RestartApplications=no

[Languages]
Name: "fr"; MessagesFile: "compiler:Languages\French.isl"
Name: "en"; MessagesFile: "compiler:Default.isl"

[Tasks]
Name: "bureau"; Description: "{cm:CreateDesktopIcon}"

[InstallDelete]
Type: filesandordirs; Name: "{app}\web"

[Files]
Source: "appli\*"; DestDir: "{app}"; Flags: ignoreversion recursesubdirs
Source: "MicrosoftEdgeWebview2Setup.exe"; DestDir: "{tmp}"; Flags: deleteafterinstall; Check: ManqueWebView2

[Icons]
Name: "{autoprograms}\{#Nom}"; Filename: "{app}\{#Nom}.exe"
Name: "{autodesktop}\{#Nom}"; Filename: "{app}\{#Nom}.exe"; Tasks: bureau

[Run]
Filename: "{tmp}\MicrosoftEdgeWebview2Setup.exe"; Parameters: "/silent /install"; StatusMsg: "WebView2 (Microsoft)..."; Check: ManqueWebView2; Flags: waituntilterminated
Filename: "{app}\{#Nom}.exe"; Description: "{cm:LaunchProgram,{#Nom}}"; Flags: nowait postinstall skipifsilent

[UninstallDelete]
Type: filesandordirs; Name: "{app}\web"

[Code]
const
  CLE_WV = 'Microsoft\EdgeUpdate\Clients\{F3017226-FE2A-4295-8BDF-00C3A9A7E4C5}';

function ManqueWebView2: Boolean;
var v: String;
begin
  Result := not (
    (RegQueryStringValue(HKLM32, 'SOFTWARE\' + CLE_WV, 'pv', v) and (v <> '') and (v <> '0.0.0.0')) or
    (RegQueryStringValue(HKCU, 'Software\' + CLE_WV, 'pv', v) and (v <> '') and (v <> '0.0.0.0')));
end;

{ L'ancienne version ouverte par Edge a le même nom de raccourci et ses propres notes :
  on garde son raccourci sous un autre nom au lieu de l'écraser. }
procedure GarderRaccourciEdge(Dossier: String);
var f, neuf, cible: String; sh, r: Variant;
begin
  f := Dossier + '\{#Nom}.lnk';
  neuf := Dossier + '\{#Nom} (Edge).lnk';
  if not FileExists(f) or FileExists(neuf) then exit;
  try
    sh := CreateOleObject('WScript.Shell');
    r := sh.CreateShortcut(f);
    cible := r.TargetPath;
    if Pos('msedge', Lowercase(cible)) > 0 then RenameFile(f, neuf);
  except
    Log('raccourci Edge : ' + GetExceptionMessage);
  end;
end;

procedure CurStepChanged(CurStep: TSetupStep);
begin
  if CurStep = ssInstall then begin
    GarderRaccourciEdge(ExpandConstant('{autodesktop}'));
    GarderRaccourciEdge(ExpandConstant('{autoprograms}'));
  end;
end;

{ Désinstaller ne supprime jamais les notes sans une réponse claire. }
procedure CurUninstallStepChanged(CurUninstallStep: TUninstallStep);
var d, q: String;
begin
  if CurUninstallStep <> usPostUninstall then exit;
  d := ExpandConstant('{localappdata}\{#Nom}');
  if not DirExists(d) or UninstallSilent then exit;
  if ActiveLanguage = 'en' then
    q := 'Do you also want to delete all your notes from this PC?' + #13#10#13#10 + 'No: they stay here and come back if you reinstall the app.'
  else
    q := 'Voulez-vous aussi supprimer toutes vos notes de ce PC ?' + #13#10#13#10 + 'Non : elles restent ici et reviennent si vous réinstallez l''appli.';
  if MsgBox(q, mbConfirmation, MB_YESNO or MB_DEFBUTTON2) = IDYES then DelTree(d, True, True, True);
end;
