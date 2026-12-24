#requires -RunAsAdministrator
<#
.SYNOPSIS
  Install the Aura LAN Bridge into an existing HugoAura-Enhanced / Seewo Manager installation.

.DESCRIPTION
  Copies lanBridge.js into:
    <SeewoServiceAssistant>\resources\aura\mainProcess\hooks\lanBridge.js

  HugoAura's windowHooksManager.loadHooks() auto-loads every .js file in that
  directory, so no asar patching is required. The bridge then listens on the LAN
  and unlocks the Seewo screen lock by calling the same internal controller used
  by the official remote-unlock command.

.PARAMETER SeewoResources
  Optional. Full path to the SeewoServiceAssistant "resources" directory.

.PARAMETER HugoAuraDir
  Optional. Full path to a HugoAura data directory (the one containing config.json).
  If omitted, the script writes lanBridge.json to every existing
  C:\Users\<user>\Documents\HugoAura directory.

.PARAMETER Port
  HTTP port. Default 18923.

.PARAMETER DiscoveryPort
  UDP discovery port. Default 18924.

.PARAMETER Token
  Optional fixed token. If omitted, a random 24-character token is generated.

.PARAMETER NoFirewall
  Do not create Windows Firewall rules.

.PARAMETER Restart
  Restart Seewo Manager after installation without prompting.

.PARAMETER NoRestart
  Never restart Seewo Manager; just print the manual instruction.

.EXAMPLE
  powershell -ExecutionPolicy Bypass -File .\install.ps1
#>
param(
    [string]$SeewoResources = "",
    [string]$HugoAuraDir = "",
    [int]$Port = 18923,
    [int]$DiscoveryPort = 18924,
    [string]$Token = "",
    [switch]$NoFirewall,
    [switch]$Restart,
    [switch]$NoRestart,
    [switch]$Force,
    [switch]$SkipHookCopy,
    [switch]$NoAuth
)

$ErrorActionPreference = "Stop"
$scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$sourceFile = Join-Path $scriptDir "lanBridge.js"

# 双保险：即使 #requires 被某些启动方式绕过，也在这里硬性检查。
$currentPrincipal = New-Object -TypeName Security.Principal.WindowsPrincipal -ArgumentList ([Security.Principal.WindowsIdentity]::GetCurrent())
if (-not $currentPrincipal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    Write-Host "This script must be run as Administrator." -ForegroundColor Red
    Write-Host "Right-click PowerShell -> 'Run as administrator', then run:" -ForegroundColor Yellow
    Write-Host "  powershell -ExecutionPolicy Bypass -File .\install.ps1"
    exit 1
}

function Show-WriteBlockedHelp([string]$TargetDir) {
    Write-Host ""
    Write-Host "Access denied while writing to the Seewo Manager directory." -ForegroundColor Red
    Write-Host ""
    Write-Host "This is NOT an elevation problem if you launched PowerShell as Administrator." -ForegroundColor Yellow
    Write-Host "Huorong (火绒) / Seewo file-protection filters can block writes to Program Files." -ForegroundColor Yellow
    Write-Host ""
    Write-Host "Try one of these:" -ForegroundColor Cyan
    Write-Host "  1. Huorong -> 防护中心 -> 系统防护 -> temporarily disable 文件实时监控/自我保护"
    Write-Host "     (or add this folder to Huorong's 信任区):"
    Write-Host "     $TargetDir"
    Write-Host "  2. Or copy lanBridge.js manually with Explorer:"
    Write-Host "     source: $sourceFile"
    Write-Host "     target: $(Join-Path $TargetDir 'lanBridge.js')"
    Write-Host "     Then re-run:"
    Write-Host "       .\install.ps1 -SkipHookCopy"
    Write-Host "  3. Check Huorong's 日志 for the blocked operation and choose 允许."
    Write-Host ""
    Write-Host "After installing, re-enable Huorong protection."
    Write-Host ""
}

function Write-Step([string]$Text) {
    Write-Host ""
    Write-Host "==> $Text" -ForegroundColor Cyan
}

function Write-Ok([string]$Text) {
    Write-Host "    [OK] $Text" -ForegroundColor Green
}

