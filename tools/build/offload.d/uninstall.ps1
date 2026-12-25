$ErrorActionPreference = 'Continue'
$env:WSL_UTF8 = 1

$distro = 'Fresence-Offload'
$task = 'FresenceOffload'
$dir = Join-Path $env:ProgramData 'FresenceOffload'
$createdFlag = Join-Path $dir 'created-distro'

$principal = [Security.Principal.WindowsPrincipal][Security.Principal.WindowsIdentity]::GetCurrent()
if (-not $principal.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
    Start-Process powershell -Verb RunAs -ArgumentList "-NoExit -ExecutionPolicy Bypass -File `"$PSCommandPath`""
    return
}

function Step($text) { Write-Host "== $text" -ForegroundColor Cyan }

function Clean($lines) {
    $lines | ForEach-Object { "$_" -replace "`0", '' } | ForEach-Object { $_.Trim() } | Where-Object { $_ }
}

Step 'Stopping'
Stop-ScheduledTask -TaskName "${task}Tray" -ErrorAction SilentlyContinue
Unregister-ScheduledTask -TaskName "${task}Tray" -Confirm:$false -ErrorAction SilentlyContinue
Get-CimInstance Win32_Process -Filter "Name = 'powershell.exe'" | Where-Object { $_.CommandLine -like '*FresenceOffload*tray.ps1*' } |
    ForEach-Object { Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue }
Unregister-ScheduledTask -TaskName "${task}Switch" -Confirm:$false -ErrorAction SilentlyContinue
Unregister-ScheduledTask -TaskName "${task}Repair" -Confirm:$false -ErrorAction SilentlyContinue
Unregister-ScheduledTask -TaskName $task -Confirm:$false -ErrorAction SilentlyContinue
wsl --terminate $distro 2>$null

Step 'Firewall rules'
Get-NetFirewallRule -Name $task -ErrorAction SilentlyContinue | Remove-NetFirewallRule
Remove-NetFirewallHyperVRule -Name $task -PolicyStore PersistentStore -ErrorAction SilentlyContinue

Step 'Desktop shortcut of an older setup'
Remove-Item (Join-Path ([Environment]::GetFolderPath('Desktop')) 'Fresence offload on-off.lnk') -ErrorAction SilentlyContinue

Step 'WSL settings'
$config = Join-Path $env:USERPROFILE '.wslconfig'
if ((Test-Path $config) -and (Select-String -Path $config -Pattern '# fresence offload' -Quiet)) {
    if (Test-Path "$config.bak") { Move-Item "$config.bak" $config -Force } else { Remove-Item $config }
}

Step 'Ubuntu'
$installedHere = Test-Path $createdFlag
if ($installedHere) { wsl --unregister $distro }

Step 'Files'
Remove-Item $dir -Recurse -Force -ErrorAction SilentlyContinue
$installed = @(Clean (wsl -l -q 2>$null))
$running = @(Clean (wsl -l --running -q 2>$null) | Where-Object { $installed -contains $_ })
if (-not $running) { wsl --shutdown }
if ($installedHere) {
    Write-Host "`nRemoved. Nothing of the build host is left on this PC except the WSL feature itself." -ForegroundColor Green
} else {
    Write-Host "`nRemoved the task, firewall rules, shortcut and files. No Ubuntu from this setup was found, so no distro was deleted." -ForegroundColor Yellow
}
