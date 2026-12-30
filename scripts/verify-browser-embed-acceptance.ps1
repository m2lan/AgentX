<#
.SYNOPSIS
Runs the real headless-browser acceptance for AgentX embed SDK and <agentx-chat>.

.DESCRIPTION
Starts the packaged Spring Boot server on a random loopback port with the Echo
runtime and a temporary SQLite database. A temporary static origin is allowed
through CORS. The Node harness obtains a short-lived embed token through the
admin API, starts a throwaway headless Chromium-compatible or Firefox profile,
and checks that:
- AgentXEmbedClient creates a session, starts a run, consumes SSE, waits for
  the terminal state, lists events and sees the expected echo reply;
- <agentx-chat> renders a dark theme, sends a message through its own form,
  receives agentx-run-complete, and renders both bubbles with the reply.
Two scenarios run: the baseline page without a CSP header and a strict-CSP
page served with a real Content-Security-Policy response header (no
unsafe-inline/unsafe-eval) plus a sandboxed iframe. Both scenarios assert
zero securitypolicyviolation events in the host page and iframe.
The token is passed in a URL fragment, cleared by the page, and never printed.

With -UseDockerFirefox the Firefox run happens in a headless Firefox container
(default image agentx-firefox-esr:bookworm) instead of a local executable. The
throwaway profile is bind-mounted, Marionette is published on a random host
port, and the browser uses http://host.docker.internal for the acceptance page
and API; CORS allows that origin alongside the host loopback origin.
#>
[CmdletBinding()]
param(
    [string]$ServerJar = '',
    [string]$BrowserPath = '',
    [string]$BrowserKind = '',
    [switch]$UseDockerFirefox,
    [string]$FirefoxImage = 'agentx-firefox-esr:bookworm',
    [string]$Message = 'hello browser sdk',
    [string]$ExpectedReply = '',
    [int]$TimeoutSeconds = 90
)

