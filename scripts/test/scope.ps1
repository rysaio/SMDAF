[CmdletBinding()]
param(
    [Parameter(Position = 0)]
    [string[]]$Scope = @(),
    [switch]$Changed,
    [switch]$Compile,
    [switch]$Lint,
    [switch]$Apk,
    [switch]$Clean,
    [switch]$SkipTests,
    [switch]$Offline,
    [switch]$Raw,
    [switch]$List,
    [string]$GradlePath,
    [string[]]$GradleArguments = @()
)

$ErrorActionPreference = 'Stop'
$projectRoot = Split-Path (Split-Path $PSScriptRoot -Parent) -Parent
. (Join-Path $PSScriptRoot 'gradle-summary.ps1')

$scopeMap = [ordered]@{
    home = @{
        Area    = 'feature/home + data/feed'
        Tests   = [ordered]@{ 'feature:home' = 'com.smdaf.app.feature.home.*'; 'core:data' = 'com.smdaf.app.data.feed.*' }
        Summary = '首页关注流、展开折叠与 FollowingRepository'
    }
    author = @{
        Area    = 'feature/author'
        Tests   = [ordered]@{ 'feature:author' = 'com.smdaf.app.feature.author.*' }
        Summary = 'UP 主主页、投稿视频与动态分页'
    }
    search = @{
        Area    = 'feature/search + data/recommend'
        Tests   = [ordered]@{ 'feature:search' = 'com.smdaf.app.feature.search.*'; 'core:data' = 'com.smdaf.app.data.recommend.*' }
        Summary = '主动搜索、UP 主检索、发现推荐过滤与已读记录'
    }
    library = @{
        Area    = 'feature/library + data/library'
        Tests   = [ordered]@{ 'feature:library' = 'com.smdaf.app.feature.library.*'; 'core:data' = 'com.smdaf.app.data.library.*' }
        Summary = '我的片库：历史浏览记录与收藏夹'
    }
    memc = @{
        Area    = 'core/memc'
        Tests   = [ordered]@{ 'core:memc' = 'com.smdaf.app.memc.*' }
        Summary = '独立 GPU 实时 60fps 补帧策略、多方案注册与帧步进'
    }
    video = @{
        Area    = 'feature/video + core/playback + core/mpv + core/memc + core/vfi + core/vfi-qnn'
        Tests   = [ordered]@{ 'feature:video' = 'com.smdaf.app.feature.video.*'; 'core:playback' = 'com.smdaf.app.feature.video.*'; 'core:memc' = 'com.smdaf.app.memc.*' }
        Summary = '视频详情、评论AI入口、播放器手势/双内核控制、实时补帧与 RIFE'
    }
    settings = @{
        Area    = 'feature/settings + core/data/settings'
        Tests   = [ordered]@{ 'feature:settings' = 'com.smdaf.app.feature.settings.*' }
        Summary = '全局设置（账号、外观、播放设置、AI 与通知）'
    }
    login = @{
        Area    = 'feature/login'
        Tests   = [ordered]@{ 'feature:login' = 'com.smdaf.app.feature.login.*' }
        Summary = 'WebView 登录 URL 白名单策略'
    }
    update = @{
        Area    = 'feature/update'
        Tests   = [ordered]@{ 'feature:update' = 'com.smdaf.app.feature.update.*' }
        Summary = '应用更新检查、下载与安装'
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
        Area    = 'core/ui + core/navigation + core/model'
        Tests   = [ordered]@{ 'core:ui' = 'com.smdaf.app.ui.*'; 'core:navigation' = 'com.smdaf.app.navigation.*' }
        Summary = '主题字号、高刷适配、可折叠头部与导航栈'
    }
}

