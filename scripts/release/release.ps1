[CmdletBinding()]
param(
    [string]$Version,
    [string]$NotesFile,
    [string]$Remote = 'origin',
    [string]$Branch = 'main',
    [int]$CiTimeoutMinutes = 30,
    [switch]$DryRun,
    [switch]$NoPushTag,
    [switch]$SkipCiWait
)

$ErrorActionPreference = 'Stop'
$utf8NoBom = New-Object System.Text.UTF8Encoding($false)
$OutputEncoding = $utf8NoBom
try { [Console]::InputEncoding = $utf8NoBom } catch {}
try { [Console]::OutputEncoding = $utf8NoBom } catch {}
$projectRoot = Split-Path (Split-Path $PSScriptRoot -Parent) -Parent
$repoSlug = 'rysaio/SMDAF'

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
    throw '无法从根目录 gradle.properties 解析 version 字段（例如 version=0.2.0-alpha.2）。'
}

function Read-CustomNotes([string]$notesPath) {
    if (-not $notesPath) { return $null }
    $resolved = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($notesPath)
    if (-not (Test-Path -LiteralPath $resolved)) {
        throw "指定的发布说明文件不存在：$resolved"
    }
    $raw = (Get-Content -LiteralPath $resolved -Raw -Encoding UTF8).Trim()
    if (-not $raw) {
        throw "发布说明文件为空：$resolved"
    }
    return $raw
}

