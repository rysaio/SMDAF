[CmdletBinding()]
param(
    [Parameter(Position = 0)]
    [string[]]$Scope = @(),
    [switch]$Compile,
    [switch]$Lint,
    [switch]$Apk,
    [switch]$SkipTests,
    [switch]$Online,
    [switch]$List,
    [string]$GradlePath,
    [string[]]$GradleArguments = @()
)

$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path (Split-Path $PSScriptRoot -Parent) -Parent

$scopeMap = [ordered]@{
    home = @{
        Area    = 'feature/home + data/feed'
        Tests   = @('com.smdaf.app.feature.home.*', 'com.smdaf.app.data.feed.*')
        Summary = '首页关注流、展开折叠与 FollowingRepository'
    }
    author = @{
        Area    = 'feature/author + data/author'
        Tests   = @('com.smdaf.app.feature.author.*')
        Summary = 'UP 主主页、投稿视频与动态分页'
    }
    search = @{
        Area    = 'feature/search'
        Tests   = @('com.smdaf.app.feature.search.*')
        Summary = '主动搜索、UP 主检索与搜索记录'
    }
    library = @{
        Area    = 'feature/library + data/library'
        Tests   = @('com.smdaf.app.feature.library.*')
        Summary = '我的片库：历史浏览记录与收藏夹'
    }
    video = @{
        Area    = 'feature/video + player/*'
        Tests   = @('com.smdaf.app.feature.video.*')
        Summary = '视频详情、评论AI入口与播放器手势/控制逻辑'
    }
    settings = @{
        Area    = 'feature/settings + core/settings'
        Tests   = @('com.smdaf.app.feature.settings.*')
        Summary = '全局设置（字号、通知、后台播放、循环、比例、AI）'
    }
    login = @{
        Area    = 'feature/login'
        Tests   = @('com.smdaf.app.feature.login.*')
        Summary = 'WebView 登录 URL 白名单策略'
    }
    bilibili = @{
        Area    = 'data/bilibili'
        Tests   = @('com.smdaf.app.data.bilibili.*')
        Summary = 'B 站接口映射、WBI 签名、错误域与选流'
    }
    discussion = @{
        Area    = 'data/comments + data/ai'
        Tests   = @('com.smdaf.app.data.comments.*', 'com.smdaf.app.data.ai.*')
        Summary = '评论质量过滤与 OpenAI 兼容讨论总结'
    }
    ui = @{
        Area    = 'ui/* + navigation/*'
        Tests   = @('com.smdaf.app.ui.*', 'com.smdaf.app.navigation.*')
        Summary = '主题字号、高刷适配、可折叠头部与导航栈'
    }
    boundary = @{
        Area    = 'architecture/*'
        Tests   = @('com.smdaf.app.architecture.*')
        Summary = '生产代码与休眠 Agent 隔离守卫'
    }
    agent = @{
        Area    = 'agent/*'
        Tests   = @('com.smdaf.app.agent.*')
        Summary = '休眠 Agent 网关与工具边界'
    }
}

if ($List) {
    Write-Output '可用单域工作空间（Scope）：'
    foreach ($entry in $scopeMap.GetEnumerator()) {
        $filters = $entry.Value.Tests -join ', '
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
    Write-Error "请指定至少一个 Scope，或使用 -List 查看可用列表。示例：.\scripts\test\scope.ps1 video"
}

$unknown = @($requestedScopes | Where-Object { -not $scopeMap.Contains($_) })
if ($unknown.Count -gt 0) {
    $available = ($scopeMap.Keys -join ', ')
    Write-Error "未知 Scope: $($unknown -join ', ')。可选值：$available"
}

if (-not $GradlePath) {
    $bundledGradle = Join-Path $projectRoot 'tools\gradle-8.13\bin\gradle.bat'
    if (Test-Path $bundledGradle) {
        $GradlePath = $bundledGradle
    } else {
        $GradlePath = Join-Path $projectRoot 'gradlew.bat'
    }
}

$testFilters = New-Object System.Collections.Generic.List[string]
foreach ($item in $requestedScopes) {
    foreach ($pattern in $scopeMap[$item].Tests) {
        if (-not $testFilters.Contains($pattern)) {
            $testFilters.Add($pattern)
        }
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
    $buildArguments.Add(':app:assembleDebug')
}
if (-not $SkipTests) {
    $buildArguments.Add(':app:testDebugUnitTest')
    foreach ($pattern in $testFilters) {
        $buildArguments.Add('--tests')
        $buildArguments.Add($pattern)
    }
} elseif (-not $Compile -and -not $Lint -and -not $Apk) {
    Write-Error '使用 -SkipTests 时请至少指定 -Compile、-Lint 或 -Apk 之一。'
}
$buildArguments.Add('--console=plain')
if (-not $Online) {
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
    Write-Output "[scope.ps1] Filters: $($testFilters -join ', ')"
}

& $GradlePath @buildArguments
if ($LASTEXITCODE -ne 0) {
    exit $LASTEXITCODE
}
