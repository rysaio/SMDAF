[CmdletBinding()]
param(
    [string]$Version,
    [string]$NotesFile,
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
$repoSlug = 'rysaio/SMDAF'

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

function Read-ProjectVersion([string]$root) {
    $propsPath = Join-Path $root 'gradle.properties'
    if (-not (Test-Path -LiteralPath $propsPath)) {
        throw "未找到根目录 gradle.properties：$propsPath"
    }
    foreach ($rawLine in (Get-Content -LiteralPath $propsPath -Encoding UTF8)) {
        $line = $rawLine.Trim()
        if (-not $line -or $line.StartsWith('#') -or -not $line.Contains('=')) { continue }
        $pair = $line.Split('=', 2)
        if ($pair[0].Trim() -eq 'version') {
            $val = $pair[1].Trim()
            if ($val) { return $val }
        }
    }
    throw '无法从根目录 gradle.properties 解析 version 字段（例如 version=0.1.0-alpha.7）。'
}

function Format-CommitItem([string]$sha, [string]$subject, [string]$author, [string]$repo) {
    $text = $subject.Trim()
    $prMatch = [regex]::Match($text, '\s*\(#(\d+)\)\s*$')
    if ($prMatch.Success) {
        $link = "https://github.com/$repo/pull/$($prMatch.Groups[1].Value)"
        $text = $text.Substring(0, $prMatch.Index).Trim()
    } else {
        $link = "https://github.com/$repo/commit/$sha"
    }

    $hasEmoji = $text -match '^(:[a-z0-9_+-]+:|[\u2600-\u27BF]|\p{Cs})'
    if (-not $hasEmoji) {
        $emojiMap = @{
            feat     = '✨'
            fix      = '🐛'
            perf     = '⚡'
            refactor = '♻️'
            docs     = '📝'
            build    = '🔧'
            ci       = '🔧'
            test     = '✅'
            style    = '🎨'
            chore    = '📦'
        }
        $conv = [regex]::Match($text, '^([a-zA-Z]+)(?:\(([^)]+)\))?!?:\s*(.+)$')
        if ($conv.Success) {
            $kind = $conv.Groups[1].Value.ToLowerInvariant()
            $scope = $conv.Groups[2].Value
            $desc = $conv.Groups[3].Value.Trim()
            $emoji = if ($emojiMap.ContainsKey($kind)) { $emojiMap[$kind] } else { '🔹' }
            $prefix = if ($scope) { "[$scope] " } else { '' }
            $text = "$emoji $prefix$desc"
        } else {
            $text = "🔹 $text"
        }
    }

    $authorLabel = if ($author -match '^[A-Za-z0-9-]+$') { "@$author" } else { $author }
    return "* $text（by $authorLabel，$link）"
}

function Build-ChangesSection([string]$root, [string]$tag, [string]$prevTag, [string]$customNotesFile, [string]$repo) {
    if ($customNotesFile) {
        $resolved = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($customNotesFile)
        if (-not (Test-Path -LiteralPath $resolved)) {
            throw "指定的发布说明文件不存在：$resolved"
        }
        $raw = (Get-Content -LiteralPath $resolved -Raw -Encoding UTF8).Trim()
        if (-not $raw) { throw "发布说明文件为空：$resolved" }
        if ($raw -match '^##\s+') { return $raw }
        return "## 更新内容`n`n$raw"
    }

    $existingTag = (& git -C $root tag -l $tag)
    if ($existingTag) {
        $tagBody = ((& git -C $root tag -l --format='%(contents:body)' $tag) -join "`n").Trim()
        if ($tagBody) {
            if ($tagBody -match '^##\s+') { return $tagBody }
            return "## 更新内容`n`n$tagBody"
        }
    }

    $targetRef = if ($existingTag) { $tag } else { 'HEAD' }
    $revRange = if ($prevTag) { "$prevTag..$targetRef" } else { $targetRef }
    $entries = @(& git -C $root log --no-merges '--format=%H%x1f%s%x1f%an' $revRange)
    $items = New-Object System.Collections.Generic.List[string]
    foreach ($entry in $entries) {
        if (-not $entry) { continue }
        $parts = $entry.Split([char]0x1F)
        if ($parts.Count -ne 3) { continue }
        $sha = $parts[0]
        $subject = $parts[1].Trim()
        $author = $parts[2].Trim()
        if ($subject -match '^(🔖\s*Release Version\b|release:\s*v)') { continue }
        $items.Add((Format-CommitItem -sha $sha -subject $subject -author $author -repo $repo))
    }
    if ($items.Count -gt 0) {
        return "## 更新内容`n`n" + ($items -join "`n")
    }
    return "## 更新内容`n`n* 🔖 发布版本 $tag"
}

# 1. 读取并校验项目版本（单一事实源：gradle.properties）
$appVersion = Read-ProjectVersion -root $projectRoot
if ($Version -and $Version -ne $appVersion) {
    throw "参数 -Version ($Version) 与 gradle.properties 中的 version ($appVersion) 不一致。"
}
$tag = "v$appVersion"
$isPreRelease = $appVersion -match '-(alpha|beta|rc)(\.\d+)?$'

# 2. 执行全量检查与正式签名 Release 构建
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

# 3. 校验产物元数据与正式签名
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

# 4. 归档产物、校验和、Mapping 与中文 Release Notes
$destDir = Join-Path $OutputRoot $tag
if ((Test-Path -LiteralPath $destDir) -and -not $Force) {
    throw "发布目录已存在：$destDir（如需覆盖请传入 -Force）"
}
$null = New-Item -ItemType Directory -Path $destDir -Force

$apkFilename = "smdaf-$tag.apk"
$destApk = Join-Path $destDir $apkFilename
Copy-Item -LiteralPath $sourceApk -Destination $destApk -Force

$sha256 = (Get-FileHash -LiteralPath $destApk -Algorithm SHA256).Hash.ToLowerInvariant()
$sizeMb = ('{0:F2}' -f ((Get-Item -LiteralPath $destApk).Length / 1MB))
$shaFile = Join-Path $destDir 'SHA256SUMS.txt'
Set-Content -LiteralPath $shaFile -Value "$sha256  $apkFilename`n" -Encoding utf8NoBOM

$mappingSrc = Join-Path $projectRoot 'app/build/outputs/mapping/release/mapping.txt'
if (Test-Path -LiteralPath $mappingSrc) {
    Copy-Item -LiteralPath $mappingSrc -Destination (Join-Path $destDir 'mapping.txt') -Force
}

$existingTag = (& git -C $projectRoot tag -l $tag)
$describeBase = if ($existingTag) { "$tag^" } else { 'HEAD' }
$prevTag = ''
$prevDescribe = & git -C $projectRoot describe --tags --abbrev=0 $describeBase 2>$null
if ($LASTEXITCODE -eq 0 -and $prevDescribe) {
    $prevTag = $prevDescribe.Trim()
}

$changesSection = Build-ChangesSection -root $projectRoot -tag $tag -prevTag $prevTag -customNotesFile $NotesFile -repo $repoSlug
$compareLine = if ($prevTag) {
    "**完整变更日志**：https://github.com/$repoSlug/compare/$prevTag...$tag"
} else {
    "**发布标签**：https://github.com/$repoSlug/releases/tag/$tag"
}

$releaseNotes = @"
$changesSection

## 校验信息

- **安装包**：``$apkFilename``（约 ${sizeMb} MB，Android 8.0+）
- **SHA-256**：``$sha256``

$compareLine
"@
$notesFileOut = Join-Path $destDir 'release-notes.md'
Set-Content -LiteralPath $notesFileOut -Value ($releaseNotes.TrimEnd() + "`n") -Encoding utf8NoBOM

Write-Output "[release.ps1] 发布产物已归档：$destDir"
Write-Output "  APK:   $destApk (${sizeMb} MB)"
Write-Output "  SHA:   $shaFile"
Write-Output "  Notes: $notesFileOut"

# 5. 可选创建附注 Tag
if ($CreateTag) {
    $dirty = & git -C $projectRoot status --porcelain
    if ($dirty) { throw '工作区存在未提交改动，拒绝创建版本标签。请先提交后再执行 -CreateTag。' }
    if ($existingTag) { throw "本地标签已存在：$tag" }
    if ($NotesFile) {
        $resolvedNotes = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($NotesFile)
        $customBody = (Get-Content -LiteralPath $resolvedNotes -Raw -Encoding UTF8).Trim()
        & git -C $projectRoot tag -a $tag -m "🔖 Release Version $appVersion" -m $customBody
    } else {
        & git -C $projectRoot tag -a $tag -m "🔖 Release Version $appVersion"
    }
    if ($LASTEXITCODE -ne 0) { throw "创建标签失败：$tag" }
    Write-Output "[release.ps1] 已创建本地附注标签：$tag（请执行 git push origin main --follow-tags 推送）"
}

# 6. 可选通过 gh 发布 GitHub Release
if ($Publish) {
    if (-not (Get-Command gh -ErrorAction SilentlyContinue)) {
        throw '未检测到 GitHub CLI (gh)，请安装后重试，或推送标签触发 .github/workflows/release.yml 自动发布。'
    }
    $ghArgs = @(
        'release', 'create', $tag,
        $destApk, $shaFile,
        '--title', $tag,
        '--notes-file', $notesFileOut
    )
    if ($isPreRelease) { $ghArgs += '--prerelease' }
    & gh @ghArgs
    if ($LASTEXITCODE -ne 0) { throw "gh release create 失败：$tag" }
    Write-Output "[release.ps1] 已发布 GitHub Release：$tag"
}
