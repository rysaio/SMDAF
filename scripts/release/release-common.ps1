Set-StrictMode -Version Latest

$script:ReleaseUtf8NoBom = New-Object System.Text.UTF8Encoding($false)
$OutputEncoding = $script:ReleaseUtf8NoBom
try { [Console]::InputEncoding = $script:ReleaseUtf8NoBom } catch {}
try { [Console]::OutputEncoding = $script:ReleaseUtf8NoBom } catch {}

$script:ReleaseVersionPattern = '^\d+\.\d+\.\d+(?:-(alpha|beta|rc)(?:\.\d+)?)?$'
$script:ReleaseTagPattern = '^v\d+\.\d+\.\d+(?:-(alpha|beta|rc)(?:\.\d+)?)?$'
$script:MaxVersionOnlyBacktrack = 50

function Get-ProjectRootFromScript([string]$ScriptDirectory) {
    return (Split-Path (Split-Path $ScriptDirectory -Parent) -Parent)
}

function Write-Utf8NoBomFile([string]$Path, [string]$Content) {
    $parent = Split-Path $Path -Parent
    if ($parent -and -not (Test-Path -LiteralPath $parent)) {
        $null = New-Item -ItemType Directory -Path $parent -Force
    }
    [System.IO.File]::WriteAllText($Path, $Content, $script:ReleaseUtf8NoBom)
}

function Invoke-GitCommand {
    param(
        [Parameter(Mandatory = $true)][string]$Root,
        [Parameter(Mandatory = $true)][string[]]$Arguments
    )

    $prevEap = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        $raw = @(& git -C $Root @Arguments 2>&1)
        $exitCode = $LASTEXITCODE
    } finally {
        $ErrorActionPreference = $prevEap
    }

    $lines = @($raw | ForEach-Object { "$_" })
    return [pscustomobject]@{
        ExitCode = $exitCode
        Lines    = $lines
        Text     = ($lines -join "`n").Trim()
    }
}

function Try-ConvertFromReleaseVersion([string]$InputVersion) {
    if ([string]::IsNullOrWhiteSpace($InputVersion)) { return $null }
    $trimmed = $InputVersion.Trim()
    $normalized = if ($trimmed.StartsWith('v')) { $trimmed.Substring(1) } else { $trimmed }
    $match = [regex]::Match($normalized, '^(?<major>\d+)\.(?<minor>\d+)\.(?<patch>\d+)(?:-(?<stage>alpha|beta|rc)(?:\.(?<pre>\d+))?)?$')
    if (-not $match.Success) { return $null }

    $major = [int]$match.Groups['major'].Value
    $minor = [int]$match.Groups['minor'].Value
    $patch = [int]$match.Groups['patch'].Value
    $stage = $match.Groups['stage'].Value
    $preText = $match.Groups['pre'].Value
    $preNum = if ($preText) { [int]$preText } else { 0 }

    if ($major -lt 0 -or $major -gt 209 -or $minor -lt 0 -or $minor -gt 99 -or $patch -lt 0 -or $patch -gt 99 -or $preNum -lt 0 -or $preNum -gt 199) {
        return $null
    }

    switch ($stage) {
        'alpha' { $stageRank = 1; $stageOffset = 100 + $preNum }
        'beta'  { $stageRank = 2; $stageOffset = 300 + $preNum }
        'rc'    { $stageRank = 3; $stageOffset = 500 + $preNum }
        ''      { $stageRank = 4; $stageOffset = 900 }
        default { return $null }
    }

    $versionCode = ($major * 10000000) + ($minor * 100000) + ($patch * 1000) + $stageOffset
    return [pscustomobject]@{
        Tag          = "v$normalized"
        Version      = $normalized
        Major        = $major
        Minor        = $minor
        Patch        = $patch
        Stage        = $stage
        StageRank    = $stageRank
        PreNum       = $preNum
        IsPrerelease = [bool]($stage -ne '')
        VersionCode  = $versionCode
    }
}

function ConvertFrom-ReleaseVersion([string]$InputVersion) {
    $parsed = Try-ConvertFromReleaseVersion -InputVersion $InputVersion
    if ($null -eq $parsed) {
        throw "非法版本号/标签格式或超出 Android 安装包编码范围（需满足 X.Y.Z 或 -alpha/-beta/-rc[.N]，且 major<=209, minor/patch<=99, pre<=199）：$InputVersion"
    }
    return $parsed
}

