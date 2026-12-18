[CmdletBinding()]
param(
    [string]$Tag,
    [string]$Commit,
    [string]$Remote = 'origin',
    [string]$Branch = 'main',
    [string]$RepoSlug = 'rysaio/SMDAF',
    [string]$EventName = '',
    [string]$GitHubOutputPath = '',
    [switch]$BranchPushed,
    [switch]$AllowExistingRemoteTag,
    [switch]$VerifyCi,
    [switch]$DeferCiToWorkflow,
    [switch]$CheckGitHubReleases,
    [AllowEmptyCollection()][object[]]$RemoteTags,
    [AllowEmptyCollection()][object[]]$RemoteReleases
)

$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'release-common.ps1')
$projectRoot = Get-ProjectRootFromScript -ScriptDirectory $PSScriptRoot

function Fail([string]$Message) {
    [Console]::Error.WriteLine("[verify-release-tag] $Message")
    exit 1
}

function Get-CiRunsForCommit {
    param(
        [Parameter(Mandatory = $true)][string]$RepoSlug,
        [Parameter(Mandatory = $true)][string]$Sha,
        [Parameter(Mandatory = $true)][string]$BranchName,
        [Parameter(Mandatory = $true)][string]$Token
    )

    $uri = "https://api.github.com/repos/$RepoSlug/actions/workflows/ci.yml/runs?head_sha=$Sha&per_page=20"
    try {
        $payload = Invoke-GitHubRestApi -Uri $uri -Token $Token
    } catch {
        Fail "查询 ci.yml 状态失败（$($_.Exception.Message)），无法确认提交 $($Sha.Substring(0, 7)) 是否已通过 CI。"
    }

    return @(
        $payload.workflow_runs | Where-Object {
            $null -ne $_ -and
            [string]$_.head_branch -eq $BranchName -and
            ([string]$_.event -eq 'push' -or [string]$_.event -eq 'workflow_dispatch')
        }
    )
}

