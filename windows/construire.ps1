# Construit l'appli puis l'installeur. À lancer sous Windows : windows\construire.ps1 -Version 1.0.3
param([string]$Version = '1.0.0')
$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
Remove-Item appli, sortie -Recurse -Force -ErrorAction SilentlyContinue

dotnet build OrNoteToBe.csproj -c Release "-p:Version=$Version" -o appli
if ($LASTEXITCODE) { throw 'La construction a échoué' }
Get-ChildItem appli -Recurse -Include *.xml, *.pdb, *Wpf.dll | Remove-Item

# Copie de l'appli web : exactement les fichiers que sw.js garde pour le hors-ligne.
$sw = Get-Content ..\sw.js -Raw
$liste = [regex]::Matches([regex]::Match($sw, 'CORE=\[(.*?)\]').Groups[1].Value, "'([^']+)'") | ForEach-Object { $_.Groups[1].Value } | Where-Object { $_ -ne './' }
foreach ($f in @($liste) + 'sw.js' + 'lib/pdfjs/LICENSE') {
  $cible = Join-Path 'appli\web' $f
  New-Item -ItemType Directory -Force (Split-Path $cible) | Out-Null
  Copy-Item (Join-Path '..' $f) $cible
}

if (-not (Test-Path MicrosoftEdgeWebview2Setup.exe)) {
  Invoke-WebRequest 'https://go.microsoft.com/fwlink/p/?LinkId=2124703' -OutFile MicrosoftEdgeWebview2Setup.exe
}
$sig = Get-AuthenticodeSignature MicrosoftEdgeWebview2Setup.exe
if ($sig.Status -ne 'Valid' -or $sig.SignerCertificate.Subject -notmatch 'O=Microsoft Corporation') { throw 'WebView2 : signature Microsoft invalide' }

$iscc = @("${env:ProgramFiles(x86)}\Inno Setup 6\ISCC.exe", "$env:ProgramFiles\Inno Setup 6\ISCC.exe") | Where-Object { Test-Path $_ } | Select-Object -First 1
if (-not $iscc) { throw 'Inno Setup 6 est nécessaire : choco install innosetup' }
& $iscc "/DVersion=$Version" installeur.iss
if ($LASTEXITCODE) { throw "L'installeur a échoué" }
Get-ChildItem appli, sortie -Recurse -File | Select-Object FullName, Length | Format-Table -AutoSize
