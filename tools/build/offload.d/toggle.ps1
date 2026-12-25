param([switch]$Repair)
$ErrorActionPreference = 'Stop'
$env:WSL_UTF8 = 1
$distro = 'Fresence-Offload'
$task = 'FresenceOffload'
$port = 2222

$principal = [Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()
if (-not $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    $repairArgument = if ($Repair) { ' -Repair' } else { '' }
    Start-Process powershell -Verb RunAs -WindowStyle Hidden -ArgumentList "-NoProfile -WindowStyle Hidden -ExecutionPolicy Bypass -File `"$PSCommandPath`"$repairArgument" -Wait
    return
}

function Quiet([scriptblock]$Block) {
    $saved = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try { & $Block } finally { $ErrorActionPreference = $saved }
}

function Clean($lines) {
    $lines | ForEach-Object { "$_" -replace "`0", '' } | ForEach-Object { $_.Trim() } | Where-Object { $_ }
}

function Get-RunningDistros {
    $installed = @(Clean (Quiet { wsl -l -q 2>$null }))
    Clean (Quiet { wsl -l --running -q 2>$null }) | Where-Object { $installed -contains $_ }
}

$dir = Join-Path $env:ProgramData 'FresenceOffload'
$failures = @()

# A failed step is recorded and the next one still runs, so one firewall error does not leave the host half switched; the tray shows toggle-result.txt.
function Step([string]$name, [scriptblock]$Block) {
    try { & $Block } catch {
        Write-Host "$name failed: $_"
        $script:failures += "${name}: $($_.Exception.Message)"
    }
}

function Test-Ssh {
    $client = New-Object Net.Sockets.TcpClient
    try {
        if (-not $client.ConnectAsync('127.0.0.1', $port).Wait(3000)) { return $false }
        $stream = $client.GetStream()
        $stream.ReadTimeout = 3000
        $banner = (New-Object IO.StreamReader($stream)).ReadLine()
        $keys = Quiet { wsl -d $distro -u root --exec ssh-keyscan -T 3 -p $port 127.0.0.1 2>$null }
        return "$banner" -like 'SSH-2.0-*' -and "$keys" -like '*ssh-ed25519*'
    } catch { return $false } finally { $client.Dispose() }
}

function Wait-Ssh([int]$Seconds) {
    for ($waited = 0; $waited -lt $Seconds; $waited += 3) {
        if (Test-Ssh) { return $true }
        Start-Sleep -Seconds 3
    }
    return $false
}

# Runs from the FresenceOffloadRepair task at logon, every 10 minutes and from the tray. It does nothing while the switch is off or sshd answers; otherwise it
# fixes what a broken PC may need (firewall rules, the distro, sshd) and leaves the outcome in repair-result.txt and the steps in repair.log.
if ($Repair) {
    $repairLog = Join-Path $dir 'repair.log'
    function Write-RepairLog([string]$text) {
        if ((Test-Path $repairLog) -and (Get-Item $repairLog).Length -gt 100KB) { Remove-Item $repairLog }
        Add-Content -Path $repairLog -Value ('{0:s} {1}' -f (Get-Date), $text)
    }
    $outcome = 'healthy'
    $scheduled = Get-ScheduledTask -TaskName $task -ErrorAction SilentlyContinue
    if (-not $scheduled -or -not $scheduled.Settings.Enabled) {
        $outcome = 'off'
    } elseif ((Get-ScheduledTask -TaskName "${task}Switch" -ErrorAction SilentlyContinue).State -eq 'Running') {
        $outcome = 'switching'
    } elseif (-not (Test-Ssh)) {
        Write-RepairLog 'sshd does not answer, repairing'
        Quiet { wsl -d $distro -u root --exec journalctl -u ssh -u ssh.socket -n 30 --no-pager 2>&1 } | ForEach-Object { Write-RepairLog "journal: $_" }
        Step 'Windows firewall' { Get-NetFirewallRule -Name $task | Enable-NetFirewallRule }
        Step 'Hyper-V firewall' { Enable-NetFirewallHyperVRule -Name $task -PolicyStore PersistentStore }
        Step 'logon task' { if ((Get-ScheduledTask -TaskName $task).State -ne 'Running') { Start-ScheduledTask -TaskName $task } }
        Step 'restart sshd' { wsl -d $distro -u root --exec systemctl restart ssh }
        if (-not (Wait-Ssh 30)) {
            Write-RepairLog 'sshd still does not answer, restarting Ubuntu'
            Step 'restart Ubuntu' { wsl --terminate $distro; Start-ScheduledTask -TaskName $task }
            Step 'start sshd' { wsl -d $distro -u root --exec systemctl start ssh }
        }
        $outcome = if (Wait-Ssh 60) { 'fixed' } else { 'failed sshd does not answer' }
        if ($failures) { $outcome += ' (' + ($failures -join '; ') + ')' }
        Write-RepairLog $outcome
        # diag.sh on the owner's PC reads this copy, so what was wrong survives once ssh works again.
        Quiet { Get-Content -Path $repairLog -Raw | wsl -d $distro -u fresence --exec bash -c 'cat >"$HOME/repair.log"' }
    }
    Set-Content -Path (Join-Path $dir 'repair-result.txt') -Value ('{0:s} {1}' -f (Get-Date), $outcome)
    return
}

Start-Transcript -Path (Join-Path $dir 'toggle.log') -Force | Out-Null
try {
    Step 'read logon task' { $script:enable = -not (Get-ScheduledTask -TaskName $task).Settings.Enabled }
    if ($failures) {
        Write-Host 'cannot tell the direction, nothing changed'
    } elseif ($enable) {
        Step 'Windows firewall' { Get-NetFirewallRule -Name $task | Enable-NetFirewallRule }
        Step 'Hyper-V firewall' { Enable-NetFirewallHyperVRule -Name $task -PolicyStore PersistentStore }
        Step 'logon task' { Enable-ScheduledTask -TaskName $task | Out-Null }
        Step 'start Ubuntu' { Start-ScheduledTask -TaskName $task }
    } else {
        Step 'stop Ubuntu task' {
            Stop-ScheduledTask -TaskName $task -ErrorAction SilentlyContinue
            for ($waited = 0; (Get-ScheduledTask -TaskName $task).State -eq 'Running'; $waited++) {
                if ($waited -ge 20) { throw 'the task is still running after 10 s' }
                Start-Sleep -Milliseconds 500
            }
        }
        Step 'logon task' { Disable-ScheduledTask -TaskName $task | Out-Null }
        Step 'stop Ubuntu' { wsl --terminate $distro }
        Step 'shut WSL down' { if (-not @(Get-RunningDistros)) { wsl --shutdown } }
        Step 'Windows firewall' { Get-NetFirewallRule -Name $task | Disable-NetFirewallRule }
        Step 'Hyper-V firewall' { Disable-NetFirewallHyperVRule -Name $task -PolicyStore PersistentStore }
    }
} finally {
    $outcome = if ($failures) { 'failed ' + ($failures -join '; ') } else { 'ok' }
    Set-Content -Path (Join-Path $dir 'toggle-result.txt') -Value ('{0:s} {1}' -f (Get-Date), $outcome)
    Stop-Transcript | Out-Null
}