$ErrorActionPreference = 'Stop'
$repoRoot = Split-Path -Parent $PSScriptRoot
if ([string]::IsNullOrWhiteSpace($ServerJar)) {
    $candidate = Get-ChildItem (Join-Path $repoRoot 'agentx-server\target') `
        -Filter 'agentx-server-*-SNAPSHOT.jar' -ErrorAction SilentlyContinue |
        Sort-Object LastWriteTime -Descending | Select-Object -First 1
    if (-not $candidate) {
        throw 'Build the server first: mvn -pl agentx-server -am package -DskipTests'
    }
    $ServerJar = $candidate.FullName
} elseif (-not (Test-Path $ServerJar)) {
    throw "ServerJar not found: $ServerJar"
}
if (-not (Get-Command node -ErrorAction SilentlyContinue)) {
    throw 'node is required for the browser embed SDK acceptance.'
}
if ([string]::IsNullOrWhiteSpace($ExpectedReply)) {
    $ExpectedReply = "AgentX echo: $Message"
}
if ($UseDockerFirefox) {
    if (-not (Get-Command docker -ErrorAction SilentlyContinue)) {
        throw 'docker is required for -UseDockerFirefox.'
    }
    if ([string]::IsNullOrWhiteSpace($FirefoxImage)) {
        throw '-FirefoxImage must not be empty when -UseDockerFirefox is used.'
    }
    if ([string]::IsNullOrWhiteSpace($BrowserKind)) { $BrowserKind = 'firefox' }
    if ($BrowserKind -ne 'firefox') {
        throw "-UseDockerFirefox only supports -BrowserKind firefox, got '$BrowserKind'."
    }
    $BrowserPath = 'firefox-esr'
} elseif (-not $BrowserPath) {
    $programFiles = [Environment]::GetEnvironmentVariable('ProgramFiles')
    $programFilesX86 = [Environment]::GetEnvironmentVariable('ProgramFiles(x86)')
    $candidates = @(
        (Join-Path $programFilesX86 'Microsoft\Edge\Application\msedge.exe'),
        (Join-Path $programFiles 'Microsoft\Edge\Application\msedge.exe'),
        (Join-Path $programFiles 'Google\Chrome\Application\chrome.exe'),
        (Join-Path $programFilesX86 'Google\Chrome\Application\chrome.exe')
    )
    $BrowserPath = $candidates | Where-Object { $_ -and (Test-Path $_) } | Select-Object -First 1
}
if (-not $UseDockerFirefox -and (-not $BrowserPath -or -not (Test-Path $BrowserPath))) {
    throw 'No browser executable found; pass -BrowserPath to an Edge/Chrome/Firefox executable.'
}
if ([string]::IsNullOrWhiteSpace($BrowserKind)) {
    $browserName = [System.IO.Path]::GetFileNameWithoutExtension($BrowserPath)
    $BrowserKind = if ($browserName -match 'firefox') { 'firefox' } else { 'chromium' }
}
if ($BrowserKind -notin @('chromium', 'firefox')) {
    throw "BrowserKind must be 'chromium' or 'firefox', got '$BrowserKind'."
}

function Get-LoopbackPort {
    $listener = [System.Net.Sockets.TcpListener]::new(
        [System.Net.IPAddress]::Loopback, 0)
    $listener.Start()
    $selected = $listener.LocalEndpoint.Port
    $listener.Stop()
    return $selected
}

$port = Get-LoopbackPort
$browserPort = Get-LoopbackPort
$browserRunId = [guid]::NewGuid().ToString('N')
$outLog = Join-Path $repoRoot 'target\browser-sdk-acceptance.server.out.log'
$errLog = Join-Path $repoRoot 'target\browser-sdk-acceptance.server.err.log'
$hostLog = Join-Path $repoRoot 'target\browser-sdk-acceptance.node.log'
$db = Join-Path $repoRoot 'target\browser-sdk-acceptance.db'
foreach ($suffix in @('', '-shm', '-wal')) {
    $dbFile = "$db$suffix"
    if (Test-Path $dbFile) { Remove-Item -LiteralPath $dbFile -Force }
}
Remove-Item $outLog, $errLog, $hostLog -ErrorAction SilentlyContinue

$signingSecret = [guid]::NewGuid().ToString('N') + [guid]::NewGuid().ToString('N')
$adminKey = [guid]::NewGuid().ToString('N') + [guid]::NewGuid().ToString('N')
$env:AGENTX_RUNTIME = 'echo'
$env:AGENTX_PORT = "$port"
$env:AGENTX_SIGNING_SECRET = $signingSecret
$env:AGENTX_ADMIN_KEY = $adminKey
$env:AGENTX_WORKER_POLL_INTERVAL_MS = '20'
$env:AGENTX_DB_URL = 'jdbc:sqlite:' + ($db -replace '\\', '/')
$env:AGENTX_BASE_URL = "http://127.0.0.1:$port"
$corsOrigins = @("http://127.0.0.1:$browserPort")
if ($UseDockerFirefox) {
    $corsOrigins += "http://host.docker.internal:$browserPort"
    $env:AGENTX_BROWSER_IN_CONTAINER = '1'
    $env:AGENTX_BROWSER_IMAGE = $FirefoxImage
    $env:AGENTX_BROWSER_BASE_URL = "http://host.docker.internal:$port"
    $env:AGENTX_BROWSER_RUN_ID = $browserRunId
} else {
    Remove-Item Env:AGENTX_BROWSER_IN_CONTAINER -ErrorAction SilentlyContinue
    Remove-Item Env:AGENTX_BROWSER_IMAGE -ErrorAction SilentlyContinue
    Remove-Item Env:AGENTX_BROWSER_BASE_URL -ErrorAction SilentlyContinue
    Remove-Item Env:AGENTX_BROWSER_RUN_ID -ErrorAction SilentlyContinue
}
$env:AGENTX_CORS_ALLOWED_ORIGINS = $corsOrigins -join ','
$env:AGENTX_ACCEPTANCE_ADMIN_KEY = $adminKey
$env:AGENTX_ACCEPTANCE_MESSAGE = $Message
$env:AGENTX_EXPECTED_REPLY = $ExpectedReply
$env:AGENTX_BROWSER_PORT = "$browserPort"
$env:AGENTX_BROWSER_PATH = $BrowserPath
$env:AGENTX_BROWSER_NAME = if ($UseDockerFirefox) { 'firefox-esr' } else { [System.IO.Path]::GetFileNameWithoutExtension($BrowserPath) }
$env:AGENTX_BROWSER_KIND = $BrowserKind
$env:AGENTX_BROWSER_SCENARIOS = 'baseline,strict-csp'
$env:AGENTX_BROWSER_TIMEOUT_MS = '90000'

$server = $null
try {
    $server = Start-Process -FilePath 'java' -ArgumentList @('-jar', $ServerJar) `
        -WorkingDirectory $repoRoot -RedirectStandardOutput $outLog `
        -RedirectStandardError $errLog -PassThru -WindowStyle Hidden
    $ready = $false
    $deadline = (Get-Date).AddSeconds($TimeoutSeconds)
    while ((Get-Date) -lt $deadline) {
        if ($server.HasExited) {
            throw "AgentX server exited early with code $($server.ExitCode). See $errLog"
        }
        try {
            $health = Invoke-RestMethod -Uri "http://127.0.0.1:$port/healthz" -TimeoutSec 2
            if ($health) { $ready = $true; break }
        } catch {
            # wait for the server to start listening
        }
        Start-Sleep -Milliseconds 250
    }
    if (-not $ready) { throw 'AgentX server did not become healthy in time.' }

    & node (Join-Path $repoRoot 'embed-sdk\acceptance\browser-host.mjs') *> $hostLog
    $nodeExit = $LASTEXITCODE
    if (Test-Path $hostLog) {
        # Print the complete safe acceptance log so the success marker and
        # final browser summary remain visible to callers such as the matrix
        # wrapper even as the number of checks grows.
    Get-Content $hostLog | ForEach-Object { $_ }
    }
    if ($nodeExit -ne 0) {
        $detail = ''
        if (Test-Path $hostLog) {
            $detail = Get-Content $hostLog |
                Where-Object { -not [string]::IsNullOrWhiteSpace($_) } |
                Select-Object -Last 1
        }
        $suffix = if ($detail) { ": $detail" } else { '' }
        throw "Browser embed SDK acceptance failed with exit code $nodeExit$suffix"
    }
} finally {
    if ($server -and -not $server.HasExited) {
        Stop-Process -Id $server.Id -Force -ErrorAction SilentlyContinue
        Start-Sleep -Milliseconds 300
    }
    foreach ($suffix in @('', '-shm', '-wal')) {
        $dbFile = "$db$suffix"
        if (Test-Path $dbFile) { Remove-Item -LiteralPath $dbFile -Force -ErrorAction SilentlyContinue }
    }
    if ($UseDockerFirefox) {
        # The Node harness removes its container on success, failure and its own
        # timeout. This second pass also covers an interrupted Node process.
        try {
            $leftovers = @(& docker ps -aq --filter "label=agentx.browser.run=$browserRunId" 2>$null)
            foreach ($leftover in $leftovers) {
                if ($leftover) { & docker rm -f $leftover *> $null }
            }
        } catch {
            # Best effort; the container is also started with --rm.
        }
    }
}