try {
    if ([string]::IsNullOrWhiteSpace($Tag)) {
        Fail '缺少 -Tag 参数（例如 v0.2.3-rc）。'
    }
    $Tag = $Tag.Trim()
    if ($Tag -notmatch $script:ReleaseTagPattern) {
        Fail "标签 $Tag 格式非法，应为 vX.Y.Z 或 vX.Y.Z-alpha/beta/rc[.N]。"
    }
    $parsedTag = ConvertFrom-ReleaseVersion -InputVersion $Tag
    if ($Tag -cne $parsedTag.Tag) {
        Fail "标签格式非法：$Tag"
    }

    $tagRef = "refs/tags/$Tag"
    $tagLookup = Invoke-GitCommand -Root $projectRoot -Arguments @('rev-parse', '--verify', '--quiet', $tagRef)
    $tagExists = ($tagLookup.ExitCode -eq 0 -and -not [string]::IsNullOrWhiteSpace($tagLookup.Text))

    if ($tagExists) {
        $tagType = Invoke-GitCommand -Root $projectRoot -Arguments @('cat-file', '-t', $tagRef)
        if ($tagType.ExitCode -ne 0 -or $tagType.Text -ne 'tag') {
            Fail "标签 $Tag 不是附注标签，Release Notes 会缺少标签正文。请先 git tag -d $Tag，再用 git tag -a 重建。"
        }
        $tagCommitRes = Invoke-GitCommand -Root $projectRoot -Arguments @('rev-parse', "${tagRef}^{commit}")
        if ($tagCommitRes.ExitCode -ne 0 -or -not $tagCommitRes.Text) {
            Fail "无法解析标签 $Tag 指向的提交。"
        }
        $tagCommit = $tagCommitRes.Text
    } elseif ($Commit) {
        $commitLookup = Invoke-GitCommand -Root $projectRoot -Arguments @('rev-parse', "${Commit}^{commit}")
        if ($commitLookup.ExitCode -ne 0 -or -not $commitLookup.Text) {
            Fail "无法解析提交 $Commit。"
        }
        $tagCommit = $commitLookup.Text
    } else {
        Fail "本地不存在标签 $Tag，也未指定 -Commit。"
    }

    if ($Commit) {
        $commitLookup = Invoke-GitCommand -Root $projectRoot -Arguments @('rev-parse', "${Commit}^{commit}")
        if ($commitLookup.ExitCode -ne 0 -or -not $commitLookup.Text) {
            Fail "无法解析提交 $Commit。"
        }
        if ($tagExists -and $commitLookup.Text -ne $tagCommit) {
            Fail "标签 $Tag 指向 $tagCommit，与待推送提交 $($commitLookup.Text) 不一致。"
        }
    }

    $propVersion = Read-ProjectVersion -Root $projectRoot -Revision $tagCommit
    if ($propVersion -ne $parsedTag.Version) {
        $shortSha = $tagCommit.Substring(0, 7)
        Fail "标签 $Tag 与提交 $shortSha 的 gradle.properties version=$propVersion 不一致。请先更新 version 并提交，再重建标签：git tag -d $Tag"
    }

    if (-not $VerifyCi) {
        $branchRef = "refs/heads/$Branch"
        $branchLookup = Invoke-GitCommand -Root $projectRoot -Arguments @('rev-parse', '--verify', '--quiet', $branchRef)
        if ($branchLookup.ExitCode -ne 0) {
            Fail "未找到本地分支 $Branch。"
        }
        if (-not (Test-GitAncestor -Root $projectRoot -Ancestor $tagCommit -Descendant $branchRef)) {
            Fail "标签 $Tag 所在提交 $($tagCommit.Substring(0, 7)) 不在本地 $Branch 分支历史中，release 校验会拒绝发布。"
        }
    }

    $token = $env:GITHUB_TOKEN
    $useGitHubApi = $VerifyCi -or (-not [string]::IsNullOrWhiteSpace($token))

    if ($useGitHubApi) {
        if ([string]::IsNullOrWhiteSpace($token)) {
            Fail '启用 CI / GitHub API 校验时缺少 GITHUB_TOKEN 环境变量。'
        }
        if (-not $BranchPushed) {
            $remoteMainSha = $null
            try {
                $remoteMainSha = Get-GitHubRemoteBranchSha -RepoSlug $RepoSlug -Branch $Branch -Token $token
            } catch {
                Fail "查询远端分支 $RepoSlug/$Branch 失败：$($_.Exception.Message)"
            }
            if (-not $remoteMainSha) {
                Fail "远端仓库 $RepoSlug 不存在分支 $Branch。"
            }
            $onMain = $false
            if ($tagCommit -eq $remoteMainSha) {
                $onMain = $true
            } elseif (Test-GitCommitExists -Root $projectRoot -Sha $remoteMainSha) {
                $onMain = Test-GitAncestor -Root $projectRoot -Ancestor $tagCommit -Descendant $remoteMainSha
            } else {
                $onMain = Test-GitHubAncestor -RepoSlug $RepoSlug -BaseSha $tagCommit -HeadSha $remoteMainSha -Token $token
            }
            if (-not $onMain) {
                Fail "标签 $Tag 所在提交 $($tagCommit.Substring(0, 7)) 未包含在远端 $Branch 分支（$($remoteMainSha.Substring(0, 7))），拒绝发布。"
            }
        }
        $remoteTags = @(Get-GitHubRemoteReleaseTags -RepoSlug $RepoSlug -Token $token)
        $remoteReleases = @(Get-GitHubPublishedReleases -RepoSlug $RepoSlug -Token $token)
    } else {
        $hasPreloadedTags = $PSBoundParameters.ContainsKey('RemoteTags')
        if (-not $BranchPushed) {
            if (-not $hasPreloadedTags) {
                $snapshot = Get-RemoteReleaseSnapshot -Root $projectRoot -Remote $Remote -Branch $Branch
                $remoteMainSha = $snapshot.BranchSha
                $remoteTags = @($snapshot.Tags)
                $hasPreloadedTags = $true
            } else {
                $remoteMainSha = Get-RemoteBranchSha -Root $projectRoot -Remote $Remote -Branch $Branch
            }
            if (-not $remoteMainSha) {
                Fail "远端 $Remote 不存在分支 $Branch，请先推送 $Branch 并等待 ci.yml 通过。"
            }
            Ensure-RemoteBranchCommitLocally -Root $projectRoot -Remote $Remote -Branch $Branch -TargetSha $remoteMainSha
            if (-not (Test-GitAncestor -Root $projectRoot -Ancestor $tagCommit -Descendant $remoteMainSha)) {
                Fail "标签 $Tag 所在提交 $($tagCommit.Substring(0, 7)) 尚未推送至远端 $Remote/$Branch（真实位置 $($remoteMainSha.Substring(0, 7))），release 找不到该提交的 $Branch 分支 CI 记录。请先推送 $Branch 并等待 ci.yml 通过。"
            }
        }
        if (-not $hasPreloadedTags) {
            $remoteTags = @(Get-RemoteReleaseTags -Root $projectRoot -Remote $Remote)
        } else {
            $remoteTags = @($RemoteTags)
        }
        $remoteReleases = if ($PSBoundParameters.ContainsKey('RemoteReleases')) {
            @($RemoteReleases)
        } elseif ($CheckGitHubReleases) {
            @(Get-GhCliPublishedReleases -RepoSlug $RepoSlug)
        } else {
            @()
        }
    }

    $monoResult = Assert-VersionMonotonicity `
        -TargetParsed $parsedTag `
        -RemoteTags $remoteTags `
        -RemoteReleases $remoteReleases `
        -RemoteName $Remote `
        -AllowExistingRemoteTag:$AllowExistingRemoteTag `
        -EventName $EventName

    if ($monoResult.Warning) {
        Write-Output "[verify-release-tag] 提示：$($monoResult.Warning)"
    }

    if ($VerifyCi) {
        $current = $tagCommit
        $found = $false
        $deferredReason = ''
        for ($i = 0; $i -lt $script:MaxVersionOnlyBacktrack; $i++) {
            $runs = @(Get-CiRunsForCommit -RepoSlug $RepoSlug -Sha $current -BranchName $Branch -Token $token)
            $passedRun = $runs | Where-Object { [string]$_.status -eq 'completed' -and [string]$_.conclusion -eq 'success' } | Select-Object -First 1
            if ($null -ne $passedRun) {
                if ($current -eq $tagCommit) {
                    Write-Output "[verify-release-tag] 目标提交 $($current.Substring(0, 7)) 已通过 $Branch 分支 CI：#$($passedRun.id) ($($passedRun.html_url))，将跳过重复测试直接构建 APK。"
                } else {
                    Write-Output "[verify-release-tag] 目标提交 $($tagCommit.Substring(0, 7)) 仅包含 gradle.properties 版本号变更，已校验最近非纯版本变更提交 $($current.Substring(0, 7)) 通过 $Branch 分支 CI：#$($passedRun.id) ($($passedRun.html_url))，将跳过重复测试直接构建 APK。"
                }
                $found = $true
                break
            }

            if (Test-VersionOnlyCommit -Root $projectRoot -Sha $current) {
                $parents = @(Get-CommitParents -Root $projectRoot -Sha $current)
                $parent = $parents[0]
                Write-Output "[verify-release-tag] 提交 $($current.Substring(0, 7)) 仅包含 gradle.properties 版本号变更且未直接运行 CI，继续检查父提交 $($parent.Substring(0, 7))..."
                $current = $parent
                continue
            }

            $pendingRun = $runs | Where-Object { [string]$_.status -ne 'completed' } | Select-Object -First 1
            if ($null -ne $pendingRun) {
                $deferredReason = "提交 $($current.Substring(0, 7)) 的 ci.yml 仍在运行中（status=$($pendingRun.status)）：$($pendingRun.html_url)"
                if ($DeferCiToWorkflow) { break }
                Fail "${deferredReason}。请等待 CI 通过后重新运行本工作流。"
            }
            $failedRun = $runs | Sort-Object -Property created_at -Descending | Select-Object -First 1
            if ($null -ne $failedRun) {
                $deferredReason = "提交 $($current.Substring(0, 7)) 的历史 ci.yml 未通过（conclusion=$($failedRun.conclusion)）：$($failedRun.html_url)"
                if ($DeferCiToWorkflow) { break }
                Fail "${deferredReason}，拒绝发布。"
            }

            if ($current -eq $tagCommit) {
                $deferredReason = "提交 $($current.Substring(0, 7)) 尚未在 $Branch 分支完成 ci.yml"
            } else {
                $deferredReason = "目标提交 $($tagCommit.Substring(0, 7)) 对应的最近非纯版本变更提交 $($current.Substring(0, 7)) 尚未在 $Branch 分支完成 ci.yml"
            }
            if ($DeferCiToWorkflow) { break }
            Fail "${deferredReason}，拒绝发布。请先推送至 $Branch 并等待 CI 通过后再触发 Release。"
        }

        if (-not $found -and -not $deferredReason) {
            $deferredReason = "从 $($tagCommit.Substring(0, 7)) 连续回溯超过 $($script:MaxVersionOnlyBacktrack) 个纯版本变更提交仍未找到已通过 CI 的提交"
            if (-not $DeferCiToWorkflow) {
                Fail "${deferredReason}，拒绝发布。"
            }
        }

        if (-not $found -and $DeferCiToWorkflow) {
            Write-Output "[verify-release-tag] ${deferredReason}；将在当前 Release 工作流中先执行 CI 测试再构建并发布 APK。"
        }

        if ($GitHubOutputPath) {
            $ciPassedVal = if ($found) { 'true' } else { 'false' }
            $existingOut = if (Test-Path -LiteralPath $GitHubOutputPath) {
                [System.IO.File]::ReadAllText($GitHubOutputPath, $script:ReleaseUtf8NoBom)
            } else {
                ''
            }
            Write-Utf8NoBomFile -Path $GitHubOutputPath -Content ($existingOut + "ci_passed=$ciPassedVal`n")
        }
    }

    $prevText = if ($monoResult.Previous) { "，上一线上版本 $($monoResult.Previous.Tag)" } else { '' }
    Write-Output "[verify-release-tag] 通过：$Tag -> $($tagCommit.Substring(0, 7))（gradle.properties version=$propVersion，versionCode=$($parsedTag.VersionCode)$prevText）"
} catch {
    Fail $_.Exception.Message
}