function Write-Warn([string]$Text) {
    Write-Host "    [!]  $Text" -ForegroundColor Yellow
}

function New-RandomToken {
    $rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
    try {
        $bytes = New-Object byte[] 18
        $rng.GetBytes($bytes)
        return [Convert]::ToBase64String($bytes).TrimEnd("=").Replace("+", "-").Replace("/", "_")
    } finally {
        $rng.Dispose()
    }
}

function Find-SeewoResources {
    $roots = @(
        "C:\Program Files (x86)\Seewo\SeewoService",
        "C:\Program Files\Seewo\SeewoService"
    )
    $matches = @()
    foreach ($root in $roots) {
        if (-not (Test-Path $root)) { continue }
        $dirs = Get-ChildItem -Path $root -Directory -Filter "SeewoService_*" -ErrorAction SilentlyContinue |
            Sort-Object Name -Descending
        foreach ($dir in $dirs) {
            $candidate = Join-Path $dir.FullName "SeewoServiceAssistant\resources"
            if (Test-Path $candidate) { $matches += $candidate }
        }
    }
    return $matches
}

function Test-HugoAuraResources([string]$Resources) {
    return Test-Path (Join-Path $Resources "aura\init\main\windowHooksManager.js")
}

function Get-HugoAuraDirs {
    $result = @()
    $usersRoot = "C:\Users"
    if (Test-Path $usersRoot) {
        Get-ChildItem -Path $usersRoot -Directory -ErrorAction SilentlyContinue | ForEach-Object {
            $candidate = Join-Path $_.FullName "Documents\HugoAura"
            if (Test-Path $candidate) { $result += $candidate }
        }
    }
    $current = Join-Path ([Environment]::GetFolderPath("MyDocuments")) "HugoAura"
    if ((Test-Path $current) -and ($result -notcontains $current)) { $result += $current }
    return $result
}

function Test-SameFileContent([string]$Left, [string]$Right) {
    try {
        $leftHash = (Get-FileHash -Path $Left -Algorithm SHA256 -ErrorAction Stop).Hash
        $rightHash = (Get-FileHash -Path $Right -Algorithm SHA256 -ErrorAction Stop).Hash
        return $leftHash -eq $rightHash
    } catch {
        return $false
    }
}

function Get-HardlinkBackings([string]$Target) {
    $result = @()
    try {
        $drive = Split-Path -Qualifier $Target
        $lines = @(& fsutil.exe hardlink list $Target 2>$null)
        foreach ($line in $lines) {
            $item = [string]$line
            if ([string]::IsNullOrWhiteSpace($item)) { continue }
            $item = $item.Trim()
            if ($item -notmatch "^[A-Za-z]:") { $item = $drive + $item }
            try { $full = [IO.Path]::GetFullPath($item) } catch { continue }
            if ($full -ieq [IO.Path]::GetFullPath($Target)) { continue }
            if (Test-Path -LiteralPath $full -PathType Leaf) { $result += $full }
        }
    } catch {
        # 不是硬链接或 fsutil 不可用时返回空数组。
    }
    return $result
}

function Update-HookViaHardlinkBacking([string]$Source, [string]$Target) {
    foreach ($candidate in @(Get-HardlinkBackings $Target)) {
        try {
            Copy-Item -LiteralPath $Source -Destination $candidate -Force -ErrorAction Stop
            if (Test-SameFileContent $Source $Target) { return $candidate }
        } catch {
            # 尝试下一个可写的 backing。
        }
    }
    return $null
}

function Disable-HookViaHardlinkBacking([string]$Target) {
    $marker = "Legacy Aura LAN Bridge hook disabled by installer"
    $stub = "// " + $marker + [Environment]::NewLine + "module.exports = {};" + [Environment]::NewLine
    foreach ($candidate in @(Get-HardlinkBackings $Target)) {
        try {
            [IO.File]::WriteAllText($candidate, $stub, (New-Object System.Text.UTF8Encoding($false)))
            $text = [IO.File]::ReadAllText($Target)
            if ($text.Contains($marker) -and -not $text.Contains("seewo-aura-bridge")) { return $candidate }
        } catch {
            # 尝试下一个可写的 backing。
        }
    }
    return $null
}

