#requires -RunAsAdministrator
<#
.SYNOPSIS
  Remove the Aura LAN Bridge from HugoAura-Enhanced.

.PARAMETER SeewoResources
  Optional. Full path to the SeewoServiceAssistant resources directory.

.PARAMETER Purge
  Also delete lanBridge.json and logs/lanBridge.log from every user's HugoAura folder.

.PARAMETER NoFirewall
  Do not remove Windows Firewall rules.

.PARAMETER Restart
  Restart Seewo Manager after uninstalling.
#>
param(
    [string]$SeewoResources = "",
    [switch]$Purge,
    [switch]$NoFirewall,
    [switch]$Restart
)

$ErrorActionPreference = "Stop"

$currentPrincipal = New-Object -TypeName Security.Principal.WindowsPrincipal -ArgumentList ([Security.Principal.WindowsIdentity]::GetCurrent())
if (-not $currentPrincipal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    Write-Host "This script must be run as Administrator." -ForegroundColor Red
    exit 1
}

function Write-Step([string]$Text) {
    Write-Host ""
    Write-Host "==> $Text" -ForegroundColor Cyan
}

function Find-SeewoResources {
    $roots = @(
        "C:\Program Files (x86)\Seewo\SeewoService",
        "C:\Program Files\Seewo\SeewoService"
    )
    $matches = @()
    foreach ($root in $roots) {
        if (-not (Test-Path $root)) { continue }
        Get-ChildItem -Path $root -Directory -Filter "SeewoService_*" -ErrorAction SilentlyContinue |
            Sort-Object Name -Descending |
            ForEach-Object {
                $candidate = Join-Path $_.FullName "SeewoServiceAssistant\resources"
                if (Test-Path $candidate) { $matches += $candidate }
            }
    }
    return $matches
}

Write-Host "Aura LAN Bridge uninstaller" -ForegroundColor Magenta

Write-Step "Removing lanBridge.js"
$resourcesList = @()
if ($SeewoResources) {
    $resourcesList = @($SeewoResources)
} else {
    $resourcesList = @(Find-SeewoResources)
}

foreach ($resources in $resourcesList) {
    $hooksDir = Join-Path $resources "aura\mainProcess\hooks"
    $targets = @()
    $targets += Join-Path $hooksDir "lanBridge.js"
    if (Test-Path $hooksDir) {
        $targets += Get-ChildItem -Path $hooksDir -Filter "lanBridge_*.js" -ErrorAction SilentlyContinue |
            ForEach-Object { $_.FullName }
    }
    foreach ($target in $targets) {
        if (-not (Test-Path $target)) { continue }
        try {
            Remove-Item -Path $target -Force -ErrorAction Stop
            Write-Host "    removed $target" -ForegroundColor Green
        } catch {
            Write-Host "    FAILED to remove $target" -ForegroundColor Red
            Write-Host "    Huorong/Seewo file protection is blocking deletion." -ForegroundColor Yellow
            Write-Host "    Temporarily disable Huorong self-protection or add the folder to its trust zone," -ForegroundColor Yellow
            Write-Host "    then run this uninstaller again." -ForegroundColor Yellow
        }
    }
}

if (-not $NoFirewall) {
    Write-Step "Removing firewall rules"
    Get-NetFirewallRule -DisplayName "Aura LAN Bridge *" -ErrorAction SilentlyContinue | ForEach-Object {
        Remove-NetFirewallRule -Name $_.Name -ErrorAction SilentlyContinue
        Write-Host "    removed rule $($_.DisplayName)" -ForegroundColor Green
    }
}

if ($Purge) {
    Write-Step "Purging config and logs"
    $usersRoot = "C:\Users"
    if (Test-Path $usersRoot) {
        Get-ChildItem -Path $usersRoot -Directory -ErrorAction SilentlyContinue | ForEach-Object {
            $dir = Join-Path $_.FullName "Documents\HugoAura"
            $config = Join-Path $dir "lanBridge.json"
            $log = Join-Path $dir "logs\lanBridge.log"
            if (Test-Path $config) { Remove-Item $config -Force; Write-Host "    removed $config" }
            if (Test-Path $log) { Remove-Item $log -Force; Write-Host "    removed $log" }
        }
    }
}

if ($Restart) {
    Write-Step "Restarting Seewo Manager"
    $proc = Get-Process -Name "SeewoServiceAssistant" -ErrorAction SilentlyContinue
    if ($proc) {
        Stop-Process -Name "SeewoServiceAssistant" -Force -ErrorAction SilentlyContinue
        Start-Sleep -Seconds 2
    }
    if ($resourcesList.Count -gt 0) {
        $exe = Get-ChildItem -Path (Split-Path -Parent $resourcesList[0]) -Filter "SeewoServiceAssistant.exe" -ErrorAction SilentlyContinue |
            Select-Object -First 1
        if ($exe) {
            Start-Process -FilePath $exe.FullName
            Write-Host "    restarted" -ForegroundColor Green
        }
    }
}

Write-Host ""
Write-Host "Uninstall complete. Restart Seewo Manager manually if it was not restarted." -ForegroundColor Green
