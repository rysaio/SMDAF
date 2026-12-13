function Invoke-RgLines {
    param(
        [Parameter(Mandatory)][string]$LogFile,
        [Parameter(Mandatory)][string]$Pattern,
        [int]$AfterContext = 0
    )

    $rgCmd = Get-Command rg -ErrorAction SilentlyContinue
    if ($rgCmd) {
        $rgArgs = @('--no-filename', '--no-line-number', '--color=never', '--crlf')
        if ($AfterContext -gt 0) {
            $rgArgs += @('-A', "$AfterContext")
        }
        $rgArgs += @('-e', $Pattern, $LogFile)
        $prevEap = $ErrorActionPreference
        $ErrorActionPreference = 'Continue'
        try {
            $lines = @(& $rgCmd.Source @rgArgs)
        } finally {
            $ErrorActionPreference = $prevEap
        }
        if ($LASTEXITCODE -eq 0) { return $lines }
        return @()
    }

    $matches = Select-String -LiteralPath $LogFile -Pattern $Pattern -Context 0, $AfterContext -ErrorAction SilentlyContinue
    $result = New-Object System.Collections.Generic.List[string]
    foreach ($m in $matches) {
        $result.Add($m.Line)
        if ($AfterContext -gt 0 -and $m.Context -and $m.Context.PostContext) {
            foreach ($post in $m.Context.PostContext) { $result.Add($post) }
        }
    }
    return @($result)
}

function Get-TestSummaryLines {
    param(
        [Parameter(Mandatory)][string]$LogFile
    )

    $out = New-Object System.Collections.Generic.List[string]
    $upToDate = New-Object System.Collections.Generic.List[string]
    $currentTestTask = $null

    foreach ($line in (Get-Content -LiteralPath $LogFile -Encoding UTF8)) {
        if ($line -match '^> Task (:[^ ]+:(?:testDebugUnitTest|test))(?:\s+(UP-TO-DATE|FROM-CACHE|NO-SOURCE|SKIPPED|FAILED))?\s*$') {
            $taskName = $Matches[1]
            $state = $Matches[2]
            if ($state -in @('UP-TO-DATE', 'FROM-CACHE', 'NO-SOURCE', 'SKIPPED')) {
                $upToDate.Add("$taskName ($state)")
                $currentTestTask = $null
            } else {
                $currentTestTask = $taskName
            }
            continue
        }
        if ($line -match '^(SUCCESS|FAILURE): Executed ') {
            if ($currentTestTask) {
                $out.Add("${currentTestTask}: $line")
            } else {
                $out.Add($line)
            }
        }
    }

    if ($upToDate.Count -gt 0) {
        $out.Add("UP-TO-DATE/SKIPPED: $($upToDate -join ', ')")
    }
    return @($out)
}

function Get-LintSummaryLines {
    param(
        [Parameter(Mandatory)][string]$ProjectRoot,
        [string[]]$LintModules = @(),
        [string]$LogFile,
        [int]$MaxLines = 35
    )

    $out = New-Object System.Collections.Generic.List[string]
    if (-not $LintModules -or $LintModules.Count -eq 0) { return @() }
    $sarifCmd = Get-Command sarif -ErrorAction SilentlyContinue

    foreach ($mod in ($LintModules | Select-Object -Unique)) {
        if ($LogFile -and (Test-Path -LiteralPath $LogFile)) {
            $escapedMod = [regex]::Escape($mod)
            $lintRan = @(Invoke-RgLines -LogFile $LogFile -Pattern "^> Task :${escapedMod}:(lintDebug|lintReportDebug)\b")
            if ($lintRan.Count -eq 0) { continue }
        }

        $modDir = Join-Path $ProjectRoot ($mod -replace ':', '/')
        $sarifFile = Join-Path $modDir 'build/reports/lint-results-debug.sarif'
        $txtFile = Join-Path $modDir 'build/reports/lint-results-debug.txt'

        if ($sarifCmd -and (Test-Path -LiteralPath $sarifFile)) {
            $out.Add("[lint] :$mod (via sarif-tools):")
            $prevEap = $ErrorActionPreference
            $ErrorActionPreference = 'Continue'
            try {
                foreach ($line in @(& $sarifCmd.Source summary $sarifFile)) {
                    $out.Add("  $line")
                }
            } finally {
                $ErrorActionPreference = $prevEap
            }
            continue
        }

        if (Test-Path -LiteralPath $txtFile) {
            $rawLines = @(Get-Content -LiteralPath $txtFile -Encoding UTF8)
            $nonEmpty = @($rawLines | Where-Object { $_.Trim() -ne '' })
            if ($nonEmpty.Count -eq 0 -or ($nonEmpty.Count -eq 1 -and $nonEmpty[0] -match '^No issues found')) {
                $out.Add("[lint] :${mod}: No issues found.")
            } else {
                $out.Add("[lint] :${mod} ($txtFile):")
                $shown = @($rawLines | Select-Object -First $MaxLines)
                foreach ($line in $shown) { $out.Add("  $line") }
                if ($rawLines.Count -gt $MaxLines) {
                    $out.Add("  ... (共 $($rawLines.Count) 行，完整报告见 $txtFile)")
                }
            }
        }
    }
    return @($out)
}

