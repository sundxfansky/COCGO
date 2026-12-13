# Use the current Windows user's protected signing keys without giving passwords to Gradle.
param(
    [ValidateSet('jar', 'apk', 'all')][string]$Kind = 'jar',
    [ValidateRange(1, 2100000000)][int]$ApkVersion,
    [long]$JarVersion,
    [string]$SigningDir = (Join-Path $env:LOCALAPPDATA 'COCGO\signing'),
    [string]$Output
)
$ErrorActionPreference = 'Stop'
$root = (Resolve-Path (Join-Path $PSScriptRoot '..\..')).Path
if ($Kind -ne 'jar' -and !$ApkVersion) { throw 'Specify -ApkVersion for an APK build.' }

function Read-ProtectedPassword([string]$Name) {
    $secret = Get-Content -LiteralPath (Join-Path $SigningDir $Name) -Raw | ConvertTo-SecureString
    return [Net.NetworkCredential]::new('', $secret).Password
}

$arguments = @((Join-Path $root 'scripts\build_updates.py'), $Kind, '--key', (Join-Path $SigningDir 'updates.pem'))
if ($Output) { $arguments += @('--output', $Output) }
if ($PSBoundParameters.ContainsKey('JarVersion')) { $arguments += @('--jar-version', $JarVersion) }
$previous = @($env:SUN_UPDATE_PASS, $env:SUN_STORE_PASS, $env:SUN_KEY_PASS)
try {
    $env:SUN_UPDATE_PASS = Read-ProtectedPassword 'update.dpapi'
    if ($Kind -ne 'jar') {
        $env:SUN_STORE_PASS = Read-ProtectedPassword 'android.dpapi'
        $env:SUN_KEY_PASS = $env:SUN_STORE_PASS
        $arguments += @('--apk-version', $ApkVersion, '--keystore', (Join-Path $SigningDir 'android.p12'), '--alias', 'cocgo')
    }
    & python @arguments
    if ($LASTEXITCODE) { throw "Release build failed: $LASTEXITCODE" }
} finally {
    $env:SUN_UPDATE_PASS, $env:SUN_STORE_PASS, $env:SUN_KEY_PASS = $previous
}
