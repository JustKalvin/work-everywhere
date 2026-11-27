param(
    [string]$Sdk = "$env:LOCALAPPDATA\Android\Sdk",
    [string]$KeyDirectory = "$env:LOCALAPPDATA\WorkEverywhere\signing",
    [string]$UnsignedApk,
    [string]$OutputApk
)
$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$unsigned = if ($UnsignedApk) { $UnsignedApk } else { Join-Path $root 'app/build/outputs/apk/release/app-release-unsigned.apk' }
if (!(Test-Path -LiteralPath $unsigned)) { throw "Build :app:assembleRelease before signing" }
$keytoolCommand = Get-Command keytool.exe -ErrorAction SilentlyContinue
if ($keytoolCommand) { $keytool = $keytoolCommand.Source }
elseif ($env:JAVA_HOME) { $keytool = Join-Path $env:JAVA_HOME 'bin/keytool.exe' }
else { throw 'Set JAVA_HOME to a JDK or put keytool on PATH' }
$store = Join-Path $KeyDirectory 'release.p12'
$secret = Join-Path $KeyDirectory 'pass.dpapi'
[void][IO.Directory]::CreateDirectory($KeyDirectory)
if (!(Test-Path -LiteralPath $secret)) {
    if (Test-Path -LiteralPath $store) { throw "Existing keystore is missing its DPAPI password" }
    $bytes = New-Object byte[] 32
    $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
    $rng.GetBytes($bytes)
    $rng.Dispose()
    $protectedPass = ConvertTo-SecureString ([Convert]::ToBase64String($bytes)) -AsPlainText -Force
    ConvertFrom-SecureString $protectedPass | Set-Content -Encoding ascii -LiteralPath $secret
}
$password = ConvertTo-SecureString (Get-Content -Raw -LiteralPath $secret).Trim()
$env:WORK_APK_PASSWORD = [Net.NetworkCredential]::new('', $password).Password
try {
    if (!(Test-Path -LiteralPath $store)) {
        & $keytool -genkeypair -storetype PKCS12 -keystore $store -alias work-everywhere -storepass:env WORK_APK_PASSWORD -keyalg RSA -keysize 3072 -validity 10000 -dname 'CN=Work Everywhere'
        if ($LASTEXITCODE) { throw 'Cannot generate signing key' }
    }
    $apk = if ($OutputApk) { $OutputApk } else { Join-Path $root '.build/Work-Everywhere-arm64.apk' }
    $signer = Join-Path $Sdk 'build-tools/36.0.0/apksigner.bat'
    & $signer sign --ks $store --ks-pass env:WORK_APK_PASSWORD --out $apk $unsigned
    if ($LASTEXITCODE) { throw 'Signing failed' }
    & $signer verify --verbose $apk
    if ($LASTEXITCODE) { throw 'APK signature verification failed' }
    Write-Output $apk
} finally { $env:WORK_APK_PASSWORD = $null }
