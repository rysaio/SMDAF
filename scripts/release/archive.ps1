[CmdletBinding(SupportsShouldProcess)]
param(
    [ValidateSet('Debug', 'Release')]
    [string]$Variant = 'Debug',
    [string]$OutputRoot
)

$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path (Split-Path $PSScriptRoot -Parent) -Parent
if (!$OutputRoot) { $OutputRoot = Join-Path $projectRoot 'artifacts' }
$OutputRoot = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($OutputRoot)
$variantName = $Variant.ToLowerInvariant()
$apkDirectory = Join-Path $projectRoot "app/build/outputs/apk/$variantName"
$metadata = Get-Content -LiteralPath (Join-Path $apkDirectory 'output-metadata.json') -Raw | ConvertFrom-Json
if (@($metadata.elements).Count -ne 1) { throw '归档入口仅支持当前单 APK 构建。' }
$artifact = $metadata.elements[0]
$source = Join-Path $apkDirectory $artifact.outputFile
$suffix = if ($artifact.outputFile.EndsWith('-unsigned.apk')) { '-unsigned' } else { '' }
$destinationDirectory = Join-Path $OutputRoot $artifact.versionName
$filename = 'smdaf-{0}-{1}{2}.apk' -f $artifact.versionName, $variantName, $suffix
$destination = Join-Path $destinationDirectory $filename
if (Test-Path -LiteralPath $destination) { throw "产物已存在，请使用新版本或其他 OutputRoot：$destination" }
if ($PSCmdlet.ShouldProcess($destination, '归档 APK')) {
    $null = New-Item -ItemType Directory -Path $destinationDirectory -Force
    [IO.File]::Copy($source, $destination, $false)
    Write-Output "产物已归档：$destination"
}
