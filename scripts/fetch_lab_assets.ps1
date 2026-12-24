# 下载云迹 Lab 构建所需的两个第三方开源组件（LSPosed / Zygisk Next）。
# 这两个 zip 共 12.8MB，不提交进仓库；构建 Lab 前运行本脚本即可。
#
#   powershell -ExecutionPolicy Bypass -File scripts\fetch_lab_assets.ps1
#
# 下载后校验 SHA-256，不匹配会报错并删除临时文件。
param([switch]$Force)

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot

$items = @(
    @{ Path = 'app/src/lab/assets/lab/zygisk-next.zip'
       Name = 'Zygisk Next 1.5.3'
       Url  = 'https://github.com/Dr-TSNG/ZygiskNext/releases/download/v1.5.3/Zygisk-Next-1.5.3-880-22a1bf5-release.zip'
       Sha  = '186A0A26C9FCB895AF1954B42DE831433C23D72D1BD0758B986069154359DB67' },
    @{ Path = 'app/src/lab/assets/lab/lsposed.zip'
       Name = 'LSPosed 2.2.3'
       Url  = 'https://github.com/LSPosed/LSPosed/releases/download/v2.2.3/LSPosed-v2.2.3-7982-release.zip'
       Sha  = '1851C6E7A7DECDB08620EE51377C2AFC7051FACFCD9A31D385BC7F8097190D31' }
)

foreach ($it in $items) {
    $out = Join-Path $root $it.Path
    if ((Test-Path $out) -and (-not $Force)) {
        $hash = (Get-FileHash -Algorithm SHA256 $out).Hash.ToUpper()
        if ($hash -eq $it.Sha) { Write-Host "$($it.Name): 已存在且校验通过"; continue }
    }
    New-Item -ItemType Directory -Force -Path (Split-Path -Parent $out) | Out-Null
    $tmp = "$out.download"
    Write-Host "$($it.Name): 下载 $($it.Url)"
    Invoke-WebRequest -Uri $it.Url -OutFile $tmp -UseBasicParsing
    $hash = (Get-FileHash -Algorithm SHA256 $tmp).Hash.ToUpper()
    if ($hash -ne $it.Sha) {
        Remove-Item $tmp -Force
        throw "$($it.Name) SHA-256 不匹配：$hash"
    }
    Move-Item $tmp $out -Force
    Write-Host "$($it.Name): 完成"
}
