[CmdletBinding()]
param(
    [string]$Version,
    [string]$NotesFile,
    [string]$Remote = 'origin',
    [string]$Branch = 'main',
    [switch]$DryRun,
    [switch]$NoPushTag
)

$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'release-common.ps1')
$projectRoot = Get-ProjectRootFromScript -ScriptDirectory $PSScriptRoot
$remoteRepoSlug = Get-GitHubRepoSlugFromRemote -Root $projectRoot -Remote $Remote
$repoSlug = if ($remoteRepoSlug) { $remoteRepoSlug } else { 'rysaio/SMDAF' }

function Read-CustomNotesFile([string]$NotesPath) {
    if (-not $NotesPath) { return '' }
    $resolved = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($NotesPath)
    if (-not (Test-Path -LiteralPath $resolved)) {
        throw "指定的发布说明文件不存在：$resolved"
    }
    $raw = (Get-Content -LiteralPath $resolved -Raw -Encoding UTF8).Trim()
    if (-not $raw) {
        throw "发布说明文件为空：$resolved"
    }
    return $raw
}

# 1. 读取并校验项目版本（单一事实源：gradle.properties）
$appVersion = Read-ProjectVersion -Root $projectRoot
$parsedVersion = ConvertFrom-ReleaseVersion -InputVersion $appVersion
if ($Version -and $Version -ne $appVersion) {
    throw "参数 -Version ($Version) 与 gradle.properties 中的 version ($appVersion) 不一致。"
}
$tag = $parsedVersion.Tag
$customNotes = Read-CustomNotesFile -NotesPath $NotesFile

# 2. 校验本地 Git 状态与远端同步状态（不在本地构建，也不在本地校验 CI 状态）
$dirtyRes = Invoke-GitCommand -Root $projectRoot -Arguments @('status', '--porcelain')
if ($dirtyRes.ExitCode -ne 0) { throw '检查 Git 工作区状态失败。' }
if ($dirtyRes.Text) {
    throw '工作区存在未提交改动，拒绝发起发布。请先提交版本变更（例如 git commit -m "🔖 Release Version <version>"）后再执行。'
}

$branchRes = Invoke-GitCommand -Root $projectRoot -Arguments @('rev-parse', '--abbrev-ref', 'HEAD')
if ($branchRes.ExitCode -ne 0) { throw '读取当前 Git 分支失败。' }
$currentBranch = $branchRes.Text
if ($currentBranch -ne $Branch) {
    throw "当前分支为 $currentBranch，正式发布仅允许在 $Branch 分支执行（或显式指定 -Branch）。"
}

$headRes = Invoke-GitCommand -Root $projectRoot -Arguments @('rev-parse', 'HEAD')
if ($headRes.ExitCode -ne 0 -or -not $headRes.Text) { throw '无法获取当前 HEAD 提交哈希。' }
$headSha = $headRes.Text

$tagAlreadyCreated = $false
$effectiveNotes = $customNotes
$existingLocalTag = Invoke-GitCommand -Root $projectRoot -Arguments @('rev-parse', '--verify', '--quiet', "refs/tags/$tag")
if ($existingLocalTag.ExitCode -eq 0 -and $existingLocalTag.Text) {
    $tagTypeRes = Invoke-GitCommand -Root $projectRoot -Arguments @('cat-file', '-t', "refs/tags/$tag")
    if ($tagTypeRes.ExitCode -ne 0 -or $tagTypeRes.Text -ne 'tag') {
        throw "本地已存在轻量标签 $tag，缺少附注正文。请先删除后重试：git tag -d $tag"
    }
    $existingTagCommitRes = Invoke-GitCommand -Root $projectRoot -Arguments @('rev-parse', "$tag^{commit}")
    if ($existingTagCommitRes.ExitCode -ne 0 -or $existingTagCommitRes.Text -ne $headSha) {
        $existingShort = if ($existingTagCommitRes.Text) { $existingTagCommitRes.Text.Substring(0, 7) } else { 'unknown' }
        throw "本地已存在标签 $tag，指向 $existingShort，与当前 HEAD $($headSha.Substring(0, 7)) 不一致。删除后重试：git tag -d $tag"
    }
    $existingBodyRes = Invoke-GitCommand -Root $projectRoot -Arguments @('tag', '-l', '--format=%(contents:body)', $tag)
    $existingBody = if ($existingBodyRes.ExitCode -eq 0) { $existingBodyRes.Text } else { '' }
    if ($customNotes -and $existingBody -ne $customNotes) {
        throw "本地已存在标签 $tag，其正文与 -NotesFile 内容不一致。请先删除旧标签再重试：git tag -d $tag"
    }
    if (-not $customNotes -and $existingBody) {
        $effectiveNotes = $existingBody
    }
    $tagAlreadyCreated = $true
    Write-Output "[release.ps1] 复用已存在的本地标签：$tag（未推送，校验通过后直接推送）"
}

