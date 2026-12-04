[CmdletBinding()]
param(
    [string]$Version,
    [string]$OutputRoot,
    [switch]$SkipChecks,
    [switch]$CreateTag,
    [switch]$Publish,
    [switch]$Force,
    [switch]$Offline
)

$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path (Split-Path $PSScriptRoot -Parent) -Parent
if (-not $OutputRoot) { $OutputRoot = Join-Path $projectRoot 'artifacts/releases' }
$OutputRoot = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($OutputRoot)

function Resolve-Apksigner([string]$root) {
    $candidates = New-Object System.Collections.Generic.List[string]
    $localProps = Join-Path $root 'local.properties'
    if (Test-Path -LiteralPath $localProps) {
        $sdkLine = Get-Content -LiteralPath $localProps | Where-Object { $_ -match '^sdk\.dir=' } | Select-Object -First 1
        if ($sdkLine) {
            $sdkDir = ($sdkLine -replace '^sdk\.dir=', '').Trim() -replace '\\\\', '\' -replace '\\:', ':'
            $candidates.Add((Join-Path $sdkDir 'build-tools/36.0.0/apksigner.bat'))
        }
    }
    if ($env:ANDROID_HOME) {
        $candidates.Add((Join-Path $env:ANDROID_HOME 'build-tools/36.0.0/apksigner.bat'))
    }
    $candidates.Add((Join-Path $root 'tools/android-sdk/build-tools/36.0.0/apksigner.bat'))
    foreach ($path in $candidates) {
        if (Test-Path -LiteralPath $path) { return $path }
    }
    return $null
}

function Extract-ChangelogSection([string]$changelogPath, [string]$targetVersion) {
    $lines = Get-Content -LiteralPath $changelogPath -Encoding UTF8
    $pattern = '^## \[' + [regex]::Escape($targetVersion) + '\](?:\s*-\s*\d{4}-\d{2}-\d{2})?\s*$'
    $start = -1
    for ($i = 0; $i -lt $lines.Count; $i++) {
        if ($lines[$i] -match $pattern) {
            $start = $i + 1
            break
        }
    }
    if ($start -lt 0) {
        throw "CHANGELOG.md 中未找到版本条目 '## [$targetVersion] - YYYY-MM-DD'，请先按 Keep a Changelog 规范完成归档。"
    }
    $body = New-Object System.Collections.Generic.List[string]
    for ($i = $start; $i -lt $lines.Count; $i++) {
        if ($lines[$i] -match '^## \[' -or $lines[$i] -match '^\[[^\]]+\]:\s*https?://') {
            break
        }
        $body.Add($lines[$i])
    }
    $trimmed = ($body -join "`n").Trim()
    if ([string]::IsNullOrWhiteSpace($trimmed)) {
        throw "CHANGELOG.md 中版本 [$targetVersion] 内容为空。"
    }
    return $trimmed
}

# 1. 读取并校验版本号
$gradleBuild = Get-Content -LiteralPath (Join-Path $projectRoot 'app/build.gradle.kts') -Raw -Encoding UTF8
$versionNameMatch = [regex]::Match($gradleBuild, 'versionName\s*=\s*"([^"]+)"')
$versionCodeMatch = [regex]::Match($gradleBuild, 'versionCode\s*=\s*(\d+)')
if (-not $versionNameMatch.Success -or -not $versionCodeMatch.Success) {
    throw '无法从 app/build.gradle.kts 解析 versionName / versionCode。'
}
$appVersion = $versionNameMatch.Groups[1].Value
$appVersionCode = $versionCodeMatch.Groups[1].Value
if ($Version -and $Version -ne $appVersion) {
    throw "参数 -Version ($Version) 与 app/build.gradle.kts 中的 versionName ($appVersion) 不一致。"
}
$tag = "v$appVersion"
$isPreRelease = $appVersion -match '-(alpha|beta|rc)(\.\d+)?$'

# 2. 提取 CHANGELOG 对应版本说明
$changelogBody = Extract-ChangelogSection -changelogPath (Join-Path $projectRoot 'CHANGELOG.md') -targetVersion $appVersion

# 3. 执行全量检查与正式签名 Release 构建
if (-not $SkipChecks) {
    $checkArgs = @{}
    if ($Offline) { $checkArgs['Offline'] = $true }
    & (Join-Path $projectRoot 'scripts/test/check.ps1') @checkArgs
    if ($LASTEXITCODE -ne 0) { throw '发布门禁验证未通过。' }
} else {
    $gradle = Join-Path $projectRoot 'gradlew.bat'
    $argsList = @('-p', $projectRoot, ':app:assembleRelease', '-PrequireReleaseSigning=true', '--console=plain')
    if ($Offline) { $argsList += '--offline' }
    & $gradle @argsList
    if ($LASTEXITCODE -ne 0) { throw 'Release 构建失败。' }
}

