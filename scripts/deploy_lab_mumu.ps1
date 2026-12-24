#Requires -Version 5.1
<#
.SYNOPSIS
  云迹 Lab · MuMu 一键部署：装好 Lab、Zygisk Next、LSPosed，启用模块并勾选作用域。

.DESCRIPTION
  只在指定的 MuMu 实例上操作（默认 0 号）。幂等：已装好的组件会跳过。
  需要电脑上能调用 adb（Android SDK platform-tools）和 MuMuManager。

.EXAMPLE
  powershell -ExecutionPolicy Bypass -File scripts\deploy_lab_mumu.ps1 -Instance 0
#>
param(
    [int]$Instance = 0,
    [string]$Apk = (Join-Path $PSScriptRoot '..\CloudTrace_Lab_0.5.0_arm64.apk'),
    [string]$MuMuManager = 'E:\Program Files\Netease\MuMu\nx_main\MuMuManager.exe',
    [string]$Adb = 'E:\AndroidSdk\platform-tools\adb.exe',
    [string]$Scope = 'com.zjwh.android_wh_physicalfitness,com.lptiyu.tanke',
    [switch]$SkipModuleInstall,
    [switch]$NoLaunch,
    [switch]$ResetOnboarding
)

$ErrorActionPreference = 'Stop'
$LabPkg = 'com.zcshou.gogogo.lab'

function Fail($msg) { Write-Host "[失败] $msg" -ForegroundColor Red; exit 1 }
function Step($msg) { Write-Host "`n== $msg" -ForegroundColor Cyan }
function Info($msg) { Write-Host "   $msg" }

if (-not (Test-Path -LiteralPath $MuMuManager)) { Fail "找不到 MuMuManager：$MuMuManager" }
if (-not (Test-Path -LiteralPath $Adb)) {
    $cmd = Get-Command adb.exe -ErrorAction SilentlyContinue
    if ($cmd) { $Adb = $cmd.Source } else { Fail "找不到 adb，可用 -Adb 指定" }
}
if (-not (Test-Path -LiteralPath $Apk)) { Fail "找不到 Lab APK：$Apk" }
$Apk = (Resolve-Path -LiteralPath $Apk).Path

Step "1/7 检查 MuMu 实例 $Instance"
$info = & $MuMuManager info -v $Instance | ConvertFrom-Json
if (-not $info.is_process_started) {
    Info "实例未启动，正在启动…"
    & $MuMuManager control -v $Instance launch | Out-Null
    for ($i = 0; $i -lt 60; $i++) {
        Start-Sleep -Seconds 3
        $info = & $MuMuManager info -v $Instance | ConvertFrom-Json
        if ($info.is_process_started) { break }
    }
}
$serial = "127.0.0.1:$($info.adb_port)"
Info "adb: $serial"

& $Adb connect $serial | Out-Null
& $Adb -s $serial wait-for-device | Out-Null

function Wait-Boot {
    for ($i = 0; $i -lt 80; $i++) {
        $b = (& $Adb -s $serial shell getprop sys.boot_completed 2>$null | Out-String).Trim()
        if ($b -eq '1') { return }
        Start-Sleep -Seconds 3
    }
    Fail "等待系统启动超时"
}
Wait-Boot

function AdbRoot {
    & $Adb -s $serial root | Out-Null
    Start-Sleep -Seconds 2
    & $Adb connect $serial | Out-Null
    $uid = (& $Adb -s $serial shell id -u 2>$null | Out-String).Trim()
    if ($uid -ne '0') { Fail "adb root 未生效（uid=$uid）" }
}

AdbRoot
$rel = (& $Adb -s $serial shell getprop ro.build.version.release | Out-String).Trim()
Info "Android $rel，已取得 root"

function Sh([string]$cmd) {
    (& $Adb -s $serial shell $cmd 2>&1 | Out-String).Trim()
}

Step "2/7 安装云迹 Lab"
& $Adb -s $serial install -r $Apk | Select-Object -Last 1 | ForEach-Object { Info $_ }

