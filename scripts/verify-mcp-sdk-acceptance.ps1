<#
.SYNOPSIS
Connects AgentX's McpConnector to an independent Streamable HTTP MCP server
implemented with the official MCP TypeScript SDK.

.DESCRIPTION
This is a local protocol-conformance acceptance, not a production external MCP
server and not a real-model acceptance. The Node server is started on loopback
and stopped afterwards. Set -MavenSettings for restricted environments that
need a workspace-local Maven repository/settings file.
#>
[CmdletBinding()]
param(
    [string]$MavenSettings = '',
    [string]$MavenRepoLocal = '',
    [int]$TimeoutSeconds = 180
)

$ErrorActionPreference = 'Stop'
$repoRoot = Split-Path -Parent $PSScriptRoot
$sdkDir = Join-Path $repoRoot 'acceptance\mcp-sdk'
$outLog = Join-Path $repoRoot 'target\mcp-sdk-acceptance-node.out.log'
$errLog = Join-Path $repoRoot 'target\mcp-sdk-acceptance-node.err.log'
$nodeProcess = $null

if (-not (Get-Command node -ErrorAction SilentlyContinue)) {
    throw 'node is required for the official MCP SDK acceptance server.'
}
New-Item -ItemType Directory -Force -Path (Join-Path $repoRoot 'target') | Out-Null
if (-not (Test-Path (Join-Path $sdkDir 'node_modules'))) {
    Push-Location $sdkDir
    try {
        $env:npm_config_cache = Join-Path $repoRoot 'target\npm-cache'
        & npm ci --no-audit --no-fund
        if ($LASTEXITCODE -ne 0) {
            throw "npm ci failed with exit code $LASTEXITCODE"
        }
    } finally {
        Pop-Location
    }
}

try {
    Remove-Item $outLog, $errLog -ErrorAction SilentlyContinue
    $node = (Get-Command node).Source
    $nodeProcess = Start-Process -FilePath $node `
        -ArgumentList @('acceptance/mcp-sdk/server.mjs') `
        -WorkingDirectory $repoRoot `
        -RedirectStandardOutput $outLog -RedirectStandardError $errLog `
        -PassThru -WindowStyle Hidden

    $port = $null
    $deadline = (Get-Date).AddSeconds(30)
    while ((Get-Date) -lt $deadline) {
        if (Test-Path $outLog) {
            $line = Get-Content $outLog -ErrorAction SilentlyContinue |
                Where-Object { $_ -match '^MCP_SDK_ACCEPTANCE_READY\s+(\d+)$' } |
                Select-Object -First 1
            if ($line -and $line -match '^MCP_SDK_ACCEPTANCE_READY\s+(\d+)$') {
                $port = [int]$Matches[1]
                break
            }
        }
        if ($nodeProcess.HasExited) {
            throw "MCP SDK server exited before listening. See $errLog"
        }
        Start-Sleep -Milliseconds 200
    }
    if (-not $port) {
        throw "Timed out waiting for the official MCP SDK server. See $errLog"
    }

    $env:AGENTX_MCP_SDK_URL = "http://127.0.0.1:$port/mcp"
    $mvnArgs = @(
        '-pl', 'agentx-connector-mcp', '-am', 'test',
        '-Dtest=OfficialMcpSdkAcceptance',
        '-Dsurefire.failIfNoSpecifiedTests=false'
    )
    if ($MavenSettings -ne '') {
        $mvnArgs = @('-s', $MavenSettings) + $mvnArgs
    }
    if ($MavenRepoLocal -ne '') {
        $mvnArgs += "-Dmaven.repo.local=$MavenRepoLocal"
    }

    & mvn @mvnArgs
    if ($LASTEXITCODE -ne 0) {
        throw "Official MCP SDK acceptance failed with Maven exit code $LASTEXITCODE"
    }
    Write-Host 'OFFICIAL MCP SDK ACCEPTANCE PASSED'
} finally {
    Remove-Item Env:AGENTX_MCP_SDK_URL -ErrorAction SilentlyContinue
    if ($nodeProcess -and -not $nodeProcess.HasExited) {
        Stop-Process -Id $nodeProcess.Id -Force -ErrorAction SilentlyContinue
    }
}
