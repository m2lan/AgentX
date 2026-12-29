<#
.SYNOPSIS
    Real headless-browser acceptance for the AgentX pilot console.

.DESCRIPTION
    Starts a temporary local official MCP SDK server, then the packaged AgentX
    server with a temporary SQLite database, the deterministic contract runtime,
    the console enabled, scoped HTTP/MCP read-only tool catalogs and a
    separately configured pilot approver. A real headless Edge/Chrome browser
    then exercises login, empty state, draft creation/editing, tool binding,
    publish v1/v2, two-window revision conflict, pinned-version debug runs,
    cancellation, event replay after reload, separate approver identity and
    logout. Credentials/tokens are never printed; the temporary database,
    browser profile and processes are cleaned up in finally.
#>
[CmdletBinding()]
param(
    [Parameter(Mandatory = $true)]
    [string]$ServerJar,
    [string]$BrowserPath = '',
    [string]$NodePath = '',
    [int]$TimeoutSeconds = 120
)

$ErrorActionPreference = 'Stop'
$repoRoot = Split-Path -Parent $PSScriptRoot
if (-not [System.IO.Path]::IsPathRooted($ServerJar)) {
    $ServerJar = Join-Path $repoRoot $ServerJar
}
if (-not (Test-Path -LiteralPath $ServerJar -PathType Leaf)) {
    throw "server jar not found: $ServerJar"
}
$jarPath = (Resolve-Path -LiteralPath $ServerJar).Path
$dist = Join-Path $repoRoot 'agentx-console\dist'
if (-not (Test-Path -LiteralPath (Join-Path $dist 'index.html') -PathType Leaf)) {
    throw 'console bundle is missing; run npm run build in agentx-console first'
}
$distIndex = Join-Path $dist 'index.html'
$distAssets = Join-Path $dist 'assets'
if (Select-String -Path $distIndex, (Join-Path $distAssets '*.js') -SimpleMatch 'X-AgentX-Admin-Key' -Quiet) {
    throw 'console bundle must not contain the admin key header name'
}

$node = $NodePath
if ([string]::IsNullOrWhiteSpace($node)) {
    $nodeCommand = Get-Command node -ErrorAction SilentlyContinue
    if (-not $nodeCommand) { throw 'node is required for console acceptance' }
    $node = $nodeCommand.Source
}
if (-not (Test-Path -LiteralPath $node -PathType Leaf)) {
    throw 'selected node executable was not found'
}
$node = (Resolve-Path -LiteralPath $node).Path
$nodeVersion = (& $node --version 2>&1 | Out-String).Trim()
if ($nodeVersion -notmatch '^v(\d+)\.') { throw 'node version could not be determined' }
if ([int]$Matches[1] -lt 22) { throw 'console acceptance requires Node 22 or newer' }
$nodeDir = Split-Path -Parent $node
$npmName = if ([System.Environment]::OSVersion.Platform -eq [System.PlatformID]::Win32NT) { 'npm.cmd' } else { 'npm' }
$npm = Join-Path $nodeDir $npmName
if (-not (Test-Path -LiteralPath $npm -PathType Leaf)) {
    $npmCommand = Get-Command npm -ErrorAction SilentlyContinue
    if (-not $npmCommand) { throw 'npm is required for console acceptance' }
    $npm = $npmCommand.Source
}

if ([string]::IsNullOrWhiteSpace($BrowserPath)) {
    $candidates = @(
        (Join-Path ${env:ProgramFiles(x86)} 'Microsoft\Edge\Application\msedge.exe'),
        (Join-Path $env:ProgramFiles 'Microsoft\Edge\Application\msedge.exe'),
        (Join-Path $env:ProgramFiles 'Google\Chrome\Application\chrome.exe'),
        (Join-Path ${env:ProgramFiles(x86)} 'Google\Chrome\Application\chrome.exe')
    )
    $BrowserPath = $candidates | Where-Object { $_ -and (Test-Path -LiteralPath $_) } | Select-Object -First 1
}
if (-not $BrowserPath -or -not (Test-Path -LiteralPath $BrowserPath -PathType Leaf)) {
    throw 'no Edge/Chrome executable found; pass -BrowserPath'
}
$BrowserPath = (Resolve-Path -LiteralPath $BrowserPath).Path

