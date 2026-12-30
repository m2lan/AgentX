<#
.SYNOPSIS
    Self-tests for scripts/verify-all.ps1 (no Pester dependency).

.DESCRIPTION
    Exercises the real orchestrator against disposable fake checkouts and fake
    command shims:
      1. successful Local run with an old, newer-dated JAR present; two runs
         must select the current artifact and leave versioned inputs unchanged;
      2. a failing subcommand stops the run, returns non-zero and names the
         failed step in the Markdown summary;
      3. missing Node and (Full) missing Docker are reported as BLOCKED with a
         non-zero exit code;
      4. successful Full wiring passes the same server JAR and Maven options
         to every dependent step.

    This test file is itself not part of verify-all; run it explicitly after
    changing the orchestrator.
#>
[CmdletBinding()]
param([switch]$KeepTestRoots)

$ErrorActionPreference = 'Stop'
$repoRoot = Split-Path -Parent $PSScriptRoot
$verifyAll = Join-Path $PSScriptRoot 'verify-all.ps1'
$powerShell = (Get-Process -Id $PID).Path
$testRootBase = Join-Path $repoRoot 'target'
$createdRoots = New-Object System.Collections.Generic.List[string]
$caseNumber = 0

function Write-AsciiFile {
    param([string]$Path, [string]$Content)
    $directory = Split-Path -Parent $Path
    if (-not (Test-Path -LiteralPath $directory)) {
        New-Item -ItemType Directory -Force -Path $directory | Out-Null
    }
    [System.IO.File]::WriteAllText($Path, $Content, [System.Text.ASCIIEncoding]::new())
}

function New-FakeJar {
    param([string]$Path, [string]$Version)
    Add-Type -AssemblyName System.IO.Compression -ErrorAction SilentlyContinue
    Add-Type -AssemblyName System.IO.Compression.FileSystem -ErrorAction SilentlyContinue
    $parent = Split-Path -Parent $Path
    if (-not (Test-Path -LiteralPath $parent)) {
        New-Item -ItemType Directory -Force -Path $parent | Out-Null
    }
    $stream = [System.IO.File]::Open($Path, [System.IO.FileMode]::Create)
    try {
        $archive = New-Object System.IO.Compression.ZipArchive($stream, [System.IO.Compression.ZipArchiveMode]::Create)
        try {
            $entry = $archive.CreateEntry('META-INF/MANIFEST.MF')
            $writer = New-Object System.IO.StreamWriter($entry.Open(), [System.Text.Encoding]::ASCII)
            try {
                $writer.Write("Manifest-Version: 1.0`r`nImplementation-Version: $Version`r`n")
            } finally {
                $writer.Dispose()
            }
        } finally {
            $archive.Dispose()
        }
    } finally {
        $stream.Dispose()
    }
}

function New-CaseRoot {
    param([string]$Name)
    $script:caseNumber++
    $root = Join-Path $testRootBase ("verify-all-test-{0:D2}-{1}-{2}" -f $script:caseNumber, $Name, [guid]::NewGuid().ToString('N').Substring(0, 6))
    New-Item -ItemType Directory -Force -Path $root | Out-Null
    $script:createdRoots.Add($root)
    return $root
}

