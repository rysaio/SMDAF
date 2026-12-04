[CmdletBinding()]
param(
    [string]$KeystorePath = (Join-Path (Join-Path $HOME '.smdaf') 'smdaf-release.jks'),
    [string]$KeyAlias = 'smdaf',
    [string]$DName = 'CN=SMDAF, OU=Android, O=SMDAF, L=Local, ST=Local, C=CN',
    [int]$ValidityDays = 10000,
    [switch]$Force
)

$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path (Split-Path $PSScriptRoot -Parent) -Parent
$propertiesPath = Join-Path $projectRoot 'keystore.properties'
$resolvedKeystore = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($KeystorePath)

if ((Test-Path -LiteralPath $resolvedKeystore) -and -not $Force) {
    throw "签名密钥已存在，拒绝覆盖：$resolvedKeystore（如需重建请显式传入 -Force 并先做好备份）"
}
if ((Test-Path -LiteralPath $propertiesPath) -and -not $Force) {
    throw "keystore.properties 已存在，拒绝覆盖：$propertiesPath"
}

$keytool = if ($env:JAVA_HOME) {
    $candidate = Join-Path $env:JAVA_HOME 'bin\keytool.exe'
    if (Test-Path -LiteralPath $candidate) { $candidate } else { 'keytool' }
} else {
    'keytool'
}

$keystoreDir = Split-Path $resolvedKeystore -Parent
$null = New-Item -ItemType Directory -Path $keystoreDir -Force
if ($Force -and (Test-Path -LiteralPath $resolvedKeystore)) {
    Remove-Item -LiteralPath $resolvedKeystore -Force
}

$rng = [System.Security.Cryptography.RandomNumberGenerator]::Create()
$bytes = New-Object byte[] 24
$rng.GetBytes($bytes)
$rng.Dispose()
$password = [Convert]::ToBase64String($bytes) -replace '[+/=]', ''

& $keytool -genkeypair -v `
    -storetype PKCS12 `
    -keystore $resolvedKeystore `
    -alias $KeyAlias `
    -keyalg RSA `
    -keysize 4096 `
    -validity $ValidityDays `
    -storepass $password `
    -keypass $password `
    -dname $DName

if ($LASTEXITCODE -ne 0) {
    throw 'keytool 生成正式签名密钥失败。'
}

$normalizedPath = $resolvedKeystore -replace '\\', '/'
$propertiesContent = @(
    '# Local Release signing config (ignored by Git, DO NOT COMMIT).'
    "storeFile=$normalizedPath"
    "storePassword=$password"
    "keyAlias=$KeyAlias"
    "keyPassword=$password"
) -join "`n"
Set-Content -LiteralPath $propertiesPath -Value ($propertiesContent + "`n") -Encoding utf8NoBOM

Write-Output "已生成正式签名密钥：$resolvedKeystore"
Write-Output "已写入本机配置：$propertiesPath（已在 .gitignore 中忽略）"
Write-Output "重要提示：请妥善离线备份 $resolvedKeystore 与 $propertiesPath，丢失密钥将无法覆盖安装后续版本。"