function Resolve-ChangedScopes([string]$root) {
    $changedFiles = New-Object System.Collections.Generic.List[string]
    $sourceDesc = '工作区改动'
    $porcelain = @(& git -C $root status --porcelain)
    if ($LASTEXITCODE -ne 0) { throw '读取 git status 失败，无法使用 -Changed。' }

    foreach ($line in $porcelain) {
        if (-not $line -or $line.Length -lt 4) { continue }
        $pathPart = $line.Substring(3).Trim()
        if ($pathPart -like '* -> *') {
            $pathPart = ($pathPart -split ' -> ')[-1].Trim()
        }
        $pathPart = $pathPart.Trim('"') -replace '\\', '/'
        if ($pathPart) { $changedFiles.Add($pathPart) }
    }

    if ($changedFiles.Count -eq 0) {
        $sourceDesc = '最近一次提交 (HEAD~1..HEAD)'
        $diffFiles = @(& git -C $root diff --name-only HEAD~1..HEAD 2>$null)
        if ($LASTEXITCODE -eq 0) {
            foreach ($f in $diffFiles) {
                $norm = ($f.Trim()) -replace '\\', '/'
                if ($norm) { $changedFiles.Add($norm) }
            }
        }
    }

    $detected = New-Object System.Collections.Generic.List[string]
    foreach ($file in $changedFiles) {
        if ($file -like 'feature/home/*') { $detected.Add('home') }
        elseif ($file -like 'feature/author/*') { $detected.Add('author') }
        elseif ($file -like 'feature/search/*') { $detected.Add('search') }
        elseif ($file -like 'feature/library/*') { $detected.Add('library') }
        elseif ($file -like 'core/memc/*') { $detected.Add('memc'); $detected.Add('video') }
        elseif ($file -like 'core/vfi/*' -or $file -like 'core/vfi-qnn/*' -or
                $file -in 'scripts/research/rife_onnx.py', 'scripts/research/prepare_rife.py', 'scripts/research/build_vfi.py') { $detected.Add('video') }
        elseif ($file -like 'feature/video/*' -or $file -like 'core/playback/*' -or $file -like 'core/mpv/*') { $detected.Add('video') }
        elseif ($file -like 'feature/settings/*') { $detected.Add('settings') }
        elseif ($file -like 'feature/login/*') { $detected.Add('login') }
        elseif ($file -like 'feature/update/*') { $detected.Add('update') }
        elseif ($file -like 'core/data/*/feed/*' -or $file -like 'core/data/*feed*') { $detected.Add('home') }
        elseif ($file -like 'core/data/*/recommend/*' -or $file -like 'core/data/*recommend*') { $detected.Add('search') }
        elseif ($file -like 'core/data/*/library/*' -or $file -like 'core/data/*library*') { $detected.Add('library') }
        elseif ($file -like 'core/data/*/bilibili/*' -or $file -like 'core/data/src/test/resources/fixtures/bilibili/*') { $detected.Add('bilibili') }
        elseif ($file -like 'core/data/*/comments/*' -or $file -like 'core/data/*/ai/*') { $detected.Add('discussion') }
        elseif ($file -like 'core/data/*/settings/*' -or $file -like 'core/data/*/security/*') { $detected.Add('settings') }
        elseif ($file -like 'core/data/*') {
            $detected.Add('bilibili')
            $detected.Add('home')
            $detected.Add('library')
            $detected.Add('discussion')
            $detected.Add('settings')
        }
        elseif ($file -like 'core/ui/*' -or $file -like 'core/navigation/*' -or $file -like 'core/model/*') { $detected.Add('ui') }
    }

    return [pscustomobject]@{
        Source = $sourceDesc
        Files  = @($changedFiles | Select-Object -Unique)
        Scopes = @($detected | Select-Object -Unique)
    }
}

if ($List) {
    Write-Output '日常验证：-Changed，按需加 -Compile -Lint。需要安装包时显式加 -Apk。'
    Write-Output '可用单域工作空间（Scope）：'
    foreach ($entry in $scopeMap.GetEnumerator()) {
        $filters = $entry.Value.Tests.Values | ForEach-Object { $_ }
        $filters = $filters -join ', '
        Write-Output ("  {0,-11} | {1,-36} | {2} ({3})" -f $entry.Key, $entry.Value.Area, $entry.Value.Summary, $filters)
    }
    exit 0
}

$requestedScopes = @(
    $Scope |
        ForEach-Object { $_ -split ',' } |
        ForEach-Object { $_.Trim().ToLowerInvariant() } |
        Where-Object { $_ }
)

if ($Changed) {
    $changedInfo = Resolve-ChangedScopes -root $projectRoot
    Write-Output "[scope.ps1] -Changed 检测来源：$($changedInfo.Source)（涉及 $($changedInfo.Files.Count) 个文件）"
    if ($changedInfo.Scopes.Count -eq 0) {
        if (-not $Apk -and -not $Compile -and -not $Lint) {
            Write-Output '[scope.ps1] 未检测到命中单测域的源码改动，跳过局部构建与单测。'
            exit 0
        }
    } else {
        $requestedScopes += $changedInfo.Scopes
    }
}

$requestedScopes = @($requestedScopes | Select-Object -Unique)