function Disable-StaleBridgeHooks([string]$HooksDir, [string]$KeepPath, [string]$Source) {
    $files = @(Get-ChildItem -LiteralPath $HooksDir -Filter "lanBridge_*.js" -File -ErrorAction SilentlyContinue)
    foreach ($file in $files) {
        if ($file.FullName -ieq $KeepPath) { continue }
        $text = ""
        try { $text = [IO.File]::ReadAllText($file.FullName) } catch { continue }
        $isBridge = $text.Contains("seewo-aura-bridge") -or (Test-SameFileContent $Source $file.FullName)
        if (-not $isBridge) { continue }
        try {
            Remove-Item -LiteralPath $file.FullName -Force -ErrorAction Stop
            Write-Ok "Removed stale hook $($file.FullName)"
            continue
        } catch {
            # 删除被保护拦截时，通过可写硬链接 backing 把旧钩子改成无害模块。
        }
        $disabledBacking = Disable-HookViaHardlinkBacking $file.FullName
        if ($disabledBacking) {
            Write-Ok "Disabled stale hook $($file.FullName) via $disabledBacking"
        } else {
            throw "Could not disable stale hook $($file.FullName). Stop Seewo Manager / file protection and retry."
        }
    }
}

function Install-HookFile([string]$Source, [string]$HooksDir, [string]$BackingRoot) {
    $target = Join-Path $HooksDir "lanBridge.js"

    # 已经是同一份内容（普通复制或上一次的硬链接）就直接跳过。
    if (Test-Path $target) {
        if (Test-SameFileContent $Source $target) {
            return [pscustomobject]@{ Path = $target; Mode = "already" }
        }
    }

    # 1) 正常复制
    try {
        Copy-Item -Path $Source -Destination $target -Force -ErrorAction Stop
        if (Test-SameFileContent $Source $target) {
            return [pscustomobject]@{ Path = $target; Mode = "copy" }
        }
        throw "content mismatch after copy"
    } catch {
        $copyError = $_
    }

    # 2) 如果旧钩子已经是硬链接，且另一个链接指向可写文件，就直接更新那个 backing。
    #    这样标准文件名 lanBridge.js 的内容就地升级，不需要删除受保护的目录项，
    #    也不会留下两个同时运行的桥钩子。
    $updatedBacking = Update-HookViaHardlinkBacking -Source $Source -Target $target
    if ($updatedBacking) {
        return [pscustomobject]@{
            Path    = $target
            Mode    = "hardlink-updated"
            Backing = $updatedBacking
        }
    }

    # 3) 兜底：把内容写到可写目录，再在 hooks 目录创建硬链接。
    #    火绒/希沃的文件保护允许创建目录项（New-Item/mklink），但会拦截写内容和删除；
    #    硬链接只创建目录项，内容由 backing 文件提供。
    $backingDir = $BackingRoot
    New-Item -ItemType Directory -Force -Path $backingDir | Out-Null
    $stamp = Get-Date -Format "yyyyMMddHHmmss"
    $backing = Join-Path $backingDir "lanBridge.hook.js"
    if (Test-Path -LiteralPath $backing) {
        $existingLinks = @(Get-HardlinkBackings $backing)
        if ($existingLinks.Count -gt 0) {
            # 不复用已被旧钩子引用的 backing，避免更新到一半把旧钩子内容也改掉。
            $backing = Join-Path $backingDir ("lanBridge.hook_" + $stamp + ".js")
        }
    }
    Copy-Item -Path $Source -Destination $backing -Force -ErrorAction Stop

    # 保证 Seewo 进程（可能是 seewo 用户）能读取 backing 文件。
    try {
        & icacls $backing /grant "Everyone:(R)" | Out-Null
    } catch {
        # 读权限设置失败不阻断，默认 ACL 通常也允许 Users 读取。
    }

    $linkTarget = $target
    if (Test-Path $target) {
        try {
            Remove-Item -Path $target -Force -ErrorAction Stop
        } catch {
            # 删除被拦截时先停用旧钩子，再用另一个文件名。
        }
    }
    if (Test-Path $target) {
        $disabledOld = Disable-HookViaHardlinkBacking $target
        if (-not $disabledOld) {
            throw "Existing hook could not be removed or disabled. Stop Seewo Manager / file protection and retry."
        }
        Write-Ok "Disabled old hook via $disabledOld"
        $linkTarget = Join-Path $HooksDir ("lanBridge_" + $stamp + ".js")
    }

    cmd.exe /c mklink /H "$linkTarget" "$backing" | Out-Null
    if ($LASTEXITCODE -ne 0 -or -not (Test-Path $linkTarget)) {
        throw "Could not create hook file. Copy error: $($copyError.Exception.Message)"
    }
    if (-not (Test-SameFileContent $Source $linkTarget)) {
        throw "Hard link content mismatch."
    }

    return [pscustomobject]@{
        Path    = $linkTarget
        Mode    = "hardlink"
        Backing = $backing
    }
}

