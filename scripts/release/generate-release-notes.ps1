[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)][string]$Tag,
    [string]$TargetRef = 'HEAD',
    [string]$Remote = 'origin',
    [string]$RepoSlug = 'rysaio/SMDAF',
    [string]$NotesFile,
    [string]$NotesText,
    [string]$ChangesOutPath,
    [string]$GitHubOutputPath,
    [AllowEmptyCollection()][object[]]$RemoteTags,
    [switch]$PassThru
)

$ErrorActionPreference = 'Stop'
. (Join-Path $PSScriptRoot 'release-common.ps1')
$projectRoot = Get-ProjectRootFromScript -ScriptDirectory $PSScriptRoot

$Tag = $Tag.Trim()
if ($Tag -notmatch $script:ReleaseTagPattern) {
    throw "Tag 格式非法（需满足 vX.Y.Z 或预发布后缀）：$Tag"
}
$parsedTag = ConvertFrom-ReleaseVersion -InputVersion $Tag
if ($Tag -cne $parsedTag.Tag) {
    throw "Tag 格式非法：$Tag"
}

$effectiveNotes = ''
if ($NotesFile) {
    $resolved = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($NotesFile)
    if (-not (Test-Path -LiteralPath $resolved)) {
        throw "指定的发布说明文件不存在：$resolved"
    }
    $raw = (Get-Content -LiteralPath $resolved -Raw -Encoding UTF8).Trim()
    if (-not $raw) {
        throw "发布说明文件为空：$resolved"
    }
    $effectiveNotes = $raw
} elseif (-not [string]::IsNullOrWhiteSpace($NotesText)) {
    $effectiveNotes = $NotesText.Trim()
} else {
    $tagLookup = Invoke-GitCommand -Root $projectRoot -Arguments @('rev-parse', '--verify', '--quiet', "refs/tags/$Tag")
    if ($tagLookup.ExitCode -eq 0 -and -not [string]::IsNullOrWhiteSpace($tagLookup.Text)) {
        $bodyRes = Invoke-GitCommand -Root $projectRoot -Arguments @('tag', '-l', '--format=%(contents:body)', $Tag)
        if ($bodyRes.ExitCode -eq 0 -and -not [string]::IsNullOrWhiteSpace($bodyRes.Text)) {
            $effectiveNotes = $bodyRes.Text
        }
    }
}

$token = $env:GITHUB_TOKEN
$remoteTags = if ($PSBoundParameters.ContainsKey('RemoteTags')) {
    @($RemoteTags)
} elseif (-not [string]::IsNullOrWhiteSpace($token)) {
    @(Get-GitHubRemoteReleaseTags -RepoSlug $RepoSlug -Token $token)
} else {
    @(Get-RemoteReleaseTags -Root $projectRoot -Remote $Remote)
}

$prevTagInfo = Get-PreviousReleaseTag -Root $projectRoot -TargetRef $TargetRef -CurrentTag $Tag -RemoteTags $remoteTags
$prevTag = if ($null -ne $prevTagInfo) { $prevTagInfo.Tag } else { '' }

$changesSection = Build-ReleaseChangesSection `
    -Root $projectRoot `
    -Tag $Tag `
    -TargetRef $TargetRef `
    -PrevTagInfo $prevTagInfo `
    -CustomNotes $effectiveNotes

$compareLine = if ($prevTag) {
    "**完整变更日志**：https://github.com/$RepoSlug/compare/$prevTag...$Tag"
} else {
    "**发布标签**：https://github.com/$RepoSlug/releases/tag/$Tag"
}
$prerelease = if ($parsedTag.IsPrerelease) { 'true' } else { 'false' }

if ($ChangesOutPath) {
    $resolvedOut = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($ChangesOutPath)
    Write-Utf8NoBomFile -Path $resolvedOut -Content ($changesSection.Trim() + "`n")
}

if ($GitHubOutputPath) {
    $outputLines = @(
        "tag=$Tag"
        "version=$($parsedTag.Version)"
        "prev_tag=$prevTag"
        "prerelease=$prerelease"
        "compare_line=$compareLine"
    )
    $existing = if (Test-Path -LiteralPath $GitHubOutputPath) {
        [System.IO.File]::ReadAllText($GitHubOutputPath, $script:ReleaseUtf8NoBom)
    } else {
        ''
    }
    $suffix = ($outputLines -join "`n") + "`n"
    Write-Utf8NoBomFile -Path $GitHubOutputPath -Content ($existing + $suffix)
}

if ($PassThru) {
    return [pscustomobject]@{
        Tag             = $Tag
        Version         = $parsedTag.Version
        VersionCode     = $parsedTag.VersionCode
        PrevTag         = $prevTag
        Prerelease      = $prerelease
        ChangesMarkdown = $changesSection
        CompareLine     = $compareLine
    }
}
