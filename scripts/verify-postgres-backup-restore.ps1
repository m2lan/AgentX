<#
.SYNOPSIS
Runs a real PostgreSQL 16 backup/restore drill with a disposable Docker container.

.DESCRIPTION
Starts the existing PostgreSQL acceptance container without cleaning it up,
runs the full suite to create real migrated data, takes a custom-format
pg_dump, restores it into a fresh database in the same container, and compares
the schema version and every AgentX table's row count. This is a restore drill,
not a migration rollout or a down-migration facility. The container is removed
at the end unless -KeepContainer is supplied.
#>
[CmdletBinding()]
param(
    [string]$ContainerName = 'agentx-pg-backup',
    [int]$HostPort = 55450,
    [string]$Image = 'postgres:16-alpine',
    [string]$MavenRepoLocal = '',
    [string]$MavenSettings = '',
    [switch]$KeepContainer
)

$ErrorActionPreference = 'Stop'
$repoRoot = Split-Path -Parent $PSScriptRoot
$sourceDb = 'agentx_test'
$restoreDb = 'agentx_restore'
$tables = @(
    'agentx_schema_version',
    'agentx_session',
    'agentx_run',
    'agentx_run_event',
    'agentx_run_idempotency',
    'agentx_tool_approval',
    'agentx_quota_window',
    'agentx_cost_window',
    'agentx_oauth_authorization_state',
    'agentx_oauth_user_connection',
    'agentx_audit_siem_cursor',
    'agentx_tool_approval_vote',
    'agentx_schema_migration_history',
    'agentx_agent_definition',
    'agentx_agent_version'
)
$started = $false
$previousMavenArgs = $env:MAVEN_ARGS

function Invoke-Docker {
    param([Parameter(Mandatory = $true)][string[]]$DockerArgs)
    & docker @DockerArgs
    if ($LASTEXITCODE -ne 0) {
        throw "docker $($DockerArgs -join ' ') failed with exit code $LASTEXITCODE"
    }
}

function Get-TableCounts {
    param([Parameter(Mandatory = $true)][string]$Database)
    $counts = [ordered]@{}
    foreach ($table in $tables) {
        $value = & docker exec $ContainerName psql -U agentx -d $Database -At -c "SELECT COUNT(*) FROM $table"
        if ($LASTEXITCODE -ne 0) {
            throw "could not count $table in $Database"
        }
        $counts[$table] = (($value | Out-String).Trim())
    }
    return $counts
}

try {
    docker info --format '{{.ServerVersion}}' | Out-Null
    if ($LASTEXITCODE -ne 0) {
        throw 'Docker engine is not available. Start Docker Desktop first.'
    }
    docker rm -f $ContainerName 2>$null | Out-Null
    $started = $true

    if (-not [string]::IsNullOrWhiteSpace($MavenSettings)) {
        $env:MAVEN_ARGS = '-s "' + $MavenSettings + '"'
    }
    $verifyArgs = @{
        ContainerName = $ContainerName
        HostPort      = $HostPort
        Image         = $Image
        KeepContainer = $true
    }
    if (-not [string]::IsNullOrWhiteSpace($MavenRepoLocal)) {
        $verifyArgs.MavenRepoLocal = $MavenRepoLocal
    }
    & (Join-Path $PSScriptRoot 'verify-postgres.ps1') @verifyArgs
    if ($LASTEXITCODE -ne 0) {
        throw 'PostgreSQL acceptance failed before the backup drill could start.'
    }

    Invoke-Docker @('exec', $ContainerName, 'pg_dump', '-U', 'agentx', '-d', $sourceDb,
        '-Fc', '-f', '/tmp/agentx_backup.dump')
    Write-Host 'pg_dump completed.'

    Invoke-Docker @('exec', $ContainerName, 'psql', '-U', 'agentx', '-d', 'postgres',
        '-v', 'ON_ERROR_STOP=1', '-c', "DROP DATABASE IF EXISTS $restoreDb")
    Invoke-Docker @('exec', $ContainerName, 'psql', '-U', 'agentx', '-d', 'postgres',
        '-v', 'ON_ERROR_STOP=1', '-c', "CREATE DATABASE $restoreDb OWNER agentx")
    Invoke-Docker @('exec', $ContainerName, 'pg_restore', '-U', 'agentx', '-d', $restoreDb,
        '--no-owner', '--exit-on-error', '/tmp/agentx_backup.dump')
    Write-Host 'pg_restore completed.'

    $sourceVersion = (& docker exec $ContainerName psql -U agentx -d $sourceDb -At -c 'SELECT version FROM agentx_schema_version WHERE id = 1' | Out-String).Trim()
    $restoreVersion = (& docker exec $ContainerName psql -U agentx -d $restoreDb -At -c 'SELECT version FROM agentx_schema_version WHERE id = 1' | Out-String).Trim()
    if ($LASTEXITCODE -ne 0 -or $sourceVersion -ne $restoreVersion -or [string]::IsNullOrWhiteSpace($sourceVersion)) {
        throw "schema versions differ after restore: source='$sourceVersion' restore='$restoreVersion'"
    }

    $sourceCounts = Get-TableCounts -Database $sourceDb
    $restoreCounts = Get-TableCounts -Database $restoreDb
    foreach ($table in $tables) {
        if ($sourceCounts[$table] -ne $restoreCounts[$table]) {
            throw "$table row count differs after restore: $($sourceCounts[$table]) != $($restoreCounts[$table])"
        }
    }
    Write-Host "schema version after restore=$restoreVersion"
    foreach ($table in $tables) {
        Write-Host ("  {0}={1}" -f $table, $restoreCounts[$table])
    }
    Write-Host 'POSTGRES BACKUP/RESTORE DRILL PASSED'
} finally {
    $env:MAVEN_ARGS = $previousMavenArgs
    if ($started -and -not $KeepContainer) {
        docker rm -f $ContainerName 2>$null | Out-Null
    }
}
