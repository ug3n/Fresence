$ErrorActionPreference = 'Continue'
$env:WSL_UTF8 = 1

$distro = 'Fresence-Offload'
$user = 'fresence'
$task = 'FresenceOffload'
$switchTask = 'FresenceOffloadSwitch'
$repairTask = 'FresenceOffloadRepair'
$dir = Join-Path $env:ProgramData 'FresenceOffload'
$logDir = Join-Path $env:LOCALAPPDATA 'FresenceOffload'
$log = Join-Path $logDir 'tray.log'
$refreshSeconds = 20
$readTimeoutSeconds = 60
$switchTimeoutSeconds = 90
$width = 340

Add-Type -AssemblyName System.Windows.Forms
Add-Type -AssemblyName System.Drawing
Add-Type -Namespace Fresence -Name Native -MemberDefinition @'
[System.Runtime.InteropServices.DllImport("user32.dll")] public static extern bool SetProcessDPIAware();
[System.Runtime.InteropServices.DllImport("dwmapi.dll")] public static extern int DwmSetWindowAttribute(System.IntPtr window, int attribute, ref int value, int size);
'@
[void][Fresence.Native]::SetProcessDPIAware()
[Windows.Forms.Application]::EnableVisualStyles()

function Write-Log($text) {
    try {
        New-Item -ItemType Directory -Force -Path $logDir | Out-Null
        if ((Test-Path $log) -and (Get-Item $log).Length -gt 100KB) { Remove-Item $log }
        Add-Content -Path $log -Value ('{0:s} {1}' -f (Get-Date), $text)
    } catch {}
}

# The newest tray wins: an older one still running (or a ghost of it) must not keep the icon and the old look.
Get-CimInstance Win32_Process -Filter "Name = 'powershell.exe'" |
    Where-Object { $_.ProcessId -ne $PID -and $_.CommandLine -like '*FresenceOffload*tray.ps1*' } |
    ForEach-Object { Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue }
Write-Log "start pid $PID"

# The panel text comes from stats.sh inside the distro, which tools/build/gradle on the owner's PC keeps current: only the icon and the switch live here.
# It runs in a background runspace: wsl.exe can take many seconds while the distro starts, and the tray thread must keep answering clicks.
$readState = {
    param($task, $distro, $user, $switchTask)
    $env:WSL_UTF8 = 1
    function Clean($lines) {
        $lines | ForEach-Object { "$_" -replace "`0", '' } | ForEach-Object { $_.Trim() } | Where-Object { $_ }
    }
    $switching = (Get-ScheduledTask -TaskName $switchTask -ErrorAction SilentlyContinue).State -eq 'Running'
    $lastSwitch = "$(Get-Content -Path (Join-Path $env:ProgramData 'FresenceOffload\toggle-result.txt') -Raw -ErrorAction SilentlyContinue)".Trim()
    $scheduled = Get-ScheduledTask -TaskName $task -ErrorAction SilentlyContinue
    if (-not $scheduled -or -not $scheduled.Settings.Enabled) {
        return @{ State = 'off'; Lines = @('Off'); Switching = $switching; SwitchResult = $lastSwitch }
    }
    $running = @(Clean (wsl.exe -l --running -q 2>$null)) -contains $distro
    if (-not $running) {
        return @{ State = 'idle'; Lines = @('Starting up'); Switching = $switching; SwitchResult = $lastSwitch }
    }
    if ($switching) {
        return @{ State = 'idle'; Lines = @('Starting up'); Switching = $switching; SwitchResult = $lastSwitch }
    }
    $output = @(Clean (wsl.exe -d $distro -u $user --exec bash -c 'f=$HOME/.local/share/fresence-offload/stats.sh; if [ -f $f ]; then bash $f; else echo state=idle; fi' 2>$null))
    $state = ($output | Where-Object { $_ -like 'state=*' } | Select-Object -First 1) -replace '^state=', ''
    if ($state -ne 'working') { $state = 'idle' }
    return @{ State = $state; Lines = @($output | Where-Object { $_ -notlike 'state=*' }); Switching = $switching; SwitchResult = $lastSwitch }
}

$icons = @{}
foreach ($name in 'off', 'idle', 'working') {
    $icons[$name] = New-Object Drawing.Icon (Join-Path $dir "tray-$name.ico")
}

$script:read = @{ State = 'idle'; Lines = @('Starting up'); Switching = $false }
$script:job = $null
$script:lastStart = [datetime]::MinValue
$script:readStarted = [datetime]::MinValue
$script:readFrom = [datetime]::MinValue
$script:switching = $false
$script:switchClicked = [datetime]::MinValue
$script:switchProcess = $null
$script:switchNote = ''
$script:switchDoneAt = $null
$script:hiddenAt = [datetime]::MinValue
$script:paintFailed = $false

