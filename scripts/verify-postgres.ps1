<#
.SYNOPSIS
  Runs the full AgentX Platform test suite against a real PostgreSQL 16 instance.

.DESCRIPTION
  Default mode starts a disposable Docker container (postgres:16-alpine) on
  localhost:55432, waits for pg_isready, runs mvn test with AGENTX_PG_TEST_* set
  (so both regular suites and Postgres acceptance suites execute), and removes
  the container on exit.

  To target an already running PostgreSQL instance instead, pass -JdbcUrl (and
  optionally -DbUser / -DbPassword). Tests reset the 'public' schema of that
  database; never point this script at a production or shared database.

  If Docker Desktop is not running, start it (or the com.docker.service service)
  before invoking this script.

.EXAMPLE
  ./scripts/verify-postgres.ps1

.EXAMPLE
  ./scripts/verify-postgres.ps1 -MavenRepoLocal "E:\path\to\agentx-platform\target\build-m2"

.EXAMPLE
  ./scripts/verify-postgres.ps1 -JdbcUrl "jdbc:postgresql://localhost:5432/agentx_test" -DbUser agentx -DbPassword $env:PG_TEST_PW
#>
[CmdletBinding()]
param(
    [string]$JdbcUrl = "",
    [string]$DbUser = "agentx",
    [string]$DbPassword = "",
    [string]$ContainerName = "agentx-pg-verify",
    [int]$HostPort = 55432,
    [string]$Image = "postgres:16-alpine",
    [string]$MavenSettings = "",
    [string]$MavenRepoLocal = "",
    [switch]$KeepContainer
)

$ErrorActionPreference = "Stop"
$repoRoot = Split-Path -Parent $PSScriptRoot
$startedContainer = $false
$originalEnv = @{
    AGENTX_PG_TEST_URL = $env:AGENTX_PG_TEST_URL
    AGENTX_PG_TEST_USER = $env:AGENTX_PG_TEST_USER
    AGENTX_PG_TEST_PASSWORD = $env:AGENTX_PG_TEST_PASSWORD
}

try {
    if ([string]::IsNullOrWhiteSpace($JdbcUrl)) {
        docker info --format "{{.ServerVersion}}" | Out-Null
        if ($LASTEXITCODE -ne 0) {
            throw "Docker engine is not running. Start Docker Desktop and retry."
        }
        docker rm -f $ContainerName 2>$null | Out-Null
        if ([string]::IsNullOrWhiteSpace($DbPassword)) {
            $DbPassword = ([guid]::NewGuid().ToString("N")) + ([guid]::NewGuid().ToString("N").Substring(0, 8))
        }
        Write-Host "Starting disposable PostgreSQL 16 container '$ContainerName' on port $HostPort..."
        docker run -d --name $ContainerName `
            -e "POSTGRES_DB=agentx_test" `
            -e "POSTGRES_USER=$DbUser" `
            -e "POSTGRES_PASSWORD=$DbPassword" `
            -p "${HostPort}:5432" $Image | Out-Null
        if ($LASTEXITCODE -ne 0) {
            throw "docker run failed for $Image"
        }
        $startedContainer = $true

        $deadline = (Get-Date).AddSeconds(90)
        while ((Get-Date) -lt $deadline) {
            docker exec $ContainerName pg_isready -U $DbUser -d agentx_test 2>$null | Out-Null
            if ($LASTEXITCODE -eq 0) {
                break
            }
            Start-Sleep -Seconds 2
        }
        if ($LASTEXITCODE -ne 0) {
            throw "PostgreSQL container did not become ready within 90 seconds"
        }
        $JdbcUrl = "jdbc:postgresql://127.0.0.1:${HostPort}/agentx_test"
    }

    $env:AGENTX_PG_TEST_URL = $JdbcUrl
    $env:AGENTX_PG_TEST_USER = $DbUser
    $env:AGENTX_PG_TEST_PASSWORD = $DbPassword

    Push-Location $repoRoot
    try {
        $mvnArgs = @()
        if (-not [string]::IsNullOrWhiteSpace($MavenSettings)) {
            $mvnArgs += @("-s", $MavenSettings)
        }
        if (-not [string]::IsNullOrWhiteSpace($MavenRepoLocal)) {
            $mvnArgs += "-Dmaven.repo.local=$MavenRepoLocal"
        }
        $mvnArgs += "test"
        Write-Host "Running: mvn $($mvnArgs -join ' ')"
        & mvn @mvnArgs
        if ($LASTEXITCODE -ne 0) {
            throw "PostgreSQL verification failed with exit code $LASTEXITCODE"
        }
        Write-Host "PostgreSQL acceptance passed against $JdbcUrl"
    }
    finally {
        Pop-Location
    }
}
finally {
    $env:AGENTX_PG_TEST_URL = $originalEnv.AGENTX_PG_TEST_URL
    $env:AGENTX_PG_TEST_USER = $originalEnv.AGENTX_PG_TEST_USER
    $env:AGENTX_PG_TEST_PASSWORD = $originalEnv.AGENTX_PG_TEST_PASSWORD

    if ($startedContainer -and -not $KeepContainer) {
        Write-Host "Removing disposable container '$ContainerName'..."
        docker rm -f $ContainerName 2>$null | Out-Null
    }
}
