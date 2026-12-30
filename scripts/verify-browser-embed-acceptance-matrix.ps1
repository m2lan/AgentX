<#
.SYNOPSIS
Runs the real headless browser acceptance for Edge, Chrome and (when present) Firefox.

.DESCRIPTION
Sequentially invokes verify-browser-embed-acceptance.ps1 with explicit browser
paths, writes a separate log per browser, and requires the underlying
BROWSER SDK ACCEPTANCE PASSED output plus the strict-CSP scenario markers for
each run. Each run still uses its own temporary Echo server, SQLite database,
static origin and browser profile, which the underlying script cleans up in
finally.

Edge and Chrome are required: a missing executable is a failure. Firefox is
reported as `passed` when it runs successfully, `blocked` when no executable
is found (with install/parameter hints), or `failed` when a detected/passed
Firefox executable fails the acceptance. A blocked Firefox does not fail the
matrix (verify-all treats it as informational); it is never silently skipped.
A JSON summary is written to target\browser-acceptance-matrix-summary.json.

Firefox precedence: an explicit -FirefoxPath always wins and a missing
explicit path stays blocked (it is never silently replaced by Docker). Without
-FirefoxPath, -UseDockerFirefox runs headless Firefox in a Docker container
(default image agentx-firefox-esr:bookworm, built on first use from
embed-sdk/acceptance/firefox/Dockerfile). Otherwise a locally installed
Firefox is auto-discovered. The container reaches the host acceptance page and
API through host.docker.internal, and its origin is added to CORS.
#>
[CmdletBinding()]
param(
    [string]$ServerJar = '',
    [string]$EdgePath = '',
    [string]$ChromePath = '',
    [string]$FirefoxPath = '',
    [switch]$UseDockerFirefox,
    [string]$FirefoxImage = 'agentx-firefox-esr:bookworm',
    [string]$Message = 'hello browser sdk',
    [string]$ExpectedReply = '',
    [int]$TimeoutSeconds = 90
)

$ErrorActionPreference = 'Stop'
$repoRoot = Split-Path -Parent $PSScriptRoot
$runner = Join-Path $PSScriptRoot 'verify-browser-embed-acceptance.ps1'
$programFiles = [Environment]::GetEnvironmentVariable('ProgramFiles')
$programFilesX86 = [Environment]::GetEnvironmentVariable('ProgramFiles(x86)')
$localAppData = [Environment]::GetEnvironmentVariable('LOCALAPPDATA')
$targetDir = Join-Path $repoRoot 'target'
if (-not (Test-Path -LiteralPath $targetDir)) {
    New-Item -ItemType Directory -Force -Path $targetDir | Out-Null
}

function Resolve-RequiredBrowser {
    param(
        [string]$Explicit,
        [string[]]$Candidates,
        [string]$Label,
        [string]$Option
    )
    if (-not [string]::IsNullOrWhiteSpace($Explicit)) {
        if (-not (Test-Path -LiteralPath $Explicit)) {
            throw "$Label executable not found: $Explicit"
        }
        return (Resolve-Path -LiteralPath $Explicit).Path
    }
    $found = $Candidates | Where-Object { $_ -and (Test-Path -LiteralPath $_) } | Select-Object -First 1
    if (-not $found) {
        throw "$Label executable not found; pass $Option to its path."
    }
    return (Resolve-Path -LiteralPath $found).Path
}