Step "3/7 检查 Zygisk Next / LSPosed"
$needZygisk = (Sh "[ -d /data/adb/modules/zygisksu ] && echo yes") -ne 'yes'
$needLsposed = (Sh "[ -d /data/adb/modules/zygisk_lsposed ] && echo yes") -ne 'yes'
if ($needZygisk -or $needLsposed) {
    if ($SkipModuleInstall) {
        Info "缺少模块（ZygiskNext=$needZygisk LSPosed=$needLsposed），按 -SkipModuleInstall 跳过"
    } else {
        Add-Type -AssemblyName System.IO.Compression.FileSystem
        $zip = [IO.Compression.ZipFile]::OpenRead($Apk)
        try {
            $tmp = Join-Path $env:TEMP "lab_deploy_$PID"
            New-Item -ItemType Directory -Force -Path $tmp | Out-Null
            foreach ($item in @(
                @{ Need = $needZygisk; Entry = 'assets/lab/zygisk-next.zip'; Name = 'zygisk-next.zip'; Label = 'Zygisk Next' },
                @{ Need = $needLsposed; Entry = 'assets/lab/lsposed.zip'; Name = 'lsposed.zip'; Label = 'LSPosed' }
            )) {
                if (-not $item.Need) { continue }
                $entry = $zip.GetEntry($item.Entry)
                if (-not $entry) { Fail "APK 内缺少 $($item.Entry)" }
                $out = Join-Path $tmp $item.Name
                [IO.Compression.ZipFileExtensions]::ExtractToFile($entry, $out, $true)
                & $Adb -s $serial push $out "/data/local/tmp/$($item.Name)" | Out-Null
                $r = Sh "/data/adb/ksud module install /data/local/tmp/$($item.Name)"
                if ($r -match 'successfully|Done') { Info "$($item.Label) 已安装" }
                else { Fail "$($item.Label) 安装失败：$($r.Substring([Math]::Max(0, $r.Length - 200)))" }
            }
        } finally { $zip.Dispose() }
        Info "需要重启才能加载新模块…"
        & $Adb -s $serial reboot
        Start-Sleep -Seconds 20
        & $Adb -s $serial wait-for-device
        Wait-Boot
        AdbRoot
    }
} else {
    Info "Zygisk Next、LSPosed 已安装"
}

Step "4/7 检查 LSPosed 管理器"
$hasMgr = Sh "pm list packages org.lsposed.manager" | Select-String -SimpleMatch 'org.lsposed.manager'
if (-not $hasMgr) {
    Sh "cp /data/adb/modules/zygisk_lsposed/manager.apk /data/local/tmp/lsposed-manager.apk" | Out-Null
    Sh "chmod 644 /data/local/tmp/lsposed-manager.apk" | Out-Null
    $r = Sh "pm install -r /data/local/tmp/lsposed-manager.apk"
    Info "安装 LSPosed 管理器：$r"
} else {
    Info "LSPosed 管理器已安装"
}

Step "5/7 启用云迹 Lab 模块并写入作用域"
$apkPath = (Sh "pm path $LabPkg").Replace('package:', '').Trim()
if (-not $apkPath) { Fail "无法读取 $LabPkg 的安装路径" }
$lspdStatus = Sh "/data/adb/modules/zygisk_lsposed/lspctl status"
if ($lspdStatus -match 'System server: connected') { Info "LSPosed 已连接系统服务" }

$needDb = $true
$work = Join-Path $env:TEMP "lab_lsposed_db_$PID"
New-Item -ItemType Directory -Force -Path $work | Out-Null
$localDb = Join-Path $work 'modules_config.db'
$localWal = Join-Path $work 'modules_config.db-wal'

# 先停 lspd，避免 WAL 与写入冲突；修改后重启由 LSPosed 重新加载
Sh "/data/adb/modules/zygisk_lsposed/lspctl stop" | Out-Null
Start-Sleep -Seconds 2
& $Adb -s $serial pull /data/adb/lspd/config/modules_config.db $localDb 2>$null | Out-Null
& $Adb -s $serial pull /data/adb/lspd/config/modules_config.db-wal $localWal 2>$null | Out-Null

$py = Get-Command python -ErrorAction SilentlyContinue
if (-not $py) { Fail "需要 python 来修改 LSPosed 配置数据库" }
$pyScript = Join-Path $PSScriptRoot 'lab_lsposed_enable.py'
$out = & $py.Source $pyScript --db $localDb --apk $apkPath --module $LabPkg --scope $Scope 2>&1
if ($LASTEXITCODE -ne 0) { Fail "修改 LSPosed 数据库失败：$out" }
Info ($out -join ' ')

& $Adb -s $serial push $localDb /data/adb/lspd/config/modules_config.db | Out-Null
Sh "rm -f /data/adb/lspd/config/modules_config.db-wal /data/adb/lspd/config/modules_config.db-shm" | Out-Null
Sh "chown root:root /data/adb/lspd/config/modules_config.db; chmod 600 /data/adb/lspd/config/modules_config.db" | Out-Null
Info "已写入配置，重启使 LSPosed 重新加载…"
& $Adb -s $serial reboot
Start-Sleep -Seconds 20
& $Adb -s $serial wait-for-device
Wait-Boot
AdbRoot

Step "6/7 授权模拟定位 + 启动目标应用"
$r = Sh "appops set $LabPkg android:mock_location allow; appops get $LabPkg android:mock_location"
Info $r

if ($ResetOnboarding) {
    Sh "rm -f /data/data/$LabPkg/shared_prefs/lab_onboarding.xml" | Out-Null
    Info "已清除首次向导标记"
}

Step "7/7 验证"
$st = Sh "/data/adb/modules/zygisk_lsposed/lspctl status"
Info ($st -replace "`n", ' | ')

if (-not $NoLaunch) {
    & $Adb -s $serial shell monkey -p $LabPkg -c android.intent.category.LAUNCHER 1 | Out-Null
    Info "已打开云迹 Lab"
}
Write-Host "`n完成。在云迹 Lab 的「一键乐跑」页面确认全绿后点「开始乐跑」。" -ForegroundColor Green