if (-not $SkipTests -and $requestedScopes.Count -eq 0 -and -not $Apk) {
    Write-Error "请指定至少一个 Scope、使用 -Changed 自动推断，或用 -List 查看可用列表。示例：.\scripts\test\scope.ps1 -Changed 或 .\scripts\test\scope.ps1 video -Compile -Lint"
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

$jvmOnlyModules = @('core:model')
$targetModules = @($testsByModule.Keys)
if ($requestedScopes -contains 'video') { $targetModules += 'core:vfi', 'core:vfi-qnn' }
$lintModules = New-Object System.Collections.Generic.List[string]

$buildArguments = New-Object System.Collections.Generic.List[string]
$buildArguments.Add('-p')
$buildArguments.Add($projectRoot)

if ($Compile -and -not $Apk) {
    if ($targetModules.Count -gt 0) {
        foreach ($mod in $targetModules) {
            $compileTask = if ($jvmOnlyModules -contains $mod) { ":$($mod):compileKotlin" } else { ":$($mod):compileDebugKotlin" }
            $buildArguments.Add($compileTask)
        }
    } else {
        $buildArguments.Add(':app:compileDebugKotlin')
    }
}

if ($Lint) {
    if ($targetModules.Count -gt 0) {
        foreach ($mod in $targetModules) {
            if ($jvmOnlyModules -notcontains $mod) {
                $buildArguments.Add(":$($mod):lintDebug")
                $lintModules.Add($mod)
            }
        }
        if ($lintModules.Count -eq 0) {
            Write-Output '[scope.ps1] 所选 Scope 仅包含纯 JVM 模块，跳过 Android Lint。'
        }
    } else {
        $buildArguments.Add(':app:lintDebug')
        $lintModules.Add('app')
    }
}

if ($Apk) {
    $buildArguments.Add(':app:assembleRelease')
    $buildArguments.Add('-PrequireReleaseSigning=true')
    if ($Clean) {
        # 与 CI 干净构建对齐：连本地构建缓存一起绕过
        $buildArguments.Add('--no-build-cache')
        $buildArguments.Add('--rerun-tasks')
    }
}

if (-not $SkipTests -and $testsByModule.Count -gt 0) {
    foreach ($entry in $testsByModule.GetEnumerator()) {
        $task = if ($jvmOnlyModules -contains $entry.Key) { 'test' } else { 'testDebugUnitTest' }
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
if ($SkipTests -or $testsByModule.Count -eq 0) {
    Write-Output '[scope.ps1] Tests: (skipped)'
} else {
    foreach ($entry in $testsByModule.GetEnumerator()) {
        Write-Output "[scope.ps1] $($entry.Key): $($entry.Value -join ', ')"
    }
}

if ($Apk -and -not $Clean) {
    Write-Output '[scope.ps1] 提示：本次为增量构建，可能复用旧中间产物；需与 CI 干净构建对齐时加 -Clean。'
}
if ($Apk -and $Clean) {
    # 停掉常驻 daemon，避免它持有 R8/dex 中间产物导致删除失败
    & $GradlePath -p $projectRoot --stop 2>$null | Out-Null
    Start-Sleep -Milliseconds 800
    $moduleBuildDirs = @('build', 'app/build') | ForEach-Object { Join-Path $projectRoot $_ }
    foreach ($group in @('core', 'feature')) {
        $moduleBuildDirs += Get-ChildItem (Join-Path $projectRoot $group) -Directory -ErrorAction SilentlyContinue |
            ForEach-Object { Join-Path $_.FullName 'build' }
    }
    foreach ($dir in $moduleBuildDirs) {
        if (-not (Test-Path -LiteralPath $dir)) { continue }
        try {
            Remove-Item -LiteralPath $dir -Recurse -Force -ErrorAction Stop
        } catch {
            Start-Sleep -Milliseconds 600
            Remove-Item -LiteralPath $dir -Recurse -Force -ErrorAction SilentlyContinue
        }
    }
    $leftover = @($moduleBuildDirs | Where-Object { Test-Path -LiteralPath $_ })
    if ($leftover.Count -eq 0) {
        Write-Output '[scope.ps1] 已清空各模块 build 目录，按干净构建重建。'
    } else {
        Write-Output "[scope.ps1] 部分 build 目录残留（$(($leftover | ForEach-Object { Split-Path $_ -Parent | Split-Path -Leaf }) -join ', ')），已强制重跑全部任务，不影响产物一致性。"
    }
}

$label = if ($requestedScopes.Count -gt 0) { "scope-$($requestedScopes -join '-')" } elseif ($Apk) { 'scope-apk' } else { 'scope' }
$gradleResult = Invoke-GradleWithSummary `
    -ProjectRoot $projectRoot `
    -GradlePath $GradlePath `
    -GradleArgs @($buildArguments) `
    -Label $label `
    -LintModules @($lintModules) `
    -Raw:$Raw

foreach ($line in $gradleResult.SummaryLines) {
    Write-Output $line
}

if ($gradleResult.ExitCode -ne 0) {
    exit $gradleResult.ExitCode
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
    $buildMode = if ($Clean) { '全量重建' } else { '增量构建' }
    Write-Output "[scope.ps1] 测试包已就绪：$devApk (${sizeMb} MB, SHA256: $sha256)"
    Write-Output "[scope.ps1] 版本：$($element.versionName) ($($element.versionCode)) | $buildMode"
}