function Write-BridgeConfig([string]$Dir, [string]$BridgeToken, [bool]$OverwriteToken) {
    New-Item -ItemType Directory -Force -Path $Dir | Out-Null
    $configPath = Join-Path $Dir "lanBridge.json"
    $config = $null
    if (Test-Path $configPath) {
        try {
            $config = Get-Content -Path $configPath -Raw -Encoding UTF8 | ConvertFrom-Json
        } catch {
            $config = $null
        }
    }
    if ($null -eq $config) {
        $config = [pscustomobject]@{}
    }
    if (-not $config.PSObject.Properties["enabled"]) {
        $config | Add-Member -NotePropertyName enabled -NotePropertyValue $true -Force
    }
    $config | Add-Member -NotePropertyName port -NotePropertyValue $Port -Force
    $config | Add-Member -NotePropertyName discovery -NotePropertyValue $true -Force
    $config | Add-Member -NotePropertyName discoveryPort -NotePropertyValue $DiscoveryPort -Force
    if ($OverwriteToken -or -not $config.PSObject.Properties["token"] -or -not $config.token) {
        $config | Add-Member -NotePropertyName token -NotePropertyValue $BridgeToken -Force
    }
    # 默认保留已有 auth；只有显式 -NoAuth 才关闭令牌鉴权。
    if (-not $config.PSObject.Properties["auth"]) {
        $config | Add-Member -NotePropertyName auth -NotePropertyValue $true -Force
    }
    if ($NoAuth) {
        $config | Add-Member -NotePropertyName auth -NotePropertyValue $false -Force
    }
    if (-not $config.PSObject.Properties["lanOnly"]) {
        $config | Add-Member -NotePropertyName lanOnly -NotePropertyValue $true -Force
    }
    if (-not $config.PSObject.Properties["unlockCooldownMs"]) {
        $config | Add-Member -NotePropertyName unlockCooldownMs -NotePropertyValue 800 -Force
    }
    if (-not $config.PSObject.Properties["logToFile"]) {
        $config | Add-Member -NotePropertyName logToFile -NotePropertyValue $true -Force
    }
    $json = $config | ConvertTo-Json -Depth 6
    $utf8NoBom = New-Object System.Text.UTF8Encoding($false)
    [System.IO.File]::WriteAllText($configPath, $json, $utf8NoBom)
    return [pscustomobject]@{
        Path  = $configPath
        Token = [string]$config.token
    }
}

Write-Host "Aura LAN Bridge installer v0.2.1" -ForegroundColor Magenta
Write-Host "HugoAura-Enhanced companion - LAN remote unlock for Seewo Manager"

if (-not (Test-Path $sourceFile)) {
    throw "lanBridge.js was not found next to this script: $sourceFile"
}

# --- 1. Locate Seewo Manager -------------------------------------------------
Write-Step "Locating Seewo Manager resources"
$resourceCandidates = @()
if ($SeewoResources) {
    if (-not (Test-Path $SeewoResources)) { throw "SeewoResources does not exist: $SeewoResources" }
    $resourceCandidates = @($SeewoResources)
} else {
    $resourceCandidates = @(Find-SeewoResources)
}

if ($resourceCandidates.Count -eq 0) {
    throw "SeewoServiceAssistant resources not found. Use -SeewoResources '<path>\resources'."
}