$hooksPathRes = Invoke-GitCommand -Root $projectRoot -Arguments @('config', '--get', 'core.hooksPath')
if ($hooksPathRes.ExitCode -ne 0 -or $hooksPathRes.Text -ne '.githooks') {
    Write-Output '[release.ps1] 提示：未启用本地钩子（git config --local core.hooksPath .githooks），手动推标签时会跳过版本校验。'
}

$remoteMainSha = Get-RemoteBranchSha -Root $projectRoot -Remote $Remote -Branch $Branch
$hasPendingCodeChanges = $false
if ($null -eq $remoteMainSha) {
    $hasPendingCodeChanges = $true
} elseif ($remoteMainSha -ne $headSha) {
    Ensure-RemoteBranchCommitLocally -Root $projectRoot -Remote $Remote -Branch $Branch -TargetSha $remoteMainSha
    if (-not (Test-GitAncestor -Root $projectRoot -Ancestor $remoteMainSha -Descendant $headSha)) {
        throw "远端 $Remote/$Branch（$($remoteMainSha.Substring(0, 7))）领先或分叉于本地当前提交（$($headSha.Substring(0, 7))），请先执行 git pull --rebase 后再发布。"
    }
    $diffFilesRes = Invoke-GitCommand -Root $projectRoot -Arguments @('diff', '--name-only', "${remoteMainSha}..${headSha}")
    if ($diffFilesRes.ExitCode -ne 0) {
        throw "检查待推送改动范围失败（${remoteMainSha}..${headSha}）。"
    }
    $nonGradlePropFiles = @($diffFilesRes.Lines | Where-Object { $_.Trim() -ne '' -and $_.Trim() -ne 'gradle.properties' })
    if ($nonGradlePropFiles.Count -gt 0) {
        $hasPendingCodeChanges = $true
    }
}

if ($remoteRepoSlug) {
    & (Join-Path $PSScriptRoot 'verify-release-tag.ps1') -Tag $tag -Commit $headSha -Remote $Remote -Branch $Branch -RepoSlug $repoSlug -BranchPushed -CheckGitHubReleases
} else {
    & (Join-Path $PSScriptRoot 'verify-release-tag.ps1') -Tag $tag -Commit $headSha -Remote $Remote -Branch $Branch -RepoSlug $repoSlug -BranchPushed
}
if ($LASTEXITCODE -ne 0) {
    throw "标签 $tag 本地校验未通过，已中止发布。"
}

# 3. 控制台预览中文 Release Notes（与 .github/workflows/release.yml 共用同一份生成逻辑，不写本地文件）
$notesSummary = & (Join-Path $PSScriptRoot 'generate-release-notes.ps1') `
    -Tag $tag `
    -TargetRef $headSha `
    -Remote $Remote `
    -RepoSlug $repoSlug `
    -NotesText $effectiveNotes `
    -PassThru

