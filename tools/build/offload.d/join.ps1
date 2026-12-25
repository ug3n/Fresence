param([string]$Base = '@BASE@')
$ErrorActionPreference = 'Stop'
$env:WSL_UTF8 = 1

$ubuntu = 'Ubuntu-24.04'
$distro = 'Fresence-Offload'
$user = 'fresence'
$port = 2222
$task = 'FresenceOffload'
$dir = Join-Path $env:ProgramData 'FresenceOffload'
$log = Join-Path $dir 'join.log'
$createdFlag = Join-Path $dir 'created-distro'
$hyperVCreator = '{40E0AC32-46A5-438A-A0B2-2B479E8F2E90}'
$owner = ([uri]$Base).Host
$minimumRamGb = 11
$trayTask = 'FresenceOffloadTray'
$switchTask = 'FresenceOffloadSwitch'
$repairTask = 'FresenceOffloadRepair'
$downloads = [ordered]@{
    'toggle.ps1' = '@SHA_TOGGLE@'; 'uninstall.ps1' = '@SHA_UNINSTALL@'; 'tray.ps1' = '@SHA_TRAY@'
    'tray-off.ico' = '@SHA_ICON_OFF@'; 'tray-idle.ico' = '@SHA_ICON_IDLE@'; 'tray-working.ico' = '@SHA_ICON_WORKING@'
}

