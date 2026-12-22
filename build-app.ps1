# Builds the Separate App Sound app (app/ + the shared routing code in src/router) into a signed
# APK with the plain SDK tools (no Gradle), and installs it if -Install is given.
#   .\build-app.ps1
#   .\build-app.ps1 -Install
#   .\build-app.ps1 -Release    sign with the private release key instead of a local debug key
param([switch]$Install, [switch]$Release)
$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
$sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { "$env:LOCALAPPDATA\Android\Sdk" }
$platform = Get-ChildItem "$sdk\platforms" -Directory | Sort-Object Name | Select-Object -Last 1
$bt = (Get-ChildItem "$sdk\build-tools" -Directory | Sort-Object Name | Select-Object -Last 1).FullName
$androidJar = "$($platform.FullName)\android.jar"
$frameworkAidl = "$($platform.FullName)\framework.aidl"

# Runs a native tool, passing its output (stderr included) through as text, minus expected
# noise, and throws if it fails. 'Continue' here because PowerShell 5.1 would otherwise turn
# any stderr line (such as a javac warning) into a terminating error.
function Invoke-Tool([string]$what, [scriptblock]$cmd) {
    $ErrorActionPreference = 'Continue'
    & $cmd 2>&1 | ForEach-Object { "$_" } | Where-Object { $_ -and $_ -notmatch $script:noise }
    if ($LASTEXITCODE -ne 0) { throw "$what failed (exit $LASTEXITCODE)" }
}
# The Shizuku jars reference androidx.annotation classes that aren't needed to build or run.
$noise = 'androidx[./]annotation|^\d+ warnings?$|Cannot find annotation method|^Note: |^warning: \[options\]'

$out = Join-Path $root 'out\app'
Remove-Item -Recurse -Force $out -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force "$out\gen", "$out\classes", "$out\dex" | Out-Null

# Shizuku client libraries: the .aar files in app\libs\shizuku (from Maven Central,
# dev.rikka.shizuku 13.1.5), unpacked next to them on first build.
$shizukuDir = "$root\app\libs\shizuku"
$libJars = foreach ($lib in 'api', 'provider', 'aidl', 'shared') {
    $jar = "$shizukuDir\$lib\classes.jar"
    if (-not (Test-Path $jar)) {
        Add-Type -AssemblyName System.IO.Compression.FileSystem
        Remove-Item -Recurse -Force "$shizukuDir\$lib" -ErrorAction SilentlyContinue
        [IO.Compression.ZipFile]::ExtractToDirectory("$shizukuDir\$lib-13.1.5.aar", "$shizukuDir\$lib")
    }
    $jar
}

# 1. AIDL -> Java
$aidlFiles = @(Get-ChildItem "$root\app\aidl" -Recurse -Filter *.aidl | ForEach-Object { $_.FullName })
foreach ($f in $aidlFiles) {
    Invoke-Tool 'aidl' { & "$bt\aidl.exe" "-p$frameworkAidl" "-I$root\app\aidl" "-o$out\gen" $f }
}

# 2. Resources + manifest -> base APK and R.java
Invoke-Tool 'aapt2 compile' { & "$bt\aapt2.exe" compile --dir "$root\app\res" -o "$out\res.zip" }
Invoke-Tool 'aapt2 link' {
    & "$bt\aapt2.exe" link -o "$out\base.apk" -I $androidJar --manifest "$root\app\AndroidManifest.xml" `
        --java "$out\gen" --auto-add-overlay "$out\res.zip"
}

# 3. Java -> classes
$sources = @(Get-ChildItem "$root\src", "$root\app\src", "$out\gen" -Recurse -Filter *.java | ForEach-Object { $_.FullName })
$classpath = (@($androidJar) + $libJars) -join ';'
Invoke-Tool 'javac' { & javac --release 11 -encoding UTF-8 -nowarn -sourcepath "$root\stubs" -implicit:none -classpath $classpath -d "$out\classes" $sources }

# 4. Classes + library jars -> classes.dex
$classFiles = @(Get-ChildItem "$out\classes" -Recurse -Filter *.class | ForEach-Object { $_.FullName })
Invoke-Tool 'd8' { & "$bt\d8.bat" --release --min-api 31 --lib $androidJar --output "$out\dex" $classFiles $libJars }

# 5. Add the dex and the license texts to the APK. jar keeps resources.arsc stored (uncompressed),
#    as Android requires.
Copy-Item "$out\base.apk" "$out\unsigned.apk"
Invoke-Tool 'jar' { & jar --update --no-manifest --file "$out\unsigned.apk" -C "$out\dex" classes.dex -C $root LICENSE -C $root THIRD_PARTY_NOTICES.md }

# 6. Align and sign. Neither key is in the repo: the debug key is created on the first build, and
#    the release key (release.keystore, with its password in release-password.txt) lives in
#    ~\.separate-app-sound, or in $env:SAS_SIGNING_DIR.
Invoke-Tool 'zipalign' { & "$bt\zipalign.exe" -p -f 4 "$out\unsigned.apk" "$out\aligned.apk" }
if ($Release) {
    $signingDir = if ($env:SAS_SIGNING_DIR) { $env:SAS_SIGNING_DIR } else { "$env:USERPROFILE\.separate-app-sound" }
    $keystore = "$signingDir\release.keystore"
    $password = "file:$signingDir\release-password.txt"
    # Never created here: updates must be signed with the same key as the first release.
    if (-not (Test-Path $keystore)) { throw "Release key not found: $keystore" }
    $version = ([xml](Get-Content "$root\app\AndroidManifest.xml" -Raw)).manifest.versionName
    $apk = "$out\SeparateAppSound-$version.apk"
} else {
    $keystore = "$root\app\debug.keystore"
    $password = 'pass:android'
    if (-not (Test-Path $keystore)) {
        Invoke-Tool 'keytool' {
            & keytool -genkeypair -keystore $keystore -storepass android -keypass android -alias appsound `
                -keyalg RSA -keysize 2048 -validity 10000 -dname 'CN=Separate App Sound debug'
        }
    }
    $apk = "$out\SeparateAppSound.apk"
}
Invoke-Tool 'apksigner' {
    & "$bt\apksigner.bat" sign --ks $keystore --ks-pass $password --ks-key-alias appsound --out $apk "$out\aligned.apk"
}
Write-Output "Built $apk ($([math]::Round((Get-Item $apk).Length / 1KB)) KB)"

if ($Install) {
    . "$root\adb-target.ps1"
    Invoke-Tool 'adb install' { & adb install -r $apk }
}
