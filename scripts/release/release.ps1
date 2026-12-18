[CmdletBinding()]
param(
    [Parameter(Position = 0)][string]$Version,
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

# 1. 校验工作区与分支状态（先保证工作区干净，再自动修改版本号并提交）
$dirtyRes = Invoke-GitCommand -Root $projectRoot -Arguments @('status', '--porcelain')
if ($dirtyRes.ExitCode -ne 0) { throw '检查 Git 工作区状态失败。' }
if ($dirtyRes.Text) {
    throw '工作区存在未提交改动，拒绝发起发布。请先提交或暂存业务改动后再运行 release.ps1（脚本会自动更新 gradle.properties 并生成版本提交）。'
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

$customNotes = Read-CustomNotesFile -NotesPath $NotesFile
$currentPropVersion = Read-ProjectVersion -Root $projectRoot

# 2. 获取真实远端分支与标签/Release 状态，解析目标版本号并执行前置单调性校验
$remoteSnapshot = Get-RemoteReleaseSnapshot -Root $projectRoot -Remote $Remote -Branch $Branch
$remoteMainSha = $remoteSnapshot.BranchSha
$remoteTags = @($remoteSnapshot.Tags)
$remoteReleases = if ($remoteRepoSlug) { @(Get-GhCliPublishedReleases -RepoSlug $repoSlug) } else { @() }

if ([string]::IsNullOrWhiteSpace($Version)) {
    $currentParsed = ConvertFrom-ReleaseVersion -InputVersion $currentPropVersion
    $alreadyReleased = $false
    try {
        $null = Assert-VersionMonotonicity -TargetParsed $currentParsed -RemoteTags $remoteTags -RemoteReleases $remoteReleases -RemoteName $Remote
    } catch {
        $alreadyReleased = $true
    }

    if ($alreadyReleased) {
        if ([Environment]::UserInteractive -and -not [Console]::IsInputRedirected) {
            $inputVer = Read-Host "当前 gradle.properties 版本 ($currentPropVersion) 已发布或低于线上版本，请输入新版本号（例如 0.2.4）"
            if ([string]::IsNullOrWhiteSpace($inputVer)) {
                throw '未输入新版本号，已取消发布。'
            }
            $parsedVersion = ConvertFrom-ReleaseVersion -InputVersion $inputVer
        } else {
            throw "当前 gradle.properties 版本 ($currentPropVersion) 已发布或低于线上版本，请传入 -Version <version>（例如 .\scripts\release\release.ps1 0.2.4）。"
        }
    } else {
        $parsedVersion = $currentParsed
    }
} else {
    $parsedVersion = ConvertFrom-ReleaseVersion -InputVersion $Version
}

$appVersion = $parsedVersion.Version
$tag = $parsedVersion.Tag
$needsVersionBump = ($appVersion -cne $currentPropVersion)

# 修改 gradle.properties 之前先校验远端单调性，避免产生脏提交
$monoResult = Assert-VersionMonotonicity `
    -TargetParsed $parsedVersion `
    -RemoteTags $remoteTags `
    -RemoteReleases $remoteReleases `
    -RemoteName $Remote

# 3. 校验远端分支快进与本地未推送改动范围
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

# 4. 校验本地标签状态
$tagAlreadyCreated = $false
$effectiveNotes = $customNotes
$existingLocalTag = Invoke-GitCommand -Root $projectRoot -Arguments @('rev-parse', '--verify', '--quiet', "refs/tags/$tag")
if ($existingLocalTag.ExitCode -eq 0 -and $existingLocalTag.Text) {
    if ($needsVersionBump) {
        throw "本地已存在标签 $tag，但当前需要创建新的版本提交（$currentPropVersion -> $appVersion）。请先删除旧标签后重试：git tag -d $tag"
    }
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

# 5. 控制台预览中文 Release Notes（与 .github/workflows/release.yml 共用同一份生成逻辑，不写本地文件）
$notesSummary = & (Join-Path $PSScriptRoot 'generate-release-notes.ps1') `
    -Tag $tag `
    -TargetRef $headSha `
    -Remote $Remote `
    -RepoSlug $repoSlug `
    -NotesText $effectiveNotes `
    -RemoteTags $remoteTags `
    -PassThru

$prevDisplay = if ($notesSummary.PrevTag) { $notesSummary.PrevTag } else { '无（首个版本）' }
$bumpDisplay = if ($needsVersionBump) { "$currentPropVersion -> $appVersion（将自动更新 gradle.properties 并提交）" } else { "$appVersion（已在当前提交中）" }
Write-Output "[release.ps1] 准备发布版本：$tag（versionCode=$($notesSummary.VersionCode)，版本变更：$bumpDisplay，分支 $Branch，对比基线 $prevDisplay）"
Write-Output '---------- Release Notes 预览 ----------'
Write-Output $notesSummary.ChangesMarkdown
Write-Output ''
Write-Output $notesSummary.CompareLine
Write-Output '----------------------------------------'

if ($hasPendingCodeChanges) {
    Write-Output '[release.ps1] 远端预期流程：检测到未推送的代码改动，推送后 release.yml 将在工作流内先执行 CI 测试，通过后再构建发布 APK。'
} else {
    Write-Output '[release.ps1] 远端预期流程：代码改动已推送（仅含版本变更或分支已同步）；若对应非版本提交已通过 ci.yml 将直接构建 APK，否则将在 release.yml 内先执行 CI 测试再构建发布 APK。'
}

if ($DryRun) {
    Write-Output '[release.ps1] DryRun 模式：校验通过，未修改 gradle.properties，也未执行提交、打标与推送。'
    exit 0
}

# 6. 自动更新 gradle.properties 并提交（仅当目标版本与当前 gradle.properties 不一致时）
if ($needsVersionBump) {
    $null = Set-ProjectVersion -Root $projectRoot -Version $appVersion
    & git -C $projectRoot add gradle.properties
    if ($LASTEXITCODE -ne 0) {
        throw '暂存 gradle.properties 失败。'
    }
    $tempCommitMsgFile = [System.IO.Path]::GetTempFileName()
    try {
        Write-Utf8NoBomFile -Path $tempCommitMsgFile -Content "🔖 Release Version $appVersion`n"
        & git -C $projectRoot commit -F $tempCommitMsgFile
        if ($LASTEXITCODE -ne 0) {
            throw "自动提交版本变更失败（🔖 Release Version $appVersion）。"
        }
    } finally {
        if (Test-Path -LiteralPath $tempCommitMsgFile) {
            Remove-Item -LiteralPath $tempCommitMsgFile -Force -ErrorAction SilentlyContinue
        }
    }
    $headRes = Invoke-GitCommand -Root $projectRoot -Arguments @('rev-parse', 'HEAD')
    if ($headRes.ExitCode -ne 0 -or -not $headRes.Text) { throw '提交版本变更后无法读取 HEAD。' }
    $headSha = $headRes.Text
    Write-Output "[release.ps1] 已自动更新 gradle.properties 并提交：$($headSha.Substring(0, 7))（🔖 Release Version $appVersion）"
}

# 7. 调用共享校验脚本完成提交与标签一致性校验（复用已获取的远端快照，避免重复查询）
if ($remoteRepoSlug) {
    & (Join-Path $PSScriptRoot 'verify-release-tag.ps1') -Tag $tag -Commit $headSha -Remote $Remote -Branch $Branch -RepoSlug $repoSlug -BranchPushed -CheckGitHubReleases -RemoteTags $remoteTags -RemoteReleases $remoteReleases
} else {
    & (Join-Path $PSScriptRoot 'verify-release-tag.ps1') -Tag $tag -Commit $headSha -Remote $Remote -Branch $Branch -RepoSlug $repoSlug -BranchPushed -RemoteTags $remoteTags -RemoteReleases $remoteReleases
}
if ($LASTEXITCODE -ne 0) {
    throw "标签 $tag 本地校验未通过，已中止发布。"
}

# 8. 创建本地附注 Tag（使用临时 UTF-8 文件避免 Windows 控制台编码影响 Emoji/中文）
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

function Invoke-ReleasePush([string[]]$PushArguments, [string]$FailureMessage) {
    $pushRes = Invoke-GitRemoteCommand -Root $projectRoot -Arguments $PushArguments
    foreach ($line in $pushRes.Lines) {
        if (-not [string]::IsNullOrWhiteSpace($line)) {
            Write-Output $line
        }
    }
    if ($pushRes.ExitCode -ne 0) {
        throw $FailureMessage
    }
}

# 9. 推送主分支与 Tag，触发 .github/workflows/release.yml（第 7 步已完成校验，跳过重复 pre-push 查询）
if ($NoPushTag) {
    if ($remoteMainSha -ne $headSha) {
        Write-Output "[release.ps1] 推送 $Branch 分支至 $Remote..."
        Invoke-ReleasePush -PushArguments @('push', '--no-verify', $Remote, $Branch) -FailureMessage "推送 $Branch 分支失败。"
    } else {
        Write-Output "[release.ps1] 远端 $Remote/$Branch 已包含提交 $($headSha.Substring(0, 7))，跳过推送 $Branch。"
    }
    Write-Output "[release.ps1] 已指定 -NoPushTag，未推送标签。手动触发发布请执行：git push $Remote refs/tags/$tag"
    exit 0
}

if ($remoteMainSha -ne $headSha) {
    Write-Output "[release.ps1] 推送 $Branch 分支与标签 $tag 至 $Remote，触发 GitHub Actions 发布流程..."
    Invoke-ReleasePush `
        -PushArguments @('push', '--no-verify', $Remote, $Branch, "refs/tags/$tag") `
        -FailureMessage "推送 $Branch 分支与标签 $tag 失败（本地提交与标签已创建，可修复网络后执行 git push $Remote $Branch refs/tags/$tag）。"
} else {
    Write-Output "[release.ps1] 远端 $Remote/$Branch 已包含提交 $($headSha.Substring(0, 7))，跳过推送 $Branch。"
    Write-Output "[release.ps1] 推送标签 $tag 至 $Remote，触发 GitHub Actions 发布流程..."
    Invoke-ReleasePush `
        -PushArguments @('push', '--no-verify', $Remote, "refs/tags/$tag") `
        -FailureMessage "推送标签 $tag 失败（本地标签已创建，可修复网络后执行 git push $Remote refs/tags/$tag）。"
}

Write-Output '[release.ps1] 发布流程已触发！'
Write-Output "  Release 工作流：https://github.com/$repoSlug/actions/workflows/release.yml"
Write-Output "  Release 页面：  https://github.com/$repoSlug/releases/tag/$tag"
