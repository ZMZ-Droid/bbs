$ErrorActionPreference = "Stop"
$port = 8765
$dir = Split-Path -Parent $MyInvocation.MyCommand.Path

# 极速获取本机真实局域网 Wi-Fi IPv4（自动排除 127.x / 169.254.x / 198.18.x 虚拟代理网卡）
$allIps = @([System.Net.Dns]::GetHostAddresses([System.Net.Dns]::GetHostName()) |
    Where-Object { $_.AddressFamily -eq [System.Net.Sockets.AddressFamily]::InterNetwork } |
    ForEach-Object { $_.IPAddressToString })
$lanIp = ($allIps | Where-Object { $_ -match "^(192.168.|10.|172.(1[6-9]|2[0-9]|3[0-1]).)" } | Select-Object -First 1)
if (-not $lanIp) {
    $lanIp = ($allIps | Where-Object { $_ -notlike "127.*" -and $_ -notlike "169.254.*" -and $_ -notlike "198.18.*" } | Select-Object -First 1)
}
if (-not $lanIp) { $lanIp = "127.0.0.1" }

$iconBytes = [System.IO.File]::ReadAllBytes((Join-Path $dir "icon-180.png"))
$iconB64 = [Convert]::ToBase64String($iconBytes)

$appUrl = "http://${lanIp}:${port}/index.html"
$profileUrl = "http://${lanIp}:${port}/bbs.mobileconfig"

# 使用 TcpListener 绑定 0.0.0.0:8765，无需管理员权限即可支持同 Wi-Fi 手机访问！
$listener = [System.Net.Sockets.TcpListener]::new([System.Net.IPAddress]::Any, $port)
$listener.Start()

Write-Host "==========================================================" -ForegroundColor Cyan
Write-Host "  bbs iOS 版安装服务已启动（无需管理员权限，同 Wi-Fi 可直连）" -ForegroundColor Green
Write-Host "==========================================================" -ForegroundColor Cyan
Write-Host ""
Write-Host "  [方式 1 - 推荐] 用 iPhone Safari 打开下方地址，点 分享 -> 添加到主屏幕：" -ForegroundColor White
Write-Host "    $appUrl" -ForegroundColor Yellow
Write-Host ""
Write-Host "  [方式 2 - 描述文件直装] 用 iPhone Safari 打开下方地址安装桌面图标：" -ForegroundColor White
Write-Host "    $profileUrl" -ForegroundColor Yellow
Write-Host "  （下载后进入 iPhone 设置 -> 通用 -> VPN与设备管理 -> 安装 bbs）" -ForegroundColor Gray
Write-Host ""
Write-Host "  [长期脱离电脑使用] 将本文件夹 bbs_iOS版 拖入 https://app.netlify.com/drop" -ForegroundColor Cyan
Write-Host "  获取永久 https:// 网址后，在 Safari 点【添加到主屏幕】即可永久离线全屏使用！" -ForegroundColor Cyan
Write-Host ""
Write-Host "按 Ctrl+C 可关闭服务..." -ForegroundColor DarkGray