$prevDisplay = if ($notesSummary.PrevTag) { $notesSummary.PrevTag } else { '无（首个版本）' }
Write-Output "[release.ps1] 准备发布版本：$tag（versionCode=$($notesSummary.VersionCode)，提交 $($headSha.Substring(0, 7))，分支 $Branch，对比基线 $prevDisplay）"
Write-Output '---------- Release Notes 预览 ----------'
Write-Output $notesSummary.ChangesMarkdown
Write-Output ''
Write-Output $notesSummary.CompareLine
Write-Output '----------------------------------------'

if ($DryRun) {
    Write-Output '[release.ps1] DryRun 模式：校验通过，未执行推送与打标签。'
    if ($hasPendingCodeChanges) {
        Write-Output "  提示：本次推送 $Branch 包含非 gradle.properties 改动，将触发远端 ci.yml；CI 状态由 release.yml 在远端校验。"
    } else {
        Write-Output "  提示：本次仅含 gradle.properties 版本变更或 $Branch 已最新（跳过 ci.yml）；CI 状态由 release.yml 在远端自动回溯校验。"
    }
    Write-Output "  后续正式步骤：git push $Remote $Branch -> git tag -a $tag -> git push $Remote refs/tags/$tag"
    exit 0
}

# 4. 推送主分支（CI 状态不在本地阻塞等待，由远端 release.yml 兜底校验）
if ($remoteMainSha -ne $headSha) {
    Write-Output "[release.ps1] 推送 $Branch 分支至 $Remote..."
    & git -C $projectRoot push $Remote $Branch
    if ($LASTEXITCODE -ne 0) {
        throw "推送 $Branch 分支失败。"
    }
} else {
    Write-Output "[release.ps1] 远端 $Remote/$Branch 已包含提交 $($headSha.Substring(0, 7))，跳过推送 $Branch。"
}

# 5. 创建本地附注 Tag（使用临时 UTF-8 文件避免 Windows 控制台编码影响 Emoji/中文）
if ($tagAlreadyCreated) {
    Write-Output "[release.ps1] 本地标签已存在且校验通过：$tag"
} else {
    $tagMessage = if ($customNotes) {
        "🔖 Release Version $appVersion`n`n$customNotes`n"
    } else {
        "🔖 Release Version $appVersion`n"
    }
    $tempMsgFile = [System.IO.Path]::GetTempFileName()
    try {
        Write-Utf8NoBomFile -Path $tempMsgFile -Content $tagMessage
        & git -C $projectRoot tag -a $tag -F $tempMsgFile
        if ($LASTEXITCODE -ne 0) {
            throw "创建本地附注标签失败：$tag"
        }
    } finally {
        if (Test-Path -LiteralPath $tempMsgFile) {
            Remove-Item -LiteralPath $tempMsgFile -Force -ErrorAction SilentlyContinue
        }
    }
    Write-Output "[release.ps1] 已创建本地附注标签：$tag"
}

# 6. 推送 Tag 触发 .github/workflows/release.yml 自动校验 CI、签名构建与发布 GitHub Release
if ($NoPushTag) {
    Write-Output "[release.ps1] 已指定 -NoPushTag，未推送标签。手动触发发布请执行：git push $Remote refs/tags/$tag"
    exit 0
}

if ($hasPendingCodeChanges) {
    Write-Output '[release.ps1] 提示：本次推送包含代码改动，已触发远端 ci.yml；本地不再校验 CI 状态，若 release.yml 早于 ci.yml 运行失败，请在 ci.yml 通过后于 Actions 页面 Re-run。'
}

Write-Output "[release.ps1] 推送标签 $tag 至 $Remote，触发 GitHub Actions 正式构建与发布..."
& git -C $projectRoot push $Remote "refs/tags/$tag"
if ($LASTEXITCODE -ne 0) {
    throw "推送标签 $tag 失败（本地标签已创建，可修复网络后执行 git push $Remote refs/tags/$tag）。"
}

Write-Output '[release.ps1] 发布流程已触发！'
Write-Output "  Release 工作流：https://github.com/$repoSlug/actions/workflows/release.yml"
Write-Output "  Release 页面：  https://github.com/$repoSlug/releases/tag/$tag"