function Get-Color($red, $green, $blue) { [Drawing.Color]::FromArgb($red, $green, $blue) }

$background = Get-Color 31 32 38
$brushText = New-Object Drawing.SolidBrush ([Drawing.Color]::White)
$brushDim = New-Object Drawing.SolidBrush (Get-Color 150 150 158)
$brushOn = New-Object Drawing.SolidBrush (Get-Color 240 240 242)
$brushOff = New-Object Drawing.SolidBrush (Get-Color 58 59 68)
$brushBusy = New-Object Drawing.SolidBrush (Get-Color 96 97 106)
$brushKnobOn = New-Object Drawing.SolidBrush $background
$brushKnobOff = New-Object Drawing.SolidBrush (Get-Color 150 150 158)
$penLine = New-Object Drawing.Pen (Get-Color 58 59 68)
$fontTitle = New-Object Drawing.Font('Segoe UI Semibold', 15, [Drawing.FontStyle]::Regular, [Drawing.GraphicsUnit]::Pixel)
$fontText = New-Object Drawing.Font('Segoe UI', 13, [Drawing.FontStyle]::Regular, [Drawing.GraphicsUnit]::Pixel)
$fontSmall = New-Object Drawing.Font('Segoe UI', 11, [Drawing.FontStyle]::Regular, [Drawing.GraphicsUnit]::Pixel)
$alignFar = New-Object Drawing.StringFormat
$alignFar.Alignment = [Drawing.StringAlignment]::Far
$switchRect = New-Object Drawing.RectangleF(($width - 72), 22, 52, 28)

$flyout = New-Object Windows.Forms.Form
$flyout.FormBorderStyle = 'None'
$flyout.ShowInTaskbar = $false
$flyout.TopMost = $true
$flyout.StartPosition = 'Manual'
$flyout.BackColor = $background
$flyout.KeyPreview = $true
$flyout.GetType().GetProperty('DoubleBuffered', [Reflection.BindingFlags]'Instance,NonPublic').SetValue($flyout, $true)
[void]$flyout.Handle
$round = 2
$border = 68 * 65536 + 59 * 256 + 58
[void][Fresence.Native]::DwmSetWindowAttribute($flyout.Handle, 33, [ref]$round, 4)
[void][Fresence.Native]::DwmSetWindowAttribute($flyout.Handle, 34, [ref]$border, 4)

function New-RoundPath([Drawing.RectangleF]$rect, [single]$radius) {
    $diameter = $radius * 2
    $path = New-Object Drawing.Drawing2D.GraphicsPath
    $path.AddArc($rect.X, $rect.Y, $diameter, $diameter, 180, 90)
    $path.AddArc($rect.Right - $diameter, $rect.Y, $diameter, $diameter, 270, 90)
    $path.AddArc($rect.Right - $diameter, $rect.Bottom - $diameter, $diameter, $diameter, 0, 90)
    $path.AddArc($rect.X, $rect.Bottom - $diameter, $diameter, $diameter, 90, 90)
    $path.CloseFigure()
    return $path
}

function Get-View {
    $read = $script:read
    $on = $read.State -ne 'off'
    $first = if ($read.Lines.Count) { $read.Lines[0] } else { 'Starting up' }
    $subtitle = if ($script:switching) { 'Switching...' } elseif ($on) { "On - $first" } else { 'Off - nothing runs on this PC' }
    $rows = @()
    if ($on) {
        foreach ($line in @($read.Lines | Select-Object -Skip 1)) {
            if ($line -match '^([^:]+): (.+)$') { $rows += , @($Matches[1], $Matches[2]) } else { $rows += , @($line, '') }
        }
    }
    $footer = if ($on) { "The owner's builds run in a separate Ubuntu on this PC." } else { "Switch on to let the owner's builds run here." }
    $footerHeight = 18
    if (-not $script:switching -and "$($read.SwitchResult)" -match ' failed (.+)$') {
        $footer = "The last switch had a problem: $($Matches[1])"
        $footer = $footer.Substring(0, [math]::Min($footer.Length, 150))
        $footerHeight = 46
    }
    if (-not $script:switching -and $script:switchNote) {
        $footer = $script:switchNote
        $footerHeight = 46
    }
    return @{ On = $on; Subtitle = $subtitle; Rows = $rows; Footer = $footer; FooterHeight = $footerHeight; Height = 78 + $rows.Count * 26 + 26 + $footerHeight }
}

function Refresh-Flyout {
    $scale = $flyout.DeviceDpi / 96.0
    $view = Get-View
    $bottom = $flyout.Bottom
    $flyout.ClientSize = New-Object Drawing.Size([int]($width * $scale), [int]($view.Height * $scale))
    if ($flyout.Visible) { $flyout.Top = $bottom - $flyout.Height }
    $flyout.Invalidate()
}

