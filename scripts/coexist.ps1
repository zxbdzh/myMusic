# 打共存包，并自动决定 versionCode。
#
# 为什么要自动：共存包包名固定为 com.mytv.mymusic.coexist，同包名安装时
# versionCode 低于或等于已装版本都会被系统拒绝（"无法降级安装"），
# 每次手填一个更大的数字既麻烦又容易忘。
#
# 取号顺序（取最大值再 +1，保证一定能覆盖安装）：
#   1. -VersionCode 显式指定（CI 或需要复现某次发布时用）
#   2. 已连接设备上 com.mytv.mymusic.coexist 的 versionCode
#   3. 本地记录文件 .coexist-version（没连设备时兜底）
#
# 用法：
#   pwsh -File scripts/coexist.ps1              # 自动取下一个号
#   pwsh -File scripts/coexist.ps1 -VersionCode 200
#   pwsh -File scripts/coexist.ps1 -DryRun      # 只看会取哪个号，不构建
param(
    [int]$VersionCode = 0,
    [switch]$DryRun
)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
Set-Location $root

# 构建环境：优先用已设置的变量，否则按本机实际安装位置探测
if (-not $env:JAVA_HOME) {
    foreach ($candidate in @('D:\env\.jdks\jdk-21.0.13.1+2', 'C:\Program Files\Android\Android Studio\jbr')) {
        if (Test-Path (Join-Path $candidate 'bin\java.exe')) { $env:JAVA_HOME = $candidate; break }
    }
}
if (-not $env:ANDROID_HOME) {
    foreach ($candidate in @('F:\env\android\sdk', (Join-Path $env:LOCALAPPDATA 'Android\Sdk'))) {
        if (Test-Path $candidate) { $env:ANDROID_HOME = $candidate; break }
    }
}
if (-not $env:JAVA_HOME -or -not $env:ANDROID_HOME) {
    throw '找不到 JAVA_HOME 或 ANDROID_HOME，请先设置这两个环境变量'
}

$stampFile = Join-Path $root '.coexist-version'

function Get-InstalledCode {
    $adb = Join-Path $env:ANDROID_HOME 'platform-tools\adb.exe'
    if (-not (Test-Path $adb)) { return 0 }
    # 设备离线或没装共存包时读不到，交给本地记录兜底
    $out = & $adb shell dumpsys package com.mytv.mymusic.coexist 2>$null
    $match = $out | Select-String -Pattern 'versionCode=(\d+)' | Select-Object -First 1
    if ($match) { return [int]$match.Matches[0].Groups[1].Value }
    return 0
}

function Get-StampedCode {
    if (-not (Test-Path $stampFile)) { return 0 }
    $text = (Get-Content $stampFile -Raw).Trim()
    $parsed = 0
    if ([int]::TryParse($text, [ref]$parsed)) { return $parsed }
    return 0
}

if ($VersionCode -le 0) {
    $installed = Get-InstalledCode
    $stamped = Get-StampedCode
    $VersionCode = [Math]::Max($installed, $stamped) + 1
    Write-Host "已装版本 $installed / 本地记录 $stamped → 本次 versionCode $VersionCode"
} else {
    Write-Host "使用指定的 versionCode $VersionCode"
}

# 记录实际用过的号：构建失败也留着，避免下次算出同一个号又装不上
if (-not $DryRun) {
    Set-Content -Path $stampFile -Value $VersionCode -Encoding ASCII
} else {
    Write-Host '（DryRun：不写记录、不构建）'
    exit 0
}

$env:APP_ID_SUFFIX = '.coexist'
$env:VERSION_CODE = "$VersionCode"
& (Join-Path $root 'gradlew.bat') :app:assembleCoexistRelease --console=plain
if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }

# 版本号会随发版变化，不写死 APK 文件名
$apk = Get-ChildItem (Join-Path $root 'app\build\outputs\release') -Filter 'myMusic-*-coexist.apk' |
    Sort-Object LastWriteTime -Descending | Select-Object -First 1
if (-not $apk) { throw '没找到共存包产物' }
$file = $apk
Write-Host "`n共存包已生成：$($file.FullName)"
Write-Host "versionCode $VersionCode · $([Math]::Round($file.Length / 1MB, 1)) MB"
