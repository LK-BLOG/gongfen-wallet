param(
    [int]$Port = 8788,
    [string]$ListenAddress = '0.0.0.0',
    [string]$StateDirectory = (Join-Path $env:USERPROFILE 'gongfen-local-state'),
    [string]$WranglerLauncher = ''
)
$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
# Ignore machine-specific runtime overrides; use Wrangler's bundled runtime.
Remove-Item Env:MINIFLARE_WORKERD_PATH -ErrorAction SilentlyContinue
if (!$WranglerLauncher) {
    $localConfig = Join-Path $PSScriptRoot 'local-server.json'
    if (Test-Path -LiteralPath $localConfig) {
        $WranglerLauncher = (Get-Content -Raw -LiteralPath $localConfig | ConvertFrom-Json).wranglerLauncher
    }
}
$launcher = if ($WranglerLauncher) { $WranglerLauncher } else { Join-Path $PSScriptRoot 'node_modules/wrangler/bin/wrangler.js' }
if (!(Test-Path -LiteralPath $launcher)) {
    throw 'Run npm ci in the worker directory first.'
}
node $launcher dev --local --ip $ListenAddress --port $Port --compatibility-date 2026-09-23 --persist-to $StateDirectory
exit $LASTEXITCODE
