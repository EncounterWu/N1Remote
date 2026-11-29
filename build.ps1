# N1遥控器 一键打包（无需 Android Studio / Gradle）
# 用法：右键“使用 PowerShell 运行”，或在项目目录执行  powershell -ExecutionPolicy Bypass -File build.ps1

$ErrorActionPreference = "Stop"

$Root = Split-Path -Parent $MyInvocation.MyCommand.Definition

# Android 命令行工具目录，需含 jdk\ 与 sdk\ 两个子目录。
# 通过环境变量 N1_DEV_HOME 指定，例如：setx N1_DEV_HOME D:\android-dev
$Dev = $env:N1_DEV_HOME
if ([string]::IsNullOrWhiteSpace($Dev)) {
    Write-Host "[x] 未设置环境变量 N1_DEV_HOME" -ForegroundColor Red
    Write-Host "    它应指向含 jdk\ 与 sdk\ 的目录，例如： setx N1_DEV_HOME D:\android-dev" -ForegroundColor Yellow
    Write-Host "    设置后需重开终端生效。" -ForegroundColor Yellow
    exit 1
}
$Java    = Join-Path $Dev "jdk\bin\java.exe"
$Javac   = Join-Path $Dev "jdk\bin\javac.exe"
$JarTool = Join-Path $Dev "jdk\bin\jar.exe"
$KeyTool = Join-Path $Dev "jdk\bin\keytool.exe"
$Bt      = Join-Path $Dev "sdk\build-tools\35.0.0"
$AJar    = Join-Path $Dev "sdk\platforms\android-35\android.jar"

$App     = Join-Path $Root "app\src\main"
$Build   = Join-Path $Root "build"
$Out     = Join-Path $Root "out"
$VersionCode = "10"
$VersionName = "2.8"
$ApkName = "N1Remote-$VersionName.apk"
$KsDir = Join-Path $Root "keystore"
$Ks = Join-Path $KsDir "n1remote.jks"
$PassFile = Join-Path $KsDir "pass.txt"

if (-not (Test-Path $AJar)) {
    Write-Host "[x] 找不到 $AJar" -ForegroundColor Red
    exit 1
}

if (Test-Path $Build) { Remove-Item $Build -Recurse -Force }
New-Item -ItemType Directory -Path $Build, "$Build\gen", "$Build\classes", "$Build\dex" -Force | Out-Null
if (-not (Test-Path $Out)) { New-Item -ItemType Directory -Path $Out | Out-Null }

Write-Host "[1/7] 编译资源"
& "$Bt\aapt2.exe" compile --dir "$App\res" -o "$Build\res.zip"
if ($LASTEXITCODE -ne 0) { Write-Host "[x] 资源编译失败" -ForegroundColor Red; exit 1 }

Write-Host "[2/7] 链接资源与清单"
& "$Bt\aapt2.exe" link -o "$Build\base.apk" -I $AJar --manifest "$App\AndroidManifest.xml" "$Build\res.zip" --java "$Build\gen" --min-sdk-version 21 --target-sdk-version 34 --version-code $VersionCode --version-name $VersionName
if ($LASTEXITCODE -ne 0) { Write-Host "[x] 资源链接失败" -ForegroundColor Red; exit 1 }

Write-Host "[3/7] 编译 Java"
$sources = @()
$sources += Get-ChildItem -Path "$App\java" -Recurse -Filter *.java | ForEach-Object { $_.FullName }
$sources += Get-ChildItem -Path "$Build\gen" -Recurse -Filter *.java | ForEach-Object { $_.FullName }
$srcFile = "$Build\sources.txt"
[System.IO.File]::WriteAllLines($srcFile, $sources, [System.Text.Encoding]::ASCII)
$boot = "$AJar;$Bt\core-lambda-stubs.jar"
& $Javac -encoding UTF-8 -nowarn -source 8 -target 8 -bootclasspath $boot -d "$Build\classes" "@$srcFile"
if ($LASTEXITCODE -ne 0) { Write-Host "[x] Java 编译失败" -ForegroundColor Red; exit 1 }

