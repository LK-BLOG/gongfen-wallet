param([int]$Port = 8788, [string]$ProxyUrl = '')
$ErrorActionPreference = 'Stop'

# Use an explicit proxy or an enabled Windows proxy; keep existing environment settings.
if (!$ProxyUrl -and !$env:http_proxy -and !$env:HTTP_PROXY) {
    $settings = Get-ItemProperty 'HKCU:\Software\Microsoft\Windows\CurrentVersion\Internet Settings'
    if ($settings.ProxyEnable -eq 1 -and $settings.ProxyServer -and $settings.ProxyServer -notmatch '[=;]') {
        $ProxyUrl = $settings.ProxyServer
        if ($ProxyUrl -notmatch '^https?://') { $ProxyUrl = 'http://' + $ProxyUrl }
    }
}
if ($ProxyUrl) {
    $env:http_proxy = $ProxyUrl
    $env:https_proxy = $ProxyUrl
}

$ngrok = (Get-Command ngrok -ErrorAction Stop).Source
& $ngrok http $Port --log=stdout
