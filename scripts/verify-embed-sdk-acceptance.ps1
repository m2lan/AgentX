<#
.SYNOPSIS
Validates the browser SDK against a real local AgentX server from a Node host.

.DESCRIPTION
Starts the packaged Spring Boot server with the Echo runtime on a random
loopback port and a temporary SQLite database. The plain Node acceptance host
exchanges the generated admin key for a short-lived embed token through the
public token endpoint, then uses only AgentXEmbedClient for session/run, SSE,
waitForRun and listEvents. The request message and expected echo reply are
parameterized. Admin and embed tokens are never printed.
#>
[CmdletBinding()]
param(
    [string]$ServerJar = '',
    [string]$Message = 'hello embed sdk',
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
    throw 'node is required for the embed SDK Node-host acceptance.'
}
if ([string]::IsNullOrWhiteSpace($ExpectedReply)) {
    $ExpectedReply = "AgentX echo: $Message"
}

$portListener = [System.Net.Sockets.TcpListener]::new(
    [System.Net.IPAddress]::Loopback, 0)
$portListener.Start()
$port = $portListener.LocalEndpoint.Port
$portListener.Stop()

$outLog = Join-Path $repoRoot 'target\embed-sdk-acceptance.server.out.log'
$errLog = Join-Path $repoRoot 'target\embed-sdk-acceptance.server.err.log'
$hostLog = Join-Path $repoRoot 'target\embed-sdk-acceptance.node.log'
$db = Join-Path $repoRoot 'target\embed-sdk-acceptance.db'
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
$env:AGENTX_ACCEPTANCE_ADMIN_KEY = $adminKey
$env:AGENTX_ACCEPTANCE_MESSAGE = $Message
$env:AGENTX_EXPECTED_REPLY = $ExpectedReply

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

    & node (Join-Path $repoRoot 'embed-sdk\acceptance\node-host.mjs') *> $hostLog
    $nodeExit = $LASTEXITCODE
    Get-Content $hostLog -Tail 20 | ForEach-Object { $_ }
    if ($nodeExit -ne 0) {
        throw "Embed SDK Node-host acceptance failed with exit code $nodeExit"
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
}
