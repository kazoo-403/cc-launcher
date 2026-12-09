# BTO-PC などで dist\ を家のLANに配る（ランチャーの自動更新用）
# 使い方（管理者の PowerShell で1回だけ）:
#   .\update-server.ps1 -Install    ファイアウォールの許可（LAN内・この Python だけ・8766番）と、ログオン時に起動するタスクを作って今すぐ起動する
#   .\update-server.ps1 -Uninstall  両方消す
# 配るのは dist\ の中身だけ（build.ps1 -Publish が置く APK と version.json）。
param([switch]$Install, [switch]$Uninstall, [int]$Port = 8766)
$ErrorActionPreference = 'Stop'
$taskName = 'CCLauncherUpdateServer'
$ruleName = "cc-launcher update server (LAN, TCP $Port)"
$dist = Join-Path $PSScriptRoot 'dist'

if ($Uninstall) {
    Unregister-ScheduledTask -TaskName $taskName -Confirm:$false -ErrorAction SilentlyContinue
    Remove-NetFirewallRule -DisplayName $ruleName -ErrorAction SilentlyContinue
    Write-Host 'Removed.'
    return
}
if (-not $Install) { Write-Host 'Use -Install or -Uninstall'; return }

# 窓を出さない pythonw.exe の実体を探す（ファイアウォールの許可をこの実行ファイルに絞るため）
$python = (& py -3 -c 'import sys; print(sys.executable)').Trim()
$pythonw = Join-Path (Split-Path $python) 'pythonw.exe'
if (-not (Test-Path $pythonw)) { throw "pythonw.exe が見つからない: $pythonw" }
New-Item -ItemType Directory -Force $dist | Out-Null

Remove-NetFirewallRule -DisplayName $ruleName -ErrorAction SilentlyContinue
New-NetFirewallRule -DisplayName $ruleName -Direction Inbound -Action Allow -Protocol TCP `
    -LocalPort $Port -RemoteAddress LocalSubnet -Profile Private -Program $pythonw | Out-Null

$action = New-ScheduledTaskAction -Execute $pythonw `
    -Argument "`"$(Join-Path $PSScriptRoot 'update-server.py')`" $Port" -WorkingDirectory $PSScriptRoot
$trigger = New-ScheduledTaskTrigger -AtLogOn -User $env:USERNAME
$settings = New-ScheduledTaskSettingsSet -ExecutionTimeLimit ([TimeSpan]::Zero) `
    -RestartCount 3 -RestartInterval (New-TimeSpan -Minutes 1) -AllowStartIfOnBatteries
Register-ScheduledTask -TaskName $taskName -Action $action -Trigger $trigger -Settings $settings `
    -Description 'cc-launcher の dist\ を家のLANに配る（update-server.ps1）' -Force | Out-Null
Start-ScheduledTask -TaskName $taskName
Start-Sleep 2
$ok = Get-NetTCPConnection -LocalPort $Port -State Listen -ErrorAction SilentlyContinue
Write-Host ("Installed. listening=" + [bool]$ok + "  dist=$dist  port=$Port")