$flyout.add_Paint({
    param($sender, $e)
    try {
        $view = Get-View
        $g = $e.Graphics
        $g.SmoothingMode = 'AntiAlias'
        $g.TextRenderingHint = 'ClearTypeGridFit'
        $scale = $sender.DeviceDpi / 96.0
        $g.ScaleTransform($scale, $scale)
        $g.DrawIcon($icons[$script:read.State], (New-Object Drawing.Rectangle(20, 18, 32, 32)))
        $g.DrawString('Fresence build host', $fontTitle, $brushText, 64, 16)
        $g.DrawString($view.Subtitle, $fontSmall, $brushDim, 64, 39)

        $trackBrush = if ($script:switching) { $brushBusy } elseif ($view.On) { $brushOn } else { $brushOff }
        $knobBrush = if ($view.On -and -not $script:switching) { $brushKnobOn } else { $brushKnobOff }
        $knobX = if ($script:switching) { $switchRect.X + 16 } elseif ($view.On) { $switchRect.Right - 24 } else { $switchRect.X + 4 }
        $path = New-RoundPath $switchRect 14
        $g.FillPath($trackBrush, $path)
        $path.Dispose()
        $g.FillEllipse($knobBrush, [single]$knobX, [single]($switchRect.Y + 4), [single]20, [single]20)

        $g.DrawLine($penLine, 20, 66, $width - 20, 66)
        $y = 78
        foreach ($row in $view.Rows) {
            $box = New-Object Drawing.RectangleF(20, $y, ($width - 40), 22)
            $g.DrawString($row[0], $fontText, $brushDim, $box)
            $g.DrawString($row[1], $fontText, $brushText, $box, $alignFar)
            $y += 26
        }
        $g.DrawString($view.Footer, $fontSmall, $brushDim, (New-Object Drawing.RectangleF(20, ($y + 8), ($width - 40), $view.FooterHeight)))
    } catch {
        if (-not $script:paintFailed) { Write-Log "paint failed: $_" }
        $script:paintFailed = $true
    }
})

function Test-OnSwitch($point) {
    $scale = $flyout.DeviceDpi / 96.0
    return $switchRect.Contains([single]($point.X / $scale), [single]($point.Y / $scale))
}