function Get-LoopbackPort {
    $listener = [System.Net.Sockets.TcpListener]::new([System.Net.IPAddress]::Loopback, 0)
    $listener.Start()
    $port = $listener.LocalEndpoint.Port
    $listener.Stop()
    return $port
}

function New-RandomToken {
    $bytes = New-Object byte[] 32
    [System.Security.Cryptography.RandomNumberGenerator]::Fill($bytes)
    return [Convert]::ToBase64String($bytes).Replace('+', 'A').Replace('/', 'B').TrimEnd('=')
}

$sdkDir = Join-Path $repoRoot 'acceptance\mcp-sdk'
if (-not (Test-Path -LiteralPath (Join-Path $sdkDir 'node_modules') -PathType Container)) {
    Push-Location $sdkDir
    try {
        $env:npm_config_cache = Join-Path $repoRoot 'target\npm-cache'
        & $npm ci --no-audit --no-fund
        if ($LASTEXITCODE -ne 0) { throw 'npm ci failed for the official MCP SDK acceptance server' }
    } finally {
        Pop-Location
    }
}

$serverPort = Get-LoopbackPort
$baseUrl = "http://127.0.0.1:$serverPort"
$tenant = 'tenant-console-e2e'
$workspace = 'workspace-console'
$agentId = 'agent-e2e'
$adminUser = 'pilot-admin'
$adminPassword = New-RandomToken
$approverUser = 'pilot-approver'
$approverPassword = New-RandomToken
$signingSecret = New-RandomToken
$adminKey = New-RandomToken
$db = Join-Path $repoRoot ('target\console-acceptance-' + [guid]::NewGuid().ToString('N') + '.sqlite')
$serverOut = Join-Path $repoRoot 'target\console-acceptance-server.out.log'
$serverErr = Join-Path $repoRoot 'target\console-acceptance-server.err.log'
$mcpOut = Join-Path $repoRoot 'target\console-acceptance-mcp.out.log'
$mcpErr = Join-Path $repoRoot 'target\console-acceptance-mcp.err.log'
$harnessLog = Join-Path $repoRoot 'target\console-acceptance-harness.log'
Remove-Item -LiteralPath $serverOut, $serverErr, $mcpOut, $mcpErr, $harnessLog -Force -ErrorAction SilentlyContinue

$envNames = @(
    'AGENTX_RUNTIME', 'AGENTX_PORT', 'AGENTX_SIGNING_SECRET', 'AGENTX_ADMIN_KEY',
    'AGENTX_WORKER_POLL_INTERVAL_MS', 'AGENTX_DB_URL', 'AGENTX_BASE_URL',
    'AGENTX_CONSOLE_ENABLED', 'AGENTX_CONSOLE_STATIC_DIR',
    'AGENTX_CONSOLE_ADMIN_USERNAME', 'AGENTX_CONSOLE_ADMIN_PASSWORD',
    'AGENTX_CONSOLE_TENANT_ID', 'AGENTX_CONSOLE_WORKSPACE_ID',
    'AGENTX_CONSOLE_ACCEPTANCE_ENABLED', 'AGENTX_CONSOLE_DEBUG_TOKEN_TTL_SECONDS',
    'AGENTX_CONSOLE_SESSION_TTL_MINUTES', 'AGENTX_BROWSER_TIMEOUT_MS',
    'AGENTX_BROWSER_PATH', 'AGENTX_AGENT_ID', 'AGENTX_CONSOLE_ADMIN_USERNAME',
    'AGENTX_CONSOLE_APPROVER_USERNAME', 'AGENTX_CONSOLE_APPROVER_PASSWORD',
    'AGENTX_CONSOLE_APPROVER_TENANT_ID', 'AGENTX_CONSOLE_APPROVER_WORKSPACE_ID',
    'AGENTX_CONSOLE_APPROVER_AGENT_ID', 'AGENTX_CONSOLE_APPROVER_EXTERNAL_USER_ID',
    'AGENTX_CONSOLE_TENANT', 'AGENTX_CONSOLE_WORKSPACE'
)
$originalEnv = @{}
foreach ($name in $envNames) {
    $originalEnv[$name] = [System.Environment]::GetEnvironmentVariable($name)
}
$originalPath = $env:Path
$originalNpmCache = $env:npm_config_cache
$mcpProcess = $null
$serverProcess = $null

