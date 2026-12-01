param(
    [Parameter(Mandatory = $true)][int]$ProcessId,
    [int]$X = -1,
    [int]$Y = -1,
    [switch]$Paste,
    [switch]$Enter,
    [switch]$ForegroundOnly
)
# Drive a GUI window without a human: click at window-relative coordinates,
# paste the clipboard into the focused field and/or press Enter.
Add-Type -AssemblyName System.Windows.Forms
Add-Type @"
using System;
using System.Runtime.InteropServices;
public class Win32Input {
    [DllImport("user32.dll")] public static extern bool GetWindowRect(IntPtr hWnd, out RECT lpRect);
    [DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr hWnd);
    [DllImport("user32.dll")] public static extern bool ShowWindow(IntPtr hWnd, int nCmdShow);
    [DllImport("user32.dll")] public static extern bool SetCursorPos(int X, int Y);
    [DllImport("user32.dll")] public static extern void mouse_event(uint dwFlags, uint dx, uint dy, uint dwData, UIntPtr dwExtraInfo);
    [StructLayout(LayoutKind.Sequential)] public struct RECT { public int Left, Top, Right, Bottom; }
}
"@
$proc = Get-Process -Id $ProcessId -ErrorAction Stop
$hwnd = $proc.MainWindowHandle
if ($hwnd -eq [IntPtr]::Zero) { Write-Error "No window for $ProcessId"; exit 1 }
[Win32Input]::ShowWindow($hwnd, 9) | Out-Null
[Win32Input]::SetForegroundWindow($hwnd) | Out-Null
Start-Sleep -Milliseconds 600
if (-not $ForegroundOnly -and $X -ge 0 -and $Y -ge 0) {
    $rect = New-Object Win32Input+RECT
    [Win32Input]::GetWindowRect($hwnd, [ref]$rect) | Out-Null
    $absX = $rect.Left + $X
    $absY = $rect.Top + $Y
    [Win32Input]::SetCursorPos($absX, $absY) | Out-Null
    Start-Sleep -Milliseconds 150
    [Win32Input]::mouse_event(0x0002, 0, 0, 0, [UIntPtr]::Zero)  # MOUSEEVENTF_LEFTDOWN
    [Win32Input]::mouse_event(0x0004, 0, 0, 0, [UIntPtr]::Zero)  # MOUSEEVENTF_LEFTUP
    Start-Sleep -Milliseconds 350
}
if ($Paste) {
    [System.Windows.Forms.SendKeys]::SendWait("^v")
    Start-Sleep -Milliseconds 500
}
if ($Enter) {
    [System.Windows.Forms.SendKeys]::SendWait("{ENTER}")
    Start-Sleep -Milliseconds 500
}
Write-Output "input sent to $ProcessId (window $($hwnd))"