function Find-OptionalFirefox {
    param([string]$Explicit)
    $hint = "Install Mozilla Firefox and ensure firefox.exe is in a standard location, or pass -FirefoxPath 'C:\Program Files\Mozilla Firefox\firefox.exe'."
    if (-not [string]::IsNullOrWhiteSpace($Explicit)) {
        if (Test-Path -LiteralPath $Explicit) {
            return [pscustomobject]@{
                Path = (Resolve-Path -LiteralPath $Explicit).Path
                Reason = $null
                Hint = $null
            }
        }
        return [pscustomobject]@{
            Path = $null
            Reason = "specified Firefox executable was not found: $Explicit"
            Hint = $hint
        }
    }
    $candidates = @()
    if ($programFiles) { $candidates += (Join-Path $programFiles 'Mozilla Firefox\firefox.exe') }
    if ($programFilesX86) { $candidates += (Join-Path $programFilesX86 'Mozilla Firefox\firefox.exe') }
    if ($localAppData) { $candidates += (Join-Path $localAppData 'Mozilla Firefox\firefox.exe') }
    $found = $candidates | Where-Object { $_ -and (Test-Path -LiteralPath $_) } | Select-Object -First 1
    if ($found) {
        return [pscustomobject]@{
            Path = (Resolve-Path -LiteralPath $found).Path
            Reason = $null
            Hint = $null
        }
    }
    return [pscustomobject]@{
        Path = $null
        Reason = 'Firefox was not detected in standard install locations'
        Hint = $hint
    }
}

$edgeCandidates = @()
if ($programFilesX86) { $edgeCandidates += (Join-Path $programFilesX86 'Microsoft\Edge\Application\msedge.exe') }
if ($programFiles) { $edgeCandidates += (Join-Path $programFiles 'Microsoft\Edge\Application\msedge.exe') }
$chromeCandidates = @()
if ($programFiles) { $chromeCandidates += (Join-Path $programFiles 'Google\Chrome\Application\chrome.exe') }
if ($programFilesX86) { $chromeCandidates += (Join-Path $programFilesX86 'Google\Chrome\Application\chrome.exe') }

$edge = Resolve-RequiredBrowser -Explicit $EdgePath -Label 'Edge' -Option '-EdgePath' -Candidates $edgeCandidates
$chrome = Resolve-RequiredBrowser -Explicit $ChromePath -Label 'Chrome' -Option '-ChromePath' -Candidates $chromeCandidates

# Firefox resolution precedence: explicit -FirefoxPath (never silently replaced
# by Docker) > -UseDockerFirefox > locally installed Firefox > blocked.
if (-not [string]::IsNullOrWhiteSpace($FirefoxPath)) {
    $firefox = Find-OptionalFirefox -Explicit $FirefoxPath
    $firefox | Add-Member -NotePropertyName Mode -NotePropertyValue 'local' -Force
    $firefox | Add-Member -NotePropertyName Image -NotePropertyValue $null -Force
    $firefox | Add-Member -NotePropertyName Problem -NotePropertyValue $null -Force
} elseif ($UseDockerFirefox) {
    $firefox = [pscustomobject]@{
        Path = $null
        Reason = $null
        Hint = $null
        Mode = 'docker'
        Image = $FirefoxImage
        Problem = $null
    }
    $dockerCommand = Get-Command docker -ErrorAction SilentlyContinue
    if (-not $dockerCommand) {
        $firefox.Problem = 'docker was not found; -UseDockerFirefox requires a Docker engine'
    } else {
        & docker info --format '{{.ServerVersion}}' *> $null
        if ($LASTEXITCODE -ne 0) {
            $firefox.Problem = 'Docker engine is not running; start Docker Desktop or omit -UseDockerFirefox'
        }
    }
    if (-not $firefox.Problem) {
        & docker image inspect $FirefoxImage *> $null
        $imagePresent = $LASTEXITCODE -eq 0
        if (-not $imagePresent) {
            $buildLog = Join-Path $targetDir 'firefox-image-build.log'
            $dockerfile = Join-Path $repoRoot 'embed-sdk\acceptance\firefox\Dockerfile'
            if ($FirefoxImage -eq 'agentx-firefox-esr:bookworm') {
                if (-not (Test-Path -LiteralPath $dockerfile -PathType Leaf)) {
                    $firefox.Problem = "Firefox Dockerfile not found: $dockerfile"
                } else {
                    Write-Host "BROWSER MATRIX: building Firefox Docker image $FirefoxImage (first run)"
                    & docker build -t $FirefoxImage -f $dockerfile (Split-Path -Parent $dockerfile) *> $buildLog
                    if ($LASTEXITCODE -ne 0) {
                        $firefox.Problem = "failed to build Firefox Docker image $FirefoxImage (see $buildLog)"
                    }
                }
            } else {
                Write-Host "BROWSER MATRIX: pulling Firefox Docker image $FirefoxImage"
                & docker pull $FirefoxImage *> $buildLog
                if ($LASTEXITCODE -ne 0) {
                    $firefox.Problem = "Firefox image $FirefoxImage is not available locally and could not be pulled"
                }
            }
        }
    }
} else {
    $firefox = Find-OptionalFirefox -Explicit $FirefoxPath
    $firefox | Add-Member -NotePropertyName Mode -NotePropertyValue 'local' -Force
    $firefox | Add-Member -NotePropertyName Image -NotePropertyValue $null -Force
    $firefox | Add-Member -NotePropertyName Problem -NotePropertyValue $null -Force
}

