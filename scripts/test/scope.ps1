[CmdletBinding()]
param(
    [Parameter(Position = 0)]
    [string[]]$Scope = @(),
    [switch]$Compile,
    [switch]$Lint,
    [switch]$Apk,
    [switch]$SkipTests,
    [switch]$Offline,
    [switch]$List,
    [string]$GradlePath,
    [string[]]$GradleArguments = @()
)

$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path (Split-Path $PSScriptRoot -Parent) -Parent

$scopeMap = [ordered]@{
    home = @{
        Area    = 'feature/home + data/feed'
        Tests   = [ordered]@{ 'feature:home' = 'com.smdaf.app.feature.home.*'; 'core:data' = 'com.smdaf.app.data.feed.*' }
        Summary = '首页关注流、展开折叠与 FollowingRepository'
    }
    author = @{
        Area    = 'feature/author + data/author'
        Tests   = [ordered]@{ 'feature:author' = 'com.smdaf.app.feature.author.*' }
        Summary = 'UP 主主页、投稿视频与动态分页'
    }
    search = @{
        Area    = 'feature/search'
        Tests   = [ordered]@{ 'feature:search' = 'com.smdaf.app.feature.search.*' }
        Summary = '主动搜索、UP 主检索与搜索记录'
    }
    library = @{
        Area    = 'feature/library + data/library'
        Tests   = [ordered]@{ 'feature:library' = 'com.smdaf.app.feature.library.*'; 'core:data' = 'com.smdaf.app.data.library.*' }
        Summary = '我的片库：历史浏览记录与收藏夹'
    }
    video = @{
        Area    = 'feature/video + player/*'
        Tests   = [ordered]@{ 'feature:video' = 'com.smdaf.app.feature.video.*'; 'core:playback' = 'com.smdaf.app.feature.video.*' }
        Summary = '视频详情、评论AI入口与播放器手势/控制逻辑'
    }
    settings = @{
        Area    = 'feature/settings + core/settings'
        Tests   = [ordered]@{ 'feature:settings' = 'com.smdaf.app.feature.settings.*' }
        Summary = '全局设置（账号、外观、播放设置、AI 与通知）'
    }
    login = @{
        Area    = 'feature/login'
        Tests   = [ordered]@{ 'feature:login' = 'com.smdaf.app.feature.login.*' }
        Summary = 'WebView 登录 URL 白名单策略'
    }
    bilibili = @{
        Area    = 'data/bilibili'
        Tests   = [ordered]@{ 'core:data' = 'com.smdaf.app.data.bilibili.*' }
        Summary = 'B 站接口映射、WBI 签名、错误域与选流'
    }
    discussion = @{
        Area    = 'data/comments + data/ai'
        Tests   = [ordered]@{ 'core:data' = 'com.smdaf.app.data.comments.*', 'com.smdaf.app.data.ai.*' }
        Summary = '评论质量过滤与 OpenAI 兼容讨论总结'
    }
    ui = @{
        Area    = 'ui/* + navigation/*'
        Tests   = [ordered]@{ 'core:ui' = 'com.smdaf.app.ui.*'; 'core:navigation' = 'com.smdaf.app.navigation.*' }
        Summary = '主题字号、高刷适配、可折叠头部与导航栈'
    }
    boundary = @{
        Area    = 'architecture/*'
        Tests   = [ordered]@{ 'app' = 'com.smdaf.app.architecture.*' }
        Summary = '生产代码与休眠 Agent 隔离守卫'
    }
    agent = @{
        Area    = 'agent/*'
        Tests   = [ordered]@{ 'agent' = 'com.smdaf.app.agent.*' }
        Summary = '休眠 Agent 网关与工具边界'
    }
}

if ($List) {
    Write-Output '可用单域工作空间（Scope）：'
    foreach ($entry in $scopeMap.GetEnumerator()) {
        $filters = $entry.Value.Tests.Values | ForEach-Object { $_ }
        $filters = $filters -join ', '
        Write-Output ("  {0,-11} | {1,-30} | {2} ({3})" -f $entry.Key, $entry.Value.Area, $entry.Value.Summary, $filters)
    }
    exit 0
}

$requestedScopes = @(
    $Scope |
        ForEach-Object { $_ -split ',' } |
        ForEach-Object { $_.Trim().ToLowerInvariant() } |
        Where-Object { $_ }
) | Select-Object -Unique