function Start-Switch {
    if ($script:switching) { return }
    $script:switching = $true
    $script:switchClicked = Get-Date
    $script:switchNote = ''
    $script:switchDoneAt = $null
    Write-Log "switch clicked, tray shows $($script:read.State)"
    try {
        Start-ScheduledTask -TaskName $switchTask -ErrorAction Stop
    } catch {
        Write-Log "switch task not available, asking for admin: $_"
        $script:switchProcess = Start-Process powershell.exe -ArgumentList "-NoProfile -WindowStyle Hidden -ExecutionPolicy Bypass -File `"$dir\toggle.ps1`"" -PassThru
    }
    $flyout.Invalidate()
}

$flyout.add_MouseMove({
    param($sender, $mouse)
    $sender.Cursor = if (Test-OnSwitch $mouse.Location) { [Windows.Forms.Cursors]::Hand } else { [Windows.Forms.Cursors]::Default }
})
$flyout.add_MouseClick({
    param($sender, $mouse)
    if ($mouse.Button -eq [Windows.Forms.MouseButtons]::Left -and (Test-OnSwitch $mouse.Location)) { Start-Switch }
})
$flyout.add_KeyDown({
    param($sender, $key)
    if ($key.KeyCode -eq [Windows.Forms.Keys]::Escape) { $sender.Hide() }
})
$flyout.add_Deactivate({
    $script:hiddenAt = Get-Date
    $flyout.Hide()
})

function Show-Flyout {
    Refresh-Flyout
    $cursor = [Windows.Forms.Cursor]::Position
    $area = [Windows.Forms.Screen]::FromPoint($cursor).WorkingArea
    $margin = [int](12 * $flyout.DeviceDpi / 96.0)
    $left = [math]::Min([math]::Max($area.Left + $margin, $cursor.X - $flyout.Width / 2), $area.Right - $flyout.Width - $margin)
    $flyout.Location = New-Object Drawing.Point([int]$left, [int]($area.Bottom - $flyout.Height - $margin))
    $flyout.Show()
    $flyout.Activate()
    $script:lastStart = [datetime]::MinValue
}

$notify = New-Object Windows.Forms.NotifyIcon
$menu = New-Object Windows.Forms.ContextMenuStrip
$notify.ContextMenuStrip = $menu
$open = $menu.Items.Add('Open')
$open.add_Click({ Show-Flyout })
$repair = $menu.Items.Add('Repair')
$repair.add_Click({
    Write-Log 'repair clicked'
    try { Start-ScheduledTask -TaskName $repairTask -ErrorAction Stop } catch { Write-Log "repair task not available: $_" }
})
$quit = $menu.Items.Add('Hide this icon until next sign-in')
$quit.add_Click({
    $notify.Visible = $false
    [Windows.Forms.Application]::Exit()
})

function Update-Tray {
    $state = $script:read.State
    $status = @{ off = 'OFF'; idle = 'ON, waiting for builds'; working = 'ON, building now' }[$state]
    $notify.Icon = $icons[$state]
    $notify.Text = "Fresence build host: $status"
    if ($flyout.Visible) { Refresh-Flyout }
}

function Start-Read {
    $ps = [powershell]::Create()
    [void]$ps.AddScript($readState.ToString()).AddArgument($task).AddArgument($distro).AddArgument($user).AddArgument($switchTask)
    $script:job = @{ Ps = $ps; Handle = $ps.BeginInvoke(); Started = Get-Date }
    $script:lastStart = Get-Date
    $script:readStarted = $script:lastStart
}

function Finish-Read {
    $job = $script:job
    $script:job = $null
    try {
        $result = $job.Ps.EndInvoke($job.Handle) | Select-Object -Last 1
        if ($result -and $result.State) {
            $script:read = @{ State = "$($result.State)"; Lines = @($result.Lines); Switching = [bool]$result.Switching; SwitchResult = "$($result.SwitchResult)" }
            $script:readFrom = $job.Started
        }
        else { Write-Log 'state read returned nothing' }
    } catch {
        Write-Log "state read failed: $_"
        $script:read = @{ State = 'idle'; Lines = @('Status unavailable'); Switching = $false }
    }
    $job.Ps.Dispose()
}

function Test-SwitchFinished {
    if ($script:switchProcess) { return $script:switchProcess.HasExited }
    $text = "$(Get-Content -Path (Join-Path $dir 'toggle-result.txt') -Raw -ErrorAction SilentlyContinue)".Trim()
    return $text -match '^(\S+)' -and ([datetime]$Matches[1]).AddSeconds(1) -gt $script:switchClicked
}

function Poll {
    $now = Get-Date
    if ($script:job) {
        if ($script:job.Handle.IsCompleted) {
            Finish-Read
            Update-Tray
        } elseif (($now - $script:readStarted).TotalSeconds -gt $readTimeoutSeconds) {
            Write-Log 'state read timed out'
            [void]$script:job.Ps.BeginStop($null, $null)
            $script:job = $null
            Get-CimInstance Win32_Process -Filter "ParentProcessId = $PID AND Name = 'wsl.exe'" |
                ForEach-Object { Stop-Process -Id $_.ProcessId -Force -ErrorAction SilentlyContinue }
        }
    } elseif (($now - $script:lastStart).TotalSeconds -ge $refreshSeconds) {
        Start-Read
    }
    if ($script:switching) {
        $elapsed = ($now - $script:switchClicked).TotalSeconds
        if (-not $script:switchDoneAt -and (Test-SwitchFinished)) {
            $script:switchDoneAt = $now
            $script:lastStart = [datetime]::MinValue
        }
        if ($elapsed -gt $switchTimeoutSeconds -or ($script:switchDoneAt -and $script:readFrom -gt $script:switchDoneAt)) {
            $script:switching = $false
            $info = Get-ScheduledTaskInfo -TaskName $switchTask -ErrorAction SilentlyContinue
            Write-Log ('switch ended after {0:N0} s, finished {1}, task last run {2:s} result {3}, toggle result: {4}' -f $elapsed, [bool]$script:switchDoneAt, $info.LastRunTime, $info.LastTaskResult, $script:read.SwitchResult)
            if (-not $script:switchDoneAt) {
                $script:switchNote = if (-not $script:switchProcess -and $info -and $info.LastRunTime -lt $script:switchClicked) { 'The switch did not start' } else { 'The switch did not finish' }
                $script:switchNote += ' (task result 0x{0:X})' -f $info.LastTaskResult
            }
            $script:switchProcess = $null
            Update-Tray
            $flyout.Invalidate()
        }
    }
}

$notify.add_MouseUp({
    param($sender, $mouse)
    if ($mouse.Button -ne [Windows.Forms.MouseButtons]::Left) { return }
    if ($flyout.Visible) { $flyout.Hide() }
    elseif (((Get-Date) - $script:hiddenAt).TotalMilliseconds -gt 300) { Show-Flyout }
})

$timer = New-Object Windows.Forms.Timer
$timer.Interval = 500
$timer.add_Tick({
    try { Poll } catch { Write-Log "poll failed: $_" }
})

Update-Tray
$notify.Visible = $true
$timer.Start()
try {
    [Windows.Forms.Application]::Run()
} catch {
    Write-Log "message loop failed: $_"
}
$notify.Dispose()
$flyout.Dispose()