try {
    $env:Path = "$nodeDir;$originalPath"
    $env:npm_config_cache = Join-Path $repoRoot 'target\npm-cache'

    $mcpProcess = Start-Process -FilePath $node `
        -ArgumentList @('acceptance/mcp-sdk/server.mjs') `
        -WorkingDirectory $repoRoot -RedirectStandardOutput $mcpOut `
        -RedirectStandardError $mcpErr -PassThru -WindowStyle Hidden
    $mcpPort = $null
    $deadline = (Get-Date).AddSeconds(30)
    while ((Get-Date) -lt $deadline) {
        if ($mcpProcess.HasExited) { throw 'official MCP SDK server exited before listening' }
        if (Test-Path -LiteralPath $mcpOut) {
            $line = Get-Content -LiteralPath $mcpOut -ErrorAction SilentlyContinue |
                Where-Object { $_ -match '^MCP_SDK_ACCEPTANCE_READY\s+(\d+)$' } |
                Select-Object -First 1
            if ($line -and $line -match '^MCP_SDK_ACCEPTANCE_READY\s+(\d+)$') {
                $mcpPort = [int]$Matches[1]
                break
            }
        }
        Start-Sleep -Milliseconds 200
    }
    if (-not $mcpPort) { throw 'timed out waiting for the official MCP SDK server' }

    $env:AGENTX_RUNTIME = 'contract'
    $env:AGENTX_PORT = "$serverPort"
    $env:AGENTX_SIGNING_SECRET = $signingSecret
    $env:AGENTX_ADMIN_KEY = $adminKey
    $env:AGENTX_WORKER_POLL_INTERVAL_MS = '20'
    $env:AGENTX_DB_URL = 'jdbc:sqlite:' + ($db -replace '\\', '/')
    $env:AGENTX_BASE_URL = $baseUrl
    $env:AGENTX_CONSOLE_ENABLED = 'true'
    $env:AGENTX_CONSOLE_STATIC_DIR = $dist
    $env:AGENTX_CONSOLE_ADMIN_USERNAME = $adminUser
    $env:AGENTX_CONSOLE_ADMIN_PASSWORD = $adminPassword
    $env:AGENTX_CONSOLE_TENANT_ID = $tenant
    $env:AGENTX_CONSOLE_WORKSPACE_ID = $workspace
    $env:AGENTX_CONSOLE_ACCEPTANCE_ENABLED = 'true'
    $env:AGENTX_CONSOLE_DEBUG_TOKEN_TTL_SECONDS = '600'
    $env:AGENTX_CONSOLE_SESSION_TTL_MINUTES = '30'
    $env:AGENTX_KNOWLEDGE_ENABLED = 'true'
    $env:AGENTX_KNOWLEDGE_INGESTION_ENABLED = 'true'
    $env:AGENTX_KNOWLEDGE_INGESTION_POLL_INTERVAL_MS = '100'
    $env:AGENTX_BROWSER_TIMEOUT_MS = "$($TimeoutSeconds * 1000)"
    $env:AGENTX_CONSOLE_APPROVER_USERNAME = $approverUser
    $env:AGENTX_CONSOLE_APPROVER_PASSWORD = $approverPassword
    $env:AGENTX_CONSOLE_APPROVER_TENANT_ID = $tenant
    $env:AGENTX_CONSOLE_APPROVER_WORKSPACE_ID = $workspace
    $env:AGENTX_CONSOLE_APPROVER_AGENT_ID = $agentId
    $env:AGENTX_CONSOLE_APPROVER_EXTERNAL_USER_ID = 'approver-e2e'

    $serverArgs = @(
        '-jar', $jarPath,
        '--agentx.connectors.http.enabled=true',
        '--agentx.connectors.http.tools[0].name=orders_read',
        '--agentx.connectors.http.tools[0].description=Read synthetic orders',
        '--agentx.connectors.http.tools[0].base-url=http://127.0.0.1:9',
        '--agentx.connectors.http.tools[0].path=/orders',
        "--agentx.connectors.http.tools[0].allowed-tenants[0]=$tenant",
        '--agentx.connectors.http.tools[0].input-schema.type=object',
        '--agentx.connectors.mcp.enabled=true',
        '--agentx.connectors.mcp.servers[0].name=mcp-local',
        "--agentx.connectors.mcp.servers[0].url=http://127.0.0.1:$mcpPort/mcp",
        '--agentx.connectors.mcp.servers[0].allowed-tools[0]=sdk_echo',
        '--agentx.connectors.mcp.servers[0].allowed-tools[1]=sdk_write_note',
        '--agentx.connectors.mcp.servers[0].read-only-tools[0]=sdk_echo',
        "--agentx.connectors.mcp.servers[0].allowed-tenants[0]=$tenant"
    )
    $serverProcess = Start-Process -FilePath 'java' -ArgumentList $serverArgs `
        -WorkingDirectory $repoRoot -RedirectStandardOutput $serverOut `
        -RedirectStandardError $serverErr -PassThru -WindowStyle Hidden
    $ready = $false
    $deadline = (Get-Date).AddSeconds(60)
    while ((Get-Date) -lt $deadline) {
        if ($serverProcess.HasExited) { throw 'console acceptance server exited early' }
        try {
            $health = Invoke-RestMethod -Uri "$baseUrl/healthz" -TimeoutSec 2
            if ($health) { $ready = $true; break }
        } catch {
            # wait for startup
        }
        Start-Sleep -Milliseconds 250
    }
    if (-not $ready) { throw 'console acceptance server did not become healthy' }

    $env:AGENTX_BROWSER_PATH = $BrowserPath
    $env:AGENTX_AGENT_ID = $agentId
    $env:AGENTX_CONSOLE_APPROVER_USERNAME = $approverUser
    $env:AGENTX_CONSOLE_APPROVER_PASSWORD = $approverPassword
    $env:AGENTX_CONSOLE_TENANT = $tenant
    $env:AGENTX_CONSOLE_WORKSPACE = $workspace

    $harness = Join-Path $repoRoot 'agentx-console\acceptance\console-e2e.mjs'
    & $node $harness *> $harnessLog
    $harnessExit = $LASTEXITCODE
    if (Test-Path -LiteralPath $harnessLog) {
        Get-Content -LiteralPath $harnessLog -Tail 30 | ForEach-Object { Write-Host $_ }
    }
    if ($harnessExit -ne 0) {
        throw "console browser acceptance failed with exit code $harnessExit"
    }
    $text = Get-Content -LiteralPath $harnessLog -Raw -ErrorAction SilentlyContinue
    if ($text -notmatch 'CONSOLE ACCEPTANCE PASSED') {
        throw 'console browser acceptance did not report success'
    }
    Write-Host 'CONSOLE ACCEPTANCE PASSED'
} finally {
    if ($serverProcess -and -not $serverProcess.HasExited) {
        Stop-Process -Id $serverProcess.Id -Force -ErrorAction SilentlyContinue
        Start-Sleep -Milliseconds 300
    }
    if ($mcpProcess -and -not $mcpProcess.HasExited) {
        Stop-Process -Id $mcpProcess.Id -Force -ErrorAction SilentlyContinue
    }
    foreach ($suffix in @('', '-shm', '-wal')) {
        $file = "$db$suffix"
        if (Test-Path -LiteralPath $file) {
            Remove-Item -LiteralPath $file -Force -ErrorAction SilentlyContinue
        }
    }
    foreach ($name in $envNames) {
        [System.Environment]::SetEnvironmentVariable($name, $originalEnv[$name])
    }
    $env:Path = $originalPath
    $env:npm_config_cache = $originalNpmCache
}
