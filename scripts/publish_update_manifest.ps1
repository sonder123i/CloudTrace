<#
.SYNOPSIS
    发布新版本后，同步生成并提交签名更新清单。

.DESCRIPTION
    从 GitHub Release 下载对应 tag 的 APK，用本地私钥生成 stable.json 或 lab.json，
    然后提交并推送。私钥始终留在本机，不进入仓库和 CI。

.EXAMPLE
    powershell -ExecutionPolicy Bypass -File scripts/publish_update_manifest.ps1 -Tag v1.13.0
#>
param(
    [Parameter(Mandatory = $true)][string]$Tag,
    [string]$Repo = "sonder123i/CloudTrace",
    [string]$KeyFile = "$env:USERPROFILE\projects\gogogo-update-signing\update-signing-key.pem",
    [string]$Notes = ""
)

$ErrorActionPreference = "Stop"

if (-not (Test-Path $KeyFile)) {
    throw "找不到更新签名私钥: $KeyFile"
}

if ($Tag -cnotmatch '^(lab-)?v(\d+\.\d+\.\d+)$') { throw "需要 vX.Y.Z 或 lab-vX.Y.Z" }
$version = $Matches[2]
$channel = if ($Tag.StartsWith('lab-')) { 'lab' } else { 'stable' }
$prefix = if ($channel -eq 'lab') { 'CloudTrace_Lab' } else { 'CloudTrace' }
$manifest = "docs/update/$channel.json"
$fileName = "${prefix}_${version}_arm64-v8a_release.apk"
$tmp = Join-Path $env:TEMP "cloudtrace-release-$Tag-$([guid]::NewGuid())"
New-Item -ItemType Directory -Force -Path $tmp | Out-Null

Write-Host "下载 $Tag 的 Release 资产..."
gh release download $Tag -R $Repo -D $tmp --pattern $fileName
if ($LASTEXITCODE -ne 0) { throw "找不到对应版本 $fileName" }
$apk = Get-Item -LiteralPath (Join-Path $tmp $fileName)

$url = "https://github.com/$Repo/releases/download/$Tag/$($apk.Name)"
$mirror = 'gh="GitHub Release"="' + $url + '"'

$owner = $Repo.Split('/')[0]
$giteeUrl = "https://gitee.com/$owner/cloud-traces/releases/download/$Tag/$($apk.Name)"
# 国内主源：Gitee 发行版放在镜像列表首位，首装下载默认走快线；
# 下载器会记住「上次成功线路」，之后每台设备自动粘住各自的快线
$giteeMirror = 'gitee="Gitee 发行版"="' + $giteeUrl + '"'
if ([string]::IsNullOrWhiteSpace($Notes)) { $Notes = "云迹 $Tag" }

python scripts/make_update_manifest.py `
    --channel $channel --tag $Tag `
    --apk $apk.FullName `
    --mirror $giteeMirror `
    --mirror $mirror `
    --notes $Notes `
    --key-file $KeyFile `
    --out $manifest

if ($LASTEXITCODE -ne 0) { throw "生成更新清单失败" }

git add -- $manifest
if ($LASTEXITCODE -ne 0) { throw "暂存失败" }
git commit --only -m "chore(update): publish manifest for $Tag" -- $manifest
if ($LASTEXITCODE -ne 0) { throw "清单提交失败" }
git push
if ($LASTEXITCODE -ne 0) { throw "推送失败" }

Write-Host "已更新 $manifest 并推送。Pages 生效后，应用内检查更新即可看到 $Tag。"
