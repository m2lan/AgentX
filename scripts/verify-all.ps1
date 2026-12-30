<#
.SYNOPSIS
    Unified AgentX Platform verification entry point.

.DESCRIPTION
    Runs the required local or full verification steps, builds the server exactly
    once, passes the same server JAR to every JAR-dependent script, verifies its
    path and SHA-256, and writes target/verification/<run>/report.json and
    summary.md. Reports contain no environment values, credentials, prompts,
    model text or raw tool arguments.

    Local profile:
      - Maven package (including the default test suite)
      - embed-sdk install (only when node_modules is absent), unit tests and type check
      - Node host acceptance (Echo server)
      - console install/test/type check/build when agentx-console/package.json exists

    Full profile:
      - everything in Local
      - PostgreSQL 16 acceptance (disposable Docker container or -PgJdbcUrl)
      - official MCP SDK local peer acceptance
      - admin observability acceptance
      - real headless Edge/Chrome browser matrix (Firefox passed locally or via
        -UseDockerFirefox; missing Firefox is reported as informative blocked)
      - console end-to-end acceptance when the console exists

    A missing dependency marks the run BLOCKED and exits non-zero (2). A failing
    step marks the run FAILED and exits non-zero (1). Only a fully passed run
    exits 0.

.EXAMPLE
    ./scripts/verify-all.ps1 -Profile Local

.EXAMPLE
    ./scripts/verify-all.ps1 -Profile Local -NodePath 'D:\project\nvm\v22.17.1\node.exe' -MavenSettings 'C:\maven\settings.xml' -MavenRepoLocal 'D:\maven-repo'

.EXAMPLE
    ./scripts/verify-all.ps1 -Profile Full -EdgePath 'C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe' -ChromePath 'C:\Program Files\Google\Chrome\Application\chrome.exe'

.EXAMPLE
    ./scripts/verify-all.ps1 -Profile Full -UseDockerFirefox
#>
[CmdletBinding()]
param(
    [ValidateSet('Local', 'Full')]
    [string]$Profile = 'Local',
    [string]$MavenSettings = '',
    [string]$MavenRepoLocal = '',
    [string]$NodePath = '',
    [string]$JavaCommand = 'java',
    [string]$MavenCommand = 'mvn',
    [string]$DockerCommand = 'docker',
    [string]$EdgePath = '',
    [string]$ChromePath = '',
    [string]$FirefoxPath = '',
    # Full profile browser matrix: run Firefox in a Docker container when no
    # explicit -FirefoxPath is supplied. -FirefoxImage overrides the default
    # image (agentx-firefox-esr:bookworm).
    [switch]$UseDockerFirefox,
    [string]$FirefoxImage = '',
    # Optional targeting/testing seams. Defaults are the real checkout and scripts directory.
    [string]$RepositoryRoot = '',
    [string]$ScriptsRoot = '',
    [string]$PgJdbcUrl = '',
    [string]$PgUser = 'agentx',
    [string]$PgPassword = ''
)

$ErrorActionPreference = 'Stop'
$script:Invariant = [System.Globalization.CultureInfo]::InvariantCulture
$script:OriginalPath = $env:Path
$script:OriginalNpmCache = $env:npm_config_cache
$script:OriginalNodePath = $env:AGENTX_NODE_PATH

function Resolve-RepoRoot {
    param([string]$Explicit)
    if (-not [string]::IsNullOrWhiteSpace($Explicit)) {
        return (Resolve-Path -LiteralPath $Explicit).Path
    }
    return (Split-Path -Parent $PSScriptRoot)
}

function Resolve-Dir {
    param([string]$Explicit, [string]$Fallback)
    if (-not [string]::IsNullOrWhiteSpace($Explicit)) {
        return (Resolve-Path -LiteralPath $Explicit).Path
    }
    return $Fallback
}

function Get-NodeVersion {
    param([string]$NodeExe)
    try {
        $text = (& $NodeExe --version 2>&1 | Out-String).Trim()
        if ($text -match '^v?(\d+)\.(\d+)\.(\d+)') {
            return [pscustomobject]@{
                Text = $Matches[0]
                Major = [int]$Matches[1]
            }
        }
    } catch {
        return $null
    }
    return $null
}