function Invoke-GradleWithSummary {
    param(
        [Parameter(Mandatory)][string]$ProjectRoot,
        [Parameter(Mandatory)][string]$GradlePath,
        [Parameter(Mandatory)][string[]]$GradleArgs,
        [string]$Label = 'gradle',
        [string[]]$LintModules = @(),
        [switch]$Raw,
        [int]$MaxWarnings = 25,
        [int]$MaxErrorLines = 60
    )

    $effectiveArgs = New-Object System.Collections.Generic.List[string]
    $hasWarningMode = $false
    foreach ($arg in $GradleArgs) {
        $effectiveArgs.Add($arg)
        if ($arg -like '--warning-mode*') { $hasWarningMode = $true }
    }
    if (-not $hasWarningMode) {
        $effectiveArgs.Add('--warning-mode=summary')
    }

    if ($Raw) {
        & $GradlePath @effectiveArgs
        return [pscustomobject]@{
            ExitCode     = [int]$LASTEXITCODE
            LogFile      = $null
            SummaryLines = @()
        }
    }

    $logDir = Join-Path $ProjectRoot '.tmp/test-logs'
    $null = New-Item -ItemType Directory -Path $logDir -Force
    $safeLabel = ($Label -replace '[^a-zA-Z0-9._-]+', '-').Trim('-')
    if (-not $safeLabel) { $safeLabel = 'gradle' }
    $timestamp = Get-Date -Format 'yyyyMMdd-HHmmss'
    $logFile = Join-Path $logDir "$timestamp-$safeLabel.log"
    $relLogPath = ".tmp/test-logs/$timestamp-$safeLabel.log"

    $sw = [System.Diagnostics.Stopwatch]::StartNew()
    $prevEap = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        & $GradlePath @effectiveArgs 2>&1 | ForEach-Object { "$_" } | Out-File -LiteralPath $logFile -Encoding utf8
        $exitCode = [int]$LASTEXITCODE
    } finally {
        $ErrorActionPreference = $prevEap
        $sw.Stop()
    }

    $summary = New-Object System.Collections.Generic.List[string]
    $elapsed = '{0:F1}s' -f $sw.Elapsed.TotalSeconds
    $status = if ($exitCode -eq 0) { 'PASS' } else { 'FAIL' }
    $summary.Add("[gradle] $status (exit=$exitCode, $elapsed) | full log: $relLogPath")

    # 1. Test summary (generated by com.adarshr.test-logger + Gradle task state)
    $testSummaries = @(Get-TestSummaryLines -LogFile $logFile)
    if ($testSummaries.Count -gt 0) {
        $summary.Add('[tests]')
        foreach ($line in $testSummaries) {
            $summary.Add("  $line")
        }
    }

    # 2. Failed test details (from test-logger output)
    $hasFailureSnippet = $false
    if ($exitCode -ne 0) {
        $failedTests = @(Invoke-RgLines -LogFile $logFile -Pattern '^\s+.* FAILED$' -AfterContext 8)
        if ($failedTests.Count -gt 0) {
            $hasFailureSnippet = $true
            $summary.Add('[failed-tests]')
            foreach ($line in ($failedTests | Select-Object -First $MaxErrorLines)) {
                $summary.Add("  $line")
            }
            if ($failedTests.Count -gt $MaxErrorLines) {
                $summary.Add("  ... (更多失败堆栈见 $relLogPath)")
            }
        }
    }

    # 3. Compiler / R8 / Gradle warnings (extracted by rg)
    $warnLines = @(Invoke-RgLines -LogFile $logFile -Pattern '^(w:|WARNING:|Warning:)')
    $uniqueWarns = @($warnLines | Where-Object { $_.Trim() -ne '' } | Select-Object -Unique)
    if ($uniqueWarns.Count -gt 0) {
        $summary.Add("[warnings] $($uniqueWarns.Count) 条（去重后）：")
        foreach ($line in ($uniqueWarns | Select-Object -First $MaxWarnings)) {
            $summary.Add("  $line")
        }
        if ($uniqueWarns.Count -gt $MaxWarnings) {
            $summary.Add("  ... (其余 $($uniqueWarns.Count - $MaxWarnings) 条见 $relLogPath)")
        }
    } else {
        $summary.Add('[warnings] 0')
    }

    # 4. Errors & Gradle failure cause (extracted by rg)
    if ($exitCode -ne 0) {
        $errorLines = @(Invoke-RgLines -LogFile $logFile -Pattern '^(e:|ERROR:|> Task .* FAILED)')
        $whatWentWrong = @(Invoke-RgLines -LogFile $logFile -Pattern '^\* What went wrong:' -AfterContext 6)
        $combinedErrors = @($errorLines + $whatWentWrong | Where-Object { $_.Trim() -ne '' -and $_ -ne '--' } | Select-Object -Unique)
        if ($combinedErrors.Count -gt 0) {
            $hasFailureSnippet = $true
            $summary.Add('[errors]')
            foreach ($line in ($combinedErrors | Select-Object -First $MaxErrorLines)) {
                $summary.Add("  $line")
            }
            if ($combinedErrors.Count -gt $MaxErrorLines) {
                $summary.Add("  ... (其余 $($combinedErrors.Count - $MaxErrorLines) 行见 $relLogPath)")
            }
        } elseif (-not $hasFailureSnippet) {
            $tailLines = @(Get-Content -LiteralPath $logFile -Encoding UTF8 -Tail 15 | Where-Object { $_.Trim() -ne '' })
            if ($tailLines.Count -gt 0) {
                $summary.Add('[error-tail]')
                foreach ($line in $tailLines) {
                    $summary.Add("  $line")
                }
            }
        }
    }

    # 5. Android Lint summary (only for modules whose lint task ran; sarif-tools if installed, else AGP text report)
    foreach ($line in @(Get-LintSummaryLines -ProjectRoot $ProjectRoot -LintModules $LintModules -LogFile $logFile)) {
        $summary.Add($line)
    }

    return [pscustomobject]@{
        ExitCode     = $exitCode
        LogFile      = $relLogPath
        SummaryLines = @($summary)
    }
}