$validResources = @()
foreach ($candidate in $resourceCandidates) {
    if (Test-HugoAuraResources $candidate) {
        $validResources += $candidate
    } else {
        Write-Warn "HugoAura not detected in: $candidate"
    }
}

if ($validResources.Count -eq 0) {
    throw "HugoAura-Enhanced was not found in any Seewo Manager installation. Install HugoAura first."
}

foreach ($resources in $validResources) {
    Write-Ok $resources
}

# --- 2. Copy hook -------------------------------------------------------------
Write-Step "Installing lanBridge.js"
if ($SkipHookCopy) {
    Write-Warn "Skipping hook copy (-SkipHookCopy)."
    Write-Warn "Make sure lanBridge.js has been copied into the hooks folder manually."
} else {
    # 优先把 backing 文件放在 ProgramData；被拦截时退回当前用户的 HugoAura 目录。
    $backingRoot = Join-Path $env:ProgramData "AuraBridge"
    try {
        New-Item -ItemType Directory -Force -Path $backingRoot | Out-Null
    } catch {
        $backingRoot = Join-Path ([Environment]::GetFolderPath("MyDocuments")) "HugoAura"
    }

    foreach ($resources in $validResources) {
        $hooksDir = Join-Path $resources "aura\mainProcess\hooks"
        New-Item -ItemType Directory -Force -Path $hooksDir | Out-Null
        try {
            $installed = Install-HookFile -Source $sourceFile -HooksDir $hooksDir -BackingRoot $backingRoot
            Disable-StaleBridgeHooks -HooksDir $hooksDir -KeepPath $installed.Path -Source $sourceFile
            Write-Ok $installed.Path
            if ($installed.Mode -eq "hardlink") {
                Write-Warn "Huorong/Seewo file protection blocked a normal copy."
                Write-Warn "Installed via a hard link instead. Keep this backing file:"
                Write-Warn "  $($installed.Backing)"
                Write-Warn "Do not delete or move the backing file, or the hook will break."
            } elseif ($installed.Mode -eq "hardlink-updated") {
                Write-Ok "Updated existing hardlinked hook in place."
                Write-Ok "Writable backing: $($installed.Backing)"
            } elseif ($installed.Mode -eq "already") {
                Write-Ok "Already up to date (same content)."
            }
        } catch {
            Show-WriteBlockedHelp -TargetDir $hooksDir
            Write-Host ("Details: " + $_.Exception.Message) -ForegroundColor DarkGray
            exit 1
        }
    }
}

# --- 3. Token / config --------------------------------------------------------
Write-Step "Writing lanBridge.json"
if (-not $Token) {
    $Token = New-RandomToken
}

$hugoDirs = @()
if ($HugoAuraDir) {
    $hugoDirs = @($HugoAuraDir)
} else {
    $hugoDirs = @(Get-HugoAuraDirs)
}
if ($hugoDirs.Count -eq 0) {
    $hugoDirs = @((Join-Path ([Environment]::GetFolderPath("MyDocuments")) "HugoAura"))
    Write-Warn "No existing HugoAura data folder found; created a default path."
}

$writtenConfigs = @()
foreach ($dir in $hugoDirs) {
    $written = Write-BridgeConfig -Dir $dir -BridgeToken $Token -OverwriteToken ([bool]$Force)
    $writtenConfigs += $written
    Write-Ok "$($written.Path) (token: $($written.Token))"
}