$common = @{
    ServerJar = $ServerJar
    Message = $Message
    ExpectedReply = $ExpectedReply
    TimeoutSeconds = $TimeoutSeconds
}
$results = New-Object System.Collections.Generic.List[object]

foreach ($browser in @(
    @{ Name = 'edge'; Kind = 'chromium'; Path = $edge; Reason = $null; Hint = $null; Mode = 'local'; Image = $null; Problem = $null },
    @{ Name = 'chrome'; Kind = 'chromium'; Path = $chrome; Reason = $null; Hint = $null; Mode = 'local'; Image = $null; Problem = $null },
    @{ Name = 'firefox'; Kind = 'firefox'; Path = $firefox.Path; Reason = $firefox.Reason; Hint = $firefox.Hint; Mode = $firefox.Mode; Image = $firefox.Image; Problem = $firefox.Problem }
)) {
    $log = Join-Path $targetDir "browser-acceptance-matrix-$($browser.Name).log"
    if ($browser.Problem) {
        $results.Add([pscustomobject]@{
            browser = $browser.Name
            kind = $browser.Kind
            status = 'failed'
            reason = $browser.Problem
            hint = $browser.Hint
            executable = $null
            log = $null
            mode = $browser.Mode
            image = $browser.Image
        })
        Write-Host "BROWSER MATRIX FAILED: $($browser.Name) - $($browser.Problem)"
        continue
    }
    if ($browser.Mode -ne 'docker' -and -not $browser.Path) {
        $results.Add([pscustomobject]@{
            browser = $browser.Name
            kind = $browser.Kind
            status = 'blocked'
            reason = $browser.Reason
            hint = $browser.Hint
            executable = $null
            log = $null
            mode = $browser.Mode
            image = $browser.Image
        })
        Write-Host "BROWSER MATRIX BLOCKED: $($browser.Name) - $($browser.Reason)"
        Write-Host "BROWSER MATRIX HINT: $($browser.Hint)"
        continue
    }

    Remove-Item -LiteralPath $log -Force -ErrorAction SilentlyContinue
    $status = 'passed'
    $reason = $null
    try {
        if ($browser.Mode -eq 'docker') {
            & $runner @common -BrowserKind $browser.Kind -UseDockerFirefox -FirefoxImage $browser.Image *> $log
        } else {
            & $runner @common -BrowserPath $browser.Path -BrowserKind $browser.Kind *> $log
        }
    } catch {
        $status = 'failed'
        $reason = $_.Exception.Message
    }
    $text = if (Test-Path -LiteralPath $log) { Get-Content -LiteralPath $log -Raw } else { '' }
    if ($status -eq 'passed') {
        if ($text -notmatch 'BROWSER SDK ACCEPTANCE PASSED') {
            $status = 'failed'
            $reason = 'browser acceptance did not report success'
        } elseif ($text -notmatch '(?m)^scenario=strict-csp\s*$') {
            $status = 'failed'
            $reason = 'browser acceptance did not report the strict-csp scenario'
        } elseif ($text -notmatch 'cspHeaderStrict=true' -or $text -notmatch 'cspViolations=0') {
            $status = 'failed'
            $reason = 'browser acceptance did not verify the strict CSP header and zero violations'
        }
    }
    if ($status -eq 'passed') {
        Get-Content -LiteralPath $log -Tail 14 | ForEach-Object { Write-Host $_ }
        Write-Host "BROWSER MATRIX OK: $($browser.Name) -> passed"
    } else {
        if (Test-Path -LiteralPath $log) {
            Get-Content -LiteralPath $log -Tail 25 | ForEach-Object { Write-Host $_ }
        }
        Write-Host "BROWSER MATRIX FAILED: $($browser.Name) - $reason"
    }
    $results.Add([pscustomobject]@{
        browser = $browser.Name
        kind = $browser.Kind
        status = $status
        reason = $reason
        hint = $null
        executable = if ($browser.Mode -eq 'docker') { $null } else { $browser.Path }
        log = $log
        mode = $browser.Mode
        image = $browser.Image
    })
}