function Find-Node22 {
    param([string]$Explicit)
    $candidates = New-Object System.Collections.Generic.List[string]
    if (-not [string]::IsNullOrWhiteSpace($Explicit)) {
        if (Test-Path -LiteralPath $Explicit -PathType Container) {
            foreach ($name in @('node.exe', 'node')) {
                $candidate = Join-Path $Explicit $name
                if (Test-Path -LiteralPath $candidate) { $candidates.Add($candidate) }
            }
        } elseif (Test-Path -LiteralPath $Explicit -PathType Leaf) {
            $candidates.Add((Resolve-Path -LiteralPath $Explicit).Path)
        } else {
            return $null
        }
    } else {
        if (-not [string]::IsNullOrWhiteSpace($env:AGENTX_NODE_PATH)) {
            $configured = $env:AGENTX_NODE_PATH.Trim('"')
            if (Test-Path -LiteralPath $configured -PathType Container) {
                $configured = Join-Path $configured 'node.exe'
            }
            if (Test-Path -LiteralPath $configured -PathType Leaf) {
                $candidates.Add((Resolve-Path -LiteralPath $configured).Path)
            }
        }
        $onPath = Get-Command node -ErrorAction SilentlyContinue
        if ($onPath) { $candidates.Add($onPath.Source) }
        $patterns = @(
            (Join-Path $env:ProgramFiles 'nodejs\node.exe'),
            (Join-Path ${env:ProgramFiles(x86)} 'nodejs\node.exe'),
            (Join-Path $env:LOCALAPPDATA 'Programs\nodejs\node.exe'),
            'D:\project\nvm\v22*\node.exe',
            (Join-Path $env:USERPROFILE '.nvm\versions\node\v22*\node.exe'),
            'C:\nvm\v22*\node.exe'
        )
        foreach ($pattern in $patterns) {
            if ([string]::IsNullOrWhiteSpace($pattern)) { continue }
            Get-ChildItem -Path $pattern -ErrorAction SilentlyContinue |
                Sort-Object FullName -Descending |
                ForEach-Object { $candidates.Add($_.FullName) }
        }
    }
    foreach ($candidate in $candidates) {
        $version = Get-NodeVersion -NodeExe $candidate
        if ($version -and $version.Major -ge 22) {
            return [pscustomobject]@{ Path = $candidate; Version = $version.Text }
        }
    }
    return $null
}

function Get-NpmForNode {
    param([string]$NodeExe)
    $directory = Split-Path -Parent $NodeExe
    $onWindowsHost = [System.Environment]::OSVersion.Platform -eq [System.PlatformID]::Win32NT
    $names = if ($onWindowsHost) { @('npm.cmd', 'npm.exe') } else { @('npm') }
    foreach ($name in $names) {
        $candidate = Join-Path $directory $name
        if (Test-Path -LiteralPath $candidate -PathType Leaf) { return $candidate }
    }
    $command = Get-Command npm -ErrorAction SilentlyContinue
    if ($command) { return $command.Source }
    return $null
}

function Get-ManifestVersion {
    param([string]$JarPath)
    Add-Type -AssemblyName System.IO.Compression.FileSystem -ErrorAction SilentlyContinue
    $archive = $null
    try {
        $archive = [System.IO.Compression.ZipFile]::OpenRead($JarPath)
        $entry = $archive.Entries |
            Where-Object { $_.FullName -eq 'META-INF/MANIFEST.MF' } |
            Select-Object -First 1
        if (-not $entry) { return $null }
        $reader = New-Object System.IO.StreamReader($entry.Open())
        try { $manifest = $reader.ReadToEnd() } finally { $reader.Close() }
        $match = [regex]::Match($manifest, '(?m)^Implementation-Version: (.+?)\r?$')
        if (-not $match.Success) { return $null }
        return $match.Groups[1].Value.Trim()
    } catch {
        return $null
    } finally {
        if ($archive) { $archive.Dispose() }
    }
}

function Get-Sha256 {
    param([string]$Path)
    if (-not (Test-Path -LiteralPath $Path -PathType Leaf)) { return $null }
    return (Get-FileHash -LiteralPath $Path -Algorithm SHA256).Hash.ToLowerInvariant()
}

function Invoke-Logged {
    param(
        [Parameter(Mandatory = $true)][string]$FilePath,
        [string[]]$ArgumentList = @(),
        [string]$WorkingDirectory = '',
        [Parameter(Mandatory = $true)][string]$LogPath
    )
    $push = $false
    if (-not [string]::IsNullOrWhiteSpace($WorkingDirectory)) {
        Push-Location -LiteralPath $WorkingDirectory
        $push = $true
    }
    try {
        & $FilePath @ArgumentList *> $LogPath
        return $LASTEXITCODE
    } finally {
        if ($push) { Pop-Location }
    }
}

function New-Outcome {
    param([int]$ExitCode = 0, [string]$Reason = '', [bool]$Blocked = $false)
    return [pscustomobject]@{
        ExitCode = $ExitCode
        Reason = $Reason
        Blocked = $Blocked
    }
}

$repoRoot = Resolve-RepoRoot -Explicit $RepositoryRoot
$scriptsDir = Resolve-Dir -Explicit $ScriptsRoot -Fallback $PSScriptRoot
$targetDir = Join-Path $repoRoot 'target'
$verificationRoot = Join-Path $targetDir 'verification'
$runStamp = (Get-Date).ToUniversalTime().ToString('yyyyMMdd-HHmmss', $script:Invariant)
$runId = "$runStamp-" + ([guid]::NewGuid().ToString('N').Substring(0, 8))
$runDir = Join-Path $verificationRoot $runId
New-Item -ItemType Directory -Force -Path $runDir | Out-Null

$startedAt = (Get-Date).ToUniversalTime()
$context = [ordered]@{
    RepoRoot = $repoRoot
    ScriptsRoot = $scriptsDir
    RunDir = $runDir
    Version = $null
    JarPath = $null
    JarRelativePath = $null
    JarSha256 = $null
    JarManifestVersion = $null
    Java = $null
    Maven = $null
    NodePath = $null
    NodeVersion = $null
    NpmPath = $null
    DockerAvailable = $false
    EdgePath = $null
    ChromePath = $null
    FirefoxPath = $null
    MavenSettingsPath = $null
    MavenRepoLocalPath = $null
    MavenExecutable = $null
    JavaExecutable = $null
    MavenArgs = @()
}

