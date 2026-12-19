$ErrorActionPreference = "Stop"

$Root = Split-Path -Parent $MyInvocation.MyCommand.Path
$Sdk = "C:\Users\Oleksii_Zotov\AppData\Local\Android\Sdk"
$BuildTools = "$Sdk\build-tools\36.0.0"
$AndroidJar = "$Sdk\platforms\android-37.0\android.jar"
$Jbr = "C:\Program Files\Android\Android Studio\jbr"

$env:JAVA_HOME = $Jbr
$env:PATH = "$Jbr\bin;$BuildTools;$env:PATH"

$Aapt2 = "$BuildTools\aapt2.exe"
$Javac = "$Jbr\bin\javac.exe"
$Jar = "$Jbr\bin\jar.exe"
$Keytool = "$Jbr\bin\keytool.exe"
$D8 = "$BuildTools\d8.bat"
$Zipalign = "$BuildTools\zipalign.exe"
$Apksigner = "$BuildTools\apksigner.bat"

$SrcDir = "$Root\app\src\main\java"
$ResDir = "$Root\app\src\main\res"
$Manifest = "$Root\app\src\main\AndroidManifest.xml"
$BuildDir = "$Root\build"

if (Test-Path $BuildDir) {
    Remove-Item -Recurse -Force $BuildDir
}
New-Item -ItemType Directory -Force "$BuildDir\compiled_res" | Out-Null
New-Item -ItemType Directory -Force "$BuildDir\gen" | Out-Null
New-Item -ItemType Directory -Force "$BuildDir\classes" | Out-Null
New-Item -ItemType Directory -Force "$BuildDir\dex" | Out-Null

Write-Host "[1/6] Compiling resources with aapt2..."
& $Aapt2 compile --dir $ResDir -o "$BuildDir\compiled_res\res.zip"
if ($LASTEXITCODE -ne 0) { throw "aapt2 compile failed" }

Write-Host "[2/6] Linking resources and generating R.java..."
& $Aapt2 link `
    -I $AndroidJar `
    --manifest $Manifest `
    --java "$BuildDir\gen" `
    --min-sdk-version 24 `
    --target-sdk-version 35 `
    -o "$BuildDir\unaligned.apk" `
    "$BuildDir\compiled_res\res.zip" `
    --auto-add-overlay
if ($LASTEXITCODE -ne 0) { throw "aapt2 link failed" }

Write-Host "[3/6] Compiling Java sources..."
$JavaFiles = @(Get-ChildItem -Recurse -Filter "*.java" $SrcDir | ForEach-Object { $_.FullName })
$RFiles = @(Get-ChildItem -Recurse -Filter "*.java" "$BuildDir\gen" | ForEach-Object { $_.FullName })
& $Javac --release 11 -encoding UTF-8 -cp $AndroidJar -d "$BuildDir\classes" ($JavaFiles + $RFiles)
if ($LASTEXITCODE -ne 0) { throw "javac failed" }

Write-Host "[4/6] Converting bytecode to DEX with d8..."
$ClassFiles = @(Get-ChildItem -Recurse -Filter "*.class" "$BuildDir\classes" | ForEach-Object { $_.FullName })
& $D8 --lib $AndroidJar --min-api 24 --output "$BuildDir\dex" $ClassFiles
if ($LASTEXITCODE -ne 0) { throw "d8 failed" }

Write-Host "[5/6] Adding classes.dex to APK and aligning..."
Copy-Item "$BuildDir\unaligned.apk" "$BuildDir\with_dex.apk"
& $Jar uf "$BuildDir\with_dex.apk" -C "$BuildDir\dex" classes.dex
if ($LASTEXITCODE -ne 0) { throw "jar uf failed" }

& $Zipalign -f -p 4 "$BuildDir\with_dex.apk" "$BuildDir\aligned.apk"
if ($LASTEXITCODE -ne 0) { throw "zipalign failed" }

Write-Host "[6/6] Signing APK with persistent debug keystore..."
$Keystore = "$Root\debug.keystore"
if (-not (Test-Path $Keystore)) {
    Write-Host "Creating persistent debug keystore at $Keystore..."
    & $Keytool -genkeypair -v `
        -keystore $Keystore `
        -storepass android `
        -alias androiddebugkey `
        -keypass android `
        -keyalg RSA `
        -keysize 2048 `
        -validity 10000 `
        -dname "CN=GoblinKingAR,O=FictionalGoblinKingdom,C=UA"
    if ($LASTEXITCODE -ne 0) { throw "keytool failed" }
} else {
    Write-Host "Reusing existing persistent debug keystore: $Keystore"
}

$FinalApk = "$Root\GoblinKingAR.apk"
& $Apksigner sign `
    --ks $Keystore `
    --ks-key-alias androiddebugkey `
    --ks-pass pass:android `
    --key-pass pass:android `
    --out $FinalApk `
    "$BuildDir\aligned.apk"
if ($LASTEXITCODE -ne 0) { throw "apksigner sign failed" }

Write-Host "Verifying APK signature..."
& $Apksigner verify --print-certs $FinalApk
if ($LASTEXITCODE -ne 0) { throw "apksigner verify failed" }

$Size = (Get-Item $FinalApk).Length
Write-Host "SUCCESS! Built APK: $FinalApk ($Size bytes)"