# --- 4. Firewall --------------------------------------------------------------
if (-not $NoFirewall) {
    Write-Step "Creating Windows Firewall rules (Private profile)"
    foreach ($rule in @(
        @{ Name = "Aura LAN Bridge TCP $Port"; Protocol = "TCP"; LocalPort = $Port },
        @{ Name = "Aura LAN Bridge UDP $DiscoveryPort"; Protocol = "UDP"; LocalPort = $DiscoveryPort }
    )) {
        try {
            $existing = Get-NetFirewallRule -DisplayName $rule.Name -ErrorAction SilentlyContinue
            if (-not $existing) {
                New-NetFirewallRule -DisplayName $rule.Name -Direction Inbound -Action Allow `
                    -Protocol $rule.Protocol -LocalPort $rule.LocalPort -Profile Private | Out-Null
                Write-Ok "$($rule.Name) (allow)"
            } else {
                Write-Ok "$($rule.Name) (already exists)"
            }
        } catch {
            Write-Warn "Could not create firewall rule '$($rule.Name)': $($_.Exception.Message)"
        }
    }
} else {
    Write-Step "Skipping firewall rules (-NoFirewall)"
}

# --- 5. Addresses -------------------------------------------------------------
Write-Step "LAN addresses"
$addresses = Get-NetIPAddress -AddressFamily IPv4 -ErrorAction SilentlyContinue |
    Where-Object {
        $_.IPAddress -match "^(10\.|192\.168\.|172\.(1[6-9]|2[0-9]|3[0-1])\.)" -and
        $_.IPAddress -ne "127.0.0.1"
    } |
    Select-Object IPAddress, InterfaceAlias
if ($addresses) {
    $addresses | Format-Table -AutoSize | Out-String | Write-Host
} else {
    Write-Warn "No private IPv4 address detected."
}

# --- 6. Restart ---------------------------------------------------------------
Write-Step "Restart Seewo Manager"
$restartNow = $false
if ($Restart) {
    $restartNow = $true
} elseif (-not $NoRestart) {
    $answer = Read-Host "HugoAura loads lanBridge.js at startup. Restart Seewo Manager now? [y/N]"
    if ($answer -match "^(y|yes)$") { $restartNow = $true }
}

if ($restartNow) {
    $process = @(Get-Process -Name "SeewoServiceAssistant" -ErrorAction SilentlyContinue)
    $oldIds = @($process | ForEach-Object { $_.Id })
    $autoRestarted = @()
    if ($process.Count -gt 0) {
        Stop-Process -Name "SeewoServiceAssistant" -Force -ErrorAction SilentlyContinue
        # SeewoCoreService 通常会自动拉起新进程；先等它，避免再手工启动出第二个实例。
        for ($i = 0; $i -lt 24; $i++) {
            Start-Sleep -Milliseconds 500
            $autoRestarted = @(Get-Process -Name "SeewoServiceAssistant" -ErrorAction SilentlyContinue |
                Where-Object { $oldIds -notcontains $_.Id })
            if ($autoRestarted.Count -gt 0) { break }
        }
    }
    $exe = Get-ChildItem -Path (Split-Path -Parent $validResources[0]) -Filter "SeewoServiceAssistant.exe" -ErrorAction SilentlyContinue |
        Select-Object -First 1
    if ($autoRestarted.Count -gt 0) {
        Write-Ok "Seewo Manager auto-restarted by its service"
    } elseif (@(Get-Process -Name "SeewoServiceAssistant" -ErrorAction SilentlyContinue).Count -gt 0) {
        Write-Warn "Seewo Manager is still running; restart it manually so the new hook loads."
    } elseif ($exe) {
        Start-Process -FilePath $exe.FullName
        Write-Ok "Seewo Manager restarted"
    } else {
        Write-Warn "SeewoServiceAssistant.exe not found; please start Seewo Manager manually."
    }
} else {
    Write-Warn "Seewo Manager was not restarted. Restart it manually so the bridge can load."
}

# --- 7. Summary ---------------------------------------------------------------
Write-Host ""
Write-Host "Installation complete." -ForegroundColor Green
Write-Host ""
Write-Host "Bridge endpoint : http://<this-pc-ip>:$Port"
Write-Host "Discovery UDP   : $DiscoveryPort"
Write-Host "Token           : $($writtenConfigs[0].Token)"
Write-Host "Config file(s)  : $((($writtenConfigs | ForEach-Object { $_.Path }) -join ', '))"
Write-Host ""
Write-Host "Next steps:" -ForegroundColor Cyan
Write-Host "  1. Make sure phone and PC are on the same LAN."
Write-Host "  2. Open the Aura Unlock Android app."
Write-Host "  3. Enter the PC IP, port $Port, and the token above (or tap Scan)."
Write-Host "  4. Lock the screen, then tap Unlock."
Write-Host ""
Write-Host "Health check from another device: http://<this-pc-ip>:$Port/health"
Write-Host "Logs: <HugoAuraDir>\logs\lanBridge.log"
Write-Host ""
