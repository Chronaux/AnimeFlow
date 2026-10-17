# Run locally on Windows PowerShell after installing Java JDK (keytool) and GitHub CLI (gh).
# The keystore NEVER enters git. Keep an offline backup of the keystore and password.
$ErrorActionPreference = 'Stop'
$sourceRepo = 'Chronaux/AnimeFlow'

if (-not (Get-Command gh -ErrorAction SilentlyContinue)) {
    throw 'Install GitHub CLI from https://cli.github.com/ and run gh auth login.'
}
if (-not (Get-Command keytool -ErrorAction SilentlyContinue)) {
    throw 'Install Java JDK 17 or newer and add its bin directory (keytool) to PATH.'
}
& gh auth status
if ($LASTEXITCODE -ne 0) { throw 'Run gh auth login first.' }

$directory = Join-Path $HOME 'AnimeFlow-Signing-Backup'
New-Item -ItemType Directory -Path $directory -Force | Out-Null
$keystore = Join-Path $directory 'animeflow-release.p12'

if (-not (Test-Path $keystore)) {
    Write-Host 'Generating a persistent release signing key in:' $keystore
    Write-Host 'Choose a strong password and save it in a password manager.'
    & keytool -genkeypair -v -storetype PKCS12 -keystore $keystore -alias animeflow -keyalg RSA -keysize 3072 -validity 10000 -dname 'CN=AnimeFlow, OU=Android, O=AnimeFlow, C=US'
    if ($LASTEXITCODE -ne 0) { throw 'keytool failed. No secrets were uploaded.' }
} else {
    Write-Host 'Reusing existing keystore. DO NOT replace the key between app versions.'
}

function Read-PlainSecure([string] $prompt) {
    $secret = Read-Host -Prompt $prompt -AsSecureString
    $pointer = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($secret)
    try { return [Runtime.InteropServices.Marshal]::PtrToStringBSTR($pointer) }
    finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($pointer) }
}
function Set-GhSecret([string] $name, [string] $value) {
    $value | & gh secret set $name -R $sourceRepo
    if ($LASTEXITCODE -ne 0) { throw "Could not configure GitHub Actions secret: $name" }
    Write-Host "Configured $name"
}

$password = Read-PlainSecure 'Enter the signing keystore password'
if ([string]::IsNullOrWhiteSpace($password)) { throw 'Password cannot be empty.' }
$token = Read-PlainSecure 'Paste a fine-grained GitHub PAT restricted to AnimeFlow-Updates, Contents: Read and write'
if ([string]::IsNullOrWhiteSpace($token)) { throw 'GitHub token cannot be empty.' }

try {
    Set-GhSecret 'ANDROID_KEYSTORE_BASE64' ([Convert]::ToBase64String([IO.File]::ReadAllBytes($keystore)))
    Set-GhSecret 'ANDROID_KEYSTORE_PASSWORD' $password
    Set-GhSecret 'ANDROID_KEY_PASSWORD' $password
    Set-GhSecret 'ANDROID_KEY_ALIAS' 'animeflow'
    Set-GhSecret 'UPDATES_REPO_TOKEN' $token
} finally {
    $password = $null
    $token = $null
}
Write-Host ''
Write-Host 'Signing and publishing secrets configured in Chronaux/AnimeFlow.'
Write-Host 'IMPORTANT: Back up this file and its password OUTSIDE GitHub:' $keystore
Write-Host 'Open Actions > Publish Android Update > Run workflow (main) to publish v0.1.3.'