function Compare-ReleaseVersion {
    param(
        [Parameter(Mandatory = $true)]$Left,
        [Parameter(Mandatory = $true)]$Right
    )

    foreach ($field in @('Major', 'Minor', 'Patch', 'StageRank', 'PreNum')) {
        $lVal = [int]$Left.$field
        $rVal = [int]$Right.$field
        if ($lVal -lt $rVal) { return -1 }
        if ($lVal -gt $rVal) { return 1 }
    }
    return 0
}

function Read-ProjectVersion {
    param(
        [Parameter(Mandatory = $true)][string]$Root,
        [string]$Revision
    )

    if ($Revision) {
        $res = Invoke-GitCommand -Root $Root -Arguments @('show', "${Revision}:gradle.properties")
        if ($res.ExitCode -ne 0) {
            throw "无法读取提交 $Revision 的 gradle.properties（$($res.Text)）。"
        }
        $lines = $res.Lines
    } else {
        $propsPath = Join-Path $Root 'gradle.properties'
        if (-not (Test-Path -LiteralPath $propsPath)) {
            throw "未找到根目录 gradle.properties：$propsPath"
        }
        $lines = Get-Content -LiteralPath $propsPath -Encoding UTF8
    }

    foreach ($rawLine in $lines) {
        $line = $rawLine.Trim()
        if (-not $line -or $line.StartsWith('#') -or -not $line.Contains('=')) { continue }
        $pair = $line.Split('=', 2)
        if ($pair[0].Trim() -eq 'version') {
            $val = $pair[1].Trim()
            if ($val) { return $val }
        }
    }

    if ($Revision) {
        throw "提交 $Revision 的 gradle.properties 缺少 version 字段。"
    }
    throw '无法从根目录 gradle.properties 解析 version 字段（例如 version=0.2.3-rc）。'
}

function Set-ProjectVersion {
    param(
        [Parameter(Mandatory = $true)][string]$Root,
        [Parameter(Mandatory = $true)][string]$Version
    )

    $parsed = ConvertFrom-ReleaseVersion -InputVersion $Version
    $propsPath = Join-Path $Root 'gradle.properties'
    if (-not (Test-Path -LiteralPath $propsPath)) {
        throw "未找到根目录 gradle.properties：$propsPath"
    }

    $raw = [System.IO.File]::ReadAllText($propsPath, $script:ReleaseUtf8NoBom)
    $eol = if ($raw.Contains("`r`n")) { "`r`n" } else { "`n" }
    $hasTrailingNewline = $raw.EndsWith("`n")
    $lines = [regex]::Split($raw, '\r?\n')
    if ($hasTrailingNewline -and $lines.Length -gt 0 -and $lines[$lines.Length - 1] -eq '') {
        $lines = $lines[0..($lines.Length - 2)]
    }

    $updated = $false
    for ($i = 0; $i -lt $lines.Length; $i++) {
        $trimmed = $lines[$i].Trim()
        if (-not $trimmed -or $trimmed.StartsWith('#') -or -not $trimmed.Contains('=')) { continue }
        $pair = $lines[$i].Split('=', 2)
        if ($pair[0].Trim() -eq 'version') {
            $lines[$i] = "version=$($parsed.Version)"
            $updated = $true
            break
        }
    }
    if (-not $updated) {
        throw '未在根目录 gradle.properties 中找到 version= 配置行。'
    }

    $newContent = ($lines -join $eol) + $(if ($hasTrailingNewline) { $eol } else { '' })
    Write-Utf8NoBomFile -Path $propsPath -Content $newContent
    return $parsed.Version
}

function Test-GitCommitExists([string]$Root, [string]$Sha) {
    if ([string]::IsNullOrWhiteSpace($Sha)) { return $false }
    $res = Invoke-GitCommand -Root $Root -Arguments @('cat-file', '-e', "${Sha}^{commit}")
    return ($res.ExitCode -eq 0)
}

function Test-GitAncestor([string]$Root, [string]$Ancestor, [string]$Descendant) {
    $res = Invoke-GitCommand -Root $Root -Arguments @('merge-base', '--is-ancestor', $Ancestor, $Descendant)
    if ($res.ExitCode -eq 0) { return $true }
    if ($res.ExitCode -eq 1) { return $false }
    throw "检查提交 $Ancestor 是否属于 $Descendant 失败（$($res.Text)）。"
}

