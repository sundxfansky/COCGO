# Re-encrypt both keys for offline recovery without exporting the DPAPI passwords.
param(
    [Parameter(Mandatory)][string]$Destination,
    [string]$SigningDir = (Join-Path $env:LOCALAPPDATA 'COCGO\signing')
)
$ErrorActionPreference = 'Stop'
$root = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '..\..')).Path
$target = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($Destination)
if ($target.StartsWith("$root\", [StringComparison]::OrdinalIgnoreCase) -or (Test-Path -LiteralPath $target)) {
    throw 'Choose a new directory outside the project for your offline backup.'
}
$openssl = (Get-Command openssl.exe -ErrorAction SilentlyContinue).Source
if (!$openssl) { $openssl = Join-Path $env:ProgramFiles 'Git\usr\bin\openssl.exe' }
if (!(Test-Path -LiteralPath $openssl)) { throw 'Install OpenSSL or Git for Windows.' }
$null = Get-Command keytool.exe
$password = Read-Host 'New offline backup password (16+ printable ASCII characters)' -AsSecureString
$repeat = Read-Host 'Repeat backup password' -AsSecureString
$backup = [Net.NetworkCredential]::new('', $password).Password
if ($backup -cnotmatch '^[!-~]{16,}$' -or $backup -cne [Net.NetworkCredential]::new('', $repeat).Password) {
    throw 'Invalid or mismatched backup passwords.'
}
$null = New-Item -ItemType Directory -Path $target
$previous = @($env:COCGO_BACKUP_PASS, $env:COCGO_SOURCE_PASS)
try {
    $env:COCGO_BACKUP_PASS = $backup
    $secret = Get-Content -LiteralPath (Join-Path $SigningDir 'update.dpapi') -Raw | ConvertTo-SecureString
    $env:COCGO_SOURCE_PASS = [Net.NetworkCredential]::new('', $secret).Password
    & $openssl pkcs8 -topk8 -v2 aes-256-cbc -iter 600000 -in (Join-Path $SigningDir 'updates.pem') `
        -passin env:COCGO_SOURCE_PASS -passout env:COCGO_BACKUP_PASS -out (Join-Path $target 'updates.pem')
    if ($LASTEXITCODE) { throw 'Update key export failed.' }
    $secret = Get-Content -LiteralPath (Join-Path $SigningDir 'android.dpapi') -Raw | ConvertTo-SecureString
    $env:COCGO_SOURCE_PASS = [Net.NetworkCredential]::new('', $secret).Password
    & keytool.exe -importkeystore -srcalias cocgo -srckeystore (Join-Path $SigningDir 'android.p12') `
        -srcstorepass:env COCGO_SOURCE_PASS -destkeystore (Join-Path $target 'android.p12') `
        -deststoretype PKCS12 -deststorepass:env COCGO_BACKUP_PASS -destkeypass:env COCGO_BACKUP_PASS
    if ($LASTEXITCODE) { throw 'Android key export failed.' }
    Write-Host "Encrypted offline backup: $target"
} finally {
    $env:COCGO_BACKUP_PASS, $env:COCGO_SOURCE_PASS = $previous
}