# 4. 校验产物元数据与正式签名
$releaseDir = Join-Path $projectRoot 'app/build/outputs/apk/release'
$metadata = Get-Content -LiteralPath (Join-Path $releaseDir 'output-metadata.json') -Raw | ConvertFrom-Json
if (@($metadata.elements).Count -ne 1) { throw '发布脚本仅支持单 APK 产物。' }
$element = $metadata.elements[0]
if ($element.versionName -ne $appVersion) {
    throw "产物版本 ($($element.versionName)) 与配置版本 ($appVersion) 不一致。"
}
if ($element.outputFile.EndsWith('-unsigned.apk')) {
    throw "拒绝发布未签名 APK：$($element.outputFile)"
}
$sourceApk = Join-Path $releaseDir $element.outputFile
$apksigner = Resolve-Apksigner -root $projectRoot
if ($apksigner) {
    & $apksigner verify --print-certs $sourceApk
    if ($LASTEXITCODE -ne 0) { throw "APK 正式签名校验失败：$sourceApk" }
}

# 5. 归档产物、校验和、Mapping 与规范 GitHub Release Notes
$destDir = Join-Path $OutputRoot $tag
if ((Test-Path -LiteralPath $destDir) -and -not $Force) {
    throw "发布目录已存在：$destDir（如需覆盖请传入 -Force）"
}
$null = New-Item -ItemType Directory -Path $destDir -Force

$apkFilename = "smdaf-$tag.apk"
$destApk = Join-Path $destDir $apkFilename
Copy-Item -LiteralPath $sourceApk -Destination $destApk -Force

$sha256 = (Get-FileHash -LiteralPath $destApk -Algorithm SHA256).Hash.ToLowerInvariant()
$sizeMb = [Math]::Round((Get-Item -LiteralPath $destApk).Length / 1MB, 2)
$shaFile = Join-Path $destDir 'SHA256SUMS.txt'
Set-Content -LiteralPath $shaFile -Value "$sha256  $apkFilename`n" -Encoding utf8NoBOM

$mappingSrc = Join-Path $projectRoot 'app/build/outputs/mapping/release/mapping.txt'
if (Test-Path -LiteralPath $mappingSrc) {
    Copy-Item -LiteralPath $mappingSrc -Destination (Join-Path $destDir 'mapping.txt') -Force
}

$prevTag = (& git -C $projectRoot tag --sort=-creatordate | Where-Object { $_ -ne $tag } | Select-Object -First 1)
$compareLine = if ($prevTag) {
    "**Full Changelog**: https://github.com/rysaio/SMDAF/compare/$prevTag...$tag"
} else {
    "**Release Tag**: https://github.com/rysaio/SMDAF/releases/tag/$tag"
}

$releaseNotes = @"
$changelogBody

## 校验信息

- **安装包**：``$apkFilename``（``versionCode=$appVersionCode``，约 ${sizeMb} MB，Android 8.0+）
- **SHA-256**：``$sha256``

$compareLine
"@
$notesFile = Join-Path $destDir 'release-notes.md'
Set-Content -LiteralPath $notesFile -Value ($releaseNotes.TrimEnd() + "`n") -Encoding utf8NoBOM

Write-Output "[release.ps1] 发布产物已归档：$destDir"
Write-Output "  APK:   $destApk (${sizeMb} MB)"
Write-Output "  SHA:   $shaFile"
Write-Output "  Notes: $notesFile"

# 6. 可选创建附注 Tag
if ($CreateTag) {
    $dirty = & git -C $projectRoot status --porcelain
    if ($dirty) { throw '工作区存在未提交改动，拒绝创建版本标签。请先提交后再执行 -CreateTag。' }
    $existingTag = & git -C $projectRoot tag -l $tag
    if ($existingTag) { throw "本地标签已存在：$tag" }
    & git -C $projectRoot tag -a $tag -m "SMDAF $tag"
    if ($LASTEXITCODE -ne 0) { throw "创建标签失败：$tag" }
    Write-Output "[release.ps1] 已创建本地附注标签：$tag（请执行 git push origin main --follow-tags 推送）"
}

# 7. 可选通过 gh 发布 GitHub Release
if ($Publish) {
    if (-not (Get-Command gh -ErrorAction SilentlyContinue)) {
        throw '未检测到 GitHub CLI (gh)，请安装后重试，或推送标签触发 .github/workflows/release.yml 自动发布。'
    }
    $ghArgs = @(
        'release', 'create', $tag,
        $destApk, $shaFile,
        '--title', "SMDAF $tag",
        '--notes-file', $notesFile
    )
    if ($isPreRelease) { $ghArgs += '--prerelease' }
    & gh @ghArgs
    if ($LASTEXITCODE -ne 0) { throw "gh release create 失败：$tag" }
    Write-Output "[release.ps1] 已发布 GitHub Release：$tag"
}