Write-Host "[4/7] 生成 dex"
& $JarTool cf "$Build\classes.jar" -C "$Build\classes" .
& $Java -cp "$Bt\lib\d8.jar" com.android.tools.r8.D8 --release --lib $AJar --min-api 21 --output "$Build\dex" "$Build\classes.jar"
if ($LASTEXITCODE -ne 0) { Write-Host "[x] dex 生成失败" -ForegroundColor Red; exit 1 }

Write-Host "[5/7] 组装 APK"
Copy-Item "$Build\base.apk" "$Build\unsigned.apk" -Force
& $JarTool uf "$Build\unsigned.apk" -C "$Build\dex" classes.dex
if ($LASTEXITCODE -ne 0) { Write-Host "[x] 组装失败" -ForegroundColor Red; exit 1 }

Write-Host "[6/7] 对齐 + 签名"
& "$Bt\zipalign.exe" -f -p 4 "$Build\unsigned.apk" "$Build\aligned.apk"
if ($LASTEXITCODE -ne 0) { Write-Host "[x] 对齐失败" -ForegroundColor Red; exit 1 }

$ks = $Ks
if (-not (Test-Path $ks)) {
    New-Item -ItemType Directory -Path $KsDir -Force | Out-Null
    $StorePass = -join ((48..57) + (97..122) | Get-Random -Count 16 | ForEach-Object { [char]$_ })
    Set-Content -Path $PassFile -Value $StorePass -Encoding ascii -NoNewline
    & $KeyTool -genkeypair -v -keystore $ks -alias n1remote -keyalg RSA -keysize 2048 -validity 10000 -storepass $StorePass -keypass $StorePass -dname "CN=N1 Remote, OU=Personal, O=Personal, L=Local, C=CN"
    Write-Host "      已生成签名证书 keystore\n1remote.jks（密码存在 keystore\pass.txt）" -ForegroundColor Yellow
} else {
    $StorePass = (Get-Content $PassFile -Raw).Trim()
}

& $Java -jar "$Bt\lib\apksigner.jar" sign --ks $ks --ks-key-alias n1remote --ks-pass "pass:$StorePass" --key-pass "pass:$StorePass" --v1-signing-enabled true --v2-signing-enabled true --out "$Out\$ApkName" "$Build\aligned.apk"
if ($LASTEXITCODE -ne 0) { Write-Host "[x] 签名失败" -ForegroundColor Red; exit 1 }

Write-Host "[7/7] 校验"
& $Java -jar "$Bt\lib\apksigner.jar" verify "$Out\$ApkName"
if ($LASTEXITCODE -ne 0) { Write-Host "[x] 签名校验失败" -ForegroundColor Red; exit 1 }

# 旧版本不删除，统一移到 out\archive\，方便回滚对比
$ArchiveDir = Join-Path $Out "archive"
$old = Get-ChildItem -Path $Out -File -ErrorAction SilentlyContinue |
    Where-Object { ($_.Name -like "*.apk" -or $_.Name -like "*.idsig") -and $_.Name -notlike "$ApkName*" }
if ($old) {
    if (-not (Test-Path $ArchiveDir)) {
        New-Item -ItemType Directory -Path $ArchiveDir -Force | Out-Null
    }
    foreach ($f in $old) {
        Move-Item $f.FullName (Join-Path $ArchiveDir $f.Name) -Force
    }
    Write-Host "      旧版本已归档到 out\archive\（$($old.Count) 个文件）" -ForegroundColor Yellow
}

$size = [math]::Round((Get-Item "$Out\$ApkName").Length / 1KB, 1)
Write-Host ""
Write-Host "打包完成: $Out\$ApkName  ($size KB)" -ForegroundColor Green
Write-Host "把这个 apk 传到手机安装即可。"