$steps = New-Object System.Collections.Generic.List[object]
$stepLogs = New-Object System.Collections.Generic.List[string]

function Add-Step {
    param(
        [Parameter(Mandatory = $true)][string]$Name,
        [Parameter(Mandatory = $true)][scriptblock]$Action,
        [string]$Phase = 'local',
        [object[]]$Arguments = @()
    )
    $script:steps.Add([pscustomobject]@{
        Name = $Name
        Phase = $Phase
        Action = $Action
        Arguments = $Arguments
    })
}

function Invoke-PlanStep {
    param([int]$Index, [object]$Definition)
    $logPath = Join-Path $runDir ("{0:D2}-{1}.log" -f ($Index + 1), $Definition.Name)
    $state = [ordered]@{
        name = $Definition.Name
        phase = $Definition.Phase
        status = 'passed'
        exitCode = 0
        durationMs = 0
        reason = $null
        log = [System.IO.Path]::GetFileName($logPath)
    }
    $stopwatch = [System.Diagnostics.Stopwatch]::StartNew()
    try {
        $actionArguments = @($logPath) + @($Definition.Arguments)
        $outcome = & $Definition.Action @actionArguments
        if ($null -eq $outcome) {
            $outcome = New-Outcome
        }
        if ($outcome.Blocked) {
            $state.status = 'blocked'
            $state.reason = if ([string]::IsNullOrWhiteSpace($outcome.Reason)) { 'Required dependency is unavailable' } else { $outcome.Reason }
            $state.exitCode = if ($outcome.ExitCode -ne 0) { $outcome.ExitCode } else { 1 }
        } elseif ($outcome.ExitCode -ne 0 -or -not [string]::IsNullOrWhiteSpace($outcome.Reason)) {
            $state.status = 'failed'
            $state.reason = if ([string]::IsNullOrWhiteSpace($outcome.Reason)) { "step exited with code $($outcome.ExitCode)" } else { $outcome.Reason }
            $state.exitCode = if ($outcome.ExitCode -ne 0) { $outcome.ExitCode } else { 1 }
        }
    } catch {
        $state.status = 'failed'
        $state.reason = 'step threw an error (see step log)'
        $state.exitCode = 1
        Write-Host "[verify-all] step $($Definition.Name) error: $($_.Exception.Message)"
    } finally {
        $stopwatch.Stop()
        $state.durationMs = [long]$stopwatch.ElapsedMilliseconds
    }
    return $state
}