if (-not $SkipTests -and $requestedScopes.Count -eq 0) {
    Write-Error "请指定至少一个 Scope，或使用 -List 查看可用列表。示例：.\scripts\test\scope.ps1 video -Apk"
}

$unknown = @($requestedScopes | Where-Object { -not $scopeMap.Contains($_) })
if ($unknown.Count -gt 0) {
    $available = ($scopeMap.Keys -join ', ')
    Write-Error "未知 Scope: $($unknown -join ', ')。可选值：$available"
}

if (-not $GradlePath) {
    $GradlePath = Join-Path $projectRoot 'gradlew.bat'
}

$testsByModule = [ordered]@{}
foreach ($item in $requestedScopes) {
    foreach ($entry in $scopeMap[$item].Tests.GetEnumerator()) {
        $testsByModule[$entry.Key] = @($testsByModule[$entry.Key]; $entry.Value) |
            Where-Object { $_ } | Select-Object -Unique
    }
}

$buildArguments = New-Object System.Collections.Generic.List[string]
$buildArguments.Add('-p')
$buildArguments.Add($projectRoot)
if ($Compile -and -not $Apk) {
    $buildArguments.Add(':app:compileDebugKotlin')
}
if ($Lint) {
    $buildArguments.Add(':app:lintDebug')
}
if ($Apk) {
    $buildArguments.Add(':app:assembleRelease')
    $buildArguments.Add('-PrequireReleaseSigning=true')
}
if (-not $SkipTests) {
    foreach ($entry in $testsByModule.GetEnumerator()) {
        $task = if ($entry.Key -eq 'agent') { 'test' } else { 'testDebugUnitTest' }
        $buildArguments.Add(":$($entry.Key):$task")
        foreach ($pattern in $entry.Value) {
            $buildArguments.Add('--tests')
            $buildArguments.Add($pattern)
        }
    }
} elseif (-not $Compile -and -not $Lint -and -not $Apk) {
    Write-Error '使用 -SkipTests 时请至少指定 -Compile、-Lint 或 -Apk 之一。'
}
$buildArguments.Add('--console=plain')
if ($Offline) {
    $buildArguments.Add('--offline')
}
foreach ($extra in $GradleArguments) {
    $buildArguments.Add($extra)
}

if ($requestedScopes.Count -gt 0) {
    Write-Output "[scope.ps1] Scope: $($requestedScopes -join ', ')"
}
if ($SkipTests) {
    Write-Output '[scope.ps1] Filters: (skipped)'
} else {
    foreach ($entry in $testsByModule.GetEnumerator()) {
        Write-Output "[scope.ps1] $($entry.Key): $($entry.Value -join ', ')"
    }
}

& $GradlePath @buildArguments
if ($LASTEXITCODE -ne 0) {
    exit $LASTEXITCODE
}

if ($Apk) {
    $releaseDir = Join-Path $projectRoot 'app/build/outputs/apk/release'
    $metadataPath = Join-Path $releaseDir 'output-metadata.json'
    if (-not (Test-Path -LiteralPath $metadataPath)) {
        throw "未找到 Release 产物元数据：$metadataPath"
    }
    $metadata = Get-Content -LiteralPath $metadataPath -Raw | ConvertFrom-Json
    $element = @($metadata.elements)[0]
    if ($element.outputFile.EndsWith('-unsigned.apk')) {
        throw "构建产出为未签名包（$($element.outputFile)），请检查 keystore.properties 配置。"
    }
    $sourceApk = Join-Path $releaseDir $element.outputFile
    $devDir = Join-Path $projectRoot 'artifacts/dev'
    $null = New-Item -ItemType Directory -Path $devDir -Force
    $devApk = Join-Path $devDir 'smdaf-dev.apk'
    Copy-Item -LiteralPath $sourceApk -Destination $devApk -Force
    $sizeMb = [Math]::Round((Get-Item -LiteralPath $devApk).Length / 1MB, 2)
    $sha256 = (Get-FileHash -LiteralPath $devApk -Algorithm SHA256).Hash.ToLowerInvariant()
    Write-Output "[scope.ps1] 测试包已就绪：$devApk (${sizeMb} MB, SHA256: $sha256)"
}
