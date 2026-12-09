# Gradle を使わず、Android SDK の build-tools だけで APK を作る
# 使い方: .\build.ps1          （ビルドだけ）
#         .\build.ps1 -Install （ビルドして adb で接続中のスマホに入れる）
#         .\build.ps1 -Publish （ビルドして dist\ に APK と version.json を置く。update-server.ps1 がこれを配る）
param([switch]$Install, [switch]$Publish)
$ErrorActionPreference = 'Stop'

$sdk = "$env:LOCALAPPDATA\Android\Sdk"
$bt = "$sdk\build-tools\36.0.0"
$androidJar = "$sdk\platforms\android-36\android.jar"
$root = $PSScriptRoot
$out = "$root\build"

if (Test-Path $out) { Remove-Item $out -Recurse -Force }
New-Item -ItemType Directory -Force "$out\classes" | Out-Null

# 1. リソースをコンパイルして、マニフェストと一緒に土台の APK を作る
#    res-local/ があれば res/ の上に重ねる（アプリ名・アイコンを手元だけ差し替える用。gitignore 済み）
& "$bt\aapt2.exe" compile --dir "$root\res" -o "$out\res.zip"
$overlay = @()
if (Test-Path "$root\res-local") {
    & "$bt\aapt2.exe" compile --dir "$root\res-local" -o "$out\res-local.zip"
    $overlay = @('-R', "$out\res-local.zip")
}
& "$bt\aapt2.exe" link -o "$out\base.apk" -I $androidJar `
    --manifest "$root\AndroidManifest.xml" `
    --min-sdk-version 26 --target-sdk-version 36 `
    "$out\res.zip" @overlay
if ($LASTEXITCODE -ne 0) { throw 'aapt2 link failed' }

# 2. Java をコンパイルして dex に変換する
$sources = Get-ChildItem "$root\src" -Recurse -Filter *.java | ForEach-Object FullName
& javac --release 11 -classpath $androidJar -d "$out\classes" $sources
if ($LASTEXITCODE -ne 0) { throw 'javac failed' }
$classFiles = Get-ChildItem "$out\classes" -Recurse -Filter *.class | ForEach-Object FullName
& "$bt\d8.bat" --lib $androidJar --min-api 26 --output $out $classFiles
if ($LASTEXITCODE -ne 0) { throw 'd8 failed' }

# 3. classes.dex を APK に入れて、整列・署名する
# aapt add は渡したパスをそのまま APK 内のパスにするので、build フォルダから相対で渡す
$p = Start-Process "$bt\aapt.exe" -ArgumentList 'add', 'base.apk', 'classes.dex' -WorkingDirectory $out -NoNewWindow -Wait -PassThru
if ($p.ExitCode -ne 0) { throw 'aapt add failed' }
& "$bt\zipalign.exe" -f -p 4 "$out\base.apk" "$out\aligned.apk"

$keystore = "$env:USERPROFILE\.android\debug.keystore"
if (-not (Test-Path $keystore)) {
    New-Item -ItemType Directory -Force (Split-Path $keystore) | Out-Null
    & keytool -genkeypair -keystore $keystore -storepass android -keypass android `
        -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 `
        -dname 'CN=Android Debug,O=Android,C=US'
}
& "$bt\apksigner.bat" sign --ks $keystore --ks-pass pass:android --key-pass pass:android `
    --out "$out\claude-code-launcher.apk" "$out\aligned.apk"
if ($LASTEXITCODE -ne 0) { throw 'apksigner failed' }
Write-Host "Built: $out\claude-code-launcher.apk"

if ($Publish) {
    $dist = "$root\dist"
    New-Item -ItemType Directory -Force $dist | Out-Null
    $m = [xml](Get-Content "$root\AndroidManifest.xml" -Raw -Encoding UTF8)
    $ns = 'http://schemas.android.com/apk/res/android'
    $code = [int]$m.manifest.GetAttribute('versionCode', $ns)
    $name = $m.manifest.GetAttribute('versionName', $ns)
    # APK を先に置き、version.json は最後に書く（版番号だけ先に上がって古い APK を配らないように）
    Copy-Item "$out\claude-code-launcher.apk" "$dist\claude-code-launcher.apk" -Force
    $json = (@{ versionCode = $code; versionName = $name } | ConvertTo-Json -Compress)
    [IO.File]::WriteAllText("$dist\version.json", $json, (New-Object Text.UTF8Encoding $false))
    Write-Host "Published: $dist ($name / $code)"
}

if ($Install) {
    adb install -r "$out\claude-code-launcher.apk"
}