try {
    while ($true) {
        $client = $listener.AcceptTcpClient()
        try {
            $stream = $client.GetStream()
            $stream.ReadTimeout = 3000
            $reader = New-Object System.IO.StreamReader($stream, [System.Text.Encoding]::ASCII, $false, 1024, $true)
            $reqLine = $reader.ReadLine()
            if (-not $reqLine) { $client.Close(); continue }
            while ($true) {
                $hLine = $reader.ReadLine()
                if ([string]::IsNullOrEmpty($hLine)) { break }
            }

            $parts = $reqLine.Split(" ")
            $rawTarget = if ($parts.Length -ge 2) { $parts[1] } else { "/" }
            $reqPath = ($rawTarget.Split("?")[0]).TrimStart("/")
            if ([string]::IsNullOrEmpty($reqPath)) { $reqPath = "index.html" }

            $statusLine = "HTTP/1.1 200 OK"
            $contentType = "application/octet-stream"
            $extraHeaders = ""
            [byte[]]$bodyBytes = @()

            if ($reqPath -eq "bbs.mobileconfig") {
                $plist = @"
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
    <key>PayloadContent</key>
    <array>
        <dict>
            <key>FullScreen</key>
            <true/>
            <key>Icon</key>
            <data>$iconB64</data>
            <key>IgnoreManifestScope</key>
            <true/>
            <key>IsRemovable</key>
            <true/>
            <key>Label</key>
            <string>bbs</string>
            <key>PayloadDescription</key>
            <string>安装 bbs 全平台团购与外卖比价主屏幕应用</string>
            <key>PayloadDisplayName</key>
            <string>bbs</string>
            <key>PayloadIdentifier</key>
            <string>com.dealhunter.bbs.webclip</string>
            <key>PayloadType</key>
            <string>com.apple.webclip.managed</string>
            <key>PayloadUUID</key>
            <string>B5B51001-2026-4888-9999-000000000001</string>
            <key>PayloadVersion</key>
            <integer>1</integer>
            <key>Precomposed</key>
            <true/>
            <key>URL</key>
            <string>$appUrl</string>
        </dict>
    </array>
    <key>PayloadDescription</key>
    <string>bbs iOS 主屏幕全屏安装包（美团/大众点评/抖省省/京东/淘宝外卖全平台比价）</string>
    <key>PayloadDisplayName</key>
    <string>bbs</string>
    <key>PayloadIdentifier</key>
    <string>com.dealhunter.bbs.profile</string>
    <key>PayloadOrganization</key>
    <string>bbs</string>
    <key>PayloadRemovalDisallowed</key>
    <false/>
    <key>PayloadType</key>
    <string>Configuration</string>
    <key>PayloadUUID</key>
    <string>B5B51000-2026-4888-9999-000000000000</string>
    <key>PayloadVersion</key>
    <integer>1</integer>
</dict>
</plist>
"@
                $bodyBytes = [System.Text.Encoding]::UTF8.GetBytes($plist)
                $contentType = "application/x-apple-aspen-config"
                $extraHeaders = "Content-Disposition: attachment; filename=`"bbs.mobileconfig`"`r`n"
            } else {
                $safeName = [System.IO.Path]::GetFileName($reqPath)
                $filePath = Join-Path $dir $safeName
                if (Test-Path $filePath -PathType Leaf) {
                    $bodyBytes = [System.IO.File]::ReadAllBytes($filePath)
                    if ($safeName.EndsWith(".html")) { $contentType = "text/html; charset=utf-8" }
                    elseif ($safeName.EndsWith(".json")) { $contentType = "application/manifest+json; charset=utf-8" }
                    elseif ($safeName.EndsWith(".js")) { $contentType = "application/javascript; charset=utf-8" }
                    elseif ($safeName.EndsWith(".png")) { $contentType = "image/png" }
                } else {
                    $statusLine = "HTTP/1.1 404 Not Found"
                    $contentType = "text/plain; charset=utf-8"
                    $bodyBytes = [System.Text.Encoding]::UTF8.GetBytes("Not Found")
                }
            }

            $headerStr = "$statusLine`r`nContent-Type: $contentType`r`nContent-Length: $($bodyBytes.Length)`r`n${extraHeaders}Connection: close`r`n`r`n"
            $headerBytes = [System.Text.Encoding]::ASCII.GetBytes($headerStr)
            $stream.Write($headerBytes, 0, $headerBytes.Length)
            if ($bodyBytes.Length -gt 0) {
                $stream.Write($bodyBytes, 0, $bodyBytes.Length)
            }
            $stream.Flush()
        } catch {}
        finally {
            $client.Close()
        }
    }
} finally {
    $listener.Stop()
}