function Write-RunReport {
    param([string]$OverallStatus, [int]$ExitCode, [object[]]$StepResults)
    $finishedAt = (Get-Date).ToUniversalTime()
    $commit = $null
    $workspaceDirty = $null
    $changedFiles = $null
    try {
        $commit = (& git -C $repoRoot rev-parse HEAD 2>$null | Select-Object -First 1)
        if ($LASTEXITCODE -ne 0) { $commit = $null }
        $statusLines = @(& git -C $repoRoot status --porcelain 2>$null)
        if ($LASTEXITCODE -eq 0) {
            $workspaceDirty = $statusLines.Count -gt 0
            $changedFiles = $statusLines.Count
        }
    } catch {
        $commit = $null
    }
    $report = [ordered]@{
        schemaVersion = 1
        runId = $runId
        profile = $Profile
        status = $OverallStatus
        exitCode = $ExitCode
        startedAt = $startedAt.ToString('o', $script:Invariant)
        finishedAt = $finishedAt.ToString('o', $script:Invariant)
        durationMs = [long]($finishedAt - $startedAt).TotalMilliseconds
        commit = $commit
        workspaceDirty = $workspaceDirty
        changedFileCount = $changedFiles
        version = $context.Version
        environment = [ordered]@{
            os = [System.Runtime.InteropServices.RuntimeInformation]::OSDescription
            javaVersion = $context.Java
            mavenVersion = $context.Maven
            nodeVersion = $context.NodeVersion
            dockerAvailable = $context.DockerAvailable
            browsers = [ordered]@{
                edge = [bool]$context.EdgePath
                chrome = [bool]$context.ChromePath
                firefox = [bool]$context.FirefoxPath -or ([bool]$UseDockerFirefox -and [string]::IsNullOrWhiteSpace($FirefoxPath))
                firefoxDocker = [bool]$UseDockerFirefox -and [string]::IsNullOrWhiteSpace($FirefoxPath)
            }
            mavenSettingsProvided = [bool]$context.MavenSettingsPath
            mavenRepoLocalProvided = [bool]$context.MavenRepoLocalPath
        }
        jar = [ordered]@{
            path = $context.JarRelativePath
            sha256 = $context.JarSha256
            manifestVersion = $context.JarManifestVersion
        }
        steps = @($StepResults | ForEach-Object {
            [ordered]@{
                name = $_.name
                phase = $_.phase
                status = $_.status
                exitCode = $_.exitCode
                durationMs = $_.durationMs
                reason = $_.reason
                log = $_.log
            }
        })
        redaction = [ordered]@{ checked = $true; safe = $true }
    }

    $json = $report | ConvertTo-Json -Depth 10
    $unsafePatterns = @(
        '(?i)bearer\s+[A-Za-z0-9._~+/\-]{12,}',
        '(?i)x-agentx-admin-key\s*[:=]\s*\S+',
        '(?i)(password|passwd|secret|token)\s*[:=]\s*[^\s",}]{8,}'
    )
    $safe = $true
    foreach ($pattern in $unsafePatterns) {
        if ($json -match $pattern) { $safe = $false; break }
    }
    if (-not $safe) {
        $report.redaction.safe = $false
        $report.status = 'failed'
        $report.exitCode = 1
        foreach ($step in $report.steps) {
            if ($step.reason) { $step.reason = 'withheld by report safety check' }
            $step.log = $null
        }
        $json = $report | ConvertTo-Json -Depth 10
        $OverallStatus = 'failed'
        $ExitCode = 1
    }
    $jsonPath = Join-Path $runDir 'report.json'
    [System.IO.File]::WriteAllText($jsonPath, $json + "`n", [System.Text.UTF8Encoding]::new($false))

    $failedStep = @($report.steps | Where-Object { $_.status -in @('failed', 'blocked') } | Select-Object -First 1)
    $lines = New-Object System.Collections.Generic.List[string]
    $lines.Add('# AgentX Verification Summary')
    $lines.Add('')
    $lines.Add("- Run: ``$runId``")
    $lines.Add("- Profile: **$Profile**")
    $lines.Add("- Status: **$($report.status.ToUpperInvariant())** (exit $($report.exitCode))")
    if ($context.Version) { $lines.Add("- Version: ``$($context.Version)``") }
    if ($commit) { $lines.Add("- Commit: ``$commit``") }
    if ($null -ne $workspaceDirty) {
        $lines.Add("- Workspace changes: **$([bool]$workspaceDirty)**" + $(if ($changedFiles) { " ($changedFiles file(s))" } else { '' }))
    }
    $lines.Add('')
    $lines.Add('## Environment')
    $lines.Add('')
    $lines.Add("- Java: $($report.environment.javaVersion)")
    $lines.Add("- Maven: $($report.environment.mavenVersion)")
    $lines.Add("- Node: $($report.environment.nodeVersion)")
    $lines.Add("- Docker available: $($report.environment.dockerAvailable)")
    $lines.Add("- Edge/Chrome detected: $($report.environment.browsers.edge) / $($report.environment.browsers.chrome)")
    $lines.Add('')
    $lines.Add('## Server JAR')
    $lines.Add('')
    $lines.Add("- Path: ``$($report.jar.path)``")
    $lines.Add("- SHA-256: ``$($report.jar.sha256)``")
    $lines.Add("- Manifest version: ``$($report.jar.manifestVersion)``")
    $lines.Add('')
    $lines.Add('## Steps')
    $lines.Add('')
    $lines.Add('| Step | Phase | Result | Duration (ms) | Exit | Reason |')
    $lines.Add('| --- | --- | --- | ---: | ---: | --- |')
    foreach ($step in $report.steps) {
        $reason = if ($step.reason) { ($step.reason -replace '\|', '/') } else { '' }
        $lines.Add("| $($step.name) | $($step.phase) | $($step.status) | $($step.durationMs) | $($step.exitCode) | $reason |")
    }
    $lines.Add('')
    if ($failedStep) {
        $lines.Add("**First non-passing step:** ``$($failedStep.name)`` ($($failedStep.status)) - $($failedStep.reason)")
    } else {
        $lines.Add('All required steps passed.')
    }
    $lines.Add('')
    $lines.Add('Report: `target/verification/' + $runId + '/report.json`')
    [System.IO.File]::WriteAllText(
        (Join-Path $runDir 'summary.md'),
        ($lines -join "`n") + "`n",
        [System.Text.UTF8Encoding]::new($false)
    )
    return [pscustomobject]@{
        Report = $report
        JsonPath = $jsonPath
        SummaryPath = (Join-Path $runDir 'summary.md')
    }
}

$overallStatus = 'failed'
$overallExit = 1
$stepResults = New-Object System.Collections.Generic.List[object]
$planned = $false

