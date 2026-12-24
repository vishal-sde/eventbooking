# Creates .env for docker compose with random secrets. Run from the project folder:
#   powershell -ExecutionPolicy Bypass -File .\make-env.ps1
$ErrorActionPreference = "Stop"

if (Test-Path .env) {
    Write-Host ".env already exists. Rename or delete it first if you want a fresh one." -ForegroundColor Yellow
    exit 1
}

function New-Secret([int]$bytes = 32) {
    $buffer = New-Object byte[] $bytes
    [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($buffer)
    ($buffer | ForEach-Object { $_.ToString("x2") }) -join ""   # hex: letters and digits only
}

$adminEmail = Read-Host "Admin email (a mailbox YOU own)"
$adminPassword = Read-Host "Admin password (8-72 characters)"
if ($adminPassword.Length -lt 8 -or $adminPassword.Length -gt 72) {
    Write-Host "Admin password must be 8 to 72 characters." -ForegroundColor Red
    exit 1
}

$lines = @(
    "DB_ROOT_PASSWORD=$(New-Secret 24)",
    "DB_USERNAME=eventbooking",
    "DB_PASSWORD=$(New-Secret 24)",
    "REDIS_PASSWORD=$(New-Secret 24)",
    "JWT_SECRET=$(New-Secret 32)",
    "JWT_EXPIRATION_MINUTES=120",
    "TICKET_SECRET=$(New-Secret 32)",
    "ADMIN_EMAIL=$adminEmail",
    "ADMIN_PASSWORD=$adminPassword",
    "ADMIN_NAME=Administrator",
    "PUBLIC_BASE_URL=http://localhost:8080",
    "RATE_LIMIT_TRUSTED_PROXY_HOPS=0",
    "PAYMENTS_PROVIDER=disabled",
    "MAIL_ENABLED=false",
    "MAIL_FROM_EMAIL=",
    "MAIL_FROM_NAME=Evently",
    "GOOGLE_MAIL_CLIENT_ID=",
    "GOOGLE_MAIL_CLIENT_SECRET=",
    "GOOGLE_MAIL_REFRESH_TOKEN=",
    "GOOGLE_CLIENT_ID="
)
# Plain ASCII, no byte-order mark: docker compose reads it reliably.
[IO.File]::WriteAllLines((Join-Path (Get-Location) ".env"), $lines, (New-Object Text.ASCIIEncoding))
Write-Host ".env created. It is in .gitignore; never commit it." -ForegroundColor Green
