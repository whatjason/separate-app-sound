# Compiles src/ into a single dex and pushes it to the phone.
$ErrorActionPreference = 'Stop'
. "$PSScriptRoot\adb-target.ps1"
$root = $PSScriptRoot
$sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { "$env:LOCALAPPDATA\Android\Sdk" }
$androidJar = Get-ChildItem "$sdk\platforms\*\android.jar" | Sort-Object FullName | Select-Object -Last 1
$d8 = Get-ChildItem "$sdk\build-tools\*\d8.bat" | Sort-Object FullName | Select-Object -Last 1
if (-not $androidJar -or -not $d8) { throw "Android SDK platform or build-tools not found under $sdk" }

$out = Join-Path $root 'out\cli'   # build-app.ps1 uses out\app
Remove-Item -Recurse -Force $out -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force "$out\classes" | Out-Null

$sources = @(Get-ChildItem "$root\src" -Recurse -Filter *.java | ForEach-Object { $_.FullName })
& javac --release 11 -encoding UTF-8 -sourcepath "$root\stubs" -implicit:none -classpath $androidJar.FullName -d "$out\classes" $sources
if ($LASTEXITCODE -ne 0) { throw "javac failed" }

$classes = @(Get-ChildItem "$out\classes" -Recurse -Filter *.class | ForEach-Object { $_.FullName })
& $d8.FullName --release --min-api 34 --lib $androidJar.FullName --output $out $classes
if ($LASTEXITCODE -ne 0) { throw "d8 failed" }

& adb push "$out\classes.dex" /data/local/tmp/approuter.dex
if ($LASTEXITCODE -ne 0) { throw "adb push failed" }
Write-Output "Built and pushed /data/local/tmp/approuter.dex"