function Get-CommitParents([string]$Root, [string]$Sha) {
    $res = Invoke-GitCommand -Root $Root -Arguments @('rev-list', '--parents', '-n', '1', $Sha)
    if ($res.ExitCode -ne 0 -or -not $res.Text) {
        throw "读取提交父节点失败：$Sha"
    }
    $parts = $res.Text -split '\s+'
    if ($parts.Length -le 1) { return @() }
    return @($parts[1..($parts.Length - 1)])
}

function Test-VersionOnlyCommit([string]$Root, [string]$Sha) {
    $parents = @(Get-CommitParents -Root $Root -Sha $Sha)
    if ($parents.Count -ne 1) { return $false }

    $nameStatusRes = Invoke-GitCommand -Root $Root -Arguments @('diff-tree', '--no-commit-id', '--name-status', '-r', $Sha)
    if ($nameStatusRes.ExitCode -ne 0) {
        throw "检查提交变更文件失败：$Sha"
    }
    $nameStatus = @($nameStatusRes.Lines | Where-Object { $_.Trim() -ne '' })
    if ($nameStatus.Count -ne 1 -or $nameStatus[0].Trim() -ne "M`tgradle.properties") {
        return $false
    }

    $diffRes = Invoke-GitCommand -Root $Root -Arguments @('diff', '--unified=0', $parents[0], $Sha, '--', 'gradle.properties')
    if ($diffRes.ExitCode -ne 0) {
        throw "检查 gradle.properties 变更内容失败：$Sha"
    }
    $changedLines = @(
        $diffRes.Lines | Where-Object {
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

function Resolve-CiTargetCommit {
    param(
        [Parameter(Mandatory = $true)][string]$Root,
        [Parameter(Mandatory = $true)][string]$StartSha,
        [int]$MaxBacktrack = $script:MaxVersionOnlyBacktrack
    )

    $current = $StartSha
    for ($i = 0; $i -lt $MaxBacktrack; $i++) {
        if (Test-VersionOnlyCommit -Root $Root -Sha $current) {
            $parents = @(Get-CommitParents -Root $Root -Sha $current)
            $current = $parents[0]
        } else {
            return [pscustomobject]@{
                TargetSha       = $current
                ExceededLimit   = $false
                BacktrackedStep = $i
            }
        }
    }

    return [pscustomobject]@{
        TargetSha       = $current
        ExceededLimit   = $true
        BacktrackedStep = $MaxBacktrack
    }
}

function Get-GitHubRepoSlugFromRemote([string]$Root, [string]$Remote) {
    $res = Invoke-GitCommand -Root $Root -Arguments @('remote', 'get-url', $Remote)
    if ($res.ExitCode -ne 0 -or [string]::IsNullOrWhiteSpace($res.Text)) {
        return $null
    }
    $url = $res.Text.Trim()
    $m = [regex]::Match($url, '(?:github\.com[:/])([^/\s]+/[^/\s]+?)(?:\.git)?$')
    if ($m.Success) {
        return $m.Groups[1].Value
    }
    return $null
}

function Test-TransientGitNetworkError([string]$Text) {
    if ([string]::IsNullOrWhiteSpace($Text)) { return $false }
    if ($Text -match '(?i)Permission denied \(publickey\)|Authentication failed|Repository not found|! \[rejected\]|! \[remote rejected\]|pre-receive hook declined') {
        return $false
    }
    return ($Text -match '(?i)Connection closed by|Connection reset by|kex_exchange_identification|Could not read from remote repository|Broken pipe|Operation timed out|Connection timed out|SSL_ERROR_SYSCALL|Recv failure|unexpected EOF')
}

function Invoke-GitRemoteCommand {
    param(
        [Parameter(Mandatory = $true)][string]$Root,
        [Parameter(Mandatory = $true)][string[]]$Arguments,
        [int]$MaxAttempts = 3,
        [int]$RetryDelaySeconds = 2
    )

    if ($MaxAttempts -lt 1) { $MaxAttempts = 1 }
    $lastResult = $null
    for ($attempt = 1; $attempt -le $MaxAttempts; $attempt++) {
        $lastResult = Invoke-GitCommand -Root $Root -Arguments $Arguments
        if ($lastResult.ExitCode -eq 0) {
            return $lastResult
        }
        if ($attempt -lt $MaxAttempts -and (Test-TransientGitNetworkError -Text $lastResult.Text)) {
            Write-Output "[release] 远端连接瞬断（第 $attempt/$MaxAttempts 次），${RetryDelaySeconds} 秒后重试..."
            Start-Sleep -Seconds $RetryDelaySeconds
            continue
        }
        return $lastResult
    }
    return $lastResult
}

function Get-RemoteReleaseSnapshot {
    param(
        [Parameter(Mandatory = $true)][string]$Root,
        [Parameter(Mandatory = $true)][string]$Remote,
        [string]$Branch = ''
    )

    $refPatterns = New-Object System.Collections.Generic.List[string]
    $branchRefPath = ''
    if (-not [string]::IsNullOrWhiteSpace($Branch)) {
        $branchRefPath = "refs/heads/$Branch"
        $refPatterns.Add($branchRefPath)
    }
    $refPatterns.Add('refs/tags/v*')

    $args = @('ls-remote', $Remote) + $refPatterns.ToArray()
    $res = Invoke-GitRemoteCommand -Root $Root -Arguments $args
    if ($res.ExitCode -ne 0) {
        throw "查询远端 $Remote 状态失败，请检查网络连接与远端配置（$($res.Text)）。"
    }

    $branchSha = $null
    $rawByTag = @{}
    $peeledByTag = @{}
    foreach ($line in $res.Lines) {
        $trimmed = $line.Trim()
        if (-not $trimmed) { continue }
        $parts = $trimmed -split '\s+'
        if ($parts.Length -lt 2) { continue }
        $sha = $parts[0]
        $refName = $parts[1]
        if ($branchRefPath -and $refName -eq $branchRefPath) {
            $branchSha = $sha
            continue
        }
        if (-not $refName.StartsWith('refs/tags/')) { continue }
        $tagPart = $refName.Substring('refs/tags/'.Length)
        if ($tagPart.EndsWith('^{}')) {
            $baseName = $tagPart.Substring(0, $tagPart.Length - 3)
            $peeledByTag[$baseName] = $sha
        } else {
            $rawByTag[$tagPart] = $sha
        }
    }

    $tags = New-Object System.Collections.Generic.List[object]
    foreach ($tagName in $rawByTag.Keys) {
        $parsed = Try-ConvertFromReleaseVersion -InputVersion $tagName
        if ($null -eq $parsed) { continue }
        $commitSha = if ($peeledByTag.ContainsKey($tagName)) { $peeledByTag[$tagName] } else { $rawByTag[$tagName] }
        $tags.Add([pscustomobject]@{
            Tag       = $parsed.Tag
            Version   = $parsed.Version
            Parsed    = $parsed
            CommitSha = $commitSha
        })
    }

    return [pscustomobject]@{
        BranchSha = $branchSha
        Tags      = $tags.ToArray()
    }
}

function Get-RemoteBranchSha([string]$Root, [string]$Remote, [string]$Branch) {
    $refPath = "refs/heads/$Branch"
    $res = Invoke-GitRemoteCommand -Root $Root -Arguments @('ls-remote', '--heads', $Remote, $refPath)
    if ($res.ExitCode -ne 0) {
        throw "查询远端分支 $Remote/$Branch 失败，请检查网络连接与远端配置（$($res.Text)）。"
    }

    foreach ($line in $res.Lines) {
        $trimmed = $line.Trim()
        if (-not $trimmed) { continue }
        $parts = $trimmed -split '\s+'
        if ($parts.Length -ge 2 -and $parts[1] -eq $refPath) {
            return $parts[0]
        }
    }
    return $null
}

function Ensure-RemoteBranchCommitLocally([string]$Root, [string]$Remote, [string]$Branch, [string]$TargetSha) {
    if (Test-GitCommitExists -Root $Root -Sha $TargetSha) {
        return
    }
    $fetchRes = Invoke-GitRemoteCommand -Root $Root -Arguments @('fetch', '--no-tags', $Remote, $Branch)
    if ($fetchRes.ExitCode -ne 0) {
        throw "拉取远端分支 $Remote/$Branch 对象失败（$($fetchRes.Text)）。"
    }
    if (-not (Test-GitCommitExists -Root $Root -Sha $TargetSha)) {
        throw "拉取 $Remote/$Branch 后仍无法在本地定位提交 $TargetSha。"
    }
}

function Get-RemoteReleaseTags([string]$Root, [string]$Remote) {
    $snapshot = Get-RemoteReleaseSnapshot -Root $Root -Remote $Remote
    return $snapshot.Tags
}

function Invoke-GitHubRestApi {
    param(
        [Parameter(Mandatory = $true)][string]$Uri,
        [Parameter(Mandatory = $true)][string]$Token,
        [string]$Method = 'GET'
    )

    try {
        if (([Net.ServicePointManager]::SecurityProtocol -band [Net.SecurityProtocolType]::Tls12) -eq 0) {
            [Net.ServicePointManager]::SecurityProtocol = [Net.ServicePointManager]::SecurityProtocol -bor [Net.SecurityProtocolType]::Tls12
        }
    } catch {}

    $headers = @{
        'Accept'               = 'application/vnd.github+json'
        'Authorization'        = "Bearer $Token"
        'X-GitHub-Api-Version' = '2022-11-28'
        'User-Agent'           = 'smdaf-release-scripts'
    }
    return Invoke-RestMethod -Method $Method -Uri $Uri -Headers $headers -TimeoutSec 20
}

function Get-GitHubRemoteBranchSha([string]$RepoSlug, [string]$Branch, [string]$Token) {
    $escapedBranch = [System.Uri]::EscapeDataString($Branch)
    $uri = "https://api.github.com/repos/$RepoSlug/git/ref/heads/$escapedBranch"
    $resp = Invoke-GitHubRestApi -Uri $uri -Token $Token
    if ($resp -and $resp.object -and $resp.object.sha) {
        return [string]$resp.object.sha
    }
    return $null
}

function Test-GitHubAncestor([string]$RepoSlug, [string]$BaseSha, [string]$HeadSha, [string]$Token) {
    if ($BaseSha -eq $HeadSha) { return $true }
    $uri = "https://api.github.com/repos/$RepoSlug/compare/${BaseSha}...${HeadSha}"
    $resp = Invoke-GitHubRestApi -Uri $uri -Token $Token
    $status = [string]$resp.status
    return ($status -eq 'ahead' -or $status -eq 'identical')
}

function Expand-JsonArray($Value) {
    $list = New-Object System.Collections.Generic.List[object]
    if ($null -eq $Value) { return $list.ToArray() }
    foreach ($entry in @($Value)) {
        if ($entry -is [System.Array] -or $entry -is [System.Collections.IList]) {
            foreach ($sub in $entry) {
                if ($null -ne $sub) { $list.Add($sub) }
            }
        } elseif ($null -ne $entry) {
            $list.Add($entry)
        }
    }
    return $list.ToArray()
}

function Get-GitHubRemoteReleaseTags([string]$RepoSlug, [string]$Token) {
    $results = New-Object System.Collections.Generic.List[object]
    $page = 1
    while ($true) {
        $uri = "https://api.github.com/repos/$RepoSlug/tags?per_page=100&page=$page"
        $items = @(Expand-JsonArray (Invoke-GitHubRestApi -Uri $uri -Token $Token))
        if ($items.Count -eq 0) { break }
        foreach ($item in $items) {
            $tagName = [string]$item.name
            $parsed = Try-ConvertFromReleaseVersion -InputVersion $tagName
            if ($null -eq $parsed) { continue }
            $commitSha = if ($item.commit -and $item.commit.sha) { [string]$item.commit.sha } else { '' }
            $results.Add([pscustomobject]@{
                Tag       = $parsed.Tag
                Version   = $parsed.Version
                Parsed    = $parsed
                CommitSha = $commitSha
            })
        }
        if ($items.Count -lt 100) { break }
        $page++
    }
    return $results.ToArray()
}

function Get-GitHubPublishedReleases([string]$RepoSlug, [string]$Token) {
    $results = New-Object System.Collections.Generic.List[object]
    $page = 1
    while ($true) {
        $uri = "https://api.github.com/repos/$RepoSlug/releases?per_page=100&page=$page"
        $items = @(Expand-JsonArray (Invoke-GitHubRestApi -Uri $uri -Token $Token))
        if ($items.Count -eq 0) { break }
        foreach ($item in $items) {
            if ($item.draft) { continue }
            $tagName = [string]$item.tag_name
            $parsed = Try-ConvertFromReleaseVersion -InputVersion $tagName
            if ($null -eq $parsed) { continue }
            $results.Add([pscustomobject]@{
                Tag       = $parsed.Tag
                Version   = $parsed.Version
                Parsed    = $parsed
                CommitSha = $null
            })
        }
        if ($items.Count -lt 100) { break }
        $page++
    }
    return $results.ToArray()
}

function Get-GhCliPublishedReleases([string]$RepoSlug) {
    if (-not (Get-Command gh -ErrorAction SilentlyContinue)) {
        return @()
    }
    $prevEap = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        & gh auth status *> $null
        if ($LASTEXITCODE -ne 0) { return @() }
        $rawLines = @(& gh api "repos/$RepoSlug/releases?per_page=100" --paginate --jq '.[] | select(.draft == false) | .tag_name')
        if ($LASTEXITCODE -ne 0) { return @() }
    } finally {
        $ErrorActionPreference = $prevEap
    }

    $results = New-Object System.Collections.Generic.List[object]
    foreach ($line in $rawLines) {
        $tagName = "$line".Trim()
        if (-not $tagName) { continue }
        $parsed = Try-ConvertFromReleaseVersion -InputVersion $tagName
        if ($null -eq $parsed) { continue }
        $results.Add([pscustomobject]@{
            Tag       = $parsed.Tag
            Version   = $parsed.Version
            Parsed    = $parsed
            CommitSha = $null
        })
    }
    return $results.ToArray()
}

function Assert-VersionMonotonicity {
    param(
        [Parameter(Mandatory = $true)]$TargetParsed,
        [object[]]$RemoteTags = @(),
        [object[]]$RemoteReleases = @(),
        [string]$RemoteName = 'origin',
        [switch]$AllowExistingRemoteTag,
        [string]$EventName = ''
    )

    if (-not $AllowExistingRemoteTag) {
        $dupTag = @($RemoteTags | Where-Object { $null -ne $_ -and $_.Tag -eq $TargetParsed.Tag } | Select-Object -First 1)
        if ($dupTag.Count -gt 0) {
            throw "远端 $RemoteName 已存在标签 $($TargetParsed.Tag)，禁止重复或覆盖发布。"
        }
        $dupRelease = @($RemoteReleases | Where-Object { $null -ne $_ -and $_.Tag -eq $TargetParsed.Tag } | Select-Object -First 1)
        if ($dupRelease.Count -gt 0) {
            throw "GitHub Release 已存在版本 $($TargetParsed.Tag)，禁止重发已有版本。"
        }
    }

    $candidates = New-Object System.Collections.Generic.List[object]
    foreach ($item in @($RemoteTags) + @($RemoteReleases)) {
        if ($null -eq $item -or $null -eq $item.Parsed) { continue }
        if ($item.Tag -eq $TargetParsed.Tag) { continue }
        $candidates.Add($item)
    }

    $highest = $null
    foreach ($cand in $candidates) {
        if ($null -eq $highest -or (Compare-ReleaseVersion -Left $cand.Parsed -Right $highest.Parsed) -gt 0) {
            $highest = $cand
        }
    }

    if ($null -ne $highest) {
        $cmp = Compare-ReleaseVersion -Left $TargetParsed -Right $highest.Parsed
        if ($cmp -le 0) {
            if ($EventName -eq 'workflow_dispatch') {
                return [pscustomobject]@{
                    Warning  = "当前通过 workflow_dispatch 重新运行已有标签 $($TargetParsed.Tag)，线上已存在更高或同级版本 $($highest.Tag)。"
                    Previous = $highest
                }
            }
            throw "版本号必须严格大于线上最新版本：当前为 $($TargetParsed.Tag)（versionCode=$($TargetParsed.VersionCode)），但线上已存在 $($highest.Tag)（versionCode=$($highest.Parsed.VersionCode)）。请提升版本号后重试。"
        }
    }

    return [pscustomobject]@{
        Warning  = $null
        Previous = $highest
    }
}

function Get-PreviousReleaseTag {
    param(
        [Parameter(Mandatory = $true)][string]$Root,
        [Parameter(Mandatory = $true)][string]$TargetRef,
        [Parameter(Mandatory = $true)][string]$CurrentTag,
        [object[]]$RemoteTags = @()
    )

    $targetLookup = Invoke-GitCommand -Root $Root -Arguments @('rev-parse', "${TargetRef}^{commit}")
    if ($targetLookup.ExitCode -ne 0 -or -not $targetLookup.Text) {
        throw "无法解析目标提交 $TargetRef（$($targetLookup.Text)）。"
    }
    $targetCommit = $targetLookup.Text

    $sortedTags = New-Object System.Collections.Generic.List[object]
    foreach ($item in @($RemoteTags)) {
        if ($null -eq $item -or $null -eq $item.Parsed) { continue }
        if ($item.Tag -eq $CurrentTag) { continue }
        $sortedTags.Add($item)
    }

    # Sort descending by SemVer so the highest reachable remote release tag is selected first
    $ordered = $sortedTags.ToArray()
    for ($i = 0; $i -lt $ordered.Length; $i++) {
        for ($j = $i + 1; $j -lt $ordered.Length; $j++) {
            if ((Compare-ReleaseVersion -Left $ordered[$j].Parsed -Right $ordered[$i].Parsed) -gt 0) {
                $tmp = $ordered[$i]
                $ordered[$i] = $ordered[$j]
                $ordered[$j] = $tmp
            }
        }
    }

    foreach ($cand in $ordered) {
        if ([string]::IsNullOrWhiteSpace($cand.CommitSha)) { continue }
        if (-not (Test-GitCommitExists -Root $Root -Sha $cand.CommitSha)) { continue }
        if (Test-GitAncestor -Root $Root -Ancestor $cand.CommitSha -Descendant $targetCommit) {
            return $cand
        }
    }

    return $null
}

function Format-ReleaseCommitItem([string]$Subject) {
    $text = $Subject.Trim()
    $prMatch = [regex]::Match($text, '\s*\(#(\d+)\)\s*$')
    if ($prMatch.Success) {
        $text = $text.Substring(0, $prMatch.Index).Trim()
    }

    $hasEmoji = $text -match '^(:[a-z0-9_+-]+:|[\u2600-\u27BF]|[\uD83C-\uD83E][\uDC00-\uDFFF])'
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

function Build-ReleaseChangesSection {
    param(
        [Parameter(Mandatory = $true)][string]$Root,
        [Parameter(Mandatory = $true)][string]$Tag,
        [Parameter(Mandatory = $true)][string]$TargetRef,
        $PrevTagInfo = $null,
        [string]$CustomNotes = ''
    )

    if (-not [string]::IsNullOrWhiteSpace($CustomNotes)) {
        $trimmed = $CustomNotes.Trim()
        if ($trimmed -match '^##\s+') { return $trimmed }
        return "## 更新内容`n`n$trimmed"
    }

    $targetCommitRes = Invoke-GitCommand -Root $Root -Arguments @('rev-parse', "${TargetRef}^{commit}")
    if ($targetCommitRes.ExitCode -ne 0 -or -not $targetCommitRes.Text) {
        throw "无法解析目标提交 $TargetRef。"
    }
    $targetCommit = $targetCommitRes.Text

    $revRange = if ($null -ne $PrevTagInfo -and -not [string]::IsNullOrWhiteSpace($PrevTagInfo.CommitSha)) {
        "$($PrevTagInfo.CommitSha)..$targetCommit"
    } else {
        $targetCommit
    }

    $logRes = Invoke-GitCommand -Root $Root -Arguments @('log', '--no-merges', '--format=%s', $revRange)
    if ($logRes.ExitCode -ne 0) {
        throw "读取 Git 提交日志失败（范围：$revRange，$($logRes.Text)）。"
    }

    $items = New-Object System.Collections.Generic.List[string]
    foreach ($entry in $logRes.Lines) {
        $subject = $entry.Trim()
        if (-not $subject) { continue }
        if ($subject -imatch '^(🔖\s*Release Version\b|release:\s*v)') { continue }
        $items.Add((Format-ReleaseCommitItem -Subject $subject))
    }

    if ($items.Count -gt 0) {
        return "## 更新内容`n`n" + ($items -join "`n")
    }
    return "## 更新内容`n`n* 🔖 发布版本 $Tag"
}
