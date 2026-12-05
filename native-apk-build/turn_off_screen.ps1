Add-Type -TypeDefinition @"
using System;
using System.Runtime.InteropServices;
public class DisplayControl {
    [DllImport("user32.dll")]
    public static extern int SendMessage(int hWnd, int hMsg, int wParam, int lParam);
}
"@
[DisplayControl]::SendMessage(0xFFFF, 0x0112, 0xF170, 2) | Out-Null
Write-Host "Screen turned off."