$principal = [Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()
if (-not $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    if (-not $PSCommandPath) { throw 'Open PowerShell as administrator and run the command again.' }
    Start-Process powershell -Verb RunAs -ArgumentList "-NoExit -ExecutionPolicy Bypass -File `"$PSCommandPath`" -Base $Base"
    return
}

New-Item -ItemType Directory -Force -Path $dir | Out-Null
icacls $dir /inheritance:r /grant:r '*S-1-5-32-544:(OI)(CI)F' '*S-1-5-18:(OI)(CI)F' '*S-1-5-32-545:(OI)(CI)RX' | Out-Null
Start-Transcript -Path $log -Force | Out-Null

$stepTotal = 7
$stepNumber = 0
$stepClock = [Diagnostics.Stopwatch]::StartNew()

function Close-Step {
    if ($stepNumber -eq 0) { return }
    Write-Host ('  ok, {0:N0} s' -f $stepClock.Elapsed.TotalSeconds) -ForegroundColor Green
}

function Step($text) {
    Close-Step
    $script:stepNumber++
    $stepClock.Restart()
    Write-Host "`n[$stepNumber/$stepTotal] $text" -ForegroundColor Cyan
}

function Banner($text, $color) {
    $line = '-' * 60
    Write-Host "`n$line" -ForegroundColor $color
    foreach ($row in $text) { Write-Host "  $row" -ForegroundColor $color }
    Write-Host $line -ForegroundColor $color
}

# Windows PowerShell 5.1 turns redirected stderr of a native command into a terminating error under 'Stop'.
function Quiet([scriptblock]$Block) {
    $saved = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try { & $Block } finally { $ErrorActionPreference = $saved }
}

# wsl.exe writes UTF-16 to a pipe on older builds, which arrives with NUL between the letters.
function Clean($lines) {
    $lines | ForEach-Object { "$_" -replace "`0", '' } | ForEach-Object { $_.Trim() } | Where-Object { $_ }
}

function Get-Distros([switch]$Running) {
    $installed = @(Clean (Quiet { wsl -l -q 2>$null }))
    if (-not $Running) { return $installed }
    Clean (Quiet { wsl -l --running -q 2>$null }) | Where-Object { $installed -contains $_ }
}

# The script goes in as base64, so no quoting of wsl.exe's command line can break it.
function Invoke-Root([string]$Script) {
    $encoded = [Convert]::ToBase64String([Text.Encoding]::UTF8.GetBytes($Script.Replace("`r", '')))
    wsl -d $distro -u root -- bash -c "echo $encoded | base64 -d >/tmp/fresence-join.sh && bash /tmp/fresence-join.sh"
}

$Host.UI.RawUI.WindowTitle = 'Fresence build host'
Banner @('FRESENCE BUILD HOST', 'Setting this PC up takes 10-20 minutes. Keep this window open.') White

function Send-Log {
    Stop-Transcript | Out-Null
    try { Invoke-RestMethod -Method Post -Uri "$Base/log" -Body (Get-Content $log -Raw) -ContentType 'text/plain' | Out-Null } catch {}
    Start-Transcript -Path $log -Append | Out-Null
}

try {
    if ([Environment]::OSVersion.Version.Build -lt 22621) { throw 'Windows 11 22H2 or newer is required.' }
    if (-not (Get-Command New-NetFirewallHyperVRule -ErrorAction SilentlyContinue)) { throw 'This Windows build has no Hyper-V firewall. Install the latest Windows updates and run this again.' }
    $console = (Get-CimInstance Win32_ComputerSystem).UserName
    if ($console -and $console -ne "$env:USERDOMAIN\$env:USERNAME") { throw "Run this from the Windows account you use every day ($console). It was started as $env:USERDOMAIN\$env:USERNAME." }
    $ramTotalGb = (Get-CimInstance Win32_ComputerSystem).TotalPhysicalMemory / 1GB
    if ($ramTotalGb -lt $minimumRamGb) { throw ('This PC has {0:N0} GB of memory, builds need at least 12 GB.' -f $ramTotalGb) }
    # The repair task of an earlier run sees sshd down while this script restarts WSL and terminates Ubuntu mid-setup; step 6 registers it again.
    Stop-ScheduledTask -TaskName $repairTask -ErrorAction SilentlyContinue
    Disable-ScheduledTask -TaskName $repairTask -ErrorAction SilentlyContinue | Out-Null

    Step 'Installing WSL and Ubuntu'
    if ((@(Get-Distros) -contains $distro) -and -not (Test-Path $createdFlag)) {
        throw "$distro is already installed on this PC and was not set up by this script, so it is left alone. Ask the owner what to do."
    }
    if (@(Get-Distros) -notcontains $distro) {
        New-Item -ItemType File -Force -Path $createdFlag | Out-Null
        Quiet { wsl --update | Out-Null }
        wsl --install -d $ubuntu --name $distro --no-launch
    }
    wsl --update | Out-Null
    $probe = Clean (Quiet { wsl -d $distro -u root -- true 2>&1 })
    if ($LASTEXITCODE -ne 0) {
        $reason = $probe -join ' '
        if ($reason -match 'virtuali[sz]|0x80370102|BIOS') { throw "Virtualization is turned off in the BIOS. Turn it on and run this again. ($reason)" }
        Banner @('RESTART NEEDED', 'Windows has to restart to finish installing WSL.', 'After it, run join.ps1 again: the setup continues from here.', $reason) Yellow
        Send-Log
        return
    }

    Step 'Setting memory limits and networking'
    $ramGb = [math]::Floor($ramTotalGb * 0.6)
    $cpus = [math]::Max(2, [int]((Get-CimInstance Win32_ComputerSystem).NumberOfLogicalProcessors * 0.75))
    $config = Join-Path $env:USERPROFILE '.wslconfig'
    if ((Test-Path $config) -and -not (Select-String -Path $config -Pattern '# fresence offload' -Quiet)) {
        Copy-Item $config "$config.bak" -Force
    }
    Set-Content $config @"
# fresence offload
[wsl2]
memory=${ramGb}GB
processors=$cpus
networkingMode=mirrored
vmIdleTimeout=-1
"@
    Invoke-Root @'
printf '[boot]\nsystemd=true\n[automount]\nenabled=false\n[interop]\nenabled=false\nappendWindowsPath=false\n' >/etc/wsl.conf
'@
    $others = @(Get-Distros -Running | Where-Object { $_ -ne $distro })
    if ($others) {
        Write-Host "These WSL distros are running and the new settings stop them: $($others -join ', ')." -ForegroundColor Yellow
        Read-Host 'Save your work there, then press Enter (close this window to cancel)' | Out-Null
    }
    wsl --shutdown

    Step 'Opening the firewall for the owner''s PC only'
    Get-NetFirewallRule -Name $task -ErrorAction SilentlyContinue | Remove-NetFirewallRule
    New-NetFirewallRule -Name $task -DisplayName 'Fresence offload' -Direction Inbound -Protocol TCP -LocalPort $port -RemoteAddress $owner -Action Allow | Out-Null
    # Without the store name Remove-NetFirewallHyperVRule failed with access denied on Windows 11 build 26100, and a matching rule stays in any case.
    $hyperVRule = Get-NetFirewallHyperVRule -Name $task -PolicyStore PersistentStore -ErrorAction SilentlyContinue
    $hyperVRuleMatches = $hyperVRule -and "$($hyperVRule.LocalPorts)" -eq "$port" -and "$($hyperVRule.RemoteAddresses)" -eq $owner
    if ($hyperVRule -and -not $hyperVRuleMatches) { Remove-NetFirewallHyperVRule -Name $task -PolicyStore PersistentStore }
    if (-not $hyperVRuleMatches) {
        New-NetFirewallHyperVRule -Name $task -DisplayName 'Fresence offload' -Direction Inbound -VMCreatorId $hyperVCreator -Protocol TCP -LocalPorts $port -RemoteAddresses $owner -Action Allow | Out-Null
    } elseif ("$($hyperVRule.Enabled)" -ne 'True') {
        Enable-NetFirewallHyperVRule -Name $task -PolicyStore PersistentStore
    }

    Step 'Setting up the build user (the longest step)'
    $setup = @'
set -euo pipefail
trap 'echo "setup failed at line $LINENO: $BASH_COMMAND" >&2' ERR
cd "$(mktemp -d)"
echo {HOST_SETUP} | base64 -d >host-setup.sh
echo {KEY} | base64 -d >key.pub
echo {STATS} | base64 -d >stats.sh
printf '%s  host-setup.sh\n%s  key.pub\n%s  stats.sh\n' @SHA_HOST_SETUP@ @SHA_KEY@ @SHA_STATS@ | sha256sum -c - >&2
bash host-setup.sh {USER} {PORT} "file://$PWD/key.pub"
su - {USER} -c 'mkdir -p ~/.local/share/fresence-offload'
install -o {USER} -g {USER} -m 755 stats.sh /home/{USER}/.local/share/fresence-offload/stats.sh
'@
    # Downloaded here and handed over, not fetched by curl in Ubuntu: right after wsl --shutdown that curl was reset by the peer (join.log of 2026-11-13).
    $staged = @{}
    foreach ($item in @(@('host-setup.sh', '@SHA_HOST_SETUP@'), @('key.pub', '@SHA_KEY@'), @('stats.sh', '@SHA_STATS@'))) {
        $path = Join-Path $dir $item[0]
        Invoke-WebRequest -UseBasicParsing "$Base/$($item[0])" -OutFile $path
        if ((Get-FileHash -Algorithm SHA256 $path).Hash -ne $item[1]) {
            Remove-Item $path
            throw "$($item[0]) does not match the hash inside join.ps1. Stop here and tell the owner."
        }
        $staged[$item[0]] = [Convert]::ToBase64String([IO.File]::ReadAllBytes($path))
    }
    Write-Host '  Downloads about 500 MB inside Ubuntu, up to 20 minutes. The lines below are progress; do not press Ctrl+C.' -ForegroundColor Yellow
    $hostKey = Invoke-Root $setup.Replace('{HOST_SETUP}', $staged['host-setup.sh']).Replace('{KEY}', $staged['key.pub']).Replace('{STATS}', $staged['stats.sh']).Replace('{USER}', $user).Replace('{PORT}', "$port") | Select-Object -Last 1
    if ($LASTEXITCODE -ne 0 -or $hostKey -notmatch '^ssh-ed25519 ') {
        Quiet { wsl -d $distro -u root -- bash -c "journalctl -u ssh -u ssh.socket -n 20 --no-pager" } | ForEach-Object { Write-Host $_ }
        if ($LASTEXITCODE -eq 0 -and -not $hostKey) { throw 'Host setup stopped before it finished: Ubuntu was stopped or the window was closed. Run join.ps1 again, the longest step takes up to 20 minutes.' }
        throw "Host setup failed (exit code $LASTEXITCODE, last output: $hostKey)."
    }

    Step 'Keeping Ubuntu running after logon'
    foreach ($name in $downloads.Keys) {
        $path = Join-Path $dir $name
        Invoke-WebRequest -UseBasicParsing "$Base/$name" -OutFile $path
        if ((Get-FileHash -Algorithm SHA256 $path).Hash -ne $downloads[$name]) {
            Remove-Item $path
            throw "$name does not match the hash inside join.ps1. Stop here and tell the owner."
        }
    }
    Unregister-ScheduledTask -TaskName $task -Confirm:$false -ErrorAction SilentlyContinue
    $action = New-ScheduledTaskAction -Execute 'conhost.exe' -Argument "--headless wsl.exe -d $distro -u root --exec /bin/sleep infinity"
    $trigger = New-ScheduledTaskTrigger -AtLogOn -User $env:USERNAME
    $settings = New-ScheduledTaskSettingsSet -ExecutionTimeLimit ([TimeSpan]::Zero) -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries
    Register-ScheduledTask -TaskName $task -Action $action -Trigger $trigger -Settings $settings -User $env:USERNAME -RunLevel Limited | Out-Null
    Start-ScheduledTask -TaskName $task
    powercfg /change standby-timeout-ac 0
    powercfg /change hibernate-timeout-ac 0

    Step 'Adding the tray icon'
    Remove-Item (Join-Path ([Environment]::GetFolderPath('Desktop')) 'Fresence offload on-off.lnk') -ErrorAction SilentlyContinue
    Stop-ScheduledTask -TaskName $trayTask -ErrorAction SilentlyContinue
    # An older tray keeps running after its task stops and would keep showing the old icons.
    Get-CimInstance Win32_Process -Filter "Name = 'powershell.exe'" | Where-Object { $_.CommandLine -like '*FresenceOffload*tray.ps1*' } |
        ForEach-Object { Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue }
    Unregister-ScheduledTask -TaskName $trayTask -Confirm:$false -ErrorAction SilentlyContinue
    $trayAction = New-ScheduledTaskAction -Execute 'conhost.exe' -Argument "--headless powershell.exe -NoProfile -ExecutionPolicy Bypass -File `"$(Join-Path $dir 'tray.ps1')`""
    Register-ScheduledTask -TaskName $trayTask -Action $trayAction -Trigger $trigger -Settings $settings -User $env:USERNAME -RunLevel Limited | Out-Null
    Start-ScheduledTask -TaskName $trayTask
    # The tray starts this task for the switch: toggle.ps1 gets admin rights with no prompt, and only administrators can edit that file.
    Unregister-ScheduledTask -TaskName $switchTask -Confirm:$false -ErrorAction SilentlyContinue
    $switchAction = New-ScheduledTaskAction -Execute 'conhost.exe' -Argument "--headless powershell.exe -NoProfile -ExecutionPolicy Bypass -File `"$(Join-Path $dir 'toggle.ps1')`""
    $switchPrincipal = New-ScheduledTaskPrincipal -UserId "$env:USERDOMAIN\$env:USERNAME" -LogonType Interactive -RunLevel Highest
    Register-ScheduledTask -TaskName $switchTask -Action $switchAction -Principal $switchPrincipal -Settings $settings | Out-Null
    # The same file in repair mode: at logon, every 10 minutes and from the tray, it fixes a dead sshd or distro while the switch is on.
    Unregister-ScheduledTask -TaskName $repairTask -Confirm:$false -ErrorAction SilentlyContinue
    $repairAction = New-ScheduledTaskAction -Execute 'conhost.exe' -Argument "--headless powershell.exe -NoProfile -ExecutionPolicy Bypass -File `"$(Join-Path $dir 'toggle.ps1')`" -Repair"
    $repairTriggers = @($trigger, (New-ScheduledTaskTrigger -Once -At (Get-Date) -RepetitionInterval (New-TimeSpan -Minutes 10)))
    $repairSettings = New-ScheduledTaskSettingsSet -ExecutionTimeLimit (New-TimeSpan -Minutes 10) -MultipleInstances IgnoreNew -AllowStartIfOnBatteries -DontStopIfGoingOnBatteries
    Register-ScheduledTask -TaskName $repairTask -Action $repairAction -Trigger $repairTriggers -Principal $switchPrincipal -Settings $repairSettings | Out-Null

    Step 'Registering this PC with the owner'
    Send-Log
    Get-Content $log -Raw | wsl -d $distro -u $user -- tee /home/$user/join.log | Out-Null
    $body = @{ name = $env:COMPUTERNAME; user = $user; port = $port; hostKey = $hostKey } | ConvertTo-Json
    try {
        Invoke-RestMethod -Method Post -Uri "$Base/register" -Body $body -ContentType 'application/json' | Out-Null
    } catch {
        if ($_.Exception.Response -and [int]$_.Exception.Response.StatusCode -eq 403) {
            throw 'The board refused this link. Everything on this PC is installed. If the owner already sees this PC on his board you are done; otherwise send him the log and run join.ps1 again when he says, it goes faster.'
        }
        throw
    }
    Close-Step
    Banner @('DONE', 'This PC is set up. The owner sees it on his board now.', 'You can close this window.', '', 'Switch it off and on: the Fresence build host icon next to the clock (it may sit under the ^ arrow).', "Remove everything: right-click $(Join-Path $dir 'uninstall.ps1'), Run with PowerShell.") Green
} catch {
    Banner @('FAILED', "$_", '', "The log was sent to the owner. If he asks, it is also in $log") Red
    $repairLog = Join-Path $dir 'repair.log'
    if (Test-Path $repairLog) { Write-Host 'repair.log:'; Get-Content $repairLog -Tail 30 | ForEach-Object { Write-Host $_ } }
    Send-Log
    throw
}