try {
    # Resolve the checkout version before dependency preflight so reports still identify it.
    $pomPath = Join-Path $repoRoot 'pom.xml'
    if (Test-Path -LiteralPath $pomPath -PathType Leaf) {
        $pom = Get-Content -LiteralPath $pomPath -Raw
        $versionMatch = [regex]::Match(
            $pom,
            '<artifactId>\s*agentx-platform-parent\s*</artifactId>\s*<version>\s*([^<\s]+)\s*</version>')
        if ($versionMatch.Success) { $context.Version = $versionMatch.Groups[1].Value }
    }

    Add-Step -Name 'dependency-check' -Phase 'preflight' -Action {
        param($logPath)
        $issues = New-Object System.Collections.Generic.List[string]
        $versionProblem = $null

        $javaCommand = Get-Command $JavaCommand -ErrorAction SilentlyContinue
        if (-not $javaCommand) {
            $issues.Add('Java 17 or newer is not available')
        } else {
            $context.JavaExecutable = $javaCommand.Source
            try {
                $javaText = (& $javaCommand.Source -version 2>&1 | Out-String)
                $javaMatch = [regex]::Match($javaText, 'version "(\d+)(?:\.(\d+))?')
                if ($javaMatch.Success) {
                    $major = [int]$javaMatch.Groups[1].Value
                    if ($major -eq 1) { $major = [int]$javaMatch.Groups[2].Value }
                    $context.Java = "$major"
                    if ($major -lt 17) { $issues.Add("Java 17 or newer is required (found $major)") }
                } else {
                    $issues.Add('Java version could not be determined')
                }
            } catch {
                $issues.Add('Java is not runnable')
            }
        }

        $mavenCommand = Get-Command $MavenCommand -ErrorAction SilentlyContinue
        if (-not $mavenCommand) {
            $issues.Add('Maven is not available')
        } else {
            $context.MavenExecutable = $mavenCommand.Source
            try {
                $mavenText = (& $mavenCommand.Source -version 2>&1 | Out-String)
                $mavenFirst = ($mavenText -split "`r?`n" | Select-Object -First 1)
                $context.Maven = $mavenFirst.Trim()
                if ($mavenText -notmatch 'Apache Maven') { $issues.Add('Maven version could not be determined') }
            } catch {
                $issues.Add('Maven is not runnable')
            }
        }

        $node = Find-Node22 -Explicit $NodePath
        if (-not $node) {
            $issues.Add('Node 22 or newer is not available (use -NodePath or AGENTX_NODE_PATH)')
        } else {
            $context.NodePath = $node.Path
            $context.NodeVersion = $node.Version
            $context.NpmPath = Get-NpmForNode -NodeExe $node.Path
            if (-not $context.NpmPath) { $issues.Add('npm for the selected Node 22 is not available') }
        }

        if (-not [string]::IsNullOrWhiteSpace($MavenSettings)) {
            $settingsCandidate = if ([System.IO.Path]::IsPathRooted($MavenSettings)) {
                $MavenSettings
            } else {
                Join-Path $repoRoot $MavenSettings
            }
            if (-not (Test-Path -LiteralPath $settingsCandidate -PathType Leaf)) {
                $versionProblem = 'Maven settings file was not found'
            } else {
                $context.MavenSettingsPath = (Resolve-Path -LiteralPath $settingsCandidate).Path
            }
        }
        if (-not [string]::IsNullOrWhiteSpace($MavenRepoLocal)) {
            $repoCandidate = if ([System.IO.Path]::IsPathRooted($MavenRepoLocal)) {
                $MavenRepoLocal
            } else {
                Join-Path $repoRoot $MavenRepoLocal
            }
            try {
                New-Item -ItemType Directory -Force -Path $repoCandidate | Out-Null
                $context.MavenRepoLocalPath = (Resolve-Path -LiteralPath $repoCandidate).Path
            } catch {
                $versionProblem = 'Maven local repository path could not be prepared'
            }
        }
        if (-not $context.Version) {
            $versionProblem = 'Project version could not be read from pom.xml'
        }
        if ($versionProblem) {
            return New-Outcome -ExitCode 1 -Reason $versionProblem
        }
        if ($issues.Count -gt 0) {
            return New-Outcome -ExitCode 2 -Reason ($issues -join '; ') -Blocked $true
        }

        $mavenArgs = @('-B')
        if ($context.MavenSettingsPath) { $mavenArgs += @('-s', $context.MavenSettingsPath) }
        if ($context.MavenRepoLocalPath) { $mavenArgs += "-Dmaven.repo.local=$($context.MavenRepoLocalPath)" }
        $context.MavenArgs = $mavenArgs

        if ($Profile -eq 'Full') {
            $docker = Get-Command $DockerCommand -ErrorAction SilentlyContinue
            $dockerOk = $false
            if ($docker) {
                try {
                    & $docker.Source info --format '{{.ServerVersion}}' *> $logPath
                    $dockerOk = $LASTEXITCODE -eq 0
                } catch {
                    $dockerOk = $false
                }
            }
            $context.DockerAvailable = $dockerOk
            if ([string]::IsNullOrWhiteSpace($PgJdbcUrl)) {
                if (-not $dockerOk) { $issues.Add('Docker engine is not running (required for PostgreSQL 16 acceptance)') }
            }
            if ($UseDockerFirefox -and [string]::IsNullOrWhiteSpace($FirefoxPath) -and -not $dockerOk) {
                $issues.Add('Docker engine is not running (required for -UseDockerFirefox)')
            }

            $edge = Resolve-Browser -Explicit $EdgePath -Candidates @(
                (Join-Path ${env:ProgramFiles(x86)} 'Microsoft\Edge\Application\msedge.exe'),
                (Join-Path $env:ProgramFiles 'Microsoft\Edge\Application\msedge.exe')
            )
            $chrome = Resolve-Browser -Explicit $ChromePath -Candidates @(
                (Join-Path $env:ProgramFiles 'Google\Chrome\Application\chrome.exe'),
                (Join-Path ${env:ProgramFiles(x86)} 'Google\Chrome\Application\chrome.exe')
            )
            $context.EdgePath = $edge
            $context.ChromePath = $chrome
            if (-not [string]::IsNullOrWhiteSpace($FirefoxPath)) {
                $context.FirefoxPath = $FirefoxPath
            }
            if (-not $edge) { $issues.Add('Microsoft Edge executable was not found') }
            if (-not $chrome) { $issues.Add('Google Chrome executable was not found') }
            if (-not (Test-Path -LiteralPath (Join-Path $scriptsDir 'verify-console-acceptance.ps1') -PathType Leaf) `
                -and (Test-Path -LiteralPath (Join-Path $repoRoot 'agentx-console\package.json') -PathType Leaf)) {
                $issues.Add('console acceptance script is missing')
            }
        }

        if ($issues.Count -gt 0) {
            return New-Outcome -ExitCode 2 -Reason ($issues -join '; ') -Blocked $true
        }
        if ($context.NodePath) {
            $nodeDir = Split-Path -Parent $context.NodePath
            $env:Path = "$nodeDir;$env:Path"
            $env:AGENTX_NODE_PATH = $context.NodePath
        }
        return New-Outcome
    }

    # Helper defined before the plan runs; closure access is resolved from the script scope.
    function Resolve-Browser {
        param([string]$Explicit, [string[]]$Candidates)
        if (-not [string]::IsNullOrWhiteSpace($Explicit)) {
            if (Test-Path -LiteralPath $Explicit -PathType Leaf) {
                return (Resolve-Path -LiteralPath $Explicit).Path
            }
            return $null
        }
        foreach ($candidate in $Candidates) {
            if ($candidate -and (Test-Path -LiteralPath $candidate -PathType Leaf)) {
                return (Resolve-Path -LiteralPath $candidate).Path
            }
        }
        return $null
    }

    $serverDir = Join-Path $repoRoot 'agentx-server'
    $sdkDir = Join-Path $repoRoot 'embed-sdk'
    $consoleDir = Join-Path $repoRoot 'agentx-console'
    $hasConsole = Test-Path -LiteralPath (Join-Path $consoleDir 'package.json') -PathType Leaf

    Add-Step -Name 'maven-package' -Phase 'local' -Action {
        param($logPath)
        $args = @($context.MavenArgs) + @('package')
        $exit = Invoke-Logged -FilePath $context.MavenExecutable -ArgumentList $args -WorkingDirectory $repoRoot -LogPath $logPath
        if ($exit -ne 0) { return New-Outcome -ExitCode $exit -Reason 'Maven package failed' }
        $expectedJar = Join-Path $serverDir "target\agentx-server-$($context.Version).jar"
        if (-not (Test-Path -LiteralPath $expectedJar -PathType Leaf)) {
            return New-Outcome -ExitCode 1 -Reason "Current build artifact is missing: agentx-server/target/agentx-server-$($context.Version).jar"
        }
        $manifestVersion = Get-ManifestVersion -JarPath $expectedJar
        if ($manifestVersion -ne $context.Version) {
            return New-Outcome -ExitCode 1 -Reason 'Built server JAR manifest version does not match the project version'
        }
        $context.JarPath = (Resolve-Path -LiteralPath $expectedJar).Path
        $context.JarRelativePath = 'agentx-server/target/agentx-server-' + $context.Version + '.jar'
        $context.JarManifestVersion = $manifestVersion
        $context.JarSha256 = Get-Sha256 -Path $context.JarPath
        if (-not $context.JarSha256) {
            return New-Outcome -ExitCode 1 -Reason 'Built server JAR digest could not be computed'
        }
        return New-Outcome
    }

    function Add-NpmStep {
        param([string]$Name, [string]$Directory, [string]$NpmArgs, [string]$Phase = 'local')
        Add-Step -Name $Name -Phase $Phase -Arguments @($Directory, $NpmArgs, $Name) -Action {
            param($logPath, $directory, $npmArgs, $stepName)
            $exit = Invoke-Logged -FilePath $context.NpmPath -ArgumentList @($npmArgs -split ' ') -WorkingDirectory $directory -LogPath $logPath
            if ($exit -ne 0) {
                return New-Outcome -ExitCode $exit -Reason "npm command failed: $stepName"
            }
            return New-Outcome
        }
    }

    function Add-NpmInstallIfNeeded {
        param([string]$Name, [string]$Directory)
        if (-not (Test-Path -LiteralPath (Join-Path $Directory 'node_modules'))) {
            Add-Step -Name $Name -Phase 'local' -Arguments @($Directory) -Action {
                param($logPath, $directory)
                $env:npm_config_cache = Join-Path $targetDir 'npm-cache'
                $exit = Invoke-Logged -FilePath $context.NpmPath -ArgumentList @('ci', '--no-audit', '--no-fund') -WorkingDirectory $directory -LogPath $logPath
                if ($exit -ne 0) { return New-Outcome -ExitCode $exit -Reason 'npm ci failed' }
                return New-Outcome
            }
        }
    }

    function Add-JarScriptStep {
        param(
            [string]$Name,
            [string]$ScriptFile,
            [string[]]$ExtraArgs = @(),
            [string]$Phase = 'local',
            [switch]$UseBrowserPaths
        )
        Add-Step -Name $Name -Phase $Phase -Arguments @($ScriptFile, $ExtraArgs, [bool]$UseBrowserPaths) -Action {
            param($logPath, $scriptFile, $extraArgs, $useBrowserPaths)
            $resolvedExtraArgs = @($extraArgs)
            if ($useBrowserPaths) {
                $resolvedExtraArgs += @('-EdgePath', $context.EdgePath, '-ChromePath', $context.ChromePath)
            }
            if (-not (Test-Path -LiteralPath $context.JarPath -PathType Leaf)) {
                return New-Outcome -ExitCode 1 -Reason 'Server JAR is missing'
            }
            if ((Get-Sha256 -Path $context.JarPath) -ne $context.JarSha256) {
                return New-Outcome -ExitCode 1 -Reason 'Server JAR digest changed before step'
            }
            $arguments = @('-NoProfile', '-File', $scriptFile, '-ServerJar', $context.JarPath) + @($resolvedExtraArgs)
            $powerShell = (Get-Process -Id $PID).Path
            $exit = Invoke-Logged -FilePath $powerShell -ArgumentList $arguments -WorkingDirectory $repoRoot -LogPath $logPath
            if ($exit -ne 0) { return New-Outcome -ExitCode $exit -Reason 'acceptance script failed' }
            if ((Get-Sha256 -Path $context.JarPath) -ne $context.JarSha256) {
                return New-Outcome -ExitCode 1 -Reason 'Server JAR digest changed during step'
            }
            return New-Outcome
        }
    }

    Add-NpmInstallIfNeeded -Name 'sdk-install' -Directory $sdkDir
    Add-NpmStep -Name 'sdk-test' -Directory $sdkDir -NpmArgs 'test'
    Add-NpmStep -Name 'sdk-typecheck' -Directory $sdkDir -NpmArgs 'run typecheck'
    Add-JarScriptStep -Name 'node-host' -ScriptFile (Join-Path $scriptsDir 'verify-embed-sdk-acceptance.ps1')

    if ($hasConsole) {
        Add-NpmInstallIfNeeded -Name 'console-install' -Directory $consoleDir
        Add-NpmStep -Name 'console-test' -Directory $consoleDir -NpmArgs 'test'
        Add-NpmStep -Name 'console-typecheck' -Directory $consoleDir -NpmArgs 'run typecheck'
        Add-NpmStep -Name 'console-build' -Directory $consoleDir -NpmArgs 'run build'
    }

    if ($Profile -eq 'Full') {
        Add-Step -Name 'postgres' -Phase 'full' -Action {
            param($logPath)
            $scriptPath = Join-Path $scriptsDir 'verify-postgres.ps1'
            $arguments = @('-NoProfile', '-File', $scriptPath)
            if ($context.MavenSettingsPath) { $arguments += @('-MavenSettings', $context.MavenSettingsPath) }
            if ($context.MavenRepoLocalPath) { $arguments += @('-MavenRepoLocal', $context.MavenRepoLocalPath) }
            if (-not [string]::IsNullOrWhiteSpace($PgJdbcUrl)) {
                $arguments += @('-JdbcUrl', $PgJdbcUrl, '-DbUser', $PgUser)
                if (-not [string]::IsNullOrWhiteSpace($PgPassword)) {
                    $arguments += @('-DbPassword', $PgPassword)
                }
            }
            $powerShell = (Get-Process -Id $PID).Path
            $exit = Invoke-Logged -FilePath $powerShell -ArgumentList $arguments -WorkingDirectory $repoRoot -LogPath $logPath
            if ($exit -ne 0) { return New-Outcome -ExitCode $exit -Reason 'PostgreSQL acceptance failed' }
            return New-Outcome
        }
        Add-Step -Name 'backup-restore' -Phase 'full' -Action {
            param($logPath)
            $scriptPath = Join-Path $scriptsDir 'verify-postgres-backup-restore.ps1'
            $arguments = @('-NoProfile', '-File', $scriptPath)
            if ($context.MavenSettingsPath) { $arguments += @('-MavenSettings', $context.MavenSettingsPath) }
            if ($context.MavenRepoLocalPath) { $arguments += @('-MavenRepoLocal', $context.MavenRepoLocalPath) }
            $powerShell = (Get-Process -Id $PID).Path
            $exit = Invoke-Logged -FilePath $powerShell -ArgumentList $arguments -WorkingDirectory $repoRoot -LogPath $logPath
            if ($exit -ne 0) { return New-Outcome -ExitCode $exit -Reason 'PostgreSQL backup/restore drill failed' }
            return New-Outcome
        }
        Add-Step -Name 'mcp-sdk' -Phase 'full' -Action {
            param($logPath)
            $scriptPath = Join-Path $scriptsDir 'verify-mcp-sdk-acceptance.ps1'
            $arguments = @('-NoProfile', '-File', $scriptPath)
            if ($context.MavenSettingsPath) { $arguments += @('-MavenSettings', $context.MavenSettingsPath) }
            if ($context.MavenRepoLocalPath) { $arguments += @('-MavenRepoLocal', $context.MavenRepoLocalPath) }
            $powerShell = (Get-Process -Id $PID).Path
            $exit = Invoke-Logged -FilePath $powerShell -ArgumentList $arguments -WorkingDirectory $repoRoot -LogPath $logPath
            if ($exit -ne 0) { return New-Outcome -ExitCode $exit -Reason 'Official MCP SDK acceptance failed' }
            return New-Outcome
        }
        Add-JarScriptStep -Name 'admin-observability' -ScriptFile (Join-Path $scriptsDir 'verify-admin-observability.ps1') -Phase 'full'
        $matrixExtraArgs = @()
        if (-not [string]::IsNullOrWhiteSpace($FirefoxPath)) {
            $matrixExtraArgs += @('-FirefoxPath', $FirefoxPath)
        }
        if ($UseDockerFirefox) {
            $matrixExtraArgs += '-UseDockerFirefox'
        }
        if (-not [string]::IsNullOrWhiteSpace($FirefoxImage)) {
            $matrixExtraArgs += @('-FirefoxImage', $FirefoxImage)
        }
        Add-JarScriptStep -Name 'browser-matrix' -ScriptFile (Join-Path $scriptsDir 'verify-browser-embed-acceptance-matrix.ps1') -Phase 'full' -UseBrowserPaths -ExtraArgs $matrixExtraArgs
        if ($hasConsole) {
            Add-JarScriptStep -Name 'console-e2e' -ScriptFile (Join-Path $scriptsDir 'verify-console-acceptance.ps1') -Phase 'full'
        }
    }

    $planned = $true
    $failedIndex = -1
    for ($index = 0; $index -lt $script:steps.Count; $index++) {
        $definition = $script:steps[$index]
        Write-Host "[verify-all] running $($definition.Name) ($($definition.Phase))"
        $result = Invoke-PlanStep -Index $index -Definition $definition
        $stepResults.Add($result)
        Write-Host "[verify-all] $($result.name): $($result.status) ($($result.durationMs) ms)"
        if ($result.status -ne 'passed') {
            $failedIndex = $index
            break
        }
    }
    if ($failedIndex -ge 0) {
        for ($index = $failedIndex + 1; $index -lt $script:steps.Count; $index++) {
            $definition = $script:steps[$index]
            $stepResults.Add([pscustomobject]@{
                name = $definition.Name
                phase = $definition.Phase
                status = 'not-run'
                exitCode = $null
                durationMs = 0
                reason = 'previous step did not pass'
                log = $null
            })
        }
        $firstBad = $stepResults | Where-Object { $_.status -in @('failed', 'blocked') } | Select-Object -First 1
        if ($firstBad.status -eq 'blocked') {
            $overallStatus = 'blocked'
            $overallExit = 2
        } else {
            $overallStatus = 'failed'
            $overallExit = 1
        }
    } else {
        $overallStatus = 'passed'
        $overallExit = 0
    }
} catch {
    $overallStatus = 'failed'
    $overallExit = 1
    if ($stepResults.Count -eq 0 -or $stepResults[$stepResults.Count - 1].status -eq 'passed') {
        $stepResults.Add([pscustomobject]@{
            name = 'orchestrator'
            phase = 'preflight'
            status = 'failed'
            exitCode = 1
            durationMs = 0
            reason = 'unexpected verification orchestrator error'
            log = $null
        })
    }
} finally {
    try {
        $reportResult = Write-RunReport -OverallStatus $overallStatus -ExitCode $overallExit -StepResults $stepResults.ToArray()
        if ($reportResult.Report.exitCode -ne 0) {
            $overallExit = [int]$reportResult.Report.exitCode
            $overallStatus = [string]$reportResult.Report.status
        }
        Write-Host "[verify-all] report: $($reportResult.JsonPath)"
        Write-Host "[verify-all] summary: $($reportResult.SummaryPath)"
        $firstFailure = $reportResult.Report.steps | Where-Object { $_.status -in @('failed', 'blocked') } | Select-Object -First 1
        if ($firstFailure) {
            Write-Host "[verify-all] first non-passing step: $($firstFailure.name) ($($firstFailure.status))"
        }
        if ($overallExit -ne 0) {
            $failedLog = $reportResult.Report.steps |
                Where-Object { $_.status -in @('failed', 'blocked') -and $_.log } |
                Select-Object -First 1
            if ($failedLog) {
                $logFull = Join-Path $runDir $failedLog.log
                if (Test-Path -LiteralPath $logFull) {
                    Write-Host "[verify-all] last log lines for $($failedLog.name):"
                    Get-Content -LiteralPath $logFull -Tail 20 -ErrorAction SilentlyContinue |
                        ForEach-Object { Write-Host "  $_" }
                }
            }
        }
        Write-Host "[verify-all] $($overallStatus.ToUpperInvariant()) - profile=$Profile exit=$overallExit"
    } catch {
        Write-Host "[verify-all] could not write verification report"
        if ($overallExit -eq 0) { $overallExit = 1 }
    }
    $env:Path = $script:OriginalPath
    $env:npm_config_cache = $script:OriginalNpmCache
    $env:AGENTX_NODE_PATH = $script:OriginalNodePath
}
exit $overallExit
