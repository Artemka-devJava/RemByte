# FixByte CRM - Docker launch (Windows)
#   .\up.ps1           normal mode (bridge, port from .env, default 9087)
#   .\up.ps1 https     HTTPS via Caddy (80/443, see docker-compose.https.yml)
#
# macvlan mode is NOT supported on Docker Desktop for Windows
# (Docker runs in a NAT VM). For "own IP on the LAN" use a Linux host,
# see deploy/macvlan/README.md.
param([string]$Mode = 'bridge')

$ErrorActionPreference = 'Stop'
Set-Location -Path $PSScriptRoot

if (-not (Test-Path app\app.jar) -or (Get-Item app\app.jar).Length -eq 0) {
    Write-Host "No app\app.jar. Build it first:  .\build-jar.ps1" -ForegroundColor Yellow
    Write-Host "(or manually: Copy-Item <your>.jar app\app.jar)"
    exit 1
}

if (-not (Test-Path .env)) {
    Copy-Item .env.example .env
    Write-Host "Created deploy\.env - edit passwords, then run again." -ForegroundColor Yellow
    exit 1
}

switch ($Mode) {
    'bridge' { $files = @('-f', 'docker-compose.yml') }
    'https'  { $files = @('-f', 'docker-compose.yml', '-f', 'docker-compose.https.yml') }
    'macvlan' {
        Write-Host "macvlan is not supported on Docker Desktop for Windows - use a Linux host." -ForegroundColor Yellow
        Write-Host "See deploy/macvlan/README.md."
        exit 1
    }
    default {
        Write-Host "usage: .\up.ps1 [bridge|https]" -ForegroundColor Yellow
        exit 1
    }
}

# HTTPS needs address and TLS mode: otherwise compose fails with the same hint,
# but say it before touching containers.
if ($Mode -eq 'https') {
    foreach ($v in @('CRM_SITE_ADDRESS', 'CRM_TLS')) {
        $found = Select-String -Path .env -Pattern "^$v=.+"
        if (-not $found) {
            Write-Host "deploy\.env: $v is empty - required for HTTPS." -ForegroundColor Yellow
            Write-Host "See the HTTPS section in .env.example"
            exit 1
        }
    }
}

Write-Host "==> docker compose $($files -join ' ') up -d --build" -ForegroundColor Cyan
docker compose @files up -d --build
docker compose @files ps

Write-Host ''
if ($Mode -eq 'https') {
    $m = Select-String -Path .env -Pattern '^CRM_SITE_ADDRESS=(.+)$'
    $addr = if ($m) { $m.Matches[0].Groups[1].Value.Trim() } else { '<CRM_SITE_ADDRESS>' }
    if ($addr -match '^https?://') {
        Write-Host "CRM: $addr" -ForegroundColor Cyan
    } else {
        Write-Host "CRM: https://$addr" -ForegroundColor Cyan
    }
    Write-Host "Port 9087 is closed - access only through Caddy (80/443)."
    Write-Host "Proxy logs:  docker compose -f docker-compose.yml -f docker-compose.https.yml logs -f caddy"
} else {
    $m = Select-String -Path .env -Pattern '^HOST_HTTP_PORT=(.+)$'
    $port = if ($m) { $m.Matches[0].Groups[1].Value.Trim() } else { '9087' }
    Write-Host "CRM: http://localhost:$port" -ForegroundColor Cyan
}
