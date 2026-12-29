# SPDX-License-Identifier: AGPL-3.0-or-later
# Starts the built CipCit window on Windows in software rendering and
# photographs it: the start screen, the editor on a project, and both again in
# the phone layout. Fails when --smoke fails, a window does not appear, the
# picture is blank, or the process dies.
#
#   cipcit_windows_shot.ps1 -App out-win\cipcit.exe -Project out\demo -Out shots
param(
    [Parameter(Mandatory)] [string] $App,
    [Parameter(Mandatory)] [string] $Project,
    [Parameter(Mandatory)] [string] $Out
)
$ErrorActionPreference = 'Stop'
$App = (Resolve-Path $App).Path
$Project = (Resolve-Path $Project).Path
New-Item -ItemType Directory -Force $Out | Out-Null
$Out = (Resolve-Path $Out).Path

Add-Type -AssemblyName System.Drawing, System.Windows.Forms
Add-Type @'
using System;
using System.Runtime.InteropServices;
public static class Win {
    [StructLayout(LayoutKind.Sequential)] public struct Rect { public int Left, Top, Right, Bottom; }
    [DllImport("user32.dll")] public static extern bool GetWindowRect(IntPtr h, out Rect r);
    [DllImport("user32.dll")] public static extern bool ShowWindow(IntPtr h, int cmd);
    [DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr h);
    [DllImport("user32.dll")] public static extern bool PrintWindow(IntPtr h, IntPtr dc, uint flags);
}
'@

$env:CIPCIT_GPU = 'software'
$env:CONCAT_GPU = 'software'
$rows = [System.Collections.Generic.List[object]]::new()

function Add-Check([string] $name, [bool] $passed, [string] $detail) {
    $rows.Add([pscustomobject]@{ Passed = $passed; Name = $name; Detail = ($detail -replace '\s+', ' ' -replace '\|', '/') })
    if ($passed) { Write-Host "ok    $name $detail" }
    else { Write-Host "::error::CipCit on Windows: ${name}: $detail" }
}

function Get-ColourCount([System.Drawing.Bitmap] $image) {
    $seen = [System.Collections.Generic.HashSet[int]]::new()
    for ($x = 0; $x -lt $image.Width; $x += [Math]::Max(1, [int]($image.Width / 160))) {
        for ($y = 0; $y -lt $image.Height; $y += [Math]::Max(1, [int]($image.Height / 100))) {
            [void] $seen.Add($image.GetPixel($x, $y).ToArgb())
        }
    }
    $seen.Count
}

# The window's own picture; the screen under it where that comes back blank.
function Save-Window([IntPtr] $handle, [string] $path) {
    $rect = New-Object Win+Rect
    [void] [Win]::GetWindowRect($handle, [ref] $rect)
    $width = $rect.Right - $rect.Left
    $height = $rect.Bottom - $rect.Top
    if ($width -lt 100 -or $height -lt 100) { throw "the window is ${width}x${height}" }
    $image = New-Object System.Drawing.Bitmap $width, $height
    $graphics = [System.Drawing.Graphics]::FromImage($image)
    $dc = $graphics.GetHdc()
    [void] [Win]::PrintWindow($handle, $dc, 2)
    $graphics.ReleaseHdc($dc)
    $colours = Get-ColourCount $image
    $how = 'PrintWindow'
    if ($colours -le 20) {
        $graphics.CopyFromScreen($rect.Left, $rect.Top, 0, 0, $image.Size)
        $colours = Get-ColourCount $image
        $how = 'screen copy'
    }
    $image.Save($path, [System.Drawing.Imaging.ImageFormat]::Png)
    $graphics.Dispose()
    $image.Dispose()
    [pscustomobject]@{ Colours = $colours; Detail = "${width}x${height}, $colours colours, $how" }
}

function Test-Window([string] $name, [string[]] $arguments, [bool] $phone) {
    if ($phone) { $env:CIPCIT_PHONE = '1'; $env:CONCAT_PHONE = '1' }
    else { Remove-Item Env:CIPCIT_PHONE, Env:CONCAT_PHONE -ErrorAction SilentlyContinue }
    $start = @{ FilePath = $App; PassThru = $true
        RedirectStandardOutput = "$Out\$name.out.log"; RedirectStandardError = "$Out\$name.err.log" }
    if ($arguments) { $start.ArgumentList = $arguments }
    $process = Start-Process @start
    try {
        $deadline = (Get-Date).AddSeconds(90)
        do {
            Start-Sleep -Seconds 1
            $process.Refresh()
            if ($process.HasExited) { throw "the app exited with $($process.ExitCode) before showing a window" }
        } until ($process.MainWindowHandle -ne [IntPtr]::Zero -or (Get-Date) -gt $deadline)
        if ($process.MainWindowHandle -eq [IntPtr]::Zero) { throw 'no window within 90 s' }
        if (-not $phone) { [void] [Win]::ShowWindow($process.MainWindowHandle, 3) }
        [void] [Win]::SetForegroundWindow($process.MainWindowHandle)
        Start-Sleep -Seconds 20
        $process.Refresh()
        if ($process.HasExited) { throw "the app died with $($process.ExitCode)" }
        $shot = Save-Window $process.MainWindowHandle "$Out\$name.png"
        Add-Check "$name is drawn" ($shot.Colours -gt 20) $shot.Detail
    }
    catch {
        Add-Check "$name is drawn" $false "$_"
    }
    finally {
        if (-not $process.HasExited) { Stop-Process -Id $process.Id -Force; $process.WaitForExit(30000) | Out-Null }
    }
    $panic = Select-String -Path "$Out\$name.out.log", "$Out\$name.err.log" -Pattern 'panicked at' | Select-Object -First 1
    Add-Check "${name}: no panic in the log" (-not $panic) "$($panic.Line)"
}

try { Set-DisplayResolution -Width 1920 -Height 1080 -Force | Out-Null }
catch { Write-Host "::warning::could not set the display to 1920x1080: $_" }

$smoke = Start-Process -FilePath $App -ArgumentList '--smoke' -PassThru `
    -RedirectStandardOutput "$Out\smoke.out.log" -RedirectStandardError "$Out\smoke.err.log"
$null = $smoke.Handle  # kept open, or ExitCode reads as empty later
if ($smoke.WaitForExit(300000)) {
    Add-Check 'cipcit --smoke' ($smoke.ExitCode -eq 0) "exit $($smoke.ExitCode)"
}
else {
    Stop-Process -Id $smoke.Id -Force
    Add-Check 'cipcit --smoke' $false 'still running after 300 s'
}

Test-Window 'start-screen' @() $false
Test-Window 'editor' @('--project', "`"$Project`"") $false
Test-Window 'phone-start-screen' @() $true
Test-Window 'phone-editor' @('--project', "`"$Project`"") $true

$failed = @($rows | Where-Object { -not $_.Passed }).Count
$summary = @('### CipCit on Windows (software rendering)', '', "$($rows.Count - $failed) passed, $failed failed", '',
    '| result | check | detail |', '| --- | --- | --- |')
foreach ($row in $rows) {
    $result = if ($row.Passed) { 'pass' } else { '**FAIL**' }
    $summary += "| $result | $($row.Name) | $($row.Detail) |"
}
if ($env:GITHUB_STEP_SUMMARY) { $summary -join "`n" | Out-File -FilePath $env:GITHUB_STEP_SUMMARY -Append -Encoding utf8 }
if ($failed -gt 0) { exit 1 }
exit 0
