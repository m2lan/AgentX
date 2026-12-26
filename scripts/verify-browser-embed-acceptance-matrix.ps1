<#
.SYNOPSIS
Runs the real headless browser acceptance for both Edge and Chrome.

.DESCRIPTION
Sequentially invokes verify-browser-embed-acceptance.ps1 with explicit browser
paths, writes a separate log per browser, and requires the underlying
BROWSER SDK ACCEPTANCE PASSED output for each run. Each run still uses its
own temporary Echo server, SQLite database, static origin and browser profile,
which the underlying script cleans up in finally.
#>
[CmdletBinding()]
param(
    [string]$ServerJar = '',
    [string]$EdgePath = '',
    [string]$ChromePath = '',
    [string]$Message = 'hello browser sdk',
    [string]$ExpectedReply = '',
    [int]$TimeoutSeconds = 90
)

$ErrorActionPreference = 'Stop'
$repoRoot = Split-Path -Parent $PSScriptRoot
$runner = Join-Path $PSScriptRoot 'verify-browser-embed-acceptance.ps1'
$programFiles = [Environment]::GetEnvironmentVariable('ProgramFiles')
$programFilesX86 = [Environment]::GetEnvironmentVariable('ProgramFiles(x86)')

function Resolve-BrowserPath {
    param(
        [string]$Explicit,
        [string[]]$Candidates,
        [string]$Label,
        [string]$Option
    )
    if (-not [string]::IsNullOrWhiteSpace($Explicit)) {
        if (-not (Test-Path $Explicit)) {
            throw "$Label executable not found: $Explicit"
        }
        return (Resolve-Path $Explicit).Path
    }
    $found = $Candidates | Where-Object { $_ -and (Test-Path $_) } | Select-Object -First 1
    if (-not $found) {
        throw "$Label executable not found; pass $Option to its path."
    }
    return (Resolve-Path $found).Path
}

$edge = Resolve-BrowserPath -Explicit $EdgePath -Label 'Edge' -Option '-EdgePath' -Candidates @(
    (Join-Path $programFilesX86 'Microsoft\Edge\Application\msedge.exe'),
    (Join-Path $programFiles 'Microsoft\Edge\Application\msedge.exe')
)
$chrome = Resolve-BrowserPath -Explicit $ChromePath -Label 'Chrome' -Option '-ChromePath' -Candidates @(
    (Join-Path $programFiles 'Google\Chrome\Application\chrome.exe'),
    (Join-Path $programFilesX86 'Google\Chrome\Application\chrome.exe')
)

$common = @{
    ServerJar = $ServerJar
    Message = $Message
    ExpectedReply = $ExpectedReply
    TimeoutSeconds = $TimeoutSeconds
}

foreach ($browser in @(
    @{ Name = 'edge'; Path = $edge },
    @{ Name = 'chrome'; Path = $chrome }
)) {
    $log = Join-Path $repoRoot ("target\browser-acceptance-matrix-$($browser.Name).log")
    try {
        & $runner @common -BrowserPath $browser.Path *> $log
    } catch {
        if (Test-Path $log) { Get-Content $log -Tail 25 }
        throw "$($browser.Name) browser acceptance failed: $($_.Exception.Message)"
    }
    $text = if (Test-Path $log) { Get-Content $log -Raw } else { '' }
    if ($text -notmatch 'BROWSER SDK ACCEPTANCE PASSED') {
        if (Test-Path $log) { Get-Content $log -Tail 25 }
        throw "$($browser.Name) browser acceptance did not report success"
    }
    Get-Content $log -Tail 12 | ForEach-Object { Write-Host $_ }
    Write-Host "BROWSER MATRIX OK: $($browser.Name)"
}

Write-Host 'BROWSER MATRIX ACCEPTANCE PASSED: edge, chrome'