$failed = @($results | Where-Object { $_.status -eq 'failed' })
$blocked = @($results | Where-Object { $_.status -eq 'blocked' })
$exitCode = if ($failed.Count -gt 0) { 1 } else { 0 }
$requiredBrowsers = @('edge', 'chrome')
$firefoxResult = @($results | Where-Object { $_.browser -eq 'firefox' }) | Select-Object -First 1
if ($firefoxResult -and ($firefoxResult.mode -eq 'docker' -or $firefoxResult.status -eq 'passed')) {
    $requiredBrowsers += 'firefox'
}
$summaryPath = Join-Path $targetDir 'browser-acceptance-matrix-summary.json'
$summary = [ordered]@{
    schema = 'agentx-browser-acceptance-matrix/v1'
    generatedAt = (Get-Date).ToUniversalTime().ToString('o')
    scenarios = @('baseline', 'strict-csp')
    strictCsp = [ordered]@{
        responseHeader = $true
        unsafeInline = $false
        unsafeEval = $false
        expectedViolations = 0
    }
    requiredBrowsers = @($requiredBrowsers)
    dockerFirefox = [bool]($firefox.Mode -eq 'docker')
    firefoxMode = $firefox.Mode
    firefoxImage = if ($firefox.Mode -eq 'docker') { $firefox.Image } else { $null }
    exitCode = $exitCode
    browsers = @($results | ForEach-Object {
        [ordered]@{
            browser = $_.browser
            kind = $_.kind
            status = $_.status
            reason = $_.reason
            hint = $_.hint
            executable = $_.executable
            log = $_.log
            mode = $_.mode
            image = $_.image
        }
    })
}
try {
    $summary | ConvertTo-Json -Depth 6 | Set-Content -LiteralPath $summaryPath -Encoding utf8
    Write-Host "BROWSER MATRIX SUMMARY FILE: $summaryPath"
} catch {
    Write-Warning "Could not write browser matrix summary: $($_.Exception.Message)"
}

$statusLine = ($results | ForEach-Object { "$($_.browser)=$($_.status)" }) -join ' '
Write-Host "BROWSER MATRIX STATUS: $statusLine"
foreach ($entry in $blocked) {
    Write-Host "BROWSER MATRIX BLOCKED: $($entry.browser) - $($entry.reason)"
    Write-Host "BROWSER MATRIX HINT: $($entry.hint)"
}
if ($failed.Count -gt 0) {
    $failedNames = ($failed | ForEach-Object { $_.browser }) -join ', '
    throw "browser acceptance matrix failed for: $failedNames"
}
$passedNames = @($results | Where-Object { $_.status -eq 'passed' } | ForEach-Object { $_.browser })
Write-Host "BROWSER MATRIX ACCEPTANCE PASSED: $($passedNames -join ', ')"
if ($blocked.Count -gt 0) {
    $blockedNames = ($blocked | ForEach-Object { $_.browser }) -join ', '
    Write-Host "BROWSER MATRIX INFORMATIONAL BLOCKED (not a failure): $blockedNames"
}