function Format-CommitItem([string]$subject) {
    $text = $subject.Trim()
    $prMatch = [regex]::Match($text, '\s*\(#(\d+)\)\s*$')
    if ($prMatch.Success) {
        $text = $text.Substring(0, $prMatch.Index).Trim()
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

    return "* $text"
}

function Build-ChangesSection([string]$root, [string]$tag, [string]$prevTag, [string]$customNotes) {
    if ($customNotes) {
        if ($customNotes -match '^##\s+') { return $customNotes }
        return "## 更新内容`n`n$customNotes"
    }

    $revRange = if ($prevTag) { "$prevTag..HEAD" } else { 'HEAD' }
    $entries = @(& git -C $root log --no-merges '--format=%s' $revRange)
    if ($LASTEXITCODE -ne 0) {
        throw "读取 Git 提交日志失败（范围：$revRange）。"
    }
    $items = New-Object System.Collections.Generic.List[string]
    foreach ($entry in $entries) {
        $subject = $entry.Trim()
        if (-not $subject) { continue }
        if ($subject -match '^(🔖\s*Release Version\b|release:\s*v)') { continue }
        $items.Add((Format-CommitItem -subject $subject))
    }
    if ($items.Count -gt 0) {
        return "## 更新内容`n`n" + ($items -join "`n")
    }
    return "## 更新内容`n`n* 🔖 发布版本 $tag"
}

function Get-CommitParents([string]$root, [string]$sha) {
    $raw = (& git -C $root rev-list --parents -n 1 $sha).Trim()
    if ($LASTEXITCODE -ne 0 -or -not $raw) {
        throw "读取提交父节点失败：$sha"
    }
    $parts = $raw -split '\s+'
    if ($parts.Length -le 1) { return @() }
    return @($parts[1..($parts.Length - 1)])
}

function Test-VersionOnlyCommit([string]$root, [string]$sha) {
    $parents = @(Get-CommitParents -root $root -sha $sha)
    if ($parents.Count -ne 1) { return $false }

    $nameStatus = @(& git -C $root diff-tree --no-commit-id --name-status -r $sha | Where-Object { $_.Trim() -ne '' })
    if ($LASTEXITCODE -ne 0) {
        throw "检查提交变更文件失败：$sha"
    }
    if ($nameStatus.Count -ne 1 -or $nameStatus[0].Trim() -ne "M`tgradle.properties") {
        return $false
    }

    $diffLines = @(& git -C $root diff --unified=0 $parents[0] $sha -- gradle.properties)
    if ($LASTEXITCODE -ne 0) {
        throw "检查 gradle.properties 变更内容失败：$sha"
    }
    $changedLines = @(
        $diffLines | Where-Object {
            ($_ -match '^[+-]') -and (-not $_.StartsWith('+++ ')) -and (-not $_.StartsWith('--- '))
        }
    )
    if ($changedLines.Count -eq 0) { return $false }
    foreach ($line in $changedLines) {
        if ($line -notmatch '^[+-]\s*version\s*=') {
            return $false
        }
    }
    return $true
}

function Resolve-CiCheckPlan([string]$root, [string]$headSha, [string]$remoteName, [string]$branchName) {
    $triggeredByPush = $true
    $remoteRef = "refs/remotes/$remoteName/$branchName"
    $remoteSha = (& git -C $root rev-parse --verify --quiet $remoteRef 2>$null)
    if ($LASTEXITCODE -eq 0 -and $remoteSha) {
        $remoteSha = $remoteSha.Trim()
        if ($remoteSha -eq $headSha) {
            $triggeredByPush = $false
        } else {
            $pushFiles = @(& git -C $root diff --name-only "$remoteSha..$headSha" | Where-Object { $_.Trim() -ne '' })
            if ($LASTEXITCODE -eq 0 -and $pushFiles.Count -gt 0) {
                $nonGradlePropFiles = @($pushFiles | Where-Object { $_.Trim() -ne 'gradle.properties' })
                if ($nonGradlePropFiles.Count -eq 0) {
                    $triggeredByPush = $false
                }
            }
        }
    }

    $fallbackSha = $headSha
    for ($i = 0; $i -lt 50; $i++) {
        if (Test-VersionOnlyCommit -root $root -sha $fallbackSha) {
            $fallbackSha = @(Get-CommitParents -root $root -sha $fallbackSha)[0]
        } else {
            break
        }
    }

    return [pscustomobject]@{
        HeadSha         = $headSha
        TriggeredByPush = $triggeredByPush
        FallbackSha     = $fallbackSha
    }
}

function Get-CiRunsForSha([string]$slug, [string]$sha, [string]$branchName) {
    $endpoint = "repos/$slug/actions/workflows/ci.yml/runs?head_sha=$sha&event=push&per_page=20"
    $jqFilter = '[.workflow_runs[] | {id, status, conclusion, head_branch, html_url, created_at}]'
    $rawJson = (& gh api $endpoint --jq $jqFilter) -join "`n"
    if ($LASTEXITCODE -ne 0) {
        throw "查询 GitHub Actions CI 状态失败（$endpoint）。"
    }
    if (-not $rawJson.Trim()) { return @() }
    $runs = @($rawJson | ConvertFrom-Json)
    return @($runs | Where-Object { $_.head_branch -eq $branchName })
}

function Wait-CiSuccess([string]$slug, [pscustomobject]$ciPlan, [string]$branchName, [string]$tagName, [int]$timeoutMinutes) {
    if (-not (Get-Command gh -ErrorAction SilentlyContinue)) {
        throw '未找到 GitHub CLI (gh)，无法等待 .github/workflows/ci.yml 状态。请安装并登录 gh，或手动在 GitHub 确认 CI 通过后再打 Tag 推送。'
    }
    & gh auth status *> $null
    if ($LASTEXITCODE -ne 0) {
        throw 'GitHub CLI (gh) 尚未登录，请先执行 gh auth login 后重试。'
    }

    $targetSha = $ciPlan.HeadSha
    $appearSeconds = 90

    if (-not $ciPlan.TriggeredByPush) {
        $headRuns = @(Get-CiRunsForSha -slug $slug -sha $ciPlan.HeadSha -branchName $branchName)
        $headPassed = $headRuns | Where-Object { $_.status -eq 'completed' -and $_.conclusion -eq 'success' } | Select-Object -First 1
        if ($headPassed) {
            Write-Output "[release.ps1] 提交 $($ciPlan.HeadSha.Substring(0, 7)) 已通过 CI：#$($headPassed.id) ($($headPassed.html_url))"
            return
        }

        if ($ciPlan.FallbackSha -ne $ciPlan.HeadSha) {
            Write-Output "[release.ps1] 本次推送仅变更 gradle.properties 版本号，不会重复触发 ci.yml；改为校验最近非纯版本变更提交 $($ciPlan.FallbackSha.Substring(0, 7)) 的 CI 状态..."
            $targetSha = $ciPlan.FallbackSha
            $appearSeconds = 15
        } else {
            $appearSeconds = 15
        }
    }

    $overallDeadline = (Get-Date).AddMinutes($timeoutMinutes)
    $appearDeadline = (Get-Date).AddSeconds($appearSeconds)
    $watchedRunIds = New-Object System.Collections.Generic.HashSet[string]

    Write-Output "[release.ps1] 正在检查/等待 $branchName 分支提交 $($targetSha.Substring(0, 7)) 的 CI（.github/workflows/ci.yml）结果..."

    while ((Get-Date) -lt $overallDeadline) {
        $runs = @(Get-CiRunsForSha -slug $slug -sha $targetSha -branchName $branchName)

        $passedRun = $runs | Where-Object { $_.status -eq 'completed' -and $_.conclusion -eq 'success' } | Select-Object -First 1
        if ($passedRun) {
            Write-Output "[release.ps1] CI 已通过：#$($passedRun.id) ($($passedRun.html_url))"
            return
        }

        if ($runs.Count -eq 0) {
            if ((Get-Date) -ge $appearDeadline) {
                throw "未检测到提交 $targetSha 在 $branchName 分支触发的 ci.yml 运行记录，已中止创建标签 $tagName。请检查 GitHub Actions 页面（https://github.com/$slug/actions/workflows/ci.yml）。"
            }
            Start-Sleep -Seconds 5
            continue
        }

        $latestRun = $runs | Sort-Object -Property created_at -Descending | Select-Object -First 1
        if ($latestRun.status -eq 'completed') {
            throw "CI 未通过（conclusion=$($latestRun.conclusion)），已中止创建标签 $tagName（无需清理远端标签）：$($latestRun.html_url)"
        }

        $runId = [string]$latestRun.id
        if (-not $watchedRunIds.Contains($runId)) {
            $null = $watchedRunIds.Add($runId)
            Write-Output "[release.ps1] 等待 CI 运行完成：#$runId ($($latestRun.html_url))"
            & gh run watch $runId --repo $slug --interval 10
        } else {
            Start-Sleep -Seconds 5
        }
    }

    throw "等待 CI 超时（超过 ${timeoutMinutes} 分钟），已中止创建标签 $tagName。"
}

# 1. 读取并校验项目版本（单一事实源：gradle.properties）
$appVersion = Read-ProjectVersion -root $projectRoot
if ($appVersion -notmatch '^\d+\.\d+\.\d+(?:-(alpha|beta|rc)(?:\.\d+)?)?$') {
    throw "gradle.properties 中的 version 格式非法（需满足 X.Y.Z 或 -alpha/-beta/-rc 后缀）：$appVersion"
}
if ($Version -and $Version -ne $appVersion) {
    throw "参数 -Version ($Version) 与 gradle.properties 中的 version ($appVersion) 不一致。"
}
$tag = "v$appVersion"
$customNotes = Read-CustomNotes -notesPath $NotesFile

# 2. 校验本地 Git 状态（不执行任何本地构建，也不在 artifacts/ 写入副本）
$dirty = & git -C $projectRoot status --porcelain
if ($LASTEXITCODE -ne 0) { throw '检查 Git 工作区状态失败。' }
if ($dirty) {
    throw '工作区存在未提交改动，拒绝发起发布。请先提交版本变更（例如 git commit -m "🔖 Release Version <version>"）后再执行。'
}

$currentBranch = (& git -C $projectRoot rev-parse --abbrev-ref HEAD).Trim()
if ($LASTEXITCODE -ne 0) { throw '读取当前 Git 分支失败。' }
if ($currentBranch -ne $Branch) {
    throw "当前分支为 $currentBranch，正式发布仅允许在 $Branch 分支执行（或显式指定 -Branch）。"
}

$existingLocalTag = (& git -C $projectRoot tag -l $tag)
if ($LASTEXITCODE -ne 0) { throw "检查本地标签失败：$tag" }
if ($existingLocalTag) {
    throw "本地标签已存在：$tag"
}

$headSha = (& git -C $projectRoot rev-parse HEAD).Trim()
if ($LASTEXITCODE -ne 0 -or -not $headSha) { throw '无法获取当前 HEAD 提交哈希。' }
$ciPlan = Resolve-CiCheckPlan -root $projectRoot -headSha $headSha -remoteName $Remote -branchName $Branch

# 3. 控制台预览中文 Release Notes（与 .github/workflows/release.yml 保持一致，不写本地文件）
$prevTag = ''
$prevDescribe = & git -C $projectRoot describe --tags --abbrev=0 HEAD 2>$null
if ($LASTEXITCODE -eq 0 -and $prevDescribe) {
    $prevTag = $prevDescribe.Trim()
}
$changesSection = Build-ChangesSection -root $projectRoot -tag $tag -prevTag $prevTag -customNotes $customNotes
$compareLine = if ($prevTag) {
    "**完整变更日志**：https://github.com/$repoSlug/compare/$prevTag...$tag"
} else {
    "**发布标签**：https://github.com/$repoSlug/releases/tag/$tag"
}

Write-Output "[release.ps1] 准备发布版本：$tag（提交 $($headSha.Substring(0, 7))，分支 $Branch）"
Write-Output '---------- Release Notes 预览 ----------'
Write-Output $changesSection
Write-Output ''
Write-Output $compareLine
Write-Output '----------------------------------------'

if ($DryRun) {
    Write-Output "[release.ps1] DryRun 模式：校验通过，未执行推送与打标签。"
    if ($ciPlan.TriggeredByPush) {
        Write-Output "  CI 预期：推送 $Branch 将触发 ci.yml，等待提交 $($ciPlan.HeadSha.Substring(0, 7)) 通过后再创建并推送标签 $tag。"
    } elseif ($ciPlan.FallbackSha -ne $ciPlan.HeadSha) {
        Write-Output "  CI 预期：本次推送仅变更 gradle.properties 版本号（不触发 ci.yml），将复用最近非纯版本变更提交 $($ciPlan.FallbackSha.Substring(0, 7)) 的 CI 结果。"
    } else {
        Write-Output "  CI 预期：将检查提交 $($ciPlan.HeadSha.Substring(0, 7)) 是否已通过 ci.yml。"
    }
    Write-Output "  后续正式步骤：git push $Remote $Branch -> 确认 ci.yml 已通过 -> git tag -a $tag -> git push $Remote refs/tags/$tag"
    exit 0
}

# 4. 校验远端不存在同名标签
$existingRemoteTag = & git -C $projectRoot ls-remote --tags $Remote "refs/tags/$tag"
if ($LASTEXITCODE -ne 0) {
    throw "查询远端标签失败，请检查网络连接与远端配置：$Remote"
}
if ($existingRemoteTag) {
    throw "远端 $Remote 已存在标签：$tag"
}

# 5. 先推送主分支并等待 .github/workflows/ci.yml 变绿，避免 CI 失败产生脏 Tag
Write-Output "[release.ps1] 推送 $Branch 分支至 $Remote..."
& git -C $projectRoot push $Remote $Branch
if ($LASTEXITCODE -ne 0) {
    throw "推送 $Branch 分支失败。"
}

if (-not $SkipCiWait) {
    Wait-CiSuccess -slug $repoSlug -ciPlan $ciPlan -branchName $Branch -tagName $tag -timeoutMinutes $CiTimeoutMinutes
} else {
    Write-Output "[release.ps1] 已指定 -SkipCiWait：跳过本地等待 ci.yml，将由 release.yml 的 verify 阶段校验对应提交是否已通过 ci.yml。"
}

# 6. CI 变绿后创建本地附注 Tag（使用临时 UTF-8 文件避免 Windows 控制台编码影响 Emoji/中文）
$tagMessage = if ($customNotes) {
    "🔖 Release Version $appVersion`n`n$customNotes`n"
} else {
    "🔖 Release Version $appVersion`n"
}
$tempMsgFile = [System.IO.Path]::GetTempFileName()
try {
    [System.IO.File]::WriteAllText($tempMsgFile, $tagMessage, (New-Object System.Text.UTF8Encoding($false)))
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

# 7. 推送 Tag 触发 .github/workflows/release.yml 自动签名构建与发布 GitHub Release
if ($NoPushTag) {
    Write-Output "[release.ps1] 已指定 -NoPushTag，未推送标签。手动触发发布请执行：git push $Remote refs/tags/$tag"
    exit 0
}

Write-Output "[release.ps1] 推送标签 $tag 至 $Remote，触发 GitHub Actions 正式构建与发布..."
& git -C $projectRoot push $Remote "refs/tags/$tag"
if ($LASTEXITCODE -ne 0) {
    throw "推送标签 $tag 失败（本地标签已创建，可修复网络后执行 git push $Remote refs/tags/$tag）。"
}

Write-Output "[release.ps1] 发布流程已触发！"
Write-Output "  Release 工作流：https://github.com/$repoSlug/actions/workflows/release.yml"
Write-Output "  Release 页面：  https://github.com/$repoSlug/releases/tag/$tag"