function Get-FileFingerprint {
    param([string]$Root)
    $entries = New-Object System.Collections.Generic.List[string]
    Get-ChildItem -LiteralPath $Root -Recurse -File -Force | ForEach-Object {
        $relative = $_.FullName.Substring($Root.Length).TrimStart('\', '/') -replace '\\', '/'
        if ($relative -like 'target/*' -or $relative -like '*/node_modules/*' -or $relative -like 'node_modules/*') {
            return
        }
        $hash = (Get-FileHash -LiteralPath $_.FullName -Algorithm SHA256).Hash
        $entries.Add("$relative=$hash")
    }
    return (($entries | Sort-Object) -join "`n")
}

function New-FakeProject {
    param(
        [string]$Root,
        [string]$Version = '9.9.9-SNAPSHOT',
        [string]$EdgePath = '',
        [string]$ChromePath = '',
        [switch]$DockerUnavailable
    )

    Write-AsciiFile (Join-Path $Root 'pom.xml') @"
<?xml version="1.0" encoding="UTF-8"?>
<project>
    <modelVersion>4.0.0</modelVersion>
    <groupId>com.agentx</groupId>
    <artifactId>agentx-platform-parent</artifactId>
    <version>$Version</version>
    <packaging>pom</packaging>
</project>
"@
    New-Item -ItemType Directory -Force -Path (Join-Path $Root 'target') | Out-Null
    Write-AsciiFile (Join-Path $Root 'embed-sdk\package.json') '{"name":"embed-sdk","private":true}'
    Write-AsciiFile (Join-Path $Root 'embed-sdk\node_modules\.keep') ''
    Write-AsciiFile (Join-Path $Root 'agentx-console\package.json') '{"name":"console","private":true}'
    Write-AsciiFile (Join-Path $Root 'agentx-console\node_modules\.keep') ''
    Write-AsciiFile (Join-Path $Root 'settings.xml') '<settings/>'

    New-FakeJar (Join-Path $Root "agentx-server\target\agentx-server-$Version.jar") $Version
    $fakeScriptNames = @(
        'verify-embed-sdk-acceptance.ps1',
        'verify-postgres.ps1',
        'verify-mcp-sdk-acceptance.ps1',
        'verify-admin-observability.ps1',
        'verify-browser-embed-acceptance-matrix.ps1',
        'verify-console-acceptance.ps1',
        'verify-postgres-backup-restore.ps1'
    )
    $fakeScriptTemplate = @'
param(
    [string]$ServerJar = '',
    [string]$MavenSettings = '',
    [string]$MavenRepoLocal = '',
    [string]$EdgePath = '',
    [string]$ChromePath = '',
    [string]$FirefoxPath = '',
    [switch]$UseDockerFirefox,
    [string]$FirefoxImage = '',
    [string]$JdbcUrl = '',
    [string]$DbUser = '',
    [string]$DbPassword = ''
)
$root = Split-Path -Parent $PSScriptRoot
$name = $MyInvocation.MyCommand.Name
$logDir = Join-Path $root 'target'
if (-not (Test-Path -LiteralPath $logDir)) { New-Item -ItemType Directory -Force -Path $logDir | Out-Null }
$parts = @($name)
if ($ServerJar) { $parts += "ServerJar=$ServerJar" }
if ($MavenSettings) { $parts += "MavenSettings=$MavenSettings" }
if ($MavenRepoLocal) { $parts += "MavenRepoLocal=$MavenRepoLocal" }
if ($EdgePath) { $parts += "EdgePath=$EdgePath" }
if ($ChromePath) { $parts += "ChromePath=$ChromePath" }
if ($FirefoxPath) { $parts += "FirefoxPath=$FirefoxPath" }
if ($UseDockerFirefox) { $parts += 'UseDockerFirefox' }
if ($FirefoxImage) { $parts += "FirefoxImage=$FirefoxImage" }
if ($JdbcUrl) { $parts += "JdbcUrl=$JdbcUrl" }
if ($DbUser) { $parts += "DbUser=$DbUser" }
Add-Content -LiteralPath (Join-Path $logDir 'calls.log') -Value ($parts -join '|')
if ($ServerJar -and -not (Test-Path -LiteralPath $ServerJar -PathType Leaf)) { exit 41 }
$marker = Join-Path $root ("fail-" + [System.IO.Path]::GetFileNameWithoutExtension($name) + '.marker')
if (Test-Path -LiteralPath $marker) { exit 7 }
exit 0
'@
    foreach ($scriptName in $fakeScriptNames) {
        Write-AsciiFile (Join-Path $Root "scripts\$scriptName") $fakeScriptTemplate
    }

    $bin = Join-Path $Root 'bin'
    Write-AsciiFile (Join-Path $bin 'node.cmd') "@echo off`r`nif `"%1`"==`"--version`" (echo v22.17.1 & exit /b 0)`r`nexit /b 0`r`n"
    Write-AsciiFile (Join-Path $bin 'npm.cmd') "@echo off`r`necho fake npm %*`r`nexit /b 0`r`n"
    Write-AsciiFile (Join-Path $bin 'java.cmd') "@echo off`r`nif `"%1`"==`"-version`" (echo openjdk version `"17.0.10`" 2024-01-16 1>&2 & exit /b 0)`r`nexit /b 0`r`n"
    Write-AsciiFile (Join-Path $bin 'mvn.cmd') @"
@echo off
if "%1"=="-version" (
  echo Apache Maven 3.9.12
  exit /b 0
)
echo fake mvn %*>>"$(Join-Path $Root 'target\mvn-calls.log')"
exit /b 0
"@
    $dockerExit = if ($DockerUnavailable) { 1 } else { 0 }
    Write-AsciiFile (Join-Path $bin 'docker.cmd') "@echo off`r`nif `"%1`"==`"info`" (echo 29.6.1 & exit /b $dockerExit)`r`nexit /b 0`r`n"

    $edge = if ($EdgePath) { $EdgePath } else { Join-Path $bin 'msedge.exe' }
    $chrome = if ($ChromePath) { $ChromePath } else { Join-Path $bin 'chrome.exe' }
    if (-not $EdgePath) { Write-AsciiFile $edge '' }
    if (-not $ChromePath) { Write-AsciiFile $chrome '' }
    return [pscustomobject]@{
        Root = $Root
        Bin = $bin
        Edge = $edge
        Chrome = $chrome
        Version = $Version
    }
}

function Invoke-VerifyAllCase {
    param(
        [object]$Project,
        [string]$Profile,
        [string]$NodePath = '',
        [string]$LogSuffix = 'run',
        [string]$MavenSettings = '',
        [string]$MavenRepoLocal = '',
        [string]$FirefoxPath = '',
        [switch]$UseDockerFirefox,
        [string]$FirefoxImage = ''
    )
    $outLog = Join-Path $Project.Root "target\verify-all-$LogSuffix.out.log"
    $errLog = Join-Path $Project.Root "target\verify-all-$LogSuffix.err.log"
    if (-not $NodePath) { $NodePath = Join-Path $Project.Bin 'node.cmd' }
    $arguments = @(
        '-NoProfile', '-File', $verifyAll,
        '-Profile', $Profile,
        '-RepositoryRoot', $Project.Root,
        '-ScriptsRoot', (Join-Path $Project.Root 'scripts'),
        '-NodePath', $NodePath,
        '-JavaCommand', (Join-Path $Project.Bin 'java.cmd'),
        '-MavenCommand', (Join-Path $Project.Bin 'mvn.cmd'),
        '-DockerCommand', (Join-Path $Project.Bin 'docker.cmd'),
        '-EdgePath', $Project.Edge,
        '-ChromePath', $Project.Chrome
    )
    if ($MavenSettings) { $arguments += @('-MavenSettings', $MavenSettings) }
    if ($MavenRepoLocal) { $arguments += @('-MavenRepoLocal', $MavenRepoLocal) }
    if ($FirefoxPath) { $arguments += @('-FirefoxPath', $FirefoxPath) }
    if ($UseDockerFirefox) { $arguments += '-UseDockerFirefox' }
    if ($FirefoxImage) { $arguments += @('-FirefoxImage', $FirefoxImage) }
    $process = Start-Process -FilePath $powerShell -ArgumentList $arguments `
        -WorkingDirectory $Project.Root -PassThru -Wait -WindowStyle Hidden `
        -RedirectStandardOutput $outLog -RedirectStandardError $errLog
    $runs = Get-ChildItem -LiteralPath (Join-Path $Project.Root 'target\verification') -Directory -ErrorAction SilentlyContinue |
        Sort-Object LastWriteTime -Descending
    $latest = $runs | Select-Object -First 1
    if (-not $latest) {
        $outText = if (Test-Path $outLog) { Get-Content -LiteralPath $outLog -Raw } else { '' }
        $errText = if (Test-Path $errLog) { Get-Content -LiteralPath $errLog -Raw } else { '' }
        throw "verify-all produced no report (exit $($process.ExitCode)): $outText $errText"
    }
    $reportText = Get-Content -LiteralPath (Join-Path $latest.FullName 'report.json') -Raw
    $report = $reportText | ConvertFrom-Json
    $summary = Get-Content -LiteralPath (Join-Path $latest.FullName 'summary.md') -Raw
    return [pscustomobject]@{
        ExitCode = $process.ExitCode
        Report = $report
        ReportText = $reportText
        Summary = $summary
        StdOut = if (Test-Path $outLog) { Get-Content -LiteralPath $outLog -Raw } else { '' }
        StdErr = if (Test-Path $errLog) { Get-Content -LiteralPath $errLog -Raw } else { '' }
    }
}

function Assert-ReportSafe {
    param([object]$Result)
    if ($Result.ReportText -match '(?i)bearer\s+[A-Za-z0-9._~+/\-]{12,}') {
        throw 'report contains a bearer-like credential'
    }
    if ($Result.ReportText -match '(?i)(password|passwd|secret|token)\s*[:=]\s*[^\s",}]{8,}') {
        throw 'report contains a token-like assignment'
    }
    if ($Result.Report.redaction.checked -ne $true -or $Result.Report.redaction.safe -ne $true) {
        throw 'report redaction check did not pass'
    }
    if ($Result.ReportText -match '(?i)authorization|admin-key|adminkey') {
        throw 'report contains credential header or key names'
    }
}

function Get-Step {
    param([object]$Report, [string]$Name)
    return $Report.steps | Where-Object { $_.name -eq $Name } | Select-Object -First 1
}

$passed = New-Object System.Collections.Generic.List[string]
try {
    # 1. Successful Local run, twice, with an old newer-dated JAR in target.
    $project = New-CaseRoot 'local-success'
    $project = New-FakeProject -Root $project
    $oldJar = Join-Path $project.Root 'agentx-server\target\agentx-server-0.298.0-SNAPSHOT.jar'
    New-FakeJar -Path $oldJar -Version '0.298.0-SNAPSHOT'
    (Get-Item -LiteralPath $oldJar).LastWriteTimeUtc = (Get-Date).ToUniversalTime().AddHours(2)
    $fingerprintBefore = Get-FileFingerprint -Root $project.Root
    $first = Invoke-VerifyAllCase -Project $project -Profile 'Local' -LogSuffix 'local-1'
    if ($first.ExitCode -ne 0) { throw "Local success run exited $($first.ExitCode): $($first.StdOut) $($first.StdErr)" }
    if ($first.Report.status -ne 'passed') { throw "Local report status was $($first.Report.status)" }
    foreach ($required in @('maven-package', 'sdk-test', 'sdk-typecheck', 'node-host', 'console-test', 'console-typecheck', 'console-build')) {
        $step = Get-Step -Report $first.Report -Name $required
        if (-not $step -or $step.status -ne 'passed') { throw "Local step $required did not pass" }
    }
    $expectedJar = "agentx-server/target/agentx-server-$($project.Version).jar"
    if (($first.Report.jar.path -replace '\\', '/') -ne $expectedJar) {
        throw "verify-all selected the wrong JAR: $($first.Report.jar.path)"
    }
    $actualHash = (Get-FileHash -LiteralPath (Join-Path $project.Root $expectedJar) -Algorithm SHA256).Hash.ToLowerInvariant()
    if ($first.Report.jar.sha256 -ne $actualHash) { throw 'report JAR SHA-256 does not match the current artifact' }
    if ($first.Report.jar.manifestVersion -ne $project.Version) { throw 'report manifest version mismatch' }
    $calls = Get-Content -LiteralPath (Join-Path $project.Root 'target\calls.log') -Raw
    if ($calls -notmatch 'verify-embed-sdk-acceptance\.ps1\|ServerJar=.*agentx-server-9\.9\.9-SNAPSHOT\.jar') {
        throw 'node-host did not receive the current server JAR'
    }
    if ($calls -match '0\.298\.0-SNAPSHOT') { throw 'old JAR was passed to a dependent script' }
    $mvnCalls = Get-Content -LiteralPath (Join-Path $project.Root 'target\mvn-calls.log') -Raw
    if ($mvnCalls -notmatch 'package') { throw 'maven package was not invoked' }
    if ($first.Summary -notmatch 'Status: \*\*PASSED\*\*' -or $first.Summary -notmatch 'All required steps passed') {
        throw 'Local summary did not report success'
    }
    Assert-ReportSafe -Result $first
    $second = Invoke-VerifyAllCase -Project $project -Profile 'Local' -LogSuffix 'local-2'
    if ($second.ExitCode -ne 0) { throw "second Local run exited $($second.ExitCode)" }
    $fingerprintAfter = Get-FileFingerprint -Root $project.Root
    if ($fingerprintBefore -ne $fingerprintAfter) { throw 'two verification runs modified versioned project inputs' }
    Assert-ReportSafe -Result $second
    $passed.Add('local-success-with-old-jar-and-repeat')

    # 2. Failing subcommand stops the run, exits non-zero, and names the step.
    $project = New-CaseRoot 'subcommand-failure'
    $project = New-FakeProject -Root $project
    Write-AsciiFile (Join-Path $project.Root 'fail-verify-embed-sdk-acceptance.marker') 'fail'
    $failed = Invoke-VerifyAllCase -Project $project -Profile 'Local' -LogSuffix 'fail'
    if ($failed.ExitCode -ne 1) { throw "failing Local run should exit 1, got $($failed.ExitCode)" }
    if ($failed.Report.status -ne 'failed') { throw "failing run report status was $($failed.Report.status)" }
    $failedStep = Get-Step -Report $failed.Report -Name 'node-host'
    if (-not $failedStep -or $failedStep.status -ne 'failed') { throw 'failed step node-host was not reported as failed' }
    $laterStep = Get-Step -Report $failed.Report -Name 'console-test'
    if ($laterStep.status -ne 'not-run') { throw 'steps after the failure should be marked not-run' }
    if ($failed.Summary -notmatch 'First non-passing step:\*\* `node-host` \(failed\)') {
        throw 'summary did not identify the failed step'
    }
    Assert-ReportSafe -Result $failed
    $passed.Add('subcommand-failure-reported')

    # 3. Missing Node (Local) and missing Docker (Full) are BLOCKED and non-zero.
    $project = New-CaseRoot 'missing-dependency'
    $project = New-FakeProject -Root $project
    $blocked = Invoke-VerifyAllCase -Project $project -Profile 'Local' -NodePath (Join-Path $project.Root 'bin\missing-node.exe') -LogSuffix 'no-node'
    if ($blocked.ExitCode -ne 2) { throw "missing Node should exit 2, got $($blocked.ExitCode)" }
    if ($blocked.Report.status -ne 'blocked') { throw "missing Node report status was $($blocked.Report.status)" }
    $depStep = Get-Step -Report $blocked.Report -Name 'dependency-check'
    if ($depStep.status -ne 'blocked' -or $depStep.reason -notmatch 'Node 22') {
        throw 'missing Node was not reported as a blocked dependency-check'
    }
    if ($blocked.Summary -notmatch 'Status: \*\*BLOCKED\*\*') { throw 'missing Node summary did not say BLOCKED' }
    Assert-ReportSafe -Result $blocked
    $project = New-CaseRoot 'missing-docker'
    $project = New-FakeProject -Root $project -DockerUnavailable
    $blockedFull = Invoke-VerifyAllCase -Project $project -Profile 'Full' -LogSuffix 'no-docker'
    if ($blockedFull.ExitCode -ne 2) { throw "missing Docker should exit 2, got $($blockedFull.ExitCode)" }
    if ($blockedFull.Report.status -ne 'blocked') { throw "missing Docker report status was $($blockedFull.Report.status)" }
    $depStep = Get-Step -Report $blockedFull.Report -Name 'dependency-check'
    if ($depStep.status -ne 'blocked' -or $depStep.reason -notmatch 'Docker') {
        throw 'missing Docker was not reported as a blocked dependency-check'
    }
    if ((Get-Step -Report $blockedFull.Report -Name 'postgres').status -ne 'not-run') {
        throw 'Full steps should be not-run when a dependency is blocked'
    }
    Assert-ReportSafe -Result $blockedFull
    $passed.Add('missing-node-and-docker-blocked')

    # 4. Full wiring: same JAR and Maven options reach every dependent step.
    $project = New-CaseRoot 'full-success'
    $project = New-FakeProject -Root $project
    $settings = Join-Path $project.Root 'settings.xml'
    $localRepo = Join-Path $project.Root 'm2repo'
    $firefox = Join-Path $project.Root 'firefox.exe'
    Write-AsciiFile $firefox ''
    $full = Invoke-VerifyAllCase -Project $project -Profile 'Full' -LogSuffix 'full' `
        -MavenSettings $settings -MavenRepoLocal $localRepo -FirefoxPath $firefox
    if ($full.ExitCode -ne 0) { throw "Full success run exited $($full.ExitCode): $($full.StdOut) $($full.StdErr)" }
    if ($full.Report.status -ne 'passed') { throw "Full report status was $($full.Report.status)" }
    foreach ($required in @('maven-package', 'sdk-test', 'node-host', 'console-build', 'postgres', 'backup-restore', 'mcp-sdk', 'admin-observability', 'browser-matrix', 'console-e2e')) {
        $step = Get-Step -Report $full.Report -Name $required
        if (-not $step -or $step.status -ne 'passed') { throw "Full step $required did not pass" }
    }
    $calls = Get-Content -LiteralPath (Join-Path $project.Root 'target\calls.log') -Raw
    $expectedJarPath = (Join-Path $project.Root "agentx-server\target\agentx-server-$($project.Version).jar")
    foreach ($name in @('verify-embed-sdk-acceptance.ps1', 'verify-admin-observability.ps1', 'verify-browser-embed-acceptance-matrix.ps1', 'verify-console-acceptance.ps1')) {
        if ($calls -notmatch ("{0}\|ServerJar={1}" -f [regex]::Escape($name), [regex]::Escape($expectedJarPath))) {
            throw "$name did not receive the same current server JAR"
        }
    }
    if ($calls -notmatch ('verify-postgres\.ps1\|MavenSettings=' + [regex]::Escape($settings) + '\|MavenRepoLocal=')) {
        throw 'postgres step did not receive Maven settings and local repository'
    }
    if ($calls -notmatch ('verify-mcp-sdk-acceptance\.ps1\|MavenSettings=' + [regex]::Escape($settings))) {
        throw 'mcp-sdk step did not receive Maven settings'
    }
    if ($calls -notmatch 'verify-browser-embed-acceptance-matrix\.ps1\|ServerJar=.*\|EdgePath=.*\|ChromePath=') {
        throw 'browser matrix step did not receive browser paths'
    }
    if ($calls -notmatch ('verify-browser-embed-acceptance-matrix\.ps1\|ServerJar=.*\|FirefoxPath=' + [regex]::Escape($firefox))) {
        throw 'browser matrix step did not receive the optional Firefox path'
    }

    # 5. Full wiring for Docker Firefox: switches reach the matrix, no FirefoxPath.
    $dockerProject = New-CaseRoot 'full-docker-firefox'
    $dockerProject = New-FakeProject -Root $dockerProject
    $dockerFull = Invoke-VerifyAllCase -Project $dockerProject -Profile 'Full' -LogSuffix 'docker-firefox' `
        -UseDockerFirefox -FirefoxImage 'agentx-firefox-esr:test'
    if ($dockerFull.ExitCode -ne 0) { throw "Full Docker Firefox run exited $($dockerFull.ExitCode): $($dockerFull.StdOut) $($dockerFull.StdErr)" }
    if ($dockerFull.Report.status -ne 'passed') { throw "Full Docker Firefox report status was $($dockerFull.Report.status)" }
    if ($dockerFull.Report.environment.browsers.firefox -ne $true) {
        throw 'Docker Firefox was not reflected as an available Firefox browser'
    }
    if ($dockerFull.Report.environment.browsers.firefoxDocker -ne $true) {
        throw 'Docker Firefox flag was not reflected in the environment report'
    }
    $dockerCalls = Get-Content -LiteralPath (Join-Path $dockerProject.Root 'target\calls.log') -Raw
    if ($dockerCalls -notmatch 'verify-browser-embed-acceptance-matrix\.ps1\|ServerJar=.*\|UseDockerFirefox\|FirefoxImage=agentx-firefox-esr:test') {
        throw 'browser matrix step did not receive the Docker Firefox switches'
    }
    Assert-ReportSafe -Result $dockerFull
    $passed.Add('full-docker-firefox-wiring')
    if ($calls -notmatch ('verify-postgres-backup-restore\.ps1\|MavenSettings=' + [regex]::Escape($settings) + '\|MavenRepoLocal=')) {
        throw 'backup/restore step did not receive Maven settings and local repository'
    }
    $mvnCalls = Get-Content -LiteralPath (Join-Path $project.Root 'target\mvn-calls.log') -Raw
    if ($mvnCalls -notmatch [regex]::Escape($settings) -or $mvnCalls -notmatch [regex]::Escape($localRepo)) {
        throw 'maven package did not receive the provided settings and local repository'
    }
    Assert-ReportSafe -Result $full
    $passed.Add('full-wiring-same-jar-and-maven-options')
} finally {
    if (-not $KeepTestRoots) {
        foreach ($root in $createdRoots) {
            if (Test-Path -LiteralPath $root) {
                Remove-Item -LiteralPath $root -Recurse -Force -ErrorAction SilentlyContinue
            }
        }
    }
}

Write-Host ("VERIFY-ALL SCRIPT TESTS PASSED: {0} ({1})" -f $passed.Count, ($passed -join ', '))
exit 0
